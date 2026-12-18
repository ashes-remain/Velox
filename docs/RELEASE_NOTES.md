**Velox 0.1.12 beta: one leader, no more fights**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway").

**What changed**
- **One leader.** Whoever starts a route switch leads it to the end, retries included; the other device only follows. A try the leader gives up on is cancelled on the other side, so a phone can't wander onto a hotspot the PC has already given up on.
- **Hotspot joining:**
  - The phone looks for the hotspot first, then asks Android for exactly that network (its radio address and real security type). No more endless "Searching for device…".
  - If the phone can't see the hotspot at all, the PC restarts it once.
  - **Route menu → Approve hotspot (once)**: tap Connect on Android's pop-up one time, and Android joins it by itself after that.
- **Test order: Router → Wi-Fi Direct → Hotspot.** The hotspot's leftovers can't jam Wi-Fi Direct any more.
- **8 streams** for big files (4 on 2.4 GHz). Tests measure with 8 streams for 3–4 s, so they show the steady speed, not a sprint.
- **The test log shows on both devices.** The other device gets a live "Speed test running on …" card in the chat, with Stop. Lines sent while the link is switching arrive later, in order.
- When a phone hops between the router's channel and the PC hotspot's, the test says so, and Auto prefers Wi-Fi Direct (no hopping).
- Wi-Fi Direct groups are made again on the router's channel when they're on another one and not in use.
- "This PC: no Wi-Fi connection (on a cable)" instead of "link up to 0.0 MB/s".

**Test checklist**
1. All-in-one PC ↔ RM11: All routes. Order Router → Wi-Fi Direct → Hotspot, all within 90 s. The phone shows the log live in the chat.
2. Route menu → Approve hotspot (once): tap Connect. Then test Hotspot again: no pop-up.
3. Send the 1.6 GB file over Wi-Fi Direct and over Hotspot: 8 streams, compare the speeds.
4. Send a big file from the phone with Auto: one clean switch, no "trying once more" plus "group did not start" mix.
5. Anything odd: More → Copy debug log on both, and paste them.
