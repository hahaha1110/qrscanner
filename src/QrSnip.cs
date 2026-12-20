using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Reflection;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;
using ZXing;
using ZXing.Common;

[assembly: AssemblyTitle("QR 캡처")]
[assembly: AssemblyVersion("1.0.0.0")]

namespace QrSnip
{
    static class Program
    {
        [STAThread]
        static void Main()
        {
            // zxing.dll은 EXE 안에 내장되어 있으므로 필요할 때 리소스에서 불러온다.
            AppDomain.CurrentDomain.AssemblyResolve += delegate(object s, ResolveEventArgs e)
            {
                if (new AssemblyName(e.Name).Name != "zxing") return null;
                using (var stream = Assembly.GetExecutingAssembly().GetManifestResourceStream("zxing.dll"))
                {
                    var data = new byte[stream.Length];
                    int read = 0;
                    while (read < data.Length) read += stream.Read(data, read, data.Length - read);
                    return Assembly.Load(data);
                }
            };

            bool first;
            using (new Mutex(true, "QrSnip.SingleInstance", out first))
            {
                if (!first)
                {
                    // 이미 실행 중이면 기존 창을 앞으로 가져온다.
                    Native.AllowSetForegroundWindow(-1);
                    Native.PostMessage(new IntPtr(0xFFFF), Native.ShowMessage, IntPtr.Zero, IntPtr.Zero);
                    return;
                }
                Run();
            }
        }

        [MethodImpl(MethodImplOptions.NoInlining)]
        static void Run()
        {
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new MainForm());
        }
    }

    static class Native
    {
        public const int WM_HOTKEY = 0x0312;
        public static readonly int ShowMessage = RegisterWindowMessage("QrSnip.Show");

        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        static extern int RegisterWindowMessage(string name);
        [DllImport("user32.dll")]
        public static extern bool PostMessage(IntPtr hwnd, int msg, IntPtr w, IntPtr l);
        [DllImport("user32.dll")]
        public static extern bool AllowSetForegroundWindow(int pid);
        [DllImport("user32.dll")]
        public static extern bool SetForegroundWindow(IntPtr hwnd);
        [DllImport("user32.dll")]
        public static extern bool RegisterHotKey(IntPtr hwnd, int id, uint modifiers, uint key);
        [DllImport("user32.dll")]
        public static extern bool UnregisterHotKey(IntPtr hwnd, int id);

        struct RECT { public int Left, Top, Right, Bottom; }
        delegate bool EnumProc(IntPtr hwnd, IntPtr l);
        [DllImport("user32.dll")]
        static extern bool EnumWindows(EnumProc proc, IntPtr l);
        [DllImport("user32.dll")]
        static extern bool IsWindowVisible(IntPtr hwnd);
        [DllImport("user32.dll")]
        static extern bool IsIconic(IntPtr hwnd);
        [DllImport("user32.dll")]
        static extern int GetWindowLong(IntPtr hwnd, int index);
        [DllImport("user32.dll")]
        static extern uint GetWindowThreadProcessId(IntPtr hwnd, out uint pid);
        [DllImport("dwmapi.dll")]
        static extern int DwmGetWindowAttribute(IntPtr hwnd, int attribute, out RECT value, int size);
        [DllImport("dwmapi.dll")]
        static extern int DwmGetWindowAttribute(IntPtr hwnd, int attribute, out int value, int size);

        /// <summary>화면에 보이는 창들의 영역을 맨 앞 창부터 차례로 돌려준다. (이 프로그램은 제외)</summary>
        public static List<Rectangle> VisibleWindows()
        {
            var found = new List<Rectangle>();
            uint self = (uint)Process.GetCurrentProcess().Id;
            EnumWindows(delegate(IntPtr hwnd, IntPtr l)
            {
                uint pid;
                int cloaked;
                RECT r;
                GetWindowThreadProcessId(hwnd, out pid);
                if (pid == self || !IsWindowVisible(hwnd) || IsIconic(hwnd)) return true;
                // WS_EX_TRANSPARENT: 클릭이 통과하는 투명 오버레이 창
                if ((GetWindowLong(hwnd, -20) & 0x20) != 0) return true;
                // DWMWA_CLOAKED: 다른 가상 데스크톱 등에 있어 실제로는 안 보이는 창
                if (DwmGetWindowAttribute(hwnd, 14, out cloaked, 4) == 0 && cloaked != 0) return true;
                // DWMWA_EXTENDED_FRAME_BOUNDS: 그림자를 뺀 실제 창 테두리
                if (DwmGetWindowAttribute(hwnd, 9, out r, 16) != 0) return true;
                Rectangle bounds = Rectangle.FromLTRB(r.Left, r.Top, r.Right, r.Bottom);
                if (bounds.Width >= 10 && bounds.Height >= 10) found.Add(bounds);
                return true;
            }, IntPtr.Zero);
            return found;
        }
    }

    /// <summary>이미지에서 QR 코드를 찾아 내용을 돌려준다.</summary>
    public static class QrDecoder
    {
        /// <param name="all">true면 넓은 화면을 구역별로도 훑어 모든 QR을 모은다.</param>
        public static List<string> Decode(Bitmap source, bool all)
        {
            List<string> texts = DecodeAtScales(source, new[] { 1.0, 2.0, 3.0, 0.5 });
            if (texts.Count > 0 && !all) return texts;

            // 복잡한 화면 속 작은 QR은 한 번에 못 찾을 수 있어 절반씩 겹치는 구역으로 나눠 다시 본다.
            int tile = Math.Max(800, Math.Max(source.Width, source.Height) / 4);
            if (source.Width <= tile && source.Height <= tile) return texts;
            int step = tile / 2;
            var areas = new List<Rectangle>();
            for (int y = 0; y == 0 || y + step < source.Height; y += step)
                for (int x = 0; x == 0 || x + step < source.Width; x += step)
                    areas.Add(new Rectangle(x, y, Math.Min(tile, source.Width - x), Math.Min(tile, source.Height - y)));

            var found = new List<string>[areas.Count];
            Parallel.For(0, areas.Count, delegate(int i)
            {
                Bitmap part;
                lock (source) part = source.Clone(areas[i], PixelFormat.Format24bppRgb); // Bitmap은 동시 접근 불가
                using (part) found[i] = DecodeAtScales(part, new[] { 1.0, 2.0 });
            });
            foreach (List<string> list in found)
                foreach (string t in list)
                    if (!texts.Contains(t)) texts.Add(t);
            return texts;
        }

        static List<string> DecodeAtScales(Bitmap source, double[] scales)
        {
            // 작은 QR, 큰 QR, 색이 반전된 QR(다크 모드)까지 차례로 시도한다.
            foreach (double scale in scales)
            {
                double w = source.Width * scale, h = source.Height * scale;
                if (scale > 1 && w * h > 2.6e6) continue; // 큰 이미지의 확대는 구역별 검사가 맡는다
                if (w < 10 || h < 10) continue;
                foreach (bool invert in new[] { false, true })
                {
                    using (Bitmap prepared = Prepare(source, (int)w, (int)h, invert))
                    {
                        List<string> found = Read(prepared);
                        if (found.Count > 0) return found;
                    }
                }
            }
            return new List<string>();
        }

        // 테두리에 바짝 붙여 잘라도 인식되도록 흰 여백을 둘러 준다.
        static Bitmap Prepare(Bitmap source, int w, int h, bool invert)
        {
            const int pad = 24;
            var result = new Bitmap(w + pad * 2, h + pad * 2, PixelFormat.Format24bppRgb);
            using (Graphics g = Graphics.FromImage(result))
            using (var attributes = new ImageAttributes())
            {
                g.Clear(Color.White);
                g.InterpolationMode = InterpolationMode.HighQualityBicubic;
                g.PixelOffsetMode = PixelOffsetMode.Half;
                attributes.SetWrapMode(WrapMode.TileFlipXY);
                if (invert)
                {
                    attributes.SetColorMatrix(new ColorMatrix(new[]
                    {
                        new float[] { -1, 0, 0, 0, 0 },
                        new float[] { 0, -1, 0, 0, 0 },
                        new float[] { 0, 0, -1, 0, 0 },
                        new float[] { 0, 0, 0, 1, 0 },
                        new float[] { 1, 1, 1, 0, 1 }
                    }));
                }
                g.DrawImage(source, new Rectangle(pad, pad, w, h),
                    0, 0, source.Width, source.Height, GraphicsUnit.Pixel, attributes);
            }
            return result;
        }

        static List<string> Read(Bitmap image)
        {
            var reader = new BarcodeReader
            {
                AutoRotate = false,
                Options = new DecodingOptions
                {
                    TryHarder = true,
                    PossibleFormats = new List<BarcodeFormat> { BarcodeFormat.QR_CODE }
                }
            };
            var texts = new List<string>();
            Result[] many = reader.DecodeMultiple(image);
            if (many != null)
                foreach (Result r in many) Add(texts, r);
            if (texts.Count == 0) Add(texts, reader.Decode(image));
            return texts;
        }

        static void Add(List<string> texts, Result r)
        {
            if (r != null && !string.IsNullOrEmpty(r.Text) && !texts.Contains(r.Text)) texts.Add(r.Text);
        }

        /// <summary>웹 주소이면 열 수 있는 URL을, 아니면 null을 돌려준다. http/https만 허용한다.</summary>
        public static string ToWebUrl(string text)
        {
            string t = text.Trim();
            if (t.StartsWith("www.", StringComparison.OrdinalIgnoreCase)) t = "http://" + t;
            Uri uri;
            if (!Uri.TryCreate(t, UriKind.Absolute, out uri)) return null;
            if (uri.Scheme != Uri.UriSchemeHttp && uri.Scheme != Uri.UriSchemeHttps) return null;
            return uri.AbsoluteUri;
        }
    }

    /// <summary>정지된 화면 위에서 드래그로 영역을 고르거나 클릭으로 창을 고르는 전체 화면 창.</summary>
    public class OverlayForm : Form
    {
        readonly Bitmap screen;
        readonly Bitmap dimmed;
        Point start;
        Rectangle selection;
        bool dragging;
        readonly List<Rectangle> windows; // null이면 범위 지정 모드

        public Bitmap Captured { get; private set; }

        /// <summary>모든 모니터를 한 장으로 캡처한다.</summary>
        public static Bitmap CaptureScreen()
        {
            Rectangle area = SystemInformation.VirtualScreen;
            var image = new Bitmap(area.Width, area.Height, PixelFormat.Format32bppPArgb);
            using (Graphics g = Graphics.FromImage(image))
                g.CopyFromScreen(area.Location, Point.Empty, area.Size);
            return image;
        }

        public OverlayForm(bool pickWindow)
        {
            Rectangle area = SystemInformation.VirtualScreen;
            if (pickWindow)
            {
                windows = new List<Rectangle>();
                foreach (Rectangle w in Native.VisibleWindows())
                {
                    Rectangle r = Rectangle.Intersect(w, area);
                    r.Offset(-area.X, -area.Y);
                    if (r.Width >= 10 && r.Height >= 10) windows.Add(r);
                }
            }
            screen = CaptureScreen();
            dimmed = new Bitmap(area.Width, area.Height, PixelFormat.Format32bppPArgb);
            using (Graphics g = Graphics.FromImage(dimmed))
            using (var shade = new SolidBrush(Color.FromArgb(110, 0, 0, 0)))
            {
                var all = new Rectangle(Point.Empty, area.Size);
                g.DrawImage(screen, all, all, GraphicsUnit.Pixel);
                g.FillRectangle(shade, all);
            }

            AutoScaleMode = AutoScaleMode.None;
            FormBorderStyle = FormBorderStyle.None;
            StartPosition = FormStartPosition.Manual;
            Bounds = area;
            TopMost = true;
            ShowInTaskbar = false;
            KeyPreview = true;
            Cursor = pickWindow ? Cursors.Hand : Cursors.Cross;
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint
                | ControlStyles.OptimizedDoubleBuffer | ControlStyles.Opaque, true);
        }

        protected override void OnShown(EventArgs e)
        {
            base.OnShown(e);
            Native.SetForegroundWindow(Handle);
            Activate();
            if (windows != null) HighlightWindow(PointToClient(Cursor.Position));
        }

        void HighlightWindow(Point p)
        {
            Rectangle target = windows.Find(delegate(Rectangle w) { return w.Contains(p); });
            if (target != selection) SetSelection(target);
        }

        void Finish()
        {
            Captured = screen.Clone(selection, PixelFormat.Format24bppRgb);
            DialogResult = DialogResult.OK;
        }

        protected override void OnKeyDown(KeyEventArgs e)
        {
            if (e.KeyCode == Keys.Escape) DialogResult = DialogResult.Cancel;
            base.OnKeyDown(e);
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            if (e.Button == MouseButtons.Right) DialogResult = DialogResult.Cancel;
            if (e.Button != MouseButtons.Left) return;
            if (windows != null)
            {
                HighlightWindow(e.Location);
                if (!selection.IsEmpty) Finish();
                return;
            }
            dragging = true;
            start = e.Location;
            selection = new Rectangle(start, Size.Empty);
        }

        protected override void OnMouseMove(MouseEventArgs e)
        {
            if (windows != null) HighlightWindow(e.Location);
            else if (dragging) Select(e.Location);
        }

        protected override void OnMouseUp(MouseEventArgs e)
        {
            if (!dragging || e.Button != MouseButtons.Left) return;
            dragging = false;
            Select(e.Location);
            if (selection.Width < 10 || selection.Height < 10)
            {
                // 실수로 클릭한 경우: 취소하지 않고 다시 드래그하게 둔다.
                Select(start);
                return;
            }
            Finish();
        }

        void Select(Point p)
        {
            SetSelection(Rectangle.FromLTRB(Math.Min(start.X, p.X), Math.Min(start.Y, p.Y),
                Math.Max(start.X, p.X), Math.Max(start.Y, p.Y)));
        }

        void SetSelection(Rectangle area)
        {
            Rectangle old = selection;
            selection = area;
            selection.Intersect(new Rectangle(Point.Empty, screen.Size));
            Rectangle now = selection;
            old.Inflate(4, 4);
            now.Inflate(4, 4);
            Invalidate(old);
            Invalidate(now);
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.CompositingMode = CompositingMode.SourceCopy;
            g.DrawImage(dimmed, e.ClipRectangle, e.ClipRectangle, GraphicsUnit.Pixel);
            if (selection.Width > 0 && selection.Height > 0)
            {
                g.DrawImage(screen, selection, selection, GraphicsUnit.Pixel);
                using (var pen = new Pen(Color.FromArgb(0, 150, 255), 2)) g.DrawRectangle(pen, selection);
            }
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing)
            {
                screen.Dispose();
                dimmed.Dispose();
            }
            base.Dispose(disposing);
        }
    }

    /// <summary>QR이 여러 개일 때 하나를 고르는 창.</summary>
    class ChooseForm : Form
    {
        readonly ListBox list = new ListBox();

        public string Chosen { get { return (string)list.SelectedItem; } }

        public ChooseForm(List<string> texts)
        {
            SuspendLayout();
            AutoScaleDimensions = new SizeF(96, 96);
            AutoScaleMode = AutoScaleMode.Dpi;
            Font = new Font("맑은 고딕", 9.5f);
            Text = "QR 코드 " + texts.Count + "개를 찾았습니다";
            ClientSize = new Size(480, 220);
            MinimizeBox = MaximizeBox = false;
            TopMost = true;
            StartPosition = FormStartPosition.CenterScreen;

            list.SetBounds(12, 12, 456, 160);
            list.Anchor = AnchorStyles.Left | AnchorStyles.Top | AnchorStyles.Right | AnchorStyles.Bottom;
            list.HorizontalScrollbar = true;
            foreach (string t in texts) list.Items.Add(t);
            list.SelectedIndex = 0;
            list.DoubleClick += delegate { DialogResult = DialogResult.OK; };

            var ok = new Button { Text = "열기", DialogResult = DialogResult.OK };
            ok.SetBounds(292, 182, 84, 28);
            var cancel = new Button { Text = "취소", DialogResult = DialogResult.Cancel };
            cancel.SetBounds(384, 182, 84, 28);
            ok.Anchor = cancel.Anchor = AnchorStyles.Right | AnchorStyles.Bottom;

            Controls.AddRange(new Control[] { list, ok, cancel });
            AcceptButton = ok;
            CancelButton = cancel;
            ResumeLayout(false);
        }
    }

    public class MainForm : Form
    {
        const string Usage =
            "① 범위 지정: QR이 있는 부분을 드래그합니다.\n" +
            "② 창 선택: 원하는 창에 마우스를 올리고 클릭합니다.\n" +
            "③ 전체 화면: 누르면 바로 화면 전체에서 QR을 찾습니다.\n" +
            "④ 클립보드: 복사한 이미지에서 찾습니다. (Ctrl+V도 가능)\n" +
            "⑤ 이미지 파일: 파일을 고르거나 이 창에 끌어다 놓습니다.\n\n" +
            "• QR을 찾으면 주소가 브라우저에서 바로 열립니다.\n" +
            "• QR이 여러 개면 목록에서 고를 수 있습니다.\n" +
            "• 캡처 취소: ESC 또는 마우스 오른쪽 버튼\n" +
            "• Ctrl+Alt 단축키는 창을 최소화해도 동작합니다.";

        static readonly Keys[] Hotkeys = { Keys.Q, Keys.W, Keys.E };
        readonly bool[] registered = new bool[Hotkeys.Length];
        readonly Button copy = new Button();
        readonly Label status = new Label();
        readonly TextBox result = new TextBox();
        bool capturing;

        public MainForm()
        {
            SuspendLayout();
            AutoScaleDimensions = new SizeF(96, 96);
            AutoScaleMode = AutoScaleMode.Dpi;
            Font = new Font("맑은 고딕", 9.5f);
            Text = "QR 캡처";
            ClientSize = new Size(680, 324);
            FormBorderStyle = FormBorderStyle.FixedSingle;
            MaximizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;

            AddMode(0, "① 범위 지정  (Ctrl+Alt+Q)", CaptureRegion);
            AddMode(1, "② 창 선택  (Ctrl+Alt+W)", CaptureWindow);
            AddMode(2, "③ 전체 화면  (Ctrl+Alt+E)", CaptureFullScreen);
            AddMode(3, "④ 클립보드 이미지  (Ctrl+V)", ReadClipboard);
            AddMode(4, "⑤ 이미지 파일 열기", OpenImageFile);

            var help = new GroupBox { Text = "사용 방법" };
            help.SetBounds(254, 6, 414, 230);
            var usage = new Label { Text = Usage };
            usage.SetBounds(12, 26, 394, 196);
            help.Controls.Add(usage);

            status.SetBounds(12, 246, 656, 24);
            status.TextAlign = ContentAlignment.MiddleLeft;

            result.SetBounds(12, 280, 576, 26);
            result.ReadOnly = true;

            copy.Text = "복사";
            copy.SetBounds(596, 279, 72, 28);
            copy.Enabled = false;
            copy.Click += delegate
            {
                try { Clipboard.SetText(result.Text); status.Text = "복사했습니다."; }
                catch (ExternalException) { status.Text = "복사하지 못했습니다. 다시 시도해 주세요."; }
            };

            Controls.AddRange(new Control[] { help, status, result, copy });

            AllowDrop = true;
            DragEnter += delegate(object s, DragEventArgs e)
            {
                if (e.Data.GetDataPresent(DataFormats.FileDrop)) e.Effect = DragDropEffects.Copy;
            };
            DragDrop += delegate(object s, DragEventArgs e)
            {
                var files = e.Data.GetData(DataFormats.FileDrop) as string[];
                if (files == null || files.Length == 0) return;
                // 탐색기가 멈추지 않도록 끌어놓기가 끝난 뒤에 처리한다.
                BeginInvoke((MethodInvoker)delegate { Scan(delegate { return LoadImage(files[0]); }, true); });
            };
            ResumeLayout(false);
        }

        void AddMode(int index, string text, Action action)
        {
            var button = new Button { Text = text, TextAlign = ContentAlignment.MiddleLeft, TabIndex = index };
            button.Padding = new Padding(8, 0, 0, 0);
            button.SetBounds(12, 12 + index * 45, 230, 40);
            button.Click += delegate { action(); };
            Controls.Add(button);
        }

        protected override bool ProcessCmdKey(ref Message msg, Keys keyData)
        {
            if (keyData == (Keys.Control | Keys.V))
            {
                ReadClipboard();
                return true;
            }
            return base.ProcessCmdKey(ref msg, keyData);
        }

        protected override void OnHandleCreated(EventArgs e)
        {
            base.OnHandleCreated(e);
            var failed = new List<string>();
            for (int i = 0; i < Hotkeys.Length; i++)
            {
                // Ctrl+Alt+키 (0x4000: 누르고 있어도 한 번만 동작)
                registered[i] = Native.RegisterHotKey(Handle, i, 0x0001 | 0x0002 | 0x4000, (uint)Hotkeys[i]);
                if (!registered[i]) failed.Add("Ctrl+Alt+" + Hotkeys[i]);
            }
            status.Text = failed.Count == 0
                ? "원하는 방식을 선택하세요."
                : "다른 프로그램이 쓰고 있어 사용할 수 없는 단축키: " + string.Join(", ", failed);
        }

        protected override void OnHandleDestroyed(EventArgs e)
        {
            for (int i = 0; i < Hotkeys.Length; i++)
                if (registered[i]) Native.UnregisterHotKey(Handle, i);
            base.OnHandleDestroyed(e);
        }

        protected override void WndProc(ref Message m)
        {
            if (m.Msg == Native.WM_HOTKEY)
            {
                switch (m.WParam.ToInt32())
                {
                    case 0: CaptureRegion(); break;
                    case 1: CaptureWindow(); break;
                    case 2: CaptureFullScreen(); break;
                }
            }
            else if (m.Msg == Native.ShowMessage && !capturing) BringToUser();
            base.WndProc(ref m);
        }

        void BringToUser()
        {
            if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
            Native.SetForegroundWindow(Handle);
            Activate();
        }

        void CaptureRegion()
        {
            Scan(delegate { return WhileHidden(delegate { return PickFromOverlay(false); }); }, false);
        }

        void CaptureWindow()
        {
            Scan(delegate { return WhileHidden(delegate { return PickFromOverlay(true); }); }, true);
        }

        void CaptureFullScreen()
        {
            Scan(delegate { return WhileHidden(OverlayForm.CaptureScreen); }, true);
        }

        void ReadClipboard()
        {
            Scan(delegate
            {
                if (Clipboard.ContainsFileDropList()) return LoadImage(Clipboard.GetFileDropList()[0]);
                Image image = Clipboard.GetImage();
                if (image == null)
                {
                    Report("클립보드에 이미지가 없습니다. 이미지를 먼저 복사하세요.", "");
                    return null;
                }
                using (image) return new Bitmap(image);
            }, true);
        }

        void OpenImageFile()
        {
            Scan(delegate
            {
                using (var dialog = new OpenFileDialog())
                {
                    dialog.Title = "QR이 있는 이미지 선택";
                    dialog.Filter = "이미지 파일|*.png;*.jpg;*.jpeg;*.bmp;*.gif;*.tif;*.tiff|모든 파일|*.*";
                    return dialog.ShowDialog(this) == DialogResult.OK ? LoadImage(dialog.FileName) : null;
                }
            }, true);
        }

        static Bitmap PickFromOverlay(bool pickWindow)
        {
            using (var overlay = new OverlayForm(pickWindow))
                return overlay.ShowDialog() == DialogResult.OK ? overlay.Captured : null;
        }

        Bitmap LoadImage(string path)
        {
            try
            {
                using (Image image = Image.FromFile(path)) return new Bitmap(image);
            }
            catch (Exception ex)
            {
                // GDI+는 지원하지 않는 형식에도 OutOfMemoryException을 던진다.
                if (!(ex is OutOfMemoryException || ex is ArgumentException || ex is ExternalException
                    || ex is System.IO.IOException || ex is UnauthorizedAccessException)) throw;
                Report("이미지를 열 수 없습니다: " + System.IO.Path.GetFileName(path), "");
                return null;
            }
        }

        // 이 창이 캡처에 찍히지 않도록 잠깐 투명하게 만든다.
        Bitmap WhileHidden(Func<Bitmap> grab)
        {
            Opacity = 0;
            try
            {
                Application.DoEvents();
                Thread.Sleep(120);
                return grab();
            }
            finally { Opacity = 1; }
        }

        /// <summary>이미지를 얻어(null이면 취소) QR을 찾고 결과를 처리한다.</summary>
        void Scan(Func<Bitmap> getImage, bool all)
        {
            if (capturing) return;
            capturing = true;
            try
            {
                List<string> texts;
                using (Bitmap image = getImage())
                {
                    if (image == null) return;
                    SetResult("QR을 찾는 중입니다...", "");
                    Update();
                    Cursor.Current = Cursors.WaitCursor;
                    texts = QrDecoder.Decode(image, all);
                    Cursor.Current = Cursors.Default;
                }
                ShowTexts(texts);
            }
            catch (Exception ex)
            {
                Report("오류: " + ex.Message, "");
            }
            finally { capturing = false; }
        }

        void ShowTexts(List<string> texts)
        {
            if (texts.Count == 0)
            {
                Report("QR 코드를 찾지 못했습니다. QR 전체가 크고 선명하게 보이도록 한 뒤 다시 시도하세요.", "");
                return;
            }

            string text = texts[0];
            if (texts.Count > 1)
            {
                using (var choose = new ChooseForm(texts))
                {
                    if (choose.ShowDialog() != DialogResult.OK)
                    {
                        SetResult("취소했습니다.", "");
                        return;
                    }
                    text = choose.Chosen;
                }
            }

            string url = QrDecoder.ToWebUrl(text);
            if (url == null)
            {
                Report("웹 주소가 아닌 QR입니다. 내용은 아래와 같습니다.", text);
                return;
            }
            SetResult("주소를 열었습니다.", url);
            try { Process.Start(url); }
            catch (Exception ex) { Report("브라우저를 열지 못했습니다: " + ex.Message, url); }
        }

        void SetResult(string message, string text)
        {
            status.Text = message;
            result.Text = text;
            copy.Enabled = text.Length > 0;
        }

        // 사용자가 봐야 하는 결과이므로 최소화되어 있어도 창을 띄운다.
        void Report(string message, string text)
        {
            SetResult(message, text);
            BringToUser();
        }
    }
}
