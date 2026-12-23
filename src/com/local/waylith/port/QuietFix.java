package com.local.waylith.port;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 7.9 · 静默治理：把会「吓到玩家」的东西在启动前直接抹平，不弹任何窗。
 *
 *  1. args.txt   —— 去掉 -Verbose（日志刷屏的源头），保留 -NoCrashDialog；
 *  2. Version.txt —— 与底座 setup/version.txt 对齐（旧版本提示的根源），改前备份 .bak；
 *  3. Prefs.xml  —— 语言锁成简体中文（英文界面的根源），缺键就补，改前备份；
 *  4. 内存       —— 玩家没手动设过就按整机内存自动分配一档写进 runtimeconfig。
 *
 * 全部是「能改就改，改不动就算了」，任何异常都只写 logs/import.txt。
 */
final class QuietFix {

    private static final String LANG = "ChineseSimplified";
    /** 安卓上必崩、且会让 RimWorld 重置整个模组列表的模组（静默剔除）。 */
    private static final String[] BAD_MODS = {"vr.missilegirl"};
    /**
     * 本体 + 五个 DLC。RimWorld 要求它们必须出现在 &lt;activeMods&gt; 里且排在最前：
     * 少写的话 Core 的 Defs 会被排到模组之后加载，抽象父节/StatDef 找不到，
     * def 生成阶段直接抛 NRE，游戏随后把整张模组表重置成 6 条——就是玩家看到的
     * 「Recovered from incompatible or corrupted mods errors」。
     */
    private static final String[] CORE_IDS = {
            "ludeon.rimworld",
            "ludeon.rimworld.royalty",
            "ludeon.rimworld.ideology",
            "ludeon.rimworld.biotech",
            "ludeon.rimworld.anomaly",
            "ludeon.rimworld.odyssey"
    };
    private static final String CFG_REL =
            "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config";

    private QuietFix() {}

    /** 后台跑一遍；前台启动前也会同步跑一次（很快）。 */
    static void run(final Context ctx) {
        Thread t = new Thread(new Runnable() {
            public void run() {
                try { apply(ctx); } catch (Throwable ignore) {}
            }
        }, "astra-quiet");
        t.setDaemon(true);
        t.start();
    }

    static void apply(Context ctx) {
        File ext = ctx.getExternalFilesDir(null);
        if (ext == null) return;
        // 每一步都单独兜住：前面某一步抛异常不能挡住后面的治理
        try { coreOrder(ctx, new File(ext, CFG_REL + "/ModsConfig.xml")); } catch (Throwable ignore) {}
        try { args(ctx, new File(ext, "game")); } catch (Throwable ignore) {}
        try { version(ctx, ext); } catch (Throwable ignore) {}
        try { orderGuard(ctx, ext); } catch (Throwable ignore) {}
        try { mods(ctx, ext); } catch (Throwable ignore) {}
        try { dlcDup(ctx, ext); } catch (Throwable ignore) {}
        try { coreOrder(ctx, new File(ext, CFG_REL + "/ModsConfig.xml")); } catch (Throwable ignore) {}
        try { coreOrder(ctx, new File(ext, "astra_orders/ModsConfig.keep.xml")); } catch (Throwable ignore) {}
        try { language(ctx, ext); } catch (Throwable ignore) {}
        try { xmlScrub(ctx, ext); } catch (Throwable ignore) {}
        try { langScrub(ctx, ext); } catch (Throwable ignore) {}
        try { portRuntime(ctx, ext); } catch (Throwable ignore) {}
        try { memory(ctx, ext); } catch (Throwable ignore) {}
    }

    /** 启动前必须已经生效的三件（语言/版本/参数），代价很小，直接同步跑。 */
    static void applyFast(Context ctx) {
        File ext = ctx.getExternalFilesDir(null);
        if (ext == null) return;
        try { coreOrder(ctx, new File(ext, CFG_REL + "/ModsConfig.xml")); } catch (Throwable ignore) {}
        try { args(ctx, new File(ext, "game")); } catch (Throwable ignore) {}
        try { version(ctx, ext); } catch (Throwable ignore) {}
        try { orderGuard(ctx, ext); } catch (Throwable ignore) {}
        try { mods(ctx, ext); } catch (Throwable ignore) {}
        try { coreOrder(ctx, new File(ext, CFG_REL + "/ModsConfig.xml")); } catch (Throwable ignore) {}
        try { language(ctx, ext); } catch (Throwable ignore) {}
        try { xmlScrub(ctx, ext); } catch (Throwable ignore) {}
        try { langScrub(ctx, ext); } catch (Throwable ignore) {}
        try { portRuntime(ctx, ext); } catch (Throwable ignore) {}
        try { memory(ctx, ext); } catch (Throwable ignore) {}
    }

    // ------------------------------------------------------------------ args

    private static void args(Context ctx, File game) {
        File f = new File(game, "args.txt");
        if (!game.isDirectory()) return;
        String s = f.isFile() ? read(f) : "";
        List<String> keep = new ArrayList<String>();
        for (String line : s.split("\\r?\\n")) {
            String v = line.trim();
            if (v.length() == 0) continue;
            if (v.equalsIgnoreCase("-Verbose")) continue;      // 日志刷屏，玩家看不到也看不懂
            if (v.startsWith("-logfile")) continue;            // 自定义日志路径会写进他处，统一用默认
            if (keep.contains(v)) continue;
            keep.add(v);
        }
        if (!keep.contains("-NoCrashDialog")) keep.add("-NoCrashDialog");
        StringBuilder sb = new StringBuilder();
        for (String v : keep) sb.append(v).append('\n');
        String out = sb.toString();
        if (out.equals(s)) return;
        write(f, out);
        PackRecover.note(ctx, "quiet: args.txt 已收敛为 " + keep);
    }

    // ------------------------------------------------------------------ 版本

    /** 移植底座的原始版本（PortMobile.dll 里写死的常量，第一次就记下来，之后 DLL 被对齐也不丢）。 */
    private static final String BASE_FILE = "game/.portbase.txt";

    private static void version(Context ctx, File ext) {
        File ver = new File(ext, "game/Version.txt");
        // 11.0：玩家实际导入的那份游戏版本才是唯一真相。
        // 10.x 这里会把 1.7.4982 改写成底座记录里的 1.7.4976，和整合包里模组的
        // supportedVersions 对不上，进游戏整片报红 —— 现在只在文件缺失时补一份，绝不改回去。
        String g = VerAlign.game(ext);
        // 修旧账：10.x 会把 Version.txt 改成底座版本，原值留在 Version.txt.bak 里。
        // 这里一次性还原成玩家真正导入的那个版本，否则老用户升级上来依旧是错的版本号。
        File bak = new File(ver.getParentFile(), "Version.txt.bak");
        if (ver.isFile() && bak.isFile()) {
            String bv = findVersion(read(bak));
            String cv = findVersion(read(ver));
            if (bv != null && cv != null && !bv.equals(cv)) {
                try {
                    write(ver, read(bak));
                    VerAlign.remember(ext, bv);
                    PackRecover.note(ctx, "quiet: 版本号被旧版改坏，已按原值还原 → " + bv);
                    g = bv;
                } catch (Throwable th) {
                    PackRecover.note(ctx, "quiet: 版本号还原失败 " + th);
                }
            }
        }
        if (!ver.isFile()) {
            if (g == null) return;
            try {
                write(ver, g);
                PackRecover.note(ctx, "quiet: Version.txt 缺失，按实际游戏版本补 " + g);
            } catch (Throwable th) {
                PackRecover.note(ctx, "quiet: Version.txt 补写失败 " + th);
            }
            return;
        }
        if (g != null) VerAlign.remember(ext, g);
        String cur = read(ver);
        if (g != null && !cur.contains(g)) {
            // 只提示，不动文件：让玩家知道版本不一致，而不是被偷偷改成另一个号
            PackRecover.note(ctx, "quiet: 版本不一致 · Version.txt=" + findVersion(cur)
                    + " 实际游戏=" + g + "（保持原样，不改写）");
        }
    }

    /** 读移植层 DLL 里写死的「本版按哪个游戏版本做的」常量（UTF-16LE，如 1.7.4982）。 */
    private static String dllVersion(File dll) {
        if (dll == null || !dll.isFile()) return null;
        try {
            byte[] data = readBytes(dll);
            byte[] head = "1.7.".getBytes("UTF-16LE");
            int i = 0;
            while (true) {
                int at = indexOf(data, head, i);
                if (at < 0) return null;
                i = at + 2;
                if (at + 16 > data.length) return null;
                String got = new String(data, at, 16, "UTF-16LE");
                if (got.matches("1\\.7\\.\\d{4}")) return got;
            }
        } catch (Throwable th) {
            return null;
        }
    }

    private static String findVersion(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\\d+\\.\\d+\\.\\d+").matcher(s == null ? "" : s);
        return m.find() ? m.group() : null;
    }

    // ------------------------------------------------------------------ 语言

    private static void language(Context ctx, File ext) {
        String lang = langFolder(ext);
        File prefs = new File(ext, CFG_REL + "/Prefs.xml");
        // 首次启动游戏还没写过 Prefs.xml —— 直接预置一份中文档，免得第一眼是英文
        if (!prefs.isFile()) {
            try {
                File dir = prefs.getParentFile();
                if (dir != null && !dir.isDirectory()) dir.mkdirs();
                write(prefs, "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<PrefsData>\n  <langFolderName>"
                        + lang + "</langFolderName>\n</PrefsData>\n");
                PackRecover.note(ctx, "quiet: 预置 Prefs.xml 中文默认 " + lang);
            } catch (Throwable th) {
                PackRecover.note(ctx, "quiet: 预置 Prefs.xml 失败 " + th);
            }
            return;
        }
        String s = read(prefs);
        if (s == null || s.length() == 0) return;

        String next = s;
        // RimWorld 1.5 真实键名是 <langFolderName>，值必须等于语言目录名本身
        if (s.contains("<langFolderName>")) {
            next = s.replaceAll("<langFolderName>[^<]*</langFolderName>",
                    "<langFolderName>" + lang + "</langFolderName>");
        } else if (s.contains("<LanguageName>")) {
            next = s.replaceAll("<LanguageName>[^<]*</LanguageName>",
                    "<LanguageName>" + lang + "</LanguageName>");
        } else if (s.contains("<languageData>")) {
            // 1.4 起 languageData 里嵌的是 <langFolderName>；直接把名字当文本塞进去，
            // 游戏解析不出来就整套退回英文 —— 这就是「简中选不上」最常见的一种坏档。
            int at = s.indexOf("<languageData>");
            int end = s.indexOf("</languageData>", at);
            String inner = end > at ? s.substring(at + 14, end) : "";
            if (inner.contains("<langFolderName>")) {
                next = s.replaceAll("<langFolderName>[^<]*</langFolderName>",
                        "<langFolderName>" + lang + "</langFolderName>");
            } else if (end > at) {
                next = s.substring(0, at + 14) + "\n    <langFolderName>" + lang
                        + "</langFolderName>" + s.substring(end);
            }
        } else {
            int at = s.indexOf('>');
            if (at > 0) {
                next = s.substring(0, at + 1) + "\n  <langFolderName>" + lang + "</langFolderName>"
                        + s.substring(at + 1);
            }
        }
        if (next.equals(s)) return;
        File bak = new File(prefs.getParentFile(), "Prefs.xml.astra-bak");
        try {
            if (!bak.exists()) write(bak, s);
            write(prefs, next);
            PackRecover.note(ctx, "quiet: Prefs.xml 语言锁为简体中文");
        } catch (Throwable th) {
            PackRecover.note(ctx, "quiet: Prefs.xml 改语言失败 " + th);
        }
    }

    /**
     * 语言目录的真实名字。RimWorld 的目录叫「ChineseSimplified (简体中文)」，
     * 只写 ChineseSimplified 会匹配不上，游戏就悄悄退回英文——必须先探测再写。
     */    private static String langFolder(File ext) {
        File data = new File(ext, "game/Data");
        File[] packs = data.listFiles();
        if (packs != null) {
            for (File p : packs) {
                File[] ls = new File(p, "Languages").listFiles();
                if (ls == null) continue;
                for (File x : ls) {
                    String n = x.getName();
                    if (n.startsWith("ChineseSimplified")) return n;
                }
            }
        }
        return LANG;
    }

    // ------------------------------------------------------- 11.0 对外入口（主页「版本设置 → 语言」用）

    /** 当前会被写进 Prefs.xml 的语言目录名。 */
    static String langFolderPublic(File ext) {
        try { return langFolder(ext); } catch (Throwable t) { return LANG; }
    }

    /** 手动重写一次语言配置（玩家点「重新写入」时调用）。 */
    static void lockLanguagePublic(Context ctx, File ext) {
        try { language(ctx, ext); } catch (Throwable ignore) {}
    }

    // ------------------------------------------------------------------ 模组


    /**
     * 排序守卫（8.1 口径）：玩家在游戏内排的顺序是唯一真相，启动器只兜「被游戏重置」这一种情况。
     *
     *  1. 只有整张表被清空 / 只剩本体+DLC 时，才还原玩家最后一次的快照；
     *  2. 其它任何时候都不回写，快照只「跟随」玩家（内容一致就不碰，避免每次启动都写盘）；
     *  3. 玩家故意只启用少量模组也不会再被吞回去（8.0 的 n&lt;40 判据会把这种情况误判成被重置）。
     */
    private static void orderGuard(Context ctx, File ext) {
        File cfg = new File(ext, CFG_REL + "/ModsConfig.xml");
        if (!cfg.isFile()) return;
        File dir = new File(ext, "astra_orders");
        File keep = new File(dir, "ModsConfig.keep.xml");
        String s = read(cfg);
        if (s == null) return;
        List<String> ids = activeList(s);
        int n = ids.size();

        boolean wiped = n == 0 || (n <= CORE_IDS.length + 2 && allCore(ids));
        if (wiped && keep.isFile()) {
            String k = read(keep);
            int kn = activeList(k).size();
            if (kn > n) {
                write(cfg, k);
                PackRecover.note(ctx, "quiet: 排序被游戏重置，已还原玩家最后排序 " + kn + " 条");
                return;
            }
        }

        if (n > CORE_IDS.length) {
            String k = keep.isFile() ? read(keep) : "";
            if (!activeList(k).equals(ids)) {
                dir.mkdirs();
                write(keep, s);
                PackRecover.note(ctx, "quiet: 排序快照跟随玩家 " + n + " 条");
            }
        }
    }

    private static boolean allCore(List<String> ids) {
        for (String id : ids) {
            boolean core = false;
            for (String c : CORE_IDS) {
                if (c.equalsIgnoreCase(id)) {
                    core = true;
                    break;
                }
            }
            if (!core) return false;
        }
        return true;
    }

    private static List<String> activeList(String s) {
        List<String> out = new ArrayList<String>();
        if (s == null) return out;
        int a = s.indexOf("<activeMods>");
        int b = s.indexOf("</activeMods>");
        if (a < 0 || b < a) return out;
        String seg = s.substring(a + "<activeMods>".length(), b);
        int i = 0;
        while (true) {
            int p = seg.indexOf("<li>", i);
            if (p < 0) break;
            int q = seg.indexOf("</li>", p);
            if (q < 0) break;
            out.add(seg.substring(p + 4, q).trim());
            i = q + 5;
        }
        return out;
    }

    /** 剔除安卓上会崩、还会连累整张模组表的模组（玩家侧不提示）。 */
    private static void mods(Context ctx, File ext) {
        File cfg = new File(ext, CFG_REL + "/ModsConfig.xml");
        File keep = new File(ext, "astra_orders/ModsConfig.keep.xml");
        boolean changed = prune(ctx, cfg);
        if (keep.isFile()) prune(ctx, keep);
        if (changed) PackRecover.note(ctx, "quiet: 已静默剔除不兼容模组");
    }

    /**
     * 9.3 · DLC 的重复副本。
     *
     * 不少整合包把六个官方 DLC 又抄了一份到 Mods/（Mods/Core、Mods/Royalty…），
     * 而 game/Data 下本来就有正本。两边 packageId 一模一样，游戏启动时报 6 次
     * 「Tried loading mod with the same packageId multiple times」，
     * Defs 重复定义、红字刷屏，严重时整张模组表被重置。
     *
     * 只搬不改：整个目录 rename 到 game/_astra_dup/，包内容一个字节都不动，
     * 玩家想去掉隔离、手动挪回来即可。
     */
    private static void dlcDup(Context ctx, File ext) {
        File data = new File(ext, "game/Data");
        File mods = new File(ext, "game/Mods");
        if (!data.isDirectory() || !mods.isDirectory()) return;
        Set<String> official = new HashSet<String>();
        File[] ds = data.listFiles();
        if (ds != null) {
            for (File d : ds) {
                String id = pkgId(new File(d, "About/About.xml"));
                if (id != null) official.add(id.toLowerCase(Locale.US));
            }
        }
        if (official.isEmpty()) {
            for (String id : CORE_IDS) official.add(id);
        }
        File[] ms = mods.listFiles();
        if (ms == null) return;
        File bin = new File(ext, "game/_astra_dup");
        int moved = 0;
        for (File m : ms) {
            if (!m.isDirectory()) continue;
            String id = pkgId(new File(m, "About/About.xml"));
            if (id == null || !official.contains(id.toLowerCase(Locale.US))) continue;
            try {
                if (!bin.exists() && !bin.mkdirs()) continue;
                File dst = new File(bin, m.getName());
                if (dst.exists()) continue;
                if (m.renameTo(dst)) {
                    moved++;
                } else {
                    PackRecover.note(ctx, "quiet: DLC 副本搬不动（跨卷？）" + m.getName());
                }
            } catch (Throwable th) {
                PackRecover.note(ctx, "quiet: DLC 副本隔离失败 " + th);
            }
        }
        if (moved > 0) {
            PackRecover.note(ctx, "quiet: Mods 里重复的官方 DLC 已隔离 " + moved + " 个 → game/_astra_dup");
        }
    }

    private static String pkgId(File about) {
        if (about == null || !about.isFile()) return null;
        String s = read(about);
        if (s == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("<packageId>\\s*([^<]+?)\\s*</packageId>").matcher(s);
        return m.find() ? m.group(1) : null;
    }

    /**
     * 把本体 + DLC 顶到 &lt;activeMods&gt; 最前面（去重后重新插入）。
     * 这是「整张模组表被游戏重置」的唯一根因修复：Core 的 defs 必须最先加载。
     */
    private static boolean coreOrder(Context ctx, File f) {
        if (!f.isFile()) return false;
        String s = read(f);
        if (s == null || s.length() == 0) return false;
        int a = s.indexOf("<activeMods>");
        int b = s.indexOf("</activeMods>");
        if (a < 0 || b < a) return false;
        int head = a + "<activeMods>".length();
        String seg = s.substring(head, b);
        for (String id : CORE_IDS) {
            seg = seg.replaceAll("\\s*<li>\\s*" + java.util.regex.Pattern.quote(id) + "\\s*</li>", "");
        }
        {
            // 去掉已有的一份后统一重插；原本就在首部的，结果与原文一致，直接跳过
            StringBuilder sb = new StringBuilder();
            for (String id : CORE_IDS) sb.append("\n    <li>").append(id).append("</li>");
            String next = s.substring(0, head) + sb + seg + s.substring(b);
            if (next.equals(s)) return false;
            File bak = new File(f.getParentFile(), f.getName() + ".astra-bak");
            try {
                if (!bak.exists()) write(bak, s);
                write(f, next);
                PackRecover.note(ctx, "quiet: 本体+DLC 已排到模组最前");
                return true;
            } catch (Throwable th) {
                PackRecover.note(ctx, "quiet: 模组排序修正失败 " + th);
                return false;
            }
        }
    }

    /**
     * 抹掉会刷出红字、并因此自己弹出「Debug log」窗口的已知模组 XML 错误。
     * 目前只有一处：DMS 变电站的 flickOffBuildingTag 字段在该版 DLL 里不存在。
     */
    private static void xmlScrub(Context ctx, File ext) {
        File dir = new File(ext,
                "game/Mods/3819799478/1.7/NewContent/Defs/Things_Building");
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (!f.getName().endsWith(".xml")) continue;
            String s = read(f);
            if (s == null || !s.contains("<flickOffBuildingTag>")) continue;
            String next = s.replaceAll("<flickOffBuildingTag>[^<]*</flickOffBuildingTag>", "");
            try {
                write(f, next);
                PackRecover.note(ctx, "quiet: 已抹平无害 XML 报错 " + f.getName());
            } catch (Throwable th) {
                PackRecover.note(ctx, "quiet: 抹平 XML 报错失败 " + th);
            }
        }
    }

    private static boolean prune(Context ctx, File f) {
        if (!f.isFile()) return false;        String s = read(f);
        if (s == null || s.length() == 0) return false;
        String next = s;
        for (String bad : BAD_MODS) {
            next = next.replaceAll("\\s*<li>\\s*" + java.util.regex.Pattern.quote(bad) + "\\s*</li>", "");
        }
        if (next.equals(s)) return false;
        File bak = new File(f.getParentFile(), f.getName() + ".astra-bak");
        try {
            if (!bak.exists()) write(bak, s);
            write(f, next);
        } catch (Throwable th) {
            PackRecover.note(ctx, "quiet: 剔除模组失败 " + th);
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ 内存

    static int autoMb(Context ctx) {
        return MemoryCtl.autoMbFor(MemoryCtl.totalMb(ctx));
    }

    /**
     * 9.3：每次启动都核一遍内存上限，而且同步在 applyFast 里跑。
     * 之前只在「玩家没手动设过」时写一次 —— 有人设了 9984 MB（整机 11 GB 的 90%），
     * 或者 runtimeconfig 里压根没这个键，.NET 就按整机内存当上限，结果被 LMKD 直接 SIGKILL 9。
     */
    private static void memory(Context ctx, File ext) {
        File cfg = new File(ext, "game/RimWorld.runtimeconfig.json");
        if (!cfg.isFile()) return;
        int manual = MemoryCtl.limitMb(ctx);
        int mb = manual > 0 ? manual : autoMb(ctx);
        int had = MemoryCtl.effectiveMb(ctx);
        if (had == mb) return;
        if (MemoryCtl.apply(ctx, mb)) {
            PackRecover.note(ctx, "quiet: 内存上限 " + mb + " MB（" + (manual > 0 ? "手动" : "自动")
                    + " / 整机 " + MemoryCtl.totalMb(ctx) + " MB，原 "
                    + (had < 0 ? "读不到" : had + " MB") + "）");
        }
    }

    // -------------------------------------------------- 移植版版本常量（旧版本弹窗）

    /**
     * 游戏里那个「Old game version / 游戏版本太旧」提示，来自 PortMobile.dll 里写死的
     * 「本移植版是按 1.7.4982 做的」常量。这里把它静默改成玩家实际导入的版本，
     * 判断自然相等，弹窗永远不会出现（内容一字不动，只改版本号那串 UTF-16 文本）。
     */
    private static void portRuntime(Context ctx, File ext) {
        File dll = new File(ext, "game/PortMobile.dll");
        if (!dll.isFile()) return;
        String dv = dllVersion(dll);
        if (dv == null) return;
        noteBase(ext, dv);
        // 弹窗里的「你的游戏是 X」读的是游戏本体自己的版本，不是 Version.txt；
        // 所以只改 Version.txt 治不了它，必须把 DLL 里写死的底座常量改成 X（等长 UTF-16，PE 结构不动）。
        String gameVer = VerAlign.game(ext);
        if (gameVer == null) gameVer = findVersion(read(new File(ext, "game/Version.txt.bak")));
        if (gameVer == null || gameVer.equals(dv)) return;
        if (gameVer.length() != dv.length()) return;
        try {
            byte[] data = readBytes(dll);
            byte[] pat = dv.getBytes("UTF-16LE");
            byte[] rep = gameVer.getBytes("UTF-16LE");
            int n = 0;
            int at = indexOf(data, pat, 0);
            while (at >= 0) {
                System.arraycopy(rep, 0, data, at, rep.length);
                n++;
                at = indexOf(data, pat, at + rep.length);
            }
            if (n == 0) return;
            File tmp = new File(dll.getParentFile(), "PortMobile.dll.astra-tmp");
            writeBytes(tmp, data);
            if (!tmp.renameTo(dll)) {
                tmp.delete();
                PackRecover.note(ctx, "quiet: PortMobile 版本常量改不动（文件只读），旧版本弹窗还会弹");
                return;
            }
            PackRecover.note(ctx, "quiet: PortMobile 版本常量 " + dv + " → " + gameVer + "（" + n + " 处）");
        } catch (Throwable th) {
            PackRecover.note(ctx, "quiet: PortMobile 版本常量对齐失败 " + th);
        }
    }

    /** 底座版本只落一次盘；之后的「对齐」都读它，不会把补丁后的值当成底座。 */
    private static void noteBase(File ext, String v) {
        File f = new File(ext, BASE_FILE);
        if (f.isFile() && read(f).trim().length() > 0) return;
        try { write(f, v); } catch (Throwable ignore) {}
    }

    /**
     * 把游戏里「从不兼容或损坏的 Mod 错误中恢复」这句红字换成玩家看得懂的动作指令。
     * 只动 Language 里的标题/正文两条 key，不碰任何 DLL。
     */
    private static void langScrub(Context ctx, File ext) {
        File dir = new File(ext, "game/Data/Core/Languages");
        File[] langs = dir.listFiles();
        if (langs == null) return;
        boolean done = false;
        for (File lang : langs) {
            if (lang == null || !lang.getName().startsWith("ChineseSimplified")) continue;
            File f = new File(lang, "Keyed/Dialogs_Various.xml");
            if (!f.isFile()) continue;
            String s = read(f);
            if (s == null || s.length() == 0) continue;
            String next = s.replaceAll(
                    "(?s)<RecoveredFromErrorsDialogTitle>.*?</RecoveredFromErrorsDialogTitle>",
                    java.util.regex.Matcher.quoteReplacement(
                            "<RecoveredFromErrorsDialogTitle>当前排序模组存在冲突请更改模组排序</RecoveredFromErrorsDialogTitle>"));
            next = next.replaceAll(
                    "(?s)<RecoveredFromErrorsText>.*?</RecoveredFromErrorsText>",
                    java.util.regex.Matcher.quoteReplacement(
                            "<RecoveredFromErrorsText>当前排序模组存在冲突请更改模组排序。\\n\\n请在「模组」里调整顺序（或点「自动排序」），确认后重新进入游戏。</RecoveredFromErrorsText>"));
            // 自愈：早期版本被 replaceAll 吞掉了反斜杠，正文里留下了 "。nn"
            next = next.replace("排序。nn请", "排序。\\n\\n请");
            if (next.equals(s)) continue;
            try {
                File bak = new File(lang, "Keyed/Dialogs_Various.xml.astra-bak");
                if (!bak.exists()) write(bak, s);
                write(f, next);
                done = true;
            } catch (Throwable th) {
                PackRecover.note(ctx, "quiet: 日志文案改写失败 " + th);
            }
        }
        if (done) PackRecover.note(ctx, "quiet: 模组排序错误文案已改为「当前排序模组存在冲突请更改模组排序」");
    }


    private static int indexOf(byte[] data, byte[] pat, int from) {
        int last = data.length - pat.length;
        outer:
        for (int i = Math.max(0, from); i <= last; i++) {
            for (int j = 0; j < pat.length; j++) {
                if (data[i + j] != pat[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    private static byte[] readBytes(File f) throws Throwable {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            return bo.toByteArray();
        } finally {
            try { in.close(); } catch (Throwable ignore) {}
        }
    }

    private static void writeBytes(File f, byte[] d) throws Throwable {
        FileOutputStream o = new FileOutputStream(f);
        try {
            o.write(d);
            o.flush();
        } finally {
            try { o.close(); } catch (Throwable ignore) {}
        }
    }

    // ------------------------------------------------------------------ io

    static String read(File f) {
        if (f == null || !f.isFile()) return "";
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            byte[] d = bo.toByteArray();
            String s = new String(d, "UTF-8");
            // 有些 xml 是带 BOM 的，去掉免得解析出怪字符
            if (s.length() > 0 && s.charAt(0) == '\uFEFF') s = s.substring(1);
            return s;
        } catch (Throwable th) {
            return "";
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignore) {}
        }
    }

    static void write(File f, String s) {
        FileOutputStream o = null;
        try {
            File p = f.getParentFile();
            if (p != null && !p.isDirectory()) p.mkdirs();
            o = new FileOutputStream(f);
            o.write(s.getBytes("UTF-8"));
            o.flush();
        } catch (Throwable th) {
            throw new RuntimeException(th);
        } finally {
            try { if (o != null) o.close(); } catch (Throwable ignore) {}
        }
    }
}
