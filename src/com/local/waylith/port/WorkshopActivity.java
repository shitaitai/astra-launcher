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
    private EditText relayInput;
    private Button relayTestBtn;
    private WorkshopStore store;

    private static final String PREF = "astra_hub";
    private static final String K_RELAY = "ws_relay";

    private final List<Item> items = new ArrayList<Item>();
    private final Map<String, File> localIds = new HashMap<String, File>();

    static final class Item {
        String id;
        String title = "";
        long size = -1;
        long updated = -1;
        boolean installed;
        boolean working;
        String note;
        String err;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        w.setStatusBarColor(C_BG);
        w.setNavigationBarColor(C_BG);
        Astra7Ui.intro(this);
        store = new WorkshopStore(this, new WorkshopStore.Sink() {
            public void onChange() { render(); }
            public void onStatus(final String s) {
                ui.post(new Runnable() {
                    public void run() { if (status != null) status.setText(s); }
                });
            }
        });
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
        hint.setText("粘工坊链接或 id → 查询 → 「直下」直接装进 game/Mods。直下走电脑上的中转（电脑跑 astra_workshop_relay.py，手机同一 WiFi 填电脑地址）；中转连不上就退回导出 steamcmd 脚本。");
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

        LinearLayout relayRow = new LinearLayout(this);
        relayRow.setOrientation(LinearLayout.HORIZONTAL);
        relayRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.leftMargin = dp(16);
        rlp.rightMargin = dp(16);
        rlp.topMargin = dp(4);

        relayInput = new EditText(this);
        relayInput.setHint("中转地址 http://192.168.1.5:8765");
        relayInput.setHintTextColor(P5.DIM);
        relayInput.setTextColor(C_TEXT);
        relayInput.setTextSize(11);
        relayInput.setSingleLine(true);
        relayInput.setBackground(P5.slant(this, P5.BLACK, P5.LINE, 1.2f, 6));
        relayInput.setText(getSharedPreferences(PREF, MODE_PRIVATE).getString(K_RELAY, ""));
        relayRow.addView(relayInput, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        relayTestBtn = mkBtn("测连接", C_PANEL, C_GOLD);
        relayTestBtn.setTextSize(12);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(6);
        relayRow.addView(relayTestBtn, tlp);
        relayTestBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { testRelay(); }
        });

        root.addView(relayRow, rlp);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(16), dp(8), dp(16), dp(4));

        fetchBtn = mkBtn("查询", C_ACCENT, 0xFF04222A);
        fetchBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { onFetch(); }
        });
        bar.addView(fetchBtn, lp(1.2f));

        Button allDl = mkBtn("全部直下", C_PANEL, C_OK);
        allDl.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { downloadAll(); }
        });
        bar.addView(allDl, lp(1.2f));

        Button exp = mkBtn("导出脚本", C_PANEL, C_GOLD);
        exp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { exportScript(); }
        });
        bar.addView(exp, lp(1.1f));

        Button clr = mkBtn("清空", C_PANEL, C_SUB);
        clr.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                items.clear();
                input.setText("");
                render();
            }
        });
        bar.addView(clr, lp(0.7f));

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
                    if (it.note != null) s += "  ·  " + it.note;
                    if (it.err != null) s += "  ·  " + it.err;
                    sub.setText(s);
                    sub.setTextColor(C_SUB);
                    sub.setTextSize(11);
                    txt.addView(sub);
                    row.addView(txt, new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    if (!it.installed) {
                        Button one = mkBtn(it.working ? "…" : "直下", C_PANEL, C_OK);
                        one.setTextSize(12);
                        one.setEnabled(!it.working);
                        final Item target = it;
                        one.setOnClickListener(new View.OnClickListener() {
                            public void onClick(View v) { relayOne(target); }
                        });
                        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                                dp(64), ViewGroup.LayoutParams.WRAP_CONTENT);
                        olp.leftMargin = dp(6);
                        row.addView(one, olp);
                    }

                    list.addView(row);
                }
            }
        });
    }

    // ================================================================= 中转直下
    private String relayBase() {
        String v = relayInput == null ? "" : relayInput.getText().toString().trim();
        if (v.length() == 0) return "";
        if (!v.startsWith("http://") && !v.startsWith("https://")) v = "http://" + v;
        while (v.endsWith("/")) v = v.substring(0, v.length() - 1);
        getSharedPreferences(PREF, MODE_PRIVATE).edit().putString(K_RELAY, v).apply();
        return v;
    }

    private void testRelay() {
        final String base = relayBase();
        if (base.length() == 0) { toast("先填中转地址，例如 http://192.168.1.5:8765"); return; }
        relayTestBtn.setEnabled(false);
        status.setText("测连接 " + base + " …");
        new Thread(new Runnable() {
            public void run() {
                long t0 = System.currentTimeMillis();
                String r = httpText(base + "/ping", 6000);
                final long ms = System.currentTimeMillis() - t0;
                final boolean ok = r != null && r.contains("astra_relay");
                ui.post(new Runnable() {
                    public void run() {
                        relayTestBtn.setEnabled(true);
                        if (ok) {
                            status.setText("中转可用 · " + ms + "ms · " + base);
                            toast("中转通了");
                        } else {
                            status.setText("中转连不上（检查电脑是否在跑 relay、是否同一 WiFi）");
                            toast("连不上中转");
                        }
                    }
                });
            }
        }, "ws-ping").start();
    }

    private void downloadAll() {
        List<Item> miss = new ArrayList<Item>();
        for (Item it : items) if (!it.installed) miss.add(it);
        if (miss.isEmpty()) { toast("没有缺失的"); return; }
        final String base = relayBase();
        if (base.length() == 0) { toast("先填中转地址（电脑跑 relay 脚本）"); return; }
        new Thread(new Runnable() {
            public void run() {
                int okN = 0, bad = 0;
                List<Item> todo = new ArrayList<Item>();
                for (Item it : items) if (!it.installed) todo.add(it);
                for (Item it : todo) {
                    if (fetchOneViaRelay(it, base)) okN++; else bad++;
                }
                final int a = okN, b = bad;
                ui.post(new Runnable() {
                    public void run() {
                        scanLocal();
                        status.setText("直下完成 · 成功 " + a + " · 失败 " + b);
                    }
                });
            }
        }, "ws-all").start();
    }

    private void relayOne(final Item it) {
        if (it.working) return;
        final String base = relayBase();
        if (base.length() == 0) { toast("先在下面填中转地址（电脑跑 relay）"); return; }
        new Thread(new Runnable() {
            public void run() {
                boolean ok = fetchOneViaRelay(it, base);
                final boolean fok = ok;
                ui.post(new Runnable() {
                    public void run() {
                        scanLocal();
                        if (fok) toast("已装进 game/Mods");
                    }
                });
            }
        }, "ws-one").start();
    }

    /** 走中转拉一条工坊条目并装进 game/Mods，返回是否成功。 */
    private boolean fetchOneViaRelay(final Item it, final String base) {
        it.working = true;
        setNote(it, "排队…");
        ui.post(new Runnable() { public void run() { render(); } });
        try {
            String resp = httpText(base + "/fetch?appid=294100&id=" + it.id, 900000);
            if (resp == null) {
                setNote(it, "中转没响应（脚本没跑/不同网段）");
                return fail(it);
            }
            if (!resp.contains("\"ok\": true") && !resp.contains("\"ok\":true")) {
                String e = pick(resp, "\"err\"\\s*:\\s*\"(.*?)\"");
                setNote(it, "中转拒绝：" + (e == null ? "未知" : unescape(e)));
                return fail(it);
            }
            final String path = pick(resp, "\"url\"\\s*:\\s*\"(.*?)\"");
            if (path == null) { setNote(it, "中转没给下载地址"); return fail(it); }
            setNote(it, "拉包…");
            ui.post(new Runnable() { public void run() { render(); } });

            File dir = new File(getCacheDir(), "astra_ws");
            if (!dir.isDirectory()) dir.mkdirs();
            File zip = new File(dir, "relay_" + it.id + ".zip");
            if (zip.exists()) zip.delete();
            long got = httpTo(base + path, zip);
            if (got <= 0) { setNote(it, "包没下下来"); return fail(it); }
            setNote(it, "解压安装 " + fmtSize(got) + "…");
            ui.post(new Runnable() { public void run() { render(); } });

            WorkshopStore.Item w = new WorkshopStore.Item();
            w.id = it.id;
            w.title = it.title;
            String msg = store.install(zip, w);
            zip.delete();
            if (msg != null) {
                setNote(it, "安装失败：" + msg);
                return fail(it);
            }
            it.installed = true;
            it.working = false;
            it.note = "已装 " + fmtSize(got);
            it.err = null;
            ui.post(new Runnable() { public void run() { render(); } });
            return true;
        } catch (Throwable t) {
            setNote(it, "失败：" + t.getMessage());
            return fail(it);
        }
    }

    private boolean fail(Item it) {
        it.working = false;
        it.err = null;
        ui.post(new Runnable() { public void run() { render(); } });
        return false;
    }

    private void setNote(Item it, String n) {
        it.note = n;
        final String id = it.id, msg = n;
        ui.post(new Runnable() {
            public void run() {
                if (status != null) status.setText(id + " · " + msg);
            }
        });
    }

    private String httpText(String url, int timeout) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(timeout);
            c.setRequestProperty("User-Agent", "Astra/11.4");
            if (c.getResponseCode() != 200) return null;
            return readAll(c.getInputStream());
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private long httpTo(String url, File dst) {
        HttpURLConnection c = null;
        InputStream in = null;
        OutputStream out = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(120000);
            c.setRequestProperty("User-Agent", "Astra/11.4");
            if (c.getResponseCode() != 200) return -1;
            in = c.getInputStream();
            out = new FileOutputStream(dst);
            byte[] buf = new byte[64 * 1024];
            long got = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                got += n;
            }
            out.flush();
            return got;
        } catch (Throwable t) {
            return -1;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignore) { }
            try { if (out != null) out.close(); } catch (Throwable ignore) { }
            if (c != null) c.disconnect();
        }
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
