using System.Diagnostics;
using System.Diagnostics.Eventing.Reader;
using System.IO.Compression;
using System.Net.NetworkInformation;

namespace Velox.Core;

/// <summary>
/// The Wi-Fi recorder (v0.2.5.7): off until it's started, ends by itself after 30 minutes. Once a second, what Windows says about every
/// Wi-Fi adapter, the virtual ones too, and Velox's own steps in between, on one clock. No names of networks or devices, no addresses,
/// nothing about files. The deep one (v0.2.5.8) adds Windows' own Wi-Fi trace, which needs administrator rights.
/// </summary>
public static class WifiRec
{
    static volatile StreamWriter? _w; static readonly object L = new(); static DateTime _from; static string _file = "";
    public static bool On => _w != null;
    /// <summary>It ended, by itself or not: the file. The window says so, with a button.</summary>
    public static event Action<string, bool>? Ended;
    static readonly string[] Tags = { "wfd", "hotspot", "test", "card", "route", "radio", "home", "budget" };

    /// <summary>Names seen since Velox started, not only those of this moment: off the router nobody can ask for the router's name.</summary>
    static readonly NameHider H = new(); static long _learnt;
    static void Learn()
    {
        if (_learnt > 0 && Proto.NowMs() - _learnt < 5_000) return; _learnt = Proto.NowMs();
        try { H.Add(Wlan.Current()?.Profile, "(router)"); H.Add(Settings.Get("home_wifi"), "(router)"); H.Add(Settings.Get("card_home"), "(router)"); foreach (var s in Wlan.Saved()) H.Add(s, "(network)"); } catch { }
        try { H.Add(Hotspot.NameNow(), "(hotspot)"); H.Add(Settings.Get("hs_orig_name"), "(hotspot)"); } catch { }
        try { H.Add(Node.MyName, "(this PC)"); H.Add(Environment.MachineName, "(this PC)"); H.Add(Environment.UserName, "(user)"); foreach (var p in Node.AllPeers()) H.Add(p.Name, "(device)"); } catch { }
    }
    public static void Know(string? name, string by) => H.Add(name, by);
    static string Hide(string s) => H.Hide(s);

    public static void Mark(string tag, string msg) { if (_w == null || !Tags.Contains(tag)) return; if (msg.Length < 2000) Row("step", tag, Hide(msg.Replace('\n', ' '))); }
    static void Row(params object[] c) { lock (L) try { _w?.WriteLine(DateTime.Now.ToString("HH:mm:ss.fff") + "\t" + string.Join("\t", c)); } catch { } }

    /// <summary>The recordings there are, newest first.</summary>
    public static List<FileInfo> Files() { try { return Directory.Exists(Places.Recordings) ? new DirectoryInfo(Places.Recordings).GetFiles("Wi-Fi.*").Where(f => f.Extension is ".txt" or ".zip" && (_w == null || f.FullName != _file)).OrderByDescending(f => f.LastWriteTime).ToList() : new(); } catch { return new(); } }

    public static void Begin()
    {
        if (_w != null) return;
        var dir = Places.Recordings; Directory.CreateDirectory(dir);
        foreach (var f in Directory.GetFiles(dir)) if (DateTime.Now - File.GetLastWriteTime(f) > TimeSpan.FromDays(3)) try { File.Delete(f); } catch { }
        Learn();
        _from = DateTime.Now; _file = Path.Combine(dir, $"Wi-Fi.recording.{_from:yyyy-MM-dd.HH.mm.ss}.txt"); _w = new StreamWriter(_file) { AutoFlush = true };
        Row("about", Wfd.Card(), Wfd.Win(), "Velox " + Proto.Version);
        Row("about", "adapters", WifiCard.Line());
        Row("columns", "adapter id", "kind", "state", "link Mbit/s", "bytes in", "bytes out", "packets in", "packets out", "dropped in", "dropped out", "errors in", "errors out", "waiting to go out");
        Dbg.Log("card", "Wi-Fi recording started");
        var from = _from;
        Node.Bg(() =>
        {
            var last = ""; var seen = new Dictionary<string, string>();
            while (_w != null && _from == from && DateTime.Now - from < TimeSpan.FromMinutes(30))
            {
                try
                {
                    Learn(); var hw = new HashSet<string>(WifiCard.Known().Where(x => x.Hardware).Select(x => x.Id), StringComparer.OrdinalIgnoreCase); var cur = new Dictionary<string, string>();
                    foreach (var n in NetworkInterface.GetAllNetworkInterfaces().Where(n => n.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 || n.Description.Contains("Wi-Fi Direct")))
                    {
                        var s = n.GetIPStatistics(); var id = n.Id.Length > 9 ? n.Id[1..9] : n.Id; var kind = hw.Contains(n.Id) ? "card" : "virtual"; cur[id] = $"{kind} {n.OperationalStatus}";
                        Row("adapter", id, kind, n.OperationalStatus, n.Speed / 1_000_000, s.BytesReceived, s.BytesSent, s.UnicastPacketsReceived, s.UnicastPacketsSent, s.IncomingPacketsDiscarded, s.OutgoingPacketsDiscarded, s.IncomingPacketsWithErrors, s.OutgoingPacketsWithErrors, s.OutputQueueLength);
                    }
                    // Every off and on, by Velox or by hand, stands there as a line of its own.
                    if (seen.Count > 0) foreach (var k in seen.Keys.Union(cur.Keys).ToList()) { var a = seen.GetValueOrDefault(k, "gone"); var b = cur.GetValueOrDefault(k, "gone"); if (a != b) Row("change", k, $"{a} → {b}"); }
                    seen = cur;
                    var w = Wlan.Current(); bool hs = Hotspot.Really;
                    var x = $"router link {w?.RxMbps ?? 0}/{w?.TxMbps ?? 0} Mbit/s, channel {w?.Channel ?? 0} · hotspot {(hs ? "on" : "off")}, guests {(hs ? Hotspot.Clients() : 0)} · Wi-Fi Direct {(Wfd.Busy ? "open" : "closed")} · {Battery.Shape()}";
                    if (x != last) { Row("state", x); last = x; }
                }
                catch (Exception e) { Row("problem", Hide(e.Message)); }
                Thread.Sleep(1_000);
            }
            if (_w != null && _from == from) { Dbg.Log("card", "30 minutes are over"); if (Deep.On) Deep.End(true); else End(true); }
        }, "wifi-rec");
    }

    /// <summary>Ends it. Windows' own Wi-Fi messages of that time go in at the end, by number. Returns the file.</summary>
    public static string End(bool alone = false)
    {
        if (_w == null) return _file;
        Learn();
        foreach (var log in new[] { "Microsoft-Windows-WLAN-AutoConfig/Operational", "Microsoft-Windows-NetworkProfile/Operational" })
            try { foreach (var (at, src, id, text) in Events(log, DateTime.Now - _from, 2000)) Row("windows", $"{at:HH:mm:ss.fff}", src, id, Hide(text)); }
            catch (Exception e) { Row("problem", $"{log}: {Hide(e.Message)}"); }
        lock (L) { try { _w?.Dispose(); } catch { } _w = null; }
        Dbg.Log("card", "Wi-Fi recording ended"); if (!Deep.On) Ended?.Invoke(_file, alone); return _file;
    }
    internal static void Tell(string file, bool alone) => Ended?.Invoke(file, alone);

    /// <summary>Windows' own messages of the last [back].</summary>
    internal static IEnumerable<(DateTime? at, string src, int id, string text)> Events(string log, TimeSpan back, int max, string also = "")
    {
        using var r = new EventLogReader(new EventLogQuery(log, PathType.LogName, $"*[System[{also}TimeCreated[timediff(@SystemTime) <= {(long)back.TotalMilliseconds + 1000}]]]"));
        for (int i = 0; i < max && r.ReadEvent() is { } e; i++)
        {
            string d = ""; int id = e.Id; var at = e.TimeCreated; var src = (e.ProviderName ?? log).Replace("Microsoft-Windows-", "");
            try { d = (e.FormatDescription() ?? "").Replace("\r", "").Replace('\n', ' ').Trim(); if (d.Length > 400) d = d[..400]; } catch { }
            e.Dispose(); yield return (at, src, id, d);
        }
    }

    /// <summary>
    /// A file somebody else wrote, line by line, with every name and address taken out. Names of strangers' networks are in such a trace too,
    /// so whatever stands behind "SSID" goes as well.
    /// </summary>
    internal static void Clean(TextReader from, TextWriter to, long max)
    {
        Learn(); long n = 0;
        while (from.ReadLine() is { } l) { l = Hide(l); n += l.Length; if (n > max) { to.WriteLine("(cut here: too long)"); break; } to.WriteLine(l); }
    }
}

/// <summary>
/// The deep recorder (v0.2.5.8, the owner's wish): Windows' own Wi-Fi trace and its record of devices and drivers, beside the ordinary
/// recording. The same exe starts once more, hidden, with administrator rights, for this one job; it takes two numbers and nothing else,
/// and ends at Stop, with Velox, or after 30 minutes. What's passed on is a text without names; Windows' raw file stays on this PC.
/// </summary>
public static class Deep
{
    public const string Arg = "--wifi-deep";
    static EventWaitHandle? _stop; static Process? _p; static string _dir = ""; static string _stamp = ""; static int _ending;
    public static bool On => _p != null;
    static void Say(string s) => Dbg.Log("card", "deep recording: " + s);
    /// <summary>Written by the helper, read by everybody: a place a normal program can't have prepared for it.</summary>
    static string Shared(string stamp) => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "Velox.deep." + stamp);
    static string Name(string stamp) => @"Local\Velox.Deep." + stamp;

    // ---------------- the helper ----------------
    public static int Helper(string[] a)
    {
        if (a.Length < 3 || !int.TryParse(a[1], out var pid) || a[2].Length != 14 || !a[2].All(char.IsDigit)) return 2;
        var dir = Shared(a[2]); if (Directory.Exists(dir)) return 2;
        try
        {
            using var stop = EventWaitHandle.OpenExisting(Name(a[2])); using var mom = Process.GetProcessById(pid);
            // Users may read it, only administrators may write there.
            var acl = new System.Security.AccessControl.DirectorySecurity(); acl.SetSecurityDescriptorSddlForm("D:P(A;OICI;FA;;;SY)(A;OICI;FA;;;BA)(A;OICI;0x1200a9;;;BU)");
            System.IO.FileSystemAclExtensions.Create(new DirectoryInfo(dir), acl);
            var etl = Path.Combine(dir, "trace.etl"); var said = ""; bool ok = false;
            // capture=no: what goes over the air is never recorded, only what Windows' Wi-Fi parts say about themselves.
            string[] names = { "wireless_dbg", "scenario=wlan_dbg", "scenario=wlan" };
            for (int round = 0; round < 2 && !ok; round++)
            {
                foreach (var s in names) if (ok = Netsh(out var o, 60_000, "trace", "start", s, "capture=no", "report=disabled", "persistent=no", "maxsize=200", "filemode=circular", "overwrite=yes", "tracefile=" + etl) == 0) { said = s; break; } else said += $"{s}: {o.Trim()} | ";
                // One left over from a helper that was killed is in the way.
                if (!ok && round == 0) Netsh(out _, 120_000, "trace", "stop");
            }
            File.WriteAllText(Path.Combine(dir, "started.txt"), (ok ? "yes " : "no ") + said);
            var end = DateTime.Now.AddMinutes(31); var from = DateTime.Now;
            while (DateTime.Now < end && !mom.HasExited && !stop.WaitOne(1_000)) { }
            if (ok)
            {
                Netsh(out var so, 240_000, "trace", "stop"); File.WriteAllText(Path.Combine(dir, "stopped.txt"), so);
                if (!mom.HasExited) { Netsh(out var co, 240_000, "trace", "convert", "input=" + etl, "output=" + Path.Combine(dir, "trace.txt"), "dump=txt", "overwrite=yes"); File.WriteAllText(Path.Combine(dir, "converted.txt"), co); }
            }
            // Which devices came and went, and which drivers were installed, for the last day too: that's often the cause.
            using (var w = new StreamWriter(Path.Combine(dir, "devices.txt")))
                foreach (var (log, also) in new[] { ("Microsoft-Windows-Kernel-PnP/Configuration", ""), ("System", "Provider[@Name='Microsoft-Windows-UserPnp' or @Name='Microsoft-Windows-Kernel-PnP' or @Name='Microsoft-Windows-WLAN-AutoConfig' or @Name='BTHUSB' or @Name='Microsoft-Windows-NDIS' or @Name='Service Control Manager'] and "), ("Microsoft-Windows-WLAN-AutoConfig/Operational", ""), ("Microsoft-Windows-DeviceSetupManager/Admin", "") })
                    try { foreach (var (at, src, id, text) in WifiRec.Events(log, TimeSpan.FromHours(24), 3000, also)) w.WriteLine($"{at:yyyy-MM-dd HH:mm:ss.fff}\t{src}\t{id}\t{text}"); } catch (Exception e) { w.WriteLine($"{log}: {e.Message}"); }
            File.WriteAllText(Path.Combine(dir, "done.txt"), "done");
            for (int i = 0; i < 600 && !mom.HasExited && !stop.WaitOne(0); i++) Thread.Sleep(500);      // Velox says when it has taken everything
            return ok ? 0 : 5;
        }
        catch { return 6; }
        finally { try { Directory.Delete(dir, true); } catch { } }
    }
    static int Netsh(out string said, int ms, params string[] args)
    {
        said = "";
        try
        {
            var i = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "netsh.exe")) { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true };
            foreach (var x in args) i.ArgumentList.Add(x);
            using var p = Process.Start(i)!; var o = p.StandardOutput.ReadToEndAsync(); _ = p.StandardError.ReadToEndAsync();
            if (!p.WaitForExit(ms)) { try { p.Kill(true); } catch { } said = "no answer in time"; return 9; }
            said = o.Wait(3_000) ? o.Result : ""; return p.ExitCode;
        }
        catch (Exception e) { said = e.Message; return 9; }
    }

    // ---------------- Velox's side ----------------
    /// <summary>"" when it runs, else why not.</summary>
    public static string Begin()
    {
        if (_p != null) return "";
        _stamp = DateTime.Now.ToString("yyyyMMddHHmmss"); _dir = Shared(_stamp);
        _stop = new EventWaitHandle(false, EventResetMode.AutoReset, Name(_stamp));
        try { _p = Process.Start(new ProcessStartInfo(Environment.ProcessPath!) { UseShellExecute = true, Verb = "runas", WindowStyle = ProcessWindowStyle.Hidden, Arguments = $"{Arg} {Environment.ProcessId} {_stamp}" }); }
        catch (System.ComponentModel.Win32Exception) { }
        if (_p == null) { _stop.Dispose(); _stop = null; Say("you said no to Windows' question"); return "Windows' question was answered with no, so nothing was started."; }
        WifiRec.Begin(); var f = Path.Combine(_dir, "started.txt"); string? r = null;
        for (long t = Proto.NowMs(); r == null && Proto.NowMs() - t < 130_000 && !_p.HasExited;) { try { if (File.Exists(f)) r = File.ReadAllText(f); } catch { } Thread.Sleep(300); }
        Say("Windows' trace: " + (r ?? "the helper didn't answer"));
        if (r?.StartsWith("yes") == true) return "";
        // The list of devices and drivers comes all the same.
        return "Windows didn't start its deep trace, so this is an ordinary recording with Windows' list of devices and drivers.";
    }

    /// <summary>Ends both, takes the names out and packs them together. Returns the file.</summary>
    public static string End(bool alone = false)
    {
        if (_p is not { } p) return WifiRec.End(alone);
        if (Interlocked.Exchange(ref _ending, 1) == 1) return "";
        try
        {
            _stop?.Set(); Say("ending; Windows writes its file, that can take a few minutes");
            var plain = WifiRec.End(); var done = Path.Combine(_dir, "done.txt");
            for (long t = Proto.NowMs(); !File.Exists(done) && !p.HasExited && Proto.NowMs() - t < 600_000;) Thread.Sleep(500);
            var zip = Path.Combine(Places.Recordings, Path.GetFileName(plain).Replace("Wi-Fi.recording", "Wi-Fi.deep.recording").Replace(".txt", ".zip"));
            using (var z = new ZipArchive(File.Create(zip), ZipArchiveMode.Create))
            {
                if (File.Exists(plain)) z.CreateEntryFromFile(plain, "recording.txt");
                foreach (var (n, max) in new[] { ("trace.txt", 400_000_000L), ("devices.txt", 20_000_000L), ("started.txt", 100_000L), ("stopped.txt", 100_000L), ("converted.txt", 100_000L) })
                {
                    var src = Path.Combine(_dir, n); if (!File.Exists(src)) continue;
                    try { using var r = new StreamReader(src, true); using var w = new StreamWriter(z.CreateEntry(n, CompressionLevel.Optimal).Open()); WifiRec.Clean(r, w, max); } catch (Exception e) { Say($"{n}: {e.Message}"); }
                }
            }
            // The raw one is for Microsoft's own tools. It has names in it and can't be cleaned, so its name says so and it never goes with the logs.
            try { var raw = Path.Combine(_dir, "trace.etl"); if (File.Exists(raw)) File.Copy(raw, Path.Combine(Places.Recordings, $"raw.with.names.do.not.share.{_stamp}.etl"), true); } catch (Exception e) { Say("the raw file: " + e.Message); }
            try { File.Delete(plain); } catch { }
            _stop?.Set(); Say($"ended, {Fmt.Size(new FileInfo(zip).Length)}"); WifiRec.Tell(zip, alone); return zip;
        }
        catch (Exception e) { Say(e.ToString()); return ""; }
        finally { _p = null; _stop?.Dispose(); _stop = null; Interlocked.Exchange(ref _ending, 0); }
    }
}
