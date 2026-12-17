**Velox 0.1.10 beta: both devices, one picture**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway").

**What changed**
- **Both devices agree.** The route, how it was made and a pick by hand show the same on both; changing it on one changes the other at once. Every note in the chat shows on both devices, and a phone's speed test log streams to the other device live. Missed notes arrive when the device is back.
- **Channels.** Tests show each device's band and channel, warn when the router is on a radar channel (52–144), and say when a link hops between channels. Phones make Wi-Fi Direct groups on the router's channel when they can. The PC prefers Wi-Fi Direct when its hotspot can't share the router's channel.
- **Current link** test (~10 s): measures whatever connects you now, nothing set up. Works while a route is set by hand.
- An already-open Wi-Fi Direct link (made in Android's settings) is used as it is.
- **8 streams** by default on 5/6 GHz; the count follows the route actually used.
- Hotspot setup gets enough time for Android's prompt (≥ 20 s per way; All routes tries the remembered way only). Only Android's own join failure counts toward "join by hand" (old counts reset).
- New links get a few seconds to start carrying traffic. Unused groups and hotspots close after a minute; "close it" always gets through.
- PC: screen updates live (no tab switching), no double cards, waiting messages send, "Continue?" closes on both, no crash from the status line, quieter logs, Wi-Fi Direct waits up to 30 s for an address, more detail in the debug log.
- A test no longer cuts short a transfer running beside it.
- **Settings → Half-finished files**: size and Clean up (also cleaned daily after 3 days). **Settings → Open Velox releases**.

**Test checklist**
1. Pick a route by hand on one phone: the other phone's menu shows the same within a second.
2. Run a test on the Red Magic with the Samsung: the Samsung's screen shows the log live.
3. PC ↔ Red Magic: All routes. Check the channel lines; Wi-Fi Direct should reach full speed with the router on 36.
4. Current link while on Wi-Fi Direct (set by hand): a result in ~10 s.
5. Send a big file to the PC: one card on each side, the right route name, 8 streams.
6. Make a Wi-Fi Direct link in Android's settings, then open Velox: it uses it.
7. Settings → Half-finished files → Clean up.
8. Anything odd: More → Copy debug log, and paste it.
