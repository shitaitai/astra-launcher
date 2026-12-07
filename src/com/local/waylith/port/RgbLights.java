package com.local.waylith.port;

import android.app.Activity;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.SweepGradient;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.media.MediaPlayer;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * 10.1b · 旧版界面「冷酷版」装饰层
 *
 * 四件事：
 *   1. 底图换成实验室视频（assets/ui/legacy_bg.mp4），并按屏幕做等比裁切；
 *   2. 冷调压罩：整屏压暗 + 冷白顶光 + 暗角，把原来的暖色/彩色压掉；
 *   3. 顶部灯带 + 启动环从 RGB 彩虹改成实验室冷白灯（不再七彩轮转）；
 *   4. 启动环中间的「GO!」换成 ASTRA 菱形标。
 */
public final class RgbLights {

    private static final String TAG = "astra_rgb";

    private RgbLights() {
    }

    /** 冷白灯：整组色只在高亮白与淡冰蓝之间走，不再出现彩色。 */
    private static final int[] HUES = {
            0xFFEAF6FF, 0xFFCDE9FF, 0xFFB7DBFF, 0xFF9CCBEE,
            0xFFF2FAFF, 0xFFAAD6F7, 0xFFDCEEFF, 0xFF8FC4EA
    };

    private static int[] colors(int alpha) {
        int[] out = new int[HUES.length];
        for (int i = 0; i < HUES.length; i++) {
            int c = HUES[i];
            out[i] = Color.argb(alpha, Color.red(c), Color.green(c), Color.blue(c));
        }
        return out;
    }

    // ------------------------------------------------------------------ 入口

    /** 在启动器上装灯：先铺视频底，再装灯带与启动环。 */
    public static void attach(final Activity a, ViewGroup deco) {
        try {
            if (deco.findViewWithTag(TAG + "_bar") != null) return;
            attachBackdrop(a, deco);
            renameLaunch(deco);

            // 顶部灯带：冷白细线，呼吸幅度压到很小
            final View bar = new View(a) {
                private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                private int lastW;

                @Override
                protected void onDraw(Canvas c) {
                    int w = getWidth();
                    int h = getHeight();
                    if (w <= 0 || h <= 0) return;
                    lastW = w;
                    int breathe = (int) (110 + 55 * Math.abs(Math.sin(System.currentTimeMillis() / 2600.0)));
                    int[] cs = colors(breathe);
                    float shift = (System.currentTimeMillis() % 12000L) / 12000f;
                    int off = (int) (-w * shift);
                    p.setShader(new LinearGradient(off, 0, off + w * 1.6f, 0, cs, null,
                            Shader.TileMode.MIRROR));
                    p.setAlpha(breathe);
                    c.drawRect(0, 0, w, h, p);
                    invalidate();
                }
            };
            bar.setTag(TAG + "_bar");
            bar.setClickable(false);
            bar.setFocusable(false);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, P5.dp(a, 3));
            blp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
            deco.addView(bar, blp);

            scheduleRing(a, deco, 0);
        } catch (Throwable t) {
            AstraLog.event(a, "rgb attach failed · " + t);
        }
    }

    // ------------------------------------------------------------------ 视频底

    private static void attachBackdrop(final Activity a, final ViewGroup deco) {
        try {
            if (deco.findViewWithTag(TAG + "_vid") != null) return;
            final TextureView tv = new TextureView(a);
            tv.setTag(TAG + "_vid");
            tv.setOpaque(true);
            deco.addView(tv, 0, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            final MediaPlayer vmp = new MediaPlayer();
            // assets 里的 mp4 是压缩存储的，openFd 会抛 FileNotFoundException，必须先抽到本地缓存
            java.io.File vf = new java.io.File(a.getCacheDir(), "legacy_bg.mp4");
            if (!vf.exists() || vf.length() < 1024) {
                java.io.InputStream in = a.getAssets().open("ui/legacy_bg.mp4");
                java.io.FileOutputStream fo = new java.io.FileOutputStream(vf);
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
                fo.close();
                in.close();
            }
            vmp.setDataSource(vf.getAbsolutePath());
            vmp.setLooping(true);
            vmp.setVolume(0f, 0f);

            tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                    try {
                        vmp.setSurface(new Surface(st));
                        vmp.prepare();
                        vmp.start();
                        fit(tv, vmp.getVideoWidth(), vmp.getVideoHeight(), w, h);
                    } catch (Throwable t) {
                        AstraLog.event(a, "legacy bg video failed · " + t);
                    }
                }

                public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
                    fit(tv, vmp.getVideoWidth(), vmp.getVideoHeight(), w, h);
                }

                public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                    try { vmp.release(); } catch (Throwable ignore) { }
                    return true;
                }

                public void onSurfaceTextureUpdated(SurfaceTexture st) { }
            });

            // 冷调压罩：整体压暗 + 冷白顶光，把实验室的白灯烘出来
            View veil = new View(a) {
                private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

                @Override
                protected void onDraw(Canvas c) {
                    int w = getWidth(), h = getHeight();
                    if (w <= 0) return;
                    p.setShader(new LinearGradient(0, 0, 0, h,
                            new int[]{0x4003070C, 0x2603070C, 0x7A03070C},
                            new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, p);
                    p.setShader(new RadialGradient(w * 0.52f, h * 0.30f, Math.max(w, h) * 0.78f,
                            new int[]{0x1F5E8FBA, 0x00000000},
                            new float[]{0f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, p);
                    p.setShader(null);
                }
            };
            veil.setTag(TAG + "_veil");
            veil.setClickable(false);
            deco.addView(veil, 1, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            hideLegacyBackdrop(deco);
        } catch (Throwable t) {
            AstraLog.event(a, "legacy bg failed · " + t);
        }
    }

    /** 等比裁切铺满（cover），不拉伸。 */
    private static void fit(TextureView tv, int vw, int vh, int w, int h) {
        if (vw <= 0 || vh <= 0 || w <= 0 || h <= 0) return;
        float sx = (float) w / vw;
        float sy = (float) h / vh;
        float s = Math.max(sx, sy);
        Matrix m = new Matrix();
        m.setScale(s * vw / w, s * vh / h, w / 2f, h / 2f);
        tv.setTransform(m);
    }

    /** 原来那张芙宁娜底图压在整个内容树里，得把它关掉，不然视频看不见。 */
    private static void hideLegacyBackdrop(final ViewGroup deco) {
        final Runnable sweep = new Runnable() {
            public void run() {
                try {
                    int sw = deco.getWidth(), sh = deco.getHeight();
                    if (sw <= 0 || sh <= 0) return;
                    java.util.ArrayList<View> stack = new java.util.ArrayList<View>();
                    stack.add(deco);
                    int hidden = 0;
                    StringBuilder log = new StringBuilder();
                    while (!stack.isEmpty()) {
                        View v = stack.remove(stack.size() - 1);
                        if (v instanceof ViewGroup) {
                            ViewGroup g = (ViewGroup) v;
                            for (int i = 0; i < g.getChildCount(); i++) stack.add(g.getChildAt(i));
                        }
                        if (v.getTag() != null && String.valueOf(v.getTag()).startsWith(TAG)) continue;
                        boolean big = v.getWidth() >= sw * 0.70f && v.getHeight() >= sh * 0.70f;
                        if (!big) continue;
                        Drawable d = v.getBackground();
                        if (d instanceof BitmapDrawable) {
                            v.setBackground(null);
                            hidden++;
                            log.append(" bg:").append(v.getClass().getSimpleName());
                            continue;
                        }
                        if (v instanceof ImageView) {
                            ImageView iv = (ImageView) v;
                            if (iv.getDrawable() instanceof BitmapDrawable) {
                                iv.setImageDrawable(null);
                                hidden++;
                                log.append(" img:").append(v.getClass().getSimpleName());
                                continue;
                            }
                            if (iv.getDrawable() != null) {
                                iv.setAlpha(0f);
                                hidden++;
                                log.append(" alpha:").append(v.getClass().getSimpleName());
                            }
                        }
                        if (v.getBackground() != null) {
                            log.append(" keep:").append(v.getClass().getSimpleName())
                               .append("/").append(v.getBackground().getClass().getSimpleName());
                        }
                    }
                    recolorCold(deco);
                    AstraLog.event(deco.getContext(), "legacy bg hidden · " + hidden + log);
                } catch (Throwable ignore) {
                }
            }
        };
        deco.postDelayed(sweep, 700);
        deco.postDelayed(sweep, 2200);
    }
    /** 把旧版界面里残留的绿/红一律拉到实验室冷蓝（dex 自带的文字色、渐变块都覆盖）。 */
    private static void recolorCold(View root) {
        java.util.ArrayList<View> stack = new java.util.ArrayList<View>();
        stack.add(root);
        while (!stack.isEmpty()) {
            View v = stack.remove(stack.size() - 1);
            if (v.getTag() != null && String.valueOf(v.getTag()).startsWith(TAG)) continue;
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) stack.add(g.getChildAt(i));
            }
            if (v instanceof android.widget.TextView) {
                android.widget.TextView tv = (android.widget.TextView) v;
                tv.setTextColor(cold(tv.getCurrentTextColor()));
            }
            Drawable bg = v.getBackground();
            if (bg instanceof GradientDrawable) {
                GradientDrawable gd = (GradientDrawable) bg;
                try {
                    if (gd.getColor() != null) gd.setColor(cold(gd.getColor().getDefaultColor()));
                } catch (Throwable ignore) { }
            } else if (bg instanceof ColorDrawable) {
                v.setBackgroundColor(cold(((ColorDrawable) bg).getColor()));
            }
        }
    }

    /** 色相统一压到 205°（实验室冷蓝），已经冷的和近灰白的不动。 */
    private static int cold(int c) {
        if (android.graphics.Color.alpha(c) == 0) return c;
        float[] hsv = new float[3];
        android.graphics.Color.colorToHSV(c, hsv);
        if (hsv[1] < 0.10f) return c;
        if (hsv[0] >= 180f && hsv[0] <= 245f) return c;
        hsv[0] = 205f;
        hsv[1] = Math.min(hsv[1], hsv[2] > 0.85f ? 0.42f : 0.82f);
        return android.graphics.Color.HSVToColor(android.graphics.Color.alpha(c), hsv);
    }
    /** 布局还没量完时量不到环的尺寸，所以分几拍再试。 */
    private static void scheduleRing(final Activity a, final ViewGroup deco, final int attempt) {
        deco.postDelayed(new Runnable() {
            public void run() {
                renameLaunch(deco);
                if (deco.findViewWithTag(TAG + "_ring") != null) return;
                View ringHost = findRing(deco);
                if (ringHost == null) {
                    if (attempt < 8) scheduleRing(a, deco, attempt + 1);
                    else AstraLog.event(a, "rgb ring skipped · 没定位到启动环");
                    return;
                }
                try {
                    // v10.1b：圆环整个去掉，只留发光的菱形
                    ringHost.setAlpha(0f);
                    addInner(a, deco, ringHost);
                } catch (Throwable t) {
                    AstraLog.event(a, "rgb ring failed · " + t);
                }
            }
        }, attempt == 0 ? 500 : 400);
    }

    private static void addRing(Activity a, ViewGroup deco, View ringHost) {
        int[] locRing = new int[2];
        int[] locDeco = new int[2];
        ringHost.getLocationOnScreen(locRing);
        deco.getLocationOnScreen(locDeco);
        int w = ringHost.getWidth();
        int h = ringHost.getHeight();
        int grow = P5.dp(a, 16);
        // 2.6 自带的红环压掉：环本体内是红色圆环，我们改画冷白环
        try { ringHost.setAlpha(0f); } catch (Throwable ignore) { }
        final int ringD = Math.min(w, h);
        final View halo = new View(a) {
            private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF oval = new RectF();
            private SweepGradient sg;
            private int size;

            @Override
            protected void onDraw(Canvas c) {
                int w = getWidth();
                int h = getHeight();
                int d = Math.min(w, h);
                if (d <= 0) return;
                if (sg == null || size != d) {
                    size = d;
                    // 冷白环形光：同一组色，缓慢转，读起来像实验室灯在扫
                    sg = new SweepGradient(w / 2f, h / 2f, new int[]{
                            0x00FFFFFF, 0xCCEAF4FF, 0xFFFFFFFF, 0x66CFE4F5, 0x00FFFFFF
                    }, new float[]{0f, 0.32f, 0.5f, 0.72f, 1f});
                    float r = ringD / 2f - P5.dp(getContext(), 3);
                    float cx0 = w / 2f, cy0 = h / 2f;
                    oval.set(cx0 - r, cy0 - r, cx0 + r, cy0 + r);
                }
                float phase = (System.currentTimeMillis() % 9000L) / 9000f * 360f;
                Matrix m = new Matrix();
                m.postRotate(phase, w / 2f, h / 2f);
                sg.setLocalMatrix(m);

                int breathe = (int) (70 + 110 * Math.abs(Math.sin(System.currentTimeMillis() / 2400.0)));

                glow.setShader(sg);
                glow.setStyle(Paint.Style.STROKE);
                glow.setStrokeWidth(P5.dp(getContext(), 12));
                glow.setAlpha((int) (breathe * 0.22f));
                c.drawOval(oval, glow);

                core.setShader(sg);
                core.setStyle(Paint.Style.STROKE);
                core.setStrokeWidth(P5.dp(getContext(), 2.2f));
                core.setAlpha(breathe);
                c.drawOval(oval, core);

                invalidate();
            }
        };
        halo.setTag(TAG + "_ring");
        halo.setClickable(false);
        halo.setFocusable(false);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(w + grow * 2, h + grow * 2);
        hlp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
        hlp.leftMargin = locRing[0] - locDeco[0] - grow;
        hlp.topMargin = locRing[1] - locDeco[1] - grow;
        deco.addView(halo, hlp);
    }

    /** 环中心那个「启动」不再显示文字。 */
    private static void renameLaunch(ViewGroup root) {
        java.util.ArrayList<View> stack = new java.util.ArrayList<View>();
        stack.add(root);
        while (!stack.isEmpty()) {
            View v = stack.remove(stack.size() - 1);
            if (v instanceof TextView) {
                CharSequence t = ((TextView) v).getText();
                if (t != null) {
                    String s = t.toString().trim();
                    if (s.equals("启动") || s.startsWith("启动") || s.equals("GO") || s.equals("GO!")) {
                        ((TextView) v).setText("");
                    }
                }
                continue;
            }
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) stack.add(g.getChildAt(i));
            }
        }
    }

    /** 内圈：黑盘 + 冷白细环 + ASTRA 菱形标，替掉原来的 GO!。 */
    /** 内圈：矢量发光菱形（四个象限 + 右下小三角），替掉原来的 GO! 与圆环。 */
    private static void addInner(Activity a, ViewGroup deco, View ringHost) {
        if (deco.findViewWithTag(TAG + "_inner") != null) return;

        int[] lr = new int[2];
        int[] ld = new int[2];
        ringHost.getLocationOnScreen(lr);
        deco.getLocationOnScreen(ld);
        int rw = ringHost.getWidth();
        int rh = ringHost.getHeight();
        if (rw <= 0 || rh <= 0) return;
        int d = Math.min(rw, rh);
        int scr = Math.min(deco.getWidth(), deco.getHeight());
        // 尺寸：至少占短边 17%，别缩成一个小角标
        int size = Math.max((int) (d * 0.94f), (int) (scr * 0.17f));
        int cx = lr[0] - ld[0] + rw / 2;
        int cy = lr[1] - ld[1] + rh / 2;

        final float halfR = size * 0.50f;
        final int box = (int) (size * 1.9f);

        final View go = new View(a) {
            private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint glowP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint splitP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint triP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint edgeP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path dPath = new Path();
            private final Path triPath = new Path();

            @Override
            protected void onDraw(Canvas c) {
                int w = getWidth();
                int h = getHeight();
                float cx2 = w / 2f;
                float cy2 = h / 2f;
                float half = halfR;
                float vh = halfR * 1.14f;

                // 吃掉 2.6 原来的图标与文字
                disc.setStyle(Paint.Style.FILL);
                disc.setColor(0xFF02060A);
                c.drawCircle(cx2, cy2, halfR * 1.34f, disc);

                // 冷灯呼吸：4.4 秒一次，亮度 0.35 → 1.0
                float ph = (float) Math.abs(Math.sin(System.currentTimeMillis() / 2200.0));
                int breathe = (int) (90 + 165 * ph);

                dPath.reset();
                dPath.moveTo(cx2, cy2 - vh);
                dPath.lineTo(cx2 + half, cy2);
                dPath.lineTo(cx2, cy2 + vh);
                dPath.lineTo(cx2 - half, cy2);
                dPath.close();

                // 外发光：由外到内四层，越外越淡
                glowP.setStyle(Paint.Style.STROKE);
                glowP.setColor(0xFF6FC6FF);
                float[] gw = {halfR * 0.42f, halfR * 0.28f, halfR * 0.16f, halfR * 0.08f};
                float[] ga = {0.07f, 0.13f, 0.22f, 0.34f};
                for (int i = 0; i < gw.length; i++) {
                    glowP.setStrokeWidth(gw[i] * 2f);
                    glowP.setAlpha((int) (breathe * ga[i]));
                    c.drawPath(dPath, glowP);
                }

                // 主面：白 → 冰蓝
                fillP.setStyle(Paint.Style.FILL);
                fillP.setShader(new LinearGradient(cx2 - half, cy2 - vh, cx2 + half, cy2 + vh,
                        new int[]{0xFFFFFFFF, 0xFFDFF1FF, 0xFF9FCCF4},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                fillP.setAlpha((int) (150 + 105 * ph));
                c.drawPath(dPath, fillP);
                fillP.setShader(null);

                // 四象限分割
                splitP.setStyle(Paint.Style.STROKE);
                splitP.setStrokeWidth(P5.dp(getContext(), 4f));
                splitP.setColor(0xFF05131F);
                splitP.setAlpha((int) (140 + 90 * ph));
                c.drawLine(cx2, cy2 - vh + P5.dp(getContext(), 2), cx2, cy2 + vh - P5.dp(getContext(), 2), splitP);
                c.drawLine(cx2 - half + P5.dp(getContext(), 2), cy2, cx2 + half - P5.dp(getContext(), 2), cy2, splitP);

                // 右下象限的小三角，跟标识同构
                float inx = halfR * 0.22f;
                triPath.reset();
                triPath.moveTo(cx2 + inx, cy2 + inx * 0.55f);
                triPath.lineTo(cx2 + half - halfR * 0.16f, cy2 + inx * 0.55f);
                triPath.lineTo(cx2 + inx, cy2 + vh - halfR * 0.22f);
                triPath.close();
                triP.setStyle(Paint.Style.STROKE);
                triP.setStrokeWidth(Math.max(P5.dp(getContext(), 2f), halfR * 0.045f));
                triP.setColor(0xE6EAF7FF);
                triP.setAlpha((int) (140 + 100 * ph));
                c.drawPath(triPath, triP);

                // 银白描边收口
                edgeP.setStyle(Paint.Style.STROKE);
                edgeP.setStrokeWidth(Math.max(P5.dp(getContext(), 2f), halfR * 0.030f));
                edgeP.setColor(0xFFFFFFFF);
                edgeP.setAlpha(breathe);
                c.drawPath(dPath, edgeP);

                invalidate();
            }
        };
        go.setTag(TAG + "_inner");
        go.setClickable(false);
        go.setFocusable(false);
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(box, box);
        glp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
        glp.leftMargin = cx - box / 2;
        glp.topMargin = cy - box / 2;
        deco.addView(go, glp);
    }
    // ------------------------------------------------------------------ 定位启动环

    /** 在左侧面板里找那个又大又方的圆环容器（宽高差 < 15%，宽占屏 25%~48%）。 */
    private static View findRing(ViewGroup root) {
        View best = null;
        int bestArea = 0;
        int sw = root.getResources().getDisplayMetrics().widthPixels;
        int minW = (int) (sw * 0.07f);
        int maxW = (int) (sw * 0.55f);
        java.util.ArrayList<View> stack = new java.util.ArrayList<View>();
        stack.add(root);
        while (!stack.isEmpty()) {
            View v = stack.remove(stack.size() - 1);
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) stack.add(g.getChildAt(i));
                continue;
            }
            int w = v.getWidth();
            int h = v.getHeight();
            if (w < minW || w > maxW) continue;
            if (Math.abs(w - h) > w * 0.22f) continue;
            if (v.getVisibility() != View.VISIBLE) continue;
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            if (loc[0] > sw * 0.55f) continue;           // 只要左栏
            int area = w * h;
            if (area > bestArea) {
                bestArea = area;
                best = v;
            }
        }
        return best;
    }
}