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
    // Long messages (a pasted log) fold to their first 10 lines; one click anywhere on them opens and closes them (v0.2.4).
    const int FoldLines = 10, FoldChars = 900;
    string Body => Text.TrimEnd();
    int LineCount => Body.Count(c => c == '\n') + 1;
    /// <summary>Folded only when that hides something worth it.</summary>
    public bool IsLong => LineCount >= FoldLines + 5 || Body.Length > FoldChars + 300;
    bool _expanded;
    public bool Expanded { get => _expanded; set { _expanded = value; On(); On(nameof(Shown)); On(nameof(MoreLabel)); } }
    string Head { get { var h = string.Join("\n", Body.Split('\n').Take(FoldLines)); return (h.Length > FoldChars ? h[..FoldChars] : h).TrimEnd(); } }
    public string Shown => !IsLong || Expanded ? Body : Head + " …";
    public string MoreLabel { get { if (Expanded) return "Show less"; int n = LineCount - Head.Count(c => c == '\n') - 1; return n > 0 ? $"Show {n} more line{(n == 1 ? "" : "s")}" : "Show more"; } }
    bool _pending;
    /// <summary>Not sent yet: waits for the device to connect.</summary>
    public bool Pending { get => _pending; set { _pending = value; On(); On(nameof(TimeLine)); } }
    public string TimeLine => TimeText + (Pending ? "  ·  waiting to send" : "");
    public HorizontalAlignment Align => Mine ? HorizontalAlignment.Right : HorizontalAlignment.Left;
}

/// <summary>
/// v0.2.2: what happened with a route in a test: ok · no_data (set up, nothing got through) · not_set_up · impossible
/// (thrown out by the sanity check) · skipped · stopped. Auto learns "this route is bad" only from no_data and
/// not_set_up: a route that wasn't tried, or gave a nonsense number, says nothing.
/// </summary>
public static class Outcome
{
    /// <summary>You (or the other device's user) ended it: never a failure of the route.</summary>
    public static bool ByUser(string why) => why == "stopped" || why.Contains("skipped by") || why.Contains("cancelled by");
    public static bool Counts(string state) => state is "not_set_up" or "no_data";
    public static string Of(bool ok, string why) => ok ? "ok" : ByUser(why) ? (why == "stopped" ? "stopped" : "skipped")
        : why.Contains("impossible") ? "impossible" : why.Contains("no data") ? "no_data" : why.StartsWith("skipped") ? "skipped" : "not_set_up";
    public static string StateOf(JsonObject o) { var s = Proto.S(o, "state"); return s.Length > 0 ? s : Of(Proto.B(o, "ok"), Proto.S(o, "note")); }

    /// <summary>A result entry in words, for the card.</summary>
    public static string Words(JsonObject o)
    {
        var n = Proto.S(o, "note"); var w = n.Length > 0 ? $" ({n})" : "";
        return StateOf(o) switch
        {
            "no_data" => "set up, but no data got through" + (n.Length == 0 || n.Contains("no data") ? "" : w),
            "impossible" => n.Length > 0 ? n : "impossible result thrown out",
            "skipped" => n.StartsWith("skipped") ? n : "skipped" + w,
            "stopped" => "stopped before it was measured",
            _ => "couldn't be set up" + w
        };
    }

    /// <summary>Cards saved by older versions can still show "Router at 22874 MB/s": today's sanity check applies to them too.</summary>
    public static string OldLine(string s)
    {
        double top = 0;
        foreach (System.Text.RegularExpressions.Match m in System.Text.RegularExpressions.Regex.Matches(s, "([0-9][0-9,.]*) MB/s"))
            if (double.TryParse(m.Groups[1].Value.Replace(",", ""), System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out var v)) top = Math.Max(top, v);
        if (top <= 1000) return s;
        int c = s.IndexOf(':'); var name = c > 0 ? s[..c].Trim() : "";
        return name is "" or "Best" ? "The fastest route isn't known (one number was impossible)" : $"{name}: impossible result (thrown out)";
    }
}

/// <summary>One way of one route on a result card: two bars (this PC → the other, and back), or why it didn't work.</summary>
public sealed class ResultRow
{
    public string Route { get; init; } = "";
    /// <summary>With a phone both ways are a hotspot (v0.2.5.5); in one box, its hosts as sections.</summary>
    public string Shown { get; init; } = "";
    string R => Shown.Length > 0 ? Shown : Route;
    public string Name => R == "router" ? Race.Label(R) : R == Wfd.Key ? "Wi-Fi Direct" : "Hotspot";
    public string Icon => R switch { "router" => "\uE839", Wfd.Key => "\uE8AB", _ => "\uE701" };
    public System.Windows.Media.Brush Color => RouteColors.Of(R);
    public string Host { get; init; } = "";
    public bool HasHost => Host.Length > 0;
    public bool Fastest { get; init; }
    /// <summary>The route Auto takes, when it isn't the fastest one.</summary>
    public bool Pick { get; init; }
    /// <summary>The first host of its route: only there stands the route's name (v0.2.5.4: one bubble per route, its hosts as sections).</summary>
    public bool First { get; init; } = true;
    /// <summary>Not steady (v0.2.5.5, the owner's idea): the number always stands there, and the yellow mark beside it says what happened.</summary>
    public string Odd { get; init; } = "";
    public bool HasOdd => Ok && Odd.Length > 0;
    /// <summary>What it takes from somebody: "needs a tap", "Dell is offline on it".</summary>
    public string Cost { get; init; } = "";
    public bool HasCost => Ok && Cost.Length > 0;
    public string Gigabyte { get; init; } = "";
    public bool HasGigabyte => Gigabyte.Length > 0;
    public bool Ok { get; init; }
    public bool NotOk => !Ok;
    public double Out { get; init; }
    public double In { get; init; }
    public double Top { get; init; } = 1;
    const double W = 250;
    public double OutWidth => Math.Max(3, W * Out / Top);
    public double InWidth => Math.Max(3, W * In / Top);
    public string OutName { get; init; } = "";
    public string InName { get; init; } = "";
    public string OutText => Out > 0 ? Fmt.Short(Out / 8) : "not measured";
    public string InText => In > 0 ? Fmt.Short(In / 8) : "not measured";
    public string OutUnit => Out > 0 ? " MB/s" : ""; public string InUnit => In > 0 ? " MB/s" : "";
    /// <summary>Under the route: why it failed, or what's worth knowing ("2.4 GHz, slow", "same link as Wi-Fi Direct").</summary>
    public string Note { get; init; } = "";
    public bool HasNote => Note.Length > 0;
    public List<string> Others { get; init; } = new();
    public bool HasOthers => Others.Count > 0;
    // Compared with the last test that measured this route.
    public double WasOut { get; init; }
    public double WasIn { get; init; }
    public bool HasWas => WasOut > 0 || WasIn > 0;
    public System.Windows.Thickness OutMark => new(Math.Min(W, W * WasOut / Top), 0, 0, 0);
    public System.Windows.Thickness InMark => new(Math.Min(W, W * WasIn / Top), 0, 0, 0);
    static string Diff(double now, double was) { if (was <= 0) return ""; var d = (now - was) / was; return Math.Abs(d) <= 0.05 ? "same" : $"{(d > 0 ? "+" : "−")}{Fmt.N(Math.Abs(now - was) / 8)}"; }
    public string OutDiff => Diff(Out, WasOut);
    public string InDiff => Diff(In, WasIn);
    static readonly System.Windows.Media.Brush Up = System.Windows.Media.Brushes.LightGreen, Down = RouteColors.Hotspot, Same = RouteColors.Low;
    static System.Windows.Media.Brush Col(string d) => d == "same" ? Same : d.StartsWith("+") ? Up : Down;
    public System.Windows.Media.Brush OutDiffColor => Col(OutDiff);
    public System.Windows.Media.Brush InDiffColor => Col(InDiff);
    public string WasNote { get; init; } = "";
    public bool HasWasNote => WasNote.Length > 0;
}

/// <summary>
/// A speed test's results, kept in the chat on both devices. v0.2.3: a section per route with a bar each way; only the
/// latest test is open, older ones are small bubbles that open with a click; "Compare with the last test" is remembered.
/// </summary>
public sealed class ResultItem : EventItem
{
    public ResultItem(string title, List<string> lines, List<string> log, JsonObject? data = null) { Title = title; Lines = lines; Log = log; Data = data; }
    public string Title { get; }
    public List<string> Lines { get; }
    public List<string> Log { get; }
    /// <summary>Per route: "out" is this device → the other, "in" the other way, whoever measured (Mbit/s).</summary>
    public JsonObject? Data { get; }
    public string Body => string.Join("\n", Lines);
    public string OtherName = "";

    bool _latest, _open;
    public bool Latest { get => _latest; set { if (_latest == value) return; _latest = value; RaiseAll(); } }
    public ResultItem? Before;
    public bool IsOpen { get => _latest || _open; }
    public bool IsSmall => !IsOpen;
    public bool CanShrink => _open && !_latest;
    public void Toggle() { if (_latest) return; _open = !_open; RaiseAll(); }
    public bool OldKind => Data == null;
    public bool HasRows => Data != null;

    IEnumerable<JsonObject> Routes => Data?["routes"] is JsonArray a ? a.OfType<JsonObject>() : Enumerable.Empty<JsonObject>();
    public string SmallText
    {
        get
        {
            var all = Data == null ? new() : Links.Of(With, Routes); var w = PickOf(all) ?? all.Where(r => r.Ok).OrderByDescending(r => r.Score).FirstOrDefault();
            if (w == null) return $"{Title}  ·  {Time:d MMM HH:mm}";
            return $"{w.Name}  {Fmt.Short(w.Out / 8)} / {Fmt.Short(w.In / 8)} MB/s  ·  {Time:d MMM HH:mm}  ·  {(Routes.Count() > 1 ? "all routes" : "one route")}";
        }
    }
    public string When => $"{Time:d MMM HH:mm}{(Data != null && Proto.L(Data, "secs") is > 0 and var s ? $" · took {(s < 60 ? $"{s} s" : $"{s / 60} min {s % 60} s")}{(Proto.L(Data, "tap") is > 0 and var tp ? $", {(tp < 60 ? $"{tp} s" : $"{tp / 60} min {tp % 60} s")} of it waiting for a tap" : "")}" : "")}{(Data != null && Proto.S(Data, "wifi").Length > 0 ? " · " + Proto.S(Data, "wifi") : "")}";
    public string Hint => Data == null ? "" : Proto.S(Data, "hint");
    public bool HasHint => Hint.Length > 0;
    public string Line => Data == null ? "" : Proto.S(Data, "unclean") is { Length: > 0 } u ? $"Not measured cleanly: {u}. These numbers aren't kept." : Proto.S(Data, "line");
    public bool HasLine => Line.Length > 0;

    public static bool Compare => Settings.GetBool("cmp_open", false);
    public bool CanCompare => Data != null && Links.Of(With, Routes).Any(o => o.Ok && Was(o).row != null);
    public string CompareLabel => Compare ? "▾  Compare with the last test" : "▸  Compare with the last test";
    /// <summary>Who the test was with, by name (for what a link costs).</summary>
    Peer? With => Node.Peers.FirstOrDefault(p => p.Name == OtherName);
    /// <summary>The link Auto takes, by this test.</summary>
    LinkRow? PickOf(List<LinkRow> rows) => Data != null && Proto.S(Data, "take") is { Length: > 0 } t ? Links.Pick(rows, t, Routes.FirstOrDefault(o => Proto.S(o, "route") == t) is { } o ? Proto.S(o, "host") : "") : null;
    /// <summary>The last test before this one that measured the same link: route and host.</summary>
    (LinkRow? row, string wifi) Was(LinkRow o)
    {
        for (var b = Before; b != null; b = b.Before)
            if (Links.Of(With, b.Routes).FirstOrDefault(x => x.Key == o.Key && x.Ok) is { } y) return (y, b.Data == null ? "" : Proto.S(b.Data, "wifi"));
        return (null, "");
    }

    /// <summary>A row for every link that was measured or tried (v0.2.5.3), FASTEST and AUTO'S PICK once each.</summary>
    public List<ResultRow> Rows
    {
        get
        {
            var rs = Links.Of(With, Routes); var fast = Links.Fastest(rs); var pick = rs.Count(r => r.Ok) > 1 ? PickOf(rs) : null;
            double top = rs.Select(o => Math.Max(o.Out, o.In)).DefaultIfEmpty(1).Max();
            if (Compare) foreach (var o in rs) if (Was(o).row is { } y) top = Math.Max(top, Math.Max(y.Out, y.In));
            string me = Short(Node.MyName), other = Short(OtherName), mine = Data == null ? "" : Proto.S(Data, "wifi");
            var seen = new HashSet<string>();
            string Sh(string r) => With?.Shown(r) ?? r;
            return rs.OrderBy(o => rs.FindIndex(x => Sh(x.Route) == Sh(o.Route))).Select(o =>
            {
                var (y, wifi) = Compare && o.Ok ? Was(o) : (null, "");
                return new ResultRow
                {
                    First = seen.Add(Sh(o.Route)), Route = o.Route, Shown = Sh(o.Route),
                    Odd = string.Join("\n", new[] { (o.OddOut, $"{me} → {other}"), (o.OddIn, $"{other} → {me}") }.Where(x => x.Item1.Length > 0).Select(x => $"{x.Item2}: {Copy.Words(x.Item1)}")), Host = o.Host.Length > 0 ? $"{Short(o.Host)} hosts" : "", Fastest = ReferenceEquals(o, fast), Pick = ReferenceEquals(o, pick), Cost = o.Cost, Ok = o.Ok,
                    Gigabyte = o.Ok && With is { } p ? Auto.Gigabyte(p, o.Route, o.Out, o.In) : "",
                    Out = o.Out, In = o.In, Top = Math.Max(1, top), OutName = $"{me} → {other}", InName = $"{other} → {me}",
                    Note = o.Ok ? o.Note : (o.State == "skipped" ? "–  " : "") + o.Why, WasOut = y?.Out ?? 0, WasIn = y?.In ?? 0,
                    WasNote = y != null && wifi.Length > 0 && mine.Length > 0 && wifi != mine ? $"on {wifi} last time" : ""
                };
            }).ToList();
        }
    }
    static string Short(string n) => n.Length <= 18 ? n : n[..17] + "…";

    /// <summary>Marks the newest test of a chat (it stays open) and links each test to the one before it.</summary>
    public static void Order(IList<EventItem> events)
    {
        ResultItem? prev = null;
        foreach (var r in events.OfType<ResultItem>()) { r.Before = prev; prev = r; }
        foreach (var r in events.OfType<ResultItem>()) r.Latest = ReferenceEquals(r, prev);
    }

    /// <summary>[there]: the other device measured, so its "up" is the other device → this one.</summary>
    public static ResultItem From(JsonObject r, IEnumerable<string> log, Peer? p = null, bool there = false)
    {
        var w = Proto.S(r, "winner");
        var other = p?.Name ?? "the other device"; var me = Node.MyName;
        var lines = new List<string>(); var routes = new JsonArray();
        void Turn(JsonObject o) { double u = Proto.D(o, "up"), d = Proto.D(o, "down"); o["out"] = there ? d : u; o["in"] = there ? u : d; o.Remove("up"); o.Remove("down");
            foreach (var (a, b) in new[] { ("odd_up", there ? "odd_in" : "odd_out"), ("odd_down", there ? "odd_out" : "odd_in") }) if (o.ContainsKey(a)) { o[b] = Proto.S(o, a); o.Remove(a); } }
        bool one = r["routes"] is JsonArray ra && ra.Count == 1;
        if (r["routes"] is JsonArray arr)
            foreach (var n in arr)
            {
                var o = (JsonObject)n!.DeepClone(); Turn(o);
                if (o["ways"] is JsonArray wa) foreach (var x in wa.OfType<JsonObject>()) Turn(x);
                routes.Add(o);
            }
        // Every link by itself, with its host (v0.2.5.3).
        var rows = Links.Of(p, routes.OfType<JsonObject>()); var fast = Links.Fastest(rows);
        foreach (var x in rows)
            lines.Add(x.Name + (ReferenceEquals(x, fast) ? " ⭐" : "") + ": " + (x.Ok
                ? $"{me} → {other} {(x.Out > 0 ? Fmt.MB(x.Out) : "not measured")} · {other} → {me} {(x.In > 0 ? Fmt.MB(x.In) : "not measured")}{(x.Cost.Length > 0 ? " · " + x.Cost : "")}{(x.Note.Length > 0 ? " · " + x.Note : "")}" : x.Why));
        // Numbers that aren't kept decide nothing: Auto doesn't know them, so nothing says that it does (v0.2.5.5).
        var (take, same, line, fastest) = Proto.S(r, "unclean").Length > 0 ? ("", false, "", "") : p != null && !one ? Auto.Verdict(p, routes) : (w, false, "", w);
        if (line.Length > 0) lines.Add(line); else if (Proto.S(r, "verdict").Length > 0) lines.Add(Proto.S(r, "verdict"));
        if (Proto.L(r, "secs") > 0) { var sec = Proto.L(r, "secs"); lines.Add(sec < 60 ? $"Took {sec} s" : $"Took {sec / 60} min {sec % 60} s"); }
        // A test of one route alone has nothing to beat: no "fastest", no star.
        var title = w.Length > 0 ? (one ? $"Speed test · {p?.NameOf(w) ?? Proto.RouteLabel(w)}" : fast == null ? "Speed test" : $"Speed test · {fast.Said} fastest") : "Speed test · no working route";
        var data = Proto.Obj(("routes", routes), ("winner", one ? "" : fastest), ("line", line), ("take", take), ("secs", Proto.L(r, "secs")), ("wifi", Wlan.Current()?.Profile ?? ""), ("hint", Proto.S(r, "hint")), ("tap", Proto.L(r, "tap")), ("unclean", Proto.S(r, "unclean")));
        // What a file gets, with making the link and its slow start (v0.2.5.2): full speed alone promises too much.
        if (p != null) foreach (var o in routes.OfType<JsonObject>().Where(o => Proto.B(o, "ok"))) o["gb"] = Auto.Gigabyte(p, Proto.S(o, "route"), Proto.D(o, "out"), Proto.D(o, "in"));
        return new ResultItem(title, lines, log.TakeLast(400).ToList(), data) { OtherName = other };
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
    public List<InfoItem> Run { get => _run; set { _run = value; On(); On(nameof(LiveDot)); On(nameof(LiveBack)); On(nameof(LiveEdge)); On(nameof(LiveText)); On(nameof(Summary)); On(nameof(IsFailed)); } }
    bool _live;
    /// <summary>The newest line at the end of the chat, still happening: shown as the one live line.</summary>
    public bool Live { get => _live; set { if (_live == value) return; _live = value; On(); On(nameof(Summary)); On(nameof(IsFailed)); } }
    public string Summary => Text + (_run.Count > 1 && !_live ? $" · {_run.Count} steps  ›" : _live ? "" : "  ›");
    public bool IsFailed => !_live && new[] { "failed", "couldn't", "didn't", "error", "doesn't answer", "not in time" }.Any(w => Text.Contains(w, StringComparison.OrdinalIgnoreCase));
    public string StepTime => Time.ToString("HH:mm:ss");
    /// <summary>The colour of the route the line is about (v0.2.5.2: it was violet for all of them).</summary>
    System.Windows.Media.Color LiveCol
    {
        get
        {
            var r = LiveTest.RouteOf(Text); for (int i = _run.Count - 1; r.Length == 0 && i >= 0; i--) r = LiveTest.RouteOf(_run[i].Text);
            return r.Length == 0 ? System.Windows.Media.Color.FromRgb(0xF4, 0xE3, 0xD7) : RouteColors.Of(r).Color;
        }
    }
    System.Windows.Media.Brush Tint(byte a) { var c = LiveCol; var b = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromArgb(a, c.R, c.G, c.B)); b.Freeze(); return b; }
    public System.Windows.Media.Brush LiveDot => Tint(255);
    public System.Windows.Media.Brush LiveBack => Tint(0x29);
    public System.Windows.Media.Brush LiveEdge => Tint(0x80);
    public System.Windows.Media.Brush LiveText { get { var c = LiveCol; byte L(byte v) => (byte)(v + (255 - v) * 0.6); var b = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(L(c.R), L(c.G), L(c.B))); b.Freeze(); return b; } }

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
        // What failed during a test is on its card; the red lines around the card only repeat it (v0.2.3).
        var tests = events.OfType<ResultItem>().Select(r => (from: r.Time.AddSeconds(-5 - (r.Data != null ? Proto.L(r.Data, "secs") : 0)), to: r.Time.AddSeconds(10))).ToList();
        foreach (var e in events)
        {
            if (e is InfoItem { IsFailed: true } f && tests.Any(t => f.Time >= t.from && f.Time <= t.to)) { f.Hidden = true; continue; }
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
    volatile bool _finished;
    /// <summary>Done, one way or the other: from now on it stands where it ended (v0.2.5.8).</summary>
    public bool Finished { get => _finished; set { bool was = _finished; _finished = value; if (value && !was) Peer.Settled(this); } }
    public volatile bool Ok;
    public long StartMs, EndMs;
    public volatile string Detail = "";
    public int Streams;
    /// <summary>Bytes already on the other side (skipped): counted in progress, not in speed.</summary>
    public long Skipped;
    public volatile string Route = "";
    public volatile bool Paused, Cancelled;
    public long PausedMs, PauseStart;
    /// <summary>The first byte ever, what was there before it, and the pauses up to the last break: the end counts the whole way (v0.2.5).</summary>
    public long FirstMs; long _firstSkipped, _pausedBefore; int _legs;
    /// <summary>Bytes start to move, for the first time or after a break.</summary>
    public void Begin()
    {
        _legs++;
        if (FirstMs == 0) { FirstMs = Proto.NowMs(); _firstSkipped = Interlocked.Read(ref Skipped); } else _pausedBefore += PausedMs;
        StartMs = Proto.NowMs(); PausedMs = 0; PauseStart = 0;
    }
    /// <summary>It's done: time and speed from the first byte to the last, breaks included.</summary>
    public void Whole(long ms = 0)
    {
        // One time per file (v0.2.5.4): what the other device says counts here too, whatever this one saw.
        if (ms > 0 && _legs < 2) { StartMs = EndMs - ms; PausedMs = 0; PauseStart = 0; return; }
        if (_legs < 2 || FirstMs == 0) return;
        Interlocked.Exchange(ref Skipped, _firstSkipped);
        if (ms > 0) { StartMs = EndMs - ms; PausedMs = 0; } else { StartMs = FirstMs; PausedMs += _pausedBefore; }
    }
    /// <summary>The first byte is here: setting up the link before it wasn't part of the file.</summary>
    public void FirstByte(long t) { if (_legs == 1) FirstMs = t; StartMs = t; PausedMs = 0; PauseStart = 0; }
    /// <summary>Saved files (receiver) or source files (sender).</summary>
    public List<string> Paths = new();
    /// <summary>Top folder of a received folder transfer.</summary>
    public string Folder = "";
    /// <summary>v0.2.2: being moved to this route right now ("Wi-Fi Direct"): paused by Velox for a few seconds, not by you.</summary>
    public volatile string Moving = "";
    /// <summary>Paused by somebody, not by Velox for a change of route: nothing waits for it (v0.2.5.2).</summary>
    public bool ByHand => Paused && Moving.Length == 0;
    /// <summary>When Resume was pressed (0: not waiting to go on after one).</summary>
    public long ResumedAt;
    /// <summary>The line about moving to another link ("Moved to Wi-Fi Direct · 12 → 58 MB/s") and what its button does.</summary>
    public volatile string MoveNote = "", MoveAct = "";
    /// <summary>A question about this file, on its card (v0.2.4).</summary>
    public volatile CardOffer? Offer;
    public bool HasOffer => Offer != null && !Finished;
    public string OfferText => Offer?.Text ?? "";
    public List<CardOffer.Choice>? OfferOptions => Offer?.Options;
    /// <summary>The link being set up for this transfer (to skip it), and that you skipped it.</summary>
    public volatile object? SetupRun;
    public volatile bool SkipSetup;
    /// <summary>One sample a second: time, bytes there (see Pace); and how long the streams waited for the network and the disk.</summary>
    public readonly LinkedList<(long t, long s, string r, bool odd)> Samples = new();
    /// <summary>From when on its speed says something about the link it's on (v0.2.5.3); how often its route changed, or it broke.</summary>
    public long SettleAt; public int Turns;
    /// <summary>What the router really did for this file before it moved (Mbit/s, v0.2.5.4): what a move gained is counted against that.</summary>
    public double RouterDid;
    /// <summary>The link that was set up for this file and came up at the first try: only then its start is a link's start.</summary>
    public volatile string StartFor = "";
    public long NetTicks, DiskTicks;
    /// <summary>The other device's streams waited this much of the time for its storage, in % (it says so every 10 s).</summary>
    public volatile int OtherDisk;
    public int DiskShare { get { long n = Interlocked.Read(ref NetTicks), d = Interlocked.Read(ref DiskTicks); return n + d <= 0 ? 0 : (int)(d * 100 / (n + d)); } }
    /// <summary>A storage (a memory card, say) held this file back, not the route (v0.2.4).</summary>
    public bool DiskSlow => DiskShare >= 25 || OtherDisk >= 25;
    public bool HasMoveNote => MoveNote.Length > 0;
    public string MoveLabel => MoveAct == "test" ? "Test" : Finished || !Mine ? "" : MoveAct == "skip" ? "Skip" : MoveAct == "back" ? "Back to router" : MoveAct.StartsWith("again:") ? $"Try {Named(MoveAct[6..])} again" : MoveAct.StartsWith("now:") ? "Try now" : "";
    /// <summary>"Try now" was clicked: the second round doesn't wait for its two minutes.</summary>
    public volatile bool TryNow;
    Peer? Who => Node.AllPeers().FirstOrDefault(x => x.Id == PeerId);
    string Named(string r) => Who?.NameOf(r) ?? Proto.RouteLabel(r);
    /// <summary>The route its data runs on, by the name it has with this device.</summary>
    public string Via => Named(Route);
    public bool HasMoveAct => MoveLabel.Length > 0;
    /// <summary>The files' names (the first 200), so the card can say what was sent.</summary>
    public List<string> Names = new();
    bool _showNames;
    public bool ShowNames { get => _showNames; set { _showNames = value; On(); On(nameof(NamesText)); On(nameof(NamesLabel)); } }
    public bool HasNames => Files > 1 && Names.Count > 0;
    public string NamesLabel => _showNames ? "Hide the files" : "Show the files";
    public string NamesText => !_showNames ? "" : string.Join("\n", Names.Take(30).Select(n => "•  " + n[(n.LastIndexOf('/') + 1)..])) + (Files > 30 ? $"\nand {Files - Math.Min(30, Names.Count)} more" : "");
    public bool IsMoving => Moving.Length > 0 && !Finished;

    readonly LinkedList<(long t, long s)> _samples = new();
    /// <summary>The speed over the last ~5 s (Mbit/s): what the card and "time left" show while it runs. The average is for the end.</summary>
    public double LiveMbps
    {
        get
        {
            if (Finished || StartMs == 0) return Mbps;
            lock (_samples)
            {
                long t = Proto.NowMs(), s = Shown;
                if (Paused) { _samples.Clear(); return 0; }
                if (_samples.Last is { } l && s < l.Value.s) _samples.Clear();
                if (_samples.Last == null || t - _samples.Last.Value.t >= 400) _samples.AddLast((t, s));
                while (_samples.Count > 2 && t - _samples.First!.Value.t > 5000) _samples.RemoveFirst();
                var a = _samples.First!.Value; long dt = t - a.t;
                return dt < 1500 ? Mbps : Math.Max(0, s - a.s) * 8.0 / dt / 1000.0;
            }
        }
    }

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
        else { if (PauseStart > 0) PausedMs += Proto.NowMs() - PauseStart; PauseStart = 0; Moving = ""; }
        Paused = on;
        if (!Finished) Status = on ? "Paused" : Mine ? "Sending" : "Receiving";
        On(nameof(PauseLabel)); On(nameof(CanPause)); On(nameof(Paused));
    }

    public bool Live => !Finished;
    public bool CanPause => !IsMoving && ((!Finished && (StartMs > 0 || Paused)) || CanContinue);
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
    public string RouteText => Route.Length == 0 ? "" : "via " + Via;

    public HorizontalAlignment Align => Mine ? HorizontalAlignment.Right : HorizontalAlignment.Left;
    public double Percent => Total > 0 ? Math.Clamp(Shown * 100.0 / Total, 0, 100) : (Finished ? 100 : 0);
    public string Summary => $"{Files} file{(Files == 1 ? "" : "s")} · {Fmt.Size(Total)} · {(IsMoving ? "Moving" : Status)}";
    public double Mbps
    {
        get
        {
            long ms = ActiveMs, sent = Math.Max(0, Shown - Interlocked.Read(ref Skipped));
            return ms < 300 || sent <= 0 ? 0 : sent * 8.0 / ms / 1000.0;
        }
    }
    /// <summary>A file wears the colour of the way it goes, and changes it when it moves (v0.2.5.3).</summary>
    public System.Windows.Media.Brush WayColor => Route.Length == 0 ? RouteColors.Yellow : RouteColors.Of(Route);
    public string SpeedText
    {
        get
        {
            if (StartMs == 0) return Finished && Ok && Skipped >= Total ? "100%" : "";
            // A tiny file is done before a speed means anything: "instant" instead of "0.0 MB/s".
            if (Finished && Ok && ActiveMs < 1000) return "100% · instant";
            var s = IsMoving ? $"{(int)Percent}% · Moving to {Moving}… (about 10 s)" : !Finished && Paused ? $"{(int)Percent}% · Paused at {Fmt.Size(Shown)}" : $"{(int)Percent}% · {Fmt.MB(LiveMbps)}";
            if (Finished) s += $" · {Fmt.Dur(ActiveMs)}";
            return s;
        }
    }
    public string DetailText
    {
        get
        {
            if (IsMoving) return "";
            if (!Finished && !Paused && StartMs > 0 && LiveMbps is > 0 and var live)
            {
                long left = Math.Max(0, Total - Shown);
                var eta = $"{Fmt.Size(left)} left · ~{Fmt.Dur((long)(left * 8.0 / (live * 1_000_000) * 1000))}";
                return Detail.Length > 0 ? eta + " · " + Detail : eta;
            }
            return Detail;
        }
    }
    public bool Failed => Finished && !Ok;
    public override void Refresh() => RaiseAll();

    /// <summary>The device this transfer is with.</summary>
    public string PeerId = "";
}

public sealed class Peer : Notify
{
    public Peer(string id) { Id = id; Events.CollectionChanged += (_, _) => { InfoItem.Fold(Events); ResultItem.Order(Events); }; }
    public string Id { get; }
    public volatile string Name = "Unknown";
    public volatile string Plat = "?";
    /// <summary>Addresses by route, learned from discovery and connections.</summary>
    public readonly System.Collections.Concurrent.ConcurrentDictionary<string, string> Addrs = new();
    public readonly System.Collections.Concurrent.ConcurrentDictionary<string, long> Seen = new();
    /// <summary>Set while an automatic route switch is active.</summary>
    public volatile string? RouteIp;
    volatile string? _activeRoute;
    public string? ActiveRoute { get => _activeRoute; set { _activeRoute = value; if (value == null) LinkMine = false; } }
    /// <summary>This device made the link that's open (its chat holds it), and this device made the pick (v0.2.4, see Visit).</summary>
    public volatile bool LinkMine, PickMine;
    /// <summary>Route picked by hand ("router", "hotspot", "direct"); null = Auto. Not saved: Auto after a restart.</summary>
    public volatile string? ManualRoute;
    public string RouteMode => ManualRoute == null ? "Auto" : NameOf(ManualRoute);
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
    /// <summary>The number the phone gave its group (v0.2.5.4): closing goes to that one, never to a newer group.</summary>
    public long LinkNo;
    public volatile string SentState = "";
    public volatile string? SentManual;
    /// <summary>When the pick by hand was made: after being apart, the newer one counts on both devices.</summary>
    public long ManualAt;
    /// <summary>Notes that happened while the other device was away: sent when it's back.</summary>
    public readonly System.Collections.Concurrent.ConcurrentQueue<string> PendingNotes = new();
    /// <summary>Test log lines the other device hasn't got yet.</summary>
    public readonly System.Collections.Concurrent.ConcurrentQueue<string> PendingLines = new();
    public long LastSeen;
    /// <summary>When the control connection was last lost (or the peer first seen).</summary>
    public long LostAt = Proto.NowMs();
    /// <summary>When the two last were connected over a router (v0.2.4): that's home for this pair.</summary>
    public long SharedAt;
    public volatile BeaconSeen? Bt;
    public bool BtNearby => Bt is { } b && Proto.NowMs() - b.At < 15_000;
    /// <summary>For the lists on the screen (v0.2.5.3): one missed signal doesn't make a device blink.</summary>
    public bool BtShown => Bt is { } b && Proto.NowMs() - b.At < 30_000;
    /// <summary>Heard over Bluetooth in the last minute: good enough to try (v0.2.5; signals get lost while the radio works).</summary>
    public bool BtHeard => Bt is { } b && Proto.NowMs() - b.At < 60_000;
    /// <summary>That Velox can carry one file over two links at once, and says which pieces it has when one of them dies (0.2.5).</summary>
    /// <summary>Who it's busy with right now, "" when it isn't (v0.2.5.5: only noted).</summary>
    public volatile string BusyWith = "";
    /// <summary>
    /// What [r] is called with this device (v0.2.5.5). With a phone, this PC joins the phone's network as ordinary Wi-Fi, so both ways are a
    /// hotspot, named by its host; real Wi-Fi Direct with a PC comes later.
    /// </summary>
    public string NameOf(string r) => Plat == "windows" ? Proto.RouteLabel(r) : r switch { "direct" => "Hotspot · phone hosts", "hotspot" => "Hotspot · PC hosts", Wfd.Key => "Wi-Fi Direct", _ => "Router" };
    /// <summary>The colour and the sign of [r] with this device.</summary>
    public string Shown(string r) => Plat != "windows" && r == "direct" ? "hotspot" : r;
    /// <summary>The number of the other device's newest request for a clean start.</summary>
    public volatile int CleanNo;
    public bool Lanes => Version.Length > 0 && !Logs.NewerThan("0.2.5", Version);
    public volatile ControlConn? Control;
    /// <summary>v0.2.2: this PC is closing the link itself right now: its end is no failure.</summary>
    public volatile bool Closing;
    /// <summary>"Moving to the router…" under the name, from the click until it's there.</summary>
    public volatile string Switching = "";
    /// <summary>The other PC is on a network cable (its speed in Mbit/s when known).</summary>
    public volatile bool Cable; public long CableMbps;
    /// <summary>The phone is moving between networks on purpose: the link is kept until this time.</summary>
    public long HoldUntil;

    // ---- the row in the device list (v0.2.2): the running transfer fills it, unseen things make it glow ----
    TransferItem? RowItem => Events.OfType<TransferItem>().LastOrDefault(x => x.StartMs > 0 && (!x.Finished || Proto.NowMs() - x.EndMs < 2500));
    /// <summary>A speed test fills the row too (v0.2.3), and vanishes the moment it ends: no sweep, no glow.</summary>
    bool RowTest => RowItem is not { Finished: false } && Race.TestingWith(this);
    public double RowScale => RowTest ? Race.Part : RowItem is { } x ? (x.Finished && x.Ok ? 1 : x.Percent / 100.0) : 0;
    public string RowState => RowTest ? "running" : RowItem is not { } x || x.Cancelled ? "none" : !x.Finished ? (x.Paused ? "paused" : "running")
        : x.Ok ? (Proto.NowMs() - x.EndMs < 800 ? "done" : "none") : "failed";
    public string RowPercent => RowItem is { Finished: false } x ? $"{(int)x.Percent}%" : "";
    public string LastRowState = "none";
    // Something is going on with it (v0.2.5.2): it stands first and its edge glows strongly, in the colour of the route.
    /// <summary>The route it goes over right now ("" not known yet); null: nothing is going on.</summary>
    string? BusyRoute => RowItem is { Finished: false, ByHand: false, StartMs: > 0 } x ? x.Route : RowTest ? LiveTest.Current ?? "" : null;
    /// <summary>Since when (0: not), and when it was last so: it goes back to its place a few seconds after the end.</summary>
    public long BusySince, BusyLast;
    public bool BusyNow { get; private set; }
    public System.Windows.Media.Brush? BusyBrush { get; private set; }
    public System.Windows.Media.Effects.Effect? BusyEffect { get; private set; }
    public System.Windows.Media.Effects.Effect? BusyWide { get; private set; }
    /// <summary>Looks again. True: its place in the list changed.</summary>
    public bool LookBusy()
    {
        var r = BusyRoute; long t = Proto.NowMs(), was = BusySince;
        if (r != null) { if (BusySince == 0) BusySince = t; BusyLast = t; } else if (BusySince > 0 && t - BusyLast > 4_000) BusySince = 0;
        var b = r == null ? null : r.Length == 0 ? RouteColors.Yellow : RouteColors.Of(r);
        if (BusyNow != (r != null) || r != null && !ReferenceEquals(b, BusyBrush))
        {
            BusyNow = r != null;
            if (b != null) { BusyBrush = b; System.Windows.Media.Effects.Effect G(double r) { var e = new System.Windows.Media.Effects.DropShadowEffect { Color = b.Color, BlurRadius = r, ShadowDepth = 0, Opacity = 1 }; e.Freeze(); return e; } BusyEffect = G(14); BusyWide = G(38); }
            On(nameof(BusyNow)); On(nameof(BusyBrush)); On(nameof(BusyEffect)); On(nameof(BusyWide));
        }
        return was > 0 != BusySince > 0;
    }
    /// <summary>The row's fill: ember up to where the transfer is (dimmed when paused, red for a moment when it stopped).</summary>
    public System.Windows.Media.Brush? RowFill
    {
        get
        {
            var (r, g, b, a) = RowState switch
            {
                "running" => (0xFF, 0x5A, 0x2E, 0x4C), "paused" => (0xFF, 0x5A, 0x2E, 0x24), "done" => (0xFF, 0x5A, 0x2E, 0x8C),
                "failed" => (0xE5, 0x32, 0x2B, 0x59), _ => (0, 0, 0, 0)
            };
            if (a == 0) return null;
            var c = System.Windows.Media.Color.FromArgb((byte)a, (byte)r, (byte)g, (byte)b);
            double x = Math.Clamp(RowScale, 0, 1);
            if (x >= 0.999) { var s = new System.Windows.Media.SolidColorBrush(c); s.Freeze(); return s; }
            var none = System.Windows.Media.Color.FromArgb(0, c.R, c.G, c.B);
            var br = new System.Windows.Media.LinearGradientBrush { StartPoint = new Point(0, 0), EndPoint = new Point(1, 0) };
            br.GradientStops.Add(new(c, 0)); br.GradientStops.Add(new(c, x)); br.GradientStops.Add(new(none, x)); br.GradientStops.Add(new(none, 1));
            br.Freeze();
            return br;
        }
    }
    /// <summary>Offline devices fold away behind one line, which sits above the first of them (set by the window).</summary>
    public static bool ShowOffline;
    public bool InList { get; set; } = true;
    public string FoldText { get; set; } = "";
    public string FoldNew { get; set; } = "";
    public bool HasFold => FoldText.Length > 0;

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
            return new[] { "router", Wfd.Key, "direct", "hotspot", "bluetooth" }.Where(s.Contains).ToArray();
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
    /// <summary>Its best speeds with anybody (see Auto.Card).</summary>
    public volatile JsonObject? AutoCard;
    /// <summary>"Stay on the router" was answered: not asked again until the next visit.</summary>
    public volatile bool StayPicked;
    /// <summary>Calls to it that failed in a row, when that was said last, and when the router was found to be stuck.</summary>
    public int DialFails; public long DialSaid, StuckAt, RenewedAt;
    /// <summary>It has real Wi-Fi Direct with a PC, switched on (see Wfd).</summary>
    public volatile bool HasWfd;
    /// <summary>The router passes nothing between the two, and nothing has got through since.</summary>
    public bool Stuck => StuckAt > 0 && Proto.NowMs() - StuckAt < 300_000;
    /// <summary>The last test lines sent, for after a reconnect: one written into a dying connection counts as sent.</summary>
    public readonly System.Collections.Concurrent.ConcurrentQueue<(long at, string line)> SentLines = new();
    /// <summary>This PC is connected to the phone's own hotspot: the "router" is the phone itself.</summary>
    public bool ViaItsHotspot => ApIp.Length > 0 && Control?.C.RemoteIp == ApIp;
    /// <summary>The route's name for people: "RM11's hotspot" instead of "Router" when the router is the phone.</summary>
    public string RouteName => ViaItsHotspot && Route == "router" ? $"{Name}'s hotspot" : NameOf(Route);
    public bool Visible => Online || BtShown;
    /// <summary>v0.2.0: found over Bluetooth only counts as online too (the green dot, the Bluetooth mark).</summary>
    public bool Reachable => Online || BtShown;
    public bool Online => Control != null || Proto.NowMs() - Interlocked.Read(ref LastSeen) < 8000;
    public string DisplayName => Name;
    public string Glyph => Plat == "windows" ? "" : "";
    public bool HasRouter => Paths.Contains("router");
    public bool OnWfd => Paths.Contains(Wfd.Key);
    /// <summary>Whoever hosts it (v0.2.5.6: a phone's was drawn as Wi-Fi Direct).</summary>
    public bool HasHotspot => Paths.Contains("hotspot") || Paths.Contains("direct");
    public bool HasBluetooth => Paths.Contains("bluetooth");
    public bool CanBtConnect => Control == null && !Online && BtNearby && Plat == "android";
    // Plain words: the route in use, and whether it's your pick or Auto's (the address is in the tooltip).
    public string StatusText => Switching.Length > 0 ? Switching : (Online || BtShown) && Trust.State(this) is { Length: > 0 } st ? $"{st} · asks when you start" : Control != null
        ? ManualRoute == null ? $"Online · {RouteName} (Auto)"
          : ManualRoute == Route ? $"Online · {RouteName} (chosen)"
          : RouteSwitch.WaitingForWifi.ContainsKey(Id) ? $"No route right now · {NameOf(ManualRoute)} waits for this PC's Wi-Fi"
          : $"Online · {RouteName} now · {NameOf(ManualRoute)} chosen"
        : Online ? "Connecting…"
        : BtShown ? "Online over Bluetooth · " + Beacon.Describe(this) : "Offline";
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
            // A running transfer: what, how far, how fast, how long (the row fills with it).
            if (RowItem is { Finished: false } run)
            {
                if (run.IsMoving) return $"Moving to {run.Moving}…";
                if (run.Paused) return $"Paused · {(int)run.Percent} % · {run.Title}";
                var v = run.LiveMbps;
                var left = v > 0 ? $" · {System.Text.RegularExpressions.Regex.Replace(Fmt.Dur((long)(Math.Max(0, run.Total - run.Shown) * 8.0 / (v * 1000))), @"\.\d s$", " s")} left" : "";
                return $"{(run.Mine ? "Sending" : "Receiving")} {(run.Files == 1 ? run.Title : $"{run.Files} files")} · {(int)run.Percent} % · {Fmt.MB(v)}{left}";
            }
            if (RowTest) return (Race.Running ? "Running a speed test" : "Speed test running") + (Race.LeftText.Length > 0 ? " · " + Race.LeftText : "");
            // The last file or message, or a question that holds something up. Never a speed test's result or a route
            // question (v0.2.3): the route is said once, by the icons below.
            if (JoinWait.PeerId == Id) return "Waiting for it to join " + (JoinWait.Ssid ?? "the hotspot");
            // Forgotten, or never met (v0.2.5.1): said in the row, so nobody wonders why it asks.
            if (Unread == 0 && Visible && Trust.State(this) is { Length: > 0 } st) return st;
            var e = Events.LastOrDefault(x => x is TextItem or TransferItem or ResumeItem or RouteAskItem);
            // One line only: the first line of a long message (the list never grows with it).
            static string One(string t) { var l = t.Split('\n')[0].TrimEnd('\r'); return l.Length > 120 ? l[..120] : l; }
            return (Unread > 1 ? $"{Unread} new · " : "") + One(e switch
            {
                TextItem t => (t.Mine ? "You: " : "") + t.Text,
                TransferItem x => (x.Mine ? "You: " : "") + x.Title + " · " + x.Status,
                RouteAskItem => "Waits for your answer",
                ResumeItem q => q.Text,
                _ => Control != null ? $"Online · {RouteName}" : Online ? "Online"
                    : BtShown ? "Online · Bluetooth" : LastSeenText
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
        // What's running stays at the very bottom (v0.2.5.8): everything else comes in above it.
        Ui.Run(() => { if (e is TransferItem { Finished: false }) Events.Add(e); else Events.Insert(Tail(e), e); RaiseAll(); History.Changed(this); });
    }
    /// <summary>Where the files begin that are still running at the end of the chat.</summary>
    int Tail(EventItem e) { int k = Events.Count; while (k > 0 && !ReferenceEquals(Events[k - 1], e) && Events[k - 1] is TransferItem { Finished: false }) k--; return k; }
    /// <summary>The place of a file is where it ended, not where it began (the owner's rule, 2 January): who ended first stands first, on both devices.</summary>
    internal static void Settled(TransferItem x) => Ui.Run(() =>
    {
        foreach (var p in Node.AllPeers())
        {
            int at = p.Events.IndexOf(x); if (at < 0) continue;
            x.Time = DateTime.Now; int k = p.Events.Count; while (k > 0 && k - 1 != at && p.Events[k - 1] is TransferItem { Finished: false }) k--;
            if (k - 1 > at) p.Events.Move(at, k - 1);
            x.RaiseAll(); History.Changed(p); return;
        }
    });
    /// <summary>Moves a card to the end of its chat (a continued transfer): one card, now the newest thing there.</summary>
    public void ToBottom(TransferItem x) => Ui.Run(() =>
    {
        x.Time = DateTime.Now;
        int at = Events.IndexOf(x);
        if (at >= 0 && at < Events.Count - 1) Events.Move(at, Events.Count - 1);
        x.RaiseAll(); History.Changed(this);
    });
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
    /// <summary>Its route is settled for this transfer (moved, or tried and failed): no second round by itself.</summary>
    public volatile bool Settled;
    /// <summary>Broken links in a row without real progress in between, and where it was at the last one.</summary>
    public int Breaks; public long BreakAt;
    /// <summary>All of them, never counted back.</summary>
    public volatile int Cuts;
    /// <summary>Offers accepted so far: from the second on, "it's all there" means delivered.</summary>
    public int Tries;
    /// <summary>When it was sent off: who came first goes first, on both devices (v0.2.5.4).</summary>
    long _at = Proto.NowMs();
    public long At { get => Volatile.Read(ref _at); set => Volatile.Write(ref _at, value); }
    /// <summary>A fresh test says the router and the other route are about the same: one slow look isn't enough to move.</summary>
    public volatile bool Same;
    /// <summary>Velox took it back to the router itself: that's no lost link. Again: how often Auto has looked again.</summary>
    public volatile bool Home, Watched; public volatile int Again, CutsSeen;
    public string Title { get; }
    public List<Src> Items { get; }
    public TransferItem Ev { get; }
}

/// <summary>One item to send. Path is relative with '/' separators.</summary>
public sealed record Src(string Path, long Size, long Mtime, long Ctime, bool Dir, string? Full);

public static class Fmt
{
    public static string N(double d) => d >= 100 ? d.ToString("0") : d.ToString("0.0");
    /// <summary>A test's number on the screen (v0.2.5.5): whole, under 10 with one decimal. The log keeps the decimals.</summary>
    public static string Short(double mbs) => mbs >= 9.95 ? mbs.ToString("0") : mbs.ToString("0.0");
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
        // 1 MB is 1,000,000 bytes, like the speeds: who divides gets what the card says (v0.2.4).
        >= 1_000_000_000L => $"{b / 1e9:0.00} GB",
        >= 1_000_000L => $"{b / 1e6:0.0} MB",
        >= 1_000L => $"{b / 1e3:0} KB",
        _ => $"{b} B"
    };
}

public sealed record BeaconSeen(long At, ulong Address, string Plat, int Routes, string Prefix, string Name, string Ssid, int Ver = 2);
