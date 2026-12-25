package com.local.waylith.port;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 工坊速装（极简版）：整页只有三样东西——搜索、筛选、下载。
 *   搜到 → 点下载 → 内置 Steam 客户端真下 → WsIntake 自动进 game/Mods 并启用排序。
 * 索引随包内置（57889 条），国区不依赖 steamcommunity；镜像在线时可用镜像那份更新的索引。
 */
public class WsQuickActivity extends Activity {

    static final int BG = 0xFFEFF4FF, PANEL = 0xFFFFFFFF, TXT = 0xFF12233A, SUB = 0xFF6B7B90,
            ACCENT = 0xFF2F6BFF, OK = 0xFF12A150, BAD = 0xFFD93A2B;

    private static final String APP = "294100";
    private static final int LIMIT = 60;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Set<String> installed = new HashSet<String>();
    private final Set<String> busy = new HashSet<String>();
    private final Map<String, ImageView> thumbs = new HashMap<String, ImageView>();

    private EditText input;
    private TextView hint, mirror;
    private LinearLayout list, chips;
    private String ver = "";          // "" 全部 / "1.6" / "1.5"
    private boolean onlyZh = false;
    private List<WsIndex.Row> rows = new ArrayList<WsIndex.Row>();
    private boolean lastMirrorOnline = false;

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        WsZh.load(this);
        WsCover.loadMeta(this);
        setContentView(build());
        try {
            // 自检/分享入口：直接带关键词打开
            String q0 = getIntent() == null ? null : getIntent().getStringExtra("ws_q");
            if (q0 != null && q0.length() > 0) input.setText(q0);
        } catch (Throwable ignore) {
        }
        warm();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 回到这一页先把客户端下完的东西收进 game/Mods 并启用排序
        WsIntake.sweepAsync(this, null);
        scanInstalled();
        render();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ------------------------------------------------------------------ 骨架

    private View build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(12), dp(16), dp(8));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("创意工坊");
        title.setTextColor(TXT);
        title.setTextSize(20);
        head.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mirror = new TextView(this);
        mirror.setText("镜像检测中…");
        mirror.setTextSize(11);
        mirror.setTextColor(SUB);
        mirror.setPadding(dp(8), dp(4), dp(8), dp(4));
        mirror.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                checkMirror();
            }
        });
        head.addView(mirror);
        root.addView(head, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36)));

        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setPadding(0, dp(6), 0, 0);

        input = new EditText(this);
        input.setHint("模组名 / 工坊链接 / ID");
        input.setHintTextColor(SUB);
        input.setTextColor(TXT);
        input.setTextSize(15);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setBackgroundColor(PANEL);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        searchRow.addView(input, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button go = new Button(this);
        go.setText("搜");
        go.setAllCaps(false);
        go.setTextSize(16);
        go.setTextColor(0xFFFFFFFF);
        go.setBackgroundColor(ACCENT);
        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                doSearch();
            }
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(70), dp(48));
        glp.leftMargin = dp(8);
        searchRow.addView(go, glp);
        root.addView(searchRow);

        chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, dp(10), 0, dp(2));
        root.addView(chips);

        hint = new TextView(this);
        hint.setTextColor(SUB);
        hint.setTextSize(12);
        hint.setPadding(0, dp(4), 0, dp(6));
        root.addView(hint);

        ScrollView sc = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sc.addView(list);
        root.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        buildChips();
        return root;
    }

    private void buildChips() {
        chips.removeAllViews();
        addChip("全部", ver.length() == 0 && !onlyZh, new Runnable() {
            public void run() {
                ver = "";
                onlyZh = false;
            }
        });
        addChip("1.6", "1.6".equals(ver) && !onlyZh, new Runnable() {
            public void run() {
                ver = "1.6";
                onlyZh = false;
            }
        });
        addChip("1.5", "1.5".equals(ver) && !onlyZh, new Runnable() {
            public void run() {
                ver = "1.5";
                onlyZh = false;
            }
        });
        addChip("中文", onlyZh, new Runnable() {
            public void run() {
                onlyZh = true;
            }
        });
    }

    private void addChip(String text, boolean on, final Runnable act) {
        TextView c = new TextView(this);
        c.setText(text);
        c.setTextSize(13);
        c.setTextColor(on ? 0xFFFFFFFF : SUB);
        c.setBackgroundColor(on ? ACCENT : PANEL);
        c.setPadding(dp(14), dp(7), dp(14), dp(7));
        c.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                act.run();
                buildChips();
                doSearch();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        chips.addView(c, lp);
    }

    // ------------------------------------------------------------------ 数据

    private void warm() {
        new Thread(new Runnable() {
            public void run() {
                WsIndex.load(WsQuickActivity.this);
                ui.post(new Runnable() {
                    public void run() {
                        doSearch();
                    }
                });
            }
        }, "ws-index").start();
        checkMirror();
        ui.postDelayed(new Runnable() {
            public void run() {
                // 客户端下完的新条目：扫一次收货口，装进 game/Mods 并启用排序
                WsIntake.sweepAsync(WsQuickActivity.this, new Runnable() {
                    public void run() {
                        ui.post(new Runnable() {
                            public void run() {
                                scanInstalled();
                                render();
                            }
                        });
                    }
                });
                ui.postDelayed(this, 4000);
            }
        }, 2000);
    }

    private File modsDir() {
        return new File(new File(WorkshopStore.ext(this), "game"), "Mods");
    }

    private void scanInstalled() {
        File md = modsDir();
        File[] kids = md.listFiles();
        if (kids == null) return;
        Set<String> now = new HashSet<String>();
        for (File kid : kids) {
            if (!kid.isDirectory()) continue;
            String n = kid.getName();
            int u = n.indexOf('_');
            String id = u > 0 ? n.substring(0, u) : n;
            if (id.matches("\\d{6,}")) {
                now.add(id);
                continue;
            }
            File pid = new File(kid, "About/PublishedFileId.txt");
            if (pid.isFile()) {
                try {
                    String s = readSmall(pid);
                    if (s.matches("\\d{6,}")) now.add(s);
                } catch (Throwable ignore) {
                }
            }
        }
        installed.clear();
        installed.addAll(now);
    }

    /** 版本太多时只显示最新的两个，比如 1.5/1.6。 */
    private static String lastTwo(String vers) {
        String[] parts = vers.split(",");
        if (parts.length <= 2) return vers.replace(",", "/");
        return parts[parts.length - 2] + "/" + parts[parts.length - 1];
    }

    private static String readSmall(File f) throws java.io.IOException {
        java.io.InputStream in = new java.io.FileInputStream(f);
        try {
            byte[] buf = new byte[64];
            int n = in.read(buf);
            if (n <= 0) return "";
            return new String(buf, 0, n, "UTF-8").trim();
        } finally {
            try {
                in.close();
            } catch (Throwable ignore) {
            }
        }
    }

    private void doSearch() {
        hideKb();
        String q = input.getText() == null ? "" : input.getText().toString().trim();
        String id = pickId(q);
        if (id != null && q.length() > 0 && !q.equals(id)) {
            // 粘的是链接：直接按 id 走
            q = id;
        }
        if (!WsIndex.loaded()) {
            hint.setText("索引还没加载好，稍等一下…");
            return;
        }
        rows = searchBoth(q);
        scanInstalled();
        render();
        String scope = q.length() == 0 ? "全部" : "「" + q + "」";
        hint.setText(rows.size() >= LIMIT
                ? scope + " 前 " + LIMIT + " 条（共 " + WsIndex.size() + " 条索引，继续输入缩小范围）"
                : scope + " 命中 " + rows.size() + " 条 · 索引 " + WsIndex.size() + " 条/" + WsIndex.source());
    }

    /** 中文关键词也走一遍反向翻译，两路各取一半再交替排，谁都挤不掉谁。 */
    private List<WsIndex.Row> searchBoth(String q) {
        int half = Math.max(10, LIMIT / 2);
        List<WsIndex.Row> a = WsIndex.search(q, onlyZh, ver, half);
        String en = WsZh.queryToEn(q);
        if (en.equals(q)) return a;
        List<WsIndex.Row> b = WsIndex.search(en, onlyZh, ver, half);
        List<WsIndex.Row> out = new ArrayList<WsIndex.Row>();
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < Math.max(a.size(), b.size()); i++) {
            if (i < a.size() && seen.add(a.get(i).id)) out.add(a.get(i));
            if (i < b.size() && seen.add(b.get(i).id)) out.add(b.get(i));
            if (out.size() >= LIMIT) break;
        }
        return out;
    }

    private static String pickId(String s) {        if (s == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("id=(\\d{6,})").matcher(s);
        if (m.find()) return m.group(1);
        if (s.trim().matches("\\d{6,}")) return s.trim();
        return null;
    }

    private void hideKb() {
        try {
            InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(input.getWindowToken(), 0);
        } catch (Throwable ignore) {
        }
    }

    // ------------------------------------------------------------------ 镜像

    private void checkMirror() {
        mirror.setTextColor(SUB);
        mirror.setText("镜像检测中…");
        new Thread(new Runnable() {
            public void run() {
                final int r = WsMirror.ping();
                final int ms = WsMirror.latency;
                ui.post(new Runnable() {
                    public void run() {
                        if (r >= 0) {
                            lastMirrorOnline = true;
                            mirror.setTextColor(OK);
                            mirror.setText("● 镜像在线 " + ms + "ms");
                        } else if (r == -2) {
                            lastMirrorOnline = true;
                            mirror.setTextColor(OK);
                            mirror.setText("● 服务器在线（旧版）");
                        } else {
                            lastMirrorOnline = false;
                            mirror.setTextColor(BAD);
                            mirror.setText("● 镜像离线 · 直连可下");
                        }
                    }
                });
                if (r >= 0) pullIndex();
            }
        }, "ws-mirror").start();
    }

    /** 镜像在线就把更新的整份索引拉下来换上，失败无所谓。 */
    private void pullIndex() {
        try {
            byte[] gz = WsNet.get(WsMirror.norm(WsMirror.baseOrDefault()) + "/ws/index.txt.gz",
                    null, 20000, false);
            if (gz != null && WsIndex.install(this, gz)) {
                ui.post(new Runnable() {
                    public void run() {
                        doSearch();
                    }
                });
            }
        } catch (Throwable ignore) {
        }
    }

    // ------------------------------------------------------------------ 渲染

    private void render() {
        if (list == null) return;
        list.removeAllViews();
        thumbs.clear();
        if (rows.isEmpty()) {
            TextView e = new TextView(this);
            e.setText(WsIndex.loaded()
                    ? "没命中。换个关键词，或黏工坊链接 / ID。"
                    : "正在读工坊索引…");
            e.setTextColor(SUB);
            e.setTextSize(13);
            list.addView(e);
            return;
        }
        for (WsIndex.Row r : rows) {
            list.addView(row(r));
        }
        kickCovers();
    }

    /** 先补详情（拿封面地址），再逐个把图贴上。 */
    private void kickCovers() {
        if (rows.isEmpty()) return;
        final List<String> ids = new ArrayList<String>();
        for (WsIndex.Row r : rows) ids.add(r.id);
        WsCover.ensureMeta(this, ids, new Runnable() {
            public void run() {
                ui.post(new Runnable() {
                    public void run() {
                        for (final WsIndex.Row r : rows) {
                            final ImageView iv = thumbs.get(r.id);
                            if (iv == null) continue;
                            String url = WsCover.coverUrl(r.id);
                            if (url.length() < 8) continue;
                            WsCover.load(WsQuickActivity.this, r.id, url, new WsCover.Callback() {
                                public void onBitmap(final String id, final Bitmap bm) {
                                    if (bm == null) return;
                                    ui.post(new Runnable() {
                                        public void run() {
                                            ImageView v = thumbs.get(id);
                                            if (v == null || !id.equals(String.valueOf(v.getTag()))) return;
                                            v.setImageBitmap(bm);
                                            v.setVisibility(View.VISIBLE);
                                        }
                                    });
                                }
                            });
                        }
                    }
                });
            }
        });
    }

    /** 左边封面：有图贴图，没图显示首字母色块占位。 */
    private View cover(final WsIndex.Row r, String zhName) {
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(0xFFE2EAF6);

        TextView ph = new TextView(this);
        String letter = zhName != null && zhName.length() > 0 ? zhName.substring(0, 1) : "?";
        ph.setText(letter);
        ph.setTextColor(0xFF7C8DA6);
        ph.setTextSize(20);
        ph.setGravity(Gravity.CENTER);
        frame.addView(ph, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setTag(r.id);
        iv.setVisibility(View.GONE);
        frame.addView(iv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        thumbs.put(r.id, iv);
        return frame;
    }

    private View row(final WsIndex.Row r) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackgroundColor(PANEL);
        box.setPadding(dp(10), dp(10), dp(10), dp(10));

        String zhName = WsZh.toZh(r.name);
        View cv = cover(r, zhName);
        LinearLayout.LayoutParams cvlp = new LinearLayout.LayoutParams(dp(58), dp(58));
        cvlp.rightMargin = dp(11);
        box.addView(cv, cvlp);

        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);

        TextView t = new TextView(this);
        t.setText(zhName);
        t.setTextColor(TXT);
        t.setTextSize(15);
        t.setMaxLines(2);
        txt.addView(t);

        // 译名和原名不一样时，把英文原名留一行小字，方便对照工坊页面
        if (!zhName.equals(r.name)) {
            TextView o = new TextView(this);
            o.setText(r.name);
            o.setTextColor(0xFF93A2B5);
            o.setTextSize(10);
            o.setMaxLines(1);
            o.setSingleLine(true);
            o.setEllipsize(android.text.TextUtils.TruncateAt.END);
            txt.addView(o);
        }

        TextView m = new TextView(this);
        StringBuilder sb = new StringBuilder();
        if (r.vers != null && r.vers.length() > 0) sb.append("适配 ").append(lastTwo(r.vers));
        long size = WsCover.sizeOf(r.id);
        if (size > 0) {
            if (sb.length() > 0) sb.append(" · ");
            if (size >= 1048576L) {
                sb.append(String.format(Locale.US, "%.1fMB", size / 1048576.0));
            } else {
                sb.append(Math.max(1, size / 1024)).append("KB");
            }
        }
        if (sb.length() > 0) sb.append(" · ");
        sb.append(r.id);
        m.setText(sb.toString());
        m.setTextColor(SUB);
        m.setTextSize(11);
        m.setMaxLines(1);
        txt.addView(m);
        box.addView(txt, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final boolean done = installed.contains(r.id);
        final boolean running = busy.contains(r.id);
        Button dl = new Button(this);
        dl.setText(done ? "已装" : (running ? "下载中" : "下载"));
        dl.setAllCaps(false);
        dl.setTextSize(13);
        dl.setTextColor(done ? OK : 0xFFFFFFFF);
        dl.setBackgroundColor(done ? BG : ACCENT);
        dl.setEnabled(!done && !running);
        dl.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                busy.add(r.id);
                render();
                hint.setTextColor(SUB);
                hint.setText("已交给内置客户端下载：" + r.name + "（下完自动进 Mods 并启用排序）");
                try {
                    WsdlHost.download(WsQuickActivity.this, APP, r.id);
                    // 它只认 onCreate 那条路，所以会把自己的界面带到前台；
                    // 0.8 秒后把极简页顶回来，下载由它的前台服务继续跑，用户不用看到那套复杂界面。
                    ui.postDelayed(new Runnable() {
                        public void run() {
                            try {
                                android.content.Intent i =
                                        new android.content.Intent(WsQuickActivity.this, WsQuickActivity.class);
                                i.addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                        | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
                                startActivity(i);
                            } catch (Throwable ignore) {
                            }
                        }
                    }, 800);
                } catch (Throwable t) {
                    busy.remove(r.id);
                    hint.setTextColor(BAD);
                    hint.setText("拉起下载失败：" + t);
                    render();
                }
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(84), dp(38));
        blp.leftMargin = dp(10);
        box.addView(dl, blp);

        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        boxLp.bottomMargin = dp(6);
        box.setLayoutParams(boxLp);
        return box;
    }
}
