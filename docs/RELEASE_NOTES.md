**Velox 0.1.17 beta: manual means manual**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway").

**Done (in this build)**
- **The golden rule: a route you pick is obeyed.**
  - Before every transfer, of any size, Velox sets up the route you picked, through whatever connection there is (router, hotspot or Wi-Fi Direct). Bluetooth is used only when there's no connection at all. (Before: picking Wi-Fi Direct while on the PC hotspot went to Bluetooth, failed, and the files went quietly over the hotspot at 0.7 MB/s.)
  - If it truly can't be set up, **you're asked**, and nothing is sent until you answer. The choices: the other two routes (with their last speed and how long ago, or "not tested yet"; unavailable ones are greyed out with the reason), **Run a speed test**, **Try again**, or **Cancel**. A ⭐ marks the suggestion.
  - Your answer counts for that transfer only. The next one tries your route first.
  - While a route is picked: no switch prompts, no auto tests, no skipping.
  - Works on the PC (when it sends), on the phone (when it sends to a PC), and between two phones.
  - If the pick can't be set up when you choose it, it still stays your pick.
- **PC hotspot starts again:** if Windows refuses ("Wi-Fi off" even though it's on), Velox tries again with the band on Any (the way 0.1.15 did) and puts your band setting back afterwards. If it still fails, the message says why in plain words (for example, this PC's Wi-Fi isn't connected to any network).
- **Measuring:**
  - Slow links get one light round: no 16-stream round giving 0, and no going past 90 s.
  - Smaller send queues during tests, so a slow link finishes measuring in a second or two instead of up to 47 s.
  - A link joined a moment ago gets 3 s to settle and one more try, instead of stalling.
  - Stop stops the phone's measuring at once too.
- **Auto's sprint test:** in Auto, before a job over 1 GB with no Wi-Fi Direct or hotspot results yet, Velox runs a quick test first (8 streams, short runs per route) so the job takes the fastest way.
- **Honest labels:** a phone on the PC's hotspot shows **Hotspot**, never "Router".
- **Paused or waiting transfers:** the notification shows "Waiting for <device> · X% · continues when it's back" (or "Paused"), with Resume and Stop. You can swipe it away and it stays gone until something changes. The card says "Paused at X MB" instead of "0.0 MB/s".
- **Device list:** each device shows its last real message, file or test. With none, it shows the live status ("Online · Router", "Nearby · Bluetooth", "Last seen…"), never an old line like "Now on Hotspot".
- **No more "same Wi-Fi" on the empty screens:** Bluetooth finds devices too.
- **Version bar names the older device.** On the newer device, tap it to tell the other one to update: a PC shows its update bar, a phone gets a silent notification that opens Releases (and from another phone, the installer itself). On the older device it opens Releases.
- **Phone-to-phone hotspot switches** get a minute to set up, so the Wi-Fi pop-up has time when it's needed.

**Planned (not built yet)**
- v0.2: the capability-based route picker (rebuild a group only if it's actually slow, learn per device pair, log every decision), one record per device pair, Bluetooth beacon upgrades (show the Wi-Fi network name), optional schema versioning.
- The "Velox service not found on the phone" Bluetooth error: this build avoids it when a connection exists; the root cause is still being looked into.

**Known limitations**
- The question waits for your answer with no time limit; Stop or Cancel ends it.
- A PC's band setting is put back when Velox closes its hotspot; if Velox is closed by force, set the band again in Windows Settings.
- Some Wi-Fi cards can't host a 5 GHz hotspot unless the PC's Wi-Fi is connected to a network first.
- A PC on Wi-Fi only is off the router while a Wi-Fi Direct link is open (one adapter, one network).
- Wi-Fi Direct is fastest when the router uses a non-radar channel (36–48 or 149+).

**Test checklist**
1. Phone on the PC hotspot, pick **Wi-Fi Direct**, send a folder: it moves to Wi-Fi Direct (no Bluetooth, no silent hotspot).
2. Make the picked route fail (for example, Wi-Fi Direct with the PC's Wi-Fi off): the question shows on the sending device; try each choice once (router, speed test, try again, cancel).
3. PC hotspot test on DESKTOP-SKGQ3OH: it starts (or says why), and the band setting is the same afterwards.
4. Hotspot-only test on 2.4 GHz: one round, real numbers, done well under 90 s.
5. Press Stop during the hotspot leg: the phone stops at once.
6. Pause a transfer, swipe the notification away: it stays gone. Walk away with the phone: "Waiting for …".
7. Devices list on both apps: last message or file, or "Online · …".
8. Version bar on mismatched versions: newer device → tell; older device → Releases.
9. Redo from 0.1.16: folder send with Wi-Fi Direct already open (forget Velox-BQJW first), same speed on both cards, pop-up over another app, screen off.
