using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Drawing.Text;
using System.IO;
using System.Net;
using System.Threading;
using System.Windows.Forms;

namespace Zogos
{
    // =====================================================================
    //  在线活动数据（发布台「活动管理」维护 → activity.json）
    // =====================================================================
    // =====================================================================
    //  在线活动滚动条（滚动浮窗广告）
    //  —— 上面一行：横向滚动的活动小卡片（跑马灯），鼠标指到哪条就暂停并切到哪条
    //  —— 下面：浮窗卡片，展示当前活动的大图、完整文案和超链接按钮（点整张卡就打开链接）
    //  —— 没有鼠标悬停时每 4 秒自动轮换一条
    // =====================================================================
    public class ActivityBanner : Control
    {
        private List<ActivityItem> _items = new List<ActivityItem>();
        private string _msg = "";
        private bool _loading;

        private readonly Dictionary<string, Image> _imgs = new Dictionary<string, Image>();
        private readonly Dictionary<string, int> _imgTries = new Dictionary<string, int>();
        private readonly object _imgLock = new object();

        private int _spot;
        private float _spotT = 1f;         // 浮窗切换动画 0..1
        private float _scrollX;            // 跑马灯偏移
        private float _totalW;
        private readonly List<Rectangle> _chipRects = new List<Rectangle>();
        private bool _hover;
        private int _hoverChip = -1;
        private int _lastTick;
        private int _spotSince;
        private System.Windows.Forms.Timer _tm;

        private static readonly Color C_Bg = Color.FromArgb(10, 16, 30);
        private static readonly Color C_Line = Color.FromArgb(66, 96, 140);
        private static readonly Color C_Accent = Color.FromArgb(110, 178, 255);
        private static readonly Color C_Text = Color.FromArgb(226, 236, 250);
        private static readonly Color C_Sub = Color.FromArgb(158, 178, 206);

        private static readonly Font FChip = Fonts.B(9.2f);
        private static readonly Font FTitle = Fonts.B(11.5f);
        private static readonly Font FBody = Fonts.F(9.4f);
        private static readonly Font FLink = Fonts.B(9.2f);
        private static readonly Font FMsg = Fonts.F(9f);

        public ActivityBanner()
        {
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint
                | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true);
            BackColor = Color.FromArgb(8, 12, 24);
        }

        protected override void OnHandleCreated(EventArgs e)
        {
            base.OnHandleCreated(e);
            if (_tm == null)
            {
                _tm = new System.Windows.Forms.Timer();
                _tm.Interval = 33;
                _tm.Tick += delegate { OnTick(); };
            }
            _tm.Start();
            _lastTick = Environment.TickCount;
        }

        protected override void OnHandleDestroyed(EventArgs e)
        {
            try { if (_tm != null) _tm.Stop(); } catch { }
            base.OnHandleDestroyed(e);
        }

        // ── 对外 ─────────────────────────────────────────────
        public void SetLoading()
        {
            _loading = true;
            _msg = "";
            Invalidate();
        }

        public void SetError(string msg)
        {
            _loading = false;
            _items = new List<ActivityItem>();
            _msg = msg == null ? "" : msg;
            _scrollX = 0;
            _spot = 0;
            _spotT = 1f;
            Invalidate();
        }

        public void SetItems(List<ActivityItem> items)
        {
            _loading = false;
            _msg = "";
            _items = items == null ? new List<ActivityItem>() : items;
            _spot = 0;
            _spotT = 1f;
            _scrollX = 0;
            _spotSince = Environment.TickCount;
            _totalW = -1f;
            if (_items.Count == 0) _msg = L.T("最近还没有新活动，有上新会第一时间滚出来。");
            // 先把配图都拉下来（后台线程，不卡界面）
            for (int i = 0; i < _items.Count; i++) EnsureImage(_items[i].Image);
            Invalidate();
        }

        // ── 配图下载 ─────────────────────────────────────────
        private void EnsureImage(string url)
        {
            if (string.IsNullOrEmpty(url)) return;
            lock (_imgLock)
            {
                if (_imgs.ContainsKey(url)) return;
                int n;
                if (_imgTries.TryGetValue(url, out n) && n >= 3) return;
                _imgTries[url] = (n + 1);
            }
            ThreadPool.QueueUserWorkItem(delegate
            {
                try
                {
                    byte[] raw = HttpGetBytes(url, 12000);
                    if (raw == null || raw.Length == 0) return;
                    using (MemoryStream ms = new MemoryStream(raw))
                    using (Image tmp = Image.FromStream(ms))
                    {
                        Bitmap b = new Bitmap(tmp);
                        lock (_imgLock) { _imgs[url] = b; }
                    }
                    try
                    {
                        if (IsHandleCreated && !IsDisposed)
                            BeginInvoke((MethodInvoker)delegate { Invalidate(); });
                    }
                    catch { }
                }
                catch { }
            });
        }

        internal static byte[] HttpGetBytes(string url, int timeoutMs)
        {
            try
            {
                try { ServicePointManager.SecurityProtocol |= SecurityProtocolType.Tls12; } catch { }
                HttpWebRequest req = (HttpWebRequest)WebRequest.Create(url);
                req.Method = "GET";
                req.Timeout = timeoutMs;
                req.ReadWriteTimeout = timeoutMs;
                req.UserAgent = "Mozilla/5.0 ZOGOS-Launcher/" + Log.Version;
                using (HttpWebResponse resp = (HttpWebResponse)req.GetResponse())
                using (Stream s = resp.GetResponseStream())
                using (MemoryStream ms = new MemoryStream())
                {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = s.Read(buf, 0, buf.Length)) > 0) { ms.Write(buf, 0, n); if (ms.Length > 24 * 1024 * 1024) break; }
                    return ms.ToArray();
                }
            }
            catch { return null; }
        }

        private Image ImageOf(string url)
        {
            if (string.IsNullOrEmpty(url)) return null;
            lock (_imgLock)
            {
                Image im;
                return _imgs.TryGetValue(url, out im) ? im : null;
            }
        }

        // ── 计时 ─────────────────────────────────────────────
        private void OnTick()
        {
            int now = Environment.TickCount;
            int dt = now - _lastTick;
            _lastTick = now;
            if (dt < 0 || dt > 500) dt = 33;
            if (!Visible || IsDisposed || !IsHandleCreated) return;
            bool dirty = false;

            if (_items.Count > 0)
            {
                // 跑马灯：悬停暂停
                if (!_hover)
                {
                    float sp = 0.75f;      // 约 23 px/秒
                    _scrollX -= sp * dt / 33f;
                    if (_totalW > 0 && _scrollX < -_totalW) _scrollX += _totalW;
                    dirty = true;
                }
                // 浮窗轮换
                if (_spotT < 1f) { _spotT += dt / 260f; if (_spotT > 1f) _spotT = 1f; dirty = true; }
                if (!_hover && now - _spotSince > 4200 && _items.Count > 1)
                {
                    _spot = (_spot + 1) % _items.Count;
                    _spotT = 0f;
                    _spotSince = now;
                    dirty = true;
                }
            }
            if (dirty) Invalidate();
        }

        // ── 鼠标 ─────────────────────────────────────────────
        protected override void OnMouseMove(MouseEventArgs e)
        {
            base.OnMouseMove(e);
            _hover = true;
            int hit = -1;
            for (int i = 0; i < _chipRects.Count && i < _items.Count; i++)
                if (_chipRects[i].Contains(e.Location)) { hit = i; break; }
            if (hit >= 0)
            {
                Cursor = (hit < _items.Count && !string.IsNullOrEmpty(_items[hit].Link)) ? Cursors.Hand : Cursors.Default;
                if (hit != _hoverChip)
                {
                    _hoverChip = hit;
                    if (hit != _spot) { _spot = hit; _spotT = 0f; _spotSince = Environment.TickCount; }
                    Invalidate();
                }
            }
            else
            {
                _hoverChip = -1;
                Cursor = (_items.Count > 0 && _spot < _items.Count && !string.IsNullOrEmpty(_items[_spot].Link)) ? Cursors.Hand : Cursors.Default;
            }
        }

        protected override void OnMouseLeave(EventArgs e)
        {
            base.OnMouseLeave(e);
            _hover = false;
            _hoverChip = -1;
            Cursor = Cursors.Default;
            Invalidate();
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e);
            if (e.Button != MouseButtons.Left) return;
            if (_items.Count == 0 || _spot < 0 || _spot >= _items.Count) return;
            ActivityItem it = _items[_spot];
            if (string.IsNullOrEmpty(it.Link)) return;
            OpenLink(it.Link);
        }

        private void OpenLink(string link)
        {
            try
            {
                string u = link.Trim();
                if (!u.StartsWith("http://", StringComparison.OrdinalIgnoreCase) && !u.StartsWith("https://", StringComparison.OrdinalIgnoreCase)) return;
                System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(u) { UseShellExecute = true });
            }
            catch { }
        }

        // ── 绘制 ─────────────────────────────────────────────
        protected override void OnPaint(PaintEventArgs e)
        {
            try
            {
                Graphics g = e.Graphics;
                int W = ClientSize.Width, H = ClientSize.Height;
                if (W < 60 || H < 40) return;
                g.SmoothingMode = SmoothingMode.AntiAlias;
                g.TextRenderingHint = TextRenderingHint.AntiAliasGridFit;

                Rectangle full = new Rectangle(0, 0, W - 1, H - 1);
                using (GraphicsPath p = Draw.Round(full, 10))
                {
                    using (LinearGradientBrush b = new LinearGradientBrush(new Rectangle(0, 0, Math.Max(2, W), Math.Max(2, H)),
                        C_Bg, Color.FromArgb(6, 10, 20), 90f))
                        g.FillPath(b, p);
                    using (Pen pen = new Pen(Color.FromArgb(160, C_Line), 1.2f))
                        g.DrawPath(pen, p);
                }

                if (_items.Count == 0)
                {
                    string m = _loading ? L.T("正在拉取活动…") : (string.IsNullOrEmpty(_msg) ? L.T("最近还没有新活动。") : _msg);
                    using (StringFormat sf = new StringFormat())
                    {
                        sf.Alignment = StringAlignment.Center; sf.LineAlignment = StringAlignment.Center;
                        using (SolidBrush sb = new SolidBrush(C_Sub))
                            g.DrawString(m, FMsg, sb, new RectangleF(16, 0, W - 32, H - 12), sf);
                    }
                    return;
                }

                PaintTicker(g, W, H);
                PaintSpot(g, W, H);
            }
            catch { }
        }

        private void PaintTicker(Graphics g, int W, int H)
        {
            int chipH = 30;
            int ty = 10;
            // 先量总宽（按当前字体；结果缓存）
            if (_totalW < 0)
            {
                float tw = 0;
                for (int i = 0; i < _items.Count; i++) tw += ChipWidth(g, _items[i]) + 22f;
                _totalW = Math.Max(1f, tw);
            }
            Rectangle strip = new Rectangle(10, ty - 2, W - 20, chipH + 4);
            GraphicsState st = g.Save();
            g.SetClip(strip);
            float x = _scrollX;
            _chipRects.Clear();
            for (int i = 0; i < _items.Count; i++) _chipRects.Add(Rectangle.Empty);
            for (int pass = 0; pass < 2; pass++)
            {
                float cx = x + pass * _totalW;
                for (int i = 0; i < _items.Count; i++)
                {
                    ActivityItem it = _items[i];
                    float cw = ChipWidth(g, it);
                    if (cx > strip.Right + 4) break;
                    if (cx + cw >= strip.Left - 4)
                    {
                        RectangleF cr = new RectangleF(cx, ty, cw, chipH);
                        bool hot = (pass == 0 && i == _hoverChip);
                        using (GraphicsPath p = Draw.Round(Rectangle.Round(cr), chipH / 2))
                        {
                            using (SolidBrush b = new SolidBrush(hot ? Color.FromArgb(84, 30, 54, 92) : Color.FromArgb(46, 22, 36, 66)))
                                g.FillPath(b, p);
                            using (Pen pen = new Pen(hot ? C_Accent : Color.FromArgb(120, C_Line), hot ? 1.5f : 1f))
                                g.DrawPath(pen, p);
                        }
                        float tx = cx + 12;
                        // 小缩略图
                        Image im = ImageOf(it.Image);
                        if (im != null)
                        {
                            Rectangle tr = new Rectangle((int)tx, ty + 4, 22, 22);
                            using (GraphicsPath tp = Draw.Round(tr, 4))
                            {
                                GraphicsState s2 = g.Save();
                                g.SetClip(tp, CombineMode.Intersect);
                                RectCover(g, im, tr);
                                g.Restore(s2);
                            }
                            tx += 28;
                        }
                        using (StringFormat sf = new StringFormat()) { sf.FormatFlags = StringFormatFlags.NoWrap; sf.LineAlignment = StringAlignment.Center; sf.Trimming = StringTrimming.EllipsisCharacter;
                            using (SolidBrush tb = new SolidBrush(hot ? Color.White : C_Text))
                                g.DrawString(TitleOf(it), FChip, tb, new RectangleF(tx, ty, cw - (tx - cx) - 14, chipH), sf);
                        }
                        if (pass == 0 && i < _chipRects.Count) _chipRects[i] = Rectangle.Round(cr);
                    }
                    cx += cw + 22f;
                }
            }
            g.Restore(st);
            // 两端渐变遮罩，让滚动文字淡入淡出
            if (W > 40)
            {
                using (LinearGradientBrush lb = new LinearGradientBrush(new Rectangle(strip.Left, strip.Top, 26, strip.Height),
                    Color.FromArgb(255, C_Bg), Color.FromArgb(0, C_Bg), 0f))
                    g.FillRectangle(lb, strip.Left, strip.Top, 26, strip.Height);
                using (LinearGradientBrush rb = new LinearGradientBrush(new Rectangle(strip.Right - 26, strip.Top, 26, strip.Height),
                    Color.FromArgb(0, C_Bg), Color.FromArgb(255, C_Bg), 0f))
                    g.FillRectangle(rb, strip.Right - 26, strip.Top, 26, strip.Height);
            }
        }

        private static string TitleOf(ActivityItem it)
        {
            if (it == null) return "";
            string t = (it.Title ?? "").Trim();
            if (t.Length == 0) t = (it.Text ?? "").Trim();
            if (t.Length > 22) t = t.Substring(0, 22) + "…";
            return t;
        }

        private float ChipWidth(Graphics g, ActivityItem it)
        {
            float w = g.MeasureString(TitleOf(it), FChip).Width;
            if (ImageOf(it.Image) != null) w += 28;
            return w + 26f;
        }

        private void PaintSpot(Graphics g, int W, int H)
        {
            if (_spot < 0 || _spot >= _items.Count) _spot = 0;
            ActivityItem it = _items[_spot];
            int top = 48;
            int ch = H - top - 10;
            if (ch < 40) return;
            Rectangle card = new Rectangle(10, top, W - 20, ch);
            float t = _spotT < 0f ? 0f : (_spotT > 1f ? 1f : _spotT);
            float ease = 1f - (1f - t) * (1f - t);

            using (GraphicsPath p = Draw.Round(card, 8))
            using (SolidBrush b = new SolidBrush(Color.FromArgb(255, 14, 22, 40)))
                g.FillPath(b, p);
            using (GraphicsPath p = Draw.Round(card, 8))
            using (Pen pen = new Pen(Color.FromArgb(110, 54, 84, 130), 1f))
                g.DrawPath(pen, p);

            GraphicsState st = g.Save();
            g.SetClip(card, CombineMode.Intersect);
            float dx = (1f - ease) * 26f;
            GraphicsState st2 = g.Save();
            g.TranslateTransform(dx, 0);
            int pad = 10;
            int imgW = Math.Min(272, Math.Max(150, (int)(card.Width * 0.24f)));
            Rectangle ir = new Rectangle(card.X + pad, card.Y + pad, imgW, card.Height - pad * 2);
            Image im = ImageOf(it.Image);
            using (GraphicsPath ip = Draw.Round(ir, 8))
            {
                using (LinearGradientBrush ph = new LinearGradientBrush(new Rectangle(Math.Max(1, ir.X), Math.Max(1, ir.Y), Math.Max(2, ir.Width), Math.Max(2, ir.Height)),
                    Color.FromArgb(30, 46, 78), Color.FromArgb(12, 20, 36), 60f))
                    g.FillPath(ph, ip);
                if (im != null)
                {
                    GraphicsState s3 = g.Save();
                    g.SetClip(ip, CombineMode.Intersect);
                    RectCover(g, im, ir);
                    g.Restore(s3);
                }
            }
            using (GraphicsPath ip = Draw.Round(ir, 8))
            using (Pen pen = new Pen(Color.FromArgb(150, C_Line), 1f))
                g.DrawPath(pen, ip);

            int tx = ir.Right + 16;
            int tw = card.Right - tx - 14;
            if (tw < 60) tw = 60;
            // 标签 + 标题
            string kind = string.Equals(it.Kind, "news", StringComparison.OrdinalIgnoreCase) ? L.T("公告") : L.T("活动");
            int ty = card.Y + 10;
            using (GraphicsPath kp = Draw.Round(new Rectangle(tx, ty, 44, 18), 9))
            using (SolidBrush kb = new SolidBrush(Color.FromArgb(70, C_Accent)))
                g.FillPath(kb, kp);
            using (StringFormat sf = new StringFormat()) { sf.Alignment = StringAlignment.Center; sf.LineAlignment = StringAlignment.Center;
                using (SolidBrush kt = new SolidBrush(Color.FromArgb(230, 240, 252)))
                    g.DrawString(kind, Fonts.B(7.6f), kt, new Rectangle(tx, ty, 44, 18), sf);
            }
            using (StringFormat sf = new StringFormat()) { sf.FormatFlags = StringFormatFlags.NoWrap; sf.Trimming = StringTrimming.EllipsisCharacter; sf.LineAlignment = StringAlignment.Center;
                using (SolidBrush tb = new SolidBrush(Color.White))
                    g.DrawString(it.Title ?? "", FTitle, tb, new RectangleF(tx + 52, ty - 3, tw - 52, 24), sf);
            }
            int by = ty + 24;
            bool hasLink = !string.IsNullOrEmpty(it.Link);
            int btnH = hasLink ? 28 : 0;
            int bodyH = card.Bottom - by - 10 - (hasLink ? btnH + 8 : 0);
            using (StringFormat sf = new StringFormat()) { sf.Trimming = StringTrimming.EllipsisCharacter;
                using (SolidBrush bb = new SolidBrush(C_Sub))
                    g.DrawString(string.IsNullOrEmpty(it.Text) ? L.T("（没有文案）") : it.Text, FBody, bb, new RectangleF(tx, by, tw, bodyH), sf);
            }
            if (hasLink)
            {
                string lt = string.IsNullOrEmpty(it.LinkText) ? L.T("查看详情") : it.LinkText;
                SizeF ls = g.MeasureString(lt + "  ›", FLink);
                Rectangle br = new Rectangle(tx, card.Bottom - btnH - 10, (int)ls.Width + 26, btnH);
                using (GraphicsPath bp = Draw.Round(br, 6))
                using (SolidBrush b2 = new SolidBrush(Color.FromArgb(196, 58, 110, 180)))
                    g.FillPath(b2, bp);
                using (StringFormat sf = new StringFormat()) { sf.Alignment = StringAlignment.Center; sf.LineAlignment = StringAlignment.Center;
                    using (SolidBrush tb = new SolidBrush(Color.White))
                        g.DrawString(lt + "  ›", FLink, tb, br, sf);
                }
            }
            g.Restore(st2);
            g.Restore(st);
        }

        private static void RectCover(Graphics g, Image im, Rectangle r)
        {
            if (im == null || im.Width <= 0 || r.Width <= 0 || r.Height <= 0) return;
            float sc = Math.Max((float)r.Width / im.Width, (float)r.Height / im.Height);
            int dw = (int)(im.Width * sc) + 1, dh = (int)(im.Height * sc) + 1;
            GraphicsState stt = g.Save();
            InterpolationMode im0 = g.InterpolationMode;
            g.InterpolationMode = InterpolationMode.HighQualityBilinear;
            g.DrawImage(im, new Rectangle(r.X + (r.Width - dw) / 2, r.Y + (r.Height - dh) / 2, dw, dh));
            g.InterpolationMode = im0;
            g.Restore(stt);
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing)
            {
                try { if (_tm != null) { _tm.Stop(); _tm.Dispose(); _tm = null; } } catch { }
                lock (_imgLock)
                {
                    foreach (KeyValuePair<string, Image> kv in _imgs) { try { kv.Value.Dispose(); } catch { } }
                    _imgs.Clear();
                }
            }
            base.Dispose(disposing);
        }
    }
}