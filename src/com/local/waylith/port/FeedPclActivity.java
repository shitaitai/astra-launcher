package com.local.waylith.port;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 11.6 · 整合包发布台（新界面）。
 *
 * 读同一份 packs 资源表（PacksFeed），列出每个包的本体版本 / 模组数 / 大小 / 说明，
 * 点开能复制夸克、迅雷链接，或直接跳网盘。缓存读不到就提示联网刷新。
 */
public class FeedPclActivity extends PclPage {

    private final List<PacksFeed.Pack> packs = new ArrayList<PacksFeed.Pack>();
    private LinearLayout listBox;
    private TextView stateText;
    private boolean loading = false;

    @Override
    protected void onCreate(android.os.Bundle b) {
        setHead("发布台", "作者推上来的整合包都在这里");
        super.onCreate(b);
        File cache = cache();
        List<PacksFeed.Pack> c = null;
        try { c = PacksFeed.loadCache(cache); } catch (Throwable ignore) {}
        if (c != null && !c.isEmpty()) {
            packs.addAll(c);
            render();
        }
        refresh();
    }

    @Override
    protected boolean hasDock() {
        return true;
    }

    private File cache() {
        return new File(getExternalFilesDir(null), "packs_cache.json");
    }

    @Override
    protected void onBuild(LinearLayout body) {
        LinearLayout top = card();
        stateText = PclUi.label(this, packs.isEmpty() ? "正在拉资源表…" : "本地缓存 " + packs.size() + " 个包",
                12, PclUi.MUTED, false);
        top.addView(stateText);
        addToBody(top);

        listBox = PclUi.column(this);
        body.addView(listBox);

        Button again = primary("刷新资源表");
        again.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { refresh(); }
        });
        addToDock(again, 1f);
    }

    private void refresh() {
        if (loading) { toast("正在拉取"); return; }
        loading = true;
        stateText.setText("正在联网拉取…");
        new Thread(new Runnable() {
            public void run() {
                final StringBuilder info = new StringBuilder();
                List<PacksFeed.Pack> got = null;
                String err = null;
                try {
                    got = PacksFeed.fetch(cache(), info);
                } catch (Throwable t) {
                    err = String.valueOf(t.getMessage());
                }
                final List<PacksFeed.Pack> g = got;
                final String e = err;
                final String note = info.toString();
                ui.post(new Runnable() {
                    public void run() {
                        loading = false;
                        if (g != null && !g.isEmpty()) {
                            packs.clear();
                            packs.addAll(g);
                            render();
                            stateText.setText("已更新 " + packs.size() + " 个包"
                                    + (note.length() > 0 ? " · " + note : ""));
                        } else {
                            if (packs.isEmpty()) {
                                stateText.setText("拉不到资源表" + (e != null ? ("：" + e)
                                        : "（断网 / 作者没推过包）"));
                                render();
                            } else {
                                stateText.setText("这次没拉到新的，先看缓存 " + packs.size() + " 个");
                            }
                        }
                    }
                });
            }
        }, "pcl-feed").start();
    }

    private void render() {
        if (listBox == null) return;
        listBox.removeAllViews();
        if (packs.isEmpty()) {
            listBox.addView(para("还没有包。点下面刷新，或让作者在发布台推一个。", 12, PclUi.MUTED));
            return;
        }
        for (int i = 0; i < packs.size(); i++) {
            final PacksFeed.Pack pk = packs.get(i);
            LinearLayout card = card();
            card.addView(PclUi.label(this, nn(pk.name, "未命名整合包"), 14, PclUi.TEXT, true));

            StringBuilder meta = new StringBuilder();
            if (pk.version != null && pk.version.length() > 0) meta.append("本体 ").append(pk.version);
            if (pk.mods != null && pk.mods.length() > 0) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(pk.mods).append(" 模组");
            }
            if (pk.size != null && pk.size.length() > 0) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(pk.size);
            }
            if (meta.length() > 0) {
                TextView m = PclUi.label(this, meta.toString(), 11, PclUi.BLUE, true);
                m.setPadding(0, dp(4), 0, 0);
                card.addView(m);
            }
            if (pk.desc != null && pk.desc.trim().length() > 0) {
                TextView d = PclUi.label(this, pk.desc.trim(), 11, PclUi.MUTED, false);
                d.setPadding(0, dp(6), 0, 0);
                d.setMaxLines(4);
                card.addView(d);
            }

            LinearLayout acts = PclUi.row(this);
            acts.setPadding(0, dp(9), 0, 0);
            if (pk.quark != null && pk.quark.length() > 0) {
                acts.addView(mini("夸克", new Runnable() {
                    public void run() { open(pk.quark, "夸克网盘"); }
                }));
            }
            if (pk.xunlei != null && pk.xunlei.length() > 0) {
                acts.addView(mini("迅雷", new Runnable() {
                    public void run() { open(pk.xunlei, "迅雷网盘"); }
                }));
            }
            acts.addView(mini("复制链接", new Runnable() {
                public void run() { copyLinks(pk); }
            }));
            card.addView(acts);

            addToBody(card);
        }
    }

    private TextView mini(String text, final Runnable r) {
        TextView t = PclUi.label(this, text, 11, PclUi.BLUE, true);
        t.setPadding(dp(12), dp(7), dp(12), dp(7));
        t.setBackground(PclUi.buttonBg(this, false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        t.setLayoutParams(lp);
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { r.run(); }
        });
        return t;
    }

    private void open(final String url, final String label) {
        new AlertDialog.Builder(this)
                .setTitle(label)
                .setMessage(url)
                .setPositiveButton("打开", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        try {
                            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                        } catch (Throwable t) {
                            toast("没装 " + label + "，已复制链接");
                            put(url);
                        }
                    }
                })
                .setNeutralButton("只复制", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { put(url); }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void copyLinks(PacksFeed.Pack pk) {
        StringBuilder sb = new StringBuilder();
        sb.append(nn(pk.name, "整合包"));
        if (pk.version != null && pk.version.length() > 0) sb.append(" · ").append(pk.version);
        sb.append('\n');
        if (pk.quark != null && pk.quark.length() > 0) sb.append("夸克：").append(pk.quark).append('\n');
        if (pk.xunlei != null && pk.xunlei.length() > 0) sb.append("迅雷：").append(pk.xunlei).append('\n');
        put(sb.toString());
    }

    private void put(String s) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("Astra", s));
            toast("已复制");
        } catch (Throwable t) {
            toast("复制失败");
        }
    }

    private static String nn(String s, String def) {
        return s == null || s.trim().length() == 0 ? def : s.trim();
    }
}
