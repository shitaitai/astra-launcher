package com.local.waylith.port;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * 9.3 · 宽容 zip 读取器（只在平台 ZipFile 全线读不了时才用）。
 *
 * 为什么需要它：国产整合包常用 GBK 打包，却把「文件名是 UTF-8」的标志位（EFS, bit 11）
 * 也一起写上了。Android / OpenJDK 的 ZipFile 遇到这种条目直接抛 MALFORMED，
 * 整个 4~7 GB 的包一行都读不出来 —— 兼容报告 1201 / 1203 / 1204 全卡在这一步。
 *
 * 平台 ZipFile 只能整包用一个字符集，而且改不了「标志位说 UTF-8、字节却是 GBK」这件事。
 * 这里自己走中央目录：逐条解码（严格 UTF-8 失败就退回 GB18030），条目之间互不牵连，
 * 一条坏名字不会带崩整包。数据本身仍按 local header 定位后用 Inflater 解，逻辑很直。
 */
final class TolerantZip {

    static final class E {
        final String name;
        final int method;
        final long csize;
        final long usize;
        final long lho;
        final boolean dir;
        long dataOff = -1L;

        E(String name, int method, long csize, long usize, long lho) {
            this.name = name;
            this.method = method;
            this.csize = csize;
            this.usize = usize;
            this.lho = lho;
            this.dir = name.endsWith("/") || name.endsWith("\\");
        }
    }

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Charset GBK = Charset.forName("GB18030");

    private final File file;
    private final RandomAccessFile raf;
    private final List<E> list = new ArrayList<E>();
    private final Object lock = new Object();

    int utf8Names = 0;
    int gbkNames = 0;
    boolean zip64 = false;

    private TolerantZip(File f, RandomAccessFile r) {
        this.file = f;
        this.raf = r;
    }

    static TolerantZip open(File f) throws IOException {
        RandomAccessFile r = new RandomAccessFile(f, "r");
        TolerantZip z = new TolerantZip(f, r);
        try {
            z.parse();
            return z;
        } catch (IOException e) {
            try {
                r.close();
            } catch (Throwable ignore) {
            }
            throw e;
        }
    }

    int size() {
        return list.size();
    }

    List<E> entries() {
        return list;
    }

    String charsetSummary() {
        if (gbkNames == 0) return "UTF-8 ×" + utf8Names;
        if (utf8Names == 0) return "GB18030 ×" + gbkNames;
        return "混合 UTF-8×" + utf8Names + " / GB18030×" + gbkNames;
    }

    // ------------------------------------------------------------------ 中央目录

    private void parse() throws IOException {
        long len = raf.length();
        if (len < 22) throw new IOException("文件太短，不是 zip");
        int tail = (int) Math.min(len, 66000L);
        byte[] buf = new byte[tail];
        synchronized (lock) {
            raf.seek(len - tail);
            raf.readFully(buf);
        }
        int eocd = -1;
        for (int i = tail - 22; i >= 0; i--) {
            if (u32(buf, i) == 0x06054b50) {
                eocd = i;
                break;
            }
        }
        if (eocd < 0) throw new IOException("找不到 zip 尾记录（EOCD）");

        long count = u16(buf, eocd + 10);
        long cdSize = u32(buf, eocd + 12);
        long cdOff = u32(buf, eocd + 16);
        long eocdPos = (len - tail) + eocd;

        if (count == 0xFFFFL || cdOff == 0xFFFFFFFFL || cdSize == 0xFFFFFFFFL) {
            // ZIP64：EOCD 后面的定位器指向真正的 EOCD64
            long locPos = eocdPos - 20;
            if (locPos >= 0) {
                byte[] loc = new byte[20];
                synchronized (lock) {
                    raf.seek(locPos);
                    raf.readFully(loc);
                }
                if (u32(loc, 0) == 0x07064b50) {
                    long z64 = u64(loc, 8);
                    if (z64 >= 0 && z64 + 56 <= len) {
                        byte[] z = new byte[56];
                        synchronized (lock) {
                            raf.seek(z64);
                            raf.readFully(z);
                        }
                        if (u32(z, 0) == 0x06064b50) {
                            count = u64(z, 32);
                            cdSize = u64(z, 40);
                            cdOff = u64(z, 48);
                            zip64 = true;
                        }
                    }
                }
            }
        }

        if (cdSize <= 0 || cdSize > 268435456L) {
            throw new IOException("中央目录大小异常：" + cdSize);
        }
        if (cdOff < 0 || cdOff + cdSize > len) {
            throw new IOException("中央目录偏移越界：" + cdOff);
        }

        byte[] cd = new byte[(int) cdSize];
        synchronized (lock) {
            raf.seek(cdOff);
            raf.readFully(cd);
        }

        int p = 0;
        while (p + 46 <= cd.length && u32(cd, p) == 0x02014b50) {
            int method = u16(cd, p + 10);
            long csize = u32(cd, p + 20);
            long usize = u32(cd, p + 24);
            int nameLen = u16(cd, p + 28);
            int extraLen = u16(cd, p + 30);
            int commentLen = u16(cd, p + 32);
            long lho = u32(cd, p + 42);
            if (p + 46 + nameLen + extraLen + commentLen > cd.length) break;

            if (csize == 0xFFFFFFFFL || usize == 0xFFFFFFFFL || lho == 0xFFFFFFFFL) {
                int ex = p + 46 + nameLen;
                int exEnd = ex + extraLen;
                while (ex + 4 <= exEnd) {
                    int id = u16(cd, ex);
                    int sz = u16(cd, ex + 2);
                    if (id == 0x0001) {
                        int q = ex + 4;
                        int qEnd = Math.min(exEnd, ex + 4 + sz);
                        if (usize == 0xFFFFFFFFL && q + 8 <= qEnd) {
                            usize = u64(cd, q);
                            q += 8;
                        }
                        if (csize == 0xFFFFFFFFL && q + 8 <= qEnd) {
                            csize = u64(cd, q);
                            q += 8;
                        }
                        if (lho == 0xFFFFFFFFL && q + 8 <= qEnd) {
                            lho = u64(cd, q);
                            q += 8;
                        }
                    }
                    ex += 4 + sz;
                }
            }

            byte[] nb = new byte[nameLen];
            System.arraycopy(cd, p + 46, nb, 0, nameLen);
            String nm = decode(nb);
            p += 46 + nameLen + extraLen + commentLen;
            if (nm == null || nm.length() == 0) continue;
            E e = new E(nm, method, csize, usize, lho);
            if (!e.dir && (lho < 0 || lho >= len)) continue;
            list.add(e);
        }

        if (count > 0 && list.size() * 2L < count) {
            throw new IOException("只解出 " + list.size() + " / " + count + " 条条目，放弃");
        }
        if (list.isEmpty()) throw new IOException("中央目录里没有可用条目");
    }

    /** 严格按 UTF-8 解；解不动就是 GB18030。名字里夹 0 的截掉。 */
    private String decode(byte[] nb) {
        int n = 0;
        while (n < nb.length && nb[n] != 0) n++;
        if (n == 0) return null;
        byte[] b = nb;
        if (n != nb.length) {
            b = new byte[n];
            System.arraycopy(nb, 0, b, 0, n);
        }
        String s = strict(b, UTF8);
        if (s != null) {
            utf8Names++;
            return s;
        }
        gbkNames++;
        return new String(b, GBK);
    }

    private static String strict(byte[] b, Charset cs) {
        try {
            CharsetDecoder d = cs.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            return d.decode(java.nio.ByteBuffer.wrap(b)).toString();
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------ 数据

    private long dataOffset(E e) throws IOException {
        if (e.dataOff >= 0) return e.dataOff;
        byte[] h = new byte[30];
        synchronized (lock) {
            raf.seek(e.lho);
            raf.readFully(h);
        }
        if (u32(h, 0) != 0x04034b50) {
            throw new IOException("本地头损坏：" + e.name);
        }
        int nl = u16(h, 26);
        int el = u16(h, 28);
        e.dataOff = e.lho + 30 + nl + el;
        return e.dataOff;
    }

    InputStream stream(E e) throws IOException {
        final long start = dataOffset(e);
        InputStream raw = new Bounded(start, e.csize);
        if (e.method == 0) return raw;
        if (e.method == 8) return new InflaterInputStream(raw, new Inflater(true), 65536);
        throw new IOException("压缩方式 " + e.method + " 不支持：" + e.name);
    }

    void close() {
        try {
            raf.close();
        } catch (Throwable ignore) {
        }
    }

    /** 只读 [start, start+len) 的一段文件，用于交给 Inflater。 */
    private final class Bounded extends InputStream {
        private long pos;
        private long left;

        Bounded(long start, long len) {
            this.pos = start;
            this.left = len < 0 ? Long.MAX_VALUE : len;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : (one[0] & 0xFF);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) return -1;
            int want = (int) Math.min(len, left);
            int n;
            synchronized (lock) {
                raf.seek(pos);
                n = raf.read(b, off, want);
            }
            if (n <= 0) return -1;
            pos += n;
            left -= n;
            return n;
        }

        @Override
        public long skip(long n) {
            long k = Math.min(n, left);
            pos += k;
            left -= k;
            return k;
        }

        @Override
        public int available() {
            return (int) Math.min(left, 65536L);
        }

        @Override
        public void close() {
            left = 0;
        }
    }

    // ------------------------------------------------------------------ 小工具

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xFF) | ((b[i + 1] & 0xFF) << 8);
    }

    private static long u32(byte[] b, int i) {
        return (b[i] & 0xFFL)
                | ((b[i + 1] & 0xFFL) << 8)
                | ((b[i + 2] & 0xFFL) << 16)
                | ((b[i + 3] & 0xFFL) << 24);
    }

    private static long u64(byte[] b, int i) {
        long v = 0;
        for (int k = 7; k >= 0; k--) {
            v = (v << 8) | (b[i + k] & 0xFFL);
        }
        return v;
    }
}