package com.local.waylith.port;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 新装模组的自动落位。
 *
 * 只做一件事：把刚装好的 packageId 放进 ModsConfig 的 activeMods，并放到该去的位置，
 * 而不是无脑追加到末尾。判定顺序：
 *   1) 调用方给了 beforePkg（正在装前置）→ 排到依赖它的模组前面；
 *   2) 模组 About.xml 里的 loadAfter / modDependencies 在排序里存在 → 排到它们最后一个的后面；
 *   3) 模组自己是框架/库（Harmony、HugsLib、*Library、*Framework）→ 排进库区末尾；
 *   4) About.xml 的 loadBefore 命中 → 排到它们最前面的那个前面；
 *   5) 都不命中 → 留末尾（和旧行为一致）。
 */
final class AutoOrder {

    static final String[] CORE = {
            "ludeon.rimworld", "ludeon.rimworld.royalty", "ludeon.rimworld.ideology",
            "ludeon.rimworld.biotech", "ludeon.rimworld.anomaly", "ludeon.rimworld.odyssey"};

    static final String[] LIBS = {
            "brrainz.harmony", "unlimitedhugs.hugslib", "imranfish.xmlextensions",
            "ilyvion.loadingprogress", "ariandel.ariandellibrary", "ancot.ancotlibrary",
            "aoba.framework", "aoba.exosuit.framework", "dizhuan.sralib",
            "hailuan.customquestframework"};

    private AutoOrder() {
    }

    /** 把 pkg 落位；beforePkg 可为 null。返回 true 表示写过文件。 */
    static boolean place(Context c, String pkg, String beforePkg) {
        if (pkg == null || pkg.trim().length() == 0) return false;
        try {
            File cfg = WorkshopStore.configFile(c);
            if (cfg == null || !cfg.isFile()) return false;
            String xml = OrderSync.read(cfg);
            if (xml == null || xml.indexOf("<activeMods>") < 0) return false;

            List<String> order = new ArrayList<String>(OrderSync.ids(cfg));
            if (order.isEmpty() && xml.indexOf("</activeMods>") < 0) return false;

            String me = find(order, pkg);
            if (me == null) {
                me = pkg.trim();
                order.add(me);
            }
            int cur = indexOf(order, me);

            int target = -1;
            String b = find(order, beforePkg);
            if (b != null && !b.equalsIgnoreCase(me)) {
                target = indexOf(order, b);
            }
            File dir = dirOf(c, me);
            if (target < 0) {
                int anchor = -1;
                for (String a : metaIds(dir, "loadAfter")) {
                    String f = find(order, a);
                    if (f != null) anchor = Math.max(anchor, indexOf(order, f));
                }
                for (String a : metaIds(dir, "modDependencies")) {
                    String f = find(order, a);
                    if (f != null) anchor = Math.max(anchor, indexOf(order, f));
                }
                if (anchor >= 0) target = anchor + 1;
            }
            if (target < 0 && isLib(me)) {
                target = libAnchor(order);
            }
            if (target < 0) {
                int bi = -1;
                for (String a : metaIds(dir, "loadBefore")) {
                    String f = find(order, a);
                    if (f != null) {
                        int k = indexOf(order, f);
                        if (bi < 0 || k < bi) bi = k;
                    }
                }
                if (bi >= 0) target = bi;
            }

            order.remove(cur);
            if (target < 0 || target > order.size()) target = order.size();
            order.add(target, me);
            order = dedupe(order);

            String out = rewrite(xml, order);
            if (out == null) return false;
            return writeAll(cfg, out);
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------------------------------------------------------- 元数据

    private static File dirOf(Context c, String pkg) {
        File mods = new File(WorkshopStore.ext(c), "game/Mods");
        File[] ds = mods.listFiles();
        if (ds == null) return null;
        for (File d : ds) {
            if (d == null || !d.isDirectory()) continue;
            String p = WorkshopStore.packageIdOf(new File(d, "About/About.xml"));
            if (p != null && p.trim().equalsIgnoreCase(pkg.trim())) return d;
        }
        return null;
    }

    /** 取 About.xml 里 loadAfter / loadBefore / modDependencies 的 packageId 列表。 */
    static List<String> metaIds(File dir, String tag) {
        List<String> out = new ArrayList<String>();
        if (dir == null) return out;
        String s = OrderSync.read(new File(dir, "About/About.xml"));
        if (s == null) return out;
        String low = s.toLowerCase();
        int from = 0;
        while (true) {
            int i = low.indexOf("<" + tag.toLowerCase(), from);
            if (i < 0) break;
            int gt = s.indexOf('>', i);
            if (gt < 0) break;
            int end = low.indexOf("</" + tag.toLowerCase(), gt);
            if (end < 0) break;
            String block = s.substring(gt + 1, end);
            from = end + 1;
            boolean dep = tag.equalsIgnoreCase("modDependencies");
            if (dep) {
                for (String v : grab(block, "packageId")) out.add(v);
            } else {
                for (String v : grab(block, "li")) out.add(v);
            }
        }
        return out;
    }

    private static List<String> grab(String block, String tag) {
        List<String> out = new ArrayList<String>();
        String low = block.toLowerCase(), t = tag.toLowerCase();
        int from = 0;
        while (true) {
            int i = low.indexOf("<" + t, from);
            if (i < 0) break;
            int gt = block.indexOf('>', i);
            if (gt < 0) break;
            int end = low.indexOf("</" + t + ">", gt);
            if (end < 0) break;
            String v = block.substring(gt + 1, end).trim();
            // <li Class="..."> 这种带属性的也兼容
            if (v.endsWith("/") || v.length() == 0) {
                from = end + 1;
                continue;
            }
            if (v.indexOf('<') < 0) out.add(v);
            from = end + 1;
        }
        return out;
    }

    // ---------------------------------------------------------------- 顺序表

    /** 大小写不敏感去重，保留第一次出现的位置（游戏按小写做 key，重复会炸模组页）。 */
    private static List<String> dedupe(List<String> l) {
        List<String> out = new ArrayList<String>();
        List<String> seen = new ArrayList<String>();
        for (String s : l) {
            String k = s == null ? "" : s.toLowerCase();
            if (k.length() == 0 || seen.contains(k)) continue;
            seen.add(k);
            out.add(s);
        }
        return out;
    }

    private static int indexOf(List<String> l, String s) {        if (s == null) return -1;
        for (int i = 0; i < l.size(); i++) if (l.get(i).equalsIgnoreCase(s)) return i;
        return -1;
    }

    private static String find(List<String> l, String s) {
        int i = indexOf(l, s);
        return i < 0 ? null : l.get(i);
    }

    static boolean isLib(String pkg) {
        if (pkg == null) return false;
        String p = pkg.toLowerCase();
        for (String lib : LIBS) if (lib.equals(p)) return true;
        for (String core : CORE) if (core.equals(p)) return true;
        return p.contains(".lib") || p.endsWith("lib") || p.contains("library")
                || p.contains("framework") || p.contains("harmony") || p.contains("hugslib");
    }

    /** 库区末尾（最后一个框架/库条目的后面），保证 DLC 之后、内容模组之前。 */
    private static int libAnchor(List<String> order) {
        int last = -1;
        for (int i = 0; i < order.size(); i++) if (isLib(order.get(i))) last = i;
        if (last < 0) {
            for (String core : CORE) {
                int i = indexOf(order, core);
                if (i > last) last = i;
            }
        }
        return last + 1;
    }

    private static String rewrite(String xml, List<String> order) {
        int a = xml.indexOf("<activeMods>");
        int b = xml.indexOf("</activeMods>");
        if (a < 0 || b < 0 || b < a) return null;
        StringBuilder sb = new StringBuilder();
        sb.append(xml, 0, a + "<activeMods>".length()).append('\n');
        for (String s : order) sb.append("    <li>").append(s).append("</li>\n");
        sb.append("  ").append(xml.substring(b));
        return sb.toString();
    }

    private static boolean writeAll(File f, String s) {
        java.io.FileOutputStream o = null;
        try {
            o = new java.io.FileOutputStream(f);
            o.write(s.getBytes("UTF-8"));
            o.flush();
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            if (o != null) try { o.close(); } catch (Throwable ignore) { }
        }
    }
}
