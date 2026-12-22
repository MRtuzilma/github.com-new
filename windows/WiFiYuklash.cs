// WiFi Yuklash 2.0 — kompyuterdan Android telefonga Wi-Fi orqali fayl yuborish
using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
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
[assembly: System.Reflection.AssemblyVersion("2.0.0.0")]

namespace WiFiYuklash
{
    class Phone { public string Ip; public int Port; public string Name; public string Folder; }

    enum St { Wait, Sending, Done, Error }

    class Item
    {
        public string Full, Rel, Ext, Error;
        public long Size, Sent;
        public volatile St State;
        public volatile bool Cancel;
        public bool Old;                     // oldingi navbatda tugagan
        public int Pct { get { return State == St.Done ? 100 : Size <= 0 ? 0 : (int)Math.Min(99, Interlocked.Read(ref Sent) * 100 / Size); } }
    }

    static class Program
    {
        [System.Runtime.InteropServices.DllImport("user32.dll")] static extern bool SetProcessDPIAware();

        [STAThread]
        static void Main(string[] args)
        {
            Application.SetUnhandledExceptionMode(UnhandledExceptionMode.CatchException);
            Application.ThreadException += (s, e) => ShowError(e.Exception);
            AppDomain.CurrentDomain.UnhandledException += (s, e) => ShowError(e.ExceptionObject as Exception);
            try
            {
                try { SetProcessDPIAware(); } catch { }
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

    /// <summary>Ranglar, shriftlar va bo'rtma (neumorphic) shakllar.</summary>
    static class Ui
    {
        public static float S = 1f;
        public static readonly Color Bg = Color.FromArgb(0xF3, 0xF5, 0xF9), Ink = Color.FromArgb(0x23, 0x2D, 0x3B), Soft = Color.FromArgb(0x74, 0x80, 0x90),
            Blue = Color.FromArgb(0x1E, 0x88, 0xE5), Green = Color.FromArgb(0x1F, 0xA8, 0x67), Red = Color.FromArgb(0xD9, 0x3A, 0x36);
        public static int P(float v) { return (int)Math.Round(v * S); }
        public static Font F(float px, bool bold = false) { return new Font("Segoe UI", px * S, bold ? FontStyle.Bold : FontStyle.Regular, GraphicsUnit.Pixel); }

        public static GraphicsPath Round(RectangleF r, float rad)
        {
            var p = new GraphicsPath(); float d = Math.Max(1, Math.Min(rad * 2, Math.Min(r.Width, r.Height)));
            p.AddArc(r.X, r.Y, d, d, 180, 90); p.AddArc(r.Right - d, r.Y, d, d, 270, 90);
            p.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90); p.AddArc(r.X, r.Bottom - d, d, d, 90, 90);
            p.CloseFigure(); return p;
        }

        static void Glow(Graphics g, RectangleF r, float rad, float dx, Color c, int alpha)
        {
            for (int i = 4; i >= 1; i--)
            {
                var q = r; q.Offset(dx * S, dx * S); q.Inflate((i - 2) * 0.9f * S, (i - 2) * 0.9f * S);
                using (var p = Round(q, rad)) using (var b = new SolidBrush(Color.FromArgb(alpha, c))) g.FillPath(b, p);
            }
        }

        /// <summary>Bo'rtib turgan yoki bosilgan yuza.</summary>
        public static void Raised(Graphics g, RectangleF r, float rad, bool pressed, Color face)
        {
            if (!pressed)
            {
                Glow(g, r, rad, -1.4f, Color.White, 90);
                Glow(g, r, rad, 1.6f, Color.FromArgb(0x7C, 0x8B, 0xA3), 26);
            }
            using (var p = Round(r, rad))
            using (var b = new LinearGradientBrush(new RectangleF(r.X, r.Y - 1, r.Width, r.Height + 2),
                pressed ? ControlPaint.Dark(face, -0.42f) : Mix(face, Color.White, 0.55f), face, 90f))
            {
                if (pressed) using (var pb = new SolidBrush(Mix(face, Color.FromArgb(0x7C, 0x8B, 0xA3), 0.18f))) g.FillPath(pb, p);
                else g.FillPath(b, p);
                if (pressed) using (var pen = new Pen(Color.FromArgb(70, 0x7C, 0x8B, 0xA3), S)) g.DrawPath(pen, p);
            }
        }

        public static Color Mix(Color a, Color b, float t)
        {
            return Color.FromArgb((int)(a.R + (b.R - a.R) * t), (int)(a.G + (b.G - a.G) * t), (int)(a.B + (b.B - a.B) * t));
        }

        public static void Text(Graphics g, string s, Font f, Color c, Rectangle r, TextFormatFlags fl)
        {
            TextRenderer.DrawText(g, s, f, r, c, fl | TextFormatFlags.VerticalCenter | TextFormatFlags.SingleLine | TextFormatFlags.NoPrefix | TextFormatFlags.NoPadding);
        }

        public static string Human(long b)
        {
            if (b < 1024) return b + " B";
            if (b < 1024L * 1024) return (b / 1024.0).ToString("0") + " KB";
            if (b < 1024L * 1024 * 1024) return (b / 1048576.0).ToString(b < 10485760 ? "0.0" : "0") + " MB";
            return (b / 1073741824.0).ToString("0.00") + " GB";
        }
    }

    class NeuButton : Control
    {
        bool over, down; public bool Primary;
        public NeuButton(string t) { Text = t; Font = Ui.F(12.5f, true); Cursor = Cursors.Hand; SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint | ControlStyles.ResizeRedraw, true); }
        protected override void OnMouseEnter(EventArgs e) { over = true; Invalidate(); base.OnMouseEnter(e); }
        protected override void OnMouseLeave(EventArgs e) { over = down = false; Invalidate(); base.OnMouseLeave(e); }
        protected override void OnMouseDown(MouseEventArgs e) { down = true; Invalidate(); base.OnMouseDown(e); }
        protected override void OnMouseUp(MouseEventArgs e) { down = false; Invalidate(); base.OnMouseUp(e); }
        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics; g.SmoothingMode = SmoothingMode.AntiAlias; g.Clear(Ui.Bg);
            var r = new RectangleF(4 * Ui.S, 3 * Ui.S, Width - 9 * Ui.S, Height - 8 * Ui.S);
            Color face = Primary ? (over ? Ui.Mix(Ui.Blue, Color.White, 0.1f) : Ui.Blue) : (over ? Color.White : Color.FromArgb(0xF7, 0xF9, 0xFC));
            if (Primary && !down)
            {
                Ui.Raised(g, r, 9 * Ui.S, false, Ui.Bg);
                using (var p = Ui.Round(r, 9 * Ui.S)) using (var b = new SolidBrush(face)) g.FillPath(b, p);
            }
            else Ui.Raised(g, r, 9 * Ui.S, down, face);
            var tr = Rectangle.Round(r); if (down) tr.Offset(0, 1);
            Ui.Text(g, Text, Font, Primary ? Color.White : Ui.Ink, tr, TextFormatFlags.HorizontalCenter);
        }
    }

    /// <summary>Fayllar ro'yxati: har qator — bitta fayl, qator foni uning foizi bo'yicha to'ladi.</summary>
    class FileList : Control
    {
        public readonly List<Item> Items = new List<Item>();   // lock (Items)
        public event Action<Item> Remove, Retry;
        public new bool DragOver;
        int top, hover = -1, dragY = -1, dragTop; bool hoverX;
        public DateTime UserScrolled = DateTime.MinValue;
        readonly Font fName = Ui.F(12.5f), fSmall = Ui.F(11f), fPct = Ui.F(11.5f, true), fExt = Ui.F(8.5f, true), fBig = Ui.F(15f, true);
        readonly ToolTip tip = new ToolTip { InitialDelay = 400, ReshowDelay = 200 };
        string tipText = "";

        public FileList() { SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint | ControlStyles.ResizeRedraw | ControlStyles.Selectable, true); }

        int RowH { get { return Ui.P(23); } }
        int Pad { get { return Ui.P(5); } }
        int Count { get { lock (Items) return Items.Count; } }
        int ViewH { get { return Height - Pad * 2; } }
        int MaxTop { get { return Math.Max(0, Count * RowH - ViewH); } }
        bool Bar { get { return MaxTop > 0; } }

        public void Follow(Item it)
        {
            if ((DateTime.Now - UserScrolled).TotalSeconds < 6) return;
            int i; lock (Items) i = Items.IndexOf(it);
            if (i < 0) return;
            int y = i * RowH;
            if (y < top || y + RowH * 2 > top + ViewH) top = Math.Max(0, Math.Min(MaxTop, y - ViewH / 3));
        }

        static Color ExtColor(string e)
        {
            switch (e)
            {
                case "mp3": case "wav": case "flac": case "m4a": case "ogg": return Color.FromArgb(0x8E, 0x5B, 0xD0);
                case "mp4": case "mkv": case "avi": case "mov": case "webm": case "3gp": return Color.FromArgb(0xE0, 0x5A, 0x4E);
                case "jpg": case "jpeg": case "png": case "gif": case "webp": case "heic": case "bmp": return Color.FromArgb(0xD9, 0x8A, 0x1F);
                case "apk": case "exe": return Color.FromArgb(0x2B, 0xA8, 0x6C);
                case "pdf": return Color.FromArgb(0xC9, 0x3B, 0x3B);
                case "zip": case "rar": case "7z": return Color.FromArgb(0x7A, 0x68, 0x50);
                case "doc": case "docx": case "txt": return Color.FromArgb(0x2F, 0x6F, 0xC9);
                case "xls": case "xlsx": case "csv": return Color.FromArgb(0x1E, 0x7F, 0x4F);
                default: return Color.FromArgb(0x7C, 0x88, 0x98);
            }
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics; g.SmoothingMode = SmoothingMode.AntiAlias; g.Clear(Ui.Bg);
            float S = Ui.S;
            var box = new RectangleF(1, 1, Width - 3, Height - 3);
            using (var p = Ui.Round(box, 12 * S))
            {
                using (var b = new SolidBrush(DragOver ? Color.FromArgb(0xE6, 0xF2, 0xFF) : Color.White)) g.FillPath(b, p);
                using (var pen = new Pen(DragOver ? Ui.Blue : Color.FromArgb(0xD9, 0xDF, 0xE8), DragOver ? 2 * S : S)) g.DrawPath(pen, p);
            }
            Item[] vis; int first, n;
            top = Math.Max(0, Math.Min(top, MaxTop));
            first = top / RowH;
            lock (Items) { n = Items.Count; vis = Items.Skip(first).Take(ViewH / RowH + 2).ToArray(); }
            if (n == 0) { Empty(g); return; }

            g.SetClip(new Rectangle(Pad, Pad, Width - Pad * 2, ViewH));
            int right = Width - Pad - (Bar ? Ui.P(9) : 0);
            for (int k = 0; k < vis.Length; k++)
            {
                var it = vis[k]; int i = first + k;
                var r = new Rectangle(Pad, Pad + i * RowH - top, right - Pad, RowH);
                if (r.Y >= Pad + ViewH) break;
                Row(g, it, r, i == hover);
            }
            g.ResetClip();
            if (Bar)
            {
                var t = Thumb();
                using (var p = Ui.Round(t, t.Width / 2f)) using (var b = new SolidBrush(dragY >= 0 ? Color.FromArgb(0x9A, 0xA6, 0xB6) : Color.FromArgb(0xC8, 0xD0, 0xDB))) g.FillPath(b, p);
            }
        }

        Rectangle Thumb()
        {
            int h = Math.Max(Ui.P(24), (int)((long)ViewH * ViewH / (Count * RowH)));
            int y = Pad + (int)((long)(ViewH - h) * top / Math.Max(1, MaxTop));
            return new Rectangle(Width - Pad - Ui.P(6), y, Ui.P(5), h);
        }

        void Empty(Graphics g)
        {
            float S = Ui.S; int cx = Width / 2, cy = Height / 2 - Ui.P(34);
            using (var pen = new Pen(Ui.Blue, 3.2f * S) { StartCap = LineCap.Round, EndCap = LineCap.Round, LineJoin = LineJoin.Round })
            {
                g.DrawLine(pen, cx, cy + 12 * S, cx, cy - 14 * S);
                g.DrawLines(pen, new[] { new PointF(cx - 10 * S, cy - 4 * S), new PointF(cx, cy - 14 * S), new PointF(cx + 10 * S, cy - 4 * S) });
                g.DrawLines(pen, new[] { new PointF(cx - 18 * S, cy + 10 * S), new PointF(cx - 18 * S, cy + 20 * S), new PointF(cx + 18 * S, cy + 20 * S), new PointF(cx + 18 * S, cy + 10 * S) });
            }
            Ui.Text(g, "Fayllarni shu yerga tashlang", fBig, Ui.Ink, new Rectangle(0, cy + Ui.P(32), Width, Ui.P(24)), TextFormatFlags.HorizontalCenter);
            Ui.Text(g, "yoki bosib tanlang", fName, Ui.Soft, new Rectangle(0, cy + Ui.P(56), Width, Ui.P(20)), TextFormatFlags.HorizontalCenter);
        }

        void Row(Graphics g, Item it, Rectangle r, bool hot)
        {
            float S = Ui.S; var st = it.State; int pct = it.Pct;
            var body = new RectangleF(r.X, r.Y + S, r.Width, r.Height - 2 * S);
            if (hot) using (var p = Ui.Round(body, 6 * S)) using (var b = new SolidBrush(Color.FromArgb(0xF1, 0xF4, 0xF8))) g.FillPath(b, p);
            if (st == St.Sending)
            {
                using (var p = Ui.Round(body, 6 * S))
                {
                    using (var b = new SolidBrush(Color.FromArgb(0xEC, 0xF4, 0xFD))) g.FillPath(b, p);
                    var old = g.Save(); g.SetClip(p, CombineMode.Intersect);
                    using (var b = new SolidBrush(Color.FromArgb(0xB9, 0xDB, 0xFA))) g.FillRectangle(b, body.X, body.Y, body.Width * pct / 100f, body.Height);
                    using (var b = new SolidBrush(Ui.Blue)) g.FillRectangle(b, body.X, body.Bottom - 2 * S, body.Width * pct / 100f, 2 * S);
                    g.Restore(old);
                }
            }
            // tur belgisi
            var badge = new RectangleF(r.X + 5 * S, r.Y + (r.Height - 14 * S) / 2, 30 * S, 14 * S);
            using (var p = Ui.Round(badge, 4 * S)) using (var b = new SolidBrush(ExtColor(it.Ext))) g.FillPath(b, p);
            Ui.Text(g, it.Ext.Length == 0 ? "—" : (it.Ext.Length > 4 ? it.Ext.Substring(0, 4) : it.Ext).ToUpperInvariant(), fExt, Color.White, Rectangle.Round(badge), TextFormatFlags.HorizontalCenter);

            int xr = r.Right - Ui.P(4);
            // o'ng chekka: holat
            int stW = Ui.P(38);
            var sr = new Rectangle(xr - stW, r.Y, stW, r.Height);
            float cx = sr.Right - 9 * S, cy = r.Y + r.Height / 2f;
            if (hot && st != St.Done && st != St.Error || hot && hoverX)
                using (var pen = new Pen(hoverX ? Ui.Red : Ui.Soft, 1.8f * S) { StartCap = LineCap.Round, EndCap = LineCap.Round })
                { float q = 3.6f * S; g.DrawLine(pen, cx - q, cy - q, cx + q, cy + q); g.DrawLine(pen, cx - q, cy + q, cx + q, cy - q); }
            else if (st == St.Done)
                using (var pen = new Pen(Ui.Green, 2.2f * S) { StartCap = LineCap.Round, EndCap = LineCap.Round, LineJoin = LineJoin.Round })
                    g.DrawLines(pen, new[] { new PointF(cx - 5 * S, cy), new PointF(cx - 1.5f * S, cy + 3.6f * S), new PointF(cx + 5 * S, cy - 4 * S) });
            else if (st == St.Error) Ui.Text(g, "xato", fPct, Ui.Red, sr, TextFormatFlags.Right);
            else Ui.Text(g, pct + "%", fPct, st == St.Sending ? Ui.Blue : Color.FromArgb(0xA3, 0xAD, 0xBA), sr, TextFormatFlags.Right);

            int szW = Ui.P(54);
            var zr = new Rectangle(sr.X - szW, r.Y, szW, r.Height);
            Ui.Text(g, Ui.Human(it.Size), fSmall, Ui.Soft, zr, TextFormatFlags.Right);
            int x = r.X + Ui.P(41);
            Ui.Text(g, it.Rel, fName, st == St.Error ? Ui.Red : st == St.Done ? Ui.Soft : Ui.Ink, new Rectangle(x, r.Y, zr.X - x - Ui.P(2), r.Height), TextFormatFlags.Left | TextFormatFlags.EndEllipsis);
        }

        Item At(int y, out int idx)
        {
            idx = -1;
            if (y < Pad || y >= Pad + ViewH) return null;
            int i = (y - Pad + top) / RowH;
            lock (Items) { if (i < 0 || i >= Items.Count) return null; idx = i; return Items[i]; }
        }

        protected override void OnMouseMove(MouseEventArgs e)
        {
            base.OnMouseMove(e);
            if (dragY >= 0)
            {
                int room = ViewH - Thumb().Height;
                if (room > 0) top = Math.Max(0, Math.Min(MaxTop, dragTop + (int)((long)(e.Y - dragY) * MaxTop / room)));
                UserScrolled = DateTime.Now; Invalidate(); return;
            }
            int i; var it = At(e.Y, out i);
            int right = Width - Pad - (Bar ? Ui.P(9) : 0);
            bool x = it != null && e.X > right - Ui.P(24) && e.X <= right;
            if (i != hover || x != hoverX) { hover = i; hoverX = x; Invalidate(); }
            string t = it == null ? "" : x ? (it.State == St.Sending || it.State == St.Wait ? "Bekor qilish" : "Ro'yxatdan olish")
                : it.State == St.Error ? it.Rel + "\n" + it.Error + "\nQayta yuborish uchun bosing" : it.Rel;
            if (t != tipText) { tipText = t; tip.SetToolTip(this, t); }
            Cursor = it == null && Count > 0 ? Cursors.Default : it == null || x || it.State == St.Error ? Cursors.Hand : Cursors.Default;
        }
        protected override void OnMouseLeave(EventArgs e) { hover = -1; hoverX = false; Invalidate(); base.OnMouseLeave(e); }
        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e); Focus();
            if (e.Button == MouseButtons.Left && Bar && e.X >= Width - Pad - Ui.P(9))
            {
                var t = Thumb();
                if (e.Y < t.Top || e.Y > t.Bottom) { top = Math.Max(0, Math.Min(MaxTop, top + (e.Y < t.Top ? -ViewH : ViewH))); UserScrolled = DateTime.Now; }
                else { dragY = e.Y; dragTop = top; }
                Invalidate();
            }
        }
        protected override void OnMouseUp(MouseEventArgs e)
        {
            base.OnMouseUp(e);
            if (dragY >= 0) { dragY = -1; Invalidate(); return; }
            if (e.Button != MouseButtons.Left || Bar && e.X >= Width - Pad - Ui.P(9)) return;
            int i; var it = At(e.Y, out i);
            if (it == null) return;
            if (hoverX) { if (Remove != null) Remove(it); }
            else if (it.State == St.Error && Retry != null) Retry(it);
        }
        protected override void OnMouseWheel(MouseEventArgs e)
        {
            top = Math.Max(0, Math.Min(MaxTop, top - e.Delta * RowH * 3 / 120));
            UserScrolled = DateTime.Now; hover = -1; Invalidate(); base.OnMouseWheel(e);
        }
    }

    class MainForm : Form
    {
        const int UDP_PORT = 8766;
        readonly string cfgPath = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "WiFiYuklash", "oxirgi.txt");
        readonly string[] startArgs;
        readonly FileList list;
        readonly NeuButton btnFiles, btnFolder, btnClear, btnMenu;
        readonly Font fTitle = Ui.F(14f, true), fSub = Ui.F(11.5f), fFoot = Ui.F(11.5f);
        List<Phone> phones = new List<Phone>();
        Phone phone;                              // tanlangan telefon
        string status = "", foot = "";
        Color statusColor = Ui.Soft, footColor = Ui.Soft;
        volatile bool sending, discovering, connected, checking;
        double speed; long lastBytes; DateTime lastTime = DateTime.MinValue;
        int totalPct;

        public MainForm(string[] args)
        {
            startArgs = args;
            using (var g = CreateGraphics()) Ui.S = Math.Max(1f, g.DpiX / 96f);
            fTitle = Ui.F(14f, true); fSub = Ui.F(11.5f); fFoot = Ui.F(11.5f);
            AutoScaleMode = AutoScaleMode.None;
            Text = "WiFi Yuklash"; BackColor = Ui.Bg; DoubleBuffered = true;
            SetStyle(ControlStyles.ResizeRedraw, true);
            ClientSize = new Size(Ui.P(360), Ui.P(480));
            StartPosition = FormStartPosition.CenterScreen;
            try { Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch { }

            list = new FileList();
            btnFiles = new NeuButton("+ Fayl") { Primary = true };
            btnFolder = new NeuButton("+ Papka");
            btnClear = new NeuButton("Tozalash");
            btnMenu = new NeuButton("•••");
            Controls.AddRange(new Control[] { list, btnFiles, btnFolder, btnClear, btnMenu });

            btnFiles.Click += (s, e) => PickFiles();
            btnFolder.Click += (s, e) => PickFolder();
            btnClear.Click += (s, e) => ClearDone();
            btnMenu.Click += (s, e) => ShowMenu();
            list.Click += (s, e) => { if (list.Items.Count == 0) PickFiles(); };
            list.Remove += RemoveItem;
            list.Retry += it => { it.Error = null; it.Sent = 0; it.Old = false; it.State = St.Wait; list.Invalidate(); StartQueue(); };
            foreach (Control c in new Control[] { this, list })
            {
                c.AllowDrop = true;
                c.DragEnter += (s, e) => { if (e.Data.GetDataPresent(DataFormats.FileDrop)) { e.Effect = DragDropEffects.Copy; Drag(true); } };
                c.DragLeave += (s, e) => Drag(false);
                c.DragDrop += (s, e) => { Drag(false); var p = e.Data.GetData(DataFormats.FileDrop) as string[]; if (p != null) AddPaths(p); };
            }
            Layout += (s, e) => Place();
            Shown += (s, e) =>
            {
                MinimumSize = new Size(Ui.P(300) + Width - ClientSize.Width, Ui.P(260) + Height - ClientSize.Height);
                Place();
                Discover(false);
                var t1 = new System.Windows.Forms.Timer { Interval = 4000 }; t1.Tick += (a, b) => AutoTick(); t1.Start();
                var t2 = new System.Windows.Forms.Timer { Interval = 120 }; t2.Tick += (a, b) => Progress(); t2.Start();
                if (startArgs != null && startArgs.Length > 0) AddPaths(startArgs);
            };
        }

        void Drag(bool on) { list.DragOver = on; list.Invalidate(); }

        void Place()
        {
            if (btnMenu == null) return;
            int w = ClientSize.Width, h = ClientSize.Height, m = Ui.P(10), bh = Ui.P(38);
            btnMenu.Bounds = new Rectangle(w - Ui.P(6) - Ui.P(46), Ui.P(7), Ui.P(46), Ui.P(34));
            int by = h - bh - Ui.P(5);
            list.Bounds = new Rectangle(m, Ui.P(48), w - 2 * m, by - Ui.P(26) - Ui.P(48));
            int x = Ui.P(6), bw = (w - 2 * x) / 3;
            btnFiles.Bounds = new Rectangle(x, by, bw, bh);
            btnFolder.Bounds = new Rectangle(x + bw, by, bw, bh);
            btnClear.Bounds = new Rectangle(x + 2 * bw, by, w - x - (x + 2 * bw), bh);
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics; g.SmoothingMode = SmoothingMode.AntiAlias; float S = Ui.S; int w = ClientSize.Width;
            using (var b = new SolidBrush(connected ? Ui.Green : discovering && statusColor != Ui.Red ? Color.FromArgb(0xE0, 0xA0, 0x30) : Ui.Red))
            {
                using (var b2 = new SolidBrush(Color.FromArgb(45, b.Color))) g.FillEllipse(b2, 12 * S, 11 * S, 16 * S, 16 * S);
                g.FillEllipse(b, 16 * S, 15 * S, 8 * S, 8 * S);
            }
            int tw = btnMenu.Left - Ui.P(36);
            Ui.Text(g, connected && phone != null ? phone.Name : "WiFi Yuklash", fTitle, Ui.Ink, new Rectangle(Ui.P(34), Ui.P(7), tw, Ui.P(20)), TextFormatFlags.EndEllipsis);
            Ui.Text(g, status, fSub, statusColor, new Rectangle(Ui.P(34), Ui.P(26), tw, Ui.P(17)), TextFormatFlags.EndEllipsis);

            int y = list.Bottom + Ui.P(5);
            Ui.Text(g, foot, fFoot, footColor, new Rectangle(Ui.P(13), y - Ui.P(1), w - Ui.P(26), Ui.P(15)), TextFormatFlags.EndEllipsis);
            if (sending)
            {
                var r = new RectangleF(12 * S, y + 15 * S, w - 24 * S, 4 * S);
                using (var p = Ui.Round(r, 2 * S)) using (var b = new SolidBrush(Color.FromArgb(0xDD, 0xE3, 0xEB))) g.FillPath(b, p);
                if (totalPct > 0) { r.Width = Math.Max(4 * S, r.Width * totalPct / 100f); using (var p = Ui.Round(r, 2 * S)) using (var b = new SolidBrush(Ui.Blue)) g.FillPath(b, p); }
            }
        }

        void SetStatus(string s, Color c) { status = s; statusColor = c; Invalidate(); }
        void SetFoot(string s, Color c) { foot = s; footColor = c; Invalidate(); }

        void ShowMenu()
        {
            var m = new ContextMenuStrip { Font = Ui.F(12.5f), ShowImageMargin = phones.Count > 0 };
            foreach (var p in phones)
            {
                var ph = p;
                var mi = new ToolStripMenuItem(p.Name + "  (" + p.Ip + ")") { Checked = connected && phone != null && phone.Ip == p.Ip };
                mi.Click += (s, e) => { if (!sending) Connect(ph); };
                m.Items.Add(mi);
            }
            if (phones.Count > 0) m.Items.Add(new ToolStripSeparator());
            m.Items.Add("Telefonlarni qidirish", null, (s, e) => Discover(true));
            m.Items.Add("IP manzilni qo'lda kiritish…", null, (s, e) => ManualIp());
            m.Items.Add(new ToolStripSeparator());
            m.Items.Add("Sichqoncha o'ng tugmasi menyusiga qo'shish", null, (s, e) => AddToSendTo());
            m.Show(btnMenu, new Point(btnMenu.Width, btnMenu.Height), ToolStripDropDownDirection.BelowLeft);
        }

        // ---------------- Telefonni topish ----------------
        void Discover(bool manual)
        {
            if (discovering || sending) return;
            discovering = true;
            bool all = manual;
            if (manual || !connected)
            {
                string n = LastName();
                SetStatus(n != null && !manual ? "Ulanilmoqda: " + n + "…" : "Telefon qidirilmoqda…", Ui.Soft);
            }
            new Thread(() =>
            {
                List<Phone> found;
                try { found = DiscoverWork(all); } catch { found = new List<Phone>(); }
                UI(() => ApplyFound(found));
            }) { IsBackground = true }.Start();
        }

        List<Phone> DiscoverWork(bool all)
        {
            var found = new List<Phone>();
            string lastIp = LastIp(), lastName = LastName();
            // 1) Avval oxirgi telefonning manzilini to'g'ridan-to'g'ri tekshiramiz — eng tez yo'l
            var quick = Probe(lastIp);
            if (quick != null) { found.Add(quick); if (!all) return found; }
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
                                if (!all && lastName != null && s[1] == lastName) break;   // oxirgi telefon topildi — kutmaymiz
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
            if (sending) return;
            if (found.Count == 0)
            {
                connected = false; phones.Clear();
                SetStatus("Telefon topilmadi — telefonda ilova yoqiqmi?", Ui.Red);
                return;
            }
            phones = found;
            string lastName = LastName();
            Connect(found.FirstOrDefault(f => phone != null && f.Ip == phone.Ip) ?? found.FirstOrDefault(f => f.Name == lastName) ?? found[0]);
        }

        void Connect(Phone p)
        {
            phone = p; connected = true;
            SetStatus("Ulandi  →  " + p.Folder, Ui.Green);
            SaveLast(p);
            StartQueue();
        }

        // Har 4 soniyada: ulanmagan bo'lsa qidiradi, ulangan bo'lsa telefon hali bormi tekshiradi
        void AutoTick()
        {
            if (discovering || sending || checking) return;
            if (!connected || phone == null) { Discover(false); return; }
            var p = phone; checking = true;
            new Thread(() =>
            {
                var alive = Probe(p.Ip);
                UI(() =>
                {
                    checking = false;
                    if (sending || phone != p) return;
                    if (alive != null) { if (alive.Folder != p.Folder) { p.Folder = alive.Folder; Connect(p); } return; }
                    connected = false;
                    SetStatus("Aloqa uzildi — qayta ulanilmoqda…", Ui.Red);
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
            using (var f = new Form { Text = "Telefon IP manzili", AutoScaleMode = AutoScaleMode.None, ClientSize = new Size(Ui.P(310), Ui.P(122)), FormBorderStyle = FormBorderStyle.FixedDialog, StartPosition = FormStartPosition.CenterParent, MaximizeBox = false, MinimizeBox = false, BackColor = Ui.Bg, Font = Ui.F(12.5f) })
            {
                var l = new Label { Text = "Telefondagi ilovada ko'rsatilgan manzil\n(masalan 192.168.1.5):", Location = new Point(Ui.P(12), Ui.P(8)), Size = new Size(Ui.P(290), Ui.P(38)) };
                var t = new TextBox { Location = new Point(Ui.P(12), Ui.P(48)), Width = Ui.P(286), Text = LastIp() ?? "" };
                var ok = new Button { Text = "Ulanish", Location = new Point(Ui.P(198), Ui.P(82)), Size = new Size(Ui.P(100), Ui.P(30)), DialogResult = DialogResult.OK };
                f.Controls.AddRange(new Control[] { l, t, ok }); f.AcceptButton = ok;
                if (f.ShowDialog(this) != DialogResult.OK) return;
                string ip = t.Text.Trim();
                int c = ip.IndexOf(':'); if (c > 0) ip = ip.Substring(0, c);
                if (ip.Length == 0) return;
                SetStatus("Tekshirilmoqda: " + ip + "…", Ui.Soft);
                new Thread(() =>
                {
                    var p = Probe(ip);
                    UI(() =>
                    {
                        if (p == null) { connected = false; SetStatus(ip + " javob bermadi. Ilova yoqiqmi?", Ui.Red); return; }
                        if (sending) return;
                        phones.RemoveAll(q => q.Ip == ip); phones.Insert(0, p); Connect(p);
                    });
                }) { IsBackground = true }.Start();
            }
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

        static Item Make(string full, string rel)
        {
            var it = new Item { Full = full, Rel = rel, Ext = Path.GetExtension(rel).TrimStart('.').ToLowerInvariant() };
            try { it.Size = new FileInfo(full).Length; } catch (Exception ex) { it.State = St.Error; it.Error = ex.Message; }
            return it;
        }

        void AddPaths(string[] paths)
        {
            new Thread(() =>
            {
                foreach (var p in paths)
                {
                    var add = new List<Item>();
                    try
                    {
                        if (File.Exists(p)) add.Add(Make(p, Path.GetFileName(p)));
                        else if (Directory.Exists(p))
                        {
                            string root = Path.GetDirectoryName(p.TrimEnd('\\', '/')) ?? "";
                            foreach (var f in Directory.GetFiles(p, "*", SearchOption.AllDirectories))
                                add.Add(Make(f, f.Substring(root.Length).TrimStart('\\', '/').Replace('\\', '/')));
                        }
                    }
                    catch (Exception ex) { add.Add(new Item { Full = p, Rel = p, Ext = "", State = St.Error, Error = ex.Message }); }
                    lock (list.Items) list.Items.AddRange(add);
                }
                UI(() => { list.Invalidate(); StartQueue(); });
            }) { IsBackground = true }.Start();
        }

        void RemoveItem(Item it)
        {
            it.Cancel = true;                                   // yuborilayotgan bo'lsa to'xtaydi
            lock (list.Items) list.Items.Remove(it);
            list.Invalidate();
        }

        void ClearDone()
        {
            lock (list.Items) list.Items.RemoveAll(i => i.State == St.Done || i.State == St.Error);
            list.Invalidate(); if (!sending) SetFoot("", Ui.Soft);
        }

        // ---------------- Yuborish ----------------
        void StartQueue()
        {
            if (sending) return;
            int n; lock (list.Items) n = list.Items.Count(i => i.State == St.Wait);
            if (n == 0) return;
            if (phone == null || !connected) { SetFoot(n + " ta fayl kutmoqda — telefon ulanishi bilan yuboriladi", Ui.Soft); return; }
            sending = true; speed = 0; lastTime = DateTime.MinValue;
            var p = phone;
            new Thread(() => { try { Worker(p); } catch (Exception ex) { sending = false; UI(() => SetFoot("Xato: " + ex.Message, Ui.Red)); } }) { IsBackground = true }.Start();
        }

        /// <summary>Taymer: ro'yxat, umumiy foiz va tezlikni yangilaydi.</summary>
        void Progress()
        {
            if (!sending) return;
            Item cur; long total, sent; int left, all;
            lock (list.Items)
            {
                var b = list.Items.Where(i => !i.Old && i.State != St.Error).ToList();
                cur = b.FirstOrDefault(i => i.State == St.Sending);
                total = b.Sum(i => i.Size); sent = b.Sum(i => i.State == St.Done ? i.Size : Interlocked.Read(ref i.Sent));
                all = b.Count; left = b.Count(i => i.State != St.Done);
            }
            var now = DateTime.Now;
            if (lastTime == DateTime.MinValue || sent < lastBytes) { lastTime = now; lastBytes = sent; }
            else if ((now - lastTime).TotalMilliseconds >= 500)
            {
                double v = (sent - lastBytes) / (now - lastTime).TotalSeconds;
                speed = speed <= 0 ? v : speed * 0.6 + v * 0.4; lastTime = now; lastBytes = sent;
            }
            totalPct = total == 0 ? 0 : (int)Math.Min(100, sent * 100 / total);
            string eta = "";
            if (speed > 1000) { long sec = (long)((total - sent) / speed); eta = "  •  " + (sec >= 60 ? sec / 60 + " daq " + sec % 60 + " s" : sec + " s"); }
            SetFoot("Jami " + totalPct + "%  •  " + (all - left) + "/" + all + " ta  •  " + Ui.Human((long)speed) + "/s" + eta, Ui.Soft);
            if (cur != null) list.Follow(cur);
            list.Invalidate();
        }

        void Worker(Phone p)
        {
            int ok = 0, bad = 0;
            while (true)
            {
                Item it; int left;
                lock (list.Items) { it = list.Items.FirstOrDefault(i => i.State == St.Wait); if (it != null) { it.Sent = 0; it.State = St.Sending; } left = list.Items.Count(i => i.State == St.Wait); }
                if (it == null) break;
                Exception err = null;
                for (int attempt = 1; attempt <= 3 && !it.Cancel; attempt++)
                {
                    try
                    {
                        if (attempt > 1) Thread.Sleep(2000);
                        Interlocked.Exchange(ref it.Sent, 0);
                        Send(p, it, left); err = null; break;
                    }
                    catch (Exception ex) { err = ex; if (ex is FileNotFoundException || ex is UnauthorizedAccessException) break; }
                }
                if (it.Cancel) continue;
                if (err == null) { it.State = St.Done; ok++; continue; }
                if (Probe(p.Ip) == null)
                {
                    // Telefon yo'qoldi: fayl navbatda qoladi, qayta ulanganda o'zi davom etadi
                    Interlocked.Exchange(ref it.Sent, 0); it.State = St.Wait;
                    UI(() =>
                    {
                        sending = false; connected = false;
                        SetFoot("Telefon uzildi — qolgan fayllar navbatda kutmoqda", Ui.Red);
                        SetStatus("Aloqa uzildi — qayta ulanilmoqda…", Ui.Red);
                        list.Invalidate(); Discover(false);
                    });
                    return;
                }
                it.Error = Short(err); it.State = St.Error; bad++;
            }
            UI(() =>
            {
                sending = false;
                lock (list.Items) foreach (var i in list.Items) if (i.State == St.Done || i.State == St.Error) i.Old = true;
                if (ok + bad > 0) SetFoot(bad == 0 ? "Tayyor: " + ok + " ta fayl yuborildi" : ok + " ta yuborildi, " + bad + " ta xato (qayta yuborish: ustiga bosing)", bad == 0 ? Ui.Green : Ui.Red);
                else SetFoot("", Ui.Soft);
                list.Invalidate();
                StartQueue();
            });
        }

        void Send(Phone p, Item it, int left)
        {
            using (var fs = new FileStream(it.Full, FileMode.Open, FileAccess.Read, FileShare.ReadWrite, 1 << 16))
            {
                long len = fs.Length;
                var rq = (HttpWebRequest)WebRequest.Create("http://" + p.Ip + ":" + p.Port + "/upload?left=" + left + "&path=" + Uri.EscapeDataString(it.Rel));
                rq.Method = "PUT"; rq.Proxy = null; rq.KeepAlive = false; rq.SendChunked = false; rq.AllowWriteStreamBuffering = false;
                rq.ServicePoint.Expect100Continue = false;
                rq.ContentLength = len; rq.ContentType = "application/octet-stream";
                // Umumiy vaqt chegarasi yo'q; faqat aloqa 1 daqiqa butunlay to'xtab qolsa uziladi
                rq.Timeout = Timeout.Infinite; rq.ReadWriteTimeout = 60000;
                try
                {
                    var os = rq.GetRequestStream();
                    var buf = new byte[128 * 1024]; long done = 0;
                    while (done < len)
                    {
                        if (it.Cancel) { rq.Abort(); return; }
                        int r = fs.Read(buf, 0, (int)Math.Min(buf.Length, len - done));
                        if (r <= 0) { rq.Abort(); throw new IOException("Fayl yuborish paytida o'zgardi"); }
                        os.Write(buf, 0, r); done += r;
                        Interlocked.Exchange(ref it.Sent, done);
                    }
                    os.Close();
                    rq.Timeout = 60000;
                    using (rq.GetResponse()) { }
                }
                catch (WebException we)
                {
                    if (we.Response == null) throw;
                    using (var sr = new StreamReader(we.Response.GetResponseStream(), Encoding.UTF8)) throw new Exception(sr.ReadToEnd());
                }
                finally { try { rq.Abort(); } catch { } }
            }
        }

        static string Short(Exception ex)
        {
            if (ex is FileNotFoundException) return "Fayl topilmadi";
            return ex is WebException ? "Telefon bilan aloqa uzildi" : ex.Message;
        }

        void UI(Action a) { try { BeginInvoke(a); } catch { } }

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
