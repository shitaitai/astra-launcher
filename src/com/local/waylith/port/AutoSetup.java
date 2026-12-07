package com.local.waylith.port;

import android.app.Activity;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;

/**
 * Astra 7.8 · 傻瓜版首启引导
 *
 * 傻瓜版把整合包直接打进 APK 的 assets/pack.zip（与 2.6 的免导入版同一套思路）。
 * 首次启动时这里把包流式落到 files/packs/pack.zip，然后按正常流程走完两条腿：
 *   1) PackImporter 导入模组 + 排序（game/Mods、ModsConfig.xml）
 *   2) PortSetup 跑掉移植处理（程序集转本机、forwarders、Assets.zip），写 game/port-setup.txt
 * 全部完成后删掉临时包、落 .autoimport_done，用户只需要点一次 GO。
 *
 * 只做第 1 步（旧版本）会把 Windows 版 RimWorld.dll 直接留在 game/ 里，点 GO 必闪退。
 * 普通版（assets 里没有 pack.zip）调用是空操作，不会多占一点空间。
 */
final class AutoSetup {

    private static final String ASSET = "pack.zip";
    private static volatile boolean started = false;

    /* 7.9 前置界面（FoolGate）用的对外状态；轮询读，不回调。 */
    static final int P_IDLE = 0;
    static final int P_RELEASE = 1;
    static final int P_BODY = 2;
    static final int P_PORT = 3;
    static final int P_MODS = 4;
    static final int P_DONE = 5;
    static final int P_FAIL = -1;

    static volatile int phase = P_IDLE;
    static volatile String phaseText = "";
    static volatile String failText = null;

    private AutoSetup() {}

    static void boot(final Activity host) {
        if (started || host == null) return;
        started = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    runOnce(host);
                } catch (Throwable th) {
                    phase = P_FAIL;
                    failText = th.getClass().getSimpleName() + " · " + th.getMessage();
                    PackRecover.note(host, "傻瓜版引导失败：" + th.getClass().getSimpleName() + " · " + th.getMessage());
                }
            }
        }, "astra-autosetup").start();
    }

    /** 7.9 前置界面「重新启动」用：清掉已跑标记，允许再跑一次。 */
    static void reset() {
        started = false;
        phase = P_IDLE;
        phaseText = "";
        failText = null;
    }

    private static void runOnce(Activity host) {
        File ext = host.getExternalFilesDir(null);
        if (ext == null) return;
        File packs = new File(ext, "packs");
        File pack = new File(packs, "pack.zip");
        File done = new File(ext, ".autoimport_done");

        // 已处理完（含 2.6 时代留下的 game/），什么都不用做
        if (PortSetup.isReady(host)) {
            mark(done);
            phase = P_DONE;
            return;
        }
        // 没处理完：即便有过完成标记也要重做（旧版只解包、没跑 PortSetup，按旧版装过的机器必须自救）
        if (done.isFile()) {
            done.delete();
            PackRecover.note(host, "傻瓜版：检测到旧版未完成状态，重新处理");
        }

        if (!(pack.isFile() && pack.length() > 1048576L)) {
            long expect = assetSize(host);
            if (expect <= 0) return; // 普通版：assets 里没有包
            if (!releasePack(host, packs, pack, expect)) return;
        }

        // ---- 1/3 把游戏本体解到 files/import/（PortSetup 要的是文件夹，不是 zip）
        phase = P_BODY;
        status(host, "正在解出游戏本体…");
        File importDir = new File(ext, "import");
        PackImporter.FOOL_STAGE = true;
        PackImporter.onFoolDone = null;
        try {
            PackImporter.handle(host);
            waitImport(30L * 60L * 1000L);
        } finally {
            PackImporter.FOOL_STAGE = false;
        }
        File root = findRimWorld(importDir, 0);
        if (root == null) {
            phase = P_FAIL;
            failText = "整合包里没找到 RimWorld 游戏文件夹";
            status(host, "整合包里没找到 RimWorld 游戏文件夹，装不了");
            PackRecover.note(host, "傻瓜版：import/ 里找不到 RimWorld 目录");
            return;
        }
        PackRecover.note(host, "傻瓜版：游戏本体已解到 " + root.getAbsolutePath());

        // ---- 2/3 移植处理（这一步做完游戏才真的能启动）
        phase = P_PORT;
        status(host, "正在处理游戏文件（这一步比较久）…");
        String res = PortSetup.run(host, root.getAbsolutePath());
        String first = res == null ? "" : res.trim();
        PackRecover.note(host, "傻瓜版：处理结果 " + first.replace('\n', ' '));
        if (!(first.startsWith("ok") && PortSetup.isReady(host))) {
            phase = P_FAIL;
            failText = "游戏文件处理没成功 · " + first.replace('\n', ' ');
            status(host, "游戏文件处理没成功，请重开本应用再试一次");
            return;
        }

        // ---- 3/3 模组 + 排序（放在本体处理之后，避免被覆盖）
        phase = P_MODS;
        status(host, "正在安装内置整合包的模组…");
        try {
            PackImporter.handle(host);
            waitImport(30L * 60L * 1000L);
        } catch (Throwable ignore) {
        }

        mark(done);
        try { deleteTree(importDir); } catch (Throwable ignore) {}
        try {
            if (pack.delete()) PackRecover.note(host, "傻瓜版：临时 pack.zip 已清理");
        } catch (Throwable ignore) {
        }
        phase = P_DONE;
        status(host, "内置包已装好，直接点 GO 开玩");
    }

    private static void waitImport(long maxMs) {
        long t0 = System.currentTimeMillis();
        while (PackImporter.isRunning() && System.currentTimeMillis() - t0 < maxMs) {
            try {
                Thread.sleep(500L);
            } catch (InterruptedException ignore) {
            }
        }
    }

    /** 在 import/ 里找「叫 RimWorld 且含 Version.txt」的目录，最多下潜 4 层。 */
    private static File findRimWorld(File dir, int depth) {
        if (dir == null || depth > 4) return null;
        String name = dir.getName();
        if (depth > 0 && "rimworld".equalsIgnoreCase(name)
                && new File(dir, "Version.txt").isFile()) {
            return dir;
        }
        File[] kids = dir.listFiles();
        if (kids == null) return null;
        for (File k : kids) {
            if (!k.isDirectory()) continue;
            File hit = findRimWorld(k, depth + 1);
            if (hit != null) return hit;
        }
        return null;
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) deleteTree(k);
        }
        f.delete();
    }

    /** 把 assets/pack.zip 流式释放到 files/packs/pack.zip。 */
    private static boolean releasePack(Activity host, File packs, File pack, long expect) {
        if (!packs.isDirectory() && !packs.mkdirs()) return false;
        phase = P_RELEASE;
        PackRecover.note(host, "傻瓜版：开始从安装包释放整合包 " + (expect / 1048576L) + " MB");
        status(host, "首次启动：正在准备整合包 0%");

        File tmp = new File(packs, "pack.zip.part");
        InputStream in = null;
        BufferedOutputStream out = null;
        long bytes = 0;
        int lastPct = -1;
        try {
            in = new BufferedInputStream(host.getAssets().open(ASSET, AssetManager.ACCESS_STREAMING), 1 << 20);
            out = new BufferedOutputStream(new FileOutputStream(tmp), 1 << 20);
            byte[] buf = new byte[1 << 20];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                bytes += n;
                int pct = (int) (bytes * 100L / expect);
                if (pct != lastPct && pct % 2 == 0) {
                    lastPct = pct;
                    status(host, "首次启动：正在准备整合包 " + pct + "%");
                }
            }
            out.flush();
            out.close();
            out = null;
            in.close();
            in = null;
            if (bytes < 1048576L) throw new IllegalStateException("释放出来的包只有 " + bytes + " 字节");
            if (pack.exists() && !pack.delete()) throw new IllegalStateException("旧 pack.zip 删不掉");
            if (!tmp.renameTo(pack)) throw new IllegalStateException("改名失败");
            PackRecover.note(host, "傻瓜版：整合包已释放 " + (bytes / 1048576L) + " MB → " + pack.getAbsolutePath());
            return true;
        } catch (Throwable t) {
            phase = P_FAIL;
            failText = "整合包释放失败 " + t.getClass().getSimpleName() + " · " + t.getMessage();
            PackRecover.note(host, "傻瓜版：释放失败 " + t.getClass().getSimpleName() + " · " + t.getMessage());
            status(host, "整合包释放失败，请重装或改用普通版手动导入");
            try { if (out != null) out.close(); } catch (Throwable ignore) {}
            try { if (in != null) in.close(); } catch (Throwable ignore) {}
            try { tmp.delete(); } catch (Throwable ignore) {}
            return false;
        }
    }

    /** 10.2b · 这个包装的是「带内置包」还是「不带包」的版本。 */
    static boolean hasBuiltin(Activity host) {
        try {
            return assetSize(host) > 1048576L;
        } catch (Throwable t) {
            return false;
        }
    }

    /** assets/pack.zip 有多大；不存在（普通版）返回 -1。 */
    private static long assetSize(Activity host) {
        try {
            AssetManager am = host.getAssets();
            try {
                AssetFileDescriptor fd = am.openFd(ASSET);
                long len = fd.getLength();
                fd.close();
                if (len > 0) return len;
            } catch (Throwable ignore) {}
            // 压缩存储时 openFd 不可用，退化成流式长度探测
            InputStream in = am.open(ASSET);
            long total = 0;
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = in.read(b)) > 0) total += n;
            in.close();
            return total;
        } catch (Throwable t) {
            return -1;
        }
    }

    private static void mark(File done) {
        try {
            if (!done.exists()) done.createNewFile();
        } catch (Throwable ignore) {}
    }

    /** 借用宿主首页的 status 标签显示进度；拿不到就只写日志。 */
    private static void status(final Activity host, final String s) {
        phaseText = s;
        PackRecover.note(host, "进度：" + s);
        try {
            Field f = host.getClass().getDeclaredField("status");
            f.setAccessible(true);
            final Object v = f.get(host);
            if (v instanceof TextView) {
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    public void run() {
                        try { ((TextView) v).setText(s); } catch (Throwable ignore) {}
                    }
                });
            }
        } catch (Throwable ignore) {}
    }
}
