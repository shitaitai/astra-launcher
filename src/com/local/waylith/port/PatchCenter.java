package com.local.waylith.port;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.List;

import android.util.Base64;

/**
 * 9.4 · 补丁窗口。
 *
 * 补丁是「声明式参数」而不是代码：agent 只能给出 set / addRule / addExclude / setUrl 四类操作，
 * 键名一律走 PatchStore 的白名单。这里负责四件事：
 *
 *   1. 拉 patches/index.json（raw.githubusercontent，直连不通就换镜像）
 *   2. 校验：sha256(补丁文件字节) 必须和索引一致，再用内置 RSA 公钥验 SHA256withRSA 签名
 *   3. 应用：先写 journal（旧值快照），再落 PatchStore
 *   4. 回报：把结果 POST 回中转站，作者能看到「谁装了、成没成、有没有回滚」
 *
 * 私钥只在作者本机的发布台，服务器和手机都签不出新补丁 —— 被攻破也塞不进东西。
 */
final class PatchCenter {

    static final String RAW = "https://raw.githubusercontent.com/shitaitai/astra-launcher/main/";
    /** 国内可达的那条：jsDelivr 有缓存（约 12 小时），补丁不频繁，够用。 */
    static final String CDN = "https://cdn.jsdelivr.net/gh/shitaitai/astra-launcher@main/";
    static final String INDEX_URL = RAW + "patches/index.json";
    static final String KEY_ID = "astra-1";

    /** 补丁签名公钥（RSA-2048，SPKI/DER，Base64）。换密钥要同时改 keyId。 */
    private static final String PUB_B64 =
            "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAuqVCYP8yCfqkbxK9kQ78jUm8BmBTJWIBvRZVYecP56AbZ3tp8eVl"
                    + "gJidWEJalrGhKZVhrKZfet6ldkOh2J99j85hbpbou642fGNgRSTRtm2ny81zpCgSE06QoWssmO82/zkZ/mu7doxGHfHxh6AV"
                    + "F4XJsVuRy8UgZtG3zfoTMX7t5E6WhUcdFpfCnPNd37tL6OFA/pjETTSpWn4LIIWRdlkvg68vVeAo55o78ZhPnVNI7OrANFBJ"
                    + "UoElWAvuazr32lcPuUR09wb/789dgGhfUntguhuNbIsbCG3t3Mzxb3ciLU8zcRIJSltoYb9UJ5W1N0wX9bDw0AkYvd2APTt6"
                    + "sQIDAQAB";

    interface Cb {
        /** 装上了 / 没有可装的 / 失败，都是一句话 */
        void onDone(String msg, boolean applied);
    }

    private PatchCenter() {}

    // ------------------------------------------------------------------ 对外

    /** 启动时静默跑一次：有新补丁就装，没有就什么都不做。 */
    static void autoCheck(final Context c) {
        if (AstraFeedback.hub(c).length() == 0) return;   // 没配服务器就当没这功能
        final Context app = c.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                try {
                    AstraFeedback.refreshHub(app);
                    step(app, null);
                } catch (Throwable t) {
                    AstraLog.event(app, "patch autoCheck failed · " + t);
                }
            }
        }, "astra-patch-auto").start();
    }

    /** 界面里手动点：会回报一句话。 */
    static void check(final Context c, final Cb cb) {
        final Context app = c.getApplicationContext();
        final android.os.Handler main = new android.os.Handler(
                android.os.Looper.getMainLooper());
        new Thread(new Runnable() {
            public void run() {
                String msg;
                boolean applied = false;
                try {
                    Object[] r = step(app, null);
                    msg = (String) r[0];
                    applied = ((Boolean) r[1]).booleanValue();
                } catch (Throwable t) {
                    msg = "补丁检查失败：" + t;
                }
                final String m = msg;
                final boolean a = applied;
                if (cb != null) {
                    main.post(new Runnable() {
                        public void run() {
                            cb.onDone(m, a);
                        }
                    });
                }
            }
        }, "astra-patch-check").start();
    }

    // ------------------------------------------------------------------ 主流程

    private static Object[] step(Context c, Object unused) throws Exception {
        int vc = Updater.appCode(c);
        String js = fetch(c, INDEX_URL);
        if (js == null) return new Object[]{"连不上补丁索引（网络或镜像问题）", Boolean.FALSE};

        JSONObject idx;
        try {
            idx = new JSONObject(js);
        } catch (Throwable t) {
            return new Object[]{"补丁索引格式不对", Boolean.FALSE};
        }
        if (!KEY_ID.equals(idx.optString("keyId", ""))) {
            return new Object[]{"补丁密钥版本不匹配，跳过", Boolean.FALSE};
        }
        JSONArray arr = idx.optJSONArray("patches");
        if (arr == null || arr.length() == 0) return new Object[]{"暂无补丁", Boolean.FALSE};

        String dev = AstraFeedback.deviceId(c);
        JSONObject pick = null;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject p = arr.optJSONObject(i);
            if (p == null) continue;
            int min = p.optInt("minVc", 0);
            int max = p.optInt("maxVc", 999999);
            if (vc < min || vc > max) continue;
            if (!rolled(p, dev)) continue;
            if (p.optString("id", "").equals(PatchStore.lastId(c))) continue;  // 已经装过
            pick = p;
            break;
        }
        if (pick == null) return new Object[]{"没有适用于当前版本的补丁", Boolean.FALSE};

        String id = pick.optString("id", "");
        String file = pick.optString("file", "");
        String want = pick.optString("sha256", "");
        String sig = pick.optString("sig", "");
        if (file.length() == 0 || want.length() == 0 || sig.length() == 0) {
            return new Object[]{"补丁索引缺字段，跳过", Boolean.FALSE};
        }

        String base = INDEX_URL.substring(0, INDEX_URL.lastIndexOf('/') + 1);
        byte[] body = fetchBytes(c, base + file);
        if (body == null) return new Object[]{"补丁文件下载失败", Boolean.FALSE};
        if (body.length > 64 * 1024) return new Object[]{"补丁文件异常（过大）", Boolean.FALSE};

        String got = sha256(body);
        if (!got.equalsIgnoreCase(want)) {
            report(c, id, false, "sha256 不匹配", false);
            return new Object[]{"补丁校验失败（sha256），已丢弃", Boolean.FALSE};
        }
        if (!verify(body, sig)) {
            report(c, id, false, "签名无效", false);
            return new Object[]{"补丁签名无效，已丢弃", Boolean.FALSE};
        }

        JSONObject patch = new JSONObject(new String(body, "UTF-8"));
        JSONObject valid = PatchStore.validate(patch.optJSONArray("ops"));
        if (valid == null || valid.length() == 0) {
            report(c, id, false, "ops 未通过白名单", false);
            return new Object[]{"补丁内容不在允许范围内，已丢弃", Boolean.FALSE};
        }

        JSONObject meta = new JSONObject();
        meta.put("id", id);
        meta.put("title", patch.optString("title", ""));
        meta.put("reason", patch.optString("reason", ""));
        meta.put("confidence", patch.optDouble("confidence", 0));
        meta.put("vc", vc);

        boolean ok = PatchStore.apply(c, meta, valid);
        if (!ok) {
            report(c, id, false, "落库失败", false);
            return new Object[]{"补丁没装进去（写入失败）", Boolean.FALSE};
        }
        report(c, id, true, "applied", false);
        return new Object[]{"已应用补丁：" + patch.optString("title", id), Boolean.TRUE};
    }

    /** 灰度：0~100。按设备 id 的哈希取模，同一台机器每次都落在同一档。 */
    private static boolean rolled(JSONObject p, String dev) {
        int rollout = p.optInt("rollout", 100);
        if (rollout >= 100) return true;
        int h = Math.abs(dev.hashCode()) % 100;
        return h < rollout;
    }

    // ------------------------------------------------------------------ 校验

    private static boolean verify(byte[] data, String sigB64) {
        try {
            byte[] der = Base64.decode(PUB_B64, Base64.NO_WRAP);
            PublicKey key = KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(der));
            Signature s = Signature.getInstance("SHA256withRSA");
            s.initVerify(key);
            s.update(data);
            return s.verify(Base64.decode(sigB64, Base64.NO_WRAP));
        } catch (Throwable t) {
            return false;
        }
    }

    static String sha256(byte[] b) {
        try {
            java.security.MessageDigest d = java.security.MessageDigest.getInstance("SHA-256");
            byte[] h = d.digest(b);
            StringBuilder sb = new StringBuilder(h.length * 2);
            for (byte x : h) sb.append(String.format("%02x", x & 0xFF));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    // ------------------------------------------------------------------ 回报

    private static void report(Context c, String patchId, boolean ok, String msg, boolean rolledBack) {
        try {
            String hub = AstraFeedback.hub(c);
            if (hub.length() == 0) return;
            JSONObject b = new JSONObject();
            b.put("deviceId", AstraFeedback.deviceId(c));
            b.put("patch", patchId);
            b.put("vc", Updater.appCode(c));
            b.put("ver", Updater.appVersion(c));
            b.put("ok", ok);
            b.put("msg", msg);
            b.put("rolled", rolledBack);
            AstraFeedback.post(hub + "/api/patch/result", b.toString());
        } catch (Throwable t) {
            AstraLog.event(c, "patch report failed · " + t);
        }
    }

    // ------------------------------------------------------------------ 网络

    private static String[] tries(Context c) {
        String mirror = PatchStore.feedMirror(c);
        List<String> l = new ArrayList<String>();
        if (mirror.length() > 0 && INDEX_URL.startsWith("https://")) {
            l.add(mirror + (mirror.endsWith("/") ? "" : "/") + INDEX_URL);
        }
        l.add(CDN + "patches/index.json");
        l.add(INDEX_URL);
        l.add("https://ghproxy.net/" + INDEX_URL);
        return l.toArray(new String[0]);
    }

    /** raw 上的文件在 jsDelivr 上有个对应镜像路径，先走它。 */
    private static String cdnOf(String url) {
        return url.startsWith(RAW) ? CDN + url.substring(RAW.length()) : null;
    }

    private static String fetch(Context c, String url) {
        byte[] b = fetchBytes(c, url);
        if (b == null) return null;
        try {
            return new String(b, "UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] fetchBytes(Context c, String url) {
        List<String> list = new ArrayList<String>();
        String cdn = cdnOf(url);
        if (cdn != null) list.add(cdn);
        if (url.equals(INDEX_URL)) {
            for (String u : tries(c)) if (!list.contains(u)) list.add(u);
        } else {
            list.add(url);
            list.add("https://ghproxy.net/" + url);
        }
        for (String u : list) {
            byte[] b = get(u);
            if (b != null && b.length > 0) return b;
        }
        return null;
    }

    private static byte[] get(String url) {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            conn = Net.open(url);
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", WorkshopStore.UA);
            if (conn.getResponseCode() != 200) return null;
            in = conn.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 512 * 1024) return null;
                bo.write(buf, 0, n);
            }
            return bo.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            WorkshopStore.close(in);
            if (conn != null) conn.disconnect();
        }
    }
}