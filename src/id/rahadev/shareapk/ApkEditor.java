package id.rahadev.shareapk;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Rewrites an APK with a new package name / display label / icon and
 * re-signs it. Works for base APKs and split APKs alike (label and icon
 * only apply to the base). Pure Java for desktop testing; the icon
 * rendering itself is supplied by the caller.
 */
public class ApkEditor {

    public static final int ICON_FULL = 0;
    public static final int ICON_PADDED = 1;
    public static final int ICON_TRANSPARENT = 2;

    public interface IconProvider {
        /** Render the chosen icon. format: "png", "webp" or "jpeg". */
        byte[] render(int size, String format, int mode) throws IOException;
    }

    public interface Progress {
        void onStage(String stage);
    }

    public static class Options {
        public String oldPackage;
        public String newPackage;
        public String newLabel; // null = keep
        public IconProvider icon; // null = keep original icon
        public boolean isBase = true;
    }

    public static class Result {
        public List<String> notes = new ArrayList<String>();
        public boolean iconChanged;
    }

    public static Result edit(File input, File output, Options options,
                              ApkSigner.Identity identity, Progress progress)
            throws Exception {
        Result result = new Result();
        ZipIO zip = new ZipIO(input);

        ZipIO.Entry manifestEntry = zip.get("AndroidManifest.xml");
        if (manifestEntry == null) throw new IOException("AndroidManifest.xml tidak ditemukan");
        if (progress != null) progress.onStage("Mengubah manifest…");
        Axml axml = new Axml(zip.readEntry(manifestEntry));
        Axml.PatchResult patched = axml.patch(options.oldPackage,
                options.newPackage, options.newLabel, options.isBase);

        Map<String, byte[]> replacements = new HashMap<String, byte[]>();
        Map<String, byte[]> additions = new LinkedHashMap<String, byte[]>();
        replacements.put("AndroidManifest.xml", patched.bytes);

        ZipIO.Entry arscEntry = zip.get("resources.arsc");
        Arsc arsc = arscEntry != null ? new Arsc(zip.readEntry(arscEntry)) : null;
        Map<String, String> arscPathReplacements = new HashMap<String, String>();

        if (options.icon != null && options.isBase) {
            if (progress != null) progress.onStage("Mengganti icon…");
            if (arsc == null) {
                result.notes.add("Icon tidak diganti: resources.arsc tidak ada");
            } else {
                IconPlanner planner = new IconPlanner(zip, arsc, options.icon,
                        replacements, additions, arscPathReplacements, result);
                planner.planIcon(patched.iconResId);
                if (patched.roundIconResId != 0
                        && patched.roundIconResId != patched.iconResId) {
                    planner.planIcon(patched.roundIconResId);
                }
                if (!result.iconChanged) {
                    result.notes.add("Icon tidak berhasil diganti (format icon aplikasi ini tidak didukung)");
                }
            }
        }

        boolean packageChanged = patched.oldPackage != null
                && options.newPackage != null
                && !patched.oldPackage.equals(options.newPackage);
        if (arsc != null && (packageChanged || !arscPathReplacements.isEmpty())) {
            replacements.put("resources.arsc", arsc.rebuild(
                    arscPathReplacements, packageChanged ? options.newPackage : null));
        }

        if (progress != null) progress.onStage("Menulis ulang APK…");
        File unsigned = new File(output.getParentFile(),
                output.getName() + ".unsigned.tmp");
        ZipIO.Writer writer = new ZipIO.Writer(unsigned);
        Set<String> written = new HashSet<String>();
        for (ZipIO.Entry entry : zip.entries()) {
            if (isSignatureEntry(entry.name)) continue;
            if (written.contains(entry.name)) continue;
            written.add(entry.name);
            byte[] replacement = replacements.get(entry.name);
            if (replacement != null) {
                if ("resources.arsc".equals(entry.name)) {
                    writer.addStored(entry.name, replacement, 4,
                            entry.dosTime, entry.dosDate);
                } else if ("AndroidManifest.xml".equals(entry.name)) {
                    writer.addDeflated(entry.name, replacement,
                            entry.dosTime, entry.dosDate);
                } else {
                    writer.addStored(entry.name, replacement, 4,
                            entry.dosTime, entry.dosDate);
                }
            } else {
                int align = 4;
                if (entry.name.endsWith(".so")) align = 4096;
                writer.addRaw(input, entry, align);
            }
        }
        for (Map.Entry<String, byte[]> addition : additions.entrySet()) {
            if (written.contains(addition.getKey())) continue;
            writer.addStored(addition.getKey(), addition.getValue(), 4, 0, 0x21);
        }
        writer.finish();

        if (progress != null) progress.onStage("Menandatangani APK…");
        try {
            ApkSigner.sign(unsigned, output, identity);
        } finally {
            unsigned.delete();
        }
        return result;
    }

    private static boolean isSignatureEntry(String name) {
        String upper = name.toUpperCase();
        if (!upper.startsWith("META-INF/")) return false;
        String rest = upper.substring("META-INF/".length());
        if (rest.contains("/")) return false;
        return rest.equals("MANIFEST.MF") || rest.endsWith(".SF")
                || rest.endsWith(".RSA") || rest.endsWith(".DSA")
                || rest.endsWith(".EC");
    }

    // ------------------------------------------------------------ icon plan

    private static class IconPlanner {
        private final ZipIO zip;
        private final Arsc arsc;
        private final IconProvider provider;
        private final Map<String, byte[]> replacements;
        private final Map<String, byte[]> additions;
        private final Map<String, String> arscPathReplacements;
        private final Result result;
        private final Set<String> handledPaths = new HashSet<String>();
        private int additionCounter;

        IconPlanner(ZipIO zip, Arsc arsc, IconProvider provider,
                    Map<String, byte[]> replacements,
                    Map<String, byte[]> additions,
                    Map<String, String> arscPathReplacements, Result result) {
            this.zip = zip;
            this.arsc = arsc;
            this.provider = provider;
            this.replacements = replacements;
            this.additions = additions;
            this.arscPathReplacements = arscPathReplacements;
            this.result = result;
        }

        void planIcon(int resId) throws IOException {
            if (resId == 0) return;
            for (String path : arsc.resolvePaths(resId)) {
                planPath(path, ApkEditor.ICON_FULL, 0);
            }
        }

        private void planPath(String path, int mode, int depth) throws IOException {
            if (depth > 4) return;
            String lower = path.toLowerCase();
            if (isRaster(lower)) {
                replaceRaster(path, mode);
            } else if (lower.endsWith(".xml")) {
                planXml(path, mode, depth);
            }
        }

        private boolean isRaster(String lower) {
            return lower.endsWith(".png") || lower.endsWith(".webp")
                    || lower.endsWith(".jpg") || lower.endsWith(".jpeg");
        }

        private String formatOf(String lower) {
            if (lower.endsWith(".webp")) return "webp";
            if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "jpeg";
            return "png";
        }

        private void replaceRaster(String path, int mode) throws IOException {
            String key = path + "#" + mode;
            if (handledPaths.contains(path)) {
                // A full-bleed replacement wins over transparent/padded.
                if (mode != ApkEditor.ICON_FULL) return;
                if (handledPaths.contains(key)) return;
            }
            handledPaths.add(path);
            handledPaths.add(key);
            int size = existingImageSize(path);
            replacements.put(path, provider.render(size, formatOf(path.toLowerCase()), mode));
            result.iconChanged = true;
        }

        private void planXml(String path, int mode, int depth) throws IOException {
            ZipIO.Entry entry = zip.get(path);
            if (entry == null) return;
            Axml xml;
            try {
                xml = new Axml(zip.readEntry(entry));
            } catch (IOException e) {
                return;
            }
            String root = xml.rootElementName();
            List<Axml.DrawableRef> refs = xml.drawableRefs();
            if ("adaptive-icon".equals(root)) {
                List<String> bgPaths = new ArrayList<String>();
                List<String> fgPaths = new ArrayList<String>();
                for (Axml.DrawableRef ref : refs) {
                    List<String> paths = arsc.resolvePaths(ref.resId);
                    if ("background".equals(ref.elementName)) bgPaths.addAll(paths);
                    else if ("foreground".equals(ref.elementName)
                            || "monochrome".equals(ref.elementName)) fgPaths.addAll(paths);
                }
                boolean bgHasRaster = false;
                for (String p : bgPaths) if (isRaster(p.toLowerCase())) bgHasRaster = true;
                if (bgHasRaster) {
                    // Image fills the background layer; foreground cleared.
                    for (String p : bgPaths) planPath(p, ApkEditor.ICON_FULL, depth + 1);
                    for (String p : fgPaths) {
                        if (isRaster(p.toLowerCase())) {
                            replaceRaster(p, ApkEditor.ICON_TRANSPARENT);
                        } else if (p.toLowerCase().endsWith(".xml")) {
                            redirectToAdded(p, ApkEditor.ICON_TRANSPARENT);
                        }
                    }
                } else {
                    // Background is a color/vector: padded image as foreground.
                    boolean done = false;
                    for (String p : fgPaths) {
                        if (isRaster(p.toLowerCase())) {
                            replaceRaster(p, ApkEditor.ICON_PADDED);
                            done = true;
                        } else if (p.toLowerCase().endsWith(".xml")) {
                            redirectToAdded(p, ApkEditor.ICON_PADDED);
                            done = true;
                        }
                    }
                    if (!done) {
                        for (String p : bgPaths) {
                            if (p.toLowerCase().endsWith(".xml")) {
                                redirectToAdded(p, ApkEditor.ICON_FULL);
                            }
                        }
                    }
                }
            } else {
                // Vector / layer-list / selector icon: point the resource
                // at a new PNG we add to the APK.
                redirectToAdded(path, mode);
            }
        }

        private void redirectToAdded(String oldPath, int mode) throws IOException {
            if (arscPathReplacements.containsKey(oldPath)) return;
            String newPath;
            do {
                newPath = "res/drawable-nodpi/repak_icon_" + (additionCounter++) + ".png";
            } while (zip.get(newPath) != null || additions.containsKey(newPath));
            arscPathReplacements.put(oldPath, newPath);
            additions.put(newPath, provider.render(192, "png", mode));
            result.iconChanged = true;
        }

        private int existingImageSize(String path) {
            try {
                ZipIO.Entry entry = zip.get(path);
                if (entry == null) return 192;
                byte[] data = zip.readEntry(entry);
                int size = parseImageSize(data);
                return size > 0 ? Math.max(48, Math.min(512, size)) : 192;
            } catch (Exception e) {
                return 192;
            }
        }

        private int parseImageSize(byte[] d) {
            // PNG IHDR
            if (d.length > 24 && (d[0] & 0xFF) == 0x89 && d[1] == 'P') {
                int width = ((d[16] & 0xFF) << 24) | ((d[17] & 0xFF) << 16)
                        | ((d[18] & 0xFF) << 8) | (d[19] & 0xFF);
                return width;
            }
            // JPEG SOF0/SOF2
            if (d.length > 4 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8) {
                int pos = 2;
                while (pos + 9 < d.length) {
                    if ((d[pos] & 0xFF) != 0xFF) break;
                    int marker = d[pos + 1] & 0xFF;
                    int len = ((d[pos + 2] & 0xFF) << 8) | (d[pos + 3] & 0xFF);
                    if (marker == 0xC0 || marker == 0xC2) {
                        return ((d[pos + 7] & 0xFF) << 8) | (d[pos + 8] & 0xFF);
                    }
                    pos += 2 + len;
                }
            }
            // WebP VP8X
            if (d.length > 30 && d[0] == 'R' && d[8] == 'W' && d[12] == 'V') {
                if (d[15] == 'X') {
                    int width = (d[24] & 0xFF) | ((d[25] & 0xFF) << 8)
                            | ((d[26] & 0xFF) << 16);
                    return width + 1;
                }
                if (d[15] == 'L') {
                    int bits = (d[21] & 0xFF) | ((d[22] & 0xFF) << 8);
                    return (bits & 0x3FFF) + 1;
                }
            }
            return 0;
        }
    }
}
