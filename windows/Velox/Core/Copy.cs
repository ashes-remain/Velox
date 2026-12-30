using System.Buffers.Binary;
using System.Collections.Concurrent;
using System.Diagnostics;
using System.IO.Hashing;
using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>How a piece of a file travels, written and read in one place: a real file (Lanes, Transfer) and the speed test use the same lines.</summary>
public static class Pieces
{
    public const int Head = 20;
    /// <summary>Sends one piece. [beat]: the network took some of it.</summary>
    public static void Write(Conn c, byte[] hdr, int idx, long off, byte[] a, int len, uint crc, Action? beat)
    {
        BinaryPrimitives.WriteInt32BigEndian(hdr.AsSpan(0), idx);
        BinaryPrimitives.WriteInt64BigEndian(hdr.AsSpan(4), off);
        BinaryPrimitives.WriteInt32BigEndian(hdr.AsSpan(12), len);
        BinaryPrimitives.WriteUInt32BigEndian(hdr.AsSpan(16), crc);
        c.Out.Write(hdr, 0, Head); c.Out.Flush();
        for (int o = 0; o < len;) { int n = Math.Min(256 << 10, len - o); c.Net.Write(a, o, n); o += n; beat?.Invoke(); }
    }
    /// <summary>Reads the body of a piece into [buf]; [got] hears of every bit as it arrives.</summary>
    public static void Body(Conn c, byte[] buf, int len, Action<int>? got)
    {
        for (int o = 0; o < len;) { int n = c.In.Read(buf, o, len - o); if (n <= 0) throw new EndOfStreamException(); o += n; got?.Invoke(n); }
    }
}

/// <summary>
/// The speed test copies a file (v0.2.5.5, the owner's idea): the same streams, pieces, checksums and buffers as a real one, made up on
/// one side and thrown away on the other. For each route and host 10 seconds one way, then 10 seconds back. The first three don't count;
/// the result is what arrived in the seven after them, divided by the time. Never made longer, never run again. The same as in Copy.kt.
/// </summary>
public static class Copy
{
    public const int Secs = 10, Warm = 3;

    // ---------------- the sums (the phone has the same ones, with unit tests) ----------------
    /// <summary>Mbps: what the route carried, Mbit/s. Odd: why it wasn't steady ("stall", "jump", "falling", "rising", "self"), "" when it was.</summary>
    public sealed record Result(double Mbps, string Odd);
    public static Result Sum(List<double> secs) { var c = secs.Skip(Warm).ToList(); return c.Count == 0 || c.Sum() <= 0 ? new(0, "") : new(c.Average(), Uneven(c)); }
    /// <summary>Fixed before it was built: a second under half the middle one; more than two over 25 % off; the last three more than 15 % from the first three.</summary>
    public static string Uneven(List<double> c)
    {
        if (c.Count < 6) return "";
        var s = c.OrderBy(x => x).ToList(); double m = s.Count % 2 == 1 ? s[s.Count / 2] : (s[s.Count / 2 - 1] + s[s.Count / 2]) / 2;
        if (m <= 0 || s[0] < m / 2) return "stall";
        if (c.Count(x => Math.Abs(x - m) > m * 0.25) > 2) return "jump";
        double a = c.Take(3).Average(), b = c.TakeLast(3).Average();
        return Math.Max(a, b) > Math.Min(a, b) * 1.15 ? (b < a ? "falling" : "rising") : "";
    }
    /// <summary>What the yellow mark says.</summary>
    public static string Words(string odd) => odd switch
    {
        "stall" => "The copying almost stopped for a moment, so this number isn't 100 % reliable.",
        "jump" => "The speed kept jumping, so this number isn't 100 % reliable.",
        "falling" => "The speed was still falling at the end, so a long file may be slower.",
        "rising" => "The speed was still rising at the end, so a long file may be faster.",
        "self" => "One of the two devices couldn't keep up, so the route may carry more.",
        _ => ""
    };

    // ---------------- the bar, on both devices ----------------
    /// <summary>Part 0 to 1 over both ways, Way "Dell → S9", Mbps right now.</summary>
    public sealed record Bar(string Peer, string Way, double Part, double Mbps, long At);
    static volatile Bar? _bar;
    /// <summary>The copy that runs with [id] now; one without news for 5 s is over.</summary>
    public static Bar? Now(string? id) => _bar is { } b && b.Peer == id && Proto.NowMs() - b.At < 5_000 ? b : null;
    static void Show(Peer p, bool back, bool mine, double sec, double mbps)
    {
        _bar = new Bar(p.Id, mine ? $"{Node.MyName} → {p.Name}" : $"{p.Name} → {Node.MyName}", (back ? 0.5 : 0) + Math.Clamp(sec / Secs, 0, 1) / 2, mbps, Proto.NowMs());
        Budget.Progress();
    }

    // ---------------- the receiving side ----------------
    /// <summary>One way of one test, as it arrives.</summary>
    sealed class Run
    {
        public string Id = ""; public Peer P = null!; public bool Back;
        public long First, Last, Net, Own; public readonly long[] Bins = new long[Secs];
        public volatile bool Over;
        public readonly ConcurrentDictionary<Conn, byte> Conns = new();
        public readonly TaskCompletionSource<JsonObject> End = new(TaskCreationOptions.RunContinuationsAsynchronously);
        /// <summary>False: the ten seconds are over.</summary>
        public bool Got(int n)
        {
            long t = Stopwatch.GetTimestamp(); Interlocked.CompareExchange(ref First, t, 0); Interlocked.Exchange(ref Last, t);
            int s = (int)((t - Interlocked.Read(ref First)) / Stopwatch.Frequency);
            if (Over || s >= Secs) return false;
            Interlocked.Add(ref Bins[Math.Max(0, s)], n); return true;
        }
        public double Mb(int i) => Interlocked.Read(ref Bins[i]) / 1e6;
        /// <summary>Per cent of the time this device needed for itself and not for the network.</summary>
        public int Share { get { long o = Interlocked.Read(ref Own), a = o + Interlocked.Read(ref Net); return a <= 0 ? 0 : (int)(o * 100 / a); } }
        public JsonObject Json() => Proto.Obj(("t", "copy_end"), ("run", Id), ("secs", new JsonArray(Enumerable.Range(0, Secs).Select(i => (JsonNode?)JsonValue.Create(Math.Round(Mb(i), 2))).ToArray())), ("self", Share));
    }
    static readonly ConcurrentDictionary<string, Run> Runs = new();
    static readonly ConcurrentDictionary<string, TaskCompletionSource<JsonObject>> Asked = new();

    static Run Get(string id, Peer p, bool back)
    {
        lock (Runs)
        {
            if (Runs.TryGetValue(id, out var r)) return r;
            foreach (var x in Runs) if (x.Value.Over && Stopwatch.GetTimestamp() - Interlocked.Read(ref x.Value.Last) > 120 * Stopwatch.Frequency) Runs.TryRemove(x.Key, out _);
            r = new Run { Id = id, P = p, Back = back }; Runs[id] = r;
            Node.Bg(() => { Dbg.With(p); Judge(r); }, "copy");
            return r;
        }
    }

    /// <summary>Counts the ten seconds, says how it goes on both devices, and ends it. Nothing for eight seconds: the link carries nothing.</summary>
    static void Judge(Run r)
    {
        long born = Stopwatch.GetTimestamp();
        while (true)
        {
            Thread.Sleep(250);
            long t = Stopwatch.GetTimestamp(), f = Interlocked.Read(ref r.First);
            if (f == 0) { if (t - born > 8 * Stopwatch.Frequency) break; continue; }
            double s = (t - f) / (double)Stopwatch.Frequency;
            if (s >= Secs || r.End.Task.IsCompleted) break;
            int i = (int)s; double v = i == 0 ? (s > 0.3 ? r.Mb(0) / s : 0) : r.Mb(i - 1) * (1 - (s - i)) + r.Mb(i);
            Show(r.P, r.Back, false, s, v * 8);
            Node.Send(r.P, Proto.Obj(("t", "copy_live"), ("run", r.Id), ("back", r.Back), ("s", s), ("v", v)));
        }
        r.Over = true;
        r.End.TrySetResult(r.Json());
        Node.Send(r.P, r.Json());
        foreach (var c in r.Conns.Keys) c.Dispose();
    }

    /// <summary>One stream of pieces, read the way Receiver.HandleData reads a file's, only that nothing is saved.</summary>
    static void Take(Conn c, Run r, int max)
    {
        r.Conns[c] = 0;
        try
        {
            var buf = new byte[max]; var hdr = new byte[Pieces.Head];
            while (!r.Over)
            {
                long t0 = Stopwatch.GetTimestamp();
                c.In.ReadExactly(hdr);
                if (BinaryPrimitives.ReadUInt32BigEndian(hdr) == Proto.EndIndex) break;
                int len = BinaryPrimitives.ReadInt32BigEndian(hdr.AsSpan(12)); if (len < 0 || len > max) break;
                bool on = true;
                Pieces.Body(c, buf, len, n => on = r.Got(n) && on);
                long t1 = Stopwatch.GetTimestamp();
                if (Crc32.HashToUInt32(buf.AsSpan(0, len)) != BinaryPrimitives.ReadUInt32BigEndian(hdr.AsSpan(16))) Dbg.Log("test", "a piece of the test arrived damaged");
                Interlocked.Add(ref r.Net, t1 - t0); Interlocked.Add(ref r.Own, Stopwatch.GetTimestamp() - t1);
                if (!on) break;
            }
        }
        catch { }
        finally { r.Conns.TryRemove(c, out _); c.Dispose(); }
    }

    // ---------------- the sending side ----------------
    static readonly byte[] Made = Make();
    static byte[] Make() { var b = new byte[4 << 20]; Random.Shared.NextBytes(b); return b; }
    sealed class Clock { public long Own, Net; }
    /// <summary>One stream of pieces, sent the way Attempt.Stream sends a file's. Ends when the other side has its ten seconds.</summary>
    static void Give(Conn c, int no, int chunk, Func<bool> stop, Clock k)
    {
        var a = Made.AsSpan(0, chunk).ToArray(); var hdr = new byte[Pieces.Head]; long off = (long)no * chunk, end = Stopwatch.GetTimestamp() + (Secs + 2) * Stopwatch.Frequency;
        try
        {
            c.Sock.SendTimeout = 4_000;       // a write to a link that died must not block
            while (Stopwatch.GetTimestamp() < end && !stop())
            {
                long t0 = Stopwatch.GetTimestamp(); uint crc = Crc32.HashToUInt32(a); long t1 = Stopwatch.GetTimestamp();
                Pieces.Write(c, hdr, 0, off, a, chunk, crc, null); off += chunk;
                Interlocked.Add(ref k.Own, t1 - t0); Interlocked.Add(ref k.Net, Stopwatch.GetTimestamp() - t1);
            }
        }
        catch { }
        finally { try { c.Sock.LingerState = new System.Net.Sockets.LingerOption(true, 0); } catch { } c.Dispose(); }
    }

    // ---------------- the other device's requests ----------------
    static Peer? From(JsonObject j) { var id = Proto.S(j, "from"); return Node.AllPeers().FirstOrDefault(p => p.Id == id); }
    public static void ServeSink(Conn c, JsonObject j) { if (From(j) is { } p) Take(c, Get(Proto.S(j, "run"), p, false), 4 << 20); else c.Dispose(); }
    public static void ServeSource(Conn c, JsonObject j) { if (From(j) != null) Give(c, Proto.I(j, "no"), Math.Clamp(Proto.I(j, "chunk", 2 << 20), 1 << 16, 4 << 20), () => false, new Clock()); else c.Dispose(); }
    /// <summary>The other side receives and says how it goes.</summary>
    public static void OnLive(Peer p, JsonObject j) => Show(p, Proto.B(j, "back"), true, Proto.D(j, "s"), Proto.D(j, "v") * 8);
    public static void OnEnd(JsonObject j) { if (Asked.TryGetValue(Proto.S(j, "run"), out var t)) t.TrySetResult((JsonObject)j.DeepClone()); }
    public static void OnAsk(Peer p, JsonObject j) { if (Runs.TryGetValue(Proto.S(j, "run"), out var r) && r.End.Task.IsCompleted) Node.Send(p, r.Json()); }

    // ---------------- the leader ----------------
    /// <summary>One way: [back] false = this PC sends. Null: nothing came through, or the other device never said what arrived.</summary>
    static Result? Way(Peer p, string ip, int streams, int chunk, bool back, string label)
    {
        var id = Guid.NewGuid().ToString("N")[..12]; var end = new TaskCompletionSource<JsonObject>(TaskCreationOptions.RunContinuationsAsynchronously); Asked[id] = end;
        var k = new Clock(); var r = back ? Get(id, p, true) : null; var conns = new ConcurrentBag<Conn>();
        try
        {
            Show(p, back, !back, 0, 0);
            for (int i = 0; i < streams; i++)
            {
                int no = i;
                Speed.Start(() =>
                {
                    try
                    {
                        var c = Proto.Connect(ip, back ? Proto.KindSource : Proto.KindSink, Proto.Obj(("copy", true), ("run", id), ("from", Node.MyId), ("no", no), ("chunk", chunk)));
                        conns.Add(c);
                        if (r != null) Take(c, r, 4 << 20); else Give(c, no, chunk, () => end.Task.IsCompleted, k);
                    }
                    catch (Exception e) { Dbg.Log("test", $"{label}: stream {no}: {e.Message}"); }
                });
            }
            long until = Proto.NowMs() + Secs * 1000 + 9_000, said = 0; var got = r?.End.Task ?? end.Task;
            while (!got.Wait(250) && Proto.NowMs() < until && !Budget.Stopped)
                // Its word got lost: asked for.
                if (r == null && Proto.NowMs() > until - 6_000 && Proto.NowMs() - said > 1_500) { said = Proto.NowMs(); Node.Send(p, Proto.Obj(("t", "copy_q"), ("run", id))); }
            if (r != null) r.Over = true;
            if (Budget.Stopped) Budget.Check();
            if (!got.IsCompleted) { Dbg.Log("test", $"{label}: {p.Name} didn't say what arrived"); return null; }
            var j = got.Result; if (j["secs"] is not JsonArray a) return null;
            var secs = a.Select(x => { try { return x!.GetValue<double>(); } catch { return 0; } }).ToList(); var x = Sum(secs);
            // Made up fast enough? A device that is busy with itself for more than half of the time was the slow part, not the route.
            long all = k.Own + k.Net; int here = r?.Share ?? (all <= 0 ? 0 : (int)(k.Own * 100 / all)), there = r != null ? 0 : Proto.I(j, "self");
            bool self = Math.Max(here, there) > 50;
            Dbg.Log("test", $"{label}: {(back ? p.Name : Node.MyName)} → {(back ? Node.MyName : p.Name)}, MB/s each second: {string.Join(" ", secs.Select(Fmt.N))} · the first {Warm} don't count · result {Fmt.N(x.Mbps)}{(x.Odd.Length == 0 ? ", steady" : $", not steady ({x.Odd})")} · {streams} streams · busy with itself: {Node.MyName} {here} %{(r == null ? $", {p.Name} {there} %" : "")}");
            return new Result(x.Mbps * 8, x.Odd.Length > 0 ? x.Odd : self ? "self" : "");
        }
        finally { Asked.TryRemove(id, out _); foreach (var c in conns) c.Dispose(); }
    }

    /// <summary>10 seconds there, 10 seconds back. Mbit/s; 0 when nothing got through.</summary>
    public static (Result a, Result b) Both(Peer p, string ip, int streams, int chunk, string label)
    {
        var none = new Result(0, "");
        try
        {
            var a = Way(p, ip, streams, chunk, false, label) ?? none;
            if (a.Mbps <= 0 && !Sender.Answers(ip)) return (none, none);
            Budget.Sleep(300);
            var b = Way(p, ip, streams, chunk, true, label) ?? none;
            // One way missing, or under a tenth of the other one (v0.2.5.6; 30 Dec: 0.4 against 26.6): that's looked at once more.
            double low = Math.Min(a.Mbps, b.Mbps), high = Math.Max(a.Mbps, b.Mbps);
            if (high > 0 && low * 10 < high && Sender.Answers(ip))
            {
                bool back = b.Mbps < a.Mbps;
                Dbg.Log("test", $"{label}: {(low <= 0 ? "one way wasn't measured" : "one way is under a tenth of the other")}: once more"); Budget.Progress(); Budget.Sleep(1_000);
                if (Way(p, ip, streams, chunk, back, label) is { } x) { if (back && x.Mbps > b.Mbps) b = x; else if (!back && x.Mbps > a.Mbps) a = x; }
            }
            return (a, b);
        }
        finally { _bar = null; }
    }
}
