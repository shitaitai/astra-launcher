package com.local.waylith.port;

import android.app.Activity;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;

/**
 * 9.6 · 检查启动器本体的新版本。
 *
 * 中转站 /api/version 返回作者当前发的最新包（vc / 版本名 / APK 地址）。
 * 本地 vc 比它小就提示去下载；一样就回一句"已是最新"。整包 1.8G，所以只给链接，不自动下。
 */
final class VersionCheck {

    private VersionCheck() {}

    static int localVc(Activity a) {
        try {
            PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            return (int) (pi.versionCode & 0x7fffffff);
        } catch (Throwable t) {
            return 0;
        }
    }

    static String localVer(Activity a) {
        try {
            PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            return pi.versionName == null ? "?" : pi.versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    static void check(final Activity a, final boolean quiet) {
        final String hub = ModFeed.base(a);
        final int vc = localVc(a);
        final String ver = localVer(a);
        new Thread(new Runnable() {
            public void run() {
                String err = null;
                JSONObject o = null;
                HttpURLConnection conn = null;
                InputStream in = null;
                try {
                    conn = Net.open(hub + "/api/version");
                    conn.setConnectTimeout(12000);
                    conn.setReadTimeout(15000);
                    conn.setRequestProperty("User-Agent", WorkshopStore.UA);
                    int code = conn.getResponseCode();
                    if (code != 200) throw new Exception("HTTP " + code);
                    in = conn.getInputStream();
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        bo.write(buf, 0, n);
                        if (bo.size() > 256 * 1024) break;
                    }
                    o = new JSONObject(new String(bo.toByteArray(), "UTF-8"));
                } catch (Throwable t) {
                    err = String.valueOf(t.getMessage());
                } finally {
                    try { if (in != null) in.close(); } catch (Throwable ignore) {}
                    if (conn != null) conn.disconnect();
                }
                final JSONObject jo = o;
                final String fail = err;
                a.runOnUiThread(new Runnable() {
                    public void run() {
                        if (fail != null) {
                            if (!quiet) {
                                P5.dlg(a).setTitle("检查更新")
                                        .setMessage("连不上中转站：" + fail + "\n\n当前版本 " + ver
                                                + "（vc" + vc + "）")
                                        .setPositiveButton("知道了", null)
                                        .show();
                            }
                            return;
                        }
                        int rvc = jo.optInt("vc", 0);
                        String rver = jo.optString("ver", "");
                        String url = jo.optString("url", "");
                        String notes = jo.optString("notes", "");
                        if (rvc <= vc) {
                            P5.dlg(a).setTitle("检查更新")
                                    .setMessage("已是最新版本 " + ver + "（vc" + vc + "）。")
                                    .setPositiveButton("好", null)
                                    .show();
                            AstraLog.event(a, "version check · up to date " + vc);
                            return;
                        }
                        StringBuilder m = new StringBuilder();
                        m.append("当前 ").append(ver).append("（vc").append(vc).append("）\n");
                        m.append("最新 ").append(rver).append("（vc").append(rvc).append("）\n");
                        if (notes.length() > 0) m.append('\n').append(notes).append('\n');
                        m.append("\n整包比较大，会用浏览器下载。");
                        P5.dlg(a).setTitle("有新版本").setMessage(m.toString())
                                .setPositiveButton("去下载", new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface d, int w) {
                                        String u = jo.optString("url", "");
                                        if (u.length() == 0) {
                                            toast(a, "服务器没给下载地址");
                                            return;
                                        }
                                        if (!u.startsWith("http")) {
                                            String h = ModFeed.base(a);
                                            u = h + (u.startsWith("/") ? u : "/" + u);
                                        }
                                        try {
                                            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u)));
                                        } catch (Throwable t) {
                                            toast(a, "打不开浏览器：" + t.getMessage());
                                        }
                                    }
                                })
                                .setNegativeButton("以后再说", null)
                                .show();
                        AstraLog.event(a, "version check · new " + rvc);
                    }
                });
            }
        }).start();
    }

    private static void toast(Activity a, String s) {
        try { Toast.makeText(a, s, Toast.LENGTH_SHORT).show(); } catch (Throwable ignore) {}
    }
}