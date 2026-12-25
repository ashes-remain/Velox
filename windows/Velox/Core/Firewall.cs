using System.Diagnostics;

namespace Velox.Core;

/// <summary>
/// Windows' firewall and Velox (v0.2.2). Velox's own rule covers its two ports (47700 finding devices, 47701 transfers)
/// on every kind of network and for every version, so Windows never has to ask. It's added before Velox starts
/// listening (one admin question, on the first start), and the real rules are read at every start (reading needs no
/// admin): a missing rule, or a block rule Windows made for Velox, shows one clear line with [Fix].
/// </summary>
public static class Firewall
{
    const string RuleName = "Velox (all versions)";
    static readonly ManualResetEventSlim Ready = new();

    /// <summary>What's wrong, in plain words ("" when nothing is).</summary>
    public static volatile string Problem = "";
    public static event Action? Changed;

    /// <summary>Listening waits for this (1.5 minutes at most, if the admin question stays unanswered).</summary>
    public static void WaitReady() => Ready.Wait(90_000);

    /// <summary>At every start, in the background.</summary>
    public static void Begin() => new Thread(() =>
    {
        try
        {
            if (!HasRule() && Settings.Get("fw_asked") != Proto.Version)
            {
                // Velox's own rule, before anything listens. "No" is fine too: the line with [Fix] stays. Asked once per
                // version (v0.2.3): "once ever" was remembered from an old version that added no rule, so Windows asked instead.
                Settings.Set("fw_asked", Proto.Version);
                Dbg.Log("firewall", "no rule yet: asking Windows once for Velox's rule");
                Apply(new List<(string, string)>());
            }
        }
        catch (Exception e) { Dbg.Log("firewall", "start: " + e.Message); }
        finally { Ready.Set(); }
        Check(log: true);
    }) { IsBackground = true, Name = "firewall" }.Start();

    static dynamic? Policy()
    {
        try { var t = Type.GetTypeFromProgID("HNetCfg.FwPolicy2"); return t == null ? null : Activator.CreateInstance(t); } catch { return null; }
    }

    /// <summary>Velox's own rule is there and on.</summary>
    static bool HasRule()
    {
        try { var pol = Policy(); if (pol == null) return true; dynamic r = pol.Rules.Item(RuleName); return r != null && (bool)r.Enabled; }
        catch { return false; }     // "not found" comes as an error
    }

    /// <summary>Rules Windows made for Velox's own exe files (any version, any folder): (name, program, allows?, on?).</summary>
    static List<(string name, string app, bool allow, bool on)> OwnRows()
    {
        var list = new List<(string, string, bool, bool)>();
        try
        {
            var pol = Policy(); if (pol == null) return list;
            foreach (dynamic r in pol.Rules)
            {
                try
                {
                    string? app = r.ApplicationName;
                    if (string.IsNullOrEmpty(app)) continue;
                    var file = Path.GetFileName(app).ToLowerInvariant();
                    if (file != "velox.exe" && !(file.StartsWith("velox-") && file.EndsWith(".exe") && file.Contains("win-x64"))) continue;
                    if ((int)r.Direction != 1) continue;
                    list.Add(((string)r.Name, app!, (int)r.Action == 1, (bool)r.Enabled));
                }
                catch { }
            }
        }
        catch (Exception e) { Dbg.Log("firewall", "reading the rules: " + e.Message); }
        return list;
    }

    /// <summary>Reads the real state and says what's wrong, if anything.</summary>
    public static void Check(bool log = false)
    {
        try
        {
            var pol = Policy();
            if (pol == null) return;
            int prof = 0; bool on = true;
            try { prof = (int)pol.CurrentProfileTypes; on = new[] { 1, 2, 4 }.Any(x => (prof & x) != 0 && (bool)pol.FirewallEnabled[x]); } catch { }
            bool rule = HasRule();
            var me = Environment.ProcessPath ?? "";
            var rows = OwnRows();
            bool blocked = rows.Any(r => !r.allow && r.on && r.app.Equals(me, StringComparison.OrdinalIgnoreCase));
            bool allowed = rule || rows.Any(r => r.allow && r.on && r.app.Equals(me, StringComparison.OrdinalIgnoreCase));
            var was = Problem;
            Problem = !on ? "" : blocked ? "Windows is blocking Velox, so your phone may not reach this PC."
                : !allowed ? "Windows doesn't let other devices reach Velox on this PC yet." : "";
            if (log || was != Problem)
            {
                var nets = string.Join(" + ", new[] { (1, "Domain"), (2, "Private"), (4, "Public") }.Where(x => (prof & x.Item1) != 0).Select(x => x.Item2));
                Dbg.Log("firewall", $"network: {(nets.Length > 0 ? nets : "none")} · firewall {(on ? "on" : "off")} · Velox's rule: {(rule ? "yes" : "no")} · blocked: {(blocked ? "yes" : "no")} · rows of single versions: {rows.Select(r => r.app).Distinct().Count()}");
            }
            if (was != Problem) Changed?.Invoke();
        }
        catch (Exception e) { Dbg.Log("firewall", "check: " + e.Message); }
    }

    /// <summary>[Fix]: adds Velox's rule and removes the rows Windows made for Velox's own exe files (block rules and leftovers of old versions).</summary>
    public static void Fix()
    {
        Apply(OwnRows().Select(r => (r.name, r.app)).Distinct().Take(30).ToList());
        Check(log: true);
    }

    static void Apply(List<(string name, string app)> remove)
    {
        try
        {
            static bool Safe(string s) => s.Length > 0 && s.IndexOfAny(new[] { '"', '%', '\n', '\r', '^', '!' }) < 0;
            var cmds = new List<string>
            {
                $"netsh advfirewall firewall delete rule name=\"{RuleName}\"",
                $"netsh advfirewall firewall add rule name=\"{RuleName}\" dir=in action=allow protocol=TCP localport=47701 profile=any",
                $"netsh advfirewall firewall add rule name=\"{RuleName}\" dir=in action=allow protocol=UDP localport=47700 profile=any"
            };
            foreach (var (name, app) in remove) if (Safe(name) && Safe(app)) cmds.Add($"netsh advfirewall firewall delete rule name=\"{name}\" dir=in program=\"{app}\"");
            var line = "";
            foreach (var c in cmds) { if (line.Length + c.Length > 7500) break; line += (line.Length > 0 ? " & " : "") + c; }
            var p = Process.Start(new ProcessStartInfo("cmd.exe", "/c " + line) { UseShellExecute = true, Verb = "runas", WindowStyle = ProcessWindowStyle.Hidden });
            p?.WaitForExit(30_000);
            Dbg.Log("firewall", (HasRule() ? "Velox's rule is in place" : "the rule wasn't added") + (remove.Count > 0 ? $" · removed the rows of {remove.Select(x => x.app).Distinct().Count()} Velox exe files" : ""));
        }
        catch (Exception e) { Dbg.Log("firewall", "not added: " + e.Message); }     // "No" on Windows' question
    }
}
