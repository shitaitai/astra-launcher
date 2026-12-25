package com.local.waylith.port;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;

/**
 * 11.6 · 兼容诊断（新界面）。
 *
 * 旧 CompatActivity 是把机型、内存、权限、日志一次性摊在一页上；这里沿用 CompatReport 的采集逻辑，
 * 换成蓝白卡片 + 四个动作：重新采集、导出、分享、复制摘要。
 */
public class DiagPclActivity extends PclPage {

    private TextView bodyText;
    private TextView subText;
    private String last = "";

    @Override
    protected void onCreate(android.os.Bundle b) {
        setHead("兼容诊断", "一页看完整机与整合包状态");
        super.onCreate(b);
        collect();
    }

    @Override
    protected boolean hasDock() {
        return true;
    }

    @Override
    protected void onBuild(LinearLayout body) {
        LinearLayout top = card();
        subText = PclUi.label(this, "正在采集…", 11, PclUi.MUTED, false);
        top.addView(subText);
        addToBody(top);

        LinearLayout box = card();
        ScrollView sv = new ScrollView(this);
        bodyText = PclUi.label(this, "", 11, PclUi.TEXT, false);
        bodyText.setLineSpacing(dp(4), 1f);
        bodyText.setTextIsSelectable(true);
        sv.addView(bodyText);
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(360));
        box.addView(sv, svlp);
        addToBody(box);

        android.widget.Button again = primary("重新采集");
        again.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { collect(); }
        });
        addToDock(again, 1f);

        android.widget.Button exp = ghost("导出");
        exp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { export(); }
        });
        addToDock(exp, 0.8f);

        android.widget.Button share = ghost("分享");
        share.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { share(); }
        });
        addToDock(share, 0.8f);

        entry("复制摘要", "把关键几行复制到剪贴板，方便贴群里", new Runnable() {
            public void run() { copy(); }
        });
    }

    private void collect() {
        subText.setText("正在读机型 / 内存 / 权限 / 日志…");
        bodyText.setText("");
        new Thread(new Runnable() {
            public void run() {
                final String t;
                try {
                    t = CompatReport.text(DiagPclActivity.this, "手动查看", "");
                } catch (Throwable e) {
                    ui.post(new Runnable() {
                        public void run() {
                            bodyText.setText("采集失败：" + e);
                            subText.setText("换个入口再试，或直接导出报告");
                        }
                    });
                    return;
                }
                ui.post(new Runnable() {
                    public void run() {
                        last = t == null ? "" : t;
                        bodyText.setText(last);
                        subText.setText("采集完成 · " + last.length() + " 字 · 可长按复制");
                    }
                });
            }
        }, "pcl-diag").start();
    }

    private void export() {
        if (last.length() == 0) { toast("还在采集"); return; }
        toast("正在写报告…");
        new Thread(new Runnable() {
            public void run() {
                final File f;
                String err = null;
                File out = null;
                try {
                    out = CompatReport.write(DiagPclActivity.this, "手动导出", "");
                } catch (Throwable t) {
                    err = String.valueOf(t.getMessage());
                }
                f = out;
                final String fail = err;
                ui.post(new Runnable() {
                    public void run() {
                        if (fail != null || f == null) { toast("导出失败：" + fail); return; }
                        toast("已导出：" + f.getAbsolutePath());
                        try { AstraShare.toQq(DiagPclActivity.this, f, "Astra 兼容报告"); }
                        catch (Throwable ignore) {}
                    }
                });
            }
        }, "pcl-diag-export").start();
    }

    private void share() {
        if (last.length() == 0) { toast("还在采集"); return; }
        try {
            File f = CompatReport.write(this, "手动分享", "");
            if (f == null || !f.isFile()) { toast("报告没写出来"); return; }
            AstraShare.toQq(this, f, "Astra 兼容报告 v" + AstraLog.version(this));
        } catch (Throwable t) {
            toast("分享失败：" + t.getMessage());
        }
    }

    private void copy() {
        String t = last;
        if (t.length() == 0) { toast("还在采集"); return; }
        if (t.length() > 4000) t = t.substring(0, 4000);
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("Astra 诊断摘要", t));
            toast("已复制 " + t.length() + " 字");
        } catch (Throwable e) {
            toast("复制失败：" + e.getMessage());
        }
    }
}
