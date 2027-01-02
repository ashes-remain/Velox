using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>A "Continue …?" prompt in the chat (not saved in history).</summary>
public sealed class ResumeItem : EventItem
{
    public ResumeItem(string xfer, string title) { Xfer = xfer; Title = title; }
    public string Xfer { get; }
    public string Title { get; }
    string _text = "";
    public string Text { get => _text; set { _text = value; On(); } }
    public volatile bool Answered;
}

/// <summary>
/// Resuming interrupted transfers (same format as the Android app). The receiver keeps its .velox-part files and a
/// record of the pieces that arrived; the sender keeps a record of what it was sending. When both meet again, both
/// show "Continue …?" and the first answer wins; only the missing pieces are sent. Records older than 3 days go,
/// with their half-files. A cancelled transfer keeps nothing.
/// </summary>
public static class Resume
{
    const long MaxAge = 3L * 86_400_000L;
    static string Dir { get { var d = Path.Combine(Settings.DataDir, "resume"); Directory.CreateDirectory(d); return d; } }
    static string OutFile(string x) => Path.Combine(Dir, $"out_{x}.json");
    static string InFile(string x) => Path.Combine(Dir, $"in_{x}.json");
    static readonly HashSet<string> Offered = new();

    static void Write(string f, JsonObject j) { try { File.WriteAllText(f + ".tmp", j.ToJsonString()); File.Move(f + ".tmp", f, true); } catch { } }
    static JsonObject? Read(string f) { try { return File.Exists(f) ? JsonNode.Parse(File.ReadAllText(f))!.AsObject() : null; } catch { return null; } }

    /// <summary>Half-finished received files: their total size on disk (shown in Settings).</summary>
    public static long HalfBytes()
    {
        long n = 0;
        try
        {
            foreach (var f in Directory.EnumerateFiles(Dir, "in_*.json"))
                if (Read(f)?["files"] is JsonArray a)
                    foreach (var x in a) if (x is JsonObject o && !Proto.B(o, "complete")) { var pf = new FileInfo(Proto.S(o, "final") + ".velox-part"); if (pf.Exists) n += pf.Length; }
        }
        catch { }
        return n;
    }

    /// <summary>Settings → Clean up: removes every half-finished file and record not in use right now.</summary>
    public static long CleanAll()
    {
        long before = HalfBytes();
        try
        {
            foreach (var f in Directory.EnumerateFiles(Dir, "*.json").ToList())
            {
                var name = Path.GetFileNameWithoutExtension(f);
                var x = name[(name.IndexOf('_') + 1)..];
                if (Sender.Busy(x) || Receiver.Busy(x)) continue;
                if (name.StartsWith("in_") && Read(f) is { } j) DeleteParts(j);
                try { File.Delete(f); } catch { }
            }
        }
        catch { }
        return before - HalfBytes();
    }

    static long _lastSweep;
    /// <summary>Daily while running (not only at start): drop what's older than 3 days.</summary>
    public static void SweepDaily() { if (Proto.NowMs() - _lastSweep > 86_400_000L) Load(); }

    public static void Load()
    {
        _lastSweep = Proto.NowMs();
        try
        {
            foreach (var f in Directory.EnumerateFiles(Dir, "*.json"))
            {
                var j = Read(f);
                if (j == null || Proto.NowMs() - Proto.L(j, "at") <= MaxAge) continue;
                if (Path.GetFileName(f).StartsWith("in_")) DeleteParts(j);
                try { File.Delete(f); } catch { }
            }
        }
        catch { }
    }

    // ---------------- sender ----------------
    public static void SaveOut(Peer p, OutgoingJob job, int chunk)
    {
        var items = new JsonArray();
        foreach (var s in job.Items)
            items.Add(Proto.Obj(("path", s.Path), ("size", s.Size), ("mtime", s.Mtime), ("ctime", s.Ctime), ("dir", s.Dir), ("src", s.Full ?? "")));
        Write(OutFile(job.Ev.Xfer), Proto.Obj(("xfer", job.Ev.Xfer), ("peer", p.Id), ("title", job.Title), ("total", job.Ev.Total),
            ("files", job.Ev.Files), ("chunk", chunk), ("at", Proto.NowMs()), ("items", items)));
    }
    public static void DeleteOut(string x) { try { File.Delete(OutFile(x)); } catch { } }

    // ---------------- receiver ----------------
    public static void SaveIn(Incoming inc)
    {
        var files = new JsonArray();
        foreach (var f in inc.Files.Values)
        {
            var done = new JsonArray();
            foreach (var c in f.DoneChunks.Keys) done.Add(c);
            files.Add(Proto.Obj(("i", f.Index), ("final", f.Final), ("size", f.Size), ("mtime", f.Mtime), ("ctime", f.Ctime), ("complete", f.Complete), ("done", done), ("sums", f.Complete || f.Sums.IsEmpty ? null : new JsonObject(f.Sums.Select(x => KeyValuePair.Create("" + x.Key, (JsonNode?)JsonValue.Create(x.Value)))))));
        }
        var dirs = new JsonArray();
        foreach (var d in inc.Dirs) dirs.Add(Proto.Obj(("path", d.path), ("mtime", d.mtime), ("ctime", d.ctime)));
        Write(InFile(inc.Xfer), Proto.Obj(("xfer", inc.Xfer), ("peer", inc.Peer.Id), ("title", inc.Ev.Title), ("total", inc.Ev.Total),
            ("count", inc.Ev.Files), ("chunk", inc.Chunk), ("at", Proto.NowMs()), ("run", Safe.Run), ("files", files), ("dirs", dirs), ("folder", inc.Ev.Folder)));
    }
    public static void PutIn(string x, JsonObject j) => Write(InFile(x), j);
    public static JsonObject? InRecord(string x) => Read(InFile(x));
    public static void DeleteIn(string x, bool parts)
    {
        if (parts && Read(InFile(x)) is { } j) DeleteParts(j);
        try { File.Delete(InFile(x)); } catch { }
    }
    static void DeleteParts(JsonObject j)
    {
        if (j["files"] is not JsonArray a) return;
        foreach (var n in a) if (n is JsonObject o && !Proto.B(o, "complete")) try { File.Delete(Proto.S(o, "final") + ".velox-part"); } catch { }
    }
    public static long HaveBytes(JsonObject j)
    {
        long chunk = Proto.L(j, "chunk", 8 << 20), have = 0;
        if (j["files"] is not JsonArray a) return 0;
        foreach (var n in a)
        {
            if (n is not JsonObject o) continue;
            long size = Proto.L(o, "size");
            if (Proto.B(o, "complete")) { have += size; continue; }
            if (o["done"] is JsonArray d) foreach (var c in d) have += Math.Max(0, Math.Min(chunk, size - c!.GetValue<long>() * chunk));
        }
        return have;
    }

    public static void Discard(string x) { DeleteOut(x); DeleteIn(x, true); }

    /// <summary>Transfers with [peerId] that could still continue (their records).</summary>
    public static List<string> IdsFor(string peerId)
    {
        var ids = new List<string>();
        try
        {
            foreach (var f in Directory.EnumerateFiles(Dir, "*_*.json"))
                if (Read(f) is { } j && Proto.S(j, "peer") == peerId && Proto.S(j, "xfer").Length > 0) ids.Add(Proto.S(j, "xfer"));
        }
        catch { }
        return ids;
    }
    public static bool HasOut(string x) { try { return File.Exists(OutFile(x)); } catch { return false; } }
    public static bool CanContinue(string x) { try { return File.Exists(OutFile(x)) || File.Exists(InFile(x)); } catch { return false; } }

    /// <summary>Resume pressed on an interrupted card: same as answering "Continue" (either side).</summary>
    public static void ContinueNow(Peer p, string x)
    {
        Ui.Run(() => { foreach (var r in p.Events.OfType<ResumeItem>().Where(r => r.Xfer == x).ToList()) { r.Answered = true; p.Events.Remove(r); } });
        var title = Read(OutFile(x)) is { } o ? Proto.S(o, "title") : InRecord(x) is { } i ? Proto.S(i, "title") : "";
        Node.Send(p, Proto.Obj(("t", "resume_answer"), ("xfer", x), ("ok", true)));
        Apply(p, new ResumeItem(x, title), true);
    }

    // ---------------- the prompt ----------------
    public static void OfferAll(Peer p)
    {
        foreach (var f in Directory.EnumerateFiles(Dir, "out_*.json").ToList())
        {
            var j = Read(f);
            if (j == null || Proto.S(j, "peer") != p.Id) continue;
            var x = Proto.S(j, "xfer");
            if (Sender.IsBusy(x)) continue;
            lock (Offered) if (!Offered.Add(x)) continue;
            // The other device may still be holding it and go on by itself: no question that nobody has to answer (v0.2.5).
            Thread.Sleep(2_500);
            if (Sender.IsBusy(x) || !File.Exists(f) || p.Control == null) { if (p.Control == null) lock (Offered) Offered.Remove(x); continue; }
            p.Add(new ResumeItem(x, Proto.S(j, "title")) { Text = $"Continue sending {Proto.S(j, "title")} to {p.Name}?" });
            Node.Send(p, Proto.Obj(("t", "resume_offer"), ("xfer", x), ("title", Proto.S(j, "title")), ("total", Proto.L(j, "total"))));
        }
    }

    static ResumeItem? Find(Peer p, string x)
    {
        ResumeItem? r = null;
        r = Ui.Get(() => p.Events.OfType<ResumeItem>().FirstOrDefault(e => e.Xfer == x));
        return r;
    }

    public static void OnOffer(Peer p, JsonObject j)
    {
        var x = Proto.S(j, "xfer");
        var rec = InRecord(x);
        long have = rec != null ? HaveBytes(rec) : 0, total = Proto.L(j, "total");
        Ui.Run(() =>
        {
            if (p.Events.OfType<ResumeItem>().Any(e => e.Xfer == x)) return;
            p.Add(new ResumeItem(x, Proto.S(j, "title"))
            {
                Text = $"Continue receiving {Proto.S(j, "title")} from {p.Name}? " +
                       (rec != null ? $"({Fmt.Size(have)} of {Fmt.Size(total)} already here)" : "(starts over: nothing was kept)")
            });
        });
        Node.Send(p, Proto.Obj(("t", "resume_info"), ("xfer", x), ("have", have), ("total", total)));
    }

    public static void OnInfo(Peer p, JsonObject j) => Ui.Run(() =>
    {
        var e = p.Events.OfType<ResumeItem>().FirstOrDefault(r => r.Xfer == Proto.S(j, "xfer"));
        if (e != null) e.Text = $"Continue sending {e.Title} to {p.Name}? ({Fmt.Size(Proto.L(j, "have"))} of {Fmt.Size(Proto.L(j, "total"))} already there)";
    });

    public static void Answer(Peer p, ResumeItem e, bool ok)
    {
        if (e.Answered) return;
        e.Answered = true;
        Node.Send(p, Proto.Obj(("t", "resume_answer"), ("xfer", e.Xfer), ("ok", ok)));
        Apply(p, e, ok);
    }

    public static void OnAnswer(Peer p, JsonObject j)
    {
        var e = Find(p, Proto.S(j, "xfer"));
        if (e != null) { if (e.Answered) return; e.Answered = true; }
        Apply(p, e ?? new ResumeItem(Proto.S(j, "xfer"), ""), Proto.B(j, "ok"));
    }

    static void Apply(Peer p, ResumeItem e, bool ok)
    {
        p.Remove(e);
        var outRec = Read(OutFile(e.Xfer));
        if (!ok)
        {
            Discard(e.Xfer);
            p.Add(new InfoItem($"Not continuing {(e.Title.Length > 0 ? e.Title : "the transfer")}; the half-received file was removed"));
            return;
        }
        if (outRec == null) return; // we receive: the sender sends a resume offer now
        if (Sender.ResumeExisting(e.Xfer)) return;
        var items = new List<Src>();
        if (outRec["items"] is JsonArray a)
            foreach (var n in a)
                if (n is JsonObject o)
                    items.Add(new Src(Proto.S(o, "path"), Proto.L(o, "size"), Proto.L(o, "mtime"), Proto.L(o, "ctime"), Proto.B(o, "dir"),
                        Proto.S(o, "src") is { Length: > 0 } src ? src : null));
        Sender.EnqueueResume(p, e.Xfer, Proto.S(outRec, "title"), items, Proto.I(outRec, "chunk", 8 << 20));
    }
}
