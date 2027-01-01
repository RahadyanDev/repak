package id.rahadev.shareapk;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Repak — share, save, back up, clone, rename, re-icon and repackage
 * installed Android apps, and install .apk / .apks bundles.
 *
 * Split-APK apps are shared/backed up as a complete .apks bundle by
 * default, because the base APK alone usually will not install on
 * another phone. Repak itself can install those bundles.
 */
public class MainActivity extends Activity {

    private static final int MODE_APK = 0;
    private static final int MODE_BUNDLE = 1;
    private static final int MODE_ZIP = 2;
    private static final int REQ_SAVE_DOCUMENT = 42;
    private static final int REQ_PICK_ICON = 43;
    private static final int REQ_PICK_INSTALL_FILE = 44;

    private static final int FILTER_USER = 0;
    private static final int FILTER_SYSTEM = 1;
    private static final int FILTER_ALL = 2;

    private static final int SORT_NAME = 0;
    private static final int SORT_SIZE = 1;
    private static final int SORT_NEWEST = 2;

    private static final int TAB_APPS = 0;
    private static final int TAB_BACKUP = 1;
    private static final int TAB_INSTALL = 2;

    private static final int CLONE_INSTALL = 0;
    private static final int CLONE_SAVE = 1;
    private static final int CLONE_SHARE = 2;

    static class AppItem {
        ApplicationInfo info;
        String name;
        String pkg;
        String version;
        long size;
        long firstInstall;
        boolean system;
        String[] splits = new String[0];
        Drawable icon;

        boolean isSplit() {
            return splits.length > 0;
        }
    }

    static class BackupItem {
        String name;
        long size;
        long modified;
        Uri uri;   // MediaStore backup
        File file; // fallback file backup
    }

    private interface Action {
        void run();
    }

    private interface AfterFile {
        void run(File file);
    }

    private List<AppItem> all = new ArrayList<AppItem>();
    private List<AppItem> filtered = new ArrayList<AppItem>();
    private final Set<String> selected = new HashSet<String>();
    private List<BackupItem> backups = new ArrayList<BackupItem>();

    private int filterMode = FILTER_USER;
    private int sortMode = SORT_NAME;
    private int currentTab = TAB_APPS;
    private String query = "";

    private LinearLayout appsContainer;
    private LinearLayout backupContainer;
    private ScrollView installContainer;
    private Button[] tabBtns = new Button[3];
    private ListView listView;
    private ListView backupListView;
    private TextView countText;
    private TextView emptyText;
    private TextView backupEmptyText;
    private LinearLayout bottomBar;
    private TextView bottomText;
    private Button shareSelectedBtn;
    private Button[] filterBtns = new Button[3];
    private Button sortBtn;
    private AppAdapter adapter;
    private BackupAdapter backupAdapter;
    private File pendingSaveFile;
    private String pendingSaveName;

    // Clone editor state
    private Bitmap chosenIcon;
    private ImageView editorIconPreview;

    private boolean dark;
    private int colBg, colSurface, colText, colMuted, colBorder;
    private final int colAccent = 0xFF0F766E;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (dark) setTheme(android.R.style.Theme_Material_NoActionBar);
        if (dark) {
            colBg = 0xFF0E1514; colSurface = 0xFF1B2624; colText = 0xFFF2F7F6;
            colMuted = 0xFFA7B8B4; colBorder = 0xFF2C3B38;
        } else {
            colBg = 0xFFF7FAF9; colSurface = 0xFFFFFFFF; colText = 0xFF14201E;
            colMuted = 0xFF5F7370; colBorder = 0xFFD8E4E1;
        }
        getWindow().setStatusBarColor(colAccent);
        getWindow().setNavigationBarColor(colAccent);
        buildUi();
        loadApps();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        if (Installer.ACTION_INSTALL_RESULT.equals(intent.getAction())) {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                    PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    try {
                        startActivity(confirm);
                    } catch (Exception e) {
                        toast("Could not open the install confirmation");
                    }
                }
                return;
            }
            String message = intent.getStringExtra(
                    PackageInstaller.EXTRA_STATUS_MESSAGE);
            String text = Installer.describeStatus(status, message);
            if (status == PackageInstaller.STATUS_SUCCESS) {
                toast(text);
                loadApps();
            } else {
                new AlertDialog.Builder(this)
                        .setTitle("Installation")
                        .setMessage(text)
                        .setPositiveButton("OK", null)
                        .show();
            }
            return;
        }
        if (Intent.ACTION_VIEW.equals(intent.getAction())
                && intent.getData() != null) {
            switchTab(TAB_INSTALL);
            confirmInstallUri(intent.getData());
        }
    }

    // ------------------------------------------------------------------ UI

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int fill, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(12));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private Button chip(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setMinHeight(dp(40));
        b.setPadding(dp(6), 0, dp(6), 0);
        return b;
    }

    private void styleChip(Button b, boolean active) {
        b.setBackground(rounded(active ? colAccent : colSurface, active ? 0 : colBorder));
        b.setTextColor(active ? Color.WHITE : colText);
    }

    private Button primaryButton(String text) {
        Button b = chip(text);
        styleChip(b, true);
        b.setTextSize(15);
        b.setPadding(dp(16), dp(10), dp(16), dp(10));
        return b;
    }

    private Button secondaryButton(String text) {
        Button b = chip(text);
        styleChip(b, false);
        b.setTextSize(14);
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        return b;
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(colBg);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(16), dp(16), dp(16), dp(8));
        header.addView(label("Repak", 28, colText, true));
        TextView subtitle = label("Share, back up, clone, rename, re-icon, "
                + "and install .apks — all from one app.", 13, colMuted, false);
        subtitle.setPadding(0, dp(2), 0, 0);
        header.addView(subtitle);
        root.addView(header);

        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(dp(16), dp(4), dp(16), dp(8));
        String[] tabLabels = {"Apps", "Backup", "Install"};
        for (int i = 0; i < 3; i++) {
            final int tab = i;
            Button b = chip(tabLabels[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
            if (i > 0) lp.leftMargin = dp(8);
            b.setLayoutParams(lp);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    switchTab(tab);
                }
            });
            tabBtns[i] = b;
            tabRow.addView(b);
        }
        root.addView(tabRow);

        appsContainer = buildAppsTab();
        appsContainer.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(appsContainer);

        backupContainer = buildBackupTab();
        backupContainer.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        backupContainer.setVisibility(View.GONE);
        root.addView(backupContainer);

        installContainer = buildInstallTab();
        installContainer.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        installContainer.setVisibility(View.GONE);
        root.addView(installContainer);

        setContentView(root);
        refreshTabButtons();
    }

    private void switchTab(int tab) {
        currentTab = tab;
        appsContainer.setVisibility(tab == TAB_APPS ? View.VISIBLE : View.GONE);
        backupContainer.setVisibility(tab == TAB_BACKUP ? View.VISIBLE : View.GONE);
        installContainer.setVisibility(tab == TAB_INSTALL ? View.VISIBLE : View.GONE);
        refreshTabButtons();
        if (tab == TAB_BACKUP) loadBackups();
    }

    private void refreshTabButtons() {
        for (int i = 0; i < 3; i++) styleChip(tabBtns[i], currentTab == i);
    }

    private LinearLayout buildAppsTab() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);

        EditText search = new EditText(this);
        search.setHint("Search app name / package…");
        search.setSingleLine(true);
        search.setTextSize(15);
        search.setTextColor(colText);
        search.setHintTextColor(colMuted);
        search.setBackground(rounded(colSurface, colBorder));
        search.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.setMargins(dp(16), dp(4), dp(16), dp(8));
        search.setLayoutParams(searchLp);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                query = s.toString().trim().toLowerCase(Locale.ROOT);
                applyFilter();
            }
        });
        container.addView(search);

        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setPadding(dp(16), 0, dp(16), dp(4));
        String[] labels = {"User", "System", "All"};
        for (int i = 0; i < 3; i++) {
            final int mode = i;
            Button b = chip(labels[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
            if (i > 0) lp.leftMargin = dp(8);
            b.setLayoutParams(lp);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    filterMode = mode;
                    refreshFilterButtons();
                    applyFilter();
                }
            });
            filterBtns[i] = b;
            filterRow.addView(b);
        }
        sortBtn = chip("Sort: Name");
        LinearLayout.LayoutParams sortLp = new LinearLayout.LayoutParams(0, dp(40), 1.25f);
        sortLp.leftMargin = dp(8);
        sortBtn.setLayoutParams(sortLp);
        styleChip(sortBtn, false);
        sortBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showSortDialog();
            }
        });
        filterRow.addView(sortBtn);
        container.addView(filterRow);
        refreshFilterButtons();

        countText = label("Loading app list…", 12, colMuted, false);
        countText.setPadding(dp(16), dp(4), dp(16), dp(4));
        container.addView(countText);

        FrameLayout frame = new FrameLayout(this);
        frame.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        listView = new ListView(this);
        listView.setDivider(new ColorDrawable(colBorder));
        listView.setDividerHeight(1);
        listView.setBackgroundColor(colBg);
        adapter = new AppAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int pos, long id) {
                showAppDialog(filtered.get(pos));
            }
        });
        listView.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(AdapterView<?> parent, View view, int pos, long id) {
                toggleSelected(filtered.get(pos));
                adapter.notifyDataSetChanged();
                return true;
            }
        });
        frame.addView(listView);
        emptyText = label("No matching apps.", 14, colMuted, false);
        emptyText.setGravity(Gravity.CENTER);
        emptyText.setVisibility(View.GONE);
        frame.addView(emptyText, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        container.addView(frame);

        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setBackgroundColor(colSurface);
        bottomBar.setPadding(dp(16), dp(10), dp(16), dp(10));
        bottomBar.setElevation(dp(6));
        bottomBar.setVisibility(View.GONE);
        bottomText = label("", 13, colText, false);
        bottomText.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bottomBar.addView(bottomText);
        Button clearBtn = chip("Cancel");
        styleChip(clearBtn, false);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                selected.clear();
                adapter.notifyDataSetChanged();
                updateBottomBar();
            }
        });
        bottomBar.addView(clearBtn);
        Button backupBtn = chip("Backup");
        styleChip(backupBtn, false);
        LinearLayout.LayoutParams backupLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
        backupLp.leftMargin = dp(8);
        backupBtn.setLayoutParams(backupLp);
        backupBtn.setPadding(dp(14), 0, dp(14), 0);
        backupBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                backupSelected();
            }
        });
        bottomBar.addView(backupBtn);
        shareSelectedBtn = chip("Share");
        styleChip(shareSelectedBtn, true);
        LinearLayout.LayoutParams shareLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
        shareLp.leftMargin = dp(8);
        shareSelectedBtn.setLayoutParams(shareLp);
        shareSelectedBtn.setPadding(dp(16), 0, dp(16), 0);
        shareSelectedBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                shareSelected();
            }
        });
        bottomBar.addView(shareSelectedBtn);
        container.addView(bottomBar);
        return container;
    }

    private LinearLayout buildBackupTab() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        TextView info = label("Backups are stored in Download/Repak/Backup, "
                + "so they stay safe even if Repak is uninstalled. Tap a backup to "
                + "reinstall (restore), share, or delete it.", 13, colMuted, false);
        info.setPadding(dp(16), dp(4), dp(16), dp(8));
        container.addView(info);
        FrameLayout frame = new FrameLayout(this);
        frame.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        backupListView = new ListView(this);
        backupListView.setDivider(new ColorDrawable(colBorder));
        backupListView.setDividerHeight(1);
        backupListView.setBackgroundColor(colBg);
        backupAdapter = new BackupAdapter();
        backupListView.setAdapter(backupAdapter);
        backupListView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int pos, long id) {
                showBackupDialog(backups.get(pos));
            }
        });
        frame.addView(backupListView);
        backupEmptyText = label("No backups yet.\nPick an app in the Apps tab, "
                + "then tap Backup.", 14, colMuted, false);
        backupEmptyText.setGravity(Gravity.CENTER);
        backupEmptyText.setVisibility(View.GONE);
        frame.addView(backupEmptyText, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        container.addView(frame);
        return container;
    }

    private ScrollView buildInstallTab() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(16), dp(8), dp(16), dp(24));

        layout.addView(label("Install .apk & .apks", 20, colText, true));
        TextView info = label("Pick an .apk, .apks, .apkm, .xapk, or .zip file "
                + "containing APKs. Split bundles are installed together correctly, "
                + "just like SAI. Splits that do not match this phone "
                + "(other CPU architecture / language / screen density) are skipped automatically.",
                14, colMuted, false);
        info.setPadding(0, dp(6), 0, dp(16));
        layout.addView(info);

        Button pickBtn = primaryButton("Pick a file to install");
        pickBtn.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        pickBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pickInstallFile();
            }
        });
        layout.addView(pickBtn);

        TextView shareInfo = label("Sending a split app to another phone? Send "
                + "Repak too, so the receiving phone can install the .apks file right away.",
                14, colMuted, false);
        shareInfo.setPadding(0, dp(20), 0, dp(10));
        layout.addView(shareInfo);
        Button shareSelfBtn = secondaryButton("Send Repak to another phone");
        shareSelfBtn.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        shareSelfBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                shareSelf();
            }
        });
        layout.addView(shareSelfBtn);

        TextView note = label("Note: clones are signed with a new key, "
                + "so apps that verify their original signature "
                + "(banking, DRM, Play Integrity) may refuse to run as clones.",
                12, colMuted, false);
        note.setPadding(0, dp(20), 0, 0);
        layout.addView(note);

        scroll.addView(layout);
        return scroll;
    }

    private void refreshFilterButtons() {
        for (int i = 0; i < 3; i++) styleChip(filterBtns[i], filterMode == i);
    }

    private void showSortDialog() {
        final String[] options = {"Name A–Z", "Largest size", "Recently installed"};
        new AlertDialog.Builder(this)
                .setTitle("Sort by")
                .setItems(options, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        sortMode = which;
                        sortBtn.setText("Sort: " + new String[]{"Name", "Size", "Recent"}[which]);
                        applyFilter();
                    }
                })
                .show();
    }

    // ------------------------------------------------------------- loading

    private void loadApps() {
        new Thread(new Runnable() {
            public void run() {
                PackageManager pm = getPackageManager();
                List<ApplicationInfo> installed = pm.getInstalledApplications(0);
                final List<AppItem> loaded = new ArrayList<AppItem>();
                for (ApplicationInfo info : installed) {
                    if (info.sourceDir == null) continue;
                    AppItem item = new AppItem();
                    item.info = info;
                    item.pkg = info.packageName;
                    CharSequence label = info.loadLabel(pm);
                    item.name = label != null ? label.toString() : info.packageName;
                    item.version = "-";
                    try {
                        PackageInfo pi = pm.getPackageInfo(info.packageName, 0);
                        if (pi.versionName != null) item.version = pi.versionName;
                        item.firstInstall = pi.firstInstallTime;
                    } catch (PackageManager.NameNotFoundException ignored) {
                    }
                    item.splits = info.splitSourceDirs != null
                            ? info.splitSourceDirs : new String[0];
                    long size = new File(info.sourceDir).length();
                    for (String split : item.splits) size += new File(split).length();
                    item.size = size;
                    item.system = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                            && (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                    loaded.add(item);
                }
                runOnUiThread(new Runnable() {
                    public void run() {
                        all = loaded;
                        applyFilter();
                        updateBottomBar();
                    }
                });
            }
        }).start();
    }

    private void applyFilter() {
        List<AppItem> out = new ArrayList<AppItem>();
        for (AppItem item : all) {
            if (filterMode == FILTER_USER && item.system) continue;
            if (filterMode == FILTER_SYSTEM && !item.system) continue;
            if (query.length() > 0
                    && !item.name.toLowerCase(Locale.ROOT).contains(query)
                    && !item.pkg.toLowerCase(Locale.ROOT).contains(query)) continue;
            out.add(item);
        }
        Collections.sort(out, new Comparator<AppItem>() {
            public int compare(AppItem a, AppItem b) {
                if (sortMode == SORT_SIZE) return Long.compare(b.size, a.size);
                if (sortMode == SORT_NEWEST) return Long.compare(b.firstInstall, a.firstInstall);
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        filtered = out;
        if (adapter != null) adapter.notifyDataSetChanged();
        if (countText != null && !all.isEmpty()) {
            countText.setText(filtered.size() + " apps • tap for options, "
                    + "long-press / check to select several");
        }
        if (emptyText != null) {
            emptyText.setVisibility(filtered.isEmpty() && !all.isEmpty()
                    ? View.VISIBLE : View.GONE);
        }
    }

    private void toggleSelected(AppItem item) {
        if (selected.contains(item.pkg)) selected.remove(item.pkg);
        else selected.add(item.pkg);
        updateBottomBar();
    }

    private List<AppItem> selectedItems() {
        List<AppItem> items = new ArrayList<AppItem>();
        for (AppItem item : all) if (selected.contains(item.pkg)) items.add(item);
        Collections.sort(items, new Comparator<AppItem>() {
            public int compare(AppItem a, AppItem b) {
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return items;
    }

    private void updateBottomBar() {
        if (bottomBar == null) return;
        if (selected.isEmpty()) {
            bottomBar.setVisibility(View.GONE);
            return;
        }
        long total = 0;
        boolean anySplit = false;
        for (AppItem item : all) {
            if (selected.contains(item.pkg)) {
                total += item.size;
                if (item.isSplit()) anySplit = true;
            }
        }
        bottomText.setText(selected.size() + " selected • " + formatSize(total)
                + (anySplit ? "\nSplits are shared as an .apks bundle" : ""));
        shareSelectedBtn.setText("Share (" + selected.size() + ")");
        bottomBar.setVisibility(View.VISIBLE);
    }

    // -------------------------------------------------------------- adapters

    private class AppAdapter extends BaseAdapter {
        public int getCount() { return filtered.size(); }
        public Object getItem(int pos) { return filtered.get(pos); }
        public long getItemId(int pos) { return pos; }

        public View getView(int pos, View convertView, ViewGroup parent) {
            final AppItem item = filtered.get(pos);
            LinearLayout row;
            ImageView icon;
            TextView name, sub, meta;
            CheckBox check;
            if (convertView == null) {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(16), dp(10), dp(8), dp(10));
                icon = new ImageView(MainActivity.this);
                icon.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                row.addView(icon);
                LinearLayout mid = new LinearLayout(MainActivity.this);
                mid.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams midLp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                midLp.leftMargin = dp(12);
                mid.setLayoutParams(midLp);
                name = label("", 16, colText, true);
                name.setSingleLine(true);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                mid.addView(name);
                sub = label("", 12, colMuted, false);
                sub.setSingleLine(true);
                sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
                mid.addView(sub);
                meta = label("", 12, colAccent, false);
                mid.addView(meta);
                row.addView(mid);
                check = new CheckBox(MainActivity.this);
                check.setButtonTintList(ColorStateList.valueOf(colAccent));
                row.addView(check);
                row.setTag(new Object[]{icon, name, sub, meta, check});
            } else {
                row = (LinearLayout) convertView;
                Object[] tag = (Object[]) row.getTag();
                icon = (ImageView) tag[0];
                name = (TextView) tag[1];
                sub = (TextView) tag[2];
                meta = (TextView) tag[3];
                check = (CheckBox) tag[4];
            }
            if (item.icon == null) {
                try {
                    item.icon = item.info.loadIcon(getPackageManager());
                } catch (Exception e) {
                    item.icon = getResources().getDrawable(
                            android.R.drawable.sym_def_app_icon, getTheme());
                }
            }
            icon.setImageDrawable(item.icon);
            name.setText(item.name);
            sub.setText(item.pkg + " • v" + item.version);
            StringBuilder m = new StringBuilder(formatSize(item.size));
            if (item.isSplit()) m.append(" • Split ").append(item.splits.length + 1).append(" file");
            if (item.system) m.append(" • System");
            if (!item.info.enabled) m.append(" • Nonaktif");
            meta.setText(m.toString());
            check.setOnCheckedChangeListener(null);
            check.setChecked(selected.contains(item.pkg));
            check.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                public void onCheckedChanged(CompoundButton button, boolean isChecked) {
                    if (isChecked) selected.add(item.pkg);
                    else selected.remove(item.pkg);
                    updateBottomBar();
                }
            });
            return row;
        }
    }

    private class BackupAdapter extends BaseAdapter {
        public int getCount() { return backups.size(); }
        public Object getItem(int pos) { return backups.get(pos); }
        public long getItemId(int pos) { return pos; }

        public View getView(int pos, View convertView, ViewGroup parent) {
            BackupItem item = backups.get(pos);
            LinearLayout row;
            TextView name, meta;
            if (convertView == null) {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(16), dp(10), dp(16), dp(10));
                name = label("", 15, colText, true);
                name.setSingleLine(true);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                row.addView(name);
                meta = label("", 12, colMuted, false);
                row.addView(meta);
                row.setTag(new Object[]{name, meta});
            } else {
                row = (LinearLayout) convertView;
                Object[] tag = (Object[]) row.getTag();
                name = (TextView) tag[0];
                meta = (TextView) tag[1];
            }
            name.setText(item.name);
            String date = item.modified > 0
                    ? new SimpleDateFormat("d MMM yyyy HH:mm", Locale.US)
                            .format(new Date(item.modified)) : "";
            meta.setText(formatSize(item.size) + (date.length() > 0 ? " • " + date : ""));
            return row;
        }
    }

    // ---------------------------------------------------------- app dialog

    private void showAppDialog(final AppItem item) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20), dp(8), dp(20), dp(12));

        StringBuilder d = new StringBuilder();
        d.append(item.pkg).append("\n");
        d.append("Version ").append(item.version).append(" • ")
                .append(formatSize(item.size)).append("\n");
        if (item.isSplit()) {
            d.append("Split APK: ").append(item.splits.length + 1)
                    .append(" files. Shared/backed up as an .apks bundle, "
                            + "installable with Repak or SAI.\n");
        } else {
            d.append("Single APK, installs directly on the receiving phone.\n");
        }
        if (item.firstInstall > 0) {
            d.append("Installed ").append(new SimpleDateFormat("d MMM yyyy",
                    Locale.US).format(new Date(item.firstInstall)));
        }
        TextView details = label(d.toString(), 13, colMuted, false);
        details.setPadding(0, 0, 0, dp(12));
        layout.addView(details);

        final AlertDialog[] holder = new AlertDialog[1];
        if (item.isSplit()) {
            addOption(layout, holder, "Share complete .apks bundle", true, new Action() {
                public void run() { shareSingle(item, MODE_BUNDLE); }
            });
        } else {
            addOption(layout, holder, "Share APK — Bluetooth / Quick Share / etc.", true,
                    new Action() {
                        public void run() { shareSingle(item, MODE_APK); }
                    });
        }
        addOption(layout, holder, "Clone / edit — name, icon, unique package", false,
                new Action() {
                    public void run() { showEditor(item); }
                });
        addOption(layout, holder, "Back up this app", false, new Action() {
            public void run() { backupSingle(item); }
        });
        addOption(layout, holder, "Save to Download/Repak folder", false, new Action() {
            public void run() {
                prepareAndThen(item, item.isSplit() ? MODE_BUNDLE : MODE_APK,
                        new AfterFile() {
                            public void run(File file) {
                                saveToDownloads(file, "", null);
                            }
                        });
            }
        });
        if (item.isSplit()) {
            addOption(layout, holder, "Share base APK only (often fails to install)", false,
                    new Action() {
                        public void run() { shareSingle(item, MODE_APK); }
                    });
        }
        addOption(layout, holder, "Share as .zip (if .apk is rejected, e.g. WhatsApp)",
                false, new Action() {
                    public void run() { shareSingle(item, MODE_ZIP); }
                });
        addOption(layout, holder, "Copy package name", false, new Action() {
            public void run() {
                ClipboardManager cm = (ClipboardManager)
                        getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("package", item.pkg));
                toast("Package name copied");
            }
        });

        holder[0] = new AlertDialog.Builder(this)
                .setTitle(item.name)
                .setView(layout)
                .setNegativeButton("Close", null)
                .create();
        holder[0].show();
    }

    private void addOption(LinearLayout layout, final AlertDialog[] holder,
                           String text, boolean primary, final Action action) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        b.setBackground(rounded(primary ? colAccent : colSurface,
                primary ? 0 : colBorder));
        b.setTextColor(primary ? Color.WHITE : colText);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        b.setLayoutParams(lp);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (holder[0] != null) holder[0].dismiss();
                action.run();
            }
        });
        layout.addView(b);
    }

    // --------------------------------------------------------- clone editor

    private boolean isPackageInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private String uniquePackage(String base) {
        if (!isPackageInstalled(base)) return base;
        for (int i = 2; i < 100; i++) {
            String candidate = base + i;
            if (!isPackageInstalled(candidate)) return candidate;
        }
        return base + System.currentTimeMillis() % 100000;
    }

    private EditText editorField(String text, String hint) {
        EditText field = new EditText(this);
        field.setText(text);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setTextSize(15);
        field.setTextColor(colText);
        field.setHintTextColor(colMuted);
        field.setBackground(rounded(colSurface, colBorder));
        field.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        field.setLayoutParams(lp);
        return field;
    }

    private void showEditor(final AppItem item) {
        chosenIcon = null;
        ScrollView scroll = new ScrollView(this);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20), dp(8), dp(20), dp(12));
        scroll.addView(layout);

        // Icon row
        LinearLayout iconRow = new LinearLayout(this);
        iconRow.setOrientation(LinearLayout.HORIZONTAL);
        iconRow.setGravity(Gravity.CENTER_VERTICAL);
        editorIconPreview = new ImageView(this);
        editorIconPreview.setLayoutParams(new LinearLayout.LayoutParams(dp(72), dp(72)));
        editorIconPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (item.icon == null) {
            try {
                item.icon = item.info.loadIcon(getPackageManager());
            } catch (Exception ignored) {
            }
        }
        editorIconPreview.setImageDrawable(item.icon);
        iconRow.addView(editorIconPreview);
        LinearLayout iconButtons = new LinearLayout(this);
        iconButtons.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams iconButtonsLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        iconButtonsLp.leftMargin = dp(14);
        iconButtons.setLayoutParams(iconButtonsLp);
        Button pickIconBtn = secondaryButton("Change icon from image");
        pickIconBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pickIcon();
            }
        });
        iconButtons.addView(pickIconBtn);
        Button resetIconBtn = secondaryButton("Use original icon");
        LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        resetLp.topMargin = dp(8);
        resetIconBtn.setLayoutParams(resetLp);
        resetIconBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                chosenIcon = null;
                editorIconPreview.setImageDrawable(item.icon);
                toast("Original icon restored");
            }
        });
        iconButtons.addView(resetIconBtn);
        iconRow.addView(iconButtons);
        layout.addView(iconRow);

        TextView nameLabel = label("Display name", 13, colMuted, true);
        nameLabel.setPadding(0, dp(16), 0, dp(4));
        layout.addView(nameLabel);
        final EditText nameField = editorField(item.name + " Clone", "App name");
        layout.addView(nameField);

        TextView pkgLabel = label("Unique package", 13, colMuted, true);
        pkgLabel.setPadding(0, dp(2), 0, dp(4));
        layout.addView(pkgLabel);
        final EditText pkgField = editorField(uniquePackage(item.pkg + ".clone"),
                "e.g. com.example.clone");
        layout.addView(pkgField);

        final TextView note = label("", 12, colMuted, false);
        note.setPadding(0, 0, 0, dp(12));
        layout.addView(note);
        final Runnable updateNote = new Runnable() {
            public void run() {
                String pkg = pkgField.getText().toString().trim();
                if (pkg.equals(item.pkg)) {
                    note.setText("Same package as the original: the edited result "
                            + "is signed with a new key, so the original app must "
                            + "be uninstalled before this result can be installed "
                            + "(the original app data will be lost).");
                    note.setTextColor(0xFFDC2626);
                } else if (isPackageInstalled(pkg)) {
                    note.setText("This package is already installed. If it is a clone "
                            + "made by Repak earlier, this result will update it. "
                            + "If not, installation will conflict.");
                    note.setTextColor(0xFFD97706);
                } else {
                    note.setText("New package: the clone installs side by side "
                            + "with the original app, with separate data.");
                    note.setTextColor(colMuted);
                }
            }
        };
        pkgField.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) { updateNote.run(); }
        });
        updateNote.run();

        // Presets
        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        Button clonePreset = chip("Clone preset");
        styleChip(clonePreset, false);
        clonePreset.setLayoutParams(new LinearLayout.LayoutParams(0, dp(40), 1f));
        clonePreset.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                nameField.setText(item.name + " Clone");
                pkgField.setText(uniquePackage(item.pkg + ".clone"));
            }
        });
        presetRow.addView(clonePreset);
        Button editPreset = chip("Edit only (original package)");
        styleChip(editPreset, false);
        LinearLayout.LayoutParams editPresetLp =
                new LinearLayout.LayoutParams(0, dp(40), 1.4f);
        editPresetLp.leftMargin = dp(8);
        editPreset.setLayoutParams(editPresetLp);
        editPreset.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                nameField.setText(item.name);
                pkgField.setText(item.pkg);
            }
        });
        presetRow.addView(editPreset);
        layout.addView(presetRow);

        final AlertDialog[] holder = new AlertDialog[1];
        Button installBtn = primaryButton("Build & Install");
        LinearLayout.LayoutParams installLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        installLp.topMargin = dp(14);
        installBtn.setLayoutParams(installLp);
        installBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startClone(item, nameField, pkgField, CLONE_INSTALL, holder);
            }
        });
        layout.addView(installBtn);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actionRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionRowLp.topMargin = dp(8);
        actionRow.setLayoutParams(actionRowLp);
        Button saveBtn = secondaryButton("Build & Save");
        saveBtn.setLayoutParams(new LinearLayout.LayoutParams(0, dp(46), 1f));
        saveBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startClone(item, nameField, pkgField, CLONE_SAVE, holder);
            }
        });
        actionRow.addView(saveBtn);
        Button shareBtn = secondaryButton("Build & Share");
        LinearLayout.LayoutParams shareBtnLp =
                new LinearLayout.LayoutParams(0, dp(46), 1f);
        shareBtnLp.leftMargin = dp(8);
        shareBtn.setLayoutParams(shareBtnLp);
        shareBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startClone(item, nameField, pkgField, CLONE_SHARE, holder);
            }
        });
        actionRow.addView(shareBtn);
        layout.addView(actionRow);

        holder[0] = new AlertDialog.Builder(this)
                .setTitle("Clone / edit " + item.name)
                .setView(scroll)
                .setNegativeButton("Cancel", null)
                .create();
        holder[0].show();
    }

    private void pickIcon() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try {
            startActivityForResult(intent, REQ_PICK_ICON);
        } catch (Exception e) {
            toast("Could not open the image picker");
        }
    }

    private void startClone(final AppItem item, EditText nameField,
                            EditText pkgField, final int action,
                            final AlertDialog[] holder) {
        final String newLabel = nameField.getText().toString().trim();
        final String newPackage = pkgField.getText().toString().trim();
        if (newLabel.length() == 0) {
            toast("Display name must not be empty");
            return;
        }
        if (!newPackage.matches("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")) {
            toast("Invalid package format. Example: com.example.clone");
            return;
        }
        if (holder[0] != null) holder[0].dismiss();
        final Bitmap iconBitmap = chosenIcon;
        final AlertDialog progress = showProgress("Preparing clone…");
        new Thread(new Runnable() {
            public void run() {
                try {
                    final File output = buildClone(item, newLabel, newPackage,
                            iconBitmap, progress);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            progress.dismiss();
                            if (action == CLONE_INSTALL) installLocalFile(output);
                            else if (action == CLONE_SAVE) saveToDownloads(output, "", null);
                            else {
                                List<File> files = new ArrayList<File>();
                                files.add(output);
                                shareFiles(files, newLabel);
                            }
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            progress.dismiss();
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle("Failed to build clone")
                                    .setMessage(String.valueOf(e.getMessage()))
                                    .setPositiveButton("OK", null)
                                    .show();
                        }
                    });
                }
            }
        }).start();
    }

    private File buildClone(AppItem item, String newLabel, String newPackage,
                            final Bitmap iconBitmap, final AlertDialog progress)
            throws Exception {
        ApkSigner.Identity identity = ApkSigner.loadOrCreate(
                new File(getFilesDir(), "clone-signing.p12"),
                "repak-clone".toCharArray());
        ApkEditor.IconProvider iconProvider = null;
        if (iconBitmap != null) {
            iconProvider = new ApkEditor.IconProvider() {
                public byte[] render(int size, String format, int mode)
                        throws IOException {
                    return renderIcon(iconBitmap, size, format, mode);
                }
            };
        }
        ApkEditor.Progress stageProgress = new ApkEditor.Progress() {
            public void onStage(final String stage) {
                runOnUiThread(new Runnable() {
                    public void run() {
                        setProgressText(progress, stage);
                    }
                });
            }
        };

        File sharedDir = ShareFileProvider.sharedDir(this);
        String baseName = sanitize(newLabel) + "-" + sanitize(item.version);
        if (!item.isSplit()) {
            File output = new File(sharedDir, baseName + ".apk");
            ApkEditor.Options options = new ApkEditor.Options();
            options.oldPackage = item.pkg;
            options.newPackage = newPackage;
            options.newLabel = newLabel;
            options.icon = iconProvider;
            options.isBase = true;
            ApkEditor.Result result = ApkEditor.edit(
                    new File(item.info.sourceDir), output, options, identity,
                    stageProgress);
            showCloneNotes(result);
            return output;
        }

        // Split app: edit base + every split, bundle as .apks
        File tempDir = new File(getCacheDir(), "clone/" + System.currentTimeMillis());
        if (!tempDir.mkdirs() && !tempDir.isDirectory()) {
            throw new IOException("Could not create a temporary folder");
        }
        List<File> edited = new ArrayList<File>();
        List<String> entryNames = new ArrayList<String>();
        ApkEditor.Options baseOptions = new ApkEditor.Options();
        baseOptions.oldPackage = item.pkg;
        baseOptions.newPackage = newPackage;
        baseOptions.newLabel = newLabel;
        baseOptions.icon = iconProvider;
        baseOptions.isBase = true;
        File editedBase = new File(tempDir, "base.apk");
        ApkEditor.Result result = ApkEditor.edit(
                new File(item.info.sourceDir), editedBase, baseOptions, identity,
                stageProgress);
        showCloneNotes(result);
        edited.add(editedBase);
        entryNames.add("base.apk");
        for (String splitPath : item.splits) {
            File splitFile = new File(splitPath);
            ApkEditor.Options splitOptions = new ApkEditor.Options();
            splitOptions.oldPackage = item.pkg;
            splitOptions.newPackage = newPackage;
            splitOptions.newLabel = null;
            splitOptions.icon = null;
            splitOptions.isBase = false;
            File editedSplit = new File(tempDir, splitFile.getName());
            ApkEditor.edit(splitFile, editedSplit, splitOptions, identity,
                    stageProgress);
            edited.add(editedSplit);
            entryNames.add(splitFile.getName());
        }
        if (progress != null) {
            runOnUiThread(new Runnable() {
                public void run() {
                    setProgressText(progress, "Bundling .apks…");
                }
            });
        }
        File output = new File(sharedDir, baseName + ".apks");
        ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(
                new FileOutputStream(output)));
        try {
            byte[] buffer = new byte[65536];
            for (int i = 0; i < edited.size(); i++) {
                zip.putNextEntry(new ZipEntry(entryNames.get(i)));
                InputStream in = new BufferedInputStream(
                        new FileInputStream(edited.get(i)));
                try {
                    int read;
                    while ((read = in.read(buffer)) != -1) zip.write(buffer, 0, read);
                } finally {
                    in.close();
                }
                zip.closeEntry();
            }
        } finally {
            zip.close();
        }
        return output;
    }

    private void showCloneNotes(final ApkEditor.Result result) {
        if (result.notes.isEmpty()) return;
        final StringBuilder text = new StringBuilder();
        for (String note : result.notes) text.append("• ").append(note).append("\n");
        runOnUiThread(new Runnable() {
            public void run() {
                toast(text.toString().trim());
            }
        });
    }

    private byte[] renderIcon(Bitmap source, int size, String format, int mode)
            throws IOException {
        int target = Math.max(48, Math.min(512, size));
        Bitmap canvas = Bitmap.createBitmap(target, target, Bitmap.Config.ARGB_8888);
        Canvas graphics = new Canvas(canvas);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        if ("jpeg".equals(format)) graphics.drawColor(Color.WHITE);
        if (mode == ApkEditor.ICON_FULL) {
            graphics.drawBitmap(source, null, new Rect(0, 0, target, target), paint);
        } else if (mode == ApkEditor.ICON_PADDED) {
            int inner = (int) (target * 0.66);
            int offset = (target - inner) / 2;
            graphics.drawBitmap(source, null,
                    new Rect(offset, offset, offset + inner, offset + inner), paint);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Bitmap.CompressFormat compressFormat = Bitmap.CompressFormat.PNG;
        if ("webp".equals(format)) compressFormat = Bitmap.CompressFormat.WEBP;
        else if ("jpeg".equals(format)) compressFormat = Bitmap.CompressFormat.JPEG;
        if (!canvas.compress(compressFormat, 95, out)) {
            throw new IOException("Failed to create the icon image");
        }
        canvas.recycle();
        return out.toByteArray();
    }

    // ------------------------------------------------------- prepare/share

    private AlertDialog showProgress(String message) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        layout.setPadding(dp(24), dp(20), dp(24), dp(20));
        ProgressBar bar = new ProgressBar(this);
        bar.setIndeterminateTintList(ColorStateList.valueOf(colAccent));
        layout.addView(bar);
        TextView text = label(message, 14, colText, false);
        text.setPadding(dp(16), 0, 0, 0);
        text.setTag("progressText");
        layout.addView(text);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(layout)
                .setCancelable(false)
                .create();
        dialog.show();
        return dialog;
    }

    private void setProgressText(AlertDialog dialog, String message) {
        View text = dialog.getWindow() != null
                ? dialog.getWindow().getDecorView().findViewWithTag("progressText") : null;
        if (text instanceof TextView) ((TextView) text).setText(message);
    }

    private void prepareAndThen(final AppItem item, final int mode,
                                final AfterFile after) {
        final AlertDialog progress = showProgress("Preparing " + item.name + "…");
        new Thread(new Runnable() {
            public void run() {
                try {
                    final File file = prepareFileSync(item, mode);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            progress.dismiss();
                            after.run(file);
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            progress.dismiss();
                            toast("Failed to prepare file: " + e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private void shareSingle(final AppItem item, int mode) {
        prepareAndThen(item, mode, new AfterFile() {
            public void run(File file) {
                List<File> files = new ArrayList<File>();
                files.add(file);
                shareFiles(files, item.name + " v" + item.version);
            }
        });
    }

    private void shareSelf() {
        for (AppItem item : all) {
            if (item.pkg.equals(getPackageName())) {
                shareSingle(item, MODE_APK);
                return;
            }
        }
        toast("App list is still loading, try again in a moment");
    }

    private void shareSelected() {
        final List<AppItem> items = selectedItems();
        if (items.isEmpty()) return;
        final AlertDialog progress = showProgress(
                "Preparing " + items.size() + " apps…");
        new Thread(new Runnable() {
            public void run() {
                try {
                    final List<File> files = new ArrayList<File>();
                    for (int i = 0; i < items.size(); i++) {
                        final AppItem item = items.get(i);
                        final int index = i + 1;
                        runOnUiThread(new Runnable() {
                            public void run() {
                                setProgressText(progress, "Preparing " + item.name
                                        + " (" + index + "/" + items.size() + ")…");
                            }
                        });
                        files.add(prepareFileSync(item,
                                item.isSplit() ? MODE_BUNDLE : MODE_APK));
                    }
                    runOnUiThread(new Runnable() {
                        public void run() {
                            progress.dismiss();
                            shareFiles(files, items.size() + " apps");
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            progress.dismiss();
                            toast("Failed to prepare file: " + e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private void shareFiles(List<File> files, String title) {
        ArrayList<Uri> uris = new ArrayList<Uri>();
        for (File file : files) uris.add(ShareFileProvider.uriFor(this, file));
        Intent intent = new Intent(files.size() == 1
                ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
        String type = mimeFor(files.get(0));
        for (File file : files) {
            if (!mimeFor(file).equals(type)) type = "*/*";
        }
        intent.setType(type);
        if (files.size() == 1) intent.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        else intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        intent.putExtra(Intent.EXTRA_SUBJECT, title);
        intent.putExtra(Intent.EXTRA_TEXT, title);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        ClipData clip = ClipData.newUri(getContentResolver(), title, uris.get(0));
        for (int i = 1; i < uris.size(); i++) clip.addItem(new ClipData.Item(uris.get(i)));
        intent.setClipData(clip);
        Intent chooser = Intent.createChooser(intent, "Share via…");
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(chooser);
        } catch (Exception e) {
            toast("No app can receive this file");
        }
    }

    /** Copy/zip the APK(s) into cache/shared with a friendly file name. */
    private File prepareFileSync(AppItem item, int mode) throws IOException {
        File dir = ShareFileProvider.sharedDir(this);
        long cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000;
        File[] old = dir.listFiles();
        if (old != null) {
            for (File f : old) if (f.lastModified() < cutoff) f.delete();
        }
        String base = sanitize(item.name) + "-" + sanitize(item.version);
        File source = new File(item.info.sourceDir);
        if (mode == MODE_APK) {
            File dest = new File(dir, base + ".apk");
            if (dest.isFile() && dest.length() == source.length()) return dest;
            copyFile(source, dest);
            return dest;
        }
        File dest = new File(dir, base + (mode == MODE_BUNDLE ? ".apks" : ".zip"));
        long newestSource = source.lastModified();
        for (String split : item.splits) {
            newestSource = Math.max(newestSource, new File(split).lastModified());
        }
        if (dest.isFile() && dest.length() > 0 && dest.lastModified() >= newestSource) {
            return dest;
        }
        ZipOutputStream zip = new ZipOutputStream(
                new BufferedOutputStream(new FileOutputStream(dest)));
        try {
            if (!item.isSplit() && mode == MODE_ZIP) {
                addToZip(zip, source, base + ".apk");
            } else {
                addToZip(zip, source, "base.apk");
                Set<String> used = new HashSet<String>();
                used.add("base.apk");
                for (String split : item.splits) {
                    File splitFile = new File(split);
                    String entry = splitFile.getName();
                    int n = 2;
                    while (used.contains(entry)) {
                        entry = "split" + (n++) + "-" + splitFile.getName();
                    }
                    used.add(entry);
                    addToZip(zip, splitFile, entry);
                }
            }
        } finally {
            zip.close();
        }
        return dest;
    }

    private void addToZip(ZipOutputStream zip, File file, String entryName)
            throws IOException {
        ZipEntry entry = new ZipEntry(entryName);
        entry.setTime(file.lastModified());
        zip.putNextEntry(entry);
        InputStream in = new BufferedInputStream(new FileInputStream(file));
        try {
            copyStream(in, zip);
        } finally {
            in.close();
        }
        zip.closeEntry();
    }

    private void copyFile(File from, File to) throws IOException {
        InputStream in = new BufferedInputStream(new FileInputStream(from));
        try {
            OutputStream out = new BufferedOutputStream(new FileOutputStream(to));
            try {
                copyStream(in, out);
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }

    private void copyStream(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[128 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        out.flush();
    }

    // ---------------------------------------------------------------- backup

    private String backupFileName(AppItem item, File prepared) {
        String ext = prepared.getName().toLowerCase(Locale.ROOT).endsWith(".apks")
                ? ".apks" : ".apk";
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US)
                .format(new Date());
        return sanitize(item.name) + "-" + sanitize(item.version) + "-" + stamp + ext;
    }

    private void backupSingle(final AppItem item) {
        prepareAndThen(item, item.isSplit() ? MODE_BUNDLE : MODE_APK, new AfterFile() {
            public void run(File file) {
                saveToDownloads(file, "Backup", backupFileName(item, file));
            }
        });
    }

    private void backupSelected() {
        final List<AppItem> items = selectedItems();
        if (items.isEmpty()) return;
        final AlertDialog progress = showProgress(
                "Backing up " + items.size() + " apps…");
        new Thread(new Runnable() {
            public void run() {
                int done = 0;
                String error = null;
                for (int i = 0; i < items.size(); i++) {
                    final AppItem item = items.get(i);
                    final int index = i + 1;
                    runOnUiThread(new Runnable() {
                        public void run() {
                            setProgressText(progress, "Backup " + item.name
                                    + " (" + index + "/" + items.size() + ")…");
                        }
                    });
                    try {
                        File prepared = prepareFileSync(item,
                                item.isSplit() ? MODE_BUNDLE : MODE_APK);
                        saveToDownloadsSync(prepared, "Backup",
                                backupFileName(item, prepared));
                        done++;
                    } catch (Exception e) {
                        error = e.getMessage();
                    }
                }
                final int doneCount = done;
                final String finalError = error;
                runOnUiThread(new Runnable() {
                    public void run() {
                        progress.dismiss();
                        if (finalError != null) {
                            toast("Backup finished " + doneCount + "/" + items.size()
                                    + ". Failed: " + finalError);
                        } else {
                            toast("Backup " + doneCount
                                    + " apps saved to Download/Repak/Backup");
                        }
                        if (currentTab == TAB_BACKUP) loadBackups();
                    }
                });
            }
        }).start();
    }

    private void loadBackups() {
        new Thread(new Runnable() {
            public void run() {
                final List<BackupItem> loaded = new ArrayList<BackupItem>();
                if (Build.VERSION.SDK_INT >= 29) {
                    String[] projection = {
                            MediaStore.Downloads._ID,
                            MediaStore.Downloads.DISPLAY_NAME,
                            MediaStore.Downloads.SIZE,
                            MediaStore.Downloads.DATE_MODIFIED,
                            MediaStore.Downloads.RELATIVE_PATH};
                    String selection = MediaStore.Downloads.RELATIVE_PATH + " LIKE ? OR "
                            + MediaStore.Downloads.RELATIVE_PATH + " LIKE ?";
                    String[] args = {"Download/Repak/Backup%",
                            "Download/KirimAPK/Backup%"};
                    Cursor cursor = null;
                    try {
                        cursor = getContentResolver().query(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                projection, selection, args,
                                MediaStore.Downloads.DATE_MODIFIED + " DESC");
                        if (cursor != null) {
                            while (cursor.moveToNext()) {
                                BackupItem item = new BackupItem();
                                long id = cursor.getLong(0);
                                item.name = cursor.getString(1);
                                item.size = cursor.getLong(2);
                                item.modified = cursor.getLong(3) * 1000L;
                                item.uri = ContentUris.withAppendedId(
                                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, id);
                                item.name = repairBackupName(item.uri, item.name);
                                loaded.add(item);
                            }
                        }
                    } catch (Exception ignored) {
                    } finally {
                        if (cursor != null) cursor.close();
                    }
                }
                File fallbackDir = getExternalFilesDir("Backup");
                if (fallbackDir != null && fallbackDir.isDirectory()) {
                    File[] files = fallbackDir.listFiles();
                    if (files != null) {
                        for (File file : files) {
                            if (!file.isFile()) continue;
                            BackupItem item = new BackupItem();
                            item.name = file.getName();
                            item.size = file.length();
                            item.modified = file.lastModified();
                            item.file = file;
                            loaded.add(item);
                        }
                    }
                }
                Collections.sort(loaded, new Comparator<BackupItem>() {
                    public int compare(BackupItem a, BackupItem b) {
                        return Long.compare(b.modified, a.modified);
                    }
                });
                runOnUiThread(new Runnable() {
                    public void run() {
                        backups = loaded;
                        backupAdapter.notifyDataSetChanged();
                        backupEmptyText.setVisibility(backups.isEmpty()
                                ? View.VISIBLE : View.GONE);
                    }
                });
            }
        }).start();
    }

    private void showBackupDialog(final BackupItem item) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20), dp(8), dp(20), dp(12));
        TextView details = label(formatSize(item.size)
                + (item.modified > 0 ? " • " + new SimpleDateFormat(
                        "d MMM yyyy HH:mm", Locale.US)
                        .format(new Date(item.modified)) : ""),
                13, colMuted, false);
        details.setPadding(0, 0, 0, dp(12));
        layout.addView(details);
        final AlertDialog[] holder = new AlertDialog[1];
        addOption(layout, holder, "Install / restore this backup", true, new Action() {
            public void run() {
                installBackup(item);
            }
        });
        addOption(layout, holder, "Share this backup", false, new Action() {
            public void run() {
                shareBackup(item);
            }
        });
        addOption(layout, holder, "Delete this backup", false, new Action() {
            public void run() {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Delete backup?")
                        .setMessage(item.name)
                        .setPositiveButton("Delete", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface dialog, int which) {
                                deleteBackup(item);
                            }
                        })
                        .setNegativeButton("Cancel", null)
                        .show();
            }
        });
        holder[0] = new AlertDialog.Builder(this)
                .setTitle(item.name)
                .setView(layout)
                .setNegativeButton("Close", null)
                .create();
        holder[0].show();
    }

    private File copyBackupToCache(BackupItem item) throws IOException {
        File dir = new File(getCacheDir(), "install-input");
        if (!dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("Could not create a temporary folder");
        }
        File dest = new File(dir, stripBinSuffix(item.name));
        InputStream in;
        if (item.uri != null) {
            in = getContentResolver().openInputStream(item.uri);
            if (in == null) throw new IOException("Backup cannot be read");
        } else {
            in = new FileInputStream(item.file);
        }
        try {
            OutputStream out = new BufferedOutputStream(new FileOutputStream(dest));
            try {
                copyStream(new BufferedInputStream(in), out);
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
        return dest;
    }

    private void installBackup(final BackupItem item) {
        if (!Installer.canInstall(this)) {
            Installer.requestInstallPermission(this);
            return;
        }
        final AlertDialog progress = showProgress("Preparing restore…");
        new Thread(new Runnable() {
            public void run() {
                try {
                    File file = copyBackupToCache(item);
                    List<File> apks = Installer.extractApks(MainActivity.this, file);
                    Installer.install(MainActivity.this, apks);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            progress.dismiss();
                            toast("Installing backup, confirm on the next screen");
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            progress.dismiss();
                            toast("Restore failed: " + e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private void shareBackup(final BackupItem item) {
        if (item.uri != null) {
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType(mimeForName(item.name));
            intent.putExtra(Intent.EXTRA_STREAM, item.uri);
            intent.putExtra(Intent.EXTRA_SUBJECT, item.name);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.setClipData(ClipData.newUri(getContentResolver(), item.name, item.uri));
            Intent chooser = Intent.createChooser(intent, "Share via…");
            chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try {
                startActivity(chooser);
            } catch (Exception e) {
                toast("No app can receive this file");
            }
            return;
        }
        final AlertDialog progress = showProgress("Preparing backup…");
        new Thread(new Runnable() {
            public void run() {
                try {
                    File dest = new File(ShareFileProvider.sharedDir(MainActivity.this),
                            item.name);
                    copyFile(item.file, dest);
                    final List<File> files = new ArrayList<File>();
                    files.add(dest);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            progress.dismiss();
                            shareFiles(files, item.name);
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            progress.dismiss();
                            toast("Failed to prepare backup: " + e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private void deleteBackup(BackupItem item) {
        boolean deleted = false;
        try {
            if (item.uri != null) {
                deleted = getContentResolver().delete(item.uri, null, null) > 0;
            } else if (item.file != null) {
                deleted = item.file.delete();
            }
        } catch (Exception ignored) {
        }
        toast(deleted ? "Backup deleted" : "Failed to delete backup");
        loadBackups();
    }

    // --------------------------------------------------------------- install

    private void pickInstallFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/vnd.android.package-archive",
                "application/octet-stream",
                "application/zip"});
        try {
            startActivityForResult(intent, REQ_PICK_INSTALL_FILE);
        } catch (Exception e) {
            toast("Could not open the file picker");
        }
    }

    private String displayNameFor(Uri uri) {
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri, null, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (nameIndex >= 0) {
                    String name = cursor.getString(nameIndex);
                    if (name != null && name.length() > 0) return name;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        String segment = uri.getLastPathSegment();
        return segment != null ? new File(segment).getName() : "bundle.apks";
    }

    private void confirmInstallUri(final Uri uri) {
        final String name = displayNameFor(uri);
        new AlertDialog.Builder(this)
                .setTitle("Install this file?")
                .setMessage(name + "\n\nRepak will install it as an app. "
                        + "If this is a split bundle (.apks/.apkm/.xapk), all "
                        + "matching splits are installed together.")
                .setPositiveButton("Install", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        installFromUri(uri, name);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void installFromUri(final Uri uri, final String name) {
        if (!Installer.canInstall(this)) {
            Installer.requestInstallPermission(this);
            return;
        }
        final AlertDialog progress = showProgress("Preparing installation…");
        new Thread(new Runnable() {
            public void run() {
                try {
                    File dir = new File(getCacheDir(), "install-input");
                    if (!dir.mkdirs() && !dir.isDirectory()) {
                        throw new IOException("Could not create a temporary folder");
                    }
                    File dest = new File(dir, sanitizeFileName(name));
                    InputStream in = getContentResolver().openInputStream(uri);
                    if (in == null) throw new IOException("File cannot be read");
                    try {
                        OutputStream out = new BufferedOutputStream(
                                new FileOutputStream(dest));
                        try {
                            copyStream(new BufferedInputStream(in), out);
                        } finally {
                            out.close();
                        }
                    } finally {
                        in.close();
                    }
                    List<File> apks = Installer.extractApks(MainActivity.this, dest);
                    Installer.install(MainActivity.this, apks);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            progress.dismiss();
                            toast("Installing, confirm on the next screen");
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            progress.dismiss();
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle("Install failed")
                                    .setMessage(String.valueOf(e.getMessage()))
                                    .setPositiveButton("OK", null)
                                    .show();
                        }
                    });
                }
            }
        }).start();
    }

    private void installLocalFile(final File file) {
        if (!Installer.canInstall(this)) {
            Installer.requestInstallPermission(this);
            toast("The clone file is built. Enable the permission, then install "
                    + "from the Backup tab / saved file, or rebuild the clone.");
            return;
        }
        final AlertDialog progress = showProgress("Preparing installation…");
        new Thread(new Runnable() {
            public void run() {
                try {
                    List<File> apks = Installer.extractApks(MainActivity.this, file);
                    Installer.install(MainActivity.this, apks);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            progress.dismiss();
                            toast("Installing, confirm on the next screen");
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            progress.dismiss();
                            toast("Install failed: " + e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    // ------------------------------------------------------------------ save

    private void saveToDownloads(final File file, final String subfolder,
                                 final String displayName) {
        if (Build.VERSION.SDK_INT < 29) {
            pendingSaveFile = file;
            pendingSaveName = displayName != null ? displayName : file.getName();
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType(mimeFor(file));
            intent.putExtra(Intent.EXTRA_TITLE, pendingSaveName);
            try {
                startActivityForResult(intent, REQ_SAVE_DOCUMENT);
            } catch (Exception e) {
                toast("Could not open the file picker");
            }
            return;
        }
        final AlertDialog progress = showProgress("Saving "
                + (displayName != null ? displayName : file.getName()) + "…");
        new Thread(new Runnable() {
            public void run() {
                try {
                    final String path = saveToDownloadsSync(file, subfolder, displayName);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            progress.dismiss();
                            toast("Saved to " + path);
                            if (currentTab == TAB_BACKUP) loadBackups();
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            progress.dismiss();
                            toast("Failed to save: " + e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    /** Returns the user-visible path. Call from a background thread. */
    private String saveToDownloadsSync(File file, String subfolder,
                                       String displayName) throws IOException {
        String name = displayName != null ? displayName : file.getName();
        if (Build.VERSION.SDK_INT < 29) {
            File dir = getExternalFilesDir(subfolder.length() > 0 ? subfolder : "Saved");
            if (dir == null) throw new IOException("External storage is not available");
            if (!dir.mkdirs() && !dir.isDirectory()) {
                throw new IOException("Could not create folder");
            }
            File dest = new File(dir, name);
            copyFile(file, dest);
            return dest.getAbsolutePath();
        }
        String relativePath = Environment.DIRECTORY_DOWNLOADS + "/Repak"
                + (subfolder.length() > 0 ? "/" + subfolder : "");
        Uri uri = null;
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, name);
            String mime = mediaStoreMimeForName(name);
            if (mime != null) values.put(MediaStore.Downloads.MIME_TYPE, mime);
            values.put(MediaStore.Downloads.RELATIVE_PATH, relativePath);
            values.put(MediaStore.Downloads.IS_PENDING, 1);
            uri = getContentResolver().insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IOException("MediaStore rejected the file");
            OutputStream out = getContentResolver().openOutputStream(uri);
            if (out == null) throw new IOException("Could not write file");
            InputStream in = new BufferedInputStream(new FileInputStream(file));
            try {
                copyStream(in, out);
            } finally {
                in.close();
                out.close();
            }
            repairDisplayName(uri, name);
            ContentValues done = new ContentValues();
            done.put(MediaStore.Downloads.IS_PENDING, 0);
            getContentResolver().update(uri, done, null, null);
            String actual = repairDisplayName(uri, name);
            return relativePath + "/" + actual;
        } catch (IOException e) {
            if (uri != null) {
                try {
                    getContentResolver().delete(uri, null, null);
                } catch (Exception ignored) {
                }
            }
            throw e;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_PICK_INSTALL_FILE) {
            confirmInstallUri(uri);
        } else if (requestCode == REQ_PICK_ICON) {
            loadChosenIcon(uri);
        } else if (requestCode == REQ_SAVE_DOCUMENT && pendingSaveFile != null) {
            final File file = pendingSaveFile;
            final String name = pendingSaveName;
            pendingSaveFile = null;
            pendingSaveName = null;
            final AlertDialog progress = showProgress("Saving " + name + "…");
            new Thread(new Runnable() {
                public void run() {
                    try {
                        OutputStream out = getContentResolver()
                                .openOutputStream(uri, "wt");
                        if (out == null) throw new IOException("Could not write file");
                        InputStream in = new BufferedInputStream(
                                new FileInputStream(file));
                        try {
                            copyStream(in, out);
                        } finally {
                            in.close();
                            out.close();
                        }
                        runOnUiThread(new Runnable() {
                            public void run() {
                                progress.dismiss();
                                toast("Saved: " + name);
                            }
                        });
                    } catch (final Exception e) {
                        runOnUiThread(new Runnable() {
                            public void run() {
                                progress.dismiss();
                                toast("Failed to save: " + e.getMessage());
                            }
                        });
                    }
                }
            }).start();
        }
    }

    private void loadChosenIcon(final Uri uri) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    InputStream in = getContentResolver().openInputStream(uri);
                    if (in == null) throw new IOException("Image cannot be read");
                    Bitmap decoded;
                    try {
                        decoded = BitmapFactory.decodeStream(
                                new BufferedInputStream(in));
                    } finally {
                        in.close();
                    }
                    if (decoded == null) throw new IOException("Unknown image format");
                    int side = Math.min(decoded.getWidth(), decoded.getHeight());
                    int x = (decoded.getWidth() - side) / 2;
                    int y = (decoded.getHeight() - side) / 2;
                    Bitmap cropped = Bitmap.createBitmap(decoded, x, y, side, side);
                    final Bitmap scaled = side > 1024
                            ? Bitmap.createScaledBitmap(cropped, 1024, 1024, true)
                            : cropped;
                    runOnUiThread(new Runnable() {
                        public void run() {
                            chosenIcon = scaled;
                            if (editorIconPreview != null) {
                                editorIconPreview.setImageBitmap(scaled);
                            }
                            toast("New icon selected");
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            toast("Failed to load image: " + e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    // -------------------------------------------------------------- helpers

    private String mimeFor(File file) {
        return mimeForName(file.getName());
    }

    private String mimeForName(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".apk")) return "application/vnd.android.package-archive";
        if (lower.endsWith(".zip") || lower.endsWith(".apks")
                || lower.endsWith(".apkm") || lower.endsWith(".xapk")) {
            return "application/zip";
        }
        return "application/octet-stream";
    }

    /**
     * MIME type to declare to MediaStore, or null to let it infer from the
     * extension. Declaring application/octet-stream for .apks made some
     * OEM MediaProviders rename backups to .bin.
     */
    private String mediaStoreMimeForName(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".apk")) return "application/vnd.android.package-archive";
        if (lower.endsWith(".zip")) return "application/zip";
        return null;
    }

    private String queryDisplayName(Uri uri) {
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri,
                    new String[]{MediaStore.Downloads.DISPLAY_NAME},
                    null, null, null);
            if (cursor != null && cursor.moveToFirst()) return cursor.getString(0);
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        return null;
    }

    /** Force the stored display name back to the intended one if needed. */
    private String repairDisplayName(Uri uri, String intended) {
        String actual = queryDisplayName(uri);
        if (actual == null || actual.equals(intended)) {
            return actual != null ? actual : intended;
        }
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, intended);
            String mime = mediaStoreMimeForName(intended);
            if (mime != null) values.put(MediaStore.Downloads.MIME_TYPE, mime);
            getContentResolver().update(uri, values, null, null);
        } catch (Exception ignored) {
        }
        actual = queryDisplayName(uri);
        return actual != null ? actual : intended;
    }

    /** Strip a spurious .bin MediaStore appended after a known extension. */
    private String stripBinSuffix(String name) {
        if (name == null) return null;
        String lower = name.toLowerCase(Locale.ROOT);
        String[] known = {".apk.bin", ".apks.bin", ".apkm.bin", ".xapk.bin",
                ".zip.bin"};
        for (String suffix : known) {
            if (lower.endsWith(suffix)) {
                return name.substring(0, name.length() - 4);
            }
        }
        return name;
    }

    /** Rename a legacy .bin backup back to its real extension in place. */
    private String repairBackupName(Uri uri, String name) {
        String fixed = stripBinSuffix(name);
        if (fixed == null || fixed.equals(name)) return name;
        return repairDisplayName(uri, fixed);
    }

    private String sanitize(String s) {
        String out = s.replaceAll("[^A-Za-z0-9._-]+", "-")
                .replaceAll("^-+|-+$", "");
        if (out.length() > 60) out = out.substring(0, 60);
        return out.length() == 0 ? "app" : out;
    }

    private String sanitizeFileName(String name) {
        String out = name.replaceAll("[^A-Za-z0-9._-]+", "-");
        return out.length() == 0 ? "bundle.apks" : out;
    }

    private String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        String[] units = {"KB", "MB", "GB"};
        double value = bytes;
        int unit = -1;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }
        String text = String.format(Locale.US, "%.1f", value);
        if (text.endsWith(".0")) text = text.substring(0, text.length() - 2);
        return text + " " + units[unit];
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
