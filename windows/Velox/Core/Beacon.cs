using System.Collections.Concurrent;
using System.Text;
using System.Text.Json.Nodes;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.Advertisement;
using Windows.Devices.Bluetooth.GenericAttributeProfile;
using Windows.Security.Cryptography;
using Windows.Storage.Streams;

namespace Velox.Core;

/// <summary>
/// Bluetooth beacon. Advertises a small packet (name, routes) and scans for other Velox devices, so they show up
/// even on different Wi-Fi networks or none. A GATT service lets a phone ask this PC to start its hotspot;
/// this PC can ask a phone to create a Wi-Fi Direct group. Same format as the Android app:
///   manufacturer data 0xFFFF: 'V' 'X' ver plat routes id[4] name(≤14 bytes UTF-8)
///   scan response 0xFFFE (phones only): 'V' 'W' ssid
///   routes bits: 1 on a router network · 2 can host Wi-Fi Direct · 4 can host a hotspot · 8 hotspot on
/// </summary>
public static class Beacon
{
    const ushort Company = 0xFFFF, CompanyWifi = 0xFFFE;
    static readonly Guid Service = Guid.Parse("7e1a0001-5643-4f58-9a1e-56454c4f5801");
    static readonly Guid Ctrl = Guid.Parse("7e1a0002-5643-4f58-9a1e-56454c4f5801");
    // v0.2.4: every talk is locked. A write is [Part][more][piece]; the pieces together are Key1 + promise, Key2 + device key,
    // throwaway key, number and signature, or Box + locked JSON. Reading gives Me + the same four, Boxed + locked JSON, or
    // plain JSON for "who are you". The same in Beacon.kt; docs/PROTOCOL.md has it all.
    const byte Part = 0x10, Key1 = 1, Key2 = 2, Box = 3, Me = 0x91, Boxed = 0x92;

    static BluetoothLEAdvertisementPublisher? _pub;
    static BluetoothLEAdvertisementWatcher? _watch;
    static GattServiceProvider? _gatt;
    static string _payloadKey = "";
    static readonly ConcurrentDictionary<ulong, string> SsidByAddr = new();
    public static volatile string Status = "Bluetooth: starting…";
    /// <summary>Set while a hotspot started over Bluetooth waits for the phone to connect.</summary>
    public static volatile bool HotspotForBt;
    public static event Action<string, string>? Redirect;

    public static void Start() => Node.Bg(() =>
    {
        while (true)
        {
            try { Tick().GetAwaiter().GetResult(); }
            catch (Exception e) { Trouble(e.Message); }
            // Told the moment it's switched (v0.2.5.3), and closer looks while it isn't running yet; else every 10 s.
            Bell.WaitOne(Status == "Bluetooth: on" ? 10_000 : Proto.NowMs() - Interlocked.Read(ref _switchedAt) < 30_000 ? 1_500 : 5_000);
        }
    }, "beacon");

    static readonly AutoResetEvent Bell = new(false);
    static long _switchedAt; static Windows.Devices.Radios.Radio? _radio; static string _trouble = "";
    /// <summary>Plain words on the screen; what Windows said goes into the log, once.</summary>
    static void Trouble(string why) { Status = "Bluetooth: trying again…"; if (why != _trouble) { _trouble = why; Dbg.Log("beacon", "trouble: " + why); } }
    static void Watch(Windows.Devices.Radios.Radio r)
    {
        if (_radio != null) return;
        _radio = r;
        r.StateChanged += (s, _) =>
        {
            bool on = s.State == Windows.Devices.Radios.RadioState.On; Dbg.Log("beacon", $"Bluetooth was switched {(on ? "on" : "off")}");
            Interlocked.Exchange(ref _switchedAt, Proto.NowMs()); if (on) Status = "Bluetooth: starting…"; Bell.Set();
        };
    }
    /// <summary>A talk over Bluetooth that worked is a sign of life like a signal: while it's open a phone sends none (v0.2.5.3).</summary>
    static void Alive(Peer? p) { if (p?.Bt is { } b) p.Bt = b with { At = Proto.NowMs() }; }

    /// <summary>
    /// Bluetooth off: Windows lets Velox turn it on directly (no dialog), just in time, when a device is needed and
    /// can't be reached otherwise. At most once a minute; logs if Windows refuses.
    /// </summary>
    static long _btAskedAt;
    public static void EnsureBtOn()
    {
        if (Proto.NowMs() - _btAskedAt < 60_000) return;
        _btAskedAt = Proto.NowMs();
        try
        {
            var ad = BluetoothAdapter.GetDefaultAsync().AsTask().GetAwaiter().GetResult();
            var radio = ad?.GetRadioAsync().AsTask().GetAwaiter().GetResult();
            if (radio == null || radio.State == Windows.Devices.Radios.RadioState.On) return;
            var r = radio.SetStateAsync(Windows.Devices.Radios.RadioState.On).AsTask().GetAwaiter().GetResult();
            Dbg.Log("radio", $"Bluetooth was off: turning it on: {r}");
            if (r != Windows.Devices.Radios.RadioAccessStatus.Allowed) Node.Say("Bluetooth is off and Windows didn't let Velox turn it on: turn it on in Quick Settings");
        }
        catch (Exception e) { Dbg.Log("radio", "Bluetooth on: " + e.Message); }
    }

    static async Task Tick()
    {
        var ad = await BluetoothAdapter.GetDefaultAsync();
        if (ad == null) { Status = "This PC has no Bluetooth"; BtHint.Seen(false, false); return; }
        if (!ad.IsLowEnergySupported) { Status = "This PC's Bluetooth is too old for Velox (no Low Energy)"; return; }
        try
        {
            var radio = await ad.GetRadioAsync();
            if (radio != null) Watch(radio);
            if (radio != null) BtHint.Seen(true, radio.State == Windows.Devices.Radios.RadioState.On);
            if (radio != null && radio.State != Windows.Devices.Radios.RadioState.On) { Status = "Bluetooth is off (turn it on to find phones on any network)"; _payloadKey = ""; return; }
        }
        catch { }
        if (_watch == null)
        {
            _watch = new BluetoothLEAdvertisementWatcher { ScanningMode = BluetoothLEScanningMode.Active };
            _watch.Received += (_, a) => { try { OnReceived(a); } catch { } };
            _watch.Stopped += (_, _) => { _watch = null; };
            _watch.Start();
        }
        // The beacon first, the small service second: an older Bluetooth chip has few slots for signals, and the beacon is
        // what makes this PC findable (v0.2.3).
        await Advertise();
        if (_gatt == null && ad.IsPeripheralRoleSupported && (_pub?.Status == BluetoothLEAdvertisementPublisherStatus.Started || Proto.NowMs() - _pubAt > 8_000)) await StartGatt();
    }

    static byte[] IdBytes()
    {
        var hex = Node.MyId.Replace("-", "")[..8];
        return Enumerable.Range(0, 4).Select(i => Convert.ToByte(hex.Substring(i * 2, 2), 16)).ToArray();
    }

    static byte[] Utf8(string s, int max)
    {
        var b = Encoding.UTF8.GetBytes(s);
        while (b.Length > max && s.Length > 0) { s = s[..^1]; b = Encoding.UTF8.GetBytes(s); }
        return b;
    }

    static int MyRoutes()
    {
        int r = 0;
        if (Node.MyPaths().Any(x => x?.GetValue<string>() == "router")) r |= 1;
        if (Wlan.HasWifi()) r |= 4;
        return r;
    }

    static long _pubAt;
    static int _shownRoutes = -1, _nextRoutes = -1; static long _nextSince;
    static bool _pausedService;
    static long _roomAt;
    static int _fights;
    /// <summary>Velox's service has the slot for these 10 s: the signal is left alone.</summary>
    static volatile bool _serviceTurn;

    /// <summary>A test, a join, a link change or a transfer: every network hop would otherwise rebuild the beacon.</summary>
    static bool Hopping() => Race.Running || JoinWait.PeerId != null || Volatile.Read(ref Node.ActiveBulk) > 0 || Node.AllPeers().Any(p => p.ActiveRoute != null || p.Switching.Length > 0);

    static async Task Advertise()
    {
        if (_serviceTurn) return;
        // The packet says whether this PC is on a router. A change is only passed on once it has lasted 30 s with nothing
        // going on (v0.2.3): each hop off the router and back used to stop the beacon and make a new one, twice per test.
        int now = MyRoutes();
        if (_shownRoutes < 0 || _pub == null) _shownRoutes = now;
        else if (now != _shownRoutes)
        {
            if (now != _nextRoutes || Hopping()) { _nextRoutes = now; _nextSince = Proto.NowMs(); }
            else if (Proto.NowMs() - _nextSince > 30_000) _shownRoutes = now;
        }
        else _nextRoutes = -1;
        int routes = _shownRoutes;
        var key = $"{Node.MyName}|{routes}";
        // Leave a publisher alone while Windows is still starting it ("Created", "Waiting"): restarting it every 10 s
        // (as before) meant it never got to "Started". Only a stopped one, or a new name, makes a new one.
        if (_pub != null && key == _payloadKey)
        {
            var st = _pub.Status;
            if (st == BluetoothLEAdvertisementPublisherStatus.Started) { Status = "Bluetooth: on"; return; }
            if (st is BluetoothLEAdvertisementPublisherStatus.Created or BluetoothLEAdvertisementPublisherStatus.Waiting)
            {
                if (Proto.NowMs() - _pubAt < (_gatt != null && !_pausedService ? 15_000 : 60_000))
                {
                    Status = st == BluetoothLEAdvertisementPublisherStatus.Waiting ? "Bluetooth: trying again…" : "Bluetooth: starting…";
                    return;
                }
                // Our own small service may hold the slot: it makes room once, and the log says whether that was it.
                if (_gatt != null && !_pausedService)
                {
                    _pausedService = true; _pubAt = Proto.NowMs(); _roomAt = _pubAt;
                    try { _gatt.StopAdvertising(); Dbg.Log("beacon", "still waiting after 15 s: Velox's own Bluetooth service makes room"); } catch { }
                    // Windows starts the signal the moment there's room (v0.2.4: it was thrown away and made again right here,
                    // every 20 s for ever). The next round looks at it.
                    return;
                }
                Dbg.Log("beacon", $"still {st} after a minute: starting it again");
            }
        }
        if (_pub is { } old)
        {
            // The new one starts once the old one is really gone (3 s at most).
            try { old.Stop(); } catch { }
            for (int i = 0; i < 30 && old.Status is BluetoothLEAdvertisementPublisherStatus.Started or BluetoothLEAdvertisementPublisherStatus.Stopping or BluetoothLEAdvertisementPublisherStatus.Waiting; i++) await Task.Delay(100);
        }
        var data = new byte[] { 0x56, 0x58, 2, 2, (byte)routes }.Concat(IdBytes()).Concat(Utf8(Node.MyName, 14)).ToArray();
        var adv = new BluetoothLEAdvertisement();
        adv.ManufacturerData.Add(new BluetoothLEManufacturerData(Company, CryptographicBuffer.CreateFromByteArray(data)));
        _pub = new BluetoothLEAdvertisementPublisher(adv);
        _pub.StatusChanged += (_, a) =>
        {
            if (_fights == 0 || a.Error != BluetoothError.Success) Dbg.Log("beacon", $"Windows says: {a.Status}{(a.Error != BluetoothError.Success ? $" ({a.Error})" : "")}");
            if (a.Status == BluetoothLEAdvertisementPublisherStatus.Started)
            {
                Status = "Bluetooth: on";
                // This card has room for one of the two only: they take turns (see Turns), no fight over the slot (v0.2.4).
                if (_pausedService && _gatt != null && _fights++ == 0) { Dbg.Log("beacon", "on again: this Bluetooth card has room for the signal or Velox's service, not both. They take turns."); Turns(); }
            }
            else if (a.Status == BluetoothLEAdvertisementPublisherStatus.Aborted) { Trouble($"the signal stopped ({a.Error})"); _payloadKey = ""; }
        };
        _pub.Start();
        _pubAt = Proto.NowMs();
        _payloadKey = key;
        // No "Started" event comes while Windows is still waiting on the adapter: say so instead of "starting…".
        Status = _pub.Status switch
        {
            BluetoothLEAdvertisementPublisherStatus.Started => "Bluetooth: on",
            BluetoothLEAdvertisementPublisherStatus.Waiting => "Bluetooth: trying again…",
            BluetoothLEAdvertisementPublisherStatus.Aborted => "Bluetooth: trying again…",
            _ => Status
        };
        Dbg.Log("beacon", $"advertising: {_pub.Status}");
    }

    /// <summary>
    /// One slot for two (v0.2.4): the signal by default, Velox's service (a phone needs it to connect over Bluetooth) for
    /// 10 s of every 30. A phone keeps trying for longer than that.
    /// </summary>
    static void Turns() => Node.Bg(() =>
    {
        while (true)
        {
            Thread.Sleep(20_000);
            try
            {
                if (_gatt is not { } g || _pub is not { } pub || pub.Status != BluetoothLEAdvertisementPublisherStatus.Started) continue;
                _serviceTurn = true;
                pub.Stop(); Thread.Sleep(500);
                g.StartAdvertising(new GattServiceProviderAdvertisingParameters { IsConnectable = true, IsDiscoverable = true, ServiceData = CryptographicBuffer.CreateFromByteArray(new byte[] { 0x56, 0x58 }.Concat(IdBytes()).ToArray()) });
                Thread.Sleep(10_000);
                g.StopAdvertising(); Thread.Sleep(300);
                if (ReferenceEquals(pub, _pub)) { pub.Start(); _pubAt = Proto.NowMs(); }
            }
            catch (Exception e) { Dbg.Log("beacon", "turns: " + e.Message); _payloadKey = ""; }
            finally { _serviceTurn = false; }
        }
    }, "bt-turns");

    static void OnReceived(BluetoothLEAdvertisementReceivedEventArgs a)
    {
        foreach (var w in a.Advertisement.GetManufacturerDataByCompanyId(CompanyWifi))
        {
            CryptographicBuffer.CopyToByteArray(w.Data, out var wb);
            if (wb.Length >= 2 && wb[0] == 0x56 && wb[1] == 0x57) SsidByAddr[a.BluetoothAddress] = Encoding.UTF8.GetString(wb, 2, wb.Length - 2);
        }
        foreach (var m in a.Advertisement.GetManufacturerDataByCompanyId(Company))
        {
            CryptographicBuffer.CopyToByteArray(m.Data, out var b);
            if (b.Length < 9 || b[0] != 0x56 || b[1] != 0x58) continue;
            var prefix = Convert.ToHexString(b, 5, 4).ToLowerInvariant();
            if (Node.MyId.Replace("-", "").StartsWith(prefix)) return;
            var plat = b[3] == 2 ? "windows" : "android";
            var name = Encoding.UTF8.GetString(b, 9, b.Length - 9);
            var seen = new BeaconSeen(Proto.NowMs(), a.BluetoothAddress, plat, b[4], prefix, name,
                SsidByAddr.TryGetValue(a.BluetoothAddress, out var s) ? s : "", b[2]);
            var p = Node.AllPeers().FirstOrDefault(x => !x.Id.StartsWith("bt-") && x.Id.Replace("-", "").StartsWith(prefix))
                    ?? Node.PeerFor("bt-" + prefix);
            bool was = p.BtShown;
            p.Bt = seen;
            if (p.Id.StartsWith("bt-")) { p.Name = name; p.Plat = plat; }
            if (!was) Node.Publish();
        }
    }

    public static string Describe(Peer p)
    {
        var b = p.Bt;
        if (b == null) return "";
        var parts = new List<string>
        {
            b.Ssid.Length > 0 ? $"on Wi-Fi {b.Ssid}" : (b.Routes & 1) != 0 ? "on a Wi-Fi network" : "no Wi-Fi network"
        };
        if ((b.Routes & 8) != 0) parts.Add("hotspot on");
        return string.Join(" · ", parts);
    }

    // ---------------- GATT server: a phone asks this PC to start its hotspot ----------------
    static async Task StartGatt()
    {
        var r = await GattServiceProvider.CreateAsync(Service);
        if (r.Error != BluetoothError.Success) { Dbg.Log("beacon", $"no Bluetooth service: {r.Error}"); return; }
        var prov = r.ServiceProvider;
        var cr = await prov.Service.CreateCharacteristicAsync(Ctrl, new GattLocalCharacteristicParameters
        {
            CharacteristicProperties = GattCharacteristicProperties.Read | GattCharacteristicProperties.Write,
            ReadProtectionLevel = GattProtectionLevel.Plain,
            WriteProtectionLevel = GattProtectionLevel.Plain,
        });
        if (cr.Error != BluetoothError.Success) return;
        var ch = cr.Characteristic;
        ch.WriteRequested += async (_, a) =>
        {
            var def = a.GetDeferral();
            try
            {
                var req = await a.GetRequestAsync();
                CryptographicBuffer.CopyToByteArray(req.Value, out var v);
                if (req.Option == GattWriteOption.WriteWithResponse) req.Respond();
                if (v is { Length: > 0 }) OnWrite(a.Session.DeviceId.Id, v);
            }
            catch { }
            finally { def.Complete(); }
        };
        ch.ReadRequested += async (_, a) =>
        {
            var def = a.GetDeferral();
            try
            {
                var req = await a.GetRequestAsync();
                var all = Sessions.TryGetValue(a.Session.DeviceId.Id, out var x) && x.Out is { } o ? o
                    : Encoding.UTF8.GetBytes(Proto.Obj(("id", Node.MyId), ("name", Node.MyName), ("v", 2)).ToJsonString());
                int off = (int)Math.Min(req.Offset, (uint)all.Length);
                req.RespondWithValue(CryptographicBuffer.CreateFromByteArray(all[off..]));
            }
            catch { }
            finally { def.Complete(); }
        };
        // The connectable advert carries our id too, so a phone can match it to the beacon.
        try
        {
            prov.StartAdvertising(new GattServiceProviderAdvertisingParameters
            {
                IsConnectable = true, IsDiscoverable = true,
                ServiceData = CryptographicBuffer.CreateFromByteArray(new byte[] { 0x56, 0x58 }.Concat(IdBytes()).ToArray())
            });
        }
        catch
        {
            prov.StartAdvertising(new GattServiceProviderAdvertisingParameters { IsConnectable = true, IsDiscoverable = true });
        }
        _gatt = prov;
    }

    /// <summary>One caller, from its promise to its last request.</summary>
    sealed class Session
    {
        public readonly Meeting M = new(); public byte[] Promise = Array.Empty<byte>(), Pub = Array.Empty<byte>();
        public readonly List<byte> Buf = new(); public Crypto.Met? Met;
        public string Id = ""; public volatile bool Open; public int N; public long At = Proto.NowMs();
        /// <summary>What a read gives; made once, so a long read in pieces stays one answer.</summary>
        public volatile byte[]? Out;
        public readonly Dictionary<string, string?[]> Texts = new();
        public void Answer(JsonObject j) { if (Met is { } m) Out = Crypto.Join(new[] { Boxed }, Crypto.Seal(m.Key, Encoding.UTF8.GetBytes(j.ToJsonString()), "answer")); }
    }
    static readonly ConcurrentDictionary<string, Session> Sessions = new();
    static readonly BlockingCollection<Action> Work = new();
    static int _working;

    static void OnWrite(string key, byte[] v)
    {
        if (Interlocked.Exchange(ref _working, 1) == 0) Node.Bg(() => { foreach (var w in Work.GetConsumingEnumerable()) try { w(); } catch (Exception e) { Dbg.Log("bt", e.Message); } }, "bt-work");
        foreach (var old in Sessions.Where(x => Proto.NowMs() - x.Value.At > 600_000).ToList()) Sessions.TryRemove(old.Key, out _);
        if (v[0] != Part)
        {
            // An older Velox: its talk isn't locked, so it gets no password any more.
            Sessions[key] = new Session { Out = Encoding.UTF8.GetBytes(Proto.Obj(("error", "update Velox on this device to 0.2.4 or newer: older ones can't lock what goes over Bluetooth")).ToJsonString()) };
            Dbg.Log("bt", "an older Velox asked over Bluetooth: told to update"); return;
        }
        if (v.Length < 2) return;
        Sessions.TryGetValue(key, out var s);
        if (v.Length == 35 && v[2] == Key1 && (s == null || s.Buf.Count == 0)) Sessions[key] = s = new Session();
        if (s == null) return;
        s.At = Proto.NowMs(); s.Buf.AddRange(v.AsSpan(2).ToArray());
        if (v[1] != 0) { if (s.Buf.Count > 16_000) Sessions.TryRemove(key, out _); return; }
        var d = s.Buf.ToArray(); s.Buf.Clear();
        Work.Add(() => OnPiece(key, s, d));
    }

    static void OnPiece(string key, Session s, byte[] d)
    {
        if (d[0] == Key1)
        {
            s.Promise = d[1..33]; var me = s.M.Side;
            s.Out = Crypto.Join(new[] { Me }, me.All, Keys.Sign(Crypto.Signed(me, s.Promise)));
        }
        else if (d[0] == Key2)
        {
            if (d.Length < 146 || s.Promise.Length != 32) { Sessions.TryRemove(key, out _); return; }
            var them = new Crypto.Side(d[1..65], d[65..129], d[129..145]);
            if (!them.Commit.AsSpan().SequenceEqual(s.Promise) || !Crypto.Verify(them.Pub, Crypto.Signed(them, s.M.Side.Commit), d[145..])) { Dbg.Log("bt", "somebody couldn't prove who it is: ignored"); Sessions.TryRemove(key, out _); return; }
            s.Pub = them.Pub; s.Met = Crypto.Meet(s.M.Side, s.M.Eph, them);
            s.Answer(Proto.Obj(("s", "ready")));
        }
        else if (d[0] == Box && s.Met is { } met && Crypto.Open(met.Key, d[1..], "ask") is { } b)
        {
            var j = JsonNode.Parse(b)!.AsObject();
            if (Proto.I(j, "n") <= s.N) return;
            s.N = Proto.I(j, "n"); OnAsk(s, j);
        }
    }

    /// <summary>A locked request from a device that proved its key.</summary>
    static void OnAsk(Session s, JsonObject j)
    {
        var op = Proto.S(j, "op");
        if (op == "hi")
        {
            s.Id = Proto.S(j, "id"); if (s.Id.Length == 0 || s.Id == Node.MyId) return;
            if (Proto.B(j, "forgot")) Trust.Dropped(s.Id);
            var a = Trust.OverBluetooth(s.Id, Proto.S(j, "name"), Proto.S(j, "plat"), s.Pub, s.Met!.Code, x => { s.Open = x == "open"; s.Answer(Proto.Obj(("s", x))); });
            s.Open = a == "open"; s.Answer(Proto.Obj(("s", a))); Node.Publish();
            return;
        }
        if (!s.Open) { s.Answer(Proto.Obj(("s", "no"))); return; }
        var p = Node.PeerFor(s.Id); Dbg.With(p); Alive(p);
        // It hears this PC but can't reach it: this PC calls instead.
        if (op == "call") { var ip = Proto.S(j, "ip"); if (ip.Length > 0 && p.Control == null) { Dbg.Log("bt", $"{p.Name} can't reach this PC over the router: calling it at {ip}"); p.DialFails = 0; Node.Dial(p, ip); } }
        else if (op == "smart")
        {
            // The phone asks us to link: pref 0 = we pick, 1 = hotspot, 2 = Wi-Fi Direct.
            int pref = Proto.I(j, "pref");
            if (pref != 0) p.ManualRoute = pref == 2 ? "direct" : "hotspot";
            if ((pref == 1 ? "hotspot" : pref == 2 ? "direct" : RouteSwitch.ChooseBt(p)) == "direct")
            {
                s.Answer(Proto.Obj(("do", "direct")));
                Node.Bg(() => { Thread.Sleep(2500); ConnectToPhone(p); }, "bt-direct");
            }
            else StartHotspotFor(s);
        }
        else if (op == "msg")
        {
            // A message, in pieces.
            var id = Proto.S(j, "id"); int of = Proto.I(j, "of"), i = Proto.I(j, "i"); if (of is < 1 or > 2000) return;
            if (!s.Texts.TryGetValue(id, out var a)) s.Texts[id] = a = new string?[of];
            if (i >= 0 && i < a.Length) a[i] = Proto.S(j, "text");
            if (a.Any(x => x == null)) return;
            s.Texts.Remove(id);
            if (!Ui.Get(() => p.Events.OfType<TextItem>().Any(x => x.Id == id), false)) { p.Add(new TextItem(false, string.Concat(a)) { Id = id }); Dbg.Log("bt", $"a message from {p.Name} came over Bluetooth"); }
            s.Answer(Proto.Obj(("got", id)));
        }
    }

    static void StartHotspotFor(Session s)
    {
        s.Answer(Proto.Obj(("wait", true)));
        Node.Say("A phone asked over Bluetooth for the PC hotspot…");
        Node.Bg(() =>
        {
            var (ssid, pass) = Hotspot.Credentials();
            var hr = Hotspot.StartAsync(ssid, pass, x => Node.Say(x)).GetAwaiter().GetResult();
            s.Answer(hr.Error != null ? Proto.Obj(("error", hr.Error))
                : Proto.Obj(("ssid", hr.Ssid), ("pass", hr.Pass), ("ip", "192.168.137.1"), ("id", Node.MyId), ("name", Node.MyName)));
            if (hr.Error == null)
            {
                HotspotForBt = true;
                // If the phone never connects, turn it off again after 2 minutes.
                Thread.Sleep(120_000);
                if (HotspotForBt) { HotspotForBt = false; if (!Node.AllPeers().Any(p => p.ActiveRoute == "hotspot")) Hotspot.StopAsync().GetAwaiter().GetResult(); }
            }
        }, "bt-hotspot");
    }

    // ---------------- GATT client: this PC asks a phone ----------------
    /// <summary>A locked talk with a phone over Bluetooth, once both know who the other is and it has accepted this PC.</summary>
    sealed class Talk : IDisposable
    {
        public BluetoothLEDevice Dev = null!; public GattDeviceService? Svc; public GattCharacteristic Ch = null!;
        public Crypto.Met Met = null!; public Peer P = null!; int _n;
        int _free;
        public void Dispose() { try { Svc?.Dispose(); } catch { } try { Dev?.Dispose(); } catch { } if (Interlocked.Exchange(ref _free, 1) == 0) Line.Release(); }
        public byte[] Read()
        {
            var rr = Ch.ReadValueAsync(BluetoothCacheMode.Uncached).AsTask().GetAwaiter().GetResult();
            if (rr.Status != GattCommunicationStatus.Success) return Array.Empty<byte>();
            CryptographicBuffer.CopyToByteArray(rr.Value, out var v); return v ?? Array.Empty<byte>();
        }
        /// <summary>Any length, in pieces that fit one packet each.</summary>
        public void Write(byte[] b)
        {
            for (int i = 0; i < b.Length;)
            {
                int n = Math.Min(180, b.Length - i);
                var ws = Ch.WriteValueAsync(CryptographicBuffer.CreateFromByteArray(Crypto.Join(new[] { Part, (byte)(i + n < b.Length ? 1 : 0) }, b[i..(i + n)])), GattWriteOption.WriteWithResponse).AsTask().GetAwaiter().GetResult();
                if (ws != GattCommunicationStatus.Success) throw new IOException($"the phone refused the request ({ws})");
                i += n;
            }
        }
        public void Ask(JsonObject j) { j["n"] = ++_n; Write(Crypto.Join(new[] { Box }, Crypto.Seal(Met.Key, Encoding.UTF8.GetBytes(j.ToJsonString()), "ask"))); }
        public JsonObject? Answer() { var b = Read(); if (b.Length > 0) Alive(P); return b.Length == 0 || b[0] != Boxed || Crypto.Open(Met.Key, b[1..], "answer") is not { } o ? null : JsonNode.Parse(o) as JsonObject; }
    }

    const string Older = "update Velox on {0} to 0.2.4 or newer first: what goes over Bluetooth is locked now";

    /// <summary>
    /// One talk at a time (v0.2.5.3). Two at once run over the same Bluetooth connection, and the other side takes the second for
    /// the first: both ended in "couldn't prove who it is", and the caller waited three minutes.
    /// </summary>
    static readonly SemaphoreSlim Line = new(1, 1);
    static Talk OpenTalk(Peer p, string what)
    {
        if (!Line.Wait(what == "calling back" ? 1_000 : 45_000)) throw new IOException("Bluetooth is busy with another talk");
        var l = new Talk();
        try { return Open(l, p, what); } catch { l.Dispose(); throw; }
    }

    /// <summary>Calls the phone over Bluetooth, proves who this PC is, checks who it is there, and waits until it's accepted.</summary>
    static Talk Open(Talk l, Peer p, string what)
    {
        var b = p.Bt ?? throw new IOException($"{p.Name} isn't seen over Bluetooth right now");
        if (b.Ver == 1) throw new IOException(string.Format(Older, p.Name));
        var dev = BluetoothLEDevice.FromBluetoothAddressAsync(b.Address, BluetoothAddressType.Random).AsTask().GetAwaiter().GetResult()
                  ?? BluetoothLEDevice.FromBluetoothAddressAsync(b.Address).AsTask().GetAwaiter().GetResult()
                  ?? throw new IOException("could not reach the phone over Bluetooth");
        l.Dev = dev;
        {
            var sr = dev.GetGattServicesForUuidAsync(Service, BluetoothCacheMode.Uncached).AsTask().GetAwaiter().GetResult();
            l.Svc = sr.Services.FirstOrDefault() ?? throw new IOException("Velox service not found on the phone (is Velox open?)");
            var cr = l.Svc.GetCharacteristicsForUuidAsync(Ctrl, BluetoothCacheMode.Uncached).AsTask().GetAwaiter().GetResult();
            l.Ch = cr.Characteristics.FirstOrDefault() ?? throw new IOException("Velox control not found on the phone");
            JsonObject who; try { who = JsonNode.Parse(l.Read())!.AsObject(); } catch { throw new IOException($"{p.Name} didn't say who it is"); }
            var id = Proto.S(who, "id");
            if (id.Length == 0) throw new IOException($"{p.Name} didn't say who it is");
            if (Proto.I(who, "v") < 2) throw new IOException(string.Format(Older, p.Name));
            var m = new Meeting(); var me = m.Side;
            l.Write(Crypto.Join(new[] { Key1 }, me.Commit));
            var a = Array.Empty<byte>();
            for (long until = Proto.NowMs() + 8_000; Proto.NowMs() < until; Thread.Sleep(80)) { a = l.Read(); if (a.Length > 145 && a[0] == Me) break; }
            if (a.Length <= 145 || a[0] != Me) throw new IOException($"{p.Name} didn't answer over Bluetooth");
            var them = new Crypto.Side(a[1..65], a[65..129], a[129..145]);
            if (!Crypto.Verify(them.Pub, Crypto.Signed(them, me.Commit), a[145..])) throw new IOException($"{p.Name} couldn't prove who it is");
            l.Write(Crypto.Join(new[] { Key2 }, me.All, Keys.Sign(Crypto.Signed(me, them.Commit))));
            l.Met = Crypto.Meet(me, m.Eph, them);
            bool owes = Trust.Owes(id);
            if (Trust.Calling(id, p.Name, them.Pub) is { } wrong) throw new IOException(wrong);
            l.P = Node.PeerFor(id); l.P.Name = p.Name; l.P.Plat = b.Plat; if (!ReferenceEquals(l.P, p)) l.P.Bt = p.Bt;
            var hi = Proto.Obj(("op", "hi"), ("id", Node.MyId), ("name", Node.MyName), ("plat", "windows"), ("what", what)); if (owes) hi["forgot"] = true;
            l.Ask(hi);
            bool said = false; long heard = Proto.NowMs();
            for (long until = Proto.NowMs() + 180_000; Proto.NowMs() < until && !Budget.Stopped; Thread.Sleep(said ? 700 : 120))
            {
                var ans = l.Answer(); if (ans != null) heard = Proto.NowMs();
                // It doesn't know this talk any more: a new one, not three minutes of asking.
                else if (Proto.NowMs() - heard > 10_000) throw new IOException($"{p.Name} lost the thread over Bluetooth");
                switch (Proto.S(ans ?? new(), "s"))
                {
                    case "open": Trust.Paid(id); return l;
                    case "no": throw new IOException($"{p.Name} said not now");
                    case "asked": Budget.Hold(); if (!said) { said = true; p.Add(new InfoItem($"Waiting for {p.Name} to accept · code {l.Met.Code}", true)); } break;
                }
            }
            throw new IOException($"{p.Name} didn't accept in time");
        }
    }

    /// <summary>"I hear you, but I can't reach you: call me at [ip]."</summary>
    public static string AskToCall(Peer p, string ip)
    {
        try
        {
            using var t = OpenTalk(p, "calling back"); t.Ask(Proto.Obj(("op", "call"), ("ip", ip)));
            // It says what came of it (v0.2.5): its own Android may have refused.
            var w = "";
            for (long end = Proto.NowMs() + 6_000; Proto.NowMs() < end && w.Length == 0 && p.Control == null;) { w = t.Answer() is { } a ? Proto.S(a, "called") : ""; if (w.Length == 0) Thread.Sleep(300); }
            if (w.Length > 0) Dbg.Log("bt", $"{p.Name} called: {w}");
            return w;
        }
        catch (Exception e) { Dbg.Log("bt", $"asking {p.Name} to call: {e.Message}"); return ""; }
    }

    /// <summary>About 1200 characters each, and never through the middle of an emoji.</summary>
    static List<string> Pieces(string s)
    {
        var l = new List<string>(); int i = 0;
        while (i < s.Length) { int n = Math.Min(1200, s.Length - i); if (i + n < s.Length && char.IsHighSurrogate(s[i + n - 1])) n--; l.Add(s.Substring(i, n)); i += n; }
        if (l.Count == 0) l.Add(""); return l;
    }

    /// <summary>Waiting messages over Bluetooth, locked (v0.2.4): no link is made for a message. False: it didn't work.</summary>
    public static bool SendMessages(Peer p)
    {
        var all = Ui.Get(() => p.Events.OfType<TextItem>().Where(t => t.Mine && t.Pending).ToList(), new List<TextItem>()); if (all.Count == 0) return true;
        try
        {
            long t0 = Proto.NowMs();
            using var t = OpenTalk(p, "a message");
            foreach (var e in all)
            {
                var parts = Pieces(e.Text);
                for (int i = 0; i < parts.Count; i++) t.Ask(Proto.Obj(("op", "msg"), ("id", e.Id), ("i", i), ("of", parts.Count), ("text", parts[i])));
                bool got = false;
                for (long until = Proto.NowMs() + 10_000; Proto.NowMs() < until && !got;) { got = Proto.S(t.Answer() ?? new(), "got") == e.Id; if (!got) Thread.Sleep(150); }
                if (!got) throw new IOException("no word that it arrived");
                Ui.Run(() => e.Pending = false);
            }
            History.Changed(p); Dbg.Log("bt", $"{all.Count} message{(all.Count == 1 ? "" : "s")} to {p.Name} over Bluetooth in {(Proto.NowMs() - t0) / 1000.0:0.0} s");
            return true;
        }
        catch (Exception e) { Dbg.Log("bt", $"messages to {p.Name} over Bluetooth: {e.Message}"); return false; }
    }

    /// <summary>Connects with the phone the best way (hotspot first; Wi-Fi Direct if it's clearly faster or the hotspot fails).</summary>
    public static bool ConnectSmart(Peer p)
    {
        if (RouteSwitch.ChooseBt(p) == "direct") return ConnectToPhone(p) || LinkHotspot(p);
        return LinkHotspot(p) || ConnectToPhone(p);
    }

    /// <summary>
    /// Starts this PC's hotspot and sends its name and password to the phone over Bluetooth (the phone just joins;
    /// it doesn't have to connect back). Waits until the phone is connected.
    /// </summary>
    public static bool LinkHotspot(Peer p, int ms = 45_000)
    {
        p.Add(new InfoItem($"Starting the PC hotspot and sending its details to {p.Name} over Bluetooth (the PC keeps its internet)…"));
        try
        {
            var (ssid, pass) = Hotspot.Credentials();
            var hr = Hotspot.StartAsync(ssid, pass, s => Node.Say(s)).GetAwaiter().GetResult();
            if (hr.Error != null) { p.Add(new InfoItem(hr.Error)); return false; }
            HotspotForBt = true;
            using (var t = OpenTalk(p, "a connection"))
            {
                t.Ask(Proto.Obj(("op", "join"), ("ssid", hr.Ssid), ("pass", hr.Pass)));
                for (int i = 0; i < 20 && Proto.S(t.Answer() ?? new(), "s") != "ok"; i++) Thread.Sleep(150);      // it has it; the phone does the rest
            }
            // Inside a test or setup, its time limit counts too: a leg the test gave up on must stop here, not keep
            // waiting while the next route is set up (seen: the hotspot and Wi-Fi Direct set up at once).
            var end = Proto.NowMs() + (Budget.Active ? Budget.Cap(ms) : ms);
            while (Proto.NowMs() < end && !(Budget.Active && Budget.Over))
            {
                var real = Node.AllPeers().FirstOrDefault(x => x.ActiveRoute == "hotspot" && x.Control != null &&
                    (x.Id == p.Id || (p.Bt != null && x.Id.Replace("-", "").StartsWith(p.Bt.Prefix))));
                if (real != null)
                {
                    if (!ReferenceEquals(real, p)) Ui.Run(() => Redirect?.Invoke(p.Id, real.Id));
                    return true;
                }
                Thread.Sleep(500);
            }
            if (!(Budget.Active && Budget.Stopped)) p.Add(new InfoItem($"The phone didn't join the hotspot within {ms / 1000} s"));
            HotspotForBt = false;
            if (!Node.AllPeers().Any(x => x.ActiveRoute == "hotspot")) Hotspot.StopAsync().GetAwaiter().GetResult();
            return false;
        }
        catch (Exception e) { p.Add(new InfoItem("Bluetooth connect (hotspot) failed: " + e.Message)); return false; }
    }

    /// <summary>Asks the phone (over Bluetooth) for a Wi-Fi Direct group and joins it.</summary>
    public static bool ConnectToPhone(Peer p)
    {
        var b = p.Bt;
        if (b == null) return false;
        // Joining needs the Wi-Fi radio: on first (it was the missing step when Wi-Fi had been switched off).
        if (Hotspot.EnsureRadio(m => p.Add(new InfoItem(m))) is { } bad) { RouteSwitch.LastFail = bad; p.Add(new InfoItem($"{p.Name}'s hotspot: {bad}")); return false; }
        RouteSwitch.Step = "asking the phone over Bluetooth for its group";
        p.Add(new InfoItem($"Asking {p.Name} over Bluetooth to open its hotspot…"));
        try
        {
            using var link = OpenTalk(p, "a connection");
            link.Ask(Proto.Obj(("op", "direct"), ("wpa2", true)));      // plain WPA2: a PC joins as ordinary Wi-Fi
            JsonObject j = new();
            var end = Proto.NowMs() + 45_000;
            // Skip and the countdown stop this road too.
            while (Proto.NowMs() < end && !Budget.Over)
            {
                j = link.Answer() ?? new JsonObject();
                if (Proto.S(j, "t").Length > 0) break;
                // Back on the router meanwhile (v0.2.5.5): nobody waits for Bluetooth any longer.
                if (p.Control is { } back && Proto.RouteOf(back.C.RemoteIp) == "router") throw new IOException($"{p.Name} is back on the router, so it isn't needed any more");
                Thread.Sleep(500);
            }
            if (Proto.S(j, "t") == "p2p_failed") throw new IOException(Proto.S(j, "reason"));
            if (Proto.S(j, "t") != "p2p_ready") throw new IOException("the phone did not create a group in time");
            var real = Proto.S(j, "id").Length > 0 ? Node.PeerFor(Proto.S(j, "id")) : p;
            real.Name = Proto.S(j, "name", p.Name); real.Plat = "android"; real.Bt = p.Bt;
            if (!ReferenceEquals(real, p)) Ui.Run(() => Redirect?.Invoke(p.Id, real.Id));
            string ssid = Proto.S(j, "ssid"), pass = Proto.S(j, "pass"), gip = Proto.S(j, "ip", "192.168.49.1");
            var restore = Wlan.Home();
            real.Add(new InfoItem($"Joining {ssid} (the PC leaves its Wi-Fi while connected)…"));
            Proto.Learn(gip, "direct");
            RouteSwitch.Step = "joining the group";
            if (Budget.Over) throw new IOException("skipped");
            if (Wlan.JoinPhone(ssid, pass, gip, Budget.Cap(40_000)) == null) { Wlan.Leave(ssid, restore); throw new IOException(Wlan.LastError.Length > 0 ? Wlan.LastError : "this PC could not join the group"); }
            Thread.Sleep(1000);
            RouteSwitch.AdoptBt(real, "direct", gip, ssid, restore);
            Node.Dial(real, gip);
            bool ok = Node.AwaitControl(real, 10_000);
            if (ok) real.Add(new InfoItem($"Connected over {real.Name}'s hotspot (set up over Bluetooth)"));
            Node.Publish();
            return ok;
        }
        catch (Exception e) { p.Add(new InfoItem($"Connecting over {p.Name}'s hotspot (asked over Bluetooth) failed: " + e.Message)); return false; }
    }
}

