using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>
/// PC ↔ PC fast route (v0.2.0, first version): one PC hosts Windows' Mobile Hotspot (5 GHz), the other PC joins it as
/// Wi-Fi. Measured and chosen like the other routes. Two PCs through the D-Link router were stuck at ~13–24 MB/s; the
/// same PCs over direct links reach 40–90. The PC that joins leaves its own Wi-Fi network while it's on the hotspot
/// (a cable keeps it online). Windows Wi-Fi Direct hosting comes later.
/// </summary>
public static class PcPc
{
    const string HostIp = "192.168.137.1";

    static JsonObject Entry(string route, bool ok, double up = 0, double down = 0, double rtt = -1, string note = "", int streams = 0) =>
        Proto.Obj(("route", route), ("ok", ok), ("up", up), ("down", down), ("rtt", rtt), ("note", note), ("streams", streams));

    // ---------------- the test (this PC measures and hosts) ----------------
    public static void RunTest(Peer p, HashSet<string> want, JsonArray routes, Action<string> say)
    {
        int total = want.Count(r => r != "direct"), k = 0;
        if (want.Contains("direct"))
        {
            say("Wi-Fi Direct: didn't work (not between two PCs yet: the PC hotspot is the fast route)");
            routes.Add(Entry("direct", false, note: "not between two PCs yet"));
        }
        if (want.Contains("router"))
        {
            say($"Route {++k}/{total}: Router…");
            var ip = p.Control?.C.RemoteIp;
            if (ip != null && Proto.RouteOf(ip) == "router")
            {
                double rtt = Speed.TcpRttMs(ip);
                var (up, down, n) = Race.Measure(p, "router", ip, true);
                if (up > 0 || down > 0) say($"Router: up {Fmt.MB(up)} / down {Fmt.MB(down)} (best with {n} streams)");
                else say(Race.ThrownOut.Length > 0 ? $"Router: {Race.ThrownOut}" : "Router: didn't work (no data got through)");
                routes.Add(Entry("router", up > 0 || down > 0, up, down, rtt, up > 0 || down > 0 ? Wlan.Current()?.Profile ?? "" : Race.ThrownOut.Length > 0 ? Race.ThrownOut : "no data got through", n));
            }
            else { say("Router: didn't work (not connected through a router)"); routes.Add(Entry("router", false, note: "not connected through a router")); }
        }
        if (want.Contains("hotspot"))
        {
            say($"Route {++k}/{total}: PC hotspot…");
            JsonObject e;
            try { e = Budget.Step(180_000, () => HotspotLeg(p, say)); }
            catch (OutOfTimeException x) when (!Budget.Stopped) { e = Entry("hotspot", false, note: x.Message == "stalled" ? "nothing happened for 20 s" : "not in time"); }
            if (!Proto.B(e, "ok")) say($"Hotspot: didn't work ({Proto.S(e, "note", "no reason given")})");
            routes.Add(e);
        }
    }

    static JsonObject HotspotLeg(Peer p, Action<string> say)
    {
        if (!Wlan.HasWifi()) return Entry("hotspot", false, note: "this PC has no Wi-Fi adapter");
        var (ssid, pass) = Hotspot.Credentials();
        Budget.OnStop(() => Hotspot.StopAsync().Wait(5000));
        try
        {
            var task = Hotspot.StartAsync(ssid, pass, say);
            if (!Budget.WaitTask(task, 25_000)) return Entry("hotspot", false, note: Budget.Stopped ? "stopped" : "the hotspot didn't start in time");
            var hr = task.GetAwaiter().GetResult();
            if (hr.Error != null) return Entry("hotspot", false, note: hr.Error);
            var t = Node.Expect("pchs:" + p.Id);
            if (!Node.Send(p, Proto.Obj(("t", "pchs_join"), ("ssid", hr.Ssid), ("pass", hr.Pass), ("ip", HostIp), ("test", true))))
            { Node.Pending.TryRemove("pchs:" + p.Id, out _); return Entry("hotspot", false, note: $"{p.Name} isn't connected"); }
            say($"{p.Name} is joining {hr.Ssid}…");
            // The other PC reports its steps as it goes; while it's still connected or talking, keep waiting (2 min at most).
            long until = Proto.NowMs() + 120_000;
            while (!t.Task.IsCompleted && Proto.NowMs() < until && !Budget.Stopped) { Budget.Progress(); t.Task.Wait(1000); }
            Node.Pending.TryRemove("pchs:" + p.Id, out _);
            var r = t.Task.IsCompletedSuccessfully ? t.Task.Result : null;
            if (r == null) return Entry("hotspot", false, note: Budget.Stopped ? "stopped" : $"{p.Name} didn't report back");
            if (!Proto.B(r, "ok")) return Entry("hotspot", false, note: Proto.S(r, "reason", "failed"));
            // Its upload came to this PC; its download went from this PC: "up" here is this PC → the other one.
            double up = Proto.D(r, "down"), down = Proto.D(r, "up");
            say($"Hotspot: up {Fmt.MB(up)} / down {Fmt.MB(down)}");
            var notes = new List<string>();
            if (Race.Band(Proto.I(r, "freq")) is { Length: > 0 } b) notes.Add(b);
            notes.Add($"{p.Name} joined this PC's hotspot");
            return Entry("hotspot", true, up, down, Proto.D(r, "rtt", -1), string.Join(" · ", notes), 8);
        }
        finally { Hotspot.StopAsync().GetAwaiter().GetResult(); }
    }

    // ---------------- before a send (Auto or picked by hand) ----------------
    /// <summary>A big send to another PC: the PC hotspot when it's picked, or when a test showed it clearly faster.</summary>
    public static bool Prepare(Peer p, long bytes)
    {
        if (p.ActiveRoute == "hotspot" && p.RouteIp != null) { RouteSwitch.Touch(p); return true; }
        if (p.ManualRoute == "router" || p.Control == null) return false;
        if (p.ManualRoute != "hotspot")
        {
            if (!RouteSwitch.Enabled || bytes < (500L << 20)) return false;
            var sum = RouteSwitch.Summary(p);
            var hs = sum.FirstOrDefault(x => x.route == "hotspot"); var rt = sum.FirstOrDefault(x => x.route == "router");
            if (hs.route == null || !hs.ok || Proto.NowMs() - hs.at > 7L * 86400_000) return false;
            double router = rt.route != null ? rt.mbps : 0, lim = RouterLimit.Limit();
            if (lim > 0) router = router > 0 ? Math.Min(router, lim) : lim;
            if (router > 0 && hs.mbps < router * 1.3) { Dbg.Log("pcpc", $"hotspot {Fmt.N(hs.mbps / 8)} MB/s isn't clearly faster than the router ({Fmt.N(router / 8)}): staying"); return false; }
        }
        Node.Say($"Switching to the PC hotspot with {p.Name} for a faster transfer…");
        return Up(p);
    }

    static int _hosting;

    /// <summary>Hosts the hotspot and asks the other PC to join and stay. True once its address on it answers.</summary>
    public static bool Up(Peer p)
    {
        if (!Wlan.HasWifi()) { Node.Say("The PC hotspot needs a Wi-Fi adapter on this PC"); return false; }
        var (ssid, pass) = Hotspot.Credentials();
        try
        {
            var task = Hotspot.StartAsync(ssid, pass, Node.Say);
            if (!task.Wait(25_000)) { Node.Say("The hotspot didn't start in time; sending over the router"); return false; }
            var hr = task.Result;
            if (hr.Error != null) { Node.Say("PC hotspot: " + hr.Error + "; sending over the router"); return false; }
            Interlocked.Exchange(ref _hosting, 1);
            var t = Node.Expect("pchs:" + p.Id);
            if (!Node.Send(p, Proto.Obj(("t", "pchs_join"), ("ssid", hr.Ssid), ("pass", hr.Pass), ("ip", HostIp), ("test", false))))
            { Node.Pending.TryRemove("pchs:" + p.Id, out _); Down(p, tell: false); return false; }
            var r = Node.Await("pchs:" + p.Id, t, 75_000);
            var ip = r != null && Proto.B(r, "ok") ? Proto.S(r, "ip") : "";
            if (ip.Length == 0) { Node.Say($"{p.Name} couldn't join the hotspot ({(r == null ? "no answer" : Proto.S(r, "reason", "failed"))}); sending over the router"); Down(p); return false; }
            Proto.Learn(ip, "hotspot");
            p.RouteIp = ip; p.ActiveRoute = "hotspot"; p.LinkHow = "pc_host";
            p.Add(new InfoItem($"Now on this PC's hotspot ({p.Name} joined)"));
            Node.Publish();
            Watch(p);
            return true;
        }
        catch (Exception e) { Dbg.Log("pcpc", "up: " + e.Message); Down(p); return false; }
    }

    /// <summary>Closed a minute after the last transfer (picked by hand: kept until the route changes).</summary>
    static void Watch(Peer p) => Node.Bg(() =>
    {
        long idleSince = Proto.NowMs();
        while (p.ActiveRoute == "hotspot" && p.LinkHow == "pc_host")
        {
            Thread.Sleep(2000);
            if (Node.ActiveBulk > 0 || p.ManualRoute == "hotspot" || Race.Running) { idleSince = Proto.NowMs(); continue; }
            if (Proto.NowMs() - idleSince > 60_000) { Down(p); break; }
        }
    }, "pcpc-watch");

    /// <summary>Back to the router: the other PC leaves the hotspot, and this PC stops it.</summary>
    public static void Down(Peer p, bool tell = true)
    {
        if (tell) Node.SendAny(p, Proto.Obj(("t", "pchs_leave")));
        bool was = p.ActiveRoute == "hotspot";
        if (p.LinkHow == "pc_host" || p.ActiveRoute == "hotspot") { p.RouteIp = null; p.ActiveRoute = null; p.LinkHow = ""; }
        if (Interlocked.Exchange(ref _hosting, 0) == 1) try { Hotspot.StopAsync().Wait(5000); } catch { }
        if (was) p.Add(new InfoItem("PC hotspot closed; back on the router"));
        Node.Publish();
    }

    public static void SetManual(Peer p, string route)
    {
        route = route.ToLowerInvariant();
        if (route == "direct") { p.Add(new InfoItem("Wi-Fi Direct between two PCs isn't there yet: pick Hotspot for the fast route")); return; }
        p.ManualRoute = route == "auto" ? null : route;
        p.Add(new InfoItem("Route: " + (route == "auto" ? "Auto" : Proto.RouteLabel(route) + " (chosen)")));
        if (route != "hotspot" && p.ActiveRoute == "hotspot") Down(p);
        if (route == "hotspot" && p.ActiveRoute != "hotspot") Up(p);
        Node.Publish();
    }

    // ---------------- the joining PC ----------------
    static (Peer p, string ssid, string? restore)? _joined;

    /// <summary>The other PC opened its hotspot: join it, then measure (a test) or stay (a send).</summary>
    public static void OnJoin(Peer p, JsonObject j)
    {
        string ssid = Proto.S(j, "ssid"), pass = Proto.S(j, "pass"), ip = Proto.S(j, "ip", HostIp);
        bool test = Proto.B(j, "test");
        void Say(string s) { Node.Say(s); Node.Send(p, Proto.Obj(("t", "test_line"), ("text", s))); }
        JsonObject Fail(string why) => Proto.Obj(("t", "pchs_result"), ("ok", false), ("reason", why));
        var restore = Wlan.Home();
        JsonObject result;
        bool left = false;
        try
        {
            if (!Wlan.HasWifi()) { Node.Send(p, Fail("this PC has no Wi-Fi adapter")); return; }
            if (Node.ActiveBulk > 0 && test) { Node.Send(p, Fail("a transfer is running on " + Node.MyName)); return; }
            Say($"Joining {p.Name}'s hotspot {ssid}… (this PC leaves its Wi-Fi network for a moment)");
            if (!Wlan.Join(ssid, pass)) { Node.SendAny(p, Fail("Windows couldn't join " + ssid)); return; }
            var t0 = Proto.NowMs();
            if (!Wlan.WaitForIp("192.168.137.", 30_000)) { Wlan.Leave(ssid, restore); left = true; Node.AwaitControl(p, 20_000); Node.SendAny(p, Fail("no address on the hotspot")); return; }
            var mine = Lan.All().Select(a => a.Ip).FirstOrDefault(x => x.StartsWith("192.168.137.")) ?? "";
            Dbg.Log("pcpc", $"on {ssid} after {(Proto.NowMs() - t0) / 1000.0:0.0} s as {mine}");
            if (!test)
            {
                _joined = (p, ssid, restore);
                result = Proto.Obj(("t", "pchs_result"), ("ok", true), ("ip", mine));
                if (!Node.OneShot(ip, result)) { Node.AwaitControl(p, 15_000); Node.SendAny(p, result); }
                // The control link moves onto the hotspot too (this PC just left the router).
                Node.Dial(p, ip);
                return;
            }
            Thread.Sleep(800);
            Say("Joined. Measuring the PC hotspot…");
            double rtt = Speed.TcpRttMs(ip);
            Speed.Upload(ip, 1, 8);                                   // warm-up, not counted
            double up = Speed.Upload(ip, 4, 8), down = Speed.Download(ip, 4, 8);
            double up2 = Speed.Upload(ip, 3, 8), down2 = Speed.Download(ip, 3, 8);
            up = (up + up2) / 2; down = (down + down2) / 2;
            Say($"PC hotspot: {Node.MyName} → {p.Name} {Fmt.MB(up)} · {p.Name} → {Node.MyName} {Fmt.MB(down)}");
            result = Proto.Obj(("t", "pchs_result"), ("ok", up > 0 || down > 0), ("up", up), ("down", down), ("rtt", rtt), ("freq", Wlan.Current()?.Channel is int ch && ch > 0 ? (ch <= 14 ? 2407 + 5 * ch : 5000 + 5 * ch) : 0));
            // The result goes before leaving the hotspot, and again once back on the router (the host keeps the first).
            bool sent = Node.OneShot(ip, result);
            Dbg.Log("pcpc", "result sent over the hotspot: " + (sent ? "yes" : "no"));
            Wlan.Leave(ssid, restore); left = true;
            if (Node.AwaitControl(p, 30_000)) Node.Send(p, result);
        }
        catch (Exception e)
        {
            Dbg.Log("pcpc", "join: " + e.Message);
            if (!left) try { Wlan.Leave(ssid, restore); } catch { }
            Node.AwaitControl(p, 20_000);
            Node.SendAny(p, Fail(e.Message));
        }
    }

    /// <summary>The hosting PC is done: leave its hotspot and go back to this PC's own Wi-Fi.</summary>
    public static void OnLeave(Peer p)
    {
        var j = _joined; _joined = null;
        if (j == null) return;
        try { Wlan.Leave(j.Value.ssid, j.Value.restore); } catch { }
        Node.Say($"Left {p.Name}'s hotspot; back on this PC's Wi-Fi");
        Node.Publish();
    }
}

/// <summary>
/// Per router: several devices stuck at the same low ceiling (~20 MB/s on the D-Link DWR-2000M for every PC) is the
/// router's limit, not theirs: Velox then prefers a direct link there.
/// </summary>
public static class RouterLimit
{
    static string Key() => "rl_" + (Wlan.Current()?.Profile ?? "wired");

    static JsonObject Load() { try { return JsonNode.Parse(Settings.Get(Key(), "{}")) as JsonObject ?? new(); } catch { return new(); } }

    public static void Note(Peer p, double mbps)
    {
        if (mbps <= 0) return;
        var o = Load();
        if (mbps < 240) o[p.Id] = Proto.Obj(("m", mbps), ("at", Proto.NowMs())); else o.Remove(p.Id);
        Settings.Set(Key(), o.ToJsonString());
    }

    /// <summary>The limit in Mbit/s (two or more devices within 30% of each other in the last 2 weeks), or 0.</summary>
    public static double Limit()
    {
        var v = Load().Select(kv => kv.Value as JsonObject).Where(x => x != null && Proto.NowMs() - Proto.L(x!, "at") < 14L * 86400_000)
            .Select(x => Proto.D(x!, "m")).ToList();
        if (v.Count < 2) return 0;
        return v.Max() <= v.Min() * 1.3 ? v.Average() : 0;
    }

    public static string Line()
    {
        var l = Limit();
        return l > 0 ? $"Router limit: about {Fmt.N(l / 8)} MB/s for this device here; Velox uses a direct link instead." : "";
    }
}
