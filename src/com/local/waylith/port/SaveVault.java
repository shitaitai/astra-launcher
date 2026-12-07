package com.local.waylith.port;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 9.5 · 存档搬运。
 *
 * 存档就在 home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Saves 下，
 * 一个殖民地一个 .rws（也可能带同名文件夹）。导入导出都按「整目录打包」处理：
 *
 *   · 导出：Saves 下所有文件打成 zip，落到 Download，顺手能发 QQ；
 *   · 导入：用 TolerantZip 解（GBK 包名也能读），同名文件先进 .astra_bak/<时间戳>/ 再覆盖；
 *   · 全程不删存档，导入失败最多留一个备份目录。
 */
final class SaveVault {

    private SaveVault() {}

    /** home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios */
    static File userData(Context c) {
        File ext = c.getExternalFilesDir(null);
        if (ext == null) ext = c.getFilesDir();
        return new File(ext, "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios");
    }

    static File saves(Context c) {
        File d = new File(userData(c), "Saves");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    static File backupRoot(Context c) {
        return new File(saves(c), ".astra_bak");
    }

    /** 只算 .rws 与子目录，隐藏目录（.astra_bak）跳过 */
    static List<File> listSaves(Context c) {
        List<File> out = new ArrayList<File>();
        File[] all = saves(c).listFiles();
        if (all == null) return out;
        for (File f : all) {
            String n = f.getName();
            if (n.startsWith(".")) continue;
            if (f.isDirectory() || n.toLowerCase(Locale.US).endsWith(".rws")) out.add(f);
        }
        return out;
    }

    static long used(Context c) {
        long n = 0;
        for (File f : listSaves(c)) n += size(f);
        return n;
    }

    static long size(File f) {
        if (f == null) return 0;
        if (f.isFile()) return f.length();
        long n = 0;
        File[] all = f.listFiles();
        if (all != null) for (File x : all) n += size(x);
        return n;
    }

    static String human(long b) {
        if (b < 1024) return b + " B";
        double k = b / 1024.0;
        if (k < 1024) return String.format(Locale.US, "%.0f KB", k);
        double m = k / 1024.0;
        if (m < 1024) return String.format(Locale.US, "%.1f MB", m);
        return String.format(Locale.US, "%.2f GB", m / 1024.0);
    }

    // ------------------------------------------------------------------ 导出

    /** 把 Saves 整目录压成 zip。@return 写入的条目数 */
    static int zip(Context c, File out) throws IOException {
        File dir = saves(c);
        List<File> all = listSaves(c);
        if (all.isEmpty()) throw new IOException("还没有存档");
        ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(out), 256 * 1024));
        z.setLevel(java.util.zip.Deflater.BEST_SPEED);
        int n = 0;
        try {
            for (File f : all) n += add(z, dir, f);
            z.finish();
        } finally {
            try { z.close(); } catch (Throwable ignore) {}
        }
        return n;
    }

    private static int add(ZipOutputStream z, File root, File f) throws IOException {
        String rel = rel(root, f);
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids == null || kids.length == 0) {
                z.putNextEntry(new ZipEntry(rel + "/"));
                z.closeEntry();
                return 1;
            }
            int n = 0;
            for (File k : kids) n += add(z, root, k);
            return n;
        }
        z.putNextEntry(new ZipEntry(rel));
        InputStream in = new BufferedInputStream(new FileInputStream(f), 128 * 1024);
        try {
            byte[] buf = new byte[128 * 1024];
            int r;
            while ((r = in.read(buf)) > 0) z.write(buf, 0, r);
        } finally {
            in.close();
        }
        z.closeEntry();
        return 1;
    }

    private static String rel(File root, File f) {
        String a = root.getAbsolutePath();
        String b = f.getAbsolutePath();
        if (b.startsWith(a)) {
            b = b.substring(a.length());
            while (b.startsWith("/") || b.startsWith("\\")) b = b.substring(1);
        }
        return b.replace('\\', '/');
    }

    // ------------------------------------------------------------------ 导入

    /**
     * 解压到 Saves。同名先备份到 .astra_bak/<时间戳>/。
     * @return new int[]{新增, 覆盖}；抛异常表示整包不可读
     */
    static int[] unzip(Context c, File zip) throws IOException {
        File dest = saves(c);
        String ts = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File bak = new File(backupRoot(c), ts);
        TolerantZip tz = TolerantZip.open(zip);
        int add = 0, over = 0;
        try {
            List<TolerantZip.E> es = tz.entries();
            if (es == null || es.isEmpty()) throw new IOException("包是空的");
            for (TolerantZip.E e : es) {
                String name = safe(e.name);
                if (name == null) continue;
                File out = new File(dest, name);
                if (e.dir) {
                    out.mkdirs();
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.isDirectory()) parent.mkdirs();
                if (out.isFile()) {
                    File b = new File(bak, name);
                    File bp = b.getParentFile();
                    if (bp != null && !bp.isDirectory()) bp.mkdirs();
                    copy(out, b);
                    over++;
                } else {
                    add++;
                }
                InputStream in = tz.stream(e);
                OutputStream o = new BufferedOutputStream(new FileOutputStream(out), 128 * 1024);
                try {
                    byte[] buf = new byte[128 * 1024];
                    int r;
                    while ((r = in.read(buf)) > 0) o.write(buf, 0, r);
                } finally {
                    try { o.close(); } catch (Throwable ignore) {}
                    try { in.close(); } catch (Throwable ignore) {}
                }
            }
        } finally {
            tz.close();
        }
        if (add == 0 && over == 0) throw new IOException("包里没有存档文件");
        return new int[]{add, over};
    }

    /** 去掉包内单一顶层目录 Saves/ 前缀，挡掉 .. 与绝对路径 */
    static String safe(String raw) {
        if (raw == null) return null;
        String n = raw.replace('\\', '/').trim();
        while (n.startsWith("/")) n = n.substring(1);
        if (n.length() == 0) return null;
        if (n.toLowerCase(Locale.US).startsWith("saves/")) n = n.substring(6);
        if (n.length() == 0) return null;
        String[] seg = n.split("/");
        List<String> keep = new ArrayList<String>();
        for (String s : seg) {
            if (s.length() == 0 || s.equals(".")) continue;
            if (s.equals("..")) return null;
            if (s.startsWith(".astra_bak")) return null;
            keep.add(s);
        }
        if (keep.isEmpty()) return null;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < keep.size(); i++) {
            if (i > 0) b.append('/');
            b.append(keep.get(i));
        }
        return b.toString();
    }

    /** 通用解包（模组 zip 用）：不做 Saves 前缀裁剪、不备份，纯铺开 */
    static int unzipInto(File zip, File dest) throws IOException {
        TolerantZip tz = TolerantZip.open(zip);
        int n = 0;
        try {
            List<TolerantZip.E> es = tz.entries();
            for (TolerantZip.E e : es) {
                String raw = e.name.replace('\\', '/');
                while (raw.startsWith("/")) raw = raw.substring(1);
                if (raw.length() == 0) continue;
                if (raw.contains("..")) continue;
                File out = new File(dest, raw);
                if (e.dir) {
                    out.mkdirs();
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.isDirectory()) parent.mkdirs();
                InputStream in = tz.stream(e);
                OutputStream o = new BufferedOutputStream(new FileOutputStream(out), 128 * 1024);
                try {
                    byte[] buf = new byte[128 * 1024];
                    int r;
                    while ((r = in.read(buf)) > 0) o.write(buf, 0, r);
                } finally {
                    try { o.close(); } catch (Throwable ignore) {}
                    try { in.close(); } catch (Throwable ignore) {}
                }
                n++;
            }
        } finally {
            tz.close();
        }
        return n;
    }

    /** 递归删除；返回腾出来的字节数 */
    static long wipe(File f) {
        if (f == null || !f.exists()) return 0;
        long n = 0;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) n += wipe(k);
            f.delete();
            return n;
        }
        n = f.length();
        f.delete();
        return n;
    }

    static void copy(File a, File b) throws IOException {
        InputStream in = new BufferedInputStream(new FileInputStream(a), 128 * 1024);
        try {
            OutputStream o = new BufferedOutputStream(new FileOutputStream(b), 128 * 1024);
            try {
                byte[] buf = new byte[128 * 1024];
                int r;
                while ((r = in.read(buf)) > 0) o.write(buf, 0, r);
            } finally {
                o.close();
            }
        } finally {
            in.close();
        }
    }
}