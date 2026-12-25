package com.local.waylith.port;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 11.6 · 存档（新界面）。
 *
 * 旧 SavesActivity 的三件事原样保留：列出殖民地、导出整目录 zip 发 QQ、导入别人的 zip（同名先备份），
 * 外加单个删除与清导入备份。只是换到蓝白皮、走统一页壳。
 */
public class SavesPclActivity extends PclPage {

    private static final int REQ_ZIP = 0x7201;

    private LinearLayout listBox;
    private TextView info;
    private Button exportBtn, importBtn;

    @Override
    protected void onCreate(android.os.Bundle b) {
        setHead("存档", "导出 / 导入 / 删除");
        super.onCreate(b);
        refresh();
    }

    @Override
    protected boolean hasDock() {
        return true;
    }

    @Override
    protected void onBuild(LinearLayout body) {
        LinearLayout top = card();
        info = PclUi.label(this, "", 11, PclUi.MUTED, false);
        top.addView(info);
        addToBody(top);

        listBox = PclUi.column(this);
        body.addView(listBox);

        entry("清理导入备份", "Saves/.astra_bak 里是导入时被覆盖的旧存档", new Runnable() {
            public void run() { cleanBackups(); }
        });

        exportBtn = primary("导出存档包");
        exportBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { exportAll(); }
        });
        addToDock(exportBtn, 1f);

        importBtn = ghost("导入存档包");
        importBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickZip(); }
        });
        addToDock(importBtn, 1f);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        if (req == REQ_ZIP) importZip(data.getData());
    }

    // ================================================================ 列表

    private void refresh() {
        if (listBox == null) return;
        List<File> fs = SaveVault.listSaves(this);
        long used = SaveVault.used(this);
        info.setText(SaveVault.saves(this).getAbsolutePath());
        listBox.removeAllViews();

        if (fs.isEmpty()) {
            TextView t = para("还没有存档。\n第一次在游戏里存档之后，这里就会出现你的殖民地。", 13, PclUi.MUTED);
            t.setPadding(dp(4), dp(18), 0, dp(10));
            listBox.addView(t);
            if (exportBtn != null) exportBtn.setEnabled(false);
            return;
        }
        if (exportBtn != null) exportBtn.setEnabled(true);
        TextView sum = PclUi.label(this, "共 " + fs.size() + " 个 · " + SaveVault.human(used), 13, PclUi.TEXT, true);
        sum.setPadding(dp(4), dp(6), 0, dp(8));
        listBox.addView(sum);

        for (int i = 0; i < fs.size(); i++) {
            listBox.addView(rowOf(fs.get(i)));
        }
    }

    private View rowOf(final File f) {
        LinearLayout row = PclUi.row(this);
        row.setBackground(PclUi.card(this));
        row.setPadding(dp(14), dp(11), dp(10), dp(11));

        LinearLayout tx = PclUi.column(this);
        String n = f.getName();
        if (n.toLowerCase(Locale.US).endsWith(".rws")) n = n.substring(0, n.length() - 4);
        tx.addView(PclUi.label(this, n, 14, PclUi.TEXT, true));
        TextView meta = PclUi.label(this, SaveVault.human(SaveVault.size(f))
                + (f.isDirectory() ? " · 文件夹存档" : "")
                + " · " + new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(f.lastModified())),
                11, PclUi.MUTED, false);
        meta.setPadding(0, dp(3), 0, 0);
        tx.addView(meta);
        row.addView(tx, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView share = PclUi.label(this, "发送", 12, PclUi.BLUE, true);
        share.setPadding(dp(12), dp(7), dp(12), dp(7));
        share.setBackground(PclUi.buttonBg(this, false));
        share.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { shareOne(f); }
        });
        row.addView(share);

        TextView del = PclUi.label(this, "删除", 12, 0xFFC0392B, true);
        del.setPadding(dp(12), dp(7), dp(12), dp(7));
        del.setBackground(PclUi.round(PclUi.CARD, 0x55C0392B, 10, this));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.leftMargin = dp(8);
        del.setLayoutParams(dlp);
        del.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmDelete(f); }
        });
        row.addView(del);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        row.setLayoutParams(lp);
        return row;
    }

    // ================================================================ 导出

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
                    int n = SaveVault.zip(SavesPclActivity.this, out);
                    if (n <= 0) throw new Exception("没有打包到任何文件");
                } catch (Throwable t) {
                    err = String.valueOf(t.getMessage());
                    try {
                        File cache = AstraFiles.shareDir(SavesPclActivity.this);
                        out = new File(cache, "存档_" + ts + ".zip");
                        SaveVault.zip(SavesPclActivity.this, out);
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
                        new AlertDialog.Builder(SavesPclActivity.this)
                                .setTitle("已导出")
                                .setMessage(fin.getName() + "\n" + SaveVault.human(fin.length())
                                        + "\n\n" + fin.getAbsolutePath() + "\n\n要不要现在发到 QQ？")
                                .setPositiveButton("发到 QQ", new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface d, int w) {
                                        try { AstraShare.toQq(SavesPclActivity.this, fin, "存档备份"); }
                                        catch (Throwable t) { toast("分享失败：" + t.getMessage()); }
                                    }
                                })
                                .setNegativeButton("先放着", null)
                                .show();
                    }
                });
            }
        }, "pcl-save-export").start();
    }

    private void shareOne(final File f) {
        new Thread(new Runnable() {
            public void run() {
                String err = null;
                File out = null;
                try {
                    File dir = AstraFiles.shareDir(SavesPclActivity.this);
                    String n = f.getName();
                    if (f.isDirectory()) {
                        java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(
                                new java.io.BufferedOutputStream(new FileOutputStream(
                                        new File(dir, n + ".zip")), 128 * 1024));
                        try {
                            addTree(z, f, f.getName() + "/");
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
                        try { AstraShare.toQq(SavesPclActivity.this, fo, "存档 " + fo.getName()); }
                        catch (Throwable t) { toast("分享失败：" + t.getMessage()); }
                    }
                });
            }
        }, "pcl-save-share").start();
    }

    private void addTree(java.util.zip.ZipOutputStream z, File f, String prefix) throws Exception {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) addTree(z, k, prefix);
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

    // ================================================================ 导入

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
                    r = SaveVault.unzip(SavesPclActivity.this, tmp);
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
                        new AlertDialog.Builder(SavesPclActivity.this)
                                .setTitle("存档已导入")
                                .setMessage("新增 " + rr[0] + " 个文件，覆盖 " + rr[1] + " 个。\n\n"
                                        + (rr[1] > 0 ? "被覆盖的旧存档已备份到 Saves/.astra_bak/。\n" : "")
                                        + "\n进游戏 → 载入游戏 就能看到。")
                                .setPositiveButton("知道了", null)
                                .show();
                    }
                });
            }
        }, "pcl-save-import").start();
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

    private void cleanBackups() {
        final File bak = SaveVault.backupRoot(this);
        long sz = SaveVault.size(bak);
        if (sz <= 0) { toast("没有导入备份"); return; }
        new AlertDialog.Builder(this)
                .setTitle("清理导入备份")
                .setMessage("Saves/.astra_bak 里占 " + SaveVault.human(sz)
                        + "。\n\n清掉后就不能回滚到导入前的版本了。")
                .setPositiveButton("清理", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        long n = SaveVault.wipe(bak);
                        toast("腾出 " + SaveVault.human(n));
                        refresh();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmDelete(final File f) {
        new AlertDialog.Builder(this)
                .setTitle("删除存档")
                .setMessage(f.getName() + "\n" + SaveVault.human(SaveVault.size(f))
                        + "\n\n删了就真的没了，游戏里也读不回来。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        long freed = SaveVault.wipe(f);
                        toast("已删除，腾出 " + SaveVault.human(freed));
                        refresh();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }
}
