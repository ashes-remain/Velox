using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>
/// Auto (v0.2.4), the whole of it in four steps:
///  1. Start now: on the link that's open with this device, else on the router.
///  2. The fastest route is known? Take it right away. Not known? Give this one 5 seconds and look.
///  3. It costs nobody anything: do it. It costs somebody the internet: ask.
///  4. Anything goes wrong: back to the router, and the file goes on.
/// Everything below only fills in numbers, and they all stand here (the phone has the same ones in Auto.kt).
/// </summary>
public static class Auto
{
    /// <summary>How long a route may show what it can do, and up to 5 s more until two looks in a row say about the same (v0.2.5.3).</summary>
    public const int LookMs = 5_000, MoreMs = 5_000;
    /// <summary>Two looks this close are the same.</summary>
    public const double Close = 1.1;
    /// <summary>One look can be a burst (27 Dec: 20 MB/s read, 14.6 done): the lower of two that agree, or null: look again.</summary>
    public static double? Settled(List<double> looks) { if (looks.Count < 2) return null; double a = looks[^2], b = looks[^1]; return Math.Min(a, b) > 0 && Math.Max(a, b) <= Math.Min(a, b) * Close ? Math.Min(a, b) : null; }
    /// <summary>Mbit/s. Under 30 MB/s on the router: a direct link is faster, known or not. From 50 MB/s on only big savings count.</summary>
    public const double Slow = 240, Fine = 400;
    /// <summary>Seconds the whole file has to save, setup included; leaving a slow link is only for files that still need AskMinS.</summary>
    public const double SaveFree = 5, SaveFreeFine = 120, AskMinS = 30;
    /// <summary>Less than 15 % apart is the same.</summary>
    public const double Equal = 1.15;
    /// <summary>The fast link has this long before the router starts carrying the file.</summary>
    public const int ReadyMs = 5_000;
    /// <summary>Without a history, a test is offered first from here on.</summary>
    public const long TestFirst = 15L << 30;
    const long Day = 86_400_000L;

    // ---------------- the rule itself ----------------
    /// <summary>
    /// [v]: the router's speed, [m]: the other route's (0: nobody knows), both Mbit/s; [left] bytes; [cost]: somebody loses
    /// the internet or has to tap; [setupS]: how long the link takes. "go", "ask" or "stay".
    /// </summary>
    public static string Decide(double v, long left, double m, bool cost, double setupS)
    {
        if (v <= 0 || left <= 0) return "stay";
        // Under 30 MB/s a direct link is tried without knowing: it never does less than that unless something is broken.
        double other = m > 0 ? m : v < Slow ? Slow : 0;
        if (other <= 0 || other < v * Equal) return "stay";
        double s = Saves(v, left, other, setupS);
        if (s < (v < Fine ? SaveFree : SaveFreeFine)) return "stay";
        return !cost ? "go" : s >= SaveAsk && s >= Secs(left, v) / 4 ? "ask" : "stay";
    }
    /// <summary>A way that costs somebody the internet, or a tap, is only worth a question from here on (v0.2.5.2): this many seconds, and a quarter of the time.</summary>
    public const double SaveAsk = 30;
    /// <summary>With a phone, Wi-Fi Direct (this PC goes offline) is only offered next to the hotspot (nobody does) when it's about twice as fast.</summary>
    public const double Twice = 1.9;
    static double Secs(long left, double v) => left * 8.0 / (v * 1e6);
    /// <summary>[c] costs somebody something, [w] doesn't: is [c] so much faster that it's the one to offer?</summary>
    public static bool Clearly(long left, Way c, Way w) { double tw = Secs(left, w.Mbps) + w.SetupS, tc = Secs(left, c.Mbps) + c.SetupS; return c.Mbps > 0 && (w.Mbps <= 0 || tw - tc >= SaveAsk && tc <= tw * 0.75); }

    // ---------------- the start of a link ----------------
    /// <summary>
    /// What a link costs before it's at full speed, in seconds (v0.2.5.2): making it, and the slow first seconds. Kept apart from
    /// its speed, or a short file makes a fast link look slow.
    /// </summary>
    public static double Start(Peer p, string route) =>
        double.TryParse(Settings.Get($"aus_{p.Id}_{route}"), System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out var s) && s > 0 ? s : route switch { "router" => 1, "direct" => 8, _ => p.Plat == "windows" ? 12 : 10 };
    public static void NoteStart(Peer p, string route, double secs)
    {
        if (route is "router" or "" || secs < 0) return;
        Settings.Set($"aus_{p.Id}_{route}", ((Start(p, route) + Math.Clamp(secs, 2, 30)) / 2).ToString("0.0", System.Globalization.CultureInfo.InvariantCulture));
    }
    /// <summary>"A 1 GB file: about 25 s", or both ways when they differ: what a file gets, setting up and starting included.</summary>
    public static string Gigabyte(Peer p, string route, double outMbps, double inMbps)
    {
        double T(double m) => m <= 0 ? 0 : 8e9 / (m * 1e6) + Start(p, route);
        double a = T(outMbps), b = T(inMbps);
        return a <= 0 && b <= 0 ? "" : a <= 0 || b <= 0 ? $"A 1 GB file: about {Time(Math.Max(a, b))}" : Math.Max(a, b) < Math.Min(a, b) * 1.15 ? $"A 1 GB file: about {Time((a + b) / 2)}" : $"A 1 GB file: about {Time(a)}, back {Time(b)}";
    }
    public static double Saves(double v, long left, double m, double setupS) => v <= 0 || m <= 0 ? 0 : left * 8.0 / (v * 1e6) - left * 8.0 / (m * 1e6) - setupS;

    // ---------------- what's known, and only here: this network, this channel ----------------
    static volatile string _last = "";
    /// <summary>The router's name and channel. While this PC is on a link of Velox's: the ones it came from.</summary>
    public static string Place()
    {
        if (_last.Length == 0 || !Node.AllPeers().Any(x => x.ActiveRoute != null))
        {
            var w = Wlan.Current();
            if (w is { } c && !c.Profile.Contains("DIRECT-")) _last = $"{c.Profile}|{c.Channel}"; else if (w == null && Lan.HasCable()) _last = "cable";
        }
        return _last.Length == 0 ? "none" : _last;
    }
    static JsonObject Load(string k) { try { return JsonNode.Parse(Settings.Get(k, "{}")) as JsonObject ?? new(); } catch { return new(); } }
    static string Key(Peer p) => "auh_" + p.Id;
    static string Slot(string route, bool outward) => $"{Place()}|{route}|{(outward ? "out" : "in")}";
    static readonly object L = new();

    /// <summary>How much a result counts (v0.2.5.3): a first look only where nothing is known; a short file half; a test, or a file with 10 s at full speed, all of it.</summary>
    public enum Say { Gap, Half, All }
    /// <summary>On the router's channel, or beside it (then a radio jumps between two): two speeds, kept apart (v0.2.5.3).</summary>
    static string Side(string route, int freq)
    {
        if (route == "router" || freq <= 0 || !int.TryParse(Place().Split('|')[^1], out var ch)) return "";
        return Race.ChanOf(freq) == ch ? "~same" : "~hop";
    }
    /// <summary>A result: [outward] this PC → the other, [freq] the link's channel (0: not known).</summary>
    public static void Note(Peer p, string route, bool outward, double mbps, Say say = Say.All, int freq = 0)
    {
        if (mbps <= 0 || route == Wfd.Key || Place() == "none") return;
        if (route != "router") Bad.Works(p, route);
        if (say == Say.Gap && Know(p, route, outward) > 0) return;
        lock (L)
        {
            var h = Load(Key(p)); var s = Slot(route + Side(route, freq), outward);
            double old = h[s] is JsonObject o && Proto.NowMs() - Proto.L(o, "at") < 7 * Day ? Proto.D(o, "m") : 0;
            double m = say != Say.Half || old <= 0 ? mbps : (old + mbps) / 2;
            h[s] = Proto.Obj(("m", m), ("at", Proto.NowMs()));
            Settings.Set(Key(p), h.ToJsonString());
            // This PC's own best per partner: what it can do with somebody it never met.
            if (route != "router")
            {
                var b = Load("aub"); var k = $"{route}|{(outward ? "out" : "in")}"; var by = b[k] as JsonObject ?? new JsonObject();
                by[p.Id.Length > 8 ? p.Id[..8] : p.Id] = m; b[k] = by.DeepClone(); Settings.Set("aub", b.ToJsonString());
            }
        }
    }

    /// <summary>A test's results, turned so that "out" is this PC → the other. </summary>
    public static void Learn(Peer p, JsonObject? data)
    {
        if (data?["routes"] is not JsonArray a) return;
        foreach (var o in a.OfType<JsonObject>().Where(o => Proto.B(o, "ok")))
            // Not steady: trusted half as much (v0.2.5.5).
            foreach (var k in new[] { "out", "in" }) Note(p, Proto.S(o, "route"), k == "out", Proto.D(o, k), Proto.S(o, "odd_" + k).Length > 0 ? Say.Half : Say.All, Proto.I(o, "freq"));
        Settings.Set("tested_" + p.Id, "1");
    }
    public static bool Tested(Peer p) => Settings.Get("tested_" + p.Id).Length > 0;

    /// <summary>What [route] did between these two, here, in this direction; 0: not known (yet). A router result is good for an hour, the others for 7 days.</summary>
    public static double Know(Peer p, string route, bool outward)
    {
        var h = Load(Key(p)); long age = route == "router" ? 3_600_000L : 7 * Day;
        JsonObject? At(string side) => h[Slot(route + side, outward)] is JsonObject o && Proto.NowMs() - Proto.L(o, "at") < age ? o : null;
        if (route == "router") return At("") is { } r ? Proto.D(r, "m") : 0;
        // A phone's group goes onto the router's channel wherever that's allowed; else the newest result counts.
        int ch = int.TryParse(Place().Split('|')[^1], out var c) ? c : 0;
        var b = (route == "direct" && ch is >= 36 and <= 48 or >= 149 and <= 165 ? At("~same") : null) ?? new[] { At(""), At("~same"), At("~hop") }.Where(x => x != null).OrderByDescending(x => Proto.L(x!, "at")).FirstOrDefault();
        return b == null ? 0 : Proto.D(b, "m");
    }
    public static void Forget(Peer p) { Bad.Forget(p); foreach (var k in new[] { "auh_", "aud_", "hs_hand_", "always_", "tested_", "autotest_" }) Settings.Set(k + p.Id, ""); foreach (var r in new[] { "direct", "hotspot" }) Settings.Set($"aus_{p.Id}_{r}", ""); }

    /// <summary>Told to the other device in the hello: this PC's best per route and direction, with how many partners, and its fastest link.</summary>
    public static JsonObject Card()
    {
        var b = Load("aub"); var best = new JsonObject();
        foreach (var (k, v) in b) if (v is JsonObject by && by.Count > 0) best[k] = Proto.Obj(("m", by.Max(x => { try { return x.Value!.GetValue<double>(); } catch { return 0; } })), ("n", by.Count));
        return Proto.Obj(("best", best), ("link", MaxLink()));
    }
    /// <summary>The fastest link this PC's Wi-Fi has had on 5/6 GHz (its link to the router right now can be far lower).</summary>
    static int MaxLink()
    {
        int top = Settings.GetInt("maxlink", 866);
        if (Wlan.Current() is { Channel: > 14 } w && w.RxMbps > top) { top = (int)w.RxMbps; Settings.SetInt("maxlink", top); }
        return Wlan.HasWifi() ? top : 0;
    }
    /// <summary>One side's part of a guess: its best with others, a limit only from two partners on; else about 60 % of its fastest link.</summary>
    static double Side(JsonObject? c, string k)
    {
        if (c == null) return 0;
        var b = (c["best"] as JsonObject)?[k] as JsonObject; double m = b == null ? 0 : Proto.D(b, "m");
        return b != null && Proto.I(b, "n") >= 2 ? m : Math.Max(m, Proto.I(c, "link") * 0.6);
    }
    /// <summary>Never measured here: the lower of what the two can do.</summary>
    static double Guess(Peer p, string route, bool outward)
    {
        double a = Side(Card(), $"{route}|{(outward ? "out" : "in")}"), b = Side(p.AutoCard, $"{route}|{(outward ? "in" : "out")}");
        return a > 0 && b > 0 ? Math.Min(a, b) : 0;
    }

    // ---------------- which route ----------------
    public sealed record Way(string Route, double Mbps, bool Known, bool Cost, double SetupS);

    public static bool Always(Peer p) => Settings.Get("always_" + p.Id) == "1";
    /// <summary>"Always": this PC may go offline for a file without being asked (until "Clear preferences").</summary>
    public static void SetAlways(Peer p, bool on, bool tell = true) { Settings.Set("always_" + p.Id, on ? "1" : ""); if (tell) Node.Send(p, Proto.Obj(("t", "always"), ("on", on))); }

    /// <summary>Every other way than the router for a file. [skip]: a route that has just shown it's no good.</summary>
    static List<Way> Ways(Peer p, bool outward, string skip)
    {
        var l = new List<Way>();
        if (!Wlan.HasWifi() || Hotspot.RadioOff()) return l;
        bool Open(string r)
        {
            if (skip == r) return false;
            if (Bad.News(p, r) is not { } bad) return true;
            if (Know(p, r, outward) > 0) Dbg.Log("auto", $"{p.NameOf(r)} with {p.Name} is left out: {bad}");
            return false;
        }
        if (p.Plat == "windows")
        {
            // The joining PC has to leave the router.
            if (Open("hotspot")) { double h = Know(p, "hotspot", outward); l.Add(new Way("hotspot", h > 0 ? h : Guess(p, "hotspot", outward), h > 0, !ByItself(p, "hotspot"), Start(p, "hotspot"))); }
            return l;
        }
        if (Open("direct")) { double d = Know(p, "direct", outward); l.Add(new Way("direct", d > 0 ? d : Guess(p, "direct", outward), d > 0, !ByItself(p, "direct"), Start(p, "direct"))); }
        // It comes right after the router (the owner's rule, 27 Dec), also when it was never measured: nobody loses the internet.
        if (Open("hotspot")) { double h = Know(p, "hotspot", outward); l.Add(new Way("hotspot", h > 0 ? h : Guess(p, "hotspot", outward), h > 0, !ByItself(p, "hotspot"), Start(p, "hotspot"))); }
        // ... and Wi-Fi Direct, which takes this PC off its internet, only when it's about twice as fast.
        if (l.FirstOrDefault(w => w.Route == "hotspot") is { Mbps: > 0 } hs) l.RemoveAll(w => w.Route == "direct" && w.Cost && w.Mbps < hs.Mbps * Twice);
        return l;
    }
    /// <summary>The best way that costs nobody anything (v0.2.5: it's never held up by a faster one that does).</summary>
    public static Way? Free(Peer p, bool outward, string skip = "")
    {
        var l = Ways(p, outward, skip).Where(w => !w.Cost).ToList();
        if (l.Count < 2) return l.FirstOrDefault();
        // One of them was never measured: what costs least. Else the same choice the sentence after a test makes.
        var r = l.Any(w => w.Mbps <= 0) ? Order(p).First(o => l.Any(w => w.Route == o)) : Choose(Order(p), l.ToDictionary(w => w.Route, w => w.Mbps));
        return l.FirstOrDefault(w => w.Route == r);
    }
    /// <summary>The best way that costs somebody something: a question, never more.</summary>
    public static Way? Paid(Peer p, bool outward, string skip = "") => Ways(p, outward, skip).Where(w => w.Cost).OrderByDescending(w => w.Mbps).FirstOrDefault();
    /// <summary>The router did 50 MB/s or more here in the last 7 days: its speed, else 0.</summary>
    public static double FastRouter(Peer p, bool outward) =>
        Load(Key(p))[Slot("router", outward)] is JsonObject o && Proto.NowMs() - Proto.L(o, "at") < 7 * Day && Proto.D(o, "m") >= Fine ? Proto.D(o, "m") : 0;

    // ---------------- who wins a test ----------------
    /// <summary>
    /// May Auto take [r] for a file without asking anybody (v0.2.5.5)? The one answer for the file, for the sentence and for AUTO'S PICK: a
    /// link that needs a hand, or takes somebody off the internet, never. "Always" is the user's yes for it.
    /// </summary>
    public static bool ByItself(Peer p, string r) => r != Wfd.Key && (r == "router" || (p.Plat == "windows" ? r == "hotspot" && (p.Cable || Lan.HasCable() || Always(p)) : r == "direct" ? Lan.HasCable() || Always(p) : !Race.NeedsHand(p)));
    /// <summary>What costs least first: the router, then its hotspot (nobody goes offline); with a cable the phone's one first.</summary>
    static string[] Order(Peer p) => p.Plat == "windows" || !Lan.HasCable() ? new[] { "router", "hotspot", "direct" } : new[] { "router", "direct", "hotspot" };
    /// <summary>The choice itself: of [m] (route to speed) what Auto takes. Within 15 % it's the same, then what costs least. "": nothing.</summary>
    public static string Choose(string[] order, Dictionary<string, double> m)
    {
        double top = m.Values.DefaultIfEmpty(0).Max(); if (top <= 0) return "";
        return m.Where(x => x.Value * Equal > top).Select(x => x.Key).OrderBy(r => Array.IndexOf(order, r)).First();
    }
    /// <summary>
    /// Each way by itself, never an average of both, and only over what Auto can really take (v0.2.5.5; before, the sentence said one route
    /// and the next file took another). [winner]: what Auto takes; [fastest]: the clearly fastest one ("" if none is), whoever has to help.
    /// </summary>
    public static (string winner, bool same, string line, string fastest) Verdict(Peer p, JsonArray routes, string outKey = "out", string inKey = "in")
    {
        var rows = Links.Of(p, routes.OfType<JsonObject>(), outKey, inKey);
        var rs = routes.OfType<JsonObject>().Where(o => Proto.B(o, "ok")).ToList();
        if (rs.Count == 0) return ("", false, "", "");
        var free = rs.Where(o => ByItself(p, Proto.S(o, "route")) && !Proto.B(o, "tap")).ToList();
        string Take(string k) => Choose(Order(p), free.GroupBy(o => Proto.S(o, "route")).ToDictionary(g => g.Key, g => Proto.D(g.First(), k)));
        LinkRow? Row(string r) => r.Length == 0 ? null : Links.Pick(rows, r, rs.FirstOrDefault(o => Proto.S(o, "route") == r) is { } o ? Proto.S(o, "host") : "");
        string a = Take(outKey), b = Take(inKey); var f = Links.Fastest(rows);
        return (a, f == null, Links.Line(p, rows, Row(a), b.Length == 0 || b == a ? null : Row(b)), f?.Route ?? (rs.Count == 1 ? Proto.S(rs[0], "route") : ""));
    }

    // ---------------- a storage's pace, kept apart from the routes' speeds (v0.2.5.5) ----------------
    /// <summary>What a real file got when a storage held it back: "at least" for the route, and the pace a file to that device really has.</summary>
    public static void NoteStorage(Peer p, bool outward, double mbps, long bytes, string from)
    {
        if (mbps <= 0) return;
        lock (L) { var h = Load("aud_" + p.Id); h[outward ? "out" : "in"] = Proto.Obj(("m", mbps), ("at", Proto.NowMs()), ("bytes", bytes), ("from", from)); Settings.Set("aud_" + p.Id, h.ToJsonString()); }
        Dbg.Log("auto", $"a file {(outward ? "to" : "from")} {p.Name} gets {Fmt.MB(mbps)} at a storage's pace ({from}): kept as that, not as the route's speed");
    }
    /// <summary>A file went clearly faster than that: the storage isn't the limit any more (v0.2.5.6; it held Auto back for 7 days).</summary>
    public static void ClearStorage(Peer p, bool outward, double mbps)
    {
        if (Storage(p, outward) is not (> 0 and var was) || mbps < was * Equal) return;
        lock (L) { var h = Load("aud_" + p.Id); h.Remove(outward ? "out" : "in"); Settings.Set("aud_" + p.Id, h.ToJsonString()); }
        Dbg.Log("auto", $"a file {(outward ? "to" : "from")} {p.Name} did {Fmt.MB(mbps)}: no storage holds it back any more");
    }
    static double Storage(Peer p, bool outward) => Load("aud_" + p.Id)[outward ? "out" : "in"] is JsonObject o && Proto.NowMs() - Proto.L(o, "at") < 7 * Day ? Proto.D(o, "m") : 0;
    /// <summary>What a file really gets on a route that carries [route]: never more than a storage that has held one back lately.</summary>
    public static double AsFile(Peer p, bool outward, double route) => route > 0 && Storage(p, outward) is > 0 and var s ? Math.Min(route, s) : route;

    /// <summary>
    /// Once, at the first start of 0.2.5.5: the router's and the hotspots' stored speeds came from tests that measured in bursts, and what stood
    /// under Wi-Fi Direct with a phone was its network joined as ordinary Wi-Fi all the time.
    /// </summary>
    public static void ClearOld()
    {
        if (Settings.Get("clear255").Length > 0) return;
        Settings.Set("clear255", "1");
        Settings.RemoveWhere(k => k == "aub" || new[] { "auh_", "rs_", "rt_", "tbl_", "lastrace_", "verdict_" }.Any(k.StartsWith));
        Dbg.Log("start", "old speeds cleared once: they came from tests that measured another way");
    }

    public static string Mb(double x) => Fmt.N(x / 8);
    public static string Time(double s) => s < 60 ? $"{Math.Max(1, Math.Round(s)):0} s" : Fmt.Dur((long)(Math.Max(0, s) * 1000));
}

/// <summary>
/// A question on a file's own card (v0.2.4): silent, on both devices, and the file goes on whether it's answered or not.
/// Whoever answers first decides for both.
/// </summary>
public sealed class CardOffer
{
    public sealed record Choice(string Key, string Label, bool First);
    public string Id = "", Text = ""; public bool Remote;
    public List<Choice> Options = new();
    /// <summary>What was tapped.</summary>
    public readonly TaskCompletionSource<string> Answer = new(TaskCreationOptions.RunContinuationsAsynchronously);
}

public static class CardAsk
{
    static JsonArray Opts(IEnumerable<(string, string)> o) => new(o.Select(x => (JsonNode?)new JsonArray(x.Item1, x.Item2)).ToArray());
    static void Set(TransferItem ev, CardOffer? o) { ev.Offer = o; Ui.Run(ev.RaiseAll); }

    /// <summary>Asks on the card and waits for the answer: its key, or "" (the file ended, or [ms] went by).</summary>
    public static string Ask(Peer p, TransferItem ev, string text, (string key, string label)[] options, long ms = long.MaxValue)
    {
        long until = ms == long.MaxValue ? ms : Proto.NowMs() + ms;
        while (ev.Offer != null && !ev.Finished && Proto.NowMs() < until) Thread.Sleep(500);      // one question at a time
        if (ev.Finished || ev.Cancelled) return "";
        var o = new CardOffer { Id = Guid.NewGuid().ToString("N")[..8], Text = text, Options = options.Select((x, i) => new CardOffer.Choice(x.key, x.label, i == 0)).ToList() };
        Set(ev, o); Dbg.Log("auto", $"{ev.Title}: asked: {text}");
        object? sentOn = null;
        while (!o.Answer.Task.IsCompleted && !ev.Finished && !ev.Cancelled && Proto.NowMs() < until)
        {
            // The other device shows it too, also when it was away for a moment.
            var c = p.Control; if (c != null && !ReferenceEquals(c, sentOn)) { sentOn = c; Node.Send(p, Proto.Obj(("t", "offer_show"), ("xfer", ev.Xfer), ("oid", o.Id), ("text", text), ("opts", Opts(options)))); }
            o.Answer.Task.Wait(500);
        }
        var key = o.Answer.Task.IsCompleted ? o.Answer.Task.Result : "";
        Set(ev, null);
        Node.SendAny(p, Proto.Obj(("t", "offer_done"), ("xfer", ev.Xfer), ("oid", o.Id)));
        if (key.Length > 0) Dbg.Log("auto", $"{ev.Title}: answered: {options.FirstOrDefault(x => x.key == key).label ?? key} · on {(_there == o.Id ? p.Name : Node.MyName)}");
        return key;
    }

    static TransferItem? Find(Peer p, JsonObject j) { var x = Proto.S(j, "xfer"); return Ui.Get(() => p.Events.OfType<TransferItem>().FirstOrDefault(e => e.Xfer == x), null); }

    static volatile string _there = "";
    /// <summary>Clicked on this PC's card.</summary>
    public static void Tap(Peer p, TransferItem ev, string key)
    {
        if (ev.Offer is not { } o) return;
        if (o.Remote) { Node.SendAny(p, Proto.Obj(("t", "offer_ans"), ("xfer", ev.Xfer), ("oid", o.Id), ("key", key))); Set(ev, null); }
        else o.Answer.TrySetResult(key);
    }
    public static void OnShow(Peer p, JsonObject j)
    {
        if (Find(p, j) is not { } ev || j["opts"] is not JsonArray a) return;
        Set(ev, new CardOffer { Id = Proto.S(j, "oid"), Text = Proto.S(j, "text"), Remote = true, Options = a.OfType<JsonArray>().Select((o, i) => new CardOffer.Choice(o[0]!.GetValue<string>(), o[1]!.GetValue<string>(), i == 0)).ToList() });
    }
    public static void OnAnswer(Peer p, JsonObject j) { if (Find(p, j)?.Offer is { Remote: false } o && o.Id == Proto.S(j, "oid")) { _there = o.Id; o.Answer.TrySetResult(Proto.S(j, "key")); } }
    public static void OnDone(Peer p, JsonObject j) { if (Find(p, j) is { Offer: { Remote: true } o } ev && o.Id == Proto.S(j, "oid")) Set(ev, null); }
}
