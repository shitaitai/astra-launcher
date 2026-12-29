using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;
using System.Drawing.Text;
using System.IO;
using System.Threading;
using System.Windows.Forms;

namespace Zogos
{
    /// <summary>
    /// 高精度帧时钟：后台线程按 Stopwatch 精确节拍，把回调「投递」到 UI 线程。
    /// 为什么不用 WinForms Timer —— WM_TIMER 是消息队列里优先级最低的消息，
    /// 只有队列空了系统才会发；界面一忙，16ms 的定时器实测被拖到 25ms（40fps）。
    /// 改成 BeginInvoke 投递后，帧率不再受队列空闲度影响。
    /// </summary>
    public sealed class FastClock : IDisposable
    {
        private readonly Control _host;
        private int _ms;
        public int IntervalMs { get { return _ms; } set { _ms = Math.Max(4, value); } }
        private Thread _th;
        private volatile bool _stop = true;
        public event EventHandler Tick;

        public FastClock(Control host, int ms)
        {
            _host = host;
            _ms = Math.Max(4, ms);
        }

        public void Start()
        {
            if (_th != null && _th.IsAlive) { _stop = false; return; }   // 可重复启停
            _stop = false;
            _th = new Thread(Loop);
            _th.IsBackground = true;
            _th.Priority = ThreadPriority.AboveNormal;
            _th.Start();
        }

        public void Stop() { _stop = true; }

        private void Loop()
        {
            Stopwatch sw = Stopwatch.StartNew();
            long next = 0;
            while (!_stop)
            {
                next += _ms;
                long wait = next - sw.ElapsedMilliseconds;
                if (wait > 1) Thread.Sleep((int)wait);
                else if (wait <= 0) next = sw.ElapsedMilliseconds;   // 落后了就重新对齐，别积累
                try
                {
                    if (_host != null && _host.IsHandleCreated && !_host.IsDisposed)
                        _host.BeginInvoke((MethodInvoker)delegate
                        {
                            if (_stop) return;
                            EventHandler h = Tick;
                            if (h != null) h(this, EventArgs.Empty);
                        });
                }
                catch { }
            }
        }

        public void Dispose()
        {
            _stop = true;
            try { _th = null; } catch { }
        }
    }

    // =====================================================================
    //  P3 主题：钴蓝 + 青 + 品红，斜切板，渐变堆叠字
    // =====================================================================
    public static class P3
    {
        public static readonly Color NavyDeep = Color.FromArgb(3, 10, 22);
        public static readonly Color Navy = Color.FromArgb(6, 20, 42);
        public static readonly Color Cobalt = Color.FromArgb(10, 52, 108);
        public static readonly Color CobaltLite = Color.FromArgb(20, 92, 168);
        // 四档配色（水蓝 / 紫红 / 天青 / 金桔）随时可换，所以这四个不能是 readonly
        public static Color Cyan = Color.FromArgb(127, 230, 250);
        public static Color CyanDeep = Color.FromArgb(43, 168, 216);
        public static Color Magenta = Color.FromArgb(0, 232, 255);   // 悬停高光
        public static readonly Color Red = Color.FromArgb(243, 38, 74);
        public static Color Brand = Color.FromArgb(0, 198, 242);   // 当前主色
        public static readonly Color Danger = Color.FromArgb(243, 38, 74);  // 真·危险/错误才用它
        public static readonly Color Paper = Color.FromArgb(244, 247, 250);
        public static readonly Color Ink = Color.FromArgb(4, 16, 30);
        public static readonly Color TextDim = Color.FromArgb(146, 188, 222);

        public static int ThemeIndex;
        public static string ThemeName
        {
            get { return Pal.ThemeNames[Math.Max(0, Math.Min(Pal.ThemeNames.Length - 1, ThemeIndex))]; }
        }

        /// <summary>四档配色各自的"人格名"，显示在主页包名白板上（不再是那个假的 fakepack）。</summary>
        public static readonly string[] ThemeTitles = new string[]
        {
            "芙宁娜·德·枫丹", "Columbina|void新神殿下", "沃雅妮莎", "尼可·莱恩"
        };
        public static string ThemeTitle = ThemeTitles[0];

        /// <summary>
        /// 四套色板的原始值，顺序：Brand / Magenta / Cyan / CyanDeep。
        /// 放在表里是为了让过渡动画能在两套之间直接插值。
        /// </summary>
        private static readonly Color[][] Palettes = new Color[][]
        {
            new Color[] { Color.FromArgb(0, 198, 242),  Color.FromArgb(0, 232, 255),  Color.FromArgb(127, 230, 250), Color.FromArgb(43, 168, 216) },  // 水蓝
            new Color[] { Color.FromArgb(226, 34, 120), Color.FromArgb(255, 92, 168), Color.FromArgb(255, 170, 210), Color.FromArgb(158, 18, 88) },   // 紫红
            new Color[] { Color.FromArgb(96, 212, 244), Color.FromArgb(172, 240, 255), Color.FromArgb(192, 242, 255), Color.FromArgb(36, 152, 192) }, // 天青
            new Color[] { Color.FromArgb(255, 156, 36), Color.FromArgb(255, 200, 108), Color.FromArgb(255, 216, 156), Color.FromArgb(196, 100, 4) }, // 金桔
        };

        public static int ThemeCount { get { return Palettes.Length; } }

        private static void SetColors(Color brand, Color magenta, Color cyan, Color cyanDeep)
        {
            Brand = brand; Magenta = magenta; Cyan = cyan; CyanDeep = cyanDeep;
        }

        /// <summary>
        /// 切换配色：先把 P3 自绘用的 Brand/Cyan/CyanDeep/Magenta 换掉，
        /// 再让 Pal 按新主色推导控件色（Accent / CardBorder / Hover）。改完由调用方 Invalidate。
        /// </summary>
        public static void ApplyTheme(int idx)
        {
            int n = Palettes.Length;
            if (idx < 0 || idx >= n) idx = 0;
            ThemeIndex = idx;
            Color[] c = Palettes[idx];
            SetColors(c[0], c[1], c[2], c[3]);
            ThemeTitle = ThemeTitles[idx];
            Pal.ApplyTheme(idx);
        }

        /// <summary>
        /// 配色过渡：在 a、b 两套之间按 k（0=a，1=b）插值，导航 / 标题 / 按钮一起渐变。
        /// ThemeIndex 保持为 a，等动画收尾再 ApplyTheme(b) 定死。
        /// </summary>
        public static void BlendTheme(int a, int b, float k)
        {
            int n = Palettes.Length;
            if (a < 0 || a >= n) a = 0;
            if (b < 0 || b >= n) b = 0;
            Color[] A = Palettes[a], B = Palettes[b];
            SetColors(Mix(A[0], B[0], k), Mix(A[1], B[1], k), Mix(A[2], B[2], k), Mix(A[3], B[3], k));
            Pal.ApplyTheme(a);
        }

        /// <summary>主页大字五档阶梯色（0 最亮 → 4 最暗），跟着当前 Brand 走。</summary>
        public static Color Row(int i)
        {
            switch (i)
            {
                case 1: return Mix(Brand, Color.White, 0.58f);
                case 2: return Mix(Brand, Color.Black, 0.36f);
                case 3: return Mix(Brand, Color.White, 0.30f);
                case 4: return Mix(Brand, Color.Black, 0.54f);
                default: return Mix(Brand, Color.White, 0.10f);
            }
        }

        public static readonly string DisplayName = PickDisplay();
        public static readonly string CnName = PickCn();

        private static readonly Dictionary<string, Font> _cache = new Dictionary<string, Font>();

        private static string PickDisplay()
        {
            string[] want = new string[] { "Arial Black", "Segoe UI Black", "Impact", "Bahnschrift" };
            try
            {
                using (InstalledFontCollection col = new InstalledFontCollection())
                {
                    for (int i = 0; i < want.Length; i++)
                        for (int j = 0; j < col.Families.Length; j++)
                            if (string.Equals(col.Families[j].Name, want[i], StringComparison.OrdinalIgnoreCase))
                                return col.Families[j].Name;
                }
            }
            catch { }
            return "Tahoma";
        }

        private static string PickCn()
        {
            string[] want = new string[] { "Microsoft YaHei UI", "Microsoft YaHei", "微软雅黑", "SimHei" };
            try
            {
                using (InstalledFontCollection col = new InstalledFontCollection())
                {
                    for (int i = 0; i < want.Length; i++)
                        for (int j = 0; j < col.Families.Length; j++)
                            if (string.Equals(col.Families[j].Name, want[i], StringComparison.OrdinalIgnoreCase))
                                return col.Families[j].Name;
                }
            }
            catch { }
            return "Tahoma";
        }

        /// <summary>
        /// 取缓存字体，先探活：历史上有人写成 using (Font f = P3.C(...))，把缓存里的实例 Dispose 了，
        /// 之后凡是 new 到同一 key 的控件（ListView / TextBox 建句柄时要 ToHfont）就抛「参数无效」。
        /// 这里访问 f.Height 探一下，抛异常说明已销毁，直接重建。
        /// </summary>
        private static Font Cached(string key, float pt, string family, FontStyle style)
        {
            Font f;
            if (_cache.ContainsKey(key))
            {
                f = _cache[key];
                try { if (f != null) { int h = f.Height; if (h > 0) return f; } }
                catch { }
            }
            try { f = new Font(family, pt, style, GraphicsUnit.Point); }
            catch { f = SystemFonts.DefaultFont; }
            _cache[key] = f;
            return f;
        }

        /// <summary>显示字体（英文用粗黑体，中文自动退回雅黑）。</summary>
        public static Font D(float pt)
        {
            return Cached("D" + pt, pt, DisplayName, FontStyle.Regular);
        }

        /// <summary>中文常规/粗体。</summary>
        public static Font C(float pt, bool bold)
        {
            return Cached("C" + pt + (bold ? "b" : "n"), pt, CnName,
                bold ? FontStyle.Bold : FontStyle.Regular);
        }

        public static FontFamily DisplayFamily
        {
            get
            {
                try { return new FontFamily(DisplayName); }
                catch { return FontFamily.GenericSansSerif; }
            }
        }

        public static FontFamily CnFamily
        {
            get
            {
                try { return new FontFamily(CnName); }
                catch { return FontFamily.GenericSansSerif; }
            }
        }

        public static bool HasCjk(string s)
        {
            if (string.IsNullOrEmpty(s)) return false;
            for (int i = 0; i < s.Length; i++)
            {
                char c = s[i];
                if (c >= 0x2E80 && c <= 0x9FFF) return true;
                if (c >= 0xFF00 && c <= 0xFFEF) return true;
            }
            return false;
        }

        public static Color A(Color c, int a)
        {
            return Color.FromArgb(Math.Max(0, Math.Min(255, a)), c.R, c.G, c.B);
        }

        public static Color Mix(Color a, Color b, float t)
        {
            if (t < 0f) t = 0f; if (t > 1f) t = 1f;
            return Color.FromArgb(
                (int)(a.R + (b.R - a.R) * t),
                (int)(a.G + (b.G - a.G) * t),
                (int)(a.B + (b.B - a.B) * t));
        }

        public static float EaseOut(float t)
        {
            if (t <= 0f) return 0f;
            if (t >= 1f) return 1f;
            float u = 1f - t;
            return 1f - u * u * u;
        }

        public static float EaseInOut(float t)
        {
            if (t <= 0f) return 0f;
            if (t >= 1f) return 1f;
            return t < 0.5f ? 4f * t * t * t : 1f - (float)Math.Pow(-2f * t + 2f, 3) / 2f;
        }
    }

    // =====================================================================
    //  绘制原语
    // =====================================================================
    public static class P3Paint
    {
        /// <summary>斜切四边形的顶点（角度以中心为轴）。</summary>
        public static PointF[] SkewPoints(Rectangle r, float deg)
        {
            float t = (float)Math.Tan(deg * Math.PI / 180.0);
            float cy = r.Y + r.Height / 2f;
            PointF[] p = new PointF[4];
            p[0] = new PointF(r.Left + t * (r.Top - cy), r.Top);
            p[1] = new PointF(r.Right + t * (r.Top - cy), r.Top);
            p[2] = new PointF(r.Right + t * (r.Bottom - cy), r.Bottom);
            p[3] = new PointF(r.Left + t * (r.Bottom - cy), r.Bottom);
            return p;
        }

        public static GraphicsPath SkewPath(Rectangle r, float deg)
        {
            GraphicsPath p = new GraphicsPath();
            p.AddPolygon(SkewPoints(r, deg));
            return p;
        }

        /// <summary>斜切板（带硬阴影，P3 的标志性“白纸 + 红棱”）。</summary>
        public static void Plate(Graphics g, Rectangle r, float deg, Color fill, Color border, float borderW,
            Color shadow, int shadowDx, int shadowDy)
        {
            PointF[] pts = SkewPoints(r, deg);
            if (shadow.A > 0 && (shadowDx != 0 || shadowDy != 0))
            {
                PointF[] sp = new PointF[4];
                for (int i = 0; i < 4; i++) sp[i] = new PointF(pts[i].X + shadowDx, pts[i].Y + shadowDy);
                using (SolidBrush sb = new SolidBrush(shadow)) g.FillPolygon(sb, sp);
            }
            using (SolidBrush b = new SolidBrush(fill)) g.FillPolygon(b, pts);
            if (borderW > 0f && border.A > 0)
            {
                using (Pen pen = new Pen(border, borderW)) g.DrawPolygon(pen, pts);
            }
        }

        /// <summary>渐变文字（走字形路径，支持斜切与描边）。</summary>
        public static void GradientText(Graphics g, string text, Font font, Rectangle box, Color c1, Color c2,
            float skewDeg, StringAlignment hAlign, StringAlignment vAlign, Color stroke, float strokeW)
        {
            if (string.IsNullOrEmpty(text)) return;
            FontFamily fam = font.FontFamily;
            // Font.Size 是磅值，AddString 的 em 是世界坐标像素，必须换算否则字会小 3/4
            float em = font.Size * (g.DpiY / 72f);
            RectangleF rect = RectangleF.Empty;
            GraphicsPath path = BuildPath(text, fam, font.Style, em, box, hAlign, vAlign, skewDeg, out rect);
            if (path == null) return;
            try
            {
                if (rect.Width > 1 && rect.Height > 1)
                {
                    using (LinearGradientBrush br = new LinearGradientBrush(
                        new RectangleF(rect.X - 2, rect.Y - 2, Math.Max(4, rect.Width + 4), Math.Max(4, rect.Height + 4)),
                        c1, c2, 90f))
                    {
                        g.FillPath(br, path);
                    }
                }
                if (strokeW > 0f && stroke.A > 0)
                {
                    using (Pen pen = new Pen(stroke, strokeW))
                    {
                        pen.LineJoin = LineJoin.Round;
                        g.DrawPath(pen, path);
                    }
                }
            }
            finally { path.Dispose(); }
        }

        public static void SolidText(Graphics g, string text, Font font, Rectangle box, Color c,
            float skewDeg, StringAlignment hAlign, StringAlignment vAlign)
        {
            GradientText(g, text, font, box, c, c, skewDeg, hAlign, vAlign, Color.Transparent, 0f);
        }

        /// <summary>只生成字形路径（不画）。给需要每帧重画的控件做缓存，避免每帧 AddString。</summary>
        public static GraphicsPath TextPath(Graphics g, string text, Font font, Rectangle box,
            float skewDeg, StringAlignment hAlign, StringAlignment vAlign)
        {
            if (string.IsNullOrEmpty(text)) return null;
            float em = font.Size * (g.DpiY / 72f);
            RectangleF bounds;
            return BuildPath(text, font.FontFamily, font.Style, em, box, hAlign, vAlign, skewDeg, out bounds);
        }

        /// <summary>用已缓存好的路径上色（可渐变、可描边）。</summary>
        public static void FillTextPath(Graphics g, GraphicsPath path, Color c1, Color c2, Color stroke, float strokeW)
        {
            if (path == null) return;
            RectangleF rect = path.GetBounds();
            if (rect.Width > 1 && rect.Height > 1)
            {
                using (LinearGradientBrush br = new LinearGradientBrush(
                    new RectangleF(rect.X - 2, rect.Y - 2, Math.Max(4, rect.Width + 4), Math.Max(4, rect.Height + 4)),
                    c1, c2, 90f))
                    g.FillPath(br, path);
            }
            if (strokeW > 0f && stroke.A > 0)
            {
                using (Pen pen = new Pen(stroke, strokeW))
                {
                    pen.LineJoin = LineJoin.Round;
                    g.DrawPath(pen, path);
                }
            }
        }

        private static GraphicsPath BuildPath(string text, FontFamily fam, FontStyle style, float em,
            Rectangle box, StringAlignment hAlign, StringAlignment vAlign, float skewDeg, out RectangleF bounds)
        {
            bounds = RectangleF.Empty;
            GraphicsPath path = new GraphicsPath();
            try
            {
                path.AddString(text, fam, (int)style, em, new PointF(0, 0), StringFormat.GenericTypographic);
                // CJK 字体里横画常与竖画轮廓重叠；Alternate 填充会把重叠区挖成洞，
                // 表现就是大字上出现一条贯穿的红/底色横带。改成 Winding 即消失。
                path.FillMode = FillMode.Winding;
                RectangleF b = path.GetBounds();
                if (b.Width <= 0 || b.Height <= 0) { path.Dispose(); return null; }
                float x, y;
                if (hAlign == StringAlignment.Center) x = box.X + (box.Width - b.Width) / 2f - b.X;
                else if (hAlign == StringAlignment.Far) x = box.Right - b.Width - b.X;
                else x = box.X - b.X;
                if (vAlign == StringAlignment.Center) y = box.Y + (box.Height - b.Height) / 2f - b.Y;
                else if (vAlign == StringAlignment.Far) y = box.Bottom - b.Height - b.Y;
                else y = box.Y - b.Y;

                using (Matrix mt = new Matrix())
                {
                    mt.Translate(x, y);
                    path.Transform(mt);
                }
                if (Math.Abs(skewDeg) > 0.01f)
                {
                    float t = (float)Math.Tan(skewDeg * Math.PI / 180.0);
                    float cy = box.Y + box.Height / 2f;
                    using (Matrix sh = new Matrix(1, 0, t, 1, -t * cy, 0))
                        path.Transform(sh);
                }
                bounds = path.GetBounds();
                return path;
            }
            catch
            {
                try { path.Dispose(); } catch { }
                return null;
            }
        }

        /// <summary>斜向速度线（整块背景的“漫画感”）。</summary>
        public static void SpeedLines(Graphics g, Rectangle r, Color c, int alpha, int step, float deg)
        {
            if (r.Width <= 0 || r.Height <= 0) return;
            using (Pen pen = new Pen(Color.FromArgb(alpha, c), 1.2f))
            {
                int span = r.Width + r.Height;
                for (int i = -r.Height; i < span; i += step)
                {
                    g.DrawLine(pen, r.X + i, r.Bottom, r.X + i + (int)(r.Height * Math.Tan(deg * Math.PI / 180.0)), r.Top);
                }
            }
        }

        /// <summary>网点（半调）。</summary>
        public static void Halftone(Graphics g, Rectangle r, Color c, int alpha, int step)
        {
            if (r.Width <= 0 || r.Height <= 0 || step < 3) return;
            using (SolidBrush b = new SolidBrush(Color.FromArgb(alpha, c)))
            {
                for (int y = r.Top; y < r.Bottom; y += step)
                    for (int x = r.Left + ((y / step) % 2) * (step / 2); x < r.Right; x += step)
                        g.FillRectangle(b, x, y, 1, 1);
            }
        }

        public static void Glow(Graphics g, Rectangle r, Color c, int alpha, int layers)
        {
            if (r.Width <= 0 || r.Height <= 0) return;
            for (int i = layers; i >= 1; i--)
            {
                int a = Math.Max(3, alpha * i / (layers * 2));
                using (Pen p = new Pen(Color.FromArgb(a, c), i * 3.2f))
                    g.DrawEllipse(p, r);
            }
        }

        /// <summary>文本对比度保护：底色很亮时把同样很亮的字改成墨色。</summary>
        public static Color Readable(Color bg, Color fg)
        {
            int lb = (bg.R * 299 + bg.G * 587 + bg.B * 114) / 1000;
            int lf = (fg.R * 299 + fg.G * 587 + fg.B * 114) / 1000;
            if (lb > 150 && lf > 120) return P3.Ink;
            return fg;
        }
    }

    // =====================================================================
    //  视频背景：ffmpeg 抽帧 → 循环播放（不依赖浏览器内核）
    // =====================================================================
    // =====================================================================
    //  背景视频墙：内置 Windows Media Foundation 解码（系统自带组件，不依赖外部 ffmpeg）
    //  —— 进程内用 IMFSourceReader 把 mp4 解成 RGB32 帧灌进队列，UI 线程 24fps 取帧合成切片；
    //     Media Foundation 不可用时自动退回外部 ffmpeg 管线。
    // =====================================================================
    [ComImport, Guid("2cd2d921-c447-44a7-a13c-4adabfc247e3"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    public interface MfAttr
    {
        [PreserveSig] int GetItem(ref Guid guidKey, IntPtr pValue);
        [PreserveSig] int GetItemType(ref Guid guidKey, out int pType);
        [PreserveSig] int CompareItem(ref Guid guidKey, IntPtr Value, out int pbResult);
        [PreserveSig] int Compare(MfAttr pTheirs, int MatchType, out int pbResult);
        [PreserveSig] int GetUINT32(ref Guid guidKey, out uint punValue);
        [PreserveSig] int GetUINT64(ref Guid guidKey, out ulong punValue);
        [PreserveSig] int GetDouble(ref Guid guidKey, out double pfValue);
        [PreserveSig] int GetGUID(ref Guid guidKey, out Guid pguidValue);
        [PreserveSig] int GetStringLength(ref Guid guidKey, out uint pcchLength);
        [PreserveSig] int GetString(ref Guid guidKey, IntPtr pwszValue, uint cchBufSize, out uint pcchLength);
        [PreserveSig] int GetAllocatedString(ref Guid guidKey, out IntPtr ppwszValue, out uint pcchLength);
        [PreserveSig] int GetBlobSize(ref Guid guidKey, out uint pcbBlobSize);
        [PreserveSig] int GetBlob(ref Guid guidKey, IntPtr pBuf, uint cbBufSize, out uint pcbBlobSize);
        [PreserveSig] int GetAllocatedBlob(ref Guid guidKey, out IntPtr ppBuf, out uint pcbSize);
        [PreserveSig] int GetUnknown(ref Guid guidKey, ref Guid riid, out IntPtr ppv);
        [PreserveSig] int SetItem(ref Guid guidKey, IntPtr Value);
        [PreserveSig] int DeleteItem(ref Guid guidKey);
        [PreserveSig] int DeleteAllItems();
        [PreserveSig] int SetUINT32(ref Guid guidKey, uint unValue);
        [PreserveSig] int SetUINT64(ref Guid guidKey, ulong unValue);
        [PreserveSig] int SetDouble(ref Guid guidKey, double fValue);
        [PreserveSig] int SetGUID(ref Guid guidKey, ref Guid guidValue);
        [PreserveSig] int SetString(ref Guid guidKey, [MarshalAs(UnmanagedType.LPWStr)] string wszValue);
        [PreserveSig] int SetBlob(ref Guid guidKey, IntPtr pBuf, uint cbBufSize);
        [PreserveSig] int SetUnknown(ref Guid guidKey, [MarshalAs(UnmanagedType.IUnknown)] object pUnknown);
        [PreserveSig] int LockStore();
        [PreserveSig] int UnlockStore();
        [PreserveSig] int GetCount(out uint pcItems);
        [PreserveSig] int GetItemByIndex(uint unIndex, out Guid pguidKey, IntPtr pValue);
        [PreserveSig] int CopyAllItems(MfAttr pDest);
    }

    [ComImport, Guid("44ae0fa8-ea31-4109-8d2e-4cae4997c555"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    public interface MfMediaType
    {
        [PreserveSig] int GetItem(ref Guid guidKey, IntPtr pValue);
        [PreserveSig] int GetItemType(ref Guid guidKey, out int pType);
        [PreserveSig] int CompareItem(ref Guid guidKey, IntPtr Value, out int pbResult);
        [PreserveSig] int Compare(MfAttr pTheirs, int MatchType, out int pbResult);
        [PreserveSig] int GetUINT32(ref Guid guidKey, out uint punValue);
        [PreserveSig] int GetUINT64(ref Guid guidKey, out ulong punValue);
        [PreserveSig] int GetDouble(ref Guid guidKey, out double pfValue);
        [PreserveSig] int GetGUID(ref Guid guidKey, out Guid pguidValue);
        [PreserveSig] int GetStringLength(ref Guid guidKey, out uint pcchLength);
        [PreserveSig] int GetString(ref Guid guidKey, IntPtr pwszValue, uint cchBufSize, out uint pcchLength);
        [PreserveSig] int GetAllocatedString(ref Guid guidKey, out IntPtr ppwszValue, out uint pcchLength);
        [PreserveSig] int GetBlobSize(ref Guid guidKey, out uint pcbBlobSize);
        [PreserveSig] int GetBlob(ref Guid guidKey, IntPtr pBuf, uint cbBufSize, out uint pcbBlobSize);
        [PreserveSig] int GetAllocatedBlob(ref Guid guidKey, out IntPtr ppBuf, out uint pcbSize);
        [PreserveSig] int GetUnknown(ref Guid guidKey, ref Guid riid, out IntPtr ppv);
        [PreserveSig] int SetItem(ref Guid guidKey, IntPtr Value);
        [PreserveSig] int DeleteItem(ref Guid guidKey);
        [PreserveSig] int DeleteAllItems();
        [PreserveSig] int SetUINT32(ref Guid guidKey, uint unValue);
        [PreserveSig] int SetUINT64(ref Guid guidKey, ulong unValue);
        [PreserveSig] int SetDouble(ref Guid guidKey, double fValue);
        [PreserveSig] int SetGUID(ref Guid guidKey, ref Guid guidValue);
        [PreserveSig] int SetString(ref Guid guidKey, [MarshalAs(UnmanagedType.LPWStr)] string wszValue);
        [PreserveSig] int SetBlob(ref Guid guidKey, IntPtr pBuf, uint cbBufSize);
        [PreserveSig] int SetUnknown(ref Guid guidKey, [MarshalAs(UnmanagedType.IUnknown)] object pUnknown);
        [PreserveSig] int LockStore();
        [PreserveSig] int UnlockStore();
        [PreserveSig] int GetCount(out uint pcItems);
        [PreserveSig] int GetItemByIndex(uint unIndex, out Guid pguidKey, IntPtr pValue);
        [PreserveSig] int CopyAllItems(MfAttr pDest);
        [PreserveSig] int GetMajorType(out Guid pguidMajorType);
        [PreserveSig] int IsCompressedFormat(out bool pfCompressed);
        [PreserveSig] int IsEqual(MfMediaType pIMediaType, out uint pdwFlags);
        [PreserveSig] int GetRepresentation(Guid guidRepresentation, out IntPtr ppvRepresentation);
        [PreserveSig] int FreeRepresentation(Guid guidRepresentation, IntPtr pvRepresentation);
    }

    [ComImport, Guid("c40a00f2-b93a-4d80-ae8c-5a1c634f58e4"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    public interface MfSample
    {
        [PreserveSig] int GetItem(ref Guid guidKey, IntPtr pValue);
        [PreserveSig] int GetItemType(ref Guid guidKey, out int pType);
        [PreserveSig] int CompareItem(ref Guid guidKey, IntPtr Value, out int pbResult);
        [PreserveSig] int Compare(MfAttr pTheirs, int MatchType, out int pbResult);
        [PreserveSig] int GetUINT32(ref Guid guidKey, out uint punValue);
        [PreserveSig] int GetUINT64(ref Guid guidKey, out ulong punValue);
        [PreserveSig] int GetDouble(ref Guid guidKey, out double pfValue);
        [PreserveSig] int GetGUID(ref Guid guidKey, out Guid pguidValue);
        [PreserveSig] int GetStringLength(ref Guid guidKey, out uint pcchLength);
        [PreserveSig] int GetString(ref Guid guidKey, IntPtr pwszValue, uint cchBufSize, out uint pcchLength);
        [PreserveSig] int GetAllocatedString(ref Guid guidKey, out IntPtr ppwszValue, out uint pcchLength);
        [PreserveSig] int GetBlobSize(ref Guid guidKey, out uint pcbBlobSize);
        [PreserveSig] int GetBlob(ref Guid guidKey, IntPtr pBuf, uint cbBufSize, out uint pcbBlobSize);
        [PreserveSig] int GetAllocatedBlob(ref Guid guidKey, out IntPtr ppBuf, out uint pcbSize);
        [PreserveSig] int GetUnknown(ref Guid guidKey, ref Guid riid, out IntPtr ppv);
        [PreserveSig] int SetItem(ref Guid guidKey, IntPtr Value);
        [PreserveSig] int DeleteItem(ref Guid guidKey);
        [PreserveSig] int DeleteAllItems();
        [PreserveSig] int SetUINT32(ref Guid guidKey, uint unValue);
        [PreserveSig] int SetUINT64(ref Guid guidKey, ulong unValue);
        [PreserveSig] int SetDouble(ref Guid guidKey, double fValue);
        [PreserveSig] int SetGUID(ref Guid guidKey, ref Guid guidValue);
        [PreserveSig] int SetString(ref Guid guidKey, [MarshalAs(UnmanagedType.LPWStr)] string wszValue);
        [PreserveSig] int SetBlob(ref Guid guidKey, IntPtr pBuf, uint cbBufSize);
        [PreserveSig] int SetUnknown(ref Guid guidKey, [MarshalAs(UnmanagedType.IUnknown)] object pUnknown);
        [PreserveSig] int LockStore();
        [PreserveSig] int UnlockStore();
        [PreserveSig] int GetCount(out uint pcItems);
        [PreserveSig] int GetItemByIndex(uint unIndex, out Guid pguidKey, IntPtr pValue);
        [PreserveSig] int CopyAllItems(MfAttr pDest);
        [PreserveSig] int GetSampleFlags(out uint pdwSampleFlags);
        [PreserveSig] int SetSampleFlags(uint dwSampleFlags);
        [PreserveSig] int GetSampleTime(out long phnsSampleTime);
        [PreserveSig] int SetSampleTime(long hnsSampleTime);
        [PreserveSig] int GetSampleDuration(out long phnsSampleDuration);
        [PreserveSig] int SetSampleDuration(long hnsSampleDuration);
        [PreserveSig] int GetBufferCount(out uint pdwBufferCount);
        [PreserveSig] int GetBufferByIndex(uint dwIndex, out MfBuffer ppBuffer);
        [PreserveSig] int ConvertToContiguousBuffer(out MfBuffer ppBuffer);
        [PreserveSig] int AddBuffer(MfBuffer pBuffer);
        [PreserveSig] int RemoveBufferByIndex(uint dwIndex);
        [PreserveSig] int RemoveAllBuffers();
        [PreserveSig] int GetTotalLength(out uint pcbTotalLength);
        [PreserveSig] int CopyToBuffer(MfBuffer pBuffer);
    }

    [ComImport, Guid("045fa593-8799-42b8-bc8d-8968c6453507"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    public interface MfBuffer
    {
        [PreserveSig] int Lock(out IntPtr ppbBuffer, out uint pcbMaxLength, out uint pcbCurrentLength);
        [PreserveSig] int Unlock();
        [PreserveSig] int GetCurrentLength(out uint pcbCurrentLength);
        [PreserveSig] int SetCurrentLength(uint cbCurrentLength);
        [PreserveSig] int GetMaxLength(out uint pcbMaxLength);
    }

    [ComImport, Guid("70ae66f2-c809-4e4f-8915-bdcb406b7993"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    public interface MfSourceReader
    {
        [PreserveSig] int GetStreamSelection(uint dwStreamIndex, out bool pfSelected);
        [PreserveSig] int SetStreamSelection(uint dwStreamIndex, bool fSelected);
        [PreserveSig] int GetNativeMediaType(uint dwStreamIndex, uint dwMediaTypeIndex, out MfMediaType ppMediaType);
        [PreserveSig] int GetCurrentMediaType(uint dwStreamIndex, out MfMediaType ppMediaType);
        [PreserveSig] int SetCurrentMediaType(uint dwStreamIndex, IntPtr pdwReserved, MfMediaType pMediaType);
        [PreserveSig] int SetCurrentPosition(ref Guid guidTimeFormat, IntPtr varPosition);
        [PreserveSig] int ReadSample(uint dwStreamIndex, uint dwControlFlags, out uint pdwActualStreamIndex, out uint pdwStreamFlags, out long pllTimestamp, out MfSample ppSample);
        [PreserveSig] int Flush(uint dwStreamIndex);
        [PreserveSig] int GetServiceForStream(uint dwStreamIndex, ref Guid guidService, ref Guid riid, out IntPtr ppvObject);
        [PreserveSig] int GetPresentationAttribute(uint dwStreamIndex, ref Guid guidAttribute, IntPtr pvarAttribute);
    }

    public class ZVideoWall : IDisposable
    {
        [DllImport("mfplat.dll")] private static extern int MFStartup(int version, int flags);
        [DllImport("mfplat.dll")] private static extern int MFShutdown();
        [DllImport("mfplat.dll")] private static extern int MFCreateMediaType(out MfMediaType ppMFType);
        [DllImport("mfplat.dll")] private static extern int MFCreateAttributes(out MfAttr ppMFAttributes, uint cInitialSize);
        [DllImport("mfreadwrite.dll", CharSet = CharSet.Unicode)] private static extern int MFCreateSourceReaderFromURL(string pwszURL, MfAttr pAttributes, out MfSourceReader ppSourceReader);

        private static Guid G_MT_MAJOR_TYPE = new Guid("48eba18e-f8c9-4687-bf11-0a74c9f96a8f");
        private static Guid G_MT_SUBTYPE = new Guid("f7e34c9a-42e8-4714-b74b-cb29d72c35e5");
        private static Guid G_MT_FRAME_SIZE = new Guid("1652c33d-d6b2-4012-b834-72030849a37d");
        private static Guid G_MT_FRAME_RATE = new Guid("c459a2e8-3d2c-4e44-b132-fee5156c7bb0");
        private static Guid G_MEDIA_VIDEO = new Guid("73646976-0000-0010-8000-00aa00389b71");
        private static Guid G_FMT_RGB32 = new Guid("00000016-0000-0010-8000-00aa00389b71");
        private static Guid G_SR_ENABLE_VP = new Guid("fb394f3d-ccf1-42ee-bbb3-f18367127c4d");
        private static Guid G_SR_ENABLE_ADV_VP = new Guid("0f81da2c-b537-4672-a8b2-a681b17307a3");
        private const uint SR_FIRST_VIDEO = 0xFFFFFFFC;
        private const uint SR_ALL_STREAMS = 0xFFFFFFFE;
        private const int MF_VERSION_2_70 = 0x00020070;

        private volatile string _mp4;      // 换配色时整支片子换掉，所以不能 readonly
        private readonly string _cache;
        private FastClock _timer;
        private Thread _th;
        private Process _ff;
        private volatile bool _stop;
        private readonly Queue<Bitmap> _q = new Queue<Bitmap>();
        private readonly List<Bitmap> _free = new List<Bitmap>();
        private readonly object _qlock = new object();
        private Bitmap _cur;
        private volatile int _fw, _fh;
        private double _nativeFps = 24;
        private volatile bool _mfBroken;

        public bool Ready;
        public bool Failed;
        public long FrameSeq;   // 成功换过的帧数，只由 UI 线程的 TakeNext 自增
        public Control Host;    // UI 线程上的宿主控件（FastClock 用）
        public event EventHandler Advanced;

        /// <summary>mp4 直接播放：内置 Media Foundation 解码（不依赖外部 ffmpeg），失败时退回 ffmpeg。</summary>
        public ZVideoWall(string mp4, string cacheDir)
        {
            _mp4 = mp4;
            _cache = cacheDir;                 // 保留参数只为兼容旧调用
            _fw = 1280; _fh = 768;             // 默认按主窗口客户区，运行时走 1:1 贴图快路径
        }

        public static string CacheRoot
        {
            get
            {
                string dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                    L.T("ZOGOS创世神启动器"), "bgvideo");
                try { if (!Directory.Exists(dir)) Directory.CreateDirectory(dir); } catch { }
                return dir;
            }
        }

        /// <summary>
        /// 换片子：只改路径并杀掉当前外部解码进程，保留最后一帧继续显示。
        /// 新片第一帧到达前画面是"冻结的旧帧"而不是黑屏，正好被配色过渡盖住。
        /// </summary>
        public void SetSource(string mp4)
        {
            if (string.IsNullOrEmpty(mp4)) return;
            if (string.Equals(mp4, _mp4, StringComparison.OrdinalIgnoreCase)) return;
            _mp4 = mp4;
            try { if (_ff != null && !_ff.HasExited) _ff.Kill(); } catch { }
            lock (_qlock)
            {
                while (_q.Count > 0) { try { _q.Dequeue().Dispose(); } catch { } }
            }
        }

        /// <summary>历史接口（已废弃）：解码固定按视频原始分辨率、原始帧率走，窗口尺寸只在最终绘制时缩放。</summary>
        public void SetFrameSize(int w, int h) { }

        private int _fitW, _fitH;
        private long _lastKeptTs = -1;
        /// <summary>&gt;0 = 输出限帧（按时间戳丢帧，保持实时播放）；0 = 原始帧率。</summary>
        public int MaxFps = 0;

        /// <summary>大视频（如 4K60 的自定义背景）按窗口尺寸等比降采样解码，避免每帧几十 MB 的拷贝把 CPU 吃满。只降不升。</summary>
        public void SetFitSize(int w, int h) { _fitW = w; _fitH = h; }

        public void Start()
        {
            try
            {
                _timer = new FastClock(Host, 41);   // 24fps
                _timer.Tick += delegate(object s, EventArgs e)
                {
                    if (!Ready) return;
                    if (!TakeNext()) return;        // 解码没跟上就保持上一帧，不闪
                    if (Advanced != null) Advanced(this, EventArgs.Empty);
                };
                _timer.Start();
            }
            catch { }

            _th = new Thread(Loop);
            _th.IsBackground = true;
            _th.Priority = ThreadPriority.BelowNormal;   // 解码别抢 UI 线程
            _th.Start();
        }

        // 后台线程：一遍播完就重新开一遍，实现循环
        private void Loop()
        {
            bool mfInit = false;
            try { mfInit = MFStartup(MF_VERSION_2_70, 0) == 0; } catch { mfInit = false; }
            int fails = 0;
            while (!_stop)
            {
                int got = 0;
                try { got = mfInit ? PumpMf() : PumpFfmpeg(); }
                catch { got = 0; }
                if (_stop) break;
                if (got < 2)
                {
                    // MF 若第一遍就一帧没解出来：标坏，下一轮走 ffmpeg 退回
                    if (mfInit && got == 0) { _mfBroken = true; }
                    fails++;
                    if (fails >= 12) { Failed = true; break; }
                    try { Thread.Sleep(400); } catch { return; }
                }
                else
                {
                    fails = 0;
                    try { Thread.Sleep(20); } catch { return; }
                }
            }
            if (mfInit) { try { MFShutdown(); } catch { } }
        }

        /// <summary>内置媒体解码：Media Foundation Source Reader 逐帧读成 RGB32 → 拷进位图 → 入队。
        /// 返回本次播放读到的帧数。</summary>
        private int PumpMf()
        {
            if (_mfBroken) return PumpFfmpeg();
            string mp4 = _mp4;
            if (string.IsNullOrEmpty(mp4) || !File.Exists(mp4)) { Failed = true; return 0; }
            int fitW0 = _fitW, fitH0 = _fitH;   // 记录本轮解码用的目标尺寸；中途改尺寸立刻重开一轮
            int w = 0, h = 0;   // 视频原始分辨率
            int ow = 0, oh = 0; // 实际解码输出分辨率（默认 = 原始；SetFitSize 后大视频降采样）
            int need = 0;
            _lastKeptTs = -1;
            MfAttr attrs = null;
            MfSourceReader reader = null;
            MfMediaType mt = null;
            int got = 0;
            try
            {
                if (MFCreateAttributes(out attrs, 4) != 0 || attrs == null) { _mfBroken = true; return 0; }
                attrs.SetUINT32(ref G_SR_ENABLE_VP, 1);
                attrs.SetUINT32(ref G_SR_ENABLE_ADV_VP, 1);     // 允许缩放输出到窗口尺寸
                if (MFCreateSourceReaderFromURL(mp4, attrs, out reader) != 0 || reader == null) { _mfBroken = true; return 0; }
                reader.SetStreamSelection(SR_ALL_STREAMS, false);
                reader.SetStreamSelection(SR_FIRST_VIDEO, true);

                // 读视频原始宽高与帧率：按原分辨率解码（不做缩放）、按原帧率出帧
                MfMediaType nat = null;
                try
                {
                    if (reader.GetNativeMediaType(SR_FIRST_VIDEO, 0, out nat) == 0 && nat != null)
                    {
                        ulong nfs;
                        if (nat.GetUINT64(ref G_MT_FRAME_SIZE, out nfs) == 0)
                        {
                            int cw = (int)(nfs >> 32), ch = (int)(nfs & 0xFFFFFFFF);
                            if (cw >= 64 && ch >= 64) { w = cw; h = ch; }
                        }
                        ulong nfr;
                        if (nat.GetUINT64(ref G_MT_FRAME_RATE, out nfr) == 0)
                        {
                            int num = (int)(nfr >> 32), den = (int)(nfr & 0xFFFFFFFF);
                            if (num > 0 && den > 0)
                            {
                                int ms = (int)Math.Round(1000.0 * den / num);
                                if (ms >= 4 && ms <= 100)
                                {
                                    _nativeFps = num / (double)den;
                                    if (_timer != null) _timer.IntervalMs = ms;
                                }
                            }
                        }
                    }
                }
                catch { }
                finally { try { if (nat != null) Marshal.ReleaseComObject(nat); } catch { } }
                if (w <= 0 || h <= 0) { w = 1280; h = 768; }
                ow = w; oh = h;
                if (_fitW > 0 && _fitH > 0)
                {
                    // 盖满窗口的最小缩放：让一条边恰好等于窗口，另一条 >= 窗口（之后切片阶段 1:1 裁切，不再缩放）
                    double sw = (double)_fitW / w, sh = (double)_fitH / h;
                    if (Math.Max(sw, sh) < 1.0)
                    {
                        if (sh >= sw) { oh = _fitH; ow = (int)Math.Round((double)w * _fitH / h); }
                        else { ow = _fitW; oh = (int)Math.Round((double)h * _fitW / w); }
                        if (ow < 64) ow = 64;
                        if (oh < 64) oh = 64;
                    }
                }
                need = ow * oh * 4;

                if (MFCreateMediaType(out mt) != 0 || mt == null) { _mfBroken = true; return 0; }
                mt.SetGUID(ref G_MT_MAJOR_TYPE, ref G_MEDIA_VIDEO);
                mt.SetGUID(ref G_MT_SUBTYPE, ref G_FMT_RGB32);
                ulong fs = ((ulong)(uint)ow << 32) | (uint)oh;
                mt.SetUINT64(ref G_MT_FRAME_SIZE, fs);
                if (reader.SetCurrentMediaType(SR_FIRST_VIDEO, IntPtr.Zero, mt) != 0) { _mfBroken = true; return 0; }

                byte[] buf = new byte[need];
                while (!_stop && mp4 == _mp4 && fitW0 == _fitW && fitH0 == _fitH)
                {
                    uint ai, flags; long ts; MfSample sample;
                    int hr = reader.ReadSample(SR_FIRST_VIDEO, 0, out ai, out flags, out ts, out sample);
                    if (hr != 0) break;
                    if ((flags & 0x2) != 0) break;          // 播到片尾 → 回到 Loop 重开一遍
                    if (sample == null) continue;
                    if (MaxFps > 0 && ts >= 0)
                    {
                        // 限帧：和上一张保留帧的时间差不够 → 丢掉，保持实时速度
                        if (_lastKeptTs >= 0 && ts - _lastKeptTs < 10000000L / MaxFps)
                        {
                            try { Marshal.ReleaseComObject(sample); } catch { }
                            continue;
                        }
                        _lastKeptTs = ts;
                    }
                    MfBuffer mb = null;
                    try
                    {
                        if (sample.ConvertToContiguousBuffer(out mb) != 0 || mb == null) continue;
                        IntPtr p; uint maxLen, curLen;
                        if (mb.Lock(out p, out maxLen, out curLen) != 0) continue;
                        try
                        {
                            if (curLen >= (uint)need && p != IntPtr.Zero)
                            {
                                Bitmap bmp = Rent(ow, oh);
                                BitmapData bd = bmp.LockBits(new Rectangle(0, 0, ow, oh), ImageLockMode.WriteOnly, PixelFormat.Format32bppPArgb);
                                try
                                {
                                    int rb = ow * 4;
                                    if (bd.Stride == rb)
                                    {
                                        Marshal.Copy(p, buf, 0, need);
                                        Marshal.Copy(buf, 0, bd.Scan0, need);
                                    }
                                    else
                                    {
                                        for (int y = 0; y < oh; y++)
                                        {
                                            Marshal.Copy((IntPtr)((long)p + (long)y * rb), buf, 0, rb);
                                            Marshal.Copy(buf, 0, (IntPtr)((long)bd.Scan0 + (long)y * bd.Stride), rb);
                                        }
                                    }
                                }
                                finally { bmp.UnlockBits(bd); }
                                Push(bmp);
                                got++;
                                Ready = true;
                            }
                        }
                        finally { mb.Unlock(); }
                    }
                    finally
                    {
                        try { if (mb != null) Marshal.ReleaseComObject(mb); } catch { }
                        try { if (sample != null) Marshal.ReleaseComObject(sample); } catch { }
                    }
                }
            }
            catch { _mfBroken = true; }
            finally
            {
                try { if (mt != null) Marshal.ReleaseComObject(mt); } catch { }
                try { if (reader != null) Marshal.ReleaseComObject(reader); } catch { }
                try { if (attrs != null) Marshal.ReleaseComObject(attrs); } catch { }
            }
            return got;
        }

        /// <summary>外部 ffmpeg 管线（仅当 Media Foundation 不可用时退回）。</summary>
        private int PumpFfmpeg()
        {
            string mp4 = _mp4;
            string ff = FindFfmpeg();
            if (ff == null || string.IsNullOrEmpty(mp4) || !File.Exists(mp4)) { Failed = true; return 0; }

            int w = _fw, h = _fh;
            int need = w * h * 4;                  // BGRA
            string vf = "fps=24,scale=" + w + ":" + h
                + ":force_original_aspect_ratio=increase:flags=bilinear,crop=" + w + ":" + h + ",setsar=1";
            string args = "-hide_banner -loglevel error -i \"" + mp4 + "\" -an -vf \"" + vf
                + "\" -f rawvideo -pix_fmt bgra -";

            ProcessStartInfo psi = new ProcessStartInfo(ff, args);
            psi.CreateNoWindow = true;
            psi.UseShellExecute = false;
            psi.RedirectStandardOutput = true;
            psi.RedirectStandardError = true;

            Process p = null;
            byte[] buf = new byte[need];
            int got = 0;
            try
            {
                p = Process.Start(psi);
                _ff = p;
                Stream rs = p.StandardOutput.BaseStream;
                while (!_stop)
                {
                    int read = 0;
                    while (read < need)
                    {
                        int n = rs.Read(buf, read, need - read);
                        if (n <= 0) break;
                        read += n;
                    }
                    if (read < need) break;         // 片尾

                    Bitmap bmp = Rent(w, h);
                    BitmapData bd = bmp.LockBits(new Rectangle(0, 0, w, h),
                        ImageLockMode.WriteOnly, PixelFormat.Format32bppPArgb);
                    try
                    {
                        if (bd.Stride == w * 4) Marshal.Copy(buf, 0, bd.Scan0, need);
                        else
                        {
                            for (int y = 0; y < h; y++)
                                Marshal.Copy(buf, y * w * 4, (IntPtr)((long)bd.Scan0 + (long)y * bd.Stride), w * 4);
                        }
                    }
                    finally { bmp.UnlockBits(bd); }

                    Push(bmp);
                    got++;
                    Ready = true;
                }
            }
            finally
            {
                try { if (p != null && !p.HasExited) p.Kill(); } catch { }
                try { if (p != null) p.Dispose(); } catch { }
                _ff = null;
            }
            return got;
        }

        private Bitmap Rent(int w, int h)
        {
            lock (_qlock)
            {
                while (_free.Count > 0)
                {
                    Bitmap b = _free[_free.Count - 1];
                    _free.RemoveAt(_free.Count - 1);
                    if (b.Width == w && b.Height == h) return b;
                    try { b.Dispose(); } catch { }
                }
            }
            return new Bitmap(w, h, PixelFormat.Format32bppPArgb);
        }

        private void Push(Bitmap b)
        {
            while (!_stop)
            {
                lock (_qlock)
                {
                    if (_q.Count < 6) { _q.Enqueue(b); return; }
                }
                try { Thread.Sleep(4); } catch { break; }
            }
            try { b.Dispose(); } catch { }
        }

        /// <summary>UI 线程取帧：只换指针，不解码、不分配。</summary>
        private bool TakeNext()
        {
            Bitmap nb = null;
            lock (_qlock)
            {
                if (_q.Count > 0) nb = _q.Dequeue();
            }
            if (nb == null) return false;

            Bitmap old = _cur;
            _cur = nb;
            FrameSeq++;                       // 换配色转场靠它判断"新片第一帧到了没"
            if (old != null)
            {
                bool pooled = false;
                lock (_qlock)
                {
                    if (_free.Count < 8) { _free.Add(old); pooled = true; }
                }
                if (!pooled) { try { old.Dispose(); } catch { } }
            }
            return true;
        }

        public Bitmap Current
        {
            get { return _cur; }
        }

        /// <summary>等比铺满绘制。</summary>
        public void Draw(Graphics g, Rectangle dest, float scale, int alpha)
        {
            Bitmap bmp = _cur;
            if (bmp == null || dest.Width <= 0 || dest.Height <= 0) return;
            float sc = Math.Max((float)dest.Width / bmp.Width, (float)dest.Height / bmp.Height) * scale;
            int dw = (int)(bmp.Width * sc);
            int dh = (int)(bmp.Height * sc);
            int dx = dest.X + (dest.Width - dw) / 2;
            int dy = dest.Y + (dest.Height - dh) / 2;
            if (alpha >= 255)
            {
                InterpolationMode imOld = g.InterpolationMode;
                g.InterpolationMode = InterpolationMode.HighQualityBicubic;
                g.DrawImage(bmp, new Rectangle(dx, dy, dw, dh));
                g.InterpolationMode = imOld;
                return;
            }
            using (ImageAttributes ia = new ImageAttributes())
            {
                ColorMatrix cm = new ColorMatrix();
                cm.Matrix33 = Math.Max(0f, Math.Min(1f, alpha / 255f));
                ia.SetColorMatrix(cm);
                g.DrawImage(bmp, new Rectangle(dx, dy, dw, dh), 0, 0, bmp.Width, bmp.Height, GraphicsUnit.Pixel, ia);
            }
        }

        public static string FindFfmpeg()
        {
            string[] cand = new string[]
            {
                Path.Combine(Application.StartupPath, "tools", "ffmpeg.exe"),
                Path.Combine(Application.StartupPath, "ffmpeg.exe"),
                Path.Combine(Application.StartupPath, "tools", "ffmpeg", "bin", "ffmpeg.exe")
            };
            for (int i = 0; i < cand.Length; i++)
                try { if (File.Exists(cand[i])) return cand[i]; } catch { }
            try
            {
                string path = Environment.GetEnvironmentVariable("PATH");
                if (!string.IsNullOrEmpty(path))
                {
                    string[] parts = path.Split(';');
                    for (int i = 0; i < parts.Length; i++)
                    {
                        try
                        {
                            string p = Path.Combine(parts[i].Trim(), "ffmpeg.exe");
                            if (File.Exists(p)) return p;
                        }
                        catch { }
                    }
                }
            }
            catch { }
            return null;
        }

        public void Dispose()
        {
            _stop = true;
            try { if (_timer != null) { _timer.Stop(); _timer.Dispose(); } } catch { }
            try { if (_ff != null && !_ff.HasExited) _ff.Kill(); } catch { }
            try { if (_th != null && _th.IsAlive) _th.Join(600); } catch { }
            lock (_qlock)
            {
                while (_q.Count > 0) { try { _q.Dequeue().Dispose(); } catch { } }
                for (int i = 0; i < _free.Count; i++) { try { _free[i].Dispose(); } catch { } }
                _free.Clear();
            }
            try { if (_cur != null) _cur.Dispose(); } catch { }
            _cur = null;
        }
    }

    // =====================================================================
    //  页面擦除转场：斜切色带扫过 → 换页 → 扫走
    // =====================================================================
    public class ZWipe : Control
    {
        private readonly FastClock _t;
        private Bitmap _snap;
        private float _p;
        private bool _busy;
        private int _dir;            // -1 = 旧画面向左被推走（前进）
        private int _x0;
        private Action _mid, _done;

        public ZWipe()
        {
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint
                | ControlStyles.UserPaint | ControlStyles.Opaque, true);
            Visible = false;
            Enabled = false;
            _t = new FastClock(this, 15);
            _t.Tick += delegate(object s, EventArgs e) { Tick(); };
        }

        public bool Busy { get { return _busy; } }

        /// <summary>快门式转场：先抓当前画面，立即换页，再把旧画面带白斜板推走。</summary>
        public void Play(bool rightToLeft, Action mid, Action done)
        {
            if (_busy) return;
            _mid = mid;
            _done = done;
            _dir = rightToLeft ? -1 : 1;

            try { _snap = BuildCover(Width, Height); }
            catch { _snap = null; }

            if (_snap == null)
            {
                if (_mid != null) { try { _mid(); } catch { } }
                if (_done != null) { try { _done(); } catch { } }
                return;
            }

            try { DecorateTrail(_snap, _dir); } catch { }

            _x0 = Left;
            _busy = true;
            _p = 0f;
            Visible = true;
            BringToFront();
            try { CreateControl(); } catch { }
            if (_mid != null) { try { _mid(); } catch { } }
            _t.Start();
        }

        private Bitmap GrabSnapshot()
        {
            Control par = Parent;
            if (par == null) return null;
            int w = Width, h = Height;
            if (w <= 8 || h <= 8) return null;
            Bitmap part = new Bitmap(w, h);
            try
            {
                Point origin = par.PointToScreen(new Point(Left, Top));
                using (Graphics g = Graphics.FromImage(part))
                    g.CopyFromScreen(origin, Point.Empty, new Size(w, h));
                if (!LooksBlank(part)) return part;
            }
            catch { }
            try
            {
                using (Bitmap full = new Bitmap(par.Width, par.Height))
                {
                    bool okp = false;
                    try
                    {
                        using (Graphics g0 = Graphics.FromImage(full))
                        {
                            IntPtr hdc = g0.GetHdc();
                            okp = Native.PrintWindow(par.Handle, hdc, 0);
                            g0.ReleaseHdc(hdc);
                        }
                    }
                    catch { okp = false; }
                    if (!okp) par.DrawToBitmap(full, new Rectangle(0, 0, par.Width, par.Height));
                    using (Graphics g = Graphics.FromImage(part))
                    {
                        g.PixelOffsetMode = PixelOffsetMode.HighSpeed;
                        g.DrawImage(full, new Rectangle(0, 0, w, h),
                            new Rectangle(Left, Top, w, h), GraphicsUnit.Pixel);
                    }
                }
            }
            catch { }
            return part;
        }

        /// <summary>全黑/全同色说明没抓到（被别的窗口挡住或抓屏失败）。</summary>
        private static bool LooksBlank(Bitmap b)
        {
            int c = b.GetPixel(b.Width / 2, b.Height / 2).ToArgb();
            int n = 0;
            for (int y = 0; y < b.Height; y += Math.Max(1, b.Height / 8))
                for (int x = 0; x < b.Width; x += Math.Max(1, b.Width / 8))
                    if (b.GetPixel(x, y).ToArgb() != c) n++;
            return n < 3;
        }

        /// <summary>转场盖板：钴蓝斜切渐变 + 速度线 + 网点，稳稳盖住旧画面再滑走。</summary>
        private static Bitmap BuildCover(int w, int h)
        {
            if (w <= 8 || h <= 8) return null;
            Bitmap b = new Bitmap(w, h);
            using (Graphics g = Graphics.FromImage(b))
            {
                Rectangle r = new Rectangle(0, 0, w, h);
                using (LinearGradientBrush br = new LinearGradientBrush(r, P3.Cobalt, P3.NavyDeep, 24f))
                    g.FillRectangle(br, r);
                P3Paint.SpeedLines(g, r, P3.Cyan, 20, 28, 18f);
                P3Paint.Halftone(g, r, P3.Cyan, 18, 14);
            }
            return b;
        }
        /// <summary>在被推走的那一侧画白斜板 + 红棱，深底页也一眼看得见。</summary>
        private void DecorateTrail(Bitmap b, int dir)
        {
            using (Graphics g = Graphics.FromImage(b))
            {
                g.SmoothingMode = SmoothingMode.AntiAlias;
                Rectangle r = new Rectangle(0, 0, b.Width, b.Height);
                float slab = Math.Max(30f, b.Height * 0.18f);
                float skew = b.Height * 0.05f;
                float ex = dir < 0 ? b.Width : 0f;
                PointF[] lead;
                if (dir < 0)
                    lead = new PointF[] { new PointF(ex - slab, 0), new PointF(ex + 2, 0),
                                          new PointF(ex + 2, b.Height), new PointF(ex - slab + skew, b.Height) };
                else
                    lead = new PointF[] { new PointF(ex - 2, 0), new PointF(ex + slab, 0),
                                          new PointF(ex + slab - skew, b.Height), new PointF(ex - 2, b.Height) };
                using (GraphicsPath lp = new GraphicsPath())
                {
                    lp.AddPolygon(lead);
                    using (LinearGradientBrush lb = new LinearGradientBrush(r, P3.Paper, Color.FromArgb(212, 226, 242), 12f))
                        g.FillPath(lb, lp);
                    GraphicsState gs = g.Save();
                    g.SetClip(lp);
                    P3Paint.SpeedLines(g, r, P3.CobaltLite, 26, 22, 18f);
                    g.Restore(gs);
                }
                using (SolidBrush rb = new SolidBrush(Color.FromArgb(240, P3.Brand)))
                    g.FillRectangle(rb, dir < 0 ? ex - slab - 7 : ex + slab + 1, 0, 7, b.Height);
                using (SolidBrush cb = new SolidBrush(P3.Cyan))
                    g.FillRectangle(cb, dir < 0 ? ex - 3 : ex + slab - 4, 0, 3, b.Height);
            }
        }

        private void Tick()
        {
            _p += 15f / 300f;
            if (_p >= 1f) { Finish(); return; }
            float e = P3.EaseOut(_p);
            int off = (int)(Width * e) * (_dir < 0 ? -1 : 1);
            Left = _x0 + off;
        }

        private void Finish()
        {
            _t.Stop();
            _busy = false;
            Visible = false;
            Left = _x0;
            if (_snap != null) { try { _snap.Dispose(); } catch { } _snap = null; }
            Invalidate();
            if (_done != null) { try { _done(); } catch { } }
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            if (_snap != null) e.Graphics.DrawImage(_snap, 0, 0);
            else if (_busy) e.Graphics.Clear(P3.NavyDeep);
        }
    }

    // =====================================================================
    //  主页主控：P3 斜切菜单（取代旧的赛博圆环）
    //  一块巨型「启动」白板压住整栏，下面三行错位渐变菜单字，
    //  鼠标落到哪行哪行就变成白板+红棱。整套只留四个动作，别的收进「更多」。
    // =====================================================================
    public class P3Hub : Control
    {
        public event EventHandler StartClicked, SortClicked, MoreClicked, SusuClicked;

        public float Phase;                 // 仅保留给外部动画时间线，不影响布局

        public string PackName = "未选择整合包";
        public string VersionText = "";
        public string ModCountText = "";
        public string SchemeText = "";
        public string LaunchSubText = "准备就绪";

        private int _hot = -1;              // 0=启动 1=排序 2=更多 3=苏苏
        private readonly Rectangle[] _rc = new Rectangle[4];
        private readonly string[] _names = { "排序方案", "更多功能", "AI诊断" };
        private readonly int[] _indent = { 8, 20, 4 };

        public P3Hub()
        {
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint
                | ControlStyles.UserPaint | ControlStyles.ResizeRedraw | ControlStyles.SupportsTransparentBackColor, true);
            SetStyle(ControlStyles.Selectable, false);
            BackColor = Color.Transparent;
            TabStop = false;

        }

        private void Layout3()
        {
            int w = ClientSize.Width, h = ClientSize.Height;
            if (w < 140 || h < 260) return;
            int m = 20;
            int heroTop = Math.Max(158, (int)(h * 0.208f));
            int heroH = Math.Min(186, Math.Max(150, (int)(h * 0.242f)));
            _rc[0] = new Rectangle(m, heroTop, w - m * 2, heroH);
            int y = _rc[0].Bottom + (int)(h * 0.042f);
            int ih = Math.Max(44, (int)(h * 0.068f));
            int gap = Math.Max(6, (int)(h * 0.012f));
            for (int i = 0; i < 3; i++)
            {
                _rc[i + 1] = new Rectangle(m + _indent[i], y, w - m * 2 - 6, ih);
                y += ih + gap;
            }
        }

        private int Hit(Point p)
        {
            for (int i = 0; i < _rc.Length; i++)
                if (_rc[i].Width > 0 && _rc[i].Contains(p)) return i;
            return -1;
        }

        protected override void OnMouseMove(MouseEventArgs e)
        {
            base.OnMouseMove(e);
            int h = Hit(e.Location);
            if (h != _hot) { _hot = h; Cursor = h >= 0 ? Cursors.Hand : Cursors.Default; Invalidate(); }
        }

        protected override void OnMouseLeave(EventArgs e)
        {
            base.OnMouseLeave(e);
            if (_hot != -1) { _hot = -1; Cursor = Cursors.Default; Invalidate(); }
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e);
            int h = Hit(e.Location);
            if (h == 0 && StartClicked != null) StartClicked(this, EventArgs.Empty);
            else if (h == 1 && SortClicked != null) SortClicked(this, EventArgs.Empty);
            else if (h == 2 && MoreClicked != null) MoreClicked(this, EventArgs.Empty);
            else if (h == 3 && SusuClicked != null) SusuClicked(this, EventArgs.Empty);
        }

        protected override void OnResize(EventArgs e) { Layout3(); base.OnResize(e); }

        protected override void OnPaint(PaintEventArgs e)
        {
            try
            {
                Layout3();
                Graphics g = e.Graphics;
                g.SmoothingMode = SmoothingMode.AntiAlias;
                g.TextRenderingHint = System.Drawing.Text.TextRenderingHint.AntiAliasGridFit;
                int w = ClientSize.Width, h = ClientSize.Height;
                if (w < 140 || h < 260) return;
                int m = 20;

                // 左侧压暗做成"斜切刀面"：右侧边缘是斜的、且往后渐隐，不会读成一块浮着的矩形
                int slant = Math.Max(60, (int)(w * 0.34f));
                PointF[] scrimPts = {
                    new PointF(0, 0), new PointF(w, 0),
                    new PointF(w - slant, h), new PointF(0, h)
                };
                using (LinearGradientBrush sc = new LinearGradientBrush(
                    new Rectangle(0, 0, w, Math.Max(10, h)),
                    Color.FromArgb(186, 3, 9, 20), Color.FromArgb(30, 3, 9, 20), 0f))
                {
                    sc.WrapMode = WrapMode.TileFlipXY;
                    g.FillPolygon(sc, scrimPts);
                }

                // ---------- 顶部识别 ----------
                P3Paint.SolidText(g, "01", P3.D(15f), new Rectangle(m, 18, 40, 24),
                    P3.Paper, -8f, StringAlignment.Near, StringAlignment.Center);
                P3Paint.SolidText(g, "HOME", P3.D(9f), new Rectangle(m + 34, 20, 90, 18),
                    P3.Cyan, -8f, StringAlignment.Near, StringAlignment.Center);
                P3Paint.SolidText(g, "糖水限定装「Astra典藏版」缘神启动器", P3.C(8f, false), new Rectangle(m, 20, w - m * 2, 18),
                    P3.A(P3.TextDim, 200), 0f, StringAlignment.Far, StringAlignment.Center);

                // ---------- 整合包名：斜切白板 ----------
                Rectangle nameR = new Rectangle(m, 48, w - m * 2, Math.Max(44, (int)(h * 0.072f)));
                P3Paint.Plate(g, nameR, -8f, P3.Paper, Color.FromArgb(0, 0, 0, 0), 0f,
                    Color.FromArgb(120, 0, 0, 0), 9, 9);
                using (SolidBrush rb = new SolidBrush(P3.Brand))
                {
                    PointF[] pts = { new PointF(nameR.Left + 4, nameR.Top + 3), new PointF(nameR.Left + 14, nameR.Top + 3),
                                     new PointF(nameR.Left + 6, nameR.Bottom - 3), new PointF(nameR.Left - 4, nameR.Bottom - 3) };
                    g.FillPolygon(rb, pts);
                }
                P3Paint.SolidText(g, Short(PackName, 13), P3.C(13.5f, true),
                    new Rectangle(nameR.Left + 20, nameR.Top, nameR.Width - 30, nameR.Height),
                    P3.Ink, -8f, StringAlignment.Near, StringAlignment.Center);

                if (!string.IsNullOrEmpty(VersionText))
                    P3Paint.SolidText(g, VersionText, P3.C(8.5f, false),
                        new Rectangle(m + 4, nameR.Bottom + 6, w - m * 2, 18),
                        P3.A(P3.TextDim, 210), 0f, StringAlignment.Near, StringAlignment.Center);

                // ---------- 巨型启动板 ----------
                Rectangle hero = _rc[0];
                bool hotHero = _hot == 0;
                Color hFill = hotHero ? P3.Magenta : P3.Paper;
                Color hInk = hotHero ? Color.White : P3.Ink;
                P3Paint.Plate(g, hero, -7f, hFill, hotHero ? Color.White : P3.Brand, hotHero ? 2f : 0f,
                    Color.FromArgb(150, 0, 0, 0), 11, 11);

                // 左侧红棱
                using (SolidBrush rb = new SolidBrush(P3.Brand))
                {
                    PointF[] pts = { new PointF(hero.Left + 6, hero.Top + 2), new PointF(hero.Left + 20, hero.Top + 2),
                                     new PointF(hero.Left + 9, hero.Bottom - 2), new PointF(hero.Left - 5, hero.Bottom - 2) };
                    g.FillPolygon(rb, pts);
                }
                // 底部长条：青 → 品红
                using (LinearGradientBrush lb = new LinearGradientBrush(
                    new Rectangle(hero.Left, hero.Bottom - 8, hero.Width, 8), P3.Cyan, P3.Magenta, 0f))
                    g.FillRectangle(lb, hero.Left + 6, hero.Bottom - 9, hero.Width - 12, 4);

                int ty = hero.Top + (int)(hero.Height * 0.11f);
                P3Paint.SolidText(g, "启 动", P3.C(44f, true),
                    new Rectangle(hero.Left + 22, ty, hero.Width - 40, (int)(hero.Height * 0.56f)),
                    hInk, -9f, StringAlignment.Near, StringAlignment.Center);
                P3Paint.SolidText(g, string.IsNullOrEmpty(LaunchSubText) ? "准备就绪" : LaunchSubText,
                    P3.C(9f, false),
                    new Rectangle(hero.Left + 24, ty + (int)(hero.Height * 0.56f), hero.Width - 44, 22),
                    hotHero ? Color.FromArgb(235, 255, 255, 255) : P3.A(P3.Cobalt, 235), -9f,
                    StringAlignment.Near, StringAlignment.Center);

                // 右下角三个斜箭，hover 时点亮
                for (int i = 0; i < 3; i++)
                {
                    float ax = hero.Right - 34 - i * 11;
                    float ay = hero.Bottom - 26;
                    using (SolidBrush ab = new SolidBrush(hotHero ? Color.White : P3.A(P3.Brand, 200 - i * 50)))
                    {
                        PointF[] tri = { new PointF(ax, ay), new PointF(ax + 6, ay - 9), new PointF(ax + 12, ay) };
                        g.FillPolygon(ab, tri);
                    }
                }

                // ---------- 三行错位菜单 ----------
                for (int i = 0; i < 3; i++)
                {
                    Rectangle r = _rc[i + 1];
                    if (r.Width <= 0) continue;
                    bool hot = _hot == i + 1;
                    if (hot)
                    {
                        P3Paint.Plate(g, r, -10f, P3.Paper, Color.Transparent, 0f, Color.FromArgb(130, 0, 0, 0), 8, 8);
                        using (SolidBrush rb = new SolidBrush(P3.Brand))
                        {
                            PointF[] pts = { new PointF(r.Left + 5, r.Top + 3), new PointF(r.Left + 15, r.Top + 3),
                                             new PointF(r.Left + 7, r.Bottom - 3), new PointF(r.Left - 3, r.Bottom - 3) };
                            g.FillPolygon(rb, pts);
                        }
                        P3Paint.SolidText(g, _names[i], P3.C(15f, true),
                            new Rectangle(r.Left + 22, r.Top, r.Width - 30, r.Height),
                            P3.Ink, -10f, StringAlignment.Near, StringAlignment.Center);
                    }
                    else
                    {
                        // 未选中：青蓝渐变字，越往下越暗（P3 那种深浅不一的层次）
                        int dim = 210 - i * 26;
                        P3Paint.GradientText(g, _names[i], P3.C(15f, true),
                            new Rectangle(r.Left + 18, r.Top, r.Width - 26, r.Height),
                            Color.FromArgb(dim, 214, 244, 255), Color.FromArgb(Math.Max(90, dim - 60), 44, 150, 205),
                            -10f, StringAlignment.Near, StringAlignment.Center, Color.Transparent, 0f);
                    }
                }

                // ---------- 底部状态：一行小字 + 一条红/青细棱，不再垫小板 ----------
                int by = Math.Min(h - 84, _rc[3].Bottom + 30);
                using (SolidBrush cb = new SolidBrush(P3.Cyan)) g.FillRectangle(cb, m + 2, by, 58, 2);
                using (SolidBrush rb2 = new SolidBrush(P3.Brand)) g.FillRectangle(rb2, m + 2, by + 4, 26, 4);
                string s1 = string.IsNullOrEmpty(ModCountText) ? "" : ModCountText;
                string s2 = string.IsNullOrEmpty(SchemeText) ? "" : ("方案 · " + SchemeText);
                P3Paint.SolidText(g, s1, P3.C(8.5f, false), new Rectangle(m + 2, by + 12, w - m * 2, 18),
                    P3.A(P3.Paper, 205), 0f, StringAlignment.Near, StringAlignment.Center);
                P3Paint.SolidText(g, s2, P3.C(8.5f, false), new Rectangle(m + 2, by + 30, w - m * 2, 18),
                    P3.A(P3.TextDim, 190), 0f, StringAlignment.Near, StringAlignment.Center);
            }
            catch { }
        }

        private static Color RowColor(int i)
        {
            switch (i)
            {
                default: return P3.Row(i);
            }
        }
        private static string Short(string s, int max)
        {
            if (string.IsNullOrEmpty(s)) return "未选择整合包";
            return s.Length <= max ? s : s.Substring(0, max - 1) + "…";
        }
    }

    // =====================================================================
    //  设置页主控：整页自绘的 P3 版式（不再用旧的红框大卡片 + 深底黑字）
    //  —— 顶部识别 + 斜切白板标题；路径用"标签 + 白字路径 + 白板浏览"的三段式；
    //  开关是错位两列的红棱文字，选中的变白；底部只留两块板 + 四个小字动作。
    // =====================================================================
    public class P3Set : Control
    {
        public event EventHandler SaveClicked, RedetectClicked, BindClicked,
                                RestoreClicked, OpenBackupClicked, ReapplyClicked;
        public event EventHandler BrowseRequested;   // Tag 里带 0/1/2 的浏览序号

        public string StatusText = "";
        public string FootNote = "";

        private TextBox _t0, _t1, _t2;
        private NumericUpDown _nKeep;
        private CheckBox[] _chk;

        private struct Hot { public Rectangle R; public int Act; }
        private readonly System.Collections.Generic.List<Hot> _hits = new System.Collections.Generic.List<Hot>();
        private int _hotAct = -1;
        private int _hotBrowse = -1;

        private static readonly string[] ToggleText = {
            "启动前自动备份玩家配置",
            "替换前清空原有 Config",
            "同步游戏目录内 Config",
            "启动前检查并启动 Steam",
            "路径含中文时警告",
            "启动后最小化启动器",
            "每次启动重置配置"
        };

        public P3Set()
        {
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint
                | ControlStyles.UserPaint | ControlStyles.ResizeRedraw | ControlStyles.SupportsTransparentBackColor, true);
            SetStyle(ControlStyles.Selectable, true);
            BackColor = Color.Transparent;
        }

        public void Bind(TextBox t0, TextBox t1, TextBox t2, NumericUpDown nKeep, CheckBox[] chk)
        {
            _t0 = t0; _t1 = t1; _t2 = t2; _nKeep = nKeep; _chk = chk;
        }

        private void Add(int act, Rectangle r)
        {
            if (r.Width <= 0 || r.Height <= 0) return;
            Hot h = new Hot(); h.R = r; h.Act = act;
            _hits.Add(h);
        }

        private string Txt(int i)
        {
            try
            {
                if (i == 0) return _t0 == null ? "" : _t0.Text;
                if (i == 1) return _t1 == null ? "" : _t1.Text;
                return _t2 == null ? "" : _t2.Text;
            }
            catch { return ""; }
        }

        private bool Chked(int i)
        {
            try { return _chk != null && i < _chk.Length && _chk[i] != null && _chk[i].Checked; }
            catch { return false; }
        }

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

        protected override void OnMouseMove(MouseEventArgs e)
        {
            base.OnMouseMove(e);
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
            if (_hotAct != -1) { _hotAct = -1; Cursor = Cursors.Default; Invalidate(); }
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e);
            int act = -1;
            for (int i = 0; i < _hits.Count; i++)
                if (_hits[i].R.Contains(e.Location)) { act = _hits[i].Act; break; }
            if (act < 0) return;

            if (act >= 0 && act <= 2) { if (BrowseRequested != null) { Tag = act; BrowseRequested(this, EventArgs.Empty); } return; }
            if (act == 3 || act == 4)
            {
                try
                {
                    if (_nKeep != null)
                    {
                        decimal v = _nKeep.Value + (act == 4 ? 1 : -1);
                        if (v < _nKeep.Minimum) v = _nKeep.Minimum;
                        if (v > _nKeep.Maximum) v = _nKeep.Maximum;
                        _nKeep.Value = v;
                    }
                }
                catch { }
                Invalidate();
                return;
            }
            if (act >= 10 && act <= 16)
            {
                int i = act - 10;
                try { if (_chk != null && i < _chk.Length && _chk[i] != null) _chk[i].Checked = !_chk[i].Checked; }
                catch { }
                Invalidate();
                return;
            }
            if (act == 20 && SaveClicked != null) SaveClicked(this, EventArgs.Empty);
            else if (act == 21 && RedetectClicked != null) RedetectClicked(this, EventArgs.Empty);
            else if (act == 22 && BindClicked != null) BindClicked(this, EventArgs.Empty);
            else if (act == 23 && RestoreClicked != null) RestoreClicked(this, EventArgs.Empty);
            else if (act == 24 && OpenBackupClicked != null) OpenBackupClicked(this, EventArgs.Empty);
            else if (act == 25 && ReapplyClicked != null) ReapplyClicked(this, EventArgs.Empty);
            Invalidate();
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            try
            {
                Graphics g = e.Graphics;
                g.SmoothingMode = SmoothingMode.AntiAlias;
                g.TextRenderingHint = System.Drawing.Text.TextRenderingHint.AntiAliasGridFit;
                _hits.Clear();

                int w = ClientSize.Width, h = ClientSize.Height;
                if (w < 320 || h < 260) return;
                int m = 28;
                int contentW = w - m * 2;

                // 左侧一条极淡的竖向压暗，只为让白字压在亮画面上还能看清
                int scrimW = Math.Max(360, (int)(w * 0.74f));
                using (LinearGradientBrush bg = new LinearGradientBrush(
                    new Rectangle(0, 0, scrimW, Math.Max(10, h)),
                    Color.FromArgb(176, 3, 9, 20), Color.FromArgb(26, 3, 9, 20), 0f))
                {
                    bg.WrapMode = WrapMode.TileFlipXY;
                    g.FillRectangle(bg, 0, 0, scrimW, h);
                }

                // ---------- 顶部识别 ----------
                P3Paint.SolidText(g, "03", P3.D(15f), new Rectangle(m, 16, 44, 24),
                    P3.Paper, -8f, StringAlignment.Near, StringAlignment.Center);
                P3Paint.SolidText(g, "CONFIG", P3.D(9f), new Rectangle(m + 40, 18, 110, 18),
                    P3.Cyan, -8f, StringAlignment.Near, StringAlignment.Center);
                P3Paint.SolidText(g, "Astra典藏版 · 本地配置", P3.C(8f, false),
                    new Rectangle(m, 18, contentW, 18), P3.A(P3.TextDim, 210), 0f,
                    StringAlignment.Far, StringAlignment.Center);

                // ---------- 标题白板 ----------
                Rectangle ti = new Rectangle(m, 44, Math.Min(340, (int)(contentW * 0.42f)), 64);
                P3Paint.Plate(g, ti, -8f, P3.Paper, Color.FromArgb(0, 0, 0, 0), 0f,
                    Color.FromArgb(120, 0, 0, 0), 9, 9);
                using (SolidBrush rb = new SolidBrush(P3.Brand))
                {
                    PointF[] pts = { new PointF(ti.Left + 4, ti.Top + 3), new PointF(ti.Left + 15, ti.Top + 3),
                                     new PointF(ti.Left + 7, ti.Bottom - 3), new PointF(ti.Left - 4, ti.Bottom - 3) };
                    g.FillPolygon(rb, pts);
                }
                P3Paint.SolidText(g, "路径设置", P3.C(23f, true),
                    new Rectangle(ti.Left + 24, ti.Top, ti.Width - 40, ti.Height),
                    P3.Ink, -8f, StringAlignment.Near, StringAlignment.Center);

                // ---------- 路径三段式 ----------
                int y = ti.Bottom + 22;
                P3Paint.SolidText(g, "路径绑定", P3.C(8.5f, true), new Rectangle(m + 2, y, 200, 16),
                    P3.A(P3.Cyan, 220), 0f, StringAlignment.Near, StringAlignment.Center);
                y += 22;

                string[] keys = { "整合包根目录", "游戏配置目录 UserData\\Config", "排序文件目录" };
                Font fk = P3.C(8.5f, false);
                Font fv = P3.C(9.5f, false);
                for (int i = 0; i < 3; i++)
                {
                    Rectangle row = new Rectangle(m, y, contentW, 56);
                    Rectangle brow = new Rectangle(row.Right - 78, y + 13, 78, 30);
                    bool bh = _hotAct == i;
                    P3Paint.SolidText(g, keys[i], fk, new Rectangle(row.Left + 2, row.Top + 2, row.Width - 100, 15),
                        P3.A(P3.Paper, 215), 0f, StringAlignment.Near, StringAlignment.Center);
                    using (SolidBrush sb2 = new SolidBrush(Color.FromArgb(bh ? 90 : 40, 0, 0, 0)))
                        g.FillRectangle(sb2, row.Left, row.Top + 20, row.Width - 92, 26);
                    P3Paint.SolidText(g, Cut(g, Txt(i), fv, row.Width - 104), fv,
                        new Rectangle(row.Left + 6, row.Top + 20, row.Width - 104, 26),
                        P3.Paper, 0f, StringAlignment.Near, StringAlignment.Center);
                    // 细分割线
                    using (Pen ln = new Pen(P3.A(P3.Cyan, 60)))
                        g.DrawLine(ln, row.Left, row.Bottom - 2, row.Right - 84, row.Bottom - 2);
                    Add(i, brow);
                    if (bh) P3Paint.Plate(g, brow, -12f, P3.Brand, Color.White, 2f, Color.FromArgb(120, 0, 0, 0), 5, 5);
                    else P3Paint.Plate(g, brow, -12f, Color.FromArgb(210, 8, 20, 38), P3.A(P3.Cyan, 190), 1f,
                        Color.FromArgb(90, 0, 0, 0), 4, 4);
                    P3Paint.SolidText(g, "浏览", P3.C(9f, true), brow, bh ? Color.White : P3.Paper,
                        -12f, StringAlignment.Center, StringAlignment.Center);
                    y += 56;
                }

                // 备份保留
                Rectangle nb = new Rectangle(m, y, contentW, 44);
                P3Paint.SolidText(g, "备份保留数量", P3.C(8.5f, false),
                    new Rectangle(nb.Left + 2, nb.Top, 160, nb.Height), P3.A(P3.TextDim, 225), 0f,
                    StringAlignment.Near, StringAlignment.Center);
                Rectangle minus = new Rectangle(nb.Left + 170, nb.Top + 6, 32, 30);
                Rectangle plus = new Rectangle(nb.Left + 246, nb.Top + 6, 32, 30);
                bool hm = _hotAct == 3, hp = _hotAct == 4;
                P3Paint.Plate(g, minus, -10f, hm ? P3.Paper : Color.FromArgb(200, 8, 20, 38), P3.A(P3.Cyan, 170), 1f,
                    Color.FromArgb(80, 0, 0, 0), 3, 3);
                P3Paint.SolidText(g, "–", P3.C(12f, true), minus, hm ? P3.Ink : P3.Paper, 0f,
                    StringAlignment.Center, StringAlignment.Center);
                string keepv = "10";
                try { if (_nKeep != null) keepv = _nKeep.Value.ToString(); } catch { }
                P3Paint.SolidText(g, keepv, P3.C(13f, true),
                    new Rectangle(minus.Right, nb.Top, 44, nb.Height), P3.Paper, 0f,
                    StringAlignment.Center, StringAlignment.Center);
                P3Paint.Plate(g, plus, -10f, hp ? P3.Paper : Color.FromArgb(200, 8, 20, 38), P3.A(P3.Cyan, 170), 1f,
                    Color.FromArgb(80, 0, 0, 0), 3, 3);
                P3Paint.SolidText(g, "+", P3.C(11f, true), plus, hp ? P3.Ink : P3.Paper, 0f,
                    StringAlignment.Center, StringAlignment.Center);
                Add(3, minus); Add(4, plus);
                y += 44;

                // ---------- 启动行为 ----------
                y += 10;
                P3Paint.SolidText(g, "启动行为", P3.C(8.5f, true), new Rectangle(m + 2, y, 200, 16),
                    P3.A(P3.Cyan, 220), 0f, StringAlignment.Near, StringAlignment.Center);
                y += 24;

                int colW = (contentW - 26) / 2;
                int rowH2 = Math.Max(28, Math.Min(34, (h - y - 120) / 4));
                for (int i = 0; i < 7; i++)
                {
                    int col = i % 2, rowi = i / 2;
                    Rectangle r = new Rectangle(m + col * (colW + 26), y + rowi * rowH2, colW, rowH2);
                    bool on = Chked(i);
                    bool hh = _hotAct == 10 + i;
                    if (hh)
                        using (SolidBrush hb = new SolidBrush(Color.FromArgb(64, 255, 255, 255)))
                            g.FillRectangle(hb, r.Left, r.Top + 2, r.Width, r.Height - 4);
                    using (SolidBrush bar = new SolidBrush(on ? P3.Brand : P3.A(P3.TextDim, 70)))
                        g.FillRectangle(bar, r.Left + 2, r.Top + (r.Height - 12) / 2, 4, 12);
                    P3Paint.SolidText(g, ToggleText[i], P3.C(9f, on),
                        new Rectangle(r.Left + 14, r.Top, r.Width - 18, r.Height),
                        on ? P3.Paper : P3.A(P3.Paper, 168), 0f,
                        StringAlignment.Near, StringAlignment.Center);
                    Add(10 + i, r);
                }

                // ---------- 底部 ----------
                int by = h - 58;
                if (!string.IsNullOrEmpty(StatusText))
                    P3Paint.SolidText(g, StatusText, P3.C(8.5f, false),
                        new Rectangle(m, by - 34, contentW, 18), P3.A(P3.TextDim, 220), 0f,
                        StringAlignment.Near, StringAlignment.Center);

                // 四个小字动作（错位排，像菜单）
                string[] small = { "绑定整合包文件夹", "从备份还原", "打开备份目录", "重新套用配置" };
                int[] act = { 22, 23, 24, 25 };
                int sx = m;
                for (int i = 0; i < small.Length; i++)
                {
                    int sw = 104 + (i % 2) * 12;
                    Rectangle sr = new Rectangle(sx, by + 8, sw, 24);
                    bool sh = _hotAct == act[i];
                    P3Paint.SolidText(g, small[i], P3.C(8.5f, true), sr,
                        sh ? P3.Cyan : P3.A(P3.TextDim, 215), -9f, StringAlignment.Near, StringAlignment.Center);
                    using (SolidBrush ub = new SolidBrush(sh ? P3.Brand : P3.A(P3.Cyan, 90)))
                        g.FillRectangle(ub, sr.Left + 2, sr.Bottom - 4, sw - 12, 2);
                    Add(act[i], sr);
                    sx += sw + 16;
                }

                Rectangle br = new Rectangle(w - m - 154, by, 154, 44);
                bool bsave = _hotAct == 20;
                P3Paint.Plate(g, br, -10f, bsave ? P3.Magenta : P3.Paper,
                    bsave ? Color.White : P3.Brand, bsave ? 2f : 0f, Color.FromArgb(130, 0, 0, 0), 7, 7);
                P3Paint.SolidText(g, "保存设置", P3.C(12f, true), br,
                    bsave ? Color.White : P3.Ink, -10f, StringAlignment.Center, StringAlignment.Center);
                Add(20, br);

                Rectangle r2 = new Rectangle(br.Left - 12 - 124, by, 124, 44);
                bool bred = _hotAct == 21;
                if (bred) P3Paint.Plate(g, r2, -10f, P3.Paper, Color.Transparent, 0f, Color.FromArgb(110, 0, 0, 0), 6, 6);
                else P3Paint.Plate(g, r2, -10f, Color.FromArgb(200, 8, 20, 38), P3.A(P3.Cyan, 170), 1f,
                        Color.FromArgb(80, 0, 0, 0), 5, 5);
                P3Paint.SolidText(g, "重新检测", P3.C(10f, true), r2, bred ? P3.Ink : P3.Paper, -10f,
                    StringAlignment.Center, StringAlignment.Center);
                Add(21, r2);
            }
            catch { }
        }
    }


    // =====================================================================
    //  主页主控 v2：P3R 式单列菜单（替代旧的「左卡 + 右列入口」双菜单排版）
    //  包名白板 / 巨型「启 动」白板 / 两行小字动作；其余全靠留白。

    // =====================================================================
    //  主页主控 v3：按手绘批注重排
    //  —— 左上只留「包名白板 + 巨型启动」，次级按键沿一条斜线散落在右下，
    //     每个按键自己的倾斜角度都不一样；画面其余部分完全透明、不压暗。

    // =====================================================================
    //  主页主控 v4：菜单照 P3R 的 SKILL 列表——纯文字、青蓝渐变、紧咬堆叠，
    //  整体从左下往右上斜向爬升；选中项变白字 + 背后一道红斜条。
    //  画面其余部分不压任何遮罩。
    // =====================================================================
    public class P3Home : Control
    {
        public event EventHandler StartClicked, ImportClicked, WorkshopClicked,
                                ModsClicked, ExportClicked, SusuClicked, ThemeClicked, UpdateClicked;

        public string PackName = "未选择整合包";
        public string VersionText = "";
        public string ModCountText = "";
        public string SchemeText = "";
        public string LaunchSubText = "准备就绪";
        /// <summary>本机启动器版本；NewVersion 有值时底部标签变成「新版本 vX ↑」。</summary>
        public string AppVersion = "";
        public string NewVersion = "";

        private static readonly string[] Acts = { "导入整合包", "创意工坊", "模组管理", "资源获取", "AI诊断" };
        private static readonly float[] Skews = { -17f, -10f, -20f, -13f, -8f };
        private readonly Rectangle[] _rc = new Rectangle[6];
        private int _hot = -1;
        private Rectangle _nameRect;        // 包名白板：点它就是切配色
        private bool _themeHot;
        private Rectangle _updRect;         // 底部「检查更新」小标签
        private bool _updHot;
        private readonly float[] _ease = new float[6];
        private FastClock _anim;

        public P3Home()
        {
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint
                | ControlStyles.UserPaint | ControlStyles.ResizeRedraw | ControlStyles.SupportsTransparentBackColor, true);
            SetStyle(ControlStyles.Selectable, false);
            BackColor = Color.Transparent;
            TabStop = false;
            string dbg = Environment.GetEnvironmentVariable("ZOGOS_SHOT_HOT");   // 截图调试用：预置一个选中项
            if (!string.IsNullOrEmpty(dbg)) { int v; if (int.TryParse(dbg, out v)) _hot = v; }
            _anim = new FastClock(this, 16);
            _anim.Tick += delegate(object s, EventArgs e) { AnimateSel(); };
            _anim.Start();
        }

        // 选中项缓动：鼠标换行时 0→1，白板展开 + 红斜条扫入
        private void AnimateSel()
        {
            bool more = false;
            for (int i = 0; i < _ease.Length; i++)
            {
                float t = (i == _hot) ? 1f : 0f;
                float d = t - _ease[i];
                if (Math.Abs(d) > 0.012f) { _ease[i] += d * 0.30f; more = true; }
                else _ease[i] = t;
            }
            if (more) { try { Invalidate(); } catch { } }
        }

        // GraphicsPath + 描边加粗：P3 那种极厚重、笔直的窄体字
        void HeavyRow(Graphics g, string s, Font f, int boxH, int boxW, Color fill, bool hot)
        {
            if (string.IsNullOrEmpty(s)) return;
            using (GraphicsPath path = new GraphicsPath())
            using (StringFormat sf = new StringFormat(StringFormat.GenericTypographic))
            {
                sf.Alignment = StringAlignment.Near;
                sf.LineAlignment = StringAlignment.Center;
                float em = f.SizeInPoints * g.DpiY / 72f;
                path.AddString(s, new FontFamily("Noto Sans SC"), (int)FontStyle.Bold,
                    em, new PointF(0, 0), sf);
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
        private void Layout7()
        {
            int w = ClientSize.Width, h = ClientSize.Height;
            if (w < 300 || h < 300) return;
            int m = 24;
            int heroW = Math.Min(268, (int)(w * 0.26f));
            // 启动挪到右上角：人物在画面中间，右上永远是空的
            _rc[0] = new Rectangle(w - heroW - 26, 38, heroW,
                                   Math.Max(84, Math.Min(104, (int)(h * 0.13f))));

            // 菜单：整列贴右侧，逐级向右上错开成阶梯，越往上越靠边
            int rowH = Math.Max(44, (int)(h * 0.098f));
            int rowW = Math.Min(330, (int)(w * 0.34f));
            float[] fy = { 0.884f, 0.796f, 0.708f, 0.620f, 0.532f };
            int step = Math.Max(16, (int)(w * 0.036f));
            for (int i = 0; i < 5; i++)
            {
                int right = w - 56 - (4 - i) * step;   // i=4 最靠右，往下每行内缩 step
                _rc[i + 1] = new Rectangle(right - rowW, (int)(h * fy[i]), rowW, rowH);
            }
        }

        /// <summary>「开始游戏」主按钮的矩形（控件内坐标），新手引导高亮用。</summary>
        public Rectangle StartButtonRect() { Layout7(); return _rc[0]; }

        private int Hit(Point p)
        {
            if (_nameRect.Width > 0 && _nameRect.Contains(p)) return -2;   // 包名白板 = 配色开关
            if (_updRect.Width > 0 && _updRect.Contains(p)) return -3;     // 底部小标签 = 检查更新
            for (int i = _rc.Length - 1; i >= 0; i--)
                if (_rc[i].Width > 0 && _rc[i].Contains(p)) return i;
            return -1;
        }

        protected override void OnMouseMove(MouseEventArgs e)
        {
            base.OnMouseMove(e);
            int h = Hit(e.Location);
            bool th = (h == -2);
            bool uh = (h == -3);
            if (h != _hot || th != _themeHot || uh != _updHot)
            {
                _hot = h; _themeHot = th; _updHot = uh;
                Cursor = h >= 0 || th || uh ? Cursors.Hand : Cursors.Default;
                Invalidate();
            }
        }

        protected override void OnMouseLeave(EventArgs e)
        {
            base.OnMouseLeave(e);
            if (_hot != -1 || _themeHot || _updHot) { _hot = -1; _themeHot = false; _updHot = false; Cursor = Cursors.Default; Invalidate(); }
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e);
            int h = Hit(e.Location);
            if (h == -2)
            {
                if (e.Button == MouseButtons.Left && ThemeClicked != null) ThemeClicked(this, EventArgs.Empty);
                return;
            }
            if (h == -3)
            {
                if (e.Button == MouseButtons.Left && UpdateClicked != null) UpdateClicked(this, EventArgs.Empty);
                return;
            }
            if (h < 0 && e.Button == MouseButtons.Left)
            {
                // 空白处按住就是拖窗（无边框窗口没标题栏，这里补上）
                Form f = FindForm();
                if (f != null) { Native.ReleaseCapture(); Native.SendMessage(f.Handle, 0xA1, (IntPtr)0x2, IntPtr.Zero); }
                return;
            }
            if (h == 0 && StartClicked != null) StartClicked(this, EventArgs.Empty);
            else if (h == 1 && ImportClicked != null) ImportClicked(this, EventArgs.Empty);
            else if (h == 2 && WorkshopClicked != null) WorkshopClicked(this, EventArgs.Empty);
            else if (h == 3 && ModsClicked != null) ModsClicked(this, EventArgs.Empty);
            else if (h == 4 && ExportClicked != null) ExportClicked(this, EventArgs.Empty);
            else if (h == 5 && SusuClicked != null) SusuClicked(this, EventArgs.Empty);
        }

        protected override void OnResize(EventArgs e) { Layout7(); base.OnResize(e); }

        protected override void OnPaint(PaintEventArgs e)
        {
            // 启动耗时自测开关：安装包里没有 Boot 类，用环境变量判断，避免多引一个文件
            long bt0 = Environment.GetEnvironmentVariable("ZOGOS_BOOT_TIMING") == "1"
                ? System.Diagnostics.Stopwatch.GetTimestamp() : 0;
            try
            {
                Layout7();
                Graphics g = e.Graphics;
                g.SmoothingMode = SmoothingMode.AntiAlias;
                g.TextRenderingHint = System.Drawing.Text.TextRenderingHint.AntiAliasGridFit;
                int w = ClientSize.Width, h = ClientSize.Height;
                if (w < 300 || h < 300) return;
                int m = 24;

                // 顶部识别（不垫任何底，靠描边影保证可读）
                P3Paint.SolidText(g, "01", P3.D(15f), new Rectangle(m + 18, 16, 40, 24),
                    Color.FromArgb(160, 0, 0, 0), -8f, StringAlignment.Near, StringAlignment.Center);
                P3Paint.SolidText(g, "01", P3.D(15f), new Rectangle(m + 16, 14, 40, 24),
                    P3.Paper, -8f, StringAlignment.Near, StringAlignment.Center);
                P3Paint.SolidText(g, "HOME", P3.D(9f), new Rectangle(m + 52, 18, 90, 18),
                    Color.FromArgb(160, 0, 0, 0), -8f, StringAlignment.Near, StringAlignment.Center);
                P3Paint.SolidText(g, "HOME", P3.D(9f), new Rectangle(m + 50, 16, 90, 18),
                    P3.Cyan, -8f, StringAlignment.Near, StringAlignment.Center);

                int heroW = _rc[0].Width;
                // 包名白板（点它切换配色）
                Rectangle nameR = new Rectangle(m, 46, heroW, 42);
                _nameRect = nameR;
                P3Paint.Plate(g, nameR, -8f, P3.Paper,
                    _themeHot ? Color.FromArgb(235, P3.Brand) : Color.Transparent, _themeHot ? 2f : 0f,
                    Color.FromArgb(130, 0, 0, 0), 8, 8);
                using (SolidBrush rb0 = new SolidBrush(P3.Brand))
                {
                    PointF[] pts0 = { new PointF(nameR.Left + 4, nameR.Top + 3), new PointF(nameR.Left + 13, nameR.Top + 3),
                                      new PointF(nameR.Left + 6, nameR.Bottom - 3), new PointF(nameR.Left - 4, nameR.Bottom - 3) };
                    g.FillPolygon(rb0, pts0);
                }
                // 白板文字 = 当前配色的人格名（芙宁娜 / Columbina / 沃雅妮莎 / 尼可），长名字自动缩号
                string plate = string.IsNullOrEmpty(P3.ThemeTitle) ? PackName : P3.ThemeTitle;
                if (string.IsNullOrEmpty(plate)) plate = "未选择整合包";
                Rectangle plateR = new Rectangle(nameR.Left + 18, nameR.Top, nameR.Width - 26, nameR.Height);
                float ppt = 12.5f;
                Font pf = P3.C(ppt, true);
                while (ppt > 8f && g.MeasureString(plate, pf).Width > plateR.Width - 8)
                {
                    ppt -= 0.5f;
                    pf = P3.C(ppt, true);
                }
                P3Paint.SolidText(g, plate, pf, plateR, P3.Ink, -8f, StringAlignment.Near, StringAlignment.Center);

                // 配色开关：小斜切标签，显示当前配色名，鼠标停上去发亮
                Rectangle tag = new Rectangle(nameR.Right + 12, nameR.Top + 9, 108, 24);
                P3Paint.Plate(g, tag, -10f,
                    _themeHot ? P3.A(P3.Brand, 235) : Color.FromArgb(46, P3.Brand), P3.A(P3.Brand, 190), 1f,
                    Color.FromArgb(110, 0, 0, 0), 4, 4);
                P3Paint.SolidText(g, "配色 · " + P3.ThemeName, P3.C(8.5f, true),
                    new Rectangle(tag.Left + 12, tag.Top, tag.Width - 16, tag.Height),
                    _themeHot ? Color.White : P3.Cyan, -10f, StringAlignment.Near, StringAlignment.Center);
                if (!string.IsNullOrEmpty(VersionText))
                {
                    P3Paint.SolidText(g, VersionText, P3.C(8.5f, false),
                        new Rectangle(m + 6, nameR.Bottom + 7, heroW, 18),
                        Color.FromArgb(150, 0, 0, 0), 0f, StringAlignment.Near, StringAlignment.Center);
                    P3Paint.SolidText(g, VersionText, P3.C(8.5f, false),
                        new Rectangle(m + 4, nameR.Bottom + 5, heroW, 18),
                        P3.A(P3.Paper, 230), 0f, StringAlignment.Near, StringAlignment.Center);
                }

                // 巨型启动白板
                Rectangle hero = _rc[0];
                bool hotHero = _hot == 0;
                P3Paint.Plate(g, hero, -7f, hotHero ? P3.Magenta : P3.Paper, Color.Transparent, 0f,
                    Color.FromArgb(155, 0, 0, 0), 10, 10);
                using (SolidBrush rb = new SolidBrush(P3.Brand))
                {
                    PointF[] pts = { new PointF(hero.Left + 6, hero.Top + 2), new PointF(hero.Left + 20, hero.Top + 2),
                                     new PointF(hero.Left + 9, hero.Bottom - 2), new PointF(hero.Left - 5, hero.Bottom - 2) };
                    g.FillPolygon(rb, pts);
                }
                int ty = hero.Top + (int)(hero.Height * 0.12f);
                P3Paint.SolidText(g, "缘神启动", P3.C(21f, true),
                    new Rectangle(hero.Left + 26, ty, hero.Width - 40, (int)(hero.Height * 0.46f)),
                    hotHero ? Color.White : P3.Ink, -7f, StringAlignment.Near, StringAlignment.Center);
                P3Paint.SolidText(g, string.IsNullOrEmpty(LaunchSubText) ? "准备就绪" : LaunchSubText,
                    P3.C(8.5f, false),
                    new Rectangle(hero.Left + 26, ty + (int)(hero.Height * 0.50f), hero.Width - 40, 20),
                    hotHero ? Color.FromArgb(230, 255, 255, 255) : Color.FromArgb(160, 52, 84, 124), -7f,
                    StringAlignment.Near, StringAlignment.Center);

                // 次级菜单：不铺底，纯文字靠重描边咬住画面

                // 右侧阶梯排布，每行一个不同的斜切角
                float[] fsArr = { 29f, 35f, 26f, 30f, 27f };
                float[] skwArr = { -0.18f, -0.27f, -0.34f, -0.22f, -0.31f };
                float k = w / 996f;
                for (int i = 4; i >= 0; i--)   // 从上往下画，下面的字压住上面的
                {
                    Rectangle r = _rc[i + 1];
                    if (r.Width <= 0) continue;
                    float hp = _ease[i + 1];
                    using (Font f = new Font("Noto Sans SC Black",
                               Math.Max(20f, Math.Min(56f, fsArr[i] * k * (1f + 0.34f * hp))), FontStyle.Regular, GraphicsUnit.Point))
                    {
                        int th = Math.Min(r.Height, (int)(f.SizeInPoints * 1.30f));
                        Rectangle band = new Rectangle(r.Left, r.Top + (r.Height - th) / 2, r.Width, th);

                        float tsW;
                        using (StringFormat mf = new StringFormat(StringFormat.GenericTypographic))
                            tsW = g.MeasureString(Acts[i], f, 1200, mf).Width * 0.92f;

                        if (hp > 0.02f)   // 选中：白斜板贴住字，从右边长出来
                        {
                            int pw = Math.Max(12, (int)((tsW + 38) * Math.Min(1f, hp * 1.15f)));
                            Rectangle pr = new Rectangle(band.Right - pw + 8, band.Top - 6, pw, band.Height + 12);
                            P3Paint.Plate(g, pr, skwArr[i] * 26f, Color.White, Color.Transparent, 0f,
                                Color.FromArgb(112, 255, 40, 70), 8, 8);
                        }

                        GraphicsState gs = g.Save();
                        g.TranslateTransform(r.Left, r.Top);
                        using (Matrix mx = new Matrix())
                        {
                            mx.Shear(skwArr[i], 0f);
                            mx.Scale(0.88f, 1f);
                            g.MultiplyTransform(mx);
                            HeavyRow(g, Acts[i], f, th, (int)(r.Width / 0.88f),
                                hp > 0.5f ? P3.Ink : RowColor(i), hp > 0.5f);
                        }
                        g.Restore(gs);

                        if (hp > 0.28f)   // 红斜条：横穿整个词，从左扫到停住（P3 的 SKILL 那一条）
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
                        }                    }
                }
// 底部元信息
                int by = h - 46;
                using (SolidBrush cb = new SolidBrush(P3.A(P3.Cyan, 220))) g.FillRectangle(cb, m, by, 56, 2);
                string meta = string.IsNullOrEmpty(ModCountText) ? "" : ModCountText;
                if (!string.IsNullOrEmpty(SchemeText)) meta += (meta.Length > 0 ? "  ·  " : "") + "方案 " + SchemeText;
                P3Paint.SolidText(g, meta, P3.C(8.5f, false), new Rectangle(m + 2, by + 10, 400, 18),
                    Color.FromArgb(170, 0, 0, 0), 0f, StringAlignment.Near, StringAlignment.Center);
                P3Paint.SolidText(g, meta, P3.C(8.5f, false), new Rectangle(m, by + 8, 400, 18),
                    P3.A(P3.Paper, 215), 0f, StringAlignment.Near, StringAlignment.Center);

                // 底部「检查更新」：平时是安静的版本号标签，发现新版变橙并带箭头
                bool hasNew = !string.IsNullOrEmpty(NewVersion);
                string updText = hasNew
                    ? "新版本 v" + NewVersion + "  ↑"
                    : (string.IsNullOrEmpty(AppVersion) ? "检查更新" : "v" + AppVersion + "  检查更新");
                int uw = 168, uh = 24;
                _updRect = new Rectangle(Math.Min(w - m - uw, m + 412), by - 2, uw, uh);
                Color tint = hasNew ? Color.FromArgb(255, 176, 46) : P3.Cyan;
                if (hasNew)
                {
                    float pu = 0.55f + 0.45f * (float)Math.Sin(Environment.TickCount / 320.0);
                    using (SolidBrush gl = new SolidBrush(P3.A(tint, (int)(40 * pu))))
                        g.FillRectangle(gl, _updRect.X - 6, _updRect.Y - 4, _updRect.Width + 12, _updRect.Height + 8);
                }
                P3Paint.Plate(g, _updRect, -12f,
                    _updHot ? P3.A(tint, 235) : P3.A(tint, hasNew ? 52 : 22),
                    P3.A(tint, _updHot ? 240 : (hasNew ? 190 : 110)), 1f,
                    Color.FromArgb(120, 0, 0, 0), 4, 4);
                P3Paint.SolidText(g, updText, P3.C(8.5f, hasNew),
                    new Rectangle(_updRect.Left + 14, _updRect.Top, _updRect.Width - 20, _updRect.Height),
                    _updHot ? Color.White : (hasNew ? Color.FromArgb(255, 226, 176) : P3.A(P3.Paper, 220)),
                    -12f, StringAlignment.Near, StringAlignment.Center);
            }
            catch (Exception ex) { Log.Info("P3Home paint: " + ex.GetType().Name + " " + ex.Message); } { }
            if (bt0 != 0)
            {
                _paintAvg += (System.Diagnostics.Stopwatch.GetTimestamp() - bt0) * 1000.0
                    / System.Diagnostics.Stopwatch.Frequency;
                _paintCnt++;
                if (_paintCnt <= 3 || _paintCnt == 10)
                    Log.Info("[paint] P3Home 第 " + _paintCnt + " 次绘制 " + (_paintAvg / _paintCnt).ToString("0.0") + " ms/次（均）");
            }
        }

        private double _paintAvg;
        private int _paintCnt;

        private static Color RowColor(int i)
        {
            switch (i)
            {
                default: return P3.Row(i);
            }
        }
        private static string Short(string s, int max)
        {
            if (string.IsNullOrEmpty(s)) return "未选择整合包";
            return s.Length <= max ? s : s.Substring(0, max - 1) + "…";
        }
    }

}
