package com.local.waylith.port;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 10.2 · 整合包封面缓存。
 *
 * 资源表里的 Cover 是 raw.githubusercontent 的直链，国内经常连不上，所以按「镜像 → 直链」轮：
 * jsDelivr（有 12 小时缓存，图不变就命中）→ ghproxy → raw。拉到就落盘，下次离线也能画。
 *
 * 只做两件事：内存 LRU 里有没有；没有就后台拉一张，拉完回调让 View 重画。
 * 解码按 640px 长边裁，卡片上墙 20 张也不至于把内存吃穿。
 */
final class CoverCache {

    private static final int MEM_MAX = 24;
    private static final int MAX_BYTES = 3 * 1024 * 1024;
    private static final int TARGET_PX = 640;

    interface Cb {
        void onCover(String url);
    }

    private static final LinkedHashMap<String, Bitmap> MEM =
            new LinkedHashMap<String, Bitmap>(32, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, Bitmap> e) {
                    return size() > MEM_MAX;
                }
            };
    private static final java.util.HashSet<String> BUSY = new java.util.HashSet<String>();
    private static final android.os.Handler MAIN =
            new android.os.Handler(android.os.Looper.getMainLooper());

    private CoverCache() {}

    /** 有就同步给；没有就返回 null 并后台拉一次，拉完回调（主线程）。 */
    static Bitmap get(final Context c, final String url, final Cb cb) {
        if (url == null || url.length() < 8) return null;
        synchronized (MEM) {
            Bitmap b = MEM.get(url);
            if (b != null) return b;
        }
        if (cb == null) return null;
        synchronized (BUSY) {
            if (BUSY.contains(url)) return null;
            BUSY.add(url);
        }
        final Context app = c.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                Bitmap b = null;
                try {
                    b = load(app, url);
                } catch (Throwable ignore) {
                }
                if (b != null) {
                    synchronized (MEM) {
                        MEM.put(url, b);
                    }
                }
                synchronized (BUSY) {
                    BUSY.remove(url);
                }
                if (b != null) {
                    MAIN.post(new Runnable() {
                        public void run() {
                            cb.onCover(url);
                        }
                    });
                }
            }
        }, "astra-cover").start();
        return null;
    }

    // ------------------------------------------------------------------ 取图

    private static Bitmap load(Context c, String url) {
        File f = diskFile(c, url);
        byte[] bytes = null;
        if (f.isFile() && f.length() > 1024) bytes = readFile(f);
        if (bytes == null || bytes.length < 1024) {
            bytes = download(url);
            if (bytes == null) return null;
            writeFile(f, bytes);
        }
        return decode(bytes);
    }

    /** raw 直链换镜像；别的域名原样。 */
    static String[] mirrors(String url) {
        List<String> l = new ArrayList<String>();
        String mark = "raw.githubusercontent.com/";
        int i = url.indexOf(mark);
        if (i >= 0) {
            String tail = url.substring(i + mark.length());     // owner/repo/branch/path...
            String[] seg = tail.split("/", 4);
            if (seg.length == 4) {
                l.add("https://cdn.jsdelivr.net/gh/" + seg[0] + "/" + seg[1] + "@" + seg[2] + "/" + seg[3]);
            }
            l.add("https://ghproxy.net/" + url);
        }
        l.add(url);
        return l.toArray(new String[0]);
    }

    private static byte[] download(String url) {
        String[] list = mirrors(url);
        for (int i = 0; i < list.length; i++) {
            byte[] b = get(list[i]);
            if (b != null && b.length > 1024) return b;
        }
        return null;
    }

    private static byte[] get(String url) {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            conn = Net.open(url);
            conn.setConnectTimeout(9000);
            conn.setReadTimeout(15000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", WorkshopStore.UA);
            if (conn.getResponseCode() != 200) return null;
            in = conn.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_BYTES) return null;
                bo.write(buf, 0, n);
            }
            return bo.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            WorkshopStore.close(in);
            if (conn != null) conn.disconnect();
        }
    }

    private static Bitmap decode(byte[] b) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(b, 0, b.length, o);
            int w = o.outWidth, h = o.outHeight;
            int sample = 1;
            while (w / sample > TARGET_PX * 2 && h / sample > TARGET_PX * 2) sample *= 2;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            d.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeByteArray(b, 0, b.length, d);
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------ 落盘

    private static File diskDir(Context c) {
        File d = new File(c.getCacheDir(), "covers");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    private static File diskFile(Context c, String url) {
        return new File(diskDir(c), "c" + Math.abs(url.hashCode()) + "-" + (url.length() % 97) + ".img");
    }

    private static byte[] readFile(File f) {
        InputStream in = null;
        try {
            in = new java.io.FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            WorkshopStore.close(in);
        }
    }

    private static void writeFile(File f, byte[] b) {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(f);
            out.write(b);
            out.flush();
        } catch (Throwable ignore) {
        } finally {
            WorkshopStore.close(out);
        }
    }
}
