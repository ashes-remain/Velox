using System.Collections.Concurrent;
using System.Collections.ObjectModel;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Text.Json.Nodes;

namespace Velox.Core;

public sealed class ControlConn
{
    public readonly Conn C;
    public readonly bool Outgoing;
    public Peer? Peer;
    private int _closed;
    public long LastRx = Proto.NowMs(), LastTx = Proto.NowMs();
    public bool IsClosed => Volatile.Read(ref _closed) == 1;
    /// <summary>The other device's clock against this one: the quickest message counts, the rest was late (v0.2.5.5).</summary>
    long _off = long.MaxValue;
    public void Clock(JsonObject j) { long at = Proto.L(j, "at"); if (at > 0) lock (C) _off = Math.Min(_off, Proto.NowMs() - at); }
    /// <summary>How long [j] was on its way, in ms; 0 when that can't be said.</summary>
    public long Late(JsonObject j) { long at = Proto.L(j, "at"); if (at <= 0) return 0; Clock(j); lock (C) return Proto.NowMs() - at - _off; }
    public ControlConn(Conn c, bool outgoing) { C = c; Outgoing = outgoing; }

    // ---- who's on the other end (v0.2.4) ----
    readonly Lazy<Meeting> _me = new(() => new Meeting());
    /// <summary>This side of the meeting, and the key the other device proved to have.</summary>
    public Meeting Me => _me.Value;
    public byte[]? TheirPub; public byte[] TheirCommit = Array.Empty<byte>();
    public volatile Crypto.Met? Met;
    /// <summary>An older Velox without keys: known by its ID only. Once: a short connection for one message.</summary>
    public volatile bool Legacy, Once, TheyOnce;
    /// <summary>Accepted here; it isn't who it was; days since it was here last (over 30).</summary>
    public volatile bool Trusted, Fake; public volatile int OldDays;
    /// <summary>What the other side says about this PC: "open", "asked", "no" ("" nothing yet).</summary>
    public volatile string Gate = ""; public volatile bool Knocked;
    /// <summary>Told that it was forgotten here, and it hasn't answered yet (v0.2.5.1): what it says about this PC is old.</summary>
    public volatile bool Owing;
    public JsonObject? Hi, About; int _up;
    public void DownAgain() => Interlocked.Exchange(ref _up, 0);
    public bool FirstUp() => Interlocked.Exchange(ref _up, 1) == 0;
    public readonly ConcurrentDictionary<string, byte> RefusedSaid = new();

    /// <summary>A Wi-Fi password never goes out in the open: it's locked with this connection's key.</summary>
    JsonObject Locked(JsonObject j)
    {
        if (Met is not { } m || !j.ContainsKey("pass")) return j;
        var o = (JsonObject)j.DeepClone(); o.Remove("pass"); o["lock"] = Crypto.B64(Crypto.Seal(m.Key, Encoding.UTF8.GetBytes(Proto.S(j, "pass")), "pass"));
        return o;
    }
    JsonObject Unlocked(JsonObject j)
    {
        if (Met is { } m && j.ContainsKey("lock")) j["pass"] = Crypto.Open(m.Key, Crypto.Un64(Proto.S(j, "lock")), "pass") is { } b ? Encoding.UTF8.GetString(b) : "";
        return j;
    }

    public bool Send(JsonObject j)
    {
        try { lock (C.Out) Proto.WriteFrame(C.Out, Locked(j)); Interlocked.Exchange(ref LastTx, Proto.NowMs()); return true; }
        catch { Close(); return false; }
    }

    public void Close()
    {
        if (Interlocked.Exchange(ref _closed, 1) == 1) return;
        C.Dispose();
        var p = Peer;
        if (p != null && ReferenceEquals(p.Control, this)) { p.Control = null; p.PeerRoute = null; Interlocked.Exchange(ref p.LostAt, Proto.NowMs()); Node.Publish(); }
    }

    public void Loop()
    {
        try { while (true) { var j = Unlocked(Proto.ReadFrame(C.In)); Interlocked.Exchange(ref LastRx, Proto.NowMs()); Node.OnControl(this, j); } }
        catch { }
        finally { Close(); }
    }
}

public static class Settings
{
    static readonly string Dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Velox");
    static readonly string FilePath = Path.Combine(Dir, "settings.json");
    static JsonObject _j = new();
    static readonly object L = new();

    /// <summary>
    /// This PC's key and the accepted devices live in here (v0.2.4), so it's never half written: first a new file, then it
    /// takes the old one's place, which stays beside it as a spare.
    /// </summary>
    public static void Load()
    {
        lock (L)
            foreach (var f in new[] { FilePath, FilePath + ".bak" })
                try { if (File.Exists(f)) { _j = JsonNode.Parse(File.ReadAllText(f))!.AsObject(); return; } } catch { _j = new(); }
    }
    static void Save()
    {
        try
        {
            Directory.CreateDirectory(Dir); var tmp = FilePath + ".new";
            using (var s = new FileStream(tmp, FileMode.Create, FileAccess.Write)) { s.Write(System.Text.Encoding.UTF8.GetBytes(_j.ToJsonString())); s.Flush(true); }
            if (File.Exists(FilePath)) File.Replace(tmp, FilePath, FilePath + ".bak", true); else File.Move(tmp, FilePath);
        }
        catch { try { File.WriteAllText(FilePath, _j.ToJsonString()); } catch { } }
    }
    public static string Get(string k, string def = "") { lock (L) return Proto.S(_j, k, def); }
    public static int GetInt(string k, int def = 0) { lock (L) return Proto.I(_j, k, def); }
    public static void Set(string k, string v) { lock (L) { _j[k] = v; Save(); } }
    public static void SetInt(string k, int v) { lock (L) { _j[k] = v; Save(); } }
    public static bool GetBool(string k, bool def) { lock (L) return _j[k] is JsonValue v && v.TryGetValue<bool>(out var b) ? b : def; }
    public static void SetBool(string k, bool v) { lock (L) { _j[k] = v; Save(); } }
    public static List<string> Keys(string start) { lock (L) return _j.Select(kv => kv.Key).Where(k => k.StartsWith(start)).ToList(); }
    public static string DataDir => Dir;
    public static void RemoveWhere(Func<string, bool> f)
    {
        lock (L)
        {
        var keys = _j.Select(kv => kv.Key).Where(f).ToList();
        if (keys.Count == 0) return;
        foreach (var k in keys) _j.Remove(k);
        Save();
        }
    }
}

public static class Node
{
    public static string MyId = "";
    /// <summary>
    /// This machine's hardware identity, hashed (Windows' per-publisher system ID, else the install's MachineGuid):
    /// the same after a reinstall of Velox, different on another PC even with copied settings.
    /// </summary>
    public static string MyHw = "";

    static string HwId()
    {
        static string Hash(byte[] b) => Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(b))[..16].ToLowerInvariant();
        try
        {
            var sid = Windows.System.Profile.SystemIdentification.GetSystemIdForPublisher();
            if (sid?.Id != null && sid.Source != Windows.System.Profile.SystemIdentificationSource.None)
            {
                Windows.Security.Cryptography.CryptographicBuffer.CopyToByteArray(sid.Id, out byte[] b);
                if (b is { Length: > 0 }) return Hash(b);
            }
        }
        catch (Exception e) { Dbg.Log("pc", "system ID: " + e.Message); }
        try
        {
            if (Microsoft.Win32.Registry.GetValue(@"HKEY_LOCAL_MACHINE\SOFTWARE\Microsoft\Cryptography", "MachineGuid", null) is string g && g.Length > 0)
                return Hash(System.Text.Encoding.UTF8.GetBytes(g));
        }
        catch { }
        return "";
    }

    /// <summary>
    /// Removes a device from this PC: its chat, records and route results. If it comes back, it shows up as new.
    /// </summary>
    /// <summary>[keep]: a device that's still here stays in the list, as one that was never met (v0.2.5.1).</summary>
    public static void Forget(Peer q, bool quiet = false, bool keep = false)
    {
        // The new entry takes the old one's place in one step: nobody can be left holding a device that's gone.
        if (keep && (q.Online || q.BtNearby))
        {
            var n = new Peer(q.Id) { Name = q.Name, Plat = q.Plat, Bt = q.Bt, LastSeen = Interlocked.Read(ref q.LastSeen), LostAt = 0 };
            foreach (var kv in q.Addrs) n.Addrs[kv.Key] = kv.Value; foreach (var kv in q.Seen) n.Seen[kv.Key] = kv.Value;
            PeerMap[q.Id] = n;
        }
        else PeerMap.TryRemove(q.Id, out _);
        try { q.Control?.Close(); } catch { }
        History.Clear(q);
        var id = q.Id;
        Settings.RemoveWhere(k => k.EndsWith("_" + id) || k.Contains("_" + id + "_"));
        if (!quiet) Say($"Removed {q.Name}");
        Publish();
    }
    public static string MyName = Environment.MachineName;
    static readonly ConcurrentDictionary<string, Peer> PeerMap = new();
    public static readonly ObservableCollection<Peer> Peers = new();
    public static int ActiveBulk;
    public static readonly ConcurrentDictionary<string, TaskCompletionSource<JsonObject>> Pending = new();
    static readonly ConcurrentDictionary<int, TaskCompletionSource<long>> Pings = new();
    static int _pingSeq;
    static bool _started;
    public static event Action<string>? Log;
    public static volatile bool PortBusy;
    /// <summary>Velox's window is on screen (not minimized, not in the tray).</summary>
    public static volatile bool WindowSeen;
    static int _poke;
    static long _netAt;

    public static void Start()
    {
        if (_started) return;
        _started = true;
        Dbg.Load();
        Settings.Load();
        Wfd.Start(); WifiCard.Start();
        MyId = Settings.Get("id");
        MyHw = HwId();
        // Settings copied from another PC (a cloned disk, a restored backup): its ID belongs to that PC, so this one
        // takes a new ID instead of becoming its twin.
        var idHw = Settings.Get("id_hw");
        if (MyId.Length > 0 && idHw.Length > 0 && MyHw.Length > 0 && idHw != MyHw)
        {
            Dbg.Log("pc", "these settings came from another PC: this PC takes a new device ID");
            MyId = "";
            Settings.Set("hs_ssid", ""); Settings.Set("hs_pass", "");
        }
        if (string.IsNullOrEmpty(MyId)) { MyId = Guid.NewGuid().ToString(); Settings.Set("id", MyId); }
        if (MyHw.Length > 0 && idHw != MyHw) Settings.Set("id_hw", MyHw);
        var n = Settings.Get("name");
        MyName = string.IsNullOrWhiteSpace(n) ? Environment.MachineName : n;
        Proto.AutoBuffers = Settings.GetBool("lab_auto_buf", false);
        History.Load();
        Resume.Load(); Bad.WipeOld(); Auto.ClearOld();
        try { EndOldPicks(); } catch (Exception e) { Dbg.Log("start", e.Message); }
        try { Trust.AtStart(); } catch (Exception e) { Dbg.Log("trust", e.Message); }
        Publish();
        Bg(ServerLoop, "server");
        Bg(DiscoveryRx, "disc-rx");
        Bg(DiscoveryTx, "disc-tx");
        Bg(KeepAlive, "keepalive");
        // v0.2.2: this PC's network changed: the other devices hear it at once, not at the next ping.
        try
        {
            NetworkChange.NetworkAddressChanged += (_, _) =>
            {
                if (Proto.NowMs() - Interlocked.Exchange(ref _netAt, Proto.NowMs()) < 1000) return;
                Lan.Clear(); Bad.NetChanged(); foreach (var q in AllPeers()) q.DialFails = 0;
                Dbg.Log("net", "this PC's network changed: telling the other devices");
                Bg(() => { Thread.Sleep(800); Interlocked.Exchange(ref _poke, 3); Publish(); }, "net-change");
            };
        }
        catch (Exception e) { Dbg.Log("net", "watch: " + e.Message); }
        // While Velox's window can be seen, every device is checked about every 5 s and the list redrawn.
        Bg(() =>
        {
            while (true)
            {
                Thread.Sleep(5000);
                try
                {
                    if (!WindowSeen) continue;
                    if (ActiveBulk == 0) foreach (var p in PeerMap.Values) if (p.Control != null) Bg(() => Check(p), "check");
                    Publish();
                }
                catch { }
            }
        }, "home");
        Beacon.Start();
        Battery.Start();
        Hotspot.WatchRadio();
    }

    /// <summary>The quick check: not while a link is being changed; asked twice; a link replaced meanwhile doesn't count (v0.2.3).</summary>
    static void Check(Peer p)
    {
        bool Changing() => Race.Running || JoinWait.PeerId != null || p.Closing || RouteAsk.Setting(p) || Proto.NowMs() - Interlocked.Read(ref _netAt) < 10_000;
        if (Changing()) return;
        var c = p.Control;
        if (Ping(p) >= 0) return;
        if (!ReferenceEquals(c, p.Control) || Changing()) return;
        if (Ping(p) >= 0 || !ReferenceEquals(c, p.Control) || Changing()) return;
        Dbg.Log("net", $"{p.Name} didn't answer two quick checks");
    }

    /// <summary>Pings every live link; a link silent for 15 s is dead and gets dropped.</summary>
    static void KeepAlive()
    {
        while (true)
        {
            Thread.Sleep(2000);
            try { Turn.TellBusy(); } catch (Exception e) { Dbg.Log("busy", e.Message); }
            foreach (var p in PeerMap.Values)
            {
                var c = p.Control;
                if (c == null) continue;
                long now = Proto.NowMs();
                if (now - Interlocked.Read(ref c.LastRx) > 15_000) { c.Close(); continue; }
                if (now - Interlocked.Read(ref c.LastTx) > 4000) c.Send(Proto.Obj(("t", "ka"), ("at", Proto.NowMs())));
            }
        }
    }

    /// <summary>Normally the lower id dials; after 5 s stuck, either side does.</summary>
    public static bool ShouldDial(Peer p) => p.Control == null && (p.DialFails < 6 || Proto.NowMs() - p.DialSaid > 60_000 || p.RouteIp != null || p.Queue.Count > 0) && !p.Dialing && !Trust.Blocked(p) &&
        (string.CompareOrdinal(MyId, p.Id) < 0 || Proto.NowMs() - Interlocked.Read(ref p.LostAt) > 5000);

    /// <summary>The rename pen: the new name here, and the other devices update at once.</summary>
    public static void SetName(string n)
    {
        if (n == MyName) return;
        // Old names of this PC: an old entry under one of them is this PC itself, never listed.
        var old = Settings.Get("my_old_names");
        Settings.Set("my_old_names", string.Join("|", old.Split('|', StringSplitOptions.RemoveEmptyEntries).Append(MyName).Distinct().TakeLast(10)));
        MyName = n; Settings.Set("name", n);
        foreach (var p in PeerMap.Values) if (p.Control != null) Send(p, Proto.Obj(("t", "name"), ("name", n)));
        Dbg.Log("pc", "renamed to " + n);
        Publish();
    }

    /// <summary>An entry that is really this PC (its hardware, or one of its old names on Windows), never listed.</summary>
    static bool IsMe(Peer p)
    {
        if (p.Id == MyId) return true;
        if (MyHw.Length > 0 && Settings.Get("hw_" + p.Id) == MyHw) return true;
        if (p.Plat == "windows" && !p.Online && (p.Name == MyName || Settings.Get("my_old_names").Split('|').Contains(p.Name))) return true;
        if (p.Id.StartsWith("bt-") && MyId.Replace("-", "").StartsWith(p.Id[3..])) return true;
        return false;
    }

    public static void Bg(Action a, string name = "velox")
    {
        new Thread(() => { try { a(); } catch { } }) { IsBackground = true, Name = name }.Start();
    }

    public static void Say(string s) { var w = LiveTest.Named(s); Dbg.Log("pc", w); LiveTest.Feed(s, w); Log?.Invoke(w); }

    public static Peer PeerFor(string id) => PeerMap.GetOrAdd(id, i => new Peer(i));
    public static IEnumerable<Peer> AllPeers() => PeerMap.Values.ToList();

    /// <summary>A mouse button is down on the list: nothing changes its place there meanwhile.</summary>
    public static volatile bool HoldOrder;
    public static void Publish() => Ui.Run(() =>
    {
        // Bluetooth placeholders ("bt-<prefix>") disappear once the real device is known.
        var real = PeerMap.Values.Where(p => !p.Id.StartsWith("bt-")).ToList();
        var sorted = PeerMap.Values
            .Where(p => !p.Id.StartsWith("bt-") || !real.Any(r => r.Id.Replace("-", "").StartsWith(p.Id[3..])))
            // Never list this PC itself (an old identity of it, an old name, or its own Bluetooth signal).
            .Where(p => !IsMe(p))
            // v0.2.0: found over Bluetooth only counts as online (marked with the Bluetooth icon).
            // The one that's busy with this PC first, the newest on top (v0.2.5.2).
            .OrderBy(p => p.Online || p.BtShown ? 0 : 2).ThenByDescending(p => p.BusySince).ThenBy(p => p.Name).ToList();
        foreach (var gone in Peers.Where(p => !sorted.Contains(p)).ToList()) Peers.Remove(gone);
        for (int i = 0; i < sorted.Count; i++)
        {
            if (HoldOrder && Peers.Contains(sorted[i])) continue;      // never moves under a pressed mouse button
            int at = Peers.IndexOf(sorted[i]);
            if (at < 0) Peers.Insert(Math.Min(i, Peers.Count), sorted[i]);
            else if (at != i) Peers.Move(at, i);
        }
        foreach (var p in Peers) p.RaiseAll();
        Changed?.Invoke();
        Task.Run(() => { try { ShareStates(); } catch { } });
    });

    /// <summary>The first words on every connection. Only what a stranger may know; the rest follows once it's accepted (About).</summary>
    public static JsonObject Hello(ControlConn cc, bool once = false)
    {
        cc.Once = once;
        return Proto.Obj(("t", "hello"), ("id", MyId), ("name", MyName), ("plat", "windows"), ("ver", Proto.Version), ("once", once),
            ("pub", Crypto.B64(Keys.Pub)), ("cm", Crypto.B64(cc.Me.Side.Commit)));
    }
    public static JsonObject About() => Proto.Obj(("hw", MyHw), ("auto", Auto.Card()), ("fm", FastMetric.Mode), ("fmAt", FastMetric.At), ("wfd", Wfd.On && Wlan.HasWifi()));
    /// <summary>The answer to a hello: this PC's part of the meeting, signed with its key.</summary>
    static JsonObject AuthOf(ControlConn cc) => Proto.Obj(("t", "auth"), ("e", Crypto.B64(cc.Me.Side.EphPub)), ("n", Crypto.B64(cc.Me.Side.Nonce)), ("s", Crypto.B64(Keys.Sign(Crypto.Signed(cc.Me.Side, cc.TheirCommit)))));
    /// <summary>The other side's part: true when it's its own key, and the numbers it promised.</summary>
    static bool Proven(ControlConn cc, JsonObject j)
    {
        if (cc.TheirPub is not { } pub) return false;
        var them = new Crypto.Side(pub, Crypto.Un64(Proto.S(j, "e")), Crypto.Un64(Proto.S(j, "n")));
        if (!them.Commit.AsSpan().SequenceEqual(cc.TheirCommit) || !Crypto.Verify(pub, Crypto.Signed(them, cc.Me.Side.Commit), Crypto.Un64(Proto.S(j, "s")))) return false;
        cc.Met = Crypto.Meet(cc.Me.Side, cc.Me.Eph, them); return true;
    }

    // ---------------- server ----------------
    static void ServerLoop()
    {
        bool said = false; long t0 = Proto.NowMs();
        Firewall.WaitReady();     // Velox's own rule first, so Windows has nothing to ask (v0.2.2)
        while (true)
        {
            try
            {
                var l = new TcpListener(IPAddress.Any, Proto.Port);
                l.ExclusiveAddressUse = true;
                if (!Proto.AutoBuffers) l.Server.ReceiveBufferSize = Proto.SockBuf;
                l.Start(64);
                if (PortBusy) Say("Port is free again; Velox is listening.");
                PortBusy = false; said = false;
                while (true)
                {
                    var s = l.AcceptSocket();
                    Bg(() => HandleIncoming(s), "conn");
                }
            }
            catch (Exception e)
            {
                PortBusy = true;
                // The older Velox is still closing while the new one takes over: quick tries, and no warning in the first 5 s.
                if (!said && Proto.NowMs() - t0 > 5_000) { Say($"Can't listen on port {Proto.Port}: {e.Message}"); said = true; }
                Thread.Sleep(Proto.NowMs() - t0 < 10_000 ? 250 : 3000);
            }
        }
    }

    static void HandleIncoming(Socket s)
    {
        try
        {
            Proto.Tune(s);
            var c = new Conn(s);
            var magic = new byte[4];
            c.In.ReadExactly(magic);
            // A phone's browser (from the "Get Velox for Android" QR): same port, so no new firewall rule.
            if (magic.AsSpan().SequenceEqual("GET "u8)) { ApkShare.Serve(c); return; }
            if (!magic.AsSpan().SequenceEqual(Proto.Magic)) { c.Dispose(); return; }
            int kind = c.In.ReadByte();
            switch (kind)
            {
                case Proto.KindControl:
                    var cc = new ControlConn(c, false);
                    cc.Send(Hello(cc));
                    cc.Loop();
                    break;
                case Proto.KindData: Receiver.HandleData(c, Proto.ReadFrame(c.In)); break;
                case Proto.KindSink: { var a = Proto.ReadFrame(c.In); if (Trust.MayTest(Proto.S(a, "from"))) { if (Proto.B(a, "copy")) Copy.ServeSink(c, a); else Speed.ServeSink(c, a); } else c.Dispose(); break; }
                case Proto.KindSource: { var a = Proto.ReadFrame(c.In); if (Trust.MayTest(Proto.S(a, "from"))) { if (Proto.B(a, "copy")) Copy.ServeSource(c, a); else Speed.ServeSource(c, a); } else c.Dispose(); break; }
                default: c.Dispose(); break;
            }
        }
        catch { try { s.Close(); } catch { } }
    }

    // ---------------- discovery ----------------
    static JsonObject PingJson(bool ask) => Proto.Obj(("app", "velox"), ("v", 1), ("id", MyId), ("name", MyName), ("plat", "windows"),
        ("port", Proto.Port), ("paths", MyPaths()), ("addrs", Lan.ForPeers()), ("q", ask ? 1 : 0));

    static void DiscoveryRx()
    {
        Firewall.WaitReady();
        while (true)
        {
            try
            {
                using var u = new UdpClient();
                u.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
                u.EnableBroadcast = true;
                u.Client.Bind(new IPEndPoint(IPAddress.Any, Proto.DiscoveryPort));
                while (true)
                {
                    var ep = new IPEndPoint(IPAddress.Any, 0);
                    var data = u.Receive(ref ep);
                    try
                    {
                        var j = JsonNode.Parse(data)!.AsObject();
                        if (Proto.S(j, "app") != "velox") continue;
                        var id = Proto.S(j, "id");
                        if (id == MyId || id == "") continue;
                        OnDiscovered(id, j, ep.Address.ToString());
                    }
                    catch { }
                }
            }
            catch (Exception e) { Say($"Discovery: {e.Message}"); Thread.Sleep(2000); }
        }
    }

    static void DiscoveryTx()
    {
        while (true)
        {
            try
            {
                using var u = new UdpClient();
                u.EnableBroadcast = true;
                while (true)
                {
                    // "q": this window is being looked at, so a phone in quiet mode answers at once too.
                    var j = PingJson(WindowSeen);
                    var b = Encoding.UTF8.GetBytes(j.ToJsonString());
                    foreach (var a in BroadcastAddrs())
                        try { u.Send(b, b.Length, new IPEndPoint(a, Proto.DiscoveryPort)); } catch { }
                    // A change here: three quick pings, a second apart.
                    if (Volatile.Read(ref _poke) > 0) { Interlocked.Decrement(ref _poke); Thread.Sleep(1000); }
                    else for (int w = 0; w < 8 && Volatile.Read(ref _poke) == 0; w++) Thread.Sleep(250);
                }
            }
            catch { Thread.Sleep(2000); }
        }
    }

    /// <summary>Which routes this PC is on now, from its own IPv4 addresses.</summary>
    public static JsonArray MyPaths()
    {
        var set = new List<string>();
        try
        {
            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                {
                    if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                    var r = Proto.RouteOf(ua.Address.ToString());
                    if (!set.Contains(r)) set.Add(r);
                }
            }
        }
        catch { }
        if (set.Count == 0) set.Add("router");
        var a = new JsonArray();
        foreach (var r in set) a.Add(r);
        return a;
    }

    static List<IPAddress> BroadcastAddrs()
    {
        var list = new List<IPAddress> { IPAddress.Broadcast };
        try
        {
            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                {
                    if (ua.Address.AddressFamily != AddressFamily.InterNetwork || ua.IPv4Mask == null) continue;
                    var ip = ua.Address.GetAddressBytes(); var m = ua.IPv4Mask.GetAddressBytes();
                    var bc = new byte[4];
                    for (int i = 0; i < 4; i++) bc[i] = (byte)(ip[i] | ~m[i]);
                    list.Add(new IPAddress(bc));
                }
            }
        }
        catch { }
        return list.Distinct().ToList();
    }

    static void OnDiscovered(string id, JsonObject j, string ip)
    {
        var p = PeerFor(id);
        bool wasOnline = p.Online;
        p.Name = Proto.S(j, "name", p.Name);
        p.Plat = Proto.S(j, "plat", p.Plat);
        // Track the address per route (router, hotspot, Wi-Fi Direct) by its subnet.
        var route = Proto.RouteOf(ip);
        if (j["addrs"] is JsonArray ads) { var w = ads.OfType<JsonObject>().Where(a => Proto.B(a, "wired")).ToList(); p.Cable = w.Count > 0; p.CableMbps = w.Count > 0 ? w.Max(a => Proto.L(a, "mbps")) : 0; }
        p.Addrs[route] = ip;
        p.Seen[route] = Proto.NowMs();
        Interlocked.Exchange(ref p.LastSeen, Proto.NowMs());
        if (!wasOnline) { Interlocked.Exchange(ref p.RenewedAt, Proto.NowMs()); Dbg.Log("net", $"heard {p.Name} at {ip}"); }
        if (!wasOnline || !Peers.Contains(p)) Publish();
        if (ShouldDial(p) && p.Ip != null) Dial(p, p.Ip);
    }

    public static void Dial(Peer p, string ip)
    {
        p.Dialing = true;
        Bg(() =>
        {
            try
            {
                var c = Proto.Connect(ip, Proto.KindControl);
                p.DialFails = 0;
                var cc = new ControlConn(c, true);
                cc.Send(Hello(cc));
                p.Dialing = false;
                cc.Loop();
            }
            catch (Exception e) { p.Dialing = false; CallFailed(p, ip, e); }
        }, "dial");
    }

    /// <summary>
    /// Heard, but it can't be reached (v0.2.4): the router passes one device's broadcasts to the other and nothing else (seen
    /// 24 Dec: only its restart helped). Said once, in plain words, and the other side is asked over Bluetooth to call instead:
    /// one direction is enough.
    /// </summary>
    static void CallFailed(Peer p, string ip, Exception e)
    {
        long t = Proto.NowMs(); p.DialFails++;
        if (t - p.DialSaid > 30_000) { p.DialSaid = t; Dbg.Log("net", $"calling {p.Name} at {ip} failed ({p.DialFails}×): {e.Message}"); }
        var mine = Lan.All().FirstOrDefault(a => a.Net == Proto.Net(ip))?.Ip;
        if (Proto.RouteOf(ip) != "router" || p.DialFails < 3 || p.Control != null || t - p.Seen.GetValueOrDefault("router") > 8_000 || mine == null || t - p.StuckAt < 300_000) return;
        p.StuckAt = t;
        // Just started, just updated, or just back (v0.2.5.6): calls may fail for a moment, and that's no router.
        if (t - StartedAt < 30_000 || t - Interlocked.Read(ref p.RenewedAt) < 30_000) { p.StuckAt = 0; return; }
        if (p.BtNearby && p.Plat == "android" && Trust.Accepted(p))
        {
            var word = Beacon.AskToCall(p, mine); Thread.Sleep(6_000);
            // Its own Android refused the call: that's no router (v0.2.5; seen 26 Dec on a Huawei, just off the screen).
            if (p.Control == null && (word.Contains("EPERM") || word.Contains("not permitted", StringComparison.OrdinalIgnoreCase) || word.Contains("EACCES")))
            {
                p.Add(new InfoItem($"{p.Name} keeps Velox off the network while it isn't on screen. Open Velox there; to end it for good, allow Velox to run in the background (battery settings, \"App launch\" on Huawei).")); return;
            }
        }
        if (p.Control == null && Proto.NowMs() - p.Seen.GetValueOrDefault("router") < 10_000)
            p.Add(new InfoItem($"{Wlan.Current()?.Profile ?? "Your router"} isn't passing anything between {MyName} and {p.Name}: they hear each other, but nothing gets through. Restart the router, or look for \"AP isolation\" in it. {(BtHint.Off ? "Turn on Bluetooth, and files go another way." : "Files go another way meanwhile.")}"));
    }

    public static bool OneShot(string ip, JsonObject j)
    {
        try
        {
            using var c = Proto.Connect(ip, Proto.KindControl, null, 4000);
            var cc = new ControlConn(c, true);
            c.Sock.ReceiveTimeout = 4000;
            cc.Send(Hello(cc, once: true));
            // Who's there, and is it really that one? Only then the message (v0.2.4).
            var h = Proto.ReadFrame(c.In); var pub = Crypto.Un64(Proto.S(h, "pub"));
            if (pub.Length == 64)
            {
                cc.TheirPub = pub; cc.TheirCommit = Crypto.Un64(Proto.S(h, "cm")); cc.Send(AuthOf(cc));
                JsonObject a = new(); for (int i = 0; i < 5 && Proto.S(a, "t") != "auth"; i++) a = Proto.ReadFrame(c.In);
                if (!Proven(cc, a) || !Trust.Same(Proto.S(h, "id"), pub)) { Dbg.Log("trust", $"somebody at {ip} isn't who it says: nothing sent"); return false; }
            }
            bool ok = cc.Send(j);
            try { Proto.ReadFrame(c.In); } catch { }
            return ok;
        }
        catch { return false; }
    }

    public static bool Send(Peer p, JsonObject j)
    {
        if (p.Control is not { } cc) return false;
        // Not accepted here (or not who it was): it's told nothing.
        if (!cc.Trusted && !Trust.Free.Contains(Proto.S(j, "t"))) return false;
        return cc.Send(j);
    }

    /// <summary>
    /// Clear chat: the chat with [p] on both devices (received files stay). [speeds]: also forget the speed
    /// results with it. If the phone is away, it clears its copy when it's back.
    /// </summary>
    public static void ClearChat(Peer p, bool speeds, bool fromPeer)
    {
        Ui.Run(() => { p.Events.Clear(); p.Unread = 0; p.UnreadStopped = false; p.RaiseAll(); });
        History.Clear(p);
        if (speeds) RouteSwitch.Forget(p);
        if (!fromPeer && !Send(p, Proto.Obj(("t", "clear_chat"), ("speeds", speeds)))) Settings.Set("clr_" + p.Id, speeds ? "speeds" : "chat");
        p.Add(new InfoItem(fromPeer ? $"{p.Name} cleared this chat on both devices" : "Chat cleared on both devices", remote: true));
        Publish();
    }

    static readonly System.Collections.Concurrent.BlockingCollection<(Peer p, JsonObject j, string? keep)> MirrorQ = new();
    static Thread? _mirror;

    /// <summary>Sends in the background, in order; if it can't go now and <paramref name="keep"/> is set, it goes when the device is back.</summary>
    public static void Mirror(Peer p, JsonObject j, string? keep = null)
    {
        lock (MirrorQ)
            if (_mirror == null)
            {
                _mirror = new Thread(() =>
                {
                    foreach (var (pp, jj, k) in MirrorQ.GetConsumingEnumerable())
                        try { if (!Send(pp, jj) && k != null) { pp.PendingNotes.Enqueue(k); while (pp.PendingNotes.Count > 50) pp.PendingNotes.TryDequeue(out _); } } catch { }
                }) { IsBackground = true, Name = "mirror" };
                _mirror.Start();
            }
        MirrorQ.Add((p, j, keep));
    }

    /// <summary>For messages that must arrive ("close the link"): the connection, else straight to its known addresses.</summary>
    public static bool SendAny(Peer p, JsonObject j)
    {
        if (Send(p, j)) return true;
        foreach (var ip in new[] { p.Addrs.GetValueOrDefault("router"), p.RouteIp, p.Addrs.GetValueOrDefault("direct") }.Where(x => !string.IsNullOrEmpty(x)).Distinct())
            if (OneShot(ip!, j)) return true;
        Dbg.Log("net", $"couldn't deliver {Proto.S(j, "t")} to {p.Name}");
        return false;
    }

    /// <summary>
    /// A pick lives as long as its visit (v0.2.4). It's written down while it's there, so a Velox that was killed knows at the
    /// next start that it ended: Auto from then on, on both devices, and the partner can't hand the old pick back.
    /// </summary>
    static readonly ConcurrentDictionary<string, byte> PicksNoted = new();
    static void NotePick(Peer p)
    {
        bool on = p.ManualRoute != null && !p.Id.StartsWith("bt-");
        if (on && PicksNoted.TryAdd(p.Id, 0)) Settings.Set("pick_" + p.Id, "1");
        else if (!on && PicksNoted.TryRemove(p.Id, out _)) Settings.RemoveWhere(k => k == "pick_" + p.Id);
    }
    static void EndOldPicks()
    {
        foreach (var k in Settings.Keys("pick_"))
            if (PeerMap.TryGetValue(k[5..], out var p)) { Interlocked.Exchange(ref p.ManualAt, Proto.NowMs()); Dbg.Log("start", $"cleaned up from last time: the route picked for {p.Name}"); }
        Settings.RemoveWhere(k => k.StartsWith("pick_"));
    }

    /// <summary>Tells each connected device the pair's route state when it changed.</summary>
    static void ShareStates()
    {
        foreach (var p in PeerMap.Values)
        {
            NotePick(p);
            var cc = p.Control;
            if (cc is not { Trusted: true }) continue;
            var st = $"{p.ActiveRoute}|{p.ManualRoute}|{p.LinkHow}|{p.LinkFreq}";
            if (st == p.SentState) continue;
            p.SentState = st;
            bool mset = p.ManualRoute != p.SentManual;
            if (mset) Interlocked.Exchange(ref p.ManualAt, Proto.NowMs());
            p.SentManual = p.ManualRoute;
            cc.Send(Proto.Obj(("t", "route_state"), ("route", p.ActiveRoute ?? ""), ("manual", p.ManualRoute ?? ""), ("mset", mset), ("how", p.LinkHow), ("freq", p.LinkFreq), ("mat", Interlocked.Read(ref p.ManualAt))));
        }
    }

    static void OnRouteState(Peer p, JsonObject j)
    {
        var r = Proto.S(j, "route");
        p.PeerRoute = r.Length > 0 ? r : null;
        // After being apart, the pick made last counts (the two route menus could differ after a restart).
        if (Proto.B(j, "mset") || Proto.L(j, "mat") > Interlocked.Read(ref p.ManualAt) + 2000)
        {
            Interlocked.Exchange(ref p.ManualAt, Math.Max(Proto.L(j, "mat"), Interlocked.Read(ref p.ManualAt)));
            var m = Proto.S(j, "manual");
            string? manual = m.Length > 0 ? m : null;
            if (manual != p.ManualRoute) { p.PickMine = false; p.ManualRoute = manual; p.Add(new InfoItem($"Route set on {p.Name}: {(manual == null ? "Auto" : p.NameOf(manual))}", true)); }
            p.SentManual = manual; NotePick(p);
        }
        if (Proto.I(j, "freq") > 0 && p.ActiveRoute == null) p.LinkFreq = Proto.I(j, "freq");
        p.SentState = $"{p.ActiveRoute}|{p.ManualRoute}|{p.LinkHow}|{p.LinkFreq}";
        Ui.Run(() => { p.RaiseAll(); Changed?.Invoke(); });
    }

    /// <summary>Something about a device changed: the open screen refreshes right away.</summary>
    public static event Action? Changed;

    public static bool AwaitControl(Peer p, int ms)
    {
        var end = Proto.NowMs() + Budget.Cap(ms);
        while (Proto.NowMs() < end)
        {
            if (p.Control != null) return true;
            if (p.Ip != null && (ShouldDial(p) || (p.Control == null && !p.Dialing && Proto.NowMs() - Interlocked.Read(ref p.LostAt) > 2000))) Dial(p, p.Ip);
            Thread.Sleep(500);
        }
        return p.Control != null;
    }

    /// <summary>Round trip in microseconds, or -1.</summary>
    public static long Ping(Peer p)
    {
        int n = Interlocked.Increment(ref _pingSeq);
        var tcs = new TaskCompletionSource<long>(TaskCreationOptions.RunContinuationsAsynchronously);
        Pings[n] = tcs;
        try
        {
            if (!Send(p, Proto.Obj(("t", "ping"), ("n", n), ("ts", System.Diagnostics.Stopwatch.GetTimestamp())))) return -1;
            return tcs.Task.Wait(3000) ? tcs.Task.Result : -1;
        }
        finally { Pings.TryRemove(n, out _); }
    }

    /// <summary>
    /// A question that mustn't get lost (v0.2.5.4): it goes out with a number, and once more after 3 s without a receipt. It counts
    /// once there. An older Velox knows no receipts and is asked once, as before.
    /// </summary>
    public static bool SendSure(Peer p, JsonObject j)
    {
        if (!Turn.Knows(p)) return Send(p, j);
        var rid = Guid.NewGuid().ToString("N")[..12]; j["rid"] = rid;
        var got = Expect("got:" + rid); var copy = (JsonObject)j.DeepClone();
        if (!Send(p, j)) { Pending.TryRemove("got:" + rid, out _); return false; }
        Bg(() =>
        {
            for (int i = 0; i < 4 && !got.Task.Wait(3_000); i++) { Dbg.Log("net", $"no receipt from {p.Name} for {Proto.S(copy, "t")}: asked again"); if (p.Control == null) AwaitControl(p, 3_000); Send(p, (JsonObject)copy.DeepClone()); }
            Pending.TryRemove("got:" + rid, out _);
        }, "sure");
        return true;
    }

    static readonly long StartedAt = Proto.NowMs();
    /// <summary>
    /// Waits for the answer to [msg] (sent with SendSure). The answer can get lost as well (v0.2.5.6; 30 Dec: 15 s lost): the question
    /// goes out again, with the same number, and the same answer comes back.
    /// </summary>
    public static JsonObject? AwaitSure(Peer p, string key, TaskCompletionSource<JsonObject> t, int ms, JsonObject msg)
    {
        long end = Proto.NowMs() + ms;
        if (Turn.Knows6(p) && Proto.S(msg, "rid").Length > 0)
            while (!t.Task.IsCompleted && Proto.NowMs() + 8_000 < end && !Budget.Stopped)
                if (!Budget.WaitTask(t.Task, 7_000) && !Budget.Stopped && p.Control != null) Send(p, (JsonObject)msg.DeepClone());
        return Await(key, t, (int)Math.Max(500, end - Proto.NowMs()));
    }

    public static TaskCompletionSource<JsonObject> Expect(string key)
    {
        var t = new TaskCompletionSource<JsonObject>(TaskCreationOptions.RunContinuationsAsynchronously);
        Pending[key] = t;
        return t;
    }

    public static JsonObject? Await(string key, TaskCompletionSource<JsonObject> t, int ms)
    {
        // Within the time budget (a test or a route switch), and right away when Stop is pressed.
        try { return Budget.WaitTask(t.Task, ms) && t.Task.IsCompletedSuccessfully ? t.Task.Result : null; }
        finally { Pending.TryRemove(key, out _); }
    }

    // ---------------- who's there ----------------
    /// <summary>The other device is who it says: it's judged, and the connection becomes the one with it.</summary>
    static void Greeted(ControlConn cc, Peer p0)
    {
        Dbg.With(p0);          // everything this connection does is about that device
        Trust.Judge(cc, p0);
        if (cc.IsClosed) return;
        Trust.Settle(cc, p0);
        // Somebody with another key takes nothing over from the device it claims to be: not its connection, not its name.
        if (cc.Fake && p0.Control is { Trusted: true, IsClosed: false }) return;
        if (cc.Hi is { } h) { p0.Name = Proto.S(h, "name", p0.Name); p0.Plat = Proto.S(h, "plat", p0.Plat); p0.Version = Proto.S(h, "ver", p0.Version); }
        // An answer to one message only (sent on a short connection).
        if (!cc.Once && !cc.TheyOnce && !Attach(cc, p0)) return;
        if (cc.Trusted && !cc.Legacy) cc.Send(Trust.Open(cc));
        Opened(cc, p0);
    }

    static bool Attach(ControlConn cc, Peer p0)
    {
        var old = p0.Control;
        // Both sides may dial at once: keep the link dialed by the lower id, unless the new one is a
        // switched route (hotspot / Wi-Fi Direct), which always wins.
        bool lowerIsMe = string.CompareOrdinal(MyId, p0.Id) < 0;
        bool newByLower = cc.Outgoing == lowerIsMe;
        bool oldByLower = old != null && old.Outgoing == lowerIsMe;
        bool newSwitched = Proto.RouteOf(cc.C.RemoteIp) != "router";
        if (old != null && !ReferenceEquals(old, cc) && !old.IsClosed && oldByLower && !newByLower && !newSwitched && (old.Trusted || !cc.Trusted)
            && Proto.RouteOf(old.C.RemoteIp) == Proto.RouteOf(cc.C.RemoteIp))
        { cc.Close(); return false; }
        p0.Control = cc;
        if (Proto.RouteOf(cc.C.RemoteIp) == "router") p0.StuckAt = 0;
        if (old != null && !ReferenceEquals(old, cc)) old.Close();
        var rip = cc.C.RemoteIp;
        if (rip.Length > 0) { p0.Addrs[Proto.RouteOf(rip)] = rip; if (Proto.RouteOf(rip) == "router") Interlocked.Exchange(ref p0.SharedAt, Proto.NowMs()); }
        // Back on this PC's hotspot, maybe with another address (it moved its Wi-Fi onto it): send there.
        if (p0.ActiveRoute == "hotspot" && rip.StartsWith("192.168.137.")) p0.RouteIp = rip;
        if (Proto.RouteOf(rip) != "router" && Pending.TryGetValue("routeconn:" + p0.Id, out var rc)) rc.TrySetResult(Proto.Obj(("ip", rip)));
        else if (Proto.RouteOf(rip) == "hotspot" && Beacon.HotspotForBt && p0.ActiveRoute == null)
        { Beacon.HotspotForBt = false; RouteSwitch.AdoptBt(p0, "hotspot", rip); p0.Add(new InfoItem("Connected over the PC hotspot (set up over Bluetooth)")); }
        History.Changed(p0);
        Interlocked.Exchange(ref p0.LastSeen, Proto.NowMs());
        Publish();
        return true;
    }

    /// <summary>What an accepted device tells about itself.</summary>
    static void OnAbout(Peer p0, JsonObject j)
    {
        if (j["auto"] is JsonObject au) p0.AutoCard = (JsonObject)au.DeepClone();
        p0.ApIp = Proto.S(j, "ap"); p0.HasWfd = Proto.B(j, "wfd");
        // What "fastest" means: the pair agrees on the one set last (the golden rule).
        if (Proto.L(j, "fmAt") > FastMetric.At && Proto.S(j, "fm").Length > 0) FastMetric.Adopt(Proto.S(j, "fm"), Proto.L(j, "fmAt"));
        // The same device under an older ID (Velox reinstalled there): one entry, not two.
        var hw = Proto.S(j, "hw");
        if (hw.Length > 0)
        {
            if (Settings.Get("hw_" + p0.Id) != hw) Settings.Set("hw_" + p0.Id, hw);
            foreach (var q in AllPeers())
                if (q.Id != p0.Id && q.Control == null && Settings.Get("hw_" + q.Id) == hw)
                {
                    Dbg.Log("pc", $"{q.Name} came back with a new ID (reinstalled): the old entry goes");
                    foreach (var k in new[] { "rs_" })
                        if (Settings.Get(k + p0.Id).Length == 0 && Settings.Get(k + q.Id).Length > 0) Settings.Set(k + p0.Id, Settings.Get(k + q.Id));
                    Forget(q, quiet: true);
                }
        }
    }

    /// <summary>Accepted on both sides: what waited goes out now. Called whenever one side says so; does its work once.</summary>
    public static void Opened(ControlConn cc, Peer p0)
    {
        if (!cc.Trusted) return;
        if (cc.About is { } ab) { cc.About = null; OnAbout(p0, ab); }
        if (cc.Gate != "open" || cc.Once || cc.TheyOnce || !ReferenceEquals(p0.Control, cc) || !cc.FirstUp()) return;
        // Now connected: send waiting messages and offer to continue interrupted transfers.
        Bg(() =>
        {
            Thread.Sleep(500);
            // A chat cleared here while the phone was away: it clears its copy now.
            var clr = Settings.Get("clr_" + p0.Id);
            if (clr.Length > 0 && Send(p0, Proto.Obj(("t", "clear_chat"), ("speeds", clr == "speeds")))) Settings.Set("clr_" + p0.Id, "");
            FlushTexts(p0); FlushDeletes(p0);
            // First agree on transfers changed while apart (a cancel there wins), then offer to continue.
            try { XferSync.Run(p0); } catch (Exception e) { Dbg.Log("sync", e.Message); }
            Sender.OnReconnect(p0); Receiver.OnReconnect(p0); Bg(() => Resume.OfferAll(p0), "resume-offer");
            // The last lines may have gone into a connection that was just dying: once more, the numbers sort out doubles.
            foreach (var (at, line) in p0.SentLines.ToArray()) if (Proto.NowMs() - at < 60_000) { var o = JsonNode.Parse(line)!.AsObject(); o["late"] = true; Send(p0, o); }
            // Catch up: the test log first (in order), then notes, then the route state.
            while (p0.PendingLines.TryPeek(out var l) && Send(p0, l.StartsWith('{') ? JsonNode.Parse(l)!.AsObject() : Proto.Obj(("t", "race_progress"), ("text", l)))) p0.PendingLines.TryDequeue(out _);
            while (p0.PendingNotes.TryDequeue(out var n)) Send(p0, Proto.Obj(("t", "note"), ("text", n), ("late", true)));
            p0.SentState = ""; Publish();
            if (p0.Plat == "android") Send(p0, RouteSwitch.TableMsg(p0));
        }, "reconnected");
    }

    // ---------------- control dispatch ----------------
    public static void OnControl(ControlConn cc, JsonObject j)
    {
        var t = Proto.S(j, "t");
        if (t == "hello")
        {
            if (Proto.S(j, "id") == MyId) { Dbg.Log("pc", $"that was this PC itself ({cc.C.RemoteIp}): closed"); cc.Close(); return; }
            var p0 = PeerFor(Proto.S(j, "id"));
            cc.Peer = p0; cc.Hi = j;
            var pub = Crypto.Un64(Proto.S(j, "pub")); cc.TheyOnce = Proto.B(j, "once");
            if (pub.Length == 64)
            {
                // It says who it is; next it has to prove it (v0.2.4). Nothing else counts before that.
                cc.TheirPub = pub; cc.TheirCommit = Crypto.Un64(Proto.S(j, "cm"));
                cc.Send(AuthOf(cc)); return;
            }
            cc.Legacy = true; cc.Gate = "open"; cc.About = (JsonObject)j.DeepClone();
            Greeted(cc, p0);
            return;
        }
        if (t == "auth")
        {
            if (cc.Peer is not { } p1) return;
            if (!Proven(cc, j)) { Dbg.Log("trust", $"somebody at {cc.C.RemoteIp} says it's {p1.Name} and can't prove it: closed"); cc.Close(); return; }
            Greeted(cc, p1);
            return;
        }
        if (cc.Met == null && !cc.Legacy) return;       // not proven yet: nothing counts
        var p = cc.Peer;
        if (p == null) return;
        Interlocked.Exchange(ref p.LastSeen, Proto.NowMs());
        if (!cc.Trusted && !Trust.Free.Contains(t)) { Trust.Refused(cc, p, t); return; }
        void Complete(string key) { if (Pending.TryGetValue(key, out var tcs)) tcs.TrySetResult(j); }
        // "This phone" in a reason means the device that says it.
        if (Proto.S(j, "reason") is { Length: > 0 } rs && (rs.Contains("this PC") || rs.Contains("this phone"))) j["reason"] = rs.Replace("this PC", p.Name).Replace("this phone", p.Name);
        // A question that wants a receipt gets one, and counts once, however often it comes (v0.2.5.4).
        if (Proto.S(j, "rid") is { Length: > 0 } rid)
        {
            cc.Send(Proto.Obj(("t", "got"), ("rid", rid)));
            if (GotMids.Count > 300) GotMids.Clear();
            if (!GotMids.TryAdd("r" + rid, 0)) return;
        }
        switch (t)
        {
            case "got": Complete("got:" + Proto.S(j, "rid")); break;
            case "turn_ask": Turn.OnAsk(p, cc, j); break;
            case "turn_a": Complete("turn:" + Proto.S(j, "id")); break;
            case "turn_end": Turn.OnEnd(p, Proto.S(j, "id")); break;
            case "turn_end_a": Complete("turnend:" + Proto.S(j, "id")); break;
            case "clean_ack": Complete("cleana:" + p.Id); break;
            case "clean_slate": Bg(() => Clean.OnAsk(p, cc, j), "clean"); break;
            case "ka": cc.Clock(j); break;
            // The speed test copies like a file (v0.2.5.5): how it goes, and what arrived.
            case "copy_live": Copy.OnLive(p, j); break;
            case "copy_end": Copy.OnEnd(j); break;
            case "copy_q": Copy.OnAsk(p, j); break;
            // Not shown before 0.2.6: who [p] is busy with.
            case "busy": { var w = Proto.B(j, "on") ? Proto.S(j, "with") is { Length: > 0 } bw ? bw : "?" : ""; if (w != p.BusyWith) { p.BusyWith = w; Dbg.Log("busy", w.Length == 0 ? $"{p.Name} is free again" : $"{p.Name} is busy{(w == "?" ? "" : " with " + w)}"); } break; }
            case "gate": Trust.OnGate(cc, p, j); break;
            case "knock": Trust.OnKnock(cc, p, j); break;
            case "qr": Trust.OnQr(cc, p, j); break;
            case "forgot": Trust.OnForgot(cc, p); break;
            case "forgot_a": Trust.OnForgotAnswer(cc, p); break;
            // v0.2.0
            case "name":
            {
                var nn = Proto.S(j, "name");
                if (nn.Length > 0 && nn != p.Name) { p.Name = nn; Publish(); History.Changed(p); }
                break;
            }
            // The joining phone looks for this PC's hotspot, or asks whether it's still up (v0.2.5.5).
            case "join_look": Interlocked.Exchange(ref JoinWait.LookedAt, Proto.NowMs()); Budget.Hold(); break;
            case "hs_q": Bg(() => Send(p, Proto.Obj(("t", "hs_a"), ("up", Hotspot.AnyOn()))), "hs-q"); break;
            case "join_wait": JoinWait.On(p, Proto.S(j, "ssid"), Proto.B(j, "on"), Proto.B(j, "hb"), Proto.S(j, "wid")); break;
            case "join_skip": JoinWait.Done(p, "skipped there"); break;
            case "test_wait": Race.OnWait(p, Proto.S(j, "why")); break;
            case "test_end": if (FirstTime(j)) Race.RemoteEnded(p); break;
            case "card": break;   // a phone's hosting report card: phones use it between themselves
            // PC ↔ PC through one PC's hotspot (v0.2.0)
            case var w when w.StartsWith("wfd_"): Wfd.OnMessage(p, j); break;
            case "pchs_join": Bg(() => PcPc.OnJoin(p, j), "pchs-join"); break;
            case "pchs_result": Complete("pchs:" + p.Id); break;
            case "pchs_leave": Bg(() => PcPc.OnLeave(p), "pchs-leave"); break;
            case "pchs_left": Bg(() => PcPc.OnLeft(p), "pchs-left"); break;
            case "pchs_host": Bg(() => PcPc.OnHost(p, j), "pchs-host"); break;
            case "pchs_hosted": Complete("pchh:" + p.Id); break;
            case "xfer_alive": cc.Send(Proto.Obj(("t", "xfer_alive_a"), ("xfer", Proto.S(j, "xfer")), ("alive", Sender.IsBusy(Proto.S(j, "xfer"))), ("state", Sender.State(Proto.S(j, "xfer"))))); break;
            case "xfer_alive_a": Complete("alive:" + Proto.S(j, "xfer")); break;
            // v0.2.5: one file over two links, and what's told when one of them dies.
            case "xfer_lane": Sender.OnLane(Proto.S(j, "xfer"), Proto.I(j, "lane")); break;
            case "xfer_lost": Sender.OnLost(p, j); break;
            case "xfer_have": Bg(() => Receiver.OnHave(p, Proto.S(j, "xfer")), "have"); break;
            case "xfer_have_a": Complete("have:" + Proto.S(j, "xfer")); break;
            case "xfer_there": cc.Send(Proto.Obj(("t", "xfer_there_a"), ("xfer", Proto.S(j, "xfer")), ("state", Receiver.State(Proto.S(j, "xfer"))))); break;
            case "xfer_there_a": Complete("alive:" + Proto.S(j, "xfer") + ":s"); break;
            case "keep_route": Visit.Keep(p, Proto.S(j, "route") is { Length: > 0 } kr ? kr : null, tell: false); if (p.ActiveRoute == null) { p.ManualRoute = Visit.Kept(p); Publish(); } break;
            case "xfer_disk": Ui.Run(() => { if (p.Events.OfType<TransferItem>().FirstOrDefault(e => e.Xfer == Proto.S(j, "xfer")) is { } de) de.OtherDisk = Proto.I(j, "share"); }); break;
            case "xfer_stop": Receiver.Stopped(Proto.S(j, "xfer"), Proto.S(j, "reason"), p.Name, Proto.B(j, "again")); break;
            case "xfer_note":
            {
                var nx = Proto.S(j, "xfer"); var nt = Proto.S(j, "text");
                Ui.Run(() => { if (p.Events.OfType<TransferItem>().FirstOrDefault(x => x.Xfer == nx) is { } e) { e.MoveNote = nt; e.MoveAct = ""; e.RaiseAll(); } });
                break;
            }
            case "offer_show": CardAsk.OnShow(p, j); break;
            case "offer_ans": CardAsk.OnAnswer(p, j); break;
            case "offer_done": CardAsk.OnDone(p, j); break;
            case "always": Auto.SetAlways(p, Proto.B(j, "on"), tell: false); break;
            case "picking": RouteSwitch.Pick(p, Proto.B(j, "on"), tell: false); break;
            case "tdls_a": Complete("tdls:" + p.Id); break;
            case "ping": cc.Send(Proto.Obj(("t", "pong"), ("n", Proto.I(j, "n")), ("ts", Proto.L(j, "ts")))); break;
            case "pong":
                if (Pings.TryGetValue(Proto.I(j, "n"), out var pt))
                {
                    long ticks = System.Diagnostics.Stopwatch.GetTimestamp() - Proto.L(j, "ts");
                    pt.TrySetResult(ticks * 1_000_000 / System.Diagnostics.Stopwatch.Frequency);
                }
                break;
            case "pref_sync":
                if (Proto.S(j, "key") == "fast_metric") FastMetric.Set(Proto.S(j, "value"), from: p);
                break;
            case "inet_a": break;
            case "msg":
                RouteSwitch.Touch(p); Dbg.Log("chat", $"a message from {p.Name} arrived");      // never what's in it
                // A message sent again after a reconnect isn't shown twice.
                if (Proto.S(j, "id") is { Length: > 0 } newId && Ui.Get(() => p.Events.OfType<TextItem>().Any(x => x.Id == newId))) break;
                p.Add(new TextItem(false, Proto.S(j, "text")) { Id = Proto.S(j, "id").Length > 0 ? Proto.S(j, "id") : Guid.NewGuid().ToString() });
                break;
            case "msg_delete":
            {
                var delId = Proto.S(j, "id");
                var gone = Ui.Get(() => p.Events.OfType<TextItem>().FirstOrDefault(x => x.Id == delId));
                if (gone != null) p.Remove(gone);
                break;
            }
            case "offer": Receiver.OnOffer(p, cc, j); break;
            case "accept": case "wait": case "reject": case "already": Complete(Proto.S(j, "xfer")); break;
            case "done": Complete("done:" + Proto.S(j, "xfer")); break;
            case "progress": Sender.OnProgress(Proto.S(j, "xfer"), Proto.L(j, "done")); break;
            case "cancel":
                Receiver.Cancel(Proto.S(j, "xfer"), notify: false);
                Sender.CancelRemote(Proto.S(j, "xfer"), p.Name);
                break;
            case "race_stop": Race.Stop(p); break;
            case "pause":
            {
                var px = Proto.S(j, "xfer"); bool pon = Proto.B(j, "on");
                var mt = Ui.Get(() => p.Events.OfType<TransferItem>().FirstOrDefault(x => x.Xfer == px), null);
                if (pon && mt != null) mt.Moving = Proto.S(j, "moving");
                Sender.SetPaused(p, Proto.S(j, "xfer"), Proto.B(j, "on"));
                Receiver.SetPaused(Proto.S(j, "xfer"), Proto.B(j, "on"), p.Name);
                if (mt != null) { if (!pon) mt.Moving = ""; Ui.Run(mt.RaiseAll); }
            }
                break;
            case "route_hold": RouteSwitch.Hold(p, Proto.L(j, "ms")); break;
            case "route_skip": RouteSwitch.OnSkip(p); break;
            case "xfer_sync": Bg(() => XferSync.OnAsk(p, j), "sync"); break;
            case "xfer_state": Complete("xfersync:" + p.Id); break;
            case "route_want": Bg(() => RouteSwitch.OnWant(p, Proto.L(j, "bytes"), Proto.S(j, "force"), Proto.B(j, "bg"), Proto.B(j, "quiet")), "route"); break;
            case "route_failed": Complete("routeconn:" + p.Id); break;
            case "route_wait": RouteSwitch.OnUserWait(p, Proto.S(j, "sid")); break;
            case "resume_offer": Resume.OnOffer(p, j); break;
            case "resume_info": Resume.OnInfo(p, j); break;
            case "resume_answer": Resume.OnAnswer(p, j); break;
            case "route_set":
                {
                    var r = Proto.S(j, "route");
                    // No route changes while a test runs: they'd fight the test over the same link.
                    // (It waits for its turn, v0.2.5.4, and the phone is told what for.)
                    Bg(() => RouteSwitch.SetManual(p, r, there: true), "manual");
                }
                break;
            case "route_close": Bg(() => { if (!Race.Running && p.ActiveRoute != null) RouteSwitch.ToRouter(p, () => RouteSwitch.Deactivate(p)); }, "back-to-router"); break;
            case "clear_prefs": Bg(() => Visit.ClearPrefs(p, fromPeer: true), "clear-prefs"); break;
            case "clear_chat": ClearChat(p, Proto.B(j, "speeds"), fromPeer: true); break;
            case "apk_req":
                // The phone runs an older Velox and asks for this PC's app: send it as a normal transfer.
                if (ApkShare.File() is { } apkF) { Sender.Enqueue(p, $"Velox {Proto.Version}.apk", Files.Gather(new[] { apkF })); p.Add(new InfoItem($"{p.Name} asked for Velox {Proto.Version}: sending it")); }
                else Send(p, Proto.Obj(("t", "note"), ("text", "This PC's Velox doesn't carry the Android app: tap \"Velox is out\" to get it from GitHub")));
                break;
            case "update_please":
            {
                // The other device runs a newer Velox and asks this PC to update. v0.2.0: the update is always the
                // newest release on GitHub (checked now), never the asking device's version.
                var v = Proto.S(j, "ver");
                if (Trust.Accepted(p) && Logs.NewerThan(v, Proto.Version))
                {
                    p.Add(new InfoItem($"{p.Name} runs Velox {v} and asks this PC to update (the yellow bar downloads the newest release)"));
                    Logs.CheckUpdate(0);
                }
                break;
            }
            case "clean_done": Complete("clean:" + p.Id); break;
            case "log_req":
                Bg(() => Logs.Answer(cc, p, j), "log");
                break;
            case "log_resp": Complete("log:" + p.Id); break;
            case "linkinfo_req": cc.Send(Proto.Obj(("t", "linkinfo"), ("wifi", Wlan.LinkInfo()), ("cable", Lan.All().Where(a => a.Wired).Select(a => a.Mbps).DefaultIfEmpty(0).Max()))); break;
            case "linkinfo": Complete("linkinfo:" + p.Id); break;
            case "p2p_ready": Interlocked.Exchange(ref p.LinkNo, Proto.L(j, "no")); Complete("p2p:" + p.Id); break;
            case "p2p_failed": Complete("p2p:" + p.Id); break;
            case "hotspot_result": Complete("hot:" + p.Id); break;
            case "race_start":
                var routes = j["routes"] is JsonArray ra ? ra.Select(x => x?.GetValue<string>() ?? "").ToList() : null;
                Bg(() => Race.Run(p, routes, Proto.B(j, "deep")), "race");
                break;
            case "race_progress": if (FreshLine(p, j)) { Budget.Progress(); Heard(p, j); Say(Proto.S(j, "text")); } break;
            case "test_line": if (FreshLine(p, j)) { Budget.Progress(); Heard(p, j); Say($"{p.Name}: {Proto.S(j, "text")}"); } break;
            // Another PC ran a test with this one: the same result card here, and the same records (v0.2.3).
            case "race_result": if (FirstTime(j)) Race.Shared(p, j); break;
            case "note": p.Add(new InfoItem($"{p.Name}: {Proto.S(j, "text")}", true)); break;
            case "route_state": OnRouteState(p, j); break;
            case "xfer_streams": Receiver.SetStreams(Proto.S(j, "xfer"), Proto.I(j, "n")); break;
        }
    }

    // Test lines carry a number: one that comes twice counts once, and missing ones are logged.
    static readonly ConcurrentDictionary<string, (string run, int no)> LastLine = new();
    static bool FreshLine(Peer p, JsonObject j)
    {
        int no = Proto.I(j, "no"); if (no <= 0) return true;
        var run = Proto.S(j, "run"); var last = LastLine.TryGetValue(p.Id, out var l) && l.run == run ? l.no : 0;
        if (no <= last) return false;
        if (last > 0 && no > last + 1) Dbg.Log("test", $"{p.Name}: {no - last - 1} log line(s) never arrived");
        LastLine[p.Id] = (run, no); return true;
    }
    /// <summary>What a test line from another device tells beside its words: it runs a test, how long still, and that it has joined.</summary>
    static void Heard(Peer p, JsonObject j)
    {
        var s = Proto.S(j, "text"); bool late = Proto.B(j, "late");
        if (s.StartsWith("Joined") || s.Contains("measuring", StringComparison.OrdinalIgnoreCase)) JoinWait.Done(p, "it says \"" + (s.Length > 40 ? s[..40] : s) + "\"");
        if (!late) Race.RemoteLine(p, s, Proto.I(j, "left"));
    }
    static readonly ConcurrentDictionary<string, byte> GotMids = new();
    static bool FirstTime(JsonObject j) { var m = Proto.S(j, "mid"); return m.Length == 0 || GotMids.TryAdd(m, 0); }

    /// <summary>Sends a message, or keeps it (marked waiting) until the device is connected. Never lost.</summary>
    public static void SendText(Peer p, string text)
    {
        var e = new TextItem(true, text);
        RouteSwitch.Touch(p);
        Trust.Start(p);
        bool sent = Trust.IsOpen(p) && Send(p, Proto.Obj(("t", "msg"), ("id", e.Id), ("text", text)));
        e.Pending = !sent; Dbg.Log("chat", sent ? $"a message to {p.Name} sent over the open connection" : $"a message to {p.Name} waits: no open connection");
        p.Add(e);          // in the chat first: what waits below looks for it there
        if (!sent)
        {
            // It hasn't accepted this PC yet: it's asked, and the message goes when it has.
            if (p.Control != null) Bg(() =>
            {
                var said = "";
                if (!Trust.AwaitOpen(p, "a message", () => e.Pending && Ui.Get(() => p.Events.Contains(e), false), say: s => { if (s != said) { said = s; p.Add(new InfoItem(s)); } }) && e.Pending && Ui.Get(() => p.Events.Contains(e), false)) p.Add(new InfoItem($"{p.Name} said not now. The message waits here"));
                else if (e.Pending) FlushTexts(p);
            }, "message-gate");
            // A message is no reason to change routes (v0.2.4): it waits up to 10 s for both to be home, then it goes over
            // Bluetooth, which needs no link at all. A link of its own is only the last resort.
            if (p.Control == null && p.BtNearby) Bg(() =>
            {
                RouteSwitch.Home(p, "a message is waiting");
                if (p.Control == null && !AwaitControl(p, 4_000) && !Beacon.SendMessages(p)) Sender.AutoConnect(p);
            }, "message-out");
        }
    }

    /// <summary>Deletes a message on this PC only (v0.2.0: only "Clear chat" affects both devices).</summary>
    public static void DeleteText(Peer p, TextItem t) => p.Remove(t);

    /// <summary>Deletes of your own messages made while the other device was away.</summary>
    static void FlushDeletes(Peer p)
    {
        var q = Settings.Get("mdel_" + p.Id);
        if (q.Length == 0) return;
        var left = q.Split(',', StringSplitOptions.RemoveEmptyEntries).Where(id => !Send(p, Proto.Obj(("t", "msg_delete"), ("id", id)))).ToList();
        Settings.Set("mdel_" + p.Id, string.Join(",", left));
    }

    public static void FlushTexts(Peer p)
    {
        List<TextItem> waiting = new();
        waiting = Ui.Get(() => p.Events.OfType<TextItem>().Where(t => t.Mine && t.Pending).ToList(), new List<TextItem>());
        foreach (var t in waiting)
        {
            if (!Send(p, Proto.Obj(("t", "msg"), ("id", t.Id), ("text", t.Text)))) break;
            Ui.Run(() => t.Pending = false);
        }
        History.Changed(p);
    }
}
