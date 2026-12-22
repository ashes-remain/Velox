using System.Text.Json.Nodes;
using System.Collections.ObjectModel;
using System.ComponentModel;
using System.Runtime.CompilerServices;
using System.Windows;

namespace Velox.Core;

public abstract class Notify : INotifyPropertyChanged
{
    public event PropertyChangedEventHandler? PropertyChanged;
    protected void On([CallerMemberName] string? n = null) => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(n));
    public void RaiseAll() => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(string.Empty));
}

public static class Ui
{
    public static void Run(Action a)
    {
        var d = Application.Current?.Dispatcher;
        if (d == null) return;
        if (d.CheckAccess()) a(); else d.BeginInvoke(a);
    }

    /// <summary>Reads something from the screen's lists and waits for the answer (Run doesn't wait).</summary>
    public static T Get<T>(Func<T> f, T fallback = default!)
    {
        var d = Application.Current?.Dispatcher;
        if (d == null) return fallback;
        if (d.CheckAccess()) return f();
        try { return d.Invoke(f, System.Windows.Threading.DispatcherPriority.Send, System.Threading.CancellationToken.None, TimeSpan.FromSeconds(3)); }
        catch { return fallback; }
    }
}

public abstract class EventItem : Notify
{
    public DateTime Time { get; set; } = DateTime.Now;
    public string TimeText => Time.ToString("HH:mm");
    public virtual void Refresh() { }
}

public sealed class TextItem : EventItem
{
    public TextItem(bool mine, string text) { Mine = mine; Text = text; }
    public bool Mine { get; }
    public string Text { get; }
    /// <summary>The message's id on both devices (deleting your own deletes it on both).</summary>
    public string Id { get; init; } = Guid.NewGuid().ToString();
    // Long messages (a pasted log) fold to their first 10 lines, with "Show more".
    const int FoldLines = 10, FoldChars = 900;
    public bool IsLong => Text.Count(c => c == '\n') >= FoldLines || Text.Length > FoldChars;
    bool _expanded;
    public bool Expanded { get => _expanded; set { _expanded = value; On(); On(nameof(Shown)); On(nameof(MoreLabel)); } }
    public string Shown
    {
        get
        {
            if (!IsLong || Expanded) return Text;
            var lines = Text.Split('\n');
            var head = string.Join("\n", lines.Take(FoldLines));
            if (head.Length > FoldChars) head = head[..FoldChars];
            return head.TrimEnd() + " …";
        }
    }
    public string MoreLabel => Expanded ? "Show less" : $"Show more ({Text.Split('\n').Length} lines)";
    bool _pending;
    /// <summary>Not sent yet: waits for the device to connect.</summary>
    public bool Pending { get => _pending; set { _pending = value; On(); On(nameof(TimeLine)); } }
    public string TimeLine => TimeText + (Pending ? "  ·  waiting to send" : "");
    public HorizontalAlignment Align => Mine ? HorizontalAlignment.Right : HorizontalAlignment.Left;
}

/// <summary>A speed test's results, kept in the chat on both devices; the whole log behind a click.</summary>
public sealed class ResultItem : EventItem
{
    public ResultItem(string title, List<string> lines, List<string> log) { Title = title; Lines = lines; Log = log; }
    public string Title { get; }
    public List<string> Lines { get; }
    public List<string> Log { get; }
    public string Body => string.Join("\n", Lines);

    public static ResultItem From(JsonObject r, IEnumerable<string> log, Peer? p = null)
    {
        var w = Proto.S(r, "winner");
        // Named directions (v0.2.0): "up" went from the device that measured ("a") to the other ("b").
        var a = Proto.S(r, "a"); var b = Proto.S(r, "b");
        if (a.Length == 0) a = Node.MyName;
        if (b.Length == 0) b = p?.Name ?? "the other device";
        var lines = new List<string>();
        bool one = r["routes"] is JsonArray ra && ra.Count == 1;
        if (r["routes"] is JsonArray arr)
            foreach (var n in arr)
            {
                var o = n!.AsObject();
                var route = Proto.S(o, "route");
                var name = Race.Label(route) + (route == w && !one ? " ⭐" : "");
                var host = Proto.S(o, "host");
                if (host.Length > 0) name = Race.Label(route) + $" · {host} hosts" + (route == w && !one ? " ⭐" : "");
                lines.Add(Proto.B(o, "ok")
                    ? $"{name}: {a} → {b} {Fmt.MB(Proto.D(o, "up"))} · {b} → {a} {Fmt.MB(Proto.D(o, "down"))}{(Proto.D(o, "rtt", -1) > 0 ? $" · {Proto.D(o, "rtt"):0.0} ms" : "")}{(Proto.S(o, "note") != "" ? " · " + Proto.S(o, "note") : "")}"
                    : $"{name}: not available ({Proto.S(o, "note")})");
            }
        if (Proto.S(r, "verdict").Length > 0) lines.Add(Proto.S(r, "verdict"));
        if (Proto.L(r, "secs") > 0) { var sec = Proto.L(r, "secs"); lines.Add(sec < 60 ? $"Took {sec} s" : $"Took {sec / 60} min {sec % 60} s"); }
        // A test of one route alone has nothing to beat: no "fastest", no star.
        var title = w.Length > 0 ? (one ? $"Speed test · {Race.Label(w)}" : $"Speed test · {Race.Label(w)} fastest") : "Speed test · no working route";
        return new ResultItem(title, lines, log.TakeLast(400).ToList());
    }
}

public sealed class InfoItem : EventItem
{
    public InfoItem(string text, bool remote = false) { Text = text; Remote = remote; }
    public string Text { get; }
    /// <summary>It happened on the other device and was mirrored here.</summary>
    public bool Remote { get; }

    // Folding (v0.1.25): a run of status lines shows as one line, the newest; the others hide behind it.
    bool _hidden;
    public bool Hidden { get => _hidden; set { if (_hidden == value) return; _hidden = value; On(); On(nameof(Shown)); } }
    public System.Windows.Visibility Shown => _hidden ? System.Windows.Visibility.Collapsed : System.Windows.Visibility.Visible;
    List<InfoItem> _run = new();
    /// <summary>The whole run this line ends (itself included), oldest first.</summary>
    public List<InfoItem> Run { get => _run; set { _run = value; On(); On(nameof(Summary)); On(nameof(IsFailed)); } }
    bool _live;
    /// <summary>The newest line at the end of the chat, still happening: shown as the one live line.</summary>
    public bool Live { get => _live; set { if (_live == value) return; _live = value; On(); On(nameof(Summary)); On(nameof(IsFailed)); } }
    public string Summary => Text + (_run.Count > 1 && !_live ? $" · {_run.Count} steps  ›" : _live ? "" : "  ›");
    public bool IsFailed => !_live && new[] { "failed", "couldn't", "didn't", "error", "doesn't answer", "not in time" }.Any(w => Text.Contains(w, StringComparison.OrdinalIgnoreCase));
    public string StepTime => Time.ToString("HH:mm:ss");

    /// <summary>Folds every run of status lines in [events]: only each run's newest line shows.</summary>
    public static void Fold(IList<EventItem> events)
    {
        var run = new List<InfoItem>();
        void Close(bool atEnd)
        {
            if (run.Count == 0) return;
            for (int k = 0; k < run.Count - 1; k++) run[k].Hidden = true;
            var last = run[^1];
            last.Hidden = false; last.Run = run.ToList();
            last.Live = atEnd && (DateTime.Now - last.Time).TotalSeconds < 15;
            run.Clear();
        }
        foreach (var e in events)
        {
            if (e is InfoItem i) { run.Add(i); continue; }
            Close(false);
        }
        Close(true);
    }
}

public sealed class TransferItem : EventItem
{
    public TransferItem(string xfer, bool mine, string title, long total, int files)
    { Xfer = xfer; Mine = mine; Title = title; Total = total; Files = files; }

    public string Xfer { get; }
    public bool Mine { get; }
    public string Title { get; }
    public long Total { get; }
    public int Files { get; }
    public long Done;
    /// <summary>Bytes the receiver confirmed (sender side); -1 until the first report.</summary>
    public long Confirmed = -1;
    public long Shown { get { long c = Interlocked.Read(ref Confirmed); return c >= 0 ? c : Interlocked.Read(ref Done); } }
    public volatile string Status = "Queued";
    public volatile bool Finished;
    public volatile bool Ok;
    public long StartMs, EndMs;
    public volatile string Detail = "";
    public int Streams;
    /// <summary>Bytes already on the other side (skipped): counted in progress, not in speed.</summary>
    public long Skipped;
    public volatile string Route = "";
    public volatile bool Paused, Cancelled;
    public long PausedMs, PauseStart;
    /// <summary>Saved files (receiver) or source files (sender).</summary>
    public List<string> Paths = new();
    /// <summary>Top folder of a received folder transfer.</summary>
    public string Folder = "";
    /// <summary>Set by Retry on a waiting card: try connecting again.</summary>
    public volatile bool WantRetry;
    public bool Waiting => !Finished && StartMs == 0 && (Status.StartsWith("Waiting for") || Status.StartsWith("Connecting"));
    bool _gone; long _goneCheck;

    public long ActiveMs
    {
        get
        {
            if (StartMs == 0) return 0;
            long end = Finished ? EndMs : Proto.NowMs();
            long p = PausedMs + (Paused && PauseStart > 0 ? Proto.NowMs() - PauseStart : 0);
            return Math.Max(0, end - StartMs - p);
        }
    }

    public void SetPaused(bool on)
    {
        if (on == Paused) return;
        if (on) PauseStart = Proto.NowMs();
        else { if (PauseStart > 0) PausedMs += Proto.NowMs() - PauseStart; PauseStart = 0; }
        Paused = on;
        if (!Finished) Status = on ? "Paused" : Mine ? "Sending" : "Receiving";
        On(nameof(PauseLabel)); On(nameof(CanPause)); On(nameof(Paused));
    }

    public bool Live => !Finished;
    public bool CanPause => (!Finished && (StartMs > 0 || Paused)) || CanContinue;
    /// <summary>Interrupted with something kept: Resume continues it.</summary>
    public bool CanContinue => Finished && !Ok && !Cancelled && !Status.StartsWith("Cancel") && Resume.CanContinue(Xfer);
    public string PauseLabel => Paused || Finished ? "Resume" : "Pause";
    public string? Target => Files == 1 || Folder.Length == 0 ? Paths.FirstOrDefault() : null;
    public bool Gone
    {
        get
        {
            if (!Finished || !Ok || Paths.Count == 0) return false;
            long now = Proto.NowMs();
            if (now - _goneCheck > 5000)
            {
                _goneCheck = now;
                _gone = !File.Exists(Paths[0]) && !(Folder.Length > 0 && Directory.Exists(Folder));
            }
            return _gone;
        }
    }
    public bool CanOpen => Finished && Ok && Paths.Count > 0 && !Gone;
    public string RouteText => Route.Length == 0 ? "" : "via " + Proto.RouteLabel(Route);

    public HorizontalAlignment Align => Mine ? HorizontalAlignment.Right : HorizontalAlignment.Left;
    public double Percent => Total > 0 ? Math.Clamp(Shown * 100.0 / Total, 0, 100) : (Finished ? 100 : 0);
    public string Summary => $"{Files} file{(Files == 1 ? "" : "s")} · {Fmt.Size(Total)} · {Status}";
    public double Mbps
    {
        get
        {
            long ms = ActiveMs, sent = Math.Max(0, Shown - Interlocked.Read(ref Skipped));
            return ms < 300 || sent <= 0 ? 0 : sent * 8.0 / ms / 1000.0;
        }
    }
    public string SpeedText
    {
        get
        {
            if (StartMs == 0) return Finished && Ok && Skipped >= Total ? "100%" : "";
            // A tiny file is done before a speed means anything: "instant" instead of "0.0 MB/s".
            if (Finished && Ok && ActiveMs < 1000) return "100% · instant";
            var s = !Finished && Paused ? $"{(int)Percent}% · Paused at {Fmt.Size(Shown)}" : $"{(int)Percent}% · {Fmt.MB(Mbps)}";
            if (Finished) s += $" · {Fmt.Dur(ActiveMs)}";
            return s;
        }
    }
    public string DetailText
    {
        get
        {
            if (!Finished && !Paused && StartMs > 0 && Mbps > 0)
            {
                long left = Math.Max(0, Total - Shown);
                var eta = $"{Fmt.Size(left)} left · ~{Fmt.Dur((long)(left * 8.0 / (Mbps * 1_000_000) * 1000))}";
                return Detail.Length > 0 ? eta + " · " + Detail : eta;
            }
            return Detail;
        }
    }
    public bool Failed => Finished && !Ok;
    public override void Refresh() => RaiseAll();

    // ---- "⚡ Slower than 50 MB/s · [Run a speed test]" (v0.1.22): once per transfer, never for a chosen route ----
    /// <summary>The device this transfer is with.</summary>
    public string PeerId = "";
    /// <summary>Set by the route code: may this transfer offer a speed test (Auto, nothing better confirmed)?</summary>
    public static Func<TransferItem, bool>? SlowAllowed;
    public volatile bool SlowDismissed;
    bool _slowShown;
    long _sAt, _sBytes, _slowSince;
    double _recent = -1;
    const double SlowMbps = 400;   // 50 MB/s

    public bool ShowSlow
    {
        get
        {
            if (Finished || Paused || StartMs == 0 || SlowDismissed) return false;
            long now = Proto.NowMs(), shown = Shown;
            if (_sAt == 0) { _sAt = now; _sBytes = shown; return false; }
            if (now - _sAt >= 5000) { _recent = (shown - _sBytes) * 8.0 / (now - _sAt) / 1000.0; _sAt = now; _sBytes = shown; }
            if (_recent < 0) return false;
            if (_recent >= SlowMbps)
            {
                // Recovered: gone, and it doesn't come back for this transfer.
                if (_slowShown) SlowDismissed = true;
                _slowSince = 0; return false;
            }
            if (_slowSince == 0) _slowSince = now;
            if (now - _slowSince < 15_000) return false;
            // Less than a minute left: not worth a test.
            if (_recent > 0 && Math.Max(0, Total - shown) * 8.0 / (_recent * 1_000_000) < 60) return false;
            if (!_slowShown && SlowAllowed?.Invoke(this) == false) return false;
            _slowShown = true;
            return true;
        }
    }
}

public sealed class Peer : Notify
{
    public Peer(string id) { Id = id; Events.CollectionChanged += (_, _) => InfoItem.Fold(Events); }
    public string Id { get; }
    public volatile string Name = "Unknown";
    public volatile string Plat = "?";
    /// <summary>Addresses by route, learned from discovery and connections.</summary>
    public readonly System.Collections.Concurrent.ConcurrentDictionary<string, string> Addrs = new();
    public readonly System.Collections.Concurrent.ConcurrentDictionary<string, long> Seen = new();
    /// <summary>Set while an automatic route switch is active.</summary>
    public volatile string? RouteIp;
    public volatile string? ActiveRoute;
    /// <summary>Route picked by hand ("router", "hotspot", "direct"); null = Auto. Not saved: Auto after a restart.</summary>
    public volatile string? ManualRoute;
    public string RouteMode => ManualRoute == null ? "Auto" : Proto.RouteLabel(ManualRoute);
    /// <summary>Messages and transfers from this device you haven't seen (a batch counts once).</summary>
    public int Unread { get; set; }
    /// <summary>The Velox version the other device runs (from its hello).</summary>
    public string Version { get; set; } = "";
    public bool VersionDiffers => Version.Length > 0 && Version != Proto.Version;
    /// <summary>A transfer with this device stopped and you haven't looked yet (red badge).</summary>
    public bool UnreadStopped { get; set; }
    public bool HasUnread => Unread > 0 || UnreadStopped;
    public string BadgeText => Unread > 99 ? "99+" : Unread > 0 ? Unread.ToString() : "!";
    /// <summary>The route the other device says the pair is on (both devices show the same).</summary>
    public volatile string? PeerRoute;
    /// <summary>How the current link was made (for labels), and its frequency in MHz when known.</summary>
    public volatile string LinkHow = "";
    public volatile int LinkFreq;
    public volatile string SentState = "";
    public volatile string? SentManual;
    /// <summary>Notes that happened while the other device was away: sent when it's back.</summary>
    public readonly System.Collections.Concurrent.ConcurrentQueue<string> PendingNotes = new();
    /// <summary>Test log lines the other device hasn't got yet.</summary>
    public readonly System.Collections.Concurrent.ConcurrentQueue<string> PendingLines = new();
    public long LastSeen;
    /// <summary>When the control connection was last lost (or the peer first seen).</summary>
    public long LostAt = Proto.NowMs();
    public volatile BeaconSeen? Bt;
    public bool BtNearby => Bt is { } b && Proto.NowMs() - b.At < 15_000;
    public volatile ControlConn? Control;

    /// <summary>The address to use now: switched route, live control connection, then discovery.</summary>
    public string? Ip => RouteIp ?? (Control?.C.RemoteIp is { Length: > 0 } r ? r : null)
        ?? (Addrs.TryGetValue("router", out var a) ? a : Addrs.TryGetValue("hotspot", out a) ? a : Addrs.TryGetValue("direct", out a) ? a : null);
    /// <summary>The route the bytes really take: named from the address we send to.</summary>
    // A phone on this PC's hotspot that reaches the PC at its router address still rides the hotspot.
    public string Route => RouteIp != null ? ActiveRoute ?? Proto.RouteOf(RouteIp)
        : Control?.C.RemoteIp.StartsWith("192.168.137.") == true ? "hotspot" : Proto.RouteOf(Ip);
    public string[] Paths
    {
        get
        {
            long t = Proto.NowMs();
            var s = Seen.Where(kv => t - kv.Value < 8000).Select(kv => kv.Key).ToHashSet();
            if (Control != null) s.Add(Route);
            if (BtNearby) s.Add("bluetooth");
            return new[] { "router", "direct", "hotspot", "bluetooth" }.Where(s.Contains).ToArray();
        }
    }
    public volatile bool OfferOutstanding;
    public volatile bool Dialing;
    public readonly ObservableCollection<EventItem> Events = new();
    /// <summary>Re-folds the status lines whenever the chat changes (and now and then, so a live line settles).</summary>
    public void Refold() => Ui.Run(() => InfoItem.Fold(Events));
    public readonly System.Collections.Concurrent.BlockingCollection<OutgoingJob> Queue = new();
    public Thread? Worker;

    /// <summary>The phone's own hotspot address, when it hosts one (its system hotspot, e.g. sharing its Wi-Fi).</summary>
    public volatile string ApIp = "";
    /// <summary>This PC is connected to the phone's own hotspot: the "router" is the phone itself.</summary>
    public bool ViaItsHotspot => ApIp.Length > 0 && Control?.C.RemoteIp == ApIp;
    /// <summary>The route's name for people: "RM11's hotspot" instead of "Router" when the router is the phone.</summary>
    public string RouteName => ViaItsHotspot && Route == "router" ? $"{Name}'s hotspot" : Proto.RouteLabel(Route);
    public bool Visible => Online || BtNearby;
    /// <summary>v0.2.0: found over Bluetooth only counts as online too (the green dot, the Bluetooth mark).</summary>
    public bool Reachable => Online || BtNearby;
    public bool Online => Control != null || Proto.NowMs() - Interlocked.Read(ref LastSeen) < 8000;
    public string DisplayName => Name;
    public string Glyph => Plat == "windows" ? "" : "";
    public bool HasRouter => Paths.Contains("router");
    public bool HasDirect => Paths.Contains("direct");
    public bool HasHotspot => Paths.Contains("hotspot");
    public bool HasBluetooth => Paths.Contains("bluetooth");
    public bool CanBtConnect => Control == null && !Online && BtNearby && Plat == "android";
    // Plain words: the route in use, and whether it's your pick or Auto's (the address is in the tooltip).
    public string StatusText => Control != null
        ? ManualRoute == null ? $"Online · {RouteName} (Auto)"
          : ManualRoute == Route ? $"Online · {RouteName} (chosen)"
          : RouteSwitch.WaitingForWifi.ContainsKey(Id) ? $"No route right now · {Proto.RouteLabel(ManualRoute)} waits for this PC's Wi-Fi"
          : $"Online · {RouteName} now · {Proto.RouteLabel(ManualRoute)} chosen"
        : Online ? "Connecting…"
        : BtNearby ? "Online over Bluetooth · " + Beacon.Describe(this) : "Offline";
    public string LastSeenText
    {
        get
        {
            long t = Interlocked.Read(ref LastSeen);
            if (t <= 0) return "Offline";
            long m = (Proto.NowMs() - t) / 60_000;
            return m < 1 ? "Last seen just now" : m < 60 ? $"Last seen {m} min ago" : m < 1440 ? $"Last seen {m / 60} h ago" : $"Last seen {m / 1440} d ago";
        }
    }
    public string LastLine
    {
        get
        {
            // The last real thing (a message, a file, a test or a question); status notes like "Now on Hotspot" go
            // stale, so with no messages the line shows the live status instead.
            var e = Events.LastOrDefault(x => x is not InfoItem);
            // One line only: the first line of a long message (the list never grows with it).
            static string One(string t) { var l = t.Split('\n')[0].TrimEnd('\r'); return l.Length > 120 ? l[..120] : l; }
            return One(e switch
            {
                TextItem t => (t.Mine ? "You: " : "") + t.Text,
                TransferItem x => (x.Mine ? "You: " : "") + x.Title + " · " + x.Status,
                ResultItem r => r.Title,
                RouteAskItem => "Choose how to send",
                SwitchItem s => s.Text,
                _ => Control != null ? $"Online · {RouteName}" : Online ? "Online"
                    : BtNearby ? "Online · Bluetooth" : LastSeenText
            });
        }
    }

    public void Add(EventItem e)
    {
        // The same note twice in a row (said here and mirrored from the other device): show it once.
        if (e is InfoItem dup && Ui.Get(() => Events.Reverse().Take(6).OfType<InfoItem>()
                .Any(x => Same(x.Text, dup.Text) && (DateTime.Now - x.Time).TotalSeconds < 15))) return;
        // Everything that happens here shows on the other device too (queued while it's away).
        if (e is InfoItem { Remote: false } i) Node.Mirror(this, Proto.Obj(("t", "note"), ("text", i.Text)), i.Text);
        Ui.Run(() => { Events.Add(e); RaiseAll(); History.Changed(this); });
    }
    bool Same(string a, string b)
    {
        string N(string t) => t.StartsWith(Name + ": ") ? t[(Name.Length + 2)..] : t;
        return N(a) == N(b);
    }
    /// <summary>Takes an item out of the chat (files it points at are not touched).</summary>
    public void Remove(EventItem e) => Ui.Run(() => { Events.Remove(e); RaiseAll(); History.Changed(this); });
}

public sealed class OutgoingJob
{
    public OutgoingJob(string title, List<Src> items, TransferItem ev) { Title = title; Items = items; Ev = ev; }
    /// <summary>Continuing an interrupted transfer: same id and chunk size, only the missing pieces.</summary>
    public int ResumeChunk;
    /// <summary>Retried once over the router after a switched route failed.</summary>
    public bool Retried;
    public string Title { get; }
    public List<Src> Items { get; }
    public TransferItem Ev { get; }
}

/// <summary>One item to send. Path is relative with '/' separators.</summary>
public sealed record Src(string Path, long Size, long Mtime, long Ctime, bool Dir, string? Full);

public static class Fmt
{
    public static string N(double d) => d >= 100 ? d.ToString("0") : d.ToString("0.0");
    /// <summary>Everything on screen is in megabytes per second (speeds are measured in megabits).</summary>
    public static string MB(double mbps) => $"{N(mbps / 8)} MB/s";
    /// <summary>A Wi-Fi or cable link rate as the most it could carry.</summary>
    public static string Link(double mbps) => $"link up to {N(mbps / 8)} MB/s";
    /// <summary>"45.2 s" under a minute, "3 min 20 s" under an hour, "1 h 05 min" after that.</summary>
    public static string Dur(long ms)
    {
        if (ms < 60_000) return $"{ms / 1000.0:0.0} s";
        long s = ms / 1000;
        if (s < 3600) return $"{s / 60} min {s % 60} s";
        return $"{s / 3600} h {s % 3600 / 60:00} min";
    }
    public static string Size(long b) => b switch
    {
        >= 1L << 30 => $"{b / 1073741824.0:0.00} GB",
        >= 1L << 20 => $"{b / 1048576.0:0.0} MB",
        >= 1L << 10 => $"{b / 1024.0:0} KB",
        _ => $"{b} B"
    };
}

public sealed record BeaconSeen(long At, ulong Address, string Plat, int Routes, string Prefix, string Name, string Ssid);
