using System.Collections.Concurrent;

namespace Velox.Core;

/// <summary>A question in the chat: move this transfer onto a faster link? (Switch / Keep)</summary>
public sealed class SwitchItem : EventItem
{
    public SwitchItem(string xfer, string route, string text) { Xfer = xfer; Route = route; Text = text; }
    public string Xfer { get; }
    public string Route { get; }
    public string Text { get; }
    public volatile bool Answered;
}

/// <summary>
/// Moving a running transfer onto a faster link (v0.2.2 rule: a question isn't forcing, so it may be asked any time,
/// also when the route was picked by hand; the route itself never changes without a yes). Asked when it's slower than
/// 40 MB/s now, the other route measured clearly faster before (25% or more), and enough is left. After "Keep", the
/// same transfer may ask again about 2 minutes later if it's still slow.
/// </summary>
public static class MidSwitch
{
    const double FastEnough = 320;        // Mbit/s = 40 MB/s
    const double MinGain = 1.25;
    const double MinLeftSecs = 30;        // a switch costs ~15 s: not worth it near the end
    const long FreshMs = 7L * 86400_000;
    static readonly ConcurrentDictionary<string, byte> Watched = new();
    /// <summary>Per transfer: not asked again before this.</summary>
    static readonly ConcurrentDictionary<string, long> NotBefore = new();
    const long AgainMs = 120_000;

    /// <summary>Watches a transfer this PC is sending; asks if a switch would clearly pay off.</summary>
    public static void Watch(Peer p, TransferItem ev)
    {
        if (!Watched.TryAdd(ev.Xfer, 0)) return;
        Node.Bg(() =>
        {
            try
            {
                while (!ev.Finished && !ev.Cancelled)
                {
                    Thread.Sleep(2000);
                    if (ev.Paused || ev.Moving.Length > 0 || ev.StartMs == 0 || Proto.NowMs() - ev.StartMs < 8000) continue;
                    if (Proto.NowMs() < NotBefore.GetValueOrDefault(ev.Xfer) || Ui.Get(() => p.Events.OfType<SwitchItem>().Any(x => x.Xfer == ev.Xfer))) continue;
                    var c = Candidate(p, ev);
                    if (c == null) continue;
                    var (route, mbps) = c.Value;
                    Dbg.Log("switch", $"{ev.Title}: {Fmt.MB(ev.LiveMbps)} on {Proto.RouteLabel(ev.Route)}; {Race.Label(route)} measured {Fmt.MB(mbps)}: asking");
                    p.Add(new SwitchItem(ev.Xfer, route,
                        $"{Race.Label(route)} measured {Fmt.N(mbps / 8)} MB/s last time ({ev.Title} is going at {Fmt.N(ev.LiveMbps / 8)} MB/s). Switch? The transfer pauses for a few seconds." + (p.ManualRoute != null ? " It becomes your chosen route." : "")));
                }
            }
            catch (Exception e) { Dbg.Log("switch", e.Message); }
            finally
            {
                Watched.TryRemove(ev.Xfer, out _);
                // A question about a transfer that's over means nothing any more.
                Ui.Run(() => { foreach (var s in p.Events.OfType<SwitchItem>().Where(x => x.Xfer == ev.Xfer).ToList()) p.Events.Remove(s); });
            }
        }, "mid-switch");
    }

    static (string route, double mbps)? Candidate(Peer p, TransferItem ev)
    {
        if (p.Plat != "android") return null;
        if (ev.Route.Length > 0 && ev.Route != "router") return null;           // already on a fast link
        double v = ev.LiveMbps;
        if (v <= 0 || v >= FastEnough) return null;                             // fast enough: never interrupt
        long left = Math.Max(0, ev.Total - ev.Shown);
        if (left * 8.0 / (v * 1_000_000) < MinLeftSecs) return null;
        var best = RouteSwitch.Summary(p)
            .Where(x => x.route != "router" && x.ok && x.mbps >= v * MinGain && Proto.NowMs() - x.at < FreshMs)
            .Where(x => x.route != "direct" || Wlan.HasWifi())
            .OrderByDescending(x => x.mbps).FirstOrDefault();
        return best.route == null ? null : (best.route, best.mbps);
    }

    /// <summary>The user answered on this PC.</summary>
    public static void Answer(Peer p, SwitchItem s, bool yes)
    {
        if (s.Answered) return;
        s.Answered = true;
        NotBefore[s.Xfer] = Proto.NowMs() + AgainMs;
        p.Remove(s);
        var ev = Ui.Get(() => p.Events.OfType<TransferItem>().FirstOrDefault(x => x.Xfer == s.Xfer));
        if (ev == null || ev.Finished) return;
        var label = Race.Label(s.Route);
        if (!yes) { p.Add(new InfoItem($"Keeping {ev.Title} on the router")); return; }
        p.Add(new InfoItem($"Moving {ev.Title} to {label}…"));
        double before = ev.LiveMbps;
        Sender.UserPause(p, ev, true, moving: label);
        for (long until = Proto.NowMs() + 15_000; !Sender.IsParked(ev.Xfer) && !ev.Finished && Proto.NowMs() < until;) Thread.Sleep(300);
        if (ev.Finished) return;
        bool ok;
        try { ok = RouteSwitch.SwitchNow(p, s.Route, sending: true); } catch (Exception e) { Dbg.Log("switch", e.Message); ok = false; }
        // A yes on a hand-picked route: the new route is the pick now, on both devices.
        if (ok && p.ManualRoute != null && p.ManualRoute != s.Route) { p.ManualRoute = s.Route; Node.Publish(); }
        if (ok) Node.Bg(() => { Thread.Sleep(20_000); if (!ev.Finished && !ev.Paused) Dbg.Log("switch", $"after moving to {label}: {Fmt.MB(ev.LiveMbps)} (before: {Fmt.MB(before)})"); }, "moved");
        p.Add(new InfoItem(ok ? $"Moved to {label}" : $"Couldn't set up {label}; continuing over the router"));
        Sender.UserPause(p, ev, false);
    }
}
