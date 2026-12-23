package com.local.waylith.port;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 11.2 · 整合包图标。
 *
 * 版本选择要像 PCL 那样一行一个图标，可整合包本身（解压后的目录）里并没有统一的美术资源，
 * 所以按「名字找图」：本地注册表 packs_registry.json 里的包名，去资源表 packs_cache.json
 * 的 27 个条目里做字符二元组相似度匹配（Dice 系数），命中就用那条的 Cover 去 CoverCache 拉图。
 *
 * 三层缓存：内存 → astra_icons/&lt;id&gt;.png（拉到就落盘，离线也有图）→ 网络。
 * 都对不上（比如导入的包还叫 pack）就返回 null，界面退回蓝白渐变，不会留空。
 */
final class PackIcons {

    interface Cb {
        void onIcon(String id, Bitmap b);
    }

    static final class Pack {
        String id = "";
        String title = "";
        String tag = "";
        String status = "";
        int mods = -1;
        int enabled = -1;
        long bytes = 0;
    }

    private static final java.util.HashMap<String, Bitmap> MEM =
            new java.util.HashMap<String, Bitmap>();
    private static final java.util.HashSet<String> BUSY =
            new java.util.HashSet<String>();
    private static final java.util.HashMap<String, List<Cb>> WAIT =
            new java.util.HashMap<String, List<Cb>>();
    private static final android.os.Handler MAIN =
            new android.os.Handler(android.os.Looper.getMainLooper());

    private PackIcons() {}

    static File root(Context c) {
        File e = c.getExternalFilesDir(null);
        File base = e != null ? e : c.getFilesDir();
        return base;
    }

    static File dir(Context c) {
        File d = new File(root(c), "astra_icons");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    // ------------------------------------------------------------- 本地包列表

    /** 读启动器自己维护的注册表；读不到就退回单条「内置整合包」。 */
    static List<Pack> packs(Context c) {
        List<Pack> out = new ArrayList<Pack>();
        File f = new File(root(c), "packs_registry.json");
        String body = null;
        if (f.isFile() && f.length() > 2) {
            InputStream in = null;
            try {
                in = new java.io.FileInputStream(f);
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[16 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                body = bo.toString("UTF-8");
            } catch (Throwable ignore) {
            } finally {
                try { if (in != null) in.close(); } catch (Throwable ignore) {}
            }
        }
        if (body != null) {
            try {
                JSONArray arr = new JSONArray(body);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    Pack p = new Pack();
                    p.id = o.optString("id", "");
                    p.title = o.optString("title", "");
                    p.tag = o.optString("tag", "");
                    p.status = o.optString("status", "");
                    p.mods = o.optInt("mods", -1);
                    p.enabled = o.optInt("enabled", -1);
                    p.bytes = o.optLong("bytes", 0);
                    if (p.id.length() == 0) p.id = "pack" + i;
                    if (p.title.length() == 0) p.title = p.id;
                    out.add(p);
                }
            } catch (Throwable ignore) {
            }
        }
        if (out.isEmpty()) {
            Pack p = new Pack();
            p.id = "builtin";
            p.title = "内置整合包";
            p.tag = "内置包";
            out.add(p);
        }
        return out;
    }

    static Pack current(Context c, List<Pack> list) {
        String id = "";
        try {
            id = c.getSharedPreferences(OrderBook.PREF, Context.MODE_PRIVATE)
                    .getString("pack_id", "");
        } catch (Throwable ignore) {}
        for (Pack p : list) if (p.id.equals(id)) return p;
        return list.isEmpty() ? null : list.get(0);
    }

    // ------------------------------------------------------------- 取图标

    /** 同步拿内存 / 磁盘里的图；都没有返回 null。 */
    static Bitmap peek(Context c, String id) {
        if (id == null || id.length() == 0) return null;
        synchronized (MEM) {
            Bitmap b = MEM.get(id);
            if (b != null) return b;
        }
        Bitmap b = readDisk(c, id);
        if (b != null) {
            synchronized (MEM) { MEM.put(id, b); }
        }
        return b;
    }

    /** 没有就后台补一张（先磁盘后网络），拿到回调主线程；同一张图多个界面在等也能都收到。 */
    static void ensure(final Context c, final Pack p, final Cb cb) {
        if (p == null) return;
        Bitmap have = peek(c, p.id);
        if (have != null) {
            if (cb != null) cb.onIcon(p.id, have);
            return;
        }
        synchronized (BUSY) {
            if (BUSY.contains(p.id)) {
                if (cb != null) {
                    List<Cb> q = WAIT.get(p.id);
                    if (q == null) {
                        q = new ArrayList<Cb>();
                        WAIT.put(p.id, q);
                    }
                    q.add(cb);
                }
                return;
            }
            BUSY.add(p.id);
        }
        final Context app = c.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                try {
                    String url = bestUrl(app, p.title);
                    if (url == null) return;
                    CoverCache.get(app, url, new CoverCache.Cb() {
                        public void onCover(String u) {
                            final Bitmap b = CoverCache.get(app, u, null);
                            if (b == null) return;
                            save(app, p.id, b);
                            synchronized (MEM) { MEM.put(p.id, b); }
                            deliver(p, cb, b);
                        }
                    });
                } catch (Throwable ignore) {
                } finally {
                    synchronized (BUSY) { BUSY.remove(p.id); }
                }
            }
        }, "pack-icon").start();
    }

    /** 主线程回调：自己的那次 + 排队等同一张图的界面。 */
    private static void deliver(final Pack p, Cb first, final Bitmap b) {
        final List<Cb> q = new ArrayList<Cb>();
        if (first != null) q.add(first);
        synchronized (BUSY) {
            List<Cb> wait = WAIT.remove(p.id);
            if (wait != null) q.addAll(wait);
        }
        if (q.isEmpty()) return;
        MAIN.post(new Runnable() {
            public void run() {
                for (Cb cb : q) {
                    try {
                        cb.onIcon(p.id, b);
                    } catch (Throwable ignore) {}
                }
            }
        });
    }

    /** 后台把所有包的图标补齐（顺带提前落盘，之后版本选择是秒开）。 */
    static void warm(final Context c) {
        new Thread(new Runnable() {
            public void run() {
                List<Pack> list = packs(c);
                for (Pack p : list) {
                    if (peek(c, p.id) != null) continue;
                    ensure(c, p, null);
                    try { Thread.sleep(260); } catch (Throwable ignore) {}
                }
            }
        }, "pack-icon-warm").start();
    }

    // ------------------------------------------------------------- 名字找图

    /** 本地包名 → 资源表里最像的那条的 Cover；都不像就 null。 */
    static String bestUrl(Context c, String title) {
        if (title == null || title.length() == 0) return null;
        List<PacksFeed.Pack> feed = PacksFeed.loadCache(new File(root(c), "packs_cache.json"));
        if (feed == null || feed.isEmpty()) return null;
        PacksFeed.Pack best = null;
        double bestScore = 0;
        for (PacksFeed.Pack f : feed) {
            if (f.cover == null || f.cover.length() < 8) continue;
            double s = dice(title, f.name);
            if (s > bestScore) {
                bestScore = s;
                best = f;
            }
        }
        if (best == null || bestScore < 0.30) return null;
        return best.cover;
    }

    /** 字符二元组 Dice 系数：中文错字、版本后缀这类差异也能对上。 */
    static double dice(String a, String b) {
        String na = norm(a), nb = norm(b);
        if (na.length() == 0 || nb.length() == 0) return 0;
        if (na.equals(nb)) return 1.0;
        java.util.HashMap<String, Integer> ga = grams(na);
        java.util.HashMap<String, Integer> gb = grams(nb);
        int inter = 0;
        for (java.util.Map.Entry<String, Integer> e : ga.entrySet()) {
            Integer v = gb.get(e.getKey());
            if (v != null) inter += Math.min(e.getValue().intValue(), v.intValue());
        }
        int ta = 0;
        for (Integer v : ga.values()) ta += v.intValue();
        int tb = 0;
        for (Integer v : gb.values()) tb += v.intValue();
        if (ta + tb == 0) return 0;
        return 2.0 * inter / (ta + tb);
    }

    private static String norm(String s) {
        if (s == null) return "";
        String l = s.toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(l.length());
        for (int i = 0; i < l.length(); i++) {
            char ch = l.charAt(i);
            if (Character.isLetterOrDigit(ch)) b.append(ch);
        }
        return b.toString();
    }

    private static java.util.HashMap<String, Integer> grams(String s) {
        java.util.HashMap<String, Integer> h = new java.util.HashMap<String, Integer>();
        if (s.length() == 1) {
            h.put(s, 1);
            return h;
        }
        for (int i = 0; i + 1 < s.length(); i++) {
            String g = s.substring(i, i + 2);
            Integer v = h.get(g);
            h.put(g, v == null ? 1 : v.intValue() + 1);
        }
        return h;
    }

    // ------------------------------------------------------------- 落盘

    private static Bitmap readDisk(Context c, String id) {
        try {
            File f = new File(dir(c), safe(id) + ".png");
            if (!f.isFile() || f.length() < 512) return null;
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), probe);
            int big = Math.max(probe.outWidth, probe.outHeight);
            int sample = 1;
            while (big / sample > 700) sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void save(Context c, String id, Bitmap b) {
        FileOutputStream out = null;
        try {
            File f = new File(dir(c), safe(id) + ".png");
            out = new FileOutputStream(f);
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
            out.flush();
        } catch (Throwable ignore) {
        } finally {
            WorkshopStore.close(out);
        }
    }

    private static String safe(String id) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < id.length(); i++) {
            char ch = id.charAt(i);
            b.append(Character.isLetterOrDigit(ch) || ch == '-' || ch == '_' ? ch : '_');
        }
        return b.toString();
    }
}
