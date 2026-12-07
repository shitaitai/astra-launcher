package com.local.waylith.port;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

/**
 * 7.2.2 · 红黑白斜切主题（Persona 5 那种印刷美漫感）
 *
 *  - 纯黑底、血红块、纸白字、黄色点缀；
 *  - 所有块都是平行四边形（斜切），边框硬 1.5dp，没有圆角；
 *  - 标题粗体斜体白字压在红色斜带上。
 *
 * 只用系统 API 画，不引资源、不引第三方库。
 */
final class P5 {

    static final int RED     = 0xFFA6C076;
    static final int RED_DIM = 0xFF5C7A45;
    static final int BLACK   = 0xFF070C08;
    static final int INK     = 0xFF0F1A12;
    static final int ROW     = 0xFF0D1510;
    static final int ROW_SEL = 0xFF1B2E1F;
    static final int LINE    = 0xFF2C3A2C;
    static final int PAPER   = 0xFFE9EDE4;
    static final int WHITE   = 0xFFFFFFFF;
    static final int GOLD    = 0xFFBFE6FF;
    static final int GRAY    = 0xFF9FAC9B;
    static final int DIM     = 0xFF636F5F;
    static final int GREEN   = 0xFF3BE0B0;

    // ---- 旧版界面（实验室冷调）专用：蓝白，不要绿 ----
    static final int COLD      = 0xFF63C8FF;   // 主强调：实验室冷灯蓝
    static final int COLD_DEEP = 0xFF1E6E96;   // 深一档，做描边/次要块
    static final int COLD_LINE = 0xFF1B3C4E;   // 分隔线
    static final int COLD_BG   = 0xFF04090E;   // 底块
    static final int COLD_DIM  = 0xFF6E8FA3;   // 弱文字

    private P5() { }

    // ---------------------------------------------------------------- drawable

    static final class Slant extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int fill;
        private final int stroke;
        private final float slant;
        private final float strokeW;

        Slant(int fill, int stroke, float slant, float strokeW) {
            this.fill = fill;
            this.stroke = stroke;
            this.slant = slant;
            this.strokeW = strokeW;
        }

        @Override public void draw(Canvas c) {
            int w = getBounds().width();
            int h = getBounds().height();
            if (w <= 0 || h <= 0) return;
            float s = Math.min(slant, w / 3f);
            Path path = new Path();
            path.moveTo(s, 0);
            path.lineTo(w, 0);
            path.lineTo(w - s, h);
            path.lineTo(0, h);
            path.close();
            if (Color.alpha(fill) != 0) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(fill);
                c.drawPath(path, p);
            }
            if (strokeW > 0 && Color.alpha(stroke) != 0) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(strokeW);
                p.setColor(stroke);
                c.drawPath(path, p);
            }
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    static final class Banner extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        @Override public void draw(Canvas c) {
            int w = getBounds().width();
            int h = getBounds().height();
            p.setStyle(Paint.Style.FILL);
            p.setColor(BLACK);
            c.drawRect(0, 0, w, h, p);

            // 左半红色斜带
            float s = Math.min(h * 0.9f, 90f);
            Path red = new Path();
            red.moveTo(s, 0);
            red.lineTo(w * 0.62f, 0);
            red.lineTo(w * 0.62f - s, h);
            red.lineTo(0, h);
            red.close();
            p.setColor(RED);
            c.drawPath(red, p);

            // 右侧三条白色细斜线
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, h * 0.035f));
            p.setColor(0x66FFFFFF);
            for (int i = 0; i < 3; i++) {
                float x = w * 0.66f + i * (w * 0.045f);
                c.drawLine(x, h * 0.12f, x + h * 0.7f, h * 0.88f, p);
            }
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    /** 底栏：黑底 + 45° 红色细条纹 */
    static final class Stripes extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        @Override public void draw(Canvas c) {
            int w = getBounds().width();
            int h = getBounds().height();
            p.setStyle(Paint.Style.FILL);
            p.setColor(INK);
            c.drawRect(0, 0, w, h, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2f);
            p.setColor(0x1FE60012);
            for (int x = -h; x < w + h; x += 14) {
                c.drawLine(x, h, x + h, 0, p);
            }
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    // ---------------------------------------------------------------- factories

    static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }

    static Drawable slant(Context c, int fill, int stroke, float strokeDp, float slantDp) {
        return new Slant(fill, stroke, dp(c, slantDp), strokeDp > 0 ? dp(c, strokeDp) : 0f);
    }

    /**
     * 厚实按钮：灰底 + 黑外框 + 白内线 + 硬阴影（右下偏移的黑块）。
     * primary=true 时改为红底。
     */
    static Drawable slab(Context c, boolean primary) {
        float corner = dp(c, 8);
        int sh = dp(c, 4);

        android.graphics.drawable.GradientDrawable shadow = new android.graphics.drawable.GradientDrawable();
        shadow.setColor(0xC0000000);
        shadow.setCornerRadius(corner);

        android.graphics.drawable.GradientDrawable rim = new android.graphics.drawable.GradientDrawable();
        rim.setColor(0xFF070707);
        rim.setCornerRadius(corner);

        android.graphics.drawable.GradientDrawable line = new android.graphics.drawable.GradientDrawable();
        line.setColor(0xFFE9E6DE);
        line.setCornerRadius(corner);

        android.graphics.drawable.GradientDrawable face = new android.graphics.drawable.GradientDrawable();
        face.setColor(primary ? RED : 0xFF1E1E1E);
        face.setCornerRadius(corner);

        android.graphics.drawable.LayerDrawable ld =
                new android.graphics.drawable.LayerDrawable(
                        new Drawable[]{shadow, rim, line, face});
        int a = dp(c, 1.5f);
        int b = dp(c, 2.8f);
        ld.setLayerInset(0, sh, sh, 0, 0);
        ld.setLayerInset(1, 0, 0, 0, 0);
        ld.setLayerInset(2, a, a, a, a);
        ld.setLayerInset(3, b, b, b, b);
        return ld;
    }

    /** 原来的斜块，右下加一层同形状黑硬阴影。 */
    static Drawable slantShadow(Context c, int fill, int stroke, float strokeDp, float slantDp) {
        // 黑底上看不见纯黑阴影；且负 inset 会被视图边界裁掉，
        // 所以把“影”铺满控件、把“面”向内收，右下留出一条灰边当硬投影。
        Drawable shadow = new Slant(0xFF2E2E2E, 0, dp(c, slantDp), 0f);
        Drawable face = new Slant(fill, stroke, dp(c, slantDp), strokeDp > 0 ? dp(c, strokeDp) : 0f);
        android.graphics.drawable.LayerDrawable ld =
                new android.graphics.drawable.LayerDrawable(new Drawable[]{shadow, face});
        int o = dp(c, 5);
        ld.setLayerInset(1, 0, 0, o, o);
        return ld;
    }

    /** 展示字体：优先包里自带的 Anton 窄体黑（P5 味），失败退回系统窄体粗斜。 */
    private static Typeface DISPLAY_CACHE;

    static Typeface display(Context c) {
        if (DISPLAY_CACHE != null) return DISPLAY_CACHE;
        try {
            DISPLAY_CACHE = Typeface.createFromAsset(c.getAssets(), "fonts/Anton-Regular.ttf");
        } catch (Throwable t) {
            DISPLAY_CACHE = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC);
        }
        return DISPLAY_CACHE;
    }

    /** 中文为主的文本退回系统窄体，避免缺字豆腐块。 */
    static Typeface displayFor(Context c, String txt) {
        if (txt == null) return display(c);
        for (int i = 0; i < txt.length(); i++) {
            if (txt.charAt(i) > 0x2E80) {
                return Typeface.create("sans-serif-condensed", Typeface.BOLD);
            }
        }
        return display(c);
    }

    static Drawable banner(Context c) { return new Banner(); }

    static Drawable stripes(Context c) { return new Stripes(); }

    /** 红色斜块白字标签（可用作按钮） */
    static TextView tag(Context c, String s, int fill, int fg) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(13);
        t.setTextColor(fg);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 14), dp(c, 7), dp(c, 14), dp(c, 7));
        t.setBackground(slant(c, fill, 0, 0, 9));
        return t;
    }

    static Button button(Context c, String s, boolean primary) {
        Button b = new Button(c);
        b.setText(s);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(primary ? WHITE : PAPER);
        b.setPadding(0, 0, 0, 0);
        b.setBackground(slant(c, primary ? RED : BLACK,
                primary ? 0 : LINE, 1.5f, 10));
        return b;
    }

    /** 大标题：白字、粗斜体；红色下划线由容器负责 */
    static TextView title(Context c, String s) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(23);
        t.setTextColor(WHITE);
        t.setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD_ITALIC);
        t.setLetterSpacing(0.02f);
        t.setShadowLayer(dp(c, 2), dp(c, 2), dp(c, 2), 0xFF000000);
        return t;
    }

    // ---- 对话框：深色 + 标题/按钮改成 P5 红，避免白弹窗和青绿按钮破坏观感 ----
    static android.app.AlertDialog.Builder dlg(android.app.Activity a) {
        android.view.ContextThemeWrapper w = new android.view.ContextThemeWrapper(
                a, android.R.style.Theme_Material_Dialog_Alert);
        return new B(w);
    }

    static final class B extends android.app.AlertDialog.Builder {
        B(android.content.Context c) { super(c); }

        @Override
        public android.app.AlertDialog create() {
            final android.app.AlertDialog d = super.create();
            d.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
                public void onShow(android.content.DialogInterface it) {
                    int[] ids = {android.content.DialogInterface.BUTTON_POSITIVE,
                            android.content.DialogInterface.BUTTON_NEGATIVE,
                            android.content.DialogInterface.BUTTON_NEUTRAL};
                    for (int i = 0; i < ids.length; i++) {
                        Button b = d.getButton(ids[i]);
                        if (b != null) {
                            b.setTextColor(P5.RED);
                            b.setTypeface(Typeface.DEFAULT_BOLD);
                        }
                    }
                    View t = d.findViewById(16908310);
                    if (t instanceof TextView) {
                        ((TextView) t).setTextColor(P5.WHITE);
                        ((TextView) t).setTypeface(Typeface.DEFAULT_BOLD, Typeface.ITALIC);
                    }
                }
            });
            return d;
        }
    }

}
