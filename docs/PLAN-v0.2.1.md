# Velox v0.2.1: notes for the next build

The single source for v0.2.1. Anything decided in chat goes here; if a note and this file disagree, this file wins.
Started 22 Dec 2026 while testing v0.2.0-beta. **Status:** built as v0.2.1-beta (23 Dec). Not built yet (moved to the next plan): the pre-test question for a PC without a cable, the 10-minute idle revert, the once-per-device saved-network cleanup and the Velox-… rename offer, numbered mirrored lines.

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

### 7c. Hotspot name: fixed or new each time (to try in 0.2.1, choice still open)
What we know (user's point): the Save prompt joins at once only for a network the phone has never saved. With a name it already knows, Android answers "already saved" and doesn't move, so a fixed name works the first time only. After that the user has to refresh by hand (test 3).

Rejected: a new name each time (saved networks would pile up on the phone). Never.

Plan: one fixed name, Velox-SuperX_HS.
- Fast the first time only (Save prompt). "Already saved" after that: give Android 5 s to hop on by itself (other makers may do it; only the Red Magic is known not to).
- If it hasn't: open the Wi-Fi panel and WAIT for you to join by hand. No countdown and no moving on. Test 3 gave only 9 s (07:48:10 → 07:48:19), not enough to turn Wi-Fi off and on to find the network.
  - The idle rule (20 s) and the 360 s safety net don't count while it waits for you. The only ways out are joining, [Skip this route], or Stop.
  - Turning Wi-Fi off and on during the wait is expected: it's not a failure, and the test stays on the hotspot step. The PC keeps the hotspot on and talks over Bluetooth meanwhile.
  - The phone sees the join itself (the right PC at 192.168.137.1) and the test moves on at once.
  - Both devices show it: the phone "Join Velox-SuperX_HS in the Wi-Fi panel. Tip: turn Wi-Fi off and on if it isn't listed." The PC "Waiting for you to join Velox-SuperX_HS on Eyad RM11…". A silent notification if the phone is locked.
- Record it per phone: "joins a saved hotspot by itself: yes/no". A phone that does it never gets the wait, and the logs show whether it's only a Red Magic problem.
Either way:
- Only when Velox starts the hotspot. If you turned it on yourself, Velox uses your name and never offers Save.
- Velox turns off a hotspot it opened when it loses or after 10 idle minutes (section 5).
- Log the rename and the name coming back.
- If renaming misbehaves on any PC, drop the naming and keep "in-memory first, Save as fallback, turn off what Velox opened".
- Watch: the Dell's Windows hotspot is already called Velox-BQJW (a leftover from an old 0.1.x build that renamed it). On a PC whose Windows name starts with "Velox-", Velox offers once to give it a plain name (e.g. the PC's name + "_HS"). Never Velox-Velox-….

## 8. S9 Ultra ↔ Red Magic, All routes (09:56, done in 3 min 39 s)
Results (good): router 62.5 MB/s; router with TDLS 80.0 / 101 MB/s (kept for router sends); Wi-Fi Direct with the Red Magic hosting 90.6 / 87.8 MB/s on channel 36 (the winner); the Red Magic's group as a hotspot 88.1 / 85.6 MB/s.

Problems:
- **Join by hand gets 9 s again.** The S9's local hotspot AndroidShare_3631 opened at 10:00:05. The Red Magic's newest scan was 281 s old, so it opened the Wi-Fi panel at 10:00:11.5 and the step failed at 10:00:20.4. Same bug as the Dell's test 3. The "wait for you" rule in 7c covers EVERY join by hand (PC hotspot, phone hotspot, Wi-Fi Direct group joined as Wi-Fi), not just saved PC hotspots. No countdown: join, Skip this route, or Stop. Both phones show "Waiting for you to join AndroidShare_3631 on Eyad RM11…".
- **Don't ask for a join that can't win.** Both cards already said the S9 opens its hotspot on 2.4 GHz, and the Red Magic had just measured 88 MB/s hosting on 5 GHz. A 2.4 GHz hotspot can't beat that, so skip that host with one line: "S9 hosts its hotspot on 2.4 GHz only: skipped (Eyad RM11's 5 GHz one measured 85.6 MB/s)". Fewer manual joins, shorter tests. Only when the card is sure (measured, not "unknown"). Only in quick tests (the automatic pick, the first-meeting test, sprint). A deep test (All routes, or one route by hand) measures every host, 2.4 GHz included, because it's the test that answers everything.
- **Wi-Fi Direct with the S9 hosting: the host gave up first.** The S9 removed its group at 09:59:08.9, 18 s after making it. The Red Magic waits at least 20 s for an address (section Routes), so it was still waiting and failed at 09:59:11 with "joined the group but got no address in time". Rule: the host keeps its group open at least the joiner's address wait + 5 s (25 s), and the joiner says when it gives up, so the host doesn't close early. The S9 can host on channel 36 (its self-check worked), so this is timing, not hardware.

## 9. Skip while waiting on the other device, and the Stop that wouldn't go away
**Skip on both devices.** When a step waits for the OTHER device (the S9 hosting and waiting for the Red Magic to hop on), the hosting device shows [Skip this route] too. Skip on either device ends that step on both: the host closes what it opened, the joiner stops trying, and the test goes on to the next host or route. The log says who skipped: "Skipped by you on Samsung SM-X916B". There's no countdown, so Skip is the only way past a join that never comes (apart from Stop). Hosts already known to open 2.4 GHz are skipped by the rule in section 8 and never get this far.

**Stop stayed on both phones after the test ended (10:00:20).** Cause, from the code:
- Each device mirrors its lines to the other. A mirrored line sets `SpeedState.remote` = the sender and `remoteAt` = now (Speed.kt ~328), which shows "Stop the test on <device>" (Ui.kt `there`).
- The result clears `remote` (onRaceResult / onRaceShare), but the last lines ("Done in 3 min 39 s", "Fastest route") arrive just after it and switch it back on. The S9 also gets the Red Magic's helper lines, so both phones show Stop for the other one.
- The sheet works out `testWith` inside `remember(running, remote, tk / 1000)`, so it only checks the 30 s limit when Core.tick moves. When nothing is going on, it can stay stuck for much longer.
Fix:
- Every test gets an id. Lines carry it. A `test_end` message (sent with the result, and again on reconnect) marks it finished, and lines from a finished test never switch "running on <device>" back on.
- Stop shows only while a test is really running: this device's own `running`, or a `test_start` from the other device with no `test_end` yet. Not "a line came in recently".
- The sheet reads that state directly instead of a cached value that waits for a tick.
- Same check on the PC panel (Race.TestPeer and the OtherTestBar strip).

## 10. Battery: 6 h 9 min of wake locks today (Android's battery page, Dec 22)
The page: total 7 h 6 min (screen on 26 min, background 6 h 40 min), wake locks 6 h 9 min, CPU 1 h 4 min, Wi-Fi 42.3 million packets (roughly 60 GB: the tests), Bluetooth scanning once.

What holds the CPU awake (VeloxApp.kt, velox-locks thread): one partial wake lock plus two Wi-Fi locks (low latency and high performance), taken when `Quiet.busy()` or Velox is on screen, released 30 s after both stop. busy() = a transfer, a speed test, any unfinished Budget, the self-check, a peer on Wi-Fi Direct or hotspot, a queue, or a join by hand waiting.

Likely part of the answer: the day's count started at midnight. 0.2.0 went on at 07:25 (the log starts there). 0.1.25 and earlier held the lock the whole time the service ran, so the hours before 07:25 belong to the old build. Today's tests (07:25 → 10:00) add about 2.5 h more, which is expected. Check again on a full day of 0.2.0+.

Still fix in 0.2.1, because one stuck busy() reason would keep it on for hours:
- The log says WHY: "locks on: speed test", "locks on: Wi-Fi Direct link with Samsung SM-X916B", "locks on: on screen". Once an hour while held: "locks still on (reason, for 47 min)".
- No CPU wake lock just for being on screen: the screen keeps the CPU awake anyway. On screen takes only the Wi-Fi locks.
- A link that's only open (Wi-Fi Direct or hotspot kept after a test) doesn't hold the CPU. Only moving bytes does. Section 5's 10-minute revert closes such links anyway.
- A Budget left unfinished can't count forever: busy() ignores any Budget older than its 360 s safety net, and the log names it.
- Hard cap: the wake lock is taken with a timeout (10 min) and renewed while busy, so a missed release can't run for hours.
- Settings → Battery card (the self-check report): "Velox kept this phone awake 12 min today" from Velox's own count, so you don't need Android's page.

## 11. Look: bring back real glass on chat rows and chat items (keep the new background)
The user loves the 0.2.0 background (Ghost V). Home rows, chat bubbles and file cards look opaque again, and that has to change.

Why they look opaque:
- 0.1.25: bright fire wallpaper behind dark tinted glass (0xA80E0806), so the fire showed through the cards.
- 0.2.0: the Ghost V wallpaper at opacity 0.07 (home) / 0.04 (chat), which is almost black. Cards use `Modifier.acrylic`, a thin white veil (0x29 → 0x12) with a border. A see-through veil over near-black has nothing to show, so it reads as a flat grey slab.
- Chat bubbles were never glass at all: solid Red for mine and solid Surface1 for theirs (Ui.kt ~925), and file cards solid Surface1 (~953). That's why chats look the most opaque.
- Compose can't blur what's behind a card (RenderEffect blurs the card itself, not the backdrop), so there was never a real frosted look. Only a tint.

Fix (true acrylic, every Android version):
- Ship a pre-blurred copy of each wallpaper (vx_wall_home_blur, vx_wall_chat_blur: about 40 px blur, slightly brighter). Each glass card draws that copy behind itself, lined up with the card's place on screen (onGloballyPositioned + the same Crop maths as the wallpaper), clipped to its shape. It looks exactly like the wallpaper blurred behind the card, also while scrolling.
- On top: a dark tint (around 45–55 %) so text reads, a faint noise grain (acrylic texture, 2–3 %), a top-to-bottom light sheen, and a 1 px light top edge.
- Chats: my bubbles become red-tinted glass (Red at about 30 % over the glass, not solid); theirs neutral glass. File cards and the chat bar use the same glass. Dimmed rows (offline devices) use less sheen, not an opaque fill.
- Raise the wallpaper a little where cards sit (home around 0.12, chat around 0.08) so the glass has something to show. Check that text stays readable.
- Same family on the PC later (WPF: blurred wallpaper brush behind cards, or Mica/Acrylic backdrop on Windows 11), not part of this item unless cheap.
- Check on the Red Magic and the S9 with screenshots of home and a busy chat before release.
- Mockups (home and chat, Now / Proposal / Stronger) were shown to the user on Dec 22; pick the wallpaper strength from them.

### 11b. No grey, anywhere (user, Dec 22)
The user hates grey. The glass is black glass on pure black:
- Background (Bg) becomes pure black 0x000000, and the wallpaper is drawn over black (re-export vx_wall_home / vx_wall_chat over black, not 0x0E0E10).
- No white veil, no grey gradient, no sheen. A glass card = the blurred wallpaper behind it, darkened toward black (dark glass 40–60 %), with faint grain and a thin edge. My bubbles: the same, tinted red.
- Surface1/Surface2 greys (dialogs, sheets, chips) go too: black glass or pure black with a thin edge.
- Mockups shown: Smoky black (60 %), Clear black (40 %), Clear black with an ember edge (40 %, warm red edge). Home 18 %, chat 12 %. Waiting for the user's pick.
- Round 2 (user): glass 70 % SEE-THROUGH (only 30 % darkening toward black), wallpaper brighter, my bubbles very dark red glass, equally see-through. Mockups: home 26 % / chat 18 %, and home 34 % / chat 24 % with a light or an ember edge. Waiting for the pick.

## 12. Quit means quit, and no icon in the status bar
User: "I keep quitting and it keeps coming back to the status bar." Quit must end Velox until the user opens it again, even if that means the other device can't reach this phone in the meantime (accepted).

What Quit does now (VeloxApp.kt "stop"): close links, cancel notifications, stopForeground, stopSelf, then killProcess after 0.7 s, all on a side thread. The quit button also calls finishAndRemoveTask. Ways it can come back:
- Every other start returns START_STICKY, so if the cleanup hangs (closing a Wi-Fi Direct group, a hotspot) and the process dies before stopSelf lands, Android restarts the service by itself, with the notification.
- MainActivity starts the service on every resume, so if Android rebuilds the activity after the kill (recents, or a notification tap that's still around), Velox is back.
Fix:
- Quit writes a "quit" flag first, then stopSelf, then cleans up (with a 3 s limit), then ends the process.
- With the flag set, a restart by Android (null intent) stops at once with START_NOT_STICKY and shows nothing. Only opening Velox yourself (the launcher, or a share to Velox) clears the flag.
- Every start is logged with its reason: "started: you opened Velox" / "started: Android restarted the service (quit flag set: stopped again)".

Status bar while Velox runs:
- Android requires a notification while Velox runs in the background, but it doesn't have to show an icon. The "Velox is running" channel moves to IMPORTANCE_MIN (a new channel id, since Android doesn't let an app change a channel's importance). Then there's no status-bar icon: it sits folded at the bottom of the shade with Stop.
- Transfer, test and "needs a tap" notifications keep their own channels and stay visible while they matter.
- After Quit: nothing at all, no notification, no icon, until the user opens Velox again.

### 11c. Picked (user, Dec 22 evening): Ember edge, 80 % see-through
- Glass darkens what's behind it by only 20 %. A warm ember-red 1 px edge on every card. My bubbles: very dark red glass, same 80 %, darker red edge.
- Pure black background, no grey anywhere (11b).
- Wallpaper brighter, the 34 % (home) / 24 % (chat) look from the mockup as the starting point; tune on the devices.
- **Wallpaper resolution.** The current Ghost V is the 654×524 V logo (velox-v-hd.png) blown up about 4× and blurred, then baked at 7 % into a 1080×2340 JPEG. Only about 20 brightness levels survive, so raising it shows banding and mush. Fix:
  - Rebuild the Ghost V as vector art (the two red chevron arms, the yellow double arrows, the red speed stripes, the small square) and ship it as a VectorDrawable / SVG, sharp at any size: phones, the S9 Ultra (2960×1848) and PCs. Soft glows are blurred layers drawn at render time, not baked.
  - Or, if the user has the original V art at a high resolution, use that: full brightness PNG or WebP at least 3000 px on the long side.
  - Either way, never bake the dimming into the image again. Ship it at full strength and set the opacity in code, so changing the brightness never costs quality.
  - The blurred copy behind the glass (section 11) is made at startup from the same source at screen size, not shipped as a low-res file.
  - Portrait and landscape crops so tablets and the PC window look right.

## 13. The join pop-up (user's solution for every hotspot join by hand)
When a phone must join a network by hand (a PC hotspot, a phone hotspot, a Wi-Fi Direct group joined as Wi-Fi), the test doesn't just report "failed". It shows a pop-up and waits:
- **Title:** "Join this network to test the hotspot route"
- **The network name**, big: Velox-SuperX_HS / AndroidShare_3631. Under it the password with [Copy], in case Android asks for it.
- **[Open Wi-Fi]** opens Android's Wi-Fi panel. Tip line: "Not listed? Turn Wi-Fi off and on."
- **No countdown.** The test doesn't move on, and the idle rule and the 360 s safety net are paused.
- **It closes by itself** the moment the phone is on the right device's network (checked by address and identity), with "Joined ✓", and the test carries on.
- **[Skip hotspot]** is the only button. It skips this host or route, the rest of the test goes on, and the result says "Hotspot: skipped by you".
- **No Stop in the pop-up:** the test's own Stop button already does that, so the pop-up must not cover it. It's a card inside the test sheet (or a bottom panel above the Stop row), not a full-screen modal. Stopping keeps the routes already measured.
- **Both devices show it.** The other device (PC or phone) shows "Waiting for Eyad RM11 to join Velox-SuperX_HS…" with the same Skip. A tap on either device applies to both (section 9).
- **Locked or Velox not on screen:** a silent notification "Join Velox-SuperX_HS to continue the test" with Skip. Tapping it opens the pop-up.
- **It's the last resort.** First the automatic ways (Save prompt the first time, 5 s for Android to hop by itself). The pop-up only shows if those didn't join. Phones that join by themselves never see it (recorded per phone, 7c).
- **Not for hosts that can't win, in quick tests only.** A quick test skips a host known to open only 2.4 GHz (section 8). A deep test asks for it too.
This replaces the "Join … by hand" line and its 9 s limit everywhere.

### 13b. The pop-up everywhere, and no failure until you say so (user)
The same join pop-up shows whenever a join by hand is needed, not only in deep tests:
- quick tests (the automatic pick, the first-meeting test),
- picking Hotspot by hand in the route menu,
- Auto switching to a hotspot for a send,
- any other hotspot or Wi-Fi Direct-as-Wi-Fi join Velox can't finish by itself.
Rules everywhere:
- Velox tries the automatic ways first. The pop-up only shows if they didn't join.
- No countdown, ever. No "failed" while the pop-up is open.
- One button. In a test: [Skip hotspot]. Outside a test: [Cancel], which keeps the route you're on (usually the router).
- A failure is shown only after Skip/Cancel, never before. Then it says what happened: "Hotspot skipped by you" / "Cancelled: staying on the router".
- **Checked in the background the whole time.** Velox watches every network change while the pop-up is open:
  - The right network (by the host's address and its Velox identity, since Android sometimes hides the name): "Joined ✓", the pop-up closes, and it carries on.
  - A different network: the pop-up stays and says "You're on Outlet-plus_5G. This needs Velox-SuperX_HS", and keeps waiting.
  - Wi-Fi off and on: still waiting, no error.
- **Sends don't wait for you.** If a send triggers the switch, the file starts on the current route right away and moves to the hotspot once you've joined (the mid-transfer switch from 0.1.15). Cancel just leaves it on the current route.
- Locked or Velox off screen: the silent notification with the same single button.

### 13c. Wi-Fi off and on while the pop-up waits is normal, not a crisis
Turning Wi-Fi off and on is how the user makes the Red Magic scan again and see the new hotspot. While a join pop-up is open, this phone's Wi-Fi going off is expected, so:
- No "Wi-Fi is off, turn it on" prompt and no Wi-Fi panel pop-up (section 1 is for other times).
- The link to the other device moves to Bluetooth and comes back. It isn't "lost": no "went offline", no error, no new test.
- A transfer that was running pauses ("waiting for Wi-Fi") and resumes. The 30 s stuck-transfer watchdog and the stalled notification wait too.
- The test stays on the same step, with the idle rule and safety net paused, and doesn't count it as a failed attempt or a join failure (no jf_ counter bump).
- The other device shows "Eyad RM11 is switching Wi-Fi…" and keeps its hotspot or group open.
- When Wi-Fi comes back, Velox checks the network straight away: the right one → "Joined ✓"; the router again → keeps waiting quietly.

## 14. Windows gets the same look (added by the owner after closing, 22 Dec 23:25)
Today the PC app has no wallpaper at all: a plain Bg, grey Surface1 cards, grey Line borders and a grey Side panel (MainWindow.xaml). It gets everything from section 11:
- **Pure black** window and side panel. No grey: Surface1, Surface2, Line and Side go, as on the phone.
- **The Ghost V wallpaper as vector art** (the same source as the phone, section 11c), drawn as WPF geometry (DrawingImage / Path), so it's sharp at any window size, any DPI and on 4K screens. Glows are blur effects drawn at render time, not baked images. A landscape layout for the wide window, the V placed so the device list and the chat don't sit on its brightest part. Full strength in the file, opacity set in code (home ~34 %, chat ~24 %, tuned on the SuperX and the Dell).
- **Glass cards, ember edge, 80 % see-through:** the wallpaper rendered blurred at the window's size (redone when the window is resized, debounced), drawn behind each card lined up with its place, darkened 20 %, faint grain, 1 px ember edge. Same for device rows, chat bubbles, file cards, the speed panel and dialogs. My bubbles very dark red glass.
- If a PC is slow at it (the Dell), the blur is made once per resize, never per frame. Check scrolling stays smooth.
- The dark title bar stays. Windows 11 Mica behind the window is optional, only if it doesn't add grey.
