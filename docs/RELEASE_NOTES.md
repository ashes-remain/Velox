**Velox 0.1.18 beta: no waiting in the dark, and devices catch up**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway").

**Done (in this build)**
- **PC Wi-Fi off? Velox turns it on.** Before Wi-Fi Direct, if the PC's Wi-Fi is switched off (Quick Settings or airplane mode), Velox turns it on, connects, and switches it back off when it's done. If it can't be turned on (no Wi-Fi card, adapter disabled, hardware switch, Windows says no), you're asked **right away**. Windows' "radio is off" error no longer leads to the slow 30-second fallback.
- **No more waiting in the dark:** setting up the route you picked shows a live card ("Setting up Wi-Fi Direct… 8 s") with **Choose another route**. After 15 s the question opens by itself. While the phone shows its Wi-Fi pop-up, Velox waits for you instead.
- **The route menu shows the truth:**
  - What you choose in the question becomes your route; both devices' menus switch to it.
  - "Back to router" with a picked route makes Router the pick.
  - The header uses plain words: "Online · Wi-Fi Direct (your pick)", "Online · Router (Auto)". The address moved to the tooltip.
  - The question says why the route failed (for example "this PC's Wi-Fi radio is off").
- **Your picked link drops by itself:** Velox reconnects it once (the card shows "Wi-Fi Direct dropped, reconnecting…"). If that fails, the next transfer asks.
- **Devices catch up after being apart:** cancel a transfer while the other device is away, and when they reconnect the other one shows "Cancelled on RM11" too (no Continue that can't work). If the other device no longer has it: "Can't continue: … no longer has it". Delivered there: delivered here.
- **PC windows fit the screen:** Settings scrolls with Close always at the bottom, can be resized, and remembers its size. The full test log fits too. The empty screen's text wraps ("Open Velox on your phone. Bluetooth finds it, even on another network.").
- **Smaller fixes:**
  - The auto-switch label tells the truth (64 MB or more, not 500 MB).
  - A delivered card no longer keeps "paused at …; press Resume".
  - The same note said on both devices ("Now on Wi-Fi Direct") shows once.
  - The PC's Bluetooth beacon line says what's really happening (on, waiting, Bluetooth off), not "starting…" forever.

**Planned (not built yet)**
- v0.2: the capability-based route picker (rebuild a group only if it's actually slow, learn per device pair, log every decision), one record per device pair, Bluetooth beacon upgrades (show the Wi-Fi network name), optional schema versioning.
- The "Velox service not found on the phone" Bluetooth error: avoided when a connection exists; the root cause is still being looked into.
- Phone-to-phone: a picked link that drops by itself isn't reconnected right away; the next transfer sets it up again (and asks if it can't).

**Known limitations**
- Android doesn't let apps turn Wi-Fi on: if the phone's Wi-Fi is off, Velox says so and opens the Wi-Fi panel.
- The catch-up check needs both devices on 0.1.18.
- A link that drops mid-transfer still restarts that transfer from the start on the new route (as before).
- Some Wi-Fi cards can't host a 5 GHz hotspot unless the PC's Wi-Fi is connected to a network first.

**Test checklist**
1. PC Wi-Fi off (Quick Settings), route Wi-Fi Direct, send: Wi-Fi turns on, the transfer goes over Wi-Fi Direct, and Wi-Fi goes back off afterwards.
2. Disable the PC's Wi-Fi adapter in Device Manager, send: the question shows at once, with the reason.
3. Make the setup slow (phone far away): the live card counts up; tap **Choose another route**, or wait 15 s for the question. Do it once with the PC sending and once with the phone sending.
4. Pick **Router** in the question: both menus switch to Router; the header says "Router (your pick)".
5. Cancel a paused transfer on the phone while the PC is closed, then open the PC: its card says "Cancelled on RM11", and nothing offers to continue it.
6. PC Settings at your display scaling: scroll to the bottom; Close is always visible.
7. The PC's beacon line after a minute: "on" (or why not).
