package com.local.waylith.port;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;

/**
 * 9.5 · 服务器模组库。
 *
 * 中转站加了一条只读的 /api/mods：作者把 zip 丢进 relay/mods/，手机端就能列出来、点一下下到
 * game/Mods。走的是同一条樱花隧道，所以自签证书的信任已经在 Net.open 里处理好了。
 */
final class ModFeed {

    static final class Item {
        String id;
        String name;
        String ver;
        String author;
        String url;
        long size;
        String note;
    }

    interface Cb {
        void pct(int p);
    }

    private ModFeed() {}

    static String base(Context c) {
        String hub = AstraFeedback.hub(c);
        while (hub.endsWith("/")) hub = hub.substring(0, hub.length() - 1);
        return hub;
    }

    static boolean ready(Context c) {
        return base(c).length() > 0;
    }

    /** 拉列表；连不上抛异常，让界面说话 */
    static List<Item> list(Context c) throws Exception {
        String hub = base(c);
        if (hub.length() == 0) throw new Exception("还没配置中转站地址");
        String js = get(hub + "/api/mods");
        JSONObject o = new JSONObject(js);
        if (!o.optBoolean("ok", false)) throw new Exception(o.optString("error", "服务器拒绝了"));
        JSONArray arr = o.optJSONArray("items");
        List<Item> out = new ArrayList<Item>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject r = arr.optJSONObject(i);
            if (r == null) continue;
            Item it = new Item();
            it.id = r.optString("id", "");
            it.name = r.optString("name", it.id);
            it.ver = r.optString("ver", "");
            it.author = r.optString("author", "");
            it.url = r.optString("url", "");
            it.size = r.optLong("size", 0);
            it.note = r.optString("note", "");
            if (it.url.length() == 0) it.url = "/api/mods/file/" + it.id;
            out.add(it);
        }
        return out;
    }

    /** 本地 Mods 里已经有同名目录就是装过了（只用来决定按钮文案，不拦下载） */
    static boolean downloaded(Context c, Item it) {
        File mods = new File(c.getExternalFilesDir(null), "game/Mods");
        File[] all = mods.listFiles();
        if (all == null) return false;
        String want = it.name == null ? "" : it.name.trim();
        for (File f : all) {
            if (!f.isDirectory()) continue;
            if (f.getName().equalsIgnoreCase(want)) return true;
            if (new File(f, "About/About.xml").isFile()) {
                String n = readName(new File(f, "About/About.xml"));
                if (n != null && n.equalsIgnoreCase(want)) return true;
            }
        }
        return false;
    }

    private static String readName(File about) {
        try {
            byte[] b = new byte[(int) Math.min(about.length(), 64 * 1024)];
            java.io.FileInputStream in = new java.io.FileInputStream(about);
            try { in.read(b); } finally { in.close(); }
            String s = new String(b, "UTF-8");
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("<name>([^<]*)</name>", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(s);
            return m.find() ? m.group(1).trim() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 流式落盘，边下边报进度 */
    static File download(Context c, Item it, File dst, Cb cb) throws Exception {
        String hub = base(c);
        String url = it.url.startsWith("http") ? it.url : hub + it.url;
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            conn = Net.open(url);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", WorkshopStore.UA);
            int code = conn.getResponseCode();
            if (code != 200) throw new Exception("HTTP " + code);
            long total = conn.getContentLength();
            in = conn.getInputStream();
            File p = dst.getParentFile();
            if (p != null && !p.isDirectory()) p.mkdirs();
            OutputStream o = new BufferedOutputStream(new FileOutputStream(dst), 256 * 1024);
            long got = 0;
            int last = -1;
            try {
                byte[] buf = new byte[128 * 1024];
                int r;
                while ((r = in.read(buf)) > 0) {
                    o.write(buf, 0, r);
                    got += r;
                    if (total > 0 && cb != null) {
                        int pct = (int) (got * 100 / total);
                        if (pct != last) { last = pct; cb.pct(pct); }
                    }
                }
            } finally {
                o.close();
            }
            if (got <= 0) throw new Exception("下到 0 字节");
            return dst;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignore) {}
            if (conn != null) conn.disconnect();
        }
    }

    private static String get(String url) throws Exception {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            conn = Net.open(url);
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", WorkshopStore.UA);
            int code = conn.getResponseCode();
            if (code != 200) throw new Exception("HTTP " + code);
            in = conn.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > 1024 * 1024) throw new Exception("返回太大");
            }
            return new String(bo.toByteArray(), "UTF-8");
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignore) {}
            if (conn != null) conn.disconnect();
        }
    }
}