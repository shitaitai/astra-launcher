package com.local.waylith.port;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

/**
 * 10.1 · Astra「救世主」视觉原语
 *
 * 口径来自品牌文档：墨绿近黑底 + 银白金属棱 + 苔藓绿强调，
 * 冷蓝（#BFE6FF）只做次级高光——启动、链接、进度这类「还在运转」的地方。
 * 一切主页控件共用这套色与形，页面里不允许再自造配色。
 */
final class HubUi {

    /** 主强调色（苔藓亮绿）。变量名沿用 RED，语义已改为“强调”。 */
    static final int RED     = 0xFFA6C076;
    static final int RED_DIM = 0xFF5C7A45;
    static final int INK     = 0xFF070C08;
    static final int PAPER   = 0xFFE9EDE4;
    static final int WHITE   = 0xFFFFFFFF;
    /** 次级高光：冷蓝。只给状态与链接，不做大面积。 */
    static final int GOLD    = 0xFFBFE6FF;
    static final int GRAY    = 0xFF9FAC9B;
    static final int DIM     = 0xFF636F5F;
    static final int GREEN   = 0xFF6FA85A;

    static final int BLUE_HOT  = 0xFFBFE6FF;
    static final int BLUE_DEEP = 0xFF0A1420;
    static final int BLUE_VOID = 0xFF050806;
    /** 银白细棱：分隔线、选中内衬。 */
    static final int CYAN      = 0xFFD7DEDA;
    /** 错误态：锈红，不用荧光红。 */
    static final int ALERT     = 0xFFC0563C;

    private HubUi() { }

    // ---------------------------------------------------------------- 形

    static Path skew(RectF r, float s) {
        Path p = new Path();
        p.moveTo(r.left + s, r.top);
        p.lineTo(r.right, r.top);
        p.lineTo(r.right - s, r.bottom);
        p.lineTo(r.left, r.bottom);
        p.close();
        return p;
    }

    /** 斜切板：填充 + 描边。strokeW<=0 跳过描边。 */
    static void plate(Canvas c, RectF r, float s, int fill, int stroke, float strokeW, Paint p) {
        Path path = skew(r, Math.min(s, r.width() / 2.2f));
        if ((fill >>> 24) != 0) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(fill);
            c.drawPath(path, p);
        }
        if (strokeW > 0 && (stroke >>> 24) != 0) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(strokeW);
            p.setColor(stroke);
            c.drawPath(path, p);
        }
    }

    /**
     * 10.1 金属铭牌：填充 + 银主棱 + 内侧细棱。
     * 比原来的单描边多一道内缩 1.5dp 的暗棱，暗底上才有厚度。
     */
    static void metal(Canvas c, RectF r, float s, int fill, int edge, float edgeW, Paint p) {
        plate(c, r, s, fill, 0, 0, p);
        float cut = Math.min(s, r.width() / 2.2f);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, edgeW));
        p.setColor(edge);
        c.drawPath(skew(r, cut), p);
        RectF in = new RectF(r);
        in.inset(Math.max(1.2f, edgeW), Math.max(1.2f, edgeW));
        p.setStrokeWidth(Math.max(0.8f, edgeW * 0.5f));
        p.setColor(0x33000000);
        c.drawPath(skew(in, cut), p);
        p.setStyle(Paint.Style.FILL);
    }

    /** 板 + 左绿棱 + 内侧银细棱（选中 / 强调态）。 */
    static void plateRedEdge(Canvas c, RectF r, float s, int fill, float edgeW, Paint p) {
        plate(c, r, s, fill, 0, 0, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(RED);
        Path e = new Path();
        e.moveTo(r.left, r.top);
        e.lineTo(r.left + edgeW, r.top);
        e.lineTo(r.left + edgeW - s * 0.55f, r.bottom);
        e.lineTo(r.left - s * 0.55f, r.bottom);
        e.close();
        c.drawPath(e, p);

        // 绿主棱内侧压一条银细棱：金属片的错位高光
        float cw = Math.max(1.2f, edgeW * 0.18f);
        p.setColor(0x88D7DEDA);
        Path e2 = new Path();
        e2.moveTo(r.left + edgeW + cw * 0.7f, r.top);
        e2.lineTo(r.left + edgeW + cw * 1.7f, r.top);
        e2.lineTo(r.left + edgeW + cw * 1.7f - s * 0.55f, r.bottom);
        e2.lineTo(r.left + edgeW + cw * 0.7f - s * 0.55f, r.bottom);
        e2.close();
        c.drawPath(e2, p);
    }

    /** 网点（半调）。step 为格距，r 为点半径。 */
    static void halftone(Canvas c, RectF area, float step, float rad, int col, Paint p) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(col);
        int rows = (int) (area.height() / step) + 1;
        int cols = (int) (area.width() / step) + 1;
        // 点数过多时自动放稀，避免低端机被网点拖死
        int skip = 1;
        while (rows * cols / skip > 5200) skip++;
        for (int j = 0; j < rows; j += skip) {
            for (int i = 0; i < cols; i++) {
                float x = area.left + i * step + (j % 2 == 0 ? 0 : step / 2f);
                float y = area.top + j * step;
                c.drawCircle(x, y, rad, p);
            }
        }
    }

    /** 速度线：从 (x0,y) 向右上/右下扫出的一束细线。 */
    static void speedLines(Canvas c, float x0, float y0, float len, int count,
                           float gap, float width, int col, Paint p) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(width);
        p.setColor(col);
        for (int i = 0; i < count; i++) {
            float y = y0 + i * gap;
            c.drawLine(x0, y, x0 + len, y - len * 0.34f, p);
        }
    }

    /**
     * 斜条纹：在 rect 内铺一组 45° 等距斜条，靠 clip 收边。
     * 用在导轨底、动作区三角、选中块内衬。
     */
    static void stripes(Canvas c, RectF area, float gap, float w, int col, Paint p) {
        if (area.width() <= 0 || area.height() <= 0) return;
        int sc = c.save();
        c.clipRect(area);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(w);
        p.setColor(col);
        float span = area.height() + area.width();
        for (float t = -area.height(); t < span; t += gap) {
            c.drawLine(area.left + t, area.bottom, area.left + t + area.height(), area.top, p);
        }
        c.restoreToCount(sc);
    }

    /**
     * 信息卡：银白纸底 + 黑框 + 大字 + 下方小字注释。
     * 原型是 P3 的「¥11,150 / money / in one's possession」。
     */
    static void infoBox(Canvas c, RectF r, String big, String en1, String en2,
                        float bigSize, Paint tp, Paint p, float u) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(PAPER);
        c.drawRect(r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.6f * u);
        p.setColor(INK);
        c.drawRect(r, p);
        p.setStyle(Paint.Style.FILL);

        tp.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTextSize(bigSize);
        tp.setColor(INK);
        c.drawText(big, r.left + r.width() * 0.055f, r.top + r.height() * 0.52f, tp);

        tp.setTextSize(bigSize * 0.26f);
        c.drawText(en1, r.left + r.width() * 0.058f, r.top + r.height() * 0.71f, tp);
        if (en2 != null && en2.length() > 0) {
            c.drawText(en2, r.left + r.width() * 0.058f, r.top + r.height() * 0.87f, tp);
        }
    }

    /** 竖向柔光遮罩 + 墨绿滤镜：把视频压暗并整体推到苔藓绿调上。 */
    static void scrim(Canvas c, RectF r, float railW, Paint p) {
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0, 0, railW * 1.55f, 0,
                new int[]{0xF2070C08, 0xC9070C08, 0x00070C08},
                new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, railW * 1.55f, r.bottom, p);
        p.setShader(null);

        // 墨绿滤镜：底下的视频/壁纸整体偏冷绿，救世主的底色
        p.setColor(0x380B1A12);
        c.drawRect(0, 0, r.right, r.bottom, p);
        // 顶部一层极淡冷蓝，保留“未觉醒”的科技残光
        p.setColor(0x10BFE6FF);
        c.drawRect(0, 0, r.right, r.bottom * 0.58f, p);

        // 顶部压暗，保证顶部小方片可读
        p.setShader(new LinearGradient(0, 0, 0, r.bottom * 0.58f,
                new int[]{0xE6070C08, 0x8C070C08, 0x00070C08},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, r.right, r.bottom * 0.58f, p);
        p.setShader(null);
        // 底部压暗
        p.setShader(new LinearGradient(0, r.bottom * 0.76f, 0, r.bottom,
                new int[]{0x00070C08, 0x8C070C08, 0xD9070C08},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, r.bottom * 0.76f, r.right, r.bottom, p);
        p.setShader(null);

        // 四角暗角：盾徽那套径向收边
        p.setShader(new android.graphics.RadialGradient(r.right * 0.52f, r.bottom * 0.45f,
                r.right * 0.72f, new int[]{0x00000000, 0x66050A07, 0xB3050A07},
                new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, r.right, r.bottom, p);
        p.setShader(null);

        // 全屏细颗粒：金属铭牌的做旧感
        halftone(c, r, 9f, 0.9f, 0x0AFFFFFF, p);
    }

    // ---------------------------------------------------------------- 字

    private static Typeface DISPLAY, CJK, CJK_BOLD, CJK_HEAVY, MONO;

    static Typeface display(Context c) {
        if (DISPLAY == null) {
            try {
                if (c != null) {
                    DISPLAY = Typeface.createFromAsset(c.getAssets(), "fonts/Anton-Regular.ttf");
                }
            } catch (Throwable t) {
                DISPLAY = null;
            }
            if (DISPLAY == null) {
                DISPLAY = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC);
            }
        }
        return DISPLAY;
    }

    static Typeface cjk(Context c) {
        if (CJK == null) CJK = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        return CJK;
    }

    static Typeface cjkBold(Context c) {
        if (CJK_BOLD == null) CJK_BOLD = Typeface.create("sans-serif", Typeface.BOLD);
        return CJK_BOLD;
    }

    /** 设计稿那种“重型无衬线”：拉丁走 Roboto Black，中文落到 Noto Sans CJK 粗体。 */
    static Typeface cjkHeavy(Context c) {
        if (CJK_HEAVY == null) {
            if (CJK_BOLD == null) CJK_BOLD = Typeface.create("sans-serif", Typeface.BOLD);
            CJK_HEAVY = Typeface.create(CJK_BOLD, Typeface.BOLD);
            try {
                Typeface black = Typeface.create("sans-serif-black", Typeface.BOLD);
                if (black != null) CJK_HEAVY = black;
            } catch (Throwable ignore) {
            }
        }
        return CJK_HEAVY;
    }

    static Typeface mono(Context c) {
        if (MONO == null) MONO = Typeface.MONOSPACE;
        return MONO;
    }

    static boolean hasCjk(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) > 0x2E80) return true;
        return false;
    }

    // ---------------------------------------------------------------- 缓动

    static float easeOut(float t) {
        if (t <= 0) return 0;
        if (t >= 1) return 1;
        float u = 1 - t;
        return 1 - u * u * u;
    }

    static float easeInOut(float t) {
        if (t <= 0) return 0;
        if (t >= 1) return 1;
        return t < 0.5f ? 4 * t * t * t : 1 - (float) Math.pow(-2 * t + 2, 3) / 2;
    }

    static float clamp(float v, float a, float b) { return v < a ? a : (v > b ? b : v); }

    static float lerp(float a, float b, float t) { return a + (b - a) * t; }

    /** 指数逼近：中途改目标不会跳变。 */
    static float approach(float cur, float target, float k) {
        float v = cur + (target - cur) * k;
        return Math.abs(target - v) < 0.002f ? target : v;
    }

    // ---------------------------------------------------------------- 故障字

    /** 色散字：绿在左上、锈红在右下，银白压顶。 */
    static void glitch(Canvas c, Paint tp, String s, float x, float y, float off) {
        int keep = tp.getColor();
        tp.setColor(0xAAA6C076);
        c.drawText(s, x - off, y - off * 0.55f, tp);
        tp.setColor(0x88C0563C);
        c.drawText(s, x + off, y + off * 0.55f, tp);
        tp.setColor(keep);
        c.drawText(s, x, y, tp);
    }

    /** 同上，但只在“亮字在暗底”时用：先打一层暗影保证可读。 */
    static void glitchShadow(Canvas c, Paint tp, String s, float x, float y, float off, int shadow) {
        int keep = tp.getColor();
        tp.setColor(shadow);
        c.drawText(s, x + off * 0.6f, y + off * 1.4f, tp);
        tp.setColor(keep);
        glitch(c, tp, s, x, y, off);
    }

    static String fmtSize(long b) {
        if (b <= 0) return "未知体积";
        if (b >= 1073741824L) return String.format(java.util.Locale.US, "%.2f GB", b / 1073741824.0);
        if (b >= 1048576L) return String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0);
        return (b / 1024) + " KB";
    }

    /** 文本超宽裁剪，末尾加省略号。 */
    static String ellipsize(Paint p, String s, float maxW) {
        if (s == null) return "";
        if (p.measureText(s) <= maxW) return s;
        String dots = "…";
        int lo = 0, hi = s.length();
        while (lo < hi) {
            int mid = (lo + hi) / 2;
            if (p.measureText(s.substring(0, mid) + dots) <= maxW) lo = mid + 1;
            else hi = mid;
        }
        int cut = Math.max(0, lo - 1);
        return s.substring(0, cut) + dots;
    }
}