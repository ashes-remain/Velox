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

    public static void Leave(string ssid, string? restoreProfile) => Leave(ssid, restoreProfile, true);

    public static void Leave(string ssid, string? restoreProfile, bool rejoin)
    {
        var prof = ProfileName(ssid);
        if (DeleteProfile(prof)) Owned.Remove(prof);
        if (!rejoin) return;
        var home = !string.IsNullOrEmpty(restoreProfile) && !IsGroupProfile(restoreProfile) ? restoreProfile : Settings.Get("home_wifi");
        if (string.IsNullOrEmpty(home)) return;
        // Reconnect, check, and try again if Windows didn't go back by itself.
        for (int attempt = 0; attempt < 3; attempt++)
        {
            Reconnect(home);
            var end = Proto.NowMs() + 10_000;
            while (Proto.NowMs() < end)
            {
                if (Current()?.Profile == home) { Node.Say($"Back on {home}"); return; }
                Thread.Sleep(1000);
            }
        }
        Node.Say($"Could not reconnect to {home}; Windows may reconnect by itself.");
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

    public static bool WaitForIp(string prefix, int ms)
    {
        var start = Proto.NowMs();
        var end = start + ms;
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
                        if (a.StartsWith(prefix)) return true;
                        if (ni.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 && a.StartsWith("169.254.")) selfOnly = true;
                    }
            }
            catch { }
            // Windows gave the Wi-Fi a made-up address (169.254.x.x): the group didn't hand one out; stop waiting.
            if (selfOnly && Proto.NowMs() - start > 12_000) { Dbg.Log("direct", "Wi-Fi has only a 169.254 address: no address from the group"); return false; }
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
    /// <summary>The hotspot Velox started is on (not one you turned on yourself).</summary>
    public static bool OursOn { get { try { return _mgr != null && !_reused && _mgr.TetheringOperationalState == TetheringOperationalState.On; } catch { return false; } } }
    /// <summary>Windows' Mobile Hotspot is on (started by anyone).</summary>
    public static bool AnyOn()
    {
        try
        {
            var prof = Windows.Networking.Connectivity.NetworkInformation.GetInternetConnectionProfile();
            if (prof == null) return false;
            return NetworkOperatorTetheringManager.CreateFromConnectionProfile(prof).TetheringOperationalState == TetheringOperationalState.On;
        }
        catch { return false; }
    }

    public record Result(string? Error, string Ssid, string Pass, bool Reused, bool Restarted = false);

    /// <summary>
    /// The band the phone sees on this hotspot when it's already on it (MHz), else 0. Set by the caller before
    /// StartAsync: a hotspot that is on is restarted only if the phone really sees 2.4 GHz.
    /// </summary>
    public static volatile Func<int>? PhoneBand;

    static string FailKey() => "hs5fail_" + (Wlan.Current()?.Profile ?? "cable");
    /// <summary>5 GHz failed here lately (this PC, this router or cable): don't try it again for a week.</summary>
    static bool Failed5Lately() => long.TryParse(Settings.Get(FailKey()), out var at) && Proto.NowMs() - at < 7L * 86400_000;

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
        _orig = null;
        // v0.2.1: a hotspot Velox started earlier (before a Bluetooth reconnect, say) is still Velox's: never "already on".
        if (mgr.TetheringOperationalState == TetheringOperationalState.On && Settings.Get("hs_ours") == "1")
        {
            _reused = false;
            Dbg.Log("hotspot", $"on, and Velox started it ({ssid})");
            return new(null, ssid, pass, false);
        }
        if (mgr.TetheringOperationalState == TetheringOperationalState.On)
        {
            Settings.Set("hs_ours", "");
            // Already on (turned on by hand): it stays on afterwards. 5 GHz comes first: if it isn't set to 5 GHz,
            // restart it on 5 GHz (devices on it drop for a few seconds); if that fails, back to how it was.
            _reused = true;
            if (is5 || !can5) { _origBand = null; Dbg.Log("hotspot", $"already on ({(is5 ? "5 GHz" : "this card can't host 5 GHz")})"); return new(null, ssid, pass, true); }
            // Set to "Any": Windows doesn't say which band it chose. Ask the phone first; restart only for a real
            // 2.4 GHz, and never where 5 GHz failed lately.
            int seen = 0;
            try { seen = bandHint?.Invoke() ?? 0; } catch { }
            if (seen >= 4900) { _origBand = null; Dbg.Log("hotspot", $"already on, and the phone sees 5 GHz ({seen} MHz): left as it is"); return new(null, ssid, pass, true); }
            if (seen == 0) { _origBand = null; Dbg.Log("hotspot", "already on (band set to Any; the phone isn't on it yet): left as it is"); return new(null, ssid, pass, true); }
            if (Failed5Lately()) { _origBand = null; say?.Invoke("Your hotspot is on 2.4 GHz; 5 GHz didn't work on this PC lately, so it stays as it is."); return new(null, ssid, pass, true); }
            _origBand = cur.Band;
            say?.Invoke("Your Mobile Hotspot runs on 2.4 GHz (the phone sees it there): restarting it on 5 GHz (about 3× faster)…");
            try { await mgr.StopTetheringAsync(); } catch { }
            await Task.Delay(1500);
            var r5 = await StartOn(mgr, TetheringWiFiBand.FiveGigahertz, bandApi);
            if (r5.Status == TetheringOperationStatus.Success) { Dbg.Log("hotspot", "restarted on 5 GHz"); return new(null, ssid, pass, true, Restarted: true); }
            Dbg.Log("hotspot", $"5 GHz restart failed: {r5.Status}; back to the band it had");
            Settings.Set(FailKey(), Proto.NowMs().ToString());
            var back = await StartOn(mgr, _origBand ?? TetheringWiFiBand.Auto, bandApi);
            if (back.Status == TetheringOperationStatus.Success) { say?.Invoke("5 GHz didn't start: the hotspot is back as it was (likely 2.4 GHz: slow)."); return new(null, ssid, pass, true); }
            return new(StartError(back), ssid, pass, true);
        }
        _reused = false;
        _origBand = null;
        try { if (bandApi) _origBand = cur.Band; } catch { }
        // v0.2.1: Velox's own hotspot runs as "Velox-" + your hotspot's name, so a phone that saved your hotspot for
        // internet never hops onto Velox's by itself. Your name comes back when Velox turns it off.
        if (!ssid.StartsWith("Velox-") && ssid.Length > 0)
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
        Settings.Set("hs_ours", "1");
        // A PC on a cable often has its Wi-Fi radio off: turn it on first (Windows asks the app, not the user).
        if (await WifiRadioOn(say)) await Task.Delay(1500);
        NetworkOperatorTetheringOperationResult r;
        if (can5 && Failed5Lately()) Dbg.Log("hotspot", "5 GHz failed here lately: starting with the band on Any");
        if (can5 && !Failed5Lately())
        {
            r = await StartOn(mgr, TetheringWiFiBand.FiveGigahertz, bandApi);
            // "Wi-Fi off" also shows for a few seconds after the PC leaves a Wi-Fi Direct group: wait and try again.
            if (r.Status == TetheringOperationStatus.WiFiDeviceOff)
            {
                await WifiRadioOn(say, force: true);
                await Task.Delay(2500);
                r = await mgr.StartTetheringAsync();
            }
            if (r.Status == TetheringOperationStatus.Success) { Dbg.Log("hotspot", "started on 5 GHz"); return new(null, ssid, pass, false); }
            Dbg.Log("hotspot", $"5 GHz: {r.Status} {r.AdditionalErrorMessage}".Trim());
            Settings.Set(FailKey(), Proto.NowMs().ToString());
            say?.Invoke("Windows wouldn't start the hotspot on 5 GHz; starting it with the band on Any (likely 2.4 GHz: slower)…");
            await Task.Delay(1000);
        }
        r = await StartOn(mgr, TetheringWiFiBand.Auto, bandApi);
        if (r.Status == TetheringOperationStatus.WiFiDeviceOff)
        {
            await WifiRadioOn(say, force: true);
            await Task.Delay(2500);
            r = await mgr.StartTetheringAsync();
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
        return await mgr.StartTetheringAsync();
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

    /// <summary>Puts your hotspot's own name back (after Velox ran it as "Velox-…"). Also on the next start after a crash.</summary>
    public static async Task RestoreName(NetworkOperatorTetheringManager? mgr = null)
    {
        var orig = Settings.Get("hs_orig_name");
        if (orig.Length == 0) return;
        try
        {
            if (mgr == null)
            {
                var prof = Windows.Networking.Connectivity.NetworkInformation.GetInternetConnectionProfile();
                if (prof == null) return;
                mgr = NetworkOperatorTetheringManager.CreateFromConnectionProfile(prof);
                if (mgr.TetheringOperationalState == TetheringOperationalState.On) return;   // in use: next time
            }
            var cfg = mgr.GetCurrentAccessPointConfiguration(); cfg.Ssid = orig; await mgr.ConfigureAccessPointAsync(cfg);
            Settings.Set("hs_orig_name", "");
            Dbg.Log("hotspot", $"name put back: {orig}");
        }
        catch (Exception e) { Dbg.Log("hotspot", "name back: " + e.Message); }
    }

    public static async Task StopAsync()
    {
        var mgr = _mgr;
        if (mgr == null) return;
        if (!_reused) try { await mgr.StopTetheringAsync(); } catch { }
        if (!_reused) { Settings.Set("hs_ours", ""); await RestoreName(mgr); }
        // Your band setting comes back (for a hotspot you turned on, it applies the next time it starts).
        if (_origBand is { } b)
            try { var cfg = mgr.GetCurrentAccessPointConfiguration(); cfg.Band = b; await mgr.ConfigureAccessPointAsync(cfg); } catch { }
        _mgr = null; _orig = null; _origBand = null;
    }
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
    public static void RemoteEnded(Peer p) => Dbg.Log("test", $"{p.Name}: its test ended");
    public static bool Running => Volatile.Read(ref _running) == 1;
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

    static void Progress(Peer p, string s)
    {
        Budget.Progress();
        Node.Say(s);
        // The phone shows the same log live; lines it can't get right now (the PC is switching networks) are kept
        // and sent in order when it's back, so both logs end up the same.
        if (!p.PendingLines.IsEmpty || !Node.Send(p, Proto.Obj(("t", "race_progress"), ("text", s)))) p.PendingLines.Enqueue(s);
    }

    static JsonObject Entry(string route, bool ok, double up = 0, double down = 0, double rtt = -1, string note = "", int streams = 0, string state = "") =>
        Proto.Obj(("route", route), ("ok", ok), ("up", up), ("down", down), ("rtt", rtt), ("note", note), ("streams", streams), ("state", state.Length > 0 ? state : Outcome.Of(ok, note)));

    /// <summary>What a finished measurement says: the numbers, or why there are none (nothing got through, or impossible).</summary>
    static JsonObject Measured(string route, double up, double down, double rtt, string note, int streams) =>
        up > 0 || down > 0 ? Entry(route, true, up, down, rtt, note, streams)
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
        ThrownOut = "";
        if (IsOwnAddress(ip)) { Progress(p, $"{Label(route)}: skipped ({ip} is this PC itself, not {p.Name})"); return (0, 0, 8); }
        Dbg.Log("test", $"{Label(route)}: measured on {ip}");
        var r = MeasureRaw(p, route, ip, deep);
        var link = Wlan.Current()?.RxMbps ?? 0;
        var top = Math.Max(r.up, r.down);
        bool cable = Lan.HasCable();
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
        if (ip.StartsWith("127.") || ip == "::1") return true;
        try
        {
            return System.Net.NetworkInformation.NetworkInterface.GetAllNetworkInterfaces()
                .SelectMany(n => n.GetIPProperties().UnicastAddresses).Any(a => a.Address.ToString() == ip);
        }
        catch { return false; }
    }

    static (double up, double down, int streams) MeasureRaw(Peer p, string route, string ip, bool deep)
    {
        // Measured the way transfers run: 8 streams (more if a test proved more), a few seconds each way, so the
        // result is the steady speed, not a 2-second sprint. A link that gives nothing is dead and skipped.
        int saved = Settings.GetInt($"bs2_{p.Id}_{route}", 0);
        // Always 8 streams in a quick test (old "best" counts were often noise). A few seconds each way, so the
        // result is the steady speed. A link that gives nothing is dead and skipped.
        int first = 8;
        int secs0 = _sprint ? 2 : route == "router" ? 3 : 4;
        // Warm-up, not counted: a new link starts slow (Wi-Fi rate, Windows settling in, TCP ramp-up).
        if (route != "router" && Speed.Upload(ip, 1, first) <= 0 && Budget.Active)
        {
            // A link joined a moment ago often needs a few seconds before data flows: settle, then knock once more.
            Progress(p, $"{Label(route)}: settling in…");
            Budget.Sleep(3000);
            if (Speed.Upload(ip, 1, first) <= 0 && Budget.Active)
            { Progress(p, $"{Label(route)}: no data gets through; skipping"); return (0, 0, first); }
        }
        Progress(p, $"{Label(route)}: measuring upload, then download (about {secs0 * 2 + 2} s)…");
        double u0 = Speed.Upload(ip, secs0, first);
        if (u0 <= 0 && Budget.Active) { Progress(p, $"{Label(route)}: no data gets through; skipping"); return (0, 0, first); }
        double d0 = Speed.Download(ip, secs0, first);
        double bu = u0, bd = d0; int bs = first;
        // A quick test: this one round is the result (8 streams unless a deep test proved 16 on a strong link).
        if (!deep)
        {
            Progress(p, $"{Label(route)} · {first} streams: up {Fmt.MB(u0)} / down {Fmt.MB(d0)}");
            return (bu, bd, saved == 16 && Allow16(p) ? 16 : first);
        }
        // Deep test: the first round only warms the link up (Wi-Fi rate, TCP ramp-up), so it isn't counted.
        Progress(p, $"{Label(route)} · warming up: up {Fmt.MB(u0)} / down {Fmt.MB(d0)}");
        // A slow link (under ~15 MB/s) gains nothing from more streams: one light round, never over the time limit.
        if (Math.Max(u0, d0) < 120) { Progress(p, $"{Label(route)}: a slow link, so one round is enough"); return (bu, bd, first); }
        // 16 streams only where both devices have a strong link (Wi-Fi 6 or newer, 5/6 GHz, ~80 MB/s link; a wired
        // PC counts as strong); the weaker device decides. Otherwise 8, measured twice. Order 8 → 16 → 16 → 8 so a
        // slide over time hits both alike; 16 is kept only if it wins by more than 5%.
        bool try16 = Allow16(p);
        if (!try16) Progress(p, $"{Label(route)}: 8 streams (16 is only tried when both devices have a strong Wi-Fi 6 link)");
        var r8 = new List<(double u, double d)>(); var r16 = new List<(double u, double d)>();
        foreach (var n in try16 ? new[] { 8, 16, 16, 8 } : new[] { 8, 8 })
        {
            if (Budget.Left() < 7000) break;
            double u = Speed.Upload(ip, 3, n), d = Speed.Download(ip, 3, n);
            Progress(p, $"{Label(route)} · {n} streams: up {Fmt.MB(u)} / down {Fmt.MB(d)}");
            (n == 8 ? r8 : r16).Add((u, d));
        }
        if (r8.Count == 0) return (bu, bd, first);
        double u8 = r8.Average(x => x.u), d8 = r8.Average(x => x.d);
        bu = u8; bd = d8; bs = 8;
        if (r16.Count > 0)
        {
            double u16 = r16.Average(x => x.u), d16 = r16.Average(x => x.d);
            Progress(p, $"{Label(route)} · on average: 8 streams {Fmt.MB(Math.Min(u8, d8))}, 16 streams {Fmt.MB(Math.Min(u16, d16))}");
            if (Math.Min(u16, d16) > Math.Min(u8, d8) * 1.05) { bu = u16; bd = d16; bs = 16; }
        }
        return (bu, bd, bs);
    }

    /// <summary>The Stop button (here or on the phone): ends the race now and undoes what it set up.</summary>
    public static void Stop(Peer? p)
    {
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
    /// v0.2.0 deep test (every test someone starts): aims to finish, waits while progress shows, gives up after ~20 s
    /// with nothing happening. Typically 3–4 minutes; a hidden 6-minute safety net.
    /// </summary>
    public const int DeepMs = 360_000, IdleMs = 20_000;

    public static void Run(Peer p) => Run(p, null, false);

    /// <summary>Auto's own test before a big job: the quick test with short runs (2 s each way per route).</summary>
    public static void Sprint(Peer p)
    {
        _sprint = true;
        try { Run(p, null, false); } finally { _sprint = false; }
    }
    static volatile bool _sprint;

    public static void Run(Peer p, List<string>? only, bool deep)
    {
        if (Interlocked.Exchange(ref _running, 1) == 1) { Progress(p, "A test is already running."); return; }
        // A numbered divider before every test, so logs show where each one starts (both devices get it).
        int testNo = Settings.GetInt("test_no", 0) + 1; Settings.SetInt("test_no", testNo);
        LabelPeer = p; TestPeer = p;
        var what = only == null || only.Count == 0 || All.All(only.Contains) ? "All routes" : string.Join(" + ", only.Select(r => r == "current" ? "Current link" : Label(r))) + " only";
        Progress(p, $"{Logs.Divider} Test {testNo} · {DateTime.Now:HH:mm} · {what} {Logs.Divider}");
        if (only != null && only.Contains("current")) { try { Current(p); } finally { Interlocked.Exchange(ref _running, 0); } return; }
        var want = (only == null || only.Count == 0 ? All : only.Where(All.Contains).ToArray()).ToHashSet();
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
            if (p.ManualRoute != null && p.ActiveRoute != null)
            {
                Progress(p, $"A route is set by hand ({Label(p.ActiveRoute)}). Test it with \"Current link\", or set the route to Auto first.");
                return;
            }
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
            if (p.ActiveRoute != null)
            {
                Progress(p, p.ManualRoute != null
                    ? $"A route is set by hand ({Label(p.ActiveRoute)}). Test it with \"Current link\", or set the route to Auto first."
                    : $"A transfer is on {Label(p.ActiveRoute)} right now; test again when it ends (or use \"Current link\").");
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
                    double rtt = Speed.TcpRttMs(ip);
                    var (up, down, n) = Measure(p, "router", ip, deep);
                    var rr = Measured("router", up, down, rtt, Wlan.Current()?.Profile ?? "", n);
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
            // Wi-Fi Direct before the hotspot: it's usually the winner, and the hotspot's leftovers (Windows' sharing,
            // its virtual adapter) can't jam it. The hotspot goes last and may use the rest of the time.
            if (want.Contains("direct"))
            {
                Progress(p, $"Route {++k}/{total}: Wi-Fi Direct…{(Lan.All().Any(a => a.Wired) ? "" : " (the PC goes offline for a moment)")}");
                var de = Leg("direct", deep, () => Direct(p, deep));
                routes.Add(de);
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
                routes.Add(Leg("hotspot", deep, () => HotspotRoute(p, deep)));
                Node.AwaitControl(p, 10_000);
            }
        }
        catch (OutOfTimeException e) { Progress(p, e.Message switch { "stopped" => "Stopped.", "stalled" => "Nothing happened for 20 s: the test ended", _ => deep ? "The test reached its 6-minute safety limit" : "Time limit reached (90 s)" }); }
        catch (Exception e) { Progress(p, "Test error: " + e.Message); }
        finally
        {
            if (own) Budget.Finish();
            LastPeer = p;
            string winner = "";
            double best = 0;
            var streams = new JsonObject();
            foreach (var r in routes)
            {
                var o = r!.AsObject();
                RouteSwitch.SaveRace(p, o);
                if (!Proto.B(o, "ok")) continue;
                if (Proto.S(o, "route") == "router") RouterLimit.Note(p, FastMetric.Score(Proto.D(o, "up"), Proto.D(o, "down")));
                // The winner: the best of each route's best, by the fastest-route setting (Most stable by default).
                double score = FastMetric.Score(Proto.D(o, "up"), Proto.D(o, "down"));
                if (score > best) { best = score; winner = Proto.S(o, "route"); }
                if (Proto.I(o, "streams") > 0)
                {
                    streams[Proto.S(o, "route")] = Proto.I(o, "streams");
                    Settings.SetInt($"bs2_{p.Id}_{Proto.S(o, "route")}", Proto.I(o, "streams"));
                }
            }
            // "a" measured and sent "up" to "b" (the same text on both devices: one shared result).
            var result = Proto.Obj(("t", "race_result"), ("routes", routes), ("winner", winner), ("streams", streams),
                ("secs", (Proto.NowMs() - started) / 1000), ("a", Node.MyName), ("b", p.Name));
            if (_btMode && routes.Count > 0)
            {
                // Reconnect on the best link (your rule: hotspot if within 15%), then report.
                _btMode = false;
                var bt = Node.AllPeers().FirstOrDefault(x => x.Bt != null && p.Bt != null && x.Bt.Prefix == p.Bt.Prefix && !x.Id.StartsWith("bt-")) ?? p;
                foreach (var r in routes) RouteSwitch.SaveRace(bt, r!.AsObject());
                Node.Say("Reconnecting on the best link…");
                Beacon.ConnectSmart(bt);
                p = Node.AllPeers().FirstOrDefault(x => x.Control != null && x.Bt?.Prefix == bt.Bt?.Prefix) ?? bt;
            }
            _btMode = false;
            if (routes.Count > 0)
            {
                // One route alone has nothing to beat: compare it with what the other routes measured before.
                var verdict = routes.Count == 1 ? OneRouteVerdict(p, winner, best) : Verdict(p, winner, best);
                if (verdict.Length > 0) { result["verdict"] = verdict; Progress(p, verdict); Settings.Set("verdict_" + p.Id, verdict); }
                // The phone may still be coming back from the PC hotspot: if it can't get the result now, it gets it
                // as soon as it's back (it hung ~1 min on "No result in time" before).
                var copy = (JsonObject)result.DeepClone();
                var pp = p;
                if (!Node.Send(p, (JsonObject)copy.DeepClone()))
                    Node.Bg(() => { if (Node.AwaitControl(pp, 30_000)) Node.Send(pp, copy); else Node.SendAny(pp, copy); Dbg.Log("test", "result sent again after reconnecting"); }, "result-again");
                var keep = (JsonObject)result.DeepClone(); keep["at"] = Proto.NowMs();
                Settings.Set("lastrace_" + p.Id, keep.ToJsonString());
                var saved = (JsonObject)result.DeepClone();
                saved["kind"] = "race"; saved["peer"] = p.Name; saved["at"] = Proto.NowMs();
                Speed.Save(saved);
                Finished?.Invoke(result);
                Node.Send(p, RouteSwitch.TableMsg(p));
                p.Add(new InfoItem(winner == "" ? "Speed test finished: no working route" :
                    routes.Count == 1 ? $"Speed test: {Label(winner)} {Fmt.N(best / 8)} MB/s" : $"Route race: {Label(winner)} was fastest"));
                // v0.2.1: only the winner stays open. A hotspot Velox opened that didn't win is closed, so the phone
                // goes back to its router (and can't hop onto it later).
                if (winner != "hotspot" && Hotspot.OursOn && p.ManualRoute != "hotspot")
                {
                    Node.Say("Closing this PC's hotspot (it didn't win): back to the router");
                    if (p.ActiveRoute == "hotspot") RouteSwitch.Deactivate(p);
                    try { Hotspot.StopAsync().Wait(6000); } catch { }
                }
            }
            Node.SendAny(p, Proto.Obj(("t", "test_end")));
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
            return $"Best: {Label(winner)} at {Fmt.N(best / 8)} MB/s ({FastMetric.Label(FastMetric.Mode).ToLowerInvariant()})" + (lim.Length > 0 && winner != "router" ? " · " + lim : "");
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
    /// the phone drops its leftovers (side connections, unused groups). Then it waits (up to 10 s) for the normal
    /// router connection, so a short gap never sends the test into Bluetooth mode.
    /// </summary>
    static void CleanSlate(Peer p, bool direct)
    {
        var closed = new List<string>();
        try
        {
            if (p.ActiveRoute != null && p.ManualRoute == null) { closed.Add(Label(p.ActiveRoute) + " link"); RouteSwitch.Deactivate(p); }
            if (Hotspot.OursOn) { Hotspot.StopAsync().Wait(6000); closed.Add("PC hotspot"); }
            else if (direct && Hotspot.AnyOn())
                Progress(p, "Your Windows Mobile Hotspot is on: it shares this PC's one Wi-Fi radio and slows Wi-Fi Direct. Turn it off for full speed.");
            if (p.Control != null)
            {
                var t = Node.Expect("clean:" + p.Id);
                if (Node.Send(p, Proto.Obj(("t", "clean_slate"))))
                {
                    var r = Node.Await("clean:" + p.Id, t, 6000);
                    if (r?["closed"] is JsonArray a) foreach (var x in a) if (x != null) closed.Add($"{p.Name}: {x.GetValue<string>()}");
                }
                else Node.Pending.TryRemove("clean:" + p.Id, out _);
            }
        }
        catch (Exception e) { Dbg.Log("test", "clean: " + e.Message); }
        if (closed.Count > 0) Progress(p, "Closed leftovers first: " + string.Join(", ", closed));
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
        var (up, down, n) = Measure(p, r, ip, false);
        Progress(p, $"{Label(r)}: up {Fmt.MB(up)} / down {Fmt.MB(down)} (best with {n} streams)");
        bool ok = up > 0 || down > 0;
        if (ok && n > 0) Settings.SetInt($"bs2_{p.Id}_{r}", n);
        var routes = new JsonArray(Entry(r, ok, up, down, rtt, "current link", n));
        var result = Proto.Obj(("t", "race_result"), ("routes", routes), ("winner", ok ? r : ""), ("streams", Proto.Obj((r, n))),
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
        "direct" => "Wi-Fi Direct", "hotspot" => "Hotspot", _ => r
    };
    public static string LabelFor(Peer p, string r) => r != "router" ? Label(r) : p.ViaItsHotspot ? $"Router ({p.Name}'s hotspot)" : "Router";

    static JsonObject Direct(Peer p, bool deep)
    {
        if (!Wlan.HasWifi()) return Entry("direct", false, note: "this PC has no Wi-Fi adapter");
        JsonObject? r = null;
        for (int attempt = 0; attempt < 2 && (r == null || Proto.S(r, "t") != "p2p_ready"); attempt++)
        {
            if (Budget.Over) break;
            if (attempt > 0) { Progress(p, "No group yet; asking the phone once more…"); Budget.Sleep(1500); }
            if (!Node.AwaitControl(p, 20_000)) return Entry("direct", false, note: "phone not connected");
            var t = Node.Expect("p2p:" + p.Id);
            if (!Node.Send(p, Proto.Obj(("t", "p2p_create")))) continue;
            r = Node.Await("p2p:" + p.Id, t, 15_000);
        }
        Budget.Check();
        if (r == null) return Entry("direct", false, note: "the phone did not create a Wi-Fi Direct group in time");
        if (Proto.S(r, "t") == "p2p_failed") return Entry("direct", false, note: Proto.S(r, "reason"));
        string ssid = Proto.S(r, "ssid"), pass = Proto.S(r, "pass"), gip = Proto.S(r, "ip", "192.168.49.1");
        int freq = Proto.I(r, "freq");
        var restore = Wlan.Home();
        Progress(p, $"Joining {ssid}{(freq > 0 ? $" ({freq} MHz)" : "")}…");
        Budget.OnStop(() => { Node.OneShot(gip, Proto.Obj(("t", "p2p_end"))); Wlan.Leave(ssid, restore); });
        try
        {
            if (!Budget.RunWithin(() => Wlan.Join(ssid, pass), 15_000)) return Entry("direct", false, note: Budget.Over ? "not in time" : "Windows could not join the group");
            Proto.Learn(gip, "direct");
            // Windows can take 20 s or more to get an address on the group (seen in the logs): wait up to 30 s.
            var t0 = Proto.NowMs();
            bool gotIp = false;
            for (int w = 0; w < 30_000 && !Budget.Stopped && !gotIp; w += 5000) { Budget.Progress(); gotIp = Wlan.WaitForIp(Proto.Net(gip), Math.Min(5000, Budget.Cap(5000))); }
            if (!gotIp) { Dbg.Log("direct", $"no address on {Proto.Net(gip)}x after {(Proto.NowMs() - t0) / 1000} s; adapters: {Wlan.Addresses()}"); return Entry("direct", false, note: Budget.Over ? "not in time (no address yet)" : "no address on the direct link"); }
            Dbg.Log("direct", $"address after {(Proto.NowMs() - t0) / 1000.0:0.0} s; adapters: {Wlan.Addresses()}");
            Budget.Sleep(800);
            double rtt = Speed.TcpRttMs(gip);
            var (up, down, n) = Measure(p, "direct", gip, deep);
            var res = Measured("direct", up, down, rtt, Band(freq), n);
            if (Proto.B(res, "ok")) SayResult(p, res);
            return res;
        }
        finally
        {
            Node.OneShot(gip, Proto.Obj(("t", "p2p_end")));
            Wlan.Leave(ssid, restore);
            Thread.Sleep(1500);
            // v0.2.1: the group's own address fails when this PC never joined: tell the phone over the normal connection too.
            Node.SendAny(p, Proto.Obj(("t", "p2p_end")));
        }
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
            Budget.Sleep(800);
            if (!Node.AwaitControl(p, 10_000)) return Entry("hotspot", false, note: "phone not connected");
            JsonObject? r = null;
            for (int attempt = 0; attempt < 2; attempt++)
            {
                var t = Node.Expect("hot:" + p.Id);
                // The phone gets the time that's left, minus a little to report back.
                Node.Send(p, Proto.Obj(("t", "hotspot_join"), ("ssid", ssid), ("pass", pass), ("ip", "192.168.137.1"), ("deep", deep),
                    ("ms", Math.Max(5000, Budget.Cap(80_000) - 3000))));
                Progress(p, $"Phone is joining {ssid}…");
                // The phone reports its steps as it goes; keep waiting while it's still connected or talking (2.5 min at most).
                long until = Proto.NowMs() + 150_000, t1 = Proto.NowMs();
                while (!t.Task.IsCompleted && Proto.NowMs() < until && !Budget.Stopped)
                {
                    // The phone's join pop-up is open: no limit at all (only Skip or Stop end it).
                    if (JoinWait.PeerId == p.Id) until = Proto.NowMs() + 150_000;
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
            Progress(p, $"Hotspot: up {Fmt.MB(Proto.D(r, "up"))} / down {Fmt.MB(Proto.D(r, "down"))}");
            var notes = new List<string>();
            if (Band(Proto.I(r, "freq")) is { Length: > 0 } band) notes.Add(band);
            // This PC keeps the router and serves the hotspot on one radio: different channels make it hop.
            if (ChannelVerdict(Wlan.Current()?.Channel ?? 0, Proto.I(r, "freq")) is { Length: > 0 } cv) { notes.Add(cv); Progress(p, "Hotspot: " + cv); }
            // The phone keeps its router link too: on another channel, its one radio hops between the two.
            int pf = PhoneFreq(p), hf = Proto.I(r, "freq");
            if (pf > 0 && hf > 0 && Chan(pf) != Chan(hf))
            {
                var ph = $"{p.Name} hops between the router (channel {Chan(pf)}) and the hotspot (channel {Chan(hf)})";
                notes.Add(ph); Progress(p, "Hotspot: " + ph + "; long transfers can be slower than this test");
            }
            if (Proto.B(r, "keptWifi")) notes.Add("phone kept its Wi-Fi internet");
            return Entry("hotspot", true, Proto.D(r, "up"), Proto.D(r, "down"), Proto.D(r, "rtt", -1), string.Join(" · ", notes), Proto.I(r, "streams"));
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

    static void Say(Peer p, string s) { p.Add(new InfoItem(s)); Node.Say(s); }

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
        if (!ok && !Outcome.Counts(Outcome.StateOf(o))) { Dbg.Log("route", $"{Race.Label(route)} with {p.Name}: {Outcome.StateOf(o)}, so nothing is learned from it"); return; }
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
    public static void Forget(Peer p) => Settings.RemoveWhere(k => k.Contains(p.Id) && new[] { "rs_", "rt_", "bs2_", "bs_", "tbl_" }.Any(k.StartsWith));

    /// <summary>Every finished transfer is also a measurement of the route it used.</summary>
    public static void Record(Peer p, string route, long bytes, long ms)
    {
        // Only big transfers count (short ones never reach full speed), averaged with what's saved.
        if (bytes < (1L << 30) || ms <= 0) return;
        double mbps = bytes * 8.0 / ms / 1000.0;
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

    record Cand(string Route, double Score, bool Trial);

    /// <summary>The router's speed now: saved if under an hour old, otherwise a 2 s check.</summary>
    static double RouterNow(Peer p, bool sending)
    {
        var r = Load(RouterKey(p));
        if (r.Count > 0 && Proto.NowMs() - Proto.L(r, "at") < RouterFreshMs)
        {
            var (du, dd) = Dirs(p, "router");
            var d = sending ? du : dd;
            return d > 0 ? d : Proto.D(r, "score");
        }
        var ip = p.Ip;
        if (ip == null || Proto.RouteOf(ip) != "router") return 0;
        double v = sending ? Speed.Upload(ip, 2, 4) : Speed.Download(ip, 2, 4);
        if (v > 0) SaveRouter(p, v);
        return v;
    }

    static List<Cand> Candidates(Peer p, bool? sending = null)
    {
        var all = Load("rs_" + p.Id);
        var list = new List<Cand>();
        foreach (var route in new[] { "hotspot", "direct" })
        {
            if (all[route] is not JsonObject o || !Proto.B(o, "everOk")) continue;
            if (route == "direct" && !Wlan.HasWifi()) continue;
            // Auto never turns your Wi-Fi back on: with it switched off, only the router is left.
            if (Hotspot.RadioOff()) continue;
            // The hotspot has to earn its place: only if its last attempt with this device worked (a test or a
            // switch). One failed switch benches it until a test succeeds again (some phones can't find it).
            if (route == "hotspot" && !Proto.B(o, "ok")) { Dbg.Log("route", $"hotspot benched for {p.Name} (its last attempt failed)"); continue; }
            bool fresh = Proto.NowMs() - Proto.L(o, "at") < DirectFreshMs;
            bool good = Proto.B(o, "ok") && Proto.D(o, "score") >= SlowMbps && fresh;
            double score = good ? Proto.D(o, "score") : Math.Max(Proto.D(o, "lastOk"), Proto.D(o, "score"));
            // By direction (v0.1.22+ records): this PC sending uses PC → phone, receiving uses phone → PC, each the
            // average of the last 3 results, so one unlucky run can't flip the choice.
            if (good)
            {
                // "Fastest" as set in Speed tests: Highest speed = this transfer's direction; Most stable = the
                // slower direction; Average = the mean. Each from the average of the last 3 results.
                var (du, dd) = Dirs(p, route);
                if (du > 0 && dd > 0)
                    score = FastMetric.Mode == "max" ? (sending == false ? dd : du) : FastMetric.Score(du, dd);
            }
            if (score <= 0) continue;
            list.Add(new Cand(route, score, !good));
        }
        return list;
    }

    /// <summary>Which routes to try, in order (empty = stay on the router).</summary>
    static List<Cand> Decide(Peer p, long bytes, bool sending, out string why)
    {
        why = "";
        var cands = Candidates(p, sending);
        if (cands.Count == 0)
        {
            // No record for this pair yet: big jobs try Wi-Fi Direct (the transfer itself becomes the measurement).
            var rec = Load("rs_" + p.Id)["direct"] as JsonObject;
            bool failedLately = rec != null && !Proto.B(rec, "ok") && Proto.NowMs() - Proto.L(rec, "at") < 86_400_000L;
            if (bytes >= (200L << 20) && Wlan.HasWifi() && !Hotspot.RadioOff() && !failedLately)
            { why = "no record for this phone yet: trying Wi-Fi Direct"; return new() { new Cand("direct", 0, true) }; }
            why = "no hotspot or Wi-Fi Direct result yet for this phone";
            return new();
        }
        double router = RouterNow(p, sending);
        double Secs(double mbps) => mbps <= 0 ? double.MaxValue : bytes * 8.0 / (mbps * 1_000_000);
        double routerSecs = Secs(router);
        var timed = cands.Select(c => (c, t: Secs(c.Score) + SwitchCost[c.Route])).OrderBy(x => x.t).ToList();
        var best = timed[0];
        // The fastest measured route wins (no "prefer the hotspot" rule any more). Close results (within 10%) go
        // to Wi-Fi Direct: on the router's channel, and Windows joins it at once.
        if (best.c.Route == "hotspot")
        {
            var dir = timed.FirstOrDefault(x => x.c.Route == "direct");
            if (dir.c != null && best.c.Score <= dir.c.Score * 1.10) best = dir;
        }
        if (best.t + 5 >= routerSecs)
        {
            why = $"not worth switching for {Fmt.Size(bytes)} (router ~{Fmt.N(router / 8)} MB/s)";
            return new();
        }
        var order = new List<Cand> { best.c };
        // Fall back to the other route only if it also saves time.
        foreach (var x in timed) if (x.c != best.c && x.t + 5 < routerSecs) order.Add(x.c);
        why = $"router ~{Fmt.N(router / 8)} MB/s now";
        return order;
    }

    /// <summary>Before this PC sends a job (after duplicates are known). True if a faster route is now active.</summary>
    public static bool Prepare(Peer p, long bytes, bool sending)
    {
        // Another PC: the PC ↔ PC hotspot route (v0.2.0); phones keep everything below.
        if (p.Plat == "windows") return sending && PcPc.Prepare(p, bytes);
        if (p.ManualRoute != null && p.Plat == "android")
        {
            // The golden rule: the route you picked is set up before every transfer, through any connection.
            bool build = true;
            for (int asks = 0; ; asks++)
            {
                if (build && RouteAsk.BuildLive(p, sending)) return p.ActiveRoute != null;
                // Skipped while this PC's Wi-Fi was off: the route became Router (chosen).
                if (p.ManualRoute == "router") return false;
                if (asks >= 8) throw new OperationCanceledException("the route you picked couldn't be set up");
                var choice = RouteAsk.AskHere(p, p.ManualRoute ?? "router", bytes);
                switch (RouteAsk.Apply(p, choice, sending))
                {
                    case "up": return true;
                    case "router": return false;
                    case "retry": build = true; break;
                    default: build = false; break;      // that choice failed too: ask again
                }
            }
        }
        if (p.ManualRoute != null) { Busy(p); return p.ActiveRoute != null; }
        if (!Enabled || p.Plat != "android" || bytes < (64L << 20)) return false;
        if (p.ActiveRoute != null) { Busy(p); return true; }
        // On the phone's own hotspot already: a direct link that keeps the PC online. Nothing to switch to.
        if (p.ViaItsHotspot) { Dbg.Log("route", $"on {p.Name}'s own hotspot: staying"); return false; }
        // No test before a transfer any more (v0.1.22): it could leave the job stuck at "Queued". The transfer itself
        // is the measurement; a slow one offers a speed test in its card.
        List<Cand> order;
        lock (Lock)
        {
            if (p.ActiveRoute != null) return true;
            order = Decide(p, bytes, sending, out var why);
            if (order.Count == 0) { if (bytes >= (500L << 20) && why.Length > 0) Node.Say("Staying on the router: " + why); return false; }
        }
        // Each route with a countdown card; Skip goes to the next one (then the router).
        foreach (var c in order)
        {
            bool up = RouteAsk.Live(p, c.Route, () => { lock (Lock) { if (p.ActiveRoute != null) return p.ActiveRoute == c.Route; return Activate(p, c, sending); } },
                auto: true, onPhone: !sending);
            if (up) return true;
        }
        return false;
    }

    /// <summary>
    /// Sets up the route picked by hand, through any connection there is (router, hotspot, Wi-Fi Direct; Bluetooth
    /// only when there's none). True if it's up ("router": true if the router reaches the phone).
    /// </summary>
    public static bool BuildManual(Peer p, bool sending)
    {
        var r = p.ManualRoute;
        if (r == null) return false;
        if (r == "router")
        {
            if (p.ActiveRoute != null) lock (Lock) Deactivate(p);
            return HasRouter(p);
        }
        if (r == "direct" && !Wlan.HasWifi()) return false;
        if (p.ActiveRoute == r) { Busy(p); return true; }
        lock (Lock)
        {
            if (p.ActiveRoute == r) return true;
            if (p.ActiveRoute != null) Deactivate(p, rejoinHome: false, quiet: true);
            // Right after a drop the connection over the cable/router is often a few seconds from coming back: the
            // faster, steadier road. Give it up to 3 s before setting things up over Bluetooth.
            if (p.Control == null && (HasRouter(p) || Lan.All().Any(a => a.Wired)))
            {
                Step = "waiting for the connection to the phone";
                Node.AwaitControl(p, Budget.Cap(3000));
            }
            if (p.Control != null)
            {
                double score = Summary(p).FirstOrDefault(x => x.route == r).mbps;
                return Activate(p, new Cand(r, score, false), sending);
            }
            if (p.BtNearby) return r == "hotspot" ? Beacon.LinkHotspot(p) : Beacon.ConnectToPhone(p);
            return false;
        }
    }

    public static bool HasRouterNow(Peer p) => HasRouter(p);

    /// <summary>Wi-Fi is back on: a chosen route that's waiting for it (after a Skip with no cable) carries on.</summary>
    public static void OnRadioOn()
    {
        foreach (var p in Node.AllPeers())
            if (p.ManualRoute is "direct" or "hotspot" && p.ActiveRoute == null && p.Control != null && WaitingForWifi.TryRemove(p.Id, out _))
                Node.Bg(() => { if (!RouteAsk.BuildLive(p, true)) Say(p, $"{Race.Label(p.ManualRoute ?? "direct")} didn't come up; the next transfer asks you."); }, "radio-on");
    }
    /// <summary>Devices whose chosen route waits for this PC's Wi-Fi to come back on (you skipped, no cable).</summary>
    public static readonly ConcurrentDictionary<string, byte> WaitingForWifi = new();

    /// <summary>The phone is showing the Wi-Fi pop-up for a switch to this PC right now.</summary>
    public static bool PhoneAsking(Peer p) => UserWait.TryGetValue(p.Id, out var w) && Proto.NowMs() - w.since < 180_000;

    /// <summary>Moves to [route] now (a running transfer's switch the user agreed to). True if it's up.</summary>
    public static bool SwitchNow(Peer p, string route, bool sending)
    {
        RouteAsk.StopSetup(p);           // your choice wins over a setup still running (a reconnect, say)
        if (p.ActiveRoute == route) return true;
        lock (Lock)
        {
            if (p.ActiveRoute != null) Deactivate(p);
            double score = Summary(p).FirstOrDefault(x => x.route == route).mbps;
            return Activate(p, new Cand(route, score, false), sending);
        }
    }

    /// <summary>The phone is about to send a job and asks whether to switch ([force]: the user agreed to this route).</summary>
    public static void OnWant(Peer p, long bytes, string force = "")
    {
        JsonObject Reply() => p.ActiveRoute != null ? Proto.Obj(("t", "route_active"), ("route", p.ActiveRoute)) : Proto.Obj(("t", "route_none"));
        if (force.Length > 0)
        {
            // The phone's answer to a route_ask (or a mid-transfer switch it agreed to).
            string r;
            try { r = RouteAsk.Apply(p, force, sending: false); }
            catch (OperationCanceledException) { Node.Send(p, Proto.Obj(("t", "route_abort"))); return; }
            if (r == "retry") { OnWant(p, bytes); return; }                     // the picked route again
            if (r == "failed" && p.ManualRoute != null) { AskPhone(p, p.ManualRoute, bytes); return; }
            Node.Send(p, Reply());
            return;
        }
        if (p.ManualRoute != null)
        {
            if (BuildPhoneLive(p)) { Node.Send(p, Reply()); return; }
            AskPhone(p, p.ManualRoute ?? "router", bytes);
            return;
        }
        if (p.ActiveRoute != null) { Busy(p); Node.Send(p, Proto.Obj(("t", "route_active"), ("route", p.ActiveRoute))); return; }
        bool ok = Prepare(p, bytes, sending: false);
        if (!ok) Node.Send(p, Proto.Obj(("t", "route_none")));
    }

    /// <summary>"Choose another route" tapped on the phone while its picked route is being set up.</summary>
    static readonly ConcurrentDictionary<string, bool> PhoneSkip = new();
    public static void OnSkip(Peer p) => PhoneSkip[p.Id] = true;

    /// <summary>The phone's send: the picked route is set up while the phone shows the countdown card.</summary>
    static bool BuildPhoneLive(Peer p)
    {
        var route = p.ManualRoute;
        if (route == null || route == "router" || p.ActiveRoute == route) return BuildManual(p, sending: false);
        return RouteAsk.Live(p, route, () => BuildManual(p, sending: false), auto: false, onPhone: true);
    }

    /// <summary>"Skip" tapped on the phone's countdown card.</summary>
    public static bool TakeSkip(Peer p) => PhoneSkip.TryRemove(p.Id, out _);

    /// <summary>The phone is sending and its picked route can't be set up: it shows the question and answers.</summary>
    static void AskPhone(Peer p, string failed, long bytes)
    {
        var (text, opts) = RouteAsk.Build(p, failed, bytes);
        Dbg.Log("route", $"manual {failed} couldn't be set up for {p.Name}'s send; asking on the phone");
        Node.Send(p, RouteAsk.ToJson(failed, text, opts));
    }

    public static void Busy(Peer p) { Interlocked.Exchange(ref _lastBusy, Proto.NowMs()); Touch(p); }

    // ---------------- keeping the fast link open (v0.1.22) ----------------
    // If nobody lost internet because of the link, it stays open while Velox runs. If someone did (a Wi-Fi-only PC on
    // Wi-Fi Direct, or a phone with no data on the PC hotspot), it closes 5 minutes after the last transfer or chat
    // message, with a heads-up card for the last minute ("Keep open" holds it until the next transfer or message).
    const long IdleCloseMs = 5 * 60_000, WarnMs = 60_000;
    static readonly ConcurrentDictionary<string, long> LastUse = new();
    static readonly ConcurrentDictionary<string, byte> KeptOpen = new();
    static readonly ConcurrentDictionary<string, (bool ok, long at)> PhoneInet = new();
    static readonly ConcurrentDictionary<string, long> InetAsked = new();

    /// <summary>
    /// May a slow transfer offer "Run a speed test"? Only in Auto, with a phone, no test running, and no fresh test
    /// that already found the current route to be the best.
    /// </summary>
    public static bool SlowOfferAllowed(TransferItem t)
    {
        var p = Node.AllPeers().FirstOrDefault(x => x.Id == t.PeerId);
        if (p == null || p.ManualRoute != null || p.Plat != "android" || Race.Running) return false;
        if (BestOf(p) is { } b && b.route == (p.ActiveRoute ?? "router")) return false;
        return true;
    }

    /// <summary>A transfer or a chat message with [p]: the 5 minutes start again.</summary>
    public static void Touch(Peer p) { LastUse[p.Id] = Proto.NowMs(); KeptOpen.TryRemove(p.Id, out _); }

    /// <summary>The phone's answer to inet_q: can it reach the internet with this link up?</summary>
    public static void OnPhoneInet(Peer p, bool ok)
    {
        var had = PhoneInet.TryGetValue(p.Id, out var o) ? o.ok : (bool?)null;
        PhoneInet[p.Id] = (ok, Proto.NowMs());
        if (had != ok) Dbg.Log("link", $"{p.Name} {(ok ? "has" : "has no")} internet with the link up");
    }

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

    /// <summary>Who lost internet because of the link with [p] ("this PC" or the phone's name), or null: nobody.</summary>
    static string? WhoLost(Peer p)
    {
        if (p.ActiveRoute == "direct" && !PcOnline()) return "this PC";
        // Ask the phone every 20 s (an older Velox never answers: counted as online, the link stays).
        if (Proto.NowMs() - InetAsked.GetValueOrDefault(p.Id) > 20_000)
        {
            InetAsked[p.Id] = Proto.NowMs();
            Node.Send(p, Proto.Obj(("t", "inet_q")));
        }
        if (PhoneInet.TryGetValue(p.Id, out var o) && Proto.NowMs() - o.at < 60_000 && !o.ok) return p.Name;
        return null;
    }

    /// <summary>The idle rule for an open fast link. True: it closed (or is closing).</summary>
    static bool CloseWhenIdle(Peer p)
    {
        LastUse.TryAdd(p.Id, Proto.NowMs());
        if (KeptOpen.ContainsKey(p.Id)) return false;
        var who = WhoLost(p);
        if (who == null) return false;
        if (Proto.NowMs() - LastUse[p.Id] < IdleCloseMs - WarnMs) return false;
        var route = p.ActiveRoute ?? "direct";
        var label = Race.Label(route);
        string Text(long left, bool phone) =>
            $"{label} closes in {(left + 999) / 1000} s to give {(who == "this PC" ? (phone ? Node.MyName : "this PC") : (phone ? "this phone" : who))} its internet back";
        var item = new SetupItem { Text = Text(WarnMs, false), Left = "", Button = "Keep open" };
        p.Add(item);
        TakeSkip(p);
        Node.Send(p, Proto.Obj(("t", "route_setup"), ("route", route), ("ms", WarnMs), ("auto", true), ("title", Text(WarnMs, true)), ("button", "Keep open")));
        var mark = LastUse[p.Id];
        var start = Proto.NowMs();
        long sent = 0;
        try
        {
            while (true)
            {
                long left = Math.Max(0, WarnMs - (Proto.NowMs() - start));
                item.Text = Text(left, false); item.Percent = 100.0 * (WarnMs - left) / WarnMs;
                if (Proto.NowMs() - sent >= 1000)
                {
                    sent = Proto.NowMs();
                    Node.Send(p, Proto.Obj(("t", "route_step"), ("text", Text(left, true)), ("left", left), ("ms", WarnMs), ("popup", false)));
                }
                if (item.Skipped || TakeSkip(p))
                {
                    KeptOpen[p.Id] = 1;
                    Say(p, $"{label} kept open until the next transfer or message");
                    return false;
                }
                if (LastUse[p.Id] != mark || p.ActiveRoute != route) return false;
                if (WhoLost(p) == null) return false;   // internet came back
                if (left <= 0) break;
                Thread.Sleep(250);
            }
        }
        finally { p.Remove(item); Node.Send(p, Proto.Obj(("t", "route_setup_end"))); }
        Say(p, $"{label} closed after 5 min with nothing sent, to give {(who == "this PC" ? "this PC" : who)} its internet back. The next transfer sets it up again.");
        Deactivate(p, rejoinHome: true, quiet: true);
        // Once ever: the road that gives speed and keeps this PC online, for those who want it.
        if (who == "this PC" && !Settings.GetBool("tip_phone_ap", false))
        {
            Settings.SetBool("tip_phone_ap", true);
            Say(p, $"Tip: turn on {p.Name}'s own hotspot (on 5 GHz, sharing its Wi-Fi) and connect this PC to it once. You get about Wi-Fi Direct's speed, and this PC keeps its internet.");
        }
        return true;
    }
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
            Dbg.Log("channels", $"this PC: {(Lan.HasCable() ? "on a cable · " : "")}Wi-Fi {(router > 0 ? $"on {Wlan.Current()?.Profile} channel {router}" : "not on a router")} · {Race.Label(p.ActiveRoute)}{(p.LinkFreq > 0 ? " on " + Race.Band(p.LinkFreq) : p.ActiveRoute == "hotspot" ? " (Windows doesn't say its channel; the phone's log does)" : "")}");
        }
        catch { }
    }

    static bool Activate(Peer p, Cand c, bool sending)
    {
        Busy(p);
        bool up;
        // Before a transfer: at most 25 s to set it up (picked by hand: 60 s); otherwise send over the router.
        bool own = !Budget.Active;
        if (own) Budget.Start(p.ManualRoute != null ? 60_000 : 25_000);
        try { up = c.Route == "hotspot" ? ActivateHotspot(p) : ActivateDirect(p); }
        catch (Exception e) { Say(p, $"Switch to {Race.Label(c.Route)} failed ({e.Message})"); up = false; }
        finally { if (own) Budget.Finish(); }
        if (!up)
        {
            // Only a real failure benches a route; a "no" to the Wi-Fi pop-up doesn't.
            if (!_softFail) SaveRace(p, Proto.Obj(("route", c.Route), ("ok", false)));
            _softFail = false;
            return false;
        }
        if (c.Trial)
        {
            // Not trusted (slow, failed or old): measure for 2 s before using it.
            var ip = p.Ip;
            double v = ip == null ? 0 : sending ? Speed.Upload(ip, 2, 4) : Speed.Download(ip, 2, 4);
            SaveRace(p, Proto.Obj(("route", c.Route), ("ok", v > 0), ("up", v), ("down", v)));
            double router = Load(RouterKey(p)) is { Count: > 0 } r ? Proto.D(r, "score") : 0;
            if (v < SlowMbps || v < router * 1.3)
            {
                Say(p, $"{Race.Label(c.Route)} is only {Fmt.N(v / 8)} MB/s here; going back to the router");
                Deactivate(p);
                return false;
            }
        }
        return true;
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
                if (Budget.Left() <= 0 || Proto.NowMs() > hardEnd) return null;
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
        Thread.Sleep(2000);
        // This PC leads the switch: the phone only follows. Each try has an id; a try this PC gives up on is
        // cancelled on the phone, and the PC waits for its last word before doing anything else (no two plans at once).
        ssid = hr.Ssid; pass = hr.Pass;
        for (int attempt = 0; attempt < 2; attempt++)
        {
            if (attempt > 0)
            {
                if (Budget.Left() < 15_000) { Dbg.Log("route", "not enough time for a second try"); break; }
                Say(p, "The phone didn't join; trying once more…");
            }
            if (!Node.AwaitControl(p, 15_000)) break;
            var sid = Guid.NewGuid().ToString("N")[..8];
            var t = Node.Expect("routeconn:" + p.Id);
            if (!Node.Send(p, Proto.Obj(("t", "route_join"), ("route", "hotspot"), ("ssid", ssid), ("pass", pass), ("ip", "192.168.137.1"),
                    ("sid", sid), ("manual", p.ManualRoute != null), ("ms", Math.Max(5000, Budget.Cap(60_000) - 3000)))))
            { Node.Pending.TryRemove("routeconn:" + p.Id, out _); continue; }
            var r = AwaitJoin(p, t, sid);
            var ip = r == null ? "" : Proto.S(r, "ip");
            if (ip.Length > 0)
            {
                p.RouteIp = ip; p.ActiveRoute = "hotspot"; p.LinkHow = "pc_hotspot"; _btHold = false;
                Node.Send(p, Proto.Obj(("t", "route_active"), ("route", "hotspot")));
                Say(p, "Now on Hotspot");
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
                Say(p, "The phone didn't join in time");
                break;
            }
            if (Proto.B(r, "declined"))
            {
                // The user closed the Wi-Fi pop-up (or the phone's screen is off): go on at once, no second try,
                // and it doesn't count against the hotspot.
                Say(p, $"Not using the hotspot ({Proto.S(r, "reason")}); going on without it");
                _softFail = true;
                break;
            }
            Say(p, $"The phone could not join ({Proto.S(r, "reason")})");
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
        if (radio != null) { LastFail = radio; Say(p, $"Wi-Fi Direct: {radio}"); return false; }
        if (!Wlan.HasWifi()) { LastFail = "this PC has no Wi-Fi card"; return false; }
        Say(p, Lan.All().Any(a => a.Wired) ? "Switching to Wi-Fi Direct (this PC keeps its internet over the cable)…" : "Switching to Wi-Fi Direct (the PC is offline from the internet while it's on)…");
        var t = Node.Expect("p2p:" + p.Id);
        Step = "the phone is creating the group";
        if (!Node.Send(p, Proto.Obj(("t", "p2p_create")))) return false;
        var r = Node.Await("p2p:" + p.Id, t, 45_000);
        if (r == null || Proto.S(r, "t") == "p2p_failed") { Say(p, "The Wi-Fi Direct group did not start" + (r != null ? $" ({Proto.S(r, "reason")})" : "")); return false; }
        string ssid = Proto.S(r, "ssid"), pass = Proto.S(r, "pass"), gip = Proto.S(r, "ip", "192.168.49.1");
        Node.Send(p, Proto.Obj(("t", "route_join"), ("route", "direct")));
        _restore = Wlan.Home(); _ssid = ssid;
        Proto.Learn(gip, "direct");
        Step = "joining the group";
        if (!Wlan.Join(ssid, pass) || !Wlan.WaitForIp(Proto.Net(gip), Budget.Cap(30_000)))
        {
            LastFail = Wlan.LastError.Length > 0 ? Wlan.LastError : "this PC couldn't join the phone's group";
            Wlan.Leave(ssid, _restore);
            Hotspot.RestoreRadio();
            Node.AwaitControl(p, 20_000);
            Node.Send(p, Proto.Obj(("t", "route_down")));
            Say(p, "This PC could not join Wi-Fi Direct; back on the router.");
            return false;
        }
        Step = "checking the link";
        Thread.Sleep(1000);
        var myDirect = Lan.All().FirstOrDefault(a => a.Net == Proto.Net(gip))?.Ip ?? Wlan.LocalIpIn(Proto.Net(gip));
        p.RouteIp = gip; p.ActiveRoute = "direct"; p.LinkHow = "them"; p.LinkFreq = Proto.I(r, "freq"); _btHold = false;
        Node.Dial(p, gip);
        var end = Proto.NowMs() + 10_000;
        while (Proto.NowMs() < end && p.Control?.C.RemoteIp != gip) Thread.Sleep(200);
        // The phone must send to this PC's address on the group (a PC on a cable stays reachable on the router too).
        Node.Send(p, Proto.Obj(("t", "route_active"), ("route", "direct"), ("ip", myDirect ?? "")));
        Dbg.Log("direct", $"on the group as {myDirect}; phone at {gip}");
        Say(p, "Now on Wi-Fi Direct");
        // A PC on Wi-Fi only has no internet while it's on the group: say so once (the idle rule closes it).
        Node.Bg(() => { Thread.Sleep(4000); if (p.ActiveRoute == "direct" && !PcOnline()) Say(p, "Using Wi-Fi Direct: this PC is offline while it's open. It closes 5 min after the last transfer or message."); }, "inet-note");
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
        int noControl = 0;
        while (p.ActiveRoute != null)
        {
            Thread.Sleep(500);
            bool idle = Volatile.Read(ref Node.ActiveBulk) == 0 && p.Queue.Count == 0;
            if (!idle) { Busy(p); continue; }
            // Like Feem and SHAREit: an open fast link stays open while Velox runs (the next file needs no setup).
            // "Back to router" or closing Velox ends it. Checked every 10 s, and at once when the connection over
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
                Say(p, $"{Race.Label(was)} dropped: {bad}. The next transfer asks you how to send.");
                Deactivate(p, rejoinHome: false);
                return;
            }
            if (p.ManualRoute == was)
            {
                // Your chosen route dropped: straight back to it (no stop on the home Wi-Fi in between), with the
                // card from the first second. If it can't come back, the next transfer asks you.
                Deactivate(p, rejoinHome: false, quiet: true);
                if (!RouteAsk.BuildLive(p, true, $"{Race.Label(was)} dropped, reconnecting") && p.ManualRoute == was)
                    Say(p, $"{Race.Label(was)} didn't come back. It stays chosen: the next transfer tries again and asks you if it can't.");
                return;
            }
            Say(p, $"The {Race.Label(was)} link stopped answering; back on the router");
            Deactivate(p);
            return;
        }
    }, "route-watch");

    /// <summary>
    /// The route picked by hand (from this PC or the phone). "auto" clears it. Sets the route up right away;
    /// if that fails, says why and stays where it was.
    /// </summary>
    static long _lastRefusal;

    public static void SetManual(Peer p, string route)
    {
        if (p.Plat == "windows") { PcPc.SetManual(p, route); return; }
        WaitingForWifi.TryRemove(p.Id, out _);
        route = route.ToLowerInvariant();
        if (route == "auto")
        {
            p.ManualRoute = null;
            Say(p, "Route: Auto");
            Node.Publish();
            return;
        }
        if (route == "router")
        {
            if (!HasRouter(p) && p.ActiveRoute == null) { Say(p, "Router: not on the same Wi-Fi network"); return; }
            p.ManualRoute = "router";
            if (p.ActiveRoute != null) Deactivate(p);
            Say(p, "Route: Router (chosen)");
            Node.Publish();
            return;
        }
        // Wi-Fi Direct and the hotspot need this PC's Wi-Fi card: not usable means not choosable (said once).
        if ((route == "direct" || route == "hotspot") && Hotspot.CardProblem() is { } bad)
        {
            if (Proto.NowMs() - _lastRefusal > 10_000) Say(p, $"{Race.Label(route)} can't be chosen: {bad}");
            _lastRefusal = Proto.NowMs();
            return;
        }
        if (p.ActiveRoute == route) { p.ManualRoute = route; Say(p, $"Route: {Race.Label(route)} (chosen)"); Node.Publish(); return; }
        p.ManualRoute = route;
        bool ok;
        lock (Lock)
        {
            if (p.ActiveRoute != null) Deactivate(p);
            // Any working connection can set it up (router, the hotspot, Wi-Fi Direct); Bluetooth only with none.
            if (HasRouter(p) || p.Control != null) ok = route == "hotspot" ? ActivateHotspot(p) : ActivateDirect(p);
            else if (p.BtNearby) ok = route == "hotspot" ? Beacon.LinkHotspot(p) : Beacon.ConnectToPhone(p);
            else { Say(p, "Not reachable: no connection and not seen over Bluetooth"); ok = false; }
        }
        // Your pick stays (the golden rule): the next transfer tries it again and asks you if it still can't.
        if (!ok) Say(p, $"Couldn't set up {Race.Label(route)} right now. It stays chosen: the next transfer tries again, and asks you if it still can't.");
        else Say(p, $"Route: {Race.Label(route)} (chosen)");
        Node.Publish();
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
        if (p.Plat == "windows") { if (p.ActiveRoute != null) PcPc.Down(p); return; }
        lock (Lock)
        {
            var r = p.ActiveRoute;
            if (r == null) return;
            p.Closing = true;
            Dbg.Log("route", $"closing the {Race.Label(r)} link with {p.Name}{(rejoinHome ? "" : " (a new one follows)")}");
            Node.SendAny(p, Proto.Obj(("t", "route_down")));
            if (rejoinHome) Thread.Sleep(1500);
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
            Node.Bg(() => { Thread.Sleep(2500); Node.AwaitControl(p, 20_000); }, "reconnect");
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
    public static event Action? Changed;

    public static void On(Peer p, string ssid, bool on)
    {
        if (!on) { if (PeerId == p.Id) { PeerId = null; Ssid = null; Changed?.Invoke(); } return; }
        PeerId = p.Id; Ssid = ssid; Changed?.Invoke();
        Node.Say($"Waiting for {p.Name} to join {ssid}… (no countdown)");
        Task.Run(() => { while (PeerId == p.Id) { Budget.Hold(); Thread.Sleep(700); } });
    }

    /// <summary>Skip from this PC: ends the wait on both.</summary>
    public static void Skip()
    {
        var id = PeerId; PeerId = null; Ssid = null; Changed?.Invoke();
        var p = Node.AllPeers().FirstOrDefault(x => x.Id == id);
        if (p != null) { Node.Say("Skipped by you on this PC"); Node.SendAny(p, Proto.Obj(("t", "join_skip"))); }
    }
}
