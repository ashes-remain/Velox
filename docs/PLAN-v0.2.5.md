# Velox 0.2.5: plan

**Status:** notes only, nothing is built until the owner says "build".

**THE LOOK IS CLOSED (user, 25 Dec 17:15): "we're not going to modify anything when it comes to the looks anymore".** Sections 4, 8, 9, 10, 12, 13, 15, 16 and 17 are decided and are built exactly as written and drawn (`tools/look` on `test/look`). Only a fault found while building or testing opens one again. What remains is testing 0.2.4: `docs/TESTS-v0.2.4.md`.

## 0. FIRST OF ALL: a file waited for a router that wasn't there (user, 26 Dec 04:01, both logs)
"It should have switched to the Wi-Fi Direct, which was the fastest. So it hung, and this is against our philosophy." P30 Pro → Red Magic on Auto, sent about 03:37:48 while the P30 Pro was on no Wi-Fi at all (lost since the test's hotspot part, 03:35:57). Nothing happened and nothing was logged until he put the phone back on the router by hand (03:38:10); the file started within a second. Without him it could have waited for ever.

**Why (read in the code, `Sender.run`, `autoConnect`, `Home`):**
1. Without a connection the file waits, and Velox tries the way over Bluetooth only if it heard the other phone's signal in the last 15 s (`btNearby`), and **only once** (`tried`). Not heard, or failed once: "Waiting for Eyad RM11" and nothing more. The log has none of the lines this way would leave, so it was most likely never tried.
2. Even when it's tried, it first waits 10 s for the router, although Velox had already given up on it (`Home.from` stays set after "still not on the router after 64 s").
3. Not one line in the log about a file that waits.

**Fix (minimum):**
- No connection and this phone (or the other) isn't on the router: no waiting for the router. Straight over Bluetooth to Wi-Fi Direct, the best host first.
- As long as a file waits, it's tried again and again: at once, then every 10 s, with Bluetooth searching at full power. A signal up to 60 s old is good enough to try.
- Every way in turn: Wi-Fi Direct with the other phone as host, this phone as host, the hotspot. The router only counts if it's back before one of them is up.
- **Once on Wi-Fi Direct, it stays there until the end (user, 26 Dec 04:06).** 5 s for the router at most, then Wi-Fi Direct, and no way back to the router in the middle of the file, nor between files waiting in the same queue: going back would only start "too slow → Wi-Fi Direct" again. While bytes flow, nobody looks for the router (a search takes the radio away from the file). Already known that there's no router: not even the 5 s.
- **The back-and-forth he describes is in the code today** (`Mover.onLink`): a file that starts on Wi-Fi Direct and does under 30 MB/s in its first 5 s closes that link and goes "back to the router first". It believes in the router because of `Home.expected()`, which still says yes when the router is long gone. So: never for a file that came to Wi-Fi Direct because there was no router. Otherwise once per file at most, and only when both phones are really on the router now and it was measured clearly faster.
- The one exception is the file itself: if Wi-Fi Direct breaks and can't be brought back, any way that works takes over, the router included.
- Home afterwards: when the queue is empty and the chat is left, as today.
- The card says what's being tried ("Router gone · connecting over Wi-Fi Direct…"), every step is a line in the log.

**Bigger picture: a watchman for every file.** No file may stand still for more than 10 s without the next step being started and logged, whatever the reason. It looks only at one thing (do bytes flow?), so it also catches the causes nobody has thought of yet.

**Proof before the release:** two virtual phones, one taken off its Wi-Fi while Velox runs, a file sent on Auto; the same with the other one off; the same with Bluetooth heard late.

**Also: "Not back on Outlet-plus_5G yet" was wrong at 03:49.** The phone had been back for 11 minutes. The line is only taken away while Velox is still watching (60 s), later never (`Home.stuck`). Fix: it goes the moment the phone is on a router.

**The P30 Pro's way home: sometimes.** On 0.2.4 it didn't come back from the Dell's hotspot at 03:53 (97 s, by hand), and did at 04:11, in 1.3 s, with the same code. So Velox's own search 0.5 s after letting go (new in 0.2.4) isn't the whole reason, if it is one at all. On 0.2.3: twice in 1.5 s from the Dell's hotspot, but not from another phone's group (05:18, 05:36). Still worth trying: leave Android alone for the first 15 s. The real safety is the rule above: no file waits for it.

**The Dell's hotspot fell to 2.4 GHz, both times on 0.2.4 (03:52 and 04:10: 7-9 MB/s instead of 50).** Windows said "WiFiDeviceOff" to 5 GHz, 3 s after the PC had come home from Wi-Fi Direct. Velox already asks a second time after 2.5 s, and that part is the same as in 0.2.3, where it worked after Wi-Fi Direct (25 Dec 03:01, 03:12). Fix: wait until the card is really ready and keep asking for 5 GHz for up to 15 s before taking "any".
**And it's remembered wrongly (MUST):** one such "no" counts as "5 GHz failed on this PC", and for 7 days every hotspot outside a test starts on 2.4 GHz (`Failed5Lately`). "WiFiDeviceOff" means not ready, not "can't": it must never be remembered, and what's stored now is wiped at the update.

**To watch: files slower than the test, P30 Pro → Dell over Wi-Fi Direct.** Test 40 and 57 MB/s, file 32.7 and 39.1. On 0.2.3 the night before: test 66.9, file 66.3. Could be the air tonight. Compare again before building.

**Passed the same night, P30 Pro → Dell on Auto:** asked at once ("Dell AIO has no internet while it's on"), "Only this file", 9.8 → 34 MB/s, back on the router after leaving the chat in 1.6 s. The new-device question worked on the PC.

## 0b. JUST AS IMPORTANT: a file stuck on a dead connection (user's cut test, 26 Dec 04:40-04:43, both logs)
P30 Pro → Red Magic, 1.27 GB, three files.

**The cut itself passed.** 04:40:56 Wi-Fi off at 102.8 MB; Velox opened Android's Wi-Fi window by itself; 04:41:05 on again; 04:41:08.1 on the router (3 s, by itself); 04:41:09.5 the file went on from where it was.

**Then it got stuck at 551.5 MB, with a working Wi-Fi Direct link up:**
- 04:41:26 Wi-Fi Direct was set up again ("again" on the card), P30 Pro hosting. The Red Magic can only join that one as ordinary Wi-Fi, so it had to **leave the router, which was carrying the file** (04:41:42).
- 04:41:43.6 the Red Magic noticed the break at once. The P30 Pro didn't: it kept waiting on the old connection. 04:41:49 both were connected again over the router: the file didn't go on. 04:41:58.9 Wi-Fi Direct ready, "Moving to Wi-Fi Direct…": it didn't go on either. Still 0.0 MB/s when the log was saved, 40 s later.

- **How it ended (second log): not by Velox's doing.** 04:43:38 the Red Magic was back on the router with the same address; 04:43:49 it answered the old connection with "reset", and only then the P30 Pro noticed. 04:44:02 the file went on, over the router at 16-18 MB/s. **2 min 19 s of nothing**, with a working link up nearly all the time. 13 of these seconds came after the break was known (Velox first tried the dead Wi-Fi Direct link): must be under 3.
- The card said "Wi-Fi Direct didn't carry the file · sending over Wi-Fi Direct" meanwhile: nonsense, and nothing was being sent. A card never says "sending" while no bytes move.

**Why (read in the code):** `Sender.stream` writes into the socket without any time limit. When the other phone leaves the network without a goodbye, that write hangs until Android gives up, which can take many minutes. `Sender.move` only asks the streams to stop politely, they look at that between two pieces only, and after 15 s it gives up and changes nothing. The receiver's "go on" (`Receiver.onReconnect`) is ignored, because the file isn't parked. The same happened on 0.2.3 (25 Dec 05:33 and 05:34: "Hotspot didn't carry the file", 85 s each).

**Fix (minimum):**
- The connections of a running file are kept in a list. No byte accepted for 5 s, or the route changes, or the other device says it broke: they are **closed**, not asked. The file goes on from the last confirmed piece over the link that's up.
- The receiver says "it broke at …" on the next connection it gets, whatever it is; the sender drops the old attempt and offers it again at once.
- The PC the same (sending and receiving).
- This is what the watchman of section 0 does when bytes stop: close, take the best link that's up, go on, write it in the log.

**Also in this log:**
- **"Eyad RM11 failed to host last time" was never true.** Right after coming home there was no connection yet; the question couldn't even be sent, and that counted as a failure after 0.001 s. So the P30 Pro hosted, the one way that needs a tap and takes the Red Magic off the router. Fix: wait for the connection before asking (10 s at most); "couldn't ask" is never remembered as "failed to host".
- **While a file runs over the router, no setup may take a phone off the router** as long as the other way round doesn't need it (belongs to 19 C). The Red Magic hosting: 0.6 s and 1.9 s, no tap, both keep the router.
- Setting up a faster link is only tried again after a cut once the file is flowing again for 5 s.

**Proof before the release:** two virtual phones, a file running over the router, the receiver's Wi-Fi taken away without a goodbye and given back; and once with a second link up instead. Going on within 10 s both times, and the finished file compared byte by byte.

## 1. Sharing while a chat is open (owner's rule, 25 Dec 13:50)
Velox minimised with a chat open on a fast link, then a file shared to Velox from a file manager (Android's Share, Windows' right-click):
- **The list of devices opening isn't leaving.** The link stays as it is until a device is chosen.
- **Closing the list without sending:** back in the same chat, link untouched.
- **The same device:** no disconnecting, no reconnecting. The file goes straight over the open link.
- **Another device, then Send:** that is leaving. The old link closes, home to the router, then the new device. If a file is still running with the old device, it finishes first and the new one starts over the router.

**What 0.2.4 does (read in the code, not tried on devices):** the first three are right on both. The fourth isn't:
- Send to another device first shows "Leave …? [Send another file] [Disconnect]", although choosing the device already was the answer. `Visit.only` closes the old link anyway, whatever is tapped, and "Send another file" would open the picker of the chat that was just closed.
- Fix: coming from "Send to", go to the new chat without the question. Phone: `SendTo(onSent)` → `leaveTo` instead of `go` (Ui.kt). PC: the `open` callback of `SendToWindow` (right-click and "Send it…") → `Visit.Left(from)` and select, without `Visit.Asks`.
- Check with it: a route picked in the chat without a link yet, then Share → close the list: the chat is drawn again and `Visit.entered` puts the pick back to Auto. It must not count as a new visit.
- Check with it: Android throws Velox's screen away while the file manager is in front (`screen` is only `remember`ed): Velox then opens on the home screen with the link still up and no chat it belongs to.

**Decided (owner, 25 Dec 13:52: "The one with the open connection right now has the priority"):** the device with an open fast link stands first in the "Send to" list, already chosen, with "Connected · Wi-Fi Direct" (or Hotspot) under its name. No fast link open: the device whose chat is open. Neither: the list as now, nothing chosen. Only the yellow button sends, and tapping another device changes the choice. The same on the phone and the PC.

## 2. Send to several devices at once (owner's idea, 25 Dec 13:53; was "v0.3" in LATER.md)
In "Send to" (phone and PC) every device gets a tick box, and there's "Select all".
- **Two or more ticked: everything goes over the router** (owner). The route rows disappear, one line says "All of them go over the router". One ticked: as now, with its routes.

Already there: each device has its own queue and its own sending thread, on both sides, so files to different devices run side by side. Not tried with several real devices yet.

To do besides the boxes:
- These files are pinned to the router: Auto's look after 5 s, the offers, the "slow router" line and kept routes don't touch them, and the devices' own picks aren't changed by it.
- No link over Bluetooth for them (`autoConnect`): that would set up a fast link with one of them in the middle.
- A fast link that's open closes first, as in section 1; with a file on its way it closes after that file.
- Streams are shared out (8 for one device today), so five devices don't mean 40 streams.

Proposed details:
- "Select all" ticks the devices that are on the router now. Offline ones can be ticked by hand and get the file when they're back. One that's only near over Bluetooth says "not on the router" and isn't ticked by it.
- After Send with several devices: the home screen, where each device's row shows its own progress, instead of one of the chats.
- All start together. The router's speed is shared between them, so a slow device takes air from the others.

**Agreed (owner, 25 Dec 13:55): in small steps, like encryption.** The router is the only case for now; first see how it works, then decide about other routes, "if that's even possible".
- **Step 1 (0.2.5):** tick boxes, Select all, router only. Try it with 2 devices, then with all of them; write down the speed of each and of all together, and whether any file stops.
- **Step 2 (only if step 1 holds):** what step 1 showed: sharing out streams, the order, a slow device among fast ones.
- **Step 3 (open, maybe never):** one hotspot or one Wi-Fi Direct group with several devices in it. Possible in principle: a hotspot takes several devices (Windows' own up to 8), a Wi-Fi Direct group can too, but how many differs per phone. Against it: Velox's links are built for a pair today (one link, one visit, one pick), every device has to join and some need a tap, some lose their internet, and all share the host's Wi-Fi. Worth it mainly where there's no router or a slow one.

## 3. MUST FIX: Android 9 and 10 can't update from inside Velox (P30 Pro, 25 Dec 14:51)
"Couldn't download it (it isn't signed with Velox's own key)" for the genuine 0.2.4. The published 0.2.2, 0.2.3 and 0.2.4 all have the same certificate (SHA-256 939362b9…).
- **Cause (proven on virtual phones):** asked about an app *file* with `GET_SIGNING_CERTIFICATES` only, Android 9 and 10 give back nothing (`signingInfo=null`). Android 13 answers. Android 11 couldn't be checked. Velox took "no answer" for "wrong key".
- **Fix:** ask with `GET_SIGNING_CERTIFICATES | GET_SIGNATURES`: the right certificate came back on 9, 10 and 13. `Logs.wrongWith` (one line), and `certs` falls back to `signatures`.
- **Wording:** no answer and a wrong key are two things. "Couldn't download it" is wrong too: it was downloaded and matched GitHub's checksum. Say what failed, and offer [Open the page].
- **Corrected by the log of 25 Dec 14:53:** a Velox another phone *sends* works. The file is opened from the chat by hand, and nothing checks it there: the P30 Pro got it at 14:53:47 and started as 0.2.4 at 14:54:33. Only "Update now" and "Get it from …" run into the check.
- 0.2.3 **and 0.2.4** have it: Android 9/10 phones get 0.2.5 from another phone or in the browser.
- Add to the run-through: "Update now" on a virtual Android 10.

## 4. The Bluetooth mark on the home screen (user, 25 Dec 14:58)
"Why did the Bluetooth icon disappear from the home screen?" It isn't a fault: since v0.1.25/0.2.0 a phone's row shows **one** badge, the route in use, and the Bluetooth mark only when Bluetooth is the only way. The PC's list still shows every way it has, so the two don't match either.
Bluetooth itself worked: with the Red Magic on another router, a message reached the P30 Pro over Bluetooth in 7.9 s, 5 s of them waiting for the tap on Accept.
**DECIDED (user, 25 Dec 15:01): the mark goes next to the green dot, not beside the badge.** Two places, two meanings:
- **At the device's picture: how it can be reached** (refined by the user, 15:03). Green dot = reachable over a network (router or an open link). Small blue Bluetooth sign = its beacon is heard. Both = both. **Only the beacon: only the blue sign, in the dot's place, no green.** Neither: offline, as now. It's the Bluetooth shape, not a plain blue dot, so nobody has to know what blue means. No text.
- **The badge on the right: what is in use.** Router, Wi-Fi Direct or Hotspot while connected. "Bluetooth" stands there only while Bluetooth really is the route: the two talk over it and nothing else connects them (messages going over Bluetooth).
- Only a beacon heard, no connection: the blue sign alone, **no badge** (today the green dot and the Bluetooth badge show there). The line "Bluetooth · tap to connect" stays.
- The badge appears with the first message over Bluetooth and goes when a real route connects, or a minute after the last one.
- The sign must not flicker: with a connection the scan is on low power, so it stays 60 s after the last beacon (the 15 s of `btNearby` stay for everything that acts on it).
- It stays under "Online now" (it can be reached), and "Send to" says "Bluetooth" there, not "Online · Bluetooth".
- The same in "Send to" and in the PC's list, which shows a row of all ways today.

## 5. Seen in the same log
- **New devices: passed on real phones.** Forgotten and accepted twice, once over the router (14:55:06) and once over Bluetooth with the two on different networks (14:56:24). First real proof of the locked Bluetooth talk between Android 16 and Android 10.
- **Late line:** the P30 Pro shows "Eyad RM11: Waiting for P30 Pro to accept · code 307 702" at 14:56:57, 28 s after it accepted. The Red Magic's own waiting line is mirrored to the other device when the two connect. Fix: that line isn't mirrored.

## 6. MUST: "Both logs: last hour" (user, 25 Dec 15:15: "This is very important")
Today "last hour" exists only as "All logs" (every line, every connected device). Wanted: only the two of this chat, both devices, last hour.
**DECIDED (user, 15:19): it takes the place of "Both logs: new since last time", in both menus** (the chat's ⋮ and the speed test's), on phone and PC. "That last time does not function properly … 1 hour of logs is not too much."
- The four entries: **Both logs: last hour**, Both logs: everything, All logs: last hour, All logs: last 12 hours. With no chat open only the two "All logs".
- "New since last time" goes completely: the kind `new`, the stored moment (`lm_<id>`, `markNow`/`MarkNow`). An older Velox that asks for `new` gets the last hour.
- It keeps the hour whole after a test that was already running, leaves out lines about other devices and says how many.
- `log_req` gets the kind `hour2`. An older Velox doesn't know it and would send everything: ask it for `hour` instead.

## 7. The Wi-Fi lock is held too long (user, 25 Dec 15:15: 13 minutes with no file)
- **Why:** since v0.2.0 the Wi-Fi locks are on while Velox is **on screen**, while a fast link is open, or while it works, plus 30 s. Not the beacon and not the connection checks. The log says the reason ("Wi-Fi locks on: on screen"). The CPU lock is right already: only for work.
- **What it costs:** Wi-Fi's power saving is off meanwhile. How much is unknown: "Velox's share" counts checks, beacon and CPU, not this lock.
- It also makes Android search for networks less often, which already got in the way of joining hotspots and of coming home (v0.2.3 section 13, v0.2.4).
- **Proposed:** being on screen is no reason any more. On with the offer of a file (before the first byte), a test, a setup; off 30 s after. An open fast link with nothing running: keep it on for now (it ends with its chat anyway), look at it separately.
- **Check:** the first seconds of a file and small files must not get slower, and a device must not look offline while Velox is on screen. The hourly battery line, on battery, with Velox on screen and nothing sent, before and after.
- **Confirmed by the P30 Pro's log (14:54:33-15:08:06):** locks on at 14:54:33 "the self-check", which was over after 4 s; no "locks off" line in all 13 min, files 0 min, screen off 0 min, no link open. So Velox on screen kept it. Velox's estimate for that time: 2.3 mAh, without the lock; the phone went from 80 % to 79 % with the screen on.
- **The log hid it:** the reason is written only when the lock goes on. It stayed on, so the change from "the self-check" to "on screen" was never said. Fix: a line when the reason changes, and the battery line says for what ("Wi-Fi lock 13 min: 13 on screen, 0 for work").

## 8. A cleaner top of the home screen (user, 25 Dec 15:19)
- **The name alone, bigger:** "Ready as" goes, the phone's name grows from 12.5 to about 18 sp, bold, with the dot and the pen.
- **One line under it:** Wi-Fi type, band and the beacon together ("Wi-Fi 6 · 5 GHz · Bluetooth beacon on") instead of two. If something is wrong (Wi-Fi off, Bluetooth off, beacon waiting), that part stays yellow and may take a second line: it must not be cut off.
- **"Scan with Velox on the other phone (Home ▸ Scan)" goes down,** just above the bar with Scan code, My code and Settings. All messages about codes stand there.
- Found with it: that line is a leftover. It belongs to "My code" and stays on the home screen after the code is closed, when there's nothing to scan any more (`QrPair.closeMine` doesn't clear `myStatus`). So: under the code while it's open, gone when it closes. Down there only what's still true ("That isn't a Velox code"), for a few seconds.
- **"Online now" moves up** by what gets free.
- The PC's own corner ("Ready to receive") the same way: the name, one line under it.
- Seen while drawing it: with nobody online, "Online now" and the lines under it slip to the middle (the list is only as wide as its widest line). Fix: the list takes the full width.

## 9. The background: the fire V is back, and it stays (user, 25 Dec 15:21)
"We need to stay put on our background. We have to determine it. … And don't forget the blur."
- **What happened:** 0.1.25 had this picture (the V in flames with the arrows and the file), blurred and darkened. 0.2.0 replaced it with the plain Ghost V, 0.2.1 redrew that as vector art. 0.2.4 changed nothing (Glass.kt is the same file as in 0.2.3).
- **Decided: his picture, blurred, on home and in chats, and it isn't changed again unless he asks.** The black glass cards stay as they are and show it through them.
- **PICKED (user, 15:28): B, "looks fantastic", with the V further down:** soft blur (9 px at 800 wide) on pure black, home 50 %, chat 34 %. Rejected: A as in 0.1.25 (brownish black), C light blur.
- **Where the V stands:** its tip just above the bottom bar with Scan code, My code and Settings (13 px of 860 above it in the drawing), counted from the bar and not from the screen, so it fits every phone. Above it the picture fades into black, no edge. Up to three devices stay clear of the V; with five its lower half still shows.
- The same place in chats, so it doesn't jump when a chat opens; the taller bar there covers the tip. It doesn't move with the keyboard.
- Build: one picture from the original (1189 × 2576), blurred once at the size of the screen, brightness set when drawn; the small blurred copy for the glass cards is made from it as now. `GhostArt` goes from the phone.
- **Wide screens (user, 15:31: "don't forget the landscape mode of Android, because that bugged us the last time with the S9 Ultra").** The upright picture was filled to the width there, so only one giant piece of the V was left. Rule: **the V is never stretched to fill a screen.** Upright: as wide as the screen. On its side: as high as there's room for (about 3/4 of the space above the bar), in the middle, behind the list. Always whole, always its tip just above the bar.
- **PC:** the same picture, in the middle of the chat (between the device list and the speed panel), its tip just above the message box; the two side panels stay black. Strength 45 %. In a small window a little narrower than the chat, so the arrow tips aren't cut by the panels (0.95 of the chat's width; the preview had 1.10).
- Drawn with the real screens on 25 Dec and sent: PC full screen and small, S9 Ultra on its side and upright, Red Magic on its side. The PC gets it too (25 Dec 15:55: "the renders are awesome", PC pictures included; he was told, and can still say no).
- One prepared picture for all: `vx_fire.jpg` (80 KB, already blurred, black on every side; V's middle at x 802, tip at y 881, arrows 515-1074 of 1594 × 1288). It's on the branch `test/look` with the PC's preview code (`Wall.Fire`). `GhostArt` goes on both.
- Seen on the tablet's sharper scale: a thin dark line at the bottom of some glass cards (the blurred copy ends one pixel too early, `Modifier.glass`). Fix with it.
- **Resolution (user, 15:37: "feel free to increase the resolution … 4K to 8K … just keep the design intact").** Not needed for the background: it's blurred, and measured on the S9 Ultra's and a 4K monitor's size the small prepared picture and the full one look the same. 8K would take 133 MB of memory instead of 8. No AI enlarging: it would redraw the design. Save it at the best quality and with a little noise, so the dark glow shows no steps. The file that arrived here is 1189 × 2576; his original, if it's larger, is worth keeping for sharp places (banner, store pictures).

- **New pictures from him (25 Dec 15:47, made with Muse), replacing the first photo:** wide 4096x1890 for landscape, tall 1890x4096 for portrait. Same V in both, on pure black. Blur, strength and place stay as decided above. **Prepared and drawn (15:55), sent to him:** the cut on the wide one (a sliced glowing dot, x 1246) is faded out. Placed on the same canvas (V's tip at 802, 881, arrows 559 wide) both give the same picture, so **one file is enough** for upright, landscape and the PC: `vx_fire.jpg` on `test/look`, now 3188 × 2576, 250 KB, still drawn as 1594 × 1288 units. Everything else as decided above.

## 10. Cleaner glass (user, 25 Dec 15:40: "why does it look frosted? … the effect is not very smooth")
- **Why:** since v0.2.1 the phone lays a fine grain over every glass card (`Wall.grain`, 35 %), on purpose, like frosted glass. On a sharp screen it looks like dirt, and it turns black glass slightly grey. The backdrop is also only 1/8 of the screen's size and enlarged roughly. The PC has no grain.
- **Fix:** no grain. The backdrop at 1/4 size, no blur on top (the fire is blurred already), enlarged smoothly and drawn whole behind each card, moved by the card's exact place (proven in the drawing: the dark line at the bottom is gone). The dark line at the bottom of some cards goes with it (section 9).
- **PICKED (25 Dec 15:47): C clear**, the fire shows through a little, with the chat bubbles **a little darker** so an arrow behind them doesn't disturb the text. Keep the see-through effect, only toned down. **PICKED (25 Dec 15:55): 2 = 50 % black over the glass** ("keeps the transparency and does not distract"); it was 20 %. Only messages and file cards in the chat; home rows, bars and buttons stay at 20 %. The PC the same (`Glass.Kind="chat"` and `"mine"` on `test/look` still have 35 % there: set both to 50 %, 128 of 255). A message still waiting to be sent (`dim`, 45 %) must stay darker than a normal one: 65 %.
- Home rows, bubbles, file cards and the speed panel all use the same glass, so all change together.

## 11. MUST: the ⋮ of longer messages is missing (seen while drawing section 10)
**Confirmed on the Red Magic (user, 26 Dec 01:21, screenshot): "Where are my 3 dots?"** A log sent as a message has none, and it's the one message he needs Copy for. On a long open message the ⋮ stays at the top right.
A message that wraps to a second line shows no ⋮: the text takes the whole width and pushes it out (`SelectionContainer(Modifier.weight …)` in the message's row, Ui.kt). Short ones have it. Seen in the drawing with the real screen code. Fix: the weight on a box around the text, so 30 dp always stay for the ⋮ (tried in the drawing: works).

## 12. Share Velox comes up to the home screen (user, 25 Dec 16:38)
He wanted to give Velox to a phone that doesn't have it (24 Dec) and couldn't find the way. It never went away (since v0.1.21), but it's buried: Settings, far down, below "Lab".
- **His decision:** in the bottom bar, between My code and Settings, with a share arrow: Scan code · My code · **Share Velox** · Settings. It opens the same window as today. The card in Settings goes.
- **The label says "Share Velox", never only "Share"** (my advice): with "Share" alone people would tap it to send a file.
- **All four icons yellow** (user, 16:40: "fetch the same theme with yellow icons"); the labels stay white. Today only Scan code is yellow.
- **PICKED (25 Dec 16:49): 2**, Android's share sign (three dots), "to match the whole Android thing".
- Four labels fit on a normal phone. On a small one (320 dp) with large text "Share Velox" takes two lines: centre them (in the drawing they stand to the left).
- PC: it's in "Pair with QR" ▸ "Phone doesn't have Velox? Get the app", one tap from the start. Stays there unless he says otherwise.

## 13. The line under the name: signs instead of words (user, 25 Dec 16:49)
Replaces the line in section 8 ("Wi-Fi 6 · 5 GHz · Bluetooth beacon on").
- The Wi-Fi sign in yellow, then the numbers in yellow: "6 · 5 GHz" (an old Wi-Fi without a number: only the band).
- The Bluetooth sign alone: blue = the beacon is on, grey = off (his words). My addition, drawn that way: off is also **crossed out**, so it doesn't hang on the colour alone. The same for Wi-Fi off: crossed out, no numbers. This grey is his own exception to "no grey".
- A tap on a sign that's off opens the way to turn it on, and says why if something else is wrong (a missing permission, the phone can't send a beacon). Without that, a grey sign wouldn't tell the reason.
- The PC's corner the same; a cable gets its own sign.

## 14. A speed test counts like a file (user, 25 Dec 16:49: "during a test, nothing breaks, right?")
He assumed the rule for files also covers tests. **It doesn't yet.** `Visit.asks` / `left` / `only` (phone and PC) only look at files (`Mover.liveWith`). Read in the code, not tried on devices:
- **All routes, or one route tested from a clean start:** leaving is fine. The start closes the old link, so `linkMine` is off and leaving closes nothing.
- **MUST FIX: "Current link" on a fast link Velox opened** (after a file, or a pick): leaving asks "This closes Wi-Fi Direct …", and Disconnect cuts the test. On either device, the helping one too (`route_close` is only ignored where the test runs).
- **MUST FIX: the helping device sends a file to a third device** during the test: `only()` checks only a test running on this device, not one it's helping with (`SpeedState.remote`, `Race.RemoteWith`).
- **If the test ends with the chat closed,** a winner that stays open waits for the 5 minutes of quiet.
- **Rule:** leaving during a test asks nothing; it goes on, with the line "The test goes on. The link closes when it's done." After it, with the chat still closed, the link closes and both go back to the router. The same on both devices. A file for another device waits until the test is over.
- **The device's row on the home screen** says it already, on both devices: "Speed test · nearly done", and the row fills. Now "Running a speed test · …", without the route badge meanwhile (there's no room for both). It must hold while the routes change: today it disappears after 30 s without a line from the other device. Confirmed by the user (26 Dec 04:26): the device that's being tested shows it on the row of the device that runs the test, phone and PC alike. It stays until the test's end is heard, or until the time the test itself said it needs is over plus 60 s, so a lost "ended" never leaves it there.

## 15. The router becomes yellow, calmer buttons in the speed test (user, 25 Dec 16:55)
Teal doesn't fit the fire. "The router is our safe choice, therefore it can go with the original theming of Velox."
- **Router = Velox's own yellow (#FFD21A)** everywhere on phone and PC: badge, line under the name in the chat, speed test, logs. It replaces teal (#2DD4C4, text #5EE6D8). **Wi-Fi Direct stays violet, a little darker (user, 17:12)**, and one shade for text, bars and signs. **PICKED (17:14): 2, #A07AFF** (as strong as the yellow and the orange, further from Bluetooth's blue). **Hotspot = a really bright orange, #FF8A1F** (was #F26B1D): as far from the error red as from the yellow (measured).
- Drawn with both yellows and sent: Velox's own (my advice) and Muse's gold (#E8C476), which turns grey-beige on the small dark badge. **PICKED (17:02): Velox's own yellow.**
- Muse's blue for Wi-Fi Direct isn't used: blue is Bluetooth's.
- Yellow also means "tap here" and "FASTEST". So that they don't mix: the router's badge is never a solid yellow area, and in test results only the router's sign is yellow, its name and speed stay white unless it won.
- **Speed test buttons:** the picked route and "Test" are glass like the others, no longer solid yellow, with a yellow edge and yellow words, so it's still clear what's picked and what starts it (my addition). "Stop" stays solid red. The PC's Test button the same.

## 16. The bar shows the route (user, 25 Dec 17:02)
"No more progress bars in yellow unless they are sent by the router. … The progress bar will tell me exactly which route was used."
- **The bar, the line with the speed and the route's name on a file's card wear the route's colour**, on phone and PC, in the chat and wherever a transfer's bar shows (the row on the home screen, the PC's list, the route bars in "Send to", the notification's colour). "via …" stays as words, so it never hangs on the colour alone.
- **A file that changed roads shows it (my addition, drawn):** the first part of the bar yellow, the rest violet, "via Router, then Wi-Fi Direct". Needs a new small list on the transfer: where each route began (saved with the chat, sent along so both devices show the same). Older cards have one route, so one colour.
- **Stopped or failed (user, 17:09): the part that got there keeps its route's colour, only the rest is red,** "because that's the one that did not make it". The word "Stopped" or "Failed" is red too; the line with the speed keeps the route's colour. After Resume the red goes, and the bar goes on in the colour of the route it goes on with. In the row on the home screen the same. Waiting, nothing moved yet: no colour. Paused: the route's colour, dimmed. The update's bar isn't a route: it stays yellow.
- The same three colours in every log, on both devices.
- **The lines under each route in the PC's speed test (user, 26 Dec 04:16: "still showing all in white").** Found: they have one fixed pale colour in `MainWindow.xaml` (`Lines`, `TextLo`); only the full log below and the "What happened" window know the routes, in the old colours. All of them take the colours from one place (`RouteColors`), the speed numbers stay white, a line about a problem stays red. The phone has the same fault (`Ui.kt`, the running route's steps, `TextLo`): fixed together.

## 17. FASTEST burns (user, 25 Dec 17:02: "some sort of fire glowing out of the word")
- Drawn with real app code and filmed: heat rises from the letters, cools and flickers; the word itself stays still, light yellow with a thin dark edge, so it stays readable. The film is the approved kind of look, once he says so.
- A small field of numbers (156 × 60), no shader: works on Android 8 and up, and the same way on Windows. About 1.3 ms a step on the build machine, 30 steps a second.
- **It burns for 5 seconds, then stays as a still picture of the flame (user, 17:12; first said 10).** Again for 5 seconds when the speed test is opened again. Only the newest result burns, older ones in the chat keep the still flame. With battery saver, or animations switched off in Android or Windows: still from the start.
- "About the same" (no winner): no fire.
- The code: `tools/look/Fire.kt` and `tools/look/preview.patch` (all of today's drawings) on the branch `test/look`.

## 18. Battery (user, 26 Dec 01:21: "now we should worry about the battery, right?")
**P30 Pro on 0.2.4, 25 Dec 16:33 to 01:18 (not charging):** 68 % → 56 % in 8 h 45 min, with use in between. The one clean hour (19:45-20:45, screen off 59 min): 1 %. Velox's estimate for all of it: 9.0 mAh. For comparison: 15:22-16:33 Velox was closed (Quit), and the phone went from 78 % to 68 %. No sign that Velox is the big user, but no proof either: 1 % steps are coarse, and the estimate is made of fixed figures nobody has measured.
**The counter is wrong when the phone sleeps (read in the code, `Battery.tick`), fix with it:**
- A gap of more than an hour is cut to one hour: 203 min show only "beacon on 73 min". Corrected, Velox's share is about 14 mAh instead of 9 (still about 0.3 % of 4200 mAh).
- The whole gap is booked on what is true at waking up, and the phone usually wakes because someone switched the screen on: "screen off 13 min" in 203 min. Fix: book the gap on the state before it, and count screen on/off from Android's own messages.
- "Velox about 13.7 of 0 mAh": without a battery counter show the percent instead.
**What to do:** section 7 first (the Wi-Fi lock while Velox is on screen), the only real cost found so far. Then a measured comparison: the same phone, screen off, two hours with Velox and two without. **Waiting for:** the Red Magic's own log (it has Android's battery counter) and Android's battery page with Velox on it.

## 19. First test night on 0.2.4: Red Magic and P30 Pro (user, 26 Dec 03:40, both logs)
**Passed:** All routes finished with a result on both phones, nothing hung, the join message stayed for as long as he left it (65.6 s, on purpose) and closed by itself, Velox came back to the front by itself. **Auto with a real file (P30 Pro → Red Magic, 1.58 GB):** router 16.8 MB/s after 5 s, moved by itself without a question, one failed way of hosting didn't stop it, 44.3 MB/s, the last 1.24 GB in 28 s instead of 1 min 46 s.

| Route | P30 Pro → Red Magic | Red Magic → P30 Pro |
|---|---|---|
| Router | 18.3 | 26.7 |
| Wi-Fi Direct, Red Magic hosts | **54.0** | 66.6 |
| Wi-Fi Direct, P30 Pro hosts (needed his tap) | 52.9 | **78.8** |
| Hotspot, Red Magic hosts (channel 149) | 45.5 | 35.0 |

**A. MUST: the join message covers everything, on both devices (user).** "If I wasn't looking for the message, I wouldn't have found it." Agreed twice already (v0.2.3 section 29, v0.2.4 section 5: "the same for any device that waits for another one to join"); built on the PC, forgotten on the waiting phone, my mistake.
- The waiting phone still shows the small line (`ManualJoinBanner`). It gets the full-screen message like the PC: "On Eyad RM11, connect to this hotspot", the name, the password, [Skip hotspot] in a test, else [Cancel]. It goes on every sign that the other phone is there, and after 10 s without a sign that it still waits.
- The joining phone: for the first 15 s there's Android's own small window over Velox, and Velox behind it stays sharp (the blur hangs on `manualJoin` alone). Blur it from that moment too (`dialogUp`).
- **He saw the message in the middle, over the test, with nothing blurred (03:45).** Tried with 0.2.4 on virtual phones with Android 14 and 16, over the open speed test, also with battery saver and after coming back from another app: Velox's own message blurs and darkens everything. The log says that message was up from 03:34:14 (its yellow button was pressed at 03:34:54), and Android's own small window before it from 03:33:59. So most likely he means Android's window, where Velox really stays sharp. **Not certain:** picture sent to compare. If the Red Magic shows this message without the blur, it's a fault of its own there; then a nearly black cover instead of the blur, which works everywhere.
- Android 8-11 (the P30 Pro) can't blur: nearly black instead.

**B. MUST: Velox took its request back while Android was joining.** 03:34:11 the Red Magic left the router (Android was on its way), 03:34:13.9 Velox's 15 s were over and it withdrew the request, 03:34:18 back on the router. So he had to do it by hand. Fix: once the phone has left its network, wait up to 12 s more.

**C. MUST: who hosts for a file.** Auto took the P30 Pro as host because it was faster on the whole (52.9 / 78.8). But this file went the other way, where the Red Magic as host is as fast (54.0), and joining the P30 Pro's group needs a tap. 17.8 s went by until the link stood. Fix: compare in the file's direction; a host that was joined without a tap wins unless the other is more than 25 % faster.

**D. MUST: the P30 Pro didn't come home by itself (03:35:57-03:38:10); he put it back on the router by hand (user, 03:45).** Android refused both searches, and since Android 10 an app can't make it reconnect. The test gave up "P30 Pro hosts" because of it.
- The line "Not back on … yet [Open Wi-Fi]" is only on the home screen; he was in the chat with the speed test open. It must show wherever he is, in the chat and over the speed test, and on the other phone too ("P30 Pro isn't back on its Wi-Fi yet").
- After 10 s Velox opens Android's own small Wi-Fi window by itself when it's on screen: opening it makes Android search, which often is enough. To be tried on the P30 Pro.
- The test waits for it instead of giving up the last part.
- **Rejected (user, 03:45): skipping Hotspot in All routes when Wi-Fi Direct worked.** "The hotspot has shown variable results across other devices." He's right: with the realme the hotspot won (31.0/38.4 against 31.8/35.0), and here the two differ too. All routes keeps testing it.

**E. The Red Magic hosted on 149 instead of 36** in the hotspot part: it was asked 0.6 s before it was back on its own Wi-Fi ("internal error" twice). Wait until the host is home.

**F. A wrong accusation: "Your router isn't passing anything" (01:21-01:41, three times).** The P30 Pro's own Android refused Velox's call ("EPERM, not permitted"), just after Velox left the screen there. So probably not the router, but Huawei's limits for apps in the background. Say that instead when the other device reports it, once, with the way to allow it. To be proven: same place, P30 Pro with Velox on screen and off.

**G. Small:** the card says 27.8 s and "346 MB was already there" for a file that took 57 s in all: count the whole way (fits section 16). The Red Magic's log says channel 149 for the file's link, it was 36. "Expected 65.0 MB/s (guess)" right after a test: that's measured. "Takes about 1 minute": 3 min 34 s here, about 1 min 45 s without his wait and the P30 Pro's way home.

## Before building (user, 25 Dec 15:58)
"We're not going to build anything until we see all the improvements that have been done in that latest version." He tests 0.2.4 heavily tonight at the pharmacy (night shift) and sends the logs. **0.2.5 is not built before those results are read**, and what they show goes in here first, bugs before looks.

## 20. MUST: the PC's speed panel never caught up with the phone (user, 26 Dec 04:22, video of the Dell)
"The logs have no scroll down. … I can only see the router and half the Wi-Fi Direct. … all white and without the green dots. … it still says up and down." All true, and all my miss: compared piece by piece with the phone's code now.

| | Phone (0.2.4) | PC (0.2.4) | 0.2.5 on the PC |
|---|---|---|---|
| Scrolling | the whole panel | only the full log; the results above it are cut off (`MainWindow.xaml`: the card sits in a fixed top part). On the Dell the hotspot, "Hide what happened", the notes, "Copy again / Show the file / Send it" and "Show the full log" can't be reached | the whole panel scrolls, "Test" and "Logs" stay in place on top |
| Width | the whole screen | 250 fixed | about 320, up to 380 in a wide window; name and speed of one direction on one line when they fit |
| Steps under a route | green tick, red cross, ring on the running one | plain text | the same marks as the phone |
| Colour of the steps | pale (same fault) | pale | the route's colour on both (section 15) |
| Full log | time, dot in the route's colour, problems red, stops following when you scroll up, "Latest" | plain lines, no time, no dots | the same as the phone |
| Under 15 % apart | "Router and Wi-Fi Direct: about the same" | nothing | the same line |
| Words | "measuring upload, then download", "up / down" | the same | see below, on both |

**No up and down anywhere, on both devices.** "Router: measuring Dell AIO → P30 Pro, then back (about 6 s)…", "Router: Dell AIO → P30 Pro 17.9 MB/s · back 14.8 MB/s". Also in the streams test, the phone's results card (its "Upload / Download" columns), the route race card and the copied logs. **Careful:** both devices read each other's numbers out of these very lines (`LiveTest`, "up … / down …"). So the words that travel stay as they are for 0.2.4 on the other side, and each device turns them into names when it shows or saves them.
- Lines that begin with the route's name lose it under that route's own heading ("measured: …" instead of "Router · measured: …"): shorter, more fits.

**Proof before the release:** the PC run-through opens the panel after a full test at 1366×768 and 1920×1080, at 100, 125 and 150 % scale: everything must be reachable by scrolling. The phone's and the PC's panel are put side by side in one picture.

## 21. The Folder button opens the wrong place (user, 26 Dec 04:48, Red Magic; small, "if not in the next version, the version after it")
"It tries to open the Android file manager, but not on the same folder at all. It shows like downloads, and … Files by Google shows a weird folder." The three files themselves arrived and play.

**Read in the code (`Platform.showFolder`):** it asks for the right folder twice, and when both are refused it opens plain "Downloads" without a word. Most likely the refusal is our own doing: the request carries "let the other app read this" (`FLAG_GRANT_READ_URI_PERMISSION`), for a folder address Velox isn't allowed to pass on; Android answers that with a `SecurityException`, which is swallowed. Not proven yet: nothing about it is in the log.
- **Fix (small, 0.2.5 if the rest is done):** without that flag, to Android's own Files app by name first (`com.google.android.documentsui`, `com.android.documentsui`), as it's the one that understands such an address; then whatever app takes it. Every try and refusal gets a log line.
- If none can: say so ("Your files app can't open folders directly. It's in Download › Velox"), never open a wrong folder silently.
- **Check first:** virtual phones with Android 10, 14 and 16; then the Red Magic and the P30 Pro (Huawei has its own file manager).

## 22. "Open" on a card with several files (user, 26 Dec 04:48: "Which one does it open? I sent 3 files.")
Today it always opens the first one in the order they were sent, and doesn't say which, on the phone and on the PC. The others can't be opened from the card at all (a received folder has no Open).
- **One file:** "Open" opens it, as today.
- **Several:** the button says **"Open…"** and shows a small list over the card: every file with its picture or sign, name and size, in the order they were sent; a tap opens that one. The list stays there when you come back, so the next one is one tap away. Long press (PC: right-click) on a line: share, show in folder.
- A file that was moved or deleted since is crossed out in the list, the others still open.
- Many files (over 50): the list scrolls, with a search line on top. A received folder: the same list, with the folders' names.
- The same on the card of the device that sent them, and on the PC.
- The list is the same piece as "The folder inside Velox" (0.2.6, section 2): built once, for this card's files now, for the whole folder later.

