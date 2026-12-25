package com.local.waylith.port;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;

/** 最小 RFC6455 WebSocket 客户端（wss + 二进制帧），供 CM 会话使用。 */
final class WsSock {

    private Socket sock;
    private InputStream in;
    private OutputStream out;
    private volatile boolean open;

    boolean connect(String host, int port, String path, int connectTimeout, int readTimeout) throws IOException {
        Socket raw = WsNet.dial(host, port, connectTimeout);
        javax.net.ssl.SSLSocket ssl = WsNet.tls(raw, host, readTimeout);
        ssl.setSoTimeout(readTimeout);
        this.sock = ssl;
        this.in = ssl.getInputStream();
        this.out = ssl.getOutputStream();
        byte[] keyBytes = WsCrypto.random(16);
        String key = java.util.Base64.getEncoder().encodeToString(keyBytes);
        String req = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + ":" + port + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "User-Agent: Valve/Steam HTTP Client 1.0\r\n\r\n";
        out.write(req.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        out.flush();
        String head = readHead();
        if (!head.contains(" 101")) throw new IOException("ws upgrade failed: " + head.split("\r\n")[0]);
        this.open = true;
        return true;
    }

    private String readHead() throws IOException {
        StringBuilder sb = new StringBuilder();
        int a = -1, b = -1, c = -1;
        while (true) {
            int r = in.read();
            if (r < 0) throw new IOException("ws head eof");
            sb.append((char) r);
            if (a == '\r' && b == '\n' && c == '\r' && r == '\n') break;
            a = b;
            b = c;
            c = r;
            if (sb.length() > 8192) throw new IOException("ws head too long");
        }
        return sb.toString();
    }

    synchronized void send(byte[] payload, int opcode) throws IOException {
        if (!open) throw new IOException("ws closed");
        out.write(0x80 | opcode);
        int n = payload.length;
        if (n < 126) {
            out.write(0x80 | n);
        } else if (n < 65536) {
            out.write(0x80 | 126);
            out.write((n >>> 8) & 0xFF);
            out.write(n & 0xFF);
        } else {
            out.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) out.write((int) ((((long) n) >>> (8 * i)) & 0xFF));
        }
        byte[] mask = WsCrypto.random(4);
        out.write(mask);
        byte[] buf = new byte[n];
        for (int i = 0; i < n; i++) buf[i] = (byte) (payload[i] ^ mask[i & 3]);
        out.write(buf);
        out.flush();
    }

    void sendBinary(byte[] data) throws IOException {
        send(data, 0x2);
    }

    /** 读一条完整二进制消息；返回 null 表示对端关闭。 */
    byte[] recv() throws IOException {
        java.io.ByteArrayOutputStream acc = new java.io.ByteArrayOutputStream();
        while (true) {
            int b0 = in.read();
            if (b0 < 0) {
                open = false;
                return null;
            }
            int b1 = in.read();
            if (b1 < 0) {
                open = false;
                return null;
            }
            int opcode = b0 & 0x0F;
            boolean masked = (b1 & 0x80) != 0;
            long len = b1 & 0x7F;
            if (len == 126) {
                len = ((in.read() & 0xFF) << 8) | (in.read() & 0xFF);
            } else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) len = (len << 8) | (in.read() & 0xFF);
            }
            byte[] mask = new byte[4];
            if (masked) WsNet.readFully(in, mask);
            byte[] data = new byte[(int) len];
            WsNet.readFully(in, data);
            if (masked) for (int i = 0; i < data.length; i++) data[i] ^= mask[i & 3];

            if (opcode == 0x8) {
                open = false;
                return null;
            }
            if (opcode == 0x9) {
                send(data, 0xA);
                continue;
            }
            if (opcode == 0xA) continue;
            acc.write(data, 0, data.length);
            if ((b0 & 0x80) != 0) return acc.toByteArray();
        }
    }

    void close() {
        open = false;
        try {
            send(new byte[0], 0x8);
        } catch (Throwable ignore) {
        }
        try {
            if (sock != null) sock.close();
        } catch (Throwable ignore) {
        }
    }
}
