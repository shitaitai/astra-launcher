package com.local.waylith.port;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Steam CM 的纯 TCP 传输（手机网络下 443/wss 会被重置，27017 明文可通）。
 * 帧格式：uint32 小端长度 | "VT01" | 负载（emsg + 头 + 包体）。
 */
final class WsTcp {

    static final int MAGIC = 0x31305456; // "VT01"

    private Socket sock;
    private InputStream in;
    private OutputStream out;
    private volatile boolean open;

    void connect(String host, int port, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        Socket s = new Socket();
        s.setTcpNoDelay(true);
        s.connect(new InetSocketAddress(host, port), connectTimeoutMs);
        s.setSoTimeout(readTimeoutMs);
        this.sock = s;
        this.in = s.getInputStream();
        this.out = s.getOutputStream();
        this.open = true;
    }

    synchronized void send(byte[] payload) throws IOException {
        if (!open) throw new IOException("tcp closed");
        byte[] head = new byte[8];
        int len = payload.length;
        head[0] = (byte) (len & 0xFF);
        head[1] = (byte) ((len >>> 8) & 0xFF);
        head[2] = (byte) ((len >>> 16) & 0xFF);
        head[3] = (byte) ((len >>> 24) & 0xFF);
        head[4] = (byte) (MAGIC & 0xFF);
        head[5] = (byte) ((MAGIC >>> 8) & 0xFF);
        head[6] = (byte) ((MAGIC >>> 16) & 0xFF);
        head[7] = (byte) ((MAGIC >>> 24) & 0xFF);
        out.write(head, 0, 8);
        out.write(payload, 0, payload.length);
        out.flush();
    }

    void sendBinary(byte[] data) throws IOException {
        send(data);
    }

    /** 读一个完整负载；对端关闭返回 null。 */
    byte[] recv() throws IOException {
        byte[] head = new byte[8];
        if (!readFully(head, 8)) return null;
        int len = (head[0] & 0xFF) | ((head[1] & 0xFF) << 8) | ((head[2] & 0xFF) << 16) | ((head[3] & 0xFF) << 24);
        int magic = (head[4] & 0xFF) | ((head[5] & 0xFF) << 8) | ((head[6] & 0xFF) << 16) | ((head[7] & 0xFF) << 24);
        if (magic != MAGIC) throw new IOException("bad magic 0x" + Integer.toHexString(magic));
        if (len <= 0 || len > 8 * 1024 * 1024) throw new IOException("bad length " + len);
        byte[] body = new byte[len];
        if (!readFully(body, len)) return null;
        return body;
    }

    private boolean readFully(byte[] buf, int n) throws IOException {
        int got = 0;
        while (got < n) {
            int r = in.read(buf, got, n - got);
            if (r < 0) return false;
            got += r;
        }
        return true;
    }

    void close() {
        open = false;
        try {
            if (sock != null) sock.close();
        } catch (Throwable ignore) {
        }
        sock = null;
    }
}
