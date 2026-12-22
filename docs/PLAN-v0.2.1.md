# Velox v0.2.1: notes for the next build

The single source for v0.2.1. Anything decided in chat goes here; if a note and this file disagree, this file wins.
Started 22 Dec 2026 while testing v0.2.0-beta. **Status:** notes only. Building starts when the owner says "build".

---

## 1. Wi-Fi off on the phone, when the other device asks (test 6, SuperX ↔ Red Magic, both Wi-Fi off)
- Seen: Bluetooth found both. The SuperX switched its own Wi-Fi on (Windows allows it). The Red Magic answered the PC's Bluetooth request with "Wi-Fi is off" and gave up: no Wi-Fi panel. The panel only showed for things the phone itself starts (Connect, Send).
- Fix: any request from the other device that needs the phone's Wi-Fi (create a group, join the PC hotspot, a route switch) shows Android's Wi-Fi panel first and waits ~30 s before answering.
- The PC's log says "Waiting for <phone> to turn Wi-Fi on…" and keeps the test alive meanwhile (the 20 s "nothing happening" rule mustn't end it).
- Phone locked or Velox in the background (Android blocks the panel there unless "Display over other apps" is allowed): a silent notification "Turn on Wi-Fi for the test with <device>"; tapping it opens the panel.
- The PC's message names the cause: "<phone>'s Wi-Fi is off" (not a generic failure).
- Watch: the first two Bluetooth tries said "Velox control not found on the phone"; the third got through. If it repeats: retry the Bluetooth service lookup once before failing.

## 2. The impossible router speed (test 7, the first All routes test that completed)
- Seen: "Router: 18,462 MB/s". A 150 MB/s Wi-Fi link can't carry that: the bytes never left the PC (it measured itself or a local path). The phone said "No shared router" (it was on the PC's hotspot only), but the PC still ran the Router leg, and the bogus number won the test.
- The real winner by Most stable was the PC hotspot (Red Magic → SuperX 80.7 · SuperX → Red Magic 121 MB/s), ahead of Wi-Fi Direct (98 / 65.3).
- Fix:
  - The Router leg runs only when both devices are really on the same router (the phone confirms it; a phone on the PC's hotspot is not "the router"), otherwise "Router: skipped (no shared router)".
  - Never measure or dial an address that belongs to this device.
  - Sanity check on every result: faster than the slower device's Wi-Fi link (×1.2) is impossible: thrown out, logged as "impossible: X MB/s on a Y MB/s link", and never saved or used to pick a winner.
  - The log names the address each route was measured on.
- Test 8 confirmed it: "Router: 22,874 MB/s" won again. The real winner was the PC hotspot again (58.4 / 82.5 MB/s, ahead of Wi-Fi Direct 68.1 / 44.0).
- Why there was no router: the PC hotspot Velox opened in test 6 (the Bluetooth reconnect "on the best link") stayed on, and the Red Magic stayed on it (192.168.137.214). Later tests then said "Using the Mobile Hotspot that is already on", as if it were yours.
- That leftover hotspot also slowed Wi-Fi Direct (68 / 44 MB/s in test 8 against 98 / 65 in test 7). The PC even warned: "Your Windows Mobile Hotspot is on… slows Wi-Fi Direct".
- Fix (with the above): Velox remembers a hotspot it opened itself, and never calls it "already on". When Velox's own hotspot is the only link between the two devices, the test runs the Bluetooth way: each route set up in turn, and the hotspot closed while Wi-Fi Direct is measured.
- Small one: the PC's lines can reach the phone out of order after a network switch (the phone's log showed "Wi-Fi Direct: measuring…" twice, in between results). Lines get numbers and are shown in order.

## 3. Good signs from the same tests (keep)
- The result was sent again after reconnecting (the old "No result in time" fix works).
- The self-check found the Red Magic can't host on channel 36 at first (landed on 149) and its hotspot opens on 2.4 GHz; in test 7 it hosted on 36 and the record updated itself ("saved").
- PC on the Red Magic's group: address after 1.0 s.

## 4. Logs show this test only
- The log shows only the current test (or the last one, until a new test starts), so you can focus on what's happening now.
- Everything before it is folded into one line, "Show previous logs"; tapping it shows the earlier lines.
- Applies to the phone's test sheet and the PC's log panel, on both devices. Copy follows what's shown (this test by default; earlier lines only once opened).

## 5. After a test: keep only the winner open
- Seen (video, after test 8): picking Router didn't stick. The PC said "Router: not on the same Wi-Fi network" and switched itself back to the PC hotspot ("Route: Hotspot (chosen)"), three times. The phone header read "Hotspot now · Router chosen".
- Why: the Red Magic's own Wi-Fi was on the SuperX's hotspot (saved on the phone, so Android rejoins it whenever it's on). With that hotspot still on, the phone has no router to go back to.
- Rule (owner's decision): when an All routes test ends (Auto), close every route the test opened, on all devices, and go back to the router, unless a fast route won:
  - Hotspot won → keep the hotspot on and stay on it.
  - Wi-Fi Direct won → switch to Wi-Fi Direct and stay on it (it's what Auto will send over next).
  - Router won → everything closes, Velox's own PC hotspot included.
- Going back to the router means the PC turns off a hotspot Velox opened, so the phone's Wi-Fi falls back to its router (Android rejoins its saved networks by itself).
- A pick by hand is never changed by the PC: Router picked while the phone sits on Velox's PC hotspot → close that hotspot and wait for the phone to land back on the router ("Eyad RM11 isn't on Outlet-plus_5G yet: closing this PC's hotspot so it goes back"), never "Route: Hotspot (chosen)".
- PC without a cable (owner's decision): Wi-Fi Direct could win and keep the PC offline, so the question comes **before** the test, no countdown: "If Wi-Fi Direct wins, this PC stays on it (no internet) so your next transfers use it. OK?" [Stay on it if it wins] [Back to my Wi-Fi after the test]. A PC on a cable isn't asked.
- The winner kept open after a test goes back to the router after **10 minutes with nothing sent or received** (on all devices; the PC gets its Wi-Fi and internet back).
