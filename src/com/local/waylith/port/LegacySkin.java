package com.local.waylith.port;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.AbsListView;
import android.widget.ImageView;

import java.util.WeakHashMap;

/**
 * 旧版界面（AstraLauncherActivity / 7.x 风格）换肤：
 * 1. 整屏底图 = assets/ui/legacy_bg.jpg（芙宁娜），插在 content 最底层；
 * 2. CyberRoot 让出底色，切成 videoMode 的半透明渐变，不挡底图；
 * 3. 所有控件的实心底色统一压到半透明，人物不被糊住。
 */
final class LegacySkin {

    private static final int VEIL = 132;          // 控件底色不透明度（0-255），约 52%
    private static final String BG_TAG = "legacy_bg_layer";
    private static final String SCRIM_TAG = "legacy_scrim_layer";
    private static final WeakHashMap<Activity, Boolean> SKINNED = new WeakHashMap<Activity, Boolean>();
    private static final WeakHashMap<View, Boolean> VEILED = new WeakHashMap<View, Boolean>();

    private LegacySkin() {}

    static void apply(final Activity a) {
        if (a == null) return;
        try {
            if (SKINNED.containsKey(a)) { veilAll(a); return; }
            final ViewGroup content = (ViewGroup) a.findViewById(android.R.id.content);
            if (content == null) return;
            SKINNED.put(a, Boolean.TRUE);
            addBackdrop(a, content);
            content.getViewTreeObserver().addOnGlobalLayoutListener(
                    new ViewTreeObserver.OnGlobalLayoutListener() {
                        @Override public void onGlobalLayout() {
                            veilTree(content);
                        }
                    });
            content.post(new Runnable() {
                @Override public void run() { veilTree(content); }
            });
        } catch (Throwable ignored) { }
    }

    private static void veilAll(Activity a) {
        try {
            ViewGroup content = (ViewGroup) a.findViewById(android.R.id.content);
            if (content != null) veilTree(content);
        } catch (Throwable ignored) { }
    }

    /** 底图：v10.1b 起改用视频底（RgbLights 负责），这里只留压暗渐变。 */
    private static void addBackdrop(Activity a, ViewGroup content) {
        try {
            View scrim = new View(a);
            scrim.setTag(SCRIM_TAG);
            scrim.setBackground(new Scrim());
            content.addView(scrim, 0, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } catch (Throwable ignored) { }
    }

    /** 下半屏黑场渐变：0~45% 全透明，越往下越暗。 */
    static final class Scrim extends Drawable {
        private android.graphics.Paint p = new android.graphics.Paint();

        @Override protected void onBoundsChange(android.graphics.Rect b) {
            p.setShader(new android.graphics.LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{0x00000000, 0x00000000, 0x8A000000},
                    new float[]{0f, 0.42f, 1f}, android.graphics.Shader.TileMode.CLAMP));
        }

        @Override public void draw(Canvas c) { c.drawRect(getBounds(), p); }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static void veilTree(View v) {
        if (v == null) return;
        try {
            if (BG_TAG.equals(v.getTag())) return;
            if (SCRIM_TAG.equals(v.getTag())) return;
            skinCyberRoot(v);
            if (v instanceof AbsListView) {
                ((AbsListView) v).setCacheColorHint(0);
                v.setBackgroundColor(0x00000000);
            }
            if (!(v instanceof ImageView)) veilBackground(v);
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) veilTree(g.getChildAt(i));
            }
        } catch (Throwable ignored) { }
    }

    /** 旧版根容器：底色让开，切片渐变模式，底图才透得出来。 */
    private static void skinCyberRoot(View v) {
        try {
            if (!"CyberRoot".equals(v.getClass().getSimpleName())) return;
            v.setBackground(null);
            try {
                java.lang.reflect.Field f = v.getClass().getField("videoMode");
                f.setBoolean(v, true);
            } catch (Throwable ignore) { }
            v.invalidate();
        } catch (Throwable ignored) { }
    }

    private static void veilBackground(View v) {
        try {
            Drawable bg = v.getBackground();
            if (bg == null) return;
            if (bg instanceof Veil) return;
            // 界面每次重排都会重新 new 一层底色，这里按“当前底色是不是已经包过”判断，
            // 不能按 View 记忆，否则重设后被换回不透明底就再也盖不住。
            v.setBackground(new Veil(bg, VEIL));
            if (DEBUG && seen++ < 24) {
                android.util.Log.i("AstraSkin", "veil " + v.getClass().getSimpleName()
                        + " bg=" + bg.getClass().getSimpleName() + " " + v.getWidth() + "x" + v.getHeight());
            }
        } catch (Throwable ignored) { }
    }

    private static final boolean DEBUG = true;
    private static int seen = 0;

    /** 包一层不透明度，不改控件本身颜色与状态。 */
    static final class Veil extends Drawable {
        private final Drawable inner;
        private final int alpha;

        Veil(Drawable inner, int alpha) {
            this.inner = inner;
            this.alpha = alpha;
        }

        @Override public void draw(Canvas c) {
            inner.setBounds(getBounds());
            // 旧版有些底色是自绘 Drawable（PanelBg / RowBg），不吃 setAlpha，
            // 只能整层降透明度再叠上去。
            android.graphics.Rect r = getBounds();
            int layer = c.saveLayerAlpha(r.left, r.top, r.right, r.bottom, alpha);
            inner.draw(c);
            c.restoreToCount(layer);
        }

        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter cf) { inner.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public boolean setState(int[] st) { return inner.setState(st); }
        @Override public boolean isStateful() { return inner.isStateful(); }
        @Override public boolean setVisible(boolean vis, boolean r) { return inner.setVisible(vis, r) || super.setVisible(vis, r); }
        @Override public int getIntrinsicWidth() { return inner.getIntrinsicWidth(); }
        @Override public int getIntrinsicHeight() { return inner.getIntrinsicHeight(); }
        @Override public boolean getPadding(android.graphics.Rect r) { return false; }
    }
}
