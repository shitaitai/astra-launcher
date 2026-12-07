package com.local.waylith.port;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;

/**
 * 7.5 · 只读的分享用 Provider：把 cache/astra_share/ 下的文件以 content:// 交给 QQ / 其它应用。
 * 自实现，不依赖 androidx 的 FileProvider。
 */
public class AstraFiles extends ContentProvider {

    public static final String AUTH = "com.local.waylith.port.astra";

    /** 分享用的落地目录（cache，系统可随时回收，不怕堆垃圾）。 */
    public static File shareDir(Context c) {
        File d = new File(c.getCacheDir(), "astra_share");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** 把文件复制进分享目录，返回可直接塞进 Intent 的 content:// uri。 */
    public static Uri stage(Context c, File src) {
        try {
            File dst = new File(shareDir(c), src.getName());
            if (!dst.equals(src)) copy(src, dst);
            return Uri.parse("content://" + AUTH + "/f/" + Uri.encode(src.getName()));
        } catch (Throwable t) {
            return null;
        }
    }

    private static void copy(File a, File b) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(a);
        try {
            java.io.FileOutputStream out = new java.io.FileOutputStream(b);
            try {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.flush();
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    private File resolve(Uri uri) {
        try {
            String name = uri.getLastPathSegment();
            if (name == null) return null;
            File f = new File(shareDir(getContext()), name);
            return f.isFile() ? f : null;
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String sel, String[] args, String sort) {
        File f = resolve(uri);
        if (f == null) return null;
        String[] cols = projection != null ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
            else row[i] = f.getName();
        }
        c.addRow(row);
        return c;
    }

    @Override
    public String getType(Uri uri) {
        File f = resolve(uri);
        String n = f == null ? "" : f.getName().toLowerCase(java.util.Locale.ROOT);
        if (n.endsWith(".zip")) return "application/zip";
        if (n.endsWith(".xml")) return "text/xml";
        if (n.endsWith(".txt")) return "text/plain";
        if (n.endsWith(".log")) return "text/plain";
        return "application/octet-stream";
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws java.io.FileNotFoundException {
        File f = resolve(uri);
        if (f == null) throw new java.io.FileNotFoundException(String.valueOf(uri));
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Uri insert(Uri uri, ContentValues v) {
        return null;
    }

    @Override
    public int delete(Uri uri, String s, String[] a) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues v, String s, String[] a) {
        return 0;
    }
}
