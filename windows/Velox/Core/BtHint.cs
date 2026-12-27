using Windows.Devices.Bluetooth;
using Windows.Devices.Radios;

namespace Velox.Core;

/// <summary>
/// Bluetooth is off (v0.2.5.2, the owner's wish): a yellow card when Velox is opened, a question when nobody is found, and a
/// glowing line for as long as it's off. Nothing waits for it, nothing covers a running file, and there's always a way out.
/// </summary>
public static class BtHint
{
    /// <summary>Set by the beacon's own look, every few seconds: this PC has Bluetooth, and it's switched off.</summary>
    public static volatile bool Off;
    static long _triedAt;

    /// <summary>What the beacon found. Once it's really on, everything starts from the beginning.</summary>
    public static void Seen(bool there, bool on)
    {
        Off = there && !on;
        if (!there || !on) return;
        Interlocked.Exchange(ref _triedAt, 0);
        if (Settings.Get("bth_no").Length > 0) Settings.Set("bth_no", "");
        if (Settings.Get("bth_broken").Length > 0) Settings.Set("bth_broken", "");
    }

    /// <summary>Still off 10 s after "Turn on": it's probably broken.</summary>
    public static bool Failed => Off && Interlocked.Read(ref _triedAt) is > 0 and var t && Proto.NowMs() - t > 10_000;
    /// <summary>May the card or the question show? Cancel holds until Bluetooth was on again or Velox is updated; after a failed try only until it was on.</summary>
    public static bool Wanted => Off && Settings.Get("bth_broken") != "1" && Settings.Get("bth_no") != Proto.Version && !Node.AllPeers().Any(p => Mover.LiveWith(p).Count > 0);
    public static string Title => Failed ? "Bluetooth didn't turn on" : "Bluetooth is off";
    public static string Text => Failed ? "Try it in Windows' settings. Velox also works without it, over the router or with a code." : "With it, Velox finds your devices faster.";
    public static string Yes => Failed ? "Open settings" : "Turn on";

    public static void Cancel()
    {
        Settings.Set("bth_no", Proto.Version); if (Failed) Settings.Set("bth_broken", "1");
        Dbg.Log("radio", "the hint about Bluetooth: cancelled" + (Failed ? " (it didn't turn on)" : "")); Interlocked.Exchange(ref _triedAt, 0);
    }

    /// <summary>Turns Bluetooth on (Windows lets an app do it), or opens the settings when that didn't work before.</summary>
    public static void Go()
    {
        Dbg.Log("radio", $"Bluetooth is off: you clicked \"{Yes}\"");
        if (Failed) { Open(); return; }
        Interlocked.Exchange(ref _triedAt, Proto.NowMs());
        Node.Bg(() =>
        {
            try
            {
                var radio = BluetoothAdapter.GetDefaultAsync().AsTask().GetAwaiter().GetResult()?.GetRadioAsync().AsTask().GetAwaiter().GetResult();
                if (radio == null) return;
                var r = radio.SetStateAsync(RadioState.On).AsTask().GetAwaiter().GetResult();
                Dbg.Log("radio", $"turning Bluetooth on: {r}");
                if (r != RadioAccessStatus.Allowed) Open();
            }
            catch (Exception e) { Dbg.Log("radio", "Bluetooth on: " + e.Message); Open(); }
        }, "bt-hint");
    }
    static void Open() { try { System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo("ms-settings:bluetooth") { UseShellExecute = true }); } catch (Exception e) { Dbg.Log("radio", "settings: " + e.Message); } }
}
