package com.local.waylith.port;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.widget.TextView;

import java.util.WeakHashMap;

/**
 * 7.4 · P5 风格转场 + 存储权限闸门 + 启动器整合包条目换肤。
 *
 *  - intro()：进页面时一层黑底红斜带横扫而过，扫干净后整页露出来；
 *  - storageOk()/askStorage()：Android 11+ 必须拿到「所有文件访问」，否则扫不到 Download 里的 zip；
 *  - attachLauncher()：往启动器挂权限提示、并把整合包卡片换成 P5 行样式（黑底 + 左侧红斜条）。
 *
 * 全部用系统 API 自绘，不引资源。
 */
final class Astra7Ui {

    private static boolean askedThisRun = false;

    /** 只在「从没提示过」时弹一次；点过任何按钮就永久安静，重新安装才会再来。 */
    private static boolean gateSeen(android.content.Context c) {
        try {
            return c.getSharedPreferences("astra7", android.content.Context.MODE_PRIVATE)
                    .getBoolean("gate_asked", false);
        } catch (Throwable t) {
            return false;
        }
    }

    private static void markGateSeen(android.content.Context c) {
        try {
            c.getSharedPreferences("astra7", android.content.Context.MODE_PRIVATE)
                    .edit().putBoolean("gate_asked", true).apply();
        } catch (Throwable ignore) {}
    }
    private static final WeakHashMap<View, Boolean> SKINNED = new WeakHashMap<View, Boolean>();
    private static final WeakHashMap<View, Boolean> SKINNED_BTN = new WeakHashMap<View, Boolean>();

    private Astra7Ui() {}

    // =====================================================================
    // 一、转场动画
    // =====================================================================
    static void intro(final Activity a) {
        try {
            final ViewGroup deco = (ViewGroup) a.getWindow().getDecorView();
            if (deco == null) return;
            final Wipe wipe = new Wipe(a);
            ViewGroup.LayoutParams lp = new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            deco.addView(wipe, lp);
            wipe.bringToFront();
            wipe.animateIn();
        } catch (Throwable t) {
            android.util.Log.w("Astra7", "intro failed: " + t);
        }
    }

    /** 整页黑底 + 红色斜带横扫，450ms 后自行移除。 */
    private static final class Wipe extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float t = 0f;
        private final Handler ui = new Handler(Looper.getMainLooper());
        private final DecelerateInterpolator ease = new DecelerateInterpolator(1.6f);
        private boolean done = false;

        Wipe(Context c) {
            super(c);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(dp(c, 2));
            line.setColor(0xCCFFFFFF);
        }

        void animateIn() {
            final long start = System.currentTimeMillis();
            final long dur = 460;
            postOnAnimation(new Runnable() {
                public void run() {
                    float k = (System.currentTimeMillis() - start) / (float) dur;
                    if (k >= 1f) k = 1f;
                    t = k;
                    invalidate();
                    if (k < 1f) postOnAnimation(this);
                    else finish();
                }
            });
        }

        private void finish() {
            if (done) return;
            done = true;
            try {
                ((ViewGroup) getParent()).removeView(this);
            } catch (Throwable ignore) {}
        }

        @Override
        protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            float e = ease.getInterpolation(t);

            // 黑底：前 55% 全遮，之后淡出
            float blackA = t < 0.55f ? 1f : Math.max(0f, 1f - (t - 0.55f) / 0.45f);
            p.setColor(0xFF070707);
            p.setAlpha((int) (255 * blackA));
            cv.drawRect(0, 0, w, h, p);

            // 主红斜带：从屏幕左侧扫到右侧外
            float sx = -0.35f * w + (1.5f * w) * e;
            float bw = 0.62f * w;
            float skew = 0.22f * w;
            path.reset();
            path.moveTo(sx, 0);
            path.lineTo(sx + bw, 0);
            path.lineTo(sx + bw - skew, h);
            path.lineTo(sx - skew, h);
            path.close();
            p.setColor(P5.COLD);
            p.setAlpha((int) (255 * Math.max(0f, 1.1f - t)));
            cv.drawPath(path, p);

            // 两条白细斜线跟在红带后
            line.setAlpha((int) (230 * Math.max(0f, 1.05f - t)));
            for (int i = 1; i <= 2; i++) {
                float ox = sx - dp(getContext(), 26) * i;
                cv.drawLine(ox, 0, ox - skew, h, line);
            }
            line.setAlpha((int) (255 * Math.min(1f, Math.max(0f, (t - 0.05f) * 3))));
        }
    }

    // =====================================================================
    // 二、存储权限（Android 11+ 的「所有文件访问」）
    // =====================================================================
    static boolean storageOk(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                return Environment.isExternalStorageManager();
            }
            return c.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    static void askStorage(final Activity a) {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                i.setData(Uri.parse("package:" + a.getPackageName()));
                a.startActivity(i);
            } else {
                a.requestPermissions(new String[]{
                        android.Manifest.permission.READ_EXTERNAL_STORAGE}, 7712);
            }
        } catch (Throwable t) {
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Throwable t2) {
                android.util.Log.w("Astra7", "ask storage: " + t2);
            }
        }
    }

    /** 没权限就弹一个 P5 深色弹窗，说清「普通存储权限不够」。 */
    static void storageGate(final Activity a) {
        if (storageOk(a)) return;
        if (askedThisRun) return;
        if (storageOk(a)) return;
        if (gateSeen(a)) return;
        askedThisRun = true;
        markGateSeen(a);
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            public void run() {
                try {
                    P5.dlg(a)
                            .setTitle("导入前先开一个权限")
                            .setMessage("Android 11 以后要列 Download 里的整合包，必须开「所有文件访问」。\n\n"
                                    + "注意：应用信息里的「存储」权限给了也没用（系统不允许普通权限读 zip 文件），"
                                    + "要在设置里把「所有文件访问 / 管理所有文件」打开，回来点「刷新」就能看到包。")
                            .setPositiveButton("去开启", new android.content.DialogInterface.OnClickListener() {
                                public void onClick(android.content.DialogInterface d, int w) {
                                    askStorage(a);
                                }
                            })
                            .setNeutralButton("仍然用选 zip", null)
                            .setNegativeButton("稍后", null)
                            .show();
                } catch (Throwable t) {
                    android.util.Log.w("Astra7", "storage gate: " + t);
                }
            }
        }, 900);
    }

    // =====================================================================
    // 三、启动器整合包条目换肤
    // =====================================================================
    /** 2.6 的界面是稍后才挂到 decor 上的，会盖住我们注入的入口，要在每次布局后把 chip 提回最上层。 */
    static void bringChipsToFront() {
        try {
            for (int i = 0; i < CHIPS.size(); i++) {
                View v = CHIPS.get(i).get();
                if (v != null) {
                    v.bringToFront();
                    v.setElevation(P5.dp(v.getContext(), 12));
                }
            }
        } catch (Throwable ignore) {}
    }

    static final java.util.ArrayList<java.lang.ref.WeakReference<View>> CHIPS =
            new java.util.ArrayList<java.lang.ref.WeakReference<View>>();

    static void registerChip(View v) {
        CHIPS.add(new java.lang.ref.WeakReference<View>(v));
    }

    static void attachLauncher(final Activity host) {
        try {
            final ViewGroup deco = (ViewGroup) host.getWindow().getDecorView();
            skinPass(deco);
            typefacePass(deco);
                            skinButtons(deco);
            // 列表刷新后重新套一遍（节流：500ms 内只跑一次）
            deco.getViewTreeObserver().addOnGlobalLayoutListener(
                    new ViewTreeObserver.OnGlobalLayoutListener() {
                        private long last = 0;

                        public void onGlobalLayout() {
                            long now = System.currentTimeMillis();
                            if (now - last < 500) return;
                            last = now;
                            skinPass(deco);
                            skinButtons(deco);
                            bringChipsToFront();
                        }
                    });
            // 2.6 的列表会反复重绘/重建行（只 invalidate 不 layout 时 global layout 收不到），
            // 用低频轮询兜底，保证每一批新行都换到 P5 皮肤。
            final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            final Runnable tick = new Runnable() {
                public void run() {
                    try {
                        if (host.isFinishing()) return;
                        skinPass(deco);
                        skinButtons(deco);
                        bringChipsToFront();
                        FoolMark.tick(host);
                        h.postDelayed(this, 800);
                    } catch (Throwable ignore) {}
                }
            };
            h.postDelayed(tick, 800);
            storageGate(host);
            // 7.8 傻瓜版：首次启动把 assets/pack.zip 释放到 packs 并自动导入（普通版空操作）
            AutoSetup.boot(host);
            // 7.7 自检：模组排序表 / 版本线不一致会在启动前修掉，避免进游戏黑屏
            AstraSelfCheck.run(host);
        } catch (Throwable t) {
            android.util.Log.w("Astra7", "attach launcher: " + t);
        }
    }

    /** 把启动器里的按钮统一成 P5 斜块：主操作红底，其余黑底白边。 */
    private static final java.util.HashMap<View, Boolean> TYPED = new java.util.HashMap<View, Boolean>();

    /** 启动器统一字体：标题/按钮/列表全部换成 P5 味的窄体粗黑。 */
    static void typefacePass(View v) {
        try {
            if (v instanceof TextView) {
                TextView tv = (TextView) v;
                if (TYPED.containsKey(v)) return;
                CharSequence cs = tv.getText();
                String txt = cs == null ? "" : cs.toString();
                if (txt.trim().isEmpty()) return;
                boolean cjk = false;
                for (int k = 0; k < txt.length(); k++) {
                    if (txt.charAt(k) > 0x2E80) { cjk = true; break; }
                }
                if (cjk) {
                    // 中文没有现成的 P5 体：窄体 + 文字收窄 + 0 半径阴影做伪粗，观感更硬
                    tv.setTypeface(android.graphics.Typeface.create(
                            "sans-serif-condensed", android.graphics.Typeface.BOLD));
                    tv.setTextScaleX(0.93f);
                    tv.setShadowLayer(P5.dp(tv.getContext(), 1.1f), 0, 0, tv.getCurrentTextColor());
                } else {
                    tv.setTypeface(P5.display(tv.getContext()));
                }
                tv.setLetterSpacing(0.05f);
                TYPED.put(v, Boolean.TRUE);
            }
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) typefacePass(g.getChildAt(i));
            }
        } catch (Throwable th) {
        }
    }

    static void skinButtons(View v) {
        try {
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) skinButtons(g.getChildAt(i));
            }
            if (!(v instanceof TextView)) return;
            TextView tv = (TextView) v;
            if (!v.isClickable()) return;
            if (SKINNED_BTN.containsKey(v)) return;
            CharSequence cs = tv.getText();
            String txt = cs == null ? "" : cs.toString().trim();
            if (txt.isEmpty() || txt.length() > 12) return;
            if (txt.contains("模组管理")) return;
            // 圆形/大图块（比如中间的启动圆环）不碰
            int w = v.getWidth(), h = v.getHeight();
            if (w > 0 && h > 0 && Math.abs(w - h) < w * 0.15f && w > dp(v.getContext(), 90)) return;

            boolean isButton = v instanceof android.widget.Button;
            if (!isButton && v.getBackground() == null) return;
            if (h > 0 && h < dp(v.getContext(), 32)) return;

            boolean primary = txt.contains("选文件夹") || txt.contains("选 zip") || txt.contains("选zip")
                    || txt.contains("导入 / 更新") || txt.contains("导入/更新")
                    || txt.contains("开始") || txt.contains("查询") || txt.contains("保存");

            tv.setTextColor(primary ? P5.WHITE : 0xFFF3F0E9);
            tv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            tv.setGravity(android.view.Gravity.CENTER);
            if (isButton) ((android.widget.Button) tv).setAllCaps(false);
            v.setBackground(P5.slantShadow(v.getContext(),
                    primary ? P5.COLD : P5.COLD_BG,
                    primary ? 0 : P5.COLD_LINE, 1.5f, 9));
            v.setElevation(0);
            SKINNED_BTN.put(v, Boolean.TRUE);
        } catch (Throwable t) {
            android.util.Log.w("Astra7", "skin button: " + t);
        }
    }

    private static void skinPass(View v) {
        try {
            skinByAnchor(v);
            if (v instanceof android.widget.ListView) {
                android.widget.ListView lv = (android.widget.ListView) v;
                if (!SKINNED.containsKey(lv)) {
                    lv.setBackground(new PanelBg(lv.getContext()));
                    lv.setDivider(null);
                    SKINNED.put(lv, Boolean.TRUE);
                }
                for (int i = 0; i < lv.getChildCount(); i++) skinRow(lv.getChildAt(i));
                return;
            }
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) skinPass(g.getChildAt(i));
            }
            if (v instanceof android.widget.Button) return;
            if (!(v instanceof ViewGroup)) return;
            ViewGroup row = (ViewGroup) v;
            if (SKINNED.containsKey(row)) return;
            if (row.getBackground() == null) return;
            int w = row.getWidth(), h = row.getHeight();
            if (w <= 0 || h <= 0) return;
            if (h < dp(row.getContext(), 36)) return;
            int texts = 0;
            TextView title = null;
            for (int i = 0; i < row.getChildCount(); i++) {
                View c = row.getChildAt(i);
                if (c instanceof TextView) {
                    texts++;
                    if (title == null || ((TextView) c).getTextSize() > title.getTextSize()) {
                        title = (TextView) c;
                    }
                }
            }
            if (texts < 1) return;

            row.setBackground(new RowBg(row.getContext()));
            row.setPadding(row.getPaddingLeft(), row.getPaddingTop(),
                    row.getPaddingRight(), row.getPaddingBottom());
            if (title != null) {
                title.setTextColor(0xFFFFFBF4);
                title.setTypeface(Typeface.DEFAULT_BOLD);
                if (title.getTextSize() < dp(row.getContext(), 13)) {
                    title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                            dp(row.getContext(), 14));
                }
            }
            for (int i = 0; i < row.getChildCount(); i++) {
                View c = row.getChildAt(i);
                if (c instanceof TextView && c != title) {
                    TextView tv = (TextView) c;
                    int cur = tv.getCurrentTextColor();
                    // 只把蓝色/灰色的次要信息改成 P5 暖灰，红色的保留
                    int r = (cur >> 16) & 0xFF, b = cur & 0xFF;
                    if (!(r > 150 && b < 90)) tv.setTextColor(P5.COLD_DIM);
                }
            }
            SKINNED.put(row, Boolean.TRUE);
        } catch (Throwable t) {
            android.util.Log.w("Astra7", "skin row: " + t);
        }
    }

    /** 用文案当锚点：把承载它的那一层容器换成 PanelBg（2.6 的深蓝渐变框只在这里出现）。 */
    private static void skinByAnchor(View v) {
        try {
            if (!(v instanceof TextView)) return;
            CharSequence cs = ((TextView) v).getText();
            if (cs == null) return;
            String t = cs.toString();
            boolean hit = t.equals("整合包信息") || t.equals("运行日志") || t.equals("资源库")
                    || t.startsWith("整合包（") || t.startsWith("整合包(");
            if (!hit) return;
            int sw = v.getResources().getDisplayMetrics().widthPixels;
            int sh = v.getResources().getDisplayMetrics().heightPixels;
            View cur = v;
            ViewGroup best = null;
            for (int i = 0; i < 6 && cur.getParent() instanceof ViewGroup; i++) {
                ViewGroup par = (ViewGroup) cur.getParent();
                int w = par.getWidth(), h = par.getHeight();
                if (w > sw * 0.5f && w < sw * 0.95f && h > 0 && h < sh * 0.9f) best = par;
                cur = par;
            }
            if (best == null) return;
            if (SKINNED.containsKey(best)) return;
            best.setBackground(new PanelBg(best.getContext()));
            clearBigBgs(best, best.getWidth(), best.getHeight());
            SKINNED.put(best, Boolean.TRUE);
        } catch (Throwable ignore) {}
    }

    /** 把面板里占大面积的子容器底色清掉（只清容器，不动文字/按钮）。 */
    private static void clearBigBgs(View v, int pw, int ph) {
        try {
            if (!(v instanceof ViewGroup)) return;
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View c = g.getChildAt(i);
                if (c instanceof android.widget.TextView || c instanceof android.widget.Button) continue;
                if (c.getBackground() != null
                        && c.getHeight() >= ph * 0.30f
                        && c.getWidth() >= pw * 0.30f) {
                    c.setBackgroundColor(0);
                }
                if (c instanceof ViewGroup) clearBigBgs(c, pw, ph);
            }
        } catch (Throwable ignore) {}
    }

    private static void skinRow(View v) {
        try {
            if (!(v instanceof ViewGroup)) return;
            ViewGroup row = (ViewGroup) v;
            if (SKINNED.containsKey(row)) return;
            if (row.getBackground() == null) return;
            int h = row.getHeight();
            if (h <= 0) return;
            TextView title = null;
            int texts = 0;
            for (int i = 0; i < row.getChildCount(); i++) {
                View c = row.getChildAt(i);
                if (c instanceof TextView) {
                    texts++;
                    if (title == null || ((TextView) c).getTextSize() > title.getTextSize()) title = (TextView) c;
                } else if (c instanceof ViewGroup) {
                    ViewGroup cc = (ViewGroup) c;
                    for (int j = 0; j < cc.getChildCount(); j++) {
                        View g = cc.getChildAt(j);
                        if (g instanceof TextView) {
                            texts++;
                            if (title == null || ((TextView) g).getTextSize() > title.getTextSize()) title = (TextView) g;
                        }
                    }
                }
            }
            if (texts == 0) return;
            row.setBackground(new RowBg(row.getContext()));
            if (title != null) {
                title.setTextColor(0xFFFFFBF4);
                title.setTypeface(Typeface.DEFAULT_BOLD);
            }
            SKINNED.put(row, Boolean.TRUE);
        } catch (Throwable t) {
            android.util.Log.w("Astra7", "skin row: " + t);
        }
    }

    /** 面板：纯黑 + 1dp 冷灰描边 + 左上角红短杠，替掉旧的深蓝渐变框。 */
    static class PanelBg extends android.graphics.drawable.Drawable {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();
        private final float d;
        PanelBg(android.content.Context c) { d = c.getResources().getDisplayMetrics().density; }
        public void draw(android.graphics.Canvas cv) {
            r.set(getBounds());
            p.setStyle(android.graphics.Paint.Style.FILL);
            p.setColor(0xFF04090E);
            cv.drawRoundRect(r, 8 * d, 8 * d, p);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeWidth(1 * d);
            p.setColor(0xFF1B3C4E);
            r.inset(0.5f * d, 0.5f * d);
            cv.drawRoundRect(r, 8 * d, 8 * d, p);
            p.setStyle(android.graphics.Paint.Style.FILL);
            p.setColor(0xFF63C8FF);
            cv.drawRect(r.left + 10 * d, r.top, r.left + 10 * d + 34 * d, r.top + 3 * d, p);
        }
        public void setAlpha(int a) {}
        public void setColorFilter(android.graphics.ColorFilter cf) {}
        public int getOpacity() { return android.graphics.PixelFormat.OPAQUE; }
    }

    /** 黑底 + 细边 + 左侧红斜条 + 右上小红角，和模组列表同一套观感。 */
    private static final class RowBg extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final float d;

        RowBg(Context c) {
            d = c.getResources().getDisplayMetrics().density;
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(1.2f * d);
            edge.setColor(P5.COLD_LINE);
        }

        @Override
        public void draw(Canvas cv) {
            Rect b = getBounds();
            p.setColor(0xFF071018);
            cv.drawRect(b, p);

            // 左侧红斜条
            float sw = 9 * d, sk = 7 * d;
            path.reset();
            path.moveTo(b.left, b.top);
            path.lineTo(b.left + sw, b.top);
            path.lineTo(b.left + sw - sk, b.bottom);
            path.lineTo(b.left - sk, b.bottom);
            path.close();
            p.setColor(P5.COLD);
            cv.drawPath(path, p);

            // 右上角一小段红斜线
            p.setColor(0xFF63C8FF);
            p.setAlpha(90);
            float len = 46 * d;
            path.reset();
            path.moveTo(b.right - len, b.top);
            path.lineTo(b.right - len + 8 * d, b.top);
            path.lineTo(b.right - len + 8 * d - 14 * d, b.top + 14 * d);
            path.lineTo(b.right - len - 14 * d, b.top + 14 * d);
            path.close();
            cv.drawPath(path, p);

            cv.drawRect(b.left + sw - sk, b.top, b.right, b.bottom, edge);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    private static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }
}
