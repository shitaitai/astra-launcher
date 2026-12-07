package com.local.waylith.port;

import android.app.ActivityManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.provider.MediaStore;

import java.io.File;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 7.9 · 无界面兼容报告。
 *
 * 前置界面只在「玩家点了启动但装不起来」时调用本类：把机型 / 系统 / 内存 / 存储 /
 * 关键文件状态 / 失败阶段 / 日志尾巴写成一个 txt，落到
 *   1) Download/Astra兼容报告/  （玩家能从文件管理器直接找到，微信发回来就行）
 *   2) 应用外部目录 logs/        （advisor 侧 pull 得到，兜底）
 * 全程没有对话框，失败也只是静默。
 */
final class CompatReport {

    private CompatReport() {}

    /** 9.4 · 只取正文（给联网反馈用），不落盘。 */
    static String text(Context ctx, String reason, String detail) {
        return build(ctx, reason, detail);
    }

    static File write(Context ctx, String reason, String detail) {
        File ext = ctx.getExternalFilesDir(null);
        File out = null;
        String text = build(ctx, reason, detail);
        String name = "Astra兼容报告-" + new SimpleDateFormat("MMdd-HHmmss", Locale.US)
                .format(new Date()) + ".txt";

        // 1) Download 目录（Q+ 走 MediaStore，不需要任何权限）
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/Astra兼容报告");
                Uri uri = ctx.getContentResolver()
                        .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    OutputStream os = ctx.getContentResolver().openOutputStream(uri);
                    if (os != null) {
                        os.write(text.getBytes("UTF-8"));
                        os.flush();
                        os.close();
                    }
                }
            } else {
                File dl = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "Astra兼容报告");
                if (!dl.isDirectory() && !dl.mkdirs()) throw new IllegalStateException("no dl");
                out = new File(dl, name);
                QuietFix.write(out, text);
            }
        } catch (Throwable ignore) {
        }

        // 2) 应用外部目录兜底（一定写得进去）
        if (ext != null) {
            try {
                File logs = new File(ext, "logs");
                if (!logs.isDirectory()) logs.mkdirs();
                File f = new File(logs, name);
                QuietFix.write(f, text);
                if (out == null) out = f;
            } catch (Throwable ignore) {
            }
        }
        PackRecover.note(ctx, "compat report: " + reason + " → " + (out == null ? "?" : out.getAbsolutePath()));
        return out;
    }

    // ------------------------------------------------------------------ 正文

    private static String build(Context ctx, String reason, String detail) {
        StringBuilder b = new StringBuilder();
        b.append("Astra 创世神协议 · 兼容性报告\n");
        b.append("生成时间：").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(new Date())).append('\n');
        b.append("失败环节：").append(nz(reason)).append('\n');
        if (detail != null && detail.length() > 0) {
            b.append("失败详情：").append(detail).append('\n');
        }
        b.append('\n');

        b.append("== 系统 ==\n");
        b.append("厂商/型号：").append(nz(Build.MANUFACTURER)).append(' ').append(nz(Build.MODEL)).append('\n');
        b.append("品牌/设备：").append(nz(Build.BRAND)).append(' ').append(nz(Build.DEVICE)).append('\n');
        b.append("Android：").append(nz(Build.VERSION.RELEASE)).append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        b.append("ABI：").append(join(Build.SUPPORTED_ABIS)).append('\n');
        b.append("分辨率：").append(screen(ctx)).append("  密度 ").append(ctx.getResources()
                .getDisplayMetrics().density).append('\n');
        b.append("应用版本：").append(versionName(ctx)).append(" (vc ").append(versionCode(ctx)).append(")\n");
        b.append('\n');

        b.append("== 内存 / 存储 ==\n");
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            b.append("整机内存：").append(mi.totalMem / 1048576L).append(" MB，可用 ")
                    .append(mi.availMem / 1048576L).append(" MB，低内存标记 ").append(mi.lowMemory).append('\n');
            b.append("进程堆上限：").append(Runtime.getRuntime().maxMemory() / 1048576L).append(" MB\n");
            b.append("手动内存档位：").append(MemoryCtl.limitMb(ctx)).append(" MB（0=自动）\n");
            b.append("生效内存上限：").append(MemoryCtl.effectiveMb(ctx))
                    .append(" MB（写进 runtimeconfig 的 GCHeapHardLimit）\n");
        } catch (Throwable th) {
            b.append("内存读取失败：").append(th).append('\n');
        }
        File ext = ctx.getExternalFilesDir(null);
        try {
            StatFs sf = new StatFs(ext != null ? ext.getAbsolutePath() : "/data");
            b.append("数据分区：总 ").append(sf.getTotalBytes() / 1048576L).append(" MB，可用 ")
                    .append(sf.getAvailableBytes() / 1048576L).append(" MB\n");
        } catch (Throwable th) {
            b.append("存储读取失败：").append(th).append('\n');
        }
        b.append('\n');

        if (ext != null) {
            b.append("== 关键文件 ==\n");
            fact(b, ext, "game/port-setup.txt");
            fact(b, ext, "game/Assets.zip");
            fact(b, ext, "game/RimWorld.dll");
            fact(b, ext, "game/Version.txt");
            fact(b, ext, "setup/result.txt");
            fact(b, ext, "setup/version.txt");
            fact(b, ext, "packs/pack.zip");
            fact(b, ext, "runtime/coreclr.dll");
            b.append("setup/original 条目：").append(count(new File(ext, "setup/original"))).append('\n');
            b.append("game/Mods 模组数：").append(countDirs(new File(ext, "game/Mods"))).append('\n');
            b.append("整合包排序条数：").append(orderCount(ext)).append('\n');
            b.append("i18n 语言包：").append(new File(ext, "game/Data/Core/Languages").isDirectory()
                    ? "有" : "无").append('\n');
            b.append('\n');
            b.append("== logs/import.txt（尾 60 行）==\n").append(tail(new File(ext, "logs/import.txt"), 60));
            b.append('\n');
            b.append("== logs/stderr.txt（尾 40 行）==\n").append(tail(new File(ext, "logs/stderr.txt"), 40));
            b.append('\n');
        }
        b.append("== 说明 ==\n");
        b.append("本文件由启动器自动生成，只包含本机运行数据，不上传任何服务器。\n");
        return b.toString();
    }

    private static void fact(StringBuilder b, File ext, String rel) {
        File f = new File(ext, rel);
        b.append(rel).append('：');
        if (!f.exists()) {
            b.append("不存在\n");
        } else if (f.isDirectory()) {
            b.append("目录 ").append(count(f)).append(" 项\n");
        } else {
            b.append(f.length()).append(" 字节\n");
        }
    }

    private static int count(File dir) {
        String[] l = dir.list();
        return l == null ? 0 : l.length;
    }

    private static int countDirs(File dir) {
        File[] l = dir.listFiles();
        if (l == null) return 0;
        int n = 0;
        for (File f : l) if (f.isDirectory()) n++;
        return n;
    }

    private static int orderCount(File ext) {
        File cfg = new File(ext,
                "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml");
        String s = QuietFix.read(cfg);
        int a = s.indexOf("<activeMods>");
        int z = s.indexOf("</activeMods>");
        if (a < 0 || z < a) return 0;
        String seg = s.substring(a, z);
        int n = 0, i = 0;
        while ((i = seg.indexOf("<li>", i)) >= 0) { n++; i += 4; }
        return n;
    }

    private static String tail(File f, int lines) {
        String s = QuietFix.read(f);
        if (s.length() == 0) return "（无）\n";
        String[] arr = s.split("\\r?\\n");
        int from = Math.max(0, arr.length - lines);
        StringBuilder b = new StringBuilder();
        for (int i = from; i < arr.length; i++) b.append(arr[i]).append('\n');
        return b.toString();
    }

    private static String screen(Context c) {
        try {
            android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
            return m.widthPixels + "x" + m.heightPixels;
        } catch (Throwable th) {
            return "?";
        }
    }

    private static String versionName(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; }
        catch (Throwable th) { return "?"; }
    }

    private static int versionCode(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionCode;
        } catch (Throwable th) {
            return -1;
        }
    }

    private static String join(String[] a) {
        if (a == null) return "?";
        StringBuilder b = new StringBuilder();
        for (String s : a) {
            if (b.length() > 0) b.append(',');
            b.append(s);
        }
        return b.toString();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
