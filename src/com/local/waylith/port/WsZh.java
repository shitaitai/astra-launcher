package com.local.waylith.port;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 「简单翻译」：内置一份人工整理的词表，把英文模组名尽量译成中文。
 *
 * 两级策略：
 *   1) 整名命中（Harmony / Prepare Carefully 这种约定俗成的译名）
 *   2) 逐词/短语替换，词边界匹配，未收录的词保持原样
 * 中文搜索也走同一张表反向映射（输「武器」能搜到 Weapon）。
 */
final class WsZh {

    static final String ASSET = "ws_zh.txt";

    private static final Map<String, String> WHOLE = new LinkedHashMap<String, String>(); // 小写 -> 中文
    private static final Map<String, String> WORDS = new LinkedHashMap<String, String>();
    private static final Map<String, String> BACK_WHOLE = new HashMap<String, String>(); // 中文 -> 英文
    private static final Map<String, String> BACK_WORDS = new HashMap<String, String>();
    private static volatile boolean loaded;

    private WsZh() {
    }

    static synchronized void load(Context c) {
        if (loaded) return;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(c.getAssets().open(ASSET), "UTF-8"));
            boolean wordPart = false;
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.length() == 0 || line.startsWith("#")) continue;
                if (line.equals("##WORDS")) {
                    wordPart = true;
                    continue;
                }
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String en = line.substring(0, eq).trim();
                String zh = line.substring(eq + 1).trim();
                if (en.length() == 0 || zh.length() == 0) continue;
                if (wordPart) {
                    WORDS.put(en.toLowerCase(java.util.Locale.US), zh);
                    if (!BACK_WORDS.containsKey(zh)) BACK_WORDS.put(zh, en);
                } else {
                    WHOLE.put(en.toLowerCase(java.util.Locale.US), zh);
                    if (!BACK_WHOLE.containsKey(zh)) BACK_WHOLE.put(zh, en);
                }
            }
            loaded = true;
        } catch (Throwable t) {
            loaded = false;
        } finally {
            try {
                if (r != null) r.close();
            } catch (Throwable ignore) {
            }
        }
    }

    static boolean hasCjk(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) >= 0x4E00) return true;
        }
        return false;
    }

    /** 英文标题 -> 中文。译不出来就原样返回。 */
    static String toZh(String title) {
        if (title == null || title.length() == 0) return title;
        if (hasCjk(title)) return title;
        String low = title.toLowerCase(java.util.Locale.US).trim();
        String whole = WHOLE.get(low);
        if (whole != null) return whole;

        String out = title;
        for (Map.Entry<String, String> e : WHOLE.entrySet()) {
            String en = e.getKey();
            if (en.length() >= 4 && out.toLowerCase(java.util.Locale.US).contains(en)) {
                out = replaceWord(out, en, e.getValue());
            }
        }
        for (Map.Entry<String, String> e : WORDS.entrySet()) {
            out = replaceWord(out, e.getKey(), e.getValue());
        }
        out = out.replaceAll("\\s{2,}", " ").trim();
        return out;
    }

    private static String replaceWord(String text, String en, String zh) {
        try {
            Matcher m = Pattern.compile("(?i)(?<![A-Za-z])" + Pattern.quote(en) + "(?![A-Za-z])")
                    .matcher(text);
            return m.replaceAll(Matcher.quoteReplacement(zh));
        } catch (Throwable t) {
            return text;
        }
    }

    /** 中文关键词 -> 英文关键词，用于在英文索引里匹配。 */
    static String queryToEn(String q) {
        if (q == null || q.length() == 0) return q;
        if (!hasCjk(q)) return q;
        String s = q.trim();
        String whole = BACK_WHOLE.get(s);
        if (whole != null) return whole;
        for (Map.Entry<String, String> e : BACK_WHOLE.entrySet()) {
            if (s.contains(e.getKey())) s = s.replace(e.getKey(), e.getValue());
        }
        for (Map.Entry<String, String> e : BACK_WORDS.entrySet()) {
            if (s.contains(e.getKey())) s = s.replace(e.getKey(), e.getValue());
        }
        s = s.replaceAll("\\s{2,}", " ").trim();
        return hasCjk(s) ? q : s;
    }
}
