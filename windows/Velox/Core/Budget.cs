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
    static readonly System.Collections.Concurrent.BlockingCollection<string> Disk = new();
    static string Dir => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Velox", "logs");
    static int _started;

    /// <summary>Reads what earlier runs wrote (today and yesterday, the last ~1500 lines) and starts the file writer.</summary>
    public static void Load()
    {
        if (Interlocked.Exchange(ref _started, 1) == 1) return;
        try
        {
            Directory.CreateDirectory(Dir);
            foreach (var f in Directory.GetFiles(Dir, "vlx-*.log"))
                if (DateTime.Now - File.GetLastWriteTime(f) > TimeSpan.FromHours(26)) try { File.Delete(f); } catch { }
            var today = $"vlx-{DateTime.Now:yyyyMMdd}.log";
            var old = Directory.GetFiles(Dir, "vlx-*.log").OrderBy(f => f)
                .SelectMany(f => File.ReadAllLines(f).Select(l => (Path.GetFileName(f) == today ? "" : Path.GetFileName(f).Substring(4, 8) + " ") + l)).ToList();
            lock (Lines)
            {
                var now = Lines.ToList(); Lines.Clear();
                foreach (var l in old.Skip(Math.Max(0, old.Count - 1500))) Lines.AddLast(l);
                if (old.Count > 0) Lines.AddLast($"{DateTime.Now:HH:mm:ss.fff} [log] ──── Velox started again (lines above are from before) ────");
                foreach (var l in now) Lines.AddLast(l);
                while (Lines.Count > 3000) Lines.RemoveFirst();
            }
        }
        catch { }
        new Thread(() =>
        {
            foreach (var l in Disk.GetConsumingEnumerable())
                try { File.AppendAllText(Path.Combine(Dir, $"vlx-{DateTime.Now:yyyyMMdd}.log"), l + "\n"); } catch { }
        }) { IsBackground = true, Name = "log-file" }.Start();
    }

    public static void Log(string tag, string msg)
    {
        var l = $"{DateTime.Now:HH:mm:ss.fff} [{tag}] {msg}";
        lock (Lines) { Lines.AddLast(l); while (Lines.Count > 3000) Lines.RemoveFirst(); }
        try { Disk.Add(l); } catch { }
    }

    public static string Text()
    {
        var sb = new StringBuilder();
        sb.AppendLine($"Velox {Proto.Version} · {Environment.MachineName} · {Environment.OSVersion}");
        try
        {
            foreach (var ni in System.Net.NetworkInformation.NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != System.Net.NetworkInformation.OperationalStatus.Up) continue;
                var v4 = ni.GetIPProperties().UnicastAddresses.Where(a => a.Address.AddressFamily == System.Net.Sockets.AddressFamily.InterNetwork).Select(a => a.Address.ToString());
                sb.AppendLine($"{ni.Name} ({ni.NetworkInterfaceType}): {string.Join("/", v4)}");
            }
        }
        catch { }
        sb.AppendLine();
        lock (Lines) foreach (var l in Lines) sb.AppendLine(l);
        return sb.ToString();
    }
}
