package com.local.waylith.port;

import android.app.Activity;
import android.content.Context;
import android.widget.TextView;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Astra 7.0 整合包导入器。
 *
 * 为什么必须有它（2.6 的 importModsFromPack 做不到的三件事）：
 * 1. 2.6 用 ZipInputStream 逐条流式读，且 Android 的 ZipInputStream 对没有 UTF-8 标志位的
 *    非 ASCII 条目名（大量国产整合包用 GBK 打包）会直接抛 MALFORMED[1]，一行都读不出来；
 * 2. 2.6 通过 File API 读 /sdcard/Download，Android 11+ 分区存储下必然 EACCES；
 * 3. 2.6 会把 zip 里遇到的每一个 Config/ModsConfig.xml 依次覆盖写入，最后命中的那个决定排序，
 *    结果不可控。
 *
 * 本类的做法：ZipFile（走中央目录、随机访问、可指定字符集）→ 失败自动回退 GBK/GB18030，
 * 只写 <ext>/game/Mods/<相对路径>，结束后挑「条目最多且能在磁盘上对上 packageId」的那份配置，
 * 过滤成只启用真实存在的模组，再写 ModsConfig.xml（原文件先备份）。
 *
 * 红线：只在用户点「导入 / 更新整合包」时执行；启动期零写盘；不碰 About.xml、runtimeconfig。
 */
public final class PackImporter {

    private static final Object LOCK = new Object();
    private static volatile boolean running = false;

    /**
     * 7.8 傻瓜版：把包里的游戏本体（RimWorld/* 除 Mods 外）按包内原样路径铺到 files/import/。
     * 底座正常流程也是解到 files/import/ 再找 RimWorld 目录交给 PortSetup，这里保持同一形状。
     */
    static volatile boolean FOOL_STAGE = false;

    /** 导入结束回调（傻瓜版用来衔接 PortSetup，普通版不设）。 */
    static volatile Runnable onFoolDone = null;

    /** 傻瓜版要等导入线程结束再跑移植处理，所以需要一个查询口。 */
    static boolean isRunning() {
        return running;
    }

    private static final String MODS_MARK_A = "/RimWorld/Mods/";
    private static final String MODS_MARK_B = "RimWorld/Mods/";

    private PackImporter() {
    }

    /** smali 在 importModsFromPack() 入口调用；返回 true 表示已接管，原逻辑直接 return。 */
    public static boolean handle(Activity act) {
        if (act == null) {
            return false;
        }
        synchronized (LOCK) {
            if (running) {
                toast(act, "导入正在进行中，请稍候…");
                return true;
            }
        }
        File pack = findPack(act);
        if (pack == null) {
            // 7.7 packs empty: rescue from the picked URI (vivo/Android16 2.6 copy chain fails silently)
            // 复制量动辄 10 GB 以上，绝不能待在调用线程（多半是主线程）：扔到后台，完了再回到这里继续。
            if (PackRecover.copying) {
                toast(act, "正在从上次选的文件落地整合包，别重复点，也别退出启动器…");
                return true;
            }
            final Activity a0 = act;
            toast(act, "正在从上次选的文件落地整合包（可断点续传），别退出启动器…");
            Thread rescue = new Thread(new Runnable() {
                public void run() {
                    File f = null;
                    try {
                        f = PackRecover.recover(a0);
                    } catch (Throwable t) {
                        PackRecover.note(a0, "救援线程异常：" + t.getClass().getSimpleName() + " · " + t.getMessage());
                    }
                    final File got = f;
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                        public void run() {
                            if (got != null && got.isFile()) {
                                toast(a0, "包已落地（" + PackRecover.mb(got.length()) + "），开始导入…");
                                handle(a0);
                            } else {
                                toast(a0, "包没落地：先点「选择整合包」选一个 zip，或把包放进 files/packs/pack.zip");
                            }
                        }
                    });
                }
            }, "astra-pack-rescue");
            rescue.setPriority(Thread.NORM_PRIORITY);
            rescue.start();
            return true;
        }
        synchronized (LOCK) {
            if (running) {
                return true;
            }
            running = true;
        }
        Runtime rt = Runtime.getRuntime();
        long heapMax = rt.maxMemory() / 1048576L;
        long heapUse = (rt.totalMemory() - rt.freeMemory()) / 1048576L;
        log(act, "7.0 导入器接管：" + pack.getName() + " · " + human(pack.length())
                + " · 堆 " + heapUse + "/" + heapMax + " MB");
        // 流式导入本身不吃内存，但堆太小 + 包太大时仍然值得提醒一次，避免用户在后台一堆应用时导入。
        if (pack.length() > 2147483648L && heapMax < 384) {
            toast(act, "设备内存档位偏低（堆 " + heapMax + " MB），建议先清后台再导入");
        } else {
            toast(act, "开始导入整合包…");
        }
        Thread t = new Thread(new Task(act, pack), "astra-pack-import");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        t.start();
        return true;
    }

    /* ------------------------------------------------------------------ 找包 */

    private static File findPack(Context ctx) {
        File packs = new File(ctx.getExternalFilesDir(null), "packs");
        File preferred = new File(packs, "pack.zip");
        if (preferred.isFile() && preferred.length() > 1048576L) {
            return preferred;
        }
        File[] list = packs.listFiles();
        File best = null;
        if (list != null) {
            for (File f : list) {
                if (!f.isFile() || f.length() <= 1048576L) {
                    continue;
                }
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (!n.endsWith(".zip") && !n.endsWith(".apk")) {
                    continue;
                }
                if (best == null || f.length() > best.length()) {
                    best = f;
                }
            }
        }
        return best;
    }

    /* ------------------------------------------------------------------ 主流程 */

    private static final class Task implements Runnable {
        private final Activity act;
        private final File pack;
        private long bytes;
        private int files;
        private int dirs;

        Task(Activity act, File pack) {
            this.act = act;
            this.pack = pack;
        }

        @Override
        public void run() {
            Src src = null;
            try {
                File ext = act.getExternalFilesDir(null);
                if (ext == null) {
                    throw new IllegalStateException("no external dir");
                }
                File gameRoot = new File(ext, "game");
                File modsDir = new File(gameRoot, "Mods");
                File cfgDir = new File(ext, "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config");
                if (!modsDir.exists() && !modsDir.mkdirs()) {
                    throw new IllegalStateException("Mods 目录建不起来");
                }
                if (!cfgDir.exists() && !cfgDir.mkdirs()) {
                    throw new IllegalStateException("Config 目录建不起来");
                }

                src = open(pack);
                log(act, "zip 条目 " + src.size() + " · 字符集 " + charsetName);

                // 解压前预检：按条目声明的大小估总量，空间不够就直接说清楚，避免写到一半 ENOSPC
                List<Ent> all = src.entries();
                long need = 0;
                int unknown = 0;
                for (int i = 0; i < all.size(); i++) {
                    Ent e = all.get(i);
                    if (e.dir) continue;
                    long u = -1;
                    if (e.h instanceof java.util.zip.ZipEntry) {
                        u = ((java.util.zip.ZipEntry) e.h).getSize();
                    } else if (e.h instanceof TolerantZip.E) {
                        u = ((TolerantZip.E) e.h).usize;
                    }
                    if (u > 0) need += u;
                    else unknown++;
                }
                long freeNow = ext.getUsableSpace();
                long margin = 256L * 1024 * 1024;
                if (need > 0 && freeNow < need + margin) {
                    String msg = "空间不够：这个包解开约 " + human(need) + "，当前只剩 " + human(freeNow)
                            + " · 至少再腾出 " + human(need + margin - freeNow);
                    log(act, "导入前预检失败 · " + msg);
                    toast(act, msg);
                    pushStatus(msg);
                    if (src != null) {
                        try { src.close(); } catch (Throwable ignored) { }
                        src = null;
                    }
                    return;
                }
                if (unknown > 0) {
                    log(act, "预检：有 " + unknown + " 条条目未声明大小，空间判断按已声明部分估算");
                }

                Set<String> seenDirs = new HashSet<String>();
                List<byte[]> cfgs = new ArrayList<byte[]>();
                List<String> cfgNames = new ArrayList<String>();

                List<Ent> ens = all;
                int scanned = 0;
                byte[] buf = new byte[65536];
                for (int idx = 0; idx < ens.size(); idx++) {
                    Ent e = ens.get(idx);
                    scanned++;
                    if (e.dir) {
                        continue;
                    }
                    String nm = e.name.replace('\\', '/');
                    if (nm.startsWith("__MACOSX/") || nm.endsWith("/.DS_Store") || nm.equals(".DS_Store")) {
                        continue;
                    }
                    String rel = null;
                    int i = nm.indexOf(MODS_MARK_A);
                    if (i >= 0) {
                        rel = nm.substring(i + MODS_MARK_A.length());
                    } else {
                        int j = nm.indexOf(MODS_MARK_B);
                        if (j >= 0) {
                            rel = nm.substring(j + MODS_MARK_B.length());
                        }
                    }
                    if (rel != null) {
                        rel = trimSlashes(rel);
                        if (rel.length() == 0) {
                            continue;
                        }
                        int slash = rel.indexOf('/');
                        String top = slash > 0 ? rel.substring(0, slash) : rel;
                        if (seenDirs.add(top)) {
                            dirs++;
                        }
                        File out = new File(modsDir, rel);
                        write(src.stream(e), out, buf);
                    } else if (nm.toLowerCase(Locale.ROOT).endsWith("modsconfig.xml")) {
                        cfgs.add(readAll(src.stream(e)));
                        cfgNames.add(nm);
                    } else if (FOOL_STAGE) {
                        // 傻瓜版第一步：把包里的游戏本体（RimWorld/* 里除 Mods 外的部分）按原样路径铺到 import/
                        String lower = nm.toLowerCase(Locale.ROOT);
                        int k = lower.lastIndexOf("/rimworld/");
                        String after = k >= 0 ? nm.substring(k + 10)
                                : (lower.startsWith("rimworld/") ? nm.substring(9) : null);
                        if (after != null && after.length() > 0
                                && !after.toLowerCase(Locale.ROOT).startsWith("mods/")) {
                            File target = new File(new File(ext, "import"), nm);
                            write(src.stream(e), target, buf);
                        }
                    }
                    if (scanned % 400 == 0) {
                        pushStatus("已写入 " + files + " 个文件 · " + human(bytes) + " · " + dirs + " 个模组目录");
                    }
                }

                pushStatus("模组文件已写完，正在核对排序…");
                StringBuilder sb = new StringBuilder();
                sb.append("模组文件写入完成：").append(files).append(" 个文件，")
                        .append(human(bytes)).append("，").append(dirs).append(" 个模组目录");
                log(act, sb.toString());

                String orderMsg = applyOrder(modsDir, cfgDir, cfgs, cfgNames);
                log(act, orderMsg);

                pushStatus("模组已就绪（" + dirs + " 个）· " + orderMsg);
                toast(act, "导入完成：" + dirs + " 个模组");
                if (onFoolDone != null) {
                    try { onFoolDone.run(); } catch (Throwable ignore) {}
                }
            } catch (Throwable th) {
                boolean oom = th instanceof OutOfMemoryError;
                String msg = oom
                        ? "内存不足（进程堆已满）。已写入的文件不需要重来，请关掉后台应用后重新点「导入」；"
                          + "若反复出现，去「兼容报告」导出日志发给作者。"
                        : String.valueOf(th);
                log(act, (oom ? "导入中断 · OOM · 已写 " + files + " 个文件 " + human(bytes) + " · " : "导入失败：") + msg);
                if (oom) {
                    Runtime r2 = Runtime.getRuntime();
                    log(act, "heap " + ((r2.totalMemory() - r2.freeMemory()) / 1048576L) + "/"
                            + (r2.maxMemory() / 1048576L) + " MB · 包 " + human(pack.length()));
                }
                pushStatus((oom ? "内存不足：" : "导入失败：") + msg);
                toast(act, (oom ? "内存不足：" : "导入失败：") + msg);
            } finally {
                if (src != null) {
                    try {
                        src.close();
                    } catch (Throwable ignored) {
                    }
                }
                running = false;
            }
        }

        /* -------------------------------------------------------- 排序配置落地 */

        private String applyOrder(File modsDir, File cfgDir, List<byte[]> cfgs, List<String> names) {
            if (cfgDir != null) cfgDir.mkdirs();
            File target = new File(cfgDir, "ModsConfig.xml");
            if (cfgs.isEmpty()) {
                // 包里没排序：如果磁盘上有模组，就按目录重建一份，别让用户面对「识别不到排序」
                String fb = rebuildFromDisk(modsDir, target);
                return fb != null ? fb : "包里没有 ModsConfig.xml，保留现有排序";
            }
            int bestIdx = -1;
            int bestCount = -1;
            for (int k = 0; k < cfgs.size(); k++) {
                int c = countActive(new String(cfgs.get(k), Charset.forName("UTF-8")));
                log(act, "候选排序 " + names.get(k) + " → " + c + " 条");
                if (c > bestCount) {
                    bestCount = c;
                    bestIdx = k;
                }
            }
            String raw = new String(cfgs.get(bestIdx), Charset.forName("UTF-8"));
            Set<String> present = collectPackageIds(modsDir);

            List<String> kept = new ArrayList<String>();
            List<String> dropped = new ArrayList<String>();
            for (String id : activeIds(raw)) {
                if (present.isEmpty() || present.contains(id.toLowerCase(Locale.ROOT))) {
                    kept.add(id);
                } else {
                    dropped.add(id);
                }
            }
            // 包里那套 id 和磁盘对不上（换包/改过包/About 缺失）时 kept 会很少，
            // 这时直接按磁盘重建，否则游戏只会看到一份空排序 = 「识别不到排序」。
            if (kept.size() < 3) {
                log(act, "排序过滤后只剩 " + kept.size() + " 项，改为按磁盘重建");
                String fb = rebuildFromDisk(modsDir, target);
                if (fb != null) return fb;
            }

            String out = rewrite(raw, kept);
            backup(target);
            String err = writeAndCheck(target, out, kept.size());
            if (err != null) return err;
            String msg = "排序取自 " + names.get(bestIdx) + "：" + kept.size() + " 项启用";
            if (!dropped.isEmpty()) {
                msg = msg + "（跳过 " + dropped.size() + " 项磁盘上不存在的）";
            }
            log(act, msg + " → " + target.getAbsolutePath());
            return msg;
        }

        /** 写盘 + 立刻读回校验；写不进去就换目录再试一次。 */
        private String writeAndCheck(File target, String xml, int expect) {
            String err = tryWrite(target, xml, expect);
            if (err == null) return null;
            // 退路：files/ 根目录（有些 ROM 上 Config 目录被数据迁移清掉过）
            File alt = new File(act.getExternalFilesDir(null), "ModsConfig.xml");
            String err2 = tryWrite(alt, xml, expect);
            if (err2 == null) {
                log(act, "Config 目录写不进去，已改写到 " + alt.getAbsolutePath());
                return null;
            }
            log(act, "写排序失败：" + err + " / " + err2);
            return "写排序失败：" + err;
        }

        private String tryWrite(File target, String xml, int expect) {
            try {
                File parent = target.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                FileOutputStream fos = new FileOutputStream(target, false);
                try {
                    fos.write(xml.getBytes(Charset.forName("UTF-8")));
                    fos.flush();
                } finally {
                    fos.close();
                }
                String back = new String(readAll(new java.io.FileInputStream(target)),
                        Charset.forName("UTF-8"));
                int n = countActive(back);
                if (n <= 0) return "写进去是空排序";
                if (expect > 0 && n < expect / 2) return "写进去只剩 " + n + "/" + expect + " 项";
                return null;
            } catch (Throwable th) {
                return String.valueOf(th);
            }
        }

        /** 按磁盘上的模组重建排序：Core → 官方 DLC → 其余按名字。 */
        private String rebuildFromDisk(File modsDir, File target) {
            try {
                List<String> ids = orderingFromDisk(modsDir);
                if (ids.isEmpty()) return null;
                String base = null;
                if (target.isFile()) {
                    try {
                        base = new String(readAll(new java.io.FileInputStream(target)),
                                Charset.forName("UTF-8"));
                    } catch (Throwable ignore) {}
                }
                if (base == null || base.indexOf("<activeMods>") < 0) {
                    base = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
                            + "<ModsConfigData>\n  <version>1.7.9</version>\n  <activeMods>\n  </activeMods>\n"
                            + "  <knownExpansions>\n  </knownExpansions>\n</ModsConfigData>\n";
                }
                backup(target);
                String err = writeAndCheck(target, rewrite(base, ids), ids.size());
                if (err != null) return err;
                String msg = "按磁盘重建排序：" + ids.size() + " 项启用";
                log(act, msg + " → " + target.getAbsolutePath());
                return msg;
            } catch (Throwable th) {
                return "重建排序失败：" + th;
            }
        }

        private void backup(File target) {
            try {
                if (!target.isFile()) {
                    return;
                }
                File bak = new File(target.getParentFile(), "ModsConfig.xml.bak");
                copy(target, bak);
                File dir = new File(act.getExternalFilesDir(null), "astra_backups");
                if (!dir.exists()) {
                    dir.mkdirs();
                }
                String ts = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                        .format(new java.util.Date());
                copy(target, new File(dir, "ModsConfig-" + ts + ".xml"));
            } catch (Throwable ignored) {
            }
        }

        /* ---------------------------------------------------------------- 工具 */

        private void write(InputStream in, File out, byte[] buf) throws Exception {
            File parent = out.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            BufferedInputStream bin = new BufferedInputStream(in, 65536);
            FileOutputStream fos = new FileOutputStream(out);
            BufferedOutputStream bout = new BufferedOutputStream(fos, 65536);
            try {
                int r;
                while ((r = bin.read(buf)) > 0) {
                    bout.write(buf, 0, r);
                    bytes += r;
                }
            } finally {
                try {
                    bout.flush();
                } catch (Throwable ignored) {
                }
                try {
                    bout.close();
                } catch (Throwable ignored) {
                }
            }
            files++;
        }

        private void pushStatus(final String s) {
            status(act, s);
        }
    }

    private static String charsetName = "?";

    /** 一条条目：名字 + 是否目录 + 底层句柄（JDK ZipEntry 或 TolerantZip.E）。 */
    static final class Ent {
        final String name;
        final boolean dir;
        final Object h;

        Ent(String name, boolean dir, Object h) {
            this.name = name;
            this.dir = dir;
            this.h = h;
        }
    }

    /** 读包的抽象层：优先平台 ZipFile，实在不行换宽容解析器。 */
    interface Src {
        int size();

        List<Ent> entries();

        InputStream stream(Ent e) throws Exception;

        void close();
    }

    private static final class JdkSrc implements Src {
        private final ZipFile zf;
        private final List<Ent> list = new ArrayList<Ent>();

        JdkSrc(ZipFile z) throws Exception {
            zf = z;
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                list.add(new Ent(e.getName(), e.isDirectory(), e));
            }
        }

        public int size() {
            return list.size();
        }

        public List<Ent> entries() {
            return list;
        }

        public InputStream stream(Ent e) throws Exception {
            return zf.getInputStream((ZipEntry) e.h);
        }

        public void close() {
            try {
                zf.close();
            } catch (Throwable ignore) {
            }
        }
    }

    private static final class TolSrc implements Src {
        private final TolerantZip z;

        TolSrc(TolerantZip tz) {
            z = tz;
        }

        public int size() {
            return z.size();
        }

        public List<Ent> entries() {
            List<TolerantZip.E> es = z.entries();
            List<Ent> out = new ArrayList<Ent>(es.size());
            for (int i = 0; i < es.size(); i++) {
                TolerantZip.E e = es.get(i);
                out.add(new Ent(e.name, e.dir, e));
            }
            return out;
        }

        public InputStream stream(Ent e) throws Exception {
            return z.stream((TolerantZip.E) e.h);
        }

        public void close() {
            z.close();
        }
    }

    private static Src open(File f) throws Exception {
        ZipFile zf = tryOpen(f);
        if (zf != null) return new JdkSrc(zf);
        // 三段字符集全挂：不是字符集的问题，是包里的 UTF-8 标志位和实际字节对不上。
        // 就地纠正标志位（只改 2 字节/条，不重压），再用回退链重开一次。
        int fixed = 0;
        try {
            fixed = PackZipRepair.repair(f);
        } catch (Throwable ignore) {
        }
        if (fixed > 0) {
            zf = tryOpen(f);
            if (zf != null) {
                charsetName = charsetName + "(已修标志位 " + fixed + " 条)";
                return new JdkSrc(zf);
            }
        }
        // 9.3 兜底：GBK 字节 + UTF-8 标志位混着来（国产包重灾区），平台 ZipFile 一律读不动。
        // 宽容解析器走中央目录、逐条判编码，一条坏名字不影响别的条目。
        try {
            TolerantZip tz = TolerantZip.open(f);
            charsetName = "宽容模式 · " + tz.charsetSummary()
                    + (tz.zip64 ? " · zip64" : "")
                    + (fixed > 0 ? " · 修过标志位 " + fixed + " 条" : "");
            return new TolSrc(tz);
        } catch (Throwable t) {
            throw new IllegalStateException("读不了这个 zip：" + t
                    + "。可以先把包解压，再用「选已解压文件夹」导入（这条路不看编码）");
        }
    }

    private static ZipFile tryOpen(File f) {
        String[] tries = {"UTF-8", "GBK", "GB18030"};
        for (String cs : tries) {
            ZipFile zf = null;
            try {
                zf = new ZipFile(f, Charset.forName(cs));
                // 中央目录在 open 时已整段解析，这里再走一遍条目确认没有坏条目
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    en.nextElement();
                }
                charsetName = cs;
                return zf;
            } catch (Throwable ignore) {
                if (zf != null) {
                    try {
                        zf.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        return null;
    }

    private static String trimSlashes(String s) {
        int a = 0;
        int b = s.length();
        while (a < b && s.charAt(a) == '/') {
            a++;
        }
        while (b > a && s.charAt(b - 1) == '/') {
            b--;
        }
        return s.substring(a, b);
    }

    private static int countActive(String xml) {
        return activeIds(xml).size();
    }

    private static List<String> activeIds(String xml) {
        List<String> out = new ArrayList<String>();
        int start = xml.indexOf("<activeMods>");
        int end = xml.indexOf("</activeMods>");
        if (start < 0 || end < start) {
            return out;
        }
        String body = xml.substring(start, end);
        int p = 0;
        while (true) {
            int a = body.indexOf("<li>", p);
            if (a < 0) {
                break;
            }
            int b = body.indexOf("</li>", a);
            if (b < 0) {
                break;
            }
            String v = body.substring(a + 4, b).trim();
            if (v.length() > 0) {
                out.add(v);
            }
            p = b + 5;
        }
        return out;
    }

    /** 磁盘模组 → 规范顺序：Core、官方 DLC 按固定次序，其余按 packageId 字母序。 */
    private static List<String> orderingFromDisk(File modsDir) {
        List<String> ids = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        File[] list = modsDir == null ? null : modsDir.listFiles();
        byte[] buf = new byte[8192];
        if (list != null) {
            for (File dir : list) {
                if (dir == null || !dir.isDirectory()) continue;
                String pid = null;
                File about = new File(new File(dir, "About"), "About.xml");
                if (about.isFile()) pid = pidOf(about, buf);
                if (pid == null && new File(dir, "About.xml").isFile()) {
                    pid = pidOf(new File(dir, "About.xml"), buf);
                }
                if (pid == null || pid.length() == 0) pid = dir.getName();
                if (seen.add(pid.toLowerCase(Locale.ROOT))) ids.add(pid);
            }
        }
        Collections.sort(ids, new Comparator<String>() {
            public int compare(String a, String b) {
                int ra = officialRank(a), rb = officialRank(b);
                if (ra != rb) return ra - rb;
                return a.compareToIgnoreCase(b);
            }
        });
        return ids;
    }

    private static int officialRank(String pid) {
        String p = pid == null ? "" : pid.toLowerCase(Locale.ROOT);
        if (p.equals("ludeon.rimworld")) return 0;
        if (p.equals("ludeon.rimworld.royalty")) return 1;
        if (p.equals("ludeon.rimworld.ideology")) return 2;
        if (p.equals("ludeon.rimworld.biotech")) return 3;
        if (p.equals("ludeon.rimworld.anomaly")) return 4;
        if (p.equals("ludeon.rimworld.odyssey")) return 5;
        if (p.startsWith("ludeon.rimworld")) return 6;
        return 100;
    }

    private static String rewrite(String xml, List<String> ids) {
        int start = xml.indexOf("<activeMods>");
        int end = xml.indexOf("</activeMods>");
        if (start < 0 || end < start) {
            return xml;
        }
        StringBuilder sb = new StringBuilder(xml.length());
        sb.append(xml, 0, start);
        sb.append("<activeMods>");
        for (String id : ids) {
            sb.append("\n    <li>").append(id).append("</li>");
        }
        sb.append("\n  ");
        sb.append(xml.substring(end));
        return sb.toString();
    }

    /** 读每个模组目录的 About/About.xml 取 packageId；没有就退回目录名（RimWorld 的隐式 id）。 */
    private static Set<String> collectPackageIds(File modsDir) {
        Set<String> out = new HashSet<String>();
        File[] list = modsDir.listFiles();
        if (list == null) {
            return out;
        }
        byte[] buf = new byte[8192];
        for (File dir : list) {
            if (dir.isDirectory()) {
                File about = new File(new File(dir, "About"), "About.xml");
                if (!about.isFile()) {
                    about = new File(dir, "About.xml");
                }
                String pid = null;
                if (about.isFile()) {
                    pid = pidOf(about, buf);
                }
                if (pid != null && pid.length() > 0) {
                    out.add(pid.toLowerCase(Locale.ROOT));
                }
                out.add(dir.getName().toLowerCase(Locale.ROOT));
            }
        }
        return out;
    }

    private static String pidOf(File f, byte[] buf) {
        try {
            FileInputStream in = new FileInputStream(f);
            String text;
            try {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                int r;
                int total = 0;
                while (total < 262144 && (r = in.read(buf)) > 0) {
                    bos.write(buf, 0, r);
                    total += r;
                }
                text = new String(bos.toByteArray(), Charset.forName("UTF-8"));
            } finally {
                in.close();
            }
            int a = text.indexOf("<packageId>");
            if (a < 0) {
                return null;
            }
            int b = text.indexOf("</packageId>", a);
            if (b < 0) {
                return null;
            }
            return text.substring(a + 11, b).trim();
        } catch (Throwable th) {
            return null;
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        try {
            int r;
            while ((r = in.read(buf)) > 0) {
                bos.write(buf, 0, r);
            }
        } finally {
            in.close();
        }
        return bos.toByteArray();
    }

    private static void copy(File a, File b) throws Exception {
        FileInputStream in = new FileInputStream(a);
        try {
            FileOutputStream out = new FileOutputStream(b);
            try {
                byte[] buf = new byte[32768];
                int r;
                while ((r = in.read(buf)) > 0) {
                    out.write(buf, 0, r);
                }
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }

    private static String human(long v) {
        if (v >= 1073741824L) {
            return (v / 1073741824L) + "." + ((v % 1073741824L) * 10 / 1073741824L) + " GB";
        }
        if (v >= 1048576L) {
            return (v / 1048576L) + " MB";
        }
        if (v >= 1024L) {
            return (v / 1024L) + " KB";
        }
        return v + " B";
    }

    /* -------------------------------------------------- 借宿主的 status / 日志 */

    private static void status(final Activity act, final String s) {
        try {
            final TextView tv = (TextView) field(act, "status");
            if (tv != null) {
                act.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        tv.setText(s);
                    }
                });
            }
        } catch (Throwable ignored) {
        }
    }

    private static void log(final Activity act, final String s) {
        try {
            PackRecover.note(act, s);
        } catch (Throwable ignore) {}
        try {
            final TextView tv = (TextView) field(act, "logView");
            if (tv != null) {
                act.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        tv.append(s + "\n");
                    }
                });
            }
        } catch (Throwable ignored) {
        }
    }

    private static void toast(final Activity act, final String s) {
        try {
            act.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    android.widget.Toast.makeText(act, s, android.widget.Toast.LENGTH_LONG).show();
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private static Object field(Object o, String name) {
        try {
            Field f = o.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(o);
        } catch (Throwable th) {
            return null;
        }
    }
}
