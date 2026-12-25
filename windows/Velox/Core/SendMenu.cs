using System.Runtime.InteropServices;

namespace Velox.Core;

/// <summary>
/// "Send with Velox" in Windows' right-click menu (v0.2.3), for files and folders. The entry belongs to the Velox that is
/// running, never to an old version: one entry with one fixed name, written at every start with the running exe's path,
/// taken out at Quit if it still points here. For this Windows user only, no admin. A click hands the files to the running
/// Velox; it never opens a second one and never takes over from it.
/// </summary>
public static class SendMenu
{
    const string Name = "Velox.Send";
    static readonly string[] Roots = { @"Software\Classes\*\shell\" + Name, @"Software\Classes\Directory\shell\" + Name };
    static string Me => Environment.ProcessPath ?? "";
    public static bool Enabled => Settings.GetBool("send_menu", true);

    [DllImport("shell32.dll")] static extern void SHChangeNotify(int id, uint flags, IntPtr a, IntPtr b);
    static void TellExplorer() { try { SHChangeNotify(0x08000000, 0, IntPtr.Zero, IntPtr.Zero); } catch { } }

    public static void Write()
    {
        if (!Enabled || Me.Length == 0) return;
        try
        {
            foreach (var root in Roots)
            {
                using var k = Microsoft.Win32.Registry.CurrentUser.CreateSubKey(root);
                k.SetValue("", "Send with Velox"); k.SetValue("Icon", $"\"{Me}\",0"); k.SetValue("MultiSelectModel", "Player");
                using var c = k.CreateSubKey("command");
                c.SetValue("", $"\"{Me}\" --send \"%1\"");
            }
            TellExplorer();
            Dbg.Log("send-menu", $"right-click entry written: {Me} ({Proto.Version})");
        }
        catch (Exception e) { Dbg.Log("send-menu", "not written: " + e.Message); }
    }

    /// <summary>Taken out only if it still points to this exe: a newer Velox may have written its own by now.</summary>
    public static void Remove(bool any = false)
    {
        try
        {
            using var c = Microsoft.Win32.Registry.CurrentUser.OpenSubKey(Roots[0] + @"\command");
            if (c == null) return;
            if (!any && !((c.GetValue("") as string) ?? "").StartsWith($"\"{Me}\"", StringComparison.OrdinalIgnoreCase)) { Dbg.Log("send-menu", "the entry belongs to another Velox now: left alone"); return; }
            c.Dispose();
            foreach (var root in Roots) Microsoft.Win32.Registry.CurrentUser.DeleteSubKeyTree(root, false);
            TellExplorer();
            Dbg.Log("send-menu", "right-click entry taken out");
        }
        catch (Exception e) { Dbg.Log("send-menu", "not taken out: " + e.Message); }
    }

    // ---------------- handing files over ----------------
    // Windows starts the exe once per selected file: each start only drops its path here and ends.
    static string Spool => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Velox", "send");
    const string EventName = @"Local\Velox.Send";

    /// <summary>Started by the right-click entry: true if a running Velox took the files (this process can end).</summary>
    public static bool HandOver(string[] args)
    {
        var paths = args.Where(a => !a.StartsWith("--")).ToList();
        try
        {
            Directory.CreateDirectory(Spool);
            var f = Path.Combine(Spool, $"{DateTime.UtcNow.Ticks:D20}-{Guid.NewGuid():N}");
            File.WriteAllLines(f + ".tmp", paths); File.Move(f + ".tmp", f + ".txt");
        }
        catch { }
        if (!EventWaitHandle.TryOpenExisting(EventName, out var ev)) return false;
        ev.Set(); ev.Dispose();
        return true;
    }

    static List<string> Take()
    {
        var list = new List<string>();
        try
        {
            if (!Directory.Exists(Spool)) return list;
            foreach (var f in Directory.GetFiles(Spool, "*.txt").OrderBy(x => x))
            {
                try { if (DateTime.UtcNow - File.GetLastWriteTimeUtc(f) < TimeSpan.FromMinutes(2)) list.AddRange(File.ReadAllLines(f)); File.Delete(f); } catch { }
            }
        }
        catch { }
        return list.Where(p => File.Exists(p) || Directory.Exists(p)).Distinct(StringComparer.OrdinalIgnoreCase).ToList();
    }

    /// <summary>The running Velox waits for files; several selected ones arrive one by one and are shown as one list.</summary>
    public static void Listen(Action<List<string>> show) => Node.Bg(() =>
    {
        using var ev = new EventWaitHandle(false, EventResetMode.AutoReset, EventName);
        var first = Take();
        if (first.Count > 0) show(first);
        while (true)
        {
            ev.WaitOne();
            var all = new List<string>();
            // Quiet for 0.6 s: that was all of them.
            do all.AddRange(Take()); while (ev.WaitOne(600));
            all.AddRange(Take());
            all = all.Distinct(StringComparer.OrdinalIgnoreCase).ToList();
            Dbg.Log("send-menu", $"{all.Count} item(s) from the right-click menu");
            if (all.Count > 0) show(all);
        }
    }, "send-menu");
}
