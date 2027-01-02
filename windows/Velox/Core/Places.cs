using System.Text.RegularExpressions;

namespace Velox.Core;

/// <summary>Where Velox keeps its own things (v0.2.5.8, the owner's rule: one folder). Settings and keys move in a later version.</summary>
public static class Places
{
    static string Local => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Velox");
    static string Old => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Velox");
    static int _moved, _movedRec;

    /// <summary>The running log, one file per day.</summary>
    public static string Logs
    {
        get
        {
            var to = Path.Combine(Local, "logs");
            if (Interlocked.Exchange(ref _moved, 1) == 0) Move(Path.Combine(Old, "logs"), to);
            return to;
        }
    }
    public static string Recordings
    {
        get
        {
            var to = Path.Combine(Local, "recordings");
            if (Interlocked.Exchange(ref _movedRec, 1) == 0) Move(Path.Combine(Old, "recordings"), to);
            return to;
        }
    }
    public static string Folder => Local;
    public static string Crash => Path.Combine(Local, "crash.log");

    /// <summary>Copied once; the old files stay where they were until they age out.</summary>
    static void Move(string from, string to)
    {
        try
        {
            if (!Directory.Exists(from) || Directory.Exists(to)) return;
            Directory.CreateDirectory(to);
            foreach (var f in Directory.GetFiles(from)) try { File.Copy(f, Path.Combine(to, Path.GetFileName(f)), false); } catch { }
        }
        catch { }
    }
}

/// <summary>
/// Takes names and addresses out of a recording (v0.2.5.8). Every name is remembered from the moment it's seen: the router's name can't be
/// asked while the card is off the router, and that's how one got through on 2 January. No Windows in here, so it's tested on its own.
/// </summary>
public sealed class NameHider
{
    readonly Dictionary<string, string> _names = new(StringComparer.OrdinalIgnoreCase); readonly object _l = new();
    public void Add(string? name, string by)
    {
        if (name?.Trim() is not { Length: > 1 } n) return;
        lock (_l)
        {
            if (!_names.TryAdd(n, by)) return;
            // Windows writes a network's name as bytes in some places.
            var b = System.Text.Encoding.UTF8.GetBytes(n); if (b.Length > 3) { _names.TryAdd(Convert.ToHexString(b), by); _names.TryAdd(BitConverter.ToString(b), by); _names.TryAdd(string.Join(" ", b.Select(x => x.ToString("X2"))), by); }
            _sorted = null;
        }
    }
    (Regex rx, string by)[]? _sorted;
    public string Hide(string s)
    {
        s = Regex.Replace(s, @"(?<!driver )(?<![\d.])\d{1,3}(?:\.\d{1,3}){3}(?![\d.]*\d)", m => m.Value.Split('.').All(x => int.Parse(x) < 256) ? "(address)" : m.Value);
        s = Regex.Replace(s, @"\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\b", "(address)");
        s = Regex.Replace(s, @"DIRECT-[^\s;,·""]+", "(group)");
        s = Regex.Replace(s, @"(?<![0-9A-Za-z-])(?=[0-9A-Fa-f]*[A-Fa-f])[0-9A-Fa-f]{12}(?![0-9A-Za-z])", "(address)");
        s = Regex.Replace(s, @"\b(?:fe80|fd[0-9a-f]{2}|2[0-9a-f]{3}):[0-9a-f:]*:[0-9a-f:]+", "(address)", RegexOptions.IgnoreCase);
        s = Regex.Replace(s, @"(\b\w*ssid\w*\s*(?:name)?\s*[:=]\s*)(?!\()(?:""[^""]*""|'[^']*'|[^\t,;|\])}]+)", "$1(network)", RegexOptions.IgnoreCase);
        (Regex rx, string by)[] l;
        lock (_l) l = _sorted ??= _names.OrderByDescending(x => x.Key.Length).Select(x => (new Regex($@"(?<![\p{{L}}\p{{N}}]){Regex.Escape(x.Key)}(?![\p{{L}}\p{{N}}])", RegexOptions.IgnoreCase), x.Value)).ToArray();
        foreach (var (rx, by) in l) s = rx.Replace(s, by);
        // What another device calls itself over Wi-Fi Direct: a stranger's TV too.
        s = Regex.Replace(s, @"(?<=\((?:found|in sight): )[^)]+", "(device)");
        return Regex.Replace(s, @"""[^""]*""(?= (?:wants to join|is in after|· paired))|(?<=in sight after [\d.]+ s: )""[^""]*""|(?<=pairing with )""[^""]*""|(?<=look(?:s|ing) for )""[^""]*""|(?<=doesn't see )""[^""]*""|(?<=seen by others as )""[^""]*""", "\"(device)\"");
    }
}
