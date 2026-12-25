package com.local.waylith.port;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 11.6 · 贴图压缩（新界面）。
 *
 * 引擎在 TexJob 里，这页只管选范围、选缩放、看进度、回滚。
 * 原来的「全部 / 单模组」两级范围和「关闭 / ≤1024 / ≤512」三档降采样一个不少。
 */
public class TexPclActivity extends PclPage {

    private static final long MIN_BYTES = 8L * 1024L;

    private File scopeDir;
    private int maxEdge = 0;
    private long[] stat = new long[]{0, 0, 0};
    private boolean scanned = false;
    private boolean running = false;
    private final boolean[] stop = new boolean[]{false};

    private TextView statText, scopeBtn, scaleBtn, logText;
    private ProgressBar bar;
    private Button runBtn;

    @Override
    protected void onCreate(android.os.Bundle b) {
        setHead("贴图压缩", "只重编码 · 可选降采样 · 先备份再动原图");
        super.onCreate(b);
        startScan();
    }

    @Override
    protected boolean hasDock() {
        return true;
    }

    @Override
    protected void onBuild(LinearLayout body) {
        LinearLayout top = card();
        statText = PclUi.label(this, "正在扫描…", 13, PclUi.TEXT, true);
        top.addView(statText);
        TextView t = PclUi.label(this, "只处理 Textures 下 ≥8 KB 的 PNG；压完反而变大就放弃，原图不动。",
                11, PclUi.MUTED, false);
        t.setPadding(0, dp(6), 0, 0);
        top.addView(t);
        addToBody(top);

        LinearLayout chips = PclUi.row(this);
        chips.setPadding(0, dp(10), 0, dp(4));
        scopeBtn = PclUi.label(this, "范围：全部", 12, PclUi.BLUE, true);
        scopeBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
        scopeBtn.setBackground(PclUi.buttonBg(this, false));
        scopeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickScope(); }
        });
        chips.addView(scopeBtn);

        scaleBtn = PclUi.label(this, "缩放：关闭", 12, PclUi.BLUE, true);
        scaleBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
        scaleBtn.setBackground(PclUi.buttonBg(this, false));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = dp(8);
        scaleBtn.setLayoutParams(slp);
        scaleBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickScale(); }
        });
        chips.addView(scaleBtn);
        body.addView(chips);

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
        blp.topMargin = dp(10);
        body.addView(bar, blp);

        LinearLayout logCard = card();
        TextView h = PclUi.label(this, "处理日志", 12, PclUi.MUTED, true);
        logCard.addView(h);
        ScrollView sv = new ScrollView(this);
        logText = PclUi.label(this, "", 10, PclUi.TEXT, false);
        logText.setTextIsSelectable(true);
        sv.addView(logText);
        logCard.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(200)));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(10);
        body.addView(logCard, llp);

        entry("回滚到某次备份", "astra_texbak 里按时间倒序列出", new Runnable() {
            public void run() { pickRollback(); }
        });

        runBtn = primary("开始压缩");
        runBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { onRun(); }
        });
        addToDock(runBtn, 1.2f);

        Button check = ghost("重新扫描");
        check.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { startScan(); }
        });
        addToDock(check, 0.8f);
    }

    // ================================================================ 扫描

    private void startScan() {
        scanned = false;
        append("[扫描] 开始…");
        new Thread(new Runnable() {
            public void run() {
                stat = TexJob.scan(TexPclActivity.this, scopeDir, MIN_BYTES);
                scanned = true;
                final String s = "PNG " + stat[0] + " 个 · " + TexJob.mb(stat[1])
                        + " · 可处理 " + TexJob.mb(stat[2]);
                ui.post(new Runnable() {
                    public void run() {
                        statText.setText(s);
                        append("[扫描] " + s);
                    }
                });
            }
        }, "tex-scan").start();
    }

    private void pickScope() {
        final File root = TexJob.modsDir(this);
        File[] ds = root.listFiles();
        final List<File> withTex = new ArrayList<File>();
        if (ds != null) for (File d : ds) {
            if (d.isDirectory() && new File(d, "Textures").isDirectory()) withTex.add(d);
        }
        java.util.Collections.sort(withTex, new java.util.Comparator<File>() {
            public int compare(File a, File b) { return a.getName().compareToIgnoreCase(b.getName()); }
        });
        final String[] names = new String[withTex.size() + 1];
        names[0] = "全部模组（" + withTex.size() + " 个带 Textures）";
        for (int i = 0; i < withTex.size(); i++) {
            File d = withTex.get(i);
            names[i + 1] = readModName(d) + "  ·  " + d.getName();
        }
        new AlertDialog.Builder(this)
                .setTitle("处理范围")
                .setItems(names, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        scopeDir = i == 0 ? null : withTex.get(i - 1);
                        scopeBtn.setText("范围：" + (scopeDir == null ? "全部" : "单模组"));
                        logText.setText("");
                        startScan();
                    }
                })
                .show();
    }

    private void pickScale() {
        final String[] names = {"关闭（只重编码，像素不变）", "长边超过 1024 缩到 1024", "长边超过 512 缩到 512"};
        final int[] vals = {0, 1024, 512};
        new AlertDialog.Builder(this)
                .setTitle("缩放")
                .setItems(names, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        maxEdge = vals[i];
                        scaleBtn.setText("缩放：" + (maxEdge == 0 ? "关闭" : ("≤" + maxEdge)));
                        startScan();
                    }
                })
                .show();
    }

    private String readModName(File d) {
        File ax = new File(d, "About/About.xml");
        if (!ax.isFile()) return d.getName();
        try {
            ModAbout a = ModAbout.of(ax);
            String n = a == null ? "" : a.name();
            if (n != null && n.trim().length() > 0) return n.trim();
        } catch (Throwable ignore) {}
        return d.getName();
    }

    // ================================================================ 跑

    private void onRun() {
        if (running) {
            stop[0] = true;
            runBtn.setText("停止中…");
            return;
        }
        if (!scanned) { toast("还在扫描，稍等"); return; }
        if (stat[2] <= 0) { toast("没有可处理的 PNG"); return; }
        new AlertDialog.Builder(this)
                .setTitle("开始压缩")
                .setMessage("将处理所有 Textures 下 ≥8 KB 的 PNG。\n\n"
                        + "缩放：" + (maxEdge == 0 ? "关闭（只重编码）" : ("长边 ≤" + maxEdge))
                        + "\n原图：先移到 astra_texbak/ 再处理，可回滚"
                        + "\n\n逐张进行，随时能停；已经压过的不会重复压。")
                .setPositiveButton("开始", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) { runCompress(); }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void runCompress() {
        running = true;
        stop[0] = false;
        runBtn.setText("停止");
        bar.setProgress(0);
        new Thread(new Runnable() {
            public void run() {
                TexJob.run(TexPclActivity.this, scopeDir, maxEdge, true, MIN_BYTES,
                        new TexJob.Cb() {
                            public void onLog(final String s) { append(s); }
                            public void onStat(final String s) {
                                ui.post(new Runnable() {
                                    public void run() { statText.setText(s); }
                                });
                            }
                            public void onBar(final int p) {
                                ui.post(new Runnable() {
                                    public void run() { bar.setProgress(p); }
                                });
                            }
                            public void onDone(final String tail) {
                                ui.post(new Runnable() {
                                    public void run() {
                                        running = false;
                                        runBtn.setText("开始压缩");
                                        toast("压缩结束");
                                    }
                                });
                            }
                        }, stop);
            }
        }, "tex-run").start();
    }

    private void pickRollback() {
        final List<File> dirs = TexJob.backupStamps(this);
        if (dirs.isEmpty()) { toast("没有备份"); return; }
        final String[] names = new String[dirs.size()];
        for (int i = 0; i < dirs.size(); i++) names[i] = dirs.get(i).getName();
        new AlertDialog.Builder(this)
                .setTitle("回滚哪一次？")
                .setItems(names, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) { rollback(dirs.get(i)); }
                })
                .show();
    }

    private void rollback(final File stamp) {
        toast("正在回滚…");
        new Thread(new Runnable() {
            public void run() {
                final int[] n = TexJob.restore(TexPclActivity.this, stamp);
                ui.post(new Runnable() {
                    public void run() {
                        append("[回滚] " + stamp.getName() + " · 还原 " + n[0] + " 张，失败 " + n[1]);
                        toast("回滚完成：还原 " + n[0] + " 张");
                        startScan();
                    }
                });
            }
        }, "tex-rollback").start();
    }

    private void append(final String s) {
        ui.post(new Runnable() {
            public void run() {
                if (logText == null) return;
                CharSequence old = logText.getText();
                String all = old + s + "\n";
                if (all.length() > 40000) all = all.substring(all.length() - 40000);
                logText.setText(all);
            }
        });
    }
}
