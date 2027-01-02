using System.Collections.Concurrent;
using System.Runtime.InteropServices;
using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>
/// Nothing is called received before it's really on the disk (v0.2.5.8): everything out of the memory, then the real name, then "received". And
/// after Velox was started anew in the middle of a file, the pieces that are here are read back and compared first. Safe.kt does the same on the phone.
/// </summary>
public static class Safe
{
    /// <summary>This run of Velox: a record of another run is checked first, whatever ended it.</summary>
    public static readonly string Run = Guid.NewGuid().ToString();
    /// <summary>Small files go out together.</summary>
    public const int Group = 64; public const long Small = 8L << 20;

    [DllImport("kernel32.dll", SetLastError = true, CharSet = CharSet.Unicode)] static extern bool MoveFileExW(string from, string to, int flags);
    /// <summary>The real name, and Windows says so only once that's on the disk too (MOVEFILE_WRITE_THROUGH).</summary>
    public static void Rename(string from, string to) { if (!MoveFileExW(from, to, 8)) throw new IOException($"{Path.GetFileName(to)}: {new System.ComponentModel.Win32Exception(Marshal.GetLastWin32Error()).Message}"); }

    sealed class Check { public long Total, Read; public int Bad; public volatile bool Over; public int Percent => Total <= 0 ? 100 : (int)Math.Clamp(Volatile.Read(ref Read) * 100 / Total, 0, 99); }
    static readonly ConcurrentDictionary<string, Check> Checks = new();

    /// <summary>Which of [pieces] aren't what arrived: number → checksum.</summary>
    public static HashSet<long> Wrong(string part, long size, long chunk, Dictionary<long, uint> pieces, Action<int>? seen = null)
    {
        var bad = new ConcurrentDictionary<long, byte>();
        try
        {
            using var h = File.OpenHandle(part, FileMode.Open, FileAccess.Read, FileShare.ReadWrite, FileOptions.RandomAccess);
            Parallel.ForEach(pieces.OrderBy(x => x.Key), new ParallelOptions { MaxDegreeOfParallelism = 3 }, () => new byte[1 << 20], (x, _, buf) =>
            {
                long off = x.Key * chunk, end = Math.Min(size, off + chunk); var crc = new System.IO.Hashing.Crc32(); bool ok = off < end;
                try { while (off < end) { int r = RandomAccess.Read(h, buf.AsSpan(0, (int)Math.Min(buf.Length, end - off)), off); if (r <= 0) { ok = false; break; } crc.Append(buf.AsSpan(0, r)); off += r; seen?.Invoke(r); } } catch { ok = false; }
                if (!ok || crc.GetCurrentHashAsUInt32() != x.Value) bad[x.Key] = 0;
                return buf;
            }, _ => { });
        }
        catch { foreach (var k in pieces.Keys) bad[k] = 0; }
        return bad.Keys.ToHashSet();
    }

    /// <summary>Before a file goes on after Velox was started anew. Null: nothing to check, or it's done. Else what the sender is told while it waits.</summary>
    public static string? Checking(string xfer)
    {
        static string Say(Check c) => $"{Node.MyName} checks what's already here ({c.Percent} %)";
        if (Checks.TryGetValue(xfer, out var on)) { if (!on.Over) return Say(on); Checks.TryRemove(xfer, out _); return null; }
        var rec = Resume.InRecord(xfer); if (rec == null || Proto.S(rec, "run") == Run || rec["files"] is not JsonArray files) return null;
        long chunk = Proto.I(rec, "chunk", 8 << 20), total = 0; var jobs = new List<(JsonObject o, string part, long size, Dictionary<long, uint> sums)>();
        foreach (var o in files.OfType<JsonObject>())
        {
            if (Proto.B(o, "complete") || o["sums"] is not JsonObject s || s.Count == 0) continue;
            var m = s.ToDictionary(x => long.Parse(x.Key), x => x.Value!.GetValue<uint>()); long size = Proto.L(o, "size");
            jobs.Add((o, Proto.S(o, "final") + ".velox-part", size, m)); total += m.Keys.Sum(k => Math.Max(0, Math.Min(chunk, size - k * chunk)));
        }
        if (jobs.Count == 0) return null;
        var c = new Check { Total = total }; Checks[xfer] = c;
        Node.Bg(() =>
        {
            long t0 = Proto.NowMs();
            try
            {
                foreach (var j in jobs)
                {
                    var bad = Wrong(j.part, j.size, chunk, j.sums, n => Interlocked.Add(ref c.Read, n)); if (bad.Count == 0) continue;
                    c.Bad += bad.Count; var keep = new JsonArray(); if (j.o["done"] is JsonArray d) foreach (var x in d) { long k = Convert.ToInt64(x!.ToString()); if (!bad.Contains(k)) keep.Add(k); }
                    j.o["done"] = keep; foreach (var b in bad) ((JsonObject)j.o["sums"]!).Remove("" + b);
                }
                rec["run"] = Run; Resume.PutIn(xfer, rec);
                Dbg.Log("xfer", $"checked what's here of {Proto.S(rec, "title")}: {Fmt.Size(total)} in {(Proto.NowMs() - t0) / 1000.0:0.0} s, {(c.Bad == 0 ? "all of it right" : $"{c.Bad} pieces wrong: they're sent again")}");
            }
            catch (Exception e) { Dbg.Log("xfer", "checking what's here: " + e.Message); }
            c.Over = true;
        }, "check");
        return Say(c);
    }
}
