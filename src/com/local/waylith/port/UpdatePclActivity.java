package com.local.waylith.port;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;

/**
 * 11.6 · 检查更新（新界面）。
 *
 * 旧 hub 的更新页搬过来：显示当前版本与仓库，检查 GitHub Release，
 * 有新版就下载并拉起系统安装器；下载通道模板和仓库都能改，存在原来的 prefs 里。
 */
public class UpdatePclActivity extends PclPage {

    private WorkshopStore store;
    private TextView stateText, verText, logText;
    private Button actionBtn;
    private String upVer = "", upUrl = "", upLog = "";
    private boolean found = false;
    private float progress = -1f;
    private String phase = "";

    @Override
    protected void onCreate(android.os.Bundle b) {
        setHead("检查更新", "对 GitHub Release，不经过第三方");
        store = new WorkshopStore(this, null);
        super.onCreate(b);
    }

    @Override
    protected void onDestroy() {
        try { store.shutdown(); } catch (Throwable ignore) {}
        super.onDestroy();
    }

    @Override
    protected boolean hasDock() {
        return true;
    }

    @Override
    protected void onBuild(LinearLayout body) {
        LinearLayout top = card();
        verText = PclUi.label(this, "当前版本 " + Updater.appVersion(this)
                + "（" + Updater.appCode(this) + "）", 14, PclUi.TEXT, true);
        top.addView(verText);
        TextView repo = PclUi.label(this, "更新仓库：" + store.repo(), 11, PclUi.MUTED, false);
        repo.setPadding(0, dp(4), 0, 0);
        top.addView(repo);
        stateText = PclUi.label(this, "点下面「检查更新」", 12, PclUi.BLUE, true);
        stateText.setPadding(0, dp(8), 0, 0);
        top.addView(stateText);
        addToBody(top);

        LinearLayout box = card();
        box.addView(PclUi.label(this, "更新说明", 12, PclUi.MUTED, true));
        logText = PclUi.label(this, "还没检查", 11, PclUi.TEXT, false);
        logText.setPadding(0, dp(6), 0, 0);
        logText.setTextIsSelectable(true);
        box.addView(logText);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(10);
        body.addView(box, blp);

        body.addView(section("设置"));
        entry("改更新仓库", "填 owner/repo 或 github.com 链接", new Runnable() {
            public void run() { editRepo(); }
        });
        entry("改下载通道模板", "用 {id} 占位，例如 https://x.com/dl?id={id}", new Runnable() {
            public void run() { editChannel(); }
        });

        actionBtn = primary("检查更新");
        actionBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (found) download();
                else check();
            }
        });
        addToDock(actionBtn, 1f);
    }

    // ================================================================ 检查

    private void check() {
        actionBtn.setEnabled(false);
        stateText.setText("检查中…");
        Updater.check(this, store.repo(), new Updater.Cb() {
            public void onUpdate(final String version, final String changelog, final String url) {
                ui.post(new Runnable() {
                    public void run() {
                        actionBtn.setEnabled(true);
                        actionBtn.setText("下载并安装 " + version);
                        found = true;
                        upVer = version;
                        upUrl = url;
                        upLog = changelog == null ? "" : changelog;
                        stateText.setText("发现新版本 " + version);
                        logText.setText(upLog.length() == 0 ? "（作者没写更新说明）" : upLog);
                    }
                });
            }

            public void onIdle(final String msg) {
                ui.post(new Runnable() {
                    public void run() {
                        actionBtn.setEnabled(true);
                        actionBtn.setText("检查更新");
                        found = false;
                        stateText.setText(msg == null ? "已是最新版本" : msg);
                        logText.setText("当前 " + Updater.appVersion(UpdatePclActivity.this)
                                + " 就是最新，没必要更新。");
                    }
                });
            }

            public void onProgress(final float p, final String ph) {
                ui.post(new Runnable() {
                    public void run() {
                        progress = p;
                        phase = ph;
                        if (found) stateText.setText(ph + " · " + Math.round(p * 100) + "%");
                    }
                });
            }
        });
    }

    private void download() {
        actionBtn.setEnabled(false);
        actionBtn.setText("下载中…");
        Updater.download(this, upUrl, upVer, new Updater.Cb() {
            public void onUpdate(String version, String changelog, String url) {}

            public void onIdle(String msg) {
                ui.post(new Runnable() {
                    public void run() {
                        actionBtn.setEnabled(true);
                        actionBtn.setText("重试下载");
                        stateText.setText(msg == null ? "下载失败" : msg);
                    }
                });
            }

            public void onProgress(final float p, final String ph) {
                ui.post(new Runnable() {
                    public void run() {
                        stateText.setText(ph + " · " + Math.round(p * 100) + "%");
                    }
                });
            }
        });
        // download 是同步阻塞的（内部自带线程），这里再挂一次安装：等文件落地后由下面的轮询接手
        new Thread(new Runnable() {
            public void run() {
                File apk = null;
                for (int i = 0; i < 600; i++) {
                    try { Thread.sleep(1000); } catch (Throwable ignore) {}
                    apk = newestApk();
                    if (apk != null) break;
                }
                final File f = apk;
                ui.post(new Runnable() {
                    public void run() {
                        actionBtn.setEnabled(true);
                        actionBtn.setText("重新下载");
                        if (f == null) { stateText.setText("没等到安装包，检查网络后再试"); return; }
                        stateText.setText("已下载 " + (f.length() / 1048576L) + " MB，调系统安装器…");
                        boolean ok = Updater.install(UpdatePclActivity.this, f);
                        if (!ok) stateText.setText("拉不起安装器：请在系统里允许「安装未知应用」");
                    }
                });
            }
        }, "pcl-update-wait").start();
    }

    /** 下载目录里最新的 astra apk。 */
    private File newestApk() {
        File dir = new File(getExternalFilesDir(null), "update");
        if (!dir.isDirectory()) dir = getCacheDir();
        File[] fs = dir.listFiles();
        File best = null;
        if (fs != null) for (File f : fs) {
            if (!f.isFile() || !f.getName().toLowerCase().endsWith(".apk")) continue;
            if (best == null || f.lastModified() > best.lastModified()) best = f;
        }
        return best;
    }

    // ================================================================ 设置

    private void editRepo() {
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setText(store.repo());
        e.setHint("owner/repo 或 github.com 链接");
        new AlertDialog.Builder(this)
                .setTitle("更新仓库")
                .setView(e)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String v = Updater.normalizeRepo(e.getText().toString());
                        if (v.length() == 0) { toast("填个 owner/repo"); return; }
                        store.prefs().edit().putString(WorkshopStore.K_REPO, v).apply();
                        toast("已保存：" + v);
                        recreate();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void editChannel() {
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setText(store.dlTemplate());
        e.setHint("下载通道模板，用 {id} 占位");
        new AlertDialog.Builder(this)
                .setTitle("下载通道")
                .setView(e)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        store.prefs().edit().putString(WorkshopStore.K_DL,
                                e.getText().toString().trim()).apply();
                        toast("下载通道已保存");
                    }
                })
                .setNegativeButton("清空", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        store.prefs().edit().putString(WorkshopStore.K_DL, "").apply();
                        toast("已清空下载通道");
                    }
                })
                .show();
    }
}
