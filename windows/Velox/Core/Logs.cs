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

    public static string? CollectBoth(Peer p, out string text, bool latest = false)
    {
        string theirs;
        var t = Node.Expect("log:" + p.Id);
        if (Node.Send(p, Proto.Obj(("t", "log_req"))))
        {
            var r = Node.Await("log:" + p.Id, t, 8000);
            theirs = r != null ? Proto.S(r, "text") : $"({p.Name} didn't answer)";
        }
        else { Node.Pending.TryRemove("log:" + p.Id, out _); theirs = $"({p.Name} isn't connected)"; }
        text = $"===== {Node.MyName} =====\n{Sections(Dbg.Text(), latest)}\n\n===== {p.Name} =====\n{Sections(theirs, latest)}\n";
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

    /// <summary>
    /// Downloads the newest Velox for Windows (always the newest release, never "the next one" or another device's
    /// version) straight into Downloads\Velox and shows it in Explorer. The link is built from the fixed file names.
    /// The Releases page opens only if the download itself fails, with the reason.
    /// </summary>
    public static void DownloadExe(Action<string> say) => Task.Run(async () =>
    {
        if (Interlocked.Exchange(ref _downloading, 1) == 1) { say("The update is already downloading…"); return; }
        string? tag = null;
        try
        {
            using var http = new HttpClient { Timeout = TimeSpan.FromMinutes(10) };
            http.DefaultRequestHeaders.UserAgent.ParseAdd("Velox/" + Proto.Version);
            tag = await NewestTag(http) ?? NewestTagName;
            if (tag == null) { say("Couldn't read GitHub's release list; opening Releases"); OpenReleases(); return; }
            NewestTagName = tag;
            var best = Ver(tag);
            if (!NewerThan(best, Proto.Version)) { say($"This PC already runs the newest Velox ({Proto.Version})"); Newer = null; return; }
            var name = $"Velox-{tag.TrimStart('v')}-win-x64.exe";
            var url = $"https://github.com/ashes-remain/Velox/releases/download/{tag}/{name}";
            Directory.CreateDirectory(Files.ReceiveRoot);
            var dest = Path.Combine(Files.ReceiveRoot, name);
            var tmp = dest + ".part";
            say($"Downloading Velox {best} into Downloads\\Velox…");
            Dbg.Log("update", "downloading " + url);
            using (var resp = await http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead))
            {
                if (!resp.IsSuccessStatusCode) throw new Exception($"GitHub answered {(int)resp.StatusCode} for {name}");
                long total = resp.Content.Headers.ContentLength ?? 0, got = 0; int lastPct = 0;
                await using var src = await resp.Content.ReadAsStreamAsync();
                await using (var dst = File.Create(tmp))
                {
                    var buf = new byte[1 << 16]; int n;
                    while ((n = await src.ReadAsync(buf)) > 0)
                    {
                        await dst.WriteAsync(buf.AsMemory(0, n)); got += n;
                        int pct = total > 0 ? (int)(got * 100 / total) : 0;
                        Updating = total > 0 ? $"Downloading… {pct} %" : $"Downloading… {Fmt.Size(got)}";
                        if (pct >= lastPct + 25 && pct < 100) { lastPct = pct; say($"Downloading Velox {best}: {pct}%"); }
                    }
                }
            }
            File.Move(tmp, dest, true);
            Updating = "Restarting into the new version…";
            say($"Velox {best} downloaded: restarting into it");
            // The new one is newer, so it asks this one to close and takes over (App.xaml.cs).
            try { Process.Start(new ProcessStartInfo(dest) { UseShellExecute = true }); }
            catch (Exception e)
            {
                Dbg.Log("update", "start: " + e.Message); Updating = $"Downloaded: close this Velox and run {name}"; say(Updating);
                try { Process.Start(new ProcessStartInfo("explorer.exe", $"/select,\"{dest}\"") { UseShellExecute = true }); } catch { }
            }
        }
        catch (Exception e) { Updating = ""; Dbg.Log("update", "download: " + e.Message); say("Couldn't download the update (" + e.Message + "); opening Releases"); OpenReleases(); }
        finally { Interlocked.Exchange(ref _downloading, 0); }
    });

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
