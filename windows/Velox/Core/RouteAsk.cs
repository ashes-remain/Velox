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

/// <summary>A route being set up: what it's doing, a countdown bar, and Skip.</summary>
public sealed class SetupItem : EventItem
{
    string _text = "", _left = "";
    double _pct;
    bool _bar = true;
    public string Text { get => _text; set { if (_text == value) return; _text = value; Ui.Run(() => On()); } }
    public string Left { get => _left; set { if (_left == value) return; _left = value; Ui.Run(() => On()); } }
    public double Percent { get => _pct; set { _pct = value; Ui.Run(() => On()); } }
    public bool ShowBar { get => _bar; set { if (_bar == value) return; _bar = value; Ui.Run(() => On()); } }
    /// <summary>The button's word: Skip for a setup, Keep open for the closing heads-up.</summary>
    public string Button { get; init; } = "Skip";
    public volatile bool Skipped;
}

/// <summary>
/// A route being set up again after it dropped, with a card that says what it's doing. (Before v0.2.3 a route that
/// couldn't be set up asked what to do and held the file; now the file goes on by itself, see <see cref="Mover"/>.)
/// </summary>
public static class RouteAsk
{
    /// <summary>A route is being set up for [p] right now.</summary>
    public static bool Setting(Peer p) => Running.ContainsKey(p.Id) || p.Switching.Length > 0;

    /// <summary>The longest a setup may take before it's skipped (the countdown), per route.</summary>
    public static int LimitMs(string route) => route == Wfd.Key ? 170_000 : route == "hotspot" ? 30_000 : 20_000;

    static readonly System.Collections.Concurrent.ConcurrentDictionary<string, (object? run, Task<bool> t)> Running = new();

    /// <summary>Your choice wins: stops a setup still running for [p] (a reconnect, say) and waits for it to end.</summary>
    public static void StopSetup(Peer p)
    {
        if (!Running.TryGetValue(p.Id, out var r)) return;
        Dbg.Log("route", "your choice stops the setup still running");
        Budget.StopRun(r.run);
        try { r.t.Wait(10_000); } catch { }
    }

    /// <summary>Sets up the route you picked with the countdown card; false: it failed or was skipped (the question comes next).</summary>
    public static bool BuildLive(Peer p, bool sending, string? first = null)
    {
        var route = p.ManualRoute;
        if (route == null || route == "router" || p.ActiveRoute == route) return RouteSwitch.BuildManual(p, sending);
        return Live(p, route, () => RouteSwitch.BuildManual(p, sending), auto: false, first: first);
    }

    /// <summary>
    /// Runs a route setup with a countdown card: what it's doing, a bar that fills up to the time limit, and Skip.
    /// At 0, or on Skip, the setup stops: your chosen route then asks you; Auto goes on to its next route. While the
    /// phone shows its Wi-Fi pop-up, the countdown waits (you're the one answering). [onPhone]: the phone is the
    /// sender, so the card shows there (route_setup / route_step) and its Skip comes back as route_skip.
    /// </summary>
    public static bool Live(Peer p, string route, Func<bool> work, bool auto, bool onPhone = false, string? first = null)
    {
        var label = p.NameOf(route);
        int limit = LimitMs(route);
        var title = first ?? (auto ? $"Switching to {label}" : $"Setting up {label}");
        SetupItem? item = null;
        if (onPhone) { RouteSwitch.TakeSkip(p); Node.Send(p, Proto.Obj(("t", "route_setup"), ("route", route), ("ms", limit), ("auto", auto), ("title", title))); }
        else { item = new SetupItem { Text = title + "…", Left = $"{limit / 1000} s" }; p.Add(item); }
        RouteSwitch.Step = "";
        // You switched this PC's Wi-Fi off while this route was chosen: 5 s to Skip, then Velox turns it back on.
        if (!auto && route is "direct" or "hotspot" && Hotspot.RadioOff())
        {
            if (!WifiOffCountdown(p, item, onPhone, title)) { Finish(); return false; }
        }
        object? run = null;
        using var ready = new ManualResetEventSlim();
        var t = Task.Run(() =>
        {
            Budget.Start(240_000); run = Budget.Handle; ready.Set();
            try { return work(); }
            catch (Exception e) { Dbg.Log("route", "setup: " + e.Message); return false; }
            finally { Budget.Finish(); }
        });
        ready.Wait(2000);
        Running[p.Id] = (run, t);
        long used = 0, last = Proto.NowMs(), sent = 0;
        try
        {
            while (!t.Wait(250))
            {
                long now = Proto.NowMs();
                bool popup = RouteSwitch.PhoneAsking(p);
                // The countdown waits while you answer the pop-up, and while Windows turns the Wi-Fi on.
                if (!popup && !RouteSwitch.Step.Contains("Wi-Fi on") && !RouteSwitch.Step.StartsWith("checking this PC")) used += now - last;
                last = now;
                long left = Math.Max(0, limit - used);
                var step = RouteSwitch.Step;
                var text = popup ? $"{title}: waiting for you to join on {p.Name}" : step.Length > 0 ? $"{title} · {step}…" : $"{title}…";
                if (item != null)
                {
                    item.Text = text; item.ShowBar = !popup;
                    item.Left = popup ? "" : $"{(left + 999) / 1000} s";
                    item.Percent = 100.0 * used / limit;
                }
                else if (now - sent >= 1000)
                {
                    sent = now;
                    Node.Send(p, Proto.Obj(("t", "route_step"), ("text", text), ("left", left), ("ms", limit), ("popup", popup)));
                }
                bool skip = item?.Skipped == true || (onPhone && RouteSwitch.TakeSkip(p));
                if (skip || left <= 0)
                {
                    Dbg.Log("route", skip ? $"Skip: {label} setup stopped" : $"{label} isn't up after {limit / 1000} s: skipping");
                    if (auto) Node.Say(skip ? $"Skipped {label}" : $"{label} took too long; moving on");
                    Budget.StopRun(run);
                    try { t.Wait(15_000); } catch { }
                    if (p.ActiveRoute != null && p.ActiveRoute != route) RouteSwitch.Deactivate(p);
                    // The phone may finish creating its group just after: tell it to close it (no leftovers).
                    if (p.ActiveRoute != route && route == "direct")
                        Node.Bg(() => { Thread.Sleep(1500); if (p.ActiveRoute == null) Node.SendAny(p, Proto.Obj(("t", "p2p_end"))); }, "skip-cleanup");
                    return p.ActiveRoute == route;
                }
            }
            return t.Result;
        }
        finally { Finish(); }

        void Finish()
        {
            Running.TryRemove(p.Id, out _);
            if (item != null) p.Remove(item);
            if (onPhone) Node.Send(p, Proto.Obj(("t", "route_setup_end")));
        }
    }

    const int WifiOffMs = 5000;

    /// <summary>
    /// "This PC's Wi-Fi was turned off · turning it back on in 5 s [Skip]". True: carry on (Velox turns it on).
    /// Skip: Wi-Fi stays off; with a cable the route becomes Router (chosen), otherwise it waits for Wi-Fi.
    /// </summary>
    static bool WifiOffCountdown(Peer p, SetupItem? item, bool onPhone, string title)
    {
        var start = Proto.NowMs();
        while (true)
        {
            long left = WifiOffMs - (Proto.NowMs() - start);
            var text = $"This PC's Wi-Fi was turned off · turning it back on in {(left + 999) / 1000} s";
            if (item != null) { item.Text = text; item.Left = ""; item.ShowBar = true; item.Percent = 100.0 * (WifiOffMs - Math.Max(0, left)) / WifiOffMs; }
            else Node.Send(p, Proto.Obj(("t", "route_step"), ("text", text), ("left", Math.Max(0, left)), ("ms", WifiOffMs), ("popup", false)));
            if (!Hotspot.RadioOff()) return true;                      // you switched it back on yourself
            if (item?.Skipped == true || (onPhone && RouteSwitch.TakeSkip(p)))
            {
                Dbg.Log("route", "Skip: this PC's Wi-Fi stays off");
                if (RouteSwitch.HasRouterNow(p))
                {
                    p.ManualRoute = "router"; Node.Publish();
                    p.Add(new InfoItem("Route: Router (chosen) · this PC's Wi-Fi stays off"));
                }
                else
                {
                    RouteSwitch.WaitingForWifi[p.Id] = 1;
                    p.Add(new InfoItem("No route right now: turn this PC's Wi-Fi on, or pick a route"));
                }
                return false;
            }
            if (left <= 0) return true;
            Thread.Sleep(onPhone ? 1000 : 250);
        }
    }

    /// <summary>The user answered on this PC.</summary>
    public static void Answer(RouteAskItem item, string key) => item.Answer.TrySetResult(key);
}
