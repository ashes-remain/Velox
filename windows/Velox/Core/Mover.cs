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
    /// <summary>Every second's speed of a run in one line (v0.2.5.5); a long one in steps, so the line stays under 120 numbers. A change of route is named.</summary>
    static string PerSecond(List<(string r, double mb)> l, Peer p)
    {
        int step = (l.Count + 119) / 120; var o = new System.Text.StringBuilder(step == 1 ? "MB/s each second:" : $"MB/s every {step} s:"); var on = "";
        foreach (var c in l.Chunk(step)) { if (c[0].r != on) { on = c[0].r; o.Append($" [{p.NameOf(on)}]"); } o.Append(' ').Append(Fmt.Short(c.Average(x => x.mb))); }
        return o.ToString();
    }

    public static void Start(Peer p, TransferItem ev)
    {
        if (!On.TryAdd(ev.Xfer, 0)) return;
        Node.Bg(() =>
        {
            try
            {
                var on = ev.Route; int onFreq = 0; bool fresh = false; double best = 0; int low = 0; var told = new HashSet<string>();
                Dbg.Log("pace", $"{ev.Title}: with {p.Name}, router: {Wlan.Current()?.Profile ?? (Lan.HasCable() ? "a cable" : "none")} · {Battery.Shape()}");
                var secs = new List<(string r, double mb)>(); long before = ev.Shown, beforeAt = Proto.NowMs();
                int n = 0; long lastB = ev.Shown, lastAt = Proto.NowMs(), net0 = Interlocked.Read(ref ev.NetTicks), disk0 = Interlocked.Read(ref ev.DiskTicks);
                while (!ev.Finished)
                {
                    Thread.Sleep(1000);
                    // The file goes another way now: the route it left gets its own part of it (v0.2.5.3).
                    var r = ev.Route.Length == 0 ? "router" : ev.Route; if (on.Length == 0) on = r;
                    if (r != on) { Interlocked.Increment(ref ev.Turns); Left(p, ev, on, onFreq); on = r; fresh = true; best = 0; low = 0; }
                    { long t1 = Proto.NowMs(), b1 = ev.Shown; if (!ev.Paused && ev.StartMs > 0 && t1 > beforeAt) secs.Add((r, Math.Max(0, b1 - before) / 1000.0 / (t1 - beforeAt))); before = b1; beforeAt = t1; }
                    if (r == "direct" && p.LinkFreq > 0) onFreq = p.LinkFreq; else if (r == "hotspot") onFreq = 0;
                    bool odd = ev.Paused || ev.StartMs == 0 || Proto.NowMs() < Interlocked.Read(ref ev.SettleAt) || ev.SetupRun != null;
                    lock (ev.Samples) { ev.Samples.AddLast((Proto.NowMs(), ev.Shown, r, odd)); while (ev.Samples.Count > 90) ev.Samples.RemoveFirst(); }
                    if (ev.Paused || ev.StartMs == 0) { n = 0; lastB = ev.Shown; lastAt = Proto.NowMs(); net0 = Interlocked.Read(ref ev.NetTicks); disk0 = Interlocked.Read(ref ev.DiskTicks); continue; }
                    // A line never spans two routes (v0.2.5.4).
                    if (fresh) { fresh = false; n = 0; lastB = ev.Shown; lastAt = Proto.NowMs(); net0 = Interlocked.Read(ref ev.NetTicks); disk0 = Interlocked.Read(ref ev.DiskTicks); continue; }
                    // The speed watcher, as a practice run (v0.2.5.4): it only writes down what it would have done.
                    double v5 = Avg(ev, 5_000);
                    if (ev.Mine && p.ManualRoute == null && Proto.NowMs() >= Interlocked.Read(ref ev.SettleAt) + 10_000 && Proto.NowMs() - ev.StartMs > 15_000 && v5 > 0)
                    {
                        best = Math.Max(best, Avg(ev, 10_000)); low = v5 < best * 0.8 && !ev.DiskSlow ? low + 1 : 0;
                        if (low == 15 && told.Add(r))
                        {
                            long rest = Math.Max(0, ev.Total - ev.Shown); double rt = r == "router" ? 0 : Auto.Know(p, "router", true);
                            var o = new[] { Auto.Free(p, true, r), rt > 0 ? new Auto.Way("router", rt, true, false, 1) : null }.Where(x => x != null && x.Route != r).OrderByDescending(x => x!.Mbps).FirstOrDefault();
                            Dbg.Log("auto", $"speed watcher (only noted): {p.NameOf(r)} fell from {Fmt.MB(best)} to {Fmt.MB(v5)} for 15 s · {Fmt.Size(rest)} left · storage {ev.DiskShare} % · " +
                                (o == null ? "no other route known" : $"would look at {p.NameOf(o.Route)} ({Fmt.MB(o.Mbps)}), saving {Auto.Time(Math.Max(0, Auto.Saves(v5, rest, o.Mbps, o.SetupS)))}"));
                        }
                    }
                    if (++n < 10) continue;
                    n = 0;
                    long t = Proto.NowMs(), b = ev.Shown, dt = Math.Max(1, t - lastAt);
                    long net = Interlocked.Read(ref ev.NetTicks) - net0, disk = Interlocked.Read(ref ev.DiskTicks) - disk0;
                    double all = dt / 1000.0 * System.Diagnostics.Stopwatch.Frequency * Math.Max(1, ev.Streams);
                    var w = Wlan.Current();
                    Dbg.Log("pace", $"{Fmt.MB(Math.Max(0, b - lastB) * 8.0 / dt / 1000.0)} over {ev.Via} · {(w is { } ww ? $"{(ev.Route == "hotspot" ? "link to the router" : "Wi-Fi link")} {ww.RxMbps / 8} MB/s, channel {ww.Channel}" : "no Wi-Fi connection of its own")} · " +
                        $"waiting for the network {Math.Min(100, (int)(net * 100 / all))} %, for the disk {Math.Min(100, (int)(disk * 100 / all))} %");
                    lastB = b; lastAt = t; net0 += net; disk0 += disk;
                    Node.Send(p, Proto.Obj(("t", "xfer_disk"), ("xfer", ev.Xfer), ("share", ev.DiskShare)));
                }
                if (secs.Count > 3) Dbg.Log("pace", $"{ev.Title}: {(ev.Mine ? $"{Node.MyName} → {p.Name}" : $"{p.Name} → {Node.MyName}")}, {PerSecond(secs, p)} · waiting for the storage {ev.DiskShare} % here{(ev.OtherDisk > 0 ? $", {ev.OtherDisk} % there" : "")}");
            }
            catch (Exception e) { Dbg.Log("pace", e.Message); }
            finally { On.TryRemove(ev.Xfer, out _); }
        }, "pace");
    }

    /// <summary>After a move the old link's last pieces and the new one's first seconds say nothing yet.</summary>
    public const long SettleMs = 5_000;
    static void Left(Peer p, TransferItem ev, string route, int freq)
    {
        if (ev.DiskSlow || !ev.Mine) return;
        List<(long, long, string r, bool)> a; lock (ev.Samples) a = ev.Samples.Where(x => x.r == route).ToList();
        var (v, secs) = SteadyOf(a!); if (v <= 0) return;
        Dbg.Log("auto", $"{ev.Title}: {p.NameOf(route)} did {Fmt.MB(v)} before it moved"); if (route == "router") ev.RouterDid = v;
        Auto.Note(p, route, true, v, secs >= 10 ? Auto.Say.All : Auto.Say.Gap, freq);
    }

    /// <summary>
    /// The speed once it was running (Mbit/s), without the slow start (v0.2.5.2): from the first moment near its best on, pauses
    /// left out, and for how many seconds. Only what ran since the last change of route (v0.2.5.3): before, Wi-Fi Direct's speed
    /// was put down for the router. odd: says nothing (paused, just moved, a link being set up next to it). 0: too short to say.
    /// </summary>
    public static (double mbps, double secs) SteadyOf(List<(long t, long s, string r, bool odd)> a)
    {
        if (a.Count == 0) return (0, 0);
        var b = a.Skip(a.FindLastIndex(x => x.r != a[^1].r) + 1).ToList();
        var r = b.Zip(b.Skip(1)).Where(z => z.Second.t > z.First.t && !z.First.odd && !z.Second.odd).Select(z => (v: Math.Max(0, z.Second.s - z.First.s) * 8.0 / (z.Second.t - z.First.t) / 1000.0, d: (z.Second.t - z.First.t) / 1000.0)).ToList();
        if (r.Count < 5) return (0, 0);
        var w = Enumerable.Range(0, r.Count - 2).Select(i => (r[i].v + r[i + 1].v + r[i + 2].v) / 3).ToList(); double top = w.Max(); if (top <= 0) return (0, 0);
        var good = r.Skip(w.FindIndex(x => x >= top * 0.85)).Where(x => x.v >= top * 0.5).ToList();
        return good.Count >= 3 ? (good.Average(x => x.v), good.Sum(x => x.d)) : (0, 0);
    }
    public static (double mbps, double secs) Steady(TransferItem ev) { List<(long, long, string, bool)> a; lock (ev.Samples) a = ev.Samples.ToList(); return SteadyOf(a); }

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
    /// <summary>Smaller than Small, nothing can save 5 seconds.</summary>
    const long Big = 200L << 20, Small = 30L << 20, Day = 86_400_000L;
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
    /// <summary>What the file goes over right now: where its data really runs (v0.2.5.5), the connection can still stand on the link that has just failed.</summary>
    static string Over(Peer p, TransferItem ev) => p.Control == null ? "waiting for the connection" : (ev.Route.Length > 0 ? ev.Route : p.Route) == "router" ? "going over the router (slower)" : $"sending over {(ev.Route.Length > 0 ? ev.Via : p.NameOf(p.Route))}";
    /// <summary>The second round after the failed tries (v0.2.5.5): this long after them, once per file, when it still saves this many seconds.</summary>
    const int LaterMs = 120_000; const double LaterSaves = 60;
    static bool WorthLater(long left, double v, double m, double setupS) => v > 0 && Auto.Saves(v, left, m > 0 ? m : Auto.Slow, setupS) >= LaterSaves;

    /// <summary>
    /// [route] failed for [ev]: says so, and what the file goes over meanwhile; two minutes later one more round, or at once with "Try now".
    /// Pause, Cancel, Skip or another pick ends the waiting.
    /// </summary>
    static void Later(Peer p, TransferItem ev, string route, string why, double mbps, string? pick, Func<string?> round)
    {
        var label = p.NameOf(route);
        bool Worth() => Live(ev) && WorthLater(Math.Max(0, ev.Total - ev.Shown), Pace.Avg(ev, 8_000), mbps, Auto.Start(p, route));
        var failed = $"{label} didn't work{(why.Length == 0 ? "" : $" ({why})")} · ";
        if (!Worth()) { if (Live(ev)) Note(p, ev, failed + Over(p, ev), "again:" + route); return; }
        Note(p, ev, failed + Over(p, ev) + " · trying again in 2 min", "now:" + route);
        Dbg.Log("mover", $"{ev.Title}: one more round for {label} in 2 min");
        ev.TryNow = false; InWork.TryRemove(ev.Xfer, out _);
        try
        {
            for (long until = Proto.NowMs() + LaterMs; Proto.NowMs() < until && !ev.TryNow;)
            {
                Thread.Sleep(300);
                if (!Live(ev)) return;
                var who = ev.ByHand ? "paused by hand" : p.ManualRoute != pick ? "another route was picked" : p.ActiveRoute != null ? "another link is up" : "";
                if (who.Length > 0) { Dbg.Log("mover", $"{ev.Title}: no second round for {label}, {who}"); if (ev.MoveAct == "now:" + route) Note(p, ev, ""); return; }
            }
        }
        finally { InWork[ev.Xfer] = 0; }
        bool byYou = ev.TryNow; ev.TryNow = false;
        if (!byYou && !Worth()) { Dbg.Log("mover", $"{ev.Title}: no second round for {label}, it wouldn't save a minute any more"); Note(p, ev, failed + Over(p, ev), "again:" + route); return; }
        Note(p, ev, $"Setting up {label} again…", "skip");
        if (round() is { } x && Live(ev)) { Node.AwaitControl(p, 10_000); Note(p, ev, $"{label} didn't work ({x}) · {Over(p, ev)}", "again:" + route); }
    }

    /// <summary>Called before a job's data flows.</summary>
    public static void Begin(Peer p, OutgoingJob job, long left)
    {
        var ev = job.Ev;
        JoinWait.Done(p, "a new transfer starts");
        var pick = p.ManualRoute;
        // The link it ran on is gone (v0.2.5.4): the rules start again for the rest of the file, twice at most.
        if (job.Settled && job.Cuts > job.CutsSeen && p.ActiveRoute == null && pick == null && job.Again < 2 && left >= Big) { job.Again++; job.Settled = false; Dbg.Log("auto", $"{ev.Title}: its link is gone, so Auto looks again"); }
        job.CutsSeen = job.Cuts;
        if (job.Settled) return;
        bool auto = left >= Small && RouteSwitch.Enabled;
        if (pick == null && auto) OnceMore(p, job);
        if (p.ActiveRoute != null && (pick == null || pick == p.ActiveRoute))
        {
            RouteSwitch.Busy(p);
            if (pick == null && auto) { job.Settled = true; Work(p, ev, () => OnLink(p, job)); }
            return;
        }
        if (p.ActiveRoute != null && RouteSwitch.HasRouterNow(p)) { RouteSwitch.Deactivate(p); Node.AwaitControl(p, 10_000); }
        bool shared = Shared(p);
        if (pick == "router" || (pick == "direct" && p.Plat == "windows") || (pick == Wfd.Key && !Wfd.With(p)))
        {
            // Your pick: Velox only asks, quietly, and not at all when the route is kept for this device.
            job.Settled = true;
            if (shared && auto && !Visit.IsKept(p)) Work(p, ev, () => Look(p, job, mine: true));
            return;
        }
        if (pick == null)
        {
            if (!shared || !auto) return;
            job.Settled = true;
            Auto1(p, job, left);
            return;
        }
        job.Settled = true;
        if (shared && Beside(p, pick)) Work(p, ev, () => Picked(p, job, pick, left));
        else { InWork[ev.Xfer] = 0; try { Picked(p, job, pick, left); } finally { InWork.TryRemove(ev.Xfer, out _); } }
    }

    /// <summary>The link a file runs on goes away without a break (the file just goes on over the router): Auto looks again too (v0.2.5.4).</summary>
    static void OnceMore(Peer p, OutgoingJob job)
    {
        if (job.Watched) return; job.Watched = true;
        Node.Bg(() =>
        {
            Dbg.With(p); var ev = job.Ev; var was = "";
            while (Live(ev))
            {
                Thread.Sleep(1000);
                if (ev.StartMs == 0 || ev.Paused) continue;
                var r = ev.Route;
                if (was is "direct" or "hotspot" && r == "router" && p.ActiveRoute == null && p.ManualRoute == null && !Busy(ev.Xfer) && job.Again < 2 && ev.Total - ev.Shown >= Big && !job.Home)
                { job.Again++; Dbg.Log("auto", $"{ev.Title}: the {p.NameOf(was)} link is gone and it runs over the router: Auto looks again"); Work(p, ev, () => Look(p, job)); }
                was = r;
            }
        }, "once-more");
    }

    static void Work(Peer p, TransferItem ev, Action f)
    {
        InWork[ev.Xfer] = 0;
        Node.Bg(() => { try { Dbg.With(p); f(); } catch (Exception e) { Dbg.Log("mover", e.ToString()); } finally { InWork.TryRemove(ev.Xfer, out _); } }, "mover");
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
        Sender.SetThin(p, true);
        try { if (!Trust.AwaitOpen(p, "a faster link", ms: 120_000)) { RouteSwitch.LastFail = $"{p.Name} hasn't accepted this PC yet"; ok = false; } else ok = RouteSwitch.SetUp(p, route, sending: true, quiet, h => { if (ev != null) ev.SetupRun = h; }); }
        catch (Exception e) { RouteSwitch.LastFail = e.Message; ok = false; }
        finally { if (ev != null) ev.SetupRun = null; }
        if (ok) p.LinkMine = true; else Sender.SetThin(p, false);
        Dbg.Log("mover", $"{p.NameOf(route)} {(ok ? "ready" : $"not ready ({Why()})")} after {(Proto.NowMs() - t0) / 1000.0:0.0} s");
        return ok;
    }

    static void Picked(Peer p, OutgoingJob job, string pick, long left, bool move = false)
    {
        var ev = job.Ev; var label = p.NameOf(pick);
        bool beside = Shared(p) && Beside(p, pick);
        string why = "";
        // Three tries for the phone's hotspot (v0.2.5.5), and a link that comes up and carries nothing is a failed one.
        int tries = pick == "direct" ? 3 : 2;
        for (int n = 1; n <= tries; n++)
        {
            if (!Live(ev)) return;
            if (!move && p.ManualRoute != null && p.ManualRoute != pick) { Note(p, ev, ""); return; }     // a newer pick counts (v0.2.4)
            Note(p, ev, $"Setting up {label}{(n == 1 ? "" : n == 2 ? " (second try)" : " (third try)")}…{(beside ? " The file is already on its way over the router." : "")}", "skip");
            if (Setup(p, pick, false, ev)) { if (n == 1 && !move) ev.StartFor = pick; if (Arrived(p, job, pick, false) is not { } bad) return; why = bad; }
            else why = Why();
            if (Outcome.ByUser(why) || ev.SkipSetup || Hotspot.CardProblem() != null) break;
            if (n < tries) { Dbg.Log("mover", $"{label}: once more, from scratch ({why})"); Thread.Sleep(4000); }
        }
        ev.SkipSetup = false;
        if (!Live(ev)) return;
        Node.AwaitControl(p, 10_000);
        // Ended by you, or the PC would have to leave the router in the middle of the file: said, and only the button is left.
        if (Outcome.ByUser(why) || left < Big || !beside) { Note(p, ev, $"{label} didn't work ({why}) · {Over(p, ev)}", "again:" + pick); return; }
        // The route you picked stays your pick (v0.2.5.5): it's tried again by itself, and a faster other one is only offered.
        var k = Known(p, ev.Mine);
        double router = Pace.Avg(ev, 8000); if (router <= 0) router = k.GetValueOrDefault("router");
        var o = k.Where(x => x.Key != pick && x.Key != "router" && !CostsInternet(p, x.Key) && Bad.News(p, x.Key) == null).OrderByDescending(x => x.Value).FirstOrDefault();
        if (o.Key != null && router > 0 && o.Value > router * 1.25) Node.Bg(() => { Dbg.With(p); Offer(p, job, new Auto.Way(o.Key, o.Value, true, false, Auto.Start(p, o.Key)), router, true); }, "offer");
        Later(p, ev, pick, why, k.GetValueOrDefault(pick), p.ManualRoute, () => Setup(p, pick, false, ev) ? Arrived(p, job, pick, false) : Why());
    }

    // ---------------- Auto, in four steps (see Auto.cs for the numbers) ----------------
    /// <summary>Before the first byte: with a history of these two here it's a sum; without one the router shows what it does.</summary>
    static void Auto1(Peer p, OutgoingJob job, long left)
    {
        var ev = job.Ev;
        if (left >= Auto.TestFirst && Auto.Know(p, "direct", true) <= 0 && Auto.Know(p, "hotspot", true) <= 0)
        {
            Work(p, ev, () =>
            {
                Free(ev, () => { if (CardAsk.Ask(p, ev, "These two haven't been tested here yet. Test first (about 2 minutes)?", new[] { ("test", "Test first"), ("no", "Just send") }, 20_000) == "test") TestFirst(p, ev); });
                Look(p, job);
            });
            return;
        }
        double v = Auto.Know(p, "router", true); var w = Auto.Free(p, true);
        // Nobody leaves the router for it, and the file is big (v0.2.5, the owner's rule): it runs over the router from the first
        // second, and Wi-Fi Direct is made in the same moment. If that fails, nothing was lost.
        if (w?.Route == "direct" && left >= Big && Beside(p, "direct"))
        {
            double fast = Auto.FastRouter(p, true);
            if (v > 0 && w.Known && w.Mbps < v * Auto.Equal) { job.Same = true; Dbg.Log("auto", $"{ev.Title}: the router does {Fmt.MB(v)} here, {p.NameOf("direct")} {Fmt.MB(w.Mbps)}: about the same, so it stays there"); }
            else if (fast > 0 && w.Mbps < fast * Auto.Equal) Dbg.Log("auto", $"{ev.Title}: the router does {Fmt.MB(fast)} here: no hotspot for it");
            else
            {
                Dbg.Log("auto", $"{ev.Title}: {Fmt.Size(left)} · starts over the router{(v > 0 ? $" ({Fmt.MB(v)})" : "")}, and {p.NameOf("direct")} is set up at once{(w.Mbps > 0 ? $" (expected {Fmt.MB(w.Mbps)}, {(w.Known ? "history" : "guess")})" : "")}");
                Work(p, ev, () => Go(p, job, w, v)); return;
            }
        }
        if (v > 0 && w is { Known: true } && Weigh(p, ev, v, w, left, "known") == "go")
        {
            // A PC that has to leave the router ("Always") can't carry the file over it at the same time.
            if (Beside(p, w.Route)) Work(p, ev, () => Go(p, job, w, v)); else First(p, job, w, v);
            return;
        }
        var c = Auto.Paid(p, true);
        if (v > 0 && c is { Known: true } && !p.StayPicked && Weigh(p, ev, v, c, left, "known") == "ask") { Work(p, ev, () => Free(ev, () => Offer(p, job, c, v))); return; }
        Work(p, ev, () => Look(p, job));
    }

    /// <summary>The fast link first, and the whole file over it: only for one that takes a device off the router ("Always").</summary>
    static void First(Peer p, OutgoingJob job, Auto.Way w, double v)
    {
        var ev = job.Ev; var ready = new ManualResetEventSlim(false);
        Work(p, ev, () => { try { Go(p, job, w, v, ready.Set); } finally { ready.Set(); } });
        ready.Wait(60_000);
    }

    /// <summary>Waits until data flows, then 5 s more, and looks until two looks agree (10 s at most). The speed, or 0.</summary>
    static double Watch5(TransferItem ev)
    {
        for (long until = Proto.NowMs() + 60_000; Live(ev) && (ev.StartMs == 0 || ev.Paused || ev.Shown <= Interlocked.Read(ref ev.Skipped)) && Proto.NowMs() < until;) Thread.Sleep(200);
        long t0 = Proto.NowMs(); var looks = new List<double>();
        Thread.Sleep(Auto.LookMs);
        while (Live(ev) && !ev.Paused)
        {
            if (Pace.Avg(ev, 2500) is > 0 and var x) looks.Add(x);
            if (Auto.Settled(looks) != null || Proto.NowMs() - t0 >= Auto.LookMs + Auto.MoreMs) break;
            Thread.Sleep(1000);
        }
        if (!Live(ev) || ev.Paused || looks.Count == 0) return 0;
        double v = Auto.Settled(looks) ?? looks.TakeLast(2).Min();
        Dbg.Log("auto", $"{ev.Title}: {ev.Via} {Fmt.MB(v)} (looks: {string.Join(", ", looks.Select(Auto.Mb))})");
        return v;
    }

    /// <summary>Step 2 without a history: the router's 5 seconds, then the table. [mine]: Router was picked by hand, so only a question.</summary>
    static void Look(Peer p, OutgoingJob job, bool mine = false, string skip = "", double was = 0, bool again = true)
    {
        var ev = job.Ev; double v = Watch5(ev);
        if (v <= 0 || ev.Route != "router" || p.ManualRoute != (mine ? "router" : null)) return;
        // A test of the last hour says the two are about the same (v0.2.5.4): one slow look isn't enough. Once more in 5 s, and only what's slow then counts.
        if (!mine && again && job.Same && skip.Length == 0 && Auto.Know(p, "router", true) is > 0 and var k && v * Auto.Equal < k)
        { Dbg.Log("auto", $"{ev.Title}: {Fmt.MB(v)}, though the router does {Fmt.MB(k)} here: looking once more before anything moves"); Thread.Sleep(5_000); Look(p, job, again: false); return; }
        Auto.Note(p, "router", true, v, Auto.Say.Gap);
        if (ev.DiskSlow) { Dbg.Log("auto", $"{ev.Title}: {Fmt.MB(v)}, and the storage is the slow part: staying"); return; }
        // It was better than the router after all: back onto it.
        var no = was > v * Auto.Equal ? "" : skip; long left = Math.Max(0, ev.Total - ev.Shown);
        Auto.Way? w = Auto.Free(p, true, no), c = Auto.Paid(p, true, no);
        if (mine)
        {
            // Never by the number alone (v0.2.5.2): what costs nobody the internet comes first, the other only when it's clearly faster.
            var b = w != null && (c == null || !Auto.Clearly(left, c, w)) ? w : c;
            if (b != null && Weigh(p, ev, v, b, left, "after 5 s", mine: true) != "stay") Free(ev, () => Offer(p, job, b, v, true));
            return;
        }
        if (w == null && c == null) { Dbg.Log("auto", $"{ev.Title}: router {Fmt.MB(v)}, and no other route between these two right now"); return; }
        if (w != null && Weigh(p, ev, v, w, left, "after 5 s") == "go") { Go(p, job, w, v); return; }
        if (c != null && !p.StayPicked && Weigh(p, ev, v, c, left, "after 5 s") == "ask") Free(ev, () => Offer(p, job, c, v));
    }

    /// <summary>A link is open already: the file starts on it, and it gets the same 5 seconds.</summary>
    static void OnLink(Peer p, OutgoingJob job)
    {
        var ev = job.Ev; if (p.ActiveRoute is not { } r) return;
        double v = Watch5(ev);
        if (v <= 0 || ev.Route != r || p.ManualRoute != null) return;
        Auto.Note(p, r, true, v, Auto.Say.Gap, r == "direct" ? p.LinkFreq : 0);
        if (ev.DiskSlow || !p.LinkMine) return;       // a link this PC didn't make is used, never closed by itself
        long left = Math.Max(0, ev.Total - ev.Shown); var label = p.NameOf(r);
        if (v < Auto.Slow)
        {
            // Something is wrong with this link (2.4 GHz, two channels, distance): home, and the normal rules from there.
            // Once on a fast link a file stays there (the owner's rule, 26 Dec), unless the router is really there for both and
            // was measured clearly faster.
            double rt = Auto.Know(p, "router", true);
            if (left * 8.0 / (v * 1e6) < Auto.AskMinS || rt <= v * 1.25 || !RouterThere(p)) return;
            Dbg.Log("auto", $"{ev.Title}: only {Fmt.MB(v)} on {label}: back to the router first");
            Note(p, ev, $"{label} is slow here ({Auto.Mb(v)} MB/s): trying the router");
            job.Home = true;
            Around(p, "the router", () => RouteSwitch.Deactivate(p));
            Look(p, job, skip: r, was: v);
            return;
        }
        Better(p, job, v, left, r);
    }

    /// <summary>On a fast link: is another one worth changing for? If somebody pays for it, that's only ever a question, and a rare one.</summary>
    static void Better(Peer p, OutgoingJob job, double v, long left, string on)
    {
        var ev = job.Ev; if (p.StayPicked) return;
        Auto.Way? f = Auto.Free(p, true, on) is { Known: true } a ? a : null, c = Auto.Paid(p, true, on) is { Known: true } b ? b : null;
        var w = f != null && (c == null || !Auto.Clearly(left, c, f)) ? f : c;
        if (w == null) return;
        var what = Weigh(p, ev, v, w, left, "after 5 s", p.NameOf(on));
        if (what == "go") Pausing(p, job, w.Route, v, true); else if (what == "ask") Free(ev, () => Offer(p, job, w, v));
    }

    /// <summary>Both devices are on the router right now, whatever link carries the file.</summary>
    static bool RouterThere(Peer p) => p.Addrs.TryGetValue("router", out var r) && Proto.NowMs() - p.Seen.GetValueOrDefault("router") < 15_000 && Lan.All().Any(a => a.Net == Proto.Net(r));

    /// <summary>The sum, and its one line in the log.</summary>
    static string Weigh(Peer p, TransferItem ev, double v, Auto.Way w, long left, string how, string on = "router", bool mine = false)
    {
        // Routes are compared by what they carry; the time by what a file really gets there, storage included (v0.2.5.5).
        double m = ev.DiskSlow ? Auto.AsFile(p, true, w.Mbps) : w.Mbps;      // only while a storage holds this very file back (v0.2.5.6)
        var what = Auto.Decide(v, left, m, w.Cost, w.SetupS);
        Dbg.Log("auto", $"{ev.Title}: {on} {Fmt.MB(v)} ({how}) · {Fmt.Size(left)} left · {p.NameOf(w.Route)} expected {(w.Mbps > 0 ? Fmt.MB(w.Mbps) : "faster")} ({(w.Known ? "history" : w.Mbps > 0 ? "guess" : "never tried")})" +
            (w.Mbps <= 0 ? "" : Auto.Saves(v, left, m, w.SetupS) is > 0 and var sv ? $" · saves {Auto.Time(sv)}" : " · would take longer") + " · " + (what == "go" ? (mine ? "asking (the route is your pick)" : "moving by itself") : what == "ask" ? "asking" : "staying"));
        return what;
    }

    /// <summary>Step 3, nobody loses anything: the faster link next to the running file (or before it), then the file moves.</summary>
    static void Go(Peer p, OutgoingJob job, Auto.Way w, double v, Action? ready = null)
    {
        var ev = job.Ev; var label = p.NameOf(w.Route);
        if (!Beside(p, w.Route) && ev.StartMs > 0) { Pausing(p, job, w.Route, v, true); return; }
        double s = Auto.Saves(v, Math.Max(0, ev.Total - ev.Shown), w.Mbps, w.SetupS);
        Note(p, ev, w.Mbps > 0 && s >= 1 ? $"{label}: saves about {Auto.Time(s)}" : $"{label} is probably faster: setting it up", "skip");
        // Three tries at most; the file runs all the time (v0.2.5). The second one comes at once (v0.2.5.3), the third after 10 s. This PC's hotspot next to its router halves the
        // running file's speed with every try (v0.2.5.2): once is enough.
        string fair = "", last = ""; int tries = w.Route == "hotspot" && !Lan.HasCable() ? 1 : 3;
        for (int n = 1; n <= tries; n++)
        {
            bool ok = Setup(p, w.Route, true, ev);
            ready?.Invoke();
            // Up, but nothing gets through (v0.2.5.5): a failed try like any other. It used to end Auto after the first one.
            string why;
            if (ok) { if (n == 1) ev.StartFor = w.Route; if (Arrived(p, job, w.Route, true, was: v) is not { } bad) return; why = bad; } else why = Why();
            last = why;
            if (!Bad.Unfair(p, why)) fair = why;
            if (!Live(ev)) break;
            if (Outcome.ByUser(why) || ev.SkipSetup) { Note(p, ev, $"Skipped · {Over(p, ev)}", "again:" + w.Route); ev.SkipSetup = false; return; }
            Node.AwaitControl(p, 10_000);
            if (n == tries || ev.Total - ev.Shown < Small) break;
            Note(p, ev, $"{label} isn't up yet ({why}) · {Over(p, ev)}, {(n == 1 ? "trying again" : "one more try in 10 s")}", "skip");
            // Only while the file really flows: after a break it goes on first.
            if (n > 1) Thread.Sleep(5_000); int flowing = 0;
            for (long until = Proto.NowMs() + 120_000; Live(ev) && Proto.NowMs() < until && flowing < (n == 1 ? 1 : 5);) { Thread.Sleep(1000); flowing = ev.StartMs > 0 && !ev.Paused && Pace.Avg(ev, 3_000) > 0 ? flowing + 1 : 0; }
            if (!Live(ev) || p.ManualRoute != null || ev.SkipSetup) { ev.SkipSetup = false; Note(p, ev, ""); return; }
            if (p.ActiveRoute is { } up) { Arrived(p, job, up, true, was: v); return; }
        }
        if (fair.Length > 0) Bad.Failed(p, w.Route, fair);
        if (!Live(ev)) return;
        // The same file gets one more round (v0.2.5.5): alone, it rode the router to its end.
        Later(p, ev, w.Route, last, w.Mbps, null, () => Setup(p, w.Route, true, ev) ? Arrived(p, job, w.Route, true, was: Pace.Avg(ev, 8_000)) : Why());
    }

    /// <summary>Step 3, somebody would lose the internet: a quiet question on the card, and the file goes on meanwhile.</summary>
    static void Offer(Peer p, OutgoingJob job, Auto.Way w, double v, bool mine = false)
    {
        var ev = job.Ev; var label = p.NameOf(w.Route);
        long left = Math.Max(0, ev.Total - ev.Shown);
        double x = w.Known && v > 0 ? w.Mbps / v : 0;
        var fast = x >= 1.95 ? $"about {Math.Round(x):0}× faster" : x > 0 ? $"about {Auto.Time(Auto.Saves(v, left, w.Mbps, w.SetupS))} faster" : "probably faster";
        double secs = left * 8.0 / ((w.Mbps > 0 ? w.Mbps : Auto.Slow) * 1e6);
        bool offline = !Beside(p, w.Route);
        var price = offline ? $" {(p.Plat == "windows" ? "One of the two PCs" : Node.MyName)} has no internet while it's on (this file: about {Auto.Time(secs)})." : "";
        var stay = ("no", ev.Route is "router" or "" ? "Stay on the router" : "Stay");
        var opts = !mine && offline ? new[] { ("always", "Always"), ("one", "Only this file"), stay } : new[] { ("one", "Switch"), stay };
        if (p.StayPicked || mine && v >= Auto.Fine) return;
        var key = CardAsk.Ask(p, ev, (mine ? $"The router does {Auto.Mb(v)} MB/s here. " : "") + $"{label} is {fast}.{price}", opts);
        if (key.Length == 0) return;
        if (key == "no") { Note(p, ev, ""); p.StayPicked = true; return; }      // not asked again in this visit
        if (key == "always") Auto.SetAlways(p, true);
        if (mine) { RouteSwitch.SetManual(p, w.Route); return; }       // as if you had picked it yourself now
        Yes(p, ev, w.Route);
    }

    /// <summary>"Test first": the file waits (you asked for it), the test runs, and the file goes on with what was learned.</summary>
    static void TestFirst(Peer p, TransferItem ev)
    {
        Note(p, ev, "Waiting for the speed test…");
        Turn.Pin(ev.Xfer, true);
        Sender.UserPause(p, ev, true, moving: "the fastest route");
        for (long until = Proto.NowMs() + 15_000; !Sender.IsParked(ev.Xfer) && !ev.Finished && Proto.NowMs() < until;) Thread.Sleep(200);
        try { Race.Run(p, null, false, nested: true); } catch (Exception e) { Dbg.Log("test", "test first: " + e.Message); }
        Node.AwaitControl(p, 15_000);
        Note(p, ev, ""); Turn.Pin(ev.Xfer, false);
        if (!ev.Finished) Sender.UserPause(p, ev, false);
    }

    /// <summary>Nothing else holds this file while a question waits.</summary>
    static void Free(TransferItem ev, Action f) { InWork.TryRemove(ev.Xfer, out _); f(); if (Live(ev)) InWork[ev.Xfer] = 0; }

    /// <summary>A file is done: once per pair, one quiet line that a test would find the fastest route.</summary>
    public static void Finished(Peer p, TransferItem ev)
    {
        if (!ev.Ok || !ev.Mine || ev.Total < Big || p.ManualRoute != null || Auto.Tested(p) || Settings.Get("autotest_" + p.Id).Length > 0) return;
        Settings.Set("autotest_" + p.Id, "1");
        ev.MoveNote = (ev.MoveNote.Length == 0 ? "" : ev.MoveNote + "\n") + "Find the fastest route between these two? (about 2 minutes)"; ev.MoveAct = "test";
        Ui.Run(ev.RaiseAll);
    }
    /// <summary>The card asks for a test: the window runs it (its panel shows the progress).</summary>
    public static event Action<Peer>? WantTest;

    /// <summary>
    /// The link is up: the rest of the file goes over it. Moved by itself, it has to be faster than the router was. Null: that's settled, one
    /// way or the other. Else why the link carried nothing (v0.2.5.5): it's closed again, and the try counts as a failed one.
    /// </summary>
    static string? Arrived(Peer p, OutgoingJob job, string route, bool byItself, string prefix = "", string again = "", double was = 0)
    {
        var ev = job.Ev; var label = p.NameOf(route);
        double before = Pace.Avg(ev, 10_000); if (before <= 0) before = was;
        if (!Live(ev)) return null;
        bool Flows() => ev.StartMs > 0 && !ev.Paused;
        // Paused by hand (v0.2.5.2): nothing waits for it, and no route is blamed for it. It goes on over this link after Resume.
        bool Held() { if (!ev.ByHand) return false; Note(p, ev, $"Paused · {label} is ready for it"); return true; }
        if (Held()) return null;
        // Set up before any data flowed, in the job's own turn (the tries came first): the file simply starts there.
        if (!byItself && ev.StartMs == 0 && !Sender.IsParked(ev.Xfer)) { Note(p, ev, prefix.Length > 0 ? prefix + $"sending over {label}" : "", again.Length > 0 ? "again:" + again : ""); return null; }
        for (long until = Proto.NowMs() + 20_000; Live(ev) && !Flows() && !ev.ByHand && p.ActiveRoute == route && Proto.NowMs() < until;) Thread.Sleep(200);
        if (Held()) return null;
        if (Live(ev) && ev.Route != route)
        {
            var r = Sender.Shift(p, ev);
            if (r == null) { Note(p, ev, $"Moving to {label}…"); Sender.Move(p, ev, label, route); }
            else if (r.Length > 0)
            {
                // Up, and nothing gets through: closed again. The file never noticed.
                Dbg.Log("mover", $"{label} came up but didn't carry the file ({r})"); Sender.SetThin(p, false);
                if (p.ActiveRoute == route && ev.Route != route) RouteSwitch.Deactivate(p);
                return Live(ev) ? "it came up, but nothing got through" : null;
            }
        }
        for (long until = Proto.NowMs() + 40_000; Live(ev) && Proto.NowMs() < until && !ev.ByHand && !(ev.Route == route && Flows());) Thread.Sleep(200);
        if (!Live(ev)) { Note(p, ev, ""); return null; }
        if (Held()) return null;
        if (ev.Route != route) { if (p.ActiveRoute == route) RouteSwitch.Deactivate(p); return "it came up, but didn't carry the file"; }
        long t0 = Proto.NowMs(), left0 = Math.Max(0, ev.Total - ev.Shown);
        if (byItself && was > 0) Note(p, ev, $"On {label}");
        // It broke meanwhile: that says nothing about its speed, and the file is already going on by itself (v0.2.5).
        int br = job.Cuts; bool Broke() => job.Cuts != br || ev.Route != route || p.ActiveRoute != route || !Flows();
        // Nothing is judged until 5 s after the old link was let go of (v0.2.5.3).
        while (Proto.NowMs() - t0 < 13_000 || Proto.NowMs() < Interlocked.Read(ref ev.SettleAt) + 8_000) { Thread.Sleep(1000); if (!Live(ev)) { Gain(ev, left0, t0, Math.Max(before, ev.RouterDid), label); return null; } if (job.Cuts != br) return null; }
        if (Broke()) return null;
        double v = Pace.Avg(ev, 8_000);
        var line = prefix + (before > 0 ? $"Moved to {label} · {Auto.Mb(before)} → {Auto.Mb(v)} MB/s" : $"On {label} · {Auto.Mb(v)} MB/s");
        var act = again.Length > 0 ? "again:" + again : "back";
        if (!byItself || before <= 0) { Note(p, ev, line, act); return null; }
        if (v < before && ev.DiskSlow) { Note(p, ev, $"On {label} · the storage is the slow part here", "back"); return null; }
        // Once on a fast link a file stays there, unless the router was clearly faster and is still there for both.
        if (v * 1.25 < before && RouterThere(p)) { Back(p, ev, route, $"Back on the router: {label} was slower here ({Auto.Mb(v)} against {Auto.Mb(before)} MB/s)"); return null; }
        Note(p, ev, line, act);
        Node.Bg(() => { Dbg.With(p); Better(p, job, v, Math.Max(0, ev.Total - ev.Shown), route); }, "better");
        // Good at first, bad later (someone walks away): under the router's speed for 15 s in a row → back, once.
        int low = 0;
        while (Live(ev) && ev.Route == route && p.ActiveRoute == route)
        {
            Thread.Sleep(1000);
            if (ev.Paused) { low = 0; continue; }
            if (p.ManualRoute != null) return null;
            if (ev.DiskSlow) { low = 0; continue; }
            low = Pace.Avg(ev, 5000) * 1.25 < before ? low + 1 : 0;
            if (job.Cuts != br) return null;
            if (low >= 15 && !Broke() && RouterThere(p)) { Back(p, ev, route, $"Back on the router: {label} got slower than the router was ({Auto.Mb(Pace.Avg(ev, 5000))} against {Auto.Mb(before)} MB/s)"); return null; }
        }
        if (!Live(ev)) Gain(ev, left0, t0, Math.Max(before, ev.RouterDid), label);
        return null;
    }

    /// <summary>What moving by itself really brought, in the log.</summary>
    static void Gain(TransferItem ev, long left, long t0, double router, string label)
    {
        if (!ev.Finished || router <= 0) return;
        double took = ((ev.EndMs > t0 ? ev.EndMs : Proto.NowMs()) - t0) / 1000.0;
        Dbg.Log("auto", $"{ev.Title}: the last {Fmt.Size(left)} took {Auto.Time(took)} on {label}; the router would have needed {Auto.Time(left * 8.0 / (router * 1e6))}");
    }

    static void Back(Peer p, TransferItem ev, string route, string line)
    {
        if (Sender.JobOf(ev.Xfer) is { } jb) jb.Home = true;
        Bad.Slow(p, route); Auto.Note(p, route, true, Pace.Avg(ev, 10_000), Auto.Say.Half, route == "direct" ? p.LinkFreq : 0);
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
        if (Ui.Get(() => p.Events.OfType<TransferItem>().Any(e => Live(e) && e.StartMs > 0 && !e.Paused && e.Route != p.Route))) Around(p, p.NameOf(p.Route), () => { });
    }

    /// <summary>The button on the card's line.</summary>
    public static void Act(Peer p, TransferItem ev)
    {
        var a = ev.MoveAct;
        if (a == "skip") { ev.SkipSetup = true; Note(p, ev, "Skipped · sending over the router"); Budget.StopRun(ev.SetupRun); JoinWait.Skip(); }
        else if (a == "test") { ev.MoveAct = ""; int nl = ev.MoveNote.LastIndexOf('\n'); ev.MoveNote = nl < 0 ? "" : ev.MoveNote[..nl]; Ui.Run(ev.RaiseAll); WantTest?.Invoke(p); }
        else if (a == "back") { Note(p, ev, "Moving to the router…"); RouteSwitch.SetManual(p, "router"); Note(p, ev, "On the router (your pick)"); }
        else if (a.StartsWith("now:")) { ev.MoveAct = ""; ev.TryNow = true; Ui.Run(ev.RaiseAll); }
        else if (a.StartsWith("again:") && Sender.JobOf(ev.Xfer) is { } job && !Busy(ev.Xfer))
        {
            var r = a[6..];
            Work(p, ev, () => { if (Beside(p, r)) Picked(p, job, r, Math.Max(0, ev.Total - ev.Shown), true); else Pausing(p, job, r, Pace.Avg(ev, 10_000), false); });
        }
    }

    /// <summary>"Yes" to a faster route during a transfer.</summary>
    public static void Yes(Peer p, TransferItem ev, string route)
    {
        if (Sender.JobOf(ev.Xfer) is not { } job) return;
        if (Beside(p, route)) Work(p, ev, () => Picked(p, job, route, Math.Max(0, ev.Total - ev.Shown), true));
        else Work(p, ev, () => Pausing(p, job, route, Pace.Avg(ev, 10_000), false));
    }

    /// <summary>A device has to leave the router for [route]: the file waits a few seconds, then goes on there (or on the router).</summary>
    static void Pausing(Peer p, OutgoingJob job, string route, double v, bool byItself)
    {
        var ev = job.Ev; var label = p.NameOf(route); bool ok = false;
        Note(p, ev, $"Moving to {label}…");
        Around(p, label, () => ok = Setup(p, route, byItself, ev));
        if (!ok)
        {
            if (byItself && !Bad.Unfair(p, Why())) Bad.Failed(p, route, Why());
            Note(p, ev, $"{label} didn't work ({Why()}) · {Over(p, ev)}", "again:" + route); return;
        }
        if (Arrived(p, job, route, byItself, was: v) is { } w) { if (byItself) Bad.Failed(p, route, w); Note(p, ev, $"{label} didn't work ({w}) · {Over(p, ev)}", "again:" + route); }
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

    /// <summary>A test someone started says how it is now: what automatic moves learned about [p] is forgotten.</summary>
    public static void Forget(Peer p) => Bad.Forget(p);
}
