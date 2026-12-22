**Velox 0.2.1 beta: no more false failures, black glass, and Quit means quit**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway"). Each `.exe` also carries the Android app.

**Done (in this build)**

*The join pop-up (no more "wasn't joined in time")*
- When a phone has to join a network by hand (a PC hotspot, a phone hotspot, a Wi-Fi Direct group joined as Wi-Fi), Velox shows a card with the network name in big letters, its password with Copy, and Open Wi-Fi. No countdown, ever: the test's clock is held while it waits.
- One button: **Skip hotspot** in a test (the rest of the test goes on), **Cancel** outside a test (you stay on the route you're on). The test's own Stop still works, and the card never covers it. A failure is shown only after Skip or Cancel.
- It closes by itself the moment the phone is on the right network, and says so when you're on the wrong one ("You're on Outlet-plus_5G. This needs …").
- Turning Wi-Fi off and on to make the phone scan again is fine: no error, the test stays on that step.
- The other device (PC or phone) shows "Waiting for … to join … (no countdown)" with its own Skip. Skip on either device ends the wait on both.
- Locked or Velox in the background: a silent notification with Skip; tapping it opens Velox.
- It shows everywhere a join by hand is needed: deep tests, quick tests, a route picked by hand, Auto switching for a send.
- "Already saved" isn't a dead end any more: Android gets 5 s to join it by itself, then the pop-up.

*Hotspot and routes*
- **Velox's own PC hotspot runs as "Velox-" + your hotspot's name** (Velox-SuperX_HS), same password. A phone that saved your hotspot for internet can't hop onto Velox's. Your name comes back when Velox turns it off (also on the next start, if Velox ended first).
- Velox remembers a hotspot it opened itself and never calls it "already on".
- After a test, a hotspot Velox opened that didn't win is closed on the PC, so the phone goes back to its router.
- **Impossible speeds are thrown out:** never this device's own address (a Bluetooth relay looked like one: the "18,462 MB/s router"), and on the router nothing faster than the Wi-Fi link can carry. The log names the address each route was measured on. The router leg runs only with a real shared router.
- **Wi-Fi off when the other device asks:** the phone shows the Wi-Fi panel (or a silent notification when locked) and waits ~30 s instead of answering "Wi-Fi is off" at once.
- Wi-Fi Direct on the router's channel: 4 s pause after the last group (2 s gave "internal error" and channel 149), and two more tries on the router's channel before any other.
- The host keeps its Wi-Fi Direct group open long enough for the joining phone (it closed after 18 s while the other phone still waited for its address).
- The PC's "close the group" reaches the phone over the normal connection too (the group stayed open after a failed join).

*Tests and logs*
- The log shows the current test only; earlier tests fold into "Show previous logs" (phone sheet and PC panel). Copy follows what's shown.
- Stop no longer stays on screen after a test ends: late lines from a finished test can't bring it back (a "test ended" message on both devices).

*Battery and Quit*
- The CPU stays awake only for real work (a transfer, a test, a setup, a join waiting for you), never just for being on screen or for an idle open link. The lock lasts 10 minutes at a time and renews while busy. The log says why it's on, hourly while it lasts.
- The self-check card shows "Velox kept this phone awake N min today".
- **Quit means quit:** Velox stays closed until you open it again, even if Android tries to restart it. Every start is logged with its reason.
- **No icon in the status bar** while Velox runs: its notification sits folded at the bottom of the shade, with Stop.

*The look*
- **Pure black, no grey anywhere.** Every card, row, bubble and sheet is black glass: the wallpaper behind it, blurred, 80 % see-through, with a thin ember edge. Your bubbles are very dark red glass.
- **The Ghost V is vector art now,** drawn at your screen's own size: sharp on phones, tablets and PCs, and brighter (home 34 %, chats 24 %). The dimming is no longer baked into a low-resolution picture.
- **The PC gets the same look:** the Ghost V behind the window (redrawn when the window is resized) and black glass on every card.

**Planned (next builds)**
- PC without a cable: ask before a test whether to stay on Wi-Fi Direct if it wins; a winner kept open goes back to the router after 10 idle minutes on all devices.
- Once per device, offer to forget the old saved PC hotspots (SuperX_HS, Velox-BQJW) and rename a PC hotspot still called Velox-… from an old build.
- Numbered lines so the PC's mirrored lines always show in order.
- IPv6 link-local fallback, the PC checklist panel, swapping the running exe in place.
- Encryption, iOS, and the Arabic UI (in the last build before the public release).

**Known limitations**
- Android doesn't let apps read or delete saved Wi-Fi networks: forget SuperX_HS and Velox-BQJW on the Red Magic yourself (Wi-Fi settings).
- The Dell AIO (Intel AC 8260) hosts its hotspot on 2.4 GHz only (Windows refuses 5 GHz there).
- The D-Link DWR-2000M caps PC traffic at about 20 MB/s; Velox prefers a direct link there.
