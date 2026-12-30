using System.Buffers.Binary;
using System.Collections.Concurrent;
using System.IO.Hashing;
using System.Text.Json.Nodes;
using Microsoft.Win32.SafeHandles;

namespace Velox.Core;

public sealed class Chunk { public int Index; public long Offset; public int Len; }

/// <summary>
/// One way a running file goes (v0.2.5): the router, or the faster link that takes over from it. Everything that can go
/// wrong with a link stays with the link: its streams end, its pieces are asked for again, and the file goes on over the
/// other one. The same as on the phone (Lanes.kt).
/// </summary>
public sealed class Lane
{
    public Lane(int no, string route, string ip, int streams) { No = no; Route = route; Ip = ip; Streams = streams; Running = streams; Active = streams; Proven = no == 0; }
    public readonly int No; public readonly string Route, Ip; public readonly int Streams;
    public readonly ConcurrentDictionary<Conn, byte> Conns = new();
    /// <summary>The pieces given to this link. What of them arrived is only known once it ended well, or by asking.</summary>
    public readonly ConcurrentQueue<Chunk> Sent = new();
    /// <summary>Streams running, streams with something to do, and streams in the middle of writing.</summary>
    public int Running, Active, Writing;
    public readonly long BornAt = Proto.NowMs();
    /// <summary>When the network last took bytes.</summary>
    public long At = Proto.NowMs();
    /// <summary>[Proven]: the other device got a whole piece over it.</summary>
    public volatile bool Proven, Dead;

    /// <summary>
    /// Lets go of this link with everything still queued in it (v0.2.5.3). An ordinary close hands the queue on: up to 48 MB went
    /// out over the router after a file had moved, in the same air as the new link (seen 27 Dec: 13 MB/s on a link that does 60).
    /// </summary>
    public void Cut() { foreach (var c in Conns.Keys) { try { c.Sock.LingerState = new System.Net.Sockets.LingerOption(true, 0); } catch { } c.Dispose(); } }
}

/// <summary>One try at sending a job: its pieces, and the links they go over.</summary>
public sealed class Attempt
{
    const int Slice = 256 << 10;
    readonly Peer _p; readonly OutgoingJob _job; readonly int _chunk; public readonly int No;
    readonly ConcurrentQueue<Chunk> _chunks; readonly ConcurrentDictionary<int, int> _remaining; readonly Task<JsonObject> _done;
    public readonly TransferItem Ev;
    readonly List<Lane> _list = new();
    readonly ConcurrentDictionary<int, SafeFileHandle> _handles = new();
    readonly object _lock = new();
    int _asking;
    /// <summary>Over, whatever the reason; [Why] is set when it didn't end by itself. [Source]: reading the file itself failed.</summary>
    public volatile bool Over, Source, PausedStop;
    public volatile string Why = "";
    volatile bool _ended;

    public Attempt(Peer p, OutgoingJob job, int chunk, int no, ConcurrentQueue<Chunk> chunks, ConcurrentDictionary<int, int> remaining, Task<JsonObject> done)
    { _p = p; _job = job; _chunk = chunk; No = no; _chunks = chunks; _remaining = remaining; _done = done; Ev = job.Ev; }

    Lane[] List { get { lock (_list) return _list.ToArray(); } }
    void Wake() { lock (_lock) Monitor.PulseAll(_lock); }
    bool Delivered => _done.IsCompletedSuccessfully && Proto.B(_done.Result, "ok");

    /// <summary>Sends everything over the first link (and whatever joins it). Returns when nothing runs any more.</summary>
    public void Run(Lane first)
    {
        Start(first);
        Node.Bg(() => { Dbg.With(_p); Watch(); }, "watchman");
        lock (_lock) while (List.Any(l => Volatile.Read(ref l.Running) > 0) || Volatile.Read(ref _asking) > 0) Monitor.Wait(_lock, 250);
        _ended = true;
        foreach (var h in _handles.Values) try { h.Dispose(); } catch { }
        // Every stream ended well, and there are pieces nobody took: a link went away at the very end.
        if (!Over && !PausedStop && !Ev.Paused && !_chunks.IsEmpty && !Delivered) Broke("the link ended before the file");
    }

    void Start(Lane l)
    {
        lock (_list) _list.Add(l);
        for (int i = 0; i < l.Streams; i++)
            new Thread(() =>
            {
                Dbg.With(_p);
                try { Stream(l); }
                catch (SourceException e) { Source = true; Broke(e.Message); }
                catch (Exception e) { Lost(l, e.Message); }
                finally { Interlocked.Decrement(ref l.Running); Wake(); }
            }) { IsBackground = true, Name = "stream" }.Start();
    }

    /// <summary>
    /// The file goes over [ip] too, and once a piece has arrived there, only there. No stop and no new offer. "" when it did,
    /// else why not (then nothing has changed).
    /// </summary>
    public string Add(string route, string ip)
    {
        Lane l;
        lock (this)
        {
            if (Over || _ended || Ev.Paused) return "the file isn't running right now";
            if (List.Any(x => !x.Dead && Volatile.Read(ref x.Running) > 0 && x.Ip == ip)) return "";
            l = new Lane(List.Select(x => x.No).DefaultIfEmpty(0).Max() + 1, route, ip, Tuning.Pick(_job.Items, route, _p.Id).streams);
            Start(l);
        }
        while (!l.Proven && !l.Dead && !Over && !_ended) Thread.Sleep(50);
        return l.Proven || Delivered || _ended && !Over ? "" : l.Dead ? "no data got through on it" : Why.Length > 0 ? Why : "the file stopped";
    }

    /// <summary>The other device has a whole piece from link [n]: the others are let go of at once, and what they still held goes over [n].</summary>
    public void Arrived(int n)
    {
        if (List.FirstOrDefault(x => x.No == n) is not { } l || l.Proven || l.Dead || Over) return;
        l.Proven = true;
        Ev.Route = l.Route; Ev.Streams = l.Streams;
        Interlocked.Increment(ref _asking);        // the new link's streams don't end while the old ones' pieces are on their way back
        List<Lane> old;
        lock (this) { old = List.Where(x => !ReferenceEquals(x, l) && !x.Dead).ToList(); foreach (var o in old) o.Dead = true; }
        foreach (var o in old) o.Cut();
        Interlocked.Exchange(ref Ev.SettleAt, Proto.NowMs() + Pace.SettleMs);
        Dbg.Log("xfer", $"{_p.NameOf(l.Route)} carries {Ev.Title} now, without a stop ({(Proto.NowMs() - l.BornAt) / 1000.0:0.0} s after it joined)");
        if (Ev.MoveAct == "skip") Mover.Note(_p, Ev, $"On {_p.NameOf(l.Route)}", "");      // it said "setting it up" for seconds more (v0.2.5.6)
        RouteSwitch.LogChannels(_p); Ui.Run(Ev.RaiseAll);
        foreach (var o in old) Missing(o, "");
        Interlocked.Decrement(ref _asking); Wake();
    }

    static void Buffer(Conn c, int bytes) { if (!Proto.AutoBuffers) try { c.Sock.SendBufferSize = bytes; } catch { } }
    /// <summary>The router's streams hold little while a faster link is being set up, so there's little to throw away when it's there (v0.2.5.3).</summary>
    public void Thin(bool on) { foreach (var l in List) if (l.Route == "router") foreach (var c in l.Conns.Keys) Buffer(c, on ? Sender.Thin : Proto.SockBuf); }
    public bool For(Peer p) => ReferenceEquals(_p, p);

    /// <summary>This try is over (the link broke, on this side or the other).</summary>
    public void Broke(string reason)
    {
        lock (this) { if (Over || _ended) return; Why = reason; Over = true; }
        foreach (var l in List) foreach (var c in l.Conns.Keys) c.Dispose();
        Wake();
    }

    /// <summary>One link died. Another one still runs: the file goes on there, with the pieces that didn't arrive.</summary>
    void Lost(Lane l, string reason)
    {
        Interlocked.Increment(ref _asking);
        try { LostNow(l, reason); } finally { Interlocked.Decrement(ref _asking); Wake(); }
    }
    void LostNow(Lane l, string reason)
    {
        lock (this) { if (l.Dead || Over || _ended) return; l.Dead = true; }
        foreach (var c in l.Conns.Keys) c.Dispose();
        if (Delivered || Ev.Paused || PausedStop || Ev.Cancelled) { Wake(); return; }
        var others = List.Where(x => !ReferenceEquals(x, l) && !x.Dead && Volatile.Read(ref x.Running) > 0).ToList();
        if (others.Count == 0 || !_p.Lanes) { Broke(reason); return; }
        Dbg.Log("xfer", $"{_p.NameOf(l.Route)} stopped carrying {Ev.Title} ({reason}): going on over {_p.NameOf(others[0].Route)}");
        Interlocked.Add(ref Ev.Turns, 2);
        if (l.Proven && Ev.Route == l.Route) { Interlocked.Exchange(ref Ev.SettleAt, Proto.NowMs() + Pace.SettleMs); Ev.Route = others[0].Route; }
        Missing(l, reason);
    }

    /// <summary>What didn't arrive over [l] goes back in the queue, once none of its streams holds a piece any more.</summary>
    void Missing(Lane l, string reason)
    {
        Interlocked.Increment(ref _asking);
        Node.Bg(() =>
        {
            Dbg.With(_p);
            try
            {
                for (long until = Proto.NowMs() + 20_000; Volatile.Read(ref l.Running) > 0 && Proto.NowMs() < until;) Thread.Sleep(20);
                Thread.Sleep(200);          // what had arrived over there is being written
                if (Over || Delivered || Ev.Paused || PausedStop || Ev.Cancelled) return;
                var have = Have() ?? Have(); if (have == null) Broke($"{(reason.Length > 0 ? reason : "the link changed")}, and {_p.Name} doesn't say what arrived"); else Again(l, have); }
            catch (Exception e) { Broke(e.Message); }
            finally { Interlocked.Decrement(ref _asking); Wake(); }
        }, "xfer-have");
    }

    /// <summary>What has arrived, piece by piece, from the other device.</summary>
    JsonObject? Have()
    {
        var k = "have:" + Ev.Xfer; var t = Node.Expect(k);
        if (!Node.Send(_p, Proto.Obj(("t", "xfer_have"), ("xfer", Ev.Xfer)))) { Node.Pending.TryRemove(k, out _); return null; }
        try { return t.Task.Wait(4000) ? t.Task.Result : null; } catch { return null; } finally { Node.Pending.TryRemove(k, out _); }
    }

    void Again(Lane l, JsonObject have)
    {
        if (Proto.B(have, "gone")) { Broke($"{_p.Name} has stopped receiving it"); return; }
        var whole = have["skip"] is JsonArray sk ? sk.Select(x => Convert.ToInt32(x!.ToString())).ToHashSet() : new();
        var got = new Dictionary<int, HashSet<long>>();
        if (have["have"] is JsonObject h) foreach (var (k, v) in h) if (v is JsonArray a) got[int.Parse(k)] = a.Select(x => Convert.ToInt64(x!.ToString())).ToHashSet();
        int n = 0;
        while (l.Sent.TryDequeue(out var ck))
        {
            if (whole.Contains(ck.Index) || got.TryGetValue(ck.Index, out var g) && g.Contains(ck.Offset / _chunk)) continue;
            _remaining.AddOrUpdate(ck.Index, 1, (_, v) => v + 1); Interlocked.Add(ref Ev.Done, -ck.Len); _chunks.Enqueue(ck); n++;
        }
        if (n > 0) Dbg.Log("xfer", $"{n} pieces didn't arrive over {_p.NameOf(l.Route)}: sent again");
    }

    /// <summary>Nothing goes through for 5 s: the link is closed, never waited for (before v0.2.5 a dead one held a file for minutes).</summary>
    void Watch()
    {
        long conf = Interlocked.Read(ref Ev.Confirmed), confAt = Proto.NowMs(), pausedAt = 0;
        while (!_ended && !Over)
        {
            Thread.Sleep(Ev.Paused ? 100 : 500);
            // Pause (v0.2.5.3): a second to end well, then the streams go with their queues. Before, 70 MB still went out after it.
            // What's lost with them comes again after Resume.
            if (Ev.Paused || PausedStop)
            {
                if (pausedAt == 0) pausedAt = Proto.NowMs();
                if (Proto.NowMs() - pausedAt > 1_000) { PausedStop = true; foreach (var l in List) if (Volatile.Read(ref l.Running) > 0) l.Cut(); }
            }
            else pausedAt = 0;
            // The end of a file: all of it is in Windows' own buffer, nothing writes any more, and a dead link would go unnoticed.
            // What counts then is what the other device says it has (seen in the run-through: 43 s of nothing).
            long c0 = Interlocked.Read(ref Ev.Confirmed); if (c0 != conf || Ev.Paused || Volatile.Read(ref _asking) > 0) { conf = c0; confAt = Proto.NowMs(); }
            var live = List.Where(x => !x.Dead && Volatile.Read(ref x.Running) > 0).ToList();
            if (live.Count > 0 && _chunks.IsEmpty && live.All(x => Volatile.Read(ref x.Writing) == 0 && Proto.NowMs() - Interlocked.Read(ref x.At) > 8_000) && Proto.NowMs() - confAt > 8_000 && !Delivered)
            {
                foreach (var x in live) Lost(x, $"the last pieces didn't arrive for {(Proto.NowMs() - confAt) / 1000} s"); confAt = Proto.NowMs(); continue;
            }
            foreach (var l in List)
            {
                if (l.Dead || Volatile.Read(ref l.Running) == 0) continue;
                long quiet = Proto.NowMs() - Interlocked.Read(ref l.At);
                // A new link while another one carries the file: nothing is lost by waiting, and some need seconds before anything flows
                // (v0.2.5.6; 30 Dec: closed after 5 s, and the first data came 2 s later). 15 s from its first second.
                // Only as long as the other one really has something to carry: at the end of a file what this one holds is waited for.
                if (!l.Proven && Proto.NowMs() - l.BornAt < 15_000 && !_chunks.IsEmpty && List.Any(o => !ReferenceEquals(o, l) && !o.Dead && Volatile.Read(ref o.Running) > 0 && Proto.NowMs() - Interlocked.Read(ref o.At) < 3_000)) continue;
                if (Volatile.Read(ref l.Writing) > 0 && quiet > 5_000)
                {
                    // A slow disk over there can hold everything up for a moment: if Velox still answers on that link, 20 s.
                    // (Not for a new link that hasn't brought anything yet: the other one is waiting for its pieces.)
                    if (!Ev.Paused && l.Proven && quiet < 20_000 && Sender.Answers(l.Ip)) continue;
                    if (Volatile.Read(ref l.Writing) > 0 && Proto.NowMs() - Interlocked.Read(ref l.At) > 5_000) Lost(l, $"nothing got through for {(Proto.NowMs() - Interlocked.Read(ref l.At)) / 1000} s");
                }
                else if (!l.Proven && (Proto.NowMs() - l.BornAt > 6_000 && quiet > 3_000 || Proto.NowMs() - l.BornAt > 45_000)) Lost(l, $"no data on it after {(Proto.NowMs() - l.BornAt) / 1000} s");
            }
        }
    }

    /// <summary>Pieces may still come back from the other link: this one waits for them instead of ending.</summary>
    bool MayComeBack(Lane l) => Volatile.Read(ref _asking) > 0 || List.Any(x => !ReferenceEquals(x, l) && !x.Dead && Volatile.Read(ref x.Active) > 0);

    void Stream(Lane l)
    {
        var c = Proto.Connect(l.Ip, Proto.KindData, Proto.Obj(("xfer", Ev.Xfer), ("from", Node.MyId), ("try", No), ("lane", l.No)));
        l.Conns[c] = 0; Interlocked.Exchange(ref l.At, Proto.NowMs());
        if (l.Route == "router" && Sender.IsThin(_p)) Buffer(c, Sender.Thin);
        bool idle = false; var hdr = new byte[20];
        void Word(uint w) { Array.Clear(hdr); BinaryPrimitives.WriteUInt32BigEndian(hdr.AsSpan(0), w); c.Out.Write(hdr); c.Out.Flush(); c.Sock.Shutdown(System.Net.Sockets.SocketShutdown.Send); }
        try
        {
            if (l.Dead || Over) return;
            var buf = new byte[_chunk];
            while (true)
            {
                if (Over || l.Dead || Ev.Cancelled) return;
                if (Ev.Paused || PausedStop)
                {
                    // Tell the receiver this stream ends because of a pause (not an error), then stop.
                    PausedStop = true; Word(Proto.PauseIndex);
                    if (!Goodbye(c, l, 1_000)) try { c.Sock.LingerState = new System.Net.Sockets.LingerOption(true, 0); } catch { }
                    return;
                }
                if (!_chunks.TryDequeue(out var ck))
                {
                    if (!idle) { idle = true; Interlocked.Decrement(ref l.Active); }
                    if (!MayComeBack(l)) break;
                    Thread.Sleep(30); continue;
                }
                if (idle) { idle = false; Interlocked.Increment(ref l.Active); }
                long t0 = System.Diagnostics.Stopwatch.GetTimestamp();
                try
                {
                    for (int tries = 0; ; tries++)
                        try
                        {
                            var h = _handles.GetOrAdd(ck.Index, i => File.OpenHandle(_job.Items[i].Full!, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete, FileOptions.RandomAccess));
                            int got = 0;
                            while (got < ck.Len)
                            {
                                int n = RandomAccess.Read(h, buf.AsSpan(got, ck.Len - got), ck.Offset + got);
                                if (n <= 0) throw new SourceException($"{_job.Items[ck.Index].Path} got shorter while sending");
                                got += n;
                            }
                            break;
                        }
                        // Closed a moment ago because all its pieces were out, and one came back: opened again.
                        catch (ObjectDisposedException) when (tries < 3 && !_ended) { }
                }
                catch (SourceException) { throw; }
                catch (Exception e)
                {
                    if (Over || l.Dead) { _chunks.Enqueue(ck); return; }
                    throw new SourceException($"can't read {_job.Items[ck.Index].Path} ({e.Message})");
                }
                uint crc = Crc32.HashToUInt32(buf.AsSpan(0, ck.Len));
                long t1 = System.Diagnostics.Stopwatch.GetTimestamp();
                l.Sent.Enqueue(ck); Interlocked.Add(ref Ev.Done, ck.Len);
                Interlocked.Exchange(ref l.At, Proto.NowMs()); Interlocked.Increment(ref l.Writing);
                try
                {
                    Pieces.Write(c, hdr, ck.Index, ck.Offset, buf, ck.Len, crc, () => Interlocked.Exchange(ref l.At, Proto.NowMs()));
                }
                finally { Interlocked.Decrement(ref l.Writing); }
                Interlocked.Add(ref Ev.DiskTicks, t1 - t0); Interlocked.Add(ref Ev.NetTicks, System.Diagnostics.Stopwatch.GetTimestamp() - t1);
                if (_remaining.AddOrUpdate(ck.Index, 0, (_, v) => v - 1) == 0 && _handles.TryRemove(ck.Index, out var done)) done.Dispose();
            }
            Word(Proto.EndIndex);
            // Its last bytes are there when the receiver closes the connection.
            Goodbye(c, l, 30_000);
        }
        finally { if (!idle) Interlocked.Decrement(ref l.Active); l.Conns.TryRemove(c, out _); c.Dispose(); }
    }

    /// <summary>Waits until the other side has read everything and closes.</summary>
    bool Goodbye(Conn c, Lane l, int ms)
    {
        for (long until = Proto.NowMs() + ms; Proto.NowMs() < until && !l.Dead && !Over;)
        {
            try
            {
                if (!c.Sock.Poll(Math.Min(1_000_000, ms * 1000), System.Net.Sockets.SelectMode.SelectRead)) { if (Delivered) return true; continue; }
                if (c.In.ReadByte() < 0) return true;
            }
            catch (Exception e) when (e is IOException or ObjectDisposedException or System.Net.Sockets.SocketException) { return false; }
        }
        return false;
    }
}
