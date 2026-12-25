package com.local.waylith.port;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 11.6 · 模组管理（新界面）。
 *
 * 旧版 ModToolsActivity 的「停用 / 启用双栏 + 勾选 + 保存变动」搬到蓝白皮里：
 * 上面计数、中间搜索、下面按启用/停用分两栏列，改完点保存才写 ModsConfig。
 * 原来的依赖体检、重复键检查也留了入口，不用再跳旧页面。
 */
public class ModsPclActivity extends PclPage {

    private static final class Mod {
        File dir;
        String pid = "";
        String name = "";
        boolean on = false;
    }

    private final List<Mod> all = new ArrayList<Mod>();
    private final Map<String, Mod> byLower = new HashMap<String, Mod>();
    private File cfgFile;
    private ModToolsActivity.Cfg cfg;
    private boolean dirty = false;
    private int mode = 0;               // 0=启用 1=停用
    private String query = "";

    private TextView countView, tabOn, tabOff, hint;
    private LinearLayout listBox;
    private android.widget.Button saveBtn;

    @Override
    protected void onCreate(android.os.Bundle b) {
        setHead("模组管理", "勾完点保存才写进 ModsConfig");
        super.onCreate(b);
        load();
    }

    @Override
    protected boolean hasDock() {
        return true;
    }

    @Override
    protected void onBuild(LinearLayout body) {
        File ext = getExternalFilesDir(null);
        cfgFile = new File(ext, "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml");

        LinearLayout top = card();
        countView = PclUi.label(this, "正在读模组…", 14, PclUi.TEXT, true);
        top.addView(countView);
        hint = PclUi.label(this, "", 11, PclUi.MUTED, false);
        hint.setPadding(0, dp(4), 0, 0);
        top.addView(hint);
        addToBody(top);

        final EditText search = new EditText(this);
        search.setHint("搜模组名或 packageId");
        search.setTextSize(13);
        search.setSingleLine(true);
        search.setBackground(PclUi.round(PclUi.CARD, PclUi.LINE, 12, this));
        search.setPadding(dp(12), dp(9), dp(12), dp(9));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable e) {
                query = e.toString().trim().toLowerCase(Locale.US);
                renderList();
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(10);
        body.addView(search, slp);

        LinearLayout tabs = PclUi.row(this);
        tabs.setPadding(0, dp(12), 0, dp(6));
        tabOn = PclUi.tab(this, "已启用", 14);
        tabOff = PclUi.tab(this, "未启用", 14);
        tabOn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { mode = 0; paintTabs(); renderList(); }
        });
        tabOff.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { mode = 1; paintTabs(); renderList(); }
        });
        tabs.addView(tabOn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tabs.addView(tabOff, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(tabs);

        listBox = PclUi.column(this);
        body.addView(listBox);

        saveBtn = primary("保存变动");
        saveBtn.setEnabled(false);
        saveBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { save(); }
        });
        addToDock(saveBtn, 1f);

        android.widget.Button check = ghost("体检");
        check.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { health(); }
        });
        addToDock(check, 0.5f);
    }

    private void paintTabs() {
        if (tabOn == null) return;
        tabOn.setTextColor(mode == 0 ? PclUi.BLUE : PclUi.MUTED);
        tabOff.setTextColor(mode == 1 ? PclUi.BLUE : PclUi.MUTED);
    }

    // ================================================================ 读

    private void load() {
        setSub("正在扫描 game/Mods…");
        new Thread(new Runnable() {
            public void run() {
                final List<Mod> got = new ArrayList<Mod>();
                final Map<String, Mod> map = new HashMap<String, Mod>();
                try {
                    File ext = getExternalFilesDir(null);
                    File mods = new File(ext, "game/Mods");
                    cfg = ModToolsActivity.Cfg.load(cfgFile);
                    Set<String> on = new HashSet<String>();
                    for (int i = 0; i < cfg.ids.size(); i++) on.add(cfg.ids.get(i).toLowerCase(Locale.US));

                    File[] ds = mods.listFiles();
                    if (ds != null) {
                        for (File d : ds) {
                            if (d == null || !d.isDirectory()) continue;
                            Mod m = new Mod();
                            m.dir = d;
                            File about = findAbout(d, 0);
                            String pid = "", name = "";
                            try {
                                ModAbout a = about == null ? null : ModAbout.of(about);
                                if (a != null) {
                                    pid = a.pid();
                                    name = a.name();
                                }
                            } catch (Throwable ignore) {}
                            if (pid == null || pid.trim().length() == 0) pid = d.getName();
                            if (name == null || name.trim().length() == 0) name = d.getName();
                            m.pid = pid.trim();
                            m.name = name.trim();
                            m.on = on.contains(m.pid.toLowerCase(Locale.US));
                            got.add(m);
                            map.put(m.pid.toLowerCase(Locale.US), m);
                        }
                    }
                } catch (Throwable ignore) {}
                ui.post(new Runnable() {
                    public void run() {
                        all.clear();
                        all.addAll(got);
                        byLower.clear();
                        byLower.putAll(map);
                        dirty = false;
                        if (saveBtn != null) saveBtn.setEnabled(false);
                        paintTabs();
                        countView();
                        renderList();
                    }
                });
            }
        }, "pcl-mods").start();
    }

    private File findAbout(File modDir, int depth) {
        if (depth > 2) return null;
        File[] kids = modDir.listFiles();
        if (kids == null) return null;
        for (File k : kids) {
            if (k.isDirectory() && "About".equalsIgnoreCase(k.getName())) {
                File[] a = k.listFiles();
                if (a != null) for (File f : a) {
                    if (f.isFile() && "About.xml".equalsIgnoreCase(f.getName())) return f;
                }
            }
        }
        for (File k : kids) {
            if (!k.isDirectory()) continue;
            String n = k.getName().toLowerCase(Locale.US);
            if (n.equals("about") || n.equals("textures") || n.equals("defs")
                    || n.equals("patches") || n.equals("languages") || n.equals("sounds")) continue;
            File r = findAbout(k, depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    private void countView() {
        int on = 0;
        for (int i = 0; i < all.size(); i++) if (all.get(i).on) on++;
        countView.setText("模组 " + all.size() + " · 启用 " + on + " · 停用 " + (all.size() - on));
        setSub(all.size() == 0 ? "game/Mods 里没有目录" : "共 " + all.size() + " 个模组目录");
        hint.setText(cfg != null && cfg.exists
                ? "ModsConfig 版本 " + cfg.version
                : "还没找到 ModsConfig.xml：先导一次整合包，或进游戏跑一次");
    }

    // ================================================================ 画列表

    private void renderList() {
        if (listBox == null) return;
        listBox.removeAllViews();
        int n = 0;
        for (int i = 0; i < all.size(); i++) {
            final Mod m = all.get(i);
            if (mode == 0 && !m.on) continue;
            if (mode == 1 && m.on) continue;
            if (query.length() > 0
                    && !m.name.toLowerCase(Locale.US).contains(query)
                    && !m.pid.toLowerCase(Locale.US).contains(query)) continue;
            listBox.addView(rowOf(m));
            n++;
        }
        if (n == 0) {
            TextView t = para(mode == 0 ? "没有已启用的模组" : "没有未启用的模组", 12, PclUi.MUTED);
            t.setPadding(dp(4), dp(18), 0, dp(10));
            listBox.addView(t);
        }
    }

    private View rowOf(final Mod m) {
        LinearLayout row = PclUi.row(this);
        row.setBackground(PclUi.card(this));
        row.setPadding(dp(6), dp(6), dp(12), dp(6));

        final CheckBox cb = new CheckBox(this);
        cb.setChecked(m.on);
        cb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) {
                if (m.on == on) return;
                m.on = on;
                dirty = true;
                if (saveBtn != null) saveBtn.setEnabled(true);
                countView();
            }
        });
        row.addView(cb);

        LinearLayout col = PclUi.column(this);
        TextView name = PclUi.label(this, m.name, 14, PclUi.TEXT, true);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        col.addView(name);
        TextView pid = PclUi.label(this, m.pid, 10, PclUi.MUTED, false);
        pid.setPadding(0, dp(3), 0, 0);
        col.addView(pid);
        row.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        row.setLayoutParams(lp);
        return row;
    }

    // ================================================================ 保存

    private void save() {
        if (cfg == null) { toast("还没读到 ModsConfig"); return; }
        // 顺序：沿用原 activeMods 的顺序，新开的追加到末尾，关掉的不再写
        List<String> out = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < cfg.ids.size(); i++) {
            String id = cfg.ids.get(i);
            Mod m = byLower.get(id.toLowerCase(Locale.US));
            if (m == null || !m.on) continue;
            if (!seen.add(id.toLowerCase(Locale.US))) continue;
            out.add(m.pid);
        }
        for (int i = 0; i < all.size(); i++) {
            Mod m = all.get(i);
            if (!m.on) continue;
            if (!seen.add(m.pid.toLowerCase(Locale.US))) continue;
            out.add(m.pid);
        }

        final String xml = cfg.render(out);
        saveBtn.setEnabled(false);
        saveBtn.setText("写入中…");
        new Thread(new Runnable() {
            public void run() {
                final String err = write(xml);
                ui.post(new Runnable() {
                    public void run() {
                        saveBtn.setText("保存变动");
                        if (err != null) { toast("保存失败：" + err); saveBtn.setEnabled(true); return; }
                        dirty = false;
                        cfg = ModToolsActivity.Cfg.load(cfgFile);
                        countView();
                        toast("已写入 ModsConfig：" + cfg.ids.size() + " 条启用");
                        try { OrderSync.mark(ModsPclActivity.this); } catch (Throwable ignore) {}
                    }
                });
            }
        }, "pcl-mods-save").start();
    }

    private String write(String xml) {
        try {
            File p = cfgFile.getParentFile();
            if (p != null && !p.isDirectory()) p.mkdirs();
            File tmp = new File(cfgFile.getParentFile(), "ModsConfig.xml.tmp");
            FileOutputStream o = new FileOutputStream(tmp);
            try {
                o.write(xml.getBytes("UTF-8"));
                o.flush();
            } finally { o.close(); }
            try { copy(cfgFile, new File(cfgFile.getParentFile(), "ModsConfig.xml.bak")); } catch (Throwable ignore) {}
            if (cfgFile.exists() && !cfgFile.delete()) throw new Exception("旧配置删不掉");
            if (!tmp.renameTo(cfgFile)) { copy(tmp, cfgFile); tmp.delete(); }
            return null;
        } catch (Throwable t) {
            return String.valueOf(t.getMessage());
        }
    }

    private void copy(File a, File b) throws Exception {
        if (a == null || !a.isFile()) return;
        RandomAccessFile in = new RandomAccessFile(a, "r");
        RandomAccessFile out = new RandomAccessFile(b, "rw");
        try {
            out.setLength(0);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } finally {
            try { in.close(); } catch (Throwable ignore) {}
            try { out.close(); } catch (Throwable ignore) {}
        }
    }

    // ================================================================ 体检

    private void health() {
        StringBuilder sb = new StringBuilder();
        int dup = 0;
        Map<String, Integer> cnt = new HashMap<String, Integer>();
        for (int i = 0; i < all.size(); i++) {
            String k = all.get(i).pid.toLowerCase(Locale.US);
            Integer v = cnt.get(k);
            cnt.put(k, v == null ? 1 : v + 1);
        }
        for (Map.Entry<String, Integer> e : cnt.entrySet()) if (e.getValue() > 1) dup++;

        int missing = 0;
        List<String> miss = new ArrayList<String>();
        for (int i = 0; i < all.size(); i++) {
            Mod m = all.get(i);
            if (!m.on) continue;
            File about = findAbout(m.dir, 0);
            if (about == null) continue;
            try {
                ModAbout a = ModAbout.of(about);
                List<String> deps = a.deps();
                if (deps == null) continue;
                for (int j = 0; j < deps.size(); j++) {
                    String d = deps.get(j).toLowerCase(Locale.US);
                    if (d.startsWith("ludeon.")) continue;
                    Mod t = byLower.get(d);
                    if (t == null || !t.on) {
                        missing++;
                        if (miss.size() < 12) miss.add(m.name + " → " + deps.get(j));
                    }
                }
            } catch (Throwable ignore) {}
        }

        sb.append("模组 ").append(all.size()).append(" 个");
        int on = 0;
        for (int i = 0; i < all.size(); i++) if (all.get(i).on) on++;
        sb.append(" · 启用 ").append(on).append("\n\n");
        sb.append("重复 packageId：").append(dup).append(" 个");
        if (dup > 0) sb.append("（同一个 id 装了两份，游戏会报重复键，删掉旧的那份）");
        sb.append("\n\n缺前置/前置没启用：").append(missing).append(" 处");
        for (int i = 0; i < miss.size(); i++) sb.append("\n  ").append(miss.get(i));
        if (missing > miss.size()) sb.append("\n  …");
        sb.append("\n\n备份：同目录 ModsConfig.xml.bak");

        new AlertDialog.Builder(this)
                .setTitle("体检")
                .setMessage(sb.toString())
                .setPositiveButton("知道了", null)
                .show();
    }
}
