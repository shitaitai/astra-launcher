package com.local.waylith.port;

import android.app.Activity;
import android.content.res.AssetManager;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 7.8 傻瓜版 · 先把 assets/payload.zip（.NET 运行时 + 端口自己的 game/*.dll + setup/PortSetup.dll）解出来。
 *
 * 底座里这份东西是点 GO 进 MainActivity 时才解的；可傻瓜版要在「点 GO 之前」跑移植处理，
 * 那时 runtime/ 还不存在，SetupService 的 native 会直接
 *   cannot list .../files/runtime → coreclr_initialize failed: 0x80070002
 * 所以这里提前解一次（30 MB，秒级）。
 *
 * payload.zip 里的条目名就是相对 files/ 的路径（runtime/…、game/…、setup/…），整体平铺即可。
 */
final class PayloadX {

    private static final String ASSET = "payload.zip";

    private PayloadX() {}

    static boolean ready(Activity host) {
        File ext = host.getExternalFilesDir(null);
        if (ext == null) return false;
        return new File(ext, "runtime").isDirectory()
                && new File(ext, "setup/PortSetup.dll").isFile();
    }

    /** 已解过就直接返回 true；否则从 assets 解一遍。 */
    static boolean ensure(final Activity host) {
        File ext = host.getExternalFilesDir(null);
        if (ext == null) return false;
        if (ready(host)) return true;

        ZipInputStream zin = null;
        try {
            AssetManager am = host.getAssets();
            zin = new ZipInputStream(new BufferedInputStream(am.open(ASSET, AssetManager.ACCESS_STREAMING), 1 << 16));
            byte[] buf = new byte[1 << 16];
            String base = ext.getCanonicalPath() + File.separator;
            int n = 0;
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                String name = e.getName();
                if (name.length() == 0 || name.indexOf("..") >= 0) continue;
                File out = new File(ext, name);
                if (!out.getCanonicalPath().startsWith(base)) continue;
                if (e.isDirectory()) {
                    out.mkdirs();
                    continue;
                }
                // 底座同款：玩家已有的 game/args.txt 不覆盖
                if ("game/args.txt".equals(name) && out.isFile()) continue;
                File parent = out.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                BufferedOutputStream bo = new BufferedOutputStream(new FileOutputStream(out), 1 << 16);
                try {
                    int r;
                    while ((r = zin.read(buf)) > 0) bo.write(buf, 0, r);
                } finally {
                    try { bo.flush(); } catch (Throwable ignore) {}
                    try { bo.close(); } catch (Throwable ignore) {}
                }
                n++;
            }
            PackRecover.note(host, "傻瓜版：运行时已解出 " + n + " 个文件");
            return ready(host);
        } catch (Throwable th) {
            PackRecover.note(host, "傻瓜版：解运行时失败 " + th.getClass().getSimpleName() + " · " + th.getMessage());
            return false;
        } finally {
            try { if (zin != null) zin.close(); } catch (Throwable ignore) {}
        }
    }
}
