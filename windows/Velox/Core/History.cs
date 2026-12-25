using System.Collections.Concurrent;
using System.Text.Json.Nodes;
using System.Windows;

namespace Velox.Core;

/// <summary>
/// Keeps each device's chat (messages, notes, transfer records) across restarts and updates.
/// Only records are kept, never copies: a record points at where the files were saved.
/// </summary>
public static class History
{
    const int Max = 600;
    static readonly ConcurrentDictionary<string, byte> Dirty = new();
    static bool _loaded;
    static string Dir => Path.Combine(Settings.DataDir, "history");

    public static void Changed(Peer p) { if (_loaded) Dirty[p.Id] = 0; }

    /// <summary>Clear chat: the saved copy goes too (the chat itself is emptied by the caller).</summary>
    public static void Clear(Peer p) { try { File.Delete(Path.Combine(Dir, p.Id + ".json")); } catch { } }

    public static void Touch()
    {
        if (!_loaded) return;
        foreach (var p in Node.AllPeers()) Dirty[p.Id] = 0;
    }

    /// <summary>Runs on the UI thread at startup.</summary>
    public static void Load()
    {
        try
        {
            Directory.CreateDirectory(Dir);
            foreach (var f in Directory.EnumerateFiles(Dir, "*.json"))
            {
                try
                {
                    var j = JsonNode.Parse(File.ReadAllText(f))!.AsObject();
                    var p = Node.PeerFor(Proto.S(j, "id"));
                    p.Name = Proto.S(j, "name", p.Name);
                    p.Plat = Proto.S(j, "plat", p.Plat);
                    if (j["events"] is JsonArray arr)
                        foreach (var n in arr) if (n is JsonObject o && FromJson(o) is { } e) p.Events.Add(e);
                }
                catch { }
            }
        }
        catch { }
        _loaded = true;
        Node.Bg(() =>
        {
            while (true)
            {
                Thread.Sleep(2000);
                try
                {
                    foreach (var p in Node.AllPeers())
                        if (p.Events.ToArray().Any(e => e is TransferItem { Finished: false })) Dirty[p.Id] = 0;
                    foreach (var id in Dirty.Keys.ToList())
                    {
                        Dirty.TryRemove(id, out _);
                        var p = Node.AllPeers().FirstOrDefault(x => x.Id == id);
                        if (p != null) Save(p);
                    }
                }
                catch { }
            }
        }, "history");
    }

    static void Save(Peer p)
    {
        try
        {
            JsonObject? j = null;
            // The event list belongs to the UI thread: copy it there.
            Application.Current?.Dispatcher.Invoke(() =>
            {
                var arr = new JsonArray();
                foreach (var e in p.Events.Skip(Math.Max(0, p.Events.Count - Max))) if (ToJson(e) is { } o) arr.Add(o);
                j = Proto.Obj(("id", p.Id), ("name", p.Name), ("plat", p.Plat), ("events", arr));
            });
            if (j == null) return;
            Directory.CreateDirectory(Dir);
            var f = Path.Combine(Dir, p.Id + ".json");
            var tmp = f + ".tmp";
            File.WriteAllText(tmp, j.ToJsonString());
            File.Move(tmp, f, overwrite: true);
        }
        catch { }
    }

    static long Ms(DateTime t) => new DateTimeOffset(t).ToUnixTimeMilliseconds();
    static DateTime FromMs(long ms) => DateTimeOffset.FromUnixTimeMilliseconds(ms).LocalDateTime;

    static JsonObject? ToJson(EventItem e) => e switch
    {
        TextItem t => Proto.Obj(("k", "text"), ("mine", t.Mine), ("text", t.Text), ("time", Ms(t.Time)), ("pending", t.Pending), ("id", t.Id)),
        InfoItem i => Proto.Obj(("k", "info"), ("text", i.Text), ("time", Ms(i.Time))),
        ResultItem r => Proto.Obj(("k", "result"), ("title", r.Title), ("lines", new JsonArray(r.Lines.Select(x => (JsonNode?)JsonValue.Create(x)).ToArray())),
            ("log", new JsonArray(r.Log.Select(x => (JsonNode?)JsonValue.Create(x)).ToArray())), ("time", Ms(r.Time)), ("data", r.Data?.DeepClone()), ("other", r.OtherName)),
        TransferItem x => Proto.Obj(("k", "xfer"), ("xfer", x.Xfer), ("mine", x.Mine), ("title", x.Title), ("total", x.Total),
            ("files", x.Files), ("time", Ms(x.Time)), ("done", x.Shown), ("status", x.Status), ("finished", x.Finished),
            ("ok", x.Ok), ("start", x.StartMs), ("activeMs", x.ActiveMs), ("detail", x.Detail), ("streams", x.Streams),
            ("route", x.Route), ("folder", x.Folder), ("skipped", Interlocked.Read(ref x.Skipped)),
            ("names", new JsonArray(x.Names.Select(s => (JsonNode?)JsonValue.Create(s)).ToArray())), ("paths", new JsonArray(x.Paths.Select(s => (JsonNode?)JsonValue.Create(s)).ToArray()))),
        _ => null
    };

    static EventItem? FromJson(JsonObject j)
    {
        var time = FromMs(Proto.L(j, "time"));
        switch (Proto.S(j, "k"))
        {
            case "text": return new TextItem(Proto.B(j, "mine"), Proto.S(j, "text")) { Time = time, Pending = Proto.B(j, "pending"), Id = Proto.S(j, "id").Length > 0 ? Proto.S(j, "id") : Guid.NewGuid().ToString() };
            case "info": return new InfoItem(Proto.S(j, "text")) { Time = time };
            case "result":
                return new ResultItem(Proto.S(j, "title"),
                    j["lines"] is JsonArray la ? la.Select(x => Outcome.OldLine(x?.GetValue<string>() ?? "")).ToList() : new List<string>(),
                    j["log"] is JsonArray lg ? lg.Select(x => x?.GetValue<string>() ?? "").ToList() : new List<string>(), j["data"] is JsonObject rd ? (JsonObject)rd.DeepClone() : null) { Time = time, OtherName = Proto.S(j, "other") };
            case "xfer":
                var x = new TransferItem(Proto.S(j, "xfer"), Proto.B(j, "mine"), Proto.S(j, "title"), Proto.L(j, "total"), Proto.I(j, "files"))
                { Time = time };
                x.Done = x.Confirmed = Proto.L(j, "done");
                x.Ok = Proto.B(j, "ok");
                x.Status = Proto.S(j, "status");
                if (!Proto.B(j, "finished")) { x.Status = "Interrupted"; x.Ok = false; }
                x.Finished = true;
                x.StartMs = Proto.L(j, "start");
                x.EndMs = x.StartMs + Proto.L(j, "activeMs");
                x.Detail = Proto.S(j, "detail"); x.Streams = Proto.I(j, "streams"); x.Route = Proto.S(j, "route");
                x.Folder = Proto.S(j, "folder");
                // Bytes that were already there never count as sent (v0.2.2: an interrupted card showed 141 MB/s).
                x.Skipped = Proto.L(j, "skipped");
                if (j["names"] is JsonArray na) x.Names = na.Select(n => n?.GetValue<string>() ?? "").Where(s => s.Length > 0).ToList();
                if (j["paths"] is JsonArray ps) x.Paths = ps.Select(n => n?.GetValue<string>() ?? "").Where(s => s.Length > 0).ToList();
                return x;
        }
        return null;
    }
}
