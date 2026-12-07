package com.local.waylith.port;

import android.app.Activity;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 9.6 · 模组库（服务器下载 + 按占用清理）。
 *
 * 这两件事都只跟模组打交道，所以从「模组管理」的工具菜单进来，不再挂在笼统的"工具箱"里。
 */
public class ModLibraryActivity extends Activity {

    private static final int C_BG    = P5.BLACK;
    private static final int C_PANEL = P5.INK;
    private static final int C_LINE  = P5.LINE;
    private static final int C_TEXT  = P5.PAPER;
    private static final int C_SUB   = P5.GRAY;
    private static final int C_FAINT = P5.DIM;
    private static final int C_ACC   = P5.RED;

    private final Handler ui = new Handler(Looper.getMainLooper());

    private TextView feedInfo;
    private LinearLayout feedBox;
    private Button pullBtn;

    private TextView cleanInfo;
    private LinearLayout cleanBox;
    private Button scanBtn;

    private boolean loading = false;
    private boolean scanning = false;
    private final List<File> picked = new ArrayList<File>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        AstraLog.init(this);
        AstraLog.event(this, "open:mod library · " + AstraLog.mem(this));
        buildUi();
        loadFeed();
    }

    private int dp(float v) { return P5.dp(this, v); }

    private File modsDir() {
        File f = getExternalFilesDir(null);
        return new File(f != null ? f : getFilesDir(), "game/Mods");
    }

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
        title.setText("模组库");
        title.setTextColor(P5.WHITE);
        title.setTextSize(21);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD, android.graphics.Typeface.BOLD_ITALIC);
        box.addView(title);
        TextView sub = new TextView(this);
        sub.setText("ASTRA 9.6 · 服务器直连 · 按占用清理");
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

        // --- 服务器模组
        LinearLayout card1 = card("服务器模组", "作者放在中转站 mods/ 里的包，点一下下到 game/Mods");
        feedInfo = new TextView(this);
        feedInfo.setTextColor(C_SUB);
        feedInfo.setTextSize(11);
        feedInfo.setText("中转站：" + ModFeed.base(this));
        card1.addView(feedInfo);

        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        pullBtn = btn("刷新列表", true);
        pullBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { loadFeed(); }
        });
        r1.addView(pullBtn);
        card1.addView(r1);

        feedBox = new LinearLayout(this);
        feedBox.setOrientation(LinearLayout.VERTICAL);
        feedBox.setPadding(0, dp(6), 0, 0);
        card1.addView(feedBox);
        col.addView(card1);

        // --- 清理
        LinearLayout card2 = card("清理已装模组", "按占用从大到小排，勾选后一起删；删之前告诉你腾多少");
        cleanInfo = new TextView(this);
        cleanInfo.setTextColor(C_SUB);
        cleanInfo.setTextSize(11);
        cleanInfo.setText("还没扫描。");
        card2.addView(cleanInfo);

        LinearLayout r2 = new LinearLayout(this);
        r2.setOrientation(LinearLayout.HORIZONTAL);
        scanBtn = btn("扫描占用", false);
        scanBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { scan(); }
        });
        r2.addView(scanBtn);
        card2.addView(r2);

        cleanBox = new LinearLayout(this);
        cleanBox.setOrientation(LinearLayout.VERTICAL);
        cleanBox.setPadding(0, dp(6), 0, 0);
        card2.addView(cleanBox);
        col.addView(card2);

        setContentView(root);
    }

    private LinearLayout card(String name, String hint) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable g = new GradientDrawable();
        g.setColor(C_PANEL);
        g.setCornerRadius(dp(10));
        g.setStroke(Math.max(1, dp(1)), C_LINE);
        c.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        c.setLayoutParams(lp);

        TextView t = new TextView(this);
        t.setText(name);
        t.setTextColor(P5.WHITE);
        t.setTextSize(16);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        c.addView(t);

        TextView h = new TextView(this);
        h.setText(hint);
        h.setTextColor(C_FAINT);
        h.setTextSize(11);
        h.setPadding(0, dp(4), 0, dp(10));
        c.addView(h);
        return c;
    }

    private Button btn(String s, boolean primary) {
        Button b = P5.button(this, s, primary);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        lp.rightMargin = dp(8);
        lp.topMargin = dp(4);
        b.setLayoutParams(lp);
        b.setMinWidth(dp(100));
        return b;
    }

    // ===================================================================== 服务器
    private void loadFeed() {
        if (loading) return;
        loading = true;
        pullBtn.setEnabled(false);
        pullBtn.setText("连接中…");
        final String hub = ModFeed.base(this);
        new Thread(new Runnable() {
            public void run() {
                List<ModFeed.Item> items = null;
                String err = null;
                try {
                    items = ModFeed.list(ModLibraryActivity.this);
                } catch (Throwable t) {
                    err = String.valueOf(t.getMessage());
                }
                final List<ModFeed.Item> list = items;
                final String fail = err;
                ui.post(new Runnable() {
                    public void run() {
                        loading = false;
                        pullBtn.setEnabled(true);
                        pullBtn.setText("刷新列表");
                        if (fail != null) {
                            feedInfo.setText("中转站：" + hub + "\n连不上：" + fail);
                            feedBox.removeAllViews();
                            return;
                        }
                        renderFeed(list);
                    }
                });
            }
        }).start();
    }

    private void renderFeed(List<ModFeed.Item> items) {
        feedBox.removeAllViews();
        if (items.isEmpty()) {
            feedInfo.setText("中转站：" + ModFeed.base(this) + "\n服务器上还没有模组包。");
            return;
        }
        feedInfo.setText("中转站：" + ModFeed.base(this) + "\n共 " + items.size() + " 个可下载");
        for (int i = 0; i < items.size(); i++) {
            final ModFeed.Item it = items.get(i);
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(9), 0, dp(9));

            LinearLayout tx = new LinearLayout(this);
            tx.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(this);
            t.setText(it.name);
            t.setTextColor(C_TEXT);
            t.setTextSize(13);
            t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            tx.addView(t);
            StringBuilder s = new StringBuilder();
            if (it.ver.length() > 0) s.append(it.ver).append(" · ");
            s.append(SaveVault.human(it.size));
            if (it.author.length() > 0) s.append(" · ").append(it.author);
            TextView st = new TextView(this);
            st.setText(s.toString());
            st.setTextColor(C_FAINT);
            st.setTextSize(11);
            tx.addView(st);
            r.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            final Button dl = btn(ModFeed.downloaded(this, it) ? "重新下载" : "下载", false);
            dl.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { download(it, dl); }
            });
            r.addView(dl);
            feedBox.addView(r);
        }
    }

    private void download(final ModFeed.Item it, final Button dl) {
        dl.setEnabled(false);
        dl.setText("0%");
        new Thread(new Runnable() {
            public void run() {
                String err = null;
                File zip = new File(getCacheDir(), "mod-" + System.currentTimeMillis() + ".zip");
                try {
                    ModFeed.download(ModLibraryActivity.this, it, zip, new ModFeed.Cb() {
                        public void pct(final int p) {
                            ui.post(new Runnable() {
                                public void run() { dl.setText(p + "%"); }
                            });
                        }
                    });
                    ui.post(new Runnable() {
                        public void run() { dl.setText("安装…"); }
                    });
                    installZip(zip, it.name);
                } catch (Throwable t) {
                    err = String.valueOf(t.getMessage());
                } finally {
                    try { zip.delete(); } catch (Throwable ignore) {}
                }
                final String fail = err;
                ui.post(new Runnable() {
                    public void run() {
                        dl.setEnabled(true);
                        dl.setText("重新下载");
                        if (fail != null) toast("下载失败：" + fail);
                        else AstraLog.event(ModLibraryActivity.this, "mod install · " + it.name);
                    }
                });
            }
        }).start();
    }

    /** 解到临时目录 → 认出真正的模组根目录 → 挪进 game/Mods */
    private void installZip(File zip, String fallbackName) throws Exception {
        File mods = modsDir();
        if (!mods.isDirectory()) mods.mkdirs();
        File stage = new File(getCacheDir(), "stage-" + System.currentTimeMillis());
        if (!stage.mkdirs()) throw new Exception("建不了临时目录");
        int n;
        try {
            n = SaveVault.unzipInto(zip, stage);
        } catch (Throwable t) {
            SaveVault.wipe(stage);
            throw new Exception("解压失败：" + t.getMessage());
        }
        if (n <= 0) {
            SaveVault.wipe(stage);
            throw new Exception("包里没有文件");
        }
        File root = stage;
        File[] kids = stage.listFiles();
        boolean hasAbout = new File(stage, "About/About.xml").isFile();
        if (!hasAbout && kids != null && kids.length == 1 && kids[0].isDirectory()) root = kids[0];
        String name = root == stage ? safeName(fallbackName) : safeName(root.getName());
        if (name.length() == 0) name = "Mod-" + System.currentTimeMillis();
        File target = new File(mods, name);
        if (target.exists()) SaveVault.wipe(target);
        if (!root.renameTo(target)) {
            copyTree(root, target);
            SaveVault.wipe(stage);
        } else if (root != stage) {
            SaveVault.wipe(stage);
        }
        if (!new File(target, "About/About.xml").isFile()) {
            AstraLog.event(this, "mod install warn · 缺 About.xml · " + name);
        }
    }

    private static String safeName(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?' || c == '"' || c == '<' || c == '>' || c == '|') continue;
            b.append(c);
        }
        String r = b.toString().trim();
        return r.length() > 60 ? r.substring(0, 60) : r;
    }

    private void copyTree(File a, File b) throws Exception {
        if (a.isDirectory()) {
            b.mkdirs();
            File[] k = a.listFiles();
            if (k != null) for (File f : k) copyTree(f, new File(b, f.getName()));
        } else {
            SaveVault.copy(a, b);
        }
    }

    // ===================================================================== 清理
    private static final class Row {
        File f;
        String label;
        long size;
    }

    private void scan() {
        if (scanning) return;
        scanning = true;
        scanBtn.setEnabled(false);
        scanBtn.setText("扫描中…");
        picked.clear();
        cleanBox.removeAllViews();
        new Thread(new Runnable() {
            public void run() {
                final List<Row> out = new ArrayList<Row>();
                File[] ms = modsDir().listFiles();
                long total = 0;
                if (ms != null) {
                    for (File m : ms) {
                        if (!m.isDirectory()) continue;
                        Row r = new Row();
                        r.f = m;
                        String nm = modName(m);
                        r.label = (nm != null && nm.length() > 0) ? nm : m.getName();
                        r.size = SaveVault.size(m);
                        total += r.size;
                        out.add(r);
                    }
                }
                Collections.sort(out, new Comparator<Row>() {
                    public int compare(Row a, Row b) { return Long.compare(b.size, a.size); }
                });
                final long t = total;
                ui.post(new Runnable() {
                    public void run() {
                        scanning = false;
                        scanBtn.setEnabled(true);
                        scanBtn.setText("重新扫描");
                        cleanInfo.setText(out.size() + " 个模组 · 占 " + SaveVault.human(t)
                                + "\n" + modsDir().getAbsolutePath());
                        renderClean(out);
                    }
                });
            }
        }).start();
    }

    private static String modName(File dir) {
        File a = new File(dir, "About/About.xml");
        if (!a.isFile()) return null;
        try {
            byte[] b = new byte[(int) Math.min(a.length(), 4096)];
            java.io.FileInputStream in = new java.io.FileInputStream(a);
            try { in.read(b); } finally { in.close(); }
            String s = new String(b, "UTF-8");
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("<name>([^<]*)</name>", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(s);
            return m.find() ? m.group(1).trim() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private void renderClean(final List<Row> list) {
        cleanBox.removeAllViews();
        if (list.isEmpty()) { cleanInfo.setText("没有已装模组。"); return; }

        for (int i = 0; i < list.size(); i++) {
            final Row e = list.get(i);
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(6), 0, dp(6));

            final CheckBox cb = new CheckBox(this);
            try {
                cb.setButtonTintList(new android.content.res.ColorStateList(
                        new int[][]{{android.R.attr.state_checked}, {}},
                        new int[]{C_ACC, C_FAINT}));
            } catch (Throwable ignore) {}
            cb.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                    if (on) { if (!picked.contains(e.f)) picked.add(e.f); }
                    else picked.remove(e.f);
                }
            });
            r.addView(cb);

            TextView t = new TextView(this);
            t.setText(e.label);
            t.setTextColor(C_TEXT);
            t.setTextSize(12);
            t.setSingleLine(true);
            r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView sz = new TextView(this);
            sz.setText(SaveVault.human(e.size));
            sz.setTextColor(C_SUB);
            sz.setTextSize(11);
            r.addView(sz);
            cleanBox.addView(r);
        }

        final Button del = btn("删除选中（0）", true);
        del.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmDelete(del); }
        });
        cleanBox.addView(del);

        ui.postDelayed(new Runnable() {
            public void run() {
                if (isFinishing()) return;
                int n = picked.size();
                del.setText(n == 0 ? "删除选中（0）" : "删除选中（" + n + "）");
                del.setAlpha(n == 0 ? 0.45f : 1f);
                ui.postDelayed(this, 600);
            }
        }, 600);
    }

    private void confirmDelete(final Button delBtn) {
        if (picked.isEmpty()) { toast("先勾选要删的模组"); return; }
        final List<File> todo = new ArrayList<File>(picked);
        long total = 0;
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < todo.size(); i++) {
            total += SaveVault.size(todo.get(i));
            if (i < 6) names.append("· ").append(todo.get(i).getName()).append('\n');
        }
        if (todo.size() > 6) names.append("…共 ").append(todo.size()).append(" 个\n");
        P5.dlg(this)
                .setTitle("确认删除")
                .setMessage(names + "\n腾出约 " + SaveVault.human(total)
                        + "\n\n删掉的模组如果 ModsConfig 里还启用着，下次进游戏会提示缺模组。"
                        + "要重装就回模组库再下一次。")
                .setPositiveButton("删除", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        doDelete(todo, delBtn);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void doDelete(final List<File> todo, final Button delBtn) {
        delBtn.setEnabled(false);
        delBtn.setText("删除中…");
        new Thread(new Runnable() {
            public void run() {
                long freed = 0;
                int fail = 0;
                for (File f : todo) {
                    long n = SaveVault.wipe(f);
                    if (f.exists()) fail++;
                    else freed += n;
                }
                final long fb = freed;
                final int ff = fail;
                ui.post(new Runnable() {
                    public void run() {
                        picked.clear();
                        AstraLog.event(ModLibraryActivity.this, "mod cleanup · " + fb + " · 失败 " + ff);
                        toast("腾出 " + SaveVault.human(fb) + (ff == 0 ? "" : "，" + ff + " 个没删掉"));
                        scan();
                    }
                });
            }
        }).start();
    }

    private void toast(String s) {
        try { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); } catch (Throwable ignore) {}
    }
}