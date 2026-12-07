package com.local.waylith.port;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.lang.reflect.Field;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Astra 7.7 · 整合包救援（启动器端修复）
 *
 * 背景：vivo / Android 16 上，2.6 的「选包 → 复制到 files/packs」这一步会静默失败：
 * 拿到的是纯 content:// 的临时授权 URI，2.6 那条 File API 复制链走不通，既不写 import.txt
 * 也不报错，用户看到的就是「导入失败」，而 PackImporter 因为 packs 为空根本没被调用。
 *
 * 本类做两件事：
 *  1. recover()：packs 里没有包时，从已保存的选包 URI（saved_packs / 当前详情节点的 uri）
 *     用 ContentResolver 流式复制成 packs/pack.zip，交给 PackImporter；
 *  2. note()：把导入链路的每一步（选包 URI、scheme、复制字节、异常）写进 logs/import.txt，
 *     保证下次兼容报告能直接看到断点。
 */
final class PackRecover {

    private static final String PREF = "astra";
    private static final String KEY_PACKS = "saved_packs";

    private PackRecover() {}

    /* ------------------------------------------------------------- 日志 */

    static void note(Context c, String s) {
        try {
            File dir = AstraLog.dir(c);
            File f = new File(dir, "import.txt");
            if (f.length() > 512 * 1024) {
                File old = new File(dir, "import-prev.txt");
                if (old.exists()) old.delete();
                f.renameTo(old);
                f = new File(dir, "import.txt");
            }
            String line = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date())
                    + " [7.7] " + s + "\n";
            FileOutputStream fo = new FileOutputStream(f, true);
            OutputStreamWriter w = new OutputStreamWriter(fo, "UTF-8");
            w.write(line);
            w.flush();
            w.close();
        } catch (Throwable ignore) {}
    }

    /* ------------------------------------------------------- 主入口：找一个可用的包 */

    /** 正在从 URI 落地中：防止连点堆出两条复制线。 */
    static volatile boolean copying = false;

    /** packs 目录里没有可导入的包时，尝试把已选中的 URI 落到 packs/pack.zip。返回落地文件或 null。
     *  必须在后台线程调用（包里 10 GB+，放主线程必 ANR）。 */
    static File recover(final Activity act) {
        File packs = new File(act.getExternalFilesDir(null), "packs");
        if (!packs.isDirectory() && !packs.mkdirs()) {
            note(act, "恢复失败：packs 目录建不起来");
            return null;
        }
        Uri uri = candidate(act);
        if (uri == null) {
            note(act, "恢复：没有已保存的选包 URI（列表里也没有选中项）");
            return null;
        }
        note(act, "恢复：候选 URI " + uri + " · scheme=" + uri.getScheme());
        File tmp = new File(packs, "pack.zip.part");
        File dst = new File(packs, "pack.zip");

        long expect = sizeOf(act, uri);
        long already = tmp.isFile() ? tmp.length() : 0;
        long free = packs.getUsableSpace();
        note(act, "恢复：声明 " + mb(expect) + " · 已有 .part " + mb(already)
                + " · 剩余空间 " + mb(free));
        if (expect > 0 && free + already < expect + 268435456L) {
            note(act, "恢复失败：空间不够，中止复制");
            return null;
        }

        InputStream in = null;
        BufferedOutputStream out = null;
        long bytes = 0;
        copying = true;
        try {
            try {
                act.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Throwable ignore) {}

            // 断点续传：.part 已经有一截就跳过去接着写，避免「每次都从头再来，中途被杀就永远完不成」
            if (already > 0) {
                in = new BufferedInputStream(act.getContentResolver().openInputStream(uri), 65536);
                if (in == null) throw new IllegalStateException("openInputStream 返回 null");
                long skipped = 0;
                while (skipped < already) {
                    long s = in.skip(already - skipped);
                    if (s <= 0) break;
                    skipped += s;
                }
                if (skipped < already) {
                    note(act, "恢复：续传位置对不上（只跳到 " + mb(skipped) + "），从头重来");
                    try { in.close(); } catch (Throwable ignore) {}
                    in = null;
                    already = 0;
                    try { tmp.delete(); } catch (Throwable ignore) {}
                } else {
                    bytes = already;
                    note(act, "恢复：从 " + mb(bytes) + " 接着往下写");
                }
            }
            if (in == null) {
                in = new BufferedInputStream(act.getContentResolver().openInputStream(uri), 65536);
                if (in == null) throw new IllegalStateException("openInputStream 返回 null");
            }

            out = new BufferedOutputStream(new FileOutputStream(tmp, bytes > 0), 65536);
            byte[] buf = new byte[65536];
            int n;
            long last = bytes;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                bytes += n;
                if (bytes - last > 268435456L) {
                    last = bytes;
                    note(act, "恢复中：" + (bytes / 1048576L) + " MB"
                            + (expect > 0 ? (" · " + (bytes * 100 / expect) + "%") : ""));
                }
            }
            out.flush();
            out.close();
            out = null;
            in.close();
            in = null;
            if (bytes < 1048576L) throw new IllegalStateException("复制出来只有 " + bytes + " 字节");
            if (expect > 0 && bytes + 1024 < expect) {
                throw new IllegalStateException("只复制到 " + mb(bytes) + " / 声明 " + mb(expect)
                        + "（源文件可能被网盘占位或读取被系统中断）");
            }
            if (dst.exists() && !dst.delete()) throw new IllegalStateException("旧的 pack.zip 删不掉");
            if (!tmp.renameTo(dst)) throw new IllegalStateException("改名失败");
            note(act, "恢复成功：已从选包 URI 复制 " + mb(bytes) + " 到 " + dst.getAbsolutePath());
            return dst;
        } catch (Throwable t) {
            note(act, "恢复失败：" + t.getClass().getSimpleName() + " · " + t.getMessage()
                    + " · 已写 " + mb(bytes));
            try { if (out != null) out.close(); } catch (Throwable ignore) {}
            try { if (in != null) in.close(); } catch (Throwable ignore) {}
            // 不再粗暴删掉 .part：留着下次续传；只有明显是坏源（0 字节）才清
            if (bytes <= 0) { try { tmp.delete(); } catch (Throwable ignore) {} }
            return null;
        } finally {
            copying = false;
        }
    }

    /** 问系统这个 URI 声明多大（OpenableColumns.SIZE），问不到返回 0。 */
    private static long sizeOf(Activity act, Uri uri) {
        try {
            android.database.Cursor c = act.getContentResolver().query(uri, null, null, null, null);
            if (c != null) {
                try {
                    int i = c.getColumnIndex(android.provider.OpenableColumns.SIZE);
                    if (c.moveToFirst() && i >= 0 && !c.isNull(i)) return c.getLong(i);
                } finally {
                    c.close();
                }
            }
        } catch (Throwable ignore) {}
        return 0;
    }

    /** 字节数说人话。 */
    static String mb(long bytes) {
        if (bytes <= 0) return "0 MB";
        if (bytes < 1024L * 1024) return (bytes / 1024) + " KB";
        if (bytes >= 1024L * 1024 * 1024) {
            return String.format(Locale.US, "%.1f GB", bytes / 1048576.0 / 1024.0);
        }
        return (bytes / (1024 * 1024)) + " MB";
    }

    /** 选包 URI 的候选来源：saved_packs 里最后一条可读的，其次当前详情项。 */
    private static Uri candidate(Activity act) {
        try {
            SharedPreferences sp = act.getSharedPreferences(PREF, 0);
            String raw = sp.getString(KEY_PACKS, "");
            if (raw != null && raw.trim().length() > 0) {
                String[] lines = raw.split("\n");
                for (int i = lines.length - 1; i >= 0; i--) {
                    String line = lines[i].trim();
                    if (line.isEmpty()) continue;
                    String[] cols = line.split("\t");
                    if (cols.length == 0 || cols[0].trim().isEmpty()) continue;
                    try {
                        Uri u = Uri.parse(cols[0].trim());
                        String sch = u.getScheme();
                        if ("content".equals(sch) || "file".equals(sch)) return u;
                    } catch (Throwable ignore) {}
                }
            }
        } catch (Throwable ignore) {}
        try {
            Object item = field(act, "detailItem");
            if (item != null) {
                Object u = field(item, "uri");
                if (u instanceof Uri) return (Uri) u;
            }
        } catch (Throwable ignore) {}
        return null;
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

    /* ------------------------------------------------------- UI 兜底提示 */

    static void toast(final Activity act, final String s) {
        try {
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                public void run() {
                    try {
                        Toast.makeText(act, s, Toast.LENGTH_LONG).show();
                    } catch (Throwable ignore) {}
                }
            });
        } catch (Throwable ignore) {}
    }
}
