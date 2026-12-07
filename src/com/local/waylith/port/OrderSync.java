package com.local.waylith.port;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 9.5 · 游戏内排序回收。
 *
 * 游戏自己会重写 ModsConfig.xml：玩家在游戏里拖动排序、开一个新档、或者点「自动排序」，
 * 文件里的 <activeMods> 顺序就变了。启动器这边如果不认，下次导入整合包/保存变动就把玩家
 * 在游戏里排好的顺序覆盖掉 —— 这是最容易把人劝退的一种「丢档感」。
 *
 * 做法：每次启动器写完 ModsConfig 就记一份指纹（长度 + 修改时间 + 顺序），
 * 下次进启动器先比指纹；指纹变了就解析当前 <activeMods>，和记录的顺序比：
 *   · 只是文件被动过、顺序没变 → 静默更新指纹；
 *   · 顺序真的不一样 → 弹一句「要不要保存并启用游戏内这套排序」。
 * 玩家说「先不管」也记下这次指纹，避免每次开启动器都被问一遍。
 */
final class OrderSync {

    private static final Pattern LI = Pattern.compile("<li>([^<]*)</li>");

    private OrderSync() {}

    static File cfg(Context c) {
        File ext = c.getExternalFilesDir(null);
        if (ext == null) ext = c.getFilesDir();
        return new File(ext, "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml");
    }

    private static File dir(Context c) {
        File ext = c.getExternalFilesDir(null);
        if (ext == null) ext = c.getFilesDir();
        File d = new File(ext, "astra_orders");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    private static File stamp(Context c) { return new File(dir(c), ".applied.txt"); }

    private static File dismiss(Context c) { return new File(dir(c), ".dismiss.txt"); }

    // ------------------------------------------------------------------ 读

    /** 只取 <activeMods> 里的 id，<knownExpansions> 不算 */
    static List<String> ids(File cfg) {
        List<String> out = new ArrayList<String>();
        String text = read(cfg);
        if (text == null) return out;
        int a = text.indexOf("<activeMods>");
        if (a < 0) return out;
        int b = text.indexOf("</activeMods>", a);
        if (b < 0) b = text.length();
        Matcher m = LI.matcher(text.substring(a, b));
        while (m.find()) {
            String s = m.group(1).trim();
            if (s.length() > 0 && !out.contains(s)) out.add(s);
        }
        return out;
    }

    static String sig(File f) {
        if (f == null || !f.isFile()) return "none";
        return f.length() + ":" + f.lastModified();
    }

    // ------------------------------------------------------------------ 写

    /** 启动器刚写完 ModsConfig，记一份指纹当基线 */
    static void mark(Context c) {
        File f = cfg(c);
        if (!f.isFile()) return;
        write(stamp(c), sig(f), ids(f));
        try { if (dismiss(c).isFile()) dismiss(c).delete(); } catch (Throwable ignore) {}
    }

    static boolean adopt(Context c) {
        File f = cfg(c);
        if (!f.isFile()) return false;
        List<String> now = ids(f);
        if (now.isEmpty()) return false;
        write(stamp(c), sig(f), now);
        try { if (dismiss(c).isFile()) dismiss(c).delete(); } catch (Throwable ignore) {}
        AstraLog.event(c, "order adopt · " + now.size() + " 条");
        return true;
    }

    // ------------------------------------------------------------------ 比

    static final class Drift {
        List<String> inGame = new ArrayList<String>();
        List<String> local = new ArrayList<String>();
        List<String> added = new ArrayList<String>();
        List<String> removed = new ArrayList<String>();
        boolean reordered;
    }

    /** null = 没差别/没基线/没配置文件 */
    static Drift diff(Context c) {
        File f = cfg(c);
        if (!f.isFile()) return null;
        String s = read(stamp(c));
        if (s == null) return null;                 // 从没写过基线，不打扰
        Drift d = new Drift();
        d.inGame = ids(f);
        List<String> lines = lines(s);
        if (lines.size() > 0) d.local = lines;
        if (d.inGame.isEmpty()) return null;
        for (String id : d.inGame) if (!contains(d.local, id)) d.added.add(id);
        for (String id : d.local) if (!contains(d.inGame, id)) d.removed.add(id);
        d.reordered = d.added.isEmpty() && d.removed.isEmpty() && !sameOrder(d.inGame, d.local);
        if (d.added.isEmpty() && d.removed.isEmpty() && !d.reordered) return null;
        return d;
    }

    /** 启动器每次起来问一次；sig 没变就完全跳过 */
    static void check(final Activity host, final boolean force) {
        try {
            final File f = cfg(host);
            if (!f.isFile()) return;
            final String sg = sig(f);
            if (!force) {
                String ds = read(dismiss(host));
                if (ds != null && ds.startsWith(sg)) return;
                String st = read(stamp(host));
                if (st == null) return;             // 没有基线：第一次装，不提示
                if (st.startsWith(sg)) return;      // 文件没动过
            }
            final Drift d = diff(host);
            if (d == null) {
                // 文件被碰过但顺序一致：静默对齐基线
                if (read(stamp(host)) != null) mark(host);
                return;
            }
            String title = d.reordered ? "游戏内排序变了" : "游戏里的模组列表变了";
            StringBuilder msg = new StringBuilder();
            msg.append("游戏内：").append(d.inGame.size()).append(" 个启用\n");
            msg.append("启动器记录：").append(d.local.size()).append(" 个启用\n\n");
            if (!d.added.isEmpty()) msg.append("游戏里新开：").append(brief(d.added)).append('\n');
            if (!d.removed.isEmpty()) msg.append("游戏里关掉：").append(brief(d.removed)).append('\n');
            if (d.reordered) msg.append("顺序和你上次保存的不一样。\n");
            msg.append("\n要把游戏内这套排序保存下来，以后启动就用它吗？");
            P5.dlg(host)
                    .setTitle(title)
                    .setMessage(msg.toString())
                    .setPositiveButton("保存并启用", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface dlg, int w) {
                            if (adopt(host)) toast(host, "已采用游戏内排序（" + d.inGame.size() + " 个）");
                            else toast(host, "读不到 activeMods，没有保存");
                        }
                    })
                    .setNegativeButton("先不管", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface dlg, int w) {
                            write(dismiss(host), sg + "\n", null);
                        }
                    })
                    .show();
        } catch (Throwable t) {
            AstraLog.event(host, "order sync check failed · " + t);
        }
    }

    // ------------------------------------------------------------------ 工具

    private static String brief(List<String> ids) {
        StringBuilder b = new StringBuilder();
        int n = Math.min(3, ids.size());
        for (int i = 0; i < n; i++) {
            if (i > 0) b.append("、");
            b.append(ids.get(i));
        }
        if (ids.size() > n) b.append(" 等 ").append(ids.size()).append(" 个");
        return b.toString();
    }

    private static boolean contains(List<String> l, String s) {
        for (String x : l) if (x.equalsIgnoreCase(s)) return true;
        return false;
    }

    private static boolean sameOrder(List<String> a, List<String> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!a.get(i).equalsIgnoreCase(b.get(i))) return false;
        return true;
    }

    private static List<String> lines(String s) {
        List<String> out = new ArrayList<String>();
        if (s == null) return out;
        String[] arr = s.replace("\r", "").split("\n");
        for (int i = 0; i < arr.length; i++) {
            String x = arr[i].trim();
            if (i == 0 && x.indexOf(':') > 0) continue;   // 指纹行
            if (x.length() > 0) out.add(x);
        }
        return out;
    }

    private static void write(File f, String sig, List<String> ids) {
        try {
            StringBuilder b = new StringBuilder();
            b.append(sig).append('\n');
            if (ids != null) {
                for (String s : ids) b.append(s).append('\n');
            }
            FileOutputStream o = new FileOutputStream(f);
            try {
                o.write(b.toString().getBytes("UTF-8"));
            } finally {
                o.close();
            }
        } catch (Throwable t) {
            AstraLog.event(null, "order stamp write failed · " + t);
        }
    }

    static String read(File f) {
        if (f == null || !f.isFile()) return null;
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try {
                byte[] buf = new byte[32 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                    if (bo.size() > 4 * 1024 * 1024) break;
                }
            } finally {
                in.close();
            }
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    private static void toast(Activity a, String s) {
        try { Toast.makeText(a, s, Toast.LENGTH_SHORT).show(); } catch (Throwable ignore) {}
    }

    static String fmt(List<String> l) {
        return String.format(Locale.US, "%d", l.size());
    }
}