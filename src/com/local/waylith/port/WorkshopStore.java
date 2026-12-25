package com.local.waylith.port;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 8.2 · 创意工坊数据层（手机端直装）
 *
 * 三件事：
 *   1) 查条目：Steam 官方元数据接口（无需 key）→ 工坊页面抓取 → GitHub 工坊索引；
 *   2) 拿包：索引直链 / Steam file_url / 自定义下载通道模板，逐条回退；
 *   3) 装包：解压进 game/Mods，写 PublishedFileId.txt，补 ModsConfig。
 *
 * 说明（写进 UI 里，不糊弄玩家）：手机上没有 steamcmd，Steam 的内容 CDN 需要登录凭据，
 * 所以 GetPublishedFileDetails 返回的 file_url 大多数是空的。能稳定下载的前提是
 * 「GitHub 工坊索引」或「自己的下载通道」里登记了直链，这一点在页面上明说。
 */
final class WorkshopStore {

    static final int ST_UNKNOWN = 0, ST_INSTALLED = 1, ST_QUEUE = 2, ST_DOWN = 3,
            ST_DONE = 4, ST_FAIL = 5;

    static final String PREF = "astra_hub";
    static final String K_INDEX = "ws_index";
    static final String K_DL = "ws_dl_tpl";
    static final String K_PROXY = "ws_proxy";
    static final String K_REPO = "update_repo";

    static final String DEF_INDEX =
            "https://raw.githubusercontent.com/shitaitai/astra-launcher/main/workshop/index.json";
    static final String DEF_DL_TPL = "";
    static final String DEF_REPO = "shitaitai/astra-launcher";

    static final class Item {
        String id = "";
        String title = "";
        String thumbUrl = "";
        String note = "";
        long size = -1;
        long updated = -1;
        int st = ST_UNKNOWN;
        float prog = 0f;
        String err;
        final List<String> urls = new ArrayList<String>();

        String caption() {
            StringBuilder sb = new StringBuilder();
            sb.append(id);
            if (size > 0) sb.append("  ·  ").append(HubUi.fmtSize(size));
            if (updated > 0) sb.append("  ·  ").append(
                    new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)
                            .format(new java.util.Date(updated * 1000L)));
            if (note != null && note.length() > 0) sb.append("  ·  ").append(note);
            return sb.toString();
        }
    }

    interface Sink {
        /** 数据变了，主线程回调，界面重绘。 */
        void onChange();
        /** 一行状态字。 */
        void onStatus(String s);
    }

    private final Context app;
    private final Sink sink;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Map<String, Bitmap> thumbs = new HashMap<String, Bitmap>();
    private final Set<String> installedIds = new HashSet<String>();
    private final Map<String, File> installedDirs = new HashMap<String, File>();
    private volatile boolean stopped;

    WorkshopStore(Context c, Sink s) {
        this.app = c.getApplicationContext();
        this.sink = s;
    }

    void shutdown() {
        stopped = true;
        io.shutdownNow();
    }

    SharedPreferences prefs() {
        return app.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    String indexUrl() {
        String v = prefs().getString(K_INDEX, DEF_INDEX);
        return v == null || v.trim().length() == 0 ? DEF_INDEX : v.trim();
    }

    String dlTemplate() {
        String v = prefs().getString(K_DL, DEF_DL_TPL);
        return v == null ? "" : v.trim();
    }

    String proxy() {
        String v = prefs().getString(K_PROXY, "");
        return v == null ? "" : v.trim();
    }

    String repo() {
        String v = prefs().getString(K_REPO, DEF_REPO);
        return v == null || v.trim().length() == 0 ? DEF_REPO : v.trim();
    }

    // ================================================================= 本地

    static File ext(Context c) {
        File f = c.getExternalFilesDir(null);
        return f != null ? f : c.getFilesDir();
    }

    File modsDir() {
        return new File(ext(app), "game/Mods");
    }

    static File configFile(Context c) {
        return new File(ext(c),
                "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml");
    }

    File cacheDir() {
        File d = new File(app.getCacheDir(), "astra_ws");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    void scanLocal() {
        io.execute(new Runnable() {
            public void run() {
                File mods = modsDir();
                File[] ds = mods.listFiles();
                installedIds.clear();
                installedDirs.clear();
                if (ds != null) {
                    for (File d : ds) {
                        if (d == null || !d.isDirectory()) continue;
                        String id = publishedIdOf(d);
                        if (id == null && d.getName().matches("\\d{6,}")) id = d.getName();
                        if (id != null) {
                            installedIds.add(id);
                            installedDirs.put(id, d);
                        }
                    }
                }
                sink.onStatus("本地已装 " + installedIds.size() + " 个工坊模组");
                sink.onChange();
            }
        });
    }

    boolean isInstalled(String id) {
        return id != null && installedIds.contains(id);
    }

    int installedCount() { return installedIds.size(); }

    private static String publishedIdOf(File dir) {
        File f = new File(dir, "About/PublishedFileId.txt");
        if (!f.isFile()) return null;
        String s = readText(f, 64);
        if (s == null) return null;
        s = s.trim();
        return s.matches("\\d{6,}") ? s : null;
    }

    private static String readText(File f, int max) {
        try {
            java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "r");
            try {
                int n = (int) Math.min(max, r.length());
                byte[] b = new byte[n];
                r.readFully(b);
                return new String(b, "UTF-8");
            } finally {
                r.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    // ================================================================= 查询

    /** 输入：关键词 / 工坊链接 / 纯 id（可多行）。 */
    void search(final String raw) {
        io.execute(new Runnable() {
            public void run() {
                try {
                    LinkedHashSet<String> ids = parseIds(raw);
                    if (!ids.isEmpty()) {
                        sink.onStatus("按 id 查 " + ids.size() + " 条…");
                        sink.onChange();
                        details(ids);
                        return;
                    }
                    String q = raw == null ? "" : raw.trim();
                    if (q.length() == 0) { sink.onStatus("先输关键词或粘工坊链接"); return; }
                    sink.onStatus("搜索「" + q + "」…");
                    List<Item> found = searchSteam(q);
                    if (found.isEmpty()) found = searchIndex(q);
                    if (found.isEmpty()) {
                        sink.onStatus("没搜到。Steam 页面/索引都没结果，可直接粘工坊链接或 id");
                        sink.onChange();
                        return;
                    }
                    LinkedHashSet<String> got = new LinkedHashSet<String>();
                    for (Item it : found) got.add(it.id);
                    details(got);
                } catch (Throwable t) {
                    sink.onStatus("搜索失败：" + shortErr(t));
                }
            }
        });
    }

    private final List<Item> last = Collections.synchronizedList(new ArrayList<Item>());

    List<Item> items() { return last; }

    private void publish(List<Item> list) {
        last.clear();
        last.addAll(list);
        sink.onChange();
    }

    static LinkedHashSet<String> parseIds(String raw) {
        LinkedHashSet<String> set = new LinkedHashSet<String>();
        if (raw == null) return set;
        Matcher m = Pattern.compile("[?&]id=(\\d{6,})").matcher(raw);
        while (m.find()) set.add(m.group(1));
        Matcher m2 = Pattern.compile("(?m)^\\s*(\\d{6,})\\s*$").matcher(raw);
        while (m2.find()) set.add(m2.group(1));
        if (set.isEmpty() && raw.trim().matches("\\d{6,}")) set.add(raw.trim());
        return set;
    }

    /** 工坊搜索页抓取（不需要 key，但需要能连 steamcommunity）。 */
    private List<Item> searchSteam(String q) {
        List<Item> out = new ArrayList<Item>();
        String url;
        try {
            url = "https://steamcommunity.com/workshop/browse/?appid=294100"
                    + "&browsesort=textsearch&section=readytouseitems&searchtext="
                    + URLEncoder.encode(q, "UTF-8");
        } catch (Throwable t) {
            return out;
        }
        String html = get(url, 12000);
        if (html == null) return out;
        Matcher m = Pattern.compile(
                "sharedfiles/filedetails/\\?id=(\\d{6,})[^>]*>\\s*(?:<[^>]+>\\s*)*?([^<]{1,120})<")
                .matcher(html);
        Set<String> seen = new HashSet<String>();
        while (m.find() && out.size() < 40) {
            String id = m.group(1);
            if (!seen.add(id)) continue;
            Item it = new Item();
            it.id = id;
            it.title = unescape(m.group(2)).trim();
            out.add(it);
        }
        if (out.isEmpty()) {
            Matcher m2 = Pattern.compile("sharedfiles/filedetails/\\?id=(\\d{6,})").matcher(html);
            while (m2.find() && out.size() < 40) {
                String id = m2.group(1);
                if (!seen.add(id)) continue;
                Item it = new Item();
                it.id = id;
                out.add(it);
            }
        }
        if (!out.isEmpty()) sink.onStatus("工坊页面找到 " + out.size() + " 条，补详情…");
        return out;
    }

    /** GitHub 工坊索引：{ items:[{id,title,url,size,updated,thumb}] } */
    private List<Item> searchIndex(String q) {
        List<Item> out = new ArrayList<Item>();
        String js = get(indexUrl(), 12000);
        if (js == null) return out;
        try {
            JSONObject root = new JSONObject(js);
            JSONArray arr = root.optJSONArray("items");
            if (arr == null) return out;
            String ql = q.toLowerCase(Locale.US);
            for (int i = 0; i < arr.length() && out.size() < 60; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Item it = new Item();
                it.id = o.optString("id", "");
                it.title = o.optString("title", "");
                it.thumbUrl = o.optString("thumb", "");
                it.size = o.optLong("size", -1);
                it.updated = o.optLong("updated", -1);
                JSONArray urls = o.optJSONArray("urls");
                if (urls != null) for (int j = 0; j < urls.length(); j++) it.urls.add(urls.optString(j));
                String u1 = o.optString("url", "");
                if (u1.length() > 0) it.urls.add(0, u1);
                if (it.id.length() == 0) continue;
                if (ql.length() > 0
                        && !it.title.toLowerCase(Locale.US).contains(ql)
                        && !it.id.contains(ql)) continue;
                out.add(it);
            }
            if (!out.isEmpty()) sink.onStatus("索引命中 " + out.size() + " 条");
        } catch (Throwable t) {
            sink.onStatus("索引解析失败：" + shortErr(t));
        }
        return out;
    }

    /** 用官方元数据接口补标题/体积/更新时间/缩略图，并把索引里的直链合并进来。 */
    void details(final Set<String> ids) {
        io.execute(new Runnable() {
            public void run() {
                List<Item> out = new ArrayList<Item>();
                Map<String, Item> indexed = indexMap();
                List<String> all = new ArrayList<String>(ids);
                for (String id : all) {
                    Item it = new Item();
                    it.id = id;
                    Item ix = indexed.get(id);
                    if (ix != null) {
                        it.title = ix.title;
                        it.thumbUrl = ix.thumbUrl;
                        it.size = ix.size;
                        it.updated = ix.updated;
                        it.urls.addAll(ix.urls);
                        it.note = "索引";
                    }
                    out.add(it);
                }
                fillSteamMeta(out);
                for (Item it : out) {
                    if (isInstalled(it.id)) it.st = ST_INSTALLED;
                    else if (it.st != ST_INSTALLED) it.st = ST_UNKNOWN;
                }
                publish(out);
                int miss = 0;
                for (Item it : out) if (it.st != ST_INSTALLED) miss++;
                sink.onStatus("共 " + out.size() + " 条 · 未装 " + miss + " · 可下载 "
                        + countDownloadable(out));
            }
        });
    }

    private int countDownloadable(List<Item> list) {
        int n = 0;
        String tpl = dlTemplate();
        for (Item it : list) if (!it.urls.isEmpty() || tpl.length() > 0) n++;
        return n;
    }

    private Map<String, Item> indexMap() {
        Map<String, Item> map = new LinkedHashMap<String, Item>();
        String js = get(indexUrl(), 12000);
        if (js == null) return map;
        try {
            JSONObject root = new JSONObject(js);
            JSONArray arr = root.optJSONArray("items");
            if (arr == null) return map;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Item it = new Item();
                it.id = o.optString("id", "");
                if (it.id.length() == 0) continue;
                it.title = o.optString("title", "");
                it.thumbUrl = o.optString("thumb", "");
                it.size = o.optLong("size", -1);
                it.updated = o.optLong("updated", -1);
                JSONArray urls = o.optJSONArray("urls");
                if (urls != null) for (int j = 0; j < urls.length(); j++) it.urls.add(urls.optString(j));
                String u1 = o.optString("url", "");
                if (u1.length() > 0) it.urls.add(0, u1);
                map.put(it.id, it);
            }
        } catch (Throwable ignore) {
        }
        return map;
    }

    /** 官方接口一次最多 100 条。 */
    private void fillSteamMeta(List<Item> list) {
        final String api = "https://api.steampowered.com/ISteamRemoteStorage/GetPublishedFileDetails/v1/";
        for (int base = 0; base < list.size(); base += 60) {
            int end = Math.min(list.size(), base + 60);
            StringBuilder body = new StringBuilder();
            body.append("itemcount=").append(end - base);
            for (int i = base; i < end; i++) {
                body.append("&publishedfileids%5B").append(i - base).append("%5D=")
                        .append(list.get(i).id);
            }
            String resp = post(api, body.toString(), 12000);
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
                    Item it = find(list, id);
                    if (it == null) continue;
                    String t = o.optString("title", "");
                    if (t.length() > 0) it.title = t;
                    long sz = o.optLong("file_size", -1);
                    if (sz > 0) it.size = sz;
                    long up = o.optLong("time_updated", -1);
                    if (up > 0) it.updated = up;
                    String th = o.optString("preview_url", "");
                    if (th.length() > 0 && it.thumbUrl.length() == 0) it.thumbUrl = th;
                    String fu = o.optString("file_url", "");
                    if (fu.length() > 0) it.urls.add(fu);
                    String hcontent = o.optString("hcontent_file", "");
                    if (hcontent.length() > 0 && hcontent.matches("\\d+")) it.note = "CDN";
                    if (it.title.length() == 0) it.err = "Steam 未返回标题（条目可能已下架）";
                }
            } catch (Throwable ignore) {
            }
        }
    }

    private static Item find(List<Item> l, String id) {
        for (Item it : l) if (it.id.equals(id)) return it;
        return null;
    }

    /** 本地 zip（玩家从网盘/群里下的包）直接装。 */
    void installLocal(final File zip, final String idHint, final String title) {
        io.execute(new Runnable() {
            public void run() {
                Item it = new Item();
                it.id = idHint != null && idHint.matches("\\d{6,}") ? idHint
                        : String.valueOf(System.currentTimeMillis() / 1000L);
                it.title = title == null ? zip.getName() : title;
                it.st = ST_DOWN;
                sink.onStatus("正在安装本地包 " + zip.getName() + "…");
                sink.onChange();
                String msg = install(zip, it);
                if (msg == null) {
                    it.st = ST_DONE;
                    installedIds.add(it.id);
                    sink.onStatus("本地包已装好 → game/Mods/" + it.id + "_…");
                } else {
                    it.st = ST_FAIL;
                    it.err = msg;
                    sink.onStatus("本地包装不上：" + msg);
                }
                sink.onChange();
            }
        });
    }

    // ================================================================= 下载

    void download(final Item it) {
        if (it == null) return;
        if (isInstalled(it.id) && it.st == ST_INSTALLED) {
            sink.onStatus("已经装过了：" + it.title);
            return;
        }
        it.st = ST_QUEUE;
        it.err = null;
        it.prog = 0f;
        sink.onChange();
        io.execute(new Runnable() {
            public void run() {
                File tmp = new File(cacheDir(), it.id + ".zip");
                List<String> cands = candidates(it);
                if (cands.isEmpty()) {
                    it.st = ST_FAIL;
                    it.err = "没有可用下载通道";
                    sink.onStatus("下载失败：" + it.id + " 没有直链，见下方说明");
                    sink.onChange();
                    return;
                }
                String err = "";
                for (String url : cands) {
                    if (stopped) return;
                    it.st = ST_DOWN;
                    it.prog = 0f;
                    sink.onStatus("下载 " + it.id + " ← " + host(url));
                    sink.onChange();
                    if (fetch(url, tmp, it)) {
                        sink.onStatus("解压安装 " + it.id + "…");
                        sink.onChange();
                        String msg = install(tmp, it);
                        if (msg == null) {
                            it.st = ST_DONE;
                            it.prog = 1f;
                            installedIds.add(it.id);
                            sink.onStatus("已安装 " + it.title + " → game/Mods");
                        } else {
                            it.st = ST_FAIL;
                            it.err = msg;
                            err = msg;
                            sink.onStatus("安装失败：" + msg);
                        }
                        sink.onChange();
                        if (it.st == ST_DONE) {
                            tmp.delete();
                            return;
                        }
                    } else {
                        err = "下载中断";
                    }
                    tmp.delete();
                }
                it.st = ST_FAIL;
                it.err = err.length() > 0 ? err : "全部通道失败";
                sink.onChange();
            }
        });
    }

    private List<String> candidates(Item it) {
        List<String> out = new ArrayList<String>();
        for (String u : it.urls) if (u != null && u.startsWith("http")) out.add(u);
        String tpl = dlTemplate();
        if (tpl.length() > 0 && tpl.contains("{id}")) out.add(tpl.replace("{id}", it.id));
        String px = proxy();
        if (px.length() > 0) {
            List<String> more = new ArrayList<String>();
            for (String u : out) {
                try { more.add(px + URLEncoder.encode(u, "UTF-8")); } catch (Throwable ignore) { }
            }
            out.addAll(more);
        }
        return out;
    }

    private boolean fetch(String url, File dst, Item it) {
        HttpURLConnection c = null;
        InputStream in = null;
        OutputStream out = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "*/*");
            int code = c.getResponseCode();
            if (code != 200) return false;
            long total = c.getContentLength();
            in = c.getInputStream();
            out = new FileOutputStream(dst);
            byte[] buf = new byte[64 * 1024];
            long got = 0;
            int n;
            long lastPost = 0;
            while ((n = in.read(buf)) > 0) {
                if (stopped) return false;
                out.write(buf, 0, n);
                got += n;
                if (total > 0) it.prog = (float) got / total;
                else it.prog = Math.min(0.95f, got / (float) (60L * 1024 * 1024));
                long now = System.currentTimeMillis();
                if (now - lastPost > 220) {
                    lastPost = now;
                    sink.onChange();
                }
            }
            out.flush();
            return got > 1024;
        } catch (Throwable t) {
            return false;
        } finally {
            close(in);
            close(out);
            if (c != null) c.disconnect();
        }
    }

    // ================================================================= 安装

    /**
     * 解压到 game/Mods，返回 null 表示成功，否则返回中文失败原因。
     * 包内可能存在一层总目录（xxx/About/…），这里自动剥掉。
     */
    String install(File zip, Item it) {
        File mods = modsDir();
        if (!mods.isDirectory() && !mods.mkdirs()) return "建不了 game/Mods";
        File stage = new File(mods, ".staging_" + it.id);
        deleteTree(stage);
        if (!stage.mkdirs()) return "建不了暂存目录";

        ZipFile zf = null;
        try {
            try {
                zf = PackZipRepair.openSmart(zip);
            } catch (Throwable t) {
                return "包打不开：" + shortErr(t);
            }
            String strip = commonRoot(zf);
            Enumeration<? extends ZipEntry> en = zf.entries();
            int files = 0;
            byte[] buf = new byte[64 * 1024];
            while (en.hasMoreElements()) {
                if (stopped) return "已取消";
                ZipEntry e = en.nextElement();
                String name = e.getName();
                if (name == null) continue;
                name = name.replace('\\', '/');
                if (strip != null && name.startsWith(strip)) name = name.substring(strip.length());
                if (name.length() == 0 || name.endsWith("/")) continue;
                if (name.contains("..")) continue;
                if (name.startsWith("__MACOSX/") || name.endsWith(".DS_Store")) continue;
                File f = new File(stage, name);
                if (!f.getCanonicalPath().startsWith(stage.getCanonicalPath())) continue;
                File p = f.getParentFile();
                if (p != null && !p.isDirectory() && !p.mkdirs()) continue;
                InputStream in = zf.getInputStream(e);
                OutputStream out = new FileOutputStream(f);
                try {
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    out.flush();
                } finally {
                    close(in);
                    close(out);
                }
                files++;
            }
            zf.close();
            zf = null;
            if (files == 0) { deleteTree(stage); return "包里没有文件"; }

            // 兜底：有些包再套一层
            File about = new File(stage, "About/About.xml");
            if (!about.isFile()) {
                File[] kids = stage.listFiles();
                if (kids != null && kids.length == 1 && kids[0].isDirectory()
                        && new File(kids[0], "About/About.xml").isFile()) {
                    File inner = kids[0];
                    File tmp = new File(stage.getParentFile(), ".inner_" + it.id);
                    deleteTree(tmp);
                    if (inner.renameTo(tmp)) {
                        deleteTree(stage);
                        tmp.renameTo(stage);
                        about = new File(stage, "About/About.xml");
                    }
                }
            }
            if (!about.isFile()) {
                deleteTree(stage);
                return "不是 RimWorld 模组（缺 About/About.xml）";
            }

            // 写 PublishedFileId（保留包内已有的）
            File pid = new File(stage, "About/PublishedFileId.txt");
            if (!pid.isFile()) writeText(pid, it.id);

            // 落位：同 id 旧目录先备份再替换
            File target = new File(mods, safeName(it.id, it.title));
            File old = installedDirs.get(it.id);
            if (old != null && old.exists() && !old.equals(target)) {
                deleteTree(old);
            }
            if (target.exists()) {
                File bak = new File(mods, ".bak_" + it.id);
                deleteTree(bak);
                target.renameTo(bak);
            }
            if (!stage.renameTo(target)) {
                // 跨卷/占用：退回复制
                if (!copyTree(stage, target)) {
                    deleteTree(stage);
                    return "落位失败（目录被占用？）";
                }
                deleteTree(stage);
            }
            installedDirs.put(it.id, target);

            String pkg = packageIdOf(new File(target, "About/About.xml"));
            if (pkg != null) enableInConfig(pkg);
            return null;
        } catch (Throwable t) {
            deleteTree(stage);
            return shortErr(t);
        } finally {
            if (zf != null) try { zf.close(); } catch (Throwable ignore) { }
        }
    }

    /** 包内是否有一层公共根（且根下就是 About）→ 返回 "root/"；否则 null。 */
    private static String commonRoot(ZipFile zf) {
        String root = null;
        Enumeration<? extends ZipEntry> en = zf.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            String n = e.getName().replace('\\', '/');
            if (n.length() == 0 || n.endsWith("/")) continue;
            int slash = n.indexOf('/');
            if (slash <= 0) return null;                 // 顶层就有文件 → 不剥
            String first = n.substring(0, slash + 1);
            if (root == null) root = first;
            else if (!root.equals(first)) return null;   // 多个顶层目录 → 不剥
        }
        if (root == null) return null;
        // 只有根下存在 About/ 才剥
        return zf.getEntry(root + "About/About.xml") != null ? root : null;
    }

    /** 给外部（合并进来的下载器收货口）用：目录命名规则一致。 */
    static String safeDirName(String id, String title) {
        return safeName(id, title);
    }

    /** 给外部用：按 packageId 在 ModsConfig 里启用。 */
    static void enablePackage(Context c, String pkg) {
        if (pkg == null || pkg.length() == 0) return;
        try {
            new WorkshopStore(c, new Sink() {
                public void onChange() { }

                public void onStatus(String s) { }
            }).enableInConfig(pkg);
        } catch (Throwable ignore) {
        }
    }

    private static String safeName(String id, String title) {
        String t = title == null ? "" : title.trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < t.length() && sb.length() < 46; i++) {
            char c = t.charAt(i);
            if (Character.isLetterOrDigit(c) || c > 0x2E80) sb.append(c);
            else if (c == ' ' || c == '-' || c == '_') sb.append('_');
        }
        String s = sb.toString();
        if (s.length() == 0) s = "mod";
        return id + "_" + s;
    }

    static String packageIdOf(File aboutXml) {
        if (aboutXml == null || !aboutXml.isFile()) return null;
        String s = readAll(aboutXml);
        if (s == null) return null;
        Matcher m = Pattern.compile("<packageId>\\s*([^<]+?)\\s*</packageId>", Pattern.CASE_INSENSITIVE)
                .matcher(s);
        return m.find() ? m.group(1) : null;
    }

    /** 在 ModsConfig 里启用（追加到 activeMods 末尾，不动玩家已有顺序）。 */
    void enableInConfig(String packageId) {
        try {
            File cfg = configFile(app);
            if (cfg == null || !cfg.isFile()) return;
            String xml = readAll(cfg);
            if (xml == null) return;
            // 大小写不敏感查重：游戏自己回写时会全小写，只按原样比对会插出第二个同 id，
            // 之后打开游戏里的「模组」页会抛 An item with the same key has already been added。
            if (xml.toLowerCase().contains("<li>" + packageId.toLowerCase() + "</li>")) return;
            int idx = xml.lastIndexOf("</activeMods>");
            if (idx < 0) return;
            String out = xml.substring(0, idx) + "  <li>" + packageId + "</li>\n  "
                    + xml.substring(idx);
            writeText(cfg, out);
        } catch (Throwable ignore) {
        }
    }

    /** 已装模组的工坊 id → 它的 packageId（排序里用的是 packageId）。 */
    String pkgOfWorkshopId(String id) {
        File d = installedDirs.get(id);
        if (d == null) return null;
        return packageIdOf(new File(d, "About/About.xml"));
    }

    /** 把 pkg 的 &lt;li&gt; 挪到 beforePkg 之前：前置必须排在依赖它的模组前面加载。 */
    void placeBefore(String pkg, String beforePkg) {
        if (pkg == null || beforePkg == null || pkg.equalsIgnoreCase(beforePkg)) return;
        try {
            File cfg = configFile(app);
            if (cfg == null || !cfg.isFile()) return;
            String xml = readAll(cfg);
            if (xml == null) return;
            String a = "<li>" + pkg + "</li>";
            String b = "<li>" + beforePkg + "</li>";
            int ia = xml.indexOf(a), ib = xml.indexOf(b);
            if (ia < 0 || ib < 0 || ia < ib) return;
            String n1 = xml.substring(0, ia) + xml.substring(ia + a.length());
            int ib2 = n1.indexOf(b);
            if (ib2 < 0) return;
            String n2 = n1.substring(0, ib2) + a + "\n    " + n1.substring(ib2);
            writeText(cfg, n2);
        } catch (Throwable ignore) {
        }
    }

    // ================================================================= 缩略图

    Bitmap thumbOf(Item it) {
        if (it == null || it.thumbUrl.length() == 0) return null;
        Bitmap b = thumbs.get(it.id);
        if (b != null) return b;
        if (thumbTried.contains(it.id)) return null;
        thumbTried.add(it.id);
        final String id = it.id;
        final String url = it.thumbUrl;
        io.execute(new Runnable() {
            public void run() {
                Bitmap bm = null;
                try {
                    String px = proxy();
                    String u = px.length() > 0 ? px + URLEncoder.encode(url, "UTF-8") : url;
                    byte[] data = readBytes(u, 12000, 3 * 1024 * 1024);
                    if (data != null) {
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inJustDecodeBounds = true;
                        BitmapFactory.decodeByteArray(data, 0, data.length, o);
                        int s = 1;
                        while (o.outWidth / s > 320) s *= 2;
                        o.inJustDecodeBounds = false;
                        o.inSampleSize = s;
                        bm = BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    }
                } catch (Throwable ignore) {
                }
                if (bm != null) {
                    thumbs.put(id, bm);
                    sink.onChange();
                }
            }
        });
        return null;
    }

    private final Set<String> thumbTried = new HashSet<String>();

    // ================================================================= HTTP

    static final String UA =
            "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) AstraHub/8.2";

    String get(String url, int timeout) {
        HttpURLConnection c = null;
        try {
            String px = proxy();
            String u = (px.length() > 0 && !url.contains("/api.steampowered.com/"))
                    ? px + URLEncoder.encode(url, "UTF-8") : url;
            c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(timeout);
            c.setReadTimeout(timeout);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "text/html,application/json,*/*");
            if (c.getResponseCode() != 200) return null;
            return readAll(c.getInputStream());
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private String post(String url, String body, int timeout) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(timeout);
            c.setReadTimeout(timeout);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            byte[] b = body.getBytes("UTF-8");
            c.setFixedLengthStreamingMode(b.length);
            OutputStream o = c.getOutputStream();
            o.write(b);
            o.flush();
            o.close();
            if (c.getResponseCode() != 200) return null;
            return readAll(c.getInputStream());
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static byte[] readBytes(String url, int timeout, int max) {
        HttpURLConnection c = null;
        InputStream in = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(timeout);
            c.setReadTimeout(timeout);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", UA);
            if (c.getResponseCode() != 200) return null;
            in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > max) break;
            }
            return bo.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            close(in);
            if (c != null) c.disconnect();
        }
    }

    static String readAll(InputStream in) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"), 8192);
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[8192];
        int n;
        while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
        return sb.toString();
    }

    static String readAll(File f) {
        try {
            InputStream in = new java.io.FileInputStream(f);
            try { return readAll(in); } finally { in.close(); }
        } catch (Throwable t) {
            return null;
        }
    }

    static void writeText(File f, String s) {
        try {
            File p = f.getParentFile();
            if (p != null) p.mkdirs();
            FileOutputStream o = new FileOutputStream(f);
            try {
                o.write(s.getBytes("UTF-8"));
                o.flush();
            } finally {
                o.close();
            }
        } catch (Throwable ignore) {
        }
    }

    static void close(java.io.Closeable c) {
        if (c != null) try { c.close(); } catch (Throwable ignore) { }
    }

    static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        try { f.delete(); } catch (Throwable ignore) { }
    }

    static boolean copyTree(File src, File dst) {
        try {
            if (src.isDirectory()) {
                if (!dst.exists() && !dst.mkdirs()) return false;
                File[] kids = src.listFiles();
                if (kids != null) for (File k : kids) {
                    if (!copyTree(k, new File(dst, k.getName()))) return false;
                }
                return true;
            }
            InputStream in = new java.io.FileInputStream(src);
            try {
                OutputStream o = new FileOutputStream(dst);
                try {
                    byte[] b = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(b)) > 0) o.write(b, 0, n);
                    o.flush();
                } finally { o.close(); }
            } finally { in.close(); }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static String host(String url) {
        try {
            return new URL(url).getHost();
        } catch (Throwable t) {
            return "?";
        }
    }

    static String shortErr(Throwable t) {
        if (t == null) return "未知";
        String m = t.getMessage();
        if (m == null) m = t.getClass().getSimpleName();
        return m.length() > 90 ? m.substring(0, 90) + "…" : m;
    }

    static String unescape(String s) {
        return s.replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").trim();
    }

    /** 桌面/下载目录里的工坊 zip（玩家从别处拷进来的）也扫一遍，给「安装本地包」用。 */
    static File findLocalZip() {
        File d = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        return d != null && d.isDirectory() ? d : null;
    }
}
