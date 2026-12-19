using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using QRCoder;
using Velox.Core;

namespace Velox;

/// <summary>
/// Pairing by QR code: the fallback when Bluetooth can't do it. Starts the PC hotspot and shows a code with this PC's
/// id, name, its router addresses and the hotspot's name and password. Velox on the phone scans it and connects:
/// over the shared Wi-Fi if there is one, otherwise by joining the hotspot.
/// </summary>
public class QrWindow : Window
{
    readonly Image _img = new() { Width = 300, Height = 300, Margin = new Thickness(0, 12, 0, 12) };
    readonly TextBlock _status = new() { TextWrapping = TextWrapping.Wrap, FontSize = 12, Margin = new Thickness(0, 0, 0, 12) };
    bool _started;

    public QrWindow()
    {
        Title = "Pair with QR";
        Width = 380; SizeToContent = SizeToContent.Height; ResizeMode = ResizeMode.NoResize;
        MaxHeight = SystemParameters.WorkArea.Height - 16;
        SourceInitialized += (_, _) => MainWindow.DarkFrameOf(this);
        Background = (Brush)Application.Current.Resources["Bg"];
        Foreground = (Brush)Application.Current.Resources["TextHi"];
        WindowStartupLocation = WindowStartupLocation.CenterOwner;
        _status.Foreground = (Brush)Application.Current.Resources["TextLo"];
        var sp = new StackPanel { Margin = new Thickness(20) };
        sp.Children.Add(new TextBlock { Text = "Scan with Velox on your phone", FontSize = 16, FontWeight = FontWeights.Bold });
        sp.Children.Add(new TextBlock
        {
            Text = "Phone: Home ▸ Scan. Works with no Bluetooth and no shared Wi-Fi: the phone joins this PC's hotspot (the PC keeps its internet).",
            TextWrapping = TextWrapping.Wrap, FontSize = 12, Margin = new Thickness(0, 6, 0, 0),
            Foreground = (Brush)Application.Current.Resources["TextLo"]
        });
        var frame = new Border { Background = Brushes.White, CornerRadius = new CornerRadius(12), Padding = new Thickness(8), HorizontalAlignment = HorizontalAlignment.Center, Margin = new Thickness(0, 12, 0, 0), Child = _img };
        sp.Children.Add(frame);
        sp.Children.Add(_status);
        var close = new Button { Content = "Close", Style = (Style)Application.Current.Resources["Btn"], HorizontalAlignment = HorizontalAlignment.Right };
        close.Click += (_, _) => Close();
        sp.Children.Add(close);
        Content = sp;
        _status.Text = "Starting the hotspot…";
        Loaded += (_, _) => Task.Run(Prepare);
        Closed += (_, _) =>
        {
            // Nobody joined: turn the hotspot off again.
            if (_started && !Node.AllPeers().Any(p => p.ActiveRoute == "hotspot"))
                Task.Run(() => { Beacon.HotspotForBt = false; Hotspot.StopAsync().GetAwaiter().GetResult(); });
        };
    }

    static List<string> RouterIps()
    {
        var list = new List<string>();
        try
        {
            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                {
                    if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                    var ip = ua.Address.ToString();
                    if (Proto.RouteOf(ip) == "router" && !ip.StartsWith("169.254.")) list.Add(ip);
                }
            }
        }
        catch { }
        return list;
    }

    void Prepare()
    {
        string ssid = "", pass = "", note;
        try
        {
            var (s, p) = Hotspot.Credentials();
            var hr = Hotspot.StartAsync(s, p, x => Ui.Run(() => _status.Text = x)).GetAwaiter().GetResult();
            if (hr.Error == null) { ssid = hr.Ssid; pass = hr.Pass; _started = true; Beacon.HotspotForBt = true; note = $"Hotspot on: {ssid}"; }
            else note = "Hotspot unavailable (" + hr.Error + "). The code still works on the same Wi-Fi.";
        }
        catch (Exception e) { note = "Hotspot unavailable (" + e.Message + "). The code still works on the same Wi-Fi."; }
        var url = "velox://pair?v=1&id=" + Uri.EscapeDataString(Node.MyId) + "&n=" + Uri.EscapeDataString(Node.MyName)
                  + "&pl=windows&ips=" + Uri.EscapeDataString(string.Join(",", RouterIps()))
                  + (ssid.Length > 0 ? "&s=" + Uri.EscapeDataString(ssid) + "&p=" + Uri.EscapeDataString(pass) + "&gw=192.168.137.1" : "");
        byte[] png;
        using (var gen = new QRCodeGenerator())
        using (var data = gen.CreateQrCode(url, QRCodeGenerator.ECCLevel.M))
            png = new PngByteQRCode(data).GetGraphic(10);
        Ui.Run(() =>
        {
            var bmp = new BitmapImage();
            bmp.BeginInit(); bmp.StreamSource = new MemoryStream(png); bmp.CacheOption = BitmapCacheOption.OnLoad; bmp.EndInit();
            _img.Source = bmp;
            _status.Text = note;
        });
    }
}
