package id.rahadev.shareapk;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Installer for .apk and split bundles (.apks / .apkm / .xapk / .zip
 * containing APKs) using PackageInstaller sessions — the same mechanism
 * SAI uses, so split apps install correctly in one go.
 */
public class Installer {

    public interface Callback {
        void onStage(String stage);
        void onError(String message);
    }

    public static final String ACTION_INSTALL_RESULT =
            "id.rahadev.shareapk.INSTALL_RESULT";

    /** Extract a bundle file into individual APK files ready to install. */
    public static List<File> extractApks(Context context, File bundle)
            throws IOException {
        String name = bundle.getName().toLowerCase(Locale.ROOT);
        List<File> apks = new ArrayList<File>();
        if (name.endsWith(".apk")) {
            apks.add(bundle);
            return apks;
        }
        File dir = new File(context.getCacheDir(),
                "install/" + System.currentTimeMillis());
        if (!dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("Tidak bisa membuat folder sementara");
        }
        extractZip(bundle, dir, apks, 0);
        if (apks.isEmpty()) {
            throw new IOException("Tidak ada file .apk di dalam bundle ini");
        }
        return filterSplits(context, apks);
    }

    private static void extractZip(File zipFile, File dir, List<File> apks,
                                   int depth) throws IOException {
        ZipInputStream zip = new ZipInputStream(
                new BufferedInputStream(new FileInputStream(zipFile)));
        try {
            ZipEntry entry;
            byte[] buffer = new byte[65536];
            while ((entry = zip.getNextEntry()) != null) {
                String entryName = new File(entry.getName()).getName();
                String lower = entryName.toLowerCase(Locale.ROOT);
                boolean isApk = lower.endsWith(".apk");
                boolean isNestedBundle = depth == 0 && (lower.endsWith(".apks")
                        || lower.endsWith(".apkm") || lower.endsWith(".xapk"));
                if (!isApk && !isNestedBundle) continue;
                File out = uniqueFile(dir, entryName);
                OutputStream os = new BufferedOutputStream(new FileOutputStream(out));
                try {
                    int read;
                    while ((read = zip.read(buffer)) != -1) os.write(buffer, 0, read);
                } finally {
                    os.close();
                }
                if (isApk) apks.add(out);
                else extractZip(out, dir, apks, depth + 1);
            }
        } finally {
            zip.close();
        }
    }

    private static File uniqueFile(File dir, String name) {
        File file = new File(dir, name);
        int counter = 2;
        String base = name;
        String ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            base = name.substring(0, dot);
            ext = name.substring(dot);
        }
        while (file.exists()) {
            file = new File(dir, base + "-" + (counter++) + ext);
        }
        return file;
    }

    /**
     * Drop split APKs that clearly do not match this device (other CPU
     * architectures, densities, languages) — bundles from APKPure/APKMirror
     * often contain every variant, and PackageInstaller rejects mismatches.
     */
    static List<File> filterSplits(Context context, List<File> apks) {
        Set<String> supportedAbis = new HashSet<String>();
        for (String abi : Build.SUPPORTED_ABIS) {
            supportedAbis.add(abi.replace('-', '_').toLowerCase(Locale.ROOT));
        }
        String[] knownAbis = {"arm64_v8a", "armeabi_v7a", "armeabi", "x86_64", "x86"};
        String[] densities = {"ldpi", "mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi", "tvdpi"};
        int dpi = context.getResources().getDisplayMetrics().densityDpi;
        String deviceDensity = dpi <= 120 ? "ldpi" : dpi <= 160 ? "mdpi"
                : dpi <= 240 ? "hdpi" : dpi <= 320 ? "xhdpi"
                : dpi <= 480 ? "xxhdpi" : "xxxhdpi";
        String language = Locale.getDefault().getLanguage().toLowerCase(Locale.ROOT);

        List<File> kept = new ArrayList<File>();
        for (File apk : apks) {
            String name = apk.getName().toLowerCase(Locale.ROOT);
            String qualifier = configQualifier(name);
            if (qualifier == null) {
                kept.add(apk);
                continue;
            }
            if (Arrays.asList(knownAbis).contains(qualifier)) {
                if (supportedAbis.contains(qualifier)) kept.add(apk);
            } else if (Arrays.asList(densities).contains(qualifier)) {
                if (qualifier.equals(deviceDensity)) kept.add(apk);
            } else if (qualifier.equals("nodpi") || qualifier.equals("anydpi")) {
                kept.add(apk);
            } else if (qualifier.length() == 2 || qualifier.length() == 3
                    || qualifier.matches("[a-z]{2,3}_[a-z]{2}")) {
                String lang = qualifier.split("_")[0];
                if (lang.equals(language) || lang.equals("en")) kept.add(apk);
            } else {
                kept.add(apk);
            }
        }
        return kept.isEmpty() ? apks : kept;
    }

    /** "config.arm64_v8a.apk" / "split_config.en.apk" -> qualifier, else null. */
    private static String configQualifier(String fileName) {
        String name = fileName;
        if (name.endsWith(".apk")) name = name.substring(0, name.length() - 4);
        int configIndex = name.indexOf("config.");
        if (configIndex < 0) return null;
        String qualifier = name.substring(configIndex + "config.".length());
        if (qualifier.contains(".")) return null;
        return qualifier;
    }

    public static boolean canInstall(Activity activity) {
        return activity.getPackageManager().canRequestPackageInstalls();
    }

    public static void requestInstallPermission(final Activity activity) {
        new AlertDialog.Builder(activity)
                .setTitle("Izin install aplikasi")
                .setMessage("Repak perlu izin \"Install aplikasi tidak dikenal\" "
                        + "supaya bisa memasang file .apk / .apks. "
                        + "Aktifkan untuk Repak di halaman berikutnya.")
                .setPositiveButton("Buka pengaturan", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        Intent intent = new Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + activity.getPackageName()));
                        activity.startActivity(intent);
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    /**
     * Install one or more APK files (base + splits) in a single session.
     * Runs file IO on the calling thread — call from a background thread.
     * The result arrives in MainActivity via ACTION_INSTALL_RESULT.
     */
    public static void install(Activity activity, List<File> apkFiles)
            throws IOException {
        PackageInstaller installer = activity.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(
                    PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        }
        int sessionId = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(sessionId);
        try {
            byte[] buffer = new byte[65536];
            for (File apk : apkFiles) {
                OutputStream out = session.openWrite(apk.getName(), 0, apk.length());
                InputStream in = new BufferedInputStream(new FileInputStream(apk));
                try {
                    int read;
                    while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                    session.fsync(out);
                } finally {
                    in.close();
                    out.close();
                }
            }
            Intent resultIntent = new Intent(activity, MainActivity.class);
            resultIntent.setAction(ACTION_INSTALL_RESULT);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent pendingIntent = PendingIntent.getActivity(
                    activity, sessionId, resultIntent, flags);
            session.commit(pendingIntent.getIntentSender());
        } catch (IOException e) {
            try {
                session.abandon();
            } catch (Exception ignored) {
            }
            throw e;
        } finally {
            session.close();
        }
    }

    public static String describeStatus(int status, String message) {
        String base;
        switch (status) {
            case PackageInstaller.STATUS_SUCCESS:
                base = "Berhasil diinstal";
                break;
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                base = "Instalasi dibatalkan";
                break;
            case PackageInstaller.STATUS_FAILURE_BLOCKED:
                base = "Instalasi diblokir sistem";
                break;
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
                base = "Konflik dengan aplikasi yang sudah terinstall "
                        + "(mungkin beda tanda tangan — uninstall dulu versi lamanya)";
                break;
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                base = "Tidak kompatibel dengan HP ini";
                break;
            case PackageInstaller.STATUS_FAILURE_INVALID:
                base = "File APK/bundle tidak valid atau split-nya tidak lengkap";
                break;
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                base = "Penyimpanan tidak cukup";
                break;
            default:
                base = "Instalasi gagal (status " + status + ")";
                break;
        }
        if (message != null && message.length() > 0
                && status != PackageInstaller.STATUS_SUCCESS) {
            base += "\n" + message;
        }
        return base;
    }
}
