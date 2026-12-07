package com.local.waylith.port;

import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 7.4 · 运行日志 / 崩溃捕获。
 *
 *  - init()：装一个未捕获异常处理器，崩之前把堆栈 + 机型 + 内存写进 logs/crash-*.txt；
 *  - event()：把关键动作（进页面、点导入、启动游戏、导排序…）按行写进 logs/runtime-YYYYMMDD.txt；
 *  - 单个日志文件超过 512 KB 自动滚一份 .1。
 *
 * 日志都写在应用自己的外部目录里，不需要任何存储权限；用户点「兼容报告 → 采集并导出」时才会打包出去。
 */
final class AstraLog {

    private static final long MAX = 512 * 1024;
    private static boolean inited = false;
    private static File dir;

    private AstraLog() {}

    static synchronized File dir(Context c) {
        if (dir != null) return dir;
        File base = c.getExternalFilesDir(null);
        if (base == null) base = c.getFilesDir();
        dir = new File(base, "logs");
        if (!dir.isDirectory()) dir.mkdirs();
        return dir;
    }

    static synchronized void init(Context c) {
        if (inited) return;
        inited = true;
        final Context app = c.getApplicationContext();
        try {
            final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
                public void uncaughtException(Thread t, Throwable e) {
                    try {
                        StringWriter sw = new StringWriter();
                        e.printStackTrace(new PrintWriter(sw));
                        StringBuilder sb = new StringBuilder();
                        sb.append("time: ").append(now()).append('\n');
                        sb.append("thread: ").append(t.getName()).append('\n');
                        sb.append("device: ").append(Build.BRAND).append(' ').append(Build.MODEL)
                                .append(" / Android ").append(Build.VERSION.RELEASE)
                                .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
                        sb.append("abi: ").append(join(Build.SUPPORTED_ABIS)).append('\n');
                        sb.append("mem: ").append(mem(app)).append('\n');
                        sb.append("\n").append(sw.toString()).append('\n');
                        write(app, "crash-" + ts() + ".txt", sb.toString());
                    } catch (Throwable ignore) {}
                    if (prev != null) prev.uncaughtException(t, e);
                }
            });
        } catch (Throwable ignore) {}
        event(app, "session start · v" + version(app));
        event(app, "device · " + Build.BRAND + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE
                + " (SDK " + Build.VERSION.SDK_INT + ") · " + join(Build.SUPPORTED_ABIS));
        event(app, "mem · " + mem(app));
    }

    static synchronized void event(Context c, String msg) {
        if (c == null) return;
        try {
            File f = new File(dir(c), "runtime-" + day() + ".txt");
            if (f.length() > MAX) {
                File old = new File(dir(c), f.getName() + ".1");
                if (old.exists()) old.delete();
                f.renameTo(old);
                f = new File(dir(c), "runtime-" + day() + ".txt");
            }
            FileOutputStream fo = new FileOutputStream(f, true);
            OutputStreamWriter w = new OutputStreamWriter(fo, "UTF-8");
            w.write(now() + "  " + msg + "\n");
            w.flush();
            w.close();
        } catch (Throwable ignore) {}
    }

    static void write(Context c, String name, String text) {
        try {
            FileOutputStream fo = new FileOutputStream(new File(dir(c), name), false);
            OutputStreamWriter w = new OutputStreamWriter(fo, "UTF-8");
            w.write(text);
            w.flush();
            w.close();
        } catch (IOException ignore) {}
    }

    static String mem(Context c) {
        try {
            Runtime r = Runtime.getRuntime();
            long used = (r.totalMemory() - r.freeMemory()) / 1048576L;
            long max = r.maxMemory() / 1048576L;
            android.app.ActivityManager am =
                    (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            if (am != null) am.getMemoryInfo(mi);
            long avail = mi != null ? mi.availMem / 1048576L : -1;
            long total = mi != null ? mi.totalMem / 1048576L : -1;
            return "heap " + used + "/" + max + " MB · system avail " + avail + "/" + total + " MB";
        } catch (Throwable t) {
            return "mem ?";
        }
    }

    static String storage(Context c) {
        try {
            File f = Environment.getExternalStorageDirectory();
            StatFs sf = new StatFs(f.getAbsolutePath());
            long free = sf.getAvailableBytes() / 1048576L;
            long total = sf.getTotalBytes() / 1048576L;
            return free + " / " + total + " MB free";
        } catch (Throwable t) {
            return "?";
        }
    }

    static String version(Context c) {
        try {
            android.content.pm.PackageInfo pi =
                    c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionName + " (" + pi.versionCode + ")";
        } catch (Throwable t) {
            return "?";
        }
    }

    static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
    }

    static String ts() {
        return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
    }

    static String day() {
        return new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
    }

    static String join(String[] a) {
        if (a == null) return "?";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(a[i]);
        }
        return sb.toString();
    }
}
