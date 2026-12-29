using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Net;
using System.Text;
using System.Text.RegularExpressions;
using System.Collections;
using System.Web.Script.Serialization;

namespace Zogos
{
    // =====================================================================
    //  二源通道钥匙卡 / 签到 / 在线活动
    //  —— 数据落在 %LOCALAPPDATA%\ZOGOS创世神启动器\gate.ini，纯文本，可手工改
    //  —— 「仿制卡」有耐久，用一次扣一点；「正式卡」永久有效
    // =====================================================================

    /// <summary>在线活动条目（发布台「活动管理」维护 → activity.json）。</summary>
    public class ActivityItem
    {
        public string Id = "";
        public string Title = "";
        public string Text = "";
        public string Image = "";
        public string Link = "";
        public string LinkText = "";
        public string Kind = "ad";
        public bool Enabled = true;
    }

    public class GateState
    {
        /// <summary>fake = 仿制卡（有耐久）；perm = 正式卡（永久）。</summary>
        public string Kind = "fake";
        public int Uses = 4;
        public List<string> Checkins = new List<string>();
        public int RewardsGiven = 0;
        public int Points = 0;
        /// <summary>旧版失败订单的耐久补发标记（空 = 还没补过，补完写 v1）。</summary>
        public string OrderRefund = "";
        /// <summary>版本更新补发的标记（空 / 旧版本号 = 这个版本的补发还没领过）。</summary>
        public string GiftTag = "";

        public bool IsPermanent { get { return string.Equals(Kind, "perm", StringComparison.OrdinalIgnoreCase); } }
        public bool HasKey { get { return IsPermanent || Uses > 0; } }
    }

    public class CheckInResult
    {
        public bool AlreadyToday;
        public bool GotCard;
        public int Streak;
        public int TotalDays;
        public int Points;
    }

    public static class SecondGate
    {
        /// <summary>正式钥匙卡的购买入口。</summary>
        public const string PurchaseUrl = "https://afdian.com/a/qdqUI?utm_source=copylink&utm_medium=link";

        /// <summary>每签到满这么多天，送一张仿制卡。</summary>
        public const int DaysPerReward = 7;

        /// <summary>新用户初始送的仿制卡耐久。</summary>
        public const int InitialUses = 4;

        private static GateState _s;

        public static string StatePath()
        {
            return Path.Combine(PackFeed.BaseDir(), "gate.ini");
        }

        // ── 读写 ───────────────────────────────────────────────
        public static GateState State
        {
            get
            {
                if (_s == null) Load();
                return _s;
            }
        }

        public static void Load()
        {
            GateState s = new GateState();
            s.Kind = "fake";
            s.Uses = InitialUses;
            try
            {
                string p = StatePath();
                if (File.Exists(p))
                {
                    string[] ls = File.ReadAllLines(p, Encoding.UTF8);
                    for (int i = 0; i < ls.Length; i++)
                    {
                        string ln = ls[i] == null ? "" : ls[i].Trim();
                        if (ln.Length == 0 || ln[0] == '#') continue;
                        int eq = ln.IndexOf('=');
                        if (eq <= 0) continue;
                        string k = ln.Substring(0, eq).Trim();
                        string v = ln.Substring(eq + 1).Trim();
                        if (k == "kind") s.Kind = v.Length == 0 ? "fake" : v;
                        else if (k == "uses") { int n; if (int.TryParse(v, out n)) s.Uses = n; }
                        else if (k == "rewards") { int n; if (int.TryParse(v, out n)) s.RewardsGiven = n; }
                        else if (k == "points") { int n; if (int.TryParse(v, out n)) s.Points = n; }
                        else if (k == "order_refund") s.OrderRefund = v;
                        else if (k == "gift") s.GiftTag = v;
                        else if (k == "checkins")
                        {
                            string[] ds = v.Split(',');
                            for (int d = 0; d < ds.Length; d++)
                            {
                                string day = ds[d].Trim();
                                if (day.Length == 8 && !s.Checkins.Contains(day)) s.Checkins.Add(day);
                            }
                        }
                    }
                }
                else
                {
                    // 首次运行：送一张仿制卡
                    _s = s;
                    Save();
                }
            }
            catch { }
            _s = s;
        }

        public static void Save()
        {
            try
            {
                GateState s = State;
                StringBuilder sb = new StringBuilder();
                sb.AppendLine("# 二源通道钥匙卡状态（删掉这个文件会重置为初始仿制卡）");
                sb.AppendLine("kind=" + s.Kind);
                sb.AppendLine("uses=" + s.Uses);
                sb.AppendLine("rewards=" + s.RewardsGiven);
                sb.AppendLine("points=" + s.Points);
                sb.AppendLine("checkins=" + string.Join(",", s.Checkins.ToArray()));
                if (!string.IsNullOrEmpty(s.OrderRefund)) sb.AppendLine("order_refund=" + s.OrderRefund);
                if (!string.IsNullOrEmpty(s.GiftTag)) sb.AppendLine("gift=" + s.GiftTag);
                File.WriteAllText(StatePath(), sb.ToString(), new UTF8Encoding(false));
            }
            catch { }
        }

        // ── 使用 ───────────────────────────────────────────────
        /// <summary>进入二源通道下载时扣一次耐久。正式卡不扣。</summary>
        public static bool TryConsume(out string err)
        {
            err = null;
            GateState s = State;
            if (s.IsPermanent) return true;
            if (s.Uses <= 0)
            {
                err = L.T("仿制钥匙卡已经没有耐久了。签到满 7 天可以再领一张，或在发布台用正式钥匙卡。");
                return false;
            }
            s.Uses--;
            Save();
            return true;
        }

        /// <summary>一次扣多点耐久（定制需求用）。正式卡不扣。</summary>
        public static bool TryConsumeN(int n, out string err)
        {
            err = null;
            GateState s = State;
            if (s.IsPermanent) return true;
            if (s.Uses < n)
            {
                err = L.T("耐久不够：这次要 ") + n + L.T(" 点，你还有 ") + s.Uses + L.T(" 点。签到满 7 天可以再领一张仿制卡。");
                return false;
            }
            s.Uses -= n;
            Save();
            return true;
        }

        public static string CardLabel()
        {
            GateState s = State;
            return s.IsPermanent ? L.T("正式二源通道钥匙卡") : L.T("仿制二源通道钥匙卡");
        }

        public static string UsesLabel()
        {
            GateState s = State;
            if (s.IsPermanent) return L.T("永久有效");
            return L.T("剩余耐久 ") + s.Uses + " / " + InitialUses;
        }

        // ── 签到 ───────────────────────────────────────────────
        private static string Today() { return DateTime.Now.ToString("yyyyMMdd"); }

        public static bool CheckedToday()
        {
            return State.Checkins.Contains(Today());
        }

        public static CheckInResult CheckIn()
        {
            CheckInResult r = new CheckInResult();
            GateState s = State;
            string today = Today();
            if (s.Checkins.Contains(today))
            {
                r.AlreadyToday = true;
                r.Streak = Streak();
                r.TotalDays = s.Checkins.Count;
                r.Points = s.Points;
                return r;
            }
            s.Checkins.Add(today);
            s.Points += 10;

            int total = s.Checkins.Count;
            int earned = total / DaysPerReward;
            if (earned > s.RewardsGiven)
            {
                int give = earned - s.RewardsGiven;
                s.RewardsGiven = earned;
                if (!s.IsPermanent) s.Uses += give * InitialUses;
                r.GotCard = true;
            }
            Save();
            r.Streak = Streak();
            r.TotalDays = total;
            r.Points = s.Points;
            return r;
        }

        /// <summary>连续签到天数（以今天或昨天为终点）。</summary>
        public static int Streak()
        {
            GateState s = State;
            int n = 0;
            DateTime d = DateTime.Now;
            if (!s.Checkins.Contains(d.ToString("yyyyMMdd"))) d = d.AddDays(-1);
            while (s.Checkins.Contains(d.ToString("yyyyMMdd"))) { n++; d = d.AddDays(-1); }
            return n;
        }

        /// <summary>最近 7 天的签到占位（旧→新），给签到表用。</summary>
        public static bool[] Last7()
        {
            bool[] r = new bool[7];
            GateState s = State;
            for (int i = 0; i < 7; i++)
            {
                DateTime d = DateTime.Now.AddDays(-(6 - i));
                r[i] = s.Checkins.Contains(d.ToString("yyyyMMdd"));
            }
            return r;
        }

        public static int DaysToNextReward()
        {
            GateState s = State;
            int total = s.Checkins.Count;
            int next = (total / DaysPerReward + 1) * DaysPerReward;
            return next - total;
        }

        // ── 旧版失败订单的耐久补发（一次性） ───────────────────
        /// <summary>
        /// 5.1.1 及更早版本：定制委托单只走 mailto，订单从没发出去，但每单都扣了 4 点耐久。
        /// 5.1.2 起第一次启动时，按启动器日志里「定制需求已发出」的条数 × 4 把耐久补回仿制卡，只补一次。
        /// 返回本次补发的点数（0 = 没补）。
        /// </summary>
        public static int RefundLostOrdersOnce()
        {
            GateState s = State;
            if (!string.IsNullOrEmpty(s.OrderRefund)) return 0;
            int n = 0;
            try
            {
                string lf = Log.FilePath;
                if (!string.IsNullOrEmpty(lf) && File.Exists(lf))
                {
                    string txt = File.ReadAllText(lf, Encoding.UTF8);
                    int idx = 0;
                    const string key = "定制需求已发出";
                    while (idx < txt.Length)
                    {
                        int p = txt.IndexOf(key, idx, StringComparison.Ordinal);
                        if (p < 0) break;
                        n++;
                        idx = p + key.Length;
                    }
                }
            }
            catch { }
            int add = n * 4;
            if (add > 0 && !s.IsPermanent) s.Uses += add;
            s.OrderRefund = "v1";
            Save();
            if (add > 0)
            {
                try { Log.Info(L.T("已补发旧版定制订单扣掉的钥匙卡耐久：+") + add + L.T(" 点")); } catch { }
            }
            return add;
        }

        // ── 版本更新补发（每个版本一次） ───────────────────────
        /// <summary>5.1.5 更新补发的标记。</summary>
        public const string UpdateGiftTag = "v518";
        /// <summary>
        /// 版本更新补发：仿制钥匙卡耐久不足一张新卡（4 点）时补满，每个补发标记只补一次。
        /// 正式卡不受影响。返回本次补发的点数（0 = 不用补或已经补过）。
        /// </summary>
        public static int GrantUpdateGiftOnce()
        {
            GateState s = State;
            if (s.GiftTag == UpdateGiftTag) return 0;
            int add = 0;
            if (!s.IsPermanent && s.Uses < InitialUses)
            {
                add = InitialUses - s.Uses;
                s.Uses = InitialUses;
            }
            s.GiftTag = UpdateGiftTag;
            Save();
            if (add > 0)
            {
                try { Log.Info(L.T("更新补发钥匙卡耐久：+") + add + L.T(" 点（当前 ") + s.Uses + L.T(" 点）")); } catch { }
            }
            return add;
        }

        // ── 正式卡激活 ─────────────────────────────────────────
        // 激活码不写明文，运行时拼出来，避免被随手搜索到。
        private static string Secret()
        {
            int[] c = new int[] { 77, 111, 100, 117, 108, 117, 115, 55, 53, 51, 50, 56, 55, 55, 51, 48, 48, 57 };
            char[] a = new char[c.Length];
            for (int i = 0; i < c.Length; i++) a[i] = (char)c[i];
            return new string(a);
        }

        public static bool Redeem(string code, out string msg)
        {
            msg = null;
            string c = code == null ? "" : code.Trim();
            if (c.Length == 0) { msg = L.T("激活码是空的。"); return false; }
            if (string.Equals(c, Secret(), StringComparison.Ordinal))
            {
                GateState s = State;
                s.Kind = "perm";
                s.Uses = 9999;
                Save();
                msg = L.T("正式二源通道钥匙卡已激活，永久有效。");
                Log.Info(L.T("已激活正式二源钥匙卡"));
                return true;
            }
            msg = L.T("激活码不对。请核对后再试，或到发布台获取。");
            return false;
        }

        // ── 在线活动 ───────────────────────────────────────────
        /// <summary>活动源地址（由设置里的二源通道地址派生，或单独填写）。</summary>
        public static string ActivityUrl(Settings st)
        {
            if (st != null && !string.IsNullOrEmpty(st.ActivityUrl)) return st.ActivityUrl.Trim();
            // 没单独填就按约定从二源通道地址推：/packs.json → /activity.json
            string su = st == null ? "" : (st.SecondSourceUrl == null ? "" : st.SecondSourceUrl.Trim());
            if (su.Length == 0) su = PackFeed.SecondSource == null ? "" : PackFeed.SecondSource.Trim();
            if (su.Length > 0)
            {
                int q = su.IndexOf('?');
                string tail = q > 0 ? su.Substring(q) : "";
                string body = q > 0 ? su.Substring(0, q) : su;
                int slash = body.LastIndexOf('/');
                if (slash > 0) return body.Substring(0, slash + 1) + "activity.json" + tail;
            }
            return "";
        }

        /// <summary>拉在线活动。返回每行一条文本；失败时 err 有原因。</summary>
        public static List<string> FetchActivity(string url, out string err)
        {
            err = null;
            List<string> list = new List<string>();
            if (string.IsNullOrEmpty(url))
            {
                err = L.T("还没有配置在线活动地址");
                return list;
            }
            try
            {
                try { ServicePointManager.SecurityProtocol |= SecurityProtocolType.Tls12; } catch { }
                HttpWebRequest req = (HttpWebRequest)WebRequest.Create(url);
                req.Method = "GET";
                req.Timeout = 15000;
                req.ReadWriteTimeout = 15000;
                req.UserAgent = "Mozilla/5.0 ZOGOS-Launcher/" + Log.Version;
                req.Accept = "application/json,text/plain,*/*";
                string body;
                using (HttpWebResponse resp = (HttpWebResponse)req.GetResponse())
                using (Stream s = resp.GetResponseStream())
                using (StreamReader sr = new StreamReader(s, Encoding.UTF8))
                    body = sr.ReadToEnd();

                if (string.IsNullOrEmpty(body)) { err = L.T("活动接口返回空内容"); return list; }

                // 兼容两种写法：JSON 数组 [{title,desc,date}] 或纯文本一行一条
                MatchCollection ms = Regex.Matches(body, "\"title\"\\s*:\\s*\"([^\"]*)\"");
                if (ms.Count > 0)
                {
                    MatchCollection ds = Regex.Matches(body, "\"desc\"\\s*:\\s*\"([^\"]*)\"");
                    MatchCollection ts = Regex.Matches(body, "\"date\"\\s*:\\s*\"([^\"]*)\"");
                    for (int i = 0; i < ms.Count; i++)
                    {
                        string t = ms[i].Groups[1].Value;
                        string d = i < ds.Count ? ds[i].Groups[1].Value : "";
                        string dt = i < ts.Count ? ts[i].Groups[1].Value : "";
                        string line = t;
                        if (d.Length > 0) line += "　" + d;
                        if (dt.Length > 0) line += "　（" + dt + "）";
                        list.Add(line);
                    }
                    return list;
                }

                string[] lines = body.Replace("\r\n", "\n").Replace('\r', '\n').Split('\n');
                for (int i = 0; i < lines.Length; i++)
                {
                    string ln = lines[i].Trim();
                    if (ln.Length == 0) continue;
                    if (ln.IndexOf("<html", StringComparison.OrdinalIgnoreCase) >= 0) { err = L.T("活动接口返回的是网页"); return new List<string>(); }
                    list.Add(ln);
                }
                if (list.Count == 0) err = L.T("活动接口没有内容");
                return list;
            }
            catch (Exception ex) { err = ex.Message; return new List<string>(); }
        }

        // ── 在线活动（带配图 / 超链接的滚动浮窗广告，发布台「活动管理」维护） ──
        /// <summary>启动器自己的活动清单（发布台推到 astra-launcher 仓）。</summary>
        public const string DefaultActivityUrl = "https://raw.githubusercontent.com/shitaitai/astra-launcher/main/activity.json";

        /// <summary>按优先顺序给出活动源候选地址：单独配置 → 二源派生 → 启动器活动清单，raw 地址再补一个 ghproxy 镜像。</summary>
        public static List<string> ActivityUrls(Settings st)
        {
            // 先直连：启动器自己的活动清单排第一（发布台活动管理推到这儿），再是二源自带的 activity.json；
            // 都失败才走 ghproxy 镜像（镜像对 404 的文件很慢，放最后）
            List<string> direct = new List<string>();
            direct.Add(DefaultActivityUrl);
            string a = ActivityUrl(st);
            if (!string.IsNullOrEmpty(a) && !direct.Contains(a)) direct.Add(a);
            List<string> all = new List<string>();
            for (int i = 0; i < direct.Count; i++) if (!all.Contains(direct[i])) all.Add(direct[i]);
            for (int i = 0; i < direct.Count; i++)
            {
                string u = direct[i];
                if (u.StartsWith("https://raw.githubusercontent.com/", StringComparison.OrdinalIgnoreCase))
                {
                    string m = "https://ghproxy.net/" + u;
                    if (!all.Contains(m)) all.Add(m);
                }
            }
            return all;
        }

        private static string JStr(Dictionary<string, object> d, params string[] keys)
        {
            if (d == null) return "";
            for (int i = 0; i < keys.Length; i++)
            {
                object v;
                if (d.TryGetValue(keys[i], out v) && v != null) return Convert.ToString(v);
            }
            return "";
        }

        /// <summary>解析 activity.json：{schema,updated,items:[{Id,Title,Text,Image,Link,LinkText,Kind,Enabled}]}，
        /// 也兼容老式数组 [{title,desc,date}] 与一行一条的纯文本。</summary>
        public static List<ActivityItem> ParseActivity(string body)
        {
            List<ActivityItem> list = new List<ActivityItem>();
            if (string.IsNullOrEmpty(body)) return list;
            string t = body.Trim();
            if (t.StartsWith("{") || t.StartsWith("["))
            {
                try
                {
                    JavaScriptSerializer js = new JavaScriptSerializer();
                    js.MaxJsonLength = 8 * 1024 * 1024;
                    object root = js.DeserializeObject(t);
                    object arrObj = root;
                    Dictionary<string, object> doc = root as Dictionary<string, object>;
                    if (doc != null)
                    {
                        object iv;
                        if (doc.TryGetValue("items", out iv)) arrObj = iv;
                    }
                    IEnumerable arr = arrObj as IEnumerable;
                    if (arr != null && !(arrObj is string))
                    {
                        foreach (object o in arr)
                        {
                            Dictionary<string, object> d = o as Dictionary<string, object>;
                            if (d == null)
                            {
                                string line = Convert.ToString(o);
                                if (!string.IsNullOrEmpty(line)) list.Add(new ActivityItem { Title = line, Text = "" });
                                continue;
                            }
                            ActivityItem it = new ActivityItem();
                            it.Id = JStr(d, "Id", "id");
                            it.Title = JStr(d, "Title", "title");
                            it.Text = JStr(d, "Text", "text", "desc", "description");
                            it.Image = JStr(d, "Image", "image", "img");
                            it.Link = JStr(d, "Link", "link", "url");
                            it.LinkText = JStr(d, "LinkText", "linkText");
                            it.Kind = JStr(d, "Kind", "kind");
                            if (it.Kind.Length == 0) it.Kind = "ad";
                            if (it.LinkText.Length == 0) it.LinkText = L.T("查看详情");
                            object ev;
                            bool en = true;
                            if (d.TryGetValue("Enabled", out ev) || d.TryGetValue("enabled", out ev))
                            {
                                if (ev is bool) en = (bool)ev;
                                else if (ev != null) { string es = Convert.ToString(ev).Trim().ToLower(); en = !(es == "false" || es == "0" || es == "no"); }
                            }
                            it.Enabled = en;
                            string dt = JStr(d, "date", "Date");
                            if (!string.IsNullOrEmpty(dt) && it.Text.Length > 0 && it.Text.IndexOf(dt) < 0) it.Text = it.Text + "（" + dt + "）";
                            if (!en) continue;
                            if (string.IsNullOrEmpty(it.Title) && string.IsNullOrEmpty(it.Text)) continue;
                            if (it.Title.Length == 0) it.Title = it.Text;
                            list.Add(it);
                        }
                        return list;
                    }
                }
                catch { /* 落到纯文本解析 */ }
            }
            string[] lines = t.Replace("\r\n", "\n").Replace('\r', '\n').Split('\n');
            for (int i = 0; i < lines.Length; i++)
            {
                string ln = lines[i].Trim();
                if (ln.Length == 0) continue;
                if (ln.IndexOf("<html", StringComparison.OrdinalIgnoreCase) >= 0) return new List<ActivityItem>();
                list.Add(new ActivityItem { Title = ln, Text = "" });
            }
            return list;
        }

        /// <summary>拉活动（带配图/超链接版本）：依次试各个候选地址，谁先成功用谁。</summary>
        public static List<ActivityItem> FetchActivityItems(Settings st, out string err)
        {
            err = null;
            List<string> urls = ActivityUrls(st);
            string lastErr = null;
            for (int i = 0; i < urls.Count; i++)
            {
                try
                {
                    try { ServicePointManager.SecurityProtocol |= SecurityProtocolType.Tls12; } catch { }
                    HttpWebRequest req = (HttpWebRequest)WebRequest.Create(urls[i]);
                    req.Method = "GET";
                    req.Timeout = 8000;
                    req.ReadWriteTimeout = 8000;
                    req.UserAgent = "Mozilla/5.0 ZOGOS-Launcher/" + Log.Version;
                    req.Accept = "application/json,text/plain,*/*";
                    string body;
                    using (HttpWebResponse resp = (HttpWebResponse)req.GetResponse())
                    using (Stream s = resp.GetResponseStream())
                    using (StreamReader sr = new StreamReader(s, Encoding.UTF8))
                        body = sr.ReadToEnd();
                    List<ActivityItem> list = ParseActivity(body);
                    if (list != null && list.Count > 0) return list;
                    lastErr = L.T("活动接口没有内容");
                }
                catch (WebException we)
                {
                    HttpWebResponse hr = we.Response as HttpWebResponse;
                    lastErr = hr != null ? ("HTTP " + (int)hr.StatusCode + " " + hr.StatusDescription) : we.Message;
                }
                catch (Exception ex) { lastErr = ex.Message; }
            }
            err = lastErr == null ? L.T("活动暂时拉不到") : lastErr;
            return new List<ActivityItem>();
        }
    }
}
