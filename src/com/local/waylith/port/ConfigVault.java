package com.local.waylith.port;

import android.content.Context;
import android.os.Environment;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 配置保险库：把「排序 / ModsConfig / 全部 SharedPreferences / 模组清单」打成一个 zip。
 *
 * 覆盖安装（同包名同签名）本来就保留 getFilesDir 与 getExternalFilesDir，
 * 这里再上一层保险：每次进 hub 自动快照一次，路径页可手动导出到 Download/AstraBackup，
 * 万一哪天必须卸载重装，装完点「恢复配置」就能找回排序和设置。
 */
final class ConfigVault {

    static final String VAULT = "astra_vault";
    static final String AUTO = "auto.zip";

    private ConfigVault() {}

    static File vaultDir(Context c) {
        File d = new File(c.getFilesDir(), VAULT);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static File autoFile(Context c) {
        return new File(vaultDir(c), AUTO);
    }

    /** Download/AstraBackup：卸载后也还在的地方。 */
    static File exportDir() {
        File d = new File(Environment.getExternalStorageDirectory(), "Download/AstraBackup");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** 打包；auto=true 时覆盖应用内 auto.zip，同时另存一份到 Download。 */
    static File snapshot(Context c, boolean auto) throws IOException {
        String st = stamp();
        File out = auto ? autoFile(c)
                : new File(vaultDir(c), "cfg-" + st + ".zip");
        File tmp = new File(out.getAbsolutePath() + ".part");
        ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)));
        try {
            addTree(z, new File(c.getApplicationInfo().dataDir, "shared_prefs"), "prefs/");
            File ext = WorkshopStore.ext(c);
            addTree(z, new File(ext, "astra_orders"), "astra_orders/");
            File cfg = new File(ext,
                    "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml");
            if (cfg.isFile()) addFile(z, cfg, "ModsConfig.xml");
            addBytes(z, "mods_list.txt", modsList(ext).getBytes("UTF-8"));
            addBytes(z, "meta.txt", meta(c).getBytes("UTF-8"));
        } finally {
            try { z.close(); } catch (IOException ignore) { }
        }
        if (out.exists()) out.delete();
        if (!tmp.renameTo(out)) {
            copy(tmp, out);
            tmp.delete();
        }
        // 无论自动还是手动，都往 Download/AstraBackup 落一份（卸载也还在）
        File exp = new File(exportDir(), "为了全人类-配置-" + st + ".zip");
        boolean ok = false;
        try {
            copy(out, exp);
            ok = exp.isFile() && exp.length() > 0;
        } catch (Throwable ignore) { }
        // 手动备份时把 Download 里那份回给界面，提示里显示的名字就是用户真能找到的文件
        return (!auto && ok) ? exp : out;
    }

    private static String modsList(File ext) {
        StringBuilder sb = new StringBuilder();
        File mods = new File(ext, "game/Mods");
        String[] names = mods.list();
        if (names != null) {
            java.util.Arrays.sort(names);
            for (String n : names) sb.append(n).append('\n');
        }
        return sb.toString();
    }

    private static String meta(Context c) {
        String ver = "?";
        try {
            ver = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Throwable ignore) { }
        return "package=" + c.getPackageName()
                + "\nversion=" + ver
                + "\ntime=" + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())
                + "\n";
    }

    static String stamp() {
        return new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date());
    }

    /** 恢复：优先最新 Download 备份，其次应用内 auto.zip。 */
    static String restore(Context c) throws IOException {
        File z = pickBackup(c);
        if (z == null) return "没找到备份：Download/AstraBackup 或应用内 astra_vault 都是空的";
        int n = 0;
        ZipInputStream in = new ZipInputStream(new BufferedInputStream(new FileInputStream(z)));
        try {
            ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = in.getNextEntry()) != null) {
                String name = e.getName();
                File dst = null;
                if (name.startsWith("prefs/")) {
                    dst = new File(new File(c.getApplicationInfo().dataDir, "shared_prefs"),
                            name.substring("prefs/".length()));
                } else if (name.startsWith("astra_orders/")) {
                    dst = new File(new File(WorkshopStore.ext(c), "astra_orders"),
                            name.substring("astra_orders/".length()));
                } else if (name.equals("ModsConfig.xml")) {
                    dst = new File(WorkshopStore.ext(c),
                            "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml");
                }
                if (dst == null) continue;
                File p = dst.getParentFile();
                if (p != null && !p.exists()) p.mkdirs();
                OutputStream o = new BufferedOutputStream(new FileOutputStream(dst));
                try {
                    int k;
                    while ((k = in.read(buf)) > 0) o.write(buf, 0, k);
                } finally {
                    try { o.close(); } catch (IOException ignore) { }
                }
                n++;
            }
        } finally {
            try { in.close(); } catch (IOException ignore) { }
        }
        return "已恢复 " + n + " 个配置文件（来自 " + z.getName() + "）";
    }

    static File pickBackup(Context c) {
        File best = null;
        File[] ds = exportDir().listFiles();
        if (ds != null) {
            for (File f : ds) {
                if (f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".zip")
                        && f.length() > 0
                        && (best == null || f.lastModified() > best.lastModified())) {
                    best = f;
                }
            }
        }
        if (best != null) return best;
        File a = autoFile(c);
        return a.isFile() && a.length() > 0 ? a : null;
    }

    // ------------------------------------------------------------------ zip 小工具

    private static void addFile(ZipOutputStream z, File f, String entry) throws IOException {
        z.putNextEntry(new ZipEntry(entry));
        InputStream in = new BufferedInputStream(new FileInputStream(f));
        try {
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) z.write(b, 0, n);
        } finally {
            try { in.close(); } catch (IOException ignore) { }
        }
        z.closeEntry();
    }

    private static void addBytes(ZipOutputStream z, String entry, byte[] data) throws IOException {
        z.putNextEntry(new ZipEntry(entry));
        z.write(data);
        z.closeEntry();
    }

    private static void addTree(ZipOutputStream z, File dir, String prefix) throws IOException {
        if (dir == null || !dir.isDirectory()) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isDirectory()) addTree(z, k, prefix + k.getName() + "/");
            else if (k.isFile() && k.length() < 4 * 1024 * 1024) addFile(z, k, prefix + k.getName());
        }
    }

    private static void copy(File a, File b) throws IOException {
        File p = b.getParentFile();
        if (p != null && !p.exists()) p.mkdirs();
        InputStream in = new BufferedInputStream(new FileInputStream(a));
        OutputStream o = new BufferedOutputStream(new FileOutputStream(b));
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        } finally {
            try { in.close(); } catch (IOException ignore) { }
            try { o.close(); } catch (IOException ignore) { }
        }
    }
}
