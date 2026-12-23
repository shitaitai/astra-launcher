package com.local.waylith.port;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 11.0 · 主页（PCL 骨架 · 蓝白皮）。
 *
 * 版面只留四样：整合包信息 / 启动游戏 / 版本选择 / 版本设置。
 * 其余功能按 PCL 的三键分布：
 *   启动 —— 主页；
 *   下载 —— 创意工坊、导入整合包、检查更新；
 *   工具 —— 模组管理、排序管理、存档、兼容诊断、导出日志。
 *
 * 全部用系统控件拼，配色只走 PclUi 的蓝白两族；旧版自绘界面仍保留在「版本设置 → 旧版界面」。
 */
public class PclHomeActivity extends Activity {

    private static final int TAB_HOME = 0, TAB_DOWN = 1, TAB_TOOL = 2;

    private final Handler ui = new Handler(Looper.getMainLooper());

    private LinearLayout body;
    private TextView tabHome, tabDown, tabTool;
    private int tab = TAB_HOME;

    private TextView packName, packLine, packChip, packHint;
    private FrameLayout coverBox;

    private String packTitle = "";
    private String verLine = "";
    private int modCount = -1, orderCount = -1;
    private boolean ready = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        buildChrome();
        showTab(TAB_HOME);
        loadInfo();
        // 游戏内排序优先：进主页就把游戏里的排序收进来，并刷新「默认排序」
        new Thread(new Runnable() {
            public void run() {
                try {
                    OrderSync.check(PclHomeActivity.this, false);
                    OrderBook.auto(PclHomeActivity.this);
                } catch (Throwable ignore) {}
            }
        }, "pcl-order-sync").start();
    }

    // ================================================================= 外壳

    private void buildChrome() {
        LinearLayout root = PclUi.column(this);
        root.setBackgroundColor(PclUi.BG);

        // ---- 顶栏：品牌 + 三键
        LinearLayout bar = PclUi.row(this);
        bar.setPadding(PclUi.dp(this, 18), PclUi.dp(this, 14), PclUi.dp(this, 14), PclUi.dp(this, 10));

        LinearLayout brand = PclUi.row(this);
        TextView logo = PclUi.label(this, "Astra", 21, PclUi.BLUE, true);
        logo.setTypeface(Typeface.DEFAULT_BOLD);
        TextView sub = PclUi.label(this, "  启动器 · 神秘复苏", 12, PclUi.MUTED, false);
        brand.addView(logo);
        brand.addView(sub);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        root.addView(bar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        bar.addView(brand, blp);

        tabHome = PclUi.tab(this, "启动", 15);
        tabDown = PclUi.tab(this, "下载", 15);
        tabTool = PclUi.tab(this, "工具", 15);
        bar.addView(tabHome);
        bar.addView(tabDown);
        bar.addView(tabTool);

        tabHome.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showTab(TAB_HOME); }
        });
        tabDown.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showTab(TAB_DOWN); }
        });
        tabTool.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showTab(TAB_TOOL); }
        });

        root.addView(PclUi.divider(this));

        // ---- 内容区
        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        body = PclUi.column(this);
        body.setPadding(PclUi.dp(this, 16), PclUi.dp(this, 14), PclUi.dp(this, 16), PclUi.dp(this, 24));
        sc.addView(body, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    private void showTab(int which) {
        tab = which;
        mark(tabHome, which == TAB_HOME);
        mark(tabDown, which == TAB_DOWN);
        mark(tabTool, which == TAB_TOOL);
        body.removeAllViews();
        if (which == TAB_HOME) pageHome();
        else if (which == TAB_DOWN) pageDownload();
        else pageTools();
    }

    private void mark(TextView t, boolean on) {
        t.setTextColor(on ? PclUi.BLUE : PclUi.MUTED);
        t.setBackground(on ? PclUi.round(PclUi.BLUE_SOFT, 0, 9, this) : null);
    }

    // ================================================================= 启动页

    private void pageHome() {
        // ---- 整合包卡片
        LinearLayout card = PclUi.column(this);
        card.setBackground(PclUi.card(this));
        int pad = PclUi.dp(this, 14);
        card.setPadding(pad, pad, pad, pad);
        body.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        coverBox = new FrameLayout(this);
        Cover cover = new Cover(this);
        coverBox.addView(cover, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        TextView cTag = PclUi.label(this, "神秘复苏", 20, PclUi.WHITE, true);
        cTag.setShadowLayer(PclUi.dp(this, 6), 0, 2, 0x55001840);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.BOTTOM | Gravity.START;
        clp.leftMargin = PclUi.dp(this, 16);
        clp.bottomMargin = PclUi.dp(this, 14);
        coverBox.addView(cTag, clp);
        card.addView(coverBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, PclUi.dp(this, 132)));

        LinearLayout nameRow = PclUi.row(this);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = PclUi.dp(this, 12);
        packName = PclUi.label(this, "读取中…", 18, PclUi.TEXT, true);
        packChip = PclUi.label(this, "检测中", 11, PclUi.BLUE, true);
        packChip.setPadding(PclUi.dp(this, 8), PclUi.dp(this, 3),
                PclUi.dp(this, 8), PclUi.dp(this, 3));
        packChip.setBackground(PclUi.round(PclUi.BLUE_SOFT, 0, 8, this));
        nameRow.addView(packName, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        nameRow.addView(packChip);
        card.addView(nameRow, nlp);

        packLine = PclUi.label(this, "", 12, PclUi.MUTED, false);
        packLine.setPadding(0, PclUi.dp(this, 6), 0, 0);
        card.addView(packLine);

        packHint = PclUi.label(this, "", 11, PclUi.MUTED, false);
        packHint.setPadding(0, PclUi.dp(this, 6), 0, 0);
        card.addView(packHint);

        // ---- 启动游戏
        Button go = PclUi.button(this, "启动游戏", true);
        go.setTextSize(17);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, PclUi.dp(this, 56));
        glp.topMargin = PclUi.dp(this, 14);
        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { launchGame(); }
        });
        body.addView(go, glp);

        // ---- 版本选择 / 版本设置
        LinearLayout two = PclUi.row(this);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = PclUi.dp(this, 10);
        Button pick = PclUi.button(this, "版本选择", false);
        Button cfg = PclUi.button(this, "版本设置", false);
        pick.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sheetPick(); }
        });
        cfg.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sheetSettings(); }
        });
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(
                0, PclUi.dp(this, 48), 1f);
        two.addView(pick, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(
                0, PclUi.dp(this, 48), 1f);
        half2.leftMargin = PclUi.dp(this, 10);
        two.addView(cfg, half2);
        body.addView(two, tlp);

        TextView foot = PclUi.label(this,
                "排序以游戏内为准 · 你在游戏里改过排序会自动收进来，并刷新「"
                        + OrderBook.defaultName(this) + "」", 11, PclUi.MUTED, false);
        foot.setPadding(0, PclUi.dp(this, 12), 0, 0);
        body.addView(foot);

        refreshTexts();
    }

    /** 封面：蓝白渐变 + 细斜纹，纯自绘，不依赖任何图片资源。 */
    private final class Cover extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Path path = new Path();

        Cover(android.content.Context c) { super(c); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            r.set(0, 0, w, h);
            p.setShader(new LinearGradient(0, 0, w, h,
                    new int[]{0xFF2A6BE8, 0xFF5A93F0, 0xFFE7F0FE},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            p.setStyle(Paint.Style.FILL);
            c.drawRoundRect(r, PclUi.dp(getContext(), 10), PclUi.dp(getContext(), 10), p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(PclUi.dp(getContext(), 1.5f));
            p.setColor(0x33FFFFFF);
            for (int i = 0; i < 6; i++) {
                float x = w * 0.52f + i * w * 0.09f;
                c.drawLine(x, h, x - h * 0.55f, 0, p);
            }
            p.setStyle(Paint.Style.FILL);
        }
    }

    private void refreshTexts() {
        if (packName == null) return;
        String name = packTitle.length() > 0 ? packTitle : "整合包";
        packName.setText(name);
        if (ready) {
            packChip.setText("就绪");
            packChip.setTextColor(PclUi.BLUE);
            packChip.setBackground(PclUi.round(PclUi.BLUE_SOFT, 0, 8, this));
        } else {
            packChip.setText("未导入");
            packChip.setTextColor(0xFF9A6A00);
            packChip.setBackground(PclUi.round(0xFFFFF2D8, 0, 8, this));
        }
        StringBuilder b = new StringBuilder();
        if (verLine.length() > 0) b.append(verLine);
        if (modCount >= 0) {
            if (b.length() > 0) b.append(" · ");
            b.append("模组 ").append(modCount);
        }
        if (orderCount >= 0) {
            if (b.length() > 0) b.append(" · ");
            b.append("排序 ").append(orderCount).append(" 条");
        }
        packLine.setText(b.toString());

        String conflict = VerAlign.conflict(ext());
        packHint.setText(conflict != null
                ? conflict
                : "排序方案 " + OrderBook.count(ext()) + " 份 · 游戏内改动会自动同步");
        packHint.setTextColor(conflict != null ? 0xFFC2410C : PclUi.MUTED);
    }

    private File ext() {
        File e = getExternalFilesDir(null);
        return e != null ? e : getFilesDir();
    }

    private void loadInfo() {
        new Thread(new Runnable() {
            public void run() {
                final File e = ext();
                final String title = titleOf(e);
                final String ver = verOf(e);
                final int mc = AstraSelfCheck.modCount(e);
                final int oc = AstraSelfCheck.orderCount(e);
                final boolean ok = new File(e, "game/Assets.zip").isFile();
                ui.post(new Runnable() {
                    public void run() {
                        packTitle = title;
                        verLine = ver;
                        modCount = mc;
                        orderCount = oc;
                        ready = ok;
                        refreshTexts();
                    }
                });
            }
        }, "pcl-info").start();
    }

    private String titleOf(File e) {
        try {
            String t = getSharedPreferences(OrderBook.PREF, MODE_PRIVATE)
                    .getString("pack_title", "");
            if (t != null && t.trim().length() > 0) return t.trim();
        } catch (Throwable ignore) {}
        return "神秘复苏 · 地球V";
    }

    private String verOf(File e) {
        String g = VerAlign.game(e);
        if (g == null) return "";
        return "游戏 " + g;
    }

    // ================================================================= 下载页

    private void pageDownload() {
        body.addView(section("资源"));
        entry("创意工坊", "搜模组、看更新，一键拉进 Mods", new Runnable() {
            public void run() { open(WorkshopActivity.class); }
        });
        entry("导入整合包", "从手机里挑一个 zip，自动解包装机", new Runnable() {
            public void run() { openClass(OLD_LAUNCHER); }
        });
        entry("检查更新", "看启动器有没有新版本", new Runnable() {
            public void run() { open(AstraHubActivity.class); }
        });
        entry("整合包发布台", "看作者新发的包与封面", new Runnable() {
            public void run() { open(AstraHubActivity.class); }
        });
    }

    // ================================================================= 工具页

    private void pageTools() {
        body.addView(section("模组"));
        entry("模组管理", "启用 / 停用 / 看依赖与冲突", new Runnable() {
            public void run() { open(ModToolsActivity.class); }
        });
        entry("排序管理", "默认排序 · 另存 · 重命名 · 一键套用", new Runnable() {
            public void run() { open(OrderBookActivity.class); }
        });

        body.addView(section("游戏"));
        entry("存档", "备份 / 还原 / 清理", new Runnable() {
            public void run() { open(SavesActivity.class); }
        });
        entry("兼容诊断", "一键自检并生成报告", new Runnable() {
            public void run() { open(CompatActivity.class); }
        });
        entry("贴图压缩", "省内存，救低配机", new Runnable() {
            public void run() { open(TexToolActivity.class); }
        });

        body.addView(section("其它"));
        entry("旧版界面", "原来的全功能面板（导入、路径、日志等）", new Runnable() {
            public void run() { open(AstraHubActivity.class); }
        });
    }

    private TextView section(String s) {
        TextView t = PclUi.label(this, s, 12, PclUi.MUTED, true);
        t.setPadding(PclUi.dp(this, 4), PclUi.dp(this, 14), 0, PclUi.dp(this, 8));
        return t;
    }

    private void entry(String title, String desc, final Runnable then) {
        LinearLayout row = PclUi.row(this);
        row.setBackground(PclUi.card(this));
        row.setPadding(PclUi.dp(this, 14), PclUi.dp(this, 13),
                PclUi.dp(this, 14), PclUi.dp(this, 13));
        LinearLayout col = PclUi.column(this);
        col.addView(PclUi.label(this, title, 15, PclUi.TEXT, true));
        TextView d = PclUi.label(this, desc, 11, PclUi.MUTED, false);
        d.setPadding(0, PclUi.dp(this, 3), 0, 0);
        col.addView(d);
        row.addView(col, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(PclUi.label(this, "›", 20, PclUi.BLUE, true));
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { then.run(); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = PclUi.dp(this, 8);
        body.addView(row, lp);
    }

    private void open(Class<?> cls) {
        try {
            startActivity(new Intent(this, cls));
        } catch (Throwable t) {
            toast("打不开：" + t.getMessage());
        }
    }

    /** 旧版界面里的活动只有 smali、没有源码类，只能按类名拉起。 */
    private void openClass(String fqcn) {
        try {
            Intent i = new Intent();
            i.setClassName(this, fqcn);
            startActivity(i);
        } catch (Throwable t) {
            toast("打不开：" + t.getMessage());
        }
    }

    private static final String OLD_LAUNCHER = "com.local.waylith.port.AstraLauncherActivity";

    // ================================================================= 动作

    private void launchGame() {
        if (!Activation.isActive(this)) {
            Activation.ask(this, new Runnable() {
                public void run() { launchGame(); }
            });
            return;
        }
        if (!new File(ext(), "game/Assets.zip").isFile()) {
            new AlertDialog.Builder(this)
                    .setTitle("还没导入游戏")
                    .setMessage("先去「下载 → 导入整合包」选一个 zip，装好之后再点启动。")
                    .setPositiveButton("去导入", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) { openClass(OLD_LAUNCHER); }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        String conflict = VerAlign.conflict(ext());
        if (conflict != null) {
            new AlertDialog.Builder(this)
                    .setTitle("版本对不上")
                    .setMessage(conflict + "。\n\n继续启动的话，模组可能整片报红"
                            + "（模组按 1.7.4982 编的，游戏是另一个版本）。")
                    .setPositiveButton("仍然启动", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) { doLaunch(); }
                    })
                    .setNegativeButton("先不启动", null)
                    .show();
            return;
        }
        doLaunch();
    }

    private void doLaunch() {
        // 启动前把游戏内排序收一次，保证「默认排序」和游戏一致
        new Thread(new Runnable() {
            public void run() {
                try {
                    OrderSync.check(PclHomeActivity.this, true);
                    OrderBook.auto(PclHomeActivity.this);
                } catch (Throwable ignore) {}
                ui.post(new Runnable() {
                    public void run() {
                        try {
                            Intent i = new Intent();
                            i.setClassName(PclHomeActivity.this,
                                    "com.local.waylith.port.MainActivity");
                            startActivity(i);
                        } catch (Throwable t) {
                            toast("启动失败：" + t.getMessage());
                        }
                    }
                });
            }
        }, "pcl-launch").start();
    }

    // ================================================================= 弹层

    private void sheetPick() {
        final List<String> names = localPacks();
        final String[] arr = new String[names.size() + 1];
        for (int i = 0; i < names.size(); i++) arr[i] = names.get(i);
        arr[names.size()] = "＋ 导入新的整合包…";
        new AlertDialog.Builder(this)
                .setTitle("版本选择")
                .setItems(arr, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        if (which >= names.size()) {
                            openClass(OLD_LAUNCHER);
                            return;
                        }
                        toast("已选中：" + names.get(which));
                        packTitle = names.get(which).replace(".zip", "");
                        getSharedPreferences(OrderBook.PREF, MODE_PRIVATE).edit()
                                .putString("pack_title", packTitle).apply();
                        refreshTexts();
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private List<String> localPacks() {
        List<String> out = new ArrayList<String>();
        File d = new File(ext(), "packs");
        File[] fs = d.listFiles();
        if (fs != null) {
            for (File f : fs) {
                if (f.isFile() && f.getName().toLowerCase().endsWith(".zip")) out.add(f.getName());
            }
        }
        if (out.isEmpty()) out.add("内置整合包");
        return out;
    }

    private void sheetSettings() {
        final String[] items = {
                "模组排序（默认排序 / 另存 / 重命名）",
                "语言（简体中文）",
                "内存档位",
                "整合包信息与版本",
                "兼容诊断",
                "旧版界面（高级）"
        };
        new AlertDialog.Builder(this)
                .setTitle("版本设置")
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        switch (w) {
                            case 0: open(OrderBookActivity.class); break;
                            case 1: languageDialog(); break;
                            case 2: toast("内存档位在旧版界面「路径设置」里，已自动按机型分配"); break;
                            case 3: infoDialog(); break;
                            case 4: open(CompatActivity.class); break;
                            default: open(AstraHubActivity.class); break;
                        }
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void languageDialog() {
        final String lang = QuietFix.langFolderPublic(ext());
        new AlertDialog.Builder(this)
                .setTitle("语言")
                .setMessage("当前写入：\n" + lang
                        + "\n\n如果游戏里还是英文，说明游戏没读到这个语言目录。"
                        + "点「重新写入」会把 Prefs.xml 的 langFolderName 补成上面的名字。")
                .setPositiveButton("重新写入", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        QuietFix.lockLanguagePublic(PclHomeActivity.this, ext());
                        toast("已写入 " + lang);
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void infoDialog() {
        StringBuilder b = new StringBuilder();
        b.append("游戏版本：").append(String.valueOf(VerAlign.game(ext()))).append('\n');
        b.append("移植底座：").append(String.valueOf(VerAlign.base(ext()))).append('\n');
        b.append("模组：").append(modCount).append(" 个\n");
        b.append("排序：").append(orderCount).append(" 条\n");
        b.append("排序方案：").append(OrderBook.count(ext())).append(" 份\n");
        b.append("包文件：").append(new File(ext(), "packs/pack.zip").isFile() ? "有" : "无");
        new AlertDialog.Builder(this)
                .setTitle("整合包信息")
                .setMessage(b.toString())
                .setNegativeButton("关闭", null)
                .show();
    }

    private void toast(String s) {
        try {
            android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
        } catch (Throwable ignore) {}
    }
}
