package com.local.waylith.port;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 7.2 · 工坊助手（对应 RimCrow 的 steamcmd 下载）
 *
 * 手机上跑不了 steamcmd，所以这里做两件事：
 *  1) 联网查工坊条目（API 优先，失败退回工坊页面），列出标题/体积/更新时间；
 *  2) 跟本机 game/Mods 的 PublishedFileId.txt（或数字目录名）比对，标出已装/缺失；
 *  3) 缺失项一键导出成 steamcmd 脚本，回 PC 上双击就能下（手机端不直接拉 Steam CDN）。
 */
public class WorkshopActivity extends Activity {

    private static final int C_BG = P5.BLACK;
    private static final int C_PANEL = P5.INK;
    private static final int C_TEXT = P5.PAPER;
    private static final int C_SUB = P5.GRAY;
    private static final int C_ACCENT = P5.RED;
    private static final int C_OK = P5.GREEN;
    private static final int C_BAD = P5.RED;
    private static final int C_GOLD = P5.GOLD;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private EditText input;
    private TextView status;
    private LinearLayout list;
    private TextView scriptPreview;
    private Button fetchBtn;
    private EditText proxyInput;

    private final List<Item> items = new ArrayList<Item>();
    private final Map<String, File> localIds = new HashMap<String, File>();

    static final class Item {
        String id;
        String title = "";
        long size = -1;
        long updated = -1;
        boolean installed;
        String err;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        w.setStatusBarColor(C_BG);
        w.setNavigationBarColor(C_BG);
        Astra7Ui.intro(this);
        buildUi();
        scanLocal();
    }

    private File ext() {
        File f = getExternalFilesDir(null);
        return f != null ? f : getFilesDir();
    }

    // =====================================================================
    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(18), dp(10), dp(18), dp(10));
        head.setBackground(P5.banner(this));

        Button back = new Button(this);
        back.setText("‹ 返回");
        back.setTextSize(13);
        back.setAllCaps(false);
        back.setTextColor(C_SUB);
        back.setBackgroundColor(0);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        head.addView(back);

        TextView title = new TextView(this);
        title.setText("工坊助手");
        title.setTextColor(P5.WHITE);
        title.setTextSize(21);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD,
                android.graphics.Typeface.BOLD_ITALIC);
        head.addView(title);

        TextView sp = new TextView(this);
        head.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));

        status = new TextView(this);
        status.setTextColor(C_SUB);
        status.setTextSize(12);
        status.setText("本地已装 0 个工坊模组");
        head.addView(status);

        root.addView(head);

        TextView hint = new TextView(this);
        hint.setText("粘贴工坊物品页或合集页链接（一行一个，也可直接写 id）。能联网就补上标题与体积，和本机 Mods 比对后把缺的导出成 steamcmd 脚本；取不到元数据时照样能比对和导出。");
        hint.setTextColor(C_SUB);
        hint.setTextSize(12);
        hint.setPadding(dp(18), dp(8), dp(18), dp(4));
        root.addView(hint);

        input = new EditText(this);
        input.setHint("https://steamcommunity.com/sharedfiles/filedetails/?id=2009463077");
        input.setHintTextColor(0xFF52647a);
        input.setTextColor(C_TEXT);
        input.setTextSize(13);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(2);
        input.setMaxLines(3);
        input.setBackgroundColor(C_PANEL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.leftMargin = dp(16);
        ilp.rightMargin = dp(16);
        root.addView(input, ilp);

        proxyInput = new EditText(this);
        proxyInput.setHint("（可选）代理前缀，例如 https://你的代理/?url=");
        proxyInput.setHintTextColor(P5.DIM);
        proxyInput.setTextColor(C_TEXT);
        proxyInput.setTextSize(11);
        proxyInput.setSingleLine(true);
        proxyInput.setBackground(P5.slant(this, P5.BLACK, P5.LINE, 1.2f, 6));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.leftMargin = dp(16);
        plp.rightMargin = dp(16);
        plp.topMargin = dp(4);
        root.addView(proxyInput, plp);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(16), dp(8), dp(16), dp(4));

        fetchBtn = mkBtn("查询", C_ACCENT, 0xFF04222A);
        fetchBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { onFetch(); }
        });
        bar.addView(fetchBtn, lp(1.4f));

        Button exp = mkBtn("导出脚本", C_PANEL, C_GOLD);
        exp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { exportScript(); }
        });
        bar.addView(exp, lp(1.2f));

        Button clr = mkBtn("清空", C_PANEL, C_SUB);
        clr.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                items.clear();
                input.setText("");
                render();
            }
        });
        bar.addView(clr, lp(0.8f));

        root.addView(bar);

        ScrollView sv = new ScrollView(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(sv, slp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), dp(6), dp(14), dp(10));
        sv.addView(col);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list);

        scriptPreview = new TextView(this);
        scriptPreview.setTextColor(C_SUB);
        scriptPreview.setTextSize(11);
        scriptPreview.setTextIsSelectable(true);
        scriptPreview.setPadding(0, dp(14), 0, 0);
        col.addView(scriptPreview);

        setContentView(root);
    }

    private Button mkBtn(String t, int bg, int fg) {
        Button b = new Button(this);
        b.setText(t);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setTextColor(bg == C_PANEL ? C_TEXT : P5.WHITE);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setBackground(P5.slant(this, bg == C_PANEL ? P5.BLACK : P5.RED,
                bg == C_PANEL ? P5.LINE : 0, 1.5f, 9));
        return b;
    }

    private LinearLayout.LayoutParams lp(float f) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, f);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        return lp;
    }

    // =====================================================================
    private void scanLocal() {
        new Thread(new Runnable() {
            public void run() {
                File mods = new File(ext(), "game/Mods");
                File[] ds = mods.listFiles();
                int n = 0;
                if (ds != null) for (File d : ds) {
                    if (!d.isDirectory()) continue;
                    String id = readPublishedId(d);
                    if (id == null && d.getName().matches("\\d{6,}")) id = d.getName();
                    if (id != null) {
                        localIds.put(id, d);
                        n++;
                    }
                }
                final int cnt = n;
                ui.post(new Runnable() {
                    public void run() {
                        status.setText("本地已装 " + cnt + " 个工坊模组");
                    }
                });
            }
        }, "ws-local").start();
    }

    private String readPublishedId(File modDir) {
        File f = new File(modDir, "About/PublishedFileId.txt");
        if (!f.isFile()) return null;
        try {
            java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r");
            byte[] b = new byte[(int) Math.min(64, raf.length())];
            raf.readFully(b);
            raf.close();
            String s = new String(b, "UTF-8").trim();
            return s.matches("\\d{6,}") ? s : null;
        } catch (Throwable t) { return null; }
    }

    // =====================================================================
    private void onFetch() {
        final LinkedHashSet<String> ids = parseIds(input.getText().toString());
        if (ids.isEmpty()) { toast("没找到 id，粘链接或数字都行"); return; }
        items.clear();
        for (String id : ids) {
            Item it = new Item();
            it.id = id;
            it.installed = localIds.containsKey(id);
            items.add(it);
        }
        render();
        fetchBtn.setEnabled(false);
        status.setText("查询中… 0/" + items.size());

        new Thread(new Runnable() {
            public void run() {
                int done = 0;
                for (Item it : items) {
                    fetchOne(it);
                    done++;
                    final int d = done;
                    ui.post(new Runnable() {
                        public void run() {
                            status.setText("查询中… " + d + "/" + items.size());
                            render();
                        }
                    });
                }
                ui.post(new Runnable() {
                    public void run() {
                        fetchBtn.setEnabled(true);
                        int miss = 0;
                        for (Item it : items) if (!it.installed) miss++;
                        status.setText("共 " + items.size() + " 个 · 缺失 " + miss);
                    }
                });
            }
        }, "ws-fetch").start();
    }

    private void fetchOne(Item it) {
        List<String> apiUrls = new ArrayList<String>();
        List<String> pageUrls = new ArrayList<String>();
        String api = "https://api.steampowered.com/ISteamRemoteStorage/GetPublishedFileDetails/v1/";
        String page = "https://steamcommunity.com/sharedfiles/filedetails/?id=" + it.id;
        apiUrls.add(api);
        pageUrls.add(page);
        String px = proxyInput == null ? "" : proxyInput.getText().toString().trim();
        if (px.length() > 0) {
            apiUrls.add(viaProxy(px, api));
            pageUrls.add(viaProxy(px, page));
        }

        // 1) 官方 API
        String body = "itemcount=1&publishedfileids%5B0%5D=" + it.id;
        for (String u : apiUrls) {
            String resp = post(u, body, 9000);
            if (resp == null) continue;
            String t = pick(resp, "\"title\"\\s*:\\s*\"(.*?)\"");
            if (t == null) continue;
            it.title = unescape(t);
            String sz = pick(resp, "\"file_size\"\\s*:\\s*\"?(\\d+)");
            if (sz != null) it.size = Long.parseLong(sz);
            String up = pick(resp, "\"time_updated\"\\s*:\\s*\"?(\\d+)");
            if (up != null) it.updated = Long.parseLong(up);
            return;
        }

        // 2) 工坊页面
        for (String u : pageUrls) {
            String html = get(u, 9000);
            if (html == null) continue;
            String t = pick(html, "<div class=\"workshopItemTitle\">(.*?)</div>");
            if (t == null) t = pick(html, "<meta property=\"og:title\" content=\"(.*?)\"");
            if (t == null) continue;
            it.title = unescape(t).trim();
            Matcher m = Pattern.compile("([\\d.]+)\\s*(MB|GB|KB)").matcher(html);
            if (m.find()) {
                double v = Double.parseDouble(m.group(1));
                String u2 = m.group(2);
                if (u2.equals("GB")) v *= 1024;
                else if (u2.equals("KB")) v /= 1024;
                it.size = (long) (v * 1024 * 1024);
            }
            return;
        }

        it.err = "指标取不到（Steam 域名在当前网络不可达）；不影响比对与导出";
    }

    private String viaProxy(String prefix, String url) {
        try {
            String enc = URLEncoder.encode(url, "UTF-8");
            return prefix + enc;
        } catch (Throwable t) {
            return prefix + url;
        }
    }

    private String post(String url, String body, int timeout) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(timeout);
            c.setReadTimeout(timeout);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            byte[] b = body.getBytes("UTF-8");
            c.setFixedLengthStreamingMode(b.length);
            OutputStream out = c.getOutputStream();
            out.write(b);
            out.flush();
            out.close();
            if (c.getResponseCode() != 200) return null;
            return readAll(c.getInputStream());
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private String get(String url, int timeout) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(timeout);
            c.setReadTimeout(timeout);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)");
            if (c.getResponseCode() != 200) return null;
            return readAll(c.getInputStream());
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return new String(bo.toByteArray(), "UTF-8");
    }

    private String pick(String s, String re) {
        Matcher m = Pattern.compile(re, Pattern.DOTALL).matcher(s);
        return m.find() ? m.group(1) : null;
    }

    private String unescape(String s) {
        return s.replace("\\\"", "\"").replace("\\/", "/")
                .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'");
    }

    // =====================================================================
    private LinkedHashSet<String> parseIds(String raw) {
        LinkedHashSet<String> set = new LinkedHashSet<String>();
        Matcher m = Pattern.compile("(?:[?&]id=|/)(\\d{6,})").matcher(raw);
        while (m.find()) set.add(m.group(1));
        Matcher m2 = Pattern.compile("^\\s*(\\d{6,})\\s*$", Pattern.MULTILINE).matcher(raw);
        while (m2.find()) set.add(m2.group(1));
        return set;
    }

    private void render() {
        ui.post(new Runnable() {
            public void run() {
                list.removeAllViews();
                if (items.isEmpty()) return;
                for (Item it : items) {
                    LinearLayout row = new LinearLayout(WorkshopActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(10), dp(8), dp(10), dp(8));

                    TextView tag = new TextView(WorkshopActivity.this);
                    tag.setText(it.installed ? "已装" : "缺");
                    tag.setTextSize(11);
                    tag.setTextColor(it.installed ? C_OK : C_BAD);
                    tag.setWidth(dp(34));
                    row.addView(tag);

                    LinearLayout txt = new LinearLayout(WorkshopActivity.this);
                    txt.setOrientation(LinearLayout.VERTICAL);
                    TextView name = new TextView(WorkshopActivity.this);
                    name.setText(it.title.length() > 0 ? it.title : ("id " + it.id));
                    name.setTextColor(C_TEXT);
                    name.setTextSize(14);
                    txt.addView(name);

                    TextView sub = new TextView(WorkshopActivity.this);
                    String s = it.id;
                    if (it.size > 0) s += "  ·  " + fmtSize(it.size);
                    if (it.updated > 0) s += "  ·  " + new SimpleDateFormat("yyyy-MM-dd", Locale.US)
                            .format(new Date(it.updated * 1000));
                    if (it.err != null) s += "  ·  " + it.err;
                    sub.setText(s);
                    sub.setTextColor(C_SUB);
                    sub.setTextSize(11);
                    txt.addView(sub);
                    row.addView(txt, new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    list.addView(row);
                }
            }
        });
    }

    private void exportScript() {
        if (items.isEmpty()) { toast("先查询"); return; }
        List<Item> miss = new ArrayList<Item>();
        for (Item it : items) if (!it.installed) miss.add(it);
        if (miss.isEmpty()) { toast("没有缺失，都是已装的"); return; }

        StringBuilder sb = new StringBuilder();
        sb.append("@echo off\r\n");
        sb.append("rem Astra 7.3 工坊补包 · 生成于 ")
                .append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date()))
                .append("\r\n");
        sb.append("rem 用法：把 steamcmd.exe 放在同目录，双击本文件；下完去 ")
                .append("Steam\\steamapps\\workshop\\content\\294100 取目录\r\n");
        sb.append("set STEAMCMD=steamcmd.exe\r\n");
        sb.append("%STEAMCMD% +force_install_dir ./steamcmd +login anonymous\r\n");
        for (Item it : miss) {
            sb.append("%STEAMCMD% +login anonymous +workshop_download_item 294100 ")
                    .append(it.id).append(" validate +quit\r\n");
        }
        sb.append("pause\r\n");

        StringBuilder txt = new StringBuilder();
        txt.append("# 缺 ").append(miss.size()).append(" 个工坊模组\n");
        for (Item it : miss) {
            txt.append(it.id).append("\t").append(it.title).append("\n");
        }

        String ts = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date());
        File outDir = new File("/sdcard/Download");
        if (!outDir.isDirectory()) outDir = ext();
        File bat = new File(outDir, "工坊补包_" + ts + ".bat");
        File lst = new File(outDir, "工坊缺失_" + ts + ".txt");
        try {
            write(bat, sb.toString().getBytes("GBK"));
            write(lst, txt.toString().getBytes("UTF-8"));
            String s = "$ steamcmd 脚本\n" + sb.toString();
            scriptPreview.setText(s.length() > 4000 ? s.substring(0, 4000) : s);
            toast("已导出到 " + outDir.getAbsolutePath());
            status.setText("已导出 " + bat.getName());
        } catch (Throwable t) {
            toast("写文件失败：" + t.getMessage());
        }
    }

    private void write(File f, byte[] b) throws Exception {
        FileOutputStream o = new FileOutputStream(f);
        o.write(b);
        o.flush();
        o.close();
    }

    private String fmtSize(long b) {
        if (b >= 1024L * 1024 * 1024) return String.format(Locale.US, "%.2f GB", b / 1073741824.0);
        if (b >= 1024 * 1024) return String.format(Locale.US, "%.1f MB", b / 1048576.0);
        return (b / 1024) + " KB";
    }

    private void toast(final String s) {
        ui.post(new Runnable() {
            public void run() {
                try { Toast.makeText(WorkshopActivity.this, s, Toast.LENGTH_SHORT).show(); }
                catch (Throwable ignore) { }
            }
        });
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
