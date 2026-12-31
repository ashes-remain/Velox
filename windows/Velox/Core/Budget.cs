using System.Collections.Concurrent;
using System.Text;

namespace Velox.Core;

/// <summary>Thrown when Stop was pressed or the time budget ran out.</summary>
public sealed class OutOfTimeException : Exception { public OutOfTimeException(string m) : base(m) { } }

/// <summary>
/// One clock for route setups and tests (same rules as the Android app). A test sets a hard end for the whole run
/// (90 s) and a share for each step; every wait goes through <see cref="Cap"/> / <see cref="WaitTask"/> /
/// <see cref="Sleep"/>, which give up as soon as the share ends or Stop is pressed. Outside a test there is no limit.
/// </summary>
public static class Budget
{
    // Each run belongs to the code that started it and what it starts (threads and tasks): a transfer running
    // beside a test, or a message arriving meanwhile, is never cut short by the test's clock.
    sealed class RunState
    {
        public RunState(long end) { End = end; StepEnd = end; }
        public long End;
        public long StepEnd;
        public volatile bool Stopped, Done;
        /// <summary>v0.2.0 deep tests: gives up only after this long with nothing happening (0: no such rule).</summary>
        public long IdleMs, LastProgress = Proto.NowMs();
        public readonly ConcurrentBag<Action> Cleanups = new();
    }
    static readonly AsyncLocal<RunState?> Cur = new();
    static readonly ConcurrentDictionary<RunState, byte> Runs = new();
    static RunState? R => Cur.Value is { Done: false } r ? r : null;

    public static bool Stopped => R?.Stopped == true;
    public static bool Active => R != null;
    /// <summary>Any setup or test at all is running (a forgotten one stops counting 30 s after its end).</summary>
    public static bool AnyActive => Runs.Keys.Any(r => !r.Done && !r.Stopped && Proto.NowMs() < Interlocked.Read(ref r.End) + 30_000);

    public static void Start(long ms) { var r = new RunState(Proto.NowMs() + ms); Cur.Value = r; Runs[r] = 0; }
    public static void Finish() { if (Cur.Value is { } r) { r.Done = true; r.Cleanups.Clear(); Runs.TryRemove(r, out _); } Cur.Value = null; }

    /// <summary>Runs <paramref name="f"/> with at most <paramref name="ms"/> of the run; the next step can't be eaten into.</summary>
    public static T Step<T>(long ms, Func<T> f)
    {
        var r = R;
        if (r == null) return f();
        long prev = Interlocked.Read(ref r.StepEnd);
        // A step inside a step never outlasts it.
        Interlocked.Exchange(ref r.StepEnd, Math.Min(Math.Min(r.End, prev), Proto.NowMs() + ms));
        try { return f(); } finally { Interlocked.Exchange(ref r.StepEnd, prev); }
    }

    public static long Left()
    {
        var r = R;
        if (r == null) return long.MaxValue / 4;
        if (r.Stopped) return 0;
        long e = Math.Min(r.End, Interlocked.Read(ref r.StepEnd));
        if (r.IdleMs > 0) e = Math.Min(e, Interlocked.Read(ref r.LastProgress) + r.IdleMs);
        return Math.Max(0, e - Proto.NowMs());
    }
    public static bool Over => Stopped || Left() <= 0;
    /// <summary>Ran out because nothing happened for the idle time (not the hard limit).</summary>
    public static bool Stalled { get { var r = R; return r != null && r.IdleMs > 0 && Proto.NowMs() - Interlocked.Read(ref r.LastProgress) >= r.IdleMs; } }
    public static void Check() { if (Stopped) throw new OutOfTimeException("stopped"); if (Left() <= 0) throw new OutOfTimeException(Stalled ? "stalled" : "not in time"); }

    /// <summary>This run waits while something keeps happening and gives up after <paramref name="ms"/> of silence.</summary>
    public static void Idle(long ms) { if (R is { } r) { r.IdleMs = ms; Interlocked.Exchange(ref r.LastProgress, Proto.NowMs()); } }

    /// <summary>Something happened (a log line, bytes moving, a prompt still open): the idle clock starts again.</summary>
    public static void Progress() { long t = Proto.NowMs(); foreach (var r in Runs.Keys) Interlocked.Exchange(ref r.LastProgress, t); }

    /// <summary>Caps a timeout to what's left.</summary>
    public static int Cap(int ms) => (int)Math.Max(0, Math.Min(ms, Left()));

    public static void OnStop(Action a) { R?.Cleanups.Add(a); }

    /// <summary>The current run, to stop it from elsewhere (a "Choose another route" tap).</summary>
    public static object? Handle => R;
    public static void StopRun(object? h)
    {
        if (h is not RunState r) return;
        r.Stopped = true;
        while (r.Cleanups.TryTake(out var a)) try { a(); } catch { }
    }

    /// <summary>The Stop button: stops every run going on.</summary>
    public static void Stop()
    {
        Dbg.Log("budget", "Stop pressed");
        foreach (var r in Runs.Keys)
        {
            r.Stopped = true;
            while (r.Cleanups.TryTake(out var a)) try { a(); } catch { }
        }
    }

    /// <summary>
    /// v0.2.1: waiting for the user (the phone's join pop-up) is never on the clock: every run keeps at least 30 s
    /// ahead and every wait in progress stretches while it's held.
    /// </summary>
    static long _heldUntil;
    public static void Hold()
    {
        long t = Proto.NowMs();
        Interlocked.Exchange(ref _heldUntil, t + 2500);
        foreach (var r in Runs.Keys)
        {
            if (r.End < t + 30_000) r.End = t + 30_000;
            if (Interlocked.Read(ref r.StepEnd) < t + 30_000) Interlocked.Exchange(ref r.StepEnd, t + 30_000);
            Interlocked.Exchange(ref r.LastProgress, t);
        }
    }
    static bool Held => Proto.NowMs() < Interlocked.Read(ref _heldUntil);

    public static void Sleep(int ms)
    {
        long until = Proto.NowMs() + Cap(ms);
        while ((Proto.NowMs() < until || Held) && !Stopped) Thread.Sleep((int)Math.Clamp(until - Proto.NowMs(), 1, 200));
    }

    /// <summary>Waits for a task up to <paramref name="ms"/> (capped), in slices so Stop is immediate.</summary>
    public static bool WaitTask(Task t, int ms)
    {
        long until = Proto.NowMs() + Cap(ms);
        while (!Stopped)
        {
            if (Held) until = Math.Max(until, Proto.NowMs() + 1000);
            long slice = Math.Min(200, until - Proto.NowMs());
            if (slice <= 0) return t.IsCompleted;
            try { if (t.Wait((int)slice)) return true; } catch { return true; }
        }
        return false;
    }

    /// <summary>Runs a blocking call in the background and waits for it within the budget (false: not in time).</summary>
    public static bool RunWithin(Func<bool> f, int ms)
    {
        var t = Task.Run(f);
        return WaitTask(t, ms) && t.Status == TaskStatus.RanToCompletion && t.Result;
    }
}

/// <summary>What Velox did, step by step: "More → Copy debug log" puts it on the clipboard.</summary>
public static class Dbg
{
    static readonly LinkedList<string> Lines = new();
    /// <summary>v0.2.0: also written to a file per day (kept for a day), so it survives restarts, Quit and updates.</summary>
    static readonly System.Collections.Concurrent.BlockingCollection<object> Disk = new();
    static string Dir => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Velox", "logs");
    static int _started;

    /// <summary>
    /// Which device this work is about (v0.2.4): tasks and threads started from it inherit it, so nobody has to say it at
    /// every line. It stands at the end of the line in the file (" @1a2b3c4d") and never in what's copied.
    /// </summary>
    static readonly AsyncLocal<string?> About = new();
    public static void With(Peer? p) => About.Value = p == null || p.Id.StartsWith("bt-") ? null : Id8(p);
    public static string Id8(Peer p) { var s = p.Id.Replace("-", ""); return s.Length > 8 ? s[..8] : s; }
    static readonly System.Text.RegularExpressions.Regex Mark = new(" @([0-9a-f]{8})$");
    public static string Whose(string l) => Mark.Match(l) is { Success: true } m ? m.Groups[1].Value : "";
    public static string Plain(string l) => Mark.Replace(l, "");

    /// <summary>Starts the file writer, marks the start, and drops what's older than a day.</summary>
    public static void Load()
    {
        if (Interlocked.Exchange(ref _started, 1) == 1) return;
        try
        {
            Directory.CreateDirectory(Dir);
            foreach (var f in Directory.GetFiles(Dir, "vlx-*.log"))
                if (DateTime.Now - File.GetLastWriteTime(f) > TimeSpan.FromHours(26)) try { File.Delete(f); } catch { }
            var vf = Path.Combine(Dir, "version.txt"); var was = File.Exists(vf) ? File.ReadAllText(vf).Trim() : "";
            if (was != Proto.Version) File.WriteAllText(vf, Proto.Version);
            if (Directory.GetFiles(Dir, "vlx-*.log").Any(f => new FileInfo(f).Length > 0))
                File.AppendAllText(Path.Combine(Dir, $"vlx-{DateTime.Now:yyyyMMdd}.log"), $"{DateTime.Now:HH:mm:ss.fff} [log] ──── {(was.Length > 0 && was != Proto.Version ? $"Updated from Velox {was} to {Proto.Version}" : $"Velox {Proto.Version} started again")} (lines above are from before) ────\n");
        }
        catch { }
        new Thread(() =>
        {
            foreach (var x in Disk.GetConsumingEnumerable())
                if (x is ManualResetEventSlim done) done.Set();
                else try { File.AppendAllText(Path.Combine(Dir, $"vlx-{DateTime.Now:yyyyMMdd}.log"), x + "\n"); } catch { }
        }) { IsBackground = true, Name = "log-file" }.Start();
    }

    public static void Log(string tag, string msg)
    {
        var l = $"{DateTime.Now:HH:mm:ss.fff} [{tag}] {msg}" + (About.Value is { } who && !msg.Contains('\n') ? " @" + who : "");
        lock (Lines) { Lines.AddLast(l); while (Lines.Count > 3000) Lines.RemoveFirst(); }
        try { Disk.Add(l); } catch { }
        WifiRec.Mark(tag, msg);
    }

    /// <summary>Every line kept, oldest first, from the files. Lines of another day start with it.</summary>
    public static List<(DateTime at, string text)> All()
    {
        try { using var done = new ManualResetEventSlim(); Disk.Add(done); done.Wait(3000); } catch { }
        var res = new List<(DateTime, string)>(); var last = DateTime.MinValue;
        try
        {
            foreach (var f in Directory.GetFiles(Dir, "vlx-*.log").OrderBy(x => x))
            {
                var ds = Path.GetFileName(f).Substring(4, 8); if (!DateTime.TryParseExact(ds, "yyyyMMdd", null, System.Globalization.DateTimeStyles.None, out var day)) continue;
                using var fs = new FileStream(f, FileMode.Open, FileAccess.Read, FileShare.ReadWrite); using var r = new StreamReader(fs);
                while (r.ReadLine() is { } l)
                {
                    if (l.Length > 12 && l[2] == ':' && l[5] == ':' && TimeSpan.TryParseExact(l[..12], @"hh\:mm\:ss\.fff", null, out var ts)) last = day + ts;
                    res.Add((last, (day == DateTime.Today ? "" : ds + " ") + l));
                }
            }
        }
        catch { }
        return res;
    }

    /// <summary>What stands on top of every log: this PC, its adapters and what's switched on.</summary>
    public static string Head()
    {
        var sb = new StringBuilder();
        sb.AppendLine($"Velox {Proto.Version} · {Environment.MachineName} · {Environment.OSVersion}");
        var w = Wlan.Current();
        sb.AppendLine($"Wi-Fi: {(!Wlan.HasWifi() ? "no adapter" : Hotspot.RadioOff() ? "off" : w == null ? "not on a network" : $"{w.Profile.Replace("Velox · ", "")} · channel {w.Channel} · {Fmt.Link(w.RxMbps)}")} · {Beacon.Status}");
        try
        {
            foreach (var ni in System.Net.NetworkInformation.NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != System.Net.NetworkInformation.OperationalStatus.Up) continue;
                var ip = ni.GetIPProperties(); var gw = ip.GatewayAddresses.Select(g => g.Address.ToString()).FirstOrDefault(g => g.Contains('.') && g != "0.0.0.0");
                var v4 = ip.UnicastAddresses.Where(a => a.Address.AddressFamily == System.Net.Sockets.AddressFamily.InterNetwork).Select(a => a.Address.ToString()).ToList();
                if (v4.Count > 0 && !v4[0].StartsWith("127.")) sb.AppendLine($"{ni.Name} ({ni.NetworkInterfaceType}): {string.Join("/", v4)}{(gw != null ? " · router " + gw : "")}");
            }
        }
        catch { }
        return sb.ToString().Replace("\r\n", "\n");
    }
}

/// <summary>A PC on battery (v0.2.4): one row an hour in the log. Windows tells the charge, not a share per app.</summary>
public static class Battery
{
    [System.Runtime.InteropServices.StructLayout(System.Runtime.InteropServices.LayoutKind.Sequential)]
    struct Status { public byte Ac, Flag, Percent, Saver; public int Left, Full; }
    [System.Runtime.InteropServices.DllImport("kernel32.dll")] static extern bool GetSystemPowerStatus(out Status s);
    static long _from; static int _pct0; static int _offMin, _fileMin;
    static readonly object L = new();

    public static void Start()
    {
        if (!GetSystemPowerStatus(out var s) || (s.Flag & 128) != 0 || s.Percent > 100) return;      // no battery here
        _from = Proto.NowMs(); _pct0 = s.Percent;
        Node.Bg(() =>
        {
            while (true)
            {
                Thread.Sleep(60_000);
                if (!GetSystemPowerStatus(out var n)) continue;
                lock (L) { if (n.Ac == 0) _offMin++; if (Volatile.Read(ref Node.ActiveBulk) > 0) _fileMin++; }
                if (Proto.NowMs() - _from >= 3_600_000) Row();
            }
        }, "battery");
    }
    /// <summary>A log is being copied, or Velox closes: the hour that's running is written down too, as far as it is.</summary>
    public static void SoFar() { if (_from > 0 && Proto.NowMs() - _from > 5 * 60_000) Row(); }
    /// <summary>This PC's Wi-Fi link and battery in a few words, for the log (v0.2.5.4).</summary>
    public static string Shape()
    {
        var l = new List<string>();
        if (Wlan.Current() is { } w) l.Add($"Wi-Fi link {w.RxMbps / 8} MB/s, channel {w.Channel}");
        if (GetSystemPowerStatus(out var s) && (s.Flag & 128) == 0 && s.Percent <= 100) l.Add($"battery {s.Percent} %{(s.Ac == 1 ? ", charging" : "")}{(s.Saver == 1 ? ", power saving on" : "")}");
        return l.Count == 0 ? "on a cable, no battery" : string.Join(", ", l);
    }
    static void Row()
    {
        if (!GetSystemPowerStatus(out var s)) return;
        lock (L)
        {
            long min = (Proto.NowMs() - _from) / 60_000;
            Dbg.Log("battery", $"last {(min is >= 58 and <= 65 ? "hour" : min + " min")}: battery {_pct0} % → {s.Percent} %, unplugged {_offMin} min, files {_fileMin} min");
            _from = Proto.NowMs(); _pct0 = s.Percent; _offMin = 0; _fileMin = 0;
        }
    }
}
