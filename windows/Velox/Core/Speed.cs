using System.Diagnostics;
using System.Text.Json.Nodes;

namespace Velox.Core;

public static class Speed
{
    static readonly byte[] Payload = MakePayload();
    static byte[] MakePayload() { var b = new byte[1 << 20]; Random.Shared.NextBytes(b); return b; }

    // ---------- server side ----------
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
            long micros = first == 0 ? 0 : (Stopwatch.GetTimestamp() - first) * 1_000_000 / Stopwatch.Frequency;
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
            var end = Stopwatch.GetTimestamp() + secs * Stopwatch.Frequency;
            while (Stopwatch.GetTimestamp() < end) c.Out.Write(Payload);
            c.Out.Flush();
        }
        catch { }
        finally { c.Dispose(); }
    }

    // ---------- client side (Mbit/s) ----------
    public static double Upload(string ip, int secs, int streams)
    {
        long bytes = 0, maxUs = 0;
        var ts = Enumerable.Range(0, streams).Select(_ => Start(() =>
        {
            using var c = Proto.Connect(ip, Proto.KindSink, Proto.Obj(("secs", secs)), 3000);
            // A write to a link that died must not block (that made tests hang for minutes).
            c.Sock.SendTimeout = 4000;
            var end = Stopwatch.GetTimestamp() + secs * Stopwatch.Frequency;
            while (Stopwatch.GetTimestamp() < end) c.Out.Write(Payload);
            c.Out.Flush();
            c.Sock.Shutdown(System.Net.Sockets.SocketShutdown.Send);
            c.Sock.ReceiveTimeout = 4000;
            long b = Proto.ReadInt64(c.In), us = Proto.ReadInt64(c.In);
            Interlocked.Add(ref bytes, b);
            lock (Payload) if (us > maxUs) maxUs = us;
        })).ToList();
        ts.ForEach(t => t.Join());
        return maxUs <= 0 ? 0 : bytes * 8.0 / maxUs;
    }

    public static double Download(string ip, int secs, int streams, Action<double>? sampler = null)
    {
        long bytes = 0, maxUs = 0;
        var ts = Enumerable.Range(0, streams).Select(_ => Start(() =>
        {
            using var c = Proto.Connect(ip, Proto.KindSource, Proto.Obj(("secs", secs)), 3000);
            c.Sock.ReceiveTimeout = 4000;
            var buf = new byte[1 << 20];
            long first = 0;
            while (true)
            {
                int n = c.In.Read(buf, 0, buf.Length);
                if (n <= 0) break;
                if (first == 0) first = Stopwatch.GetTimestamp();
                Interlocked.Add(ref bytes, n);
            }
            long us = first == 0 ? 0 : (Stopwatch.GetTimestamp() - first) * 1_000_000 / Stopwatch.Frequency;
            lock (Payload) if (us > maxUs) maxUs = us;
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
        return maxUs <= 0 ? 0 : bytes * 8.0 / maxUs;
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
