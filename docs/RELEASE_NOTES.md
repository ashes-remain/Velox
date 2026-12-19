**Velox 0.1.19 beta: a countdown you can skip**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway").

**Done (in this build)**
- **A countdown card for every route setup:** "Switching to Wi-Fi Direct · joining the group… 12 s" with a bar and a **Skip** button.
  - The bar fills up to the time limit (Wi-Fi Direct 20 s, hotspot 30 s). It usually finishes early, and the card turns into the transfer.
  - The words say the actual step: turning Wi-Fi on, the phone creating the group, joining, checking the link, starting the PC hotspot.
  - **Skip** (or reaching 0): with your chosen route, the question opens; in Auto, Velox moves to the next route, then the router.
  - While the phone shows its Wi-Fi pop-up, the countdown waits for you ("waiting for you to join").
  - It shows on the device that's sending, PC or phone.
- **Impossible routes are greyed out before you're asked:** Wi-Fi Direct and the hotspot use the same Wi-Fi card, so Velox checks it once for both. If the PC's card is disabled or missing, both are greyed out with the reason and ⭐ goes on Router. Same on the phone when its Wi-Fi is off.
- **Your choice wins:** tapping a choice stops any setup still running (like a reconnect after a drop), so there's no waiting gap.
- **The hotspot checks the Wi-Fi card first** and fails in a second instead of 23 s, if it's ever reached.
- **No pointless reconnects:** if your chosen link drops because the Wi-Fi card is gone, Velox says why instead of trying.
- **"(chosen)"** everywhere: "Online · Wi-Fi Direct (chosen)", "Route: Wi-Fi Direct (chosen)". Auto stays "(Auto)".
- **No stray "Wi-Fi Direct ended"** right after the phone starts a new group.

**Planned (not built yet)**
- v0.2: the capability-based route picker (rebuild a group only if it's actually slow, learn per device pair, log every decision), one record per device pair, Bluetooth beacon upgrades (show the Wi-Fi network name), optional schema versioning.
- The "Velox service not found on the phone" Bluetooth error: avoided when a connection exists; the root cause is still being looked into.
- More step names for phone-to-phone setups (they show the route and the countdown for now).

**Known limitations**
- Android doesn't let apps turn Wi-Fi on: if the phone's Wi-Fi is off, Velox says so and opens the Wi-Fi panel.
- The catch-up check (cancel while apart) needs both devices on 0.1.18 or newer.
- A link that drops mid-transfer still restarts that transfer from the start on the new route.

**Test checklist**
1. Route Wi-Fi Direct, PC Wi-Fi off, send from the PC: the card counts down while it turns Wi-Fi on and joins; the transfer starts.
2. Same, sending from the phone: the countdown card shows on the phone.
3. Tap **Skip** during the countdown: chosen route → the question; Auto → the next route or the router.
4. Disable the PC's Wi-Fi in Device Manager, send: the question opens at once with Wi-Fi Direct and Hotspot both greyed out; ⭐ Router.
5. While Velox is reconnecting a dropped link, pick something in the question: it switches right away.
6. Headers on both devices: "(chosen)" or "(Auto)".
