**Velox 0.1.16 beta: the Wi-Fi pop-up comes to Auto**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway").

**Done (in this build)**
- **The Wi-Fi pop-up in Auto:** when Auto picks the PC hotspot and the phone can't see it (some phones, like the Redmagic, never refresh Wi-Fi scans for apps), Android's Wi-Fi pop-up opens so you can tap the network.
  - **No countdown:** the transfer waits for your answer. Tap the network and it goes over the hotspot.
  - **Close the pop-up** (or swipe the banner away): the transfer goes on right away over Wi-Fi Direct or the router.
  - **Over any app:** with **Display over other apps** allowed (new in Settings and setup), the pop-up opens even while you're in another app. A banner ("⚡ Tap to join the PC's hotspot") opens it with one tap on every phone.
  - **Screen off:** no pop-up and no waiting; the next route goes ahead.
  - Saying no doesn't count against the hotspot; only real failures bench it.
- **Slow links measured properly:** a slow link (like a 2.4 GHz hotspot) was reported as "no data gets through" because Velox gave up waiting for the final count after 4 s. It now waits for queued data (up to 20 s, within the test's time) and reports the real, slow speed.
- **One speed on both devices:** the receiver's clock starts at the first byte, and both devices show its speed. Time spent setting up the link shows on its own line ("13.5 s to set up the link first").
- **One-route tests:** the card says "Speed test · Hotspot", not "fastest", and compares with what the other routes measured before ("Wi-Fi Direct is still faster: 53.2 MB/s").
- **PC hotspot:**
  - When the hotspot fails in a test, the log says why.
  - "WiFiDeviceOff" is explained in plain words, and Velox tries twice more (the Wi-Fi adapter can be busy for a few seconds after leaving Wi-Fi Direct).
  - Velox changes only the hotspot's name and password; your band and other settings stay as you set them.
  - A warning when the hotspot runs on 2.4 GHz, with the fix.
- **No more "No shared router" message** when a test starts while a Wi-Fi Direct link is open.

**Planned (not built yet)**
- The Wi-Fi pop-up for phone-to-phone hotspot switches (this build covers phone ↔ PC).
- v0.2: the capability-based route picker (rebuild a group only if it's actually slow, log every decision, one record per device pair) and Bluetooth beacon upgrades.

**Known limitations**
- Opening the pop-up over other apps depends on Android's rules: on some phones and versions it may still need a tap on the banner.
- If the pop-up was opened over another app and you close it without going back to Velox, Velox can't tell; it keeps waiting until you join, swipe the banner away, turn the screen off, or 3 minutes pass.
- Some Wi-Fi cards can't host a 5 GHz hotspot unless the PC's Wi-Fi is connected to a 5 GHz network first; then Windows refuses 5 GHz ("The selected network band isn't available").
- A PC on Wi-Fi only is off the router while a Wi-Fi Direct link is open (one adapter, one network). It goes back afterwards.
- Wi-Fi Direct is fastest when the router uses a non-radar channel (36–48 or 149+).

**Test checklist**
1. Phone Settings: allow **Display over other apps**.
2. PC: Settings → Automatic route switch on. Make the hotspot win for a pair (Samsung A15), then send a big file with the phone's screen on: the pop-up opens; tap Velox-…: the transfer goes over the hotspot.
3. Same, but close the pop-up: the transfer starts at once over Wi-Fi Direct or the router.
4. Same, while you're in another app: the pop-up (or the banner) appears over it.
5. Send a big file and compare the finished cards on both devices: same speed, and a "set up the link" line if a switch happened.
6. Hotspot-only test on 2.4 GHz: real (slow) numbers instead of "no data gets through".
