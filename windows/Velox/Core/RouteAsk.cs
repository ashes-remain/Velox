using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>One choice in the "manual route failed" question.</summary>
public sealed class RouteAskOption
{
    public RouteAskOption(string key, string label, string detail, bool enabled, bool star)
    { Key = key; Label = label; Detail = detail; Enabled = enabled; Star = star; }
    public string Key { get; }
    public string Label { get; }
    public string Detail { get; }
    public bool Enabled { get; }
    public bool Star { get; }
    public string Shown => (Star ? "⭐ " : "") + Label;
    public bool HasDetail => Detail.Length > 0;
}

/// <summary>A question in the chat: the route you picked can't be set up, so what now? Nothing is sent until you answer.</summary>
public sealed class RouteAskItem : EventItem
{
    public RouteAskItem(string text, List<RouteAskOption> options) { Text = text; Options = options; }
    public string Text { get; }
    public List<RouteAskOption> Options { get; }
    public readonly TaskCompletionSource<string> Answer = new(TaskCreationOptions.RunContinuationsAsynchronously);
}

/// <summary>The picked route is being set up: a live line with the seconds, and "Choose another route".</summary>
public sealed class SetupItem : EventItem
{
    string _text = "";
    public string Text { get => _text; set { _text = value; Ui.Run(() => On()); } }
    public volatile bool Skipped;
}

/// <summary>
/// The golden rule: a route picked by hand is obeyed. When it truly can't be set up, Velox asks (the other two routes
/// with their last speeds, a speed test, try again, or cancel) and sends nothing until you answer. The answer counts
/// for this transfer only: the next one tries your route again.
/// </summary>
public static class RouteAsk
{
    const double GoodNow = 280;   // Mbit/s = 35 MB/s: a link this fast is a fine place to stay

    static string Age(long at)
    {
        if (at <= 0) return "";
        var m = (Proto.NowMs() - at) / 60_000;
        return m < 1 ? "just now" : m < 60 ? $"{m} min ago" : m < 48 * 60 ? $"{m / 60} h ago" : $"{m / 1440} days ago";
    }

    /// <summary>The question for [failed] (a route that couldn't be set up), as text plus choices.</summary>
    public static (string text, List<RouteAskOption> options) Build(Peer p, string failed, long bytes)
    {
        var sum = RouteSwitch.Summary(p);
        (double mbps, long at)? Last(string r)
        {
            var x = sum.FirstOrDefault(s => s.route == r);
            return x.route == null || x.mbps <= 0 || !x.ok ? null : (x.mbps, x.at);
        }
        bool connected = p.Control != null;
        string? Unavailable(string r) => r switch
        {
            "router" => RouteSwitch.HasRouterNow(p) ? null : "no shared router right now",
            "direct" => !Wlan.HasWifi() ? "this PC has no Wi-Fi" : !connected ? "not connected to this phone" : null,
            "hotspot" => !connected ? "not connected to this phone" : null,
            _ => null
        };
        var others = new[] { "router", "direct", "hotspot" }.Where(r => r != failed).ToList();

        // ⭐ The suggestion: stay on the current link if it's fast; else the fastest recorded route (or the router);
        // with no records at all, the router, or a speed test for a big job (over 1 GB).
        string? star = null;
        var cur = p.Route;
        if (others.Contains(cur) && Unavailable(cur) == null && Last(cur) is { } c && c.mbps >= GoodNow) star = cur;
        star ??= others.Where(r => Unavailable(r) == null && Last(r) != null).OrderByDescending(r => Last(r)!.Value.mbps).FirstOrDefault();
        bool anyRecord = others.Any(r => Last(r) != null);
        if (star == null && !anyRecord && bytes > (1L << 30) && connected) star = "test";
        if (star == null && Unavailable("router") == null) star = "router";

        var opts = new List<RouteAskOption>();
        foreach (var r in others)
        {
            var why = Unavailable(r);
            var detail = why ?? (Last(r) is { } l ? $"last {Fmt.MB(l.mbps)} · {Age(l.at)}" : "not tested yet");
            opts.Add(new RouteAskOption(r, Race.Label(r), detail, why == null, star == r));
        }
        opts.Add(new RouteAskOption("test", "Run a speed test", connected ? "then use the fastest" : "not connected to this phone", connected, star == "test"));
        opts.Add(new RouteAskOption("retry", $"Try {Race.Label(failed)} again", "", true, false));
        opts.Add(new RouteAskOption("cancel", "Cancel", "", true, false));
        var fail = RouteSwitch.LastFail;
        var text = $"Couldn't set up {Race.Label(failed)}, the route you picked{(fail.Length > 0 ? $": {fail}" : "")}. Nothing is sent until you choose; what you choose becomes your route.";
        return (text, opts);
    }

    public static JsonObject ToJson(string failed, string text, List<RouteAskOption> opts)
    {
        var arr = new JsonArray();
        foreach (var o in opts)
            arr.Add(Proto.Obj(("key", o.Key), ("label", o.Label), ("detail", o.Detail), ("enabled", o.Enabled), ("star", o.Star)));
        return Proto.Obj(("t", "route_ask"), ("failed", failed), ("text", text), ("options", arr));
    }

    /// <summary>Asks on this PC (it's the sender) and waits for the answer. Stop or closing counts as Cancel.</summary>
    public static string AskHere(Peer p, string failed, long bytes)
    {
        var (text, opts) = Build(p, failed, bytes);
        var item = new RouteAskItem(text, opts);
        p.Add(item);
        Node.Say($"{p.Name}: {Race.Label(failed)} couldn't be set up; waiting for your choice");
        string choice;
        try { choice = item.Answer.Task.GetAwaiter().GetResult(); }
        finally { p.Remove(item); }
        Dbg.Log("route", $"manual {failed} failed; you picked {choice}");
        return choice;
    }

    /// <summary>Waiting longer than this for the picked route opens the question by itself.</summary>
    public const int SetupMs = 15_000;

    /// <summary>
    /// Sets up the route you picked, with a live card ("Setting up Wi-Fi Direct… 8 s", "Choose another route").
    /// True if it's up. False: it failed, took more than 15 s, or you chose another route; the question comes next.
    /// While the phone shows the Wi-Fi pop-up, it waits for you instead (you're the one answering there).
    /// </summary>
    public static bool BuildLive(Peer p, bool sending, string? first = null)
    {
        var route = p.ManualRoute;
        if (route == null || route == "router" || p.ActiveRoute == route) return RouteSwitch.BuildManual(p, sending);
        var label = Race.Label(route);
        var item = new SetupItem { Text = first ?? $"Setting up {label}…" };
        p.Add(item);
        object? run = null;
        var t = Task.Run(() =>
        {
            Budget.Start(60_000);
            run = Budget.Handle;
            try { return RouteSwitch.BuildManual(p, sending); }
            catch (Exception e) { Dbg.Log("route", "setup: " + e.Message); return false; }
            finally { Budget.Finish(); }
        });
        var start = Proto.NowMs();
        try
        {
            while (!t.Wait(500))
            {
                long s = (Proto.NowMs() - start) / 1000;
                bool popup = RouteSwitch.PhoneAsking(p);
                item.Text = popup ? $"Setting up {label}: waiting for you to join on {p.Name}… {s} s" : $"{first ?? $"Setting up {label}…"} {s} s";
                if (item.Skipped || (!popup && Proto.NowMs() - start > SetupMs))
                {
                    Dbg.Log("route", item.Skipped ? $"you chose another route while {label} was being set up" : $"{label} isn't up after {SetupMs / 1000} s: asking");
                    Budget.StopRun(run);
                    t.Wait(15_000);
                    if (p.ActiveRoute != null && p.ActiveRoute != route) RouteSwitch.Deactivate(p);
                    return p.ActiveRoute == route;
                }
            }
            return t.Result;
        }
        finally { p.Remove(item); }
    }

    /// <summary>The user answered on this PC.</summary>
    public static void Answer(RouteAskItem item, string key) => item.Answer.TrySetResult(key);

    /// <summary>
    /// Does what was chosen: "up" (a fast route is active), "router" (send over the router), "retry" (try the
    /// picked route again) or "failed" (that choice couldn't be set up either: ask again). Throws
    /// OperationCanceledException for Cancel.
    /// </summary>
    public static string Apply(Peer p, string choice, bool sending)
    {
        switch (choice)
        {
            case "cancel": throw new OperationCanceledException("cancelled: the route you picked couldn't be set up");
            case "retry": return "retry";
            case "router":
                if (p.ActiveRoute != null) RouteSwitch.Deactivate(p);
                Pick(p, "router");
                p.Add(new InfoItem("Route: Router (your pick)"));
                return "router";
            case "test":
            {
                p.Add(new InfoItem("Running a speed test, then using the fastest route…"));
                Race.Run(p);
                var best = RouteSwitch.Summary(p).Where(x => x.ok && x.mbps > 0 && Proto.NowMs() - x.at < 5 * 60_000)
                    .OrderByDescending(x => x.mbps).FirstOrDefault();
                if (best.route == null || best.route == "router")
                {
                    if (p.ActiveRoute != null) RouteSwitch.Deactivate(p);
                    Pick(p, "router");
                    p.Add(new InfoItem("The router won: Route: Router (your pick)"));
                    return "router";
                }
                return Switch(p, best.route, sending);
            }
            default: return Switch(p, choice, sending);
        }
    }

    static string Switch(Peer p, string route, bool sending)
    {
        bool ok = RouteSwitch.SwitchNow(p, route, sending);
        if (ok) Pick(p, route);
        p.Add(new InfoItem(ok ? $"Route: {Race.Label(route)} (your pick)" : $"{Race.Label(route)} couldn't be set up either"));
        return ok ? "up" : "failed";
    }

    /// <summary>
    /// What you chose becomes your pick (the route menu on both devices shows it): the menu never shows one route
    /// while Velox uses another.
    /// </summary>
    static void Pick(Peer p, string route)
    {
        if (p.ManualRoute == null) return;          // Auto stays Auto (a mid-transfer switch you agreed to)
        p.ManualRoute = route;
        Node.Publish();
    }
}
