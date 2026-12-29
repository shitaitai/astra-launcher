using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Drawing;
using System.Diagnostics;
using System.Drawing.Drawing2D;
using System.IO;
using System.Windows.Forms;

namespace Zogos
{
    /// <summary>
    /// 创意工坊（P3R 视觉版）：深钴蓝底 + 极细网格 + 红色斜棱识别条；
    /// 输入框只留一条下划线，筛选器做成斜切小牌，列表头/行全部自绘，
    /// 选中行 = 白纸斜板 + 墨字 + 红斜条（和主页 SKILL 菜单同一套语言）。
    /// </summary>
    public class WorkshopForm : Form
    {
        private Settings _st;
        private PackContext _ctx;
        private Image _bgImage;
        private ZVideoWall _bgWall;   // 自定义视频背景（内置 Media Foundation 解码）
        private TextBox _txtQuery;
        private ListView _list;
        private ImageList _thumbs;
        private const int ThumbW = 112;
        private const int ThumbH = 63;
        private ZButton _btnSearch, _btnOpen, _btnDownload, _btnDownloadTo;
        private BackgroundWorker _worker;
        private LoadingOverlay _overlay;

        // 筛选状态（用自绘小牌代替系统 ComboBox）
        private int _verIdx = 0, _typeIdx = 0;
        private bool _translate = true;
        private string _status = "";
        private string _menuMsg = "";      // 第 1 级页面上的一行即时状态（点菜单后要有反馈）
        private bool _opening = false;
        private readonly string[] _vers;
        private readonly string[] _types;

        private struct Hot { public Rectangle R; public int Act; }
        private readonly List<Hot> _hits = new List<Hot>();
        private int _hotAct = -1;

        private Rectangle _rcVer, _rcType, _rcTrans, _rcBack;

        // ---- 两级结构：0 = 菜单页，1 = 搜索结果页 ----
        private int _page = 0;
        private static readonly string[] MenuActs = { "搜索工坊", "工坊同步", "打开创意工坊", "加速诊断", "AI 接口" };
        private static readonly float[] MenuSkew = { -0.18f, -0.27f, -0.34f, -0.22f, -0.31f };
        private static readonly float[] MenuFs = { 35f, 42f, 37f, 39f, 33f };
        private readonly Rectangle[] _rcMenu = new Rectangle[5];
        private readonly float[] _easeMenu = new float[5];
        private int _hotMenu = -1;
        private FastClock _anim;
        private bool _apiOk;
        private int _modsCount = -1;
        private string _modsErr = null;
        private readonly string[] _sugg = { "脸部动画", "种族", "表情", "存储" };

        public WorkshopForm(Settings st, PackContext ctx)
        {
            _st = st;
            _ctx = ctx;
            _vers = new string[] { L.T("全部版本"), "1.7", "1.6", "1.5", "1.4" };
            _types = new string[] { L.T("模组"), L.T("合集") };

            Text = L.T("RimWorld 创意工坊搜索");
            StartPosition = FormStartPosition.CenterParent;
            ClientSize = new Size(980, 640);
            MinimumSize = new Size(860, 480);
            Font = Fonts.F(9f);
            DoubleBuffered = true;
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint
                | ControlStyles.UserPaint | ControlStyles.ResizeRedraw | ControlStyles.SupportsTransparentBackColor, true);
            try { BackColor = Color.Transparent; } catch { }   // 第 1 级透明：主窗视频直接透上来
            try { Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch { }

            _txtQuery = new TextBox();
            _txtQuery.Font = P3.C(10.5f, false);
            _txtQuery.BorderStyle = BorderStyle.None;
            _txtQuery.BackColor = Color.FromArgb(9, 21, 40);
            _txtQuery.ForeColor = P3.Paper;
            _txtQuery.KeyDown += delegate(object s, KeyEventArgs e)
            {
                if (e.KeyCode == Keys.Enter) { e.SuppressKeyPress = true; DoSearch(); }
            };
            _txtQuery.GotFocus += delegate(object s, EventArgs e) { Invalidate(); };
            _txtQuery.LostFocus += delegate(object s, EventArgs e) { Invalidate(); };
            Controls.Add(_txtQuery);

            _btnSearch = MkBtn(L.T("搜索"), 150, 42, true);
            _btnSearch.Click += delegate(object s, EventArgs e) { DoSearch(); };
            Controls.Add(_btnSearch);

            _list = new ListView();
            _list.View = View.Details;
            _list.FullRowSelect = true;
            _list.MultiSelect = false;
            _list.GridLines = false;
            _list.HideSelection = false;
            _list.HeaderStyle = ColumnHeaderStyle.None;
            _list.BorderStyle = BorderStyle.None;
            _list.Font = P3.C(9f, false);
            _list.BackColor = Color.FromArgb(5, 11, 22);
            _list.ForeColor = P3.Paper;
            _list.Columns.Add(L.T("模组"), 360);
            _list.Columns.Add(L.T("订阅"), 90);
            _list.Columns.Add(L.T("简介"), 440);
            try
            {
                _thumbs = new ImageList();
                _thumbs.ImageSize = new Size(ThumbW, ThumbH);
                _thumbs.ColorDepth = ColorDepth.Depth32Bit;
                _list.SmallImageList = _thumbs;
            }
            catch { }
            _list.OwnerDraw = true;
            _list.DrawColumnHeader += List_DrawColumnHeader;
            _list.DrawItem += List_DrawItem;
            _list.DrawSubItem += List_DrawSubItem;
            _list.DoubleClick += delegate(object s, EventArgs e) { OpenSelectedPage(); };
            _list.SelectedIndexChanged += delegate(object s, EventArgs e) { Invalidate(); };
            _list.Visible = false;
            Controls.Add(_list);

            _btnDownload = MkBtn(L.T("订阅并安装到 Mods"), 196, 40, true);
            _btnDownload.Click += delegate(object s, EventArgs e) { DownloadSelected(); };
            Controls.Add(_btnDownload);

            _btnDownloadTo = MkBtn(L.T("下载到自定义目录…"), 196, 40, false);
            _btnDownloadTo.Click += delegate(object s, EventArgs e) { DownloadSelectedTo(); };
            Controls.Add(_btnDownloadTo);


            _btnOpen = MkBtn(L.T("打开模组页面"), 146, 40, false);
            _btnOpen.Click += delegate(object s, EventArgs e) { OpenSelectedPage(); };
            Controls.Add(_btnOpen);


            _overlay = new LoadingOverlay();
            _overlay.Bounds = ClientRectangle;
            Controls.Add(_overlay);

            _status = L.T("输入关键词搜索，或先点下面这些词试试。");
            KeyPreview = true;
            KeyDown += delegate(object s, KeyEventArgs e)
            {
                if (e.KeyCode != Keys.Escape) return;
                if (_page == 1) BackToMenu(); else Close();
            };
            _anim = new FastClock(this, 16);
            _anim.Tick += delegate(object s, EventArgs e) { AnimateMenu(); };
            _anim.Start();
            ReadEnv();
            Resize += delegate(object s, EventArgs e) { LayoutControls(); Invalidate(); };
            LayoutControls();
            InitBackground();
            ApplyPage();
            if (Environment.GetEnvironmentVariable("ZOGOS_SHOT_ROWS") == "1") FillDemoRows();
            Invalidate();
        }

        private void InitBackground()
        {
            try
            {
                if (_st == null) return;
                if (_st.BgMode == 4 && !string.IsNullOrEmpty(_st.CustomVideo) && File.Exists(_st.CustomVideo))
                {
                    // 自定义视频背景：用内置 Media Foundation 解码器直接放（原分辨率原帧率）
                    _bgWall = new ZVideoWall(_st.CustomVideo, Path.Combine(ZVideoWall.CacheRoot, "cover"));
                    _bgWall.Host = this;
                    _bgWall.SetFitSize(Math.Max(640, ClientSize.Width), Math.Max(400, ClientSize.Height));
                    _bgWall.MaxFps = 30;
                    _bgWall.Advanced += delegate { try { if (IsHandleCreated && !IsDisposed) Invalidate(); } catch { } };
                    _bgWall.Start();
                }
                else if (_st.BgMode == 1) _bgImage = AppLogo.GetByName("bg1");
                else if (_st.BgMode == 2) _bgImage = AppLogo.GetByName("bg2");
                else if (_st.BgMode == 3 && !string.IsNullOrEmpty(_st.CustomBg) && File.Exists(_st.CustomBg)) _bgImage = AppLogo.LoadFile(_st.CustomBg);
            }
            catch { }
        }

        protected override CreateParams CreateParams
        {
            get
            {
                CreateParams cp = base.CreateParams;
                cp.ExStyle |= 0x02000000; // WS_EX_COMPOSITED：整窗离屏合成，子控件不再跟着闪
                return cp;
            }
        }

        private Bitmap _bgScaled;
        private Size _bgScaledFor = Size.Empty;

        private void EnsureScaledBg(int w, int h)
        {
            if (_bgImage == null) { _bgScaled = null; return; }
            if (_bgScaled != null && _bgScaledFor.Width == w && _bgScaledFor.Height == h) return;
            try
            {
                float sc = Math.Max((float)w / _bgImage.Width, (float)h / _bgImage.Height);
                int dw = Math.Max(1, (int)Math.Round(_bgImage.Width * sc));
                int dh = Math.Max(1, (int)Math.Round(_bgImage.Height * sc));
                Bitmap nb = new Bitmap(dw, dh);
                using (Graphics ng = Graphics.FromImage(nb))
                {
                    ng.InterpolationMode = InterpolationMode.HighQualityBilinear;
                    ng.DrawImage(_bgImage, new Rectangle(0, 0, dw, dh));
                }
                if (_bgScaled != null) _bgScaled.Dispose();
                _bgScaled = nb;
                _bgScaledFor = new Size(w, h);
            }
            catch { _bgScaled = null; }
        }

        protected override void OnPaintBackground(PaintEventArgs e)
        {
            // 第 1 级：不铺任何底色/遮罩，交给父级把视频画进来（透明留白）
            if (_page == 0) { base.OnPaintBackground(e); return; }
            try
            {
                Rectangle r = ClientRectangle;
                Graphics g = e.Graphics;
                if (_bgWall != null && _bgWall.Ready)
                {
                    _bgWall.Draw(g, r, 1.04f, 255);
                    using (SolidBrush ov = new SolidBrush(Color.FromArgb(150, 4, 9, 20)))
                        g.FillRectangle(ov, r);
                }
                else if (_bgImage != null)
                {
                    EnsureScaledBg(r.Width, r.Height);
                    Image draw = _bgScaled != null ? (Image)_bgScaled : _bgImage;
                    int dx = r.X + (r.Width - draw.Width) / 2;
                    int dy = r.Y + (r.Height - draw.Height) / 2;
                    g.DrawImageUnscaled(draw, dx, dy);
                    using (SolidBrush ov = new SolidBrush(Color.FromArgb(150, 4, 9, 20)))
                        g.FillRectangle(ov, r);
                }
                else
                {
                    using (LinearGradientBrush bg = new LinearGradientBrush(
                        new Rectangle(0, 0, Math.Max(2, r.Width), Math.Max(2, r.Height)),
                        Color.FromArgb(3, 8, 17), Color.FromArgb(10, 30, 55), 62f))
                    {
                        bg.WrapMode = WrapMode.TileFlipXY;
                        g.FillRectangle(bg, r);
                    }
                }

                // 极细网格（像 P3 的界面底纹，只在深底上隐隐透出来）
                using (Pen gp = new Pen(Color.FromArgb(15, 120, 200, 240), 1f))
                {
                    for (int x = 0; x < r.Width; x += 64) g.DrawLine(gp, x, 0, x, r.Height);
                    for (int y = 0; y < r.Height; y += 64) g.DrawLine(gp, 0, y, r.Width, y);
                }
                // 斜向速度线，越靠右下越淡
                P3Paint.SpeedLines(g, r, P3.Cyan, 7, 92, 26f);

                // 顶部一条压暗带：让标题/输入区永远能读
                using (LinearGradientBrush tb = new LinearGradientBrush(
                    new Rectangle(0, 0, Math.Max(2, r.Width), 170),
                    Color.FromArgb(190, 3, 8, 17), Color.FromArgb(0, 3, 8, 17), 90f))
                {
                    tb.WrapMode = WrapMode.TileFlipXY;
                    g.FillRectangle(tb, 0, 0, r.Width, 170);
                }
            }
            catch { base.OnPaintBackground(e); }
        }

        private void LayoutControls()
        {
            int w = ClientSize.Width, h = ClientSize.Height, m = 30;
            if (w < 300 || h < 260) return;

            // 第 1 级：右侧阶梯菜单（和主页同一套排布逻辑）
            int rowW = Math.Min(330, (int)(w * 0.36f));
            int rowH = Math.Max(46, (int)(h * 0.112f));
            int step = Math.Max(16, (int)(w * 0.030f));
            float[] fy = { 0.255f, 0.353f, 0.451f, 0.549f, 0.647f };
            for (int i = 0; i < 5; i++)
            {
                int right = w - m - 6 - (4 - i) * step;
                _rcMenu[i] = new Rectangle(right - rowW, (int)(h * fy[i]), rowW, rowH);
            }

            // 第 2 级：搜索页
            _txtQuery.Bounds = new Rectangle(m + 2, 78, Math.Max(140, w - m * 2 - 176), 30);
            _btnSearch.Bounds = new Rectangle(w - m - 152, 70, 152, 44);
            _rcBack = new Rectangle(w - m - 140, 16, 140, 20);

            _rcVer = new Rectangle(m, 128, 158, 34);
            _rcType = new Rectangle(m + 170, 128, 120, 34);
            _rcTrans = new Rectangle(m + 302, 128, 208, 34);

            _list.Bounds = new Rectangle(m, 212, Math.Max(120, w - m * 2), Math.Max(110, h - 212 - 118));

            int by = h - 66;
            int rx = w - m;
            rx -= 158; _btnOpen.Bounds = new Rectangle(rx, by, 158, 42);
            rx -= 10 + 210; _btnDownload.Bounds = new Rectangle(rx, by, 210, 42);
            rx -= 10 + 176; if (_btnDownloadTo != null) _btnDownloadTo.Bounds = new Rectangle(rx, by, 176, 42);

            // 列宽按窗口自适应：模组 42%、订阅 90、简介吃满剩下的
            try
            {
                if (_list.Columns.Count == 3)
                {
                    int total = _list.ClientSize.Width;
                    int c1 = 90;
                    int c0 = Math.Max(220, (int)(total * 0.42f));
                    _list.Columns[0].Width = c0;
                    _list.Columns[1].Width = c1;
                    _list.Columns[2].Width = Math.Max(160, total - c0 - c1 - 2);
                }
            }
            catch { }

            if (_overlay != null) _overlay.Bounds = ClientRectangle;
        }

        private ZButton MkBtn(string text, int w, int h, bool primary)
        {
            ZButton b = new ZButton();
            b.Text = text;
            b.SetFont(P3.C(primary ? 10.5f : 9.5f, true));
            b.Skew = -10;
            b.Primary = primary;
            b.BorderWidth = 1;
            b.BorderColor = P3.A(P3.Cyan, 150);
            if (primary)
            {
                b.BackNormal = P3.Paper; b.BackHover = Color.White;
                b.BackDown = Color.FromArgb(228, P3.Paper); b.TextColor = P3.Ink;
            }
            else
            {
                b.BackNormal = Color.FromArgb(205, 8, 22, 44);
                b.BackHover = P3.Paper;
                b.BackDown = Color.FromArgb(228, P3.Paper);
                b.TextColor = P3.Paper;
            }
            b.Size = new Size(w, h);
            return b;
        }

        // ======================= 自绘 =======================

        private static string Cut(Graphics g, string s, Font f, int maxW)
        {
            if (string.IsNullOrEmpty(s)) return "";
            try
            {
                if (g.MeasureString(s, f).Width <= maxW) return s;
                for (int n = s.Length - 1; n > 2; n--)
                {
                    string t = s.Substring(0, n) + "…";
                    if (g.MeasureString(t, f).Width <= maxW) return t;
                }
            }
            catch { }
            return s;
        }

        private void AddHit(int act, Rectangle r)
        {
            if (r.Width <= 0 || r.Height <= 0) return;
            Hot h = new Hot(); h.R = r; h.Act = act;
            _hits.Add(h);
        }

        private void Chip(Graphics g, Rectangle r, string label, string value, bool hot, bool checkedOn, bool toggle)
        {
            float sk = -10f;
            if (hot)
                P3Paint.Plate(g, r, sk, P3.Paper, Color.Transparent, 0f, Color.FromArgb(120, 0, 0, 0), 6, 6);
            else
                P3Paint.Plate(g, r, sk, Color.FromArgb(200, 7, 20, 40), P3.A(P3.Cyan, 130), 1f,
                    Color.FromArgb(80, 0, 0, 0), 5, 5);

            int x = r.Left + 14;
            if (toggle)
            {
                int bs = 12;
                Rectangle box = new Rectangle(x, r.Top + (r.Height - bs) / 2, bs, bs + 2);
                if (checkedOn)
                {
                    using (SolidBrush rb = new SolidBrush(P3.Brand)) g.FillRectangle(rb, box);
                    using (Pen cp = new Pen(Color.White, 2f))
                    {
                        cp.StartCap = LineCap.Round; cp.EndCap = LineCap.Round; cp.LineJoin = LineJoin.Round;
                        g.DrawLines(cp, new PointF[] {
                            new PointF(box.Left + 2, box.Top + 6),
                            new PointF(box.Left + 5, box.Bottom - 3),
                            new PointF(box.Right - 1, box.Top + 2) });
                    }
                }
                else
                {
                    using (Pen p = new Pen(hot ? P3.Ink : P3.A(P3.Cyan, 190), 1.4f)) g.DrawRectangle(p, box);
                }
                x += bs + 8;
                P3Paint.SolidText(g, label, P3.C(8.5f, checkedOn),
                    new Rectangle(x, r.Top, r.Right - x - 10, r.Height),
                    hot ? P3.Ink : (checkedOn ? P3.Paper : P3.A(P3.Paper, 190)), 0f,
                    StringAlignment.Near, StringAlignment.Center);
                return;
            }

            P3Paint.SolidText(g, label, P3.C(8f, false),
                new Rectangle(x, r.Top, 54, r.Height),
                hot ? P3.A(P3.Ink, 190) : P3.A(P3.TextDim, 220), 0f, StringAlignment.Near, StringAlignment.Center);
            P3Paint.SolidText(g, value, P3.C(9.5f, true),
                new Rectangle(x + 44, r.Top, r.Right - x - 44 - 12, r.Height),
                hot ? P3.Ink : P3.Paper, 0f, StringAlignment.Near, StringAlignment.Center);
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing)
            {
                try { if (_bgWall != null) { _bgWall.Dispose(); _bgWall = null; } } catch { }
            }
            base.Dispose(disposing);
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            try
            {
                Graphics g = e.Graphics;
                g.SmoothingMode = SmoothingMode.AntiAlias;
                g.TextRenderingHint = System.Drawing.Text.TextRenderingHint.ClearTypeGridFit;
                _hits.Clear();

                int w = ClientSize.Width, h = ClientSize.Height, m = 30;
                if (w < 300 || h < 260) return;

                // ---------- 识别行 ----------
                using (SolidBrush rb = new SolidBrush(P3.Brand))
                    g.FillPolygon(rb, new PointF[] {
                        new PointF(m + 2, 16), new PointF(m + 22, 16),
                        new PointF(m + 16, 36), new PointF(m - 4, 36) });
                P3Paint.SolidText(g, "01", P3.D(9.5f), new Rectangle(m + 1, 16, 22, 20), Color.White,
                    -12f, StringAlignment.Center, StringAlignment.Center);
                P3Paint.SolidText(g, "STEAM WORKSHOP", P3.D(10.5f), new Rectangle(m + 34, 16, 260, 20),
                    P3.Cyan, -10f, StringAlignment.Near, StringAlignment.Center);

                // 菜单页：右侧阶梯菜单 + 左侧状态，直接收工
                if (_page == 0) { PaintMenu(g, w, h, m); PaintTrans(g, w, h); return; }

                // 搜索页右上角：返回上一级
                DrawBack(g, _hotAct == 5);
                AddHit(5, _rcBack);

                // ---------- 搜索行 ----------
                P3Paint.SolidText(g, L.T("搜索关键词"), P3.C(8f, true), new Rectangle(m + 2, 58, 120, 16),
                    P3.A(P3.Cyan, 210), 0f, StringAlignment.Near, StringAlignment.Center);

                int uy = _txtQuery.Bottom + 6;
                int uw = _txtQuery.Width + 4;
                bool focus = false;
                try { focus = _txtQuery.Focused; } catch { }
                using (Pen p = new Pen(focus ? P3.Cyan : P3.A(P3.Cyan, 105), focus ? 2f : 1.4f))
                    g.DrawLine(p, m, uy, m + uw, uy);
                using (SolidBrush rb2 = new SolidBrush(focus ? P3.Brand : P3.A(P3.Brand, 170)))
                    g.FillRectangle(rb2, m, uy - 1, Math.Max(28, (int)(uw * 0.3f)), focus ? 4 : 3);

                // ---------- 筛选小牌 ----------
                Chip(g, _rcVer, L.T("版本"), _vers[_verIdx], _hotAct == 10, false, false);
                Chip(g, _rcType, L.T("类型"), _types[_typeIdx], _hotAct == 11, false, false);
                Chip(g, _rcTrans, L.T("中文翻成英文"), "", _hotAct == 12, _translate, true);
                AddHit(10, _rcVer); AddHit(11, _rcType); AddHit(12, _rcTrans);

                // ---------- 结果区 ----------
                Rectangle lb = _list.Bounds;

                // 自绘表头（系统表头右侧会露出一块白底，索性整条自己画）
                Rectangle hd = new Rectangle(lb.Left, lb.Top - 30, lb.Width, 30);
                using (SolidBrush hb2 = new SolidBrush(Color.FromArgb(9, 22, 42))) g.FillRectangle(hb2, hd);
                using (Pen hp = new Pen(P3.A(P3.Cyan, 85))) g.DrawLine(hp, hd.Left, hd.Bottom - 1, hd.Right, hd.Bottom - 1);
                using (SolidBrush rb4 = new SolidBrush(P3.Brand)) g.FillRectangle(rb4, hd.Left, hd.Top + 5, 3, hd.Height - 10);
                try
                {
                    Font fh = P3.C(8.8f, true);
                    int cx = hd.Left;
                    for (int i = 0; i < _list.Columns.Count && i < 3; i++)
                    {
                        int cw = _list.Columns[i].Width;
                        string ht = Cut(g, _list.Columns[i].Text, fh, cw - 22);
                        P3Paint.SolidText(g, ht, fh, new Rectangle(cx + 14, hd.Top, cw - 20, hd.Height),
                            i == 0 ? P3.Paper : P3.A(P3.Cyan, 225), -9f,
                            StringAlignment.Near, StringAlignment.Center);
                        cx += cw;
                    }
                }
                catch { }
                using (SolidBrush rb3 = new SolidBrush(P3.Brand))
                    g.FillPolygon(rb3, new PointF[] {
                        new PointF(hd.Left, hd.Top - 8), new PointF(hd.Left + 26, hd.Top - 8),
                        new PointF(hd.Left + 18, hd.Top - 2), new PointF(hd.Left - 8, hd.Top - 2) });

                if (!_list.Visible)
                {
                    using (Pen fp = new Pen(P3.A(P3.Cyan, 55)))
                        g.DrawRectangle(fp, lb.Left, lb.Top, Math.Max(2, lb.Width - 1), Math.Max(2, lb.Height - 1));
                    using (SolidBrush wb2 = new SolidBrush(Color.FromArgb(14, 3, 9, 18)))
                        g.FillRectangle(wb2, lb.Left + 1, lb.Top + 1, lb.Width - 2, lb.Height - 2);

                    int mid = lb.Top + lb.Height / 2;
                    P3Paint.SolidText(g, "NO RESULTS", P3.D(30f), new Rectangle(lb.Left, mid - 96, lb.Width, 40),
                        P3.A(P3.Paper, 26), -11f, StringAlignment.Center, StringAlignment.Center);
                    P3Paint.SolidText(g, L.T("还没有搜索结果"), P3.C(13f, true),
                        new Rectangle(lb.Left, mid - 52, lb.Width, 26), P3.A(P3.Paper, 225), 0f,
                        StringAlignment.Center, StringAlignment.Center);
                    P3Paint.SolidText(g, L.T("输入关键词后回车，或先点一个试试："), P3.C(8.5f, false),
                        new Rectangle(lb.Left, mid - 20, lb.Width, 20), P3.A(P3.TextDim, 215), 0f,
                        StringAlignment.Center, StringAlignment.Center);

                    int chipW = 104, gap = 12;
                    int sx = lb.Left + (lb.Width - (_sugg.Length * chipW + (_sugg.Length - 1) * gap)) / 2;
                    for (int i = 0; i < _sugg.Length; i++)
                    {
                        Rectangle sr = new Rectangle(sx, mid + 14, chipW, 34);
                        bool sh = _hotAct == 30 + i;
                        if (sh) P3Paint.Plate(g, sr, -10f, P3.Paper, Color.Transparent, 0f, Color.FromArgb(120, 0, 0, 0), 5, 5);
                        else P3Paint.Plate(g, sr, -10f, Color.FromArgb(190, 7, 20, 40), P3.A(P3.Cyan, 120), 1f,
                            Color.FromArgb(70, 0, 0, 0), 4, 4);
                        P3Paint.SolidText(g, _sugg[i], P3.C(9f, true), sr, sh ? P3.Ink : P3.Paper, -10f,
                            StringAlignment.Center, StringAlignment.Center);
                        AddHit(30 + i, sr);
                        sx += chipW + gap;
                    }
                }

                // ---------- 状态行 ----------
                Font fs = P3.C(8.5f, false);
                bool warn = _status != null && (_status.IndexOf(L.T("失败")) >= 0 || _status.IndexOf(L.T("不可用")) >= 0
                    || _status.IndexOf(L.T("注意")) >= 0);
                string st = Cut(g, _status, fs, w - m * 2 - 400);
                P3Paint.SolidText(g, st, fs, new Rectangle(m, h - 96, w - m * 2 - 400, 20),
                    warn ? Color.FromArgb(255, 150, 170) : P3.A(P3.Paper, 220), 0f,
                    StringAlignment.Near, StringAlignment.Center);
                using (SolidBrush wb = new SolidBrush(warn ? P3.Danger : P3.A(P3.Cyan, 90)))
                    g.FillRectangle(wb, m, h - 76, 26, 2);

                PaintTrans(g, w, h);
            }
            catch { }
        }

        private void DrawLink(Graphics g, Rectangle r, string text, bool hot)
        {
            P3Paint.SolidText(g, text, P3.C(8.5f, true), r,
                hot ? P3.Cyan : P3.A(P3.TextDim, 225), -8f, StringAlignment.Near, StringAlignment.Center);
            using (SolidBrush b = new SolidBrush(hot ? P3.Brand : P3.A(P3.Cyan, 80)))
                g.FillRectangle(b, r.Left + 1, r.Bottom - 3, Math.Max(10, r.Width - 14), 2);
        }

        // ======================= 菜单页 =======================

        /// <summary>左侧状态小字用的几条事实，进页面时读一次。</summary>
        private void ReadEnv()
        {
            try { _apiOk = WorkshopWebApi.HasKey(_st); } catch { _apiOk = false; }
            try
            {
                string dir = _ctx == null ? "" : _ctx.ModsDir;
                if (!string.IsNullOrEmpty(dir) && Directory.Exists(dir))
                    _modsCount = Directory.GetDirectories(dir).Length;
                else if (string.IsNullOrEmpty(dir)) _modsErr = L.T("没有绑定整合包");
                else _modsErr = L.T("模组目录不存在");
            }
            catch (Exception ex) { _modsErr = ex.Message; }
        }

        private void ApplyPage()
        {
            bool s = _page == 1;
            BeginTrans();
            try
            {
                _txtQuery.Visible = s;
                _btnSearch.Visible = s;
                _btnDownload.Visible = s;
                _btnOpen.Visible = s;
                _list.Visible = s && _list.Items.Count > 0;
            }
            catch { }
            if (s) { try { _txtQuery.Focus(); } catch { } }
            Invalidate();
        }

        private FastClock _transClock;
        private float _transT = -1f;

        /// <summary>二级界面切换也来一下：白斜板从左扫到右。</summary>
        private void BeginTrans()
        {
            try
            {
                if (_transClock == null)
                {
                    _transClock = new FastClock(this, 15);
                    _transClock.Tick += delegate(object s2, EventArgs e2)
                    {
                        try
                        {
                            _transT += 15f / 210f;
                            if (_transT >= 1f) { _transT = -1f; _transClock.Stop(); }
                            Invalidate();
                        }
                        catch { try { _transClock.Stop(); } catch { } }
                    };
                }
                _transT = 0f;
                _transClock.Start();
            }
            catch { }
        }

        private void PaintTrans(Graphics g, int w, int h)
        {
            if (_transT < 0f) return;
            float p = P3.EaseInOut(Math.Min(1f, _transT));
            float bw = w * 0.26f;
            float x = -bw + p * (w + bw * 2f);
            PointF[] pts = new PointF[] {
                new PointF(x, 0), new PointF(x + bw, 0),
                new PointF(x + bw - h * 0.22f, h), new PointF(x - h * 0.22f, h) };
            using (GraphicsPath path = new GraphicsPath())
            {
                path.AddPolygon(pts);
                using (LinearGradientBrush lb = new LinearGradientBrush(
                    new Rectangle(0, 0, Math.Max(2, w), Math.Max(2, h)),
                    Color.FromArgb(236, 244, 247, 250), Color.FromArgb(170, 214, 232, 246), 10f))
                    g.FillPath(lb, path);
                GraphicsState st = g.Save();
                g.SetClip(path);
                P3Paint.SpeedLines(g, new Rectangle(0, 0, w, h), P3.CobaltLite, 26, 20, 18f);
                g.Restore(st);
            }
            using (Pen pen = new Pen(Color.FromArgb(230, P3.Brand), 4f))
                g.DrawLine(pen, x + bw, 0, x + bw - h * 0.22f, h);
        }
        private void BackToMenu()
        {
            _page = 0;
            _hotAct = -1;
            ApplyPage();
        }

        private void EnterSearch()
        {
            _page = 1;
            ApplyPage();
        }

        private void AnimateMenu()
        {
            bool more = false;
            for (int i = 0; i < _easeMenu.Length; i++)
            {
                float t = (i == _hotMenu) ? 1f : 0f;
                float d = t - _easeMenu[i];
                if (Math.Abs(d) > 0.012f) { _easeMenu[i] += d * 0.30f; more = true; }
                else _easeMenu[i] = t;
            }
            if (more) { try { Invalidate(); } catch { } }
        }

        private static Color MenuColor(int i)
        {
            switch (i)
            {
                default: return P3.Row(i);
            }
        }

        /// <summary>GraphicsPath + 描边加粗：P3 那种极厚重、笔直的窄体字。</summary>
        private void HeavyRow(Graphics g, string s, Font f, int boxH, int boxW, Color fill, bool hot)
        {
            if (string.IsNullOrEmpty(s)) return;
            using (GraphicsPath path = new GraphicsPath())
            using (StringFormat sf = new StringFormat(StringFormat.GenericTypographic))
            {
                sf.Alignment = StringAlignment.Near;
                sf.LineAlignment = StringAlignment.Center;
                float em = f.SizeInPoints * g.DpiY / 72f;
                FontFamily fam = FontFamily.GenericSansSerif;
                try { fam = new FontFamily("Noto Sans SC"); } catch { }
                path.AddString(s, fam, (int)FontStyle.Bold, em, new PointF(0, 0), sf);
                RectangleF bb = path.GetBounds();
                using (Matrix sh = new Matrix())
                {
                    sh.Translate(boxW - bb.Right - (int)(em * 0.12f), boxH / 2f - (bb.Top + bb.Height / 2f));
                    path.Transform(sh);
                }
                float fat = Math.Max(2.6f, em * 0.062f);
                using (Pen edge = new Pen(Color.FromArgb(165, 2, 10, 22), fat + 4f))
                using (Pen fat1 = new Pen(fill, fat))
                using (SolidBrush br = new SolidBrush(fill))
                using (SolidBrush ebr = new SolidBrush(Color.FromArgb(165, 2, 10, 22)))
                {
                    edge.LineJoin = LineJoin.Miter; fat1.LineJoin = LineJoin.Miter;
                    edge.MiterLimit = 3f; fat1.MiterLimit = 3f;
                    if (!hot)
                    {
                        GraphicsState sg = g.Save();
                        g.TranslateTransform(4, 5);
                        g.FillPath(ebr, path);
                        g.DrawPath(edge, path);
                        g.Restore(sg);
                    }
                    g.FillPath(br, path);
                    g.DrawPath(fat1, path);
                }
            }
        }

        private void PaintMenu(Graphics g, int w, int h, int m)
        {
            ShadowText(g, L.T("整包模组的 Steam 订阅与同步都在这里"), 9f, false,
                new Rectangle(m + 2, 44, 460, 20), Color.FromArgb(232, 214, 232, 244), 0f, StringAlignment.Near);

            int iy = h - 178;
            using (SolidBrush b = new SolidBrush(P3.Brand))
                g.FillRectangle(b, m, iy - 18, 3, 84);
            DrawStat(g, m + 14, iy - 14, L.T("工坊接口"), _apiOk ? L.T("已配置 API Key") : L.T("未配置 API Key"), _apiOk);
            DrawStat(g, m + 14, iy + 16, L.T("本地模组"),
                _modsCount >= 0 ? (_modsCount + L.T(" 个")) : (_modsErr ?? L.T("未知")), _modsCount > 0);
            DrawStat(g, m + 14, iy + 46, L.T("中文翻译"), _translate ? L.T("开") : L.T("关"), _translate);

            bool hasMsg = !string.IsNullOrEmpty(_menuMsg);
            ShadowText(g, hasMsg ? _menuMsg : L.T("点右侧任意一项开始"), 8.5f, false,
                new Rectangle(m, h - 58, Math.Max(260, w - m * 2 - 20), 18),
                hasMsg ? Color.FromArgb(245, 255, 232, 110) : Color.FromArgb(210, 220, 236, 248), 0f, StringAlignment.Near);
            using (SolidBrush cb = new SolidBrush(P3.A(P3.Cyan, 200)))
                g.FillRectangle(cb, m, h - 36, 56, 2);

            float k = w / 996f;
            for (int i = 4; i >= 0; i--)
            {
                Rectangle r = _rcMenu[i];
                if (r.Width <= 0) continue;
                float hp = _easeMenu[i];
                using (Font f = new Font("Noto Sans SC Black",
                           Math.Max(18f, Math.Min(52f, MenuFs[i] * k * (1f + 0.34f * hp))), FontStyle.Regular, GraphicsUnit.Point))
                {
                    int th = Math.Min(r.Height, (int)(f.SizeInPoints * 1.30f));
                    Rectangle band = new Rectangle(r.Left, r.Top + (r.Height - th) / 2, r.Width, th);

                    float tsW;
                    using (StringFormat mf = new StringFormat(StringFormat.GenericTypographic))
                        tsW = g.MeasureString(MenuActs[i], f, 1200, mf).Width * 0.92f;

                    if (hp > 0.02f)
                    {
                        int pw = Math.Max(12, (int)((tsW + 38) * Math.Min(1f, hp * 1.15f)));
                        Rectangle pr = new Rectangle(band.Right - pw + 8, band.Top - 6, pw, band.Height + 12);
                        P3Paint.Plate(g, pr, MenuSkew[i] * 26f, Color.White, Color.Transparent, 0f,
                            Color.FromArgb(112, 255, 40, 70), 8, 8);
                    }

                    GraphicsState gs = g.Save();
                    g.TranslateTransform(r.Left, r.Top);
                    using (Matrix mx = new Matrix())
                    {
                        mx.Shear(MenuSkew[i], 0f);
                        mx.Scale(0.88f, 1f);
                        g.MultiplyTransform(mx);
                        HeavyRow(g, MenuActs[i], f, th, (int)(r.Width / 0.88f),
                            hp > 0.5f ? P3.Ink : MenuColor(i), hp > 0.5f);
                    }
                    g.Restore(gs);

                    if (hp > 0.28f)
                    {
                        float q = Math.Min(1f, (hp - 0.28f) / 0.72f);
                        float dx = -(1f - q) * (band.Width + 140);
                        float th2 = band.Height * 0.26f;
                        float x0 = band.Right - tsW - 24 + dx;
                        float x1 = band.Right + 6 + dx;
                        float y0 = band.Bottom - band.Height * 0.02f;
                        float y1 = band.Top + band.Height * 0.12f;
                        PointF[] sp = new PointF[]
                        {
                            new PointF(x0, y0),
                            new PointF(x0 + th2 * 0.95f, y0 - th2 * 0.82f),
                            new PointF(x1 + th2 * 0.95f, y1 - th2 * 0.82f),
                            new PointF(x1, y1)
                        };
                        using (SolidBrush rb = new SolidBrush(Color.FromArgb(238, P3.Brand))) g.FillPolygon(rb, sp);
                    }
                }
            }
        }

        private void DrawStat(Graphics g, int x, int y, string label, string value, bool good)
        {
            ShadowText(g, label, 8f, false, new Rectangle(x, y, 80, 18), Color.FromArgb(240, 224, 240, 252), 0f, StringAlignment.Near);
            ShadowText(g, value, 9f, true, new Rectangle(x + 82, y, 260, 18),
                good ? P3.Paper : Color.FromArgb(255, 236, 138), 0f, StringAlignment.Near);
            using (SolidBrush b = new SolidBrush(good ? P3.A(P3.Cyan, 110) : P3.Danger))
                g.FillRectangle(b, x, y + 19, 22, 2);
        }

        /// <summary>透明底上的文字：先垫一层暗影保证在任何画面上都读得清。</summary>
        private void ShadowText(Graphics g, string s, float pt, bool bold, Rectangle box, Color col, float skew, StringAlignment ha)
        {
            if (string.IsNullOrEmpty(s)) return;
            // 注意：P3.C 返回的是全局缓存实例，绝对不能 using / Dispose，
            // 否则后续 ListView 等控件建句柄时 Font.ToHfont() 会抛「参数无效」。
            Font f = P3.C(pt, bold);
            P3Paint.SolidText(g, s, f, new Rectangle(box.X + 2, box.Y + 3, box.Width, box.Height),
                Color.FromArgb(205, 0, 4, 12), skew, ha, StringAlignment.Center);
            P3Paint.SolidText(g, s, f, box, col, skew, ha, StringAlignment.Center);
        }
        private void DrawBack(Graphics g, bool hot)
        {
            Rectangle r = _rcBack;
            P3Paint.SolidText(g, L.T("‹ 返回工坊菜单"), P3.C(9f, true), r,
                hot ? P3.Cyan : P3.A(P3.TextDim, 230), 0f, StringAlignment.Far, StringAlignment.Center);
            using (SolidBrush b = new SolidBrush(hot ? P3.Brand : P3.A(P3.Cyan, 70)))
                g.FillRectangle(b, r.Right - 96, r.Bottom - 2, 96, 2);
        }

        /// <summary>一键：先把加速通道准备好，再用系统浏览器打开工坊页。全程有可见反馈。</summary>
        /// <summary>一键：立刻开一个无边框应用窗口（Edge/Chrome --app），加速通道放后台准备。</summary>
        private void OpenBrowser()
        {
            if (_opening) return;
            _opening = true;
            try { Log.Info(L.T("点开创意工坊（内置页）")); } catch { }
            Say(L.T("正在打开创意工坊…"));
            try { EnterSearch(); } catch { }
            System.Threading.ThreadPool.QueueUserWorkItem(delegate
            {
                Accel.Result ar;
                try { ar = Accel.Ensure(15, delegate(string m) { Say(m); }); }
                catch (Exception ex)
                {
                    ar = new Accel.Result();
                    ar.Message = L.T("加速检查出错：") + ex.Message;
                }
                Accel.Result rr = ar;
                try
                {
                    BeginInvoke((MethodInvoker)delegate
                    {
                        if (IsDisposed || Disposing) return;
                        Say(rr.Message + L.T("  ·  正在拉取热门模组…"));
                        _txtQuery.Text = "";
                        DoSearch();
                        _opening = false;
                        try { Log.Info(L.T("创意工坊通道=") + (rr.Ready ? "ok" : "no") + " " + (rr.Route ?? "") + " " + (rr.Proxy ?? "")); } catch { }
                    });
                }
                catch { }
            });
        }

        /// <summary>用 Edge / Chrome 的 app 模式开一个没有地址栏的独立窗口，相当于内置浏览器。</summary>
        private static bool LaunchAppWindow(string url, out string err)
        {
            err = null;
            try
            {
                string pf86 = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86);
                string pf = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles);
                string local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
                string[] cands = new string[] {
                    Path.Combine(pf86, @"Microsoft\Edge\Application\msedge.exe"),
                    Path.Combine(pf, @"Microsoft\Edge\Application\msedge.exe"),
                    Path.Combine(pf, @"Google\Chrome\Application\chrome.exe"),
                    Path.Combine(pf86, @"Google\Chrome\Application\chrome.exe"),
                    Path.Combine(local, @"Google\Chrome\Application\chrome.exe")
                };
                string exe = null;
                for (int i = 0; i < cands.Length; i++)
                    if (!string.IsNullOrEmpty(cands[i]) && File.Exists(cands[i])) { exe = cands[i]; break; }
                if (exe == null) { err = L.T("系统里没找到 Edge / Chrome"); return false; }

                string profile = Path.Combine(local, @"ZOGOS\webbrowser");
                try { if (!Directory.Exists(profile)) Directory.CreateDirectory(profile); } catch { }

                string args = "--user-data-dir=\"" + profile + "\" --no-first-run --disable-features=Translate --window-position=120,60"
                            + " --window-size=1240,860 --app=" + url;
                Process.Start(new ProcessStartInfo(exe, args) { UseShellExecute = false });
                try { Log.Info(L.T("创意工坊窗口：") + exe); } catch { }
                return true;
            }
            catch (Exception ex)
            {
                err = ex.Message;
                return false;
            }
        }

        /// <summary>菜单页/搜索页都看得见的一行状态。</summary>
        private void Say(string msg)
        {
            if (string.IsNullOrEmpty(msg)) return;
            try
            {
                if (InvokeRequired) { BeginInvoke((MethodInvoker)delegate { Say(msg); }); return; }
                _menuMsg = msg;
                SetStatus(msg);
                Invalidate();
            }
            catch { }
        }

        private void OpenAccel()
        {
            try
            {
                using (SteamAccelForm f = new SteamAccelForm(_st, _ctx))
                    f.ShowDialog(this);
            }
            catch (Exception ex) { SetStatus(L.T("打开诊断失败：") + ex.Message); }
        }

        // ======================= 列表自绘 =======================

        private void List_DrawColumnHeader(object s, DrawListViewColumnHeaderEventArgs e)
        {
            try
            {
                Graphics g = e.Graphics;
                g.SmoothingMode = SmoothingMode.AntiAlias;
                Rectangle r = e.Bounds;
                using (SolidBrush b = new SolidBrush(Color.FromArgb(9, 22, 42))) g.FillRectangle(b, r);
                using (Pen p = new Pen(P3.A(P3.Cyan, 85))) g.DrawLine(p, r.Left, r.Bottom - 1, r.Right, r.Bottom - 1);
                if (e.ColumnIndex == 0)
                    using (SolidBrush rb = new SolidBrush(P3.Brand))
                        g.FillRectangle(rb, r.Left, r.Top + 5, 3, Math.Max(4, r.Height - 10));
                string t = e.Header == null ? "" : e.Header.Text;
                Font f = P3.C(8.8f, true);
                P3Paint.SolidText(g, Cut(g, t, f, r.Width - 24), f,
                    new Rectangle(r.Left + 12, r.Top, r.Width - 20, r.Height),
                    e.ColumnIndex == 0 ? P3.Paper : P3.A(P3.Cyan, 225), -9f,
                    StringAlignment.Near, StringAlignment.Center);
            }
            catch { }
        }

        private void List_DrawItem(object s, DrawListViewItemEventArgs e)
        {
            try
            {
                Graphics g = e.Graphics;
                Rectangle r = e.Bounds;
                bool sel = e.Item != null && e.Item.Selected;
                Color bg = sel ? P3.Paper : (e.ItemIndex % 2 == 0 ? Color.FromArgb(5, 11, 22) : Color.FromArgb(7, 15, 29));
                using (SolidBrush b = new SolidBrush(bg)) g.FillRectangle(b, r);
                if (sel)
                {
                    using (SolidBrush rb = new SolidBrush(P3.Brand))
                        g.FillPolygon(rb, new PointF[] {
                            new PointF(r.Left + 6, r.Top + 4), new PointF(r.Left + 12, r.Top + 4),
                            new PointF(r.Left + 6, r.Bottom - 4), new PointF(r.Left, r.Bottom - 4) });
                }
                else
                {
                    using (SolidBrush sb = new SolidBrush(Color.FromArgb(65, 120, 190, 230)))
                        g.FillRectangle(sb, r.Left, r.Bottom - 1, r.Width, 1);
                }
            }
            catch { }
        }

        private void List_DrawSubItem(object s, DrawListViewSubItemEventArgs e)
        {
            try
            {
                Graphics g = e.Graphics;
                Rectangle r = e.Bounds;
                bool sel = e.Item != null && e.Item.Selected;
                string t = e.SubItem == null ? "" : (e.SubItem.Text ?? "");
                bool first = e.ColumnIndex == 0;
                Font f = P3.C(e.ColumnIndex == 2 ? 8.3f : 9.2f, first);
                Color c = sel ? (e.ColumnIndex == 2 ? Color.FromArgb(150, P3.Ink) : P3.Ink)
                              : (e.ColumnIndex == 1 ? P3.A(P3.Cyan, 235) : P3.A(P3.Paper, 232));
                int pad = first ? (ThumbW + 26) : 10;
                if (!sel && e.ColumnIndex > 0)
                    using (Pen p = new Pen(Color.FromArgb(20, 120, 190, 230)))
                        g.DrawLine(p, r.Left, r.Top + 5, r.Left, r.Bottom - 5);
                // 首列：工坊缩略图（真实图片，不是占位块）
                if (first)
                {
                    Rectangle tr = new Rectangle(r.Left + 12, r.Top + (r.Height - ThumbH) / 2, ThumbW, ThumbH);
                    Image im = null;
                    try
                    {
                        if (e.Item != null && e.Item.ImageIndex >= 0 && _thumbs != null && e.Item.ImageIndex < _thumbs.Images.Count)
                            im = _thumbs.Images[e.Item.ImageIndex];
                    }
                    catch { }
                    if (im != null)
                    {
                        g.DrawImage(im, tr);
                    }
                    else
                    {
                        using (SolidBrush pb = new SolidBrush(sel ? Color.FromArgb(206, 220, 232) : Color.FromArgb(9, 22, 42)))
                            g.FillRectangle(pb, tr);
                        using (SolidBrush qb = new SolidBrush(sel ? Color.FromArgb(150, P3.Ink) : P3.A(P3.Cyan, 120)))
                        {
                            Font qf = P3.C(7.6f, false);
                            g.DrawString(L.T("载入中"), qf, qb,
                                new RectangleF(tr.Left, tr.Top + ThumbH / 2f - 8, ThumbW, 18),
                                new StringFormat { Alignment = StringAlignment.Center });
                        }
                    }
                    using (Pen pp = new Pen(sel ? Color.FromArgb(120, P3.Ink) : Color.FromArgb(120, P3.Cyan), 1f))
                        g.DrawRectangle(pp, tr);
                }
                P3Paint.SolidText(g, Cut(g, t, f, r.Width - pad - 8), f,
                    new Rectangle(r.Left + pad, r.Top, r.Width - pad - 8, r.Height), c, 0f,
                    StringAlignment.Near, StringAlignment.Center);
            }
            catch { }
        }

        // ======================= 交互 =======================

        protected override void OnMouseMove(MouseEventArgs e)
        {
            base.OnMouseMove(e);
            if (_page == 0)
            {
                int hm = HitMenu(e.Location);
                if (hm != _hotMenu) { _hotMenu = hm; Cursor = hm >= 0 ? Cursors.Hand : Cursors.Default; Invalidate(); }
                return;
            }
            int act = -1;
            for (int i = 0; i < _hits.Count; i++)
                if (_hits[i].R.Contains(e.Location)) { act = _hits[i].Act; break; }
            if (act != _hotAct)
            {
                _hotAct = act;
                Cursor = act >= 0 ? Cursors.Hand : Cursors.Default;
                Invalidate();
            }
        }

        protected override void OnMouseLeave(EventArgs e)
        {
            base.OnMouseLeave(e);
            if (_hotMenu != -1) { _hotMenu = -1; Cursor = Cursors.Default; Invalidate(); }
            if (_hotAct != -1) { _hotAct = -1; Cursor = Cursors.Default; Invalidate(); }
        }

        private int HitMenu(Point p)
        {
            for (int i = _rcMenu.Length - 1; i >= 0; i--)
                if (_rcMenu[i].Width > 0 && _rcMenu[i].Contains(p)) return i;
            return -1;
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e);

            if (_page == 0)
            {
                int hm = HitMenu(e.Location);
                if (hm < 0) return;
                switch (hm)
                {
                    case 0: EnterSearch(); break;
                    case 1: OpenSync(); break;
                    case 2: OpenBrowser(); break;
                    case 3: OpenAccel(); break;
                    case 4: OpenAiSetup(); break;
                }
                return;
            }

            int act = -1;
            for (int i = 0; i < _hits.Count; i++)
                if (_hits[i].R.Contains(e.Location)) { act = _hits[i].Act; break; }
            if (act < 0) return;

            if (act == 5) { BackToMenu(); return; }
            if (act == 10) { _verIdx = (_verIdx + 1) % _vers.Length; }
            else if (act == 11) { _typeIdx = (_typeIdx + 1) % _types.Length; }
            else if (act == 12) { _translate = !_translate; }
            else if (act >= 30 && act < 30 + _sugg.Length)
            {
                _txtQuery.Text = _sugg[act - 30];
                DoSearch();
            }
            Invalidate();
        }

        private void SetStatus(string text)
        {
            _status = text ?? "";
            if (!IsDisposed && !Disposing) Invalidate();
        }

        // ======================= 业务 =======================

        /// <summary>调试用：设 ZOGOS_SHOT_ROWS=1 时塞几行假数据，方便截图核对列表样式。</summary>
        private void FillDemoRows()
        {
            string[] t = { "Vanilla Expanded Framework", "Humanoid Alien Races 2.0", "Facial Animation - WIP",
                           "Combat Extended", "Dubs Performance Analyzer" };
            string[] d = { "前置框架库：给其他 VE 系列模组提供公共组件与钩子。", "人形外星种族定义的前置库。",
                           "给小人的脸部加上表情与口型动画。", "重制战斗数值、弹道与护甲计算。",
                           "性能分析器：定位造成卡顿的模组。" };
            for (int i = 0; i < t.Length; i++)
            {
                ListViewItem it = new ListViewItem(t[i]);
                it.SubItems.Add((45912 * (i + 1) * 3).ToString());
                it.SubItems.Add(d[i]);
                _list.Items.Add(it);
            }
            if (_list.Items.Count > 1) _list.Items[1].Selected = true;
            SetStatus(L.T("搜索词：facial  ·  找到 5 个结果  ·  来源：Steam Web API"));
            _page = 1;
            ApplyPage();
        }

        private void DoSearch()
        {
            if (_worker != null && _worker.IsBusy) return;
            string q = _txtQuery.Text.Trim();
            bool trending = q.Length == 0;
            bool translate = _translate && !trending;
            SetBusy(true, trending ? L.T("正在加载热门模组…") : L.T("正在搜索创意工坊…"));
            _worker = new BackgroundWorker();
            _worker.DoWork += delegate(object s, DoWorkEventArgs e)
            {
                SearchResult r = new SearchResult();
                r.Original = q;
                string search = q;
                string terr = null;
                bool usedAi = false;
                if (translate) search = WorkshopClient.TranslateQuery(_st, q, out usedAi, out terr);
                r.SearchText = search;
                r.UsedAi = usedAi;
                r.TranslateMessage = terr;
                string err = null;
                string ver = _verIdx == 0 ? "" : _vers[_verIdx];
                bool coll = _typeIdx == 1;
                string backend = "";
                int total = 0;
                string modsDir = (_ctx == null) ? "" : _ctx.ModsDir;
                r.Items = WorkshopClient.SearchAuto(_st, search, ver, coll, modsDir, q, out err, out backend, out total);
                r.Error = err;
                r.Backend = backend;
                r.Total = total;
                e.Result = r;
            };
            _worker.RunWorkerCompleted += delegate(object s, RunWorkerCompletedEventArgs e)
            {
                if (IsDisposed || Disposing) return;
                SetBusy(false, "");
                SearchResult r = e.Result as SearchResult;
                if (r == null) { SetStatus(L.T("搜索失败：没有返回结果。")); return; }
                _list.BeginUpdate();
                _list.Items.Clear();
                for (int i = 0; i < r.Items.Count; i++)
                {
                    WorkshopItem it = r.Items[i];
                    string desc = it.Description == null ? "" : it.Description.Replace("\r", " ").Replace("\n", " ");
                    if (desc.Length > 220) desc = desc.Substring(0, 220) + "...";
                    ListViewItem row = new ListViewItem(it.Title);
                    row.SubItems.Add(it.Subscriptions.ToString());
                    row.SubItems.Add(desc);
                    row.Tag = it;
                    _list.Items.Add(row);
                }
                _list.EndUpdate();
                _list.Visible = _list.Items.Count > 0;
                try { if (_thumbs != null) _thumbs.Images.Clear(); } catch { }
                LoadThumbs();
                bool isLocal = r.Backend != null && r.Backend.IndexOf(L.T("本地"), StringComparison.Ordinal) >= 0;
                if (_list.Columns.Count > 0)
                    _list.Columns[0].Text = isLocal ? L.T("本地已装模组（不是工坊结果）") : L.T("模组");

                string msg = (trending ? L.T("最近 7 天热门") : L.T("搜索词：") + r.SearchText)
                    + L.T("  ·  找到 ") + r.Items.Count + L.T(" 个结果");
                if (!string.IsNullOrEmpty(r.Backend)) msg += L.T("  ·  来源：") + r.Backend;
                if (isLocal) msg = L.T("【注意】工坊连不上（官方接口缺 API Key，网页被墙），下面列的是你【本地已装】的模组，不是工坊搜索结果。")
                    + L.T("要搜真正的工坊，请先在「工坊同步 / 补齐」里填 Steam API Key。");
                if (r.UsedAi) msg += L.T("  ·  已用 AI 翻译");
                if (r.Items.Count == 0)
                {
                    msg = L.T("工坊搜索不可用（缺 API Key / 网页被 Steam 屏蔽）。请用「工坊同步」里的 API Key，或「按 ID / 链接导入」。");
                    if (!string.IsNullOrEmpty(r.Error)) msg += L.T("   [原因] ") + r.Error;
                }
                else if (!string.IsNullOrEmpty(r.Error)) msg += "  ·  " + r.Error;
                SetStatus(msg);
                if (r.Items.Count == 0 && !WorkshopWebApi.HasKey(_st))
                {
                    DialogResult dr = MessageBox.Show(this,
                        L.T("没有配置 Steam API Key，工坊关键词搜索走不通。") + Environment.NewLine + Environment.NewLine
                        + L.T("现在去申请一个吗？大约 1 分钟。") + Environment.NewLine
                        + L.T("（申请页需要梯子打开；拿到 key 填好之后就可以把梯子关掉）"),
                        L.T("需要 Steam API Key"), MessageBoxButtons.YesNo, MessageBoxIcon.Information);
                    if (dr == DialogResult.Yes) OpenSync();
                }
            };
            _worker.RunWorkerAsync();
        }

        /// <summary>后台逐条下载工坊缩略图，下好一张就贴一张（不阻塞界面）。</summary>
        private void LoadThumbs()
        {
            if (_thumbs == null || _list == null) return;
            if (IsDisposed || Disposing) return;
            List<WorkshopItem> items = new List<WorkshopItem>();
            try
            {
                for (int i = 0; i < _list.Items.Count; i++)
                    items.Add(_list.Items[i].Tag as WorkshopItem);
            }
            catch { return; }   // 列表句柄还没建好/已销毁时别把界面线程打死
            int count = items.Count;
            if (count == 0) return;
            System.Threading.ThreadPool.QueueUserWorkItem(delegate
            {
                for (int i = 0; i < count; i++)
                {
                    WorkshopItem it = items[i];
                    if (it == null || string.IsNullOrEmpty(it.PreviewUrl)) continue;
                    Image img = null;
                    try { img = ThumbCache.Get(it.PreviewUrl, ThumbW, ThumbH); }
                    catch { }
                    if (img == null) continue;
                    int idx = i;
                    try
                    {
                        BeginInvoke((MethodInvoker)delegate
                        {
                            try
                            {
                                if (IsDisposed || Disposing || _thumbs == null || _list == null) return;
                                if (idx >= _list.Items.Count) return;
                                _thumbs.Images.Add(img);
                                _list.Items[idx].ImageIndex = _thumbs.Images.Count - 1;
                                _list.Invalidate();
                            }
                            catch { }
                        });
                    }
                    catch { }
                }
            });
        }

        private void SetBusy(bool busy, string text)
        {
            _btnSearch.Enabled = !busy;
            _btnDownload.Enabled = !busy;
            if (_btnDownloadTo != null) _btnDownloadTo.Enabled = !busy;
            _btnOpen.Enabled = !busy;
            _txtQuery.Enabled = !busy;
            Cursor = busy ? Cursors.WaitCursor : Cursors.Default;
            if (!string.IsNullOrEmpty(text)) SetStatus(text);
            if (_overlay != null)
            {
                if (busy) _overlay.ShowOverlay(L.T("正在加载中，请稍候…"), text);
                else _overlay.HideOverlay();
            }
        }

        private WorkshopItem SelectedItem()
        {
            if (_list.SelectedItems.Count == 0) return null;
            return _list.SelectedItems[0].Tag as WorkshopItem;
        }

        /// <summary>「订阅并安装到 Mods」：强制进整合包 Mods，无视上次记住的自定义目录。</summary>
        private void DownloadSelected()
        {
            Download(false);
        }

        /// <summary>
        /// 下载当前选中项。toCustom=false 一律进整合包 Mods；
        /// toCustom=true 才用设置里记住的自定义目录。
        /// —— 旧版两个按钮共用一个 DownloadSelected()，只要配置里有 WorkshopDownloadDir
        ///    就永远走自定义目录，主按钮永远装不进 Mods。
        /// </summary>
        private void Download(bool toCustom)
        {
            WorkshopItem it = SelectedItem();
            if (it == null) { SetStatus(L.T("先在列表里点一个模组或合集。")); return; }
            bool coll = it.ItemType == "collection" || _typeIdx == 1;

            PackContext tgt = toCustom ? WorkshopTarget() : _ctx;
            if (tgt == null || string.IsNullOrEmpty(tgt.ModsDir) || !Directory.Exists(tgt.ModsDir))
            {
                SetStatus(L.T("没有绑定整合包（或 Mods 目录不存在），先导入/选择整合包再下载。"));
                return;
            }
            SetBusy(true, toCustom
                ? L.T("正在下载到自定义目录：") + tgt.ModsDir
                : L.T("正在安装到整合包 Mods（优先使用内置 steamcmd）…"));
            WorkshopClient.LastDependencyReport = "";
            BackgroundWorker dl = new BackgroundWorker();
            dl.DoWork += delegate(object s, DoWorkEventArgs e)
            {
                string dest, err;
                bool ok = WorkshopClient.DownloadById(_st, tgt, it.Id, coll, delegate(string m)
                {
                    try
                    {
                        if (!IsDisposed && !Disposing)
                            BeginInvoke((MethodInvoker)delegate { if (!IsDisposed) SetStatus(m); });
                    }
                    catch { }
                }, out dest, out err);
                e.Result = new object[] { ok, dest, err };
            };
            dl.RunWorkerCompleted += delegate(object s, RunWorkerCompletedEventArgs e)
            {
                if (IsDisposed || Disposing) return;
                SetBusy(false, "");
                object[] arr = e.Result as object[];
                bool ok = arr != null && (bool)arr[0];
                string dest = arr != null ? Convert.ToString(arr[1]) : "";
                string err = arr != null ? Convert.ToString(arr[2]) : "";
                if (ok)
                {
                    string dep = WorkshopClient.LastDependencyReport;
                    SetStatus((toCustom ? L.T("下载完成并已复制到：") : L.T("已安装到整合包 Mods：")) + dest
                        + (string.IsNullOrEmpty(err) ? "" : L.T("（部分条目失败：") + err + "）")
                        + (string.IsNullOrEmpty(dep) ? "" : "　—　" + dep));
                }
                else SetStatus(L.T("下载失败：") + err);
            };
            dl.RunWorkerAsync();
        }

        /// <summary>「下载到自定义目录…」的目标：只给这一个按钮用，主按钮不读它。</summary>
        private PackContext WorkshopTarget()
        {
            try
            {
                string custom = _st == null ? "" : (_st.WorkshopDownloadDir ?? "").Trim().Trim('"');
                if (custom.Length == 0) return _ctx;
                if (!Directory.Exists(custom))
                {
                    Directory.CreateDirectory(custom);
                    if (!Directory.Exists(custom)) { SetStatus(L.T("自定义下载目录不可用，已退回 Mods：") + custom); return _ctx; }
                }
                PackContext c = new PackContext();
                if (_ctx != null)
                {
                    c.LauncherDir = _ctx.LauncherDir;
                    c.Root = _ctx.Root;
                    c.GameDir = _ctx.GameDir;
                    c.SaveDataDir = _ctx.SaveDataDir;
                    c.SettingsDir = _ctx.SettingsDir;
                    c.PackId = _ctx.PackId;
                }
                c.ModsDir = custom;
                return c;
            }
            catch { return _ctx; }
        }

        /// <summary>下载前先选一个目录（会记住，下次直接下到那儿）。</summary>
        private void DownloadSelectedTo()
        {
            WorkshopItem it = SelectedItem();
            if (it == null) { SetStatus(L.T("先在列表里点一个模组或合集。")); return; }
            string start = _st == null ? "" : (_st.WorkshopDownloadDir ?? "").Trim();
            if (start.Length == 0 || !Directory.Exists(start))
                start = _ctx != null ? _ctx.ModsDir : "";
            using (FolderBrowserDialog d = new FolderBrowserDialog())
            {
                d.Description = L.T("工坊模组下载到哪个文件夹？（下完可直接拖进 Mods）");
                d.ShowNewFolderButton = true;
                if (!string.IsNullOrEmpty(start) && Directory.Exists(start)) d.SelectedPath = start;
                if (d.ShowDialog(this) != DialogResult.OK) return;
                if (_st != null) { _st.WorkshopDownloadDir = d.SelectedPath; try { _st.Save(); } catch { } }
            }
            Download(true);
        }

        private void OpenSelectedPage()
        {
            WorkshopItem it = SelectedItem();
            if (it == null) { SetStatus(L.T("先在列表里点一个模组。")); return; }
            string err;
            if (!WorkshopClient.OpenPage(it.Id, out err)) SetStatus(L.T("打开页面失败：") + err);
        }

        private void OpenSync()
        {
            using (WorkshopSyncForm f = new WorkshopSyncForm(_st, _ctx))
                f.ShowDialog(this);
        }

        private void OpenAiSetup()
        {
            using (AiSetupForm f = new AiSetupForm(_st))
            {
                f.ShowDialog(this);
                if (f.Saved) SetStatus(L.T("AI 接口已保存：") + _st.ApiBase + " / " + _st.ApiModel);
            }
        }

        private class SearchResult
        {
            public string Original;
            public string SearchText;
            public bool UsedAi;
            public string TranslateMessage;
            public string Error;
            public string Backend;
            public int Total;
            public List<WorkshopItem> Items = new List<WorkshopItem>();
        }
    }
}
