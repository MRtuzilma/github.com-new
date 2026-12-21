// WiFi Yuklash — kompyuterdan Android telefonga Wi-Fi orqali fayl yuborish
using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Threading;
using System.Windows.Forms;

[assembly: System.Reflection.AssemblyTitle("WiFi Yuklash")]
[assembly: System.Reflection.AssemblyProduct("WiFi Yuklash")]
[assembly: System.Reflection.AssemblyVersion("1.0.0.0")]

namespace WiFiYuklash
{
    class Phone
    {
        public string Ip; public int Port; public string Name; public string Folder;
        public override string ToString() { return Name + "  (" + Ip + ")"; }
    }

    class Item { public string Full; public string Rel; public long Size; }

    static class Program
    {
        [STAThread]
        static void Main(string[] args)
        {
            Application.SetUnhandledExceptionMode(UnhandledExceptionMode.CatchException);
            Application.ThreadException += (s, e) => ShowError(e.Exception);
            AppDomain.CurrentDomain.UnhandledException += (s, e) => ShowError(e.ExceptionObject as Exception);
            try
            {
                Application.EnableVisualStyles();
                Application.SetCompatibleTextRenderingDefault(false);
                Application.Run(new MainForm(args));
            }
            catch (Exception ex) { ShowError(ex); }
        }

        static void ShowError(Exception ex)
        {
            string text = ex == null ? "noma'lum xato" : ex.ToString();
            try
            {
                string dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "WiFiYuklash");
                Directory.CreateDirectory(dir);
                File.AppendAllText(Path.Combine(dir, "xato.txt"), DateTime.Now + "\r\n" + text + "\r\n\r\n");
            }
            catch { }
            try { MessageBox.Show("Dasturda xato chiqdi. Shu oynani rasmga olib yuboring:\n\n" + text, "WiFi Yuklash — xato", MessageBoxButtons.OK, MessageBoxIcon.Error); } catch { }
        }
    }

    class MainForm : Form
    {
        const int UDP_PORT = 8766;
        static readonly Color BG = Color.FromArgb(0xEE, 0xF1, 0xF5);
        static readonly Color BLUE = Color.FromArgb(0x1E, 0x88, 0xE5);
        static readonly Color GREEN = Color.FromArgb(0x2B, 0xB6, 0x73);
        static readonly Color GREY = Color.FromArgb(0x6B, 0x76, 0x85);
        static readonly Color RED = Color.FromArgb(0xE5, 0x39, 0x35);

        readonly string cfgPath = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "WiFiYuklash", "oxirgi.txt");

        Label status, dropText, progText;
        ComboBox phones;
        Panel drop;
        ProgressBar bar;
        ListBox log;
        Button btnFind, btnIp, btnFiles, btnFolder;
        readonly List<Item> queue = new List<Item>();
        readonly object qlock = new object();
        volatile bool sending;
        bool dragOver;
        string[] startArgs;

        public MainForm(string[] args)
        {
            startArgs = args;
            Text = "WiFi Yuklash — telefonga fayl yuborish";
            BackColor = BG;
            Font = new Font("Segoe UI", 10f);
            ClientSize = new Size(620, 600);
            MinimumSize = new Size(520, 520);
            StartPosition = FormStartPosition.CenterScreen;
            try { Icon = MakeIcon(); } catch { }
            AllowDrop = true;

            var title = new Label { Text = "WiFi Yuklash", Font = new Font("Segoe UI", 20f, FontStyle.Bold), ForeColor = BLUE, AutoSize = true, Location = new Point(22, 14) };
            Controls.Add(title);

            status = new Label { Text = "Telefon qidirilmoqda…", ForeColor = GREY, AutoSize = false, Location = new Point(24, 58), Size = new Size(570, 22) };
            Controls.Add(status);

            phones = new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Location = new Point(24, 84), Size = new Size(300, 28), FlatStyle = FlatStyle.Flat };
            phones.SelectedIndexChanged += (s, e) => ShowPhone();
            Controls.Add(phones);

            btnFind = MkBtn("🔄 Qidirish", new Point(334, 82), 120);
            btnFind.Click += (s, e) => Discover(true);
            btnIp = MkBtn("IP kiritish", new Point(462, 82), 130);
            btnIp.Click += (s, e) => ManualIp();

            drop = new Panel { Location = new Point(24, 126), Size = new Size(570, 230), BackColor = BG, Cursor = Cursors.Hand };
            drop.Paint += PaintDrop;
            drop.Click += (s, e) => PickFiles();
            dropText = new Label
            {
                Text = "⬆\nFayllarni shu yerga sudrab tashlang\nyoki bosib tanlang",
                Font = new Font("Segoe UI", 14f, FontStyle.Bold), ForeColor = BLUE, BackColor = Color.White,
                TextAlign = ContentAlignment.MiddleCenter
            };
            dropText.Click += (s, e) => PickFiles();
            drop.Controls.Add(dropText);
            Controls.Add(drop);

            btnFiles = MkBtn("📄 Fayl tanlash", new Point(24, 366), 180);
            btnFiles.Click += (s, e) => PickFiles();
            btnFolder = MkBtn("📁 Papka yuborish", new Point(214, 366), 180);
            btnFolder.Click += (s, e) => PickFolder();
            var btnSendTo = MkBtn("O'ng tugma menyusiga", new Point(404, 366), 190);
            btnSendTo.Click += (s, e) => AddToSendTo();

            bar = new ProgressBar { Location = new Point(24, 412), Size = new Size(570, 16), Maximum = 1000 };
            Controls.Add(bar);
            progText = new Label { Text = "", ForeColor = GREY, Location = new Point(24, 432), Size = new Size(570, 22) };
            Controls.Add(progText);

            log = new ListBox { Location = new Point(24, 458), Size = new Size(570, 124), BorderStyle = BorderStyle.None, BackColor = Color.White, IntegralHeight = false };
            Controls.Add(log);

            DragEnter += OnDragEnter; DragLeave += (s, e) => SetDrag(false); DragDrop += OnDrop;
            foreach (Control c in new Control[] { drop, dropText, log })
            {
                c.AllowDrop = true; c.DragEnter += OnDragEnter; c.DragDrop += OnDrop;
                c.DragLeave += (s, e) => SetDrag(false);
            }

            Shown += (s, e) =>
            {
                Resize += (s2, e2) => Relayout();
                Relayout();
                Discover(false);
                var timer = new System.Windows.Forms.Timer { Interval = 4000 };
                timer.Tick += (s3, e3) => AutoTick();
                timer.Start();
                if (startArgs != null && startArgs.Length > 0) AddPaths(startArgs);
            };
        }

        Button MkBtn(string text, Point p, int w)
        {
            var b = new Button { Text = text, Location = p, Size = new Size(w, 32), FlatStyle = FlatStyle.Flat, BackColor = Color.White, ForeColor = Color.FromArgb(0x26, 0x32, 0x38), Cursor = Cursors.Hand };
            b.FlatAppearance.BorderColor = Color.FromArgb(0xD0, 0xD6, 0xDE);
            b.FlatAppearance.MouseDownBackColor = Color.FromArgb(0xDD, 0xE3, 0xEA);
            b.FlatAppearance.MouseOverBackColor = Color.FromArgb(0xF6, 0xF8, 0xFA);
            Controls.Add(b);
            return b;
        }

        void Relayout()
        {
            if (drop == null || log == null || btnIp == null) return;
            int w = ClientSize.Width - 48;
            status.Width = w;
            btnIp.Left = 24 + w - btnIp.Width;
            btnFind.Left = btnIp.Left - 8 - btnFind.Width;
            phones.Width = btnFind.Left - 10 - 24;
            int bottomArea = 16 + 124 + 26 + 20 + 46;
            drop.Size = new Size(w, Math.Max(140, ClientSize.Height - 126 - bottomArea - 16));
            int y = drop.Bottom + 10;
            btnFiles.Top = btnFolder.Top = y;
            Control sendTo = Controls.OfType<Button>().First(b => b.Text.StartsWith("O'ng"));
            sendTo.Top = y; sendTo.Left = 24 + w - sendTo.Width;
            bar.Top = y + 46; bar.Width = w;
            progText.Top = bar.Bottom + 4; progText.Width = w;
            log.Top = progText.Bottom + 4; log.Width = w; log.Height = ClientSize.Height - log.Top - 16;
            dropText.Bounds = new Rectangle(20, 20, Math.Max(10, drop.Width - 40), Math.Max(10, drop.Height - 40));
            drop.Invalidate();
        }

        void SetDrag(bool on)
        {
            dragOver = on;
            dropText.BackColor = on ? Color.FromArgb(0xE3, 0xF0, 0xFF) : Color.White;
            drop.Invalidate();
        }

        void PaintDrop(object sender, PaintEventArgs e)
        {
            var g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            var r = new Rectangle(6, 6, drop.Width - 14, drop.Height - 14);
            using (var sh = Rounded(new Rectangle(r.X + 4, r.Y + 4, r.Width, r.Height), 22))
            using (var b = new SolidBrush(Color.FromArgb(0xC9, 0xD0, 0xDA))) g.FillPath(b, sh);
            using (var p = Rounded(r, 22))
            {
                using (var b = new SolidBrush(dragOver ? Color.FromArgb(0xE3, 0xF0, 0xFF) : Color.White)) g.FillPath(b, p);
                using (var pen = new Pen(BLUE, 2.5f) { DashStyle = DashStyle.Dash }) g.DrawPath(pen, p);
            }
        }

        static GraphicsPath Rounded(Rectangle r, int rad)
        {
            var p = new GraphicsPath(); int d = rad * 2;
            p.AddArc(r.X, r.Y, d, d, 180, 90); p.AddArc(r.Right - d, r.Y, d, d, 270, 90);
            p.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90); p.AddArc(r.X, r.Bottom - d, d, d, 90, 90);
            p.CloseFigure(); return p;
        }

        Icon MakeIcon()
        {
            var bmp = new Bitmap(64, 64);
            using (var g = Graphics.FromImage(bmp))
            {
                g.SmoothingMode = SmoothingMode.AntiAlias;
                using (var b = new SolidBrush(BLUE)) g.FillEllipse(b, 2, 2, 60, 60);
                using (var pen = new Pen(Color.White, 5)) { g.DrawArc(pen, 14, 14, 36, 36, 210, 120); g.DrawArc(pen, 22, 22, 20, 20, 210, 120); }
                g.FillPolygon(Brushes.White, new[] { new Point(26, 34), new Point(38, 34), new Point(38, 44), new Point(44, 44), new Point(32, 56), new Point(20, 44), new Point(26, 44) });
            }
            return Icon.FromHandle(bmp.GetHicon());
        }

        // ---------------- Telefonni topish ----------------
        volatile bool discovering, connected, checking;

        // Telefonni qidirish. manual=true — «Qidirish» tugmasi bosilganda
        void Discover(bool manual = true)
        {
            if (discovering) return;
            discovering = true;
            btnFind.Enabled = false;
            if (manual || !connected)
            {
                status.ForeColor = GREY;
                string lastName = LastName();
                status.Text = lastName != null ? "Oxirgi telefonga ulanilmoqda: " + lastName + " …" : "Telefon qidirilmoqda… (telefonda WiFi Yuklash YOQIQ bo'lsin)";
            }
            new Thread(() =>
            {
                List<Phone> found = null;
                try { found = DiscoverWork(); } catch { found = new List<Phone>(); }
                UI(() => ApplyFound(found));
            }) { IsBackground = true }.Start();
        }

        List<Phone> DiscoverWork()
        {
            var found = new List<Phone>();
            string lastIp = LastIp(), lastName = LastName();
            // 1) Avval oxirgi telefonning manzilini to'g'ridan-to'g'ri tekshiramiz — eng tez yo'l
            var quick = Probe(lastIp);
            if (quick != null) { found.Add(quick); return found; }
            // 2) Manzil o'zgargan bo'lsa — butun tarmoqqa "kim bor?" deb so'raymiz
            try
            {
                using (var u = new UdpClient(0))
                {
                    u.EnableBroadcast = true;
                    u.Client.ReceiveTimeout = 300;
                    byte[] msg = Encoding.UTF8.GetBytes("WIFIYUKLASH?");
                    var targets = new List<IPAddress> { IPAddress.Broadcast };
                    targets.AddRange(SubnetBroadcasts());
                    var until = DateTime.Now.AddSeconds(2.5);
                    int round = 0;
                    while (DateTime.Now < until)
                    {
                        if (round++ % 4 == 0)
                            foreach (var t in targets) { try { u.Send(msg, msg.Length, new IPEndPoint(t, UDP_PORT)); } catch { } }
                        try
                        {
                            var ep = new IPEndPoint(IPAddress.Any, 0);
                            var data = u.Receive(ref ep);
                            var s = Encoding.UTF8.GetString(data).Split('|');
                            int port;
                            if (s.Length >= 3 && s[0] == "WIFIYUKLASH!" && int.TryParse(s[2], out port) && !found.Any(f => f.Ip == ep.Address.ToString()))
                            {
                                found.Add(new Phone { Ip = ep.Address.ToString(), Name = s[1], Port = port, Folder = s.Length > 3 ? s[3] : "" });
                                if (lastName != null && s[1] == lastName) break;   // oxirgi telefon topildi — kutmaymiz
                            }
                        }
                        catch (SocketException) { }
                    }
                }
            }
            catch { }
            return found;
        }

        void ApplyFound(List<Phone> found)
        {
            discovering = false;
            btnFind.Enabled = true;
            if (found.Count == 0)
            {
                if (!connected)
                {
                    phones.Items.Clear();
                    status.ForeColor = RED;
                    status.Text = "Telefon topilmadi — qidirilmoqda… (telefonda ilova YOQIQmi?)";
                }
                return;
            }
            string lastName = LastName();
            phones.Items.Clear();
            int idx = 0;
            for (int i = 0; i < found.Count; i++)
            {
                phones.Items.Add(found[i]);
                if (lastName != null && found[i].Name == lastName) idx = i;
            }
            phones.SelectedIndex = idx;   // -> ShowPhone()
        }

        // Har 4 soniyada: ulanmagan bo'lsa qidiradi, ulangan bo'lsa telefon hali bormi tekshiradi
        void AutoTick()
        {
            if (discovering || sending || checking) return;
            if (!connected) { Discover(false); return; }
            var p = phones.SelectedItem as Phone;
            if (p == null) { connected = false; return; }
            checking = true;
            new Thread(() =>
            {
                var alive = Probe(p.Ip);
                UI(() =>
                {
                    checking = false;
                    if (alive != null)
                    {
                        if (alive.Folder != p.Folder) { p.Folder = alive.Folder; ShowPhone(); }
                        return;
                    }
                    connected = false;
                    status.ForeColor = RED;
                    status.Text = "Telefon bilan aloqa uzildi — qayta ulanilmoqda…";
                    Discover(false);
                });
            }) { IsBackground = true }.Start();
        }

        static IEnumerable<IPAddress> SubnetBroadcasts()
        {
            var list = new List<IPAddress>();
            try
            {
                foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                    foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                    {
                        if (ua.Address.AddressFamily != AddressFamily.InterNetwork || ua.IPv4Mask == null) continue;
                        byte[] ip = ua.Address.GetAddressBytes(), m = ua.IPv4Mask.GetAddressBytes(), b = new byte[4];
                        for (int i = 0; i < 4; i++) b[i] = (byte)(ip[i] | ~m[i]);
                        list.Add(new IPAddress(b));
                    }
                }
            }
            catch { }
            return list;
        }

        Phone Probe(string ip)
        {
            if (string.IsNullOrEmpty(ip)) return null;
            try
            {
                var rq = (HttpWebRequest)WebRequest.Create("http://" + ip + ":8765/info");
                rq.Timeout = 2000; rq.ReadWriteTimeout = 2000; rq.Proxy = null;
                using (var rs = rq.GetResponse())
                using (var sr = new StreamReader(rs.GetResponseStream(), Encoding.UTF8))
                {
                    string j = sr.ReadToEnd();
                    return new Phone { Ip = ip, Port = 8765, Name = JsonField(j, "name") ?? "Telefon", Folder = JsonField(j, "folder") ?? "" };
                }
            }
            catch { return null; }
        }

        static string JsonField(string j, string key)
        {
            int i = j.IndexOf("\"" + key + "\":\"");
            if (i < 0) return null;
            i += key.Length + 4;
            var sb = new StringBuilder();
            for (; i < j.Length && j[i] != '"'; i++) { if (j[i] == '\\' && i + 1 < j.Length) i++; sb.Append(j[i]); }
            return sb.ToString();
        }

        void ManualIp()
        {
            using (var f = new Form { Text = "Telefon IP manzili", ClientSize = new Size(340, 130), FormBorderStyle = FormBorderStyle.FixedDialog, StartPosition = FormStartPosition.CenterParent, MaximizeBox = false, MinimizeBox = false, BackColor = BG, Font = Font })
            {
                var l = new Label { Text = "Telefondagi ilovada ko'rsatilgan manzil (masalan 192.168.1.5):", Location = new Point(12, 10), Size = new Size(316, 40) };
                var t = new TextBox { Location = new Point(12, 52), Width = 316, Text = LastIp() ?? "" };
                var ok = new Button { Text = "Ulanish", Location = new Point(228, 88), Size = new Size(100, 30), DialogResult = DialogResult.OK };
                f.Controls.AddRange(new Control[] { l, t, ok }); f.AcceptButton = ok;
                if (f.ShowDialog(this) != DialogResult.OK) return;
                string ip = t.Text.Trim();
                int c = ip.IndexOf(':'); if (c > 0) ip = ip.Substring(0, c);
                status.Text = "Tekshirilmoqda: " + ip + " …";
                new Thread(() =>
                {
                    var p = Probe(ip);
                    BeginInvoke((Action)(() =>
                    {
                        if (p == null) { status.ForeColor = RED; status.Text = ip + " javob bermadi. Telefonda ilova YOQIQmi?"; return; }
                        phones.Items.Insert(0, p); phones.SelectedIndex = 0; StartQueue();
                    }));
                }) { IsBackground = true }.Start();
            }
        }

        void ShowPhone()
        {
            var p = phones.SelectedItem as Phone;
            if (p == null) return;
            connected = true;
            status.ForeColor = GREEN;
            status.Text = "✔ Ulandi: " + p.Name + "   →   papka: " + p.Folder;
            SaveLast(p);
            StartQueue();
        }

        // Oxirgi telefon: "ip|nomi"
        string[] LoadLast()
        {
            try { return File.Exists(cfgPath) ? File.ReadAllText(cfgPath).Trim().Split('|') : null; } catch { return null; }
        }
        string LastIp() { var a = LoadLast(); return a != null && a.Length > 0 && a[0].Length > 0 ? a[0] : null; }
        string LastName() { var a = LoadLast(); return a != null && a.Length > 1 && a[1].Length > 0 ? a[1] : null; }
        void SaveLast(Phone p)
        {
            try { Directory.CreateDirectory(Path.GetDirectoryName(cfgPath)); File.WriteAllText(cfgPath, p.Ip + "|" + p.Name); } catch { }
        }

        // ---------------- Fayllarni qo'shish ----------------
        void OnDragEnter(object s, DragEventArgs e)
        {
            if (e.Data.GetDataPresent(DataFormats.FileDrop)) { e.Effect = DragDropEffects.Copy; SetDrag(true); }
        }

        void OnDrop(object s, DragEventArgs e)
        {
            SetDrag(false);
            var paths = e.Data.GetData(DataFormats.FileDrop) as string[];
            if (paths != null) AddPaths(paths);
        }

        void PickFiles()
        {
            using (var d = new OpenFileDialog { Multiselect = true, Title = "Telefonga yuboriladigan fayllar" })
                if (d.ShowDialog(this) == DialogResult.OK) AddPaths(d.FileNames);
        }

        void PickFolder()
        {
            using (var d = new FolderBrowserDialog { Description = "Telefonga yuboriladigan papka (ichidagi hammasi bilan)" })
                if (d.ShowDialog(this) == DialogResult.OK) AddPaths(new[] { d.SelectedPath });
        }

        void AddPaths(IEnumerable<string> paths)
        {
            int n = 0;
            lock (qlock)
            {
                foreach (var p in paths)
                {
                    try
                    {
                        if (File.Exists(p)) { queue.Add(new Item { Full = p, Rel = Path.GetFileName(p), Size = new FileInfo(p).Length }); n++; }
                        else if (Directory.Exists(p))
                        {
                            string root = Path.GetDirectoryName(p.TrimEnd('\\', '/')) ?? "";
                            foreach (var f in Directory.GetFiles(p, "*", SearchOption.AllDirectories))
                            {
                                string rel = f.Substring(root.Length).TrimStart('\\', '/').Replace('\\', '/');
                                queue.Add(new Item { Full = f, Rel = rel, Size = new FileInfo(f).Length }); n++;
                            }
                        }
                    }
                    catch (Exception ex) { Log("❌ " + p + " — " + ex.Message); }
                }
            }
            if (n > 0) Log("➕ Navbatga qo'shildi: " + n + " ta fayl");
            StartQueue();
        }

        void Log(string s)
        {
            if (InvokeRequired) { BeginInvoke((Action)(() => Log(s))); return; }
            log.Items.Insert(0, DateTime.Now.ToString("HH:mm:ss") + "   " + s);
            if (log.Items.Count > 500) log.Items.RemoveAt(log.Items.Count - 1);
        }

        // ---------------- Yuborish ----------------
        void StartQueue()
        {
            if (sending) return;
            lock (qlock) if (queue.Count == 0) return;
            var p = phones.SelectedItem as Phone;
            if (p == null || !connected) { progText.ForeColor = GREY; progText.Text = "Telefon ulanmagan — fayllar navbatda kutmoqda, ulanishi bilan yuboriladi."; return; }
            sending = true;
            new Thread(() => { try { Worker(p); } catch (Exception ex) { sending = false; Log("Xato: " + ex.Message); } }) { IsBackground = true }.Start();
        }

        void Worker(Phone p)
        {
            int ok = 0, bad = 0;
            long total = 0, doneAll = 0;
            lock (qlock) total = queue.Sum(q => q.Size);
            var sw = System.Diagnostics.Stopwatch.StartNew();
            while (true)
            {
                Item it;
                lock (qlock) { if (queue.Count == 0) break; it = queue[0]; queue.RemoveAt(0); }
                int left; lock (qlock) left = queue.Count;
                Exception lastErr = null;
                for (int attempt = 1; attempt <= 3; attempt++)
                {
                    try
                    {
                        if (attempt > 1) { Log("🔁 Qayta urinish (" + attempt + "/3): " + it.Rel); Thread.Sleep(2000); }
                        SendOne(p, it, sw, doneAll, total, left);
                        lastErr = null;
                        break;
                    }
                    catch (Exception ex) { lastErr = ex; }
                }
                if (lastErr != null && Probe(p.Ip) == null)
                {
                    // Telefon yo'qoldi: fayl navbatga qaytadi, qayta ulanganda o'zi davom etadi
                    lock (qlock) queue.Insert(0, it);
                    Log("⏸ Telefon uzildi — qolgan fayllar navbatda, ulanishi bilan davom etadi");
                    sending = false;
                    UI(() =>
                    {
                        connected = false;
                        progText.ForeColor = RED;
                        progText.Text = "Telefon uzildi. Fayllar navbatda kutmoqda…";
                        status.ForeColor = RED;
                        status.Text = "Telefon bilan aloqa uzildi — qayta ulanilmoqda…";
                        Discover(false);
                    });
                    return;
                }
                if (lastErr == null) { ok++; Log("✅ " + it.Rel + "  (" + Human(it.Size) + ")"); }
                else { bad++; Log("❌ " + it.Rel + " — " + Short(lastErr)); }
                doneAll += it.Size;
                lock (qlock) total = doneAll + queue.Sum(q => q.Size);
            }
            sending = false;
            UI(() =>
            {
                bar.Value = 1000;
                progText.Text = bad == 0 ? "Tayyor: " + ok + " ta fayl telefonga yuborildi ✔" : "Yuborildi: " + ok + " ta, xato: " + bad + " ta";
                progText.ForeColor = bad == 0 ? GREEN : RED;
                StartQueue();
            });
        }

        void SendOne(Phone p, Item it, System.Diagnostics.Stopwatch sw, long doneAll, long total, int left)
        {
            UI(() => progText.ForeColor = GREY);
            {
                {
                    Send(p, it, (done) =>
                    {
                        long all = doneAll + done;
                        double sec = Math.Max(0.2, sw.Elapsed.TotalSeconds);
                        UI(() =>
                        {
                            bar.Value = total == 0 ? 1000 : (int)Math.Min(1000, all * 1000 / Math.Max(1, total));
                            progText.Text = "⬆ " + it.Rel + "   " + Human(done) + " / " + Human(it.Size) + "   •   " + Human((long)(all / sec)) + "/s"
                                + (left > 0 ? "   •   yana " + left + " ta" : "");
                        });
                    });
                }
            }
        }

        void Send(Phone p, Item it, Action<long> progress)
        {
            var url = "http://" + p.Ip + ":" + p.Port + "/upload?path=" + Uri.EscapeDataString(it.Rel);
            var rq = (HttpWebRequest)WebRequest.Create(url);
            rq.Method = "PUT";
            rq.Proxy = null;
            rq.ServicePoint.Expect100Continue = false;
            rq.AllowWriteStreamBuffering = false;
            rq.SendChunked = false;
            rq.KeepAlive = false;
            rq.ContentLength = it.Size;
            rq.ContentType = "application/octet-stream";
            // Katta fayllar uchun umumiy vaqt chegarasi yo'q; faqat aloqa 2 daqiqa to'xtab qolsa uziladi
            rq.Timeout = System.Threading.Timeout.Infinite;
            rq.ReadWriteTimeout = 120000;
            using (var fs = new FileStream(it.Full, FileMode.Open, FileAccess.Read, FileShare.ReadWrite, 1 << 20))
            using (var os = rq.GetRequestStream())
            {
                var buf = new byte[256 * 1024];
                long done = 0; int r; var last = DateTime.MinValue;
                while ((r = fs.Read(buf, 0, buf.Length)) > 0)
                {
                    os.Write(buf, 0, r); done += r;
                    if ((DateTime.Now - last).TotalMilliseconds > 150) { last = DateTime.Now; progress(done); }
                }
                progress(done);
            }
            try
            {
                using (var rs = (HttpWebResponse)rq.GetResponse()) { }
            }
            catch (WebException we)
            {
                string msg = we.Message;
                if (we.Response != null) using (var sr = new StreamReader(we.Response.GetResponseStream(), Encoding.UTF8)) msg = sr.ReadToEnd();
                throw new Exception(msg);
            }
        }

        static string Short(Exception ex)
        {
            if (ex is WebException) return "telefon bilan aloqa uzildi (ilova yoqiqmi?)";
            return ex.Message;
        }

        void UI(Action a) { try { BeginInvoke(a); } catch { } }

        static string Human(long b)
        {
            if (b < 1024) return b + " B";
            if (b < 1024L * 1024) return (b / 1024.0).ToString("0.0") + " KB";
            if (b < 1024L * 1024 * 1024) return (b / 1048576.0).ToString("0.0") + " MB";
            return (b / 1073741824.0).ToString("0.00") + " GB";
        }

        // ---------------- "Отправить" (Yuborish) menyusiga yorliq ----------------
        void AddToSendTo()
        {
            try
            {
                string sendTo = Environment.GetFolderPath(Environment.SpecialFolder.SendTo);
                string lnk = Path.Combine(sendTo, "WiFi Yuklash (telefonga).lnk");
                Type t = Type.GetTypeFromProgID("WScript.Shell");
                object shell = Activator.CreateInstance(t);
                object sc = t.InvokeMember("CreateShortcut", System.Reflection.BindingFlags.InvokeMethod, null, shell, new object[] { lnk });
                Type st = sc.GetType();
                st.InvokeMember("TargetPath", System.Reflection.BindingFlags.SetProperty, null, sc, new object[] { Application.ExecutablePath });
                st.InvokeMember("Description", System.Reflection.BindingFlags.SetProperty, null, sc, new object[] { "Telefonga Wi-Fi orqali yuborish" });
                st.InvokeMember("Save", System.Reflection.BindingFlags.InvokeMethod, null, sc, null);
                MessageBox.Show(this, "Tayyor! Endi istalgan faylni sichqonchaning o'ng tugmasi bilan bosing →\n«Отправить» (Yuborish) → «WiFi Yuklash (telefonga)».\n\n(Windows 11'da avval «Показать дополнительные параметры» ni bosing.)",
                    "WiFi Yuklash", MessageBoxButtons.OK, MessageBoxIcon.Information);
            }
            catch (Exception ex) { MessageBox.Show(this, "Qo'shib bo'lmadi: " + ex.Message, "WiFi Yuklash"); }
        }
    }
}
