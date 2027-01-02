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
    readonly ObservableCollection<SpeedLine> _speed = new();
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
            if (id != null) JoinText.Text = $"Waiting for {who ?? "the phone"} to join {Velox.Core.JoinWait.Ssid}";
            CoverJoin(id != null, who);
            if (id == null && StatusText.Text.StartsWith("Waiting for ")) StatusText.Visibility = Visibility.Collapsed;      // over: nothing stays standing there
        });
        SetupAlerts();
        WifiRec.Ended += OnRecording;
        WifiCard.Offer += () => Ui.Run(() =>
        {
            if (IsVisible) AskCard("This PC's Wi-Fi Direct is stuck", "Windows ended it at once. Restarting the Wi-Fi card cured that before. ");
            else ToastText("This PC's Wi-Fi Direct is stuck", "Velox → Speed test → Logs → \"Restart the Wi-Fi card\" usually cures it.");
        });
        Velox.Core.Logs.CheckUpdate();
        _ = Velox.Core.Hotspot.CleanStart();   // v0.2.1: your hotspot name back, if Velox ended while it ran as Velox-…
        SetupTray();
        Firewall.Changed += () => Dispatcher.BeginInvoke(ShowFirewall);
        ShowFirewall();
        // Clean up after a crash or power cut: Velox's own leftover Wi-Fi profiles and temp files only.
        Task.Run(() => { try { Wlan.Sweep(); } catch (Exception ex) { Dbg.Log("wlan", "sweep: " + ex.Message); } Wlan.Guard(); });
        PeerList.ItemsSource = Node.Peers;
        PeerList.PreviewMouseDown += (_, _) => Node.HoldOrder = true;
        PreviewMouseUp += (_, _) => Node.HoldOrder = false; Deactivated += (_, _) => Node.HoldOrder = false;
        PreviewMouseDown += (_, e) => { if (_hBox is { } t && !t.IsMouseOver) { t.Select(0, 0); HideHandles(); } };
        EventList.AddHandler(ScrollViewer.ScrollChangedEvent, new ScrollChangedEventHandler((_, e) => { if (e.VerticalChange != 0) HideHandles(); }));
        ShowOld(); Race.LogSecondWifi();
        SendMenu.Listen(paths => Ui.Run(() => { try { new SendToWindow(paths, p => { BringUp(); OpenFor(p); }).Show(); } catch (Exception x) { Dbg.Log("send-menu", x.ToString()); } }));
        Trust.Asked += q => Ui.Run(() => VAsk.TrustAsk(this, q));
        Mover.WantTest += p => Ui.Run(() => { if (ReferenceEquals(_peer, p) && !_testing) StartTest(p, "all"); else Task.Run(() => Race.Run(p)); });
        VersionTag.Text = $"{Proto.Version} beta";
        SpeedLines.ItemsSource = _speed; SizeChanged += (_, _) => FitSpeed(); FitSpeed();
        Node.Log += s => Ui.Run(() => AddSpeedLine(s));
        FastMetric.Changed += () => Ui.Run(RefreshBars);
        Race.Finished += r => Ui.Run(() =>
        {
            LiveTest.End(); _showDetails = false;
            ShowRace(r); RefreshBars();
            // The results stay in that device's chat, with the whole log behind a click.
            if (Race.LastPeer is { } lp) { var card = ResultItem.From(r, _speed.Select(x => x.Text).ToList(), lp); if (Proto.S(r, "unclean").Length == 0) Auto.Learn(lp, card.Data); lp.Add(card); }
        });
        Race.SharedResult += (p, r) => Ui.Run(() => { LiveTest.End(); var card = ResultItem.From(r, _speed.Select(x => x.Text).ToList(), p, there: true); if (Proto.S(r, "unclean").Length == 0) Auto.Learn(p, card.Data); p.Add(card); });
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
            ShowRouteMode();
            ShowBars();
        });
        var timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(300) };
        int n = 0, shownCount = -1;
        timer.Tick += (_, _) =>
        {
            n++;
            if (n % 3000 == 0) Task.Run(Resume.SweepDaily);
            if (n % 2 == 0) { TickAlerts(); TickTray(); }
            if (Velox.Core.Logs.UpdatePercent >= 0) ShowUpdate();
            if (n % 10 == 0) { ShowBars(); ShowUpdate(); ShowFold(); _peer?.Refold(); }
            if (n % 14 == 0 && Firewall.Problem.Length > 0) Task.Run(() => Firewall.Check());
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
            BtText.Text = Beacon.Status; ShowCopy();
            ShowBt(n);
            // Who's busy with this PC stands first and glows (v0.2.5.2).
            if (n % 2 == 0) { bool moved = false; foreach (var p in Node.Peers.ToList()) moved |= p.LookBusy(); if (moved) Node.Publish(); }
            PortBanner.Visibility = Node.PortBusy ? Visibility.Visible : Visibility.Collapsed;
            if (n % 10 == 0)
            {
                if (_peer != null) { RefreshBars(); ShowRouteMode(); }
                Task.Run(() => Hotspot.CardProblem());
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

    // ---------------- Bluetooth is off (v0.2.5.2) ----------------
    long _nobodyAt; bool _btAsked, _btShown;
    void ShowBt(int n)
    {
        bool off = BtHint.Off;
        if (off != _btShown)
        {
            _btShown = off; BtGlow.Visibility = off ? Visibility.Visible : Visibility.Collapsed; BtText.Visibility = off ? Visibility.Collapsed : Visibility.Visible;
            // Breathes for a few seconds, then stands still. With animations off in Windows it never moves.
            if (off && SystemParameters.ClientAreaAnimation) BtGlowBack.BeginAnimation(OpacityProperty, new System.Windows.Media.Animation.DoubleAnimation(1, 0.45, TimeSpan.FromSeconds(1.1)) { AutoReverse = true, RepeatBehavior = new System.Windows.Media.Animation.RepeatBehavior(3), FillBehavior = System.Windows.Media.Animation.FillBehavior.Stop });
        }
        if (n % 4 != 0) return;
        bool want = BtHint.Wanted;
        BtBar.Visibility = want ? Visibility.Visible : Visibility.Collapsed;
        if (want) { BtTitle.Text = BtHint.Title; BtWhy.Text = BtHint.Text; BtYes.Content = BtHint.Yes; }
        // Nobody found for about 10 s: asked once, only while you look at Velox.
        if (Node.Peers.Any(p => p.Reachable)) { _nobodyAt = 0; return; }
        if (_nobodyAt == 0) _nobodyAt = Proto.NowMs();
        if (!want || _btAsked || !IsActive || Proto.NowMs() - _nobodyAt < 10_000) return;
        _btAsked = true;
        Dispatcher.BeginInvoke(() =>
        {
            var a = VAsk.Show(this, BtHint.Failed ? BtHint.Title : "No device found, and Bluetooth is off", BtHint.Text, BtHint.Yes, "Cancel");
            if (a == true) BtHint.Go(); else if (a == false) BtHint.Cancel();
        });
    }
    void OnBtYes(object sender, RoutedEventArgs e) => BtHint.Go();
    void OnBtNo(object sender, RoutedEventArgs e) { BtHint.Cancel(); BtBar.Visibility = Visibility.Collapsed; }

    readonly List<SpeedLine> _older = new();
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
        _speed.Add(new SpeedLine(c));
        while (_speed.Count > 200) _speed.RemoveAt(0);
        if (_follow && LogBox.Visibility == Visibility.Visible) Dispatcher.BeginInvoke(() => { if (_follow) PanelScroll.ScrollToEnd(); }, DispatcherPriority.Background);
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
        /// <summary>Not steady: what the yellow mark says (v0.2.5.5).</summary>
        public string Odd { get; init; } = ""; public bool HasOdd => Odd.Length > 0;
        public System.Windows.Media.Brush Brush { get; init; } = null!;
        public string Full => $"{FromName} → {ToName}";
        /// <summary>Names and speed fit on one line.</summary>
        public bool OneLine => FromName.Length + ToName.Length <= 21; public bool TwoLines => !OneLine;
    }

    /// <summary>One step under a route, with its mark.</summary>
    public sealed record Step(string Text, bool Done, bool Bad, bool Now, System.Windows.Media.Brush Brush);

    public sealed class RouteBar
    {
        public string Route { get; init; } = "";
        public string Name { get; init; } = "";
        public System.Windows.Media.Geometry Icon { get; init; } = null!;
        public System.Windows.Media.Brush Color { get; init; } = null!;
        public System.Windows.Media.Brush PillBg { get; init; } = null!;
        public System.Windows.Media.Brush PillFg { get; init; } = null!;
        public bool IsWinner { get; init; }
        public string WinText { get; init; } = "FASTEST";
        public Brush WinColor { get; init; } = Brushes.Transparent;
        public string Cost { get; init; } = "";
        public bool HasCost => Cost.Length > 0;
        public bool ShowCheck { get; init; }
        public string StateText { get; init; } = "";
        public double Fade { get; init; } = 1;
        public List<DirRow> Dirs { get; init; } = new();
        public string Why { get; init; } = "";
        public bool HasWhy => Why.Length > 0;
        public List<Step> Lines { get; init; } = new();
        public bool ShowLines { get; init; }
    }

    static readonly Dictionary<string, System.Windows.Media.Geometry> Icons = new()
    {
        ["router"] = System.Windows.Media.Geometry.Parse("M5,13 H19 A2,2 0 0 1 21,15 V18 A2,2 0 0 1 19,20 H5 A2,2 0 0 1 3,18 V15 A2,2 0 0 1 5,13 Z M8,13 L6,6 M16,13 L18,6"),
        [Wfd.Key] = System.Windows.Media.Geometry.Parse("M4,9 H17 L14,6 M20,15 H7 L10,18"),
        ["direct"] = System.Windows.Media.Geometry.Parse("M4,9 H17 L14,6 M20,15 H7 L10,18"),
        ["hotspot"] = System.Windows.Media.Geometry.Parse("M5,12.5 A10,10 0 0 1 19,12.5 M8.5,16 A5,5 0 0 1 15.5,16 M12,19.4 L12,19.6"),
    };
    const string GlyphPc = "\uE7F8", GlyphPhone = "\uE8EA";
    bool _showDetails;

    void OnToggleDetails(object sender, System.Windows.Input.MouseButtonEventArgs e) { _showDetails = !_showDetails; RefreshBars(); }
    void OnToggleFullLog(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        bool open = LogBox.Visibility != Visibility.Visible;
        LogBox.Visibility = open ? Visibility.Visible : Visibility.Collapsed;
        FullLogToggle.Text = open ? "Hide the full log ▴" : "Show the full log ▾";
        _follow = open;
        if (open) Dispatcher.BeginInvoke(() => PanelScroll.ScrollToEnd(), DispatcherPriority.Background);
        LatestBtn.Visibility = Visibility.Collapsed;
    }

    // The open log follows its newest line until you scroll up; "Latest" brings it back (v0.2.5, as on the phone).
    bool _follow;
    void OnPullPast(object sender, System.Windows.Input.ManipulationBoundaryFeedbackEventArgs e) => e.Handled = true;
    void OnPanelScroll(object sender, ScrollChangedEventArgs e)
    {
        bool log = LogBox.Visibility == Visibility.Visible, end = PanelScroll.VerticalOffset >= PanelScroll.ScrollableHeight - 4;
        if (end) _follow = log; else if (e.VerticalChange < 0 && e.ExtentHeightChange == 0) _follow = false;
        LatestBtn.Visibility = log && !_follow && !end && LiveTest.Active ? Visibility.Visible : Visibility.Collapsed;
    }
    void OnLatest(object sender, RoutedEventArgs e) { _follow = true; PanelScroll.ScrollToEnd(); }

    /// <summary>The speed panel: 320 wide, up to 380 where there's room, less in a window under 1000.</summary>
    void FitSpeed() => SpeedCol.Width = new GridLength(Math.Clamp(ActualWidth * 0.27, ActualWidth < 1000 ? 260 : 320, 380));

    void ShowCopy()
    {
        var cb = (_peer ?? Race.LastPeer) is { } p ? Copy.Now(p.Id) : null;
        CopyBox.Visibility = cb != null ? Visibility.Visible : Visibility.Collapsed;
        if (cb != null) { CopyWay.Text = cb.Way; CopyNow.Text = cb.Mbps > 0 ? $"{Fmt.Short(cb.Mbps / 8)} MB/s" : "…"; CopyBar.Value = cb.Part * 100; CopyPart.Text = $"{(int)(cb.Part * 100)} %"; }
    }

    static string Mb(double v) => v <= 0 ? "—" : $"{Fmt.Short(v)} MB/s";

    /// <summary>
    /// The speed panel (v0.1.24): each route as a coloured capsule, a bar per direction with device names, one
    /// FASTEST (as "fastest" is set in Speed tests). During a test: live state, and the running route's own lines.
    /// </summary>
    void OnJoinSkip(object sender, RoutedEventArgs e) => Task.Run(Velox.Core.JoinWait.Skip);

    void RefreshBars()
    {
        // No chat open: the latest test, with its device's name (never "no test" when there was one).
        var p = _peer ?? Race.LastPeer;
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
            foreach (var route in Race.AllWith(p))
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
        BarsTitle.Text = (live ? $"TESTING NOW{(Race.LeftText.Length > 0 ? " · " + Race.LeftText : "")}" : "LAST TEST") + (_peer == null ? $" · {p.Name}" : "");
        // The copy that runs now (v0.2.5.5): 0 to 100 % over its 20 seconds, like copying a file. Setting up and joining stay in words, below.
        ShowCopy();
        double max = nums.Values.SelectMany(x => new[] { x.up, x.down }).DefaultIfEmpty(0).Max();
        string winner = "", same = "", pick = ""; var links = new List<LinkRow>();
        if (!live)
        {
            // Exactly what the test's card says: FASTEST and AUTO'S PICK once each, with the host (v0.2.5.3).
            var rs = new System.Text.Json.Nodes.JsonArray();
            foreach (var x in nums.Where(x => x.Value.ok && (x.Value.up > 0 || x.Value.down > 0)))
                rs.Add(Proto.Obj(("route", x.Key), ("ok", true), ("host", HostOf(p, x.Key, last)), ("tap", Odd(last, x.Key, "tap") == "true"), ("out", x.Value.up * 8), ("in", x.Value.down * 8)));
            if (rs.Count > 1)
            {
                links = Links.Of(p, rs.OfType<System.Text.Json.Nodes.JsonObject>()); winner = Links.Fastest(links)?.Route ?? "";
                var v = Auto.Verdict(p, rs); pick = v.winner; same = v.line;
            }
        }
        string pcName = Node.MyName, phone = p.Name;
        var bars = new List<RouteBar>();
        foreach (var route in Race.AllWith(p))
        {
            if (!nums.TryGetValue(route, out var n) || route == "direct" && p.Plat == "windows") continue;      // no phone here
            var col = RouteColors.Of(p.Shown(route));
            bool win = route == winner;
            var dirs = new List<DirRow>();
            if (n.up > 0 || n.down > 0 || n.state != "next")
            {
                // The other device's own icon: a PC gets the PC icon, never the phone's.
                var otherGlyph = p.Plat == "windows" ? GlyphPc : GlyphPhone;
                dirs.Add(new DirRow { FromGlyph = GlyphPc, FromName = pcName, ToGlyph = otherGlyph, ToName = phone, Value = !live && n.up <= 0 ? "not measured" : Mb(n.up), Odd = live ? "" : OddWords(last, route, "odd_up"), Percent = max > 0 ? Math.Clamp(n.up / max * 100, 0, 100) : 0, Brush = col });
                dirs.Add(new DirRow { FromGlyph = otherGlyph, FromName = phone, ToGlyph = GlyphPc, ToName = pcName, Value = !live && n.down <= 0 ? "not measured" : Mb(n.down), Odd = live ? "" : OddWords(last, route, "odd_down"), Percent = max > 0 ? Math.Clamp(n.down / max * 100, 0, 100) : 0, Brush = col });
            }
            if (n.state is "failed" || (n.state == "next" && live)) dirs.Clear();
            bool running = live && n.state == "running";
            bars.Add(new RouteBar
            {
                Route = route, Name = HostOf(p, route, last) is { Length: > 0 } hn ? $"{(route == Wfd.Key ? "Wi-Fi Direct" : "Hotspot")} · {hn} hosts" : Race.LabelFor(p, route), Icon = Icons[p.Shown(route)], Color = col,
                PillBg = RouteColors.TintOf(p.Shown(route)), PillFg = col,
                IsWinner = win || route == pick, WinText = string.Join(" · ", new[] { win ? "FASTEST" : "", route == pick ? "AUTO'S PICK" : "" }.Where(x => x.Length > 0)), WinColor = col, Cost = links.FirstOrDefault(x => x.Route == route)?.Cost ?? "", ShowCheck = live && n.state == "done",
                StateText = running ? "measuring…" : live && n.state == "next" ? "next" : "",
                Fade = live && n.state == "next" ? 0.45 : 1,
                Dirs = dirs, Why = n.state == "failed" || n.why.Length > 0 ? (n.why.Length > 0 ? "Didn't work: " + n.why : "") : "",
                Lines = n.lines.Select((l, i) => { bool bad = LiveTest.Failed(l), last = running && i == n.lines.Count - 1; return new Step(LiveTest.Under(l), !bad && !last, bad && !last, last, bad ? RouteColors.Problem : RouteColors.TextOf(p.Shown(route))); }).ToList(), ShowLines = n.lines.Count > 0 && (running || _showDetails),
            });
        }
        // The test waits for its turn (v0.2.5.4): what for, and the button cancels it.
        if (Race.Queued is { } wq && ReferenceEquals(wq.p, p)) { BarsTitle.Text = "NOT STARTED YET"; same = wq.why.Length > 0 ? wq.why : $"Asking {p.Name}…"; }
        if (_testing) TestBtn.Content = Race.Queued != null ? "Cancel" : "Stop";
        SameText.Text = same; SameText.Visibility = same.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
        RouteBars.ItemsSource = bars;
        bool anyLines = bars.Any(x => x.Lines.Count > 0);
        DetailsLink.Visibility = !live && anyLines ? Visibility.Visible : Visibility.Collapsed;
        DetailsLink.Text = _showDetails ? "Hide what happened" : "Show what happened";
        long at = last != null ? Proto.L(last, "at") : sum.Select(x => x.at).DefaultIfEmpty(0).Max();
        LastTestAge.Text = live ? "" : at > 0 ? Ago(at) : "";
        VerdictText.Text = "";
    }

    static string Odd(System.Text.Json.Nodes.JsonObject? last, string route, string key) => (last?["routes"] as System.Text.Json.Nodes.JsonArray)?.OfType<System.Text.Json.Nodes.JsonObject>().FirstOrDefault(o => Proto.S(o, "route") == route)?[key]?.ToString() ?? "";
    /// <summary>What the yellow mark beside a number says, "" when it was steady.</summary>
    static string OddWords(System.Text.Json.Nodes.JsonObject? last, string route, string key) => Copy.Words(Odd(last, route, key));

    /// <summary>Who hosts [route]: this PC its hotspot, the phone its Wi-Fi Direct group; between two PCs the test says.</summary>
    static string HostOf(Peer p, string route, System.Text.Json.Nodes.JsonObject? last) =>
        route == "router" ? "" : p.Plat != "windows" && route != Wfd.Key ? (route == "direct" ? p.Name : Node.MyName)
        : (last?["routes"] as System.Text.Json.Nodes.JsonArray)?.OfType<System.Text.Json.Nodes.JsonObject>().FirstOrDefault(o => Proto.S(o, "route") == route) is { } o ? Proto.S(o, "host") : "";

    static string Ago(long ms)
    {
        var s = (Proto.NowMs() - ms) / 1000;
        return s < 60 ? "just now" : s < 3600 ? $"{s / 60} min ago" : s < 86400 ? $"{s / 3600} h ago" : $"{s / 86400} d ago";
    }

    // ---------------- route picked by hand ----------------
    volatile bool _picking;

    void ShowRouteMode()
    {
        if (_peer is not { } p) return;
        RouteBtn.Content = (p.ManualRoute == null ? "Auto" : p.ManualRoute == Wfd.Key ? Wfd.Label(p) : p.NameOf(p.ManualRoute) + (Visit.IsKept(p) ? " · kept" : "")) + " ▾";
        RouteBtn.IsEnabled = !_picking;
        VisitText.Text = Visit.Status; VisitText.Visibility = Visit.Status.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
    }

    /// <summary>The four routes, and below them (only after a pick by hand) the switch that keeps it for this device (v0.2.4).</summary>
    void OnPickOpened(object? sender, EventArgs e)
    {
        WfdPick.Visibility = WfdPick2.Visibility = Wfd.With(_peer) ? Visibility.Visible : Visibility.Collapsed;
        WfdPick.Content = $"Wi-Fi Direct · {Node.MyName} hosts"; WfdPick2.Content = $"Wi-Fi Direct · {_peer?.Name} hosts";
        CurPick.Content = _peer is { ActiveRoute: { } a } q ? $"Current link ({(a == Wfd.Key ? Wfd.Label(q) : q.NameOf(a))})" : "Current link";
        PhonePick.Visibility = _peer?.Plat == "windows" ? Visibility.Collapsed : Visibility.Visible; }
    void OnRouteMenu(object sender, RoutedEventArgs e)
    {
        if (_peer is not { } p) return;
        var cm = new ContextMenu { PlacementTarget = RouteBtn, Placement = System.Windows.Controls.Primitives.PlacementMode.Bottom };
        var cur = p.ManualRoute ?? "auto"; var card = Hotspot.CardCached; bool pc = p.Plat == "windows";
        void Add(string route, string label, string sub, string? off)
        {
            var sp = new StackPanel();
            sp.Children.Add(new TextBlock { Text = (route == cur ? "✓ " : "") + label, FontWeight = FontWeights.SemiBold });
            sp.Children.Add(new TextBlock { Text = off ?? sub, FontSize = 11, Foreground = (Brush)Application.Current.Resources["TextLo"] });
            var mi = new MenuItem { Header = sp, IsEnabled = off == null };
            mi.Click += (_, _) => PickRoute(p, route);
            cm.Items.Add(mi);
        }
        Add("auto", "Auto", "Finds the fastest way for each file", null);
        Add("router", "Router", "Always the shared Wi-Fi", null);
        if (Wfd.With(p) || cur == Wfd.Key)
            foreach (bool us in new[] { true, false })
            {
                bool here = cur == Wfd.Key && Wfd.Label(p) == $"Wi-Fi Direct · {(us ? Node.MyName : p.Name)} hosts";
                Add(here ? Wfd.Key : us ? "wfd:us" : "wfd:them", $"Wi-Fi Direct · {(us ? Node.MyName : p.Name)} hosts", "Both keep their router and their internet", card != null && cur != Wfd.Key ? card : null);
            }
        if (!pc) Add("direct", "Hotspot · phone hosts", Lan.HasCable() ? "This PC keeps its internet over the cable" : "This PC goes offline while it's on", card != null && cur != "direct" ? card : null);
        Add("hotspot", pc ? "Hotspot" : "Hotspot · PC hosts", "This PC's hotspot; it keeps its internet", card != null && cur != "hotspot" ? card : null);
        if (cur != "auto")
        {
            cm.Items.Add(new Separator());
            bool on = Visit.IsKept(p);
            var row = new DockPanel { MinWidth = 210 };
            var state = new TextBlock { Text = on ? "On" : "Off", FontWeight = FontWeights.Bold, Foreground = (Brush)Application.Current.Resources[on ? "Yellow" : "TextLo"], Margin = new Thickness(16, 0, 0, 0) };
            DockPanel.SetDock(state, Dock.Right); row.Children.Add(state);
            row.Children.Add(new TextBlock { Text = $"Keep for {p.Name}", FontWeight = FontWeights.SemiBold });
            var keep = new MenuItem { Header = row, ToolTip = "Every visit to this chat starts on this route" };
            keep.Click += (_, _) => { Task.Run(() => Visit.Keep(p, on ? null : cur)); };
            cm.Items.Add(keep);
        }
        cm.IsOpen = true;
    }

    void PickRoute(Peer p, string route)
    {
        if ((p.ManualRoute ?? "auto") == route) return;
        if (route.StartsWith("wfd:")) { Wfd.Want(p, route == "wfd:us"); route = Wfd.Key; }
        // (While something runs, the pick waits for its turn, and the line under the name says for what: v0.2.5.4.)
        if (route == "direct" && !Lan.All().Any(a => a.Wired) && VAsk.Show(this, $"{p.Name}'s hotspot", $"This PC has no internet while it's open. It closes when you leave the chat with {p.Name}.", "Use it", "Cancel") != true) return;
        _picking = true; ShowRouteMode();
        Task.Run(() => { try { if (route == "auto" && Visit.Kept(p) != null) Visit.Keep(p, null); RouteSwitch.SetManual(p, route); } finally { _picking = false; Ui.Run(ShowRouteMode); } });
    }

    // ---------------- QR pairing ----------------
    void OnShowQr(object sender, RoutedEventArgs e) => new QrWindow { Owner = this }.Show();

    // ---------------- peers & chat ----------------
    /// <summary>From "Send to": choosing the device was the answer already, so nothing is asked about the chat before it (v0.2.5).</summary>
    void OpenFor(Peer p)
    {
        if (_peer is { } from && !ReferenceEquals(from, p) && Visit.Left(from) is { } line) ToastText("Velox", line);
        _leaving = true; try { PeerList.SelectedItem = Node.Peers.FirstOrDefault(x => ReferenceEquals(x, p)); } finally { _leaving = false; }
    }

    void OnPeerSelected(object sender, SelectionChangedEventArgs e)
    {
        var next = PeerList.SelectedItem as Peer;
        // Leaving a chat (v0.2.4): with a fast link of this PC's open it's asked first; else it just happens.
        if (_peer is { } from && !ReferenceEquals(from, next) && !_leaving)
        {
            if (Visit.Asks(from))
            {
                _leaving = true; PeerList.SelectedItem = from; _leaving = false;
                Dispatcher.BeginInvoke(() =>
                {
                    var a = VAsk.Show(this, $"Leave {from.Name}?", Visit.Question(from), "Send another file", "Disconnect", still: () => Visit.Asks(from));
                    if (a == true) { OnPickFiles(this, new RoutedEventArgs()); return; }
                    if (a != false) return;
                    Visit.Left(from);
                    _leaving = true; PeerList.SelectedItem = next; _leaving = false;
                });
                return;
            }
            if (Visit.Left(from) is { } line) ToastText("Velox", line);
        }
        else if (_leaving && ReferenceEquals(_peer, next)) return;
        _peer = next;
        if (_peer != null) Visit.Entered(_peer);
        if (_peer == null) { Visit.OpenId = ""; ChatPanel.Visibility = Visibility.Collapsed; EmptyText.Visibility = Visibility.Visible; RefreshBars(); return; }
        ChatPanel.Visibility = Visibility.Visible; EmptyText.Visibility = Visibility.Collapsed;
        PeerName.Text = _peer.Name;
        PeerStatus.Text = _peer.StatusText; PeerStatus.ToolTip = _peer.Ip;
        EventList.ItemsSource = _peer.Events;
        ShowRouteMode();
        RefreshBars();
        Race.TdlsOpen(_peer);
        ScrollToEnd();
        ClearOpenChat();
        ShowBars();
        _peer.Events.CollectionChanged -= OnEventsChanged;
        _peer.Events.CollectionChanged += OnEventsChanged;
    }

    bool _leaving;
    /// <summary>A click on the logo: home, no chat open.</summary>
    void OnHome(object sender, MouseButtonEventArgs e) => PeerList.SelectedItem = null;

    void OnEventsChanged(object? s, System.Collections.Specialized.NotifyCollectionChangedEventArgs e) => Dispatcher.BeginInvoke(ScrollToEnd, DispatcherPriority.Background);

    void ScrollToEnd()
    {
        if (EventList.Items.Count > 0) EventList.ScrollIntoView(EventList.Items[EventList.Items.Count - 1]);
    }

    void SendPaths(IEnumerable<string> paths)
    {
        var p = _peer;
        if (p == null) { VAsk.Tell(this, "Pick a device first", "It's in the list on the left."); return; }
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
        Picking(() => { if (d.ShowDialog(this) == true) SendPaths(d.FileNames); });
    }

    void OnPickFolder(object sender, RoutedEventArgs e)
    {
        var d = new OpenFolderDialog { Multiselect = true, Title = "Send folders" };
        Picking(() => { if (d.ShowDialog(this) == true) SendPaths(d.FolderNames); });
    }

    /// <summary>While the picker is open the link's 5 idle minutes stand still, on both devices.</summary>
    void Picking(Action a) { var p = _peer; if (p != null) RouteSwitch.Pick(p, true, tell: true); try { a(); } finally { if (p != null) RouteSwitch.Pick(p, false, tell: true); } }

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
    /// <summary>Enter sends, Shift+Enter makes a new line; Ctrl+V of files or a picture sends them (v0.2.4).</summary>
    void OnMessageKey(object sender, KeyEventArgs e)
    {
        if (e.Key == Key.Enter && (Keyboard.Modifiers & ModifierKeys.Shift) == 0) { SendMessage(); e.Handled = true; }
        else if (e.Key == Key.V && Keyboard.Modifiers == ModifierKeys.Control && PasteFiles()) e.Handled = true;
    }

    bool PasteFiles()
    {
        try
        {
            if (_peer is not { } p) return false;
            if (Clipboard.ContainsFileDropList())
            {
                var l = Clipboard.GetFileDropList().Cast<string>().Where(x => File.Exists(x) || Directory.Exists(x)).ToList(); if (l.Count == 0) return false;
                if (VAsk.Show(this, $"Send {(l.Count == 1 ? Path.GetFileName(l[0]) : l.Count + " files")} to {p.Name}?", "They're the ones you copied.", "Send", "Cancel") == true) SendPaths(l);
                return true;
            }
            if (!Clipboard.ContainsText() && Clipboard.ContainsImage() && Clipboard.GetImage() is { } img)
            {
                if (VAsk.Show(this, $"Send the picture to {p.Name}?", $"The one you copied, {img.PixelWidth} × {img.PixelHeight}.", "Send", "Cancel") != true) return true;
                var dir = Path.Combine(Files.ReceiveRoot, "Pasted"); Directory.CreateDirectory(dir);
                var f = Path.Combine(dir, $"Picture {DateTime.Now:yyyy-MM-dd HH-mm-ss}.png");
                using (var s = File.Create(f)) { var enc = new System.Windows.Media.Imaging.PngBitmapEncoder(); enc.Frames.Add(System.Windows.Media.Imaging.BitmapFrame.Create(img)); enc.Save(s); }
                SendPaths(new[] { f }); return true;
            }
        }
        catch (Exception x) { Dbg.Log("clip", "paste: " + x.Message); }
        return false;
    }

    /// <summary>
    /// The phone has to join this PC's hotspot: everything in this window is blurred and one message stands there, the same as
    /// on the phone (v0.2.4). It goes with the first sign that the phone is there, with Skip, and with Esc.
    /// </summary>
    void CoverJoin(bool on, string? who)
    {
        JoinCover.Visibility = on ? Visibility.Visible : Visibility.Collapsed;
        foreach (UIElement c in RootGrid.Children) if (!ReferenceEquals(c, JoinCover) && !ReferenceEquals(c, WallImage)) c.Effect = on ? new System.Windows.Media.Effects.BlurEffect { Radius = 14 } : null;
        if (!on) return;
        var ssid = Velox.Core.JoinWait.Ssid ?? "";
        JoinWho.Text = $"On {who ?? "the phone"}, open Wi-Fi settings and connect to this hotspot";
        JoinSsid.Text = ssid;
        var (s, pass) = Hotspot.Credentials(); bool mine = s == ssid;
        JoinPass.Text = mine ? pass : ""; JoinPassBox.Visibility = mine && pass.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
        JoinCancel.Content = Race.Running ? "Skip hotspot" : "Cancel";
    }
    protected override void OnPreviewKeyDown(KeyEventArgs e)
    {
        if (e.Key == Key.Escape && JoinCover.Visibility == Visibility.Visible) { e.Handled = true; Task.Run(Velox.Core.JoinWait.Skip); }
        base.OnPreviewKeyDown(e);
    }

    // ---- a long message opens and closes with one click anywhere on it; dragging still selects (v0.2.4)
    Point _msgDown; long _msgDownAt;
    void OnMsgDown(object sender, MouseButtonEventArgs e) { _msgDown = e.GetPosition(this); _msgDownAt = Proto.NowMs(); }
    void OnMsgUp(object sender, MouseButtonEventArgs e)
    {
        if (sender is not TextBox { DataContext: TextItem { IsLong: true } t } box || box.SelectionLength > 0 || (e.GetPosition(this) - _msgDown).Length > 5 || Proto.NowMs() - _msgDownAt > 500) return;
        t.Expanded = !t.Expanded;
        // Closed again: the chat stays at that message, not somewhere far below.
        if (!t.Expanded) Dispatcher.BeginInvoke(() => EventList.ScrollIntoView(t), System.Windows.Threading.DispatcherPriority.Background);
    }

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
            else VAsk.Tell(this, "Not there any more", "This file was moved or deleted.");
        }
        catch (System.ComponentModel.Win32Exception)
        {
            // No app is set for this type: show Windows' "Open with" picker.
            if (target != null) Process.Start(new ProcessStartInfo("rundll32.exe", $"shell32.dll,OpenAs_RunDLL {target}") { UseShellExecute = true });
        }
        catch (Exception ex) { VAsk.Tell(this, "That didn't work", ex.Message); }
    }

    void OnShowItem(object sender, RoutedEventArgs e)
    {
        var it = ItemOf(sender); if (it == null) return;
        var f = it.Paths.FirstOrDefault(File.Exists);
        if (f != null) Process.Start(new ProcessStartInfo("explorer.exe", $"/select,\"{f}\"") { UseShellExecute = true });
        else if (it.Folder.Length > 0 && Directory.Exists(it.Folder)) Process.Start(new ProcessStartInfo("explorer.exe", $"\"{it.Folder}\"") { UseShellExecute = true });
        else VAsk.Tell(this, "Not there any more", "These files were moved or deleted.");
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
            var col = bad ? Color.FromRgb(0xFF, 0x8F, 0x80) : RouteColors.TextOf(LiveTest.RouteOf(l.Text)).Color;
            var txt = new TextBox { Text = l.Text, IsReadOnly = true, BorderThickness = new Thickness(0), Background = Brushes.Transparent,
                Foreground = new SolidColorBrush(col), FontSize = 12.5, TextWrapping = TextWrapping.Wrap };
            row.Children.Add(txt);
            list.Children.Add(row);
        }
        var panel = new StackPanel();
        var top = new DockPanel(); var x = new Button { Style = (Style)Application.Current.Resources["Btn"], Content = "✕", Padding = new Thickness(11, 4, 11, 4), ToolTip = "Close (Esc)" }; DockPanel.SetDock(x, Dock.Right); top.Children.Add(x);
        top.Children.Add(new TextBlock { Text = "What happened", Foreground = Brushes.White, FontSize = 16, FontWeight = FontWeights.Bold, VerticalAlignment = VerticalAlignment.Center }); panel.Children.Add(top);
        panel.Children.Add(new TextBlock { Text = "Select text to copy it", Foreground = new SolidColorBrush(Color.FromRgb(0xA3, 0xA2, 0xAA)), FontSize = 11 });
        panel.Children.Add(Touch.Pan(new ScrollViewer { Content = list, MaxHeight = 420, VerticalScrollBarVisibility = ScrollBarVisibility.Auto }));
        var pop = new System.Windows.Controls.Primitives.Popup
        {
            StaysOpen = true, AllowsTransparency = true, Placement = System.Windows.Controls.Primitives.PlacementMode.Center, PlacementTarget = this,
            Child = new Border { Width = 560, Padding = new Thickness(18), CornerRadius = new CornerRadius(18), Background = new SolidColorBrush(Color.FromArgb(0xE6, 0x10, 0x0A, 0x08)),
                BorderBrush = new SolidColorBrush(Color.FromArgb(0x24, 0xFF, 0xFF, 0xFF)), BorderThickness = new Thickness(1), Child = panel }
        };
        // Closed by the window itself (v0.2.5.8): the pop-up's own way hung on the mouse, lost it at once, and then nothing closed it any more.
        _steps?.Invoke();
        void Close() { _steps = null; pop.IsOpen = false; PreviewMouseDown -= Out; PreviewKeyDown -= Key; Deactivated -= Gone; LocationChanged -= Gone; SizeChanged -= Sized; StateChanged -= Gone; }
        void Out(object s, System.Windows.Input.MouseButtonEventArgs a) { if (a.OriginalSource is DependencyObject d && IsIn(d, pop.Child)) return; Close(); }
        void Key(object s, System.Windows.Input.KeyEventArgs a) { if (a.Key == System.Windows.Input.Key.Escape) { a.Handled = true; Close(); } }
        void Gone(object? s, EventArgs a) => Close();
        void Sized(object s, SizeChangedEventArgs a) => Close();
        x.Click += (_, _) => Close(); pop.Child.PreviewKeyDown += Key; _steps = Close;
        Dispatcher.BeginInvoke(() => { if (_steps == null) return; PreviewMouseDown += Out; PreviewKeyDown += Key; Deactivated += Gone; LocationChanged += Gone; SizeChanged += Sized; StateChanged += Gone; pop.IsOpen = true; }, System.Windows.Threading.DispatcherPriority.Input);
    }
    Action? _steps;
    static bool IsIn(DependencyObject? d, DependencyObject top) { while (d != null) { if (ReferenceEquals(d, top)) return true; d = d is Visual or System.Windows.Media.Media3D.Visual3D ? VisualTreeHelper.GetParent(d) ?? LogicalTreeHelper.GetParent(d) : LogicalTreeHelper.GetParent(d); } return false; }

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
        CopyText(text);
    }

    /// <summary>
    /// Every copy in Velox (v0.2.3): tried for up to a second (another program can hold the clipboard), read back, and
    /// with Windows line ends, so several commands from a phone don't paste as one line. Says "Copied" only when it's true.
    /// </summary>
    public static bool Clip(string text)
    {
        text = text.Replace("\r\n", "\n").Replace("\n", "\r\n");
        for (var until = Proto.NowMs() + 1000; Proto.NowMs() < until; Thread.Sleep(60))
            try { Clipboard.SetDataObject(text, true); if (Clipboard.GetText().Length == text.Length) return true; } catch { }
        Dbg.Log("pc", "couldn't copy: another program holds the clipboard");
        return false;
    }
    void CopyText(string text) { if (Clip(text)) ShowCopied(); else ShowCopied("Couldn't copy: another program is using the clipboard. Try again"); }

    // ---------------- taking part of a message ----------------
    /// <summary>Ctrl+C or Copy on a part of a message: the same helper, with Windows line ends.</summary>
    void OnMsgCopying(object sender, DataObjectCopyingEventArgs e)
    {
        if (sender is not TextBox t || t.SelectionLength == 0) return;
        e.CancelCommand();
        CopyText(t.SelectedText);
    }

    /// <summary>Right-click, or a long press with a finger, on a word: just that word (unless it's inside what's selected).</summary>
    void OnMsgRight(object sender, MouseButtonEventArgs e)
    {
        if (sender is not TextBox t) return;
        int i = t.GetCharacterIndexFromPoint(e.GetPosition(t), false);
        if (i < 0 || i >= t.Text.Length || char.IsWhiteSpace(t.Text[i])) { t.Select(0, 0); t.Tag = "whole"; return; }
        t.Tag = "word";
        if (t.SelectionLength > 0 && i >= t.SelectionStart && i <= t.SelectionStart + t.SelectionLength) { e.Handled = true; return; }
        int a = i, b = i;
        while (a > 0 && !char.IsWhiteSpace(t.Text[a - 1])) a--;
        while (b < t.Text.Length && !char.IsWhiteSpace(t.Text[b])) b++;
        t.Focus(); t.Select(a, b - a);
        e.Handled = true;
    }

    void OnMsgMenuOpening(object sender, ContextMenuEventArgs e)
    {
        if (sender is not TextBox t || t.DataContext is not TextItem item) return;
        e.Handled = true;
        if (t.SelectionLength == 0) { OnItemMenu(t, e); return; }
        var cm = new ContextMenu { PlacementTarget = t, Placement = System.Windows.Controls.Primitives.PlacementMode.MousePoint, VerticalOffset = 14 };
        var one = new MenuItem { Header = "Copy" }; one.Click += (_, _) => CopyText(t.SelectedText);
        var all = new MenuItem { Header = "Copy all" }; all.Click += (_, _) => CopyText(item.Text);
        cm.Items.Add(one); cm.Items.Add(all); cm.IsOpen = true;
        ShowHandles(t);
    }

    /// <summary>An empty place in the bubble: the menu for the whole message.</summary>
    void OnBubbleRight(object sender, MouseButtonEventArgs e)
    {
        // On the words themselves the text box decides (OnMsgMenuOpening).
        for (var d = e.OriginalSource as DependencyObject; d != null && !ReferenceEquals(d, sender); d = d is Visual ? VisualTreeHelper.GetParent(d) : LogicalTreeHelper.GetParent(d)) if (d is TextBox) return;
        if (sender is FrameworkElement { DataContext: TextItem } fe) { OnItemMenu(fe, e); e.Handled = true; }
    }

    /// <summary>What's selected stays until you go somewhere else (the menu and the handles don't count).</summary>
    void OnMsgLeft(object sender, KeyboardFocusChangedEventArgs e)
    {
        if (sender is not TextBox t || e.NewFocus is MenuItem || e.NewFocus is ContextMenu) return;
        t.Select(0, 0); if (ReferenceEquals(t, _hBox)) HideHandles();
    }

    /// <summary>Two ember handles to pull with a finger: WPF has none of its own.</summary>
    System.Windows.Controls.Primitives.Popup? _hA, _hB; TextBox? _hBox;
    void ShowHandles(TextBox t)
    {
        HideHandles();
        if (!Tablet.TabletDevices.Cast<TabletDevice>().Any(d => d.Type == TabletDeviceType.Touch)) return;
        _hBox = t;
        System.Windows.Controls.Primitives.Popup Make(bool start)
        {
            var th = new System.Windows.Controls.Primitives.Thumb { Width = 30, Height = 34, Cursor = Cursors.SizeWE };
            var f = new FrameworkElementFactory(typeof(Border)); f.SetValue(Border.BackgroundProperty, Brushes.Transparent);
            var dot = new FrameworkElementFactory(typeof(System.Windows.Shapes.Ellipse)); dot.SetValue(WidthProperty, 18.0); dot.SetValue(HeightProperty, 18.0); dot.SetValue(VerticalAlignmentProperty, VerticalAlignment.Top);
            dot.SetValue(System.Windows.Shapes.Shape.FillProperty, new SolidColorBrush(Color.FromRgb(0xFF, 0x5A, 0x2E))); f.AppendChild(dot);
            th.Template = new ControlTemplate(typeof(System.Windows.Controls.Primitives.Thumb)) { VisualTree = f };
            th.DragDelta += (_, _) =>
            {
                var pt = Mouse.GetPosition(t); pt.Y -= 14;
                int i = t.GetCharacterIndexFromPoint(pt, true); if (i < 0) return;
                int a = t.SelectionStart, b = a + t.SelectionLength;
                if (start) a = Math.Min(i, b - 1); else b = Math.Max(i + 1, a + 1);
                t.Select(Math.Max(0, a), Math.Min(t.Text.Length, b) - Math.Max(0, a)); PlaceHandles();
            };
            return new System.Windows.Controls.Primitives.Popup { PlacementTarget = t, Placement = System.Windows.Controls.Primitives.PlacementMode.Relative, AllowsTransparency = true, StaysOpen = true, Child = th };
        }
        _hA = Make(true); _hB = Make(false); PlaceHandles(); _hA.IsOpen = _hB.IsOpen = true;
    }
    void PlaceHandles()
    {
        if (_hBox is not { } t || _hA == null || _hB == null) return;
        var a = t.GetRectFromCharacterIndex(t.SelectionStart); var b = t.GetRectFromCharacterIndex(t.SelectionStart + t.SelectionLength);
        _hA.HorizontalOffset = a.X - 15; _hA.VerticalOffset = a.Bottom; _hB.HorizontalOffset = b.X - 15; _hB.VerticalOffset = b.Bottom;
    }
    void HideHandles() { if (_hA != null) _hA.IsOpen = false; if (_hB != null) _hB.IsOpen = false; _hA = _hB = null; _hBox = null; }
    void OnMsgSelection(object sender, RoutedEventArgs e) { if (ReferenceEquals(sender, _hBox) && _hBox!.SelectionLength == 0) HideHandles(); }

    /// <summary>A small "Copied" tick that fades by itself.</summary>
    void ShowCopied(string text = "Copied ✓")
    {
        var tip = new ToolTip { Content = text, Placement = System.Windows.Controls.Primitives.PlacementMode.Mouse, IsOpen = true };
        var t = new System.Windows.Threading.DispatcherTimer { Interval = TimeSpan.FromMilliseconds(text.Length > 12 ? 2600 : 900) };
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
            if (VAsk.Show(this, $"{(it.Mine ? "Stop sending" : "Stop receiving")} {it.Title}?", $"{Fmt.Size(it.Shown)} of {Fmt.Size(it.Total)} done. The half-received file is deleted.", "Go on", "Stop") != false) return;
        }
        if (!it.Finished) Task.Run(() => Sender.UserCancel(p, it));
        else if (!it.Ok) Resume.Discard(it.Xfer);
        p.Remove(it);
    }

    void OnRetryItem(object sender, RoutedEventArgs e) { if (ItemOf(sender) is { } it) it.WantRetry = true; }

    /// <summary>Right-click a device → Remove device…: its chat, records and results go (it can come back as new).</summary>
    void OnRemoveDevice(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is Peer p) ForgetDevice(p);
    }

    void ForgetDevice(Peer p)
    {
        if (Trust.Blocked(p)) { if (VAsk.Show(this, $"Unblock {p.Name}?", "It may ask to connect again.", "Unblock", "Leave it blocked") == true) Trust.Unblock(p); return; }
        if (!Trust.Something(p)) return;
        // It may still know the password of this PC's hotspot: that one is Windows' own.
        if (VAsk.Show(this, $"Forget {p.Name}?", "Its chat, transfer records and speed results on this PC are deleted, and it has to ask again before it can connect. " +
                "It may still know this PC's hotspot password: Windows changes that one under Settings, Network & internet, Mobile hotspot.", "Keep it", "Forget this device") != false) return;
        if (ReferenceEquals(_peer, p)) { _peer = null; }
        Trust.Forget(p);
    }

    void OnRemoveText(object sender, RoutedEventArgs e) => OnDeleteText(sender, e);

    /// <summary>Deletes a message (your own on both devices).</summary>
    void OnDeleteText(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is TextItem t && _peer is { } p) Node.DeleteText(p, t);
    }

    void OnCopyAll(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is TextItem t) CopyText(t.Text);
    }

    void OnToggleMore(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is TextItem t) { t.Expanded = !t.Expanded; if (!t.Expanded) Dispatcher.BeginInvoke(() => EventList.ScrollIntoView(t), System.Windows.Threading.DispatcherPriority.Background); }
    }

    void OnResumeYes(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is ResumeItem r && _peer is { } p) Task.Run(() => Resume.Answer(p, r, true));
    }

    /// <summary>An answer to the question on a file's card (v0.2.4).</summary>
    void OnOfferPick(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is not CardOffer.Choice c || _peer is not { } p) return;
        // The card is the nearest transfer up the tree.
        DependencyObject? d = sender as DependencyObject;
        while (d != null && (d as FrameworkElement)?.DataContext is not TransferItem) d = System.Windows.Media.VisualTreeHelper.GetParent(d);
        if ((d as FrameworkElement)?.DataContext is TransferItem t) Task.Run(() => CardAsk.Tap(p, t, c.Key));
    }

    /// <summary>The button on a transfer's line about its link: Skip, Back to router, or Try … again.</summary>
    void OnMoveAct(object sender, RoutedEventArgs e)
    {
        if ((sender as FrameworkElement)?.DataContext is TransferItem t && _peer is { } p) Task.Run(() => { try { Mover.Act(p, t); } catch (Exception x) { Dbg.Log("mover", x.ToString()); } });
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
        // A test's card has its logs right there (v0.2.3): "this test" is the test on the card, also an old one.
        if (item is ResultItem test)
        {
            void Add(string h, Action a) { var mi = new MenuItem { Header = h }; mi.Click += (_, _) => a(); cm.Items.Add(mi); }
            Add("Both logs: this test", () => TestLogs(p, test));
            cm.Items.Add(new Separator());
        }
        var copy = new MenuItem { Header = item is TextItem ? "Copy all" : item is ResultItem ? "Copy result" : "Copy" };
        copy.Click += (_, _) =>
        {
            string text = item switch
            {
                TextItem m => m.Text,
                ResultItem r => string.Join("\n", new[] { r.Title }.Concat(r.Lines).Concat(new[] { "", "Full log:" }).Concat(r.Log)),
                TransferItem x => string.Join("\n", new[] { x.Title, x.Summary, x.DetailText, x.RouteText }.Concat(x.Paths.Take(50)).Where(s => !string.IsNullOrEmpty(s))),
                InfoItem i => i.Text,
                _ => ""
            };
            if (text.Length == 0) return;
            CopyText(text);
        };
        var del = new MenuItem { Header = item is TextItem ? "Delete (this PC)" : "Delete" };
        del.Click += (_, _) =>
        {
            if (item is TransferItem t && !t.Finished) { OnRemoveItem(sender, e); return; }
            // A file this PC received can also be deleted from the disk.
            if (item is TransferItem got && got.Finished && got.Ok && !got.Mine && got.Paths.Any(File.Exists))
            {
                var q = VAsk.Show(this, $"Delete {got.Title}?", $"Remove it from this chat only, or also delete the {(got.Files == 1 ? "file" : $"{got.Files} files")} from this PC?", "From this chat only", $"Also delete the {(got.Files == 1 ? "file" : "files")}");
                if (q == null) return;
                if (q == false)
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
            if (item is TextItem txt) { Node.DeleteText(p, txt); return; }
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
            if (App.Quitting || _tray == null || Settings.Get("close_button", "tray") != "tray")
            {
                if (!App.Quitting && Volatile.Read(ref Node.ActiveBulk) > 0) { e.Cancel = true; Dispatcher.BeginInvoke(AskQuit); return; }
                App.Quitting = true; return;
            }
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

    /// <summary>Quit, but not in the middle of a file without asking.</summary>
    public void AskQuit()
    {
        var run = Node.Peers.SelectMany(p => p.Events.OfType<TransferItem>()).Where(x => !x.Finished && !x.Paused && x.StartMs > 0).ToList();
        if (run.Count == 0) { App.Quit(); return; }
        var w = new Window { Title = "Quit Velox", Width = 420, SizeToContent = SizeToContent.Height, ResizeMode = ResizeMode.NoResize, WindowStartupLocation = WindowStartupLocation.CenterScreen, Topmost = true, Background = (Brush)Application.Current.Resources["Bg"], Foreground = (Brush)Application.Current.Resources["TextHi"] };
        var sp = new StackPanel { Margin = new Thickness(20) };
        sp.Children.Add(new TextBlock { Text = "A transfer is running", FontSize = 17, FontWeight = FontWeights.Bold });
        sp.Children.Add(new TextBlock { Text = $"{run[0].Title} is at {(int)run[0].Percent} %. If you quit now, it can be continued later.", TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 8, 0, 16), Foreground = (Brush)Application.Current.Resources["TextLo"] });
        var row = new WrapPanel();
        var fin = new Button { Content = "Finish, then quit", Style = (Style)Application.Current.Resources["YellowBtn"] }; var now = new Button { Content = "Quit now", Style = (Style)Application.Current.Resources["Btn"], Margin = new Thickness(8, 0, 0, 0) };
        fin.Click += (_, _) => { w.Close(); Hide(); Task.Run(() => { while (run.Any(x => !x.Finished) || Volatile.Read(ref Node.ActiveBulk) > 0) Thread.Sleep(1000); Thread.Sleep(1500); Ui.Run(App.Quit); }); };
        now.Click += (_, _) => { w.Close(); App.Quit(); };
        row.Children.Add(fin); row.Children.Add(now); sp.Children.Add(row); w.Content = sp;
        w.SourceInitialized += (_, _) => DarkFrameOf(w);
        System.Media.SystemSounds.Asterisk.Play();
        w.Show(); w.Activate();
    }

    void TrayMenu()
    {
        var cm = new ContextMenu { Placement = System.Windows.Controls.Primitives.PlacementMode.MousePoint };
        var open = new MenuItem { Header = "Open Velox" }; open.Click += (_, _) => BringUp();
        var quit = new MenuItem { Header = "Quit" }; quit.Click += (_, _) => AskQuit();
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
        Velox.Core.Logs.UpdateNow(Node.Say);
        ShowUpdate();
    }
    void OnUpdateCancel(object sender, RoutedEventArgs e) => Velox.Core.Logs.CancelUpdate();

    // Old downloads: offered once per version, and only files Velox downloaded itself.
    List<string> _old = new();
    void ShowOld()
    {
        if (Settings.Get("old_asked") == Proto.Version) return;
        _old = Velox.Core.Logs.OldDownloads();
        if (_old.Count == 0) return;
        long size = _old.Sum(f => { try { return new FileInfo(f).Length; } catch { return 0L; } });
        OldText.Text = $"{_old.Count} older Velox file{(_old.Count == 1 ? "" : "s")} in Downloads\\Velox ({Fmt.Size(size)}). This one ({Proto.Version}) doesn't need {(_old.Count == 1 ? "it" : "them")}.";
        OldBar.Visibility = Visibility.Visible;
    }
    void OnOldDelete(object sender, RoutedEventArgs e)
    {
        int n = 0; foreach (var f in _old) try { File.Delete(f); n++; } catch (Exception x) { Dbg.Log("update", $"{Path.GetFileName(f)}: {x.Message}"); }
        Dbg.Log("update", $"deleted {n} of {_old.Count} old Velox downloads"); OnOldKeep(sender, e);
    }
    void OnOldKeep(object sender, RoutedEventArgs e) { Settings.Set("old_asked", Proto.Version); OldBar.Visibility = Visibility.Collapsed; }
    /// <summary>The log, one click away in every chat (v0.2.5.5): both devices, the last hour. The rest is in the menu above.</summary>
    void OnLogs(object sender, RoutedEventArgs e)
    {
        if (_peer is not { } p) return;
        ShowCopied("Collecting both logs…");
        Task.Run(() => { var f = Velox.Core.Logs.Collect("hour2", p, out var text); Ui.Run(() => LogsReady(text, f, "")); });
    }
    /// <summary>The yellow mark: a click shows its words, for who doesn't hover.</summary>
    void OnOdd(object sender, System.Windows.Input.MouseButtonEventArgs e) { if (sender is FrameworkElement { ToolTip: string s }) { e.Handled = true; ShowCopied(s); } }
    void OnUpdatePage(object sender, RoutedEventArgs e) => Velox.Core.Logs.OpenReleases();
    void OnUpdateLater(object sender, RoutedEventArgs e) { _laterFor = Velox.Core.Logs.Newer ?? ""; ShowUpdate(); }

    // ---------------- speed test ----------------
    void OpenSpeed() { }

    void SetTesting(bool on)
    {
        _testing = on;
        if (on) _testStarted = Proto.NowMs();
        // While a test runs the button stops it (every test ends within 90 s anyway).
        TestBtn.Content = on ? "Stop" : "Test";
        TestBtn.IsEnabled = true;
    }

    // ---------------- results card, link bar, versions, logs ----------------

    void OnResultToggle(object sender, MouseButtonEventArgs e) { if ((sender as FrameworkElement)?.DataContext is ResultItem r) { r.Toggle(); e.Handled = true; } }
    void OnResultShrink(object sender, RoutedEventArgs e) { if ((sender as FrameworkElement)?.DataContext is ResultItem r) r.Toggle(); }

    /// <summary>"Compare with the last test": open on one card, open on all of them, also after a restart.</summary>
    void OnCompare(object sender, MouseButtonEventArgs e)
    {
        Settings.SetBool("cmp_open", !ResultItem.Compare); e.Handled = true;
        foreach (var p in Node.Peers) foreach (var r in p.Events.OfType<ResultItem>()) r.RaiseAll();
    }

    /// <summary>The test on this card in both devices' logs, found by its time; the log saved with the card when it's gone there.</summary>
    void TestLogs(Peer p, ResultItem r)
    {
        AddSpeedLine($"Collecting the logs of the test of {r.Time:d MMM HH:mm}…");
        Task.Run(() =>
        {
            var full = Velox.Core.Logs.CollectTest(p, r.Time, out var text);
            bool own = text.Length == 0;
            if (own) text = $"===== {Node.MyName}, saved with the card =====\n{string.Join("\n", new[] { r.Title }.Concat(r.Lines).Append("").Concat(r.Log))}\n";
            Ui.Run(() => LogsReady(text, full, own ? "that test isn't in the logs any more: the one saved with the card was used" : ""));
        });
    }

    void LogsReady(string text, string? file, string note)
    {
        bool ok = Clip(text);
        AddSpeedLine((ok ? file != null ? "Logs saved and copied" : "Both logs copied (couldn't save the file)" : file != null ? "Both logs saved, but not copied: another program is using the clipboard" : "Couldn't save or copy the logs") + (note.Length > 0 ? $" · {note}" : ""));
        ShowCopied(ok ? "Logs copied ✓" : "Couldn't copy the logs. They're saved in Downloads\\Velox");
        _logText = text; _logFile = file; _logMore = Velox.Core.Logs.Brought;
        if (_logMore.Count > 0 && file != null) AddSpeedLine("The Wi-Fi recording of this hour lies beside it; \"Send it…\" sends both.");
        LogButtons.Visibility = Visibility.Visible; ShowLogFile.Visibility = SendLogFile.Visibility = file != null ? Visibility.Visible : Visibility.Collapsed;
        var t = new System.Windows.Threading.DispatcherTimer { Interval = TimeSpan.FromSeconds(60) };
        t.Tick += (_, _) => { t.Stop(); if (ReferenceEquals(_logText, text)) LogButtons.Visibility = Visibility.Collapsed; }; t.Start();
    }
    string _logText = ""; string? _logFile; List<string> _logMore = new();
    /// <summary>A recording ended, by hand or by itself: said, with the button to its file.</summary>
    void OnRecording(string file, bool alone) => Ui.Run(() =>
    {
        AddSpeedLine($"The Wi-Fi recording {(alone ? "ended by itself after 30 minutes" : "is done")}. It comes along when you collect the logs, and stands in the Logs menu.");
        _logText = file; _logFile = file; _logMore = new(); LogButtons.Visibility = ShowLogFile.Visibility = SendLogFile.Visibility = Visibility.Visible;
        ToastText("The Wi-Fi recording is done", "Logs → its time shows the file.");
    });
    void OnCopyAgain(object sender, RoutedEventArgs e) => CopyText(_logText);
    void OnShowLogFile(object sender, RoutedEventArgs e)
    {
        if (_logFile is { } f) try { Process.Start(new ProcessStartInfo("explorer.exe", $"/select,\"{f}\"") { UseShellExecute = true }); } catch { }
    }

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
        if (p.VersionDiffers && Trust.Accepted(p))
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
            LinkBarText.Text = (p.ActiveRoute == "direct" && !wired ? $"This PC is offline while {p.Name}'s hotspot is open. " : $"On {p.NameOf(p.ActiveRoute ?? "direct")}. ") + "It closes when you leave this chat";
            LinkBar.Visibility = Visibility.Visible;
        }
        else LinkBar.Visibility = Visibility.Collapsed;
    }

    void OnBackToRouter(object sender, RoutedEventArgs e)
    {
        var p = _peer; if (p == null) return;
        if (Race.Running) { AddSpeedLine("A speed test is running: go back to the router when it ends."); return; }
        // With a route picked by hand, the router becomes the pick (the menu shows what's really used).
        Task.Run(() => { if (p.ManualRoute != null) RouteSwitch.SetManual(p, "router"); else RouteSwitch.ToRouter(p, () => RouteSwitch.Deactivate(p)); });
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
        Velox.Core.Logs.UpdateNow(m => { if (who != null) who.Add(new InfoItem(m)); else Node.Say(m); });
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
        int pct = Velox.Core.Logs.UpdatePercent; bool loading = pct >= 0;
        UpdateProgress.Visibility = loading ? Visibility.Visible : Visibility.Collapsed; UpdateBarFill.Value = Math.Max(0, pct);
        UpdateBtn.IsEnabled = !loading; UpdateBtn.Content = Velox.Core.Logs.UpdateReady != null ? "Restart now" : Velox.Core.Logs.UpdateFailed ? "Try again" : "Update now";
        UpdatePage.Visibility = Velox.Core.Logs.UpdateFailed && !loading ? Visibility.Visible : Visibility.Collapsed;
        // Once per version, a silent notification too.
        if (Settings.Get("upd_told") != v) { Settings.Set("upd_told", v); ToastText($"Velox {v} is ready to install", "Open Velox to see what's new and update."); }
    }

    /// <summary>The four log entries, the same in the chat's ⋮ and in the speed panel (v0.2.4). No chat open: the last two only.</summary>
    void LogEntries(ContextMenu cm, Peer? p)
    {
        foreach (var (kind, label) in Velox.Core.Logs.Kinds)
        {
            if (p == null && kind is "new" or "all") continue;
            var mi = new MenuItem { Header = label };
            mi.Click += (_, _) =>
            {
                AddSpeedLine($"{label}: collecting…"); ShowCopied("Collecting the logs…");
                Task.Run(() => { var f = Velox.Core.Logs.Collect(kind, p, out var text); Ui.Run(() => LogsReady(text, f, "")); });
            };
            cm.Items.Add(mi);
        }
        var dir = new MenuItem { Header = "Open folder", ToolTip = "Where Velox keeps its logs and recordings on this PC." };
        dir.Click += (_, _) => { try { System.IO.Directory.CreateDirectory(Places.Recordings); Process.Start(new ProcessStartInfo("explorer.exe", $"\"{Places.Folder}\"") { UseShellExecute = true }); } catch { } };
        cm.Items.Add(dir);
        if (!Wlan.HasWifi() && Settings.Get("card_off") != "1") return;
        cm.Items.Add(new Separator());
        foreach (var f in WifiRec.Files().Take(4))
        {
            var one = new MenuItem { Header = $"{(f.Extension == ".zip" ? "Deep recording" : "Recording")} · {f.LastWriteTime:d MMM, HH:mm}", ToolTip = "Shows the file. It comes along by itself when you collect the logs within the hour." };
            one.Click += (_, _) => { try { Process.Start(new ProcessStartInfo("explorer.exe", $"/select,\"{f.FullName}\"") { UseShellExecute = true }); } catch { } };
            cm.Items.Add(one);
        }
        bool deepOn = Deep.On;
        if (WifiRec.On || deepOn)
        {
            var stop = new MenuItem { Header = deepOn ? "Stop the deep recording" : "Stop the Wi-Fi recording" };
            stop.Click += (_, _) => { AddSpeedLine(deepOn ? "Ending the deep recording. Windows needs a few minutes to write it; Velox says when it's done." : "Ending the recording…"); Task.Run(() => { if (deepOn) Deep.End(); else WifiRec.End(); }); };
            cm.Items.Add(stop);
        }
        else
        {
            var rec = new MenuItem { Header = "Record this PC's Wi-Fi", ToolTip = "Once a second, what Windows says about the Wi-Fi card. No network names, nothing about your files. It stays on this PC and ends by itself after 30 minutes." };
            rec.Click += (_, _) => { WifiRec.Begin(); AddSpeedLine("Recording this PC's Wi-Fi. Stop it in the same menu; it ends by itself after 30 minutes."); };
            cm.Items.Add(rec);
            var deep = new MenuItem { Header = "Deep recording…", ToolTip = "The same, and Windows' own Wi-Fi trace and its list of devices and drivers. Windows asks once: tap Yes. Ends by itself after 30 minutes." };
            deep.Click += (_, _) => { AddSpeedLine("Starting the deep recording. Windows asks once: tap Yes."); Task.Run(() => { var w = Deep.Begin(); Ui.Run(() => AddSpeedLine(w.Length > 0 ? w : "The deep recording runs. Stop it in the same menu; it ends by itself after 30 minutes.")); }); };
            cm.Items.Add(deep);
        }
        var card = new MenuItem { Header = "Restart the Wi-Fi card…", ToolTip = "For when Wi-Fi Direct has become very slow, for example after a device was on this PC's hotspot." };
        card.Click += (_, _) => AskCard("Restart the Wi-Fi card?", "");
        cm.Items.Add(card);
    }

    /// <summary>The restart of the card, asked for in the Logs menu or offered because Windows ended Wi-Fi Direct at once. Never by itself.</summary>
    void AskCard(string title, string first)
    {
            if (VAsk.Show(this, title, first + "This PC loses its Wi-Fi for about 20 seconds, then it goes back to your router. Its hotspot closes. Windows asks once: tap Yes.", "Restart it", "Cancel") != true) return;
            AddSpeedLine("Restarting the Wi-Fi card…");
            Task.Run(() => { var s = WifiCard.Restart(q => (bool)Dispatcher.Invoke(() => VAsk.Show(this, "Go on all the same?", q, "Go on", "Leave it") == true)); Ui.Run(() => { AddSpeedLine(s); ShowCopied(s); }); });
    }

    /// <summary>⋮ at the top of a chat (v0.2.4): logs, what was chosen and measured, forgetting the device, and in red the bin.</summary>
    void OnChatMenu(object sender, RoutedEventArgs e)
    {
        if (_peer is not { } p) return;
        Brush R(string k) => (Brush)Application.Current.Resources[k];
        var cm = new ContextMenu { PlacementTarget = ChatMoreBtn, Placement = System.Windows.Controls.Primitives.PlacementMode.Bottom };
        var head = new StackPanel { Orientation = Orientation.Horizontal };
        head.Children.Add(new TextBlock { Text = "\uE70B", FontFamily = new FontFamily("Segoe Fluent Icons, Segoe MDL2 Assets"), FontSize = 14, Foreground = R("Yellow"), VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 8, 0) });
        head.Children.Add(new TextBlock { Text = "Logs", FontWeight = FontWeights.Bold, Foreground = R("Yellow") });
        cm.Items.Add(new MenuItem { Header = head, IsHitTestVisible = false, Focusable = false });
        LogEntries(cm, p);
        cm.Items.Add(new Separator());
        var sp = new StackPanel();
        sp.Children.Add(new TextBlock { Text = "Clear preferences" });
        sp.Children.Add(new TextBlock { Text = $"Your choices and speeds with {p.Name}", FontSize = 11, Foreground = R("TextLo") });
        var prefs = new MenuItem { Header = sp };
        prefs.Click += (_, _) => { if (VAsk.Show(this, $"Clear preferences with {p.Name}?", "The picked and kept route, \"Always\" and the speeds from tests and files are forgotten on both devices. The chat stays.", "Keep them", "Clear preferences") == false) Task.Run(() => { Visit.ClearPrefs(p); Ui.Run(RefreshBars); }); };
        cm.Items.Add(prefs);
        var forget = new MenuItem { Header = "Forget this device" };
        forget.Click += (_, _) => ForgetDevice(p);
        if (Trust.Something(p)) cm.Items.Add(forget);
        cm.Items.Add(new Separator());
        var bin = new StackPanel { Orientation = Orientation.Horizontal };
        bin.Children.Add(new TextBlock { Text = "\uE74D", FontFamily = new FontFamily("Segoe Fluent Icons, Segoe MDL2 Assets"), FontSize = 14, Foreground = R("Red"), VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 8, 0) });
        bin.Children.Add(new TextBlock { Text = "Clear chat", Foreground = R("Red") });
        var clear = new MenuItem { Header = bin };
        clear.Click += (_, _) => { if (VAsk.Show(this, $"Clear chat with {p.Name}?", "Clears it on both devices. Files you received stay where they are, and so do the speeds. This can't be undone.", "Keep it", "Clear chat") == false) Task.Run(() => Node.ClearChat(p, false, fromPeer: false)); };
        cm.Items.Add(clear);
        cm.IsOpen = true;
    }

    void OnSendLogFile(object sender, RoutedEventArgs e)
    {
        if (_logFile is { } f) try { new SendToWindow(_logMore.Prepend(f).ToList(), OpenFor) { Owner = this }.Show(); } catch (Exception x) { Dbg.Log("logs", "send: " + x.Message); }
    }

    string PickedRoute => (RoutePick.SelectedItem as ComboBoxItem)?.Tag as string ?? "all";

    void OnRoutePicked(object sender, SelectionChangedEventArgs e)
    {
        if (RouteNote == null) return;
        RouteNote.Text = PickedRoute switch
        {
            "current" => "Measures whatever connects you now (~10 s). Nothing is set up, so it works while a route is set by hand.",
            "router" => "Goes to the router and measures it.",
            "wfd:us" or "wfd:them" => "Opens Wi-Fi Direct with this host, measures it, and leaves it open.",
            "hotspot" => "Opens this PC's hotspot, measures it, and leaves it open. The PC keeps its internet.",
            "direct" => Wlan.HasWifi() ? (Lan.All().Any(a => a.Wired) ? "Opens the phone's hotspot, measures it, and leaves it open. This PC keeps its internet over the cable." : "Opens the phone's hotspot, measures it, and leaves it open. This PC is offline until you pick another route.") : "Not available: this PC has no Wi-Fi adapter.",
            _ => "Tests every route. Takes a few minutes."
        };
    }

    void OnMore(object sender, RoutedEventArgs e) { var cm = new ContextMenu { PlacementTarget = MoreBtn, Placement = System.Windows.Controls.Primitives.PlacementMode.Bottom }; LogEntries(cm, _peer); cm.IsOpen = true; }


    void StartTest(Peer p, string route) { if (route == "all") OnTest(this, new RoutedEventArgs()); }

    void OnTest(object sender, RoutedEventArgs e)
    {
        if (_testing) { AddSpeedLine("Stopping…"); Task.Run(() => Race.Stop(_peer)); return; }
        var p = _peer; if (p == null) return;
        var route = PickedRoute;
        if (p.Plat != "android" && p.Plat != "windows" && route != "current") return;
        if (route.StartsWith("wfd:")) { if (Wfd.With(p)) Wfd.Want(p, route == "wfd:us"); route = Wfd.Key; }
        if (route == Wfd.Key && !Wfd.With(p)) { AddSpeedLine($"Wi-Fi Direct is off here or on {p.Name}, or {p.Name} needs the update."); return; }
        if (route == "direct" && !Wlan.HasWifi()) { AddSpeedLine("This PC has no Wi-Fi adapter, so it can't join a phone's hotspot."); return; }
        // A PC without a cable is offline on Wi-Fi Direct: said before the test, not in the middle of it.
        if (p.Plat == "android" && route is "all" or "direct" && Wlan.HasWifi() && !Lan.HasCable()
            && VAsk.Show(this, "Test now?", $"{Node.MyName} has no internet while it's on {p.Name}'s hotspot{(route == "all" ? ", about a minute. Then it goes back to your Wi-Fi" : ". It stays there until you pick another route")}.", "Test", "Cancel") != true) return;
        OpenSpeed(); _speed.Clear(); SetTesting(true);
        AddSpeedLine(route == "all" ? $"Testing every route with {p.Name}, measured fresh. This can take a few minutes; the PC may briefly switch Wi-Fi networks and reconnects by itself."
                                    : $"Testing {(route == "current" ? "the current link" : p.NameOf(route))} with {p.Name} (this can take a few minutes)…");
        if (route == "current") AddSpeedLine("Current link: measuring what connects you now…");
        var only = route == "all" ? null : new List<string> { route };
        Task.Run(() =>
        {
            try { Race.Run(p, only, deep: route != "all"); } finally { Ui.Run(() => SetTesting(false)); }
        });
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
                var name = (Race.LastPeer?.NameOf(route) ?? Proto.RouteLabel(route)) + (route == winner && !Proto.B(r, "same") ? "  ·  FASTEST" : "");
                string a = Proto.S(r, "a").Length > 0 ? Proto.S(r, "a") : Node.MyName, b = Proto.S(r, "b").Length > 0 ? Proto.S(r, "b") : (Race.LastPeer?.Name ?? "the other device");
                AddSpeedLine(Proto.B(o, "ok")
                    ? $"{name}: {a} → {b} {Fmt.MB(Proto.D(o, "up"))} · {b} → {a} {Fmt.MB(Proto.D(o, "down"))}{(Proto.D(o, "rtt", -1) > 0 ? $" · {Proto.D(o, "rtt"):0.0} ms" : "")}{(Proto.S(o, "note") != "" ? " · " + Proto.S(o, "note") : "")}"
                    : $"{name}: {Outcome.Words(o)}");
            }
        if (winner == "") AddSpeedLine("No working route found."); else if (Proto.S(r, "verdict").Length == 0) AddSpeedLine($"Fastest: {Race.LastPeer?.NameOf(winner) ?? Proto.RouteLabel(winner)}");
        if (Proto.S(r, "verdict").Length > 0) AddSpeedLine(Proto.S(r, "verdict"));
        if (Proto.L(r, "secs") > 0) { var sec = Proto.L(r, "secs"); AddSpeedLine(sec < 60 ? $"Took {sec} s" : $"Took {sec / 60} min {sec % 60} s"); }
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

        sp.Children.Add(Label("\"Send with Velox\" in the right-click menu"));
        var sm = Toggle(new[] { ("On", true), ("Off", false) }, "send_menu", true);
        foreach (Button b in sm.Children) b.Click += (_, _) => Task.Run(() => { if (SendMenu.Enabled) SendMenu.Write(); else SendMenu.Remove(any: true); });
        sp.Children.Add(sm);
        sp.Children.Add(new TextBlock { Text = "There while Velox runs. On Windows 11 it's under \"Show more options\".", TextWrapping = TextWrapping.Wrap, FontSize = 12, Foreground = (System.Windows.Media.Brush)Application.Current.Resources["TextLo"] });

        sp.Children.Add(Label("Wi-Fi Direct with a PC (being tested)"));
        var wd = Toggle(new[] { ("On", true), ("Off", false) }, "wfd_on", true);
        foreach (Button b in wd.Children) b.Click += (_, _) => Task.Run(Wfd.Switched);
        sp.Children.Add(wd);
        sp.Children.Add(new TextBlock { Text = "On: it's the second route in a whole speed test, and you can pick it by hand. Auto doesn't use it yet. Off on one of two devices is enough to switch it off between them.", TextWrapping = TextWrapping.Wrap, FontSize = 12, Foreground = (System.Windows.Media.Brush)Application.Current.Resources["TextLo"], Margin = new Thickness(0, 0, 0, 8) });

        sp.Children.Add(Label("Automatic route switch"));
        sp.Children.Add(Toggle(new[] { ("On", true), ("Off", false) }, "auto_route", true));
        sp.Children.Add(new TextBlock
        {
            Text = "Velox takes the fastest way it knows for each file, and asks first when a device would lose its internet. A fast link closes when you leave the chat.",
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
                sp.Children.Add(Label("Old profiles of phones' hotspots"));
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
        var scroll = Touch.Pan(new ScrollViewer { Content = sp, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled });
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
