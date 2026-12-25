package com.local.waylith.port;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 工坊条目的封面：详情接口（api.steampowered.com，国区可直连）批量取 preview_url，
 * 图片走 images.steamusercontent.com（实测可达），磁盘 + 内存双缓存。
 */
final class WsCover {

    static final String API = "https://api.steampowered.com/ISteamRemoteStorage/GetPublishedFileDetails/v1/";
    private static final String META = "ws_meta.tsv";
    private static final String DIR = "ws_covers";

    /** id -> {coverUrl, size, updated} */
    private static final Map<String, String[]> META_MAP = new HashMap<String, String[]>();
    private static final LruCache<String, Bitmap> MEM = new LruCache<String, Bitmap>(80);
    private static final ExecutorService NET = Executors.newFixedThreadPool(3);
    private static volatile boolean metaLoaded;

    private WsCover() {
    }

    static synchronized void loadMeta(Context c) {
        if (metaLoaded) return;
        metaLoaded = true;
        File f = new File(c.getFilesDir(), META);
        if (!f.isFile()) return;
        java.io.BufferedReader r = null;
        try {
            r = new java.io.BufferedReader(new java.io.InputStreamReader(
                    new java.io.FileInputStream(f), "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split("\t");
                if (p.length < 4) continue;
                META_MAP.put(p[0], new String[]{p[1], p[2], p[3]});
            }
        } catch (Throwable ignore) {
        } finally {
            close(r);
        }
    }

    private static void saveMeta(Context c) {
        File f = new File(c.getFilesDir(), META);
        File t = new File(c.getFilesDir(), META + ".tmp");
        try {
            FileOutputStream out = new FileOutputStream(t);
            StringBuilder sb = new StringBuilder();
            synchronized (META_MAP) {
                for (Map.Entry<String, String[]> e : META_MAP.entrySet()) {
                    String[] v = e.getValue();
                    sb.append(e.getKey()).append('\t').append(v[0]).append('\t')
                            .append(v[1]).append('\t').append(v[2]).append('\n');
                }
            }
            out.write(sb.toString().getBytes("UTF-8"));
            out.flush();
            out.close();
            f.delete();
            t.renameTo(f);
        } catch (Throwable ignore) {
            t.delete();
        }
    }

    static String coverUrl(String id) {
        String[] v;
        synchronized (META_MAP) {
            v = META_MAP.get(id);
        }
        return v == null ? "" : v[0];
    }

    static long sizeOf(String id) {
        String[] v;
        synchronized (META_MAP) {
            v = META_MAP.get(id);
        }
        if (v == null) return -1;
        try {
            return Long.parseLong(v[1]);
        } catch (Throwable t) {
            return -1;
        }
    }

    static long updatedOf(String id) {
        String[] v;
        synchronized (META_MAP) {
            v = META_MAP.get(id);
        }
        if (v == null) return -1;
        try {
            return Long.parseLong(v[2]);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 批量补详情（每批 30 个），完了回调。 */
    static void ensureMeta(final Context c, final List<String> ids, final Runnable done) {
        loadMeta(c);
        final List<String> need = new ArrayList<String>();
        synchronized (META_MAP) {
            for (String id : ids) {
                String[] v = META_MAP.get(id);
                // 没有封面地址的（以前抓失败过 / 作者没传图）也重试，别让它一辈子空着
                if (v == null || v[0] == null || v[0].length() < 8) need.add(id);
            }
        }
        if (need.isEmpty()) {
            if (done != null) done.run();
            return;
        }
        NET.execute(new Runnable() {
            public void run() {
                boolean changed = false;
                for (int base = 0; base < need.size(); base += 30) {
                    int end = Math.min(need.size(), base + 30);
                    StringBuilder body = new StringBuilder();
                    body.append("itemcount=").append(end - base);
                    for (int i = base; i < end; i++) {
                        body.append("&publishedfileids%5B").append(i - base).append("%5D=")
                                .append(need.get(i));
                    }
                    String resp = post(API, body.toString());
                    if (resp == null) continue;
                    try {
                        JSONObject root = new JSONObject(resp);
                        JSONObject data = root.optJSONObject("response");
                        JSONArray arr = data == null ? null : data.optJSONArray("publishedfiledetails");
                        if (arr == null) continue;
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject o = arr.optJSONObject(i);
                            if (o == null) continue;
                            String id = o.optString("publishedfileid", "");
                            if (id.length() == 0) continue;
                            synchronized (META_MAP) {
                                META_MAP.put(id, new String[]{
                                        o.optString("preview_url", ""),
                                        String.valueOf(o.optLong("file_size", -1)),
                                        String.valueOf(o.optLong("time_updated", -1))});
                            }
                            changed = true;
                        }
                    } catch (Throwable ignore) {
                    }
                }
                if (changed) saveMeta(c);
                int hit = 0;
                synchronized (META_MAP) {
                    for (String id : ids) {
                        String[] v = META_MAP.get(id);
                        if (v != null && v[0] != null && v[0].length() > 8) hit++;
                    }
                }
                android.util.Log.i("AstraWsCover", "meta " + ids.size() + " 条，拿到封面 " + hit + " 条");
                if (done != null) done.run();
            }
        });
    }

    /** 取封面位图：内存 -> 磁盘 -> 网络。回调在子线程，调用方自己 post 回主线程。 */
    static void load(final Context c, final String id, final String url, final Callback cb) {
        Bitmap mem = MEM.get(id);
        if (mem != null) {
            cb.onBitmap(id, mem);
            return;
        }
        NET.execute(new Runnable() {
            public void run() {
                Bitmap bm = null;
                try {
                    File dir = new File(c.getFilesDir(), DIR);
                    File f = new File(dir, id + ".img");
                    byte[] raw = null;
                    if (f.isFile() && f.length() > 800) raw = readFile(f);
                    if (raw == null && url != null && url.length() > 8) {
                        raw = get(url);
                        if (raw != null && raw.length > 800) {
                            if (!dir.isDirectory()) dir.mkdirs();
                            FileOutputStream out = new FileOutputStream(f);
                            out.write(raw);
                            out.flush();
                            out.close();
                        }
                    }
                    if (raw != null) {
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inJustDecodeBounds = true;
                        BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
                        int scale = 1;
                        while (o.outWidth / (scale * 2) >= 240) scale *= 2;
                        BitmapFactory.Options o2 = new BitmapFactory.Options();
                        o2.inSampleSize = scale;
                        bm = BitmapFactory.decodeByteArray(raw, 0, raw.length, o2);
                    }
                } catch (Throwable ignore) {
                }
                if (bm != null) MEM.put(id, bm);
                cb.onBitmap(id, bm);
            }
        });
    }

    interface Callback {
        void onBitmap(String id, Bitmap bm);
    }

    // ------------------------------------------------------------------ 网络

    private static byte[] readFile(File f) {
        try {
            InputStream in = new java.io.FileInputStream(f);
            try {
                byte[] buf = new byte[(int) f.length()];
                int n = 0;
                while (n < buf.length) {
                    int r = in.read(buf, n, buf.length - n);
                    if (r <= 0) break;
                    n += r;
                }
                if (n != buf.length) {
                    byte[] cut = new byte[n];
                    System.arraycopy(buf, 0, cut, 0, n);
                    return cut;
                }
                return buf;
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] get(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("User-Agent", "AstraLauncher/2026");
            if (conn.getResponseCode() != 200) return null;
            InputStream in = conn.getInputStream();
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 6 * 1024 * 1024) break;
                bos.write(buf, 0, n);
            }
            in.close();
            return bos.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String post(String url, String body) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(15000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            conn.getOutputStream().write(body.getBytes("UTF-8"));
            if (conn.getResponseCode() != 200) return null;
            InputStream in = conn.getInputStream();
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void close(java.io.Closeable c) {
        try {
            if (c != null) c.close();
        } catch (Throwable ignore) {
        }
    }
}
