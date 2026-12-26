using System.Collections.Concurrent;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>This PC's own key (v0.2.4): made once, locked by Windows for this user. It proves "it's really me".</summary>
public static class Keys
{
    static readonly Lazy<ECDsa> Key = new(Make);
    static readonly Lazy<byte[]> PubV = new(() => Crypto.Raw(Key.Value.ExportParameters(false)));
    public static byte[] Pub => PubV.Value;

    static ECDsa Make()
    {
        var k = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        try
        {
            var s = Settings.Get("id_key");
            if (s.Length > 0) { k.ImportPkcs8PrivateKey(ProtectedData.Unprotect(Crypto.Un64(s), null, DataProtectionScope.CurrentUser), out _); return k; }
        }
        catch (Exception e) { Dbg.Log("keys", $"the old key can't be read ({e.Message}): a new one"); k.Dispose(); k = ECDsa.Create(ECCurve.NamedCurves.nistP256); }
        Settings.Set("id_key", Crypto.B64(ProtectedData.Protect(k.ExportPkcs8PrivateKey(), null, DataProtectionScope.CurrentUser)));
        return k;
    }
    public static byte[] Sign(byte[] d) { lock (Key) return Crypto.Sign(Key.Value, d); }
    /// <summary>Short enough for a QR code.</summary>
    public static string Short(byte[] p) => Convert.ToHexString(Crypto.Sha(p), 0, 8).ToLowerInvariant();
}

/// <summary>One side of a meeting: this PC's key, a throwaway one, and a random number.</summary>
public sealed class Meeting
{
    public readonly Crypto.Eph Eph = new();
    public readonly Crypto.Side Side;
    public Meeting() => Side = new Crypto.Side(Keys.Pub, Eph.Pub, Crypto.Random(16));
}

/// <summary>
/// A new device asks first, once (v0.2.4). Until it's accepted, only name, icon and "nearby" are exchanged; after that it
/// may do everything, on every route, without another question. The one who starts something accepts by doing so. The key
/// is remembered with the device: somebody who copies a name or an ID is a stranger.
/// </summary>
public static class Trust
{
    const long Old = 30 * 86_400_000L;
    /// <summary>What a device that isn't accepted may still say.</summary>
    public static readonly HashSet<string> Free = new() { "ka", "ping", "pong", "name", "gate", "knock", "qr", "forgot", "forgot_a" };
    /// <summary>An older Velox doesn't knock: these mean it wants something.</summary>
    static readonly HashSet<string> AskOn = new() { "offer", "msg", "race_start", "route_want", "route_set", "log_req", "resume_offer", "pchs_join", "pchs_host", "apk_req" };

    static JsonObject Rec(string id) { try { return JsonNode.Parse(Settings.Get("tr_" + id, "{}")) as JsonObject ?? new(); } catch { return new(); } }
    static void Save(string id, string s, string pub) => Settings.Set("tr_" + id, Proto.Obj(("s", s), ("pub", pub), ("at", Proto.NowMs())).ToJsonString());
    public static bool Accepted(Peer p) => Proto.S(Rec(p.Id), "s") == "yes";
    public static bool Blocked(Peer p) => Proto.S(Rec(p.Id), "s") == "blocked";
    /// <summary>What the device's row and its chat say about it: "" when it's accepted here (v0.2.5.1).</summary>
    public static string State(Peer p) => IdsOf(p).Any(id => Proto.S(Rec(id), "s") is "yes" or "blocked") ? "" : "Not accepted yet";
    /// <summary>There's something to forget: a second "Forget" on the same device did nothing (seen 26 Dec).</summary>
    public static bool Something(Peer p) => State(p).Length == 0 || p.Events.Count > 0;
    /// <summary>The real IDs behind [p]: a device heard over Bluetooth only shows the first characters of its own.</summary>
    static List<string> IdsOf(Peer p) => !p.Id.StartsWith("bt-") ? new() { p.Id }
        : Settings.Keys("tr_").Where(k => k != "tr_ready" && k[3..].Replace("-", "").StartsWith(p.Id[3..])).Select(k => k[3..]).ToList();
    /// <summary>A speed test's data goes to accepted devices only (v0.2.5.1). [from]: who asks; an older Velox doesn't say.</summary>
    public static bool MayTest(string from)
    {
        bool ok = from.Length > 0 ? Proto.S(Rec(from), "s") == "yes" : Node.AllPeers().Any(p => Accepted(p) && (p.Version.Length == 0 || Logs.NewerThan("0.2.5.1", p.Version)));
        if (!ok) Dbg.Log("trust", "a speed test from a device that isn't accepted: refused");
        return ok;
    }

    /// <summary>Things this PC's user started lately: their devices aren't asked about here.</summary>
    static readonly ConcurrentDictionary<string, long> Started = new(), NotNow = new();

    /// <summary>At the update: whoever has a chat with something in it is known already. No row of questions on day one.</summary>
    public static void AtStart()
    {
        Node.Bg(() => { Thread.Sleep(8_000); Dbg.Log("keys", $"AES-GCM: {Crypto.Speed():0} MB/s on one core"); }, "aes");
        if (Settings.Get("tr_ready").Length > 0) return;
        int n = 0;
        foreach (var p in Node.AllPeers())
            if (!p.Id.StartsWith("bt-") && Settings.Get("tr_" + p.Id).Length == 0 && Ui.Get(() => p.Events.Any(e => e is TransferItem or TextItem or ResultItem), false)) { Save(p.Id, "yes", ""); n++; }
        Settings.Set("tr_ready", "1");
        Dbg.Log("trust", $"{n} known device{(n == 1 ? "" : "s")} accepted at the update");
    }

    /// <summary>The key belongs to the device that was accepted under this ID (or nobody was yet).</summary>
    public static bool Same(string id, byte[] pub) => Proto.S(Rec(id), "pub") is { } k && (k.Length == 0 || k == Crypto.B64(pub));

    /// <summary>Who's calling? Sets what the connection may do.</summary>
    public static void Judge(ControlConn cc, Peer p)
    {
        var r = Rec(p.Id); var s = Proto.S(r, "s"); var known = Proto.S(r, "pub"); var pub = cc.TheirPub == null ? "" : Crypto.B64(cc.TheirPub);
        if (s == "blocked") { cc.Close(); return; }
        if (s != "yes") { if (Started.ContainsKey(p.Id)) Allow(cc, p); return; }
        if (known.Length > 0 && known != pub) { cc.Fake = true; Dbg.Log("trust", $"{p.Name} came with another key than the one accepted"); return; }
        long ago = Proto.NowMs() - Proto.L(r, "at");
        if (ago > Old && Proto.NowMs() - Started.GetValueOrDefault(p.Id) > 600_000) { cc.OldDays = (int)(ago / 86_400_000L); return; }
        Save(p.Id, "yes", pub); cc.Trusted = true;
    }

    static void Allow(ControlConn cc, Peer p)
    {
        Save(p.Id, "yes", cc.TheirPub == null ? "" : Crypto.B64(cc.TheirPub)); cc.Fake = false; cc.Trusted = true;
        if (cc.Legacy) cc.Gate = "open";
        cc.Send(Open(cc)); Node.Opened(cc, p); Node.Publish();
    }
    // ---- "this PC forgot you" (v0.2.5.1): both sides know the same, or one of them never asks again ----
    /// <summary>It was forgotten here and doesn't know yet.</summary>
    public static bool Owes(string id) => Settings.Get("fgt_" + id).Length > 0;
    public static void Paid(string id) { if (Owes(id)) Settings.RemoveWhere(k => k == "fgt_" + id); }
    /// <summary>On a new connection, before anything else is said. An older Velox wouldn't understand it.</summary>
    public static void Settle(ControlConn cc, Peer p)
    {
        if (!Owes(p.Id) || cc.Fake || cc.Once || cc.TheyOnce) return;
        if (cc.Legacy || Logs.NewerThan("0.2.5.1", cc.Hi == null ? "" : Proto.S(cc.Hi, "ver"))) { Paid(p.Id); return; }
        cc.Owing = true; cc.Send(Proto.Obj(("t", "forgot")));
    }
    /// <summary>[p] forgot this PC: it isn't accepted here any more either, and this PC knocks the next time. The chat stays.</summary>
    public static void OnForgot(ControlConn cc, Peer p)
    {
        bool was = cc.Trusted && !cc.Fake;
        if (was) { cc.Trusted = false; cc.DownAgain(); cc.Gate = ""; cc.Knocked = false; Dropped(p.Id); }
        cc.Send(Proto.Obj(("t", "forgot_a")));
        if (!was) return;
        Close(p); p.Add(new InfoItem($"{p.Name} forgot this PC. One of you has to accept the other again", true)); Node.Publish();
    }
    public static void Dropped(string id)
    {
        if (Proto.S(Rec(id), "s") == "blocked") return;
        Settings.RemoveWhere(k => k == "tr_" + id); Started.TryRemove(id, out _);
        Dbg.Log("trust", $"{Node.PeerFor(id).Name} forgot this PC: it isn't accepted here any more either");
    }
    public static void OnForgotAnswer(ControlConn cc, Peer p) { cc.Owing = false; cc.Gate = ""; cc.Knocked = false; Paid(p.Id); Dbg.Log("trust", $"{p.Name} knows it was forgotten"); }

    /// <summary>"You're accepted", with what only accepted devices are told about this PC.</summary>
    public static JsonObject Open(ControlConn cc) { var j = Proto.Obj(("t", "gate"), ("s", "open")); if (!cc.Legacy) j["about"] = Node.About(); return j; }

    /// <summary>The user starts something with [p]: that's accepting it.</summary>
    public static void Start(Peer p)
    {
        if (Blocked(p)) return;
        Started[p.Id] = Proto.NowMs();
        var cc = p.Control;
        if (cc == null || p.Id.StartsWith("bt-")) { if (!Accepted(p) && !p.Id.StartsWith("bt-")) Save(p.Id, "yes", ""); return; }
        if (!cc.Trusted && !cc.Fake) Allow(cc, p);
    }

    /// <summary>[p] has accepted this PC (or there's no connection to tell).</summary>
    public static bool IsOpen(Peer p) => p.Control is not { } c || c.Trusted && c.Gate == "open";

    /// <summary>
    /// Before anything is asked of [p]: it has to have accepted this PC. Waits as long as [alive]; [say] gets the line to
    /// show. True: go ahead (also when there's no connection at all: that's for the caller).
    /// </summary>
    public static bool AwaitOpen(Peer p, string what, Func<bool>? alive = null, long ms = long.MaxValue, Action<string>? say = null)
    {
        if (Blocked(p)) { say?.Invoke($"You blocked {p.Name}"); return false; }
        Start(p);
        long until = ms == long.MaxValue ? ms : Proto.NowMs() + ms;
        bool asked = false;
        while ((alive == null || alive()) && Proto.NowMs() < until)
        {
            if (p.Control is not { } cc) return true;
            if (cc.Fake)
            {
                // Somebody with another key: first this PC's own user has to say yes.
                if (!asked) { asked = true; Ask(p, cc); }
                if (Current == null && NotNow.ContainsKey(p.Id)) return false;
                say?.Invoke($"{p.Name} looks different: see the question"); Thread.Sleep(400); continue;
            }
            if (cc.Gate == "open") return true;
            if (cc.Gate == "no") { cc.Gate = ""; cc.Knocked = false; return false; }
            if (!cc.Knocked) { cc.Knocked = true; Dbg.Log("trust", $"knocking at {p.Name}: {what}"); cc.Send(Proto.Obj(("t", "knock"), ("what", what))); }
            if (cc.Gate == "asked") say?.Invoke($"Waiting for {p.Name} to accept{(cc.Met != null ? $" · code {cc.Met.Code}" : "")}");
            Thread.Sleep(250);
        }
        return false;
    }

    // ---------------- the question ----------------
    /// <summary>[Kind]: new · old (after 30 days) · fake (another key). [Answer]: "yes", "no" or "block".</summary>
    public sealed record Question(Peer P, string Name, string Kind, int Days, string Code, Action<string> Answer)
    {
        public string Id { get; } = Guid.NewGuid().ToString("N")[..8];
        public string Title => Kind switch { "old" => $"{Name} is back after {Days} days", "fake" => $"Is this really {Name}?", _ => $"{Name} wants to connect" };
        public string Text => Kind switch
        {
            "old" => "Still okay?",
            "fake" => $"It looks like {Name}, but it isn't the one you accepted (its key is different). That's normal if Velox was installed again there." + CodeText,
            _ => "Once accepted, it can send you files and messages without asking again." + CodeText
        };
        string CodeText => Code.Length == 0 ? "" : " The same code on both screens?";
        public string Yes => Kind == "old" ? "Yes" : "Accept";
    }
    public static volatile Question? Current;
    static readonly Queue<Question> Waiting = new();
    static readonly object L = new();
    /// <summary>A question is there, or it's gone (null).</summary>
    public static event Action<Question?>? Asked;

    static void Show(Question q)
    {
        lock (L)
        {
            if (ReferenceEquals(Current?.P, q.P) || Waiting.Any(x => ReferenceEquals(x.P, q.P))) return;
            if (Current != null) { Waiting.Enqueue(q); return; }
            Current = q;
        }
        Dbg.Log("trust", "asked: " + q.Title);
        Asked?.Invoke(q);
    }
    public static void Tap(Question q, string a)
    {
        lock (L) { if (!ReferenceEquals(Current, q)) return; Current = null; }
        Asked?.Invoke(null);
        Dbg.Log("trust", $"{q.Title}: {a}");
        Node.Bg(() =>
        {
            if (a == "no") NotNow[q.P.Id] = Proto.NowMs(); else NotNow.TryRemove(q.P.Id, out _);
            try { q.Answer(a); } catch (Exception e) { Dbg.Log("trust", e.Message); }
            Question? next = null; lock (L) if (Current == null && Waiting.Count > 0) next = Waiting.Dequeue();
            if (next != null) Show(next);
        }, "trust");
    }

    static void Ask(Peer p, ControlConn cc)
    {
        var kind = cc.Fake ? "fake" : cc.OldDays > 0 ? "old" : "new";
        Show(new Question(p, p.Name, kind, cc.OldDays, kind == "old" ? "" : cc.Met?.Code ?? "", a =>
        {
            if (a == "yes") { Allow(cc, p); if (p.Control is { Trusted: false } c && !ReferenceEquals(c, cc)) Allow(c, p); }
            else if (a == "block") Block(p);
            else cc.Send(Proto.Obj(("t", "gate"), ("s", "no")));
        }));
        cc.Send(Proto.Obj(("t", "gate"), ("s", "asked")));
    }

    public static void OnKnock(ControlConn cc, Peer p, JsonObject j)
    {
        if (cc.Trusted) { cc.Send(Open(cc)); return; }
        Dbg.Log("trust", $"{p.Name} knocks: {Proto.S(j, "what")}");
        if (Proto.NowMs() - NotNow.GetValueOrDefault(p.Id) < 600_000) { cc.Send(Proto.Obj(("t", "gate"), ("s", "no"))); return; }
        Ask(p, cc);
    }
    public static void OnGate(ControlConn cc, Peer p, JsonObject j)
    {
        if (cc.Owing) return;        // said before it heard that it was forgotten
        cc.Gate = Proto.S(j, "s"); if (j["about"] is JsonObject a) cc.About = (JsonObject)a.DeepClone();
        Node.Opened(cc, p);
    }
    /// <summary>Something from a device that isn't accepted.</summary>
    public static void Refused(ControlConn cc, Peer p, string t)
    {
        if (cc.Legacy && AskOn.Contains(t) && Proto.NowMs() - NotNow.GetValueOrDefault(p.Id) > 600_000) Ask(p, cc);
        else if (cc.RefusedSaid.TryAdd(t, 0)) Dbg.Log("trust", $"{p.Name} isn't accepted: \"{t}\" ignored");
    }

    /// <summary>The number in the QR code this PC shows: who brings it back has scanned it, and that's accepting it.</summary>
    public static volatile string QrToken = "";
    public static void OnQr(ControlConn cc, Peer p, JsonObject j)
    {
        var k = Proto.S(j, "k"); if (k.Length == 0 || k != QrToken || Blocked(p)) return;
        Dbg.Log("trust", $"{p.Name} scanned this PC's code: accepted"); Started[p.Id] = Proto.NowMs(); if (!cc.Trusted) Allow(cc, p);
    }

    // ---------------- taking it back ----------------
    public static void Block(Peer p) { Save(p.Id, "blocked", Proto.S(Rec(p.Id), "pub")); Close(p); p.Control?.Close(); Dbg.Log("trust", $"{p.Name} blocked"); Node.Publish(); }
    public static void Unblock(Peer p) { Settings.RemoveWhere(k => k == "tr_" + p.Id); NotNow.TryRemove(p.Id, out _); Dbg.Log("trust", $"{p.Name} unblocked"); Node.Publish(); }
    /// <summary>"Forget this device": chat, records, speeds, and that it was accepted. It asks again next time.</summary>
    public static void Forget(Peer p) => Node.Bg(() =>
    {
        var ids = IdsOf(p); if (ids.Count == 0) ids.Add(p.Id);
        var cc = p.Control; bool told = false;
        p.Switching = "Forgetting…"; Node.Publish();
        // The link between the two closes while they still listen to each other, then the other side is told (v0.2.5.1).
        if (p.ActiveRoute != null) try { Task.Run(() => RouteSwitch.Deactivate(p)).Wait(4_000); } catch { }
        cc = p.Control ?? cc;
        if (cc is { Met: not null, Fake: false, IsClosed: false } && !Logs.NewerThan("0.2.5.1", p.Version))
        {
            cc.Owing = true; cc.Send(Proto.Obj(("t", "forgot")));
            for (long end = Proto.NowMs() + 700; cc.Owing && !cc.IsClosed && Proto.NowMs() < end;) Thread.Sleep(20);
            told = !cc.Owing;
        }
        foreach (var id in ids) { Started.TryRemove(id, out _); NotNow.TryRemove(id, out _); }
        // Bluetooth only: the acceptance stands under the device's real ID.
        Settings.RemoveWhere(k => ids.Any(id => k == "tr_" + id));
        Dbg.Log("trust", $"{p.Name} forgotten"); Node.Forget(p, keep: true);
        foreach (var id in ids) if (!told && !id.StartsWith("bt-")) Settings.Set("fgt_" + id, "1"); else Paid(id);
        p.Switching = ""; Node.Publish();
    }, "trust-forget");
    static void Close(Peer p) { if (p.ActiveRoute != null) Node.Bg(() => { try { RouteSwitch.Deactivate(p); } catch { } }, "trust-close"); }

    // ---------------- over Bluetooth ----------------
    /// <summary>The other device proved its key over Bluetooth: "open", "asked" or "no"; [later] hears the answer to a question.</summary>
    public static string OverBluetooth(string id, string name, string plat, byte[] pub, string code, Action<string> later)
    {
        var p = Node.PeerFor(id); if (name.Length > 0) p.Name = name; if (plat.Length > 0) p.Plat = plat;
        var r = Rec(id); var k = Crypto.B64(pub); var known = Proto.S(r, "pub"); var s = Proto.S(r, "s");
        if (s == "blocked") return "no";
        long ago = Proto.NowMs() - Proto.L(r, "at");
        if (s == "yes" && (known.Length == 0 || known == k) && ago < Old) { Save(id, "yes", k); return "open"; }
        if (s != "yes" && Proto.NowMs() - Started.GetValueOrDefault(id) < 600_000) { Save(id, "yes", k); return "open"; }
        if (Proto.NowMs() - NotNow.GetValueOrDefault(id) < 600_000) return "no";
        var kind = s != "yes" ? "new" : known.Length > 0 && known != k ? "fake" : "old";
        Show(new Question(p, p.Name, kind, (int)(ago / 86_400_000L), kind == "old" ? "" : code, a =>
        {
            if (a == "yes") { Save(id, "yes", k); later("open"); } else { if (a == "block") Block(p); later("no"); }
        }));
        return "asked";
    }
    /// <summary>This PC called over Bluetooth: is it who it was before? Null: fine (and remembered); else what's wrong.</summary>
    public static string? Calling(string id, string name, byte[] pub)
    {
        var r = Rec(id); var k = Crypto.B64(pub); var known = Proto.S(r, "pub"); var s = Proto.S(r, "s");
        if (s == "blocked") return $"you blocked {name}";
        if (s == "yes" && known.Length > 0 && known != k)
        {
            var t = new TaskCompletionSource<string>(TaskCreationOptions.RunContinuationsAsynchronously);
            Show(new Question(Node.PeerFor(id), name, "fake", 0, "", a => { if (a == "yes") Save(id, "yes", k); else if (a == "block") Block(Node.PeerFor(id)); t.TrySetResult(a); }));
            return t.Task.Wait(120_000) && t.Task.Result == "yes" ? null : $"it looks like {name}, but it isn't the one you accepted";
        }
        Started[id] = Proto.NowMs(); Save(id, "yes", k); return null;
    }
}
