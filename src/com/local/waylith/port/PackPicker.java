package com.local.waylith.port;

import android.content.Context;
import android.os.Environment;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 从手机公共目录里找整合包。
 *
 * 之前的 findPack() 只看应用私有目录 files/packs，用户在 Download 里放的包永远匹配不到，
 * 而私有目录在 Android 11+ 又进不去（文件管理器看不到），就成了「明明放了包却说没识别」。
 *
 * 这里扫常见公共目录，只收体积够大的 zip；拷贝进私有目录前先查空间，用 .part 落地再改名，
 * 中途失败不会污染 pack.zip。
 */
final class PackPicker {

    /** 小于这个体积的 zip 基本不是整合包（游戏资源包动辄几个 G）。 */
    private static final long MIN_ZIP = 64L * 1024 * 1024;

    private PackPicker() {
    }

    /** 扫 Download / Documents / 根目录，返回候选包（新的在前，最多 20 个）。 */
    static List<File> scan(Context c) {
        List<File> out = new ArrayList<File>();
        List<String> roots = new ArrayList<String>();
        try {
            File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (dl != null) {
                roots.add(dl.getAbsolutePath());
                roots.add(new File(dl, "Port17").getAbsolutePath());
            }
            File docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS);
            if (docs != null) roots.add(docs.getAbsolutePath());
            File ext = Environment.getExternalStorageDirectory();
            if (ext != null) roots.add(ext.getAbsolutePath());
            // 多存储卷（SD 卡）：getExternalFilesDirs 的第 2 项起是扩展卡
            File[] vols = c.getExternalFilesDirs(null);
            if (vols != null) {
                for (int i = 1; i < vols.length; i++) {
                    File v = vols[i];
                    if (v == null) continue;
                    // .../Android/data/<pkg>/files → 上溯到卷根
                    File p = v;
                    for (int k = 0; k < 4 && p != null; k++) p = p.getParentFile();
                    if (p != null) roots.add(p.getAbsolutePath());
                }
            }
        } catch (Throwable ignore) {
        }

        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        for (int i = 0; i < roots.size() && out.size() < 20; i++) {
            File[] fs;
            try {
                fs = new File(roots.get(i)).listFiles();
            } catch (Throwable t) {
                continue;
            }
            if (fs == null) continue;
            for (int k = 0; k < fs.length && out.size() < 20; k++) {
                File f = fs[k];
                if (f == null || !f.isFile()) continue;
                String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                if (!n.endsWith(".zip")) continue;
                if (f.length() < MIN_ZIP) continue;
                if (!seen.add(f.getAbsolutePath())) continue;
                out.add(f);
            }
        }
        Collections.sort(out, new Comparator<File>() {
            public int compare(File a, File b) {
                long x = a.lastModified(), y = b.lastModified();
                return x == y ? 0 : (x < y ? 1 : -1);
            }
        });
        return out;
    }

    /** 把选中的包复制成 packs/pack.zip；空间不够或读失败返回 null。 */
    static File adopt(Context c, File src) {
        if (src == null || !src.isFile()) return null;
        File packs = new File(c.getExternalFilesDir(null), "packs");
        if (!packs.isDirectory() && !packs.mkdirs()) return null;
        long need = src.length();
        if (packs.getUsableSpace() < need + 256L * 1024 * 1024) return null;

        File part = new File(packs, "pack.zip.part");
        File dst = new File(packs, "pack.zip");
        InputStream in = null;
        OutputStream out = null;
        try {
            in = new FileInputStream(src);
            out = new FileOutputStream(part);
            byte[] buf = new byte[256 * 1024];
            int n;
            long got = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                got += n;
            }
            out.flush();
            out.close();
            out = null;
            if (got != need) {
                part.delete();
                return null;
            }
            if (dst.exists() && !dst.delete()) {
                part.delete();
                return null;
            }
            if (!part.renameTo(dst)) {
                part.delete();
                return null;
            }
            return dst;
        } catch (Throwable t) {
            part.delete();
            return null;
        } finally {
            WorkshopStore.close(in);
            WorkshopStore.close(out);
        }
    }
}
