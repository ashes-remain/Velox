# Found in v0.2.5.1 (night of 26-27 Dec, first real devices)
Four logs from Eyad (00:41, 00:43, 00:44, 00:58): Red Magic, Galaxy A15, Dell AIO. Read by Milo first, then by Claude, checked in the code. Built in 0.2.5.2.

**Works:** forgetting (Red Magic with the Dell, A15 with the Red Magic: known on both sides at once, the question comes, the test runs). The tie between the two phones names a route. Every phone-to-phone route 38-43 MB/s.

## 1. The phone was on the Dell's hotspot, and Velox didn't see it (A15, 00:41:14-00:41:23)
- `Brain.quietRecheck` started its Wi-Fi Direct check in the middle of the join. It only looks at `busyNow()`; the file had broken off a second before, so Velox looked free. It also reads the channel of whatever Wi-Fi the phone is on: it took the hotspot's 149 for the router's. The same happened on the Red Magic (00:29:44, 157), without harm.
- `Routes.alreadyOn(ssid, pc = true)` first looks for 192.168.137.x, then falls through to the rule for phones: "the first network without internet". That was the check's own group, 192.168.49.1. A moment later the group was gone, so binding to it gave EPERM, and Velox said "the PC doesn't answer".
- **Fix:** no self-check while a route is being set up, a file waits or the phone isn't on its router; for a PC only a 192.168.137.x address counts. Channels 149 and 157 saved by these checks are thrown away.

## 2. The router crawls while the PC's hotspot is up (A15 to Dell, 00:39:40-00:41:20)
The Dell has one radio: router on 36, its hotspot on 149/153. Same file, same router:
| | MB/s |
|---|---|
| hotspot up (00:39:50, 00:40:00, 00:40:49, 00:41:20) | 4.0-4.8 |
| hotspot closed (00:41:00, 00:41:10) | 7.5, then 12 |
| in the test, nothing else on | 14.9 |

So every try to reach the hotspot costs the running file about two thirds of its speed, and Auto tries up to three times. The phone's own scanning may be part of it.
**Fix:** with a PC whose hotspot is on another channel: one try, about 15 s at most, then closed and left alone for this file.
Not known: why the phone didn't see the hotspot for 20 s in the first try, when it took under 3 s in the test and in the third try.

## 3. A picked route makes the file stand still
Red Magic to Dell: about 22 s (picked 00:29:22, moving again 00:29:46). A15 to Red Magic: about 15 s (00:36:12-00:36:28). The old link closes first, then the new one is set up, with a tap in between; nothing moves meanwhile. The speed on the card leaves these gaps out (1.81 GB "in 41.4 s", really 72 s).
**Fix:** the router carries the file until the new link is there. Breaks rule 2 of the handover today.

## 4. The hotspot's number is too low towards the PC
Red Magic to Dell: 19.0 in the test, 40.7 with a real 1.72 GB file. That file still ran at 25 in its first 10 s. The test counts 3 s each way.
**Fix:** on a link with two channels go on measuring until it stops climbing (10 s at most). A real file of 1 GB or more already replaces a test's number (`Auto.note`); a later, lower test must not push it out again for 7 days.

## 5. The screen and Auto say different things
- A15 and Dell: "Best: Wi-Fi Direct", then Auto goes to the hotspot. Auto was right by its rule (nobody loses internet); the screen never says so. The card needs "Auto's pick" there too, with the reason.
- A15 and Red Magic: "about the same: Auto takes Router", then the file sets up Wi-Fi Direct anyway (rule of 26 Dec for big files between phones). **Fix:** a router known to be within 15 % keeps the file.
- **Eyad's wish (00:51): with a PC, the hotspot comes right after the router,** because nobody loses the internet. Proposal: router, then hotspot by itself, and Wi-Fi Direct only as a question, when it's about twice as fast as the hotspot or the hotspot didn't work.

## 6. Smaller
- "Outlet-plus_5G isn't passing anything" (00:38:32) came while the phone was still on its way home from the hotspot. Only say it after 10 s on the router.
- The PC's copy of the phone's test lines has the two directions swapped (00:38:33).
- The PC says its hotspot is on channel 36; the phone sees 157. Take the phone's word.
- Old addresses (192.168.49.1) are still called after the link is gone.
- "the phone is asking you to join" stands in the PC's log three times a second.
- The header of the log shows the phone's mobile-network address: leave it out.

## 7. The file stood still: paused by hand, then slow to resume (A15 to Dell, from about 00:42:05; fourth log, 00:58)
- 00:41:49 the file still runs (2.9 MB/s, router). From about 00:42:05 nothing moves any more, on either side, until the logs end. The hotspot is picked again, the phone joins it at 00:42:37 (the right PC, 192.168.137.169), and it carries nothing.
- The times fit the code exactly: `Mover.arrived` waits 20 s for data, `Sender.move` 30 s, then 40 s more: 00:42:38 + 90 s = 00:44:08, "Hotspot didn't carry the file · sending over Hotspot" (a sentence that says two opposite things). Both waits run out like that only if the file is **paused, or stuck in "Reconnecting…"**, the whole time.
- **ANSWERED (Eyad, 27 Dec 01:05): he paused it a couple of times** to try other routes and see why it crawled; after Resume it "got stuck for some while" before it went on. So it didn't hang by itself (my first reading was wrong). What stays: the slow start after Resume (cause not known, the log says nothing about pause and resume), and a route change that waits 90 s for a file somebody paused, then blames the hotspot.
- **Fix, either way:** a pause, a resume and who pressed it go into the log. A file that isn't paused by hand and hasn't moved for 15 s starts again over whatever connects the two, router first, and says so. If it is paused, the card says "Paused" and no route change waits for it.
- So there's still **no real speed of the Dell's hotspot with the A15**: 22.5 is only the test's.
- "already on Velox-Dell_AIO: on 192.168.1.197" (00:42:36): the same fall-through as in 1, this time with the router's own address. The fix in 1 covers it.
- The quiet battery line at 00:58 is fine: 16 minutes, about 2.4 mAh.
- **Resume was pressed on the A15** (Eyad, 27 Dec 01:08), the sending phone itself. So it's the sender that was slow to go on (`Sender.unpark`, then the offer and its waiting for a connection), not a message that got lost. About 20 s (Eyad, 01:09).
- **Most likely cause, found with that number:** Bluetooth was off on the A15 (confirmed by Eyad, 01:10). `Sender.reachIt` asks Android to turn it on and then `Radios.needBt(20_000)` waits up to 20 s for it, even when the connection is back. In the log: asked at 00:41:20.1, back on the router at 00:41:24.5, the file moves again at 00:41:41.0, so about 16 s for nothing. Proven for that stop; not for the one after Resume, which the log doesn't show. The same shape for Wi-Fi: `needWifi(30_000)`.

# Second log of the night: Red Magic and S9 Ultra (02:18, another place, two Wi-Fi networks)
**Works:** forgetting, asked again and accepted, twice. The second time with the S9 off the router: **the question came over Bluetooth** within a second of the knock (02:15:48), and the message arrived when Eyad had tapped Accept (02:16:22; the "36.1 s" in the log are his 33 s, not Bluetooth's). A *file* with only Bluetooth in between isn't proven: that one was sent after the S9 was back on the router. A 1.72 GB file: 46.9 MB/s, on Wi-Fi Direct after 2 s, without a stop.
Not to be compared with 26 Dec (87-106 MB/s): another router, and the Red Magic had a weak link to it (15-30 MB/s shown).

## 8. The wrong Wi-Fi counts as home (Red Magic, 02:06:04 and 02:12:49)
- After Velox let go of a link, Android put the Red Magic on "goold2" (2.4 GHz, 192.168.100.x) instead of the router it came from (H155-383_7F8F_5G, 192.168.8.x).
- `Home.onRouter()` is true for **any** Wi-Fi network. So `comeBack` wrote "back on H155-383_7F8F_5G after 4.0 s", which was wrong, cleared `from`, and nobody looked any further. The name was known the whole time and never compared.
- The test then waited 120 + 20 s ("Waiting for Dr. Eyad's Tab S9 Ultra to be back on its Wi-Fi…": the wrong device blamed), called the S9's old address 25 times and gave up on the hotspot.
- **Fix:** home is the network it came from (name, or its address range where Android hides the name). On another one: said in plain words on both devices ("This phone is on goold2. The S9 is on H155-383_7F8F_5G"), Android's Wi-Fi window with one tap back (an app can't switch a saved network itself), the talking goes on over Bluetooth meanwhile. No calls to an address from another network. A test waits 10 s for it, then asks, instead of 140 s in silence. A file doesn't need the router: Bluetooth, then Wi-Fi Direct.

## 9. A test's hotspot step starts on top of the last one (02:11:14-02:12:27)
"The same link as Wi-Fi Direct, measured once" is right, but the link stays open. So the Red Magic couldn't host its own group ("Eyad RM11 is on another phone's group"), fell back to Android's local hotspot, and the S9 had to be joined by hand (50.6 s). The result (30.0 / 24.9) is the fallback's, not the group's.
**Fix:** close the link before the other phone hosts.

## 10. The winner is measured with a host Auto doesn't use
Test 30: Wi-Fi Direct won with 57.3 / 38.7, **with the S9 hosting**, which costs the Red Magic a tap. Auto rightly lets the Red Magic host: 41.2 / 34.8. The router did 49.9 / 33.0. So by what Auto really does, router and Wi-Fi Direct are about the same, and the router should have been its pick.
**Fix:** the verdict counts the host Auto would use; the faster one with a tap stands next to it as information.

## Smaller
- "expected 61.6 MB/s, guess": after Forget all results are gone, so it's the lower of what the two did with others. Right as designed, but a guess across places; a test's record of this pair would have said 41.
- "direct" / "through the router" is a guess too (`viaText`: above 45 % of the slower link's rate). In test 30 the rate read 22.9 at that moment, so nearly anything would have counted as direct. 49.9 MB/s is still too much for this link through a router, so it was very probably TDLS.

# Third log of the night: Red Magic and S9 Ultra again (Test 31, 02:48)
goold2's Auto reconnect was off on the Red Magic: this time it came home to its own router in 4.6 s. All three routes at full speed: router 104 / 82.6 (direct), Wi-Fi Direct 88.8 / 92.2 with the Red Magic hosting, 106 / 82.2 with the S9 hosting, hotspot 73.1 / 83.1. "About the same: Auto takes Router": right. Two hours earlier the same two did 41-57: the Red Magic's link to the router read 15-30 MB/s then and 76.5 now, so that was distance, not Velox.
**Correction to section 9:** the leftover link doesn't happen every time. Here the Red Magic had left the S9's group (02:50:17) before it hosted, and its own group came up.

## 11. The Red Magic doesn't get into the S9's group by Wi-Fi Direct (every test: 14 s, then a tap)
- Only a test started by hand tries it (`enterGroup`: `!connectBroken() || handTest()`). For files Auto lets the Red Magic host, no tap, no 14 s. So no file hangs on it.
- **It's not a "can't"** (the two pairs and this fix were already noted on 25 Dec, PLAN-v0.2.4 section 14; the S9 joins and tonight's three failures are added here; the P30 Pro got into the A15's group at the first try, so it's about the Red Magic). In all old logs it got in four times: S9 (21 Dec, 08:54 and 10:01), OnePlus 15 (25 Dec 01:23:57, 0.3 s), realme Pad mini (25 Dec 01:41:22, 1.2 s). For the last two the failed try stands right before, with the same group:
  | | Android's list of networks | result |
  |---|---|---|
  | OnePlus 01:20:47 | 110 s old when it had failed, group not in it | never joined, 14 s |
  | OnePlus 01:23:57 | the group had been seen 36 s before | in after 0.3 s |
  | realme 01:40:23 | 166 s old, group not in it | never joined, 14 s |
  | realme 01:41:21 | it had been on that very group 6 s before | in after 1.2 s |
  | S9 02:05, 02:09, 02:49 | 153, 250 and 71 s old, group not in it | never joined, 14 s |
- **So probably:** the Red Magic only gets in when Android has seen the group a moment ago. Not proven: few cases, and its own Wi-Fi had also just changed in both good ones. "Android says 0 / -1" (Milo's clue) is the group's security type: 0 = WPA2, -1 = not told by Samsung. OnePlus's group offered WPA2 and WPA3 together and it got in all the same, so that isn't it.
- **To try:** the joining phone searches first (one scan, at most 5 s) and connects as soon as the group is in the list. If it isn't in the group after 5 s: joined as Wi-Fi, as today. Costs nothing if the guess is wrong, and the test gets 9 s shorter.

## 12. The hotspot step between two phones asks for taps it doesn't need (Milo)
The Red Magic left the S9's group, joined the same one again by hand (10.5 s), and the number was then taken from before. Between two phones the hotspot *is* the other phone's Wi-Fi Direct group. **Fix:** a host whose group was already measured isn't joined again: the result is taken over at once. Only a host whose Wi-Fi Direct didn't work is tried as a hotspot. Saves about a minute and two taps in this test.

# Fourth log of the night: P30 Pro and Red Magic (Test 32, 03:24-03:32)
**Passed:** the slow P30 Pro to Red Magic (31-32 before): 62.3 steady and 62.8 for a whole file over Wi-Fi Direct. Leaving the chat: from the P30 Pro on Wi-Fi Direct (03:31:06), from the Red Magic on the hotspot (03:31:51, P30 Pro home after 1.6 s) and on Wi-Fi Direct (03:32:35). Leaving while a file runs (Red Magic, 369 MB, Eyad confirms he left during it): no question, file done 03:32:33.4, link closed by itself 03:32:35.6. The log doesn't say when he left: **a line for it goes in with point 2.**
The Red Magic failed again to join the P30 Pro's group by itself (list 319 s old, group not in it): fits section 11.

## 13. The test promises more than a file gets (Eyad: "20 MB or even more off")
| P30 Pro to Red Magic, Wi-Fi Direct | MB/s |
|---|---|
| Test, P30 Pro hosts (needs his tap): the headline, and what Auto expected | 69.0 |
| Test, Red Magic hosts: what Auto really uses | 55.6 |
| Real file, at full speed | 62.3 / 62.8 |
| Real file from the first byte, 1.27 GB | 44.8 |
- For the same host the test isn't too high. The headline belongs to a host no file uses (section 10).
- The rest is the start: the file moved over at 03:29:01 and did 9 → 47 → 62 in about 20 s. A file that starts on a link that's already up has 62.8 at once. Why the start is that slow isn't known yet.
- **Fix:** headline, winner and Auto's history only from the host Auto uses; one that needs a tap stands below, small, "with a tap". Under it what a file gets: "1 GB: about 25 s", setup and start included, corrected by real files.

## 14. Auto offers the hotspot though Wi-Fi Direct costs nobody the internet
- 03:29:53, Router picked by hand: "Hotspot expected 69.0, saves 19 s, asking". Not a tie and not the order: `Mover.look(mine = true)` takes the way with the highest number and **never looks at what it costs** (`listOfNotNull(w, c).maxByOrNull { it.mbps }`). `better()` does the same, and the PC has both (`Mover.cs` 256, 294).
- Wi-Fi Direct lost on numbers because the first real file had just replaced its 69.0 with 44.8 (whole file, start included; `PhoneRoutes` 191), while the hotspot kept the 69.0 of a test with the P30 Pro hosting. By the sum the hotspot saved 19 s, Wi-Fi Direct 18 s.
- **Fix:** a way that costs nobody the internet is offered first. One that does only if it saves at least 30 s *and* a quarter of the time more. Full speed is compared with full speed; setup and start are added as seconds. Phone and PC.

## 15. The line in the chat is always violet
`StepsLine` uses `DirectCol` for every live line. **Fix:** the colour of the route the line is about (`routeCol`), hotspot orange, router its own; none named: neutral.

## 16. Google Files doesn't find a saved log
Received files are reported to Android (`MediaScannerConnection`, `Transfer.kt` 1030), logs never (`Logs.save`). So the file is there, but unknown until a restart. **Fix:** the same call after a log is written, and for the downloaded update.

# The quick fix, 0.2.5.2: BUILT ("go ahead and build", Eyad, 27 Dec 03:54; all 17 points)
1. **Resume goes on within seconds,** on whatever connects the two, router first. Bluetooth (and Wi-Fi) is asked for, but nothing waits for the answer: the file goes on the moment any connection stands. Bluetooth coming on late never interrupts or re-routes a file that's moving (Milo). Checked on two virtual phones with Bluetooth off: pause, change the route, resume, again and again; the PC's code is looked at for the same wait. A file paused by hand stays paused, and no route change waits for it or blames the route.
2. **Pause, resume and "Reconnecting" stand in the log,** with who pressed it and on which device.
3. **No self-check during a route change** or away from the router; for a PC only a 192.168.137.x address counts (section 1).
4. **A picked route doesn't stop the file:** the router carries it until the new link is there. A PC's hotspot on another channel gets one try (sections 2 and 3).
5. **With a PC: router, then the hotspot by itself, Wi-Fi Direct only as a question** (section 5), and the test's card says which one Auto takes.
6. **Log files say what they are, in their name** (Eyad, 27 Dec 01:11: "this is urgent": between which devices, when it was taken, what it contains). Today: `velox-logs-20261227-004455.txt`.
   - **DECIDED (Eyad, 01:12): the time comes first, then the two devices; Velox only at the very end.** **No spaces, dots instead (01:14);** a dash between the parts, a plus between things that belong together: `00.44.27.Dec-Eyad.RM11+Galaxy.A15-1.test+1.file-Velox.0.2.5.1.txt`: the time and day it was taken, both devices with their own names, what's in it, the version (both, if they differ). The year stands in the file's first line.
   - What's in it, counted from the lines: tests, files, and what went wrong: "2.tests+3.files+1.broke.off". Velox's own logs and updates aren't counted as files. Nothing in it: "no.tests.or.files".
   - "All logs" (more than two devices): "Eyad.RM11+2.others". The log of one test: "Test.11.All.routes".
   - Only characters every system takes (no colon, slash, quotes); long device names are cut at 20 characters, so the end isn't lost. If a name exists already: ".2" before ".txt". A space, dash or plus in a device's own name becomes a dot.
   - The first line in the file says the same, plus the stretch of time it covers.
   - The same on phone and PC (`Logs.save` in Logs.kt, Logs.cs). Whatever looks for old logs by "velox-logs-" (cleanup, counting files) must know both names.
7. **A hint when Bluetooth is off, in two strengths** (Eyad, 27 Dec 01:17, 01:22, 01:23 "Agreed", refined 01:30: "leave a way out"; Milo: each at its own moment).
   - **Velox is opened with Bluetooth off:** the yellow bar, like the update's: "Bluetooth is off. With it, Velox finds your devices faster."
   - **No device found for about 10 s on the home screen, Bluetooth off:** the blurred screen, like the one for Wi-Fi: "No device found, and Bluetooth is off."
   - **Both have two buttons:** **[Turn on]** (or **[Open settings]** where Velox can't switch it on itself) and **[Cancel]**.
   - **Cancel, on either, and the whole hint is gone,** bar and blurred screen, until Bluetooth was on and is switched off again, or Velox is updated.
   - **A line that stays (Eyad, 01:36):** under the name on the home screen, **in the place of "Bluetooth beacon on"** and in **glowing yellow letters** (01:37): **"Velox works better with Bluetooth"**. The glow is soft and breathes slowly for a few seconds when the home screen opens, then stays still (battery; with animations off: still from the start). A glow, not fire: fire is FASTEST's. **PICKED (01:58): the strong glow;** sizes and colours in PLAN-v0.2.6, section 0.2.5/13. Here on today's home screen, in the beacon line's place. Only while Bluetooth is off, and for as long as it's off, also after Cancel and also if turning it on failed once (that may have been a one-off). It can't be dismissed and covers nothing. A tap turns Bluetooth on, or opens the settings. It goes the moment Bluetooth is on. Not on a device without Bluetooth. Phone and PC.
   - **Bluetooth that's broken:** still off about 10 s after "Turn on": "Bluetooth didn't turn on." **[Open settings]** **[Cancel]**. After Cancel there: never again, not even after an update, until Bluetooth has really been on once.
   - No Bluetooth in the device: no hint at all. Permission refused: its own words, with "Open settings".
   - Never over a running file. No sound, no notification, nothing waits for it (point 1): everything works without Bluetooth over the router or a code. Phone and PC.
8. **Home is the router it came from,** not any Wi-Fi (section 8). **Decided (Eyad, 27 Dec 03:21).**
9. **A test closes each link before the next step, and its winner is what Auto really uses** (sections 9 and 10).
10. **Search first, then join** a phone's Wi-Fi Direct group; 5 s instead of 14 (section 11). **Decided (Eyad, 27 Dec 03:21).**
11. **No second join in the hotspot step** of a test between two phones (section 12). **Decided (Eyad, 27 Dec 03:21).**
12. **Honest numbers in the test** (section 13). **12 to 15 decided with "build" (Eyad, 27 Dec 03:54).**
13. **Never the hotspot where Wi-Fi Direct does about the same** (section 14).
14. **The chat line has its route's colour** (section 15).
15. **Logs show up in Google Files at once** (section 16). **Decided (Eyad, 27 Dec 03:51).**
16. **The new app icon** (A, Android and Windows; PLAN-v0.2.6 section 5) comes forward into this build. **Decided (Eyad, 27 Dec 03:51).** The rest of the new look stays in 0.2.6.
17. **The device that's busy with this one stands first and glows** (Eyad, 27 Dec 03:53, for this build). While the other device runs a speed test, its row on the home screen goes to the top, its outline glows strongly and it says "Speed test running". Today the list is sorted by reachable, then by name (`Core.kt` 597). Back to its place a few seconds after the end. Phone and PC. **Decided with "build":** the same for a running file, in the colour of its route; two busy at once: both on top, the newest first; the list never jumps while a finger is on it.
Everything else here goes into 0.2.6.

## How it was built (for whoever reads the code)
- **1, 2:** `Sender.reachIt` asks and goes on; Bluetooth only after 6 s without a connection (1.5 s without a router), never on the way home. `TransferEvent.byHand` = paused by somebody: `Mover.arrived` and `Sender.move` don't wait for it. "paused / resumed by hand on …" and "goes on over … · 0.3 s after Resume" in the log.
- **3:** `Prep.quietRecheck` waits for 30 calm seconds on the phone's own router. The saved channels of older checks (`cd_…`) are thrown away with the update.
- **4:** from a fast link to Wi-Fi Direct: back onto the router first. To a hotspot between two phones the file still stops for the join: one of them leaves the router. A PC's hotspot: one try per file.
- **8:** `Home.isHome()` (name or address range), `Home.elsewhere`. After 2 minutes on the other network that's home; the same when the way back began over 10 minutes ago.
- **10:** `Routes.seek`, only on a phone that once never got in (`p2p_look`) or whose connect fails. Others join as before, so nobody gets slower.
- **5, 9, 12, 13:** `Auto.verdict` tells the route Auto takes from the fastest one; `Hosts.auto` = the host without a tap; `Hosts.dir` no longer mixes hosts. `Pace.steady` is the full speed, `Auto.noteStart` the seconds before it (8 s for Wi-Fi Direct until real files say otherwise). A question that costs somebody the internet needs 30 s and a quarter of the time. A router within 15 % keeps a big file.
- **6:** `Logs.nameOf` (both sides). **7:** `BtHint`. **16:** `tools/icon/make.py`. **17:** `busyWith` / `Peer.LookBusy`.
- Rules that need no phone are tested in `android/app/src/test` (`gradle :app:testReleaseUnitTest`).
- Also: the phone's mobile address is gone from the log's header, and "isn't passing anything" isn't said within 10 s of coming home (section 6).

**Not provable here, only on Eyad's devices:** whether the Red Magic gets in when it searches first, real speeds, the wrong Wi-Fi with two saved networks, Bluetooth really being turned on.
