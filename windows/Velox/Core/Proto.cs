using System.Buffers.Binary;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>Constants and framing helpers. See docs/PROTOCOL.md.</summary>
public static class Proto
{
    public const int DiscoveryPort = 47700;
    public const int Port = 47701;
    public const string Version = "0.2.5.8";
    public static readonly byte[] Magic = "VLX1"u8.ToArray();
    public const byte KindControl = 1, KindData = 2, KindSink = 3, KindSource = 4;
    public const uint EndIndex = 0xFFFFFFFF;
    /// <summary>Sent on a data stream instead of a chunk when the transfer is paused: the stream ends, nothing is lost.</summary>
    public const uint PauseIndex = 0xFFFFFFFE;
    public const int SockBuf = 4 << 20;
    public const int MaxFrame = 16 << 20;

    public static void WriteFrame(Stream s, JsonObject j)
    {
        var b = Encoding.UTF8.GetBytes(j.ToJsonString());
        Span<byte> h = stackalloc byte[4];
        BinaryPrimitives.WriteInt32BigEndian(h, b.Length);
        s.Write(h);
        s.Write(b);
        s.Flush();
    }

    public static JsonObject ReadFrame(Stream s)
    {
        int n = ReadInt32(s);
        if (n < 0 || n > MaxFrame) throw new IOException($"bad frame size {n}");
        var b = new byte[n];
        s.ReadExactly(b);
        return JsonNode.Parse(b)!.AsObject();
    }

    public static int ReadInt32(Stream s) { Span<byte> b = stackalloc byte[4]; s.ReadExactly(b); return BinaryPrimitives.ReadInt32BigEndian(b); }
    public static long ReadInt64(Stream s) { Span<byte> b = stackalloc byte[8]; s.ReadExactly(b); return BinaryPrimitives.ReadInt64BigEndian(b); }
    public static void WriteInt64(Stream s, long v) { Span<byte> b = stackalloc byte[8]; BinaryPrimitives.WriteInt64BigEndian(b, v); s.Write(b); }

    /// <summary>Lab: let Windows size socket buffers (autotuning) instead of fixing them at 4 MB.</summary>
    public static volatile bool AutoBuffers;

    public static void Tune(Socket s)
    {
        s.NoDelay = true;
        if (!AutoBuffers) try { s.SendBufferSize = SockBuf; s.ReceiveBufferSize = SockBuf; } catch { }
    }

    /// <summary>Which route an address belongs to: PC hotspot, Wi-Fi Direct group, or the router network.</summary>
    /// <summary>
    /// Networks learned at run time. Newer Android gives Wi-Fi Direct groups an address from the whole 192.168.x.x
    /// pool instead of the old fixed 192.168.49.x, so a route can't be told by the number alone: every group we join
    /// registers its network here.
    /// </summary>
    static readonly System.Collections.Concurrent.ConcurrentDictionary<string, string> Learned = new();
    public static string Net(string ip) => ip[..(ip.LastIndexOf('.') + 1)];
    public static void Learn(string? ip, string route) { if (!string.IsNullOrEmpty(ip) && ip.Count(c => c == '.') == 3) Learned[Net(ip)] = route; }

    /// <summary>The networks of [route] are nobody's any more.</summary>
    public static void Unlearn(string route) { foreach (var kv in Learned.Where(k => k.Value == route).ToList()) Learned.TryRemove(kv.Key, out _); }

    public static string RouteOf(string? ip) =>
        // Real Wi-Fi Direct (v0.2.5.6): Windows may give it the hotspot's own numbers, so its record comes first.
        ip != null && Learned.TryGetValue(Net(ip), out var w) && w == Wfd.Key ? Wfd.Key :
        // What we know about the link wins over the usual addresses (192.168.137.x is always this PC's hotspot).
        ip == null ? "router" : ip.StartsWith("192.168.137.") ? "hotspot" : Learned.TryGetValue(Net(ip), out var r) ? r
        : ip.StartsWith("192.168.49.") ? "direct" : "router";

    public static string RouteLabel(string r) => r switch { "hotspot" => "Hotspot", "direct" => "Hotspot · phone hosts", Wfd.Key => "Wi-Fi Direct", _ => "Router" };

    public static Conn Connect(string ip, byte kind, JsonObject? p = null, int timeoutMs = 5000)
    {
        var s = new Socket(AddressFamily.InterNetwork, SocketType.Stream, ProtocolType.Tcp);
        Tune(s);
        // On a network this PC reaches by both cable and Wi-Fi, go out through the faster one.
        if (Lan.BestLocalFor(ip) is { } local) try { s.Bind(new IPEndPoint(IPAddress.Parse(local), 0)); } catch { }
        if (!TryConnect(s, ip, timeoutMs, out var err)) throw new IOException(err);
        var c = new Conn(s);
        c.Out.Write(Magic);
        c.Out.WriteByte(kind);
        if (p != null) WriteFrame(c.Out, p); else c.Out.Flush();
        return c;
    }

    /// <summary>
    /// Connects within [ms]. A given-up attempt is collected right away and logged with its address (v0.2.3): before,
    /// Windows reported it minutes later as "The I/O operation has been aborted", in the middle of something else.
    /// </summary>
    public static bool TryConnect(Socket s, string ip, int ms, out string error)
    {
        error = "";
        using var cts = new CancellationTokenSource(ms);
        try { s.ConnectAsync(new IPEndPoint(IPAddress.Parse(ip), Port), cts.Token).AsTask().GetAwaiter().GetResult(); return true; }
        catch (OperationCanceledException) { error = $"Timed out connecting to {ip}"; GaveUp(ip, $"no answer in {ms / 1000.0:0.#} s"); }
        catch (Exception e) { error = $"{ip}: {e.Message}"; }
        try { s.Close(); } catch { }
        return false;
    }
    static readonly System.Collections.Concurrent.ConcurrentDictionary<string, long> SaidGaveUp = new();
    static void GaveUp(string ip, string why)
    {
        if (NowMs() - SaidGaveUp.GetValueOrDefault(ip) < 30_000) return;
        SaidGaveUp[ip] = NowMs(); Dbg.Log("net", $"gave up on {ip}: {why}");
    }

    // ---- JSON helpers (tolerant of numbers written by either platform) ----
    public static JsonObject Obj(params (string k, object? v)[] kv)
    {
        var o = new JsonObject();
        foreach (var (k, v) in kv)
        {
            o[k] = v switch
            {
                null => null,
                JsonNode n => n,
                string s => JsonValue.Create(s),
                bool b => JsonValue.Create(b),
                int i => JsonValue.Create(i),
                long l => JsonValue.Create(l),
                double d => JsonValue.Create(double.IsFinite(d) ? d : 0),
                _ => JsonValue.Create(v.ToString())
            };
        }
        return o;
    }

    public static string S(JsonObject j, string k, string def = "") =>
        j[k] is JsonValue v && v.TryGetValue<string>(out var s) ? s : def;
    /// <summary>
    /// Reads a number whether it came from the network (parsed) or was set in this app (int, long, double...).
    /// A value set as int does not answer TryGetValue&lt;long&gt;, so every number type is tried.
    /// </summary>
    static bool Num(JsonObject j, string k, out double d)
    {
        d = 0;
        if (j[k] is not JsonValue v) return false;
        if (v.TryGetValue<double>(out d)) return true;
        if (v.TryGetValue<long>(out var l)) { d = l; return true; }
        if (v.TryGetValue<int>(out var i)) { d = i; return true; }
        if (v.TryGetValue<float>(out var f)) { d = f; return true; }
        if (v.TryGetValue<uint>(out var u)) { d = u; return true; }
        if (v.TryGetValue<ulong>(out var ul)) { d = ul; return true; }
        if (v.TryGetValue<short>(out var sh)) { d = sh; return true; }
        if (v.TryGetValue<byte>(out var by)) { d = by; return true; }
        return double.TryParse(v.ToJsonString(), System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out d);
    }
    public static long L(JsonObject j, string k, long def = 0)
    {
        if (j[k] is JsonValue v && v.TryGetValue<long>(out var l)) return l;
        return Num(j, k, out var d) ? (long)d : def;
    }
    public static int I(JsonObject j, string k, int def = 0) => (int)L(j, k, def);
    public static double D(JsonObject j, string k, double def = 0) => Num(j, k, out var d) ? d : def;
    public static bool B(JsonObject j, string k) => j[k] is JsonValue v && v.TryGetValue<bool>(out var b) && b;

    public static long NowMs() => DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
}

public sealed class Conn : IDisposable
{
    public readonly Socket Sock;
    public readonly NetworkStream Net;
    public readonly BufferedStream In;
    public readonly BufferedStream Out;

    public Conn(Socket s)
    {
        Sock = s;
        Net = new NetworkStream(s, ownsSocket: true);
        In = new BufferedStream(Net, 1 << 20);
        Out = new BufferedStream(Net, 1 << 20);
    }

    string? _remoteIp;
    /// <summary>Read once and kept: a closed socket can't be asked any more (that crashed the status line).</summary>
    public string RemoteIp
    {
        get
        {
            if (_remoteIp != null) return _remoteIp;
            try { return _remoteIp = (Sock.RemoteEndPoint as IPEndPoint)?.Address.ToString() ?? ""; }
            catch { return ""; }
        }
    }

    public void Dispose()
    {
        try { Sock.Close(); } catch { }
    }
}

/// <summary>
/// This PC's addresses with their adapters' speeds. A PC on the same network by cable and by Wi-Fi uses the faster
/// one (a 100 Mbps cable is only ~12 MB/s; Wi-Fi can be several times that).
/// </summary>
public static class Lan
{
    public sealed record Addr(string Ip, string Net, long Mbps, bool Wired, string Name);

    static (long at, List<Addr> list) _cache = (0, new());
    /// <summary>The network just changed: the next look reads the addresses afresh (v0.2.3).</summary>
    public static void Clear() => _cache = (0, _cache.list);

    public static List<Addr> All()
    {
        if (Proto.NowMs() - _cache.at < 5000) return _cache.list;
        var list = new List<Addr>();
        try
        {
            foreach (var ni in System.Net.NetworkInformation.NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != System.Net.NetworkInformation.OperationalStatus.Up) continue;
                var t = ni.NetworkInterfaceType;
                bool wired = t == System.Net.NetworkInformation.NetworkInterfaceType.Ethernet || t == System.Net.NetworkInformation.NetworkInterfaceType.GigabitEthernet;
                bool wifi = t == System.Net.NetworkInformation.NetworkInterfaceType.Wireless80211;
                if (!wired && !wifi) continue;
                foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                {
                    if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                    var a = ua.Address.ToString();
                    if (a.StartsWith("169.254.")) continue;
                    list.Add(new Addr(a, Proto.Net(a), ni.Speed / 1_000_000, wired, ni.Name));
                }
            }
        }
        catch { }
        _cache = (Proto.NowMs(), list);
        return list;
    }

    /// <summary>A wired network adapter is up (then the PC never loses its internet to Wi-Fi Direct).</summary>
    public static bool HasCable() => All().Any(x => x.Wired);

    /// <summary>The faster local address on the network of <paramref name="remote"/>, only when there's a choice.</summary>
    public static string? BestLocalFor(string remote)
    {
        var same = All().Where(a => a.Net == Proto.Net(remote)).ToList();
        if (same.Count < 2) return null;
        return same.OrderByDescending(a => a.Mbps).First().Ip;
    }

    /// <summary>For discovery: each address with its speed, so phones can pick the fastest.</summary>
    public static System.Text.Json.Nodes.JsonArray ForPeers()
    {
        var arr = new System.Text.Json.Nodes.JsonArray();
        foreach (var a in All()) arr.Add(Proto.Obj(("ip", a.Ip), ("mbps", a.Mbps), ("wired", a.Wired)));
        return arr;
    }

    /// <summary>A line for the test log when this PC is on one network both ways.</summary>
    static bool _choiceShown;
    /// <summary>Once per session (it doesn't change between tests).</summary>
    public static string? Choice()
    {
        if (_choiceShown) return null;
        var c = ChoiceText();
        if (c != null) _choiceShown = true;
        return c;
    }

    static string? ChoiceText()
    {
        foreach (var g in All().GroupBy(a => a.Net).Where(g => g.Count() > 1 && g.Any(a => a.Wired) && g.Any(a => !a.Wired)))
        {
            var c = g.First(a => a.Wired); var w = g.First(a => !a.Wired);
            var best = c.Mbps >= w.Mbps ? c : w;
            return $"This PC is on the router by cable ({Fmt.MB(c.Mbps)} max) and Wi-Fi ({Fmt.MB(w.Mbps)} max): using {(best.Wired ? "the cable" : "Wi-Fi")}";
        }
        var only = All().FirstOrDefault(a => a.Wired && a.Mbps > 0 && a.Mbps <= 100);
        return only != null ? $"This PC's cable runs at only {Fmt.MB(only.Mbps)} max (a 100 Mbps link): a Cat5e/Cat6 cable on a gigabit port gives ~110 MB/s" : null;
    }
}
