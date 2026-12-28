using System.Diagnostics;
using System.Text.Json.Nodes;

namespace Velox.Core;

public static class Speed
{
    static readonly byte[] Payload = MakePayload();
    static byte[] MakePayload() { var b = new byte[1 << 20]; Random.Shared.NextBytes(b); return b; }

    // ---------- server side ----------
    /// <summary>One clock for all streams of a measurement (v0.2.3): the first byte of any to the last byte of any.</summary>
    sealed class Clock { public long First, Last, At = Proto.NowMs(); }
    static readonly System.Collections.Concurrent.ConcurrentDictionary<string, Clock> Clocks = new();

    public static void ServeSink(Conn c, JsonObject p)
    {
        try
        {
            var buf = new byte[1 << 20];
            long total = 0, first = 0, early = 0;
            // The first moment of a measurement is a connection getting going: it isn't counted (v0.2.5.3).
            long skipMs = Proto.I(p, "skip"), skip = skipMs * Stopwatch.Frequency / 1000;
            foreach (var k in Clocks) if (Proto.NowMs() - k.Value.At > 180_000) Clocks.TryRemove(k.Key, out _);
            var ck = Proto.S(p, "run") is { Length: > 0 } run ? Clocks.GetOrAdd(run, _ => new Clock()) : new Clock();
            while (true)
            {
                int n = c.In.Read(buf, 0, buf.Length);
                if (n <= 0) break;
                long t = Stopwatch.GetTimestamp();
                if (first == 0) { first = t; lock (ck) if (ck.First == 0 || first < ck.First) ck.First = first; }
                if (skip > 0 && t < Interlocked.Read(ref ck.First) + skip) early += n; else total += n;
            }
            long end = Stopwatch.GetTimestamp(), micros = 0;
            if (first != 0) lock (ck) { if (end > ck.Last) ck.Last = end; micros = (ck.Last - ck.First) * 1_000_000 / Stopwatch.Frequency; }
            // It ended before the counting began: then everything counts.
            if (micros > skipMs * 1000 + 300_000) micros -= skipMs * 1000; else total += early;
            Proto.WriteInt64(c.Out, total); Proto.WriteInt64(c.Out, micros); c.Out.Flush();
        }
        catch { }
        finally { c.Dispose(); }
    }

    public static void ServeSource(Conn c, JsonObject p)
    {
        try
        {
            int secs = Math.Clamp(Proto.I(p, "secs", 3), 1, 120);
            try { c.Sock.SendBufferSize = TestBuf; } catch { }
            var end = Stopwatch.GetTimestamp() + secs * Stopwatch.Frequency;
            while (Stopwatch.GetTimestamp() < end) c.Out.Write(Payload);
            c.Out.Flush();
        }
        catch { }
        finally { c.Dispose(); }
    }

    // ---------- client side (Mbit/s) ----------
    /// <summary>How long to wait for the phone's count after sending stops: queued data on a slow link takes seconds.</summary>
    /// <summary>Send queue per test stream (also on the side that serves downloads).</summary>
    public const int TestBuf = 1 << 20;
    static int DrainMs() => (int)Math.Clamp(Budget.Left() - 2000, 4000, 20000);

    /// <summary>[warm]: that many ms at the start aren't counted (and are added on top).</summary>
    public static double Upload(string ip, int count, int streams, int warm = 0)
    {
        int secs = count + (warm + 999) / 1000;
        long bytes = 0, maxUs = 0, sent = 0, sentUs = 0;
        int drain = DrainMs(); var runId = Guid.NewGuid().ToString("N")[..12];
        var ts = Enumerable.Range(0, streams).Select(_ => Start(() =>
        {
            long w = 0, t0 = 0;
            try
            {
                using var c = Proto.Connect(ip, Proto.KindSink, Proto.Obj(("secs", secs), ("run", runId), ("from", Node.MyId), ("skip", warm)), 3000);
                // A write to a link that died must not block (that made tests hang for minutes).
                c.Sock.SendTimeout = 4000;
                // A small queue per test stream: plenty for full speed, and a slow link drains in a second or two.
                try { c.Sock.SendBufferSize = TestBuf; } catch { }
                t0 = Stopwatch.GetTimestamp();
                var end = t0 + secs * Stopwatch.Frequency;
                while (Stopwatch.GetTimestamp() < end) { c.Out.Write(Payload); w += Payload.Length; }
                c.Out.Flush();
                c.Sock.Shutdown(System.Net.Sockets.SocketShutdown.Send);
                c.Sock.ReceiveTimeout = drain;
                long b = Proto.ReadInt64(c.In), us = Proto.ReadInt64(c.In);
                Interlocked.Add(ref bytes, b);
                lock (Payload) if (us > maxUs) maxUs = us;
            }
            catch
            {
                // The phone's count didn't come back: what we sent still says the link works (slow, not dead).
                // Minus what socket buffers hold (~8 MB a stream): a dead link that only filled them counts as 0.
                long real = w - TestBuf;
                if (real > 0 && t0 > 0)
                {
                    Interlocked.Add(ref sent, real);
                    long us = (Stopwatch.GetTimestamp() - t0) * 1_000_000 / Stopwatch.Frequency;
                    lock (Payload) if (us > sentUs) sentUs = us;
                }
            }
        })).ToList();
        ts.ForEach(t => t.Join());
        if (maxUs > 0) return bytes * 8.0 / maxUs;
        if (sentUs > 0 && sent > 0) { Dbg.Log("test", "upload: the phone's count didn't come back; counting what was sent"); return sent * 8.0 / sentUs; }
        return 0;
    }

    public static double Download(string ip, int count, int streams, int warm = 0)
    {
        int secs = count + (warm + 999) / 1000; long skip = warm * Stopwatch.Frequency / 1000;
        long bytes = 0, early = 0, firstAll = long.MaxValue, lastAll = 0;
        var ts = Enumerable.Range(0, streams).Select(_ => Start(() =>
        {
            long first = 0, last = 0;
            try
            {
                using var c = Proto.Connect(ip, Proto.KindSource, Proto.Obj(("secs", secs), ("from", Node.MyId)), 3000);
                c.Sock.ReceiveTimeout = 4000;
                var buf = new byte[1 << 20];
                while (true)
                {
                    int n = c.In.Read(buf, 0, buf.Length);
                    if (n <= 0) break;
                    last = Stopwatch.GetTimestamp(); if (first == 0) { first = last; lock (Payload) if (first < firstAll) firstAll = first; }
                    if (skip > 0 && last < Interlocked.Read(ref firstAll) + skip) Interlocked.Add(ref early, n); else Interlocked.Add(ref bytes, n);
                }
            }
            catch { }
            finally
            {
                // Counted even when the stream ends badly: what arrived, arrived.
                if (first != 0) lock (Payload) { if (first < firstAll) firstAll = first; if (last > lastAll) lastAll = last; }
            }
        })).ToList();
        ts.ForEach(t => t.Join());
        double us = lastAll > firstAll ? (lastAll - firstAll) * 1e6 / Stopwatch.Frequency : 0;
        double cut = warm * 1000.0; bool full = us > cut + 300_000;
        return us <= 0 ? 0 : (full ? bytes : bytes + early) * 8.0 / (full ? us - cut : us);
    }

    /// <summary>How far two rounds are from each other: 1.0 is the same, the worse direction counts.</summary>
    public static double Apart((double u, double d) a, (double u, double d) b)
    {
        static double X(double u, double v) => u <= 0 && v <= 0 ? 1 : Math.Min(u, v) <= 0 ? 99 : Math.Max(u, v) / Math.Min(u, v);
        return Math.Max(X(a.u, b.u), X(a.d, b.d));
    }
    /// <summary>The middle one of a direction's rounds; of an even number the mean of the two in the middle. low: the lower of the two around it, apart: how far they are from each other.</summary>
    public static (double value, double low, double apart) Middle(IEnumerable<double> l)
    {
        static double X(double u, double v) => u <= 0 && v <= 0 ? 1 : Math.Min(u, v) <= 0 ? 99 : Math.Max(u, v) / Math.Min(u, v);
        var s = l.OrderBy(x => x).ToList(); int n = s.Count; if (n == 0) return (0, 0, 1);
        if (n % 2 == 0) { double a = s[n / 2 - 1], b = s[n / 2]; return ((a + b) / 2, a, X(a, b)); }
        double m = s[n / 2], near = n == 1 ? m : new[] { s[n / 2 - 1], s[n / 2 + 1] }.OrderBy(x => Math.Abs(x - m)).First();
        return (m, Math.Min(m, near), X(m, near));
    }

    public static double TcpRttMs(string ip)
    {
        var s = new List<double>();
        for (int i = 0; i < 3; i++)
        {
            try
            {
                long t0 = Stopwatch.GetTimestamp();
                using var c = Proto.Connect(ip, Proto.KindSource, Proto.Obj(("secs", 1), ("from", Node.MyId)));
                s.Add((Stopwatch.GetTimestamp() - t0) * 1000.0 / Stopwatch.Frequency);
            }
            catch { }
        }
        return s.Count == 0 ? -1 : s.OrderBy(x => x).ElementAt(s.Count / 2);
    }

    /// <summary>Local disk write/read in MB/s with a 256 MB file.</summary>
    public static (double write, double read) Disk(string dir)
    {
        Directory.CreateDirectory(dir);
        var f = Path.Combine(dir, ".velox-disktest");
        long size = 256L << 20;
        var buf = new byte[4 << 20]; Random.Shared.NextBytes(buf);
        try
        {
            var sw = Stopwatch.StartNew();
            using (var fs = new FileStream(f, FileMode.Create, FileAccess.Write, FileShare.None, 1, FileOptions.WriteThrough))
            {
                for (long w = 0; w < size; w += buf.Length) fs.Write(buf);
                fs.Flush(true);
            }
            double wr = size / 1e6 / sw.Elapsed.TotalSeconds;
            sw.Restart();
            using (var fs = new FileStream(f, FileMode.Open, FileAccess.Read, FileShare.None, 1, FileOptions.SequentialScan))
                while (fs.Read(buf) > 0) { }
            double rd = size / 1e6 / sw.Elapsed.TotalSeconds;
            return (wr, rd);
        }
        catch { return (0, 0); }
        finally { try { File.Delete(f); } catch { } }
    }

    public static Thread Start(Action a)
    {
        var t = new Thread(() => { try { a(); } catch { } }) { IsBackground = true };
        t.Start();
        return t;
    }

    // ---------- history ----------
    static string HistoryPath => Path.Combine(Settings.DataDir, "speed_history.jsonl");
    public static void Save(JsonObject j)
    {
        try { Directory.CreateDirectory(Settings.DataDir); File.AppendAllText(HistoryPath, j.ToJsonString() + "\n"); } catch { }
    }
}
