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
    static long _end = long.MaxValue, _stepEnd = long.MaxValue;
    static volatile bool _stopped;
    static readonly ConcurrentBag<Action> Cleanups = new();

    public static bool Stopped => _stopped;
    public static bool Active => Interlocked.Read(ref _end) != long.MaxValue;

    public static void Start(long ms) { _stopped = false; Interlocked.Exchange(ref _end, Proto.NowMs() + ms); Interlocked.Exchange(ref _stepEnd, long.MaxValue); Cleanups.Clear(); }
    public static void Finish() { _stopped = false; Interlocked.Exchange(ref _end, long.MaxValue); Interlocked.Exchange(ref _stepEnd, long.MaxValue); Cleanups.Clear(); }

    /// <summary>Runs <paramref name="f"/> with at most <paramref name="ms"/> of the run; the next step can't be eaten into.</summary>
    public static T Step<T>(long ms, Func<T> f)
    {
        long prev = Interlocked.Read(ref _stepEnd);
        // A step inside a step never outlasts it.
        Interlocked.Exchange(ref _stepEnd, Math.Min(Math.Min(Interlocked.Read(ref _end), prev), Proto.NowMs() + ms));
        try { return f(); } finally { Interlocked.Exchange(ref _stepEnd, prev); }
    }

    public static long Left()
    {
        if (_stopped) return 0;
        long e = Math.Min(Interlocked.Read(ref _end), Interlocked.Read(ref _stepEnd));
        return e == long.MaxValue ? long.MaxValue / 4 : Math.Max(0, e - Proto.NowMs());
    }
    public static bool Over => _stopped || Left() <= 0;
    public static void Check() { if (_stopped) throw new OutOfTimeException("stopped"); if (Left() <= 0) throw new OutOfTimeException("not in time"); }

    /// <summary>Caps a timeout to what's left.</summary>
    public static int Cap(int ms) => (int)Math.Max(0, Math.Min(ms, Left()));

    public static void OnStop(Action a) { if (Active) Cleanups.Add(a); }

    public static void Stop()
    {
        _stopped = true;
        Dbg.Log("budget", "Stop pressed");
        while (Cleanups.TryTake(out var a)) try { a(); } catch { }
    }

    public static void Sleep(int ms)
    {
        long until = Proto.NowMs() + Cap(ms);
        while (Proto.NowMs() < until && !_stopped) Thread.Sleep((int)Math.Clamp(until - Proto.NowMs(), 1, 200));
    }

    /// <summary>Waits for a task up to <paramref name="ms"/> (capped), in slices so Stop is immediate.</summary>
    public static bool WaitTask(Task t, int ms)
    {
        long until = Proto.NowMs() + Cap(ms);
        while (!_stopped)
        {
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

    public static void Log(string tag, string msg)
    {
        var l = $"{DateTime.Now:HH:mm:ss.fff} [{tag}] {msg}";
        lock (Lines) { Lines.AddLast(l); while (Lines.Count > 1500) Lines.RemoveFirst(); }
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
