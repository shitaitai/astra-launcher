package com.local.waylith.port;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 工坊直连用的网络层：可选的本地代理（SOCKS5 / HTTP CONNECT）+ 原生 TLS。
 * 代理串形如 127.0.0.1:7890，类型自动探测（先试 SOCKS5，失败退回 HTTP CONNECT）。
 */
final class WsNet {

    static final String UA = "Valve/Steam HTTP Client 1.0";

    /** 0 = 直连，1 = SOCKS5，2 = HTTP CONNECT。 */
    static volatile int proxyType = 0;
    static volatile String proxyHost = "";
    static volatile int proxyPort = 0;

    private WsNet() {
    }

    /** 解析并设置代理；空串表示直连。返回 null 表示设置成功，否则返回错误说明。 */
    static String setProxy(String spec) {
        String s = spec == null ? "" : spec.trim();
        if (s.length() == 0) {
            proxyType = 0;
            proxyHost = "";
            proxyPort = 0;
            return null;
        }
        s = s.replace("socks5://", "").replace("socks://", "").replace("http://", "");
        int idx = s.lastIndexOf(':');
        if (idx <= 0) return "代理格式应为 IP:端口，例如 127.0.0.1:7890";
        String h = s.substring(0, idx).trim();
        int p;
        try {
            p = Integer.parseInt(s.substring(idx + 1).trim());
        } catch (Throwable t) {
            return "代理端口不是数字";
        }
        if (h.length() == 0 || p <= 0 || p > 65535) return "代理地址不合法";
        proxyHost = h;
        proxyPort = p;
        proxyType = 1;
        return null;
    }

    static boolean useProxy() {
        return proxyType != 0 && proxyHost.length() > 0 && proxyPort > 0;
    }

    static String proxyDesc() {
        return useProxy() ? ("127.0.0.1 代理 " + proxyHost + ":" + proxyPort + (proxyType == 1 ? " (SOCKS5)" : " (HTTP)")) : "直连";
    }

    static Proxy javaProxy() {
        if (!useProxy()) return Proxy.NO_PROXY;
        return new Proxy(proxyType == 2 ? Proxy.Type.HTTP : Proxy.Type.SOCKS,
                new InetSocketAddress(proxyHost, proxyPort));
    }

    /** 建立到 host:port 的原始 TCP（必要时穿过代理）。 */
    static Socket dial(String host, int port, int timeoutMs) throws IOException {
        Socket raw = new Socket();
        raw.connect(new InetSocketAddress(host, port), timeoutMs);
        raw.setSoTimeout(timeoutMs);
        if (!useProxy()) return raw;
        try {
            if (proxyType == 1 && socks5(raw, host, port)) return raw;
        } catch (Throwable t) {
            // 退回 HTTP CONNECT
        }
        if (httpConnect(raw, host, port)) {
            proxyType = 2;
            return raw;
        }
        try {
            raw.close();
        } catch (Throwable ignore) {
        }
        throw new IOException("代理握手失败（既不是 SOCKS5 也不是 HTTP 代理？）");
    }

    private static boolean socks5(Socket s, String host, int port) throws IOException {
        OutputStream out = s.getOutputStream();
        InputStream in = s.getInputStream();
        out.write(new byte[]{5, 1, 0});
        out.flush();
        byte[] rep = new byte[2];
        readFully(in, rep);
        if (rep[0] != 5) return false;
        byte[] addr;
        try {
            addr = java.net.InetAddress.getByName(host).getAddress();
        } catch (Throwable t) {
            addr = null;
        }
        ByteArrayOutputStream req = new ByteArrayOutputStream();
        req.write(5);
        req.write(1);
        req.write(0);
        if (addr != null && addr.length == 4) {
            req.write(1);
            req.write(addr, 0, 4);
        } else {
            byte[] hb = host.getBytes(StandardCharsets.ISO_8859_1);
            req.write(3);
            req.write(hb.length);
            req.write(hb, 0, hb.length);
        }
        req.write((port >>> 8) & 0xFF);
        req.write(port & 0xFF);
        out.write(req.toByteArray());
        out.flush();
        byte[] head = new byte[4];
        readFully(in, head);
        if (head[0] != 5 || head[1] != 0) return false;
        int skip;
        if (head[3] == 1) skip = 4;
        else if (head[3] == 3) {
            int len = in.read();
            skip = (len < 0 ? 0 : len);
        } else skip = 16;
        byte[] tail = new byte[skip + 2];
        readFully(in, tail);
        return true;
    }

    private static boolean httpConnect(Socket s, String host, int port) throws IOException {
        OutputStream out = s.getOutputStream();
        InputStream in = s.getInputStream();
        String req = "CONNECT " + host + ":" + port + " HTTP/1.1\r\n"
                + "Host: " + host + ":" + port + "\r\n\r\n";
        out.write(req.getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
        StringBuilder head = new StringBuilder();
        int a = -1, b = -1, c = -1;
        while (true) {
            int r = in.read();
            if (r < 0) return false;
            head.append((char) r);
            if (a == '\r' && b == '\n' && c == '\r' && r == '\n') break;
            a = b;
            b = c;
            c = r;
            if (head.length() > 4096) return false;
        }
        String first = head.toString().split("\r\n", 2)[0];
        return first.contains(" 200");
    }

    /** 在已有 TCP 上做 TLS，并完成 WebSocket 升级。 */
    static SSLSocket tls(Socket raw, String host, int timeoutMs) throws IOException {
        SSLSocketFactory f = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket s = (SSLSocket) f.createSocket(raw, host, raw.getPort(), true);
        s.setSoTimeout(timeoutMs);
        try {
            SSLParameters p = s.getSSLParameters();
            p.setServerNames(java.util.Collections.singletonList(new SNIHostName(host)));
            s.setSSLParameters(p);
        } catch (Throwable ignore) {
        }
        s.startHandshake();
        return s;
    }

    static byte[] get(String url, String token, int timeoutMs, boolean allowFail) throws IOException {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection(javaProxy());
            c.setConnectTimeout(Math.min(timeoutMs, 20000));
            c.setReadTimeout(timeoutMs);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "*/*");
            if (token != null && token.length() > 0) c.setRequestProperty("Authorization", token);
            int code = c.getResponseCode();
            if (code != 200) {
                if (allowFail) return null;
                throw new IOException("HTTP " + code + " " + url);
            }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return bo.toByteArray();
        } finally {
            if (c != null) c.disconnect();
        }
    }

    static String postForm(String url, String body, int timeoutMs) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection(javaProxy());
        try {
            byte[] data = body.getBytes(StandardCharsets.UTF_8);
            c.setConnectTimeout(Math.min(timeoutMs, 20000));
            c.setReadTimeout(timeoutMs);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            c.setFixedLengthStreamingMode(data.length);
            OutputStream o = c.getOutputStream();
            o.write(data);
            o.flush();
            o.close();
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    static void readFully(InputStream in, byte[] dst) throws IOException {
        int off = 0;
        while (off < dst.length) {
            int n = in.read(dst, off, dst.length - off);
            if (n < 0) throw new IOException("连接被关闭");
            off += n;
        }
    }
}
