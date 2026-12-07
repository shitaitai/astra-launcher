package com.local.waylith.port;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.UUID;

/**
 * 9.4 · 兼容性反馈：把本机的兼容报告打包成一份蒸馏文本，交给中转站，
 * 然后直接打开服务器上的诊断对话页。
 *
 * 三件事说清楚：
 *   - 只发 CompatReport 的蒸馏结果（约 6 KB），不发 Player.log 原文（动辄 5 MB，也带不动）
 *   - deviceId 是随机的、只存在本机，用于「每台设备每天一份报告」的限流，不关联任何账号
 *   - 报告在本机也落一份盘，服务器挂了玩家手里还有东西
 */
final class AstraFeedback {

    /** 中转站地址。空字符串 = 关闭联网反馈，只保留本地导出。 */
    static final String DEF_HUB = "https://frp-boy.com:37429";

    /**
     * 公网地址的可换信道：harbor 地址写在仓库根目录的 hub.txt。
     * 换服务器 / 换隧道只改这一个文件，手机上不用重装 APK。
     */
    static final String[] HUB_CHANNELS = {
            "https://cdn.jsdelivr.net/gh/shitaitai/astra-launcher@main/hub.txt",
            "https://raw.githubusercontent.com/shitaitai/astra-launcher/main/hub.txt",
            "https://ghproxy.net/https://raw.githubusercontent.com/shitaitai/astra-launcher/main/hub.txt"
    };

    private static final String PREFS = "astra_feedback";
    private static final String K_HUB = "hub";
    private static final String K_REMOTE = "hub_remote";
    private static final String K_DEV = "device_id";
    private static final String K_LAST_URL = "last_url";

    interface Cb {
        void onDone(boolean ok, String msg, String url);
    }

    private AstraFeedback() {}


    // ------------------------------------------------------------------ 配置

    static String hub(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String s = norm(sp.getString(K_HUB, ""));
        if (s.length() > 0) return s;                       // 本机覆盖优先（调试/自建服务器）
        s = norm(sp.getString(K_REMOTE, ""));
        if (s.length() > 0) return s;                       // 最近一次从 hub.txt 拿到的
        return norm(DEF_HUB);
    }

    private static String norm(String s) {
        if (s == null) return "";
        s = s.trim();
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /**
     * 拉一次 hub.txt 换地址。失败就继续用缓存，不打断任何流程。
     * 只在后台线程调，最多 8 秒。
     */
    static String refreshHub(Context c) {
        for (String ch : HUB_CHANNELS) {
            byte[] b = getBytes(ch);
            if (b == null || b.length == 0 || b.length > 512) continue;
            try {
                String s = norm(new String(b, "UTF-8"));
                int nl = s.indexOf('\n');
                if (nl > 0) s = norm(s.substring(0, nl));
                if (s.startsWith("https://") || s.startsWith("http://")) {
                    c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                            .putString(K_REMOTE, s).apply();
                    return s;
                }
            } catch (Throwable ignore) {
            }
        }
        return hub(c);
    }

    private static byte[] getBytes(String url) {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            conn = Net.open(url);
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", WorkshopStore.UA);
            if (conn.getResponseCode() != 200) return null;
            in = conn.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > 1024) break;
            }
            return bo.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            WorkshopStore.close(in);
            if (conn != null) conn.disconnect();
        }
    }

    static void setHub(Context c, String hub) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(K_HUB, hub == null ? "" : hub.trim()).apply();
    }

    static String lastUrl(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_LAST_URL, "");
    }

    /** 稳定设备 id：首次生成后不再变，卸载重装才会换。 */
    static String deviceId(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String v = sp.getString(K_DEV, "");
        if (v != null && v.length() >= 8) return v;
        String raw = "";
        try {
            raw = android.provider.Settings.Secure.getString(
                    c.getContentResolver(), android.provider.Settings.Secure.ANDROID_ID);
        } catch (Throwable ignore) {
        }
        String seed = (raw == null ? "" : raw) + "|" + c.getPackageName()
                + "|" + UUID.randomUUID().toString();
        v = PatchCenter.sha256(seed.getBytes()).substring(0, 24);
        sp.edit().putString(K_DEV, v).apply();
        return v;
    }

    // ------------------------------------------------------------------ 主流程

    /** 玩家点「兼容性反馈」：后台打包上传，成功后跳浏览器。 */
    static void start(final Activity a, final String note, final Cb cb) {
        final String hub = refreshHub(a);
        final String dev = deviceId(a);
        final android.os.Handler main = new android.os.Handler(
                android.os.Looper.getMainLooper());
        toast(a,"正在打包兼容报告…");

        new Thread(new Runnable() {
            public void run() {
                String msg;
                boolean ok = false;
                String url = "";
                try {
                    String text = CompatReport.text(a, "玩家反馈", note);
                    java.io.File local = CompatReport.write(a, "玩家反馈", note);  // 本地也留一份

                    if (hub.length() == 0) {
                        msg = "报告已存到本机：" + (local == null ? "logs/" : local.getName());
                    } else {
                        JSONObject b = new JSONObject();
                        b.put("report", text);
                        b.put("note", note == null ? "" : note);
                        b.put("deviceId", dev);
                        b.put("vc", Updater.appCode(a));
                        b.put("ver", Updater.appVersion(a));
                        JSONObject d = new JSONObject();
                        d.put("model", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
                        d.put("sdk", android.os.Build.VERSION.SDK_INT);
                        b.put("device", d);

                        String resp = post(hub + "/api/report", b.toString());
                        JSONObject r = resp == null ? null : new JSONObject(resp);
                        if (r == null) {
                            msg = "传不到服务器，报告已存本机：" + (local == null ? "logs/" : local.getName());
                        } else if (r.optBoolean("ok", false)) {
                            url = r.optString("chatUrl", "");
                            if (url.length() == 0 && r.optString("sid", "").length() > 0) {
                                url = hub + "/f/" + r.optString("sid", "");
                            }
                            ok = true;
                            msg = "报告已上传，正在打开诊断对话";
                            a.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                                    .putString(K_LAST_URL, url).apply();
                        } else {
                            msg = r.optString("error", "服务器拒绝了这份报告");
                        }
                    }
                } catch (Throwable t) {
                    msg = "反馈失败：" + t;
                }
                final String m = msg;
                final boolean o = ok;
                final String u = url;
                main.post(new Runnable() {
                    public void run() {
                        if (o && u.length() > 0) open(a, u);
                        toast(a,m);
                        if (cb != null) cb.onDone(o, m, u);
                    }
                });
            }
        }, "astra-feedback").start();
    }

    private static void toast(final Activity a, final String s) {
        if (a == null) return;
        try {
            a.runOnUiThread(new Runnable() {
                public void run() {
                    android.widget.Toast.makeText(a, s, android.widget.Toast.LENGTH_SHORT).show();
                }
            });
        } catch (Throwable ignore) {
        }
    }

    static void open(Context c, String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable t) {
            AstraLog.event(c, "open feedback page failed · " + t);
        }
    }

    // ------------------------------------------------------------------ HTTP

    static String post(String url, String body) {
        HttpURLConnection conn = null;
        OutputStream out = null;
        InputStream in = null;
        try {
            conn = Net.open(url);
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(30000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("User-Agent", WorkshopStore.UA);
            out = conn.getOutputStream();
            out.write(body.getBytes("UTF-8"));
            out.flush();
            int code = conn.getResponseCode();
            in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (in == null) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > 256 * 1024) break;
            }
            return bo.toString("UTF-8");
        } catch (Throwable t) {
            return null;
        } finally {
            WorkshopStore.close(out);
            WorkshopStore.close(in);
            if (conn != null) conn.disconnect();
        }
    }
}