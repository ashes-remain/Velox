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

    /// <summary>Send queue per stream for an older Velox's test.</summary>
    public const int TestBuf = 1 << 20;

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
