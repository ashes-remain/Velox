**Velox 0.2.0 beta: the route brain, deep tests, and the 22 Dec fixes**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway"). Each `.exe` also carries the Android app.

**Done (in this build)**

*The route brain (phones)*
- **"Preparing this phone":** at setup, and once after every Velox or Android update, each phone checks itself in an open checklist on the home screen. It reads the phone and chip, hosts a Wi-Fi Direct group for a moment (on the router's channel: yes or no; otherwise which channel), and checks its hotspot band. The hotspot check runs at setup only on phones that keep their Wi-Fi while hosting; on the others it waits until the phone is idle (screen off, nothing going on, no call) or runs at the real hotspot step. If Wi-Fi drops during the check anyway, the hotspot closes at once and "no" is saved. Sending waits until both phones have finished ("Waiting for X to finish setting up…").
- **The hosting report card** goes in the hello, so two phones meeting for the first time already know who should host. It's re-checked quietly on a new router channel.
- **Who hosts:** a saved "can host on the router's channel" first, then a 5 GHz record, then the first try checks its band (2.4 GHz → the other phone tries once, the better band stays). The same in Auto and by hand. "The way that worked last time" is gone.
- **Records per host:** band, best speed each way and failures. One failure → the other phone hosts this time; two in a row → the record is stale and is checked again. Big transfers refine the records. "Toward the host is faster" is only logged (n of n), not used yet.
- **Router limit:** several devices stuck at the same ceiling on a router (like ~20 MB/s on the D-Link) is remembered as the router's limit; Velox then prefers a direct link there and says so.
- **First big send (1 GB or more) to a new phone:** both phones ask once: run the full test, or let Velox decide. No countdown; whoever answers settles it for both. Files wait.
- **Manual Wi-Fi Direct failed both ways:** "Wi-Fi Direct didn't work either way. Try the hotspot instead?" [Use hotspot] [Use router] [Cancel], on both phones.
- A picked route sets itself up over any working connection, not only "both on the same Wi-Fi". A Wi-Fi Direct group is no longer rebuilt just because it landed on another channel.

*Connection fixes*
- The joining phone gets at least 20 s for its Wi-Fi Direct address; the log says "address after N s" and what Android reported while waiting. Two "no address" failures in a row → "Wi-Fi Direct looks stuck: turn Wi-Fi off and on".
- The join-by-hand counter is kept per network and reset after updates (the sticky counter is gone). Joining by hand during a test warns first that it disconnects you from the router.
- "Wi-Fi is busy" waits for Wi-Fi to settle (up to ~8 s) instead of failing. Wi-Fi switched off says so plainly ("Wi-Fi is off: turn it on to connect (no network needed)").
- The hotspot step never repeats a method that just failed (no group-as-hotspot from a group that failed for Wi-Fi Direct).
- PC hotspot: waits while Wi-Fi is switching; "already saved" joins straight away; no made-up "Approve hotspot" hint. The phone sends its result before leaving the PC hotspot and again once back on the router; the PC also resends its result when the phone is back.
- No bookkeeping lines ("works as 'them'") in a test's log.

*Speed tests*
- **Every test you start is a deep test:** it tests every route fresh (nothing is skipped for having failed before), every host for Wi-Fi Direct and the phone hotspot, waits while progress shows and gives up only after ~20 s with nothing happening. Usually 3–4 minutes; a hidden 6-minute safety net. It says "This can take a few minutes".
- After Wi-Fi reconnects, the test waits ~15 s before measuring.
- Each route shows its best host, named ("Wi-Fi Direct · S9 hosts"); the winner follows your fastest-route setting.
- **One shared result:** the device that measures builds it once and sends it; both devices show the same numbers, with named directions ("Red Magic → S9"). The PC's "Last test" shows that test's numbers, not averages.
- **TDLS (two phones on the same router):** after the plain router, a direct link between the two phones on the router's channel is tried, and kept for sends over the router only if it's faster.
- **The test sheet (phone):** checklist cards (green ✓, red ✕ with the reason, spinning yellow ring, grey circle), the running route's steps, and a timeline log. Any test start raises it to full height, below the chat header (tap the strip above it to close). The cards and Stop stay put; only the log scrolls, following the newest step until you scroll up ("↓ Latest").
- The speed panel belongs to the open chat: a test with another device shows only "Testing with X… · Open".

*Reliability and battery*
- **Ghost transfers:** Quit really ends Velox. A transfer with nothing arriving for 30 s checks with the sender and ends as "Stopped" (you can still continue it). A failing send tells the receiver. The sender's card says why it's waiting. A stalled transfer's notification can be swiped away. The same installer is never queued twice.
- **Quiet mode:** the CPU and Wi-Fi locks only during transfers, tests and setups. After ~10 idle minutes: low-power Bluetooth and a discovery ping every 25 s.
- **Logs that survive:** the debug log is saved to a file and kept for a day (restarts, Quit and updates included). "Collect both logs" also saves a copy on the other device.

*New: PC ↔ PC*
- Two PCs can use a fast route: one PC hosts Windows' Mobile Hotspot (5 GHz) and the other joins it. It's measured in the test, used when picked by hand, and used by Auto for big sends when the test showed it clearly faster than the router.

*Look and chat*
- **Ghost V:** black with a giant faded V (dimmer in chats); frosted-glass rows and cards; the sharper logo; lists stay a comfortable width on tablets.
- **⋮ on chat items:** Copy (the whole item, a test's full log included) and Delete (this device only; only Clear chat affects both). Deleting a received file asks: remove it from the chat, or also delete the files.
- **Rename pen** next to this device's name (phone home screen, PC sidebar); the other devices update at once.
- **Bluetooth-only devices are online** (with the Bluetooth mark); a route tag only for a real link. Wi-Fi off: Android's Wi-Fi sheet pops up when you connect or send; Bluetooth off: Android's one-tap Allow. The PC turns Bluetooth on by itself when it needs it.
- A device never lists itself (old names and old IDs included).
- **PC updates:** always the newest release, downloaded as the .exe directly (the Releases page opens only if that fails, with the reason). Phones and PCs read GitHub's public release feed instead of the API.

**Planned (not built yet)**
- IPv6 link-local addressing for Wi-Fi Direct on Android 13+ (skips DHCP; the 20 s wait covers the failure seen on 22 Dec).
- The PC's speed panel as a checklist to match the phone's sheet.
- The PC swaps its exe and restarts into the new version.
- Windows Wi-Fi Direct hosting (PC ↔ PC and PC hosting for phones), encryption, Arabic, iOS, an installer.

**Known limitations**
- The PC that joins another PC's hotspot leaves its own Wi-Fi network while it's on it (a cable keeps it online).
- TDLS depends on both phones' Wi-Fi chips and the router; on many it isn't offered, and Velox falls back silently.
- The hotspot band check reads Android's setting where Android shares it; otherwise the band is learned the first time another phone joins.
- Battery in quiet mode isn't measured yet (test 12 on the checklist).
