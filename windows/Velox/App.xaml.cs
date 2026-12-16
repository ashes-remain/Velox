using System.Windows;

namespace Velox;

public partial class App : Application
{
    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        Core.Node.Start();
    }
}
