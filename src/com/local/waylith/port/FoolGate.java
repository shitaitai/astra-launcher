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

        private PorterDuffColorFilter grainFilter(int col) {
            if (grainPd == null || grainCol != col) {
                grainCol = col;
                grainPd = new PorterDuffColorFilter(col, PorterDuff.Mode.SRC_IN);
            }
            return grainPd;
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

        private void stepProgress() {
            float target = 1f;
            switch (phase) {
                case AutoSetup.P_RELEASE: target = percentOf(phaseText, 0.02f, 0.28f); break;
                case AutoSetup.P_BODY: target = 0.34f; break;
                case AutoSetup.P_PORT: target = 0.62f; break;
                case AutoSetup.P_MODS: target = 0.93f; break;
                case AutoSetup.P_DONE: target = 1f; break;
                case AutoSetup.P_FAIL: target = p; break;
                default: target = 0.05f;
            }
            if (target < p) target = p;
            if (phase == AutoSetup.P_PORT || phase == AutoSetup.P_BODY || phase == AutoSetup.P_MODS) {
                // 这两步没有百分比，按时间缓慢爬，最多爬到该段上限
                float cap = phase == AutoSetup.P_BODY ? 0.55f
                        : phase == AutoSetup.P_PORT ? 0.90f : 0.99f;
                p += 0.0009f;
                if (p > cap) p = cap;
            } else {
                p += (target - p) * 0.10f;
            }
            if (p > 1f) p = 1f;
        }

        private float percentOf(String s, float lo, float hi) {
            if (s == null) return lo;
            int i = s.indexOf('%');
            if (i <= 0) return lo;
            int j = i - 1;
            StringBuilder num = new StringBuilder();
            while (j >= 0 && Character.isDigit(s.charAt(j))) {
                num.insert(0, s.charAt(j));
                j--;
            }
            try {
                float v = Float.parseFloat(num.toString()) / 100f;
                return lo + (hi - lo) * Math.max(0f, Math.min(1f, v));
            } catch (Throwable th) {
                return lo;
            }
        }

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


        private int moonColor() {
            int base = blend(VG_CREAM, VG_CHROME, 0.35f + 0.25f * (float) Math.sin(t * 0.3f));
            int out = blend(base, 0xFF8E120B, blood * 0.85f);
            return blend(out, 0xFF3E7FBE, blue * 0.80f);
        }

        private void drawNight(Canvas c, int w, int h) {
            if (skyTex == null || skyTex.getWidth() != w || skyTex.getHeight() != h) bakeSky(w, h);
            if (skyTex != null) c.drawBitmap(skyTex, 0, 0, null);

            // 近层粗笔触缓缓漂移，形成「会动的油画」
            if (skyNear != null) {
                float dx = (float) Math.sin(t * 0.11f) * w * 0.012f;
                float dy = (float) Math.cos(t * 0.085f) * h * 0.010f;
                mtx.reset();
                mtx.postScale(2.05f, 2.05f);
                mtx.postRotate((float) Math.sin(t * 0.05f) * 0.9f, w * 0.5f, h * 0.5f);
                mtx.postTranslate(-w * 0.025f + dx, -h * 0.025f + dy);
                bmpPaint.setAlpha(150);
                c.drawBitmap(skyNear, mtx, bmpPaint);
                bmpPaint.setAlpha(255);
            }

            if (blood > 0.01f) {
                fill.setStyle(Paint.Style.FILL);
                fill.setColor(withAlpha(0xFF620D08, (int) (116 * blood)));
                c.drawRect(0, 0, w, h, fill);
            }
            if (blue > 0.01f) {
                fill.setStyle(Paint.Style.FILL);
                fill.setColor(withAlpha(0xFF0E2E52, (int) (128 * blue)));
                c.drawRect(0, 0, w, h, fill);
            }

            // 会动的笔触：漩涡、气流长笔，全部慢慢流淌
            swirl(c, w * 0.185f, h * 0.285f, Math.min(w, h) * 0.245f, t * 6.5f, 0);
            swirl(c, w * 0.815f, h * 0.760f, Math.min(w, h) * 0.275f, -t * 5.6f, 1);
            swirl(c, w * 0.090f, h * 0.815f, Math.min(w, h) * 0.155f, t * 5.0f, 0);
            swirl(c, w * 0.885f, h * 0.235f, Math.min(w, h) * 0.175f, -t * 5.2f, 1);
            flowStrokes(c, w, h);

            glow.setShader(new LinearGradient(0, 0, 0, h * 0.24f,
                    new int[]{0xA8000000, 0x00000000}, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h * 0.24f, glow);
            glow.setShader(new LinearGradient(0, h * 0.70f, 0, h,
                    new int[]{0x00000000, 0xBE000000}, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, h * 0.70f, w, h, glow);
            glow.setShader(null);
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

        private void prepareVortices(int w, int h) {
            float u2 = Math.min(w, h);
            vx4[0] = w * 0.185f; vy4[0] = h * 0.285f; vr4[0] = u2 * 0.235f; vs4[0] = 1f;
            vx4[1] = w * 0.815f; vy4[1] = h * 0.760f; vr4[1] = u2 * 0.265f; vs4[1] = -1f;
            vx4[2] = w * 0.090f; vy4[2] = h * 0.815f; vr4[2] = u2 * 0.150f; vs4[2] = 1f;
            vx4[3] = w * 0.885f; vy4[3] = h * 0.235f; vr4[3] = u2 * 0.165f; vs4[3] = -1f;
        }

        /** 梵高式的流场：四个涡旋的切向速度叠加，再给一点整体横向漂移。 */
        private float[] fieldAt(float x, float y) {
            float dx0 = 1.0f, dy0 = 0.12f;
            for (int i = 0; i < 4; i++) {
                float dx = x - vx4[i], dy = y - vy4[i];
                float r = (float) Math.sqrt(dx * dx + dy * dy) + 1f;
                float f = (float) Math.exp(-r / vr4[i]) * 2.6f * vs4[i];
                dx0 += (-dy / r) * f;
                dy0 += (dx / r) * f;
            }
            fv[0] = dx0;
            fv[1] = dy0;
            return fv;
        }

        /** 梵高调色带：0=夜蓝，0.5=青蓝，1=铬黄奶油。 */
        private int vgBand(float warm) {
            float k = sat(warm);
            if (k < 0.46f) return blend(VG_DEEP, VG_COBALT, k / 0.46f);
            if (k < 0.74f) return blend(VG_COBALT, VG_BLUE, (k - 0.46f) / 0.28f);
            if (k < 0.87f) return blend(VG_BLUE, VG_LIGHT, (k - 0.74f) / 0.13f);
            if (k < 0.95f) return blend(VG_LIGHT, VG_CREAM, (k - 0.87f) / 0.08f);
            return blend(VG_CREAM, VG_CHROME, (k - 0.95f) / 0.05f);
        }


        /** 某点的暖度：靠近月亮、靠近亮星的地方才转黄，其余全是蓝。 */
        private float starWarm(float x, float y) {
            float dx = x - mcx, dy = y - mcy;
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            float wm = sat(1f - d / (mrr * 3.1f));
            wm = wm * wm;
            float ws = 0f;
            for (int i = 0; i < 14; i += 2) {
                float sx = dustX[i] * lastW, sy = dustY[i] * lastH * 0.90f;
                float ex = x - sx, ey = y - sy;
                float s2 = (float) Math.sqrt(ex * ex + ey * ey);
                float k = sat(1f - s2 / (u * 0.42f));
                if (k > ws) ws = k;
            }
            return sat(wm * 0.80f + ws * 0.50f);
        }


        /**
         * 一笔真正的油彩：主体 + 刷毛分层 + 受光边 + 背光边 + 末端积料。
         */
        private void oil(Canvas cv, Path pa, float x0, float y0, float cx1, float cy1,
                         float ex, float ey, float wd, int col, int alpha, int seed,
                         int hairs, boolean blob) {
            float dx = ex - x0, dy = ey - y0;
            float ln = (float) Math.sqrt(dx * dx + dy * dy) + 0.001f;
            float nx = -dy / ln, ny = dx / ln;

            oilP.setStyle(Paint.Style.STROKE);
            oilP.setStrokeCap(Paint.Cap.ROUND);
            pa.reset();
            pa.moveTo(x0, y0);
            pa.quadTo(cx1, cy1, ex, ey);
            oilP.setStrokeWidth(wd);
            oilP.setColor(withAlpha(col, alpha));
            cv.drawPath(pa, oilP);

            for (int k = 0; k < hairs; k++) {
                float r1 = (k + 1f) / (hairs + 1f) - 0.5f;
                float off = r1 * wd * 1.05f;
                int c2 = (k % 2 == 0)
                        ? blend(col, 0xFFFFFFFF, 0.09f + 0.05f * (k % 3))
                        : blend(col, 0xFF0A0A0A, 0.11f + 0.07f * (k % 3));
                oilP.setStrokeWidth(Math.max(0.7f, wd / (hairs * 1.7f)));
                oilP.setColor(withAlpha(c2, (int) (alpha * (0.50f + 0.30f * (((k * 7 + seed) % 4) / 3f)))));
                pa.reset();
                pa.moveTo(x0 + nx * off * 0.55f, y0 + ny * off * 0.55f);
                pa.quadTo(cx1 + nx * off, cy1 + ny * off, ex + nx * off * 0.70f, ey + ny * off * 0.70f);
                cv.drawPath(pa, oilP);
            }

            oilP.setStrokeWidth(Math.max(0.7f, wd * 0.24f));
            oilP.setColor(withAlpha(blend(col, 0xFFFFFFFF, 0.40f), (int) (alpha * 0.80f)));
            pa.reset();
            pa.moveTo(x0 - nx * wd * 0.40f, y0 - ny * wd * 0.40f);
            pa.quadTo(cx1 - nx * wd * 0.40f, cy1 - ny * wd * 0.40f, ex - nx * wd * 0.32f, ey - ny * wd * 0.32f);
            cv.drawPath(pa, oilP);

            oilP.setStrokeWidth(Math.max(0.7f, wd * 0.20f));
            oilP.setColor(withAlpha(blend(col, 0xFF000000, 0.48f), (int) (alpha * 0.52f)));
            pa.reset();
            pa.moveTo(x0 + nx * wd * 0.44f, y0 + ny * wd * 0.44f);
            pa.quadTo(cx1 + nx * wd * 0.44f, cy1 + ny * wd * 0.44f, ex + nx * wd * 0.34f, ey + ny * wd * 0.34f);
            cv.drawPath(pa, oilP);

            if (blob) {
                oilP.setStyle(Paint.Style.FILL);
                oilP.setColor(withAlpha(blend(col, 0xFFFFFFFF, 0.28f), (int) (alpha * 0.55f)));
                cv.drawCircle(ex, ey, wd * 0.40f, oilP);
            }
        }

        private void bakeSky(int w, int h) {
            if (w <= 0 || h <= 0) return;
            lastW = w;
            lastH = h;
            if (skyTex != null) skyTex.recycle();
            skyTex = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(skyTex);
            prepareVortices(w, h);

            // 《星月夜》底色：藏青 → 群青 → 深海蓝
            glow.setShader(new LinearGradient(0, 0, 0, h,
                    new int[]{0xFF081530, 0xFF14325E, 0xFF0A1C38, 0xFF040C1A},
                    new float[]{0f, 0.32f, 0.70f, 1f}, Shader.TileMode.CLAMP));
            cv.drawRect(0, 0, w, h, glow);
            glow.setShader(null);
            // 先铺几条大范围亮带/暗带，做出星月夜那种起伏的光带
            Path bzp = new Path();
            Paint bandP = new Paint(Paint.ANTI_ALIAS_FLAG);
            bandP.setStyle(Paint.Style.STROKE);
            bandP.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < 7; i++) {
                int q1 = bh(i + 311, 17), q2 = bh(i + 311, 31);
                float y = h * (0.06f + i * 0.135f);
                float bw = h * (0.050f + (q1 % 100) / 100f * 0.065f);
                int col = (i % 2 == 0) ? blend(VG_BLUE, VG_LIGHT, 0.42f)
                        : blend(VG_DEEP, VG_ULTRA, 0.60f);
                bandP.setShader(new LinearGradient(0, y - bw * 1.6f, 0, y + bw * 1.6f,
                        new int[]{withAlpha(col, 0), withAlpha(col, 62), withAlpha(col, 0)},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                bandP.setStrokeWidth(bw * 2.4f);
                float wob = h * 0.045f;
                bzp.reset();
                bzp.moveTo(-w * 0.05f, y);
                bzp.quadTo(w * 0.33f, y - wob * ((q2 % 2 == 0) ? 1f : -1f), w * 0.66f, y + wob * 0.55f);
                bzp.quadTo(w * 0.86f, y + wob, w * 1.05f, y - wob * 0.4f);
                cv.drawPath(bzp, bandP);
            }
            bandP.setShader(null);

            Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG);
            bp.setStyle(Paint.Style.STROKE);
            bp.setStrokeCap(Paint.Cap.ROUND);
            Path pa = new Path();

            // 主笔触：沿流场拉长的厚油彩，蓝为主，只有月亮和亮星周围转奶油黄
            int n = 2500;
            for (int i = 0; i < n; i++) {
                int h1 = bh(i, 3), h2 = bh(i, 7), h3 = bh(i, 13), h4 = bh(i, 21), h5 = bh(i, 31);
                float x = (h1 % 1000) / 1000f * w;
                float y = (h2 % 1000) / 1000f * h;
                float[] v = fieldAt(x, y);
                float ang = (float) Math.atan2(v[1], v[0]);
                float len = w * (0.042f + (h3 % 100) / 100f * 0.105f);
                float lw = w * (0.0040f + (h4 % 100) / 100f * 0.0105f);
                int baseCol = vgBand(starWarm(x, y) + (h5 % 100) / 100f * 0.14f - 0.05f);
                if ((h5 % 17) == 0) baseCol = blend(baseCol, VG_CREAM, 0.55f);
                if ((h5 % 29) == 0) baseCol = blend(baseCol, VG_TEAL, 0.45f);
                float bend = ((h3 & 1) == 0 ? 1f : -1f) * 0.26f;
                float ex = x + (float) Math.cos(ang) * len, ey = y + (float) Math.sin(ang) * len;
                float mx1 = (x + ex) * 0.5f - (float) Math.sin(ang) * len * bend;
                float my1 = (y + ey) * 0.5f + (float) Math.cos(ang) * len * bend;
                int hairs = (lw > w * 0.0068f) ? 4 : 2;
                oil(cv, pa, x, y, mx1, my1, ex, ey, lw, baseCol, 132 + (h5 % 96), i, hairs, true);
            }

            // 补缝短笔：把底子铺满，别留平的色块
            for (int i = 0; i < 1800; i++) {
                int h1 = bh(i + 9001, 5), h2 = bh(i + 9001, 11), h3 = bh(i + 9001, 19), h4 = bh(i + 9001, 37);
                float x = (h1 % 1000) / 1000f * w;
                float y = (h2 % 1000) / 1000f * h;
                float[] v = fieldAt(x, y);
                float ang = (float) Math.atan2(v[1], v[0]) + ((h4 % 2 == 0) ? 0.10f : -0.10f);
                float len = w * (0.012f + (h3 % 100) / 100f * 0.032f);
                int col = vgBand(starWarm(x, y) + (h4 % 100) / 100f * 0.12f - 0.05f);
                float lw2 = w * (0.0026f + (h4 % 100) / 100f * 0.0042f);
                float ex2 = x + (float) Math.cos(ang) * len;
                float ey2 = y + (float) Math.sin(ang) * len;
                oil(cv, pa, x, y, (x + ex2) * 0.5f, (y + ey2) * 0.5f, ex2, ey2,
                        lw2, col, 96 + (h3 % 110), i, 1, false);
            }

            // 每颗亮星外圈几十道奶油黄厚笔，梵高的星星都是一团一团的
            for (int i = 0; i < 14; i++) {
                float sx = dustX[i] * w, sy = dustY[i] * h * 0.90f;
                float sr = Math.min(w, h) * (0.030f + (i % 4) * 0.013f);
                for (int k = 0; k < 18; k++) {
                    int q1 = bh(i * 31 + k, 17), q2 = bh(i * 31 + k, 29), q3 = bh(i * 31 + k, 43);
                    float a = (q1 % 3600) / 10f * 0.0174533f;
                    float r1 = sr * (0.34f + (q2 % 100) / 100f * 0.90f);
                    float r2 = r1 + sr * (0.22f + (q3 % 60) / 60f * 0.55f);
                    float qx1 = sx + (float) Math.cos(a) * r1, qy1 = sy + (float) Math.sin(a) * r1 * 0.92f;
                    float qx2 = sx + (float) Math.cos(a) * r2, qy2 = sy + (float) Math.sin(a) * r2 * 0.92f;
                    oil(cv, pa, qx1, qy1, (qx1 + qx2) * 0.5f, (qy1 + qy2) * 0.5f, qx2, qy2,
                            sr * (0.10f + (q2 % 40) / 40f * 0.16f),
                            blend(VG_CHROME, VG_CREAM, (q1 % 100) / 100f), 72 + (q3 % 66), k, 2, true);
                }
                for (int k = 0; k < 3; k++) {
                    float rr2 = sr * (0.55f + 0.30f * k);
                    vRect.set(sx - rr2, sy - rr2 * 0.92f, sx + rr2, sy + rr2 * 0.92f);
                    bp.setStrokeWidth(sr * (0.16f - k * 0.03f));
                    bp.setColor(withAlpha(blend(VG_CHROME, VG_CREAM, 0.5f), 60 - k * 12));
                    cv.drawArc(vRect, (k * 97) % 360, 64f + k * 28f, false, bp);
                }
            }

            grain.setStyle(Paint.Style.FILL);
            grain.setColorFilter(null);
            grain.setAlpha(15);
            cv.drawRect(0, 0, w, h, grain);
            grain.setAlpha(11);

            // 画布经纬纹，画面才有布面颗粒
            Paint cloth = new Paint();
            cloth.setStyle(Paint.Style.STROKE);
            cloth.setStrokeWidth(Math.max(1f, dp(0.8f)));
            float gap = Math.max(3f, dp(3.2f));
            cloth.setColor(0x0DFFFFFF);
            for (float xx = 0; xx < w; xx += gap) cv.drawLine(xx, 0, xx, h, cloth);
            cloth.setColor(0x0B000000);
            for (float yy = 0; yy < h; yy += gap) cv.drawLine(0, yy, w, yy, cloth);

            // 近层：半分辨率的粗笔触，叠在上面慢慢漂，做出「油画在流淌」
            int nw = Math.max(64, w / 2), nh = Math.max(64, h / 2);
            if (skyNear != null) skyNear.recycle();
            skyNear = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888);
            Canvas nc = new Canvas(skyNear);
            nc.scale(0.5f, 0.5f);
            for (int i = 0; i < 680; i++) {
                int h1 = bh(i + 4242, 7), h2 = bh(i + 4242, 13), h3 = bh(i + 4242, 23), h4 = bh(i + 4242, 41);
                float x = (h1 % 1000) / 1000f * w;
                float y = (h2 % 1000) / 1000f * h;
                float[] v = fieldAt(x, y);
                float ang = (float) Math.atan2(v[1], v[0]);
                float len = w * (0.070f + (h3 % 100) / 100f * 0.135f);
                int col = vgBand(starWarm(x, y) + (h4 % 100) / 100f * 0.10f);
                bp.setColor(withAlpha(col, 44 + (h3 % 66)));
                bp.setStrokeWidth(w * (0.010f + (h4 % 100) / 100f * 0.017f));
                float ex = x + (float) Math.cos(ang) * len, ey = y + (float) Math.sin(ang) * len;
                pa.reset();
                pa.moveTo(x, y);
                pa.quadTo((x + ex) * 0.5f - (float) Math.sin(ang) * len * 0.30f,
                        (y + ey) * 0.5f + (float) Math.cos(ang) * len * 0.30f, ex, ey);
                nc.drawPath(pa, bp);
            }
        }


        /** 把月亮拆成一笔一笔的油彩：同心弧 + 环山 + 放射短线，共 210 笔。 */
        /** 月亮拆成 260 笔短而厚的油彩，围着四个局部涡心堆出来。 */
        /** 月亮拆成 460 笔：前 140 笔是铺满盘面的厚底，其余围着六个涡心堆细节。 */
        private void buildMoonStrokes() {
            moonN = 460;
            mPx = new float[moonN];
            mPy = new float[moonN];
            mL = new float[moonN];
            mAng = new float[moonN];
            mBend = new float[moonN];
            mW = new float[moonN];
            mPh = new float[moonN];
            mD = new float[moonN];
            mCol = new int[moonN];

            float[] ox = new float[6], oy = new float[6], or = new float[6];
            for (int v = 0; v < 6; v++) {
                int q1 = bh(v + 501, 13), q2 = bh(v + 501, 29), q3 = bh(v + 501, 47);
                ox[v] = ((q1 % 1000) / 1000f - 0.5f) * 1.10f;
                oy[v] = ((q2 % 1000) / 1000f - 0.5f) * 1.10f;
                or[v] = 0.26f + (q3 % 100) / 100f * 0.32f;
            }

            for (int i = 0; i < moonN; i++) {
                int h1 = bh(i + 77, 11), h2 = bh(i + 77, 23), h3 = bh(i + 77, 37);
                int h4 = bh(i + 77, 53), h5 = bh(i + 77, 71), h6 = bh(i + 77, 89);
                float px, py;
                if (i < 140) {
                    // 底层：位置铺满整个盘面，笔大、料厚
                    px = ((h1 % 1000) / 1000f - 0.5f) * 1.86f;
                    py = ((h2 % 1000) / 1000f - 0.5f) * 1.86f;
                    mL[i] = 0.34f + (h3 % 100) / 100f * 0.30f;
                    mAng[i] = (h4 % 3600) / 10f;
                    mW[i] = 0.090f + (h5 % 100) / 100f * 0.080f;
                    mBend[i] = ((h6 % 100) / 100f - 0.5f) * 0.30f;
                    mCol[i] = 3 + (h5 % 3);
                    mD[i] = (i / 140f) * 0.34f;
                    mPh[i] = (h3 % 1000) / 1000f * 6.283f;
                } else {
                    int v = i % 6;
                    px = ox[v] + ((h1 % 1000) / 1000f - 0.5f) * or[v] * 2.2f;
                    py = oy[v] + ((h2 % 1000) / 1000f - 0.5f) * or[v] * 2.2f;
                    float tang = (float) Math.toDegrees(Math.atan2(py - oy[v], px - ox[v])) + 90f;
                    mAng[i] = tang + ((h4 % 100) / 100f - 0.5f) * 110f;
                    mL[i] = 0.12f + (h3 % 100) / 100f * 0.30f;
                    mW[i] = 0.026f + (h6 % 100) / 100f * 0.066f;
                    mBend[i] = ((h5 % 100) / 100f - 0.5f) * 0.55f;
                    mCol[i] = h1 % 6;
                    mPh[i] = (h3 % 1000) / 1000f * 6.283f;
                }
                float rr2 = (float) Math.sqrt(px * px + py * py);
                if (rr2 > 0.95f) {
                    px = px / rr2 * 0.95f;
                    py = py / rr2 * 0.95f;
                    rr2 = 0.95f;
                }
                mPx[i] = px;
                mPy[i] = py;
                if (i >= 140) mD[i] = 0.34f + sat(rr2 * 0.60f + (i % 9) * 0.007f) * 0.64f;
            }
        }




        /** 一圈圈不闭合的弧，拼出梵高那种旋涡笔触。 */
        /** 一圈圈不闭合的弧，拼出梵高那种旋涡笔触。 */
        /** 一圈圈错开的短弧，沿半径逐渐偏移，拼出梵高的螺旋笔触带。 */
        private void swirl(Canvas c, float x, float y, float rad, float rot, int variant) {
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < 21; i++) {
                float k = i / 21f;
                float r = rad * (0.10f + 0.90f * k);
                float st = rot * (1f + 0.55f * k) + variant * 40f + (float) Math.sin(t * 0.7f + i) * 7f;
                float sweep = 24f + 64f * (1f - k) + (i % 3) * 15f;
                vRect.set(x - r, y - r * 0.78f, x + r, y + r * 0.78f);
                line.setStrokeWidth(dp(1.6f) + dp(4.8f) * (1f - k));
                int cc;
                if (i % 3 == 0) cc = blend(VG_CREAM, 0xFFB33A1E, blood);
                else if (i % 3 == 1) cc = blend(VG_LIGHT, 0xFF7FA8D8, blood * 0.4f);
                else cc = blend(VG_COBALT, 0xFF8D2A18, blood);
                line.setColor(withAlpha(cc, (int) Math.min(182, (132 - i * 4) * (0.55f + 0.45f * starI))));
                c.drawArc(vRect, st, sweep, false, line);
            }
            line.setStrokeCap(Paint.Cap.BUTT);
        }



        /** 横贯天空的长笔触，像星月夜里的气流。 */
        /** 横贯天空的长笔触，像星月夜里的气流，一直缓缓推着走。 */
        private void flowStrokes(Canvas c, int w, int h) {
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            int flowC = blend(VG_LIGHT, 0xFFB44526, blood);
            int warmC = blend(VG_CREAM, 0xFFC25A2A, blood);
            for (int row = 0; row < 9; row++) {
                float y = h * (0.10f + 0.098f * row);
                float amp = h * 0.015f;
                float ph = t * 0.42f + row * 1.1f;
                for (int k = 0; k < 7; k++) {
                    float x0 = w * (k / 7f) - w * 0.03f;
                    float x1 = x0 + w * 0.255f;
                    float ym = (x0 + x1) * 0.5f;
                    flowPath.reset();
                    flowPath.moveTo(x0, y + (float) Math.sin(ph + k) * amp);
                    flowPath.quadTo(ym, y - amp * 2.6f, x1, y + (float) Math.sin(ph + k + 1.6f) * amp);
                    line.setStrokeWidth(dp(1.8f) + dp(2.6f) * ((row + k) % 3));
                    line.setColor(withAlpha(flowC, (int) (44 + 30 * starI)));
                    c.drawPath(flowPath, line);

                    for (int d = 0; d < 6; d++) {
                        float dx = x0 + (x1 - x0) * (d / 6f + 0.04f);
                        float dy = y + (float) Math.sin(ph + k + d * 0.7f) * amp * 1.8f;
                        line.setStrokeWidth(dp(1.8f) + dp(2.6f) * ((d + row) % 3));
                        line.setColor(withAlpha((d + row) % 4 == 0 ? warmC : flowC,
                                (int) ((26 + 20 * starI) * (0.6f + 0.4f * ((d + row) % 2)))));
                        c.drawLine(dx, dy, dx + su(0.034f), dy - su(0.012f), line);
                    }
                }
            }
            line.setStrokeCap(Paint.Cap.BUTT);
        }


        private void drawStars(Canvas c, int w, int h) {
            int cream = blend(0xFFF7EDB8, 0xFFFFC0A0, blood);
            fill.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 14; i++) {
                float x = dustX[i] * w, y = dustY[i] * h * 0.90f;
                float r = Math.min(w, h) * (0.0060f + (i % 4) * 0.0030f);
                float tw = 0.55f + 0.45f * (float) Math.sin(t * (0.7f + (i % 5) * 0.18f) + dustP[i] * 6f);
                float vis = tw * starI;
                for (int k = 3; k >= 1; k--) {
                    fill.setColor(withAlpha(cream, (int) ((36 - k * 8) * vis)));
                    c.drawCircle(x, y, r * (1f + 0.60f * k), fill);
                }
                line.setStyle(Paint.Style.STROKE);
                line.setStrokeWidth(dp(2.0f));
                line.setColor(withAlpha(cream, (int) (52 * vis)));
                c.drawCircle(x, y, r * 1.58f, line);
                fill.setColor(withAlpha(blend(cream, 0xFFFFFFFF, 0.6f), (int) (245 * vis)));
                c.drawCircle(x, y, r, fill);
            }
            for (int i = 14; i < dustX.length; i++) {
                float tw = 0.4f + 0.6f * (float) Math.sin(t * (0.9f + (i % 6) * 0.2f) + dustP[i] * 4.4f);
                float x = dustX[i] * w, y = dustY[i] * h * 0.92f;
                fill.setColor(withAlpha(cream, (int) ((30 + 120 * tw) * starI)));
                c.drawCircle(x, y, dp(0.9f) + dp(1.2f) * ((i % 5) / 5f), fill);
            }
        }

        private void drawMoonHalo(Canvas c) {
            int col = moonColor();
            float dim = 1f - 0.82f * sat(iconFade * 1.1f);
            glow.setShader(new RadialGradient(mcx, mcy, mrr * 3.0f,
                    new int[]{withAlpha(col, (int) ((40 + 46 * blood) * dim)),
                            withAlpha(col, (int) (14 * dim)), 0x00000000},
                    new float[]{0.30f, 0.60f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(mcx, mcy, mrr * 3.0f, glow);
            glow.setShader(null);

            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            for (int k = 1; k <= 5; k++) {
                float r = mrr * (1.14f + 0.19f * k);
                vRect.set(mcx - r, mcy - r * 0.94f, mcx + r, mcy + r * 0.94f);
                line.setStrokeWidth(dp(2.2f) + dp(3.4f) * (1f - k / 6f));
                line.setColor(withAlpha(col, (int) Math.min(140, (78 - k * 9) * (0.55f + 0.45f * starI))));
                float st = k * 41f + t * (k % 2 == 0 ? 5f : -5f);
                c.drawArc(vRect, st, 320f - k * 26f, false, line);
            }
            line.setStrokeCap(Paint.Cap.BUTT);
        }

        /** 干净的月面：柔光球体 + 月海暗斑 + 极淡的圆周笔纹，月相/血月/蓝月照旧。 */
        private void drawMoon(Canvas c) {
            float rr = mrr;
            if (rr <= 0) return;
            moonPath.reset();
            moonPath.addCircle(mcx, mcy, rr, Path.Direction.CW);
            float readyT = (state == Gate.READY) ? 1f : 0f;
            iconFade += (readyT - iconFade) * 0.022f;
            float eclipse = sat(iconFade * 1.18f);
            float vis = sat(moonInk * 1.6f);
            if (vis <= 0.01f) return;
            c.save();
            c.clipPath(moonPath);

            int core = blend(0xFFFCF6E2, 0xFFFFC9AC, blood * 0.85f);
            int mid = blend(0xFFF2E2B4, 0xFFE07C4C, blood * 0.85f);
            int rim = blend(0xFFC7A463, 0xFF8E1F12, blood * 0.85f);
            if (blue > 0.01f) {
                core = blend(core, 0xFFE8F2FF, blue * 0.80f);
                mid = blend(mid, 0xFFA9C9EC, blue * 0.75f);
                rim = blend(rim, 0xFF2C5A93, blue * 0.75f);
            }

            glow.setShader(new RadialGradient(mcx - rr * 0.26f, mcy - rr * 0.30f, rr * 1.62f,
                    new int[]{withAlpha(core, (int) (250 * vis)), withAlpha(mid, (int) (246 * vis)),
                            withAlpha(rim, (int) (238 * vis))},
                    new float[]{0f, 0.74f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(mcx, mcy, rr, glow);
            glow.setShader(null);

            for (int i = 0; i < 5; i++) {
                int q1 = bh(i + 911, 19), q2 = bh(i + 911, 31), q3 = bh(i + 911, 43);
                float ox = ((q1 % 1000) / 1000f - 0.5f) * 1.10f;
                float oy = ((q2 % 1000) / 1000f - 0.5f) * 1.10f;
                float orr = rr * (0.22f + (q3 % 100) / 100f * 0.26f);
                glow.setShader(new RadialGradient(mcx + ox * rr, mcy + oy * rr, orr,
                        new int[]{withAlpha(blend(rim, mid, 0.50f), (int) (74 * vis)), 0x00000000},
                        new float[]{0f, 1f}, Shader.TileMode.CLAMP));
                c.drawCircle(mcx + ox * rr, mcy + oy * rr, orr, glow);
                glow.setShader(null);
            }

            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < 26; i++) {
                int q1 = bh(i + 733, 17), q2 = bh(i + 733, 37);
                float r = rr * (0.16f + 0.80f * (i / 26f));
                float st = (q1 % 3600) / 10f + t * (i % 2 == 0 ? 2.4f : -2.4f);
                float sweep = 26f + (q2 % 100) * 0.9f;
                vRect.set(mcx - r, mcy - r, mcx + r, mcy + r);
                line.setStrokeWidth(Math.max(dp(1.4f), rr * 0.020f));
                boolean light = (i % 3) != 0;
                line.setColor(withAlpha(light ? blend(core, VG_WHITE, 0.35f) : blend(rim, mid, 0.55f),
                        (int) ((light ? 26 : 20) * vis)));
                c.drawArc(vRect, st, sweep, false, line);
            }
            line.setStrokeCap(Paint.Cap.BUTT);

            glow.setShader(new RadialGradient(mcx, mcy, rr,
                    new int[]{0x00000000, 0x00000000, withAlpha(0xFF120A04, (int) (120 * vis))},
                    new float[]{0f, 0.80f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(mcx, mcy, rr, glow);
            glow.setShader(null);

            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(Math.max(dp(1.2f), rr * 0.014f));
            line.setColor(withAlpha(blend(core, 0xFFFFFFFF, 0.7f), (int) (150 * vis)));
            c.drawCircle(mcx, mcy, rr * 0.995f, line);

            // 月相：柔边地影吞掉暗侧，边缘过渡而不是刀切
            if (illum < 0.995f) {
                float sr = rr * 1.04f;
                float sx = mcx - 2f * rr * illum;
                int sdark = blend(0xFF05080F, 0xFF1C0B06, blood * 0.38f);
                glow.setShader(new RadialGradient(sx, mcy, sr,
                        new int[]{withAlpha(sdark, 252), withAlpha(sdark, 250),
                                withAlpha(sdark, 176), withAlpha(sdark, 0)},
                        new float[]{0f, 0.90f, 0.968f, 1f}, Shader.TileMode.CLAMP));
                c.drawCircle(sx, mcy, sr, glow);
                glow.setShader(null);
            }

            // 月全食：地影从左侧压过来，把月亮一点点吞掉
            if (eclipse > 0.004f) {
                float ex = mcx - rr * 1.52f + eclipse * 2.90f * rr;
                float er = rr * 1.34f;
                glow.setShader(new RadialGradient(ex, mcy, er,
                        new int[]{withAlpha(0xFF120704, 244), withAlpha(0xFF3E1509, 208),
                                withAlpha(0xFF6B2A10, 110), 0x00000000},
                        new float[]{0f, 0.58f, 0.84f, 1f}, Shader.TileMode.CLAMP));
                c.drawCircle(ex, mcy, er, glow);
                glow.setShader(null);
            }

            c.restore();

            // 边缘羽化，避免像贴纸
            glow.setShader(new RadialGradient(mcx, mcy, rr * 1.06f,
                    new int[]{withAlpha(core, (int) (150 * vis * (1f - eclipse))), withAlpha(core, (int) (60 * vis * (1f - eclipse))), 0x00000000},
                    new float[]{0f, 0.86f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(mcx, mcy, rr * 1.06f, glow);
            glow.setShader(null);

            // 全食之后：APP 图标从暗里亮起来，整个取代月亮
            float ia = sat((iconFade - 0.26f) / 0.74f);
            if (ia > 0.008f) {
                loadAppIcon();
                if (appIcon != null) {
                    // 月亮先退成夜空，再让图标亮起来
                    float da = sat((iconFade - 0.34f) / 0.66f);
                    if (da > 0.01f) {
                        glow.setShader(new RadialGradient(mcx, mcy, rr * 1.18f,
                                new int[]{withAlpha(0xFF060A12, (int) (250 * da)),
                                        withAlpha(0xFF060A12, (int) (242 * da)), 0x00000000},
                                new float[]{0f, 0.84f, 1f}, Shader.TileMode.CLAMP));
                        c.drawCircle(mcx, mcy, rr * 1.18f, glow);
                        glow.setShader(null);
                    }
                    float is = rr * 2.10f * (0.88f + 0.12f * ia);
                    float breathe = 1f + 0.016f * (float) Math.sin(t * 1.15f);
                    glow.setShader(new RadialGradient(mcx, mcy, is * 0.90f,
                            new int[]{withAlpha(0xFFEAF2FF, (int) (172 * ia)),
                                    withAlpha(0xFFAFCDEF, (int) (72 * ia)), 0x00000000},
                            new float[]{0.18f, 0.56f, 1f}, Shader.TileMode.CLAMP));
                    c.drawCircle(mcx, mcy, is * 0.90f, glow);
                    glow.setShader(null);
                    float half = is * 0.5f * breathe;
                    iconRect.set(mcx - half, mcy - half, mcx + half, mcy + half);
                    iconP.setAlpha((int) (255 * ia));
                    c.drawBitmap(appIcon, null, iconRect, iconP);
                }
            }
        }

        private void loadAppIcon() {
            if (appIcon != null) return;
            try {
                android.graphics.drawable.Drawable d =
                        getContext().getPackageManager().getApplicationIcon(getContext().getPackageName());
                int sz = 360;
                Bitmap bm = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888);
                Canvas bc = new Canvas(bm);
                d.setBounds(0, 0, sz, sz);
                d.draw(bc);
                appIcon = bm;
            } catch (Throwable th) {
                appIcon = null;
            }
        }



        private int moonStrokeColor(int i) {
            int base;
            int k = mCol == null ? (i % 6) : mCol[i];
            if (k == 0) base = VG_WHITE;
            else if (k == 1) base = blend(VG_CREAM, VG_CHROME, 0.70f);
            else if (k == 2) base = VG_CHROME;
            else if (k == 3) base = blend(VG_CREAM, VG_AMBER, 0.55f);
            else if (k == 4) base = blend(VG_CREAM, VG_WHITE, 0.45f);
            else base = blend(VG_CHROME, VG_AMBER, 0.45f);
            int out = blend(base, 0xFF8E120B, blood * 0.82f);
            return blend(out, 0xFF2E69A8, blue * 0.78f);
        }


        /** 软边暗斑：三层同心圆做羽化，避免硬边贴片感。 */
        private void softBlob(Canvas c, float x, float y, float r, int col, int a) {
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(withAlpha(col, a / 3));
            c.drawCircle(x, y, r, fill);
            fill.setColor(withAlpha(col, a / 3));
            c.drawCircle(x, y, r * 0.82f, fill);
            fill.setColor(withAlpha(col, a / 3));
            c.drawCircle(x, y, r * 0.62f, fill);
        }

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

        private void drawHorizon(Canvas c, int w) {            // 极淡的地平线，只负责把画面压住，不再有潮水
            int col = blend(0xFF9FB3CC, 0xFFB3261E, blood);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(dp(1.1f));
            line.setColor(withAlpha(col, 46));
            c.drawLine(0, cy + R * 1.28f, w, cy + R * 1.28f, line);
            line.setStrokeWidth(dp(0.8f));
            line.setColor(withAlpha(col, 22));
            c.drawLine(0, cy + R * 1.34f, w, cy + R * 1.34f, line);
        }

        private void drawMeteors(Canvas c, int w, int h) {
            if (meteorI <= 0.015f) return;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < 14; i++) {
                float per = 1.5f + (i % 6) * 0.45f;
                float ph = ((t * (0.9f + (i % 4) * 0.14f) + i * 0.41f) % per) / per;
                float sx0 = ((i * 211) % 1000) / 1000f * w * 1.15f - w * 0.12f;
                float sy0 = ((i * 131) % 1000) / 1000f * h * 0.62f;
                float len = su(0.085f) * (0.75f + (i % 3) * 0.4f);
                float x = sx0 + ph * w * 0.85f;
                float y = sy0 + ph * h * 0.50f;
                float a = (float) Math.sin(Math.PI * ph) * meteorI;
                if (a <= 0.02f) continue;
                line.setStrokeWidth(dp(2.0f));
                line.setColor(withAlpha(0xFFFFFFFF, (int) (a * 210)));
                c.drawLine(x, y, x - len * 0.80f, y - len * 0.46f, line);
                line.setStrokeWidth(dp(1.0f));
                line.setColor(withAlpha(0xFF9EC4FF, (int) (a * 70)));
                c.drawLine(x - len * 0.80f, y - len * 0.46f, x - len * 1.55f, y - len * 0.90f, line);
            }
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

        private void drawDust(Canvas c, int w, int h) {
            fill.setStyle(Paint.Style.FILL);
            for (int i = 0; i < dustX.length; i++) {
                float a = 0.10f + 0.30f * (0.5f + 0.5f * (float) Math.sin(t * 0.7f + dustP[i]));
                float x = dustX[i] * w + (float) Math.sin(t * 0.12f + dustP[i]) * dp(6);
                float y = dustY[i] * h + (float) Math.cos(t * 0.09f + dustP[i] * 1.3f) * dp(4);
                fill.setColor(withAlpha(0xFFFFFFFF, (int) (a * 90)));
                c.drawCircle(x, y, dp(0.9f), fill);
            }
        }

        /** 浪潮：上/下各三条，围绕中线翻涌。 */
        private void drawWaves(Canvas c, int w, int h, boolean top) {
            int col = currentWave();
            for (int layer = 0; layer < 3; layer++) {
                float baseY = top
                        ? cy - R * (0.55f + layer * 0.42f)
                        : cy + R * (0.55f + layer * 0.42f);
                float amp = R * (0.055f + layer * 0.035f) * (state == RUN ? 1.7f : 1f);
                float speed = 0.55f + layer * 0.22f;
                float k = (2.1f - layer * 0.35f) / Math.max(1f, w);

                wave.reset();
                wave.moveTo(0, baseY);
                float stepX = Math.max(dp(6), w / 90f);
                for (float x = 0; x <= w; x += stepX) {
                    float y = baseY
                            + (float) Math.sin(x * k * 6.283f + t * speed) * amp
                            + (float) Math.sin(x * k * 13.1f - t * speed * 1.7f + layer) * amp * 0.45f;
                    wave.lineTo(x, y);
                }
                float endY = top ? 0 : h;
                wave.lineTo(w, endY);
                wave.lineTo(0, endY);
                wave.close();

                int baseAlpha = state == RUN ? 52 : 22;
                glow.setShader(new LinearGradient(0, top ? baseY - R * 0.2f : baseY + R * 0.2f, 0, endY,
                        new int[]{withAlpha(col, (int) (baseAlpha * 1.6f) ), withAlpha(col, 0)},
                        new float[]{0f, 1f}, Shader.TileMode.CLAMP));
                if (top) {
                    glow.setShader(new LinearGradient(0, endY, 0, baseY + R * 0.15f,
                            new int[]{withAlpha(col, 0), withAlpha(col, (int) (baseAlpha * 1.5f))},
                            new float[]{0f, 1f}, Shader.TileMode.CLAMP));
                }
                c.drawPath(wave, glow);
                glow.setShader(null);

                // 辐射噪点（贴在浪体里，跟着浪走）
                c.save();
                c.clipPath(wave);
                grain.setColorFilter(grainFilter(col));
                grain.setAlpha(state == RUN ? 17 : 11);
                c.drawRect(0, 0, w, h, grain);
                c.restore();

                // 辐射噪点（贴在浪体里，跟着浪走）
                c.save();
                c.clipPath(wave);
                grain.setColorFilter(grainFilter(col));
                grain.setAlpha(state == RUN ? 54 : 34);
                c.drawRect(0, 0, w, h, grain);
                c.restore();

                // 浪尖亮线
                line.setStyle(Paint.Style.STROKE);
                line.setStrokeWidth(dp(1.1f));
                line.setColor(withAlpha(col, 90 - layer * 22));
                wave.reset();
                boolean first = true;
                for (float x = 0; x <= w; x += stepX) {
                    float y = baseY
                            + (float) Math.sin(x * k * 6.283f + t * speed) * amp
                            + (float) Math.sin(x * k * 13.1f - t * speed * 1.7f + layer) * amp * 0.45f;
                    if (first) { wave.moveTo(x, y); first = false; } else wave.lineTo(x, y);
                }
                c.drawPath(wave, line);
            }
        }

        private void drawReactorGlow(Canvas c) {
            int col = reactorColor();
            glow.setShader(new RadialGradient(cx, cy, R * 1.05f,
                    new int[]{withAlpha(col, state == RUN ? 70 : 40), withAlpha(col, 0x00)},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, R * 1.05f, glow);
            glow.setShader(null);
        }

        private int reactorColor() {
            if (state == RUN && phase >= AutoSetup.P_BODY && phase <= AutoSetup.P_MODS) return RED;
            if (state == READY) return GOLD;
            return GOLD;
        }

        private void drawCenterLine(Canvas c, int w) {
            int col = currentLine();
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(dp(16));
            line.setColor(withAlpha(col, 12));
            c.drawLine(0, cy, w, cy, line);
            line.setStrokeWidth(dp(6));
            line.setColor(withAlpha(col, 26));
            c.drawLine(0, cy, w, cy, line);
            line.setStrokeWidth(dp(2.2f));
            line.setColor(withAlpha(col, 235));
            c.drawLine(0, cy, w, cy, line);

            // 两端收束的小三角，暗示「串联」
            line.setStrokeWidth(dp(1.4f));
            line.setColor(withAlpha(col, 120));
            float e = dp(8);
            Path pth = new Path();
            pth.moveTo(0, cy - e);
            pth.lineTo(e * 1.6f, cy);
            pth.lineTo(0, cy + e);
            c.drawPath(pth, line);
            pth.reset();
            pth.moveTo(w, cy - e);
            pth.lineTo(w - e * 1.6f, cy);
            pth.lineTo(w, cy + e);
            c.drawPath(pth, line);
        }

        private void drawReactor(Canvas c) {
            int col = reactorColor();
            float yaw = t * 0.38f;
            float pitch = 0.40f + 0.16f * (float) Math.sin(t * 0.23f);
            float roll = 0.10f * (float) Math.sin(t * 0.15f);

            float sY = (float) Math.sin(yaw), cY = (float) Math.cos(yaw);
            float sP = (float) Math.sin(pitch), cP = (float) Math.cos(pitch);
            float sR = (float) Math.sin(roll), cR = (float) Math.cos(roll);

            for (int i = 0; i < 12; i++) {
                // 顶点随时间呼吸，外层框架像在「重构」
                float breathe = 1f + 0.045f * (float) Math.sin(t * 1.35f + i * 0.9f);
                float x = vx[i] * breathe, y = vy[i] * breathe, z = vz[i] * breathe;

                float x1 = x * cY + z * sY;
                float z1 = -x * sY + z * cY;
                float y2 = y * cP - z1 * sP;
                float z2 = y * sP + z1 * cP;
                float x3 = x1 * cR - y2 * sR;
                float y3 = x1 * sR + y2 * cR;

                float persp = 1f / (1f - z2 * 0.20f);
                sx[i] = cx + x3 * R * persp;
                sy[i] = cy + y3 * R * persp;
                sz[i] = z2;
            }

            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            for (int[] e : edges) {
                float zAvg = (sz[e[0]] + sz[e[1]]) * 0.5f;
                int a = (int) (60 + 150 * (zAvg + 1f) * 0.5f);
                line.setStrokeWidth(dp(1.1f + 1.1f * (zAvg + 1f) * 0.5f));
                line.setColor(withAlpha(col, Math.min(235, a)));
                c.drawLine(sx[e[0]], sy[e[0]], sx[e[1]], sy[e[1]], line);
            }

            // 节点小圆点
            fill.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 12; i++) {
                int a = (int) (90 + 140 * (sz[i] + 1f) * 0.5f);
                fill.setColor(withAlpha(col, Math.min(255, a)));
                c.drawCircle(sx[i], sy[i], dp(2.1f) + dp(1.2f) * (sz[i] + 1f) * 0.5f, fill);
            }

            // 外层「翻转构造」方框：两圈，段与段交替亮起
            drawSquareRing(c, col, 1.34f, -t * 0.55f, 0.55f, 4, 0.0f);
            drawSquareRing(c, col, 1.52f, t * 0.80f, 0.42f, 6, 1.1f);

            // 内环
            line.setStrokeWidth(dp(1.2f));
            for (int ring = 0; ring < 2; ring++) {
                float rr = R * (0.30f + ring * 0.075f);
                float rot = t * (ring == 0 ? 0.9f : -1.3f);
                int seg = ring == 0 ? 3 : 4;
                line.setColor(withAlpha(col, 120 - ring * 40));
                Path pth = new Path();
                for (int i = 0; i <= 36; i++) {
                    float ang = rot + i * 6.283f / 36f;
                    float px = cx + (float) Math.cos(ang) * rr;
                    float py = cy + (float) Math.sin(ang) * rr;
                    if (i == 0) pth.moveTo(px, py); else pth.lineTo(px, py);
                }
                c.drawPath(pth, line);
            }

            // 核心
            float pulse = 0.85f + 0.15f * (float) Math.sin(t * (state == RUN ? 6.5f : 2.4f));
            float cr = R * 0.085f * pulse;
            glow.setShader(new RadialGradient(cx, cy, cr * 2.6f,
                    new int[]{withAlpha(col, 220), withAlpha(col, 60), withAlpha(col, 0)},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, cr * 2.6f, glow);
            glow.setShader(null);
            fill.setColor(withAlpha(0xFFFFFFFF, 210));
            c.drawCircle(cx, cy, cr * 0.42f, fill);
        }

        /** 外框：环上的方框，边按相位交替明灭，营造「不断翻转、重构」的感觉。 */
        private void drawSquareRing(Canvas c, int col, float radius, float rot, float tilt, int sides, float ph) {
            int n = sides;
            float[] px = new float[n], py = new float[n];
            float sT = (float) Math.sin(tilt), cT = (float) Math.cos(tilt);
            for (int i = 0; i < n; i++) {
                float ang = rot + i * 6.283f / n;
                float x = (float) Math.cos(ang) * radius;
                float y = (float) Math.sin(ang) * radius * 0.62f;
                // 绕 X 轴轻微倾斜 → 视觉上是个在翻的面
                float y2 = y * cT;
                float z2 = y * sT;
                float persp = 1f / (1f - z2 * 0.25f);
                px[i] = cx + x * R * persp;
                py[i] = cy + y2 * R * persp;
            }
            line.setStyle(Paint.Style.STROKE);
            for (int i = 0; i < n; i++) {
                int j = (i + 1) % n;
                float a = 0.30f + 0.70f * Math.abs((float) Math.sin(t * 1.6f + i * 0.9f + ph));
                line.setStrokeWidth(dp(1.1f));
                line.setColor(withAlpha(col, (int) (a * 150)));
                c.drawLine(px[i], py[i], px[j], py[j], line);
            }
            fill.setStyle(Paint.Style.FILL);
            for (int i = 0; i < n; i++) {
                float a = 0.25f + 0.75f * Math.abs((float) Math.sin(t * 1.6f + i * 0.9f + ph + 0.5f));
                fill.setColor(withAlpha(col, (int) (a * 200)));
                c.drawCircle(px[i], py[i], dp(1.9f), fill);
            }
        }

        // -------------------------------------------------------- 中央面板

        /** 核反应堆三叶标志（核弹图标）。 */
        /** 弯月图标：两个圆做差集，替代原来的核反应堆三叶标。 */
        private void drawMoonGlyph(Canvas c, float x, float y, float r, int col, float alpha) {
            if (r <= 0) return;
            Path a = new Path();
            a.addCircle(x, y, r, Path.Direction.CW);
            Path b = new Path();
            b.addCircle(x + r * 0.50f, y - r * 0.18f, r * 0.94f, Path.Direction.CW);
            a.op(b, Path.Op.DIFFERENCE);
            icon.setStyle(Paint.Style.FILL);
            icon.setColor(withAlpha(col, (int) alpha));
            c.drawPath(a, icon);
        }

        private void drawTrefoil(Canvas c, float x, float y, float r, int col, float rot, int alpha) {
            if (r <= 0) return;
            icon.setStyle(Paint.Style.FILL);
            icon.setColor(withAlpha(col, alpha));
            treR.set(x - r, y - r, x + r, y + r);
            for (int i = 0; i < 3; i++) c.drawArc(treR, rot + i * 120f, 62f, true, icon);
            icon.setColor(0xF00A0D0C);
            c.drawCircle(x, y, r * 0.32f, icon);
            icon.setStyle(Paint.Style.STROKE);
            icon.setStrokeWidth(dp(1f));
            icon.setColor(withAlpha(col, alpha));
            c.drawCircle(x, y, r * 0.32f, icon);
        }

        /** 导入时上下亮起的黄色警戒线（斜纹 + 呼吸 + 光晕）。 */
        private void drawWarnBands(Canvas c, int w, int h) {
            float k = warnFade;
            if (k <= 0.02f) return;
            int base = reactorColor();
            for (int s = 0; s < 2; s++) {
                float y = s == 0 ? su(0.072f) : h - su(0.072f);
                glow.setShader(new LinearGradient(0, y - su(0.034f), 0, y + su(0.034f),
                        new int[]{0x00FFD429, withAlpha(base, (int) (110 * k)), 0x00FFD429},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                c.drawRect(0, y - su(0.034f), w, y + su(0.034f), glow);
                glow.setShader(null);

                float pulse = 0.45f + 0.55f * (float) Math.abs(Math.sin(t * 2.0f + s * 0.9f));
                int a = (int) (215 * k * pulse);
                line.setStyle(Paint.Style.STROKE);
                line.setStrokeWidth(dp(1.6f));
                line.setColor(withAlpha(base, a));
                c.drawLine(0, y, w, y, line);

                line.setStrokeWidth(dp(2.0f));
                line.setColor(withAlpha(base, (int) (a * 0.7f)));
                float step = su(0.032f);
                float off = (t * su(0.020f)) % step;
                for (float x = -step + off; x < w + step; x += step) {
                    c.drawLine(x, y + su(0.013f), x + su(0.013f), y - su(0.013f), line);
                }
                line.setStyle(Paint.Style.FILL);

                // 警戒线上下两条「条码 / 二维码」闪烁边框
                drawBarcodeEdge(c, w, y - su(0.020f), su(0.0100f), base, k);
                drawBarcodeEdge(c, w, y + su(0.011f), su(0.0100f), base, k);
            }
        }

        /** 像素条码边框：逐帧闪烁 + 读取光带扫过，模拟二维码扫描。 */
        private void drawBarcodeEdge(Canvas c, int w, float y, float hgt, int col, float k) {
            int frame = (int) (t * 11f);
            icon.setStyle(Paint.Style.FILL);
            float unit = su(0.0050f);
            float x = 0f;
            for (int i = 0; x < w; i++) {
                int hv = bh(i, frame);
                float bw = unit * (0.45f + (hv & 3) * 0.60f);
                int a = (int) ((40 + (bh(i, frame * 3 + 1) % 170)) * k);
                icon.setColor(withAlpha(col, a));
                c.drawRect(x, y, x + bw, y + hgt, icon);
                if ((hv & 63) == 7) {
                    icon.setColor(withAlpha(0xFFFFFFFF, (int) ((110 + (hv % 120)) * k)));
                    c.drawRect(x, y - hgt * 0.30f, x + bw, y + hgt * 1.30f, icon);
                }
                x += bw + unit * 0.40f;
            }
            float sw = su(0.10f);
            float sxp = ((t * 0.30f) % 1.25f - 0.12f) * (w + sw);
            glow.setShader(new LinearGradient(sxp - sw, 0, sxp + sw, 0,
                    new int[]{0x00FFFFFF, withAlpha(col, (int) (155 * k)), 0x00FFFFFF},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(Math.max(0f, sxp - sw), y - hgt * 0.6f, Math.min(w, sxp + sw), y + hgt * 1.6f, glow);
            glow.setShader(null);
        }

        private static int bh(int a, int b) {
            int h = a * 0x9E3779B1 + b * 0x85EBCA6B;
            h ^= (h >>> 15);
            h *= 0x2C1B3C6D;
            h ^= (h >>> 12);
            return h & 0x7FFFFFFF;
        }

        private void drawPanel(Canvas c) {
            int col = reactorColor();
            float ph = panel.height();

            // 背板
            glow.setShader(new LinearGradient(0, panel.top, 0, panel.bottom,
                    new int[]{0xB3070909, 0xCC070909, 0xE0070909},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            c.drawRoundRect(panel, dp(2), dp(2), glow);
            glow.setShader(null);

            // 黄黑警戒边框（斜纹）
            float hbw = state == RUN ? dp(5.0f) : dp(3.4f);
            hzOut.reset();
            hzOut.addRoundRect(panel, dp(3), dp(3), Path.Direction.CW);
            hzInner.set(panel.left + hbw, panel.top + hbw, panel.right - hbw, panel.bottom - hbw);
            hzIn.reset();
            hzIn.addRoundRect(hzInner, dp(1.5f), dp(1.5f), Path.Direction.CW);
            hzPath.reset();
            hzPath.op(hzOut, hzIn, Path.Op.DIFFERENCE);
            c.save();
            c.clipPath(hzPath);
            fill.setShader(null);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(0xFF0B0B06);
            c.drawRect(panel, fill);
            int hcol = state == RUN ? reactorColor() : GOLD;
            float sw = su(0.016f);
            float hoff = (t * su(0.022f)) % (sw * 2f);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(sw);
            line.setColor(withAlpha(hcol, state == RUN ? 235 : 205));
            float hspan = panel.height() + panel.width();
            for (float x = panel.left - panel.height(); x < panel.right + panel.height() + hspan * 0f; x += sw * 2f) {
                c.drawLine(x + hoff, panel.bottom + dp(6), x + hoff + panel.height() + dp(6), panel.top - dp(6), line);
            }
            c.restore();
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(dp(10f));
            line.setColor(withAlpha(col, 26));
            c.drawLine(panel.left, cy, panel.right, cy, line);
            line.setStrokeWidth(dp(1f));
            line.setColor(withAlpha(0xFFFFFFFF, 20));
            c.drawLine(panel.left + dp(8), panel.top + dp(26), panel.right - dp(8), panel.top + dp(26), line);
            c.drawLine(panel.left + dp(8), panel.bottom - dp(26), panel.right - dp(8), panel.bottom - dp(26), line);

            text.setTypeface(tfCond);
            text.setTextAlign(Paint.Align.CENTER);

            // 小标题行：核反应堆图标 + 整合包
            text.setColor(0xFF9AA39E);
            text.setTextSize(su(0.0175f));
            String cap = "整合包";
            float tw = text.measureText(cap);
            float ir = su(0.0125f), gap = su(0.007f);
            float rowY = panel.top + ph * 0.11f;
            float rowX = cx - (ir * 2 + gap + tw) / 2f;
            int icp = state == RUN ? (int) (185 + 60 * Math.abs(Math.sin(t * 2.4f))) : 255;
            drawMoonGlyph(c, rowX + ir, rowY - ir * 0.30f, ir, col, Math.min(255, icp));
            text.setTextAlign(Paint.Align.LEFT);
            c.drawText(cap, rowX + ir * 2 + gap, rowY + su(0.005f), text);
            text.setTextAlign(Paint.Align.CENTER);

            if (state == Gate.RUN) {
                // 大号进度
                text.setTypeface(tfNum);
                text.setColor(0xFFFFFFFF);
                text.setTextSize(su(0.080f));
                int hi = (int) (t * 0.40f) % HYPE.length;
                String hype = HYPE[hi];
                float hs = su(0.040f);
                text.setTextSize(hs);
                float hw = text.measureText(hype);
                float hmax = panel.width() - dp(28);
                if (hw > hmax) text.setTextSize(hs * hmax / hw);
                c.drawText(hype, cx, cy + ph * 0.03f, text);

                text.setTypeface(tfCond);
                text.setColor(col);
                text.setTextSize(su(0.0175f));
                c.drawText(clip(phaseText, 14), cx, cy + ph * 0.21f, text);

                text.setColor(0xFF8A938E);
                text.setTextSize(su(0.0155f));
                c.drawText("正在自动导入 · 请勿退出", cx, panel.bottom - ph * 0.06f, text);
            } else {
                text.setTypeface(tfNum);
                text.setColor(0xFFFFFFFF);
                text.setTextSize(su(0.088f));
                String big = mods > 0 ? String.valueOf(mods) : (state == Gate.READY ? "0" : packSize);
                c.drawText(big, cx, cy + ph * 0.095f, text);

                text.setTypeface(tfCond);
                text.setColor(0xFF9AA39E);
                text.setTextSize(su(0.0175f));
                String sub = mods > 0 ? ("模组 · " + order + " 排序") : "内置整合包 · 免导入";
                c.drawText(sub, cx, cy + ph * 0.215f, text);
            }

            // 底部动作条
            String action;
            int actionCol;
            if (state == Gate.READY) {
                action = "进 入 游 戏";
                actionCol = GREEN;
            } else if (state == Gate.RUN) {
                action = "导 入 中";
                actionCol = col;
            } else if (state == Gate.FAIL) {
                action = "重 新 启 动";
                actionCol = ORANGE;
            } else {
                action = "启 动";
                actionCol = GOLD;
            }
            if (state != Gate.RUN) {
                text.setTypeface(tfBold);
                text.setTextSize(su(0.040f));
                text.setColor(actionCol);
                text.setFakeBoldText(true);
                c.drawText(action, cx, panel.bottom - ph * 0.09f, text);
                text.setFakeBoldText(false);
            }

            // 面板下方一行状态
            text.setTypeface(tfCond);
            text.setTextSize(su(0.0175f));
            text.setColor(0xFF8A938E);
            String hint;
            if (state == Gate.READY) hint = "已装好 · 点击进入 · 首次进入请稍候";
            else if (state == Gate.RUN) hint = "首次启动自动导入，约 3 分钟，屏幕保持常亮";
            else if (state == Gate.FAIL) hint = "已生成兼容报告，可再试一次或切到高级界面";
            else if (!HAS_PACK) hint = "点击开始 · 去「资源」页挑一个整合包导入（本版不带内置包）";
            else hint = "点击开始 · 一键自动导入并进入游戏";
            c.drawText(hint, cx, panel.bottom + su(0.048f), text);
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
