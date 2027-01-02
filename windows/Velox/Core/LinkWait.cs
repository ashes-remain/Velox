namespace Velox.Core;

/// <summary>
/// After a route was set up for a test (v0.2.5.8: the reason written down, asked for by ChatGPT). Setting up runs to its end before this is asked:
/// <c>active</c> means "it's up", and anything else means "it failed". So this never waits for a link to come up (that would add 20 s to every
/// real failure); it only gives the connection a moment to arrive on a link that is up already.
/// </summary>
public static class LinkWait
{
    public static bool Up(bool router, Func<bool> arrived, Func<bool> active, Func<long> clock, Action<int> sleep, int ms = 20_000)
    {
        for (long end = clock() + ms; clock() < end && !arrived() && (router || active());) sleep(200);
        return router ? arrived() : active();
    }
}
