package com.local.waylith.port;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 7.0 · 模组管理（RimCrow 式三栏：停用 / 启用 / 详情）
 *
 *  - 左栏「停用」、中栏「启用（带序号）」、右栏「详情（作者 / 版本 / 文件统计 / 依赖）」；
 *  - 点一行 = 在两条栏之间搬运；中栏长按 = 抓起拖动排序；
 *  - 改动先进内存，按「保存变动」才写盘，顶栏常驻「未保存 / 已保存」。
 *
 * 红线（与 6.3 相反）：启动零写盘；只重写 <activeMods>，<version> 与 <knownExpansions> 原样保留；
 * 写前备份；不删模组、不改 About.xml、不碰 runtimeconfig。
 */
public final class ModToolsActivity extends Activity {

    // v10.1b：模组管理页统一实验室冷蓝，不再用苔藓绿
    static final int C_BG      = 0xFF04090E;
    static final int C_PANEL   = 0xFF0A1520;
    static final int C_ROW     = 0xFF0C1826;
    static final int C_ROW_SEL = 0xFF14344A;
    static final int C_LINE    = P5.COLD_LINE;
    static final int C_ACCENT  = P5.COLD;
    static final int C_ON_ACC  = 0xFF04121C;
    static final int C_TEXT    = 0xFFE8F2FA;
    static final int C_SUB     = 0xFFA9BECC;
    static final int C_FAINT   = P5.COLD_DIM;
    static final int C_GOLD    = 0xFFBFE6FF;
    static final int C_RED     = P5.COLD_DEEP;
    static final int C_GREEN   = P5.COLD;

    private static final int REQ_IMPORT = 0x7001;
    private static final int REQ_EXPORT = 0x7002;
    private static final String OFFICIAL_CJK = "rimdroid.cjkfont";

    private final Handler ui = new Handler(Looper.getMainLooper());

    private final List<Mod> all = new ArrayList<Mod>();
    private final Map<String, Mod> byPid = new HashMap<String, Mod>();
    private final Map<String, List<Mod>> groups = new HashMap<String, List<Mod>>();
    private final List<String> order = new ArrayList<String>();
    private final Set<String> fresh = new HashSet<String>();

    private Cfg cfg = new Cfg();
    private boolean dirty = false;
    private boolean scanning = false;
    /** 首屏是否信任磁盘索引；后台复核发现过期就置 false，只降级一次。 */
    private boolean trustIndex = true;

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private static boolean same(List<String> a, List<String> b) {
        if (a == null || b == null) return a == b;
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!eq(a.get(i), b.get(i))) return false;
        return true;
    }
    private boolean narrow = false;

    private Mod selected;
    private String queryOff = "";
    private String queryOn = "";
    private int filterOff = 0;
    private int filterOn = 0;

    private final List<Mod> shownOff = new ArrayList<Mod>();
    private final List<Mod> shownOn = new ArrayList<Mod>();

    private OffAdapter offAdapter;
    private OnAdapter onAdapter;
    private TextView headSub;
    private TextView counts;
    private TextView dirtyTag;
    private LinearLayout detailBox;
    private ListView offList;
    private ListView onList;
    private TextView offTitle;
    private TextView onTitle;
    private File pendingExport;
    private File lastOrderFile;

    private String dragPid;

    // =====================================================================
    private static java.lang.ref.WeakReference<View> chipRef;

    /** 往启动器界面右下角挂一个红色的「模组管理」斜块，点了进模组页 */
    public static void inject(final Activity host) {
        try {
            if (host == null) return;
            LegacySkin.apply(host);
            // 10.2 · 旧界面的按键：重叠自愈 + 长按拖动自定位置
            KeyLayout.apply(host);
            final ViewGroup deco = (ViewGroup) host.getWindow().getDecorView();
            if (deco == null) return;
            View old = chipRef == null ? null : chipRef.get();
            if (old != null && old.getParent() == deco) return;

            AstraLog.init(host);
            AstraLog.event(host, "launcher shown · " + AstraLog.mem(host));

            final TextView chip = new TextView(host);
            chip.setText("模组管理");
            chip.setTextSize(13);
            chip.setTextColor(P5.WHITE);
            chip.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            chip.setGravity(Gravity.CENTER);
            int px = P5.dp(host, 16);
            chip.setPadding(px, P5.dp(host, 9), px, P5.dp(host, 9));
            chip.setBackground(P5.slantShadow(host, P5.COLD, 0x66000000, 1.2f, 10));
            chip.setElevation(P5.dp(host, 6));
            chip.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    try {
                        host.startActivity(new Intent(host, ModToolsActivity.class));
                        try { host.overridePendingTransition(0, 0); } catch (Throwable ignore) {}
                    } catch (Throwable t) {
                        android.util.Log.w("Astra7", "open mod tools: " + t);
                    }
                }
            });

            android.widget.FrameLayout.LayoutParams lp =
                    new android.widget.FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.BOTTOM | Gravity.START;
            lp.leftMargin = P5.dp(host, 24);
            lp.bottomMargin = P5.dp(host, 38);
            // 兼容报告入口：和「模组管理」并排，方便用户一键回传机型数据
            final TextView chip2 = new TextView(host);
            chip2.setText("兼容报告");
            chip2.setTextSize(13);
            chip2.setTextColor(P5.WHITE);
            chip2.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            chip2.setGravity(Gravity.CENTER);
            chip2.setPadding(px, P5.dp(host, 9), px, P5.dp(host, 9));
            chip2.setBackground(P5.slantShadow(host, P5.COLD_BG, P5.COLD_DEEP, 1.4f, 10));
            chip2.setElevation(P5.dp(host, 6));
            chip2.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    try {
                        host.startActivity(new Intent(host, CompatActivity.class));
                        try { host.overridePendingTransition(0, 0); } catch (Throwable ignore) {}
                    } catch (Throwable t) {
                        android.util.Log.w("Astra7", "open compat: " + t);
                    }
                }
            });
            android.widget.FrameLayout.LayoutParams lp2 =
                    new android.widget.FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            lp2.gravity = Gravity.BOTTOM | Gravity.START;
            lp2.leftMargin = P5.dp(host, 24);
            lp2.bottomMargin = P5.dp(host, 76);
            deco.addView(chip2, lp2);

            // 存档：独立一页（列表 / 导出 / 导入 / 删除），不塞进任何"工具箱"
            final TextView chip3 = new TextView(host);
            chip3.setText("存档");
            chip3.setTextSize(13);
            chip3.setTextColor(P5.WHITE);
            chip3.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            chip3.setGravity(Gravity.CENTER);
            chip3.setPadding(px, P5.dp(host, 9), px, P5.dp(host, 9));
            chip3.setBackground(P5.slantShadow(host, P5.COLD_BG, P5.COLD, 1.4f, 10));
            chip3.setElevation(P5.dp(host, 6));
            chip3.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    try {
                        host.startActivity(new Intent(host, SavesActivity.class));
                        try { host.overridePendingTransition(0, 0); } catch (Throwable ignore) {}
                    } catch (Throwable t) {
                        android.util.Log.w("Astra7", "open saves: " + t);
                    }
                }
            });
            android.widget.FrameLayout.LayoutParams lp3 =
                    new android.widget.FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            lp3.gravity = Gravity.BOTTOM | Gravity.START;
            lp3.leftMargin = P5.dp(host, 24);
            lp3.bottomMargin = P5.dp(host, 114);
            deco.addView(chip3, lp3);

            // 模组库：服务器下载 + 按占用清理。放主界面一格，别藏在工具菜单里
            final TextView chip4 = new TextView(host);
            chip4.setText("模组库");
            chip4.setTextSize(13);
            chip4.setTextColor(P5.WHITE);
            chip4.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            chip4.setGravity(Gravity.CENTER);
            chip4.setPadding(px, P5.dp(host, 9), px, P5.dp(host, 9));
            chip4.setBackground(P5.slantShadow(host, P5.COLD_BG, P5.COLD_DEEP, 1.2f, 10));
            chip4.setElevation(P5.dp(host, 6));
            chip4.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    try {
                        host.startActivity(new Intent(host, ModLibraryActivity.class));
                        try { host.overridePendingTransition(0, 0); } catch (Throwable ignore) {}
                    } catch (Throwable t) {
                        android.util.Log.w("Astra7", "open mod library: " + t);
                    }
                }
            });
            android.widget.FrameLayout.LayoutParams lp4 =
                    new android.widget.FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            lp4.gravity = Gravity.BOTTOM | Gravity.START;
            lp4.leftMargin = P5.dp(host, 24);
            lp4.bottomMargin = P5.dp(host, 152);
            deco.addView(chip4, lp4);

            // 检查更新：维护性操作，放右下角，跟左边的功能入口分开
            final TextView chipV = new TextView(host);
            chipV.setText("检查更新");
            chipV.setTextSize(12);
            chipV.setTextColor(P5.WHITE);
            chipV.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            chipV.setGravity(Gravity.CENTER);
            chipV.setPadding(px, P5.dp(host, 7), px, P5.dp(host, 7));
            chipV.setBackground(P5.slantShadow(host, P5.COLD_BG, P5.COLD_LINE, 1.2f, 8));
            chipV.setElevation(P5.dp(host, 6));
            chipV.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    try { VersionCheck.check(host, false); }
                    catch (Throwable t) { android.util.Log.w("Astra7", "ver check: " + t); }
                }
            });
            android.widget.FrameLayout.LayoutParams lpv =
                    new android.widget.FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            lpv.gravity = Gravity.BOTTOM | Gravity.END;
            lpv.rightMargin = P5.dp(host, 22);
            lpv.bottomMargin = P5.dp(host, 108);
            deco.addView(chipV, lpv);

            MemoryCtl.attach(host, deco);
            RgbLights.attach(host, deco);

            deco.addView(chip, lp);
            chipRef = new java.lang.ref.WeakReference<View>(chip);
            Astra7Ui.attachLauncher(host);
            android.util.Log.i("Astra7", "mod tools entry injected into launcher");

            // 起来 1.2 秒后再比一次排序：别跟启动动画抢时间
            try {
                host.getWindow().getDecorView().postDelayed(new Runnable() {
                    public void run() { OrderSync.check(host, false); }
                }, 1200);
            } catch (Throwable ignore) {}
        } catch (Throwable t) {
            android.util.Log.w("Astra7", "inject failed: " + t);
        }
    }

    // =====================================================================
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        AstraLog.init(this);
        AstraLog.event(this, "open:mod tools · " + AstraLog.mem(this));
        Astra7Ui.intro(this);
        narrow = getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density < 770f;
        buildUi();
        rescan();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!scanning && all.isEmpty()) rescan();
    }

    @Override
    public void onBackPressed() {
        if (!dirty) { super.onBackPressed(); return; }
        P5.dlg(this)
                .setTitle("有未保存的改动")
                .setMessage("改动只在内存里，还没写进 ModsConfig.xml。")
                .setPositiveButton("保存变动", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (save()) ModToolsActivity.this.finish();
                    }
                })
                .setNeutralButton("放弃", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        dirty = false;
                        ModToolsActivity.this.finish();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK) return;
        if (req == REQ_IMPORT && data != null && data.getData() != null) {
            doImport(data.getData());
        } else if (req == REQ_EXPORT && data != null && data.getData() != null) {
            doExportTo(data.getData());
        }
    }

    // =====================================================================
    private File ext() {
        File f = getExternalFilesDir(null);
        return f != null ? f : getFilesDir();
    }

    private File modsDir() { return new File(ext(), "game/Mods"); }

    private File cfgFile() {
        return new File(ext(),
                "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml");
    }

    private File ordersDir() {
        File d = new File(ext(), "astra_orders");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    private File backupsDir() {
        File d = new File(ext(), "astra_backups");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    // =====================================================================
    private void buildUi() {
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(C_BG));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(20), dp(10), dp(18), dp(10));
        head.setBackground(P5.banner(this));

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("模组管理");
        title.setTextColor(P5.WHITE);
        title.setTextSize(21);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD,
                android.graphics.Typeface.BOLD_ITALIC);
        titleBox.addView(title);
        headSub = new TextView(this);
        headSub.setTextColor(C_FAINT);
        headSub.setTextSize(11);
        headSub.setText("ASTRA 7.3 · 正在读取配置…");
        titleBox.addView(headSub);
        head.addView(titleBox, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        counts = new TextView(this);
        counts.setTextColor(P5.WHITE);
        counts.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        counts.setTextSize(12);
        head.addView(counts);

        dirtyTag = new TextView(this);
        dirtyTag.setTextSize(11);
        dirtyTag.setPadding(dp(10), dp(4), dp(10), dp(4));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.leftMargin = dp(16);
        head.addView(dirtyTag, dlp);

        TextView tools = new TextView(this);
        tools.setText("工具 ▾");
        tools.setTextSize(12);
        tools.setTextColor(P5.WHITE);
        tools.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        tools.setPadding(dp(14), dp(7), dp(14), dp(7));
        tools.setBackground(P5.slant(this, P5.COLD_BG, P5.WHITE, 1.2f, 8));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(10);
        tools.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toolsDialog(); }
        });
        head.addView(tools, tlp);

        refreshDirty();
        root.addView(head);
        root.addView(rule());

        LinearLayout panes = new LinearLayout(this);
        panes.setOrientation(LinearLayout.HORIZONTAL);
        panes.setBackgroundColor(C_BG);

        panes.addView(pane(true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        panes.addView(vrule());
        panes.addView(pane(false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.12f));
        if (!narrow) {
            panes.addView(vrule());
            ScrollView detailScroll = new ScrollView(this);
            detailScroll.setBackgroundColor(C_PANEL);
            detailBox = new LinearLayout(this);
            detailBox.setOrientation(LinearLayout.VERTICAL);
            detailBox.setPadding(dp(16), dp(14), dp(16), dp(18));
            detailScroll.addView(detailBox);
            panes.addView(detailScroll,
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.05f));
            renderDetail(null);
        }
        root.addView(panes, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(rule());
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(8), dp(12), dp(8));
        bar.setBackground(P5.stripes(this));

        bar.addView(btn("▶ 启动", 0xFF1D3A2A, 0xFF6FE39B, new View.OnClickListener() {
            public void onClick(View v) { launchGame(); }
        }), lp(1.1f));
        bar.addView(btn("扫描", C_PANEL, C_SUB, new View.OnClickListener() {
            public void onClick(View v) { rescan(); }
        }), lp(1f));
        bar.addView(btn("自动排序", 0xFF15303F, C_ACCENT, new View.OnClickListener() {
            public void onClick(View v) { autoSort(); }
        }), lp(1.2f));
        bar.addView(btn("方案", C_PANEL, C_SUB, new View.OnClickListener() {
            public void onClick(View v) { schemeDialog(); }
        }), lp(0.9f));
        bar.addView(btn("导入", C_PANEL, C_SUB, new View.OnClickListener() {
            public void onClick(View v) { pickImport(); }
        }), lp(0.9f));
        bar.addView(btn("导出", C_PANEL, C_SUB, new View.OnClickListener() {
            public void onClick(View v) { exportCurrent(); }
        }), lp(0.9f));
        bar.addView(btn("检查", C_PANEL, C_GOLD, new View.OnClickListener() {
            public void onClick(View v) { diagnose(); }
        }), lp(0.9f));
        bar.addView(btn("保存变动", C_ACCENT, C_ON_ACC, new View.OnClickListener() {
            public void onClick(View v) { save(); }
        }), lp(1.9f));
        root.addView(bar);

        setContentView(root);
    }

    private LinearLayout pane(final boolean off) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(C_PANEL);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(14), dp(10), dp(10), dp(6));

        TextView t = new TextView(this);
        t.setText(off ? "停用" : "启用");
        t.setTextColor(P5.WHITE);
        t.setTextSize(14);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD,
                android.graphics.Typeface.BOLD_ITALIC);
        t.setPadding(dp(12), dp(3), dp(12), dp(3));
        t.setBackground(P5.slant(this, off ? P5.COLD_BG : P5.COLD,
                off ? P5.COLD_LINE : 0, 1.2f, 8));
        head.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView n = new TextView(this);
        n.setTextColor(C_FAINT);
        n.setTextSize(11);
        head.addView(n);
        if (off) offTitle = n; else onTitle = n;
        box.addView(head);

        LinearLayout srow = new LinearLayout(this);
        srow.setOrientation(LinearLayout.HORIZONTAL);
        srow.setGravity(Gravity.CENTER_VERTICAL);
        srow.setPadding(dp(10), 0, dp(8), dp(8));

        final EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setTextSize(12);
        e.setTextColor(C_TEXT);
        e.setHintTextColor(C_FAINT);
        e.setHint(off ? "输入关键词筛选停用模组…" : "输入关键词筛选启用模组…");
        e.setBackground(P5.slant(this, P5.COLD_BG, C_LINE, 1.2f, 6));
        e.setPadding(dp(10), dp(6), dp(10), dp(6));
        e.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) {
                if (off) queryOff = s.toString().trim(); else queryOn = s.toString().trim();
                refreshPanes();
            }
        });
        srow.addView(e, new LinearLayout.LayoutParams(0, dp(36), 1f));

        Button f = new Button(this);
        f.setText("筛");
        f.setTextSize(12);
        f.setTextColor(C_SUB);
        f.setAllCaps(false);
        f.setPadding(0, 0, 0, 0);
        f.setBackground(P5.slant(this, P5.COLD_BG, C_LINE, 1.2f, 6));
        f.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { cycleFilter(off); }
        });
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(dp(40), dp(36));
        flp.leftMargin = dp(6);
        srow.addView(f, flp);
        box.addView(srow);

        ListView lv = new ListView(this);
        lv.setBackgroundColor(C_PANEL);
        lv.setCacheColorHint(Color.TRANSPARENT);
        lv.setDivider(null);
        lv.setDividerHeight(0);
        lv.setPadding(dp(6), 0, dp(6), dp(6));
        lv.setClipToPadding(false);
        if (off) offList = lv; else onList = lv;
        box.addView(lv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return box;
    }

    private void cycleFilter(boolean off) {
        if (off) {
            filterOff = (filterOff + 1) % 2;
            toast(filterOff == 0 ? "停用：全部" : "停用：只看缺前置的");
        } else {
            filterOn = (filterOn + 1) % 2;
            toast(filterOn == 0 ? "启用：全部" : "启用：只看缺前置的");
        }
        refreshPanes();
    }

    private View rule() {
        View v = new View(this);
        v.setBackgroundColor(C_LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return v;
    }

    private View vrule() {
        View v = new View(this);
        v.setBackgroundColor(C_LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(1),
                ViewGroup.LayoutParams.MATCH_PARENT));
        return v;
    }

    private LinearLayout.LayoutParams lp(float w) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(42), w);
        p.leftMargin = dp(3);
        p.rightMargin = dp(3);
        return p;
    }

    private Button btn(String text, int bg, int fg, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(13);
        b.setTextColor(fg);
        b.setAllCaps(false);
        b.setPadding(0, 0, 0, 0);
        boolean primary = (bg != C_PANEL);
        if (primary) b.setTextColor(P5.WHITE);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setBackground(P5.slant(this, primary ? P5.COLD : P5.COLD_BG,
                primary ? 0 : C_LINE, 1.5f, 10));
        b.setOnClickListener(l);
        return b;
    }

    private Button mini(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(12);
        b.setTextColor(C_ACCENT);
        b.setAllCaps(false);
        b.setPadding(0, 0, 0, 0);
        b.setBackground(boxBg(C_ROW, C_LINE, 8));
        b.setOnClickListener(l);
        return b;
    }

    private GradientDrawable boxBg(int fill, int stroke, int r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setStroke(dp(1), stroke);
        g.setCornerRadius(dp(r));
        return g;
    }

    // =====================================================================
    private void rescan() {
        if (scanning) return;
        scanning = true;
        headSub.setText("ASTRA 7.3 · 正在扫描 game/Mods…");
        new Thread(new Runnable() {
            public void run() {
                final int[] res = new int[1];
                try {
                    cfg = Cfg.load(cfgFile());
                    order.clear();
                    for (String s : cfg.ids) order.add(s);

                    all.clear();
                    byPid.clear();
                    groups.clear();
                    File dir = modsDir();
                    File[] subs = dir.listFiles();
                    if (subs != null) {
                        // 首屏快路：上次落盘的索引（目录 -> About.xml）直接铺进内存，
                        // 目录不翻、文件不 stat，先把列表画出来，再由后台校验纠正。
                        boolean staged = false;
                        try {
                            ModIndex.init(new File(getFilesDir(), "mods.idx"));
                            if (trustIndex) {
                                ModIndex.load();
                                staged = true;
                            }
                        } catch (Throwable ignore) {
                        }
                        // 第一遍只收目录 + About.xml 路径（不打磁盘读内容）
                        final List<File> abouts = new ArrayList<File>();
                        final List<File> dirsFound = new ArrayList<File>();
                        final List<File> guessed = new ArrayList<File>();
                        for (int si = 0; si < subs.length; si++) {
                            File d = subs[si];
                            if (!d.isDirectory()) continue;
                            if (d.getName().startsWith(".")) continue;
                            File about = staged ? ModIndex.cachedAbout(d) : null;
                            boolean guess = about != null;
                            if (about == null) about = findAbout(d, 0);
                            if (about == null) continue;
                            dirsFound.add(d);
                            abouts.add(about);
                            if (guess) guessed.add(d);
                        }
                        if (trustIndex) {
                            try {
                                if (ModIndex.stage(abouts) <= 0) staged = false;
                            } catch (Throwable ignore) {
                                staged = false;
                            }
                        }
                        final List<File> verify = new ArrayList<File>();
                        for (int si = 0; si < abouts.size(); si++) {
                            File d = dirsFound.get(si);
                            File about = abouts.get(si);
                            ModAbout info = staged ? ModAbout.ofFast(about) : null;
                            if (info == null) {
                                info = ModAbout.of(about);
                            } else {
                                verify.add(about);
                            }
                            Mod m = new Mod();
                            m.dir = d;
                            m.about = about;
                            m.pid = info.pid();
                            m.name = info.name();
                            m.author = info.author();
                            m.supported = info.supported();
                            m.deps = info.deps();
                            if (m.pid == null || m.pid.length() == 0) m.pid = d.getName();
                            if (m.name == null || m.name.length() == 0) m.name = d.getName();
                            String low = m.pid.toLowerCase(Locale.US);
                            List<Mod> g = groups.get(low);
                            if (g == null) { g = new ArrayList<Mod>(); groups.put(low, g); }
                            g.add(m);
                            all.add(m);
                        }
                        // 后台复核 + 补索引：平时什么都不做，索引过期才悄悄重扫一次
                        new Thread(new Runnable() {
                            public void run() {
                                boolean stale = false;
                                try {
                                    stale = ModIndex.dirsStale(guessed);
                                } catch (Throwable ignore) {
                                }
                                for (int i = 0; !stale && i < verify.size(); i++) {
                                    File f = verify.get(i);
                                    ModIndex.Info ix = ModIndex.peek(f.getAbsolutePath());
                                    ModAbout now = ModAbout.of(f);
                                    if (ix == null
                                            || !eq(ix.pid, now.pid())
                                            || !eq(ix.name, now.name())
                                            || !eq(ix.author, now.author())
                                            || !same(ix.supported, now.supported())
                                            || !same(ix.deps, now.deps())) {
                                        stale = true;
                                    }
                                }
                                try {
                                    ModIndex.remember(dirsFound, abouts);
                                    ModIndex.prefetch(abouts);
                                } catch (Throwable ignore) {
                                }
                                if (!stale) return;
                                ui.post(new Runnable() {
                                    public void run() {
                                        trustIndex = false;
                                        rescan();
                                    }
                                });
                            }
                        }, "mods-verify").start();
                    }

                    // 同一 packageId 可能对应多个目录：官方 DLC 目录优先，其余标重复
                    for (Map.Entry<String, List<Mod>> e : groups.entrySet()) {
                        List<Mod> g = e.getValue();
                        Mod best = g.get(0);
                        if (g.size() > 1) {
                            best = chooseOwner(g);
                            for (Mod c : g) if (c != best) {
                                c.dup = true;
                                c.dupOf = best.name;
                            }
                        }
                        byPid.put(e.getKey(), best);
                    }

                    for (String pid : order) {
                        if (byPid.containsKey(pid.toLowerCase(Locale.US))) continue;
                        Mod m = new Mod();
                        m.pid = pid;
                        m.name = pid;
                        m.present = false;
                        all.add(m);
                        byPid.put(pid.toLowerCase(Locale.US), m);
                    }
                    recompute();
                    res[0] = 1;
                } catch (Throwable t) {
                    res[0] = -1;
                }
                ui.post(new Runnable() {
                    public void run() {
                        scanning = false;
                        if (res[0] < 0) { toast("扫描失败，检查 game/Mods 权限"); return; }
                        fresh.clear();
                        dirty = false;
                        bindAdapters();
                        refreshPanes();
                        renderDetail(selected);
                        headSub.setText("ASTRA 7.3 · " + (cfg.version.length() > 0
                                ? "ModsConfig " + cfg.version : "未找到 ModsConfig"));
                    }
                });
            }
        }).start();
    }

    private void bindAdapters() {
        if (offAdapter == null) {
            offAdapter = new OffAdapter();
            offList.setAdapter(offAdapter);
            offList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
                public void onItemClick(AdapterView<?> p, View v, int i, long id) {
                    if (i < 0 || i >= shownOff.size()) return;
                    Mod m = shownOff.get(i);
                    selected = m;
                    enable(m, true);
                }
            });
            offList.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
                public boolean onItemLongClick(AdapterView<?> p, View v, int i, long id) {
                    if (i >= 0 && i < shownOff.size()) showDetailDialog(shownOff.get(i));
                    return true;
                }
            });
        }
        if (onAdapter == null) {
            onAdapter = new OnAdapter();
            onList.setAdapter(onAdapter);
            onList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
                public void onItemClick(AdapterView<?> p, View v, int i, long id) {
                    if (i < 0 || i >= shownOn.size()) return;
                    Mod m = shownOn.get(i);
                    selected = m;
                    renderDetail(m);
                    if (narrow) showDetailDialog(m);
                }
            });
            onList.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
                public boolean onItemLongClick(AdapterView<?> p, View v, int i, long id) {
                    if (i < 0 || i >= shownOn.size()) return false;
                    if (queryOn.length() > 0) { toast("清空搜索后才能拖动排序"); return true; }
                    Mod m = shownOn.get(i);
                    selected = m;
                    renderDetail(m);
                    dragPid = m.pid;
                    ClipData cd = ClipData.newPlainText("mod", m.pid);
                    v.startDragAndDrop(cd, new View.DragShadowBuilder(v), null, 0);
                    return true;
                }
            });
            wireDrag();
        }
    }

    private void wireDrag() {
        onList.setOnDragListener(new View.OnDragListener() {
            public boolean onDrag(View v, DragEvent e) {
                int a = e.getAction();
                if (a == DragEvent.ACTION_DRAG_STARTED) return true;
                if (a == DragEvent.ACTION_DRAG_LOCATION) {
                    if (dragPid == null) return true;
                    int pos = onList.pointToPosition((int) e.getX(), (int) e.getY());
                    if (pos < 0 || pos >= shownOn.size()) return true;
                    Mod target = shownOn.get(pos);
                    int from = indexOfOrder(dragPid);
                    int to = indexOfOrder(target.pid);
                    if (from < 0 || to < 0 || from == to) return true;
                    String s = order.remove(from);
                    if (to > from) to--;
                    order.add(to, s);
                    recompute();
                    refreshPanes();
                    onList.setSelection(Math.max(0, to - 3));
                    return true;
                }
                if (a == DragEvent.ACTION_DROP) return true;
                if (a == DragEvent.ACTION_DRAG_ENDED) {
                    if (dragPid != null) {
                        dragPid = null;
                        dirty = true;
                        refreshDirty();
                        toast("顺序已调整，记得点「保存变动」");
                    }
                    return true;
                }
                return true;
            }
        });
    }

    private void recompute() {
        for (Mod m : all) {
            m.rank = indexOfOrder(m.pid);
            m.enabled = !m.dup && m.rank >= 0;
            int miss = 0;
            if (m.deps != null) for (String d : m.deps) {
                if (d == null || d.length() == 0) continue;
                String low = d.toLowerCase(Locale.US);
                if (low.startsWith("ludeon.")) continue;
                if (!byPid.containsKey(low)) miss++;
            }
            m.missing = miss;
        }
        if (selected != null) renderDetail(selected);
    }

    /**
     * 同一个 packageId 被多个目录认领时，挑最像“本体”的那个：
     * 1) 目录名 == pid 末段；2) 目录里没有 Sources（源码副本来的一般不是本体）；
     * 3) 子项更多（多版本目录、Assemblies、Patches 齐全）。
     */
    private Mod chooseOwner(List<Mod> g) {
        Mod best = g.get(0);
        int bs = Integer.MAX_VALUE, bc = -1;
        for (Mod c : g) {
            String tail = c.pid.substring(c.pid.lastIndexOf('.') + 1);
            int sc = c.dir.getName().equalsIgnoreCase(tail) ? 0 : 1;
            File src = new File(c.dir, "Sources");
            if (src.isDirectory()) sc += 2;
            String[] kids = c.dir.list();
            int cnt = kids == null ? 0 : kids.length;
            if (sc < bs || (sc == bs && cnt > bc)) { bs = sc; bc = cnt; best = c; }
        }
        return best;
    }

    /** 从模组管理直接拉起游戏启动器（AstraLauncherActivity，2.6 原入口） */
    private void launchGame() {
        if (dirty) {
            P5.dlg(this)
                    .setTitle("还有未保存的改动")
                    .setMessage("这些改动只在内存里，直接启动不会生效。")
                    .setPositiveButton("保存并启动", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            if (save()) doLaunch();
                        }
                    })
                    .setNeutralButton("直接启动", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) { doLaunch(); }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        doLaunch();
    }

    private void doLaunch() {
        try {
            android.content.Intent i = new android.content.Intent();
            i.setClassName(this, "com.local.waylith.port.AstraLauncherActivity");
            startActivity(i);
        } catch (Throwable t) {
            toast("拉起启动器失败：" + t);
        }
    }

    private void toolsDialog() {
        final String[] items = {
                "贴图压缩（PNG 重编码 / 可选降采样）",
                "工坊助手（查条目 · 生成 steamcmd 脚本）",
                "模组库（服务器下载 · 按占用清理）",
                "和游戏内排序对比（保存并启用）"
        };
        P5.dlg(this)
                .setTitle("工具")
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        if (i == 3) {
                            // 排序比对本来就属于这一页：强制比一次，有差异就弹「保存并启用」
                            OrderSync.check(ModToolsActivity.this, true);
                            return;
                        }
                        try {
                            Class<?> c = i == 0 ? TexToolActivity.class
                                    : (i == 1 ? WorkshopActivity.class : ModLibraryActivity.class);
                            startActivity(new Intent(ModToolsActivity.this, c));
                        } catch (Throwable t) {
                            toast("打不开：" + t.getMessage());
                        }
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private int indexOfOrder(String pid) {
        if (pid == null) return -1;
        for (int i = 0; i < order.size(); i++) if (order.get(i).equalsIgnoreCase(pid)) return i;
        return -1;
    }

    // =====================================================================
    private final class OffAdapter extends BaseAdapter {
        public int getCount() { return shownOff.size(); }
        public Object getItem(int i) { return shownOff.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int i, View cv, ViewGroup p) { return row(shownOff.get(i), true, i); }
    }

    private final class OnAdapter extends BaseAdapter {
        public int getCount() { return shownOn.size(); }
        public Object getItem(int i) { return shownOn.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int i, View cv, ViewGroup p) { return row(shownOn.get(i), false, i); }
    }

    private View row(final Mod m, final boolean off, final int i) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(10), dp(8), dp(10), dp(8));
        r.setBackgroundColor(m == selected ? C_ROW_SEL : (i % 2 == 0 ? C_ROW : 0xFF0E0E0E));

        TextView num = new TextView(this);
        num.setText(off ? (m.dup ? "=" : "") : String.valueOf(i + 1));
        num.setTextColor(off ? C_FAINT : C_ACCENT);
        num.setTextSize(11);
        num.setGravity(Gravity.RIGHT);
        r.addView(num, new LinearLayout.LayoutParams(dp(26),
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView badge = new TextView(this);
        boolean warn = m.enabled && m.missing > 0;
        boolean isNew = fresh.contains(m.pid.toLowerCase(Locale.US));
        String bt = warn ? "!" : (isNew ? "N" : (m.present ? "" : "?"));
        badge.setText(bt);
        badge.setTextSize(11);
        badge.setGravity(Gravity.CENTER);
        badge.setTextColor(warn ? C_RED : (isNew ? C_GREEN : C_FAINT));
        r.addView(badge, new LinearLayout.LayoutParams(dp(16),
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(6), 0, dp(6), 0);
        TextView t1 = new TextView(this);
        t1.setText(m.name);
        t1.setTextColor(m.dup ? C_FAINT : (m.present ? (m.enabled ? C_TEXT : C_SUB) : C_GOLD));
        t1.setTextSize(13.5f);
        t1.setSingleLine(true);
        t1.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(t1);

        TextView t2 = new TextView(this);
        String sub = m.pid;
        if (m.dup) sub = m.pid + "  ·  ！pid 重复" + (m.dupOf == null ? "" : "（代表：" + m.dupOf + "）");
        else if (!m.present) sub = "磁盘上没有这个目录";
        else if (m.missing > 0) sub = m.pid + "  ·  缺 " + m.missing + " 个前置";
        t2.setText(sub);
        t2.setTextColor(m.dup ? C_FAINT : subColor(m));
        t2.setTextSize(10);
        t2.setSingleLine(true);
        t2.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(t2);
        r.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView hint = new TextView(this);
        hint.setText(m.dup ? "=" : (off ? "+" : "≡"));
        hint.setTextSize(15);
        hint.setTextColor(m.dup ? C_FAINT : (off ? C_ACCENT : C_FAINT));
        hint.setGravity(Gravity.CENTER);
        r.addView(hint, new LinearLayout.LayoutParams(dp(30),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return r;
    }

    private int subColor(Mod m) {
        if (!m.present) return C_GOLD;
        if (m.enabled && m.missing > 0) return C_RED;
        return C_FAINT;
    }

    private void refreshPanes() {
        if (offAdapter == null) return;
        shownOff.clear();
        shownOn.clear();
        final String qo = queryOff.toLowerCase(Locale.US);
        final String qn = queryOn.toLowerCase(Locale.US);
        for (Mod m : all) {
            if (m.enabled) continue;
            if (qo.length() > 0 && !hit(m, qo)) continue;
            if (filterOff == 1 && m.missing == 0) continue;
            shownOff.add(m);
        }
        for (Mod m : all) {
            if (!m.enabled) continue;
            if (qn.length() > 0 && !hit(m, qn)) continue;
            if (filterOn == 1 && m.missing == 0) continue;
            shownOn.add(m);
        }
        Collections.sort(shownOff, new Comparator<Mod>() {
            public int compare(Mod a, Mod b) {
                if (a.dup != b.dup) return a.dup ? 1 : -1;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        Collections.sort(shownOn, new Comparator<Mod>() {
            public int compare(Mod a, Mod b) {
                if (a.rank != b.rank) return a.rank - b.rank;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        offAdapter.notifyDataSetChanged();
        onAdapter.notifyDataSetChanged();
        offTitle.setText(String.valueOf(shownOff.size()));
        onTitle.setText(String.valueOf(shownOn.size()));
        counts.setText("模组 " + presentCount() + " · 启用 " + order.size()
                + " · 停用 " + shownOff.size());
        refreshDirty();
    }

    private boolean hit(Mod m, String q) {
        if (m.name.toLowerCase(Locale.US).contains(q)) return true;
        if (m.pid.toLowerCase(Locale.US).contains(q)) return true;
        return m.author != null && m.author.toLowerCase(Locale.US).contains(q);
    }

    private int presentCount() {
        int n = 0;
        for (Mod m : all) if (m.present) n++;
        return n;
    }

    private void refreshDirty() {
        if (dirty) {
            dirtyTag.setText("● 未保存");
            dirtyTag.setTextColor(C_ON_ACC);
            dirtyTag.setBackground(boxBg(C_GOLD, C_GOLD, 6));
        } else {
            dirtyTag.setText("已保存");
            dirtyTag.setTextColor(C_FAINT);
            dirtyTag.setBackground(boxBg(C_PANEL, C_LINE, 6));
        }
    }

    // =====================================================================
    private void enable(Mod m, boolean on) {
        if (!m.present) { toast("磁盘上没有这个模组，不能启用"); return; }
        if (m.dup) {
            toast("这个目录和其它模组共用同一个 packageId，游戏里由「" + m.dupOf + "」代表，请操作它");
            return;
        }
        if (on) {
            if (indexOfOrder(m.pid) < 0) {
                order.add(m.pid);
                if (!containsIgnore(m.pid)) fresh.add(m.pid.toLowerCase(Locale.US));
            }
        } else {
            int i = indexOfOrder(m.pid);
            if (i >= 0) order.remove(i);
        }
        recompute();
        dirty = true;
        refreshPanes();
        renderDetail(m);
        if (narrow) showDetailDialog(m);
    }

    private boolean containsIgnore(String pid) {
        for (String s : cfg.ids) if (s.equalsIgnoreCase(pid)) return true;
        return false;
    }

    private void moveTo(Mod m, int pos) {
        int i = indexOfOrder(m.pid);
        if (i < 0) { toast("先启用这个模组"); return; }
        if (pos < 0) pos = 0;
        if (pos >= order.size()) pos = order.size() - 1;
        if (pos == i) return;
        String s = order.remove(i);
        order.add(pos, s);
        recompute();
        dirty = true;
        refreshPanes();
        int vis = -1;
        for (int k = 0; k < shownOn.size(); k++) if (shownOn.get(k) == m) vis = k;
        if (vis >= 0) onList.setSelection(Math.max(0, vis - 3));
        renderDetail(m);
    }

    private void pinCjk() {
        int i = indexOfOrder(OFFICIAL_CJK);
        if (i > 0) {
            String s = order.remove(i);
            order.add(0, s);
        }
    }

    // =====================================================================
    private boolean save() {
        if (!dirty) { toast("没有改动"); return true; }
        try {
            File f = cfgFile();
            if (!f.isFile()) { toast("还没有 ModsConfig.xml：先导入整合包"); return false; }
            Cfg old = Cfg.load(f);
            if (old.version == null || old.version.length() == 0) {
                toast("配置里没有 <version>，为安全起见不写入");
                return false;
            }
            backup(f);
            String xml = old.render(order);
            File tmp = new File(f.getParentFile(), "ModsConfig.xml.tmp");
            FileOutputStream o = new FileOutputStream(tmp);
            o.write(xml.getBytes("UTF-8"));
            o.flush();
            o.close();
            if (!tmp.renameTo(f)) { copyFile(tmp, f); tmp.delete(); }

            cfg = Cfg.load(f);
            order.clear();
            order.addAll(cfg.ids);
            fresh.clear();
            dirty = false;
            OrderSync.mark(this);          // 记下这次的排序当基线，下次游戏改了才好提示
            recompute();
            refreshPanes();
            renderDetail(selected);
            log("保存变动 → " + order.size() + " 条");
            toast("已写入 " + order.size() + " 条（已备份）");
            return true;
        } catch (Throwable t) {
            toast("写入失败：" + t.getMessage());
            return false;
        }
    }

    private void backup(File cfg) {
        try {
            copyFile(cfg, new File(cfg.getParentFile(), "ModsConfig.xml.bak"));
            String ts = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
            copyFile(cfg, new File(backupsDir(), "ModsConfig-" + ts + ".xml"));
            File[] all = backupsDir().listFiles();
            if (all != null && all.length > 10) {
                java.util.Arrays.sort(all, new Comparator<File>() {
                    public int compare(File a, File b) { return a.getName().compareTo(b.getName()); }
                });
                for (int i = 0; i < all.length - 10; i++) all[i].delete();
            }
        } catch (Throwable ignore) { }
    }

    // =====================================================================
    private void autoSort() {
        try {
            final List<String> before = new ArrayList<String>(order);
            Map<String, Integer> cur = new HashMap<String, Integer>();
            for (int i = 0; i < order.size(); i++) cur.put(order.get(i).toLowerCase(Locale.US), i);

            Map<String, List<String>> after = new HashMap<String, List<String>>();
            for (Mod m : all) {
                if (!m.enabled || m.about == null) continue;
                List<String> a = new ArrayList<String>();
                ModAbout info = ModAbout.of(m.about);
                a.addAll(info.list("loadAfter"));
                a.addAll(info.list("loadAfterFramework"));
                if (m.deps != null) a.addAll(m.deps);
                after.put(m.pid.toLowerCase(Locale.US), a);
            }

            List<String> sorted = topo(order, after, cur);
            if (sorted.size() != order.size()) toast("检测到循环依赖，已保留无法排序的部分");
            order.clear();
            order.addAll(sorted);
            pinCjk();
            recompute();
            refreshPanes();
            if (order.equals(before)) { toast("已是最优顺序"); return; }
            dirty = true;
            refreshDirty();
            toast("已重排 " + order.size() + " 个模组，点「保存变动」写入");
        } catch (Throwable t) {
            toast("排序失败：" + t.getMessage());
        }
    }

    private List<String> topo(List<String> base, Map<String, List<String>> after,
                              final Map<String, Integer> cur) {
        Map<String, String> orig = new HashMap<String, String>();
        for (String s : base) orig.put(s.toLowerCase(Locale.US), s);

        Map<String, Integer> indeg = new HashMap<String, Integer>();
        Map<String, List<String>> out = new HashMap<String, List<String>>();
        for (String k : orig.keySet()) indeg.put(k, Integer.valueOf(0));

        for (Map.Entry<String, List<String>> e : after.entrySet()) {
            String a = e.getKey().toLowerCase(Locale.US);
            if (!orig.containsKey(a)) continue;
            for (String depRaw : e.getValue()) {
                String dep = depRaw.toLowerCase(Locale.US);
                if (!orig.containsKey(dep) || dep.equals(a)) continue;
                List<String> o = out.get(dep);
                if (o == null) { o = new ArrayList<String>(); out.put(dep, o); }
                if (o.contains(a)) continue;
                o.add(a);
                Integer d = indeg.get(a);
                indeg.put(a, Integer.valueOf(d == null ? 1 : d.intValue() + 1));
            }
        }

        ArrayDeque<String> q = new ArrayDeque<String>();
        for (String k : orig.keySet()) {
            Integer d = indeg.get(k);
            if (d != null && d.intValue() == 0) q.add(k);
        }

        List<String> res = new ArrayList<String>();
        while (!q.isEmpty()) {
            String best = null;
            int bestScore = Integer.MAX_VALUE;
            for (String cand : q) {
                int sc = rank(orig.get(cand)) * 100000 + idx(cur, cand);
                if (sc < bestScore) { bestScore = sc; best = cand; }
            }
            q.remove(best);
            res.add(orig.get(best));
            List<String> o = out.get(best);
            if (o != null) for (String t : o) {
                Integer d = indeg.get(t);
                if (d == null) continue;
                int nd = d.intValue() - 1;
                indeg.put(t, Integer.valueOf(nd));
                if (nd == 0) q.add(t);
            }
        }
        for (String s : base) if (!containsStr(res, s)) res.add(s);
        return res;
    }

    private static boolean containsStr(List<String> l, String s) {
        for (String x : l) if (x.equalsIgnoreCase(s)) return true;
        return false;
    }

    private int rank(String id) {
        String s = id.toLowerCase(Locale.US);
        if (s.equals(OFFICIAL_CJK)) return 0;
        if (s.equals("ludeon.rimworld")) return 10;
        if (s.equals("ludeon.rimworld.royalty")) return 11;
        if (s.equals("ludeon.rimworld.ideology")) return 12;
        if (s.equals("ludeon.rimworld.biotech")) return 13;
        if (s.equals("ludeon.rimworld.anomaly")) return 14;
        if (s.equals("ludeon.rimworld.odyssey")) return 15;
        if (s.equals("brrainz.harmony")) return 20;
        return 100;
    }

    private int idx(Map<String, Integer> m, String k) {
        Integer i = m.get(k.toLowerCase(Locale.US));
        return i == null ? 9999 : i;
    }

    // =====================================================================
    private void renderDetail(final Mod m) {
        if (detailBox == null) return;
        detailBox.removeAllViews();
        if (m == null) {
            TextView t = new TextView(this);
            t.setText("选一个模组看详情\n\n左栏点一下 = 启用\n中栏点一下 = 停用\n中栏长按 = 拖动排序");
            t.setTextColor(C_FAINT);
            t.setTextSize(12);
            t.setLineSpacing(dp(4), 1f);
            detailBox.addView(t);
            return;
        }
        startStat(m);

        detailBox.addView(kv("", m.name, 17, C_TEXT));
        detailBox.addView(chip(m.pid));
        detailBox.addView(kv("", m.enabled ? ("已启用 · 第 " + (m.rank + 1) + " 位") : "已停用",
                12, m.enabled ? C_GREEN : C_SUB));

        detailBox.addView(sectionLabel("基础信息"));
        detailBox.addView(kv("作者", nz(m.author), 12, C_TEXT));
        StringBuilder sv = new StringBuilder();
        if (m.supported != null && !m.supported.isEmpty()) {
            for (int i = 0; i < m.supported.size(); i++) {
                if (i > 0) sv.append("  ");
                sv.append(m.supported.get(i));
            }
        }
        detailBox.addView(kv("支持版本", sv.length() == 0 ? "未标注" : sv.toString(), 12, C_TEXT));
        detailBox.addView(kv("目录", m.dir == null ? "（不在磁盘）" : m.dir.getName(), 11.5f, C_SUB));
        detailBox.addView(kv("大小", statText(m), 12, C_TEXT));

        detailBox.addView(sectionLabel("文件统计"));
        detailBox.addView(statStrip(m));

        detailBox.addView(sectionLabel("依赖关系"));
        LinearLayout depBox = new LinearLayout(this);
        depBox.setOrientation(LinearLayout.VERTICAL);
        if (m.deps == null || m.deps.isEmpty()) {
            TextView t = new TextView(this);
            t.setText("无显式前置（loadAfter 不计入强制依赖）");
            t.setTextColor(C_FAINT);
            t.setTextSize(11);
            depBox.addView(t);
        } else {
            for (String d : m.deps) {
                boolean ok = byPid.containsKey(d.toLowerCase(Locale.US));
                TextView t = new TextView(this);
                t.setText((ok ? "✓ " : "✕ ") + d + (ok ? "" : "   缺失"));
                t.setTextColor(ok ? C_SUB : C_RED);
                t.setTextSize(11.5f);
                t.setPadding(0, dp(2), 0, dp(2));
                depBox.addView(t);
            }
        }
        detailBox.addView(depBox);

        int dependents = 0;
        for (Mod o : all) {
            if (!o.enabled || o.deps == null) continue;
            for (String d : o.deps) if (d.equalsIgnoreCase(m.pid)) { dependents++; break; }
        }
        if (dependents > 0) {
            detailBox.addView(sectionLabel("被依赖"));
            detailBox.addView(kv("", "有 " + dependents + " 个已启用模组依赖它", 11.5f, C_GOLD));
        }

        detailBox.addView(sectionLabel("操作"));
        LinearLayout ops = new LinearLayout(this);
        ops.setOrientation(LinearLayout.HORIZONTAL);
        ops.addView(mini(m.enabled ? "停用" : "启用", new View.OnClickListener() {
            public void onClick(View v) { enable(m, !m.enabled); }
        }), lp(1f));
        ops.addView(mini("置顶", new View.OnClickListener() {
            public void onClick(View v) { moveTo(m, 20); }
        }), lp(1f));
        ops.addView(mini("上移", new View.OnClickListener() {
            public void onClick(View v) { moveTo(m, indexOfOrder(m.pid) - 1); }
        }), lp(1f));
        ops.addView(mini("下移", new View.OnClickListener() {
            public void onClick(View v) { moveTo(m, indexOfOrder(m.pid) + 1); }
        }), lp(1f));
        detailBox.addView(ops);
    }

    private void showDetailDialog(Mod m) {
        ScrollView sc = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(14), dp(18), dp(10));
        box.setBackgroundColor(C_PANEL);
        sc.addView(box);
        LinearLayout keep = detailBox;
        detailBox = box;
        renderDetail(m);
        detailBox = keep;
        P5.dlg(this).setView(sc)
                .setPositiveButton("关闭", null).show();
    }

    private TextView kv(String k, String v, float size, int color) {
        TextView t = new TextView(this);
        t.setText(k.length() == 0 ? v : k + "    " + v);
        t.setTextColor(color);
        t.setTextSize(size);
        t.setPadding(0, dp(3), 0, dp(3));
        return t;
    }

    private TextView sectionLabel(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(C_FAINT);
        t.setTextSize(10.5f);
        t.setPadding(0, dp(9), 0, dp(3));
        return t;
    }

    private TextView chip(final String pid) {
        TextView t = new TextView(this);
        t.setText(pid);
        t.setTextColor(C_ACCENT);
        t.setTextSize(11);
        t.setPadding(dp(8), dp(3), dp(8), dp(3));
        t.setBackground(boxBg(C_ROW, C_LINE, 6));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(6);
        t.setLayoutParams(p);
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("pid", pid));
                    toast("已复制 " + pid);
                } catch (Throwable ignore) { }
            }
        });
        return t;
    }

    private View statStrip(Mod m) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        int[] vals = m.stat;
        String[] names = {"DEF", "PATCH", "TEX", "DLL", "LANG"};
        for (int i = 0; i < names.length; i++) {
            LinearLayout c = new LinearLayout(this);
            c.setOrientation(LinearLayout.VERTICAL);
            c.setGravity(Gravity.CENTER);
            c.setBackground(boxBg(C_ROW, C_LINE, 8));
            c.setPadding(dp(4), dp(8), dp(4), dp(8));
            TextView v = new TextView(this);
            v.setText(String.valueOf(vals[i]));
            v.setTextColor(C_TEXT);
            v.setTextSize(15);
            v.setGravity(Gravity.CENTER);
            TextView n = new TextView(this);
            n.setText(names[i]);
            n.setTextColor(C_FAINT);
            n.setTextSize(9);
            n.setGravity(Gravity.CENTER);
            c.addView(v);
            c.addView(n);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(52), 1f);
            p.rightMargin = dp(5);
            box.addView(c, p);
        }
        return box;
    }

    private String statText(Mod m) {
        if (m.dir == null) return "—";
        if (m.sizeKb < 0) return "计算中…";
        if (m.sizeKb < 1024) return m.sizeKb + " KB";
        if (m.sizeKb < 1048576) return String.format(Locale.US, "%.2f MB", m.sizeKb / 1024f);
        return String.format(Locale.US, "%.2f GB", m.sizeKb / 1048576f);
    }

    private void startStat(final Mod m) {
        if (m.dir == null || m.statDone || m.statting) return;
        m.statting = true;
        new Thread(new Runnable() {
            public void run() {
                int[] st = new int[5];
                long[] size = new long[1];
                int[] files = new int[1];
                walk(m.dir, st, size, 0, files);
                m.stat = st;
                m.sizeKb = size[0] / 1024;
                m.statDone = true;
                m.statting = false;
                ui.post(new Runnable() {
                    public void run() {
                        if (selected == m) renderDetail(m);
                        if (onAdapter != null) onAdapter.notifyDataSetChanged();
                        if (offAdapter != null) offAdapter.notifyDataSetChanged();
                    }
                });
            }
        }).start();
    }

    private void walk(File f, int[] st, long[] size, int depth, int[] files) {
        if (depth > 6 || files[0] > 20000) return;
        File[] kids = f.listFiles();
        if (kids == null) return;
        String dirName = f.getName().toLowerCase(Locale.US);
        for (File k : kids) {
            if (k.isDirectory()) {
                if (dirName.equals("languages")) st[4]++;
                walk(k, st, size, depth + 1, files);
                continue;
            }
            files[0]++;
            size[0] += k.length();
            String n = k.getName().toLowerCase(Locale.US);
            if (dirName.equals("defs") && n.endsWith(".xml")) st[0]++;
            else if (dirName.equals("patches") && n.endsWith(".xml")) st[1]++;
            else if (n.endsWith(".png") || n.endsWith(".dds") || n.endsWith(".jpg")) st[2]++;
            if (n.endsWith(".dll")) st[3]++;
        }
    }

    // =====================================================================
    private void schemeDialog() {
        final File[] files = ordersDir().listFiles();
        final List<File> schemes = new ArrayList<File>();
        if (files != null) for (File f : files) {
            if (f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".xml")) schemes.add(f);
        }
        Collections.sort(schemes, new Comparator<File>() {
            public int compare(File a, File b) { return a.getName().compareToIgnoreCase(b.getName()); }
        });

        List<String> items = new ArrayList<String>();
        items.add("＋ 保存当前排序为方案（" + order.size() + " 条）");
        for (File f : schemes) {
            Cfg c = Cfg.load(f);
            items.add(f.getName().replace(".xml", "") + "   (" + c.ids.size() + " 条)");
        }
        if (items.size() == 1) items.add("（还没有方案）");

        P5.dlg(this)
                .setTitle("排序方案")
                .setItems(items.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (w == 0) askSaveScheme();
                        else if (w - 1 < schemes.size()) confirmApply(schemes.get(w - 1));
                    }
                })
                .setNeutralButton("删除…", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { deleteSchemeDialog(schemes); }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void askSaveScheme() {
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setText("救世主rjw全种族");
        e.setTextColor(C_TEXT);
        e.setHintTextColor(C_FAINT);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(e, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        P5.dlg(this)
                .setTitle("保存为方案（" + order.size() + " 条）")
                .setView(box)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String name = safe(e.getText().toString().trim());
                        if (name.length() == 0) name = "方案";
                        try {
                            Cfg c = Cfg.load(cfgFile());
                            if (!c.exists) { toast("先导入整合包"); return; }
                            File out = new File(ordersDir(), name + ".xml");
                            FileOutputStream o = new FileOutputStream(out);
                            o.write(c.render(order).getBytes("UTF-8"));
                            o.close();
                            toast("已保存：" + out.getName());
                        } catch (Throwable t) { toast("保存失败：" + t.getMessage()); }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmApply(final File f) {
        final Cfg c = Cfg.load(f);
        if (c.ids.isEmpty()) { toast("这个方案是空的"); return; }
        int missing = 0;
        for (String id : c.ids) if (!byPid.containsKey(id.toLowerCase(Locale.US))) missing++;
        P5.dlg(this)
                .setTitle("应用方案：" + f.getName().replace(".xml", ""))
                .setMessage("方案里 " + c.ids.size() + " 条，磁盘未安装 " + missing + " 条。\n\n"
                        + "只替换内存里的启用列表，点「保存变动」才写盘。")
                .setPositiveButton("应用", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        order.clear();
                        order.addAll(c.ids);
                        pinCjk();
                        recompute();
                        dirty = true;
                        refreshPanes();
                        toast("已应用 " + order.size() + " 条，点「保存变动」写入");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void deleteSchemeDialog(final List<File> schemes) {
        if (schemes.isEmpty()) { toast("没有可删除的方案"); return; }
        String[] names = new String[schemes.size()];
        for (int i = 0; i < schemes.size(); i++) names[i] = schemes.get(i).getName();
        P5.dlg(this)
                .setTitle("删除方案")
                .setItems(names, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (schemes.get(w).delete()) { toast("已删除"); schemeDialog(); }
                        else toast("删除失败");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // =====================================================================
    private void pickImport() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES,
                    new String[]{"text/xml", "application/xml", "text/plain"});
            startActivityForResult(i, REQ_IMPORT);
        } catch (Throwable t) { toast("打不开选择器：" + t.getMessage()); }
    }

    private void doImport(Uri uri) {
        try {
            String text = readUri(uri);
            if (text == null) { toast("读取失败"); return; }
            final List<String> ids = Cfg.idsOf(text);
            if (ids.isEmpty()) { toast("文件里没有 <li> 条目，不是排序文件"); return; }
            int missing = 0;
            for (String id : ids) if (!byPid.containsKey(id.toLowerCase(Locale.US))) missing++;
            P5.dlg(this)
                    .setTitle("导入排序")
                    .setMessage("读到 " + ids.size() + " 条，磁盘未安装 " + missing + " 条。\n\n"
                            + "会替换当前启用列表（内存态），点「保存变动」才写盘。")
                    .setPositiveButton("确认导入", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            order.clear();
                            order.addAll(ids);
                            pinCjk();
                            recompute();
                            dirty = true;
                            refreshPanes();
                            toast("已导入 " + order.size() + " 条，点「保存变动」写入");
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
        } catch (Throwable t) { toast("导入失败：" + t.getMessage()); }
    }

    private void exportCurrent() {
        String ts = new SimpleDateFormat("MMdd_HHmm", Locale.US).format(new Date());
        try {
            Cfg c = Cfg.load(cfgFile());
            if (!c.exists) { toast("还没有 ModsConfig.xml"); return; }
            // 先直接落 Download：少一次系统「另存为」面板，导出完就能一键发 QQ。
            // 只有真的写不进去（个别 ROM 卡死公共目录）才退回 SAF 让用户自己挑位置。
            if (directExport(ts)) return;
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("text/xml");
            i.putExtra(Intent.EXTRA_TITLE, "排序_" + ts + ".xml");
            startActivityForResult(i, REQ_EXPORT);
        } catch (Throwable t) { fallbackExport(ts); }
    }

    private void doExportTo(Uri uri) {
        try {
            Cfg c = Cfg.load(cfgFile());
            OutputStream o = getContentResolver().openOutputStream(uri);
            o.write(c.render(order).getBytes("UTF-8"));
            o.flush();
            o.close();
            toast("已导出 " + order.size() + " 条");
            copyToCacheForShare("排序_" + new SimpleDateFormat("MMdd_HHmm", Locale.US).format(new Date()) + ".xml");
        } catch (Throwable t) { toast("导出失败：" + t.getMessage()); }
    }

    /** SAF 导出后没法直接拿到文件，另存一份到 cache，方便一键发 QQ。 */
    private void copyToCacheForShare(String name) {
        try {
            File dir = AstraFiles.shareDir(this);
            File out = new File(dir, name);
            FileOutputStream o = new FileOutputStream(out);
            o.write(Cfg.load(cfgFile()).render(order).getBytes("UTF-8"));
            o.flush();
            o.close();
            lastOrderFile = out;
            offerQq(out, "排序文件 " + order.size() + " 条");
        } catch (Throwable t) {
            android.util.Log.w("Astra7", "cache copy: " + t);
        }
    }

    /** 导出完成后问一句：要不要直接发到 QQ。 */
    private void offerQq(final File f, String msg) {
        try {
            P5.dlg(this)
                    .setTitle("排序已导出")
                    .setMessage(msg + "\n\n" + f.getAbsolutePath()
                            + "\n\n直接发到 QQ 发给作者，比自己翻目录快。")
                    .setPositiveButton("发到 QQ", new android.content.DialogInterface.OnClickListener() {
                        public void onClick(android.content.DialogInterface d, int w) {
                            AstraShare.toQq(ModToolsActivity.this, f, "Astra 排序 " + order.size() + " 条");
                        }
                    })
                    .setNegativeButton("知道了", null)
                    .show();
        } catch (Throwable t) {
            toast("已导出到 " + f.getAbsolutePath());
        }
    }

    /** @return true 表示已经直接写进 Download 并弹了「发到 QQ」 */
    private boolean directExport(String ts) {
        try {
            File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (!dl.isDirectory()) dl.mkdirs();
            File out = new File(dl, "排序_" + ts + ".xml");
            FileOutputStream o = new FileOutputStream(out);
            o.write(Cfg.load(cfgFile()).render(order).getBytes("UTF-8"));
            o.flush();
            o.close();
            if (out.length() <= 0) return false;
            lastOrderFile = out;
            AstraLog.event(this, "order export · " + out.getAbsolutePath() + " · " + order.size() + " 条");
            offerQq(out, "排序文件 " + order.size() + " 条");
            return true;
        } catch (Throwable t) {
            AstraLog.event(this, "order export direct failed · " + t);
            return false;
        }
    }

    private void fallbackExport(String ts) {
        try {
            File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (!dl.isDirectory()) dl.mkdirs();
            File out = new File(dl, "排序_" + ts + ".xml");
            FileOutputStream o = new FileOutputStream(out);
            o.write(Cfg.load(cfgFile()).render(order).getBytes("UTF-8"));
            o.close();
            lastOrderFile = out;
            offerQq(out, "排序文件 " + order.size() + " 条");
        } catch (Throwable t) { toast("导出失败：" + t.getMessage()); }
    }

    // =====================================================================
    private void diagnose() {
        StringBuilder sb = new StringBuilder();
        sb.append("模组目录\n").append(modsDir().getAbsolutePath()).append("\n\n");
        sb.append("配置文件\n").append(cfgFile().getAbsolutePath()).append("\n\n");
        sb.append("磁盘模组：").append(presentCount()).append(" 个\n");
        sb.append("启用条目：").append(order.size()).append(" 条\n");

        List<String> missing = new ArrayList<String>();
        for (String id : order) if (!byPid.containsKey(id.toLowerCase(Locale.US))) missing.add(id);
        sb.append("启用但磁盘没有：").append(missing.size()).append(" 条");
        for (int i = 0; i < Math.min(8, missing.size()); i++) sb.append("\n  ").append(missing.get(i));
        if (missing.size() > 8) sb.append("\n  …");

        List<String> noDep = new ArrayList<String>();
        for (Mod m : all) {
            if (!m.enabled || m.deps == null) continue;
            for (String dep : m.deps) {
                if (dep.toLowerCase(Locale.US).startsWith("ludeon.")) continue;
                if (!byPid.containsKey(dep.toLowerCase(Locale.US)))
                    noDep.add(m.name + " → " + dep);
            }
        }
        sb.append("\n\n缺前置：").append(noDep.size()).append(" 条");
        for (int i = 0; i < Math.min(10, noDep.size()); i++) sb.append("\n  ").append(noDep.get(i));
        if (noDep.size() > 10) sb.append("\n  …");

        sb.append("\n\n备份目录\n").append(backupsDir().getAbsolutePath());

        TextView t = new TextView(this);
        t.setText(sb.toString());
        t.setTextColor(C_TEXT);
        t.setTextSize(12);
        t.setPadding(dp(18), dp(12), dp(18), dp(4));
        ScrollView sc = new ScrollView(this);
        sc.addView(t);

        P5.dlg(this)
                .setTitle("检查")
                .setView(sc)
                .setPositiveButton("关闭", null)
                .show();
    }

    // =====================================================================
    static final class Cfg {
        boolean exists;
        String version = "";
        List<String> knownExp = new ArrayList<String>();
        List<String> ids = new ArrayList<String>();

        static Cfg load(File f) {
            Cfg c = new Cfg();
            if (f == null || !f.isFile()) return c;
            c.exists = true;
            String t = readFile(f);
            if (t == null) { c.exists = false; return c; }
            Matcher v = Pattern.compile("<version>(.*?)</version>",
                    Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(t);
            if (v.find()) c.version = v.group(1).trim();
            Matcher k = Pattern.compile("<knownExpansions>(.*?)</knownExpansions>",
                    Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(t);
            if (k.find()) {
                Matcher li = Pattern.compile("<li[^>]*>\\s*([^<\\s]+)\\s*</li>",
                        Pattern.CASE_INSENSITIVE).matcher(k.group(1));
                while (li.find()) c.knownExp.add(li.group(1).trim());
            }
            c.ids = idsOf(t);
            return c;
        }

        static List<String> idsOf(String t) {
            List<String> out = new ArrayList<String>();
            if (t == null) return out;
            Matcher b = Pattern.compile("<activeMods>(.*?)</activeMods>",
                    Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(t);
            String body = b.find() ? b.group(1) : t;
            Matcher li = Pattern.compile("<li[^>]*>\\s*([^<\\s]+)\\s*</li>",
                    Pattern.CASE_INSENSITIVE).matcher(body);
            Set<String> seen = new HashSet<String>();
            while (li.find()) {
                String id = li.group(1).trim();
                if (id.length() == 0) continue;
                if (!seen.add(id.toLowerCase(Locale.US))) continue;
                out.add(id);
            }
            return out;
        }

        String render(List<String> active) {
            StringBuilder s = new StringBuilder();
            s.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<ModsConfigData>\n");
            s.append("  <version>").append(version).append("</version>\n");
            s.append("  <activeMods>\n");
            for (String id : active) {
                if (id == null || id.length() == 0) continue;
                s.append("    <li>").append(id).append("</li>\n");
            }
            s.append("  </activeMods>\n");
            if (!knownExp.isEmpty()) {
                s.append("  <knownExpansions>\n");
                for (String id : knownExp) s.append("    <li>").append(id).append("</li>\n");
                s.append("  </knownExpansions>\n");
            }
            s.append("</ModsConfigData>\n");
            return s.toString();
        }
    }

    // =====================================================================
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

    // About.xml 解析统一走 ModAbout（一次读取 + 预编译正则 + 按 mtime 缓存），
    // 原来的 readPackageId/readName/readTag/readList/dependencies 已合并进去。

    // =====================================================================
    private static String nz(String s) { return s == null || s.length() == 0 ? "未标注" : s; }

    private String safe(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length() && b.length() < 40; i++) {
            char c = s.charAt(i);
            boolean ok = Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == ' ';
            b.append(ok ? c : '_');
        }
        return b.toString().trim();
    }

    private String readUri(Uri uri) {
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return bo.toString("UTF-8");
        } catch (Throwable t) { return null; }
    }

    private static String readFile(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return bo.toString("UTF-8");
        } catch (Throwable t) { return null; }
    }

    private static void copyFile(File from, File to) {
        try {
            if (from == null || !from.isFile()) return;
            File p = to.getParentFile();
            if (p != null) p.mkdirs();
            FileInputStream in = new FileInputStream(from);
            FileOutputStream out = new FileOutputStream(to);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            out.close();
            in.close();
        } catch (Throwable ignore) { }
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(final String s) {
        ui.post(new Runnable() {
            public void run() {
                try { Toast.makeText(ModToolsActivity.this, s, Toast.LENGTH_SHORT).show(); }
                catch (Throwable ignore) { }
            }
        });
    }

    private void log(String s) { android.util.Log.i("Astra7", s); }

    // =====================================================================
    static final class Mod {
        File dir;
        File about;
        String pid;
        String name;
        String author;
        List<String> supported;
        List<String> deps;
        boolean present = true;
        boolean enabled;
        boolean dup;
        String dupOf;
        int rank = -1;
        int missing;
        int[] stat = new int[5];
        long sizeKb = -1;
        boolean statDone;
        boolean statting;
    }
}
