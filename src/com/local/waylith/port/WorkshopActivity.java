package com.local.waylith.port;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 7.2 · 工坊助手（对应 RimCrow 的 steamcmd 下载）
 *
 * 手机上跑不了 steamcmd，所以这里做两件事：
 *  1) 联网查工坊条目（API 优先，失败退回工坊页面），列出标题/体积/更新时间；
 *  2) 跟本机 game/Mods 的 PublishedFileId.txt（或数字目录名）比对，标出已装/缺失；
 *  3) 缺失项一键导出成 steamcmd 脚本，回 PC 上双击就能下（手机端不直接拉 Steam CDN）。
 */
public class WorkshopActivity extends Activity {

    private static final int C_BG = P5.BLACK;
    private static final int C_PANEL = P5.INK;
    private static final int C_TEXT = P5.PAPER;
    private static final int C_SUB = P5.GRAY;
    private static final int C_ACCENT = P5.RED;
    private static final int C_OK = P5.GREEN;
    private static final int C_BAD = P5.RED;
    private static final int C_GOLD = P5.GOLD;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private EditText input;
    private TextView status;
    private LinearLayout list;
    private TextView scriptPreview;
    private Button fetchBtn;
    private EditText proxyInput;
    private EditText relayInput;
    private Button relayTestBtn;
    private WorkshopStore store;

    private static final String PREF = "astra_hub";
    private static final String K_RELAY = "ws_relay";
    private static final String K_DIRECT = "ws_direct_on";
    private static final String K_WSPROXY = "ws_proxy";
    private static final String K_MIRROR = "ws_mirror";

    /** 镜像源：我们的服务器（frp 公网穿透）在线时的地址。 */
    private EditText mirrorInput;
    private Button mirrorBtn;
    private TextView mirrorState;

    /** Steam 直连（匿名 CM）开关；关掉就只用中转。 */
    private boolean directOn = true;
    private EditText wsProxyInput;
    private Button directBtn;
    private Button wsProbeBtn;
    /** 直连最近一次的环节日志，方便报错时看卡在哪。 */
    private volatile String directTrace = "";

    private final List<Item> items = new ArrayList<Item>();
    private final Map<String, File> localIds = new HashMap<String, File>();
    private final Map<String, Bitmap> covers = new HashMap<String, Bitmap>();

    private EditText qInput;
    private String verFilter = "1.7";
    private String sortMode = "hot";
    private final Map<String, TextView> verChips = new HashMap<String, TextView>();
    private final Map<String, TextView> sortChips = new HashMap<String, TextView>();
    private volatile String relayBaseCache = "";

    static final class Item {
        String id;
        String title = "";
        String preview = "";
        String tags = "";
        long size = -1;
        long updated = -1;
        int subs = -1;
        boolean installed;
        boolean working;
        String note;
        String err;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        w.setStatusBarColor(C_BG);
        w.setNavigationBarColor(C_BG);
        Astra7Ui.intro(this);
        store = new WorkshopStore(this, new WorkshopStore.Sink() {
            public void onChange() { render(); }
            public void onStatus(final String s) {
                ui.post(new Runnable() {
                    public void run() { if (status != null) status.setText(s); }
                });
            }
        });
        buildUi();
        directOn = getSharedPreferences(PREF, MODE_PRIVATE).getBoolean(K_DIRECT, true);
        if (directBtn != null) {
            directBtn.setText(directOn ? "直连：开" : "直连：关");
            directBtn.setTextColor(directOn ? C_OK : C_SUB);
        }
        String px = getSharedPreferences(PREF, MODE_PRIVATE).getString(K_WSPROXY, "");
        if (wsProxyInput != null) wsProxyInput.setText(px);
        WsNet.setProxy(px);
        scanLocal();
        handleDebugIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent it) {
        super.onNewIntent(it);
        setIntent(it);
        handleDebugIntent(it);
    }

    /** 自检入口：adb 拉起主页带 ws_probe / ws_get / ws_proxy 就能无人值守跑一遍并把结果落盘。 */
    private void handleDebugIntent(Intent it) {        if (it == null) return;
        // 自检时允许显式关掉中转前缀（中转挂了会把整条链路拖成 timeout）
        if (it.getBooleanExtra("ws_direct", false)) {
            getSharedPreferences(PREF, MODE_PRIVATE).edit().putString(K_RELAY, "").apply();
            relayBaseCache = "";
            if (relayInput != null) relayInput.setText("");
        }
        String px = it.getStringExtra("ws_proxy");
        if (px != null) {
            if (wsProxyInput != null) wsProxyInput.setText(px);
            applyProxy();
        }
        if (it.getBooleanExtra("ws_probe", false)) {
            writeProbe("probe start · " + WsNet.proxyDesc());
            probeDirect();
            return;
        }
        final String gid = it.getStringExtra("ws_get");
        if (gid != null && gid.trim().length() > 0) {
            final Item x = new Item();
            x.id = gid.trim();
            x.title = "自检条目 " + x.id;
            items.add(x);
            render();
            new Thread(new Runnable() {
                public void run() {
                    boolean ok = fetchOneAny(x, relayBase(), 0);
                    writeProbe("ws_get " + gid + " ok=" + ok + "\n" + directTrace);
                    android.util.Log.i("AstraWs", "ws_get " + gid + " ok=" + ok);
                }
            }, "ws-selfcheck").start();
        }
    }

    private void writeProbe(String s) {
        try {
            File f = new File(ext(), "ws_probe.txt");
            FileOutputStream o = new FileOutputStream(f, false);
            o.write(s.getBytes("UTF-8"));
            o.close();
        } catch (Throwable ignore) {
        }
        android.util.Log.i("AstraWs", s);
    }

    private File ext() {
        File f = getExternalFilesDir(null);
        return f != null ? f : getFilesDir();
    }

    // =====================================================================
    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(18), dp(10), dp(18), dp(10));
        head.setBackground(P5.banner(this));

        Button back = new Button(this);
        back.setText("‹ 返回");
        back.setTextSize(13);
        back.setAllCaps(false);
        back.setTextColor(C_SUB);
        back.setBackgroundColor(0);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        head.addView(back);

        TextView title = new TextView(this);
        title.setText("工坊助手");
        title.setTextColor(P5.WHITE);
        title.setTextSize(21);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD,
                android.graphics.Typeface.BOLD_ITALIC);
        head.addView(title);

        TextView sp = new TextView(this);
        head.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));

        status = new TextView(this);
        status.setTextColor(C_SUB);
        status.setTextSize(12);
        status.setText("本地已装 0 个工坊模组");
        head.addView(status);

        root.addView(head);

        // 横屏窗口只有 354dp 高，键盘一弹就把下面的输入框挤出屏幕；
        // 整页放进一个 ScrollView，聚焦到哪个框就自动滚到哪。
        ScrollView pageSv = new ScrollView(this);
        pageSv.setFillViewport(true);
        LinearLayout.LayoutParams psvlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(pageSv, psvlp);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        pageSv.addView(page);

        TextView hint = new TextView(this);
        hint.setText("搜名字就能出封面和版本标签，认准 1.7 再用。「直下」把模组直接装进 game/Mods（走电脑中转）；没有中转就退回下面粘 id 导出 steamcmd 脚本。");
        hint.setTextColor(C_SUB);
        hint.setTextSize(12);
        hint.setPadding(dp(18), dp(8), dp(18), dp(4));
        page.addView(hint);

        // ---- 搜索条：关键词 + 搜索
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srp.leftMargin = dp(16);
        srp.rightMargin = dp(16);
        srp.topMargin = dp(2);

        qInput = new EditText(this);
        qInput.setHint("搜模组名 / 关键词，留空看热门榜");
        qInput.setHintTextColor(0xFF52647a);
        qInput.setTextColor(C_TEXT);
        qInput.setTextSize(13);
        qInput.setSingleLine(true);
        qInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        qInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent e) {
                boolean enter = e != null && e.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER;
                boolean act = actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                        || actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                        || actionId == android.view.inputmethod.EditorInfo.IME_ACTION_GO;
                if (enter || act) {
                    hideKeyboard();
                    runSearch(v.getText().toString().trim(), sortMode, verFilter);
                    return true;
                }
                return false;
            }
        });
        qInput.setBackground(P5.slant(this, P5.BLACK, P5.LINE, 1.2f, 6));
        searchRow.addView(qInput, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button go = mkBtn("搜索", C_ACCENT, 0xFF04222A);
        go.setTextSize(13);
        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                hideKeyboard();
                runSearch(qInput.getText().toString().trim(), sortMode, verFilter);
            }
        });
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gp.leftMargin = dp(8);
        searchRow.addView(go, gp);
        page.addView(searchRow, srp);

        // ---- 筛选条：热门/最新/评分 + 版本
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(16);
        clp.rightMargin = dp(16);
        clp.topMargin = dp(4);
        chips.addView(chip("热门", "sort", "hot"), chipLp());
        chips.addView(chip("最新", "sort", "new"), chipLp());
        chips.addView(chip("评分", "sort", "top"), chipLp());
        TextView gap = new TextView(this);
        gap.setText("  ");
        gap.setTextSize(11);
        chips.addView(gap);
        chips.addView(chip("1.7", "ver", "1.7"), chipLp());
        chips.addView(chip("1.6", "ver", "1.6"), chipLp());
        chips.addView(chip("1.5", "ver", "1.5"), chipLp());
        chips.addView(chip("全部", "ver", ""), chipLp());
        page.addView(chips, clp);
        restyleChips();

        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.VERTICAL);
        tools.setPadding(0, dp(10), 0, 0);

        TextView toolsHead = new TextView(this);
        toolsHead.setText("手动 / 兜底：粘 id 查、导出 steamcmd 脚本");
        toolsHead.setTextColor(P5.DIM);
        toolsHead.setTextSize(11);
        toolsHead.setPadding(dp(18), dp(6), dp(18), dp(2));
        tools.addView(toolsHead);

        input = new EditText(this);
        input.setHint("https://steamcommunity.com/sharedfiles/filedetails/?id=2009463077");
        input.setHintTextColor(0xFF52647a);
        input.setTextColor(C_TEXT);
        input.setTextSize(13);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(2);
        input.setMaxLines(3);
        input.setBackgroundColor(C_PANEL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.leftMargin = dp(16);
        ilp.rightMargin = dp(16);
        tools.addView(input, ilp);

        proxyInput = new EditText(this);
        proxyInput.setHint("（可选）代理前缀，例如 https://你的代理/?url=");
        proxyInput.setHintTextColor(P5.DIM);
        proxyInput.setTextColor(C_TEXT);
        proxyInput.setTextSize(11);
        proxyInput.setSingleLine(true);
        proxyInput.setBackground(P5.slant(this, P5.BLACK, P5.LINE, 1.2f, 6));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.leftMargin = dp(16);
        plp.rightMargin = dp(16);
        plp.topMargin = dp(4);
        tools.addView(proxyInput, plp);

        LinearLayout relayRow = new LinearLayout(this);
        relayRow.setOrientation(LinearLayout.HORIZONTAL);
        relayRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.leftMargin = dp(16);
        rlp.rightMargin = dp(16);
        rlp.topMargin = dp(4);

        relayInput = new EditText(this);
        relayInput.setHint("中转地址 http://192.168.1.5:8765");
        relayInput.setHintTextColor(P5.DIM);
        relayInput.setTextColor(C_TEXT);
        relayInput.setTextSize(11);
        relayInput.setSingleLine(true);
        relayInput.setBackground(P5.slant(this, P5.BLACK, P5.LINE, 1.2f, 6));
        relayInput.setText(getSharedPreferences(PREF, MODE_PRIVATE).getString(K_RELAY, ""));
        relayRow.addView(relayInput, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        relayTestBtn = mkBtn("测连接", C_PANEL, C_GOLD);
        relayTestBtn.setTextSize(12);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(6);
        relayRow.addView(relayTestBtn, tlp);
        relayTestBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { testRelay(); }
        });

        tools.addView(relayRow, rlp);

        // —— Steam 直连（匿名 CM）：开关 / 代理 / 测通路 / 拉起加速器 ——
        wsProxyInput = new EditText(this);
        wsProxyInput.setHint("（可选）本机代理 127.0.0.1:7890，用于 Steam 直连");
        wsProxyInput.setHintTextColor(P5.DIM);
        wsProxyInput.setTextColor(C_TEXT);
        wsProxyInput.setTextSize(11);
        wsProxyInput.setSingleLine(true);
        wsProxyInput.setBackground(P5.slant(this, P5.BLACK, P5.LINE, 1.2f, 6));
        LinearLayout.LayoutParams wplp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wplp.leftMargin = dp(16);
        wplp.rightMargin = dp(16);
        wplp.topMargin = dp(4);
        tools.addView(wsProxyInput, wplp);

        LinearLayout wsRow = new LinearLayout(this);
        wsRow.setOrientation(LinearLayout.HORIZONTAL);
        wsRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.leftMargin = dp(16);
        wlp.rightMargin = dp(16);
        wlp.topMargin = dp(4);

        directBtn = mkBtn(directOn ? "直连：开" : "直连：关", C_PANEL, directOn ? C_OK : C_SUB);
        directBtn.setTextSize(12);
        directBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleDirect(); }
        });
        wsRow.addView(directBtn, lp(1f));

        wsProbeBtn = mkBtn("测直连", C_PANEL, C_GOLD);
        wsProbeBtn.setTextSize(12);
        wsProbeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { probeDirect(); }
        });
        wsRow.addView(wsProbeBtn, lp(0.9f));

        Button accel = mkBtn("加速器", C_PANEL, C_ACCENT);
        accel.setTextSize(12);
        accel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openAccelerator(); }
        });
        wsRow.addView(accel, lp(0.9f));

        Button px7890 = mkBtn("7890", C_PANEL, C_SUB);
        px7890.setTextSize(12);
        px7890.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (wsProxyInput != null) wsProxyInput.setText("127.0.0.1:7890");
                applyProxy();
                toast("代理已设为 127.0.0.1:7890");
            }
        });
        wsRow.addView(px7890, lp(0.7f));

        tools.addView(wsRow, wlp);

        // —— 镜像源：我们的服务器（frp 穿透）在线就用它，离线自动回直连 ——
        LinearLayout mRow = new LinearLayout(this);
        mRow.setOrientation(LinearLayout.HORIZONTAL);
        mRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.leftMargin = dp(16);
        mlp.rightMargin = dp(16);
        mlp.topMargin = dp(4);

        mirrorInput = new EditText(this);
        mirrorInput.setHint("镜像服务器 " + WsMirror.DEF);
        mirrorInput.setHintTextColor(P5.DIM);
        mirrorInput.setTextColor(C_TEXT);
        mirrorInput.setTextSize(11);
        mirrorInput.setSingleLine(true);
        mirrorInput.setBackground(P5.slant(this, P5.BLACK, P5.LINE, 1.2f, 6));
        mirrorInput.setText(getSharedPreferences(PREF, MODE_PRIVATE).getString(K_MIRROR, ""));
        mRow.addView(mirrorInput, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mirrorBtn = mkBtn("检测镜像", C_PANEL, C_ACCENT);
        mirrorBtn.setTextSize(12);
        LinearLayout.LayoutParams mblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mblp.leftMargin = dp(6);
        mRow.addView(mirrorBtn, mblp);
        mirrorBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { checkMirror(true); }
        });

        tools.addView(mRow, mlp);

        mirrorState = new TextView(this);
        mirrorState.setTextColor(C_SUB);
        mirrorState.setTextSize(11);
        mirrorState.setPadding(dp(18), dp(4), dp(16), 0);
        tools.addView(mirrorState);

        // —— 内置社区工坊下载器（把 top.apricityx.workshop 解包并入本 APK）——
        // 默认走「工坊速装」极简页（粘贴链接/ID 一键装），它的原界面留在极简页兜底。
        Button wsdlBtn = mkBtn("工坊速装（粘贴链接 → 一键进 mods）", C_PANEL, C_ACCENT);
        wsdlBtn.setTextSize(12);
        LinearLayout.LayoutParams wdlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wdlp.leftMargin = dp(16);
        wdlp.rightMargin = dp(16);
        wdlp.topMargin = dp(6);
        wsdlBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    startActivity(new Intent(WorkshopActivity.this, WsQuickActivity.class));
                } catch (Throwable t) {
                    toast("速装页启动失败：" + t);
                    startWsdl();
                }
            }
        });
        tools.addView(wsdlBtn, wdlp);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(16), dp(8), dp(16), dp(4));

        fetchBtn = mkBtn("查询", C_ACCENT, 0xFF04222A);
        fetchBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { onFetch(); }
        });
        bar.addView(fetchBtn, lp(1.2f));

        Button allDl = mkBtn("全部直下", C_PANEL, C_OK);
        allDl.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { downloadAll(); }
        });
        bar.addView(allDl, lp(1.2f));

        Button exp = mkBtn("导出脚本", C_PANEL, C_GOLD);
        exp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { exportScript(); }
        });
        bar.addView(exp, lp(1.1f));

        Button clr = mkBtn("清空", C_PANEL, C_SUB);
        clr.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                items.clear();
                input.setText("");
                render();
            }
        });
        bar.addView(clr, lp(0.7f));

        tools.addView(bar);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.leftMargin = dp(14);
        llp.rightMargin = dp(14);
        llp.topMargin = dp(6);
        page.addView(list, llp);
        page.addView(tools);

        scriptPreview = new TextView(this);
        scriptPreview.setTextColor(C_SUB);
        scriptPreview.setTextSize(11);
        scriptPreview.setTextIsSelectable(true);
        scriptPreview.setPadding(dp(14), dp(14), dp(14), dp(10));
        page.addView(scriptPreview);

        setContentView(root);
        // 打开就报到一次：镜像服务器在线与否直接写在页面上，不用用户点
        ui.postDelayed(new Runnable() {
            public void run() { checkMirror(false); }
        }, 300);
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

    private LinearLayout.LayoutParams lp(float f) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, f);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        return lp;
    }

    // =====================================================================
    private TextView chip(String text, final String kind, final String val) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(5), dp(12), dp(5));
        if ("sort".equals(kind)) sortChips.put(val, t);
        else verChips.put(val, t);
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if ("sort".equals(kind)) sortMode = val;
                else verFilter = val;
                restyleChips();
                String q = qInput == null || qInput.getText() == null ? "" : qInput.getText().toString().trim();
                runSearch(q, sortMode, verFilter);
            }
        });
        return t;
    }

    private LinearLayout.LayoutParams chipLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        return lp;
    }

    private void restyleChips() {
        for (Map.Entry<String, TextView> e : sortChips.entrySet()) {
            boolean on = e.getKey().equals(sortMode);
            e.getValue().setTextColor(on ? P5.WHITE : C_SUB);
            e.getValue().setBackground(P5.slant(this, on ? P5.RED : P5.BLACK,
                    on ? 0 : P5.LINE, 1.2f, 6));
        }
        for (Map.Entry<String, TextView> e : verChips.entrySet()) {
            boolean on = e.getKey().equals(verFilter);
            e.getValue().setTextColor(on ? 0xFF04222A : C_SUB);
            e.getValue().setBackground(P5.slant(this, on ? C_OK : P5.BLACK,
                    on ? 0 : P5.LINE, 1.2f, 6));
        }
    }

    private void hideKeyboard() {
        try {
            android.view.inputmethod.InputMethodManager im =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (im != null && getCurrentFocus() != null)
                im.hideSoftInputFromWindow(getCurrentFocus().getWindowToken(), 0);
        } catch (Throwable ignore) { }
    }

    // =====================================================================
    private void runSearch(String q, String sort, String ver) {
        final String base = relayBase();
        if (base.length() == 0) { toast("先填中转地址（搜索和封面都走电脑中转）"); return; }
        relayBaseCache = base;
        final String fq = q == null ? "" : q, fs = sort, fv = ver;
        status.setText(fq.length() == 0 ? "拉热门榜…" : "搜索「" + fq + "」…");
        new Thread(new Runnable() {
            public void run() {
                String url;
                try {
                    url = base + "/search?appid=294100&sort=" + fs + "&p=1&q="
                            + URLEncoder.encode(fq, "UTF-8")
                            + (fv.length() == 0 ? "" : "&ver=" + URLEncoder.encode(fv, "UTF-8"));
                } catch (Throwable t) {
                    url = base + "/search?appid=294100&sort=" + fs;
                }
                String resp = httpText(url, 45000);
                final String nerr = wsErr;
                if (resp == null) {
                    ui.post(new Runnable() {
                        public void run() {
                            status.setText("搜索失败：" + (nerr == null ? "中转没响应" : nerr));
                        }
                    });
                    return;
                }
                List<Item> got = new ArrayList<Item>();
                String perr = null;
                String qused = "";
                try {
                    JSONObject o = new JSONObject(resp);
                    if (!o.optBoolean("ok")) {
                        perr = o.optString("err", "中转报错");
                    } else {
                        JSONArray qs = o.optJSONArray("queries");
                        if (qs != null && qs.length() > 0) {
                            StringBuilder qb = new StringBuilder();
                            for (int k = 0; k < qs.length(); k++) {
                                String v = qs.optString(k);
                                if (v == null || v.length() == 0) continue;
                                if (qb.length() > 0) qb.append("/");
                                qb.append(v);
                            }
                            qused = qb.toString();
                        }
                        JSONArray arr = o.optJSONArray("items");
                        if (arr != null) for (int i = 0; i < arr.length(); i++) {
                            JSONObject j = arr.optJSONObject(i);
                            if (j == null) continue;
                            Item it = new Item();
                            it.id = j.optString("id");
                            it.title = j.optString("title");
                            it.preview = j.optString("preview");
                            it.size = j.optLong("size", -1);
                            it.updated = j.optLong("updated", -1);
                            it.subs = j.optInt("subs", -1);
                            JSONArray tg = j.optJSONArray("tags");
                            StringBuilder sb = new StringBuilder();
                            if (tg != null) for (int k = 0; k < tg.length(); k++) {
                                String v = tg.optString(k);
                                if (v == null || v.length() == 0 || "Mod".equals(v)) continue;
                                if (sb.length() > 0) sb.append("  ");
                                sb.append(v);
                            }
                            it.tags = sb.toString();
                            it.installed = localIds.containsKey(it.id);
                            got.add(it);
                        }
                    }
                } catch (Throwable t) {
                    perr = "返回解析失败：" + t.getMessage();
                }
                final List<Item> res = got;
                final String e2 = perr;
                final String fqUsed = qused;
                ui.post(new Runnable() {
                    public void run() {
                        if (e2 != null) { status.setText("搜索失败：" + e2); return; }
                        items.clear();
                        items.addAll(res);
                        render();
                        int miss = 0;
                        for (Item it : res) if (!it.installed) miss++;
                        if (res.size() == 0 && fq.length() > 0) {
                            status.setText("「" + fq + "」没搜到 · 换英文名试试，"
                                    + "或在电脑 alias.json 里加中文别名");
                            return;
                        }
                        status.setText((fq.length() == 0 ? "热门 " : "「" + fq + "」")
                                + res.size() + " 条 · 缺 " + miss
                                + (fqUsed.length() > 0 && fq.length() > 0 ? " · 同搜 " + fqUsed : ""));
                    }
                });
            }
        }, "ws-search").start();
    }

    private void loadCover(final ImageView iv, final String preview) {
        if (preview == null || preview.length() == 0) return;
        Bitmap b = covers.get(preview);
        if (b != null) { iv.setImageBitmap(b); return; }
        final String base = relayBaseCache.length() > 0 ? relayBaseCache : relayBase();
        if (base.length() == 0) return;
        new Thread(new Runnable() {
            public void run() {
                Bitmap bm = null;
                try {
                    File f = coverFile(preview);
                    if (!(f.isFile() && f.length() > 0)) {
                        String u = base + "/thumb?u=" + URLEncoder.encode(preview, "UTF-8");
                        if (httpTo(u, f) <= 0) return;
                    }
                    BitmapFactory.Options op = new BitmapFactory.Options();
                    op.inSampleSize = 2;
                    bm = BitmapFactory.decodeFile(f.getAbsolutePath(), op);
                } catch (Throwable t) {
                    bm = null;
                }
                final Bitmap fb = bm;
                if (fb == null) return;
                ui.post(new Runnable() {
                    public void run() {
                        covers.put(preview, fb);
                        iv.setImageBitmap(fb);
                    }
                });
            }
        }, "ws-thumb").start();
    }

    private File coverFile(String preview) {
        File d = new File(getCacheDir(), "astra_ws_covers");
        if (!d.isDirectory()) d.mkdirs();
        return new File(d, Integer.toHexString(preview.hashCode()) + ".img");
    }

    // =====================================================================
    private void scanLocal() {
        new Thread(new Runnable() {
            public void run() {
                File mods = new File(ext(), "game/Mods");
                File[] ds = mods.listFiles();
                int n = 0;
                if (ds != null) for (File d : ds) {
                    if (!d.isDirectory()) continue;
                    String id = readPublishedId(d);
                    if (id == null && d.getName().matches("\\d{6,}")) id = d.getName();
                    if (id != null) {
                        localIds.put(id, d);
                        n++;
                    }
                }
                final int cnt = n;
                ui.post(new Runnable() {
                    public void run() {
                        status.setText("本地已装 " + cnt + " 个工坊模组");
                        String saved = relayInput == null || relayInput.getText() == null
                                ? "" : relayInput.getText().toString().trim();
                        if (saved.length() > 0) runSearch("", sortMode, verFilter);
                    }
                });
            }
        }, "ws-local").start();
    }

    private String readPublishedId(File modDir) {
        File f = new File(modDir, "About/PublishedFileId.txt");
        if (!f.isFile()) return null;
        try {
            java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r");
            byte[] b = new byte[(int) Math.min(64, raf.length())];
            raf.readFully(b);
            raf.close();
            String s = new String(b, "UTF-8").trim();
            return s.matches("\\d{6,}") ? s : null;
        } catch (Throwable t) { return null; }
    }

    // =====================================================================
    private void onFetch() {
        final LinkedHashSet<String> ids = parseIds(input.getText().toString());
        if (ids.isEmpty()) { toast("没找到 id，粘链接或数字都行"); return; }
        items.clear();
        for (String id : ids) {
            Item it = new Item();
            it.id = id;
            it.installed = localIds.containsKey(id);
            items.add(it);
        }
        render();
        fetchBtn.setEnabled(false);
        status.setText("查询中… 0/" + items.size());

        new Thread(new Runnable() {
            public void run() {
                int done = 0;
                for (Item it : items) {
                    fetchOne(it);
                    done++;
                    final int d = done;
                    ui.post(new Runnable() {
                        public void run() {
                            status.setText("查询中… " + d + "/" + items.size());
                            render();
                        }
                    });
                }
                ui.post(new Runnable() {
                    public void run() {
                        fetchBtn.setEnabled(true);
                        int miss = 0;
                        for (Item it : items) if (!it.installed) miss++;
                        status.setText("共 " + items.size() + " 个 · 缺失 " + miss);
                    }
                });
            }
        }, "ws-fetch").start();
    }

    private void fetchOne(Item it) {
        List<String> apiUrls = new ArrayList<String>();
        List<String> pageUrls = new ArrayList<String>();
        String api = "https://api.steampowered.com/ISteamRemoteStorage/GetPublishedFileDetails/v1/";
        String page = "https://steamcommunity.com/sharedfiles/filedetails/?id=" + it.id;
        apiUrls.add(api);
        pageUrls.add(page);
        String px = proxyInput == null ? "" : proxyInput.getText().toString().trim();
        if (px.length() > 0) {
            apiUrls.add(viaProxy(px, api));
            pageUrls.add(viaProxy(px, page));
        }

        // 1) 官方 API
        String body = "itemcount=1&publishedfileids%5B0%5D=" + it.id;
        for (String u : apiUrls) {
            String resp = post(u, body, 9000);
            if (resp == null) continue;
            String t = pick(resp, "\"title\"\\s*:\\s*\"(.*?)\"");
            if (t == null) continue;
            it.title = unescape(t);
            String sz = pick(resp, "\"file_size\"\\s*:\\s*\"?(\\d+)");
            if (sz != null) it.size = Long.parseLong(sz);
            String up = pick(resp, "\"time_updated\"\\s*:\\s*\"?(\\d+)");
            if (up != null) it.updated = Long.parseLong(up);
            return;
        }

        // 2) 工坊页面
        for (String u : pageUrls) {
            String html = get(u, 9000);
            if (html == null) continue;
            String t = pick(html, "<div class=\"workshopItemTitle\">(.*?)</div>");
            if (t == null) t = pick(html, "<meta property=\"og:title\" content=\"(.*?)\"");
            if (t == null) continue;
            it.title = unescape(t).trim();
            Matcher m = Pattern.compile("([\\d.]+)\\s*(MB|GB|KB)").matcher(html);
            if (m.find()) {
                double v = Double.parseDouble(m.group(1));
                String u2 = m.group(2);
                if (u2.equals("GB")) v *= 1024;
                else if (u2.equals("KB")) v /= 1024;
                it.size = (long) (v * 1024 * 1024);
            }
            return;
        }

        it.err = "指标取不到（Steam 域名在当前网络不可达）；不影响比对与导出";
    }

    private String viaProxy(String prefix, String url) {
        try {
            String enc = URLEncoder.encode(url, "UTF-8");
            return prefix + enc;
        } catch (Throwable t) {
            return prefix + url;
        }
    }

    private String post(String url, String body, int timeout) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(timeout);
            c.setReadTimeout(timeout);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            byte[] b = body.getBytes("UTF-8");
            c.setFixedLengthStreamingMode(b.length);
            OutputStream out = c.getOutputStream();
            out.write(b);
            out.flush();
            out.close();
            if (c.getResponseCode() != 200) return null;
            return readAll(c.getInputStream());
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private String get(String url, int timeout) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(timeout);
            c.setReadTimeout(timeout);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)");
            if (c.getResponseCode() != 200) return null;
            return readAll(c.getInputStream());
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return new String(bo.toByteArray(), "UTF-8");
    }

    private String pick(String s, String re) {
        Matcher m = Pattern.compile(re, Pattern.DOTALL).matcher(s);
        return m.find() ? m.group(1) : null;
    }

    private String unescape(String s) {
        return s.replace("\\\"", "\"").replace("\\/", "/")
                .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'");
    }

    // =====================================================================
    private LinkedHashSet<String> parseIds(String raw) {
        LinkedHashSet<String> set = new LinkedHashSet<String>();
        Matcher m = Pattern.compile("(?:[?&]id=|/)(\\d{6,})").matcher(raw);
        while (m.find()) set.add(m.group(1));
        Matcher m2 = Pattern.compile("^\\s*(\\d{6,})\\s*$", Pattern.MULTILINE).matcher(raw);
        while (m2.find()) set.add(m2.group(1));
        return set;
    }

    private void render() {
        ui.post(new Runnable() {
            public void run() {
                list.removeAllViews();
                if (items.isEmpty()) return;
                for (Item it : items) {
                    LinearLayout row = new LinearLayout(WorkshopActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(10), dp(8), dp(10), dp(8));

                    ImageView cover = new ImageView(WorkshopActivity.this);
                    cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    cover.setBackgroundColor(0xFF101a24);
                    LinearLayout.LayoutParams cvp = new LinearLayout.LayoutParams(dp(58), dp(58));
                    cvp.rightMargin = dp(10);
                    row.addView(cover, cvp);
                    if (it.preview != null && it.preview.length() > 0) loadCover(cover, it.preview);

                    TextView tag = new TextView(WorkshopActivity.this);
                    tag.setText(it.installed ? "已装" : "缺");
                    tag.setTextSize(11);
                    tag.setTextColor(it.installed ? C_OK : C_BAD);
                    tag.setWidth(dp(34));
                    row.addView(tag);

                    LinearLayout txt = new LinearLayout(WorkshopActivity.this);
                    txt.setOrientation(LinearLayout.VERTICAL);
                    TextView name = new TextView(WorkshopActivity.this);
                    name.setText(it.title.length() > 0 ? it.title : ("id " + it.id));
                    name.setTextColor(C_TEXT);
                    name.setTextSize(14);
                    name.setMaxLines(1);
                    name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    txt.addView(name);

                    TextView sub = new TextView(WorkshopActivity.this);
                    StringBuilder s = new StringBuilder();
                    if (it.subs > 0) s.append(fmtSubs(it.subs)).append(" 订阅  ·  ");
                    if (it.size > 0) s.append(fmtSize(it.size)).append("  ·  ");
                    if (it.tags != null && it.tags.length() > 0) s.append(it.tags).append("  ·  ");
                    s.append(it.id);
                    if (it.updated > 0) s.append("  ·  ").append(new SimpleDateFormat("yyyy-MM-dd", Locale.US)
                            .format(new Date(it.updated * 1000)));
                    if (it.note != null) s.append("  ·  ").append(it.note);
                    if (it.err != null) s.append("  ·  ").append(it.err);
                    sub.setText(s.toString());
                    sub.setTextColor(C_SUB);
                    sub.setTextSize(11);
                    sub.setMaxLines(2);
                    txt.addView(sub);
                    row.addView(txt, new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    if (!it.installed) {
                        Button one = mkBtn(it.working ? "…" : "直下", C_PANEL, C_OK);
                        one.setTextSize(12);
                        one.setEnabled(!it.working);
                        final Item target = it;
                        one.setOnClickListener(new View.OnClickListener() {
                            public void onClick(View v) { relayOne(target); }
                        });
                        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                                dp(64), ViewGroup.LayoutParams.WRAP_CONTENT);
                        olp.leftMargin = dp(6);
                        row.addView(one, olp);
                    }

                    list.addView(row);

                    View line = new View(WorkshopActivity.this);
                    line.setBackgroundColor(0xFF18232e);
                    list.addView(line, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
                }
            }
        });
    }

    // ================================================================= 中转直下
    private volatile String wsErr = null;

    private String relayBase() {
        String v = relayInput == null ? "" : relayInput.getText().toString().trim();
        if (v.length() == 0) return "";
        if (!v.startsWith("http://") && !v.startsWith("https://")) v = "http://" + v;
        while (v.endsWith("/")) v = v.substring(0, v.length() - 1);
        getSharedPreferences(PREF, MODE_PRIVATE).edit().putString(K_RELAY, v).apply();
        relayBaseCache = v;
        return v;
    }

    /** 内置社区工坊下载器（解包并入的 top.apricityx.workshop）的包名。 */
    static final String WSDL_PKG = "top.apricityx.workshop";
    private static volatile boolean wsdlInited = false;

    /** 内置下载器靠自己的 Application 初始化下载目录与网络客户端，进程里必须替它跑一次。 */
    static void initWsdlApp(android.content.Context ctx) {
        wsdlInited = WsdlHost.init(ctx);
    }

    private void startWsdl() {
        try {
            WsdlHost.open(this);
        } catch (Throwable t) {
            toast("内置下载器启动失败：" + t);
        }
    }

    /** 回到工坊页就收一次货：下载器下完的 zip → game/Mods + 排序启用。 */
    @Override
    protected void onResume() {
        super.onResume();
        try {
            WsIntake.sweepAsync(this, new Runnable() {
                public void run() {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            int n = WsIntake.lastInstalled;
                            if (n > 0) toast("下载器新下的 " + n + " 个模组已进 game/Mods 并启用排序");
                            try { scanLocal(); } catch (Throwable ignore) { }
                        }
                    });
                }
            });
        } catch (Throwable ignore) {
        }
    }

    /** 检测镜像服务器（我们自己的中转）是否在线，结果同时喂给 WsMirror。 */
    private void checkMirror(final boolean toastIt) {
        String v = mirrorInput == null ? "" : mirrorInput.getText().toString().trim();
        if (v.length() == 0) v = WsMirror.DEF;
        final String base = WsMirror.norm(v);
        WsMirror.base = base;
        getSharedPreferences(PREF, MODE_PRIVATE).edit().putString(K_MIRROR, base).apply();
        if (mirrorState != null) {
            mirrorState.setTextColor(C_SUB);
            mirrorState.setText("镜像源 " + base + " 检测中…");
        }
        if (mirrorBtn != null) mirrorBtn.setEnabled(false);
        new Thread(new Runnable() {
            public void run() {
                final int ms = WsMirror.ping();
                ui.post(new Runnable() {
                    public void run() {
                        if (mirrorBtn != null) mirrorBtn.setEnabled(true);
                        if (mirrorState != null) {
                            if (ms > 0) {
                                mirrorState.setTextColor(C_OK);
                                mirrorState.setText("镜像源 服务器在线 " + ms + "ms · 工坊下载走服务器加速（" + base + "）");
                            } else if (ms == -2) {
                                mirrorState.setTextColor(C_GOLD);
                                mirrorState.setText("镜像源 服务器在线，但还没有镜像接口（服务器需要更新 relay）");
                            } else {
                                mirrorState.setTextColor(P5.GOLD);
                                mirrorState.setText("镜像源 服务器离线 · 下载自动回退直连（" + WsMirror.note + "）");
                            }
                        }
                        if (toastIt) {
                            toast(ms > 0 ? "镜像源在线 " + ms + "ms"
                                    : (ms == -2 ? "服务器在线但无镜像接口" : "镜像源离线"));
                        }
                    }
                });
            }
        }, "ws-mirror-ping").start();
    }

    private void testRelay() {        final String base = relayBase();
        if (base.length() == 0) { toast("先填中转地址，例如 http://192.168.1.5:8765"); return; }
        relayTestBtn.setEnabled(false);
        status.setText("测连接 " + base + " …");
        new Thread(new Runnable() {
            public void run() {
                long t0 = System.currentTimeMillis();
                String r = httpText(base + "/ping", 6000);
                final String err = wsErr;
                final long ms = System.currentTimeMillis() - t0;
                final boolean ok = r != null && r.contains("astra_relay");
                ui.post(new Runnable() {
                    public void run() {
                        relayTestBtn.setEnabled(true);
                        if (ok) {
                            status.setText("中转可用 · " + ms + "ms · " + base);
                            toast("中转通了");
                        } else {
                            status.setText("中转连不上："
                                    + (err == null ? "无响应（同一 WiFi？防火墙？）" : err));
                            toast("连不上中转");
                        }
                    }
                });
            }
        }, "ws-ping").start();
    }

    private void downloadAll() {
        List<Item> miss = new ArrayList<Item>();
        for (Item it : items) if (!it.installed) miss.add(it);
        if (miss.isEmpty()) { toast("没有缺失的"); return; }
        final String base = relayBase();
        if (base.length() == 0) { toast("先填中转地址（电脑跑 relay 脚本）"); return; }
        new Thread(new Runnable() {
            public void run() {
                int okN = 0, bad = 0;
                List<Item> todo = new ArrayList<Item>();
                for (Item it : items) if (!it.installed) todo.add(it);
                for (Item it : todo) {
                    if (fetchOneAny(it, base, 0)) okN++; else bad++;
                }
                final int a = okN, b = bad;
                ui.post(new Runnable() {
                    public void run() {
                        scanLocal();
                        status.setText("直下完成 · 成功 " + a + " · 失败 " + b);
                    }
                });
            }
        }, "ws-all").start();
    }

    private void relayOne(final Item it) {
        if (it.working) return;
        final String base = relayBase();
        if (base.length() == 0) { toast("先在下面填中转地址（电脑跑 relay）"); return; }
        new Thread(new Runnable() {
            public void run() {
                boolean ok = fetchOneAny(it, base, 0);
                final boolean fok = ok;
                ui.post(new Runnable() {
                    public void run() {
                        scanLocal();
                        if (fok) toast("已装进 game/Mods");
                    }
                });
            }
        }, "ws-one").start();
    }

    /** 走中转拉一条工坊条目并装进 game/Mods，返回是否成功。 */
    private boolean fetchOneViaRelay(final Item it, final String base) {
        return fetchOneViaRelay(it, base, 0);
    }

    // =====================================================================
    // Steam 直连：匿名 CM 直拉工坊内容，失败自动降级到中转
    // =====================================================================

    private void toggleDirect() {
        directOn = !directOn;
        getSharedPreferences(PREF, MODE_PRIVATE).edit().putBoolean(K_DIRECT, directOn).apply();
        if (directBtn != null) {
            directBtn.setText(directOn ? "直连：开" : "直连：关");
            directBtn.setTextColor(directOn ? C_OK : C_SUB);
        }
        toast(directOn ? "工坊下载优先走手机直连，失败自动转中转" : "已切回只走电脑中转");
    }

    /** 把输入框里的代理写进网络层并持久化。 */
    private void applyProxy() {
        String v = wsProxyInput == null ? "" : wsProxyInput.getText().toString().trim();
        String bad = WsNet.setProxy(v);
        if (bad != null) {
            toast(bad);
            return;
        }
        getSharedPreferences(PREF, MODE_PRIVATE).edit().putString(K_WSPROXY, v).apply();
    }

    /** 测直连：WebAPI 与匿名 CM 两条链路，结果写状态栏和日志区。 */
    private void probeDirect() {
        applyProxy();
        final String s0 = "测直连中（" + WsNet.proxyDesc() + "）…";
        ui.post(new Runnable() {
            public void run() { status.setText(s0); }
        });
        new Thread(new Runnable() {
            public void run() {
                final String rep;
                try {
                    rep = WsDirect.probe(new WsDirect.Sink() {
                        public void log(String line) {
                            directTrace = trim(directTrace + line + "\n");
                        }

                        public void progress(long done, long total) {
                        }
                    });
                } catch (Throwable t) {
                    showLog("测直连异常：" + t + "\n" + directTrace);
                    return;
                }
                directTrace = rep;
                writeProbe(rep);
                showLog(rep);
            }
        }, "ws-probe").start();
    }

    /** 拉起手机上的加速器（Clash Meta / UU / v2rayNG 等），拉起后用户自己点加速。 */
    private void openAccelerator() {
        String[][] cands = new String[][]{
                {"com.github.metacubex.clash.meta", "Clash Meta"},
                {"com.github.kr328.clash", "Clash"},
                {"com.netease.uu", "网易UU加速器"},
                {"com.netease.uuremote", "UU远程"},
                {"com.v2ray.ang", "v2rayNG"},
                {"io.nekohasekai.sfa", "SagerNet"},
                {"com.hiddenproxy", "HiddenProxy"},
                {"com.tencent.tmgp.sgame", ""}
        };
        Intent best = null;
        String name = null;
        for (String[] c : cands) {
            if (c[0].length() == 0) continue;
            Intent i = getPackageManager().getLaunchIntentForPackage(c[0]);
            if (i != null) {
                best = i;
                name = c[1];
                break;
            }
        }
        if (best == null) {
            toast("没找到已装的加速器，装 Clash Meta 或 v2rayNG 后代理填 127.0.0.1:7890");
            return;
        }
        try {
            startActivity(best);
            toast("已拉起 " + name + "，开加速后回来点「测直连」");
        } catch (Throwable t) {
            toast("拉起失败：" + t.getMessage());
        }
    }

    private void showLog(final String s) {
        ui.post(new Runnable() {
            public void run() {
                if (status != null) status.setText(s.split("\n")[0]);
                if (scriptPreview != null) scriptPreview.setText(s);
            }
        });
    }

    private static String trim(String s) {
        return s.length() > 4000 ? s.substring(s.length() - 4000) : s;
    }

    /** 统一入口：直连优先，失败或关闭时降级到中转。 */
    private boolean fetchOneAny(final Item it, final String base, final int depth) {
        if (directOn) {
            it.working = true;
            setNote(it, "直连：" + WsNet.proxyDesc());
            directTrace = "";
            File work = new File(getCacheDir(), "astra_ws");
            if (!work.isDirectory()) work.mkdirs();
            File cache = new File(getCacheDir(), "astra_ws_chunks");
            if (!cache.isDirectory()) cache.mkdirs();
            WsDirect.Result r;
            try {
                r = WsDirect.fetch(it.id, work, cache, new WsDirect.Sink() {
                    public void log(String line) {
                        directTrace = trim(directTrace + line + "\n");
                        final String head = line;
                        ui.post(new Runnable() {
                            public void run() {
                                if (status != null) status.setText(head);
                            }
                        });
                    }

                    public void progress(long done, long total) {
                        if (total <= 0) return;
                        final String s = "直连下载 " + (done * 100 / total) + "%（"
                                + fmtSize(done) + " / " + fmtSize(total) + "）";
                        ui.post(new Runnable() {
                            public void run() {
                                if (status != null) status.setText(s);
                            }
                        });
                    }
                });
            } catch (Throwable t) {
                r = new WsDirect.Result();
                r.msg = "直连异常：" + t;
            }
            if (r.ok && r.zip != null && r.zip.isFile()) {
                boolean ok = installZip(it, r.zip, r.route, base, depth);
                r.zip.delete();
                if (ok) return true;
            }
            setNote(it, "直连失败→转中转：" + r.msg);
            ui.post(new Runnable() {
                public void run() {
                    if (status != null) status.setText("直连失败→转中转（" + it.id + "）");
                }
            });
        }
        if (base == null || base.length() == 0) {
            setNote(it, "直连没成，也没填中转地址");
            return fail(it);
        }
        return fetchOneViaRelay(it, base, depth);
    }

    /** 把一个 zip 装进 game/Mods，并补前置、落位。 */
    private boolean installZip(final Item it, File zip, String route, String base, int depth) {
        setNote(it, "解压安装（" + route + "）…");
        WorkshopStore.Item w = new WorkshopStore.Item();
        w.id = it.id;
        w.title = it.title;
        String msg = store.install(zip, w);
        if (msg != null) {
            setNote(it, "安装失败：" + msg);
            return fail(it);
        }
        it.installed = true;
        it.working = false;
        it.note = "已装 " + fmtSize(zip.length()) + " · " + route;
        it.err = null;
        ui.post(new Runnable() {
            public void run() {
                render();
            }
        });
        installDeps(it.id, store.pkgOfWorkshopId(it.id), base, depth);
        AutoOrder.place(WorkshopActivity.this, store.pkgOfWorkshopId(it.id), null);
        return true;
    }

    /** depth：前置递归深度，0 = 用户点的，1~2 = 自动补的前置。 */
    private boolean fetchOneViaRelay(final Item it, final String base, final int depth) {
        it.working = true;
        setNote(it, "排队…");
        ui.post(new Runnable() { public void run() { render(); } });
        try {
            String resp = httpText(base + "/fetch?appid=294100&id=" + it.id, 900000);
            if (resp == null) {
                String why = wsErr;
                setNote(it, "中转没响应" + (why == null ? "（脚本没跑/不同网段）" : "：" + why));
                return fail(it);
            }
            if (!resp.contains("\"ok\": true") && !resp.contains("\"ok\":true")) {
                String e = pick(resp, "\"err\"\\s*:\\s*\"(.*?)\"");
                setNote(it, "中转拒绝：" + (e == null ? "未知" : unescape(e)));
                return fail(it);
            }
            final String path = pick(resp, "\"url\"\\s*:\\s*\"(.*?)\"");
            if (path == null) { setNote(it, "中转没给下载地址"); return fail(it); }
            setNote(it, "拉包…");
            ui.post(new Runnable() { public void run() { render(); } });

            File dir = new File(getCacheDir(), "astra_ws");
            if (!dir.isDirectory()) dir.mkdirs();
            File zip = new File(dir, "relay_" + it.id + ".zip");
            if (zip.exists()) zip.delete();
            long got = httpTo(base + path, zip);
            if (got <= 0) { setNote(it, "包没下下来" + (wsErr == null ? "" : "：" + wsErr)); return fail(it); }
            setNote(it, "解压安装 " + fmtSize(got) + "…");
            ui.post(new Runnable() { public void run() { render(); } });

            WorkshopStore.Item w = new WorkshopStore.Item();
            w.id = it.id;
            w.title = it.title;
            String msg = store.install(zip, w);
            zip.delete();
            if (msg != null) {
                setNote(it, "安装失败：" + msg);
                return fail(it);
            }
            it.installed = true;
            it.working = false;
            it.note = "已装 " + fmtSize(got);
            it.err = null;
            ui.post(new Runnable() { public void run() { render(); } });

            // 前置连带：工坊「必需物品」里没装的一起装进来
            installDeps(it.id, store.pkgOfWorkshopId(it.id), base, depth);
            // 自动落位：按 loadAfter / 依赖 / 库层级排到该去的位置（不是无脑追加末尾）
            AutoOrder.place(WorkshopActivity.this, store.pkgOfWorkshopId(it.id), null);
            return true;
        } catch (Throwable t) {
            setNote(it, "失败：" + t.getMessage());
            return fail(it);
        }
    }

    /** 拉 /deps，把缺的前置逐个装进来；装完的前置排在依赖它的模组前面。 */
    private void installDeps(String id, String parentPkg, String base, int depth) {
        if (depth > 2) return;
        List<String[]> deps = new ArrayList<String[]>();
        try {
            String resp = httpText(base + "/deps?appid=294100&id=" + id, 30000);
            if (resp == null) return;
            JSONObject o = new JSONObject(resp);
            JSONArray arr = o.optJSONArray("deps");
            if (arr != null) for (int i = 0; i < arr.length(); i++) {
                JSONObject j = arr.optJSONObject(i);
                if (j == null) continue;
                String did = j.optString("id");
                if (did == null || did.length() == 0) continue;
                deps.add(new String[]{did, j.optString("title")});
            }
        } catch (Throwable t) {
            ui.post(new Runnable() {
                public void run() { status.setText("查前置失败（不影响本体）"); }
            });
        }
        for (String[] d : deps) {
            final String did = d[0];
            String dtitle = d[1] == null ? "" : d[1];
            String label = dtitle.length() == 0 ? did : dtitle;
            if (store.isInstalled(did) || localIds.containsKey(did)) {
                final String s = "前置已在整合包：" + label;
                ui.post(new Runnable() { public void run() { status.setText(s); } });
                continue;
            }
            final String s2 = "补装前置 " + label + "…";
            ui.post(new Runnable() { public void run() { status.setText(s2); } });
            Item child = new Item();
            child.id = did;
            child.title = dtitle;
            boolean ok = fetchOneAny(child, base, depth + 1);
            if (!ok) {
                final String s3 = "前置没装上：" + label;
                ui.post(new Runnable() { public void run() { status.setText(s3); } });
                continue;
            }
            if (parentPkg != null) AutoOrder.place(WorkshopActivity.this, store.pkgOfWorkshopId(did), parentPkg);
        }
        if (!deps.isEmpty()) {
            final String s4 = "本体 + 前置已就绪 · 已写入排序并自动落位";
            ui.post(new Runnable() { public void run() { status.setText(s4); } });
        }
    }

    private boolean fail(Item it) {
        it.working = false;
        it.err = null;
        ui.post(new Runnable() { public void run() { render(); } });
        return false;
    }

    private void setNote(Item it, String n) {
        it.note = n;
        final String id = it.id, msg = n;
        ui.post(new Runnable() {
            public void run() {
                if (status != null) status.setText(id + " · " + msg);
            }
        });
    }

    private String httpText(String url, int timeout) {
        HttpURLConnection c = null;
        wsErr = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(timeout);
            c.setRequestProperty("User-Agent", "Astra/11.4");
            int code = c.getResponseCode();
            if (code != 200) {
                String body = "";
                try { if (c.getErrorStream() != null) body = readAll(c.getErrorStream()); } catch (Throwable ig) { }
                wsErr = "HTTP " + code + (body == null || body.length() == 0 ? "" : " " + body);
                return null;
            }
            return readAll(c.getInputStream());
        } catch (Throwable t) {
            wsErr = t.getClass().getSimpleName() + ": " + t.getMessage();
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private long httpTo(String url, File dst) {
        HttpURLConnection c = null;
        InputStream in = null;
        OutputStream out = null;
        wsErr = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(600000);
            c.setRequestProperty("User-Agent", "Astra/11.4");
            int code = c.getResponseCode();
            if (code != 200) { wsErr = "HTTP " + code; return -1; }
            in = c.getInputStream();
            out = new FileOutputStream(dst);
            byte[] buf = new byte[64 * 1024];
            long got = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                got += n;
            }
            out.flush();
            return got;
        } catch (Throwable t) {
            wsErr = t.getClass().getSimpleName() + ": " + t.getMessage();
            return -1;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignore) { }
            try { if (out != null) out.close(); } catch (Throwable ignore) { }
            if (c != null) c.disconnect();
        }
    }

    private void exportScript() {
        if (items.isEmpty()) { toast("先查询"); return; }
        List<Item> miss = new ArrayList<Item>();
        for (Item it : items) if (!it.installed) miss.add(it);
        if (miss.isEmpty()) { toast("没有缺失，都是已装的"); return; }

        StringBuilder sb = new StringBuilder();
        sb.append("@echo off\r\n");
        sb.append("rem Astra 7.3 工坊补包 · 生成于 ")
                .append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date()))
                .append("\r\n");
        sb.append("rem 用法：把 steamcmd.exe 放在同目录，双击本文件；下完去 ")
                .append("Steam\\steamapps\\workshop\\content\\294100 取目录\r\n");
        sb.append("set STEAMCMD=steamcmd.exe\r\n");
        sb.append("%STEAMCMD% +force_install_dir ./steamcmd +login anonymous\r\n");
        for (Item it : miss) {
            sb.append("%STEAMCMD% +login anonymous +workshop_download_item 294100 ")
                    .append(it.id).append(" validate +quit\r\n");
        }
        sb.append("pause\r\n");

        StringBuilder txt = new StringBuilder();
        txt.append("# 缺 ").append(miss.size()).append(" 个工坊模组\n");
        for (Item it : miss) {
            txt.append(it.id).append("\t").append(it.title).append("\n");
        }

        String ts = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date());
        File outDir = new File("/sdcard/Download");
        if (!outDir.isDirectory()) outDir = ext();
        File bat = new File(outDir, "工坊补包_" + ts + ".bat");
        File lst = new File(outDir, "工坊缺失_" + ts + ".txt");
        try {
            write(bat, sb.toString().getBytes("GBK"));
            write(lst, txt.toString().getBytes("UTF-8"));
            String s = "$ steamcmd 脚本\n" + sb.toString();
            scriptPreview.setText(s.length() > 4000 ? s.substring(0, 4000) : s);
            toast("已导出到 " + outDir.getAbsolutePath());
            status.setText("已导出 " + bat.getName());
        } catch (Throwable t) {
            toast("写文件失败：" + t.getMessage());
        }
    }

    private void write(File f, byte[] b) throws Exception {
        FileOutputStream o = new FileOutputStream(f);
        o.write(b);
        o.flush();
        o.close();
    }

    private String fmtSize(long b) {
        if (b >= 1024L * 1024 * 1024) return String.format(Locale.US, "%.2f GB", b / 1073741824.0);
        if (b >= 1024 * 1024) return String.format(Locale.US, "%.1f MB", b / 1048576.0);
        return (b / 1024) + " KB";
    }

    private String fmtSubs(int n) {
        if (n >= 1000000) return String.format(Locale.US, "%.1fm", n / 1000000.0);
        if (n >= 1000) return String.format(Locale.US, "%.1fk", n / 1000.0);
        return String.valueOf(n);
    }

    private void toast(final String s) {
        ui.post(new Runnable() {
            public void run() {
                try { Toast.makeText(WorkshopActivity.this, s, Toast.LENGTH_SHORT).show(); }
                catch (Throwable ignore) { }
            }
        });
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
