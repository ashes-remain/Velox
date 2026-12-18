using System.Windows;
using System.Windows.Threading;

namespace Velox;

public partial class App : Application
{
    static Mutex? _single;
    static EventWaitHandle? _show;

    static string CrashLog => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Velox", "crash.log");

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
    bool WindowUp => MainWindow is { IsLoaded: true };

    protected override void OnStartup(StartupEventArgs e)
    {
        Velox.MainWindow.SetAppId();
        // One Velox per user: a second launch brings the first window forward and exits.
        _single = new Mutex(true, @"Local\Velox.SingleInstance", out bool first);
        _show = new EventWaitHandle(false, EventResetMode.AutoReset, @"Local\Velox.Show");
        if (!first)
        {
            _show.Set();
            Environment.Exit(0);
        }
        new Thread(() =>
        {
            while (true)
            {
                _show.WaitOne();
                Dispatcher.BeginInvoke(() =>
                {
                    var w = MainWindow;
                    if (w == null) return;
                    if (w.WindowState == WindowState.Minimized) w.WindowState = WindowState.Normal;
                    w.Show(); w.Activate(); w.Topmost = true; w.Topmost = false; w.Focus();
                });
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
            if (net) Core.Dbg.Log("task", a.Exception.Flatten().InnerExceptions.FirstOrDefault()?.Message ?? "");
            else Report(a.Exception, false);
        };
        ShutdownMode = ShutdownMode.OnMainWindowClose;
        base.OnStartup(e);
        try { Core.Node.Start(); }
        catch (Exception ex) { Report(ex, true); Shutdown(1); }
    }

    protected override void OnExit(ExitEventArgs e)
    {
        // Closing Velox closes its links properly: the PC rejoins its Wi-Fi, a hotspot it started stops.
        try
        {
            var t = Task.Run(() =>
            {
                foreach (var p in Core.Node.AllPeers()) if (p.ActiveRoute != null) try { Core.RouteSwitch.Deactivate(p); } catch { }
                if (Core.Hotspot.OursOn) try { Core.Hotspot.StopAsync().Wait(5000); } catch { }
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
