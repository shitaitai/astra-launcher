package com.local.waylith.port;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 11.1 · 主页背景皮肤。
 *
 * 用户可以从系统文件选择器挑一张图片或一段视频，也可以直接从 Download / Pictures / Movies
 * 里挑（本启动器已声明 MANAGE_EXTERNAL_STORAGE）。
 *
 * 选中的文件会被拷进应用私有目录 astra_bg/，之后不再依赖外部路径，
 * 也不会因为用户删掉原文件而变成白屏。只存一份，换新的自动覆盖旧的：
 *   bg_img.<ext>  图片背景
 *   bg_vid.<ext>  视频背景
 *
 * 渲染在 PclHomeActivity 里做：图片先降采样再当背景（自带柔化），视频走 TextureView
 * 循环静音播放；两者上面都盖一层白纱，保证蓝白配色和文字可读性。
 */
final class BgSkin {

    static final int NONE = 0, IMAGE = 1, VIDEO = 2;

    /** Activity 里 onActivityResult 用的请求码。 */
    static final int REQ_PICK = 0xB61D;

    private static final String[] IMG_EXT = {".jpg", ".jpeg", ".png", ".webp", ".bmp", ".heic", ".heif"};
    private static final String[] VID_EXT = {".mp4", ".m4v", ".webm", ".mkv", ".3gp", ".mov", ".ts"};

    private BgSkin() {}

    // ------------------------------------------------------------- 存档

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences(OrderBook.PREF, Context.MODE_PRIVATE);
    }

    static int kind(Context c) {
        return p(c).getInt("bg_kind", NONE);
    }

    static File dir(Context c) {
        File e = c.getExternalFilesDir(null);
        File base = e != null ? e : c.getFilesDir();
        File d = new File(base, "astra_bg");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    /** 当前生效的背景文件，没有或文件丢了就返回 null。 */
    static File current(Context c) {
        String n = p(c).getString("bg_path", "");
        if (n == null || n.length() == 0) return null;
        File f = new File(dir(c), n);
        return f.isFile() ? f : null;
    }

    static String label(Context c) {
        int k = kind(c);
        if (k == NONE || current(c) == null) return "默认 · 蓝白";
        String n = p(c).getString("bg_name", "");
        if (n == null || n.length() == 0) n = k == IMAGE ? "自定义图片" : "自定义视频";
        return (k == IMAGE ? "图片 · " : "视频 · ") + n;
    }

    static boolean isImg(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        for (String e : IMG_EXT) if (n.endsWith(e)) return true;
        return false;
    }

    static boolean isVid(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        for (String e : VID_EXT) if (n.endsWith(e)) return true;
        return false;
    }

    static String fmt(long bytes) {
        if (bytes < 1024L * 1024L) return (bytes / 1024L) + " KB";
        return String.format(Locale.US, "%.1f MB", bytes / 1048576f);
    }

    // ------------------------------------------------------------- 选文件

    /** 系统文件选择器：图片 / 视频二选一，返回后走 onActivityResult(REQ_PICK)。 */
    static void openPicker(Activity a) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            a.startActivityForResult(i, REQ_PICK);
            return;
        } catch (Throwable ignore) {}
        try {
            Intent g = new Intent(Intent.ACTION_GET_CONTENT);
            g.addCategory(Intent.CATEGORY_OPENABLE);
            g.setType("*/*");
            g.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
            g.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivityForResult(Intent.createChooser(g, "选择图片或视频"), REQ_PICK);
        } catch (Throwable t) {
            android.widget.Toast.makeText(a, "这台机器没有可用的文件选择器", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /** 是否拿到了「所有文件访问」权限（Android 11+ 读 Download 等目录要用）。 */
    static boolean hasAllFiles() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                return android.os.Environment.isExternalStorageManager();
            }
            return true;
        } catch (Throwable t) {
            return true;
        }
    }

    /** 跳到系统的「所有文件访问」授权页，回来后重新进一次背景设置即可。 */
    static void askAllFiles(Activity a) {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            i.setData(Uri.parse("package:" + a.getPackageName()));
            a.startActivity(i);
            return;
        } catch (Throwable ignore) {}
        try {
            a.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
        } catch (Throwable t) {
            android.widget.Toast.makeText(a, "这台机器打不开权限页", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /** 本机常见目录里能直接挑到的媒体文件（按修改时间倒序，最多 60 个）。 */
    static List<File> inbox(Context c) {
        List<File> out = new ArrayList<File>();
        File sdcard = android.os.Environment.getExternalStorageDirectory();
        File[] roots = {
                new File(sdcard, "Download"),
                new File(sdcard, "Pictures"),
                new File(sdcard, "DCIM/Camera"),
                new File(sdcard, "Movies"),
                new File(sdcard, "Documents"),
                dir(c)
        };
        for (File r : roots) collect(r, out, 0);
        Collections.sort(out, new Comparator<File>() {
            public int compare(File a, File b) { return Long.compare(b.lastModified(), a.lastModified()); }
        });
        if (out.size() > 60) return new ArrayList<File>(out.subList(0, 60));
        return out;
    }

    private static void collect(File d, List<File> out, int depth) {
        if (d == null || depth > 2 || out.size() >= 120) return;
        File[] fs = d.listFiles();
        if (fs == null) return;
        Arrays.sort(fs);
        for (File f : fs) {
            if (out.size() >= 120) return;
            if (f.isDirectory()) {
                if (!f.getName().startsWith(".")) collect(f, out, depth + 1);
            } else if (isImg(f.getName()) || isVid(f.getName())) {
                if (f.length() > 8 * 1024L) out.add(f);
            }
        }
    }

    // ------------------------------------------------------------- 落盘

    /** 从系统选择器给的 Uri 装背景；完成后在主线程回调 done。 */
    static void installUri(final Activity a, final Uri uri, final Runnable done) {
        final ContentResolver cr = a.getContentResolver();
        String mime = "";
        String name = "";
        try {
            mime = String.valueOf(cr.getType(uri));
        } catch (Throwable ignore) {}
        try {
            Cursor cur = cr.query(uri, null, null, null, null);
            if (cur != null) {
                try {
                    int idx = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (cur.moveToFirst() && idx >= 0) name = cur.getString(idx);
                } finally {
                    cur.close();
                }
            }
        } catch (Throwable ignore) {}
        final String fName = name;
        final String fMime = mime;
        new Thread(new Runnable() {
            public void run() {
                File tmp = new File(dir(a), "incoming.tmp");
                boolean ok = false;
                try {
                    InputStream in = cr.openInputStream(uri);
                    if (in != null) {
                        OutputStream out = new FileOutputStream(tmp);
                        copy(in, out);
                        ok = tmp.length() > 8 * 1024L;
                    }
                } catch (Throwable ignore) {
                } finally {
                    if (!ok) tmp.delete();
                }
                if (!ok) {
                    toast(a, "读不到这个文件");
                    return;
                }
                commit(a, tmp, fName, fMime, done);
            }
        }, "bg-copy-uri").start();
    }

    /** 直接拿本机路径装背景（Download 列表那条路）。 */
    static void installFile(final Activity a, final File src, final Runnable done) {
        new Thread(new Runnable() {
            public void run() {
                if (src == null || !src.isFile()) {
                    toast(a, "文件不存在");
                    return;
                }
                if (src.length() > 512L * 1024L * 1024L) {
                    toast(a, "文件太大（超过 512MB）");
                    return;
                }
                File tmp = new File(dir(a), "incoming.tmp");
                boolean ok = false;
                try {
                    InputStream in = new FileInputStream(src);
                    OutputStream out = new FileOutputStream(tmp);
                    copy(in, out);
                    ok = tmp.length() > 8 * 1024L;
                } catch (Throwable ignore) {
                } finally {
                    if (!ok) tmp.delete();
                }
                if (!ok) {
                    toast(a, "复制失败（可能是权限或空间不够）");
                    return;
                }
                commit(a, tmp, src.getName(), null, done);
            }
        }, "bg-copy-file").start();
    }

    private static void copy(InputStream in, OutputStream out) throws Exception {
        try {
            byte[] buf = new byte[256 * 1024];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
                if (total > 512L * 1024L * 1024L) throw new Exception("too big");
            }
            out.flush();
        } finally {
            try { in.close(); } catch (Throwable ignore) {}
            try { out.close(); } catch (Throwable ignore) {}
        }
    }

    /** 把 incoming.tmp 定名成 bg_img.* / bg_vid.*，写 prefs，再回调。 */
    private static void commit(Activity a, File tmp, String name, String mime, Runnable done) {
        String lower = (name == null ? "" : name).toLowerCase(Locale.ROOT);
        int kind;
        String ext;
        if (isImg(lower)) {
            kind = IMAGE;
            ext = extOf(lower, ".jpg");
        } else if (isVid(lower)) {
            kind = VIDEO;
            ext = extOf(lower, ".mp4");
        } else if (mime != null && mime.startsWith("video/")) {
            kind = VIDEO;
            ext = ".mp4";
        } else if (mime != null && mime.startsWith("image/")) {
            kind = IMAGE;
            ext = ".jpg";
        } else {
            tmp.delete();
            toast(a, "只支持图片或视频文件");
            return;
        }
        File d = dir(a);
        File[] olds = d.listFiles();
        if (olds != null) {
            for (File f : olds) {
                if (!f.equals(tmp)) f.delete();
            }
        }
        String target = (kind == IMAGE ? "bg_img" : "bg_vid") + ext;
        File dst = new File(d, target);
        boolean moved = tmp.renameTo(dst);
        if (!moved) {
            dst.delete();
            moved = tmp.renameTo(dst);
        }
        if (!moved) {
            toast(a, "保存失败");
            return;
        }
        String shown = name == null || name.length() == 0
                ? (kind == IMAGE ? "自定义图片" : "自定义视频") : name;
        p(a).edit()
                .putInt("bg_kind", kind)
                .putString("bg_path", target)
                .putString("bg_name", shown)
                .commit();
        if (done != null) {
            a.runOnUiThread(done);
        }
    }

    private static String extOf(String name, String def) {
        int i = name.lastIndexOf('.');
        if (i > 0 && name.length() - i <= 6) return name.substring(i);
        return def;
    }

    static void clear(Context c) {
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) f.delete();
        p(c).edit().putInt("bg_kind", NONE).remove("bg_path").remove("bg_name").commit();
    }

    // ------------------------------------------------------------- 内置默认背景

    static final String ASSET_DEFAULT = "bg_default.mp4";

    /** 首次启动铺内置默认视频；用户自己换过就不再插手。 */
    static void ensureDefault(Context c) {
        SharedPreferences sp = p(c);
        if (sp.getInt("bg_kind", NONE) != NONE) return;
        if (sp.getBoolean("bg_seed", false)) return;
        sp.edit().putBoolean("bg_seed", true).commit();
        installAssetDefault(c);
    }

    /** 把 assets 里的默认视频拷进 astra_bg/ 并设成当前背景（「恢复默认」也走这里）。 */
    static boolean installAssetDefault(Context c) {
        File d = dir(c);
        File[] olds = d.listFiles();
        if (olds != null) for (File f : olds) f.delete();
        File dst = new File(d, "bg_vid.mp4");
        boolean ok = false;
        InputStream in = null;
        OutputStream out = null;
        try {
            in = c.getAssets().open(ASSET_DEFAULT);
            out = new FileOutputStream(dst);
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            ok = dst.length() > 8 * 1024L;
        } catch (Throwable t) {
            ok = false;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignore) {}
            try { if (out != null) out.close(); } catch (Throwable ignore) {}
        }
        if (!ok) {
            dst.delete();
            return false;
        }
        p(c).edit()
                .putInt("bg_kind", VIDEO)
                .putString("bg_path", "bg_vid.mp4")
                .putString("bg_name", "神秘复苏 · 默认")
                .putBoolean("bg_seed", true)
                .commit();
        return true;
    }

    private static void toast(final Activity a, final String s) {
        a.runOnUiThread(new Runnable() {
            public void run() {
                try {
                    android.widget.Toast.makeText(a, s, android.widget.Toast.LENGTH_SHORT).show();
                } catch (Throwable ignore) {}
            }
        });
    }
}
