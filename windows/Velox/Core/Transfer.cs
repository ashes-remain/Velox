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
        $"{(ev.Mine ? "Sent" : "Received")} {ev.Files} file{(ev.Files == 1 ? "" : "s")} ({Fmt.Size(ev.Total)}) {(ev.Mine ? "to" : "from")} {who} in {Fmt.Dur(ev.ActiveMs)}{(ev.Mbps > 0 ? " · " + Fmt.MB(ev.Mbps) : "")} · {ev.Via}" +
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
    /// <summary>The tries that send right now (v0.2.5): their connections can be closed from outside, never only asked to stop.</summary>
    static readonly ConcurrentDictionary<string, Attempt> Attempts = new();
    /// <summary>
    /// The running file goes over the link that's up now, without a stop (v0.2.5). "" when it does; a reason when that link
    /// didn't carry it (the file goes on as before); null when this can't be done here (then Move).
    /// </summary>
    public static string? Shift(Peer p, TransferItem ev) => Attempts.TryGetValue(ev.Xfer, out var a) && p.Lanes && !a.Over && !ev.Paused && p.RouteIp is { } ip ? a.Add(p.Route, ip) : null;
    /// <summary>What a router's stream may hold while a faster link is being set up.</summary>
    public const int Thin = 512 << 10;
    static readonly ConcurrentDictionary<string, byte> ThinFor = new();
    public static bool IsThin(Peer p) => ThinFor.ContainsKey(p.Id);
    public static void SetThin(Peer p, bool on) { if (on) ThinFor[p.Id] = 0; else ThinFor.TryRemove(p.Id, out _); foreach (var a in Attempts.Values) if (a.For(p)) a.Thin(on); }
    /// <summary>The other device got a whole piece over a new link.</summary>
    public static void OnLane(string xfer, int n) { if (Attempts.TryGetValue(xfer, out var a)) a.Arrived(n); }
    /// <summary>The other device says this try is over there: nothing waits for a dead connection.</summary>
    public static void OnLost(Peer p, JsonObject j)
    {
        if (Attempts.TryGetValue(Proto.S(j, "xfer"), out var a) && a.No == Proto.I(j, "try")) a.Broke($"{p.Name} says: {(Proto.S(j, "why") is { Length: > 0 } w ? w : "the link broke")}");
    }
    public static OutgoingJob? JobOf(string xfer) => Jobs.TryGetValue(xfer, out var j) ? j.job : Parked.TryGetValue(xfer, out var pj) ? pj.job : null;

    /// <summary>Velox moves a running transfer onto the link that's up now: a clean stop, then on from there.</summary>
    public static void Move(Peer p, TransferItem ev, string label, string route)
    {
        // It may be between two links right now (a join cost a device its router): then it goes on over the new one by itself.
        for (long until = Proto.NowMs() + 30_000; !ev.Finished && Proto.NowMs() < until && ev.StartMs == 0 && !ev.ByHand && ev.Route != route;) Thread.Sleep(200);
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
        if (ev.Moving.Length == 0 && ev.Paused != on) Said(ev, on, "on " + p.Name);
        if (on) ev.SetPaused(true); else Unpark(ev);
    }

    /// <summary>Who pressed Pause or Resume, and where, stands in the log (v0.2.5.2): without it a pause looked like a fault.</summary>
    public static void Said(TransferItem ev, bool on, string where)
    {
        if (!on) Interlocked.Exchange(ref ev.ResumedAt, Proto.NowMs());
        var who = Node.AllPeers().FirstOrDefault(x => x.Id == ev.PeerId)?.Name;
        Dbg.Log("xfer", $"{(on ? "paused" : "resumed")} by hand {where}: {ev.Title}{(who == null ? "" : ev.Mine ? " to " + who : " from " + who)} at {Fmt.Size(ev.Shown)}");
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
        if (moving.Length == 0 && ev.Moving.Length == 0 && ev.Paused != on) Said(ev, on, "on this PC");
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
        pj.job.At = Proto.NowMs();      // it stood aside: a new place in the row, not its old one (v0.2.5.5)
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
        // The router gets 5 s at most (v0.2.5: it was 10 s, over and over).
        // None at all when it's known to pass nothing between these two (v0.2.5.3).
        if (!p.Stuck && RouteSwitch.Home(p, "before a new link over Bluetooth", 5_000)) return;
        if (p.Control != null || !p.BtHeard || p.Plat != "android") return;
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
                    finally
                    {
                        // Broken off, or between two links: its place is kept for a moment. Paused by hand, or over: the next one's turn.
                        Turn.Done(p, job.Ev.Xfer, !job.Ev.Finished && !job.Ev.Cancelled && !job.Ev.ByHand ? Desk.Grace : 0);
                        Jobs.TryRemove(job.Ev.Xfer, out _); History.Touch();
                    }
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

    /// <summary>
    /// No connection to [p] (v0.2.5): the watchman for a file that waits. It's reached over whatever there is, at once and
    /// every 10 s, until it stands. False: the file ended meanwhile.
    /// </summary>
    static bool ReachIt(Peer p, TransferItem ev, Action overBt)
    {
        long next = 0, saidAt = 0, t0 = Proto.NowMs(); string said = ""; Thread? going = null;
        void Tell(string card, string log)
        {
            ev.Status = card;
            if (log != said || Proto.NowMs() - saidAt > 30_000) { said = log; saidAt = Proto.NowMs(); Dbg.Log("xfer", $"{ev.Title} waits for {p.Name}: {log}"); }
        }
        while (!Node.AwaitControl(p, 1_000))
        {
            if (ev.Finished) return false;
            if (ev.WantRetry) { ev.WantRetry = false; next = 0; }
            var other = Visit.BusyWith(p); bool home = Lan.All().Any(a => Proto.RouteOf(a.Ip) == "router");
            if (going is { IsAlive: true }) { Tell(home ? "Connecting over Bluetooth…" : "Router gone · connecting over the hotspot…", "connecting over Bluetooth"); continue; }
            if (other != null && !home) Tell($"Waiting: {other.Name} still has a file on its way", $"{other.Name} has a file on its way over the fast link");
            else if (!p.BtHeard) { Tell($"Waiting for {p.Name}", (home ? "it doesn't answer on the router" : "this PC is on no router") + ", and it isn't heard over Bluetooth"); if (Proto.NowMs() - t0 > 6_000 || !home || p.Stuck) Node.Bg(Beacon.EnsureBtOn, "bt-on"); }
            else if (other == null && p.Plat == "android" && Proto.NowMs() >= next && (Proto.NowMs() - t0 > 3_000 || !home || p.Stuck))
            {
                overBt();
                going = new Thread(() => { Dbg.With(p); try { AutoConnect(p); } catch (Exception e) { Dbg.Log("route", "connecting by itself: " + e.Message); } finally { next = Proto.NowMs() + 10_000; } }) { IsBackground = true, Name = "reach" };
                going.Start();
            }
            else Tell($"Waiting for {p.Name}", "trying again every 10 s");
        }
        return !ev.Finished;
    }

    /// <summary>The receiver's final word. A piece may still be on its way to a slow disk there: as long as it says so, it's waited for.</summary>
    static JsonObject? LastWord(Peer p, TransferItem ev, Task<JsonObject> f)
    {
        long had = Interlocked.Read(ref ev.Confirmed), hadAt = Proto.NowMs();
        for (long t0 = Proto.NowMs(); Proto.NowMs() - t0 < 180_000 && !ev.Finished;)
        {
            if (f.Wait(5_000)) return f.IsCompletedSuccessfully ? f.Result : null;
            if (!p.Lanes) continue;
            var k = "alive:" + ev.Xfer + ":s"; var g = Node.Expect(k); var state = "";
            try { if (Node.Send(p, Proto.Obj(("t", "xfer_there"), ("xfer", ev.Xfer))) && g.Task.Wait(5_000)) state = Proto.S(g.Task.Result, "state"); } catch { } finally { Node.Pending.TryRemove(k, out _); }
            // "Saving", but nothing more arrives there: its side of the link is as dead as this one.
            if (Interlocked.Read(ref ev.Confirmed) is var c && c != had) { had = c; hadAt = Proto.NowMs(); }
            if (state != "saving" || Proto.NowMs() - hadAt > 60_000) { Dbg.Log("xfer", $"no final word from {p.Name} ({(state.Length > 0 ? state : "no answer")}): offered again"); return null; }
        }
        return null;
    }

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
        // Which try this is: a late word about an older one can't end it.
        int tryNo = Random.Shared.Next(1, 1_000_000_000); offer["try"] = tryNo;

        JsonObject reply; int silent = 0, waits = 0; bool byBt = false;
        while (true)
        {
            // Not connected: never just waiting (v0.2.5). Every way is tried again and again until one stands.
            if (!Node.AwaitControl(p, 1_500) && !ReachIt(p, ev, () => byBt = true)) return;
            // A new device has to accept this PC first; the file waits, nothing is refused by silence (v0.2.4).
            if (!Trust.AwaitOpen(p, ev.Title, () => !ev.Finished, say: s => ev.Status = s))
            {
                if (ev.Finished) return;
                Fail(ev, $"{p.Name} said not now"); return;
            }
            if (p.Control == null) continue;
            // One thing at a time (v0.2.5.4): both devices, or it queues, and the card says for what.
            var turn = Turn.Take(p, "file", xfer, job.At, ev.Title, () => !ev.Finished && !ev.Cancelled && !ev.Paused, w => { ev.Status = w.Length > 0 ? w : "Queued"; Ui.Run(() => { ev.RaiseAll(); p.RaiseAll(); }); });
            if (turn == "gone") continue;
            if (turn == "no")
            {
                if (ev.Finished || ev.Cancelled) return;
                // Paused while it waited: it's parked like any other, and queues again after Resume.
                job.ResumeChunk = chunk; Parked[xfer] = (p, job); ev.Status = "Paused"; Ui.Run(ev.RaiseAll); return;
            }
            Visit.Only(p);
            if (ev.Status.StartsWith("Waiting") || ev.Status.StartsWith("Connecting")) ev.Status = "Queued";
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
                // Broken off right at the end, and all of it had arrived.
                if (job.Tries > 0)
                {
                    Interlocked.Exchange(ref ev.Done, ev.Total); Interlocked.Exchange(ref ev.Confirmed, ev.Total);
                    ev.EndMs = Proto.NowMs(); if (ev.StartMs == 0) ev.StartMs = ev.EndMs; ev.Ok = true; ev.Finished = true; ev.Whole();
                    ev.Status = "Delivered"; ev.Detail = ""; Dbg.Log("xfer", $"all of {ev.Title} is on {p.Name}");
                    History.Touch(); return;
                }
                Interlocked.Exchange(ref ev.Skipped, ev.Total); Interlocked.Exchange(ref ev.Done, ev.Total); Interlocked.Exchange(ref ev.Confirmed, ev.Total);
                ev.Ok = true; ev.Finished = true; ev.EndMs = Proto.NowMs();
                ev.Status = $"Already on {p.Name}";
                ev.Detail = $"nothing to send ({ev.Files} file{(ev.Files == 1 ? "" : "s")} already there)";
                History.Touch();
                return;
            }
            // The card says why it's waiting (v0.2.0).
            if (t == "wait")
            {
                // Nobody keeps this PC while the other one is busy. An older Velox has no queue: asked again after 5, 10, 20, then every 30 s.
                Turn.Done(p, xfer); bool old = !Turn.Knows(p); var why = Proto.S(reply, "why");
                ev.Status = "Waiting: " + (why.Length > 0 ? why : $"{p.Name} is busy with another transfer") + (old ? " (older Velox there)" : ""); Ui.Run(() => { ev.RaiseAll(); p.RaiseAll(); });
                long gap = !old ? 1_500 : waits switch { 0 => 5_000, 1 => 10_000, 2 => 20_000, _ => 30_000 }; waits++;
                for (long until = Proto.NowMs() + gap; Proto.NowMs() < until && !ev.Finished && !ev.WantRetry;) Thread.Sleep(200);
                ev.WantRetry = false; continue;
            }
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
        job.Tries++;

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
        if (skip.Count > 0 && ev.FirstMs == 0) ev.Detail = $"{skip.Count} already there, skipped";
        if (have.Count > 0 && ev.FirstMs == 0) ev.Detail = $"continued: {Fmt.Size(skipped)} was already there";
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
            ev.Detail = $"the {p.NameOf(p.Route)} link didn't answer; using the router";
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
        ev.Begin();
        if (job.Tries > 1) Dbg.Log("xfer", $"{ev.Title} goes on over {p.NameOf(p.Route)} at {Fmt.Size(ev.Shown)}" + (ev.ResumedAt > 0 ? $" · {(Proto.NowMs() - ev.ResumedAt) / 1000.0:0.0} s after Resume" : ""));
        Interlocked.Exchange(ref ev.ResumedAt, 0);
        // Named after the address the data really goes to (v0.2.4: "Sent · Router" once stood on a file that went over Wi-Fi Direct).
        ev.Route = p.RouteIp != null ? p.Route : Proto.RouteOf(p.Ip);
        // Velox went against the pick, because the file comes first: said once, quietly, on its card.
        // (A picked link that's only being set up now is no refusal: Mover says it if it fails.)
        if (p.ManualRoute == "router" && ev.Route != "router" && ev.MoveNote.Length == 0) Mover.Note(p, ev, $"{Proto.RouteLabel(p.ManualRoute)} didn't answer, so it went over {ev.Via}");
        else if (byBt && ev.Route != "router" && p.ManualRoute == null && ev.MoveNote.Length == 0) Mover.Note(p, ev, $"The router didn't connect the two, so it went over {ev.Via}");
        RouteSwitch.Busy(p);
        RouteSwitch.LogChannels(p);
        Pace.Start(p, ev);
        Race.TdlsFor(p, ev);
        try
        {
            var ip = p.Ip ?? throw new IOException($"No address for {p.Name}");
            var a = new Attempt(p, job, chunk, tryNo, chunks, remaining, doneT.Task);
            Attempts[xfer] = a;
            try { a.Run(new Lane(0, ev.Route, ip, streams)); } finally { Attempts.TryRemove(new KeyValuePair<string, Attempt>(xfer, a)); if (!Attempts.Values.Any(x => x.For(p))) ThinFor.TryRemove(p.Id, out _); }
            if (ev.Cancelled) { Resume.DeleteOut(xfer); return; }
            // Everything sent: the receiver's word that it's there. No word means it's asked for again, never waited out.
            JsonObject? r = null;
            if (doneT.Task.IsCompletedSuccessfully) r = doneT.Task.Result;
            else if (!a.Source && !a.PausedStop && !ev.Paused)
            {
                if (a.Over) { if (doneT.Task.Wait(500)) r = doneT.Task.Result; }        // it may say why it stopped (disk full)
                else { ev.Status = "Finishing…"; r = LastWord(p, ev, doneT.Task); }
            }
            if (ev.Finished) return;
            if (r == null && (a.PausedStop || ev.Paused) && !a.Source)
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
            if (r == null)
            {
                var err = a.Why.Length > 0 ? a.Why : $"no final word from {p.Name}"; bool source = a.Source;
                Pending.Remove("done:" + xfer);
                // The link broke, not the file: it goes on from where it was, over whatever connects the two next (v0.2.3).
                if (ev.Shown - job.BreakAt > (32L << 20)) job.Breaks = 0;
                if (!source && !ev.Cancelled && job.Breaks < 8)
                {
                    job.Breaks++; job.Cuts++; Interlocked.Add(ref ev.Turns, 2); job.BreakAt = ev.Shown;
                    Dbg.Log("xfer", $"the {ev.Via} link broke at {Fmt.Size(ev.Shown)} ({err}): going on by itself ({job.Breaks})");
                    Node.SendAny(p, Proto.Obj(("t", "xfer_stop"), ("xfer", xfer), ("reason", err), ("again", true)));
                    // Broken twice in a row on this link without getting further: it isn't one (v0.2.4). Home, and on from there.
                    if (p.Route != "router" && (job.Breaks >= 2 || !Reachable(p)))
                    {
                        if (p.ActiveRoute != null) RouteSwitch.Deactivate(p); else p.RouteIp = null;
                        Mover.Note(p, ev, $"The {ev.Via} link broke · going on over what's left");
                    }
                    job.ResumeChunk = chunk;
                    Resume.SaveOut(p, job, chunk);
                    ev.StartMs = 0; ev.Status = "Reconnecting…"; ev.Detail = "";
                    Parked[xfer] = (p, job);
                    int wait = job.Breaks <= 1 ? 300 : 1000 * job.Breaks;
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
            ev.EndMs = Proto.NowMs(); ev.Ok = Proto.B(r, "ok");
            // One speed on both devices: the receiver's (data that actually arrived, from its first byte).
            if (ev.Ok && Proto.L(r, "active") > 0) { ev.StartMs = ev.EndMs - Proto.L(r, "active"); ev.PausedMs = 0; ev.PauseStart = 0; }
            if (ev.Ok) { Interlocked.Exchange(ref ev.Confirmed, ev.Total); Resume.DeleteOut(xfer); }
            if (ev.Ok) { RouteSwitch.Record(p, ev.Route, ev.Total - Interlocked.Read(ref ev.Skipped), ev.ActiveMs, true, ev.DiskSlow, ev); ev.Whole(Proto.L(r, "whole")); }
            ev.Finished = true;
            ev.Status = ev.Ok ? "Delivered" : "Failed: " + Proto.S(r, "error");
            if (ev.Ok) Files.Summary(ev, p.Name); else Dbg.Log("xfer", $"sending {ev.Title} to {p.Name} failed: {Proto.S(r, "error")}");
            if (ev.Ok) Mover.Finished(p, ev);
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
            Pending.Remove("done:" + xfer);
            ActiveOut.TryRemove(xfer, out _);
            Interlocked.Decrement(ref Node.ActiveBulk);
            RouteSwitch.Idle(p);
        }
    }

    static class Pending { public static void Remove(string k) => Node.Pending.TryRemove(k, out _); }

    /// <summary>A 2 s check that the phone answers on its current address.</summary>
    public static bool Reachable(Peer p)
    {
        return p.Ip is { } ip && Answers(ip);
    }
    public static bool Answers(string ip)
    {
        try
        {
            using var s = new System.Net.Sockets.Socket(System.Net.Sockets.AddressFamily.InterNetwork, System.Net.Sockets.SocketType.Stream, System.Net.Sockets.ProtocolType.Tcp);
            return Proto.TryConnect(s, ip, 2000, out _);
        }
        catch { return false; }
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
    /// <summary>Their checksums: after a restart they're read back and compared (v0.2.5.8).</summary>
    public readonly ConcurrentDictionary<long, uint> Sums = new();
    public volatile bool Complete;
}

public sealed class Incoming
{
    public Peer Peer = null!; public string Xfer = ""; public int Streams; public int Chunk;
    /// <summary>The sender's number for this try (0: an older Velox), and the links that have brought a whole piece.</summary>
    public int TryNo; public readonly ConcurrentDictionary<int, byte> Lanes = new();
    /// <summary>Every file of the transfer, the finished ones too: what isn't in here is forgotten at the next break (seen 26 Dec).</summary>
    public Dictionary<int, InFile> Files = new();
    public List<(string path, long mtime, long ctime)> Dirs = new();
    public TransferItem Ev = null!;
    public int Renamed, Ended, Finished, DatesOk, DatesFailed, PendingFiles;
    /// <summary>Files that haven't got all their pieces yet, and small ones that have and wait for the others of their group (v0.2.5.8).</summary>
    public int Filling; public readonly List<InFile> Group = new(); public long SyncTicks;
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

    public static void SetPaused(string xfer, bool on, string who = "the other device")
    {
        TransferItem? ev = Active.TryGetValue(xfer, out var inc) ? inc.Ev : Parked.TryGetValue(xfer, out var pk) ? pk.ev : null;
        if (ev == null) return;
        if (ev.Moving.Length == 0 && ev.Paused != on && ev.StartMs > 0) Sender.Said(ev, on, "on " + who);
        ev.SetPaused(on);
        if (!on && Parked.ContainsKey(xfer)) ev.Status = "Continuing…";
    }

    public static void UserPause(Peer p, TransferItem ev, bool on)
    {
        ev.SetPaused(on);
        if (!on && Parked.ContainsKey(ev.Xfer)) ev.Status = p.Control != null ? "Continuing…" : $"Will continue when {p.Name} is back";
    }

    /// <summary>Tries that ended here and that the sender may not know about: it's told at once, or on the next connection (v0.2.5).</summary>
    static readonly ConcurrentDictionary<string, JsonObject> LostAt = new();
    static void TellLost(Peer p, string xfer) { if (LostAt.TryGetValue(xfer, out var j) && Node.Send(p, (JsonObject)j.DeepClone())) LostAt.TryRemove(new KeyValuePair<string, JsonObject>(xfer, j)); }

    /// <summary>Which pieces are here: the sender asks when one of two links died.</summary>
    public static void OnHave(Peer p, string xfer)
    {
        if (!Active.TryGetValue(xfer, out var inc)) { Node.Send(p, Proto.Obj(("t", "xfer_have_a"), ("xfer", xfer), ("gone", true))); return; }
        var whole = new JsonArray(); var have = new JsonObject();
        foreach (var f in inc.Files.Values)
            if (f.Complete || f.Size == 0) whole.Add(f.Index);
            else if (!f.DoneChunks.IsEmpty) { var a = new JsonArray(); foreach (var c in f.DoneChunks.Keys) a.Add(c); have[f.Index.ToString()] = a; }
        Node.Send(p, Proto.Obj(("t", "xfer_have_a"), ("xfer", xfer), ("skip", whole), ("have", have)));
    }
    /// <summary>The sender has sent everything and heard nothing: "saving" while pieces are still being written here.</summary>
    public static string State(string xfer) => !Active.TryGetValue(xfer, out var i) ? "gone" : i.Conns.IsEmpty ? "waiting" : "saving";

    public static void OnReconnect(Peer p)
    {
        foreach (var kv in Parked) if (ReferenceEquals(kv.Value.p, p)) TellLost(p, kv.Key);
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
        Flush(inc);
        foreach (var f in inc.Files.Values) try { f.Handle?.Dispose(); f.Handle = null; } catch { }
        Resume.SaveIn(inc);
        var ev = inc.Ev;
        Dbg.Log("xfer", $"the link with {inc.Peer.Name} {(ev.Moving.Length > 0 ? "changes" : "broke")} at {Fmt.Size(Interlocked.Read(ref ev.Done))} ({why}): waiting for it to go on");
        ev.SetPaused(false); ev.StartMs = 0;
        Parked[inc.Xfer] = (inc.Peer, ev);
        ev.Status = $"Waiting for {inc.Peer.Name}…"; ev.Detail = "";
        LostAt[inc.Xfer] = Proto.Obj(("t", "xfer_lost"), ("xfer", inc.Xfer), ("try", inc.TryNo), ("why", why));
        TellLost(inc.Peer, inc.Xfer);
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
        Interlocked.Decrement(ref Node.ActiveBulk); Flush(inc);
        foreach (var f in inc.Files.Values) try { f.Handle?.Dispose(); f.Handle = null; } catch { }
        Resume.SaveIn(inc);
        var ev = inc.Ev;
        Turn.Gone(inc.Peer, inc.Xfer);
        if (!ev.Paused) ev.SetPaused(true);
        Parked[inc.Xfer] = (inc.Peer, ev);
        ev.Status = "Paused";
        ev.Detail = $"paused at {Fmt.Size(Interlocked.Read(ref ev.Done))}; press Resume to continue (also after a restart)";
        History.Touch();
    }

    /// <summary>
    /// One data stream ended. Everything here: done. Paused: parked when the last one has ended. Otherwise the sender isn't
    /// finished: another link goes on, or it offers what's missing again (v0.2.5; never "incomplete" with the parts thrown away).
    /// </summary>
    static void StreamEnded(Incoming inc)
    {
        int n = Interlocked.Increment(ref inc.Ended);
        if (Volatile.Read(ref inc.Finished) == 1) return;
        if (Volatile.Read(ref inc.PendingFiles) == 0) { Complete(inc); return; }
        bool Quiet() => inc.Conns.IsEmpty && Volatile.Read(ref inc.Finished) == 0;
        if (inc.Ev.Paused && !inc.Ev.Cancelled)
        {
            if (n >= inc.Streams && inc.Conns.IsEmpty) Park(inc);
            else Node.Bg(() => { Thread.Sleep(800); if (Quiet() && inc.Ev.Paused) Park(inc); }, "park");
        }
        else if (inc.Conns.IsEmpty) Node.Bg(() => { Thread.Sleep(3000); if (Quiet() && !inc.Ev.Paused) Hold(inc, "the sender ended before everything was here"); }, "ended-early");
    }

    public static void OnOffer(Peer p, ControlConn cc, JsonObject j)
    {
        var xfer = Proto.S(j, "xfer");
        // Offered again (v0.2.4): the sender has given up on the try this PC still waits for (its "link broke" got lost).
        // What's here is kept, and this offer is the one that counts. Before, both waited for each other for ever.
        bool again = Active.TryGetValue(xfer, out var oldTry);
        if (again) Hold(oldTry!, $"{p.Name} offers it again");
        if (Turn.Offered(p, xfer, Proto.S(j, "title", "a file")) is { } busy) { cc.Send(Proto.Obj(("t", "wait"), ("xfer", xfer), ("why", busy))); return; }
        if (Node.ActiveBulk > 0 || (!Turn.Knows(p) && p.OfferOutstanding && string.CompareOrdinal(Node.MyId, p.Id) < 0))
        {
            Turn.Gone(p, xfer); var why = !Active.IsEmpty ? $"{Node.MyName} is receiving another transfer" : Node.ActiveBulk > 0 ? $"{Node.MyName} is busy with another transfer" : "both sent at once; this one goes next";
            cc.Send(Proto.Obj(("t", "wait"), ("xfer", xfer), ("why", why))); return;
        }
        // Velox was started anew since: what's here is read back first (v0.2.5.8). The sender asks again meanwhile.
        if ((Proto.B(j, "resume") || again) && Safe.Checking(xfer) is { } chk) { Turn.Gone(p, xfer); cc.Send(Proto.Obj(("t", "wait"), ("xfer", xfer), ("why", chk))); return; }
        try
        {
            var root = Files.ReceiveRoot;
            Directory.CreateDirectory(root);
            var inc = new Incoming { Peer = p, Xfer = xfer, Streams = Math.Max(1, Proto.I(j, "streams", 1)), Chunk = Proto.I(j, "chunk", 8 << 20), TryNo = Proto.I(j, "try") };
            var skip = new JsonArray();
            long need = 0, total = 0; int count = 0;
            string? firstName = null;
            var names = ((JsonArray)j["files"]!).Select(n => n!.AsObject()).Where(o => !Proto.B(o, "dir")).Select(o => Proto.S(o, "path").Replace('\\', '/')).ToList();
            // Continuing an interrupted transfer: reuse the kept half-files and say which pieces are here.
            var rec = Proto.B(j, "resume") || again ? Resume.InRecord(xfer) : null;
            if (rec != null && !Proto.B(j, "resume") && Proto.I(rec, "chunk", 0) != Proto.I(j, "chunk", -1)) rec = null;
            var haveJ = new JsonObject();
            // A file as it's offered: already here (same name, size and date), or needed.
            void Fresh(JsonObject o)
            {
                int i = Proto.I(o, "i");
                var rel = Files.SafeRel(Proto.S(o, "path"), out bool changed);
                if (changed) inc.Renamed++;
                long mtime = Proto.L(o, "mtime"), ctime = Proto.L(o, "ctime"), size = Proto.L(o, "size");
                var full = Path.Combine(root, rel);
                total += size; count++;
                firstName ??= Path.GetFileName(full);
                if (File.Exists(full))
                {
                    var fi = new FileInfo(full);
                    if (fi.Length == size && Math.Abs(Files.ToMs(fi.LastWriteTimeUtc) - mtime) <= 2000) { skip.Add(i); inc.Files[i] = new InFile { Index = i, Final = full, Size = size, Mtime = mtime, Ctime = ctime, Complete = true }; return; }
                    full = Files.Unique(full);
                }
                need += size;
                inc.Files[i] = new InFile { Index = i, Final = full, Size = size, Mtime = mtime, Ctime = ctime, Remaining = size };
            }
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
                    if (Proto.B(o, "complete")) { skip.Add(i); inc.Files[i] = new InFile { Index = i, Final = Proto.S(o, "final"), Size = size, Mtime = Proto.L(o, "mtime"), Ctime = Proto.L(o, "ctime"), Complete = true }; continue; }
                    var f = new InFile { Index = i, Final = Proto.S(o, "final"), Size = size, Mtime = Proto.L(o, "mtime"), Ctime = Proto.L(o, "ctime") };
                    if (File.Exists(f.Part) && o["done"] is JsonArray d) foreach (var c in d) f.DoneChunks[Convert.ToInt64(c!.ToString())] = 0;
                    if (o["sums"] is JsonObject sm) foreach (var (k, v) in sm) if (f.DoneChunks.ContainsKey(long.Parse(k))) f.Sums[long.Parse(k)] = v!.GetValue<uint>();
                    long got = f.DoneChunks.Keys.Sum(c => Math.Max(0, Math.Min(ch, size - c * ch)));
                    f.Remaining = size - got; need += size - got;
                    if (!f.DoneChunks.IsEmpty) { var a = new JsonArray(); foreach (var c in f.DoneChunks.Keys) a.Add(c); haveJ[i.ToString()] = a; }
                    inc.Files[i] = f;
                }
                if (rec["dirs"] is JsonArray da) foreach (var n in da) if (n is JsonObject o) inc.Dirs.Add((Proto.S(o, "path"), Proto.L(o, "mtime"), Proto.L(o, "ctime")));
                // Files the record doesn't know (0.2.4 forgot the finished ones at the second break): looked up like new ones.
                foreach (var o in ((JsonArray)j["files"]!).OfType<JsonObject>()) if (!Proto.B(o, "dir") && !inc.Files.ContainsKey(Proto.I(o, "i"))) Fresh(o);
            }
            if (rec == null) foreach (var node in (JsonArray)j["files"]!)
            {
                var o = node!.AsObject();
                if (!Proto.B(o, "dir")) { Fresh(o); continue; }
                var rel = Files.SafeRel(Proto.S(o, "path"), out bool changed);
                if (changed) inc.Renamed++;
                inc.Dirs.Add((Path.Combine(root, rel), Proto.L(o, "mtime"), Proto.L(o, "ctime")));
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
            if (count > 0 && inc.Files.Values.All(x => x.Complete) && inc.Dirs.Count == 0)
            {
                // Everything is already here: nothing to receive.
                Resume.DeleteIn(xfer, parts: false);
                if (Parked.TryRemove(xfer, out var was))
                {
                    var oe = was.ev; oe.SetPaused(false); Interlocked.Exchange(ref oe.Done, total);
                    oe.EndMs = Proto.NowMs(); if (oe.StartMs == 0) oe.StartMs = oe.EndMs; oe.Ok = true; oe.Finished = true; oe.Whole(); oe.Status = "Received"; oe.Detail = "";
                    oe.Paths = inc.Files.Values.OrderBy(x => x.Index).Take(500).Select(x => x.Final).ToList();
                    History.Touch(); Ui.Run(oe.RaiseAll); cc.Send(Proto.Obj(("t", "already"), ("xfer", xfer))); return;
                }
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
            if (reuse != null) { reuse.SetPaused(false); reuse.Status = "Receiving"; Interlocked.Exchange(ref reuse.Confirmed, -1); }
            Interlocked.Exchange(ref inc.Ev.Done, total - need);
            Interlocked.Exchange(ref inc.Ev.Skipped, total - need);
            if (skip.Count > 0 && inc.Ev.FirstMs == 0) inc.Ev.Detail = $"{skip.Count} already there, skipped";
            if (rec != null && inc.Ev.FirstMs == 0) inc.Ev.Detail = $"continued: {Fmt.Size(total - need)} was already here";
            foreach (var f in inc.Files.Values)
            {
                Directory.CreateDirectory(Path.GetDirectoryName(f.Final)!);
                if (f.Size == 0 || f.Complete) continue;
                if (rec != null && File.Exists(f.Part))
                {
                    f.Handle = File.OpenHandle(f.Part, FileMode.Open, FileAccess.ReadWrite, FileShare.None);
                    if (RandomAccess.GetLength(f.Handle) != f.Size) RandomAccess.SetLength(f.Handle, f.Size);
                }
                else f.Handle = File.OpenHandle(f.Part, FileMode.Create, FileAccess.ReadWrite, FileShare.None, FileOptions.None, f.Size);
                inc.PendingFiles++;
            }
            inc.Filling = inc.PendingFiles;
            LostAt.TryRemove(xfer, out _);
            foreach (var f in inc.Files.Values) if (!f.Complete && (f.Size == 0 || f.Remaining <= 0)) FinishFile(inc, f);
            Active[xfer] = inc;
            Interlocked.Increment(ref Node.ActiveBulk);
            inc.Ev.Status = "Receiving"; inc.Ev.Begin(); inc.Ev.Streams = inc.Streams;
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
        // Everything was here already, or it was refused: nothing runs, so it holds nobody up (v0.2.5.5). It blocked the next one for 30 s.
        finally { if (!Active.ContainsKey(xfer)) Turn.Gone(p, xfer); }
    }

    /// <summary>Transfers that were complete a moment ago: a stream that comes late is read to its end, not cut off.</summary>
    static readonly ConcurrentDictionary<string, long> DoneLately = new();
    sealed class BadPiece : Exception { public BadPiece(string m) : base(m) { } }

    public static void HandleData(Conn c, JsonObject pre)
    {
        var xfer = Proto.S(pre, "xfer");
        if (!Active.TryGetValue(xfer, out var inc))
        {
            if (DoneLately.TryGetValue(xfer, out var at) && Proto.NowMs() - at < 60_000) try { c.Sock.ReceiveTimeout = 10_000; var sink = new byte[1 << 16]; while (c.In.Read(sink, 0, sink.Length) > 0) { } } catch { }
            c.Dispose(); return;
        }
        // A stream of an older try: its pieces come again with the new one.
        int tr = Proto.I(pre, "try"); if (tr > 0 && inc.TryNo > 0 && tr != inc.TryNo) { c.Dispose(); return; }
        int lane = Proto.I(pre, "lane");
        // The route actually used (a switch can happen after the offer).
        var route = c.RemoteIp.Length == 0 ? "" : c.RemoteIp == inc.Peer.RouteIp ? inc.Peer.Route : Proto.RouteOf(c.RemoteIp);
        if (lane == 0 && route.Length > 0) inc.Ev.Route = route;
        inc.Conns[c] = 0;
        if (Volatile.Read(ref inc.Finished) == 1) { c.Dispose(); return; }
        var buf = new byte[Math.Max(inc.Chunk, 1 << 20)];
        var hdr = new byte[20];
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
                    c.Dispose(); inc.Conns.TryRemove(c, out _);
                    inc.Ev.SetPaused(true);
                    StreamEnded(inc);
                    return;
                }
                if (len < 0 || len > buf.Length) throw new BadPiece($"a piece with a wrong length ({len})");
                long t0 = System.Diagnostics.Stopwatch.GetTimestamp();
                Pieces.Body(c, buf, len, null);
                long t1 = System.Diagnostics.Stopwatch.GetTimestamp();
                if (Crc32.HashToUInt32(buf.AsSpan(0, len)) != sum) throw new BadPiece("a piece arrived damaged (checksum)");
                if (Volatile.Read(ref inc.Finished) == 1) { if (DoneLately.ContainsKey(xfer)) continue; throw new IOException("this try is over"); }
                if (!inc.Files.TryGetValue((int)idx, out var f)) throw new BadPiece($"{inc.Peer.Name} sent file number {idx}, and this PC doesn't know it");
                long piece = off / inc.Chunk;
                // The same piece over both links: once is enough.
                if (!f.Complete && !f.DoneChunks.ContainsKey(piece))
                    try { RandomAccess.Write(f.Handle ?? throw new ObjectDisposedException("file"), buf.AsSpan(0, len), off); }
                    catch (ObjectDisposedException) { if (!f.Complete && !f.DoneChunks.ContainsKey(piece)) throw new IOException("this try is over"); }
                    catch (Exception e) when (e is IOException or UnauthorizedAccessException) { throw new SaveException($"can't save {Path.GetFileName(f.Final)} ({e.Message})"); }
                Interlocked.Add(ref inc.Ev.NetTicks, t1 - t0); Interlocked.Add(ref inc.Ev.DiskTicks, System.Diagnostics.Stopwatch.GetTimestamp() - t1);
                if (Interlocked.CompareExchange(ref inc.GotData, 1, 0) == 0)
                {
                    long now = Proto.NowMs() - (long)System.Diagnostics.Stopwatch.GetElapsedTime(t0).TotalMilliseconds;      // when its first byte came, not when the whole piece was here (v0.2.5.6)
                    RouteSwitch.LogChannels(inc.Peer); Pace.Start(inc.Peer, inc.Ev); JoinWait.Done(inc.Peer, "its file is arriving"); Race.TdlsFor(inc.Peer, inc.Ev);
                    if (inc.Ev.StartMs > 0) inc.SetupMs = now - inc.Ev.StartMs;
                    inc.Ev.FirstByte(now);
                }
                // The first whole piece over a new link: the sender may let go of the old one now.
                if (lane > 0 && inc.Lanes.TryAdd(lane, 0))
                {
                    if (Node.Send(inc.Peer, Proto.Obj(("t", "xfer_lane"), ("xfer", xfer), ("lane", lane))))
                    {
                        if (route.Length > 0) { Interlocked.Exchange(ref inc.Ev.SettleAt, Proto.NowMs() + Pace.SettleMs); inc.Ev.Route = route; }
                        Dbg.Log("xfer", $"{inc.Ev.Title} arrives over {inc.Ev.Via} now, without a stop"); Ui.Run(inc.Ev.RaiseAll);
                    }
                    else inc.Lanes.TryRemove(lane, out _);
                }
                f.Sums[piece] = sum;
                if (f.DoneChunks.TryAdd(piece, 0))
                {
                    Interlocked.Add(ref inc.Ev.Done, len);
                    if (Interlocked.Add(ref f.Remaining, -len) == 0) { FinishFile(inc, f); if (Volatile.Read(ref inc.PendingFiles) == 0) Complete(inc); }
                }
            }
            c.Dispose(); inc.Conns.TryRemove(c, out _);
            StreamEnded(inc);
        }
        catch (Exception e)
        {
            c.Dispose(); inc.Conns.TryRemove(c, out _);
            if (Volatile.Read(ref inc.Finished) == 1) return;
            if (e is BadPiece) { Dbg.Log("xfer", $"{inc.Ev.Title}: {e.Message}"); Hold(inc, e.Message); return; }
            // A pause can reach us as a closed stream: give the pause message a moment before calling it a failure. The other
            // streams of a dead link end in the same moment; another link goes on (v0.2.5).
            if (!inc.Ev.Paused) Thread.Sleep(1500);
            if (Volatile.Read(ref inc.Finished) == 1) return;
            if (inc.Ev.Paused && !inc.Ev.Cancelled) StreamEnded(inc);
            else if (e is SaveException || inc.Ev.Cancelled) Fail(inc, e.Message);
            else if (inc.Conns.IsEmpty) Hold(inc, e.Message);
        }
    }

    /// <summary>All its pieces are here: a big one goes out to the disk at once, small ones together, and the last one takes the rest along (v0.2.5.8).</summary>
    static void FinishFile(Incoming inc, InFile f)
    {
        if (f.Size <= 0) { try { File.WriteAllBytes(f.Final, Array.Empty<byte>()); f.Complete = true; Named(inc, f); } catch (Exception e) { Fail(inc, e.Message); } return; }
        bool last = Interlocked.Decrement(ref inc.Filling) <= 0; List<InFile>? go = null;
        lock (inc.Group) { inc.Group.Add(f); if (last || f.Size >= Safe.Small || inc.Group.Count >= Safe.Group) { go = inc.Group.ToList(); inc.Group.Clear(); } }
        if (go != null) SaveAll(inc, go);
    }
    /// <summary>What's still waiting for its group, before this try ends.</summary>
    static void Flush(Incoming inc) { List<InFile> go; lock (inc.Group) { go = inc.Group.ToList(); inc.Group.Clear(); } if (go.Count > 0) SaveAll(inc, go); }
    static void SaveAll(Incoming inc, List<InFile> l)
    {
        long t0 = System.Diagnostics.Stopwatch.GetTimestamp();
        try
        {
            var s = inc.Ev.Status; if (s == "Receiving" && l.Any(f => f.Size >= 256L << 20)) inc.Ev.Status = "Saving…";
            // Many at once: the disk takes them in one go, one after the other each would wait for the last.
            Parallel.ForEach(l, new ParallelOptions { MaxDegreeOfParallelism = 16 }, f => { f.Handle ??= File.OpenHandle(f.Part, FileMode.Open, FileAccess.ReadWrite, FileShare.None); RandomAccess.FlushToDisk(f.Handle); f.Handle.Dispose(); f.Handle = null; Safe.Rename(f.Part, f.Final); });
            if (inc.Ev.Status == "Saving…") inc.Ev.Status = s;
            Interlocked.Add(ref inc.SyncTicks, System.Diagnostics.Stopwatch.GetTimestamp() - t0);
            foreach (var f in l) { f.Complete = true; Named(inc, f); }
        }
        catch (Exception e) { Fail(inc, e.Message); }
    }
    static void Named(Incoming inc, InFile f)
    {
        try
        {
            if (Files.SetDates(f.Final, f.Mtime, f.Ctime)) Interlocked.Increment(ref inc.DatesOk);
            else Interlocked.Increment(ref inc.DatesFailed);
            if (f.Size > 0) Interlocked.Decrement(ref inc.PendingFiles);      // last: at zero, everything about every file is done
        }
        catch (Exception e) { Fail(inc, e.Message); }
    }

    static void Complete(Incoming inc)
    {
        if (Volatile.Read(ref inc.Finished) == 1) return;
        DoneLately[inc.Xfer] = Proto.NowMs(); if (DoneLately.Count > 50) foreach (var k in DoneLately) if (Proto.NowMs() - k.Value > 60_000) DoneLately.TryRemove(k);
        if (Interlocked.Exchange(ref inc.Finished, 1) == 1) return;
        Active.TryRemove(inc.Xfer, out _);
        Interlocked.Decrement(ref Node.ActiveBulk);
        Turn.Gone(inc.Peer, inc.Xfer);
        bool ok = Volatile.Read(ref inc.PendingFiles) == 0;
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
        long active = ev.ActiveMs, span = ev.EndMs - ev.StartMs;
        if (ok) { RouteSwitch.Record(inc.Peer, ev.Route, ev.Total - Interlocked.Read(ref ev.Skipped), active, false, ev.DiskSlow, ev); ev.Whole(); }
        if (ok && inc.SyncTicks > System.Diagnostics.Stopwatch.Frequency / 5) Dbg.Log("xfer", $"{ev.Title}: {inc.SyncTicks / (double)System.Diagnostics.Stopwatch.Frequency:0.0} s to get it onto the disk for good (all streams together)");
        if (ok) Files.Summary(ev, inc.Peer.Name); else Dbg.Log("xfer", $"receiving {ev.Title} from {inc.Peer.Name} ended incomplete");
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
            ("bytes", Interlocked.Read(ref ev.Done)), ("ms", span), ("active", active), ("whole", ev.ActiveMs), ("setup", inc.SetupMs), ("datesOk", inc.DatesOk),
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
            // Paused, and the streams don't end by themselves (the sender is gone): they're closed, everything is kept.
            if (ev.Paused && ev.PauseStart > 0 && Proto.NowMs() - ev.PauseStart > 12_000) foreach (var c in inc.Conns.Keys) c.Dispose();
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
            // Every connection is gone and no new one came: nothing to wait for here.
            if (quiet >= 6_000 && inc.Conns.IsEmpty && Volatile.Read(ref inc.GotData) == 1) { Hold(inc, "the link broke"); return; }
            if (quiet >= 15_000)
            {
                var t = Node.Expect("alive:" + inc.Xfer);
                bool asked = Node.Send(p, Proto.Obj(("t", "xfer_alive"), ("xfer", inc.Xfer)));
                var a = asked ? Node.Await("alive:" + inc.Xfer, t, 6000) : null;
                if (!asked) Node.Pending.TryRemove("alive:" + inc.Xfer, out _);
                if (a != null && Proto.S(a, "state") == "offering") { Hold(inc, $"{p.Name} is offering it again"); return; }
                if (a != null && Proto.B(a, "alive") && Proto.S(a, "state") == "waiting" && inc.TryNo > 0 && Volatile.Read(ref inc.GotData) == 1) { Hold(inc, $"{p.Name} isn't sending any more"); return; }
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
        Turn.Gone(inc.Peer, inc.Xfer);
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
