package com.local.waylith.port;

import android.content.Context;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 进游戏之后的日志体检：只看 Player.log 尾巴，找模组加载类的报错。
 *
 * 目的不是修，而是「说人话」：一进游戏满屏红字时，直接在启动器里提示
 * 「疑似模组冲突，建议手动排序」，并给一个跳到排序页的按钮。
 */
final class LogGuard {

    private static final Pattern[] BAD = {
            Pattern.compile("Could not resolve cross-reference", Pattern.CASE_INSENSITIVE),
            Pattern.compile("XML error", Pattern.CASE_INSENSITIVE),
            Pattern.compile("Config error", Pattern.CASE_INSENSITIVE),
            Pattern.compile("Could not load (?:mod|assembly|type)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("failed to load (?:mod|assembly)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("Exception loading", Pattern.CASE_INSENSITIVE),
            Pattern.compile("MissingMethodException|TypeLoadException|TypeInitializationException"
                    + "|MissingFieldException|FileNotFoundException: Could not load", Pattern.CASE_INSENSITIVE),
            Pattern.compile("已从损坏模组排序中恢复|Recovered from incompatible or corrupted mods"),
            Pattern.compile("Duplicate (?:packageId|mod)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("Could not find (?:type|method|field) ", Pattern.CASE_INSENSITIVE),
            Pattern.compile("requires .* which is not installed", Pattern.CASE_INSENSITIVE),
            Pattern.compile("Mod .* (?:incompatible|is not compatible)", Pattern.CASE_INSENSITIVE),
    };

    static final class Res {
        int count;
        final List<String> samples = new ArrayList<String>();

        boolean bad() { return count > 0; }

        String brief() {
            StringBuilder sb = new StringBuilder();
            for (String s : samples) {
                if (sb.length() > 0) sb.append('\n');
                sb.append("· ").append(s);
            }
            return sb.toString();
        }
    }

    private LogGuard() {
    }

    static File logFile(Context c) {
        return new File(WorkshopStore.ext(c),
                "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Logs/Player.log");
    }

    /** 扫尾巴（默认 512KB），统计模组类报错。 */
    static Res scan(Context c) {
        Res r = new Res();
        File f = logFile(c);
        if (f == null || !f.isFile()) return r;
        String text = tail(f, 512 * 1024);
        if (text == null) return r;
        String[] lines = text.replace("\r", "").split("\n");
        int from = Math.max(0, lines.length - 4000);
        for (int i = from; i < lines.length; i++) {
            String l = lines[i];
            if (l == null || l.length() < 8) continue;
            boolean hit = false;
            for (Pattern p : BAD) {
                if (p.matcher(l).find()) { hit = true; break; }
            }
            if (!hit) continue;
            r.count++;
            if (r.samples.size() < 3) r.samples.add(clean(l));
        }
        return r;
    }

    private static String clean(String l) {
        String s = l.trim();
        s = s.replace("/storage/emulated/0", "");
        s = s.replace("Android/data/" + "com.local.waylith.port/files/", "");
        if (s.length() > 130) s = s.substring(0, 130) + "…";
        return s;
    }

    private static String tail(File f, int max) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            long len = raf.length();
            long from = Math.max(0, len - max);
            raf.seek(from);
            byte[] buf = new byte[(int) (len - from)];
            raf.readFully(buf);
            return new String(buf, "UTF-8");
        } catch (Throwable t) {
            return null;
        } finally {
            if (raf != null) try { raf.close(); } catch (Throwable ignore) { }
        }
    }
}
