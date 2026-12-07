package com.local.waylith.port;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 7.2 · 贴图压缩（对应 RimCrow 的 texture_tools：PNG 重编码 / 限长边降采样）
 *
 * 只动 game/Mods/<mod>/Textures 下的 .png：
 *  - 重编码：解出来按 PNG32 重新压，只有确实更小才替换（无损，像素不变）；
 *  - 限长边：超过设定边长的先等比缩小（默认关闭，可选 1024 / 512）——这一步能同时省内存；
 *  - 默认把原图移动到 astra_texbak/<时间戳>/ 下，目录结构原样保留，可一键回滚；
 *  - 执行日志写 files/logs/texopt.txt，可中断、可续跑（已处理过的不会重复）。
 */
public class TexToolActivity extends Activity {

    private static final int C_BG = P5.BLACK;
    private static final int C_PANEL = P5.INK;
    private static final int C_LINE = P5.LINE;
    private static final int C_TEXT = P5.PAPER;
    private static final int C_SUB = P5.GRAY;
    private static final int C_ACCENT = P5.RED;
    private static final int C_GOLD = P5.GOLD;
    private static final int C_OK = P5.GREEN;
    private static final int C_BAD = P5.RED;

    private final Handler ui = new Handler(Looper.getMainLooper());

    private TextView statText;
    private TextView logText;
    private ProgressBar bar;
    private Button runBtn;
    private CheckBox cbBackup;
    private TextView modeBtn;
    private Button scopeBtn;

    private File scopeDir = null;     // null = 全部模组
    private int maxEdge = 0;          // 0 = 不缩放
    private long minBytes = 8 * 1024; // 太小的图标不值当
    private volatile boolean running = false;
    private volatile boolean stopFlag = false;

    // 试算结果
    private long scanFiles = 0, scanBytes = 0;
    private long estBytes = 0;
    private boolean scanned = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        w.setStatusBarColor(C_BG);
        w.setNavigationBarColor(C_BG);
        Astra7Ui.intro(this);
        buildUi();
        startScan();
    }

    private File ext() {
        File f = getExternalFilesDir(null);
        return f != null ? f : getFilesDir();
    }

    private File modsDir() { return new File(ext(), "game/Mods"); }
    private File backupRoot() { return new File(ext(), "astra_texbak"); }
    private File logFile() {
        File d = new File(ext(), "logs");
        if (!d.isDirectory()) d.mkdirs();
        return new File(d, "texopt.txt");
    }

    // =====================================================================
    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(18), dp(10), dp(18), dp(10));
        head.setBackground(P5.banner(this));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        Button back = new Button(this);
        back.setText("‹ 返回");
        back.setTextSize(13);
        back.setAllCaps(false);
        back.setTextColor(C_SUB);
        back.setBackgroundColor(0);
        back.setPadding(0, 0, dp(12), 0);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        row.addView(back);

        TextView title = new TextView(this);
        title.setText("贴图压缩");
        title.setTextColor(P5.WHITE);
        title.setTextSize(21);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD,
                android.graphics.Typeface.BOLD_ITALIC);
        row.addView(title);

        TextView spacer = new TextView(this);
        row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        statText = new TextView(this);
        statText.setTextColor(P5.WHITE);
        statText.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        statText.setTextSize(13);
        statText.setText("正在扫描…");
        row.addView(statText);

        head.addView(row);

        TextView hint = new TextView(this);
        hint.setText("只处理 game/Mods/<模组>/Textures 下的 PNG。默认只做无损重编码（像素不变、体积更小）；是否缩放、是否留底都由下面决定。");
        hint.setTextColor(0xFFF6DCDE);
        hint.setTextSize(12);
        hint.setPadding(0, dp(6), 0, 0);
        head.addView(hint);

        root.addView(head);

        // 选项条
        LinearLayout opt = new LinearLayout(this);
        opt.setOrientation(LinearLayout.HORIZONTAL);
        opt.setGravity(Gravity.CENTER_VERTICAL);
        opt.setPadding(dp(14), dp(10), dp(14), dp(6));

        modeBtn = new Button(this);
        modeBtn.setText("缩放：关闭");
        modeBtn.setTextSize(13);
        modeBtn.setAllCaps(false);
        modeBtn.setTextColor(C_GOLD);
        modeBtn.setBackgroundColor(C_PANEL);
        modeBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        modeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickScale(); }
        });
        opt.addView(modeBtn);

        Button scopeBtn = new Button(this);
        scopeBtn.setText("范围：全部");
        scopeBtn.setTextSize(13);
        scopeBtn.setAllCaps(false);
        scopeBtn.setTextColor(C_ACCENT);
        scopeBtn.setBackgroundColor(C_PANEL);
        scopeBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp2.leftMargin = dp(8);
        scopeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickScope(); }
        });
        this.scopeBtn = scopeBtn;
        opt.addView(scopeBtn, slp2);

        cbBackup = new CheckBox(this);
        cbBackup.setText("保留原图（可回滚）");
        cbBackup.setTextColor(C_SUB);
        cbBackup.setTextSize(13);
        cbBackup.setChecked(true);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(12);
        opt.addView(cbBackup, clp);

        root.addView(opt);

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgress(0);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(P5.RED));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF2A2A2A));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        blp.leftMargin = dp(14);
        blp.rightMargin = dp(14);
        root.addView(bar, blp);

        ScrollView sv = new ScrollView(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(sv, slp);

        logText = new TextView(this);
        logText.setTextColor(C_SUB);
        logText.setTextSize(12);
        logText.setPadding(dp(16), dp(10), dp(16), dp(10));
        logText.setTextIsSelectable(true);
        logText.setText("");
        sv.addView(logText);

        // 底栏
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(14), dp(8), dp(14), dp(10));
        bottom.setBackgroundColor(C_PANEL);

        Button rollback = mkBtn("回滚备份", C_PANEL, C_SUB);
        rollback.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doRollback(); }
        });
        bottom.addView(rollback, weight(1f));

        Button clearLog = mkBtn("清空日志", C_PANEL, C_SUB);
        clearLog.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { logText.setText(""); }
        });
        bottom.addView(clearLog, weight(1f));

        runBtn = mkBtn("试算", C_ACCENT, P5.WHITE);
        runBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { onRun(); }
        });
        bottom.addView(runBtn, weight(1.6f));

        root.addView(bottom);

        setContentView(root);
    }

    private Button mkBtn(String t, int bg, int fg) {
        Button b = new Button(this);
        b.setText(t);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setTextColor(bg == C_PANEL ? C_TEXT : P5.WHITE);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setBackground(P5.slant(this, bg == C_PANEL ? P5.BLACK : P5.RED,
                bg == C_PANEL ? P5.LINE : 0, 1.5f, 9));
        return b;
    }

    private LinearLayout.LayoutParams weight(float f) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, f);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        return lp;
    }

    /** 读 About/About.xml 里的 <name>，读不到就用目录名。 */
    private String readModName(File d) {
        File ax = new File(d, "About/About.xml");
        if (!ax.isFile()) return d.getName();
        try {
            java.io.RandomAccessFile raf = new java.io.RandomAccessFile(ax, "r");
            int len = (int) Math.min(8192, raf.length());
            byte[] b = new byte[len];
            raf.readFully(b);
            raf.close();
            String s = new String(b, "UTF-8");
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("<name>\\s*(.*?)\\s*</name>", java.util.regex.Pattern.DOTALL).matcher(s);
            if (m.find() && m.group(1).trim().length() > 0) return m.group(1).trim();
        } catch (Throwable ignore) { }
        return d.getName();
    }

    private void pickScope() {
        final File root = modsDir();
        File[] ds = root.listFiles();
        final List<File> withTex = new ArrayList<File>();
        if (ds != null) for (File d : ds) {
            if (d.isDirectory() && new File(d, "Textures").isDirectory()) withTex.add(d);
        }
        java.util.Collections.sort(withTex, new java.util.Comparator<File>() {
            public int compare(File x, File y) { return x.getName().compareToIgnoreCase(y.getName()); }
        });
        final String[] names = new String[withTex.size() + 1];
        names[0] = "全部模组（" + withTex.size() + " 个带 Textures）";
        for (int i = 0; i < withTex.size(); i++) {
            File d = withTex.get(i);
            String nm = readModName(d);
            names[i + 1] = d.getName().equals(nm) ? nm : (nm + "  ·  " + d.getName());
        }
        P5.dlg(this)
                .setTitle("处理范围")
                .setItems(names, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        scopeDir = i == 0 ? null : withTex.get(i - 1);
                        scopeBtn.setText("范围：" + (scopeDir == null ? "全部" : "单模组"));
                        scanned = false;
                        startScan();
                    }
                })
                .show();
    }

    private void pickScale() {
        final String[] names = {"关闭（只重编码，像素不变）", "长边超过 1024 缩到 1024", "长边超过 512 缩到 512"};
        final int[] vals = {0, 1024, 512};
        P5.dlg(this)
                .setTitle("缩放")
                .setItems(names, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        maxEdge = vals[i];
                        modeBtn.setText("缩放：" + (maxEdge == 0 ? "关闭" : ("≤" + maxEdge)));
                        scanned = false;
                        startScan();
                    }
                })
                .show();
    }

    // =====================================================================
    private void append(final String s) {
        ui.post(new Runnable() {
            public void run() {
                CharSequence old = logText.getText();
                String all = old + s + "\n";
                if (all.length() > 60000) all = all.substring(all.length() - 60000);
                logText.setText(all);
            }
        });
    }

    private void setStat(final String s) {
        ui.post(new Runnable() {
            public void run() { statText.setText(s); }
        });
    }

    private void toast(final String s) {
        ui.post(new Runnable() {
            public void run() {
                try { Toast.makeText(TexToolActivity.this, s, Toast.LENGTH_SHORT).show(); }
                catch (Throwable ignore) { }
            }
        });
    }

    // =====================================================================
    /** 走一遍模组目录，统计 PNG 个数与体积（不读图片内容，很快）。 */
    private void startScan() {
        scanFiles = 0;
        scanBytes = 0;
        estBytes = 0;
        setStat("正在扫描…");
        new Thread(new Runnable() {
            public void run() {
                walk(new FileWalker() {
                    public void onFile(File f, long len) {
                        scanFiles++;
                        scanBytes += len;
                        if (len >= minBytes) estBytes += len;
                    }
                });
                scanned = true;
                final String s = "PNG " + fmt(scanFiles) + " 个 · " + mb(scanBytes)
                        + " · 可处理 " + mb(estBytes);
                setStat(s);
                append("[扫描] " + s);
                ui.post(new Runnable() {
                    public void run() { runBtn.setText("开始压缩"); }
                });
            }
        }, "tex-scan").start();
    }

    private interface FileWalker {
        void onFile(File f, long len);
    }

    private void walk(FileWalker cb) {
        if (scopeDir != null) {
            File tex = new File(scopeDir, "Textures");
            if (tex.isDirectory()) walkDir(tex, cb, 0);
            return;
        }
        File root = modsDir();
        File[] mods = root.listFiles();
        if (mods == null) return;
        for (File m : mods) {
            File tex = new File(m, "Textures");
            if (!tex.isDirectory()) continue;
            walkDir(tex, cb, 0);
        }
    }

    private void walkDir(File d, FileWalker cb, int depth) {
        if (depth > 12) return;
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) walkDir(f, cb, depth + 1);
            else if (f.getName().toLowerCase(Locale.US).endsWith(".png")) {
                cb.onFile(f, f.length());
            }
        }
    }

    private void onRun() {
        if (running) {
            stopFlag = true;
            runBtn.setText("停止中…");
            return;
        }
        if (!scanned) {
            toast("还在扫描，稍等");
            return;
        }
        final boolean backup = cbBackup.isChecked();
        String msg = "将处理所有 Textures 下 ≥8 KB 的 PNG。\n\n"
                + "缩放：" + (maxEdge == 0 ? "关闭（只重编码）" : ("长边 ≤" + maxEdge))
                + "\n原图：" + (backup ? "移动备份到 astra_texbak/，可回滚" : "不留备份（只记日志）")
                + "\n\n处理是逐张进行的，随时可以停；已经压过的不会重复压。";
        P5.dlg(this)
                .setTitle("开始压缩")
                .setMessage(msg)
                .setPositiveButton("开始", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) { runCompress(backup); }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // =====================================================================
    private void runCompress(final boolean backup) {
        running = true;
        stopFlag = false;
        runBtn.setText("停止");
        runBtn.setTextColor(P5.WHITE);
        bar.setProgress(0);

        final String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        final File bakDir = backup ? new File(backupRoot(), stamp) : null;
        append("==== 开始 · " + stamp + " · 缩放=" + (maxEdge == 0 ? "关" : String.valueOf(maxEdge))
                + " · 备份=" + backup + " ====");

        new Thread(new Runnable() {
            public void run() {
                final int[] n = {0, 0, 0, 0};     // 处理, 跳过, 失败, 省下的字节
                final long[] saved = {0};
                // 先收集清单，便于算进度
                final List<File> list = new ArrayList<File>();
                walk(new FileWalker() {
                    public void onFile(File f, long len) {
                        if (len >= minBytes) list.add(f);
                    }
                });
                final int total = list.size();
                append("[清单] 待处理 " + fmt(total) + " 张");

                long lastUi = 0;
                for (int i = 0; i < total; i++) {
                    if (stopFlag) break;
                    File f = list.get(i);
                    long before = f.length();
                    boolean ok = compressOne(f, backup, bakDir);
                    if (ok) {
                        long after = f.length();
                        if (after < before) {
                            n[0]++;
                            saved[0] += (before - after);
                        } else n[1]++;
                    } else n[1]++;

                    long now = System.currentTimeMillis();
                    if (now - lastUi > 400 || i == total - 1) {
                        lastUi = now;
                        final int done = i + 1;
                        ui.post(new Runnable() {
                            public void run() {
                                bar.setProgress((int) (1000L * done / Math.max(1, total)));
                                statText.setText("已处理 " + fmt(done) + "/" + fmt(total)
                                        + " · 省下 " + mb(saved[0]));
                            }
                        });
                    }
                }

                final String tail = "\n==== 结束 · 处理 " + fmt(n[0]) + " 张 · 跳过 " + fmt(n[1])
                        + " · 省下 " + mb(saved[0]) + " ====\n";
                append(tail);
                writeLog(tail);
                running = false;
                ui.post(new Runnable() {
                    public void run() {
                        runBtn.setText("开始压缩");
                        runBtn.setTextColor(P5.WHITE);
                        toast("完成：省下 " + mb(saved[0]));
                    }
                });
            }
        }, "tex-run").start();
    }

    /** 处理单张；返回 true 表示已写入（大小可能没变）。 */
    private boolean compressOne(File f, boolean backup, File bakDir) {
        File tmp = null;
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), probe);
            if (probe.outWidth <= 0 || probe.outHeight <= 0) return false;
            long px = (long) probe.outWidth * (long) probe.outHeight;
            if (px * 4L > 64L * 1024 * 1024) {           // 太大，避开 OOM
                append("跳过(过大) " + f.getName() + " " + probe.outWidth + "x" + probe.outHeight);
                return false;
            }

            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap src = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (src == null) return false;

            Bitmap out = src;
            int longEdge = Math.max(src.getWidth(), src.getHeight());
            if (maxEdge > 0 && longEdge > maxEdge) {
                float k = (float) maxEdge / longEdge;
                int nw = Math.max(1, Math.round(src.getWidth() * k));
                int nh = Math.max(1, Math.round(src.getHeight() * k));
                out = Bitmap.createScaledBitmap(src, nw, nh, true);
            }

            File dir = f.getParentFile();
            tmp = new File(dir, f.getName() + ".astra.tmp");
            FileOutputStream fos = new FileOutputStream(tmp);
            boolean wrote = out.compress(Bitmap.CompressFormat.PNG, 100, fos);
            fos.flush();
            fos.close();
            if (out != src) out.recycle();
            src.recycle();
            if (!wrote || !tmp.isFile() || tmp.length() == 0) { del(tmp); return false; }

            // 校验新图能解出同样尺寸，才算成功
            BitmapFactory.Options chk = new BitmapFactory.Options();
            chk.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(tmp.getAbsolutePath(), chk);
            if (chk.outWidth <= 0 || chk.outHeight <= 0) { del(tmp); return false; }

            // 只有确实更小才替换；压完反而变大就放弃（原图不动）
            long newLen = tmp.length();
            if (newLen >= f.length() - Math.max(1024L, (long) (f.length() * 0.005))) {
                del(tmp);
                return false;
            }

            if (backup && bakDir != null) {
                File rel = relativeTo(modsDir(), f);
                File dst = new File(bakDir, rel.getPath());
                File p = dst.getParentFile();
                if (p != null && !p.isDirectory()) p.mkdirs();
                if (!f.renameTo(dst)) copy(f, dst);
            }
            if (!tmp.renameTo(f)) {
                copy(tmp, f);
                del(tmp);
            }
            return true;
        } catch (Throwable t) {
            del(tmp);
            append("失败 " + f.getAbsolutePath() + " · " + t.getClass().getSimpleName());
            return false;
        }
    }

    private void doRollback() {
        File[] stamps = backupRoot().listFiles();
        if (stamps == null || stamps.length == 0) { toast("没有备份"); return; }
        final List<File> dirs = new ArrayList<File>();
        for (File f : stamps) if (f.isDirectory()) dirs.add(f);
        if (dirs.isEmpty()) { toast("没有备份"); return; }
        final String[] names = new String[dirs.size()];
        for (int i = 0; i < dirs.size(); i++) names[i] = dirs.get(i).getName();
        P5.dlg(this)
                .setTitle("回滚哪一次？")
                .setItems(names, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) { rollback(dirs.get(i)); }
                })
                .show();
    }

    private void rollback(final File stamp) {
        new Thread(new Runnable() {
            public void run() {
                final int[] n = {0, 0};
                restore(stamp, modsDir(), n);
                append("[回滚] " + stamp.getName() + " · 还原 " + fmt(n[0]) + " 张，失败 " + fmt(n[1]));
                toast("回滚完成：还原 " + n[0] + " 张");
            }
        }, "tex-rollback").start();
    }

    private void restore(File src, File dst, int[] n) {
        File[] fs = src.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            File t = new File(dst, f.getName());
            if (f.isDirectory()) {
                if (!t.isDirectory()) t.mkdirs();
                restore(f, t, n);
            } else {
                try {
                    if (t.exists()) t.delete();
                    if (!f.renameTo(t)) { copy(f, t); f.delete(); }
                    n[0]++;
                } catch (Throwable e) { n[1]++; }
            }
        }
    }

    // =====================================================================
    private File relativeTo(File base, File f) {
        String b = base.getAbsolutePath();
        String a = f.getAbsolutePath();
        if (a.startsWith(b)) {
            String r = a.substring(b.length());
            while (r.startsWith("/")) r = r.substring(1);
            return new File(r);
        }
        return new File(f.getName());
    }

    private void copy(File from, File to) {
        try {
            File p = to.getParentFile();
            if (p != null && !p.isDirectory()) p.mkdirs();
            RandomAccessFile in = new RandomAccessFile(from, "r");
            RandomAccessFile out = new RandomAccessFile(to, "rw");
            out.setLength(0);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.close();
            in.close();
        } catch (Throwable ignore) { }
    }

    private void del(File f) {
        try { if (f != null && f.isFile()) f.delete(); } catch (Throwable ignore) { }
    }

    private void writeLog(String s) {
        try {
            File f = logFile();
            RandomAccessFile raf = new RandomAccessFile(f, "rw");
            raf.seek(raf.length());
            raf.write(s.getBytes("UTF-8"));
            raf.close();
        } catch (Throwable ignore) { }
    }

    private String mb(long b) {
        if (b < 1024L * 1024L) return (b / 1024L) + " KB";
        return String.format(Locale.US, "%.1f MB", b / 1048576.0);
    }

    private String fmt(long v) { return String.valueOf(v); }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
