package com.local.waylith.port;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 手机端直连 Steam：GetPublishedFileDetails → 匿名 CM → GetManifestRequestCode →
 * 内容服务器 → manifest/chunk → 解压拼装 → 打包成 zip 交给启动器安装器。
 */
final class WsDirect {

    interface Sink {
        void log(String line);

        void progress(long done, long total);
    }

    static final class Result {
        boolean ok;
        String msg = "";
        String route = "";
        File zip;
    }

    private static final String API = "https://api.steampowered.com/";
    private static final int CONCURRENCY = 4;

    private WsDirect() {
    }

    static Result fetch(String idStr, File workDir, File chunkCache, Sink sink) {
        Result r = new Result();
        long id;
        try {
            id = Long.parseLong(idStr.trim());
        } catch (Throwable t) {
            r.msg = "工坊 ID 不是数字：" + idStr;
            return r;
        }
        try {
            sink.log("① 查询工坊条目 " + id + "（" + WsNet.proxyDesc() + "）");
            Details d = details(id);
            if (d == null) {
                r.msg = "拿不到条目信息（api.steampowered.com 不通，检查网络或代理）";
                return r;
            }
            if (d.fileUrl != null && d.fileUrl.length() > 0) {
                sink.log("② 该条目是直链文件，直接下载（" + fmt(d.fileSize) + "）");
                File z = new File(workDir, "ws_" + id + ".zip");
                httpDownloadTo(d.fileUrl, z, d.fileSize, sink);
                r.ok = true;
                r.zip = z;
                r.route = "直链";
                r.msg = "直链下载完成 " + fmt(z.length());
                return r;
            }
            if (d.hcontentFile == 0L || d.consumerAppId == 0) {
                r.msg = "条目没有可下载内容（可能是收藏/合集类型）";
                return r;
            }
            sink.log("② 条目为 UGC 清单：app=" + d.consumerAppId + " manifest=" + d.hcontentFile);

            // 2026-12-25 真机结论：只有 websocket(443) 通道能完成匿名登录，
            // 明文 TCP(ext*:27017) 一律 eresult=20 / 立即断开，只留作最后兜底。
            List<String> eps = new ArrayList<>();
            eps.addAll(WsCm.wsEndpoints(6));
            eps.addAll(WsCm.endpoints(4));
            sink.log("③ CM 候选 " + eps.size() + " 个，开始匿名登录");
            WsCm cm = new WsCm();
            if (!cm.connectAnon(eps, 12000, new WsCm.Log() {
                public void log(String s) {
                    sink.log(s);
                }
            })) {
                r.msg = "匿名 CM 登录失败：" + cm.lastError();
                cm.close();
                return r;
            }
            try {
                long code = 0;
                byte[] mfKey = null;
                try {
                    code = manifestRequestCode(cm, (int) d.consumerAppId, (int) d.consumerAppId, d.hcontentFile);
                    sink.log("④ 清单请求码 " + (code != 0 ? Long.toUnsignedString(code) : "无（免码）"));
                } catch (Throwable t) {
                    sink.log("④ 清单请求码失败（继续尝试无码下载）：" + t);
                }
                int depot = (int) d.consumerAppId;
                // 实测（2026-12-25）：GetServersForSteamPipe 在国区只回网易/天翼云的镜像域，
                // 这些镜像对全球 depot 一律 403；真正能出清单的是 SteamPipe 的 cache*.steamcontent.com，
                // 所以内置一份全球 CDN 名单打头，动态列表兜底。
                List<String> hosts = cdnHosts();
                for (String h : contentHosts(cm)) if (!hosts.contains(h)) hosts.add(h);
                sink.log("⑤ 内容服务器 " + hosts.size() + " 个");
                byte[] raw = fetchManifest(hosts, depot, d.hcontentFile, code, sink);
                byte[] plain = WsCrypto.unzipSingle(raw);
                WsManifest.Manifest mf = WsManifest.parse(plain);
                sink.log("⑥ 清单解析完成：文件 " + mf.files.size() + " 个，解压后 " + fmt(mf.cbDiskOriginal));
                if (mf.filenamesEncrypted) {
                    // 照搬参考实现的解法：先要 depot 解密密钥，再 base64→AES-ECB 解 IV→AES-CBC 解文件名
                    sink.log("⑥ 文件名已加密，取 depot 密钥还原");
                    byte[] dk = null;
                    try {
                        dk = cm.getDepotDecryptionKey((int) d.consumerAppId, depot, 20000);
                    } catch (Throwable t) {
                        sink.log("⑥ 取 depot 密钥失败：" + t.getMessage());
                        r.msg = "该清单文件名被加密，且匿名拿不到 depot 密钥：" + t.getMessage();
                        return r;
                    }
                    int fixed = 0;
                    for (WsManifest.Entry e : mf.files) {
                        try {
                            e.name = WsCrypto.decryptManifestName(e.name, dk);
                            fixed++;
                        } catch (Throwable ignore) {
                        }
                    }
                    sink.log("⑥ 文件名解密 " + fixed + "/" + mf.files.size() + " 个");
                    if (fixed == 0) {
                        r.msg = "文件名解密全部失败（密钥不匹配）";
                        return r;
                    }
                    // 加密 depot 的 chunk 同样是 AES-256-CBC 包着的，IV = 块 sha 前 16 字节
                    mfKey = dk;
                }
                if (mf.files.isEmpty()) {
                    sink.log("⑥ 清单里没有文件");
                    r.msg = "清单里没有文件";
                    return r;
                }
                File outDir = new File(workDir, "ws_" + id + "_files");
                deleteRec(outDir);
                outDir.mkdirs();
                downloadAndAssemble(mf, hosts, depot, outDir, chunkCache, mfKey, sink);
                File z = new File(workDir, "ws_" + id + ".zip");
                zipDir(outDir, z);
                r.ok = true;
                r.zip = z;
                r.route = "匿名 CM";
                r.msg = "直连下载完成 " + fmt(z.length()) + "（" + mf.files.size() + " 个文件）";
                return r;
            } finally {
                cm.close();
            }
        } catch (Throwable t) {
            r.msg = "直连失败：" + t;
            return r;
        }
    }

    // ---------- 条目信息 ----------

    static final class Details {
        long id;
        long hcontentFile;
        long consumerAppId;
        long fileSize;
        String title = "";
        String fileUrl = "";
    }

    static Details details(long id) {
        // 手机网络实测：api.steampowered.com 会间歇性整段超时（同一条请求 12s 超时 → 重试后 200），
        // 因此这里必须重试，不能一发失败就判定"拿不到条目信息"。
        String body = "itemcount=1&publishedfileids%5B0%5D=" + id;
        for (int round = 0; round < 5; round++) {
            try {
                String json = WsNet.postForm(API + "ISteamRemoteStorage/GetPublishedFileDetails/v1/", body, 18000);
                Details d = new Details();
                d.id = id;
                d.title = jstr(json, "title");
                d.fileUrl = jstr(json, "file_url");
                d.hcontentFile = jlong(json, "hcontent_file");
                d.consumerAppId = jlong(json, "consumer_app_id");
                d.fileSize = jlong(json, "file_size");
                if (d.consumerAppId == 0) d.consumerAppId = jlong(json, "creator_app_id");
                if (d.hcontentFile != 0 || d.fileUrl.length() > 0) return d;
            } catch (Throwable t) {
                // 继续重试
            }
            try {
                Thread.sleep(1200L * (round + 1));
            } catch (InterruptedException ignore) {
            }
        }
        return null;
    }

    private static String jstr(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return m.find() ? m.group(1) : "";
    }

    private static long jlong(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\"?(\\d+)").matcher(json);
        return m.find() ? Long.parseLong(m.group(1)) : 0L;
    }

    // ---------- CM 服务调用 ----------

    private static long manifestRequestCode(WsCm cm, int appId, int depotId, long manifestId) throws IOException {
        byte[] req = new WsProto.W()
                .u32(1, appId)
                .u32(2, depotId)
                .u64(3, manifestId)
                .str(4, "public")
                .toByteArray();
        byte[] resp = cm.callService("ContentServerDirectory.GetManifestRequestCode#1", req, 25000);
        WsProto.R r = new WsProto.R(resp);
        long code = 0;
        while (r.next()) {
            if (r.field() == 1) code = r.varint();
            else r.skip();
        }
        return code;
    }

    private static final String[] CDN_PREFIX = {
            "cache1-hkg1", "cache2-hkg1", "cache3-hkg1",
            "cache1-sgp1", "cache1-tyo3", "cache1-sea1",
            "cache1-fra1", "cache1-lhr1", "cache1-lax1", "cache1-ord1", "cache1-atl3"
    };

    /** SteamPipe 全球 CDN 节点（*.steamcontent.com），已实测这些域能出 manifest/chunk。 */
    private static List<String> cdnHosts() {
        List<String> out = new ArrayList<>();
        for (String p : CDN_PREFIX) out.add(p + ".steamcontent.com");
        return out;
    }

    private static List<String> contentHosts(WsCm cm) {
        List<String> hosts = new ArrayList<>();
        try {
            byte[] body = cm.callService("ContentServerDirectory.GetServersForSteamPipe#1",
                    new WsProto.W().u32(1, 0).u32(2, 20).toByteArray(), 20000);
            WsProto.R r = new WsProto.R(body);
            while (r.next()) {
                if (r.field() != 1) {
                    r.skip();
                    continue;
                }
                byte[] info = r.bytes();
                WsProto.R ir = new WsProto.R(info);
                String host = null, vhost = null;
                while (ir.next()) {
                    // CContentServerDirectory_ServerInfo: 6=host 7=vhost
                    if (ir.field() == 6) host = ir.str();
                    else if (ir.field() == 7) vhost = ir.str();
                    else ir.skip();
                }
                if (host != null && host.length() > 0 && !hosts.contains(host)) hosts.add(host);
                // https 下 CDN 认 SNI，用 vhost 当域名更稳
                if (vhost != null && vhost.length() > 3 && !hosts.contains(vhost)) hosts.add(vhost);
            }
        } catch (Throwable ignore) {
        }
        if (hosts.isEmpty()) {
            try {
                byte[] j = WsNet.get(API + "IContentServerDirectoryService/GetServersForSteamPipe/v1/?cell_id=0&max_servers=20",
                        null, 15000, true);
                if (j != null) {
                    Matcher m = Pattern.compile("\"host\"\\s*:\\s*\"([^\"]+)\"").matcher(new String(j, StandardCharsets.UTF_8));
                    while (m.find()) hosts.add(m.group(1));
                }
            } catch (Throwable ignore) {
            }
        }
        if (hosts.isEmpty()) {
            hosts.add("st.dl.eccdnx.com");
            hosts.add("st.dl.bscstorage.net");
            hosts.add("cdn.steamcontent.com");
        }
        return hosts;
    }

    // ---------- manifest / chunk ----------

    /** 清单取成功的那台 CDN，chunk 阶段优先复用，避免在十几台主机上一个一个超时。 */
    private static volatile String lastGoodHost = "";

    private static byte[] fetchManifest(List<String> hosts, int depot, long gid, long code, Sink sink) throws IOException {
        IOException last = null;
        // 请求码是 uint64，必须按无符号十进制拼进 URL（负数会 404）
        String cs = code != 0 ? Long.toUnsignedString(code) : null;
        for (String h : hosts) {
            String base = "depot/" + depot + "/manifest/" + gid + "/5";
            String[] variants = cs != null ? new String[]{base + "/" + cs, base} : new String[]{base, base + "/0"};
            for (String v : variants) {
                // 镜像源在线就先走我们自己的服务器（带磁盘缓存，比手机直连快一个数量级）
                if (WsMirror.usable()) {
                    try {
                        byte[] m = WsNet.get(WsMirror.url(h, v), null, 30000, true);
                        if (m != null && m.length > 0) {
                            lastGoodHost = h;
                            if (sink != null) sink.log("⑥ 清单取自 镜像 " + h);
                            return m;
                        }
                    } catch (IOException e) {
                        if (sink != null) sink.log("  × 镜像 " + h + " " + e.getMessage());
                    }
                }
                for (String scheme : new String[]{"https://", "http://"}) {
                    try {
                        byte[] raw = WsNet.get(scheme + h + "/" + v, null, 30000, false);
                        if (raw != null && raw.length > 0) {
                            lastGoodHost = h;
                            if (sink != null) sink.log("⑥ 清单取自 " + scheme + h);
                            return raw;
                        }
                    } catch (IOException e) {
                        last = e;
                        if (sink != null) sink.log("  × " + scheme + h + " " + e.getMessage());
                    }
                }
            }
        }
        throw last != null ? last : new IOException("没有可用的内容服务器");
    }

    private static void downloadAndAssemble(WsManifest.Manifest mf, List<String> hosts, int depot,
                                            File outDir, File cacheDir, byte[] depotKey, Sink sink) throws IOException {
        Map<String, WsManifest.Chunk> uniq = new LinkedHashMap<>();
        for (WsManifest.Entry e : mf.files) {
            for (WsManifest.Chunk c : e.chunks) {
                String k = c.shaHex();
                if (!uniq.containsKey(k)) uniq.put(k, c);
            }
        }
        long total = 0;
        for (WsManifest.Chunk c : uniq.values()) total += Math.max(c.cbOriginal, c.cbCompressed);
        // 清单成功的那台优先，且整体只留前 3 台，避免每块都串行超时十几台
        List<String> use = new ArrayList<>();
        if (lastGoodHost.length() > 0) use.add(lastGoodHost);
        for (String h : hosts) {
            if (!use.contains(h)) use.add(h);
            if (use.size() >= 3) break;
        }
        hosts = use;
        final List<String> cdnHosts = use;
        sink.log("⑦ 需要下载块 " + uniq.size() + " 个，共 " + fmt(total) + "，CDN " + cdnHosts.get(0));
        cacheDir.mkdirs();

        final AtomicLong done = new AtomicLong();
        final AtomicInteger fail = new AtomicInteger();
        final AtomicLong lastTick = new AtomicLong();
        final long totalFinal = total;
        ExecutorService pool = Executors.newFixedThreadPool(CONCURRENCY);
        List<Future<?>> futures = new ArrayList<>();
        for (Map.Entry<String, WsManifest.Chunk> en : uniq.entrySet()) {
            final String sha = en.getKey();
            final WsManifest.Chunk c = en.getValue();
            futures.add(pool.submit(new Callable<Void>() {
                @Override
                public Void call() {
                    File f = new File(cacheDir, sha);
                    if (f.isFile() && f.length() == c.cbOriginal) {
                        done.addAndGet(Math.max(c.cbOriginal, c.cbCompressed));
                        return null;
                    }
                    byte[] data = null;
                    IOException err = null;
                    for (int round = 0; round < 2 && data == null; round++) {
                        for (String h : cdnHosts) {
                            if (data != null) break;
                            if (WsMirror.usable()) {
                                try {
                                    byte[] raw = WsNet.get(WsMirror.url(h, "depot/" + depot + "/chunk/" + sha),
                                            null, 20000, true);
                                    if (raw != null && raw.length > 0) {
                                        if (depotKey != null) raw = WsCrypto.decryptChunk(raw, depotKey, sha);
                                        byte[] d2 = WsCrypto.decompressChunk(raw, c.cbOriginal);
                                        if (c.cbOriginal <= 0 || d2.length == c.cbOriginal) data = d2;
                                    }
                                } catch (Throwable t) {
                                    err = t instanceof IOException ? (IOException) t : new IOException(t);
                                }
                            }
                            for (String scheme : new String[]{"https://", "http://"}) {
                                if (data != null) break;
                                try {
                                    byte[] raw = WsNet.get(scheme + h + "/depot/" + depot + "/chunk/" + sha, null, 20000, false);
                                    if (raw == null || raw.length == 0) continue;
                                    if (depotKey != null) raw = WsCrypto.decryptChunk(raw, depotKey, sha);
                                    data = WsCrypto.decompressChunk(raw, c.cbOriginal);
                                    if (c.cbOriginal > 0 && data.length != c.cbOriginal) {
                                        // 长度不符，换下个服务器再试
                                        data = null;
                                        continue;
                                    }
                                    break;
                                } catch (Throwable t) {
                                    err = t instanceof IOException ? (IOException) t : new IOException(t);
                                }
                            }
                            if (data != null) break;
                        }
                        if (data == null) {
                            try {
                                Thread.sleep(400L * (round + 1));
                            } catch (InterruptedException ignore) {
                            }
                        }
                    }
                    if (data == null) {
                        fail.incrementAndGet();
                        if (err != null) sink.log("块 " + sha.substring(0, Math.min(8, sha.length())) + " 失败：" + err.getMessage());
                        return null;
                    }
                    try {
                        FileOutputStream o = new FileOutputStream(f);
                        o.write(data);
                        o.close();
                    } catch (IOException e) {
                        fail.incrementAndGet();
                    }
                    long d = done.addAndGet(Math.max(c.cbOriginal, c.cbCompressed));
                    long now = System.currentTimeMillis();
                    if (now - lastTick.get() > 300) {
                        lastTick.set(now);
                        sink.progress(d, totalFinal);
                    }
                    return null;
                }
            }));
        }
        pool.shutdown();
        for (Future<?> f : futures) {
            try {
                f.get();
            } catch (Throwable ignore) {
            }
        }
        sink.progress(totalFinal, totalFinal);
        if (fail.get() > 0) sink.log("⚠ " + fail.get() + " 个块下载失败");

        sink.log("⑧ 拼装文件");
        for (WsManifest.Entry e : mf.files) {
            String name = e.name.replace('\\', '/');
            if (name.startsWith("/")) name = name.substring(1);
            if (name.contains("..")) continue;
            if (e.linkTarget != null && e.linkTarget.length() > 0) continue;
            File tf = new File(outDir, name);
            File parent = tf.getParentFile();
            if (parent != null) parent.mkdirs();
            if (e.chunks.isEmpty()) {
                if (e.size == 0) tf.createNewFile();
                continue;
            }
            RandomAccessFile raf = new RandomAccessFile(tf, "rw");
            try {
                raf.setLength(Math.max(e.size, 0));
                for (WsManifest.Chunk c : e.chunks) {
                    File cf = new File(cacheDir, c.shaHex());
                    if (!cf.isFile()) continue;
                    byte[] data = readAll(cf);
                    raf.seek(c.offset);
                    raf.write(data);
                }
            } finally {
                raf.close();
            }
        }
    }

    private static byte[] readAll(File f) throws IOException {
        long len = f.length();
        if (len > Integer.MAX_VALUE) throw new IOException("块过大");
        byte[] b = new byte[(int) len];
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        try {
            int off = 0;
            while (off < b.length) {
                int n = in.read(b, off, b.length - off);
                if (n < 0) break;
                off += n;
            }
        } finally {
            in.close();
        }
        return b;
    }

    private static void zipDir(File dir, File out) throws IOException {
        ZipOutputStream z = new ZipOutputStream(new java.io.BufferedOutputStream(new FileOutputStream(out)));
        try {
            File[] kids = dir.listFiles();
            if (kids == null) return;
            List<File> stack = new ArrayList<>();
            for (File k : kids) stack.add(k);
            while (!stack.isEmpty()) {
                File f = stack.remove(stack.size() - 1);
                if (f.isDirectory()) {
                    File[] sub = f.listFiles();
                    if (sub != null) for (File s : sub) stack.add(s);
                } else {
                    String rel = dir.toURI().relativize(f.toURI()).getPath();
                    ZipEntry e = new ZipEntry(rel);
                    e.setTime(f.lastModified());
                    z.putNextEntry(e);
                    java.io.FileInputStream in = new java.io.FileInputStream(f);
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) z.write(buf, 0, n);
                    in.close();
                    z.closeEntry();
                }
            }
        } finally {
            z.close();
        }
    }

    private static void httpDownloadTo(String url, File out, long expect, Sink sink) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection(WsNet.javaProxy());
        try {
            c.setConnectTimeout(20000);
            c.setReadTimeout(60000);
            c.setRequestProperty("User-Agent", WsNet.UA);
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            InputStream in = c.getInputStream();
            FileOutputStream o = new FileOutputStream(out);
            byte[] buf = new byte[65536];
            long done = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
                done += n;
                sink.progress(done, expect > 0 ? expect : done);
            }
            o.close();
            in.close();
        } finally {
            c.disconnect();
        }
    }

    static void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRec(k);
        }
        f.delete();
    }

    static String fmt(long n) {
        if (n < 1024) return n + " B";
        double kb = n / 1024.0;
        if (kb < 1024) return String.format("%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format("%.1f MB", mb);
        return String.format("%.2f GB", mb / 1024.0);
    }

    /** 连通性自检：逐个环节打点，供 UI「测直连」按钮使用。 */
    static String probe(Sink sink) {
        StringBuilder sb = new StringBuilder();
        long t0 = System.currentTimeMillis();
        String apiNote = "不通";
        Details d = null;
        try {
            d = details(2009463077L);
            if (d != null && d.title != null && d.title.length() > 0) {
                apiNote = "通 " + (System.currentTimeMillis() - t0) + "ms（" + d.title + " / app " + d.consumerAppId + "）";
            } else {
                apiNote = "返回空（网络可能被拦，或条目不可见）";
            }
        } catch (Throwable t) {
            apiNote = "不通 " + t;
        }
        sb.append("Steam WebAPI: ").append(apiNote).append('\n');
        // 官方 JavaSteam 走的也是 websocket 通道：先按 websockets 列表逐节点试，再退回明文 TCP
        List<String> eps = new ArrayList<>(WsCm.wsEndpoints(6));
        for (String ep : WsCm.endpoints(2)) {
            eps.add("tcp://" + ep);
        }
        sb.append("CM 候选: ").append(eps.size()).append(" 个");
        if (!eps.isEmpty()) sb.append("（首个 ").append(eps.get(0)).append("）");
        sb.append('\n');
        WsCm cm = new WsCm();
        long t1 = System.currentTimeMillis();
        final StringBuilder trace = new StringBuilder();
        boolean ok = cm.connectAnon(eps, 10000, new WsCm.Log() {
            public void log(String s) {
                trace.append("    · ").append(s).append('\n');
                sink.log(s);
            }
        });
        if (trace.length() > 0) sb.append(trace);
        if (ok) {
            sb.append("匿名 CM: 登录成功 ").append(System.currentTimeMillis() - t1)
                    .append("ms @").append(cm.endpoint()).append('\n');
            // 再往前一步：真去要一次清单授权码，验证服务调用通道
            try {
                long code = manifestRequestCode(cm, 294100, 294100,
                        d != null && d.hcontentFile != 0L ? d.hcontentFile : 2123993332821278711L);
                sb.append("清单授权码: ").append(code > 0 ? "拿到 " + code : "空（该条目可能免码）");
            } catch (Throwable t) {
                sb.append("清单授权码: 失败 ").append(t);
            }
            sb.append('\n');
        } else {
            sb.append("匿名 CM: 失败\n").append(cm.lastError());
        }
        cm.close();
        return sb.toString();
    }
}
