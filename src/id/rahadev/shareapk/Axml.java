package id.rahadev.shareapk;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Binary AndroidManifest.xml (AXML) patcher.
 *
 * Renames the package, display label and provider authorities / custom
 * permissions, without touching class names (activity/service/provider
 * android:name values are Java classes in the dex and must stay as-is).
 * Pure Java for desktop testing.
 */
public class Axml {

    public static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    public static class Attr {
        int namespace;
        int name;
        int rawValue;
        int dataType;
        int data;
        String nameStr;
        String nsStr;
        String valueStr; // resolved string value or null
    }

    public static class Element {
        int chunkIndex;
        String name;
        List<Attr> attrs = new ArrayList<Attr>();
        int parentChunkIndex = -1;

        Attr attr(String attrName) {
            for (Attr a : attrs) if (attrName.equals(a.nameStr)) return a;
            return null;
        }
    }

    public static class PatchResult {
        public byte[] bytes;
        public String oldPackage;
        public int iconResId;
        public int roundIconResId;
        public List<String> notes = new ArrayList<String>();
    }

    public static class DrawableRef {
        public String elementName;
        public int resId;
    }

    private static class Chunk {
        int offset;
        int size;
        int type;
        int headerSize;
    }

    private final byte[] data;
    private final List<Chunk> chunks = new ArrayList<Chunk>();
    private StringPool pool;
    private int poolChunkIndex = -1;
    private final List<Element> elements = new ArrayList<Element>();
    private final Map<Integer, Element> elementByChunk = new HashMap<Integer, Element>();

    public Axml(byte[] data) throws IOException {
        this.data = data;
        if (data.length < 8 || StringPool.u16(data, 0) != 0x0003) {
            throw new IOException("Not an AXML file");
        }
        int headerSize = StringPool.u16(data, 2);
        int offset = headerSize;
        while (offset + 8 <= data.length) {
            Chunk c = new Chunk();
            c.offset = offset;
            c.type = StringPool.u16(data, offset);
            c.headerSize = StringPool.u16(data, offset + 2);
            c.size = StringPool.u32(data, offset + 4);
            if (c.size < 8 || offset + c.size > data.length) break;
            if (c.type == 0x0001 && pool == null) {
                pool = StringPool.parse(data, offset);
                poolChunkIndex = chunks.size();
            }
            chunks.add(c);
            offset += c.size;
        }
        if (pool == null) throw new IOException("AXML without a string pool");
        parseElements();
    }

    private void parseElements() {
        List<Element> stack = new ArrayList<Element>();
        for (int i = 0; i < chunks.size(); i++) {
            Chunk c = chunks.get(i);
            if (c.type == 0x0102) { // start element
                Element el = new Element();
                el.chunkIndex = i;
                int nameIdx = StringPool.u32(data, c.offset + 20);
                el.name = pool.get(nameIdx);
                int attrStart = StringPool.u16(data, c.offset + 24);
                int attrSize = StringPool.u16(data, c.offset + 26);
                int attrCount = StringPool.u16(data, c.offset + 28);
                int attrsOffset = c.offset + 16 + attrStart;
                for (int a = 0; a < attrCount; a++) {
                    int p = attrsOffset + a * attrSize;
                    Attr attr = new Attr();
                    attr.namespace = StringPool.u32(data, p);
                    attr.name = StringPool.u32(data, p + 4);
                    attr.rawValue = StringPool.u32(data, p + 8);
                    attr.dataType = data[p + 15] & 0xFF;
                    attr.data = StringPool.u32(data, p + 16);
                    attr.nameStr = pool.get(attr.name);
                    attr.nsStr = pool.get(attr.namespace);
                    if (attr.dataType == 0x03) attr.valueStr = pool.get(attr.data);
                    else if (attr.rawValue != -1) attr.valueStr = pool.get(attr.rawValue);
                    el.attrs.add(attr);
                }
                if (!stack.isEmpty()) {
                    el.parentChunkIndex = stack.get(stack.size() - 1).chunkIndex;
                }
                elements.add(el);
                elementByChunk.put(i, el);
                stack.add(el);
            } else if (c.type == 0x0103) { // end element
                if (!stack.isEmpty()) stack.remove(stack.size() - 1);
            }
        }
    }

    /** Launcher activity chunk indices (MAIN + LAUNCHER intent-filter). */
    private Set<Integer> launcherActivityChunks() {
        Set<Integer> mainFilters = new HashSet<Integer>();
        Set<Integer> launcherFilters = new HashSet<Integer>();
        for (Element el : elements) {
            if (("action".equals(el.name) || "category".equals(el.name))
                    && el.parentChunkIndex >= 0) {
                Attr nameAttr = el.attr("name");
                if (nameAttr == null || nameAttr.valueStr == null) continue;
                if ("android.intent.action.MAIN".equals(nameAttr.valueStr)) {
                    mainFilters.add(el.parentChunkIndex);
                }
                if ("android.intent.category.LAUNCHER".equals(nameAttr.valueStr)) {
                    launcherFilters.add(el.parentChunkIndex);
                }
            }
        }
        Set<Integer> result = new HashSet<Integer>();
        for (Element el : elements) {
            if ("intent-filter".equals(el.name)
                    && mainFilters.contains(el.chunkIndex)
                    && launcherFilters.contains(el.chunkIndex)
                    && el.parentChunkIndex >= 0) {
                result.add(el.parentChunkIndex);
            }
        }
        return result;
    }

    public String rootElementName() {
        return elements.isEmpty() ? null : elements.get(0).name;
    }

    /** All android:drawable resource references, with their element names. */
    public List<DrawableRef> drawableRefs() {
        List<DrawableRef> refs = new ArrayList<DrawableRef>();
        for (Element el : elements) {
            Attr a = el.attr("drawable");
            if (a != null && (a.dataType == 0x01 || a.dataType == 0x02) && a.data != 0) {
                DrawableRef ref = new DrawableRef();
                ref.elementName = el.name;
                ref.resId = a.data;
                refs.add(ref);
            }
        }
        return refs;
    }

    private static class AttrMod {
        int attrIndex;
        int rawValue;
        int dataType;
        int data;
    }

    /**
     * Patch the manifest.
     *
     * @param expectedOldPackage package name from the installed app (may be null)
     * @param newPackage         new package name (equal to old = no rename)
     * @param newLabel           new display name, or null to keep
     * @param isBase             false for split APKs (label only lives in base)
     */
    public PatchResult patch(String expectedOldPackage, String newPackage,
                             String newLabel, boolean isBase) throws IOException {
        PatchResult result = new PatchResult();
        Map<Integer, List<AttrMod>> mods = new HashMap<Integer, List<AttrMod>>();
        Map<Integer, List<Attr>> additions = new HashMap<Integer, List<Attr>>();
        Set<Integer> launcherChunks = launcherActivityChunks();

        String oldPackage = expectedOldPackage;
        for (Element el : elements) {
            if ("manifest".equals(el.name)) {
                Attr pkg = el.attr("package");
                if (pkg != null && pkg.valueStr != null) oldPackage = pkg.valueStr;
            }
        }
        result.oldPackage = oldPackage;
        boolean renamePackage = oldPackage != null && newPackage != null
                && !oldPackage.equals(newPackage);

        for (Element el : elements) {
            String elName = el.name == null ? "" : el.name;
            for (int i = 0; i < el.attrs.size(); i++) {
                Attr a = el.attrs.get(i);
                String attrName = a.nameStr == null ? "" : a.nameStr;
                String value = a.valueStr;

                if ("manifest".equals(elName) && "package".equals(attrName)
                        && renamePackage) {
                    addStringMod(mods, el.chunkIndex, i, newPackage);
                    continue;
                }
                if ("application".equals(elName)) {
                    if ("icon".equals(attrName) && a.dataType == 0x01) result.iconResId = a.data;
                    if ("roundIcon".equals(attrName) && a.dataType == 0x01) {
                        result.roundIconResId = a.data;
                    }
                    if ("label".equals(attrName) && newLabel != null && isBase) {
                        addStringMod(mods, el.chunkIndex, i, newLabel);
                        continue;
                    }
                }
                if (("activity".equals(elName) || "activity-alias".equals(elName))
                        && "label".equals(attrName) && newLabel != null && isBase
                        && launcherChunks.contains(el.chunkIndex)) {
                    addStringMod(mods, el.chunkIndex, i, newLabel);
                    continue;
                }
                if (!renamePackage || value == null) continue;

                if ("provider".equals(elName) && "authorities".equals(attrName)) {
                    String replaced = replacePackagePrefix(value, oldPackage, newPackage, true);
                    if (!replaced.equals(value)) addStringMod(mods, el.chunkIndex, i, replaced);
                } else if (("permission".equals(elName)
                        || "permission-group".equals(elName)
                        || "permission-tree".equals(elName)
                        || "uses-permission".equals(elName)
                        || "uses-permission-sdk-23".equals(elName)
                        || "uses-permission-sdk-m".equals(elName))
                        && "name".equals(attrName)) {
                    String replaced = replacePackagePrefix(value, oldPackage, newPackage, false);
                    if (!replaced.equals(value)) addStringMod(mods, el.chunkIndex, i, replaced);
                } else if ("taskAffinity".equals(attrName)
                        || "sharedUserId".equals(attrName)) {
                    if (value.contains(oldPackage)) {
                        addStringMod(mods, el.chunkIndex, i,
                                value.replace(oldPackage, newPackage));
                    }
                } else if ("meta-data".equals(elName) && "value".equals(attrName)) {
                    if (value.equals(oldPackage)) {
                        addStringMod(mods, el.chunkIndex, i, newPackage);
                    } else if (value.startsWith(oldPackage + ".")
                            && (value.contains("provider") || value.contains("permission")
                            || value.contains("authorit"))) {
                        addStringMod(mods, el.chunkIndex, i,
                                newPackage + value.substring(oldPackage.length()));
                    }
                }
            }

            // Application without a label attribute: add one.
            if ("application".equals(elName) && newLabel != null && isBase
                    && el.attr("label") == null) {
                Attr add = new Attr();
                add.namespace = pool.getOrAdd(ANDROID_NS);
                add.name = pool.getOrAdd("label");
                int labelIdx = pool.getOrAdd(newLabel);
                add.rawValue = labelIdx;
                add.dataType = 0x03;
                add.data = labelIdx;
                List<Attr> list = additions.get(el.chunkIndex);
                if (list == null) {
                    list = new ArrayList<Attr>();
                    additions.put(el.chunkIndex, list);
                }
                list.add(add);
            }
        }

        result.bytes = rebuild(mods, additions);
        return result;
    }

    private String replacePackagePrefix(String value, String oldPackage,
                                        String newPackage, boolean semicolonList) {
        if (!semicolonList) {
            if (value.equals(oldPackage)) return newPackage;
            if (value.startsWith(oldPackage + ".")) {
                return newPackage + value.substring(oldPackage.length());
            }
            return value;
        }
        String[] parts = value.split(";");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) out.append(';');
            out.append(replacePackagePrefix(parts[i], oldPackage, newPackage, false));
        }
        return out.toString();
    }

    private void addStringMod(Map<Integer, List<AttrMod>> mods, int chunkIndex,
                              int attrIndex, String newValue) {
        int idx = pool.getOrAdd(newValue);
        AttrMod mod = new AttrMod();
        mod.attrIndex = attrIndex;
        mod.rawValue = idx;
        mod.dataType = 0x03;
        mod.data = idx;
        List<AttrMod> list = mods.get(chunkIndex);
        if (list == null) {
            list = new ArrayList<AttrMod>();
            mods.put(chunkIndex, list);
        }
        list.add(mod);
    }

    private byte[] rebuild(Map<Integer, List<AttrMod>> mods,
                           Map<Integer, List<Attr>> additions) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int headerSize = StringPool.u16(data, 2);
        out.write(data, 0, headerSize);
        for (int i = 0; i < chunks.size(); i++) {
            Chunk c = chunks.get(i);
            if (i == poolChunkIndex) {
                out.write(pool.build());
                continue;
            }
            List<AttrMod> chunkMods = mods.get(i);
            List<Attr> chunkAdds = additions.get(i);
            if ((chunkMods == null || chunkMods.isEmpty())
                    && (chunkAdds == null || chunkAdds.isEmpty())) {
                out.write(data, c.offset, c.size);
                continue;
            }
            byte[] chunkBytes = new byte[c.size];
            System.arraycopy(data, c.offset, chunkBytes, 0, c.size);
            int attrStart = StringPool.u16(chunkBytes, 24);
            int attrSize = StringPool.u16(chunkBytes, 26);
            int attrCount = StringPool.u16(chunkBytes, 28);
            int attrsOffset = 16 + attrStart;
            if (chunkMods != null) {
                for (AttrMod mod : chunkMods) {
                    int p = attrsOffset + mod.attrIndex * attrSize;
                    StringPool.putU32(chunkBytes, p + 8, mod.rawValue);
                    chunkBytes[p + 12] = 8; // typed value size
                    chunkBytes[p + 13] = 0;
                    chunkBytes[p + 14] = 0;
                    chunkBytes[p + 15] = (byte) mod.dataType;
                    StringPool.putU32(chunkBytes, p + 16, mod.data);
                }
            }
            if (chunkAdds != null && !chunkAdds.isEmpty()) {
                ByteArrayOutputStream grown = new ByteArrayOutputStream();
                int insertAt = attrsOffset + attrCount * attrSize;
                grown.write(chunkBytes, 0, insertAt);
                for (Attr add : chunkAdds) {
                    byte[] attrBytes = new byte[attrSize];
                    StringPool.putU32(attrBytes, 0, add.namespace);
                    StringPool.putU32(attrBytes, 4, add.name);
                    StringPool.putU32(attrBytes, 8, add.rawValue);
                    attrBytes[12] = 8;
                    attrBytes[15] = (byte) add.dataType;
                    StringPool.putU32(attrBytes, 16, add.data);
                    grown.write(attrBytes);
                }
                grown.write(chunkBytes, insertAt, chunkBytes.length - insertAt);
                chunkBytes = grown.toByteArray();
                StringPool.putU16(chunkBytes, 28, attrCount + chunkAdds.size());
                StringPool.putU32(chunkBytes, 4, chunkBytes.length);
            }
            out.write(chunkBytes);
        }
        byte[] result = out.toByteArray();
        StringPool.putU32(result, 4, result.length);
        return result;
    }
}
