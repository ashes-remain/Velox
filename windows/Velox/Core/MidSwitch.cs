using System.Collections.Concurrent;
using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>
/// A question in the chat: move this transfer onto a faster link? The file goes on meanwhile. v0.2.3: it shows in both
/// chats; whoever answers first decides for both.
/// </summary>
public sealed class SwitchItem : EventItem
{
    public sealed record Choice(string Key, string Label, bool First, SwitchItem Item);
    public SwitchItem(string xfer, string route, string text, IEnumerable<(string key, string label)> options, string? id = null, bool remote = false)
    { Xfer = xfer; Route = route; Text = text; Id = id ?? Guid.NewGuid().ToString("N")[..8]; Remote = remote; Options = options.Select((o, i) => new Choice(o.key, o.label, i == 0, this)).ToList(); }
    public string Id { get; }
    public bool Remote { get; }
    public string Xfer { get; }
    public string Route { get; }
    public string Text { get; }
    public List<Choice> Options { get; }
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
                    // A better link is on its way already, or this one was just made.
                    if (Mover.Busy(ev.Xfer)) { NotBefore[ev.Xfer] = Proto.NowMs() + 15_000; continue; }
                    var c = Candidate(p, ev);
                    if (c == null) continue;
                    var (route, mbps) = c.Value; double v = ev.LiveMbps;
                    Dbg.Log("switch", $"{ev.Title}: {Fmt.MB(v)} on {Proto.RouteLabel(ev.Route)}; {Race.Label(route)} measured {Fmt.MB(mbps)}: asking");
                    var label = Race.Label(route);
                    var off = Mover.CostsInternet(p, route) ? $" {Node.MyName} is offline while it's on." : "";
                    var brief = $"{label} is about {(mbps / v).ToString("0.#", System.Globalization.CultureInfo.InvariantCulture)}× faster ({Fmt.N(mbps / 8)} against {Fmt.N(v / 8)} MB/s)";
                    (string, string)[] opts = p.ManualRoute == null ? new[] { ("yes", "Switch"), ("no", "Keep") }
                        : new[] { ("one", "Move this one"), ("auto", "Use Auto from now on"), ("no", $"Keep the {Proto.RouteLabel(p.ManualRoute).ToLowerInvariant()}") };
                    var s = new SwitchItem(ev.Xfer, route, $"{brief}. {ev.Title} goes on meanwhile.{off}", opts);
                    p.Add(s);
                    bool sound = Heard.TryAdd(ev.Xfer, 0);
                    Node.Send(p, Proto.Obj(("t", "swq_show"), ("sid", s.Id), ("xfer", ev.Xfer), ("route", route), ("text", s.Text), ("short", brief + "." + off), ("sound", sound),
                        ("opts", new JsonArray(opts.Select(o => (JsonNode?)new JsonArray(o.Item1, o.Item2)).ToArray()))));
                    Asked?.Invoke(p, s, brief + "." + off, sound);
                }
            }
            catch (Exception e) { Dbg.Log("switch", e.Message); }
            finally
            {
                Watched.TryRemove(ev.Xfer, out _);
                // A question about a transfer that's over means nothing any more.
                foreach (var s in Ui.Get(() => p.Events.OfType<SwitchItem>().Where(x => x.Xfer == ev.Xfer && !x.Remote).ToList(), new())) { s.Answered = true; Close(p, s); Node.Send(p, Proto.Obj(("t", "swq_done"), ("sid", s.Id))); }
                Heard.TryRemove(ev.Xfer, out _);
            }
        }, "mid-switch");
    }

    static (string route, double mbps)? Candidate(Peer p, TransferItem ev)
    {
        if (ev.Route.Length > 0 && ev.Route != "router") return null;           // already on a fast link
        double v = ev.LiveMbps;
        if (v <= 0 || v >= FastEnough) return null;                             // fast enough: never interrupt
        long left = Math.Max(0, ev.Total - ev.Shown);
        if (left * 8.0 / (v * 1_000_000) < MinLeftSecs) return null;
        var best = Mover.Known(p, true).Where(x => x.Key != "router" && x.Value >= v * MinGain && !Mover.SlowerHere(p, x.Key)).OrderByDescending(x => x.Value).FirstOrDefault();
        return best.Key == null ? null : (best.Key, best.Value);
    }

    /// <summary>A question is there: the notification (with sound the first time) if its chat isn't on screen.</summary>
    public static event Action<Peer, SwitchItem, string, bool>? Asked;
    public static event Action<Peer, SwitchItem>? Closed;
    /// <summary>Transfers already asked about once: the next time makes no sound.</summary>
    static readonly ConcurrentDictionary<string, byte> Heard = new();
    static void Close(Peer p, SwitchItem s) { p.Remove(s); Closed?.Invoke(p, s); }

    /// <summary>The other device asks: the same question here; an answer goes back to it.</summary>
    public static void OnShow(Peer p, JsonObject j)
    {
        if (j["opts"] is not JsonArray a) return;
        var s = new SwitchItem(Proto.S(j, "xfer"), Proto.S(j, "route"), Proto.S(j, "text"), a.OfType<JsonArray>().Select(o => (o[0]!.GetValue<string>(), o[1]!.GetValue<string>())).ToList(), Proto.S(j, "sid"), remote: true);
        p.Add(s); Asked?.Invoke(p, s, Proto.S(j, "short", s.Text), Proto.B(j, "sound"));
    }

    static SwitchItem? Find(Peer p, string id) => Ui.Get(() => p.Events.OfType<SwitchItem>().FirstOrDefault(x => x.Id == id));

    public static void OnAnswer(Peer p, JsonObject j)
    {
        if (Find(p, Proto.S(j, "sid")) is not { Remote: false } s) return;
        var key = Proto.S(j, "key");
        p.Add(new InfoItem($"Answered on {p.Name}: {s.Options.FirstOrDefault(o => o.Key == key)?.Label ?? key}"));
        Answer(p, s, key);
    }

    public static void OnDone(Peer p, JsonObject j) { if (Find(p, Proto.S(j, "sid")) is { } s) { s.Answered = true; Close(p, s); } }

    /// <summary>The user answered on this PC.</summary>
    public static void Answer(Peer p, SwitchItem s, string key)
    {
        if (s.Answered) return;
        s.Answered = true;
        Close(p, s);
        if (s.Remote) { Node.SendAny(p, Proto.Obj(("t", "swq_answer"), ("sid", s.Id), ("key", key))); return; }
        Node.Send(p, Proto.Obj(("t", "swq_done"), ("sid", s.Id)));
        // Kept with a pick by hand: not asked again in this transfer.
        NotBefore[s.Xfer] = key == "no" && p.ManualRoute != null ? long.MaxValue : Proto.NowMs() + AgainMs;
        var ev = Ui.Get(() => p.Events.OfType<TransferItem>().FirstOrDefault(x => x.Xfer == s.Xfer));
        if (ev == null || ev.Finished) return;
        if (key == "no") { p.Add(new InfoItem($"Keeping {ev.Title} on {Proto.RouteLabel(ev.Route)}")); return; }
        if (key == "auto") RouteSwitch.SetManual(p, "auto");
        var pick = p.ManualRoute;
        Mover.Yes(p, ev, s.Route);
        // "Move this one": when it's over, back to the route you picked.
        if (key == "one" && pick != null) Node.Bg(() =>
        {
            while (!ev.Finished) Thread.Sleep(1000);
            Thread.Sleep(3000);
            if (p.ManualRoute == pick && p.ActiveRoute == s.Route && Volatile.Read(ref Node.ActiveBulk) == 0 && p.Queue.Count == 0) { Dbg.Log("switch", $"back to {Proto.RouteLabel(pick)}: only that transfer was moved"); RouteSwitch.SetManual(p, pick); }
        }, "moved-one");
    }
}
