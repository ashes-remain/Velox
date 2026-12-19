**Velox 0.1.20 beta: desperate to work**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway").

**Done (in this build)**
- **PC Wi-Fi switched off while Wi-Fi Direct is chosen:**
  - Velox notices at once: "This PC's Wi-Fi was turned off · turning it back on in 5 s [Skip]".
  - At 0 it turns Wi-Fi on and rejoins Wi-Fi Direct (about 5–8 s in all).
  - **Skip:** Wi-Fi stays off. With a cable the route becomes **Router (chosen)** right away; without one, "No route right now" until you turn Wi-Fi on (then it carries on by itself) or pick a route.
  - Auto never turns your Wi-Fi back on.
- **Fast recovery when your chosen link drops:** no more 30 s trying to rejoin the home Wi-Fi with the radio off, no pauses, and the card shows from the first second. Turning Wi-Fi on doesn't eat into the countdown.
- **Skip cleans up both sides:** the phone closes a group it was still creating.
- **The route menu greys out what can't work:** with the PC's Wi-Fi card disabled, Wi-Fi Direct and Hotspot are greyed out with the reason; a refused pick is said once, not four times.
- **Bluetooth beacon:** Velox no longer restarts it every 10 s while Windows is still starting it (it never got to "on" before). The status line says what's happening.
- **Chat:**
  - **PC:** select part of a message and Ctrl+C; right-click for **Copy**, **Copy all**, **Delete**; an X shows when you hover.
  - **Phone:** tap a message for **Copy all** / **Delete**; long-press a word to select part of it.
  - Deleting **your own** message deletes it on both devices (now, or when the other one is back). Received messages are deleted only on your side.
  - Long messages (like a pasted log) fold to 10 lines with **Show more**.
  - The device list shows one line per device.
- **Dark title bars** on every PC window (Settings and the QR window were white).
- **Phone: Velox keeps running until you quit it:**
  - Swiping it from recents doesn't stop it.
  - The ⚡ shows in the status bar while it runs, and its notification comes back if swiped away.
  - To quit: **Stop** in the notification, or **Back** on the home screen → "Quit Velox?".
- Shorter headers ("Online · Router now · Wi-Fi Direct chosen").

**Planned (not built yet)**
- A transfer interrupted by a drop continuing from where it stopped after the reconnect (today it starts that transfer again).
- v0.2: the capability-based route picker, one record per device pair, Bluetooth beacon upgrades, optional schema versioning.
- The "Velox service not found on the phone" Bluetooth error: avoided when a connection exists; the root cause is still being looked into.

**Known limitations**
- Since Android 14, Android lets you swipe away an app's service notification; Velox posts it again right away.
- Android doesn't let apps turn Wi-Fi on: if the phone's Wi-Fi is off, Velox says so and opens the Wi-Fi panel.
- The message delete and the catch-up check need both devices on the new version (older messages delete only on your side).

**Test checklist**
1. Wi-Fi Direct chosen and up, switch the PC's Wi-Fi off in Quick Settings: the 5 s card shows within a second or two; let it run out: Wi-Fi comes on and Wi-Fi Direct is back in about 5–8 s.
2. Same, tap Skip: the route becomes Router (chosen) at once; Wi-Fi stays off.
3. Disable the Wi-Fi card in Device Manager: in the route menu, Wi-Fi Direct and Hotspot are greyed out with the reason.
4. The PC's beacon line after a minute: "on" (or what Windows is doing).
5. Chat: select part of a message on both devices; Copy all; delete your own message and watch it go on the other device.
6. Phone: swipe Velox from recents (still running, ⚡ in the status bar); swipe the notification (it comes back); Back on the home screen → Quit.
