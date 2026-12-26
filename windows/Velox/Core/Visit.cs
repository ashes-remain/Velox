namespace Velox.Core;

/// <summary>
/// A visit to a chat (v0.2.4, the owner's rule; the same on the phone): every visit starts on Auto, on the router; a fast
/// link lives only as long as its chat. Leaving it (home, or another device's chat) closes the link at once and both go
/// home. A file on its way goes on, and the link closes after it. Minimised or in the tray isn't leaving.
/// A route kept for one device is where each visit starts instead of Auto; the link is made when a file is picked.
/// </summary>
public static class Visit
{
    /// <summary>The one line over the device list while Velox cleans up.</summary>
    public static volatile string Status = "";
    /// <summary>The device whose chat is open ("" none).</summary>
    public static volatile string OpenId = "";

    static string Key(Peer p) => "keep_" + p.Id;
    public static string? Kept(Peer p) => Settings.Get(Key(p)) is "router" or "hotspot" or "direct" ? Settings.Get(Key(p)) : null;
    /// <summary>The route in use is the kept one: Velox gives no advice then.</summary>
    public static bool IsKept(Peer p) => p.ManualRoute != null && Kept(p) == p.ManualRoute;

    public static void Keep(Peer p, string? route, bool tell = true)
    {
        Settings.Set(Key(p), route ?? "");
        Dbg.Log("route", route == null ? $"no kept route for {p.Name} any more" : $"{Proto.RouteLabel(route)} is kept for {p.Name}: every visit starts there");
        if (tell) Node.Send(p, Proto.Obj(("t", "keep_route"), ("route", route ?? "")));
        Node.Publish();
    }

    /// <summary>"Clear preferences": every choice between the two, and the speeds they were based on, on both devices. The chat stays.</summary>
    public static void ClearPrefs(Peer p, bool fromPeer = false)
    {
        Keep(p, null, tell: false); Auto.Forget(p); RouteSwitch.Forget(p); Mover.Forget(p);
        Settings.RemoveWhere(k => k == "lastrace_" + p.Id || k == "verdict_" + p.Id || k == "pchost_" + p.Id);
        p.ManualRoute = null; p.StayPicked = false;
        if (!fromPeer) Node.SendAny(p, Proto.Obj(("t", "clear_prefs")));
        p.Add(new InfoItem(fromPeer ? $"{p.Name} cleared the preferences between you" : "Preferences cleared: the next file starts on Auto, with nothing known", fromPeer));
        Node.Publish();
    }

    public static void Entered(Peer p)
    {
        if (OpenId == p.Id) return;          // the same visit goes on (v0.2.5)
        OpenId = p.Id; p.StayPicked = false;
        var k = Kept(p);
        if (p.ActiveRoute == null && p.ManualRoute != k && Mover.LiveWith(p).Count == 0) { p.ManualRoute = k; Node.Publish(); }
    }

    /// <summary>Leaving this chat closes the fast link, and no file is on its way: that's asked first. On both devices (v0.2.5.1, the owner's call).</summary>
    public static bool Asks(Peer p) => !Race.TestingWith(p) && p.ActiveRoute != null && p.LinkHow != "external" && Mover.LiveWith(p).Count == 0;
    public static string Question(Peer p) => $"This closes {Race.Label(p.ActiveRoute ?? "direct")} and takes you back to the router.";

    /// <summary>This chat was left. Returns a line to show when a file goes on without it.</summary>
    public static string? Left(Peer p)
    {
        if (OpenId == p.Id) OpenId = "";
        // A speed test counts like a file (v0.2.5): it goes on, and what it leaves open closes after it.
        if (Race.TestingWith(p))
        {
            bool here = Race.Running;
            Node.Bg(() =>
            {
                while (Race.TestingWith(p) || Mover.LiveWith(p).Count > 0) Thread.Sleep(700);
                Thread.Sleep(2500);          // the winner may still be coming up
                if (OpenId != p.Id && Race.With == null && Mover.LiveWith(p).Count == 0) { if (here && p.ActiveRoute != null) p.LinkMine = true; Close(p); }
            }, "leaving-test");
            return "The test goes on. The link closes when it's done.";
        }
        if (Mover.LiveWith(p).Count == 0) { Node.Bg(() => Close(p), "leaving"); return null; }
        if (p.ActiveRoute == null && p.ManualRoute == Kept(p)) return null;
        Node.Bg(() =>
        {
            while (Mover.LiveWith(p).Count > 0) Thread.Sleep(1000);
            Thread.Sleep(1500);
            if (OpenId != p.Id && Mover.LiveWith(p).Count == 0) Close(p);
        }, "leaving-later");
        return p.ActiveRoute != null ? "The file goes on. The link closes when it's done." : null;
    }

    static void Close(Peer p)
    {
        var r = p.ActiveRoute; bool mine = p.LinkHow != "external";
        if (p.PickMine || mine || r == null) { if (p.ManualRoute != Kept(p)) p.ManualRoute = Kept(p); p.PickMine = false; }
        if (r != null && mine)
        {
            Dbg.Log("visit", $"you left the chat with {p.Name}: closing {Race.Label(r)}");
            Status = $"Closing {Race.Label(r)} with {p.Name}…"; Node.Publish();
            try
            {
                RouteSwitch.Deactivate(p, true, quiet: true);
                bool back = RouteSwitch.Home(p, "you left the chat");
                Status = back ? "Back on the router ✓" : $"Closed. {p.Name} isn't on the router";
            }
            catch (Exception e) { Dbg.Log("visit", e.ToString()); Status = ""; }
            var s = Status;
            Node.Bg(() => { Thread.Sleep(3500); if (Status == s) { Status = ""; Node.Publish(); } }, "visit-status");
        }
        Node.Publish();
    }

    /// <summary>
    /// Something is about to be sent to [p] while a fast link with another device is open: that one closes first, unless a
    /// file is still running over it. Then [p]'s goes over the router meanwhile.
    /// </summary>
    public static void Only(Peer p)
    {
        if (Race.With != null) return;
        foreach (var q in Node.AllPeers())
            if (!ReferenceEquals(q, p) && q.ActiveRoute != null && Mover.LiveWith(q).Count == 0)
            {
                Dbg.Log("visit", $"{p.Name} is next: closing {Race.Label(q.ActiveRoute)} with {q.Name} first");
                q.LinkMine = true; Close(q);
            }
    }
    /// <summary>Another device whose file is running over a fast link right now, or null.</summary>
    public static Peer? BusyWith(Peer p) => Node.AllPeers().FirstOrDefault(q => !ReferenceEquals(q, p) && q.ActiveRoute != null && Mover.LiveWith(q).Count > 0);
}
