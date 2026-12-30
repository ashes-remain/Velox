using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>
/// Both devices agree on every transfer after being apart. On each reconnect, each side lists its transfers with the
/// other that aren't delivered yet (paused, interrupted, waiting, or with a "Continue?" record); the other answers for
/// each: cancelled, done, still going, or unknown. A cancel made while the other device was away wins (its partial
/// file is already deleted), so the card says "Cancelled on RM11" and nothing offers to continue it.
/// </summary>
public static class XferSync
{
    /// <summary>Reconnected: ask the other device about every open transfer (waits up to 4 s for the answer).</summary>
    public static void Run(Peer p)
    {
        var ids = Ui.Get(() => p.Events.OfType<TransferItem>().Where(x => !(x.Finished && x.Ok) && !x.Cancelled && !x.Status.StartsWith("Cancelled") && !x.Status.StartsWith("Can't continue")).Select(x => x.Xfer).ToList());
        ids.AddRange(Resume.IdsFor(p.Id));
        ids = ids.Distinct().ToList();
        if (ids.Count == 0) return;
        var arr = new JsonArray(); foreach (var i in ids) arr.Add(i);
        var t = Node.Expect("xfersync:" + p.Id);
        if (!Node.Send(p, Proto.Obj(("t", "xfer_sync"), ("ids", arr)))) return;
        var r = Node.Await("xfersync:" + p.Id, t, 4000);
        if (r?["states"] is not JsonObject st) return;
        foreach (var (x, v) in st) Apply(p, x, v?.GetValue<string>() ?? "");
    }

    /// <summary>The other device asks: what's the state of these transfers here?</summary>
    public static void OnAsk(Peer p, JsonObject j)
    {
        var st = new JsonObject();
        if (j["ids"] is JsonArray a)
            foreach (var n in a)
            {
                var x = n?.GetValue<string>() ?? "";
                if (x.Length > 0) st[x] = StateOf(p, x);
            }
        Node.Send(p, Proto.Obj(("t", "xfer_state"), ("states", st)));
    }

    static string StateOf(Peer p, string x)
    {
        var ev = Ui.Get(() => p.Events.OfType<TransferItem>().FirstOrDefault(e => e.Xfer == x));
        if (ev != null && (ev.Cancelled || ev.Status.StartsWith("Cancelled"))) return "cancelled";
        if (ev != null && ev.Finished && ev.Ok) return "done";
        if (Resume.CanContinue(x) || (ev != null && !ev.Finished) || Sender.IsBusy(x)) return "live";
        return "unknown";
    }

    static void Apply(Peer p, string x, string state)
    {
        if (state is not ("cancelled" or "unknown" or "done")) return;
        var ev = Ui.Get(() => p.Events.OfType<TransferItem>().FirstOrDefault(e => e.Xfer == x));
        if (state == "done")
        {
            if (ev == null || !ev.Mine || ev.Ok) return;
            Resume.DeleteOut(x);
            ev.SetPaused(false); ev.Finished = true; ev.Ok = true; ev.Status = "Delivered"; ev.Detail = $"{p.Name} has all of it";
            History.Touch();
            return;
        }
        // This PC's own file, still in its hands: it waits for the connection, or it's being offered this very second. That the other one
        // doesn't know it yet is no reason to end it: it's offered, from the start if need be (v0.2.5.6; it was cancelled at 0 %).
        if (state == "unknown" && ev is { Mine: true } && (Sender.IsBusy(x) || ev.Shown == 0)) { Dbg.Log("sync", $"{ev.Title}: not known on {p.Name} yet: it goes on"); return; }
        Dbg.Log("sync", $"{x}: {state} on {p.Name}");
        Receiver.Cancel(x, notify: false);
        Sender.CancelRemote(x, p.Name);
        Resume.Discard(x);
        Ui.Run(() => { foreach (var r in p.Events.OfType<ResumeItem>().Where(r => r.Xfer == x).ToList()) { r.Answered = true; p.Events.Remove(r); } });
        if (ev == null) return;
        ev.Cancelled = true; ev.SetPaused(false);
        ev.Finished = true; ev.Ok = false; if (ev.EndMs == 0) ev.EndMs = Proto.NowMs();
        ev.Status = state == "cancelled" ? $"Cancelled on {p.Name}" : $"Can't continue: {p.Name} no longer has it";
        ev.Detail = "";
        History.Touch();
    }
}
