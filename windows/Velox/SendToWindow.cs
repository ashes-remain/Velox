using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Media;
using Velox.Core;

namespace Velox;

/// <summary>
/// "Send to" (v0.2.3): files from Windows' right-click menu. Tapping a device opens its routes right under it, each with
/// its last speed in this direction; the yellow button names the route and is the only thing that sends.
/// </summary>
public sealed class SendToWindow : Window
{
    readonly List<string> _paths;
    readonly StackPanel _list = new();
    readonly Button _send;
    readonly Action<Peer> _open;
    Peer? _peer; string _route = "auto";
    static Brush Res(string k) => (Brush)Application.Current.Resources[k];

    /// <summary>The device that stands first and is chosen: the one with an open fast link, else the one whose chat is open (v0.2.5).</summary>
    readonly Peer? _first;

    public SendToWindow(List<string> paths, Action<Peer> open)
    {
        _paths = paths; _open = open;
        _first = Node.Peers.FirstOrDefault(p => p.ActiveRoute != null) ?? Node.Peers.FirstOrDefault(p => p.Id == Visit.OpenId && p.Reachable);
        _peer = _first; _route = _first?.ManualRoute ?? "auto";
        Title = "Send with Velox"; Background = Res("Bg"); Foreground = Res("TextHi"); FontFamily = new FontFamily("Segoe UI");
        WindowStartupLocation = WindowStartupLocation.CenterScreen; Topmost = true;
        var head = new StackPanel { Margin = new Thickness(20, 18, 20, 8) };
        head.Children.Add(new TextBlock { Text = "Send to", FontSize = 22, FontWeight = FontWeights.Bold });
        var what = new TextBlock { Text = paths.Count == 1 ? Path.GetFileName(paths[0].TrimEnd('\\')) : $"{paths.Count} items", Foreground = Res("TextLo"), TextTrimming = TextTrimming.CharacterEllipsis, Margin = new Thickness(0, 2, 0, 0) };
        head.Children.Add(what);
        Task.Run(() => { var it = Files.Gather(paths).Where(i => !i.Dir).ToList(); Ui.Run(() => what.Text += $" · {it.Count} file{(it.Count == 1 ? "" : "s")} · {Fmt.Size(it.Sum(i => i.Size))}"); });
        _send = new Button { Style = (Style)Application.Current.Resources["YellowBtn"], Margin = new Thickness(20, 8, 20, 18), Height = 46, FontSize = 15, Content = "Pick a device", IsEnabled = false };
        _send.Click += (_, _) => Send();
        var dock = new DockPanel();
        DockPanel.SetDock(head, Dock.Top); DockPanel.SetDock(_send, Dock.Bottom);
        dock.Children.Add(head); dock.Children.Add(_send);
        dock.Children.Add(Touch.Pan(new ScrollViewer { Content = _list, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Padding = new Thickness(20, 0, 20, 0) }));
        Content = dock;
        SettingsWindow.FitScreen(this, 460, 560, "sendto");
        KeyDown += (_, e) => { if (e.Key == Key.Escape) Close(); };
        Fill();
        void Again() => Dispatcher.BeginInvoke(Fill);
        Node.Changed += Again; Closed += (_, _) => Node.Changed -= Again;
        Loaded += (_, _) => { Activate(); Topmost = false; };
    }

    string _shown = "";
    void Fill()
    {
        var peers = Node.Peers.Where(p => !p.Id.StartsWith("bt-") || p.BtShown).OrderBy(p => ReferenceEquals(p, _first) ? 0 : p.Reachable ? 1 : 2).ThenBy(p => p.Name).ToList();
        var key = string.Join("|", peers.Select(p => p.Id + p.Reachable + p.Name + p.ActiveRoute)) + _peer?.Id + _route;
        if (key == _shown) return;
        _shown = key;
        _list.Children.Clear();
        if (peers.Count == 0) _list.Children.Add(new TextBlock { Text = "No devices yet. Open Velox on the other device.", Foreground = Res("TextLo"), Margin = new Thickness(0, 10, 0, 0) });
        foreach (var p in peers) _list.Children.Add(Device(p));
        _send.IsEnabled = _peer != null;
        _send.Content = _peer == null ? "Pick a device" : _route == "auto" ? "Send" : $"Send over {_peer.NameOf(_route)}";
    }

    UIElement Device(Peer p)
    {
        bool sel = ReferenceEquals(p, _peer);
        var box = new StackPanel();
        var row = new DockPanel { Background = Brushes.Transparent, Cursor = Cursors.Hand };
        var glyph = new TextBlock { Text = p.Glyph, FontFamily = new FontFamily("Segoe MDL2 Assets"), FontSize = 19, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(2, 0, 12, 0) };
        var names = new StackPanel();
        names.Children.Add(new TextBlock { Text = p.Name, FontSize = 15, FontWeight = FontWeights.SemiBold, TextTrimming = TextTrimming.CharacterEllipsis });
        names.Children.Add(new TextBlock { Text = p.ActiveRoute is { } ar ? "Connected · " + p.NameOf(ar) : p.Reachable ? "Online" : p.LastSeenText + " · the files wait until it's back", FontSize = 12, Foreground = p.Reachable ? Res("Green") : Res("TextLo") });
        row.Children.Add(glyph); row.Children.Add(names);
        row.MouseLeftButtonUp += (_, _) => { if (ReferenceEquals(_peer, p)) return; _peer = p; _route = p.ManualRoute ?? "auto"; Fill(); };
        box.Children.Add(row);
        if (sel) box.Children.Add(Routes(p));
        return new Border { Child = box, CornerRadius = new CornerRadius(14), Padding = new Thickness(12, 11, 12, 11), Margin = new Thickness(0, 0, 0, 8), Background = Res(sel ? "Surface2" : "Surface1"),
            BorderBrush = sel ? Res("Yellow") : Res("Line"), BorderThickness = new Thickness(1), Opacity = p.Reachable ? 1 : 0.75 };
    }

    UIElement Routes(Peer p)
    {
        var sp = new StackPanel { Margin = new Thickness(0, 10, 0, 0) };
        var known = Mover.Known(p, true); double top = known.Values.DefaultIfEmpty(0).Max();
        var best = known.OrderByDescending(x => x.Value).FirstOrDefault().Key;
        foreach (var r in new[] { "auto", "router", Wfd.Key, "direct", "hotspot" })
        {
            if (r == Wfd.Key && !Wfd.With(p)) continue;
            if (r == "direct" && (p.Plat == "windows" || !Wlan.HasWifi())) continue;
            bool on = _route == r; double v = known.GetValueOrDefault(r);
            var g = new Grid { Background = Brushes.Transparent, Cursor = Cursors.Hand, Margin = new Thickness(0, 0, 0, 4) };
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(26) }); g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(p.Plat == "windows" ? 92 : 158) });
            g.ColumnDefinitions.Add(new ColumnDefinition()); g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var dot = new Grid { Width = 16, Height = 16, HorizontalAlignment = HorizontalAlignment.Left };
            dot.Children.Add(new System.Windows.Shapes.Ellipse { Stroke = on ? Res("Yellow") : Res("TextLo"), StrokeThickness = 2 });
            if (on) dot.Children.Add(new System.Windows.Shapes.Ellipse { Fill = Res("Yellow"), Margin = new Thickness(4) });
            g.Children.Add(dot);
            var name = new TextBlock { Text = r == "auto" ? "Auto" : p.NameOf(r), FontSize = 13.5, FontWeight = on ? FontWeights.Bold : FontWeights.Normal, VerticalAlignment = VerticalAlignment.Center };
            Grid.SetColumn(name, 1); g.Children.Add(name);
            if (r == "auto")
            {
                var t = new TextBlock { Text = best == null ? "the fastest way for each file" : $"takes the fastest: {p.NameOf(best)} last time", FontSize = 12, Foreground = Res("TextLo"), VerticalAlignment = VerticalAlignment.Center, TextTrimming = TextTrimming.CharacterEllipsis };
                Grid.SetColumn(t, 2); Grid.SetColumnSpan(t, 2); g.Children.Add(t);
            }
            else
            {
                if (v > 0)
                {
                    var bar = new Grid { VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 10, 0) };
                    bar.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(Math.Max(0.02, v / top), GridUnitType.Star) }); bar.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(Math.Max(0, 1 - v / top), GridUnitType.Star) });
                    bar.Children.Add(new Border { Height = 7, CornerRadius = new CornerRadius(3.5), Background = RouteColors.Of(p.Shown(r)) });
                    Grid.SetColumn(bar, 2); g.Children.Add(bar);
                }
                var s = new TextBlock { Text = v > 0 ? Fmt.MB(v) : r == Wfd.Key ? "being tested" : "not tested yet", FontSize = 12.5, FontWeight = v > 0 ? FontWeights.SemiBold : FontWeights.Normal, Foreground = v > 0 ? Res("TextHi") : Res("TextLo"), VerticalAlignment = VerticalAlignment.Center };
                Grid.SetColumn(s, 3); g.Children.Add(s);
            }
            var one = new StackPanel { Margin = new Thickness(0, 3, 0, 3), Background = Brushes.Transparent, Cursor = Cursors.Hand };
            one.Children.Add(g);
            if (on && r != "auto" && Mover.CostsInternet(p, r)) one.Children.Add(new TextBlock { Text = $"{Node.MyName} is offline while it's on", FontSize = 12, Foreground = Res("Orange"), Margin = new Thickness(26, 0, 0, 2) });
            one.MouseLeftButtonUp += (_, e) => { e.Handled = true; _route = r; Fill(); };
            sp.Children.Add(one);
        }
        return sp;
    }

    void Send()
    {
        if (_peer is not { } p) return;
        var route = _route; var paths = _paths;
        Close();
        _open(p);
        Task.Run(() =>
        {
            // The same pick as in the chat, not a second setting: it stays until changed, on both devices.
            RouteSwitch.PickOnly(p, route);
            var items = Files.Gather(paths);
            int files = items.Count(i => !i.Dir);
            if (items.Count == 0) return;
            string title = files == 1 && items.Count == 1 ? items[0].Path : paths.Count == 1 && items[0].Dir ? $"{items[0].Path} ({files} files)" : Files.BatchTitle(items.Where(i => !i.Dir).Select(i => i.Path).ToList());
            Sender.Enqueue(p, title, items);
        });
    }
}
