package id.rahadev.shareapk;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * APK Signature Scheme v2 signer with a self-signed RSA key generated
 * on-device (no AndroidX / apksig dependency). The key is kept in a
 * PKCS12 file in the app's private storage so clones can be updated
 * later with the same signature. Pure Java for desktop testing.
 */
public class ApkSigner {

    public static class Identity {
        public PrivateKey privateKey;
        public X509Certificate certificate;
    }

    private static final int SIG_ALG_RSA_PKCS1_SHA256 = 0x0103;
    private static final int V2_BLOCK_ID = 0x7109871a;
    private static final byte[] V2_MAGIC = new byte[]{
            'A', 'P', 'K', ' ', 'S', 'i', 'g', ' ', 'B', 'l', 'o', 'c', 'k', ' ', '4', '2'};

    // ------------------------------------------------------------ identity

    public static Identity loadOrCreate(File keystoreFile, char[] password)
            throws Exception {
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        if (keystoreFile.isFile() && keystoreFile.length() > 0) {
            InputStream in = new FileInputStream(keystoreFile);
            try {
                keyStore.load(in, password);
            } finally {
                in.close();
            }
            PrivateKey key = (PrivateKey) keyStore.getKey("clone", password);
            Certificate cert = keyStore.getCertificate("clone");
            if (key != null && cert instanceof X509Certificate) {
                Identity identity = new Identity();
                identity.privateKey = key;
                identity.certificate = (X509Certificate) cert;
                return identity;
            }
        }
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048, new SecureRandom());
        KeyPair keyPair = generator.generateKeyPair();
        X509Certificate certificate = selfSigned(keyPair);
        keyStore.load(null, password);
        keyStore.setKeyEntry("clone", keyPair.getPrivate(), password,
                new Certificate[]{certificate});
        File parent = keystoreFile.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        OutputStream out = new FileOutputStream(keystoreFile);
        try {
            keyStore.store(out, password);
        } finally {
            out.close();
        }
        Identity identity = new Identity();
        identity.privateKey = keyPair.getPrivate();
        identity.certificate = certificate;
        return identity;
    }

    /** Minimal DER encoder for the self-signed certificate. */
    private static class Der {
        static byte[] length(int len) {
            if (len < 128) return new byte[]{(byte) len};
            int bytes = 0;
            int tmp = len;
            while (tmp > 0) {
                bytes++;
                tmp >>= 8;
            }
            byte[] out = new byte[bytes + 1];
            out[0] = (byte) (0x80 | bytes);
            for (int i = bytes; i >= 1; i--) {
                out[i] = (byte) (len & 0xFF);
                len >>= 8;
            }
            return out;
        }

        static byte[] tlv(int tag, byte[] content) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(tag);
            out.write(length(content.length));
            out.write(content);
            return out.toByteArray();
        }

        static byte[] concat(byte[]... parts) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (byte[] part : parts) out.write(part);
            return out.toByteArray();
        }

        static byte[] sequence(byte[]... parts) throws IOException {
            return tlv(0x30, concat(parts));
        }

        static byte[] oidSha256WithRsa() throws IOException {
            // 1.2.840.113549.1.1.11
            byte[] oid = tlv(0x06, new byte[]{
                    0x2A, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xF7, 0x0D, 0x01, 0x01, 0x0B});
            return sequence(oid, tlv(0x05, new byte[0]));
        }

        static byte[] name(String commonName) throws IOException {
            // CN=<commonName> as UTF8String, RDNSequence with one SET
            byte[] cnOid = tlv(0x06, new byte[]{0x55, 0x04, 0x03});
            byte[] value = tlv(0x0C, commonName.getBytes("UTF-8"));
            return sequence(tlv(0x31, sequence(cnOid, value)));
        }

        static byte[] utcTime(Date date) throws IOException {
            SimpleDateFormat format = new SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            return tlv(0x17, format.format(date).getBytes("US-ASCII"));
        }
    }

    private static X509Certificate selfSigned(KeyPair keyPair) throws Exception {
        long now = System.currentTimeMillis();
        Date notBefore = new Date(now - 24L * 60 * 60 * 1000);
        Date notAfter = new Date(now + 25L * 365 * 24 * 60 * 60 * 1000);
        byte[] serialBytes = new byte[8];
        new SecureRandom().nextBytes(serialBytes);
        serialBytes[0] &= 0x7F;
        if (serialBytes[0] == 0) serialBytes[0] = 1;

        byte[] tbs = Der.sequence(
                Der.tlv(0xA0, Der.tlv(0x02, new byte[]{2})), // version v3
                Der.tlv(0x02, serialBytes),
                Der.oidSha256WithRsa(),
                Der.name("Repak Clone"),
                Der.sequence(Der.utcTime(notBefore), Der.utcTime(notAfter)),
                Der.name("Repak Clone"),
                keyPair.getPublic().getEncoded() // SubjectPublicKeyInfo, already DER
        );
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(keyPair.getPrivate());
        signature.update(tbs);
        byte[] signed = signature.sign();
        byte[] bitString = new byte[signed.length + 1];
        bitString[0] = 0; // unused bits
        System.arraycopy(signed, 0, bitString, 1, signed.length);
        byte[] certDer = Der.sequence(tbs, Der.oidSha256WithRsa(),
                Der.tlv(0x03, bitString));
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        return (X509Certificate) factory.generateCertificate(
                new ByteArrayInputStream(certDer));
    }

    // --------------------------------------------------------------- signing

    private static void putU32LE(ByteArrayOutputStream out, int value) {
        out.write(value & 0xFF);
        out.write((value >> 8) & 0xFF);
        out.write((value >> 16) & 0xFF);
        out.write((value >> 24) & 0xFF);
    }

    private static void putU64LE(ByteArrayOutputStream out, long value) {
        for (int i = 0; i < 8; i++) out.write((int) ((value >> (i * 8)) & 0xFF));
    }

    private static byte[] lengthPrefixed(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        putU32LE(out, data.length);
        out.write(data, 0, data.length);
        return out.toByteArray();
    }

    /** V2 content digest over the three ZIP sections. */
    private static byte[] contentDigest(File unsigned, long centralOffset,
                                        long centralSize, byte[] eocd)
            throws Exception {
        MessageDigest chunkDigest = MessageDigest.getInstance("SHA-256");
        java.util.List<byte[]> digests = new java.util.ArrayList<byte[]>();
        RandomAccessFile raf = new RandomAccessFile(unsigned, "r");
        try {
            digestRange(raf, 0, centralOffset, chunkDigest, digests);
            digestRange(raf, centralOffset, centralSize, chunkDigest, digests);
        } finally {
            raf.close();
        }
        // EOCD with central-directory offset replaced by signing block offset
        byte[] eocdForDigest = eocd.clone();
        StringPool.putU32(eocdForDigest, 16, (int) centralOffset);
        digestBytes(eocdForDigest, chunkDigest, digests);

        MessageDigest top = MessageDigest.getInstance("SHA-256");
        top.update((byte) 0x5A);
        byte[] count = new byte[4];
        StringPool.putU32(count, 0, digests.size());
        top.update(count);
        for (byte[] digest : digests) top.update(digest);
        return top.digest();
    }

    private static void digestRange(RandomAccessFile raf, long start, long length,
                                    MessageDigest chunkDigest,
                                    java.util.List<byte[]> digests) throws Exception {
        raf.seek(start);
        long remaining = length;
        byte[] buffer = new byte[1024 * 1024];
        while (remaining > 0) {
            int toRead = (int) Math.min(buffer.length, remaining);
            raf.readFully(buffer, 0, toRead);
            chunkDigest.reset();
            chunkDigest.update((byte) 0xA5);
            byte[] len = new byte[4];
            StringPool.putU32(len, 0, toRead);
            chunkDigest.update(len);
            chunkDigest.update(buffer, 0, toRead);
            digests.add(chunkDigest.digest());
            remaining -= toRead;
        }
    }

    private static void digestBytes(byte[] data, MessageDigest chunkDigest,
                                    java.util.List<byte[]> digests) {
        int offset = 0;
        while (offset < data.length) {
            int toRead = Math.min(1024 * 1024, data.length - offset);
            chunkDigest.reset();
            chunkDigest.update((byte) 0xA5);
            byte[] len = new byte[4];
            StringPool.putU32(len, 0, toRead);
            chunkDigest.update(len);
            chunkDigest.update(data, offset, toRead);
            digests.add(chunkDigest.digest());
            offset += toRead;
        }
    }

    /** Sign an unsigned APK (plain ZIP) producing a v2-signed APK. */
    public static void sign(File unsigned, File signed, Identity identity)
            throws Exception {
        // Locate central directory + EOCD
        RandomAccessFile raf = new RandomAccessFile(unsigned, "r");
        long length = raf.length();
        int tailSize = (int) Math.min(length, 65557);
        byte[] tail = new byte[tailSize];
        raf.seek(length - tailSize);
        raf.readFully(tail);
        raf.close();
        int eocdPos = -1;
        for (int i = tailSize - 22; i >= 0; i--) {
            if (ZipIO.u32(tail, i) == 0x06054b50
                    && i + 22 + ZipIO.u16(tail, i + 20) == tailSize) {
                eocdPos = i;
                break;
            }
        }
        if (eocdPos < 0) throw new IOException("ZIP tidak valid untuk ditandatangani");
        byte[] eocd = new byte[tailSize - eocdPos];
        System.arraycopy(tail, eocdPos, eocd, 0, eocd.length);
        long centralSize = ZipIO.u32u(eocd, 12);
        long centralOffset = ZipIO.u32u(eocd, 16);

        byte[] digest = contentDigest(unsigned, centralOffset, centralSize, eocd);

        // signed data
        ByteArrayOutputStream digestEntry = new ByteArrayOutputStream();
        putU32LE(digestEntry, SIG_ALG_RSA_PKCS1_SHA256);
        digestEntry.write(lengthPrefixed(digest));
        ByteArrayOutputStream signedData = new ByteArrayOutputStream();
        signedData.write(lengthPrefixed(lengthPrefixed(digestEntry.toByteArray())));
        signedData.write(lengthPrefixed(
                lengthPrefixed(identity.certificate.getEncoded())));
        signedData.write(lengthPrefixed(new byte[0])); // additional attributes
        byte[] signedDataBytes = signedData.toByteArray();

        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(identity.privateKey);
        signature.update(signedDataBytes);
        byte[] signatureBytes = signature.sign();

        ByteArrayOutputStream signatureEntry = new ByteArrayOutputStream();
        putU32LE(signatureEntry, SIG_ALG_RSA_PKCS1_SHA256);
        signatureEntry.write(lengthPrefixed(signatureBytes));
        ByteArrayOutputStream signer = new ByteArrayOutputStream();
        signer.write(lengthPrefixed(signedDataBytes));
        signer.write(lengthPrefixed(lengthPrefixed(signatureEntry.toByteArray())));
        signer.write(lengthPrefixed(identity.certificate.getPublicKey().getEncoded()));
        // length-prefixed sequence of length-prefixed signer
        byte[] signers = lengthPrefixed(lengthPrefixed(signer.toByteArray()));

        // signing block: size, pairs, size, magic
        long pairLength = 4L + signers.length;
        long blockSize = 8 + 8 + pairLength + 8 + 16;
        ByteArrayOutputStream block = new ByteArrayOutputStream();
        putU64LE(block, blockSize - 8);
        putU64LE(block, pairLength);
        putU32LE(block, V2_BLOCK_ID);
        block.write(signers);
        putU64LE(block, blockSize - 8);
        block.write(V2_MAGIC);
        byte[] blockBytes = block.toByteArray();

        // write: entries + signing block + central directory + EOCD
        OutputStream out = new java.io.BufferedOutputStream(
                new FileOutputStream(signed), 65536);
        try {
            copyRange(unsigned, 0, centralOffset, out);
            out.write(blockBytes);
            copyRange(unsigned, centralOffset, centralSize, out);
            byte[] newEocd = eocd.clone();
            StringPool.putU32(newEocd, 16, (int) (centralOffset + blockBytes.length));
            out.write(newEocd);
        } finally {
            out.close();
        }
    }

    private static void copyRange(File file, long start, long length,
                                  OutputStream out) throws IOException {
        RandomAccessFile raf = new RandomAccessFile(file, "r");
        try {
            raf.seek(start);
            byte[] buffer = new byte[65536];
            long remaining = length;
            while (remaining > 0) {
                int read = raf.read(buffer, 0,
                        (int) Math.min(buffer.length, remaining));
                if (read < 0) throw new IOException("File terpotong");
                out.write(buffer, 0, read);
                remaining -= read;
            }
        } finally {
            raf.close();
        }
    }
}
