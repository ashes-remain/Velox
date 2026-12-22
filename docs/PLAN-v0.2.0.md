# Velox v0.2.0: the build plan

This file is the single source for v0.2.0. Anything decided in chat goes here; if a note and this file disagree, this file wins.
Written 22 Dec 2026, after a full day of testing v0.1.25 (Red Magic 11 Pro, Galaxy Tab S9 Ultra, OneXPlayer SuperX, Dell AIO).

**Status:** built 22 Dec 2026 as v0.2.0-beta. Not in this build (moved to the next one): IPv6 link-local for Wi-Fi Direct (2), the PC panel as a checklist (3), the PC swapping its exe (7).

---

## Ground rules (always)

- Manual always wins. A manual pick chooses the **route** (Router / Wi-Fi Direct / Hotspot). It does **not** choose which device hosts: the host rules below still apply.
- Speeds in MB/s everywhere, logs included. Never "upload/download": always name the direction ("Red Magic → S9").
- Universal only: no vendor tricks, no root, no Shizuku.
- Notifications make no sound.
- Clean home screen, few settings, choices offered just in time.

---

## 1. The route picker ("the brain")

### 1.1 Each device checks itself ("Preparing this phone")
- Runs at first setup, and once after every Velox or Android update. Shown openly as a checklist, like reading the chipset.
- **Wi-Fi Direct check (always at setup, it keeps the internet):** host a group on the router's channel → yes/no; if no, any 5 GHz channel → which one. About 5 s, then close it.
- **Hotspot check:** only at setup if Android 11+ says the phone keeps Wi-Fi while hosting (true on nearly every phone tested; not the Samsung A15). Otherwise it waits until the device is idle (screen off, Velox idle, no call) or runs just in time at the hotspot step of a test or send.
- Safety net: if the router link drops during the hotspot check anyway, close the hotspot at once and save **no**.
- "Router link" means Wi-Fi associated + the router answers. Internet being down (provider) doesn't fail the check; the log says "Internet: down (provider), Velox doesn't need it".
- Each check has a time limit (~10 s); a failed check is a result, not a blocker.
- **Sending is not allowed until both devices have finished their checks.** The sender's card says "Waiting for X to finish setting up…" and sends as soon as it's done. PCs count as ready for now.

### 1.2 The hosting report card
- Per device and per router channel: can host Wi-Fi Direct on the router's channel (yes/no), which 5 GHz channel otherwise, local hotspot band, keeps Wi-Fi while hosting a hotspot.
- Sent in the hello, so two devices meeting for the first time already know who should host.
- Re-checked quietly when the device joins a new router or channel.

### 1.3 Who hosts (Wi-Fi Direct and phone ↔ phone hotspot)
1. A saved "yes, can host on the router's channel" always hosts first.
2. Then a saved "this phone's hotspot comes up on 5 GHz".
3. No record: the first try is the real group or hotspot; check its band the moment it opens. 5 GHz → keep it. 2.4 GHz → save that answer, try the other device once, keep the better band.
4. Same rules in Auto and in manual mode, whoever starts.
- Records keep the band and the measured speed per host, not "the way that worked last". The old `way_<route>_<id>` "last worked" logic goes.
- One failure from a recorded host → use the other device this time, keep the record. Two failures in a row → mark stale and re-check.
- Hypothesis, log only (don't decide with it yet): data sent toward the host was faster in all 5 tests on 22 Dec. Log "toward the host: faster, n of n" per pair; use it only as a tie-breaker once a pair's own records show it clearly.

### 1.4 Records
- Best speed per route, per host, per direction, plus failures and drops, per device pair. One shared per-pair record so both devices agree.
- Every real transfer is also a measurement and refines the records.
- Per router: remember a "router limit" (several devices stuck at the same ceiling, e.g. ~20 MB/s on the D-Link DWR-2000M) and prefer direct routes there.

### 1.5 Sending with no history (first meeting)
- Sends of **1 GB or more** (total size, folders included): a prompt on both devices: run the full test (can take a few minutes) or skip and let Velox decide. No countdown; whoever answers first settles it for both. Shown once per pair. Locked phone: quiet notification. Files wait; nothing is lost.
- Smaller sends: Velox's best guess from the report cards; the transfer itself becomes the first record.

### 1.6 When a route fails
- Auto: move on to the next route by itself.
- Manual Wi-Fi Direct and both hosts failed: ask "Wi-Fi Direct didn't work either way. Try the hotspot instead?" [Use hotspot] [Use router] (router only when both are on the same router) [Cancel]. Same prompt rules as 1.5. Files resume where they stopped.
- A picked route sets itself up over any working connection, not only "both on the same Wi-Fi".
- Rebuild a Wi-Fi Direct group only if it's actually slow, not just because it landed on an unexpected channel.

### 1.7 Every decision explained
- The log says why: report cards seen, host chosen and why, predicted vs actual channel, rebuild reason, router limit.

---

## 2. Connection fixes (from the 22 Dec tests)

### Wi-Fi Direct
- The joining device gets **at least 20 s** to get its address (the S9 needed 11 s; the first try only had 6 s). The log says "address after N s".
- Log what Android reports while waiting: group formed, owner address, this device's addresses.
- Two "joined but no address" failures in a row → hint "Wi-Fi Direct looks stuck: turn Wi-Fi off and on" (that fixed it on 22 Dec).
- Android 13+: try IPv6 link-local addressing to skip DHCP; normal DHCP as the fallback.

### Joining and hotspots
- The "join by hand" failure counter is kept per network and reset after updates (a sticky counter made the Red Magic skip its own join of the S9's channel-36 group).
- A join-by-hand pop-up warns first: "This will disconnect you from your router for the test."
- "Wi-Fi is busy" → wait for Wi-Fi to settle, don't fail in 3 s.
- The hotspot step never repeats a method that just failed (e.g. a group-as-hotspot after Wi-Fi Direct failed with the same group).
- **PC hotspot:** "already on the PC hotspot" only once the phone has a 192.168.137.x address from the PC; wait while Wi-Fi is switching; honest hints only (no made-up "Approve hotspot").
- Android says a PC hotspot is "already saved" → join straight away, no waiting on the Save prompt.
- Send the test result **before** closing the PC hotspot, and resend after reconnecting (the phone hung ~1 min with "No result in time").

### Logs
- Bookkeeping lines ("direct … works as 'them'") don't appear in a test's log unless a route was actually measured.

---

## 3. Speed tests

### Kinds of test
- **Quick test** (Velox starts it before an Auto send): tight timing, one stream count, no comparisons.
- **Any test the user starts** (All routes or one route) is a manual override: tests every route fresh. "Failed in the last day, skipped" is removed.
- **Deep test:** aims to finish, not to be quick. Waits while progress is visible, gives up only after ~20 s with nothing happening. Typical 3–4 min, hidden 6 min safety net. Warning: "This can take a few minutes". Tries every host.
- After Wi-Fi reconnects, wait ~15 s before measuring (a settling link gave a fake 15 MB/s).

### Results
- Each route shows its **best** host only, with the host named ("Wi-Fi Direct · S9 hosts"); the other host stays in the full log.
- The winner is the best of each route's best, judged by the fastest-route setting.
- **One shared result per test:** the device that measures builds it once and sends it; both devices show the same numbers. The PC's "Last test" shows that test's numbers, never blended averages.
- Deferred hotspot: "Hotspot: checked later (keeps your internet safe)" with a clock icon.
- Router-limit line when it applies: "Router limit: about 20 MB/s for this device here; Velox uses a direct link instead." (Replaces the wrong "Bottleneck: Wi-Fi link" guess.)

### The test sheet (phone; PC panel to match)
- Checklist marks: green ✓ done, red ✕ failed (with the reason), spinning yellow ring running, grey circle next.
- While testing: option **B**, one card per route; finished routes fold to one line; the running route shows its steps.
- Full log: **timeline** style with times (option C).
- Any test start → the sheet rises to full height at once, with the log open. It stays up after the test; the user pulls it down.
- Full height stops below the chat header: a visible strip stays above, so the handle never sits near the status bar. Tapping the strip closes it.
- The header, route cards and Stop stay fixed; only the log panel scrolls and follows the newest step. Scrolling up pauses following; a "↓ Latest" button returns.
- Mockups: design canvas "Velox home screen redesign", section "Test progress as a checklist".

### The speed panel belongs to the open chat
- Results, log and history are per device: a chat shows only that device's tests.
- A test running with another device shows only a small strip: "Testing with X… · Open".
- A test started from the other device appears here too (shared result).
- PCs get the PC icon in results, never the phone icon.

---

## 4. Reliability

### Ghost transfers
- Quit really ends Velox: close links, cancel notifications, end the process.
- An accepted transfer with nothing arriving for 30 s checks with the sender and ends as "Stopped" (resume record kept).
- A stalled transfer's notification becomes swipeable. Paused or waiting: "Waiting for <device>" with Resume/Stop; stays gone until something changes. A paused card shows "Paused at X MB", not "0.0 MB/s".
- A failing send tells the receiver.
- "wait" never lasts forever: the busy side checks its own transfer is alive; the sender's card says why it's waiting.
- Never queue the same installer twice.

### Quiet mode (battery)
- Hold the CPU and Wi-Fi locks only during transfers, tests or setups.
- After ~10 idle minutes: low-power Bluetooth scan/advertise, network ping every 20–30 s, close links.
- Target ~1–2% battery per 10 h (the S9 lost ~8% in 10 h on 0.1.24; measure on v0.2.0).

### Logs that survive
- Debug log saved to a file, keeping the last 1 day; survives restarts, Quit and updates.
- "Collect both logs" saves a copy on each device, so an offline device can send its part later.

---

## 5. New routes

### PC ↔ PC fast route (first version)
- One PC hosts Windows' hotspot (5 GHz), the other PC joins it as Wi-Fi; measured and chosen like the other routes.
- Windows Wi-Fi Direct hosting comes later.
- Reason: two PCs through the D-Link router were stuck at ~13–24 MB/s; the same PCs over direct links reach 40–90.

### TDLS (Android pairs on the same router)
- Before plain router mode, try a TDLS direct link (Android's public TDLS setting) between two Android devices on the same router; measure it and keep it only if faster. Falls back silently.
- Windows almost never does TDLS, so this is phones only.

---

## 6. Look and chat

- **Ghost V background** (black with a giant faded V) replaces the fire wallpaper; dimmer inside chats.
- **Acrylic (frosted glass)** device rows and chat cards.
- **Sharper logo** files from the rebuilt set (header + Ghost V).
- Tablets and wide screens: limit the list width.
- **⋮ menu** on every chat item: Copy (the whole item, a test's full log included) and Delete. Delete affects this device only (only "clear chat" affects both). Deleting a received file asks: [Remove from chat] [Also delete the files] [Cancel]. "Also delete" only for files Velox received.
- **Rename pen ✏️** next to this device's name: PC header and phone home screen. The other devices update at once.
- **Bluetooth-only devices count as online:** a device found only over Bluetooth goes under **Online now**, marked with the Bluetooth icon (not under a separate "Nearby" list that looks like Offline). A route tag (Router / Wi-Fi Direct / Hotspot) shows only when a real link on that route exists.
- When Wi-Fi is switched off, say so honestly: "Wi-Fi is off: turn it on to connect (no network needed)" (text only, no button), instead of "Group creation failed (Wi-Fi is busy)".
- **Turn radios on from inside Velox, just in time (no separate buttons):**
  - Android Wi-Fi off → when the user opens a chat and Velox tries to connect (or sends), Android's Wi-Fi sheet pops up over the app (Settings.Panel). Once Wi-Fi is on, the connect carries on by itself; if the sheet is closed with Wi-Fi still off, show the honest "Wi-Fi is off" line.
  - Android Bluetooth off → same idea: Android's one-tap "Allow" dialog (ACTION_REQUEST_ENABLE) appears only at the moment Velox needs Bluetooth. Silent switching is blocked by Android 13+ for all apps.
  - Windows → turn Bluetooth and Wi-Fi on directly (Windows.Devices.Radios), with no dialog; ask first only if Windows refuses.
- A device never lists itself (the SuperX showed its old name as an offline device).
- The device list line shows the last real message/file/test, never a stale "Now on Hotspot".
- The PC's empty screen stops saying "same Wi-Fi" (Bluetooth finds devices).

---

## 7. Updates (PC)

- The update is always the **newest release on GitHub**, never the version of the device that asked, never "the next one".
- Clicking downloads the .exe directly; the Releases page opens only if the download itself fails, with the reason.
- Read GitHub's public release feed instead of the API (the API's ~60 checks/hour limit is shared by all devices on one connection) and build the download link from the fixed file names.
- Planned next: swap the exe and restart into the new version.

---

## 8. Not in v0.2.0

- Windows Wi-Fi Direct hosting, encryption, Arabic UI (last build before public release), iOS, a Windows installer.

---

## 9. Test checklist for v0.2.0

1. **Fresh setup** on each phone: the "Preparing this phone" checklist, the Wi-Fi Direct check, and the hotspot check (at setup or deferred, as the phone allows).
2. **Report cards in the hello:** first meeting of two phones, the right host chosen without trial and error (the S9 or the Red Magic on channel 36).
3. **Wi-Fi Direct only,** 3–4 times in a row without touching Wi-Fi: address times in the log; the "stuck" hint if it fails twice.
4. **Hotspot only,** phone ↔ phone: no sticky "join by hand", no lost internet, 5 GHz host preferred.
5. **All routes deep test,** phone ↔ phone: finishes, checklist cards, best host per route, named directions, the sheet behaviour (full height, strip, fixed header, scrolling log).
6. **PC ↔ phone All routes:** the PC hotspot joins on the first try; no "No result in time"; identical numbers on both devices.
7. **PC ↔ PC:** the new PC hotspot route between the Dell and the SuperX.
8. **TDLS:** two phones on the same router; does the TDLS check appear and win?
9. **1 GB+ send to a new device:** the prompt on both devices; whoever answers settles it.
10. **Manual Wi-Fi Direct with a forced failure:** the "try the hotspot instead?" prompt.
11. **Ghost transfer:** kill the sender mid-transfer; the receiver ends it within ~30 s; Quit really quits.
12. **Battery:** both phones idle overnight with Velox open; note the % before and after.
13. **Logs survive** a restart and Quit.
14. **Look:** Ghost V, acrylic, logo, ⋮ menu (Copy/Delete), rename pen, no self-listing, PC icons.
15. **PC update:** "update" downloads the newest exe directly.
16. **Home ZTE router:** PC ↔ phone router speed (is the ~20 MB/s cap only the D-Link?).
