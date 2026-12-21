package com.local.waylith.port;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * About.xml 的集中解析器。
 *
 * 原实现（ModToolsActivity 内）每扫一个模组会把 About.xml 打开 5 次
 * （packageId / name / author / supportedVersions / dependencies 各读一遍，
 * 单次最多 64KB~256KB），并且把 Pattern.compile 写在每个模组的循环里，
 * 174 个模组就要重编 800+ 次正则。
 *
 * 这里做两件事，语义与原来逐字对齐：
 *   1. 每个文件只读一次，结果按「路径 + 修改时间 + 长度」缓存，文件没变直接复用；
 *   2. 所有正则都是类级 static final，只编译一次。
 *
 * 读盘上限沿用原实现：文本整体截到 256KB（原来最宽的 head 上限），
 * 因此解析取到的内容范围与旧逻辑一致，不会因为读全文件而改变结果。
 */
public final class ModAbout {

    /** 旧实现 dependencies / readList 用 256KB，packageId/name/author 用 64KB；统一按宽的那个截断。 */
    private static final int MAX_BYTES = 262144;

    private static final Pattern P_PID = Pattern.compile(
            "<packageId[^>]*>\\s*([^<\\s]+)\\s*</packageId>", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_NAME = Pattern.compile(
            "<name[^>]*>(.*?)</name>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern P_TAGS = Pattern.compile("<[^>]+>");
    private static final Pattern P_DEPS = Pattern.compile(
            "<modDependencies\\w*>(.*?)</modDependencies\\w*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern P_LI = Pattern.compile(
            "<li[^>]*>\\s*([^<\\s]+)\\s*</li>", Pattern.CASE_INSENSITIVE);

    /** tag -> 该 tag 的块正则，用一次就留下，避免每个模组重新拼字符串再编译。 */
    private static final Map<String, Pattern> TAG_BLOCKS = new ConcurrentHashMap<String, Pattern>();

    /** 路径 -> 解析结果。文件 mtime/长度变化时失效。 */
    private static final Map<String, ModAbout> CACHE = new ConcurrentHashMap<String, ModAbout>();

    /** 缓存里存住的原文总字节上限；超了整体丢弃，避免在手机上吃掉几十 MB 内存。 */
    private static final long CACHE_BUDGET = 4L * 1024 * 1024;
    private static long cachedBytes = 0;

    private final String path;
    private final long mtime;
    private final long length;

    private String text = "";
    private String pid;
    private String name;
    private String author;
    private List<String> deps;
    private final Map<String, List<String>> lists = new HashMap<String, List<String>>();

    private ModAbout(String path, long mtime, long length, String text) {
        this.path = path;
        this.mtime = mtime;
        this.length = length;
        this.text = text;
    }

    /** 首屏快路：只吃内存索引，不 stat、不读盘。没索引时返回 null，调用方退回 of()。 */
    public static ModAbout ofFast(File f) {
        if (f == null) return null;
        ModIndex.Info ix = ModIndex.peek(f.getAbsolutePath());
        if (ix == null) return null;
        ModAbout fast = new ModAbout(ix.path, ix.mtime, ix.size, "");
        fast.pid = ix.pid;
        fast.name = ix.name;
        fast.author = ix.author;
        fast.deps = ix.deps;
        fast.lists.put("supportedVersions", ix.supported);
        return fast;
    }

    /** 取（带缓存的）解析器；文件不存在或读不出来时返回空结果，不抛异常。 */
    public static ModAbout of(File f) {
        if (f == null) return new ModAbout("", 0L, 0L, "");
        String key = f.getAbsolutePath();
        long mt = f.lastModified();
        long len = f.length();
        ModAbout hit = CACHE.get(key);
        if (hit != null && hit.mtime == mt && hit.length == len) return hit;
        // 索引命中：字段已经在 ModIndex 里解析过（并行预热 / 上次启动的索引），不必再读盘
        ModIndex.Info ix = ModIndex.recall(key, mt, len);
        if (ix != null) {
            ModAbout fast = new ModAbout(key, mt, len, "");
            fast.pid = ix.pid;
            fast.name = ix.name;
            fast.author = ix.author;
            fast.deps = ix.deps;
            fast.lists.put("supportedVersions", ix.supported);
            return fast;
        }
        ModAbout fresh = new ModAbout(key, mt, len, head(f, MAX_BYTES));
        synchronized (CACHE) {
            if (cachedBytes + len > CACHE_BUDGET) {
                CACHE.clear();
                cachedBytes = 0;
            }
            cachedBytes += len;
            CACHE.put(key, fresh);
        }
        return fresh;
    }

    /** 模组目录换了 / 手动刷新时清缓存。 */
    public static void clearCache() {
        synchronized (CACHE) {
            CACHE.clear();
            cachedBytes = 0;
        }
    }

    private static String head(File f, int max) {
        if (f == null || !f.isFile()) return "";
        try {
            FileInputStream in = new FileInputStream(f);
            byte[] b = new byte[(int) Math.min(f.length(), max)];
            int off = 0, n;
            while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
            in.close();
            return new String(b, 0, off, "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    public String pid() {
        if (pid == null) {
            Matcher m = P_PID.matcher(text);
            pid = m.find() ? m.group(1).trim() : "";
        }
        return pid;
    }

    public String name() {
        if (name == null) {
            Matcher m = P_NAME.matcher(text);
            if (m.find()) {
                String s = m.group(1).replace("<![CDATA[", "").replace("]]>", "");
                s = P_TAGS.matcher(s).replaceAll("").trim();
                name = s.length() > 60 ? s.substring(0, 60) : s;
            } else {
                name = "";
            }
        }
        return name;
    }

    public String author() {
        if (author == null) {
            Matcher m = TAG_BLOCKS.computeIfAbsent("author", new java.util.function.Function<String, Pattern>() {
                public Pattern apply(String tag) {
                    return Pattern.compile("<" + tag + "[^>]*>(.*?)</" + tag + ">",
                            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
                }
            }).matcher(text);
            author = m.find() ? P_TAGS.matcher(m.group(1)).replaceAll("").trim() : "";
        }
        return author;
    }

    public List<String> list(String tag) {
        List<String> got = lists.get(tag);
        if (got != null) return got;
        List<String> out = new ArrayList<String>();
        Pattern block = TAG_BLOCKS.computeIfAbsent(tag, new java.util.function.Function<String, Pattern>() {
            public Pattern apply(String t) {
                return Pattern.compile("<" + t + "[^>]*>(.*?)</" + t + ">",
                        Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
            }
        });
        Matcher b = block.matcher(text);
        while (b.find()) {
            Matcher li = P_LI.matcher(b.group(1));
            while (li.find()) out.add(li.group(1).trim());
        }
        List<String> ro = Collections.unmodifiableList(out);
        lists.put(tag, ro);
        return ro;
    }

    public List<String> supported() {
        return list("supportedVersions");
    }

    public List<String> deps() {
        if (deps != null) return deps;
        List<String> out = new ArrayList<String>();
        Matcher blocks = P_DEPS.matcher(text);
        while (blocks.find()) {
            Matcher ids = P_PID.matcher(blocks.group(1));
            while (ids.find()) out.add(ids.group(1).trim());
        }
        deps = Collections.unmodifiableList(out);
        return deps;
    }

    /** 小写 packageId，重复项判定用，避免每次调用都 toLowerCase。 */
    public String pidLower() {
        String p = pid();
        return p.length() == 0 ? "" : p.toLowerCase(Locale.US);
    }
}
