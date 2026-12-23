package com.local.waylith.port;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 11.0 · PCL 风格蓝白皮肤（只用系统 API，不引资源）。
 *
 * 取色只有蓝与白两族：
 *   底 #F4F8FD · 卡片 #FFFFFF · 主蓝 #2A6BE8 · 深蓝 #1B4FC4 · 浅蓝 #E7F0FE
 *   文字 #1B2433 · 次要 #6B7C93 · 描边 #D8E4F5
 * 圆角统一 12~14dp，按钮 44~52dp 高，全部单色平涂，没有渐变没有阴影堆叠。
 */
final class PclUi {

    static final int BG        = 0xFFF4F8FD;
    static final int CARD      = 0xFFFFFFFF;
    static final int BLUE      = 0xFF2A6BE8;
    static final int BLUE_DEEP = 0xFF1B4FC4;
    static final int BLUE_SOFT = 0xFFE7F0FE;
    static final int LINE      = 0xFFD8E4F5;
    static final int TEXT      = 0xFF1B2433;
    static final int MUTED     = 0xFF6B7C93;
    static final int WHITE     = 0xFFFFFFFF;

    private PclUi() {}

    static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }

    static GradientDrawable round(int fill, int stroke, float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(c, radiusDp));
        if (Color.alpha(stroke) != 0) d.setStroke(Math.max(1, dp(c, 1)), stroke);
        return d;
    }

    /** 卡片：白底 + 1dp 浅蓝描边 + 12dp 圆角。 */
    static GradientDrawable card(Context c) {
        return round(CARD, LINE, 12, c);
    }

    /** 主按钮：实心蓝底；次按钮：白底蓝边。 */
    static StateListDrawable buttonBg(Context c, boolean primary) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed},
                round(primary ? BLUE_DEEP : BLUE_SOFT, primary ? BLUE_DEEP : LINE, 12, c));
        s.addState(new int[]{}, round(primary ? BLUE : CARD, primary ? BLUE : LINE, 12, c));
        return s;
    }

    static Button button(Context c, String text, boolean primary) {
        Button b = new Button(c);
        b.setText(text);
        b.setTextSize(15);
        b.setAllCaps(false);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(primary ? WHITE : BLUE);
        b.setBackground(buttonBg(c, primary));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(c, 16), dp(c, 13), dp(c, 16), dp(c, 13));
        b.setStateListAnimator(null);
        return b;
    }

    static TextView label(Context c, String text, float size, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(Typeface.DEFAULT, bold ? Typeface.BOLD : Typeface.NORMAL);
        return t;
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    /** 顶栏 tab：选中蓝字 + 2dp 蓝底线，未选中灰字。 */
    static TextView tab(Context c, String text, float size) {
        TextView t = label(c, text, size, MUTED, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        return t;
    }

    static void tabOn(TextView t, boolean on) {
        t.setTextColor(on ? BLUE : MUTED);
        t.setBackground(on ? null : null);
        t.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0);
    }

    static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1));
        return v;
    }

    static View gap(Context c, int h) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, h)));
        return v;
    }
}
