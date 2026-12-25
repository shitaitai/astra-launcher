package com.local.waylith.port;

/**
 * 工坊镜像源：走我们自己的服务器（frp 公网穿透出来的中转）取 Steam 的东西，并给用户看服务器在不在线。
 *
 * 服务器侧接口（relay.py）：
 *   GET /mirror/health            → {"ok":true,"mirror":true,...}
 *   GET /m/<host>/<path...>       → 反向代理到 https://<host>/<path...>，带磁盘缓存
 *   GET /ws/index.txt.gz          → 整份工坊索引（本项目 tools/mk_ws_index.py 产出）
 *
 * 穿透端口是裸 HTTP，别用 https。
 */
final class WsMirror {

    /** 主地址：frp 域名；连不上就试直连 IP，两个都不行就是真离线。 */
    static final String[] CANDIDATES = {
            "http://frp-boy.com:37429",
            "http://150.139.247.188:37429",
    };
    static final String DEF = CANDIDATES[0];

    static volatile String base = DEF;
    static volatile boolean online = false;
    static volatile int latency = -1;
    static volatile long checkedAt = 0L;
    static volatile String note = "未检测";

    private WsMirror() {
    }

    static String baseOrDefault() {
        String b = base == null ? "" : base.trim();
        return b.length() == 0 ? DEF : b;
    }

    static String norm(String b) {
        String s = b == null ? "" : b.trim();
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /** 拼镜像 URL：<base>/m/<host>/<path> */
    static String url(String host, String path) {
        while (path.startsWith("/")) path = path.substring(1);
        return norm(baseOrDefault()) + "/m/" + host + "/" + path;
    }

    static boolean usable() {
        return online && norm(baseOrDefault()).length() > 0;
    }

    /**
     * 探一次服务器。返回延迟毫秒；-1 连不上；-2 连上了但不是带镜像的新版服务端。
     */
    static int ping() {
        int best = -1;
        for (String cand : CANDIDATES) {
            int r = pingOne(norm(cand));
            if (r >= 0) {
                base = cand;
                online = true;
                checkedAt = System.currentTimeMillis();
                return r;
            }
            if (r == -2 && best != -2) best = -2;
        }
        online = false;
        checkedAt = System.currentTimeMillis();
        latency = -1;
        note = "连不上";
        return best;
    }

    private static int pingOne(String b) {
        long t0 = System.currentTimeMillis();
        try {
            byte[] rb = WsNet.get(b + "/mirror/health", null, 5000, true);
            String body = rb == null ? null : new String(rb, java.nio.charset.StandardCharsets.UTF_8);
            int ms = (int) (System.currentTimeMillis() - t0);
            if (body == null || !body.contains("\"ok\"")) {
                // 老版本 relay 没有 /mirror/health，退一步看 /api/health
                byte[] rb2 = WsNet.get(b + "/api/health", null, 5000, true);
                String body2 = rb2 == null ? null : new String(rb2, java.nio.charset.StandardCharsets.UTF_8);
                if (body2 != null) {
                    latency = (int) (System.currentTimeMillis() - t0);
                    note = "服务器在线（旧版 relay，无镜像能力）";
                    return -2;
                }
                return -1;
            }
            boolean hasMirror = body.contains("\"mirror\"");
            latency = ms;
            note = hasMirror ? ("在线 " + ms + "ms") : ("在线 " + ms + "ms（无镜像）");
            return hasMirror ? ms : -2;
        } catch (Throwable t) {
            note = "连不上";
            return -1;
        }
    }

    static String desc() {
        if (!online) return "服务器离线 · " + norm(baseOrDefault());
        return "服务器" + note;
    }
}
