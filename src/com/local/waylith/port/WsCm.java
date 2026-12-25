package com.local.waylith.port;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/** 匿名 Steam CM 会话（wss://{endpoint}/cmsocket/）：通道加密 + Hello + 匿名 Logon + 服务调用。 */
final class WsCm implements Closeable {

    static final int EMSG_MULTI = 1;
    static final int EMSG_SERVICE_RESP = 147;
    static final int EMSG_SERVICE_CALL = 151;
    static final int EMSG_ENCRYPT_REQUEST = 1303;
    static final int EMSG_ENCRYPT_RESPONSE = 1304;
    static final int EMSG_ENCRYPT_RESULT = 1305;
    static final int EMSG_LOGON_RESP = 751;
    static final int EMSG_LOGGED_OFF = 757;
    static final int EMSG_HELLO = 9805;
    static final int EMSG_LOGON = 5514;
    static final int EMSG_NONAUTH = 9804;
    static final int EMSG_HEARTBEAT = 703;
    // 参考实现里是 -0x7fffeac2 = 0x153E|0x80000000，即 ClientGetDepotDecryptionKey=5438 / 响应 5439
    static final int EMSG_DEPOT_KEY = 5438;
    static final int EMSG_DEPOT_KEY_RESP = 5439;
    static final int PROTO_VERSION = 65581;
    static final long ANON_STEAMID = 117093590311632896L; // SteamID(0,0,Public,AnonUser) = (1<<56)|(10<<52)

    interface Log {
        void log(String line);
    }

    private WsSock ws;
    private WsTcp tcp;
    private Thread reader;
    private volatile boolean open;
    private volatile boolean encrypted;
    private volatile boolean handshakeSeen;
    private volatile boolean helloSent;
    private volatile byte[] sessionKey;
    private volatile boolean loggedOn;
    private volatile int logonResult = -1;
    private volatile long sessionId;
    private volatile long steamId = ANON_STEAMID;
    private volatile String lastError = "";
    private volatile String readerErr = "";
    private volatile String endpoint = "";
    private final AtomicLong jobSeq = new AtomicLong(1);
    private final Map<Long, Slot> pending = new ConcurrentHashMap<>();
    private Log log;

    private static final class Slot {
        int emsg = -1;
        byte[] body;
        boolean done;

        synchronized void put(int e, byte[] b) {
            if (done) return;
            emsg = e;
            body = b;
            done = true;
            notifyAll();
        }

        synchronized byte[] await(long timeoutMs) throws IOException {
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (!done) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) throw new IOException("服务调用超时");
                try {
                    wait(left);
                } catch (InterruptedException e) {
                    throw new IOException("interrupted");
                }
            }
            return body;
        }
    }

    String lastError() {
        return lastError;
    }

    int logonResult() {
        return logonResult;
    }

    boolean loggedOn() {
        return loggedOn;
    }

    String endpoint() {
        return endpoint;
    }

    /** 连接并匿名登录；成功返回 true。 */
    boolean connectAnon(List<String> endpoints, int connectTimeoutMs, Log lg) {
        this.log = lg;
        StringBuilder fails = new StringBuilder();
        for (String raw : endpoints) {
            readerErr = "";
            String ep = raw;
            boolean useWss = true;
            if (ep.startsWith("tcp://")) {
                useWss = false;
                ep = ep.substring(6);
            } else if (ep.startsWith("wss://")) {
                ep = ep.substring(6);
            }
            String host = ep;
            int port = 443;
            int idx = ep.lastIndexOf(':');
            if (idx > 0) {
                host = ep.substring(0, idx);
                try {
                    port = Integer.parseInt(ep.substring(idx + 1));
                } catch (Throwable t) {
                    port = 443;
                }
            }
            try {
                endpoint = ep;
                if (useWss) {
                    WsSock c = new WsSock();
                    // 读超时给足：下载大模组时 CM 通道可能几分钟没流量，短超时会被读线程判死
                    c.connect(host, port, "/cmsocket/", connectTimeoutMs, 300000);
                    ws = c;
                } else {
                    WsTcp t = new WsTcp();
                    t.connect(host, port, connectTimeoutMs, 300000);
                    tcp = t;
                }
                open = true;
                logonResult = -1;
                loggedOn = false;
                encrypted = false;
                handshakeSeen = false;
                reader = new Thread(new Runnable() {
                    public void run() {
                        readLoop();
                    }
                }, "ws-cm-reader");
                reader.setDaemon(true);
                reader.start();
                // 保活：下载大模组时 CM 可能几分钟没有业务流量，不心跳会被服务端踢掉
                Thread hb = new Thread(new Runnable() {
                    public void run() {
                        while (open) {
                            try {
                                Thread.sleep(20000);
                            } catch (InterruptedException e) {
                                return;
                            }
                            if (!open) return;
                            heartbeat();
                        }
                    }
                }, "ws-cm-heartbeat");
                hb.setDaemon(true);
                hb.start();
                if (useWss) {
                    // 实测（2026-12-25 真机 + OkHttp 对照）：Steam 的 websocket CM 不等 ClientHello，
                    // 客户端第一帧直接发 ClientLogon，服务端才会回 MsgMulti(gzip)→1303 加密握手。
                    try {
                        Thread.sleep(80);
                    } catch (Throwable ignore) {
                    }
                    logonAnon();
                    log("wss " + ep + " 已发首帧 Logon，等待加密握手");
                }
                long deadline = System.currentTimeMillis() + 12000;
                while (System.currentTimeMillis() < deadline && !encrypted && open) {
                    Thread.sleep(50);
                }
                if (!open) throw new IOException("连接被关闭" + (readerErr.length() > 0 ? "（" + readerErr + "）" : ""));
                if (!encrypted && !useWss) {
                    // 明文 TCP 通道保留旧兜底：没下发握手就补一个 Hello
                    log("节点 " + ep + " 未下发加密握手，尝试直接 Hello");
                    sendHello();
                    long h2 = System.currentTimeMillis() + 6000;
                    while (System.currentTimeMillis() < h2 && !encrypted && open) {
                        Thread.sleep(50);
                    }
                }
                long ldeadline = System.currentTimeMillis() + 12000;
                while (System.currentTimeMillis() < ldeadline && logonResult == -1 && open) {
                    Thread.sleep(100);
                }
                if (loggedOn) {
                    log("匿名 CM 登录成功 @" + ep);
                    return true;
                }
                String why = "eresult=" + logonResult
                        + (readerErr.length() > 0 ? " / 读线程:" + readerErr : "")
                        + (handshakeSeen ? "" : " / 未收到加密握手");
                fails.append(ep).append(" -> ").append(why).append('\n');
                close();
            } catch (Throwable t) {
                fails.append(ep).append(" -> ").append(t)
                        .append(readerErr.length() > 0 ? " / 读线程:" + readerErr : "").append('\n');
                close();
            }
        }
        lastError = fails.length() > 0 ? fails.toString().trim() : "没有可用的 CM 节点";
        return false;
    }

    private void readLoop() {
        try {
            while (open) {
                byte[] pkt = tcp != null ? tcp.recv() : ws.recv();
                if (pkt == null) {
                    log("[rx] 对端关闭");
                    break;
                }
                log("[rx] " + pkt.length + "B emsg=" + (pkt.length >= 4 ? (le32(pkt, 0) & 0x7FFFFFFF) : -1));
                try {
                    if (encrypted && sessionKey != null) {
                        pkt = WsCrypto.decrypt(sessionKey, pkt);
                        log("[rx] 解密后 emsg=" + (pkt.length >= 4 ? (le32(pkt, 0) & 0x7FFFFFFF) : -1)
                                + " len=" + pkt.length);
                    }
                    handle(pkt);
                } catch (Throwable t) {
                    lastError = "解析失败: " + t;
                    log("[rx] 解析失败 " + t);
                }
            }
        } catch (Throwable t) {
            readerErr = String.valueOf(t);
            log("[rx] 异常 " + t);
        } finally {
            open = false;
            for (Long k : pending.keySet()) {
                Slot s = pending.remove(k);
                if (s != null) s.put(-1, null);
            }
        }
    }

    private void handle(byte[] raw) throws IOException {
        if (raw.length < 8) return;
        int emsgRaw = le32(raw, 0);
        int emsg = emsgRaw & 0x7FFFFFFF;
        boolean proto = (emsgRaw & 0x80000000) != 0;

        if (!proto) {
            if (raw.length < 20) return;
            byte[] sbody = new byte[raw.length - 20];
            System.arraycopy(raw, 20, sbody, 0, sbody.length);
            if (emsg == EMSG_ENCRYPT_REQUEST) {
                handshakeSeen = true;
                doHandshake(sbody);
            } else if (emsg == EMSG_ENCRYPT_RESULT) {
                int result = sbody.length >= 4 ? le32(sbody, 0) : -1;
                if (result == 1) {
                    encrypted = true;
                    // 通道加密完成：重发匿名 Logon（加密后），等 751
                    try {
                        logonAnon();
                        log("[tx] 加密完成，已重发匿名 Logon");
                    } catch (Throwable t) {
                        lastError = "登录包发送失败: " + t;
                        log("[tx] 登录包发送失败 " + t);
                    }
                } else {
                    lastError = "通道加密被拒绝 eresult=" + result;
                }
            }
            return;
        }

        int headerLen = le32(raw, 4);
        if (headerLen < 0 || 8 + headerLen > raw.length) return;
        long jobTarget = 0;
        long hSteamId = 0;
        long hSession = 0;
        WsProto.R h = new WsProto.R(raw, 8, headerLen);
        while (h.next()) {
            switch (h.field()) {
                case 1: hSteamId = h.fixed64(); break;
                case 2: hSession = h.varint(); break;
                case 11: jobTarget = h.fixed64(); break;
                default: h.skip();
            }
        }
        byte[] body = new byte[raw.length - 8 - headerLen];
        System.arraycopy(raw, 8 + headerLen, body, 0, body.length);

        if (emsg == EMSG_MULTI) {
            WsProto.R mr = new WsProto.R(body);
            long unzipped = 0;
            byte[] blob = null;
            while (mr.next()) {
                if (mr.field() == 1) unzipped = mr.varint();
                else if (mr.field() == 2) blob = mr.bytes();
                else mr.skip();
            }
            if (blob == null) return;
            byte[] data = blob;
            if (unzipped > 0) {
                GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(blob));
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = gz.read(buf)) > 0) bo.write(buf, 0, n);
                data = bo.toByteArray();
            }
            int pos = 0;
            while (pos + 4 <= data.length) {
                int len = le32(data, pos);
                pos += 4;
                if (len <= 0 || pos + len > data.length) break;
                byte[] sub = new byte[len];
                System.arraycopy(data, pos, sub, 0, len);
                pos += len;
                handle(sub);
            }
            return;
        }

        if (jobTarget != 0 && jobTarget != -1L) {
            Slot s = pending.remove(jobTarget);
            if (s != null) {
                s.put(emsg, body);
                return;
            }
        }

        if (emsg == EMSG_LOGON_RESP) {
            WsProto.R r = new WsProto.R(body);
            int eresult = -1;
            while (r.next()) {
                if (r.field() == 1) eresult = r.int32();
                else r.skip();
            }
            logonResult = eresult;
            log("[rx] LogonResponse eresult=" + eresult);
            if (eresult == 1) {
                loggedOn = true;
                sessionId = hSession;
                steamId = hSteamId != 0 ? hSteamId : ANON_STEAMID;
            }
        } else if (emsg == EMSG_LOGGED_OFF) {
            loggedOn = false;
            lastError = "被踢下线";
        }
    }

    private void doHandshake(byte[] body) throws IOException {
        if (body.length < 24) return;
        byte[] challenge = new byte[16];
        System.arraycopy(body, 8, challenge, 0, 16);
        try {
            byte[] key = WsCrypto.random(32);
            byte[] blob = new byte[48];
            System.arraycopy(key, 0, blob, 0, 32);
            System.arraycopy(challenge, 0, blob, 32, 16);
            byte[] encKey = WsCrypto.rsaEncrypt(blob);
            int crc = WsCrypto.crc32(encKey);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            writeLe32(b, 1);
            writeLe32(b, encKey.length);
            b.write(encKey, 0, encKey.length);
            writeLe32(b, crc);
            writeLe32(b, 0);
            sessionKey = key;
            raw(EmSG.structPacket(EMSG_ENCRYPT_RESPONSE, b.toByteArray()));
        } catch (Exception e) {
            lastError = "加密握手失败: " + e;
        }
    }

    private void sendHello() throws IOException {
        try {
            WsProto.W b = new WsProto.W().u32(1, PROTO_VERSION);
            // JavaSteam 的 ClientHello 用默认（空）头，只带 protocol_version
            WsProto.W h = new WsProto.W();
            send(EmSG.packet(EMSG_HELLO, h.toByteArray(), b.toByteArray()));
            helloSent = true;
        } catch (Throwable t) {
            lastError = "hello 失败: " + t;
        }
    }

    /** 匿名登录（steamid = (1<<56)|(10<<52)）。 */
    void logonAnon() throws IOException {
        // 完全对照 JavaSteam 匿名登录：包体只带协议版本/小区/语言/系统/机器码，
        // 多发无关字段会让服务端解析失败并静默丢弃（实测无任何回包）。
        WsProto.W h = new WsProto.W().fixed64(1, ANON_STEAMID).u32(2, 0);
        WsProto.W b = new WsProto.W()
                .u32(1, PROTO_VERSION)
                .u32(3, 0)
                .str(6, "english")
                .u32(7, (-500) & 0xFFFFFFFFL)
                .bytes(30, machineIdBlob());
        send(EmSG.packet(EMSG_LOGON, h.toByteArray(), b.toByteArray()));
    }

    private static int obfLocalIp() {
        try {
            java.util.Enumeration<java.net.NetworkInterface> e = java.net.NetworkInterface.getNetworkInterfaces();
            while (e != null && e.hasMoreElements()) {
                java.net.NetworkInterface ni = e.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                java.util.Enumeration<java.net.InetAddress> as = ni.getInetAddresses();
                while (as.hasMoreElements()) {
                    java.net.InetAddress a = as.nextElement();
                    byte[] r = a.getAddress();
                    if (r.length == 4 && !a.isLoopbackAddress()) {
                        int v4 = ((r[0] & 0xFF) << 24) | ((r[1] & 0xFF) << 16) | ((r[2] & 0xFF) << 8) | (r[3] & 0xFF);
                        return v4 ^ 0xBAADF00D;
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        return 0x0A000001 ^ 0xBAADF00D;
    }

    private static byte[] machineIdBlob() {
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write(0);
            writeZ(o, "MessageObject");
            kv(o, "BB3", WsCrypto.sha1HexStr("android-astra-guid"));
            kv(o, "FF2", WsCrypto.sha1HexStr("android-astra-mac"));
            kv(o, "3B3", WsCrypto.sha1HexStr("android-astra-disk"));
            o.write(8);
            o.write(8);
            return o.toByteArray();
        } catch (Throwable t) {
            return new byte[]{0};
        }
    }

    private static void kv(ByteArrayOutputStream o, String k, String v) throws IOException {
        o.write(1);
        writeZ(o, k);
        writeZ(o, v);
    }

    private static void writeZ(ByteArrayOutputStream o, String s) throws IOException {
        o.write(s.getBytes(StandardCharsets.UTF_8));
        o.write(0);
    }

    byte[] callService(String method, byte[] requestBody, long timeoutMs) throws IOException {
        if (!open) throw new IOException("CM 未连接");
        long job = jobSeq.getAndIncrement();
        Slot slot = new Slot();
        pending.put(job, slot);
        WsProto.W h = new WsProto.W();
        if (loggedOn) {
            h.fixed64(1, steamId);
            h.varint(((long) 2 << 3) | 0);
            h.varint(sessionId);
        }
        h.fixed64(10, job);
        h.str(12, method);
        int emsg = loggedOn ? EMSG_SERVICE_CALL : EMSG_NONAUTH;
        try {
            send(EmSG.packet(emsg, h.toByteArray(), requestBody));
        } catch (IOException e) {
            pending.remove(job);
            throw e;
        }
        byte[] body = slot.await(timeoutMs);
        pending.remove(job);
        if (slot.emsg == -1) throw new IOException("调用失败: 连接断开 " + lastError);
        return body;
    }

    /**
     * 取 depot 解密密钥（CMsgClientGetDepotDecryptionKey，emsg 5439 / 响应 5440）。
     * 清单里 filenames_encrypted=true 时，必须用这把 32B 密钥才能还原真实文件名。
     */
    byte[] getDepotDecryptionKey(int appId, int depotId, long timeoutMs) throws IOException {
        if (!open || !loggedOn) throw new IOException("CM 未登录");
        long job = jobSeq.getAndIncrement();
        Slot slot = new Slot();
        pending.put(job, slot);
        WsProto.W h = new WsProto.W();
        h.fixed64(1, steamId);
        h.varint(((long) 2 << 3) | 0);
        h.varint(sessionId);
        h.fixed64(10, job);
        byte[] body = new WsProto.W().u32(1, appId).u32(2, depotId).toByteArray();
        try {
            send(EmSG.packet(EMSG_DEPOT_KEY, h.toByteArray(), body));
        } catch (IOException e) {
            pending.remove(job);
            throw e;
        }
        byte[] resp = slot.await(timeoutMs);
        pending.remove(job);
        if (slot.emsg == -1) throw new IOException("depot key 调用中断: " + lastError);
        if (resp == null) throw new IOException("depot key 无响应");
        WsProto.R r = new WsProto.R(resp);
        int eresult = -1;
        byte[] key = null;
        while (r.next()) {
            if (r.field() == 1) eresult = r.int32();
            else if (r.field() == 3) key = r.bytes();
            else r.skip();
        }
        if (eresult != 1) throw new IOException("depot key eresult=" + eresult + "（匿名拿不到该 app 的密钥）");
        if (key == null || key.length != 32) throw new IOException("depot key 长度异常 " + (key == null ? -1 : key.length));
        return key;
    }

    void heartbeat() {
        try {
            WsProto.W h = new WsProto.W().fixed64(1, steamId);
            h.varint(((long) 2 << 3) | 0);
            h.varint(sessionId);
            send(EmSG.packet(EMSG_HEARTBEAT, h.toByteArray(), new WsProto.W().bool(1, true).toByteArray()));
        } catch (Throwable ignore) {
        }
    }

    private void send(byte[] plain) throws IOException {
        if (encrypted && sessionKey != null) {
            try {
                raw(WsCrypto.encrypt(sessionKey, plain));
            } catch (Exception e) {
                throw new IOException("加密失败: " + e);
            }
        } else {
            raw(plain);
        }
    }

    private void raw(byte[] data) throws IOException {
        if (tcp != null) {
            tcp.send(data);
            return;
        }
        if (ws == null) throw new IOException("通道为空");
        ws.sendBinary(data);
    }

    private void log(String s) {
        if (log != null) log.log(s);
    }

    static int le32(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8) | ((b[off + 2] & 0xFF) << 16) | ((b[off + 3] & 0xFF) << 24);
    }

    static void writeLe32(ByteArrayOutputStream o, int v) {
        o.write(v & 0xFF);
        o.write((v >>> 8) & 0xFF);
        o.write((v >>> 16) & 0xFF);
        o.write((v >>> 24) & 0xFF);
    }

    @Override
    public void close() {
        open = false;
        loggedOn = false;
        encrypted = false;
        if (ws != null) ws.close();
        if (tcp != null) tcp.close();
    }

    /** 包体拼装工具。 */
    static final class EmSG {
        static byte[] packet(int emsg, byte[] header, byte[] body) {
            ByteArrayOutputStream o = new ByteArrayOutputStream(8 + header.length + body.length);
            writeLe32(o, emsg | 0x80000000);
            writeLe32(o, header.length);
            o.write(header, 0, header.length);
            o.write(body, 0, body.length);
            return o.toByteArray();
        }

        static byte[] structPacket(int emsg, byte[] body) {
            ByteArrayOutputStream o = new ByteArrayOutputStream(20 + body.length);
            writeLe32(o, emsg);
            for (int i = 0; i < 16; i++) o.write(0xFF);
            o.write(body, 0, body.length);
            return o.toByteArray();
        }
    }

    /**
     * 取 CM 节点列表。手机网络实测：443（wss/TLS）会被重置、cmp*:27017 被立即断开，
     * 只有 ext{1,2,3}-<地域>.steamserver.net:27017 明文 TCP 可通，因此优先铺这些端点。
     */
    static List<String> endpoints(int max) {
        List<String> regions = new ArrayList<>();
        try {
            String json = new String(WsNet.get(
                    "https://api.steampowered.com/ISteamDirectory/GetCMListForConnect/v1/?cellid=0&format=json",
                    null, 15000, true), StandardCharsets.UTF_8);
            if (json != null) {
                Matcher m = Pattern.compile("\"endpoint\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
                while (m.find()) {
                    String ep = m.group(1).trim();
                    int dash = ep.indexOf('-');
                    if (dash < 0) continue;
                    String rest = ep.substring(dash + 1);
                    int colon = rest.indexOf(':');
                    if (colon > 0) rest = rest.substring(0, colon);
                    if (!rest.endsWith(".steamserver.net")) continue;
                    if (!regions.contains(rest)) regions.add(rest);
                }
            }
        } catch (Throwable ignore) {
        }
        if (regions.isEmpty()) {
            regions.add("sgp1.steamserver.net");
            regions.add("hkg1.steamserver.net");
            regions.add("tyo3.steamserver.net");
            regions.add("lax1.steamserver.net");
        }
        // 追加固定区域兜底：hkg 节点常年回 TryAnotherCM(20)，必须跨区跳
        for (String extra : new String[]{"hkg1", "sgp1", "tyo3", "lax1", "sea1", "ord1", "dfw2"}) {
            String r = extra + ".steamserver.net";
            if (!regions.contains(r)) regions.add(r);
        }
        List<String> out = new ArrayList<>();
        for (String r : regions) {
            for (String p : new String[]{"ext1-", "ext2-", "ext3-"}) {
                String ep = p + r + ":27017";
                if (!out.contains(ep)) out.add(ep);
            }
        }
        if (max > 0 && out.size() > max) {
            List<String> cut = new ArrayList<>();
            for (int i = 0; i < max; i++) cut.add(out.get(i));
            return cut;
        }
        return out;
    }

    /**
     * 取「websocket 专用」CM 列表：这些端点监听 27018~27038/443，且只接受 wss。
     * 用 cmtype=websockets 过滤，端口原样保留（别改成 443）。
     */
    static List<String> wsEndpoints(int max) {
        List<String> hosts = new ArrayList<>();
        List<String> plain = new ArrayList<>();
        try {
            String json = new String(WsNet.get(
                    "https://api.steampowered.com/ISteamDirectory/GetCMListForConnect/v1/?cellid=0&cmtype=websockets&format=json",
                    null, 15000, true), StandardCharsets.UTF_8);
            if (json != null) {
                Matcher m = Pattern.compile("\"endpoint\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
                while (m.find()) {
                    String ep = m.group(1).trim();
                    int c = ep.lastIndexOf(':');
                    if (c <= 0) continue;
                    String host = ep.substring(0, c);
                    if (!host.contains(".steamserver.net")) continue;
                    if (!hosts.contains(host)) hosts.add(host);
                    if (!plain.contains(ep)) plain.add(ep);
                }
            }
        } catch (Throwable ignore) {
        }
        List<String> out = new ArrayList<>();
        // 443 端点最稳：同一节点优先走 443，再退回目录给的端口
        for (String h : hosts) {
            String e443 = "wss://" + h + ":443";
            if (!out.contains(e443)) out.add(e443);
        }
        for (String p : plain) {
            String e = "wss://" + p;
            if (!out.contains(e)) out.add(e);
        }
        if (out.isEmpty()) {
            out.add("wss://cmp1-hkg1.steamserver.net:443");
            out.add("wss://cmp2-atl3.steamserver.net:443");
        }
        if (max > 0 && out.size() > max) {
            List<String> cut = new ArrayList<>();
            for (int i = 0; i < max; i++) cut.add(out.get(i));
            return cut;
        }
        return out;
    }
}
