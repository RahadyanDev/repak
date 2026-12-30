package id.rahadev.shareapk;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Minimal resources.arsc reader: resolves a resource ID to its file
 * path(s) across configurations, rewrites global-pool path strings and
 * the package name. Pure Java for desktop testing.
 */
public class Arsc {

    public static class ResValue {
        public int dataType;
        public int data;
        public String stringValue;
    }

    private final byte[] data;
    private final int headerSize;
    private StringPool globalPool;
    private int globalPoolOffset = -1;
    private int globalPoolSize;
    private final List<int[]> packageChunks = new ArrayList<int[]>(); // offset,size,id

    public Arsc(byte[] data) throws IOException {
        this.data = data;
        if (data.length < 12 || StringPool.u16(data, 0) != 0x0002) {
            throw new IOException("Not a resources.arsc file");
        }
        headerSize = StringPool.u16(data, 2);
        int offset = headerSize;
        while (offset + 8 <= data.length) {
            int type = StringPool.u16(data, offset);
            int size = StringPool.u32(data, offset + 4);
            if (size < 8 || offset + size > data.length) break;
            if (type == 0x0001 && globalPool == null) {
                globalPool = StringPool.parse(data, offset);
                globalPoolOffset = offset;
                globalPoolSize = size;
            } else if (type == 0x0200) {
                int id = StringPool.u32(data, offset + 8);
                packageChunks.add(new int[]{offset, size, id});
            }
            offset += size;
        }
        if (globalPool == null) throw new IOException("resources.arsc without a global pool");
    }

    /** All values of a resource across configurations. */
    public List<ResValue> resolve(int resId) {
        List<ResValue> values = new ArrayList<ResValue>();
        int packageId = (resId >>> 24) & 0xFF;
        int typeId = (resId >> 16) & 0xFF;
        int entryId = resId & 0xFFFF;
        for (int[] pkg : packageChunks) {
            if (pkg[2] != packageId) continue;
            int pkgOffset = pkg[0];
            int pkgEnd = pkgOffset + pkg[1];
            int pkgHeaderSize = StringPool.u16(data, pkgOffset + 2);
            int offset = pkgOffset + pkgHeaderSize;
            while (offset + 8 <= pkgEnd) {
                int type = StringPool.u16(data, offset);
                int size = StringPool.u32(data, offset + 4);
                if (size < 8 || offset + size > pkgEnd) break;
                if (type == 0x0201) { // ResTable_type
                    int chunkTypeId = data[offset + 8] & 0xFF;
                    if (chunkTypeId == typeId) {
                        ResValue value = readEntry(offset, entryId);
                        if (value != null) values.add(value);
                    }
                }
                offset += size;
            }
        }
        return values;
    }

    private ResValue readEntry(int typeChunkOffset, int entryId) {
        int typeHeaderSize = StringPool.u16(data, typeChunkOffset + 2);
        int entryCount = StringPool.u32(data, typeChunkOffset + 12);
        int entriesStart = StringPool.u32(data, typeChunkOffset + 16);
        if (entryId >= entryCount) return null;
        int entryOffset = StringPool.u32(data,
                typeChunkOffset + typeHeaderSize + entryId * 4);
        if (entryOffset == 0xFFFFFFFF) return null;
        int entryPos = typeChunkOffset + entriesStart + entryOffset;
        if (entryPos + 16 > data.length) return null;
        int flags = StringPool.u16(data, entryPos + 2);
        if ((flags & 0x0001) != 0) return null; // complex (bag) entry
        ResValue value = new ResValue();
        value.dataType = data[entryPos + 8 + 3] & 0xFF;
        value.data = StringPool.u32(data, entryPos + 8 + 4);
        if (value.dataType == 0x03) value.stringValue = globalPool.get(value.data);
        return value;
    }

    /** Distinct file paths a resource points to (string-typed values). */
    public List<String> resolvePaths(int resId) {
        Set<String> paths = new LinkedHashSet<String>();
        for (ResValue value : resolve(resId)) {
            if (value.stringValue != null && value.stringValue.length() > 0) {
                paths.add(value.stringValue);
            }
        }
        return new ArrayList<String>(paths);
    }

    /**
     * Rebuild with global-pool strings replaced (old path -> new path)
     * and, when given, the package name updated in every package chunk.
     */
    public byte[] rebuild(Map<String, String> stringReplacements,
                          String newPackageName) throws IOException {
        if (stringReplacements != null) {
            for (int i = 0; i < globalPool.strings.size(); i++) {
                String replacement = stringReplacements.get(globalPool.strings.get(i));
                if (replacement != null) globalPool.strings.set(i, replacement);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(data, 0, headerSize);
        int offset = headerSize;
        while (offset + 8 <= data.length) {
            int type = StringPool.u16(data, offset);
            int size = StringPool.u32(data, offset + 4);
            if (size < 8 || offset + size > data.length) {
                out.write(data, offset, data.length - offset);
                break;
            }
            if (offset == globalPoolOffset) {
                out.write(globalPool.build());
            } else if (type == 0x0200 && newPackageName != null) {
                byte[] chunk = new byte[size];
                System.arraycopy(data, offset, chunk, 0, size);
                // Package name: char16[128] at offset 12 in the chunk.
                for (int i = 0; i < 128; i++) {
                    char ch = i < newPackageName.length()
                            ? newPackageName.charAt(i) : 0;
                    StringPool.putU16(chunk, 12 + i * 2, ch);
                }
                out.write(chunk);
            } else {
                out.write(data, offset, size);
            }
            offset += size;
        }
        byte[] result = out.toByteArray();
        StringPool.putU32(result, 4, result.length);
        return result;
    }
}
