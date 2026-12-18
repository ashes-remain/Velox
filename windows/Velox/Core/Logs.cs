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
    public static string? CollectBoth(Peer p, out string text)
    {
        string theirs;
        var t = Node.Expect("log:" + p.Id);
        if (Node.Send(p, Proto.Obj(("t", "log_req"))))
        {
            var r = Node.Await("log:" + p.Id, t, 8000);
            theirs = r != null ? Proto.S(r, "text") : $"({p.Name} didn't answer)";
        }
        else { Node.Pending.TryRemove("log:" + p.Id, out _); theirs = $"({p.Name} isn't connected)"; }
        text = $"===== {Node.MyName} =====\n{Dbg.Text()}\n\n===== {p.Name} =====\n{theirs}\n";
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

    /// <summary>A newer Velox on GitHub ("0.1.14"), or null. Checked quietly once at start.</summary>
    public static volatile string? Newer;

    public static void CheckUpdate() => Task.Run(async () =>
    {
        try
        {
            await Task.Delay(5000);
            using var http = new HttpClient { Timeout = TimeSpan.FromSeconds(10) };
            http.DefaultRequestHeaders.UserAgent.ParseAdd("Velox/" + Proto.Version);
            var a = JsonNode.Parse(await http.GetStringAsync("https://api.github.com/repos/ashes-remain/Velox/releases?per_page=5")) as JsonArray;
            string? best = null;
            if (a != null)
                foreach (var r in a)
                {
                    var v = (r?["tag_name"]?.GetValue<string>() ?? "").TrimStart('v').Split('-')[0];
                    if (NewerThan(v, best ?? Proto.Version)) best = v;
                }
            Newer = best;
            Dbg.Log("update", "latest on GitHub: " + (best ?? "this one"));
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
