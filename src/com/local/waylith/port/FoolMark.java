package com.local.waylith.port;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.io.File;

/**
 * 7.8 傻瓜版：把「内置整合包已装好」的事实回填到首页。
 *
 * 为什么需要：傻瓜版的自动导入跑完会把临时 packs/pack.zip 删掉（省的再占 1.65 GB），
 * 但首页的「整合包」列表本来就是扫 packs 目录的，于是列表空、下面「整合包信息」全是「—」，
 * 用户看到的就是「装完了但启动器里没有包」。
 *
 * 这里只改文本，不动列表结构，避免和 2.6 的动态行冲突。
 */
final class FoolMark {

    private static volatile boolean busy = false;

    private FoolMark() {}

    /** 首页 800ms tick 里调用；没有内置包 / 没装好时是空操作。 */
    static void tick(final Activity a) {
        if (a == null || busy) return;
        busy = true;
        try {
            fill(a);
        } catch (Throwable ignore) {
        } finally {
            busy = false;
        }
    }

    private static void fill(Activity a) {
        File ext = a.getExternalFilesDir(null);
        if (ext == null) return;
        int mods = countDirs(new File(new File(ext, "game"), "Mods"));
        if (mods <= 0) return;

        ViewGroup deco = (ViewGroup) a.getWindow().getDecorView();

        // 模组落地了但移植处理还没跑完（没 game/port-setup.txt）时不要谎报「已装好」
        if (!new File(ext, "game/port-setup.txt").isFile()) {
            setHint(deco, "正在处理游戏文件 " + mods + " 个模组…（请停留本界面）");
            return;
        }
        int enabled = orderCount(ext);

        // 首页那行灰色提示：原来固定写「还没有导入游戏」，替换后要能继续刷新模组数
        setHint(deco, "内置包已装好 · " + mods + " 个模组 · 直接点 GO 开玩");

        // 右下「整合包信息」面板的键值行：把「—」换成真实状态
        setValue(deco, "整合包", "救世主rjw全种族（已随启动器装好）");
        setValue(deco, "大小", "1.65 GB · 已释放到 game/");
        setValue(deco, "模组数量", mods + " 个");
        setValue(deco, "排序文件", enabled > 0 ? ("救世主rjw全种族 · " + enabled + " 项") : "救世主rjw全种族（包内排序）");
        setValue(deco, "结论", "已就绪，不用选包也不用导入");
    }

    private static String readAll(File f) throws java.io.IOException {
        java.io.InputStream in = new java.io.FileInputStream(f);
        try {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            return new String(bo.toByteArray(), "UTF-8");
        } finally {
            try { in.close(); } catch (Throwable ignore) {}
        }
    }

    private static int countDirs(File d) {
        File[] fs = d == null ? null : d.listFiles();
        if (fs == null) return 0;
        int n = 0;
        for (File f : fs) if (f.isDirectory()) n++;
        return n;
    }

    private static int orderCount(File ext) {
        try {
            File cfg = new File(ext, "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml");
            if (!cfg.isFile()) return -1;
            String s = readAll(cfg);
            int n = 0, i = -1;
            while ((i = s.indexOf("<li>", i + 1)) != -1) n++;
            return n;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 提示行：原文是「还没有导入游戏」，被我们替换过之后也要继续跟着刷新。 */
    private static void setHint(ViewGroup root, String to) {
        for (TextView t : all(root)) {
            String s = String.valueOf(t.getText()).trim();
            if (!"还没有导入游戏".equals(s) && !s.startsWith("内置包已装好")
                    && !s.startsWith("正在处理游戏文件")) continue;
            if (!to.equals(s)) t.setText(to);
            return;
        }
    }

    /** 精确替换某个 TextView 的文本（用于提示行这类唯一文本）。 */    private static void setPlain(ViewGroup root, String from, String to) {
        TextView t = find(root, from);
        if (t == null) return;
        if (to.equals(String.valueOf(t.getText()))) return;
        t.setText(to);
    }

    /**
     * 键值行：找到文本正好是 label 的 TextView，再把它同一行里的另一个 TextView 改成 value。
     * 只认「一行里最多 3 个 TextView」的行，避免误改到面板标题。
     */
    private static void setValue(ViewGroup root, String label, String value) {
        for (TextView t : all(root)) {
            if (!label.equals(String.valueOf(t.getText()).trim())) continue;
            View p = (android.view.View) t.getParent();
            if (!(p instanceof ViewGroup)) continue;
            ViewGroup row = (ViewGroup) p;
            if (row.getChildCount() > 3) continue;
            TextView other = null;
            for (int i = 0; i < row.getChildCount(); i++) {
                View c = row.getChildAt(i);
                if (c instanceof TextView && c != t) {
                    other = (TextView) c;
                }
            }
            if (other == null) continue;
            if (value.equals(String.valueOf(other.getText()))) return;
            other.setText(value);
            return;
        }
    }

    private static TextView find(ViewGroup root, String text) {
        for (TextView t : all(root)) {
            if (text.equals(String.valueOf(t.getText()).trim())) return t;
        }
        return null;
    }

    private static java.util.ArrayList<TextView> all(ViewGroup root) {
        java.util.ArrayList<TextView> out = new java.util.ArrayList<TextView>();
        collect(root, out);
        return out;
    }

    private static void collect(View v, java.util.ArrayList<TextView> out) {
        if (v instanceof TextView) out.add((TextView) v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out);
        }
    }
}
