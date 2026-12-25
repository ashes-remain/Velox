using System.Runtime.CompilerServices;
using System.Buffers.Binary;
using System.Collections.Concurrent;
using System.IO.Hashing;
using System.Text.Json.Nodes;
using Microsoft.Win32.SafeHandles;

namespace Velox.Core;

public static class Tuning
{
    public static (int streams, int chunk) Pick(List<Src> items, string route = "router", string peerId = "")
    {
        var files = items.Where(i => !i.Dir).ToList();
        long total = files.Sum(f => f.Size);
        long avg = files.Count == 0 ? 0 : total / files.Count;
        int streams = total < (8L << 20) ? 1 : avg < (4L << 20) ? 2 : 4;
        // Pieces of 1–2 MB (v0.1.25): the phone holds one per stream, so 16 streams stay ~32 MB on its side.
        int chunk = avg < (4L << 20) ? 1 << 20 : 2 << 20;
        // Best stream count the speed test found for this device on this route; at least 4 for big jobs otherwise.
        int learned = Settings.GetInt($"bs2_{peerId}_{route}");
        // Otherwise 8 on 5/6 GHz or a direct link (tests showed 8 is faster almost everywhere), 4 on 2.4 GHz.
        bool fast = route != "router" || (Wlan.Current()?.Channel ?? 36) > 14;
        // Big jobs: 8 streams (4 on 2.4 GHz). More only if a test proved more is faster; never fewer because a short
        // test burst liked 1 or 2 (long transfers need the lanes to ride out hiccups: 2 streams gave 40 of 64 MB/s).
        // Big jobs: 8 streams (4 on 2.4 GHz); 16 only where a deep test on this route kept 16 (strong links only).
        if (total >= (64L << 20)) streams = learned == 16 && fast && route == "router" ? 16 : fast ? 8 : 4;
        return (streams, chunk);
    }
}

public static class Files
{
    public static string ReceiveRoot =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads", "Velox");

    static readonly char[] Bad = { ':', '*', '?', '"', '<', '>', '|' };
    static readonly char[] Good = { '꞉', '∗', '？', '″', '‹', '›', '∣' };
    static readonly HashSet<string> Reserved = new(StringComparer.OrdinalIgnoreCase)
    { "CON", "PRN", "AUX", "NUL", "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
      "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9" };

    /// <summary>Makes a network path safe for Windows. Returns true in 'changed' if a name had to be altered.</summary>
    public static string SafeRel(string path, out bool changed)
    {
        changed = false;
        var parts = new List<string>();
        foreach (var raw in path.Replace('\\', '/').Split('/', StringSplitOptions.RemoveEmptyEntries))
        {
            if (raw == "." || raw == "..") continue;
            var chars = raw.ToCharArray();
            for (int i = 0; i < chars.Length; i++)
            {
                int k = Array.IndexOf(Bad, chars[i]);
                if (k >= 0) { chars[i] = Good[k]; changed = true; }
                else if (chars[i] < 32) { chars[i] = '_'; changed = true; }
            }
            var s = new string(chars);
            var trimmed = s.TrimEnd('.', ' ');
            if (trimmed != s) { s = trimmed.Length == 0 ? "_" : trimmed; changed = true; }
            if (Reserved.Contains(Path.GetFileNameWithoutExtension(s))) { s = "_" + s; changed = true; }
            parts.Add(s);
        }
        return parts.Count == 0 ? "file" : string.Join(Path.DirectorySeparatorChar, parts);
    }

    public static string Unique(string path)
    {
        var dir = Path.GetDirectoryName(path)!;
        var b = Path.GetFileNameWithoutExtension(path);
        var e = Path.GetExtension(path);
        for (int n = 2; ; n++)
        {
            var c = Path.Combine(dir, $"{b} ({n}){e}");
            if (!File.Exists(c) && !Directory.Exists(c)) return c;
        }
    }

    public static DateTime FromMs(long ms) => DateTime.UnixEpoch.AddMilliseconds(ms);
    public static long ToMs(DateTime utc) => new DateTimeOffset(DateTime.SpecifyKind(utc, DateTimeKind.Utc)).ToUnixTimeMilliseconds();

    public static bool SetDates(string path, long mtime, long ctime)
    {
        if (mtime <= 0) return false;
        try
        {
            File.SetLastWriteTimeUtc(path, FromMs(mtime));
            File.SetCreationTimeUtc(path, FromMs(ctime > 0 ? ctime : mtime));
            return Math.Abs(ToMs(File.GetLastWriteTimeUtc(path)) - mtime) <= 2000;
        }
        catch { return false; }
    }

    // ---------- gathering files to send ----------
    /// <summary>
    /// A batch in one line, the same on both devices: its folder, or the first file's name and how many more (never just
    /// "2 files").
    /// </summary>
    public static string BatchTitle(List<string> paths)
    {
        int n = paths.Count;
        if (n == 0) return "files";
        static string Last(string p) => p[(p.LastIndexOf('/') + 1)..];
        if (n == 1) return Last(paths[0]);
        int s = paths[0].IndexOf('/');
        if (s > 0 && paths.All(p => p.StartsWith(paths[0][..(s + 1)]))) return $"{paths[0][..s]} ({n} files)";
        return $"{Last(paths[0])} + {n - 1} more";
    }

    /// <summary>Whose storage held a big file back, in words, or null (v0.2.4).</summary>
    public static string? SlowStorage(Peer p, TransferItem ev) => ev.Total < (200L << 20) || !ev.DiskSlow ? null
        : $"{(ev.OtherDisk > ev.DiskShare ? p.Name : Node.MyName)}'s storage was the slow part";

    /// <summary>One log line per finished transfer: what, how much, how long, how fast, over which link.</summary>
    public static void Summary(TransferItem ev, string who) => Dbg.Log("xfer",
        $"{(ev.Mine ? "Sent" : "Received")} {ev.Files} file{(ev.Files == 1 ? "" : "s")} ({Fmt.Size(ev.Total)}) {(ev.Mine ? "to" : "from")} {who} in {Fmt.Dur(ev.ActiveMs)}{(ev.Mbps > 0 ? " · " + Fmt.MB(ev.Mbps) : "")} · {Proto.RouteLabel(ev.Route)}" +
        (Interlocked.Read(ref ev.Skipped) > 0 ? $" · {Fmt.Size(Interlocked.Read(ref ev.Skipped))} was already there" : "") + $" · {ev.Title}");

    public static List<Src> Gather(IEnumerable<string> paths)
    {
        var list = new List<Src>();
        foreach (var p in paths)
        {
            if (Directory.Exists(p))
            {
                var di = new DirectoryInfo(p);
                AddDir(list, di, di.Name);
            }
            else if (File.Exists(p))
            {
                var fi = new FileInfo(p);
                list.Add(new Src(fi.Name, fi.Length, ToMs(fi.LastWriteTimeUtc), ToMs(fi.CreationTimeUtc), false, fi.FullName));
            }
        }
        return list;
    }

    static void AddDir(List<Src> list, DirectoryInfo di, string rel)
    {
        list.Add(new Src(rel, 0, ToMs(di.LastWriteTimeUtc), ToMs(di.CreationTimeUtc), true, di.FullName));
        IEnumerable<FileSystemInfo> kids;
        try { kids = di.EnumerateFileSystemInfos().OrderBy(k => k.Name, StringComparer.OrdinalIgnoreCase).ToList(); }
        catch { return; }
        foreach (var k in kids)
        {
            var r = rel + "/" + k.Name;
            if (k is DirectoryInfo d) AddDir(list, d, r);
            else if (k is FileInfo f) list.Add(new Src(r, f.Length, ToMs(f.LastWriteTimeUtc), ToMs(f.CreationTimeUtc), false, f.FullName));
        }
    }
}

/// <summary>Reading the file itself failed (gone, changed, no permission): no other link helps.</summary>
public sealed class SourceException : Exception { public SourceException(string m) : base(m) { } }
/// <summary>Saving here failed (disk full, say): waiting for the sender doesn't help.</summary>
public sealed class SaveException : Exception { public SaveException(string m) : base(m) { } }

// ============================== SENDING ==============================
public static class Sender
{
    static readonly ConcurrentDictionary<string, TransferItem> ActiveOut = new();
    static readonly ConcurrentDictionary<string, (Peer p, OutgoingJob job)> Jobs = new();
    static readonly object PauseLock = new();
    /// <summary>
    /// Paused jobs. Pausing stops the data streams cleanly (nothing idles, nothing can time out), keeps the resume
    /// records on both sides, and parks the job here. Resume (either device, any time later) re-offers it and only the
    /// missing pieces are sent. After a restart the card says Interrupted and Resume still works.
    /// </summary>
    static readonly ConcurrentDictionary<string, (Peer p, OutgoingJob job)> Parked = new();
    public static bool IsParked(string xfer) => Parked.ContainsKey(xfer);
    public static OutgoingJob? JobOf(string xfer) => Jobs.TryGetValue(xfer, out var j) ? j.job : Parked.TryGetValue(xfer, out var pj) ? pj.job : null;

    /// <summary>Velox moves a running transfer onto the link that's up now: a clean stop, then on from there.</summary>
    public static void Move(Peer p, TransferItem ev, string label, string route)
    {
        // It may be between two links right now (a join cost a device its router): then it goes on over the new one by itself.
        for (long until = Proto.NowMs() + 30_000; !ev.Finished && Proto.NowMs() < until && ev.StartMs == 0 && ev.Route != route;) Thread.Sleep(200);
        if (ev.Finished || ev.Paused || ev.Route == route) return;
        UserPause(p, ev, true, moving: label);
        for (long end = Proto.NowMs() + 15_000; !IsParked(ev.Xfer) && !ev.Finished && Proto.NowMs() < end;) Thread.Sleep(100);
        if (!ev.Finished) UserPause(p, ev, false);
    }
    /// <summary>A transfer that's running or paused (its records mustn't be cleaned up).</summary>
    public static bool Busy(string xfer) => ActiveOut.ContainsKey(xfer) || Parked.ContainsKey(xfer);

    public static void SetPaused(Peer p, string xfer, bool on)
    {
        TransferItem? ev = ActiveOut.TryGetValue(xfer, out var a) ? a : Parked.TryGetValue(xfer, out var pj) ? pj.job.Ev : Jobs.TryGetValue(xfer, out var j) ? j.job.Ev : null;
        if (ev == null)
        {
            // Resumed on the other device, but this PC restarted since: continue from the kept record.
            if (!on && Resume.HasOut(xfer)) Resume.ContinueNow(p, xfer);
            return;
        }
        if (on) ev.SetPaused(true); else Unpark(ev);
    }

    /// <summary>A resume for a job that is still here (parked or running): use it instead of starting a second one.</summary>
    public static bool ResumeExisting(string xfer)
    {
        if (Parked.TryGetValue(xfer, out var pj)) { Unpark(pj.job.Ev); return true; }
        return ActiveOut.ContainsKey(xfer) || Jobs.ContainsKey(xfer);
    }

    /// <summary>The user pressed Pause/Resume on this PC (works on sending and receiving cards).</summary>
    public static void UserPause(Peer p, TransferItem ev, bool on, string moving = "")
    {
        if (ev.Finished)
        {
            if (!on && Resume.CanContinue(ev.Xfer)) Resume.ContinueNow(p, ev.Xfer);
            return;
        }
        ev.Moving = on ? moving : "";
        Node.Send(p, Proto.Obj(("t", "pause"), ("xfer", ev.Xfer), ("on", on), ("moving", ev.Moving)));
        if (ev.Mine) { if (on) ev.SetPaused(true); else Unpark(ev); }
        else Receiver.UserPause(p, ev, on);
    }

    static void Unpark(TransferItem ev)
    {
        ev.SetPaused(false);
        if (!Parked.TryRemove(ev.Xfer, out var pj)) return;
        ev.Status = "Continuing…";
        pj.p.ToBottom(ev);     // a continued transfer is the newest thing in the chat again (v0.2.2)
        Jobs[ev.Xfer] = pj;
        pj.p.Queue.Add(pj.job);
        StartWorker(pj.p);
    }

    public static void OnReconnect(Peer p)
    {
        foreach (var kv in Parked) if (ReferenceEquals(kv.Value.p, p) && !kv.Value.job.Ev.Paused) Unpark(kv.Value.job.Ev);
    }

    /// <summary>The user pressed Cancel on this PC.</summary>
    public static void UserCancel(Peer p, TransferItem ev)
    {
        if (ev.Finished) return;
        if (!ev.Mine) { Receiver.Cancel(ev.Xfer, notify: true); return; }
        if (Parked.TryRemove(ev.Xfer, out _)) { Node.Send(p, Proto.Obj(("t", "cancel"), ("xfer", ev.Xfer))); MarkCancelled(ev, "Cancelled"); return; }
        if (!ActiveOut.ContainsKey(ev.Xfer))
        {
            // Still queued or waiting for the other side.
            MarkCancelled(ev, "Cancelled");
            if (Node.Pending.TryGetValue(ev.Xfer, out var t)) t.TrySetResult(Proto.Obj(("t", "reject"), ("reason", "Cancelled")));
            return;
        }
        ev.Cancelled = true;
        lock (PauseLock) Monitor.PulseAll(PauseLock);
        Node.Send(p, Proto.Obj(("t", "cancel"), ("xfer", ev.Xfer)));
        MarkCancelled(ev, "Cancelled");
    }

    public static void CancelRemote(string xfer, string who)
    {
        TransferItem? ev = ActiveOut.TryGetValue(xfer, out var a) ? a : Jobs.TryGetValue(xfer, out var j) ? j.job.Ev
            : Parked.TryRemove(xfer, out var pj) ? pj.job.Ev : null;
        if (ev == null) return;
        ev.Cancelled = true;
        lock (PauseLock) Monitor.PulseAll(PauseLock);
        if (Node.Pending.TryGetValue(xfer, out var t)) t.TrySetResult(Proto.Obj(("t", "reject"), ("reason", "Cancelled by " + who)));
        if (Node.Pending.TryGetValue("done:" + xfer, out var d)) d.TrySetResult(Proto.Obj(("ok", false), ("error", "Cancelled by " + who)));
        MarkCancelled(ev, "Cancelled by " + who);
    }

    static void MarkCancelled(TransferItem ev, string msg)
    {
        Resume.DeleteOut(ev.Xfer);
        if (ev.Finished) return;
        ev.Cancelled = true;
        ev.SetPaused(false);
        ev.Status = msg; ev.Finished = true; ev.Ok = false; ev.EndMs = Proto.NowMs();
        History.Touch();
    }


    /// <summary>Receiver-confirmed progress, so both devices show the same numbers.</summary>
    public static void OnProgress(string xfer, long done)
    {
        if (ActiveOut.TryGetValue(xfer, out var ev)) Interlocked.Exchange(ref ev.Confirmed, done);
    }

    /// <summary>Offered, and no answer yet (v0.2.4): told to the other device when it asks whether the file still comes.</summary>
    static readonly ConcurrentDictionary<string, byte> Offering = new();
    public static string State(string xfer) => Offering.ContainsKey(xfer) ? "offering" : ActiveOut.ContainsKey(xfer) ? "sending" : "waiting";
    public static bool IsBusy(string xfer) => ActiveOut.ContainsKey(xfer) || Jobs.ContainsKey(xfer) || Parked.ContainsKey(xfer);

    /// <summary>Connects by itself when the phone is only nearby over Bluetooth (hotspot first, per your rule).</summary>
    public static void AutoConnect(Peer p)
    {
        if (p.Control != null || !p.BtNearby || p.Plat != "android") return;
        // Home first (v0.2.4): nobody on the way back to the router is pulled onto another link.
        if (RouteSwitch.Home(p, "before a new link over Bluetooth")) return;
        Beacon.ConnectSmart(p);
        if (p.ActiveRoute != null) p.LinkMine = true;
    }

    public static void Enqueue(Peer p, string title, List<Src> items) => EnqueueWith(p, title, items, Guid.NewGuid().ToString(), 0);
    public static void EnqueueResume(Peer p, string xfer, string title, List<Src> items, int chunk) => EnqueueWith(p, title, items, xfer, chunk);

    static void EnqueueWith(Peer p, string title, List<Src> items, string xfer, int chunk)
    {
        var files = items.Where(i => !i.Dir).ToList();
        var ev = new TransferItem(xfer, true, title, files.Sum(f => f.Size), files.Count);
        ev.PeerId = p.Id;
        Visit.Only(p);       // a fast link with another device goes first, unless a file still runs over it
        if (chunk > 0)
        {
            ev.Status = "Continuing…";
            Ui.Run(() => { foreach (var old in p.Events.OfType<TransferItem>().Where(x => x.Xfer == xfer).ToList()) p.Events.Remove(old); });
        }
        ev.Paths = files.Take(500).Select(f => f.Full ?? "").ToList();
        ev.Names = files.Take(200).Select(f => f.Path).ToList();
        p.Add(ev);
        var job = new OutgoingJob(title, items, ev) { ResumeChunk = chunk };
        Jobs[ev.Xfer] = (p, job);
        p.Queue.Add(job);
        StartWorker(p);
    }

    static void StartWorker(Peer p)
    {
        lock (p)
        {
            if (p.Worker is { IsAlive: true }) return;
            p.Worker = new Thread(() =>
            {
                while (p.Queue.TryTake(out var job, TimeSpan.FromSeconds(60)))
                {
                    try { if (!job.Ev.Finished) Run(p, job); }
                    catch (Exception e) { if (!job.Ev.Cancelled) Fail(job.Ev, e.Message); }
                    finally { Jobs.TryRemove(job.Ev.Xfer, out _); History.Touch(); }
                }
            }) { IsBackground = true, Name = "send" };
            p.Worker.Start();
        }
    }

    static void Fail(TransferItem ev, string msg)
    {
        if (ev.Finished) return;
        ev.Status = "Failed: " + msg; ev.Finished = true; ev.Ok = false; ev.EndMs = Proto.NowMs();
    }

    sealed class Chunk { public int Index; public long Offset; public int Len; }

    static void Run(Peer p, OutgoingJob job)
    {
        var ev = job.Ev;
        var xfer = ev.Xfer;
        var (streams, picked) = Tuning.Pick(job.Items, p.Route, p.Id);
        var firstRoute = p.Route;
        int chunk = job.ResumeChunk > 0 ? job.ResumeChunk : picked;
        ev.Streams = streams;
        var arr = new JsonArray();
        for (int i = 0; i < job.Items.Count; i++)
        {
            var s = job.Items[i];
            var o = Proto.Obj(("i", i), ("path", s.Path), ("mtime", s.Mtime), ("ctime", s.Ctime));
            if (s.Dir) o["dir"] = true; else o["size"] = s.Size;
            arr.Add(o);
        }
        var offer = Proto.Obj(("t", "offer"), ("xfer", xfer), ("files", arr), ("streams", streams), ("chunk", chunk), ("resume", job.ResumeChunk > 0), ("title", ev.Title));

        JsonObject reply; int silent = 0; bool byBt = false;
        while (true)
        {
            // Not connected: wait (until cancelled), connecting over Bluetooth by ourselves when we can.
            bool tried = false;
            while (!Node.AwaitControl(p, 5_000))
            {
                if (ev.Finished) return;
                if (ev.WantRetry) { ev.WantRetry = false; tried = false; }
                var other = Visit.BusyWith(p);
                if (other != null && !Lan.All().Any(a => Proto.RouteOf(a.Ip) == "router")) { ev.Status = $"Waiting: {other.Name} still has a file on its way"; continue; }
                if (!tried && p.BtNearby && other == null)
                {
                    tried = true; byBt = true;
                    ev.Status = "Connecting over Bluetooth…";
                    Node.Bg(() => AutoConnect(p), "autoconnect");
                }
                else if (!ev.Status.StartsWith("Connecting") || !p.BtNearby) { ev.Status = $"Waiting for {p.Name}"; if (!p.BtNearby) Beacon.EnsureBtOn(); }
            }
            // A new device has to accept this PC first; the file waits, nothing is refused by silence (v0.2.4).
            if (!Trust.AwaitOpen(p, ev.Title, () => !ev.Finished, say: s => ev.Status = s))
            {
                if (ev.Finished) return;
                Fail(ev, $"{p.Name} said not now"); return;
            }
            if (p.Control == null) continue;
            if (ev.Status.StartsWith("Waiting for") || ev.Status.StartsWith("Connecting")) ev.Status = "Queued";
            var tcs = Node.Expect(xfer);
            p.OfferOutstanding = true;
            Offering[xfer] = 0;
            // The answer can only come over the connection it was asked on. A new one is there (the link broke, a device came
            // home)? Then it's asked again at once, not after the 30 s are over (v0.2.4: seen as 18 s of nothing).
            var on = p.Control; bool went = Node.Send(p, (JsonObject)offer.DeepClone()), moved = !went;
            for (long until = Proto.NowMs() + (went ? 30_000 : 600); !tcs.Task.IsCompleted && Proto.NowMs() < until && !ev.Finished;)
                if (!tcs.Task.Wait(400) && p.Control is { } c2 && !ReferenceEquals(c2, on)) { moved = true; break; }
            Node.Pending.TryRemove(xfer, out _); reply = tcs.Task.IsCompletedSuccessfully ? tcs.Task.Result : Proto.Obj(("t", moved ? "moved" : "timeout"));
            Offering.TryRemove(xfer, out _);
            if (ev.Finished) { p.OfferOutstanding = false; return; }
            var t = Proto.S(reply, "t");
            if (t == "accept") break;
            if (t == "moved") continue;
            if (t == "already")
            {
                p.OfferOutstanding = false;
                Resume.DeleteOut(xfer);
                Interlocked.Exchange(ref ev.Skipped, ev.Total); Interlocked.Exchange(ref ev.Done, ev.Total); Interlocked.Exchange(ref ev.Confirmed, ev.Total);
                ev.Ok = true; ev.Finished = true; ev.EndMs = Proto.NowMs();
                ev.Status = $"Already on {p.Name}";
                ev.Detail = $"nothing to send ({ev.Files} file{(ev.Files == 1 ? "" : "s")} already there)";
                History.Touch();
                return;
            }
            // The card says why it's waiting (v0.2.0).
            if (t == "wait") { var why = Proto.S(reply, "why"); ev.Status = "Waiting: " + (why.Length > 0 ? why : $"{p.Name} is busy with another transfer"); Thread.Sleep(2000); continue; }
            if (t == "timeout")
            {
                ev.Status = "Waiting for the link…"; Thread.Sleep(2000);
                // Offered twice into silence although the link stands (v0.2.4): the link is made new, once.
                if (++silent == 2 && p.Control != null)
                {
                    Dbg.Log("xfer", $"{p.Name} didn't answer two offers for {ev.Title}: starting again from the router");
                    if (p.ActiveRoute != null) RouteSwitch.Deactivate(p); else p.Control?.Close();
                    RouteSwitch.Home(p, "after two silent offers");
                }
                continue;
            }
            p.OfferOutstanding = false;
            Fail(ev, Proto.S(reply, "reason", "Declined"));
            return;
        }
        p.OfferOutstanding = false;

        var skip = new HashSet<int>();
        if (reply["skip"] is JsonArray sk) foreach (var x in sk) skip.Add(Convert.ToInt32(x!.ToString()));
        // Continuing: pieces the receiver already has, per file.
        var have = new Dictionary<int, HashSet<long>>();
        if (reply["have"] is JsonObject hv)
            foreach (var kv in hv)
                if (kv.Value is JsonArray ha) have[int.Parse(kv.Key)] = ha.Select(v => Convert.ToInt64(v!.ToString())).ToHashSet();
        var chunks = new ConcurrentQueue<Chunk>();
        var remaining = new ConcurrentDictionary<int, int>();
        long skipped = 0;
        for (int i = 0; i < job.Items.Count; i++)
        {
            var s = job.Items[i];
            if (s.Dir) continue;
            if (skip.Contains(i)) { skipped += s.Size; continue; }
            int n = 0;
            have.TryGetValue(i, out var got);
            for (long off = 0; off < s.Size; off += chunk)
            {
                int len = (int)Math.Min(chunk, s.Size - off);
                if (got != null && got.Contains(off / chunk)) { skipped += len; continue; }
                chunks.Enqueue(new Chunk { Index = i, Offset = off, Len = len });
                n++;
            }
            if (n > 0) remaining[i] = n;
        }
        Interlocked.Exchange(ref ev.Done, skipped);
        Interlocked.Exchange(ref ev.Skipped, skipped);
        if (skip.Count > 0) ev.Detail = $"{skip.Count} already there, skipped";
        if (have.Count > 0) ev.Detail = $"continued: {Fmt.Size(skipped)} was already there";
        Resume.SaveOut(p, job, chunk);
        // The file comes first (v0.2.3): with a shared router it starts there at once and the link you picked (or a
        // faster one, on Auto) is set up next to it; no question holds it.
        ev.Status = "Queued";
        Mover.Begin(p, job, ev.Total - skipped);
        if (ev.Finished) return;
        // On a fast link, check the other device really answers there; a fresh one can need a few seconds.
        bool reach = false;
        for (long until = Proto.NowMs() + 10_000; ;)
        {
            if (p.Route == "router" || Reachable(p)) { reach = true; break; }
            if (Proto.NowMs() >= until) break;
            Thread.Sleep(700);
        }
        if (!reach)
        {
            ev.Detail = $"the {Proto.RouteLabel(p.Route)} link didn't answer; using the router";
            if (p.ActiveRoute != null) RouteSwitch.Deactivate(p); else p.RouteIp = null;
            Node.AwaitControl(p, 15_000);
        }
        var doneT = Node.Expect("done:" + xfer);
        ActiveOut[xfer] = ev;
        Interlocked.Increment(ref Node.ActiveBulk);
        // The stream count goes with the route actually used (it may have switched after the offer).
        if (p.Route != firstRoute)
        {
            int n2 = Tuning.Pick(job.Items, p.Route, p.Id).streams;
            if (n2 != streams) { streams = n2; ev.Streams = n2; Node.Send(p, Proto.Obj(("t", "xfer_streams"), ("xfer", xfer), ("n", n2))); }
        }
        ev.Status = "Sending";
        ev.StartMs = Proto.NowMs(); ev.PausedMs = 0; ev.PauseStart = 0;
        // Named after the address the data really goes to (v0.2.4: "Sent · Router" once stood on a file that went over Wi-Fi Direct).
        ev.Route = p.RouteIp != null ? p.Route : Proto.RouteOf(p.Ip);
        // Velox went against the pick, because the file comes first: said once, quietly, on its card.
        // (A picked link that's only being set up now is no refusal: Mover says it if it fails.)
        if (p.ManualRoute == "router" && ev.Route != "router" && ev.MoveNote.Length == 0) Mover.Note(p, ev, $"{Proto.RouteLabel(p.ManualRoute)} didn't answer, so it went over {Proto.RouteLabel(ev.Route)}");
        else if (byBt && ev.Route != "router" && p.ManualRoute == null && ev.MoveNote.Length == 0) Mover.Note(p, ev, $"The router didn't connect the two, so it went over {Proto.RouteLabel(ev.Route)}");
        RouteSwitch.Busy(p);
        RouteSwitch.LogChannels(p);
        Pace.Start(p, ev);
        Race.TdlsFor(p, ev);
        bool source = false;
        var handles = new ConcurrentDictionary<int, SafeFileHandle>();
        string? err = null;
        var pausedStop = new StrongBox<bool>(false);
        try
        {
            var ip = p.Ip ?? throw new IOException($"No address for {p.Name}");
            var threads = Enumerable.Range(0, streams).Select(_ =>
            {
                var th = new Thread(() =>
                {
                    try { Stream(ip, xfer, job.Items, chunks, remaining, handles, chunk, ev, () => err != null || ev.Cancelled, pausedStop); }
                    catch (Exception e) { if (Interlocked.CompareExchange(ref err, e.Message, null) == null && e is SourceException) source = true; }
                }) { IsBackground = true, Name = "stream" };
                th.Start();
                return th;
            }).ToList();
            foreach (var th in threads) th.Join();
            if (ev.Cancelled) { Resume.DeleteOut(xfer); return; }
            if (pausedStop.Value && err == null)
            {
                // Paused: the streams stopped cleanly. Park the job; Resume picks it up from here.
                Pending.Remove("done:" + xfer);
                job.ResumeChunk = chunk;
                Resume.SaveOut(p, job, chunk);
                Parked[xfer] = (p, job);
                ev.Status = "Paused";
                ev.Detail = $"paused at {Fmt.Size(ev.Shown)}; press Resume to continue (also after a restart)";
                if (!ev.Paused) Node.Bg(() => { Thread.Sleep(300); Unpark(ev); }, "unpark");
                return;
            }
            if (err != null)
            {
                Pending.Remove("done:" + xfer);
                // The link broke, not the file: it goes on from where it was, over whatever connects the two next (v0.2.3).
                if (ev.Shown - job.BreakAt > (32L << 20)) job.Breaks = 0;
                if (!source && !ev.Cancelled && job.Breaks < 5)
                {
                    job.Breaks++; job.BreakAt = ev.Shown;
                    Dbg.Log("xfer", $"the {Proto.RouteLabel(ev.Route)} link broke at {Fmt.Size(ev.Shown)} ({err}): going on by itself ({job.Breaks})");
                    Node.SendAny(p, Proto.Obj(("t", "xfer_stop"), ("xfer", xfer), ("reason", err), ("again", true)));
                    // Broken twice in a row on this link without getting further: it isn't one (v0.2.4). Home, and on from there.
                    if (p.Route != "router" && (job.Breaks >= 2 || !Reachable(p)))
                    {
                        if (p.ActiveRoute != null) RouteSwitch.Deactivate(p); else p.RouteIp = null;
                        Mover.Note(p, ev, $"The {Proto.RouteLabel(ev.Route)} link broke · going on over what's left");
                    }
                    job.ResumeChunk = chunk;
                    Resume.SaveOut(p, job, chunk);
                    ev.StartMs = 0; ev.Status = "Reconnecting…"; ev.Detail = "";
                    Parked[xfer] = (p, job);
                    int wait = 1200 + 800 * job.Breaks;
                    Node.Bg(() => { Thread.Sleep(wait); if (!ev.Cancelled) Unpark(ev); }, "go-on");
                    return;
                }
                // Keep the record: the phone keeps its half-file, and both get "Continue?" next time.
                // A failing send tells the receiver (v0.2.0): its card ends too, instead of waiting for bytes.
                Node.SendAny(p, Proto.Obj(("t", "xfer_stop"), ("xfer", xfer), ("reason", err)));
                ev.Status = "Interrupted: " + err; ev.Finished = true; ev.Ok = false; ev.EndMs = Proto.NowMs();
                ev.Detail = $"you'll be asked to continue when {p.Name} is back";
                return;
            }
            ev.Status = "Finishing…";
            var r = Node.Await("done:" + xfer, doneT, 180_000) ?? Proto.Obj(("ok", false), ("error", "No final report"));
            if (ev.Finished) return;
            ev.EndMs = Proto.NowMs(); ev.Ok = Proto.B(r, "ok");
            // One speed on both devices: the receiver's (data that actually arrived, from its first byte).
            if (ev.Ok && Proto.L(r, "active") > 0) { ev.StartMs = ev.EndMs - Proto.L(r, "active"); ev.PausedMs = 0; ev.PauseStart = 0; }
            if (ev.Ok) { Interlocked.Exchange(ref ev.Confirmed, ev.Total); Resume.DeleteOut(xfer); }
            ev.Finished = true;
            ev.Status = ev.Ok ? "Delivered" : "Failed: " + Proto.S(r, "error");
            if (ev.Ok) Files.Summary(ev, p.Name); else Dbg.Log("xfer", $"sending {ev.Title} to {p.Name} failed: {Proto.S(r, "error")}");
            if (ev.Ok) { RouteSwitch.Record(p, ev.Route, ev.Total - Interlocked.Read(ref ev.Skipped), ev.ActiveMs, true, ev.DiskSlow); Mover.Finished(p, ev); }
            if (ev.Ok)
            {
                var parts = new List<string> { $"dates {Proto.I(r, "datesOk")}/{Proto.I(r, "datesOk") + Proto.I(r, "datesFailed")} kept" };
                if (Proto.L(r, "setup") >= 3000) parts.Add($"{Fmt.N(Proto.L(r, "setup") / 1000.0)} s to set up the link first");
                if (Proto.I(r, "renamed") > 0) parts.Add($"{Proto.I(r, "renamed")} renamed");
                if (Files.SlowStorage(p, ev) is { } slow) parts.Add(slow);
                // Notes from a pause or an interruption are history once it's delivered.
                if (ev.Detail.Length > 0 && !ev.Detail.StartsWith("paused at") && !ev.Detail.StartsWith("you'll be asked")) parts.Add(ev.Detail);
                ev.Detail = string.Join(" · ", parts);
            }
        }
        finally
        {
            foreach (var h in handles.Values) try { h.Dispose(); } catch { }
            ActiveOut.TryRemove(xfer, out _);
            Interlocked.Decrement(ref Node.ActiveBulk);
            RouteSwitch.Idle(p);
        }
    }

    static class Pending { public static void Remove(string k) => Node.Pending.TryRemove(k, out _); }

    /// <summary>A 2 s check that the phone answers on its current address.</summary>
    public static bool Reachable(Peer p)
    {
        var ip = p.Ip; if (ip == null) return false;
        try
        {
            using var s = new System.Net.Sockets.Socket(System.Net.Sockets.AddressFamily.InterNetwork, System.Net.Sockets.SocketType.Stream, System.Net.Sockets.ProtocolType.Tcp);
            return Proto.TryConnect(s, ip, 2000, out _);
        }
        catch { return false; }
    }

    static void Stream(string ip, string xfer, List<Src> items, ConcurrentQueue<Chunk> chunks,
        ConcurrentDictionary<int, int> remaining, ConcurrentDictionary<int, SafeFileHandle> handles,
        int chunkSize, TransferItem ev, Func<bool> stop, StrongBox<bool> pausedStop)
    {
        using var c = Proto.Connect(ip, Proto.KindData, Proto.Obj(("xfer", xfer), ("from", Node.MyId)));
        var buf = new byte[chunkSize];
        var hdr = new byte[20];
        while (true)
        {
            if (stop()) { if (ev.Cancelled) return; break; }
            if (ev.Paused || pausedStop.Value)
            {
                // Tell the receiver this stream ends because of a pause (not an error), then stop.
                pausedStop.Value = true;
                Array.Clear(hdr);
                BinaryPrimitives.WriteUInt32BigEndian(hdr.AsSpan(0), Proto.PauseIndex);
                c.Out.Write(hdr); c.Out.Flush();
                c.Sock.Shutdown(System.Net.Sockets.SocketShutdown.Send);
                c.Sock.ReceiveTimeout = 10_000;
                try { while (c.In.ReadByte() >= 0) { } } catch { }
                return;
            }
            if (!chunks.TryDequeue(out var ck)) break;
            long t0 = System.Diagnostics.Stopwatch.GetTimestamp();
            try
            {
                var h = handles.GetOrAdd(ck.Index, i => File.OpenHandle(items[i].Full!, FileMode.Open, FileAccess.Read,
                    FileShare.ReadWrite | FileShare.Delete, FileOptions.RandomAccess));
                int got = 0;
                while (got < ck.Len)
                {
                    int n = RandomAccess.Read(h, buf.AsSpan(got, ck.Len - got), ck.Offset + got);
                    if (n <= 0) throw new SourceException($"{items[ck.Index].Path} got shorter while sending");
                    got += n;
                }
            }
            catch (SourceException) { throw; }
            catch (Exception e) { throw new SourceException($"can't read {items[ck.Index].Path} ({e.Message})"); }
            uint crc = Crc32.HashToUInt32(buf.AsSpan(0, ck.Len));
            long t1 = System.Diagnostics.Stopwatch.GetTimestamp();
            BinaryPrimitives.WriteInt32BigEndian(hdr.AsSpan(0), ck.Index);
            BinaryPrimitives.WriteInt64BigEndian(hdr.AsSpan(4), ck.Offset);
            BinaryPrimitives.WriteInt32BigEndian(hdr.AsSpan(12), ck.Len);
            BinaryPrimitives.WriteUInt32BigEndian(hdr.AsSpan(16), crc);
            c.Out.Write(hdr);
            c.Out.Write(buf, 0, ck.Len);
            Interlocked.Add(ref ev.DiskTicks, t1 - t0); Interlocked.Add(ref ev.NetTicks, System.Diagnostics.Stopwatch.GetTimestamp() - t1);
            Interlocked.Add(ref ev.Done, ck.Len);
            if (remaining.AddOrUpdate(ck.Index, 0, (_, v) => v - 1) == 0 && handles.TryRemove(ck.Index, out var done)) done.Dispose();
        }
        Array.Clear(hdr);
        BinaryPrimitives.WriteUInt32BigEndian(hdr.AsSpan(0), Proto.EndIndex);
        c.Out.Write(hdr);
        c.Out.Flush();
        c.Sock.Shutdown(System.Net.Sockets.SocketShutdown.Send);
        c.Sock.ReceiveTimeout = 30_000;
        try { while (c.In.ReadByte() >= 0) { } } catch { }
    }
}

// ============================== RECEIVING ==============================
public sealed class InFile
{
    public int Index; public string Final = ""; public long Size; public long Mtime; public long Ctime;
    public string Part => Final + ".velox-part";
    public SafeFileHandle? Handle;
    public long Remaining;
    /// <summary>Pieces received (offset / chunk), for resuming.</summary>
    public readonly ConcurrentDictionary<long, byte> DoneChunks = new();
    public volatile bool Complete;
}

public sealed class Incoming
{
    public Peer Peer = null!; public string Xfer = ""; public int Streams; public int Chunk;
    public Dictionary<int, InFile> Files = new();
    public List<(string path, long mtime, long ctime)> Dirs = new();
    public TransferItem Ev = null!;
    public int Renamed, Ended, Finished, DatesOk, DatesFailed, PendingFiles;
    /// <summary>1 once data arrived: the clock starts at the first byte, not at the offer (route setup isn't transfer time).</summary>
    public int GotData;
    public long SetupMs;
    /// <summary>The connections this try runs over: closed with it, so none of them writes into the next one (v0.2.4).</summary>
    public readonly ConcurrentDictionary<Conn, byte> Conns = new();
}

public static class Receiver
{
    static readonly ConcurrentDictionary<string, Incoming> Active = new();

    /// <summary>Paused transfers whose streams have stopped: the card stays, the half-files and record are kept.</summary>
    static readonly ConcurrentDictionary<string, (Peer p, TransferItem ev)> Parked = new();

    /// <summary>The sender changed the stream count after the offer (its route switched).</summary>
    public static void SetStreams(string xfer, int n) { if (n > 0 && Active.TryGetValue(xfer, out var inc)) { inc.Streams = n; inc.Ev.Streams = n; } }

    /// <summary>A transfer that's running or paused (its half-files mustn't be cleaned up).</summary>
    public static bool Busy(string xfer) => Active.ContainsKey(xfer) || Parked.ContainsKey(xfer);

    public static void SetPaused(string xfer, bool on)
    {
        TransferItem? ev = Active.TryGetValue(xfer, out var inc) ? inc.Ev : Parked.TryGetValue(xfer, out var pk) ? pk.ev : null;
        if (ev == null) return;
        ev.SetPaused(on);
        if (!on && Parked.ContainsKey(xfer)) ev.Status = "Continuing…";
    }

    public static void UserPause(Peer p, TransferItem ev, bool on)
    {
        ev.SetPaused(on);
        if (!on && Parked.ContainsKey(ev.Xfer)) ev.Status = p.Control != null ? "Continuing…" : $"Will continue when {p.Name} is back";
    }

    public static void OnReconnect(Peer p)
    {
        foreach (var kv in Parked)
            if (ReferenceEquals(kv.Value.p, p) && !kv.Value.ev.Paused) Node.Send(p, Proto.Obj(("t", "pause"), ("xfer", kv.Key), ("on", false)));
    }

    public static bool IsParked(string xfer) => Parked.ContainsKey(xfer);

    /// <summary>
    /// The link broke (v0.2.3): everything is kept and the card waits for the sender, who goes on by itself over the
    /// next link. Only after 2 minutes without it does the card say Interrupted.
    /// </summary>
    static void Hold(Incoming inc, string why)
    {
        if (Interlocked.Exchange(ref inc.Finished, 1) == 1) return;
        Active.TryRemove(inc.Xfer, out _);
        Interlocked.Decrement(ref Node.ActiveBulk);
        foreach (var c in inc.Conns.Keys) try { c.Dispose(); } catch { }
        foreach (var f in inc.Files.Values) try { f.Handle?.Dispose(); f.Handle = null; } catch { }
        Resume.SaveIn(inc);
        var ev = inc.Ev;
        Dbg.Log("xfer", $"the link with {inc.Peer.Name} broke at {Fmt.Size(Interlocked.Read(ref ev.Done))} ({why}): waiting for it to go on");
        ev.SetPaused(false); ev.StartMs = 0;
        Parked[inc.Xfer] = (inc.Peer, ev);
        ev.Status = $"Waiting for {inc.Peer.Name}…"; ev.Detail = "";
        History.Touch(); Ui.Run(ev.RaiseAll);
        Node.Bg(() =>
        {
            for (long until = Proto.NowMs() + 120_000; Proto.NowMs() < until && Parked.TryGetValue(inc.Xfer, out var q) && ReferenceEquals(q.ev, ev);) Thread.Sleep(1000);
            if (!Parked.TryGetValue(inc.Xfer, out var pk) || !ReferenceEquals(pk.ev, ev) || ev.Paused || !Parked.TryRemove(inc.Xfer, out _)) return;
            ev.Status = "Interrupted: " + why; ev.Detail = $"kept {Fmt.Size(Interlocked.Read(ref ev.Done))}; you'll be asked to continue";
            ev.EndMs = Proto.NowMs(); ev.StartMs = ev.EndMs; ev.Ok = false; ev.Finished = true;
            History.Touch(); Ui.Run(ev.RaiseAll);
        }, "xfer-hold");
    }

    /// <summary>All streams stopped because of a pause: keep everything and wait for Resume.</summary>
    static void Park(Incoming inc)
    {
        if (Interlocked.Exchange(ref inc.Finished, 1) == 1) return;
        Active.TryRemove(inc.Xfer, out _);
        Interlocked.Decrement(ref Node.ActiveBulk);
        foreach (var f in inc.Files.Values) try { f.Handle?.Dispose(); f.Handle = null; } catch { }
        Resume.SaveIn(inc);
        var ev = inc.Ev;
        if (!ev.Paused) ev.SetPaused(true);
        Parked[inc.Xfer] = (inc.Peer, ev);
        ev.Status = "Paused";
        ev.Detail = $"paused at {Fmt.Size(Interlocked.Read(ref ev.Done))}; press Resume to continue (also after a restart)";
        History.Touch();
    }

    /// <summary>One data stream ended. When all have: done if everything arrived, parked if paused, else incomplete.</summary>
    static void StreamEnded(Incoming inc)
    {
        if (Interlocked.Increment(ref inc.Ended) < inc.Streams) return;
        if (Volatile.Read(ref inc.PendingFiles) > 0 && inc.Ev.Paused && !inc.Ev.Cancelled) Park(inc); else Complete(inc);
    }

    public static void OnOffer(Peer p, ControlConn cc, JsonObject j)
    {
        var xfer = Proto.S(j, "xfer");
        // Offered again (v0.2.4): the sender has given up on the try this PC still waits for (its "link broke" got lost).
        // What's here is kept, and this offer is the one that counts. Before, both waited for each other for ever.
        bool again = Active.TryGetValue(xfer, out var oldTry);
        if (again) Hold(oldTry!, $"{p.Name} offers it again");
        if (Node.ActiveBulk > 0 || (p.OfferOutstanding && string.CompareOrdinal(Node.MyId, p.Id) < 0))
        {
            var why = !Active.IsEmpty ? $"{Node.MyName} is receiving another transfer" : Node.ActiveBulk > 0 ? $"{Node.MyName} is busy with another transfer" : "both sent at once; this one goes next";
            cc.Send(Proto.Obj(("t", "wait"), ("xfer", xfer), ("why", why))); return;
        }
        try
        {
            var root = Files.ReceiveRoot;
            Directory.CreateDirectory(root);
            var inc = new Incoming { Peer = p, Xfer = xfer, Streams = Math.Max(1, Proto.I(j, "streams", 1)), Chunk = Proto.I(j, "chunk", 8 << 20) };
            var skip = new JsonArray();
            long need = 0, total = 0; int count = 0;
            string? firstName = null;
            var names = ((JsonArray)j["files"]!).Select(n => n!.AsObject()).Where(o => !Proto.B(o, "dir")).Select(o => Proto.S(o, "path").Replace('\\', '/')).ToList();
            // Continuing an interrupted transfer: reuse the kept half-files and say which pieces are here.
            var rec = Proto.B(j, "resume") || again ? Resume.InRecord(xfer) : null;
            if (rec != null && !Proto.B(j, "resume") && Proto.I(rec, "chunk", 0) != Proto.I(j, "chunk", -1)) rec = null;
            var haveJ = new JsonObject();
            if (rec != null)
            {
                inc.Chunk = Proto.I(rec, "chunk", 8 << 20);
                long ch = inc.Chunk;
                firstName = Proto.S(rec, "title");
                foreach (var n in (JsonArray)rec["files"]!)
                {
                    var o = n!.AsObject();
                    int i = Proto.I(o, "i"); long size = Proto.L(o, "size");
                    total += size; count++;
                    if (Proto.B(o, "complete")) { skip.Add(i); continue; }
                    var f = new InFile { Index = i, Final = Proto.S(o, "final"), Size = size, Mtime = Proto.L(o, "mtime"), Ctime = Proto.L(o, "ctime") };
                    if (File.Exists(f.Part) && o["done"] is JsonArray d) foreach (var c in d) f.DoneChunks[Convert.ToInt64(c!.ToString())] = 0;
                    long got = f.DoneChunks.Keys.Sum(c => Math.Max(0, Math.Min(ch, size - c * ch)));
                    f.Remaining = size - got; need += size - got;
                    if (!f.DoneChunks.IsEmpty) { var a = new JsonArray(); foreach (var c in f.DoneChunks.Keys) a.Add(c); haveJ[i.ToString()] = a; }
                    inc.Files[i] = f;
                }
                if (rec["dirs"] is JsonArray da) foreach (var n in da) if (n is JsonObject o) inc.Dirs.Add((Proto.S(o, "path"), Proto.L(o, "mtime"), Proto.L(o, "ctime")));
            }
            if (rec == null) foreach (var node in (JsonArray)j["files"]!)
            {
                var o = node!.AsObject();
                int i = Proto.I(o, "i");
                var rel = Files.SafeRel(Proto.S(o, "path"), out bool changed);
                if (changed) inc.Renamed++;
                long mtime = Proto.L(o, "mtime"), ctime = Proto.L(o, "ctime");
                var full = Path.Combine(root, rel);
                if (Proto.B(o, "dir")) { inc.Dirs.Add((full, mtime, ctime)); continue; }
                long size = Proto.L(o, "size");
                total += size; count++;
                firstName ??= Path.GetFileName(full);
                if (File.Exists(full))
                {
                    var fi = new FileInfo(full);
                    if (fi.Length == size && Math.Abs(Files.ToMs(fi.LastWriteTimeUtc) - mtime) <= 2000) { skip.Add(i); continue; }
                    full = Files.Unique(full);
                }
                need += size;
                inc.Files[i] = new InFile { Index = i, Final = full, Size = size, Mtime = mtime, Ctime = ctime, Remaining = size };
            }
            long free = new DriveInfo(Path.GetPathRoot(root)!).AvailableFreeSpace;
            if (free < need + (50L << 20))
            {
                cc.Send(Proto.Obj(("t", "reject"), ("xfer", xfer),
                    ("reason", $"Not enough space on {Node.MyName}: needs {Fmt.Size(need)}, {Fmt.Size(free)} free")));
                return;
            }
            // The sender's own name for the batch (v0.2.2); an older Velox doesn't send one.
            var sent = Proto.S(j, "title");
            var title = count == 1 ? firstName ?? "file" : sent.Length > 0 ? sent : rec != null ? Proto.S(rec, "title") : Files.BatchTitle(names);
            if (count > 0 && inc.Files.Count == 0 && inc.Dirs.Count == 0)
            {
                // Everything is already here: nothing to receive.
                var ae = new TransferItem(xfer, false, title, total, count) { };
                Interlocked.Exchange(ref ae.Skipped, total); Interlocked.Exchange(ref ae.Done, total);
                ae.Ok = true; ae.Finished = true; ae.Status = "Already here";
                ae.Detail = $"nothing to receive ({count} file{(count == 1 ? "" : "s")} already saved)";
                p.Add(ae);
                cc.Send(Proto.Obj(("t", "already"), ("xfer", xfer)));
                return;
            }
            // Continuing a paused transfer: keep the same card.
            TransferItem? reuse = Parked.TryRemove(xfer, out var pk) ? pk.ev : null;
            inc.Ev = reuse ?? new TransferItem(xfer, false, title, total, count);
            inc.Ev.PeerId = p.Id;
            inc.Ev.Names = names.Take(200).ToList();
            if (reuse != null) { reuse.SetPaused(false); reuse.Status = "Receiving"; reuse.PausedMs = 0; reuse.PauseStart = 0; Interlocked.Exchange(ref reuse.Confirmed, -1); }
            Interlocked.Exchange(ref inc.Ev.Done, total - need);
            Interlocked.Exchange(ref inc.Ev.Skipped, total - need);
            if (skip.Count > 0) inc.Ev.Detail = $"{skip.Count} already there, skipped";
            if (rec != null) inc.Ev.Detail = $"continued: {Fmt.Size(total - need)} was already here";
            foreach (var f in inc.Files.Values)
            {
                Directory.CreateDirectory(Path.GetDirectoryName(f.Final)!);
                if (f.Size == 0) continue;
                if (rec != null && File.Exists(f.Part))
                {
                    f.Handle = File.OpenHandle(f.Part, FileMode.Open, FileAccess.ReadWrite, FileShare.None);
                    if (RandomAccess.GetLength(f.Handle) != f.Size) RandomAccess.SetLength(f.Handle, f.Size);
                }
                else f.Handle = File.OpenHandle(f.Part, FileMode.Create, FileAccess.ReadWrite, FileShare.None, FileOptions.None, f.Size);
                inc.PendingFiles++;
            }
            foreach (var f in inc.Files.Values) if (f.Size == 0 || f.Remaining <= 0) FinishFile(inc, f);
            Active[xfer] = inc;
            Interlocked.Increment(ref Node.ActiveBulk);
            inc.Ev.Status = "Receiving"; inc.Ev.StartMs = Proto.NowMs(); inc.Ev.Streams = inc.Streams;
            inc.Ev.Route = cc.C.RemoteIp == p.RouteIp ? p.Route : Proto.RouteOf(cc.C.RemoteIp);
            inc.Ev.Paths = inc.Files.Values.OrderBy(f => f.Index).Take(500).Select(f => f.Final).ToList();
            if (count > 1 && j["files"] is JsonArray fa && fa.Count > 0)
            {
                var first = Proto.S(fa[0]!.AsObject(), "path").Replace('\\', '/');
                int slash = first.IndexOf('/');
                if (slash > 0) inc.Ev.Folder = Path.Combine(root, Files.SafeRel(first[..slash], out _));
            }
            RouteSwitch.Busy(p);
            if (rec != null) Ui.Run(() => { foreach (var old in p.Events.OfType<TransferItem>().Where(x => x.Xfer == xfer && !ReferenceEquals(x, inc.Ev)).ToList()) p.Events.Remove(old); });
            bool shown = false;
            shown = Ui.Get(() => p.Events.Contains(inc.Ev));
            if (!shown) p.Add(inc.Ev); else p.ToBottom(inc.Ev);
            Resume.SaveIn(inc);
            cc.Send(Proto.Obj(("t", "accept"), ("xfer", xfer), ("skip", skip), ("have", haveJ)));
            // Watchdog (v0.2.0, ghost transfers): nothing arriving for 10 s says so; for 30 s it checks with the sender,
            // and a transfer the sender no longer has ends as "Stopped" (the resume record stays).
            Node.Bg(() => Watch(p, inc, total - need), "xfer-watchdog");
            Node.Bg(() =>
            {
                int n = 0;
                while (Volatile.Read(ref inc.Finished) == 0)
                {
                    Thread.Sleep(400);
                    if (Volatile.Read(ref inc.Finished) != 0) break;
                    Node.Send(p, Proto.Obj(("t", "progress"), ("xfer", xfer), ("done", Interlocked.Read(ref inc.Ev.Done))));
                    if (++n % 5 == 0) Resume.SaveIn(inc);   // keep the resume record current (every 2 s)
                }
            }, "progress");
        }
        catch (Exception e)
        {
            cc.Send(Proto.Obj(("t", "reject"), ("xfer", xfer), ("reason", "Receiver error: " + e.Message)));
        }
    }

    public static void HandleData(Conn c, JsonObject pre)
    {
        if (!Active.TryGetValue(Proto.S(pre, "xfer"), out var inc)) { c.Dispose(); return; }
        inc.Conns[c] = 0;
        if (Volatile.Read(ref inc.Finished) == 1) { c.Dispose(); return; }
        var buf = new byte[Math.Max(inc.Chunk, 1 << 20)];
        var hdr = new byte[20];
        // The route actually used (a switch can happen after the offer).
        if (c.RemoteIp.Length > 0) inc.Ev.Route = c.RemoteIp == inc.Peer.RouteIp ? inc.Peer.Route : Proto.RouteOf(c.RemoteIp);
        try
        {
            while (true)
            {
                c.In.ReadExactly(hdr);
                uint idx = BinaryPrimitives.ReadUInt32BigEndian(hdr.AsSpan(0));
                long off = BinaryPrimitives.ReadInt64BigEndian(hdr.AsSpan(4));
                int len = BinaryPrimitives.ReadInt32BigEndian(hdr.AsSpan(12));
                uint sum = BinaryPrimitives.ReadUInt32BigEndian(hdr.AsSpan(16));
                if (idx == Proto.EndIndex) break;
                if (idx == Proto.PauseIndex)
                {
                    // The sender paused: this stream ends cleanly; when all have, the transfer is parked.
                    c.Dispose();
                    inc.Ev.SetPaused(true);
                    StreamEnded(inc);
                    return;
                }
                if (len < 0 || len > buf.Length) throw new IOException($"bad chunk length {len}");
                long t0 = System.Diagnostics.Stopwatch.GetTimestamp();
                c.In.ReadExactly(buf, 0, len);
                long t1 = System.Diagnostics.Stopwatch.GetTimestamp();
                if (Crc32.HashToUInt32(buf.AsSpan(0, len)) != sum) throw new IOException("checksum mismatch");
                if (!inc.Files.TryGetValue((int)idx, out var f)) throw new IOException($"unknown file {idx}");
                try { RandomAccess.Write(f.Handle!, buf.AsSpan(0, len), off); }
                catch (ObjectDisposedException) { throw; }
                catch (Exception e) when (e is IOException or UnauthorizedAccessException) { throw new SaveException($"can't save {Path.GetFileName(f.Final)} ({e.Message})"); }
                Interlocked.Add(ref inc.Ev.NetTicks, t1 - t0); Interlocked.Add(ref inc.Ev.DiskTicks, System.Diagnostics.Stopwatch.GetTimestamp() - t1);
                if (Interlocked.CompareExchange(ref inc.GotData, 1, 0) == 0)
                {
                    long now = Proto.NowMs();
                    RouteSwitch.LogChannels(inc.Peer); Pace.Start(inc.Peer, inc.Ev); JoinWait.Done(inc.Peer, "its file is arriving"); Race.TdlsFor(inc.Peer, inc.Ev);
                    if (inc.Ev.StartMs > 0) inc.SetupMs = now - inc.Ev.StartMs;
                    inc.Ev.StartMs = now; inc.Ev.PausedMs = 0; inc.Ev.PauseStart = 0;
                }
                Interlocked.Add(ref inc.Ev.Done, len);
                f.DoneChunks[off / inc.Chunk] = 0;
                if (Interlocked.Add(ref f.Remaining, -len) == 0) FinishFile(inc, f);
            }
            c.Dispose();
            StreamEnded(inc);
        }
        catch (Exception e)
        {
            c.Dispose();
            // A pause can reach us as a closed stream: give the pause message a moment before calling it a failure.
            if (!inc.Ev.Paused) Thread.Sleep(1500);
            if (inc.Ev.Paused && !inc.Ev.Cancelled) StreamEnded(inc);
            else if (e is SaveException || inc.Ev.Cancelled) Fail(inc, e.Message);
            else Hold(inc, e.Message);
        }
    }

    static void FinishFile(Incoming inc, InFile f)
    {
        try
        {
            if (f.Size > 0)
            {
                f.Handle?.Dispose(); f.Handle = null;
                File.Move(f.Part, f.Final, overwrite: false);
                f.Complete = true;
                Interlocked.Decrement(ref inc.PendingFiles);
            }
            else File.WriteAllBytes(f.Final, Array.Empty<byte>());
            if (Files.SetDates(f.Final, f.Mtime, f.Ctime)) Interlocked.Increment(ref inc.DatesOk);
            else Interlocked.Increment(ref inc.DatesFailed);
        }
        catch (Exception e) { Fail(inc, e.Message); }
    }

    static void Complete(Incoming inc)
    {
        if (Interlocked.Exchange(ref inc.Finished, 1) == 1) return;
        Active.TryRemove(inc.Xfer, out _);
        Interlocked.Decrement(ref Node.ActiveBulk);
        bool ok = Volatile.Read(ref inc.PendingFiles) == 0;
        if (!ok) Cleanup(inc);
        Resume.DeleteIn(inc.Xfer, parts: false);
        foreach (var d in inc.Dirs) try { Directory.CreateDirectory(d.path); } catch { }
        foreach (var d in inc.Dirs.OrderByDescending(d => d.path.Count(ch => ch == Path.DirectorySeparatorChar)))
        {
            if (d.mtime <= 0) continue;
            try
            {
                Directory.SetLastWriteTimeUtc(d.path, Files.FromMs(d.mtime));
                Directory.SetCreationTimeUtc(d.path, Files.FromMs(d.ctime > 0 ? d.ctime : d.mtime));
            }
            catch { }
        }
        var ev = inc.Ev;
        ev.SetPaused(false);
        ev.EndMs = Proto.NowMs(); ev.Ok = ok; ev.Finished = true;
        if (ok) Files.Summary(ev, inc.Peer.Name); else Dbg.Log("xfer", $"receiving {ev.Title} from {inc.Peer.Name} ended incomplete");
        if (ok) RouteSwitch.Record(inc.Peer, ev.Route, ev.Total - Interlocked.Read(ref ev.Skipped), ev.ActiveMs, false, ev.DiskSlow);
        History.Touch();
        RouteSwitch.Idle(inc.Peer);
        ev.Status = ok ? "Received" : "Failed: incomplete";
        var parts = new List<string> { $"dates {inc.DatesOk}/{inc.DatesOk + inc.DatesFailed} kept" };
        if (inc.SetupMs >= 3000) parts.Add($"{Fmt.N(inc.SetupMs / 1000.0)} s to set up the link first");
        if (inc.Renamed > 0) parts.Add($"{inc.Renamed} renamed for Windows");
        if (ev.Detail.Length > 0 && !ev.Detail.StartsWith("paused at") && !ev.Detail.StartsWith("you'll be asked")) parts.Add(ev.Detail);
        if (Files.SlowStorage(inc.Peer, ev) is { } slow) parts.Add(slow);
        ev.Detail = string.Join(" · ", parts);
        Node.Send(inc.Peer, Proto.Obj(("t", "done"), ("xfer", inc.Xfer), ("ok", ok), ("files", inc.Files.Count),
            ("bytes", Interlocked.Read(ref ev.Done)), ("ms", ev.EndMs - ev.StartMs), ("active", ev.ActiveMs), ("setup", inc.SetupMs), ("datesOk", inc.DatesOk),
            ("datesFailed", inc.DatesFailed), ("renamed", inc.Renamed), ("error", ok ? null : "incomplete")));
    }

    static void Watch(Peer p, Incoming inc, long baseBytes)
    {
        var ev = inc.Ev;
        long last = Interlocked.Read(ref ev.Done), since = Proto.NowMs(); bool said = false;
        while (Volatile.Read(ref inc.Finished) == 0)
        {
            Thread.Sleep(1000);
            long d = Interlocked.Read(ref ev.Done);
            if (d != last || ev.Paused)
            {
                last = d; since = Proto.NowMs();
                if (said && !ev.Finished && ev.Status.StartsWith("Waiting for")) { ev.Status = "Receiving"; ev.Refresh(); said = false; }
                continue;
            }
            long quiet = Proto.NowMs() - since;
            if (quiet >= 10_000 && !said)
            {
                said = true;
                Dbg.Log("xfer", $"nothing from {p.Name} for {quiet / 1000} s");
                ev.Status = d <= baseBytes ? $"Waiting for {p.Name} to start sending…" : $"Waiting for {p.Name}…"; ev.Refresh();
            }
            if (quiet >= 30_000)
            {
                var t = Node.Expect("alive:" + inc.Xfer);
                bool asked = Node.Send(p, Proto.Obj(("t", "xfer_alive"), ("xfer", inc.Xfer)));
                var a = asked ? Node.Await("alive:" + inc.Xfer, t, 6000) : null;
                if (!asked) Node.Pending.TryRemove("alive:" + inc.Xfer, out _);
                if (a != null && Proto.S(a, "state") == "offering") { Hold(inc, $"{p.Name} is offering it again"); return; }
                if (a != null && Proto.B(a, "alive")) { Dbg.Log("xfer", $"{p.Name} still has it: waiting on"); since = Proto.NowMs(); continue; }
                if (a == null) { Hold(inc, $"{p.Name} didn't answer"); return; }
                Dbg.Log("xfer", $"{p.Name} {(a == null ? "didn't answer" : "no longer has it")}: stopping (the record stays to continue later)");
                Fail(inc, "Stopped: nothing arrived for 30 s", notifyPeer: asked);
                return;
            }
        }
    }

    /// <summary>The sender's transfer failed on its side: end this card now (the half-files and the record stay).</summary>
    public static void Stopped(string xfer, string reason, string who, bool again = false)
    {
        if (!Active.TryGetValue(xfer, out var inc)) return;
        if (again) { Hold(inc, reason.Length > 0 ? reason : "the link broke"); return; }
        Dbg.Log("xfer", $"{who} stopped sending ({reason})");
        Fail(inc, $"Stopped on {who}" + (reason.Length > 0 ? ": " + reason : ""), notifyPeer: false);
    }

    static void Fail(Incoming inc, string msg, bool notifyPeer = true)
    {
        if (Interlocked.Exchange(ref inc.Finished, 1) == 1) return;
        Active.TryRemove(inc.Xfer, out _);
        Interlocked.Decrement(ref Node.ActiveBulk);
        bool cancelled = msg.StartsWith("Cancelled");
        if (cancelled) { Cleanup(inc); Resume.DeleteIn(inc.Xfer, parts: true); }
        else
        {
            // Interrupted, not cancelled: keep the half-files and the record, to continue later.
            foreach (var f in inc.Files.Values) try { f.Handle?.Dispose(); f.Handle = null; } catch { }
            Resume.SaveIn(inc);
            inc.Ev.Detail = $"kept {Fmt.Size(Interlocked.Read(ref inc.Ev.Done))}; you'll be asked to continue";
        }
        inc.Ev.SetPaused(false);
        inc.Ev.Status = cancelled || msg.StartsWith("Stopped") ? msg : "Interrupted: " + msg;
        inc.Ev.Finished = true; inc.Ev.Ok = false; inc.Ev.EndMs = Proto.NowMs();
        History.Touch();
        if (notifyPeer) Node.Send(inc.Peer, Proto.Obj(("t", "done"), ("xfer", inc.Xfer), ("ok", false), ("error", msg)));
        RouteSwitch.Idle(inc.Peer);
    }

    static void Cleanup(Incoming inc)
    {
        foreach (var f in inc.Files.Values)
        {
            try { f.Handle?.Dispose(); } catch { }
            try { if (File.Exists(f.Part)) File.Delete(f.Part); } catch { }
        }
    }

    /// <summary>Cancels a transfer being received. notify: this PC's user cancelled, so tell the sender.</summary>
    public static void Cancel(string xfer, bool notify)
    {
        if (Parked.TryRemove(xfer, out var pk))
        {
            if (notify) Node.Send(pk.p, Proto.Obj(("t", "cancel"), ("xfer", xfer)));
            Resume.DeleteIn(xfer, parts: true);
            var ev = pk.ev;
            ev.SetPaused(false); ev.Cancelled = true;
            ev.Status = notify ? "Cancelled" : "Cancelled by " + pk.p.Name;
            ev.Finished = true; ev.Ok = false; ev.EndMs = Proto.NowMs();
            History.Touch(); return;
        }
        if (!Active.TryGetValue(xfer, out var inc)) return;
        if (notify) Node.Send(inc.Peer, Proto.Obj(("t", "cancel"), ("xfer", xfer)));
        Fail(inc, notify ? "Cancelled" : "Cancelled by " + inc.Peer.Name, notifyPeer: false);
    }
}
