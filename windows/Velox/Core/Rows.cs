using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>
/// One link a test really measured, or tried (v0.2.5.3): its route and who hosts it. "The hotspot was fastest" says too little:
/// whose? Out: this PC → the other, Mbit/s. Cost: what it takes from somebody. The same as on the phone (Rows.kt).
/// </summary>
public sealed record LinkRow(string Route, string Host, bool Ok, double Out, double In, string Cost, string Note, string Why, bool About, string State)
{
    public string Key => $"{Route}|{Host}";
    public double Score => Ok ? FastMetric.Score(Out, In) : 0;
    /// <summary>The same in a sentence.</summary>
    public string Said => Proto.RouteLabel(Route) + (Host.Length == 0 ? "" : $", {Host} hosts");
    public string Name => Proto.RouteLabel(Route) + (Host.Length == 0 ? "" : $" · {Host} hosts");
    public bool Free => Cost.Length == 0;
}

public static class Links
{
    public const string OnlyTap = "couldn't join without a tap";
    /// <summary>Router, Wi-Fi Direct, Hotspot: everywhere in this order (v0.2.5.3).</summary>
    public static readonly string[] Order = { "router", "direct", "hotspot" };

    static string Cost(Peer? p, string r, string host, bool tap)
    {
        if (r == "router" || p == null) return "";
        if (p.Plat == "windows") return p.Cable || Lan.HasCable() ? "" : $"{(host == Node.MyName ? p.Name : Node.MyName)} is offline on it";
        if (r == "direct") return Lan.HasCable() ? "" : $"{Node.MyName} is offline on it";
        return tap || Race.ByHand(p) ? "needs a tap" : "";
    }

    /// <summary>One row for every link of a test's result. What was measured once stands here once.</summary>
    public static List<LinkRow> Of(Peer? p, IEnumerable<JsonObject> routes, string outKey = "out", string inKey = "in")
    {
        static List<JsonObject> Ways(JsonObject o) => o["ways"] is JsonArray a ? a.OfType<JsonObject>().ToList() : new();
        var os = routes.OrderBy(o => Array.IndexOf(Order, Proto.S(o, "route")) is var i && i < 0 ? 9 : i).ToList();
        var shared = os.Where(o => Proto.S(o, "route") == "hotspot").SelectMany(Ways).Where(x => Proto.B(x, "ok")).Select(x => Proto.S(x, "host")).ToHashSet();
        var res = new List<LinkRow>();
        foreach (var o in os)
        {
            var r = Proto.S(o, "route"); var w = Ways(o); bool ok = Proto.B(o, "ok");
            if (r == "router" || w.Count == 0)
            {
                var host = r == "router" ? "" : Proto.S(o, "host");
                res.Add(new LinkRow(r, host, ok, Proto.D(o, outKey), Proto.D(o, inKey), Cost(p, r, host, Proto.B(o, "tap")), Proto.S(o, "note"), ok ? "" : Proto.S(o, "note") is { Length: > 0 } n ? n : Outcome.Words(o), Proto.B(o, "about"), Outcome.StateOf(o))); continue;
            }
            foreach (var x in w)
            {
                var h = Proto.S(x, "host"); bool tap = Proto.B(x, "tap"), good = Proto.B(x, "ok"), main = h == Proto.S(o, "host");
                if (r == "direct" && good && tap && shared.Contains(h)) { res.Add(new LinkRow(r, h, false, 0, 0, "", "", OnlyTap, false, "skipped")); continue; }
                res.Add(new LinkRow(r, h, good, Proto.D(x, outKey), Proto.D(x, inKey), Cost(p, r, h, tap), good ? Proto.S(main ? o : x, main ? "note" : "why") : "",
                    good ? "" : Proto.S(x, "why") is { Length: > 0 } y ? y : "didn't work", Proto.B(main ? o : x, "about"), Proto.S(x, "state")));
            }
        }
        return res;
    }

    public static LinkRow? Fastest(List<LinkRow> rows) { var l = rows.Where(r => r.Ok && r.Score > 0).ToList(); return l.Count > 1 ? l.OrderByDescending(r => r.Score).First() : null; }
    /// <summary>The row Auto takes: [route] with [host] hosting.</summary>
    public static LinkRow? Pick(List<LinkRow> rows, string route, string host) { var l = rows.Where(r => r.Ok && r.Route == route).ToList(); return l.FirstOrDefault(r => r.Host == host) ?? l.FirstOrDefault(); }

    /// <summary>When a file one way gets another host than the marked one: said in words (v0.2.5.4), "" when both ways are the same.</summary>
    static string Other(Peer p, List<LinkRow> rows, LinkRow? take)
    {
        if (take == null || take.Host.Length == 0 || rows.FirstOrDefault(r => r.Ok && r.Free && r.Route == take.Route && r.Host != take.Host) is not { } o) return "";
        bool a = o.Out > take.Out * Auto.Equal, b = o.In > take.In * Auto.Equal;
        return a == b ? "" : $" Files from {(a ? Node.MyName : p.Name)}: {o.Host} hosts.";
    }

    /// <summary>Both in one line: who is fastest, whose, which way, and what Auto takes instead, and why.</summary>
    public static string Line(Peer p, List<LinkRow> rows, LinkRow? take)
    {
        if (Fastest(rows) is not { } f) return "";
        var a = $"Fastest: {f.Said}, {Fmt.MB(Math.Max(f.Out, f.In))} to {(f.Out >= f.In ? p.Name : Node.MyName)}.";
        if (take == null) return a;
        if (take.Key == f.Key) return a + " Auto takes it." + Other(p, rows, take);
        return $"{a} Auto takes {(take.Route == "router" ? "the router" : take.Said)}: {(f.Free ? "it does about the same" : "nobody is offline on it")}.{Other(p, rows, take)}";
    }
}
