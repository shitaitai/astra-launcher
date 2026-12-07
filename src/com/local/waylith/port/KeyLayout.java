package com.local.waylith.port;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.WeakHashMap;

/**
 * 10.2 · 旧版界面的按键布局。
 *
 * 旧界面是 7.x 那套代码按屏幕尺寸硬算坐标的，换成 2.2:1 这类「常规比例」以后，
 * 左边那排按钮会互相盖住（模组库压着运行环境那种）。这里做两件事：
 *
 *   1. 自愈：布局完扫一遍可点按钮，两块重叠超过 35% 就把下面那块往下推开，推到不叠为止；
 *   2. 让玩家自己拖：长按 0.4 秒进拖动态，松手记住偏移（SharedPreferences），下次进来还原。
 *
 * 只碰「可点的文字控件」，不动列表行、不动大图块、不动全屏控件，避免把旧界面改坏。
 */
final class KeyLayout {

    private static final String PREFS = "astra_keypos";
    private static final long LONG_PRESS = 420L;
    private static final WeakHashMap<View, Boolean> BOUND = new WeakHashMap<View, Boolean>();
    private static final WeakHashMap<View, Boolean> POSED = new WeakHashMap<View, Boolean>();
    private static final Handler H = new Handler(Looper.getMainLooper());

    private static final class Item {
        View v;
        Rect r = new Rect();
        String key = "";
        boolean userPlaced;
    }

    private KeyLayout() {}

    static void apply(final Activity a) {
        if (a == null) return;
        try {
            final ViewGroup deco = (ViewGroup) a.getWindow().getDecorView();
            if (deco == null) return;
            deco.getViewTreeObserver().addOnGlobalLayoutListener(
                    new ViewTreeObserver.OnGlobalLayoutListener() {
                        private long last;

                        public void onGlobalLayout() {
                            long now = System.currentTimeMillis();
                            if (now - last < 400) return;
                            last = now;
                            pass(a, deco);
                        }
                    });
            deco.post(new Runnable() {
                public void run() {
                    pass(a, deco);
                }
            });
        } catch (Throwable ignore) {
        }
    }

    // ------------------------------------------------------------------ 一遍扫描

    private static void pass(Activity a, ViewGroup deco) {
        try {
            List<Item> list = new ArrayList<Item>();
            collect(a, deco, deco, list);
            if (list.isEmpty()) return;

            // 先把玩家上次拖的位置还原
            for (int i = 0; i < list.size(); i++) {
                Item it = list.get(i);
                if (POSED.containsKey(it.v)) continue;
                float[] p = saved(a, it.key);
                if (p != null) {
                    it.v.setTranslationX(p[0]);
                    it.v.setTranslationY(p[1]);
                    it.userPlaced = true;
                }
                POSED.put(it.v, Boolean.TRUE);
            }

            // 再按「上一次的实际位置」重算一遍矩形
            for (int i = 0; i < list.size(); i++) rectOf(deco, list.get(i));

            // 自愈：谁被谁压住就把下面那块往下推
            Collections.sort(list, new Comparator<Item>() {
                public int compare(Item x, Item y) {
                    return x.r.top - y.r.top;
                }
            });
            int guard = 0;
            for (int i = 0; i < list.size() && guard < 40; i++) {
                for (int j = i + 1; j < list.size() && guard < 40; j++) {
                    Item up = list.get(i), dn = list.get(j);
                    if (up.userPlaced || dn.userPlaced) continue;
                    Rect over = new Rect();
                    if (!over.setIntersect(up.r, dn.r)) continue;
                    int minArea = Math.min(up.r.width() * up.r.height(), dn.r.width() * dn.r.height());
                    if (minArea <= 0) continue;
                    if (over.width() * over.height() * 100 / minArea < 35) continue;
                    int push = (up.r.bottom - dn.r.top) + dp(dn.v.getContext(), 6);
                    if (push <= 0) continue;
                    dn.v.setTranslationY(dn.v.getTranslationY() + push);
                    rectOf(deco, dn);
                    guard++;
                }
            }

            // 最后挂拖动（每块只挂一次）
            for (int i = 0; i < list.size(); i++) bindDrag(a, list.get(i));
        } catch (Throwable ignore) {
        }
    }

    private static void collect(Activity a, ViewGroup parent, ViewGroup deco, List<Item> out) {
        // 列表/滚动容器里的行是复用视图，碰了会把滑动吃掉：整枝跳过
        if (parent instanceof android.widget.AbsListView
                || parent instanceof android.widget.ScrollView
                || parent instanceof android.widget.HorizontalScrollView) {
            return;
        }
        for (int i = 0; i < parent.getChildCount(); i++) {
            View v = parent.getChildAt(i);
            if (v.getVisibility() != View.VISIBLE) continue;
            if (v instanceof ViewGroup) {
                collect(a, (ViewGroup) v, deco, out);
                continue;
            }
            if (!(v instanceof TextView)) continue;
            TextView tv = (TextView) v;
            if (!tv.isClickable()) continue;
            CharSequence cs = tv.getText();
            String txt = cs == null ? "" : cs.toString().trim();
            if (txt.length() == 0 || txt.length() > 12) continue;
            int w = v.getWidth(), h = v.getHeight();
            if (w <= 0 || h <= 0) continue;
            if (h < dp(v.getContext(), 34)) continue;
            if (w > deco.getWidth() * 45 / 100) continue;      // 整行/整屏的控件不动
            if (Math.abs(w - h) < w * 0.15f && w > dp(v.getContext(), 90)) continue; // 中间那个圆环

            Item it = new Item();
            it.v = v;
            it.key = "k_" + txt + "_" + sameTextIndex(out, txt);
            out.add(it);
        }
    }

    private static int sameTextIndex(List<Item> out, String txt) {
        int n = 0;
        for (int i = 0; i < out.size(); i++) {
            if (out.get(i).key.startsWith("k_" + txt + "_")) n++;
        }
        return n;
    }

    private static void rectOf(ViewGroup deco, Item it) {
        int[] loc = new int[2], dl = new int[2];
        it.v.getLocationOnScreen(loc);
        deco.getLocationOnScreen(dl);
        int l = loc[0] - dl[0], t = loc[1] - dl[1];
        it.r.set(l, t, l + it.v.getWidth(), t + it.v.getHeight());
    }

    // ------------------------------------------------------------------ 拖动

    private static void bindDrag(final Activity a, final Item it) {
        final View v = it.v;
        if (BOUND.containsKey(v)) return;
        BOUND.put(v, Boolean.TRUE);
        v.setOnTouchListener(new View.OnTouchListener() {
            private float sx, sy, ox, oy;
            private boolean dragging;
            private final Runnable enter = new Runnable() {
                public void run() {
                    dragging = true;
                    v.setAlpha(0.82f);
                }
            };

            public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        sx = e.getRawX();
                        sy = e.getRawY();
                        ox = v.getTranslationX();
                        oy = v.getTranslationY();
                        dragging = false;
                        H.postDelayed(enter, LONG_PRESS);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!dragging) {
                            if (Math.abs(e.getRawX() - sx) > dp(v.getContext(), 10)
                                    || Math.abs(e.getRawY() - sy) > dp(v.getContext(), 10)) {
                                H.removeCallbacks(enter);      // 是滑动，不是长按
                            }
                            return true;
                        }
                        v.setTranslationX(ox + e.getRawX() - sx);
                        v.setTranslationY(oy + e.getRawY() - sy);
                        return true;
                    case MotionEvent.ACTION_UP:
                        H.removeCallbacks(enter);
                        if (dragging) {
                            dragging = false;
                            v.setAlpha(1f);
                            clampToScreen(v);
                            save(a, it.key, v.getTranslationX(), v.getTranslationY());
                            it.userPlaced = true;
                            toast(a, "已记住位置：长按可再拖");
                        } else {
                            v.performClick();
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        H.removeCallbacks(enter);
                        dragging = false;
                        v.setAlpha(1f);
                        return true;
                }
                return false;
            }
        });
    }

    private static void clampToScreen(View v) {
        try {
            View root = v.getRootView();
            if (root == null) return;
            float maxX = root.getWidth() - v.getWidth();
            float maxY = root.getHeight() - v.getHeight();
            if (v.getTranslationX() > maxX) v.setTranslationX(maxX);
            if (v.getTranslationY() > maxY) v.setTranslationY(maxY);
            if (v.getTranslationX() < -v.getLeft()) v.setTranslationX(-v.getLeft());
            if (v.getTranslationY() < -v.getTop()) v.setTranslationY(-v.getTop());
        } catch (Throwable ignore) {
        }
    }

    // ------------------------------------------------------------------ 存取

    private static float[] saved(Activity a, String key) {
        try {
            SharedPreferences sp = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String s = sp.getString(key, "");
            if (s.length() == 0) return null;
            String[] p = s.split(",");
            if (p.length != 2) return null;
            return new float[]{Float.parseFloat(p[0]), Float.parseFloat(p[1])};
        } catch (Throwable t) {
            return null;
        }
    }

    private static void save(Activity a, String key, float dx, float dy) {
        try {
            a.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(key, dx + "," + dy).apply();
        } catch (Throwable ignore) {
        }
    }

    private static void toast(Activity a, String s) {
        try {
            android.widget.Toast.makeText(a, s, android.widget.Toast.LENGTH_SHORT).show();
        } catch (Throwable ignore) {
        }
    }

    private static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }
}
