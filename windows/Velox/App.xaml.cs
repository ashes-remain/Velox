using System.Windows;
using System.Windows.Threading;

namespace Velox;

public partial class App : Application
{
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

    protected override void OnStartup(StartupEventArgs e)
    {
        DispatcherUnhandledException += (_, a) => { Report(a.Exception, true); a.Handled = true; };
        AppDomain.CurrentDomain.UnhandledException += (_, a) => { if (a.ExceptionObject is Exception ex) Report(ex, true); };
        TaskScheduler.UnobservedTaskException += (_, a) => { Report(a.Exception, false); a.SetObserved(); };
        base.OnStartup(e);
        try { Core.Node.Start(); }
        catch (Exception ex) { Report(ex, true); }
    }
}
