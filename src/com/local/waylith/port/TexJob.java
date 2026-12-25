package com.local.waylith.port;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 11.6 · 贴图压缩引擎（与界面解耦）。
 *
 * 旧 TexToolActivity 的自绘界面退役后，压缩/回滚这套算法原样搬到这里，
 * 由新的 TexPclActivity 用蓝白界面驱动。逻辑一字未改：只重编码、可选降采样、
 * 只有确实更小才替换、先备份到 astra_texbak 才动原图。
 */
final class TexJob {

    interface Cb {
        void onLog(String s);
        void onStat(String s);
        void onBar(int per1000);
        void onDone(String tail);
    }

    private interface Walker {
        void onFile(File f, long len);
    }

    private TexJob() {}

    static File modsDir(Context c) {
        File ext = c.getExternalFilesDir(null);
        if (ext == null) ext = c.getFilesDir();
        return new File(ext, "game/Mods");
    }

    static File backupRoot(Context c) {
        File ext = c.getExternalFilesDir(null);
        if (ext == null) ext = c.getFilesDir();
        return new File(ext, "astra_texbak");
    }

    static List<File> backupStamps(Context c) {
        List<File> out = new ArrayList<File>();
        File[] fs = backupRoot(c).listFiles();
        if (fs != null) for (File f : fs) if (f.isDirectory()) out.add(f);
        java.util.Collections.sort(out, new java.util.Comparator<File>() {
            public int compare(File a, File b) { return b.getName().compareTo(a.getName()); }
        });
        return out;
    }

    /** 扫一遍：返回 {PNG 个数, 总字节, 可处理字节}。 */
    static long[] scan(Context c, File scope, long minBytes) {
        final long[] n = {0, 0, 0};
        walk(c, scope, new Walker() {
            public void onFile(File f, long len) {
                n[0]++;
                n[1] += len;
                if (len >= minBytes) n[2] += len;
            }
        });
        return n;
    }

    /** 真正压：逐张处理，可中途停（stop[0]=true）。 */
    static void run(final Context c, final File scope, final int maxEdge, final boolean backup,
                    final long minBytes, final Cb cb, final boolean[] stop) {
        final String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                .format(new java.util.Date());
        final File bakDir = backup ? new File(backupRoot(c), stamp) : null;
        cb.onLog("==== 开始 · " + stamp + " · 缩放=" + (maxEdge == 0 ? "关" : String.valueOf(maxEdge))
                + " · 备份=" + backup + " ====");

        final List<File> list = new ArrayList<File>();
        walk(c, scope, new Walker() {
            public void onFile(File f, long len) {
                if (len >= minBytes) list.add(f);
            }
        });
        final int total = list.size();
        cb.onLog("[清单] 待处理 " + fmt(total) + " 张");

        final int[] n = {0, 0};
        final long[] saved = {0};
        long lastUi = 0;
        for (int i = 0; i < total; i++) {
            if (stop[0]) break;
            File f = list.get(i);
            long before = f.length();
            boolean ok = compressOne(c, f, maxEdge, backup, bakDir, cb);
            if (ok) {
                long after = f.length();
                if (after < before) {
                    n[0]++;
                    saved[0] += (before - after);
                } else n[1]++;
            } else n[1]++;

            long now = System.currentTimeMillis();
            if (now - lastUi > 400 || i == total - 1) {
                lastUi = now;
                final int done = i + 1;
                cb.onBar((int) (1000L * done / Math.max(1, total)));
                cb.onStat("已处理 " + fmt(done) + "/" + fmt(total) + " · 省下 " + mb(saved[0]));
            }
        }
        String tail = "\n==== 结束 · 处理 " + fmt(n[0]) + " 张 · 跳过 " + fmt(n[1])
                + " · 省下 " + mb(saved[0]) + " ====\n";
        cb.onLog(tail);
        cb.onDone(tail);
    }

    // ================================================================ 内部

    private static void walk(Context c, File scope, Walker cb) {
        if (scope != null) {
            File tex = new File(scope, "Textures");
            if (tex.isDirectory()) walkDir(tex, cb, 0);
            return;
        }
        File root = modsDir(c);
        File[] mods = root.listFiles();
        if (mods == null) return;
        for (File m : mods) {
            File tex = new File(m, "Textures");
            if (!tex.isDirectory()) continue;
            walkDir(tex, cb, 0);
        }
    }

    private static void walkDir(File d, Walker cb, int depth) {
        if (depth > 12) return;
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) walkDir(f, cb, depth + 1);
            else if (f.getName().toLowerCase(Locale.US).endsWith(".png")) cb.onFile(f, f.length());
        }
    }

    private static boolean compressOne(Context c, File f, int maxEdge, boolean backup,
                                       File bakDir, Cb cb) {
        File tmp = null;
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), probe);
            if (probe.outWidth <= 0 || probe.outHeight <= 0) return false;
            long px = (long) probe.outWidth * (long) probe.outHeight;
            if (px * 4L > 64L * 1024 * 1024) {
                cb.onLog("跳过(过大) " + f.getName() + " " + probe.outWidth + "x" + probe.outHeight);
                return false;
            }

            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap src = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (src == null) return false;

            Bitmap out = src;
            int longEdge = Math.max(src.getWidth(), src.getHeight());
            if (maxEdge > 0 && longEdge > maxEdge) {
                float k = (float) maxEdge / longEdge;
                int nw = Math.max(1, Math.round(src.getWidth() * k));
                int nh = Math.max(1, Math.round(src.getHeight() * k));
                out = Bitmap.createScaledBitmap(src, nw, nh, true);
            }

            File dir = f.getParentFile();
            tmp = new File(dir, f.getName() + ".astra.tmp");
            FileOutputStream fos = new FileOutputStream(tmp);
            boolean wrote = out.compress(Bitmap.CompressFormat.PNG, 100, fos);
            fos.flush();
            fos.close();
            if (out != src) out.recycle();
            src.recycle();
            if (!wrote || !tmp.isFile() || tmp.length() == 0) { tmp.delete(); return false; }

            BitmapFactory.Options chk = new BitmapFactory.Options();
            chk.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(tmp.getAbsolutePath(), chk);
            if (chk.outWidth <= 0 || chk.outHeight <= 0) { tmp.delete(); return false; }

            long newLen = tmp.length();
            if (newLen >= f.length() - Math.max(1024L, (long) (f.length() * 0.005))) {
                tmp.delete();
                return false;
            }

            if (backup && bakDir != null) {
                File rel = relativeTo(modsDir(c), f);
                File dst = new File(bakDir, rel.getPath());
                File p = dst.getParentFile();
                if (p != null && !p.isDirectory()) p.mkdirs();
                if (!f.renameTo(dst)) copy(f, dst);
            }
            if (!tmp.renameTo(f)) {
                copy(tmp, f);
                tmp.delete();
            }
            return true;
        } catch (Throwable t) {
            if (tmp != null) tmp.delete();
            cb.onLog("失败 " + f.getAbsolutePath() + " · " + t.getClass().getSimpleName());
            return false;
        }
    }

    static int[] restore(Context c, File stamp) {
        final int[] n = {0, 0};
        restoreTree(stamp, modsDir(c), n);
        return n;
    }

    private static void restoreTree(File src, File dst, int[] n) {
        File[] fs = src.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            File t = new File(dst, f.getName());
            if (f.isDirectory()) {
                if (!t.isDirectory()) t.mkdirs();
                restoreTree(f, t, n);
            } else {
                try {
                    if (t.exists()) t.delete();
                    if (!f.renameTo(t)) { copy(f, t); f.delete(); }
                    n[0]++;
                } catch (Throwable e) { n[1]++; }
            }
        }
    }

    private static File relativeTo(File base, File f) {
        String b = base.getAbsolutePath();
        String a = f.getAbsolutePath();
        if (a.startsWith(b)) {
            String r = a.substring(b.length());
            while (r.startsWith("/")) r = r.substring(1);
            return new File(r);
        }
        return new File(f.getName());
    }

    private static void copy(File from, File to) {
        try {
            File p = to.getParentFile();
            if (p != null && !p.isDirectory()) p.mkdirs();
            RandomAccessFile in = new RandomAccessFile(from, "r");
            RandomAccessFile out = new RandomAccessFile(to, "rw");
            out.setLength(0);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.close();
            in.close();
        } catch (Throwable ignore) {}
    }

    static String fmt(long n) { return String.valueOf(n); }

    static String mb(long bytes) {
        if (bytes <= 0) return "0 MB";
        if (bytes < 1024L * 1024L) return (bytes / 1024L) + " KB";
        double d = bytes / (1024.0 * 1024.0);
        return String.format(Locale.US, "%.1f MB", d);
    }
}
