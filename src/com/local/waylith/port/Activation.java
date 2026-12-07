package com.local.waylith.port;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputType;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;

/**
 * 社区版授权门（开源替代实现）。
 *
 * <p>上游发行版的授权模块（永久码校验、体验码发放渠道）不开源，本文件只保留**同样的公开 API**
 * 与一个本地体验模式，让仓库里的其余代码可以直接编译、直接跑：
 *
 * <ul>
 *   <li>首次运行写入 `astra_lic` 的 `first` 时间戳，体验 {@link #TRIAL_DAYS} 天；</li>
 *   <li>永久激活码不接受（返回 {@link #BAD}），授权状态显示"社区版 · 体验中"；</li>
 *   <li>不做联网校验，也不写入任何设备指纹。</li>
 * </ul>
 *
 * <p>要在自己的分支里接自己的授权，只改 {@link #submit(Context, String)} 与 {@link #label(Context)} 即可，
 * 其余 44 个类不依赖授权细节。
 */
final class Activation {

    /** 社区版不提供永久码；发行版在这里维护码表。 */
    static final String KEY = "";

    private static final String PREF = "astra_lic";
    private static final String K_FIRST = "first";
    private static final int TRIAL_DAYS = 30;

    static final int OK_PERM = 0, OK_TRIAL = 1, BAD = 2;

    private Activation() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /** 体验期内视为可用；过期后由调用方拉起 {@link #ask(Activity, Runnable)}。 */
    static boolean isActive(Context c) {
        try {
            long first = sp(c).getLong(K_FIRST, 0L);
            if (first == 0L) {
                first = System.currentTimeMillis();
                sp(c).edit().putLong(K_FIRST, first).apply();
                return true;
            }
            return System.currentTimeMillis() - first <= TRIAL_DAYS * 24L * 60L * 60L * 1000L;
        } catch (Throwable t) {
            return true;
        }
    }

    /** 底部那行小字用的授权状态。 */
    static String label(Context c) {
        try {
            long first = sp(c).getLong(K_FIRST, 0L);
            if (first == 0L) return "社区版 · 未开始体验";
            long left = TRIAL_DAYS * 24L * 60L * 60L * 1000L - (System.currentTimeMillis() - first);
            if (left <= 0L) return "社区版 · 体验已结束";
            long days = left / (24L * 60L * 60L * 1000L);
            return "社区版 · 体验剩余 " + (days <= 1L ? 1L : days) + " 天";
        } catch (Throwable t) {
            return "社区版";
        }
    }

    /** 交一个码进来：社区版一律判为无效，保留 API 形状。 */
    static int submit(Context c, String raw) {
        return BAD;
    }

    /**
     * 门禁弹层：一个输入框 + 一个按钮，确认后回调 {@code then}。
     * 社区版仍然渲染这个弹层（保持界面流程一致），只提示体验期。
     */
    static void ask(final Activity host, final Runnable then) {
        if (host == null) return;
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 48, 48, 48);

        EditText ed = new EditText(host);
        ed.setHint("社区版无需输入码");
        ed.setInputType(InputType.TYPE_CLASS_TEXT);
        box.addView(ed, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        android.widget.Button btn = new android.widget.Button(host);
        btn.setText("继续体验");
        btn.setOnClickListener(new android.view.View.OnClickListener() {
            public void onClick(android.view.View v) {
                try {
                    InputMethodManager im = (InputMethodManager) host.getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (im != null) im.hideSoftInputFromWindow(v.getWindowToken(), 0);
                } catch (Throwable ignore) {}
                if (then != null) then.run();
            }
        });
        box.addView(btn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new android.app.AlertDialog.Builder(host)
                .setTitle("Astra · 社区版")
                .setView(box)
                .setCancelable(false)
                .show();
    }
}
