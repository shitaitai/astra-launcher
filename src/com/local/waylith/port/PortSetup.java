package com.local.waylith.port;

import android.app.Activity;
import android.content.Intent;
import android.os.SystemClock;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Field;

/**
 * 7.8 傻瓜版 · 游戏本体「移植处理」步骤。
 *
 * 为什么必须有这一步：整合包里带的是 Windows 版 RimWorld（RimWorld.dll 等是 x64 PE），
 * 直接铺进 game/ 后 .NET 启动会抛
 *   FileLoadException: The assembly architecture is not compatible with the current process architecture
 * 然后 SIGABRT 把进程带走 —— 表现就是「点 GO 启动器闪退」。
 *
 * 正常流程里这一步由 SetupService（:setup 进程，native PortSetup）完成：把程序集转成本机可加载的形态、
 * 铺 forwarders、解出 Assets.zip，最后写 game/port-setup.txt 作为「已处理」标记。
 * 傻瓜版的自动导入绕过了它，所以这里补上：起 SetupService，等 setup/result.txt。
 */
final class PortSetup {

    private static final long MAX_WAIT_MS = 25L * 60L * 1000L;

    private PortSetup() {}

    /** 与 MainActivity.prepareGame() 的判定保持一致：三件套齐了才算「已处理」。 */
    static boolean isReady(Activity host) {
        File ext = host.getExternalFilesDir(null);
        if (ext == null) return false;
        if (!new File(ext, "game/port-setup.txt").isFile()) return false;
        if (!new File(ext, "game/Assets.zip").isFile()) return false;
        File[] orig = new File(ext, "setup/original").listFiles();
        return orig != null && orig.length > 0;
    }

    /**
     * 跑一次移植处理。
     *
     * @param root 整合包路径（正常流程里就是用户选的那个包，PortSetup 从里面取原始程序集）
     * @return "ok\n…" 或 "error\n…"；超时返回 error
     */
    static String run(final Activity host, String root) {
        File ext = host.getExternalFilesDir(null);
        if (ext == null) return "error\n没有外部存储目录";
        // SetupService 的 native 要 runtime/ 才能起 coreclr；底座是点 GO 才解，这里提前解
        if (!PayloadX.ensure(host)) return "error\n运行时解不出来，处理程序起不来";
        final File result = new File(ext, "setup/result.txt");
        final File progress = new File(ext, "setup/progress.txt");
        File setupDir = new File(ext, "setup");
        if (!setupDir.isDirectory() && !setupDir.mkdirs()) return "error\nsetup 目录建不起来";
        result.delete();
        progress.delete();

        try {
            // SetupService 在底座 dex 里（不是本工程源码），只能按类名起
            Intent i = new Intent();
            i.setClassName(host, "com.local.waylith.port.SetupService");
            i.putExtra("root", root == null ? "" : root);
            i.putExtra("safe", false);
            host.startService(i);
            PackRecover.note(host, "傻瓜版：已启动游戏文件处理（root=" + root + "）");
        } catch (Throwable th) {
            PackRecover.note(host, "傻瓜版：处理程序起不来 " + th);
            return "error\n处理程序起不来（" + th.getMessage() + "）";
        }

        long t0 = SystemClock.elapsedRealtime();
        String lastProg = "";
        while (SystemClock.elapsedRealtime() - t0 < MAX_WAIT_MS) {
            if (result.isFile()) {
                String text = read(result).trim();
                return text.length() == 0 ? "error\n处理程序没有给出结果" : text;
            }
            String p = read(progress).trim();
            if (!p.equals(lastProg)) {
                lastProg = p;
                if (p.length() > 0) {
                    status(host, "正在处理游戏文件：" + lastLine(p));
                    PackRecover.note(host, "处理进度：" + lastLine(p));
                }
            }
            try {
                Thread.sleep(400L);
            } catch (InterruptedException ignore) {
            }
        }
        return "error\n处理超时（超过 25 分钟）";
    }

    private static String lastLine(String s) {
        int i = s.lastIndexOf('\n');
        String v = i >= 0 ? s.substring(i + 1) : s;
        return v.length() > 120 ? v.substring(0, 120) : v;
    }

    private static String read(File f) {
        if (!f.isFile()) return "";
        try {
            FileInputStream in = new FileInputStream(f);
            try {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] b = new byte[4096];
                int n;
                while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                return new String(bo.toByteArray(), "UTF-8");
            } finally {
                try { in.close(); } catch (Throwable ignore) {}
            }
        } catch (Throwable th) {
            return "";
        }
    }

    private static void status(final Activity host, final String s) {
        AutoSetup.phaseText = s;
        try {
            Field f = host.getClass().getDeclaredField("status");
            f.setAccessible(true);
            final Object v = f.get(host);
            if (v instanceof TextView) {
                host.runOnUiThread(new Runnable() {
                    public void run() {
                        try { ((TextView) v).setText(s); } catch (Throwable ignore) {}
                    }
                });
            }
        } catch (Throwable ignore) {
        }
    }
}
