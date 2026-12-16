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
        o["linkMbps"] = Math.Max(i.RxMbps, i.TxMbps);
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

    public static async Task<string?> StartAsync(string ssid, string pass)
    {
        var profile = NetworkInformation.GetInternetConnectionProfile();
        if (profile == null) return "The PC needs an internet connection to host a Windows hotspot";
        var mgr = NetworkOperatorTetheringManager.CreateFromConnectionProfile(profile);
        _mgr = mgr;
        var cur = mgr.GetCurrentAccessPointConfiguration();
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
        return r.Status == TetheringOperationStatus.Success ? null : $"Hotspot did not start ({r.Status}) {r.AdditionalErrorMessage}";
    }

    public static async Task StopAsync()
    {
        var mgr = _mgr;
        if (mgr == null) return;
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

    static JsonObject Entry(string route, bool ok, double up = 0, double down = 0, double rtt = -1, string note = "") =>
        Proto.Obj(("route", route), ("ok", ok), ("up", up), ("down", down), ("rtt", rtt), ("note", note));

    public static void Run(Peer p)
    {
        if (Interlocked.Exchange(ref _running, 1) == 1) { Progress(p, "A route race is already running."); return; }
        var routes = new JsonArray();
        try
        {
            if (p.Plat != "android") { Progress(p, "The route race in v0.1 is between this PC and an Android phone."); return; }
            if (Node.ActiveBulk > 0) { Progress(p, "Waiting for the current transfer to finish…"); while (Node.ActiveBulk > 0) Thread.Sleep(1000); }

            // 1. Router
            Progress(p, "Route 1/3: Router…");
            var ip = p.Ip;
            if (ip != null && p.Control != null)
            {
                double rtt = Speed.TcpRttMs(ip), up = Speed.Upload(ip, 3, 4), down = Speed.Download(ip, 3, 4);
                routes.Add(Entry("router", up > 0 || down > 0, up, down, rtt));
                Progress(p, $"Router: up {Fmt.N(up)} / down {Fmt.N(down)} Mbps");
            }
            else routes.Add(Entry("router", false, note: "not connected through a router"));

            // 2. Wi-Fi Direct (phone hosts, PC joins)
            Progress(p, "Route 2/3: Wi-Fi Direct…");
            routes.Add(Direct(p));
            Node.AwaitControl(p, 30_000);

            // 3. Hotspot (PC hosts, phone joins)
            Progress(p, "Route 3/3: PC hotspot…");
            routes.Add(HotspotRoute(p));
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
            var result = Proto.Obj(("t", "race_result"), ("routes", routes), ("winner", winner));
            if (routes.Count > 0)
            {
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
            double rtt = Speed.TcpRttMs(gip), up = Speed.Upload(gip, 3, 4), down = Speed.Download(gip, 3, 4);
            Progress(p, $"Wi-Fi Direct: up {Fmt.N(up)} / down {Fmt.N(down)} Mbps");
            var note = freq >= 4900 ? "5 GHz" : freq > 0 ? "2.4 GHz" : "";
            return Entry("direct", up > 0 || down > 0, up, down, rtt, note);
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
        string ssid = "Velox-" + Rand(4, "ABCDEFGHJKLMNPQRSTUVWXYZ23456789");
        string pass = Rand(12, "abcdefghijkmnpqrstuvwxyz23456789");
        string? err;
        try { err = Hotspot.StartAsync(ssid, pass).GetAwaiter().GetResult(); }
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
            return Entry("hotspot", true, Proto.D(r, "up"), Proto.D(r, "down"), Proto.D(r, "rtt", -1));
        }
        finally { Hotspot.StopAsync().GetAwaiter().GetResult(); }
    }
}
