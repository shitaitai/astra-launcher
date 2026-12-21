package com.local.waylith.port;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * 8.2 · 联网更新（读 GitHub 仓库的 Releases）
 *
 * 流程：GET /repos/{owner}/{repo}/releases/latest → 比版本号 → 下 APK → 调系统安装器。
 * 仓库地址可改（存 SharedPreferences），换仓库不用重装。
 * 没有 Releases 时退一步读仓库根目录的 version.json。
 */
final class Updater {

    interface Cb {
        /** 有更新 */
        void onUpdate(String version, String changelog, String apkUrl);

        /** 已是最新 / 查不到 */
        void onIdle(String msg);

        /** 进度：0..1，phase 是人话 */
        void onProgress(float p, String phase);
    }

    private Updater() { }

    static String appVersion(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionName == null ? "0" : pi.versionName;
        } catch (Throwable t) {
            return "0";
        }
    }

    static int appCode(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** "owner/repo" 或完整 GitHub 链接都能吃。 */
    static String normalizeRepo(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        s = s.replace("https://", "").replace("http://", "").replace("www.", "");
        s = s.replace("github.com/", "");
        int cut = s.indexOf('?');
        if (cut > 0) s = s.substring(0, cut);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".git")) s = s.substring(0, s.length() - 4);
        String[] p = s.split("/");
        if (p.length >= 2) return p[0] + "/" + p[1];
        return s;
    }

    static String repoUrl(String repo) {
        return "https://github.com/" + repo;
    }

    /** 远端版本是否比本地新。只比数字，忽略前缀 v。 */
    static boolean newer(String remote, String local) {
        int[] a = nums(remote), b = nums(local);
        int n = Math.max(a.length, b.length);
        for (int i = 0; i < n; i++) {
            int x = i < a.length ? a[i] : 0;
            int y = i < b.length ? b[i] : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    private static int[] nums(String s) {
        if (s == null) return new int[0];
        String t = s.trim().toLowerCase(Locale.US);
        if (t.startsWith("v")) t = t.substring(1);
        String[] parts = t.split("[^0-9]+");
        int cnt = 0;
        for (String p : parts) if (p.length() > 0) cnt++;
        int[] out = new int[cnt];
        int i = 0;
        for (String p : parts) {
            if (p.length() == 0) continue;
            try { out[i++] = Integer.parseInt(p); } catch (Throwable t2) { out[i++] = 0; }
        }
        return out;
    }

    /** 后台线程调用。 */
    static void check(final Context c, final String repoRaw, final Cb cb) {
        final String repo = normalizeRepo(repoRaw);
        new Thread(new Runnable() {
            public void run() {
                if (repo.length() == 0 || repo.indexOf('/') < 0) {
                    cb.onIdle("仓库地址要写成 owner/repo");
                    return;
                }
                String local = appVersion(c);
                String api = "https://api.github.com/repos/" + repo + "/releases/latest";
                String js = get(api);
                if (js != null) {
                    try {
                        JSONObject o = new JSONObject(js);
                        String tag = o.optString("tag_name", "");
                        String body = o.optString("body", "");
                        String url = "";
                        JSONArray assets = o.optJSONArray("assets");
                        if (assets != null) {
                            for (int i = 0; i < assets.length(); i++) {
                                JSONObject a = assets.optJSONObject(i);
                                if (a == null) continue;
                                String n = a.optString("name", "");
                                String u = a.optString("browser_download_url", "");
                                if (n.toLowerCase(Locale.US).endsWith(".apk")) { url = u; break; }
                            }
                        }
                        if (tag.length() > 0 && newer(tag, local) && url.length() > 0) {
                            cb.onUpdate(tag, body, url);
                            return;
                        }
                        if (tag.length() > 0 && !newer(tag, local)) {
                            cb.onIdle("已是最新（远端 " + tag + " / 本地 " + local + "）");
                            return;
                        }
                        if (tag.length() > 0 && url.length() == 0) {
                            cb.onIdle("远端 " + tag + " 比本地新，但 Release 里没挂 .apk");
                            return;
                        }
                    } catch (Throwable ignore) {
                    }
                }
                // 退路：仓库根 version.json。直连不通时走 ghproxy 镜像（和工坊取数同一套办法）。
                // 9.4 · 补丁可以指定 feed.mirror，排在直连后面当第一条退路
                String patched = PatchStore.feedMirror(c);
                String[] prefixes = patched.length() > 0
                        ? new String[]{"", patched + (patched.endsWith("/") ? "" : "/"), "https://ghproxy.net/"}
                        : new String[]{"", "https://ghproxy.net/"};
                String[] branches = {"main", "master"};
                for (String pre : prefixes) {
                    for (String br : branches) {
                        String raw = pre + "https://raw.githubusercontent.com/" + repo + "/" + br + "/version.json";
                        String vj = get(raw);
                        if (vj == null) continue;
                        try {
                            JSONObject o = new JSONObject(vj);
                            String ver = o.optString("version", "");
                            String apk = o.optString("apk", o.optString("url", ""));
                            String log = o.optString("changelog", "");
                            if (ver.length() == 0) continue;
                            if (newer(ver, local) && apk.length() > 0) cb.onUpdate(ver, log, apk);
                            else cb.onIdle("已是最新（远端 " + ver + " / 本地 " + local + "）");
                            return;
                        } catch (Throwable ignore) {
                        }
                    }
                }
                cb.onIdle("连不上 GitHub（检查网络或仓库地址）");
            }
        }, "astra-update-check").start();
    }

    /** 后台线程下载 APK 到分享目录，返回文件；失败 null。 */
    static File download(Context c, String url, String version, Cb cb) {
        HttpURLConnection conn = null;
        InputStream in = null;
        OutputStream out = null;
        try {
            File dir = AstraFiles.shareDir(c);
            File dst = new File(dir, "Astra-" + version + ".apk");
            // 已有旧文件也要先验能不能当安装包用，残包不能直接拿去装
            if (dst.isFile() && dst.length() > 1024 * 1024) {
                if (apkOk(c, dst)) return dst;
                dst.delete();
            }
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", WorkshopStore.UA);
            if (conn.getResponseCode() != 200) return null;
            long total = conn.getContentLength();
            if (total <= 0) {
                String cl = conn.getHeaderField("Content-Length");
                if (cl != null) {
                    try {
                        total = Long.parseLong(cl.trim());
                    } catch (Throwable ignore) {
                    }
                }
            }
            in = conn.getInputStream();
            out = new FileOutputStream(dst);
            byte[] buf = new byte[96 * 1024];
            long got = 0;
            int n;
            long last = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                got += n;
                long now = System.currentTimeMillis();
                if (now - last > 260) {
                    last = now;
                    cb.onProgress(total > 0 ? (float) got / total : -1f,
                            "下载更新 " + HubUi.fmtSize(got)
                                    + (total > 0 ? " / " + HubUi.fmtSize(total) : ""));
                }
            }
            out.flush();
            out.close();
            out = null;
            // 完整性：声明了长度就必须一个字节不差，否则删掉重来（残包拿去装必报「解析包错误」）
            if (total > 0 && got != total) {
                dst.delete();
                return null;
            }
            if (got < 1024 * 1024) { dst.delete(); return null; }
            // 结构校验：能被系统当作安装包解析出来，才算下完整了
            if (!apkOk(c, dst)) {
                dst.delete();
                return null;
            }
            return dst;
        } catch (Throwable t) {
            return null;
        } finally {
            WorkshopStore.close(in);
            WorkshopStore.close(out);
            if (conn != null) conn.disconnect();
        }
    }

    /** 能不能被系统当成安装包解析（截断 / 未下载完 / 不是 APK 都会返回 false）。 */
    private static boolean apkOk(Context c, File apk) {
        try {
            if (apk == null || !apk.isFile() || apk.length() < 1024 * 1024) return false;
            android.content.pm.PackageManager pm = c.getPackageManager();
            android.content.pm.PackageInfo pi =
                    pm.getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            return pi != null && pi.packageName != null && pi.packageName.length() > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 拉起系统安装器（content:// 走自家 Provider，不用 FileProvider）。 */
    static boolean install(Activity a, File apk) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                if (!a.getPackageManager().canRequestPackageInstalls()) {
                    try {
                        Intent s = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + a.getPackageName()));
                        a.startActivity(s);
                    } catch (Throwable ignore) {
                    }
                }
            }
            Uri u = AstraFiles.stage(a, apk);
            if (u == null) return false;
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String get(String url) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(12000);
            c.setReadTimeout(12000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", WorkshopStore.UA);
            c.setRequestProperty("Accept", "application/vnd.github+json,application/json,*/*");
            if (c.getResponseCode() != 200) return null;
            return WorkshopStore.readAll(c.getInputStream());
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
