package com.local.waylith.port;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Astra 7.7 · 启动器自检 / 自修复（针对「导入成功但进游戏黑屏」）
 *
 * 两份兼容报告暴露的两个断点，都发生在启动器里可以提前收拾干净的地方：
 *  1. game/Mods 里一个模组都没有，但 ModsConfig.xml 里还挂着 N 条 <li> —— 游戏加载到
 *     内容阶段找不到程序集，表现就是黑屏。这里检测到不一致时把排序表按磁盘实际情况重建；
 *  2. 整合包本体是 1.7.4980，移植底座是 1.7.4982 —— 进游戏会弹版本不符，读 Def/程序集
 *     时也可能直接黑屏。这里检测到版本号不一致时给一次「一键对齐」的机会（写 Version.txt，
 *     原文件先备份）。
 *
 * 红线：只在启动器首页跑一次；所有写盘都先备份；失败只记日志不打扰用户。
 */
final class AstraSelfCheck {

    private static final Pattern ACTIVE = Pattern.compile(
            "(?s)(<activeMods>)(.*?)(</activeMods>)");
    private static final Pattern LI = Pattern.compile("(?s)<li>\\s*([^<]+?)\\s*</li>");
    /** 扫每个模组目录都会用到：原来每次调用重编正则，提到类级。 */
    private static final Pattern PACKAGE_ID = Pattern.compile(
            "(?s)<packageId>\\s*([^<]+?)\\s*</packageId>");

    private static boolean ran = false;

    private AstraSelfCheck() {}

    static void run(final Activity host) {
        if (ran || host == null) return;
        ran = true;
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    final String report = check(host);
                    if (report != null && report.length() > 0) {
                        AstraLog.event(host, "selfcheck · " + report);
                    }
                } catch (Throwable th) {
                    AstraLog.event(host, "selfcheck failed · " + th);
                }
            }
        }, "astra-selfcheck");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /* ------------------------------------------------------------- 主流程 */

    private static String check(Activity host) {
        File ext = host.getExternalFilesDir(null);
        if (ext == null) return "no external dir";

        File mods = new File(new File(ext, "game"), "Mods");
        File cfgDir = new File(ext, "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config");
        File cfg = new File(cfgDir, "ModsConfig.xml");

        Set<String> onDisk = scanMods(mods);
        // 傻瓜版正在释放/导入整合包时不要动排序表，避免和导入线程抢写
        if (onDisk.isEmpty() && new File(new File(ext, "packs"), "pack.zip").isFile()) {
            return "import pending \u00b7 skip";
        }
        int liCount = 0;
        ArrayList<String> kept = new ArrayList<String>();
        int dropped = 0;
        String xml = null;

        if (cfg.isFile()) {
            try {
                xml = read(cfg);
                Matcher m = ACTIVE.matcher(xml);
                if (m.find()) {
                    Matcher li = LI.matcher(m.group(2));
                    while (li.find()) {
                        liCount++;
                        String id = li.group(1).trim();
                        // 本体 + 五个官方 DLC 住在 game/Data，不在 game/Mods 里；
                        // 不特判会被当成「不存在的模组」剔掉，游戏再自己补回来——于是 activeMods
                        // 里出现重复的官方条目，玩家看到的就是「冲突的排序」。
                        if (onDisk.isEmpty() || isOfficial(id) || onDisk.contains(id.toLowerCase(Locale.ROOT))) {
                            kept.add(id);
                        } else {
                            dropped++;
                        }
                    }
                }
            } catch (Throwable th) {
                return "read ModsConfig failed · " + th;
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("mods on disk ").append(onDisk.size())
                .append(" · li ").append(liCount);

        // 1) 磁盘上一个模组都没有，排序表却有一堆 li → 排序表整体重置
        if (onDisk.isEmpty() && liCount > 0) {
            try {
                backup(cfg);
                String empty = xml == null ? minimalConfig() : replaceActive(xml, new ArrayList<String>());
                write(cfg, empty);
                sb.append(" → 已重置排序表（Mods 为空）");
                // 7.9：静默处理，玩家不需要知道
            } catch (Throwable th) {
                sb.append(" → 重置失败 ").append(th);
            }
        } else if (dropped > 0) {
            // 2) 排序表里指向不存在的模组 → 过滤成只保留磁盘上真实存在的
            try {
                backup(cfg);
                write(cfg, replaceActive(xml, kept));
                sb.append(" → 已剔除 ").append(dropped).append(" 条不存在的模组");
            } catch (Throwable th) {
                sb.append(" → 过滤失败 ").append(th);
            }
        }

        // 3) 版本线检查（11.0：只记录、不硬改。硬编码 1.7.4982 会让导入 1.7.4995 的玩家
        //    每次启动都被改版本号，模组 supportedVersions 对不上 → 进游戏整片报红）
        File ver = findVersionFile(ext);
        if (ver != null) {
            String v = "";
            try {
                v = read(ver).trim();
            } catch (Throwable ignore) {}
            sb.append(" · version ").append(v);
            String num = firstVersion(v);
            if (num != null) VerAlign.remember(ext, num);
            String conflict = VerAlign.conflict(ext);
            if (conflict != null) sb.append(" · ").append(conflict);
        }
        return sb.toString();
    }

    /* ------------------------------------------------------------- 版本对齐 */

    private static void autoAlign(final File ver, final String cur) {
        try {
            backup(ver);
            String now = read(ver).replaceFirst("1\\.7\\.\\d+", "1.7.4982");
            write(ver, now);
        } catch (Throwable ignore) {
        }
    }

    /** 只用于让上面的匿名类能再次触发 toast，避免嵌套捕获问题。 */
    private static final class Redial {
        static void resume(Activity host) {
            AstraLog.event(host, "selfcheck · version aligned to 1.7.4982");
        }
    }

    /* ------------------------------------------------------------- 工具 */

    /** 给 7.9 前置界面用：数 Mods 里真实存在的模组（按 packageId，比数文件夹准）。 */
    static int modCount(File ext) {
        if (ext == null) return 0;
        File mods = new File(ext, "game/Mods");
        int n = scanMods(mods).size();
        if (n > 0) return n;
        File[] kids = mods.listFiles();
        if (kids == null) return 0;
        int c = 0;
        for (File f : kids) if (f.isDirectory()) c++;
        return c;
    }
    /** 给 7.9 前置界面用：读 ModsConfig.xml 里 activeMods 的条数（= 排序条数）。 */
    static int orderCount(File ext) {
        if (ext == null) return 0;
        File cfg = new File(ext,
                "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml");
        if (!cfg.isFile()) return 0;
        try {
            String xml = read(cfg);
            Matcher m = ACTIVE.matcher(xml);
            if (!m.find()) return 0;
            Matcher li = LI.matcher(m.group(2));
            int n = 0;
            while (li.find()) n++;
            return n;
        } catch (Throwable th) {
            return 0;
        }
    }

    /** 官方内容（本体 + DLC）的 packageId 一律以 ludeon. 开头。 */
    private static boolean isOfficial(String id) {
        return id != null && id.toLowerCase(Locale.ROOT).startsWith("ludeon.");
    }

    private static Set<String> scanMods(File mods) {
        Set<String> out = new LinkedHashSet<String>();
        if (mods == null || !mods.isDirectory()) return out;
        File[] a = mods.listFiles();
        if (a == null) return out;
        for (File f : a) {
            if (!f.isDirectory()) continue;
            String id = packageId(new File(f, "About/About.xml"));
            if (id != null) out.add(id);
            File[] b = f.listFiles();
            if (b == null) continue;
            for (File g : b) {
                if (!g.isDirectory()) continue;
                String id2 = packageId(new File(g, "About/About.xml"));
                if (id2 != null) out.add(id2);
            }
        }
        return out;
    }

    private static String packageId(File about) {
        if (!about.isFile()) return null;
        try {
            String s = read(about);
            Matcher m = PACKAGE_ID.matcher(s);
            if (m.find()) return m.group(1).trim().toLowerCase(Locale.ROOT);
        } catch (Throwable ignore) {}
        return about.getParentFile() != null
                && about.getParentFile().getParentFile() != null
                ? about.getParentFile().getParentFile().getName().toLowerCase(Locale.ROOT) : null;
    }

    private static String replaceActive(String xml, ArrayList<String> ids) {
        Matcher m = ACTIVE.matcher(xml);
        if (!m.find()) return xml;
        StringBuilder inner = new StringBuilder();
        for (String id : ids) {
            inner.append("\n\t\t<li>").append(id).append("</li>");
        }
        if (inner.length() > 0) inner.append("\n\t");
        return xml.substring(0, m.start(2)) + inner + xml.substring(m.end(2));
    }

    private static String minimalConfig() {
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
                + "<ModsConfigData>\n\t<activeMods>\n\t</activeMods>\n"
                + "\t<knownExpansions>\n\t</knownExpansions>\n</ModsConfigData>\n";
    }

    private static File findVersionFile(File ext) {
        String[] cands = {"game/Version.txt", "game/Data/Version.txt", "game/RimWorld/Version.txt"};
        for (String c : cands) {
            File f = new File(ext, c);
            if (f.isFile()) return f;
        }
        return null;
    }

    private static String firstVersion(String s) {
        Matcher m = Pattern.compile("(\\d+\\.\\d+\\.\\d+)").matcher(s == null ? "" : s);
        return m.find() ? m.group(1) : null;
    }

    private static void backup(File f) throws Exception {
        if (f == null || !f.isFile()) return;
        File bak = new File(f.getAbsolutePath() + ".bak");
        write(bak, read(f));
    }

    private static String read(File f) throws Exception {
        byte[] b = new byte[(int) f.length()];
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n <= 0) break;
            off += n;
        }
        in.close();
        return new String(b, 0, off, "UTF-8");
    }

    private static void write(File f, String s) throws Exception {
        File p = f.getParentFile();
        if (p != null && !p.isDirectory()) p.mkdirs();
        FileOutputStream fo = new FileOutputStream(f, false);
        OutputStreamWriter w = new OutputStreamWriter(fo, "UTF-8");
        w.write(s);
        w.flush();
        w.close();
    }

    private static void toast(final Activity host, final String s) {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            public void run() {
                try {
                    android.widget.Toast.makeText(host, s, android.widget.Toast.LENGTH_LONG).show();
                } catch (Throwable ignore) {}
            }
        });
    }
}
