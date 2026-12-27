using System.Text.RegularExpressions;
using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>One route during or after a test, as the speed panel shows it.</summary>
public sealed class LegState
{
    public string Route = "";
    /// <summary>next · running · done · failed</summary>
    public string State = "next";
    /// <summary>MB/s: Up = PC → phone (this PC's upload), Down = phone → PC.</summary>
    public double Up, Down;
    public string Why = "";
    public readonly List<string> Lines = new();
}

/// <summary>
/// Follows a speed test from its log lines (the same lines both devices see), so the panel can show each route
/// live: its state, its result, and its own lines under it. v0.1.24.
/// </summary>
public static class LiveTest
{
    public static readonly Dictionary<string, LegState> Legs = new();
    public static string? Current;
    public static volatile bool Active;
    public static long EndedAt;
    public static readonly object L = new();

    static readonly Regex Div = new(@"━ Test \d+", RegexOptions.Compiled);
    static readonly Regex RouteStart = new(@"Route \d+/\d+: (Router|Wi-Fi Direct|PC hotspot|Hotspot)", RegexOptions.Compiled);
    static readonly Regex Result = new(@"(?:^|: )(Router|Wi-Fi Direct|PC hotspot|Hotspot)(?: \([^)]*\))?: up ([\d.]+) MB/s / down ([\d.]+) MB/s", RegexOptions.Compiled);
    static readonly Regex Fail = new(@"(?:^|: )(Router|Wi-Fi Direct|PC hotspot|Hotspot)(?: \([^)]*\))?: (?:didn't work|skipped|impossible result thrown out) \((.*)\)(?: · [^()]*)?\s*$", RegexOptions.Compiled);
    static readonly Regex Streams = new(@" · \d+ streams|\s*\(best with \d+ streams\)", RegexOptions.Compiled);

    public static string Key(string label) => label switch { "Router" => "router", "Wi-Fi Direct" => "direct", _ => "hotspot" };

    /// <summary>The route a line is about, from its words ("" when none).</summary>
    public static string RouteOf(string s)
    {
        if (s.Contains("as a hotspot")) return "hotspot";       // a phone's group used as one (v0.2.5.2)
        if (s.Contains("Wi-Fi Direct") || s.Contains("DIRECT-") || s.Contains("group")) return "direct";
        if (s.Contains("otspot") || s.Contains("_HS") || s.Contains("192.168.137.")) return "hotspot";
        if (s.Contains("Router") || s.Contains("router")) return "router";
        return "";
    }

    /// <summary>A line as people see it: no stream counts (the debug log keeps them).</summary>
    public static string? Clean(string s)
    {
        if (s.Contains("on average:") || s.Contains("streams: ")) return null;
        return Streams.Replace(s, "");
    }

    public static bool Failed(string s) => new[] { "failed", "couldn't", "didn't", "error", "doesn't answer", "not in time", "ran out" }.Any(w => s.Contains(w, StringComparison.OrdinalIgnoreCase));

    static readonly Regex UpDown = new(@"up ([\d.]+) MB/s / down ([\d.]+) MB/s", RegexOptions.Compiled);
    /// <summary>
    /// No "up" and "down" on any screen or in any log (v0.2.5): the devices' names instead. What travels between the devices
    /// stays as it was, since both read their numbers out of it.
    /// </summary>
    public static string Named(string s)
    {
        if (!s.Contains("up ") && !s.Contains("upload")) return s;
        var o = (Race.With ?? Race.TestPeer ?? Race.LastPeer)?.Name ?? "the other device"; var me = Node.MyName;
        // Measured by the other PC: "up" is its way to this one.
        var (a, b) = Race.RemoteWith != null && !Race.Running ? (o, me) : (me, o);
        return UpDown.Replace(s, m => $"{a} → {b} {m.Groups[1].Value} MB/s · back {m.Groups[2].Value} MB/s").Replace("measuring upload, then download", $"measuring {a} → {b}, then back");
    }
    static readonly Regex Head = new(@"^(Router|Wi-Fi Direct|PC hotspot|Hotspot)(: | · )", RegexOptions.Compiled);
    /// <summary>Under a route's own heading its name isn't said again.</summary>
    public static string Under(string l) { l = Head.Replace(l, ""); return l.Length > 0 ? char.ToUpper(l[0]) + l[1..] : l; }

    public static void Begin()
    {
        lock (L)
        {
            Legs.Clear();
            foreach (var r in Race.All) Legs[r] = new LegState { Route = r };
            Current = null; Active = true;
        }
    }

    public static void End() { lock (L) { Active = false; Current = null; EndedAt = Proto.NowMs(); } }

    public static void Feed(string raw, string? shown = null)
    {
        if (Div.IsMatch(raw)) { Begin(); return; }
        if (!Active) return;
        lock (L)
        {
            var m = RouteStart.Match(raw);
            if (m.Success) { Current = Key(m.Groups[1].Value); if (Legs.TryGetValue(Current, out var l0)) l0.State = "running"; return; }
            m = Result.Match(raw);
            if (m.Success && Legs.TryGetValue(Key(m.Groups[1].Value), out var l1))
            {
                double.TryParse(m.Groups[2].Value, System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out l1.Up);
                double.TryParse(m.Groups[3].Value, System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out l1.Down);
                l1.State = "done";
                return;
            }
            m = Fail.Match(raw);
            if (m.Success && Legs.TryGetValue(Key(m.Groups[1].Value), out var l2)) { l2.State = "failed"; l2.Why = (m.Value.Contains("impossible result") ? "impossible result thrown out: " : m.Value.Contains(": skipped (") ? "skipped: " : "") + m.Groups[2].Value; return; }
            if (raw.StartsWith("Best:") || raw.Contains("Race finished") || raw.Contains("Speed test finished") || raw.Contains("Done: ")) { End(); return; }
            if (Clean(raw) == null) return;
            var c = Clean(shown ?? raw);
            if (c == null) return;
            var key = Current ?? RouteOf(c);
            if (key.Length > 0 && Legs.TryGetValue(key, out var l3)) { l3.Lines.Add(c); while (l3.Lines.Count > 6) l3.Lines.RemoveAt(0); }
        }
    }
}

/// <summary>What "fastest" means, set in Speed tests (synced across the pair): stable · avg · max.</summary>
public static class FastMetric
{
    public static string Mode => Settings.Get("fast_metric", "stable");
    public static string Label(string m) => m switch { "avg" => "Average", "max" => "Highest speed", _ => "Most stable" };
    /// <summary>The score that ranks a route (any unit): stable = its slower direction, avg = the mean, max = the faster.</summary>
    public static double Score(double up, double down, string? mode = null) => (mode ?? Mode) switch
    {
        "avg" => (up + down) / 2,
        "max" => Math.Max(up, down),
        _ => up > 0 && down > 0 ? Math.Min(up, down) : Math.Max(up, down),
    };

    /// <summary>The choice changed (here or on the other device): the panel redraws.</summary>
    public static event Action? Changed;
    public static long At => long.TryParse(Settings.Get("fast_metric_at"), out var a) ? a : 0;

    /// <summary>A device connected with a choice made later than ours: take it, quietly.</summary>
    public static void Adopt(string m, long at)
    {
        if (m is not ("stable" or "avg" or "max")) return;
        Settings.Set("fast_metric", m); Settings.Set("fast_metric_at", at.ToString());
        Dbg.Log("pc", $"fastest route means {Label(m)} (set on the other device)");
        Changed?.Invoke();
    }

    /// <summary>Set here (and tell the other device: the golden rule).</summary>
    public static void Set(string m, Peer? from = null)
    {
        if (m is not ("stable" or "avg" or "max")) return;
        if (Mode == m) return;
        Settings.Set("fast_metric", m); Settings.Set("fast_metric_at", Proto.NowMs().ToString());
        foreach (var p in Node.AllPeers())
        {
            if (p == from) { p.Add(new InfoItem($"Fastest route now means: {Label(m)} · set on {p.Name}")); continue; }
            Node.Send(p, Proto.Obj(("t", "pref_sync"), ("key", "fast_metric"), ("value", m)));
        }
        Node.Publish();
        Changed?.Invoke();
    }
}

/// <summary>Each route's colour (v0.1.24): Router teal, Wi-Fi Direct violet, Hotspot deep orange; yellow = fastest.</summary>
public static class RouteColors
{
    static System.Windows.Media.SolidColorBrush B(byte a, byte r, byte g, byte b)
    {
        var x = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromArgb(a, r, g, b)); x.Freeze(); return x;
    }
    public static readonly System.Windows.Media.SolidColorBrush Router = B(255, 0x2D, 0xD4, 0xC4), Direct = B(255, 0xB7, 0x9C, 0xFF), Hotspot = B(255, 0xF2, 0x6B, 0x1D);
    public static readonly System.Windows.Media.SolidColorBrush RouterTint = B(36, 0x2D, 0xD4, 0xC4), DirectTint = B(41, 0xB7, 0x9C, 0xFF), HotspotTint = B(41, 0xF2, 0x6B, 0x1D);
    /// <summary>For small text in the log: a little lighter, so it reads easily on the dark panel.</summary>
    public static readonly System.Windows.Media.SolidColorBrush RouterText = B(255, 0x5E, 0xE6, 0xD8), DirectText = B(255, 0xC9, 0xB5, 0xFF), HotspotText = B(255, 0xFF, 0x8F, 0x4D);
    public static readonly System.Windows.Media.SolidColorBrush Yellow = B(255, 0xFF, 0xD2, 0x1A), Plain = B(255, 0xF4, 0xF2, 0xEC), Low = B(255, 0xB8, 0xAD, 0xA8), Problem = B(255, 0xFF, 0x8F, 0x80), NoRoute = B(128, 0xFF, 0xC2, 0xA8), Pale = B(255, 0xC9, 0xC4, 0xBC), Dark = B(255, 0x1A, 0x0E, 0x06);
    public static System.Windows.Media.SolidColorBrush Of(string route) => route switch { "router" => Router, "direct" => Direct, _ => Hotspot };
    public static System.Windows.Media.SolidColorBrush TextOf(string route) => route switch { "router" => RouterText, "direct" => DirectText, "hotspot" => HotspotText, _ => Pale };
    public static System.Windows.Media.SolidColorBrush TintOf(string route) => route switch { "router" => RouterTint, "direct" => DirectTint, _ => HotspotTint };
}

/// <summary>One line of the full log: when, about which route, what.</summary>
public sealed class SpeedLine
{
    public SpeedLine(string text)
    {
        Text = text; Time = DateTime.Now.ToString("HH:mm:ss"); var r = LiveTest.RouteOf(text);
        Dot = r.Length == 0 ? RouteColors.NoRoute : RouteColors.Of(r);
        Brush = LiveTest.Failed(text) ? RouteColors.Problem : text.Contains("Fastest") || text.Contains("FASTEST") || text.StartsWith("Best:") ? RouteColors.Yellow : text.Contains("━") ? RouteColors.Low : RouteColors.TextOf(r);
    }
    public string Text { get; } public string Time { get; }
    public System.Windows.Media.Brush Dot { get; } public System.Windows.Media.Brush Brush { get; }
}
