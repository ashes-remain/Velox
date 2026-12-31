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

    /// <summary>One result entry of the test.</summary>
    static JsonObject Entry(string route, bool ok, double up = 0, double down = 0, double rtt = -1, string note = "", int streams = 0) =>
        Proto.Obj(("route", route), ("ok", ok), ("up", up), ("down", down), ("rtt", rtt), ("note", note), ("streams", streams));

    /// <summary>Marks a number that wasn't steady, each way.</summary>
    static JsonObject Odd(JsonObject o, string up, string down) { if (up.Length > 0) o["odd_up"] = up; if (down.Length > 0) o["odd_down"] = down; return o; }

    // ---------------- the test ----------------
    public static void RunTest(Peer p, HashSet<string> want, JsonArray routes, Action<string> say)
    {
        // "direct" is a phone's hotspot: no route here. The real Wi-Fi Direct has its own key (v0.2.5.6).
        if (want.Remove("direct") && want.Count == 0) { say("There's no phone here. Test Hotspot instead."); return; }
        int total = want.Count, k = 0;
        LinkLines(p, say);
        if (want.Contains("router"))
        {
            say($"Route {++k}/{total}: Router…");
            Race.Eta(want.Contains("hotspot") ? 130 : 30);
            var ip = p.Control?.C.RemoteIp;
            if (ip != null && Proto.RouteOf(ip) == "router")
            {
                double rtt = Speed.TcpRttMs(ip);
                var (up, down, n) = Race.Measure(p, "router", ip, true);
                bool ok = up > 0 || down > 0;
                if (ok) say($"Router: up {Fmt.MB(up)} / down {Fmt.MB(down)} (best with {n} streams)");
                else say(Race.ThrownOut.Length > 0 ? $"Router: {Race.ThrownOut}" : "Router: didn't work (no data got through)");
                routes.Add(Race.Tag(Entry("router", ok, up, down, rtt, ok ? Wlan.Current()?.Profile ?? "" : Race.ThrownOut.Length > 0 ? Race.ThrownOut : "no data got through", n)));
            }
            else { say("Router: skipped (not connected through a router)"); routes.Add(Entry("router", false, note: "not connected through a router")); }
        }
        if (want.Contains(Wfd.Key))
        {
            say($"Route {++k}/{total}: {Wfd.Wire}…"); Race.Eta((want.Contains("hotspot") ? 100 : 0) + 100);
            routes.Add(Wfd.Test(p, twice: total == 1, say)); Node.AwaitControl(p, 15_000);
        }
        if (want.Contains("hotspot"))
        {
            // A test tries both hosts (v0.2.3); the better one is the result.
            say($"Route {++k}/{total}: PC hotspot…");
            var ways = new JsonArray(); JsonObject? best = null; double bestScore = -1; string lastWhy = "";
            for (int i = 0; i < 2 && !Budget.Stopped; i++)
            {
                bool us = i == 0; var host = us ? Node.MyName : p.Name;
                Race.Eta((2 - i) * 50);
                say($"Hotspot · {host} hosts: setting up…");
                if (i > 0) { Node.AwaitControl(p, 20_000); Budget.Sleep(1500); }
                JsonObject e;
                try { e = Budget.Step(180_000, () => us ? HotspotLeg(p, say) : OtherHosts(p)); }
                catch (OutOfTimeException x) when (!Budget.Stopped) { e = Entry("hotspot", false, note: x.Message == "stalled" ? "nothing happened for 20 s" : "not in time"); }
                bool ok = Proto.B(e, "ok"); var why = Proto.S(e, "note", "no reason given");
                ways.Add(Proto.Obj(("host", host), ("ok", ok), ("up", Proto.D(e, "up")), ("down", Proto.D(e, "down")), ("why", ok ? "" : why), ("odd_up", Proto.S(e, "odd_up")), ("odd_down", Proto.S(e, "odd_down"))));
                if (!ok) { lastWhy = why; say($"Hotspot · {host} hosts: didn't work ({why})"); continue; }
                say($"Hotspot · {host} hosts: {Node.MyName} → {p.Name} {Fmt.MB(Proto.D(e, "up"))} · {p.Name} → {Node.MyName} {Fmt.MB(Proto.D(e, "down"))}{(why.Length > 0 ? " · " + why : "")}");
                e["host"] = host;
                double sc = FastMetric.Score(Proto.D(e, "up"), Proto.D(e, "down"));
                if (sc > bestScore) { bestScore = sc; best = e; Settings.Set(BestKey(p), us ? "us" : "them"); }
            }
            if (best != null) say($"Hotspot ({Proto.S(best, "host")} hosts): up {Fmt.MB(Proto.D(best, "up"))} / down {Fmt.MB(Proto.D(best, "down"))}");
            else { best = Entry("hotspot", false, note: lastWhy.Length > 0 ? lastWhy : "stopped"); say($"Hotspot: didn't work ({Proto.S(best, "note")})"); }
            best["ways"] = ways; routes.Add(best);
        }
    }

    /// <summary>How both PCs are connected: a slow cable explains a slow router at a glance.</summary>
    static void LinkLines(Peer p, Action<string> say)
    {
        static string Text(JsonObject? w, bool cable, long mbps) => (cable ? $"cable {mbps} Mbit/s (at most {Fmt.N(mbps / 8.0)} MB/s)" : "no cable") +
            (w != null && Proto.I(w, "channel") > 0 ? $" · Wi-Fi channel {Proto.I(w, "channel")}, {Fmt.Link(Proto.I(w, "linkMbps"))}, {Proto.S(w, "standard")}" : " · not on Wi-Fi");
        var c = Lan.All().Where(a => a.Wired).OrderByDescending(a => a.Mbps).FirstOrDefault();
        say($"{Node.MyName}: {Text(Wlan.LinkInfo(), c != null, c?.Mbps ?? 0)}");
        var t = Node.Expect("linkinfo:" + p.Id);
        Node.Send(p, Proto.Obj(("t", "linkinfo_req")));
        var li = Node.Await("linkinfo:" + p.Id, t, 3000);
        if (li != null) { long m = Proto.L(li, "cable"); p.CableMbps = m; say($"{p.Name}: {Text(li["wifi"] as JsonObject, m > 0, m)}"); }
        foreach (var (who, m) in new[] { (Node.MyName, c?.Mbps ?? 0), (p.Name, p.CableMbps) })
            if (m is > 0 and <= 100) say($"Slow cable on {who}: 100 Mbit/s, so the router can't give more than about 12 MB/s");
    }

    static JsonObject HotspotLeg(Peer p, Action<string> say)
    {
        if (!Wlan.HasWifi()) return Entry("hotspot", false, note: $"{Node.MyName} has no Wi-Fi adapter");
        var (ssid, pass) = Hotspot.Credentials();
        Budget.OnStop(() => Hotspot.StopAsync().Wait(8000));
        try
        {
            var task = Hotspot.StartAsync(ssid, pass, say);
            if (!Budget.WaitTask(task, 30_000)) return Entry("hotspot", false, note: Budget.Stopped ? "stopped" : "the hotspot didn't start in time");
            var hr = task.GetAwaiter().GetResult();
            if (hr.Error != null) return Entry("hotspot", false, note: hr.Error);
            var t = Node.Expect("pchs:" + p.Id);
            if (!Node.Send(p, Proto.Obj(("t", "pchs_join"), ("ssid", hr.Ssid), ("pass", hr.Pass), ("ip", HostIp), ("test", true))))
            { Node.Pending.TryRemove("pchs:" + p.Id, out _); return Entry("hotspot", false, note: $"{p.Name} isn't connected"); }
            say($"{p.Name} is joining {hr.Ssid}…");
            // The other PC reports its steps as it goes; while it's still connected or talking, keep waiting (2 min at most).
            long until = Proto.NowMs() + 120_000;
            while (!t.Task.IsCompleted && Proto.NowMs() < until && !Budget.Stopped) { Budget.Progress(); t.Task.Wait(500); }
            Node.Pending.TryRemove("pchs:" + p.Id, out _);
            var r = t.Task.IsCompletedSuccessfully ? t.Task.Result : null;
            if (r == null) return Entry("hotspot", false, note: Budget.Stopped ? "stopped" : $"{p.Name} didn't report back");
            if (!Proto.B(r, "ok")) return Entry("hotspot", false, note: Proto.S(r, "reason", "failed"));
            // Its upload came to this PC; its download went from this PC: "up" here is this PC → the other one.
            double up = Proto.D(r, "down"), down = Proto.D(r, "up");
            return Odd(Entry("hotspot", true, up, down, Proto.D(r, "rtt", -1), Race.Band(Proto.I(r, "freq")), 8), Proto.S(r, "odd_down"), Proto.S(r, "odd_up"));
        }
        finally { Hotspot.StopAsync().GetAwaiter().GetResult(); }
    }

    /// <summary>The other PC hosts and this one joins and measures.</summary>
    static JsonObject OtherHosts(Peer p)
    {
        var t = Node.Expect("pchh:" + p.Id);
        if (!Node.Send(p, Proto.Obj(("t", "pchs_host"), ("test", true)))) { Node.Pending.TryRemove("pchh:" + p.Id, out _); return Entry("hotspot", false, note: $"{p.Name} isn't connected yet"); }
        long until = Proto.NowMs() + 150_000;
        while (!t.Task.IsCompleted && Proto.NowMs() < until && !Budget.Stopped) { Budget.Progress(); t.Task.Wait(500); }
        Node.Pending.TryRemove("pchh:" + p.Id, out _);
        var r = t.Task.IsCompletedSuccessfully ? t.Task.Result : null;
        if (r == null) return Entry("hotspot", false, note: Budget.Stopped ? "stopped" : p.Version is "0.2.2" ? $"{p.Name} needs Velox {Proto.Version} to host" : $"{p.Name} didn't report back");
        // From the host's point of view "up" is host → joiner: this PC is the joiner.
        return Proto.B(r, "ok") ? Odd(Entry("hotspot", true, Proto.D(r, "down"), Proto.D(r, "up"), Proto.D(r, "rtt", -1), Proto.S(r, "note"), 8), Proto.S(r, "odd_down"), Proto.S(r, "odd_up")) : Entry("hotspot", false, note: Proto.S(r, "note", "failed"));
    }

    /// <summary>The other PC asks this one to host: for its test, or for a file (its own hotspot didn't work).</summary>
    public static void OnHost(Peer p, JsonObject j)
    {
        if (!Proto.B(j, "test")) { bool up = Up(p); if (!up) Node.SendAny(p, Proto.Obj(("t", "pchs_hosted"), ("ok", false), ("note", RouteSwitch.LastFail))); return; }
        JsonObject e;
        Race.HelpingUntil = Proto.NowMs() + 170_000;       // this PC is in that test too: old failures don't count (v0.2.4)
        Budget.Start(170_000);
        try { e = HotspotLeg(p, Node.Say); }
        catch (Exception x) { e = Entry("hotspot", false, note: x.Message); }
        finally { Budget.Finish(); Race.HelpingUntil = 0; }
        e["t"] = "pchs_hosted";
        for (int i = 0; i < 5; i++) { Node.AwaitControl(p, 15_000); if (Node.SendAny(p, (JsonObject)e.DeepClone())) break; Thread.Sleep(1500); }
    }

    // ---------------- the link for files ----------------
    static string BestKey(Peer p) => "pchost_" + p.Id;
    /// <summary>
    /// The better host first (v0.2.4): the one the last test found, else the PC with the newer Wi-Fi, else this one. Its
    /// hotspot doesn't come up → the other PC hosts. Before, the PC that set the link up always hosted, however slow it was.
    /// </summary>
    public static bool UpBest(Peer p)
    {
        if (p.ActiveRoute == "hotspot" && p.RouteIp != null && Sender.Reachable(p)) { RouteSwitch.Touch(p); return true; }
        var best = Settings.Get(BestKey(p));
        if (best.Length == 0)
        {
            var t = Node.Expect("linkinfo:" + p.Id);
            Node.Send(p, Proto.Obj(("t", "linkinfo_req")));
            static int Gen(JsonObject? w) { var s = w == null ? "" : Proto.S(w, "standard"); return s.Contains('7') ? 7 : s.Contains('6') ? 6 : s.Contains('5') ? 5 : s.Contains('4') ? 4 : 0; }
            var li = Node.Await("linkinfo:" + p.Id, t, 3000);
            best = Gen(li?["wifi"] as JsonObject) > Gen(Wlan.LinkInfo()) ? "them" : "us";
        }
        bool newer = !Logs.NewerThan("0.2.3", p.Version);      // an older Velox can't be asked to host for a file
        if (best == "them" && !newer) best = "us";
        Dbg.Log("pcpc", $"{(best == "them" ? p.Name : Node.MyName)} hosts first (the better one{(Settings.Get(BestKey(p)).Length > 0 ? " in the last test" : ", by its Wi-Fi")})");
        if (best == "them") return AskHost(p) || (!Budget.Stopped && Up(p));
        if (Up(p)) return true;
        return newer && !Budget.Stopped && !Outcome.ByUser(RouteSwitch.LastFail) && AskHost(p);
    }

    /// <summary>The other PC hosts and this one joins, to stay (OnJoin does the joining).</summary>
    static bool AskHost(Peer p)
    {
        var t = Node.Expect("pchh:" + p.Id);
        RouteSwitch.Step = $"{p.Name} is starting its hotspot";
        try
        {
            if (!Node.Send(p, Proto.Obj(("t", "pchs_host"), ("test", false)))) { RouteSwitch.LastFail = $"{p.Name} isn't connected"; return false; }
            for (long until = Proto.NowMs() + 80_000; Proto.NowMs() < until && !Budget.Stopped;)
            {
                if (p.ActiveRoute == "hotspot" && p.LinkHow == "pc_joined" && Sender.Reachable(p)) return true;
                if (t.Task.Wait(300)) { RouteSwitch.LastFail = Proto.S(t.Task.Result, "note", $"{p.Name} couldn't host"); return false; }
            }
            RouteSwitch.LastFail = Budget.Stopped ? "skipped by you" : $"{p.Name}'s hotspot didn't come up in time";
            return false;
        }
        finally { Node.Pending.TryRemove("pchh:" + p.Id, out _); }
    }

    /// <summary>Hosts the hotspot and asks the other PC to join and stay. True once it answers there. The reason of a no: RouteSwitch.LastFail.</summary>
    public static bool Up(Peer p)
    {
        if (p.ActiveRoute == "hotspot" && p.RouteIp != null && Sender.Reachable(p)) { RouteSwitch.Touch(p); return true; }
        bool Fail(string why) { RouteSwitch.LastFail = why; Dbg.Log("pcpc", "no hotspot link: " + why); Down(p, say: false); return false; }
        if (!Wlan.HasWifi()) return Fail($"{Node.MyName} has no Wi-Fi adapter");
        var (ssid, pass) = Hotspot.Credentials();
        try
        {
            RouteSwitch.Step = "starting the PC hotspot";
            var task = Hotspot.StartAsync(ssid, pass, Node.Say);
            if (!Budget.WaitTask(task, 30_000)) return Fail("the hotspot didn't start in time");
            var hr = task.Result;
            if (hr.Error != null) return Fail(hr.Error);
            var t = Node.Expect("pchs:" + p.Id);
            RouteSwitch.Step = $"{p.Name} is joining";
            if (!Node.Send(p, Proto.Obj(("t", "pchs_join"), ("ssid", hr.Ssid), ("pass", hr.Pass), ("ip", HostIp), ("test", false))))
            { Node.Pending.TryRemove("pchs:" + p.Id, out _); return Fail($"{p.Name} isn't connected"); }
            // Its answer, or simply its connection arriving over the hotspot, whichever comes first (v0.2.3: an empty
            // address in the answer never means "couldn't join").
            string ip = ""; JsonObject? r = null;
            for (long until = Proto.NowMs() + 75_000; Proto.NowMs() < until && !Budget.Stopped;)
            {
                if (r == null && t.Task.Wait(200)) r = t.Task.Result;
                if (r != null && !Proto.B(r, "ok")) return Fail($"{p.Name}: {Proto.S(r, "reason", "it couldn't join")}");
                if (p.Control?.C.RemoteIp is { } cip && cip.StartsWith("192.168.137.")) ip = cip;
                else if (r != null && Proto.S(r, "ip") is { Length: > 0 } given) ip = given;
                if (ip.Length > 0) break;
                if (r != null) Thread.Sleep(200);
            }
            Node.Pending.TryRemove("pchs:" + p.Id, out _);
            if (ip.Length == 0) return Fail(Budget.Stopped ? "skipped by you" : $"{p.Name} didn't join in time");
            Proto.Learn(ip, "hotspot");
            p.RouteIp = ip; p.ActiveRoute = "hotspot"; p.LinkHow = "pc_host";
            for (int i = 0; i < 10 && !Sender.Reachable(p); i++) Thread.Sleep(300);
            Say2(p, $"Now on {Node.MyName}'s hotspot ({p.Name} joined)");
            Node.Publish();
            Watch(p);
            return true;
        }
        catch (Exception e) { return Fail(e.Message); }
    }

    static void Say2(Peer p, string s) { p.Add(new InfoItem(s)); Dbg.Log("pcpc", s); }

    /// <summary>Closed 5 minutes after the last file or message, like every link (the pick stays; the next file opens it again).</summary>
    static void Watch(Peer p) => Node.Bg(() =>
    {
        while (p.ActiveRoute == "hotspot" && p.LinkHow == "pc_host")
        {
            Thread.Sleep(1000);
            if (Node.ActiveBulk > 0 || p.Queue.Count > 0 || Race.Running) { RouteSwitch.Touch(p); continue; }
            if (RouteSwitch.CloseWhenIdle(p)) break;
        }
    }, "pcpc-watch");

    /// <summary>
    /// Back to the router, from either PC. The joined PC leaves by itself and says so; the host closes its hotspot as
    /// soon as it hears that, or after 3 s without an answer.
    /// </summary>
    public static void Down(Peer p, bool say = true)
    {
        bool was = p.ActiveRoute == "hotspot";
        if (p.LinkHow == "pc_joined" || _joined?.p == p) { Leave(p, "closed here"); return; }
        var t = Node.Expect("pcleft:" + p.Id);
        // Again and again until it's confirmed: one lost message left a PC behind on the hotspot (v0.2.3).
        for (long until = Proto.NowMs() + (was ? 3000 : 1200); Proto.NowMs() < until && !t.Task.IsCompleted;) { Node.SendAny(p, Proto.Obj(("t", "pchs_leave"))); t.Task.Wait(900); }
        Node.Pending.TryRemove("pcleft:" + p.Id, out _);
        p.RouteIp = null; p.ActiveRoute = null; p.LinkHow = ""; Interlocked.Exchange(ref p.LostAt, 0);
        try { Hotspot.StopAsync().Wait(12_000); } catch { }
        if (p.Control != null && Proto.RouteOf(p.Control.C.RemoteIp) != "router") p.Control.Close();
        if (was && say) Say2(p, $"{Node.MyName}'s hotspot closed; back on the router");
        Node.Publish();
        Node.Bg(() => Node.AwaitControl(p, 20_000), "reconnect");
    }

    public static void SetManual(Peer p, string route)
    {
        route = route.ToLowerInvariant();
        Dbg.Log("route", $"picked {route} for {p.Name}");
        if (route == "direct") return;
        p.ManualRoute = route == "auto" ? null : route;
        Node.Publish();      // the other PC's menu shows the pick at once
        if (route == "router")
        {
            if (p.ActiveRoute != null || p.Route == "hotspot") RouteSwitch.ToRouter(p, () => RouteSwitch.Deactivate(p));
            p.Add(new InfoItem("Route: Router (chosen)"));
        }
        else if (route is "hotspot" or Wfd.Key && (p.ActiveRoute != route || Wfd.OtherHost(p)))
        {
            bool ok = false; if (p.ActiveRoute != null) RouteSwitch.Deactivate(p, true, quiet: true);
            Mover.Around(p, p.NameOf(route), () => ok = RouteSwitch.SetUp(p, route, true, false, _ => { }));
            if (ok) p.LinkMine = true;
            p.Add(new InfoItem(ok ? $"Route: {p.NameOf(route)} (chosen)" : $"Couldn't set up {p.NameOf(route)} right now ({RouteSwitch.LastFail}). It stays chosen: the next file tries it again and goes over the router if it can't."));
        }
        else p.Add(new InfoItem("Route: " + (route == "auto" ? "Auto" : Proto.RouteLabel(route) + " (chosen)")));
        Node.Publish();
    }

    // ---------------- the joining PC ----------------
    static (Peer p, string ssid, string? restore)? _joined;
    static readonly object JoinLock = new();

    /// <summary>The other PC opened its hotspot: join it, then measure (a test) or stay (a send).</summary>
    public static void OnJoin(Peer p, JsonObject j) { lock (JoinLock) JoinNow(p, j); }

    static void JoinNow(Peer p, JsonObject j)
    {
        string ssid = Proto.S(j, "ssid"), pass = Proto.S(j, "pass"), ip = Proto.S(j, "ip", HostIp);
        bool test = Proto.B(j, "test");
        void Say(string s) { Node.Say(s); Race.Mirror(p, s); }
        JsonObject Fail(string why) => Proto.Obj(("t", "pchs_result"), ("ok", false), ("reason", why));
        void Tell(JsonObject o) { if (!Node.SendAny(p, (JsonObject)o.DeepClone())) { Node.AwaitControl(p, 20_000); Node.SendAny(p, o); } }
        var restore = _joined?.ssid == ssid ? _joined.Value.restore : Wlan.Home();
        JsonObject result;
        bool left = false;
        void Home() { if (left) return; left = true; _joined = null; try { Wlan.Leave(ssid, restore); } catch { } }
        try
        {
            if (!Wlan.HasWifi()) { Tell(Fail($"{Node.MyName} has no Wi-Fi adapter")); return; }
            if (Node.ActiveBulk > 0 && test) { Tell(Fail("a transfer is running on " + Node.MyName)); return; }
            Say($"Joining {p.Name}'s hotspot {ssid}…{(Lan.HasCable() ? "" : $" ({Node.MyName} leaves its Wi-Fi network meanwhile)")}");
            if (!Wlan.Join(ssid, pass)) { Tell(Fail(Wlan.LastError.Length > 0 ? Wlan.LastError : "Windows couldn't join " + ssid)); return; }
            var t0 = Proto.NowMs();
            var mine = Wlan.WaitForIp("192.168.137.", 30_000, () => Wlan.Join(ssid, pass));
            if (mine == null) { Home(); Tell(Fail(Wlan.LastError.Length > 0 ? Wlan.LastError : $"{Node.MyName} got no address on the hotspot")); return; }
            Dbg.Log("pcpc", $"on {ssid} after {(Proto.NowMs() - t0) / 1000.0:0.0} s as {mine}");
            if (!test)
            {
                _joined = (p, ssid, restore);
                Proto.Learn(ip, "hotspot");
                p.RouteIp = ip; p.ActiveRoute = "hotspot"; p.LinkHow = "pc_joined";
                RouteSwitch.Touch(p);
                // The control link moves onto the hotspot too; the answer goes over whichever way is there first.
                Node.Dial(p, ip);
                result = Proto.Obj(("t", "pchs_result"), ("ok", true), ("ip", mine));
                if (!Node.OneShot(ip, result)) Tell(result);
                Say2(p, $"Now on {p.Name}'s hotspot ({Node.MyName} joined)");
                Node.Publish();
                WatchJoined(p, ip);
                return;
            }
            Thread.Sleep(500);
            Say("Joined. Measuring the PC hotspot…");
            double rtt = Speed.TcpRttMs(ip);
            var (ca, cb) = Copy.Both(p, ip, 8, Tuning.Pick(new List<Src> { new("test", 4L << 30, 0, 0, false, null) }, "hotspot", p.Id).chunk, $"Hotspot · {p.Name} hosts");     // like a file (v0.2.5.5)
            double up = ca.Mbps, down = cb.Mbps;
            int ch = Wlan.Current()?.Channel ?? 0;
            result = Proto.Obj(("t", "pchs_result"), ("ok", up > 0 || down > 0), ("reason", up > 0 || down > 0 ? "" : "no data got through"), ("up", up), ("down", down), ("odd_up", ca.Odd), ("odd_down", cb.Odd), ("rtt", rtt), ("freq", ch > 0 ? (ch <= 14 ? 2407 + 5 * ch : 5000 + 5 * ch) : 0));
            // The result goes before leaving the hotspot, and again once back on the router (the host keeps the first).
            bool sent = Node.OneShot(ip, result);
            Dbg.Log("pcpc", "result sent over the hotspot: " + (sent ? "yes" : "no"));
            Home();
            if (Node.AwaitControl(p, 30_000)) Node.Send(p, result);
        }
        catch (Exception e)
        {
            Dbg.Log("pcpc", "join: " + e.Message);
            Home();
            Tell(Fail(e.Message));
        }
    }

    /// <summary>This PC goes home by itself when the host is gone from its hotspot, or hasn't been heard for a minute.</summary>
    static void WatchJoined(Peer p, string ip) => Node.Bg(() =>
    {
        long heard = Proto.NowMs(); int gone = 0;
        while (_joined?.p == p)
        {
            Thread.Sleep(1500);
            if (p.Control != null || Node.ActiveBulk > 0) { heard = Proto.NowMs(); gone = 0; continue; }
            if (Wlan.LocalIpIn("192.168.137.") == null) gone++; else gone = 0;
            if (gone >= 4 || Proto.NowMs() - heard > 60_000) { Leave(p, gone >= 4 ? "the hotspot is gone" : $"nothing from {p.Name} for a minute"); return; }
            if (Proto.NowMs() - heard > 4000 && !p.Dialing) Node.Dial(p, ip);
        }
    }, "pcpc-joined");

    /// <summary>Off the other PC's hotspot and back onto this PC's own Wi-Fi, telling the host first.</summary>
    static void Leave(Peer p, string why)
    {
        var j = _joined; _joined = null;
        Node.SendAny(p, Proto.Obj(("t", "pchs_left")));
        p.RouteIp = null; p.ActiveRoute = null; p.LinkHow = ""; Interlocked.Exchange(ref p.LostAt, 0);
        long t0 = Proto.NowMs();
        if (j != null) try { Wlan.Leave(j.Value.ssid, j.Value.restore); } catch { }
        if (p.Control != null && Proto.RouteOf(p.Control.C.RemoteIp) != "router") p.Control.Close();
        Say2(p, $"{Node.MyName} left {p.Name}'s hotspot; back on the router");
        Dbg.Log("pcpc", $"left after {(Proto.NowMs() - t0) / 1000.0:0.0} s ({why})");
        Node.Publish();
        Node.Bg(() => { Node.AwaitControl(p, 20_000); Node.SendAny(p, Proto.Obj(("t", "pchs_left"))); }, "left");
    }

    /// <summary>The hosting PC is done: leave its hotspot (said once, however often it asks).</summary>
    public static void OnLeave(Peer p)
    {
        if (_joined?.p == p) Leave(p, $"{p.Name} closed it");
        else Node.SendAny(p, Proto.Obj(("t", "pchs_left")));
    }

    /// <summary>The joined PC left: the host closes its hotspot at once.</summary>
    public static void OnLeft(Peer p)
    {
        if (Node.Pending.TryGetValue("pcleft:" + p.Id, out var t)) { t.TrySetResult(new JsonObject()); return; }
        if (p.LinkHow != "pc_host") return;
        p.RouteIp = null; p.ActiveRoute = null; p.LinkHow = "";
        try { Hotspot.StopAsync().Wait(12_000); } catch { }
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
