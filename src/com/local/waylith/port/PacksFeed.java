package com.local.waylith.port;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * 整合包资源源（shitaiai/zogos-packs 的 packs.json）。
 * 三条线路轮着试，谁先通就用谁，全挂返回 null。
 * 字段名沿用资源表原有拼写，别改，改了老源就解析不出来。
 */
public final class PacksFeed {

    public static final String[] SOURCES = {
            "https://raw.githubusercontent.com/shitaitai/zogos-packs/main/packs.json",
            "https://ghproxy.net/https://raw.githubusercontent.com/shitaitai/zogos-packs/main/packs.json",
            "https://cdn.jsdelivr.net/gh/shitaitai/zogos-packs@main/packs.json"
    };

    public static final class Pack {
        public String name = "";
        public String version = "";
        public String mods = "";
        public String size = "";
        public String quark = "";
        public String xunlei = "";
        public String desc = "";
        /** 封面图地址（资源表里的 Cover）；空串表示这张卡没图，用占位渐变。 */
        public String cover = "";
    }

    private PacksFeed() {
    }

    public static List<Pack> fetch(File cache, StringBuilder info) {
        for (int i = 0; i < SOURCES.length; i++) {
            try {
                String body = get(SOURCES[i]);
                if (body == null || body.length() < 2) throw new IllegalStateException("空响应");
                List<Pack> out = parse(body, info, i);
                if (cache != null) write(cache, body);
                return out;
            } catch (Throwable t) {
                if (info != null) {
                    info.append("源 ").append(i + 1).append(" 失败：").append(t).append('\n');
                }
            }
        }
        return null;
    }

    /** 上次拉成功的资源表，进页面先拿它垫着，别让用户盯空屏。 */
    public static List<Pack> loadCache(File cache) {
        try {
            if (cache == null || !cache.isFile() || cache.length() < 2) return null;
            java.io.InputStream in = new java.io.FileInputStream(cache);
            String body;
            try {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] b = new byte[16 * 1024];
                int n;
                while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                body = bo.toString("UTF-8");
            } finally {
                WorkshopStore.close(in);
            }
            List<Pack> out = parse(body, null, 0);
            return out == null || out.isEmpty() ? null : out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void write(File cache, String body) {
        try {
            java.io.OutputStream out = new java.io.FileOutputStream(cache);
            try {
                out.write(body.getBytes("UTF-8"));
                out.flush();
            } finally {
                WorkshopStore.close(out);
            }
        } catch (Throwable ignore) {
        }
    }

    private static List<Pack> parse(String body, StringBuilder info, int srcIdx) throws Exception {
        JSONArray arr = new JSONArray(body);
        List<Pack> out = new ArrayList<Pack>();
        for (int k = 0; k < arr.length(); k++) {
            JSONObject o = arr.getJSONObject(k);
            Pack p = new Pack();
            p.name = opt(o, "Name");
            p.version = opt(o, "GameVersion");
            p.mods = opt(o, "ModCount");
            p.size = opt(o, "ZipSize");
            p.quark = opt(o, "QuarkUrl");
            p.xunlei = opt(o, "XunleiUrl");
            p.desc = opt(o, "Description");
            p.cover = opt(o, "Cover");
            out.add(p);
        }
        if (info != null) {
            info.append("资源表加载成功（源 ").append(srcIdx + 1).append("），共 ")
                    .append(out.size()).append(" 个整合包");
        }
        return out;
    }

    private static String opt(JSONObject o, String k) {
        try {
            String v = o.optString(k, "");
            return v == null ? "" : v;
        } catch (Throwable t) {
            return "";
        }
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(7000);
            c.setRequestProperty("User-Agent", "Astra-Launcher");
            c.setRequestProperty("Accept", "application/json");
            c.setInstanceFollowRedirects(true);
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code);
            InputStream in = c.getInputStream();
            try {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] b = new byte[16 * 1024];
                int n;
                while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                return bo.toString("UTF-8");
            } finally {
                WorkshopStore.close(in);
            }
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
