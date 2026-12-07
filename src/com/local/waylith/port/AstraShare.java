package com.local.waylith.port;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import java.io.File;
import java.util.List;

/**
 * 7.5 · 一键发到 QQ：把文件（兼容报告 zip / 排序 xml）用 content:// 直接递给 QQ，
 * 没装 QQ 时退回系统分享面板。
 */
public class AstraShare {

    private static final String QQ = "com.tencent.mobileqq";
    private static final String QQ_LITE = "com.tencent.qqlite";
    private static final String TIM = "com.tencent.tim";

    /** @return true 表示已经跳到 QQ（或选择器），false 表示彻底发不出去 */
    public static boolean toQq(Activity a, File f, String title) {
        if (a == null || f == null || !f.isFile()) {
            Toast.makeText(a, "文件还没准备好", Toast.LENGTH_SHORT).show();
            return false;
        }
        try {
            Uri u = AstraFiles.stage(a, f);
            if (u == null) {
                Toast.makeText(a, "准备文件失败（cache 写不进去）", Toast.LENGTH_LONG).show();
                return false;
            }
            String mime = a.getContentResolver().getType(u);
            if (mime == null) mime = "application/octet-stream";

            // QQ 的收件入口没按 zip 登记，resolveActivity 会落空；直接查它能接 SEND 的 Activity，
            // 拿到组件名后显式跳转，这样才是一键直达而不是又弹一层面板。
            String[] types = new String[]{mime, "application/octet-stream", "*/*"};
            for (String type : types) {
                Intent probe = base(a, u, type, title);
                java.util.List<android.content.pm.ResolveInfo> list =
                        a.getPackageManager().queryIntentActivities(probe, 0);
                for (android.content.pm.ResolveInfo ri : list) {
                    String pkg = ri.activityInfo.packageName;
                    if (!QQ.equals(pkg) && !QQ_LITE.equals(pkg) && !TIM.equals(pkg)) continue;
                    Intent i = base(a, u, type, title);
                    i.setComponent(new android.content.ComponentName(pkg, ri.activityInfo.name));
                    try {
                        a.startActivity(i);
                        AstraLog.event(a, "share→" + pkg + "/" + ri.activityInfo.name
                                + " (" + type + ") · " + f.getName());
                        return true;
                    } catch (Throwable t) {
                        AstraLog.event(a, "share hit " + pkg + " failed · " + t);
                    }
                }
            }

            // 包可见性 / 厂商裁剪可能让上面的查询列表为空，但 startActivity 本身不受影响：
            // 直接带 package 发一次，仍然能落到 QQ 的收件 Activity。
            for (String pkg : new String[]{QQ, QQ_LITE, TIM}) {
                for (String type : types) {
                    try {
                        Intent i = base(a, u, type, title);
                        i.setPackage(pkg);
                        a.startActivity(i);
                        AstraLog.event(a, "share→" + pkg + " (" + type + ") · " + f.getName());
                        return true;
                    } catch (Throwable ignored) {
                    }
                }
            }

            // 没装 QQ：给系统面板，用户自己挑微信 / 文件管理器
            Intent i = base(a, u, mime, title);
            a.startActivity(Intent.createChooser(i, "发送文件"));
            AstraLog.event(a, "share→chooser · " + f.getName());
            return true;
        } catch (Throwable t) {
            AstraLog.event(a, "share failed · " + t);
            Toast.makeText(a, "发送失败：" + t, Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private static Intent base(Activity a, Uri u, String mime, String title) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType(mime);
        i.putExtra(Intent.EXTRA_STREAM, u);
        i.putExtra(Intent.EXTRA_SUBJECT, title);
        i.putExtra(Intent.EXTRA_TEXT, title + "\n由 Astra 生成，直接发回给作者即可。");
        i.putExtra("title", title);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return i;
    }

    /** 多文件版本（目前没用，留给以后把排序 + 报告一起发）。 */
    public static boolean toQqMulti(Activity a, List<File> fs, String title) {
        if (fs == null || fs.isEmpty()) return false;
        try {
            java.util.ArrayList<Uri> us = new java.util.ArrayList<Uri>();
            for (File f : fs) {
                Uri u = AstraFiles.stage(a, f);
                if (u != null) us.add(u);
            }
            if (us.isEmpty()) return false;
            Intent i = new Intent(Intent.ACTION_SEND_MULTIPLE);
            i.setType("*/*");
            i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, us);
            i.putExtra(Intent.EXTRA_SUBJECT, title);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(Intent.createChooser(i, "发送给作者"));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
