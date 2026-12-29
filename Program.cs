using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Reflection;
using System.Text;
using System.Threading;
using System.Windows.Forms;

namespace Zogos
{
    public static class Program
    {
        [System.Runtime.InteropServices.DllImport("winmm.dll")]
        private static extern uint timeBeginPeriod(uint ms);
        [System.Runtime.InteropServices.DllImport("winmm.dll")]
        private static extern uint timeEndPeriod(uint ms);

        [STAThread]
        public static void Main(string[] args)
        {
            Boot.Mark("main");
            // 把系统计时器精度提到 1ms：否则 WinForms Timer 的 16ms 会被系统量化到 ~25ms，
            // 动画最多只有 40fps（这是 60fps 上不去的真凶，而不是绘制太慢）。
            // ★ TLS：.NET Framework 4.0 目标默认只开到 TLS1.0，连 Steam 会直接
            //   SecureChannelFailure（实测）。这里强制打开 TLS1.2/1.1。
            try
            {
                System.Net.ServicePointManager.SecurityProtocol =
                    (System.Net.SecurityProtocolType)3072 | (System.Net.SecurityProtocolType)768 | System.Net.SecurityProtocolType.Tls;
            }
            catch { }

            bool hp = timeBeginPeriod(1) == 0;
            try
            {
                Application.EnableVisualStyles();
                Application.SetCompatibleTextRenderingDefault(false);
                Boot.Mark("visual-styles");

                string launcherDir = Application.StartupPath;
            string appData = null, rootOverride = null, targetOverride = null, shotDir = null, smokeDir = null, susuDir = null;
            bool accelTest = false;
            bool rimcrow = false;
            string wsearch = null;
            string wdownload = null;
            string fprobe = null, fbuild = null, fdest = null, fout = null, fscore = null, ushot = null, ucheck = null, uurl = null, ulocal = null;
            string perfdemo = null, alertshot = null, bootTiming = null, bootLog = null, feedShot = null, guildShot = null, gateShot = null;
            for (int i = 0; i < args.Length; i++)
            {
                string a = args[i];
                if (a == "--root" && i + 1 < args.Length) rootOverride = args[++i];
                else if (a == "--target" && i + 1 < args.Length) targetOverride = args[++i];
                else if (a == "--appdata" && i + 1 < args.Length) appData = args[++i];
                else if (a == "--shot" && i + 1 < args.Length) shotDir = args[++i];
                else if (a == "--susu" && i + 1 < args.Length) susuDir = args[++i];
                else if (a == "--smoke" && i + 1 < args.Length) smokeDir = args[++i];
                else if (a == "--accel") accelTest = true;
                else if (a == "--wsearch" && i + 1 < args.Length) wsearch = args[++i];
                else if (a == "--wdownload" && i + 1 < args.Length) wdownload = args[++i];
                else if (a == "--rimcrow") rimcrow = true;
                else if (a == "--foreign-probe" && i + 1 < args.Length) fprobe = args[++i];
                else if (a == "--foreign-build" && i + 1 < args.Length) fbuild = args[++i];
                else if (a == "--dest" && i + 1 < args.Length) fdest = args[++i];
                else if (a == "--out" && i + 1 < args.Length) fout = args[++i];
                else if (a == "--fscore" && i + 1 < args.Length) fscore = args[++i];
                else if (a == "--update-shot" && i + 1 < args.Length) ushot = args[++i];
                else if (a == "--update-check" && i + 1 < args.Length) ucheck = args[++i];
                else if (a == "--url" && i + 1 < args.Length) uurl = args[++i];
                else if (a == "--local" && i + 1 < args.Length) ulocal = args[++i];
                else if (a == "--perf-demo" && i + 1 < args.Length) perfdemo = args[++i];
                else if (a == "--alert-shot" && i + 1 < args.Length) alertshot = args[++i];
                else if (a == "--boot-timing" && i + 1 < args.Length) bootTiming = args[++i];
                else if (a == "--boot-log" && i + 1 < args.Length) bootLog = args[++i];
                else if (a == "--feed-shot" && i + 1 < args.Length) feedShot = args[++i];
                else if (a == "--guild-shot" && i + 1 < args.Length) guildShot = args[++i];
                else if (a == "--gate-shot" && i + 1 < args.Length) gateShot = args[++i];
            }
            if (appData == null) appData = AppDataDir();

            Settings st = Settings.Load(appData);
            Boot.Mark("settings");
            try { P3.ApplyTheme(st.ThemeIndex); } catch { }   // 配色四档对所有版本生效，主页点白板即可换
            Boot.Mark("theme");
            PackContext ctx = PackContext.Detect(launcherDir, st, rootOverride, targetOverride, appData);
            Boot.Mark("pack-context");
            Log.Init(ctx.SettingsDir);
            Boot.Mark("log-init");
            try
            {
                if (!string.IsNullOrEmpty(ctx.Root)) { st.Root = ctx.Root; st.Save(); }
            }
            catch { }
            // 旧版（≤5.1.1）定制订单没发出去却扣了耐久：升级后一次性补回
            try { SecondGate.RefundLostOrdersOnce(); } catch { }
            // 每个版本的更新补发：仿制钥匙卡耐久补满（每个补发标记只补一次）
            try { SecondGate.GrantUpdateGiftOnce(); } catch { }

            Application.ThreadException += delegate(object s, ThreadExceptionEventArgs e)
            {
                Log.Error("界面线程未处理异常", e.Exception);
                MessageBox.Show("启动器遇到问题：" + e.Exception.Message + "\n\n日志：" + (Log.FilePath == null ? "(无)" : Log.FilePath),
                    "糖水限定装「Astra典藏版」缘神启动器", MessageBoxButtons.OK, MessageBoxIcon.Error);
            };
            AppDomain.CurrentDomain.UnhandledException += delegate(object s, UnhandledExceptionEventArgs e)
            {
                Exception ex = e.ExceptionObject as Exception;
                Log.Error("未处理异常", ex);
            };

            // 自测用：--rimcrow 找一遍 RimCrow 并把路径写进它的配置，结果写 appdata\rimcrow.txt
            if (rimcrow)
            {
                StringBuilder sb = new StringBuilder();
                string rex = null;
                try { rex = RimCrow.FindExe(st, ctx); } catch (Exception ex) { sb.AppendLine("findEx=" + ex.Message); }
                sb.AppendLine("exe=" + rex);
                sb.AppendLine("gameDir=" + ctx.GameDir);
                sb.AppendLine("saveData=" + ctx.SaveDataDir);
                sb.AppendLine("version=" + ctx.GameVersion);
                if (!string.IsNullOrEmpty(rex))
                {
                    string rmsg;
                    bool rok = false;
                    try { rok = RimCrow.Configure(rex, ctx, out rmsg); }
                    catch (Exception ex) { rmsg = "EX " + ex.Message; }
                    sb.AppendLine("configure=" + rok);
                    sb.AppendLine("msg=" + rmsg);
                }
                try { File.WriteAllText(Path.Combine(appData, "rimcrow.txt"), sb.ToString(), Encoding.UTF8); } catch { }
                return;
            }

            // 自测用：--update-check <out.txt> [--url 清单地址] [--local 假装的本机版本]
            if (!string.IsNullOrEmpty(ucheck))
            {
                StringBuilder ub = new StringBuilder();
                string url = string.IsNullOrEmpty(uurl) ? st.UpdateUrl : uurl;
                string local = string.IsNullOrEmpty(ulocal) ? Log.Version : ulocal;
                UpdateInfo ui = Updater.Check(url, 10000);
                ub.AppendLine("url=" + url);
                ub.AppendLine("local=" + local);
                ub.AppendLine("ok=" + ui.Ok);
                ub.AppendLine("error=" + ui.Error);
                ub.AppendLine("version=" + ui.Version);
                ub.AppendLine("exe=" + ui.Url);
                ub.AppendLine("size=" + ui.Size + "  (" + ui.SizeText() + ")");
                ub.AppendLine("sha256=" + ui.Sha256);
                ub.AppendLine("date=" + ui.Date);
                ub.AppendLine("minVersion=" + ui.MinVersion);
                ub.AppendLine("newer=" + ui.IsNewer(local));
                ub.AppendLine("downloadDir=" + Updater.Dir());
                ub.AppendLine("changelog=" + (ui.Changelog.Length > 400 ? ui.Changelog.Substring(0, 400) : ui.Changelog));
                try { File.WriteAllText(ucheck, ub.ToString(), new UTF8Encoding(false)); } catch { }
                return;
            }

            // 自测用：--update-shot <PNG 路径> 把检查更新窗的四种状态画出来
            if (!string.IsNullOrEmpty(ushot))
            {
                UpdateForm.SaveShots(ushot);
                return;
            }

            // 自测用：--alert-shot <目录> 把新的自绘告警窗画出来（错误态 + 警告态）
            if (!string.IsNullOrEmpty(alertshot))
            {
                AlertShots(alertshot);
                return;
            }

            // 自测用：--perf-demo <目录> 走真实的 PerfStart/MonitorProcess 路径，
            // 被监控进程用 cmd.exe 代替（不真的加载 187 个模组），出运行中/退出两张图
            if (!string.IsNullOrEmpty(perfdemo))
            {
                PerfDemo(ctx, st, perfdemo);
                return;
            }

            // 自测用：--fscore <PNG 路径> 把野包体检卡（正常态 + 无法兼容态）画出来，用于视觉验收
            if (!string.IsNullOrEmpty(fscore))
            {
                ForeignLayout demo = new ForeignLayout();
                demo.Ok = true;
                demo.Name = "红桃整合包·热门篇V3.0";
                demo.Bytes = 5557745476L;
                demo.Entries = 165493;
                demo.RootPrefix = "红桃整合包·热门篇V3.0";
                demo.ModsPrefix = "红桃整合包·热门篇V3.0\\RimWorld-v1.7.5028 Hot V3.0\\Mods";
                demo.GamePrefix = "红桃整合包·热门篇V3.0\\RimWorld-v1.7.5028 Hot V3.0";
                demo.SortEntry = "红桃整合包·热门篇V3.0\\排序文件\\红桃整合包·热门篇V3.0.rml";
                demo.AboutCount = 255;
                demo.ModDirs = 253;
                demo.HasGameBody = true;
                demo.VersionGuess = "1.7.5028";
                demo.ExeCount = 3;
                demo.SourceCount = 412;
                demo.PidCount = 0;
                demo.SevenZip = "C:\\Program Files\\7-Zip\\7z.exe";
                demo.TopDirs.Add("红桃整合包·热门篇V3.0");

                ForeignScore sc = ForeignScore.Evaluate(demo, true, "1.7.5028");
                SaveScoreCard(new ForeignScoreForm(demo, sc, true), fscore, "");

                ForeignLayout bad = new ForeignLayout();
                bad.Name = "某整合包·合集版";
                bad.Bytes = 734003200L;
                bad.Entries = 5120;
                bad.Reason = "包里没有找到可用的 Mods 目录（没有 About\\About.xml 的模组）";
                bad.TopDirs.Add("某整合包");
                bad.TopDirs.Add("说明");
                bad.TopDirs.Add("SomeMods");
                ForeignScore bs = ForeignScore.Evaluate(bad, false, "");
                SaveScoreCard(new ForeignScoreForm(bad, bs, false), fscore, "_blocked");
                return;
            }

            // 自测用：--foreign-probe <包路径> 只探测结构；--foreign-build <包路径> --dest <目录> 真跑一遍导入
            if (!string.IsNullOrEmpty(fprobe) || !string.IsNullOrEmpty(fbuild))
            {
                StringBuilder fb = new StringBuilder();
                // 长流程自测：每步实时落盘，进程被打断也能看出死在哪一步
                StreamWriter fw = null;
                try { fw = new StreamWriter(fout, false, new UTF8Encoding(false)); fw.AutoFlush = true; } catch { }
                Action<string> spill = delegate(string line)
                {
                    if (fw == null) return;
                    try { fw.WriteLine(line); } catch { }
                };
                string target = !string.IsNullOrEmpty(fbuild) ? fbuild : fprobe;
                spill("start build=" + fbuild + " probe=" + fprobe + " dest=" + fdest);
                ForeignLayout lay = null;
                try { lay = ForeignPack.Probe(target); }
                catch (Exception ex) { fb.AppendLine("ex=" + ex.Message); }
                if (lay != null)
                {
                    fb.AppendLine("ok=" + lay.Ok);
                    fb.AppendLine("reason=" + lay.Reason);
                    fb.AppendLine("archive=" + lay.Archive);
                    fb.AppendLine("bytes=" + lay.Bytes);
                    fb.AppendLine("entries=" + lay.Entries);
                    fb.AppendLine("root=" + lay.RootPrefix);
                    fb.AppendLine("mods=" + lay.ModsPrefix);
                    fb.AppendLine("game=" + lay.GamePrefix);
                    fb.AppendLine("config=" + lay.ConfigEntry);
                    fb.AppendLine("sort=" + lay.SortEntry);
                    fb.AppendLine("about=" + lay.AboutCount);
                    fb.AppendLine("body=" + lay.HasGameBody);
                    fb.AppendLine("ver=" + lay.VersionGuess);
                    fb.AppendLine("sevenzip=" + lay.SevenZip);
                    fb.AppendLine("topdirs=" + string.Join(" | ", lay.TopDirs.ToArray()));
                    fb.AppendLine();
                    fb.Append(lay.Describe());
                    fb.AppendLine();

                    if (lay.Ok && !string.IsNullOrEmpty(fbuild))
                    {
                        List<string> failed = new List<string>();
                        string err;
                        string root = ForeignPack.Build(lay, fdest, "", ctx.Root, delegate(string m)
                        {
                            fb.AppendLine("[p] " + m);
                            spill("[p] " + m);
                        }, failed, out err);
                        fb.AppendLine("built=" + root);
                        fb.AppendLine("buildErr=" + err);
                        fb.AppendLine("failed=" + failed.Count);
                        spill("built=" + root);
                        spill("buildErr=" + err);
                        spill("failed=" + failed.Count);
                    }
                    else if (!lay.Ok)
                    {
                        string md;
                        string json = ForeignPack.SaveReport(lay, out md);
                        fb.AppendLine("report=" + json);
                        string umsg;
                        bool up = ForeignPack.Upload(st.ReportUrl, json, md, out umsg);
                        fb.AppendLine("upload=" + up + " " + umsg);
                    }
                }
                try
                {
                    string of = string.IsNullOrEmpty(fout) ? Path.Combine(appData, "foreign.txt") : fout;
                    File.WriteAllText(of, fb.ToString(), Encoding.UTF8);
                }
                catch { }
                try { if (fw != null) fw.Close(); } catch { }
                return;
            }

            // 自测用：--wdownload <工坊id> 走一遍「订阅并下载到 Mods」，结果写 appdata\wdownload.txt
            if (!string.IsNullOrEmpty(wdownload))
            {                StringBuilder lg = new StringBuilder();
                string dests = null, werr = null;
                bool ok = false;
                try
                {
                    ok = WorkshopClient.DownloadById(st, ctx, wdownload, false,
                        delegate(string m) { lg.AppendLine("[p] " + m); try { Log.Info("[wd] " + m); } catch { } },
                        out dests, out werr);
                }
                catch (Exception ex) { werr = "EX " + ex.Message; }
                try
                {
                    File.WriteAllText(Path.Combine(appData, "wdownload.txt"),
                        "ok=" + ok + "\r\ndests=" + dests + "\r\nerr=" + werr + "\r\n" + lg, Encoding.UTF8);
                }
                catch { }
                return;
            }

            // 自测用：--wsearch <关键词> 只跑一遍工坊搜索，把结果写进 appdata\wsearch.txt
            if (!string.IsNullOrEmpty(wsearch))
            {
                StringBuilder sb = new StringBuilder();
                try
                {
                    string err, backend;
                    int total;
                    List<WorkshopItem> items = WorkshopClient.SearchAuto(st, wsearch, "", false,
                        ctx.ModsDir, wsearch, out err, out backend, out total);
                    sb.AppendLine("query=" + wsearch);
                    sb.AppendLine("backend=" + backend);
                    sb.AppendLine("total=" + total);
                    sb.AppendLine("count=" + (items == null ? 0 : items.Count));
                    sb.AppendLine("err=" + err);
                    if (items != null)
                    {
                        for (int i = 0; i < items.Count && i < 12; i++)
                        {
                            WorkshopItem it = items[i];
                            sb.AppendLine("- [" + it.Id + "] " + it.Title + "  订阅=" + it.Subscriptions
                                + "  " + (it.PreviewUrl == null ? "" : it.PreviewUrl));
                        }
                    }
                }
                catch (Exception ex) { sb.AppendLine("EXCEPTION " + ex.Message); }
                try { File.WriteAllText(Path.Combine(appData, "wsearch.txt"), sb.ToString(), Encoding.UTF8); } catch { }
                return;
            }

            // 自测用：--accel 只跑一遍自动加速流程，把结果写进 appdata\accel_test.txt
            if (accelTest)
            {
                Accel.Result ar = Accel.Ensure(20, delegate(string m) { try { Log.Info("[accel] " + m); } catch { } });
                try
                {
                    File.WriteAllText(Path.Combine(appData, "accel_test.txt"),
                        (ar.Ready ? "READY" : "FAIL") + "\r\nroute=" + ar.Route + "\r\nproxy=" + ar.Proxy + "\r\nmsg=" + ar.Message,
                        Encoding.UTF8);
                }
                catch { }
                return;
            }

            if (!File.Exists(ctx.GameExe) && string.IsNullOrEmpty(shotDir) && string.IsNullOrEmpty(smokeDir))
            {
                Log.Warn("启动器旁边没有找到游戏主程序，准备让玩家手动选择整合包目录");
                DialogResult dr = MessageBox.Show(
                    "没有在启动器所在目录找到 RimWorld 整合包。\n\n"
                    + "启动器所在目录：\n" + launcherDir + "\n\n"
                    + "请把本启动器（Astra5.1A年度版.exe）放到整合包文件夹里，\n"
                    + "也就是和 RimWorld、Config、排序文件 这几个文件夹放在一起。\n\n"
                    + "是否现在手动选择整合包文件夹？",
                    "糖水限定装「Astra典藏版」缘神启动器", MessageBoxButtons.YesNo, MessageBoxIcon.Warning);

                if (dr == DialogResult.Yes)
                {
                    using (FolderBrowserDialog d = new FolderBrowserDialog())
                    {
                        d.Description = "选择整合包文件夹（里面要有 RimWorld 文件夹）";
                        if (d.ShowDialog() == DialogResult.OK)
                        {
                            rootOverride = d.SelectedPath;
                            p_rootOverride = rootOverride;
                            ctx = PackContext.Detect(launcherDir, st, rootOverride, targetOverride, appData);
                            Log.Info("玩家手动选择整合包目录: " + ctx.Root);
                        }
                    }
                }
            }

            if (!string.IsNullOrEmpty(susuDir))
            {
                SusuShots(susuDir);
                return;
            }

            if (!string.IsNullOrEmpty(smokeDir))
            {
                SmokeTest(ctx, st, smokeDir);
                return;
            }

            if (!string.IsNullOrEmpty(shotDir))
            {
                ShotPages(ctx, st, shotDir);
                return;
            }

            // 自测用：--feed-shot <png> 把「二源通道」的详情页截出来（核对极简包直链按钮在不在）
            if (!string.IsNullOrEmpty(feedShot))
            {
                FeedShot(feedShot, st, ctx);
                return;
            }

            // 自测用：--guild-shot <dir> 截冒险者工会大厅 / 整合包菜单 / 新手引导几屏，供视觉验收
            if (!string.IsNullOrEmpty(guildShot))
            {
                GuildTourShots(guildShot, ctx, st);
                return;
            }

            // 自测用：--gate-shot <dir> 截资源页门厅（含在线活动滚动浮窗广告），供视觉验收
            if (!string.IsNullOrEmpty(gateShot))
            {
                GateShot(gateShot, ctx, st);
                return;
            }

            Boot.Mark("before-form");
            MainForm form = new MainForm(ctx, st);
            Boot.Mark("form-created");

            // 自测用：--boot-timing <txt> 记录启动各阶段耗时，首帧后写文件并退出
            if (!string.IsNullOrEmpty(bootTiming))
            {
                Boot.Enabled = true;
                Boot.OutFile = bootTiming;
                try { Environment.SetEnvironmentVariable("ZOGOS_BOOT_TIMING", "1"); } catch { }
                Boot.Mark("before-show");
                form.Show();
                Boot.Mark("show-returned");     // 窗口已可见
                Application.DoEvents();
                Boot.Mark("doevents-1");
                form.Refresh();                  // 强制首帧真绘制
                Boot.Mark("refresh-done");
                Application.DoEvents();
                Boot.Mark("doevents-2");
                System.Threading.Thread.Sleep(600);
                Application.DoEvents();
                Boot.Mark("settled");
                Boot.Dump();
                try { form.Close(); } catch { }
                return;
            }

            // 自测用：--boot-log <txt> 走真实 Application.Run 路径，8 秒后自动退出并落盘打点
            if (!string.IsNullOrEmpty(bootLog))
            {
                Boot.Enabled = true;
                Boot.OutFile = bootLog;
                System.Windows.Forms.Timer bt = new System.Windows.Forms.Timer();
                bt.Interval = 8000;
                bt.Tick += delegate(object s3, EventArgs e3)
                {
                    bt.Stop(); bt.Dispose();
                    Boot.Mark("auto-exit");
                    Boot.Dump();
                    try { form.Close(); } catch { }
                };
                bt.Start();
            }

            Application.Run(form);
            }
            finally
            {
                if (hp) timeEndPeriod(1);
            }
        }

        /// <summary>把体检卡画成 PNG（不弹窗，供自动视觉验收）。</summary>
        private static void SaveScoreCard(Zogos.ForeignScoreForm f, string path, string suffix)
        {
            try
            {
                string p = suffix.Length == 0 ? path : Path.Combine(Path.GetDirectoryName(path),
                    Path.GetFileNameWithoutExtension(path) + suffix + Path.GetExtension(path));
                f.CreateControl();
                using (Bitmap b = new Bitmap(f.ClientSize.Width, f.ClientSize.Height))
                {
                    f.DrawToBitmap(b, new Rectangle(0, 0, b.Width, b.Height));
                    b.Save(p, ImageFormat.Png);
                }
            }
            catch (Exception ex) { try { File.AppendAllText(Path.Combine(Path.GetTempPath(), "fscore_err.txt"), ex.Message + "\r\n"); } catch { } }
            finally { try { f.Dispose(); } catch { } }
        }

        public static void Tr(string dir, string msg)
        {
            try { File.AppendAllText(Path.Combine(dir, "trace.txt"), DateTime.Now.ToString("HH:mm:ss.fff") + "  " + msg + Environment.NewLine, new UTF8Encoding(true)); }
            catch { }
        }

        private static string p_rootOverride;

        public static string AppDataDir()
        {
            return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "ZOGOS创世神启动器");
        }

        /// <summary>无窗口自检：构建界面、切换每个页面、导出控件坐标，用于自动验证布局。</summary>
        /// <summary>把苏苏窗口在几个对话节点上渲染成 PNG，用于自动检查排版与换图。</summary>
        public static void SusuShots(string dir)
        {
            try { if (!Directory.Exists(dir)) Directory.CreateDirectory(dir); } catch { }
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Tr(dir, "SusuShots 开始");
            SusuWindow w = null;
            try { w = new SusuWindow(); Tr(dir, "构造完成 " + w.Width + "x" + w.Height); }
            catch (Exception ex) { Tr(dir, "构造失败: " + ex.GetType().Name + " :: " + ex.Message); return; }
            // 不创建窗口，直接画到位图（避免任何窗口过程层面的不确定因素）
            string[] nods = new string[] { "hub", "diag", "vram", "toc", "s0", "end" };
            for (int i = 0; i < nods.Length; i++)
            {
                try
                {
                    Tr(dir, "节点 " + nods[i] + " 开始");
                    w.StartAt(nods[i]);
                    Tr(dir, "节点 " + nods[i] + " StartAt 完成");
                    w.FinishTypingNow();
                    using (Bitmap b = new Bitmap(w.Width, w.Height))
                    {
                        using (Graphics g = Graphics.FromImage(b)) w.RenderTo(g);
                        b.Save(Path.Combine(dir, "susu_" + nods[i] + ".png"), ImageFormat.Png);
                        Tr(dir, "节点 " + nods[i] + " 已保存");
                    }
                }
                catch (Exception ex) { Tr(dir, "节点 " + nods[i] + " 失败: " + ex.Message); }
            }
            try { w.Dispose(); } catch { }
        }

        public static void SmokeTest(PackContext ctx, Settings st, string dir)
        {
            try { if (!Directory.Exists(dir)) Directory.CreateDirectory(dir); }
            catch (Exception ex) { Tr(dir, "无法创建目录: " + ex.Message); return; }

            Tr(dir, "SmokeTest 开始");
            MainForm form = new MainForm(ctx, st);
            Tr(dir, "MainForm 构造完成");
            form.CreateControl();
            Application.DoEvents();
            Tr(dir, "句柄创建完成");
            try { Image _lg = AppLogo.Get(); Tr(dir, "界面图标 = " + (_lg == null ? "未加载(会用渐变+创字)" : (_lg.Width + "x" + _lg.Height))); } catch { }

            try
            {
                MethodInfo onLoaded = typeof(MainForm).GetMethod("OnLoaded", BindingFlags.NonPublic | BindingFlags.Instance);
                if (onLoaded != null) { onLoaded.Invoke(form, null); Tr(dir, "OnLoaded 已执行"); }
                Application.DoEvents();
                System.Threading.Thread.Sleep(1500);
                Application.DoEvents();
                Tr(dir, "等待后台索引完成");
            }
            catch (Exception ex) { Tr(dir, "OnLoaded 异常: " + ex.GetType().Name + " :: " + (ex.InnerException != null ? ex.InnerException.Message : ex.Message)); }

            MethodInfo doLayout = typeof(MainForm).GetMethod("DoLayout", BindingFlags.NonPublic | BindingFlags.Instance);
            MethodInfo switchPage = typeof(MainForm).GetMethod("SwitchPage", BindingFlags.NonPublic | BindingFlags.Instance);
            StringBuilder all = new StringBuilder();

            int pageCount = Edition.Sponsor ? 7 : 6;
            for (int p = 0; p < pageCount; p++)
            {
                try
                {
                    if (switchPage != null) switchPage.Invoke(form, new object[] { p });
                    if (doLayout != null) doLayout.Invoke(form, null);
                    Application.DoEvents();
                    all.AppendLine("############ 页面 " + p + " ############");
                    StringBuilder sb = new StringBuilder();
                    Action<Control, int> dump = null;
                    dump = delegate(Control c, int d)
                    {
                        if (c == null) return;
                        sb.Append(new string(' ', d * 2));
                        sb.Append(c.GetType().Name).Append("  ").Append(c.Bounds.ToString());
                        sb.Append(c.Visible ? "  [可见]" : "  [隐藏]");
                        if (c.Text != null && c.Text.Length > 0)
                            sb.Append("  ").Append(c.Text.Replace("\r", " ").Replace("\n", " "));
                        sb.AppendLine();
                        for (int i = 0; i < c.Controls.Count; i++) dump(c.Controls[i], d + 1);
                    };
                    dump(form, 0);

                    StringBuilder ov = new StringBuilder();
                    FieldInfo sfld = typeof(Control).GetField("state", BindingFlags.NonPublic | BindingFlags.Instance);
                    Func<Control, bool> ownVis = delegate(Control c)
                    {
                        if (sfld == null) return c.Visible;
                        try { return (((int)sfld.GetValue(c)) & 2) != 0; } catch { return c.Visible; }
                    };
                    Action<Control> scan = null;
                    scan = delegate(Control parent)
                    {
                        for (int i = 0; i < parent.Controls.Count; i++)
                        {
                            Control ci = parent.Controls[i];
                            if (!ownVis(ci)) continue;
                            for (int j = i + 1; j < parent.Controls.Count; j++)
                            {
                                Control cj = parent.Controls[j];
                                if (!ownVis(cj)) continue;
                                Rectangle rr = Rectangle.Intersect(ci.Bounds, cj.Bounds);
                                if (rr.Width > 2 && rr.Height > 2)
                                    ov.AppendLine("    " + ci.GetType().Name + "[" + (ci.Text == null ? "" : ci.Text) + "] " + ci.Bounds + " <-> " + cj.GetType().Name + "[" + (cj.Text == null ? "" : cj.Text) + "] " + cj.Bounds);
                            }
                        }
                        for (int i = 0; i < parent.Controls.Count; i++) scan(parent.Controls[i]);
                    };
                    scan(form);
                    if (ov.Length > 0) { all.AppendLine("  !! 同级控件重叠（上层会把下层刷掉）："); all.Append(ov.ToString()); }
                    Tr(dir, "页面 " + p + " 重叠字符数=" + ov.Length);

                    try
                    {
                        FieldInfo frp = typeof(MainForm).GetField("_rightPanel", BindingFlags.NonPublic | BindingFlags.Instance);
                        Control rp = frp == null ? null : (frp.GetValue(form) as Control);
                        if (rp != null)
                        {
                            Control hit = rp.GetChildAtPoint(new Point(474 + 64, 12 + 15));
                            Tr(dir, "页面 " + p + " 赞助按钮处最上层 = " + (hit == null ? "(null)" : (hit.GetType().Name + " / " + hit.Text)));
                        }
                    }
                    catch (Exception ex) { Tr(dir, "z序探测失败: " + ex.Message); }
                    all.Append(sb.ToString());
                    Tr(dir, "页面 " + p + " 布局完成");
                }
                catch (Exception ex)
                {
                    Exception e2 = ex;
                    while (e2.InnerException != null) e2 = e2.InnerException;
                    all.AppendLine("页面 " + p + " 失败: " + e2.GetType().Name + " :: " + e2.Message);
                    all.AppendLine(e2.StackTrace);
                    Tr(dir, "页面 " + p + " 失败: " + e2.GetType().Name + " :: " + e2.Message);
                }
            }

            // ---- 热切换主题自检 ----
            try
            {
                MethodInfo pk = typeof(MainForm).GetMethod("PickTheme", BindingFlags.NonPublic | BindingFlags.Instance);
                if (pk != null)
                {
                    pk.Invoke(form, new object[] { 1 });
                    Application.DoEvents();
                    if (doLayout != null) doLayout.Invoke(form, null);
                    Application.DoEvents();
                    Tr(dir, "热切换主题成功: Accent=" + Pal.Accent.R + "," + Pal.Accent.G + "," + Pal.Accent.B
                        + "  ThemeIndex=" + Pal.ThemeIndex + "  子控件数=" + form.Controls.Count);
                    StringBuilder sb3 = new StringBuilder();
                    Action<Control, int> dump3 = null;
                    dump3 = delegate(Control c, int d)
                    {
                        if (c == null) return;
                        sb3.Append(new string((char)32, d * 2)).Append(c.GetType().Name).Append("  ").Append(c.Bounds.ToString()).AppendLine();
                        for (int i = 0; i < c.Controls.Count; i++) dump3(c.Controls[i], d + 1);
                    };
                    dump3(form, 0);
                    all.AppendLine("===== 热切换主题到「" + Pal.ThemeNames[1] + "」后 =====");
                    all.Append(sb3.ToString());
                }
            }
            catch (Exception ex)
            {
                Exception e3 = ex;
                while (e3.InnerException != null) e3 = e3.InnerException;
                Tr(dir, "热切换主题失败: " + e3.GetType().Name + " :: " + e3.Message);
            }

            File.WriteAllText(Path.Combine(dir, "layout_all.txt"), all.ToString(), new UTF8Encoding(true));
            Tr(dir, "layout_all.txt 已写出");
            try { form.Dispose(); } catch { }
            Tr(dir, "SmokeTest 结束");
        }

        /// <summary>把每个页面渲染成 PNG（用于自动化检查界面布局）。</summary>
        /// <summary>
        /// 验收用：真的走 PerfStart + MonitorProcess，只是被监控的进程换成 cmd.exe 计时器，
        /// 免得为了一张截图去加载 187 个模组。出「运行中」「退出后」两张图。
        /// </summary>
        private static void AlertShots(string dir)
        {
            try { if (!Directory.Exists(dir)) Directory.CreateDirectory(dir); }
            catch (Exception ex) { Console.WriteLine("无法创建目录: " + ex.Message); return; }

            // 用真实的崩溃提示原文（就是原来那屏纯文本的来源）
            string demo = L.T("游戏启动后崩了。\r\n\r\n")
                + L.T("退出代码：-1（0xFFFFFFFF）\r\n")
                + L.T("含义：进程被强制结束（可能是被任务管理器或杀软杀掉）\r\n\r\n")
                + L.T("建议按这个顺序排查：\r\n")
                + L.T("① 先换个排序方案试试\r\n")
                + L.T("② 看【日志】页的 Player.log 有没有 ERROR\r\n")
                + L.T("③ 把诊断报告发给社区管理员\r\n");

            AlertForm a = AlertForm.FromMessage(demo, L.T("游戏没能正常启动"), AlertKind.Error);
            a.SubLine = "2026-12-24 12:26  ·  G:\\111hua\\RimWorld";
            a.PrimaryText = L.T("打开日志文件夹");
            a.SecondText = L.T("复制报告路径");
            a.FootNote = L.T("诊断报告已生成：") + "G:\\111hua\\ZOGOS备份\\ZOGOS诊断报告_20261224_121126.txt";
            a.StartPosition = FormStartPosition.Manual;
            a.Location = new Point(0, 0);
            a.Show();
            Application.DoEvents();
            Thread.Sleep(300);
            ShotNow(a, Path.Combine(dir, "alert_crash.png"));
            a.Close();
            Console.WriteLine("alert_crash ok  value=" + a.BigValue + " unit=" + a.BigUnit + " note=" + a.BigNote + " steps=" + a.Steps.Count);

            // 配置写不进去（没有退出码的那种）
            AlertForm b = AlertForm.FromMessage(L.T("替换配置时出错：对路径“G:\\111hua\\RimWorld\\ModsConfig.xml”的访问被拒绝。"),
                L.T("配置没写进去"), AlertKind.Warn);
            b.SubLine = "2026-12-24 12:31  ·  G:\\111hua\\RimWorld";
            b.Steps.Add(L.T("关掉正在运行的 RimWorld，再试一次"));
            b.Steps.Add(L.T("把整合包放到非系统盘，别用 C:\\Program Files"));
            b.Steps.Add(L.T("杀软把 ModsConfig.xml 加白名单"));
            b.PrimaryText = L.T("打开整合包目录");
            b.FootNote = L.T("诊断报告已生成：") + "G:\\111hua\\ZOGOS备份\\ZOGOS诊断报告_20261224_123140.txt";
            b.StartPosition = FormStartPosition.Manual;
            b.Location = new Point(0, 0);
            b.FitHeight();
            b.Show();
            Application.DoEvents();
            Thread.Sleep(300);
            ShotNow(b, Path.Combine(dir, "alert_config.png"));
            b.Close();
            Console.WriteLine("alert_config ok");
        }

        private static void PerfDemo(PackContext ctx, Settings st, string dir)
        {
            try { if (!Directory.Exists(dir)) Directory.CreateDirectory(dir); }
            catch (Exception ex) { Console.WriteLine("无法创建目录: " + ex.Message); return; }

            MainForm form = new MainForm(ctx, st);
            form.StartPosition = FormStartPosition.Manual;
            form.Location = new Point(0, 0);
            form.Show();
            Application.DoEvents();
            Thread.Sleep(400);
            Application.DoEvents();

            System.Diagnostics.Process child = null;
            try
            {
                child = System.Diagnostics.Process.Start("cmd.exe", "/c ping -n 60 127.0.0.1 > nul");
                MethodInfo ps = typeof(MainForm).GetMethod("PerfStart", BindingFlags.NonPublic | BindingFlags.Instance, null, new Type[] { typeof(System.Diagnostics.Process), typeof(bool) }, null);
                ps.Invoke(form, new object[] { child, true });
                FieldInfo fp = typeof(MainForm).GetField("_perfPage", BindingFlags.NonPublic | BindingFlags.Instance);
                PerfPage page = fp == null ? null : fp.GetValue(form) as PerfPage;
                if (page != null)
                {
                    // 别让人以为是真在测游戏
                    page.GameName = "cmd.exe · 验收测试进程";
                    page.ExportDir = Path.Combine(dir, "diag");
                }
                Console.WriteLine("PerfStart done, page=" + (page == null ? "null" : "ok"));

                for (int i = 0; i < 44; i++) { Application.DoEvents(); Thread.Sleep(250); }
                ShotNow(form, Path.Combine(dir, "perf_auto_live.png"));
                Console.WriteLine("perf_auto_live saved");

                MethodInfo mp = typeof(MainForm).GetMethod("MonitorProcess", BindingFlags.NonPublic | BindingFlags.Instance);
                mp.Invoke(form, new object[] { child });
                try { child.Kill(); } catch { }
                for (int i = 0; i < 30; i++) { Application.DoEvents(); Thread.Sleep(200); }
                ShotNow(form, Path.Combine(dir, "perf_auto_exit.png"));
                Console.WriteLine("perf_auto_exit saved");
            }
            catch (Exception ex)
            {
                Console.WriteLine("perf-demo 失败: " + ex.ToString());
            }
            finally
            {
                try { if (child != null && !child.HasExited) child.Kill(); } catch { }
                try { form.Close(); } catch { }
            }
        }

        private static void ShotNow(Form f, string path)
        {
            try { f.Refresh(); } catch { }
            Application.DoEvents();
            Thread.Sleep(200);
            using (Bitmap bmp = new Bitmap(f.Width, f.Height))
            {
                bool ok = false;
                try
                {
                    using (Graphics g = Graphics.FromImage(bmp))
                    {
                        IntPtr hdc = g.GetHdc();
                        ok = ShotWin.Print(f.Handle, hdc);
                        g.ReleaseHdc(hdc);
                    }
                }
                catch { ok = false; }
                if (!ok) f.DrawToBitmap(bmp, new Rectangle(0, 0, f.Width, f.Height));
                bmp.Save(path, ImageFormat.Png);
            }
        }

        /// <summary>把「二源通道」的列表 + 第一个包的详情页截出来，用于核对极简包下载入口。</summary>
        private static void ShotRect(Rectangle rb, string png)
        {
            try
            {
                using (Bitmap bmp = new Bitmap(Math.Max(1, rb.Width), Math.Max(1, rb.Height)))
                {
                    using (Graphics g = Graphics.FromImage(bmp))
                        g.CopyFromScreen(rb.Location, Point.Empty, new Size(rb.Width, rb.Height));
                    bmp.Save(png, ImageFormat.Png);
                }
            }
            catch (Exception ex) { Console.WriteLine("shot 失败 " + png + ": " + ex.Message); }
        }

        /// <summary>自测：截冒险者工会大厅 / 整合包菜单 / 新手引导，供视觉验收。</summary>
        /// <summary>自测：截资源页门厅（门 + 钥匙卡 + 在线活动滚动浮窗广告），等图片下载完再拍。</summary>
        private static void GateShot(string dir, PackContext ctx, Settings st)
        {
            try { if (!Directory.Exists(dir)) Directory.CreateDirectory(dir); } catch { }
            Tr(dir, "gate-shot: begin");
            try
            {
                GateForm gf = new GateForm(st, ctx);
                gf.StartPosition = FormStartPosition.Manual;
                gf.Location = new Point(0, 0);
                gf.ClientSize = new Size(1280, 800);
                gf.TopMost = true;
                gf.Show();
                gf.Activate();
                for (int i = 0; i < 160; i++) { Application.DoEvents(); Thread.Sleep(100); }
                ShotRect(gf.Bounds, Path.Combine(dir, "gate.png"));
                Console.WriteLine("gate shot ok");
                // 指针放到活动滚动条上，截一张悬停浮窗
                try
                {
                    System.Windows.Forms.Control bn = null;
                    foreach (System.Windows.Forms.Control c in gf.Controls) { if (c is ActivityBanner) { bn = c; break; } }
                    if (bn != null)
                    {
                        Point sp = bn.PointToScreen(new Point(bn.Width / 2, 22));
                        System.Windows.Forms.Cursor.Position = sp;
                        for (int i = 0; i < 20; i++) { Application.DoEvents(); Thread.Sleep(60); }
                        ShotRect(gf.Bounds, Path.Combine(dir, "gate_hover.png"));
                        Console.WriteLine("gate hover shot ok");
                    }
                }
                catch (Exception ex2) { Console.WriteLine("gate hover fail " + ex2.Message); }
                try { gf.Close(); gf.Dispose(); } catch { }
                Tr(dir, "gate-shot: done");
            }
            catch (Exception ex) { Tr(dir, "gate-shot EX " + ex.GetType().Name + " " + ex.Message + "\r\n" + ex.StackTrace); Console.WriteLine("gate-shot 失败: " + ex.GetType().Name + " " + ex.Message); }
        }

        private static void GuildTourShots(string dir, PackContext ctx, Settings st)
        {
            try { if (!Directory.Exists(dir)) Directory.CreateDirectory(dir); } catch { }
            Tr(dir, "guild-shot: begin");
            try
            {
                // 1) 冒险者工会大厅
                GuildForm gf = new GuildForm(st, ctx);
                gf.StartPosition = FormStartPosition.Manual;
                gf.Location = new Point(0, 0);
                gf.TopMost = true;
                gf.Show();
                gf.Activate();
                for (int i = 0; i < 40; i++) { Application.DoEvents(); Thread.Sleep(60); }
                ShotRect(gf.Bounds, Path.Combine(dir, "guild.png"));
                Console.WriteLine("guild shot ok");
                try { gf.Close(); gf.Dispose(); } catch { }

                // 2) 整合包菜单（等它把二源表拉回来）
                GuildMenuForm mf = new GuildMenuForm(st, ctx);
                mf.StartPosition = FormStartPosition.Manual;
                mf.Location = new Point(0, 0);
                mf.TopMost = true;
                mf.Show();
                mf.Activate();
                try
                {
                    FieldInfo fi = typeof(GuildMenuForm).GetField("_items", BindingFlags.NonPublic | BindingFlags.Instance);
                    for (int i = 0; i < 260; i++)
                    {
                        Application.DoEvents();
                        Thread.Sleep(100);
                        object items = fi == null ? null : fi.GetValue(mf);
                        if (items != null && ((System.Collections.IList)items).Count > 0) break;
                    }
                }
                catch { }
                for (int i = 0; i < 40; i++) { Application.DoEvents(); Thread.Sleep(60); }
                ShotRect(mf.Bounds, Path.Combine(dir, "guildmenu.png"));
                Console.WriteLine("guildmenu shot ok");
                try
                {
                    if (mf.Items.Count > 0)
                    {
                        GuildDetailForm df = new GuildDetailForm(mf.Items[0], mf.CoverOf(0));
                        df.StartPosition = FormStartPosition.Manual;
                        df.Location = new Point(0, 0);
                        df.TopMost = true;
                        df.Show();
                        df.Activate();
                        for (int i = 0; i < 30; i++) { Application.DoEvents(); Thread.Sleep(60); }
                        ShotRect(df.Bounds, Path.Combine(dir, "guilddetail.png"));
                        Console.WriteLine("guilddetail shot ok");
                        try { df.Close(); df.Dispose(); } catch { }
                    }
                }
                catch (Exception ex2) { Console.WriteLine("guilddetail shot fail " + ex2.Message); }
                try { mf.Close(); mf.Dispose(); } catch { }
                Tr(dir, "guild-shot: done");
            }
            catch (Exception ex) { Tr(dir, "guild-shot EX " + ex.GetType().Name + " " + ex.Message + "\r\n" + ex.StackTrace); Console.WriteLine("guild-shot 失败: " + ex.GetType().Name + " " + ex.Message); }
        }

        private static void FeedShot(string png, Settings st, PackContext ctx)
        {
            try
            {
                if (!string.IsNullOrEmpty(PackFeed.SecondSource)) { }
                else PackFeed.SecondSource = "https://raw.githubusercontent.com/12345565566/A1/main/packs.json";

                PackFeedForm f = new PackFeedForm(st, ctx);
                f.Embedded = true;
                f.SecondMode = true;
                f.StartPosition = FormStartPosition.Manual;
                f.Location = new Point(0, 0);
                f.TopMost = true;
                f.Show();
                f.Activate();
                f.BringToFront();
                Application.DoEvents();

                object items = null;
                FieldInfo fi = typeof(PackFeedForm).GetField("_items", BindingFlags.NonPublic | BindingFlags.Instance);
                for (int i = 0; i < 100; i++)
                {
                    Application.DoEvents();
                    Thread.Sleep(100);
                    items = fi == null ? null : fi.GetValue(f);
                    if (items != null && ((System.Collections.IList)items).Count > 0) break;
                }

                if (items != null && ((System.Collections.IList)items).Count > 0)
                {
                    MethodInfo od = typeof(PackFeedForm).GetMethod("OpenDetail", BindingFlags.NonPublic | BindingFlags.Instance);
                    if (od != null) od.Invoke(f, new object[] { ((System.Collections.IList)items)[0] });
                    for (int i = 0; i < 16; i++) { Application.DoEvents(); Thread.Sleep(90); }
                    Console.WriteLine("detail opened");
                }
                else Console.WriteLine("items empty");

                using (Bitmap bmp = new Bitmap(f.Width, f.Height))
                {
                    // DrawToBitmap 画不出自绘按钮的动画态（会漏掉"返回列表"），改用真实屏幕抓
                    f.Activate(); f.BringToFront();
                    for (int i = 0; i < 8; i++) { Application.DoEvents(); Thread.Sleep(60); }
                    Rectangle rb = f.Bounds;
                    using (Graphics g = Graphics.FromImage(bmp))
                        g.CopyFromScreen(rb.Location, Point.Empty, new Size(rb.Width, rb.Height));
                    bmp.Save(png, ImageFormat.Png);

                    StringBuilder lay = new StringBuilder();
                    Action<Control, int> dump = null;
                    dump = delegate(Control c, int d)
                    {
                        if (c == null) return;
                        lay.Append(new string(' ', d * 2)).Append(c.GetType().Name)
                           .Append("  bounds=").Append(c.Bounds.ToString())
                           .Append("  visible=").Append(c.Visible);
                        if (!string.IsNullOrEmpty(c.Text)) lay.Append("  text=").Append(c.Text.Replace("\r", " ").Replace("\n", " "));
                        lay.AppendLine();
                        for (int i = 0; i < c.Controls.Count; i++) dump(c.Controls[i], d + 1);
                    };
                    dump(f, 0);
                    File.WriteAllText(Path.ChangeExtension(png, ".txt"), lay.ToString(), new UTF8Encoding(true));
                }
                Console.WriteLine("feed-shot saved " + png + "  " + f.Width + "x" + f.Height);
                try { f.Close(); } catch { }
            }
            catch (Exception ex) { Console.WriteLine("feed-shot 失败: " + ex.Message); }
        }

        private static void ShotPages(PackContext ctx, Settings st, string dir)
        {
            try { if (!Directory.Exists(dir)) Directory.CreateDirectory(dir); }
            catch (Exception ex) { Console.WriteLine("无法创建目录: " + ex.Message); return; }

            MainForm form = new MainForm(ctx, st);
            form.StartPosition = FormStartPosition.Manual;
            form.Location = new Point(0, 0);
            form.Show();
            Application.DoEvents();
            Thread.Sleep(500);
            Application.DoEvents();

            try
            {
                StringBuilder lay = new StringBuilder();
                Action<Control, int> dump = null;
                dump = delegate(Control c, int d)
                {
                    if (c == null) return;
                    lay.Append(new string(' ', d * 2));
                    lay.Append(c.GetType().Name).Append("  bounds=").Append(c.Bounds.ToString());
                    lay.Append("  visible=").Append(c.Visible);
                    if (c.Text != null && c.Text.Length > 0) lay.Append("  text=").Append(c.Text.Replace("\r", " ").Replace("\n", " "));
                    lay.AppendLine();
                    for (int i = 0; i < c.Controls.Count; i++) dump(c.Controls[i], d + 1);
                };
                dump(form, 0);
                File.WriteAllText(Path.Combine(dir, "layout.txt"), lay.ToString(), new UTF8Encoding(true));
                Console.WriteLine("layout dumped");
            }
            catch (Exception ex) { Console.WriteLine("dump 失败: " + ex.Message); }

            MethodInfo mi = typeof(MainForm).GetMethod("SwitchPage", BindingFlags.NonPublic | BindingFlags.Instance);
            string[] names = new string[] { "home", "sort", "settings", "logs", "share", "feed", "perf", "look" };
            int pageCount = Edition.Sponsor ? 8 : 7;
            for (int p = 0; p < pageCount; p++)
            {
                Tr(dir, "page " + p + " start");
                try
                {
                    if (mi != null) mi.Invoke(form, new object[] { p });
                    Tr(dir, "page " + p + " switched");
                    Application.DoEvents();
                    for (int wk = 0; wk < 8; wk++) { Application.DoEvents(); Thread.Sleep(11); }
                    try
                    {
                        using (Bitmap wb = new Bitmap(form.Width, form.Height))
                        {
                            using (Graphics gsw = Graphics.FromImage(wb)) { gsw.CopyFromScreen(new Point(0, 0), Point.Empty, new Size(form.Width, form.Height)); }
                            wb.Save(Path.Combine(dir, "wipe_" + p + ".png"), ImageFormat.Png);
                        }
                        Tr(dir, "wipe " + p + " captured");
                        for (int wk2 = 0; wk2 < 8; wk2++) { Application.DoEvents(); Thread.Sleep(12); }
                        using (Bitmap wb2 = new Bitmap(form.Width, form.Height))
                        {
                            using (Graphics gsw2 = Graphics.FromImage(wb2)) { gsw2.CopyFromScreen(new Point(0, 0), Point.Empty, new Size(form.Width, form.Height)); }
                            wb2.Save(Path.Combine(dir, "wipe" + p + "b.png"), ImageFormat.Png);
                        }
                    }
                    catch (Exception wex) { Tr(dir, "wipe " + p + " failed: " + wex.Message); }
                    Thread.Sleep(500);
                    Application.DoEvents();
                    using (Bitmap bmp = new Bitmap(form.Width, form.Height))
                    {
                        Tr(dir, "page " + p + " pumped");
                        bool okPw = false;
                        try
                        {
                            form.Invalidate(true); form.Update(); Application.DoEvents(); Thread.Sleep(200);
                            form.Refresh(); Application.DoEvents(); Thread.Sleep(120);
                            using (Graphics gsg = Graphics.FromImage(bmp))
                            {
                                IntPtr hdc = gsg.GetHdc();
                                okPw = ShotWin.Print(form.Handle, hdc);
                                gsg.ReleaseHdc(hdc);
                            }
                        }
                        catch { okPw = false; }
                        if (!okPw) form.DrawToBitmap(bmp, new Rectangle(0, 0, form.Width, form.Height));
                        Tr(dir, "page " + p + " drawn");
                        string f = Path.Combine(dir, "page_" + p + "_" + names[p] + ".png");
                        bmp.Save(f, ImageFormat.Png);
                        if (p == 0)
                        {
                            try
                            {
                                FieldInfo frp = typeof(MainForm).GetField("_rightPanel", BindingFlags.NonPublic | BindingFlags.Instance);
                                Control rpz = frp == null ? null : (frp.GetValue(form) as Control);
                                if (rpz != null)
                                {
                                    Control h1 = rpz.GetChildAtPoint(new Point(474 + 64, 12 + 15));
                                    Tr(dir, "真实窗口 z序: 按钮处最上层 = " + (h1 == null ? "(null)" : (h1.GetType().Name + " / " + h1.Text)));
                                    Control h2 = rpz.GetChildAtPoint(new Point(60, 27));
                                    Tr(dir, "真实窗口 z序: 标题处最上层 = " + (h2 == null ? "(null)" : (h2.GetType().Name + " / " + h2.Text)));
                                }
                            }
                            catch (Exception ex) { Tr(dir, "z序探测失败: " + ex.Message); }
                        }

                        if (p == 0)
                        {
                            try
                            {
                                Rectangle gr = form.Bounds;
                                using (Bitmap rb = new Bitmap(gr.Width, gr.Height))
                                {
                                    using (Graphics rg = Graphics.FromImage(rb)) rg.CopyFromScreen(gr.Location, Point.Empty, gr.Size);
                                    rb.Save(Path.Combine(dir, "real_home.png"), ImageFormat.Png);
                                    Tr(dir, "真实屏幕截屏完成 " + gr.Width + "x" + gr.Height);
                                }
                            }
                            catch (Exception ex) { Tr(dir, "真实截屏失败: " + ex.Message); }
                        }
                        Tr(dir, "page " + p + " saved");
                        Console.WriteLine("saved " + f + "  " + bmp.Width + "x" + bmp.Height);
                    }
                }
                catch (Exception ex) { Tr(dir, "page " + p + " EX: " + ex.GetType().Name + " :: " + ex.Message); }
            }
            // 抽屉界面截图：创意工坊 / 模组管理
            try { if (mi != null) mi.Invoke(form, new object[] { 0 }); Application.DoEvents(); Thread.Sleep(800); } catch { }
            try
            {
                string[] dn = new string[] { "OpenWorkshop", "OpenModGraph" };
                string[] fn = new string[] { "drawer_workshop", "drawer_mods" };
                for (int d = 0; d < dn.Length; d++)
                {
                    MethodInfo om = typeof(MainForm).GetMethod(dn[d], BindingFlags.NonPublic | BindingFlags.Instance);
                    if (om == null) { Tr(dir, "抽屉方法缺失: " + dn[d]); continue; }
                    try { om.Invoke(form, null); } catch (Exception ex) { Tr(dir, dn[d] + " 调用失败: " + ex.Message); }
                    // 自测：ZOGOS_SHOT_SEARCH=<关键词> 时进搜索页真跑一次工坊搜索，用来实拍缩略图
                    string kw = Environment.GetEnvironmentVariable("ZOGOS_SHOT_SEARCH");
                    if (!string.IsNullOrEmpty(kw) && d == 0)
                    {
                        try
                        {
                            Form wf2 = FindChildByName(form, "WorkshopForm") as Form;
                            if (wf2 != null)
                            {
                                MethodInfo es = wf2.GetType().GetMethod("EnterSearch", BindingFlags.NonPublic | BindingFlags.Instance);
                                if (es != null) es.Invoke(wf2, null);
                                FieldInfo tf = wf2.GetType().GetField("_txtQuery", BindingFlags.NonPublic | BindingFlags.Instance);
                                if (tf != null) { TextBox tb = tf.GetValue(wf2) as TextBox; if (tb != null) tb.Text = kw; }
                                MethodInfo ds = wf2.GetType().GetMethod("DoSearch", BindingFlags.NonPublic | BindingFlags.Instance);
                                if (ds != null) ds.Invoke(wf2, null);
                                Tr(dir, "search start " + kw);
                                for (int t2 = 0; t2 < 70; t2++) { Application.DoEvents(); Thread.Sleep(300); }
                                Tr(dir, "search pumped");
                            }
                            else Tr(dir, "search form=null");
                        }
                        catch (Exception ex) { Tr(dir, "search EX " + ex.Message); }
                    }
                    if (Environment.GetEnvironmentVariable("ZOGOS_SHOT_CLICK") == "1" && d == 0)                     {                         try                         {                             Form wf = FindChildByName(form, "WorkshopForm") as Form;                             Tr(dir, "selfclick form=" + (wf == null ? "null" : "ok"));                             if (wf != null)                             {                                 MethodInfo ob = wf.GetType().GetMethod("OpenBrowser", BindingFlags.NonPublic | BindingFlags.Instance);                                 Tr(dir, "selfclick method=" + (ob == null ? "null" : "ok"));                                 if (ob != null) ob.Invoke(wf, null);                                 Application.DoEvents();                                 for (int t3 = 0; t3 < 45; t3++) { Application.DoEvents(); Thread.Sleep(300); }                                 Tr(dir, "selfclick done");                             }                         }                         catch (Exception ex) { Tr(dir, "selfclick EX " + ex.GetType().Name + " " + ex.Message); }                     }
                    Application.DoEvents();
                    Thread.Sleep(1800);
                    Application.DoEvents();
                    form.Invalidate(true); form.Update();
                    Application.DoEvents();
                    Thread.Sleep(500);
                    using (Bitmap bmp2 = new Bitmap(form.Width, form.Height))
                    {
                        bool ok2 = false;
                        try
                        {
                            using (Graphics gsg2 = Graphics.FromImage(bmp2))
                            {
                                IntPtr hdc2 = gsg2.GetHdc();
                                ok2 = ShotWin.Print(form.Handle, hdc2);
                                gsg2.ReleaseHdc(hdc2);
                            }
                        }
                        catch { ok2 = false; }
                        if (!ok2) form.DrawToBitmap(bmp2, new Rectangle(0, 0, form.Width, form.Height));
                        bmp2.Save(Path.Combine(dir, fn[d] + ".png"), ImageFormat.Png);
                    }
                    Tr(dir, fn[d] + " saved");
                    MethodInfo cd = typeof(MainForm).GetMethod("CloseDrawerSilent", BindingFlags.NonPublic | BindingFlags.Instance);
                    if (cd != null) { try { cd.Invoke(form, null); } catch { } }
                    Application.DoEvents();
                    Thread.Sleep(900);
                }
            }
            catch (Exception ex) { Tr(dir, "抽屉截图失败: " + ex.Message); }
            form.Close();
            form.Dispose();
        }
        private static Control FindChildByName(Control root, string typeName)
        {
            if (root == null) return null;
            for (int i = 0; i < root.Controls.Count; i++)
            {
                Control c = root.Controls[i];
                if (c.GetType().Name == typeName) return c;
                Control r = FindChildByName(c, typeName);
                if (r != null) return r;
            }
            return null;
        }
    }

    internal static class ShotWin
    {
        [System.Runtime.InteropServices.DllImport("user32.dll")]
        private static extern bool PrintWindow(IntPtr hWnd, IntPtr hdcBlt, uint nFlags);

        public static bool Print(IntPtr hWnd, IntPtr hdc)
        {
            try { return PrintWindow(hWnd, hdc, 2u); }
            catch { return PrintWindow(hWnd, hdc, 0u); }
        }
    }

    // =====================================================================
    //  启动耗时打点：定位「双击到能点」中间到底卡在哪一段
    //  —— 平时零开销（只记毫秒），--boot-timing 时才落盘。
    // =====================================================================
    internal static class Boot
    {
        private static readonly System.Diagnostics.Stopwatch _sw = System.Diagnostics.Stopwatch.StartNew();
        private static readonly System.Collections.Generic.List<string> _names = new System.Collections.Generic.List<string>();
        private static readonly System.Collections.Generic.List<long> _ms = new System.Collections.Generic.List<long>();

        public static bool Enabled;
        public static string OutFile;

        public static long ElapsedMs { get { return _sw.ElapsedMilliseconds; } }

        public static void Mark(string name)
        {
            long ms = _sw.ElapsedMilliseconds;
            lock (_names) { _names.Add(name); _ms.Add(ms); }
            if (Enabled) { try { Log.Info("[boot] " + name + " @" + ms + "ms"); } catch { } }
        }

        public static void Dump()
        {
            if (string.IsNullOrEmpty(OutFile)) return;
            StringBuilder sb = new StringBuilder();
            long prev = 0;
            lock (_names)
            {
                for (int i = 0; i < _names.Count; i++)
                {
                    sb.AppendLine(_names[i] + "\t+" + (_ms[i] - prev) + "ms\t@" + _ms[i] + "ms");
                    prev = _ms[i];
                }
            }
            try { File.WriteAllText(OutFile, sb.ToString(), new UTF8Encoding(false)); } catch { }
        }
    }
}
