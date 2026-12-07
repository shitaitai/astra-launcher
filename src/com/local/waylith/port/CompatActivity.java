package com.local.waylith.port;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 7.4 · 兼容报告：把机型数据 + 运行环境 + 日志打成一个包，用户发回来就能定位兼容问题。
 */
public class CompatActivity extends Activity {

    private static final int C_BG = P5.BLACK;
    private static final int C_PANEL = P5.INK;
    private static final int C_LINE = P5.LINE;
    private static final int C_SUB = P5.GRAY;

    private LinearLayout facts;
    private TextView status;
    private File lastReport;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        w.setStatusBarColor(C_BG);
        w.setNavigationBarColor(C_BG);
        Astra7Ui.intro(this);
        AstraLog.init(this);
        AstraLog.event(this, "open:compat report · " + AstraLog.mem(this));
        buildUi();
    }

    // ---------------------------------------------------------------- UI
    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(18), dp(10), dp(18), dp(10));
        head.setBackground(P5.banner(this));

        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.setGravity(Gravity.CENTER_VERTICAL);

        Button back = new Button(this);
        back.setText("‹ 返回");
        back.setTextSize(13);
        back.setAllCaps(false);
        back.setTextColor(P5.WHITE);
        back.setBackgroundColor(0);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        r1.addView(back);

        TextView title = new TextView(this);
        title.setText("兼容报告");
        title.setTextColor(P5.WHITE);
        title.setTextSize(21);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD, android.graphics.Typeface.BOLD_ITALIC);
        r1.addView(title);

        View sp = new View(this);
        r1.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView ver = new TextView(this);
        ver.setText("v" + AstraLog.version(this));
        ver.setTextColor(P5.WHITE);
        ver.setTextSize(12);
        r1.addView(ver);
        head.addView(r1);

        TextView hint = new TextView(this);
        hint.setText("把这里的包发给作者：包含机型、内存、权限、已装模组与最近日志，用于定位「导入失败 / 启动黑屏 / 闪退」。整包只写到 Download，不上传任何服务器。");
        hint.setTextColor(0xFFF6DCDE);
        hint.setTextSize(11.5f);
        hint.setPadding(0, dp(6), 0, 0);
        head.addView(hint);

        root.addView(head);

        ScrollView sv = new ScrollView(this);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        facts = new LinearLayout(this);
        facts.setOrientation(LinearLayout.VERTICAL);
        facts.setPadding(dp(16), dp(8), dp(16), dp(12));
        sv.addView(facts);

        status = new TextView(this);
        status.setTextColor(C_SUB);
        status.setTextSize(11);
        status.setPadding(dp(16), dp(4), dp(16), dp(2));
        root.addView(status);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(12), dp(6), dp(12), dp(10));
        bar.setBackground(P5.stripes(this));

        Button collect = mkBtn("采集并导出", P5.RED);
        collect.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { collectAndExport(); }
        });
        bar.addView(collect, w(1.4f));

        Button share = mkBtn("分享", P5.INK);
        share.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { share(); }
        });
        bar.addView(share, w(1f));

        Button copy = mkBtn("复制摘要", P5.INK);
        copy.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                copy(summary());
                Toast.makeText(CompatActivity.this, "摘要已复制，可直接发给作者", Toast.LENGTH_SHORT).show();
            }
        });
        bar.addView(copy, w(1f));

        Button clear = mkBtn("清空日志", P5.INK);
        clear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                clearLogs();
                render();
                Toast.makeText(CompatActivity.this, "日志已清空", Toast.LENGTH_SHORT).show();
            }
        });
        bar.addView(clear, w(1f));

        root.addView(bar);
        setContentView(root);
        render();
    }

    private Button mkBtn(String t, int bg) {
        Button b = new Button(this);
        b.setText(t);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setTextColor(P5.WHITE);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        boolean primary = bg == P5.RED;
        b.setBackground(P5.slant(this, primary ? P5.RED : P5.BLACK,
                primary ? 0 : C_LINE, 1.5f, 9));
        return b;
    }

    private LinearLayout.LayoutParams w(float f) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, f);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        return lp;
    }

    // ---------------------------------------------------------------- 数据
    private void render() {
        facts.removeAllViews();
        List<String[]> rows = facts();

        for (String[] r : rows) {
            if ("-".equals(r[0])) {
                facts.addView(section(r[1]));
                continue;
            }
            facts.addView(kv(r[0], r[1]));
        }

        facts.addView(section("日志"));
        File d = AstraLog.dir(this);
        File[] fs = d.listFiles();
        int n = fs == null ? 0 : fs.length;
        long sz = 0;
        if (fs != null) for (File f : fs) sz += f.length();
        facts.addView(kv("目录", d.getAbsolutePath()));
        facts.addView(kv("文件", n + " 个 · " + (sz / 1024) + " KB"));
        facts.addView(kv("运行日志", new File(d, "runtime-" + AstraLog.day() + ".txt").exists()
                ? "今日已记录" : "今日暂无"));

        status.setText("采集后默认写到 Download；无「所有文件访问」时退到应用目录，也能分享。");
    }

    private List<String[]> facts() {
        List<String[]> o = new ArrayList<String[]>();

        o.add(new String[]{"-", "设备"});
        o.add(new String[]{"品牌 / 机型", Build.BRAND + " " + Build.MODEL});
        o.add(new String[]{"产品 / 设备", Build.PRODUCT + " / " + Build.DEVICE});
        o.add(new String[]{"Android", Build.VERSION.RELEASE + "  (SDK " + Build.VERSION.SDK_INT + ")"});
        o.add(new String[]{"安全补丁", Build.VERSION.SECURITY_PATCH});
        o.add(new String[]{"系统 UI", safe(Build.VERSION.INCREMENTAL)});
        o.add(new String[]{"厂商 ROM", safe(Build.DISPLAY)});
        if (Build.VERSION.SDK_INT >= 31) {
            o.add(new String[]{"SoC", safe(Build.SOC_MANUFACTURER) + " " + safe(Build.SOC_MODEL)});
        }
        o.add(new String[]{"CPU 核数", String.valueOf(Runtime.getRuntime().availableProcessors())});
        o.add(new String[]{"ABI", AstraLog.join(Build.SUPPORTED_ABIS)});

        o.add(new String[]{"-", "屏幕与内存"});
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        o.add(new String[]{"分辨率", dm.widthPixels + " × " + dm.heightPixels + "  @" + (int) dm.densityDpi + "dpi"});
        o.add(new String[]{"密度", String.valueOf(dm.density)});
        o.add(new String[]{"内存", AstraLog.mem(this)});
        o.add(new String[]{"堆上限", (Runtime.getRuntime().maxMemory() / 1048576L) + " MB"});

        o.add(new String[]{"-", "存储与权限"});
        o.add(new String[]{"外部存储", AstraLog.storage(this)});
        o.add(new String[]{"所有文件访问", Astra7Ui.storageOk(this) ? "已授权" : "未授权（会影响扫码/Download 列表）"});
        try {
            o.add(new String[]{"网络", android.net.ConnectivityManager.class != null
                    ? (isOnline() ? "在线" : "离线") : "?"});
        } catch (Throwable ignore) {}
        o.add(new String[]{"应用目录", AstraLog.dir(this).getParentFile().getAbsolutePath()});

        o.add(new String[]{"-", "安装包"});
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            android.content.pm.PackageInfo pi = pm.getPackageInfo(getPackageName(), 0);
            o.add(new String[]{"包名", pi.packageName});
            o.add(new String[]{"版本", pi.versionName + " (" + pi.versionCode + ")"});
            o.add(new String[]{"安装时间", new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                    .format(new Date(pi.firstInstallTime))});
            o.add(new String[]{"更新时间", new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                    .format(new Date(pi.lastUpdateTime))});
            String installer = null;
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    installer = pm.getInstallSourceInfo(getPackageName()).getInstallingPackageName();
                } else {
                    installer = pm.getInstallerPackageName(getPackageName());
                }
            } catch (Throwable ignore) {}
            o.add(new String[]{"安装来源", installer == null ? "侧载 / 未知" : installer});
        } catch (Throwable t) {
            o.add(new String[]{"安装包", "读取失败: " + t});
        }

        o.add(new String[]{"-", "游戏环境"});
        File base = getExternalFilesDir(null);
        if (base == null) base = getFilesDir();
        File game = new File(base, "game");
        File mods = new File(game, "Mods");
        o.add(new String[]{"运行时", new File(game, "RimWorld.runtimeconfig.json").exists() ? "已就绪" : "未导入"});
        File[] modDirs = mods.listFiles();
        o.add(new String[]{"模组目录", modDirs == null ? "读不到" : (modDirs.length + " 个")});
        int enabled = -1;
        try {
            File cfg = new File(Environment.getExternalStorageDirectory(),
                    "Android/data/" + getPackageName() + "/files/home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml");
            if (cfg.exists()) {
                String xml = read(cfg, 4 * 1024 * 1024);
                int i = -1;
                while ((i = xml.indexOf("<li>", i + 1)) != -1) enabled = (enabled < 0 ? 1 : enabled + 1);
            }
        } catch (Throwable ignore) {}
        o.add(new String[]{"启用模组", enabled <= 0 ? "未读到 ModsConfig" : (enabled + " 条 <li>")});

        File packs = new File(base, "packs");
        File[] pz = packs.listFiles();
        StringBuilder pn = new StringBuilder();
        if (pz != null) {
            for (File f : pz) {
                if (f.isFile()) pn.append(f.getName()).append(" (").append(f.length() / 1048576L).append(" MB) ");
            }
        }
        o.add(new String[]{"已导入整合包", pn.length() == 0 ? "无" : pn.toString()});

        try {
            StatFs sf = new StatFs(base.getAbsolutePath());
            o.add(new String[]{"应用分区剩余", (sf.getAvailableBytes() / 1048576L) + " MB"});
        } catch (Throwable ignore) {}

        o.add(new String[]{"-", "日志文件"});
        File[] logs = AstraLog.dir(this).listFiles();
        if (logs == null || logs.length == 0) {
            o.add(new String[]{"文件", "空"});
        } else {
            for (File f : logs) {
                o.add(new String[]{f.getName(), (f.length() / 1024) + " KB · " + new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(f.lastModified()))});
            }
        }
        return o;
    }

    private boolean isOnline() {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected();
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------------------------------------------------------- 导出
    private void collectAndExport() {
        try {
            String stamp = AstraLog.ts();
            String body = report(stamp);

            // 先试 Download（用户最容易找到），写不进去再退到应用目录
            File outDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (!outDir.isDirectory() || !outDir.canWrite()) outDir = getExternalFilesDir(null);
            File txt = new File(outDir, "兼容报告_" + stamp + ".txt");
            writeText(txt, body);
            if (!txt.isFile() || txt.length() < 64) {
                outDir = getExternalFilesDir(null);
                txt = new File(outDir, "兼容报告_" + stamp + ".txt");
                writeText(txt, body);
            }
            final File dirFinal = outDir;

            File zip = new File(dirFinal, "兼容报告_" + stamp + ".zip");
            ZipOutputStream z = new ZipOutputStream(new FileOutputStream(zip));
            addEntry(z, "兼容报告.txt", body);
            File[] logs = AstraLog.dir(this).listFiles();
            if (logs != null) {
                for (File f : logs) {
                    addEntry(z, "logs/" + f.getName(), read(f, 512 * 1024));
                }
            }
            File extra = new File(getExternalFilesDir(null), "logs");
            File[] extraLogs = extra.listFiles();
            if (extraLogs != null) {
                for (File f : extraLogs) {
                    if (f.getName().startsWith("runtime-") || f.getName().startsWith("crash-")) continue;
                    addEntry(z, "logs/" + f.getName(), read(f, 256 * 1024));
                }
            }
            z.close();

            lastReport = zip;
            AstraLog.event(this, "compat export · " + zip.getAbsolutePath() + " · " + (zip.length() / 1024) + " KB");
            status.setText("已导出：" + zip.getAbsolutePath() + "（" + (zip.length() / 1024) + " KB）");
            Toast.makeText(this, "已导出到 " + zip.getParentFile().getName(), Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            status.setText("导出失败：" + t);
            AstraLog.event(this, "compat export failed · " + t);
            Toast.makeText(this, "导出失败：" + t, Toast.LENGTH_LONG).show();
        }
    }

    /** 分享：优先把 zip 本体发到 QQ；没装 QQ 才退回文本摘要。 */
    private void share() {
        try {
            if (lastReport == null || !lastReport.exists()) collectAndExport();
            if (lastReport != null && lastReport.exists()) {
                if (AstraShare.toQq(this, lastReport, "Astra 兼容报告 v" + AstraLog.version(this))) return;
            }
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT, "Astra 兼容报告 v" + AstraLog.version(this));
            i.putExtra(Intent.EXTRA_TEXT, summary());
            startActivity(Intent.createChooser(i, "发送兼容摘要"));
        } catch (Throwable t) {
            Toast.makeText(this, "分享失败：" + t, Toast.LENGTH_LONG).show();
        }
    }

    private void clearLogs() {
        File[] fs = AstraLog.dir(this).listFiles();
        if (fs != null) for (File f : fs) f.delete();
        AstraLog.event(this, "logs cleared by user");
    }

    private String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append("【Astra 兼容摘要】v").append(AstraLog.version(this)).append('\n');
        sb.append("机型: ").append(Build.BRAND).append(' ').append(Build.MODEL).append('\n');
        sb.append("系统: Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT)
                .append(") · ").append(Build.DISPLAY).append('\n');
        sb.append("SoC/ABI: ").append(AstraLog.join(Build.SUPPORTED_ABIS)).append('\n');
        sb.append("内存: ").append(AstraLog.mem(this)).append('\n');
        sb.append("存储: ").append(AstraLog.storage(this)).append('\n');
        sb.append("所有文件访问: ").append(Astra7Ui.storageOk(this) ? "已授权" : "未授权").append('\n');
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        sb.append("屏幕: ").append(dm.widthPixels).append('x').append(dm.heightPixels)
                .append(" @").append(dm.densityDpi).append("dpi\n");
        return sb.toString();
    }

    private String report(String stamp) {
        StringBuilder sb = new StringBuilder();
        sb.append("Astra 创世神协议 兼容报告\n");
        sb.append("生成时间: ").append(stamp).append('\n');
        sb.append("========================================\n");
        List<String[]> rows = facts();
        for (String[] r : rows) {
            if ("-".equals(r[0])) {
                sb.append('\n').append("【").append(r[1]).append("】\n");
            } else {
                sb.append(r[0]).append(": ").append(r[1]).append('\n');
            }
        }
        sb.append("\n========================================\n【最近运行日志】\n");
        File rt = new File(AstraLog.dir(this), "runtime-" + AstraLog.day() + ".txt");
        sb.append(tail(rt, 400));
        sb.append("\n【崩溃记录】\n");
        File[] fs = AstraLog.dir(this).listFiles();
        boolean any = false;
        if (fs != null) {
            for (File f : fs) {
                if (f.getName().startsWith("crash-")) {
                    any = true;
                    sb.append("--- ").append(f.getName()).append(" ---\n").append(tail(f, 120)).append('\n');
                }
            }
        }
        if (!any) sb.append("(无)\n");
        // 导入失败 / 排序不对这类问题，答案基本都在 import.txt 里，直接贴进来省一次来回要文件
        sb.append("\n【导入日志 import.txt（最近 80 行）】\n")
                .append(tail(new File(AstraLog.dir(this), "import.txt"), 80));
        File tex = new File(AstraLog.dir(this), "texopt.txt");
        if (tex.exists()) {
            sb.append("\n【贴图压缩 texopt.txt（最近 30 行）】\n").append(tail(tex, 30));
        }
        sb.append("\n【自有 logcat（最近 300 行）】\n").append(logcat());
        return sb.toString();
    }

    private String logcat() {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"logcat", "-d", "-t", "300", "-v", "time"});
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            int n = 0;
            while ((line = r.readLine()) != null && n < 300) {
                if (line.contains("Astra7") || line.contains("waylith")) {
                    sb.append(line).append('\n');
                    n++;
                }
            }
            r.close();
            return sb.length() == 0 ? "(无 / 系统不允许读 logcat)\n" : sb.toString();
        } catch (Throwable t) {
            return "(读不到 logcat: " + t + ")\n";
        }
    }

    private String tail(File f, int lines) {
        if (f == null || !f.exists()) return "(无)\n";
        try {
            List<String> all = new ArrayList<String>();
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String l;
            while ((l = r.readLine()) != null) all.add(l);
            r.close();
            int from = Math.max(0, all.size() - lines);
            StringBuilder sb = new StringBuilder();
            for (int i = from; i < all.size(); i++) sb.append(all.get(i)).append('\n');
            return sb.toString();
        } catch (Throwable t) {
            return "(读取失败: " + t + ")\n";
        }
    }

    private static void addEntry(ZipOutputStream z, String name, String text) {
        try {
            z.putNextEntry(new ZipEntry(name));
            z.write(text.getBytes("UTF-8"));
            z.closeEntry();
        } catch (Throwable ignore) {}
    }

    private static void writeText(File f, String s) {
        try {
            FileOutputStream fo = new FileOutputStream(f);
            OutputStreamWriter w = new OutputStreamWriter(fo, "UTF-8");
            w.write(s);
            w.flush();
            w.close();
        } catch (Throwable ignore) {}
    }

    private static String read(File f, int cap) {
        if (f == null || !f.exists()) return "";
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[8192];
            int n;
            while ((n = r.read(buf)) > 0 && sb.length() < cap) sb.append(buf, 0, n);
            r.close();
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private void copy(String s) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("Astra", s));
        } catch (Throwable ignore) {}
    }

    private String safe(String s) {
        return s == null || s.length() == 0 ? "?" : s;
    }

    private TextView section(String s) {
        TextView t = new TextView(this);
        t.setText("／ " + s);
        t.setTextColor(P5.RED);
        t.setTextSize(11);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(14), 0, dp(4));
        return t;
    }

    private TextView kv(String k, String v) {
        TextView t = new TextView(this);
        t.setText(k + "    " + v);
        t.setTextColor(P5.PAPER);
        t.setTextSize(11.5f);
        t.setPadding(0, dp(3), 0, dp(3));
        t.setTextIsSelectable(true);
        return t;
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
