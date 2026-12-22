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
        if (tag.Length == 0 || l.Length < 13 || l.Contains(Divider)) return l;
        return l[..13] + tag + l[13..];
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
        return best;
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
                        if (pct >= lastPct + 25 && pct < 100) { lastPct = pct; say($"Downloading Velox {best}: {pct}%"); }
                    }
                }
            }
            File.Move(tmp, dest, true);
            say($"Velox {best} downloaded: close this Velox and run {name}");
            try { Process.Start(new ProcessStartInfo("explorer.exe", $"/select,\"{dest}\"") { UseShellExecute = true }); } catch { }
        }
        catch (Exception e) { Dbg.Log("update", "download: " + e.Message); say("Couldn't download the update (" + e.Message + "); opening Releases"); OpenReleases(); }
        finally { Interlocked.Exchange(ref _downloading, 0); }
    });

    /// <summary>A newer Velox on GitHub ("0.1.14"), or null. Checked quietly at start (and when a device says so).</summary>
    public static volatile string? Newer;

    public static void CheckUpdate(int delayMs = 5000) => Task.Run(async () =>
    {
        try
        {
            await Task.Delay(delayMs);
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

    const string RuleName = "Velox (all versions)";

    /// <summary>
    /// One firewall rule for Velox's ports (47700 finding devices, 47701 transfers) on every network, so new
    /// versions don't each need their own entry. Windows asks once for admin permission.
    /// </summary>
    public static void EnsureFirewallRule(bool ask)
    {
        try
        {
            if (RuleExists()) return;
            if (!ask) return;
            var cmd = $"netsh advfirewall firewall add rule name=\"{RuleName}\" dir=in action=allow protocol=TCP localport=47701 profile=any & " +
                      $"netsh advfirewall firewall add rule name=\"{RuleName}\" dir=in action=allow protocol=UDP localport=47700 profile=any";
            var p = Process.Start(new ProcessStartInfo("cmd.exe", "/c " + cmd) { UseShellExecute = true, Verb = "runas", WindowStyle = ProcessWindowStyle.Hidden });
            p?.WaitForExit(15000);
            Dbg.Log("firewall", RuleExists() ? "rule added" : "rule not added");
        }
        catch (Exception e) { Dbg.Log("firewall", "not added: " + e.Message); }   // "No" on Windows' prompt
    }

    public static bool RuleExists()
    {
        try
        {
            var p = Process.Start(new ProcessStartInfo("netsh", $"advfirewall firewall show rule name=\"{RuleName}\"")
            { UseShellExecute = false, RedirectStandardOutput = true, CreateNoWindow = true });
            if (p == null) return false;
            var o = p.StandardOutput.ReadToEnd(); p.WaitForExit(5000);
            return o.Contains("47701");
        }
        catch { return false; }
    }
}
