package com.local.waylith.port;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 「下载器下完 → 自动进 mods + 启用排序」的收货口。
 *
 * 合并后它跟我们同一个包，所以它下的东西直接就在我们自己的目录里：
 *   1) 内部暂存：<filesDir>/workshop/<appId>/<publishedFileId>/  ← 它解好的成品（有 About/About.xml）
 *   2) 外部导出：<externalFiles>/Download/**.zip                 ← 玩家自己丢进去的包
 * 两条都扫。收一个就：复制进 game/Mods/<id>_<标题>、补 About/PublishedFileId.txt、
 * 在 ModsConfig.xml 的 <activeMods> 里启用（= 排序里勾上），再记账防重复。
 */
final class WsIntake {

    static final String TAG = "AstraWsdl";

    private static volatile boolean running = false;
    static volatile int lastInstalled = 0;
    static volatile String lastStatus = "";
    static volatile String lastDetail = "";

    private static final Pattern DIGITS = Pattern.compile("(\\d{6,})");

    static File dlRoot(Context c) {
        return new File(WorkshopStore.ext(c), "Download");
    }

    /** 它内部解包后的暂存根：<files>/workshop/<appId>/<fileId> */
    static File stageRoot(Context c) {
        return new File(c.getFilesDir(), "workshop");
    }

    private static File stateDir(Context c) {
        File d = new File(c.getFilesDir(), "ws_intake");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    private static Set<String> loadDone(Context c) {
        Set<String> s = new HashSet<String>();
        File f = new File(stateDir(c), "done.txt");
        if (!f.isFile()) return s;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(f));
            String ln;
            while ((ln = r.readLine()) != null) {
                ln = ln.trim();
                if (ln.length() > 0) s.add(ln);
            }
        } catch (Throwable ignore) {
        } finally {
            if (r != null) try { r.close(); } catch (Throwable ignore) { }
        }
        return s;
    }

    private static void remember(Context c, String key) {
        FileWriter w = null;
        try {
            w = new FileWriter(new File(stateDir(c), "done.txt"), true);
            w.write(key + "\n");
        } catch (Throwable ignore) {
        } finally {
            if (w != null) try { w.close(); } catch (Throwable ignore) { }
        }
    }

    /** 后台扫一遍；onDone 回调（可能不在主线程，调用方自己 post）。 */
    static void sweepAsync(final Context ctx, final Runnable onDone) {
        if (running) return;
        running = true;
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                try {
                    sweep(app);
                } catch (Throwable t) {
                    lastStatus = "收货失败：" + t;
                    Log.w(TAG, "intake sweep fail", t);
                } finally {
                    running = false;
                }
                if (onDone != null) try { onDone.run(); } catch (Throwable ignore) { }
            }
        }, "ws-intake").start();
    }

    static int sweep(Context c) {
        lastInstalled = 0;
        int n = 0;
        n += sweepStaged(c);
        n += sweepZips(c);
        lastInstalled = n;
        if (n == 0 && lastDetail.length() == 0) lastDetail = "下载器没有新下的包";
        return n;
    }

    // ---------------------------------------------------------------- 1) 它解好的成品目录

    private static int sweepStaged(Context c) {
        File root = stageRoot(c);
        if (!root.isDirectory()) return 0;
        File[] apps = root.listFiles();
        if (apps == null) return 0;
        Set<String> done = loadDone(c);
        int n = 0;
        long now = System.currentTimeMillis();
        for (File a : apps) {
            if (!a.isDirectory()) continue;
            File[] items = a.listFiles();
            if (items == null) continue;
            for (File it : items) {
                if (!it.isDirectory()) continue;
                File about = findAbout(it);
                if (about == null) continue;
                String id = it.getName().matches("\\d{6,}") ? it.getName() : idFromAbout(about);
                if (id == null) id = it.getName();
                String key = "dir|" + id + "|" + it.length() + "|" + newest(it, 0);
                if (done.contains(key)) continue;
                if (now - newest(it, 0) < 8000L) continue;   // 可能还在写
                lastStatus = "把下载器的 " + id + " 装进 game/Mods…";
                String title = titleFromMeta(it);
                if (title == null) title = titleOf(it.getName(), id);
                String msg = installDir(c, it, id, title);
                if (msg == null) {
                    n++;
                    remember(c, key);
                    lastStatus = "已装进 game/Mods 并启用排序：" + id;
                } else {
                    lastStatus = "装不上 " + id + "：" + msg;
                }
                lastDetail = lastStatus;
                Log.i(TAG, lastStatus);
            }
        }
        return n;
    }

    /** 它会在暂存目录留一份 metadata.json（里面有工坊标题），有就用它当目录后缀。 */
    private static String titleFromMeta(File itemDir) {
        File meta = new File(itemDir, "metadata.json");
        if (!meta.isFile()) return null;
        String s = readAll(meta);
        if (s == null) return null;
        Matcher m = Pattern.compile("\"(?:title|file_name|name)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.){1,120})\"")
                .matcher(s);
        while (m.find()) {
            String t = m.group(1).replace("\\\"", "\"").replace("\\\\", "\\").trim();
            if (t.length() > 2 && !t.matches("[\\d._-]+")) return t;
        }
        return null;
    }

    private static String readAll(File f) {
        InputStream in = null;
        try {
            in = new FileInputStream(f);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            int cap = 0;
            while ((n = in.read(b)) > 0) {
                bo.write(b, 0, n);
                cap += n;
                if (cap > 262144) break;
            }
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignore) { }
        }
    }

    private static File findAbout(File dir) {        File a = new File(dir, "About/About.xml");
        if (a.isFile()) return a;
        File[] kids = dir.listFiles();
        if (kids != null) {
            for (File k : kids) {
                if (!k.isDirectory()) continue;
                File b = new File(k, "About/About.xml");
                if (b.isFile()) return b;
            }
        }
        return null;
    }

    private static long newest(File dir, int depth) {
        if (dir == null || depth > 5) return 0L;
        long t = dir.lastModified();
        File[] kids = dir.listFiles();
        if (kids != null) {
            for (File k : kids) {
                long v = k.isDirectory() ? newest(k, depth + 1) : k.lastModified();
                if (v > t) t = v;
            }
        }
        return t;
    }

    private static String installDir(Context c, File src, String id, String title) {
        File mods = new File(WorkshopStore.ext(c), "game/Mods");
        if (!mods.isDirectory() && !mods.mkdirs()) return "建不了 game/Mods";
        File inner = new File(src, "About/About.xml").isFile() ? src : firstChildWithAbout(src);
        if (inner == null) return "找不到 About/About.xml";

        File target = new File(mods, WorkshopStore.safeDirName(id, title));
        if (target.exists()) {
            File bak = new File(mods, ".bak_" + id);
            deleteTree(bak);
            if (!target.renameTo(bak)) deleteTree(target);
        }
        File stage = new File(mods, ".staging_" + id);
        deleteTree(stage);
        if (!stage.mkdirs()) return "建不了暂存目录";
        try {
            if (!copyTree(inner, stage)) {
                deleteTree(stage);
                return "复制失败";
            }
            File pid = new File(stage, "About/PublishedFileId.txt");
            if (!pid.isFile()) writeText(pid, id);
            if (!stage.renameTo(target)) {
                if (!copyTree(stage, target)) {
                    deleteTree(stage);
                    return "落位失败（目录被占用？）";
                }
                deleteTree(stage);
            }
            String pkg = WorkshopStore.packageIdOf(new File(target, "About/About.xml"));
            if (pkg != null) WorkshopStore.enablePackage(c, pkg);
            return null;
        } catch (Throwable t) {
            deleteTree(stage);
            return String.valueOf(t.getMessage());
        }
    }

    private static File firstChildWithAbout(File dir) {
        File[] kids = dir.listFiles();
        if (kids != null) {
            for (File k : kids) {
                if (k.isDirectory() && new File(k, "About/About.xml").isFile()) return k;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- 2) 外部 zip（玩家自备/网盘包）

    private static int sweepZips(Context c) {
        List<File> zips = new ArrayList<File>();
        collect(dlRoot(c), zips, 0);
        if (zips.isEmpty()) return 0;
        Set<String> done = loadDone(c);
        long now = System.currentTimeMillis();
        int n = 0;
        WorkshopStore store = new WorkshopStore(c, new WorkshopStore.Sink() {
            public void onChange() { }

            public void onStatus(String s) {
                lastStatus = s;
            }
        });
        for (File z : zips) {
            String key = "zip|" + z.getAbsolutePath() + "|" + z.length() + "|" + z.lastModified();
            if (done.contains(key)) continue;
            if (now - z.lastModified() < 5000L) continue;
            WorkshopStore.Item it = new WorkshopStore.Item();
            it.id = idOfZip(z);
            it.title = titleOf(z.getName(), it.id);
            lastStatus = "正在把 " + z.getName() + " 装进 game/Mods…";
            String msg = store.install(z, it);
            if (msg == null) {
                n++;
                remember(c, key);
                lastStatus = "已装进 game/Mods 并启用：" + it.id;
            } else {
                lastStatus = "装不上（" + z.getName() + "）：" + msg;
                if (msg.contains("不是 RimWorld 模组") || msg.contains("包里没有文件")) remember(c, key);
            }
            lastDetail = lastStatus;
            Log.i(TAG, lastStatus);
        }
        return n;
    }

    private static void collect(File dir, List<File> out, int depth) {
        if (dir == null || depth > 6) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isDirectory()) collect(k, out, depth + 1);
            else if (k.isFile() && k.getName().toLowerCase(Locale.ROOT).endsWith(".zip") && k.length() > 0)
                out.add(k);
        }
    }

    private static String idOfZip(File z) {
        ZipFile zf = null;
        try {
            zf = new ZipFile(z);
            java.util.Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String nm = e.getName().replace('\\', '/').toLowerCase(Locale.ROOT);
                if (nm.endsWith("about/publishedfileid.txt")) {
                    InputStream in = zf.getInputStream(e);
                    byte[] b = new byte[64];
                    int k = in.read(b);
                    in.close();
                    if (k > 0) {
                        String s = new String(b, 0, k, "UTF-8").trim();
                        if (s.matches("\\d{6,}")) {
                            zf.close();
                            return s;
                        }
                    }
                }
            }
        } catch (Throwable ignore) {
        } finally {
            if (zf != null) try { zf.close(); } catch (Throwable ignore) { }
        }
        Matcher m = DIGITS.matcher(z.getName());
        if (m.find()) return m.group(1);
        return "ws" + Math.abs(z.getName().hashCode());
    }

    private static String idFromAbout(File about) {
        try {
            File pid = new File(about.getParentFile(), "PublishedFileId.txt");
            if (pid.isFile()) {
                String s = readText(pid).trim();
                if (s.matches("\\d{6,}")) return s;
            }
        } catch (Throwable ignore) {
        }
        return null;
    }

    private static String titleOf(String name, String id) {
        String nm = name;
        if (nm.toLowerCase(Locale.ROOT).endsWith(".zip")) nm = nm.substring(0, nm.length() - 4);
        nm = nm.replace(id, "").replaceAll("^[\\s_\\-.]+", "").replaceAll("[\\s_\\-.]+$", "");
        nm = nm.replaceAll("[\\[\\]()]", " ").trim();
        return nm.length() == 0 ? ("工坊 " + id) : nm;
    }

    // ---------------------------------------------------------------- 小工具

    private static String readText(File f) {
        InputStream in = null;
        try {
            in = new FileInputStream(f);
            byte[] b = new byte[256];
            int k = in.read(b);
            return k > 0 ? new String(b, 0, k, "UTF-8") : "";
        } catch (Throwable t) {
            return "";
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignore) { }
        }
    }

    private static void writeText(File f, String s) {
        File p = f.getParentFile();
        if (p != null && !p.isDirectory()) p.mkdirs();
        OutputStream out = null;
        try {
            out = new FileOutputStream(f);
            out.write(s.getBytes("UTF-8"));
        } catch (Throwable ignore) {
        } finally {
            if (out != null) try { out.close(); } catch (Throwable ignore) { }
        }
    }

    static boolean copyTree(File src, File dst) {
        if (src == null || dst == null) return false;
        if (src.isDirectory()) {
            if (!dst.isDirectory() && !dst.mkdirs()) return false;
            File[] kids = src.listFiles();
            if (kids == null) return true;
            for (File k : kids) if (!copyTree(k, new File(dst, k.getName()))) return false;
            return true;
        }
        InputStream in = null;
        OutputStream out = null;
        try {
            in = new FileInputStream(src);
            out = new FileOutputStream(dst);
            byte[] b = new byte[64 * 1024];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            out.flush();
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignore) { }
            if (out != null) try { out.close(); } catch (Throwable ignore) { }
        }
    }

    static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteTree(k);
        }
        f.delete();
    }

    // ---------------------------------------------------------------- 自检：把内部目录树吐到外部，adb 直接看

    static void probe(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("filesDir=").append(c.getFilesDir()).append('\n');
        tree(c.getFilesDir(), sb, 0, 3);
        sb.append("\nmod-library=\n");
        tree(new File(c.getFilesDir(), "mod-library"), sb, 0, 4);
        try {
            writeText(new File(WorkshopStore.ext(c), "ws_intake_probe.txt"), sb.toString());
        } catch (Throwable ignore) {
        }
        Log.i(TAG, "probe written");
    }

    private static void tree(File dir, StringBuilder sb, int depth, int maxDepth) {
        if (dir == null || !dir.isDirectory() || depth > maxDepth) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            StringBuilder pad = new StringBuilder();
            for (int i = 0; i < depth; i++) pad.append("  ");
            sb.append(pad).append(k.isDirectory() ? "[D] " : "    ").append(k.getName())
                    .append(k.isDirectory() ? "" : ("  " + k.length() + "B")).append('\n');
            if (k.isDirectory() && depth < maxDepth) tree(k, sb, depth + 1, maxDepth);
        }
    }
}
