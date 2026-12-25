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
    const byte OpHotspot = 1, OpDirect = 2, OpJoinMe = 3, OpJoinCreds = 4, OpSmart = 5, OpEnd = 7;

    static BluetoothLEAdvertisementPublisher? _pub;
    static BluetoothLEAdvertisementWatcher? _watch;
    static GattServiceProvider? _gatt;
    static string _payloadKey = "";
    static readonly ConcurrentDictionary<ulong, string> SsidByAddr = new();
    static readonly ConcurrentDictionary<string, byte[]> Responses = new();
    public static volatile string Status = "Bluetooth beacon: starting…";
    /// <summary>Set while a hotspot started over Bluetooth waits for the phone to connect.</summary>
    public static volatile bool HotspotForBt;
    public static event Action<string, string>? Redirect;

    public static void Start() => Node.Bg(() =>
    {
        while (true)
        {
            try { Tick().GetAwaiter().GetResult(); }
            catch (Exception e) { Status = "Bluetooth beacon: " + e.Message; }
            Thread.Sleep(10_000);
        }
    }, "beacon");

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
        if (ad == null) { Status = "Bluetooth beacon: no Bluetooth adapter"; return; }
        if (!ad.IsLowEnergySupported) { Status = "Bluetooth beacon: this adapter has no Bluetooth LE"; return; }
        try
        {
            var radio = await ad.GetRadioAsync();
            if (radio != null && radio.State != Windows.Devices.Radios.RadioState.On) { Status = "Bluetooth beacon: Bluetooth is off (turn it on to find phones on any network)"; _payloadKey = ""; return; }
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
            if (st == BluetoothLEAdvertisementPublisherStatus.Started) { Status = "Bluetooth beacon: on"; return; }
            if (st is BluetoothLEAdvertisementPublisherStatus.Created or BluetoothLEAdvertisementPublisherStatus.Waiting)
            {
                if (Proto.NowMs() - _pubAt < (_gatt != null && !_pausedService ? 15_000 : 60_000))
                {
                    Status = st == BluetoothLEAdvertisementPublisherStatus.Waiting ? "Bluetooth: busy, trying again" : "Bluetooth: starting…";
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
        var data = new byte[] { 0x56, 0x58, 1, 2, (byte)routes }.Concat(IdBytes()).Concat(Utf8(Node.MyName, 14)).ToArray();
        var adv = new BluetoothLEAdvertisement();
        adv.ManufacturerData.Add(new BluetoothLEManufacturerData(Company, CryptographicBuffer.CreateFromByteArray(data)));
        _pub = new BluetoothLEAdvertisementPublisher(adv);
        _pub.StatusChanged += (_, a) =>
        {
            if (_fights == 0 || a.Error != BluetoothError.Success) Dbg.Log("beacon", $"Windows says: {a.Status}{(a.Error != BluetoothError.Success ? $" ({a.Error})" : "")}");
            if (a.Status == BluetoothLEAdvertisementPublisherStatus.Started)
            {
                Status = "Bluetooth beacon: on";
                // This card has room for one of the two only: they take turns (see Turns), no fight over the slot (v0.2.4).
                if (_pausedService && _gatt != null && _fights++ == 0) { Dbg.Log("beacon", "on again: this Bluetooth card has room for the signal or Velox's service, not both. They take turns."); Turns(); }
            }
            else if (a.Status == BluetoothLEAdvertisementPublisherStatus.Aborted) { Status = $"Bluetooth beacon: stopped ({a.Error}). Is Bluetooth on?"; _payloadKey = ""; }
        };
        _pub.Start();
        _pubAt = Proto.NowMs();
        _payloadKey = key;
        // No "Started" event comes while Windows is still waiting on the adapter: say so instead of "starting…".
        Status = _pub.Status switch
        {
            BluetoothLEAdvertisementPublisherStatus.Started => "Bluetooth beacon: on",
            BluetoothLEAdvertisementPublisherStatus.Waiting => "Bluetooth: busy, trying again",
            BluetoothLEAdvertisementPublisherStatus.Aborted => "Bluetooth beacon: stopped. Is Bluetooth on?",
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
                SsidByAddr.TryGetValue(a.BluetoothAddress, out var s) ? s : "");
            var p = Node.AllPeers().FirstOrDefault(x => !x.Id.StartsWith("bt-") && x.Id.Replace("-", "").StartsWith(prefix))
                    ?? Node.PeerFor("bt-" + prefix);
            bool was = p.BtNearby;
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
        if (r.Error != BluetoothError.Success) { Status = $"Bluetooth beacon: GATT unavailable ({r.Error})"; return; }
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
                var who = a.Session.DeviceId.Id;
                if (v != null && v.Length > 0 && v[0] == OpHotspot) StartHotspotFor(who);
                else if (v != null && v.Length >= 5 && v[0] == OpSmart)
                {
                    // The phone asks us to link: pref 0 = we pick, 1 = hotspot, 2 = Wi-Fi Direct.
                    var prefix = Convert.ToHexString(v, 1, 4).ToLowerInvariant();
                    int pref = v.Length >= 6 ? v[5] : 0;
                    var p = Node.AllPeers().FirstOrDefault(x => x.Id.Replace("-", "").StartsWith(prefix) && !x.Id.StartsWith("bt-"))
                            ?? Node.AllPeers().FirstOrDefault(x => x.Id == "bt-" + prefix);
                    if (p != null && pref != 0) p.ManualRoute = pref == 2 ? "direct" : "hotspot";
                    string pick = pref == 1 ? "hotspot" : pref == 2 ? "direct" : p != null ? RouteSwitch.ChooseBt(p) : "hotspot";
                    if (p != null && pick == "direct")
                    {
                        Responses[who] = Encoding.UTF8.GetBytes("{\"do\":\"direct\"}");
                        Node.Bg(() => { Thread.Sleep(2500); ConnectToPhone(p); }, "bt-direct");
                    }
                    else StartHotspotFor(who);
                }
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
                var all = Responses.TryGetValue(a.Session.DeviceId.Id, out var x) ? x
                    : Encoding.UTF8.GetBytes(Proto.Obj(("id", Node.MyId), ("name", Node.MyName)).ToJsonString());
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

    static void StartHotspotFor(string who)
    {
        Responses[who] = Encoding.UTF8.GetBytes("{\"wait\":true}");
        Node.Say("A phone asked over Bluetooth for the PC hotspot…");
        Node.Bg(() =>
        {
            var (ssid, pass) = Hotspot.Credentials();
            var hr = Hotspot.StartAsync(ssid, pass, s => Node.Say(s)).GetAwaiter().GetResult();
            var j = hr.Error != null
                ? Proto.Obj(("error", hr.Error))
                : Proto.Obj(("ssid", hr.Ssid), ("pass", hr.Pass), ("ip", "192.168.137.1"), ("id", Node.MyId), ("name", Node.MyName));
            Responses[who] = Encoding.UTF8.GetBytes(j.ToJsonString());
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
    sealed class PhoneLink : IDisposable
    {
        public BluetoothLEDevice Dev = null!; public GattDeviceService Svc = null!; public GattCharacteristic Ch = null!;
        public void Dispose() { try { Svc?.Dispose(); } catch { } try { Dev?.Dispose(); } catch { } }
    }

    static PhoneLink OpenPhone(Peer p, byte[] request)
    {
        var b = p.Bt ?? throw new IOException($"{p.Name} isn't seen over Bluetooth right now");
        var dev = BluetoothLEDevice.FromBluetoothAddressAsync(b.Address, BluetoothAddressType.Random).AsTask().GetAwaiter().GetResult()
                  ?? BluetoothLEDevice.FromBluetoothAddressAsync(b.Address).AsTask().GetAwaiter().GetResult()
                  ?? throw new IOException("could not reach the phone over Bluetooth");
        var l = new PhoneLink { Dev = dev };
        try
        {
            var sr = dev.GetGattServicesForUuidAsync(Service, BluetoothCacheMode.Uncached).AsTask().GetAwaiter().GetResult();
            l.Svc = sr.Services.FirstOrDefault() ?? throw new IOException("Velox service not found on the phone (is Velox open?)");
            var cr = l.Svc.GetCharacteristicsForUuidAsync(Ctrl, BluetoothCacheMode.Uncached).AsTask().GetAwaiter().GetResult();
            l.Ch = cr.Characteristics.FirstOrDefault() ?? throw new IOException("Velox control not found on the phone");
            var ws = l.Ch.WriteValueAsync(CryptographicBuffer.CreateFromByteArray(request), GattWriteOption.WriteWithResponse).AsTask().GetAwaiter().GetResult();
            if (ws != GattCommunicationStatus.Success) throw new IOException($"the phone refused the request ({ws})");
            return l;
        }
        catch { l.Dispose(); throw; }
    }

    /// <summary>Waiting messages over Bluetooth, locked (v0.2.4). False: it didn't work.</summary>
    public static bool SendMessages(Peer p) => false;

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
            var payload = new[] { OpJoinCreds }.Concat(IdBytes()).Concat(Encoding.UTF8.GetBytes(hr.Ssid)).Append((byte)0)
                .Concat(Encoding.UTF8.GetBytes(hr.Pass)).ToArray();
            using (OpenPhone(p, payload)) { }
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
        if (Hotspot.EnsureRadio(m => p.Add(new InfoItem(m))) is { } bad) { RouteSwitch.LastFail = bad; p.Add(new InfoItem($"Wi-Fi Direct: {bad}")); return false; }
        RouteSwitch.Step = "asking the phone over Bluetooth for its group";
        p.Add(new InfoItem($"Asking {p.Name} over Bluetooth to create a Wi-Fi Direct group…"));
        try
        {
            using var link = OpenPhone(p, new byte[] { OpDirect, 1 });      // 1: plain WPA2, a PC joins as ordinary Wi-Fi
            var ch = link.Ch;
            JsonObject j = new();
            var end = Proto.NowMs() + 45_000;
            // Skip and the countdown stop this road too.
            while (Proto.NowMs() < end && !Budget.Over)
            {
                var rr = ch.ReadValueAsync(BluetoothCacheMode.Uncached).AsTask().GetAwaiter().GetResult();
                if (rr.Status == GattCommunicationStatus.Success)
                {
                    CryptographicBuffer.CopyToByteArray(rr.Value, out var v);
                    try { j = JsonNode.Parse(v)!.AsObject(); } catch { j = Proto.Obj(("wait", true)); }
                    if (!Proto.B(j, "wait")) break;
                }
                Thread.Sleep(1000);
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
            if (!Wlan.Join(ssid, pass) || Wlan.WaitForIp(Proto.Net(gip), Budget.Cap(25_000), () => Wlan.Join(ssid, pass)) == null) { Wlan.Leave(ssid, restore); throw new IOException(Wlan.LastError.Length > 0 ? Wlan.LastError : "this PC could not join the group"); }
            Thread.Sleep(1000);
            RouteSwitch.AdoptBt(real, "direct", gip, ssid, restore);
            Node.Dial(real, gip);
            bool ok = Node.AwaitControl(real, 10_000);
            if (ok) real.Add(new InfoItem("Connected over Wi-Fi Direct (set up over Bluetooth)"));
            Node.Publish();
            return ok;
        }
        catch (Exception e) { p.Add(new InfoItem("Bluetooth connect (Wi-Fi Direct) failed: " + e.Message)); return false; }
    }
}

