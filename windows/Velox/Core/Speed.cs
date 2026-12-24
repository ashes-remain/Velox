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
            long total = 0, first = 0;
            while (true)
            {
                int n = c.In.Read(buf, 0, buf.Length);
                if (n <= 0) break;
                if (first == 0) first = Stopwatch.GetTimestamp();
                total += n;
            }
            long end = Stopwatch.GetTimestamp();
            long micros = first == 0 ? 0 : (end - first) * 1_000_000 / Stopwatch.Frequency;
            if (Proto.S(p, "run") is { Length: > 0 } run && first != 0)
            {
                foreach (var k in Clocks) if (Proto.NowMs() - k.Value.At > 180_000) Clocks.TryRemove(k.Key, out _);
                var ck = Clocks.GetOrAdd(run, _ => new Clock());
                lock (ck) { if (ck.First == 0 || first < ck.First) ck.First = first; if (end > ck.Last) ck.Last = end; micros = (ck.Last - ck.First) * 1_000_000 / Stopwatch.Frequency; }
            }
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

    public static double Upload(string ip, int secs, int streams)
    {
        long bytes = 0, maxUs = 0, sent = 0, sentUs = 0;
        int drain = DrainMs(); var runId = Guid.NewGuid().ToString("N")[..12];
        var ts = Enumerable.Range(0, streams).Select(_ => Start(() =>
        {
            long w = 0, t0 = 0;
            try
            {
                using var c = Proto.Connect(ip, Proto.KindSink, Proto.Obj(("secs", secs), ("run", runId)), 3000);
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

    public static double Download(string ip, int secs, int streams, Action<double>? sampler = null)
    {
        long bytes = 0, firstAll = long.MaxValue, lastAll = 0;
        var ts = Enumerable.Range(0, streams).Select(_ => Start(() =>
        {
            long first = 0, last = 0;
            try
            {
                using var c = Proto.Connect(ip, Proto.KindSource, Proto.Obj(("secs", secs)), 3000);
                c.Sock.ReceiveTimeout = 4000;
                var buf = new byte[1 << 20];
                while (true)
                {
                    int n = c.In.Read(buf, 0, buf.Length);
                    if (n <= 0) break;
                    last = Stopwatch.GetTimestamp(); if (first == 0) first = last;
                    Interlocked.Add(ref bytes, n);
                }
            }
            catch { }
            finally
            {
                // Counted even when the stream ends badly: what arrived, arrived.
                if (first != 0) lock (Payload) { if (first < firstAll) firstAll = first; if (last > lastAll) lastAll = last; }
            }
        })).ToList();
        if (sampler != null)
            Start(() =>
            {
                long last = 0;
                while (ts.Any(t => t.IsAlive))
                {
                    Thread.Sleep(1000);
                    long b = Interlocked.Read(ref bytes);
                    sampler((b - last) * 8.0 / 1_000_000); last = b;
                }
            });
        ts.ForEach(t => t.Join());
        double us = lastAll > firstAll ? (lastAll - firstAll) * 1e6 / Stopwatch.Frequency : 0;
        return us <= 0 ? 0 : bytes * 8.0 / us;
    }

    public static double TcpRttMs(string ip)
    {
        var s = new List<double>();
        for (int i = 0; i < 3; i++)
        {
            try
            {
                long t0 = Stopwatch.GetTimestamp();
                using var c = Proto.Connect(ip, Proto.KindSource, Proto.Obj(("secs", 1)));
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
    public static string History() { try { return File.ReadAllText(HistoryPath); } catch { return ""; } }
}
