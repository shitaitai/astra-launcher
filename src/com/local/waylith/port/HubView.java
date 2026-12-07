package com.local.waylith.port;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 8.2 · Astra 主页（全自绘，P5 硬边）
 *
 * 左导轨 6 段（主页 / 创意工坊 / 排序 / 日志 / 分享 / 更新），
 * 右侧竖排动作组（创意工坊 / 模组管理 / 导入整合包 / 检查更新），
 * 中间是背景视频 + 斜切纸板。
 *
 * 动效口径照 04_UI动画设计：只做硬切、位移、扫板；主转场 300ms 内，
 * 微交互 200ms 内收敛；曲线只用 EaseOut / EaseInOut / 指数逼近。
 */
final class HubView extends View {

    interface Host {
        void hubLaunch();

        void hubOpenMods();

        void hubOpenImport();

        void hubEditSearch(String cur);

        void hubEditRepo(String cur);

        void hubDoSearch(String q);

        void hubCheckUpdate();

        void hubInstallUpdate();

        void hubDownloadUpdate();

        void hubShare(String what);

        /** 9.4 · 兼容性反馈：打包本机报告 → 传中转站 → 打开诊断对话。 */
        void hubFeedback();

        void hubPickZip();

        void hubToast(String s);

        void hubCycleFit();

        void hubPickBg();

        void hubDiagnose();

        void hubOpenWorkshop();

        void hubStorage();

        void hubCopy(String s);

        void hubOpenDir(int k);

        void hubConfigBackup();

        void hubConfigRestore();

        void hubReloadPacks();

        void hubOpenPack(int idx);

        void hubImportPack();

        void hubFixImport();

        /** 10.2 · 补丁中心：手动对一次索引 + 回滚。 */
        void hubPatchCheck();

        void hubPatchRollback();
    }

    static final int P_HOME = 0, P_ORDER = 1, P_PATH = 2, P_LOG = 3, P_SHARE = 4, P_RES = 5, P_UP = 6, P_PACKS = 7, P_PATCH = 8;
    private static final String[] NAV = {"主页", "排序选择", "路径设置", "日志", "分享", "资源"};
    private static final String[] NAV_EN = {"HOME", "ORDER", "PATH", "LOG", "SHARE", "RES"};

    private final Host host;
    private final WorkshopStore ws;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final RectF tmp = new RectF();
    private final RectF content = new RectF();
    private final RectF listRect = new RectF();
    private final Path path = new Path();
    /** v10.1 · 盾徽铭牌（assets/ui/shield.png），导轨品牌区用它，不再用方块 A。 */
    private Bitmap brand;

    private float W, H, u, railW, th;
    private int page = P_HOME;
    private int pageFrom = P_HOME;
    private float pageAnim = 1f;
    private boolean sweeping;
    private float phase;
    private final float[] navEase = new float[6];
    private float actEase;

    // 列表滚动
    private float scrollY, maxScroll, fling, lastY;
    private boolean dragging, dragged;
    private float downX, downY;
    private String pendingHit;
    private boolean scrollCandidate;
    private long downAt;

    // 数据
    private List<WorkshopStore.Item> items = new ArrayList<WorkshopStore.Item>();
    private String searchText = "";
    private String wsStatus = "输关键词搜，或直接粘工坊链接 / id";
    private String sourceLine = "";
    private String logText = "";
    private int logScroll;
    private String upStatus = "未检查";
    private String upVersion = "";
    private String upLog = "";
    private String repo = "";
    private float upProg = -1f;
    private boolean upBusy;
    private boolean hasUpdate;
    private long packMods;
    private String packName = "救世主rjw全种族";
    private String build = "2026-12-03";
    private int fitMode = 0;      // 0 自动 / 1 裁满 / 2 完整

    // 整合包资源
    private List<PacksFeed.Pack> packs = new ArrayList<PacksFeed.Pack>();
    private String packsStatus = "点「刷新」拉资源表";
    private String packsSrc = PacksFeed.SOURCES[0];
    private boolean packsBusy;

    // 10.2 · 补丁中心
    private String patchStatus = "点「检查补丁」对一次索引（启动时也会静默对一次）";
    private boolean patchBusy;

    /** 封面拉完让 View 重画一次；封面本身由 CoverCache 管内存和磁盘。 */
    private final CoverCache.Cb coverCb = new CoverCache.Cb() {
        public void onCover(String url) {
            invalidate();
        }
    };

    // 命中区
    private static final class Hit {
        final RectF r = new RectF();
        String id = "";
    }

    private final List<Hit> hits = new ArrayList<Hit>();
    private int hitUsed;
    private int hitsDrawn;

    HubView(Context c, WorkshopStore store, Host h) {
        super(c);
        this.ws = store;
        this.host = h;
        setFocusable(true);
        setFocusableInTouchMode(true);
        p.setAntiAlias(true);
        tp.setAntiAlias(true);
        try {
            brand = BitmapFactory.decodeStream(c.getAssets().open("ui/shield.png"));
        } catch (Throwable ignore) {
            brand = null;
        }
    }

    // ---------------------------------------------------------------- 外部接口

    void setItems(List<WorkshopStore.Item> list) {
        items = list == null ? new ArrayList<WorkshopStore.Item>() : list;
        if (scrollY > maxScroll) scrollY = maxScroll;
        invalidate();
    }

    void setStatus(String s) {
        if (s != null) wsStatus = s;
        invalidate();
    }

    void setSearchText(String s) {
        searchText = s == null ? "" : s;
    }

    void setUpdateState(String status, String version, String changelog, boolean has,
                        float prog, boolean busy) {
        upStatus = status;
        upVersion = version == null ? "" : version;
        upLog = changelog == null ? "" : changelog;
        hasUpdate = has;
        upProg = prog;
        upBusy = busy;
        invalidate();
    }

    void setRepo(String s) {
        repo = s == null ? "" : s;
        invalidate();
    }

    void setPack(String name, long mods) {
        if (name != null && name.trim().length() > 0 && !name.equals("未知")) packName = name;
        packMods = mods;
        invalidate();
    }

    void setLog(String text) {
        logText = text == null ? "" : text;
        invalidate();
    }

    void setFit(int mode) {
        fitMode = mode;
        invalidate();
    }

    /** 资源表回来：一次把列表、状态、源地址都摆好。 */
    void setPacks(List<PacksFeed.Pack> list, String status) {
        packs = list == null ? new ArrayList<PacksFeed.Pack>() : list;
        packsBusy = false;
        if (status != null && status.length() > 0) packsStatus = status;
        scrollY = 0;
        maxScroll = 0;
        invalidate();
    }

    void setPacksBusy(boolean busy, String status) {
        packsBusy = busy;
        if (status != null) packsStatus = status;
        invalidate();
    }

    void setPacksSrc(String src) {
        if (src != null && src.length() > 0) packsSrc = src;
        invalidate();
    }

    /** 10.2 · 补丁中心的状态行。 */
    void setPatchState(String status, boolean busy) {
        if (status != null && status.length() > 0) patchStatus = status;
        patchBusy = busy;
        invalidate();
    }

    int page() { return page; }

    void go(int p) {
        if (p < 0 || p > P_PATCH || p == page) return;
        pageFrom = page;
        page = p;
        pageAnim = 0f;
        sweeping = true;
        scrollY = 0;
        invalidate();
    }

    void tick(long dt) {
        boolean need = false;
        phase += dt / 1000f;
        for (int i = 0; i < 6; i++) {
            float target = (i == page || (page == P_PACKS && i == 5)) ? 1f : 0f;
            float v = HubUi.approach(navEase[i], target, 0.28f);
            if (v != navEase[i]) { navEase[i] = v; need = true; }
        }
        if (pageAnim < 1f) {
            pageAnim = Math.min(1f, pageAnim + dt / 210f);
            need = true;
            if (pageAnim >= 1f) sweeping = false;
        }
        if (fling != 0) {
            scrollY += fling * dt / 1000f;
            fling *= 0.92f;
            if (Math.abs(fling) < 8f) fling = 0;
            clampScroll();
            need = true;
        }
        if (need) invalidate();
    }

    // ---------------------------------------------------------------- 布局

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        W = w;
        H = h;
        u = H / 768f;
        // 左侧遮罩固定占画面五分之一，导航压在这条半透明带上
        railW = Math.min(W * 0.200f, H * 0.460f);
        // 排版基准：屏幕比设计稿窄时字号按宽度收，避免中文挤成一坨
        th = Math.min(H, W / 1.60f);
        content.set(railW + 0.022f * W, 0.052f * H, W - 0.024f * W, 0.950f * H);
    }

    // ---------------------------------------------------------------- 绘制

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (W <= 0) return;
        hitUsed = 0;
        HubUi.scrim(c, new RectF(0, 0, W, H), railW, p);
        drawRail(c);
        drawPage(c);
        drawBottom(c);
        if (sweeping && pageAnim < 1f) drawSweep(c);
        hitsDrawn = hitUsed;
        hitUsed = 0;
    }

    private void drawSweep(Canvas c) {
        float t = HubUi.easeInOut(pageAnim);
        float bw = W * 0.26f;
        float x = -bw + (W + 2 * bw) * t;
        float sk = H * 0.22f;

        // 转场板：P3R 蓝色渐变 + 板内斜条纹
        p.setStyle(Paint.Style.FILL);
        p.setShader(new android.graphics.LinearGradient(
                x, 0, x + bw, H,
                new int[]{0xFF1E3D26, 0xFF14291B, 0xFF060F09},
                new float[]{0f, 0.55f, 1f}, android.graphics.Shader.TileMode.CLAMP));
        path.reset();
        path.moveTo(x, 0);
        path.lineTo(x + bw, 0);
        path.lineTo(x + bw - sk, H);
        path.lineTo(x - sk, H);
        path.close();
        c.drawPath(path, p);
        p.setShader(null);

        int sc = c.save();
        c.clipPath(path);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3.0f * u);
        p.setColor(0x22A6C076);
        for (float yy = -H; yy < bw + H; yy += 17f * u) {
            c.drawLine(x + yy, H, x + yy + H, 0, p);
        }
        p.setStyle(Paint.Style.FILL);
        c.restoreToCount(sc);

        // 右缘：白主棱 + 青细棱（P3R 的切边）
        p.setColor(0xFFFFFFFF);
        c.drawRect(x + bw - 3.4f * u, 0, x + bw, H, p);
        p.setColor(HubUi.CYAN);
        c.drawRect(x + bw - 6.6f * u, 0, x + bw - 4.8f * u, H, p);
        // 左缘落影
        p.setColor(0x55122619);
        c.drawRect(x - sk * 0.10f, 0, x, H, p);
    }

    private void drawRail(Canvas c) {
        p.setStyle(Paint.Style.FILL);
        // 半透明遮罩：左实右虚，背景视频从这五分之一里透出来，右边不留一条硬边
        float mv = railW * 1.16f;
        p.setShader(new android.graphics.LinearGradient(
                0, 0, mv, 0,
                new int[]{0xAA02080F, 0x9E031027, 0x66020A18, 0x00000000},
                new float[]{0f, 0.52f, 0.80f, 1f}, android.graphics.Shader.TileMode.CLAMP));
        c.drawRect(0, 0, mv, H, p);
        p.setShader(null);

        // 分界：一条很淡的白棱 + 红棱，替代原来的实心竖墙
        p.setColor(0x14FFFFFF);
        c.drawRect(railW, 0, railW + Math.max(1f, u), H, p);
        p.setColor(0x886B8A4B);
        c.drawRect(railW + Math.max(1f, u), 0, railW + Math.max(2f, 2f * u), H, p);

        HubUi.halftone(c, new RectF(0, H * 0.62f, railW, H), 15 * u, 1.1f * u, 0x12FFFFFF, p);

        // P3R 斜条纹底：导轨整块铺 45° 细斜线，视频透过来时带印刷质感
        HubUi.stripes(c, new RectF(0, 0, railW * 0.97f, H), 13f * u, 2.1f * u, 0x0E35D2FF, p);

        // 品牌：盾徽铭牌 + 字标 + 版本行（v10.1 救世主）
        float lx = 0.026f * W, ly = 0.036f * H;
        float em = 0.104f * H;
        if (brand != null) {
            float bw2 = em * brand.getWidth() / (float) brand.getHeight();
            r.set(lx, ly, lx + bw2, ly + em);
            p.setStyle(Paint.Style.FILL);
            p.setAlpha(255);
            c.drawBitmap(brand, null, r, p);
        } else {
            // 资产缺失时退化成一个银盾框，别留空洞
            r.set(lx, ly, lx + em * 0.80f, ly + em);
            HubUi.metal(c, r, 0f, 0xFF10200F, 0x88E9EDE4, 1.6f * u, p);
        }
        float tx = lx + em * 0.80f + 0.010f * W;
        float tmax = railW * 0.94f - tx;
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(HubUi.display(getContext()));
        tp.setTextSize(0.040f * H);
        tp.setLetterSpacing(0.12f);
        tp.setColor(0xFFE9EDE4);
        c.drawText("ASTRA", tx, ly + em * 0.50f, tp);
        tp.setLetterSpacing(0f);

        tp.setTypeface(HubUi.cjkHeavy(getContext()));
        tp.setTextSize(0.0165f * th);
        tp.setColor(HubUi.RED);
        c.drawText(HubUi.ellipsize(tp, "救世主「为了全人类」", tmax), tx, ly + em * 0.705f, tp);

        tp.setTypeface(HubUi.mono(getContext()));
        tp.setTextSize(0.0135f * th);
        tp.setColor(HubUi.GRAY);
        c.drawText("v" + Updater.appVersion(getContext()) + " · EDGE GENESIS", tx, ly + em * 0.885f, tp);

        // 品牌下的银细线（呼吸），绿段随相位轻轻走
        float ly2 = 0.152f * H;
        p.setColor(0xFF16241A);
        c.drawRect(lx, ly2, railW * 0.88f, ly2 + 2.2f * u, p);
        p.setColor(0x99D7DEDA);
        float seg = railW * 0.88f - lx;
        c.drawRect(lx, ly2, lx + seg * 0.30f, ly2 + 2.2f * u, p);
        p.setColor(HubUi.RED);
        float gl = lx + (0.5f + 0.5f * (float) Math.sin(phase * 0.9f)) * seg;
        c.drawRect(gl, ly2 - 1.2f * u, Math.min(gl + seg * 0.12f, railW * 0.88f),
                ly2 + 3.4f * u, p);

        // 导航
        float y0 = 0.190f * H;
        float hh = 0.0635f * H;
        for (int i = 0; i < 6; i++) {
            float y = y0 + i * hh;
            r.set(0.018f * W, y, railW * 0.94f, y + hh * 0.84f);
            float e = navEase[i];
            if (e > 0.02f) {
                tmp.set(r.left, r.top + (1 - e) * hh * 0.18f,
                        r.left + (r.width()) * (0.30f + 0.70f * e), r.bottom - (1 - e) * hh * 0.18f);
                HubUi.plateRedEdge(c, tmp, hh * 0.26f, HubUi.PAPER, hh * 0.075f, p);
                // 选中时的红棱呼吸
                if (e > 0.7f) {
                    p.setColor(0x441157FF);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(2f * u);
                    c.drawPath(HubUi.skew(tmp, hh * 0.26f), p);
                }
            }
            tp.setTypeface(HubUi.display(getContext()));
            tp.setTextSize(0.0265f * th);
            tp.setTextSkewX(-0.13f);
            tp.setColor(e > 0.55f ? HubUi.WHITE : 0xFF4A5648);
            c.drawText(String.format(Locale.US, "%02d", i + 1), 0.027f * W, y + hh * 0.585f, tp);
            tp.setTextSkewX(0f);

            tp.setTypeface(HubUi.cjkHeavy(getContext()));
            tp.setTextSize(0.0305f * th);
            int base = HubUi.WHITE;
            int sel = HubUi.INK;
            tp.setColor(blend(base, sel, e));
            c.drawText(NAV[i], 0.058f * W, y + hh * 0.575f, tp);
            Hit hit = addHit(r, "nav" + i);
            if (hit == null) { /* ignore */ }
        }

        // BUILD 戳 + 两个小方块
        tp.setTypeface(HubUi.mono(getContext()));
        tp.setTextSize(0.0145f * th);
        tp.setColor(0xFF6C7A66);
        c.drawText("BUILD " + build + " · v10.1b 救世主", 0.030f * W, H - 0.098f * H, tp);

        float by = H - 0.075f * H;
        for (int i = 0; i < 2; i++) {
            r.set(0.030f * W + i * 0.048f * W, by, 0.030f * W + i * 0.048f * W + 0.036f * W,
                    by + 0.034f * H);
            HubUi.plate(c, r, 5 * u, 0xFF121B13, 0xFF33402F, 1.4f * u, p);
            tp.setTypeface(HubUi.cjkBold(getContext()));
            tp.setTextSize(0.019f * th);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setColor(i == 0 ? HubUi.GRAY : HubUi.RED);
            c.drawText(i == 0 ? "旧" : "×", r.centerX(), r.centerY() + 0.007f * H, tp);
            tp.setTextAlign(Paint.Align.LEFT);
            addHit(r, i == 0 ? "legacy" : "exit");
        }
    }

    private void drawPage(Canvas c) {
        c.save();
        switch (page) {
            case P_HOME: drawHome(c); break;
            case P_ORDER: drawOrder(c); break;
            case P_PATH: drawPath(c); break;
            case P_LOG: drawLog(c); break;
            case P_SHARE: drawShare(c); break;
            case P_RES: drawRes(c); break;
            case P_PACKS: drawPacks(c); break;
            case P_PATCH: drawPatch(c); break;
            default: drawUpdate(c); break;
        }
        c.restore();
    }

    private void header(Canvas c, int idx, String title, String sub) {
        tp.setTypeface(HubUi.display(getContext()));
        tp.setTextSize(0.0235f * th);
        tp.setLetterSpacing(0.14f);
        tp.setColor(HubUi.RED);
        String no = String.format(Locale.US, "%02d", idx + 1);
        String en = idx < NAV_EN.length ? NAV_EN[idx] : (idx == P_PATCH ? "PATCH" : "UPDATE");
        c.drawText(no + " " + en, content.left, content.top + 0.024f * H, tp);
        tp.setLetterSpacing(0f);

        tp.setTypeface(HubUi.cjkHeavy(getContext()));
        tp.setTextSize(0.050f * th);
        tp.setColor(HubUi.WHITE);
        c.drawText(title, content.left, content.top + 0.092f * H, tp);
        float tw = tp.measureText(title);
        p.setStyle(Paint.Style.FILL);
        p.setColor(HubUi.RED);
        c.drawRect(content.left, content.top + 0.101f * H,
                content.left + tw, content.top + 0.1055f * H, p);
        // P3R 双线：蓝主条压一条短青条
        p.setColor(HubUi.CYAN);
        c.drawRect(content.left, content.top + 0.1055f * H,
                content.left + tw * 0.44f, content.top + 0.1078f * H, p);
        if (sub != null && sub.length() > 0) {
            tp.setTypeface(HubUi.cjk(getContext()));
            tp.setTextSize(0.0175f * th);
            tp.setColor(HubUi.GRAY);
            c.drawText(sub, content.left + tw + 0.02f * W, content.top + 0.094f * H, tp);
        }
    }

    // ------------------------------------------------------------------ 主页

    private void drawHome(Canvas c) {
        float top = content.top + 0.115f * H;
        // P3R 页标：蓝色斜块 + 大号倾斜英文
        p.setStyle(Paint.Style.FILL);
        p.setColor(HubUi.RED);
        path.reset();
        float mh = 0.030f * H;
        path.moveTo(content.left, top + 0.012f * H - mh);
        path.lineTo(content.left + 0.0058f * W, top + 0.012f * H - mh);
        path.lineTo(content.left + 0.0044f * W, top + 0.012f * H);
        path.lineTo(content.left, top + 0.012f * H);
        path.close();
        c.drawPath(path, p);

        tp.setTypeface(HubUi.display(getContext()));
        tp.setTextSize(0.030f * th);
        tp.setTextSkewX(-0.14f);
        tp.setLetterSpacing(0.10f);
        tp.setColor(HubUi.WHITE);
        c.drawText("HOME", content.left + 0.012f * W, top + 0.012f * H, tp);
        tp.setTextSkewX(0f);
        tp.setLetterSpacing(0f);

        // 包名卡：P3R 的信息卡形制，白底黑框 + 大字 + 两行英文注释
        r.set(content.left, top + 0.034f * H, content.left + 0.415f * W, top + 0.034f * H + 0.132f * H);
        HubUi.plateRedEdge(c, r, 0.026f * W, HubUi.PAPER, 9f * u, p);
        tp.setTypeface(HubUi.cjkHeavy(getContext()));
        tp.setTextSize(0.050f * th);
        tp.setColor(HubUi.INK);
        c.drawText(HubUi.ellipsize(tp, packName, r.width() * 0.80f),
                r.left + 0.032f * W, r.top + r.height() * 0.455f, tp);
        tp.setTypeface(HubUi.display(getContext()));
        tp.setTextSize(0.0125f * th);
        tp.setColor(0xFF3C4A36);
        c.drawText("ACTIVE PACK", r.left + 0.034f * W, r.top + r.height() * 0.660f, tp);
        c.drawText("installed on this device", r.left + 0.034f * W, r.top + r.height() * 0.845f, tp);

        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0185f * th);
        tp.setColor(0xBFF2F7FF);
        c.drawText("RimWorld 1.7 · " + packMods + " 个模组 · 手机直装包",
                content.left + 0.012f * W, r.bottom + 0.034f * H, tp);

        // 启动板（右上）
        r.set(W - 0.315f * W, content.top + 0.030f * H, W - 0.026f * W,
                content.top + 0.030f * H + 0.140f * H);
        boolean hot = navEase[0] > 0.5f;
        // P3R 主按钮：电光蓝底 + 白描边 + 内部斜条纹
        HubUi.metal(c, r, 0.028f * W, hot ? 0xFF3F6B48 : 0xFF2A4A32, 0xFFE9EDE4, 2.0f * u, p);
        int ls = c.save();
        c.clipPath(HubUi.skew(r, 0.028f * W));
        HubUi.stripes(c, r, 11f * u, 2.0f * u, 0x1AFFFFFF, p);
        c.restoreToCount(ls);
        tp.setTypeface(HubUi.cjkHeavy(getContext()));
        tp.setTextSize(0.052f * th);
        tp.setColor(0xFFFFFFFF);
        c.drawText("启动游戏", r.left + 0.030f * W, r.top + 0.080f * H, tp);
        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0165f * th);
        tp.setColor(0xFFD7DEDA);
        c.drawText(packMods > 0 ? ("准备就绪 · " + packMods + " 个模组") : "等待导入整合包",
                r.left + 0.030f * W, r.top + 0.116f * H, tp);
        // 右下白三角：P3R 的“进入”记号
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFFFFF);
        path.reset();
        float ts = 0.020f * W;
        path.moveTo(r.right - ts * 1.6f, r.bottom - ts * 1.9f);
        path.lineTo(r.right - 0.012f * W, r.bottom - ts * 0.55f);
        path.lineTo(r.right - 0.012f * W, r.bottom - ts * 1.9f);
        path.close();
        c.drawPath(path, p);
        addHit(r, "launch");

        // 右侧动作组
        drawActions(c);
        drawFitChip(c);

        // 底部签名（挪到左下，右侧留给动作列）
        tp.setTypeface(HubUi.display(getContext()));
        tp.setTextSize(0.026f * th);
        tp.setLetterSpacing(0.20f);
        tp.setColor(0x88E9EDE4);
        tp.setTextAlign(Paint.Align.LEFT);
        c.drawText("ASTRA", content.left + 0.010f * W, H * 0.912f, tp);
        tp.setLetterSpacing(0f);
        float sigW = tp.measureText("ASTRA");
        tp.setTypeface(HubUi.cjkHeavy(getContext()));
        tp.setTextSize(0.019f * th);
        tp.setColor(0x66E9EDE4);
        c.drawText("救世主 · 为了全人类", content.left + 0.010f * W + sigW + 0.014f * W, H * 0.912f, tp);
        tp.setTextAlign(Paint.Align.LEFT);
    }

    /** 两个小方片：画面取景、检查更新，放在顶部黑边上，不压画面。 */
    private void drawFitChip(Canvas c) {
        String[] txt = {"画面 " + (fitMode == 0 ? "自动" : (fitMode == 1 ? "裁满" : "完整")), "检查更新", "换背景"};
        String[] act = {"fit", "act_up", "act_bg"};
        float right = W - 0.030f * W;
        float cy = 0.022f * H;
        tp.setTypeface(HubUi.mono(getContext()));
        tp.setTextSize(0.0165f * th);
        for (int i = txt.length - 1; i >= 0; i--) {
            float tw = tp.measureText(txt[i]) + 0.020f * W;
            r.set(right - tw, cy, right, cy + 0.032f * H);
            HubUi.plate(c, r, 0.008f * W, 0x88020814, 0x55FFFFFF, 1.2f * u, p);
            tp.setColor(0xCCFFFFFF);
            c.drawText(txt[i], r.left + 0.010f * W, r.centerY() + 0.006f * H, tp);
            addHit(r, act[i]);
            right = r.left - 0.012f * W;
        }
    }

    private void drawActions(Canvas c) {
        // 设计稿右下动作列，全部指向启动器原有功能，不在这里另造一套
        // 10.2：AI诊断 直接落到「兼容性反馈」（那才是玩家能用的诊断），并补上「补丁中心」入口
        String[] labels = {"兼容性反馈", "补丁中心", "资源获取", "模组管理", "创意工坊", "导入整合包"};
        String[] acts = {"act_diag", "act_patch", "act_res", "act_mods", "act_ws", "act_import"};
        float right = W - 0.040f * W;
        float rowH = (labels.length > 5 ? 0.063f : 0.074f) * H;
        float total = rowH * labels.length;
        float y0 = H * 0.878f - total;

        // 右下角三角遮罩：斜边朝左上，专门给这几枚互动键垫底
        path.reset();
        path.moveTo(W * 0.455f, H);
        path.lineTo(W, H * 0.285f);
        path.lineTo(W, H);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setShader(new android.graphics.LinearGradient(
                W, H, W * 0.50f, H * 0.34f,
                new int[]{0x9E070C08, 0x5C070C08, 0x00000000},
                new float[]{0f, 0.46f, 1f}, android.graphics.Shader.TileMode.CLAMP));
        c.drawPath(path, p);
        p.setShader(null);
        // 三角内铺斜条纹：P3R 的命令区质感
        int tsSc = c.save();
        c.clipPath(path);
        HubUi.stripes(c, new RectF(W * 0.455f, H * 0.285f, W, H), 15f * u, 2.6f * u, 0x14A6C076, p);
        c.restoreToCount(tsSc);
        // 斜边：蓝主棱 + 青细棱，压住三角形的上沿
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2.0f * u);
        p.setColor(0x99607348);
        path.reset();
        path.moveTo(W * 0.455f, H);
        path.lineTo(W, H * 0.285f);
        c.drawPath(path, p);
        p.setStrokeWidth(1.1f * u);
        p.setColor(0x88D7DEDA);
        path.reset();
        path.moveTo(W * 0.457f, H - 2.6f * u);
        path.lineTo(W - 2.6f * u, H * 0.286f);
        c.drawPath(path, p);
        p.setStyle(Paint.Style.FILL);

        tp.setTextAlign(Paint.Align.RIGHT);
        for (int i = 0; i < labels.length; i++) {
            float yy = y0 + i * rowH;
            float base = yy + rowH * 0.68f;
            r.set(right - 0.40f * W, yy, right, yy + rowH);
            tp.setTypeface(HubUi.cjkHeavy(getContext()));
            tp.setTextSize((labels.length > 5 ? 0.038f : 0.044f) * th);
            tp.setTextSkewX(-0.16f);
            // 粗描边：P3R 的大字压在斜条纹上，靠描边拉开层次
            tp.setStyle(Paint.Style.STROKE);
            tp.setStrokeWidth(4.4f * u);
            tp.setColor(0xFF02080F);
            c.drawText(labels[i], right, base, tp);
            tp.setStyle(Paint.Style.FILL);
            tp.setColor(0xFFFFFFFF);
            HubUi.glitchShadow(c, tp, labels[i], right, base, 1.8f * u, 0xCC010A1C);
            tp.setTextSkewX(0f);
            addHit(r, acts[i]);
        }
        tp.setTextAlign(Paint.Align.LEFT);
    }

    // ------------------------------------------------------------------ 整合包资源

    /** 平板旧界面的「整合包资源获取」：地址条 + 刷新 + 自适应卡片墙，手机上 3 列。 */
    private void drawPacks(Canvas c) {
        header(c, 5, "整合包资源", "第三方整合包 · 点卡片拿网盘链接");

        float sy = content.top + 0.118f * H;
        float sh = 0.056f * H;

        // 数据源地址条（点一下复制）
        r.set(content.left, sy, content.left + content.width() * 0.600f, sy + sh);
        HubUi.plate(c, r, 0.018f * W, 0xCC061228, 0x55FFFFFF, 1.5f * u, p);
        tp.setTypeface(HubUi.mono(getContext()));
        tp.setTextSize(0.0155f * th);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setColor(0xFF8FA6C6);
        c.drawText(HubUi.ellipsize(tp, packsSrc, r.width() - 0.038f * W),
                r.left + 0.018f * W, r.centerY() + 0.006f * H, tp);
        addHit(r, "pk_src");

        // 刷新
        r.set(content.left + content.width() * 0.618f, sy,
                content.left + content.width() * 0.742f, sy + sh);
        HubUi.plate(c, r, 0.014f * W, packsBusy ? 0xFF2A1A6B : HubUi.RED, 0, 0, p);
        tp.setTypeface(HubUi.cjkBold(getContext()));
        tp.setTextSize(0.019f * th);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setColor(HubUi.WHITE);
        c.drawText(packsBusy ? "拉取中…" : "刷新", r.centerX(), r.centerY() + 0.006f * H, tp);
        tp.setTextAlign(Paint.Align.LEFT);
        addHit(r, "pk_refresh");

        // 导入本地包
        r.set(content.left + content.width() * 0.760f, sy,
                content.left + content.width() * 0.876f, sy + sh);
        HubUi.plate(c, r, 0.014f * W, 0xCC0A1730, 0x55FFFFFF, 1.4f * u, p);
        tp.setTypeface(HubUi.cjkBold(getContext()));
        tp.setTextSize(0.0180f * th);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setColor(HubUi.GRAY);
        c.drawText("导入本地包", r.centerX(), r.centerY() + 0.006f * H, tp);
        tp.setTextAlign(Paint.Align.LEFT);
        addHit(r, "pk_import");

        // 补救：导入失败时的备用方案
        r.set(content.left + content.width() * 0.890f, sy, content.right, sy + sh);
        HubUi.plate(c, r, 0.014f * W, 0xCC1A0A18, 0x66FF5C7A, 1.4f * u, p);
        tp.setTypeface(HubUi.cjkBold(getContext()));
        tp.setTextSize(0.0175f * th);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setColor(0xFFFF9AAA);
        c.drawText("补救", r.centerX(), r.centerY() + 0.006f * H, tp);
        tp.setTextAlign(Paint.Align.LEFT);
        addHit(r, "pk_fix");

        // 卡片墙
        listRect.set(content.left, sy + sh + 0.020f * H, content.right, content.bottom - 0.072f * H);

        // 列表区底衬：不垫一层的话卡片会跟背景视频糊在一起
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xF2030A18);
        c.drawRect(listRect, p);

        // 手机/平板都按平板那张参照图排 4 列（宽屏自动升到 5 列）
        int cols = (int) Math.floor(listRect.width() / (0.172f * W));
        cols = Math.max(2, Math.min(5, cols));
        float gapX = 0.010f * W;
        float gapY = 0.018f * H;
        float cw = (listRect.width() - gapX * (cols - 1)) / cols;
        float ch = Math.min(cw * 0.94f, listRect.height() * 0.62f);

        c.save();
        c.clipRect(listRect);
        int rows = (packs.size() + cols - 1) / cols;
        float y0 = listRect.top - scrollY;
        for (int i = 0; i < packs.size(); i++) {
            int row = i / cols, col = i % cols;
            float x = listRect.left + col * (cw + gapX);
            float yy = y0 + row * (ch + gapY);
            if (yy > listRect.bottom || yy + ch < listRect.top) continue;
            drawPackCard(c, packs.get(i), x, yy, cw, ch, i);
        }
        if (packs.isEmpty()) {
            tp.setTypeface(HubUi.cjk(getContext()));
            tp.setTextSize(0.020f * th);
            tp.setColor(0xFF7F95B4);
            c.drawText(packsBusy ? "正在拉资源表…" : "还没有数据，点右上「刷新」", 
                    listRect.left + 0.010f * W, listRect.top + 0.06f * H, tp);
            tp.setTextSize(0.016f * th);
            c.drawText("三条线路自动兜底：GitHub raw → ghproxy → jsDelivr", 
                    listRect.left + 0.010f * W, listRect.top + 0.100f * H, tp);
        }
        c.restore();

        maxScroll = Math.max(0, rows * (ch + gapY) - listRect.height() + gapY * 0.5f);

        // 滚动条
        if (maxScroll > 1) {
            float trackH = listRect.height();
            float thumb = Math.max(0.05f * H, trackH * trackH / (trackH + maxScroll));
            float ty = listRect.top + (trackH - thumb) * (scrollY / maxScroll);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x22FFFFFF);
            c.drawRect(listRect.right - 3f * u, listRect.top, listRect.right, listRect.bottom, p);
            p.setColor(HubUi.RED);
            c.drawRect(listRect.right - 3f * u, ty, listRect.right, ty + thumb, p);
        }

        // 状态行 + 免责
        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0155f * th);
        tp.setColor(0xFFBCCEE4);
        c.drawText(HubUi.ellipsize(tp, packsStatus, content.width() - 0.01f * W),
                content.left, content.bottom - 0.040f * H, tp);
        tp.setTextSize(0.0125f * th);
        tp.setColor(0x77FFFFFF);
        c.drawText("【免责声明】本页整合包均由第三方网盘提供，仅供学习交流，下载后 24 小时内删除。",
                content.left, content.bottom - 0.010f * H, tp);
    }

    private void drawPackCard(Canvas c, PacksFeed.Pack pk, float x, float y, float cw, float ch, int idx) {
        r.set(x, y, x + cw, y + ch);

        p.setStyle(Paint.Style.FILL);
        p.setColor(0xF2040B1A);
        c.drawRoundRect(r, 0.012f * W, 0.012f * W, p);

        // 封面：优先画资源表里的真封面（Cover），没有图才退到占位渐变
        float fh = ch * 0.575f;
        tmp.set(r.left, r.top, r.right, r.top + fh);
        Bitmap cover = pk.cover == null || pk.cover.length() < 8
                ? null : CoverCache.get(getContext(), pk.cover, coverCb);
        int sc0 = c.save();        path.reset();
        path.addRoundRect(tmp, 0.012f * W, 0.012f * W, Path.Direction.CW);
        c.clipPath(path);
        if (cover != null && cover.getWidth() > 0 && cover.getHeight() > 0) {
            float bw = cover.getWidth(), bh = cover.getHeight();
            float scale = Math.max(tmp.width() / bw, tmp.height() / bh);
            float dw = bw * scale, dh = bh * scale;
            float dx = tmp.centerX() - dw / 2f, dy = tmp.centerY() - dh / 2f;
            p.setFilterBitmap(true);
            c.drawBitmap(cover, null, new RectF(dx, dy, dx + dw, dy + dh), p);
            p.setFilterBitmap(false);
            // 底部压暗，标题才压得住
            p.setShader(new android.graphics.LinearGradient(0, tmp.bottom - fh * 0.55f, 0, tmp.bottom,
                    0x00020814, 0xC902080F, android.graphics.Shader.TileMode.CLAMP));
            c.drawRect(tmp, p);
            p.setShader(null);
            // 左上角小铭牌，跟真封面拼在一起不突兀
            tp.setTypeface(HubUi.display(getContext()));
            tp.setTextSize(Math.min(fh * 0.115f, 0.014f * th));
            tp.setLetterSpacing(0.12f);
            tp.setTextAlign(Paint.Align.LEFT);
            tp.setColor(0xCCFFFFFF);
            c.drawText("IMWORLD", tmp.left + 0.014f * W, tmp.top + 0.024f * H, tp);
            tp.setLetterSpacing(0f);
        } else {
            p.setShader(new android.graphics.LinearGradient(
                    tmp.left, tmp.top, tmp.right * 0.35f + tmp.left * 0.65f, tmp.bottom,
                    new int[]{0xFF0A2E6E, 0xFF071F52, 0xFF04122F},
                    new float[]{0f, 0.52f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            c.drawRect(tmp, p);
            p.setShader(null);
            // 星球边缘：只画在封面内部，别溢到标题上
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x1E35D2FF);
            c.drawCircle(tmp.centerX(), tmp.bottom + fh * 0.34f, fh * 0.46f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.4f * u);
            p.setColor(0x5535D2FF);
            c.drawCircle(tmp.centerX(), tmp.bottom + fh * 0.34f, fh * 0.46f, p);
            p.setStyle(Paint.Style.FILL);

            // 封面字标
            tp.setTypeface(HubUi.display(getContext()));
            tp.setTextSize(fh * 0.185f);
            tp.setLetterSpacing(0.10f);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setColor(0xF2FFFFFF);
            c.drawText("IMWORLD", tmp.centerX(), tmp.top + fh * 0.235f, tp);
            tp.setLetterSpacing(0f);

            // 中央小徽记
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.2f * u);
            p.setColor(0x88BFE4FF);
            c.drawCircle(tmp.centerX(), tmp.top + fh * 0.575f, Math.min(tmp.width(), fh) * 0.145f, p);
            p.setStyle(Paint.Style.FILL);

            tp.setTypeface(HubUi.display(getContext()));
            tp.setTextSize(fh * 0.20f);
            tp.setColor(0xF2FFFFFF);
            c.drawText("A", tmp.centerX(), tmp.top + fh * 0.575f + fh * 0.072f, tp);
        }
        c.restoreToCount(sc0);
        tp.setTextAlign(Paint.Align.LEFT);

        // 卡片描边
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.3f * u);
        p.setColor(0x1FFFFFFF);
        c.drawRoundRect(r, 0.012f * W, 0.012f * W, p);
        p.setStyle(Paint.Style.FILL);

        // 标题（两行）
        tp.setTypeface(HubUi.cjkBold(getContext()));
        tp.setTextSize(Math.min(0.0205f * th, cw * 0.070f));
        tp.setColor(0xFFFFFFFF);
        float tx = r.left + 0.014f * W;
        float tmax = cw - 0.028f * W;
        float ty = r.top + fh + 0.030f * H;
        String line1 = HubUi.ellipsize(tp, pk.name, tmax);
        c.drawText(line1, tx, ty, tp);
        if (!line1.equals(pk.name)) {
            String rest = pk.name.substring(line1.length() > 1 ? line1.length() - 1 : 0);
            c.drawText(HubUi.ellipsize(tp, rest, tmax), tx, ty + 0.024f * H, tp);
        }

        // 版本行
        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(Math.min(0.0155f * th, cw * 0.052f));
        tp.setColor(0xFF8FA6C6);
        String ver = pk.version == null || pk.version.length() == 0 ? "版本未知" : "本体 " + pk.version;
        String extra = pk.mods == null || pk.mods.length() == 0 ? "" : " · " + pk.mods + " 模组";
        c.drawText(HubUi.ellipsize(tp, ver + extra, tmax), tx, r.bottom - 0.014f * H, tp);

        addHit(r, "pk_c" + idx);
    }

    // ------------------------------------------------------------------ 创意工坊（工坊搜索）

    private void drawRes(Canvas c) {
        header(c, P_RES, "资源", "工坊直装 · 工坊助手 · 资源库");

        float sy = content.top + 0.118f * H;
        float sh = 0.058f * H;
        r.set(content.left, sy, content.left + content.width() * 0.545f, sy + sh);
        HubUi.plate(c, r, 0.020f * W, 0xCC061228, 0x66FFFFFF, 1.6f * u, p);
        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.019f * th);
        tp.setColor(searchText.length() == 0 ? 0xFF6B80A0 : HubUi.WHITE);
        c.drawText(HubUi.ellipsize(tp,
                        searchText.length() == 0 ? "搜模组名 / 粘工坊链接 / 直接填 id" : searchText,
                        r.width() - 0.05f * W),
                r.left + 0.020f * W, r.centerY() + 0.007f * H, tp);
        addHit(r, "search");

        r.set(content.left + content.width() * 0.565f, sy, content.left + content.width() * 0.690f, sy + sh);
        HubUi.plate(c, r, 0.016f * W, HubUi.RED, 0, 0, p);
        tp.setTypeface(HubUi.cjkBold(getContext()));
        tp.setTextSize(0.020f * th);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setColor(HubUi.WHITE);
        c.drawText("搜索", r.centerX(), r.centerY() + 0.007f * H, tp);
        tp.setTextAlign(Paint.Align.LEFT);
        addHit(r, "dosearch");

        r.set(content.left + content.width() * 0.710f, sy, content.left + content.width() * 0.845f, sy + sh);
        HubUi.plate(c, r, 0.016f * W, 0xCC0A1730, 0x55FFFFFF, 1.4f * u, p);
        tp.setTypeface(HubUi.cjkBold(getContext()));
        tp.setTextSize(0.0185f * th);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setColor(HubUi.GRAY);
        c.drawText("下载通道", r.centerX(), r.centerY() + 0.007f * H, tp);
        tp.setTextAlign(Paint.Align.LEFT);
        addHit(r, "dlcfg");

        r.set(content.left + content.width() * 0.865f, sy, content.left + content.width(), sy + sh);
        HubUi.plate(c, r, 0.016f * W, HubUi.PAPER, 0, 0, p);
        tp.setTypeface(HubUi.cjkBold(getContext()));
        tp.setTextSize(0.0185f * th);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setColor(HubUi.INK);
        c.drawText("本地包", r.centerX(), r.centerY() + 0.007f * H, tp);
        tp.setTextAlign(Paint.Align.LEFT);
        addHit(r, "localzip");

        // 列表
        listRect.set(content.left, sy + sh + 0.016f * H, content.right, content.bottom - 0.050f * H);
        c.save();
        c.clipRect(listRect);
        float cardH = Math.max(0.118f * H, 0.118f * H);
        float gap = 0.011f * H;
        float y = listRect.top - scrollY;
        if (items.isEmpty()) {
            tp.setTypeface(HubUi.cjk(getContext()));
            tp.setTextSize(0.021f * th);
            tp.setColor(0xFF7F95B4);
            c.drawText("还没有结果。", listRect.left + 0.010f * W, y + 0.05f * H, tp);
            tp.setTextSize(0.017f * th);
            c.drawText("· 输中文名/英文名点「搜索」", listRect.left + 0.010f * W, y + 0.095f * H, tp);
            c.drawText("· 粘 https://steamcommunity.com/sharedfiles/filedetails/?id=… 也行",
                    listRect.left + 0.010f * W, y + 0.130f * H, tp);
            c.drawText("· 想批量：一行一个 id 贴进来", listRect.left + 0.010f * W,
                    y + 0.165f * H, tp);
        }
        float total = 0;
        for (int i = 0; i < items.size(); i++) {
            WorkshopStore.Item it = items.get(i);
            float cy = y + i * (cardH + gap);
            total = (i + 1) * (cardH + gap);
            if (cy > listRect.bottom + cardH) continue;
            if (cy + cardH < listRect.top - cardH) continue;
            drawCard(c, it, cy, cardH);
        }
        maxScroll = Math.max(0, total - listRect.height() + 0.01f * H);
        c.restore();

        // 滚动条
        if (maxScroll > 1) {
            float trackH = listRect.height();
            float th = Math.max(0.05f * H, trackH * trackH / (total + 1));
            float ty = listRect.top + (trackH - th) * (scrollY / maxScroll);
            p.setColor(0x33FFFFFF);
            c.drawRect(listRect.right - 3f * u, listRect.top, listRect.right, listRect.bottom, p);
            p.setColor(HubUi.RED);
            c.drawRect(listRect.right - 3f * u, ty, listRect.right, ty + th, p);
        }

        // 状态行
        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0165f * th);
        tp.setColor(0xFFBCCEE4);
        c.drawText(HubUi.ellipsize(tp, wsStatus, content.width() - 0.01f * W),
                content.left, content.bottom - 0.010f * H, tp);
    }

    private void drawCard(Canvas c, WorkshopStore.Item it, float y, float h) {
        r.set(listRect.left, y, listRect.right - 6f * u, y + h);
        p.setStyle(Paint.Style.FILL);
        p.setColor(it.st == WorkshopStore.ST_INSTALLED ? 0xCC0A2340 : 0xCC060F20);
        c.drawPath(HubUi.skew(r, 0.016f * W), p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.3f * u);
        p.setColor(it.st == WorkshopStore.ST_INSTALLED ? 0x553BE0B0 : 0x33FFFFFF);
        c.drawPath(HubUi.skew(r, 0.016f * W), p);

        p.setStyle(Paint.Style.FILL);
        p.setColor(it.st == WorkshopStore.ST_FAIL ? HubUi.RED : HubUi.RED);
        c.drawRect(r.left, r.top + h * 0.12f, r.left + 4.5f * u, r.bottom - h * 0.12f, p);

        // 缩略图
        float th = h * 0.66f;
        float tx = r.left + 0.016f * W;
        float ty = r.centerY() - th / 2;
        tmp.set(tx, ty, tx + th * 1.25f, ty + th);
        p.setColor(0xFF1C1C1C);
        c.drawRect(tmp, p);
        Bitmap bm = ws.thumbOf(it);
        if (bm != null) {
            c.drawBitmap(bm, null, tmp, p);
        } else {
            tp.setTypeface(HubUi.display(getContext()));
            tp.setTextSize(0.026f * th);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setColor(0xFF2A3A55);
            c.drawText("ASTRA", tmp.centerX(), tmp.centerY() + 0.010f * H, tp);
            tp.setTextAlign(Paint.Align.LEFT);
        }

        float tx0 = tmp.right + 0.014f * W;
        float btnW = 0.135f * W;
        float textRight = r.right - btnW - 0.030f * W;

        tp.setTypeface(HubUi.cjkBold(getContext()));
        tp.setTextSize(0.0215f * th);
        tp.setColor(HubUi.WHITE);
        String title = it.title == null || it.title.length() == 0 ? ("工坊 " + it.id) : it.title;
        c.drawText(HubUi.ellipsize(tp, title, textRight - tx0), tx0, ty + th * 0.42f, tp);

        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0155f * th);
        tp.setColor(0xFF9BB2D0);
        c.drawText(HubUi.ellipsize(tp, it.caption(), textRight - tx0), tx0, ty + th * 0.80f, tp);

        if (it.err != null && it.err.length() > 0 && it.st != WorkshopStore.ST_DONE) {
            tp.setTextSize(0.0145f * th);
            tp.setColor(0xFFFF7A6E);
            c.drawText(HubUi.ellipsize(tp, it.err, textRight - tx0), tx0, ty + th * 1.08f, tp);
        }

        // 卡片整体先登记，按钮后登记（命中从后往前找，按钮才抢得到）
        addHit(r, "card:" + it.id);

        // 右侧按钮 / 进度
        tmp.set(r.right - btnW - 0.014f * W, r.centerY() - h * 0.20f,
                r.right - 0.014f * W, r.centerY() + h * 0.20f);
        if (it.st == WorkshopStore.ST_INSTALLED || it.st == WorkshopStore.ST_DONE) {
            HubUi.plate(c, tmp, 0.014f * W, 0x2200A8FF, 0x887BE38B, 1.4f * u, p);
            tp.setTypeface(HubUi.cjkBold(getContext()));
            tp.setTextSize(0.019f * th);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setColor(HubUi.GREEN);
            c.drawText("已装", tmp.centerX(), tmp.centerY() + 0.007f * H, tp);
            tp.setTextAlign(Paint.Align.LEFT);
        } else if (it.st == WorkshopStore.ST_DOWN || it.st == WorkshopStore.ST_QUEUE) {
            p.setColor(0xFF12203A);
            c.drawRect(tmp, p);
            p.setColor(HubUi.RED);
            float pr = Math.max(0.03f, it.prog);
            c.drawRect(tmp.left, tmp.bottom - h * 0.10f,
                    tmp.left + tmp.width() * pr, tmp.bottom, p);
            tp.setTypeface(HubUi.cjkBold(getContext()));
            tp.setTextSize(0.018f * th);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setColor(HubUi.WHITE);
            c.drawText(it.st == WorkshopStore.ST_QUEUE ? "排队…"
                            : ((int) (it.prog * 100) + "%"),
                    tmp.centerX(), tmp.centerY() + 0.006f * H, tp);
            tp.setTextAlign(Paint.Align.LEFT);
        } else {
            HubUi.plate(c, tmp, 0.014f * W, HubUi.RED, 0, 0, p);
            tp.setTypeface(HubUi.cjkBold(getContext()));
            tp.setTextSize(0.019f * th);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setColor(HubUi.WHITE);
            c.drawText(it.st == WorkshopStore.ST_FAIL ? "重试" : "下载",
                    tmp.centerX(), tmp.centerY() + 0.007f * H, tp);
            tp.setTextAlign(Paint.Align.LEFT);
            addHit(tmp, "dl:" + it.id);
        }
    }

    // ------------------------------------------------------------------ 排序

    private void drawOrder(Canvas c) {
        header(c, P_ORDER, "排序", "模组顺序 / 备份 / 还原");
        float y = content.top + 0.16f * H;
        tp.setTypeface(HubUi.display(getContext()));
        tp.setTextSize(0.075f * th);
        tp.setColor(HubUi.WHITE);
        c.drawText(String.valueOf(packMods), content.left, y + 0.070f * H, tp);
        float nw = tp.measureText(String.valueOf(packMods));
        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.020f * th);
        tp.setColor(HubUi.GRAY);
        c.drawText("个模组在 game/Mods", content.left + nw + 0.018f * W, y + 0.062f * H, tp);

        String[] labels = {"打开模组管理", "导入整合包", "分享当前排序"};
        String[] acts = {"act_mods", "act_import", "share_order"};
        float bw = content.width() * 0.30f, bh = 0.085f * H;
        for (int i = 0; i < labels.length; i++) {
            r.set(content.left + i * (bw + content.width() * 0.022f), y + 0.115f * H,
                    content.left + i * (bw + content.width() * 0.022f) + bw, y + 0.115f * H + bh);
            HubUi.plate(c, r, 0.018f * W, i == 0 ? HubUi.PAPER : 0xCC0A1226,
                    i == 0 ? 0 : 0x55FFFFFF, 1.5f * u, p);
            tp.setTypeface(HubUi.cjkBold(getContext()));
            tp.setTextSize(0.021f * th);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setColor(i == 0 ? HubUi.INK : HubUi.PAPER);
            c.drawText(labels[i], r.centerX(), r.centerY() + 0.008f * H, tp);
            tp.setTextAlign(Paint.Align.LEFT);
            addHit(r, acts[i]);
        }

        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0175f * th);
        tp.setColor(0xFFB4C6DE);
        String[] tips = {
                "· 8.1 起：游戏内动的顺序就是最终顺序，整合包不再抢着覆盖",
                "· 只有「被清空 / 只剩官方六项」才判定为被游戏重置并还原快照",
                "· 想彻底按包内排序重排，用「模组管理 → 按包内排序重置」",
                "· 排序备份在 files/astra_orders/ModsConfig.keep.xml"
        };
        for (int i = 0; i < tips.length; i++) {
            c.drawText(tips[i], content.left, y + 0.270f * H + i * 0.045f * H, tp);
        }
        drawActions(c);
    }

    // ------------------------------------------------------------------ 路径设置

    private void drawPath(Canvas c) {
        header(c, P_PATH, "路径设置", "存储权限 / 游戏目录 / 存档目录");

        String ext = WorkshopStore.ext(getContext()).getAbsolutePath();
        String[] names = {"安装体", "模组目录", "存档 · 配置", "分享暂存"};
        String[] vals = {
                ext,
                ext + "/game/Mods",
                ext + "/home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios",
                getContext().getCacheDir() + "/astra_share"
        };
        float y = content.top + 0.155f * H;
        float rowH = 0.086f * H;
        for (int i = 0; i < names.length; i++) {
            r.set(content.left, y + i * rowH, content.right, y + i * rowH + rowH * 0.86f);
            tmp.set(r);
            HubUi.plate(c, r, 0.014f * W, 0xD8071528, 0x3AFFFFFF, 1.2f * u, p);
            tp.setTypeface(HubUi.cjk(getContext()));
            tp.setTextSize(0.019f * th);
            tp.setColor(HubUi.PAPER);
            c.drawText(names[i], r.left + 0.016f * W, r.top + rowH * 0.34f, tp);
            tp.setTypeface(HubUi.mono(getContext()));
            tp.setTextSize(0.0135f * th);
            tp.setColor(0xFFAFC4DE);
            c.drawText(HubUi.ellipsize(tp, vals[i], r.width() - 0.160f * W),
                    r.left + 0.016f * W, r.top + rowH * 0.66f, tp);

            // 右侧一枚「打开」：点它或点整行，都直接落进这个目录
            r.set(tmp.right - 0.120f * W, tmp.top + rowH * 0.18f, tmp.right - 0.014f * W,
                    tmp.top + rowH * 0.18f + rowH * 0.50f);
            HubUi.plateRedEdge(c, r, 0.008f * W, HubUi.RED, 1.6f * u, p);
            tp.setTypeface(HubUi.cjkBold(getContext()));
            tp.setTextSize(0.0175f * th);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setColor(HubUi.WHITE);
            c.drawText("打开 ›", r.centerX(), r.centerY() + 0.006f * H, tp);
            tp.setTextAlign(Paint.Align.LEFT);
            addHit(tmp.left, tmp.top, tmp.right, tmp.bottom, "open" + i);
        }

        float by = y + 4 * rowH + 0.045f * H;
        r.set(content.left, by, content.left + 0.300f * W, by + 0.072f * H);
        HubUi.plateRedEdge(c, r, 0.016f * W, HubUi.PAPER, 8f * u, p);
        tp.setTypeface(HubUi.cjkHeavy(getContext()));
        tp.setTextSize(0.023f * th);
        tp.setColor(HubUi.INK);
        c.drawText("申请存储权限", r.left + 0.024f * W, r.centerY() + 0.008f * H, tp);
        addHit(r, "storage");

        // 配置保险：排序 / ModsConfig / 全部设置打成 zip，覆盖安装与卸载重装都不丢
        r.set(content.left + 0.318f * W, by, content.left + 0.470f * W, by + 0.072f * H);
        HubUi.plate(c, r, 0.016f * W, 0xCC0A1226, 0x66FFFFFF, 1.4f * u, p);
        tp.setTypeface(HubUi.cjkBold(getContext()));
        tp.setTextSize(0.021f * th);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setColor(HubUi.PAPER);
        c.drawText("备份配置", r.centerX(), r.centerY() + 0.008f * H, tp);
        tp.setTextAlign(Paint.Align.LEFT);
        addHit(r, "cfg_back");

        r.set(content.left + 0.486f * W, by, content.left + 0.638f * W, by + 0.072f * H);
        HubUi.plate(c, r, 0.016f * W, 0xCC0A1226, 0x66FFFFFF, 1.4f * u, p);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setColor(HubUi.PAPER);
        c.drawText("恢复配置", r.centerX(), r.centerY() + 0.008f * H, tp);
        tp.setTextAlign(Paint.Align.LEFT);
        addHit(r, "cfg_rest");

        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0165f * th);
        tp.setColor(0xFFB4C6DE);
        c.drawText("Android 11 起必须给「所有文件访问」，否则扫不到 Download 里的整合包",
                content.left, by + 0.115f * H, tp);
        c.drawText("这四项就是启动器实际在用的路径，跟模组管理 / 导入用的是同一份",
                content.left, by + 0.148f * H, tp);
        drawActions(c);
    }

    // ------------------------------------------------------------------ 日志

    private void drawLog(Canvas c) {
        header(c, P_LOG, "日志", "Player.log 尾巴 / 一键分享");
        listRect.set(content.left, content.top + 0.125f * H, content.right, content.bottom - 0.070f * H);
        r.set(listRect.left, listRect.top, listRect.right, listRect.bottom);
        p.setColor(0xF203080F);
        c.drawRect(r, p);
        c.save();
        c.clipRect(r);
        tp.setTypeface(HubUi.mono(getContext()));
        tp.setTextSize(0.0148f * th);
        tp.setColor(0xFFB8D4F0);
        String[] lines = logText.split("\n");
        float lh = 0.0215f * H;
        float y = r.top + lh - logScroll;
        int maxLines = (int) (r.height() / lh) + 2;
        int start = Math.max(0, lines.length - maxLines * 3);
        for (int i = start; i < lines.length; i++) {
            c.drawText(lines[i], r.left + 0.010f * W, y, tp);
            y += lh;
        }
        float totalH = lines.length * lh;
        maxScroll = Math.max(0, totalH - r.height());
        c.restore();

        r.set(content.left, content.bottom - 0.055f * H, content.left + 0.20f * W,
                content.bottom - 0.010f * H);
        HubUi.plate(c, r, 0.014f * W, 0xCC0A1226, 0x55FFFFFF, 1.4f * u, p);
        tp.setTypeface(HubUi.cjkBold(getContext()));
        tp.setTextSize(0.019f * th);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setColor(HubUi.PAPER);
        c.drawText("分享日志", r.centerX(), r.centerY() + 0.007f * H, tp);
        tp.setTextAlign(Paint.Align.LEFT);
        addHit(r, "share_log");

        r.set(content.left + 0.215f * W, content.bottom - 0.055f * H,
                content.left + 0.415f * W, content.bottom - 0.010f * H);
        HubUi.plate(c, r, 0.014f * W, 0xCC0A1226, 0x55FFFFFF, 1.4f * u, p);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setColor(HubUi.GRAY);
        c.drawText("清空显示", r.centerX(), r.centerY() + 0.007f * H, tp);
        tp.setTextAlign(Paint.Align.LEFT);
        addHit(r, "log_clear");
    }

    // ------------------------------------------------------------------ 分享

    private void drawShare(Canvas c) {
        header(c, P_SHARE, "分享", "排序 / 日志 / 兼容报告 / 联网诊断");
        String[] labels = {"分享排序", "分享日志", "分享兼容报告", "兼容性反馈"};
        String[] acts = {"share_order", "share_log", "share_report", "share_feedback"};
        float y = content.top + 0.150f * H;
        for (int i = 0; i < labels.length; i++) {
            r.set(content.left, y + i * 0.112f * H, content.left + 0.46f * W,
                    y + i * 0.112f * H + 0.092f * H);
            HubUi.plateRedEdge(c, r, 0.020f * W, i == 0 ? HubUi.PAPER : 0xCC0A1226, 6f * u, p);
            tp.setTypeface(HubUi.cjkBold(getContext()));
            tp.setTextSize(0.026f * th);
            tp.setColor(i == 0 ? HubUi.INK : HubUi.PAPER);
            c.drawText(labels[i], r.left + 0.026f * W, r.centerY() + 0.010f * H, tp);
            if (i == 3) {
                tp.setTypeface(HubUi.mono(getContext()));
                tp.setTextSize(0.0135f * th);
                tp.setColor(HubUi.GOLD);
                String tag = PatchStore.lastId(getContext()).length() > 0
                        ? "补丁 " + PatchStore.lastId(getContext()) : "AI 诊断";
                c.drawText(tag, r.right - 0.020f * W - tp.measureText(tag),
                        r.centerY() + 0.010f * H, tp);
            }
            addHit(r, acts[i]);
        }
        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0165f * th);
        tp.setColor(HubUi.GRAY);
        String[] tips = {
                "发群里最有用的是「排序」和「兼容报告」。",
                "兼容报告会带上机型/系统/内存/关键日志尾巴，作者一眼能定位。",
                "文件落在 Download/Astra兼容报告/ 里，也可直接发给作者。",
                "反馈：本机报告加密传到官方服务器，AI 先看，再开对话；每台设备每天一份。"
        };
        for (int i = 0; i < tips.length; i++) {
            c.drawText(tips[i], content.left + 0.50f * W, y + 0.055f * H + i * 0.052f * H, tp);
        }
    }

    // ------------------------------------------------------------------ 补丁中心

    /** 10.2 · 补丁中心：这个入口以前根本没露出来（只在启动时静默装），现在摆明给玩家。 */
    private void drawPatch(Canvas c) {
        header(c, P_PATCH, "补丁中心", "作者签名 · 只改参数，不动代码");

        float y = content.top + 0.150f * H;

        // 左：本机状态
        r.set(content.left, y, content.left + 0.470f * W, y + 0.215f * H);
        HubUi.plate(c, r, 0.018f * W, 0xCC081226, 0x55FFFFFF, 1.5f * u, p);
        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0155f * th);
        tp.setColor(HubUi.GRAY);
        c.drawText("当前版本", r.left + 0.018f * W, r.top + 0.032f * H, tp);
        tp.setTypeface(HubUi.display(getContext()));
        tp.setTextSize(0.034f * th);
        tp.setColor(HubUi.WHITE);
        c.drawText(Updater.appVersion(getContext()) + " · " + Updater.appCode(getContext()),
                r.left + 0.018f * W, r.top + 0.076f * H, tp);

        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0155f * th);
        tp.setColor(HubUi.GRAY);
        c.drawText("已装补丁", r.left + 0.018f * W, r.top + 0.125f * H, tp);
        String id = PatchStore.lastId(getContext());
        tp.setTypeface(HubUi.mono(getContext()));
        tp.setTextSize(0.0185f * th);
        tp.setColor(id.length() > 0 ? HubUi.GOLD : 0xFF8FA6C6);
        c.drawText(id.length() > 0 ? id : "还没装过补丁",
                r.left + 0.018f * W, r.top + 0.155f * H, tp);
        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0145f * th);
        tp.setColor(0xFF8FA6C6);
        String sum = PatchStore.summary(getContext());
        c.drawText(HubUi.ellipsize(tp, sum, r.width() - 0.036f * W),
                r.left + 0.018f * W, r.top + 0.185f * H, tp);

        // 右：动作
        float bx = content.left + 0.495f * W;
        r.set(bx, y, content.right, y + 0.092f * H);
        HubUi.plate(c, r, 0.016f * W, patchBusy ? 0xFF2A1A6B : HubUi.RED, 0, 0, p);
        tp.setTypeface(HubUi.cjkBold(getContext()));
        tp.setTextSize(0.023f * th);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setColor(HubUi.WHITE);
        c.drawText(patchBusy ? "检查中…" : "检查并安装补丁", r.centerX(), r.centerY() + 0.009f * H, tp);
        tp.setTextAlign(Paint.Align.LEFT);
        addHit(r, "patch_check");

        r.set(bx, y + 0.104f * H, content.right, y + 0.196f * H);
        HubUi.plate(c, r, 0.016f * W, 0xCC0A1226, 0x55FFFFFF, 1.4f * u, p);
        tp.setTypeface(HubUi.cjkBold(getContext()));
        tp.setTextSize(0.020f * th);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setColor(HubUi.PAPER);
        c.drawText("回滚到装补丁前", r.centerX(), r.centerY() + 0.008f * H, tp);
        tp.setTextAlign(Paint.Align.LEFT);
        addHit(r, "patch_roll");

        // 状态行
        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0175f * th);
        tp.setColor(patchStatus.contains("失败") || patchStatus.contains("连不上")
                ? HubUi.GOLD : 0xFFBFD2E8);
        float sy = y + 0.245f * H;
        c.drawText(HubUi.ellipsize(tp, patchStatus, content.width()), content.left, sy, tp);

        // 说明
        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0158f * th);
        tp.setColor(0xFF7C92B0);
        String[] tips = {
                "· 补丁只允许改白名单里的参数：内存上限、容错读取、严格校验、日志等级、排除目录",
                "· 每个补丁都要 sha256 对上、再用内置公钥验 RSA 签名，改一个字节就作废",
                "· 启动时会在后台静默对一次索引，装了不会再问；这里只是手动补一次",
                "· 装完不重启也能生效的部分会即时生效，要重启的会在状态行里写明"
        };
        for (int i = 0; i < tips.length; i++) {
            c.drawText(HubUi.ellipsize(tp, tips[i], content.width()), content.left,
                    sy + 0.048f * H + i * 0.036f * H, tp);
        }
    }

    // ------------------------------------------------------------------ 更新

    private void drawUpdate(Canvas c) {
        header(c, 6, "检查更新", "GitHub Releases · 自动比对版本");
        float y = content.top + 0.150f * H;

        // 当前版本
        r.set(content.left, y, content.left + 0.235f * W, y + 0.105f * H);
        HubUi.plate(c, r, 0.018f * W, 0xCC0A1226, 0x55FFFFFF, 1.5f * u, p);
        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0155f * th);
        tp.setColor(HubUi.GRAY);
        c.drawText("当前版本", r.left + 0.018f * W, r.top + 0.032f * H, tp);
        tp.setTypeface(HubUi.display(getContext()));
        tp.setTextSize(0.036f * th);
        tp.setColor(HubUi.WHITE);
        c.drawText(Updater.appVersion(getContext()), r.left + 0.018f * W, r.top + 0.080f * H, tp);

        // 仓库
        r.set(content.left + 0.255f * W, y, content.right, y + 0.105f * H);
        HubUi.plate(c, r, 0.018f * W, 0xCC0C0C0C, 0x55FFFFFF, 1.5f * u, p);
        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0155f * th);
        tp.setColor(HubUi.GRAY);
        c.drawText("更新源（点一下可改）", r.left + 0.018f * W, r.top + 0.032f * H, tp);
        tp.setTypeface(HubUi.mono(getContext()));
        tp.setTextSize(0.021f * th);
        tp.setColor(HubUi.GOLD);
        String rp = repo.length() == 0 ? WorkshopStore.DEF_REPO : repo;
        c.drawText(HubUi.ellipsize(tp, "github.com/" + rp, r.width() - 0.04f * W),
                r.left + 0.018f * W, r.top + 0.082f * H, tp);
        addHit(r, "repo");

        // 按钮
        float by = y + 0.130f * H;
        r.set(content.left, by, content.left + 0.22f * W, by + 0.075f * H);
        HubUi.plate(c, r, 0.016f * W, HubUi.RED, 0, 0, p);
        tp.setTypeface(HubUi.cjkBold(getContext()));
        tp.setTextSize(0.022f * th);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setColor(HubUi.WHITE);
        c.drawText(upBusy ? "检查中…" : "检查更新", r.centerX(), r.centerY() + 0.008f * H, tp);
        tp.setTextAlign(Paint.Align.LEFT);
        addHit(r, "checkup");

        if (hasUpdate) {
            r.set(content.left + 0.240f * W, by, content.left + 0.480f * W, by + 0.075f * H);
            HubUi.plate(c, r, 0.016f * W, HubUi.PAPER, 0, 0, p);
            tp.setTypeface(HubUi.cjkBold(getContext()));
            tp.setTextSize(0.021f * th);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setColor(HubUi.INK);
            c.drawText("下载并安装 " + upVersion, r.centerX(), r.centerY() + 0.008f * H, tp);
            tp.setTextAlign(Paint.Align.LEFT);
            addHit(r, "doupdate");
        }

        // 进度条
        if (upProg >= 0) {
            r.set(content.left, by + 0.090f * H, content.right, by + 0.104f * H);
            p.setColor(0xFF0E1A30);
            c.drawRect(r, p);
            p.setColor(HubUi.RED);
            c.drawRect(r.left, r.top, r.left + r.width() * HubUi.clamp(upProg, 0, 1), r.bottom, p);
        }

        // 状态
        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0175f * th);
        tp.setColor(have(upStatus, "已是最新") ? HubUi.GREEN
                : (hasUpdate ? HubUi.GOLD : 0xFFBFD2E8));
        c.drawText(HubUi.ellipsize(tp, upStatus, content.width()), content.left,
                by + 0.135f * H, tp);

        // changelog
        if (upLog != null && upLog.length() > 0) {
            r.set(content.left, by + 0.160f * H, content.right, content.bottom - 0.020f * H);
            p.setColor(0xF203080F);
            c.drawRect(r, p);
            c.save();
            c.clipRect(r);
            tp.setTypeface(HubUi.cjk(getContext()));
            tp.setTextSize(0.0158f * th);
            tp.setColor(0xFFC8DAF0);
            String[] ls = upLog.replace("\r", "").split("\n");
            float ly = r.top + 0.030f * H;
            for (int i = 0; i < ls.length && ly < r.bottom - 0.006f * H; i++) {
                c.drawText(HubUi.ellipsize(tp, ls[i], r.width() - 0.030f * W),
                        r.left + 0.015f * W, ly, tp);
                ly += 0.026f * H;
            }
            c.restore();
        } else {
            tp.setTypeface(HubUi.cjk(getContext()));
            tp.setTextSize(0.0158f * th);
            tp.setColor(0xFF7C92B0);
            String[] tips = {
                    "· 更新源填 owner/repo，或直接粘 github.com 链接",
                    "· 认 Releases 里最新的 .apk；没有 Release 就退读仓库根 version.json",
                    "· 下载完直接调系统安装器覆盖安装，不用卸载，不丢存档"
            };
            for (int i = 0; i < tips.length; i++) {
                c.drawText(tips[i], content.left, by + 0.190f * H + i * 0.036f * H, tp);
            }
        }
    }

    private static boolean have(String s, String sub) {
        return s != null && s.contains(sub);
    }

    // ------------------------------------------------------------------ 底栏

    private void drawBottom(Canvas c) {
        float bh = 0.036f * H;
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xE6020814);
        c.drawRect(railW, H - bh, W, H, p);
        // 左端蓝块 + 青棱：P3R 命令条的起手记号
        p.setColor(HubUi.RED);
        c.drawRect(railW, H - bh, railW + 0.0085f * W, H, p);
        p.setColor(HubUi.CYAN);
        c.drawRect(railW + 0.0085f * W, H - bh, railW + 0.0098f * W, H, p);

        tp.setTypeface(HubUi.cjk(getContext()));
        tp.setTextSize(0.0155f * th);
        tp.setColor(0xFFB4C6DE);
        c.drawText(packMods + " 个模组   |   方案：整合包默认排序", railW + 0.021f * W,
                H - 0.0105f * H, tp);
        tp.setTypeface(HubUi.display(getContext()));
        tp.setTextSize(0.0165f * th);
        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setColor(HubUi.CYAN);
        c.drawText("ASTRA " + Updater.appVersion(getContext()) + " · P3R", W - 0.024f * W, H - 0.0105f * H, tp);
        tp.setTextAlign(Paint.Align.LEFT);
    }

    // ------------------------------------------------------------------ 命中

    private Hit addHit(RectF area, String id) {
        Hit h;
        if (hitUsed < hits.size()) h = hits.get(hitUsed);
        else { h = new Hit(); hits.add(h); }
        h.r.set(area);
        h.id = id;
        hitUsed++;
        return h;
    }

    private Hit addHit(float l, float t, float rr, float b, String id) {
        Hit h;
        if (hitUsed < hits.size()) h = hits.get(hitUsed);
        else { h = new Hit(); hits.add(h); }
        h.r.set(l, t, rr, b);
        h.id = id;
        hitUsed++;
        return h;
    }

    private void recycleHits() {
        // 保留 Hit 对象复用，不逐帧 new
    }

    private String hitAt(float x, float y) {
        for (int i = hitsDrawn - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (h.id.length() > 0 && h.r.contains(x, y)) return h.id;
        }
        return null;
    }

    // ------------------------------------------------------------------ 触摸

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                downAt = System.currentTimeMillis();
                lastY = y;
                downX = x;
                downY = y;
                dragged = false;
                dragging = false;
                fling = 0;
                // 卡片自己也是命中区：先记下来，等手指抬起来再决定是「点」还是「滑」（见 ACTION_MOVE）
                pendingHit = hitAt(x, y);
                scrollCandidate = (page == P_RES || page == P_PACKS || page == P_LOG)
                        && listRect.contains(x, y);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                // 10.2 修：以前 ACTION_DOWN 命中卡片就不让拖，导致整页卡片墙根本拉不动。
                // 现在只要落点在列表区，纵向一过阈值就转成拖动，并把待触发的点击取消。
                if (!dragging && scrollCandidate) {
                    float ax = Math.abs(x - downX), ay = Math.abs(y - downY);
                    if (ay > 7f * u && ay > ax) {
                        dragging = true;
                        dragged = true;
                        pendingHit = null;
                    }
                }
                if (dragging) {
                    float dy = lastY - y;
                    scrollY += dy;
                    lastY = y;
                    clampScroll();
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (dragging) {
                    dragging = false;
                    float dt = Math.max(1, System.currentTimeMillis() - downAt);
                    fling = HubUi.clamp((lastY - y) / dt * 900f, -9000f, 9000f);
                    pendingHit = null;
                    return true;
                }
                String hit = pendingHit;
                pendingHit = null;
                if (hit != null && !dragged) fire(hit);
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                pendingHit = null;
                return true;
        }
        return super.onTouchEvent(e);
    }

    private void clampScroll() {
        if (scrollY < 0) { scrollY = 0; fling = 0; }
        if (scrollY > maxScroll) { scrollY = maxScroll; fling = 0; }
    }

    private void fire(String id) {
        if (id.startsWith("nav")) {
            int idx = Integer.parseInt(id.substring(3));
            // 左侧 06「资源」直接落到新的整合包卡片墙（旧工坊页只留作兜底，不再占导航）
            if (idx == 5) { go(P_PACKS); host.hubReloadPacks(); return; }
            go(idx);
            return;
        }
        if (id.startsWith("dl:")) {
            String key = id.substring(3);
            for (WorkshopStore.Item it : items) {
                if (it.id.equals(key)) { ws.download(it); return; }
            }
            return;
        }
        if (id.startsWith("card:")) {
            String key = id.substring(5);
            for (WorkshopStore.Item it : items) {
                if (it.id.equals(key)) {
                    host.hubToast("工坊 id " + it.id
                            + (it.urls.isEmpty() ? "（没直链，见下载通道说明）" : "（有直链）"));
                    return;
                }
            }
            return;
        }
        if (id.equals("launch")) { host.hubLaunch(); return; }
        if (id.equals("fit")) { host.hubCycleFit(); return; }
        if (id.equals("act_diag")) { host.hubFeedback(); return; }
        if (id.equals("act_patch")) { go(P_PATCH); return; }
        if (id.equals("act_res")) { go(P_PACKS); host.hubReloadPacks(); return; }
        if (id.equals("storage")) { host.hubStorage(); return; }
        if (id.equals("cfg_back")) { host.hubConfigBackup(); return; }
        if (id.equals("cfg_rest")) { host.hubConfigRestore(); return; }
        if (id.startsWith("open")) {
            int k = Integer.parseInt(id.substring(4));
            host.hubOpenDir(k);
            return;
        }
        if (id.startsWith("copy")) {
            String ext = WorkshopStore.ext(getContext()).getAbsolutePath();
            int k = Integer.parseInt(id.substring(4));
            String[] v = {
                    ext,
                    ext + "/game/Mods",
                    ext + "/home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios",
                    getContext().getCacheDir() + "/astra_share"
            };
            if (k >= 0 && k < v.length) host.hubCopy(v[k]);
            return;
        }
        if (id.equals("act_ws")) { host.hubOpenWorkshop(); return; }
        if (id.equals("act_mods")) { host.hubOpenMods(); return; }
        if (id.equals("act_import")) { host.hubOpenImport(); return; }
        if (id.equals("act_up")) { go(P_UP); host.hubCheckUpdate(); return; }
        if (id.equals("patch_check")) { host.hubPatchCheck(); return; }
        if (id.equals("patch_roll")) { host.hubPatchRollback(); return; }
        if (id.equals("act_bg")) { host.hubPickBg(); return; }
        if (id.equals("pk_refresh")) { host.hubReloadPacks(); return; }
        if (id.equals("pk_import")) { host.hubImportPack(); return; }
        if (id.equals("pk_fix")) { host.hubFixImport(); return; }
        if (id.equals("pk_src")) { host.hubCopy(packsSrc); return; }
        if (id.startsWith("pk_c")) {
            int k = Integer.parseInt(id.substring(4));
            if (k >= 0 && k < packs.size()) host.hubOpenPack(k);
            return;
        }
        if (id.equals("search")) { host.hubEditSearch(searchText); return; }
        if (id.equals("dosearch")) { host.hubDoSearch(searchText); return; }
        if (id.equals("dlcfg")) { host.hubEditRepo(ws.dlTemplate()); return; }
        if (id.equals("localzip")) { host.hubPickZip(); return; }
        if (id.equals("repo")) { host.hubEditRepo(repo); return; }
        if (id.equals("checkup")) { host.hubCheckUpdate(); return; }
        if (id.equals("doupdate")) { host.hubDownloadUpdate(); return; }
        if (id.equals("share_order")) { host.hubShare("order"); return; }
        if (id.equals("share_log")) { host.hubShare("log"); return; }
        if (id.equals("share_report")) { host.hubShare("report"); return; }
        if (id.equals("share_feedback")) { host.hubFeedback(); return; }
        if (id.equals("log_clear")) { setLog(""); return; }
        if (id.equals("legacy")) { host.hubOpenImport(); return; }
        if (id.equals("exit")) {
            if (getContext() instanceof android.app.Activity) {
                ((android.app.Activity) getContext()).finish();
            }
        }
    }

    private static int blend(int a, int b, float t) {
        t = HubUi.clamp(t, 0, 1);
        int aa = (a >>> 24) & 0xFF, ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int ba = (b >>> 24) & 0xFF, br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int ra = (int) (aa + (ba - aa) * t);
        int rr = (int) (ar + (br - ar) * t);
        int rg = (int) (ag + (bg - ag) * t);
        int rb = (int) (ab + (bb - ab) * t);
        return (ra << 24) | (rr << 16) | (rg << 8) | rb;
    }
}
