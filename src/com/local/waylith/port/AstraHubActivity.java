package com.local.waylith.port;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.RenderEffect;
import android.graphics.SurfaceTexture;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Toast;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.List;

/**
 * 8.2 · Astra 主页（手机版）
 *
 * 背景是那条 bg 视频（TextureView 循环播放），前景全部自绘：
 * 左导轨 6 页 + 右侧动作组 + 斜切纸板。
 *
 * 这版把「创意工坊直装」和「GitHub 联网更新」做成了真功能：
 *   · 工坊：搜/粘 id → 取元数据 → 按索引或下载通道拿包 → 解压进 game/Mods；
 *   · 更新：读 GitHub Releases 比版本 → 下 APK → 调系统安装器覆盖安装。
 */
public class AstraHubActivity extends Activity implements HubView.Host, WorkshopStore.Sink {

    private FrameLayout root;
    private TextureView video;
    private HubView hub;
    private WorkshopStore store;
    private MediaPlayer mp;
    /** v10.1 · 主界面 BGM（assets/ui/bgm_savior.mp3），循环、固定低音量。 */
    private MediaPlayer bgm;
    private static final float BGM_VOL = 0.38f;
    private int videoW, videoH;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean alive = true;

    private View topFade;
    private EditText editor;
    private View editorBox;
    private int editMode;          // 0 搜索 / 1 更新仓库 / 2 下载通道
    private String pendingQuery = "";

    private String upUrl = "";
    private String upVer = "";
    private String upLog = "";
    private boolean upFound;
    private File upApk;

    private final Runnable tick = new Runnable() {
        public void run() {
            if (!alive) return;
            if (hub != null) {
                hub.tick(33);
                hub.invalidate();
            }
            syncTransform();
            ui.postDelayed(this, 33);
        }
    };

    // ================================================================= 生命周期

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        w.setStatusBarColor(0xFF050505);
        w.setNavigationBarColor(0xFF050505);
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUi();

        store = new WorkshopStore(this, this);
        buildRoot();
        setContentView(root);

        hub.setRepo(store.repo());
        hub.setUpdateState("未检查", "", "", false, -1f, false);
        try {
            fitMode = store.prefs().getInt("hub_fit3", 2);
        } catch (Throwable ignore) {
        }
        hub.setFit(fitMode);
        loadPackInfo();
        loadLogAsync();
        store.scanLocal();
        autoVault();

        ui.postDelayed(new Runnable() {
            public void run() {
                checkUpdate(true);
            }
        }, 1400);
    }

    @Override
    protected void onResume() {
        super.onResume();
        alive = true;
        hideSystemUi();
        startVideo();
        startBgm();
        ui.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        alive = false;
        ui.removeCallbacks(tick);
        if (mp != null) {
            try { mp.pause(); } catch (Throwable ignore) { }
        }
        if (bgm != null) {
            try { bgm.pause(); } catch (Throwable ignore) { }
        }
    }

    /** 打开启动器就起 BGM；音量压到 0.38，不抢游戏声。 */
    private void startBgm() {
        try {
            if (bgm == null) {
                android.content.res.AssetFileDescriptor afd = getAssets().openFd("ui/bgm_savior.mp3");
                MediaPlayer p = new MediaPlayer();
                p.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                p.setLooping(true);
                p.setVolume(BGM_VOL, BGM_VOL);
                p.prepare();
                bgm = p;
            }
            if (!bgm.isPlaying()) bgm.start();
        } catch (Throwable ignore) {
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        alive = false;
        ui.removeCallbacksAndMessages(null);
        if (mp != null) {
            try { mp.stop(); } catch (Throwable ignore) { }
            try { mp.release(); } catch (Throwable ignore) { }
            mp = null;
        }
        if (bgm != null) {
            try { bgm.stop(); } catch (Throwable ignore) { }
            try { bgm.release(); } catch (Throwable ignore) { }
            bgm = null;
        }
        if (store != null) store.shutdown();
    }

    @Override
    public void onBackPressed() {
        if (editorBox != null && editorBox.getVisibility() == View.VISIBLE) {
            hideEditor();
            return;
        }
        if (hub != null && hub.page() != HubView.P_HOME) {
            hub.go(HubView.P_HOME);
            return;
        }
        super.onBackPressed();
    }

    private void hideSystemUi() {
        View d = getWindow().getDecorView();
        d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    // ================================================================= 视图

    private void buildRoot() {
        root = new FrameLayout(this);
        GradientDrawable fallback = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF0A0A12, 0xFF12121C, 0xFF050507});
        root.setBackground(fallback);


        video = new TextureView(this);
        root.addView(video, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 视频上缘一抹黑，融进上面的 UI 区，不留硬切口
        topFade = new View(this);
        GradientDrawable fd = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF000000, 0xC6000000, 0x00000000});
        topFade.setBackground(fd);
        root.addView(topFade, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        hub = new HubView(this, store, this);
        root.addView(hub, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 9.4 · 补丁窗口：进页面就在后台对一次索引，有新补丁静默装上
        try {
            PatchCenter.autoCheck(this);
        } catch (Throwable ignore) {
        }
        // 10.2 · 补丁中心：先把本机已装的补丁状态摆到页面上
        try {
            String id = PatchStore.lastId(this);
            hub.setPatchState(id.length() == 0
                    ? "还没装过补丁 · 点「检查并安装补丁」对一次索引"
                    : "已装 " + id + " · " + PatchStore.summary(this), false);
        } catch (Throwable ignore) {
        }

        buildEditor();

        video.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            public void onLayoutChange(View v, int l, int t, int rr, int bb,
                                       int ol, int ot, int orr, int obb) {
                fitSig = "";
                applyTransform();
            }
        });

        video.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {            public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                startVideo();
            }

            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
                applyTransform();
            }

            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                if (mp != null) {
                    try { mp.stop(); } catch (Throwable ignore) { }
                    try { mp.release(); } catch (Throwable ignore) { }
                    mp = null;
                }
                return true;
            }

            public void onSurfaceTextureUpdated(SurfaceTexture st) { }
        });
    }

    private void buildEditor() {
        FrameLayout box = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xEE0B0B0B);
        bg.setCornerRadius(dp(2));
        bg.setStroke(dp(2), 0xFF1157FF);
        box.setBackground(bg);
        box.setPadding(dp(18), dp(14), dp(18), dp(14));
        box.setAlpha(0f);

        editor = new EditText(this);
        editor.setTextColor(0xFFFFFFFF);
        editor.setHintTextColor(0xFF6E6E6E);
        editor.setTextSize(17);
        editor.setSingleLine(false);
        editor.setMaxLines(2);
        editor.setBackgroundColor(0x00000000);
        editor.setInputType(InputType.TYPE_CLASS_TEXT);
        editor.setOnEditorActionListener(new android.widget.TextView.OnEditorActionListener() {
            public boolean onEditorAction(android.widget.TextView v, int action, KeyEvent e) {
                if (action == EditorInfo.IME_ACTION_DONE || action == EditorInfo.IME_ACTION_GO) {
                    commitEditor();
                    return true;
                }
                return false;
            }
        });
        FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.bottomMargin = dp(62);
        box.addView(editor, elp);

        Button ok = new Button(this);
        ok.setText("确定");
        ok.setAllCaps(false);
        ok.setTextColor(0xFFFFFFFF);
        ok.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        ok.setBackground(P5.slant(this, 0xFF1157FF, 0, 0, 10));
        ok.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { commitEditor(); }
        });
        FrameLayout.LayoutParams olp = new FrameLayout.LayoutParams(dp(120), dp(46));
        olp.gravity = Gravity.BOTTOM | Gravity.RIGHT;
        box.addView(ok, olp);

        Button cancel = new Button(this);
        cancel.setText("取消");
        cancel.setAllCaps(false);
        cancel.setTextColor(0xFF9E9E9E);
        cancel.setBackground(P5.slant(this, 0xFF1A1A1A, 0x44FFFFFF, 1.2f, 10));
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { hideEditor(); }
        });
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(120), dp(46));
        clp.gravity = Gravity.BOTTOM | Gravity.RIGHT;
        clp.rightMargin = dp(134);
        box.addView(cancel, clp);

        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.leftMargin = dp(150);
        blp.rightMargin = dp(150);
        blp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        blp.bottomMargin = dp(56);
        root.addView(box, blp);
        editorBox = box;
        editorBox.setVisibility(View.GONE);
    }

    private void showEditor(int mode, String cur) {
        editMode = mode;
        editorBox.setVisibility(View.VISIBLE);
        editorBox.animate().alpha(1f).setDuration(160).start();
        if (mode == 0) {
            editor.setHint("模组名 / 工坊链接 / 一行一个 id");
            editor.setInputType(InputType.TYPE_CLASS_TEXT);
        } else if (mode == 1) {
            editor.setHint("owner/repo 或 github.com 链接");
            editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        } else {
            editor.setHint("下载通道模板，用 {id} 占位，例如 https://x.com/dl?id={id}");
            editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        }
        editor.setText(cur == null ? "" : cur);
        editor.setSelection(editor.getText().length());
        editor.requestFocus();
        InputMethodManager im = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (im != null) im.showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT);
    }

    private void hideEditor() {
        InputMethodManager im = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(editor.getWindowToken(), 0);
        editorBox.setVisibility(View.GONE);
    }

    private void commitEditor() {
        String v = editor.getText().toString().trim();
        int mode = editMode;
        hideEditor();
        if (mode == 0) {
            pendingQuery = v;
            hub.setSearchText(v);
            hub.go(HubView.P_RES);
            store.search(v);
        } else if (mode == 1) {
            String repo = Updater.normalizeRepo(v);
            store.prefs().edit().putString(WorkshopStore.K_REPO, repo).apply();
            hub.setRepo(repo);
            checkUpdate(false);
        } else {
            store.prefs().edit().putString(WorkshopStore.K_DL, v).apply();
            toast(v.length() == 0 ? "已清空下载通道" : "下载通道已保存");
        }
    }

    // ================================================================= 视频

    private void startVideo() {
        if (mp != null) {
            try { mp.start(); } catch (Throwable ignore) { }
            return;
        }
        if (video == null || video.getSurfaceTexture() == null) return;
        try {
            // 资源里的 mp4 被 aapt 压缩过，openFd 会抛 “probably compressed”，
            // 所以第一次先落到 cache，之后直接读文件。
            // 玩家换过背景就直接读 files/hub_bg_user.mp4，默认包只有一份。
            boolean custom = hasCustomBg();
            // 默认背景按版本号落 cache：换版本就等于换新视频，旧缓存不会再被复用
            String ver = "0";
            try {
                ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            } catch (Throwable ignore) { }
            File vf = custom ? customBg() : new File(getCacheDir(), "ui_bg_" + ver + ".mp4");
            if (!custom && (!vf.isFile() || vf.length() < 64 * 1024)) {
                java.io.InputStream in = getAssets().open("ui/bg.mp4");
                java.io.OutputStream out = new java.io.FileOutputStream(vf);
                try {
                    byte[] b = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                    out.flush();
                } finally {
                    WorkshopStore.close(in);
                    WorkshopStore.close(out);
                }
            }
            if (!custom) {
                File[] olds = getCacheDir().listFiles();
                if (olds != null) {
                    for (File o : olds) {
                        String on = o.getName();
                        if (on.startsWith("ui_bg") && on.endsWith(".mp4") && !o.equals(vf)) o.delete();
                    }
                }
            }
            MediaPlayer m = new MediaPlayer();
            m.setDataSource(vf.getAbsolutePath());
            m.setSurface(new Surface(video.getSurfaceTexture()));
            m.setLooping(true);
            m.setVolume(0f, 0f);
            m.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                public void onPrepared(MediaPlayer p) {
                    videoW = p.getVideoWidth();
                    videoH = p.getVideoHeight();
                    applyTransform();
                    p.start();
                }
            });
            m.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                public boolean onError(MediaPlayer p, int what, int extra) {
                    return true;
                }
            });
            m.prepareAsync();
            mp = m;
        } catch (Throwable t) {
            AstraLog.event(this, "hub video failed · " + t);
        }
    }

    /**
     * 视频取景。三条硬规矩：
     * 1) 一律等比缩放，绝不拉伸（拉伸就是“比例不对”的根源）；
     * 2) 自动模式：需要裁掉的宽度超过 26% 就不裁了，改成完整显示，边
     * 3) 尺寸/模式一变就重算——TextureView 拿不到 transform 时会自己拉伸填满，
     *    所以每帧比一次签名，保证真的设上了。
     */
    private int fitMode = 0;      // 0 自动 / 1 裁满 / 2 完整
    private String fitSig = "";

    private void syncTransform() {        if (video == null || videoW <= 0 || videoH <= 0) return;
        int w = video.getWidth(), h = video.getHeight();
        if (w <= 0 || h <= 0) return;
        String sig = w + "x" + h + "/" + videoW + "x" + videoH + "/" + fitMode;
        if (sig.equals(fitSig)) return;
        fitSig = sig;
        applyTransform();
    }

    /**
     * 视频按原始比例贴在底部整幅播放：不拉伸、不裁切、不叠滤镜。
     * 宽度铺满右侧内容区，高度按 1504x640 的真实比例算出来。
     */
    private void applyTransform() {
        if (video == null || videoW <= 0 || videoH <= 0) return;
        if (root == null) return;
        int sw = root.getWidth(), sh = root.getHeight();
        if (sw <= 0 || sh <= 0) return;
        float ar = (float) videoW / (float) videoH;
        int rail = Math.round(Math.min(sw * 0.205f, sh * 0.372f));
        int availW = sw - rail;

        int vw, vh, lm;
        if (fitMode == 1) {
            vw = availW;
            vh = Math.round(vw / ar);
            if (vh < sh) { vh = sh; vw = Math.round(vh * ar); }
            lm = rail - Math.max(0, (vw - availW) / 2);
        } else {
            vw = availW;
            vh = Math.round(vw / ar);
            int capH = Math.round(sh * 0.86f);
            if (vh > capH) { vh = capH; vw = Math.round(vh * ar); }
            lm = rail + Math.max(0, (availW - vw) / 2);
        }

        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) video.getLayoutParams();
        if (lp == null) return;
        video.setTransform(null);
        if (lp.width == vw && lp.height == vh && lp.leftMargin == lm
                && lp.gravity == Gravity.BOTTOM) return;
        lp.width = vw;
        lp.height = vh;
        lp.leftMargin = lm;
        lp.topMargin = 0;
        lp.rightMargin = 0;
        lp.gravity = Gravity.BOTTOM;
        video.setLayoutParams(lp);

        if (topFade != null) {
            FrameLayout.LayoutParams fp = (FrameLayout.LayoutParams) topFade.getLayoutParams();
            fp.width = sw;
            fp.height = Math.round(vh * 0.30f);
            fp.leftMargin = 0;
            fp.topMargin = sh - vh;
            fp.gravity = Gravity.TOP | Gravity.LEFT;
            topFade.setLayoutParams(fp);
            topFade.setVisibility(fitMode == 1 ? View.GONE : View.VISIBLE);
        }
    }

    public void hubCycleFit() {
        int next = (fitMode + 1) % 3;
        setFit(next, true);
    }

    private void setFit(int mode, boolean save) {
        fitMode = mode;
        fitSig = "";
        if (hub != null) hub.setFit(mode);
        applyTransform();
        if (save) {
            try {
                store.prefs().edit().putInt("hub_fit3", mode).apply();
            } catch (Throwable ignore) {
            }
        }
        if (hub != null) {
            toast(mode == 0 ? "画面：自动（按屏幕比例选裁切或完整）"
                    : (mode == 1 ? "画面：裁满屏幕（会裁掉左右）" : "画面：完整显示（边）"));
        }
    }

    // ================================================================= 数据

    private void loadPackInfo() {
        new Thread(new Runnable() {
            public void run() {
                long mods = 0;
                try {
                    mods = AstraSelfCheck.modCount(WorkshopStore.ext(AstraHubActivity.this));
                } catch (Throwable ignore) {
                }
                final long n = mods;
                ui.post(new Runnable() {
                    public void run() {
                        if (hub != null) hub.setPack("救世主rjw全种族", n);
                    }
                });
            }
        }, "hub-pack").start();
    }

    private void loadLogAsync() {
        new Thread(new Runnable() {
            public void run() {
                File f = new File(WorkshopStore.ext(AstraHubActivity.this),
                        "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Logs/Player.log");
                String tail = tailOf(f, 160 * 1024);
                final String text = tail == null ? "（没找到 Player.log）" : tail;
                ui.post(new Runnable() {
                    public void run() {
                        if (hub != null) hub.setLog(text);
                    }
                });
            }
        }, "hub-log").start();
    }

    /** 日志里那些「只报告不给办法」的红字，统一换成能直接执行的指令。 */
    private static String scrubLog(String s) {
        if (s == null || s.length() == 0) return s;
        s = s.replace("已从损坏模组排序中恢复", "当前排序模组存在冲突请更改模组排序");
        s = s.replace("从不兼容或损坏的 Mod 错误中恢复", "当前排序模组存在冲突请更改模组排序");
        s = s.replace("Recovered from incompatible or corrupted mods errors", "当前排序模组存在冲突请更改模组排序");
        s = s.replace("RecoveredFromErrorsDialogTitle", "当前排序模组存在冲突请更改模组排序");
        return s;
    }

    private static String tailOf(File f, int max) {        if (f == null || !f.isFile()) return null;
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            long len = raf.length();
            long from = Math.max(0, len - max);
            raf.seek(from);
            byte[] buf = new byte[(int) (len - from)];
            raf.readFully(buf);
            String s = new String(buf, "UTF-8");
            String[] lines = s.replace("\r", "").split("\n");
            int keep = Math.min(lines.length, 260);
            StringBuilder sb = new StringBuilder();
            for (int i = lines.length - keep; i < lines.length; i++) {
                sb.append(lines[i]).append('\n');
            }
            return scrubLog(sb.toString());
        } catch (Throwable t) {
            return null;
        } finally {
            if (raf != null) try { raf.close(); } catch (Throwable ignore) { }
        }
    }

    // ================================================================= Sink

    public void onChange() {
        final List<WorkshopStore.Item> it = store.items();
        ui.post(new Runnable() {
            public void run() {
                if (hub != null) hub.setItems(new java.util.ArrayList<WorkshopStore.Item>(it));
            }
        });
    }

    public void onStatus(final String s) {
        ui.post(new Runnable() {
            public void run() {
                if (hub != null) hub.setStatus(s);
            }
        });
    }

    // ================================================================= Host

    public void hubLaunch() {
        if (!Activation.isActive(this)) {
            Activation.ask(this, new Runnable() {
                public void run() { hubLaunch(); }
            });
            return;
        }
        try {
            Intent i = new Intent();
            i.setClassName(this, "com.local.waylith.port.MainActivity");
            startActivity(i);
        } catch (Throwable t) {
            toast("启动游戏失败：" + t.getMessage());
        }
    }

    public void hubOpenMods() {
        try {
            startActivity(new Intent(this, ModToolsActivity.class));
        } catch (Throwable t) {
            toast("打开模组管理失败");
        }
    }

    public void hubOpenImport() {
        try {
            Intent i = new Intent();
            i.setClassName(this, "com.local.waylith.port.AstraLauncherActivity");
            startActivity(i);
        } catch (Throwable t) {
            toast("打开旧界面失败");
        }
    }

    public void hubEditSearch(String cur) {
        showEditor(0, cur);
    }

    public void hubEditRepo(String cur) {
        showEditor(hub.page() == HubView.P_RES ? 2 : 1, cur);
    }

    public void hubDoSearch(String q) {
        store.search(q);
    }

    public void hubCheckUpdate() {
        checkUpdate(false);
    }

    public void hubDownloadUpdate() {
        if (upUrl.length() == 0) {
            toast("先检查一次更新");
            return;
        }
        hub.setUpdateState("开始下载 " + upVer + "…", upVer, "", true, 0f, true);
        hub.go(HubView.P_UP);
        new Thread(new Runnable() {
            public void run() {
                File apk = Updater.download(AstraHubActivity.this, upUrl, upVer,
                        new Updater.Cb() {
                            public void onUpdate(String v, String c, String u) { }

                            public void onIdle(String msg) { }

                            public void onProgress(float p, String phase) {
                                final float pp = p;
                                final String ph = phase;
                                ui.post(new Runnable() {
                                    public void run() {
                                        hub.setUpdateState(ph, upVer, "", true, pp, true);
                                    }
                                });
                            }
                        });
                final File f = apk;
                ui.post(new Runnable() {
                    public void run() {
                        if (f == null) {
                            hub.setUpdateState("下载失败（检查网络 / Release 附件）", upVer, "",
                                    true, -1f, false);
                            return;
                        }
                        upApk = f;
                        hub.setUpdateState("下载完成：" + f.getName() + "，正在调系统安装器…",
                                upVer, "", true, 1f, false);
                        if (!Updater.install(AstraHubActivity.this, f)) {
                            hub.setUpdateState("拉不起安装器：请在系统里允许「安装未知应用」", upVer,
                                    "", true, 1f, false);
                        }
                    }
                });
            }
        }, "hub-up-dl").start();
    }

    public void hubInstallUpdate() {
        if (upApk != null && upApk.isFile()) {
            Updater.install(this, upApk);
        } else {
            hubDownloadUpdate();
        }
    }

    public void hubShare(String what) {
        File f = null;
        String title = "Astra";
        if ("order".equals(what)) {
            File cfg = WorkshopStore.configFile(this);
            if (cfg != null && cfg.isFile()) {
                f = new File(AstraFiles.shareDir(this), "ModsConfig.xml");
                WorkshopStore.copyTree(cfg, f);
                title = "Astra 排序 ModsConfig";
            }
        } else if ("log".equals(what)) {
            File log = new File(WorkshopStore.ext(this),
                    "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Logs/Player.log");
            if (log.isFile()) {
                f = new File(AstraFiles.shareDir(this), "Player.log");
                WorkshopStore.copyTree(log, f);
                title = "Astra Player.log";
            }
        } else {
            try {
                f = CompatReport.write(this, "手动分享", "");
            } catch (Throwable t) {
                f = null;
            }
            title = "Astra 兼容报告";
        }
        if (f == null || !f.isFile()) {
            toast("没有可分享的文件");
            return;
        }
        AstraShare.toQq(this, f, title);
    }

    public void hubToast(String s) {
        toast(s);
    }

    /** 9.4 · 兼容性反馈：打包目录里的报告 → 传中转站 → 浏览器里跟 AI 对话。 */
    public void hubFeedback() {
        try {
            AstraFeedback.Cb cb = new AstraFeedback.Cb() {
                public void onDone(boolean ok, String msg, String url) {
                    if (!ok) toast(msg);
                }
            };
            AstraFeedback.start(this, "", cb);
        } catch (Throwable t) {
            toast("反馈打不开：" + t);
        }
    }

    /** AI 诊断：直接调启动器原有的自检/自修复（7.7 那套），不另写一份。 */
    public void hubDiagnose() {
        try {
            AstraSelfCheck.run(this);
        } catch (Throwable t) {
            toast("体检打不开：" + t);
        }
    }

    // ================================================================= 10.2 · 补丁中心

    /** 手动对一次补丁索引：拉取 → 验签 → 应用，一句话回报。 */
    public void hubPatchCheck() {
        if (hub != null) hub.setPatchState("正在对索引…", true);
        try {
            PatchCenter.check(this, new PatchCenter.Cb() {
                public void onDone(String msg, boolean applied) {
                    if (hub != null) {
                        String id = PatchStore.lastId(AstraHubActivity.this);
                        hub.setPatchState((applied ? "刚装上 " + id + " · " : "") + msg, false);
                    }
                    toast(msg);
                }
            });
        } catch (Throwable t) {
            if (hub != null) hub.setPatchState("补丁检查打不开：" + t, false);
            toast("补丁检查打不开：" + t);
        }
    }

    /** 回滚到装补丁前的参数快照。 */
    public void hubPatchRollback() {
        if (hub != null) hub.setPatchState("正在回滚…", true);
        new Thread(new Runnable() {
            public void run() {
                boolean ok = false;
                try {
                    ok = PatchStore.rollback(AstraHubActivity.this);
                } catch (Throwable ignore) {
                }
                final boolean done = ok;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (hub != null) {
                            hub.setPatchState(done ? "已回滚到装补丁前的参数（重启后完全生效）"
                                    : "没东西可回滚：当前没有已装补丁，或快照已损坏", false);
                        }
                        toast(done ? "已回滚" : "没东西可回滚");
                    }
                });
            }
        }, "astra-patch-roll").start();
    }

    /** 创意工坊：打开原有的 7.2 工坊助手。 */
    public void hubOpenWorkshop() {
        try {
            startActivity(new Intent(this, WorkshopActivity.class));
        } catch (Throwable t) {
            toast("打不开工坊助手：" + t);
        }
    }

    /** 存储权限：走原来的「所有文件访问」闸门。 */
    public void hubStorage() {
        try {
            Astra7Ui.askStorage(this);
        } catch (Throwable t) {
            toast("权限页打不开：" + t);
        }
    }

    public void hubCopy(String s) {
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("astra", s));
            toast("已复制：" + s);
        } catch (Throwable t) {
            toast("复制失败：" + t);
        }
    }

    // ================================================================= 配置保险（继承升级前的排序 / 设置）

    public void hubConfigBackup() {
        new Thread(new Runnable() {
            public void run() {
                try {
                    File f = ConfigVault.snapshot(AstraHubActivity.this, false);
                    final String m = "已备份 " + (f.length() / 1024) + " KB → Download/AstraBackup/" + f.getName();
                    runOnUiThread(new Runnable() { public void run() { toast(m); } });
                } catch (Throwable t) {
                    final String m = "备份失败：" + t;
                    runOnUiThread(new Runnable() { public void run() { toast(m); } });
                }
            }
        }, "astra-vault-backup").start();
    }

    private void autoVault() {
        new Thread(new Runnable() {
            public void run() {
                try {
                    File a = ConfigVault.autoFile(AstraHubActivity.this);
                    if (a.isFile() && System.currentTimeMillis() - a.lastModified() < 30L * 60L * 1000L) return;
                    ConfigVault.snapshot(AstraHubActivity.this, true);
                } catch (Throwable ignore) { }
            }
        }, "astra-vault-auto").start();
    }

    public void hubConfigRestore() {
        new Thread(new Runnable() {
            public void run() {
                String msg;
                boolean ok = false;
                try {
                    msg = ConfigVault.restore(AstraHubActivity.this);
                    ok = true;
                } catch (Throwable t) {
                    msg = "恢复失败：" + t;
                }
                final String m = msg;
                final boolean done = ok;
                runOnUiThread(new Runnable() {
                    public void run() {
                        toast(m);
                    }
                });
                if (!done) return;
                // SharedPreferences 已在内存里，只能整进程重启才能吃回备份
                try {
                    Thread.sleep(900);
                    Intent i = getPackageManager().getLaunchIntentForPackage(getPackageName());
                    if (i != null) {
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                        android.app.PendingIntent pi = android.app.PendingIntent.getActivity(
                                AstraHubActivity.this, 9121, i,
                                android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
                        android.app.AlarmManager am =
                                (android.app.AlarmManager) getSystemService(ALARM_SERVICE);
                        if (am != null) am.set(android.app.AlarmManager.RTC, System.currentTimeMillis() + 700L, pi);
                    }
                } catch (Throwable ignore) { }
                android.os.Process.killProcess(android.os.Process.myPid());
            }
        }, "astra-vault-restore").start();
    }

    // ================================================================= 路径页：一键打开目录

    private File dirFor(int k) {
        File ext = WorkshopStore.ext(this);
        if (k == 1) return new File(ext, "game/Mods");
        if (k == 2) return new File(ext, "home/unity3d/Ludeon Studios/RimWorld by Ludeon Studios");
        if (k == 3) return new File(getCacheDir(), "astra_share");
        return ext;
    }

    private static String human(long n) {
        if (n >= 1048576L) return (n / 1048576L) + " MB";
        if (n >= 1024L) return (n / 1024L) + " KB";
        return n + " B";
    }

    public void hubOpenDir(int k) {
        File d = dirFor(k);
        try {
            if (!d.exists()) d.mkdirs();
        } catch (Throwable ignored) { }
        if (!d.isDirectory()) {
            toast("目录还没生成：" + d.getAbsolutePath());
            return;
        }
        showDir(d);
    }

    private void showDir(final File dir) {
        final java.util.ArrayList<File> rows = new java.util.ArrayList<File>();
        final java.util.ArrayList<String> labels = new java.util.ArrayList<String>();
        File parent = dir.getParentFile();
        if (parent != null) {
            rows.add(parent);
            labels.add("↑  ..    " + parent.getName());
        }
        File[] all = dir.listFiles();
        java.util.ArrayList<File> ds = new java.util.ArrayList<File>();
        java.util.ArrayList<File> fs = new java.util.ArrayList<File>();
        if (all != null) {
            for (File f : all) {
                if (f.isDirectory()) ds.add(f); else fs.add(f);
            }
        }
        java.util.Comparator<File> cmp = new java.util.Comparator<File>() {
            public int compare(File a, File b) { return a.getName().compareToIgnoreCase(b.getName()); }
        };
        java.util.Collections.sort(ds, cmp);
        java.util.Collections.sort(fs, cmp);
        for (File f : ds) {
            rows.add(f);
            labels.add("[ 目录 ]  " + f.getName());
        }
        int cap = Math.min(fs.size(), 400);
        for (int i = 0; i < cap; i++) {
            File f = fs.get(i);
            rows.add(f);
            labels.add("[ 文件 ]  " + f.getName() + "      " + human(f.length()));
        }
        if (labels.isEmpty()) {
            toast("这个目录是空的：" + dir.getAbsolutePath());
            return;
        }
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this);
        b.setTitle(dir.getName() + "  ·  " + ds.size() + " 个目录 / " + fs.size() + " 个文件");
        b.setItems(labels.toArray(new String[0]),
                new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface dlg, int which) {
                        File f = rows.get(which);
                        if (f.isDirectory()) showDir(f);
                        else hubCopy(f.getAbsolutePath());
                    }
                });
        b.setPositiveButton("复制路径", new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface dlg, int which) {
                hubCopy(dir.getAbsolutePath());
            }
        });
        b.setNeutralButton("系统打开", new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface dlg, int which) {
                openWithSystem(dir);
            }
        });
        b.setNegativeButton("关闭", null);
        b.show();
    }

    private void openWithSystem(File dir) {
        String path = dir.getAbsolutePath();
        try {
            String base = "/storage/emulated/0";
            if (path.startsWith(base)) {
                String rel = path.substring(base.length());
                if (rel.startsWith("/")) rel = rel.substring(1);
                android.net.Uri u = android.provider.DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents", "primary:" + rel);
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(u, "vnd.android.document/directory");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(i);
                return;
            }
        } catch (Throwable ignored) { }
        toast("系统文件管理器不支持直接定位，用上面这个列表翻就行");
    }

    public void hubPickZip() {
        // 先看手机公共目录里有没有现成的包（私有目录用户根本进不去，光靠选择器太绕）
        final java.util.ArrayList<File> zips;
        try {
            zips = new java.util.ArrayList<File>(PackPicker.scan(this));
        } catch (Throwable t) {
            pickZipFile();
            return;
        }
        if (zips.isEmpty()) {
            pickZipFile();
            return;
        }
        java.util.ArrayList<String> names = new java.util.ArrayList<String>();
        for (int i = 0; i < zips.size(); i++) {
            File f = zips.get(i);
            names.add(f.getName() + "   " + mb(f.length()));
        }
        final int nFile = names.size();
        names.add("从文件管理器里挑…");
        names.add("取消");
        try {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("手机里找到的整合包")
                    .setItems(names.toArray(new String[names.size()]),
                            new android.content.DialogInterface.OnClickListener() {
                                public void onClick(android.content.DialogInterface d, int which) {
                                    d.dismiss();
                                    if (which < nFile) {
                                        adoptAndImport(zips.get(which));
                                    } else if (which == nFile) {
                                        pickZipFile();
                                    }
                                }
                            }).show();
        } catch (Throwable t) {
            pickZipFile();
        }
    }

    /** 把公共目录里的包收进 packs/pack.zip，然后走原有导入流程。 */
    private void adoptAndImport(final File src) {
        onStatus("正在收取 " + src.getName() + " …");
        new Thread(new Runnable() {
            public void run() {
                final File got = PackPicker.adopt(AstraHubActivity.this, src);
                ui.post(new Runnable() {
                    public void run() {
                        if (got == null) {
                            onStatus("收包失败：空间不够或读不到源文件 · 换「从文件管理器里挑」再试");
                            return;
                        }
                        onStatus("已收进 packs/pack.zip（" + mb(got.length()) + "），开始导入…");
                        PackImporter.handle(AstraHubActivity.this);
                    }
                });
            }
        }, "hub-adopt-zip").start();
    }

    private void pickZipFile() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES,
                    new String[]{"application/zip", "application/x-zip-compressed",
                            "application/octet-stream"});
            startActivityForResult(i, REQ_ZIP);
        } catch (Throwable t) {
            toast("打不开选择器，去 Download 里放包也行");
        }
    }

    private static final int REQ_ZIP = 0x8A21;
    private static final int REQ_BG = 0x8A22;

    // ================================================================= 自定义背景视频

    private File customBg() {
        return new File(getFilesDir(), "hub_bg_user.mp4");
    }

    private boolean hasCustomBg() {
        File f = customBg();
        return f.isFile() && f.length() > 64 * 1024;
    }

    /** hub 右上角「换背景」：先扫手机里的视频自带列表，系统选择器只当兜底。 */
    public void hubPickBg() {
        final java.util.ArrayList<File> vids;
        try {
            vids = collectVideos();
        } catch (Throwable t) {
            pickBgFile();
            return;
        }
        java.util.ArrayList<String> names = new java.util.ArrayList<String>();
        for (File f : vids) {
            long mb = Math.max(1, f.length() / (1024L * 1024L));
            names.add(f.getName() + "   " + mb + " MB");
        }
        final int nFile = names.size();
        names.add("从文件管理器里挑…");
        final boolean hasBg = hasCustomBg();
        if (hasBg) names.add("恢复默认背景");
        names.add("取消");

        try {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("选一个视频当 hub 背景")
                    .setItems(names.toArray(new String[names.size()]),
                            new android.content.DialogInterface.OnClickListener() {
                                public void onClick(android.content.DialogInterface d, int which) {
                                    d.dismiss();
                                    if (which < nFile) {
                                        importFile(vids.get(which));
                                    } else if (which == nFile) {
                                        pickBgFile();
                                    } else if (hasBg && which == nFile + 1) {
                                        clearCustomBg();
                                    }
                                }
                            }).show();
        } catch (Throwable t) {
            pickBgFile();
        }
    }

    /** 扫 Download / Movies / DCIM / 根目录里的视频，系统 DocumentsUI 在部分机型上直接打不开。 */
    private java.util.ArrayList<File> collectVideos() {
        java.util.ArrayList<File> out = new java.util.ArrayList<File>();
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        String root = android.os.Environment.getExternalStorageDirectory().getAbsolutePath();
        String[] dirs = {root + "/Download", root + "/Movies", root + "/Download/Port17",
                root + "/DCIM/Camera", root + "/Pictures", root};
        for (int di = 0; di < dirs.length && out.size() < 60; di++) {
            File[] fs = new File(dirs[di]).listFiles();
            if (fs == null) continue;
            for (int i = 0; i < fs.length && out.size() < 60; i++) {
                File f = fs[i];
                if (f == null || !f.isFile() || f.length() < 64 * 1024) continue;
                String n = f.getName().toLowerCase();
                if (!(n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".webm"))) continue;
                if (!seen.add(f.getAbsolutePath())) continue;
                out.add(f);
            }
        }
        try {
            java.util.Collections.sort(out, new java.util.Comparator<File>() {
                public int compare(File a, File b) {
                    long d = b.lastModified() - a.lastModified();
                    return d == 0 ? 0 : (d > 0 ? 1 : -1);
                }
            });
        } catch (Throwable ignore) {
        }
        if (out.size() > 24) return new java.util.ArrayList<File>(out.subList(0, 24));
        return out;
    }

    private void importFile(final File src) {
        if (src == null || !src.isFile()) {
            onStatus("这个文件不见了");
            return;
        }
        onStatus("正在导入背景视频…");
        new Thread(new Runnable() {
            public void run() {
                File dst = customBg();
                File tmp = new File(getFilesDir(), "hub_bg_user.tmp");
                boolean ok = false;
                try {
                    java.io.InputStream in = new java.io.FileInputStream(src);
                    java.io.OutputStream out = new java.io.FileOutputStream(tmp);
                    try {
                        byte[] b = new byte[256 * 1024];
                        int n;
                        while ((n = in.read(b)) > 0) out.write(b, 0, n);
                        out.flush();
                        ok = true;
                    } finally {
                        WorkshopStore.close(in);
                        WorkshopStore.close(out);
                    }
                } catch (Throwable t) {
                    ok = false;
                }
                finishImport(tmp, dst, ok);
            }
        }, "hub-bg-file").start();
    }

    private void pickBgFile() {
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("video/*");
            startActivityForResult(i, REQ_BG);
        } catch (Throwable t) {
            toast("打不开视频选择器，先放进 Download 再点「换背景」");
        }
    }

    private void clearCustomBg() {
        File f = customBg();
        if (f.exists()) f.delete();
        onStatus("已恢复默认背景");
        restartVideo();
    }

    private void importBg(final Uri u) {
        onStatus("正在导入背景视频…");
        new Thread(new Runnable() {
            public void run() {
                File dst = customBg();
                File tmp = new File(getFilesDir(), "hub_bg_user.tmp");
                boolean ok = false;
                try {
                    java.io.InputStream in = getContentResolver().openInputStream(u);
                    java.io.OutputStream out = new java.io.FileOutputStream(tmp);
                    try {
                        byte[] b = new byte[256 * 1024];
                        int n;
                        while ((n = in.read(b)) > 0) out.write(b, 0, n);
                        out.flush();
                        ok = true;
                    } finally {
                        WorkshopStore.close(in);
                        WorkshopStore.close(out);
                    }
                } catch (Throwable t) {
                    ok = false;
                }
                if (!ok || tmp.length() < 64 * 1024) {
                    tmp.delete();
                    onStatus("这个视频读不了，换一个 mp4 试试");
                    return;
                }
                if (dst.exists()) dst.delete();
                if (!tmp.renameTo(dst)) {
                    tmp.delete();
                    onStatus("保存失败，检查一下存储空间");
                    return;
                }
                onStatus("背景已换成你的视频");
                ui.post(new Runnable() {
                    public void run() {
                        restartVideo();
                    }
                });
            }
        }, "hub-bg").start();
    }

    private void finishImport(File tmp, File dst, boolean ok) {
        if (!ok || tmp.length() < 64 * 1024) {
            tmp.delete();
            onStatus("这个视频读不了，换一个 mp4 试试");
            return;
        }
        if (dst.exists()) dst.delete();
        if (!tmp.renameTo(dst)) {
            tmp.delete();
            onStatus("保存失败，检查一下存储空间");
            return;
        }
        onStatus("背景已换成你的视频");
        ui.post(new Runnable() {
            public void run() {
                restartVideo();
            }
        });
    }

    private void restartVideo() {
        if (mp != null) {
            try { mp.stop(); } catch (Throwable ignore) { }
            try { mp.release(); } catch (Throwable ignore) { }
            mp = null;
        }
        if (bgm != null) {
            try { bgm.stop(); } catch (Throwable ignore) { }
            try { bgm.release(); } catch (Throwable ignore) { }
            bgm = null;
        }
        videoW = 0;
        videoH = 0;
        fitSig = "";
        startVideo();
    }

    // ================================================================= 整合包资源

    private java.util.List<PacksFeed.Pack> myPacks = new java.util.ArrayList<PacksFeed.Pack>();
    private boolean packsLoading;

    public void hubReloadPacks() {
        if (packsLoading) {
            toast("正在拉，稍等…");
            return;
        }
        final File cache = new File(getExternalFilesDir(null), "packs_cache.json");
        if (myPacks.isEmpty()) {
            java.util.List<PacksFeed.Pack> cached = PacksFeed.loadCache(cache);
            if (cached != null && !cached.isEmpty()) {
                myPacks = cached;
                hub.setPacks(cached, "缓存里 " + cached.size() + " 个 · 正在刷新…");
            }
        }
        packsLoading = true;
        hub.setPacksBusy(true, myPacks.isEmpty()
                ? "正在拉资源表…（三条线路自动兜底）"
                : "已载入缓存 " + myPacks.size() + " 个 · 正在后台刷新…");
        new Thread(new Runnable() {
            public void run() {
                final StringBuilder info = new StringBuilder();
                final java.util.List<PacksFeed.Pack> list = PacksFeed.fetch(cache, info);
                ui.post(new Runnable() {
                    public void run() {
                        packsLoading = false;
                        if (list == null || list.isEmpty()) {
                            hub.setPacks(myPacks, myPacks.isEmpty()
                                    ? "三条线路都没通 · 换网络后点「刷新」，或点「补救」手动放包"
                                    : "刷新没成功，先看缓存（" + myPacks.size() + " 个）· 换网络再点「刷新」");
                            return;
                        }
                        myPacks = list;
                        String t = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                                .format(new java.util.Date());
                        hub.setPacks(list, "共 " + list.size() + " 个整合包 · 已更新 " + t
                                + " · 来源 GitHub raw");
                    }
                });
            }
        }, "hub-packs").start();
    }

    public void hubOpenPack(int idx) {
        if (idx < 0 || idx >= myPacks.size()) return;
        final PacksFeed.Pack pk = myPacks.get(idx);
        StringBuilder sb = new StringBuilder();
        if (pk.version != null && pk.version.length() > 0) sb.append("本体版本：").append(pk.version).append('\n');
        if (pk.mods != null && pk.mods.length() > 0) sb.append("模组数：").append(pk.mods).append('\n');
        if (pk.size != null && pk.size.length() > 0) sb.append("包体大小：").append(pk.size).append('\n');
        if (pk.desc != null && pk.desc.length() > 0) sb.append('\n').append(pk.desc);
        try {
            android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this)
                    .setTitle(pk.name)
                    .setMessage(sb.length() == 0 ? "资源表里没写详情" : sb.toString())
                    .setNegativeButton("关闭", null);
            if (pk.quark != null && pk.quark.length() > 0) {
                b.setPositiveButton("复制夸克链接",
                        new android.content.DialogInterface.OnClickListener() {
                            public void onClick(android.content.DialogInterface d, int w) {
                                hubCopy(pk.quark);
                            }
                        });
            }
            if (pk.xunlei != null && pk.xunlei.length() > 0) {
                b.setNeutralButton("复制迅雷链接",
                        new android.content.DialogInterface.OnClickListener() {
                            public void onClick(android.content.DialogInterface d, int w) {
                                hubCopy(pk.xunlei);
                            }
                        });
            }
            b.show();
        } catch (Throwable t) {
            toast("打不开详情");
        }
    }

    public void hubImportPack() {
        hubPickZip();
    }

    // ================================================================= 导入失败补救

    /** 「补救」清单：坏了不重下，先把手上这个包救回来。 */
    public void hubFixImport() {
        String[] opts = {
                "自动修复手上的整合包（坏包补目录）",
                "从上次选的文件重新落地一个 pack.zip",
                "清掉导入残留（.part / 临时 zip）",
                "复制 packs 路径，手动放包",
                "去旧界面「导入·更新整合包」再试"
        };
        try {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("导入失败 · 备用方案")
                    .setItems(opts, new android.content.DialogInterface.OnClickListener() {
                        public void onClick(android.content.DialogInterface d, int which) {
                            d.dismiss();
                            switch (which) {
                                case 0: fixRepairZip(); break;
                                case 1: fixRecoverZip(); break;
                                case 2: fixClean(); break;
                                case 3: fixCopyPath(); break;
                                default: fixOpenLegacy(); break;
                            }
                        }
                    }).show();
        } catch (Throwable t) {
            toast("打不开补救面板");
        }
    }

    private File packsDir() {
        File d = new File(getExternalFilesDir(null), "packs");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    /** 字节数说人话：不足 1 MB 说 KB，超过 1 GB 说 GB。 */
    private static String mb(long bytes) {
        if (bytes <= 0) return "0 MB";
        if (bytes < 1024L * 1024) return (bytes / 1024) + " KB";
        if (bytes >= 1024L * 1024 * 1024) {
            return String.format(java.util.Locale.US, "%.1f GB", bytes / 1048576.0 / 1024.0);
        }
        return (bytes / (1024 * 1024)) + " MB";
    }

    private File currentPack() {
        File d = packsDir();
        File preferred = new File(d, "pack.zip");
        if (preferred.isFile() && preferred.length() > 1024 * 1024) return preferred;
        File[] fs = d.listFiles();
        File best = null;
        if (fs != null) {
            for (File f : fs) {
                if (f == null || !f.isFile()) continue;
                String n = f.getName().toLowerCase();
                if (!n.endsWith(".zip")) continue;
                if (best == null || f.length() > best.length()) best = f;
            }
        }
        return best;
    }

    private void fixRepairZip() {
        final File src = currentPack();
        if (src == null) {
            toast("packs 里没有 zip，先点「导入本地包」选一个");
            return;
        }
        onStatus("正在检查并修复 " + src.getName() + "…");
        new Thread(new Runnable() {
            public void run() {
                String msg;
                try {
                    File tmp = new File(packsDir(), "repair-copy.zip");
                    copyFile(src, tmp);
                    int fixed = PackZipRepair.repair(tmp);
                    File dst = new File(packsDir(), "pack.zip");
                    if (dst.exists()) dst.delete();
                    boolean moved = tmp.renameTo(dst);
                    msg = fixed <= 0
                            ? "包结构看没问题（补了 0 处）。直接再点一次导入试试"
                            : "补了 " + fixed + " 处目录/条目，已放回 packs/pack.zip";
                    if (!moved) msg = msg + "（改名失败，原包还在）";
                } catch (Throwable t) {
                    msg = "修复没成功：" + t;
                }
                final String m = msg;
                ui.post(new Runnable() {
                    public void run() {
                        onStatus(m);
                    }
                });
            }
        }, "hub-fix-repair").start();
    }

    private void fixRecoverZip() {
        onStatus("正在从上次选的文件重新落地…");
        new Thread(new Runnable() {
            public void run() {
                File f = null;
                try {
                    f = PackRecover.recover(AstraHubActivity.this);
                } catch (Throwable t) {
                    f = null;
                }
                final boolean ok = f != null && f.isFile();
                final long mb = ok ? (f.length() / (1024 * 1024)) : 0;
                ui.post(new Runnable() {
                    public void run() {
                        if (!ok) {
                            onStatus("没有可恢复的选包记录。手动方案：把 zip 拷进 packs 目录再点导入");
                            return;
                        }
                        onStatus("已重新落地 pack.zip（" + mb + " MB），开始导入…");
                        PackImporter.handle(AstraHubActivity.this);
                    }
                });
            }
        }, "hub-fix-recover").start();
    }

    private void fixClean() {
        int n = 0;
        try {
            File d = packsDir();
            File[] fs = d.listFiles();
            if (fs != null) {
                for (File f : fs) {
                    if (f != null && f.isFile() && (f.getName().endsWith(".part")
                            || f.getName().startsWith("repair-copy"))) {
                        if (f.delete()) n++;
                    }
                }
            }
            File cache = store.cacheDir();
            fs = cache.listFiles();
            if (fs != null) {
                for (File f : fs) {
                    if (f != null && f.isFile() && f.getName().startsWith("local-")
                            && f.getName().endsWith(".zip")) {
                        if (f.delete()) n++;
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        onStatus("清掉 " + n + " 个残留文件，再点一次导入");
    }

    private void fixCopyPath() {
        String p = packsDir().getAbsolutePath();
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("astra", p));
            onStatus("路径已复制：" + p + "（把 zip 改名 pack.zip 丢进去，再点导入）");
        } catch (Throwable t) {
            onStatus("packs 路径：" + p);
        }
    }

    private void fixOpenLegacy() {
        try {
            Intent i = new Intent();
            i.setClassName(this, "com.local.waylith.port.AstraLauncherActivity");
            startActivity(i);
        } catch (Throwable t) {
            toast("打不开旧界面");
        }
    }

    private static void copyFile(File src, File dst) throws java.io.IOException {
        java.io.InputStream in = new java.io.FileInputStream(src);
        java.io.OutputStream out = new java.io.FileOutputStream(dst);
        try {
            byte[] b = new byte[256 * 1024];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            out.flush();
        } finally {
            WorkshopStore.close(in);
            WorkshopStore.close(out);
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_BG) {
            if (res == RESULT_OK && data != null && data.getData() != null) {
                importBg(data.getData());
            }
            return;
        }
        super.onActivityResult(req, res, data);
        if (req != REQ_ZIP || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri u = data.getData();
        hub.setStatus("读取本地包…");
        new Thread(new Runnable() {
            public void run() {
                final File dir = packsDir();
                File part = new File(dir, "pack.zip.part");
                File dst = new File(dir, "pack.zip");

                // 先问系统这个 URI 声明多大，用来做空间预检 + 百分比
                long expect = 0;
                try {
                    android.database.Cursor cur = getContentResolver().query(u, null, null, null, null);
                    if (cur != null) {
                        try {
                            int ci = cur.getColumnIndex(android.provider.OpenableColumns.SIZE);
                            if (cur.moveToFirst() && ci >= 0 && !cur.isNull(ci)) expect = cur.getLong(ci);
                        } finally {
                            cur.close();
                        }
                    }
                } catch (Throwable ignore) {
                }
                long free = dir.getUsableSpace();
                PackRecover.note(AstraHubActivity.this, "本地包导入：选中 " + u
                        + " · 声明 " + mb(expect) + " · packs 可用 " + mb(free));
                if (expect > 0 && free < expect + 512L * 1024 * 1024) {
                    PackRecover.note(AstraHubActivity.this, "本地包导入：空间不足，未开始复制");
                    onStatus("空间不够：这个包 " + mb(expect) + "，packs 只剩 " + mb(free)
                            + " · 清点空间再试（或点右上「补救」）");
                    return;
                }

                long copied = 0;
                String why = "";
                boolean ok = false;
                java.io.InputStream in = null;
                java.io.OutputStream out = null;
                try {
                    in = getContentResolver().openInputStream(u);
                    if (in == null) throw new java.io.IOException("openInputStream 返回 null");
                    out = new java.io.FileOutputStream(part);
                    byte[] b = new byte[256 * 1024];
                    int n;
                    long mark = System.currentTimeMillis();
                    while ((n = in.read(b)) > 0) {
                        out.write(b, 0, n);
                        copied += n;
                        long now = System.currentTimeMillis();
                        if (now - mark > 1500) {
                            mark = now;
                            onStatus(expect > 0
                                    ? ("复制本地包 " + (copied * 100 / expect) + "% · "
                                       + mb(copied) + " / " + mb(expect))
                                    : ("复制本地包 · " + mb(copied)));
                        }
                    }
                    out.flush();
                    ok = copied > 0;
                    if (!ok) why = "源文件读到 0 字节（多半是网盘占位文件）";
                } catch (SecurityException e) {
                    why = "没权限读这个位置（" + e.getClass().getSimpleName() + "）";
                } catch (java.io.FileNotFoundException e) {
                    why = "找不到源文件，可能授权已失效 / 网盘未下载到本地";
                } catch (java.io.IOException e) {
                    why = "读取中断：" + e.getMessage();
                } catch (Throwable t) {
                    why = "复制失败：" + t.getClass().getSimpleName() + " " + t.getMessage();
                } finally {
                    WorkshopStore.close(in);
                    WorkshopStore.close(out);
                }
                PackRecover.note(AstraHubActivity.this, "本地包导入：复制结束 ok=" + ok
                        + " 已写 " + mb(copied) + (why.length() > 0 ? (" · 原因 " + why) : ""));

                if (!ok || part.length() < 1024 * 1024) {
                    part.delete();
                    if (why.length() == 0) why = "只复制到 " + mb(copied);
                    PackRecover.note(AstraHubActivity.this, "本地包导入：已清掉半截 .part");
                    onStatus("包没复制成功 · " + why + " · 点右上「补救」看备用方案");
                    return;
                }
                if (dst.exists()) dst.delete();
                if (!part.renameTo(dst)) {
                    part.delete();
                    onStatus("保存失败 · 点右上「补救」");
                    return;
                }
                onStatus("已落到 packs/pack.zip（" + (dst.length() / (1024 * 1024)) + " MB），开始导入…");
                ui.post(new Runnable() {
                    public void run() {
                        // 走旧界面同一条强导入链（内含 PackRecover / PackZipRepair）
                        if (!PackImporter.handle(AstraHubActivity.this)) {
                            onStatus("导入器没接管 · 去旧界面「导入·更新整合包」再试");
                        }
                    }
                });
                ui.postDelayed(new Runnable() {
                    public void run() {
                        try {
                            store.scanLocal();
                            loadPackInfo();
                        } catch (Throwable ignore) {
                        }
                    }
                }, 6000);
            }
        }, "hub-pack-put").start();
    }

    // ================================================================= 更新

    private void checkUpdate(final boolean silent) {
        String repo = store.repo();
        hub.setRepo(repo);
        hub.setUpdateState(silent ? "启动时自动检查…" : "检查中…", upVer, upLog, upFound, -1f, true);
        Updater.check(this, repo, new Updater.Cb() {
            public void onUpdate(final String version, final String changelog, final String url) {
                upUrl = url;
                upVer = version;
                upLog = changelog;
                upFound = true;
                ui.post(new Runnable() {
                    public void run() {
                        hub.setUpdateState("发现新版本 " + version + "，点「下载并安装」", version,
                                changelog, true, -1f, false);
                        if (!silent) hub.go(HubView.P_UP);
                        else toast("发现新版本 " + version + "（更新页可安装）");
                    }
                });
            }

            public void onIdle(final String msg) {
                upFound = false;
                ui.post(new Runnable() {
                    public void run() {
                        hub.setUpdateState(msg, upVer, upLog, false, -1f, false);
                        if (!silent) toast(msg);
                    }
                });
            }

            public void onProgress(float p, String phase) { }
        });
    }

    // ================================================================= 小工具

    private void toast(final String s) {
        ui.post(new Runnable() {
            public void run() {
                Toast.makeText(AstraHubActivity.this, s, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
