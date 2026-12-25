using System.Diagnostics;

namespace Velox.Core;

/// <summary>
/// "Start with Windows (in the tray)" (v0.2.2). Velox stays one portable exe; while the switch is on, one copy with a fixed
/// name lives in %LocalAppData%\\Velox\\Velox.exe and Windows starts that one. Every time a newer Velox is opened (any
/// folder, any file name), it replaces the copy; an older one never does.
/// </summary>
public static class AutoStart
{
    const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    public static string FixedExe => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Velox", "Velox.exe");
    static string Me => Environment.ProcessPath ?? "";
    static bool RunningFixed => Me.Equals(FixedExe, StringComparison.OrdinalIgnoreCase);
    public static bool Enabled => Settings.GetBool("start_windows", false);

    /// <summary>The switch in Settings. Returns what went wrong, or null.</summary>
    public static string? Set(bool on)
    {
        try
        {
            using var k = Microsoft.Win32.Registry.CurrentUser.CreateSubKey(RunKey);
            if (!on) { k.DeleteValue("Velox", false); Settings.SetBool("start_windows", false); Dbg.Log("autostart", "off"); return null; }
            Copy();
            k.SetValue("Velox", $"\"{FixedExe}\" --tray");
            Settings.SetBool("start_windows", true);
            Dbg.Log("autostart", "on: Windows starts " + FixedExe);
            return null;
        }
        catch (Exception e) { Dbg.Log("autostart", e.Message); return e.Message; }
    }

    /// <summary>
    /// At every start: a newer Velox replaces the copy (v0.2.4: for everybody, so there's always a way to start it), the
    /// two shortcuts are made once, and the Windows entry is put right while its switch is on.
    /// </summary>
    public static void OnStart()
    {
        try
        {
            if (!RunningFixed && !Logs.NewerThan(FileVersion(FixedExe), Proto.Version) && FileVersion(FixedExe) != Proto.Version) Copy();
            Shortcuts();
            if (!Enabled) return;
            using var k = Microsoft.Win32.Registry.CurrentUser.CreateSubKey(RunKey);
            var want = $"\"{FixedExe}\" --tray";
            if (File.Exists(FixedExe) && k.GetValue("Velox") as string != want) k.SetValue("Velox", want);
        }
        catch (Exception e) { Dbg.Log("autostart", "refresh: " + e.Message); }
    }

    /// <summary>
    /// One shortcut on the desktop and one in the Start menu, both to the fixed copy, so they stay right after every update.
    /// Made once: one the user deletes isn't made again.
    /// </summary>
    static void Shortcuts()
    {
        if (Settings.GetBool("shortcuts_made", false) || !File.Exists(FixedExe)) return;
        int made = 0;
        foreach (var dir in new[] { Environment.SpecialFolder.DesktopDirectory, Environment.SpecialFolder.Programs })
            try
            {
                var path = Path.Combine(Environment.GetFolderPath(dir), "Velox.lnk");
                var type = Type.GetTypeFromProgID("WScript.Shell") ?? throw new IOException("Windows Script Host is off");
                dynamic shell = Activator.CreateInstance(type)!;
                dynamic link = shell.CreateShortcut(path);
                link.TargetPath = FixedExe; link.WorkingDirectory = Path.GetDirectoryName(FixedExe); link.Description = "Velox";
                link.IconLocation = FixedExe + ",0"; link.Save();
                made++;
            }
            catch (Exception e) { Dbg.Log("shortcut", $"{dir}: {e.Message}"); }
        if (made == 0) return;
        Settings.SetBool("shortcuts_made", true);
        Dbg.Log("shortcut", $"made {made} (desktop and Start menu), to {FixedExe}");
    }

    static void Copy()
    {
        if (RunningFixed || Me.Length == 0) return;
        Directory.CreateDirectory(Path.GetDirectoryName(FixedExe)!);
        var tmp = FixedExe + ".new";
        File.Copy(Me, tmp, true);
        // The old copy may still be closing (it was asked to): a few tries.
        for (int i = 0; ; i++)
            try { File.Move(tmp, FixedExe, true); break; }
            catch (Exception) when (i < 20) { Thread.Sleep(1000); }
        Dbg.Log("autostart", $"copied {Path.GetFileName(Me)} ({Proto.Version}) to {FixedExe}");
    }

    /// <summary>"0.2.2" from an exe ("0" when it isn't there).</summary>
    static string FileVersion(string f)
    {
        try { var v = FileVersionInfo.GetVersionInfo(f); return $"{v.FileMajorPart}.{v.FileMinorPart}.{v.FileBuildPart}"; } catch { return "0"; }
    }

    // ---------------- one Velox at a time ----------------
    static string RunningFile => Path.Combine(Settings.DataDir, "running.txt");
    /// <summary>This Velox is the one running now (its version, so a newer one knows it may take over).</summary>
    public static void WriteRunning() { try { Directory.CreateDirectory(Settings.DataDir); File.WriteAllText(RunningFile, Proto.Version); } catch { } }
    /// <summary>The running Velox is older than this one ("" from before v0.2.2 can't be asked to close).</summary>
    public static bool RunningIsOlder()
    {
        try { return Logs.NewerThan(Proto.Version, File.ReadAllText(RunningFile).Trim()); } catch { return false; }
    }
}
