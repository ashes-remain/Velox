**Velox 0.1.22 beta: links that know when to close, and the right hotspot**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway"). Each `.exe` also carries the Android app.

**Done (in this build)**
- **A fast link closes only when it costs someone their internet.** Nobody lost internet (a PC on a cable, a phone with mobile data): it stays open while Velox runs. Someone did: it closes **5 minutes after the last transfer or chat message** (send "1" to keep it alive). For the last minute a card says so, with **Keep open**. Phone ↔ phone works the same way.
- **The PC hotspot uses Windows' own name and password**, the ones in Settings ▸ Mobile hotspot. Velox never renames it again, so two PCs can't end up with the same hotspot name.
- **5 GHz first.** Velox asks for 5 GHz every time (your setting can stay on Any); if Windows refuses, the normal hotspot starts and Velox says it may be 2.4 GHz. A hotspot you turned on by hand on 2.4 GHz is restarted on 5 GHz. Your setting comes back afterwards.
- **The phone checks the hotspot's name**, not just its address (every Windows hotspot is 192.168.137.1). On another PC's hotspot, it says so instead of "Approve hotspot".
- **No more speed test before a transfer** (it could leave a big job stuck at "Queued"). With no record yet, big jobs try Wi-Fi Direct. A transfer under 50 MB/s for 15 s shows **⚡ Slower than 50 MB/s · Run a speed test** once, under the progress bar.
- **Times read like times:** "45.2 s", "3 min 20 s", "1 h 05 min".
- **Stable device identity:** a reinstalled Velox shows up as the same device (no duplicates). Settings copied from another PC get a new ID instead of becoming its twin.
- **Remove a device:** right-click it (PC) or long-press it (phone) ▸ Remove.
- **Grant everything** opens each missing permission in turn with one tap.
- **Get-the-app QR** uses the PC's real network address (it picked the VirtualBox adapter before).
- **Fixes:** the "Keep the PC's internet / Always fastest" setting is gone (speed comes first; a Wi-Fi-only PC on Wi-Fi Direct says it's offline while the link is open). After a Bluetooth test the hotspot step no longer keeps running while Wi-Fi Direct is set up. A receiver waiting 10 s for data says "Waiting for X to start sending…".
- Groundwork for encryption: devices tell each other `enc: 0`.

**Planned (not built yet)**
- A **[Keep internet]** button on the "this PC is offline" line, switching to the PC hotspot.
- Sending the request over the cable **and** Bluetooth at the same time (first answer wins).
- A transfer interrupted by a drop continuing from where it stopped after the reconnect.
- "Always do this" on prompts, with a list of remembered choices you can undo; old devices folded into "Older devices".
- Encryption (its own build). v0.2: capability-based route picker, one record per pair, Bluetooth beacon upgrades.

**Known limitations**
- Without root, Velox can't take a phone off a hotspot you saved yourself; if the phone keeps joining another PC's hotspot, turn off that network's auto-connect.
- The first join to a PC hotspot under its Windows name asks once on Android (it was a different name before).
- Restarting a hotspot you turned on by hand drops the devices on it for a few seconds.

**Test checklist**
1. **The right hotspot:** with the Dell's hotspot still saved on the RM11, test Hotspot with the SuperX: it joins **DESKTOP-T502M8O 5984** on 5 GHz (or says it was on another PC's hotspot).
2. **Band Any:** set the SuperX hotspot to Any; test Hotspot: the log says "started on 5 GHz"; afterwards Windows Settings still shows Any.
3. **Wi-Fi-only PC on Wi-Fi Direct:** send something, then wait: "this PC is offline" line; at 4 min the card with Keep open; at 5 min it closes and the PC is back online. Send "1" at minute 3: the 5 minutes start again.
4. **PC on a cable on Wi-Fi Direct:** no card at all; the link stays open.
5. **Phone with no data on the PC hotspot:** the closing card shows; with data on, no card.
6. **Slow line:** a transfer over the router at under 50 MB/s shows the line after about 20 s; Run a speed test pauses, tests, resumes.
7. **Remove a device** on both; **Grant everything** on a fresh install; **Get the app** QR shows 192.168.1.x.


