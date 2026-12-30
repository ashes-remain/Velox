using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>
/// One link a test really measured, or tried (v0.2.5.3): its route and who hosts it. "The hotspot was fastest" says too little:
/// whose? Out: this PC → the other, Mbit/s. Cost: what it takes from somebody. The same as on the phone (Rows.kt).
/// </summary>
public sealed record LinkRow(string Route, string Host, bool Ok, double Out, double In, string Cost, string Note, string Why, string OddOut, string OddIn, string State)
{
    /// <summary>What the route is called with this device.</summary>
    public string Label { get; init; } = Proto.RouteLabel(Route);
    public string Key => $"{Route}|{Host}";
    /// <summary>One way wasn't measured (v0.2.5.6): shown as that, never as 0.0, and never compared.</summary>
    public bool Half => Ok && (Out <= 0 || In <= 0);
    public double Score => Ok && !Half ? FastMetric.Score(Out, In) : 0;
    /// <summary>The same in a sentence.</summary>
    public string Said => Label + (Host.Length == 0 ? "" : $", {Host} hosts");
    public string Name => Label + (Host.Length == 0 ? "" : $" · {Host} hosts");
    public bool Free => Cost.Length == 0;
}

public static class Links
{
    /// <summary>Router, Wi-Fi Direct, Hotspot: everywhere in this order (v0.2.5.3).</summary>
    public static readonly string[] Order = { "router", Wfd.Key, "direct", "hotspot" };

    static string Cost(Peer? p, string r, string host, bool tap)
    {
        if (r == "router" || p == null) return "";
        if (r == Wfd.Key) return Wfd.New;
        if (p.Plat == "windows") return p.Cable || Lan.HasCable() ? "" : $"{(host == Node.MyName ? p.Name : Node.MyName)} is offline on it";
        if (r == "direct") return Lan.HasCable() ? "" : $"{Node.MyName} is offline on it";
        return tap || Race.NeedsHand(p) ? "needs a tap" : "";
    }

    /// <summary>One row for every link of a test's result. What was measured once stands here once.</summary>
    public static List<LinkRow> Of(Peer? p, IEnumerable<JsonObject> routes, string outKey = "out", string inKey = "in")
    {
        static List<JsonObject> Ways(JsonObject o) => o["ways"] is JsonArray a ? a.OfType<JsonObject>().ToList() : new();
        var os = routes.OrderBy(o => Array.IndexOf(Order, Proto.S(o, "route")) is var i && i < 0 ? 9 : i).ToList();
        var res = new List<LinkRow>();
        foreach (var o in os)
        {
            var r = Proto.S(o, "route"); var w = Ways(o); bool ok = Proto.B(o, "ok");
            if (r == "router" || w.Count == 0)
            {
                var host = r == "router" ? "" : Proto.S(o, "host") is { Length: > 0 } h0 ? h0 : p is { Plat: not "windows" } ? (r == "hotspot" ? Node.MyName : p.Name) : "";
                res.Add(new LinkRow(r, host, ok, Proto.D(o, outKey), Proto.D(o, inKey), Cost(p, r, host, Proto.B(o, "tap")), Proto.S(o, "note"), ok ? "" : Proto.S(o, "note") is { Length: > 0 } n ? n : Outcome.Words(o), Proto.S(o, "odd_" + outKey), Proto.S(o, "odd_" + inKey), Outcome.StateOf(o))); continue;
            }
            foreach (var x in w)
            {
                var h = Proto.S(x, "host"); bool tap = Proto.B(x, "tap"), good = Proto.B(x, "ok"), main = h == Proto.S(o, "host");
                res.Add(new LinkRow(r, h, good, Proto.D(x, outKey), Proto.D(x, inKey), Cost(p, r, h, tap), good ? Proto.S(main ? o : x, main ? "note" : "why") : "",
                    good ? "" : Proto.S(x, "why") is { Length: > 0 } y ? y : "didn't work", Proto.S(x, "odd_" + outKey), Proto.S(x, "odd_" + inKey), Proto.S(x, "state")));
            }
        }
        // With a phone both ways are a hotspot, told apart by who hosts (v0.2.5.5).
        return p is { Plat: not "windows" } ? res.Select(x => x.Route is "router" or Wfd.Key ? x : x with { Label = "Hotspot" }).ToList() : res;
    }

    /// <summary>The clearly fastest one: within 15 % nobody is (v0.2.5.5), and of one alone nobody says it.</summary>
    public static LinkRow? Fastest(List<LinkRow> rows) { var l = rows.Where(r => r.Ok && r.Score > 0).OrderByDescending(r => r.Score).ToList(); return l.Count < 2 || l[0].Score < l[1].Score * Auto.Equal ? null : l[0]; }
    /// <summary>Those that do about the same as the best one.</summary>
    public static List<LinkRow> Alike(List<LinkRow> rows) { var l = rows.Where(r => r.Ok && r.Score > 0).ToList(); double top = l.Select(r => r.Score).DefaultIfEmpty(0).Max(); return l.Where(r => r.Score * Auto.Equal > top).ToList(); }
    /// <summary>The row Auto takes: [route] with [host] hosting.</summary>
    public static LinkRow? Pick(List<LinkRow> rows, string route, string host) { var l = rows.Where(r => r.Ok && r.Route == route).ToList(); return l.FirstOrDefault(r => r.Host == host) ?? l.FirstOrDefault(); }

    /// <summary>When a file one way gets another host than the marked one: said in words (v0.2.5.4), "" when both ways are the same.</summary>
    static string Other(Peer p, List<LinkRow> rows, LinkRow? take)
    {
        if (take == null || take.Host.Length == 0 || rows.FirstOrDefault(r => r.Ok && r.Free && r.Route == take.Route && r.Host != take.Host) is not { } o) return "";
        bool a = o.Out > take.Out * Auto.Equal, b = o.In > take.In * Auto.Equal;
        return a == b ? "" : $" Files from {(a ? Node.MyName : p.Name)}: {o.Host} hosts.";
    }

    static bool Near(LinkRow a, LinkRow b) => Math.Max(a.Out, b.Out) < Math.Min(a.Out, b.Out) * Auto.Equal && Math.Max(a.In, b.In) < Math.Min(a.In, b.In) * Auto.Equal;
    static string Low(LinkRow r) => r.Route == "router" ? "the router" : r.Said;
    /// <summary>Both in one line: who is fastest, whose, which way, and what Auto takes, and why. [back]: another route for files coming the other way.</summary>
    public static string Line(Peer p, List<LinkRow> rows, LinkRow? take, LinkRow? back = null)
    {
        if (rows.Count(r => r.Ok && r.Score > 0) < 2) return "";
        var f = Fastest(rows); var same = Alike(rows);
        var a = f != null ? $"Fastest: {f.Said}, {Fmt.Short(Math.Max(f.Out, f.In) / 8)} MB/s to {(f.Out >= f.In ? p.Name : Node.MyName)}."
            : same.Count == 2 ? $"{same[0].Said} and {same[1].Said} {(Near(same[0], same[1]) ? "do about the same" : "are close")}." : $"{same.Count} of them {(same.All(x => Near(x, same[0])) ? "do about the same" : "are close")}.";
        if (take == null) return a;
        var o = back != null ? $" Files from {p.Name}: {Low(back)}." : Other(p, rows, take);
        if (take.Key == f?.Key) return a + " Auto takes it." + o;
        var why = f == null ? (take.Route == "router" ? "nothing has to be set up" : "it costs nobody anything") : f.Route == Wfd.Key ? "it doesn't use Wi-Fi Direct with a PC yet" : f.Free ? "the fastest one needs somebody's hand" : f.Cost.Contains("offline") ? "nobody is offline on it" : "nobody has to tap";
        return $"{a} Auto takes {Low(take)}: {why}.{o}";
    }
}
