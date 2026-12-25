package com.local.waylith.port;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 11.6 · 新界面的统一页壳（PCL 蓝白）。
 *
 * 只干三件事：顶栏（返回 + 标题 + 副标题）、可滚动的正文、可选底栏。
 * 所有二级页都继承它，页面里只关心内容，不再各写一套背景/边框。
 */
abstract class PclPage extends Activity {

    protected final Handler ui = new Handler(Looper.getMainLooper());

    protected LinearLayout body;
    protected LinearLayout dock;
    protected TextView headSub;
    protected TextView headRight;

    private String mTitle = "";
    private String mSub = "";

    /** 子类在 onCreate 之前设标题（默认用类名之外的中文名，需自己给）。 */
    protected void setHead(String title, String sub) {
        mTitle = title == null ? "" : title;
        mSub = sub == null ? "" : sub;
        if (headSub != null) headSub.setText(mSub);
    }

    protected void setSub(String sub) {
        mSub = sub == null ? "" : sub;
        if (headSub != null) headSub.setText(mSub);
    }

    /** 是否要底栏；要的话在 onBuild 里往 dock 里塞控件。 */
    protected boolean hasDock() {
        return false;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        try { AstraLog.init(this); } catch (Throwable ignore) {}
        setContentView(chrome());
        try { onBuild(body); } catch (Throwable t) { toast("页面出错：" + t); }
    }

    protected abstract void onBuild(LinearLayout body);

    // ================================================================ 页壳

    private View chrome() {
        LinearLayout root = PclUi.column(this);
        root.setBackgroundColor(PclUi.BG);

        LinearLayout head = PclUi.row(this);
        head.setBackgroundColor(PclUi.CARD);
        head.setPadding(dp(10), dp(8), dp(16), dp(8));

        TextView back = PclUi.label(this, "‹", 30, PclUi.BLUE, true);
        back.setGravity(Gravity.CENTER);
        back.setPadding(dp(8), 0, dp(10), dp(2));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        head.addView(back);

        LinearLayout col = PclUi.column(this);
        TextView title = PclUi.label(this, mTitle, 19, PclUi.TEXT, true);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        col.addView(title);
        headSub = PclUi.label(this, mSub, 11, PclUi.MUTED, false);
        headSub.setPadding(0, dp(2), 0, 0);
        col.addView(headSub);
        head.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        headRight = PclUi.label(this, "", 12, PclUi.BLUE, true);
        headRight.setPadding(dp(10), dp(6), dp(4), dp(6));
        headRight.setVisibility(View.GONE);
        head.addView(headRight);

        root.addView(head, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View line = PclUi.divider(this);
        root.addView(line);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        body = PclUi.column(this);
        body.setPadding(dp(16), dp(14), dp(16), dp(28));
        sv.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        if (hasDock()) {
            root.addView(PclUi.divider(this));
            dock = PclUi.row(this);
            dock.setBackgroundColor(PclUi.CARD);
            dock.setPadding(dp(16), dp(10), dp(16), dp(10));
            root.addView(dock, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return root;
    }

    // ================================================================ 常用件

    protected int dp(float v) { return PclUi.dp(this, v); }

    protected void toast(final String s) {
        if (s == null) return;
        ui.post(new Runnable() {
            public void run() {
                try { Toast.makeText(PclPage.this, s, Toast.LENGTH_SHORT).show(); }
                catch (Throwable ignore) {}
            }
        });
    }

    protected TextView section(String s) {
        TextView t = PclUi.label(this, s, 12, PclUi.MUTED, true);
        t.setPadding(dp(2), dp(14), 0, dp(8));
        return t;
    }

    protected LinearLayout card() {
        LinearLayout l = PclUi.column(this);
        l.setBackground(PclUi.card(this));
        l.setPadding(dp(14), dp(13), dp(14), dp(13));
        return l;
    }

    /** 一张卡：标题 + 说明 + ›，点击执行 then。 */
    protected LinearLayout entry(String title, String desc, final Runnable then) {
        LinearLayout row = PclUi.row(this);
        row.setBackground(PclUi.card(this));
        row.setPadding(dp(14), dp(13), dp(14), dp(13));
        LinearLayout col = PclUi.column(this);
        col.addView(PclUi.label(this, title, 15, PclUi.TEXT, true));
        if (desc != null && desc.length() > 0) {
            TextView d = PclUi.label(this, desc, 11, PclUi.MUTED, false);
            d.setPadding(0, dp(3), 0, 0);
            col.addView(d);
        }
        row.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(PclUi.label(this, "›", 20, PclUi.BLUE, true));
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (then != null) then.run();
            }
        });
        addToBody(row);
        return row;
    }

    protected void addToBody(View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        body.addView(v, lp);
    }

    protected void addToDock(View v, float weight) {
        if (dock == null) return;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        dock.addView(v, lp);
    }

    protected Button primary(String text) {
        return PclUi.button(this, text, true);
    }

    protected Button ghost(String text) {
        return PclUi.button(this, text, false);
    }

    /** 一行「名称 …… 值」，值可换行。 */
    protected LinearLayout fact(String k, String v) {
        LinearLayout row = PclUi.row(this);
        row.setPadding(0, dp(5), 0, dp(5));
        TextView key = PclUi.label(this, k, 12, PclUi.MUTED, false);
        key.setMinWidth(dp(88));
        row.addView(key);
        TextView val = PclUi.label(this, v == null ? "" : v, 12, PclUi.TEXT, false);
        row.addView(val, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    protected TextView para(String text, float size, int color) {
        TextView t = PclUi.label(this, text, size, color, false);
        t.setLineSpacing(dp(3), 1f);
        return t;
    }

    protected TextView tag(String text) {
        TextView t = PclUi.label(this, text, 11, PclUi.BLUE, true);
        t.setPadding(dp(8), dp(3), dp(8), dp(3));
        t.setBackground(PclUi.round(PclUi.BLUE_SOFT, PclUi.LINE, 8, this));
        return t;
    }
}
