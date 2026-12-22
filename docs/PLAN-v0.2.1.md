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

## 6. Dell AIO ↔ Red Magic (test 1 on the Dell, 07:44)
- Router: 18.3 / 23.5 MB/s, a real number (the D-Link's PC ceiling again); it won.
- **Wi-Fi Direct failed and nobody was told why.** The Red Magic couldn't host on channel 36 ("internal error" twice, as at its first self-check) and opened the group on 149. The Dell (Intel AC 8260) joined but got no address in 32 s. That reason was only in the Dell's debug log: the shared log and the phone's card showed nothing.
  - Fix: every failed route says "X: didn't work (reason)" in the shared log, on both devices.
  - Fix: when a PC gets no address on a group that isn't on the router's channel, the phone rebuilds it on the router's channel once (after a 3–5 s pause: 2 s wasn't enough) and the PC tries again. Check whether the AC 8260 can use channel 149 at all, and if not, remember it per PC.
- **The phone's group stayed open after the test** (p2p0 = 192.168.49.1 when the logs were collected). The PC sends "close the group" to the group's own address, which fails when it never joined, and its fallback only runs when there's no connection at all (the condition is the wrong way round). Fix: when the group address fails, send it over the normal connection.
- **PC hotspot:** the Dell can't host on 5 GHz (Windows: WiFiDeviceOff), so 2.4 GHz at 3.1 / 7.6 MB/s. Remember "this PC hosts 2.4 GHz only" and say so in the result.
- **Saved PC hotspots are a trap:** the phone saved Velox-BQJW ("Save this network?"), just like SuperX_HS, so Android jumps onto it whenever it's on. That's what kept the Red Magic off the router after test 8. Fix: Velox's joins of a PC hotspot must not leave it saved on the phone (use networks Velox owns and removes afterwards, or the in-app join), and an old saved one is offered for removal once.
- Leftover from before the test: the Wi-Fi Direct link picked by hand with the SuperX dropped at 07:42 ("stopped answering… Route: Router (chosen)"), two minutes before the Dell test started.

## 7. The saved hotspot breaks the next join (Dell test 3, 07:48, Hotspot only)

What happened:
- Test 1 saved Velox-BQJW through "Save this network?". In test 3 Android answered "already saved".
- Velox then gave up on the prompt at once (`return null` at Routes.kt saveFirst, code 2), although its own comment promises 5 s to let Android join by itself.
- Android didn't join by itself: the phone was on the router with internet, and Android won't leave that for a saved network without internet.
- The automatic way couldn't help: the newest scan was 108 s old and Velox-BQJW (started 2 s earlier on 2.4 GHz) wasn't in it. The Wi-Fi panel opened, nobody joined, and the route failed after 15 s.
- The password isn't the cause: Windows uses the same name and password every time (Routes.cs Credentials).

Minimum fix:
- "Already saved" must not be a dead end. Join with the in-memory request (WifiNetworkSpecifier, the way the Dell joins Wi-Fi Direct), which scans for itself and saves nothing. Keep the Save prompt only as the fallback.
- When the phone uses the Save fallback, the test ends with one honest line: "Android saved Velox-BQJW. Forget it in Wi-Fi settings, or your phone may jump onto it later." [Open Wi-Fi settings]. Apps can't delete a network the user saved, so the button is the most Velox can do.

Bigger picture:
- PC hotspots are never saved by default. A temporary in-memory join also ends when Velox lets go, so "back to the router" (section 5) happens by itself.
- The Save prompt came in v0.1.24 because the Red Magic's stale scan broke in-memory joins. So: in-memory first with a fresh scan request; Save only if that fails; then the reminder above.
- Once per device, Velox lists any Velox-* or PC hotspot networks it caused to be saved (it knows the names) and offers to open Wi-Fi settings to forget them. SuperX_HS and Velox-BQJW are on the Red Magic now.

Also from this log:
- Wi-Fi Direct on channel 36 worked for the Dell: address in 2.4 s, 58.7 / 34.5 MB/s. So channel 149 was the problem in test 1, which backs the rebuild-on-the-router's-channel retry in section 6.
- "Closed leftovers first" cleaned up the group that test 1 left open. The leftover bug in section 6 still needs fixing; this only shows the safety net works.

### 7b. When you saved the PC hotspot yourself (for internet)
The hotspot has the PC's own Windows name, so if you save SuperX_HS on purpose to use the PC's internet, the phone has it saved no matter what Velox does.
- Joining: the in-memory join doesn't care whether a network is saved, so tests and transfers still work.
- Hopping: Android jumps onto a saved network only while it's on. So the real fix is section 5: Velox turns off a hotspot it opened as soon as it isn't the winner, or after 10 idle minutes.
- Ownership: Velox remembers whether the hotspot was already on before it started. If you turned it on, Velox never turns it off, and the phone being on it is your choice. The route shows as "PC hotspot (yours)".
- Android doesn't let apps read or delete saved networks, so Velox can't check this ahead of time. It can only see it when the phone joins by itself, and then it says so once: "Your phone joined SuperX_HS on its own (it's saved)."

### 7c. Try it: Velox's hotspot gets its own name (test in 0.2.1; drop it if it misbehaves)
Idea (user's): when Velox opens the PC hotspot itself, it runs under "Velox-" + the Windows name, e.g. Velox-SuperX_HS. Same password.
- Why: Android matches saved networks by name. A SuperX_HS you saved for internet never matches Velox-SuperX_HS, so the phone can't hop onto Velox's hotspot, and Velox's hotspot never touches yours.
- Only when Velox starts the hotspot. If you turned it on yourself, Velox uses it as it is, with your name (section 7b).
- Put it back: the original name is saved before the change and restored when Velox turns the hotspot off. If Velox quits or crashes first, it restores the name on its next start. The Windows Settings page must never be left showing Velox-…
- Names are capped at 32 bytes: if Velox- + the name is longer, the end of the original name is cut.
- Log both steps: "hotspot named Velox-SuperX_HS for this test (yours: SuperX_HS)" and "name put back: SuperX_HS".
- Test: the phone has SuperX_HS saved → run All routes → the phone must not join SuperX_HS by itself, during the test or after it. Then check Windows Settings → Mobile hotspot shows SuperX_HS again.
- If renaming fails, misbehaves on some PCs, or Windows won't put the name back cleanly, drop the whole naming idea and keep 7b (turn off what Velox opened).
- Rejected: a random hotspot name every time. Android asks you to approve an in-memory join once per name, so a new name means a new approval every test. Each Save fallback would also add one more saved network, and nobody could recognise the hotspot in Wi-Fi lists or logs. A fixed Velox- name gives the same protection.

### 7d. With the Velox- name, Save becomes safe again (keep the fast first join)
The Save prompt is the fastest join we have: Android's own Wi-Fi scans fresh and hops on at once. The only problem was that the network stayed saved. With 7c, what gets saved is Velox-SuperX_HS, and that name only exists while Velox's hotspot is on, which is exactly when the phone should be on it. Velox turns it off when it loses or after 10 idle minutes (section 5), so the saved entry can't pull the phone anywhere.
- Velox- hotspot, first time: the Save prompt, as now.
- Velox- hotspot, "already saved": don't stop there. Wait the promised 5 s for Android to hop on by itself. If it hasn't, use the in-memory join right away (no Wi-Fi panel).
- Your own hotspot (yours, your name): never offer Save. In-memory join only, so Velox never adds to your saved networks.
- The once-per-device cleanup (section 7) only needs to cover saved names without Velox-, like SuperX_HS and Velox-BQJW from 0.2.0.
- If 7c is dropped, this goes too: then we're back to in-memory first and Save only as a fallback.
- Watch: the Dell's Windows hotspot is already called Velox-BQJW (a leftover from an old 0.1.x build that renamed it). The saved-name rule can't tell that apart from Velox's own name. On a PC whose Windows name already starts with "Velox-", Velox offers once to give it a plain name (e.g. the PC's name + "_HS"), then uses the prefix rule as usual. Never Velox-Velox-….
