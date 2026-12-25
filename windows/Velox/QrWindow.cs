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
        // A phone without Velox: it downloads the app straight from this PC (no internet).
        var getApp = new Button { Content = "Phone doesn't have Velox? Get the app", Style = (Style)Application.Current.Resources["YellowBtn"], HorizontalAlignment = HorizontalAlignment.Stretch, Margin = new Thickness(0, 0, 0, 10), Padding = new Thickness(10, 8, 10, 8) };
        getApp.Click += (_, _) => new GetAppWindow { Owner = this }.Show();
        if (ApkShare.Has) sp.Children.Add(getApp);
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

    /// <summary>
    /// This PC's addresses a phone on the same network can reach, best first: adapters with a gateway (the real
    /// network) before the rest; virtual ones (VirtualBox 192.168.56.x, Hyper-V, VMware, WSL) left out.
    /// </summary>
    public static List<string> RouterIps()
    {
        var list = new List<(string ip, int rank)>();
        try
        {
            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                var d = (ni.Description + " " + ni.Name).ToLowerInvariant();
                if (d.Contains("virtual") || d.Contains("vmware") || d.Contains("hyper-v") || d.Contains("vethernet") || d.Contains("wsl")
                    || d.Contains("vpn") || d.Contains("tap-") || d.Contains("pseudo")) continue;
                var props = ni.GetIPProperties();
                bool gw = props.GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork && !g.Address.Equals(System.Net.IPAddress.Any));
                foreach (var ua in props.UnicastAddresses)
                {
                    if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                    var ip = ua.Address.ToString();
                    if (Proto.RouteOf(ip) != "router" || ip.StartsWith("169.254.") || ip.StartsWith("192.168.56.")) continue;
                    list.Add((ip, (gw ? 0 : 2) + (ni.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 || ni.NetworkInterfaceType == NetworkInterfaceType.Ethernet ? 0 : 1)));
                }
            }
        }
        catch { }
        return list.OrderBy(x => x.rank).Select(x => x.ip).ToList();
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
        // Who scans it is accepted: it brings this number back. And it knows this PC's key from the code (v0.2.4).
        Trust.QrToken = Convert.ToHexString(Crypto.Random(9)).ToLowerInvariant();
        var url = "velox://pair?v=1&k=" + Trust.QrToken + "&f=" + Keys.Short(Keys.Pub) + "&id=" + Uri.EscapeDataString(Node.MyId) + "&n=" + Uri.EscapeDataString(Node.MyName)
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


/// <summary>
/// "Get Velox for Android": a phone without Velox scans with its camera and downloads the app from this PC.
/// Same Wi-Fi: one code (the address). No shared Wi-Fi: first a code that joins this PC's hotspot, then the address.
/// </summary>
public class GetAppWindow : Window
{
    readonly Image _img = new() { Width = 280, Height = 280 };
    readonly TextBlock _step = new() { TextWrapping = TextWrapping.Wrap, FontSize = 13, Margin = new Thickness(0, 10, 0, 0) };
    readonly StackPanel _buttons = new() { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 10, 0, 0) };
    string _ssid = "", _pass = "";

    public GetAppWindow()
    {
        Title = "Get Velox for Android";
        Width = 380; SizeToContent = SizeToContent.Height; ResizeMode = ResizeMode.NoResize;
        MaxHeight = SystemParameters.WorkArea.Height - 16;
        SourceInitialized += (_, _) => MainWindow.DarkFrameOf(this);
        Background = (Brush)Application.Current.Resources["Bg"];
        Foreground = (Brush)Application.Current.Resources["TextHi"];
        WindowStartupLocation = WindowStartupLocation.CenterOwner;
        var sp = new StackPanel { Margin = new Thickness(20) };
        sp.Children.Add(new TextBlock { Text = $"Get Velox {Proto.Version} for Android", FontSize = 16, FontWeight = FontWeights.Bold });
        sp.Children.Add(new TextBlock
        {
            Text = "Scan with the phone's camera. It downloads Velox from this PC: no internet, no account. Then open the file and allow installing from this source.",
            TextWrapping = TextWrapping.Wrap, FontSize = 12, Margin = new Thickness(0, 6, 0, 0), Foreground = (Brush)Application.Current.Resources["TextLo"]
        });
        sp.Children.Add(new Border { Background = Brushes.White, CornerRadius = new CornerRadius(12), Padding = new Thickness(8), HorizontalAlignment = HorizontalAlignment.Center, Margin = new Thickness(0, 12, 0, 0), Child = _img });
        sp.Children.Add(_step);
        sp.Children.Add(_buttons);
        var close = new Button { Content = "Close", Style = (Style)Application.Current.Resources["Btn"], HorizontalAlignment = HorizontalAlignment.Right, Margin = new Thickness(0, 12, 0, 0) };
        close.Click += (_, _) => Close();
        sp.Children.Add(close);
        Content = sp;
        Loaded += (_, _) => SameWifi();
    }

    Button Btn(string text, Action a, bool yellow = false)
    {
        var b = new Button { Content = text, Style = (Style)Application.Current.Resources[yellow ? "YellowBtn" : "Btn"], Margin = new Thickness(0, 0, 8, 0), Padding = new Thickness(10, 6, 10, 6) };
        b.Click += (_, _) => a();
        return b;
    }

    void Show(string payload, string step)
    {
        byte[] png;
        using (var gen = new QRCodeGenerator())
        using (var data = gen.CreateQrCode(payload, QRCodeGenerator.ECCLevel.M))
            png = new PngByteQRCode(data).GetGraphic(10);
        var bmp = new BitmapImage();
        bmp.BeginInit(); bmp.StreamSource = new MemoryStream(png); bmp.CacheOption = BitmapCacheOption.OnLoad; bmp.EndInit();
        _img.Source = bmp;
        _step.Text = step;
    }

    void SameWifi()
    {
        var ip = QrWindow.RouterIps().FirstOrDefault();
        _buttons.Children.Clear();
        _buttons.Children.Add(Btn("No shared Wi-Fi?", NoWifi));
        if (ip == null) { NoWifi(); return; }
        Show(ApkShare.Url(ip), $"The phone must be on the same Wi-Fi as this PC. Address: {ApkShare.Url(ip)}");
    }

    void NoWifi()
    {
        _buttons.Children.Clear();
        _step.Text = "Starting this PC's hotspot…";
        Task.Run(() =>
        {
            try
            {
                var (s, p) = Hotspot.Credentials();
                var hr = Hotspot.StartAsync(s, p, x => Ui.Run(() => _step.Text = x)).GetAwaiter().GetResult();
                if (hr.Error != null) { Ui.Run(() => _step.Text = "The hotspot couldn't start: " + hr.Error); return; }
                _ssid = hr.Ssid; _pass = hr.Pass; Beacon.HotspotForBt = true;
                Ui.Run(JoinStep);
            }
            catch (Exception e) { Ui.Run(() => _step.Text = "The hotspot couldn't start: " + e.Message); }
        });
    }

    void JoinStep()
    {
        _buttons.Children.Clear();
        _buttons.Children.Add(Btn("Next: download", DownloadStep, yellow: true));
        _buttons.Children.Add(Btn("Same Wi-Fi", SameWifi));
        string Esc(string x) => x.Replace("\\", "\\\\").Replace(";", "\\;").Replace(",", "\\,").Replace(":", "\\:").Replace("\"", "\\\"");
        Show($"WIFI:T:WPA;S:{Esc(_ssid)};P:{Esc(_pass)};;", $"Step 1 of 2: scan to join this PC's hotspot ({_ssid}). Then press Next.");
    }

    void DownloadStep()
    {
        _buttons.Children.Clear();
        _buttons.Children.Add(Btn("Back", JoinStep));
        Show(ApkShare.Url("192.168.137.1"), $"Step 2 of 2: scan to download Velox. Address: {ApkShare.Url("192.168.137.1")}");
    }
}
