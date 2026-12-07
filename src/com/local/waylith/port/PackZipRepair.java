package com.local.waylith.port;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.util.zip.ZipFile;

/**
 * PackZipRepair —— 8.1 导入器前置修复层。
 *
 * 背景：GBK 打包的 zip 里，文件名是 GBK 字节但 bit11(UTF-8 标志) 被置 1。
 *      java.util.zip.ZipFile 对 bit11=1 的条目强制严格 UTF-8 解码，忽略构造时传入的字符集，
 *      于是 PackImporter.open() 里 UTF-8 → GBK → GB18030 的三段回退必然全部失败
 *      （MalformedInputException: Input length = 1），最终抛「读不了这个 zip」。
 *
 * 做法：在打开之前，就地纠正中央目录 + 本地文件头里的 bit11，使「UTF-8 就标 UTF-8、
 *      GBK 就标 GBK」，只改 2 个字节/条，不动压缩数据，12 GB 包也是秒级。
 *      纠正后 openSmart() 再按 UTF-8 → GBK → GB18030 打开，回退链才真正生效。
 *
 * 接入点：把 PackImporter 里所有 `new ZipFile(file, Charset.forName(cs))` 的入口
 *      统一换成 PackZipRepair.openSmart(file)。
 */
public final class PackZipRepair {

    private static final int FLAG_UTF8 = 0x0800;
    private static final int SIG_EOCD = 0x06054b50;
    private static final int SIG_Z64_LOC = 0x07064b50;
    private static final int SIG_Z64_EOCD = 0x06064b50;
    private static final int SIG_CEN = 0x02014b50;
    private static final int SIG_LOC = 0x04034b50;

    private PackZipRepair() {
    }

    /** 修复后按多字符集回退打开；若本来就能开则零成本返回。 */
    public static ZipFile openSmart(File file) throws IOException {
        IOException last;
        try {
            return open(file);
        } catch (IOException e) {
            last = e;
        }
        int changed;
        try {
            changed = repair(file);
        } catch (IOException e) {
            throw last;
        }
        if (changed <= 0) {
            throw last;
        }
        return open(file);
    }

    private static ZipFile open(File file) throws IOException {
        String[] charsets = {"UTF-8", "GBK", "GB18030"};
        IOException last = null;
        for (String cs : charsets) {
            try {
                ZipFile zf = new ZipFile(file, Charset.forName(cs));
                // 触发一次枚举，把解码失败提前暴露在这里（构造本身可能不解析名字）
                if (zf.entries().hasMoreElements() || zf.size() >= 0) {
                    return zf;
                }
                zf.close();
            } catch (IOException e) {
                last = e;
            } catch (RuntimeException e) {
                last = new IOException(cs + ": " + e, e);
            }
        }
        throw last != null ? last : new IOException("zip 打开失败");
    }

    /** 就地纠正 bit11，返回改动条数。幂等：再跑一次返回 0。 */
    public static int repair(File file) throws IOException {
        RandomAccessFile f = new RandomAccessFile(file, "rw");
        try {
            long size = f.length();
            long eocd = findEocd(f, size);
            if (eocd < 0) {
                throw new IOException("不是有效的 zip（找不到 EOCD）");
            }
            long cdOff = u32(f, eocd + 16);
            long cdSize = u32(f, eocd + 12);
            int total = u16(f, eocd + 10);

            if (cdOff == 0xFFFFFFFFL || cdSize == 0xFFFFFFFFL || total == 0xFFFF) {
                // ZIP64：EOCD 前 20 字节是 locator
                if (eocd >= 20) {
                    f.seek(eocd - 20);
                    if (readInt(f) == SIG_Z64_LOC) {
                        f.seek(eocd - 20 + 8);
                        long z64 = readLong(f);
                        f.seek(z64);
                        if (readInt(f) == SIG_Z64_EOCD) {
                            f.seek(z64 + 40);
                            cdSize = readLong(f);
                            cdOff = readLong(f);
                        }
                    }
                }
            }

            byte[] cen = new byte[(int) Math.min(cdSize, Integer.MAX_VALUE - 8)];
            f.seek(cdOff);
            f.readFully(cen);

            int off = 0;
            int changed = 0;
            int guard = 0;
            while (off + 46 <= cen.length && le32(cen, off) == SIG_CEN) {
                int flags = le16(cen, off + 8);
                int nlen = le16(cen, off + 28);
                int elen = le16(cen, off + 30);
                int clen = le16(cen, off + 32);
                long locOff = le32u(cen, off + 42);
                int nameAt = off + 46;
                if (nameAt + nlen > cen.length) {
                    break;
                }
                boolean wantUtf8 = isUtf8(cen, nameAt, nlen);

                // 纯 ASCII 名在任何字符集下解码结果都一样，不必碰它（27 万个文件的包能少写 54 万次）
                if (isAscii(cen, nameAt, nlen)) {
                    off += 46 + nlen + elen + clen;
                    continue;
                }

                boolean cenWrong = ((flags & FLAG_UTF8) != 0) != wantUtf8;
                if (cenWrong) {
                    f.seek(cdOff + off + 8);
                    writeLe16(f, wantUtf8 ? (flags | FLAG_UTF8) : (flags & ~FLAG_UTF8));
                }

                // 本地文件头与中央目录保持一致（有的工具只写错一处，两处都修才干净）
                boolean locWrong = false;
                long lh = locOff;
                if (lh == 0xFFFFFFFFL) {
                    long z = zip64LocalOffset(cen, nameAt + nlen, elen);
                    if (z > 0) {
                        lh = z;
                    }
                }
                if (lh >= 0 && lh + 8 <= size) {
                    f.seek(lh);
                    if (readInt(f) == SIG_LOC) {
                        // 本地头布局：sig(0..3) version(4..5) flag(6..7)
                        f.seek(lh + 6);
                        int lflags = readU16(f);
                        if (((lflags & FLAG_UTF8) != 0) != wantUtf8) {
                            f.seek(lh + 6);
                            writeLe16(f, wantUtf8 ? (lflags | FLAG_UTF8) : (lflags & ~FLAG_UTF8));
                            locWrong = true;
                        }
                    }
                }
                if (cenWrong || locWrong) {
                    changed++;
                }
                off += 46 + nlen + elen + clen;
                if (++guard > 2_000_000) {
                    break;
                }
            }
            return changed;
        } finally {
            try {
                f.close();
            } catch (IOException ignored) {
            }
        }
    }

    // ---------- 小工具 ----------

    private static long findEocd(RandomAccessFile f, long size) throws IOException {
        int tailLen = (int) Math.min(size, 66000L);
        byte[] tail = new byte[tailLen];
        f.seek(size - tailLen);
        f.readFully(tail);
        for (int i = tailLen - 22; i >= 0; i--) {
            if (le32(tail, i) == SIG_EOCD) {
                int clen = le16(tail, i + 20);
                if (i + 22 + clen == tailLen) {
                    return size - tailLen + i;
                }
            }
        }
        return -1;
    }

    private static boolean isAscii(byte[] b, int off, int len) {
        for (int i = off; i < off + len; i++) {
            if ((b[i] & 0x80) != 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean isUtf8(byte[] b, int off, int len) {
        int i = off;
        int end = off + len;
        while (i < end) {
            int c = b[i] & 0xFF;
            int need;
            if (c < 0x80) {
                i++;
                continue;
            } else if (c >= 0xC2 && c <= 0xDF) {
                need = 1;
            } else if (c >= 0xE0 && c <= 0xEF) {
                need = 2;
            } else if (c >= 0xF0 && c <= 0xF4) {
                need = 3;
            } else {
                return false;
            }
            if (i + need >= end) {
                return false;
            }
            for (int k = 1; k <= need; k++) {
                int cc = b[i + k] & 0xFF;
                if (cc < 0x80 || cc > 0xBF) {
                    return false;
                }
            }
            i += need + 1;
        }
        return true;
    }

    private static long zip64LocalOffset(byte[] cen, int extraAt, int elen) {
        int i = extraAt;
        int end = extraAt + elen;
        while (i + 4 <= end) {
            int tag = le16(cen, i);
            int ln = le16(cen, i + 2);
            if (tag == 0x0001 && ln >= 8 && i + 12 <= end) {
                return le64(cen, i + 4);
            }
            i += 4 + ln;
        }
        return -1;
    }

    private static int le16(byte[] b, int i) {
        return (b[i] & 0xFF) | ((b[i + 1] & 0xFF) << 8);
    }

    private static int le32(byte[] b, int i) {
        return (b[i] & 0xFF) | ((b[i + 1] & 0xFF) << 8) | ((b[i + 2] & 0xFF) << 16) | ((b[i + 3] & 0xFF) << 24);
    }

    private static long le32u(byte[] b, int i) {
        return le32(b, i) & 0xFFFFFFFFL;
    }

    private static long le64(byte[] b, int i) {
        return le32u(b, i) | (le32u(b, i + 4) << 32);
    }

    /** 小端读取 32 位（zip 全部字段是小端；RandomAccessFile.readInt 是大端，不能用） */
    private static int readInt(RandomAccessFile f) throws IOException {
        int b0 = f.read();
        int b1 = f.read();
        int b2 = f.read();
        int b3 = f.read();
        if ((b0 | b1 | b2 | b3) < 0) {
            throw new java.io.EOFException();
        }
        return b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);
    }

    private static int readU16(RandomAccessFile f) throws IOException {
        int b0 = f.read();
        int b1 = f.read();
        if ((b0 | b1) < 0) {
            throw new java.io.EOFException();
        }
        return b0 | (b1 << 8);
    }

    private static long readLong(RandomAccessFile f) throws IOException {
        long lo = readInt(f) & 0xFFFFFFFFL;
        long hi = readInt(f) & 0xFFFFFFFFL;
        return lo | (hi << 32);
    }

    private static int u16(RandomAccessFile f, long at) throws IOException {
        f.seek(at);
        return readU16(f);
    }

    private static long u32(RandomAccessFile f, long at) throws IOException {
        f.seek(at);
        return readInt(f) & 0xFFFFFFFFL;
    }

    private static void writeLe16(RandomAccessFile f, int v) throws IOException {
        f.write(v & 0xFF);
        f.write((v >>> 8) & 0xFF);
    }
}
