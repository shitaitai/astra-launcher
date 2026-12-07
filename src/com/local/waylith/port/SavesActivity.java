package com.local.waylith.port;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 9.6 · 存档页。
 *
 * 存档不属于"工具箱"：它就是存档，独立一页。三件事：
 *   1) 列出 Saves 里每个殖民地（名字 + 占用）；
 *   2) 导出整目录成一个 zip 发 QQ，或者把别人给的 zip 解回来（同名自动备份）；
 *   3) 单个删除、清导入备份。
 */
public class SavesActivity extends Activity {

    private static final int C_BG    = P5.BLACK;
    private static final int C_PANEL = P5.INK;
    private static final int C_LINE  = P5.LINE;
    private static final int C_TEXT  = P5.PAPER;
    private static final int C_SUB   = P5.GRAY;
    private static final int C_FAINT = P5.DIM;
    private static final int C_ACC   = P5.RED;

    private static final int REQ_ZIP = 0x7201;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout listBox;
    private TextView info;
    private Button exportBtn;
    private Button importBtn;
    private Button bakBtn;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        AstraLog.init(this);
        AstraLog.event(this, "open:saves · " + AstraLog.mem(this));
        buildUi();
        refresh();
    }

    private int dp(float v) { return P5.dp(this, v); }

    private void buildUi() {
        getWindow().setBackgroundDrawable(new ColorDrawable(C_BG));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(20), dp(10), dp(18), dp(10));
        head.setBackground(P5.banner(this));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("存档");
        title.setTextColor(P5.WHITE);
        title.setTextSize(21);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD, android.graphics.Typeface.BOLD_ITALIC);
        box.addView(title);
        TextView sub = new TextView(this);
        sub.setText("ASTRA 9.6 · 导出 / 导入 / 删除");
        sub.setTextColor(0xE6FFFFFF);
        sub.setTextSize(11);
        box.addView(sub);
        head.addView(box, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView back = new TextView(this);
        back.setText("返回");
        back.setTextSize(12);
        back.setTextColor(P5.WHITE);
        back.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        back.setPadding(dp(14), dp(7), dp(14), dp(7));
        back.setBackground(P5.slant(this, P5.BLACK, P5.WHITE, 1.2f, 8));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        head.addView(back);
        root.addView(head);

        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(14), dp(16), dp(28));
        sv.addView(col);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 操作条
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        exportBtn = btn("导出存档包", true);
        exportBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { exportAll(); }
        });
        bar.addView(exportBtn);
        importBtn = btn("导入存档包", false);
        importBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickZip(); }
        });
        bar.addView(importBtn);
        bakBtn = btn("清导入备份", false);
        bakBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { cleanBackups(); }
        });
        bar.addView(bakBtn);
        col.addView(bar);

        info = new TextView(this);
        info.setTextColor(C_SUB);
        info.setTextSize(11);
        info.setPadding(0, dp(12), 0, dp(6));
        col.addView(info);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(listBox);

        setContentView(root);
    }

    private Button btn(String s, boolean primary) {
        Button b = P5.button(this, s, primary);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        lp.rightMargin = dp(8);
        b.setLayoutParams(lp);
        b.setMinWidth(dp(110));
        return b;
    }

    // =====================================================================
    private void refresh() {
        List<File> fs = SaveVault.listSaves(this);
        long used = SaveVault.used(this);
        info.setText(SaveVault.saves(this).getAbsolutePath());
        listBox.removeAllViews();

        if (fs.isEmpty()) {
            TextView t = new TextView(this);
            t.setText("还没有存档。\n第一次在游戏里存档之后，这里就会出现你的殖民地。");
            t.setTextColor(C_SUB);
            t.setTextSize(13);
            t.setPadding(0, dp(18), 0, dp(10));
            listBox.addView(t);
            exportBtn.setEnabled(false);
            return;
        }
        exportBtn.setEnabled(true);

        TextView sum = new TextView(this);
        sum.setText("共 " + fs.size() + " 个 · " + SaveVault.human(used));
        sum.setTextColor(P5.WHITE);
        sum.setTextSize(13);
        sum.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        sum.setPadding(0, dp(6), 0, dp(8));
        listBox.addView(sum);

        for (int i = 0; i < fs.size(); i++) {
            final File f = fs.get(i);
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(14), dp(11), dp(10), dp(11));
            GradientDrawable g = new GradientDrawable();
            g.setColor(C_PANEL);
            g.setCornerRadius(dp(8));
            g.setStroke(Math.max(1, dp(1)), C_LINE);
            r.setBackground(g);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(8);

            LinearLayout tx = new LinearLayout(this);
            tx.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(this);
            String n = f.getName();
            if (n.toLowerCase(Locale.US).endsWith(".rws")) n = n.substring(0, n.length() - 4);
            name.setText(n);
            name.setTextColor(C_TEXT);
            name.setTextSize(14);
            name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            tx.addView(name);
            TextView meta = new TextView(this);
            meta.setText(SaveVault.human(SaveVault.size(f)) + (f.isDirectory() ? " · 文件夹存档" : "")
                    + " · " + new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(f.lastModified())));
            meta.setTextColor(C_FAINT);
            meta.setTextSize(11);
            tx.addView(meta);
            r.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView share = new TextView(this);
            share.setText("发送");
            share.setTextSize(12);
            share.setTextColor(P5.WHITE);
            share.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            share.setPadding(dp(12), dp(7), dp(12), dp(7));
            share.setBackground(P5.slant(this, P5.BLACK, P5.LINE, 1.2f, 8));
            share.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { shareOne(f); }
            });
            r.addView(share);

            TextView del = new TextView(this);
            del.setText("删除");
            del.setTextSize(12);
            del.setTextColor(P5.WHITE);
            del.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            del.setPadding(dp(12), dp(7), dp(12), dp(7));
            del.setBackground(P5.slant(this, 0x00FFFFFF, C_ACC, 1.3f, 8));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.leftMargin = dp(8);
            del.setLayoutParams(dlp);
            del.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { confirmDelete(f); }
            });
            r.addView(del);

            listBox.addView(r, rlp);
        }
    }

    // =====================================================================
    private void exportAll() {
        final String ts = new SimpleDateFormat("MMdd_HHmm", Locale.US).format(new Date());
        exportBtn.setEnabled(false);
        exportBtn.setText("打包中…");
        new Thread(new Runnable() {
            public void run() {
                File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                File out = new File(dl, "存档_" + ts + ".zip");
                String err = null;
                try {
                    if (!dl.isDirectory()) dl.mkdirs();
                    int n = SaveVault.zip(SavesActivity.this, out);
                    if (n <= 0) throw new Exception("没有打包到任何文件");
                } catch (Throwable t) {
                    err = String.valueOf(t.getMessage());
                    try {
                        File cache = AstraFiles.shareDir(SavesActivity.this);
                        out = new File(cache, "存档_" + ts + ".zip");
                        SaveVault.zip(SavesActivity.this, out);
                        err = null;
                    } catch (Throwable t2) {
                        err = String.valueOf(t2.getMessage());
                    }
                }
                final File fin = out;
                final String fail = err;
                ui.post(new Runnable() {
                    public void run() {
                        exportBtn.setEnabled(true);
                        exportBtn.setText("导出存档包");
                        if (fail != null) { toast("导出失败：" + fail); return; }
                        AstraLog.event(SavesActivity.this, "save export · " + fin.getAbsolutePath());
                        P5.dlg(SavesActivity.this)
                                .setTitle("已导出")
                                .setMessage(fin.getName() + "\n" + SaveVault.human(fin.length())
                                        + "\n\n" + fin.getAbsolutePath() + "\n\n要不要现在发到 QQ？")
                                .setPositiveButton("发到 QQ", new android.content.DialogInterface.OnClickListener() {
                                    public void onClick(android.content.DialogInterface d, int w) {
                                        try { AstraShare.toQq(SavesActivity.this, fin, "存档备份"); }
                                        catch (Throwable t) { toast("分享失败：" + t.getMessage()); }
                                    }
                                })
                                .setNegativeButton("先放着", null)
                                .show();
                    }
                });
            }
        }).start();
    }

    private void shareOne(final File f) {
        new Thread(new Runnable() {
            public void run() {
                String err = null;
                File out = null;
                try {
                    File dir = AstraFiles.shareDir(SavesActivity.this);
                    String n = f.getName();
                    if (f.isDirectory()) {
                        java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(
                                new java.io.BufferedOutputStream(new FileOutputStream(
                                        new File(dir, n + ".zip")), 128 * 1024));
                        try {
                            addTree(z, f, "");
                            z.finish();
                        } finally { z.close(); }
                        out = new File(dir, n + ".zip");
                    } else {
                        out = new File(dir, n);
                        SaveVault.copy(f, out);
                    }
                } catch (Throwable t) {
                    err = String.valueOf(t.getMessage());
                }
                final File fo = out;
                final String fail = err;
                ui.post(new Runnable() {
                    public void run() {
                        if (fail != null) { toast("准备失败：" + fail); return; }
                        try { AstraShare.toQq(SavesActivity.this, fo, "存档 " + fo.getName()); }
                        catch (Throwable t) { toast("分享失败：" + t.getMessage()); }
                    }
                });
            }
        }).start();
    }

    private void addTree(java.util.zip.ZipOutputStream z, File f, String prefix) throws Exception {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) addTree(z, k, prefix + f.getName() + "/");
            return;
        }
        z.putNextEntry(new java.util.zip.ZipEntry(prefix + f.getName()));
        InputStream in = new java.io.BufferedInputStream(new java.io.FileInputStream(f), 128 * 1024);
        try {
            byte[] buf = new byte[128 * 1024];
            int r;
            while ((r = in.read(buf)) > 0) z.write(buf, 0, r);
        } finally { in.close(); }
        z.closeEntry();
    }

    private void pickZip() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES,
                    new String[]{"application/zip", "application/octet-stream", "*/*"});
            startActivityForResult(i, REQ_ZIP);
        } catch (Throwable t) {
            toast("打不开选择器：" + t.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        if (req == REQ_ZIP) importZip(data.getData());
    }

    private void importZip(final Uri uri) {
        importBtn.setEnabled(false);
        importBtn.setText("导入中…");
        new Thread(new Runnable() {
            public void run() {
                String err = null;
                int[] r = null;
                File tmp = new File(getCacheDir(), "saves-in.zip");
                try {
                    copyUri(uri, tmp);
                    r = SaveVault.unzip(SavesActivity.this, tmp);
                } catch (Throwable t) {
                    err = String.valueOf(t.getMessage());
                } finally {
                    try { tmp.delete(); } catch (Throwable ignore) {}
                }
                final int[] rr = r;
                final String fail = err;
                ui.post(new Runnable() {
                    public void run() {
                        importBtn.setEnabled(true);
                        importBtn.setText("导入存档包");
                        refresh();
                        if (fail != null) { toast("导入失败：" + fail); return; }
                        AstraLog.event(SavesActivity.this,
                                "save import · 新增 " + rr[0] + " / 覆盖 " + rr[1]);
                        P5.dlg(SavesActivity.this)
                                .setTitle("存档已导入")
                                .setMessage("新增 " + rr[0] + " 个文件，覆盖 " + rr[1] + " 个。\n\n"
                                        + (rr[1] > 0 ? "被覆盖的旧存档已备份到 Saves/.astra_bak/。\n" : "")
                                        + "\n进游戏 → 载入游戏 就能看到。")
                                .setPositiveButton("知道了", null)
                                .show();
                    }
                });
            }
        }).start();
    }

    private void copyUri(Uri uri, File dst) throws Exception {
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("读不到这个文件");
        OutputStream o = new FileOutputStream(dst);
        try {
            byte[] buf = new byte[128 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        } finally {
            try { o.close(); } catch (Throwable ignore) {}
            try { in.close(); } catch (Throwable ignore) {}
        }
        if (dst.length() <= 0) throw new Exception("文件是空的");
    }

    private void confirmDelete(final File f) {
        String n = f.getName();
        P5.dlg(this)
                .setTitle("删除存档")
                .setMessage(n + "\n" + SaveVault.human(SaveVault.size(f))
                        + "\n\n删了就真的没了，游戏里也读不回来。")
                .setPositiveButton("删除", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        long freed = SaveVault.wipe(f);
                        AstraLog.event(SavesActivity.this, "save delete · " + f.getName() + " · " + freed);
                        toast("已删除，腾出 " + SaveVault.human(freed));
                        refresh();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void cleanBackups() {
        final File bak = SaveVault.backupRoot(this);
        long sz = SaveVault.size(bak);
        if (sz <= 0) { toast("没有导入备份"); return; }
        P5.dlg(this)
                .setTitle("清理导入备份")
                .setMessage("Saves/.astra_bak 里占 " + SaveVault.human(sz)
                        + "。\n\n清掉后就不能回滚到导入前的版本了。")
                .setPositiveButton("清理", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        long n = SaveVault.wipe(bak);
                        toast("腾出 " + SaveVault.human(n));
                        refresh();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void toast(String s) {
        try { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); } catch (Throwable ignore) {}
    }
}