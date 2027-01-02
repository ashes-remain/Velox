using System.Collections.Concurrent;
using System.Net.Sockets;
using System.Text.Json.Nodes;
using Windows.Devices.Enumeration;
using Windows.Devices.WiFiDirect;
using Windows.Security.Credentials;

namespace Velox.Core;

/// <summary>
/// Real Wi-Fi Direct with a PC (v0.2.5.6, being tested): with a phone and with another PC, each one hosting. Not to be confused with "direct", which
/// on a PC is a phone's network joined as ordinary Wi-Fi, a hotspot. Everything about it is in this file and in Wfd.kt, behind one switch
/// in the settings; off on one of the two is enough, and then nothing here runs. Its key is "wfd". Auto knows nothing about it:
/// its numbers go into the result and the log and nowhere else.
/// How it works: both stay on their router, and the messages travel over it. One hosts a group, the other joins it. A join as
/// ordinary Wi-Fi doesn't count here: that would be the hotspot again.
/// </summary>
public static class Wfd
{
    public const string Key = "wfd";
    /// <summary>What it's called between the devices, in a test's lines (see LiveTest.Named). On every screen: "Wi-Fi Direct".</summary>
    public const string Wire = "P2P";

    public static bool On { get => Settings.GetBool("wfd_on", true); set => Settings.SetBool("wfd_on", value); }
    /// <summary>Both have it, and it's on on both.</summary>
    public static bool With(Peer? p) => p != null && On && p.HasWfd && Wlan.HasWifi();

    public const string New = "being tested · Auto doesn't use it yet";
    static readonly ConcurrentDictionary<string, TaskCompletionSource<JsonObject>> Asked = new();
    static long _no = Proto.NowMs();
    static void Say(string s) => Dbg.Log("wfd", s);
    static string Sec(long ms) => (ms / 1000.0).ToString("0.0", System.Globalization.CultureInfo.InvariantCulture) + " s";

    // ---------------- the link that's open ----------------
    /// <summary>The one open link: with whom, who hosts, both addresses. <see cref="Lead"/>: this PC made it and closes it.</summary>
    sealed class Link
    {
        public Peer Peer = null!; public bool WeHost, Lead; public string Mine = "", Theirs = "", How = ""; public long No, AskedAt, UpAt;
        public bool Question;      // somebody had to answer a question of Windows' or Android's
    }
    static volatile Link? _link;
    static readonly object Gate = new();
    public static bool Busy => _link != null || _pub != null || _dev != null;
    public static bool Open(Peer p) => _link is { } l && ReferenceEquals(l.Peer, p);

    // ---------------- Windows' part ----------------
    static WiFiDirectAdvertisementPublisher? _pub;
    static WiFiDirectConnectionListener? _lis;
    static WiFiDirectDevice? _dev;
    static volatile string _pairing = "";

    /// <summary>Waits for something Windows does, the test's clock and Stop included. A call that never comes back is left behind.</summary>
    static T Wait<T>(Task<T> t, int ms, string what)
    {
        long end = Proto.NowMs() + ms;
        while (!t.IsCompleted)
        {
            if (Budget.Stopped) throw new OutOfTimeException("stopped");
            if (Proto.NowMs() > end) { t.ContinueWith(x => { _ = x.Exception; }, TaskContinuationOptions.OnlyOnFaulted); throw new IOException($"{what} didn't finish in {ms / 1000} s"); }
            Budget.Progress(); try { t.Wait(200); } catch { }
        }
        if (t.IsFaulted) { var e = t.Exception!.GetBaseException(); throw new IOException($"{what}: {e.Message.Trim()} (0x{e.HResult:X8})"); }
        return t.Result;
    }
    /// <summary>Windows wants these calls from the window's thread: only from there it can ask something.</summary>
    static Task<T> OnUi<T>(Func<Task<T>> f) => System.Windows.Application.Current is { } a ? a.Dispatcher.InvokeAsync(f).Task.Unwrap() : f();

    /// <summary>
    /// Opens a group on this PC. For a phone it has a name and a password of its own (both returned), and nobody has to pair; another PC finds it by
    /// this PC's name and pairs, which Windows wants without them.
    /// </summary>
    static (string ssid, string pass) HostGroup(bool phone)
    {
        var pub = new WiFiDirectAdvertisementPublisher(); _pub = pub;
        pub.Advertisement.IsAutonomousGroupOwnerEnabled = true;
        pub.Advertisement.ListenStateDiscoverability = WiFiDirectAdvertisementListenStateDiscoverability.Intensive;
        _named = phone;
        if (phone)
        {
            // Windows calls these "legacy settings", because ordinary Wi-Fi could use them too. The phone joins with Android's Wi-Fi Direct.
            pub.Advertisement.LegacySettings.IsEnabled = true;
            pub.Advertisement.LegacySettings.Ssid = "DIRECT-vx-" + Rand(6, "ABCDEFGHJKLMNPQRSTUVWXYZ23456789");
            pub.Advertisement.LegacySettings.Passphrase = new PasswordCredential { Password = Rand(12, "abcdefghijkmnpqrstuvwxyz23456789") };
        }
        var up = new TaskCompletionSource<string>(TaskCreationOptions.RunContinuationsAsynchronously); long t0 = Proto.NowMs();
        pub.StatusChanged += (s, e) =>
        {
            Say($"group: {e.Status}{(e.Error == WiFiDirectError.Success ? "" : $" ({e.Error})")} after {Sec(Proto.NowMs() - t0)}");
            if (e.Status == WiFiDirectAdvertisementPublisherStatus.Started) up.TrySetResult("");
            else if (e.Status == WiFiDirectAdvertisementPublisherStatus.Aborted) up.TrySetResult(e.Error switch
            {
                WiFiDirectError.RadioNotAvailable => "Windows says the Wi-Fi card isn't available for it", WiFiDirectError.ResourceInUse => "Windows says something else uses it", _ => "Windows ended it" + (up.Task.IsCompleted ? "" : " at once")
            });
        };
        var lis = new WiFiDirectConnectionListener(); _lis = lis;
        lis.ConnectionRequested += OnRequest;
        pub.Start();
        var why = Wait(up.Task, 12_000, "opening the group");
        if (why.Length > 0) { Stuck = true; throw new IOException(why + Only5()); }
        var l = pub.Advertisement.LegacySettings;
        return phone ? (l.Ssid, l.Passphrase.Password) : ("", "");
    }
    /// <summary>A card set to 5 GHz only can't be found by others: named when hosting is refused (seen on an Intel card).</summary>
    static string Only5()
    {
        var b = WifiCard.Known().FirstOrDefault(x => x.Hardware)?.Band ?? ""; var v = b[(b.LastIndexOf(": ") + 1)..].ToLowerInvariant().Replace(" ", "");
        return (v.Contains("5ghz") || v.Contains("5.2ghz") || v.Contains("802.11a")) && !v.Contains("2.4") && !v.Contains('b') && !v.Contains("dual") && !v.Contains("prefer") ? "; its Wi-Fi card is set to 5 GHz only" : "";
    }
    static volatile bool _named;
    static volatile TaskCompletionSource<WiFiDirectDevice>? _arrived;

    /// <summary>Somebody joins this PC's group: Windows wants to be told yes, else it throws them out.</summary>
    static async void OnRequest(WiFiDirectConnectionListener s, WiFiDirectConnectionRequestedEventArgs a)
    {
        var got = _arrived; long t0 = Proto.NowMs();
        try
        {
            using var r = a.GetConnectionRequest(); var di = r.DeviceInformation;
            Say($"\"{di.Name}\" wants to join · paired: {di.Pairing?.IsPaired} · can pair: {di.Pairing?.CanPair}");
            var d = await OnUi(async () =>
            {
                bool pair = di.Pairing is { IsPaired: false, CanPair: true };
                if (pair && !_named) { await Pair(di, 14); pair = false; }
                try { return await WiFiDirectDevice.FromIdAsync(di.Id); }
                catch (Exception e) when (pair) { Say($"without pairing: {e.Message.Trim()} (0x{e.HResult:X8}); now with it"); await Pair(di, 14); return await WiFiDirectDevice.FromIdAsync(di.Id); }
            });
            if (d == null) { Say("Windows gave no device for it"); return; }
            Say($"\"{di.Name}\" is in after {Sec(Proto.NowMs() - t0)} · {Pairs(d)}");
            Take(d); got?.TrySetResult(d);
        }
        catch (Exception e) { Say($"letting it in: {e.Message.Trim()} (0x{e.HResult:X8})"); got?.TrySetException(e); }
    }
    static void Take(WiFiDirectDevice d) { var old = _dev; _dev = d; if (old != null && !ReferenceEquals(old, d)) try { old.Dispose(); } catch { } d.ConnectionStatusChanged += (x, _) => { try { Say($"Windows: {x.ConnectionStatus}"); if (x.ConnectionStatus == WiFiDirectConnectionStatus.Disconnected && ReferenceEquals(_dev, x)) Gone(); } catch { } }; }
    static string Pairs(WiFiDirectDevice d) { try { return string.Join(", ", d.GetConnectionEndpointPairs().Select(x => $"{x.LocalHostName} → {x.RemoteHostName}")); } catch (Exception e) { return e.Message; } }
    static (string mine, string theirs) Ips(WiFiDirectDevice d)
    {
        try { foreach (var x in d.GetConnectionEndpointPairs()) if (x.RemoteHostName?.CanonicalName is { } r && r.Count(c => c == '.') == 3) return (x.LocalHostName?.CanonicalName ?? "", r); } catch { }
        return ("", "");
    }

    /// <summary>Velox answers Windows' pairing question itself. [intent]: 15 wants to host, 0 wants to join.</summary>
    static async Task Pair(DeviceInformation di, int intent)
    {
        var cp = new WiFiDirectConnectionParameters { GroupOwnerIntent = (short)intent, PreferredPairingProcedure = intent > 7 ? WiFiDirectPairingProcedure.GroupOwnerNegotiation : WiFiDirectPairingProcedure.Invitation };
        cp.PreferenceOrderedConfigurationMethods.Clear(); cp.PreferenceOrderedConfigurationMethods.Add(WiFiDirectConfigurationMethod.PushButton);
        var c = di.Pairing.Custom; long t0 = Proto.NowMs();
        void Ask(DeviceInformationCustomPairing s, DevicePairingRequestedEventArgs e)
        {
            Say($"pairing question: {e.PairingKind}{(e.Pin?.Length > 0 ? " with a PIN" : "")}: answered by Velox");
            if (e.PairingKind == DevicePairingKinds.ProvidePin) return;       // nobody here knows it: it ends as a failure, with its reason
            e.Accept();
        }
        c.PairingRequested += Ask;
        try
        {
            var r = await c.PairAsync(DevicePairingKinds.ConfirmOnly | DevicePairingKinds.DisplayPin | DevicePairingKinds.ConfirmPinMatch, DevicePairingProtectionLevel.Default, cp);
            _pairing = r.Status.ToString(); Say($"pairing with \"{di.Name}\": {r.Status} after {Sec(Proto.NowMs() - t0)}");
            if (r.Status is not (DevicePairingResultStatus.Paired or DevicePairingResultStatus.AlreadyPaired)) throw new IOException($"Windows couldn't pair with it ({r.Status})");
        }
        finally { c.PairingRequested -= Ask; }
    }

    /// <summary>Joins the group of the device called [name] (its Wi-Fi Direct name; [mac] its address, when it says it).</summary>
    static WiFiDirectDevice JoinGroup(string name, string mac, string ssid, int ms)
    {
        long t0 = Proto.NowMs(), end = t0 + ms; string M(string s) => new string(s.Where(char.IsLetterOrDigit).ToArray()).ToLowerInvariant();
        var found = new TaskCompletionSource<DeviceInformation>(TaskCreationOptions.RunContinuationsAsynchronously); var seen = new ConcurrentDictionary<string, string>();
        bool Is(DeviceInformation d) => d.Name.Length > 0 && (string.Equals(d.Name, name, StringComparison.OrdinalIgnoreCase) || string.Equals(d.Name, ssid, StringComparison.OrdinalIgnoreCase)) || mac.Length > 0 && M(d.Id).Contains(M(mac));
        var w = DeviceInformation.CreateWatcher(WiFiDirectDevice.GetDeviceSelector(WiFiDirectDeviceSelectorType.AssociationEndpoint), new[] { "System.Devices.WiFiDirect.InformationElements" });
        void Look(DeviceInformation d) { if (seen.TryAdd(d.Id, d.Name)) Say($"in sight after {Sec(Proto.NowMs() - t0)}: {(Is(d) ? $"\"{d.Name}\" · paired: {d.Pairing?.IsPaired} · that's it" : "another device")}"); if (Is(d)) found.TrySetResult(d); }
        w.Added += (_, d) => Look(d); w.Updated += (_, _) => { }; w.Removed += (_, _) => { }; w.EnumerationCompleted += (_, _) => { };
        DeviceInformation di; bool ended = false; WiFiDirectAdvertisementPublisher? show = null;
        // Looking works only for one that shows itself too (Windows' own sample does the same).
        if (_pub == null) try { var me = new WiFiDirectAdvertisementPublisher(); me.Advertisement.ListenStateDiscoverability = WiFiDirectAdvertisementListenStateDiscoverability.Normal; me.StatusChanged += (_, e) => { Say($"showing itself: {e.Status}{(e.Error == WiFiDirectError.Success ? "" : $" ({e.Error})")}"); if (e.Status == WiFiDirectAdvertisementPublisherStatus.Aborted) ended = true; }; show = _pub = me; me.Start(); } catch (Exception e) { Say("showing itself: " + e.Message); }
        try { w.Start(); di = Wait(found.Task, Math.Min(ms, 30_000), $"looking for \"{name}\""); }
        catch (IOException) when (!found.Task.IsCompleted) 
        {
            // Who else is in sight is nobody's business in a message: the number stands in the log.
            Say($"not in sight; {seen.Count} other device{(seen.Count == 1 ? "" : "s")}{(ended ? "; Windows ended its own showing at once" : "")}"); if (ended && seen.IsEmpty) Stuck = true;
            throw new IOException($"{Node.MyName} couldn't find it over Wi-Fi Direct");
        }
        finally { try { w.Stop(); } catch { } }
        bool was = di.Pairing?.IsPaired == true;
        var d = Wait(OnUi(async () =>
        {
            if (!was && di.Pairing is { CanPair: true }) await Pair(di, 0); else Say(was ? "paired before: no question" : "Windows says it can't be paired: connecting without it");
            return await WiFiDirectDevice.FromIdAsync(di.Id, new WiFiDirectConnectionParameters { GroupOwnerIntent = 0 });
        }), (int)Math.Max(5_000, end - Proto.NowMs()), "joining") ?? throw new IOException("Windows gave no device for it");
        Take(d); Say($"connected after {Sec(Proto.NowMs() - t0)} · {Pairs(d)}"); Stuck = false;
        // Joined: nobody else has to find this PC now. Showing itself went on through the whole link until 0.2.5.7 (v0.2.5.8).
        if (show != null && ReferenceEquals(_pub, show)) { _pub = null; try { show.Stop(); } catch (Exception e) { Say("stop showing itself: " + e.Message); } }
        return d;
    }
    static string Rand(int n, string from) => new(Enumerable.Range(0, n).Select(_ => from[System.Security.Cryptography.RandomNumberGenerator.GetInt32(from.Length)]).ToArray());

    // ---------------- what has to be as it was afterwards ----------------
    static string? _wifiWas;
    /// <summary>Windows' own Mobile Hotspot uses the same part of the card. It's closed for this, and opened again after it, also when Velox was closed in the middle.</summary>
    static void Aside()
    {
        Interlocked.Increment(ref _homeNo); _wifiWas = Wlan.Current()?.Profile; Say("Wi-Fi adapters: " + WifiCard.Line());
        if (_wifiWas == null && !Lan.HasCable() && Settings.Get("home_wifi").Length > 0)
        {
            long t0 = Proto.NowMs(); while (Wlan.Current() == null && Proto.NowMs() - t0 < 10_000 && !Budget.Stopped) Thread.Sleep(250);
            _wifiWas = Wlan.Current()?.Profile; Say(_wifiWas != null ? $"home on the router after {Sec(Proto.NowMs() - t0)}" : "no router after 10 s: going on");
        }
        if (!Hotspot.AnyOn()) return;
        // A hotspot you opened yourself is never closed for this (v0.2.5.8).
        if (Hotspot.Really && !Hotspot.OursOn) throw new IOException($"{Node.MyName}'s own Mobile Hotspot is on, and Wi-Fi Direct needs the same part of the card. Switch it off first");
        if (!Hotspot.Really) return;
        Say("closing Velox's hotspot first");
        try { Hotspot.StopAsync().Wait(40_000); } catch (Exception e) { Say(e.Message); }
        if (Hotspot.Really) throw new IOException("Windows doesn't close its hotspot, so nothing new was started on top of it");
        Say("after the hotspot, Wi-Fi adapters: " + WifiCard.Line());
    }
    static void Back()
    {
        try
        {
            if (Settings.Get("wfd_hs") == "1")
            {
                Settings.Set("wfd_hs", ""); var ok = Hotspot.OpenYours();
                Say(ok ? "your own Mobile Hotspot is on again" : "your own Mobile Hotspot couldn't be opened again: switch it on in Windows' settings");
            }
            if (_wifiWas is { Length: > 0 } w0 && !Lan.HasCable() && !WifiCard.Busy) Home(w0);
            if (_wifiWas is { Length: > 0 } was && !Lan.HasCable() && Wlan.Current()?.Profile != was) { Say($"this PC isn't on {was} any more: going back"); Wlan.GoHome(was); }
        }
        catch (Exception e) { Say("putting things back: " + e.Message); }
        _wifiWas = null;
    }

    static int _homeNo;
    /// <summary>Some cards lose the router a few seconds after the group is closed (35 s seen): looked after for 40 s (v0.2.5.8).</summary>
    static void Home(string was)
    {
        int no = Interlocked.Increment(ref _homeNo);
        Node.Bg(() =>
        {
            int off = 0;
            for (int i = 0; i < 40; i++)
            {
                Thread.Sleep(1_000); if (Volatile.Read(ref _homeNo) != no || WifiCard.Busy || Lan.HasCable() || Node.AllPeers().Any(p => p.ActiveRoute != null)) return;
                off = Wlan.Current() == null ? off + 1 : 0;
                if (off >= 2) { Say("off the router after closing: going back"); Wlan.GoHome(was); return; }
            }
        }, "wfd-home");
    }

    /// <summary>At the start of Velox: what a crash in the middle left behind, and one line that says whether this is on.</summary>
    public static void Start()
    {
        Say($"real Wi-Fi Direct with a PC is {(On ? "on" : "off")} (settings)");
        if (Settings.Get("wfd_hs") == "1") Node.Bg(() => { Thread.Sleep(3000); if (!Busy) Back(); }, "wfd-back");
    }

    /// <summary>Closes this PC's own part. Never throws, never hangs.</summary>
    static void Shut()
    {
        var t = Task.Run(() =>
        {
            var d = _dev; _dev = null; try { d?.Dispose(); } catch { }
            var l = _lis; _lis = null; if (l != null) try { l.ConnectionRequested -= OnRequest; } catch { }
            var p = _pub; _pub = null; try { p?.Stop(); } catch { }
            Thread.Sleep(600); Lan.Clear();
        });
        _stuck = !t.Wait(8_000); if (_stuck) Say("Windows doesn't answer to closing it: left alone");
        Proto.Unlearn(Key);
        foreach (var q in Node.AllPeers()) { q.Addrs.TryRemove(Key, out _); q.Seen.TryRemove(Key, out _); }
        Back();
    }

    // ---------------- making and closing the link: the PC that leads ----------------
    /// <summary>What an older Velox saw besides is left out: a stranger's TV has no place in a message.</summary>
    static string Plain(string s) => System.Text.RegularExpressions.Regex.Replace(s, @" ?\((?:found|in sight): [^)]*\)", "");
    static JsonObject? AskIt(Peer p, JsonObject j, int ms)
    {
        long no = Interlocked.Increment(ref _no); j["no"] = no; var t = Asked["" + no] = new(TaskCreationOptions.RunContinuationsAsynchronously);
        try
        {
            if (!Node.AwaitControl(p, 10_000) || !Node.SendSure(p, j)) return null;
            for (long end = Proto.NowMs() + ms; !t.Task.IsCompleted && Proto.NowMs() < end;) { if (Budget.Stopped) throw new OutOfTimeException("stopped"); Budget.Progress(); try { t.Task.Wait(200); } catch { } }
            return t.Task.IsCompletedSuccessfully ? t.Task.Result : null;
        }
        finally { Asked.TryRemove("" + no, out _); }
    }

    /// <summary>One way: [weHost] this PC opens the group and [p] joins, or the other way round. Throws with the exact reason.</summary>
    static Link Make(Peer p, bool weHost)
    {
        var l = new Link { Peer = p, WeHost = weHost, Lead = true, AskedAt = Proto.NowMs(), No = Interlocked.Increment(ref _no) }; _pairing = "";
        Aside(); _link = l;
        if (weHost)
        {
            var arrive = _arrived = new(TaskCreationOptions.RunContinuationsAsynchronously);
            var (ssid, pass) = HostGroup(p.Plat != "windows"); l.AskedAt = Proto.NowMs();
            Say($"{Node.MyName} hosts {(ssid.Length > 0 ? ssid : $"as \"{Environment.MachineName}\"")}; {p.Name} joins");
            var r = AskIt(p, Proto.Obj(("t", "wfd_join"), ("link", l.No), ("ssid", ssid), ("pass", pass), ("dev", Environment.MachineName), ("ms", 60_000)), 70_000);
            if (r == null) throw new IOException($"{p.Name} didn't say whether it joined");
            foreach (var s in Lines(r)) Say($"{p.Name}: {s}");
            if (!Proto.B(r, "ok")) throw new IOException($"{Plain(Proto.S(r, "why", "couldn't join"))}");
            l.Theirs = Proto.S(r, "ip"); l.Mine = Proto.S(r, "gw"); l.How = Proto.S(r, "how"); l.Question = Proto.B(r, "asked"); p.LinkFreq = Proto.I(r, "freq");
            // Windows' own word about it, when it comes; the addresses can come from either.
            if (l.Theirs.Length == 0 || l.Mine.Length == 0) { try { var d = Wait(arrive.Task, 10_000, "Windows' word that it joined"); var (m, t) = Ips(d); if (l.Theirs.Length == 0) l.Theirs = t; if (l.Mine.Length == 0) l.Mine = m; } catch (IOException e) { Say(e.Message); } }
        }
        else
        {
            var r = AskIt(p, Proto.Obj(("t", "wfd_host"), ("link", l.No)), 35_000);
            if (r == null) throw new IOException($"{p.Name} didn't say whether its group is open");
            foreach (var s in Lines(r)) Say($"{p.Name}: {s}");
            if (!Proto.B(r, "ok")) throw new IOException($"{p.Name}: {Plain(Proto.S(r, "why", "couldn't open a group"))}");
            Say($"{p.Name} hosts {Proto.S(r, "ssid")}; this PC looks for \"{Proto.S(r, "dev")}\""); l.AskedAt = Proto.NowMs();
            var d = JoinGroup(Proto.S(r, "dev"), Proto.S(r, "mac"), Proto.S(r, "ssid"), 70_000);
            for (int i = 0; i < 40 && l.Theirs.Length == 0; i++) { (l.Mine, l.Theirs) = Ips(d); if (l.Theirs.Length == 0) { Budget.Progress(); Budget.Sleep(250); } }
            if (l.Theirs.Length == 0) l.Theirs = Proto.S(r, "ip");
            l.How = "pairing"; l.Question = _pairing.Length > 0; p.LinkFreq = Proto.I(r, "freq");
        }
        if (l.Theirs.Length == 0) throw new IOException("joined, but Windows says no address");
        l.UpAt = Proto.NowMs();
        // What it is counts, never its address: Windows may use the hotspot's numbers for it too.
        Proto.Learn(l.Theirs, Key);
        for (long end = Proto.NowMs() + 15_000; !Sender.Answers(l.Theirs);) { if (Proto.NowMs() > end || Budget.Stopped) throw new IOException($"joined ({l.Mine} → {l.Theirs}), but Velox on {p.Name} doesn't answer there"); Budget.Progress(); Budget.Sleep(500); }
        Say($"up {Sec(l.UpAt - l.AskedAt)} after asking, answered after {Sec(Proto.NowMs() - l.AskedAt)} · {l.Mine} → {l.Theirs}{(l.Question ? " · with a pairing question" : " · no question")}");
        return l;
    }
    static List<string> Lines(JsonObject r) => r["lines"] is JsonArray a ? a.Select(x => x?.GetValue<string>() ?? "").Where(x => x.Length > 0).ToList() : new();

    /// <summary>Closes the link on both, and puts back what was moved aside. Always runs to its end.</summary>
    static void Close(Peer p, bool tell = true)
    {
        lock (Gate)
        {
            var l = _link; _link = null;
            if (p.ActiveRoute == Key) { p.RouteIp = null; p.ActiveRoute = null; p.LinkHow = ""; p.LinkFreq = 0; Interlocked.Exchange(ref p.LostAt, 0); }
            if (tell && l != null)
            {
                long no = Interlocked.Increment(ref _no); var t = Asked["" + no] = new(TaskCreationOptions.RunContinuationsAsynchronously); long t0 = Proto.NowMs();
                Node.SendAny(p, Proto.Obj(("t", "wfd_end"), ("no", no), ("link", l.No)));
                bool said = false; try { said = t.Task.Wait(9_000); } catch { }
                Asked.TryRemove("" + no, out _); Say(said ? $"{p.Name} closed its part after {Sec(Proto.NowMs() - t0)}" : $"{p.Name} didn't say that its part is closed");
            }
            Shut(); Node.Publish();
        }
    }

    // ---------------- the four questions: router and internet, on both, idle and while it copies ----------------
    static (bool ok, long ms) Reach(string ip, int port, int ms = 2_500)
    {
        long t0 = Proto.NowMs();
        try { using var s = new Socket(AddressFamily.InterNetwork, SocketType.Stream, ProtocolType.Tcp); using var c = new CancellationTokenSource(ms); s.ConnectAsync(new System.Net.IPEndPoint(System.Net.IPAddress.Parse(ip), port), c.Token).AsTask().GetAwaiter().GetResult(); return (true, Proto.NowMs() - t0); }
        catch { return (false, Proto.NowMs() - t0); }
    }
    static (bool ok, long ms) Inet() { var a = Reach("1.1.1.1", 443); return a.ok ? a : Reach("8.8.8.8", 443); }
    sealed class Health { public bool MyNet, MyRouter, ItsNet, ItsRouter, Heard; public long MyMs, ItsMs; public bool All => MyNet && MyRouter && ItsNet && ItsRouter && Heard; }
    static Health Look(Peer p, string when)
    {
        var h = new Health(); var mine = Task.Run(Inet);
        h.MyRouter = Lan.HasCable() || Wlan.Current()?.Profile is { } w && (_wifiWas == null || w == _wifiWas);
        long no = Interlocked.Increment(ref _no); var t = Asked["" + no] = new(TaskCreationOptions.RunContinuationsAsynchronously);
        Node.SendAny(p, Proto.Obj(("t", "wfd_q"), ("no", no))); try { h.Heard = t.Task.Wait(9_000); } catch { }
        Asked.TryRemove("" + no, out _);
        if (h.Heard) { var r = t.Task.Result; h.ItsNet = Proto.B(r, "inet"); h.ItsRouter = Proto.B(r, "router"); h.ItsMs = Proto.L(r, "ms"); if (Proto.I(r, "freq") > 0) p.LinkFreq = Proto.I(r, "freq"); }
        try { mine.Wait(6_000); (h.MyNet, h.MyMs) = mine.Result; } catch { }
        string Y(bool ok, long ms) => ok ? $"yes ({ms} ms)" : "NO";
        Say($"{when}: {Node.MyName} · router {(h.MyRouter ? "yes" : "NO")} · internet {Y(h.MyNet, h.MyMs)} · {p.Name} · {(h.Heard ? $"router {(h.ItsRouter ? "yes" : "NO")} · internet {Y(h.ItsNet, h.ItsMs)}" : "didn't answer")}");
        return h;
    }
    static string Lost(Peer p, Health before, Health h)
    {
        var l = new List<string>();
        if (before.MyRouter && !h.MyRouter) l.Add($"{Node.MyName} left its router"); else if (before.MyNet && !h.MyNet) l.Add($"{Node.MyName} had no internet");
        if (!h.Heard) l.Add($"{p.Name} couldn't be asked over the router"); else if (before.ItsRouter && !h.ItsRouter) l.Add($"{p.Name} left its router"); else if (before.ItsNet && !h.ItsNet) l.Add($"{p.Name} had no internet");
        return string.Join(", ", l);
    }

    // ---------------- the test ----------------
    /// <summary>The Wi-Fi card and its driver: what decides whether this can work at all.</summary>
    public static string Card()
    {
        try
        {
            var ni = System.Net.NetworkInformation.NetworkInterface.GetAllNetworkInterfaces().FirstOrDefault(n => n.NetworkInterfaceType == System.Net.NetworkInformation.NetworkInterfaceType.Wireless80211 && !n.Description.Contains("Virtual"));
            if (ni == null) return "no Wi-Fi card in sight";
            using var cls = Microsoft.Win32.Registry.LocalMachine.OpenSubKey(@"SYSTEM\CurrentControlSet\Control\Class\{4d36e972-e325-11ce-bfc1-08002be10318}");
            foreach (var n in cls?.GetSubKeyNames() ?? Array.Empty<string>())
            {
                if (n.Length != 4) continue;
                using var k = cls!.OpenSubKey(n);
                if (string.Equals(k?.GetValue("NetCfgInstanceId") as string, ni.Id, StringComparison.OrdinalIgnoreCase)) return $"{ni.Description} · driver {k!.GetValue("DriverVersion")} of {k.GetValue("DriverDate")} by {k.GetValue("ProviderName")}";
            }
            return ni.Description;
        }
        catch (Exception e) { return e.Message; }
    }
    public static string Win() { try { using var k = Microsoft.Win32.Registry.LocalMachine.OpenSubKey(@"SOFTWARE\Microsoft\Windows NT\CurrentVersion"); return $"Windows {k?.GetValue("DisplayVersion")} build {k?.GetValue("CurrentBuild")}.{k?.GetValue("UBR")}"; } catch { return Environment.OSVersion.VersionString; } }

    /// <summary>
    /// The route "Wi-Fi Direct" of a test: this PC hosts, then the other one. Each way has its own time and its own clean-up, and one that
    /// fails or hangs never stops the next. [twice]: picked alone, each way runs a second time, which shows whether the pairing is remembered.
    /// </summary>
    public static JsonObject Test(Peer p, bool twice, Action<string> say)
    {
        var ways = new JsonArray(); JsonObject? best = null; double top = -1; var lastWhy = "";
        Say($"──── real Wi-Fi Direct with {p.Name} · {Card()} · {Win()} · {(Wlan.Current() is { } w ? $"on {w.Profile}, channel {w.Channel}" : Lan.HasCable() ? "on a cable" : "no router")}");
        var before = Look(p, "before");
        foreach (bool us in new[] { true, false })
        {
            var host = us ? Node.MyName : p.Name; JsonObject? way = null; var second = "";
            for (int k = 0; k < (twice ? 2 : 1) && !Budget.Stopped; k++)
            {
                say($"{Wire} · {host} hosts: {(k == 0 ? "setting up…" : "once more…")}");
                JsonObject e;
                try { e = Budget.Step(170_000, () => OneWay(p, us, before, say)); }
                catch (OutOfTimeException x) when (!Budget.Stopped) { e = Res(false, x.Message == "stalled" ? "nothing happened for 20 s" : "not in time"); }
                finally { try { Close(p); } catch (Exception x) { Say("closing: " + x.Message); } }
                Budget.Progress(); e["host"] = host; bool ok = Proto.B(e, "ok"); var why = Proto.S(e, "why");
                Say($"result, {host} hosts{(k > 0 ? ", second time" : "")}: {(ok ? $"{Node.MyName} → {p.Name} {Fmt.MB(Proto.D(e, "up"))} · back {Fmt.MB(Proto.D(e, "down"))} · {why}" : why)}");
                if (k > 0) second = ok ? $"second time {Proto.S(e, "joined")}{(Proto.B(e, "asked") ? ", asked again" : ", no question")}" : $"second time: {why}";
                if (way == null || ok && (!Proto.B(way, "ok") || FastMetric.Score(Proto.D(e, "up"), Proto.D(e, "down")) > FastMetric.Score(Proto.D(way, "up"), Proto.D(way, "down")))) way = e;
                Node.AwaitControl(p, 15_000); Budget.Sleep(1_500);
            }
            if (way == null) continue;
            if (second.Length > 0) way["why"] = Proto.S(way, "why") + " · " + second;
            bool good = Proto.B(way, "ok"); if (!good) lastWhy = Proto.S(way, "why");
            say(good ? $"{Wire} · {host} hosts: {Node.MyName} → {p.Name} {Fmt.MB(Proto.D(way, "up"))} · {p.Name} → {Node.MyName} {Fmt.MB(Proto.D(way, "down"))} · {Proto.S(way, "why")}" : $"{Wire} · {host} hosts: didn't work ({Proto.S(way, "why")})");
            ways.Add(way); double sc = good ? FastMetric.Score(Proto.D(way, "up"), Proto.D(way, "down")) : -1;
            if (sc > top) { top = sc; best = way; }
            if (good) Settings.Set("wfd_ok_" + p.Id, us ? "us" : "them");
        }
        var o = best == null ? Res(false, lastWhy.Length > 0 ? lastWhy : Budget.Stopped ? "stopped" : "didn't work") : (JsonObject)best.DeepClone();
        o["route"] = Key; o["note"] = Proto.S(o, "why"); o["rtt"] = -1; o["streams"] = 0; o["ways"] = ways;
        say(best == null ? $"{Wire}: didn't work ({Proto.S(o, "note")})" : $"{Wire} ({Proto.S(best, "host")} hosts): up {Fmt.MB(Proto.D(best, "up"))} / down {Fmt.MB(Proto.D(best, "down"))}");
        return o;
    }
    static JsonObject Res(bool ok, string why) => Proto.Obj(("ok", ok), ("up", 0.0), ("down", 0.0), ("why", why));

    static JsonObject OneWay(Peer p, bool us, Health before, Action<string> say)
    {
        try
        {
            var l = Make(p, us); var joined = Sec(l.UpAt - l.AskedAt);
            say($"{Wire} · {(us ? Node.MyName : p.Name)} hosts: joined in {joined}, measuring…");
            Budget.Sleep(1_000); var idle = Look(p, "joined, nothing running"); Budget.Progress();
            // Asked again while it copies, 5 s into each direction: one radio on two channels shares its time.
            Health? load1 = null, load2 = null; bool on = true;
            var t = Task.Run(() => { for (int i = 0; i < 50 && Volatile.Read(ref on); i++) Thread.Sleep(100); if (Volatile.Read(ref on)) load1 = Look(p, $"while {Node.MyName} sends"); for (int i = 0; i < 80 && Volatile.Read(ref on); i++) Thread.Sleep(100); if (Volatile.Read(ref on)) load2 = Look(p, $"while {p.Name} sends"); });
            (double up, double down, int n) m;
            try { m = Race.Measure(p, Key, l.Theirs, true); } finally { Volatile.Write(ref on, false); }
            try { t.Wait(10_000); } catch { }
            WifiCard.Measured(m.up, m.down);
            if (m.up <= 0 && m.down <= 0) return Res(false, Race.ThrownOut.Length > 0 ? Race.ThrownOut : "joined, but no data got through");
            var lost = new[] { Lost(p, before, idle), load1 == null ? "" : Lost(p, before, load1), load2 == null ? "" : Lost(p, before, load2) }.Where(x => x.Length > 0).Distinct().ToList();
            var kept = lost.Count == 0 ? before.All ? "both kept router and internet" : "nobody lost anything" : string.Join(", ", lost);
            var o = Race.Tag(Proto.Obj(("ok", true), ("up", m.up), ("down", m.down), ("joined", joined), ("asked", l.Question), ("tap", false),
                ("why", string.Join(" · ", new[] { $"joined in {joined}", l.Question ? "with a pairing question" : "", kept, Race.Band(p.LinkFreq) }.Where(x => x.Length > 0)))));
            return o;
        }
        catch (OutOfTimeException) { throw; }
        catch (Exception e) { Say("didn't work: " + e.Message); return Res(false, e.Message); }
    }

    // ---------------- picked by hand ----------------
    /// <summary>Who hosts, as picked by hand (v0.2.5.7): "us", "them", or "" when nobody said. A picked host is never changed by Velox.</summary>
    public static string Pick(Peer p) => Settings.Get("wfd_pick_" + p.Id) ?? "";
    public static void Want(Peer p, bool us, bool tell = true)
    {
        Settings.Set("wfd_pick_" + p.Id, us ? "us" : "them"); Say($"picked: {(us ? Node.MyName : p.Name)} hosts");
        if (tell) Node.SendAny(p, Proto.Obj(("t", "wfd_want"), ("me", us))); Node.Publish();
    }
    /// <summary>It's open, but the other one hosts than the one picked.</summary>
    public static bool OtherHost(Peer p) => p.ActiveRoute == Key && Pick(p) is { Length: > 0 } w && p.LinkHow is "wfd_us" or "wfd_them" && p.LinkHow != "wfd_" + w;
    /// <summary>"Wi-Fi Direct · SuperX hosts": the open one, else the picked one.</summary>
    public static string Label(Peer p) => (p.ActiveRoute == Key && p.LinkHow.StartsWith("wfd_") ? p.LinkHow[4..] : Pick(p)) is { Length: > 0 } w ? $"Wi-Fi Direct · {(w == "us" ? Node.MyName : p.Name)} hosts" : "Wi-Fi Direct";

    /// <summary>Everything of it is closed, for the restart of the card. False: Windows didn't answer to that.</summary>
    public static bool LetGo() { lock (Gate) { if (_link is { } l) Close(l.Peer); else if (Busy) Shut(); return !_stuck; } }
    /// <summary>Does Windows open a group at all? Opens one for a moment. "" yes, else why not.</summary>
    public static string CanOpen(Action? open = null)
    {
        lock (Gate)
        {
            if (Busy) return "";
            try { HostGroup(true); try { open?.Invoke(); } catch { } return ""; } catch (Exception e) { return e.Message; } finally { Shut(); }
        }
    }
    static readonly ConcurrentDictionary<string, byte> Unseen = new();
    static volatile bool _stuck;
    /// <summary>Windows ended a group or a search at once: the restart of the card is offered, never done by itself.</summary>
    public static volatile bool Stuck;

    /// <summary>Makes the link and keeps it, for files: the way that worked last time first. False: RouteSwitch.LastFail says why.</summary>
    public static bool Up(Peer p)
    {
        if (!With(p)) { RouteSwitch.LastFail = !On ? "it's switched off in the settings" : !p.HasWfd ? $"it's switched off on {p.Name}, or {p.Name} needs the update" : "this PC has no Wi-Fi card"; return false; }
        var pick = Pick(p); bool first = pick.Length > 0 ? pick == "us" : Settings.Get("wfd_ok_" + p.Id) != "them"; var why = "";
        // A host the other one couldn't even see isn't tried again with it until Velox starts anew; a picked one always is (v0.2.5.8).
        var ways = pick.Length > 0 ? new[] { first } : new[] { first, !first }; if (ways.Length > 1 && ways.Any(u => !Unseen.ContainsKey(p.Id + u))) ways = ways.Where(u => !Unseen.ContainsKey(p.Id + u)).ToArray();
        foreach (bool us in ways)
        {
            if (Budget.Stopped) break;
            RouteSwitch.Step = us ? $"{p.Name} joins {Node.MyName} directly" : $"{Node.MyName} joins {p.Name} directly";
            try
            {
                var l = Make(p, us);
                p.LinkHow = us ? "wfd_us" : "wfd_them"; p.RouteIp = l.Theirs; p.ActiveRoute = Key; Settings.Set("wfd_ok_" + p.Id, us ? "us" : "them"); Unseen.TryRemove(p.Id + us, out _);
                Node.Send(p, Proto.Obj(("t", "wfd_use"), ("ip", l.Mine), ("link", l.No), ("freq", p.LinkFreq)));
                p.Add(new InfoItem($"Now on Wi-Fi Direct ({(us ? Node.MyName : p.Name)} hosts)")); RouteSwitch.Adopt(p); Node.Publish();
                return true;
            }
            catch (Exception e) { why = e.Message; if (why.Contains("couldn't find")) Unseen[p.Id + us] = 0; Say($"{(us ? Node.MyName : p.Name)} hosting: {why}"); Close(p); }
        }
        RouteSwitch.LastFail = Budget.Stopped ? "skipped by you" : why;
        return false;
    }

    /// <summary>The link picked by hand is closed, from here.</summary>
    public static void Down(Peer p, bool say = true)
    {
        bool was = p.ActiveRoute == Key; if (!was && !Open(p)) return;
        Close(p); if (was && say) { p.Add(new InfoItem("Wi-Fi Direct closed; back on the router")); Dbg.Log("route", $"Wi-Fi Direct with {p.Name} closed"); }
        Node.Publish();
    }

    /// <summary>Windows says that the other one is gone: the link isn't used any more, and files go on over the router.</summary>
    static void Gone()
    {
        if (_link is not { } l || Race.Running) return;
        Node.Bg(() => { Thread.Sleep(1500); if (ReferenceEquals(_link, l) && l.Peer.ActiveRoute == Key) { l.Peer.Add(new InfoItem("Wi-Fi Direct ended")); Close(l.Peer); } }, "wfd-gone");
    }

    /// <summary>Everything of this is closed: before another route starts, and when Velox ends.</summary>
    public static void Clear() { if (!Busy) return; Say("closing what's left"); if (_link is { } l) Close(l.Peer); else Shut(); }

    // ---------------- the other side ----------------
    /// <summary>Messages of the PC that leads, and answers to this one's questions.</summary>
    public static void OnMessage(Peer p, JsonObject j)
    {
        var t = Proto.S(j, "t"); long no = Proto.L(j, "no");
        if (t == "wfd_on") { p.HasWfd = Proto.B(j, "on"); Say($"{p.Name}: {(p.HasWfd ? "on" : "off")}"); Node.Publish(); return; }
        if (t is "wfd_joined" or "wfd_hosting" or "wfd_a" or "wfd_ended") { if (Asked.TryGetValue("" + no, out var f)) f.TrySetResult(j); return; }
        if (!Trust.Accepted(p)) return;
        if (t == "wfd_want") { Want(p, !Proto.B(j, "me"), tell: false); return; }
        if (t == "wfd_q") { Node.Bg(() => { var (ok, ms) = Inet(); Node.SendAny(p, Proto.Obj(("t", "wfd_a"), ("no", no), ("inet", ok), ("ms", ms), ("router", Lan.HasCable() || Wlan.Current() != null), ("freq", 0))); }, "wfd-q"); return; }
        if (t == "wfd_end") { Node.Bg(() => { bool was = p.ActiveRoute == Key; Close(p, tell: false); if (was) p.Add(new InfoItem("Wi-Fi Direct closed; back on the router", true)); Node.SendAny(p, Proto.Obj(("t", "wfd_ended"), ("no", no))); }, "wfd-end"); return; }
        if (t == "wfd_use" && _link is { } u && ReferenceEquals(u.Peer, p))
        {
            var ip = Proto.S(j, "ip"); if (ip.Length == 0) ip = u.Theirs; if (ip.Length == 0) return;
            Proto.Learn(ip, Key); p.RouteIp = ip; p.LinkHow = u.WeHost ? "wfd_us" : "wfd_them"; p.ActiveRoute = Key; p.Add(new InfoItem($"Now on Wi-Fi Direct ({(u.WeHost ? Node.MyName : p.Name)} hosts)", true)); Node.Publish(); return;
        }
        if (t is not ("wfd_join" or "wfd_host")) return;
        Node.Bg(() =>
        {
            Dbg.With(p); JsonObject a;
            if (!On || !Wlan.HasWifi()) a = Proto.Obj(("ok", false), ("why", On ? "no Wi-Fi card" : "switched off in the settings"));
            else lock (Gate)
                try
                {
                    if (Busy) Shut(); Budget.Start(80_000); Aside(); var l = _link = new Link { Peer = p, WeHost = t == "wfd_host", No = Proto.L(j, "link"), AskedAt = Proto.NowMs() }; _pairing = "";
                    Say($"{p.Name} asks this PC to {(l.WeHost ? "host" : "join")} · {Card()} · {Win()}");
                    if (l.WeHost) { var (ssid, pass) = HostGroup(p.Plat != "windows"); a = Proto.Obj(("ok", true), ("ssid", ssid), ("pass", pass), ("dev", Environment.MachineName), ("ip", "")); }
                    else
                    {
                        var d = JoinGroup(Proto.S(j, "dev"), "", Proto.S(j, "ssid"), (int)Math.Max(20_000, Proto.L(j, "ms")));
                        for (int i = 0; i < 40 && l.Theirs.Length == 0; i++) { (l.Mine, l.Theirs) = Ips(d); if (l.Theirs.Length == 0) Thread.Sleep(250); }
                        if (l.Theirs.Length > 0) Proto.Learn(l.Theirs, Key);
                        a = Proto.Obj(("ok", l.Theirs.Length > 0), ("why", "joined, but Windows says no address"), ("ip", l.Mine), ("gw", l.Theirs), ("how", "pairing"), ("asked", _pairing.Length > 0));
                    }
                }
                catch (Exception e) { Say("didn't work: " + e.Message); a = Proto.Obj(("ok", false), ("why", e.Message)); _link = null; Shut(); }
                finally { Budget.Finish(); }
            a["t"] = t == "wfd_join" ? "wfd_joined" : "wfd_hosting"; a["no"] = no; a["lines"] = new JsonArray(JsonValue.Create(Card()), JsonValue.Create(Win()));
            Node.SendAny(p, a);
        }, "wfd-other");
    }

    /// <summary>The switch in the settings was moved: said to everybody, and an open link closes.</summary>
    public static void Switched()
    {
        Say($"switched {(On ? "on" : "off")} in the settings");
        if (!On) Node.Bg(Clear, "wfd-off");
        foreach (var p in Node.AllPeers()) { if (!On && p.ManualRoute == Key) p.ManualRoute = null; if (p.Control != null) Node.Send(p, Proto.Obj(("t", "wfd_on"), ("on", On && Wlan.HasWifi()))); }
        Node.Publish();
    }
}
