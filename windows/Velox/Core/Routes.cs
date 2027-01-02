using System.Collections.Concurrent;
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

    /// <summary>Windows' own Wi-Fi list: the id of every adapter in it, and whether it's connected to a network.</summary>
    public static List<(string id, bool connected)> Adapters()
    {
        var l = new List<(string, bool)>(); IntPtr h = IntPtr.Zero, list = IntPtr.Zero;
        try
        {
            if (WlanOpenHandle(2, IntPtr.Zero, out _, out h) != 0 || WlanEnumInterfaces(h, IntPtr.Zero, out list) != 0) return l;
            for (int i = 0, n = Marshal.ReadInt32(list); i < n; i++) { IntPtr it = list + 8 + i * InfoSize; l.Add((Marshal.PtrToStructure<Guid>(it).ToString("B").ToUpperInvariant(), Marshal.ReadInt32(it + 16 + 512) == 1)); }
        }
        catch { }
        finally { if (list != IntPtr.Zero) WlanFreeMemory(list); if (h != IntPtr.Zero) WlanCloseHandle(h, IntPtr.Zero); }
        return l;
    }
    /// <summary>Every network this PC has saved, by name: for what must not stand in a recording.</summary>
    public static List<string> Saved() => WithWlan((h, ifs) =>
    {
        var l = new List<string>();
        foreach (var x in ifs)
        {
            var g = x; if (WlanGetProfileList(h, ref g, IntPtr.Zero, out var p) != 0) continue;
            try { for (int i = 0, n = Marshal.ReadInt32(p); i < n; i++) if (Marshal.PtrToStringUni(p + 8 + i * 516) is { Length: > 0 } s) l.Add(s); } finally { WlanFreeMemory(p); }
        }
        return l.Distinct().ToList();
    }, new List<string>());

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

    static long _netshAt; static int _netshMbps; static int _netshBusy;

    /// <summary>
    /// Link rate from "netsh wlan show interfaces" (the receive/transmit rate lines, in any language: the lines
    /// that end in a number and mention Mbps). Refreshed in the background every 15 s; returns the last value.
    /// </summary>
    public static int NetshMbps()
    {
        if (Proto.NowMs() - _netshAt > 15_000 && Interlocked.Exchange(ref _netshBusy, 1) == 0)
        {
            Node.Bg(() =>
            {
                try
                {
                    var psi = new ProcessStartInfo("netsh", "wlan show interfaces") { CreateNoWindow = true, UseShellExecute = false, RedirectStandardOutput = true };
                    using var pr = Process.Start(psi)!;
                    var text = pr.StandardOutput.ReadToEnd();
                    pr.WaitForExit(5000);
                    int best = 0;
                    foreach (var line in text.Split('\n'))
                    {
                        if (!line.Contains("Mbps", StringComparison.OrdinalIgnoreCase)) continue;
                        var m = System.Text.RegularExpressions.Regex.Match(line, @":\s*([0-9]+(?:[.,][0-9]+)?)\s*$");
                        if (m.Success && double.TryParse(m.Groups[1].Value.Replace(',', '.'), System.Globalization.NumberStyles.Float,
                                System.Globalization.CultureInfo.InvariantCulture, out var v)) best = Math.Max(best, (int)v);
                    }
                    _netshMbps = best;
                }
                catch { }
                finally { _netshAt = Proto.NowMs(); Interlocked.Exchange(ref _netshBusy, 0); }
            }, "netsh");
        }
        return _netshMbps;
    }

    /// <summary>Link speed Windows reports for the connected Wi-Fi adapter (last resort).</summary>
    public static int AdapterMbps()
    {
        try
        {
            var n = NetworkInterface.GetAllNetworkInterfaces()
                .Where(x => x.OperationalStatus == OperationalStatus.Up && (x.NetworkInterfaceType == NetworkInterfaceType.Wireless80211
                    || x.Description.Contains("Wi-Fi", StringComparison.OrdinalIgnoreCase) || x.Description.Contains("Wireless", StringComparison.OrdinalIgnoreCase)
                    || x.Description.Contains("WLAN", StringComparison.OrdinalIgnoreCase)))
                .Where(x => !x.Description.Contains("Virtual", StringComparison.OrdinalIgnoreCase))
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
        if (link <= 0) link = NetshMbps();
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

    // ---------- Wi-Fi profiles Velox makes (and only those get cleaned up) ----------
    [DllImport("wlanapi.dll", CharSet = CharSet.Unicode)] static extern int WlanSetProfile(IntPtr h, ref Guid g, int flags, string xml, string? security, bool overwrite, IntPtr res, out int reason);
    [DllImport("wlanapi.dll", CharSet = CharSet.Unicode)] static extern int WlanDeleteProfile(IntPtr h, ref Guid g, string name, IntPtr res);
    [DllImport("wlanapi.dll", CharSet = CharSet.Unicode)] static extern int WlanGetProfile(IntPtr h, ref Guid g, string name, IntPtr res, out IntPtr xml, ref int flags, out int access);
    [DllImport("wlanapi.dll")] static extern int WlanGetProfileList(IntPtr h, ref Guid g, IntPtr res, out IntPtr list);
    [DllImport("wlanapi.dll")] static extern int WlanScan(IntPtr h, ref Guid g, IntPtr ssid, IntPtr ie, IntPtr res);
    [DllImport("wlanapi.dll")] static extern int WlanConnect(IntPtr h, ref Guid g, ref ConnParams p, IntPtr res);
    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    struct ConnParams { public int Mode; [MarshalAs(UnmanagedType.LPWStr)] public string Profile; public IntPtr Ssid; public IntPtr Bssids; public int BssType; public int Flags; }
    const int NotFound = 1168;

    /// <summary>
    /// Velox's own profiles are named "Velox · DIRECT-xx" (a name nobody types by hand); the network inside is the
    /// phone's group. A user's own "DIRECT-…" profile never carries this mark.
    /// </summary>
    public const string Mark = "Velox · ";
    public static string ProfileName(string ssid) => Mark + ssid;
    /// <summary>The network this PC joined for Velox and is still on, or null (asked from Windows, not from Velox's notes).</summary>
    public static string? OnOwnProfile() => Current()?.Profile is { } p && p.StartsWith(Mark) ? p[Mark.Length..] : null;
    static bool IsGroupProfile(string? name) => !string.IsNullOrEmpty(name) && (name.StartsWith("DIRECT-") || name.StartsWith(Mark));

    /// <summary>Runs [f] with an open WLAN handle and every Wi-Fi adapter (connected ones first).</summary>
    static T WithWlan<T>(Func<IntPtr, List<Guid>, T> f, T fail)
    {
        IntPtr h = IntPtr.Zero, list = IntPtr.Zero;
        try
        {
            if (WlanOpenHandle(2, IntPtr.Zero, out _, out h) != 0) return fail;
            if (WlanEnumInterfaces(h, IntPtr.Zero, out list) != 0) return fail;
            var on = new List<Guid>(); var off = new List<Guid>();
            int count = Marshal.ReadInt32(list);
            for (int i = 0; i < count; i++)
            {
                IntPtr item = list + 8 + i * InfoSize;
                var g = Marshal.PtrToStructure<Guid>(item);
                (Marshal.ReadInt32(item + 16 + 512) == 1 ? on : off).Add(g);
            }
            on.AddRange(off);
            return on.Count == 0 ? fail : f(h, on);
        }
        catch (Exception e) { Dbg.Log("wlan", e.Message); return fail; }
        finally
        {
            if (list != IntPtr.Zero) WlanFreeMemory(list);
            if (h != IntPtr.Zero) WlanCloseHandle(h, IntPtr.Zero);
        }
    }

    static string ProfileXml(string name, string ssid, string pass) => $@"<?xml version=""1.0""?>
<WLANProfile xmlns=""http://www.microsoft.com/networking/WLAN/profile/v1"">
  <name>{SecurityElement.Escape(name)}</name>
  <SSIDConfig><SSID><name>{SecurityElement.Escape(ssid)}</name></SSID></SSIDConfig>
  <connectionType>ESS</connectionType>
  <connectionMode>manual</connectionMode>
  <MSM><security>
    <authEncryption><authentication>WPA2PSK</authentication><encryption>AES</encryption><useOneX>false</useOneX></authEncryption>
    <sharedKey><keyType>passPhrase</keyType><protected>false</protected><keyMaterial>{SecurityElement.Escape(pass)}</keyMaterial></sharedKey>
  </security></MSM>
</WLANProfile>";

    /// <summary>
    /// Joins the phone's group. The ownership record is saved first, so a crash at any point leaves nothing
    /// untracked. First choice: the password stays in memory (the Windows Wi-Fi API takes the profile directly,
    /// no file, no netsh, no scan needed). Fallback: netsh with a short-lived file only this user can read.
    /// </summary>
    /// <summary>Windows' "the Wi-Fi radio is powered down" (ERROR_NDIS_DOT11_POWER_STATE_INVALID).</summary>
    const int RadioOffError = -2144067582;
    public static volatile string LastError = "";

    public static bool Join(string ssid, string pass)
    {
        var prof = ProfileName(ssid);
        if (Current() is { } was && !IsGroupProfile(was.Profile)) _away = true;
        Owned.Add(prof, ssid);
        var xml = ProfileXml(prof, ssid, pass);
        var why = "";
        bool radioOff = false;
        LastError = "";
        bool ok = WithWlan((h, ifs) =>
        {
            var g = ifs[0];
            int r = WlanSetProfile(h, ref g, 2, xml, null, true, IntPtr.Zero, out _);   // 2: this user only
            if (r != 0) r = WlanSetProfile(h, ref g, 0, xml, null, true, IntPtr.Zero, out _);
            if (r != 0) { why = $"profile error {r}"; return false; }
            var cp = new ConnParams { Mode = 0, Profile = prof, BssType = 1 };
            r = WlanConnect(h, ref g, ref cp, IntPtr.Zero);
            if (r != 0) { why = $"connect error {r}"; radioOff = r == RadioOffError; return false; }
            return true;
        }, false);
        if (ok) { Dbg.Log("direct", "joining in memory (no file)"); return true; }
        if (radioOff)
        {
            // Windows says the radio is off: the slow way (netsh) can't help either.
            LastError = "this PC's Wi-Fi radio is off";
            Dbg.Log("direct", "in-memory join: the Wi-Fi radio is off; not trying netsh");
            return false;
        }
        Dbg.Log("direct", $"in-memory join didn't work ({(why.Length > 0 ? why : "no Wi-Fi API")}); using netsh");
        return FileJoin(prof, ssid, xml);
    }

    /// <summary>Velox's own temp folder (inside the user's local app data: readable only by this user).</summary>
    static string TempDir => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Velox", "wlan-tmp");
    static string Me()
    {
        using var me = Process.GetCurrentProcess();
        return $"{me.Id}-{me.StartTime.ToUniversalTime().Ticks}";
    }

    static bool FileJoin(string prof, string ssid, string xml)
    {
        string f = "";
        try
        {
            Directory.CreateDirectory(TempDir);
            // Random name + who made it (process id and start time), so the startup sweep never touches a live one.
            f = Path.Combine(TempDir, $"join-{Me()}-{Guid.NewGuid():N}.xml");
            int r;
            // Held open while netsh reads it (it can't be deleted meanwhile); if netsh can't read it that way, retry closed.
            using (var fs = new FileStream(f, FileMode.CreateNew, FileAccess.Write, FileShare.Read))
            {
                var b = System.Text.Encoding.UTF8.GetBytes(xml);
                fs.Write(b, 0, b.Length); fs.Flush(true);
                r = Netsh($"wlan add profile filename=\"{f}\" user=current");
            }
            if (r != 0) r = Netsh($"wlan add profile filename=\"{f}\" user=current");
            if (r != 0) { Dbg.Log("direct", "netsh could not add the profile"); return false; }
            return Netsh($"wlan connect name=\"{prof}\" ssid=\"{ssid}\"") == 0;
        }
        catch (Exception e) { Dbg.Log("direct", "file join: " + e.GetType().Name); return false; }
        finally { try { if (f.Length > 0) File.Delete(f); } catch { } }
    }

    /// <summary>
    /// The PC's normal Wi-Fi, remembered while it's on one (never a group), so it can always go back.
    /// </summary>
    public static string? Home()
    {
        var cur = Current()?.Profile;
        if (!string.IsNullOrEmpty(cur) && !IsGroupProfile(cur)) { if (Settings.Get("home_wifi") != cur) Settings.Set("home_wifi", cur); return cur; }
        // On a cable and not on Wi-Fi: it stays that way afterwards (its one radio is then free for hosting).
        if (Lan.HasCable()) return null;
        var h = Settings.Get("home_wifi");
        return h.Length > 0 ? h : null;
    }

    /// <summary>Deletes one of Velox's profiles (by name, on every adapter). True if it's gone.</summary>
    static bool DeleteProfile(string prof)
    {
        bool gone = WithWlan((h, ifs) =>
        {
            bool all = true;
            foreach (var g0 in ifs) { var g = g0; int r = WlanDeleteProfile(h, ref g, prof, IntPtr.Zero); if (r != 0 && r != NotFound) all = false; }
            return all;
        }, false);
        if (!gone) gone = Netsh($"wlan delete profile name=\"{prof}\"") == 0 || !ProfileExists(prof, out _);
        return gone;
    }

    /// <summary>Whether a profile exists, and its XML. Null result = couldn't tell.</summary>
    static bool? ProfileExistsOrUnknown(string prof, out string xml)
    {
        string x = "";
        var res = WithWlan<bool?>((h, ifs) =>
        {
            bool unknown = false;
            foreach (var g0 in ifs)
            {
                var g = g0; int flags = 0;
                int r = WlanGetProfile(h, ref g, prof, IntPtr.Zero, out var p, ref flags, out _);
                if (r == 0) { try { x = Marshal.PtrToStringUni(p) ?? ""; } finally { WlanFreeMemory(p); } return true; }
                if (r != NotFound) unknown = true;
            }
            return unknown ? null : false;
        }, null);
        xml = x;
        return res;
    }
    static bool ProfileExists(string prof, out string xml) => ProfileExistsOrUnknown(prof, out xml) == true;

    static string SsidIn(string xml)
    {
        try
        {
            var d = System.Xml.Linq.XDocument.Parse(xml);
            return d.Descendants().FirstOrDefault(e => e.Name.LocalName == "SSID")?.Elements().FirstOrDefault(e => e.Name.LocalName == "name")?.Value ?? "";
        }
        catch { return ""; }
    }

    static bool Reconnect(string home)
    {
        bool asked = WithWlan((h, ifs) => { var g = ifs[0]; var cp = new ConnParams { Mode = 0, Profile = home, BssType = 1 }; return WlanConnect(h, ref g, ref cp, IntPtr.Zero) == 0; }, false);
        if (!asked) Netsh($"wlan connect name=\"{home}\"");
        return asked;
    }

    /// <summary>What the Wi-Fi card is doing: 1 connected, 4 nothing, 5-8 connecting (-1: unknown).</summary>
    static int CardState() => WithWlan((h, ifs) =>
    {
        var g = ifs[0]; IntPtr d = IntPtr.Zero;
        try { return WlanQueryInterface(h, ref g, 6, IntPtr.Zero, out _, out d, IntPtr.Zero) == 0 ? Marshal.ReadInt32(d) : -1; }
        finally { if (d != IntPtr.Zero) WlanFreeMemory(d); }
    }, -1);

    /// <summary>Velox took this PC off its Wi-Fi (it joined a phone's group or another PC's hotspot) and hasn't brought it back.</summary>
    static volatile bool _away;

    /// <summary>
    /// Back on the home Wi-Fi, and checked (v0.2.4). Windows is asked again after 2.5 s only if its card is doing nothing:
    /// the first request sometimes has no effect at all, and waiting 10 s for it cost 12.7 s (24 Dec).
    /// </summary>
    public static bool GoHome(string? profile = null)
    {
        var home = !string.IsNullOrEmpty(profile) && !IsGroupProfile(profile) ? profile : Settings.Get("home_wifi");
        if (string.IsNullOrEmpty(home)) { _away = false; return false; }
        long t0 = Proto.NowMs(), asked = 0; int n = 0;
        while (Proto.NowMs() - t0 < 30_000)
        {
            if (Current()?.Profile == home)
            {
                Lan.Clear(); _away = false;
                Dbg.Log("home", $"back on {home} after {(Proto.NowMs() - t0) / 1000.0:0.0} s{(n > 1 ? $" (asked {n} times)" : "")}");
                return true;
            }
            int st = CardState();
            if (n == 0 || Proto.NowMs() - asked > (st is 4 or -1 ? 2_500 : 10_000))
            {
                if (n > 0) Dbg.Log("home", $"Windows isn't on {home} yet (card state {st}): asking again");
                Reconnect(home); asked = Proto.NowMs(); n++;
            }
            Thread.Sleep(250);
        }
        Dbg.Log("home", $"still not on {home} after 30 s");
        return false;
    }

    /// <summary>
    /// The net underneath (v0.2.4): Velox took this PC off its Wi-Fi, no link is open or being made for 10 s, and it's on
    /// nothing at all: it goes home, whatever went wrong before.
    /// </summary>
    public static void Guard() => Node.Bg(() =>
    {
        int idle = 0;
        while (true)
        {
            Thread.Sleep(1000);
            try
            {
                if (!_away || Hotspot.RadioOff() || Race.Running || Budget.AnyActive || Node.AllPeers().Any(p => p.ActiveRoute != null)) { idle = 0; continue; }
                if (Current() is { } c && !IsGroupProfile(c.Profile)) { _away = false; idle = 0; continue; }
                if (++idle < 10) continue;
                idle = 0;
                Dbg.Log("home", "this PC is on no network and no link is open: going home");
                foreach (var (prof, _) in Owned.All()) if (DeleteProfile(prof)) Owned.Remove(prof);
                GoHome();
            }
            catch (Exception e) { Dbg.Log("home", e.Message); }
        }
    }, "home-guard");

    public static void Leave(string ssid, string? restoreProfile) => Leave(ssid, restoreProfile, true);

    public static void Leave(string ssid, string? restoreProfile, bool rejoin)
    {
        var prof = ProfileName(ssid);
        if (DeleteProfile(prof)) Owned.Remove(prof);
        if (!rejoin) return;
        Lan.Clear();
        var home = !string.IsNullOrEmpty(restoreProfile) && !IsGroupProfile(restoreProfile) ? restoreProfile : Lan.HasCable() ? "" : Settings.Get("home_wifi");
        if (string.IsNullOrEmpty(home)) return;
        if (GoHome(home)) Node.Say($"Back on {home}");
        else Node.Say($"Could not reconnect to {home}; Windows may reconnect by itself.");
    }

    /// <summary>
    /// At startup: cleans up after a crash, a forced close or a power cut. Deletes only profiles that pass all
    /// three checks (in Velox's record, carry the Velox mark, hold the recorded network), and temp files whose
    /// Velox is no longer running.
    /// </summary>
    public static void Sweep()
    {
        try
        {
            if (Directory.Exists(TempDir))
                foreach (var f in Directory.GetFiles(TempDir, "join-*.xml"))
                {
                    var parts = Path.GetFileNameWithoutExtension(f).Split('-');
                    if (parts.Length >= 3 && int.TryParse(parts[1], out var pid) && long.TryParse(parts[2], out var ticks) && Alive(pid, ticks)) continue;
                    try { File.Delete(f); Dbg.Log("wlan", "removed an abandoned temp file"); } catch { }
                }
        }
        catch { }
        foreach (var (prof, ssid) in Owned.All())
        {
            if (Current()?.Profile == prof) { Dbg.Log("wlan", $"still on a leftover link ({ssid}); going home first"); Leave(ssid, null); continue; }
            var ex = ProfileExistsOrUnknown(prof, out var xml);
            if (ex == null) { Dbg.Log("wlan", $"couldn't check {prof}; trying again next start"); continue; }
            if (ex == false) { Owned.Remove(prof); continue; }                       // already gone: cleaned
            if (!prof.StartsWith(Mark) || SsidIn(xml) != ssid) { Owned.Remove(prof); Dbg.Log("wlan", $"{prof} no longer looks like Velox's; left alone"); continue; }
            if (DeleteProfile(prof)) { Owned.Remove(prof); Dbg.Log("wlan", $"removed leftover profile {prof}"); }
            else Dbg.Log("wlan", $"couldn't remove {prof}; trying again next start");
        }
    }

    static bool Alive(int pid, long ticks)
    {
        try { using var p = Process.GetProcessById(pid); return p.StartTime.ToUniversalTime().Ticks == ticks; }
        catch { return false; }
    }

    /// <summary>Profiles named like old Velox links ("DIRECT-…", no mark): Velox can't prove it made them, so it asks.</summary>
    public static List<string> OldLooking() => WithWlan((h, ifs) =>
    {
        var names = new HashSet<string>();
        foreach (var g0 in ifs)
        {
            var g = g0;
            if (WlanGetProfileList(h, ref g, IntPtr.Zero, out var list) != 0) continue;
            try
            {
                int n = Marshal.ReadInt32(list);
                for (int i = 0; i < n; i++)
                {
                    var name = Marshal.PtrToStringUni(list + 8 + i * 516) ?? "";
                    if (name.StartsWith("DIRECT-")) names.Add(name);
                }
            }
            finally { WlanFreeMemory(list); }
        }
        return names.ToList();
    }, new List<string>());

    public static int RemoveOld(List<string> names) => names.Count(DeleteProfile);

    /// <summary>This PC's address on a network (by its first three numbers), if any.</summary>
    public static string? LocalIpIn(string net)
    {
        try
        {
            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
                foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                    if (ua.Address.AddressFamily == AddressFamily.InterNetwork && Proto.Net(ua.Address.ToString()) == net) return ua.Address.ToString();
        }
        catch { }
        return null;
    }

    /// <summary>Every adapter's IPv4 addresses, for the debug log.</summary>
    public static string Addresses()
    {
        try
        {
            return string.Join("; ", NetworkInterface.GetAllNetworkInterfaces().Where(n => n.OperationalStatus == OperationalStatus.Up)
                .Select(n => n.Name + " " + string.Join(",", n.GetIPProperties().UnicastAddresses.Where(u => u.Address.AddressFamily == AddressFamily.InterNetwork).Select(u => u.Address.ToString())))
                .Where(x => x.Contains('.')));
        }
        catch { return ""; }
    }

    /// <summary>The name of the Wi-Fi card that's connected to [ssid], or null.</summary>
    static string? Card(string ssid)
    {
        try
        {
            if (Current() is not { } c || c.Profile != ProfileName(ssid) && c.Profile != ssid) return null;
            return NetworkInterface.GetAllNetworkInterfaces().FirstOrDefault(n => n.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 && n.OperationalStatus == OperationalStatus.Up && !n.Description.Contains("Virtual"))?.Name;
        }
        catch { return null; }
    }
    /// <summary>Windows looks around for networks: at most [ms].</summary>
    static void Look(int ms, string why)
    {
        int r = WithWlan((h, ifs) => { int e = -1; foreach (var g0 in ifs) { var g = g0; e = WlanScan(h, ref g, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero); } return e; }, -1);
        Dbg.Log("direct", $"looking around first ({why}){(r == 0 ? "" : $": Windows said {r}")}");
        if (r == 0) Budget.Sleep(ms);
    }

    /// <summary>This PC's address on [net] on a Wi-Fi card that's connected right now to [ssid], or null.</summary>
    static (string ip, string card)? AddressOn(string ssid, string net)
    {
        try
        {
            if (Current() is not { } c || c.Profile != ProfileName(ssid) && c.Profile != ssid) return null;
            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
                if (ni.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 && ni.OperationalStatus == OperationalStatus.Up)
                    foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                        if (ua.Address.AddressFamily == AddressFamily.InterNetwork && Proto.Net(ua.Address.ToString()) == net) return (ua.Address.ToString(), ni.Name);
        }
        catch { }
        return null;
    }

    /// <summary>
    /// Joins a phone's network and says this PC's address on it, but only once the phone answers there (v0.2.5.5). Every phone's group is
    /// 192.168.49.x: Windows kept the address from the last phone's, the new phone couldn't be reached on it, and it was called ready all the
    /// same (29 Dec, twice). So: on the card that's connected to this network; the phone has to answer; if it doesn't, the address is given
    /// back and a new one asked for; then left and joined once more. Null: [LastError] says why.
    /// </summary>
    /// <remarks>
    /// v0.2.5.6 (30 Dec: 40 s without an address, once on a channel the network had left): connecting, getting an address and the first answer
    /// are three steps now, each with its own time in the log and its own second try, and Windows looks around first when the channel is another
    /// one than last time.
    /// </remarks>
    public static string? JoinPhone(string ssid, string pass, string gip, int ms, int freq = 0)
    {
        long start = Proto.NowMs(), end = start + ms; var net = Proto.Net(gip); var before = LocalIpIn(net);
        if (before != null) Dbg.Log("direct", $"this PC still has {before} from another network with the same numbers");
        var last = Settings.Get("join_last").Split('|'); int lastFreq = last.Length == 2 && last[0] == ssid && int.TryParse(last[1], out var lf) ? lf : 0;
        if (freq > 0) Settings.Set("join_last", $"{ssid}|{freq}");
        Dbg.Log("direct", $"joining on {(freq > 0 ? Race.Band(freq) : "a channel the phone doesn't say")}{(lastFreq > 0 ? lastFreq == freq ? ", the same as last time" : $" (last time {Race.Band(lastFreq)})" : "")}");
        if (lastFreq > 0 && freq > 0 && lastFreq != freq) Look(2_500, "its channel changed");
        for (int round = 0; round < 3; round++)
        {
            if (Proto.NowMs() > end || Budget.Stopped) break;
            if (round > 0) { Dbg.Log("direct", "leaving and joining once more"); try { Netsh("wlan disconnect"); } catch { } Thread.Sleep(700); Look(2_500, "before joining again"); }
            if (!Join(ssid, pass)) { if (round == 0 && !Budget.Stopped) continue; return null; }
            long joined = Proto.NowMs(), askedAt = 0, on = 0; string? told = null; int no = 0; bool never = false;
            while (Proto.NowMs() < end && Proto.NowMs() - joined < 25_000 && !Budget.Stopped)
            {
                if (on == 0)
                {
                    if (Current() is { } cu && (cu.Profile == ProfileName(ssid) || cu.Profile == ssid)) { on = Proto.NowMs(); Dbg.Log("direct", $"connected {(on - joined) / 1000.0:0.0} s after asking{(cu.Channel > 0 ? $", channel {cu.Channel}" : "")}"); }
                    // Not even connected after 7 s: Windows looks on an old channel, or lost the question. Looked for and asked again.
                    else if (Proto.NowMs() - joined > 7_000 && round < 2) { never = true; Dbg.Log("direct", "not connected after 7 s"); break; }
                }
                if (AddressOn(ssid, net) is not { } a)
                {
                    // Connected, and nobody hands out an address: asked for again after 6 s, once.
                    if (on > 0 && askedAt == 0 && Proto.NowMs() - on > 6_000 && Card(ssid) is { } card)
                    {
                        askedAt = Proto.NowMs(); Dbg.Log("direct", "connected, but no address after 6 s: asking for one again");
                        try { Run("ipconfig", $"/renew \"{card}\"", 10_000); } catch (Exception e) { Dbg.Log("direct", "ipconfig: " + e.Message); }
                        Lan.Clear();
                    }
                    Thread.Sleep(300); continue;
                }
                if (told != a.ip) { told = a.ip; no = 0; Dbg.Log("direct", $"address {a.ip} on {a.card}, {(Proto.NowMs() - joined) / 1000.0:0.0} s after joining{(a.ip == before ? " (the same as before)" : "")}"); }
                if (Sender.Answers(gip)) { Lan.Clear(); Dbg.Log("direct", $"the phone answers on {gip} · {(Proto.NowMs() - start) / 1000.0:0.0} s"); return a.ip; }
                // It doesn't answer on this address within 2 s: a new one, once per round; then the network is left and joined again.
                if (++no >= 2 && askedAt == 0)
                {
                    askedAt = Proto.NowMs(); Dbg.Log("direct", $"the phone doesn't answer on {a.ip}: giving it back and asking for a new address");
                    try { Run("ipconfig", $"/release \"{a.card}\"", 6_000); Run("ipconfig", $"/renew \"{a.card}\"", 12_000); } catch (Exception e) { Dbg.Log("direct", "ipconfig: " + e.Message); }
                    Lan.Clear(); no = 0;
                }
                else if (askedAt > 0 && no >= 2) break;
                Thread.Sleep(500);
            }
            LastError = never || on == 0 ? "this PC couldn't connect to the phone's network" : told == null ? "nobody handed this PC an address there" : "the phone doesn't answer on it";
        }
        if (LastError.Length == 0) LastError = "this PC couldn't join the phone's network";
        return null;
    }
    static void Run(string exe, string args, int ms)
    {
        using var q = Process.Start(new ProcessStartInfo(exe, args) { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true });
        if (q == null) return; var o = q.StandardOutput.ReadToEndAsync(); if (!q.WaitForExit(ms)) { try { q.Kill(); } catch { } return; }
        if (q.ExitCode != 0) Dbg.Log("direct", $"{exe} {args.Split(' ')[0]}: {(o.Wait(500) ? o.Result.Trim().Split('\n')[^1].Trim() : q.ExitCode.ToString())}");
    }

    /// <summary>
    /// Waits for this PC's address on a network it just joined and returns it (null: none). v0.2.3: the address itself,
    /// never a list read a moment ago (an empty address made 4 of 6 PC ↔ PC sends fail), and with only a made-up
    /// 169.254 address after 6 s the network is left and joined once more ([rejoin]), which asks for one again.
    /// </summary>
    public static string? WaitForIp(string prefix, int ms, Func<bool>? rejoin = null)
    {
        var start = Proto.NowMs(); var end = start + ms; long selfSince = 0; bool again = false;
        while (Proto.NowMs() < end)
        {
            bool selfOnly = false;
            try
            {
                foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
                    foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                    {
                        if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                        var a = ua.Address.ToString();
                        if (a.StartsWith(prefix) && !(prefix == "192.168.137." && a == "192.168.137.1")) { Lan.Clear(); return a; }
                        if (ni.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 && ni.OperationalStatus == OperationalStatus.Up && a.StartsWith("169.254.")) selfOnly = true;
                    }
            }
            catch { }
            if (!selfOnly) selfSince = 0; else if (selfSince == 0) selfSince = Proto.NowMs();
            if (selfSince > 0 && Proto.NowMs() - selfSince > 6_000)
            {
                if (again || rejoin == null) { Dbg.Log("direct", "Wi-Fi has only a 169.254 address: nobody hands one out there"); LastError = "nobody handed this PC an address there"; return null; }
                again = true; selfSince = 0; end = Math.Max(end, Proto.NowMs() + 15_000);
                Dbg.Log("direct", "only a made-up address (169.254) after 6 s: leaving and joining once more");
                try { Netsh("wlan disconnect"); } catch { }
                Thread.Sleep(1200);
                if (!rejoin()) return null;
            }
            Thread.Sleep(300);
        }
        return null;
    }
}

/// <summary>Windows Mobile Hotspot control (PC hosts).</summary>
public static class Hotspot
{
    static NetworkOperatorTetheringManager? _mgr;
    /// <summary>Starting, stopping and renaming never overlap (v0.2.3: a clean-up ran into the next start).</summary>
    static readonly SemaphoreSlim Gate = new(1, 1);

    /// <summary>
    /// The name says whose hotspot it is: "Velox-…" is Velox's own and Velox closes it; any other name is yours, and
    /// Velox leaves it on, with your name and password.
    /// </summary>
    static bool OurName(string ssid) => ssid.StartsWith("Velox-");

    static NetworkOperatorTetheringManager? Mgr()
    {
        if (_mgr != null) return _mgr;
        try
        {
            var prof = NetworkInformation.GetInternetConnectionProfile() ?? NetworkInformation.GetConnectionProfiles().FirstOrDefault(x => x.GetNetworkConnectivityLevel() != NetworkConnectivityLevel.None);
            return prof == null ? null : NetworkOperatorTetheringManager.CreateFromConnectionProfile(prof);
        }
        catch { return null; }
    }

    /// <summary>The hotspot's address is there: it's really on, whatever Windows' settings page shows.</summary>
    public static bool AddressUp() => Wlan.LocalIpIn("192.168.137.") == "192.168.137.1";
    static bool Says() { try { return Mgr()?.TetheringOperationalState == TetheringOperationalState.On; } catch { return false; } }
    /// <summary>Velox's own hotspot is on.</summary>
    public static bool OursOn { get { try { return (Says() || AddressUp()) && OurName(Mgr()?.GetCurrentAccessPointConfiguration().Ssid ?? ""); } catch { return false; } } }
    /// <summary>A Mobile Hotspot is on (started by anyone).</summary>
    public static bool AnyOn() => Says() || AddressUp();
    /// <summary>Windows' own word alone: a Wi-Fi Direct group of this PC has the same address.</summary>
    public static bool Really => Says();
    /// <summary>Your hotspot's name, for what must not stand in a recording.</summary>
    public static string NameNow() { try { return Mgr()?.GetCurrentAccessPointConfiguration().Ssid ?? ""; } catch { return ""; } }
    static void LogState(string when) => Dbg.Log("hotspot", $"{when}: Windows says {(Says() ? "on" : "off")}, its address is {(AddressUp() ? "there" : "gone")}");

    /// <summary>
    /// Ready for someone to join: the address 192.168.137.1 is there and Windows listens for address requests (UDP 67).
    /// Telling the other device to join a second too early left it without an address. At most 5 s.
    /// </summary>
    static async Task Ready()
    {
        var t0 = Proto.NowMs(); bool addr = false, dhcp = false;
        while (Proto.NowMs() - t0 < 5000)
        {
            addr = AddressUp();
            try { dhcp = System.Net.NetworkInformation.IPGlobalProperties.GetIPGlobalProperties().GetActiveUdpListeners().Any(x => x.Port == 67); } catch { }
            if (addr && dhcp) break;
            await Task.Delay(150);
        }
        Lan.Clear();
        Dbg.Log("hotspot", $"ready after {(Proto.NowMs() - t0) / 1000.0:0.0} s (address {(addr ? "yes" : "no")}, hands out addresses {(dhcp ? "yes" : "not seen")})");
    }

    public record Result(string? Error, string Ssid, string Pass, bool Reused, bool Restarted = false);

    /// <summary>
    /// The band the phone sees on this hotspot when it's already on it (MHz), else 0. Set by the caller before
    /// StartAsync: a hotspot that is on is restarted only if the phone really sees 2.4 GHz.
    /// </summary>
    public static volatile Func<int>? PhoneBand;

    static string FailKey() => "hs5fail_" + (Wlan.Current()?.Profile ?? "cable");
    /// <summary>5 GHz failed here lately (this PC, this router or cable): not tried again for an hour, except in a test (a test tries everything).</summary>
    static bool Failed5Lately() => !Race.Running && Proto.NowMs() > Race.HelpingUntil && long.TryParse(Settings.Get(FailKey()), out var at) && Proto.NowMs() - at < 3600_000;

    /// <summary>
    /// The hotspot's name and password are Windows' own (Settings → Mobile hotspot), never renamed: they're unique to
    /// this PC, the same every time (Android remembers your approval) and exactly what Windows Settings shows.
    /// </summary>
    public static (string ssid, string pass) Credentials()
    {
        try
        {
            var prof = NetworkInformation.GetInternetConnectionProfile() ?? NetworkInformation.GetConnectionProfiles().FirstOrDefault();
            if (prof != null)
            {
                var c = NetworkOperatorTetheringManager.CreateFromConnectionProfile(prof).GetCurrentAccessPointConfiguration();
                return (c.Ssid, c.Passphrase);
            }
        }
        catch { }
        return ("", "");
    }

    /// <summary>Finds a connection Windows can share. Waits a little for the internet profile after a Wi-Fi switch.</summary>
    static async Task<NetworkOperatorTetheringManager?> Manager(Action<string>? say)
    {
        try { Dbg.Log("hotspot", $"sharing {NetworkInformation.GetInternetConnectionProfile()?.ProfileName ?? "no internet connection (none found)"}'s internet"); } catch { }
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

    /// <summary>
    /// Starts Windows' Mobile Hotspot under its own name and password, on 5 GHz whenever the card takes it. If 5 GHz
    /// fails, the band goes to Any (Windows picks) and Velox says so. Your band setting comes back afterwards.
    /// (ssid/pass are ignored: kept so callers don't change.)
    /// </summary>
    public static async Task<Result> StartAsync(string ssid, string pass, Action<string>? say = null)
    {
        await Gate.WaitAsync();
        try
        {
            LogState("before starting");
            var res = await StartNow(say);
            if (res.Error == null) await Ready();
            return res;
        }
        catch (IOException e) { return new(e.Message, "", "", false); }
        finally { Gate.Release(); }
    }

    static async Task<Result> StartNow(Action<string>? say)
    {
        string ssid, pass;
        var bandHint = PhoneBand; PhoneBand = null;   // for this start only
        var mgr = await Manager(say);
        if (mgr == null) return new("Windows found no connection it can share. Mobile Hotspot needs the PC to be online (Wi-Fi or Ethernet).", "", "", false);
        _mgr = mgr;
        var cur = mgr.GetCurrentAccessPointConfiguration();
        ssid = cur.Ssid; pass = cur.Passphrase;
        bool bandApi = ApiInformation.IsMethodPresent("Windows.Networking.NetworkOperators.NetworkOperatorTetheringAccessPointConfiguration", "IsBandSupported");
        bool can5 = false;
        try { can5 = bandApi && cur.IsBandSupported(TetheringWiFiBand.FiveGigahertz); } catch { }
        bool is5 = false;
        try { is5 = bandApi && cur.Band == TetheringWiFiBand.FiveGigahertz; } catch { }
        if (mgr.TetheringOperationalState == TetheringOperationalState.On && OurName(ssid))
        {
            Dbg.Log("hotspot", $"on already, and it's Velox's own ({ssid})");
            return new(null, ssid, pass, false);
        }
        if (mgr.TetheringOperationalState == TetheringOperationalState.On)
        {
            // Yours, turned on by hand: it stays on afterwards. But 5 GHz comes first: many people just turn it on and
            // never see which band it uses, so Velox moves it there (devices on it drop for a few seconds); if that
            // fails, back to how it was.
            if (is5 || !can5) { _origBand = null; Dbg.Log("hotspot", $"already on ({(is5 ? "5 GHz" : "this card can't host 5 GHz")})"); return new(null, ssid, pass, true); }
            int seen = 0;
            try { seen = bandHint?.Invoke() ?? 0; } catch { }
            if (seen >= 4900) { _origBand = null; Dbg.Log("hotspot", $"already on, and the phone sees 5 GHz ({seen} MHz): left as it is"); return new(null, ssid, pass, true); }
            if (Failed5Lately()) { _origBand = null; say?.Invoke("Hotspot on 2.4 GHz (slow): 5 GHz didn't start on this PC lately."); return new(null, ssid, pass, true); }
            _origBand = cur.Band;
            Dbg.Log("hotspot", "your hotspot isn't set to 5 GHz: restarting it there");
            try { await mgr.StopTetheringAsync(); } catch { }
            await Task.Delay(1500);
            var r5 = await StartOn(mgr, TetheringWiFiBand.FiveGigahertz, bandApi);
            if (r5.Status == TetheringOperationStatus.Success) { say?.Invoke("Your hotspot was on 2.4 GHz: moved to 5 GHz"); Settings.Set(FailKey(), ""); return new(null, ssid, pass, true, Restarted: true); }
            Dbg.Log("hotspot", $"5 GHz restart failed: {r5.Status}; back to the band it had");
            // "Wi-Fi off" means not ready, not "can't": never remembered (v0.2.5).
            if (r5.Status != TetheringOperationStatus.WiFiDeviceOff) Settings.Set(FailKey(), Proto.NowMs().ToString());
            var back = await StartOn(mgr, _origBand ?? TetheringWiFiBand.Auto, bandApi);
            if (back.Status == TetheringOperationStatus.Success) { say?.Invoke("Hotspot on 2.4 GHz (slow): 5 GHz didn't start on this PC."); return new(null, ssid, pass, true); }
            return new(StartError(back), ssid, pass, true);
        }
        _origBand = null;
        try { if (bandApi) _origBand = cur.Band; } catch { }
        // v0.2.1: Velox's own hotspot runs as "Velox-" + your hotspot's name, so a phone that saved your hotspot for
        // internet never hops onto Velox's by itself. Your name comes back when Velox turns it off.
        if (!OurName(ssid) && ssid.Length > 0)
            try
            {
                var nn = "Velox-" + ssid; if (System.Text.Encoding.UTF8.GetByteCount(nn) > 32) nn = nn[..Math.Min(nn.Length, 32)];
                while (System.Text.Encoding.UTF8.GetByteCount(nn) > 32) nn = nn[..^1];
                var cfg = mgr.GetCurrentAccessPointConfiguration(); cfg.Ssid = nn; await mgr.ConfigureAccessPointAsync(cfg);
                Settings.Set("hs_orig_name", ssid);
                Dbg.Log("hotspot", $"hotspot named {nn} for Velox (yours: {ssid})");
                ssid = nn;
            }
            catch (Exception e) { Dbg.Log("hotspot", "rename: " + e.Message); }
        else if (ssid.StartsWith("Velox-")) Dbg.Log("hotspot", $"this PC's hotspot is called {ssid} (an old Velox name): used as it is");
        // A PC on a cable often has its Wi-Fi radio off: turn it on first (Windows asks the app, not the user).
        if (await WifiRadioOn(say)) await Task.Delay(1500);
        NetworkOperatorTetheringOperationResult r;
        if (can5 && Failed5Lately()) Dbg.Log("hotspot", "5 GHz failed here lately: starting with the band on Any");
        if (can5 && !Failed5Lately())
        {
            r = await StartOn(mgr, TetheringWiFiBand.FiveGigahertz, bandApi);
            // "Wi-Fi off" also shows for a few seconds after the PC leaves a Wi-Fi Direct group: wait and try again.
            // (v0.2.5: for up to 15 s. After one more try it fell to 2.4 GHz and 8 MB/s, twice on 26 Dec.)
            for (long t0 = Proto.NowMs(); r.Status == TetheringOperationStatus.WiFiDeviceOff && Proto.NowMs() - t0 < 15_000 && !Budget.Stopped;)
            {
                if (Proto.NowMs() - t0 < 1_000) await WifiRadioOn(say, force: true);
                await Task.Delay(2500); Budget.Progress();
                r = await Limited(mgr);
                Dbg.Log("hotspot", $"5 GHz again after {(Proto.NowMs() - t0) / 1000.0:0.0} s: {r.Status}");
            }
            if (r.Status == TetheringOperationStatus.Success) { Dbg.Log("hotspot", "started on 5 GHz"); Settings.Set(FailKey(), ""); return new(null, ssid, pass, false); }
            Dbg.Log("hotspot", $"5 GHz: {r.Status} {r.AdditionalErrorMessage}".Trim());
            if (r.Status != TetheringOperationStatus.WiFiDeviceOff) Settings.Set(FailKey(), Proto.NowMs().ToString());
            say?.Invoke("Windows wouldn't start the hotspot on 5 GHz; starting it with the band on Any (likely 2.4 GHz: slower)…");
            await Task.Delay(1000);
        }
        r = await StartOn(mgr, TetheringWiFiBand.Auto, bandApi);
        if (r.Status == TetheringOperationStatus.WiFiDeviceOff)
        {
            await WifiRadioOn(say, force: true);
            await Task.Delay(2500);
            r = await Limited(mgr);
        }
        if (r.Status == TetheringOperationStatus.Success) { Dbg.Log("hotspot", "started with the band on Any"); return new(null, ssid, pass, false); }
        return new(StartError(r), ssid, pass, false);
    }

    /// <summary>Sets the band (name and password stay Windows' own) and starts the hotspot.</summary>
    static async Task<NetworkOperatorTetheringOperationResult> StartOn(NetworkOperatorTetheringManager mgr, TetheringWiFiBand band, bool bandApi)
    {
        if (bandApi)
            try { var c = mgr.GetCurrentAccessPointConfiguration(); c.Band = band; await mgr.ConfigureAccessPointAsync(c); }
            catch (Exception e) { Dbg.Log("hotspot", $"band {band}: {e.Message}"); }
        return await Limited(mgr);
    }
    /// <summary>Windows sometimes never answers to starting its hotspot (v0.2.5.7): 25 s or Stop, then it's given up. Should it come up later all the same, it's closed.</summary>
    static async Task<NetworkOperatorTetheringOperationResult> Limited(NetworkOperatorTetheringManager mgr)
    {
        var t = mgr.StartTetheringAsync().AsTask(); long t0 = Proto.NowMs();
        while (!t.IsCompleted && Proto.NowMs() - t0 < 25_000 && !Budget.Stopped) { await Task.WhenAny(t, Task.Delay(300)); Budget.Progress(); }
        if (t.IsCompleted) return await t;
        Dbg.Log("hotspot", $"Windows didn't answer to starting it in {(Proto.NowMs() - t0) / 1000} s: given up");
        _ = t.ContinueWith(async x => { if (x.Status == TaskStatus.RanToCompletion && x.Result.Status == TetheringOperationStatus.Success) { Dbg.Log("hotspot", "it came up after all, too late: closing it"); try { await mgr.StopTetheringAsync(); } catch { } } });
        throw new IOException(Budget.Stopped ? "stopped" : "Windows didn't start its hotspot in 25 s. Switching this PC's Wi-Fi off and on often helps");
    }

    static TetheringWiFiBand? _origBand;

    /// <summary>Why Mobile Hotspot didn't start, in plain words.</summary>
    static string StartError(NetworkOperatorTetheringOperationResult r)
    {
        var why = r.Status switch
        {
            TetheringOperationStatus.WiFiDeviceOff => Wlan.Current() == null
                ? "Windows says \"Wi-Fi is off\", even with it on: this PC's Wi-Fi isn't connected to any network, and many cards then refuse to host (5 GHz above all). Connect its Wi-Fi to your router, keep the cable, and try again"
                : "Windows says \"Wi-Fi is off or busy\" (it says that for a band the card won't host right now too)",
            TetheringOperationStatus.MobileBroadbandDeviceOff => "the connection Windows shares is off",
            TetheringOperationStatus.OperationInProgress => "Windows is still changing the hotspot; try again in a few seconds",
            TetheringOperationStatus.BluetoothDeviceOff => "Mobile hotspot is set to share over Bluetooth; switch it to Wi-Fi in Windows Settings",
            _ => $"Windows said {r.Status}"
        };
        var extra = string.IsNullOrWhiteSpace(r.AdditionalErrorMessage) ? "" : $" ({r.AdditionalErrorMessage.Trim()})";
        // A band this Wi-Fi card can't host (5 GHz on many cards when its Wi-Fi isn't connected) fails the same way.
        return $"Mobile Hotspot did not start: {why}{extra}.";
    }

    /// <summary>Turns the Wi-Fi radio on if it's off. True if it was off and is now on.</summary>
    /// <summary>True while Velox turned the Wi-Fi radio on for a link (it goes back off afterwards).</summary>
    public static volatile bool RadioByUs;

    /// <summary>
    /// Makes sure this PC's Wi-Fi radio is on, turning it on if it's switched off (Quick Settings, airplane mode).
    /// Null if it's on; otherwise why it can't be (no Wi-Fi card, adapter disabled, a hardware switch, Windows said no).
    /// </summary>
    public static string? EnsureRadio(Action<string>? say = null)
    {
        try
        {
            return Task.Run(async () =>
            {
                var access = await Windows.Devices.Radios.Radio.RequestAccessAsync();
                if (access != Windows.Devices.Radios.RadioAccessStatus.Allowed) return Wlan.HasWifi() ? null : "this PC has no working Wi-Fi card";
                var radios = (await Windows.Devices.Radios.Radio.GetRadiosAsync()).Where(r => r.Kind == Windows.Devices.Radios.RadioKind.WiFi).ToList();
                if (radios.Count == 0) return "this PC has no Wi-Fi card (or it's disabled in Device Manager)";
                var radio = radios[0];
                if (radio.State == Windows.Devices.Radios.RadioState.On) return null;
                if (radio.State == Windows.Devices.Radios.RadioState.Disabled) return "this PC's Wi-Fi is disabled (a hardware switch or Device Manager)";
                say?.Invoke("Turning this PC's Wi-Fi on…");
                var res = await radio.SetStateAsync(Windows.Devices.Radios.RadioState.On);
                Dbg.Log("radio", $"Wi-Fi radio on: {res}");
                if (res != Windows.Devices.Radios.RadioAccessStatus.Allowed) return $"Windows didn't let Velox turn Wi-Fi on ({res})";
                RadioByUs = true;
                // The adapter needs a moment after the radio comes on.
                for (int i = 0; i < 20 && !Wlan.HasWifi(); i++) await Task.Delay(250);
                await Task.Delay(1500);
                return (string?)null;
            }).GetAwaiter().GetResult();
        }
        catch (Exception e) { Dbg.Log("radio", $"couldn't check the Wi-Fi radio: {e.GetType().Name} {e.Message}".Trim()); return null; }
    }

    static (long at, string? why) _card;
    /// <summary>
    /// A quick check (no changes) of the Wi-Fi card that Wi-Fi Direct and the hotspot both need. Null: usable (on,
    /// or off but Velox can turn it on). Otherwise why not. Cached for 3 s.
    /// </summary>
    /// <summary>When you switched this PC's Wi-Fi off (not Velox): 0 if it's on.</summary>
    public static long RadioOffAt;
    static long _selfOffAt;
    public static bool RadioOff() => RadioOffAt > 0;

    static Windows.Devices.Radios.Radio? _radio;   // kept for as long as Velox runs (a dropped one stops reporting)

    /// <summary>
    /// Follows the Wi-Fi radio (checked twice a second): switched off by you while a chosen Wi-Fi Direct link is up
    /// → the link check runs at once and the "turning it back on in 5 s" card shows.
    /// </summary>
    public static void WatchRadio() => Node.Bg(() =>
    {
        var last = Windows.Devices.Radios.RadioState.Unknown;
        while (true)
        {
            try
            {
                _radio ??= Task.Run(async () => (await Windows.Devices.Radios.Radio.GetRadiosAsync()).FirstOrDefault(r => r.Kind == Windows.Devices.Radios.RadioKind.WiFi)).GetAwaiter().GetResult();
                var st = _radio?.State ?? Windows.Devices.Radios.RadioState.Unknown;
                if (st != last)
                {
                    Dbg.Log("radio", $"Wi-Fi radio: {st}");
                    if (st == Windows.Devices.Radios.RadioState.On) { if (RadioOffAt > 0) { RadioOffAt = 0; RouteSwitch.OnRadioOn(); } }
                    else if (st == Windows.Devices.Radios.RadioState.Off)
                    {
                        RadioOffAt = Proto.NowMs();
                        if (Proto.NowMs() - _selfOffAt > 5000 && last == Windows.Devices.Radios.RadioState.On)
                        {
                            Dbg.Log("radio", "you switched this PC's Wi-Fi off");
                            RouteSwitch.CheckNow();
                        }
                    }
                    last = st;
                }
                if (_radio == null) Thread.Sleep(5000);
            }
            catch (Exception e) { Dbg.Log("radio", "watch: " + e.Message); _radio = null; Thread.Sleep(5000); }
            Thread.Sleep(500);
        }
    }, "radio-watch");

    /// <summary>The last card check, without checking again (for the UI).</summary>
    public static string? CardCached => _card.why;

    public static string? CardProblem()
    {
        if (Proto.NowMs() - _card.at < 3000) return _card.why;
        string? why;
        try
        {
            why = Task.Run(async () =>
            {
                var radios = (await Windows.Devices.Radios.Radio.GetRadiosAsync()).Where(r => r.Kind == Windows.Devices.Radios.RadioKind.WiFi).ToList();
                if (radios.Count == 0) return Wlan.HasWifi() ? null : "this PC's Wi-Fi card is disabled or missing (Device Manager)";
                if (radios[0].State == Windows.Devices.Radios.RadioState.Disabled) return "this PC's Wi-Fi is disabled (a hardware switch or Device Manager)";
                return (string?)null;
            }).GetAwaiter().GetResult();
        }
        catch { why = Wlan.HasWifi() ? null : "this PC has no Wi-Fi card"; }
        _card = (Proto.NowMs(), why);
        return why;
    }

    /// <summary>Turns the Wi-Fi radio back off if Velox turned it on (you had it off).</summary>
    public static void RestoreRadio()
    {
        if (!RadioByUs) return;
        RadioByUs = false;
        try
        {
            Task.Run(async () =>
            {
                foreach (var radio in await Windows.Devices.Radios.Radio.GetRadiosAsync())
                    if (radio.Kind == Windows.Devices.Radios.RadioKind.WiFi) { _selfOffAt = Proto.NowMs(); var r = await radio.SetStateAsync(Windows.Devices.Radios.RadioState.Off); Dbg.Log("radio", $"Wi-Fi radio back off: {r}"); }
            }).Wait(5000);
        }
        catch (Exception e) { Dbg.Log("radio", e.Message); }
    }

    public static async Task<bool> WifiRadioOn(Action<string>? say = null, bool force = false)
    {
        try
        {
            var access = await Windows.Devices.Radios.Radio.RequestAccessAsync();
            if (access != Windows.Devices.Radios.RadioAccessStatus.Allowed) { Dbg.Log("hotspot", $"radio access: {access}"); return false; }
            foreach (var radio in await Windows.Devices.Radios.Radio.GetRadiosAsync())
            {
                if (radio.Kind != Windows.Devices.Radios.RadioKind.WiFi) continue;
                if (radio.State == Windows.Devices.Radios.RadioState.On && !force) return false;
                if (radio.State != Windows.Devices.Radios.RadioState.On)
                {
                    say?.Invoke("Turning this PC's Wi-Fi on…");
                    var res = await radio.SetStateAsync(Windows.Devices.Radios.RadioState.On);
                    Dbg.Log("hotspot", $"Wi-Fi radio on: {res}");
                    return res == Windows.Devices.Radios.RadioAccessStatus.Allowed;
                }
                return force;
            }
        }
        catch (Exception e) { Dbg.Log("hotspot", "radio: " + e.Message); }
        return false;
    }

    /// <summary>Puts your hotspot's own name back (after Velox ran it as "Velox-…"), only while it's off.</summary>
    static async Task RestoreName(NetworkOperatorTetheringManager mgr)
    {
        var orig = Settings.Get("hs_orig_name");
        if (orig.Length == 0) return;
        try
        {
            if (mgr.TetheringOperationalState == TetheringOperationalState.On) return;   // never while it runs
            var cfg = mgr.GetCurrentAccessPointConfiguration(); cfg.Ssid = orig; await mgr.ConfigureAccessPointAsync(cfg);
            Settings.Set("hs_orig_name", "");
            Dbg.Log("hotspot", $"name put back: {orig}");
        }
        catch (Exception e) { Dbg.Log("hotspot", "name back: " + e.Message); }
    }

    /// <summary>At every start: a Velox hotspot left on by a crash is closed, and your hotspot's name comes back.</summary>
    public static async Task CleanStart()
    {
        LogState("at start");
        if (OursOn) { Dbg.Log("hotspot", "a hotspot of Velox's was still on from before: closing it"); await StopAsync(); }
        else { await Gate.WaitAsync(); try { if (Mgr() is { } m) await RestoreName(m); } finally { Gate.Release(); } }
    }

    /// <summary>
    /// Closes Velox's own hotspot and makes sure it's really gone. Yours stays on, unless [any]: you picked Router by
    /// hand and nobody else is on it.
    /// </summary>
    public static async Task StopAsync(bool any = false)
    {
        await Gate.WaitAsync();
        try
        {
            var mgr = Mgr();
            if (mgr == null) return;
            string ssid = ""; try { ssid = mgr.GetCurrentAccessPointConfiguration().Ssid; } catch { }
            bool on = Says() || AddressUp();
            if (on && (OurName(ssid) || any))
            {
                for (int i = 0; i < 2; i++)
                {
                    try { await mgr.StopTetheringAsync().AsTask().WaitAsync(TimeSpan.FromSeconds(10)); } catch (Exception e) { Dbg.Log("hotspot", "stop: " + e.Message); }
                    for (var end = Proto.NowMs() + 5000; Proto.NowMs() < end && (AddressUp() || Says() || Clients() > 0);) await Task.Delay(150);
                    if (!AddressUp() && !Says() && Clients() == 0) break;
                    Dbg.Log("hotspot", "still on after stopping it: once more");
                }
                Lan.Clear();
                LogState($"closed {ssid}");
            }
            await RestoreName(mgr);
            // Your band setting comes back (for a hotspot you turned on, it applies the next time it starts).
            if (_origBand is { } b)
                try { var cfg = mgr.GetCurrentAccessPointConfiguration(); cfg.Band = b; await mgr.ConfigureAccessPointAsync(cfg); } catch { }
            _mgr = null; _origBand = null;
        }
        finally { Gate.Release(); }
    }

    /// <summary>Switches your own Mobile Hotspot on again, as it was: nothing about it is changed.</summary>
    public static bool OpenYours()
    {
        try { var m = Mgr(); if (m == null) return false; if (Says()) return true; var t = m.StartTetheringAsync().AsTask(); return t.Wait(15_000) && t.Result.Status == TetheringOperationStatus.Success; }
        catch (Exception e) { Dbg.Log("hotspot", "on again: " + e.Message); return false; }
    }
    /// <summary>How many devices are on the hotspot right now (0 if Windows doesn't say).</summary>
    public static int Clients() { try { return (int)(Mgr()?.ClientCount ?? 0); } catch { return 0; } }
}

/// <summary>
/// Route race / speed test: Router, Hotspot (PC hosts), Wi-Fi Direct (phone hosts).
/// Quick mode (all routes): 2/4/8 streams for 1 s each way, then 2 s with the best count.
/// Deep mode (one route): 1/2/4/8 streams for 3 s each way, plus link info and a verdict.
/// </summary>
public static class Race
{
    static int _running;
    /// <summary>The device the last test was with (for the results card in its chat).</summary>
    public static Peer? LastPeer;
    /// <summary>The device the running test is with (the panel belongs to the open chat).</summary>
    public static volatile Peer? TestPeer;
    /// <summary>The phone's own test with this PC ended (v0.2.1 test_end).</summary>
    public static void RemoteEnded(Peer p)
    {
        if (RemoteWith == p.Id) { RemoteWith = null; Interlocked.Exchange(ref EtaAt, 0); }
        JoinWait.Done(p, "its test ended"); Dbg.Log("test", $"{p.Name}: its test ended"); Node.Publish();
    }

    /// <summary>The device that runs a test with this PC right now (the row in the list fills with it), and when it last said something.</summary>
    public static volatile string? RemoteWith; static long _remoteAt;
    public static void RemoteLine(Peer p, string s, int left)
    {
        if (Running) return;
        if (s.Contains(Logs.Divider + " Test ")) { RemoteWith = p.Id; Interlocked.Exchange(ref StartedAt, Proto.NowMs()); Interlocked.Exchange(ref EtaAt, 0); JoinWait.Done(p, "a new test starts"); }
        if (RemoteWith != p.Id) return;
        Interlocked.Exchange(ref _remoteAt, Proto.NowMs());
        if (left > 0) Eta(left);
    }
    /// <summary>A test with [p] is going on, here or there. It also ends by itself: a lost "ended" message can't leave the row filling.</summary>
    // (v0.2.5: not after 30 quiet seconds any more, but when its own estimate is over by a minute.)
    static bool RemoteOn => RemoteWith != null && Proto.NowMs() < Math.Max(Interlocked.Read(ref _remoteAt) + 30_000, Interlocked.Read(ref EtaAt) is var e && e > 0 ? e + 60_000 : 0);
    public static bool TestingWith(Peer p) => (Running && ReferenceEquals(TestPeer, p)) || (RemoteWith == p.Id && RemoteOn);
    /// <summary>The device a test runs with right now, here or there, or null.</summary>
    public static Peer? With => Running ? TestPeer : RemoteOn && RemoteWith is { } id ? Node.PeerFor(id) : null;

    /// <summary>The phone (or the other PC) that asked for a test, or the one it's with, hears what it waits for.</summary>
    public static void OnWait(Peer p, string why) { if (why == _waitSaid) return; _waitSaid = why; if (why.Length > 0) Node.Say($"{p.Name}: {why}"); }
    static string _waitSaid = "";

    /// <summary>Another PC tested with this one and sends the result: the same card here, and the same records.</summary>
    public static void Shared(Peer p, JsonObject j)
    {
        RemoteEnded(p);
        if (j["routes"] is not JsonArray a) return;
        if (TooOld(p)) { p.Add(new InfoItem($"{p.Name}'s speed test isn't shown: update Velox on {p.Name} first")); return; }
        foreach (var o in a.OfType<JsonObject>())
        {
            var m = (JsonObject)o.DeepClone(); (m["up"], m["down"]) = (Proto.D(o, "down"), Proto.D(o, "up"));
            if (Proto.S(j, "unclean").Length == 0) RouteSwitch.SaveRace(p, m);
        }
        if (Proto.S(j, "unclean").Length == 0) Mover.Forget(p);
        SharedResult?.Invoke(p, j);
    }
    public static event Action<Peer, JsonObject>? SharedResult;
    public static bool Running => Volatile.Read(ref _running) == 1;
    /// <summary>The other device's test uses this PC until then (v0.2.4).</summary>
    public static long HelpingUntil;
    static bool _btMode;
    public static event Action<JsonObject>? Finished;

    /// <summary>The test without a shared router: Bluetooth sets up each link in turn; then we reconnect on the best.</summary>
    static void BtRace(Peer p, HashSet<string> want, bool deep, JsonArray routes)
    {
        Node.Say("No shared router: testing over links set up by Bluetooth. The connection drops between tests and comes back.");
        if (p.ActiveRoute != null) { RouteSwitch.Deactivate(p); Thread.Sleep(3000); }
        if (want.Contains("router")) routes.Add(Entry("router", false, note: "not on the same Wi-Fi network"));
        if (want.Contains("hotspot"))
        {
            Node.Say("PC hotspot (set up over Bluetooth)…");
            routes.Add(BtLeg(p, "hotspot", deep, () => Beacon.LinkHotspot(p, 24_000)));
        }
        if (want.Contains("direct"))
        {
            Node.Say("Wi-Fi Direct (set up over Bluetooth)…");
            routes.Add(Wlan.HasWifi() ? BtLeg(p, "direct", deep, () => Beacon.ConnectToPhone(p))
                                      : Entry("direct", false, note: "this PC has no Wi-Fi adapter"));
        }
    }

    /// <summary>One route of the race: at most 35 s (80 s on its own), "not in time" otherwise.</summary>
    // Shares of the 90 s: router 10, hotspot 35, Wi-Fi Direct 40, 5 left to clean up and report.
    static JsonObject Leg(string route, bool deep, Func<JsonObject> f)
    {
        try { return Budget.Step(deep ? 180_000 : route == "direct" ? 40_000 : Math.Max(35_000, Budget.Left() - 3000), f); }
        catch (OutOfTimeException e) when (!Budget.Stopped)
        {
            var why = e.Message == "stalled" ? "nothing happened for 20 s" : "not in time";
            Node.Say($"{Label(route)}: didn't work ({why})");
            return Entry(route, false, note: why);
        }
    }

    static JsonObject BtLeg(Peer p, string route, bool deep, Func<bool> link) => Leg(route, deep, () => BtLegRun(p, route, deep, link));

    static JsonObject BtLegRun(Peer p, string route, bool deep, Func<bool> link)
    {
        try
        {
            if (!Budget.RunWithin(link, 25_000)) return Entry(route, false, note: "could not set it up over Bluetooth in time");
            var real = Node.AllPeers().FirstOrDefault(x => x.ActiveRoute == route && x.Control != null) ?? p;
            var ip = real.Ip;
            if (ip == null) return Entry(route, false, note: "no address on the link");
            double rtt = Speed.TcpRttMs(ip);
            var (up, down, n) = Measure(real, route, ip, deep);
            var res = Measured(route, up, down, rtt, "set up over Bluetooth", n);
            SayResult(real, res);
            return res;
        }
        finally
        {
            var real = Node.AllPeers().FirstOrDefault(x => x.ActiveRoute == route) ?? p;
            RouteSwitch.Deactivate(real);
            Thread.Sleep(1500);
        }
    }
    public static readonly string[] All = { "router", "direct", "hotspot" };
    /// <summary>What a whole test with [p] covers: with real Wi-Fi Direct second, when both have it switched on.</summary>
    public static string[] AllWith(Peer? p) => Wfd.With(p) ? p!.Plat == "windows" ? new[] { "router", Wfd.Key, "hotspot" } : new[] { "router", Wfd.Key, "direct", "hotspot" } : All;

    /// <summary>About when the running test will be done ("about N min left", and the filling row).</summary>
    public static long EtaAt, StartedAt;
    public static void Eta(int secs) => Interlocked.Exchange(ref EtaAt, Proto.NowMs() + secs * 1000L);
    public static string LeftText { get { long e = Interlocked.Read(ref EtaAt); if (e == 0) return ""; return JoinWait.PeerId != null ? "needs a tap" : LeftWords((e - Proto.NowMs()) / 1000, Part, false); } }
    /// <summary>In words, and never against the bar beside it (v0.2.5.3).</summary>
    public static string LeftWords(long s, double part, bool tap) => s < -4 ? (tap ? "waiting for a tap" : "taking longer than usual") : s >= 45 ? $"about {(s + 30) / 60} min left" : part >= 0.9 ? "nearly done" : "less than a minute left";
    /// <summary>How far the running test is, 0 to 1, by the time it usually takes.</summary>
    public static double Part { get { long now = Proto.NowMs(), a = Math.Max(0, now - Interlocked.Read(ref StartedAt)), l = Math.Max(4000, Interlocked.Read(ref EtaAt) - now); return Math.Clamp((double)a / (a + l), 0, 0.97); } }

    static int _lineNo;
    static readonly string LineRun = Guid.NewGuid().ToString("N")[..8];
    /// <summary>A line for the other device's log, numbered like all of them (v0.2.4: those between two PCs weren't).</summary>
    public static void Mirror(Peer p, string text) => Queue(p, Proto.Obj(("t", "test_line"), ("text", text), ("no", Interlocked.Increment(ref _lineNo)), ("run", LineRun)));

    /// <summary>In order, numbered, and kept while the other device can't be reached: a line, or a message that must come after them.</summary>
    static void Queue(Peer p, JsonObject j)
    {
        lock (p.PendingLines)
        {
            if (p.PendingLines.IsEmpty && Node.Send(p, (JsonObject)j.DeepClone())) { if (j.ContainsKey("no")) { p.SentLines.Enqueue((Proto.NowMs(), j.ToJsonString())); while (p.SentLines.Count > 10) p.SentLines.TryDequeue(out _); } return; }
            j["late"] = true; p.PendingLines.Enqueue(j.ToJsonString());
        }
    }

    static void Progress(Peer p, string s)
    {
        Budget.Progress();
        Node.Say(s);
        // The phone shows the same log live; lines it can't get right now (the PC is switching networks) are kept
        // and sent in order when it's back, so both logs end up the same.
        var j = Proto.Obj(("t", "race_progress"), ("text", s), ("no", Interlocked.Increment(ref _lineNo)), ("run", LineRun));
        if (Interlocked.Read(ref EtaAt) > 0) j["left"] = Math.Max(1, (Interlocked.Read(ref EtaAt) - Proto.NowMs()) / 1000);
        Queue(p, j);
    }

    static JsonObject Entry(string route, bool ok, double up = 0, double down = 0, double rtt = -1, string note = "", int streams = 0, string state = "") =>
        Proto.Obj(("route", route), ("ok", ok), ("up", up), ("down", down), ("rtt", rtt), ("note", note), ("streams", streams), ("state", state.Length > 0 ? state : Outcome.Of(ok, note)));

    /// <summary>Marks a result that wasn't steady: the card shows a yellow mark beside it, and Auto trusts it less.</summary>
    internal static JsonObject Tag(JsonObject o) { if (_odd.up.Length > 0) o["odd_up"] = _odd.up; if (_odd.down.Length > 0) o["odd_down"] = _odd.down; return o; }

    /// <summary>What a finished measurement says: the numbers, or why there are none (nothing got through, or impossible).</summary>
    static JsonObject Measured(string route, double up, double down, double rtt, string note, int streams) =>
        up > 0 || down > 0 ? Tag(Entry(route, true, up, down, rtt, note, streams))
        : ThrownOut.Length > 0 ? Entry(route, false, rtt: rtt, note: ThrownOut, state: "impossible")
        : Entry(route, false, rtt: rtt, note: "no data got through", state: "no_data");

    /// <summary>The result line of a leg, the same words as the card. [next]: what the test does now.</summary>
    static void SayResult(Peer p, JsonObject e, string next = "")
    {
        var l = Label(Proto.S(e, "route"));
        if (Proto.B(e, "ok")) { Progress(p, $"{l}: up {Fmt.MB(Proto.D(e, "up"))} / down {Fmt.MB(Proto.D(e, "down"))} (best with {Proto.I(e, "streams")} streams)"); return; }
        var n = Proto.S(e, "note", "no reason given");
        Progress(p, Outcome.StateOf(e) switch { "impossible" => $"{l}: {n}", "skipped" => $"{l}: skipped ({n})", _ => $"{l}: didn't work ({n})" } + next);
    }

    /// <summary>Set by the last measurement when its number was impossible and got thrown out ("" otherwise).</summary>
    public static volatile string ThrownOut = "";

    /// <summary>Measures a route. Returns (up, down, best stream count), in Mbit/s.</summary>
    /// <summary>
    /// v0.2.1: every measurement passes a sanity check. Never this PC's own address (or a loopback, as a Bluetooth
    /// relay looks), and on the router route nothing faster than this PC's Wi-Fi link can carry (×1.2): such a number
    /// is thrown out, logged, and never saved or used to pick a winner. The log names the address measured.
    /// </summary>
    public static (double up, double down, int streams) Measure(Peer p, string route, string ip, bool deep)
    {
        ThrownOut = ""; _odd = ("", "");
        if (IsOwnAddress(ip)) { Progress(p, $"{Label(route)}: skipped ({ip} is this PC itself, not {p.Name})"); return (0, 0, 8); }
        Clean.Measured();
        Dbg.Log("test", $"{Label(route)}: measured on {ip}");
        // The link's speed goes up and down while it's used: the best one during the measurement counts (v0.2.5.1).
        static int LinkNow() => Wlan.Current() is { } w ? Math.Max(w.RxMbps, w.TxMbps) : 0;
        int link = LinkNow(); bool on = true;
        var look = Task.Run(() => { while (Volatile.Read(ref on)) { Thread.Sleep(500); int n = LinkNow(); if (n > Volatile.Read(ref link)) Volatile.Write(ref link, n); } });
        (double up, double down, int streams) r;
        try { r = MeasureRaw(p, route, ip, deep); } finally { Volatile.Write(ref on, false); }
        try { look.Wait(1500); } catch { }
        var top = Math.Max(r.up, r.down);
        bool cable = Lan.HasCable();
        // A cable's own speed is a limit too, on either PC (v0.2.3: 13.8 MB/s "over" a 100 Mbit/s cable).
        long wire = route != "router" ? 0 : new[] { cable && Wlan.Current() == null ? Lan.All().Where(a => a.Wired).Max(a => a.Mbps) : 0, p.CableMbps }.Where(m => m > 0).DefaultIfEmpty(0).Min();
        if (wire > 0 && top > wire * 1.05) { Dbg.Log("test", $"counted {Fmt.MB(top)} on a {wire} Mbit/s cable: set to what the cable can carry"); r = (Math.Min(r.up, wire * 0.97), Math.Min(r.down, wire * 0.97), r.streams); top = Math.Max(r.up, r.down); }
        if ((route == "router" && link > 0 && !cable && top > link * 1.2) || top > 8000)
        {
            ThrownOut = route == "router" && link > 0 && !cable ? $"impossible result thrown out ({Fmt.N(top / 8)} MB/s on a {Fmt.N(link / 8.0)} MB/s link)" : $"impossible result thrown out ({Fmt.N(top / 8)} MB/s; over 1000 MB/s isn't possible here)";
            return (0, 0, r.streams);
        }
        return r;
    }

    /// <summary>This PC's own addresses (and loopback).</summary>
    public static bool IsOwnAddress(string ip)
    {
        // The run-through on a test machine has its fake phone on 127.0.0.2.
        if (ip == "127.0.0.2" && Environment.GetEnvironmentVariable("VELOX_FAKE_PHONE") == "1") return false;
        if (ip.StartsWith("127.") || ip == "::1") return true;
        try
        {
            return System.Net.NetworkInformation.NetworkInterface.GetAllNetworkInterfaces()
                .SelectMany(n => n.GetIPProperties().UnicastAddresses).Any(a => a.Address.ToString() == ip);
        }
        catch { return false; }
    }

    /// <summary>The link answers, then it copies like a file, 10 s one way and 10 s back (v0.2.5.5, see Copy).</summary>
    static (double up, double down, int streams) MeasureRaw(Peer p, string route, string ip, bool deep)
    {
        // As a file is sent (Tuning.Pick), 16 streams on a strong router link; the file then uses the same.
        var (s, chunk) = Tuning.Pick(new List<Src> { new("test", 4L << 30, 0, 0, false, null) }, route, p.Id);
        int n = route == "router" ? Allow16(p) ? 16 : Math.Min(s, 8) : s;
        // A link joined a moment ago often needs a few seconds before data flows.
        int tries = 1; bool there = Sender.Answers(ip);
        while (!there && tries < 4 && !Budget.Over) { Budget.Sleep(1000); there = Sender.Answers(ip); tries++; }
        if (!there) { Progress(p, $"{Label(route)}: no data gets through; skipping"); return (0, 0, n); }
        if (tries > 1) { Progress(p, $"{Label(route)}: settling in…"); Budget.Sleep(3000); }
        Progress(p, $"{Label(route)}: measuring upload, then download ({Copy.Secs * 2} s)…");
        var (a, b) = Copy.Both(p, ip, n, chunk, LabelFor(p, route));
        _odd = (a.Odd, b.Odd);
        foreach (var (x, w) in new[] { (a, $"{Node.MyName} → {p.Name}"), (b, $"{p.Name} → {Node.MyName}") }) if (x.Odd.Length > 0) Progress(p, $"{Label(route)} · {w}: {Copy.Words(x.Odd)}");
        return (a.Mbps, b.Mbps, n);
    }

    /// <summary>Why the last measurement wasn't steady, each way; "" when it was.</summary>
    static (string up, string down) _odd = ("", "");

    /// <summary>The Stop button (here or on the phone): ends the race now and undoes what it set up.</summary>
    public static void Stop(Peer? p)
    {
        if (Queued is { } q && (p == null || ReferenceEquals(q.p, p))) { Queued = null; Dbg.Log("test", "the waiting test was cancelled"); Node.Say("Cancelled: the test was still waiting"); return; }
        if (_prep) { _prepStop = true; Node.Say("Stopping…"); RouteSwitch.StopForTest(); return; }
        if (Volatile.Read(ref _running) == 0) return;
        Node.Say("Stopping the test…");
        Budget.Stop();
        // The phone may be measuring its part (the hotspot leg): it stops at once too.
        var lp = p ?? LastPeer;
        if (lp != null) Node.SendAny(lp, Proto.Obj(("t", "test_stop")));
    }

    /// <summary>Quick tests (Auto's own, before a big job) end within this.</summary>
    public const int LimitMs = 90_000;
    /// <summary>
    /// The deep test (every test someone starts): aims to finish, waits while progress shows, gives up after ~20 s
    /// with nothing happening. About 2 minutes; a hidden 10-minute safety net (everything is tried).
    /// </summary>
    public const int DeepMs = 600_000, IdleMs = 20_000;

    public static void Run(Peer p) => Run(p, null, false);

    /// <summary>A test that waits for its turn: with whom, and what for, in words (v0.2.5.4). Nothing runs yet.</summary>
    public static (Peer p, string why)? Queued;
    /// <summary>How long this test has waited for somebody's tap.</summary>
    public static long TapMs;

    public static bool TooOld(Peer p) => p.Version.Length > 0 && !Turn.Knows5(p);
    public static string UpdateFirst(Peer p) => $"Update Velox on {p.Name} first: its version tests in another way, and the numbers couldn't be compared";

    /// <summary>First come, first served (v0.2.5.4): whatever runs on either device runs to its end first. [nested]: a test that belongs to a file, which has both devices already.</summary>
    public static void Run(Peer p, List<string>? only, bool deep, bool nested = false)
    {
        // A new device has to accept this PC first (v0.2.4).
        if (!Trust.IsOpen(p))
        {
            var said = "";
            if (!Trust.AwaitOpen(p, "a speed test", ms: 180_000, say: s => { if (s != said) { said = s; Node.Say(s); } })) { Node.Say($"{p.Name} hasn't accepted this PC yet"); return; }
        }
        // It couldn't copy like a file, and nothing measured the old way is shown (v0.2.5.5).
        if (TooOld(p)) { Dbg.Log("test", $"no test with {p.Name}: it runs Velox {p.Version}"); p.Add(new InfoItem(UpdateFirst(p))); Node.Say(UpdateFirst(p)); Node.Send(p, Proto.Obj(("t", "test_end"), ("mid", Guid.NewGuid().ToString("N")[..8]))); return; }
        if (nested) { RunNow(p, only, deep); return; }
        if (Queued != null || Running) { Progress(p, "A test is already running."); return; }
        var id = Guid.NewGuid().ToString(); long toldAt = 0; Queued = (p, "");
        bool Mine() => ReferenceEquals(Queued?.p, p);
        void Tell(string w) { toldAt = Proto.NowMs(); if (Turn.Knows(p)) Node.Send(p, Proto.Obj(("t", "test_wait"), ("why", w))); }
        var got = p.Control == null ? "yes" : Turn.Take(p, "test", id, Proto.NowMs(), $"speed test with {p.Name}", () =>
        {
            // The phone that asked for it hears that it still waits.
            if (Queued is { why.Length: > 0 } q && Proto.NowMs() - toldAt > 5_000) Tell(q.why);
            return Mine();
        }, w => { if (Mine()) Queued = (p, w); if (w.Length > 0) Node.Say(w); Tell(w); Node.Publish(); });
        bool mine = Mine(); if (mine) Queued = null;
        try { if (got == "yes" && mine) RunNow(p, only, deep); else if (got == "gone") Node.Say($"{p.Name} is gone: the test didn't start"); }
        finally { if (p.Control != null || got == "yes") Turn.Done(p, id); if (!mine) Tell(""); Node.Publish(); }
    }

    /// <summary>Auto's own test before a big job: the quick test with short runs (2 s each way per route).</summary>
    public static void Sprint(Peer p)
    {
        _sprint = true;
        try { RunNow(p, null, false); } finally { _sprint = false; }
    }
    static volatile bool _sprint;

    static volatile bool _prep, _prepStop;
    static void Ended(Peer p) { Progress(p, "The test ended"); Queue(p, Proto.Obj(("t", "test_end"), ("mid", Guid.NewGuid().ToString("N")[..8]))); }
    /// <summary>One route, picked for a test (v0.2.5.7): it's set up, measured like "Current link", and stays open. A host that was picked is never swapped.</summary>
    static bool Prepare(Peer p, string route)
    {
        var name = route == Wfd.Key ? Wfd.Label(p).Replace("Wi-Fi Direct", Wfd.Wire) : Label(route); _prepStop = false; _prep = true; bool ok = false;
        Progress(p, $"{name}: setting it up; it stays open after the test");
        using (new Timer(_ => { if (_prep) Progress(p, $"{name}: {(RouteSwitch.Step.Length > 0 ? RouteSwitch.Step : "still setting it up")}…"); }, null, 12_000, 12_000))
            try { ok = RouteSwitch.ForTest(p, route); } catch (Exception e) { RouteSwitch.LastFail = e.Message; Dbg.Log("test", e.ToString()); } finally { _prep = false; }
        if (_prepStop) { Progress(p, "Stopped."); Ended(p); return false; }
        if (!ok) { Progress(p, $"{name}: didn't work ({(RouteSwitch.LastFail.Length > 0 ? RouteSwitch.LastFail : "it didn't come up")})"); Ended(p); }
        return ok;
    }

    static void RunNow(Peer p, List<string>? only, bool deep)
    {
        if (!_sprint && only is { Count: 1 } && only[0] is "router" or "direct" or "hotspot" or Wfd.Key)
        {
            if (only[0] == Wfd.Key && !Wfd.With(p) || p.Plat == "windows" && only[0] == "direct") { Progress(p, $"{Label(only[0])}: skipped (it's off, or not possible with {p.Name})"); Ended(p); return; }
            if (!Prepare(p, only[0])) return; only = new() { "current" };
        }
        if (Interlocked.Exchange(ref _running, 1) == 1) { Progress(p, "A test is already running."); return; }
        // A numbered divider before every test, so logs show where each one starts (both devices get it).
        int testNo = Settings.GetInt("test_no", 0) + 1; Settings.SetInt("test_no", testNo);
        Dbg.With(p); LabelPeer = p; TestPeer = p; JoinWait.Done(p, "a new test starts");
        Interlocked.Exchange(ref StartedAt, Proto.NowMs());
        var what = only == null || only.Count == 0 || All.All(only.Contains) ? "All routes" : string.Join(" + ", only.Select(r => r == "current" ? "Current link" : Label(r))) + " only";
        Progress(p, $"{Logs.Divider} Test {testNo} · {DateTime.Now:HH:mm} · {what} {Logs.Divider}");
        if (only != null && only.Contains("current")) { Budget.Start(LimitMs); try { Current(p); } catch (OutOfTimeException e) { Progress(p, e.Message == "stopped" ? "Stopped." : "The test wasn't done in time"); Ended(p); } finally { Budget.Finish(); Interlocked.Exchange(ref _running, 0); } return; }
        var want = (only == null || only.Count == 0 ? All : only.Where(r => All.Contains(r) || r == Wfd.Key).ToArray()).ToHashSet();
        // Real Wi-Fi Direct with a PC (v0.2.5.6): second in every whole test that somebody started, or alone. Never in Auto's own.
        bool whole = All.All(want.Contains); if (_sprint || !Wfd.With(p)) { if (want.Remove(Wfd.Key) && want.Count == 0) { Progress(p, $"{Wfd.Wire}: skipped ({(!Wfd.On ? "switched off in the settings" : $"{p.Name} doesn't have it, or it's off there")})"); Interlocked.Exchange(ref _running, 0); Queue(p, Proto.Obj(("t", "test_end"), ("mid", Guid.NewGuid().ToString("N")[..8]))); return; } }
        else if (whole) want.Add(Wfd.Key);
        Eta((want.Contains("router") ? 30 : 0) + (want.Contains(Wfd.Key) ? 100 : 0) + (want.Contains("direct") ? 50 : 0) + (want.Contains("hotspot") ? 50 : 0));
        AskedHands.Clear(); Interlocked.Exchange(ref TapMs, 0);
        // An older Velox has no queue: what runs over this test there makes its numbers worthless, so they aren't kept (v0.2.5.4).
        var dirty = ""; bool watching = true; Clean.Fresh();
        Node.Bg(() => { while (Volatile.Read(ref watching)) { Thread.Sleep(500); if (Volatile.Read(ref dirty).Length == 0 && Volatile.Read(ref Node.ActiveBulk) > 0) { Volatile.Write(ref dirty, "a file ran meanwhile"); Dbg.Log("test", "a file runs during this test: its result won't be kept"); } } }, "clean-test");
        var routes = new JsonArray();
        var started = Proto.NowMs();
        bool own = !Budget.Active;
        // A test someone started is a deep test (only Auto's own sprint is quick).
        if (!_sprint) deep = true;
        if (own) { Budget.Start(deep ? DeepMs : LimitMs); if (deep) Budget.Idle(IdleMs); }
        try
        {
            if (deep) Progress(p, "This can take a few minutes");
            if (p.Plat == "windows") { PcPc.RunTest(p, want, routes, msg => Progress(p, msg)); return; }
            if (p.Plat != "android") { Progress(p, "Hotspot and Wi-Fi Direct tests are between this PC and an Android phone."); return; }
            if (Node.ActiveBulk > 0) { Progress(p, "A transfer is running; test again when it ends."); return; }
            Dbg.Log("test", $"router: {Wlan.Current()?.Profile ?? (Lan.HasCable() ? "a cable" : "none")}");
            CleanSlate(p, want.Contains("direct"));
            if (p.ViaItsHotspot)
            {
                Progress(p, $"This PC is on {p.Name}'s own hotspot: the \"Router\" result is that link (the PC keeps its internet through the phone).");
                if (Wlan.Current()?.Channel is > 0 and <= 14)
                    Progress(p, $"{p.Name}'s hotspot is on 2.4 GHz (about 20 MB/s at most). Set its band to 5 GHz in the phone's hotspot settings for about 5× the speed.");
                // Hosting this PC's hotspot on top would make both radios hop between channels (seen: half speed).
                if (only == null && want.Remove("hotspot")) Progress(p, $"PC hotspot: skipped (this PC is already on {p.Name}'s hotspot; both on at once halves the speed)");
            }
            // v0.2.1: a real shared router only: not a Bluetooth relay (a loopback address), not this PC's own hotspot.
            var cip = p.Control?.C.RemoteIp;
            bool viaRouter = p.Control != null && cip != null && !IsOwnAddress(cip) && Proto.RouteOf(cip) == "router" && p.ActiveRoute == null;
            if (p.Control != null && !viaRouter && want.Contains("router") && cip != null && IsOwnAddress(cip))
                Dbg.Log("test", $"the link to {p.Name} is a relay ({cip}): no shared router");
            if (p.Control != null && Proto.RouteOf(p.Control.C.RemoteIp) == "hotspot" && p.ActiveRoute == null)
            {
                // The phone already joined this PC's hotspot (by hand or by QR): test the link we're on.
                if (Node.ActiveBulk > 0) { Progress(p, "A transfer is running; test again when it ends."); return; }
                if (want.Contains("router")) routes.Add(Entry("router", false, note: "not on the same Wi-Fi network (the phone is on this PC's hotspot)"));
                if (want.Contains("hotspot"))
                {
                    Progress(p, "Hotspot (the phone is already on it)…");
                    var ip = p.Control.C.RemoteIp;
                    double rtt = Speed.TcpRttMs(ip);
                    var (up, down, n) = Measure(p, "hotspot", ip, deep);
                    var hr0 = Measured("hotspot", up, down, rtt, Band(PhoneFreq(p)), n);
                    SayResult(p, hr0); routes.Add(hr0);
                }
                if (want.Contains("direct"))
                    routes.Add(Entry("direct", false, note: "skipped: the phone is on this PC's hotspot. Put it back on its Wi-Fi (or use Bluetooth) to test Wi-Fi Direct"));
                return;
            }
            if (!viaRouter && (p.ActiveRoute == null || RouteSwitch.BtHold))
            {
                // No shared router: set each route up over Bluetooth, one after the other.
                if (!p.BtNearby) { Progress(p, "No shared Wi-Fi network, and the phone isn't seen over Bluetooth. Turn Bluetooth on for both."); return; }
                _btMode = true;
                BtRace(p, want, deep, routes);
                return;
            }
            if (Node.ActiveBulk > 0) { Progress(p, "A transfer is running; test again when it ends."); return; }
            int total = want.Count, k = 0;
            ChannelLines(p);

            if (want.Contains("router")) Budget.Step(deep ? 90_000 : 10_000, () =>
            {
                Progress(p, $"Route {++k}/{total}: Router…");
                var ip = p.Ip;
                if (ip != null && p.Control != null && Proto.RouteOf(ip) == "router")
                {
                    TdlsBefore(p, ip);
                    double rtt = Speed.TcpRttMs(ip);
                    var (up, down, n) = Measure(p, "router", ip, deep); var was = _odd;
                    var via = "";
                    if (up > 0 || down > 0) { (up, down, via) = TryTdls(p, ip, up, down); if (via.Length == 0) _odd = was; }
                    var rr = Measured("router", up, down, rtt, string.Join(" · ", new[] { Wlan.Current()?.Profile ?? "", via, SlowCable() }.Where(x => x.Length > 0)), n);
                    if (SlowCable() is { Length: > 0 } sc) Progress(p, sc);
                    routes.Add(rr);
                    SayResult(p, rr, want.Contains("direct") ? " · going on to Wi-Fi Direct" : want.Contains("hotspot") ? " · going on to the hotspot" : "");
                }
                else
                {
                    var rr = Entry("router", false, note: "not connected through a router", state: "skipped");
                    routes.Add(rr); SayResult(p, rr, want.Contains("direct") ? " · going on to Wi-Fi Direct" : want.Contains("hotspot") ? " · going on to the hotspot" : "");
                }
                return 0;
            });
            Budget.Check();
            if (want.Contains(Wfd.Key))
            {
                Progress(p, $"Route {++k}/{total}: {Wfd.Wire}…"); Eta(100 + (want.Contains("direct") ? 50 : 0) + (want.Contains("hotspot") ? 50 : 0));
                routes.Add(viaRouter ? Wfd.Test(p, twice: total == 1, s => Progress(p, s)) : Entry(Wfd.Key, false, note: "both have to be on the router for it", state: "skipped"));
                Budget.Check(); Node.AwaitControl(p, 15_000);
            }
            // Wi-Fi Direct before the hotspot: it's usually the winner, and the hotspot's leftovers (Windows' sharing,
            // its virtual adapter) can't jam it. The hotspot goes last and may use the rest of the time.
            if (want.Contains("direct"))
            {
                Progress(p, $"Route {++k}/{total}: Wi-Fi Direct…{(Lan.All().Any(a => a.Wired) ? "" : " (the PC goes offline for a moment)")}");
                Eta(50 + (want.Contains("hotspot") ? 50 : 0));
                var de = Leg("direct", deep, () => Direct(p, deep));
                de["host"] = p.Name; routes.Add(de);
                if (!Proto.B(de, "ok") && Proto.S(de, "note") is not ("not in time" or "nothing happened for 20 s")) SayResult(p, de, want.Contains("hotspot") ? " · going on to the hotspot" : "");
                Budget.Check();
                Node.AwaitControl(p, 10_000);
            }
            if (want.Contains("hotspot"))
            {
                Progress(p, $"Route {++k}/{total}: PC hotspot…");
                // Let the phone settle back on the router after Wi-Fi Direct.
                if (want.Contains("direct")) { Node.AwaitControl(p, 10_000); Budget.Sleep(1000); }
                Budget.Check();
                Eta(50);
                var he = Leg("hotspot", deep, () => HotspotRoute(p, deep));
                he["host"] = Node.MyName;
                routes.Add(he);
                Node.AwaitControl(p, 10_000);
            }
        }
        catch (OutOfTimeException e) { Progress(p, e.Message switch { "stopped" => "Stopped.", "stalled" => "Nothing happened for 20 s: the test ended", _ => deep ? "The test reached its 10-minute safety limit" : "Time limit reached (90 s)" }); }
        catch (Exception e) { Progress(p, "Test error: " + e.Message); }
        finally
        {
            if (own) Budget.Finish();
            LastPeer = p;
            string winner = "";
            double best = 0;
            var streams = new JsonObject();
            Volatile.Write(ref watching, false); if (dirty.Length == 0 && Clean.Dirty is { Length: > 0 } sil) dirty = $"{sil} didn't answer when both had to start clean"; bool clean = dirty.Length == 0;
            if (!clean) Progress(p, $"Not measured cleanly: {dirty}. These numbers aren't kept");
            foreach (var r in routes)
            {
                if (!clean) break;
                var o = r!.AsObject();
                if (Proto.S(o, "route") == Wfd.Key) continue;      // its numbers stay in the result; Auto doesn't learn them
                RouteSwitch.SaveRace(p, o);
                if (!Proto.B(o, "ok")) continue;
                if (Proto.S(o, "route") == "router") RouterLimit.Note(p, FastMetric.Score(Proto.D(o, "up"), Proto.D(o, "down")));
                if (Proto.I(o, "streams") > 0)
                {
                    streams[Proto.S(o, "route")] = Proto.I(o, "streams");
                    Settings.SetInt($"bs2_{p.Id}_{Proto.S(o, "route")}", Proto.I(o, "streams"));
                }
            }
            // Each way by itself, and less than 15 % apart is the same (v0.2.4).
            var win = Auto.Verdict(p, routes, "up", "down"); winner = win.winner;
            if (routes.OfType<JsonObject>().FirstOrDefault(o => Proto.S(o, "route") == winner) is { } wo) best = FastMetric.Score(Proto.D(wo, "up"), Proto.D(wo, "down"));
            // "a" measured and sent "up" to "b" (the same text on both devices: one shared result).
            var result = Proto.Obj(("t", "race_result"), ("hint", Interlocked.Exchange(ref _hint, "")), ("routes", routes), ("winner", winner), ("same", win.same), ("streams", streams),
                ("secs", (Proto.NowMs() - started) / 1000), ("tap", Interlocked.Read(ref TapMs) / 1000), ("a", Node.MyName), ("b", p.Name));
            if (!clean) result["unclean"] = dirty;
            if (_btMode && routes.Count > 0)
            {
                // Reconnect on the best link (your rule: hotspot if within 15%), then report.
                _btMode = false;
                var bt = Node.AllPeers().FirstOrDefault(x => x.Bt != null && p.Bt != null && x.Bt.Prefix == p.Bt.Prefix && !x.Id.StartsWith("bt-")) ?? p;
                if (clean) foreach (var r in routes) if (Proto.S(r!.AsObject(), "route") != Wfd.Key) RouteSwitch.SaveRace(bt, r!.AsObject());
                Node.Say("Reconnecting on the best link…");
                Beacon.ConnectSmart(bt);
                p = Node.AllPeers().FirstOrDefault(x => x.Control != null && x.Bt?.Prefix == bt.Bt?.Prefix) ?? bt;
            }
            _btMode = false;
            if (routes.Count > 0)
            {
                // One route alone has nothing to beat: compare it with what the other routes measured before.
                var verdict = routes.Count == 1 ? OneRouteVerdict(p, winner, best) : win.line.Length > 0 ? win.line : Verdict(p, winner, best);
                if (verdict.Length > 0) { result["verdict"] = verdict; Progress(p, verdict); Settings.Set("verdict_" + p.Id, verdict); }
                // The phone may still be coming back from the PC hotspot: if it can't get the result now, it gets it
                // as soon as it's back (it hung ~1 min on "No result in time" before).
                var copy = (JsonObject)result.DeepClone();
                var pp = p;
                // Behind the last lines, in the same queue: it can't get there before them, or get lost (v0.2.3).
                copy["mid"] = Guid.NewGuid().ToString("N")[..8];
                Queue(p, (JsonObject)copy.DeepClone());
                Node.Bg(() => { Thread.Sleep(6000); if (Node.AwaitControl(pp, 30_000)) Node.Send(pp, copy); }, "result-again");
                var keep = (JsonObject)result.DeepClone(); keep["at"] = Proto.NowMs();
                if (clean) Settings.Set("lastrace_" + p.Id, keep.ToJsonString());
                var saved = (JsonObject)result.DeepClone();
                saved["kind"] = "race"; saved["peer"] = p.Name; saved["at"] = Proto.NowMs();
                Speed.Save(saved);
                Finished?.Invoke(result);
                Node.Send(p, RouteSwitch.TableMsg(p));
                // Joined by hand: the phone stays on this PC's hotspot, Velox can't move it. With it closed it goes home by itself;
                // on a hotspot of yours, say so.
                if (AskedHands.ContainsKey(p.Id) && Hotspot.AnyOn() && !Hotspot.OursOn)
                    p.Add(new InfoItem($"{p.Name} is still on {Node.MyName}'s hotspot, joined by hand. Put it back on your own Wi-Fi in its Wi-Fi settings."));
                p.Add(new InfoItem(winner == "" ? "Speed test finished: no working route" :
                    !clean ? "Speed test: not measured cleanly, so its numbers aren't kept" : routes.Count == 1 ? $"Speed test: {Label(winner)} {Fmt.Short(best / 8)} MB/s" : win.line.Length > 0 ? "Speed test: " + win.line : $"Speed test: {Label(winner)} was fastest"));
                // v0.2.1: only the winner stays open. A hotspot Velox opened that didn't win is closed, so the phone
                // goes back to its router (and can't hop onto it later).
                if ((win.fastest.Length > 0 ? win.fastest : winner) != "hotspot" && Hotspot.OursOn && p.ManualRoute != "hotspot")
                {
                    Node.Say("Closing this PC's hotspot (it didn't win): back to the router");
                    if (p.ActiveRoute == "hotspot") RouteSwitch.Deactivate(p);
                    try { Hotspot.StopAsync().Wait(6000); } catch { }
                }
            }
            Queue(p, Proto.Obj(("t", "test_end"), ("mid", Guid.NewGuid().ToString("N")[..8])));
            if (clean) Mover.Forget(p); Interlocked.Exchange(ref EtaAt, 0);
            if (TapMs >= 1000) Dbg.Log("test", $"done in {Fmt.Dur(Proto.NowMs() - started)}, {Fmt.Dur(TapMs)} of it waiting for a tap");
            TestPeer = null;
            Interlocked.Exchange(ref _running, 0);
        }
    }

    static string OneRouteVerdict(Peer p, string route, double best)
    {
        if (route == "") return "";
        var other = RouteSwitch.Summary(p).Where(x => x.route != route && x.ok && x.mbps > 0 && Proto.NowMs() - x.at < 7L * 86400_000)
            .OrderByDescending(x => x.mbps).FirstOrDefault();
        if (other.route == null) return "";
        return other.mbps > best * 1.05
            ? $"{Label(other.route)} is still faster: {Fmt.N(other.mbps / 8)} MB/s (measured {RouteSwitch.AgoText(other.at)})"
            : $"Faster than {Label(other.route)} ({Fmt.N(other.mbps / 8)} MB/s, measured {RouteSwitch.AgoText(other.at)})";
    }

    /// <summary>Short bottleneck verdict for the best route, from both sides' Wi-Fi links.</summary>
    static string Verdict(Peer p, string winner, double best)
    {
        if (winner == "") return "";
        try
        {
            var my = Wlan.LinkInfo();
            var t = Node.Expect("linkinfo:" + p.Id);
            Node.Send(p, Proto.Obj(("t", "linkinfo_req")));
            var pl = Node.Await("linkinfo:" + p.Id, t, 3000)?["wifi"] as JsonObject;
            int mine = Proto.I(my, "linkMbps"), theirs = pl != null ? Proto.I(pl, "linkMbps") : 0;
            // v0.2.0: no guessed "Bottleneck: Wi-Fi link"; a router known to cap every device here says so instead.
            var lim = RouterLimit.Line();
            return $"Best: {Label(winner)} at {Fmt.Short(best / 8)} MB/s ({FastMetric.Label(FastMetric.Mode).ToLowerInvariant()})" + (lim.Length > 0 && winner != "router" ? " · " + lim : "");
        }
        catch { return ""; }
    }

    /// <summary>"5 GHz, channel 36" from a frequency in MHz ("" when unknown).</summary>
    public static string Band(int f)
    {
        if (f <= 0) return "";
        if (f >= 5925) return $"6 GHz, channel {(f - 5950) / 5}";
        if (f >= 4900) return $"5 GHz, channel {(f - 5000) / 5}";
        return $"2.4 GHz, channel {(f == 2484 ? 14 : (f - 2407) / 5)}";
    }

    /// <summary>The phone's band at the start of this test (asking again after a leg costs up to 3 s).</summary>
    static (string id, int f, long at) _pfStart;

    static int PhoneFreq(Peer p)
    {
        if (_pfStart.id == p.Id && Proto.NowMs() - _pfStart.at < 120_000 && _pfStart.f > 0) return _pfStart.f;
        try
        {
            var t = Node.Expect("linkinfo:" + p.Id);
            Node.Send(p, Proto.Obj(("t", "linkinfo_req")));
            var li = Node.Await("linkinfo:" + p.Id, t, 3000);
            if (li != null) p.ApIp = Proto.S(li, "ap");
            if (li?["wifi"] is JsonObject w) { _plink = (p.Id, (JsonObject)w.DeepClone(), Proto.NowMs()); return Proto.I(w, "freq"); }
            return 0;
        }
        catch { return 0; }
    }

    static (string id, JsonObject? w, long at) _plink;

    /// <summary>Wi-Fi 6 or newer, on 5/6 GHz, with a link of ~80 MB/s (640 Mbit/s) or more.</summary>
    static bool StrongLink(JsonObject? o)
    {
        if (o == null) return false;
        var std = Proto.S(o, "standard");
        int f = Proto.I(o, "freq"), ch = Proto.I(o, "channel");
        bool high = f >= 4900 || ch > 14;
        return high && Proto.I(o, "linkMbps") >= 640 && (std == "Wi-Fi 6" || std == "Wi-Fi 7");
    }

    /// <summary>16 streams may be tried with [p]: both devices strong (a PC on a cable counts as strong).</summary>
    static bool Allow16(Peer p)
    {
        bool pcStrong = Wlan.Current() == null || StrongLink(Wlan.LinkInfo());
        if (!pcStrong) return false;
        if (!(_plink.id == p.Id && Proto.NowMs() - _plink.at < 120_000)) PhoneFreq(p);
        return _plink.id == p.Id && StrongLink(_plink.w);
    }

    public static int ChanOf(int f) => Chan(f);
    static int Chan(int f) => f >= 5925 ? (f - 5950) / 5 : f >= 4900 ? (f - 5000) / 5 : f == 2484 ? 14 : f > 0 ? (f - 2407) / 5 : 0;
    /// <summary>Radar-shared 5 GHz channels (52–144): no PC or phone may host a hotspot or group there.</summary>
    public static bool IsDfs(int channel) => channel >= 52 && channel <= 144;

    /// <summary>What the channels mean for speed (a radio serving two channels hops between them: up to 10× slower).</summary>
    static string ChannelVerdict(int routerChannel, int linkFreq)
    {
        int lc = Chan(linkFreq);
        if (routerChannel <= 0 || lc <= 0) return "";
        if (lc == routerChannel) return $"same channel as the router ({lc}): no hopping";
        if (IsDfs(routerChannel)) return $"router on channel {routerChannel} (radar), link on {lc}: the radio hops. Set the router to channel 36 for full speed";
        return $"router on channel {routerChannel}, link on {lc}: the radio hops between them";
    }

    /// <summary>Both devices' Wi-Fi at the start of a test, and a warning when the router is on a radar channel.</summary>
    static void ChannelLines(Peer p)
    {
        try
        {
            var my = Wlan.LinkInfo();
            int ch = Proto.I(my, "channel");
            Progress(p, ch > 0
                ? $"This PC: {(ch <= 14 ? "2.4 GHz" : "5 GHz")}, channel {ch} · {Fmt.Link(Proto.I(my, "linkMbps"))} · {Proto.S(my, "standard")}"
                : $"This PC: no Wi-Fi connection{(Lan.All().Any(a => a.Wired) ? " (on a cable)" : "")}");
            _pfStart = default;
            int pf = PhoneFreq(p);
            _pfStart = (p.Id, pf, Proto.NowMs());
            if (pf > 0) Progress(p, $"{p.Name}: {Band(pf)}");
            if (Lan.Choice() is { } lc) Progress(p, lc);
            if (IsDfs(ch)) Progress(p, $"The router is on channel {ch} (radar): hotspots and groups can't use it, so they land elsewhere and the devices hop. Channel 36 is best.");
            Dbg.Log("test", $"adapters: {Wlan.Addresses()}");
        }
        catch { }
    }

    /// <summary>
    /// Every test starts clean on both devices: an open fast link is closed, a hotspot Velox left on is stopped, and
    /// the phone drops its leftovers (side connections, unused groups; v0.2.5.4: see Clean). Then it waits (up to 10 s) for the normal
    /// router connection, so a short gap never sends the test into Bluetooth mode.
    /// </summary>
    static void CleanSlate(Peer p, bool direct)
    {
        if (direct && Hotspot.AnyOn() && !Hotspot.OursOn)
        {
            Progress(p, "Your Windows Mobile Hotspot is on: it shares this PC's one Wi-Fi radio and slows the phone's hotspot. Turn it off for full speed.");
            _hint = $"{Node.MyName}'s own hotspot was on during this test: it shares the Wi-Fi radio and slows the phone's hotspot";
        }
        Clean.Both(p, $"a speed test with {p.Name}", test: true);
        if (Clean.LastClosed.Count > 0) Progress(p, "Closed leftovers first: " + string.Join(", ", Clean.LastClosed));
        // Back on the router before deciding anything (never Bluetooth mode just because of a short gap).
        long until = Proto.NowMs() + 10_000;
        while (Proto.NowMs() < until && !(p.Control != null && Proto.RouteOf(p.Control.C.RemoteIp) == "router")) Thread.Sleep(300);
    }

    /// <summary>"Current link": measures whatever connects the two devices now (~10 s); sets nothing up.</summary>
    static void Current(Peer p)
    {
        LastPeer = p;
        var started = Proto.NowMs();
        var ip = p.Ip;
        if (ip == null || p.Control == null) { Progress(p, $"{p.Name} isn't connected."); return; }
        var r = p.Route;
        Progress(p, $"Current link: {Label(r)} at {ip}");
        ChannelLines(p);
        double rtt = Speed.TcpRttMs(ip);
        Dbg.Log("test", $"{(r == Wfd.Key ? Wfd.Label(p) : p.NameOf(r))}{(p.LinkFreq > 0 && r != "router" ? " · the link itself on " + Band(p.LinkFreq) : "")} · {Wfd.Card()} · {Battery.Shape()}");
        var (up, down, n) = Measure(p, r, ip, false); Budget.Check();
        Progress(p, $"{Label(r)}: up {Fmt.MB(up)} / down {Fmt.MB(down)} (best with {n} streams)");
        bool ok = up > 0 || down > 0;
        if (ok && n > 0) Settings.SetInt($"bs2_{p.Id}_{r}", n);
        var routes = new JsonArray(Entry(r, ok, up, down, rtt, "current link", n)); if (r == Wfd.Key && p.LinkHow.StartsWith("wfd_")) routes[0]!["host"] = p.LinkHow == "wfd_us" ? Node.MyName : p.Name;
        var result = Proto.Obj(("t", "race_result"), ("hint", Interlocked.Exchange(ref _hint, "")), ("routes", routes), ("winner", ok ? r : ""), ("streams", Proto.Obj((r, n))),
            ("secs", (Proto.NowMs() - started) / 1000));
        if (ok) result["verdict"] = $"Current link ({Label(r)}): {Fmt.N(Math.Min(up, down) / 8)} MB/s";
        Node.Send(p, (JsonObject)result.DeepClone());
        Finished?.Invoke(result);
        Progress(p, $"Done in {(Proto.NowMs() - started) / 1000} s");
    }

    /// <summary>The device a test runs with: its "router" is named for what it really is.</summary>
    public static volatile Peer? LabelPeer;
    public static string Label(string r) => r switch
    {
        "router" => LabelPeer is { ViaItsHotspot: true } lp ? $"Router ({lp.Name}'s hotspot)" : "Router",
        "direct" => "Wi-Fi Direct", "hotspot" => "Hotspot", Wfd.Key => Wfd.Wire, _ => r
    };
    /// <summary>What a route is called on the screen and in the log (v0.2.5.5). [Label] is what travels between the devices: both read it.</summary>
    public static string LabelFor(Peer p, string r) => r != "router" ? p.NameOf(r) : p.ViaItsHotspot ? $"Router ({p.Name}'s hotspot)" : "Router";

    static JsonObject Direct(Peer p, bool deep)
    {
        if (!Wlan.HasWifi()) return Entry("direct", false, note: "this PC has no Wi-Fi adapter");
        if (Clean.Both(p, $"Wi-Fi Direct with {p.Name}", test: true) is { Length: > 0 } open) return Entry("direct", false, note: open, state: "skipped");
        JsonObject? r = null; long t00 = Proto.NowMs();
        for (int attempt = 0; attempt < 2 && (r == null || Proto.S(r, "t") != "p2p_ready"); attempt++)
        {
            if (Budget.Over) break;
            if (attempt > 0) { Progress(p, "No group yet; asking the phone once more…"); Budget.Sleep(1500); }
            if (!Node.AwaitControl(p, 20_000)) return Entry("direct", false, note: "phone not connected");
            var t = Node.Expect("p2p:" + p.Id);
            var q = Proto.Obj(("t", "p2p_create"));
            if (!Node.SendSure(p, q)) continue;
            r = Node.AwaitSure(p, "p2p:" + p.Id, t, 22_000, q);
        }
        Budget.Check();
        if (r == null) return Entry("direct", false, note: "the phone opened no hotspot in time");
        if (Proto.S(r, "t") == "p2p_failed") return Entry("direct", false, note: Proto.S(r, "reason"));
        string ssid = Proto.S(r, "ssid"), pass = Proto.S(r, "pass"), gip = Proto.S(r, "ip", "192.168.49.1");
        int freq = Proto.I(r, "freq");
        var restore = Wlan.Home();
        Progress(p, $"Joining {ssid}{(freq > 0 ? $" ({freq} MHz)" : "")}…");
        long lno = Proto.L(r, "no"); JsonObject End() => Proto.Obj(("t", "p2p_end"), ("no", lno));
        Budget.OnStop(() => { Node.OneShot(gip, End()); Wlan.Leave(ssid, restore); });
        try
        {
            Proto.Learn(gip, "direct");
            var t0 = Proto.NowMs();
            string? gotIp;
            using (var beat = new Timer(_ => Budget.Progress(), null, 1000, 1000)) gotIp = Wlan.JoinPhone(ssid, pass, gip, Budget.Cap(45_000), freq);
            if (gotIp == null) { Dbg.Log("direct", $"no address on {Proto.Net(gip)}x after {(Proto.NowMs() - t0) / 1000} s; adapters: {Wlan.Addresses()}"); return Entry("direct", false, note: Budget.Over ? "not in time (no address yet)" : Wlan.LastError.Length > 0 ? Wlan.LastError : "nobody handed this PC an address on it"); }
            Dbg.Log("direct", $"address after {(Proto.NowMs() - t0) / 1000.0:0.0} s; adapters: {Wlan.Addresses()}");
            // Making the link is part of every file's time (v0.2.5.4).
            if (JoinWait.PeerId == null) Auto.NoteStart(p, "direct", (Proto.NowMs() - t00) / 1000.0 + 1);
            Budget.Sleep(800);
            double rtt = Speed.TcpRttMs(gip);
            var (up, down, n) = Measure(p, "direct", gip, deep);
            var res = Measured("direct", up, down, rtt, Band(freq), n);
            if (Proto.B(res, "ok")) SayResult(p, res);
            return res;
        }
        finally
        {
            Node.OneShot(gip, End());
            Wlan.Leave(ssid, restore);
            Thread.Sleep(1500);
            // v0.2.1: the group's own address fails when this PC never joined: tell the phone over the normal connection too.
            Node.SendAny(p, End());
        }
    }

    /// <summary>The phone's user joined by hand in this test (it stays on the hotspot afterwards: said at the end).</summary>
    static readonly ConcurrentDictionary<string, byte> AskedHands = new();
    /// <summary>In the last test somebody had to tap on [p] to get it onto this PC's hotspot.</summary>
    public static bool ByHand(Peer p) => AskedHands.ContainsKey(p.Id);
    /// <summary>The same, kept from the last time a hotspot of this PC was tested with it.</summary>
    public static bool NeedsHand(Peer p) => ByHand(p) || Settings.Get("hs_hand_" + p.Id) == "1";

    static string _hint = "";
    static string SlowCable()
    {
        var c = Lan.All().Where(a => a.Wired).OrderByDescending(a => a.Mbps).FirstOrDefault();
        return c != null && Wlan.Current() == null && c.Mbps is > 0 and <= 100 ? "Slow cable: 100 Mbit/s" : "";
    }

    // ---------------- a direct link over the router's network (TDLS), asked for by the phone ----------------
    /// <summary>Once per start, for the log: what Windows says this Wi-Fi card can do with a second connection at the same time.</summary>
    public static void LogSecondWifi() => Node.Bg(() =>
    {
        try
        {
            Thread.Sleep(20_000);
            using var q = System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo("netsh", "wlan show wirelesscapabilities") { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true });
            var t = q?.StandardOutput.ReadToEnd() ?? "";
            var l = t.Split('\n').Select(x => x.Trim()).Where(x => x.Contains("STA", StringComparison.Ordinal) || x.Contains("Dual", StringComparison.OrdinalIgnoreCase) || x.Contains("P2P", StringComparison.Ordinal) || x.Contains("TDLS", StringComparison.OrdinalIgnoreCase)).Take(12).ToList();
            Dbg.Log("wifi", $"{CardAndDriver()}{(l.Count > 0 ? ": " + string.Join(" · ", l) : "")}");
        }
        catch (Exception e) { Dbg.Log("wifi", "card: " + e.Message); }
    }, "wifi-caps");

    /// <summary>This PC's Wi-Fi card and its driver version: what was found out about TDLS belongs to them.</summary>
    static string CardAndDriver()
    {
        try
        {
            var ni = NetworkInterface.GetAllNetworkInterfaces().FirstOrDefault(n => n.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 && !n.Description.Contains("Virtual"));
            if (ni == null) return "";
            using var cls = Microsoft.Win32.Registry.LocalMachine.OpenSubKey(@"SYSTEM\CurrentControlSet\Control\Class\{4d36e972-e325-11ce-bfc1-08002be10318}");
            foreach (var k in cls?.GetSubKeyNames() ?? Array.Empty<string>())
                try { using var s = cls!.OpenSubKey(k); if (s?.GetValue("DriverDesc") as string is { } d && ni.Description.StartsWith(d)) return $"{d}, driver {s.GetValue("DriverVersion")}"; } catch { }
            return ni.Description;
        }
        catch { return ""; }
    }

    static string? MyRouterIp(string phone) => Lan.All().FirstOrDefault(a => a.Net == Proto.Net(phone))?.Ip;

    /// <summary>
    /// The phone asks its Wi-Fi for a direct link to this PC on the router's network; whether this PC's driver answers
    /// isn't written down anywhere, so the test finds out. Kept for files only when it's clearly faster.
    /// </summary>
    static (double up, double down, string via) TryTdls(Peer p, string ip, double up, double down)
    {
        var card = CardAndDriver();
        if (Lan.HasCable() || card.Length == 0 || p.Plat != "android" || MyRouterIp(ip) is not { } mine) return (up, down, "");
        // This card (with this driver) has answered before: no direct link. Asked again after a new driver (v0.2.4).
        if (Settings.Get("tdls_" + p.Id) == "yes|" + card) return (up, down, "direct (TDLS)");
        if (Settings.Get("tdls_no") == card || Settings.Get("tdls_" + p.Id) == "no|" + card) { Dbg.Log("tdls", "not tried: this card doesn't do a direct link"); return (up, down, ""); }
        Progress(p, "Router: asking the phone for a direct link to this PC (TDLS)…");
        var t = Node.Expect("tdls:" + p.Id);
        Node.Send(p, Proto.Obj(("t", "tdls"), ("on", true), ("ip", mine), ("say", true)));
        var a = Node.Await("tdls:" + p.Id, t, 3000);
        if (a == null || !Proto.B(a, "ok")) { Progress(p, $"Router: {(a == null ? $"{p.Name} didn't answer" : $"{p.Name}'s Wi-Fi doesn't support it")}"); return (up, down, ""); }
        Budget.Sleep(3000);
        var (u2, d2, _) = Measure(p, "router", ip, false);
        double before = FastMetric.Score(up, down), after = FastMetric.Score(u2, d2);
        bool works = after > before * 1.25;
        Dbg.Log("tdls", $"{card}: {Fmt.MB(before)} through the router, {Fmt.MB(after)} after asking for a direct link: {(works ? "it works" : "no direct link")}");
        Settings.Set("tdls_" + p.Id, (works ? "yes|" : "no|") + card); Settings.Set("tdls_no", works ? "" : card);
        if (works) { Progress(p, $"Router: a direct link works with this PC ({Fmt.MB(after)} against {Fmt.MB(before)}): used for files from now on"); return (u2, d2, "direct (TDLS)"); }
        Node.Send(p, Proto.Obj(("t", "tdls"), ("on", false), ("ip", mine)));
        Progress(p, "Router: no direct link with this PC: through the router, as before");
        return (up, down, "");
    }

    /// <summary>A direct link that's known to work here is asked for before anything counts (v0.2.5.5), and gets time to come up.</summary>
    static void TdlsBefore(Peer p, string ip)
    {
        if (p.Plat != "android" || Settings.Get("tdls_" + p.Id) != "yes|" + CardAndDriver() || MyRouterIp(ip) is not { } mine) return;
        Node.Send(p, Proto.Obj(("t", "tdls"), ("on", true), ("ip", mine))); Budget.Sleep(3000);
    }

    /// <summary>The chat with a phone is open and the test showed a direct link works with this PC: on, so it's up by the time a file is picked.</summary>
    public static void TdlsOpen(Peer p) => Task.Run(() =>
    {
        if (p.Plat == "android" && p.Route == "router" && Settings.Get("tdls_" + p.Id) == "yes|" + CardAndDriver() && p.Ip is { } ip && MyRouterIp(ip) is { } mine)
            Node.Send(p, Proto.Obj(("t", "tdls"), ("on", true), ("ip", mine)));
    });

    /// <summary>A file over the router with a phone: the direct link on, when the test showed it works; off again if it makes things worse.</summary>
    public static void TdlsFor(Peer p, TransferItem ev)
    {
        if (p.Plat != "android" || ev.Route != "router" || Settings.Get("tdls_" + p.Id) != "yes|" + CardAndDriver() || p.Ip is not { } ip || MyRouterIp(ip) is not { } mine) return;
        Node.Send(p, Proto.Obj(("t", "tdls"), ("on", true), ("ip", mine)));
        double usual = RouteSwitch.Summary(p).FirstOrDefault(x => x.route == "router").mbps;
        Node.Bg(() =>
        {
            for (int i = 0; i < 12 && !ev.Finished; i++) Thread.Sleep(1000);
            double v = Pace.Avg(ev, 5000);
            if (ev.Finished || ev.Paused || ev.Route != "router" || v <= 0 || v >= usual / 2) return;
            Dbg.Log("tdls", $"{Fmt.MB(v)} with the direct link, {Fmt.MB(usual)} usual: switched off");
            Node.Send(p, Proto.Obj(("t", "tdls"), ("on", false), ("ip", mine)));
            Settings.Set("tdls_" + p.Id, "no|" + CardAndDriver());
        }, "tdls-guard");
    }

    /// <summary>Stops and starts the hotspot again (the phone couldn't see it on the air).</summary>
    internal static bool RestartHotspot(Peer p, ref string ssid, ref string pass)
    {
        try
        {
            Hotspot.StopAsync().GetAwaiter().GetResult();
            Budget.Sleep(1500);
            var task = Hotspot.StartAsync(ssid, pass, s => Progress(p, s));
            if (!Budget.WaitTask(task, 20_000)) return false;
            var hr = task.GetAwaiter().GetResult();
            if (hr.Error != null) { Progress(p, hr.Error); return false; }
            ssid = hr.Ssid; pass = hr.Pass;
            Budget.Sleep(1500);
            return true;
        }
        catch (Exception e) { Dbg.Log("hotspot", "restart: " + e.Message); return false; }
    }

    /// <summary>The hotspot leg of a test; when it doesn't work, the test log always says why.</summary>
    static JsonObject HotspotRoute(Peer p, bool deep)
    {
        var e = HotspotRouteRun(p, deep);
        if (!Proto.B(e, "ok")) SayResult(p, e);
        else if (Proto.I(e, "freq") is > 0 and < 3000 || Proto.S(e, "note").Contains("2.4 GHz"))
            Progress(p, "Hotspot is on 2.4 GHz (slow). In Windows Settings → Mobile hotspot → Edit, pick 5 GHz; if Windows refuses, connect this PC's Wi-Fi to your 5 GHz router first.");
        return e;
    }

    /// <summary>The band the phone sees, if it's on this PC's hotspot right now (its connection comes from there).</summary>
    internal static int PhoneBandOnHotspot(Peer p)
    {
        var ip = p.Control?.C.RemoteIp ?? "";
        return ip.StartsWith("192.168.137.") ? PhoneFreq(p) : 0;
    }

    static JsonObject HotspotRouteRun(Peer p, bool deep)
    {
        if (Clean.Both(p, $"the hotspot with {p.Name}", test: true) is { Length: > 0 } open) return Entry("hotspot", false, note: open, state: "skipped");
        Hotspot.PhoneBand = () => PhoneBandOnHotspot(p);
        var (ssid, pass) = Hotspot.Credentials();
        string? err;
        Budget.OnStop(() => Hotspot.StopAsync().Wait(5000));
        try
        {
            var task = Hotspot.StartAsync(ssid, pass, s => Progress(p, s));
            if (!Budget.WaitTask(task, 20_000)) err = Budget.Stopped ? "stopped" : "the hotspot didn't start in time";
            else
            {
                var hr = task.GetAwaiter().GetResult();
                err = hr.Error; ssid = hr.Ssid; pass = hr.Pass;
                if (hr.Restarted) Progress(p, $"Your Mobile Hotspot is back on, now on 5 GHz ({ssid}).");
                else if (hr.Reused) Progress(p, $"Using the Mobile Hotspot that is already on ({ssid}).");
            }
        }
        catch (Exception e) { err = e.Message; }
        if (err != null) { Hotspot.StopAsync().GetAwaiter().GetResult(); return Entry("hotspot", false, note: err); }
        try
        {
            if (!Node.AwaitControl(p, 20_000)) return Entry("hotspot", false, note: "not tried: the devices weren't connected yet", state: "skipped");
            JsonObject? r = null;
            for (int attempt = 0; attempt < 2; attempt++)
            {
                var t = Node.Expect("hot:" + p.Id);
                // The phone gets the time that's left, minus a little to report back.
                Node.SendSure(p, Proto.Obj(("t", "hotspot_join"), ("ssid", ssid), ("pass", pass), ("ip", "192.168.137.1"), ("deep", deep),
                    ("ms", Math.Max(5000, Budget.Cap(80_000) - 3000))));
                Progress(p, $"Phone is joining {ssid}…");
                // The phone reports its steps as it goes; keep waiting while it's still connected or talking (2.5 min at most).
                long until = Proto.NowMs() + 150_000, t1 = Proto.NowMs();
                while (!t.Task.IsCompleted && Proto.NowMs() < until && !Budget.Stopped)
                {
                    // The phone's join pop-up is open: no limit at all (only Skip or Stop end it).
                    if (JoinWait.PeerId == p.Id) { until = Proto.NowMs() + 150_000; AskedHands[p.Id] = 0; }
                    if (p.Control != null || Proto.NowMs() - t1 < 60_000 || JoinWait.PeerId == p.Id) Budget.Progress();
                    t.Task.Wait(1000);
                }
                Node.Pending.TryRemove("hot:" + p.Id, out _);
                r = t.Task.IsCompletedSuccessfully ? t.Task.Result : null;
                if (r == null) return Entry("hotspot", false, note: Budget.Over ? "not in time" : "phone did not report back");
                // The phone looked and couldn't see the hotspot on the air: restart it once (if there's time).
                if (!Proto.B(r, "ok") && Proto.B(r, "notseen") && attempt == 0 && Budget.Left() > 15_000)
                {
                    Progress(p, "The phone can't see the hotspot; restarting it…");
                    if (!RestartHotspot(p, ref ssid, ref pass)) break;
                    continue;
                }
                break;
            }
            if (r == null || !Proto.B(r, "ok")) return Entry("hotspot", false, note: r == null ? "failed" : Proto.S(r, "reason", "failed"));
            // The phone measured this one, so its "up" is the phone → this PC: turned round here, like every other route (v0.2.3).
            double hup = Proto.D(r, "down"), hdown = Proto.D(r, "up");
            Progress(p, $"Hotspot: up {Fmt.MB(hup)} / down {Fmt.MB(hdown)}");
            var notes = new List<string>();
            if (Band(Proto.I(r, "freq")) is { Length: > 0 } band) notes.Add(band);
            // This PC keeps the router and serves the hotspot on one radio: different channels make it hop.
            if (ChannelVerdict(Wlan.Current()?.Channel ?? 0, Proto.I(r, "freq")) is { Length: > 0 } cv) { notes.Add(cv); Progress(p, "Hotspot: " + cv); }
            // If the phone kept its router too: on another channel, its one radio hops between the two.
            int pf = PhoneFreq(p), hf = Proto.I(r, "freq");
            if (Proto.B(r, "keptWifi") && pf > 0 && hf > 0 && Chan(pf) != Chan(hf))
            {
                var ph = $"{p.Name} hops between the router (channel {Chan(pf)}) and the hotspot (channel {Chan(hf)})";
                notes.Add(ph); Progress(p, "Hotspot: " + ph + "; long transfers can be slower than this test");
            }
            if (Proto.B(r, "keptWifi")) notes.Add("phone kept its Wi-Fi internet");
            _odd = (Proto.S(r, "odd_down"), Proto.S(r, "odd_up"));
            var he = Tag(Entry("hotspot", true, hup, hdown, Proto.D(r, "rtt", -1), string.Join(" · ", notes), Proto.I(r, "streams")));
            // Somebody had to join it by hand (v0.2.5.5): Auto can't take that one by itself.
            if (Proto.B(r, "tapped") || ByHand(p)) he["tap"] = true;
            Settings.Set("hs_hand_" + p.Id, Proto.B(he, "tap") ? "1" : "");
            return he;
        }
        finally { Hotspot.StopAsync().GetAwaiter().GetResult(); }
    }
}

/// <summary>
/// Automatic route switching.
/// Hotspot first: it keeps the PC (and usually the phone) online. Policy "keep" (default) prefers the
/// hotspot when it is within 15% of the fastest; "fastest" always takes the fastest.
/// A switch happens only if it saves real time, comparing against the router as it is now
/// (a router figure older than an hour gets a 2 s check first). Hotspot / Wi-Fi Direct results are trusted
/// unless they were under 20 MB/s, failed, or are over 7 days old; then that route is tried and measured.
/// </summary>
public static class RouteSwitch
{
    const double SlowMbps = 160;              // 20 MB/s
    const long RouterFreshMs = 3600_000;       // 1 hour
    const long DirectFreshMs = 7L * 86400_000; // 7 days
    static readonly Dictionary<string, double> SwitchCost = new() { ["hotspot"] = 10, ["direct"] = 15 };
    static readonly object Lock = new();
    static string? _ssid, _restore;
    static long _lastBusy;
    static long _lastHealth;
    static int _misses;
    /// <summary>Set when something says the link may have just died (this PC's Wi-Fi switched off): check now.</summary>
    static int _checkNow;
    public static void CheckNow() => Interlocked.Exchange(ref _checkNow, 1);
    static bool _btHold;

    public static bool Enabled => Settings.GetBool("auto_route", true);
    public static string Policy => Settings.Get("route_policy", "keep");
    public static bool BtHold => _btHold;

    /// <summary>For a Bluetooth connect (no shared router): hotspot unless Wi-Fi Direct is clearly faster (beyond the 15% rule).</summary>
    public static string ChooseBt(Peer p)
    {
        if (!Wlan.HasWifi()) return "hotspot";
        var all = Load("rs_" + p.Id);
        double Score(string r) => all[r] is JsonObject o && Proto.B(o, "ok") ? Proto.D(o, "score") : all[r] is JsonObject o2 ? Proto.D(o2, "lastOk") : 0;
        double hot = Score("hotspot"), dir = Score("direct");
        if (dir <= 0) return "hotspot";
        if (hot <= 0) return all["hotspot"] is JsonObject ? "direct" : "hotspot";
        // The faster one; close results go to Wi-Fi Direct (router's channel, joined at once).
        return hot > dir * 1.10 ? "hotspot" : "direct";
    }

    /// <summary>These sentences have their final names already: "Wi-Fi Direct" in one is the real one (see LiveTest.Named).</summary>
    static void Say(Peer p, string s) { p.Add(new InfoItem(s)); Node.Say(s.Replace("Wi-Fi Direct", Wfd.Wire)); }

    static string RouterKey(Peer p) => "rt_" + p.Id + "_" + (Wlan.Current()?.Profile ?? "wired");

    static JsonObject Load(string key)
    {
        try { var raw = Settings.Get(key); return raw.Length > 0 ? JsonNode.Parse(raw)!.AsObject() : new JsonObject(); }
        catch { return new JsonObject(); }
    }

    /// <summary>Stores one route's race result (hotspot / Wi-Fi Direct per phone; router per phone and Wi-Fi name).</summary>
    public static void SaveRace(Peer p, JsonObject o)
    {
        var route = Proto.S(o, "route");
        bool ok = Proto.B(o, "ok");
        double score = Math.Min(Proto.D(o, "up"), Proto.D(o, "down"));
        if (route == "router") { if (ok) SaveRouter(p, score, Proto.D(o, "up"), Proto.D(o, "down")); return; }
        // Auto learns only from a route that was really tried and really failed (v0.2.2).
        if (!ok && !Outcome.Counts(Outcome.StateOf(o))) { Dbg.Log("route", $"{p.NameOf(route)} with {p.Name}: {Outcome.StateOf(o)}, so nothing is learned from it"); return; }
        var key = "rs_" + p.Id;
        var all = Load(key);
        var prev = all[route] as JsonObject;
        bool everOk = ok || (prev != null && Proto.B(prev, "everOk"));
        double lastOk = ok ? score : prev != null ? Proto.D(prev, "lastOk") : 0;
        // "hops": the hotspot was on another channel than the router, so this PC's radio hopped between them.
        bool hops = Proto.S(o, "note").Contains("hops");
        all[route] = Proto.Obj(("ok", ok), ("score", score), ("at", Proto.NowMs()), ("everOk", everOk), ("lastOk", lastOk), ("hops", hops), ("hist", Hist(prev, ok, score)),
            ("ups", Last3(prev, "ups", ok ? Proto.D(o, "up") : 0)), ("downs", Last3(prev, "downs", ok ? Proto.D(o, "down") : 0)));
        Settings.Set(key, all.ToJsonString());
    }

    static void SaveRouter(Peer p, double mbps, double up = 0, double down = 0)
    {
        var prev = Load(RouterKey(p));
        Settings.Set(RouterKey(p), Proto.Obj(("score", mbps), ("at", Proto.NowMs()), ("hist", Hist(prev, true, mbps)),
            ("ups", Last3(prev, "ups", up)), ("downs", Last3(prev, "downs", down))).ToJsonString());
    }

    /// <summary>The last 3 good results in one direction (a new one added when given).</summary>
    static JsonArray Last3(JsonObject? prev, string key, double v)
    {
        var l = new List<double>();
        if (prev?[key] is JsonArray a) foreach (var x in a) { try { var d = x?.GetValue<double>() ?? 0; if (d > 0) l.Add(d); } catch { } }
        if (v > 0) l.Add(v);
        while (l.Count > 3) l.RemoveAt(0);
        return new JsonArray(l.Select(x => (JsonNode?)JsonValue.Create(x)).ToArray());
    }

    /// <summary>
    /// Per direction, the average of the last 3 results (Mbit/s): up = this PC → the phone, down = the phone → this
    /// PC. 0 where there's nothing yet.
    /// </summary>
    public static (double up, double down) Dirs(Peer p, string route)
    {
        var o = route == "router" ? Load(RouterKey(p)) : Load("rs_" + p.Id)[route] as JsonObject;
        double Avg(string k)
        {
            if (o?[k] is not JsonArray a) return 0;
            var l = new List<double>();
            foreach (var x in a) { try { var d = x?.GetValue<double>() ?? 0; if (d > 0) l.Add(d); } catch { } }
            return l.Count == 0 ? 0 : l.Average();
        }
        return (Avg("ups"), Avg("downs"));
    }

    public static string AgoText(long at)
    {
        var m = (Proto.NowMs() - at) / 60000;
        return m < 1 ? "just now" : m < 60 ? $"{m} min ago" : m < 1440 ? $"{m / 60} h ago" : $"{m / 1440} d ago";
    }

    /// <summary>A tiny speed history per route: the last 3 good results (speed and date), nothing older than 30 days.</summary>
    const long HistMs = 30L * 86400_000;
    static JsonArray Hist(JsonObject? prev, bool ok, double mbps)
    {
        var keep = new List<JsonObject>();
        if (prev?["hist"] is JsonArray a)
            foreach (var o in a.OfType<JsonObject>()) if (Proto.NowMs() - Proto.L(o, "at") < HistMs) keep.Add((JsonObject)o.DeepClone());
        if (ok && mbps > 0) keep.Add(Proto.Obj(("m", mbps), ("at", Proto.NowMs())));
        var out1 = new JsonArray();
        foreach (var o in keep.Skip(Math.Max(0, keep.Count - 3))) out1.Add(o);
        return out1;
    }

    /// <summary>The earlier results for a route (not the latest), in Mbit/s, for the "before:" hint.</summary>
    public static List<double> Earlier(Peer p, string route)
    {
        var o = route == "router" ? Load(RouterKey(p)) : Load("rs_" + p.Id)[route] as JsonObject;
        if (o?["hist"] is not JsonArray a) return new();
        var list = a.OfType<JsonObject>().Where(x => Proto.NowMs() - Proto.L(x, "at") < HistMs).Select(x => Proto.D(x, "m")).ToList();
        bool latestIn = route == "router" || Proto.B(o, "ok");
        if (latestIn && list.Count > 0) list.RemoveAt(list.Count - 1);
        return list;
    }

    /// <summary>Forgets every speed result and learned setting with this phone (Clear chat's checkbox).</summary>
    public static void Forget(Peer p) => Settings.RemoveWhere(k => k.Contains(p.Id) && new[] { "aus_", "rs_", "rt_", "bs2_", "bs_", "tbl_", "auh_", "tested_", "autotest_" }.Any(k.StartsWith));

    /// <summary>Every finished transfer is also a measurement of the route it used.</summary>
    public static void Record(Peer p, string route, long bytes, long ms, bool outward, bool slowDisk, TransferItem ev)
    {
        if (route == Wfd.Key) { Dbg.Log("wfd", $"a file {(outward ? "to" : "from")} {p.Name}: {Fmt.Size(bytes)} in {ms / 1000.0:0.0} s, {Fmt.MB(ms > 0 ? bytes * 8.0 / ms / 1000.0 : 0)}{(slowDisk ? ", held back by a storage" : "")} (Auto learns nothing from it)"); return; }
        // Full speed and the slow start are two things (v0.2.5.2): the start goes down as seconds.
        // On more than one route (v0.2.5.3): only the part since the last change belongs to this one.
        var (full, secs) = Pace.Steady(ev); double all = ms > 0 && Volatile.Read(ref ev.Turns) == 0 ? bytes * 8.0 / ms / 1000.0 : 0; var r0 = route.Length == 0 ? "router" : route;
        // A storage held it back: at least that much for the route, and the pace a file really gets there (v0.2.5.5).
        if (!slowDisk && bytes >= 200L << 20) Auto.ClearStorage(p, outward, Math.Max(all, full));
        if (slowDisk && bytes >= 200L << 20) Auto.NoteStorage(p, outward, Math.Max(full, ms > 0 ? bytes * 8.0 / ms / 1000.0 : 0), bytes, $"file over {p.NameOf(r0)}");
        if (ms > 0 && !slowDisk && Math.Max(all, full) > 0)
        {
            int freq = r0 == "direct" ? p.LinkFreq : 0;
            // Too short to have a full speed: it only counts when it did better than what's known.
            if (secs >= 10) Auto.Note(p, r0, outward, Math.Max(all, full), Auto.Say.All, freq);
            else if (bytes >= (200L << 20) && (full > 0 || all > Auto.Know(p, r0, outward))) Auto.Note(p, r0, outward, Math.Max(all, full), Auto.Say.Half, freq);
            // A link's start: only one that was made for this file, came up at the first try and carried it to the end.
            if (full > 0 && ev.StartFor == r0 && Volatile.Read(ref ev.Turns) <= 1 && ms < 85_000 && bytes >= (200L << 20)) Auto.NoteStart(p, r0, ms / 1000.0 - bytes * 8.0 / (full * 1e6));
        }
        // Only big transfers count (short ones never reach full speed), averaged with what's saved.
        if (bytes < (1L << 30) || ms <= 0) return;
        var last = Ui.Get(() => p.Events.OfType<TransferItem>().LastOrDefault(e => e.Finished), null);
        if (last != null && last.DiskSlow) { Dbg.Log("route", $"{p.NameOf(route)} with {p.Name}: the storage was the slow part ({last.DiskShare} % / {last.OtherDisk} %), so nothing is learned about the route"); return; }
        double mbps = Math.Max(all, full); if (mbps <= 0) return;
        if (route == "router" || route == "")
        {
            var old = Load(RouterKey(p));
            SaveRouter(p, old.Count > 0 && Proto.NowMs() - Proto.L(old, "at") < RouterFreshMs ? (Proto.D(old, "score") + mbps) / 2 : mbps);
        }
        else
        {
            var old = Load("rs_" + p.Id)[route] as JsonObject;
            double v = old != null && Proto.B(old, "ok") && Proto.D(old, "score") > 0 ? (Proto.D(old, "score") + mbps) / 2 : mbps;
            SaveRace(p, Proto.Obj(("route", route), ("ok", true), ("up", v), ("down", v)));
        }
    }

    /// <summary>Sets up the route picked by hand, through any connection there is (Bluetooth only when there's none).</summary>
    public static bool BuildManual(Peer p, bool sending)
    {
        var r = p.ManualRoute;
        if (r == null) return false;
        if (r == "router") { if (p.ActiveRoute != null) Deactivate(p); return HasRouter(p); }
        return SetUp(p, r, sending, false, _ => { });
    }

    /// <summary>
    /// Sets [route] up now, next to whatever is running (v0.2.3). [quiet]: only if nobody has to tap anything. [run]: gets
    /// the handle to stop it with (Skip on the card). The reason of a no is in LastFail.
    /// </summary>
    public static bool SetUp(Peer p, string route, bool sending, bool quiet, Action<object?> run)
    {
        LastFail = "";
        if (p.Plat != "windows") RouteAsk.StopSetup(p);           // this wins over a setup still running (a reconnect, say)
        if (p.ActiveRoute == route && Sender.Reachable(p)) { Busy(p); return true; }
        Budget.Start(p.Plat == "windows" ? 200_000 : route == Wfd.Key ? 180_000 : 60_000); run(Budget.Handle);
        var mineRun = Budget.Handle; _curRun = mineRun; _curPeer = p.Id;
        try
        {
            if (Turn.Live() is { } h && h.Peer != p.Id) { LastFail = "another device has this PC right now"; return false; }
            if (p.Plat == "windows") { if (p.ActiveRoute != route) Clean.Both(p, $"{p.NameOf(route)} with {p.Name}"); return route == Wfd.Key ? Wfd.Up(p) : route == "hotspot" && PcPc.UpBest(p); }
            if (route == "direct" && !Wlan.HasWifi()) { LastFail = "this PC has no Wi-Fi card"; return false; }
            // Every route starts clean (v0.2.5.4): the old link closes, whatever else is still open too, here and on the other device.
            if (p.ActiveRoute != null && p.ActiveRoute != route) { Step = "going back to the router first"; Deactivate(p, rejoinHome: true, quiet: true); Home(p, $"before {p.NameOf(route)}"); }
            if (p.ActiveRoute != route)
            {
                Step = "closing what's still open";
                if (Clean.Both(p, $"{p.NameOf(route)} with {p.Name}", byHand: p.ManualRoute == route && !quiet) is { Length: > 0 } open) { LastFail = open; return false; }
            }
            lock (Lock)
            {
                if (p.ActiveRoute == route) return true;
                // Every change of route goes home first (v0.2.4): the old link closes, both are back on the router, then the new
                // one. Without that this PC once stood there with no network and no phone to talk to (25 Dec).
                if (p.ActiveRoute != null) { Step = "going back to the router first"; Deactivate(p, rejoinHome: true, quiet: true); Home(p, $"before {p.NameOf(route)}"); }
                // Right after a drop the connection over the cable or router is often a few seconds from coming back.
                if (p.Control == null && (HasRouter(p) || Lan.HasCable())) { Step = "waiting for the connection to the phone"; Node.AwaitControl(p, Budget.Cap(3000)); }
                if (p.Control != null)
                {
                    _quiet = quiet;
                    try { return Activate(p, route); } finally { _quiet = false; }
                }
                if (p.BtNearby) return route == "hotspot" ? Beacon.LinkHotspot(p) : Beacon.ConnectToPhone(p);
                LastFail = $"{p.Name} isn't connected";
                return false;
            }
        }
        finally { Budget.Finish(); if (ReferenceEquals(_curRun, mineRun)) _curRun = null; }
    }
    static volatile bool _quiet;

    public static bool HasRouterNow(Peer p) => HasRouter(p);

    /// <summary>
    /// Both home (v0.2.4): the phone is reached over the router again. True at once when it already is; false after
    /// [ms], or at once when the two haven't shared a router lately. Checked, never assumed.
    /// </summary>
    public static bool Home(Peer p, string why, int ms = 10_000)
    {
        bool Via() => p.Control != null && Proto.RouteOf(p.Control.C.RemoteIp) == "router";
        if (Via()) return true;
        if (!p.Addrs.TryGetValue("router", out var rip) || Proto.NowMs() - Math.Max(Interlocked.Read(ref p.SharedAt), p.Seen.GetValueOrDefault("router")) > 15 * 60_000) return false;
        long t0 = Proto.NowMs();
        while (Proto.NowMs() - t0 < ms && !Budget.Stopped)
        {
            if (Via()) { Dbg.Log("home", $"both on the router again after {(Proto.NowMs() - t0) / 1000.0:0.0} s ({why})"); return true; }
            var net = Proto.Net(rip);
            var on = Lan.All().Any(a => a.Net == net);
            if (!on && Proto.NowMs() - t0 > 4000 && Lan.All().Any()) break;      // this PC is on another network
            if (on && !p.Dialing) Node.Dial(p, rip);
            Budget.Hold(); Thread.Sleep(400); Lan.Clear();
        }
        Dbg.Log("home", $"{p.Name} isn't reachable over the router after {(Proto.NowMs() - t0) / 1000} s ({why})");
        return false;
    }

    /// <summary>Wi-Fi is back on: a chosen route that's waiting for it (after a Skip with no cable) carries on.</summary>
    public static void OnRadioOn()
    {
        foreach (var p in Node.AllPeers())
            if (p.ManualRoute is "direct" or "hotspot" && p.ActiveRoute == null && p.Control != null && WaitingForWifi.TryRemove(p.Id, out _))
                Node.Bg(() => { if (!RouteAsk.BuildLive(p, true)) Say(p, $"{p.NameOf(p.ManualRoute ?? "direct")} didn't come up; the next file tries it again."); }, "radio-on");
    }
    /// <summary>Devices whose chosen route waits for this PC's Wi-Fi to come back on (you skipped, no cable).</summary>
    public static readonly ConcurrentDictionary<string, byte> WaitingForWifi = new();

    /// <summary>The phone is showing the Wi-Fi pop-up for a switch to this PC right now.</summary>
    public static bool PhoneAsking(Peer p) => UserWait.TryGetValue(p.Id, out var w) && Proto.NowMs() - w.since < 180_000;

    static readonly ConcurrentDictionary<string, object?> PhoneRun = new();

    /// <summary>
    /// The phone sends a file and wants a link with this PC ([force]), next to the transfer that's already on its way over
    /// the router. This PC leads every link between the two. An older Velox asks before it sends: it gets what's open.
    /// </summary>
    public static void OnWant(Peer p, long bytes, string force, bool bg, bool quiet)
    {
        void None(string why) => Node.SendAny(p, Proto.Obj(("t", "route_none"), ("reason", why)));
        if (Race.Running) { None("a speed test is running"); return; }
        var want = force is "direct" or "hotspot" or Wfd.Key ? force : p.ManualRoute is "direct" or "hotspot" or Wfd.Key ? p.ManualRoute : null;
        if (!bg && want == null) { if (p.ActiveRoute != null) { Busy(p); Node.Send(p, Proto.Obj(("t", "route_active"), ("route", p.ActiveRoute))); } else None(""); return; }
        if (p.ActiveRoute == want && Sender.Reachable(p)) { Busy(p); Node.Send(p, Proto.Obj(("t", "route_active"), ("route", want), ("ip", want is "direct" or Wfd.Key ? Wlan.LocalIpIn(Proto.Net(p.RouteIp ?? "0.0.0.0")) ?? "" : ""))); return; }
        // Set up, the phone hears "route_active" from the setup itself.
        bool ok = SetUp(p, want!, sending: false, quiet, h => PhoneRun[p.Id] = h);
        PhoneRun.TryRemove(p.Id, out _);
        if (!ok) None(LastFail.Length > 0 ? LastFail : "it didn't come up");
    }

    /// <summary>"Skip" tapped on the phone while a link is being set up for its file.</summary>
    static readonly ConcurrentDictionary<string, bool> PhoneSkip = new();
    public static void OnSkip(Peer p) { PhoneSkip[p.Id] = true; if (PhoneRun.TryGetValue(p.Id, out var h)) { LastFail = "skipped by you"; Budget.StopRun(h); } }
    public static bool TakeSkip(Peer p) => PhoneSkip.TryRemove(p.Id, out _);

    public static void Busy(Peer p) { Interlocked.Exchange(ref _lastBusy, Proto.NowMs()); Touch(p); }

    // ---------------- closing a fast link (v0.2.3: one rule for every link) ----------------
    // 5 minutes after the last file or chat message. The route you picked stays picked; the next file makes the link
    // again. While a file is being picked, here or on the other device, the 5 minutes stand still (10 at most).
    const long IdleCloseMs = 5 * 60_000, PickMaxMs = 10 * 60_000;
    static readonly ConcurrentDictionary<string, long> LastUse = new();
    static readonly ConcurrentDictionary<string, long> Picking = new();

    /// <summary>The file picker opened or closed, here ([tell] the other device) or there.</summary>
    public static void Pick(Peer p, bool on, bool tell)
    {
        if (on) Picking[p.Id] = Proto.NowMs(); else Picking.TryRemove(p.Id, out _);
        Touch(p);
        if (tell) Node.Bg(() => Node.Send(p, Proto.Obj(("t", "picking"), ("on", on))), "picking");
    }

    /// <summary>A transfer or a chat message with [p]: the 5 minutes start again.</summary>
    public static void Touch(Peer p) => LastUse[p.Id] = Proto.NowMs();
    static readonly ConcurrentDictionary<string, long> ReadyAt = new();
    /// <summary>The link with [p] is up: only now the five minutes begin (v0.2.5.5). One was closed one second after it was made (29 Dec).</summary>
    public static void Ready(Peer p) { ReadyAt[p.Id] = Proto.NowMs(); Touch(p); }

    /// <summary>This PC reaches the internet (a cable, or its Wi-Fi when it's still on the router).</summary>
    public static bool PcOnline()
    {
        try
        {
            var lvl = NetworkInformation.GetInternetConnectionProfile()?.GetNetworkConnectivityLevel();
            return lvl is NetworkConnectivityLevel.InternetAccess or NetworkConnectivityLevel.ConstrainedInternetAccess;
        }
        catch { return true; }
    }

    /// <summary>Called about once a second while nothing is sent. True: the link was closed.</summary>
    public static bool CloseWhenIdle(Peer p)
    {
        LastUse.TryAdd(p.Id, Proto.NowMs());
        if (Picking.TryGetValue(p.Id, out var at)) { if (Proto.NowMs() - at < PickMaxMs) { Touch(p); return false; } Picking.TryRemove(p.Id, out _); }
        // Picked by hand it stays until something else is picked, the chat is left or Velox ends (v0.2.5.7).
        if (p.ManualRoute != null && p.ManualRoute == p.ActiveRoute) { Touch(p); return false; }
        if (Proto.NowMs() - Math.Max(LastUse[p.Id], ReadyAt.GetValueOrDefault(p.Id)) < IdleCloseMs) return false;
        Say(p, $"{p.NameOf(p.ActiveRoute ?? "direct")} closed: nothing sent for 5 min");
        Deactivate(p, rejoinHome: true, quiet: true);
        return true;
    }
    /// <summary>A link made elsewhere (Wfd) is watched like every other one.</summary>
    public static void Adopt(Peer p) { _btHold = false; Ready(p); Watch(p); }
    public static void Idle(Peer p) => Interlocked.Exchange(ref _lastBusy, Proto.NowMs());

    /// <summary>The phone moves its Wi-Fi onto this PC's hotspot on purpose (it leaves its router for a transfer): wait for it.</summary>
    public static void Hold(Peer p, long ms)
    {
        Interlocked.Exchange(ref p.HoldUntil, Proto.NowMs() + Math.Clamp(ms, 0, 600_000)); Busy(p);
        Dbg.Log("route", $"{p.Name} is moving onto this PC's hotspot: the hotspot stays open for it");
    }

    /// <summary>One log line at the start of every transfer over a fast link: which channels, and whether this PC hops.</summary>
    public static void LogChannels(Peer p)
    {
        if (p.ActiveRoute == null) return;
        try
        {
            int router = Wlan.Current()?.Channel ?? 0;
            Dbg.Log("channels", $"this PC: {(Lan.HasCable() ? "on a cable · " : "")}Wi-Fi {(router > 0 ? $"on {Wlan.Current()?.Profile} channel {router}" : "not on a router")} · {p.NameOf(p.ActiveRoute)}{(p.ActiveRoute != "hotspot" && p.LinkFreq > 0 ? " on " + Race.Band(p.LinkFreq) : p.ActiveRoute == "hotspot" ? " (Windows doesn't say its channel; the phone's log does)" : "")}");
        }
        catch { }
    }

    static bool Activate(Peer p, string route)
    {
        Busy(p);
        bool up;
        try { up = route == Wfd.Key ? Wfd.Up(p) : route == "hotspot" ? ActivateHotspot(p) : ActivateDirect(p); }
        catch (Exception e) { LastFail = e.Message; Dbg.Log("route", $"{p.NameOf(route)}: {e}"); up = false; }
        // Only a real failure counts against a route; a "no" to the join message, or a link that needs a tap, doesn't.
        if (!up && route != Wfd.Key && !_softFail && !_quiet && !Outcome.ByUser(LastFail)) SaveRace(p, Proto.Obj(("route", route), ("ok", false)));
        _softFail = false;
        return up;
    }

    /// <summary>The phone is showing the Wi-Fi pop-up for this switch: wait for the user (no countdown).</summary>
    static readonly ConcurrentDictionary<string, (string sid, long since)> UserWait = new();
    public static void OnUserWait(Peer p, string sid) { UserWait[p.Id] = (sid, Proto.NowMs()); Dbg.Log("route", "the phone is asking you to join (Wi-Fi pop-up); waiting for your answer"); }
    /// <summary>Set when the last hotspot try ended because the user said no: not a failure of the route.</summary>
    [ThreadStatic] static bool _softFail;

    /// <summary>
    /// Waits for the phone's join. Normally within the switch's time limit; while the phone shows the Wi-Fi pop-up,
    /// as long as the user takes (3 minutes at most, a hidden safety net), unless Stop is pressed.
    /// </summary>
    static JsonObject? AwaitJoin(Peer p, TaskCompletionSource<JsonObject> t, string sid)
    {
        var key = "routeconn:" + p.Id;
        long hardEnd = Proto.NowMs() + 75_000;
        try
        {
            while (true)
            {
                if (t.Task.Wait(500)) return t.Task.IsCompletedSuccessfully ? t.Task.Result : null;
                if (Budget.Stopped) return null;
                if (UserWait.TryGetValue(p.Id, out var w) && w.sid == sid)
                {
                    // As long as the phone's pop-up is open there's no limit; an old Velox (no join_wait) gets 3 minutes.
                    if (JoinWait.PeerId == p.Id) { UserWait[p.Id] = (sid, Proto.NowMs()); continue; }
                    if (Proto.NowMs() - w.since > 190_000) return null;
                    continue;
                }
                if ((Budget.Left() <= 0 || Proto.NowMs() > hardEnd) && Proto.NowMs() - Interlocked.Read(ref JoinWait.LookedAt) > 10_000) return null;
            }
        }
        finally { Node.Pending.TryRemove(key, out _); UserWait.TryRemove(p.Id, out _); }
    }

    static bool ActivateHotspot(Peer p)
    {
        _softFail = false;
        LastFail = "";
        // The hotspot needs the same Wi-Fi card as Wi-Fi Direct: unusable means no hotspot either (say so at once).
        if (Hotspot.CardProblem() is { } bad) { LastFail = bad; Say(p, $"Hotspot: {bad}"); return false; }
        Step = "starting the PC hotspot";
        Say(p, "Switching to the PC hotspot (the PC keeps its internet)…");
        Hotspot.PhoneBand = () => Race.PhoneBandOnHotspot(p);
        var (ssid, pass) = Hotspot.Credentials();
        var hr = Hotspot.StartAsync(ssid, pass, s => Node.Say(s)).GetAwaiter().GetResult();
        if (hr.Error != null) { LastFail = hr.Error; Say(p, hr.Error); Hotspot.StopAsync().GetAwaiter().GetResult(); return false; }
        Step = "the phone is joining the hotspot";
        // This PC leads the switch: the phone only follows. Each try has an id; a try this PC gives up on is
        // cancelled on the phone, and the PC waits for its last word before doing anything else (no two plans at once).
        ssid = hr.Ssid; pass = hr.Pass;
        for (int attempt = 0; attempt < 2; attempt++)
        {
            if (attempt > 0)
            {
                if (Budget.Left() < 15_000) { Dbg.Log("route", "not enough time for a second try"); break; }
                Dbg.Log("route", "the phone didn't join; trying once more");
            }
            if (!Node.AwaitControl(p, 15_000)) { LastFail = $"{p.Name} isn't connected"; break; }
            var sid = Guid.NewGuid().ToString("N")[..8];
            var t = Node.Expect("routeconn:" + p.Id);
            if (!Node.SendSure(p, Proto.Obj(("t", "route_join"), ("route", "hotspot"), ("ssid", ssid), ("pass", pass), ("ip", "192.168.137.1"),
                    ("sid", sid), ("manual", p.ManualRoute != null), ("quiet", _quiet), ("ms", Math.Max(5000, Budget.Cap(60_000) - 3000)))))
            { Node.Pending.TryRemove("routeconn:" + p.Id, out _); continue; }
            var r = AwaitJoin(p, t, sid);
            var ip = r == null ? "" : Proto.S(r, "ip");
            if (ip.Length > 0)
            {
                p.RouteIp = ip; p.ActiveRoute = "hotspot"; p.LinkHow = "pc_hotspot"; _btHold = false;
                Node.Send(p, Proto.Obj(("t", "route_active"), ("route", "hotspot")));
                JoinWait.Done(p, "it's on the hotspot");
                Say(p, $"Now on {Node.MyName}'s hotspot");
                Node.Publish();
                Watch(p);
                return true;
            }
            if (r == null)
            {
                // Out of time: tell the phone to stop, and wait (briefly) until it has.
                var t2 = Node.Expect("routeconn:" + p.Id);
                Node.Send(p, Proto.Obj(("t", "route_cancel"), ("sid", sid)));
                t2.Task.Wait(4000);
                Node.Pending.TryRemove("routeconn:" + p.Id, out _);
                LastFail = Budget.Stopped ? "skipped by you" : $"{p.Name} didn't join in time"; Say(p, LastFail);
                break;
            }
            if (Proto.B(r, "declined"))
            {
                // The user closed the Wi-Fi pop-up (or the phone's screen is off): go on at once, no second try,
                // and it doesn't count against the hotspot.
                LastFail = Proto.S(r, "reason", "skipped by you");
                Say(p, $"Not using the hotspot ({LastFail}); going on without it");
                _softFail = true;
                break;
            }
            LastFail = Proto.S(r, "reason", $"{p.Name} couldn't join");
            Dbg.Log("route", $"{p.Name} couldn't join: {LastFail}");
            if (_quiet) break;
            if (Proto.B(r, "notseen") && attempt == 0 && Budget.Left() > 20_000)
            {
                Say(p, "The phone can't see the hotspot; restarting it…");
                if (!Race.RestartHotspot(p, ref ssid, ref pass)) break;
            }
        }
        Hotspot.StopAsync().GetAwaiter().GetResult();
        return false;
    }

    /// <summary>Why the last route setup failed, in plain words ("" if unknown).</summary>
    public static volatile string LastFail = "";
    /// <summary>What the setup is doing right now, for the countdown card ("joining the group").</summary>
    public static volatile string Step = "";

    static bool ActivateDirect(Peer p)
    {
        LastFail = "";
        Step = "checking this PC's Wi-Fi";
        // Wi-Fi switched off: turn it on (and back off afterwards). Can't be turned on: say why at once.
        var radio = Hotspot.EnsureRadio(m => { Step = "turning this PC's Wi-Fi on"; Say(p, m); });
        if (radio != null) { LastFail = radio; Say(p, $"{p.Name}'s hotspot: {radio}"); return false; }
        if (!Wlan.HasWifi()) { LastFail = "this PC has no Wi-Fi card"; return false; }
        Say(p, Lan.All().Any(a => a.Wired) ? $"Joining {p.Name}'s hotspot (this PC keeps its internet over the cable)…" : $"Joining {p.Name}'s hotspot (this PC has no internet while it's on)…");
        var t = Node.Expect("p2p:" + p.Id);
        Step = "the phone is creating the group";
        var q = Proto.Obj(("t", "p2p_create"));
        if (!Node.SendSure(p, q)) { LastFail = $"{p.Name} isn't connected"; return false; }
        var r = Node.AwaitSure(p, "p2p:" + p.Id, t, 45_000, q);
        if (r == null || Proto.S(r, "t") == "p2p_failed") { LastFail = r == null ? (Budget.Stopped ? "skipped by you" : $"{p.Name} made no group in time") : $"{p.Name}: {Proto.S(r, "reason", "no group")}"; Say(p, $"{p.Name}'s hotspot did not start" + (r != null ? $" ({Proto.S(r, "reason")})" : "")); return false; }
        string ssid = Proto.S(r, "ssid"), pass = Proto.S(r, "pass"), gip = Proto.S(r, "ip", "192.168.49.1");
        Node.Send(p, Proto.Obj(("t", "route_join"), ("route", "direct")));
        _restore = Wlan.Home(); _ssid = ssid;
        Proto.Learn(gip, "direct");
        Step = "joining the group";
        string? myDirect = Wlan.JoinPhone(ssid, pass, gip, Budget.Cap(40_000), Proto.I(r, "freq"));
        if (myDirect == null)
        {
            LastFail = Wlan.LastError.Length > 0 ? Wlan.LastError : "this PC couldn't join the phone's group";
            Wlan.Leave(ssid, _restore);
            Hotspot.RestoreRadio();
            Node.AwaitControl(p, 20_000);
            Node.Send(p, Proto.Obj(("t", "route_down")));
            Say(p, $"{Node.MyName} couldn't join {p.Name}'s hotspot ({LastFail}); back on the router.");
            return false;
        }
        Step = "checking the link";
        Thread.Sleep(1000);
        p.RouteIp = gip; p.ActiveRoute = "direct"; p.LinkHow = "them"; p.LinkFreq = Proto.I(r, "freq"); _btHold = false; Ready(p);
        Node.Dial(p, gip);
        var end = Proto.NowMs() + 10_000;
        while (Proto.NowMs() < end && p.Control?.C.RemoteIp != gip) Thread.Sleep(200);
        // The phone must send to this PC's address on the group (a PC on a cable stays reachable on the router too).
        Node.Send(p, Proto.Obj(("t", "route_active"), ("route", "direct"), ("ip", myDirect ?? "")));
        Dbg.Log("direct", $"on the group as {myDirect}; phone at {gip}");
        Say(p, $"Now on {p.Name}'s hotspot");
        // A PC on Wi-Fi only has no internet while it's on the group: say so once (the idle rule closes it).
        Node.Bg(() => { Thread.Sleep(4000); if (p.ActiveRoute == "direct" && !PcOnline()) Say(p, $"{Node.MyName} is offline while {p.Name}'s hotspot is open. It closes when you leave this chat."); }, "inet-note");
        Node.Publish();
        Watch(p);
        return true;
    }

    /// <summary>A link set up over Bluetooth (no router): held until idle for 5 minutes.</summary>
    public static void AdoptBt(Peer p, string route, string ip, string? ssid = null, string? restore = null)
    {
        p.ActiveRoute = route; p.RouteIp = ip; _btHold = true;
        if (ssid != null) { _ssid = ssid; _restore = restore; }
        Busy(p);
        Watch(p);
        Node.Publish();
    }

    /// <summary>Goes back to the router after about 15 s with nothing to send (5 min for Bluetooth links).</summary>
    static void Watch(Peer p) => Node.Bg(() =>
    {
        Ready(p);
        int noControl = 0, homeN = 0, smallN = 0; long bytes = -1, movedAt = Proto.NowMs(), carried = 0; var had = new HashSet<string>();
        while (p.ActiveRoute != null)
        {
            Thread.Sleep(500);
            var files = Mover.LiveWith(p);
            long sum = files.Sum(e => Interlocked.Read(ref e.Done));
            if (sum != bytes) { bytes = sum; movedAt = Proto.NowMs(); }
            // Made over Bluetooth because there was no router (v0.2.4): both are on one again, so it isn't needed any more.
            if (_btHold && files.Count == 0 && p.ManualRoute == null && Lan.HasCable() && HasRouter(p)) { if (++homeN >= 6 && !(p.Addrs.TryGetValue("router", out var rip) && Sender.Answers(rip))) homeN = -60;     // hearing isn't reaching (v0.2.5.3): a call has to get through first
                if (homeN >= 6) { Dbg.Log("home", "both are on the router again: the link made without it closes"); Deactivate(p); return; } }
            else homeN = 0;
            // Made over Bluetooth for something small, and it costs this PC its Wi-Fi (seen: offline for 41 KB): it closes right after.
            foreach (var e in files) if (had.Add(e.Xfer)) carried += e.Total;
            if (_btHold && files.Count == 0 && p.Queue.Count == 0 && p.ManualRoute == null && p.ActiveRoute == "direct" && carried is > 0 and < 200_000_000 && !Lan.HasCable() && Wlan.Home().Length > 0)
            { if (++smallN >= 20) { Dbg.Log("home", "the small file is through: the link closes, this PC gets its Wi-Fi back"); Deactivate(p); return; } }
            else smallN = 0;
            if (files.Count > 0) Touch(p);          // a file on its way, or waiting to go on, holds the link
            bool idle = Volatile.Read(ref Node.ActiveBulk) == 0 && p.Queue.Count == 0;
            if (!idle && Proto.NowMs() - movedAt < 30_000) { Busy(p); continue; }
            // Closed 5 minutes after the last file or message. Checked every 10 s, and at once when the connection over
            // it breaks or this PC's Wi-Fi is switched off.
            if (Race.Running) continue;
            // This PC is closing the link itself right now (Back to router, say): its end is no failure (v0.2.2).
            if (p.Closing) { noControl = 0; continue; }
            // The phone said it's moving between networks: the link is kept until it's back on it.
            if (Proto.NowMs() < Interlocked.Read(ref p.HoldUntil))
            {
                if (p.Control != null && Proto.RouteOf(p.Control.C.RemoteIp) == "hotspot") Interlocked.Exchange(ref p.HoldUntil, 0);
                Busy(p); noControl = 0; _misses = 0; continue;
            }
            if (CloseWhenIdle(p)) return;
            bool urgent = Interlocked.Exchange(ref _checkNow, 0) == 1 || (p.Control == null ? ++noControl >= 2 : (noControl = 0) != 0);
            if (!urgent && Proto.NowMs() - _lastHealth < 10_000) continue;
            _lastHealth = Proto.NowMs();
            if (Sender.Reachable(p)) { _misses = 0; noControl = 0; continue; }
            if (!urgent && ++_misses < 2) continue;
            _misses = 0;
            if (p.Closing || p.ActiveRoute == null) continue;
            var was = p.ActiveRoute ?? "direct";
            if (p.ManualRoute == was && Hotspot.CardProblem() is { } bad)
            {
                Say(p, $"{p.NameOf(was)} dropped: {bad}. The next file tries it again.");
                Deactivate(p, rejoinHome: false);
                return;
            }
            if (p.ManualRoute == was)
            {
                // Your chosen route dropped: home first, then back to it, with the card from the first second. If it can't come back, the next transfer asks you.
                Deactivate(p, rejoinHome: true, quiet: true);
                Home(p, $"{p.NameOf(was)} dropped");
                if (!RouteAsk.BuildLive(p, true, $"{p.NameOf(was)} dropped, reconnecting") && p.ManualRoute == was)
                    Say(p, $"{p.NameOf(was)} didn't come back. It stays chosen: the next file tries it again and goes over the router if it can't.");
                return;
            }
            Say(p, $"The {p.NameOf(was)} link stopped answering; back on the router");
            Deactivate(p);
            return;
        }
    }, "route-watch");

    /// <summary>
    /// The route picked by hand (from this PC or the phone). "auto" clears it. Sets the route up right away;
    /// if that fails, says why and stays where it was.
    /// </summary>
    static long _lastRefusal;
    /// <summary>Counts the picks by hand: an older one that's still being set up never wins over a newer one (v0.2.4).</summary>
    static int _pickNo;
    static volatile object? _curRun; static volatile string _curPeer = "";
    static void StopCurrent(string why)
    {
        var r = _curRun; if (r == null) return;
        Dbg.Log("route", $"{why}: the setup that's still running stops");
        Budget.StopRun(r); JoinWait.Skip();
        for (long until = Proto.NowMs() + 12_000; ReferenceEquals(_curRun, r) && Proto.NowMs() < until;) Thread.Sleep(200);
    }

    public static void SetManual(Peer p, string route, bool there = false)
    {
        int no = Interlocked.Increment(ref _pickNo); route = route.ToLowerInvariant();
        Dbg.With(p); p.PickMine = true; Dbg.Log("route", $"{route} picked for {p.Name} · by {(there ? $"somebody on {p.Name}" : "you, on this PC")}");
        if (_curPeer == p.Id) StopCurrent($"{route} was picked for {p.Name}");
        if (route != "auto" && !Trust.IsOpen(p))
        {
            p.Switching = $"Waiting for {p.Name} to accept…"; Node.Publish();
            bool yes = Trust.AwaitOpen(p, "a route change", () => Volatile.Read(ref _pickNo) == no, 120_000, s => { p.Switching = s; Node.Publish(); });
            p.Switching = ""; Node.Publish();
            if (!yes) { p.Add(new InfoItem($"{p.Name} hasn't accepted this PC yet")); return; }
        }
        // One thing at a time (v0.2.5.4): a file or a test that isn't this pair's file runs to its end first. The pick is kept.
        var turn = ""; bool own = Turn.Live() is { Kind: "file" } h && h.Peer == p.Id;
        if (!own && route != "auto" && (route is "direct" or "hotspot" or Wfd.Key || Turn.Live() != null))
        {
            turn = Guid.NewGuid().ToString();
            if (route is "direct" or "hotspot" or "router" or Wfd.Key && !(p.Plat == "windows" && route == "direct")) { p.ManualRoute = route; Node.Publish(); }
            var said = "";
            var got = Turn.Take(p, "pick", turn, Proto.NowMs(), $"{(route == "auto" ? "Auto" : p.NameOf(route))} with {p.Name}", () => Volatile.Read(ref _pickNo) == no,
                w => { p.Switching = w; Node.Publish(); if (there && w.Length > 0 && w != said) { said = w; Node.Send(p, Proto.Obj(("t", "note"), ("text", w))); } });
            p.Switching = ""; Node.Publish();
            if (got == "no") return;
        }
        try { PickNow(p, route, no); } finally { if (turn.Length > 0) Turn.Done(p, turn); }
    }

    /// <summary>A test of one route (v0.2.5.7) sets it up exactly like a pick by hand, and it stays open. The test has its turn already.</summary>
    public static bool ForTest(Peer p, string route) { p.PickMine = true; PickNow(p, route, Interlocked.Increment(ref _pickNo)); for (long end = Proto.NowMs() + 20_000; Proto.NowMs() < end && !(p.Control != null && p.Route == route) && (route == "router" || p.ActiveRoute == route);) Thread.Sleep(200);
        return route == "router" ? p.Control != null && p.Route == "router" : p.ActiveRoute == route; }
    public static void StopForTest() { Interlocked.Increment(ref _pickNo); StopCurrent("Stop was pressed"); }

    static void PickNow(Peer p, string route, int no)
    {
        if (route is not ("router" or "auto")) { StopCurrent($"{route} was picked for {p.Name}"); Visit.Only(p); }
        if (p.Plat == "windows") { PcPc.SetManual(p, route); return; }
        WaitingForWifi.TryRemove(p.Id, out _);
        if (route == "auto")
        {
            p.ManualRoute = null;
            Say(p, "Route: Auto");
            Node.Publish();
            return;
        }
        if (route == "router")
        {
            // Never refused (v0.2.3): the pick is kept, this PC's hotspot or the group closes, and the phone falls back
            // on its own Wi-Fi.
            p.ManualRoute = "router"; Node.Publish();
            if (p.ActiveRoute != null) ToRouter(p, () => Deactivate(p, true, quiet: true));
            else if (p.Route == "hotspot" || Hotspot.OursOn)
                ToRouter(p, () =>
                {
                    // Joined by hand: a clear order, so it closes your own hotspot too, unless someone else is on it.
                    if (Hotspot.OursOn || Hotspot.Clients() <= 1) Hotspot.StopAsync(any: true).Wait(15_000);
                    else Node.Send(p, Proto.Obj(("t", "note"), ("text", $"Go back to your own Wi-Fi: another device is still on {Node.MyName}'s hotspot, so it stays on")));
                    if (p.Control != null && Proto.RouteOf(p.Control.C.RemoteIp) == "hotspot") p.Control.Close();
                });
            // Picked by hand: this PC itself has to be on it (v0.2.4).
            if (!Lan.HasCable() && Wlan.HasWifi() && !Hotspot.RadioOff() && Wlan.Current() == null) Wlan.GoHome();
            Say(p, "Route: Router (chosen)");
            Node.Publish();
            return;
        }
        // Wi-Fi Direct and the hotspot need this PC's Wi-Fi card: not usable means not choosable (said once).
        if (route is "direct" or "hotspot" or Wfd.Key && Hotspot.CardProblem() is { } bad)
        {
            if (Proto.NowMs() - _lastRefusal > 10_000) Say(p, $"{p.NameOf(route)} can't be chosen: {bad}");
            if (p.ManualRoute == route) { p.ManualRoute = Visit.Kept(p) is { } k && k != route ? k : null; Node.Publish(); }      // it was shown as chosen all the same (v0.2.5.6)
            _lastRefusal = Proto.NowMs();
            return;
        }
        p.ManualRoute = route; Node.Publish();
        if (route == Wfd.Key && Wfd.OtherHost(p)) Mover.Around(p, "the router", () => Deactivate(p, true, quiet: true));
        bool ok = p.ActiveRoute == route && Sender.Reachable(p);
        if (!ok)
        {
            // A file on its way goes on: over the router while the link is made next to it, or stopped for a moment.
            void Make() => ok = SetUp(p, route, true, false, _ => { });
            // From one fast link to one that leaves everybody on the router (v0.2.5.2): back onto the router first, so the file runs while the new one is made.
            if (p.ActiveRoute != null && !Mover.CostsInternet(p, route) && Mover.LiveWith(p).Count > 0 && HasRouterNow(p))
            {
                Mover.Around(p, "the router", () => { Deactivate(p, true, quiet: true); Home(p, "the router carries the file meanwhile"); });
                if (Volatile.Read(ref _pickNo) != no) return;
            }
            if (p.ActiveRoute != null || Mover.CostsInternet(p, route)) Mover.Around(p, p.NameOf(route), Make);
            else { Make(); if (ok) Mover.Follow(p); }
        }
        // Picked something else meanwhile, here or on the other device: that one counts, and this link goes again.
        if (Volatile.Read(ref _pickNo) != no || p.ManualRoute != route)
        {
            Dbg.Log("route", $"{p.NameOf(route)} came {(ok ? "up" : "to nothing")}, but a newer pick counts ({p.ManualRoute ?? "auto"})");
            if (ok && Volatile.Read(ref _pickNo) == no && p.ManualRoute != null) Mover.Around(p, "the router", () => Deactivate(p, true, quiet: true));
            return;
        }
        if (!ok) Say(p, $"Couldn't set up {p.NameOf(route)} right now{(LastFail.Length > 0 ? $" ({LastFail})" : "")}. It stays chosen: the next file tries it again and goes over the router if it can't.");
        else { p.LinkMine = true; Say(p, $"Route: {p.NameOf(route)} (chosen)"); }
        Node.Publish();
    }

    /// <summary>Only the pick (from "Send to"): the link itself is made when the file starts.</summary>
    public static void PickOnly(Peer p, string route)
    {
        var want = route == "auto" ? null : route;
        if (p.ManualRoute == want) return;
        p.ManualRoute = want; p.PickMine = true; Node.Publish();
        // From "Send to": for these files only (v0.2.4).
        if (want != null) Node.Bg(() =>
        {
            Thread.Sleep(10_000); while (Mover.LiveWith(p).Count > 0) Thread.Sleep(1000);
            if (p.ManualRoute == want && p.ActiveRoute == null) { p.ManualRoute = Visit.Kept(p); Node.Publish(); }
        }, "pick-once");
        Say(p, want == null ? "Route: Auto" : $"Route: {p.NameOf(want)} (chosen)");
    }

    /// <summary>
    /// Leaves the link for the router: files on their way stop for a moment and go on there, the status under the name
    /// says so from the click on, and if the other device isn't back in 20 s, the chat says where it should go.
    /// </summary>
    public static void ToRouter(Peer p, Action close)
    {
        p.Switching = "Moving to the router…"; Node.Publish();
        long t0 = Proto.NowMs();
        try { Mover.Around(p, "the router", close); }
        finally
        {
            Node.Bg(() =>
            {
                bool back = false;
                while (!back && Proto.NowMs() - t0 < 20_000) { back = p.Control != null && p.Route == "router"; if (!back) { Node.AwaitControl(p, 1000); Thread.Sleep(300); } }
                p.Switching = ""; Node.Publish();
                Dbg.Log("route", back ? $"back on the router with {p.Name} after {(Proto.NowMs() - t0) / 1000.0:0.0} s" : $"{p.Name} isn't on the router 20 s after the pick");
                if (!back) Say(p, $"{p.Name} doesn't answer over {(Wlan.Home() is { Length: > 0 } h ? h : "the router")} yet. Files go another way meanwhile.");
            }, "to-router");
        }
    }

    /// <summary>The saved figures for the speed panel: (route, Mbit/s or 0 if failed, ok, when).</summary>
    public static List<(string route, double mbps, bool ok, long at)> Summary(Peer p)
    {
        var list = new List<(string, double, bool, long)>();
        var r = Load(RouterKey(p));
        if (r.Count > 0) list.Add(("router", Proto.D(r, "score"), true, Proto.L(r, "at")));
        var all = Load("rs_" + p.Id);
        foreach (var route in new[] { "hotspot", "direct" })
            if (all[route] is JsonObject o) list.Add((route, Proto.D(o, "score"), Proto.B(o, "ok"), Proto.L(o, "at")));
        return list;
    }

    /// <summary>A result older than this is shown greyed and never counts as "best".</summary>
    public const long FreshMs = 24 * 3600_000L;

    /// <summary>
    /// The one results table both devices show: the latest result per route, with its time. "Best" comes from
    /// this same table on both, so they always agree.
    /// </summary>
    public static JsonObject TableMsg(Peer p)
    {
        var arr = new JsonArray();
        foreach (var (route, mbps, ok, at) in Summary(p))
        {
            var (du, dd) = Dirs(p, route);
            arr.Add(Proto.Obj(("route", route), ("mbps", mbps), ("ok", ok), ("at", at), ("hist", new JsonArray(Earlier(p, route).Select(x => (JsonNode?)JsonValue.Create(x)).ToArray())),
                ("pcToPhone", du), ("phoneToPc", dd)));
        }
        return Proto.Obj(("t", "results_table"), ("routes", arr));
    }

    /// <summary>The best fresh route in the table, or null.</summary>
    public static (string route, double mbps)? BestOf(Peer p)
    {
        // Ranked by what "fastest" means (Speed tests setting): both directions when known, else the one figure.
        double Rank((string route, double mbps, bool ok, long at) x)
        {
            var (u, d) = Dirs(p, x.route);
            return u > 0 || d > 0 ? FastMetric.Score(u, d) : x.mbps;
        }
        var best = Summary(p).Where(x => x.ok && x.mbps > 0 && Proto.NowMs() - x.at < FreshMs).OrderByDescending(Rank).FirstOrDefault();
        return best.route == null ? null : (best.route, Rank(best));
    }

    public static bool HasRouter(Peer p) => p.Addrs.ContainsKey("router") && Proto.NowMs() - p.Seen.GetValueOrDefault("router") < 10_000;

    public static void Deactivate(Peer p) => Deactivate(p, true);

    /// <summary>
    /// Closes the fast link. [rejoinHome] false: don't put this PC back on its home Wi-Fi (the chosen route is set up
    /// again right away, or the radio is off anyway). [quiet]: no "Back on the router" line (a reconnect follows).
    /// </summary>
    public static void Deactivate(Peer p, bool rejoinHome, bool quiet = false)
    {
        if (p.ActiveRoute == Wfd.Key) { p.Closing = true; try { Wfd.Down(p, say: !quiet); } finally { p.Closing = false; } return; }
        if (p.Plat == "windows") { if (p.ActiveRoute != null) PcPc.Down(p); return; }
        lock (Lock)
        {
            var r = p.ActiveRoute;
            if (r == null) return;
            p.Closing = true;
            Dbg.Log("route", $"closing the {p.NameOf(r)} link with {p.Name}{(rejoinHome ? "" : " (a new one follows)")}");
            Node.SendAny(p, Proto.Obj(("t", "route_down")));
            // The phone leaves first, then this PC closes (v0.2.4).
            if (rejoinHome) Thread.Sleep(r == "hotspot" ? 1000 : 500);
            p.ActiveRoute = null; p.Closing = false; Interlocked.Exchange(ref p.HoldUntil, 0); p.RouteIp = null; p.LinkHow = ""; p.LinkFreq = 0;
            if (r == "hotspot") Hotspot.StopAsync().GetAwaiter().GetResult();
            else if (r == "direct" && _ssid != null) { Wlan.Leave(_ssid, rejoinHome && !Hotspot.RadioOff() ? _restore : null, rejoinHome && !Hotspot.RadioOff()); if (rejoinHome) Hotspot.RestoreRadio(); }
            var c = p.Control;
            if (c != null && Proto.RouteOf(c.C.RemoteIp) != "router") c.Close();
            // Reconnect over the router right away, whichever side normally dials.
            Interlocked.Exchange(ref p.LostAt, 0);
            if (!quiet) Say(p, _btHold ? "Direct link closed (idle)" : "Back on the router");
            _btHold = false;
            Node.Publish();
            Node.Bg(() => { Thread.Sleep(800); Node.AwaitControl(p, 20_000); }, "reconnect");
        }
    }
}

/// <summary>
/// Velox's record of the Wi-Fi profiles it made. Written before a profile is created (atomically: temp file +
/// rename), so a crash at any moment can't leave a profile Velox doesn't know about.
/// </summary>
public static class Owned
{
    static readonly object L = new();
    static string FilePath => Path.Combine(Settings.DataDir, "wlan-owned.json");

    static JsonArray Read()
    {
        try { if (File.Exists(FilePath)) return JsonNode.Parse(File.ReadAllText(FilePath)) as JsonArray ?? new(); } catch { }
        return new();
    }

    static void Write(JsonArray a)
    {
        try
        {
            Directory.CreateDirectory(Settings.DataDir);
            var tmp = FilePath + ".tmp";
            File.WriteAllText(tmp, a.ToJsonString());
            File.Move(tmp, FilePath, overwrite: true);
        }
        catch (Exception e) { Dbg.Log("wlan", "record: " + e.Message); }
    }

    public static void Add(string profile, string ssid)
    {
        lock (L)
        {
            var a = Read();
            if (a.OfType<JsonObject>().Any(o => Proto.S(o, "profile") == profile)) return;
            a.Add(Proto.Obj(("profile", profile), ("ssid", ssid), ("at", Proto.NowMs())));
            Write(a);
        }
    }

    public static void Remove(string profile)
    {
        lock (L)
        {
            var a = Read();
            var keep = new JsonArray();
            foreach (var o in a.OfType<JsonObject>()) if (Proto.S(o, "profile") != profile) keep.Add(o.DeepClone());
            if (keep.Count != a.Count) Write(keep);
        }
    }

    public static List<(string profile, string ssid)> All()
    {
        lock (L) return Read().OfType<JsonObject>().Select(o => (Proto.S(o, "profile"), Proto.S(o, "ssid"))).Where(x => x.Item1.Length > 0).ToList();
    }
}


/// <summary>
/// v0.2.1 join pop-up: the phone waits for its user to join a network (no countdown). This PC shows
/// "Waiting for … to join …" with Skip, and its test clock is held meanwhile.
/// </summary>
public static class JoinWait
{
    public static volatile string? PeerId, Ssid;
    /// <summary>The joining phone's last sign that it's still looking for the hotspot.</summary>
    public static long LookedAt;
    public static event Action? Changed;

    static long _from;
    static void Tapped() { if (Race.Running && _from > 0) Interlocked.Add(ref Race.TapMs, Proto.NowMs() - _from); _from = 0; }
    static long _at; static bool _hb; static volatile string _wid = "";
    static readonly ConcurrentDictionary<string, byte> Ended = new();

    /// <summary>[wid]: which wait this is, so a late message can't touch another one.</summary>
    public static void On(Peer p, string ssid, bool on, bool hb = false, string wid = "")
    {
        if (!on) { if (wid.Length > 0) Ended[wid] = 0; if (PeerId == p.Id && (wid.Length == 0 || wid == _wid)) Done(p, "joined, or cancelled there"); return; }
        if (wid.Length > 0 && Ended.ContainsKey(wid)) return;
        Interlocked.Exchange(ref _at, Proto.NowMs()); _hb = hb; _wid = wid;
        if (PeerId == p.Id && Ssid == ssid) return;
        PeerId = p.Id; Ssid = ssid; _from = Proto.NowMs(); Changed?.Invoke();
        Node.Say($"Waiting for {p.Name} to join {ssid}…");
        // Without a sign of life the line goes by itself: 30 s while connected (v0.2.5.5: after a tap it's between networks for 5 to 20 s, and the connection here doesn't know yet), 45 s while the phone changes networks.
        Task.Run(() =>
        {
            while (PeerId == p.Id)
            {
                Budget.Hold(); Thread.Sleep(700);
                long quiet = Proto.NowMs() - Interlocked.Read(ref _at);
                if (_hb && quiet > (p.Control != null ? 30_000 : 45_000)) Done(p, $"no sign of life for {quiet / 1000} s");
            }
        });
    }

    /// <summary>The wait for [p] is over, whatever told this PC so: the link is up, a result came, a new test or transfer starts.</summary>
    public static void Done(Peer p, string why)
    {
        if (PeerId != p.Id) return;
        PeerId = null; Ssid = null; Tapped(); Changed?.Invoke();
        Dbg.Log("join", $"no longer waiting for {p.Name} to join ({why})");
    }

    /// <summary>Skip from this PC: ends the wait on both.</summary>
    public static void Skip()
    {
        var id = PeerId; if (id != null) Tapped(); PeerId = null; Ssid = null; Changed?.Invoke();
        var p = Node.AllPeers().FirstOrDefault(x => x.Id == id);
        if (p != null) { Node.Say("Skipped by you on this PC"); Node.SendAny(p, Proto.Obj(("t", "join_skip"))); }
    }
}
