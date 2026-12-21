package com.local.waylith.port;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;

import java.io.File;
import java.util.Random;

/**
 * 8.0 · 前置界面（傻瓜版门厅）。
 *
 * 一屏只有两件事：点「启动」→ 后台自动把内置整合包装好，装好了再点一次进游戏；
 * 右下角「高级界面」退回旧启动器（模组管理 / 导入 / 工具那一套）。
 *
 * 视觉（照参考图做的）：
 *   · 纯黑底 + 细碎粒子；
 *   · 屏幕正中一根黄线贯穿全宽；
 *   · 中央是核反应堆样式的线框（外层框架一边旋转一边重构，节点带小圆点）；
 *   · 周围绿色浪潮翻涌；点击后潮水绿→金（解包），导入中金→橙、反应堆黄→红，
 *     完成后潮水回绿、黄线变绿。
 *
 * 装不起来不弹任何窗：静默写一份兼容报告（机型/系统/内存/文件状态/日志尾巴）到
 * Download/Astra兼容报告/，界面上只留一行灰字。
 */
public class FoolGate extends Activity {

    private Gate gate;
    private final Handler bus = new Handler(Looper.getMainLooper());

    private volatile int mods = 0;
    private volatile int order = 0;
    private volatile boolean ready = false;
    private boolean demoOn = false;
    private long demoStart = 0L;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        w.setStatusBarColor(0xFF050607);
        w.setNavigationBarColor(0xFF050607);
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        gate = new Gate(this);
        setContentView(gate);

        try { HAS_PACK = AutoSetup.hasBuiltin(this); } catch (Throwable ignore) {}
        QuietFix.run(this);
        refresh();
        if (getIntent() != null && getIntent().getBooleanExtra("gateDemo", false)) demo();

        // 第一次进来没授权：直接弹激活框，免得用户不知道要激活
        if (!Activation.isActive(this)) {
            gate.postDelayed(new Runnable() {
                public void run() {
                    if (isFinishing()) return;
                    Activation.ask(FoolGate.this, new Runnable() {
                        public void run() { if (gate != null) gate.postInvalidate(); }
                    });
                }
            }, 700);
        }
    }

    /** 隐藏自测入口：am start --ez gateDemo true，用 12 秒把导入动画整段演一遍。 */
    private void demo() {
        demoOn = true;
        demoStart = System.currentTimeMillis();
    }

    @Override
    protected void onResume() {
        super.onResume();
        gate.running = true;
        gate.postInvalidate();
        refresh();
        bus.postDelayed(tick, 33);
        if (demoOn) bus.post(demoTick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        gate.running = false;
        bus.removeCallbacks(tick);
        bus.removeCallbacks(demoTick);
    }

    private final Runnable demoTick = new Runnable() {
        public void run() {
            if (!gate.running || !demoOn) return;
            long el = System.currentTimeMillis() - demoStart;
            float q = (el % 12000L) / 12000f;
            gate.state = q < 0.84f ? Gate.RUN : Gate.READY;
            gate.p = q < 0.84f ? q / 0.84f : 1f;
            gate.phaseText = "自测 · 演示";
            gate.invalidate();
            bus.postDelayed(this, 33);
        }
    };

    private final Runnable tick = new Runnable() {
        public void run() {
            if (!gate.running) return;
            gate.t += 0.033f;
            if (gate.state == Gate.RUN && !demoOn) syncProgress();
            gate.invalidate();
            bus.postDelayed(this, 33);
        }
    };

    // ------------------------------------------------------------------ 状态

    private void refresh() {
        new Thread(new Runnable() {
            public void run() {
                final File ext = getExternalFilesDir(null);
                boolean r = false;
                int m = 0, o = 0;
                try { r = PortSetup.isReady(FoolGate.this); } catch (Throwable ignore) {}
                if (ext != null) {
                    m = AstraSelfCheck.modCount(ext);
                    o = AstraSelfCheck.orderCount(ext);
                }
                ready = r;
                mods = m;
                order = o;
                bus.post(new Runnable() {
                    public void run() {
                        if (gate == null) return;
                        gate.mods = mods;
                        gate.order = order;
                        if (gate.state == Gate.IDLE || gate.state == Gate.FAIL) {
                            gate.state = ready ? Gate.READY : Gate.IDLE;
                        }
                        gate.invalidate();
                    }
                });
            }
        }, "fool-refresh").start();
    }

    /** 导入期间：把 AutoSetup 的阶段喂给界面。 */
    private void syncProgress() {
        int p = AutoSetup.phase;
        gate.phase = p;
        gate.phaseText = AutoSetup.phaseText;
        if (p == AutoSetup.P_DONE) {
            gate.state = Gate.READY;
            gate.p = 1f;
            QuietFix.run(this);
            refresh();
        } else if (p == AutoSetup.P_FAIL) {
            fail(AutoSetup.failText);
        }
    }

    private boolean reported = false;

    /** 10.2b 起有「不带内置包」的发行版：装的是这种包时，门禁页不再承诺一键装好。 */
    private static boolean HAS_PACK = true;

    private void fail(final String detail) {
        gate.state = Gate.FAIL;
        if (reported) return;
        reported = true;
        final String d = detail == null ? "" : detail;
        new Thread(new Runnable() {
            public void run() {
                try {
                    CompatReport.write(FoolGate.this, "自动导入/启动失败", d);
                } catch (Throwable ignore) {
                }
            }
        }, "fool-report").start();
    }

    // ------------------------------------------------------------------ 动作

    void startFlow() {
        // v10.1b · 授权闸门：没激活先激活，激活/体验后再放行
        if (!Activation.isActive(this)) {
            Activation.ask(this, new Runnable() {
                public void run() { if (gate != null) gate.postInvalidate(); }
            });
            return;
        }
        if (gate.state == Gate.READY) {
            launchGame();
            return;
        }
        // 10.2b · 不带内置包的版本：没有可自动落地的包，直接把玩家送到资源页选包，
        // 不然会卡在「0%」——AutoSetup 找不到 assets/pack.zip 就是空操作，永远等不到 P_DONE。
        if (!AutoSetup.hasBuiltin(this)) {
            gate.state = Gate.IDLE;
            android.widget.Toast.makeText(this,
                    "这个版本不带内置整合包：去「资源」页挑一个包导入", android.widget.Toast.LENGTH_LONG).show();
            onAdvanced();
            return;
        }
        if (gate.state == Gate.RUN) return;
        QuietFix.applyFast(this);
        try { AstraSelfCheck.run(this); } catch (Throwable ignore) {}
        AutoSetup.reset();
        AutoSetup.boot(this);
        gate.state = Gate.RUN;
        gate.p = 0f;
        gate.progressAt = SystemClock.elapsedRealtime();
        reported = false;
        gate.invalidate();
    }

    private void launchGame() {
        QuietFix.applyFast(this);
        try {
            Intent i = new Intent();
            i.setClassName(this, "com.local.waylith.port.MainActivity");
            startActivity(i);
            finish();
        } catch (Throwable th) {
            fail("启动游戏 Activity 失败：" + th);
        }
    }

    void onAdvanced() {
        try {
            Intent i = new Intent();
            i.setClassName(this, "com.local.waylith.port.AstraHubActivity");
            startActivity(i);
        } catch (Throwable th) {
            try {
                Intent i = new Intent();
                i.setClassName(this, "com.local.waylith.port.AstraLauncherActivity");
                startActivity(i);
            } catch (Throwable th2) {
                fail("打开高级界面失败：" + th2);
            }
        }
    }

    // ================================================================== 画布

    static class Gate extends View {

        static final int IDLE = 0, RUN = 1, READY = 2, FAIL = 3;

        int state = IDLE;
        int phase = 0;
        String phaseText = "";
        int mods = 0, order = 0;
        String packSize = "1.7G";
        float warnFade = 0f;

        float t = 0f;
        float p = 0f;                 // 0..1 进度
        long progressAt = 0L;
        volatile boolean running = false;
        private boolean pressPanel = false, pressAdv = false, pressLic = false;
        private final RectF licRect = new RectF();
        private int rInset = 0, bInset = 0;

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final Path wave = new Path();
        private final RectF panel = new RectF();
        private final RectF advRect = new RectF();
        private final RectF treR = new RectF();
        private final RectF hzInner = new RectF();
        private final Path hzOut = new Path(), hzIn = new Path(), hzPath = new Path();
        private final String[] HYPE = {
                "程序注入中……", "协议确认……", "正在释放神经递质……", "神经链路重组……",
                "量子隧穿校准……", "记忆体归档……", "熔断阈值自检……", "意识同步中……",
                "光谱共鸣解析……", "降维映射准备……", "生物电场接入……", "协议握手完成……"
        };
        private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint grain = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Bitmap noiseBmp;
        private BitmapShader noiseShader;
        private int grainCol = 0;
        private PorterDuffColorFilter grainPd;

        // 3D 顶点 / 边
        private final float[] vx = new float[12], vy = new float[12], vz = new float[12];
        private final int[][] edges;
        private final float[] sx = new float[12], sy = new float[12], sz = new float[12];

        private final float[] dustX = new float[130], dustY = new float[130], dustP = new float[130];

        private final int GREEN = 0xFF2BFF9C;
        private final int GOLD = 0xFFFFD429;
        private final int ORANGE = 0xFFFF7A1A;
        private final int RED = 0xFFFF3B2F;

        private float waveCol = GREEN;     // 当前潮水颜色（float rgb 不够，用两个 int 混合）
        private int waveFrom = GREEN, waveTo = GREEN;
        private float waveMix = 1f;
        private int lineFrom = GOLD, lineTo = GOLD;
        private float lineMix = 1f;

        private float density;
        private float u;
        private float cx, cy, R;
        private float mcx, mcy, mrr;   // 月亮作为天体放在右上天区，不再压在面板背后

        private final Typeface tfBold = Typeface.create("sans-serif-black", Typeface.BOLD);
        private final Typeface tfNum = Typeface.create("sans-serif-black", Typeface.BOLD);
        private final Typeface tfCond = Typeface.create("sans-serif", Typeface.BOLD);

        Gate(Activity host) {
            super(host);
            density = getResources().getDisplayMetrics().density;
            setBackgroundColor(0xFF050607);
            edges = buildEdges();
            // 辐射噪点贴图（128x128 可平铺）
            noiseBmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
            int[] px = new int[128 * 128];
            Random rnd0 = new Random(20261129L);
            for (int i = 0; i < px.length; i++) {
                int v = rnd0.nextInt(1000);
                if (v < 9) px[i] = 0xCCFFFFFF;
                else if (v < 22) px[i] = 0x999FBFA8;
                else if (v < 30) px[i] = 0x774A6B57;
                else px[i] = 0x00000000;
            }
            noiseBmp.setPixels(px, 0, 128, 0, 0, 128, 128);
            noiseShader = new BitmapShader(noiseBmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            Matrix nm = new Matrix();
            float ns = Math.max(1f, getResources().getDisplayMetrics().density * 0.85f);
            nm.setScale(ns, ns);
            noiseShader.setLocalMatrix(nm);
            grain.setShader(noiseShader);
            try {
                long L = host.getAssets().openFd("pack.zip").getLength();
                packSize = String.format(java.util.Locale.US, "%.1fG", L / 1073741824f);
            } catch (Throwable e) {
                packSize = "1.7G";
            }

            try {
                java.io.InputStream bi = host.getAssets().open("ui/gate_bg.jpg");
                bgImg = android.graphics.BitmapFactory.decodeStream(bi);
                bi.close();
            } catch (Throwable ignore) {
                bgImg = null;
            }

            Random rnd = new Random(20261130L);
            for (int i = 0; i < dustX.length; i++) {
                dustX[i] = rnd.nextFloat();
                dustY[i] = rnd.nextFloat();
                dustP[i] = rnd.nextFloat() * 6.283f;
            }
        }

        // -------------------------------------------------------- 几何

        private int[][] buildEdges() {
            float phi = 1.618034f;
            float[][] v = {
                    {-1, phi, 0}, {1, phi, 0}, {-1, -phi, 0}, {1, -phi, 0},
                    {0, -1, phi}, {0, 1, phi}, {0, -1, -phi}, {0, 1, -phi},
                    {phi, 0, -1}, {phi, 0, 1}, {-phi, 0, -1}, {-phi, 0, 1}
            };
            for (int i = 0; i < 12; i++) {
                float[] n = norm(v[i][0], v[i][1], v[i][2]);
                vx[i] = n[0];
                vy[i] = n[1];
                vz[i] = n[2];
            }
            int count = 0;
            int[][] tmp = new int[40][2];
            for (int i = 0; i < 12; i++) {
                for (int j = i + 1; j < 12; j++) {
                    float dx = vx[i] - vx[j], dy = vy[i] - vy[j], dz = vz[i] - vz[j];
                    float d = dx * dx + dy * dy + dz * dz;
                    if (d < 1.3f) {
                        tmp[count][0] = i;
                        tmp[count][1] = j;
                        count++;
                    }
                }
            }
            int[][] out = new int[count][2];
            for (int i = 0; i < count; i++) out[i] = tmp[i];
            return out;
        }

        private float[] norm(float x, float y, float z) {
            float d = (float) Math.sqrt(x * x + y * y + z * z);
            return new float[]{x / d, y / d, z / d};
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            u = Math.min(w, h);
            cx = w * 0.5f;
            cy = h * 0.50f;
            R = u * 0.295f;
            float pw = u * 0.215f, ph = u * 0.335f;
            panel.set(cx - pw / 2, cy - ph / 2, cx + pw / 2, cy + ph / 2);
            float bw = u * 0.190f, bh = u * 0.070f;
            advRect.set(w - u * 0.235f, h - u * 0.078f, w - u * 0.016f, h - u * 0.008f);
            mrr = u * 0.175f;
            mcx = cx;
            mcy = cy - u * 0.010f;
        }

        private float dp(float v) {
            return v * density;
        }

        /** 版面相对尺寸：跟屏幕短边走，1080p 和 2K 屏比例一致，不会溢出面板。 */
        private float su(float f) {
            return u * f;
        }


        // -------------------------------------------------------- 状态配色

        private void targetColors() {
            int w;
            switch (state) {
                case RUN:
                    w = phase <= AutoSetup.P_RELEASE ? GOLD : ORANGE;
                    break;
                case READY:
                    w = GREEN;
                    break;
                case FAIL:
                    w = ORANGE;
                    break;
                default:
                    w = GREEN;
            }
            if (w != waveTo) {
                waveFrom = currentWave();
                waveTo = w;
                waveMix = 0f;
            }
            int l = state == READY ? GREEN : GOLD;
            if (l != lineTo) {
                lineFrom = currentLine();
                lineTo = l;
                lineMix = 0f;
            }
        }

        private int currentWave() {
            return blend(waveFrom, waveTo, waveMix);
        }

        private int currentLine() {
            return blend(lineFrom, lineTo, lineMix);
        }

        private int blend(int a, int b, float k) {
            if (k >= 1f) return b;
            if (k <= 0f) return a;
            int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
            int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
            int r = (int) (ar + (br - ar) * k);
            int g = (int) (ag + (bg - ag) * k);
            int bl = (int) (ab + (bb - ab) * k);
            return 0xFF000000 | (r << 16) | (g << 8) | bl;
        }

        // -------------------------------------------------------- 进度


        // -------------------------------------------------------- 绘制

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w == 0) return;
            try {
                WindowInsets wi = getRootWindowInsets();
                if (wi != null) {
                    rInset = wi.getSystemWindowInsetRight();
                    bInset = wi.getSystemWindowInsetBottom();
                }
            } catch (Throwable ignore) {}

            if (waveMix < 1f) waveMix = Math.min(1f, waveMix + 0.045f);
            targetColors();
            updateSky();
            warnFade += ((state == RUN ? 1f : 0f) - warnFade) * 0.10f;
            if (lineMix < 1f) lineMix = Math.min(1f, lineMix + 0.045f);

            drawBackdrop(c, w, h);
            drawCaption(c);
            drawChrome(c, w, h);
        }

        // -------------------------------------------------------- 夜空 / 月亮

        private float illum = 0.22f;   // 被照亮比例 0..1（0.2≈弯月，1=满月）
        private float blood = 0f;      // 血月程度 0..1
        private float meteorI = 0f;    // 流星雨强度 0..1
        private float starI = 0.55f;   // 星空亮度 0..1
        private final Path moonPath = new Path();
        private final Path flowPath = new Path();
        private final RectF vRect = new RectF();
        private final Path shadowPath = new Path();
        private Bitmap appIcon;
        /** v10.1b · 主界面底图：锈蚀菱形铁牌 + 藤蔓水泥墙 */
        private Bitmap bgImg;
        private float iconFade = 0f;
        private final Paint iconP = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF iconRect = new RectF();
        private final Paint shadowP = new Paint(Paint.ANTI_ALIAS_FLAG);

        private static float sat(float x) {
            return x < 0f ? 0f : (x > 1f ? 1f : x);
        }

        /** 进度的平滑段：a..b 之间从 0 爬到 1。 */
        private static float seg(float x, float a, float b) {
            if (b <= a) return x >= b ? 1f : 0f;
            float k = sat((x - a) / (b - a));
            return k * k * (3f - 2f * k);
        }

        /** 把状态翻译成「月相 / 血色 / 流星」三个量，全部跟随导入进度。 */
        private void updateSky() {
            float pr = p;
            float tIllum, tBlood, tMet, tStar, tBlue, tInk;
            switch (state) {
                case RUN:
                    // 一笔笔把月牙补成满月
                    tIllum = 0.18f + 0.82f * seg(pr, 0.04f, 0.44f);
                    tInk = seg(pr, 0.03f, 0.50f);
                    // 满月 → 血月 → 蓝月
                    tBlood = seg(pr, 0.47f, 0.66f) * (1f - seg(pr, 0.74f, 0.92f));
                    tBlue = seg(pr, 0.76f, 0.94f);
                    // 星空 → 流星雨，最后收住
                    tMet = seg(pr, 0.52f, 0.70f) * (1f - seg(pr, 0.92f, 1.0f));
                    tStar = 1f;
                    break;
                case READY:
                    tIllum = 1f;
                    tInk = 1f;
                    tBlood = 0.04f;
                    tBlue = 0.20f;
                    tMet = 0f;
                    tStar = 0.42f;
                    break;
                case FAIL:
                    tIllum = 0.44f;
                    tInk = 0.55f;
                    tBlood = 0.82f;
                    tBlue = 0f;
                    tMet = 0f;
                    tStar = 0.7f;
                    break;
                default:
                    tIllum = 0.20f;
                    tInk = 0.30f;
                    tBlood = 0f;
                    tBlue = 0f;
                    tMet = 0f;
                    tStar = 0.55f;
            }
            illum += (tIllum - illum) * 0.07f;
            blood += (tBlood - blood) * 0.05f;
            blue += (tBlue - blue) * 0.05f;
            moonInk += (tInk - moonInk) * 0.085f;
            meteorI += (tMet - meteorI) * 0.06f;
            starI += (tStar - starI) * 0.05f;
        }


        // ------------------------------------------------ 油画底图（一次性烘焙）

        private Bitmap skyTex, skyNear;
        private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint moonP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint oilP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix mtx = new Matrix();
        private float lastW = 1f, lastH = 1f;
        private float moonInk = 0f, blue = 0f;      // 画到多少笔 / 蓝月程度
        private int moonN;
        private float[] mPx, mPy, mL, mAng, mBend, mW, mPh, mD;
        private int[] mCol;

        // 《星月夜》的调色：藏青底 + 钴蓝 + 青蓝 + 铬黄 + 奶油白
        private static final int VG_DEEP = 0xFF081530;
        private static final int VG_ULTRA = 0xFF12305C;
        private static final int VG_COBALT = 0xFF24529A;
        private static final int VG_BLUE = 0xFF3D7CC0;
        private static final int VG_LIGHT = 0xFF86B7DC;
        private static final int VG_SLATE = 0xFFAEC8DA;
        private static final int VG_CREAM = 0xFFF7EAB6;
        private static final int VG_CHROME = 0xFFF0C63E;
        private static final int VG_AMBER = 0xFFC68C1C;
        private static final int VG_WHITE = 0xFFFCF7DE;
        private static final int VG_TEAL = 0xFF2B5E63;
        private final float[] fv = new float[2];
        private final float[] vx4 = new float[4], vy4 = new float[4], vr4 = new float[4], vs4 = new float[4];


        /** 月亮下方的一行状态字，没有任何边框和面板。 */
        private void drawCaption(Canvas c) {
            text.setStyle(Paint.Style.FILL);
            text.setTypeface(tfCond);
            text.setTextAlign(Paint.Align.CENTER);
            float baseY = mcy + mrr * 1.30f;

            if (state == Gate.READY) {
                text.setTextSize(su(0.0205f));
                text.setColor(withAlpha(0xFFD8E2F0, 190));
                c.drawText("整 合 包 准 备 完 毕", mcx, baseY, text);
                text.setTextSize(su(0.0155f));
                text.setColor(withAlpha(0xFF8FA3BC, 165));
                c.drawText("为 了 我 ， 为 了 全 人 类", mcx, baseY + su(0.042f), text);
                text.setTextSize(su(0.0140f));
                text.setColor(withAlpha(0xFF6F7F92, 150));
                c.drawText("点击任意处进入游戏", mcx, baseY + su(0.090f), text);
            } else if (state == Gate.RUN) {
                text.setTypeface(tfNum);
                text.setTextSize(su(0.052f));
                text.setColor(withAlpha(0xFFE9F0FA, 235));
                c.drawText(Math.round(p * 100) + "%", mcx, baseY, text);
                text.setTypeface(tfCond);
                text.setTextSize(su(0.0155f));
                text.setColor(withAlpha(0xFF9FB0C4, 200));
                c.drawText(clip(phaseText, 16), mcx, baseY + su(0.042f), text);
                text.setTextSize(su(0.0135f));
                text.setColor(withAlpha(0xFF6F7F92, 170));
                c.drawText("正在自动导入 · 请勿退出 · 约 3 分钟", mcx, baseY + su(0.084f), text);
            } else if (state == Gate.FAIL) {
                text.setTextSize(su(0.0175f));
                text.setColor(withAlpha(0xFFE0A0A0, 220));
                c.drawText("导入失败 · 点击重试，或切到高级界面", mcx, baseY, text);
            } else {
                text.setTextSize(su(0.0175f));
                text.setColor(withAlpha(0xFFB9C7D8, 210));
                c.drawText("点击铁牌 · 一键自动导入并进入游戏", mcx, baseY, text);
            }
            text.setTextAlign(Paint.Align.LEFT);
        }


        private void drawBackdrop(Canvas c, int w, int h) {
            // v10.1b：锈铁菱形那块墙做底，原《星月夜》夜空/月亮/流星已停用
            if (bgImg != null) {
                float sw = bgImg.getWidth(), sh = bgImg.getHeight();
                float k = Math.max((float) w / sw, (float) h / sh);
                float cw = w / k, ch = h / k;
                android.graphics.Rect src = new android.graphics.Rect(
                        (int) ((sw - cw) * 0.5f), (int) ((sh - ch) * 0.5f),
                        (int) ((sw + cw) * 0.5f), (int) ((sh + ch) * 0.5f));
                c.drawBitmap(bgImg, src, new RectF(0, 0, w, h), iconP);
            } else {
                c.drawColor(0xFF070C08);
            }
            int col = currentWave();
            glow.setShader(new RadialGradient(cx, cy, Math.max(w, h) * 0.70f,
                    new int[]{0x33070C08, 0x8C070C08, 0xC7070C08},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, glow);
            glow.setShader(null);
            // 底部压暗，让浪潮有层次
            glow.setShader(new LinearGradient(0, h * 0.55f, 0, h,
                    new int[]{0x00000000, 0xC0000000}, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, h * 0.55f, w, h, glow);
            glow.setShader(null);
            // 顶部同类压暗
            glow.setShader(new LinearGradient(0, 0, 0, h * 0.40f,
                    new int[]{0xB0000000, 0x00000000}, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h * 0.40f, glow);
            glow.setShader(null);
            // 微弱的行动色氛围
            glow.setShader(new RadialGradient(cx, cy, R * 2.1f,
                    new int[]{withAlpha(col, 0x1A), 0x00000000}, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, glow);
            glow.setShader(null);
        }


        // -------------------------------------------------------- 中央面板


        private static int bh(int a, int b) {
            int h = a * 0x9E3779B1 + b * 0x85EBCA6B;
            h ^= (h >>> 15);
            h *= 0x2C1B3C6D;
            h ^= (h >>> 12);
            return h & 0x7FFFFFFF;
        }


        // -------------------------------------------------------- 页面装饰

        private void drawChrome(Canvas c, int w, int h) {
            text.setTypeface(tfCond);
            text.setTextAlign(Paint.Align.LEFT);
            text.setTextSize(su(0.0165f));
            text.setColor(0xFF6D7772);
            c.drawText("ASTRA · 为了全人类", su(0.030f), su(0.042f), text);

            text.setTextAlign(Paint.Align.RIGHT);
            String mem;
            try {
                int total = MemoryCtl.totalMb(getContext());
                int lim = MemoryCtl.limitMb(getContext());
                String g = String.format(java.util.Locale.US, "%.0f", total / 1024f);
                mem = "内存 " + g + "G · " + (lim > 0 ? ("分配 " + lim + "M") : "自动分配");
            } catch (Throwable th) {
                mem = "内存 —";
            }
            c.drawText(mem, w - su(0.030f), su(0.042f), text);

            text.setColor(0xFF566059);
            text.setTextAlign(Paint.Align.LEFT);
            String lic = state == Gate.RUN ? ("阶段 · " + stageName(phase))
                    : ("内置整合包 · 免手动导入 · " + Activation.label(getContext()) + "  ›");
            c.drawText(lic, su(0.030f), h - bInset - su(0.030f), text);
            {
                float lw = text.measureText(lic);
                float ly = h - bInset - su(0.030f);
                licRect.set(su(0.030f) - su(0.010f), ly - su(0.020f),
                        su(0.030f) + lw + su(0.012f), ly + su(0.012f));
            }

            // 高级界面：只留一行幽灵字，画在系统安全区内
            float advX = w - Math.max(rInset + su(0.034f), w * 0.052f);
            float advY = h - Math.max(bInset + su(0.030f), h * 0.028f);
            text.setTypeface(tfBold);
            text.setTextAlign(Paint.Align.RIGHT);
            text.setTextSize(su(0.021f));
            text.setColor(withAlpha(0xFFFFFFFF, pressAdv ? 235 : 130));
            c.drawText("高级界面 ›", advX, advY, text);
            float advW = text.measureText("高级界面 ›");
            advRect.set(advX - advW - su(0.024f), advY - su(0.048f),
                    advX + su(0.016f), advY + su(0.026f));
            if (pressAdv) {
                line.setStyle(Paint.Style.STROKE);
                line.setStrokeWidth(dp(1f));
                line.setColor(withAlpha(0xFFFFFFFF, 70));
                c.drawLine(advX - advW, advY + su(0.008f), advX, advY + su(0.008f), line);
            }
        }

        private String stageName(int ph) {
            switch (ph) {
                case AutoSetup.P_RELEASE: return "释放整合包";
                case AutoSetup.P_BODY: return "解出游戏本体";
                case AutoSetup.P_PORT: return "处理游戏文件";
                case AutoSetup.P_MODS: return "安装模组与排序";
                case AutoSetup.P_DONE: return "完成";
                default: return "准备";
            }
        }

        private String clip(String s, int n) {
            if (s == null) return "";
            s = s.trim();
            if (s.length() <= n) return s;
            return s.substring(0, n - 1) + "…";
        }

        static int withAlpha(int color, int alpha) {
            if (alpha < 0) alpha = 0;
            if (alpha > 255) alpha = 255;
            return (color & 0x00FFFFFF) | (alpha << 24);
        }

        // -------------------------------------------------------- 触摸

        /** 文字包围盒 + 余量，保证点在「高级界面」上不会漏判。 */
        private boolean nearAdv(float x, float y) {
            float pad = su(0.020f);
            return x > advRect.left - pad && x < advRect.right + pad
                    && y > advRect.top - pad && y < getHeight() - su(0.004f);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pressLic = licRect.contains(x, y);
                    pressAdv = !pressLic && (advRect.contains(x, y) || nearAdv(x, y));
                    pressPanel = !pressAdv && !pressLic;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    boolean inLic = pressLic && licRect.contains(x, y);
                    boolean inAdv = !inLic && pressAdv && (advRect.contains(x, y) || nearAdv(x, y));
                    boolean inPanel = !inLic && pressPanel && !inAdv;
                    pressPanel = false;
                    pressAdv = false;
                    pressLic = false;
                    invalidate();
                    if (inLic) {
                        Activity a = (Activity) getContext();
                        if (a != null) Activation.ask(a, new Runnable() {
                            public void run() { invalidate(); }
                        });
                    } else if (inAdv) {
                        Activity a = (Activity) getContext();
                        if (a instanceof FoolGate) ((FoolGate) a).onAdvanced();
                    } else if (inPanel) {
                        Activity a = (Activity) getContext();
                        if (a instanceof FoolGate) ((FoolGate) a).startFlow();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    pressPanel = false;
                    pressAdv = false;
                    invalidate();
                    return true;
            }
            return true;
        }
    }
}
