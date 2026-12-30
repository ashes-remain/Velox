using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>
/// Every route starts clean (v0.2.5.4, the owner's rule; the same on the phone in Clean.kt): before any change of route both
/// devices ask their system, not Velox's notes, what's still open, close what's Velox's, and look again until it's really gone.
/// What's the user's own stays. Nothing open costs one question and nothing else.
/// </summary>
public static class Clean
{
    static int _no = (int)(Proto.NowMs() / 1000 % 1_000_000);
    static readonly object L = new();
    /// <summary>A file runs with [q] right now, or stands between two links: its link is nobody's leftover.</summary>
    static bool Running(Peer q) => Mover.LiveWith(q).Any(e => e.StartMs > 0 || e.Moving.Length > 0) || Turn.Live() is { Kind: "file" } h && h.Peer == q.Id;

    /// <summary>What's open on this PC and carries nothing that runs, asked from Windows. [but]: the link with this one is wanted.</summary>
    static List<(string kind, string what)> Look(Peer? but = null)
    {
        var l = new List<(string, string)>();
        var used = Node.AllPeers().Where(q => q.ActiveRoute != null && (ReferenceEquals(q, but) || Running(q))).ToList();
        if (Hotspot.OursOn && !used.Any(q => q.ActiveRoute == "hotspot")) l.Add(("hotspot", "its hotspot"));
        if (Wlan.OnOwnProfile() is { } ssid && used.Count == 0) l.Add(("joined", "the link it had joined")); 
        return l;
    }

    /// <summary>Cleans this PC. [why]: for whom, in the log and in the line a third device gets. Returns what's still open after two tries (10 s at most).</summary>
    public static List<string> Here(Peer? p, string why, int n, bool byHand = false, Peer? but = null)
    {
        lock (L)
        {
            long t0 = Proto.NowMs(); var closed = new List<string>();
            try
            {
                // Every idle link of Velox's, also with a third device; only one with a running file is left alone.
                foreach (var q in Node.AllPeers())
                {
                    if (q.ActiveRoute is not { } r || ReferenceEquals(q, but) || Running(q)) continue;
                    if (q.LinkHow == "external" && !byHand) continue;
                    closed.Add($"{q.NameOf(r)} with {q.Name}");
                    if (p != null && !ReferenceEquals(q, p)) q.Add(new InfoItem($"{q.NameOf(r)} was closed for {why}"));
                    RouteSwitch.Deactivate(q, true, quiet: true);
                }
            }
            catch (Exception e) { Dbg.Log("clean", e.ToString()); }
            if (Wfd.Busy && !Node.AllPeers().Any(q => q.ActiveRoute == Wfd.Key && (ReferenceEquals(q, but) || Running(q)))) { closed.Add("Wi-Fi Direct"); Wfd.Clear(); }
            var left = Look(but);
            for (int k = 1; k <= 2 && left.Count > 0 && !Budget.Stopped; k++)
            {
                foreach (var (kind, what) in left)
                {
                    if (k == 1) closed.Add(what);
                    try
                    {
                        if (kind == "hotspot") Hotspot.StopAsync().Wait(8_000);
                        else if (Wlan.OnOwnProfile() is { } ssid) Wlan.Leave(ssid, Wlan.Home());
                    }
                    catch (Exception e) { Dbg.Log("clean", e.Message); }
                }
                for (long until = Proto.NowMs() + 5_000; (left = Look(but)).Count > 0 && Proto.NowMs() < until && !Budget.Stopped;) Thread.Sleep(250);
            }
            if (closed.Count > 0) Budget.Sleep(1_000);
            Dbg.Log("clean", $"for {why} (no. {n}): " + (closed.Count == 0 ? "nothing open" : $"closed {string.Join(", ", closed.Distinct())} · by Velox") +
                (left.Count > 0 ? $" · STILL OPEN: {string.Join(", ", left.Select(x => x.what))} (tried twice in {(Proto.NowMs() - t0) / 1000} s)" : closed.Count > 0 ? ", nothing open now" : "") +
                $" · {(Lan.HasCable() ? "on a cable" : Wlan.Current() is { } w ? $"on {w.Profile}" : "on no router")}");
            LastClosed = closed.Distinct().ToList();
            return left.Select(x => x.what).ToList();
        }
    }
    /// <summary>What the last clean start closed here, for the test's own log.</summary>
    public static List<string> LastClosed = new();

    /// <summary>
    /// Both devices, together: each says "clean for no. N" before either opens or joins anything for it. No sign from the other one
    /// in 3 s, or an older Velox there: this side goes on alone. Returns what's still open, with whose it is ("" when clean).
    /// </summary>
    public static string Both(Peer p, string why, bool byHand = false, bool test = false)
    {
        int n = Interlocked.Increment(ref _no); p.CleanNo = 0;
        // An older Velox closes every link it has when it's asked, also one a file runs over: only for a test, as before.
        bool ask = p.Plat == "android" && p.Control != null && (Turn.Knows(p) || test) || p.Plat == "windows" && p.Control != null && Turn.Knows(p);
        TaskCompletionSource<JsonObject>? f = null, ack = null;
        if (ask) { f = Node.Expect("clean:" + p.Id); ack = Node.Expect("cleana:" + p.Id); }
        JsonObject? theirs = null;
        try
        {
            bool Ask() => Node.Send(p, Proto.Obj(("t", "clean_slate"), ("n", n), ("why", why), ("hand", byHand), ("test", test), ("at", Proto.NowMs())));
            var on = p.Control; bool sent = ask && Ask();
            var mine = Here(p, why, n, byHand);
            if (sent)
            {
                long t0 = Proto.NowMs();
                while (theirs == null && !Budget.Stopped)
                {
                    // The connection it was asked on is gone: asked once more on the new one.
                    if (!ack!.Task.IsCompleted && p.Control is { } c && !ReferenceEquals(c, on)) { on = c; if (Ask()) t0 = Proto.NowMs(); }
                    if (f!.Task.Wait(200)) { theirs = f.Task.Result; if (theirs.ContainsKey("n") && Proto.I(theirs, "n") != n) { theirs = null; f = Node.Expect("clean:" + p.Id); } }
                    Budget.Progress();
                    if (Proto.NowMs() - t0 > (!Turn.Knows(p) ? 6_000 : ack!.Task.IsCompleted ? 14_000 : 3_000)) break;
                }
                if (theirs != null && test) Silent = "";
                if (theirs == null && !Budget.Stopped)
                {
                    Dbg.Log("clean", $"{p.Name} didn't answer for no. {n}: going on alone");
                    if (test && Turn.Knows(p)) Silent = p.Name;
                }
            }
            var left = mine.Select(x => $"{Node.MyName}: {x}").ToList();
            if (theirs?["left"] is JsonArray a) left.AddRange(a.Where(x => x != null).Select(x => $"{p.Name}: {x!.GetValue<string>()}"));
            return left.Count == 0 ? "" : string.Join(", ", left) + " still open";
        }
        finally { if (ask) { Node.Pending.TryRemove("clean:" + p.Id, out _); Node.Pending.TryRemove("cleana:" + p.Id, out _); } }
    }

    /// <summary>The other device didn't answer the last clean start of the test that runs now: whose, "" when it did (v0.2.5.5).</summary>
    static volatile string Silent = "";
    /// <summary>... and something was measured after it. One that was asked again and answered, before anything was measured, spoils nothing.</summary>
    public static volatile string Dirty = "";
    public static void Fresh() { Silent = ""; Dirty = ""; }
    public static void Measured() { if (Silent.Length > 0) Dirty = Silent; }

    /// <summary>The other device leads a change of route: this PC cleans up too, and says so.</summary>
    public static void OnAsk(Peer p, ControlConn cc, JsonObject j)
    {
        int n = Proto.I(j, "n");
        // It gave up on this request long ago and went on alone (v0.2.5.5): cleaning now would close what it has opened since.
        long late = cc.Late(j);
        if (late > 10_000 || p.CleanNo > n && p.CleanNo - n < 1000) { Dbg.Log("clean", $"{p.Name}'s request no. {n} came {late / 1000} s late: refused"); cc.Send(Proto.Obj(("t", "clean_done"), ("n", n), ("late", true))); return; }
        p.CleanNo = n;
        cc.Send(Proto.Obj(("t", "clean_ack"), ("n", n)));
        var a = Proto.Obj(("t", "clean_done"), ("n", n), ("left", new JsonArray(Here(p, Proto.S(j, "why") is { Length: > 0 } w ? w.Replace("with " + Node.MyName, "with " + p.Name) : $"a route with {p.Name}", n, Proto.B(j, "hand"), but: p.Plat == "windows" ? null : p).Select(x => (JsonNode?)JsonValue.Create(x)).ToArray())));
        if (!cc.Send(a)) Node.Send(p, a);
    }
}
