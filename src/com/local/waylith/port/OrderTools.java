package com.local.waylith.port;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class OrderTools {
    private static Button bubble;

    /** packageId 提取正则：原来每次调用都重新编译，提到类级只编一次。 */
    private static final Pattern P_PACKAGE_ID = Pattern.compile(
            "<packageId>\\s*([^<\\s]+)\\s*</packageId>", Pattern.CASE_INSENSITIVE);

    private OrderTools() { }

    public static void inject(final Activity act) {
        try {
            if (act == null || act.isFinishing()) return;
            if (bubble != null && bubble.getParent() != null) return;
            final Button b = new Button(act);
            b.setText("排序");
            b.setTextSize(11);
            b.setTextColor(Color.parseColor("#04121C"));
            GradientDrawable g = new GradientDrawable();
            g.setColor(Color.parseColor("#2FE6FF"));
            g.setCornerRadius(48);
            b.setBackground(g);
            b.setAlpha(0.92f);
            bubble = b;
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { menu(act); }
            });
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(act, 52), dp(act, 52));
            lp.gravity = Gravity.TOP | Gravity.END;
            lp.topMargin = dp(act, 96);
            lp.rightMargin = dp(act, 8);
            ((ViewGroup) act.getWindow().getDecorView()).addView(b, lp);
        } catch (Throwable t) {
            android.util.Log.i("AstraOrder", "inject fail " + t);
        }
    }

    private static int dp(Activity a, int v) {
        return (int) (v * a.getResources().getDisplayMetrics().density + 0.5f);
    }

    private static void toast(final Activity a, final String s) {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            public void run() { Toast.makeText(a, s, Toast.LENGTH_LONG).show(); }
        });
    }

    private static File cfgFile(Activity a) {
        return new File(a.getExternalFilesDir(null),
                "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml");
    }

    private static File modsDir(Activity a) {
        return new File(a.getExternalFilesDir(null), "game/Mods");
    }

    private static String read(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return bo.toString("UTF-8");
        } catch (Throwable t) { return null; }
    }

    private static boolean write(File f, String s) {
        try {
            File p = f.getParentFile();
            if (p != null) p.mkdirs();
            FileOutputStream o = new FileOutputStream(f);
            o.write(s.getBytes("UTF-8"));
            o.close();
            return true;
        } catch (Throwable t) { return false; }
    }

    private static int countIds(String xml) {
        return xml == null ? 0 : xml.split("<li>").length - 1;
    }

    private static void menu(final Activity a) {
        final String[] items = { "模组管理（启用/排序/方案）", "导出当前排序", "导入排序文件", "保存当前排序", "清理未启用模组", "清除缓存" };
        new AlertDialog.Builder(a).setTitle("排序工具").setItems(items,
            new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    if (w == 0) openModTools(a);
                    else if (w == 1) exportOrder(a);
                    else if (w == 2) pickImport(a);
                    else if (w == 3) saveOrder(a);
                    else if (w == 4) prune(a);
                    else clearCache(a);
                }
            }).show();
    }

    private static void openModTools(Activity a) {
        try {
            a.startActivity(new android.content.Intent(a, ModToolsActivity.class));
        } catch (Throwable t) {
            toast(a, "打不开模组管理：" + t.getMessage());
        }
    }

    private static void exportOrder(Activity a) {
        File cfg = cfgFile(a);
        if (!cfg.isFile()) { toast(a, "找不到 ModsConfig.xml"); return; }
        String xml = read(cfg);
        if (xml == null) { toast(a, "读取失败"); return; }
        File out = new File(new File("/sdcard/Download"),
                "排序_" + new SimpleDateFormat("MMdd_HHmm").format(new Date()) + ".xml");
        if (write(out, xml)) toast(a, "已导出 " + countIds(xml) + " 个到\n" + out.getAbsolutePath());
        else toast(a, "导出失败");
    }

    private static void pickImport(final Activity a) {
        File dl = new File("/sdcard/Download");
        final List<File> xmls = new ArrayList<File>();
        File[] fs = dl.listFiles();
        if (fs != null) for (File f : fs) {
            if (f.isFile() && f.getName().toLowerCase().endsWith(".xml") && f.getName().startsWith("排序")) xmls.add(f);
        }
        if (xmls.isEmpty()) { toast(a, "Download 里没有「排序_*.xml」"); return; }
        String[] names = new String[xmls.size()];
        for (int i = 0; i < xmls.size(); i++) names[i] = xmls.get(i).getName();
        new AlertDialog.Builder(a).setTitle("选择要导入的排序").setItems(names,
            new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { applyOrder(a, xmls.get(w)); }
            }).show();
    }

    private static void applyOrder(Activity a, File src) {
        String xml = read(src);
        if (xml == null || !xml.contains("<li>")) { toast(a, "不是排序文件"); return; }
        if (write(cfgFile(a), xml)) toast(a, "已导入 " + countIds(xml) + " 个模组");
        else toast(a, "写入失败");
    }

    private static void saveOrder(Activity a) {
        String xml = read(cfgFile(a));
        if (xml == null) { toast(a, "读不到当前排序"); return; }
        File out = new File(new File("/sdcard/Download"),
                "排序_" + new SimpleDateFormat("MMdd_HHmm").format(new Date()) + ".xml");
        if (write(out, xml)) toast(a, "已保存到 Download/\n" + out.getName() + "（" + countIds(xml) + " 个）");
        else toast(a, "保存失败");
    }

    private static void prune(final Activity a) {
        final String xml = read(cfgFile(a));
        if (xml == null) { toast(a, "读不到 ModsConfig.xml"); return; }
        File mods = modsDir(a);
        if (!mods.isDirectory()) { toast(a, "找不到 game/Mods"); return; }
        final List<File> del = new ArrayList<File>();
        final List<String> skip = new ArrayList<String>();
        File[] subs = mods.listFiles();
        if (subs != null) for (File d : subs) {
            if (!d.isDirectory()) continue;
            String pid = packageId(d);
            if (pid == null) { skip.add(d.getName()); continue; }
            if (!xml.contains("<li>" + pid + "</li>")) del.add(d);
        }
        new AlertDialog.Builder(a).setTitle("清理未启用的模组")
            .setMessage("将删除：" + del.size() + " 个\n跳过（识别不到，保留）：" + skip.size() + " 个")
            .setPositiveButton("确认删除", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    int n = 0;
                    for (File f : del) if (rmTree(f)) n++;
                    toast(a, "已删除 " + n + " 个");
                }
            }).setNegativeButton("取消", null).show();
    }

    private static String packageId(File modDir) {
        File about = null;
        File[] kids = modDir.listFiles();
        if (kids == null) return null;
        for (File k : kids) if (k.isDirectory() && k.getName().equalsIgnoreCase("about")) { about = k; break; }
        if (about == null) return null;
        File xml = null;
        File[] ak = about.listFiles();
        if (ak == null) return null;
        for (File f : ak) if (f.isFile() && f.getName().equalsIgnoreCase("about.xml")) { xml = f; break; }
        if (xml == null) return null;
        String txt = read(xml);
        if (txt == null) return null;
        Matcher m = P_PACKAGE_ID.matcher(txt);
        return m.find() ? m.group(1).trim() : null;
    }

    private static boolean rmTree(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) rmTree(k);
        }
        return f.delete();
    }

    private static void clearCache(final Activity a) {
        new AlertDialog.Builder(a).setTitle("清除缓存？")
            .setMessage("会删除 game/Mods 下所有模组，以及 ModsConfig.xml。\n你保存的排序 xml 不受影响。")
            .setPositiveButton("确认清除", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    int n = 0;
                    File[] subs = modsDir(a).listFiles();
                    if (subs != null) for (File f : subs) if (rmTree(f)) n++;
                    File cfg = cfgFile(a);
                    if (cfg.isFile() && cfg.delete()) n++;
                    toast(a, "已清除 " + n + " 项");
                }
            }).setNegativeButton("取消", null).show();
    }
}
