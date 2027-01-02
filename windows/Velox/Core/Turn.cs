using System.Collections.Concurrent;
using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>
/// One thing at a time (v0.2.5.4, the owner's rule): the first come runs to its end, everything else queues, on both devices
/// and with any third one. A file, a speed test and a route picked by hand each need both of their devices; they get both or
/// neither. This is one device's desk; the phone has the same one in Turn.kt.
/// </summary>
public sealed class Desk
{
    public sealed class Hold
    {
        public string Id = "", Peer = "", Kind = "", What = ""; public bool Here;
        public long Seen;
        /// <summary>A broken link keeps its place until then (0: it's simply held).</summary>
        public long FreeAt;
        /// <summary>Since when it waited on this desk.</summary>
        public long First;
        /// <summary>Held here, and the other device hasn't said yes yet: nothing runs, so nobody is told that it does.</summary>
        public bool Trial;
        /// <summary>When its job was last looked for on this device.</summary>
        public long Looked;
    }
    public sealed class Wait { public string Id = "", Peer = "", Kind = ""; public long Since, First, At; public bool Elsewhere; }

    /// <summary>Without a sign of life from the device that leads it, a place is free again after this.</summary>
    public const long Lease = 30_000;
    const long Look = 10_000;
    const long Gone = 6_000, Patience = 120_000;
    /// <summary>A link that breaks in the middle of a file keeps its place this long while the file goes on by itself.</summary>
    public const long Grace = 30_000;

    readonly Func<long> _clock; readonly object _l = new();
    Hold? _held; readonly List<Wait> _waits = new();
    /// <summary>What another device leads is visibly still going on here (data, a test, a question that waits for a tap).</summary>
    public Func<Hold, bool> Alive = _ => false;
    public Action<Hold> Lapsed = _ => { };
    /// <summary>A place held here needs a job that's still there (v0.2.5.5): one that ended without giving it back blocked everything.</summary>
    public Func<Hold, bool> Exists = _ => true;
    public Desk(Func<long> clock) => _clock = clock;

    public Hold? Live()
    {
        lock (_l)
        {
            if (_held is not { } h) return null; long t = _clock();
            if (h.FreeAt > 0 && h.FreeAt <= t) { _held = null; return null; }
            if (h.Here && h.FreeAt == 0 && t - h.Looked > Look) { if (Exists(h)) h.Looked = t; else { _held = null; Lapsed(h); return null; } }
            if (!h.Here && h.FreeAt == 0 && t - h.Seen > Lease) { if (Alive(h)) h.Seen = t; else { _held = null; Lapsed(h); return null; } }
            return h;
        }
    }

    /// <summary>
    /// [id] would like this device. Null: it's its turn. Else what's in the way: the Hold that runs, or the Wait that came first.
    /// Who asked first is the same on both devices (the asker's own time, then its id), so two can't wait for each other. One that
    /// waits for its *other* device ([elsewhere]) lets later ones pass, for two minutes; then its place is kept.
    /// </summary>
    public object? Ask(string id, string peer, string kind, bool here, long since, bool elsewhere, string what)
    {
        lock (_l)
        {
            long t = _clock(); var h = Live();
            if (h?.Id == id) { h.Seen = t; h.FreeAt = 0; _waits.RemoveAll(w => w.Id == id); return null; }
            _waits.RemoveAll(w => t - w.At > Gone);
            var me = _waits.FirstOrDefault(w => w.Id == id);
            if (me == null) { me = new Wait { Id = id, Peer = peer, Kind = kind, Since = Math.Min(since, t), First = t }; _waits.Add(me); }       // a time from the future counts as now (v0.2.5.5)
            me.At = t; me.Elsewhere = elsewhere;
            if (h != null) return h;
            if (_waits.FirstOrDefault(w => !ReferenceEquals(w, me) && (w.Since < me.Since || w.Since == me.Since && string.CompareOrdinal(w.Id, id) < 0) && (!w.Elsewhere || t - w.First > Patience)) is { } first) return first;
            _waits.Remove(me);
            _held = new Hold { Id = id, Peer = peer, Kind = kind, Here = here, What = what, Seen = t, Looked = t, First = me.First, Trial = here };
            return null;
        }
    }

    /// <summary>Both devices are held: it really runs now.</summary>
    public void Sure(string id) { lock (_l) if (_held?.Id == id) _held.Trial = false; }

    /// <summary>Over, or given back. [graceMs]: a break in the middle keeps the place that long.</summary>
    public void Done(string id, long graceMs = 0)
    {
        lock (_l)
        {
            _waits.RemoveAll(w => w.Id == id);
            if (_held?.Id != id) return;
            if (graceMs > 0) _held.FreeAt = _clock() + graceMs; else _held = null;
        }
    }

    /// <summary>The other device was busy: this one is free again at once, and the place in the row stays.</summary>
    public void GiveBack(string id, string peer, string kind, long since)
    {
        lock (_l)
        {
            long first = _held?.Id == id && _held.First > 0 ? _held.First : _clock();       // the two minutes don't start over with every try
            if (_held?.Id == id) _held = null;
            var w = _waits.FirstOrDefault(x => x.Id == id);
            if (w == null) { w = new Wait { Id = id, Peer = peer, Kind = kind, Since = Math.Min(since, _clock()), First = first }; _waits.Add(w); }
            w.At = _clock(); w.Elsewhere = true;
        }
    }
}

/// <summary>The desk of this PC, and the talk with the other device's.</summary>
public static class Turn
{
    static readonly ConcurrentDictionary<string, byte> Pinned = new();
    static readonly Desk D = new(Proto.NowMs)
    {
        Alive = h => h.Kind == "test" ? Race.With?.Id == h.Peer || JoinWait.PeerId == h.Peer || Proto.NowMs() < Race.HelpingUntil
            : Volatile.Read(ref Node.ActiveBulk) > 0 && Node.AllPeers().FirstOrDefault(p => p.Id == h.Peer) is { } p && Mover.LiveWith(p).Count > 0,
        // A pick has no job to look for: it's over after five minutes at the latest.
        Exists = h => Pinned.ContainsKey(h.Id) || h.Kind switch { "file" => Sender.IsBusy(h.Id), "test" => Race.With != null || Race.Running || Proto.NowMs() < Race.HelpingUntil, "card" => WifiCard.Busy, _ => Proto.NowMs() - h.Seen < 5 * 60_000 },
        Lapsed = h => Dbg.Log("turn", h.Here ? $"the {Word(h.Kind)} with {Name(h.Peer)} is over but still held this PC: let go of" : $"no sign of {Name(h.Peer)} for {Desk.Lease / 1000} s: its {Word(h.Kind)} no longer holds this PC"),
    };
    static readonly ConcurrentDictionary<string, object> Keeping = new();
    static string Name(string id) => Node.AllPeers().FirstOrDefault(p => p.Id == id)?.Name ?? "another device";
    static string Word(string kind) => kind switch { "test" => "speed test", "pick" => "change of route", "card" => "restart of the Wi-Fi card", _ => "file" };

    /// <summary>The other device keeps a desk too (0.2.5.4 and newer).</summary>
    public static bool Knows(Peer p) => p.Version.Length > 0 && !Logs.NewerThan("0.2.5.4", p.Version);
    /// <summary>Its Velox is 0.2.5.5 or newer: it says when its hotspot is open, numbers its goodbyes and copies like a file in a test.</summary>
    /// <summary>Its Velox is 0.2.5.6 or newer: a question that comes twice gets its answer again.</summary>
    public static bool Knows6(Peer p) => p.Version.Length > 0 && !Logs.NewerThan("0.2.5.6", p.Version);
    public static bool Knows5(Peer p) => p.Version.Length > 0 && !Logs.NewerThan("0.2.5.5", p.Version);
    public static Desk.Hold? Live() => D.Live() is { Trial: false } h ? h : null;
    static string _told = "";
    /// <summary>Once a second: when what runs here begins or ends, the other devices hear of it (v0.2.5.5; 0.2.6 draws it). Only over connections that are open anyway.</summary>
    public static void TellBusy()
    {
        var h = Live(); var id = h?.Id ?? ""; if (id == _told) return;
        _told = id; var w = h == null ? "" : Name(h.Peer);
        foreach (var q in Node.AllPeers()) if (q.Control != null && q.Id != h?.Peer && Knows5(q)) Node.Send(q, Proto.Obj(("t", "busy"), ("on", h != null), ("with", Trust.Accepted(q) ? w : "")));
    }
    /// <summary>Something with another device than [p] has this PC.</summary>
    public static bool Others(Peer p) => Live() is { } h && h.Peer != p.Id;

    /// <summary>What's in the way, in words that are true on both devices.</summary>
    static string Why(object b)
    {
        if (b is Desk.Wait w) return $"a {Word(w.Kind)} with {Name(w.Peer)} came first";
        var h = (Desk.Hold)b; var o = Name(h.Peer);
        return h.Kind switch
        {
            "test" => JoinWait.PeerId is { } j ? $"the speed test needs a tap on {Name(j)}" : $"{Node.MyName} is in a speed test with {o}",
            "card" => $"{Node.MyName} restarts its Wi-Fi card",
            "pick" => $"{Node.MyName} is changing its route with {o}",
            _ => h.Here ? $"{Node.MyName} is sending a file to {o}" : $"{Node.MyName} is receiving a file from {o}"
        };
    }

    /// <summary>
    /// Waits for the turn of [id] with [p] on both devices. "yes": both are held; "no": [live] said it's over; "gone": the
    /// connection went meanwhile. [say] gets what it waits for, in words, "" when it's its turn.
    /// </summary>
    public static string Take(Peer p, string kind, string id, long since, string what, Func<bool> live, Action<string> say)
    {
        bool elsewhere = false; var said = ""; long heard = 0;
        // The first reason stays until it's really over (v0.2.5.5): two that took turns made the line change six times a minute.
        void Tell(string t) { if (t == said) { heard = Proto.NowMs(); return; } if (t.Length > 0 && said.Length > 0 && Proto.NowMs() - heard < 5_000) return; said = t; heard = Proto.NowMs(); Dbg.Log("turn", t.Length == 0 ? $"{what}: its turn now" : $"{what}: {t}"); say(t); }
        while (live())
        {
            var no = D.Ask(id, p.Id, kind, true, since, elsewhere, what);
            if (no == null)
            {
                // An older Velox has no desk: its own "busy" is all there is.
                if (!Knows(p)) { D.Sure(id); if (said.Length > 0) Tell(""); return "yes"; }
                var a = There(p, id, kind, since, what);
                if (a == null)
                {
                    D.GiveBack(id, p.Id, kind, since);
                    if (p.Control == null) { D.Done(id); return "gone"; }
                }
                else if (Proto.B(a, "ok")) { D.Sure(id); Keep(p, id, kind, since, what); if (said.Length > 0) Tell(""); return "yes"; }
                else { D.GiveBack(id, p.Id, kind, since); elsewhere = true; if (!Proto.B(a, "soon")) Tell($"Waiting: {(Proto.S(a, "why") is { Length: > 0 } y ? y : p.Name + " is busy")}"); }
            }
            // Another one only tries its luck here at this moment: that's over in a second, and no news for anybody (it made the lines flip).
            else { elsewhere = false; if (no is not Desk.Hold { Trial: true }) Tell("Waiting: " + Why(no)); }
            Thread.Sleep(600 + Random.Shared.Next(500));
        }
        Done(p, id); SayEnd(p, id); return "no";
    }

    static JsonObject Ask(string id, string kind, long since, string what, bool keep = false)
    { var j = Proto.Obj(("t", "turn_ask"), ("id", id), ("kind", kind), ("since", since), ("age", Math.Max(0, Proto.NowMs() - since)), ("what", what)); if (keep) j["keep"] = true; return j; }

    static JsonObject? There(Peer p, string id, string kind, long since, string what)
    {
        var k = "turn:" + id; var t = Node.Expect(k);
        try { return Node.Send(p, Ask(id, kind, since, what)) && t.Task.Wait(4_000) ? t.Task.Result : null; }
        catch { return null; }
        finally { Node.Pending.TryRemove(new KeyValuePair<string, TaskCompletionSource<JsonObject>>(k, t)); }
    }

    /// <summary>A sign of life every 5 s for the other device, as long as it runs here.</summary>
    static void Keep(Peer p, string id, string kind, long since, string what)
    {
        var me = new object(); Keeping[id] = me;
        bool Mine() => Keeping.TryGetValue(id, out var x) && ReferenceEquals(x, me);
        Node.Bg(() =>
        {
            while (Mine())
            {
                Thread.Sleep(5_000);
                if (Mine() && D.Live()?.Id == id) Node.Send(p, Ask(id, kind, since, what, keep: true)); else break;
            }
            if (Mine()) SayEnd(p, id);
            Keeping.TryRemove(new KeyValuePair<string, object>(id, me));
        }, "turn");
    }

    /// <summary>[id] is over (or a link broke in the middle: then its place is kept for [graceMs]).</summary>
    public static void Done(Peer p, string id, long graceMs = 0)
    {
        bool mine = D.Live() is { Trial: false } h && h.Id == id;
        if (graceMs > 0) Node.Bg(() => { Thread.Sleep((int)graceMs / 2); while (Pinned.ContainsKey(id)) { D.Done(id, graceMs); Thread.Sleep(5_000); } }, "turn-pin");
        D.Done(id, graceMs);
        if (graceMs <= 0) { Keeping.TryRemove(id, out _); if (mine) SayEnd(p, id); }
    }

    /// <summary>The restart of the Wi-Fi card has this PC like a file would (v0.2.5.8): everything else waits for it. False: something else has it.</summary>
    public static bool Card(bool on)
    {
        if (!on) { D.Done("wifi-card"); return true; }
        if (D.Ask("wifi-card", "", "card", true, 0, false, "the restart of the Wi-Fi card") != null) { D.Done("wifi-card"); return false; }
        D.Sure("wifi-card"); return true;
    }

    /// <summary>A test that belongs to a file runs: the file is stopped for it and keeps its place all the while.</summary>
    public static void Pin(string id, bool on) { if (on) Pinned[id] = 0; else Pinned.TryRemove(id, out _); }

    // ---------------- the other device's side ----------------
    public static void OnAsk(Peer p, ControlConn cc, JsonObject j)
    {
        var id = Proto.S(j, "id");
        // How long it has waited, not what its clock says: two clocks are never the same (v0.2.5.5).
        long since = j.ContainsKey("age") ? Proto.NowMs() - Proto.L(j, "age") : Proto.L(j, "since");
        var no = D.Ask(id, p.Id, Proto.S(j, "kind"), false, since, false, Proto.S(j, "what"));
        if (Proto.B(j, "keep")) return;
        cc.Send(Proto.Obj(("t", "turn_a"), ("id", id), ("ok", no == null), ("soon", no is Desk.Hold { Trial: true }), ("why", no == null ? "" : Why(no))));
    }
    public static void OnEnd(Peer p, string id) { D.Done(id); if (Knows5(p)) Node.Send(p, Proto.Obj(("t", "turn_end_a"), ("id", id))); }
    static readonly ConcurrentDictionary<string, byte> Ending = new();
    /// <summary>Over: said until the other device says it heard it (v0.2.5.5). One lost word held it for half a minute.</summary>
    static void SayEnd(Peer p, string id)
    {
        if (!Knows(p)) return;
        if (!Knows5(p)) { Node.Send(p, Proto.Obj(("t", "turn_end"), ("id", id))); return; }
        if (!Ending.TryAdd(id, 0)) return;
        Node.Bg(() =>
        {
            var k = "turnend:" + id; var t = Node.Expect(k);
            try
            {
                for (int n = 1; n <= 15; n++)
                {
                    if (n > 1 && D.Live()?.Id == id) return;        // it runs again
                    bool went = Node.Send(p, Proto.Obj(("t", "turn_end"), ("id", id)));
                    if (went ? t.Task.Wait(2_000) : false) return;
                    if (!went) Thread.Sleep(2_000);
                }
            }
            finally { Node.Pending.TryRemove(new KeyValuePair<string, TaskCompletionSource<JsonObject>>(k, t)); Ending.TryRemove(id, out _); }
        }, "turn-end");
    }

    /// <summary>A file is offered: null when it may come now, else why not. One from an older Velox takes its turn here.</summary>
    public static string? Offered(Peer p, string xfer, string title)
    {
        var h = D.Live();
        if (h?.Id == xfer || h == null && Knows(p)) return null;
        return D.Ask(xfer, p.Id, "file", false, Proto.NowMs(), false, title) is { } no ? Why(no) : null;
    }
    /// <summary>A file that came from an older Velox is over here.</summary>
    public static void Gone(Peer p, string xfer) { if (!Knows(p)) D.Done(xfer); }
}
