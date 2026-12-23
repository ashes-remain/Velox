using System.Collections.ObjectModel;
using System.Diagnostics;
using System.Text.Json.Nodes;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;
using Microsoft.Win32;
using Velox.Core;

namespace Velox;

public partial class MainWindow : Window
{
    Peer? _peer;
    readonly ObservableCollection<string> _speed = new();
    bool _testing;

    public MainWindow()
    {
        InitializeComponent();
        Velox.Core.Wall.Attach(RootGrid, WallImage);   // v0.2.1: the Ghost V and black glass
        Velox.Core.JoinWait.Changed += () => Dispatcher.BeginInvoke(() =>
        {
            var id = Velox.Core.JoinWait.PeerId;
            var who = id == null ? null : Velox.Core.Node.AllPeers().FirstOrDefault(x => x.Id == id)?.Name;
            JoinBar.Visibility = id != null ? Visibility.Visible : Visibility.Collapsed;
            if (id != null) JoinText.Text = $"Waiting for {who ?? "the phone"} to join {Velox.Core.JoinWait.Ssid} (no countdown)";
        });
        SetupAlerts();
        Velox.Core.Logs.CheckUpdate();
        _ = Velox.Core.Hotspot.RestoreName();   // v0.2.1: your hotspot name back, if Velox ended while it ran as Velox-…
        SetupTray();
        Firewall.Changed += () => Dispatcher.BeginInvoke(ShowFirewall);
        ShowFirewall();
        // Clean up after a crash or power cut: Velox's own leftover Wi-Fi profiles and temp files only.
        Task.Run(() => { try { Wlan.Sweep(); } catch (Exception ex) { Dbg.Log("wlan", "sweep: " + ex.Message); } });
        PeerList.ItemsSource = Node.Peers;
        VersionTag.Text = $"{Proto.Version} beta";
        SpeedLines.ItemsSource = _speed;
        Node.Log += s => Ui.Run(() => AddSpeedLine(s));
        FastMetric.Changed += () => Ui.Run(RefreshBars);
        Race.Finished += r => Ui.Run(() =>
        {
            LiveTest.End(); _showDetails = false;
            ShowRace(r); RefreshBars();
            // The results stay in that device's chat, with the whole log behind a click.
            Race.LastPeer?.Add(ResultItem.From(r, _speed.ToList(), Race.LastPeer));
        });
        Beacon.Redirect += (from, to) =>
        {
            if (_peer?.Id != from) return;
            var real = Node.Peers.FirstOrDefault(x => x.Id == to);
            if (real != null) PeerList.SelectedItem = real;
        };
        // Something changed on a device (route, state, a note): refresh what's on screen now, not on the next tab switch.
        Node.Changed += () => Dispatcher.BeginInvoke(() =>
        {
            ShowFold();
            if (_peer == null) return;
            PeerStatus.Text = _peer.StatusText; PeerStatus.ToolTip = _peer.Ip;
            if (RouteModePick.IsEnabled) ShowRouteMode();
            ShowBars();
        });
        var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(300) };
        int n = 0, shownCount = -1;
        timer.Tick += (_, _) =>
        {
            n++;
            if (n % 3000 == 0) Task.Run(Resume.SweepDaily);
            if (n % 2 == 0) { TickAlerts(); TickTray(); }
            if (n % 10 == 0) { ShowBars(); ShowUpdate(); ShowFold(); _peer?.Refold(); }
            if (n % 100 == 0 && Firewall.Problem.Length > 0) Task.Run(() => Firewall.Check());
            // The open chat always shows its latest items (and the newest one is scrolled into view).
            if (_peer != null && !ReferenceEquals(EventList.ItemsSource, _peer.Events)) { EventList.ItemsSource = _peer.Events; shownCount = -1; }
            if (_peer != null && _peer.Events.Count != shownCount)
            {
                shownCount = _peer.Events.Count;
                foreach (var e in _peer.Events) e.RaiseAll();
                Dispatcher.BeginInvoke(ScrollToEnd, DispatcherPriority.Background);
            }
            if (_peer != null)
            {
                foreach (var e in _peer.Events) if (e is TransferItem t && (!t.Finished || n % 10 == 0)) t.Refresh();
                PeerStatus.Text = _peer.StatusText; PeerStatus.ToolTip = _peer.Ip;
                ConnectBtn.Visibility = _peer.CanBtConnect ? Visibility.Visible : Visibility.Collapsed;
            }
            BtText.Text = Beacon.Status;
            PortBanner.Visibility = Node.PortBusy ? Visibility.Visible : Visibility.Collapsed;
            if (n % 10 == 0)
            {
                if (_peer != null) { RefreshBars(); if (RouteModePick.IsEnabled) ShowRouteMode(); }
                // Routes that need the Wi-Fi card are greyed out (with the reason) while it can't be used.
                Task.Run(() => Hotspot.CardProblem());
                var card = Hotspot.CardCached;
                foreach (ComboBoxItem it in RouteModePick.Items)
                {
                    var tag = (string)it.Tag;
                    if (tag is not ("direct" or "hotspot")) continue;
                    var label = tag == "direct" ? "Wi-Fi Direct" : "Hotspot";
                    it.IsEnabled = card == null || RouteModePick.SelectedItem == it;
                    it.Content = card == null ? label : $"{label} (no Wi-Fi)";
                    it.ToolTip = card;
                    ToolTipService.SetShowOnDisabled(it, true);
                }
                foreach (var p in Node.Peers) p.RaiseAll();
                ReadyText.Text = $"Ready to receive as {Node.MyName}";
                var li = Wlan.LinkInfo();
                LinkText.Text = li.Count > 0
                    ? $"{Proto.S(li, "standard")} · {Proto.S(li, "band")} · {Fmt.Link(Proto.I(li, "linkMbps"))}"
                    : "Wired or no Wi-Fi link";
            }
        };
        timer.Start();
    }

    readonly List<string> _older = new();
    void OnShowPrevLogs(object sender, RoutedEventArgs e)
    {
        for (int i = _older.Count - 1; i >= 0; i--) _speed.Insert(0, _older[i]);
        _older.Clear(); ShowPrevLogs.Visibility = Visibility.Collapsed;
    }

    void AddSpeedLine(string s)
    {
        // No stream counts on screen (the debug log keeps them).
        if (LiveTest.Clean(s) is not { } c) return;
        // v0.2.1: the log shows this test only; earlier lines fold into "Show previous logs".
        if (c.Contains(Velox.Core.Logs.Divider + " Test ") && _speed.Count > 0)
        {
            _older.AddRange(_speed); _speed.Clear();
            while (_older.Count > 400) _older.RemoveAt(0);
            ShowPrevLogs.Content = $"Show previous logs ({_older.Count} lines)"; ShowPrevLogs.Visibility = Visibility.Visible;
        }
        _speed.Add(c);
        while (_speed.Count > 200) _speed.RemoveAt(0);
        LogScroll.ScrollToEnd();
        // Outside a test, the latest line shows under the panel (the full log is folded away).
        bool inTest = _testing || LiveTest.Active;
        if (!inTest && c.Length > 0) { StatusText.Text = c; StatusText.Visibility = Visibility.Visible; }
        else if (inTest) StatusText.Visibility = Visibility.Collapsed;
        if (inTest) RefreshBars();
    }

    // ---------------- speed panel: last test bars ----------------
    public sealed class DirRow
    {
        public string FromGlyph { get; init; } = ""; public string FromName { get; init; } = "";
        public string ToGlyph { get; init; } = ""; public string ToName { get; init; } = "";
        public string Value { get; init; } = ""; public double Percent { get; init; }
        public System.Windows.Media.Brush Brush { get; init; } = null!;
        public string Full => $"{FromName} → {ToName}";
    }

    public sealed class RouteBar
    {
        public string Route { get; init; } = "";
        public string Name { get; init; } = "";
        public System.Windows.Media.Geometry Icon { get; init; } = null!;
        public System.Windows.Media.Brush Color { get; init; } = null!;
        public System.Windows.Media.Brush PillBg { get; init; } = null!;
        public System.Windows.Media.Brush PillFg { get; init; } = null!;
        public bool IsWinner { get; init; }
        public bool ShowCheck { get; init; }
        public string StateText { get; init; } = "";
        public double Fade { get; init; } = 1;
        public List<DirRow> Dirs { get; init; } = new();
        public string Why { get; init; } = "";
        public bool HasWhy => Why.Length > 0;
        public List<string> Lines { get; init; } = new();
        public bool ShowLines { get; init; }
    }

    static readonly Dictionary<string, System.Windows.Media.Geometry> Icons = new()
    {
        ["router"] = System.Windows.Media.Geometry.Parse("M5,13 H19 A2,2 0 0 1 21,15 V18 A2,2 0 0 1 19,20 H5 A2,2 0 0 1 3,18 V15 A2,2 0 0 1 5,13 Z M8,13 L6,6 M16,13 L18,6"),
        ["direct"] = System.Windows.Media.Geometry.Parse("M4,9 H17 L14,6 M20,15 H7 L10,18"),
        ["hotspot"] = System.Windows.Media.Geometry.Parse("M5,12.5 A10,10 0 0 1 19,12.5 M8.5,16 A5,5 0 0 1 15.5,16 M12,19.4 L12,19.6"),
    };
    const string GlyphPc = "\uE7F8", GlyphPhone = "\uE8EA";
    bool _showDetails;

    void OnToggleDetails(object sender, System.Windows.Input.MouseButtonEventArgs e) { _showDetails = !_showDetails; RefreshBars(); }
    void OnToggleFullLog(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        bool open = LogScroll.Visibility != Visibility.Visible;
        LogScroll.Visibility = open ? Visibility.Visible : Visibility.Collapsed;
        FullLogToggle.Text = open ? "Hide the full log ▴" : "Show the full log ▾";
        if (open) LogScroll.ScrollToEnd();
    }

    static string Mb(double v) => v <= 0 ? "—" : $"{Fmt.N(v)} MB/s";

    /// <summary>
    /// The speed panel (v0.1.24): each route as a coloured capsule, a bar per direction with device names, one
    /// FASTEST (as "fastest" is set in Speed tests). During a test: live state, and the running route's own lines.
    /// </summary>
    void OnJoinSkip(object sender, RoutedEventArgs e) => Task.Run(Velox.Core.JoinWait.Skip);

    void RefreshBars()
    {
        var p = _peer;
        if (p == null) { RouteBars.ItemsSource = null; NoTestText.Visibility = Visibility.Visible; DetailsLink.Visibility = Visibility.Collapsed; return; }
        var sum = RouteSwitch.Summary(p);
        // The panel belongs to the open chat (v0.2.0): a test with another device shows only a small strip.
        var testWith = Race.Running ? Race.TestPeer : null;
        bool other = testWith != null && !ReferenceEquals(testWith, p);
        OtherTestBar.Visibility = other ? Visibility.Visible : Visibility.Collapsed;
        if (other) OtherTestText.Text = $"Testing with {testWith!.Name}… · Open";
        bool live = LiveTest.Active && (Race.Running || _testing) && !other;
        bool justRan = !live && !other && LiveTest.Legs.Count > 0 && Race.LastPeer == p && Proto.NowMs() - LiveTest.EndedAt < 30 * 60_000;
        // "Last test" shows that test's own numbers (never blended averages).
        System.Text.Json.Nodes.JsonObject? last = null;
        try { var lt = Settings.Get("lastrace_" + p.Id); if (lt.Length > 0) last = System.Text.Json.Nodes.JsonNode.Parse(lt) as System.Text.Json.Nodes.JsonObject; } catch { }
        bool Fresh((string route, double mbps, bool ok, long at) x) => Proto.NowMs() - x.at < RouteSwitch.FreshMs;
        // Numbers per route in MB/s: (PC → phone, phone → PC), from this test while it runs, else the saved averages.
        var nums = new Dictionary<string, (double up, double down, bool ok, string state, string why, List<string> lines)>();
        lock (LiveTest.L)
            foreach (var route in Race.All)
            {
                LiveTest.Legs.TryGetValue(route, out var leg);
                if (live && leg != null)
                {
                    nums[route] = (leg.Up, leg.Down, leg.State == "done", leg.State, leg.Why, leg.Lines.ToList());
                    continue;
                }
                var e = sum.FirstOrDefault(x => x.route == route);
                double u, d;
                var lo = (last?["routes"] as System.Text.Json.Nodes.JsonArray)?.Select(x => x as System.Text.Json.Nodes.JsonObject).FirstOrDefault(x => x != null && Proto.S(x, "route") == route);
                if (lo != null)
                {
                    // That test's numbers, as measured (up = this PC → the other device).
                    u = Proto.B(lo, "ok") ? Proto.D(lo, "up") / 8 : 0; d = Proto.B(lo, "ok") ? Proto.D(lo, "down") / 8 : 0;
                    var why0 = Proto.B(lo, "ok") ? "" : Proto.S(lo, "note");
                    nums[route] = (u, d, Proto.B(lo, "ok"), Proto.B(lo, "ok") ? "done" : "failed", why0, justRan && leg != null ? leg.Lines.ToList() : new List<string>());
                    continue;
                }
                var (du, dd) = RouteSwitch.Dirs(p, route);
                u = du / 8; d = dd / 8;
                if (u <= 0 && d <= 0 && e.route != null && e.ok) u = d = e.mbps / 8;   // older result: one figure for both
                var lines = justRan && leg != null ? leg.Lines.ToList() : new List<string>();
                var why = justRan && leg?.State == "failed" ? leg.Why : e.route != null && !e.ok ? "didn't work last time" : "";
                if (e.route == null && !(justRan && leg?.State == "failed")) { if (u <= 0) continue; }
                nums[route] = (u, d, e.route != null && e.ok && Fresh(e), justRan && leg != null ? leg.State : "done", why, lines);
            }
        NoTestText.Visibility = nums.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        BarsTitle.Text = live ? "TESTING NOW" : "LAST TEST";
        double max = nums.Values.SelectMany(x => new[] { x.up, x.down }).DefaultIfEmpty(0).Max();
        string winner = "";
        if (!live)
        {
            var ranked = nums.Where(x => x.Value.ok && (x.Value.up > 0 || x.Value.down > 0))
                .OrderByDescending(x => FastMetric.Score(x.Value.up, x.Value.down)).ToList();
            if (ranked.Count > 1) winner = ranked[0].Key;
        }
        string pcName = Node.MyName, phone = p.Name;
        var bars = new List<RouteBar>();
        foreach (var route in Race.All)
        {
            if (!nums.TryGetValue(route, out var n)) continue;
            var col = RouteColors.Of(route);
            bool win = route == winner;
            var dirs = new List<DirRow>();
            if (n.up > 0 || n.down > 0 || n.state != "next")
            {
                // The other device's own icon: a PC gets the PC icon, never the phone's.
                var otherGlyph = p.Plat == "windows" ? GlyphPc : GlyphPhone;
                dirs.Add(new DirRow { FromGlyph = GlyphPc, FromName = pcName, ToGlyph = otherGlyph, ToName = phone, Value = Mb(n.up), Percent = max > 0 ? Math.Clamp(n.up / max * 100, 0, 100) : 0, Brush = col });
                dirs.Add(new DirRow { FromGlyph = otherGlyph, FromName = phone, ToGlyph = GlyphPc, ToName = pcName, Value = Mb(n.down), Percent = max > 0 ? Math.Clamp(n.down / max * 100, 0, 100) : 0, Brush = col });
            }
            if (n.state is "failed" || (n.state == "next" && live)) dirs.Clear();
            bool running = live && n.state == "running";
            bars.Add(new RouteBar
            {
                Route = route, Name = Race.LabelFor(p, route), Icon = Icons[route], Color = col,
                PillBg = win ? col : RouteColors.TintOf(route), PillFg = win ? RouteColors.Dark : col,
                IsWinner = win, ShowCheck = live && n.state == "done",
                StateText = running ? "measuring…" : live && n.state == "next" ? "next" : "",
                Fade = live && n.state == "next" ? 0.45 : 1,
                Dirs = dirs, Why = n.state == "failed" || n.why.Length > 0 ? (n.why.Length > 0 ? "Didn't work: " + n.why : "") : "",
                Lines = n.lines, ShowLines = n.lines.Count > 0 && (running || _showDetails),
            });
        }
        RouteBars.ItemsSource = bars;
        bool anyLines = bars.Any(x => x.Lines.Count > 0);
        DetailsLink.Visibility = !live && anyLines ? Visibility.Visible : Visibility.Collapsed;
        DetailsLink.Text = _showDetails ? "Hide what happened" : "Show what happened";
        long at = last != null ? Proto.L(last, "at") : sum.Select(x => x.at).DefaultIfEmpty(0).Max();
        LastTestAge.Text = live ? "" : at > 0 ? Ago(at) : "";
        VerdictText.Text = "";
    }

    static string Ago(long ms)
    {
        var s = (Proto.NowMs() - ms) / 1000;
        return s < 60 ? "just now" : s < 3600 ? $"{s / 60} min ago" : s < 86400 ? $"{s / 3600} h ago" : $"{s / 86400} d ago";
    }

    // ---------------- route picked by hand ----------------
    bool _settingMode;

    void ShowRouteMode()
    {
        _settingMode = true;
        var m = _peer?.ManualRoute ?? "auto";
        foreach (ComboBoxItem it in RouteModePick.Items) if ((string)it.Tag == m) RouteModePick.SelectedItem = it;
        _settingMode = false;
    }

    void OnRouteMode(object sender, SelectionChangedEventArgs e)
    {
        if (_settingMode || _peer == null || RouteModePick.SelectedItem is not ComboBoxItem it) return;
        var p = _peer; var route = (string)it.Tag;
        if ((p.ManualRoute ?? "auto") == route) return;
        if (Race.Running || _testing) { AddSpeedLine("A speed test is running: change the route when it ends."); ShowRouteMode(); return; }
        if (route == "direct" && !Lan.All().Any(a => a.Wired) && MessageBox.Show(this, "Wi-Fi Direct takes this PC off its Wi-Fi (no internet) until you change the route back. Continue?",
                "Velox", MessageBoxButton.OKCancel, MessageBoxImage.Information) != MessageBoxResult.OK) { ShowRouteMode(); return; }
        RouteModePick.IsEnabled = false;
        Task.Run(() => { try { RouteSwitch.SetManual(p, route); } finally { Ui.Run(() => { RouteModePick.IsEnabled = true; ShowRouteMode(); }); } });
    }

    // ---------------- QR pairing ----------------
    void OnShowQr(object sender, RoutedEventArgs e) => new QrWindow { Owner = this }.Show();

    // ---------------- peers & chat ----------------
    void OnPeerSelected(object sender, SelectionChangedEventArgs e)
    {
        _peer = PeerList.SelectedItem as Peer;
        if (_peer == null) { ChatPanel.Visibility = Visibility.Collapsed; EmptyText.Visibility = Visibility.Visible; return; }
        ChatPanel.Visibility = Visibility.Visible; EmptyText.Visibility = Visibility.Collapsed;
        PeerName.Text = _peer.Name;
        PeerStatus.Text = _peer.StatusText; PeerStatus.ToolTip = _peer.Ip;
        EventList.ItemsSource = _peer.Events;
        ShowRouteMode();
        RefreshBars();
        ScrollToEnd();
        ClearOpenChat();
        ShowBars();
        _peer.Events.CollectionChanged -= OnEventsChanged;
        _peer.Events.CollectionChanged += OnEventsChanged;
    }

    void OnEventsChanged(object? s, System.Collections.Specialized.NotifyCollectionChangedEventArgs e) => Dispatcher.BeginInvoke(ScrollToEnd, DispatcherPriority.Background);

    void ScrollToEnd()
    {
        if (EventList.Items.Count > 0) EventList.ScrollIntoView(EventList.Items[EventList.Items.Count - 1]);
    }

    void SendPaths(IEnumerable<string> paths)
    {
        var p = _peer;
        if (p == null) { MessageBox.Show(this, "Pick a device on the left first.", "Velox"); return; }
        var list = paths.ToList();
        Task.Run(() =>
        {
            var items = Files.Gather(list);
            int files = items.Count(i => !i.Dir);
            if (items.Count == 0) return;
            string title = files == 1 && items.Count == 1 ? items[0].Path : list.Count == 1 && items[0].Dir ? $"{items[0].Path} ({files} files)" : Files.BatchTitle(items.Where(i => !i.Dir).Select(i => i.Path).ToList());
            Sender.Enqueue(p, title, items);
        });
    }

    void OnPickFiles(object sender, RoutedEventArgs e)
    {
        var d = new OpenFileDialog { Multiselect = true, Title = "Send files" };
        if (d.ShowDialog(this) == true) SendPaths(d.FileNames);
    }

    void OnPickFolder(object sender, RoutedEventArgs e)
    {
        var d = new OpenFolderDialog { Multiselect = true, Title = "Send folders" };
        if (d.ShowDialog(this) == true) SendPaths(d.FolderNames);
    }

    void OnDragOver(object sender, DragEventArgs e)
    {
        e.Effects = e.Data.GetDataPresent(DataFormats.FileDrop) ? DragDropEffects.Copy : DragDropEffects.None;
        e.Handled = true;
    }

    void OnDrop(object sender, DragEventArgs e)
    {
        if (e.Data.GetData(DataFormats.FileDrop) is string[] paths) SendPaths(paths);
    }

    void OnSendText(object sender, RoutedEventArgs e) => SendMessage();
    void OnMessageKey(object sender, KeyEventArgs e) { if (e.Key == Key.Enter) { SendMessage(); e.Handled = true; } }

    void SendMessage()
    {
        var p = _peer; var t = MsgBox.Text.Trim();
        if (p == null || t.Length == 0) return;
        MsgBox.Text = "";
        Task.Run(() => Node.SendText(p, t));
    }

    void OnOpenFolder(object sender, RoutedEventArgs e)
    {
        Directory.CreateDirectory(Files.ReceiveRoot);
        Process.Start(new ProcessStartInfo("explorer.exe", $"\"{Files.ReceiveRoot}\"") { UseShellExecute = true });
    }

    // ---------------- transfer card buttons ----------------
    static TransferItem? ItemOf(object sender) => (sender as FrameworkElement)?.DataContext as TransferItem;

    void OnOpenItem(object sender, RoutedEventArgs e)
    {
        var it = ItemOf(sender); if (it == null) return;
        var target = it.Target;
        try
        {
            if (target != null && File.Exists(target))
                Process.Start(new ProcessStartInfo(target) { UseShellExecute = true });
            else if (it.Folder.Length > 0 && Directory.Exists(it.Folder))
                Process.Start(new ProcessStartInfo("explorer.exe", $"\"{it.Folder}\"") { UseShellExecute = true });
            else MessageBox.Show(this, "This file was moved or deleted.", "Velox");
        }
        catch (System.ComponentModel.Win32Exception)
        {
            // No app is set for this type: show Windows' "Open with" picker.
            if (target != null) Process.Start(new ProcessStartInfo("rundll32.exe", $"shell32.dll,OpenAs_RunDLL {target}") { UseShellExecute = true });
        }
        catch (Exception ex) { MessageBox.Show(this, ex.Message, "Velox"); }
    }

    void OnShowItem(object sender, RoutedEventArgs e)
    {
        var it = ItemOf(sender); if (it == null) return;
        var f = it.Paths.FirstOrDefault(File.Exists);
        if (f != null) Process.Start(new ProcessStartInfo("explorer.exe", $"/select,\"{f}\"") { UseShellExecute = true });
        else if (it.Folder.Length > 0 && Directory.Exists(it.Folder)) Process.Start(new ProcessStartInfo("explorer.exe", $"\"{it.Folder}\"") { UseShellExecute = true });
        else MessageBox.Show(this, "These files were moved or deleted.", "Velox");
    }

    // ---------------- copy ----------------

    /// <summary>One click on a message (or a card's name) shows Copy right there; right-click does the same.</summary>
    /// <summary>The steps behind a folded status line, in a see-through pop-up; click outside it to close.</summary>
    void OnStepsClick(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is not InfoItem last) return;
        e.Handled = true;
        var list = new StackPanel { Margin = new Thickness(0, 8, 0, 0) };
        foreach (var l in last.Run.Count > 0 ? last.Run : new List<InfoItem> { last })
        {
            var row = new DockPanel { Margin = new Thickness(0, 2, 0, 2) };
            var t = new TextBlock { Text = l.StepTime, Foreground = new SolidColorBrush(Color.FromRgb(0x8E, 0x8A, 0x93)), FontSize = 11.5, Margin = new Thickness(0, 0, 10, 0) };
            DockPanel.SetDock(t, Dock.Left);
            row.Children.Add(t);
            var bad = new[] { "failed", "couldn't", "didn't", "error", "doesn't answer", "not in time" }.Any(w => l.Text.Contains(w, StringComparison.OrdinalIgnoreCase));
            var col = bad ? Color.FromRgb(0xFF, 0x8F, 0x80) : LiveTest.RouteOf(l.Text) switch
            {
                "router" => Color.FromRgb(0x5E, 0xE6, 0xD8), "direct" => Color.FromRgb(0xC9, 0xB5, 0xFF), "hotspot" => Color.FromRgb(0xFF, 0x8F, 0x4D),
                _ => Color.FromRgb(0xC9, 0xC4, 0xBC)
            };
            var txt = new TextBox { Text = l.Text, IsReadOnly = true, BorderThickness = new Thickness(0), Background = Brushes.Transparent,
                Foreground = new SolidColorBrush(col), FontSize = 12.5, TextWrapping = TextWrapping.Wrap };
            row.Children.Add(txt);
            list.Children.Add(row);
        }
        var panel = new StackPanel();
        panel.Children.Add(new TextBlock { Text = "What happened", Foreground = Brushes.White, FontSize = 16, FontWeight = FontWeights.Bold });
        panel.Children.Add(new TextBlock { Text = "Click outside to close · select text to copy it", Foreground = new SolidColorBrush(Color.FromRgb(0xA3, 0xA2, 0xAA)), FontSize = 11 });
        panel.Children.Add(new ScrollViewer { Content = list, MaxHeight = 420, VerticalScrollBarVisibility = ScrollBarVisibility.Auto });
        var pop = new System.Windows.Controls.Primitives.Popup
        {
            StaysOpen = false, AllowsTransparency = true, Placement = System.Windows.Controls.Primitives.PlacementMode.Center, PlacementTarget = this,
            Child = new Border { Width = 560, Padding = new Thickness(18), CornerRadius = new CornerRadius(18), Background = new SolidColorBrush(Color.FromArgb(0xE6, 0x10, 0x0A, 0x08)),
                BorderBrush = new SolidColorBrush(Color.FromArgb(0x24, 0xFF, 0xFF, 0xFF)), BorderThickness = new Thickness(1), Child = panel }
        };
        pop.IsOpen = true;
    }

    void OnCopyClick(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        if (sender is FrameworkElement fe && fe.ContextMenu is { } cm)
        {
            cm.PlacementTarget = fe;
            cm.Placement = System.Windows.Controls.Primitives.PlacementMode.MousePoint;
            cm.DataContext = fe.DataContext;
            cm.IsOpen = true;
            e.Handled = true;
        }
    }

    void OnCopyMenu(object sender, RoutedEventArgs e)
    {
        var item = (sender as FrameworkElement)?.DataContext;
        string? text = item switch
        {
            TextItem t => t.Text,
            InfoItem i => i.Text,
            TransferItem x => x.Title,
            _ => null
        };
        if (string.IsNullOrEmpty(text)) return;
        for (int i = 0; i < 5; i++)
        {
            try { Clipboard.SetText(text); break; }
            catch { Thread.Sleep(50); }   // the clipboard can be busy for a moment
        }
        ShowCopied();
    }

    /// <summary>A small "Copied" tick that fades by itself.</summary>
    void ShowCopied()
    {
        var tip = new ToolTip { Content = "Copied ✓", Placement = System.Windows.Controls.Primitives.PlacementMode.Mouse, IsOpen = true };
        var t = new System.Windows.Threading.DispatcherTimer { Interval = TimeSpan.FromMilliseconds(900) };
        t.Tick += (_, _) => { t.Stop(); tip.IsOpen = false; };
        t.Start();
    }

    void OnPauseItem(object sender, RoutedEventArgs e)
    {
        var it = ItemOf(sender); var p = _peer; if (it == null || p == null) return;
        bool on = !it.Paused && !it.Finished;
        Task.Run(() => Sender.UserPause(p, it, on));
    }

    /// <summary>The X on a card: waiting → removed; running → asks, then stops; finished → only the card goes.</summary>
    void OnRemoveItem(object sender, RoutedEventArgs e)
    {
        var it = ItemOf(sender); var p = _peer; if (it == null || p == null) return;
        if (!it.Finished && it.StartMs > 0)
        {
            var q = MessageBox.Show(this, $"{(it.Mine ? "Stop sending" : "Stop receiving")} {it.Title}?\n{Fmt.Size(it.Shown)} of {Fmt.Size(it.Total)} done. The half-received file is deleted.",
                "Velox", MessageBoxButton.YesNo, MessageBoxImage.Question);
            if (q != MessageBoxResult.Yes) return;
        }
        if (!it.Finished) Task.Run(() => Sender.UserCancel(p, it));
        else if (!it.Ok) Resume.Discard(it.Xfer);
        p.Remove(it);
    }

    void OnRetryItem(object sender, RoutedEventArgs e) { if (ItemOf(sender) is { } it) it.WantRetry = true; }

    /// <summary>Right-click a device → Remove device…: its chat, records and results go (it can come back as new).</summary>
    void OnRemoveDevice(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is not Peer p) return;
        var note = p.Online ? $"\n{p.Name} is online now, so it will show up again (as new)." : "";
        if (MessageBox.Show(this, $"Remove {p.Name}?\nIts chat, transfer records and speed results on this PC are deleted.{note}",
                "Velox", MessageBoxButton.YesNo, MessageBoxImage.Question) != MessageBoxResult.Yes) return;
        if (ReferenceEquals(_peer, p)) { _peer = null; }
        Node.Forget(p);
    }

    /// <summary>"Slower than 50 MB/s · Run a speed test": pauses the transfer on both sides, tests, then resumes on the winner.</summary>
    void OnSlowTest(object sender, RoutedEventArgs e)
    {
        var it = ItemOf(sender); var p = _peer; if (it == null || p == null || _testing) return;
        it.SlowDismissed = true; it.Refresh();
        OpenSpeed(); _speed.Clear(); SetTesting(true);
        AddSpeedLine($"The transfer is paused for a speed test with {p.Name}; it resumes on the fastest route.");
        Task.Run(() =>
        {
            try
            {
                if (!it.Paused) Sender.UserPause(p, it, true);
                Thread.Sleep(1500);
                Race.Run(p, null, deep: false);
            }
            catch (Exception x) { Dbg.Log("test", "slow test: " + x.Message); }
            finally
            {
                Ui.Run(() => SetTesting(false));
                if (it.Paused || it.CanContinue) Sender.UserPause(p, it, false);
            }
        });
    }

    void OnRemoveText(object sender, RoutedEventArgs e) => OnDeleteText(sender, e);

    /// <summary>Deletes a message (your own on both devices).</summary>
    void OnDeleteText(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is TextItem t && _peer is { } p) Node.DeleteText(p, t);
    }

    void OnCopyAll(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is TextItem t) try { Clipboard.SetText(t.Text); } catch { }
    }

    void OnToggleMore(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is TextItem t) t.Expanded = !t.Expanded;
    }

    void OnResumeYes(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is ResumeItem r && _peer is { } p) Task.Run(() => Resume.Answer(p, r, true));
    }

    void OnSwitchYes(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is SwitchItem s && _peer is { } p) Task.Run(() => MidSwitch.Answer(p, s, true));
    }

    void OnSetupSkip(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is SetupItem s) { s.Skipped = true; if (sender is Button b) b.IsEnabled = false; }
    }

    void OnRouteAsk(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is not RouteAskOption o) return;
        // The option's card is the nearest RouteAskItem up the tree.
        DependencyObject? d = sender as DependencyObject;
        while (d != null && !((d as FrameworkElement)?.DataContext is RouteAskItem)) d = System.Windows.Media.VisualTreeHelper.GetParent(d);
        if ((d as FrameworkElement)?.DataContext is RouteAskItem item) RouteAsk.Answer(item, o.Key);
    }

    void OnSwitchNo(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is SwitchItem s && _peer is { } p) Task.Run(() => MidSwitch.Answer(p, s, false));
    }

    void OnResumeNo(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is ResumeItem r && _peer is { } p) Task.Run(() => Resume.Answer(p, r, false));
    }

    void OnSettings(object sender, RoutedEventArgs e) => new SettingsWindow { Owner = this }.ShowDialog();

    /// <summary>The rename pen: this PC's name; the other devices update at once.</summary>
    void OnRename(object sender, RoutedEventArgs e)
    {
        var res = Application.Current.Resources;
        var w = new Window { Title = "Rename this PC", Owner = this, Width = 380, SizeToContent = SizeToContent.Height, ResizeMode = ResizeMode.NoResize,
            WindowStartupLocation = WindowStartupLocation.CenterOwner, Background = (Brush)res["Bg"] };
        var sp = new StackPanel { Margin = new Thickness(20) };
        var box = new TextBox { Text = Node.MyName, FontSize = 14, Padding = new Thickness(6), MaxLength = 40 };
        sp.Children.Add(new TextBlock { Text = "This PC's name on your other devices", Foreground = (Brush)res["TextLo"], Margin = new Thickness(0, 0, 0, 8) });
        sp.Children.Add(box);
        var row = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Margin = new Thickness(0, 16, 0, 0) };
        var cancel = new Button { Content = "Cancel", Style = (Style)res["Btn"], Margin = new Thickness(0, 0, 8, 0) };
        var ok = new Button { Content = "Save", Style = (Style)res["YellowBtn"], IsDefault = true };
        cancel.Click += (_, _) => w.Close();
        ok.Click += (_, _) => { var n = box.Text.Trim(); w.Close(); if (n.Length > 0) Task.Run(() => Node.SetName(n)); ReadyText.Text = $"Ready to receive as {(n.Length > 0 ? n : Node.MyName)}"; };
        row.Children.Add(cancel); row.Children.Add(ok);
        sp.Children.Add(row);
        w.Content = sp;
        w.Loaded += (_, _) => { box.Focus(); box.SelectAll(); };
        DarkFrameOf(w);
        w.ShowDialog();
    }

    /// <summary>The ⋮ on a card: Copy (the whole item, a test's full log included) and Delete (this PC only).</summary>
    void OnItemMenu(object sender, RoutedEventArgs e)
    {
        if (sender is not FrameworkElement fe || _peer is not { } p) return;
        var item = fe.DataContext;
        var cm = new ContextMenu { PlacementTarget = fe, FontFamily = new FontFamily("Segoe UI") };
        var copy = new MenuItem { Header = "Copy" };
        copy.Click += (_, _) =>
        {
            string text = item switch
            {
                ResultItem r => string.Join("\n", new[] { r.Title }.Concat(r.Lines).Concat(new[] { "", "Full log:" }).Concat(r.Log)),
                TransferItem x => string.Join("\n", new[] { x.Title, x.Summary, x.DetailText, x.RouteText }.Concat(x.Paths.Take(50)).Where(s => !string.IsNullOrEmpty(s))),
                InfoItem i => i.Text,
                _ => ""
            };
            if (text.Length == 0) return;
            for (int k = 0; k < 5; k++) { try { Clipboard.SetText(text); break; } catch { Thread.Sleep(50); } }
            ShowCopied();
        };
        var del = new MenuItem { Header = "Delete" };
        del.Click += (_, _) =>
        {
            if (item is TransferItem t && !t.Finished) { OnRemoveItem(sender, e); return; }
            // A file this PC received can also be deleted from the disk.
            if (item is TransferItem got && got.Finished && got.Ok && !got.Mine && got.Paths.Any(File.Exists))
            {
                var q = MessageBox.Show(this, $"Delete {got.Title}?\n\nYes: also delete the {(got.Files == 1 ? "file" : $"{got.Files} files")} from this PC.\nNo: remove it from this chat only.",
                    "Velox", MessageBoxButton.YesNoCancel, MessageBoxImage.Question);
                if (q == MessageBoxResult.Cancel) return;
                if (q == MessageBoxResult.Yes)
                {
                    var paths = got.Paths.ToList(); var folder = got.Folder;
                    Task.Run(() =>
                    {
                        int n = 0;
                        foreach (var f in paths) try { if (File.Exists(f)) { File.Delete(f); n++; } } catch { }
                        try { if (folder.Length > 0 && Directory.Exists(folder)) foreach (var d in Directory.GetDirectories(folder, "*", SearchOption.AllDirectories).OrderByDescending(x => x.Length).Append(folder)) if (!Directory.EnumerateFileSystemEntries(d).Any()) Directory.Delete(d); } catch { }
                        Dbg.Log("files", $"deleted {n} of {paths.Count} received files ({got.Title})");
                    });
                }
            }
            if (item is EventItem ev) p.Remove(ev);
        };
        cm.Items.Add(copy); cm.Items.Add(del);
        cm.IsOpen = true;
    }

    void OnOtherTest(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        if (Race.TestPeer is { } q) PeerList.SelectedItem = Node.Peers.FirstOrDefault(x => ReferenceEquals(x, q));
    }


    /// <summary>[Fix] on the firewall line: Velox's rule in, Windows' rows for Velox's own exe files out (one admin question).</summary>
    void OnFirewall(object sender, RoutedEventArgs e)
    {
        FirewallFix.IsEnabled = false;
        Task.Run(() => { try { Firewall.Fix(); } finally { Ui.Run(() => { FirewallFix.IsEnabled = true; ShowFirewall(); }); } });
    }

    void ShowFirewall()
    {
        FirewallBar.Visibility = Firewall.Problem.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
        FirewallText.Text = Firewall.Problem;
    }

    // ---------------- the tray, and what the window's X does ----------------
    Tray? _tray;

    void SetupTray()
    {
        try { _tray = new Tray(() => BringUp(), TrayMenu); } catch (Exception e) { Dbg.Log("tray", e.Message); }
        Closing += (_, e) =>
        {
            if (App.Quitting || _tray == null || Settings.Get("close_button", "tray") != "tray") { App.Quitting = true; return; }
            e.Cancel = true;
            Hide();
            if (!Settings.GetBool("tray_told", false)) { Settings.SetBool("tray_told", true); ToastText("Velox is still running", "It's next to the clock. Quit from its menu there."); }
        };
        Closed += (_, _) => CloseTray();
        IsVisibleChanged += (_, _) => Seen();
        StateChanged += (_, _) => Seen();
        Seen();
    }
    void Seen() => Node.WindowSeen = IsVisible && WindowState != WindowState.Minimized;
    public void CloseTray() { _tray?.Dispose(); _tray = null; }

    /// <summary>Shows the window, wherever it was (the tray, minimized, behind others).</summary>
    public void BringUp()
    {
        Show();
        if (WindowState == WindowState.Minimized) WindowState = WindowState.Normal;
        Activate(); Topmost = true; Topmost = false; Focus();
    }

    void TrayMenu()
    {
        var cm = new ContextMenu { Placement = System.Windows.Controls.Primitives.PlacementMode.MousePoint };
        var open = new MenuItem { Header = "Open Velox" }; open.Click += (_, _) => BringUp();
        var quit = new MenuItem { Header = "Quit" }; quit.Click += (_, _) => App.Quit();
        cm.Items.Add(open); cm.Items.Add(quit);
        cm.IsOpen = true;
    }

    /// <summary>The tray icon's tooltip and ember dot, and the offline line in the device list.</summary>
    void TickTray()
    {
        var peers = Node.Peers.ToList();
        var run = peers.SelectMany(p => p.Events.OfType<TransferItem>().Where(x => !x.Finished && x.StartMs > 0).Select(x => (p, x))).FirstOrDefault();
        var tip = run.x == null ? "Velox" : run.x.Paused ? $"Paused · {(int)run.x.Percent} % · {run.p.Name}"
            : $"{(run.x.Mine ? "Sending to" : "Receiving from")} {run.p.Name} · {(int)run.x.Percent} % · {Fmt.MB(run.x.LiveMbps)}";
        _tray?.Set(tip, peers.Any(p => p.HasUnread));
        foreach (var p in peers) if (p.RowState != p.LastRowState || p.RowState == "running") { p.LastRowState = p.RowState; p.RaiseAll(); }
    }

    /// <summary>Offline devices fold away behind one plain line, always folded at first.</summary>
    void ShowFold()
    {
        var off = Node.Peers.Where(p => !p.Reachable).ToList();
        int fresh = off.Sum(p => p.Unread) + off.Count(p => p.Unread == 0 && p.UnreadStopped);
        foreach (var p in Node.Peers)
        {
            bool first = off.Count > 0 && ReferenceEquals(p, off[0]);
            p.FoldText = first ? $"{(Peer.ShowOffline ? "Hide" : "Show")} offline devices ({off.Count})  {(Peer.ShowOffline ? "▴" : "▾")}" : "";
            p.FoldNew = first && !Peer.ShowOffline && fresh > 0 ? $"  · {fresh} new" : "";
            p.InList = p.Reachable || Peer.ShowOffline || ReferenceEquals(p, _peer);
        }
        NoOnline.Visibility = Node.Peers.Any(p => p.Reachable) ? Visibility.Collapsed : Visibility.Visible;
    }

    void OnFold(object sender, MouseButtonEventArgs e)
    {
        e.Handled = true;       // the line isn't a device: nothing gets selected
        Peer.ShowOffline = !Peer.ShowOffline;
        ShowFold();
        foreach (var p in Node.Peers) p.RaiseAll();
    }

    void OnToggleNames(object sender, MouseButtonEventArgs e) { if (ItemOf(sender) is { } it) { it.ShowNames = !it.ShowNames; e.Handled = true; } }

    // ---------------- a new Velox: the big card ----------------
    string _laterFor = "";
    void OnUpdateNow(object sender, RoutedEventArgs e)
    {
        var who = _peer;
        Velox.Core.Logs.DownloadExe(m => { if (who != null) who.Add(new InfoItem(m)); else Node.Say(m); });
        ShowUpdate();
    }
    void OnUpdateLater(object sender, RoutedEventArgs e) { _laterFor = Velox.Core.Logs.Newer ?? ""; ShowUpdate(); }

    // ---------------- speed test ----------------
    void OpenSpeed() { }

    void SetTesting(bool on)
    {
        _testing = on;
        if (on) _testStarted = Proto.NowMs();
        EnduranceItem.IsEnabled = !on;
        // While a test runs the button stops it (every test ends within 90 s anyway).
        TestBtn.Content = on ? "Stop" : "Test";
        TestBtn.IsEnabled = true;
    }

    // ---------------- results card, link bar, versions, logs ----------------

    void OnResultClick(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is not ResultItem r) return;
        var box = new TextBox
        {
            Text = string.Join("\n", r.Log.Count > 0 ? r.Log : r.Lines), IsReadOnly = true, TextWrapping = TextWrapping.Wrap,
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto, FontFamily = new System.Windows.Media.FontFamily("Consolas"), FontSize = 12,
            Background = (System.Windows.Media.Brush)Application.Current.Resources["Bg"], Foreground = (System.Windows.Media.Brush)Application.Current.Resources["TextHi"],
            BorderThickness = new Thickness(0), Padding = new Thickness(12)
        };
        var w = new Window { Title = r.Title, Owner = this, Width = 640, Height = 560, Content = box, Background = box.Background };
        SettingsWindow.FitScreen(w, 640, 560, "log");
        w.SourceInitialized += (_, _) => DarkFrameOf(w);
        w.Show();
    }

    /// <summary>The bars under the chat header: a version mismatch, and an open fast link with "Back to router".</summary>
    void ShowBars()
    {
        var p = _peer;
        if (p == null) { VersionBar.Visibility = LinkBar.Visibility = Visibility.Collapsed; return; }
        if (p.VersionDiffers)
        {
            bool phoneOld = Velox.Core.Logs.NewerThan(Proto.Version, p.Version);
            // The bar names the older device. Here on the newer one it tells the other to update; on the older
            // one it opens Releases.
            VersionText.Text = phoneOld
                ? $"{p.Name} runs Velox {p.Version}, this PC {Proto.Version}: {p.Name} needs the update · click to tell {p.Name}"
                : $"{p.Name} runs Velox {p.Version}, this PC {Proto.Version}: update this PC · click to download it";
            VersionBar.Visibility = Visibility.Visible;
        }
        else VersionBar.Visibility = Visibility.Collapsed;
        // Not while the route still is the router, or while a transfer is being moved onto the new link (v0.2.2).
        if (p.ActiveRoute != null && p.Route != "router" && !p.Events.OfType<TransferItem>().Any(x => x.IsMoving))
        {
            bool wired = Lan.All().Any(a => a.Wired);
            LinkBarText.Text = p.ActiveRoute == "direct" && !wired
                ? $"On {Race.Label(p.ActiveRoute)}: this PC has no internet meanwhile, so it closes 5 min after the last transfer or message"
                : $"On {Race.Label(p.ActiveRoute)}: stays open while Velox runs";
            LinkBar.Visibility = Visibility.Visible;
        }
        else LinkBar.Visibility = Visibility.Collapsed;
    }

    void OnBackToRouter(object sender, RoutedEventArgs e)
    {
        var p = _peer; if (p == null) return;
        if (Race.Running) { AddSpeedLine("A speed test is running: go back to the router when it ends."); return; }
        // With a route picked by hand, the router becomes the pick (the menu shows what's really used).
        Task.Run(() => { if (p.ManualRoute != null) RouteSwitch.SetManual(p, "router"); else RouteSwitch.Deactivate(p); });
    }

    void OnOpenReleases(object sender, RoutedEventArgs e)
    {
        var p = _peer;
        if (p != null && sender == VersionBar && p.VersionDiffers && Velox.Core.Logs.NewerThan(Proto.Version, p.Version))
        {
            // This PC is the newer one: a silent note on the other device opens Releases there.
            bool sent = Node.Send(p, Proto.Obj(("t", "update_please"), ("ver", Proto.Version)));
            // A phone also gets the app itself from this PC (no internet needed).
            if (sent && p.Plat == "android" && ApkShare.File() is { } apk)
            {
                Sender.Enqueue(p, $"Velox {Proto.Version}.apk", Files.Gather(new[] { apk }));
                p.Add(new InfoItem($"Sending {p.Name} Velox {Proto.Version}: open the file there to update"));
            }
            else p.Add(new InfoItem(sent ? $"Asked {p.Name} to update to Velox {Proto.Version}" : $"{p.Name} isn't connected; update it from Releases"));
            return;
        }
        // This PC is the older one (or GitHub has a newer Velox): get the file itself, no Releases page.
        var who = p;
        Velox.Core.Logs.DownloadExe(m => { if (who != null) who.Add(new InfoItem(m)); else Node.Say(m); });
    }

    void ShowUpdate()
    {
        var v = Velox.Core.Logs.Newer;
        UpdateBar.Visibility = v != null && _laterFor != v ? Visibility.Visible : Visibility.Collapsed;
        if (v == null) return;
        UpdateTitle.Text = $"Velox {v} is out";
        UpdateHave.Text = $"This PC has {Proto.Version}";
        var notes = string.Join("\n", Velox.Core.Logs.NewerNotes.Take(4).Select(n => "•  " + n));
        UpdateNotes.Text = notes; UpdateNotes.Visibility = notes.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
        var st = Velox.Core.Logs.Updating;
        UpdateState.Text = st; UpdateState.Visibility = st.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
        UpdateBtn.IsEnabled = st.Length == 0 || st.StartsWith("Downloaded");
        // Once per version, a silent notification too.
        if (Settings.Get("upd_told") != v) { Settings.Set("upd_told", v); ToastText($"Velox {v} is ready to install", "Open Velox to see what's new and update."); }
    }

    void OnBothLogs(object sender, RoutedEventArgs e) => BothLogs(false);
    void OnLatestLogs(object sender, RoutedEventArgs e) => BothLogs(true);

    /// <summary>Both devices' logs in one file; [latest]: only from the newest test on (the usual thing to send).</summary>
    void BothLogs(bool latest)
    {
        var p = _peer; if (p == null) return;
        AddSpeedLine($"Collecting this PC's and {p.Name}'s logs{(latest ? " (latest test)" : "")}…");
        Task.Run(() =>
        {
            var f = Velox.Core.Logs.CollectBoth(p, out var text, latest);
            Ui.Run(() =>
            {
                try { Clipboard.SetText(text); } catch { }
                AddSpeedLine(f != null ? $"Both logs saved and copied: {f}" : "Both logs copied (couldn't save the file).");
                if (f != null) try { Process.Start(new ProcessStartInfo("explorer.exe", $"/select,\"{f}\"") { UseShellExecute = true }); } catch { }
            });
        });
    }

    void OnCopyLog(object sender, RoutedEventArgs e)
    {
        try { Clipboard.SetText(Dbg.Text()); AddSpeedLine("Debug log copied: paste it to Claude."); }
        catch (Exception ex) { AddSpeedLine("Couldn't copy the log: " + ex.Message); }
    }

    string PickedRoute => (RoutePick.SelectedItem as ComboBoxItem)?.Tag as string ?? "all";

    void OnRoutePicked(object sender, SelectionChangedEventArgs e)
    {
        if (RouteNote == null) return;
        RouteNote.Text = PickedRoute switch
        {
            "current" => "Measures whatever connects you now (~10 s). Nothing is set up, so it works while a route is set by hand.",
            "router" => "Deep test of the router route: 1/2/4/8 streams, storage, link info and the bottleneck.",
            "hotspot" => "Deep test of the PC hotspot route (the PC keeps its internet).",
            "direct" => Wlan.HasWifi() ? (Lan.All().Any(a => a.Wired) ? "Deep test of Wi-Fi Direct (this PC keeps its internet over the cable)." : "Deep test of Wi-Fi Direct. The PC goes offline during this test.") : "Not available: this PC has no Wi-Fi adapter.",
            _ => "Every route, measured fresh (it waits while there's progress). This can take a few minutes. The winner is saved for automatic switching."
        };
    }

    void OnMore(object sender, RoutedEventArgs e) { MoreBtn.ContextMenu.PlacementTarget = MoreBtn; MoreBtn.ContextMenu.IsOpen = true; }


    /// <summary>Clear chat: on both devices; received files stay. A checkbox also forgets the speed results.</summary>
    void OnClearChat(object sender, RoutedEventArgs e)
    {
        var p = _peer; if (p == null) return;
        var res = Application.Current.Resources;
        var w = new Window
        {
            Title = "Clear chat", Owner = this, Width = 440, SizeToContent = SizeToContent.Height, ResizeMode = ResizeMode.NoResize,
            WindowStartupLocation = WindowStartupLocation.CenterOwner, Background = (System.Windows.Media.Brush)res["Bg"],
        };
        var sp = new StackPanel { Margin = new Thickness(20) };
        sp.Children.Add(new TextBlock { Text = $"Clear chat with {p.Name}?", FontSize = 16, FontWeight = FontWeights.Bold, Foreground = (System.Windows.Media.Brush)res["TextHi"] });
        sp.Children.Add(new TextBlock { Text = "Clears it on both devices. Files you received stay where they are. This can't be undone.", TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 8, 0, 10), Foreground = (System.Windows.Media.Brush)res["TextLo"] });
        var cb = new CheckBox { Content = "Also forget speed results with this device", Foreground = (System.Windows.Media.Brush)res["TextHi"] };
        sp.Children.Add(cb);
        var row = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Margin = new Thickness(0, 16, 0, 0) };
        var cancel = new Button { Content = "Cancel", Style = (Style)res["Btn"], Margin = new Thickness(0, 0, 8, 0) };
        var ok = new Button { Content = "Clear", Style = (Style)res["RedBtn"] };
        cancel.Click += (_, _) => w.Close();
        ok.Click += (_, _) => { bool sp2 = cb.IsChecked == true; w.Close(); Task.Run(() => Node.ClearChat(p, sp2, fromPeer: false)); RefreshBars(); };
        row.Children.Add(cancel); row.Children.Add(ok);
        sp.Children.Add(row);
        w.Content = sp;
        DarkFrameOf(w);
        w.ShowDialog();
    }

    void OnTest(object sender, RoutedEventArgs e)
    {
        if (_testing) { AddSpeedLine("Stopping…"); Task.Run(() => Race.Stop(_peer)); return; }
        var p = _peer; if (p == null) return;
        var route = PickedRoute;
        if (route == "router" || (p.Plat != "android" && p.Plat != "windows" && route != "current")) { OnFullTest(sender, e); return; }
        if (route == "direct" && !Wlan.HasWifi()) { AddSpeedLine("This PC has no Wi-Fi adapter, so Wi-Fi Direct isn't possible."); return; }
        OpenSpeed(); _speed.Clear(); SetTesting(true);
        AddSpeedLine(route == "all" ? $"Testing every route with {p.Name}, measured fresh. This can take a few minutes; the PC may briefly switch Wi-Fi networks and reconnects by itself."
                                    : $"Testing {Race.Label(route)} with {p.Name} (this can take a few minutes)…");
        if (route == "current") AddSpeedLine("Current link: measuring what connects you now…");
        var only = route == "all" ? null : new List<string> { route };
        Task.Run(() => { try { Race.Run(p, only, deep: route != "all"); } finally { Ui.Run(() => SetTesting(false)); } });
    }

    void OnBtConnect(object sender, RoutedEventArgs e)
    {
        var p = _peer; if (p == null) return;
        ConnectBtn.IsEnabled = false;
        Task.Run(() => { try { Beacon.ConnectSmart(p); } finally { Ui.Run(() => ConnectBtn.IsEnabled = true); } });
    }

    void ShowRace(JsonObject r)
    {
        AddSpeedLine("");
        AddSpeedLine("ROUTE RACE RESULTS");
        var winner = Proto.S(r, "winner");
        if (r["routes"] is JsonArray arr)
            foreach (var n in arr)
            {
                var o = n!.AsObject();
                var route = Proto.S(o, "route");
                var name = Race.Label(route) + (route == winner ? "  ·  FASTEST" : "");
                string a = Proto.S(r, "a").Length > 0 ? Proto.S(r, "a") : Node.MyName, b = Proto.S(r, "b").Length > 0 ? Proto.S(r, "b") : (Race.LastPeer?.Name ?? "the other device");
                AddSpeedLine(Proto.B(o, "ok")
                    ? $"{name}: {a} → {b} {Fmt.MB(Proto.D(o, "up"))} · {b} → {a} {Fmt.MB(Proto.D(o, "down"))}{(Proto.D(o, "rtt", -1) > 0 ? $" · {Proto.D(o, "rtt"):0.0} ms" : "")}{(Proto.S(o, "note") != "" ? " · " + Proto.S(o, "note") : "")}"
                    : $"{name}: {Outcome.Words(o)}");
            }
        AddSpeedLine(winner == "" ? "No working route found." : $"Fastest: {Race.Label(winner)}");
        if (Proto.S(r, "verdict").Length > 0) AddSpeedLine(Proto.S(r, "verdict"));
        if (Proto.L(r, "secs") > 0) { var sec = Proto.L(r, "secs"); AddSpeedLine(sec < 60 ? $"Took {sec} s" : $"Took {sec / 60} min {sec % 60} s"); }
    }

    void OnFullTest(object sender, RoutedEventArgs e)
    {
        var p = _peer; if (p == null || _testing || p.Ip == null) return;
        OpenSpeed(); _speed.Clear(); SetTesting(true);
        var ip = p.Ip;
        Task.Run(() =>
        {
            void L(string s) => Ui.Run(() => AddSpeedLine(s));
            Node.AwaitControl(p, 20_000);
            try
            {
                var r = Proto.Obj(("kind", "full"), ("peer", p.Name), ("at", Proto.NowMs()), ("route", p.Route));
                L($"Testing via {Proto.RouteLabel(p.Route)} ({ip})");
                var pings = Enumerable.Range(0, 10).Select(_ => Node.Ping(p)).Where(x => x >= 0).OrderBy(x => x).ToList();
                double rtt = pings.Count > 0 ? pings[pings.Count / 2] / 1000.0 : -1;
                r["rttMs"] = rtt;
                L($"Latency: {(rtt >= 0 ? $"{rtt:0.0} ms" : "n/a")}");
                var my = Wlan.LinkInfo(); r["myLink"] = my;
                L(my.Count > 0 ? $"This PC: {Proto.S(my, "standard")} · {Proto.S(my, "band")} · {Fmt.Link(Proto.I(my, "linkMbps"))}" : "This PC: wired or no Wi-Fi link");
                var t = Node.Expect("linkinfo:" + p.Id);
                Node.Send(p, Proto.Obj(("t", "linkinfo_req")));
                var pl = Node.Await("linkinfo:" + p.Id, t, 3000)?["wifi"] as JsonObject;
                if (pl != null)
                {
                    r["peerLink"] = pl.DeepClone();
                    L($"{p.Name}: {Proto.S(pl, "standard", "Wi-Fi")} · {Proto.S(pl, "band")} · {Fmt.Link(Proto.I(pl, "linkMbps"))}");
                }
                var up = new JsonObject(); var down = new JsonObject();
                double best = 0;
                foreach (var s in new[] { 1, 2, 4, 8 })
                {
                    double u = Speed.Upload(ip, 3, s); up[s.ToString()] = u;
                    double d = Speed.Download(ip, 3, s); down[s.ToString()] = d;
                    best = Math.Max(best, Math.Max(u, d));
                    L($"{s} stream{(s > 1 ? "s" : "")}: upload {Fmt.MB(u)} · download {Fmt.MB(d)}");
                }
                r["up"] = up; r["down"] = down;
                RouteSwitch.SaveRace(p, Proto.Obj(("route", p.Route), ("ok", best > 0),
                    ("up", up.Select(x => (double)x.Value!).DefaultIfEmpty(0).Max()), ("down", down.Select(x => (double)x.Value!).DefaultIfEmpty(0).Max())));
                var (w, rd) = Speed.Disk(Files.ReceiveRoot);
                r["diskWrite"] = w; r["diskRead"] = rd;
                L($"This PC's disk: write {w:0} MB/s · read {rd:0} MB/s");
                int link = new[] { Proto.I(my, "linkMbps"), pl != null ? Proto.I(pl, "linkMbps") : 0 }.Where(x => x > 0).DefaultIfEmpty(0).Min();
                string verdict = w > 0 && w * 8 < best ? "Bottleneck: this PC's disk"
                    : link > 0 && best < link * 0.35 ? "Bottleneck: network path (interference, router hop, or CPU)"
                    : link > 0 ? $"Bottleneck: Wi-Fi link ({Fmt.Link(link)})"
                    : $"Best: {Fmt.MB(best)}";
                r["verdict"] = verdict;
                L(verdict);
                Speed.Save(r);
                p.Add(new InfoItem($"Speed test: best {Fmt.MB(best)}"));
            }
            catch (Exception ex) { L("Speed test failed: " + ex.Message); }
            finally { Ui.Run(() => SetTesting(false)); }
        });
    }

    void OnEndurance(object sender, RoutedEventArgs e)
    {
        var p = _peer; if (p == null || _testing || p.Ip == null) return;
        OpenSpeed(); _speed.Clear(); SetTesting(true);
        var ip = p.Ip;
        Task.Run(() =>
        {
            var samples = new List<double>();
            Ui.Run(() => AddSpeedLine("60-second download with 4 streams…"));
            double avg = Speed.Download(ip, 60, 4, s => { lock (samples) samples.Add(s); Ui.Run(() => AddSpeedLine(Fmt.MB(s))); });
            Ui.Run(() =>
            {
                AddSpeedLine($"Average {Fmt.MB(avg)} · min {Fmt.MB(samples.DefaultIfEmpty(0).Min())} · max {Fmt.MB(samples.DefaultIfEmpty(0).Max())}");
                SetTesting(false);
            });
            var arr = new JsonArray(); foreach (var s in samples) arr.Add(s);
            Speed.Save(Proto.Obj(("kind", "endurance"), ("peer", p.Name), ("at", Proto.NowMs()), ("avg", avg), ("samples", arr)));
        });
    }

    void OnExport(object sender, RoutedEventArgs e)
    {
        var d = new SaveFileDialog { FileName = "velox-speed-history.jsonl", Filter = "JSON lines|*.jsonl|All files|*.*" };
        if (d.ShowDialog(this) == true) File.WriteAllText(d.FileName, Speed.History());
    }
}

/// <summary>Settings window, built in code.</summary>
public class SettingsWindow : Window
{
    public SettingsWindow()
    {
        Title = "Velox settings";
        Width = 460; SizeToContent = SizeToContent.Height;
        Background = (System.Windows.Media.Brush)Application.Current.Resources["Bg"];
        Foreground = (System.Windows.Media.Brush)Application.Current.Resources["TextHi"];
        WindowStartupLocation = WindowStartupLocation.CenterOwner;
        var sp = new StackPanel { Margin = new Thickness(20) };
        TextBlock Label(string s) => new() { Text = s, FontWeight = FontWeights.SemiBold, Margin = new Thickness(0, 12, 0, 6) };

        sp.Children.Add(Label("Device name"));
        var name = new TextBox { Text = Node.MyName };
        name.LostFocus += (_, _) => { if (!string.IsNullOrWhiteSpace(name.Text)) Node.SetName(name.Text.Trim()); };
        sp.Children.Add(name);

        sp.Children.Add(Label("Receive folder"));
        sp.Children.Add(new TextBlock { Text = Files.ReceiveRoot, TextWrapping = TextWrapping.Wrap, Foreground = (System.Windows.Media.Brush)Application.Current.Resources["TextLo"] });

        // Start with Windows, and what the window's X does (v0.2.2).
        sp.Children.Add(Label("Start with Windows (in the tray)"));
        var swRow = new WrapPanel(); var swNote = new TextBlock { TextWrapping = TextWrapping.Wrap, FontSize = 12, Margin = new Thickness(0, 2, 0, 0), Foreground = (System.Windows.Media.Brush)Application.Current.Resources["TextLo"] };
        var swOn = new Button { Content = "On", Margin = new Thickness(0, 0, 6, 6) }; var swOff = new Button { Content = "Off", Margin = new Thickness(0, 0, 6, 6) };
        void ShowSw(string? err = null)
        {
            swOn.Style = (Style)Application.Current.Resources[AutoStart.Enabled ? "YellowBtn" : "Btn"]; swOff.Style = (Style)Application.Current.Resources[AutoStart.Enabled ? "Btn" : "YellowBtn"];
            swOn.IsEnabled = swOff.IsEnabled = true;
            swNote.Text = err != null ? "Couldn't change it: " + err : AutoStart.Enabled ? "Windows starts a copy kept in " + AutoStart.FixedExe + ". Opening a newer Velox updates that copy." : "Off: Velox runs only when you open it.";
        }
        void SetSw(bool on) { swOn.IsEnabled = swOff.IsEnabled = false; swNote.Text = "One moment…"; Task.Run(() => { var err = AutoStart.Set(on); Ui.Run(() => ShowSw(err)); }); }
        swOn.Click += (_, _) => SetSw(true); swOff.Click += (_, _) => SetSw(false);
        swRow.Children.Add(swOn); swRow.Children.Add(swOff); ShowSw();
        sp.Children.Add(swRow); sp.Children.Add(swNote);
        sp.Children.Add(Label("The window's close button"));
        sp.Children.Add(Pick(new[] { ("Hide to the tray", "tray"), ("Quit Velox", "quit") }, "close_button", "tray"));

        sp.Children.Add(Label("Automatic route switch (transfers of 64 MB or more)"));
        sp.Children.Add(Toggle(new[] { ("On", true), ("Off", false) }, "auto_route", true));
        sp.Children.Add(new TextBlock
        {
            Text = "Speed comes first. A fast link that takes a device's internet away closes 5 minutes after the last transfer or message; one that doesn't stays open while Velox runs.",
            TextWrapping = TextWrapping.Wrap, FontSize = 12, Margin = new Thickness(0, 4, 0, 0),
            Foreground = (System.Windows.Media.Brush)Application.Current.Resources["TextLo"]
        });

        // Speed tests: what "fastest" means. Synced with the other device (the golden rule); Auto follows it too.
        sp.Children.Add(Label("Speed tests: the fastest route means"));
        var fmPreview = new TextBlock { TextWrapping = TextWrapping.Wrap, FontSize = 12, Margin = new Thickness(0, 2, 0, 0), Foreground = (System.Windows.Media.Brush)Application.Current.Resources["TextLo"] };
        void FmPreview()
        {
            var pp = Race.LastPeer;
            fmPreview.Text = (pp != null && RouteSwitch.BestOf(pp) is { } bb ? $"With your last test with {pp.Name}: {Race.LabelFor(pp, bb.route)}. " : "")
                + "Most stable: the route whose slower direction is best. Average: both directions together. Highest speed: the fastest number, in the direction the files go.";
        }
        var fmWrap = new WrapPanel();
        var fmButtons = new List<Button>();
        foreach (var (label, v) in new[] { ("Most stable", "stable"), ("Average", "avg"), ("Highest speed", "max") })
        {
            var b = new Button { Content = label, Tag = v, Margin = new Thickness(0, 0, 6, 6), Style = (Style)Application.Current.Resources[FastMetric.Mode == v ? "YellowBtn" : "Btn"] };
            b.Click += (_, _) =>
            {
                FastMetric.Set(v);
                foreach (var o in fmButtons) o.Style = (Style)Application.Current.Resources[(string)o.Tag == v ? "YellowBtn" : "Btn"];
                FmPreview();
            };
            fmButtons.Add(b); fmWrap.Children.Add(b);
        }
        FmPreview();
        sp.Children.Add(fmWrap); sp.Children.Add(fmPreview);

        sp.Children.Add(Label("Lab: socket buffers (new connections)"));
        var buf = Toggle(new[] { ("Fixed 4 MB", false), ("System auto", true) }, "lab_auto_buf", false);
        foreach (Button b in buf.Children) b.Click += (_, _) => Proto.AutoBuffers = Settings.GetBool("lab_auto_buf", false);
        sp.Children.Add(buf);

        sp.Children.Add(Label("Half-finished files"));
        var halfText = new TextBlock { TextWrapping = TextWrapping.Wrap, Foreground = (System.Windows.Media.Brush)Application.Current.Resources["TextLo"] };
        var clean = new Button { Content = "Clean up", Style = (Style)Application.Current.Resources["Btn"], HorizontalAlignment = HorizontalAlignment.Left, Margin = new Thickness(0, 6, 0, 0) };
        void ShowHalf() { long h = Resume.HalfBytes(); halfText.Text = (h > 0 ? Fmt.Size(h) : "None") + " · parts of stopped transfers, kept so they can continue; removed by themselves after 3 days."; clean.IsEnabled = h > 0; }
        clean.Click += (_, _) => { long n = Resume.CleanAll(); ShowHalf(); halfText.Text = $"Freed {Fmt.Size(n)}. " + halfText.Text; };
        ShowHalf();
        sp.Children.Add(halfText); sp.Children.Add(clean);

        // Old link profiles (from before v0.1.15): Velox can't prove it made them, so it asks once.
        if (!Settings.GetBool("old_direct_done", false))
        {
            var old = Wlan.OldLooking();
            if (old.Count > 0)
            {
                sp.Children.Add(Label("Old Wi-Fi Direct profiles"));
                var oldText = new TextBlock
                {
                    Text = $"Found {old.Count} Wi-Fi profile{(old.Count == 1 ? "" : "s")} that look{(old.Count == 1 ? "s" : "")} like old Velox links: {string.Join(", ", old.Take(5))}{(old.Count > 5 ? "…" : "")}. Velox can't prove it made them, so it asks. Remove them?",
                    TextWrapping = TextWrapping.Wrap, Foreground = (System.Windows.Media.Brush)Application.Current.Resources["TextLo"]
                };
                var row = new WrapPanel { Margin = new Thickness(0, 6, 0, 0) };
                var rm = new Button { Content = "Remove", Style = (Style)Application.Current.Resources["Btn"], Margin = new Thickness(0, 0, 8, 0) };
                var keep = new Button { Content = "Keep them", Style = (Style)Application.Current.Resources["Btn"] };
                rm.Click += (_, _) => { int n = Wlan.RemoveOld(old); Settings.SetBool("old_direct_done", true); oldText.Text = $"Removed {n} of {old.Count}."; row.Visibility = Visibility.Collapsed; };
                keep.Click += (_, _) => { Settings.SetBool("old_direct_done", true); oldText.Text = "Kept. Velox won't ask again."; row.Visibility = Visibility.Collapsed; };
                row.Children.Add(rm); row.Children.Add(keep);
                sp.Children.Add(oldText); sp.Children.Add(row);
            }
        }

        sp.Children.Add(Label("Updates"));
        var rel = new Button { Content = "Open Velox releases", Style = (Style)Application.Current.Resources["Btn"], HorizontalAlignment = HorizontalAlignment.Left };
        rel.Click += (_, _) => { try { System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo("https://github.com/ashes-remain/Velox/releases") { UseShellExecute = true }); } catch { } };
        sp.Children.Add(rel);

        sp.Children.Add(new TextBlock
        {
            Text = $"Velox {Proto.Version} beta · protocol v1",
            Margin = new Thickness(0, 16, 0, 0),
            Foreground = (System.Windows.Media.Brush)Application.Current.Resources["TextLo"]
        });
        var close = new Button { Content = "Close", Style = (Style)Application.Current.Resources["RedBtn"], Margin = new Thickness(0, 16, 0, 0), HorizontalAlignment = HorizontalAlignment.Right };
        close.Click += (_, _) => { if (!string.IsNullOrWhiteSpace(name.Text)) Node.SetName(name.Text.Trim()); Close(); };
        // Everything scrolls; Close stays pinned at the bottom. Never taller than the screen (any display scaling).
        sp.Margin = new Thickness(20, 20, 20, 8);
        var scroll = new ScrollViewer { Content = sp, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled };
        close.Margin = new Thickness(0, 8, 20, 14);
        var dock = new DockPanel { LastChildFill = true };
        DockPanel.SetDock(close, Dock.Bottom);
        dock.Children.Add(close);
        dock.Children.Add(scroll);
        Content = dock;
        FitScreen(this, 460, 0, "settings");
    }

    /// <summary>
    /// Keeps a window inside the screen's work area (taskbar left free), lets it be resized, and remembers its size.
    /// [h] 0: as tall as its content, up to the screen.
    /// </summary>
    public static void FitScreen(Window w, double width, double h, string key)
    {
        var area = SystemParameters.WorkArea;
        // Every Velox window gets the dark title bar (Windows draws it white otherwise).
        w.SourceInitialized += (_, _) => MainWindow.DarkFrameOf(w);
        w.ResizeMode = ResizeMode.CanResize;
        w.MaxHeight = area.Height - 16;
        w.MaxWidth = area.Width - 16;
        w.MinWidth = Math.Min(360, width);
        w.MinHeight = 240;
        double sw = Settings.GetInt("win_w_" + key, 0), sh = Settings.GetInt("win_h_" + key, 0);
        w.Width = Math.Min(sw > 0 ? sw : width, w.MaxWidth);
        if (sh > 0) { w.SizeToContent = SizeToContent.Manual; w.Height = Math.Min(sh, w.MaxHeight); }
        else if (h > 0) { w.SizeToContent = SizeToContent.Manual; w.Height = Math.Min(h, w.MaxHeight); }
        else w.SizeToContent = SizeToContent.Height;
        // A size you set by hand (WPF stops fitting to content then) is kept for next time.
        w.Closing += (_, _) =>
        {
            if (w.SizeToContent != SizeToContent.Manual || w.WindowState != WindowState.Normal) return;
            Settings.SetInt("win_w_" + key, (int)w.ActualWidth); Settings.SetInt("win_h_" + key, (int)w.ActualHeight);
        };
        // Back on screen if it opened partly off it.
        w.ContentRendered += (_, _) =>
        {
            if (w.Top + w.ActualHeight > area.Bottom) w.Top = Math.Max(area.Top, area.Bottom - w.ActualHeight);
            if (w.Top < area.Top) w.Top = area.Top;
        };
    }

    static WrapPanel Toggle((string label, bool value)[] opts, string key, bool def)
    {
        var wp = new WrapPanel();
        var buttons = new List<Button>();
        foreach (var (label, v) in opts)
        {
            var b = new Button { Content = label, Tag = v, Margin = new Thickness(0, 0, 6, 6) };
            b.Style = (Style)Application.Current.Resources[Settings.GetBool(key, def) == v ? "YellowBtn" : "Btn"];
            b.Click += (_, _) =>
            {
                Settings.SetBool(key, v);
                foreach (var o in buttons) o.Style = (Style)Application.Current.Resources[(bool)o.Tag == v ? "YellowBtn" : "Btn"];
            };
            buttons.Add(b); wp.Children.Add(b);
        }
        return wp;
    }

    static WrapPanel Pick((string label, string value)[] opts, string key, string def)
    {
        var wp = new WrapPanel();
        var buttons = new List<Button>();
        foreach (var (label, v) in opts)
        {
            var b = new Button { Content = label, Tag = v, Margin = new Thickness(0, 0, 6, 6) };
            b.Style = (Style)Application.Current.Resources[Settings.Get(key, def) == v ? "YellowBtn" : "Btn"];
            b.Click += (_, _) =>
            {
                Settings.Set(key, v);
                foreach (var o in buttons) o.Style = (Style)Application.Current.Resources[(string)o.Tag == v ? "YellowBtn" : "Btn"];
            };
            buttons.Add(b); wp.Children.Add(b);
        }
        return wp;
    }

    static WrapPanel Choice(int[] values, string key, Func<int, string> label)
    {
        var wp = new WrapPanel();
        int cur = Settings.GetInt(key);
        var buttons = new List<Button>();
        foreach (var v in values)
        {
            var b = new Button { Content = label(v), Tag = v, Margin = new Thickness(0, 0, 6, 6) };
            b.Style = (Style)Application.Current.Resources[v == cur ? "YellowBtn" : "Btn"];
            b.Click += (_, _) =>
            {
                Settings.SetInt(key, v);
                foreach (var o in buttons) o.Style = (Style)Application.Current.Resources[(int)o.Tag == v ? "YellowBtn" : "Btn"];
            };
            buttons.Add(b);
            wp.Children.Add(b);
        }
        return wp;
    }
}
