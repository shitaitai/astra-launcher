package com.local.waylith.port;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Locale;

/**
 * 7.6 · 内存分配：让玩家自己决定给游戏多大的托管堆上限。
 *
 * 落点是 game/RimWorld.runtimeconfig.json 的 System.GC.HeapHardLimit，
 * 0 表示不限制（默认），上限取设备物理内存。
 * 只改这一个键，其余内容原样保留，第一次改之前留一份 .astra-bak。
 */
public final class MemoryCtl {

    private static final String PREFS = "astra_mem";
    private static final String KEY_MB = "limit_mb";
    private static final String TARGET = "System.GC.HeapHardLimit";
    private static final int STEP = 256;
    private static final int MIN_MB = 1024;

    private MemoryCtl() {
    }

    // ------------------------------------------------------------------ 设备

    public static int totalMb(Context c) {
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return (int) (mi.totalMem / 1048576L);
        } catch (Throwable t) {
            return 8192;
        }
    }

    /** 滑块上限：不四舍五入到 STEP，零头留着，保证最大档就是「整机内存」。 */
    static int maxMb(Context c) {
        int total = totalMb(c);
        return total < MIN_MB * 2 ? MIN_MB * 2 : total;
    }

    // ------------------------------------------------------------------ 存取

    public static int limitMb(Context c) {
        try {
            // 9.4 · 补丁优先：agent 给的 mem.limitMb 覆盖玩家手选（0 表示不限制，也是合法值）
            int patched = PatchStore.limitMb(c);
            if (patched >= 0) return patched;
            return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_MB, 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static void saveMb(Context c, int mb) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_MB, mb).apply();
    }

    public static File runtimeConfig(Context c) {
        File ext = c.getExternalFilesDir(null);
        File base = ext != null ? ext : c.getFilesDir();
        return new File(new File(base, "game"), "RimWorld.runtimeconfig.json");
    }

    /** 把上限写进 runtimeconfig；mb<=0 表示不限制。 */
    public static boolean apply(Context c, int mb) {
        File f = runtimeConfig(c);
        if (!f.isFile()) return false;
        try {
            String s = read(f);
            String value = mb <= 0 ? "0" : Long.toString((long) mb * 1048576L);
            String entry = "\"" + TARGET + "\": " + value + ",";
            // 已经是这个值就当写过了：每次启动都会调用这里，别每次都重写文件
            if (mb > 0 && s.replaceAll("\\s+", "").contains("\"" + TARGET + "\":" + value)) {
                saveMb(c, mb);
                return true;
            }
            if (s.contains("\"" + TARGET + "\"")) {
                s = s.replaceAll("\"" + TARGET + "\"\\s*:\\s*[0-9]+", "\"" + TARGET + "\": " + value);
            } else {
                int at = s.indexOf("\"configProperties\"");
                int brace = at < 0 ? -1 : s.indexOf('{', at);
                if (brace < 0) return false;
                s = s.substring(0, brace + 1) + "\n      " + entry + s.substring(brace + 1);
            }
            File bak = new File(f.getParentFile(), "RimWorld.runtimeconfig.json.astra-bak");
            if (!bak.exists()) copy(f, bak);
            FileOutputStream o = new FileOutputStream(f);
            o.write(s.getBytes("UTF-8"));
            o.flush();
            o.close();
            saveMb(c, mb);
            AstraLog.event(c, "mem limit · " + (mb <= 0 ? "不限制" : mb + " MB"));
            return true;
        } catch (Throwable t) {
            AstraLog.event(c, "mem limit failed · " + t);
            return false;
        }
    }

    /** 读回 runtimeconfig 里真正生效的那一档；读不到给 -1。 */
    public static int effectiveMb(Context c) {
        try {
            File f = runtimeConfig(c);
            if (!f.isFile()) return -1;
            String s = read(f);
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\"" + TARGET + "\"\\s*:\\s*([0-9]+)").matcher(s);
            if (!m.find()) return 0;
            long v = Long.parseLong(m.group(1));
            return (int) (v / 1048576L);
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 系统与 GPU 要占掉的那部分。8 GB 机留给游戏之外的开销就是 2.5～3 GB，
     * 上限一旦顶到整机内存，LMKD 会直接把进程按死（崩溃报告-20261205 就是这么死的）。
     */
    public static int ceilingMb(Context c) {
        int total = totalMb(c);
        // 9.4 · 补丁可以按整机百分比重定天花板（30~55），没打补丁就还是按固定预留算
        int pct = PatchStore.ceilingPct(c);
        if (pct > 0) {
            int v = total * pct / 100;
            return v < MIN_MB ? MIN_MB : (v / 128) * 128;
        }
        int reserve = total >= 12288 ? 3584 : (total >= 8192 ? 3072 : 2560);
        int v = total - reserve;
        return v < MIN_MB ? MIN_MB : (v / 128) * 128;
    }

    static String label(Context c, int mb) {
        if (mb <= 0) return "自动（按整机 " + totalMb(c) + " MB 推 · 推荐）";
        int pct = mb * 100 / Math.max(1, totalMb(c));
        String tail = mb > ceilingMb(c) ? " · 偏高一档，容易被系统杀" : "";
        return mb + " MB（设备 " + totalMb(c) + " MB 的 " + pct + "%）" + tail;
    }

    // ------------------------------------------------------------------ 启动器常驻滑块

    /**
     * 启动器左下角一条常驻滑块：拖完松手就写盘，不弹窗、不占按钮位。
     * 左端 = 不限，右端 = 整机内存。
     */
    public static void attach(final Activity a, ViewGroup deco) {
        try {
            hideHint(deco);

            final int total = maxMb(a);
            final int steps = Math.max(1, (total - MIN_MB) / STEP);

            final LinearLayout box = new LinearLayout(a);
            box.setOrientation(LinearLayout.HORIZONTAL);
            box.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(P5.BLACK);
            bg.setStroke(P5.dp(a, 1), P5.LINE);
            box.setBackground(bg);
            box.setPadding(P5.dp(a, 8), 0, P5.dp(a, 6), 0);

            final TextView title = new TextView(a);
            title.setText(memLine(limitMb(a), total));
            title.setTextSize(10);
            title.setTextColor(P5.PAPER);
            title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            title.setSingleLine(true);
            box.addView(title);

            final SeekBar bar = new SeekBar(a);
            bar.setMax(steps + 1);
            int cur = limitMb(a);
            bar.setProgress(cur <= 0 ? 0 : 1 + Math.max(0, Math.min(steps, (cur - MIN_MB) / STEP)));
            final RgbBar rgb = new RgbBar(a);
            bar.setProgressDrawable(rgb);
            // 换掉 drawable 后 level 会被清零，手动同步一次，否则灯带画不出来
            rgb.setLevel(Math.round(bar.getProgress() * 10000f / bar.getMax()));
            // 辉光用的是 BlurMaskFilter，硬件加速下不生效，这个控件走软件层
            bar.setLayerType(android.view.View.LAYER_TYPE_SOFTWARE, null);
            android.graphics.drawable.GradientDrawable thumb = new android.graphics.drawable.GradientDrawable();
            thumb.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            thumb.setColor(0xFFFFFFFF);
            thumb.setStroke(P5.dp(a, 2), 0xFF000000);
            thumb.setSize(P5.dp(a, 18), P5.dp(a, 18));
            bar.setThumb(thumb);
            bar.setThumbOffset(0);
            android.graphics.drawable.GradientDrawable track = new android.graphics.drawable.GradientDrawable();
            track.setCornerRadius(P5.dp(a, 4));
            track.setColor(0xFF1A1A1A);
            track.setStroke(1, P5.LINE);
            bar.setBackground(track);
            bar.setPadding(P5.dp(a, 3), 0, P5.dp(a, 3), 0);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, P5.dp(a, 24), 1f);
            blp.leftMargin = P5.dp(a, 6);
            box.addView(bar, blp);
            // 灯带动画：33ms 刷一次，只重绘这个小控件
            final android.os.Handler anim = new android.os.Handler(android.os.Looper.getMainLooper());
            final Runnable pulse = new Runnable() {
                public void run() {
                    try {
                        if (a.isFinishing()) return;
                        bar.invalidate();
                        anim.postDelayed(this, 33);
                    } catch (Throwable t) {
                    }
                }
            };
            anim.postDelayed(pulse, 33);

            final int[] picked = new int[]{cur};
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                    picked[0] = p == 0 ? 0 : Math.min(total, MIN_MB + (p - 1) * STEP);
                    rgb.setLevel(Math.round(p * 10000f / Math.max(1, sb.getMax())));
                    if (fromUser) title.setText(memLine(picked[0], total));
                }

                public void onStartTrackingTouch(SeekBar sb) {
                }

                public void onStopTrackingTouch(SeekBar sb) {
                    if (picked[0] == limitMb(a)) return;
                    boolean ok = apply(a, picked[0]);
                    title.setText(memLine(picked[0], total));
                    Toast.makeText(a, ok
                            ? "内存上限 " + shortMem(picked[0]) + "，重开游戏生效"
                            : "写不进去，先确认游戏已经导入过", Toast.LENGTH_SHORT).show();
                }
            });

            // deco 还没量完时宽度是 0，会按整屏宽算导致摆到屏幕外，所以等量完再放
            final Runnable place = new Runnable() {
                int tries = 0;

                public void run() {
                    int decoW = deco.getWidth();
                    if (decoW <= 0 && tries++ < 20) {
                        deco.postDelayed(this, 200);
                        return;
                    }
                    if (decoW <= 0) decoW = a.getResources().getDisplayMetrics().widthPixels;
                    // 右边界贴着右侧信息面板，而不是整屏右缘（整屏右缘有系统侧栏，看着像溢出）
                    int panelRight = (int) (decoW * 0.865f);
                    int railW = Math.min(P5.dp(a, 230), (int) (decoW * 0.42f));
                    int rightMargin = Math.max(P5.dp(a, 12), decoW - panelRight + P5.dp(a, 4));
                    if (rightMargin < P5.dp(a, 12)) rightMargin = P5.dp(a, 12);
                    if (rightMargin + railW > decoW - P5.dp(a, 8)) {
                        railW = Math.max(P5.dp(a, 120), decoW - P5.dp(a, 8) - rightMargin);
                    }
                    android.widget.FrameLayout.LayoutParams lp =
                            new android.widget.FrameLayout.LayoutParams(railW, P5.dp(a, 30));
                    lp.gravity = Gravity.BOTTOM | Gravity.END;
                    lp.rightMargin = rightMargin;
                    lp.bottomMargin = P5.dp(a, 2);
                    box.setLayoutParams(lp);
                    if (box.getParent() == null) deco.addView(box);
                    deco.bringChildToFront(box);
                }
            };
            deco.post(place);
        } catch (Throwable t) {
            AstraLog.event(a, "mem slider attach failed · " + t);
        }
    }


    /** 右侧信息面板的右边界（deco 坐标系）；找不到就用整屏右缘。 */
    private static int panelRight(Activity a, ViewGroup deco, int fallback) {
        try {
            View anchor = findText(deco, "复制日志");
            if (anchor == null) anchor = findText(deco, "整合包信息");
            if (anchor == null) return fallback;
            int[] lb = new int[2];
            int[] ld = new int[2];
            anchor.getLocationOnScreen(lb);
            deco.getLocationOnScreen(ld);
            int r = lb[0] - ld[0] + anchor.getWidth();
            return r > 0 ? r : fallback;
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static View findText(ViewGroup root, String key) {
        java.util.ArrayList<View> stack = new java.util.ArrayList<View>();
        stack.add(root);
        while (!stack.isEmpty()) {
            View v = stack.remove(stack.size() - 1);
            if (v instanceof TextView) {
                CharSequence t = ((TextView) v).getText();
                if (t != null && t.toString().contains(key)) return v;
                continue;
            }
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) stack.add(g.getChildAt(i));
            }
        }
        return null;
    }

    /** 底部那句「先选文件夹…」的提示让位给滑块。 */
    private static void hideHint(ViewGroup root) {
        for (int i = 0; i < root.getChildCount(); i++) {
            View v = root.getChildAt(i);
            if (v instanceof TextView) {
                CharSequence t = ((TextView) v).getText();
                if (t != null && t.toString().trim().startsWith("先选文件夹")) {
                    v.setVisibility(View.GONE);
                    return;
                }
            }
            if (v instanceof ViewGroup) {
                hideHint((ViewGroup) v);
            }
        }
    }

    /** 一行文案：内存 4.0/7.2G。 */
    private static String memLine(int mb, int total) {
        if (mb <= 0) return "内存上限 · 自动（约 " + gb(autoMbFor(total)) + "）";
        return "内存上限分配 " + shortMem(mb);
    }

    /** 9.3 自动档：按整机内存分三档，并留够系统/GPU 的口粮。 */
    public static int autoMbFor(int total) {
        int pct = total >= 12288 ? 55 : (total >= 8192 ? 52 : 50);
        int v = total * pct / 100;
        int reserve = total - v;
        int need = total >= 12288 ? 3584 : (total >= 8192 ? 3072 : 2560);
        if (reserve < need) v = total - need;
        v = (v / 128) * 128;
        if (v < MIN_MB) v = MIN_MB;
        if (v > total) v = total;
        return v;
    }

    static String shortMem(int mb) {
        return mb <= 0 ? "自动" : gb(mb);
    }

    private static String gb(int mb) {
        return String.format(Locale.US, "%.1fG", mb / 1024f);
    }

    // ------------------------------------------------------------------ 工具

    private static String read(File f) throws IOException {
        RandomAccessFile r = new RandomAccessFile(f, "r");
        try {
            byte[] b = new byte[(int) r.length()];
            r.readFully(b);
            return new String(b, "UTF-8");
        } finally {
            r.close();
        }
    }

    private static void copy(File a, File b) throws IOException {
        java.io.FileInputStream in = new java.io.FileInputStream(a);
        try {
            FileOutputStream out = new FileOutputStream(b);
            try {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }

    /** 启动器里显示用：当前值 + 设备总量，一行。 */
    public static String chipText(Context c) {
        int mb = limitMb(c);
        return mb <= 0 ? "内存 · 不限" : "内存 · " + mb + "M";
    }

    /** 内存条：一条会流动、会呼吸、带辉光的 RGB 灯带。 */
    static class RgbBar extends android.graphics.drawable.Drawable {
        private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint slot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] HUES = new int[]{
                0xFFFF2A16, 0xFFFF8A00, 0xFFFFE000, 0xFF33D17A,
                0xFF00D0E0, 0xFF3A7BFF, 0xFFB44BFF, 0xFFFF2A16};
        private final int radius, hid, wid, pad, glowW;
        private LinearGradient grad;
        private final Matrix mx = new Matrix();
        private int gradW = -1;

        RgbBar(Context c) {
            radius = P5.dp(c, 5);
            hid = P5.dp(c, 20);
            wid = P5.dp(c, 160);
            pad = P5.dp(c, 3);
            glowW = P5.dp(c, 5);
            core.setStyle(Paint.Style.FILL);
            glow.setStyle(Paint.Style.FILL);
            glow.setMaskFilter(new android.graphics.BlurMaskFilter(glowW, android.graphics.BlurMaskFilter.Blur.NORMAL));
            shine.setStyle(Paint.Style.FILL);
            shine.setColor(0x33FFFFFF);
            slot.setStyle(Paint.Style.FILL);
            slot.setColor(0xFF141414);
        }

        @Override
        public int getIntrinsicHeight() {
            return hid;
        }

        @Override
        public int getIntrinsicWidth() {
            return wid;
        }

        @Override
        public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;

            long now = System.currentTimeMillis();
            // 灯带整体在呼吸（alpha 90~200），颜色同时在流动
            int breathe = (int) (95 + 105 * Math.abs(Math.sin(now / 1500.0)));

            android.graphics.RectF full = new android.graphics.RectF(
                    b.left + pad, b.top + b.height() * 0.30f,
                    b.right - pad, b.bottom - b.height() * 0.30f);
            c.drawRoundRect(full, radius, radius, slot);

            int level = getLevel();
            if (level <= 0) return;
            float cut = b.left + pad + (full.width()) * level / 10000f;
            if (cut <= full.left + 1) return;

            if (grad == null || gradW != b.width()) {
                gradW = b.width();
                grad = new LinearGradient(0, 0, b.width() * 2f, 0, HUES, null, Shader.TileMode.REPEAT);
            }
            // 流光：整条渐变向左平移，看起来灯在跑
            mx.setTranslate(-(now % 2600L) / 2600f * b.width() * 2f, 0);
            grad.setLocalMatrix(mx);
            core.setShader(grad);
            glow.setShader(grad);
            core.setAlpha(breathe);
            glow.setAlpha((int) (breathe * 0.55f));

            android.graphics.RectF lit = new android.graphics.RectF(full);
            lit.right = Math.max(lit.left + radius, cut);

            c.save();
            c.clipRect(b.left, b.top, cut, b.bottom);
            c.drawRoundRect(lit, radius, radius, glow);
            c.drawRoundRect(lit, radius, radius, core);
            // 灯管高光
            android.graphics.RectF hi = new android.graphics.RectF(lit);
            hi.bottom = lit.top + lit.height() * 0.38f;
            c.drawRoundRect(hi, radius, radius, shine);
            c.restore();
        }

        @Override
        protected boolean onLevelChange(int level) {
            invalidateSelf();
            return true;
        }

        @Override
        public void setAlpha(int alpha) {
            core.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter cf) {
            core.setColorFilter(cf);
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }
}
