using System.Collections.Concurrent;

namespace Velox.Core;

/// <summary>
/// Bad news about a route (v0.2.5), and all of it stands here: believed for minutes, never for a day, gone at the first
/// success, and never kept over a restart. "Couldn't be asked" and "not connected yet" say nothing about a route and aren't
/// counted at all. The same as on the phone (Bad.kt).
/// </summary>
public static class Bad
{
    sealed record Mark(long At, long Until, int N, string Why);
    const long First = 10 * 60_000L, Again = 60 * 60_000L;
    static readonly ConcurrentDictionary<string, Mark> Marks = new();
    static string Key(Peer p, string route, string kind) => $"{p.Id}|{route}|{kind}|{Wlan.Current()?.Profile ?? "wired"}";
    static long _netAt;
    /// <summary>This PC's network has just changed.</summary>
    public static void NetChanged() => Interlocked.Exchange(ref _netAt, Proto.NowMs());

    /// <summary>Not the route's fault: it was never really tried.</summary>
    public static bool Unfair(Peer p, string why) => why.Length == 0 || Outcome.ByUser(why) || why == "it didn't come up" && p.Control == null
        || new[] { "weren't connected", "couldn't be asked", "no answer)", "no connection", "not reachable", "busy", "Wi-Fi is off", "another setup", "accepted", "isn't running", "stopped", "speed test", "still open", "came first", "Waiting:", "another device has" }.Any(why.Contains)
        || p.Control == null || Proto.NowMs() - Interlocked.Read(ref p.LostAt) < 10_000 || Proto.NowMs() - Interlocked.Read(ref _netAt) < 10_000;

    /// <summary>It was tried and didn't work: 10 minutes, and an hour when it happens again right after.</summary>
    public static void Failed(Peer p, string route, string why)
    {
        if (route == Wfd.Key) return;      // Auto knows nothing about it
        var k = Key(p, route, "fail"); int n = Marks.TryGetValue(k, out var old) && Proto.NowMs() - old.At < 2 * Again ? old.N + 1 : 1; long ms = n == 1 ? First : Again;
        Marks[k] = new Mark(Proto.NowMs(), Proto.NowMs() + ms, n, why);
        Dbg.Log("auto", $"{p.NameOf(route)} with {p.Name} is left out for {ms / 60_000} min ({why})");
    }
    /// <summary>It carried a file and was slower than the router: an hour.</summary>
    public static void Slow(Peer p, string route) { if (route != Wfd.Key) Marks[Key(p, route, "slow")] = new Mark(Proto.NowMs(), Proto.NowMs() + Again, 1, "it was slower than the router"); }

    /// <summary>Why Auto leaves [route] out right now, or null.</summary>
    public static string? News(Peer p, string route)
    {
        foreach (var k in new[] { "fail", "slow" })
            if (Marks.TryGetValue(Key(p, route, k), out var m) && Proto.NowMs() < m.Until) { long min = (Proto.NowMs() - m.At) / 60_000; return $"{m.Why}, {(min < 1 ? "a moment" : $"{min} min")} ago"; }
        return null;
    }
    /// <summary>It works: whatever was said against it is over.</summary>
    public static void Works(Peer p, string route) { foreach (var k in Marks.Keys) if (k.StartsWith($"{p.Id}|{route}|fail|")) Marks.TryRemove(k, out _); }
    public static void Forget(Peer p) { foreach (var k in Marks.Keys) if (k.StartsWith(p.Id + "|")) Marks.TryRemove(k, out _); }

    /// <summary>What 0.2.4 wrote down for a day or a week goes, and "5 GHz can't" with it.</summary>
    public static void WipeOld()
    {
        if (Settings.Get("bad_wiped") == "025") return;
        Settings.RemoveWhere(k => k.StartsWith("mvfail_") || k.StartsWith("mvslow_") || k.StartsWith("hs5fail_")); Settings.Set("bad_wiped", "025");
        Dbg.Log("start", "old marks against routes removed");
    }
}
