using System.Diagnostics;
using System.Net.NetworkInformation;

namespace Velox.Core;

/// <summary>
/// "Restart the Wi-Fi card" (v0.2.5.7): on some PCs Wi-Fi Direct crawls after any device was on the PC's hotspot, and only switching the
/// card off and on cures it. That needs administrator rights, so the same exe starts once more, hidden, does this one thing and ends.
/// Velox itself never gets the rights: files can still be dropped into it. The helper takes the card's fixed id and nothing else.
/// </summary>
public static class WifiCard
{
    public const string Arg = "--wifi-restart";
    const string Net = @"SYSTEM\CurrentControlSet\Control\Network\{4D36E972-E325-11CE-BFC1-08002BE10318}\";
    static int _busy;
    static void Say(string s) => Dbg.Log("card", s);

    /// <summary>The real card, never one of Windows' virtual ones.</summary>
    static NetworkInterface? Real() => NetworkInterface.GetAllNetworkInterfaces().FirstOrDefault(n => n.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 && !n.Description.Contains("Virtual") && !n.Description.Contains("Wi-Fi Direct"));
    static string? NameOf(string id)
    {
        if (!Guid.TryParse(id, out var g)) return null;
        using var k = Microsoft.Win32.Registry.LocalMachine.OpenSubKey(Net + g.ToString("B").ToUpperInvariant() + @"\Connection");
        return k?.GetValue("Name") as string;
    }

    // ---------------- the helper: with the rights, no window, one job ----------------
    public static int Helper(string[] a)
    {
        if (a.Length < 2 || NameOf(a[1]) is not { Length: > 0 } name) return 2;
        int off = 1;
        try { off = Netsh(name, false); Thread.Sleep(4_000); }
        finally { for (int i = 0; i < 5; i++) { if (Netsh(name, true) == 0) break; Thread.Sleep(2_000); if (i == 4) off = 3; } }
        return off == 0 ? 0 : off == 3 ? 3 : 1;
    }
    static int Netsh(string name, bool on)
    {
        var i = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "netsh.exe")) { UseShellExecute = false, CreateNoWindow = true };
        foreach (var x in new[] { "interface", "set", "interface", "name=" + name, on ? "admin=enabled" : "admin=disabled" }) i.ArgumentList.Add(x);
        try { using var p = Process.Start(i)!; return p.WaitForExit(20_000) ? p.ExitCode : 9; } catch { return 9; }
    }

    // ---------------- Velox's side ----------------
    /// <summary>What stands against it right now, "" when nothing does.</summary>
    static string Against() =>
        Volatile.Read(ref Node.ActiveBulk) > 0 ? "a file is running" : Race.Running || Race.Queued != null ? "a speed test is running"
        : Budget.AnyActive ? "a route is being set up" : Hotspot.Clients() > 0 ? "a device is still on this PC's hotspot" : "";

    /// <summary>The whole restart. [goOn]: asked when Windows doesn't let go of the old link. Says how it went, in plain words.</summary>
    public static string Restart(Func<string, bool> goOn)
    {
        if (Interlocked.Exchange(ref _busy, 1) == 1) return "The Wi-Fi card is being restarted already.";
        try
        {
            if (Against() is { Length: > 0 } no) return $"Not now: {no}. Try again when it's done.";
            var id = Real()?.Id ?? Settings.Get("card_id"); if (string.IsNullOrEmpty(id) || NameOf(id) is not { } name) return "This PC has no Wi-Fi card that Velox can restart.";
            var home = Wlan.Current()?.Profile ?? Settings.Get("card_home");
            Say($"restart picked by you · {Wfd.Card()} · on {(home is { Length: > 0 } ? "a router" : "no router")}");
            foreach (var p in Node.AllPeers().Where(p => p.ActiveRoute != null)) RouteSwitch.Deactivate(p, true, quiet: true);
            if (!Wfd.LetGo())
            {
                Say("Windows doesn't let go of the old Wi-Fi Direct link");
                if (!goOn("Windows doesn't answer to closing the old Wi-Fi Direct link. If the card is restarted now, Wi-Fi Direct may stay off until this PC is restarted. The router and the hotspot aren't affected.")) return "Nothing was changed. Restarting the PC is the safe way now.";
            }
            if (Hotspot.AnyOn()) try { Hotspot.StopAsync(any: true).Wait(20_000); } catch { }
            Settings.Set("card_id", id); Settings.Set("card_home", home ?? ""); Settings.Set("card_off", "1");
            long t0 = Proto.NowMs(); int code;
            try
            {
                var i = new ProcessStartInfo(Environment.ProcessPath!) { UseShellExecute = true, Verb = "runas", WindowStyle = ProcessWindowStyle.Hidden, Arguments = $"{Arg} {id}" };
                using var h = Process.Start(i); if (h == null) { Settings.Set("card_off", ""); return "Windows didn't start the helper."; }
                code = h.WaitForExit(150_000) ? h.ExitCode : 9;
            }
            catch (System.ComponentModel.Win32Exception) { Settings.Set("card_off", ""); Say("you said no to Windows' question: nothing changed"); return "Nothing was changed: Windows' question was answered with no."; }
            Say($"\"{name}\" off and on · helper ended with {code} after {(Proto.NowMs() - t0) / 1000.0:0.0} s");
            while (!Wlan.HasWifi() && Proto.NowMs() - t0 < 60_000) Thread.Sleep(500);
            if (!Wlan.HasWifi()) return "The Wi-Fi card didn't come back. Open Windows Settings → Network & internet → Advanced network settings and press Enable next to Wi-Fi.";
            Settings.Set("card_off", "");
            for (int i = 0; i < 40 && home is { Length: > 0 } && Wlan.Current()?.Profile != home; i++) { if (i == 16) Wlan.GoHome(home); Thread.Sleep(500); }
            bool back = string.IsNullOrEmpty(home) || Wlan.Current()?.Profile == home;
            Say(back ? $"back on the router after {(Proto.NowMs() - t0) / 1000.0:0.0} s" : "not back on the router yet");
            if (code is not 0) return code == 3 ? "The card was hard to switch on again. Please check that the Wi-Fi works." : "Windows refused to switch the card off, so nothing was cured.";
            Thread.Sleep(2_000); var why = Wfd.On ? Wfd.CanOpen() : ""; Say(why.Length == 0 ? "Wi-Fi Direct opens again" : "Wi-Fi Direct doesn't open: " + why);
            var tail = back ? "" : " This PC isn't back on your router yet: please check it.";
            return why.Length == 0 ? "The Wi-Fi card is restarted, and Wi-Fi Direct opens again." + tail : $"The Wi-Fi card is restarted, but Wi-Fi Direct doesn't open ({why}). Restart the PC: that's the only thing that helps now." + tail;
        }
        catch (Exception e) { Say(e.ToString()); return "The restart didn't work: " + e.Message; }
        finally { Interlocked.Exchange(ref _busy, 0); Lan.Clear(); Node.Publish(); }
    }

    /// <summary>At the start: a restart that was cut off in the middle; and from then on, who comes to and leaves this PC's hotspot.</summary>
    public static void Start() => Node.Bg(() =>
    {
        Thread.Sleep(4_000);
        if (Settings.Get("card_off") == "1")
        {
            if (Wlan.HasWifi()) Settings.Set("card_off", "");
            else { Say("the card is still off from a restart that was cut off"); Node.Say("The Wi-Fi card is still switched off: Speed test → Logs → \"Restart the Wi-Fi card\" switches it on again."); }
        }
        int was = 0;
        while (true)
        {
            Thread.Sleep(2_000);
            int n = Hotspot.AnyOn() ? Hotspot.Clients() : 0;
            if (n != was) { Say($"this PC's hotspot: {(n > was ? "a device joined" : "a device left")} · {n} on it now"); was = n; }
        }
    }, "wifi-card");
}

/// <summary>
/// The Wi-Fi recorder (v0.2.5.7): off until it's started, ends by itself after 30 minutes. Once a second, what Windows says about every
/// Wi-Fi adapter, the virtual ones too, and Velox's own steps in between, on one clock. No names of networks, no addresses, nothing about files.
/// </summary>
public static class WifiRec
{
    static volatile StreamWriter? _w; static readonly object L = new(); static DateTime _from; static string _file = "";
    public static bool On => _w != null;
    static readonly string[] Tags = { "wfd", "hotspot", "test", "card", "route", "radio", "home", "budget" };
    static string Hide(string s) { s = System.Text.RegularExpressions.Regex.Replace(s, @"\d+\.\d+\.\d+\.\d+", "(address)"); if (Wlan.Current()?.Profile is { Length: > 2 } p) s = s.Replace(p, "(router)"); return System.Text.RegularExpressions.Regex.Replace(s, @"\S+_HS\b", "(hotspot)"); }

    public static void Mark(string tag, string msg) { if (_w == null || !Tags.Contains(tag)) return; Row("step", tag, Hide(msg.Replace('\n', ' '))); }
    static void Row(params object[] c) { lock (L) try { _w?.WriteLine(DateTime.Now.ToString("HH:mm:ss.fff") + "\t" + string.Join("\t", c)); } catch { } }

    public static void Begin()
    {
        if (_w != null) return;
        var dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Velox", "recordings"); Directory.CreateDirectory(dir);
        foreach (var f in Directory.GetFiles(dir)) if (DateTime.Now - File.GetLastWriteTime(f) > TimeSpan.FromDays(3)) try { File.Delete(f); } catch { }
        _from = DateTime.Now; _file = Path.Combine(dir, $"Wi-Fi.recording.{_from:yyyy-MM-dd.HH.mm}.txt"); _w = new StreamWriter(_file) { AutoFlush = true };
        Row("about", Wfd.Card(), Wfd.Win(), "Velox " + Proto.Version);
        Row("columns", "adapter id", "kind", "state", "link Mbit/s", "bytes in", "bytes out", "packets in", "packets out", "dropped in", "dropped out", "errors in", "errors out", "waiting to go out");
        Dbg.Log("card", "Wi-Fi recording started");
        Node.Bg(() =>
        {
            var last = "";
            while (_w != null && DateTime.Now - _from < TimeSpan.FromMinutes(30))
            {
                try
                {
                    foreach (var n in NetworkInterface.GetAllNetworkInterfaces().Where(n => n.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 || n.Description.Contains("Wi-Fi Direct")))
                    {
                        var s = n.GetIPStatistics(); bool v = n.Description.Contains("Virtual") || n.Description.Contains("Wi-Fi Direct");
                        Row("adapter", n.Id.Length > 9 ? n.Id[1..9] : n.Id, v ? "virtual" : "card", n.OperationalStatus, n.Speed / 1_000_000, s.BytesReceived, s.BytesSent, s.UnicastPacketsReceived, s.UnicastPacketsSent, s.IncomingPacketsDiscarded, s.OutgoingPacketsDiscarded, s.IncomingPacketsWithErrors, s.OutgoingPacketsWithErrors, s.OutputQueueLength);
                    }
                    var w = Wlan.Current(); var x = $"router link {w?.RxMbps ?? 0}/{w?.TxMbps ?? 0} Mbit/s, channel {w?.Channel ?? 0} · hotspot {(Hotspot.AnyOn() ? "on" : "off")}, guests {Hotspot.Clients()} · {Battery.Shape()}";
                    if (x != last) { Row("state", x); last = x; }
                }
                catch (Exception e) { Row("problem", e.Message); }
                Thread.Sleep(1_000);
            }
            if (_w != null) End();
        }, "wifi-rec");
    }

    /// <summary>Ends it. Windows' own Wi-Fi messages of that time go in at the end, by number. Returns the file.</summary>
    public static string End()
    {
        if (_w == null) return _file;
        foreach (var log in new[] { "Microsoft-Windows-WLAN-AutoConfig/Operational", "Microsoft-Windows-NetworkProfile/Operational" })
            try
            {
                long ms = (long)(DateTime.Now - _from).TotalMilliseconds + 1000;
                using var r = new System.Diagnostics.Eventing.Reader.EventLogReader(new System.Diagnostics.Eventing.Reader.EventLogQuery(log, System.Diagnostics.Eventing.Reader.PathType.LogName, $"*[System[TimeCreated[timediff(@SystemTime) <= {ms}]]]"));
                for (int i = 0; i < 2000 && r.ReadEvent() is { } e; i++) using (e) { string d = ""; try { d = (e.FormatDescription() ?? "").Split('\n')[0].Trim(); } catch { } Row("windows", $"{e.TimeCreated:HH:mm:ss.fff}", log.Split('/')[0].Replace("Microsoft-Windows-", ""), e.Id, Hide(d)); }
            }
            catch (Exception e) { Row("problem", $"{log}: {e.Message}"); }
        lock (L) { try { _w?.Dispose(); } catch { } _w = null; }
        Dbg.Log("card", "Wi-Fi recording ended"); return _file;
    }
}
