package com.local.waylith.port;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * 工坊索引：随包内置（assets/ws_index.txt.gz），镜像在线时可整份热更新到 filesDir。
 *
 * 一行一条： id|名称|packageId|适配版本
 * 搜索纯本地，57889 条约 0.1 秒出结果，不依赖 steamcommunity（国区被墙）。
 */
final class WsIndex {

    static final String ASSET = "ws_index.txt.gz";
    static final String CACHE = "ws_index.txt.gz";

    static final class Row {
        String id, name, pkg, vers;

        boolean zh() {
            return name.contains("简中") || name.contains("繁中") || name.contains("中文")
                    || name.contains("汉化") || name.contains("漢化");
        }

        boolean has(String v) {
            return vers != null && vers.contains(v);
        }
    }

    private static final List<Row> rows = new ArrayList<Row>();
    private static volatile boolean loaded;
    private static volatile String source = "内置";

    private WsIndex() {
    }

    static boolean loaded() {
        return loaded;
    }

    static String source() {
        return source;
    }

    static int size() {
        return rows.size();
    }

    /** 缓存里更新的那份优先，没有再读 assets。 */
    static synchronized void load(Context c) {
        if (loaded) return;
        File cache = new File(c.getFilesDir(), CACHE);
        if (cache.isFile() && cache.length() > 100000 && read(cache)) {
            source = "镜像缓存";
            loaded = true;
            return;
        }
        try {
            InputStream in = c.getAssets().open(ASSET);
            boolean ok = parse(new GZIPInputStream(new BufferedInputStream(in, 1 << 16)));
            source = "内置";
            loaded = ok;
        } catch (Throwable t) {
            loaded = false;
        }
    }

    private static boolean read(File f) {
        try {
            return parse(new GZIPInputStream(new BufferedInputStream(new FileInputStream(f), 1 << 16)));
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean parse(InputStream in) {
        BufferedReader r = null;
        List<Row> tmp = new ArrayList<Row>(64000);
        try {
            r = new BufferedReader(new InputStreamReader(in, "UTF-8"), 1 << 16);
            String line;
            while ((line = r.readLine()) != null) {
                int a = line.indexOf('|');
                if (a <= 0) continue;
                int b = line.indexOf('|', a + 1);
                if (b < 0) continue;
                int d = line.indexOf('|', b + 1);
                Row row = new Row();
                row.id = line.substring(0, a);
                row.name = line.substring(a + 1, b);
                row.pkg = d < 0 ? line.substring(b + 1) : line.substring(b + 1, d);
                row.vers = d < 0 ? "" : line.substring(d + 1);
                tmp.add(row);
            }
        } catch (Throwable t) {
            return false;
        } finally {
            try {
                if (r != null) r.close();
            } catch (Throwable ignore) {
            }
        }
        if (tmp.size() < 100) return false;
        synchronized (rows) {
            rows.clear();
            rows.addAll(tmp);
        }
        return true;
    }

    /** 关键词搜索；空串 = 全部。最多返回 limit 条。 */
    static List<Row> search(String q, boolean onlyZh, String ver, int limit) {
        String key = q == null ? "" : q.trim().toLowerCase(java.util.Locale.US);
        boolean hasVer = ver != null && ver.length() > 0;
        List<Row> hit = new ArrayList<Row>();
        List<Row> prefix = new ArrayList<Row>();
        List<Row> snapshot;
        synchronized (rows) {
            snapshot = new ArrayList<Row>(rows);
        }
        for (Row r : snapshot) {
            if (onlyZh && !r.zh()) continue;
            if (hasVer && !r.has(ver)) continue;
            if (key.length() == 0) {
                if (hit.size() >= limit) break;
                hit.add(r);
                continue;
            }
            String n = r.name.toLowerCase(java.util.Locale.US);
            if (n.startsWith(key)) {
                if (prefix.size() < limit) prefix.add(r);
            } else if (n.contains(key) || r.id.equals(key)) {
                if (hit.size() < limit) hit.add(r);
            }
            if (hit.size() >= limit && prefix.size() >= limit) break;
        }
        List<Row> out = new ArrayList<Row>(prefix);
        for (Row r : hit) {
            if (out.size() >= limit) break;
            out.add(r);
        }
        if (out.isEmpty() && key.length() >= 6) {
            Row r = byId(key);
            if (r != null) out.add(r);
        }
        return out;
    }

    static Row byId(String id) {
        synchronized (rows) {
            for (Row r : rows) {
                if (r.id.equals(id)) return r;
            }
        }
        return null;
    }

    /** 镜像下来的整份索引热替换，成功返回 true。 */
    static boolean install(Context c, byte[] gz) {
        if (gz == null || gz.length < 100000) return false;
        File f = new File(c.getFilesDir(), CACHE);
        File tmp = new File(c.getFilesDir(), CACHE + ".tmp");
        try {
            java.io.FileOutputStream out = new java.io.FileOutputStream(tmp);
            out.write(gz);
            out.flush();
            out.close();
            if (!read(tmp)) {
                tmp.delete();
                return false;
            }
            if (f.exists()) f.delete();
            tmp.renameTo(f);
            source = "镜像缓存";
            loaded = true;
            return true;
        } catch (Throwable t) {
            tmp.delete();
            return false;
        }
    }
}
