**Velox 0.1.15 beta: cleaner, safer, and it asks before switching**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway").

**Done (in this build)**
- **Crash fixes (phone):**
  - Velox's background service now runs as a "connected device" instead of "data sync". Android 15 and newer limit data-sync services to 6 hours a day and can close the app when time runs out; this was the most likely cause of the crashes.
  - Errors in transfer streams, retries and the screen's clock are caught and logged, so they can't close the app or freeze the screen.
- **Move a slow transfer to a faster link:** if a transfer is on the router, slower than 40 MB/s, has more than about 30 s left, and Wi-Fi Direct or the hotspot measured at least 25% faster in the last week, the device that started it asks: **Switch** or **Keep**. Switch pauses the transfer for a few seconds and continues on the new link. At 40 MB/s or more it never interrupts, and no answer means it keeps going.
- **Clear chat:** in each chat's menu (⋮ on the phone, ⋯ on the PC). Clears it on both devices; received files stay. A checkbox also forgets the speed results with that device. If the other device is away, it clears its copy when it's back.
- **Speed history:** each route keeps its last 3 results (30 days at most), shown as "before: …" under the latest one.
- **PC Wi-Fi cleanup:**
  - Velox's Wi-Fi Direct profiles are now named `Velox · DIRECT-…` and recorded before they're created.
  - At start, leftovers from a crash or power cut are removed, but only if they pass all three checks (in Velox's record, carry the Velox name, hold the recorded network). Your own profiles are never touched.
  - Old-style `DIRECT-…` profiles from earlier versions: Settings asks once whether to remove them.
- **Joining Wi-Fi Direct on the PC:** the password now stays in memory (Windows' Wi-Fi API, no file, no netsh). If that doesn't work, the fallback file lives in your own app-data folder for about a second and is never written to a log.

**Planned (not built yet)**
- Capability-based route picker for v0.2: both devices share which bands and channels they support, Velox predicts the best Wi-Fi Direct channel, checks it after creating the group (one rebuild at most), and learns per device pair.
- Bluetooth beacon (v0.2).

**Known limitations**
- Some phones (the Redmagic 11 Pro, for example) don't refresh Wi-Fi scans for apps, so they can't join the PC hotspot by themselves. Auto uses Wi-Fi Direct with them; a hotspot picked by hand opens Android's Wi-Fi panel.
- A PC on Wi-Fi only (no cable) is off the router while a Wi-Fi Direct link is open (one adapter, one network). It goes back afterwards.
- Wi-Fi Direct is fastest when the router uses a non-radar channel (36–48 or 149+). On 52–144 the phone may not be able to share the router's channel.
- The switch prompt uses speeds measured before (speed tests or big transfers). With no recent result for that device it doesn't ask.
- The cause of the earlier phone crashes isn't proven yet; if Velox still closes, **Collect both logs** after reopening shows the saved error.

**Test checklist**
1. RM11: send a folder with Wi-Fi Direct open, then press Continue on an interrupted card. Velox should stay open.
2. After an All routes test, turn off **Automatic route switch** in the PC's Settings and send a big file (a few GB) from the PC: if it runs under 40 MB/s on the router, the PC asks to switch. Try both Switch and Keep.
3. Clear chat on the phone with the PC on, then with the PC off (it clears when it's back).
4. PC: open Settings and look for the old Wi-Fi Direct profiles line; after a Wi-Fi Direct link, check Windows' Wi-Fi list shows `Velox · DIRECT-…` while connected and nothing after.
