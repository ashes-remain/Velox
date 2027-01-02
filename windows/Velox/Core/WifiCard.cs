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

    // ---------------- which adapter is the real card ----------------
    public sealed record Adapter(string Id, string Name, string Desc, bool Hardware, string Band);

    /// <summary>Every Wi-Fi adapter Windows knows, the switched-off ones too. Hardware: it sits on a real bus; what Windows makes itself doesn't.</summary>
    public static List<Adapter> Known()
    {
        var l = new List<Adapter>();
        try
        {
            using var cls = Microsoft.Win32.Registry.LocalMachine.OpenSubKey(@"SYSTEM\CurrentControlSet\Control\Class\{4d36e972-e325-11ce-bfc1-08002be10318}");
            foreach (var n in cls?.GetSubKeyNames() ?? Array.Empty<string>())
            {
                if (n.Length != 4 || !n.All(char.IsDigit)) continue;
                using var k = cls!.OpenSubKey(n); if (k?.GetValue("NetCfgInstanceId") is not string id) continue;
                // 71: IF_TYPE_IEEE80211.
                if (Convert.ToInt64(k.GetValue("*IfType") ?? 0) != 71) continue;
                var dev = k.GetValue("DeviceInstanceID") as string ?? k.GetValue("MatchingDeviceId") as string ?? "";
                bool hw = (Convert.ToInt64(k.GetValue("Characteristics") ?? 0) & 4) != 0 && System.Text.RegularExpressions.Regex.IsMatch(dev, @"^(PCI|USB|SD|SDIO|PCIE)\\", System.Text.RegularExpressions.RegexOptions.IgnoreCase) && !dev.Contains("vwifi", StringComparison.OrdinalIgnoreCase);
                l.Add(new(id, NameOf(id) ?? "", k.GetValue("DriverDesc") as string ?? "", hw, BandOf(k)));
            }
        }
        catch (Exception e) { Say("listing the adapters: " + e.Message); }
        return l;
    }
    /// <summary>The card's own band setting in words ("5 GHz only"), as its driver calls it.</summary>
    static string BandOf(Microsoft.Win32.RegistryKey k)
    {
        try
        {
            using var all = k.OpenSubKey(@"Ndi\params");
            foreach (var n in all?.GetSubKeyNames() ?? Array.Empty<string>())
            {
                using var q = all!.OpenSubKey(n); var d = q?.GetValue("ParamDesc") as string ?? "";
                if (!System.Text.RegularExpressions.Regex.IsMatch(d, @"^(?!.*prefer)(.*\bband\b(?!width)|.*wireless mode)", System.Text.RegularExpressions.RegexOptions.IgnoreCase)) continue;
                var v = k.GetValue(n)?.ToString(); if (v == null) continue;
                using var e = q!.OpenSubKey("enum"); return $"{d}: {e?.GetValue(v) ?? v}";
            }
        }
        catch { }
        return "";
    }
    static bool Same(string a, string b) => Guid.TryParse(a, out var x) && Guid.TryParse(b, out var y) && x == y;
    /// <summary>Is this adapter there and switched on?</summary>
    static bool There(string id) { try { return NetworkInterface.GetAllNetworkInterfaces().Any(n => Same(n.Id, id)); } catch { return false; } }
    static bool IsUp(string id) { try { return NetworkInterface.GetAllNetworkInterfaces().Any(n => Same(n.Id, id) && n.OperationalStatus == OperationalStatus.Up); } catch { return false; } }

    /// <summary>
    /// The real card's id (v0.2.5.8): the adapter that holds the router's connection; without one, real hardware. The order of Windows' list
    /// and the descriptions mean nothing: on some drivers every adapter has the card's own name.
    /// </summary>
    static string? Real()
    {
        var on = Wlan.Adapters().Where(x => x.connected).Select(x => x.id).ToList(); if (on.Count == 1) return on[0];
        var hw = Known().Where(x => x.Hardware).ToList(); var saved = Settings.Get("card_ok");
        return (hw.FirstOrDefault(x => on.Contains(x.Id, StringComparer.OrdinalIgnoreCase)) ?? hw.FirstOrDefault(x => IsUp(x.Id)) ?? hw.FirstOrDefault(x => Same(x.Id, saved)) ?? (hw.Count == 1 ? hw[0] : hw.FirstOrDefault(x => There(x.Id))))?.Id;
    }
    /// <summary>One line for the log: every Wi-Fi adapter, before a PC hosts or joins. A missing one is no fault by itself.</summary>
    public static string Line()
    {
        try { return string.Join(" · ", Known().Select(x => $"{(x.Name.Length > 0 ? x.Name : "no name")}{(x.Hardware ? " (the card)" : "")} {(IsUp(x.Id) ? "in use" : There(x.Id) ? "there" : "off or gone")}{(x.Hardware && x.Band.Length > 0 ? $", {x.Band}" : "")}")) is { Length: > 0 } s ? s : "no Wi-Fi adapter known"; }
        catch (Exception e) { return e.Message; }
    }
    static string? NameOf(string id)
    {
        if (!Guid.TryParse(id, out var g)) return null;
        using var k = Microsoft.Win32.Registry.LocalMachine.OpenSubKey(Net + g.ToString("B").ToUpperInvariant() + @"\Connection");
        return k?.GetValue("Name") as string;
    }

    // ---------------- the helper: with the rights, no window, one job ----------------
    static string Code(int c) => c switch
    {
        0 => "it went off and came back", 1 => "Windows refused to switch it off", 2 => "that isn't this PC's Wi-Fi card: nothing was touched", 3 => "it went off, and switching it on again was hard",
        4 => "Windows said yes, but it never went off", 9 => "the helper didn't end in time", _ => $"the helper ended with {c}"
    };
    /// <summary>It looks for itself whether that's the real card, and refuses any other. Whatever happens in the middle, the card goes on again.</summary>
    public static int Helper(string[] a)
    {
        if (a.Length < 2 || NameOf(a[1]) is not { Length: > 0 } name) return 2;
        var id = a[1]; var on = Wlan.Adapters().Where(x => x.connected).Select(x => x.id).ToList();
        if (!on.Any(x => Same(x, id)) && !Known().Any(x => x.Hardware && Same(x.Id, id))) return 2;
        int r = 1; bool was = There(id);
        try
        {
            if (!was) r = 0;
            else if (Netsh(name, false) == 0) { r = 4; for (int i = 0; i < 20 && There(id); i++) Thread.Sleep(500); if (!There(id)) { r = 0; Thread.Sleep(4_000); } }
        }
        finally
        {
            bool back = false;
            for (int i = 0; i < 6 && !back; i++) { bool said = Netsh(name, true) == 0; for (int k = 0; k < 10 && !(back = There(id)); k++) Thread.Sleep(500); if (!back && said) Thread.Sleep(1_000); }
            if (!back) r = 3;
        }
        return r;
    }
    static int Netsh(string name, bool on)
    {
        var i = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "netsh.exe")) { UseShellExecute = false, CreateNoWindow = true };
        foreach (var x in new[] { "interface", "set", "interface", "name=" + name, on ? "admin=enabled" : "admin=disabled" }) i.ArgumentList.Add(x);
        try { using var p = Process.Start(i)!; if (p.WaitForExit(20_000)) return p.ExitCode; try { p.Kill(true); } catch { } return 9; } catch { return 9; }
    }

    // ---------------- Velox's side ----------------
    /// <summary>A restart runs: files, tests and routes wait for it, on the other device too.</summary>
    public static bool Busy => Volatile.Read(ref _busy) == 1;
    /// <summary>What stands against it right now, "" when nothing does.</summary>
    static string Against() =>
        Volatile.Read(ref Node.ActiveBulk) > 0 ? "a file is running" : Race.Running || Race.Queued != null ? "a speed test is running"
        : Budget.AnyActive ? "a route is being set up" : Hotspot.Really && Hotspot.Clients() > 0 ? "a device is still on this PC's hotspot" : "";

    /// <summary>Restarted, and nobody has measured Wi-Fi Direct since: a group that opens proves nothing about its speed.</summary>
    static volatile bool _unproven;
    /// <summary>The next Wi-Fi Direct link was measured: only that says whether the restart cured anything.</summary>
    public static void Measured(double up, double down)
    {
        if (!_unproven || up <= 0 && down <= 0) return;
        _unproven = false; var n = $"{Fmt.MB(up)} / {Fmt.MB(down)}"; bool good = up >= 20 && down >= 20;
        Say($"first Wi-Fi Direct after the restart: {n} · {(good ? "healthy again" : "still slow")}");
        Node.Say(good ? $"Wi-Fi Direct is fast again after the restart ({n})." : $"Wi-Fi Direct is still slow after the restart ({n}). Restart the PC if it stays like that.");
    }

    /// <summary>The whole restart. [goOn]: asked when Windows doesn't let go of the old link. Says how it went, in plain words.</summary>
    public static string Restart(Func<string, bool> goOn)
    {
        if (Interlocked.Exchange(ref _busy, 1) == 1) return "The Wi-Fi card is being restarted already.";
        bool yours = false;
        try
        {
            if (Against() is { Length: > 0 } no) return $"Not now: {no}. Try again when it's done.";
            if (!Turn.Card(true)) return "Not now: something is about to start with another device. Try again in a moment.";
            var home = Wlan.Current()?.Profile is { } now && !now.StartsWith(Wlan.Mark) ? now : Settings.Get("card_home");
            Say($"restart picked by you · {Wfd.Card()} · {(home is { Length: > 0 } ? "a router is known" : "no router")}");
            foreach (var p in Node.AllPeers().Where(p => p.ActiveRoute != null)) RouteSwitch.Deactivate(p, true, quiet: true);
            if (!Wfd.LetGo())
            {
                Say("Windows doesn't let go of the old Wi-Fi Direct link");
                if (!goOn("Windows doesn't answer to closing the old Wi-Fi Direct link. If the card is restarted now, Wi-Fi Direct may stay off until this PC is restarted. The router and the hotspot aren't affected.")) return "Nothing was changed. Restarting the PC is the safe way now.";
            }
            if (Hotspot.AnyOn()) { yours = !Hotspot.OursOn; try { Hotspot.StopAsync(any: true).Wait(20_000); } catch { } }
            // Only now, with every link closed: while one is open, its adapter stands first in Windows' list.
            if (home is { Length: > 0 }) for (int i = 0; i < 20 && Wlan.Current()?.Profile != home && !Lan.HasCable(); i++) Thread.Sleep(500);
            Say("the adapters: " + Line());
            var id = Real(); if (string.IsNullOrEmpty(id) || NameOf(id) is not { } name) return "Velox can't tell which of this PC's adapters is the real Wi-Fi card, so nothing was touched.";
            Settings.Set("card_ok", id); Settings.Set("card_home", home ?? ""); Settings.Set("card_off", "1");
            long t0 = Proto.NowMs(); int code; bool went = false, watching = true;
            var look = new Thread(() => { while (Volatile.Read(ref watching)) { if (!There(id)) Volatile.Write(ref went, true); Thread.Sleep(200); } }) { IsBackground = true }; look.Start();
            try
            {
                var i = new ProcessStartInfo(Environment.ProcessPath!) { UseShellExecute = true, Verb = "runas", WindowStyle = ProcessWindowStyle.Hidden, Arguments = $"{Arg} {id}" };
                using var h = Process.Start(i); if (h == null) { Settings.Set("card_off", ""); return "Windows didn't start the helper."; }
                code = h.WaitForExit(150_000) ? h.ExitCode : 9;
            }
            catch (System.ComponentModel.Win32Exception) { Settings.Set("card_off", ""); Say("you said no to Windows' question: nothing changed"); return "Nothing was changed: Windows' question was answered with no."; }
            finally { Volatile.Write(ref watching, false); }
            Say($"restarted \"{name}\" · {Code(code)} · seen from here: {(Volatile.Read(ref went) ? "it was gone and is back" : "it never went away")} · {(Proto.NowMs() - t0) / 1000.0:0.0} s");
            while (!There(id) && Proto.NowMs() - t0 < 60_000) Thread.Sleep(500);
            if (!There(id)) return "The Wi-Fi card didn't come back. Open Windows Settings → Network & internet → Advanced network settings and press Enable next to Wi-Fi.";
            Settings.Set("card_off", "");
            for (int i = 0; i < 40 && home is { Length: > 0 } && Wlan.Current()?.Profile != home; i++) { if (i == 16) Wlan.GoHome(home); Thread.Sleep(500); }
            bool back = string.IsNullOrEmpty(home) || Wlan.Current()?.Profile == home;
            if (!string.IsNullOrEmpty(home)) Say(!Volatile.Read(ref went) ? "the card never left the router" : back ? $"back on the router after {(Proto.NowMs() - t0) / 1000.0:0.0} s" : "not back on the router yet");
            if (code == 3) return "The card was hard to switch on again. Please check that the Wi-Fi works.";
            if (code != 0 || !Volatile.Read(ref went)) return $"The Wi-Fi card wasn't restarted ({Code(code)}), so nothing is cured. By hand: Windows Settings → Network & internet → Advanced network settings → Wi-Fi → Disable, then Enable.";
            Thread.Sleep(2_000); var seen = ""; var why = Wfd.On ? Wfd.CanOpen(() => seen = Line()) : ""; if (seen.Length > 0) Say("with a group open: " + seen);
            Say(why.Length == 0 ? "Wi-Fi Direct opens" : "Wi-Fi Direct doesn't open: " + why); _unproven = why.Length == 0 && Wfd.On; Wfd.Stuck = false;
            var tail = back ? "" : " This PC isn't back on your router yet: please check it.";
            return !Wfd.On ? "The Wi-Fi card is restarted." + tail : why.Length == 0 ? "Restarted, and Wi-Fi Direct opens. The next test or file shows whether it's fast again." + tail : $"The Wi-Fi card is restarted, but Wi-Fi Direct doesn't open ({why}). Restart the PC: that's what's left." + tail;
        }
        catch (Exception e) { Say(e.ToString()); return "The restart didn't work: " + e.Message; }
        finally
        {
            // As it was found: a hotspot of the user's own goes on again.
            if (yours) Say(Hotspot.OpenYours() ? "your own Mobile Hotspot is on again" : "your own Mobile Hotspot couldn't be switched on again");
            Turn.Card(false); Interlocked.Exchange(ref _busy, 0); Lan.Clear(); Node.Publish();
        }
    }

    /// <summary>Windows ended Wi-Fi Direct at once: the window offers the restart. At most once in ten minutes, and only when nothing runs.</summary>
    public static event Action? Offer; static long _offered;
    static void MaybeOffer()
    {
        if (!Wfd.Stuck || Busy || Wfd.Busy || _offered > 0 && Proto.NowMs() - _offered < 600_000 || Against().Length > 0) return;
        _offered = Proto.NowMs(); Wfd.Stuck = false; Say("Windows ended Wi-Fi Direct at once: offering the restart"); Offer?.Invoke();
    }

    /// <summary>At the start: a restart that was cut off in the middle; and from then on, who comes to and leaves this PC's hotspot.</summary>
    public static void Start() => Node.Bg(() =>
    {
        Thread.Sleep(4_000);
        Settings.Set("card_id", "");        // until 0.2.5.7 it could be the wrong adapter
        if (Settings.Get("card_off") == "1")
        {
            if (Settings.Get("card_ok") is { Length: > 0 } c ? There(c) : Wlan.HasWifi()) Settings.Set("card_off", "");
            else { Say("the card is still off from a restart that was cut off"); Node.Say("The Wi-Fi card is still switched off: Speed test → Logs → \"Restart the Wi-Fi card\" switches it on again."); }
        }
        int was = 0; Say("Wi-Fi adapters: " + Line());
        static Dictionary<string, string> Now() => NetworkInterface.GetAllNetworkInterfaces().Where(n => n.NetworkInterfaceType == NetworkInterfaceType.Wireless80211).GroupBy(n => n.Id).ToDictionary(g => g.Key, g => g.First().Name);
        var old = Now();
        while (true)
        {
            Thread.Sleep(2_000); try { MaybeOffer(); } catch { }
            try
            {
                var cur = Now();
                foreach (var (i, n2) in old) if (!cur.ContainsKey(i)) Say($"Wi-Fi adapter \"{n2}\" is gone or switched off");
                foreach (var (i, n2) in cur) if (!old.ContainsKey(i)) Say($"Wi-Fi adapter \"{n2}\" is there again");
                old = cur;
            }
            catch { }
            int n = Hotspot.Really ? Hotspot.Clients() : 0;
            if (n != was) { Say($"this PC's hotspot: {(n > was ? "a device joined" : "a device left")} · {n} on it now"); was = n; }
        }
    }, "wifi-card");
}
