using System.Collections.Concurrent;
using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>
/// The pace of a running transfer: one sample a second, and a log line every 10 s with what could slow it down (the
/// Wi-Fi link's rate, and whether the streams waited for the network or for the disk).
/// </summary>
public static class Pace
{
    static readonly ConcurrentDictionary<string, byte> On = new();

    public static void Start(Peer p, TransferItem ev)
    {
        if (!On.TryAdd(ev.Xfer, 0)) return;
        Node.Bg(() =>
        {
            try
            {
                int n = 0; long lastB = ev.Shown, lastAt = Proto.NowMs(), net0 = Interlocked.Read(ref ev.NetTicks), disk0 = Interlocked.Read(ref ev.DiskTicks);
                while (!ev.Finished)
                {
                    Thread.Sleep(1000);
                    lock (ev.Samples) { ev.Samples.AddLast((Proto.NowMs(), ev.Shown)); while (ev.Samples.Count > 90) ev.Samples.RemoveFirst(); }
                    if (ev.Paused || ev.StartMs == 0) { n = 0; lastB = ev.Shown; lastAt = Proto.NowMs(); net0 = Interlocked.Read(ref ev.NetTicks); disk0 = Interlocked.Read(ref ev.DiskTicks); continue; }
                    if (++n < 10) continue;
                    n = 0;
                    long t = Proto.NowMs(), b = ev.Shown, dt = Math.Max(1, t - lastAt);
                    long net = Interlocked.Read(ref ev.NetTicks) - net0, disk = Interlocked.Read(ref ev.DiskTicks) - disk0;
                    double all = dt / 1000.0 * System.Diagnostics.Stopwatch.Frequency * Math.Max(1, ev.Streams);
                    var w = Wlan.Current();
                    Dbg.Log("pace", $"{Fmt.MB(Math.Max(0, b - lastB) * 8.0 / dt / 1000.0)} over {Proto.RouteLabel(ev.Route)} · {(w is { } ww ? $"Wi-Fi link {ww.RxMbps / 8} MB/s, channel {ww.Channel}" : "no Wi-Fi connection of its own")} · " +
                        $"waiting for the network {(int)(net * 100 / all)} %, for the disk {(int)(disk * 100 / all)} %");
                    lastB = b; lastAt = t; net0 += net; disk0 += disk;
                    Node.Send(p, Proto.Obj(("t", "xfer_disk"), ("xfer", ev.Xfer), ("share", ev.DiskShare)));
                }
            }
            catch (Exception e) { Dbg.Log("pace", e.Message); }
            finally { On.TryRemove(ev.Xfer, out _); }
        }, "pace");
    }

    /// <summary>The speed over the last [ms] (Mbit/s); 0 when there's nothing to go by.</summary>
    public static double Avg(TransferItem ev, long ms)
    {
        lock (ev.Samples)
        {
            if (ev.Samples.Last is not { } l) return 0;
            var f = ev.Samples.FirstOrDefault(x => l.Value.t - x.t <= ms);
            long dt = l.Value.t - f.t;
            return f.t == 0 || dt < 1500 ? 0 : Math.Max(0, l.Value.s - f.s) * 8.0 / dt / 1000.0;
        }
    }
}

/// <summary>
/// The file always gets there (v0.2.3). With a shared router a file starts over it at once and the faster link is set up
/// next to it; once that link answers, the rest moves over (about a second). What was picked by hand gets two tries, then
/// the fastest other way that costs nobody the internet, then the router. No question ever holds a file. One round per
/// transfer: after that it doesn't jump again unless the user asks.
/// </summary>
public static class Mover
{
    const double FastEnough = 320;              // 40 MB/s
    const long Big = 200L << 20, Day = 86_400_000L;
    static readonly ConcurrentDictionary<string, byte> InWork = new();
    /// <summary>A link is being set up for this transfer, or it's being moved: nothing else asks about it meanwhile.</summary>
    public static bool Busy(string xfer) => InWork.ContainsKey(xfer);

    /// <summary>Both devices reach each other through a router right now.</summary>
    public static bool Shared(Peer p) => p.Control != null && p.ActiveRoute == null && !p.ViaItsHotspot && p.Route == "router" && Proto.RouteOf(p.Control.C.RemoteIp) == "router";

    /// <summary>Would [route] take a device off the internet? (A PC on Wi-Fi only has to leave its router for a phone's group.)</summary>
    public static bool CostsInternet(Peer p, string route) => p.Plat != "windows" && route == "direct" && !Lan.HasCable();

    /// <summary>Can both devices hold the router and [route] at once? If not, a file can't run on one while the other is made.</summary>
    static bool Beside(Peer p, string route) => p.Plat == "windows" ? p.Cable || Lan.HasCable() : !CostsInternet(p, route);

    static bool Live(TransferItem ev) => !ev.Finished && !ev.Cancelled;
    /// <summary>Files on their way with [p], or waiting to go on (v0.2.4: they hold the link; a paused one doesn't).</summary>
    public static List<TransferItem> LiveWith(Peer p) => Ui.Get(() => p.Events.OfType<TransferItem>().Where(e => Live(e) && !(e.Paused && e.Moving.Length == 0)).ToList(), new List<TransferItem>());
    /// <summary>What the file goes on over right now, and only what's true (v0.2.4).</summary>
    static string Over(Peer p) => p.Control == null ? "waiting for the connection" : p.Route == "router" ? "sending over the router" : $"sending over {Proto.RouteLabel(p.Route)}";

    /// <summary>Called before a job's data flows.</summary>
    public static void Begin(Peer p, OutgoingJob job, long left)
    {
        var ev = job.Ev;
        JoinWait.Done(p, "a new transfer starts");
        if (job.Settled) return;
        var pick = p.ManualRoute;
        if (p.ActiveRoute != null && (pick == null || pick == p.ActiveRoute)) { RouteSwitch.Busy(p); return; }
        if (p.ActiveRoute != null && RouteSwitch.HasRouterNow(p)) { RouteSwitch.Deactivate(p); Node.AwaitControl(p, 10_000); }
        bool shared = Shared(p);
        if (pick == "router" || (pick == "direct" && p.Plat == "windows")) { job.Settled = true; return; }
        if (pick == null)
        {
            if (!shared || left < Big || !RouteSwitch.Enabled) return;
            job.Settled = true;
            // Two PCs on Wi-Fi: the joining one has to leave the router, so a clearly faster hotspot comes first.
            if (p.Plat == "windows" && !Beside(p, "hotspot"))
            {
                var k = Known(p, true); double hs = k.GetValueOrDefault("hotspot"), rt = k.GetValueOrDefault("router");
                if (hs > 0 && left >= (500L << 20) && hs > (rt > 0 ? rt : 160) * 1.3 && !SlowerHere(p, "hotspot"))
                { InWork[ev.Xfer] = 0; try { Note(p, ev, "Setting up Hotspot…", "skip"); if (Setup(p, "hotspot", true, ev)) Note(p, ev, ""); else { MarkFailed(p, "hotspot"); Note(p, ev, $"Hotspot didn't work ({Why()}) · sending over the router", "again:hotspot"); } } finally { InWork.TryRemove(ev.Xfer, out _); } }
                return;
            }
            Work(ev, () => Auto(p, job));
            return;
        }
        job.Settled = true;
        if (shared && Beside(p, pick)) Work(ev, () => Picked(p, job, pick, left));
        else { InWork[ev.Xfer] = 0; try { Picked(p, job, pick, left); } finally { InWork.TryRemove(ev.Xfer, out _); } }
    }

    static void Work(TransferItem ev, Action f)
    {
        InWork[ev.Xfer] = 0;
        Node.Bg(() => { try { f(); } catch (Exception e) { Dbg.Log("mover", e.ToString()); } finally { InWork.TryRemove(ev.Xfer, out _); } }, "mover");
    }

    /// <summary>The line on the transfer's card, here and on the other device, with one button here.</summary>
    public static void Note(Peer p, TransferItem ev, string text, string act = "")
    {
        if (ev.MoveNote == text && ev.MoveAct == act) return;
        ev.MoveNote = text; ev.MoveAct = act; Ui.Run(ev.RaiseAll);
        if (text.Length > 0) Dbg.Log("mover", $"{ev.Title}: {text}");
        Node.Send(p, Proto.Obj(("t", "xfer_note"), ("xfer", ev.Xfer), ("text", text)));
    }

    static string Why() => RouteSwitch.LastFail.Length > 0 ? RouteSwitch.LastFail.TrimEnd('.') : "it didn't come up";

    /// <summary>Sets [route] up next to whatever is running. A failure's reason is in RouteSwitch.LastFail.</summary>
    public static bool Setup(Peer p, string route, bool quiet, TransferItem? ev = null)
    {
        RouteSwitch.LastFail = "";
        long t0 = Proto.NowMs(); bool ok;
        try { ok = RouteSwitch.SetUp(p, route, sending: true, quiet, h => { if (ev != null) ev.SetupRun = h; }); }
        catch (Exception e) { RouteSwitch.LastFail = e.Message; ok = false; }
        finally { if (ev != null) ev.SetupRun = null; }
        if (ok) p.LinkMine = true;
        Dbg.Log("mover", $"{Proto.RouteLabel(route)} {(ok ? "ready" : $"not ready ({Why()})")} after {(Proto.NowMs() - t0) / 1000.0:0.0} s");
        return ok;
    }

    static void Picked(Peer p, OutgoingJob job, string pick, long left)
    {
        var ev = job.Ev; var label = Proto.RouteLabel(pick);
        bool beside = Shared(p) && Beside(p, pick);
        string why = "";
        for (int n = 1; n <= 2; n++)
        {
            if (!Live(ev)) return;
            if (p.ManualRoute != null && p.ManualRoute != pick) { Note(p, ev, ""); return; }     // a newer pick counts (v0.2.4)
            Note(p, ev, $"Setting up {label}{(n == 2 ? " (second try)" : "")}…{(beside ? " The file is already on its way over the router." : "")}", "skip");
            if (Setup(p, pick, false, ev)) { Arrived(p, job, pick, false); return; }
            why = Why();
            if (Outcome.ByUser(why) || ev.SkipSetup || Hotspot.CardProblem() != null) break;
            if (n == 1) { Dbg.Log("mover", $"{label}: once more, from scratch"); Thread.Sleep(4000); }
        }
        ev.SkipSetup = false;
        if (Live(ev) && left >= Big && !Outcome.ByUser(why))
        {
            var k = Known(p, ev.Mine);
            double router = Pace.Avg(ev, 8000); if (router <= 0) router = k.GetValueOrDefault("router");
            var o = k.Where(x => x.Key != pick && x.Key != "router" && !CostsInternet(p, x.Key) && !FailedLately(p, x.Key)).OrderByDescending(x => x.Value).FirstOrDefault();
            if (o.Key != null && o.Value > router * 1.25)
            {
                Note(p, ev, $"{label} didn't work ({why}) · trying {Proto.RouteLabel(o.Key)}", "skip");
                if (Setup(p, o.Key, true, ev)) { Arrived(p, job, o.Key, true, $"{label} didn't work ({why}) · ", pick); return; }
            }
        }
        if (!Live(ev)) return;
        Node.AwaitControl(p, 10_000);
        Note(p, ev, $"{label} didn't work ({why}) · {Over(p)}", "again:" + pick);
    }

    static void Auto(Peer p, OutgoingJob job)
    {
        var ev = job.Ev;
        for (long until = Proto.NowMs() + 60_000; Live(ev) && (ev.StartMs == 0 || ev.Shown <= Interlocked.Read(ref ev.Skipped)) && Proto.NowMs() < until;) Thread.Sleep(500);
        Thread.Sleep(5500);
        if (!Live(ev) || ev.Route != "router" || p.ManualRoute != null) return;
        double v = Pace.Avg(ev, 4500);
        if (v <= 0 || v >= FastEnough) { Dbg.Log("mover", $"{ev.Title}: {Fmt.MB(v)} on the router: staying"); return; }
        long left = ev.Total - ev.Shown;
        if (left * 8.0 / (v * 1e6) < 30) return;
        var k = Known(p, ev.Mine); k.Remove("router");
        string? cand = k.Where(x => x.Value > v * 1.25 && !FailedLately(p, x.Key)).OrderByDescending(x => x.Value).Select(x => x.Key).FirstOrDefault();
        var untried = p.Plat == "windows" ? "hotspot" : "direct";
        if (cand == null && !k.ContainsKey(untried) && !FailedLately(p, untried) && left >= Big && Wlan.HasWifi()) cand = untried;   // never measured: the transfer measures it
        if (cand == null || CostsInternet(p, cand) || Hotspot.RadioOff()) return;        // someone would go offline: that's a question (MidSwitch)
        if (SlowerHere(p, cand)) { Dbg.Log("mover", $"{Proto.RouteLabel(cand)} was slower than the router here in the last day: staying"); return; }
        Dbg.Log("mover", $"{ev.Title}: {Fmt.MB(v)} on the router; setting up {Proto.RouteLabel(cand)} next to it");
        if (!Setup(p, cand, true, ev)) { if (!Outcome.ByUser(Why())) MarkFailed(p, cand); return; }
        Arrived(p, job, cand, true);
    }

    /// <summary>The link is up: the rest of the file goes over it. Moved by itself, it has to be faster than the router was.</summary>
    static void Arrived(Peer p, OutgoingJob job, string route, bool byItself, string prefix = "", string again = "")
    {
        var ev = job.Ev; var label = Proto.RouteLabel(route);
        double before = Pace.Avg(ev, 10_000);
        if (!Live(ev)) return;
        // Set up before any data flowed (the tries came first): nothing to move, the file simply starts there.
        if (ev.StartMs == 0 && !Sender.IsParked(ev.Xfer)) { Note(p, ev, prefix.Length > 0 ? prefix + $"sending over {label}" : "", again.Length > 0 ? "again:" + again : ""); return; }
        Note(p, ev, $"Moving to {label}…");
        Sender.Move(p, ev, label, route);
        for (long until = Proto.NowMs() + 40_000; Live(ev) && Proto.NowMs() < until && !(ev.Route == route && ev.StartMs > 0 && !ev.Paused);) Thread.Sleep(200);
        if (!Live(ev)) { Note(p, ev, ""); return; }
        if (ev.Route != route) { Note(p, ev, prefix + $"{label} didn't carry the file · {Over(p)}", "again:" + route); return; }
        for (int i = 0; i < 13; i++) { Thread.Sleep(1000); if (!Live(ev)) return; }
        double v = Pace.Avg(ev, 10_000);
        string Mb(double x) => Fmt.N(x / 8);
        var line = prefix + (before > 0 ? $"Moved to {label} · {Mb(before)} → {Mb(v)} MB/s" : $"On {label} · {Mb(v)} MB/s");
        var act = again.Length > 0 ? "again:" + again : "back";
        if (!byItself || before <= 0) { Note(p, ev, line, act); return; }
        if (v < before && ev.DiskSlow) { Note(p, ev, $"On {label} · the storage is the slow part here", "back"); return; }
        if (v < before) { Back(p, ev, route, $"Back on the router: {label} was slower here ({Mb(v)} against {Mb(before)} MB/s)"); return; }
        Note(p, ev, line, act);
        // Good at first, bad later (someone walks away): under the router's speed for 15 s in a row → back, once.
        int low = 0;
        while (Live(ev) && ev.Route == route && p.ActiveRoute == route)
        {
            Thread.Sleep(1000);
            if (ev.Paused) { low = 0; continue; }
            if (p.ManualRoute != null) return;
            if (ev.DiskSlow) { low = 0; continue; }
            low = Pace.Avg(ev, 5000) < before ? low + 1 : 0;
            if (low >= 15) { Back(p, ev, route, $"Back on the router: {label} got slower than the router was ({Mb(Pace.Avg(ev, 5000))} against {Mb(before)} MB/s)"); return; }
        }
    }

    static void Back(Peer p, TransferItem ev, string route, string line)
    {
        Settings.Set(Key(p, route, "mvslow"), Proto.NowMs().ToString());
        Note(p, ev, line);
        Around(p, "the router", () => RouteSwitch.Deactivate(p));
    }

    /// <summary>
    /// Changes the link while files are on their way: they stop cleanly for a moment, the link changes, they go on over
    /// whatever connects the two then.
    /// </summary>
    public static void Around(Peer p, string label, Action change)
    {
        var evs = Ui.Get(() => p.Events.OfType<TransferItem>().Where(e => Live(e) && e.StartMs > 0 && !e.Paused).ToList(), new List<TransferItem>());
        foreach (var e in evs) Sender.UserPause(p, e, true, moving: label);
        // A file that hasn't moved for 10 s can't stop cleanly: nothing to wait for (v0.2.4).
        for (long until = Proto.NowMs() + (evs.Count > 0 && evs.All(e => Pace.Avg(e, 10_000) <= 0) ? 1_500 : 12_000); evs.Any(e => Live(e) && !Sender.IsParked(e.Xfer) && !Receiver.IsParked(e.Xfer)) && Proto.NowMs() < until;) Thread.Sleep(200);
        try { change(); }
        finally
        {
            if (evs.Count > 0) Node.AwaitControl(p, 20_000);
            foreach (var e in evs) if (Live(e)) Sender.UserPause(p, e, false);
        }
    }

    /// <summary>Files still on the link that was used before: over to the one that's up now.</summary>
    public static void Follow(Peer p)
    {
        if (Ui.Get(() => p.Events.OfType<TransferItem>().Any(e => Live(e) && e.StartMs > 0 && !e.Paused && e.Route != p.Route))) Around(p, Proto.RouteLabel(p.Route), () => { });
    }

    /// <summary>The button on the card's line.</summary>
    public static void Act(Peer p, TransferItem ev)
    {
        var a = ev.MoveAct;
        if (a == "skip") { ev.SkipSetup = true; Note(p, ev, "Skipped · sending over the router"); Budget.StopRun(ev.SetupRun); JoinWait.Skip(); }
        else if (a == "back") { Note(p, ev, "Moving to the router…"); RouteSwitch.SetManual(p, "router"); Note(p, ev, "On the router (your pick)"); }
        else if (a.StartsWith("again:") && Sender.JobOf(ev.Xfer) is { } job && !Busy(ev.Xfer))
        {
            var r = a[6..];
            Work(ev, () => { if (Beside(p, r)) Picked(p, job, r, Math.Max(0, ev.Total - ev.Shown)); else Pausing(p, ev, r); });
        }
    }

    /// <summary>"Yes" to a faster route during a transfer.</summary>
    public static void Yes(Peer p, TransferItem ev, string route)
    {
        if (Sender.JobOf(ev.Xfer) is not { } job) return;
        if (Beside(p, route)) Work(ev, () => Picked(p, job, route, Math.Max(0, ev.Total - ev.Shown)));
        else Work(ev, () => Pausing(p, ev, route));
    }

    /// <summary>A device has to leave the router for [route]: the file waits a few seconds, then goes on there (or on the router).</summary>
    static void Pausing(Peer p, TransferItem ev, string route)
    {
        var label = Proto.RouteLabel(route); double before = Pace.Avg(ev, 10_000); bool ok = false;
        Note(p, ev, $"Moving to {label}…");
        Around(p, label, () => ok = Setup(p, route, false, ev));
        if (!ok) { Note(p, ev, $"{label} didn't work ({Why()}) · {Over(p)}", "again:" + route); return; }
        for (int i = 0; i < 14; i++) { Thread.Sleep(1000); if (!Live(ev)) return; }
        Note(p, ev, $"Moved to {label} · {Fmt.N(before / 8)} → {Fmt.N(Pace.Avg(ev, 10_000) / 8)} MB/s", "back");
    }

    // ---------------- what's known ----------------
    /// <summary>Good results no older than 7 days, in this transfer's direction where that's known: route to Mbit/s.</summary>
    public static Dictionary<string, double> Known(Peer p, bool mine)
    {
        var d = new Dictionary<string, double>();
        foreach (var (route, mbps, ok, at) in RouteSwitch.Summary(p))
        {
            if (!ok || Proto.NowMs() - at > 7 * Day) continue;
            if (route == "direct" && (p.Plat == "windows" || !Wlan.HasWifi())) continue;
            var (up, down) = RouteSwitch.Dirs(p, route);
            double v = mine ? up : down;
            if (v <= 0) v = mbps;
            if (v > 0) d[route] = v;
        }
        return d;
    }

    static string Key(Peer p, string r, string k) => $"{k}_{p.Id}_{r}_{Wlan.Current()?.Profile ?? "wired"}";
    static bool Within(string key) => long.TryParse(Settings.Get(key), out var t) && Proto.NowMs() - t < Day;
    public static bool SlowerHere(Peer p, string r) => Within(Key(p, r, "mvslow"));
    static void MarkFailed(Peer p, string r) => Settings.Set(Key(p, r, "mvfail"), Proto.NowMs().ToString());
    static bool FailedLately(Peer p, string r) => Within(Key(p, r, "mvfail"));
    /// <summary>A test someone started says how it is now: what automatic moves learned about [p] is forgotten.</summary>
    public static void Forget(Peer p) => Settings.RemoveWhere(k => k.StartsWith("mvslow_" + p.Id) || k.StartsWith("mvfail_" + p.Id));
}
