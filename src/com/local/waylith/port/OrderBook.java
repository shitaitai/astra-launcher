package com.local.waylith.port;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 11.0 · 排序方案簿。
 *
 * 口径变了：**游戏内排序是最高优先级**，整合包自带的排序只是「第一次装进去的底稿」。
 *  · 玩家在游戏里拖动 / 开关模组 → 下次进启动器立刻被认作当前排序（OrderSync.adopt），
 *    同时自动落一份「默认排序」快照；
 *  · 玩家想留档，可以在「排序管理」里另存一份并重命名（例如「原版慢节奏」「高难度生存」），
 *    随时一键套回去；
 *  · 整合包再次导入时不会再去覆盖玩家已经改过的排序，除非玩家自己点「还原默认排序」。
 *
 * 方案文件都放在 files/astra_orders/*.xml，文件名就是方案名（重命名=改文件名）。
 */
final class OrderBook {

    static final String PREF = "astra";
    static final String KEY_DEFAULT = "order_default_name";
    static final String DEFAULT_NAME = "默认排序";

    private static final String KEEP = "ModsConfig.keep.xml";

    private OrderBook() {}

    static File dir(Context c) {
        File ext = c.getExternalFilesDir(null);
        if (ext == null) ext = c.getFilesDir();
        File d = new File(ext, "astra_orders");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    static String defaultName(Context c) {
        try {
            String n = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                    .getString(KEY_DEFAULT, DEFAULT_NAME);
            return n == null || n.trim().length() == 0 ? DEFAULT_NAME : n.trim();
        } catch (Throwable t) {
            return DEFAULT_NAME;
        }
    }

    static void defaultName(Context c, String n) {
        try {
            c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .putString(KEY_DEFAULT, n == null || n.trim().length() == 0 ? DEFAULT_NAME : n.trim())
                    .apply();
        } catch (Throwable ignore) {}
    }

    static File defaultFile(Context c) {
        return new File(dir(c), safe(defaultName(c)) + ".xml");
    }

    static boolean isDefault(Context c, String name) {
        return defaultName(c).equals(name);
    }

    // ------------------------------------------------------------------ 写

    /**
     * 游戏内排序变了：以游戏为准，顺手刷新「默认排序」。
     * 只有 activeMods 真的有内容才动，避免把游戏启动瞬间写的空表存下来。
     */
    static boolean auto(Context c) {
        try {
            File cfg = OrderSync.cfg(c);
            if (!cfg.isFile()) return false;
            List<String> ids = OrderSync.ids(cfg);
            if (ids.size() <= 1) return false;              // 只有本体，说明还没开过档
            File keep = new File(dir(c), KEEP);
            File def = defaultFile(c);
            boolean same = keep.isFile() && def.isFile()
                    && keep.length() == def.length()
                    && read(keep).equals(read(def));
            if (OrderSync.adopt(c) && !same) {
                if (keep.isFile()) copy(keep, def);
                AstraLog.event(c, "order book · 默认排序跟随游戏 " + ids.size() + " 条");
                return true;
            }
        } catch (Throwable t) {
            AstraLog.event(c, "order book auto failed · " + t);
        }
        return false;
    }

    /** 把当前排序另存为 name。返回最终使用的名字（重名会加序号）。 */
    static String saveAs(Context c, String name) {
        try {
            File cfg = OrderSync.cfg(c);
            if (!cfg.isFile()) return null;
            String n = unique(c, name);
            copy(cfg, new File(dir(c), safe(n) + ".xml"));
            AstraLog.event(c, "order book · 另存 " + n);
            return n;
        } catch (Throwable t) {
            AstraLog.event(c, "order book save failed · " + t);
            return null;
        }
    }

    /** 把方案套回游戏配置。 */
    static boolean apply(Context c, String name) {
        try {
            File src = new File(dir(c), safe(name) + ".xml");
            if (!src.isFile()) return false;
            File cfg = OrderSync.cfg(c);
            File p = cfg.getParentFile();
            if (p != null && !p.isDirectory()) p.mkdirs();
            copy(src, cfg);
            OrderSync.mark(c);
            AstraLog.event(c, "order book · 套用 " + name);
            return true;
        } catch (Throwable t) {
            AstraLog.event(c, "order book apply failed · " + t);
            return false;
        }
    }

    static boolean rename(Context c, String from, String to) {
        if (from == null || to == null || to.trim().length() == 0) return false;
        if (from.equals(to.trim())) return true;
        try {
            File a = new File(dir(c), safe(from) + ".xml");
            if (!a.isFile()) return false;
            File b = new File(dir(c), safe(unique(c, to.trim())) + ".xml");
            if (!a.renameTo(b)) return false;
            if (isDefault(c, from)) defaultName(c, base(b.getName()));
            AstraLog.event(c, "order book · 重命名 " + from + " → " + base(b.getName()));
            return true;
        } catch (Throwable t) {
            AstraLog.event(c, "order book rename failed · " + t);
            return false;
        }
    }

    static boolean delete(Context c, String name) {
        try {
            File f = new File(dir(c), safe(name) + ".xml");
            return f.isFile() && f.delete();
        } catch (Throwable t) {
            return false;
        }
    }

    // ------------------------------------------------------------------ 读

    /** 现有方案名，默认排序永远排第一。 */
    static List<String> list(Context c) {
        List<String> out = new ArrayList<String>();
        File[] fs = dir(c).listFiles();
        if (fs == null) return out;
        for (File f : fs) {
            String n = f.getName();
            if (!n.toLowerCase().endsWith(".xml")) continue;
            if (n.equalsIgnoreCase(KEEP)) continue;
            out.add(base(n));
        }
        final String def = defaultName(c);
        Collections.sort(out, new Comparator<String>() {
            public int compare(String a, String b) {
                boolean da = a.equals(def), db = b.equals(def);
                if (da != db) return da ? -1 : 1;
                return a.compareToIgnoreCase(b);
            }
        });
        return out;
    }

    static int count(File ext) {
        File d = new File(ext, "astra_orders");
        File[] fs = d.listFiles();
        if (fs == null) return 0;
        int n = 0;
        for (File f : fs) {
            String s = f.getName().toLowerCase();
            if (s.endsWith(".xml") && !s.equals(KEEP.toLowerCase())) n++;
        }
        return n;
    }

    // ------------------------------------------------------------------ 工具

    static String safe(String name) {
        String s = name == null ? "" : name.trim();
        s = s.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_");
        if (s.length() > 40) s = s.substring(0, 40);
        return s.length() == 0 ? DEFAULT_NAME : s;
    }

    private static String unique(Context c, String name) {
        String n = safe(name);
        List<String> have = list(c);
        if (!contains(have, n)) return n;
        for (int i = 2; i < 100; i++) {
            String t = n + "(" + i + ")";
            if (!contains(have, t)) return t;
        }
        return n + "-" + System.currentTimeMillis() % 10000;
    }

    private static boolean contains(List<String> l, String s) {
        for (String x : l) if (x.equalsIgnoreCase(s)) return true;
        return false;
    }

    private static String base(String fileName) {
        return fileName.toLowerCase().endsWith(".xml")
                ? fileName.substring(0, fileName.length() - 4) : fileName;
    }

    private static String read(File f) {
        return VerAlign.read(f);
    }

    static void copy(File from, File to) throws Exception {
        File p = to.getParentFile();
        if (p != null && !p.isDirectory()) p.mkdirs();
        FileInputStream in = new FileInputStream(from);
        FileOutputStream out = new FileOutputStream(to);
        try {
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } finally {
            try { in.close(); } catch (Throwable ignore) {}
            try { out.close(); } catch (Throwable ignore) {}
        }
    }
}
