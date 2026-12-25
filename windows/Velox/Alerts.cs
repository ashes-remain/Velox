using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Shell;
using Velox.Core;

namespace Velox;

/// <summary>
/// Everything that tells you something happened while you weren't looking: the taskbar button (flash, orange,
/// red, progress bar, count), badges in the device list and Windows notifications: silent when they only tell something,
/// with sound when they need an answer from you (v0.2.3).
///
/// Order of importance on the taskbar: red (something stopped) beats the green progress bar (something running)
/// beats orange (something arrived you haven't seen).
/// </summary>
public partial class MainWindow
{
    const string AppId = "ashesremain.Velox";

    // What we've already reacted to, per card: 1 = seen starting, 2 = seen finished.
    readonly System.Runtime.CompilerServices.ConditionalWeakTable<EventItem, StrongBox<int>> _seen = new();
    bool _alertsPrimed;
    long _lastFlash;
    ThumbButtonInfo? _thumbPause;

    sealed class StrongBox<T> { public T Value; public StrongBox(T v) { Value = v; } }

    // ---------------- setup ----------------

    void SetupAlerts()
    {
        TaskbarItemInfo = new TaskbarItemInfo();
        _thumbPause = new ThumbButtonInfo { Description = "Pause all", ImageSource = Glyph("\uE769"), Visibility = Visibility.Collapsed };
        _thumbPause.Click += (_, _) => PauseOrResumeAll();
        TaskbarItemInfo.ThumbButtonInfos.Add(_thumbPause);
        Activated += (_, _) => { ClearOpenChat(); FlashStop(); UpdateTaskbar(); };
        SourceInitialized += (_, _) => DarkFrame();
        try { RegisterToasts(); } catch (Exception e) { Dbg.Log("alerts", "notifications: " + e.Message); }
    }

    /// <summary>Called by the 300 ms timer: notices new messages and transfers, updates badges and the taskbar.</summary>
    void TickAlerts()
    {
        foreach (var p in Node.Peers.ToList())
            foreach (var e in p.Events.ToList())
            {
                var box = _seen.GetValue(e, _ => new StrongBox<int>(0));
                if (!_alertsPrimed) { box.Value = 2; continue; }   // history from before this run: nothing to announce
                switch (e)
                {
                    case TextItem t when !t.Mine && box.Value == 0:
                        box.Value = 2;
                        Arrived(p, t.Text);
                        break;
                    case TransferItem x:
                        if (box.Value == 0 && x.StartMs > 0 && !x.Finished)
                        {
                            box.Value = 1;
                            if (!x.Mine && !Looking(p)) FlashFew();
                        }
                        if (box.Value < 2 && x.Finished)
                        {
                            box.Value = 2;
                            if (x.Ok && !x.Mine && !x.Status.StartsWith("Already")) Arrived(p, $"sent {x.Title} ({Fmt.Size(x.Total)})");
                            else if (!x.Ok && !x.Cancelled && x.StartMs > 0) Stopped(p, x);
                        }
                        break;
                    case ResumeItem q when box.Value == 0:
                        box.Value = 2;
                        if (!Looking(p)) { if (!IsActive) FlashOnce(); Toast(p, q.Text, false, sound: true); }
                        break;
                    default:
                        if (box.Value == 0) box.Value = 2;
                        break;
                }
            }
        _alertsPrimed = true;
        UpdateTaskbar();
    }

    /// <summary>True when you're looking at this device's chat right now (nothing to announce).</summary>
    bool Looking(Peer p) => IsActive && WindowState != WindowState.Minimized && ReferenceEquals(_peer, p);

    void Arrived(Peer p, string what)
    {
        if (Looking(p)) return;
        p.Unread++;
        p.RaiseAll();
        if (!IsActive) FlashOnce();
        Toast(p, what, false);
    }

    void Stopped(Peer p, TransferItem x)
    {
        if (Looking(p)) return;
        p.UnreadStopped = true;
        p.RaiseAll();
        if (!IsActive) FlashOnce();
        int pct = x.Total > 0 ? (int)(x.Shown * 100 / x.Total) : 0;
        Toast(p, $"{(x.Mine ? "Sending" : "Receiving")} {x.Title} stopped at {pct}%", true);
    }

    void ClearOpenChat()
    {
        var p = _peer;
        if (p == null || !IsActive) return;
        if (p.Unread == 0 && !p.UnreadStopped) return;
        p.Unread = 0; p.UnreadStopped = false; p.RaiseAll();
        UpdateTaskbar();
    }

    // ---------------- taskbar ----------------

    void UpdateTaskbar()
    {
        var tb = TaskbarItemInfo;
        if (tb == null) return;
        var peers = Node.Peers.ToList();
        int unread = peers.Sum(p => p.Unread);
        bool red = peers.Any(p => p.UnreadStopped);
        var live = peers.SelectMany(p => p.Events.OfType<TransferItem>()).Where(x => !x.Finished && x.StartMs > 0).ToList();

        // Red beats everything, then progress, then nothing (the orange flash is Windows' own highlight).
        if (red) { tb.ProgressState = TaskbarItemProgressState.Error; tb.ProgressValue = 1; }
        else if (live.Count > 0)
        {
            long total = live.Sum(x => x.Total), done = live.Sum(x => x.Shown);
            tb.ProgressState = live.All(x => x.Paused) ? TaskbarItemProgressState.Paused : TaskbarItemProgressState.Normal;
            tb.ProgressValue = total > 0 ? Math.Clamp((double)done / total, 0.01, 1) : 0.01;
        }
        else if (Velox.Core.Logs.UpdatePercent >= 0) { tb.ProgressState = TaskbarItemProgressState.Normal; tb.ProgressValue = Math.Clamp(Velox.Core.Logs.UpdatePercent / 100.0, 0.01, 1); }
        else if (_testing)
        {
            tb.ProgressState = TaskbarItemProgressState.Normal;
            tb.ProgressValue = Math.Clamp(Race.Part, 0.01, 1);
        }
        else tb.ProgressState = TaskbarItemProgressState.None;

        string key = red ? $"r{unread}" : unread > 0 ? $"y{unread}" : "";
        if (key != _overlayKey) { _overlayKey = key; tb.Overlay = key.Length == 0 ? null : Badge(unread, red); }

        if (_thumbPause != null)
        {
            bool any = live.Count > 0;
            bool allPaused = any && live.All(x => x.Paused);
            _thumbPause.Visibility = any ? Visibility.Visible : Visibility.Collapsed;
            var want = allPaused ? "Resume all" : "Pause all";
            if (_thumbPause.Description != want)
            {
                _thumbPause.Description = want;
                _thumbPause.ImageSource = Glyph(allPaused ? "\uE768" : "\uE769");
            }
        }
    }
    string _overlayKey = "";
    long _testStarted;

    /// <summary>The Pause / Resume button in the taskbar preview: all running transfers at once.</summary>
    void PauseOrResumeAll()
    {
        var items = Node.Peers.ToList().SelectMany(p => p.Events.OfType<TransferItem>().Where(x => !x.Finished && x.StartMs > 0).Select(x => (p, x))).ToList();
        bool resume = items.Count > 0 && items.All(i => i.x.Paused);
        foreach (var (p, x) in items)
        {
            if (resume ? !x.Paused : x.Paused) continue;
            Task.Run(() => { if (x.Mine) Sender.UserPause(p, x, !resume); else Receiver.UserPause(p, x, !resume); });
        }
    }

    static ImageSource Badge(int n, bool red)
    {
        var dv = new DrawingVisual();
        using (var dc = dv.RenderOpen())
        {
            var fill = new SolidColorBrush(red ? Color.FromRgb(0xE5, 0x32, 0x2B) : Color.FromRgb(0xFF, 0xD2, 0x1A));
            dc.DrawEllipse(fill, null, new Point(16, 16), 16, 16);
            var text = red && n == 0 ? "!" : n > 99 ? "99+" : n.ToString();
            var ft = new FormattedText(text, System.Globalization.CultureInfo.InvariantCulture, FlowDirection.LeftToRight,
                new Typeface(new FontFamily("Segoe UI"), FontStyles.Normal, FontWeights.Bold, FontStretches.Normal),
                text.Length > 2 ? 12 : text.Length > 1 ? 15 : 19, red ? Brushes.White : Brushes.Black, 1.0);
            dc.DrawText(ft, new Point(16 - ft.Width / 2, 16 - ft.Height / 2));
        }
        var bmp = new RenderTargetBitmap(32, 32, 96, 96, PixelFormats.Pbgra32);
        bmp.Render(dv);
        bmp.Freeze();
        return bmp;
    }

    static ImageSource Glyph(string g)
    {
        var dv = new DrawingVisual();
        using (var dc = dv.RenderOpen())
        {
            var ft = new FormattedText(g, System.Globalization.CultureInfo.InvariantCulture, FlowDirection.LeftToRight,
                new Typeface("Segoe MDL2 Assets"), 14, Brushes.White, 1.0);
            dc.DrawText(ft, new Point(8 - ft.Width / 2, 8 - ft.Height / 2));
        }
        var bmp = new RenderTargetBitmap(16, 16, 96, 96, PixelFormats.Pbgra32);
        bmp.Render(dv);
        bmp.Freeze();
        return bmp;
    }

    // ---------------- flashing ----------------

    [StructLayout(LayoutKind.Sequential)]
    struct FLASHWINFO { public uint cbSize; public IntPtr hwnd; public uint dwFlags; public uint uCount; public uint dwTimeout; }
    [DllImport("user32.dll")] static extern bool FlashWindowEx(ref FLASHWINFO fi);
    const uint FLASHW_STOP = 0, FLASHW_TRAY = 2;

    void Flash(uint flags, uint count)
    {
        var h = new WindowInteropHelper(this).Handle;
        if (h == IntPtr.Zero) return;
        var fi = new FLASHWINFO { cbSize = (uint)Marshal.SizeOf<FLASHWINFO>(), hwnd = h, dwFlags = flags, uCount = count };
        FlashWindowEx(ref fi);
    }

    /// <summary>Something arrived or stopped: one flash, then the button stays orange until you open Velox.</summary>
    void FlashOnce()
    {
        if (Proto.NowMs() - _lastFlash < 3000) { Flash(FLASHW_TRAY, 0); return; }   // close together: one flash, still orange
        _lastFlash = Proto.NowMs();
        Flash(FLASHW_TRAY, 1);
    }

    /// <summary>A file started arriving: a couple of flashes, then back to normal (unless something is unseen).</summary>
    void FlashFew()
    {
        if (IsActive || Proto.NowMs() - _lastFlash < 3000) return;
        _lastFlash = Proto.NowMs();
        Flash(FLASHW_TRAY, 2);
        var t = new System.Windows.Threading.DispatcherTimer { Interval = TimeSpan.FromSeconds(3) };
        t.Tick += (_, _) =>
        {
            t.Stop();
            if (!Node.Peers.Any(p => p.Unread > 0 || p.UnreadStopped)) FlashStop();
        };
        t.Start();
    }

    void FlashStop() => Flash(FLASHW_STOP, 0);

    // ---------------- notifications (silent) ----------------

    bool _toasts;

    void RegisterToasts()
    {
        // An app without an installer gets notifications by registering a name and icon for its app id.
        var dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Velox");
        Directory.CreateDirectory(dir);
        var icon = Path.Combine(dir, "logo.png");
        if (!File.Exists(icon))
        {
            var res = Application.GetResourceStream(new Uri("pack://application:,,,/logo.png"));
            if (res != null) using (var f = File.Create(icon)) res.Stream.CopyTo(f);
        }
        using (var k = Microsoft.Win32.Registry.CurrentUser.CreateSubKey(@"Software\Classes\AppUserModelId\" + AppId))
        {
            k.SetValue("DisplayName", "Velox");
            k.SetValue("IconUri", icon);
        }
        _toasts = true;
    }

    /// <summary>A silent notification that isn't about one device; clicking it opens Velox.</summary>
    void ToastText(string title, string text)
    {
        if (!_toasts) return;
        try
        {
            static string X(string s) => System.Security.SecurityElement.Escape(s) ?? "";
            var doc = new Windows.Data.Xml.Dom.XmlDocument();
            doc.LoadXml($"<toast><visual><binding template=\"ToastGeneric\"><text>{X(title)}</text><text>{X(text)}</text></binding></visual><audio silent=\"true\"/></toast>");
            var n = new Windows.UI.Notifications.ToastNotification(doc) { Tag = "velox" };
            n.Activated += (_, _) => Dispatcher.BeginInvoke(() => BringUp());
            Windows.UI.Notifications.ToastNotificationManager.CreateToastNotifier(AppId).Show(n);
        }
        catch (Exception e) { Dbg.Log("alerts", "notification: " + e.Message); }
    }

    /// <summary>A faster route for a running file: its own notification with the answers on it, unless that chat is open.</summary>
    void AskToast(Peer p, SwitchItem s, string text, bool sound)
    {
        if (!_toasts || Looking(p)) return;
        try
        {
            static string X(string v) => System.Security.SecurityElement.Escape(v) ?? "";
            var acts = string.Concat(s.Options.Select(o => $"<action content=\"{X(o.Label)}\" arguments=\"key={X(o.Key)}\" activationType=\"foreground\"/>"));
            var doc = new Windows.Data.Xml.Dom.XmlDocument();
            doc.LoadXml($"<toast scenario=\"reminder\" launch=\"open\"><visual><binding template=\"ToastGeneric\"><text>{X(text)}</text><text>{X($"With {p.Name}. The file goes on meanwhile.")}</text></binding></visual>" +
                (sound ? "<audio src=\"ms-winsoundevent:Notification.Default\"/>" : "<audio silent=\"true\"/>") + $"<actions>{acts}</actions></toast>");
            var n = new Windows.UI.Notifications.ToastNotification(doc) { Tag = "q" + s.Id, Priority = Windows.UI.Notifications.ToastNotificationPriority.High };
            n.Activated += (_, a) =>
            {
                var arg = (a as Windows.UI.Notifications.ToastActivatedEventArgs)?.Arguments ?? "";
                if (arg.StartsWith("key=")) Task.Run(() => MidSwitch.Answer(p, s, arg[4..]));
                else Dispatcher.BeginInvoke(() => { BringUp(); PeerList.SelectedItem = Node.Peers.FirstOrDefault(x => x.Id == p.Id) ?? PeerList.SelectedItem; });
            };
            Windows.UI.Notifications.ToastNotificationManager.CreateToastNotifier(AppId).Show(n);
        }
        catch (Exception e) { Dbg.Log("alerts", "question: " + e.Message); }
    }
    void DropToast(string tag) { try { if (_toasts) Windows.UI.Notifications.ToastNotificationManager.History.Remove(tag, "", AppId); } catch { } }

    void Toast(Peer p, string text, bool red, bool sound = false)
    {
        if (!_toasts || IsActive) return;
        try
        {
            static string X(string s) => System.Security.SecurityElement.Escape(s) ?? "";
            var xml = $"<toast launch=\"{X(p.Id)}\"><visual><binding template=\"ToastGeneric\"><text>{X((red ? "⚠ " : "") + p.DisplayName)}</text><text>{X(text)}</text></binding></visual>{(sound ? "<audio src=\"ms-winsoundevent:Notification.Default\"/>" : "<audio silent=\"true\"/>")}</toast>";
            var doc = new Windows.Data.Xml.Dom.XmlDocument();
            doc.LoadXml(xml);
            var n = new Windows.UI.Notifications.ToastNotification(doc) { Tag = p.Id.Length > 60 ? p.Id[..60] : p.Id };
            n.Activated += (_, _) => Dispatcher.BeginInvoke(() =>
            {
                BringUp();
                PeerList.SelectedItem = Node.Peers.FirstOrDefault(x => x.Id == p.Id) ?? PeerList.SelectedItem;
            });
            Windows.UI.Notifications.ToastNotificationManager.CreateToastNotifier(AppId).Show(n);
        }
        catch (Exception e) { Dbg.Log("alerts", "notification: " + e.Message); }
    }

    [DllImport("shell32.dll")] static extern int SetCurrentProcessExplicitAppUserModelID([MarshalAs(UnmanagedType.LPWStr)] string id);
    /// <summary>Must run before any window: ties the taskbar button and notifications to one app id.</summary>
    public static void SetAppId() { try { SetCurrentProcessExplicitAppUserModelID(AppId); } catch { } }

    // ---------------- dark window frame ----------------

    [DllImport("dwmapi.dll")] static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int value, int size);

    /// <summary>
    /// Windows draws the title bar light unless asked: dark on Windows 10 (1809+) and 11, and on Windows 11 the
    /// title bar and border take Velox's own background color.
    /// </summary>
    void DarkFrame() => DarkFrameOf(this);

    public static void DarkFrameOf(Window w)
    {
        var h = new WindowInteropHelper(w).Handle;
        if (h == IntPtr.Zero) return;
        int on = 1;
        if (DwmSetWindowAttribute(h, 20, ref on, 4) != 0) DwmSetWindowAttribute(h, 19, ref on, 4);
        if (Environment.OSVersion.Version.Build >= 22000)
        {
            int bg = 0x10 << 16 | 0x0E << 8 | 0x0E;      // #0E0E10 as COLORREF (0x00BBGGRR)
            int border = 0x2A << 16 | 0x26 << 8 | 0x26;  // a soft line, like the app's own
            int text = 0xF2 << 16 | 0xF2 << 8 | 0xF2;
            DwmSetWindowAttribute(h, 35, ref bg, 4);
            DwmSetWindowAttribute(h, 34, ref border, 4);
            DwmSetWindowAttribute(h, 36, ref text, 4);
        }
    }
}
