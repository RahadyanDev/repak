package id.rahadev.shareapk;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.util.ArrayList;
import java.util.List;

/**
 * Android binary string pool (ResStringPool) reader/writer.
 * Pure Java so it can be unit-tested on a desktop JVM.
 */
public class StringPool {
    public final List<String> strings = new ArrayList<String>();
    public boolean utf8;
    public int styleCount;
    public int[] styleOffsets = new int[0];
    public byte[] styleData = new byte[0];
    public int chunkSize;

    static int u16(byte[] d, int off) {
        return (d[off] & 0xFF) | ((d[off + 1] & 0xFF) << 8);
    }

    static int u32(byte[] d, int off) {
        return (d[off] & 0xFF) | ((d[off + 1] & 0xFF) << 8)
                | ((d[off + 2] & 0xFF) << 16) | ((d[off + 3] & 0xFF) << 24);
    }

    static void putU16(byte[] d, int off, int v) {
        d[off] = (byte) v;
        d[off + 1] = (byte) (v >> 8);
    }

    static void putU32(byte[] d, int off, int v) {
        d[off] = (byte) v;
        d[off + 1] = (byte) (v >> 8);
        d[off + 2] = (byte) (v >> 16);
        d[off + 3] = (byte) (v >> 24);
    }

    public static StringPool parse(byte[] data, int offset) throws IOException {
        int type = u16(data, offset);
        int headerSize = u16(data, offset + 2);
        int size = u32(data, offset + 4);
        if (type != 0x0001) throw new IOException("Bukan string pool: 0x" + Integer.toHexString(type));
        StringPool pool = new StringPool();
        pool.chunkSize = size;
        int stringCount = u32(data, offset + 8);
        pool.styleCount = u32(data, offset + 12);
        int flags = u32(data, offset + 16);
        int stringsStart = u32(data, offset + 20);
        int stylesStart = u32(data, offset + 24);
        pool.utf8 = (flags & 0x100) != 0;

        for (int i = 0; i < stringCount; i++) {
            int rel = u32(data, offset + headerSize + i * 4);
            int p = offset + stringsStart + rel;
            if (pool.utf8) {
                int[] pos = new int[]{p};
                readUtf8Length(data, pos); // UTF-16 length, not needed
                int byteLen = readUtf8Length(data, pos);
                pool.strings.add(new String(data, pos[0], byteLen, "UTF-8"));
            } else {
                int len = u16(data, p);
                p += 2;
                if ((len & 0x8000) != 0) {
                    int len2 = u16(data, p);
                    p += 2;
                    len = ((len & 0x7FFF) << 16) | len2;
                }
                pool.strings.add(new String(data, p, len * 2, "UTF-16LE"));
            }
        }
        if (pool.styleCount > 0) {
            pool.styleOffsets = new int[pool.styleCount];
            for (int i = 0; i < pool.styleCount; i++) {
                pool.styleOffsets[i] = u32(data,
                        offset + headerSize + stringCount * 4 + i * 4);
            }
            if (stylesStart > 0 && stylesStart < size) {
                pool.styleData = new byte[size - stylesStart];
                System.arraycopy(data, offset + stylesStart, pool.styleData, 0,
                        pool.styleData.length);
            }
        }
        return pool;
    }

    private static int readUtf8Length(byte[] data, int[] pos) {
        int first = data[pos[0]++] & 0xFF;
        if ((first & 0x80) != 0) {
            int second = data[pos[0]++] & 0xFF;
            return ((first & 0x7F) << 8) | second;
        }
        return first;
    }

    private static void writeUtf8Length(ByteArrayOutputStream out, int len) {
        if (len >= 0x80) {
            out.write(0x80 | (len >> 8));
            out.write(len & 0xFF);
        } else {
            out.write(len);
        }
    }

    public int getOrAdd(String s) {
        int idx = strings.indexOf(s);
        if (idx >= 0) return idx;
        strings.add(s);
        return strings.size() - 1;
    }

    public String get(int index) {
        if (index < 0 || index >= strings.size()) return null;
        return strings.get(index);
    }

    public byte[] build() throws IOException {
        ByteArrayOutputStream blob = new ByteArrayOutputStream();
        int[] offsets = new int[strings.size()];
        for (int i = 0; i < strings.size(); i++) {
            String s = strings.get(i);
            offsets[i] = blob.size();
            if (utf8) {
                byte[] bytes = s.getBytes("UTF-8");
                writeUtf8Length(blob, s.length());
                writeUtf8Length(blob, bytes.length);
                blob.write(bytes);
                blob.write(0);
            } else {
                int len = s.length();
                if (len >= 0x8000) {
                    blob.write((0x8000 | (len >> 16)) & 0xFF);
                    blob.write(((0x8000 | (len >> 16)) >> 8) & 0xFF);
                    blob.write(len & 0xFF);
                    blob.write((len >> 8) & 0xFF);
                } else {
                    blob.write(len & 0xFF);
                    blob.write((len >> 8) & 0xFF);
                }
                blob.write(s.getBytes("UTF-16LE"));
                blob.write(0);
                blob.write(0);
            }
        }
        int headerSize = 28;
        int stringsStart = headerSize + strings.size() * 4 + styleCount * 4;
        byte[] stringBytes = blob.toByteArray();
        int stylesStart = 0;
        int total = stringsStart + stringBytes.length;
        if (styleData.length > 0) {
            int pad = (4 - (total % 4)) % 4;
            stylesStart = total + pad;
            total = stylesStart + styleData.length;
        }
        int chunkPad = (4 - (total % 4)) % 4;
        total += chunkPad;

        byte[] out = new byte[total];
        putU16(out, 0, 0x0001);
        putU16(out, 2, headerSize);
        putU32(out, 4, total);
        putU32(out, 8, strings.size());
        putU32(out, 12, styleCount);
        putU32(out, 16, utf8 ? 0x100 : 0); // sorted flag cleared: order may change
        putU32(out, 20, stringsStart);
        putU32(out, 24, stylesStart);
        for (int i = 0; i < offsets.length; i++) {
            putU32(out, headerSize + i * 4, offsets[i]);
        }
        for (int i = 0; i < styleCount; i++) {
            putU32(out, headerSize + strings.size() * 4 + i * 4,
                    i < styleOffsets.length ? styleOffsets[i] : 0xFFFFFFFF);
        }
        System.arraycopy(stringBytes, 0, out, stringsStart, stringBytes.length);
        if (styleData.length > 0) {
            System.arraycopy(styleData, 0, out, stylesStart, styleData.length);
        }
        return out;
    }
}
