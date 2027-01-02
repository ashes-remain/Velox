using System.Diagnostics;
using System.Net.Http;
using System.Text.Json.Nodes;

namespace Velox.Core;

/// <summary>"Collect both logs", the update check, the Releases link and the one firewall rule.</summary>
public static class Logs
{
    public const string Divider = "━━━━━━";

    /// <summary>The four entries of the one log menu (v0.2.4), the same in the chat's ⋮ and in the speed panel, on phone and PC.</summary>
    public static readonly (string kind, string label)[] Kinds = { ("hour2", "Collect both: last hour"), ("all", "Both logs: everything"), ("hour", "All logs: last hour"), ("half", "All logs: last 12 hours") };

    /// <summary>
    /// This PC's part. With [p]: only lines about the two (and about this PC itself); lines with other devices are left
    /// out and counted. A line Velox can't place stays in.
    /// </summary>
    public static string Part(string kind, Peer? p)
    {
        try { Battery.SoFar(); } catch { }
        var all = Dbg.All(); var now = DateTime.Now;
        DateTime from = kind switch { "hour" or "hour2" => now.AddHours(-1), "half" => now.AddHours(-12), _ => DateTime.MinValue };
        var l = all;
        if (from > DateTime.MinValue)
        {
            // A test that was running at that moment is taken from its beginning.
            var d = all.LastOrDefault(x => x.at >= from.AddMinutes(-10) && x.at <= from && x.text.Contains(Divider + " Test "));
            if (d.text != null && !all.Any(x => x.at >= d.at && x.at <= from && (x.text.Contains("Done in ") || x.text.Contains("Speed test:")))) from = d.at;
            l = all.Where(x => x.at >= from).ToList();
        }
        // The last hour is this version's only: what an older one wrote says nothing about it.
        if (kind is "hour" or "hour2" && l.FindLastIndex(x => x.text.Contains("──── Updated from")) is > 0 and var up) l = l.Skip(up).ToList();
        var left = new Dictionary<string, int>();
        if (p != null)
        {
            var me = Dbg.Id8(p); var others = Node.AllPeers().Where(q => !ReferenceEquals(q, p) && q.Name != p.Name && q.Name.Length > 2).ToList();
            l = l.Where(x =>
            {
                var who = Dbg.Whose(x.text);
                var o = who == me || x.text.Contains(Divider) || x.text.Contains(p.Name) ? null
                    : who.Length > 0 ? others.FirstOrDefault(q => Dbg.Id8(q) == who)?.Name ?? "another device" : others.FirstOrDefault(q => x.text.Contains(q.Name))?.Name;
                if (o != null) left[o] = left.GetValueOrDefault(o) + 1;
                return o == null;
            }).ToList();
        }
        var sb = new System.Text.StringBuilder($"===== {Node.MyName} =====\n{Dbg.Head()}");
        if (left.Count > 0) sb.Append("Left out: " + string.Join(", ", left.OrderByDescending(x => x.Value).Select(x => $"{x.Value} line{(x.Value == 1 ? "" : "s")} with {x.Key}")) + "\n");
        if (kind == "half" && l.Where(x => x.text.Contains("[battery] last ")).ToList() is { Count: > 0 } bat) sb.Append("\nBattery, hour by hour:\n" + string.Join("\n", bat.Select(x => Dbg.Plain(x.text).Replace(" [battery] last ", "  "))) + "\n");
        sb.Append('\n');
        int newest = l.FindLastIndex(x => x.text.Contains(Divider + " Test "));
        var rs = LiveTest.RoutesOf(l.Select(x => x.text));
        for (int i = 0; i < l.Count; i++) sb.Append(Tag(Dbg.Plain(l[i].text), rs[i])).Append(i == newest ? " (newest)\n" : "\n");
        if (l.Count == 0) sb.Append("(nothing in that time)\n");
        return sb.ToString();
    }
    /// <summary>"[Router]", "[Direct]" or "[Hotspot]" after a line's time, so plain-text logs scan like the colours.</summary>
    static string Tag(string l, string route)
    {
        var tag = route switch { "router" => "[Router] ", "direct" or "hotspot" => "[Hotspot] ", Wfd.Key => "[Wi-Fi Direct] ", _ => "" };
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
        return string.Join("\n", lines.Skip(best).Take((end < 0 ? Math.Min(lines.Count, best + 400) : end) - best).ToList() is var part ? part.Zip(LiveTest.RoutesOf(part), Tag) : Enumerable.Empty<string>());
    }

    /// <summary>The other device's part, already sorted there; it may be between two networks right now, so up to 20 s for the connection.</summary>
    static string Theirs(Peer p, string kind, int wait = 20_000)
    {
        if (p.Control == null && !Node.AwaitControl(p, wait)) return $"({p.Name} isn't connected)";
        if (!Trust.IsOpen(p)) return p.Control is { Trusted: false } ? $"({p.Name} isn't accepted on this PC: send it something first)" : $"({p.Name} hasn't accepted this PC yet)";
        var t = Node.Expect("log:" + p.Id);
        if (!Node.Send(p, Proto.Obj(("t", "log_req"), ("kind", kind), ("save", false)))) { Node.Pending.TryRemove("log:" + p.Id, out _); return $"({p.Name} isn't connected)"; }
        var r = Node.Await("log:" + p.Id, t, 12_000);
        if (r == null) return $"({p.Name} didn't answer)";
        var text = Proto.S(r, "text");
        return Proto.I(r, "v") >= 2 ? text : $"===== {p.Name} (an older Velox: it sends everything) =====\n{text}";
    }

    /// <summary>
    /// What a log's file is called (v0.2.5.2, the owner's rule): the time it was taken, the two devices, what's in it, Velox last.
    /// No spaces: dots, a dash between the parts, a plus between things that belong together. [test]: the log of one test.
    /// </summary>
    public static (string name, string head) NameOf(string text, string me, string? other, int others, bool test, DateTime at)
    {
        var R = System.Globalization.CultureInfo.InvariantCulture;
        static string Rx(string s, string p, string by) => System.Text.RegularExpressions.Regex.Replace(s, p, by);
        static string Clean(string s)
        {
            s = Rx(Rx(Rx(s, @"[\s\-+/\\:*?""<>|']+", "."), @"[^\p{L}\p{N}._()]", ""), @"\.{2,}", ".").Trim('.');
            s = (s.Length > 20 ? s[..20] : s).TrimEnd('.'); return s.Length == 0 ? "device" : s;
        }
        static string N(int k, string w) => $"{k}.{w}{(k == 1 ? "" : "s")}";
        var parts = System.Text.RegularExpressions.Regex.Split(text.Replace("\r\n", "\n"), "(?m)^===== ").Where(x => x.Trim().Length > 0).ToList(); var lines = (parts.FirstOrDefault() ?? "").Split('\n');
        int tests = lines.Count(l => l.Contains(Divider + " Test "));
        int files = lines.Sum(l => System.Text.RegularExpressions.Regex.Match(l, @"\[xfer\] (?:Received|Sent) (\d+) files? ") is { Success: true } m && !System.Text.RegularExpressions.Regex.IsMatch(l, @"velox-logs-|-Velox\.\d|Velox-\d") ? int.Parse(m.Groups[1].Value) : 0);
        int broke = lines.Count(l => System.Text.RegularExpressions.Regex.IsMatch(l, "link( with .+)? broke at "));
        var t = System.Text.RegularExpressions.Regex.Match(text, Divider + @" (Test \d+) · [\d:]+ · (.+?) " + Divider);
        var bits = new[] { tests > 0 ? N(tests, "test") : "", files > 0 ? N(files, "file") : "", broke > 0 ? $"{broke}.broke.off" : "" }.Where(x => x.Length > 0).ToList();
        var what = test ? (t.Success ? Clean($"{t.Groups[1].Value} {t.Groups[2].Value}") : "1.test") : bits.Count > 0 ? string.Join("+", bits) : "no.tests.or.files";
        var vers = parts.Select(p => System.Text.RegularExpressions.Regex.Match(p, @"(?m)^Velox (\d+(?:\.\d+)+)")).Where(m => m.Success).Select(m => m.Groups[1].Value).Distinct().ToList(); if (vers.Count == 0) vers.Add(Proto.Version);
        var who = Clean(me) + (other != null ? "+" + Clean(other) : others > 0 ? "+" + N(others, "other") : "");
        var stamps = lines.Select(l => System.Text.RegularExpressions.Regex.Match(l, @"^(?:\d{8} )?(\d\d:\d\d):\d\d\.\d{3} ")).Where(m => m.Success).Select(m => m.Groups[1].Value).ToList();
        var head = $"Velox log · taken {at.ToString("d MMM yyyy, HH:mm", R)} · {me}{(other != null ? " and " + other : others > 0 ? $" and {others} other{(others == 1 ? "" : "s")}" : "")} · {what.Replace("+", ", ").Replace('.', ' ')}" +
            (stamps.Count > 0 ? $" · from {stamps[0]} to {stamps[^1]}" : "") + $" · Velox {string.Join(" and ", vers)}";
        return ($"{at.ToString("HH.mm.dd.MMM", R)}-{who}-{what}-Velox.{string.Join("+", vers)}", head);
    }

    /// <summary>The recordings that came along with the last log.</summary>
    public static volatile List<string> Brought = new();

    static string? Save(ref string text, string? other, int others = 0, bool test = false, List<FileInfo>? recs = null)
    {
        Brought = new();
        try
        {
            var (name, head) = NameOf(text, Node.MyName, other, others, test, DateTime.Now); text = head + "\n\n" + text;
            Directory.CreateDirectory(Files.ReceiveRoot);
            var f = Path.Combine(Files.ReceiveRoot, name + ".txt");
            for (int k = 2; File.Exists(f); k++) f = Path.Combine(Files.ReceiveRoot, $"{name}.{k}.txt");
            // A recording of the same hour comes along as a file of its own: too big to stand inside (v0.2.5.8).
            var got = new List<string>(); var stem = Path.GetFileNameWithoutExtension(f);
            foreach (var r in recs ?? new())
                try { var to = Path.Combine(Files.ReceiveRoot, $"{stem}.recording{(got.Count > 0 ? "." + (got.Count + 1) : "")}{r.Extension}"); File.Copy(r.FullName, to, true); got.Add(to); } catch (Exception e) { Dbg.Log("logs", "recording: " + e.Message); }
            if (got.Count > 0) { int nl = text.IndexOf('\n'); text = text[..nl] + "\nWi-Fi recording beside it: " + string.Join(", ", got.Select(Path.GetFileName)) + text[nl..]; Brought = got; }
            File.WriteAllText(f, text);
            return f;
        }
        catch (Exception e) { Dbg.Log("logs", e.Message); return null; }
    }

    /// <summary>One entry of the menu. "Both": this PC and [p]. "All": this PC and every device that's connected.</summary>
    public static string? Collect(string kind, Peer? p, out string text)
    {
        bool both = kind is "hour2" or "all";
        var sb = new System.Text.StringBuilder(Part(kind, both ? p : null));
        void Add(Peer q, int wait) { var x = Theirs(q, kind == "hour2" && !q.Lanes ? "hour" : kind, wait); sb.Append('\n').Append(x.StartsWith("(") ? $"===== {q.Name} =====\n{x}\n" : x); }
        if (both && p != null) { Add(p, 20_000); }
        var all = both && p != null ? new List<Peer>() : Node.AllPeers().Where(q => q.Control != null || ReferenceEquals(q, p)).ToList();
        foreach (var q in all) Add(q, 5_000);
        text = sb.ToString();
        return Save(ref text, both && p != null ? p.Name : all.Count == 1 ? all[0].Name : null, all.Count, recs: WifiRec.Files().Where(r => DateTime.Now - r.LastWriteTime < TimeSpan.FromHours(kind == "half" ? 12 : 1)).Take(3).ToList());
    }

    /// <summary>The test on one card, from both devices' logs ("" when it's in neither).</summary>
    public static string? CollectTest(Peer p, DateTime at, out string text)
    {
        var mine = Around(string.Join("\n", Dbg.All().Select(x => Dbg.Plain(x.text))), at); var raw = Theirs(p, "all"); var th = raw.StartsWith("(") ? raw : Around(raw, at);
        text = mine.Length == 0 && (th.Length == 0 || th.StartsWith("(")) ? ""
            : $"===== {Node.MyName} =====\n{(mine.Length > 0 ? mine : "(that test isn't in this log any more)")}\n\n===== {p.Name} =====\n{(th.Length > 0 ? th : "(that test isn't in this log any more)")}\n";
        return text.Length > 0 ? Save(ref text, p.Name, test: true) : null;
    }

    /// <summary>The other device asks for this PC's part.</summary>
    public static void Answer(ControlConn cc, Peer p, JsonObject j)
    {
        // "new" is an older Velox's "new since last time": it gets the last hour (v0.2.5).
        var kind = Proto.S(j, "kind", "all"); if (kind == "new") kind = "hour2"; bool both = kind is "hour2" or "all";
        cc.Send(Proto.Obj(("t", "log_resp"), ("v", 2), ("text", Part(kind, both ? p : null))));
        Dbg.Log("logs", $"sent this PC's log to {p.Name} ({kind})");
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
    /// <summary>The last try didn't work: "Try again", and the Releases page beside it (v0.2.5.5).</summary>
    public static volatile bool UpdateFailed;
    static CancellationTokenSource? _cancel;
    public static void CancelUpdate() { try { _cancel?.Cancel(); } catch { } }

    /// <summary>GitHub's own SHA-256 of a release file ("" if it can't be read: then there's no update).</summary>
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
            UpdatePercent = 0; Updating = "Checking…"; UpdateFailed = false;
            var (sha, size) = await Digest(http, tag, name);
            // Without GitHub's own checksum nothing is started (v0.2.5.5): the size alone says nothing about who made the file.
            if (sha.Length == 0) throw new Exception("GitHub didn't say what the file has to look like, so nothing was downloaded. Try again, or take it from the Releases page");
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
            Dbg.Log("update", $"{name} is ready (checked against GitHub's SHA-256)");
            UpdateReady = dest;
            Updating = $"Downloaded. Velox closes and opens again as {best}. Your chats and settings stay.";
            say($"Velox {best} is downloaded: press Restart now when it suits you");
        }
        catch (OperationCanceledException) { Updating = ""; Dbg.Log("update", "download stopped by you (it goes on from there next time)"); }
        catch (Exception e) { UpdateFailed = true; Updating = "Couldn't download it: " + e.Message; Dbg.Log("update", "download: " + e.Message); say("Couldn't download the update (" + e.Message + ")"); }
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
                .Where(f => System.Text.RegularExpressions.Regex.Match(Path.GetFileName(f), @"^Velox-(\d+(?:\.\d+)+)[^\\]*-win-x64( \(\d+\))?\.exe$") is { Success: true } m && NewerThan(Proto.Version, m.Groups[1].Value)).ToList();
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
