package com.local.waylith.port;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Iterator;

/**
 * 9.4 · 补丁参数的唯一落点。
 *
 * 所有「补丁能改的东西」都在这里定义白名单：键名、类型、取值范围。
 * 模型给的补丁只能改这些键，越界一项就整份丢弃 —— 补丁永远改不到代码、改不到路径。
 *
 * 同时负责回滚：每次应用前把旧值快照进 prev，rollback() 原样写回去。
 */
final class PatchStore {

    private static final String PREFS = "astra_patch";
    private static final String K_PARAMS = "params";      // 当前生效的补丁参数（JSON）
    private static final String K_PREV = "prev";          // 应用前的快照
    private static final String K_LAST = "last";          // 最近一次补丁的元信息
    private static final String K_TIME = "applied_at";

    /** 白名单：键 -> 类型 / 下限 / 上限。和 relay 的 KEY_SPEC 必须一字不差。 */
    static final String[] KEYS = {
            "mem.ceilingPct", "mem.limitMb", "zip.tolerantAscii", "zip.eagerScan",
            "updater.strictHash", "feed.mirror", "log.level", "dlc.excludeDirs"
    };

    private PatchStore() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static JSONObject params(Context c) {
        try {
            return new JSONObject(sp(c).getString(K_PARAMS, "{}"));
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    static JSONObject last(Context c) {
        try {
            return new JSONObject(sp(c).getString(K_LAST, "{}"));
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    static long appliedAt(Context c) {
        return sp(c).getLong(K_TIME, 0L);
    }

    static String lastId(Context c) {
        return last(c).optString("id", "");
    }

    static String lastTitle(Context c) {
        return last(c).optString("title", "");
    }

    // ------------------------------------------------------------------ 读

    static int ceilingPct(Context c) {
        int v = params(c).optInt("mem.ceilingPct", 0);
        return v >= 30 && v <= 55 ? v : 0;
    }

    static int limitMb(Context c) {
        int v = params(c).optInt("mem.limitMb", -1);
        if (v == 0) return 0;
        return v >= 1024 && v <= 8192 ? v : -1;
    }

    static boolean tolerantAscii(Context c) {
        return params(c).optBoolean("zip.tolerantAscii", false);
    }

    static boolean eagerScan(Context c) {
        return params(c).optBoolean("zip.eagerScan", true);
    }

    static boolean strictHash(Context c) {
        return params(c).optBoolean("updater.strictHash", true);
    }

    static String feedMirror(Context c) {
        String s = params(c).optString("feed.mirror", "");
        return s.startsWith("http") ? s : "";
    }

    static boolean debugLog(Context c) {
        String s = params(c).optString("log.level", "");
        return "debug".equals(s);
    }

    static String[] excludeDirs(Context c) {
        JSONArray a = params(c).optJSONArray("dlc.excludeDirs");
        if (a == null) return new String[0];
        String[] out = new String[a.length()];
        for (int i = 0; i < a.length(); i++) out[i] = a.optString(i, "");
        return out;
    }

    static boolean hasAny(Context c) {
        return params(c).length() > 0;
    }

    // ------------------------------------------------------------------ 校验

    /**
     * 把一份补丁的 ops 校验成「可以落库的键值表」。任何一条不合规，返回 null（整份拒绝）。
     * 宁可什么都不改，也不让半份补丁生效。
     */
    static JSONObject validate(JSONArray ops) {
        if (ops == null) return null;
        JSONObject out = new JSONObject();
        for (int i = 0; i < ops.length(); i++) {
            JSONObject op = ops.optJSONObject(i);
            if (op == null) return null;
            String type = op.optString("type", "");
            String key = op.optString("path", "");
            if (!allowed(type, key)) return null;
            try {
                if ("addExclude".equals(type)) {
                    JSONArray add = op.optJSONArray("value");
                    if (add == null) return null;
                    JSONArray cur = out.optJSONArray(key);
                    if (cur == null) cur = new JSONArray();
                    for (int k = 0; k < add.length(); k++) {
                        String d = add.optString(k, "").replace('\\', '/');
                        if (d.length() == 0 || d.startsWith("/") || d.contains("..")) return null;
                        if (!contains(cur, d)) cur.put(d);
                    }
                    out.put(key, cur);
                    continue;
                }
                Object v = coerce(key, op);
                if (v == null) return null;
                out.put(key, v);
            } catch (Throwable t) {
                return null;
            }
        }
        return out.length() == 0 ? null : out;
    }

    private static boolean contains(JSONArray a, String s) {
        for (int i = 0; i < a.length(); i++) if (s.equals(a.optString(i, ""))) return true;
        return false;
    }

    private static boolean allowed(String type, String key) {
        if ("addExclude".equals(type)) return "dlc.excludeDirs".equals(key);
        if ("setUrl".equals(type)) return "feed.mirror".equals(key);
        if (!"set".equals(type) && !"addRule".equals(type)) return false;
        for (String k : KEYS) if (k.equals(key)) return true;
        return false;
    }

    private static Object coerce(String key, JSONObject op) {
        if ("mem.ceilingPct".equals(key)) {
            int v = op.optInt("value", -1);
            return v >= 30 && v <= 55 ? Integer.valueOf(v) : null;
        }
        if ("mem.limitMb".equals(key)) {
            int v = op.optInt("value", -1);
            return (v == 0 || (v >= 1024 && v <= 8192)) ? Integer.valueOf(v) : null;
        }
        if ("zip.tolerantAscii".equals(key) || "zip.eagerScan".equals(key)
                || "updater.strictHash".equals(key)) {
            return op.optBoolean("value", false) ? Boolean.TRUE : Boolean.FALSE;
        }
        if ("feed.mirror".equals(key)) {
            String s = op.optString("value", "");
            return s.startsWith("http") && s.length() <= 300 ? s : null;
        }
        if ("log.level".equals(key)) {
            String s = op.optString("value", "");
            return ("debug".equals(s) || "info".equals(s) || "warn".equals(s)) ? s : null;
        }
        if ("dlc.excludeDirs".equals(key)) {
            JSONArray a = op.optJSONArray("value");
            if (a == null) return null;
            JSONArray ok = new JSONArray();
            for (int i = 0; i < a.length(); i++) {
                String d = a.optString(i, "").replace('\\', '/');
                if (d.length() == 0 || d.startsWith("/") || d.contains("..")) return null;
                ok.put(d);
            }
            return ok;
        }
        return null;
    }

    // ------------------------------------------------------------------ 写 / 撤

    /**
     * 应用一份已校验的参数表。返回 false 表示没动任何东西。
     * 旧值先进 prev，出问题能一键回到这天之前。
     */
    static boolean apply(Context c, JSONObject meta, JSONObject validated) {
        if (validated == null || validated.length() == 0) return false;
        SharedPreferences p = sp(c);
        JSONObject cur = params(c);
        JSONObject prev = new JSONObject();
        try {
            Iterator<String> it = validated.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (cur.has(k)) prev.put(k, cur.get(k));
            }
            Iterator<String> it2 = validated.keys();
            while (it2.hasNext()) {
                String k = it2.next();
                cur.put(k, validated.get(k));
            }
            SharedPreferences.Editor e = p.edit();
            e.putString(K_PREV, prev.toString());
            e.putString(K_PARAMS, cur.toString());
            e.putString(K_LAST, meta == null ? "{}" : meta.toString());
            e.putLong(K_TIME, System.currentTimeMillis());
            e.apply();
            AstraLog.event(c, "patch applied · " + (meta == null ? "?" : meta.optString("id", "?")));
            return true;
        } catch (Throwable t) {
            AstraLog.event(c, "patch apply failed · " + t);
            return false;
        }
    }

    /** 回到应用补丁之前的样子：prev 里有的键写回旧值，没有的键直接删掉。 */
    static boolean rollback(Context c) {
        SharedPreferences p = sp(c);
        try {
            JSONObject prev = new JSONObject(p.getString(K_PREV, "{}"));
            JSONObject cur = params(c);
            Iterator<String> it = cur.keys();
            JSONObject next = new JSONObject();
            while (it.hasNext()) {
                String k = it.next();
                if (prev.has(k)) next.put(k, prev.get(k));
            }
            // prev 里存在但现在没了的键，说明当初是新增，回滚就该删，这里天然丢弃
            SharedPreferences.Editor e = p.edit();
            e.putString(K_PARAMS, next.toString());
            e.remove(K_PREV);
            e.remove(K_LAST);
            e.putLong(K_TIME, 0L);
            e.apply();
            AstraLog.event(c, "patch rolled back");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 给界面看的一句话摘要。 */
    static String summary(Context c) {
        JSONObject o = params(c);
        if (o.length() == 0) return "无补丁";
        StringBuilder b = new StringBuilder();
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (b.length() > 0) b.append(" · ");
            b.append(k).append('=').append(o.optString(k, ""));
        }
        return b.toString();
    }
}