package com.local.waylith.port;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** CM 通道加密（RSA 交换 + AES/HMAC 封装）与压缩解码工具。 */
final class WsCrypto {

    private static final String PUBLIC_KEY_B64 =
            "MIGdMA0GCSqGSIb3DQEBAQUAA4GLADCBhwKBgQDf7BrWLBBmLBc1OhSwfFkRf53T2Ct64+AVzRkeRuh7h3SiGEYxqQMUeYKO6UWiSRKpI2hzic9pobFhRr3Bvr/WARvYgdTckPv+T1JzZsuVcNfFjrocejN1oWI0Rrtgt4Bo+hOneoo3S57G9F1fOpn5nsQ66WOiu4gZKODnFMBCiQIBEQ==";

    private static final SecureRandom RND = new SecureRandom();

    private WsCrypto() {
    }

    static byte[] random(int n) {
        byte[] b = new byte[n];
        RND.nextBytes(b);
        return b;
    }

    static int crc32(byte[] d) {
        CRC32 c = new CRC32();
        c.update(d, 0, d.length);
        return (int) c.getValue();
    }

    /** Steam 清单里的加密文件名：base64(前16B=用 depotKey AES-ECB 加密的 IV，其余=AES-CBC 密文)。 */
    static String decryptManifestName(String enc, byte[] depotKey) throws Exception {
        StringBuilder sb = new StringBuilder(enc.length());
        for (int i = 0; i < enc.length(); i++) {
            char c = enc.charAt(i);
            if (c > 0x20) sb.append(c);
        }
        byte[] raw = Base64.getDecoder().decode(sb.toString());
        if (raw.length <= 16) throw new IOException("加密文件名过短");
        Cipher ecb = Cipher.getInstance("AES/ECB/NoPadding");
        ecb.init(Cipher.DECRYPT_MODE, new SecretKeySpec(depotKey, "AES"));
        byte[] iv = ecb.doFinal(java.util.Arrays.copyOfRange(raw, 0, 16));
        Cipher cbc = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cbc.init(Cipher.DECRYPT_MODE, new SecretKeySpec(depotKey, "AES"), new IvParameterSpec(iv));
        byte[] out = cbc.doFinal(java.util.Arrays.copyOfRange(raw, 16, raw.length));
        return new String(out, "UTF-8");
    }

    /** 加密 depot 的 chunk：AES-256-CBC，密钥=depotKey，IV=块 sha 的前 16 字节，PKCS5 填充。 */
    static byte[] decryptChunk(byte[] raw, byte[] depotKey, String shaHex) throws IOException {
        try {
            byte[] sha = hexBytes(shaHex);
            byte[] iv = new byte[16];
            System.arraycopy(sha, 0, iv, 0, 16);
            Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(depotKey, "AES"), new IvParameterSpec(iv));
            return c.doFinal(raw);
        } catch (Throwable t) {
            throw new IOException("chunk 解密失败: " + t);
        }
    }

    static byte[] hexBytes(String s) {
        int n = s.length() / 2;
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) {
            b[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return b;
    }

    static byte[] rsaEncrypt(byte[] plain) throws Exception {
        byte[] der = Base64.getDecoder().decode(PUBLIC_KEY_B64);
        java.security.PublicKey pk = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        Cipher c = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding");
        c.init(Cipher.ENCRYPT_MODE, pk);
        return c.doFinal(plain);
    }

    static byte[] encrypt(byte[] key, byte[] plain) throws Exception {
        byte[] rnd = random(3);
        byte[] macIn = new byte[3 + plain.length];
        System.arraycopy(rnd, 0, macIn, 0, 3);
        System.arraycopy(plain, 0, macIn, 3, plain.length);
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(key, 0, 16, "HmacSHA1"));
        byte[] h = mac.doFinal(macIn);
        byte[] iv = new byte[16];
        System.arraycopy(h, 0, iv, 0, 13);
        System.arraycopy(rnd, 0, iv, 13, 3);

        Cipher ecb = Cipher.getInstance("AES/ECB/NoPadding");
        ecb.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
        byte[] ivEnc = ecb.doFinal(iv);

        Cipher cbc = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cbc.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        byte[] ct = cbc.doFinal(plain);

        ByteArrayOutputStream o = new ByteArrayOutputStream(16 + ct.length);
        o.write(ivEnc, 0, 16);
        o.write(ct, 0, ct.length);
        return o.toByteArray();
    }

    static byte[] decrypt(byte[] key, byte[] data) throws Exception {
        if (data.length < 16) throw new IllegalArgumentException("short envelope");
        byte[] ivEnc = new byte[16];
        System.arraycopy(data, 0, ivEnc, 0, 16);
        Cipher ecb = Cipher.getInstance("AES/ECB/NoPadding");
        ecb.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"));
        byte[] iv = ecb.doFinal(ivEnc);
        Cipher cbc = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cbc.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cbc.doFinal(data, 16, data.length - 16);
    }

    static String sha1Hex(byte[] d) {
        try {
            StringBuilder sb = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-1").digest(d)) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    static String sha1HexStr(String s) {
        return sha1Hex(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    static int adler32(byte[] data) {
        int a = 1, b = 0;
        for (byte x : data) {
            a = (int) ((a + (x & 0xFF)) % 65521);
            b = (int) ((b + a) % 65521);
        }
        return (b << 16) | a;
    }

    static byte[] unzipSingle(byte[] bytes) throws IOException {
        ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(bytes));
        ZipEntry e = z.getNextEntry();
        if (e == null) throw new IOException("zip 包里没有条目");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = z.read(buf)) > 0) bo.write(buf, 0, n);
        z.closeEntry();
        return bo.toByteArray();
    }

    /**
     * Steam 内容块的压缩容器解码：VZa=zstd、VSZa=zstd(带长度)、VZ=zip 单独处理、PK=zip、
     * LZMA 头、等长=明文。
     */
    static byte[] decompressChunk(byte[] raw, int expectLen) throws IOException {
        if (raw == null || raw.length < 5) return raw;
        int m = ((raw[0] & 0xFF) << 24) | ((raw[1] & 0xFF) << 16) | ((raw[2] & 0xFF) << 8) | (raw[3] & 0xFF);
        // VZstd(Z) / VSZa
        if (raw[0] == 'V' && raw[1] == 'S' && raw[2] == 'Z' && raw[3] == 'a') {
            return zstd(raw, 9, raw.length - 9, expectLen);
        }
        if (raw[0] == 'V' && raw[1] == 'Z' && raw[2] == 's' && raw[3] == 't') {
            return zstd(raw, 8, raw.length - 8, expectLen);
        }
        if (raw[0] == 'P' && raw[1] == 'K' && raw[2] == 3 && raw[3] == 4) {
            return unzipSingle(raw);
        }
        if (raw[0] == 'V' && raw[1] == 'Z' && raw[2] == 'a') { // 无字典 LZMA
            return lzma(raw, 7, raw.length - 7, expectLen);
        }
        if (raw[0] == 'V' && raw[1] == 'Z') { // 带字典 LZMA，跳 12 字节
            return lzma(raw, 12, raw.length - 12, expectLen);
        }
        if ((m & 0xFF) == 0x5D && raw.length > 13) {
            return lzma(raw, 0, raw.length, expectLen);
        }
        return raw;
    }

    private static byte[] lzma(byte[] raw, int off, int len, int expectLen) throws IOException {
        try {
            org.tukaani.xz.LZMAInputStream in =
                    new org.tukaani.xz.LZMAInputStream(new ByteArrayInputStream(raw, off, len));
            ByteArrayOutputStream bo = new ByteArrayOutputStream(expectLen > 0 ? expectLen : 65536);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return bo.toByteArray();
        } catch (Throwable t) {
            throw new IOException("LZMA 解码失败: " + t);
        }
    }

    private static byte[] zstd(byte[] raw, int off, int len, int expectLen) throws IOException {
        try {
            io.airlift.compress.zstd.ZstdDecompressor d = new io.airlift.compress.zstd.ZstdDecompressor();
            int cap = expectLen > 0 ? expectLen : Math.max(len * 8, 1 << 20);
            byte[] out = new byte[cap];
            int n;
            try {
                n = d.decompress(raw, off, len, out, 0, out.length);
            } catch (Throwable first) {
                byte[] big = new byte[Math.max(cap, 1 << 22)];
                n = d.decompress(raw, off, len, big, 0, big.length);
                out = big;
            }
            if (n == out.length) return out;
            byte[] r = new byte[n];
            System.arraycopy(out, 0, r, 0, n);
            return r;
        } catch (Throwable t) {
            throw new IOException("zstd 解码失败: " + t);
        }
    }
}
