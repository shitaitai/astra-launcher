using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Reflection;
using System.Windows.Forms;

namespace Zogos
{
    // =====================================================================
    //  门厅：资源获取的第一步，两扇门
    //   - 创世神界门（一源）：内置数据源，直接用
    //   - 二源通道         ：社区仓库，需要钥匙卡，下载扣耐久
    //  另含签到表、钥匙卡展示、在线活动
    // =====================================================================

    public class GateDoor : Control
    {
        public string Title = "";
        public string Sub = "";
        public string Badge = "";
        public Color Accent = Color.FromArgb(226, 74, 130);
        public bool Locked;
        public float Glow;          // 0..1，鼠标悬停时上升

        public GateDoor()
        {
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint | ControlStyles.SupportsTransparentBackColor, true);
            BackColor = Color.Transparent;
            Cursor = Cursors.Hand;
        }

        protected override void OnMouseEnter(EventArgs e) { base.OnMouseEnter(e); Cursor = Cursors.Hand; }
        protected override void OnMouseLeave(EventArgs e) { base.OnMouseLeave(e); }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = System.Drawing.Text.TextRenderingHint.ClearTypeGridFit;

            Rectangle r = new Rectangle(0, 0, Width - 1, Height - 1);
            int rad = 18;

            using (GraphicsPath path = Round(r, rad))
            {
                // 底色：从门缝透出的光
                using (LinearGradientBrush bg = new LinearGradientBrush(r,
                    Color.FromArgb(255, 10, 18, 34), Color.FromArgb(255, 6, 10, 20), 90f))
                {
                    ColorBlend blend = new ColorBlend(3);
                    blend.Colors = new Color[] {
                        Color.FromArgb(255, Mix(Color.FromArgb(10, 18, 34), Accent, 0.10f + Glow * 0.10f)),
                        Color.FromArgb(255, 7, 12, 24),
                        Color.FromArgb(255, 4, 7, 16) };
                    blend.Positions = new float[] { 0f, 0.55f, 1f };
                    bg.InterpolationColors = blend;
                    g.FillPath(bg, path);
                }

                // 描边光
                using (Pen p = new Pen(Color.FromArgb(Locked ? 90 : (int)(120 + Glow * 90), Accent), Locked ? 1f : 1.6f))
                    g.DrawPath(p, path);

                // 门后的竖向光带（中间一束）
                int gx = Width / 2;
                using (LinearGradientBrush beam = new LinearGradientBrush(
                    new Rectangle(gx - 60, 0, 120, Height), Color.FromArgb(0, Accent), Color.FromArgb((int)(26 + Glow * 26), Accent), 0f))
                {
                    ColorBlend cb = new ColorBlend(3);
                    cb.Colors = new Color[] { Color.FromArgb(0, Accent), Color.FromArgb((int)(30 + Glow * 40), Accent), Color.FromArgb(0, Accent) };
                    cb.Positions = new float[] { 0f, 0.5f, 1f };
                    beam.InterpolationColors = cb;
                    g.FillRectangle(beam, new Rectangle(gx - 60, 1, 120, Height - 2));
                }
            }

            // 菱形徽记
            int cx = Width / 2, cy = 62;
            Point[] dia = new Point[] {
                new Point(cx, cy - 26), new Point(cx + 20, cy), new Point(cx, cy + 26), new Point(cx - 20, cy) };
            using (LinearGradientBrush dg = new LinearGradientBrush(new Rectangle(cx - 20, cy - 26, 40, 52), Accent, Color.White, 60f))
            {
                g.FillPolygon(dg, dia);
            }

            // 标题
            using (Font ft = Fonts.B(17f))
            using (StringFormat sf = new StringFormat())
            {
                sf.Alignment = StringAlignment.Center;
                g.DrawString(Title, ft, Brushes.White, new RectangleF(0, 104, Width, 34), sf);
            }
            using (Font fs = Fonts.F(9f))
            using (StringFormat sf2 = new StringFormat())
            {
                sf2.Alignment = StringAlignment.Center;
                g.DrawString(Sub, fs, new SolidBrush(Color.FromArgb(190, 205, 225)), new RectangleF(0, 142, Width, 24), sf2);
                if (Badge.Length > 0)
                    g.DrawString(Badge, fs, new SolidBrush(Color.FromArgb(215, Accent)), new RectangleF(0, Height - 46, Width, 24), sf2);
            }
        }

        private static Color Mix(Color a, Color b, float t)
        {
            return Color.FromArgb(
                (int)(a.R + (b.R - a.R) * t),
                (int)(a.G + (b.G - a.G) * t),
                (int)(a.B + (b.B - a.B) * t));
        }

        private static GraphicsPath Round(Rectangle r, int rad)
        {
            GraphicsPath p = new GraphicsPath();
            int d = rad * 2;
            p.AddArc(r.X, r.Y, d, d, 180, 90);
            p.AddArc(r.Right - d, r.Y, d, d, 270, 90);
            p.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90);
            p.AddArc(r.X, r.Bottom - d, d, d, 90, 90);
            p.CloseFigure();
            return p;
        }
    }

    public class GateForm : Form
    {
        private Settings _st;
        private PackContext _ctx;

        private GateDoor _doorA, _doorB;
        private Label _lbTitle, _lbHint, _lbCardName, _lbCardUses, _lbCheckTitle, _lbCheckNote, _lbActTitle, _lbStatus;
        private ActivityBanner _actBanner;
        private Panel _cardBox;
        private Image _cardArt;
        private ZButton _btnActivate, _btnBuy, _btnCheckIn, _btnActRefresh, _btnBack, _btnShop;
        private PackFeedForm _feed;
        private GuildForm _guild;
        private GuildMenuForm _menu;
        private GuildDetailForm _detail;

        /// <summary>资源页下完极简包，把压缩包路径抛给主窗。</summary>
        public event Action<string> MiniPackZipRequested;
        private CustomOrderForm _shop;

        private float _fade;
        private Timer _anim;

        public bool Embedded;

        public GateForm(Settings st, PackContext ctx)
        {
            _st = st;
            _ctx = ctx;
            Text = L.T("整合包资源获取");
            StartPosition = FormStartPosition.CenterParent;
            ClientSize = new Size(1120, 760);
            MinimumSize = new Size(980, 680);
            BackColor = Color.FromArgb(4, 7, 16);
            Font = Fonts.F(9f);
            try { Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch { }
            try
            {
                Stream s = Assembly.GetExecutingAssembly().GetManifestResourceStream("Zogos.GateCard.png");
                if (s != null) { _cardArt = Image.FromStream(s); }
            }
            catch { }

            _lbTitle = new Label();
            _lbTitle.Text = L.T("整合包资源获取");
            _lbTitle.Font = Fonts.B(15f);
            _lbTitle.ForeColor = Pal.Accent;
            Controls.Add(_lbTitle);

            _lbHint = new Label();
            _lbHint.Text = L.T("选一扇门进入：创世神界门直达内置资源表；二源通道进入星环委托所（整合包菜单 · 定制窗口）。");
            _lbHint.Font = Fonts.F(9f);
            _lbHint.ForeColor = Pal.TextSub;
            Controls.Add(_lbHint);

            _doorA = new GateDoor();
            _doorA.Title = L.T("创世神界门");
            _doorA.Sub = L.T("内置数据源 · 直接可用 · 一分钟内更新");
            _doorA.Badge = L.T("一源 · 无需钥匙");
            _doorA.Accent = Color.FromArgb(226, 74, 130);
            _doorA.Click += delegate(object s, EventArgs e) { CurtainSwitch(delegate { OpenDoor(false); }); };
            Controls.Add(_doorA);

            _doorB = new GateDoor();
            _doorB.Title = L.T("二源通道");
            _doorB.Sub = L.T("星环委托所 · 需要钥匙卡 · 极简包需自备本体");
            _doorB.Badge = SecondGate.State.HasKey ? L.T("二源 · 已持卡") : L.T("二源 · 暂无钥匙卡");
            _doorB.Accent = Color.FromArgb(64, 196, 214);
            if (!SecondGate.State.HasKey) _doorB.Locked = true;
            _doorB.Click += delegate(object s, EventArgs e) { CurtainSwitch(delegate { OpenDoor(true); }); };
            Controls.Add(_doorB);

            // 二源通道内的二级界面：定制铺（旧入口；现在入口挪进星环委托所大厅，这里隐藏）
            _btnShop = MkBtn(L.T("进入定制铺 ›"), 150, 30, Color.FromArgb(120, 84, 40));
            _btnShop.Click += delegate(object s, EventArgs e) { OpenShop(); };
            _btnShop.Visible = false;
            Controls.Add(_btnShop);
            _btnShop.BringToFront();

            // 钥匙卡
            _cardBox = new Panel();
            _cardBox.BackColor = Color.FromArgb(8, 13, 26);
            _cardBox.Paint += delegate(object s, PaintEventArgs e)
            {
                e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
                if (_cardArt != null)
                {
                    e.Graphics.InterpolationMode = InterpolationMode.HighQualityBicubic;
                    e.Graphics.DrawImage(_cardArt, new Rectangle(0, 0, _cardBox.Width, _cardBox.Height));
                }
                using (Pen p = new Pen(Color.FromArgb(90, SecondGate.State.IsPermanent ? Color.FromArgb(255, 214, 130) : Color.FromArgb(120, 200, 230)), 1.2f))
                    e.Graphics.DrawRectangle(p, 0, 0, _cardBox.Width - 1, _cardBox.Height - 1);
            };
            Controls.Add(_cardBox);

            _lbCardName = new Label();
            _lbCardName.Font = Fonts.B(10.5f);
            _lbCardName.ForeColor = Color.White;
            Controls.Add(_lbCardName);

            _lbCardUses = new Label();
            _lbCardUses.Font = Fonts.F(9f);
            _lbCardUses.ForeColor = Pal.TextSub;
            Controls.Add(_lbCardUses);

            _btnActivate = MkBtn(L.T("激活钥匙卡…"), 118, 30, Color.FromArgb(60, 66, 90));
            _btnActivate.Click += delegate(object s, EventArgs e) { Activate(); };
            Controls.Add(_btnActivate);

            _btnBuy = MkBtn(L.T("获取正式钥匙卡"), 136, 30, Color.FromArgb(226, 74, 130));
            _btnBuy.Click += delegate(object s, EventArgs e) { OpenUrl(SecondGate.PurchaseUrl); };
            Controls.Add(_btnBuy);

            // 签到
            _lbCheckTitle = new Label();
            _lbCheckTitle.Text = L.T("二源签到表");
            _lbCheckTitle.Font = Fonts.B(10.5f);
            _lbCheckTitle.ForeColor = Color.White;
            Controls.Add(_lbCheckTitle);

            _lbCheckNote = new Label();
            _lbCheckNote.Font = Fonts.F(9f);
            _lbCheckNote.ForeColor = Pal.TextSub;
            Controls.Add(_lbCheckNote);

            _btnCheckIn = MkBtn(L.T("今日签到"), 112, 32, Color.FromArgb(40, 164, 122));
            _btnCheckIn.Click += delegate(object s, EventArgs e) { DoCheckIn(); };
            Controls.Add(_btnCheckIn);

            // 在线活动
            _lbActTitle = new Label();
            _lbActTitle.Text = L.T("在线活动");
            _lbActTitle.Font = Fonts.B(10.5f);
            _lbActTitle.ForeColor = Color.White;
            Controls.Add(_lbActTitle);

            _actBanner = new ActivityBanner();
            Controls.Add(_actBanner);

            _btnActRefresh = MkBtn(L.T("刷新活动"), 100, 26, Color.FromArgb(52, 58, 80));
            _btnActRefresh.Click += delegate(object s, EventArgs e) { LoadActivity(); };
            Controls.Add(_btnActRefresh);

            _lbStatus = new Label();
            _lbStatus.Font = Fonts.B(9f);
            _lbStatus.ForeColor = Color.FromArgb(252, 253, 255);
            _lbStatus.AutoEllipsis = true;
            Controls.Add(_lbStatus);

            _btnBack = MkBtn(L.T("‹ 返回"), 104, 28, Color.FromArgb(52, 58, 80));
            _btnBack.Visible = false;
            _btnBack.Click += delegate(object s, EventArgs e) { BackStep(); };
            Controls.Add(_btnBack);

            Resize += delegate(object s, EventArgs e) { LayoutAll(); };
            Shown += delegate(object s, EventArgs e)
            {
                LayoutAll();
                RefreshCard();
                LoadActivity();
                // 调试用：直接落到定制铺（ZOGOS_SHOP=1）/ 冒险者工会（ZOGOS_SECOND=1）/ 菜单（ZOGOS_GUILD=menu）
                if (Environment.GetEnvironmentVariable("ZOGOS_SHOP") == "1") OpenShop();
                else if (Environment.GetEnvironmentVariable("ZOGOS_GUILD") == "menu") { OpenDoor(true); OpenMenu(); }
                else if (Environment.GetEnvironmentVariable("ZOGOS_SECOND") == "1") OpenDoor(true);
            };

            _anim = new Timer();
            _anim.Interval = 16;
            _anim.Tick += delegate(object s, EventArgs e)
            {
                _fade += 0.05f;
                if (_fade >= 1f) { _fade = 1f; _anim.Stop(); }
                _doorA.Glow = _fade * 0.35f;
                _doorB.Glow = _fade * 0.35f;
                _doorA.Invalidate(); _doorB.Invalidate();
            };
            _anim.Start();
        }

        private ZButton MkBtn(string text, int w, int h, Color back)
        {
            ZButton b = new ZButton();
            b.Text = text;
            b.SetFont(Fonts.B(9f));
            b.BackNormal = back;
            b.BackHover = Lighten(back, 0.12f);
            b.BackDown = Lighten(back, -0.12f);
            b.TextColor = Color.White;
            b.BorderColor = back;
            b.Size = new Size(w, h);
            return b;
        }

        private static Color Lighten(Color c, float t)
        {
            int f = (int)(255 * t);
            return Color.FromArgb(
                Math.Max(0, Math.Min(255, c.R + f)),
                Math.Max(0, Math.Min(255, c.G + f)),
                Math.Max(0, Math.Min(255, c.B + f)));
        }

        private void LayoutAll()
        {
            int w = ClientSize.Width, h = ClientSize.Height;
            _lbTitle.Bounds = new Rectangle(26, 14, 460, 30);
            _lbHint.Bounds = new Rectangle(26, 44, w - 52, 22);

            int gap = 22;
            int dw = (w - 52 - gap) / 2;
            int dh = Math.Max(180, Math.Min(230, (h - 420) / 2 + 60));
            _doorA.Bounds = new Rectangle(26, 76, dw, dh);
            _doorB.Bounds = new Rectangle(26 + dw + gap, 76, dw, dh);
            _btnShop.Bounds = new Rectangle(_doorB.Left + dw / 2 - 75, _doorB.Bottom - 44, 150, 30);

            int cy = 76 + dh + 18;
            int ch = Math.Max(120, Math.Min(160, h - cy - 220));
            int cw = (int)(ch * 1.587f);
            _cardBox.Bounds = new Rectangle(26, cy, cw, ch);
            _lbCardName.Bounds = new Rectangle(cw + 44, cy + 6, w - cw - 90, 24);
            _lbCardUses.Bounds = new Rectangle(cw + 44, cy + 32, w - cw - 90, 22);
            _btnActivate.Bounds = new Rectangle(cw + 44, cy + 62, 118, 30);
            _btnBuy.Bounds = new Rectangle(cw + 170, cy + 62, 136, 30);

            int rx = cw + 44;
            _lbCheckTitle.Bounds = new Rectangle(rx, cy + 104, 260, 24);
            _lbCheckNote.Bounds = new Rectangle(rx, cy + 128, w - rx - 30, 22);
            _btnCheckIn.Bounds = new Rectangle(w - 26 - 112, cy + 100, 112, 32);
            // 签到格子在 Paint 里画，不占控件

            int ay = cy + ch + 14;
            _lbActTitle.Bounds = new Rectangle(26, ay, 200, 24);
            _btnActRefresh.Bounds = new Rectangle(w - 26 - 100, ay - 2, 100, 26);
            _actBanner.Bounds = new Rectangle(26, ay + 26, w - 52, Math.Max(90, h - ay - 78));
            _lbStatus.Bounds = new Rectangle(26, h - 34, w - 52, 22);
            _btnBack.Bounds = new Rectangle(w - 130, h - 40, 104, 28);

            bool lobby = _feed == null && _shop == null && _guild == null && _menu == null;
            _lbTitle.Visible = !Embedded || lobby;
            _lbHint.Visible = _lbTitle.Visible;
            _doorA.Visible = lobby;
            _doorB.Visible = lobby;
            _btnShop.Visible = false;
            _btnBack.Visible = !lobby;
        }

        private void RefreshCard()
        {
            _lbCardName.Text = SecondGate.CardLabel();
            _lbCardUses.Text = SecondGate.UsesLabel() + L.T("　·　积分 ") + SecondGate.State.Points
                + L.T("　·　连续签到 ") + SecondGate.Streak() + L.T(" 天");
            _lbCheckNote.Text = SecondGate.CheckedToday()
                ? (L.T("今天已签到。再签 ") + SecondGate.DaysToNextReward() + L.T(" 天可再领一张仿制钥匙卡。"))
                : (L.T("每天签到 +10 积分；满 ") + SecondGate.DaysPerReward + L.T(" 天送一张仿制钥匙卡（+") + SecondGate.InitialUses + L.T(" 耐久）。"));
            if (_btnCheckIn != null) _btnCheckIn.Text = SecondGate.CheckedToday() ? L.T("已签到") : L.T("今日签到");
            _doorB.Badge = SecondGate.State.HasKey ? L.T("二源 · 已持卡") : L.T("二源 · 暂无钥匙卡");
            _doorB.Locked = !SecondGate.State.HasKey;
            _doorB.Invalidate();
            if (_cardBox != null) _cardBox.Invalidate();
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            base.OnPaint(e);
            // 签到表：7 个格子画在下半区，避免额外控件
            if (_lbCheckTitle == null || _feed != null || _guild != null || _menu != null) return;
            int rx = _lbCheckTitle.Left;
            int y = _lbCheckTitle.Top + 50;
            bool[] days = SecondGate.Last7();
            int cell = 34, gap = 8;
            for (int i = 0; i < 7; i++)
            {
                Rectangle r = new Rectangle(rx + i * (cell + gap), y, cell, cell);
                bool on = days[i];
                bool today = (i == 6);
                using (SolidBrush b = new SolidBrush(on ? Color.FromArgb(40, 164, 122) : Color.FromArgb(18, 24, 38)))
                    e.Graphics.FillRectangle(b, r);
                using (Pen p = new Pen(today ? Color.FromArgb(226, 74, 130) : Color.FromArgb(56, 66, 88), today ? 1.6f : 1f))
                    e.Graphics.DrawRectangle(p, r);
                using (Font f = Fonts.F(8f))
                using (StringFormat sf = new StringFormat())
                {
                    sf.Alignment = StringAlignment.Center;
                    sf.LineAlignment = StringAlignment.Center;
                    e.Graphics.DrawString(on ? "✓" : (i + 1).ToString(), f,
                        new SolidBrush(on ? Color.White : Color.FromArgb(140, 156, 180)), r, sf);
                }
            }
        }

        private void DoCheckIn()
        {
            CheckInResult r = SecondGate.CheckIn();
            if (r.AlreadyToday)
            {
                _lbStatus.Text = L.T("今天已经签过了。");
                RefreshCard();
                return;
            }
            _lbStatus.Text = r.GotCard
                ? (L.T("签到成功，连签 ") + r.Streak + L.T(" 天。满 ") + SecondGate.DaysPerReward + L.T(" 天奖励已到账：+1 张仿制钥匙卡。"))
                : (L.T("签到成功，连签 ") + r.Streak + L.T(" 天，积分 +10。再签 ") + SecondGate.DaysToNextReward() + L.T(" 天可领卡。"));
            RefreshCard();
            Invalidate();
        }

        private void Activate()
        {
            using (GateActivateForm f = new GateActivateForm())
            {
                if (f.ShowDialog(this) != DialogResult.OK) return;
                string msg;
                bool ok = SecondGate.Redeem(f.Code, out msg);
                MessageBox.Show(this, msg, L.T("激活钥匙卡"), MessageBoxButtons.OK,
                    ok ? MessageBoxIcon.Information : MessageBoxIcon.Warning);
                if (ok) { RefreshCard(); _lbStatus.Text = msg; }
            }
        }

        private bool _actLoading;

        /// <summary>拉在线活动：放后台线程，别把 UI 线程卡在 15 秒的网络超时上。</summary>
        private void LoadActivity()
        {
            if (_actLoading) return;
            _actLoading = true;
            try { _actBanner.SetLoading(); } catch { }
            System.Threading.ThreadPool.QueueUserWorkItem(delegate
            {
                string err = null;
                List<ActivityItem> list = null;
                try { list = SecondGate.FetchActivityItems(_st, out err); }
                catch (Exception ex) { err = ex.Message; }
                try
                {
                    if (!IsDisposed && IsHandleCreated)
                        BeginInvoke((MethodInvoker)delegate { _actLoading = false; ShowActivity(list, err); });
                    else _actLoading = false;
                }
                catch { _actLoading = false; }
            });
        }

        private void ShowActivity(List<ActivityItem> list, string err)
        {
            if (IsDisposed) return;
            if (list == null || list.Count == 0)
            {
                _actBanner.SetError(L.T("活动暂时拉不到：") + (err == null ? L.T("无内容") : err));
                return;
            }
            _actBanner.SetItems(list);
        }

        // ── 子界面切换的「抬帘」过渡 ────────────────────────────
        private ViewCurtain _curtain;

        private void EnsureCurtain()
        {
            if (_curtain != null && !_curtain.IsDisposed) return;
            _curtain = new ViewCurtain();
            _curtain.Dock = DockStyle.Fill;
            _curtain.Visible = false;
            Controls.Add(_curtain);
        }

        /// <summary>旧界面截屏（屏幕抓取，最稳；抓不到退 DrawToBitmap）。</summary>
        private Bitmap SnapshotSelf()
        {
            try
            {
                int w = ClientSize.Width, h = ClientSize.Height;
                if (w <= 0 || h <= 0) return null;
                Bitmap b = new Bitmap(w, h, System.Drawing.Imaging.PixelFormat.Format32bppPArgb);
                using (Graphics g = Graphics.FromImage(b))
                {
                    Point sp = PointToScreen(Point.Empty);
                    g.CopyFromScreen(sp, Point.Empty, new Size(w, h));
                }
                return b;
            }
            catch
            {
                try
                {
                    Bitmap b2 = new Bitmap(Math.Max(1, Width), Math.Max(1, Height));
                    DrawToBitmap(b2, new Rectangle(0, 0, Width, Height));
                    return b2;
                }
                catch { return null; }
            }
        }

        /// <summary>切换子界面：先把当前画面截下来做「抬帘淡出」，底下换好新界面再盖上幕布播动画。</summary>
        private void CurtainSwitch(Action act)
        {
            if (act == null) return;
            try
            {
                if (IsDisposed || !IsHandleCreated || !Visible) { act(); return; }
                EnsureCurtain();
                if (_curtain.Busy) return;                 // 正在放过渡：忽略连点
                Bitmap snap = SnapshotSelf();
                act();
                if (snap != null && _curtain != null && !_curtain.IsDisposed)
                {
                    _curtain.Play(snap, delegate
                    {
                        try { _btnBack.BringToFront(); } catch { }
                    });
                    _curtain.BringToFront();
                }
            }
            catch { try { act(); } catch { } }
        }

        private void OpenDoor(bool second)
        {
            if (second)
            {
                if (!SecondGate.State.HasKey)
                {
                    _lbStatus.Text = L.T("还没有钥匙卡。签到满 7 天可领仿制卡，或用正式卡激活。");
                    return;
                }
                OpenGuild();
                return;
            }
            try
            {
                _feed = new PackFeedForm(_st, _ctx);
                _feed.Embedded = true;
                _feed.SecondMode = false;
                _feed.TopLevel = false;
                _feed.FormBorderStyle = FormBorderStyle.None;
                _feed.Dock = DockStyle.Fill;
                // 极简包下完：关掉资源页，回主窗走安装流程（主窗负责进度与落盘）
                _feed.ZipReady += delegate(object s2, EventArgs e2)
                {
                    string zip = _feed == null ? "" : _feed.ReadyZipPath;
                    if (string.IsNullOrEmpty(zip)) return;
                    try { CloseFeed(); } catch { }
                    if (MiniPackZipRequested != null) MiniPackZipRequested(zip);
                };
                Controls.Add(_feed);
                _feed.Show();
                _feed.BringToFront();
                _btnBack.BringToFront();
                _btnBack.Text = L.T("‹ 返回门厅");
                LayoutAll();
            }
            catch (Exception ex)
            {
                Log.Error(L.T("打开资源页失败：") + ex.Message);
                MessageBox.Show(this, L.T("打不开：") + ex.Message, L.T("资源获取"), MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
        }

        /// <summary>二源通道 → 星环委托所大厅。</summary>
        private void OpenGuild()
        {
            try
            {
                _guild = new GuildForm(_st, _ctx);
                _guild.TopLevel = false;
                _guild.FormBorderStyle = FormBorderStyle.None;
                _guild.Dock = DockStyle.Fill;
                _guild.MenuRequested += delegate { CurtainSwitch(delegate { OpenMenu(); }); };
                _guild.ShopRequested += delegate { CurtainSwitch(delegate { OpenShop(); }); };
                Controls.Add(_guild);
                _guild.Show();
                _guild.BringToFront();
                _btnBack.BringToFront();
                _btnBack.Text = L.T("‹ 返回门厅");
                LayoutAll();
            }
            catch (Exception ex)
            {
                Log.Error(L.T("打开星环委托所失败：") + ex.Message);
                MessageBox.Show(this, L.T("打不开星环委托所：") + ex.Message, L.T("二源通道"), MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
        }

        /// <summary>星环委托所 → 整合包菜单（RPG 菜单风格的列表）。</summary>
        private void OpenMenu()
        {
            if (_guild == null) return;
            if (_detail != null) { try { _detail.Dispose(); } catch { } _detail = null; }
            try
            {
                _menu = new GuildMenuForm(_st, _ctx);
                _menu.TopLevel = false;
                _menu.FormBorderStyle = FormBorderStyle.None;
                _menu.Dock = DockStyle.Fill;
                _menu.ZipReady += delegate(object s2, EventArgs e2)
                {
                    string zip = _menu == null ? "" : _menu.ReadyZipPath;
                    if (string.IsNullOrEmpty(zip)) return;
                    try { CloseFeed(); } catch { }
                    if (MiniPackZipRequested != null) MiniPackZipRequested(zip);
                };
                _menu.CountChanged += delegate(int n2) { if (_guild != null && !_guild.IsDisposed) _guild.SetCount(n2); };
                _menu.DetailRequested += delegate(PackItem item, Image cover) { CurtainSwitch(delegate { OpenDetail(item, cover); }); };
                Controls.Add(_menu);
                _menu.Show();
                _menu.BringToFront();
                _btnBack.BringToFront();
                _btnBack.Text = _guild != null ? L.T("‹ 返回委托所") : L.T("‹ 返回门厅");
                LayoutAll();
            }
            catch (Exception ex)
            {
                Log.Error(L.T("打开整合包菜单失败：") + ex.Message);
                MessageBox.Show(this, L.T("打不开整合包菜单：") + ex.Message, L.T("二源通道"), MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
        }

        private void CloseMenu()
        {
            if (_detail != null) { try { _detail.Dispose(); } catch { } _detail = null; }
            if (_menu != null)
            {
                try { _menu.Dispose(); } catch { }
                _menu = null;
            }
            LayoutAll();
            if (_guild != null && !_guild.IsDisposed)
            {
                _guild.Visible = true;
                _guild.BringToFront();
            }
            _btnBack.Text = _guild != null ? L.T("‹ 返回委托所") : L.T("‹ 返回门厅");
            _btnBack.BringToFront();
        }

        // 星环委托所 → 菜品详情页（专属菜单界面：完整简介 + 点单）
        private void OpenDetail(PackItem item, Image cover)
        {
            if (_menu == null) return;
            try
            {
                if (_detail != null) { try { _detail.Dispose(); } catch { } _detail = null; }
                _detail = new GuildDetailForm(item, cover);
                _detail.TopLevel = false;
                _detail.FormBorderStyle = FormBorderStyle.None;
                _detail.Dock = DockStyle.Fill;
                _detail.BackRequested += delegate { CurtainSwitch(delegate { CloseDetail(); }); };
                _detail.OrderRequested += delegate(PackItem it2)
                {
                    // 确认弹窗和下载都交给菜单窗体走原流程（弹在详情页上面）
                    if (_menu != null) _menu.OrderItem(it2);
                };
                Controls.Add(_detail);
                _detail.Show();
                _detail.BringToFront();
                _btnBack.BringToFront();
                _btnBack.Text = L.T("‹ 返回菜单");
                LayoutAll();
            }
            catch (Exception ex)
            {
                Log.Error(L.T("打开菜品详情失败：") + ex.Message);
                MessageBox.Show(this, L.T("打不开菜品详情：") + ex.Message, L.T("二源通道"), MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
        }

        private void CloseDetail()
        {
            if (_detail != null) { try { _detail.Dispose(); } catch { } _detail = null; }
            LayoutAll();
            if (_menu != null && !_menu.IsDisposed)
            {
                _menu.Visible = true;
                _menu.BringToFront();
            }
            _btnBack.Text = _guild != null ? L.T("‹ 返回委托所") : L.T("‹ 返回门厅");
            _btnBack.BringToFront();
        }

        private void CloseGuild()
        {
            if (_detail != null) { try { _detail.Dispose(); } catch { } _detail = null; }
            if (_menu != null) { try { _menu.Dispose(); } catch { } _menu = null; }
            if (_guild != null)
            {
                try { _guild.Dispose(); } catch { }
                _guild = null;
            }
            LayoutAll();
            RefreshCard();
            Invalidate();
        }

        /// <summary>返回键：按层级退回（菜单 → 工会大厅；定制窗口 → 工会大厅；工会大厅 → 门厅）。</summary>
        private void BackStep()
        {
            CurtainSwitch(delegate { BackStepCore(); });
        }

        private void BackStepCore()
        {
            if (_detail != null) { CloseDetail(); return; }
            if (_menu != null) { CloseMenu(); return; }
            if (_shop != null) { CloseShop(); return; }
            if (_guild != null) { CloseGuild(); return; }
            CloseFeed();
        }

        private void CloseFeed()
        {
            if (_detail != null) { try { _detail.Dispose(); } catch { } _detail = null; }
            if (_menu != null) { try { _menu.Dispose(); } catch { } _menu = null; }
            if (_shop != null)
            {
                try { _shop.Dispose(); } catch { }
                _shop = null;
            }
            if (_guild != null)
            {
                try { _guild.Dispose(); } catch { }
                _guild = null;
            }
            if (_feed != null)
            {
                try { _feed.Dispose(); } catch { }
                _feed = null;
            }
            LayoutAll();
            RefreshCard();
            Invalidate();
        }

        private void CloseShop()
        {
            if (_detail != null) { try { _detail.Dispose(); } catch { } _detail = null; }
            if (_shop != null)
            {
                try { _shop.Dispose(); } catch { }
                _shop = null;
            }
            LayoutAll();
            if (_guild != null && !_guild.IsDisposed)
            {
                _guild.Visible = true;
                _guild.BringToFront();
                _btnBack.Text = L.T("‹ 返回门厅");
            }
            _btnBack.BringToFront();
        }

        private void OpenShop()
        {
            try
            {
                _shop = new CustomOrderForm(_st, _ctx);
                _shop.Embedded = true;
                _shop.TopLevel = false;
                _shop.FormBorderStyle = FormBorderStyle.None;
                _shop.Dock = DockStyle.Fill;
                Controls.Add(_shop);
                _shop.Show();
                _shop.BringToFront();
                _btnBack.BringToFront();
                _btnBack.Text = _guild != null ? L.T("‹ 返回委托所") : L.T("‹ 返回门厅");
                LayoutAll();
            }
            catch (Exception ex)
            {
                Log.Error(L.T("打开定制铺失败：") + ex.Message);
                MessageBox.Show(this, L.T("打不开定制铺：") + ex.Message, L.T("整合包定制服务"), MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
        }

        private void OpenUrl(string url)
        {
            try { System.Diagnostics.Process.Start(url); }
            catch (Exception ex) { _lbStatus.Text = L.T("打不开链接：") + ex.Message; }
        }
    }


    /// <summary>切换子界面时的「抬帘」过渡：旧画面快照向上滑走 + 淡出，露出下面的新界面（约 320ms，期间挡住点击）。</summary>
    public class ViewCurtain : Control
    {
        private Bitmap _snap;
        private float _t;
        private Timer _tm;
        private Action _done;

        public ViewCurtain()
        {
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint
                | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
            BackColor = Color.FromArgb(8, 6, 5);
            Visible = false;
        }

        public bool Busy { get { return Visible; } }

        public void Play(Bitmap snap, Action done)
        {
            if (_snap != null) { try { _snap.Dispose(); } catch { } }
            _snap = snap;
            _t = 0f;
            _done = done;
            Visible = true;
            if (_tm == null)
            {
                _tm = new Timer();
                _tm.Interval = 15;
                _tm.Tick += delegate(object s, EventArgs e)
                {
                    _t += 15f / 320f;
                    if (_t >= 1f)
                    {
                        _t = 1f;
                        try { _tm.Stop(); } catch { }
                        Visible = false;
                        Action d = _done; _done = null;
                        if (d != null) { try { d(); } catch { } }
                    }
                    Invalidate();
                };
            }
            try { _tm.Start(); } catch { }
            Invalidate();
        }

        protected override void OnPaintBackground(PaintEventArgs e) { }

        protected override void OnPaint(PaintEventArgs e)
        {
            try
            {
                Graphics g = e.Graphics;
                Rectangle r = ClientRectangle;
                if (r.Width <= 4 || r.Height <= 4) return;
                if (_snap == null) return;
                float e2 = 1f - (1f - _t) * (1f - _t);      // easeOutQuad
                float e3 = e2 * e2;
                int off = -(int)(r.Height * 0.16f * e2);    // 整幕往上滑
                int alpha = (int)(255 * (1f - e3));          // 越滑越淡
                if (alpha < 0) alpha = 0;
                using (SolidBrush bg = new SolidBrush(Color.FromArgb(Math.Max(0, alpha), 8, 6, 5)))
                    g.FillRectangle(bg, r);
                if (alpha > 6)
                {
                    using (ImageAttributes ia = new ImageAttributes())
                    {
                        ColorMatrix cm = new ColorMatrix();
                        cm.Matrix33 = Math.Max(0f, Math.Min(1f, alpha / 255f));
                        ia.SetColorMatrix(cm);
                        g.InterpolationMode = InterpolationMode.Low;
                        g.DrawImage(_snap, new Rectangle(0, off, r.Width, r.Height), 0, 0, _snap.Width, _snap.Height, GraphicsUnit.Pixel, ia);
                    }
                }
            }
            catch { }
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing)
            {
                try { if (_tm != null) { _tm.Stop(); _tm.Dispose(); _tm = null; } } catch { }
                try { if (_snap != null) { _snap.Dispose(); _snap = null; } } catch { }
            }
            base.Dispose(disposing);
        }
    }

    /// <summary>激活码输入窗：不写入任何日志，输完即弃。</summary>
    public class GateActivateForm : Form
    {
        public string Code = "";
        private TextBox _txt;

        public GateActivateForm()
        {
            Text = L.T("激活钥匙卡");
            FormBorderStyle = FormBorderStyle.FixedDialog;
            StartPosition = FormStartPosition.CenterParent;
            MaximizeBox = false;
            MinimizeBox = false;
            ClientSize = new Size(420, 190);
            BackColor = Color.FromArgb(8, 13, 26);
            Font = Fonts.F(9f);

            Label lb = new Label();
            lb.Text = L.T("输入钥匙卡激活码，输入后立即生效，不联网。");
            lb.ForeColor = Color.FromArgb(190, 205, 225);
            lb.Bounds = new Rectangle(20, 16, 380, 40);
            Controls.Add(lb);

            _txt = new TextBox();
            _txt.Bounds = new Rectangle(20, 62, 380, 26);
            _txt.BackColor = Color.FromArgb(4, 7, 16);
            _txt.ForeColor = Color.White;
            _txt.BorderStyle = BorderStyle.FixedSingle;
            _txt.Font = Fonts.F(10f);
            Controls.Add(_txt);

            ZButton ok = Make(L.T("激活"), Color.FromArgb(226, 74, 130));
            ok.Bounds = new Rectangle(20, 110, 180, 34);
            ok.Click += delegate(object s, EventArgs e) { Code = _txt.Text; DialogResult = DialogResult.OK; Close(); };
            Controls.Add(ok);

            ZButton cancel = Make(L.T("取消"), Color.FromArgb(52, 58, 80));
            cancel.Bounds = new Rectangle(220, 110, 180, 34);
            cancel.Click += delegate(object s, EventArgs e) { DialogResult = DialogResult.Cancel; Close(); };
            Controls.Add(cancel);

            Shown += delegate(object s, EventArgs e) { _txt.Focus(); };
        }

        private ZButton Make(string text, Color back)
        {
            ZButton b = new ZButton();
            b.Text = text;
            b.SetFont(Fonts.B(9.5f));
            b.BackNormal = back;
            b.BackHover = back;
            b.BackDown = back;
            b.TextColor = Color.White;
            b.BorderColor = back;
            return b;
        }
    }
}
