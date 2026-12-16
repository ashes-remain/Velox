using System.Diagnostics;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Security;
using System.Text.Json.Nodes;
using Windows.Foundation.Metadata;
using Windows.Networking.Connectivity;
using Windows.Networking.NetworkOperators;

namespace Velox.Core;

/// <summary>Wi-Fi details via the native WLAN API (language-independent).</summary>
public static class Wlan
{
    [DllImport("wlanapi.dll")] static extern int WlanOpenHandle(uint ver, IntPtr res, out uint neg, out IntPtr h);
    [DllImport("wlanapi.dll")] static extern int WlanCloseHandle(IntPtr h, IntPtr res);
    [DllImport("wlanapi.dll")] static extern int WlanEnumInterfaces(IntPtr h, IntPtr res, out IntPtr list);
    [DllImport("wlanapi.dll")] static extern int WlanQueryInterface(IntPtr h, ref Guid g, int op, IntPtr res, out int size, out IntPtr data, IntPtr type);
    [DllImport("wlanapi.dll")] static extern void WlanFreeMemory(IntPtr p);

    const int OpCurrentConnection = 7, OpChannel = 8;
    const int InfoSize = 16 + 512 + 4;

    public record Info(string Profile, int RxMbps, int TxMbps, int Channel, int Phy);

    public static Info? Current()
    {
        IntPtr h = IntPtr.Zero, list = IntPtr.Zero;
        try
        {
            if (WlanOpenHandle(2, IntPtr.Zero, out _, out h) != 0) return null;
            if (WlanEnumInterfaces(h, IntPtr.Zero, out list) != 0) return null;
            int count = Marshal.ReadInt32(list);
            for (int i = 0; i < count; i++)
            {
                IntPtr item = list + 8 + i * InfoSize;
                var g = Marshal.PtrToStructure<Guid>(item);
                int state = Marshal.ReadInt32(item + 16 + 512);
                if (state != 1) continue; // connected
                if (WlanQueryInterface(h, ref g, OpCurrentConnection, IntPtr.Zero, out _, out var data, IntPtr.Zero) != 0) continue;
                try
                {
                    string profile = Marshal.PtrToStringUni(data + 8) ?? "";
                    int phy = Marshal.ReadInt32(data + 568);
                    int rx = Marshal.ReadInt32(data + 580) / 1000;
                    int tx = Marshal.ReadInt32(data + 584) / 1000;
                    int ch = 0;
                    if (WlanQueryInterface(h, ref g, OpChannel, IntPtr.Zero, out _, out var cdata, IntPtr.Zero) == 0)
                    { ch = Marshal.ReadInt32(cdata); WlanFreeMemory(cdata); }
                    return new Info(profile, rx, tx, ch, phy);
                }
                finally { WlanFreeMemory(data); }
            }
            return null;
        }
        catch { return null; }
        finally
        {
            if (list != IntPtr.Zero) WlanFreeMemory(list);
            if (h != IntPtr.Zero) WlanCloseHandle(h, IntPtr.Zero);
        }
    }

    /// <summary>Link speed Windows reports for the connected Wi-Fi adapter (used when the WLAN API gives 0).</summary>
    public static int AdapterMbps()
    {
        try
        {
            var n = NetworkInterface.GetAllNetworkInterfaces()
                .Where(x => x.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 && x.OperationalStatus == OperationalStatus.Up)
                .OrderByDescending(x => x.Speed).FirstOrDefault();
            return n == null || n.Speed <= 0 ? 0 : (int)(n.Speed / 1_000_000);
        }
        catch { return 0; }
    }

    public static bool HasWifi()
    {
        try { return NetworkInterface.GetAllNetworkInterfaces().Any(n => n.NetworkInterfaceType == NetworkInterfaceType.Wireless80211); }
        catch { return false; }
    }

    public static JsonObject LinkInfo()
    {
        var o = new JsonObject();
        var i = Current();
        if (i == null) return o;
        int link = Math.Max(i.RxMbps, i.TxMbps);
        if (link <= 0) link = AdapterMbps();
        o["linkMbps"] = link;
        o["rxMbps"] = i.RxMbps; o["txMbps"] = i.TxMbps;
        o["channel"] = i.Channel;
        o["band"] = i.Channel == 0 ? "" : i.Channel <= 14 ? "2.4 GHz" : "5 GHz";
        o["standard"] = i.Phy switch { 7 => "Wi-Fi 4", 8 => "Wi-Fi 5", 10 => "Wi-Fi 6", 11 => "Wi-Fi 7", _ => "Wi-Fi" };
        o["device"] = Environment.MachineName + " · Windows";
        return o;
    }

    // ---------- joining a Wi-Fi Direct group as a normal Wi-Fi client ----------
    static int Netsh(string args)
    {
        var psi = new ProcessStartInfo("netsh", args) { CreateNoWindow = true, UseShellExecute = false, RedirectStandardOutput = true, RedirectStandardError = true };
        using var p = Process.Start(psi)!;
        p.StandardOutput.ReadToEnd();
        p.WaitForExit(15000);
        return p.ExitCode;
    }

    public static bool Join(string ssid, string pass)
    {
        var xml = $@"<?xml version=""1.0""?>
<WLANProfile xmlns=""http://www.microsoft.com/networking/WLAN/profile/v1"">
  <name>{SecurityElement.Escape(ssid)}</name>
  <SSIDConfig><SSID><name>{SecurityElement.Escape(ssid)}</name></SSID></SSIDConfig>
  <connectionType>ESS</connectionType>
  <connectionMode>manual</connectionMode>
  <MSM><security>
    <authEncryption><authentication>WPA2PSK</authentication><encryption>AES</encryption><useOneX>false</useOneX></authEncryption>
    <sharedKey><keyType>passPhrase</keyType><protected>false</protected><keyMaterial>{SecurityElement.Escape(pass)}</keyMaterial></sharedKey>
  </security></MSM>
</WLANProfile>";
        var f = Path.Combine(Path.GetTempPath(), "velox-wlan.xml");
        File.WriteAllText(f, xml);
        try
        {
            if (Netsh($"wlan add profile filename=\"{f}\" user=current") != 0) return false;
            return Netsh($"wlan connect name=\"{ssid}\" ssid=\"{ssid}\"") == 0;
        }
        finally { try { File.Delete(f); } catch { } }
    }

    public static void Leave(string ssid, string? restoreProfile)
    {
        Netsh($"wlan delete profile name=\"{ssid}\"");
        if (!string.IsNullOrEmpty(restoreProfile)) Netsh($"wlan connect name=\"{restoreProfile}\"");
    }

    public static bool WaitForIp(string prefix, int ms)
    {
        var end = Proto.NowMs() + ms;
        while (Proto.NowMs() < end)
        {
            try
            {
                foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
                    foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                        if (ua.Address.AddressFamily == AddressFamily.InterNetwork && ua.Address.ToString().StartsWith(prefix)) return true;
            }
            catch { }
            Thread.Sleep(500);
        }
        return false;
    }
}

/// <summary>Windows Mobile Hotspot control (PC hosts).</summary>
public static class Hotspot
{
    static NetworkOperatorTetheringManager? _mgr;
    static (string ssid, string pass)? _orig;
    static bool _reused;

    public record Result(string? Error, string Ssid, string Pass, bool Reused);

    /// <summary>Same name and password every time, so Android remembers the user's approval to join.</summary>
    public static (string ssid, string pass) Credentials()
    {
        var ssid = Settings.Get("hs_ssid"); var pass = Settings.Get("hs_pass");
        if (ssid.Length == 0 || pass.Length < 8)
        {
            ssid = "Velox-" + new string(Enumerable.Range(0, 4).Select(_ => "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"[Random.Shared.Next(32)]).ToArray());
            pass = new string(Enumerable.Range(0, 12).Select(_ => "abcdefghijkmnpqrstuvwxyz23456789"[Random.Shared.Next(32)]).ToArray());
            Settings.Set("hs_ssid", ssid); Settings.Set("hs_pass", pass);
        }
        return (ssid, pass);
    }

    /// <summary>Finds a connection Windows can share. Waits a little for the internet profile after a Wi-Fi switch.</summary>
    static async Task<NetworkOperatorTetheringManager?> Manager(Action<string>? say)
    {
        for (int i = 0; i < 25; i++)
        {
            var prof = NetworkInformation.GetInternetConnectionProfile();
            if (prof != null)
                try { return NetworkOperatorTetheringManager.CreateFromConnectionProfile(prof); } catch { }
            if (i == 2) say?.Invoke("Waiting for the PC's internet connection to settle…");
            await Task.Delay(1000);
        }
        // No internet profile: try any connected profile.
        foreach (var prof in NetworkInformation.GetConnectionProfiles())
        {
            try
            {
                if (prof.GetNetworkConnectivityLevel() == NetworkConnectivityLevel.None) continue;
                return NetworkOperatorTetheringManager.CreateFromConnectionProfile(prof);
            }
            catch { }
        }
        return null;
    }

    public static async Task<Result> StartAsync(string ssid, string pass, Action<string>? say = null)
    {
        var mgr = await Manager(say);
        if (mgr == null) return new("Windows found no connection it can share. Mobile Hotspot needs the PC to be online (Wi-Fi or Ethernet).", ssid, pass, false);
        _mgr = mgr;
        var cur = mgr.GetCurrentAccessPointConfiguration();
        if (mgr.TetheringOperationalState == TetheringOperationalState.On)
        {
            // Already on (turned on by hand): use it as it is and leave it on afterwards.
            _reused = true; _orig = null;
            return new(null, cur.Ssid, cur.Passphrase, true);
        }
        _reused = false;
        _orig = (cur.Ssid, cur.Passphrase);
        var cfg = new NetworkOperatorTetheringAccessPointConfiguration { Ssid = ssid, Passphrase = pass };
        try
        {
            if (ApiInformation.IsMethodPresent("Windows.Networking.NetworkOperators.NetworkOperatorTetheringAccessPointConfiguration", "IsBandSupported")
                && cfg.IsBandSupported(TetheringWiFiBand.FiveGigahertz))
                cfg.Band = TetheringWiFiBand.FiveGigahertz;
        }
        catch { }
        await mgr.ConfigureAccessPointAsync(cfg);
        var r = await mgr.StartTetheringAsync();
        return r.Status == TetheringOperationStatus.Success
            ? new(null, ssid, pass, false)
            : new($"Mobile Hotspot did not start ({r.Status}). {r.AdditionalErrorMessage}".Trim(), ssid, pass, false);
    }

    public static async Task StopAsync()
    {
        var mgr = _mgr;
        if (mgr == null) return;
        if (_reused) { _mgr = null; return; }
        try { await mgr.StopTetheringAsync(); } catch { }
        if (_orig is { } o)
        {
            try
            {
                var cfg = new NetworkOperatorTetheringAccessPointConfiguration { Ssid = o.ssid, Passphrase = o.pass };
                await mgr.ConfigureAccessPointAsync(cfg);
            }
            catch { }
        }
        _mgr = null; _orig = null;
    }
}

/// <summary>Route race: Router, Wi-Fi Direct (phone hosts), Hotspot (PC hosts).</summary>
public static class Race
{
    static int _running;
    public static event Action<JsonObject>? Finished;

    static string Rand(int n, string chars) => new(Enumerable.Range(0, n).Select(_ => chars[Random.Shared.Next(chars.Length)]).ToArray());

    static void Progress(Peer p, string s)
    {
        Node.Say(s);
        Node.Send(p, Proto.Obj(("t", "race_progress"), ("text", s)));
    }

    static JsonObject Entry(string route, bool ok, double up = 0, double down = 0, double rtt = -1, string note = "", int streams = 0) =>
        Proto.Obj(("route", route), ("ok", ok), ("up", up), ("down", down), ("rtt", rtt), ("note", note), ("streams", streams));

    /// <summary>Measures 2, 4 and 8 streams both ways (about 2 s each) and keeps the best stream count.</summary>
    static (double up, double down, int streams) Measure(Peer p, string route, string ip)
    {
        double bestScore = -1, bu = 0, bd = 0; int bs = 4;
        foreach (var n in new[] { 2, 4, 8 })
        {
            double u = Speed.Upload(ip, 2, n), d = Speed.Download(ip, 2, n);
            Progress(p, $"{Label(route)} · {n} streams: up {Fmt.N(u)} / down {Fmt.N(d)} Mbps");
            double sc = Math.Min(u, d);
            if (sc > bestScore) { bestScore = sc; bu = u; bd = d; bs = n; }
        }
        return (bu, bd, bs);
    }

    public static void Run(Peer p)
    {
        if (Interlocked.Exchange(ref _running, 1) == 1) { Progress(p, "A route race is already running."); return; }
        var routes = new JsonArray();
        try
        {
            if (p.Plat != "android") { Progress(p, "The route race in v0.1 is between this PC and an Android phone."); return; }
            if (p.ActiveRoute != null) { Progress(p, "A faster route is in use for a transfer; try the race when it ends."); return; }
            if (Node.ActiveBulk > 0) { Progress(p, "Waiting for the current transfer to finish…"); while (Node.ActiveBulk > 0) Thread.Sleep(1000); }

            // 1. Router
            Progress(p, "Route 1/3: Router…");
            var ip = p.Ip;
            if (ip != null && p.Control != null && Proto.RouteOf(ip) == "router")
            {
                double rtt = Speed.TcpRttMs(ip);
                var (up, down, n) = Measure(p, "router", ip);
                routes.Add(Entry("router", up > 0 || down > 0, up, down, rtt, streams: n));
                Progress(p, $"Router: up {Fmt.N(up)} / down {Fmt.N(down)} Mbps (best with {n} streams)");
            }
            else routes.Add(Entry("router", false, note: "not connected through a router"));

            // 2. Hotspot (PC hosts, phone joins). Runs while the PC is still on its normal Wi-Fi.
            Progress(p, "Route 2/3: PC hotspot…");
            routes.Add(HotspotRoute(p));
            Node.AwaitControl(p, 30_000);

            // 3. Wi-Fi Direct (phone hosts, PC joins). Last, because the PC leaves its Wi-Fi for it.
            Progress(p, "Route 3/3: Wi-Fi Direct…");
            routes.Add(Direct(p));
            Node.AwaitControl(p, 30_000);
        }
        catch (Exception e) { Progress(p, "Race error: " + e.Message); }
        finally
        {
            string winner = "";
            double best = 0;
            foreach (var r in routes)
            {
                var o = r!.AsObject();
                if (!Proto.B(o, "ok")) continue;
                double score = Math.Min(Proto.D(o, "up"), Proto.D(o, "down"));
                if (score > best) { best = score; winner = Proto.S(o, "route"); }
            }
            var streams = new JsonObject();
            foreach (var r in routes)
            {
                var o = r!.AsObject();
                if (Proto.B(o, "ok") && Proto.I(o, "streams") > 0)
                {
                    streams[Proto.S(o, "route")] = Proto.I(o, "streams");
                    Settings.SetInt("best_streams_" + Proto.S(o, "route"), Proto.I(o, "streams"));
                }
            }
            var result = Proto.Obj(("t", "race_result"), ("routes", routes), ("winner", winner), ("streams", streams));
            if (routes.Count > 0)
            {
                Settings.Set("race_" + p.Id, routes.ToJsonString());
                Node.Send(p, (JsonObject)result.DeepClone());
                var saved = (JsonObject)result.DeepClone();
                saved["kind"] = "race"; saved["peer"] = p.Name; saved["at"] = Proto.NowMs();
                Speed.Save(saved);
                Finished?.Invoke(result);
                p.Add(new InfoItem(winner == "" ? "Route race finished: no working route" : $"Route race: {Label(winner)} was fastest"));
            }
            Interlocked.Exchange(ref _running, 0);
        }
    }

    public static string Label(string r) => r switch { "router" => "Router", "direct" => "Wi-Fi Direct", "hotspot" => "Hotspot", _ => r };

    static JsonObject Direct(Peer p)
    {
        if (!Wlan.HasWifi()) return Entry("direct", false, note: "this PC has no Wi-Fi adapter");
        var t = Node.Expect("p2p:" + p.Id);
        if (!Node.Send(p, Proto.Obj(("t", "p2p_create")))) return Entry("direct", false, note: "phone not connected");
        var r = Node.Await("p2p:" + p.Id, t, 30_000);
        if (r == null) return Entry("direct", false, note: "phone did not answer");
        if (Proto.S(r, "t") == "p2p_failed") return Entry("direct", false, note: Proto.S(r, "reason"));
        string ssid = Proto.S(r, "ssid"), pass = Proto.S(r, "pass"), gip = Proto.S(r, "ip", "192.168.49.1");
        int freq = Proto.I(r, "freq");
        var restore = Wlan.Current()?.Profile;
        Progress(p, $"Joining {ssid}{(freq > 0 ? $" ({freq} MHz)" : "")}…");
        try
        {
            if (!Wlan.Join(ssid, pass)) return Entry("direct", false, note: "Windows could not join the group");
            if (!Wlan.WaitForIp("192.168.49.", 30_000)) return Entry("direct", false, note: "no address on the direct link");
            Thread.Sleep(1000);
            double rtt = Speed.TcpRttMs(gip);
            var (up, down, n) = Measure(p, "direct", gip);
            Progress(p, $"Wi-Fi Direct: up {Fmt.N(up)} / down {Fmt.N(down)} Mbps (best with {n} streams)");
            var note = freq >= 4900 ? "5 GHz" : freq > 0 ? "2.4 GHz" : "";
            return Entry("direct", up > 0 || down > 0, up, down, rtt, note, n);
        }
        finally
        {
            Node.OneShot(gip, Proto.Obj(("t", "p2p_end")));
            Wlan.Leave(ssid, restore);
            Thread.Sleep(3000);
            if (p.Control == null) Node.Send(p, Proto.Obj(("t", "p2p_end")));
        }
    }

    static JsonObject HotspotRoute(Peer p)
    {
        var (ssid, pass) = Hotspot.Credentials();
        string? err;
        try
        {
            var hr = Hotspot.StartAsync(ssid, pass, s => Progress(p, s)).GetAwaiter().GetResult();
            err = hr.Error; ssid = hr.Ssid; pass = hr.Pass;
            if (hr.Reused) Progress(p, $"Using the Mobile Hotspot that is already on ({ssid}).");
        }
        catch (Exception e) { err = e.Message; }
        if (err != null) { Hotspot.StopAsync().GetAwaiter().GetResult(); return Entry("hotspot", false, note: err); }
        try
        {
            Thread.Sleep(3000);
            if (!Node.AwaitControl(p, 15_000)) return Entry("hotspot", false, note: "phone not connected");
            var t = Node.Expect("hot:" + p.Id);
            Node.Send(p, Proto.Obj(("t", "hotspot_join"), ("ssid", ssid), ("pass", pass), ("ip", "192.168.137.1")));
            Progress(p, $"Phone is joining {ssid}…");
            var r = Node.Await("hot:" + p.Id, t, 150_000);
            if (r == null) return Entry("hotspot", false, note: "phone did not report back");
            if (!Proto.B(r, "ok")) return Entry("hotspot", false, note: Proto.S(r, "reason", "failed"));
            return Entry("hotspot", true, Proto.D(r, "up"), Proto.D(r, "down"), Proto.D(r, "rtt", -1), streams: Proto.I(r, "streams"));
        }
        finally { Hotspot.StopAsync().GetAwaiter().GetResult(); }
    }
}

/// <summary>
/// Automatic route switching for big transfers. Uses the last route race with that phone.
/// Policy "keep" (default): prefer a route that keeps the PC online (router or hotspot) if it is
/// within 15% of the fastest; "fastest": always the fastest.
/// </summary>
public static class RouteSwitch
{
    public const long Big = 500L << 20;
    static readonly object Lock = new();
    static string? _ssid, _restore;
    static long _lastBusy;

    public static bool Enabled => Settings.GetBool("auto_route", true);
    public static string Policy => Settings.Get("route_policy", "keep");

    static void Say(Peer p, string s) { p.Add(new InfoItem(s)); Node.Say(s); }

    public static string? Choose(Peer p)
    {
        var raw = Settings.Get("race_" + p.Id);
        if (raw.Length == 0) return null;
        var scores = new Dictionary<string, double>();
        try
        {
            foreach (var n in JsonNode.Parse(raw)!.AsArray())
            {
                var o = n!.AsObject();
                if (Proto.B(o, "ok")) scores[Proto.S(o, "route")] = Math.Min(Proto.D(o, "up"), Proto.D(o, "down"));
            }
        }
        catch { return null; }
        if (scores.Count == 0) return null;
        var best = scores.MaxBy(kv => kv.Value);
        string pick = best.Key;
        if (Policy == "keep")
        {
            var keep = scores.Where(kv => kv.Key is "router" or "hotspot").OrderByDescending(kv => kv.Value).FirstOrDefault();
            if (keep.Key != null && keep.Value >= best.Value * 0.85) pick = keep.Key;
        }
        return pick == "router" ? null : pick;
    }

    /// <summary>Before this PC sends a big job.</summary>
    public static void Prepare(Peer p, long bytes)
    {
        if (bytes < Big || !Enabled || p.Plat != "android") return;
        if (p.ActiveRoute != null) { Busy(p); return; }
        var r = Choose(p);
        if (r == null) return;
        lock (Lock) { if (p.ActiveRoute == null) Activate(p, r); }
    }

    /// <summary>The phone is about to send a big job and asks whether to switch.</summary>
    public static void OnWant(Peer p, long bytes)
    {
        if (p.ActiveRoute != null) { Busy(p); Node.Send(p, Proto.Obj(("t", "route_active"), ("route", p.ActiveRoute))); return; }
        var r = bytes >= Big && Enabled ? Choose(p) : null;
        bool ok = false;
        if (r != null) lock (Lock) ok = p.ActiveRoute != null || Activate(p, r);
        if (!ok) Node.Send(p, Proto.Obj(("t", "route_none")));
    }

    public static void Busy(Peer p) => Interlocked.Exchange(ref _lastBusy, Proto.NowMs());
    public static void Idle(Peer p) => Interlocked.Exchange(ref _lastBusy, Proto.NowMs());

    static bool Activate(Peer p, string route)
    {
        Busy(p);
        try { return route == "hotspot" ? ActivateHotspot(p) : route == "direct" && ActivateDirect(p); }
        catch (Exception e) { Say(p, $"Route switch failed ({e.Message}); staying on the router"); return false; }
    }

    static bool ActivateHotspot(Peer p)
    {
        Say(p, "Big transfer: switching to the PC hotspot (the PC keeps its internet)…");
        var (ssid, pass) = Hotspot.Credentials();
        var hr = Hotspot.StartAsync(ssid, pass, s => Node.Say(s)).GetAwaiter().GetResult();
        if (hr.Error != null) { Say(p, hr.Error + " Staying on the router."); Hotspot.StopAsync().GetAwaiter().GetResult(); return false; }
        Thread.Sleep(2000);
        var t = Node.Expect("routeconn:" + p.Id);
        if (!Node.Send(p, Proto.Obj(("t", "route_join"), ("route", "hotspot"), ("ssid", hr.Ssid), ("pass", hr.Pass), ("ip", "192.168.137.1"))))
        { Node.Pending.TryRemove("routeconn:" + p.Id, out _); Hotspot.StopAsync().GetAwaiter().GetResult(); return false; }
        var r = Node.Await("routeconn:" + p.Id, t, 75_000);
        var ip = r == null ? "" : Proto.S(r, "ip");
        if (ip.Length == 0)
        {
            Say(p, "The phone did not join the hotspot" + (r != null ? $" ({Proto.S(r, "reason")})" : "") + ". Staying on the router.");
            Hotspot.StopAsync().GetAwaiter().GetResult();
            return false;
        }
        p.RouteIp = ip; p.ActiveRoute = "hotspot";
        Node.Send(p, Proto.Obj(("t", "route_active"), ("route", "hotspot")));
        Say(p, "Now on Hotspot");
        Node.Publish();
        Watch(p);
        return true;
    }

    static bool ActivateDirect(Peer p)
    {
        if (!Wlan.HasWifi()) return false;
        Say(p, "Big transfer: switching to Wi-Fi Direct (the PC goes offline until it's done)…");
        var t = Node.Expect("p2p:" + p.Id);
        if (!Node.Send(p, Proto.Obj(("t", "p2p_create")))) return false;
        var r = Node.Await("p2p:" + p.Id, t, 30_000);
        if (r == null || Proto.S(r, "t") == "p2p_failed") { Say(p, "Wi-Fi Direct group did not start. Staying on the router."); return false; }
        string ssid = Proto.S(r, "ssid"), pass = Proto.S(r, "pass"), gip = Proto.S(r, "ip", "192.168.49.1");
        Node.Send(p, Proto.Obj(("t", "route_join"), ("route", "direct")));
        _restore = Wlan.Current()?.Profile; _ssid = ssid;
        if (!Wlan.Join(ssid, pass) || !Wlan.WaitForIp("192.168.49.", 30_000))
        {
            Wlan.Leave(ssid, _restore);
            Node.AwaitControl(p, 20_000);
            Node.Send(p, Proto.Obj(("t", "route_down")));
            Say(p, "This PC could not join Wi-Fi Direct. Back on the router.");
            return false;
        }
        Thread.Sleep(1000);
        p.RouteIp = gip; p.ActiveRoute = "direct";
        Node.Dial(p, gip);
        var end = Proto.NowMs() + 10_000;
        while (Proto.NowMs() < end && p.Control?.C.RemoteIp != gip) Thread.Sleep(200);
        Node.Send(p, Proto.Obj(("t", "route_active"), ("route", "direct")));
        Say(p, "Now on Wi-Fi Direct");
        Node.Publish();
        Watch(p);
        return true;
    }

    /// <summary>Goes back to the router after about 15 s with nothing to send.</summary>
    static void Watch(Peer p) => Node.Bg(() =>
    {
        while (p.ActiveRoute != null)
        {
            Thread.Sleep(1000);
            bool idle = Volatile.Read(ref Node.ActiveBulk) == 0 && p.Queue.Count == 0;
            if (!idle) { Busy(p); continue; }
            if (Proto.NowMs() - Interlocked.Read(ref _lastBusy) > 15_000) { Deactivate(p); return; }
        }
    }, "route-watch");

    public static void Deactivate(Peer p)
    {
        lock (Lock)
        {
            var r = p.ActiveRoute;
            if (r == null) return;
            Node.Send(p, Proto.Obj(("t", "route_down")));
            Thread.Sleep(1500);
            p.ActiveRoute = null; p.RouteIp = null;
            if (r == "hotspot") Hotspot.StopAsync().GetAwaiter().GetResult();
            else if (r == "direct" && _ssid != null) Wlan.Leave(_ssid, _restore);
            var c = p.Control;
            if (c != null && Proto.RouteOf(c.C.RemoteIp) != "router") c.Close();
            Say(p, "Back on the router");
            Node.Publish();
        }
    }
}
