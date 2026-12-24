using System.Diagnostics;
using System.Net.Http;
using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>"Collect both logs", the update check, the Releases link and the one firewall rule.</summary>
public static class Logs
{
    /// <summary>
    /// Gets the other device's debug log and puts it after this PC's in one file (Downloads\Velox) and in
    /// <paramref name="text"/>. Returns the file, or null if it couldn't be written.
    /// </summary>
    public const string Divider = "━━━━━━";

    /// <summary>Marks the last test in a section "(newest)"; with [latest], keeps only that test onwards.</summary>
    public static string Sections(string log, bool latest)
    {
        var lines = log.Split('\n').ToList();
        int last = lines.FindLastIndex(l => l.Contains(Divider + " Test "));
        if (last < 0) return string.Join("\n", lines.Select(Tag));
        lines[last] = lines[last].TrimEnd() + " (newest)";
        if (latest) lines = lines.Skip(last).ToList();
        return string.Join("\n", lines.Select(Tag));
    }

    /// <summary>"[Router]", "[Direct]" or "[Hotspot]" after a line's time, so plain-text logs scan like the colours.</summary>
    static string Tag(string l)
    {
        var tag = LiveTest.RouteOf(l) switch { "router" => "[Router] ", "direct" => "[Direct] ", "hotspot" => "[Hotspot] ", _ => "" };
        if (tag.Length == 0 || l.Contains(Divider)) return l;
        // After the time, wherever it is (yesterday's lines start with a date); header lines have no time and get no tag.
        var m = System.Text.RegularExpressions.Regex.Match(l, @"^(?:\d{8} )?\d\d:\d\d:\d\d\.\d{3} ");
        return m.Success ? l[..m.Length] + tag + l[m.Length..] : l;
    }

    /// <summary>Only the test nearest to [at] in a log ("" if it isn't there any more).</summary>
    static string Around(string log, DateTime at)
    {
        var lines = log.Split('\n').ToList(); int best = -1; double near = 12 * 60;      // a test's card comes up to ~10 min after its first line
        for (int i = 0; i < lines.Count; i++)
        {
            if (!lines[i].Contains(Divider + " Test ")) continue;
            var m = System.Text.RegularExpressions.Regex.Match(lines[i], @"^(?:(\d{8}) )?(\d\d):(\d\d):(\d\d)");
            if (!m.Success) continue;
            var day = m.Groups[1].Success ? DateTime.ParseExact(m.Groups[1].Value, "yyyyMMdd", null) : DateTime.Today;
            var d = (at - day.Add(new TimeSpan(int.Parse(m.Groups[2].Value), int.Parse(m.Groups[3].Value), int.Parse(m.Groups[4].Value)))).TotalSeconds;
            if (d >= -20 && d < near) { near = d; best = i; }
        }
        if (best < 0) return "";
        int end = lines.FindIndex(best + 1, l => l.Contains(Divider + " Test "));
        return string.Join("\n", lines.Skip(best).Take((end < 0 ? Math.Min(lines.Count, best + 400) : end) - best).Select(Tag));
    }

    public static string? CollectBoth(Peer p, out string text, bool latest = false, DateTime? around = null)
    {
        string theirs;
        var t = Node.Expect("log:" + p.Id);
        if (Node.Send(p, Proto.Obj(("t", "log_req"))))
        {
            var r = Node.Await("log:" + p.Id, t, 8000);
            theirs = r != null ? Proto.S(r, "text") : $"({p.Name} didn't answer)";
        }
        else { Node.Pending.TryRemove("log:" + p.Id, out _); theirs = $"({p.Name} isn't connected)"; }
        text = around is { } at ? $"===== {Node.MyName} =====\n{Around(Dbg.Text(), at)}\n\n===== {p.Name} =====\n{(theirs.StartsWith("(") ? theirs : Around(theirs, at) is { Length: > 0 } x ? x : "(that test isn't in this log any more)")}\n"
            : $"===== {Node.MyName} =====\n{Sections(Dbg.Text(), latest)}\n\n===== {p.Name} =====\n{Sections(theirs, latest)}\n";
        try
        {
            Directory.CreateDirectory(Files.ReceiveRoot);
            var f = Path.Combine(Files.ReceiveRoot, $"velox-logs-{DateTime.Now:yyyyMMdd-HHmmss}.txt");
            File.WriteAllText(f, text);
            return f;
        }
        catch (Exception e) { Dbg.Log("logs", e.Message); return null; }
    }

    public static void OpenReleases()
    {
        try { Process.Start(new ProcessStartInfo("https://github.com/ashes-remain/Velox/releases") { UseShellExecute = true }); } catch { }
    }

    static int _downloading;

    /// <summary>
    /// v0.2.0: the newest release from GitHub's public release feed (not the API: its ~60 checks an hour are shared by
    /// every device on one connection). Returns its tag ("v0.2.0-beta") or null.
    /// </summary>
    static async Task<string?> NewestTag(HttpClient http)
    {
        var xml = await http.GetStringAsync("https://github.com/ashes-remain/Velox/releases.atom");
        string? best = null;
        foreach (System.Text.RegularExpressions.Match m in System.Text.RegularExpressions.Regex.Matches(xml, "/releases/tag/(v[0-9][^\"<>/]*)"))
        {
            var t = m.Groups[1].Value;
            if (best == null || NewerThan(Ver(t), Ver(best))) best = t;
        }
        if (best != null) NewerNotes = NotesOf(xml, best);
        return best;
    }

    /// <summary>The first lines of the newest release's notes.</summary>
    public static volatile List<string> NewerNotes = new();
    /// <summary>What the update is doing right now ("Downloading… 43 %").</summary>
    public static volatile string Updating = "";

    static List<string> NotesOf(string xml, string tag)
    {
        try
        {
            var entry = xml.Split("<entry>").FirstOrDefault(x => x.Contains($"/releases/tag/{tag}\"")) ?? "";
            var m = System.Text.RegularExpressions.Regex.Match(entry, "<content[^>]*>(.*?)</content>", System.Text.RegularExpressions.RegexOptions.Singleline);
            var body = System.Net.WebUtility.HtmlDecode(m.Groups[1].Value);
            int from = Math.Max(0, body.IndexOf("Done", StringComparison.Ordinal));
            return System.Text.RegularExpressions.Regex.Matches(body[from..], "<li>(.*?)</li>", System.Text.RegularExpressions.RegexOptions.Singleline)
                .Select(x => System.Net.WebUtility.HtmlDecode(System.Text.RegularExpressions.Regex.Replace(x.Groups[1].Value, "<[^>]+>", "")).Trim())
                .Select(x => System.Text.RegularExpressions.Regex.Replace(x, @"\s+", " ")).Where(x => x.Length > 3).Take(4).ToList();
        }
        catch { return new List<string>(); }
    }

    /// <summary>"v0.2.0-beta" → "0.2.0".</summary>
    public static string Ver(string tag) => tag.TrimStart('v').Split('-')[0];

    /// <summary>The newest release's tag, from the last check.</summary>
    public static volatile string? NewestTagName;

    /// <summary>How far the download is (-1: none running), and the new exe once it's here and right.</summary>
    public static volatile int UpdatePercent = -1;
    public static volatile string? UpdateReady;
    static CancellationTokenSource? _cancel;
    public static void CancelUpdate() { try { _cancel?.Cancel(); } catch { } }

    /// <summary>GitHub's own SHA-256 of a release file ("" if it can't be read: then only the size is checked).</summary>
    static async Task<(string sha, long size)> Digest(HttpClient http, string tag, string name)
    {
        try
        {
            var j = JsonNode.Parse(await http.GetStringAsync($"https://api.github.com/repos/ashes-remain/Velox/releases/tags/{tag}")) as JsonObject;
            var a = (j?["assets"] as JsonArray)?.OfType<JsonObject>().FirstOrDefault(x => Proto.S(x, "name") == name);
            if (a == null) return ("", 0);
            var d = Proto.S(a, "digest");
            return (d.StartsWith("sha256:") ? d[7..].ToLowerInvariant() : "", Proto.L(a, "size"));
        }
        catch (Exception e) { Dbg.Log("update", "GitHub's checksum: " + e.Message); return ("", 0); }
    }

    static string Sha(string file) { using var f = File.OpenRead(file); return Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(f)).ToLowerInvariant(); }

    /// <summary>
    /// [Update now] (v0.2.3): the file that's already here and right is used, never downloaded twice; an unfinished one
    /// goes on where it stopped. It's checked against GitHub's own SHA-256 before it may start. Then [Restart now].
    /// </summary>
    public static void UpdateNow(Action<string> say) => Task.Run(async () =>
    {
        if (UpdateReady is { } ready && File.Exists(ready)) { Restart(ready, say); return; }
        if (Interlocked.Exchange(ref _downloading, 1) == 1) { say("The update is already downloading…"); return; }
        _cancel = new CancellationTokenSource(); var ct = _cancel.Token;
        try
        {
            using var http = new HttpClient { Timeout = TimeSpan.FromMinutes(20) };
            http.DefaultRequestHeaders.UserAgent.ParseAdd("Velox/" + Proto.Version);
            var tag = await NewestTag(http) ?? NewestTagName;
            if (tag == null) { say("Couldn't read GitHub's release list; opening Releases"); OpenReleases(); return; }
            NewestTagName = tag;
            var best = Ver(tag);
            if (!NewerThan(best, Proto.Version)) { say($"This PC already runs the newest Velox ({Proto.Version})"); Newer = null; return; }
            var name = $"Velox-{tag.TrimStart('v')}-win-x64.exe";
            var url = $"https://github.com/ashes-remain/Velox/releases/download/{tag}/{name}";
            Directory.CreateDirectory(Files.ReceiveRoot);
            var dest = Path.Combine(Files.ReceiveRoot, name); var tmp = dest + ".part";
            UpdatePercent = 0; Updating = "Checking…";
            var (sha, size) = await Digest(http, tag, name);
            bool Right(string f) { var fi = new FileInfo(f); return fi.Exists && fi.Length > 0 && (size == 0 || fi.Length == size) && (sha.Length == 0 || Sha(f) == sha); }
            if (sha.Length > 0 && Right(dest)) Dbg.Log("update", $"{name} is already here and right: no download");
            else
            {
                Dbg.Log("update", "downloading " + url);
                for (int round = 0; round < 2; round++)
                {
                    long have = round == 0 && sha.Length > 0 && File.Exists(tmp) ? new FileInfo(tmp).Length : 0;
                    if (size > 0 && have >= size) have = 0;
                    var req = new HttpRequestMessage(HttpMethod.Get, url);
                    if (have > 0) { req.Headers.Range = new System.Net.Http.Headers.RangeHeaderValue(have, null); Dbg.Log("update", $"going on at {Fmt.Size(have)}"); }
                    using var resp = await http.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct);
                    if (!resp.IsSuccessStatusCode) throw new Exception($"GitHub answered {(int)resp.StatusCode} for {name}");
                    if (have > 0 && resp.StatusCode != System.Net.HttpStatusCode.PartialContent) have = 0;
                    long total = size > 0 ? size : have + (resp.Content.Headers.ContentLength ?? 0), got = have; long t0 = Proto.NowMs();
                    await using (var src = await resp.Content.ReadAsStreamAsync(ct))
                    await using (var dst = new FileStream(tmp, have > 0 ? FileMode.Append : FileMode.Create, FileAccess.Write, FileShare.None))
                    {
                        var buf = new byte[1 << 16]; int n;
                        while ((n = await src.ReadAsync(buf, ct)) > 0)
                        {
                            await dst.WriteAsync(buf.AsMemory(0, n), ct); got += n;
                            double secs = Math.Max(0.5, (Proto.NowMs() - t0) / 1000.0);
                            UpdatePercent = total > 0 ? (int)(got * 100 / total) : 0;
                            Updating = $"{UpdatePercent} % · {Fmt.Size(got)}{(total > 0 ? " of " + Fmt.Size(total) : "")} · {Fmt.N((got - have) / 1e6 / secs)} MB/s";
                        }
                    }
                    if (Right(tmp)) break;
                    File.Delete(tmp);
                    if (round == 1) throw new Exception("the file isn't the one GitHub published (its checksum differs), so it wasn't kept");
                    Dbg.Log("update", "the file wasn't right: once more from the start");
                }
                File.Move(tmp, dest, true);
            }
            Dbg.Log("update", $"{name} is ready ({(sha.Length > 0 ? "checked against GitHub's SHA-256" : "GitHub's checksum couldn't be read: size only")})");
            UpdateReady = dest;
            Updating = $"Downloaded. Velox closes and opens again as {best}. Your chats and settings stay.";
            say($"Velox {best} is downloaded: press Restart now when it suits you");
        }
        catch (OperationCanceledException) { Updating = ""; Dbg.Log("update", "download stopped by you (it goes on from there next time)"); }
        catch (Exception e) { Updating = "Couldn't download it: " + e.Message; Dbg.Log("update", "download: " + e.Message); say("Couldn't download the update (" + e.Message + ")"); }
        finally { UpdatePercent = -1; Interlocked.Exchange(ref _downloading, 0); }
    });

    static void Restart(string exe, Action<string> say)
    {
        if (Volatile.Read(ref Node.ActiveBulk) > 0 || Race.Running)
        {
            Updating = "Restarts as soon as this transfer or test is done";
            while (Volatile.Read(ref Node.ActiveBulk) > 0 || Race.Running) Thread.Sleep(1000);
            Thread.Sleep(1500);
        }
        Updating = "Restarting into the new version…";
        // The new one is newer, so it asks this one to close and takes over (App.xaml.cs).
        try { Process.Start(new ProcessStartInfo(exe) { UseShellExecute = true }); }
        catch (Exception e)
        {
            Dbg.Log("update", "start: " + e.Message); Updating = $"Couldn't start it: close this Velox and open {Path.GetFileName(exe)}"; say(Updating);
            try { Process.Start(new ProcessStartInfo("explorer.exe", $"/select,\"{exe}\"") { UseShellExecute = true }); } catch { }
        }
    }

    /// <summary>Older Velox downloads in Velox's own folder: never the running one, never a newer one.</summary>
    public static List<string> OldDownloads()
    {
        try
        {
            var me = Environment.ProcessPath ?? "";
            return Directory.GetFiles(Files.ReceiveRoot, "Velox-*").Where(f => !f.Equals(me, StringComparison.OrdinalIgnoreCase))
                .Where(f => System.Text.RegularExpressions.Regex.Match(Path.GetFileName(f), @"^Velox-(\d+\.\d+\.\d+)[^\\]*-win-x64( \(\d+\))?\.exe$") is { Success: true } m && NewerThan(Proto.Version, m.Groups[1].Value)).ToList();
        }
        catch { return new(); }
    }

    /// <summary>A newer Velox on GitHub ("0.1.14"), or null. Checked quietly at start (and when a device says so).</summary>
    public static volatile string? Newer;

    public static void CheckUpdate(int delayMs = 5000) => Task.Run(async () =>
    {
        await Task.Delay(delayMs);
        // At start, then twice a day (the PC app can stay in the tray for weeks).
        if (delayMs > 0) _ = Task.Run(async () => { while (true) { await Task.Delay(TimeSpan.FromHours(12)); CheckUpdate(0); } });
        try
        {
            using var http = new HttpClient { Timeout = TimeSpan.FromSeconds(10) };
            http.DefaultRequestHeaders.UserAgent.ParseAdd("Velox/" + Proto.Version);
            var tag = await NewestTag(http);
            NewestTagName = tag;
            Newer = tag != null && NewerThan(Ver(tag), Proto.Version) ? Ver(tag) : null;
            Dbg.Log("update", "newest on GitHub: " + (tag ?? "?") + (Newer == null ? " (this one or older)" : ""));
        }
        catch (Exception e) { Dbg.Log("update", "check failed: " + e.Message); }
    });

    /// <summary>"Collect both logs" on the other device: this PC keeps its own copy too.</summary>
    public static void SaveOwn(Peer p)
    {
        try
        {
            Directory.CreateDirectory(Files.ReceiveRoot);
            var f = Path.Combine(Files.ReceiveRoot, $"velox-log-{DateTime.Now:yyyyMMdd-HHmmss}.txt");
            File.WriteAllText(f, $"===== {Node.MyName} (collected by {p.Name}) =====\n{Sections(Dbg.Text(), false)}\n");
            Dbg.Log("logs", $"saved this PC's log as {Path.GetFileName(f)} (asked by {p.Name})");
        }
        catch (Exception e) { Dbg.Log("logs", "save: " + e.Message); }
    }

    /// <summary>"0.1.14" &gt; "0.1.13" (numbers compared, not text).</summary>
    public static bool NewerThan(string a, string b)
    {
        int[] P(string s) => s.Split('.').Select(x => int.TryParse(x, out var n) ? n : 0).ToArray();
        var x = P(a); var y = P(b);
        for (int i = 0; i < Math.Max(x.Length, y.Length); i++)
        {
            int d = (i < x.Length ? x[i] : 0) - (i < y.Length ? y[i] : 0);
            if (d != 0) return d > 0;
        }
        return false;
    }
}
