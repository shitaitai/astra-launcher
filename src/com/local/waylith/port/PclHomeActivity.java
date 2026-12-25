package com.local.waylith.port;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.view.Surface;
import android.view.TextureView;
import android.widget.ImageView;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.DisplayMetrics;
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
 * 全部用系统控件拼，配色只走 PclUi 的蓝白两族；导入、更新、发布台、补丁、路径日志、
 * 模组、存档、诊断、贴图压缩这些原来散在旧活动里的功能，全部在这套蓝白页里重做，
 * 不再往旧界面跳。
 */
public class PclHomeActivity extends Activity {

    private static final int TAB_HOME = 0, TAB_DOWN = 1, TAB_TOOL = 2;

    private final Handler ui = new Handler(Looper.getMainLooper());

    private LinearLayout body;
    private TextView tabHome, tabDown, tabTool;
    private int tab = TAB_HOME;

    private TextView packName, packLine, packChip, packHint;
    private FrameLayout coverBox;
    private ImageView coverImg;
    private TextView coverTag;
    private List<PackIcons.Pack> packList;
    private PackIcons.Pack curPack;

    // 背景层（11.1 自定义图片 / 视频）
    private FrameLayout host;
    private FrameLayout bgBox;
    private LinearLayout shell;
    private TextureView bgVideo;
    private ImageView bgImage;
    private MediaPlayer bgMp;
    private int bgVidW = 0, bgVidH = 0;
    private int bgKind = BgSkin.NONE;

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
        // 图标提前备好：名字对上资源表就拉一次落盘，之后版本选择是秒开
        PackIcons.warm(this);
        // 无人值守自检：am start ... --ez ws_probe true / --es ws_get <id> [--es ws_proxy 127.0.0.1:7890]
        // 收货口自检：am start ... --ez ws_intake true  → 扫一遍并把内部目录树写到外部 ws_intake_probe.txt
        try {
            Intent src = getIntent();
            if (src != null && src.getBooleanExtra("ws_quick", false)) {
                Intent wq = new Intent(this, WsQuickActivity.class);
                String q0 = src.getStringExtra("ws_q");
                if (q0 != null) wq.putExtra("ws_q", q0);
                startActivity(wq);
            }
            if (src != null && src.getBooleanExtra("ws_intake", false)) {
                WsIntake.probe(this);
                WsIntake.sweepAsync(this, null);
            }
        } catch (Throwable ignore) {
        }
        try {
            Intent src = getIntent();
            if (src != null && (src.getBooleanExtra("ws_probe", false) || src.hasExtra("ws_get"))) {
                Intent wi = new Intent(this, WorkshopActivity.class);
                wi.putExtra("ws_probe", src.getBooleanExtra("ws_probe", false));
                wi.putExtra("ws_get", src.getStringExtra("ws_get"));
                wi.putExtra("ws_proxy", src.getStringExtra("ws_proxy"));
                wi.putExtra("ws_direct", src.getBooleanExtra("ws_direct", false));
                startActivity(wi);
            }
        } catch (Throwable ignore) {
        }
    }

    /** 已在运行时再次带参拉起（adb 自检）也能触发；singleTask 不会重走 onCreate。 */
    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        try {
            if (intent != null && (intent.getBooleanExtra("ws_probe", false) || intent.hasExtra("ws_get"))) {
                android.content.Intent wi = new android.content.Intent(this, WorkshopActivity.class);
                wi.putExtra("ws_probe", intent.getBooleanExtra("ws_probe", false));
                wi.putExtra("ws_get", intent.getStringExtra("ws_get"));
                wi.putExtra("ws_proxy", intent.getStringExtra("ws_proxy"));
                wi.putExtra("ws_direct", intent.getBooleanExtra("ws_direct", false));
                wi.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(wi);
            }
        } catch (Throwable ignore) {
        }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration cfg) {        super.onConfigurationChanged(cfg);
        // 横竖屏都允许，转屏后按新方向重排（竖屏一列、横屏左右两栏）
        showTab(tab);
        ui.postDelayed(new Runnable() {
            public void run() { fitVideo(); }
        }, 120);
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyBg();
        if (bgMp != null) {
            try { bgMp.start(); } catch (Throwable ignore) {}
        }
        checkLastRun();
    }

    // ================================================================= 跑完体检

    private boolean guardBusy = false;

    /** 从游戏回来时看一眼 Player.log：有模组类报错就提示去手动排序。 */
    private void checkLastRun() {
        final android.content.SharedPreferences sp = getSharedPreferences("astra_run", MODE_PRIVATE);
        final long at = sp.getLong("launch_at", 0L);
        if (at <= 0L || System.currentTimeMillis() - at < 15000L) return;
        if (guardBusy) return;
        guardBusy = true;
        new Thread(new Runnable() {
            public void run() {
                final LogGuard.Res r = LogGuard.scan(PclHomeActivity.this);
                File f = LogGuard.logFile(PclHomeActivity.this);
                final String sig = (f == null || !f.isFile() ? 0 : f.length()) + ":" + r.count;
                final boolean fresh = r.bad() && !sig.equals(sp.getString("reported_sig", ""));
                ui.post(new Runnable() {
                    public void run() {
                        guardBusy = false;
                        if (!fresh) return;
                        sp.edit().putString("reported_sig", sig).putLong("launch_at", 0L).apply();
                        showConflict(r);
                    }
                });
            }
        }, "log-guard").start();
    }

    private void showConflict(final LogGuard.Res r) {
        new AlertDialog.Builder(this)
                .setTitle("疑似模组冲突（" + r.count + " 处报错）")
                .setMessage("进游戏后日志里有模组加载报错，最常见的原因就是排序不对或模组互相冲突。\n\n"
                        + r.brief()
                        + "\n\n建议到「工具 → 模组排序」手动调整，或先把刚装的模组关掉再进一次。")
                .setPositiveButton("去排序", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { open(OrderBookActivity.class); }
                })
                .setNegativeButton("先不管", null)
                .show();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (bgMp != null) {
            try { if (bgMp.isPlaying()) bgMp.pause(); } catch (Throwable ignore) {}
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        releaseVideo();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == BgSkin.REQ_PICK && res == RESULT_OK && data != null && data.getData() != null) {
            final Uri u = data.getData();
            toast("正在导入背景…");
            BgSkin.installUri(this, u, new Runnable() {
                public void run() {
                    applyBg();
                    toast("背景已换成：" + BgSkin.label(PclHomeActivity.this));
                }
            });
        }
    }

    // ================================================================= 背景层

    /** 按 prefs 重新铺背景：图片降采样后当底，视频循环静音播放，上面盖一层白纱。 */
    private void applyBg() {
        if (bgBox == null) return;
        BgSkin.ensureDefault(this);
        bgBox.removeAllViews();
        releaseVideo();
        bgImage = null;
        bgVideo = null;
        bgKind = BgSkin.kind(this);
        File f = bgKind == BgSkin.NONE ? null : BgSkin.current(this);
        if (f == null) {
            bgKind = BgSkin.NONE;
            if (shell != null) shell.setBackgroundColor(PclUi.BG);
            return;
        }
        if (shell != null) shell.setBackgroundColor(0x00000000);
        FrameLayout.LayoutParams full = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        if (bgKind == BgSkin.IMAGE) {
            bgImage = new ImageView(this);
            bgImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
            bgImage.setAlpha(0.94f);
            bgBox.addView(bgImage, full);
            loadImage(f);
        } else {
            bgVideo = new TextureView(this);
            bgBox.addView(bgVideo, full);
            final File vf = f;
            bgVideo.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                public void onSurfaceTextureAvailable(android.graphics.SurfaceTexture st, int w, int h) {
                    startVideo(vf, st);
                }
                public void onSurfaceTextureSizeChanged(android.graphics.SurfaceTexture st, int w, int h) {
                    fitVideo();
                }
                public boolean onSurfaceTextureDestroyed(android.graphics.SurfaceTexture st) {
                    releaseVideo();
                    return true;
                }
                public void onSurfaceTextureUpdated(android.graphics.SurfaceTexture st) {}
            });
        }
        bgBox.addView(new BgScrim(this), full);
    }

    private void loadImage(final File f) {
        new Thread(new Runnable() {
            public void run() {
                Bitmap bmp = null;
                try {
                    BitmapFactory.Options probe = new BitmapFactory.Options();
                    probe.inJustDecodeBounds = true;
                    BitmapFactory.decodeFile(f.getAbsolutePath(), probe);
                    int big = Math.max(probe.outWidth, probe.outHeight);
                    int sample = 1;
                    while (big / sample > 2400) sample *= 2;
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inSampleSize = sample;
                    o.inPreferredConfig = Bitmap.Config.RGB_565;
                    bmp = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
                } catch (Throwable ignore) {}
                final Bitmap b = bmp;
                ui.post(new Runnable() {
                    public void run() {
                        if (bgImage == null || b == null) return;
                        bgImage.setImageBitmap(b);
                    }
                });
            }
        }, "bg-img").start();
    }

    private void startVideo(final File f, android.graphics.SurfaceTexture st) {
        releaseVideo();
        try {
            bgMp = new MediaPlayer();
            bgMp.setDataSource(f.getAbsolutePath());
            bgMp.setSurface(new Surface(st));
            bgMp.setLooping(true);
            bgMp.setVolume(0f, 0f);
            bgMp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                public void onPrepared(MediaPlayer mp) {
                    bgVidW = mp.getVideoWidth();
                    bgVidH = mp.getVideoHeight();
                    fitVideo();
                    try { mp.start(); } catch (Throwable ignore) {}
                }
            });
            bgMp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    releaseVideo();
                    toast("这段视频播不了（编码不支持），换一个 mp4 试试");
                    return true;
                }
            });
            bgMp.prepareAsync();
        } catch (Throwable t) {
            releaseVideo();
            toast("视频打不开：" + t.getMessage());
        }
    }

    /** 视频铺法：素材比屏幕更宽（横屏素材放竖屏）就按宽度铺顶部、下面淡出；
     *  否则等比放大到盖住整屏、多出的居中裁掉。 */
    private void fitVideo() {
        if (bgVideo == null || bgVidW <= 0 || bgVidH <= 0) return;
        int bw = bgVideo.getWidth(), bh = bgVideo.getHeight();
        if (bw <= 0 || bh <= 0) return;
        float screen = (float) bw / bh;
        float vid = (float) bgVidW / bgVidH;
        if (vid > screen * 1.12f) {
            int w = bw;
            int h = Math.max(1, Math.round(bw / vid));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            bgVideo.setLayoutParams(lp);
            bgVideo.setScaleX(1f);
            bgVideo.setScaleY(1f);
            return;
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        bgVideo.setLayoutParams(lp);
        float s = Math.max((float) bw / bgVidW, (float) bh / bgVidH);
        bgVideo.setScaleX(s * bgVidW / bw);
        bgVideo.setScaleY(s * bgVidH / bh);
    }

    private void releaseVideo() {
        if (bgMp != null) {
            try { bgMp.stop(); } catch (Throwable ignore) {}
            try { bgMp.release(); } catch (Throwable ignore) {}
            bgMp = null;
        }
        bgVidW = 0;
        bgVidH = 0;
    }

    /** 背景上的白纱：顶部留一点画面，往下逐渐压成 #F4F8FD，保证卡片与文字清楚。 */
    private static final class BgScrim extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        BgScrim(android.content.Context c) { super(c); }

        @Override protected void onDraw(Canvas c) {
            float h = getHeight();
            r.set(0, 0, getWidth(), h);
            p.setShader(new LinearGradient(0, 0, 0, h,
                    new int[]{0x26F4F8FD, 0x9CF4F8FD, 0xE6F4F8FD, 0xFFF4F8FD},
                    new float[]{0f, 0.30f, 0.66f, 1f}, Shader.TileMode.CLAMP));
            p.setStyle(Paint.Style.FILL);
            c.drawRect(r, p);
            p.setShader(null);
        }
    }


    // ================================================================= 外壳

    private void buildChrome() {
        LinearLayout root = PclUi.column(this);
        root.setBackgroundColor(PclUi.BG);
        shell = root;

        // ---- 顶栏：品牌 + 三键
        LinearLayout bar = PclUi.row(this);
        bar.setPadding(PclUi.dp(this, 18), PclUi.dp(this, 14), PclUi.dp(this, 14), PclUi.dp(this, 10));

        LinearLayout brand = PclUi.row(this);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        TextView logo = PclUi.label(this, "Astra", 21, PclUi.BLUE, true);
        logo.setTypeface(Typeface.DEFAULT_BOLD);
        logo.setSingleLine(true);
        TextView sub = PclUi.label(this, "神秘复苏", 12, PclUi.MUTED, false);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        brand.addView(logo, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        slp.leftMargin = PclUi.dp(this, 8);
        brand.addView(sub, slp);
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

        // 背景层在最底下：图片 / 视频 → 白纱 → 界面本体
        host = new FrameLayout(this);
        bgBox = new FrameLayout(this);
        host.addView(bgBox, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        host.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(host);
        applyBg();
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
        boolean wide = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout card = buildCard(wide);
        LinearLayout actions = buildActions(wide);

        if (wide) {
            // 横屏照 PCL 的骨架：左边包信息卡，右边一竖列动作
            LinearLayout row = PclUi.row(this);
            row.setGravity(Gravity.TOP);
            row.addView(card, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f));
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            alp.leftMargin = PclUi.dp(this, 14);
            row.addView(actions, alp);
            body.addView(row);
        } else {
            body.addView(card, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            alp.topMargin = PclUi.dp(this, 12);
            body.addView(actions, alp);
        }
        refreshTexts();
    }

    private LinearLayout buildCard(boolean wide) {
        LinearLayout card = PclUi.column(this);
        card.setBackground(PclUi.card(this));
        int pad = PclUi.dp(this, 14);
        card.setPadding(pad, pad, pad, pad);

        coverBox = new FrameLayout(this);
        Cover cover = new Cover(this);
        coverBox.addView(cover, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        coverImg = new ImageView(this);
        coverImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        coverImg.setBackground(PclUi.round(0x00000000, 0, 10, this));
        coverImg.setClipToOutline(true);
        coverImg.setVisibility(View.GONE);
        coverBox.addView(coverImg, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        coverBox.addView(new CoverShade(this), new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        TextView cTag = PclUi.label(this, "神秘复苏", 20, PclUi.WHITE, true);
        cTag.setShadowLayer(PclUi.dp(this, 6), 0, 2, 0x55001840);
        coverTag = cTag;
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.BOTTOM | Gravity.START;
        clp.leftMargin = PclUi.dp(this, 16);
        clp.bottomMargin = PclUi.dp(this, 14);
        coverBox.addView(cTag, clp);
        card.addView(coverBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, PclUi.dp(this, wide ? 118 : 132)));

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
        return card;
    }

    private LinearLayout buildActions(boolean wide) {
        LinearLayout box = PclUi.column(this);
        Button go = PclUi.button(this, "启动游戏", true);
        go.setTextSize(17);
        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { launchGame(); }
        });
        box.addView(go, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, PclUi.dp(this, wide ? 62 : 56)));

        Button pick = PclUi.button(this, "版本选择", false);
        Button cfg = PclUi.button(this, "版本设置", false);
        pick.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sheetPick(); }
        });
        cfg.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sheetSettings(); }
        });

        if (wide) {
            LinearLayout.LayoutParams one = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, PclUi.dp(this, 48));
            one.topMargin = PclUi.dp(this, 10);
            box.addView(pick, one);
            LinearLayout.LayoutParams two2 = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, PclUi.dp(this, 48));
            two2.topMargin = PclUi.dp(this, 10);
            box.addView(cfg, two2);
        } else {
            LinearLayout two = PclUi.row(this);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = PclUi.dp(this, 10);
            two.addView(pick, new LinearLayout.LayoutParams(0, PclUi.dp(this, 48), 1f));
            LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(
                    0, PclUi.dp(this, 48), 1f);
            half2.leftMargin = PclUi.dp(this, 10);
            two.addView(cfg, half2);
            box.addView(two, tlp);
        }

        TextView foot = PclUi.label(this,
                "排序以游戏内为准 · 游戏里改过会自动收进来，并刷新「"
                        + OrderBook.defaultName(this) + "」", 11, PclUi.MUTED, false);
        foot.setPadding(0, PclUi.dp(this, 12), 0, 0);
        box.addView(foot);
        return box;
    }

    /** 封面底部压一层深色：有真图标时白字才压得住。 */
    private static final class CoverShade extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        CoverShade(android.content.Context c) { super(c); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            r.set(0, 0, w, h);
            p.setShader(new LinearGradient(0, h * 0.35f, 0, h,
                    new int[]{0x00001028, 0x66000F26, 0xB3000C1E},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            p.setStyle(Paint.Style.FILL);
            c.drawRect(r, p);
            p.setShader(null);
        }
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
        if (coverTag != null) coverTag.setText(shortTitle(name));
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

    /** 封面上那行大字：取包名里 · 之前的主标题，太长就截断。 */
    private String shortTitle(String name) {
        String s = name == null ? "" : name.trim();
        int cut = s.indexOf('·');
        if (cut < 0) cut = s.indexOf(' ');
        if (cut > 0) s = s.substring(0, cut).trim();
        s = s.replace("「", "").replace("」", "").replace("\"", "");
        if (s.length() > 12) s = s.substring(0, 12) + "…";
        return s.length() == 0 ? "整合包" : s;
    }

    /** 没有图标时图标位里放的那个字。 */
    private String firstChar(String name) {
        if (name == null) return "包";
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (Character.isLetterOrDigit(ch)) return String.valueOf(ch).toUpperCase();
        }
        return "包";
    }

    private File ext() {
        File e = getExternalFilesDir(null);
        return e != null ? e : getFilesDir();
    }

    /** 把整合包图标铺到封面卡上；没有图标就留着蓝白渐变。 */
    private void applyCardIcon() {
        if (coverImg == null) return;
        PackIcons.Pack p = curPack;
        if (p == null) {
            coverImg.setVisibility(View.GONE);
            return;
        }
        Bitmap b = PackIcons.peek(this, p.id);
        if (b != null) {
            coverImg.setImageBitmap(b);
            coverImg.setVisibility(View.VISIBLE);
            return;
        }
        coverImg.setVisibility(View.GONE);
        PackIcons.ensure(this, p, new PackIcons.Cb() {
            public void onIcon(String id, final Bitmap bm) {
                ui.post(new Runnable() {
                    public void run() {
                        if (coverImg == null || bm == null) return;
                        coverImg.setImageBitmap(bm);
                        coverImg.setVisibility(View.VISIBLE);
                    }
                });
            }
        });
    }

    private void loadInfo() {
        new Thread(new Runnable() {
            public void run() {
                final File e = ext();
                final List<PackIcons.Pack> list = PackIcons.packs(PclHomeActivity.this);
                final PackIcons.Pack cur = PackIcons.current(PclHomeActivity.this, list);
                final String title = cur != null && cur.title.length() > 0 ? cur.title : titleOf(e);
                final String ver = verOf(e);
                final int mc = cur != null && cur.mods >= 0 ? cur.mods : AstraSelfCheck.modCount(e);
                final int oc = AstraSelfCheck.orderCount(e);
                final boolean ok = new File(e, "game/Assets.zip").isFile();
                ui.post(new Runnable() {
                    public void run() {
                        packList = list;
                        curPack = cur;
                        packTitle = title;
                        verLine = ver;
                        modCount = mc;
                        orderCount = oc;
                        ready = ok;
                        refreshTexts();
                        applyCardIcon();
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
            public void run() { open(ImportPclActivity.class); }
        });
        entry("检查更新", "看启动器有没有新版本", new Runnable() {
            public void run() { open(UpdatePclActivity.class); }
        });
        entry("整合包发布台", "看作者新发的包与封面", new Runnable() {
            public void run() { open(FeedPclActivity.class); }
        });
    }

    // ================================================================= 工具页

    private void pageTools() {
        body.addView(section("模组"));
        entry("模组管理", "启用 / 停用 / 看依赖与冲突", new Runnable() {
            public void run() { open(ModsPclActivity.class); }
        });
        entry("排序管理", "默认排序 · 另存 · 重命名 · 一键套用", new Runnable() {
            public void run() { open(OrderBookActivity.class); }
        });

        body.addView(section("游戏"));
        entry("存档", "备份 / 还原 / 清理", new Runnable() {
            public void run() { open(SavesPclActivity.class); }
        });
        entry("兼容诊断", "一键自检并生成报告", new Runnable() {
            public void run() { open(DiagPclActivity.class); }
        });
        entry("贴图压缩", "省内存，救低配机", new Runnable() {
            public void run() { open(TexPclActivity.class); }
        });

        body.addView(section("其它"));
        entry("主页背景", "传图片或视频当背景 · 当前：" + BgSkin.label(this), new Runnable() {
            public void run() { sheetBackground(); }
        });
        entry("补丁中心", "只换文件的轻量更新 · 可回滚", new Runnable() {
            public void run() { open(PatchPclActivity.class); }
        });
        entry("路径与日志", "复制目录 · 看 Log output.txt · 反馈作者", new Runnable() {
            public void run() { open(PathLogPclActivity.class); }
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
                        public void onClick(DialogInterface d, int w) { open(ImportPclActivity.class); }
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
        getSharedPreferences("astra_run", MODE_PRIVATE).edit()
                .putLong("launch_at", System.currentTimeMillis()).apply();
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
        final List<PackIcons.Pack> list = packList != null ? packList : PackIcons.packs(this);

        LinearLayout col = PclUi.column(this);
        col.setPadding(PclUi.dp(this, 4), PclUi.dp(this, 4), PclUi.dp(this, 4), PclUi.dp(this, 4));
        ScrollView sc = new ScrollView(this);
        final LinearLayout rows = PclUi.column(this);
        sc.addView(rows, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        final List<ImageView> icons = new ArrayList<ImageView>();
        for (int i = 0; i < list.size(); i++) {
            final PackIcons.Pack p = list.get(i);
            LinearLayout row = packRow(p, icons);
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    dismissSheet();
                    choosePack(p);
                }
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = PclUi.dp(this, 6);
            rows.addView(row, rlp);
        }

        // 末尾：导入新包
        LinearLayout add = PclUi.row(this);
        add.setBackground(PclUi.round(PclUi.BLUE_SOFT, 0, 10, this));
        add.setPadding(PclUi.dp(this, 14), PclUi.dp(this, 13),
                PclUi.dp(this, 14), PclUi.dp(this, 13));
        add.addView(PclUi.label(this, "＋ 导入新的整合包…", 14, PclUi.BLUE, true),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        add.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dismissSheet();
                open(ImportPclActivity.class);
            }
        });
        rows.addView(add, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        col.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, listH(400)));

        bgSheet = new AlertDialog.Builder(this)
                .setTitle("版本选择（" + list.size() + " 个整合包）")
                .setView(col)
                .setNegativeButton("关闭", null)
                .create();
        bgSheet.show();

        for (int i = 0; i < list.size(); i++) {
            final ImageView iv = icons.get(i);
            final PackIcons.Pack p = list.get(i);
            Bitmap b = PackIcons.peek(this, p.id);
            if (b != null) {
                iv.setImageBitmap(b);
                continue;
            }
            PackIcons.ensure(this, p, new PackIcons.Cb() {
                public void onIcon(String id, final Bitmap bm) {
                    ui.post(new Runnable() {
                        public void run() {
                            if (bm != null) iv.setImageBitmap(bm);
                        }
                    });
                }
            });
        }
    }

    /** 弹层里可滚动列表的高度：竖屏给足 wantDp，横屏按屏幕实际高度收，超出去就滑不动了。 */
    private int listH(int wantDp) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int hDp = (int) (dm.heightPixels / dm.density);
        int cap = hDp - 175;                       // 标题 + 按钮 + 系统留白
        int keep = Math.min(wantDp, cap);
        return PclUi.dp(this, Math.max(140, keep));
    }

    /** 版本选择里的一行：56dp 图标 + 包名 + 版本/模组信息 + 标签。 */
    private LinearLayout packRow(PackIcons.Pack p, List<ImageView> icons) {
        LinearLayout row = PclUi.row(this);
        row.setBackground(PclUi.round(PclUi.CARD, PclUi.LINE, 10, this));
        int pad = PclUi.dp(this, 8);
        row.setPadding(pad, pad, pad, pad);

        int side = PclUi.dp(this, 56);
        FrameLayout cell = new FrameLayout(this);
        cell.setBackground(PclUi.round(PclUi.BLUE_SOFT, 0, 8, this));
        cell.setClipToOutline(true);
        TextView ph = PclUi.label(this, firstChar(p.title), 20, PclUi.BLUE, true);
        ph.setGravity(Gravity.CENTER);
        cell.addView(ph, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cell.addView(iv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        icons.add(iv);
        row.addView(cell, new LinearLayout.LayoutParams(side, side));

        LinearLayout text = PclUi.column(this);
        text.addView(PclUi.label(this, p.title, 14, PclUi.TEXT, true));
        StringBuilder meta = new StringBuilder();
        if (p.mods >= 0) meta.append("模组 ").append(p.mods);
        if (p.enabled >= 0) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append("启用 ").append(p.enabled);
        }
        if (p.status != null && p.status.length() > 0) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(p.status);
        }
        TextView m = PclUi.label(this, meta.toString(), 11, PclUi.MUTED, false);
        m.setPadding(0, PclUi.dp(this, 4), 0, 0);
        text.addView(m);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = PclUi.dp(this, 10);
        row.addView(text, tlp);

        boolean cur = curPack != null && curPack.id.equals(p.id);
        TextView chip = PclUi.label(this, cur ? "当前" : (p.tag.length() > 0 ? p.tag : "包"),
                10, cur ? PclUi.WHITE : PclUi.BLUE, true);
        chip.setPadding(PclUi.dp(this, 7), PclUi.dp(this, 3),
                PclUi.dp(this, 7), PclUi.dp(this, 3));
        chip.setBackground(PclUi.round(cur ? PclUi.BLUE : PclUi.BLUE_SOFT, 0, 7, this));
        row.addView(chip);
        return row;
    }

    private void choosePack(PackIcons.Pack p) {
        curPack = p;
        packTitle = p.title;
        try {
            getSharedPreferences(OrderBook.PREF, MODE_PRIVATE).edit()
                    .putString("pack_id", p.id)
                    .putString("pack_title", p.title).apply();
        } catch (Throwable ignore) {}
        modCount = p.mods >= 0 ? p.mods : modCount;
        refreshTexts();
        applyCardIcon();
        toast("已选中：" + p.title);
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
                "主页背景（图片 / 视频）",
                "内存档位 · 当前 " + MemoryCtl.shortMem(MemoryCtl.limitMb(this)),
                "整合包信息与版本",
                "兼容诊断",
                "补丁中心",
                "路径与日志"
        };
        new AlertDialog.Builder(this)
                .setTitle("版本设置")
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        switch (w) {
                            case 0: open(OrderBookActivity.class); break;
                            case 1: languageDialog(); break;
                            case 2: sheetBackground(); break;
                            case 3: sheetMemory(); break;
                            case 4: infoDialog(); break;
                            case 5: open(DiagPclActivity.class); break;
                            case 6: open(PatchPclActivity.class); break;
                            default: open(PathLogPclActivity.class); break;
                        }
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    /** 内存档位：整机量 → 推荐 / 偏高一档的提示都在 MemoryCtl 里算，这里只做选择。 */
    private void sheetMemory() {
        final int total = MemoryCtl.totalMb(this);
        final int ceil = MemoryCtl.ceilingMb(this);
        final int auto = MemoryCtl.autoMbFor(total);
        final int max = MemoryCtl.maxMb(this);
        final int cur = MemoryCtl.limitMb(this);
        final int[] picks = {0, 2048, 3072, 4096, 5120, 6144, 8192, 10240, 12288, 16384};
        final List<Integer> vals = new ArrayList<Integer>();
        final List<String> names = new ArrayList<String>();
        vals.add(0);
        names.add("自动 · 约 " + MemoryCtl.shortMem(auto) + "（推荐）" + (cur <= 0 ? " ← 当前" : ""));
        for (int i = 1; i < picks.length; i++) {
            int mb = picks[i];
            if (mb > max) continue;
            if (mb < auto / 2 && mb != cur) continue;
            vals.add(mb);
            names.add(MemoryCtl.shortMem(mb)
                    + (mb > ceil ? " · 偏高一档，容易被系统杀" : "")
                    + (mb == cur ? " ← 当前" : ""));
        }
        // 当前值不在档位表里（比如旧版滑块拖到过顶格）时也要能看到并选回来
        if (cur > 0 && !vals.contains(Integer.valueOf(cur))) {
            int at = 1;
            while (at < vals.size() && vals.get(at) < cur) at++;
            vals.add(at, cur);
            names.add(at, MemoryCtl.shortMem(cur) + " ← 当前"
                    + (cur > ceil ? " · 偏高一档，容易被系统杀" : ""));
        }
        final int[] out = new int[vals.size()];
        for (int i = 0; i < out.length; i++) out[i] = vals.get(i);
        new AlertDialog.Builder(this)
                .setTitle("内存档位（整机 " + total + " MB · 建议 ≤ "
                        + MemoryCtl.shortMem(ceil) + "）")
                .setItems(names.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        int mb = out[w];
                        boolean ok = MemoryCtl.apply(PclHomeActivity.this, mb);
                        toast(ok ? ("内存已设为 " + MemoryCtl.shortMem(mb))
                                : "没找到 game/RimWorld.runtimeconfig.json，导包后才能写");
                        recreate();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ================================================================= 背景设置

    private void sheetBackground() {
        LinearLayout col = PclUi.column(this);
        int pad = PclUi.dp(this, 20);
        col.setPadding(pad, PclUi.dp(this, 6), pad, 0);

        TextView now = PclUi.label(this, "当前：" + BgSkin.label(this), 13, PclUi.TEXT, true);
        col.addView(now);
        TextView tip = PclUi.label(this,
                "支持图片（jpg / png / webp）和视频（mp4 / webm 等）。"
                        + "选好后会拷进启动器自己的目录，原文件删了也不影响；"
                        + "视频循环静音播放，随时可以来这里换。", 11, PclUi.MUTED, false);
        tip.setPadding(0, PclUi.dp(this, 8), 0, PclUi.dp(this, 14));
        col.addView(tip);

        Button a = PclUi.button(this, "用系统文件选择器挑（相册 / 文件）", false);
        a.setTextSize(14);
        a.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dismissSheet();
                BgSkin.openPicker(PclHomeActivity.this);
            }
        });
        col.addView(a, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, PclUi.dp(this, 46)));

        Button b = PclUi.button(this, "从本机 Download / Pictures 挑", false);
        b.setTextSize(14);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dismissSheet();
                pickFromDisk();
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, PclUi.dp(this, 46));
        blp.topMargin = PclUi.dp(this, 8);
        col.addView(b, blp);

        Button c = PclUi.button(this, "恢复内置默认（神秘复苏）", false);
        c.setTextSize(14);
        c.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dismissSheet();
                if (BgSkin.installAssetDefault(PclHomeActivity.this)) {
                    applyBg();
                    toast("已恢复内置默认背景");
                } else {
                    toast("内置背景读取失败");
                }
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, PclUi.dp(this, 46));
        clp.topMargin = PclUi.dp(this, 8);
        col.addView(c, clp);

        Button d = PclUi.button(this, "不要背景（纯蓝白）", false);
        d.setTextSize(14);
        d.setTextColor(PclUi.MUTED);
        d.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dismissSheet();
                BgSkin.clear(PclHomeActivity.this);
                applyBg();
                toast("背景已清掉，回到纯蓝白");
            }
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, PclUi.dp(this, 46));
        dlp.topMargin = PclUi.dp(this, 8);
        col.addView(d, dlp);

        bgSheet = new AlertDialog.Builder(this)
                .setTitle("主页背景")
                .setView(col)
                .setNegativeButton("关闭", null)
                .create();
        bgSheet.show();
    }

    private AlertDialog bgSheet;

    private void dismissSheet() {
        try {
            if (bgSheet != null && bgSheet.isShowing()) bgSheet.dismiss();
        } catch (Throwable ignore) {}
        bgSheet = null;
    }

    private void pickFromDisk() {
        final List<File> files = BgSkin.inbox(this);
        if (files.isEmpty()) {
            if (!BgSkin.hasAllFiles()) {
                new AlertDialog.Builder(this)
                        .setTitle("还没给「所有文件访问」")
                        .setMessage("这个入口要读手机里的 Download、Pictures 等目录，"
                                + "需要「所有文件访问」权限。\n\n"
                                + "不想开权限也可以直接用上面那条「系统文件选择器」，"
                                + "那条不需要任何权限。")
                        .setPositiveButton("去开启", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) { BgSkin.askAllFiles(PclHomeActivity.this); }
                        })
                        .setNegativeButton("算了", null)
                        .show();
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle("主页背景")
                    .setMessage("Download、Pictures、DCIM/Camera、Movies 里没找到图片或视频。"
                            + "\n\n可以把文件先放进手机的 Download 文件夹，再回来点这里；"
                            + "或者直接用上面那条「系统文件选择器」。")
                    .setNegativeButton("关闭", null)
                    .show();
            return;
        }
        showPickList(files);
    }

    /** 带缩略图预览的挑选列表：图片解码缩略图，视频抽第一帧当封面。 */
    private void showPickList(final List<File> files) {
        LinearLayout col = PclUi.column(this);
        col.setPadding(PclUi.dp(this, 4), PclUi.dp(this, 4), PclUi.dp(this, 4), PclUi.dp(this, 4));

        ScrollView sc = new ScrollView(this);
        final LinearLayout list = PclUi.column(this);
        sc.addView(list, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        final List<ImageView> thumbs = new ArrayList<ImageView>();
        for (int i = 0; i < files.size(); i++) {
            final int idx = i;
            final File f = files.get(i);
            LinearLayout row = PclUi.row(this);
            row.setBackground(PclUi.round(PclUi.CARD, PclUi.LINE, 10, this));
            int pad = PclUi.dp(this, 8);
            row.setPadding(pad, pad, pad, pad);

            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackground(PclUi.round(PclUi.BLUE_SOFT, 0, 8, this));
            thumbs.add(iv);
            int side = PclUi.dp(this, 56);
            row.addView(iv, new LinearLayout.LayoutParams(side, side));

            LinearLayout text = PclUi.column(this);
            TextView nm = PclUi.label(this, f.getName(), 13, PclUi.TEXT, true);
            nm.setSingleLine(true);
            nm.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            TextView meta = PclUi.label(this,
                    BgSkin.fmt(f.length()) + " · " + (BgSkin.isVid(f.getName()) ? "视频" : "图片")
                            + " · " + f.getParentFile().getName(),
                    11, PclUi.MUTED, false);
            meta.setPadding(0, PclUi.dp(this, 4), 0, 0);
            text.addView(nm);
            text.addView(meta);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = PclUi.dp(this, 10);
            row.addView(text, tlp);

            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    dismissSheet();
                    toast("正在导入背景…");
                    BgSkin.installFile(PclHomeActivity.this, files.get(idx), new Runnable() {
                        public void run() {
                            applyBg();
                            toast("背景已换成：" + BgSkin.label(PclHomeActivity.this));
                        }
                    });
                }
            });

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = PclUi.dp(this, 6);
            list.addView(row, rlp);
        }

        col.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, listH(420)));

        bgSheet = new AlertDialog.Builder(this)
                .setTitle("挑一个做背景（" + files.size() + " 个）")
                .setView(col)
                .setNegativeButton("关闭", null)
                .create();
        bgSheet.show();

        // 缩略图后台逐张出，避免 60 个文件把主线程堵住
        new Thread(new Runnable() {
            public void run() {
                for (int i = 0; i < files.size(); i++) {
                    final Bitmap b = thumbOf(files.get(i));
                    if (b == null) continue;
                    final ImageView iv = thumbs.get(i);
                    ui.post(new Runnable() {
                        public void run() { iv.setImageBitmap(b); }
                    });
                }
            }
        }, "bg-thumbs").start();
    }

    private Bitmap thumbOf(File f) {
        try {
            if (BgSkin.isVid(f.getName())) {
                android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
                try {
                    r.setDataSource(f.getAbsolutePath());
                    Bitmap b = r.getFrameAtTime(500000L,
                            android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    return scaleThumb(b);
                } finally {
                    try { r.release(); } catch (Throwable ignore) {}
                }
            }
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), probe);
            int big = Math.max(probe.outWidth, probe.outHeight);
            int sample = 1;
            while (big / sample > 400) sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            return scaleThumb(BitmapFactory.decodeFile(f.getAbsolutePath(), o));
        } catch (Throwable t) {
            return null;
        }
    }

    private Bitmap scaleThumb(Bitmap src) {
        if (src == null) return null;
        int side = PclUi.dp(this, 56);
        try {
            int min = Math.min(src.getWidth(), src.getHeight());
            Bitmap cut = Bitmap.createBitmap(src,
                    (src.getWidth() - min) / 2, (src.getHeight() - min) / 2, min, min);
            Bitmap out = Bitmap.createScaledBitmap(cut, side, side, true);
            if (out != cut) cut.recycle();
            if (out != src) src.recycle();
            return out;
        } catch (Throwable t) {
            return src;
        }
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
