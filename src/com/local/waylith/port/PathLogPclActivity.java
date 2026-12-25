package com.local.waylith.port;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.RandomAccessFile;

/**
 * 11.6 · 路径与日志（新界面）。
 *
 * 一个页面同时管两件事：把关键目录摊出来（可一键复制，方便手动放包/找存档），
 * 以及看最近一段 Log output.txt 并直接拿去反馈。
 */
public class PathLogPclActivity extends PclPage {

    private TextView logText;
    private String lastLog = "";

    @Override
    protected void onCreate(android.os.Bundle b) {
        setHead("路径与日志", "复制目录 · 看日志 · 一键反馈");
        super.onCreate(b);
    }

    @Override
    protected boolean hasDock() {
        return true;
    }

    private File ext() {
        File f = getExternalFilesDir(null);
        return f == null ? getFilesDir() : f;
    }

    @Override
    protected void onBuild(LinearLayout body) {
        LinearLayout dirs = card();
        dirs.addView(fact("整合包根", ext().getAbsolutePath()));
        dirs.addView(fact("下载收包", new File(ext(), "packs").getAbsolutePath()));
        dirs.addView(fact("模组", new File(ext(), "game/Mods").getAbsolutePath()));
        dirs.addView(fact("ModsConfig", modsConfig().getAbsolutePath()));
        dirs.addView(fact("存档", new File(ext(), "home/unity3d/Ludeon Studios/"
                + "RimWorld by Ludeon Studios/Saves").getAbsolutePath()));
        dirs.addView(fact("贴图备份", new File(ext(), "astra_texbak").getAbsolutePath()));
        dirs.addView(fact("启动器日志", AstraLog.dir(this).getAbsolutePath()));
        addToBody(dirs);

        body.addView(section("复制"));
        entry("复制 packs 路径", "手动把 zip 放进去也行", new Runnable() {
            public void run() { put(new File(ext(), "packs").getAbsolutePath()); }
        });
        entry("复制模组目录", "往里丢解好的模组文件夹", new Runnable() {
            public void run() { put(new File(ext(), "game/Mods").getAbsolutePath()); }
        });
        entry("复制存档目录", "备份 or 换机搬档", new Runnable() {
            public void run() {
                put(new File(ext(), "home/unity3d/Ludeon Studios/"
                        + "RimWorld by Ludeon Studios/Saves").getAbsolutePath());
            }
        });

        body.addView(section("Log output.txt"));
        LinearLayout box = card();
        ScrollView sv = new ScrollView(this);
        logText = PclUi.label(this, "正在读…", 10, PclUi.TEXT, false);
        logText.setTextIsSelectable(true);
        sv.addView(logText);
        box.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(260)));
        addToBody(box);
        loadLog();

        entry("清空日志", "下次启动重新记", new Runnable() {
            public void run() { clearLog(); }
        });

        Button fb = primary("反馈给作者");
        fb.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { feedback(); }
        });
        addToDock(fb, 1f);

        Button share = ghost("分享日志");
        share.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { shareLog(); }
        });
        addToDock(share, 0.9f);

        Button re = ghost("刷新");
        re.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { loadLog(); }
        });
        addToDock(re, 0.7f);
    }

    private File modsConfig() {
        return new File(ext(), "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/"
                + "Config/ModsConfig.xml");
    }

    // ================================================================ 日志

    private void loadLog() {
        new Thread(new Runnable() {
            public void run() {
                String s = "";
                try {
                    File f = LogGuard.logFile(PathLogPclActivity.this);
                    if (f != null && f.isFile()) {
                        RandomAccessFile raf = new RandomAccessFile(f, "r");
                        long len = raf.length();
                        long from = Math.max(0, len - 24000);
                        raf.seek(from);
                        byte[] buf = new byte[(int) (len - from)];
                        raf.readFully(buf);
                        raf.close();
                        s = new String(buf, "UTF-8");
                        if (from > 0) s = "…（只显示末尾 24 KB）\n" + s;
                    }
                } catch (Throwable t) {
                    s = "读日志失败：" + t;
                }
                final String out = s;
                ui.post(new Runnable() {
                    public void run() {
                        lastLog = out;
                        logText.setText(out.length() == 0
                                ? "还没有日志。进一次游戏再回来看。" : out);
                    }
                });
            }
        }, "pcl-log").start();
    }

    private void clearLog() {
        new AlertDialog.Builder(this)
                .setTitle("清空日志")
                .setMessage("Log output.txt 会被清空，出错时就没法回看了。")
                .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        boolean ok = false;
                        try {
                            File f = LogGuard.logFile(PathLogPclActivity.this);
                            if (f != null) {
                                if (f.exists()) ok = f.delete();
                                else ok = true;
                            }
                        } catch (Throwable ignore) {}
                        toast(ok ? "已清空" : "清不掉（还在被游戏占用）");
                        loadLog();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void shareLog() {
        try {
            File f = LogGuard.logFile(this);
            if (f == null || !f.isFile()) { toast("没有日志可分享"); return; }
            AstraShare.toQq(this, f, "Astra 日志 v" + AstraLog.version(this));
        } catch (Throwable t) {
            toast("分享失败：" + t.getMessage());
        }
    }

    private void feedback() {
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("正在提交反馈")
                .setMessage("会把机型信息 + 最近日志带上，正在连服务器…")
                .setNegativeButton("取消", null)
                .create();
        dlg.show();
        AstraFeedback.start(this, "手动反馈", new AstraFeedback.Cb() {
            public void onDone(final boolean ok, final String msg, final String url) {
                if (dlg.isShowing()) dlg.dismiss();
                new AlertDialog.Builder(PathLogPclActivity.this)
                        .setTitle(ok ? "反馈已提交" : "反馈没成功")
                        .setMessage((msg == null ? "" : msg)
                                + (url != null && url.length() > 0 ? "\n\n" + url : "")
                                + "\n\n服务器连不上时，可以直接把日志分享到群里。")
                        .setPositiveButton("知道了", null)
                        .setNeutralButton("复制链接", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                if (url != null) put(url);
                            }
                        })
                        .show();
            }
        });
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
}
