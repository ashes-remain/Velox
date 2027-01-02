using System.Windows;
using System.Windows.Threading;

namespace Velox;

public partial class App : Application
{
    static Mutex? _single;
    static EventWaitHandle? _show, _quit;
    /// <summary>Started by Windows (or with --tray): no window, only the icon next to the clock.</summary>
    public static bool InTray { get; private set; }

    static string CrashLog => Core.Places.Crash;

    static void Report(Exception e, bool show)
    {
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(CrashLog)!);
            File.AppendAllText(CrashLog, $"[{DateTime.Now:yyyy-MM-dd HH:mm:ss}] {e}\n\n");
        }
        catch { }
        if (show)
            MessageBox.Show($"Velox hit an error:\n\n{e.GetBaseException().Message}\n\nDetails were saved to:\n{CrashLog}",
                "Velox", MessageBoxButton.OK, MessageBoxImage.Error);
    }

    /// <summary>True once the main window is on screen. Errors before that end the process (no invisible leftovers).</summary>
    bool WindowUp => MainWindow is { IsLoaded: true } || (InTray && MainWindow != null);

    protected override void OnStartup(StartupEventArgs e)
    {
        // The helper that restarts the Wi-Fi card: one job, no window, and it ends (v0.2.5.7).
        if (e.Args.Length > 0 && e.Args[0] == Core.WifiCard.Arg) Environment.Exit(Core.WifiCard.Helper(e.Args));
        if (e.Args.Length > 0 && e.Args[0] == Core.Deep.Arg) Environment.Exit(Core.Deep.Helper(e.Args));
        // From the right-click menu: hand the files to the running Velox and end. Never a second one, never a take-over.
        if (e.Args.Length > 0 && e.Args[0].Equals("--send", StringComparison.OrdinalIgnoreCase) && Core.SendMenu.HandOver(e.Args)) Environment.Exit(0);
        if (Core.AutoStart.MoveHome(e.Args)) Environment.Exit(0);
        Velox.MainWindow.SetAppId();
        InTray = e.Args.Any(a => a.Equals("--tray", StringComparison.OrdinalIgnoreCase));
        // One Velox per user: a second launch brings the first window forward and exits. A newer one takes over instead
        // (v0.2.2): the running, older Velox is asked to close properly, and this one carries on.
        _single = new Mutex(true, @"Local\Velox.SingleInstance", out bool first);
        _show = new EventWaitHandle(false, EventResetMode.AutoReset, @"Local\Velox.Show");
        _quit = new EventWaitHandle(false, EventResetMode.AutoReset, @"Local\Velox.Quit");
        if (!first && !(e.Args.Length > 0 && e.Args[0] == "--send") && Core.AutoStart.RunningIsOlder())
        {
            _quit.Set();
            try { first = _single.WaitOne(25_000); } catch (AbandonedMutexException) { first = true; }
        }
        if (!first)
        {
            if (e.Args.Length > 0 && e.Args[0] == "--send") Core.SendMenu.HandOver(e.Args);
            else if (!InTray) _show.Set();
            Environment.Exit(0);
        }
        Core.AutoStart.WriteRunning();
        new Thread(() =>
        {
            _quit.WaitOne();
            Core.Dbg.Log("pc", "a newer Velox was opened: this one closes and lets it take over");
            Dispatcher.BeginInvoke(() => Quit());
        }) { IsBackground = true, Name = "take-over" }.Start();
        new Thread(() =>
        {
            while (true)
            {
                _show.WaitOne();
                Dispatcher.BeginInvoke(() => (MainWindow as MainWindow)?.BringUp());
            }
        }) { IsBackground = true, Name = "single-instance" }.Start();

        DispatcherUnhandledException += (_, a) =>
        {
            Report(a.Exception, true);
            a.Handled = true;
            if (!WindowUp) Shutdown(1);
        };
        AppDomain.CurrentDomain.UnhandledException += (_, a) =>
        {
            if (a.ExceptionObject is Exception ex) Report(ex, true);
            if (a.IsTerminating) Environment.Exit(1);
        };
        TaskScheduler.UnobservedTaskException += (_, a) =>
        {
            a.SetObserved();
            // Dropped connections (a link closing mid-wait) are normal: just a line in the debug log.
            bool net = a.Exception.Flatten().InnerExceptions.All(x => x is System.Net.Sockets.SocketException or System.IO.IOException or ObjectDisposedException or OperationCanceledException);
            if (net) Core.Dbg.Log("task", "found later, time unknown: " + (a.Exception.Flatten().InnerExceptions.FirstOrDefault()?.Message ?? ""));
            else Report(a.Exception, false);
        };
        ShutdownMode = ShutdownMode.OnMainWindowClose;
        base.OnStartup(e);
        SessionEnding += (_, _) => Quitting = true;     // Windows is signing out: never held up by "hide to the tray"
        try
        {
            Core.Node.Start();
            Core.Firewall.Begin();      // the rule first; Velox listens right after
            var w = new MainWindow();
            MainWindow = w;
            if (InTray) new System.Windows.Interop.WindowInteropHelper(w).EnsureHandle(); else w.Show();
            Task.Run(() => { Core.AutoStart.OnStart(); Core.SendMenu.Write(); });
        }
        catch (Exception ex) { Report(ex, true); Shutdown(1); }
    }

    /// <summary>Really quitting (not just the window's X hiding to the tray).</summary>
    public static bool Quitting;
    public static void Quit() { Quitting = true; Current?.Shutdown(); }

    protected override void OnExit(ExitEventArgs e)
    {
        (MainWindow as MainWindow)?.CloseTray();
        Core.SendMenu.Remove();
        // Closing Velox closes its links properly: the PC rejoins its Wi-Fi, a hotspot it started stops.
        try
        {
            var t = Task.Run(() =>
            {
                foreach (var p in Core.Node.AllPeers()) if (p.ActiveRoute != null) try { Core.RouteSwitch.Deactivate(p); } catch { }
                try { Core.Wfd.Clear(); } catch { }
                if (Core.Hotspot.OursOn) try { Core.Hotspot.StopAsync().Wait(9000); } catch { }
            });
            t.Wait(12000);
        }
        catch { }
        try { _single?.ReleaseMutex(); } catch { }
        base.OnExit(e);
        // Background threads (server, discovery) must not keep the process alive.
        Environment.Exit(e.ApplicationExitCode);
    }
}
