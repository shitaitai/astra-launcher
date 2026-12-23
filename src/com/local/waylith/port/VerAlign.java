package com.local.waylith.port;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 11.0 · 版本口径唯一化。
 *
 * 10.x 里有三个地方各自改写版本号：
 *   QuietFix.version()      把 Version.txt 拉回「底座版本」(.portbase.txt)；
 *   QuietFix.portRuntime()  把 PortMobile.dll 的常量改成 Version.txt.bak 里的版本；
 *   AstraSelfCheck.autoAlign 又硬编码对齐到 1.7.4982。
 * 三者互相打架，日志里就会出现 4976 → 4982 → 4976 的来回翻（vivo V2217A 报告里连续三次启动都在翻），
 * 玩家侧看到的就是「模组版本对不上、进游戏一片红」。
 *
 * 现在的口径：**玩家实际导入的那份游戏版本是唯一真相**，记在 game/.gamever.txt 里；
 * 底座版本只在没有真相时兜底；任何地方都不许再凭空造一个版本号写进去。
 */
final class VerAlign {

    private VerAlign() {}

    private static final Pattern VER = Pattern.compile("1\\.\\d+\\.\\d{3,4}");

    static String gameVerFile(File ext) { return "game/.gamever.txt"; }

    /** 玩家实际导入的游戏版本；没有记录就从 Version.txt / setup/version.txt 里认一次。 */
    static String game(File ext) {
        if (ext == null) return null;
        String rec = read(new File(ext, gameVerFile(ext))).trim();
        if (VER.matcher(rec).matches()) return rec;
        String v = find(read(new File(ext, "game/Version.txt")));
        if (v == null) v = find(read(new File(ext, "setup/version.txt")));
        if (v != null) remember(ext, v);
        return v;
    }

    /** 底座（移植层）声明的版本，仅用于比对提示，永不回写。 */
    static String base(File ext) {
        String b = read(new File(ext, "game/.portbase.txt")).trim();
        return VER.matcher(b).matches() ? b : null;
    }

    static void remember(File ext, String v) {
        if (ext == null || v == null) return;
        if (!VER.matcher(v).matches()) return;
        try {
            File f = new File(ext, gameVerFile(ext));
            if (v.equals(read(f).trim())) return;
            write(f, v + "\n");
        } catch (Throwable ignore) {}
    }

    /** 版本对不上时给玩家看的一句话；对得上返回 null。 */
    static String conflict(File ext) {
        String g = game(ext);
        String b = base(ext);
        if (g == null || b == null || g.equals(b)) return null;
        return "游戏本体 " + g + "，移植底座按 " + b + " 做的；模组可能整片报红";
    }

    static String find(String s) {
        if (s == null) return null;
        Matcher m = VER.matcher(s);
        return m.find() ? m.group() : null;
    }

    // ---------------------------------------------------------------- io

    static String read(File f) {
        if (f == null || !f.isFile()) return "";
        try {
            FileInputStream in = new FileInputStream(f);
            byte[] b = new byte[(int) Math.min(64 * 1024, f.length())];
            int n = in.read(b);
            in.close();
            return n <= 0 ? "" : new String(b, 0, n, "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    static void write(File f, String s) throws Exception {
        FileOutputStream o = new FileOutputStream(f);
        try {
            o.write(s.getBytes("UTF-8"));
        } finally {
            o.close();
        }
    }

    static void note(Context c, String s) {
        try { PackRecover.note(c, s); } catch (Throwable ignore) {}
    }
}
