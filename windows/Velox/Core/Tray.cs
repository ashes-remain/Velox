using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace Velox.Core;

/// <summary>
/// The icon next to the clock (v0.2.2): there while Velox runs. Left-click opens Velox, right-click shows Open and Quit;
/// an ember dot when something is unseen, and the running transfer in its tooltip.
/// </summary>
public sealed class Tray : IDisposable
{
    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    struct NOTIFYICONDATA
    {
        public int cbSize; public IntPtr hWnd; public int uID; public int uFlags; public int uCallbackMessage; public IntPtr hIcon;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string szTip;
        public int dwState, dwStateMask;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 256)] public string szInfo;
        public int uVersion;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 64)] public string szInfoTitle;
        public int dwInfoFlags; public Guid guidItem; public IntPtr hBalloonIcon;
    }
    [DllImport("shell32.dll", CharSet = CharSet.Unicode)] static extern bool Shell_NotifyIconW(int msg, ref NOTIFYICONDATA d);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int RegisterWindowMessageW(string s);
    [DllImport("user32.dll")] static extern IntPtr CreateIconFromResourceEx(byte[] bits, int size, bool icon, int ver, int cx, int cy, int flags);
    [DllImport("user32.dll")] static extern bool DestroyIcon(IntPtr h);
    [DllImport("user32.dll")] static extern bool SetForegroundWindow(IntPtr h);
    const int NIM_ADD = 0, NIM_MODIFY = 1, NIM_DELETE = 2, NIF_MESSAGE = 1, NIF_ICON = 2, NIF_TIP = 4, WM_TRAY = 0x8000 + 77;
    const int WM_LBUTTONUP = 0x0202, WM_RBUTTONUP = 0x0205;

    readonly HwndSource _src;
    readonly int _created = RegisterWindowMessageW("TaskbarCreated");
    readonly Action _open, _menu;
    IntPtr _icon; string _tip = "Velox"; bool _dot, _added;

    public Tray(Action open, Action menu)
    {
        _open = open; _menu = menu;
        // A hidden window of its own: it also hears when Explorer restarts, and puts the icon back.
        _src = new HwndSource(new HwndSourceParameters("Velox tray") { Width = 0, Height = 0, WindowStyle = 0 });
        _src.AddHook(Hook);
        _icon = MakeIcon(false);
        Send(NIM_ADD);
    }

    IntPtr Hook(IntPtr h, int msg, IntPtr w, IntPtr l, ref bool handled)
    {
        if (msg == WM_TRAY)
        {
            int m = (int)(l.ToInt64() & 0xFFFF);
            if (m == WM_LBUTTONUP) _open();
            else if (m == WM_RBUTTONUP) { SetForegroundWindow(_src.Handle); _menu(); }   // so a click elsewhere closes the menu
            handled = true;
        }
        else if (msg == _created && _created != 0) { _added = false; Send(NIM_ADD); }
        return IntPtr.Zero;
    }

    void Send(int what)
    {
        try
        {
            var d = new NOTIFYICONDATA { cbSize = Marshal.SizeOf<NOTIFYICONDATA>(), hWnd = _src.Handle, uID = 1, uFlags = NIF_MESSAGE | NIF_ICON | NIF_TIP,
                uCallbackMessage = WM_TRAY, hIcon = _icon, szTip = _tip.Length > 120 ? _tip[..120] : _tip, szInfo = "", szInfoTitle = "" };
            bool ok = Shell_NotifyIconW(what, ref d);
            if (what == NIM_ADD) _added = ok;
        }
        catch (Exception e) { Dbg.Log("tray", e.Message); }
    }

    /// <summary>The tooltip and the ember dot; Windows is told only when something changed.</summary>
    public void Set(string tip, bool dot)
    {
        if (!_added) { _tip = tip; Send(NIM_ADD); return; }
        if (tip == _tip && dot == _dot) return;
        if (dot != _dot) { var old = _icon; _icon = MakeIcon(dot); _dot = dot; _tip = tip; Send(NIM_MODIFY); if (old != IntPtr.Zero) DestroyIcon(old); return; }
        _tip = tip; Send(NIM_MODIFY);
    }

    static IntPtr MakeIcon(bool dot)
    {
        try
        {
            var img = new BitmapImage(new Uri("pack://application:,,,/logo.png"));
            const int S = 32;
            var dv = new DrawingVisual();
            RenderOptions.SetBitmapScalingMode(dv, BitmapScalingMode.HighQuality);
            using (var dc = dv.RenderOpen())
            {
                double k = Math.Min((double)S / img.PixelWidth, (double)S / img.PixelHeight), w = img.PixelWidth * k, h = img.PixelHeight * k;
                dc.DrawImage(img, new Rect((S - w) / 2, (S - h) / 2, w, h));
                if (dot) dc.DrawEllipse(new SolidColorBrush(Color.FromRgb(0xFF, 0x5A, 0x2E)), new Pen(Brushes.Black, 1.5), new Point(24, 8), 7, 7);
            }
            var bmp = new RenderTargetBitmap(S, S, 96, 96, PixelFormats.Pbgra32); bmp.Render(dv);
            var enc = new PngBitmapEncoder(); enc.Frames.Add(BitmapFrame.Create(bmp));
            using var ms = new MemoryStream(); enc.Save(ms);
            var b = ms.ToArray();
            return CreateIconFromResourceEx(b, b.Length, true, 0x00030000, S, S, 0);
        }
        catch (Exception e) { Dbg.Log("tray", "icon: " + e.Message); return IntPtr.Zero; }
    }

    public void Dispose()
    {
        try { Send(NIM_DELETE); _src.Dispose(); if (_icon != IntPtr.Zero) DestroyIcon(_icon); _icon = IntPtr.Zero; } catch { }
    }
}
