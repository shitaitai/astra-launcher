package com.local.waylith.port;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 11.6 · 导入整合包（新界面）。
 *
 * 旧 hub 的导入页功能全在这里，不再跳 AstraLauncherActivity：
 *   1) 列出手机里扫到的整合包 zip，点一条直接收进 packs/pack.zip 再导；
 *   2) 系统文件选择器选 zip（URI 记到 saved_packs，断了能续传）；
 *   3) 补救：从上次选的 URI 重新落地 pack.zip（断点续传）；
 *   4) 清残留：干掉 .part 与临时 zip；
 *   5) 修复：坏包补目录（PackZipRepair）。
 */
public class ImportPclActivity extends PclPage {

    private static final int REQ_ZIP = 0x8A21;

    private LinearLayout listBox;
    private TextView packInfo;
    private Button pickBtn;

    @Override
    protected void onCreate(android.os.Bundle b) {
        setHead("导入整合包", "zip 收进 packs 后自动解包装机");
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
        packInfo = PclUi.label(this, "正在看 packs…", 12, PclUi.TEXT, false);
        top.addView(packInfo);
        TextView tip = PclUi.label(this, "导入是流式的，包大也不吃内存；中途退出不会写坏原包。",
                11, PclUi.MUTED, false);
        tip.setPadding(0, dp(6), 0, 0);
        top.addView(tip);
        addToBody(top);

        body.addView(section("手机里找到的整合包"));
        listBox = PclUi.column(this);
        body.addView(listBox);

        body.addView(section("出问题时的兜底"));
        entry("补救：重新落地 pack.zip", "上次选完文件没复制完，从这里接着传（断点续传）", new Runnable() {
            public void run() { rescue(); }
        });
        entry("清掉导入残留", ".part 与临时 zip 会占满空间，清完再导", new Runnable() {
            public void run() { clearJunk(); }
        });
        entry("修复坏包", "包结构坏了（目录缺失 / EOCD 异常）先补一遍", new Runnable() {
            public void run() { repair(); }
        });

        pickBtn = primary("用文件管理器选 zip");
        pickBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickZip(); }
        });
        addToDock(pickBtn, 1.4f);

        Button imp = ghost("导入 packs 里的包");
        imp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (PackImporter.isRunning()) { toast("已经在导了"); return; }
                PackImporter.handle(ImportPclActivity.this);
                setSub("已交给导入器，进度看通知与 toast");
            }
        });
        addToDock(imp, 1f);
    }

    // ================================================================ 现状

    private File packsDir() {
        File d = new File(getExternalFilesDir(null), "packs");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    private void refresh() {
        File packs = packsDir();
        File zip = new File(packs, "pack.zip");
        File part = new File(packs, "pack.zip.part");
        StringBuilder sb = new StringBuilder();
        sb.append("packs：").append(packs.getAbsolutePath()).append("\n");
        if (zip.isFile()) {
            sb.append("现成的包：pack.zip · ").append(TexJob.mb(zip.length()))
                    .append(" · ").append(new SimpleDateFormat("MM-dd HH:mm", Locale.US)
                            .format(new Date(zip.lastModified())));
        } else {
            sb.append("packs 里还没有 pack.zip");
        }
        if (part.isFile() && part.length() > 0) {
            sb.append("\n半截文件：.part ").append(TexJob.mb(part.length())).append("（可点补救续传）");
        }
        packInfo.setText(sb.toString());

        listBox.removeAllViews();
        final List<File> zips;
        try {
            zips = PackPicker.scan(this);
        } catch (Throwable t) {
            listBox.addView(para("扫不到手机目录（可能没给所有文件访问权限）", 12, PclUi.MUTED));
            return;
        }
        if (zips == null || zips.isEmpty()) {
            listBox.addView(para("Download / QQ / 夸克下载目录里没找到 zip。可以点下面「用文件管理器选 zip」。",
                    12, PclUi.MUTED));
            return;
        }
        for (int i = 0; i < zips.size(); i++) {
            final File f = zips.get(i);
            LinearLayout row = PclUi.row(this);
            row.setBackground(PclUi.card(this));
            row.setPadding(dp(14), dp(11), dp(10), dp(11));
            LinearLayout col = PclUi.column(this);
            col.addView(PclUi.label(this, f.getName(), 13, PclUi.TEXT, true));
            TextView meta = PclUi.label(this, TexJob.mb(f.length()) + " · "
                    + f.getParentFile().getName(), 11, PclUi.MUTED, false);
            meta.setPadding(0, dp(3), 0, 0);
            col.addView(meta);
            row.addView(col, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView go = PclUi.label(this, "导入", 12, PclUi.BLUE, true);
            go.setPadding(dp(14), dp(8), dp(14), dp(8));
            go.setBackground(PclUi.buttonBg(this, false));
            go.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { adoptAndImport(f); }
            });
            row.addView(go);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            listBox.addView(row, lp);
        }
    }

    // ================================================================ 导入

    private void adoptAndImport(final File src) {
        setSub("正在收取 " + src.getName() + " …");
        new Thread(new Runnable() {
            public void run() {
                final File got = PackPicker.adopt(ImportPclActivity.this, src);
                ui.post(new Runnable() {
                    public void run() {
                        if (got == null) {
                            setSub("收包失败：空间不够或读不到源文件");
                            toast("收包失败，换个包或先清空间");
                            return;
                        }
                        setSub("已收进 packs/pack.zip（" + TexJob.mb(got.length()) + "），开始导入…");
                        refresh();
                        PackImporter.handle(ImportPclActivity.this);
                    }
                });
            }
        }, "pcl-import-adopt").start();
    }

    private void pickZip() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES,
                    new String[]{"application/zip", "application/x-zip-compressed",
                            "application/octet-stream"});
            startActivityForResult(i, REQ_ZIP);
        } catch (Throwable t) {
            toast("打不开选择器，可以先把包放进 Download");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_ZIP || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri u = data.getData();
        String name = u.getLastPathSegment();
        long size = 0;
        try {
            Cursor c = getContentResolver().query(u, null, null, null, null);
            if (c != null) {
                try {
                    int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    int si = c.getColumnIndex(OpenableColumns.SIZE);
                    if (c.moveToFirst()) {
                        if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni);
                        if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
                    }
                } finally { c.close(); }
            }
        } catch (Throwable ignore) {}
        remember(u, name, size);
        rescue();
    }

    /** 记进 saved_packs，PackRecover 才能找到它（也是断点续传的依据）。 */
    private void remember(Uri u, String name, long size) {
        try {
            getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Throwable ignore) {}
        try {
            SharedPreferences sp = getSharedPreferences("astra", 0);
            String old = sp.getString("saved_packs", "");
            String line = u.toString() + "\t" + (name == null ? "" : name) + "\t" + size;
            String all = old == null || old.length() == 0 ? line : old + "\n" + line;
            if (all.length() > 20000) all = all.substring(all.length() - 20000);
            sp.edit().putString("saved_packs", all).apply();
        } catch (Throwable ignore) {}
    }

    private void rescue() {
        if (PackRecover.copying) { toast("正在复制，别重复点"); return; }
        setSub("正在从上次选的文件落地 pack.zip（可断点续传）…");
        new Thread(new Runnable() {
            public void run() {
                File got = null;
                try {
                    got = PackRecover.recover(ImportPclActivity.this);
                } catch (Throwable t) {
                    PackRecover.toast(ImportPclActivity.this, "落地异常：" + t.getMessage());
                }
                final File f = got;
                ui.post(new Runnable() {
                    public void run() {
                        refresh();
                        if (f != null && f.isFile()) {
                            setSub("已落地 " + TexJob.mb(f.length()) + "，开始导入…");
                            PackImporter.handle(ImportPclActivity.this);
                        } else {
                            setSub("没有可续传的选包记录");
                            toast("先选一个 zip，或把包放进 packs 再点导入");
                        }
                    }
                });
            }
        }, "pcl-import-rescue").start();
    }

    private void clearJunk() {
        File packs = packsDir();
        int n = 0;
        long freed = 0;
        File[] fs = packs.listFiles();
        if (fs != null) for (File f : fs) {
            String n2 = f.getName().toLowerCase(Locale.US);
            if (f.isFile() && (n2.endsWith(".part") || n2.endsWith(".tmp"))) {
                freed += f.length();
                if (f.delete()) n++;
            }
        }
        refresh();
        toast("清掉 " + n + " 个残留 · 腾出 " + TexJob.mb(freed));
    }

    private void repair() {
        File zip = new File(packsDir(), "pack.zip");
        if (!zip.isFile()) { toast("packs 里没有 pack.zip"); return; }
        toast("正在修复包结构…");
        new Thread(new Runnable() {
            public void run() {
                int fixed = -1;
                String err = null;
                try {
                    fixed = PackZipRepair.repair(zip);
                } catch (Throwable t) {
                    err = String.valueOf(t.getMessage());
                }
                final int fx = fixed;
                final String fail = err;
                ui.post(new Runnable() {
                    public void run() {
                        if (fail != null) { toast("修复失败：" + fail); return; }
                        new AlertDialog.Builder(ImportPclActivity.this)
                                .setTitle("修复结果")
                                .setMessage(fx <= 0
                                        ? "包结构看没问题（补了 0 处）。直接点导入试试。"
                                        : "补了 " + fx + " 处目录/条目，已写回 pack.zip。可以导入了。")
                                .setPositiveButton("知道了", new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface d, int w) { refresh(); }
                                })
                                .show();
                    }
                });
            }
        }, "pcl-repair").start();
    }
}
