using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Reflection;
using System.Text;
using System.Threading;
using System.Windows.Forms;

namespace Zogos
{
    public class MainForm : Form
    {
        private PackContext _ctx;
        private Settings _st;
        private List<SortScheme> _schemes = new List<SortScheme>();
        private SortScheme _current;
        private int _page;
        private bool _busy;

        private ZNavRail _tabs;
        private ZWipe _wipe;
        private ZVideoWall _wall;
        private bool _p3Video;
        private ZVideoWall _wallCustom;   // 赞助版自定义视频背景的解码器（和内置片同一套 Media Foundation 引擎）
        private FastClock _pageAnim;

        // 内嵌抽屉：原来创意工坊 / 模组管理 / 资源获取都是独立窗口，弹来弹去太碎。
        // 现在统一塞进主窗口右侧抽屉里，TopLevel=false 的 Form 直接挂上来，逻辑一行没改。
        private Panel _drawer;
        private Label _drawerTitle;
        private ZButton _drawerClose;
        private Panel _drawerBody;
        private Form _drawerForm;
        private float _pageT = 1f;
        private TransparentPanel _body;
        private TransparentPanel _pgHome, _pgSort, _pgSet, _pgLog;

        // ---- 主页 ----
        private ZCard _leftCard;
        private P3Home _hub;
        private FastClock _animTimer;
        private LoadingOverlay _loading;
        private float _phase;
        private ZButton[] _topBtns = new ZButton[6];
        private ZIconBox _icon;
        private Label _lbPackName, _lbPackMeta;
        private ZCard _infoBox;
        private Label _lbInfoTitle;
        private Label[] _rowK = new Label[3];
        private Label[] _rowV = new Label[3];
        private ZButton _btnLaunch, _btnPickSort, _btnSortSet, _btnHomeImport, _btnSusu, _btnSwitchPack;
        private SusuWindow _susu;
        private ZGradientPanel _rightPanel;
        private WebBrowser _videoBg;
        private PictureBox _videoPic;
        private Image _videoGif;
        private Image _bgImage;
        private System.Windows.Forms.Timer _videoTimer;
        private Label _lbRightTitle;
        private bool _showBanner;
        private ZButton _btnSponsor;
        // 旧的社区按钮已移除
        private ToolTip _tip;
        private const string SponsorUrl = "https://www.ifdian.net/a/07210d00";
        private const string CommunityUrl = "https://docs.qq.com/sheet/DZkt5bFF3cHdaY1ZM?tab=BB08J2";
        private ZCard _banner;
        private Label _lbBanner;
        private Label[] _infoK = new Label[10];
        private Label[] _infoV = new Label[10];
        private Label _lbMiniTitle;
        private TextBox _txtMini;
        private ZButton[] _btnRight = new ZButton[5];

        // ---- 排序页 ----
        private ZCard _sortCard;
        private Label _lbSortTitle, _lbSortDesc, _lbSortHint;
        private Panel _sortList;
        private List<ZSchemeCard> _cards = new List<ZSchemeCard>();
        private ZButton _btnRescan, _btnOpenSortDir, _btnApply;

        // ---- 设置页 ----
        private ZCard _setCard;
        private Label[] _setK = new Label[4];
        private TextBox _tRoot, _tTarget, _tSortDir;
        private NumericUpDown _nKeep;
        private ZButton[] _setBrowse = new ZButton[3];
        private CheckBox[] _chk = new CheckBox[8];
        private ZButton _btnSave, _btnRestore, _btnOpenBackup, _btnRedetect, _btnBind, _btnReapply;
        private Label _lbSetStatus;
        private P3Set _p3set;   // 整页自绘的 P3 设置版式（旧的 _setCard 只当数据容器，不再显示）

        // ---- 日志页 ----
        private ZCard _logCard;
        private TextBox _txtLog;
        private Label _lbLogTitle, _lbLogPath;
        private ZButton[] _logBtn = new ZButton[6];

        // ---- 分享页 ----
        private TransparentPanel _pgShare;
        private ZCard _shareCard;
        private Label _lbShareTitle, _lbShareDesc;
        private TextBox _txtSpec;
        private ZButton _btnExport, _btnImport, _btnOpenOut, _btnCopySpec, _btnWorkshop;
        private string _lastExportZip = "";

        // ---- 资源页（整合包资源获取，嵌进来当第 6 个页面） ----
        private TransparentPanel _pgFeed;

        // ---- 外观页 ----
        private TransparentPanel _pgLook;

        // 运行监测：游戏启动后自动切过来看占用，崩了可导出诊断
        private TransparentPanel _pgPerf;
        private PerfPage _perfPage;
        private PerfSampler _perf;
        private ZCard _lookCard;
        private Label _lbLookTitle, _lbLookTheme, _lbLookBg, _lbLookHint;
        private ZButton[] _thBtns = new ZButton[4];
        private ZButton[] _bgBtns = new ZButton[4];
        private ZButton _btnVideo;
        private TrackBar _videoMask;
        private Label _lbVideoMask;
        private TrackBar _panelMask;
        private Label _lbPanelMask;
        private ZButton _btnRestart;

        private BackgroundWorker _worker;

        public MainForm(PackContext ctx, Settings st)
        {
            _ctx = ctx;
            _st = st;

            Text = Edition.Title;
            FormBorderStyle = FormBorderStyle.None;
            StartPosition = FormStartPosition.CenterScreen;
            ClientSize = new Size(1280, 768);
            MinimumSize = new Size(1180, 720);
            BackColor = Pal.PageBack;
            Font = Fonts.F(9f);
            DoubleBuffered = true;
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.ResizeRedraw | ControlStyles.SupportsTransparentBackColor, true);
            try { Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch { }

            BuildUi();
            CreateDrawer();
            _p3Video = (_st == null || _st.BgMode == 0);

            _loading = new LoadingOverlay();
            _loading.Bounds = ClientRectangle;
            Controls.Add(_loading);

            // 极简整合包：直接把 zip 拖进启动器
            AllowDrop = true;
            DragEnter += delegate(object s, DragEventArgs e)
            {
                if (e.Data != null && e.Data.GetDataPresent(DataFormats.FileDrop))
                {
                    string[] fs = e.Data.GetData(DataFormats.FileDrop) as string[];
                    if (fs != null && fs.Length > 0 && IsPackDrop(fs[0]))
                    { e.Effect = DragDropEffects.Copy; return; }
                }
                e.Effect = DragDropEffects.None;
            };
            DragDrop += delegate(object s, DragEventArgs e)
            {
                if (e.Data == null || !e.Data.GetDataPresent(DataFormats.FileDrop)) return;
                string[] fs = e.Data.GetData(DataFormats.FileDrop) as string[];
                if (fs == null || fs.Length == 0) return;
                HandleDroppedZip(fs[0]);
            };

            _animTimer = new FastClock(this, 16);
            // 16ms ≈ 60fps：导航选中动画与转场在这一条时间线上跑。
            // CyberHub 光环 / 右侧面板是重绘大户，降到每 3 帧一次（20fps）——
            // 人眼对"大面积光晕呼吸"的帧率远不敏感，但对"选中块滑动"极敏感。
            _animTimer.Tick += delegate(object s, EventArgs e)
            {
                _tick++;
                _phase += 0.015f;
                try
                {
                    // 只把相位喂给导航条：它自己的 16ms 时钟会按「脏区」局部刷新（扫光条 + 正在缓动的条目）。
                    // 这里以前每帧 _tabs.Invalidate() 整条全刷，把 60fps 全条重绘 + 后面二十多个字形的路径描边白跑一遍，
                    // 是「打开要等好久 / 界面一直卡」的元凶之一。
                    if (_tabs != null) _tabs.Phase = _phase;
                    if (_tick % 6 == 0)   // 10fps：光晕呼吸给这么高就够了
                    {
                        // SeeThrough 的右面板（主页那种全透明渐变板）根本不画 Phase 相关的东西，刷了也白刷
                        if (_rightPanel != null && !_rightPanel.SeeThrough)
                        {
                            _rightPanel.Phase = _phase;
                            _rightPanel.Invalidate();
                        }
                    }
                }
                catch { }
            };
            _animTimer.Start();
            FormClosed += delegate(object s, FormClosedEventArgs e) { try { _animTimer.Stop(); _animTimer.Dispose(); } catch { } try { if (_videoTimer != null) { _videoTimer.Stop(); _videoTimer.Dispose(); } } catch { } try { if (_pageAnim != null) { _pageAnim.Stop(); _pageAnim.Dispose(); } } catch { } try { if (_wallNext != null) _wallNext.Dispose(); } catch { } try { if (_wall != null) _wall.Dispose(); } catch { } };

            Log.Added += OnLogLine;
            Activated += delegate(object s, EventArgs e) { ForceSweep(); };
            Resize += delegate(object s, EventArgs e) { DoLayout(); if (_loading != null) _loading.Bounds = ClientRectangle; };
            Move += delegate(object s, EventArgs e) { if (_susu != null && _susu.Visible) _susu.PlaceNear(this); };
            Load += delegate(object s, EventArgs e) { DoLayout(); OnLoaded(); };
        }

        protected override void OnHandleCreated(EventArgs e)
        {
            Boot.Mark("handle-created");
            base.OnHandleCreated(e);
            Boot.Mark("handle-created-done");
        }

        private bool _bootPainted;

        protected override void OnPaintBackground(PaintEventArgs e)
        {
            bool bfirst = !_bootPainted;
            if (bfirst) Boot.Mark("paint-enter");
            long bt0 = Boot.Enabled ? System.Diagnostics.Stopwatch.GetTimestamp() : 0;
            try
            {
                Rectangle r = ClientRectangle;
                if (r.Width <= 0 || r.Height <= 0) return;
                Graphics g = e.Graphics;
                g.InterpolationMode = InterpolationMode.Low;
                g.PixelOffsetMode = PixelOffsetMode.HighSpeed;

                // 1) 底层：内置视频（整窗铺满）；没有视频时用 P3 斜切底 + 自定义图
                if (_p3Video && _wall != null && _wall.Ready)
                {
                    _wall.Draw(g, r, 1.04f, 255);
                }
                else if (_wallCustom != null && _wallCustom.Ready)
                {
                    _wallCustom.Draw(g, r, 1.04f, 255);
                }
                else
                {
                    using (LinearGradientBrush fb = new LinearGradientBrush(r, Color.FromArgb(8, 18, 38), Color.FromArgb(2, 6, 14), 90f))
                        g.FillRectangle(fb, r);
                    if (_bgImage != null) DrawCoverImage(g, _bgImage, r, 1.0f);
                    if (_videoGif != null) DrawCoverImage(g, _videoGif, r, 1.0f);
                    if (_bgImage != null || _videoGif != null)
                    {
                        int mask = 38;
                        if (_st != null) mask = Math.Max(0, Math.Min(100, _st.VideoOverlayOpacity));
                        using (SolidBrush ov = new SolidBrush(Color.FromArgb((int)(mask * 2.55f), 4, 7, 16)))
                            g.FillRectangle(ov, r);
                    }
                }

                // 2) 斜切遮罩 + 速度线 + 网点：预渲染成一张位图，每帧只 blit（60fps 的关键）
                EnsureDeco(r);
                if (_deco != null) g.DrawImageUnscaled(_deco, 0, 0);
                if (bfirst) { _bootPainted = true; Boot.Mark("paint-bg-done"); }

                if (bt0 != 0)
                {
                    _paintMs += (System.Diagnostics.Stopwatch.GetTimestamp() - bt0) * 1000.0
                        / System.Diagnostics.Stopwatch.Frequency;
                    _paintN++;
                    if (_paintN == 20)
                    {
                        Boot.Mark("paint-20-frames");
                        Log.Info("启动前 20 帧背景绘制均 " + (_paintMs / _paintN).ToString("0.0") + " ms/帧");
                    }
                }

                // 3) 只有刀棱跟随呼吸，实时画（3 条线，几乎零成本）
                // PaintP3Blades(g, r);  // 旧刀棱已随圆环一起淘汰

                // 帧率探针：设了 ZOGOS_FPS=1 就把实际帧率写进日志（默认零开销）
                if (_fpsProbe)
                {
                    _fpsFrames++;
                    if (_fpsClock.ElapsedMilliseconds >= 2000)
                    {
                        double f = _fpsFrames * 1000.0 / _fpsClock.ElapsedMilliseconds;
                        Log.Info("UI 帧率≈" + f.ToString("0.0") + " fps（背景重绘）");
                        _fpsFrames = 0;
                        _fpsClock.Restart();
                    }
                }
            }
            catch { base.OnPaintBackground(e); }
        }

        private Bitmap _deco;
        private Size _decoSize;
        private int _tick;
        private int _wallFrames;
        private double _paintMs;
        private int _paintN;
        private readonly bool _fpsProbe = Environment.GetEnvironmentVariable("ZOGOS_FPS") == "1";
        private double _sliceMs;
        private double _navMs, _bodyMs;
        private int _sliceN;
        private readonly System.Diagnostics.Stopwatch _sliceClock = System.Diagnostics.Stopwatch.StartNew();

        private void ProbeSlice(double nav, double body)
        {
            _navMs += nav; _bodyMs += body;
            _sliceMs += nav + body;
            _sliceN++;
            if (_sliceClock.ElapsedMilliseconds >= 2000)
            {
                Log.Info("视频切片合成 均 " + (_sliceN > 0 ? (_sliceMs / _sliceN).ToString("0.0") : "-") + "ms × " + _sliceN + " 次/2s"
                    + "（导航 " + (_sliceN > 0 ? (_navMs / _sliceN).ToString("0.0") : "-") + "ms / 主体 " + (_sliceN > 0 ? (_bodyMs / _sliceN).ToString("0.0") : "-") + "ms）");
                _sliceMs = 0; _navMs = 0; _bodyMs = 0; _sliceN = 0; _sliceClock.Restart();
            }
        }
        private int _fpsFrames;
        private readonly Stopwatch _fpsClock = Stopwatch.StartNew();

        private void EnsureDeco(Rectangle r)
        {
            if (_deco != null && _decoSize.Width == r.Width && _decoSize.Height == r.Height && !_decoDirty) return;
            _decoDirty = false;
            Size sz = new Size(Math.Max(1, r.Width), Math.Max(1, r.Height));
            try
            {
                if (_deco == null || _decoSize != sz)
                {
                    if (_deco != null) { _deco.Dispose(); _deco = null; }
                    _deco = new Bitmap(sz.Width, sz.Height, System.Drawing.Imaging.PixelFormat.Format32bppPArgb);
                    _decoSize = sz;
                }
                using (Graphics g2 = Graphics.FromImage(_deco))
                {
                    // 全窗不再压任何遮罩：视频原样露出来，按键自己带白板保证可读性
                    g2.Clear(Color.Transparent);
                    g2.SmoothingMode = SmoothingMode.AntiAlias;
                }
            }
            catch { }
        }

        private bool _decoDirty = true;
        private Bitmap _navSlice;
        private Bitmap _bodySlice;
        private int _videoFrame;

        /// <summary>右侧主体区那条：整窗背景裁掉导航宽度后合成，给 _body 和每个页面直接贴。</summary>
        private void RenderBodySlice()
        {
            if (_body == null || _tabs == null) return;
            int bw = _body.Width, bh = _body.Height;
            int fw = ClientSize.Width, fh = ClientSize.Height;
            int navW = _tabs.Width;
            if (bw <= 4 || bh <= 4 || fw <= 4) return;
            try
            {
                EnsureDeco(ClientRectangle);
                if (_bodySlice == null || _bodySlice.Width != bw || _bodySlice.Height != bh)
                {
                    if (_bodySlice != null) { _bodySlice.Dispose(); _bodySlice = null; }
                    _bodySlice = new Bitmap(bw, bh, System.Drawing.Imaging.PixelFormat.Format32bppPArgb);
                }
                using (Graphics g = Graphics.FromImage(_bodySlice))
                {
                    g.InterpolationMode = InterpolationMode.Low;
                    g.PixelOffsetMode = PixelOffsetMode.HighSpeed;

                    Bitmap bmp = CurrentVideoFrame();
                    bool wipe = _wipeOn && _wipeOld != null
                        && _wipeOld.Width == fw && _wipeOld.Height == fh;
                    if (wipe)
                    {
                        // 旧帧铺底，新帧裁在擦除线左侧，刀口画一条主色亮边
                        g.InterpolationMode = InterpolationMode.NearestNeighbor;
                        g.DrawImage(_wipeOld, new Rectangle(0, 0, bw, bh),
                            new Rectangle(navW, 0, bw, bh), GraphicsUnit.Pixel);
                        g.InterpolationMode = InterpolationMode.Low;
                        if (bmp != null && bmp.Width == fw && bmp.Height == fh)
                            DrawWipeReveal(g, bmp, navW, bw, bh);
                    }
                    else if (bmp != null)
                    {
                        if (bmp.Width == fw && bmp.Height == fh)
                        {
                            // 预裁到窗口尺寸的帧：1:1 取块，走 GDI+ 快路径
                            g.InterpolationMode = InterpolationMode.NearestNeighbor;
                            g.DrawImage(bmp, new Rectangle(0, 0, bw, bh),
                                new Rectangle(navW, 0, bw, bh), GraphicsUnit.Pixel);
                            g.InterpolationMode = InterpolationMode.Low;
                        }
                        else if (bmp.Width >= fw && bmp.Height >= fh && (bmp.Width == fw || bmp.Height == fh))
                        {
                            // 自定义视频：解码尺寸盖满窗口（一条边恰好相等），1:1 居中裁剪即可，免去缩放，几十毫秒降到几毫秒
                            int ox3 = (bmp.Width - fw) / 2, oy3 = (bmp.Height - fh) / 2;
                            g.InterpolationMode = InterpolationMode.NearestNeighbor;
                            g.DrawImage(bmp, new Rectangle(0, 0, bw, bh),
                                new Rectangle(navW + ox3, oy3, bw, bh), GraphicsUnit.Pixel);
                            g.InterpolationMode = InterpolationMode.Low;
                        }
                        else
                        {
                            float sc = Math.Max((float)fw / bmp.Width, (float)fh / bmp.Height) * 1.04f;
                            float dw = bmp.Width * sc, dh = bmp.Height * sc;
                            float dx = (fw - dw) / 2f, dy = (fh - dh) / 2f;
                            float sx = (navW - dx) / sc, sy = (0 - dy) / sc;
                            float sw = bw / sc, sh = fh / sc;
                            sx = Math.Max(0, Math.Min(bmp.Width - 1, sx));
                            sy = Math.Max(0, Math.Min(bmp.Height - 1, sy));
                            sw = Math.Max(1, Math.Min(bmp.Width - sx, sw));
                            sh = Math.Max(1, Math.Min(bmp.Height - sy, sh));
                            g.DrawImage(bmp, new Rectangle(0, 0, bw, bh),
                                new RectangleF(sx, sy, sw, sh), GraphicsUnit.Pixel);
                        }
                    }
                    else
                    {
                        Image still = StillBgImage();
                        if (still != null && still.Width > 0 && still.Height > 0)
                        {
                            // 自定义图片 / 默认背景图 / GIF：按整窗 cover 算法裁到主体区（-navW 偏移）
                            float sc2 = Math.Max((float)fw / still.Width, (float)fh / still.Height);
                            int dw2 = Math.Max(1, (int)Math.Round(still.Width * sc2)), dh2 = Math.Max(1, (int)Math.Round(still.Height * sc2));
                            int ox2 = (fw - dw2) / 2, oy2 = (fh - dh2) / 2;
                            InterpolationMode im2 = g.InterpolationMode;
                            g.InterpolationMode = InterpolationMode.HighQualityBilinear;
                            g.DrawImage(still, new Rectangle(ox2 - navW, oy2, dw2, dh2));
                            g.InterpolationMode = im2;
                        }
                        else
                        {
                            using (LinearGradientBrush b = new LinearGradientBrush(new Rectangle(0, 0, fw, fh),
                                Color.FromArgb(10, 52, 108), Color.FromArgb(2, 8, 18), 20f))
                                g.FillRectangle(b, 0, 0, bw, bh);
                        }
                    }

                    // 视频压暗层：亮色背景片（天青那支接近全白）直接铺会把标题和右侧菜单吃掉。
                    // 全局轻压 + 上/下/右三段渐晕。渐晕用预生成的一维 alpha 条拉伸，
                    // 不能用 LinearGradientBrush —— 它在填充矩形起始处会漏 1px 深色接缝（用户看到的"神秘的线"）。
                    if (wipe || bmp != null || StillBgImage() != null)
                    {
                        int dim = 16;
                        if (_st != null) dim = Math.Max(6, Math.Min(60, _st.VideoOverlayOpacity / 2));
                        using (SolidBrush ov = new SolidBrush(Color.FromArgb(dim, 4, 7, 16)))
                            g.FillRectangle(ov, 0, 0, bw, bh);

                        int topH = Math.Min(bh / 3, 130);
                        int botH = Math.Min(bh / 3, 150);
                        int rightW = Math.Min(bw / 2, 340);
                        EnsureVignette(topH, botH, rightW);
                        InterpolationMode im = g.InterpolationMode;
                        g.InterpolationMode = InterpolationMode.NearestNeighbor;
                        g.PixelOffsetMode = PixelOffsetMode.Half;
                        if (_vigTop != null && topH > 2)
                            g.DrawImage(_vigTop, new Rectangle(0, 0, bw, topH));
                        if (_vigBot != null && botH > 2)
                            g.DrawImage(_vigBot, new Rectangle(0, bh - botH, bw, botH));
                        if (_vigRight != null && rightW > 2)
                            g.DrawImage(_vigRight, new Rectangle(bw - rightW, 0, rightW, bh));
                        g.PixelOffsetMode = PixelOffsetMode.HighSpeed;
                        g.InterpolationMode = im;
                    }

                    // 斜切遮罩 + 网点（从整窗装饰层裁过来）
                    if (_deco != null && _deco.Width > navW)
                    {
                        Rectangle src = new Rectangle(navW, 0,
                            Math.Min(bw, _deco.Width - navW), Math.Min(bh, _deco.Height));
                        g.DrawImage(_deco, new Rectangle(0, 0, src.Width, src.Height), src, GraphicsUnit.Pixel);
                    }

                    // 刀棱（画在整窗坐标系里，平移过来）
                    GraphicsState gs = g.Save();
                    g.TranslateTransform(-navW, 0);
                    PaintP3Blades(g, new Rectangle(0, 0, fw, fh));
                    g.Restore(gs);
                }

                _body.Backdrop = _bodySlice;
                _body.BackColor = Pal.PageBack;
                AttachBackdrop(_pgHome); AttachBackdrop(_pgSort); AttachBackdrop(_pgSet);
                AttachBackdrop(_pgLog); AttachBackdrop(_pgShare); AttachBackdrop(_pgFeed); AttachBackdrop(_pgLook);
                InvalidateBodyEdges();            }
            catch { }
        }

        private Bitmap _vigTop, _vigBot, _vigRight;
        private int _vigTopH = -1, _vigBotH = -1, _vigRightW = -1;

        /// <summary>一维 alpha 渐变条：拉伸后当渐晕用，边缘绝对干净（不会像 GradientBrush 那样漏接缝）。</summary>
        private static Bitmap MakeRamp(int len, bool vertical, int a0, int a1)
        {
            len = Math.Max(1, len);
            Bitmap b = vertical
                ? new Bitmap(1, len, System.Drawing.Imaging.PixelFormat.Format32bppArgb)
                : new Bitmap(len, 1, System.Drawing.Imaging.PixelFormat.Format32bppArgb);
            for (int i = 0; i < len; i++)
            {
                double f = len <= 1 ? 1.0 : i / (double)(len - 1);
                int a = (int)Math.Round(a0 + (a1 - a0) * f);
                if (a < 0) a = 0; else if (a > 255) a = 255;
                Color c = Color.FromArgb(a, 3, 6, 14);
                if (vertical) b.SetPixel(0, i, c); else b.SetPixel(i, 0, c);
            }
            return b;
        }

        private void EnsureVignette(int topH, int botH, int rightW)
        {
            if (topH != _vigTopH)
            {
                if (_vigTop != null) _vigTop.Dispose();
                _vigTop = MakeRamp(topH, true, 150, 0);
                _vigTopH = topH;
            }
            if (botH != _vigBotH)
            {
                if (_vigBot != null) _vigBot.Dispose();
                _vigBot = MakeRamp(botH, true, 0, 160);
                _vigBotH = botH;
            }
            if (rightW != _vigRightW)
            {
                if (_vigRight != null) _vigRight.Dispose();
                _vigRight = MakeRamp(rightW, false, 0, 120);
                _vigRightW = rightW;
            }
        }

        /// <summary>
        /// 转场擦除：把新帧按"斜切刀片"从左侧顶进来（刀口向右扫），
        /// 刀口压一条主色宽光 + 白芯，扫过的区域就是新配色。
        /// offX 是这张切片对应的窗口 x 原点，w/h 是切片尺寸。
        /// </summary>
        private void DrawWipeReveal(Graphics g, Bitmap frame, int offX, int w, int h)
        {
            float lx = _wipeX - offX;                 // 刀口在本切片里的 x
            if (lx <= -6f) return;                     // 还没扫到这一块
            if (lx >= w + 6f)
            {
                // 已经扫过整块：整张换成新帧（不能只画旧帧，否则扫完到收尾那一段会闪回旧画面）
                g.InterpolationMode = InterpolationMode.NearestNeighbor;
                g.DrawImage(frame, new Rectangle(0, 0, w, h),
                    new Rectangle(offX, 0, w, h), GraphicsUnit.Pixel);
                g.InterpolationMode = InterpolationMode.Low;
                return;
            }
            if (lx < w + 6f)
            {
                float slant = h * 0.11f;               // 上宽下窄，约 6° 斜切
                GraphicsState gs = g.Save();
                using (GraphicsPath p = new GraphicsPath())
                {
                    p.AddPolygon(new PointF[]
                    {
                        new PointF(-24, -24), new PointF(lx + 4, -24),
                        new PointF(lx + 4 - slant, h + 24), new PointF(-24, h + 24)
                    });
                    g.SetClip(p, System.Drawing.Drawing2D.CombineMode.Replace);
                    g.InterpolationMode = InterpolationMode.NearestNeighbor;
                    g.DrawImage(frame, new Rectangle(0, 0, w, h),
                        new Rectangle(offX, 0, w, h), GraphicsUnit.Pixel);
                    g.InterpolationMode = InterpolationMode.Low;
                }
                g.Restore(gs);
            }

            // 刀口亮边：宽光晕 + 主色 + 白芯，抗锯齿画，三条叠出"刀锋"的厚度
            SmoothingMode sm = g.SmoothingMode;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            float slant2 = h * 0.11f;
            PointF a = new PointF(lx, -20f), b = new PointF(lx - slant2, h + 20f);
            using (Pen glow = new Pen(P3.A(P3.Brand, 60), 34f)) { glow.LineJoin = LineJoin.Round; g.DrawLine(glow, a, b); }
            using (Pen mid = new Pen(P3.A(P3.Brand, 205), 7f)) g.DrawLine(mid, a, b);
            using (Pen core = new Pen(Color.FromArgb(235, 255, 255, 255), 2f)) g.DrawLine(core, a, b);
            g.SmoothingMode = sm;
        }

        private void AttachBackdrop(Panel p)
        {
            TransparentPanel tp = p as TransparentPanel;
            if (tp == null) return;
            tp.Backdrop = _bodySlice;
            tp.BackColor = Pal.PageBack;
            tp.Invalidate();
        }

        /// <summary>
        /// 视频换帧时只让"卡片之外露出视频的那几圈边"重画。
        /// 整块 _body 作废会连带把页面里几十个控件全刷一遍 —— 12fps 就能吃掉 30% CPU。
        /// </summary>
        private void InvalidateBodyEdges()
        {
            try
            {
                Control page = CurrentPage();
                Rectangle cr = Rectangle.Empty;
                bool any = false;
                if (page != null)
                {
                    for (int i = 0; i < page.Controls.Count; i++)
                    {
                        ZCard z = page.Controls[i] as ZCard;
                        if (z == null || !z.Visible) continue;
                        if (!any) { cr = z.Bounds; any = true; }
                        else cr = Rectangle.Union(cr, z.Bounds);
                    }
                }
                Rectangle body = new Rectangle(0, 0, _body.Width, _body.Height);
                if (!any) { _body.Invalidate(); return; }
                _body.Invalidate(new Rectangle(0, 0, body.Width, Math.Max(0, cr.Top)));
                _body.Invalidate(new Rectangle(0, cr.Bottom, body.Width, Math.Max(0, body.Height - cr.Bottom)));
                _body.Invalidate(new Rectangle(0, cr.Top, Math.Max(0, cr.Left), cr.Height));
                _body.Invalidate(new Rectangle(cr.Right, cr.Top, Math.Max(0, body.Width - cr.Right), cr.Height));
            }
            catch { _body.Invalidate(); }
        }

        /// <summary>把整窗背景里"左侧导航那一条"裁出来合成成一张小图给导航控件贴。</summary>
        private void RenderNavSlice()
        {
            if (_tabs == null) return;
            int nw = _tabs.Width, nh = _tabs.Height;
            int fw = ClientSize.Width, fh = ClientSize.Height;
            if (nw <= 4 || nh <= 4 || fw <= 4 || fh <= 4) return;
            try
            {
                if (_navSlice == null || _navSlice.Width != nw || _navSlice.Height != nh)
                {
                    if (_navSlice != null) { _navSlice.Dispose(); _navSlice = null; }
                    _navSlice = new Bitmap(nw, nh, System.Drawing.Imaging.PixelFormat.Format32bppPArgb);
                }
                using (Graphics g = Graphics.FromImage(_navSlice))
                {
                    g.InterpolationMode = InterpolationMode.Low;
                    g.PixelOffsetMode = PixelOffsetMode.HighSpeed;

                    Bitmap bmp = CurrentVideoFrame();
                    bool wipe = _wipeOn && _wipeOld != null
                        && _wipeOld.Width == fw && _wipeOld.Height == fh;
                    if (wipe)
                    {
                        g.InterpolationMode = InterpolationMode.NearestNeighbor;
                        g.DrawImage(_wipeOld, new Rectangle(0, 0, nw, nh),
                            new Rectangle(0, 0, nw, nh), GraphicsUnit.Pixel);
                        g.InterpolationMode = InterpolationMode.Low;
                        if (bmp != null && bmp.Width == fw && bmp.Height == fh)
                            DrawWipeReveal(g, bmp, 0, nw, nh);
                    }
                    else if (bmp != null)
                    {
                        if (bmp.Width == fw && bmp.Height == fh)
                        {
                            g.InterpolationMode = InterpolationMode.NearestNeighbor;
                            g.DrawImage(bmp, new Rectangle(0, 0, nw, nh),
                                new Rectangle(0, 0, nw, nh), GraphicsUnit.Pixel);
                            g.InterpolationMode = InterpolationMode.Low;
                        }
                        else if (bmp.Width >= fw && bmp.Height >= fh && (bmp.Width == fw || bmp.Height == fh))
                        {
                            int ox3 = (bmp.Width - fw) / 2, oy3 = (bmp.Height - fh) / 2;
                            g.InterpolationMode = InterpolationMode.NearestNeighbor;
                            g.DrawImage(bmp, new Rectangle(0, 0, nw, nh),
                                new Rectangle(ox3, oy3, nw, nh), GraphicsUnit.Pixel);
                            g.InterpolationMode = InterpolationMode.Low;
                        }
                        else
                        {
                            // 和整窗 cover 算法一致，只取左侧 nw 宽的那一块（按源图裁，避免整图缩放）
                            float sc = Math.Max((float)fw / bmp.Width, (float)fh / bmp.Height) * 1.04f;
                            float dw = bmp.Width * sc, dh = bmp.Height * sc;
                            float dx = (fw - dw) / 2f, dy = (fh - dh) / 2f;
                            float sx = (0 - dx) / sc, sy = (0 - dy) / sc;
                            float sw = nw / sc, sh = fh / sc;
                            sx = Math.Max(0, Math.Min(bmp.Width - 1, sx));
                            sy = Math.Max(0, Math.Min(bmp.Height - 1, sy));
                            sw = Math.Max(1, Math.Min(bmp.Width - sx, sw));
                            sh = Math.Max(1, Math.Min(bmp.Height - sy, sh));
                            g.DrawImage(bmp, new Rectangle(0, 0, nw, nh),
                                new RectangleF(sx, sy, sw, sh), GraphicsUnit.Pixel);
                        }
                    }
                    else
                    {
                        Image still = StillBgImage();
                        if (still != null && still.Width > 0 && still.Height > 0)
                        {
                            float sc2 = Math.Max((float)fw / still.Width, (float)fh / still.Height);
                            int dw2 = Math.Max(1, (int)Math.Round(still.Width * sc2)), dh2 = Math.Max(1, (int)Math.Round(still.Height * sc2));
                            int ox2 = (fw - dw2) / 2, oy2 = (fh - dh2) / 2;
                            InterpolationMode im2 = g.InterpolationMode;
                            g.InterpolationMode = InterpolationMode.HighQualityBilinear;
                            g.DrawImage(still, new Rectangle(ox2, oy2, dw2, dh2));
                            g.InterpolationMode = im2;
                        }
                        else
                        {
                            using (LinearGradientBrush b = new LinearGradientBrush(new Rectangle(0, 0, fw, fh),
                                Color.FromArgb(5, 20, 44), Color.FromArgb(2, 8, 18), 20f))
                                g.FillRectangle(b, 0, 0, nw, nh);
                        }
                    }
                    using (LinearGradientBrush b = new LinearGradientBrush(new Rectangle(0, 0, fw, fh),
                        Color.FromArgb(214, 3, 12, 28), Color.FromArgb(178, 5, 24, 52), 5f))
                        g.FillRectangle(b, 0, 0, nw, nh);
                }
                _tabs.Backdrop = _navSlice;
                _tabs.Invalidate();
            }
            catch { }
        }

        /// <summary>斜切分界：左侧（导航区）压半透明钴蓝，右侧保留视频亮度。</summary>
        private void PaintP3Split(Graphics g, Rectangle r)
        {
            int topX = (int)(r.Width * 0.212f);
            int botX = (int)(r.Width * 0.268f);

            // 左：遮罩（越靠左越实，保证导航文字可读，但仍能看见视频在动）
            Point[] left = new Point[] {
                new Point(r.Left, r.Top), new Point(r.Left + topX, r.Top),
                new Point(r.Left + botX, r.Bottom), new Point(r.Left, r.Bottom) };
            using (LinearGradientBrush lb = new LinearGradientBrush(r,
                Color.FromArgb(214, 3, 12, 28), Color.FromArgb(176, 5, 24, 52), 5f))
                g.FillPolygon(lb, left);

            // 右：只压一层很薄的暗部渐晕，视频主体保持明亮
            Point[] right = new Point[] {
                new Point(r.Left + topX, r.Top), new Point(r.Right, r.Top),
                new Point(r.Right, r.Bottom), new Point(r.Left + botX, r.Bottom) };
            using (LinearGradientBrush rb = new LinearGradientBrush(r,
                Color.FromArgb(96, 3, 14, 34), Color.FromArgb(58, 2, 8, 20), 25f))
                g.FillPolygon(rb, right);
            using (LinearGradientBrush rg = new LinearGradientBrush(new Rectangle(r.Left + topX, r.Top, Math.Max(2, r.Right - topX), r.Height),
                Color.FromArgb(120, 3, 10, 24), Color.FromArgb(0, 3, 10, 24), 90f))
                g.FillPolygon(rg, right);
        }

        /// <summary>交界处的红白刀棱（带轻微呼吸）。</summary>
        private void PaintP3Blades(Graphics g, Rectangle r)
        {
            int topX = (int)(r.Width * 0.212f);
            int botX = (int)(r.Width * 0.268f);
            float a = 0.72f + 0.28f * (float)Math.Sin(_phase * 1.1f);
            using (Pen p = new Pen(P3.A(P3.Cyan, (int)(150 * a)), 2f))
                g.DrawLine(p, r.Left + topX, r.Top, r.Left + botX, r.Bottom);
            using (Pen p = new Pen(P3.A(P3.Brand, (int)(235 * a)), 6f))
                g.DrawLine(p, r.Left + topX + 6, r.Top, r.Left + botX + 6, r.Bottom);
            using (Pen p = new Pen(P3.A(P3.Paper, 210), 2f))
                g.DrawLine(p, r.Left + topX + 13, r.Top, r.Left + botX + 13, r.Bottom);
        }

        // 四套配色各配一支背景片：0 水蓝=芙宁娜动态壁纸，其余三支由用户素材编码而来
        private static readonly string[] BgResNames =
        {
            "Zogos.BGVideo.mp4", "Zogos.BGVideo.Pink.mp4", "Zogos.BGVideo.Cyan.mp4", "Zogos.BGVideo.Amber.mp4"
        };
        private static readonly string[] BgFileNames =
        {
            "bg.mp4", "bg_pink.mp4", "bg_cyan.mp4", "bg_amber.mp4"
        };

        /// <summary>把指定配色的内嵌视频落到缓存目录并返回路径（内嵌体积变了就重写）。</summary>
        private string MaterializeBg(int idx)
        {
            if (idx < 0 || idx >= BgResNames.Length) idx = 0;
            string path = Path.Combine(ZVideoWall.CacheRoot, BgFileNames[idx]);
            try
            {
                Assembly asm = Assembly.GetExecutingAssembly();
                using (Stream s = asm.GetManifestResourceStream(BgResNames[idx]))
                {
                    if (s == null) return null;
                    long need = s.Length;
                    if (File.Exists(path) && new FileInfo(path).Length == need) return path;
                    using (FileStream fs = new FileStream(path, FileMode.Create, FileAccess.Write))
                    {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = s.Read(buf, 0, buf.Length)) > 0) fs.Write(buf, 0, n);
                    }
                }
            }
            catch (Exception ex) { Log.Warn(L.T("背景视频落地失败：") + ex.Message); return null; }
            return path;
        }

        /// <summary>换配色时换背景片：只在"内置视频背景"模式下动，自定义背景不动。</summary>
        private void SwitchThemeVideo(int idx)
        {
            if (_wall == null || !_p3Video || _st.BgMode != 0) return;
            string p = MaterializeBg(idx);
            if (p == null) return;
            try { _wall.SetSource(p); } catch { }
        }

        /// <summary>把内嵌的背景视频落到缓存目录，交给 ZVideoWall 实时解码播放。</summary>
        private void StartVideoWall()
        {
            if (!_p3Video || _wall != null) return;
            string mp4 = MaterializeBg(_st.ThemeIndex);
            if (mp4 == null) { _p3Video = false; return; }
            try
            {
                // 旧版是「抽帧成 JPEG 缓存」播放的，那套 cover 目录现在没用了，顺手清掉省几十 MB
                string cover = Path.Combine(ZVideoWall.CacheRoot, "cover");
                if (Directory.Exists(cover)) Directory.Delete(cover, true);
            }
            catch { }

            _wall = new ZVideoWall(mp4, Path.Combine(ZVideoWall.CacheRoot, "cover"));
            _wall.SetFrameSize(ClientSize.Width, ClientSize.Height);
            _wall.Host = this;
            _wall.Advanced += WallAdvanced;
            // 解码器晚一点起（2 秒）：让首屏（静态层、导航、主页白板、模组索引）先画完并响应用户，
            // 再让 24fps 的解码 + 切片合成进场 —— 启动期它们抢同一个 UI 线程时，实测首屏会被拖到十几秒才肯响应
            System.Windows.Forms.Timer st = new System.Windows.Forms.Timer();
            st.Interval = 800;
            st.Tick += delegate(object s2, EventArgs e2)
            {
                st.Stop(); st.Dispose();
                try { if (_wall != null) { _wall.Start(); ForceSweep(); } } catch { }
            };
            st.Start();
        }

        /// <summary>静态背景源（自定义图 / 默认背景图 / GIF 兼容动画）；没有就 null。</summary>
        private Image StillBgImage()
        {
            if (_videoGif != null) return _videoGif;
            return _bgImage;
        }

        /// <summary>当前视频帧来源：内置配色片 或 赞助版自定义视频，哪个在放用哪个。</summary>
        private Bitmap CurrentVideoFrame()
        {
            try
            {
                if (_p3Video && _wall != null && _wall.Ready) return _wall.Current;
                if (_wallCustom != null && _wallCustom.Ready) return _wallCustom.Current;
            }
            catch { }
            return null;
        }

        /// <summary>停掉内置配色片解码器（切到自定义图片 / 自定义视频时别白烧 CPU）。</summary>
        private void StopBuiltinWall()
        {
            if (_wall != null)
            {
                try { _wall.Advanced -= WallAdvanced; } catch { }
                try { _wall.Dispose(); } catch { }
                _wall = null;
            }
            try { if (_wallNext != null) { _wallNext.Dispose(); _wallNext = null; } } catch { }
            _wallSynced = false;
        }

        private void StopCustomWall()
        {
            if (_wallCustom != null)
            {
                try { _wallCustom.Advanced -= WallAdvanced; } catch { }
                try { _wallCustom.Dispose(); } catch { }
                _wallCustom = null;
            }
        }

        /// <summary>启动赞助版自定义视频背景：ZVideoWall 用内置 Media Foundation 解码，原分辨率原帧率。</summary>
        private void StartCustomWall(string videoPath)
        {
            StopCustomWall();
            try
            {
                ZVideoWall w = new ZVideoWall(videoPath, Path.Combine(ZVideoWall.CacheRoot, "cover"));
                w.Host = this;
                // 自定义视频可能很大（4K60），按窗口尺寸等比降采样解码 + 限 30fps，避免把 CPU 吃满
                w.SetFitSize(Math.Max(640, ClientSize.Width), Math.Max(400, ClientSize.Height));
                w.MaxFps = 30;
                w.Advanced += WallAdvanced;
                w.Start();
                _wallCustom = w;
                Log.Info(L.T("自定义视频背景已启用内置解码器：") + videoPath);
            }
            catch (Exception ex) { Log.Warn(L.T("自定义视频背景启动失败：") + ex.Message); _wallCustom = null; }
        }

        /// <summary>立刻按当前背景源（图片 / 帧）重画导航与主体切片，不等视频墙推进。</summary>
        private void RefreshBackdropNow()
        {
            try
            {
                if (!IsHandleCreated || IsDisposed) return;
                RenderNavSlice();
                RenderBodySlice();
            }
            catch { }
        }

        /// <summary>视频墙推进一帧：重合成导航切片和主体切片。</summary>
        private void WallAdvanced(object s, EventArgs e)
        {
            try
            {
                if (!IsHandleCreated || IsDisposed) return;
                // 窗口不在前台（用户在干别的）：背景也看不见，停止切片合成，省 CPU
                if (!IsForeground()) return;
                _wallFrames++;
                if (_wallFrames <= 3 || _wallFrames == 10 || _wallFrames == 30) Boot.Mark("wall-frame-" + _wallFrames);

                // 合成是主线程上的活：整窗两片位图，一次 20~30ms。
                // 视频是 30fps，若每帧都合成，主线程会被塞满（实测启动期连续卡 1~2 秒）。
                // 所以按「最小合成间隔」节流：启动后前 2 秒更宽松，让首屏先立起来；
                // 之后 40ms（25fps）——背景是视频，从半透明遮罩里透出来，25fps 看不出顿。
                int now = Environment.TickCount;
                int minGap = Boot.ElapsedMs < 2500 ? 60 : 30;
                if (_wallSynced && now - _lastSweep < minGap) return;
                if (WindowState == FormWindowState.Minimized) return;
                _lastSweep = now;
                _wallSynced = true;

                long t0 = _fpsProbe ? System.Diagnostics.Stopwatch.GetTimestamp() : 0;
                RenderNavSlice();    // 导航条跟着换帧，但它是不透明控件，只重画自己
                long t1 = _fpsProbe ? System.Diagnostics.Stopwatch.GetTimestamp() : 0;
                // 主体区和导航同步换帧：主体占画面八成，之前降到 12fps 会看出明显顿挫
                RenderBodySlice();
                if (_fpsProbe && t0 != 0)
                {
                    long t2 = System.Diagnostics.Stopwatch.GetTimestamp();
                    double nav = (t1 - t0) * 1000.0 / System.Diagnostics.Stopwatch.Frequency;
                    double body = (t2 - t1) * 1000.0 / System.Diagnostics.Stopwatch.Frequency;
                    ProbeSlice(nav, body);
                }
            }
            catch { }
        }

        private int _lastSweep;
        private bool _wallSynced;

        [System.Runtime.InteropServices.DllImport("user32.dll")]
        private static extern IntPtr GetForegroundWindow();

        /// <summary>当前窗口是不是前台窗口（不在前台时背景视频的切片合成直接停掉）。</summary>
        private bool IsForeground()
        {
            try
            {
                IntPtr fg = GetForegroundWindow();
                if (fg == Handle) return true;
                // 新手引导浮层/其它自绘浮窗在前台时，主窗背景视频照常合成
                if (_tour != null && !_tour.IsDisposed && fg == _tour.Handle) return true;
                return false;
            }
            catch { return true; }
        }

        /// <summary>需要立刻刷新背景（切页、开抽屉、改尺寸）时清掉节流门闩。</summary>
        private void ForceSweep()
        {
            _wallSynced = false;
        }

        /// <summary>
        /// 换配色前先把新片解码器拉起来（另一路 ffmpeg），等它出了第一帧再让擦除线起步。
        /// 之前是"先杀掉旧解码器再重启"，新片第一帧要等半秒多，转场里看到的还是旧画面，
        /// 看起来就像没做转场。
        /// </summary>
        private void PrewarmThemeVideo(int idx)
        {
            if (_wallNext != null) { try { _wallNext.Dispose(); } catch { } _wallNext = null; }
            if (!_p3Video || _st == null || _st.BgMode != 0) return;
            string p = MaterializeBg(idx);
            if (p == null) return;
            try
            {
                ZVideoWall nw = new ZVideoWall(p, Path.Combine(ZVideoWall.CacheRoot, "cover"));
                nw.SetFrameSize(ClientSize.Width, ClientSize.Height);
                nw.Host = this;
                nw.Start();                    // 先不挂 Advanced，接班时再接
                _wallNext = nw;
            }
            catch { _wallNext = null; }
        }

        private void DrawCoverImage(Graphics g, Image img, Rectangle r, float alpha)
        {
            try
            {
                if (img == null || r.Width <= 0 || r.Height <= 0) return;
                float sc = Math.Max((float)r.Width / img.Width, (float)r.Height / img.Height);
                int dw = (int)Math.Round(img.Width * sc);
                int dh = (int)Math.Round(img.Height * sc);
                int dx = r.X + (r.Width - dw) / 2;
                int dy = r.Y + (r.Height - dh) / 2;
                using (ImageAttributes ia = new ImageAttributes())
                {
                    ColorMatrix cm = new ColorMatrix();
                    cm.Matrix33 = alpha;
                    ia.SetColorMatrix(cm);
                    g.DrawImage(img, new Rectangle(dx, dy, dw, dh), 0, 0, img.Width, img.Height, GraphicsUnit.Pixel, ia);
                }
            }
            catch { }
        }

        protected override CreateParams CreateParams
        {
            get
            {
                CreateParams cp = base.CreateParams;
                // 注意：这里曾经开着 WS_EX_COMPOSITED（0x02000000）来"减少闪烁"，
                // 但它会让任何一个子控件重画都触发整窗重新合成 —— 实测把 60fps 拖到 37fps。
                // 现在每个控件都是自绘双缓冲、背景走预合成切片，不再需要它。
                return cp;
            }
        }

        protected override void OnResize(EventArgs e)
        {
            Boot.Mark("resize-enter");
            base.OnResize(e);
            try
            {
                // 自定义视频背景的解码尺寸跟着客户区走（改窗口大小后仍走 1:1 裁切快路径）
                if (_wallCustom != null) _wallCustom.SetFitSize(Math.Max(640, ClientSize.Width), Math.Max(400, ClientSize.Height));
                else if (!_p3Video && IsHandleCreated && !IsDisposed) RefreshBackdropNow();   // 静态背景（自定义图片）改窗口大小后重建切片
            }
            catch { }
            try { if (_wall != null) _wall.SetFrameSize(ClientSize.Width, ClientSize.Height); } catch { }
            try
            {
                Rectangle r = new Rectangle(0, 0, Width, Height);
                using (GraphicsPath p = Draw.Round(r, 12)) Region = new Region(p);
            }
            catch { }
            Boot.Mark("resize-done");
        }

        // =================================================================
        //  构建界面
        // =================================================================
        private void BuildUi()
        {
            BuildTop();
            BuildHome();
            BuildSort();
            BuildSettings();
            BuildLogs();
            BuildShare();
            BuildFeed();
            BuildPerf();
            if (Edition.Sponsor) BuildLook();

            _body.Controls.Add(_pgLog);
            _body.Controls.Add(_pgShare);
            _body.Controls.Add(_pgFeed);
            _body.Controls.Add(_pgPerf);
            if (Edition.Sponsor) _body.Controls.Add(_pgLook);
            _body.Controls.Add(_pgSet);
            _body.Controls.Add(_pgSort);
            _body.Controls.Add(_pgHome);
            Controls.Add(_body);
            Controls.Add(_tabs);

            // 擦除转场层：压在最上面，切页时斜切色带扫过
            if (_wipe == null)
            {
                _wipe = new ZWipe();
                _wipe.TabStop = false;
            }
            _wipe.Bounds = ClientRectangle;
            Controls.Add(_wipe);
            _wipe.BringToFront();
        }

        /// <summary>换主题后原地重建界面，不用重启。</summary>
        private void RebuildUi()
        {
            Cursor = Cursors.WaitCursor;
            try
            {
                Log.Added -= OnLogLine;
                List<Control> old = new List<Control>();
                for (int i = 0; i < Controls.Count; i++) old.Add(Controls[i]);
                Controls.Clear();
                for (int i = 0; i < old.Count; i++) { try { old[i].Dispose(); } catch { } }
                _cards.Clear();
                _wipe = null;   // 上面刚被 Dispose，必须重建

                BuildUi();
                Log.Added += OnLogLine;
                DoLayout();
                LoadSettingsToUi();
                ApplyBackground();
                UpdateAllUi();
                UpdateLookUi();
                SwitchPage(_page == 5 ? 5 : _page);
                Log.Info(L.T("界面已按新主题重建完成"));
            }
            catch (Exception ex)
            {
                Log.Error(L.T("重建界面失败"), ex);
                MessageBox.Show(this, L.T("切换主题时出了点问题：") + ex.Message, L.T("外观"), MessageBoxButtons.OK, MessageBoxIcon.Warning);
            }
            Cursor = Cursors.Default;
        }

        private Label MkLabel(string text, Font f, Color c, ContentAlignment a)
        {
            Label l = new Label();
            l.Text = text;
            l.Font = f;
            l.ForeColor = c;
            l.TextAlign = a;
            l.AutoSize = false;
            l.BackColor = Color.Transparent;
            l.UseMnemonic = false;
            return l;
        }

        private ZButton MkBtn(string text, int w, int h)
        {
            ZButton b = new ZButton();
            b.Text = text;
            b.Size = new Size(w, h);
            return b;
        }

        private void BuildTop()
        {
            _tabs = new ZNavRail();
            _tabs.Title = L.T("SUGAR // 糖水限定装「Astra典藏版」缘神启动器");
            _tabs.SubTitle = L.T("Astra典藏版 · 缘神启动器");
            _tabs.Stamp = "BUILD " + SteamBundle.BuildStamp;
            // 索引 1 是「排序页」。原来这里叫「模组管理」，跟上方那个打开网状图的
            // 「模组管理」按钮重名，用户会以为是同一个功能 —— 改名为「排序选择」。
            _tabs.Tabs = Edition.Sponsor
                ? new string[] { L.T("主页"), L.T("排序选择"), L.T("路径设置"), L.T("日志"), L.T("分享"), L.T("资源"), L.T("运行监测"), L.T("外观") }
                : new string[] { L.T("主页"), L.T("排序选择"), L.T("路径设置"), L.T("日志"), L.T("分享"), L.T("资源"), L.T("运行监测") };
            _tabs.TabChanged += delegate(object s, EventArgs e) { SwitchPage(_tabs.Selected); };
            _tabs.MinimizeClicked += delegate(object s, EventArgs e) { WindowState = FormWindowState.Minimized; };
            _tabs.CloseClicked += delegate(object s, EventArgs e) { Close(); };

            _body = new TransparentPanel();
            _body.BackColor = Color.Transparent;
            _body.DragWindow = true;
        }

        private void BuildHome()
        {
            _pgHome = new TransparentPanel();            _pgHome.DragWindow = true;
            _pgHome.BackColor = Color.Transparent;

            // ---------- 左侧卡片 ----------
            _leftCard = new ZCard();
            _leftCard.CornerColor = Color.Transparent;
            _leftCard.BorderWidth = 0;
            _leftCard.SeeThrough = true;
            _leftCard.Fill = Color.FromArgb(0, 4, 7, 16);
            _leftCard.Resize += delegate(object s, EventArgs e) { LayoutLeft(); };

            _hub = new P3Home();
            _hub.StartClicked += delegate(object s, EventArgs e) { StartGame(); };
            _hub.ImportClicked += delegate(object s, EventArgs e) { ImportPack(); };
            _hub.WorkshopClicked += delegate(object s, EventArgs e) { OpenWorkshop(); };
            _hub.ModsClicked += delegate(object s, EventArgs e) { OpenModManager(); };
            _hub.ExportClicked += delegate(object s, EventArgs e) { SwitchPage(5); };
            _hub.SusuClicked += delegate(object s, EventArgs e) { CallSusu(false); };
            _hub.ThemeClicked += delegate(object s, EventArgs e) { CycleTheme(); };   // 点包名白板轮换配色
            _hub.UpdateClicked += delegate(object s, EventArgs e) { OpenUpdate(); };
            _hub.AppVersion = Log.VersionName;
            _pgHome.Controls.Add(_hub);   // 主页控件直接挂整页：次级按键要铺到画面右下

            _icon = new ZIconBox();
            _icon.Glyph = L.T("创");
            _leftCard.Controls.Add(_icon);

            _lbPackName = MkLabel(L.T("整合包"), Fonts.B(12.5f), Pal.TextMain, ContentAlignment.MiddleLeft);
            _lbPackMeta = MkLabel("", Fonts.F(8.5f), Pal.TextSub, ContentAlignment.TopLeft);
            _leftCard.Controls.Add(_lbPackName);
            _leftCard.Controls.Add(_lbPackMeta);

            _infoBox = new ZCard();
            _infoBox.Fill = Pal.White;
            _infoBox.CornerColor = Pal.White;
            _infoBox.Resize += delegate(object s, EventArgs e) { LayoutInfoBox(); };
            _leftCard.Controls.Add(_infoBox);

            _lbInfoTitle = MkLabel(L.T("当前状态"), Fonts.B(9f), Pal.TextSub, ContentAlignment.MiddleLeft);
            _infoBox.Controls.Add(_lbInfoTitle);
            for (int i = 0; i < 3; i++)
            {
                _rowK[i] = MkLabel("", Fonts.F(8.5f), Pal.TextFaint, ContentAlignment.MiddleLeft);
                _rowV[i] = MkLabel("", Fonts.B(9.5f), Pal.TextMain, ContentAlignment.MiddleLeft);
                _infoBox.Controls.Add(_rowK[i]);
                _infoBox.Controls.Add(_rowV[i]);
            }

            _btnLaunch = new ZButton();
            _btnLaunch.Text = L.T("启动游戏");
            _btnLaunch.SubText = L.T("准备就绪");
            _btnLaunch.SetFont(Fonts.B(13f));
            _btnLaunch.SetSubFont(Fonts.F(8.5f));
            _btnLaunch.BorderColor = Pal.Accent;
            _btnLaunch.Radius = 9;
            _btnLaunch.Click += delegate(object s, EventArgs e) { StartGame(); };
            _leftCard.Controls.Add(_btnLaunch);

            _btnPickSort = MkBtn(L.T("排序选择"), 140, 38);
            _btnPickSort.BorderColor = Color.FromArgb(196, 212, 230);
            _btnPickSort.TextColor = Pal.TextMain;
            _btnPickSort.Click += delegate(object s, EventArgs e) { SwitchPage(1); };
            _btnSortSet = MkBtn(L.T("排序设置"), 140, 38);
            _btnSortSet.BorderColor = Color.FromArgb(196, 212, 230);
            _btnSortSet.TextColor = Pal.TextMain;
            _btnSortSet.Click += delegate(object s, EventArgs e) { SwitchPage(2); };
            _btnHomeImport = MkBtn(L.T("导入整合包"), 292, 36);
            _btnHomeImport.SetFont(Fonts.B(9f));
            _btnHomeImport.Click += delegate(object s, EventArgs e) { ImportPack(); };
            _leftCard.Controls.Add(_btnHomeImport);

            _btnSwitchPack = MkBtn(L.T("切换整合包"), 118, 36);
            _btnSwitchPack.SetFont(Fonts.B(9f));
            _btnSwitchPack.BorderColor = Color.FromArgb(196, 212, 230);
            _btnSwitchPack.TextColor = Pal.TextMain;
            _btnSwitchPack.Click += delegate(object s, EventArgs e) { SwitchPackDialog(); };
            _leftCard.Controls.Add(_btnSwitchPack);

            _btnSusu = MkBtn(L.T("呼叫苏苏"), 92, 38);
            _btnSusu.BorderColor = Color.FromArgb(244, 154, 186);
            _btnSusu.TextColor = Color.FromArgb(198, 62, 112);
            _btnSusu.Click += delegate(object s, EventArgs e) { CallSusu(false); };
            _leftCard.Controls.Add(_btnSusu);

            _leftCard.Controls.Add(_btnPickSort);
            _leftCard.Controls.Add(_btnSortSet);

            // 赛博朋克主页用 CyberHub 统一展示，旧控件保留给业务逻辑但隐藏
            _icon.Visible = false;
            _lbPackName.Visible = false;
            _lbPackMeta.Visible = false;
            _infoBox.Visible = false;
            _btnLaunch.Visible = false;
            _btnPickSort.Visible = false;
            _btnSortSet.Visible = false;
            _btnHomeImport.Visible = false;
            _btnSwitchPack.Visible = false;
            _btnSusu.Visible = false;
            _hub.BringToFront();

            _pgHome.Controls.Add(_leftCard);

            // ---------- 右侧面板 ----------
            _rightPanel = new ZGradientPanel();
            _rightPanel.Grad1 = Pal.Panel1;
            _rightPanel.Grad2 = Pal.Panel2;
            _rightPanel.Cyber = true;
            _rightPanel.SeeThrough = true;
            _rightPanel.Grad1 = Color.FromArgb(0, 7, 13, 27);
            _rightPanel.Grad2 = Color.FromArgb(0, 13, 23, 48);
            _rightPanel.Resize += delegate(object s, EventArgs e) { LayoutRight(); };
            _pgHome.Controls.Add(_rightPanel);

            _videoBg = new WebBrowser();
            _videoBg.Dock = DockStyle.Fill;
            _videoBg.Visible = false;
            _videoBg.ScriptErrorsSuppressed = true;
            _videoBg.IsWebBrowserContextMenuEnabled = false;
            _videoBg.WebBrowserShortcutsEnabled = false;
            _videoBg.ScrollBarsEnabled = false;
            _rightPanel.Controls.Add(_videoBg);
            _videoBg.SendToBack();

            _videoPic = new PictureBox();
            _videoPic.Dock = DockStyle.Fill;
            _videoPic.Visible = false;
            _videoPic.SizeMode = PictureBoxSizeMode.Zoom;
            _videoPic.BackColor = Color.FromArgb(4, 7, 16);
            _rightPanel.Controls.Add(_videoPic);
            _videoPic.SendToBack();

            _lbRightTitle = MkLabel(L.T("01 · 入口"), P3.C(8.5f, false), P3.A(P3.Cyan, 220), ContentAlignment.MiddleLeft);
            _rightPanel.Controls.Add(_lbRightTitle);

            // 只留四个真正常用的入口，做成两列斜切大卡；路径设置并入左侧导航、资源获取并入「更多」
            string[] topNames = new string[] { L.T("导入整合包"), L.T("创意工坊"), L.T("模组管理"), L.T("导出整合包") };
            string[] topSubs = new string[] { L.T("导入 / 切换"), L.T("社区与工坊"), L.T("启用与排序"), L.T("打包分享") };
            for (int i = 0; i < topNames.Length; i++)
            {
                int idx = i;
                ZButton b = MkBtn(topNames[i], 150, 56);
                b.SetFont(P3.C(12f, true));
                b.SubText = topSubs[i];
                b.SetSubFont(P3.C(8f, false));
                b.Primary = (i == 0);
                b.Skew = -8;
                b.BorderColor = P3.A(P3.Cyan, 140);
                b.TextColor = P3.Paper;
                b.BackNormal = Color.FromArgb(30, 6, 14, 28); b.Skew = -11; b.Radius = 2; b.BorderColor = Color.FromArgb(90, Pal.Accent); b.CornerColor = Color.Transparent;
                b.BackHover = Color.FromArgb(170, 18, 52, 92);
                b.BackDown = Color.FromArgb(200, 10, 34, 66);
                b.Click += delegate(object s, EventArgs e)
                {
                    if (idx == 0) ImportPack();
                    else if (idx == 1) OpenWorkshop();
                    else if (idx == 2) OpenModManager();
                    else if (idx == 3) ExportPack();
                };
                _topBtns[i] = b;
                _rightPanel.Controls.Add(b);
            }
            for (int i = 4; i < _topBtns.Length; i++)
                if (_topBtns[i] != null) { _topBtns[i].Visible = false; _rightPanel.Controls.Remove(_topBtns[i]); }

            _btnSponsor = MkBtn(L.T("赞助创作者"), 128, 30);
            _btnSponsor.SetFont(Fonts.B(9f));
            _btnSponsor.BackNormal = Color.FromArgb(255, 241, 246);
            _btnSponsor.BackHover = Color.FromArgb(255, 228, 238);
            _btnSponsor.BackDown = Color.FromArgb(255, 212, 228);
            _btnSponsor.BorderColor = Color.FromArgb(255, 123, 169);
            _btnSponsor.TextColor = Color.FromArgb(214, 51, 108);
            _btnSponsor.CornerColor = Pal.Panel1;
            _btnSponsor.Radius = 15;
            _btnSponsor.Heart = true;
            _btnSponsor.Click += delegate(object s, EventArgs e) { OpenSponsor(); };
            _rightPanel.Controls.Add(_btnSponsor);
            _btnSponsor.BringToFront();
            _btnSponsor.Visible = false;

            // 旧的【边缘创世神社区】按钮已移除，改为顶部的【整合包资源获取】。
            try
            {
                _tip = new ToolTip();
                _tip.SetToolTip(_btnSponsor, L.T("打开爱发电赞助页面：  ") + SponsorUrl);
            }
            catch { }

            _banner = new ZCard();
            _banner.Fill = Color.FromArgb(196, 58, 12, 26);
            _banner.Border = Color.FromArgb(255, 120, 140);
            _banner.CornerColor = Pal.Panel1;
            _banner.Visible = false;
            _lbBanner = MkLabel("", P3.C(8.5f, false), P3.Paper, ContentAlignment.MiddleLeft);
            _banner.Controls.Add(_lbBanner);
            _rightPanel.Controls.Add(_banner);

            string[] keys = new string[] { L.T("整合包路径"), L.T("游戏主程序"), L.T("游戏版本"), L.T("当前排序方案"), L.T("模组数量"), L.T("本地模组索引"), L.T("游戏数据目录"), L.T("排序文件夹"), L.T("备份目录"), L.T("识别令牌") };
            for (int i = 0; i < _infoK.Length; i++)
            {
                _infoK[i] = MkLabel(keys[i], Fonts.F(8.5f), Pal.TextFaint, ContentAlignment.MiddleLeft);
                _infoV[i] = MkLabel("-", Fonts.F(8.5f), Pal.TextMain, ContentAlignment.MiddleLeft);
                _infoV[i].AutoEllipsis = true;
                _rightPanel.Controls.Add(_infoK[i]);
                _rightPanel.Controls.Add(_infoV[i]);
            }

            _lbMiniTitle = MkLabel(L.T("运行日志"), Fonts.B(9f), Pal.TextSub, ContentAlignment.MiddleLeft);
            _rightPanel.Controls.Add(_lbMiniTitle);

            _txtMini = new TextBox();
            _txtMini.Multiline = true;
            _txtMini.ReadOnly = true;
            _txtMini.ScrollBars = ScrollBars.Vertical;
            _txtMini.BorderStyle = BorderStyle.FixedSingle;
            _txtMini.BackColor = Color.FromArgb(6, 12, 24);
            _txtMini.ForeColor = Pal.TextSub;
            _txtMini.Font = Fonts.F(8f);
            _rightPanel.Controls.Add(_txtMini);

            string[] bn = new string[] { L.T("模组管理器"), L.T("诊断报告") };
            for (int i = 0; i < _btnRight.Length; i++)
            {
                _btnRight[i] = MkBtn(i < bn.Length ? bn[i] : "", 150, 40);
                _btnRight[i].SetFont(P3.C(10f, true));
                _btnRight[i].Skew = -8;
                _btnRight[i].BackNormal = Color.FromArgb(30, 6, 14, 28); _btnRight[i].Skew = -11; _btnRight[i].Radius = 2; _btnRight[i].BorderColor = Color.FromArgb(90, Pal.Accent);
                _btnRight[i].BackHover = Color.FromArgb(170, 18, 52, 92);
                _btnRight[i].BackDown = Color.FromArgb(200, 10, 34, 66);
                _btnRight[i].BorderColor = P3.A(P3.Cyan, 130);
                _btnRight[i].TextColor = P3.Paper;
                _rightPanel.Controls.Add(_btnRight[i]);
                // 三个「打开某某目录」属于低频操作，设置页里已有，主页不再占位置
                if (i >= bn.Length) _btnRight[i].Visible = false;
            }
            _btnRight[0].Click += delegate(object s, EventArgs e) { OpenModManager(); };
            _btnRight[1].Click += delegate(object s, EventArgs e) { MakeReport(true); };
        }

        private void BuildSort()
        {
            _pgSort = new TransparentPanel();            _pgSort.DragWindow = true;
            _pgSort.BackColor = Color.Transparent;

            _sortCard = new ZCard();
            _sortCard.CornerColor = Color.Transparent;
            _sortCard.SeeThrough = true;
            _sortCard.Fill = Color.FromArgb(158, 7, 13, 27);
            _sortCard.Resize += delegate(object s, EventArgs e) { LayoutSort(); };

            _lbSortTitle = MkLabel(L.T("选择排序方案"), Fonts.B(11f), Pal.TextMain, ContentAlignment.MiddleLeft);
            _lbSortDesc = MkLabel(L.T("每个方案就是一份模组排序（ModsConfig.xml）。启动时启动器会先备份你原来的配置，再写入整合包配置和你选的排序。"), Fonts.F(8.5f), Pal.TextSub, ContentAlignment.MiddleLeft);
            _lbSortHint = MkLabel("", Fonts.F(8.5f), Pal.TextFaint, ContentAlignment.MiddleLeft);
            _sortCard.Controls.Add(_lbSortTitle);
            _sortCard.Controls.Add(_lbSortDesc);
            _sortCard.Controls.Add(_lbSortHint);

            _sortList = new TransparentPanel();
            _sortList.BackColor = Color.Transparent;
            _sortList.AutoScroll = true;
            _sortList.Resize += delegate(object s, EventArgs e) { LayoutCards(); };
            _sortCard.Controls.Add(_sortList);

            _btnRescan = MkBtn(L.T("重新扫描"), 104, 36);
            _btnRescan.BorderColor = Color.FromArgb(196, 212, 230);
            _btnRescan.TextColor = Pal.TextMain;
            _btnRescan.Click += delegate(object s, EventArgs e) { ReloadSchemes(true); };
            _btnOpenSortDir = MkBtn(L.T("打开排序文件夹"), 140, 36);
            _btnOpenSortDir.BorderColor = Color.FromArgb(196, 212, 230);
            _btnOpenSortDir.TextColor = Pal.TextMain;
            _btnOpenSortDir.Click += delegate(object s, EventArgs e) { PathHelpOpen(_ctx.SortDir); };
            _btnApply = MkBtn(L.T("用这个方案启动"), 156, 36);
            _btnApply.Click += delegate(object s, EventArgs e) { StartGame(); };
            _sortCard.Controls.Add(_btnRescan);
            _sortCard.Controls.Add(_btnOpenSortDir);
            _sortCard.Controls.Add(_btnApply);

            _pgSort.Controls.Add(_sortCard);
        }

        private void BuildSettings()
        {
            _pgSet = new TransparentPanel();            _pgSet.DragWindow = true;
            _pgSet.BackColor = Color.Transparent;

            _setCard = new ZCard();
            _setCard.CornerColor = Color.Transparent;
            _setCard.SeeThrough = true;
            _setCard.Fill = Color.FromArgb(158, 7, 13, 27);
            _setCard.Resize += delegate(object s, EventArgs e) { LayoutSet(); };

            Label t = MkLabel(L.T("设置"), Fonts.B(11f), Pal.TextMain, ContentAlignment.MiddleLeft);
            _setCard.Controls.Add(t);

            string[] kn = new string[] { L.T("整合包根目录"), L.T("游戏配置目录（UserData）"), L.T("排序文件目录"), L.T("备份保留数量") };
            for (int i = 0; i < _setK.Length; i++)
            {
                _setK[i] = MkLabel(kn[i], Fonts.F(9f), Pal.TextSub, ContentAlignment.MiddleLeft);
                _setCard.Controls.Add(_setK[i]);
            }

            _tRoot = MkTextBox();
            _tTarget = MkTextBox();
            _tSortDir = MkTextBox();
            _setCard.Controls.Add(_tRoot);
            _setCard.Controls.Add(_tTarget);
            _setCard.Controls.Add(_tSortDir);

            string[] bn = new string[] { L.T("浏览"), L.T("浏览"), L.T("浏览") };
            for (int i = 0; i < _setBrowse.Length; i++)
            {
                _setBrowse[i] = MkBtn(bn[i], 76, 28);
                _setBrowse[i].BorderColor = Color.FromArgb(196, 212, 230);
                _setBrowse[i].TextColor = Pal.TextMain;
                _setBrowse[i].CornerColor = Pal.White;
                _setCard.Controls.Add(_setBrowse[i]);
            }
            _setBrowse[0].Click += delegate(object s, EventArgs e) { BrowseInto(_tRoot, L.T("选择整合包根目录（里面要有 RimWorld 文件夹）")); };
            _setBrowse[1].Click += delegate(object s, EventArgs e) { BrowseInto(_tTarget, L.T("选择游戏配置目录（建议：整合包\\UserData\\Config）")); };
            _setBrowse[2].Click += delegate(object s, EventArgs e) { BrowseInto(_tSortDir, L.T("选择存放排序文件的文件夹")); };

            _nKeep = new NumericUpDown();
            _nKeep.Minimum = 1;
            _nKeep.Maximum = 200;
            _nKeep.BorderStyle = BorderStyle.FixedSingle;
            _nKeep.Font = Fonts.F(9f);
            _setCard.Controls.Add(_nKeep);

            string[] ck = new string[] {
                L.T("启动前自动备份玩家配置（强烈建议开启）"),
                L.T("替换前清空原有的 Config 内容"),
                L.T("同时同步游戏目录内的 Config（可能覆盖你的设置，建议关）"),
                L.T("启动前检查并启动 Steam"),
                L.T("路径含中文时弹出警告"),
                L.T("启动游戏后最小化启动器"),
                L.T("每次启动都重置配置（会覆盖画面设置）"),
                L.T("启动前做模组体检（默认关；模组出问题了再勾，勾了会慢几秒）")
            };
            for (int i = 0; i < _chk.Length && i < ck.Length; i++)
            {
                _chk[i] = new CheckBox();
                _chk[i].Text = ck[i];
                _chk[i].Font = Fonts.F(9f);
                _chk[i].ForeColor = Pal.TextMain;
                _chk[i].BackColor = Pal.White;
                _chk[i].FlatStyle = FlatStyle.System;
                _chk[i].AutoSize = false;
                _setCard.Controls.Add(_chk[i]);
            }
            _chk[6].Checked = _st.ReplaceEveryTime;
            _chk[7].Checked = _st.PrecheckOnLaunch;

            _lbSetStatus = MkLabel("", Fonts.F(8.5f), Pal.TextSub, ContentAlignment.MiddleLeft);
            _setCard.Controls.Add(_lbSetStatus);

            _btnBind = MkBtn(L.T("绑定整合包文件夹…"), 150, 36);
            _btnBind.BorderColor = Pal.Accent;
            _btnBind.TextColor = Pal.Accent;
            _btnBind.SetFont(Fonts.B(9f));
            _btnBind.Click += delegate(object s, EventArgs e) { BindPackFolder(); };
            _btnSave = MkBtn(L.T("保存设置"), 112, 36);
            _btnSave.Click += delegate(object s, EventArgs e) { SaveSettingsFromUi(); };
            _btnRestore = MkBtn(L.T("从备份还原…"), 132, 36);
            _btnRestore.BorderColor = Color.FromArgb(196, 212, 230);
            _btnRestore.TextColor = Pal.TextMain;
            _btnRestore.Click += delegate(object s, EventArgs e) { RestoreFromBackup(); };
            _btnOpenBackup = MkBtn(L.T("打开备份文件夹"), 140, 36);
            _btnOpenBackup.BorderColor = Color.FromArgb(196, 212, 230);
            _btnOpenBackup.TextColor = Pal.TextMain;
            _btnOpenBackup.Click += delegate(object s, EventArgs e) { PathHelpOpen(_ctx.BackupDir); };
            _btnRedetect = MkBtn(L.T("重新检测"), 110, 36);
            _btnRedetect.BorderColor = Color.FromArgb(196, 212, 230);
            _btnRedetect.TextColor = Pal.TextMain;
            _btnRedetect.Click += delegate(object s, EventArgs e) { Redetect(); };
            _setCard.Controls.Add(_btnSave);
            _setCard.Controls.Add(_btnRestore);
            _setCard.Controls.Add(_btnOpenBackup);
            _setCard.Controls.Add(_btnRedetect);
            _setCard.Controls.Add(_btnBind);

            _btnReapply = MkBtn(L.T("重新套用配置"), 150, 36);
            _btnReapply.BorderColor = Color.FromArgb(196, 212, 230);
            _btnReapply.TextColor = Pal.TextMain;
            _btnReapply.Click += delegate(object s, EventArgs e)
            {
                DeployState.Reset(_ctx);
                MessageBox.Show(this, L.T("已清除部署记录。\\r\\n\\r\\n下次点【启动游戏】时，会重新完整套用一次整合包配置（你的画面/按键设置会被覆盖）。"),
                    L.T("重新套用配置"), MessageBoxButtons.OK, MessageBoxIcon.Information);
            };
            _setCard.Controls.Add(_btnReapply);

            // 旧设置卡整个不挂进页面（只当数据容器用），避免它的红边框透出来

            // ---- P3 设置版式：整页自绘，旧卡片只留作数据容器（隐藏不显示） ----
            _setCard.Visible = false;
            _p3set = new P3Set();
            _p3set.Bind(_tRoot, _tTarget, _tSortDir, _nKeep, _chk);
            _p3set.StatusText = L.T("改完点【保存设置】写入 settings.ini");
            _p3set.BrowseRequested += delegate(object s, EventArgs e)
            {
                int idx = 0;
                try { idx = (int)((P3Set)s).Tag; } catch { }
                if (idx == 0) BrowseInto(_tRoot, L.T("选择整合包根目录（里面要有 RimWorld 文件夹）"));
                else if (idx == 1) BrowseInto(_tTarget, L.T("选择游戏配置目录（建议：整合包\\UserData\\Config）"));
                else BrowseInto(_tSortDir, L.T("选择存放排序文件的文件夹"));
                if (_p3set != null) _p3set.Invalidate();
            };
            _p3set.SaveClicked += delegate(object s, EventArgs e) { SaveSettingsFromUi(); if (_p3set != null) _p3set.Invalidate(); };
            _p3set.RedetectClicked += delegate(object s, EventArgs e) { Redetect(); if (_p3set != null) _p3set.Invalidate(); };
            _p3set.BindClicked += delegate(object s, EventArgs e) { BindPackFolder(); if (_p3set != null) _p3set.Invalidate(); };
            _p3set.RestoreClicked += delegate(object s, EventArgs e) { RestoreFromBackup(); if (_p3set != null) _p3set.Invalidate(); };
            _p3set.OpenBackupClicked += delegate(object s, EventArgs e) { PathHelpOpen(_ctx.BackupDir); };
            _p3set.ReapplyClicked += delegate(object s, EventArgs e)
            {
                DeployState.Reset(_ctx);
                MessageBox.Show(this, L.T("已清除部署记录。\r\n\r\n下次点【启动游戏】时，会重新完整套用一次整合包配置（你的画面/按键设置会被覆盖）。"),
                    L.T("重新套用配置"), MessageBoxButtons.OK, MessageBoxIcon.Information);
            };
            _pgSet.Controls.Add(_p3set);
        }

        private TextBox MkTextBox()
        {
            TextBox t = new TextBox();
            t.BorderStyle = BorderStyle.FixedSingle;
            t.Font = Fonts.F(9f);
            t.BackColor = Color.FromArgb(8, 15, 28);
            t.ForeColor = Pal.TextMain;
            return t;
        }

        private void BuildLogs()
        {
            _pgLog = new TransparentPanel();            _pgLog.DragWindow = true;
            _pgLog.BackColor = Color.Transparent;

            _logCard = new ZCard();
            _logCard.CornerColor = Color.Transparent;
            _logCard.SeeThrough = true;
            _logCard.Fill = Color.FromArgb(158, 7, 13, 27);
            _logCard.Resize += delegate(object s, EventArgs e) { LayoutLog(); };

            _lbLogTitle = MkLabel(L.T("运行日志与诊断"), Fonts.B(11f), Pal.TextMain, ContentAlignment.MiddleLeft);
            _lbLogPath = MkLabel("", Fonts.F(8.5f), Pal.TextFaint, ContentAlignment.MiddleLeft);
            _logCard.Controls.Add(_lbLogTitle);
            _logCard.Controls.Add(_lbLogPath);

            _txtLog = new TextBox();
            _txtLog.Multiline = true;
            _txtLog.ReadOnly = true;
            _txtLog.ScrollBars = ScrollBars.Both;
            _txtLog.WordWrap = false;
            _txtLog.BorderStyle = BorderStyle.FixedSingle;
            _txtLog.BackColor = Color.FromArgb(6, 12, 24);
            _txtLog.ForeColor = Pal.TextMain;
            _txtLog.Font = Fonts.F(8.5f);
            _logCard.Controls.Add(_txtLog);

            string[] bn = new string[] { L.T("刷新"), L.T("打开游戏日志"), L.T("打开崩溃日志"), L.T("打开配置目录"), L.T("生成诊断报告"), L.T("新手引导") };
            for (int i = 0; i < _logBtn.Length; i++)
            {
                _logBtn[i] = MkBtn(bn[i], 130, 34);
                _logBtn[i].SetFont(Fonts.F(8.5f));
                _logBtn[i].BorderColor = Color.FromArgb(196, 212, 230);
                _logBtn[i].TextColor = Pal.TextMain;
                _logBtn[i].CornerColor = Pal.White;
                _logCard.Controls.Add(_logBtn[i]);
            }
            _logBtn[0].Click += delegate(object s, EventArgs e) { RefreshLogText(); };
            _logBtn[1].Click += delegate(object s, EventArgs e) { PathHelpOpen(DirOrFile(_ctx.LocalLowLogsDir, _ctx.PlayerLog)); };
            _logBtn[2].Click += delegate(object s, EventArgs e) { PathHelpOpen(_ctx.GameCrashesDir); };
            _logBtn[3].Click += delegate(object s, EventArgs e) { PathHelpOpen(_ctx.TargetConfigDir); };
            _logBtn[4].Click += delegate(object s, EventArgs e) { MakeReport(true); };
            _logBtn[5].Click += delegate(object s, EventArgs e) { StartTour(); };

            _pgLog.Controls.Add(_logCard);
        }

        // =================================================================
        //  布局
        // =================================================================
        private void DoLayout()
        {
            Boot.Mark("dolayout-enter");
            int navW = 252, pad = 16, gap = 10, cw = 340;
            if (ClientSize.Width < 100 || ClientSize.Height < 100) return;

            _tabs.Bounds = new Rectangle(0, 0, navW, ClientSize.Height);
            _body.Bounds = new Rectangle(navW, 0, ClientSize.Width - navW, ClientSize.Height);
            if (_wipe != null) _wipe.Bounds = ClientRectangle;
            if (_drawer != null)
            {
                int dx = navW + 10, dy = 10;
                _drawer.Bounds = new Rectangle(dx, dy, Math.Max(200, ClientSize.Width - dx - 10), Math.Max(160, ClientSize.Height - dy - 10));
                _drawerTitle.Bounds = new Rectangle(20, 0, Math.Max(60, _drawer.Width - 176), 56);
                _drawerClose.Bounds = new Rectangle(_drawer.Width - 136, 13, 118, 32);
                _drawerBody.Bounds = new Rectangle(12, 58, Math.Max(100, _drawer.Width - 24), Math.Max(80, _drawer.Height - 70));
            }
            RenderNavSlice();
            RenderBodySlice();

            int pageH = _body.Height - pad * 2;
            int pageW = _body.Width - pad * 2;
            if (pageH < 100 || pageW < 200) return;

            Rectangle full = new Rectangle(pad, pad, pageW, pageH);
            _pgHome.Bounds = new Rectangle(0, 0, _body.Width, _body.Height);
            _pgSort.Bounds = _pgHome.Bounds;
            _pgSet.Bounds = _pgHome.Bounds;
            _pgLog.Bounds = _pgHome.Bounds;
            _pgShare.Bounds = _pgHome.Bounds;
            if (_pgFeed != null) _pgFeed.Bounds = _pgHome.Bounds;
            if (_pgPerf != null) _pgPerf.Bounds = _pgHome.Bounds;
            if (_pgLook != null) _pgLook.Bounds = _pgHome.Bounds;

            _leftCard.Bounds = new Rectangle(full.X, full.Y, cw, full.Height);
            _rightPanel.Bounds = new Rectangle(full.X + cw + gap, full.Y, full.Width - cw - gap, full.Height);
            if (_hub != null) { _hub.Bounds = full; }
            _leftCard.Visible = false;

            _sortCard.Bounds = full;
            _setCard.Bounds = full;
            if (_p3set != null) _p3set.Bounds = full;
            _logCard.Bounds = full;
            _shareCard.Bounds = full;
            if (_lookCard != null) _lookCard.Bounds = full;

            LayoutLeft();
            LayoutRight();
            if (_hub != null) _hub.BringToFront();
            LayoutSort();
            LayoutSet();
            LayoutLog();
            LayoutShare();
            if (Edition.Sponsor) LayoutLook();
            ForceSweep();
            Boot.Mark("dolayout-done");
        }

        private void LayoutLeft()
        {
            int w = _leftCard.ClientSize.Width, h = _leftCard.ClientSize.Height;
            if (w < 100 || h < 200) return;
            if (_hub != null)
            {
                // 主页控件已改挂到整页，位置由 DoLayout 统一给
                return;
            }
            int m = 24;
            _icon.Bounds = new Rectangle(m, m, 88, 88);
            _lbPackName.Bounds = new Rectangle(m, m + 99, w - m * 2, 26);
            _lbPackMeta.Bounds = new Rectangle(m, m + 127, w - m * 2, 42);
            int smallY = h - 26 - 38;
            int importY = smallY - 8 - 36;
            int launchY = importY - 10 - 80;
            int infoY = m + 174;
            int infoH = launchY - 16 - infoY;
            if (infoH < 60) infoH = 60;
            _infoBox.Bounds = new Rectangle(m, infoY, w - m * 2, infoH);
            _btnLaunch.Bounds = new Rectangle(m, launchY, w - m * 2, 80);
            _btnHomeImport.Bounds = new Rectangle(m, importY, w - m * 2 - 8 - 118, 36);
            if (_btnSwitchPack != null) _btnSwitchPack.Bounds = new Rectangle(w - m - 118, importY, 118, 36);
            int bw = (w - m * 2 - 16) / 3;
            _btnPickSort.Bounds = new Rectangle(m, smallY, bw, 38);
            _btnSortSet.Bounds = new Rectangle(m + bw + 8, smallY, bw, 38);
            _btnSusu.Bounds = new Rectangle(m + (bw + 8) * 2, smallY, w - m * 2 - (bw + 8) * 2, 38);
        }

        private void LayoutInfoBox()
        {
            int w = _infoBox.ClientSize.Width, h = _infoBox.ClientSize.Height;
            if (w < 60 || h < 60) return;
            _lbInfoTitle.Bounds = new Rectangle(14, 8, w - 28, 20);
            int rowH = (h - 34) / 3;
            for (int i = 0; i < 3; i++)
            {
                int y = 30 + i * rowH;
                _rowK[i].Bounds = new Rectangle(14, y, w - 28, 16);
                _rowV[i].Bounds = new Rectangle(14, y + 16, w - 28, 20);
            }
        }

        private void LayoutRight()
        {
            int w = _rightPanel.ClientSize.Width, h = _rightPanel.ClientSize.Height;
            if (w < 150 || h < 200) return;

            // P3 的版式靠"留白"——状态行、迷你日志这些全收起来（日志页里都有），
            // 主页右侧只留四个入口，剩下大面积把背景视频让出来。
            for (int i = 0; i < _infoK.Length; i++) { _infoK[i].Visible = false; _infoV[i].Visible = false; }
            _lbMiniTitle.Visible = false;
            _txtMini.Visible = false;
            _banner.Visible = _showBanner;
            if (_btnSponsor != null) _btnSponsor.Visible = false;

            // P3R 式：主页右侧不再摆任何入口卡 —— 全让给背景人物
            for (int i = 0; i < 4; i++) if (_topBtns[i] != null) _topBtns[i].Visible = false;
            _lbRightTitle.Visible = false;
            for (int i = 0; i < 2; i++) if (_btnRight[i] != null) _btnRight[i].Visible = false;
            if (_showBanner)
            {
                int bh2 = 46;
                _banner.Bounds = new Rectangle(36, h - 56 - bh2, Math.Min(w - 72, 900), bh2);
                _lbBanner.Bounds = new Rectangle(14, 4, _banner.Width - 28, bh2 - 8);
            }
            return;
            int m = Math.Max(28, Math.Min(44, (int)(w * 0.03f)));
            int gap = 14;
            // 入口全部贴到最右边成一列，中间整块让给背景人物（P3 的版式逻辑：UI 贴边）
            int cardW = Math.Min(300, Math.Max(232, (int)(w * 0.30f)));
            int cardH = Math.Max(52, Math.Min(68, (int)(h * 0.084f)));
            int x0 = w - m - cardW;
            int top = Math.Max(96, (int)(h * 0.19f));
            _lbRightTitle.Bounds = new Rectangle(x0, top - 28, cardW, 18);
            for (int i = 0; i < 4; i++)
            {
                if (_topBtns[i] == null) continue;
                _topBtns[i].Bounds = new Rectangle(x0, top + i * (cardH + gap), cardW, cardH);
            }

            if (_showBanner)
            {
                int bh = 72;
                int by2 = h - 30 - 38 - 18 - bh;
                _banner.Bounds = new Rectangle(36, by2, Math.Min(w - 36 - cardW - 60, 700), bh);
                _lbBanner.Bounds = new Rectangle(14, 6, _banner.Width - 28, bh - 12);
            }

            // 底部两个动作跟着入口列一起贴右边
            int btnH = 38, btnW = 140;
            int btnY = h - 30 - btnH;
            for (int i = 0; i < 2; i++)
                _btnRight[i].Bounds = new Rectangle(x0 + i * (btnW + 8), btnY, btnW, btnH);
        }

        private void LayoutSort()
        {
            int w = _sortCard.ClientSize.Width, h = _sortCard.ClientSize.Height;
            if (w < 200 || h < 200) return;
            int m = 22;
            _lbSortTitle.Bounds = new Rectangle(m, 16, w - m * 2, 26);
            _lbSortDesc.Bounds = new Rectangle(m, 44, w - m * 2, 20);
            _lbSortHint.Bounds = new Rectangle(m, 66, w - m * 2, 18);

            int btnH = 36;
            int btnY = h - 22 - btnH;
            int listTop = 92;
            int listH = btnY - 12 - listTop;
            if (listH < 80) listH = 80;
            _sortList.Bounds = new Rectangle(m, listTop, w - m * 2, listH);

            _btnApply.Bounds = new Rectangle(w - m - 156, btnY, 156, btnH);
            _btnOpenSortDir.Bounds = new Rectangle(w - m - 156 - 8 - 140, btnY, 140, btnH);
            _btnRescan.Bounds = new Rectangle(w - m - 156 - 8 - 140 - 8 - 104, btnY, 104, btnH);
        }

        private void LayoutCards()
        {
            int w = _sortList.ClientSize.Width - 24;
            if (w < 120) w = 120;
            int y = 8;
            for (int i = 0; i < _cards.Count; i++)
            {
                _cards[i].Bounds = new Rectangle(8, y, w, 66);
                y += 66 + 8;
            }
        }

        private void LayoutSet()
        {
            int w = _setCard.ClientSize.Width, h = _setCard.ClientSize.Height;
            if (w < 300 || h < 300) return;
            int m = 22;
            int y = 56;
            int rowH = 44;
            int fx = m + 110;
            int fw = w - m * 2 - 110 - 88;
            if (fw < 120) fw = 120;

            for (int i = 0; i < _setK.Length && i < 4; i++)
            {
                _setK[i].Bounds = new Rectangle(m, y, 104, rowH - 8);
                int cy = y + 8;
                if (i == 0) _tRoot.Bounds = new Rectangle(fx, cy, fw, 26);
                else if (i == 1) _tTarget.Bounds = new Rectangle(fx, cy, fw, 26);
                else if (i == 2) _tSortDir.Bounds = new Rectangle(fx, cy, fw, 26);
                else if (i == 3) _nKeep.Bounds = new Rectangle(fx, cy, 90, 26);
                if (i < 3 && i < _setBrowse.Length)
                    _setBrowse[i].Bounds = new Rectangle(w - m - 76, cy - 1, 76, 28);
                y += rowH;
            }

            int ckTop = y + 6;
            int colW = (w - m * 2 - 20) / 2;
            if (colW < 140) colW = 140;
            for (int i = 0; i < _chk.Length; i++)
            {
                int col = i % 2;
                int row = i / 2;
                _chk[i].Bounds = new Rectangle(m + col * (colW + 20), ckTop + row * 30, colW, 26);
            }

            int btnY = h - 22 - 36;
            _lbSetStatus.Bounds = new Rectangle(m + 110, btnY - 30, w - m * 2 - 110, 24);
            _btnSave.Bounds = new Rectangle(w - m - 112, btnY, 112, 36);
            _btnOpenBackup.Bounds = new Rectangle(w - m - 112 - 8 - 140, btnY, 140, 36);
            _btnRestore.Bounds = new Rectangle(w - m - 112 - 8 - 140 - 8 - 132, btnY, 132, 36);
            _btnRedetect.Bounds = new Rectangle(w - m - 112 - 8 - 140 - 8 - 132 - 8 - 110, btnY, 110, 36);
            _btnBind.Bounds = new Rectangle(w - m - 112 - 8 - 140 - 8 - 132 - 8 - 110 - 8 - 150, btnY, 150, 36);
            _btnReapply.Bounds = new Rectangle(w - m - 112 - 8 - 140 - 8 - 132 - 8 - 110 - 8 - 150 - 8 - 150, btnY, 150, 36);
        }

        private void LayoutLog()
        {
            int w = _logCard.ClientSize.Width, h = _logCard.ClientSize.Height;
            if (w < 300 || h < 300) return;
            int m = 22;
            _lbLogTitle.Bounds = new Rectangle(m, 16, 190, 26);
            _lbLogPath.Bounds = new Rectangle(m + 200, 18, w - m * 2 - 200, 22);

            int btnH = 34;
            int btnY = h - 22 - btnH;
            int top = 70;
            int th = btnY - 12 - top;
            if (th < 100) th = 100;
            _txtLog.Bounds = new Rectangle(m, top, w - m * 2, th);

            int n = _logBtn.Length;
            int bw = 132;
            int total = n * bw + (n - 1) * 8;
            int x0 = w - m - total;
            if (x0 < m) { x0 = m; bw = (w - m * 2 - (n - 1) * 8) / n; total = n * bw + (n - 1) * 8; }
            for (int i = 0; i < n; i++)
                _logBtn[i].Bounds = new Rectangle(x0 + i * (bw + 8), btnY, bw, btnH);
        }

        private void SwitchPage(int p)
        {
            CloseDrawerSilent();   // 切页就把抽屉收掉，别让它挡着新页面
            if (_wipe == null || !_pageShown || !IsHandleCreated)
            {
                ApplyPage(p);
                _pageShown = true;
                return;
            }
            if (_wipe.Busy) { ApplyPage(p); return; }
            if (_wipe != null && _body != null) _wipe.Bounds = _body.Bounds;
            bool rightToLeft = p >= _page;
            if (_tabs.Selected != p) { _tabs.Selected = p; _tabs.Invalidate(); }
            int from = rightToLeft ? 1 : -1;
            _wipe.Play(rightToLeft, delegate
            {
                ApplyPage(p);
                SlideIn(CurrentPage(), from);
            }, null);
            ForceSweep();
        }

        private bool _pageShown;

        private Control CurrentPage()
        {
            switch (_page)
            {
                case 1: return _pgSort;
                case 2: return _pgSet;
                case 3: return _pgLog;
                case 4: return _pgShare;
                case 5: return _pgFeed;
                case 6: return _pgPerf;
                case 7: return _pgLook;
                default: return _pgHome;
            }
        }

        /// <summary>换页后新页从侧向滑入 46px 归位（转场后半段擦除揭开时正好看见）。</summary>
        private void SlideIn(Control c, int dir)
        {
            if (c == null) return;
            if (_pageAnim == null)
            {
                _pageAnim = new FastClock(this, 15);
                _pageAnim.Tick += delegate(object s, EventArgs e) { StepSlide(); };
            }
            _slideTarget = c;
            _slideDir = dir;
            _slideT = 0f;
            _pageAnim.Stop();
            _pageAnim.Start();
            StepSlide();
        }

        private Control _slideTarget;
        private int _slideDir;
        private float _slideT;

        private void StepSlide()
        {
            Control c = _slideTarget;
            if (c == null || c.IsDisposed) { if (_pageAnim != null) _pageAnim.Stop(); return; }
            _slideT += 15f / 190f;
            float e = P3.EaseOut(_slideT);
            int off = (int)(_slideDir * 46 * (1f - e));
            c.Left = off;
            c.Top = 0;
            if (_slideT >= 1f)
            {
                c.Left = 0;
                _pageAnim.Stop();
            }
        }

        private void ApplyPage(int p)
        {
            _page = p;
            _pgHome.Visible = (p == 0);
            _pgSort.Visible = (p == 1);
            _pgSet.Visible = (p == 2);
            _pgLog.Visible = (p == 3);
            _pgShare.Visible = (p == 4);
            if (_pgFeed != null) _pgFeed.Visible = (p == 5);
            if (p == 5) EnsureFeedBuilt();
            if (_pgPerf != null) _pgPerf.Visible = (p == 6);
            if (_pgLook != null) _pgLook.Visible = (p == 7);
            if (_tabs.Selected != p) { _tabs.Selected = p; _tabs.Invalidate(); }
            if (p == 1) { LayoutCards(); }
            if (p == 3) RefreshLogText();
            if (p == 6 && _perfPage != null) _perfPage.Invalidate();
            if (p == 4) _txtSpec.Text = PackSpec.Text();
            try { Invalidate(true); } catch { }   // 换页后整窗刷一次，清掉切片留下的残影
        }

        private string DirOrFile(string dir, string file)
        {
            if (!string.IsNullOrEmpty(file) && File.Exists(file)) return file;
            return dir;
        }

        // =================================================================
        //  启动时初始化
        // =================================================================
        private bool _lagStop;

        /// <summary>
        /// UI 冻结探针：后台线程每隔 80ms 往 UI 线程投一个空回调，
        /// 回调迟迟不回来说明 UI 被占住了 —— 这是「打开卡一会」最客观的度量。
        /// </summary>
        private void StartLagProbe()
        {
            ThreadPool.QueueUserWorkItem(delegate(object o)
            {
                int n = 0;
                while (!_lagStop && n < 60)
                {
                    n++;
                    long t0 = System.Diagnostics.Stopwatch.GetTimestamp();
                    System.Threading.ManualResetEvent ev = new System.Threading.ManualResetEvent(false);
                    try
                    {
                        BeginInvoke((MethodInvoker)delegate { try { ev.Set(); } catch { } });
                        if (!ev.WaitOne(2500)) { Log.Info("[lag] UI 线程 2500ms 无响应，终止探针"); break; }
                    }
                    catch { break; }
                    double ms = (System.Diagnostics.Stopwatch.GetTimestamp() - t0) * 1000.0
                        / System.Diagnostics.Stopwatch.Frequency;
                    if (ms > 100)
                        Log.Info("[lag] UI 冻结 " + ms.ToString("0") + " ms（第 " + n
                            + " 次探测，位于启动后 " + Boot.ElapsedMs + " ms）");
                    try { ev.Close(); } catch { }
                    Thread.Sleep(80);
                }
            });
        }

        private void OnLoaded()
        {
            Boot.Mark("onloaded-enter");
            Log.Info(L.T("界面已加载。整合包根目录 = ") + _ctx.Root);
            if (_ctx.Problems.Count > 0)
            {
                for (int i = 0; i < _ctx.Problems.Count; i++) Log.Error(L.T("环境检查: ") + _ctx.Problems[i]);
            }
            for (int i = 0; i < _ctx.Notes.Count; i++) Log.Warn(L.T("环境检查: ") + _ctx.Notes[i]);

            ReloadSchemes(false);
            LoadSettingsToUi();
            UpdateAllUi();
            RefreshLogText(false);
            ApplyBackground();
            RenderNavSlice();
            RenderBodySlice();
            StartPerfWatch();
            if (!_st.GuideSeen)
            {
                _st.GuideSeen = true;
                _st.Save();
                CallSusu(true);
            }
            UpdateLookUi();
            SwitchPage(0);
            StartUpdateWatch();
            // 新手引导：第一次打开自动跑一遍（看过/跳过就算看过）；ZOGOS_TOUR=1 强制重看
            try
            {
                if (Environment.GetEnvironmentVariable("ZOGOS_TOUR") == "1" || (_st != null && !_st.TourDone))
                {
                    System.Windows.Forms.Timer tt = new System.Windows.Forms.Timer();
                    tt.Interval = 800;
                    tt.Tick += delegate(object s, EventArgs e) { tt.Stop(); tt.Dispose(); StartTour(); };
                    tt.Start();
                }
            }
            catch { }
            Boot.Mark("ui-ready");
            if (Boot.Enabled) StartLagProbe();

            // 自检用：ZOGOS_DRAWER=1 时自动弹开创意工坊抽屉，方便截图核对内嵌效果
            if (Environment.GetEnvironmentVariable("ZOGOS_DRAWER") == "1")
            {
                try { OpenWorkshop(); Application.DoEvents(); } catch { }
            }

            ModIndex.StartAsync(_ctx.GameDir, _ctx.SettingsDir);
            System.Windows.Forms.Timer tm = new System.Windows.Forms.Timer();
            tm.Interval = 150;
            tm.Tick += delegate(object s, EventArgs e)
            {
                if (ModIndex.Ready)
                {
                    tm.Stop();
                    tm.Dispose();
                    Boot.Mark("mods-indexed");
                    EvaluateSchemes();
                    UpdateAllUi();
                    Log.Info(L.T("本地模组索引已刷新，界面已更新"));
                }
            };
            tm.Start();
        }

        // =================================================================
        //  新手引导（导游式浮窗：遮罩 + 镂空高亮 + 浮标 + 下一步 / 跳过）
        // =================================================================
        private TourOverlay _tour;

        private Rectangle ScreenRectOf(Control c)
        {
            try
            {
                if (c == null || c.IsDisposed || !c.IsHandleCreated) return Rectangle.Empty;
                Point p = c.PointToScreen(Point.Empty);
                return new Rectangle(p.X, p.Y, c.Width, c.Height);
            }
            catch { return Rectangle.Empty; }
        }

        internal void TourGoPage(int p)
        {
            try
            {
                if (_tabs != null && _tabs.Selected != p) { _tabs.Selected = p; _tabs.Invalidate(); }
                ApplyPage(p);
            }
            catch { }
        }

        private void StartTour()
        {
            if (_tour != null && !_tour.IsDisposed) return;
            try
            {
                _tour = new TourOverlay(this, BuildTourSteps());
                _tour.Finished += delegate(bool skipped)
                {
                    try { if (_st != null) { _st.TourDone = true; _st.Save(); } } catch { }
                    try { ForceSweep(); } catch { }
                    try { SwitchPage(0); } catch { }
                    _tour = null;
                    if (_pendingAutoUpdate != "")
                    {
                        _pendingAutoUpdate = "";
                        try { BeginInvoke((MethodInvoker)delegate { if (!IsDisposed) { try { OpenUpdate(); } catch { } } }); } catch { }
                    }
                };
                _tour.Begin();
            }
            catch (Exception ex)
            {
                _tour = null;
                try { Log.Warn(L.T("新手引导启动失败：") + ex.Message); } catch { }
            }
        }

        private List<TourStep> BuildTourSteps()
        {
            List<TourStep> l = new List<TourStep>();

            l.Add(new TourStep
            {
                Title = L.T("左侧导航栏"),
                Text = L.T("欢迎使用 Astra 启动器！这里是全部页面的切换入口：主页、排序选择、路径设置、日志、分享、资源、运行监测…下面我带你逐页看一眼，点「下一步」跟着走，或者点「跳过教程」直接开始使用。"),
                OnEnter = delegate { TourGoPage(0); },
                Target = delegate { return ScreenRectOf(_tabs); }
            });
            l.Add(new TourStep
            {
                Title = L.T("主页 · 启动与快捷菜单"),
                Text = L.T("右上角这个大按钮是「开始游戏」。右侧那一排阶梯菜单是快捷功能：导入整合包、创意工坊、模组管理、资源获取、AI 诊断。第一次用先点「导入整合包」，把整合包拖进来就行。"),
                OnEnter = delegate { TourGoPage(0); },
                Target = delegate
                {
                    if (_hub == null) return Rectangle.Empty;
                    Rectangle r = _hub.StartButtonRect();
                    Point p = _hub.PointToScreen(r.Location);
                    return new Rectangle(p.X, p.Y, r.Width, r.Height);
                }
            });
            l.Add(new TourStep
            {
                Title = L.T("排序选择"),
                Text = L.T("这里列出所有排序方案（模组顺序名单），选一套点「应用」就能切换。导入新整合包后会自动识别出来。"),
                OnEnter = delegate { TourGoPage(1); },
                Target = delegate { return ScreenRectOf(_sortCard); }
            });
            l.Add(new TourStep
            {
                Title = L.T("路径设置"),
                Text = L.T("这里指定整合包目录、配置写入目标和排序文件目录，一般自动识别，不用改。换整合包或路径识别不对时，再来这里重新指定。"),
                OnEnter = delegate { TourGoPage(2); },
                Target = delegate { return ScreenRectOf(_pgSet); }
            });
            l.Add(new TourStep
            {
                Title = L.T("日志 · 出问题先看这里"),
                Text = L.T("每次启动、装包、报错都会记在这里，还能一键生成诊断报告。以后想重看这段新手引导，点底部最右边的「新手引导」按钮就行。"),
                OnEnter = delegate { TourGoPage(3); },
                Target = delegate { return ScreenRectOf(_logCard); }
            });
            l.Add(new TourStep
            {
                Title = L.T("分享"),
                Text = L.T("把配好的排序导出成文件发给朋友，或者导入别人分享的排序方案。"),
                OnEnter = delegate { TourGoPage(4); },
                Target = delegate { return ScreenRectOf(_shareCard); }
            });
            l.Add(new TourStep
            {
                Title = L.T("资源 · 两扇门"),
                Text = L.T("资源页是整合包获取处，有两扇门：「创世神界门」是一源（内置直连、不用钥匙）；「二源通道」进的是星环委托所（要钥匙卡），里面有整合包菜单和定制窗口。注意：二源发的极简包不含游戏本体——要先下好本体，或先导入一个对应版本的整合包；在定制窗口提交委托后，要等 A1酱 完成委托并把整合包上架到菜单，再回菜单领取。"),
                OnEnter = delegate { TourGoPage(5); },
                Target = delegate { return ScreenRectOf(_pgFeed); }
            });
            l.Add(new TourStep
            {
                Title = L.T("运行监测"),
                Text = L.T("游戏启动后这里会实时显示 CPU / 内存 / 显存占用；游戏崩溃了也能在这里回看现场、导出诊断。"),
                OnEnter = delegate { TourGoPage(6); },
                Target = delegate { return ScreenRectOf(_pgPerf); }
            });
            if (Edition.Sponsor && _pgLook != null)
            {
                l.Add(new TourStep
                {
                    Title = L.T("外观"),
                    Text = L.T("赞助版专属：这里可以换主题色调、背景图和视频壁纸，还能调界面遮罩的透明度。"),
                    OnEnter = delegate { TourGoPage(7); },
                    Target = delegate { return ScreenRectOf(_pgLook); }
                });
            }
            l.Add(new TourStep
            {
                Title = L.T("教程结束"),
                Text = L.T("以上就是启动器的主要界面。点「完成 ✓」就可以开始用了；以后想再看一遍，到「日志」页点「新手引导」随时都能重看。"),
                OnEnter = delegate { TourGoPage(0); },
                Target = null
            });
            return l;
        }

        private void LoadSettingsToUi()
        {
            _tRoot.Text = _ctx.Root;
            _tTarget.Text = _ctx.TargetConfigDir;
            _tSortDir.Text = _ctx.SortDir;
            _nKeep.Value = Math.Max(_nKeep.Minimum, Math.Min(_nKeep.Maximum, _st.KeepBackups));
            _chk[0].Checked = _st.AutoBackup;
            _chk[1].Checked = _st.ClearConfig;
            _chk[2].Checked = _st.SyncGameConfig;
            _chk[3].Checked = _st.StartSteam;
            _chk[4].Checked = _st.WarnNonAscii;
            _chk[5].Checked = _st.MinimizeAfterLaunch;
            _chk[6].Checked = _st.ReplaceEveryTime;
            _chk[7].Checked = _st.PrecheckOnLaunch;
            _lbSetStatus.Text = L.T("设置文件：") + _st.IniPath;
        }

        private void UpdateAllUi()
        {
            string packName = _ctx.Root;
            try { packName = new DirectoryInfo(_ctx.Root).Name; } catch { }
            _lbPackName.Text = packName;
            _lbPackMeta.Text = "RimWorld " + _ctx.GameVersion + "\r\n" + _schemes.Count + L.T(" 个排序方案 · ") + ModIndex.Count + L.T(" 个本地模组");
            if (_hub != null)
            {
                _hub.PackName = packName;
                _hub.VersionText = "RimWorld " + _ctx.GameVersion;
                _hub.ModCountText = (_current == null ? L.T("未选择排序") : (_current.Mods.Count + L.T(" 个模组")));
                _hub.SchemeText = (_current == null ? L.T("未选择排序方案") : _current.Name);
                if (!_busy)
                    _hub.LaunchSubText = (_current == null ? L.T("请先选择排序方案") : (L.T("准备就绪 · ") + _current.Mods.Count + L.T(" 模组")));
                _hub.Invalidate();
            }

            _rowK[0].Text = L.T("当前排序方案");
            _rowV[0].Text = _current == null ? L.T("未选择") : _current.Name;
            _rowK[1].Text = L.T("模组数量");
            _rowV[1].Text = _current == null ? "-" : (_current.Mods.Count + L.T(" 个"));
            _rowK[2].Text = L.T("运行状态");
            if (_rowV[2].Text == null || _rowV[2].Text.Length == 0) _rowV[2].Text = L.T("就绪");

            // 顶部提示条：先看有没有认出整合包，其次看中文路径
            bool looksPack = Directory.Exists(_ctx.PackConfigDir)
                && (File.Exists(Path.Combine(_ctx.Root, "RimWorld\\RimWorldWin64.exe")) || File.Exists(Path.Combine(_ctx.Root, "RimWorld\\RimWorld.exe")));
            if (!_ctx.Ok)
            {
                _showBanner = true;
                _banner.Visible = true;
                _banner.Fill = Color.FromArgb(255, 235, 233);
                _banner.Border = Color.FromArgb(226, 138, 130);
                _lbBanner.ForeColor = Color.FromArgb(163, 42, 36);
                if (looksPack)
                {
                    _lbBanner.Text = L.T("环境检查没通过：\r\n")
                        + (_ctx.Problems.Count > 0 ? _ctx.Problems[0] : L.T("有项目没通过")) + "\r\n"
                        + L.T("详细情况见【日志】页，或点【绑定整合包文件夹…】重新指定。");
                }
                else
                {
                    _lbBanner.Text = L.T("没有认出整合包：\r\n")
                        + (_ctx.Problems.Count > 0 ? _ctx.Problems[0] : L.T("找不到整合包目录")) + "\r\n"
                        + L.T("请到【设置】页点【绑定整合包文件夹…】，选里面有 RimWorld、Config、排序文件 的那一层。");
                }
            }
            else if (_ctx.NonAscii)
            {
                _showBanner = true;
                _banner.Visible = true;
                _banner.Fill = Color.FromArgb(196, 58, 12, 26);
                _banner.Border = Color.FromArgb(255, 120, 140);
                _lbBanner.ForeColor = Pal.WarnText;
                _lbBanner.Text = L.T("注意：游戏路径包含中文（") + _ctx.NonAsciiSample + "）。\r\n"
                    + L.T("RimWorld 在中文路径下可能无法加载模组。建议把整合包移动到纯英文路径，例如 D:\\RimWorldPack。");
            }
            else { _banner.Visible = false; _showBanner = false; }
            LayoutRight();

            // 信息行
            string[] v = new string[10];
            v[0] = _ctx.Root;
            v[1] = _ctx.GameExe + (File.Exists(_ctx.GameExe) ? "" : L.T("（缺失）"));
            v[2] = _ctx.GameVersion;
            v[3] = _current == null ? L.T("未选择") : _current.Name + "（" + _current.Format + "）";
            v[4] = _current == null ? "-" : (_current.Mods.Count + L.T(" 个，本地缺失 ") + _current.Missing + L.T(" 个"));
            v[5] = ModIndex.Ready ? (ModIndex.Count + L.T(" 个 packageId")) : L.T("正在统计…");
            v[6] = _ctx.SaveDataDir + (_ctx.PortableData ? L.T("（便携）") : "");
            v[7] = _ctx.SortDir;
            v[8] = _ctx.BackupDir;
            if (_ctx.HasMarker)
                v[9] = _ctx.PackId.Length > 0 ? (L.T("已写入 · ") + _ctx.PackId) : L.T("已写入");
            else
                v[9] = L.T("未写入（请点【绑定整合包文件夹…】）");
            for (int i = 0; i < _infoV.Length; i++) _infoV[i].Text = v[i];

            if (!_ctx.Ok) _btnLaunch.SubText = L.T("请先绑定整合包文件夹");
            else if (_btnLaunch.SubText == L.T("准备就绪") || _btnLaunch.SubText == null || _btnLaunch.SubText.Length == 0)
                _btnLaunch.SubText = _current == null ? L.T("请先选择排序方案") : (_current.Mods.Count + L.T(" 个模组 · ") + _current.Name);
            _btnLaunch.Invalidate();

            if (_current != null)
            {
                _lbSortHint.Text = L.T("当前选中：") + _current.Name + "（" + _current.Describe() + "）";
            }
            else _lbSortHint.Text = L.T("还没有选择排序方案");

            for (int i = 0; i < _cards.Count; i++) _cards[i].SetSelected(_cards[i].Scheme == _current);
            UpdateCheckStates();
        }

        private void UpdateCheckStates()
        {
            // 没有备份目录就先禁用还原按钮
            _btnRestore.Enabled = Directory.Exists(_ctx.BackupDir) && ConfigDeployer.ListBackups(_ctx.BackupDir).Count > 0;
        }

        private void SetStatus(string text)
        {
            _rowV[2].Text = text;
            Log.Info(text);
        }

        // =================================================================
        //  排序方案
        // =================================================================
        private void ReloadSchemes(bool announce)
        {
            try
            {
                _schemes = SortSchemeLoader.Load(_ctx);
                if (announce) Log.Info(L.T("重新扫描排序文件完成，共 ") + _schemes.Count + L.T(" 个方案"));
            }
            catch (Exception ex) { Log.Error(L.T("扫描排序文件失败"), ex); _schemes = new List<SortScheme>(); }

            EvaluateSchemes();
            BuildCards();
            PickDefaultScheme();
            UpdateAllUi();
        }

        private void EvaluateSchemes()
        {
            if (!ModIndex.Ready) return;
            for (int i = 0; i < _schemes.Count; i++) ModIndex.Evaluate(_schemes[i]);
            for (int i = 0; i < _cards.Count; i++) _cards[i].Invalidate();
            LayoutCards();
        }

        private void PickDefaultScheme()
        {
            SortScheme pick = null;
            if (!string.IsNullOrEmpty(_st.LastScheme))
            {
                for (int i = 0; i < _schemes.Count; i++)
                    if (string.Equals(_schemes[i].SourcePath, _st.LastScheme, StringComparison.OrdinalIgnoreCase)) { pick = _schemes[i]; break; }
            }
            if (pick == null)
            {
                for (int i = 0; i < _schemes.Count; i++) if (_schemes[i].IsBuiltIn) { pick = _schemes[i]; break; }
            }
            if (pick == null && _schemes.Count > 0) pick = _schemes[0];
            _current = pick;
        }

        private void BuildCards()
        {
            _sortList.Controls.Clear();
            for (int i = 0; i < _cards.Count; i++) _cards[i].Dispose();
            _cards.Clear();

            for (int i = 0; i < _schemes.Count; i++)
            {
                ZSchemeCard c = new ZSchemeCard();
                c.Scheme = _schemes[i];
                c.Picked += delegate(object s, EventArgs e)
                {
                    ZSchemeCard card = s as ZSchemeCard;
                    if (card == null) return;
                    PickScheme(card.Scheme);
                };
                _sortList.Controls.Add(c);
                _cards.Add(c);
            }
            LayoutCards();
        }

        private void PickScheme(SortScheme s)
        {
            _current = s;
            if (s != null)
            {
                _st.LastScheme = s.SourcePath;
                _st.Save();
                Log.Info(L.T("已选择排序方案：") + s.Name + "（" + s.Mods.Count + L.T(" 个模组）"));
            }
            for (int i = 0; i < _cards.Count; i++) _cards[i].SetSelected(_cards[i].Scheme == s);
            UpdateAllUi();
        }

        // =================================================================
        //  日志显示
        // =================================================================
        private void OnLogLine(string line)
        {
            try
            {
                if (!IsHandleCreated || IsDisposed) return;
                BeginInvoke((MethodInvoker)delegate
                {
                    AppendMini(line);
                });
            }
            catch { }
        }

        private void AppendMini(string line)
        {
            try
            {
                if (_txtMini == null) return;
                if (_txtMini.Lines.Length > 300)
                {
                    string[] ls = _txtMini.Lines;
                    StringBuilder sb = new StringBuilder();
                    for (int i = ls.Length - 200; i < ls.Length; i++) sb.AppendLine(ls[i]);
                    _txtMini.Text = sb.ToString();
                }
                _txtMini.AppendText(line + "\r\n");
                if (_page == 3) _txtLog.AppendText(line + "\r\n");
            }
            catch { }
        }

        private void RefreshLogText() { RefreshLogText(true); }

        /// <summary>
        /// body=false 时只更新路径标签：启动时没必要把两千行日志塞进隐藏页的 TextBox，
        /// 那一次赋值本身就够让首屏顿一下，等玩家真点进日志页再填。
        /// </summary>
        private void RefreshLogText(bool body)
        {
            try
            {
                if (body)
                {
                    _txtLog.Text = Log.TailText(2000);
                    _txtLog.SelectionStart = _txtLog.TextLength;
                    _txtLog.ScrollToCaret();
                }
                _lbLogPath.Text = L.T("日志文件：") + (Log.FilePath == null ? L.T("(不可写)") : Log.FilePath)
                    + L.T("    游戏日志：") + _ctx.PlayerLog;
            }
            catch { }
        }

        // =================================================================
        //  一键启动
        // =================================================================
        private void SetBusy(bool busy)
        {
            _busy = busy;
            _btnLaunch.Enabled = !busy;
            _btnApply.Enabled = !busy;
            _btnPickSort.Enabled = !busy;
            if (_btnExport != null) { _btnExport.Enabled = !busy; _btnImport.Enabled = !busy; }
            if (busy) { _btnLaunch.SubText = L.T("正在处理配置，请稍候…"); }
            else if (_btnLaunch.SubText != L.T("游戏运行中") && _current != null)
                _btnLaunch.SubText = _current.Mods.Count + L.T(" 个模组 · ") + _current.Name;
            _btnLaunch.Invalidate();
            if (_hub != null)
            {
                _hub.LaunchSubText = busy ? L.T("正在处理配置…") : (_current == null ? L.T("请先选择排序方案") : (L.T("准备就绪 · ") + _current.Mods.Count + L.T(" 模组")));
                _hub.Invalidate();
            }
            if (_loading != null)
            {
                if (busy) _loading.ShowOverlay(L.T("正在启动，请稍候…"), L.T("正在套用排序并写入配置，几秒就好"));
                else _loading.HideOverlay();
            }
        }

        private void StartGame()
        {
            if (_busy) return;

            if (_current == null)
            {
                MessageBox.Show(this, L.T("还没有选择排序方案。\n请先在【排序】页里选一个方案。"),
                    L.T("感恩的心❤，感谢有你！"), MessageBoxButtons.OK, MessageBoxIcon.Information);
                SwitchPage(1);
                return;
            }

            if (!File.Exists(_ctx.GameExe))
            {
                MessageBox.Show(this, L.T("没有找到游戏主程序：\n") + _ctx.GameExe + L.T("\n\n请到【设置】页确认整合包根目录是否正确。"),
                    L.T("找不到游戏"), MessageBoxButtons.OK, MessageBoxIcon.Error);
                SwitchPage(2);
                return;
            }

            if (_ctx.Problems.Count > 0)
            {
                StringBuilder sb = new StringBuilder(L.T("环境检查没通过：\n\n"));
                for (int i = 0; i < _ctx.Problems.Count; i++) sb.AppendLine("· " + _ctx.Problems[i]);
                sb.AppendLine(L.T("\n仍然要尝试启动吗？（大概率会失败）"));
                sb.AppendLine();
                sb.Append(L.T("点【是】去设置页手动绑定整合包文件夹；点【否】仍然尝试启动。"));
                if (MessageBox.Show(this, sb.ToString(), L.T("环境有问题"), MessageBoxButtons.YesNo, MessageBoxIcon.Warning) == DialogResult.Yes)
                {
                    SwitchPage(2);
                    BindPackFolder();
                    return;
                }
            }

            if (_ctx.NonAscii && _st.WarnNonAscii)
            {
                string msg = L.T("检测到游戏路径里含有中文：\n\n") + _ctx.Root + "\n\n"
                    + L.T("RimWorld 在中文路径下经常无法加载模组（这是游戏本身的限制）。\n")
                    + L.T("建议把整个整合包文件夹改成英文名，例如 RimWorldPack。\n\n")
                    + L.T("仍要继续启动吗？");
                if (MessageBox.Show(this, msg, L.T("路径包含中文"), MessageBoxButtons.OKCancel, MessageBoxIcon.Warning) != DialogResult.OK) return;
            }

            // 启动前模组体检：依赖、顺序、兼容性、版本、上次日志归因
            // 默认不做——体检要扫 170+ 个模组再啃几十 MB 的 Player.log，玩家只想秒开。
            // 需要时到【设置】勾「启动前做模组体检」，这里才跑。
            ModAnalysisResult pre = null;
            if (_st.PrecheckOnLaunch)
            {
                try
                {
                    SetStatus(L.T("正在做启动前模组体检…"));
                    Cursor.Current = Cursors.WaitCursor;
                    Application.DoEvents();
                    pre = ModAnalyzer.Analyze(_ctx, _current);
                    ModAnalyzer.AnalyzePlayerLog(_ctx, _current, pre);
                }
                catch (Exception ex)
                {
                    Log.Warn(L.T("启动前模组体检失败：") + ex.Message);
                }
                finally
                {
                    Cursor.Current = Cursors.Default;
                }

                if (pre != null) Log.Info(pre.SummaryText());

                if (pre != null && (pre.HasErrors || pre.Suspects.Count > 0))
                {
                    string msg = pre.SummaryText();
                    msg += L.T("\r\n\r\n是否生成新的排序方案并继续启动？\r\n")
                        + L.T("是：生成智能/安全排序（不会删除模组）\r\n")
                        + L.T("否：按当前排序继续\r\n")
                        + L.T("取消：先不启动");
                    DialogResult dr = MessageBox.Show(this, msg, L.T("启动前模组体检"),
                        MessageBoxButtons.YesNoCancel, MessageBoxIcon.Warning);
                    if (dr == DialogResult.Cancel) return;
                    if (dr == DialogResult.Yes)
                    {
                        string path = pre.Suspects.Count > 0
                            ? ModAnalyzer.WriteSafeScheme(_ctx, _current, pre)
                            : ModAnalyzer.WriteSuggestedScheme(_ctx, _current, pre);
                        if (string.IsNullOrEmpty(path))
                        {
                            MessageBox.Show(this, L.T("生成新排序失败，详见日志。"), L.T("启动前体检"), MessageBoxButtons.OK, MessageBoxIcon.Error);
                            return;
                        }
                        _st.LastScheme = path;
                        _st.Save();
                        ReloadSchemes(true);
                        if (_current == null)
                        {
                            MessageBox.Show(this, L.T("新排序生成后无法加载，请到排序页手动选择。"), L.T("启动前体检"), MessageBoxButtons.OK, MessageBoxIcon.Warning);
                            return;
                        }
                        Log.Info(L.T("启动前体检：已切换到新排序 ") + path);
                    }
                }
            }

            SetBusy(true);
            SetStatus(L.T("正在套用配置…"));

            _worker = new BackgroundWorker();
            _worker.WorkerReportsProgress = true;
            _worker.DoWork += delegate(object s, DoWorkEventArgs e)
            {
                BackgroundWorker w = s as BackgroundWorker;
                DeployResult r = ConfigDeployer.Deploy(_ctx, _current, _st, delegate(string msg)
                {
                    if (w != null) w.ReportProgress(0, msg);
                });
                e.Result = r;
            };
            _worker.ProgressChanged += delegate(object s, ProgressChangedEventArgs e)
            {
                SetStatus(Convert.ToString(e.UserState));
            };
            _worker.RunWorkerCompleted += delegate(object s, RunWorkerCompletedEventArgs e)
            {
                if (IsDisposed || Disposing) return;
                OnDeployDone(e);
            };
            _worker.RunWorkerAsync();
        }

        private void OnDeployDone(RunWorkerCompletedEventArgs e)
        {
            SetBusy(false);

            if (e.Error != null)
            {
                Log.Error(L.T("替换配置时出错"), e.Error);
                ShowLaunchError(L.T("替换配置时出错：") + e.Error.Message);
                return;
            }

            DeployResult r = e.Result as DeployResult;
            if (r == null)
            {
                ShowLaunchError(L.T("替换配置时出现未知问题（没有返回结果）。"));
                return;
            }

            if (r.DidBackup) Log.Info(L.T("原配置已备份到：") + r.BackupPath);
            for (int i = 0; i < r.Warnings.Count; i++) Log.Warn(r.Warnings[i]);

            if (r.Errors.Count > 0)
            {
                StringBuilder sb = new StringBuilder(L.T("启动前准备失败：\n\n"));
                for (int i = 0; i < r.Errors.Count; i++) sb.AppendLine("· " + r.Errors[i]);
                ShowLaunchError(sb.ToString());
                return;
            }

            SetStatus(L.T("配置已就绪，正在启动游戏…"));
            UpdateCheckStates();
            LaunchGame();
        }

        private void LaunchGame()
        {
            ThreadPool.QueueUserWorkItem(delegate(object o)
            {
                try { if (_st.StartSteam) SteamHelp.EnsureRunning(); }
                catch (Exception ex) { Log.Warn(L.T("Steam 检查失败：") + ex.Message); }
                try
                {
                    if (IsHandleCreated && !IsDisposed)
                        BeginInvoke((MethodInvoker)delegate { DoStartProcess(); });
                }
                catch { }
            });
        }

        private void DoStartProcess()
        {
            try
            {
                Process p = GameLauncher.Start(_ctx);
                SetStatus(L.T("游戏已启动（PID ") + p.Id + L.T("），已切到运行监测"));
                _btnLaunch.SubText = L.T("游戏运行中");
                _btnLaunch.Invalidate();
                PerfStart(p);
                MonitorProcess(p);
                if (_st.MinimizeAfterLaunch) WindowState = FormWindowState.Minimized;
            }
            catch (InvalidDataException ex)
            {
                Log.Error(L.T("启动前检查没通过"), ex);
                MessageBox.Show(this, ex.Message + "\r\n\r\n"
                    + L.T("这通常说明：\r\n")
                    + L.T("· 整合包没解压完整（主程序损坏 / 0 字节）\r\n")
                    + L.T("· 或者这个包不是 Windows 版（Linux / 安卓版）\r\n")
                    + L.T("· 或者只复制了部分文件\r\n\r\n")
                    + L.T("建议：把整合包重新完整解压一遍，再用【设置】页的【绑定整合包文件夹…】指过去。"),
                    L.T("启动前检查没通过"), MessageBoxButtons.OK, MessageBoxIcon.Warning);
            }
            catch (Exception ex)
            {
                Log.Error(L.T("启动游戏失败"), ex);
                ShowLaunchError(L.T("启动游戏失败：") + ex.Message);
            }
        }

        /// <summary>把游戏 PID 交给采样器，并自动切到监测页。</summary>
        private void PerfStart(Process p)
        {
            PerfStart(p, true);
        }

        /// <summary>把游戏 PID 交给采样器。switchPage=false 用于「游戏已经在跑，自动吸附」，不抢用户页面。</summary>
        private void PerfStart(Process p, bool switchPage)
        {
            if (_perf == null || _perfPage == null || p == null) return;
            try
            {
                _perfPage.GamePid = p.Id;
                _perfPage.GameStart = DateTime.Now;
                _perfPage.GameEnd = DateTime.MinValue;
                _perfPage.GameExited = false;
                _perfPage.ExitCode = -1;
                _perfPage.SuspectedCrash = false;
                try { _perfPage.GameName = Path.GetFileName(_ctx.GameExe); } catch { }
                _perf.ClearHistory();
                _perf.Start(p.Id, 1000);
                _perfPage.Invalidate();
                if (switchPage) SwitchPage(6);
                Log.Info((switchPage ? L.T("运行监测已开始采样，PID=") : L.T("检测到游戏已在运行，自动开始采样，PID=")) + p.Id);
            }
            catch (Exception ex)
            {
                Log.Warn(L.T("运行监测启动失败：") + ex.Message);
            }
        }

        // ── 常态监测：不管游戏是从主页、RimCrow 还是 Steam 拉起来的，只要它跑着就记录 ──
        private System.Windows.Forms.Timer _perfWatch;

        private void StartPerfWatch()
        {
            if (_perfWatch != null) return;
            try
            {
                _perfWatch = new System.Windows.Forms.Timer();
                _perfWatch.Interval = 2000;
                _perfWatch.Tick += delegate { PerfWatchTick(); };
                _perfWatch.Start();
            }
            catch (Exception ex) { Log.Warn(L.T("运行监测巡检启动失败：") + ex.Message); }
        }

        private void PerfWatchTick()
        {
            if (IsDisposed || Disposing) { try { _perfWatch.Stop(); } catch { } return; }
            if (_perf == null || _perfPage == null) return;

            // 正在采样：盯住进程还在不在（外部启动的那份没有 Exited 事件，只能轮询）
            if (_perfPage.GamePid > 0 && !_perfPage.GameExited)
            {
                bool alive;
                try { using (Process q = Process.GetProcessById(_perfPage.GamePid)) { alive = !q.HasExited; } }
                catch { alive = false; }
                if (!alive) PerfStop(-1, false);
                return;
            }

            // 待机中：看看是不是已经有人把游戏开起来了
            Process found = FindGameProcess();
            if (found != null) PerfStart(found, false);
        }

        /// <summary>找当前正在运行的 RimWorld 进程；优先认整合包里的那个 exe。</summary>
        private Process FindGameProcess()
        {
            string name = "";
            try { name = Path.GetFileNameWithoutExtension(_ctx.GameExe); } catch { }
            if (string.IsNullOrEmpty(name))
            {
                try { name = Path.GetFileNameWithoutExtension(_ctx.GameExeAlt); } catch { }
            }
            if (string.IsNullOrEmpty(name)) name = "RimWorldWin64";

            Process[] all;
            try { all = Process.GetProcessesByName(name); }
            catch { return null; }
            if (all == null || all.Length == 0) return null;

            string want = "";
            try { want = Path.GetFullPath(_ctx.GameExe).ToLowerInvariant(); } catch { }
            Process first = null;
            for (int i = 0; i < all.Length; i++)
            {
                if (first == null) first = all[i];
                try
                {
                    string pth = all[i].MainModule == null ? "" : all[i].MainModule.FileName;
                    if (!string.IsNullOrEmpty(pth) && want.Length > 0 && pth.ToLowerInvariant() == want)
                        return all[i];
                }
                catch { }
            }
            // 名字对得上、但读不到路径（权限 / 换盘）也算，别让玩家白等
            return first;
        }

        /// <summary>游戏退出：停采样、标状态、顺手导出一份诊断（崩了不用等人点导出）。</summary>
        private void PerfStop(int code)
        {
            PerfStop(code, true);
        }

        /// <summary>knownExit=false：进程是外部启动的，拿不到退出码，别按「崩溃」判。</summary>
        private void PerfStop(int code, bool knownExit)
        {
            if (_perf == null) return;
            try
            {
                _perf.Stop();
                if (_perfPage != null)
                {
                    _perfPage.GameEnd = DateTime.Now;
                    _perfPage.GameExited = true;
                    _perfPage.ExitCode = knownExit ? code : -1;
                    _perfPage.SuspectedCrash = knownExit && code != 0;
                    _perfPage.Invalidate();
                    string summary;
                    string csv = _perf.ExportCsv(_perfPage.ExportDir,
                        !knownExit ? "exit" : (code != 0 ? "crash" : "exit"), out summary);
                    if (!string.IsNullOrEmpty(csv))
                        Log.Info(L.T("运行诊断已导出：") + csv);
                    if (!string.IsNullOrEmpty(summary)) Log.Info(summary);
                }
            }
            catch (Exception ex)
            {
                Log.Warn(L.T("运行监测收尾失败：") + ex.Message);
            }
        }

        private void MonitorProcess(Process p)
        {
            ThreadPool.QueueUserWorkItem(delegate(object o)
            {
                bool exited = false;
                try
                {
                    // 原来是等 3 分钟就放弃，玩久了退出就检测不到；改成一直等到真退出
                    while (!exited)
                    {
                        exited = p.WaitForExit(30000);
                        if (!exited && (IsDisposed || Disposing)) return;
                    }
                }
                catch { return; }
                if (!exited) return;

                int code = 0;
                try { code = p.ExitCode; } catch { }
                Log.Info(L.T("游戏进程已退出，退出代码 = ") + code);
                try
                {
                    if (IsHandleCreated && !IsDisposed)
                        BeginInvoke((MethodInvoker)delegate { PerfStop(code); });
                }
                catch { }
                if (code != 0)
                {
                    try
                    {
                        if (IsHandleCreated && !IsDisposed)
                            BeginInvoke((MethodInvoker)delegate
                            {
                                _btnLaunch.SubText = L.T("上次启动崩溃了");
                                _btnLaunch.Invalidate();
                                string head = L.T("游戏启动后崩了。\r\n\r\n")
                                    + L.T("退出代码：") + code + "（0x" + unchecked((uint)code).ToString("X8") + "）\r\n"
                                    + L.T("含义：") + ExitCodes.Explain(code) + "\r\n\r\n"
                                    + L.T("建议按这个顺序排查：\r\n") + ExitCodes.Advice(code);
                                ShowLaunchError(head);
                            });
                    }
                    catch { }
                }
                else
                {
                    try
                    {
                        if (IsHandleCreated && !IsDisposed)
                            BeginInvoke((MethodInvoker)delegate { _btnLaunch.SubText = L.T("游戏已关闭"); _btnLaunch.Invalidate(); });
                    }
                    catch { }
                }
            });
        }

        private string LogLocationsText()
        {
            StringBuilder sb = new StringBuilder();
            sb.AppendLine("· " + _ctx.PlayerLog);
            sb.AppendLine("· " + _ctx.LocalLowLogsDir);
            sb.AppendLine("· " + _ctx.GameLogsDir);
            sb.AppendLine("· " + _ctx.GameCrashesDir);
            if (Log.FilePath != null) sb.AppendLine("· " + Log.FilePath);
            return sb.ToString();
        }

        private void ShowLaunchError(string msg)
        {
            string report = null;
            try { report = Diag.SaveReport(_ctx, _current, _st); }
            catch (Exception ex) { Log.Warn(L.T("生成诊断报告失败：") + ex.Message); }

            // 不再甩一屏纯文本：提炼成「结论 + 关键值高亮 + 三条建议」
            AlertForm a = AlertForm.FromMessage(msg, L.T("游戏没能正常启动"), AlertKind.Error);
            a.SubLine = DateTime.Now.ToString("yyyy-MM-dd HH:mm")
                + (_ctx == null || string.IsNullOrEmpty(_ctx.Root) ? "" : "  ·  " + _ctx.Root);
            if (string.IsNullOrEmpty(a.BigNote)) a.BigNote = L.T("游戏进程异常退出");
            if (a.Steps.Count == 0)
            {
                a.Steps.Add(L.T("先换个排序方案再启动一次"));
                a.Steps.Add(L.T("看【日志】页的 Player.log 有没有 ERROR"));
                a.Steps.Add(L.T("把诊断报告发给社区管理员"));
            }
            a.PrimaryText = L.T("打开日志文件夹");
            a.OnPrimary = delegate
            {
                try { PathHelpOpen(DirOrFile(_ctx.LocalLowLogsDir, _ctx.PlayerLog)); }
                catch (Exception ex) { Log.Warn(L.T("打开日志目录失败：") + ex.Message); }
            };
            if (!string.IsNullOrEmpty(report))
            {
                string rp = report;
                a.SecondText = L.T("复制报告路径");
                a.FootNote = L.T("诊断报告已生成：") + rp;
                a.OnSecond = delegate { try { Clipboard.SetText(rp); } catch { } };
            }
            Log.Warn(L.T("启动异常提示：") + (a.BigValue.Length > 0 ? L.T("退出代码 ") + a.BigValue : msg));
            a.FitHeight();
            a.ShowDialog(this);
        }

        private void MakeReport(bool showResult)
        {
            try
            {
                string f = Diag.SaveReport(_ctx, _current, _st);
                if (showResult)
                {
                    DialogResult dr = MessageBox.Show(this,
                        L.T("诊断报告已生成：\n\n") + f + L.T("\n\n把这个 txt 文件发给社区管理员即可。\n\n现在打开它所在的文件夹吗？"),
                        L.T("诊断报告"), MessageBoxButtons.YesNo, MessageBoxIcon.Information);
                    if (dr == DialogResult.Yes) PathHelpOpen(f);
                }
            }
            catch (Exception ex)
            {
                Log.Error(L.T("生成诊断报告失败"), ex);
                MessageBox.Show(this, L.T("生成诊断报告失败：") + ex.Message, L.T("出错了"), MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
        }

        // =================================================================
        //  设置 / 还原
        // =================================================================
        private void SaveSettingsFromUi()
        {
            _st.Root = _tRoot.Text.Trim();
            string targetText = _tTarget.Text.Trim();
            // 便携模式的默认目录不写死绝对路径，否则整合包换个盘/换台电脑就失效
            if (_ctx != null && _ctx.PortableData && PathHelp.SamePath(targetText, _ctx.TargetConfigDir))
                _st.TargetConfigDir = "";
            else
                _st.TargetConfigDir = targetText;
            _st.SortDirOverride = _tSortDir.Text.Trim();
            _st.KeepBackups = (int)_nKeep.Value;
            _st.AutoBackup = _chk[0].Checked;
            _st.ClearConfig = _chk[1].Checked;
            _st.ReplaceEveryTime = _chk[6].Checked;
            _st.SyncGameConfig = _chk[2].Checked;
            _st.StartSteam = _chk[3].Checked;
            _st.WarnNonAscii = _chk[4].Checked;
            _st.MinimizeAfterLaunch = _chk[5].Checked;
            _st.PrecheckOnLaunch = _chk[7].Checked;
            _st.Save();
            Log.Info(L.T("设置已保存：") + _st.IniPath);
            Redetect();
            _lbSetStatus.Text = L.T("已保存 · ") + DateTime.Now.ToString("HH:mm:ss");
        }

        /// <summary>一键切换整合包（含 1.6 / 1.7 版本隔离）。</summary>
        private void SwitchPackDialog()
        {
            string settingsDir = (_ctx == null) ? "" : _ctx.SettingsDir;
            if (string.IsNullOrEmpty(settingsDir))
                settingsDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), L.T("ZOGOS创世神启动器"));

            List<PackEntry> list = PackRegistry.Load(settingsDir);
            if (_ctx != null && !string.IsNullOrEmpty(_ctx.Root))
            {
                PackEntry cur = PackRegistry.Upsert(list, _ctx, _st.LastScheme);
                if (cur != null && string.IsNullOrEmpty(cur.PackId)) cur.PackId = _st.PackId;
                PackRegistry.Save(settingsDir, list);
            }

            if (list.Count == 0)
            {
                MessageBox.Show(this, L.T("还没有导入过任何整合包。\r\n\r\n先点【导入整合包】，或者到【设置】页用【绑定整合包文件夹…】指一个。"),
                    L.T("没有可切换的整合包"), MessageBoxButtons.OK, MessageBoxIcon.Information);
                return;
            }

            using (PackSwitchForm f = new PackSwitchForm(list, _st.PackId))
            {
                if (f.ShowDialog(this) != DialogResult.OK || f.Selected == null) return;
                string err, newRoot;
                bool ok = PackSwitcher.Switch(f.Selected, _st, Application.StartupPath, out newRoot, out err);
                if (!ok)
                {
                    MessageBox.Show(this, err == null ? L.T("切换失败") : err, L.T("切换失败"), MessageBoxButtons.OK, MessageBoxIcon.Warning);
                    return;
                }
                Redetect();
                SetStatus(L.T("已切换到：") + f.Selected.DisplayName);
                MessageBox.Show(this, L.T("切换完成。\r\n\r\n整合包：") + f.Selected.DisplayName + L.T("\r\n版本：") + f.Selected.VersionText
                    + L.T("\r\n\r\n点【启动游戏】就能玩这个包了。"), L.T("切换成功"), MessageBoxButtons.OK, MessageBoxIcon.Information);
            }
        }

        private void Redetect()
        {
            _ctx = PackContext.Detect(Application.StartupPath, _st, _st.Root, _st.TargetConfigDir, null);
            if (!string.IsNullOrEmpty(_ctx.Root))
            {
                _st.Root = _ctx.Root;
                _st.PackId = _ctx.PackId;
                _st.Save();
            }
            Log.Info(L.T("重新检测完成，整合包根目录 = ") + _ctx.Root);
            ReloadSchemes(true);
            LoadSettingsToUi();
            UpdateAllUi();
            if (_ctx.Problems.Count == 0) SetStatus(L.T("检测通过，可以启动"));
        }

        private void RestoreFromBackup()
        {
            List<string> backups = ConfigDeployer.ListBackups(_ctx.BackupDir);
            if (backups.Count == 0)
            {
                MessageBox.Show(this, L.T("还没有任何备份。\n\n备份目录：") + _ctx.BackupDir,
                    L.T("没有备份"), MessageBoxButtons.OK, MessageBoxIcon.Information);
                return;
            }

            using (FolderBrowserDialog d = new FolderBrowserDialog())
            {
                d.Description = L.T("选择要还原的备份文件夹（默认已指向最新的备份）");
                d.SelectedPath = backups[0];
                if (d.ShowDialog(this) != DialogResult.OK) return;

                string sel = d.SelectedPath;
                if (MessageBox.Show(this,
                    L.T("确定用这个备份覆盖当前的游戏配置吗？\n\n") + sel + L.T("\n\n（当前配置会先被自动备份一次，可以再还原回来）"),
                    L.T("确认还原"), MessageBoxButtons.OKCancel, MessageBoxIcon.Warning) != DialogResult.OK) return;

                DeployResult r;
                try { r = ConfigDeployer.Restore(sel, _ctx.TargetConfigDir); }
                catch (Exception ex)
                {
                    Log.Error(L.T("还原失败"), ex);
                    MessageBox.Show(this, L.T("还原失败：") + ex.Message, L.T("出错了"), MessageBoxButtons.OK, MessageBoxIcon.Error);
                    return;
                }

                StringBuilder sb = new StringBuilder();
                sb.AppendLine(L.T("还原完成。"));
                sb.AppendLine(L.T("复制文件数：") + r.Copied);
                if (r.Errors.Count > 0)
                {
                    sb.AppendLine();
                    sb.AppendLine(L.T("有 ") + r.Errors.Count + L.T(" 个问题："));
                    for (int i = 0; i < r.Errors.Count && i < 10; i++) sb.AppendLine("· " + r.Errors[i]);
                }
                MessageBox.Show(this, sb.ToString(), L.T("还原完成"), MessageBoxButtons.OK, MessageBoxIcon.Information);
                UpdateAllUi();
            }
        }

        private void BrowseInto(TextBox target, string desc)
        {
            using (FolderBrowserDialog d = new FolderBrowserDialog())
            {
                d.Description = desc;
                try
                {
                    string cur = target.Text.Trim();
                    if (cur.Length > 0 && Directory.Exists(cur)) d.SelectedPath = cur;
                }
                catch { }
                if (d.ShowDialog(this) == DialogResult.OK) target.Text = d.SelectedPath;
            }
        }

        private void BindPackFolder()
        {
            using (FolderBrowserDialog d = new FolderBrowserDialog())
            {
                d.Description = L.T("选择整合包文件夹（里面要有 RimWorld、Config、排序文件 这三个文件夹）");
                try { if (Directory.Exists(_ctx.Root)) d.SelectedPath = _ctx.Root; } catch { }
                if (d.ShowDialog(this) != DialogResult.OK) return;

                string sel = d.SelectedPath;
                bool strict; List<string> notes; string pid;
                int sc = PackDetector.Score(sel, out strict, out notes, out pid);
                if (sc <= 0)
                {
                    MessageBox.Show(this, L.T("这个文件夹读不到内容，可能路径不对。"), L.T("绑定失败"), MessageBoxButtons.OK, MessageBoxIcon.Error);
                    return;
                }

                if (!strict)
                {
                    string miss = "";
                    if (!File.Exists(Path.Combine(sel, "RimWorld\\RimWorldWin64.exe"))) miss += L.T("· 缺少 RimWorld\\RimWorldWin64.exe\r\n");
                    if (!File.Exists(Path.Combine(sel, "Config\\ModsConfig.xml"))) miss += L.T("· 缺少 Config\\ModsConfig.xml\r\n");
                    if (!Directory.Exists(Path.Combine(sel, L.T("排序文件")))) miss += L.T("· 缺少 排序文件 文件夹\r\n");
                    if (MessageBox.Show(this, L.T("这个文件夹好像不是整合包目录：\r\n\r\n") + miss
                        + L.T("\r\n整合包目录应该是【里面有 RimWorld、Config、排序文件 的那一层】。\r\n\r\n仍然要绑定这个文件夹吗？"),
                        L.T("好像不是整合包目录"), MessageBoxButtons.YesNo, MessageBoxIcon.Warning) != DialogResult.Yes) return;
                }

                string err;
                if (!PackMarker.Write(sel, pid, out err))
                {
                    MessageBox.Show(this, L.T("识别令牌写入失败：") + err + L.T("\r\n\r\n可能是这个文件夹没有写入权限（例如放在 C:\\Program Files 下面）。"),
                        L.T("写入失败"), MessageBoxButtons.OK, MessageBoxIcon.Error);
                    return;
                }

                _st.Root = sel;
                _st.PackId = PackMarker.ReadPackId(sel);
                _st.Save();
                Log.Info(L.T("已手动绑定整合包：") + sel + L.T("（识别令牌 ") + _st.PackId + "）");

                Redetect();
                MessageBox.Show(this, L.T("绑定成功！\r\n\r\n整合包：") + sel + L.T("\r\n识别令牌：") + _st.PackId
                    + L.T("\r\n\r\n以后这个文件夹改名字或者搬到别处，启动器也能认出它。"),
                    L.T("感恩的心❤，感谢有你！"), MessageBoxButtons.OK, MessageBoxIcon.Information);
            }
        }

        private void BuildShare()
        {
            _pgShare = new TransparentPanel();            _pgShare.DragWindow = true;
            _pgShare.BackColor = Color.Transparent;

            _shareCard = new ZCard();
            _shareCard.CornerColor = Color.Transparent;
            _shareCard.SeeThrough = true;
            _shareCard.Fill = Color.FromArgb(158, 7, 13, 27);
            _shareCard.Resize += delegate(object s, EventArgs e) { LayoutShare(); };

            _lbShareTitle = MkLabel(L.T("导出 / 导入整合包"), Fonts.B(11f), Pal.TextMain, ContentAlignment.MiddleLeft);
            _lbShareDesc = MkLabel(L.T("导出的 zip 里带启动器识别令牌，别人用启动器导入就能直接玩。下面是 ZOGOS 整合包格式规范。"), Fonts.F(8.5f), Pal.TextSub, ContentAlignment.MiddleLeft);
            _shareCard.Controls.Add(_lbShareTitle);
            _shareCard.Controls.Add(_lbShareDesc);

            _txtSpec = new TextBox();
            _txtSpec.Multiline = true;
            _txtSpec.ReadOnly = true;
            _txtSpec.ScrollBars = ScrollBars.Both;
            _txtSpec.WordWrap = true;
            _txtSpec.BorderStyle = BorderStyle.FixedSingle;
            _txtSpec.BackColor = Color.FromArgb(6, 12, 24);
            _txtSpec.ForeColor = Pal.TextMain;
            _txtSpec.Font = Fonts.F(8.5f);
            _txtSpec.Text = PackSpec.Text();
            _shareCard.Controls.Add(_txtSpec);

            _btnExport = MkBtn(L.T("导出整合包…"), 150, 36);
            _btnExport.SetFont(Fonts.B(9f));
            _btnExport.Click += delegate(object s, EventArgs e) { ExportPack(); };
            _btnImport = MkBtn(L.T("导入整合包…"), 150, 36);
            _btnImport.SetFont(Fonts.B(9f));
            _btnImport.Click += delegate(object s, EventArgs e) { ImportPack(); };
            _btnOpenOut = MkBtn(L.T("打开上次导出"), 160, 36);
            _btnOpenOut.BorderColor = Color.FromArgb(196, 212, 230);
            _btnOpenOut.TextColor = Pal.TextMain;
            _btnOpenOut.Click += delegate(object s, EventArgs e)
            {
                if (_lastExportZip.Length > 0 && File.Exists(_lastExportZip)) PathHelpOpen(_lastExportZip);
                else PathHelpOpen(_ctx.Root);
            };
            _btnCopySpec = MkBtn(L.T("复制格式规范"), 140, 36);
            _btnCopySpec.BorderColor = Color.FromArgb(196, 212, 230);
            _btnCopySpec.TextColor = Pal.TextMain;
            _btnCopySpec.Click += delegate(object s, EventArgs e)
            {
                try { Clipboard.SetText(PackSpec.Text()); SetStatus(L.T("格式规范已复制到剪贴板")); }
                catch (Exception ex) { MessageBox.Show(this, L.T("复制失败：") + ex.Message, L.T("提示"), MessageBoxButtons.OK, MessageBoxIcon.Warning); }
            };
            _btnWorkshop = MkBtn(L.T("创意工坊搜索…"), 170, 36);
            _btnWorkshop.SetFont(Fonts.B(9f));
            _btnWorkshop.Click += delegate(object s, EventArgs e) { OpenWorkshop(); };
            _shareCard.Controls.Add(_btnExport);
            _shareCard.Controls.Add(_btnImport);
            _shareCard.Controls.Add(_btnOpenOut);
            _shareCard.Controls.Add(_btnCopySpec);
            _shareCard.Controls.Add(_btnWorkshop);

            _pgShare.Controls.Add(_shareCard);
        }

        private void LayoutShare()
        {
            int w = _shareCard.ClientSize.Width, h = _shareCard.ClientSize.Height;
            if (w < 300 || h < 300) return;
            int m = 22;
            _lbShareTitle.Bounds = new Rectangle(m, 16, w - m * 2, 26);
            _lbShareDesc.Bounds = new Rectangle(m, 44, w - m * 2, 20);
            int btnH = 36;
            int btnY = h - 22 - btnH;
            int top = 74;
            int th = btnY - 12 - top;
            if (th < 100) th = 100;
            _txtSpec.Bounds = new Rectangle(m, top, w - m * 2, th);
            int x = w - m;
            x -= 140; _btnCopySpec.Bounds = new Rectangle(x, btnY, 140, btnH);
            x -= 8 + 160; _btnOpenOut.Bounds = new Rectangle(x, btnY, 160, btnH);
            x -= 8 + 150; _btnImport.Bounds = new Rectangle(x, btnY, 150, btnH);
            x -= 8 + 150; _btnExport.Bounds = new Rectangle(x, btnY, 150, btnH);
            x -= 8 + 170; _btnWorkshop.Bounds = new Rectangle(x, btnY, 170, btnH);
        }

        private void OpenWorkshop()
        {
            OpenInDrawer(new WorkshopForm(_st, _ctx), L.T("创意工坊"), null);
        }

        /// <summary>建内嵌抽屉：整块盖住主体区，顶部一条 P3 识别条 + 关闭键。</summary>
        private void CreateDrawer()
        {
            _drawer = new TransparentPanel();   // 透明抽屉：第 1 级页面没有底板时能看到主窗视频
            _drawer.Visible = false;
            _drawer.Paint += delegate(object s, PaintEventArgs e)
            {
                Graphics g = e.Graphics;
                g.SmoothingMode = SmoothingMode.AntiAlias;
                Rectangle r = _drawer.ClientRectangle;
                using (LinearGradientBrush b = new LinearGradientBrush(
                    new Rectangle(0, 0, Math.Max(2, r.Width), 56), Color.FromArgb(14, 50, 98), Color.FromArgb(5, 16, 34), 0f))
                    g.FillRectangle(b, 0, 0, r.Width, 56);
                using (SolidBrush rb = new SolidBrush(P3.Brand)) g.FillRectangle(rb, 0, 54, r.Width, 2);
                using (SolidBrush cb = new SolidBrush(P3.Cyan)) g.FillRectangle(cb, 0, 50, r.Width, 1);
                using (Pen p = new Pen(Color.FromArgb(110, P3.Cyan), 1f))
                    g.DrawRectangle(p, 0, 0, Math.Max(1, r.Width - 1), Math.Max(1, r.Height - 1));
            };
            this.Controls.Add(_drawer);

            _drawerTitle = new Label();
            _drawerTitle.BackColor = Color.Transparent;
            _drawerTitle.ForeColor = P3.Paper;
            _drawerTitle.Font = P3.C(12.5f, true);
            _drawerTitle.TextAlign = ContentAlignment.MiddleLeft;
            _drawer.Controls.Add(_drawerTitle);

            _drawerClose = new ZButton();
            _drawerClose.Text = L.T("关闭");
            _drawerClose.SetFont(P3.C(9.5f, true));
            _drawerClose.Skew = -8;
            _drawerClose.BorderColor = P3.A(P3.Cyan, 150);
            _drawerClose.TextColor = P3.Paper;
            _drawerClose.BackNormal = Color.FromArgb(120, 8, 22, 44);
            _drawerClose.BackHover = Color.FromArgb(230, P3.Danger);
            _drawerClose.BackDown = Color.FromArgb(230, 180, 24, 52);
            _drawerClose.Click += delegate(object s, EventArgs e) { CloseDrawer(); };
            _drawer.Controls.Add(_drawerClose);

            _drawerBody = new TransparentPanel();
            _drawer.Controls.Add(_drawerBody);
        }

        /// <summary>把任意 Form 塞进抽屉：TopLevel=false + 无边框 + 填满内容区，业务代码不用改。</summary>
        private void OpenInDrawer(Form f, string title, Action<DialogResult> after)
        {
            if (_drawer == null || f == null) return;
            CloseDrawerSilent();

            f.TopLevel = false;
            f.FormBorderStyle = FormBorderStyle.None;
            f.Dock = DockStyle.Fill;
            f.FormClosed += delegate(object s, FormClosedEventArgs e)
            {
                DialogResult r = DialogResult.Cancel;
                try { r = f.DialogResult; } catch { }
                try
                {
                    BeginInvoke((MethodInvoker)delegate
                    {
                        if (_drawerForm == f) { _drawerForm = null; _drawer.Visible = false; }
                        try { f.Dispose(); } catch { }
                        if (after != null) after(r);
                    });
                }
                catch { }
            };

            _drawerBody.Controls.Add(f);
            _drawerForm = f;
            _drawerTitle.Text = title;
            _drawer.Visible = true;
            _drawer.BringToFront();
            if (_wipe != null) _wipe.BringToFront();
            AnimateDrawerIn();
            try { f.Show(); } catch (Exception ex) { Log.Warn(L.T("内嵌面板打开失败：") + ex.Message); }
        }

        private FastClock _drawerAnim;
        private Rectangle _drawerTo;
        private float _drawerT;

        /// <summary>抽屉从右侧滑进来：和主页一样的转场，别让二级界面硬切。</summary>
        private void AnimateDrawerIn()
        {
            try
            {
                if (_drawer == null || !_drawer.Visible) return;
                _drawerTo = _drawer.Bounds;
                if (_drawerAnim == null)
                {
                    _drawerAnim = new FastClock(this, 15);
                    _drawerAnim.Tick += delegate(object s, EventArgs e) { StepDrawer(); };
                }
                _drawerT = 0f;
                _drawer.Left = ClientSize.Width;
                _drawerAnim.Start();
            }
            catch { }
        }

        private void StepDrawer()
        {
            try
            {
                if (_drawer == null) { _drawerAnim.Stop(); return; }
                _drawerT += 15f / 240f;
                float p = _drawerT;
                if (p >= 1f) p = 1f;
                float e = 1f - (float)Math.Pow(1f - p, 3);
                int dx = (int)((1f - e) * (_drawerTo.Left >= ClientSize.Width ? 0 : (ClientSize.Width - _drawerTo.Left)));
                _drawer.Left = _drawerTo.Left + dx;
                if (p >= 1f)
                {
                    _drawerAnim.Stop();
                    _drawer.Bounds = _drawerTo;
                }
            }
            catch { try { _drawerAnim.Stop(); } catch { } }
        }
        private void CloseDrawer()
        {
            if (_drawerForm != null) { try { _drawerForm.Close(); } catch { } }
            else if (_drawer != null) _drawer.Visible = false;
        }

        private void CloseDrawerSilent()
        {
            Form f = _drawerForm;
            _drawerForm = null;
            if (f != null)
            {
                try { _drawerBody.Controls.Remove(f); f.Dispose(); } catch { }
            }
            if (_drawer != null) _drawer.Visible = false;
        }

        private void OpenModGraph()
        {
            if (_current == null)
            {
                MessageBox.Show(this, L.T("先选择一个排序方案，再打开模组网状图。"), L.T("模组管理"), MessageBoxButtons.OK, MessageBoxIcon.Information);
                SwitchPage(1);
                return;
            }
            ModGraphForm gf = new ModGraphForm(_ctx, _st, _current);
            OpenInDrawer(gf, L.T("模组管理"), delegate(DialogResult r)
            {
                if (r != DialogResult.OK) return;
                bool launch = false;
                try { launch = gf.LaunchAfter; } catch { }
                ReloadSchemes(true);
                if (launch) StartGame();
            });
        }

        private void ShowMoreMenu()
        {
            ContextMenuStrip menu = new ContextMenuStrip();
            menu.BackColor = Color.FromArgb(9, 16, 30);
            menu.ForeColor = Pal.TextMain;
            menu.RenderMode = ToolStripRenderMode.System;
            menu.Font = Fonts.F(9f);
            menu.Items.Add(L.T("排序选择"), null, delegate(object s, EventArgs e) { SwitchPage(1); });
            menu.Items.Add(L.T("路径设置"), null, delegate(object s, EventArgs e) { SwitchPage(2); });
            menu.Items.Add(L.T("运行日志"), null, delegate(object s, EventArgs e) { SwitchPage(3); });
            menu.Items.Add(L.T("分享 / 导出"), null, delegate(object s, EventArgs e) { SwitchPage(4); });
            if (Edition.Sponsor)
                menu.Items.Add(L.T("外观 / 视频背景"), null, delegate(object s, EventArgs e) { SwitchPage(5); });
            else
                menu.Items.Add(L.T("外观（赞助版）"), null, delegate(object s, EventArgs e) {
                    MessageBox.Show(this, L.T("自定义主题和视频背景是赞助版功能。"), L.T("外观"), MessageBoxButtons.OK, MessageBoxIcon.Information);
                });
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add(L.T("呼叫苏苏 AI 诊断"), null, delegate(object s, EventArgs e) { CallSusu(false); });
            menu.Items.Add(L.T("切换整合包"), null, delegate(object s, EventArgs e) { SwitchPackDialog(); });
            menu.Items.Add(L.T("整合包资源获取"), null, delegate(object s, EventArgs e) { SwitchPage(5); });
            menu.Items.Add(L.T("赞助创作者"), null, delegate(object s, EventArgs e) { OpenSponsor(); });
            Point p = _hub.PointToScreen(new Point(_hub.Width / 2 - 90, 60));
            menu.Show(p);
        }

        private void ExportPack()
        {
            if (_ctx == null || !_ctx.Ok)
            {
                MessageBox.Show(this, L.T("还没认出整合包，先到【设置】页点【绑定整合包文件夹…】再导出。"), L.T("导出整合包"), MessageBoxButtons.OK, MessageBoxIcon.Warning);
                return;
            }
            DialogResult dr = MessageBox.Show(this,
                L.T("要把游戏本体和模组一起打包吗？\r\n\r\n")
                + L.T("【是】完整包：含 RimWorld 本体 + 全部模组，体积很大（几个 GB），别人解压就能玩。\r\n\r\n")
                + L.T("【否】轻量包：只含 Config、排序文件、识别令牌，体积很小，适合发给已经有这套整合包的人。\r\n\r\n")
                + L.T("【取消】不导出。"),
                L.T("导出整合包"), MessageBoxButtons.YesNoCancel, MessageBoxIcon.Question);
            if (dr == DialogResult.Cancel) return;
            bool full = (dr == DialogResult.Yes);

            string outZip;
            using (SaveFileDialog d = new SaveFileDialog())
            {
                d.Title = L.T("选择导出位置");
                d.Filter = L.T("ZOGOS 整合包 (*.zip)|*.zip");
                d.FileName = PackSpec.SuggestName(_ctx, _current, full);
                try { d.InitialDirectory = Path.GetDirectoryName(_ctx.Root.TrimEnd((char)92)); } catch { }
                if (d.ShowDialog(this) != DialogResult.OK) return;
                outZip = d.FileName;
            }

            SetBusy(true);
            SetStatus(full ? L.T("正在导出完整包（可能要几分钟）…") : L.T("正在导出轻量包…"));
            _worker = new BackgroundWorker();
            _worker.WorkerReportsProgress = true;
            _worker.DoWork += delegate(object s, DoWorkEventArgs e)
            {
                BackgroundWorker w = s as BackgroundWorker;
                ExportResult rr = PackExporter.Export(_ctx, _current, full, outZip,
                    delegate(string m) { if (w != null) w.ReportProgress(0, m); },
                    delegate(int i, int n, string name)
                    {
                        if (w != null) w.ReportProgress(0, L.T("打包 ") + i + "/" + n + "   " + name);
                    });
                e.Result = rr;
            };
            _worker.ProgressChanged += delegate(object s, ProgressChangedEventArgs e)
            {
                string m = Convert.ToString(e.UserState);
                if (!string.IsNullOrEmpty(m)) SetStatus(m);
            };
            _worker.RunWorkerCompleted += delegate(object s, RunWorkerCompletedEventArgs e)
            {
                if (IsDisposed || Disposing) return;
                SetBusy(false);
                ExportResult rr = e.Result as ExportResult;
                if (e.Error != null || rr == null || !rr.Success)
                {
                    string msg = e.Error != null ? e.Error.Message : (rr != null && rr.Errors.Count > 0 ? rr.Errors[0] : L.T("未知错误"));
                    Log.Error(L.T("导出失败：") + msg);
                    MessageBox.Show(this, L.T("导出失败：") + msg, L.T("导出整合包"), MessageBoxButtons.OK, MessageBoxIcon.Error);
                    return;
                }
                _lastExportZip = rr.ZipPath;
                for (int i = 0; i < rr.Warnings.Count; i++) Log.Warn(rr.Warnings[i]);
                SetStatus(L.T("导出完成：") + Path.GetFileName(rr.ZipPath) + "（" + PackExporter.Human(rr.ZipBytes) + "）");
                if (MessageBox.Show(this, L.T("导出完成！\r\n\r\n文件：") + rr.ZipPath + L.T("\r\n大小：") + PackExporter.Human(rr.ZipBytes)
                    + L.T("\r\n文件数：") + rr.Files + L.T("\r\n\r\n现在打开它所在的文件夹吗？"), L.T("导出整合包"),
                    MessageBoxButtons.YesNo, MessageBoxIcon.Information) == DialogResult.Yes)
                    PathHelpOpen(rr.ZipPath);
            };
            _worker.RunWorkerAsync();
        }

        private void ImportPack()
        {
            string zip;
            using (OpenFileDialog d = new OpenFileDialog())
            {
                d.Title = L.T("选择整合包压缩包");
                d.Filter = L.T("整合包 (*.zip;*.7z;*.rar)|*.zip;*.7z;*.rar|所有文件 (*.*)|*.*");
                try { d.InitialDirectory = Path.GetDirectoryName(_ctx.Root.TrimEnd((char)92)); } catch { }
                if (d.ShowDialog(this) != DialogResult.OK) return;
                zip = d.FileName;
            }

            // 极简整合包走另一条流水线（建实例 + 按 ID 现下），不走整体解压
            bool isMini = false;
            try { isMini = MiniPack.Inspect(zip).Mods.Count > 0; } catch { }
            if (isMini) { HandleDroppedZip(zip); return; }

            SetStatus(L.T("正在检查压缩包…"));
            ZipPackInfo info;
            try { info = PackImporter.Inspect(zip); }
            catch
            {
                // 不是 ZOGOS 包：交给野包流水线（它自带结构上报）
                SetStatus("");
                HandleForeignZip(zip);
                return;
            }
            if (!info.IsZogosPack)
            {
                SetStatus("");
                HandleForeignZip(zip);
                return;
            }

            string head = info.IsZogosPack ? L.T("检测到 ZOGOS 整合包") : L.T("注意：没找到识别令牌，可能不是本启动器导出的包");
            if (MessageBox.Show(this, head + "\r\n\r\n" + info.Describe() + L.T("\r\n继续导入吗？"), L.T("导入整合包"),
                MessageBoxButtons.OKCancel, MessageBoxIcon.Question) != DialogResult.OK) return;

            string dest;
            using (FolderBrowserDialog d = new FolderBrowserDialog())
            {
                d.Description = L.T("选择解压到哪个文件夹（会在里面生成整合包文件夹）");
                try { d.SelectedPath = Path.GetDirectoryName(_ctx.Root.TrimEnd((char)92)); } catch { }
                if (d.ShowDialog(this) != DialogResult.OK) return;
                dest = d.SelectedPath;
            }

            SetBusy(true);
            SetStatus(L.T("正在解压…"));
            _worker = new BackgroundWorker();
            _worker.WorkerReportsProgress = true;
            _worker.DoWork += delegate(object s, DoWorkEventArgs e)
            {
                BackgroundWorker w = s as BackgroundWorker;
                List<string> errs = new List<string>();
                int n = PackImporter.Extract(zip, dest, delegate(int i, int all, string name)
                {
                    if (w != null) w.ReportProgress(0, L.T("解压 ") + i + "/" + all + "   " + name);
                }, errs);
                e.Result = new object[] { n, errs };
            };
            _worker.ProgressChanged += delegate(object s, ProgressChangedEventArgs e)
            {
                string m = Convert.ToString(e.UserState);
                if (!string.IsNullOrEmpty(m)) SetStatus(m);
            };
            _worker.RunWorkerCompleted += delegate(object s, RunWorkerCompletedEventArgs e)
            {
                if (IsDisposed || Disposing) return;
                SetBusy(false);
                if (e.Error != null)
                {
                    Log.Error(L.T("导入失败"), e.Error);
                    MessageBox.Show(this, L.T("导入失败：") + e.Error.Message, L.T("导入整合包"), MessageBoxButtons.OK, MessageBoxIcon.Error);
                    return;
                }
                object[] res = e.Result as object[];
                int n = (res != null && res.Length > 0) ? (int)res[0] : 0;
                List<string> errs = (res != null && res.Length > 1) ? (res[1] as List<string>) : null;
                if (errs != null) for (int i = 0; i < errs.Count && i < 20; i++) Log.Warn(L.T("导入：") + errs[i]);
                SetStatus(L.T("解压完成，共 ") + n + L.T(" 个文件"));

                string found = PackImporter.FindPackRoot(dest);
                if (string.IsNullOrEmpty(found))
                {
                    MessageBox.Show(this, L.T("解压完成（") + n + L.T(" 个文件），但没在里面找到整合包。\r\n\r\n")
                        + L.T("如果内容没问题，可以到【设置】页点【绑定整合包文件夹…】手动指过去。\r\n\r\n解压位置：") + dest,
                        L.T("导入完成"), MessageBoxButtons.OK, MessageBoxIcon.Information);
                    PathHelpOpen(dest);
                    return;
                }
                if (MessageBox.Show(this, L.T("解压完成，共 ") + n + L.T(" 个文件。\r\n\r\n整合包位置：\r\n") + found
                    + L.T("\r\n\r\n现在把它设为当前整合包吗？（会自动写识别令牌并切换过去）"), L.T("导入完成"),
                    MessageBoxButtons.YesNo, MessageBoxIcon.Information) == DialogResult.Yes)
                {
                    _st.Root = found;
                    _st.PackId = PackMarker.ReadPackId(found);
                    _st.Save();
                    Log.Info(L.T("导入整合包完成，已切换到：") + found);
                    Redetect();
                }
                else PathHelpOpen(found);
            };
            _worker.RunWorkerAsync();
        }

        // ── 整合包：拖进来就装 ──────────────────────────────
        // 两条流水线：极简包（按工坊 ID 现下）/ 第三方野包（直接解 Mods 那一支）
        private static bool IsPackDrop(string path)
        {
            if (string.IsNullOrEmpty(path)) return false;
            try
            {
                if (Directory.Exists(path)) return ForeignPack.ResolveArchive(path) != null;
                string ext = Path.GetExtension(path).ToLowerInvariant();
                return ext == ".zip" || ext == ".7z" || ext == ".rar";
            }
            catch { return false; }
        }

        private void HandleDroppedZip(string path)
        {
            if (string.IsNullOrEmpty(path)) return;

            string zip = path;
            if (Directory.Exists(path))
            {
                // 网盘包里最常见的形态：外面套一层同名文件夹，真包在里面
                zip = ForeignPack.ResolveArchive(path);
                if (string.IsNullOrEmpty(zip))
                {
                    MessageBox.Show(this, L.T("这个文件夹里没找到压缩包（zip / 7z / rar）。"),
                        L.T("无法识别"), MessageBoxButtons.OK, MessageBoxIcon.Information);
                    return;
                }
            }
            string ext = "";
            try { ext = Path.GetExtension(zip).ToLowerInvariant(); } catch { }
            if (ext != ".zip" && ext != ".7z" && ext != ".rar") return;

            if (ext == ".zip")
            {
                MiniPackSpec spec = null;
                try { spec = MiniPack.Inspect(zip); } catch { }
                if (spec != null && spec.Mods.Count > 0)
                {
                    HandleMiniPackZip(zip, spec);
                    return;
                }
            }
            HandleForeignZip(zip);
        }

        private void HandleMiniPackZip(string zip, MiniPackSpec spec)
        {
            if (spec == null) { try { spec = MiniPack.Inspect(zip); } catch { } }
            if (spec == null || spec.Mods == null)
            {
                Log.Warn(L.T("这个包不像极简包，转按野包处理：") + zip);
                HandleForeignZip(zip);
                return;
            }
            if (MessageBox.Show(this, L.T("检测到极简整合包\r\n\r\n") + spec.Describe()
                + L.T("\r\n会新建一个独立实例并开始下载模组，继续吗？"), L.T("极简整合包"),
                MessageBoxButtons.OKCancel, MessageBoxIcon.Question) != DialogResult.OK) return;

            string dest;
            using (FolderBrowserDialog d = new FolderBrowserDialog())
            {
                d.Description = L.T("选择装到哪个文件夹（会在里面生成「") + spec.Name + L.T("」实例目录）");
                try { d.SelectedPath = Path.GetDirectoryName((_ctx != null && !string.IsNullOrEmpty(_ctx.Root) ? _ctx.Root : zip).TrimEnd((char)92)); } catch { }
                if (d.ShowDialog(this) != DialogResult.OK) return;
                dest = d.SelectedPath;
            }

            string bodyZip = FindBodyZip();
            string srcRoot = CurrentSrcRoot();

            SetBusy(true);
            SetStatus(L.T("正在安装极简整合包…"));
            // 一根条走完全程：本体、本地模组、逐个工坊下载、登记
            ProgressForm pf = new ProgressForm(L.T("极简整合包 · ") + spec.Name);
            pf.Show(this);
            PackProgress pp = pf.Progress;
            pp.Set(L.T("准备安装"), spec.Name, 1);
            pf.Log(spec.Describe());

            BackgroundWorker bw = new BackgroundWorker();
            bw.WorkerReportsProgress = true;
            bw.DoWork += delegate(object s, DoWorkEventArgs e)
            {
                BackgroundWorker w = s as BackgroundWorker;
                List<string> failed = new List<string>();
                string err;
                string root = MiniPack.Build(spec, dest, bodyZip, srcRoot, null, delegate(string msg)
                {
                    if (w != null) w.ReportProgress(0, msg);
                }, failed, out err, pp);
                e.Result = new object[] { root, err, failed };
            };
            bw.ProgressChanged += delegate(object s, ProgressChangedEventArgs e)
            {
                string m = Convert.ToString(e.UserState);
                if (!string.IsNullOrEmpty(m)) { SetStatus(m); pf.Log(m); }
            };
            bw.RunWorkerCompleted += delegate(object s, RunWorkerCompletedEventArgs e)
            {
                object[] r = e.Result as object[];
                bool ok = e.Error == null && r != null && r[0] != null;
                if (ok) pp.Done(L.T("安装完成"));
                else pp.Fail(e.Error != null ? e.Error.Message : (r != null && r[1] != null ? Convert.ToString(r[1]) : L.T("安装失败")));
                System.Windows.Forms.Timer close = new System.Windows.Forms.Timer();
                close.Interval = ok ? 1100 : 2600;
                close.Tick += delegate
                {
                    close.Stop(); close.Dispose();
                    try { pf.Close(); } catch { }
                    AfterPackInstalled(L.T("极简整合包"), r, e.Error);
                };
                close.Start();
            };
            bw.RunWorkerAsync();
        }

        /// <summary>第三方野包：只解 Mods 那一支，本体用本机的。</summary>
        private void HandleForeignZip(string zip)
        {
            ForeignLayout lay = null;
            try
            {
                SetStatus(L.T("正在分析压缩包结构（大包要等一会儿）…"));
                lay = ForeignPack.Probe(zip);
            }
            catch (Exception ex)
            {
                Log.Error(L.T("野包结构分析失败"), ex);
            }
            SetStatus("");

            if (lay == null || !lay.Ok)
            {
                if (lay == null)
                {
                    MessageBox.Show(this, L.T("这个压缩包读不出结构。"), L.T("无法识别"),
                        MessageBoxButtons.OK, MessageBoxIcon.Information);
                    return;
                }
                // 完全无法兼容：同一张体检卡切到「无法兼容」态，主按钮是「发布到服务器」
                ForeignScore bad = ForeignScore.Evaluate(lay, !string.IsNullOrEmpty(CurrentSrcRoot()), CurrentGameVersion());
                if (ForeignScoreForm.Ask(this, lay, bad, false) == DialogResult.Yes)
                    ReportForeignLayout(lay);
                return;
            }

            // 导入前先体检：分数 + 分项 + 问题清单
            ForeignScore score = ForeignScore.Evaluate(lay, !string.IsNullOrEmpty(CurrentSrcRoot()), CurrentGameVersion());
            if (ForeignScoreForm.Ask(this, lay, score, true) != DialogResult.OK) return;

            string dest;
            using (FolderBrowserDialog d = new FolderBrowserDialog())
            {
                d.Description = L.T("选择装到哪个文件夹（会在里面生成「") + lay.Name + L.T("」实例目录）");
                try { d.SelectedPath = Path.GetDirectoryName((_ctx != null && !string.IsNullOrEmpty(_ctx.Root) ? _ctx.Root : zip).TrimEnd((char)92)); } catch { }
                if (d.ShowDialog(this) != DialogResult.OK) return;
                dest = d.SelectedPath;
            }

            string bodyZip = FindBodyZip();
            string srcRoot = CurrentSrcRoot();

            SetBusy(true);
            SetStatus(L.T("正在安装第三方整合包…"));
            BackgroundWorker bw = new BackgroundWorker();
            bw.WorkerReportsProgress = true;
            bw.DoWork += delegate(object s, DoWorkEventArgs e)
            {
                BackgroundWorker w = s as BackgroundWorker;
                List<string> failed = new List<string>();
                string err;
                string root = ForeignPack.Build(lay, dest, bodyZip, srcRoot, delegate(string msg)
                {
                    if (w != null) w.ReportProgress(0, msg);
                }, failed, out err);
                e.Result = new object[] { root, err, failed };
            };
            bw.ProgressChanged += delegate(object s, ProgressChangedEventArgs e)
            {
                string m = Convert.ToString(e.UserState);
                if (!string.IsNullOrEmpty(m)) SetStatus(m);
            };
            bw.RunWorkerCompleted += delegate(object s, RunWorkerCompletedEventArgs e)
            {
                AfterPackInstalled(L.T("第三方整合包"), e.Result as object[], e.Error, BuildScoreReport(score));
            };
            bw.RunWorkerAsync();
        }

        private string CurrentGameVersion()
        {
            try { return _ctx == null ? "" : _ctx.GameVersion; } catch { return ""; }
        }

        /// <summary>导入结束弹窗里附的「这个包可能有什么问题」。</summary>
        private static string BuildScoreReport(ForeignScore score)
        {
            if (score == null) return "";
            StringBuilder sb = new StringBuilder();
            sb.AppendLine(L.T("体检：") + score.Total + L.T(" / 100（") + score.Grade + L.T("）"));
            for (int i = 0; i < score.Issues.Count; i++) sb.AppendLine("  · " + score.Issues[i]);
            return sb.ToString();
        }

        /// <summary>认不出结构时：把包的目录清单写成报告，落盘 + 上报发布台后台。</summary>
        private void ReportForeignLayout(ForeignLayout lay)
        {
            string md;
            string json = ForeignPack.SaveReport(lay, out md);
            if (string.IsNullOrEmpty(json))
            {
                MessageBox.Show(this, L.T("报告没能写到本机，请检查磁盘权限。"), L.T("包结构报告"),
                    MessageBoxButtons.OK, MessageBoxIcon.Warning);
                return;
            }
            string url = (_st == null) ? "" : _st.ReportUrl;
            string umsg;
            bool ok = ForeignPack.Upload(url, json, md, out umsg);
            string head = ok
                ? L.T("结构报告已交给发布台后台。\r\n\r\n")
                : L.T("结构报告已存在本机，等后台接入后会自动补传。\r\n\r\n");
            MessageBox.Show(this, head + umsg + L.T("\r\n\r\n本机档案：") + json,
                L.T("包结构报告"), MessageBoxButtons.OK, MessageBoxIcon.Information);
        }

        private string FindBodyZip()
        {
            try
            {
                string bodyDir = Path.Combine(Application.StartupPath, L.T("游戏本体"));
                if (Directory.Exists(bodyDir))
                {
                    string[] zs = Directory.GetFiles(bodyDir, "*.zip");
                    if (zs.Length > 0) return zs[0];
                }
            }
            catch { }
            return "";
        }

        private string CurrentSrcRoot()
        {
            if (_ctx != null && _ctx.Ok && !string.IsNullOrEmpty(_ctx.Root)) return _ctx.Root;
            return _st == null ? "" : _st.Root;
        }

        /// <summary>极简包 / 野包装完后的同一套收尾：报结果、可切换过去。</summary>
        private void AfterPackInstalled(string title, object[] res, Exception error)
        {
            AfterPackInstalled(title, res, error, "");
        }

        private void AfterPackInstalled(string title, object[] res, Exception error, string extra)
        {
            if (IsDisposed || Disposing) return;
            SetBusy(false);
            if (error != null)
            {
                Log.Error(title + L.T("安装异常"), error);
                MessageBox.Show(this, L.T("安装失败：") + error.Message, title, MessageBoxButtons.OK, MessageBoxIcon.Error);
                return;
            }
            string root = (res != null && res.Length > 0) ? Convert.ToString(res[0]) : null;
            string err = (res != null && res.Length > 1) ? Convert.ToString(res[1]) : null;
            List<string> failed = (res != null && res.Length > 2) ? res[2] as List<string> : null;

            if (string.IsNullOrEmpty(root))
            {
                MessageBox.Show(this, L.T("安装没能完成：\r\n\r\n") + (err == null ? L.T("未知原因") : err),
                    title, MessageBoxButtons.OK, MessageBoxIcon.Warning);
                return;
            }

            StringBuilder sb = new StringBuilder();
            sb.AppendLine(L.T("实例已建好：") + root);
            if (!string.IsNullOrEmpty(extra))
            {
                sb.AppendLine();
                sb.AppendLine(L.T("这个包可能存在的问题："));
                sb.Append(extra);
            }
            if (failed != null && failed.Count > 0)
            {
                sb.AppendLine();
                sb.AppendLine(L.T("有 ") + failed.Count + L.T(" 个模组没下下来（其余已就位）："));
                for (int i = 0; i < failed.Count && i < 12; i++) sb.AppendLine("  · " + failed[i]);
                if (failed.Count > 12) sb.AppendLine("  …");
            }
            sb.AppendLine();
            sb.AppendLine(L.T("现在切过去用这个整合包吗？"));
            SetStatus(title + L.T("安装完成"));
            if (MessageBox.Show(this, sb.ToString(), title, MessageBoxButtons.YesNo, MessageBoxIcon.Information) == DialogResult.Yes)
            {
                _st.Root = root;
                _st.PackId = PackMarker.ReadPackId(root);
                _st.Save();
                Log.Info(L.T("已切换整合包实例：") + root);
                Redetect();
            }
        }

        private static Color ThemeAccent(int i)
        {
            if (i == 1) return Color.FromArgb(43, 122, 220);
            if (i == 2) return Color.FromArgb(40, 164, 122);
            if (i == 3) return Color.FromArgb(124, 92, 214);
            return Color.FromArgb(226, 74, 130);
        }

        private bool _feedBuilt;

        /// <summary>「资源」页：把整合包资源获取整块嵌进页面，不再只挂在抽屉里。
        /// 这里只建一层空面板；里面的门厅（GateForm：背景图、一堆按钮、动画计时器、在线活动请求）
        /// 等真正切到这一页时再 EnsureFeedBuilt() 现建 —— 启动路径上不再背这个包袱。</summary>
        private void BuildFeed()
        {
            _pgFeed = new TransparentPanel();            _pgFeed.DragWindow = true;
            _pgFeed.BackColor = Color.Transparent;
            _feedBuilt = false;
        }

        /// <summary>第一次打开「资源」页时才真正建门厅（GateForm）。</summary>
        private void EnsureFeedBuilt()
        {
            if (_feedBuilt || _pgFeed == null || _pgFeed.IsDisposed) return;
            _feedBuilt = true;
            try
            {
                // 门厅：两扇门（一源 / 二源通道），进门后才是资源表格
                GateForm f = new GateForm(_st, _ctx);
                f.Embedded = true;
                // 极简包从资源页下完 → 主窗接管，开进度条装包
                f.MiniPackZipRequested += delegate(string zipPath)
                {
                    try { HandleMiniPackZip(zipPath, null); }
                    catch (Exception ex) { Log.Error(L.T("安装极简包失败"), ex); }
                };
                f.TopLevel = false;
                f.FormBorderStyle = FormBorderStyle.None;
                f.Dock = DockStyle.Fill;
                _pgFeed.Controls.Add(f);
                f.Show();
            }
            catch (Exception ex) { Log.Error(L.T("资源页装载失败：") + ex.Message); }
        }

        /// <summary>运行监测页：游戏一启动就自动切过来，崩了也能回看最后一屏。</summary>
        private void BuildPerf()
        {
            _pgPerf = new TransparentPanel();
            _pgPerf.DragWindow = true;
            _pgPerf.BackColor = Color.Transparent;

            if (_perf == null)
            {
                _perf = new PerfSampler();
                _perf.MaxPoints = 3600;
            }
            _perfPage = new PerfPage();
            _perfPage.Sampler = _perf;
            _perfPage.Dock = DockStyle.Fill;
            _perfPage.ExportDir = Path.Combine(_ctx.Root, "ZOGOS_诊断");
            _pgPerf.Controls.Add(_perfPage);
        }

        private void BuildLook()
        {
            _pgLook = new TransparentPanel();            _pgLook.DragWindow = true;
            _pgLook.BackColor = Color.Transparent;
            _lookCard = new ZCard();
            _lookCard.CornerColor = Color.Transparent;
            _lookCard.SeeThrough = true;
            _lookCard.Fill = Color.FromArgb(158, 7, 13, 27);
            _lookCard.Resize += delegate(object s, EventArgs e) { LayoutLook(); };

            _lbLookTitle = MkLabel(L.T("外观设置"), Fonts.B(11f), Pal.TextMain, ContentAlignment.MiddleLeft);
            _lbLookTheme = MkLabel(L.T("主题色调（点一下立刻换）"), Fonts.F(8.5f), Pal.TextSub, ContentAlignment.MiddleLeft);
            _lbLookBg = MkLabel(L.T("背景图片（点了立即生效）"), Fonts.F(8.5f), Pal.TextSub, ContentAlignment.MiddleLeft);
            _lookCard.Controls.Add(_lbLookTitle);
            _lookCard.Controls.Add(_lbLookTheme);
            _lookCard.Controls.Add(_lbLookBg);

            for (int i = 0; i < _thBtns.Length; i++)
            {
                int idx = i;
                ZButton b = MkBtn(Pal.ThemeNames[i], 126, 42);
                b.SetFont(Fonts.B(9f));
                b.BorderColor = ThemeAccent(i);
                b.TextColor = ThemeAccent(i);
                b.BackNormal = Color.FromArgb(10, 18, 32);
                b.BackHover = Color.FromArgb(252, 248, 250);
                b.CornerColor = Pal.White;
                b.Click += delegate(object s, EventArgs e) { PickTheme(idx); };
                _thBtns[i] = b;
                _lookCard.Controls.Add(b);
            }

            string[] bgNames = new string[] { L.T("无背景"), L.T("默认背景 1"), L.T("默认背景 2"), L.T("自定义图片…") };
            for (int i = 0; i < _bgBtns.Length; i++)
            {
                int mode = i;
                ZButton b = MkBtn(bgNames[i], 126, 36);
                b.BorderColor = Color.FromArgb(200, 214, 228);
                b.TextColor = Pal.TextMain;
                b.CornerColor = Pal.White;
                b.Click += delegate(object s, EventArgs e) { if (mode == 3) PickCustomBg(); else SetBg(mode); };
                _bgBtns[i] = b;
                _lookCard.Controls.Add(b);
            }

            _btnVideo = MkBtn(L.T("自定义视频背景…"), 200, 36);
            _btnVideo.SetFont(Fonts.B(9f));
            _btnVideo.BorderColor = Pal.Accent;
            _btnVideo.TextColor = Pal.Accent;
            _btnVideo.BackNormal = Color.FromArgb(10, 18, 32);
            _btnVideo.CornerColor = Pal.White;
            _btnVideo.Click += delegate(object s, EventArgs e) { PickCustomVideo(); };
            _lookCard.Controls.Add(_btnVideo);

            _lbVideoMask = MkLabel(L.T("视频画面遮罩透明度"), Fonts.F(8.5f), Pal.TextSub, ContentAlignment.MiddleLeft);
            _lookCard.Controls.Add(_lbVideoMask);
            _videoMask = new TrackBar();
            _videoMask.Minimum = 0;
            _videoMask.Maximum = 100;
            _videoMask.TickFrequency = 10;
            _videoMask.SmallChange = 1;
            _videoMask.LargeChange = 5;
            _videoMask.Value = Math.Max(0, Math.Min(100, _st.VideoOverlayOpacity));
            _videoMask.ValueChanged += delegate(object s, EventArgs e)
            {
                if (_st.VideoOverlayOpacity == _videoMask.Value) return;
                _st.VideoOverlayOpacity = _videoMask.Value;
                _st.Save();
                if (IsHandleCreated && !IsDisposed) Invalidate(true);
                UpdateLookUi();
            };
            _lookCard.Controls.Add(_videoMask);

            _lbPanelMask = MkLabel(L.T("界面背景遮罩透明度"), Fonts.F(8.5f), Pal.TextSub, ContentAlignment.MiddleLeft);
            _lookCard.Controls.Add(_lbPanelMask);
            _panelMask = new TrackBar();
            _panelMask.Minimum = 0;
            _panelMask.Maximum = 100;
            _panelMask.TickFrequency = 10;
            _panelMask.SmallChange = 1;
            _panelMask.LargeChange = 5;
            _panelMask.Value = Math.Max(0, Math.Min(100, _st.UiPanelOpacity));
            _panelMask.ValueChanged += delegate(object s, EventArgs e)
            {
                if (_st.UiPanelOpacity == _panelMask.Value) return;
                _st.UiPanelOpacity = _panelMask.Value;
                _st.Save();
                ApplyPanelOpacity();
                UpdateLookUi();
            };
            _lookCard.Controls.Add(_panelMask);

            _lbLookHint = MkLabel("", Fonts.F(8f), Pal.TextFaint, ContentAlignment.TopLeft);
            _lookCard.Controls.Add(_lbLookHint);

            _btnRestart = MkBtn(L.T("重启启动器"), 200, 36);
            _btnRestart.BorderColor = Pal.Accent;
            _btnRestart.TextColor = Pal.Accent;
            _btnRestart.Click += delegate(object s, EventArgs e) { RestartApp(); };
            _lookCard.Controls.Add(_btnRestart);

            _pgLook.Controls.Add(_lookCard);
        }

        private void LayoutLook()
        {
            int w = _lookCard.ClientSize.Width, h = _lookCard.ClientSize.Height;
            if (w < 300 || h < 300) return;
            int m = 22;
            int bw = 126, gap = 8;
            _lbLookTitle.Bounds = new Rectangle(m, 16, w - m * 2, 26);
            _lbLookTheme.Bounds = new Rectangle(m, 50, w - m * 2, 20);
            for (int i = 0; i < _thBtns.Length; i++)
                _thBtns[i].Bounds = new Rectangle(m + i * (bw + gap), 74, bw, 42);
            _lbLookBg.Bounds = new Rectangle(m, 130, w - m * 2, 20);
            for (int i = 0; i < _bgBtns.Length; i++)
                _bgBtns[i].Bounds = new Rectangle(m + i * (bw + gap), 152, bw, 36);
            _btnVideo.Bounds = new Rectangle(m, 200, 200, 36);
            _lbVideoMask.Bounds = new Rectangle(m, 242, w - m * 2, 20);
            _videoMask.Bounds = new Rectangle(m, 262, w - m * 2, 42);
            _lbPanelMask.Bounds = new Rectangle(m, 308, w - m * 2, 20);
            _panelMask.Bounds = new Rectangle(m, 328, w - m * 2, 42);
            _lbLookHint.Bounds = new Rectangle(m, 378, w - m * 2, 70);
            _btnRestart.Bounds = new Rectangle(m, 454, 200, 36);
        }

        private void UpdateLookUi()
        {
            if (!Edition.Sponsor) return;
            if (_thBtns == null || _thBtns.Length == 0 || _thBtns[0] == null) return;
            for (int i = 0; i < _thBtns.Length; i++)
            {
                bool sel = (i == _st.ThemeIndex);
                _thBtns[i].BorderWidth = sel ? 2 : 1;
                _thBtns[i].BackNormal = sel ? Color.FromArgb(24, 46, 72) : Color.FromArgb(10, 18, 32);
                _thBtns[i].Text = sel ? ("● " + Pal.ThemeNames[i]) : Pal.ThemeNames[i];
                _thBtns[i].Invalidate();
            }
            string[] bgNames = new string[] { L.T("无背景"), L.T("默认背景 1"), L.T("默认背景 2"), L.T("自定义图片…") };
            for (int i = 0; i < _bgBtns.Length; i++)
            {
                bool sel = (i == _st.BgMode);
                _bgBtns[i].BorderWidth = sel ? 2 : 1;
                _bgBtns[i].BorderColor = sel ? Pal.Accent : Color.FromArgb(200, 214, 228);
                _bgBtns[i].Text = (sel && i != 3) ? ("● " + bgNames[i]) : bgNames[i];
                _bgBtns[i].Invalidate();
            }
            if (_btnVideo != null)
            {
                bool vsel = _st.BgMode == 4;
                _btnVideo.BorderWidth = vsel ? 2 : 1;
                _btnVideo.Text = vsel ? L.T("● 自定义视频背景…") : L.T("自定义视频背景…");
                _btnVideo.Invalidate();
            }
            if (_videoMask != null && _videoMask.Value != _st.VideoOverlayOpacity)
                _videoMask.Value = Math.Max(0, Math.Min(100, _st.VideoOverlayOpacity));
            if (_lbVideoMask != null)
                _lbVideoMask.Text = L.T("视频画面遮罩：") + _st.VideoOverlayOpacity + L.T("%（0=亮，100=暗）");
            if (_panelMask != null && _panelMask.Value != _st.UiPanelOpacity)
                _panelMask.Value = Math.Max(0, Math.Min(100, _st.UiPanelOpacity));
            if (_lbPanelMask != null)
                _lbPanelMask.Text = L.T("界面背景遮罩：") + _st.UiPanelOpacity + L.T("%（0=透明，100=不透明）");
            string bgTxt;
            if (_st.BgMode == 4) bgTxt = L.T("自定义视频") + (_st.CustomVideo.Length > 0 ? "（" + Path.GetFileName(_st.CustomVideo) + "）" : "");
            else
            {
                bgTxt = bgNames[Math.Max(0, Math.Min(3, _st.BgMode))];
                if (_st.BgMode == 3 && _st.CustomBg.Length > 0) bgTxt += "（" + Path.GetFileName(_st.CustomBg) + "）";
            }
            _lbLookHint.Text = L.T("当前主题：") + Pal.ThemeNames[Math.Max(0, Math.Min(3, _st.ThemeIndex))]
                + L.T("\r\n当前背景：") + bgTxt
                + L.T("\r\n\r\n图片背景会盖一层暗色保证文字可读；视频背景仅赞助版可用，建议用 mp4、无声、循环短视频。");
        }

        private void PickTheme(int idx)
        {
            _st.ThemeIndex = idx;
            try { _st.Save(); } catch { }
            Log.Info(L.T("已选择主题：") + Pal.ThemeNames[idx]);
            BeginThemeTransition(idx);
        }

        /// <summary>主页包名白板：点一下换下一个配色（水蓝 → 紫红 → 天青 → 金桔）。</summary>
        private void CycleTheme()
        {
            int n = Pal.ThemeNames.Length;
            int idx = (Math.Max(0, Math.Min(n - 1, _st.ThemeIndex)) + 1) % n;
            _st.ThemeIndex = idx;
            try { _st.Save(); } catch { }
            Log.Info(L.T("已切换配色：") + Pal.ThemeNames[idx]);
            BeginThemeTransition(idx);
        }

        // ================= 配色过渡动画 =================
        // 16ms 一跳（~60fps，最差也压在 30fps 以上），520ms 走完：
        // 色板在两套之间 smoothstep 插值 → 导航、标题、按钮、大字一起渐变，不是"啪"地换色。
        private FastClock _themeAnim;
        private int _themeFrom, _themeTo;
        private long _themeT0;
        private bool _themeRun, _themeVideoSwapped, _themeTitleSwapped;
        private int _themeTicks;
        private const int ThemeAnimMs = 1500;
        // 转场擦除：旧帧快照 + 当前擦除线（窗口坐标，斜切刀片从上往下扫）
        private Bitmap _wipeOld;
        private bool _wipeOn;
        private float _wipeX;
        private long _wipeSeq0;
        private bool _wipeReady;
        private bool _wallPromoted;
        private ZVideoWall _wallNext;
        private float _wipeT0 = 0.10f;

        private void BeginThemeTransition(int idx)
        {
            if (idx == P3.ThemeIndex && !_themeRun) { RepaintTheme(); return; }
            try
            {
                if (_themeAnim == null)
                {
                    _themeAnim = new FastClock(this, 16);
                    _themeAnim.Tick += delegate(object s, EventArgs e) { StepThemeAnim(); };
                    _themeAnim.Start();
                }
            }
            catch { }
            _themeFrom = P3.ThemeIndex;
            _themeTo = idx;
            _themeT0 = System.Diagnostics.Stopwatch.GetTimestamp();
            _themeRun = true;
            _themeVideoSwapped = false;
            _themeTitleSwapped = false;
            _themeTicks = 0;

            // 转场底：先截图当前这一帧当"旧画面"，新片在擦除线左边慢慢顶进来
            try
            {
                if (_wipeOld != null) { _wipeOld.Dispose(); _wipeOld = null; }
                if (_p3Video && _wall != null && _wall.Ready && _wall.Current != null
                    && _wall.Current.Width == ClientSize.Width && _wall.Current.Height == ClientSize.Height)
                {
                    _wipeOld = (Bitmap)_wall.Current.Clone();
                    _wipeOn = true;
                }
                else _wipeOn = false;
            }
            catch { _wipeOn = false; }
            _wipeX = -(float)ClientSize.Width * 0.10f;
            _wipeSeq0 = 0;                       // 新墙从 0 开始计帧，>0 就说明新片第一帧到了
            _wipeReady = false;
            _wallPromoted = false;
            _wipeT0 = 0.10f;
            // 新片另起一路解码器预热，旧片继续播，等新片出帧再换（不是先杀后启）
            PrewarmThemeVideo(idx);
            if (_wallNext == null) { _themeVideoSwapped = true; SwitchThemeVideo(idx); }
        }

        private void StepThemeAnim()
        {
            if (!_themeRun) return;
            double ms = (System.Diagnostics.Stopwatch.GetTimestamp() - _themeT0) * 1000.0
                        / System.Diagnostics.Stopwatch.Frequency;
            float raw = (float)(ms / ThemeAnimMs);
            float t = Math.Min(1f, raw);

            // 颜色：前 80% 就走完，收尾那段留给擦除线
            float kt = Math.Min(1f, t / 0.80f);
            P3.BlendTheme(_themeFrom, _themeTo, kt * kt * (3f - 2f * kt));

            // 擦除线：等新片第一帧到了才起步（最多等 45%），smoothstep 起落都不突兀
            if (_wipeOn)
            {
                if (!_wallPromoted && _wallNext != null && (_wallNext.Ready && _wallNext.FrameSeq > 0 || t >= 0.45f))
                {
                    // 新片出帧（或等太久）：正式接班，旧墙整只销毁
                    _wallPromoted = true;
                    ZVideoWall oldW = _wall;
                    _wall = _wallNext;
                    _wallNext = null;
                    try { _wall.Advanced += WallAdvanced; } catch { }
                    try { if (oldW != null) oldW.Dispose(); } catch { }
                }
                if (!_wipeReady && _wall != null && _wall.FrameSeq > _wipeSeq0)
                {
                    _wipeReady = true;
                    _wipeT0 = Math.Max(0.10f, t);
                }
                else if (!_wipeReady && t >= 0.55f)
                {
                    _wipeReady = true;
                    _wipeT0 = t;
                }
                if (_wipeReady)
                {
                    float wp = Math.Max(0f, Math.Min(1f, (raw - _wipeT0) / 0.55f));
                    float we = wp * wp * (3f - 2f * wp);
                    _wipeX = (float)ClientSize.Width * (-0.10f + we * 1.20f);
                }
            }

            RepaintThemeFast();
            _themeTicks++;

            // 白板上的人格名晚一点换：等颜色已经接近目标色了再改名，否则会出现"名字换了颜色还没到"的错位
            if (!_themeTitleSwapped && t >= 0.86f)
            {
                _themeTitleSwapped = true;
                if (_themeTo >= 0 && _themeTo < P3.ThemeTitles.Length) P3.ThemeTitle = P3.ThemeTitles[_themeTo];
            }
            bool wipeDone = !_wipeOn || !_wipeReady || (raw - _wipeT0) / 0.55f >= 1f;
            if (raw >= 1f && wipeDone)
            {
                _themeRun = false;
                _wipeOn = false;
                if (_wipeOld != null) { try { _wipeOld.Dispose(); } catch { } _wipeOld = null; }
                if (_wallNext != null) { try { _wallNext.Dispose(); } catch { } _wallNext = null; }
                P3.ApplyTheme(_themeTo);
                try { RenderNavSlice(); RenderBodySlice(); } catch { }
                RepaintTheme();
                try
                {
                    double sec = ms / 1000.0;
                    Log.Info(L.T("配色过渡 ") + _themeFrom + "→" + _themeTo + "：" + _themeTicks + L.T(" 帧 / ")
                        + (int)ms + L.T(" ms ≈ ") + (sec > 0 ? (int)Math.Round(_themeTicks / sec) : 0) + " fps");
                }
                catch { }
            }
        }

        /// <summary>过渡中每帧只重画"看得见在变色"的两块，别整窗重绘，稳 60fps。</summary>
        private void RepaintThemeFast()
        {
            if (_wipeOn) { try { RenderNavSlice(); } catch { } try { RenderBodySlice(); } catch { } }
            try { if (_tabs != null) _tabs.Invalidate(); } catch { }
            try { if (_hub != null) _hub.Invalidate(); } catch { }
            try { if (_body != null) _body.Invalidate(); } catch { }
            try { Control cur = CurrentPage(); if (cur != null && cur.Visible) cur.Invalidate(); } catch { }
            try { if (_pgHome != null && _pgHome.Visible) _pgHome.Invalidate(); } catch { }
        }

        /// <summary>换色只改静态色值，把自绘控件全部重画一遍就够了，不重建界面（重建会闪）。</summary>
        private void RepaintTheme()
        {
            try { if (_tabs != null) _tabs.Invalidate(); } catch { }
            try { if (_hub != null) _hub.Invalidate(); } catch { }
            try { if (_pgHome != null) _pgHome.Invalidate(true); } catch { }
            try { Invalidate(true); } catch { }
        }

        private void SetBg(int mode)
        {
            _st.BgMode = mode;
            _st.Save();
            ApplyBackground();
            UpdateLookUi();
        }

        private void ApplyPanelOpacity()
        {
            int a = 0;
            try { a = (int)(Math.Max(0, Math.Min(100, _st.UiPanelOpacity)) * 2.55f); } catch { a = 158; }
            try
            {
                if (_leftCard != null) { _leftCard.BackColor = Color.Transparent; _leftCard.Fill = Color.FromArgb(a, 4, 7, 16); _leftCard.Invalidate(); }
                if (_rightPanel != null) { _rightPanel.BackColor = Color.Transparent; _rightPanel.Grad1 = Color.FromArgb(a, 7, 13, 27); _rightPanel.Grad2 = Color.FromArgb(a, 13, 23, 48); _rightPanel.Invalidate(); }
                if (_sortCard != null) { _sortCard.BackColor = Color.Transparent; _sortCard.Fill = Color.FromArgb(a, 7, 13, 27); _sortCard.Invalidate(); }
                if (_setCard != null) { _setCard.BackColor = Color.Transparent; _setCard.Fill = Color.FromArgb(a, 7, 13, 27); _setCard.Invalidate(); }
                if (_logCard != null) { _logCard.BackColor = Color.Transparent; _logCard.Fill = Color.FromArgb(a, 7, 13, 27); _logCard.Invalidate(); }
                if (_shareCard != null) { _shareCard.BackColor = Color.Transparent; _shareCard.Fill = Color.FromArgb(a, 7, 13, 27); _shareCard.Invalidate(); }
                if (_lookCard != null) { _lookCard.BackColor = Color.Transparent; _lookCard.Fill = Color.FromArgb(a, 7, 13, 27); _lookCard.Invalidate(); }
            }
            catch { }
            if (IsHandleCreated && !IsDisposed) Invalidate(true);
        }

        private void ApplyBackground()
        {
            ApplyPanelOpacity();
            // BgMode 0 = 交给内置 P3 视频背景；选了自定义图/视频才走旧逻辑
            _p3Video = (_st != null && _st.BgMode == 0);
            if (_p3Video) StartVideoWall(); else StopBuiltinWall();
            if (!Edition.Sponsor)
            {
                StopCustomWall();
                // 普通版没有自定义背景能力。以前这里直接清空 → 只要 settings 里还留着赞助版的
                // BgMode=3/4（配置是同一个目录，换版本会继承），整窗就只剩一层渐变。
                // 现在统一兜底到内置视频背景，保证任何一台机器都有画面。
                _bgImage = null;
                if (!_p3Video)
                {
                    _p3Video = true;
                    StartVideoWall();
                }
                if (_rightPanel != null) { _rightPanel.Background = null; _rightPanel.Invalidate(); }
                if (_videoBg != null) _videoBg.Visible = false;
                Invalidate(true);
                return;
            }
            if (_st.BgMode == 4 && (string.IsNullOrEmpty(_st.CustomVideo) || !File.Exists(_st.CustomVideo)))
            {
                Log.Warn(L.T("视频背景文件不存在，已回退到图片背景/无背景：") + (_st.CustomVideo == null ? "" : _st.CustomVideo));
                if (!string.IsNullOrEmpty(_st.CustomBg) && File.Exists(_st.CustomBg)) _st.BgMode = 3;
                else _st.BgMode = 0;
                try { _st.Save(); } catch { }
                if (_st.BgMode == 0) { _p3Video = true; StartVideoWall(); }
            }
            if (_st.BgMode == 3 && (string.IsNullOrEmpty(_st.CustomBg) || !File.Exists(_st.CustomBg)))
            {
                Log.Warn(L.T("图片背景文件不存在，已回退到无背景：") + (_st.CustomBg == null ? "" : _st.CustomBg));
                _st.BgMode = 0;
                try { _st.Save(); } catch { }
                _p3Video = true;
                StartVideoWall();
            }
            if (_st.BgMode == 4 && !string.IsNullOrEmpty(_st.CustomVideo) && File.Exists(_st.CustomVideo))
            {
                try
                {
                    _bgImage = null;
                    if (_rightPanel != null) _rightPanel.Background = null;
                    HideVideoBackground();
                    // 5.1.9：自定义视频不再转 12fps 的 GIF，改走内置 Media Foundation 解码器；
                    // 先压一份 12 秒的轻量预览片（1280x768 / 24fps，h264）循环播，
                    // 原片可能是 4K60，直接解会把 12 核 CPU 吃掉一大半。
                    string playPath = _st.CustomVideo;
                    try
                    {
                        Cursor = Cursors.WaitCursor;
                        string prev = EnsurePreviewVideo(_st.CustomVideo);
                        if (!string.IsNullOrEmpty(prev)) playPath = prev;
                        Cursor = Cursors.Default;
                    }
                    catch { try { Cursor = Cursors.Default; } catch { } }
                    StartCustomWall(playPath);
                    if (_wallCustom != null)
                    {
                        RefreshBackdropNow();
                        if (_rightPanel != null) _rightPanel.Invalidate();
                        if (IsHandleCreated && !IsDisposed) Invalidate(true);
                        return;
                    }
                }
                catch (Exception ex) { Log.Warn(L.T("加载视频背景失败：") + ex.Message); }
                // 解码器起不来（文件损坏等）：回退到内置视频背景
                Log.Warn(L.T("自定义视频背景不可用，已回退到内置视频背景"));
                _p3Video = true;
                StartVideoWall();
                if (_rightPanel != null) _rightPanel.Invalidate();
                if (IsHandleCreated && !IsDisposed) Invalidate(true);
                return;
            }
            StopCustomWall();
            HideVideoBackground();
            Image img = null;
            try
            {
                if (_st.BgMode == 1) img = AppLogo.GetByName("bg1");
                else if (_st.BgMode == 2) img = AppLogo.GetByName("bg2");
                else if (_st.BgMode == 3 && !string.IsNullOrEmpty(_st.CustomBg)) img = AppLogo.LoadFile(_st.CustomBg);
            }
            catch { }
            _bgImage = img;
            if (_rightPanel != null)
            {
                _rightPanel.Background = null;
                _rightPanel.Invalidate();
            }
            RefreshBackdropNow();
            if (IsHandleCreated && !IsDisposed) Invalidate(true);
        }

        private void HideVideoBackground()
        {
            try { if (_videoTimer != null) _videoTimer.Stop(); } catch { }
            try { if (_videoGif != null) ImageAnimator.StopAnimate(_videoGif, OnGifFrameChanged); } catch { }
            try { if (_videoPic != null) { _videoPic.Visible = false; _videoPic.Image = null; } } catch { }
            try { if (_videoGif != null) { _videoGif.Dispose(); _videoGif = null; } } catch { }
            try { if (_videoBg != null) _videoBg.Visible = false; } catch { }
            if (IsHandleCreated && !IsDisposed) Invalidate(true);
        }

        private void OnGifFrameChanged(object sender, EventArgs e)
        {
            // 帧推进由 ImageAnimator 负责，实际重绘统一交给 UI 定时器，避免跨线程刷新导致频闪
        }

        private void ShowGifBackground(string path)
        {
            try
            {
                HideVideoBackground();
                _videoGif = Image.FromFile(path);
                ImageAnimator.Animate(_videoGif, OnGifFrameChanged);
                if (_videoTimer == null)
                {
                    _videoTimer = new System.Windows.Forms.Timer();
                    _videoTimer.Interval = 90;
                    _videoTimer.Tick += delegate(object s, EventArgs e)
                    {
                        // 只作废窗体本身；Invalidate(true) 会把所有子控件一起重画，90ms 一次必然卡死
                        if (_videoGif != null && IsHandleCreated && !IsDisposed)
                        {
                            Invalidate();
                            try { RenderNavSlice(); RenderBodySlice(); } catch { }
                        }
                    };
                }
                _videoTimer.Start();
                Invalidate(true);
                Log.Info(L.T("视频背景使用 GIF 兼容模式（全窗口）：") + path);
            }
            catch (Exception ex)
            {
                Log.Warn(L.T("GIF 背景加载失败：") + ex.Message);
            }
        }

        private void ShowWebVideo(string path)
        {
            try
            {
                _videoBg.Visible = true;
                string vdir = Path.GetDirectoryName(path);
                string htmlPath = Path.Combine(vdir, "zogos_video_bg.html");
                File.WriteAllText(htmlPath, BuildVideoHtml(path), new UTF8Encoding(false));
                _videoBg.Navigate(new Uri(htmlPath).AbsoluteUri);
                _videoBg.SendToBack();
            }
            catch (Exception ex) { Log.Warn(L.T("浏览器视频背景加载失败：") + ex.Message); }
        }

        /// <summary>
        /// 自定义视频 → 轻量预览片（12 秒、1280x768、24fps、无音轨的 h264 mp4），给内置解码器循环播。
        /// 原视频经常是 4K60（几 GB），实时解码太吃 CPU，转一次之后每次启动都秒开。
        /// 失败返回 null（调用方退回直接播原片）。
        /// </summary>
        private string EnsurePreviewVideo(string videoPath)
        {
            try
            {
                if (string.IsNullOrEmpty(videoPath) || !File.Exists(videoPath)) return null;
                string dir = Path.GetDirectoryName(videoPath);
                if (string.IsNullOrEmpty(dir)) dir = _ctx.SettingsDir;
                string dst = Path.Combine(dir, L.T("自定义背景视频_预览.mp4"));
                if (File.Exists(dst) && new FileInfo(dst).Length > 1024
                    && File.GetLastWriteTimeUtc(dst) >= File.GetLastWriteTimeUtc(videoPath))
                    return dst;
                string ff = FindFfmpeg();
                if (string.IsNullOrEmpty(ff))
                {
                    Log.Warn(L.T("没有找到 ffmpeg.exe，自定义视频直接用内置解码器播原片（大文件会吃 CPU）。"));
                    return null;
                }
                // 编码器按可用性依次试：h264_mf（系统 Media Foundation，快）→ mpeg4（纯软件兜底）→ libx264
                string[] encs = new string[] {
                    "-c:v h264_mf -b:v 6M -pix_fmt nv12 -movflags +faststart",
                    "-c:v mpeg4 -q:v 4 -pix_fmt yuv420p -movflags +faststart",
                    "-c:v libx264 -preset veryfast -crf 25 -pix_fmt yuv420p -movflags +faststart"
                };
                string lastErr = "";
                for (int ei = 0; ei < encs.Length; ei++)
                {
                    string args = "-hide_banner -loglevel error -y -i \"" + videoPath + "\" -t 12 -an -vf "
                        + "\"fps=24,scale=1280:768:force_original_aspect_ratio=increase:flags=bicubic,crop=1280:768\" "
                        + encs[ei] + " \"" + dst + "\"";
                    ProcessStartInfo psi = new ProcessStartInfo(ff, args);
                    psi.UseShellExecute = false;
                    psi.CreateNoWindow = true;
                    psi.RedirectStandardError = true;
                    psi.RedirectStandardOutput = true;
                    using (Process p = Process.Start(psi))
                    {
                        string err = p.StandardError.ReadToEnd();
                        if (!p.WaitForExit(240000))
                        {
                            try { p.Kill(); } catch { }
                            lastErr = L.T("转预览片超时");
                            try { if (File.Exists(dst)) File.Delete(dst); } catch { }
                            continue;
                        }
                        if (p.ExitCode == 0 && File.Exists(dst) && new FileInfo(dst).Length > 1024) { lastErr = null; break; }
                        lastErr = err;
                        try { if (File.Exists(dst)) File.Delete(dst); } catch { }
                    }
                }
                if (lastErr != null)
                {
                    Log.Warn(L.T("自定义视频转预览片失败：") + lastErr);
                    return null;
                }
                Log.Info(L.T("自定义视频已转轻量预览片：") + dst + "（" + Math.Round(new FileInfo(dst).Length / 1024.0 / 1024.0, 1) + " MB）");
                return dst;
            }
            catch (Exception ex)
            {
                Log.Warn(L.T("自定义视频转预览片异常：") + ex.Message);
                return null;
            }
        }

        private string EnsureGifBackground(string videoPath)
        {
            try
            {
                string ext = Path.GetExtension(videoPath).ToLowerInvariant();
                if (ext == ".gif") return videoPath;
                string dir = Path.GetDirectoryName(videoPath);
                if (string.IsNullOrEmpty(dir)) dir = _ctx.SettingsDir;
                string gif = Path.Combine(dir, L.T("自定义背景视频_兼容.gif"));
                if (File.Exists(gif) && File.GetLastWriteTimeUtc(gif) >= File.GetLastWriteTimeUtc(videoPath)) return gif;

                string ff = FindFfmpeg();
                if (string.IsNullOrEmpty(ff))
                {
                    Log.Warn(L.T("没有找到 ffmpeg.exe，视频背景改用浏览器直放（兼容性较差）。把 ffmpeg.exe 放到启动器同目录或 tools\ffmpeg.exe 可启用兼容转换。"));
                    return null;
                }
                string args = "-hide_banner -loglevel error -y -i \"" + videoPath + "\" -t 6 -vf \"fps=12,scale=960:-2:flags=lanczos,split[s0][s1];[s0]palettegen=max_colors=128[p];[s1][p]paletteuse=dither=bayer\" -loop 0 \"" + gif + "\"";
                ProcessStartInfo psi = new ProcessStartInfo(ff, args);
                psi.UseShellExecute = false;
                psi.CreateNoWindow = true;
                psi.RedirectStandardError = true;
                psi.RedirectStandardOutput = true;
                using (Process p = Process.Start(psi))
                {
                    string err = p.StandardError.ReadToEnd();
                    if (!p.WaitForExit(120000))
                    {
                        try { p.Kill(); } catch { }
                        Log.Warn(L.T("视频转 GIF 超时"));
                        return null;
                    }
                    if (p.ExitCode != 0 || !File.Exists(gif) || new FileInfo(gif).Length == 0)
                    {
                        Log.Warn(L.T("视频转 GIF 失败：") + err);
                        return null;
                    }
                }
                Log.Info(L.T("视频已转换为兼容 GIF：") + gif);
                return gif;
            }
            catch (Exception ex)
            {
                Log.Warn(L.T("视频转 GIF 异常：") + ex.Message);
                return null;
            }
        }

        private string FindFfmpeg()
        {
            string[] cand = new string[] {
                Path.Combine(Application.StartupPath, "ffmpeg.exe"),
                Path.Combine(Application.StartupPath, "tools", "ffmpeg.exe"),
                Path.Combine(Path.GetDirectoryName(Application.ExecutablePath), "ffmpeg.exe"),
                @"D:\sakura-v0.9.9-windows-x64\tts\gpt\runtime\ffmpeg.exe",
                @"D:\WeGameApps\rail_apps\DeltaForce(2001918)\icreate\recorder-release\ffmpeg.exe"
            };
            for (int i = 0; i < cand.Length; i++) if (File.Exists(cand[i])) return cand[i];
            try
            {
                string path = Environment.GetEnvironmentVariable("PATH");
                if (!string.IsNullOrEmpty(path))
                {
                    string[] parts = path.Split(';');
                    for (int i = 0; i < parts.Length; i++)
                    {
                        string p = Path.Combine(parts[i].Trim(), "ffmpeg.exe");
                        if (File.Exists(p)) return p;
                    }
                }
            }
            catch { }
            return null;
        }

        private string BuildVideoHtml(string path)
        {
            string uri = Uri.EscapeDataString(Path.GetFileName(path));
            string html = "<html><head><meta http-equiv=\"X-UA-Compatible\" content=\"IE=edge\"><style>"
                + "html,body{margin:0;padding:0;background:#04070f;overflow:hidden;width:100%;height:100%;}"
                + "video{position:fixed;left:0;top:0;width:100%;height:100%;object-fit:cover;opacity:0.68;filter:saturate(1.4) contrast(1.05);}"
                + "#ov{position:fixed;left:0;top:0;width:100%;height:100%;background:linear-gradient(135deg,rgba(4,7,16,.55),rgba(10,4,28,.35),rgba(4,7,16,.72));}"
                + "</style></head><body><video id=\"v\" autoplay muted loop playsinline src=\"" + uri + "\"></video>"
                + "<div id=\"ov\"></div><div id=\"st\" style=\"display:none\"></div><script>var v=document.getElementById('v');var st=document.getElementById('st');"
                + "function go(){try{v.muted=true;v.play();}catch(e){}}go();setInterval(function(){if(v.paused||v.ended)go();},2500);"
                + "setInterval(function(){try{st.innerHTML='dm='+document.documentMode+';rs='+v.readyState+';err='+(v.error?v.error.code:0)+';vw='+v.videoWidth+';vh='+v.videoHeight+';dur='+v.duration+';can='+document.createElement('video').canPlayType('video/mp4');}catch(e){}},500);</script>"
                + "</body></html>";
            return html;
        }

        private void PickCustomBg()
        {
            using (OpenFileDialog d = new OpenFileDialog())
            {
                d.Title = L.T("选择一张背景图片");
                d.Filter = L.T("图片 (*.png;*.jpg;*.jpeg;*.bmp)|*.png;*.jpg;*.jpeg;*.bmp");
                if (d.ShowDialog(this) != DialogResult.OK) return;
                try
                {
                    string dir = _ctx.SettingsDir;
                    if (!Directory.Exists(dir)) Directory.CreateDirectory(dir);
                    string ext = Path.GetExtension(d.FileName);
                    string dst = Path.Combine(dir, L.T("自定义背景") + ext);
                    File.Copy(d.FileName, dst, true);
                    _st.CustomBg = dst;
                    _st.BgMode = 3;
                    _st.Save();
                    ApplyBackground();
                    UpdateLookUi();
                    Log.Info(L.T("已设置自定义背景：") + dst);
                }
                catch (Exception ex)
                {
                    Log.Error(L.T("设置自定义背景失败"), ex);
                    MessageBox.Show(this, L.T("设置背景失败：") + ex.Message, L.T("外观"), MessageBoxButtons.OK, MessageBoxIcon.Error);
                }
            }
        }

        private void PickCustomVideo()
        {
            using (OpenFileDialog d = new OpenFileDialog())
            {
                d.Title = L.T("选择一段视频作为背景");
                d.Filter = L.T("视频 (*.mp4;*.wmv;*.avi;*.mov)|*.mp4;*.wmv;*.avi;*.mov|所有文件 (*.*)|*.*");
                if (d.ShowDialog(this) != DialogResult.OK) return;
                try
                {
                    string dir = _ctx.SettingsDir;
                    if (!Directory.Exists(dir)) Directory.CreateDirectory(dir);
                    string ext = Path.GetExtension(d.FileName);
                    string dst = Path.Combine(dir, L.T("自定义背景视频") + ext);
                    File.Copy(d.FileName, dst, true);
                    try
                    {
                        string oldGif = Path.Combine(dir, L.T("自定义背景视频_兼容.gif"));
                        if (File.Exists(oldGif)) File.Delete(oldGif);
                        string oldPrev = Path.Combine(dir, L.T("自定义背景视频_预览.mp4"));
                        if (File.Exists(oldPrev)) File.Delete(oldPrev);
                    }
                    catch { }
                    _st.CustomVideo = dst;
                    _st.BgMode = 4;
                    _st.Save();
                    ApplyBackground();
                    UpdateLookUi();
                    Log.Info(L.T("已设置自定义视频背景：") + dst);
                }
                catch (Exception ex)
                {
                    Log.Error(L.T("设置自定义视频背景失败"), ex);
                    MessageBox.Show(this, L.T("设置视频背景失败：") + ex.Message, L.T("外观"), MessageBoxButtons.OK, MessageBoxIcon.Error);
                }
            }
        }

        private void RestartApp()
        {
            try
            {
                ProcessStartInfo psi = new ProcessStartInfo(Application.ExecutablePath);
                psi.WorkingDirectory = Application.StartupPath;
                psi.UseShellExecute = true;
                Process.Start(psi);
            }
            catch (Exception ex) { Log.Error(L.T("重启启动器失败"), ex); }
            Close();
        }

        /// <summary>叫苏苏出来。firstTime=true 从开场白开始，否则直接弹目录。</summary>
        /// <summary>给苏苏用：直接打开导入对话框。</summary>
        public void OpenImportDialog()
        {
            try { ImportPack(); } catch (Exception ex) { Log.Error(L.T("打开导入对话框失败"), ex); }
        }

        private void CallSusu(bool firstTime)
        {
            try
            {
                if (_susu == null || _susu.IsDisposed)
                {
                    _susu = new SusuWindow();
                    _susu.Owner = this;
                    _susu.Ctx = _ctx;
                    _susu.St = _st;
                    _susu.ClosedByUser += delegate(object s, EventArgs e)
                    {
                        try { if (_btnSusu != null) { _btnSusu.Invalidate(); } } catch { }
                    };
                }
                _susu.PlaceNear(this);
                _susu.Show();
                _susu.BringToFront();
                _susu.StartAt(firstTime ? GuideScript.StartId : "hub");
                Log.Info(L.T("苏苏上线：") + (firstTime ? L.T("首次启动引导") : L.T("打开功能菜单（体检/目录/从头讲/AI）")));
            }
            catch (Exception ex) { Log.Error(L.T("打开苏苏失败"), ex); }
        }

        /// <summary>【整合包资源获取】：打开整合包资源表窗口。</summary>
        private void OpenPackFeed()
        {
            try
            {
                Log.Info(L.T("打开整合包资源获取窗口"));
                OpenInDrawer(new GateForm(_st, _ctx), L.T("整合包资源获取"), null);
            }
            catch (Exception ex)
            {
                Log.Error(L.T("打开整合包资源获取失败"), ex);
                MessageBox.Show(this, L.T("打开窗口失败：") + ex.Message, L.T("整合包资源获取"),
                    MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
        }

        private void OpenSponsor()
        {
            try
            {
                Log.Info(L.T("打开赞助页面：") + SponsorUrl);
                ShellOpen.Url(SponsorUrl);
            }
            catch (Exception ex)
            {
                Log.Error(L.T("打开赞助页失败"), ex);
                MessageBox.Show(this, L.T("没能自动打开浏览器，请手动访问：\r\n\r\n") + SponsorUrl,
                    L.T("赞助创作者"), MessageBoxButtons.OK, MessageBoxIcon.Information);
            }
        }

        // ---------------- 检查更新 ----------------

        private UpdateInfo _updateInfo;
        private string _autoUpdateShown = "";   // 本次启动已经自动弹过更新窗的版本号
        private string _pendingAutoUpdate = "";  // 引导期间查到的新版本：先记下，等引导走完再弹更新窗

        private string UpdateUrl()
        {
            string u = Environment.GetEnvironmentVariable("ZOGOS_UPDATE_URL");
            if (!string.IsNullOrEmpty(u)) return u;
            return (_st == null || string.IsNullOrEmpty(_st.UpdateUrl)) ? Updater.DefaultUrl : _st.UpdateUrl;
        }

        /// <summary>启动后台静默查一次：只有真发现新版才在主页底部点个橙标，不弹窗。</summary>
        private void StartUpdateWatch()
        {
            try
            {
                ThreadPool.QueueUserWorkItem(delegate(object o) { Updater.CleanOld(); });
                System.Windows.Forms.Timer t = new System.Windows.Forms.Timer();
                t.Interval = 3500;
                t.Tick += delegate
                {
                    t.Stop();
                    t.Dispose();
                    string url = UpdateUrl();
                    ThreadPool.QueueUserWorkItem(delegate
                    {
                        UpdateInfo info = Updater.Check(url, 6000);
                        try
                        {
                            BeginInvoke((MethodInvoker)delegate
                            {
                                if (IsDisposed) return;
                                _updateInfo = info;
                                if (info != null && info.Ok && info.IsNewer(Log.Version))
                                {
                                    _hub.NewVersion = info.Version;
                                    try { _hub.Invalidate(); } catch { }
                                    Log.Info(L.T("发现新版本 v") + info.Version + L.T("（当前 v") + Log.Version + L.T("）"));
                                    SetStatus(L.T("发现新版本 v") + info.Version + L.T("，点左下角版本标签查看"));
                                    // 自动检测更新：发现新版本直接把检查更新窗弹出来（每次启动最多弹一次）
                                    // 注意：新手引导正开着时不能弹——检查更新窗是模态窗，会把置顶的引导层禁用掉，用户点不了「下一步」只能任务管理器杀进程。
                                    // 先记下来，等引导结束（完成/跳过）后再弹。
                                    if (_autoUpdateShown != info.Version)
                                    {
                                        _autoUpdateShown = info.Version;
                                        if (_tour != null && !_tour.IsDisposed) _pendingAutoUpdate = info.Version;
                                        else try { OpenUpdate(); } catch { }
                                    }
                                }
                                else if (info != null && info.Ok)
                                {
                                    if (!string.IsNullOrEmpty(_hub.NewVersion))
                                    {
                                        _hub.NewVersion = "";
                                        try { _hub.Invalidate(); } catch { }
                                    }
                                }
                            });
                        }
                        catch { }
                    });
                };
                t.Start();
            }
            catch (Exception ex) { Log.Warn(L.T("启动更新检查失败: ") + ex.Message); }
        }

        /// <summary>点左下角版本标签：打开检查更新窗（含下载与自动替换）。</summary>
        private void OpenUpdate()
        {
            if (_tour != null && !_tour.IsDisposed)
            {
                // 防御：引导层置顶且是 owner 的子窗口，模态窗一开引导会被禁用 → 卡死。挂起，等引导结束再弹
                if (_pendingAutoUpdate == "") _pendingAutoUpdate = (_updateInfo != null && _updateInfo.Version != null) ? _updateInfo.Version : "1";
                return;
            }
            try
            {
                UpdateForm.Open(this, UpdateUrl(), Log.Version, Application.ExecutablePath);
            }
            catch (Exception ex)
            {
                Log.Error(L.T("打开检查更新失败"), ex);
                MessageBox.Show(this, L.T("打开检查更新窗口失败：") + ex.Message, L.T("检查更新"),
                    MessageBoxButtons.OK, MessageBoxIcon.Warning);
            }
            // 窗里下完并更新过的话，进程已经退了；能回到这里说明只是看了看，重新静默核对一次
            if (!IsDisposed && !Disposing)
            {
                string url = UpdateUrl();
                ThreadPool.QueueUserWorkItem(delegate
                {
                    UpdateInfo info = Updater.Check(url, 6000);
                    try
                    {
                        BeginInvoke((MethodInvoker)delegate
                        {
                            if (IsDisposed) return;
                            _updateInfo = info;
                            _hub.NewVersion = (info != null && info.Ok && info.IsNewer(Log.Version)) ? info.Version : "";
                            try { _hub.Invalidate(); } catch { }
                        });
                    }
                    catch { }
                });
            }
        }

        private void PathHelpOpen(string path)
        {
            if (string.IsNullOrEmpty(path))
            {
                MessageBox.Show(this, L.T("这个路径还不存在。"), L.T("提示"), MessageBoxButtons.OK, MessageBoxIcon.Information);
                return;
            }
            FileOps.OpenInExplorer(path);
        }

        /// <summary>
        /// 【模组管理器】= RimCrow。先把它自己的路径配置写成当前这台机器的真实路径
        /// （游戏本体 game_install_path / config 用 user_data_path），玩家点开就能直接拖排序。
        /// RimCrow 找不到时退回整合包自带的 RimSort。
        /// </summary>
        private bool _rimcrowInit;

        private void OpenModManager()
        {
            string exe = null;
            try { exe = RimCrow.FindExe(_st, _ctx); }
            catch (Exception ex) { Log.Warn("查找 RimCrow 失败: " + ex.Message); }

            if (string.IsNullOrEmpty(exe))
            {
                // 免安装版 exe 不自带 RimCrow（只有安装包里内嵌了一份）：先试整合包自带的 RimSort，
                // 都没有就退回内置的模组网状图，别让「模组管理」点了没反应。
                if (!string.IsNullOrEmpty(_ctx.RimSortExe) && File.Exists(_ctx.RimSortExe))
                {
                    OpenRimSort();
                    return;
                }
                Log.Warn(L.T("没找到 RimCrow，退到内置模组网状图"));
                SetStatus(L.T("没找到 RimCrow，已打开内置模组网状图"));
                MessageBox.Show(this,
                    L.T("没找到 RimCrow.exe。\r\n\r\n· 用【安装包】装的启动器自带 RimCrow，落在 安装目录\\RimCrow\\ 下；\r\n· 免安装版要把 RimCrow 文件夹放在启动器 exe 旁边，它才找得到。\r\n\r\n这次先用内置的模组网状图顶上，排序和依赖照样能看。"),
                    L.T("没找到 RimCrow"), MessageBoxButtons.OK, MessageBoxIcon.Information);
                OpenModGraph();
                return;
            }

            string msg;
            bool ok = false;
            try { ok = RimCrow.Configure(exe, _ctx, out msg); }
            catch (Exception ex) { msg = ex.Message; }

            // 全新的 RimCrow 还没有 data\config.json：先让它自己跑一次初始化（onefile 首启要解包，
            // 最长一两分钟），等它把库建出来，再把整合包路径写进去、重新打开。
            // 这样 RimCrow 打开默认就是当前整合包，而不是它自己搜到的 Steam 原版。
            if (!ok && msg == RimCrow.NeedInit)
            {
                if (RimCrowDb.InUse())
                {
                    MessageBox.Show(this, L.T("RimCrow 现在正开着。先把它关掉，再点一次「模组管理」，路径就会切到当前整合包。"),
                        L.T("RimCrow 正在运行"), MessageBoxButtons.OK, MessageBoxIcon.Information);
                    return;
                }
                if (_rimcrowInit)
                {
                    SetStatus(L.T("RimCrow 正在初始化，请稍候…"));
                    return;
                }
                Log.Info(L.T("RimCrow 首次运行，先让它初始化配置：") + exe);
                string err0 = RimCrow.Start(exe, "");
                if (err0.Length != 0)
                {
                    Log.Error(L.T("启动 RimCrow 失败"), new Exception(err0));
                    MessageBox.Show(this, L.T("打不开 RimCrow：") + err0 + "\r\n\r\n" + exe,
                        L.T("出错了"), MessageBoxButtons.OK, MessageBoxIcon.Error);
                    return;
                }

                _rimcrowInit = true;
                SetStatus(L.T("RimCrow 首次初始化中（约 1 分钟），完成后自动把路径切到当前整合包…"));
                ThreadPool.QueueUserWorkItem(delegate(object o)
                {
                    bool ready = RimCrow.WaitReady(exe, 300000);
                    try { RimCrow.KillAll(); } catch { }
                    System.Threading.Thread.Sleep(1500);
                    bool ok2 = false;
                    string msg2 = "";
                    try { ok2 = RimCrow.Configure(exe, _ctx, out msg2); }
                    catch (Exception ex) { msg2 = ex.Message; }
                    try
                    {
                        BeginInvoke((MethodInvoker)delegate
                        {
                            _rimcrowInit = false;
                            if (!ready)
                            {
                                MessageBox.Show(this, L.T("RimCrow 初始化没等到配置生成（是不是被杀软拦了？）。\r\n可以再点一次「模组管理」重试。"),
                                    L.T("RimCrow"), MessageBoxButtons.OK, MessageBoxIcon.Warning);
                                return;
                            }
                            if (!ok2)
                            {
                                MessageBox.Show(this, L.T("RimCrow 初始化好了，但整合包路径没写进去：") + msg2
                                    + L.T("\r\n\r\n在它界面里点【系统设置 → 路径配置】手动选一次也行。"),
                                    L.T("路径同步失败"), MessageBoxButtons.OK, MessageBoxIcon.Warning);
                            }
                            else
                            {
                                Log.Info(L.T("RimCrow 已同步整合包路径：") + _ctx.GameDir + L.T("　配置：") + _ctx.SaveDataDir);
                                SetStatus(L.T("RimCrow 已切到当前整合包，正在打开…"));
                            }
                            string err1 = RimCrow.Start(exe, "");
                            if (err1.Length != 0)
                                MessageBox.Show(this, L.T("打不开 RimCrow：") + err1 + "\r\n\r\n" + exe,
                                    L.T("出错了"), MessageBoxButtons.OK, MessageBoxIcon.Error);
                        });
                    }
                    catch { }
                });
                return;
            }

            if (ok)
                Log.Info(L.T("RimCrow 已同步为当前整合包：") + exe + L.T("　游戏本体：") + _ctx.GameDir + L.T("　配置：") + _ctx.SaveDataDir);
            else
                Log.Warn(L.T("RimCrow 路径自动配置失败：") + msg);

            SetStatus(L.T("正在启动 RimCrow…（首次启动要解包，十几秒）"));
            string err = RimCrow.Start(exe, "");
            if (err.Length != 0)
            {
                Log.Error(L.T("启动 RimCrow 失败"), new Exception(err));
                MessageBox.Show(this, L.T("打不开 RimCrow：") + err + "\r\n\r\n" + exe,
                    L.T("出错了"), MessageBoxButtons.OK, MessageBoxIcon.Error);
                return;
            }

            if (!ok && !string.IsNullOrEmpty(msg))
                MessageBox.Show(this, L.T("RimCrow 起来了，但路径没写进去：") + msg +
                    L.T("\r\n\r\n在它界面里点【系统设置 → 路径配置】手动选一次游戏本体就行。"),
                    L.T("提示"), MessageBoxButtons.OK, MessageBoxIcon.Warning);
            else if (ok && !string.IsNullOrEmpty(msg))
                MessageBox.Show(this, L.T("RimCrow 已经打开，但路径这次没完全同步：") + msg +
                    L.T("\r\n\r\n把 RimCrow 关掉再点一次「模组管理」就会写进去。"),
                    L.T("路径同步"), MessageBoxButtons.OK, MessageBoxIcon.Information);
        }

        private void OpenRimSort()
        {
            try
            {
                if (string.IsNullOrEmpty(_ctx.RimSortExe) || !File.Exists(_ctx.RimSortExe))
                {
                    MessageBox.Show(this, L.T("没有在整合包目录里找到 RimSort 模组管理器。\n\n排序功能可以直接用启动器里的【排序】页。"),
                        L.T("没找到 RimSort"), MessageBoxButtons.OK, MessageBoxIcon.Information);
                    return;
                }
                Log.Info(L.T("正在启动 RimSort：") + _ctx.RimSortExe);
                ProcessStartInfo psi = new ProcessStartInfo(_ctx.RimSortExe);
                psi.WorkingDirectory = Path.GetDirectoryName(_ctx.RimSortExe);
                psi.UseShellExecute = false;
                Process.Start(psi);
            }
            catch (Exception ex)
            {
                Log.Error(L.T("启动 RimSort 失败"), ex);
                MessageBox.Show(this, L.T("启动 RimSort 失败：") + ex.Message, L.T("出错了"), MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
        }
    }
}
