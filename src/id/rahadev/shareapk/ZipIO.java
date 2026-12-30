package id.rahadev.shareapk;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * ZIP reader/writer tuned for APK rewriting:
 * - unchanged entries are copied as raw compressed bytes (fast, lossless)
 * - stored entries can be aligned (resources.arsc 4-byte, .so 4096-byte)
 * Pure Java for desktop testing.
 */
public class ZipIO {

    public static class Entry {
        public String name;
        public int method; // 0 stored, 8 deflated
        public long crc;
        public long compressedSize;
        public long size;
        public long localHeaderOffset;
        public long dataOffset;
        public int dosTime;
        public int dosDate;
        public int externalAttrs;
    }

    private final File file;
    private final List<Entry> entries = new ArrayList<Entry>();
    private final Map<String, Entry> byName = new LinkedHashMap<String, Entry>();

    public ZipIO(File file) throws IOException {
        this.file = file;
        RandomAccessFile raf = new RandomAccessFile(file, "r");
        try {
            long length = raf.length();
            int tailSize = (int) Math.min(length, 65557);
            byte[] tail = new byte[tailSize];
            raf.seek(length - tailSize);
            raf.readFully(tail);
            int eocd = -1;
            for (int i = tailSize - 22; i >= 0; i--) {
                if (u32(tail, i) == 0x06054b50) {
                    int commentLen = u16(tail, i + 20);
                    if (i + 22 + commentLen == tailSize) {
                        eocd = i;
                        break;
                    }
                }
            }
            if (eocd < 0) throw new IOException("Bukan file ZIP/APK (EOCD tidak ditemukan)");
            int totalEntries = u16(tail, eocd + 10);
            long centralOffset = u32u(tail, eocd + 16);
            if (totalEntries == 0xFFFF || centralOffset == 0xFFFFFFFFL) {
                throw new IOException("ZIP64 tidak didukung");
            }
            raf.seek(centralOffset);
            for (int i = 0; i < totalEntries; i++) {
                byte[] header = new byte[46];
                raf.readFully(header);
                if (u32(header, 0) != 0x02014b50) {
                    throw new IOException("Central directory rusak");
                }
                Entry entry = new Entry();
                entry.method = u16(header, 10);
                entry.dosTime = u16(header, 12);
                entry.dosDate = u16(header, 14);
                entry.crc = u32u(header, 16);
                entry.compressedSize = u32u(header, 20);
                entry.size = u32u(header, 24);
                int nameLen = u16(header, 28);
                int extraLen = u16(header, 30);
                int commentLen = u16(header, 32);
                entry.externalAttrs = (int) u32u(header, 38);
                entry.localHeaderOffset = u32u(header, 42);
                byte[] nameBytes = new byte[nameLen];
                raf.readFully(nameBytes);
                entry.name = new String(nameBytes, "UTF-8");
                raf.skipBytes(extraLen + commentLen);
                entries.add(entry);
                if (!byName.containsKey(entry.name)) byName.put(entry.name, entry);
            }
            // Resolve data offsets from local headers.
            for (Entry entry : entries) {
                raf.seek(entry.localHeaderOffset);
                byte[] local = new byte[30];
                raf.readFully(local);
                if (u32(local, 0) != 0x04034b50) {
                    throw new IOException("Local header rusak: " + entry.name);
                }
                int nameLen = u16(local, 26);
                int extraLen = u16(local, 28);
                entry.dataOffset = entry.localHeaderOffset + 30 + nameLen + extraLen;
            }
        } finally {
            raf.close();
        }
    }

    public List<Entry> entries() {
        return entries;
    }

    public Entry get(String name) {
        return byName.get(name);
    }

    public byte[] readEntry(Entry entry) throws IOException {
        if (entry.size > 256L * 1024 * 1024) {
            throw new IOException("Entry terlalu besar: " + entry.name);
        }
        RandomAccessFile raf = new RandomAccessFile(file, "r");
        try {
            raf.seek(entry.dataOffset);
            byte[] compressed = new byte[(int) entry.compressedSize];
            raf.readFully(compressed);
            if (entry.method == 0) return compressed;
            if (entry.method == 8) {
                Inflater inflater = new Inflater(true);
                InflaterInputStream in = new InflaterInputStream(
                        new java.io.ByteArrayInputStream(compressed), inflater);
                ByteArrayOutputStream out = new ByteArrayOutputStream((int) entry.size);
                byte[] buffer = new byte[65536];
                int read;
                while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                in.close();
                return out.toByteArray();
            }
            throw new IOException("Metode kompresi tidak didukung: " + entry.method);
        } finally {
            raf.close();
        }
    }

    static int u16(byte[] d, int off) {
        return (d[off] & 0xFF) | ((d[off + 1] & 0xFF) << 8);
    }

    static int u32(byte[] d, int off) {
        return (d[off] & 0xFF) | ((d[off + 1] & 0xFF) << 8)
                | ((d[off + 2] & 0xFF) << 16) | ((d[off + 3] & 0xFF) << 24);
    }

    static long u32u(byte[] d, int off) {
        return u32(d, off) & 0xFFFFFFFFL;
    }

    /** Streaming ZIP writer with stored-entry alignment. */
    public static class Writer {
        private final OutputStream out;
        private long offset;
        private final List<Entry> written = new ArrayList<Entry>();

        public Writer(File file) throws IOException {
            this.out = new BufferedOutputStream(new FileOutputStream(file), 65536);
        }

        private void write(byte[] bytes) throws IOException {
            out.write(bytes);
            offset += bytes.length;
        }

        private void write(byte[] bytes, int off, int len) throws IOException {
            out.write(bytes, off, len);
            offset += len;
        }

        /**
         * Write a local header. Returns the entry record to fill in later
         * via {@link #finishEntry} after the data has been written, or use
         * the add* helpers which do everything.
         */
        private Entry writeLocalHeader(String name, int method, long crc,
                                       long compressedSize, long size,
                                       int dosTime, int dosDate, int align)
                throws IOException {
            byte[] nameBytes = name.getBytes("UTF-8");
            int extraLen = 0;
            if (align > 1) {
                long dataStart = offset + 30 + nameBytes.length;
                int pad = (int) ((align - (dataStart % align)) % align);
                if (pad > 0 && pad < 4) pad += align;
                extraLen = pad;
            }
            byte[] header = new byte[30];
            StringPool.putU32(header, 0, 0x04034b50);
            StringPool.putU16(header, 4, 20); // version needed
            StringPool.putU16(header, 6, 0x800); // UTF-8 names
            StringPool.putU16(header, 8, method);
            StringPool.putU16(header, 10, dosTime);
            StringPool.putU16(header, 12, dosDate);
            StringPool.putU32(header, 14, (int) crc);
            StringPool.putU32(header, 18, (int) compressedSize);
            StringPool.putU32(header, 22, (int) size);
            StringPool.putU16(header, 26, nameBytes.length);
            StringPool.putU16(header, 28, extraLen);
            Entry entry = new Entry();
            entry.name = name;
            entry.method = method;
            entry.crc = crc;
            entry.compressedSize = compressedSize;
            entry.size = size;
            entry.dosTime = dosTime;
            entry.dosDate = dosDate;
            entry.localHeaderOffset = offset;
            write(header);
            write(nameBytes);
            if (extraLen > 0) {
                byte[] extra = new byte[extraLen];
                StringPool.putU16(extra, 0, 0xD935); // zipalign padding ID
                StringPool.putU16(extra, 2, extraLen - 4);
                write(extra);
            }
            entry.dataOffset = offset;
            written.add(entry);
            return entry;
        }

        public void addStored(String name, byte[] data, int align,
                              int dosTime, int dosDate) throws IOException {
            CRC32 crc = new CRC32();
            crc.update(data);
            writeLocalHeader(name, 0, crc.getValue(), data.length, data.length,
                    dosTime, dosDate, align);
            write(data);
        }

        public void addDeflated(String name, byte[] data,
                                int dosTime, int dosDate) throws IOException {
            CRC32 crc = new CRC32();
            crc.update(data);
            Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
            deflater.setInput(data);
            deflater.finish();
            ByteArrayOutputStream compressed = new ByteArrayOutputStream();
            byte[] buffer = new byte[65536];
            while (!deflater.finished()) {
                int count = deflater.deflate(buffer);
                compressed.write(buffer, 0, count);
            }
            deflater.end();
            byte[] compressedBytes = compressed.toByteArray();
            writeLocalHeader(name, 8, crc.getValue(), compressedBytes.length,
                    data.length, dosTime, dosDate, 0);
            write(compressedBytes);
        }

        /** Copy an entry from another ZIP as raw compressed bytes. */
        public void addRaw(File sourceFile, Entry source, int align)
                throws IOException {
            writeLocalHeader(source.name, source.method, source.crc,
                    source.compressedSize, source.size,
                    source.dosTime, source.dosDate,
                    source.method == 0 ? align : 0);
            RandomAccessFile raf = new RandomAccessFile(sourceFile, "r");
            try {
                raf.seek(source.dataOffset);
                byte[] buffer = new byte[65536];
                long remaining = source.compressedSize;
                while (remaining > 0) {
                    int read = raf.read(buffer, 0,
                            (int) Math.min(buffer.length, remaining));
                    if (read < 0) throw new IOException("ZIP sumber terpotong");
                    write(buffer, 0, read);
                    remaining -= read;
                }
            } finally {
                raf.close();
            }
            Entry last = written.get(written.size() - 1);
            last.externalAttrs = source.externalAttrs;
        }

        public void finish() throws IOException {
            long centralOffset = offset;
            for (Entry entry : written) {
                byte[] nameBytes = entry.name.getBytes("UTF-8");
                byte[] header = new byte[46];
                StringPool.putU32(header, 0, 0x02014b50);
                StringPool.putU16(header, 4, 20); // version made by
                StringPool.putU16(header, 6, 20); // version needed
                StringPool.putU16(header, 8, 0x800);
                StringPool.putU16(header, 10, entry.method);
                StringPool.putU16(header, 12, entry.dosTime);
                StringPool.putU16(header, 14, entry.dosDate);
                StringPool.putU32(header, 16, (int) entry.crc);
                StringPool.putU32(header, 20, (int) entry.compressedSize);
                StringPool.putU32(header, 24, (int) entry.size);
                StringPool.putU16(header, 28, nameBytes.length);
                StringPool.putU32(header, 38, entry.externalAttrs);
                StringPool.putU32(header, 42, (int) entry.localHeaderOffset);
                write(header);
                write(nameBytes);
            }
            long centralSize = offset - centralOffset;
            byte[] eocd = new byte[22];
            StringPool.putU32(eocd, 0, 0x06054b50);
            StringPool.putU16(eocd, 8, written.size());
            StringPool.putU16(eocd, 10, written.size());
            StringPool.putU32(eocd, 12, (int) centralSize);
            StringPool.putU32(eocd, 16, (int) centralOffset);
            write(eocd);
            out.flush();
            out.close();
        }
    }
}
