# Velox v0.2.4: notes for the next build

The single source for v0.2.4. Started 24 Dec 2026 while testing v0.2.3-beta. **Status:** built 25 Dec ("go ahead. Build it. Godspeed.", 06:17), checked in the cloud, see "What the run-through found" at the end. Rhythm agreed 24 Dec, 07:16: one build a day, two at most, tested through the day in between.

**DECIDED (user, 25 Dec 06:15): one big build, everything in it, not two.** One build a day, so the day is for testing and not for installing. Not started until he says "build".
- Built in steps, each its own commit and compiled by itself, so a fault can be traced to its step: 1 the stuck file, letting go of the hotspot, coming home, clean start (22 A, B, 23) · 2 the other MUST points · 3 leaving the chat, picks, kept route (23) · 4 Auto in four steps (20) and shorter tests (21) · 5 new devices, keys (10) · 6 menus, logs, looks, the small things.
- Before it's published: the cut-link test of 22 A and a whole visit (enter, small file, big file, leave, home) in the cloud run-through.
- The test list follows the same order, the most important first.

**Order (user, 25 Dec 02:52): the faults found with the OnePlus and the realme come first (sections 14 and 15, the MUST points).** Before all of them: the two faults of the first real file P30 Pro → A15 (end of section 22, A and B). They can hit any pair.

## 1. First things on 0.2.3 (user, 24 Dec 07:19)
Passed: updating the phone (downloaded once, still there after allowing installs), the offer to delete old downloads, the note about saved hotspots, and **the Wi-Fi button opens the phone's usual Wi-Fi page** (the join message uses the same function).
- Still to test: 0.2.3's own updater. This update was run by 0.2.2's.

## 2. SuperX ↔ Dell, no cable, test 14, all routes (user, 24 Dec 07:23, both logs), 1 min 29 s

| Route | SuperX → Dell | Dell → SuperX | Note |
|---|---|---|---|
| Router | 23.0 MB/s | 22.6 MB/s | as always on this router with PCs |
| Hotspot, SuperX hosts | **53.7** | 35.3 | channel 36, the router's own; the Dell joined in 2.0 s |
| Hotspot, Dell hosts | 23.3 | 19.2 | channel 157 while its one radio stays on the router's 36; the SuperX joined in 11.4 s |

Passed: both PCs hosted, both joins worked at the first try, both logs show a real address (it was empty in 0.2.2), both went home by themselves (1-1.3 s), both hotspots closed with their address gone and the name put back, no overlap. The same numbers on both PCs.
- **BUG: the Dell didn't ask for 5 GHz** ("5 GHz failed here lately: starting with the band on Any"). A test must ignore old failures (v0.2.3, section 3). `Hotspot.Failed5Lately` looks at `Race.Running`, which is only true on the PC that runs the test, not on the one that helps. Minimum: `PcPc.OnHost` with `test` sets a flag that counts too. Bigger picture: one "a test is going on with this device" for both sides, used by every place that skips something because of an old result.
- Windows picked 5 GHz by itself all the same (157), so "the Dell only does 2.4 GHz" in the release notes isn't always true.
- The Dell as host is slow because its radio jumps between 157 and 36, not because of 5 GHz as such. Windows gives an app no way to choose the channel. See the next point.
- **MUST, found in the code: a real file doesn't use the better host.** The test finds "SuperX hosts" and shows it, but `RouteSwitch.SetUp` always calls `PcPc.Up`, so the PC that sets the link up hosts it itself. A file Dell → SuperX would run over the Dell's hotspot (19.2 MB/s, less than the router) instead of the SuperX's (35.3). `pchs_host` without `test` (asking the other PC to host for a file) exists on the receiving side, and nothing ever sends it.
  - Minimum: keep the best host of the last test per pair, and ask that PC to host with `pchs_host`.
  - Bigger picture: also use it as the second way when a PC's own hotspot doesn't start (v0.2.3, section 21, step 2: "the other PC hosting"), and with no test yet let the PC on Wi-Fi 6 host. The minimum alone still fails when the better host can't start.
  - Until then: pick Hotspot **on the SuperX**. The Dell joins it, and files both ways use that link while it's open.
- The 11.4 s join isn't explained by the log. Log two times apart: until the PC is on the network, and from there until it has an address.
- Cosmetic: "its test ended" is written twice.
- **Not tested yet: a real file between them.** In 0.2.2 the test worked too and the files didn't (v0.2.3, section 18).

## 3. SuperX ↔ Dell, first real files on 0.2.3 (user, 24 Dec 07:29-07:32, both logs)

| File | Speed | Test 14 said | Of the test |
|---|---|---|---|
| SuperX → Dell, 1.83 GB | 43.4 MB/s | 53.7 | 81 % |
| Dell → SuperX, 2.23 GB | 33.7 MB/s | 35.3 | 95 % |

**Passed, at the first try (0.2.2 needed six tries and two restarts):** Hotspot picked on the SuperX, the link up after 4.5 s, one file each way over the same open link, the Dell's address in the log. Also passed: the PC update (old downloads deleted on both), one Velox taking over from the other, no "didn't answer a quick check" lines, no "aborted I/O" lines, and **the Dell's Bluetooth beacon started at once and stayed on** through every network change (0.2.2: minutes of "Waiting").
- **What holds real files back (v0.2.3, section 27) between these PCs: the air, not the disks.** The new 10-second lines say 90-100 % of the time was spent waiting for the network, 0-13 % for the disk. The Dell's own link rate fell from 81 to 73 MB/s during the first file. One dip to 20 MB/s for about 10 s in the second, both PCs saw it, no cause in the log. Nothing to fix in the disk part from this; look at the Red Magic's lines next, that pair had the bigger gap (106 against 68).
- **Going home took the Dell 12.7 s after picking Router** (07:32:30.1 to 07:32:42.7); target under 3 s, and 1.0-1.5 s in every other case so far. Cause in the code: `Wlan.Leave` asks Windows once to connect to the home network, then waits 10 s before it asks again. The first request had no effect, the second worked in about 2.6 s. Fix: look after 2-3 s whether Windows is connecting at all, ask again if not; log which try worked.
- **"The copy doesn't work" (user, 07:33; video 07:42): SOLVED, it's the paste.** Copying is fine: the video shows "Both logs copied", and every copy button passed on a clean Windows. But he pastes into **Velox's own message box**, to send the log to the Red Magic's chat, and only the first line arrives: "===== SuperX =====". Cause: the box is a one-line `TextBox` (no `AcceptsReturn`), and Windows cuts a paste into such a box at the first line break, without a word. Every multi-line message from a PC was cut like this, in every version so far. The phone's box is fine.
  - Minimum: a box for several lines that grows to about 5, then scrolls. Enter sends, Shift+Enter makes a new line (the keys have to be read before the box gets them: `PreviewKeyDown`).
  - Bigger picture: (a) what he really wants is the log on the phone, so a third button beside [Copy again] [Show the file]: **[Send it…]**, which opens "Send to" with the file. (b) Ctrl+V of a picture or of files copied in Explorer sends them. The minimum alone still means copy, switch chat, paste, send, and a 73 KB message in the chat.
- Seen in the same video:
  - **"Paste" can't be read in the message box's right-click menu (user, photo 07:45): white letters on a white menu.** The menu is Windows' own white one, but its text takes Velox's light colour. Cut and Copy show only because they're off (nothing selected), and Windows draws those in grey. Fix: Velox's black menu here too, for every text box (rename, settings, "Send to"). To check: Cut, Copy and Paste readable both when on and when off.
  - Confirmed by the user (07:45): pasting into a text document gives the whole log, so only Velox's box cuts it.
  - The speed panel still shows a "Wi-Fi Direct: Didn't work: didn't work last time" row for two PCs, from an old record. Leave it out (v0.2.3, section 18).
  - Names in the speed panel are cut ("Dell A", "Supe") with room left below: give each direction its own line, like on the card.
- Both Wi-Fi cards say they can host Wi-Fi Direct on 5 GHz ("P2P GO on 5 GHz: Supported"), the Dell's too: good news for real Wi-Fi Direct between two PCs (LATER.md). The SuperX's card can't hold a second Wi-Fi connection ("Secondary STAs: 0"), so a PC without a cable does have to leave its router to join.
- Cosmetic: "this PC: Wi-Fi on Velox · Velox-SuperX_HS" shows the profile's name instead of the network's.

## 4. SuperX ↔ Red Magic, test 15, all routes (user, 24 Dec 07:53-07:56, the phone's log only), 2 min 22 s with the join

| Route | SuperX → Red Magic | Red Magic → SuperX | Note |
|---|---|---|---|
| Router | 26.9 MB/s | 27.9 MB/s | TDLS asked for, no gain (24.7 / 29.9): no direct link with this PC |
| Wi-Fi Direct (Red Magic hosts) | **117** | **87.3** | channel 36; test 13 last night: 75.0 / 56.7 with the SuperX's own hotspot on at the same time |
| SuperX hotspot | 91.9 | 73.3 | measured too low, see below; test 13: 106 / 97.1 |

**Passed:**
- The full-screen message came after 5.2 s (75 s in 0.2.2). The button opened the phone's normal Wi-Fi page (`WifiSettingsActivity`). On the hotspot 21.0 s after the start, by the user's own tap.
- **The phone's search works again:** Android's list was 377 s old at the start and fresh (0 s) at 10.1 s, with the hotspot in it, without turning Wi-Fi off and on. So letting go of the Wi-Fi lock helps (v0.2.3, section 13).
- The right PC recognised, the result sent over the hotspot, the group gone in 0.1 s.

**To fix:**
- **The hotspot's number is unfair: one bad round decided it.** 8 streams got one counted round (21.2 up / 80.4 down), 16 streams two (65.5 and 81.0 up). During that bad round the phone was still in Wi-Fi settings: Velox came back on screen at 07:56:03.1, the round had just ended, and the speed rose from then on (65, 81, down to 104). The settings page searches for networks the whole time it's open, which very likely takes the radio away. Not proven, but it fits to the second.
  - Minimum: after a join by hand, wait with the first counted round until Velox is on screen again (15 s at most), and say so: "Joined. Come back to Velox".
  - Bigger picture: a round that falls far under the others is measured once more instead of counted. Otherwise any hiccup (a notification, another app) still decides which stream count files use from then on.
- **The last round (8 streams) was left out** on the phone's side: it ran out of its time limit. Cause in the code: while the phone waits for the user, `Budget.hold` keeps only 30 s ahead, and the measuring alone needs about 35 s. Give a test at least 90 s after a join. The order must always be complete: 8, 16, 16, 8.
- **The hotspot came into view at 10.1 s, 5 s after the message.** Ask Android again the moment it's seen, now with its address, so it may still join by itself behind the message.
- **"SuperX isn't connected" in "Both logs":** pressed right after the test, while the phone was between two networks. Wait up to 20 s for the connection before giving up, and say "waiting for SuperX…".
- TDLS on the SuperX is answered: its driver doesn't do it when a phone asks. Remembered per driver version, as planned.
- **MUST: the Red Magic didn't go back to the router after the test (user, 07:59): he had to connect it by hand.** That also explains "SuperX isn't connected" in the log: it was true.
  - The PC closed its hotspot 0.2 s after the result, the phone's Wi-Fi went away at 07:56:17.4 and nothing came up again in the log. Last night (04:48, 04:55) the same phone was home by itself in about 6 s.
  - **Weakened at 08:05 (section 6): the phone went home by itself in 3.4 s with the lock on.** So the lock alone doesn't explain it. Was the suspect: the Wi-Fi lock again. Velox takes it back when the test goes on (07:55:51) and keeps it while it's on screen, so Android searches less, just when it has to find the router. The same lock hid the hotspots (v0.2.3, section 13).
  - Fix: no Wi-Fi network → let go of the lock at once and ask for a search, take it back when the phone is on a network again. Log how long it took and who brought it back.
  - Not home after 10 s → a line on the phone with a button: "Not back on Outlet-plus_5G yet. [Open Wi-Fi]". The one from 0.2.3 ("You're still on …") only shows while the phone is on the hotspot, not when it's on nothing at all.
  - An app can't make Android reconnect any more; it can only help it search and ask the user.

## 5. The join message on the PC too (user, 24 Dec 08:01)
The phone's full-screen message: "It worked flawlessly. I loved it so, so much." He wants the same on the PC while it waits for the phone: everything in Velox's window blurred, one message.
- Content: "On Eyad RM11, open Wi-Fi settings and connect to this hotspot", **the name** and **the password**, big, as on the phone, and [Skip hotspot] in a test, [Cancel] otherwise.
- This replaces v0.2.3, section 29 ("the other device keeps its small waiting line and isn't blurred") for the PC. The same for any device that waits for another one to join.
- It comes at the same moment as the phone's message, not before: when the phone joins by itself in the first 5 s, nobody sees anything.
- **It may never get stuck.** The small waiting line stayed four times before 0.2.3, and a blurred window that stays is worse. So it goes on every sign that the phone is there (its connection over the hotspot, a test line, a result, a file) and after 10 s without a sign that the phone still waits; Skip and Esc always work. Build it only on top of the line's own fix, once that has been seen working (test 16).
- Only Velox's own window, never the whole screen. A file that's running goes on.

## 6. SuperX → Red Magic, Hotspot picked, a real file (user, 24 Dec 08:03-08:05, both logs + the phone's screen recording)
2 files, 2.10 GB, 42.1 s, **53.5 MB/s** (last night 67.7).

**Passed:**
- **The waiting line on the PC goes away by itself.** 08:03:47.4 "no longer waiting (it's on the hotspot)", the same second as the phone's join. In test 15 it went 3 s after the join by the safety net ("no sign of life for 10 s"). The base for section 5 is there.
- The message after 5.2 s, the Wi-Fi page opened, joined 17.6 s after the start. The phone was home by itself 3.4 s after the hotspot went.
- Seen in the self-check (07:17): the Red Magic's local hotspot opens on **5 GHz** now (asked for on Android 16); until 0.2.2 always 2.4.

**Found in the recording:**
- **The PC's hotspot refused the first try.** He taps Velox-SuperX_HS (it says "Saved", so no password is asked), and Android shows "Saved / Access point temporarily full" for 2 s. That text is Android's word for "the hotspot answered: I can't take another device". The second tap connects at once. Nothing of this is in any log.
  - It may be why Velox's own join has never worked with this pair: if the first answer is always no, one try isn't enough.
  - Suspect, not proven: Velox's own request, still open behind the message, knocks at the same moment as his tap.
  - Minimum: let go of Velox's own request the moment the yellow button is pressed. Bigger picture: log Android's reason for every failed join of its own (`addLocalOnlyConnectionFailureListener`, Android 14+), and after a refusal ask again once at once, before the message comes up at all.
- **He stayed on the Wi-Fi page for almost the whole file** (08:03:41 to 08:04:37): nothing told him he was done. That page searches for networks all the time.
  - Velox comes back to the front by itself once it's on the hotspot. Allowed with "display over other apps", which this phone has; without it, a notification "Connected. Back to Velox".
- The network is "Saved": say it in the message: "Saved already? Just tap it."

**The speed: this time the PC's disk held it back, not the Wi-Fi.** The SuperX waited for its disk 93 %, 73 %, 30 %, 59 % of the time; when that share was low (30 %), the speed was high (64 MB/s). The files to the Dell this morning: 8-13 %. **Answered by the user (08:10): the file was on a memory card.** So the card was the limit, not Velox and not the Wi-Fi. See section 7. If it was the inner disk, it's Velox's way of reading (many streams jumping around in one file) or Windows' virus scan, and worth fixing.
- The phone's shares don't add up (network 33 %, storage 0 %): check how they're counted.
- After picking Router the PC needed 9.8 s until everything was closed (the phone was home after 4 s): Windows took its time with the hotspot. Log the steps.
- The phone's log lines reached the PC 18 s after the join in test 15 (it kept trying the router's address). Move to the hotspot's address the moment the phone appears there.

## 7. The file was on a memory card, and the reviewer's questions (user, 24 Dec 08:10)
**MUST: a slow card must not count as a slow route.** Found while answering the reviewer ("did Auto use the latest speeds?"). In the code, not seen going wrong yet:
- `RouteSwitch.Record` (PC) and `PhoneSwitch.record` (phone, for two phones) average every finished file over 1 GB into the route's remembered speed, whatever held it back. The 53.5 MB/s of the card is now part of this pair's hotspot speed, which Auto compares with.
- `Mover.Arrived` compares the speed before and after a move: when the card is the limit both ways, it may go back to the router and remember "slower here" for a day.
- "Slower than 50 MB/s, run a speed test" offers a Wi-Fi test for a card's problem.
- **Minimum:** when the streams waited for the disk 25 % of the time or more (on either device), the file isn't recorded, isn't a reason to go back, and offers no speed test. The sender tells the receiver its share, as the receiver records too.
- **Bigger picture:** say it on the transfer card: "SuperX's memory card is the slow part here", so nobody looks for a Wi-Fi problem. Windows knows if a drive is removable; otherwise "SuperX's disk".
- The next test between the two writes the hotspot's speed new, so nothing has to be cleaned up by hand.

**Reviewer: "Why did Auto choose Router right after a good hotspot transfer?"** It didn't. 08:05:01.1 Auto was picked on the SuperX, and the hotspot stayed on. 08:05:06.5 "picked router", a line only a pick by hand writes. The question is fair, the log doesn't say who picked: write "picked by hand on SuperX" / "on Eyad RM11".

**Reviewer: port 47701 busy after the update.** The new Velox starts while the old one is still closing, and tries again only every 3 s: free at 07:22:46.6, 3.0 s later. During a take-over, try every 0.25 s, and don't write a warning in the first 5 s.

**Reviewer: one log line never arrived** (once on each side, both while the phone changed networks: 07:55:29, 07:56:50). A line written into a connection that's just dying counts as sent. Send the last 10 again after a reconnect; the numbers already sort out doubles. Lines between two PCs have no number yet (`PcPc.Say`): give them one.

## 8. Logs belong to the chat they're copied from (user, 24 Dec 08:13)
"Once I'm inside the chat between two devices, I should be able to copy the whole log of these two devices only." All devices together: a third entry in the same menu (08:17).

**Today:** "Both logs: everything" takes both devices' complete logs, so SuperX + Red Magic also brings the SuperX's tests with the Dell. Log lines don't say which device they're about (`Dbg.Log(tag, msg)`). With no chat open, the PC's menu entries do nothing at all (`_peer == null` → return).

**Inside a chat** (phone and PC, every entry: latest test, this test, everything, this device's log):
- Only lines about these two devices, from both sides, all days that are kept.
- Lines about the device itself stay in (Wi-Fi changes, its hotspot, Bluetooth, start, update): without them a problem can't be explained.
- Lines about any other device are left out. One line says so: "Left out: 214 lines with Dell AIO". If a file or a test with a third device ran at the same time, its start and end stay, because it explains a slow speed.
- A line Velox can't place stays in. Never drop one silently.

**All devices together: one more entry in the same menu, on Android and Windows (user, 08:17; final, replaces Settings and the click on the empty space).**
1. Both logs: latest test (these two devices)
2. Both logs: everything (these two devices)
3. **All logs: last 12 hours** (new; user, 08:22, for the battery overnight. agreed 08:24: it takes the place of "All logs: all devices", so the menu stays at four. Look at the length again once a version is stable and lives longer than a day): the last 12 hours of this device and of every device that's connected now, one part per device, those that don't answer named. Saved as a file too, with the same buttons as the others (Copy again, Show the file, Send it…).
   - Read from the log files, not from the lines in memory: after a restart only the last 1500 lines are loaded, a day of testing can be more.
   - Not cut at an update, as a night may cross one: "Velox started again" gets the version in it.
   - On top of each phone's part, the battery: one row per hour (screen on/off, charging, Velox's estimate, files, the phone's total) and the sum of the hours that weren't charging.
4. **All logs: last hour** (new, at the bottom; user, 08:19): the same as 3, but only the last 60 minutes, and only this version.
   - Counted back from the tap, on each device by its own clock (`log_req` says "60 minutes", not a time of day).
   - A test or a file that was already running at that moment is taken from its beginning, so nothing starts in the middle.
   - Updated within the hour → it starts at the update. Another device on another version: its version stands at the top of its part.
   - No own time to pick: that would be one more question every time, and 3 goes further back.
- **Removed from the menu (user, 08:19 "agree with your suggestion to remove all three"): 60 s endurance, Copy debug log, Export history**, on Android and Windows, with their code (`OnEndurance`, `runEndurance`, the endurance card, `OnExport`, `historyText`). The speed records Auto uses stay.
- Nothing new in Settings.
- PC with no chat open: 1 and 2 do nothing today, so only 3 and 4 show then.

**How:** every line gets the other device's ID when it's written: from the thing being done (`AsyncLocal` on the PC, the coroutine's context on the phone), so ~400 log calls don't have to be changed one by one. Saved in the log file too. `log_req` carries "with": the asking device's ID, and the answer is already filtered on the other side.
- Lines from before the update have no ID: device names and addresses in the text are used, the rest stays.
- A 0.2.3 device doesn't know "with" and sends everything: said in the text.
- **The top of the chat gets two buttons and ⋮ (user, 25 Dec 04:42-04:43): Auto · speed meter · ⋮.** The bin moves into ⋮, and the logs button he first asked for as well. Phone and PC.
  - ⋮ from top to bottom: "Logs" with a small notepad (a sheet with lines, like Windows' Notepad) and its four choices directly below, not in a second menu (two taps, as with a button of its own) · "Clear preferences", below it small "Your choices and speeds with Dell AIO" · "Forget this device" (section 10) · last, in red, the bin: "Clear chat", which asks as today.
  - **"Clear preferences" (user, 04:48: "it removes every choice that has been made between these two devices"), instead of a switch for "Always":** the picked route back to Auto, the "Always" answer, the speeds from tests and files, and marks like "failed lately", on both devices. It asks once. It keeps the chat, the acceptance of the device and the log files.
  - Agreed (user, 04:57): the bin empties the chat and keeps the speeds; the results stay in the speed panel. "Clear preferences" takes speeds and choices together, "because those choices were based on the speed that you tested before".
  - Three steps, each clear by its name: Clear chat = messages and cards only (today it also forgets the speeds; that moves here) · Clear preferences = choices and speeds · Forget this device = all of that, and it has to ask to connect again.
  - The speed test's panel keeps its log menu.
  - Black glass with an ember edge, like every menu (section 16).
  - Before the public release only the Logs part goes, into Settings (LATER.md).
- **"Both logs: new since last time" (user, 25 Dec 04:59: "every time I need to get you the logs, like you go through everything from the start. Isn't that too much?"). In place of "latest test" (agreed 05:14: "Do what you think is best"):** every copy marks where it ended, per pair and on both devices; the next one starts there (at the start of the test or file that was running). It has the latest test and the files after it. In the P30 Pro log about 300 of 1,246 lines were new. Lost a copy? "Everything" still has it all. Nothing is ever deleted for this.
- **"All logs: last hour" stays for certain (user, 05:14): "sometimes I copy something, then I forget to send it to you ... I would copy the last hour. That's for me the fail safe."** The new-since mark doesn't touch it.
- **One log menu, the same in ⋮ and in the speed test (user, 05:14): "Match them both."** Same four lines, same order, same words, from one place in the code: 1 Both logs: new since last time · 2 Both logs: everything · 3 All logs: last hour · 4 All logs: last 12 hours.

## 9. The battery in the logs (user, 24 Dec 08:20: "how am I going to send you the battery consumption?")
**Already there since 0.2.2:** one `[battery]` line for every full hour on the phone, and a daily total. All hours so far are 0.2.2 on the Red Magic, screen mostly on, during tests: Velox about 6.0 of 307 mAh, 8.1 of 294, 17.8 of 456, 2.4 of 357 = roughly 1 to 4 % of what the phone used. Not measured yet: a night of doing nothing on 0.2.3.

**Missing, for "All logs: last hour":**
- The hour that's running: only full hours are written, and a restart or an update throws the started one away. Write the hour so far whenever a log is copied, and when Velox closes.
- Velox's share is an estimate from fixed figures (checks, beacon, CPU awake). Files and the Wi-Fi locks aren't in it: count the minutes of both and write them next to it. Say "without files" as long as they aren't in the sum.
- A PC with a battery (SuperX): "battery 82 % → 74 %, unplugged 60 min" per hour. Windows gives the charge, not a share per app.
- While charging, the phone's own use isn't known: that stays, and the line says so.
- Android's own figure for Velox can't be read by an app: a screenshot of Velox's battery page stays the cross-check.

## 10. A new device asks first, once (user, 24 Dec 21:14)
"When another device, especially a new device, wants to connect via Bluetooth, it should give me a message whether to accept or not. Not in each file, that would be tiring. There could be a rule to remember devices."

**Today:** nobody is asked. Over Bluetooth any device can have the hotspot started and read its password; over the network any device running Velox can send files and messages, start tests, open links, clear the chat and read the whole log (`log_req`).

**The question, on phone and PC:** "**Sam's phone** wants to connect" [Accept] [Not now] [Block]. A high-priority notification with sound when Velox isn't on screen, as it needs an action.
- **When:** at the first thing the new device wants (a file, a message, a link, a test). Never just because it's nearby: in a café that would be a pop-up for every Velox around.
- **However it comes:** Bluetooth, the same router, or a hotspot. One question for everything after it.
- **Accept** = remembered, both directions, on every route, also after a restart or an update. No question again, not per file.
- **Not now** = this time no; it may ask again later, at most once in 10 minutes. **Block** = never asked again, and Velox doesn't answer it.
- **No answer:** nothing is refused, the file waits. The sender's card says "Waiting for Eyad RM11 to accept".
- **The one who starts it isn't asked on his own device:** sending to a device is accepting it. Scanning a QR code counts as Accept on both sides, as the code was shown on purpose.
- **Devices you already know** (a chat with files, messages or tests in it) are accepted at the update. No row of questions on day one.
- **After a long break it's asked again (user's idea, 24 Dec 22:26; agreed 22:29: after 30 days).** "Sam's phone is back after 34 days. Still okay?" [Yes] [Not now] [Forget]. No code to compare, as the key is still known. Every connection starts the clock again, so devices in daily use never see it; the one who starts the transfer isn't asked. Helps with a lost, sold or lent device and with guests, not against copies (that's the key's job).
  - 30 days instead of the 5 first thought of, so a holiday or a PC nobody sits at doesn't bring up questions.
- **Take it back:** the device's ⋮ menu gets "Forget this device" (and "Unblock"). Nothing new in Settings.

**One gate for everything (user, 21:16):** changing the route is behind it too, like files, messages, tests and logs. Once accepted, the device may do all of it without another question. The questions that are about you and not about trust stay, such as "this takes the PC offline".

**Until it's accepted, only name, icon and "nearby" are exchanged.** No hotspot is started, no password given out, no file, message, test, link, log or chat deletion.

**How safe:** the ID a device is remembered by is sent openly over Bluetooth and the network, so a name or an ID alone can be copied.
- **Minimum:** remember the ID. Stops strangers and accidents, not somebody who copies an ID on purpose.
- **In this build too:** each Velox makes its own key once (ECDSA P-256: Android Keystore, .NET). The public key is remembered at Accept, and at every new connection the device signs a random number. A copied ID without the key is a new device: "This looks like Sam's phone, but it isn't the one you accepted".
- **The Bluetooth handshake is locked in this build too (user, 21:17: "a key ... only the other device could take it").** Only these few bytes, not the files:
  - Both sides make a throwaway key for each connection (ECDH P-256), sign it with their own key, and lock the network name and password with the result (HKDF, AES-GCM). Somebody listening sees only noise.
  - The very first meeting: neither knows the other's key yet, so somebody could stand in between. The question shows the same 6-digit code on both screens ("Same code on both? Accept"). The keys are committed to before they're shown, so the code can't be fitted. A QR code carries the key itself: no code needed.
  - Not Bluetooth's own pairing: a system window and an entry in the Bluetooth list for every device, different on every phone and Windows, and Velox's "no pairing" would be gone.
  - A 0.2.3 device can't do it: no password over Bluetooth for it any more, it gets "Update Velox on ...". It still works over the router, with the question.
  - To check on hardware: the answer gets longer (keys and signatures, ~250 bytes), so it needs several Bluetooth packets.
- **Later, with the encryption of the files:** the same keys carry it, so no device has to be accepted twice.

**The Wi-Fi Direct password (found 24 Dec 21:24, answering "how can anyone enter?"):** 12 random characters, made once per phone and kept for good (`myCreds`). Until now it went to anyone who asked over Bluetooth, so it counts as known.
- Made new once at the update to v0.2.4, and again after "Forget this device" or "Block" (with a new group name, so no other device tries an old saved password). Otherwise it stays: no random name each time.
- Made with `SecureRandom` instead of Kotlin's ordinary `Random`.
- The PC hotspot's password is Windows' own, Velox doesn't change it: after "Forget" or "Block" one line says that device may still have it, and where to change it.

**Together with it:** the Windows firewall rule without public networks isn't possible as it is (Windows calls many home networks and its own hotspot "public"); with this question the open port no longer hands anything out.
**To check on hardware:** the first link over Bluetooth waits for a person now, so `{"wait":true}` must hold longer than today, on both sides.
A device with 0.2.3 has no key: it's asked about and remembered by its ID until it updates, then its key is added.

**Also over the router:** the Wi-Fi Direct and hotspot passwords go between the devices as plain text there too (`p2p_ready`, `p2p_join`, `lohs_join`, `lohs_ready`, `hotspot_join`, `pchs_join`, `route_join`). The same lock on them, whichever way they travel.

**Only this for security in v0.2.4 (user, 24 Dec 21:42):** the gate, the keys and the locked passwords. The rule for public Wi-Fi (questions about the network, a warning at "Router", a waiting file) was planned for an hour and dropped: the encryption of the files makes it unnecessary. Chat messages are locked together with the files.
- For that later decision, one log line per device: "AES-GCM: … MB/s on one core".

## 11. Three bugs on the Dell (user, 24 Dec 22:40, the Dell's log; the phone's part is missing: "isn't connected")

**A. No way back in after Exit in the tray: shortcuts (MUST).** Velox is one portable .exe and leaves no trace to start it from. He had to look for it in `%LocalAppData%\Velox`.
- At the first start: a shortcut on the desktop and one in the Start menu, both to the fixed copy `%LocalAppData%\Velox\Velox.exe`. So they stay right after every update, whatever the download was called and even if it's deleted.
- The fixed copy is made for everybody now, not only with "Start with Windows" on (`AutoStart.Copy`), and every newer Velox replaces it.
- Made once. A shortcut the user deletes isn't made again. Still no installer. "Remove Velox" (LATER) takes both away.
- Existing users get them at the update to 0.2.4. The right-click entry points to the fixed copy too.
- To check: a copied download keeps Windows' "from the internet" mark, so SmartScreen might ask once more at the shortcut.

**First full hour of 0.2.3 on the Red Magic (08:17):** Velox about 12.5 of 394 mAh (3 %), with the tests in it. No quiet night: it was closed with Quit at 09:06.

**B. The PC's Bluetooth signal starts over every 20 s, for ever (my bug from 0.2.3).** 22:34:24 to 22:38:07, 12 times: "Started" · "on again" · "still waiting after 15 s: ... makes room" · "starting it again" · "Stopped" · "Waiting (ResourceInUse)".
- After 15 s Velox's own service makes room, and Windows starts the signal at once, inside that very call. But `Advertise()` goes on below as if nothing had happened: it throws away the signal that has just started and makes a new one. And "Started" switches the service back on, which takes the slot again.
- So the signal was on for a moment every 20 s. That's the "Bluetooth: busy, trying again" he saw.
- **Minimum:** after making room, return and look at the status in the next round; restart only what's really still waiting after a minute.
- **Bigger:** this card had room for both this morning (07:20) and not tonight. When they don't fit together, take turns instead of fighting: the signal by default, the service for 10 s of every 30 (a phone needs it to connect), and the phone keeps trying for at least 30 s. Log which of the two is on.

**C. A 41 KB file took Wi-Fi Direct, and the log says Router.** Two things:
- **Why Wi-Fi Direct:** it was the only way. The Dell got no answer from the phone's router address from 22:34:10 on, 8 times, also after "Router" was picked by hand (22:37:45 "isn't on the router 20 s after the pick"). A file to a device seen only over Bluetooth opens a fast link by itself after 5 s (`Beacon.ConnectSmart`), whatever its size. That took the Dell, without a cable, off its Wi-Fi for 41 KB.
- **Answered by the phone's log (22:44): it was on the router the whole time.** 192.168.1.213, channel 36, since 22:32:50: exactly the address the Dell called. Both had internet, and still nothing got from one to the other.
  - Not the phone asleep: two of the calls (22:36:22, 22:36:53) failed with Velox on screen and the Wi-Fi lock on. Not Velox on the phone: the same port answered at once over Wi-Fi Direct (22:37:16). Not Windows' firewall: calls going out aren't blocked.
  - **Found in the code afterwards (22:46, the user: "the same router, nothing has changed"):** the PC knows a router address only from the phone's own broadcast (`OnDiscovered`), nothing is kept from before. The Dell started at 22:34:03 and its first call failed at 22:34:10.8, so it *heard* the phone within 2 s. Broadcasts from the phone get through; a connection to it doesn't. (The log names a failed call at most every 30 s, so there were more than 8.)
  - The versions aren't it either: 0.2.3 on both was connected over this router in the morning (07:23, 07:55).
  - **Now most likely the router (user, 22:52):** it does this from time to time, and then the shared printer can't be seen on the network either, without any Velox. **Proven after the restart (both logs, 23:05):** from 22:34 to 22:50 every call to the phone failed, also after Velox was restarted on both (22:47, 22:48) and the Dell's network had come and gone twice (22:43, 22:46). The router was off at 22:50:26; the Dell was back on it at 22:57:41 and connected to the phone at 22:57:43, by itself, with nothing else changed. So it happens in real homes: the message below and the way round it are worth building.
  - **Before that it wasn't proven.** Possible: the router passes broadcasts but not direct traffic; one Wi-Fi link is stuck since the Dell's restart; the phone doesn't get the Dell's broadcasts, so not its "who has 192.168.1.213?" (ARP) either. Test: http://192.168.1.213:47701 in the Dell's browser goes the same way without Velox. Then Wi-Fi off and on at the Dell, then at the phone, and the router last.
  - **To be able to tell next time:** the phone logs failed calls too (today: silent, `Core.dial` swallows the error), and both log the first time a device is heard on a network, and if nothing is heard back.
  - **Way round it:** heard, but no connection after two tries → ask over Bluetooth that the other side calls instead; each direction needs only one to work. The phone's calls to a router address are tied to its Wi-Fi network (today the default network, which can be mobile data).
- **To do:** tell this case apart and say it. Both devices know their router (name, gateway's address) and exchange it over Bluetooth: same router, but no answer = "Outlet-plus_5G isn't passing anything between Eyad RM11 and Dell AIO. Restart the router, or look for 'AP isolation' in it". Different router: "Eyad RM11 is on another Wi-Fi".
  - The PC said "It needs to be on Outlet-plus_5G: check its Wi-Fi", and it was. Never blame the phone's Wi-Fi without having asked it.
  - After that, don't call the router address every 30 s; try again when a network changes, and every 5 minutes.
  - The phone's log should name its Wi-Fi and gateway at the top, as the PC's does with its adapters.
- **First real-world rescue, keep it exactly so (user: "one of the best features of Velox"):** the router stuck, the phone heard only over Bluetooth, and the file was there 17 s after it was sent (22:36:59 → 22:37:16), without a question. Every change to this part is tested against this case: router blocked, Bluetooth on, small and big file. The price was the Dell's internet (13 and 24 s, until Router was picked by hand; else it would have been 5 minutes).
- **"The file comes first" passed on real hardware too (user, 23:33; checked in both logs):** the first file (22:37:16) went out before any pick. Then Router was picked by hand (22:37:25) and didn't answer (22:37:45). The second file (43 KB, 22:38:27) still arrived at 22:38:51, over Wi-Fi Direct, with "Router (chosen)" in the menu and no question. User: "I made it tougher for him and it never backed down. That's the philosophy we're talking about." Test case for every build: Router picked by hand, router blocked, send a file.
  - Missing: nothing said that the pick was set aside. One quiet line on the file's card: "Router didn't answer, so it went over Wi-Fi Direct".
- For the README, with the build: "Router stuck? Velox still delivers."
- For comparison (user, 24 Dec 23:14-23:21, same Dell and Red Magic): Samsung's Quick Share refuses to run on a PC that isn't Samsung's. Google's Quick Share opened, but didn't find the phone, with the Dell on the freshly restarted router, "Everyone" on the PC and "visible to everyone" on the phone. Velox had connected the two over that router at 22:57:43. One PC, one try, cause unknown: no "better than Quick Share" in the README.
- Why Wi-Fi Direct was opened goes on the card. Close a link opened for a small file (under 200 MB) right after it, not after 5 minutes: it took the Dell off its Wi-Fi for 41 KB, twice (22:37, 22:38).
- **Wrong name:** "Sent ... · Router" on the Dell was "Received ... · Wi-Fi Direct" on the phone, so the Dell's name is wrong. `Peer.Route` says "router" as long as the new link isn't registered. Take the name from the address the data really went to (`Proto.RouteOf`), at the end of the transfer too.

## 12. New pairs with the Dell as the fixed partner (planned by the user, 24 Dec 23:34; results go here)
| # | Pair | What only this pair shows |
|---|---|---|
| 16 | Dell ↔ Huawei P30 Pro | the oldest phone so far (Android 10): no "Save this network?" page (Android 11+), so another way of joining; Huawei closes background apps |
| 17 | Dell ↔ Galaxy Tab S9 Ultra | the tablet is known good with the SuperX (51-88 MB/s), so what is slower here is the Dell |
| 18 | Dell ↔ OnePlus CPH2749 (the user says "the Oppo") | the phone that is slow in every app, and didn't join Wi-Fi Direct by itself |
| 19 | Dell ↔ Samsung A15 (added 25 Dec 00:20) | the cheapest phone: drops its own Wi-Fi while it hosts; the hotspot between it and the Red Magic failed on 0.1.9 and wasn't tried since |
| 20 | All of them at once (added 25 Dec 00:20), last, after the pairs | (a) every device once in the list, right name, nothing listed twice; (b) two phones send to the Dell at the same moment: the second must say "Waiting: Dell AIO is receiving another transfer" and go on by itself; (c) while the Dell is off the router on Wi-Fi Direct with one phone, another phone sends it a file: it must arrive in the end, without cutting the first |

- For each pair: All routes, then one real file of 1-2 GB each way on Auto, then "Both logs: everything". Files on the inside storage, not on a memory card.
- The Dell has no cable at the moment: its internet goes while Wi-Fi Direct or a hotspot runs. Its Wi-Fi does more than the 40 MB/s written here before: 66 MB/s in a test and 58 MB/s with a real file over Wi-Fi Direct (section 17).
- **Found in the code while preparing (not seen on a device yet):** up to Android 11, a Bluetooth scan finds nothing while the phone's **Location switch** is off, even with the permission given, and Android reports no error. Velox never checks the switch, so such a phone would just look empty. To do: on Android 8-11, if Location is off, one line on the home screen, "Turn on Location so Bluetooth can find devices", which opens that page; and the state in the log.

## 13. The OnePlus is fast without the router (user, 25 Dec 00:22, no log yet)
- **Seen:** the OnePlus CPH2749, slow in every app so far (about 40 MB/s in Velox counted as a win), sent at **over 90 MB/s** over Wi-Fi Direct on channel 36, after the user had taken it off the Wi-Fi. It was found over Bluetooth only, and Velox set up the rest.
- **Why, two candidates:** (a) router and link on different channels, so its one radio hops (known: PC hotspot 22.8 MB/s hopping, 58-121 without; Wi-Fi Direct 55/48 on 149, 72/72 on 36); (b) the same channel, but the phone shares its time badly between router and link. The log's channel lines tell which: (a) if the two channels differ, (b) if both say 36.
- **Test 21:** same pair, same file, Wi-Fi Direct: once with the OnePlus on the router, once off it (Wi-Fi stays on, only the network is disconnected). Both logs after each.
- **What exists:** "Leave your router for this transfer?" (`MidSwitch`, v0.2.2): only for a phone on a PC's hotspot, different channels, 1 GB or more left, under 40 MB/s. Wi-Fi Direct never gets it, and case (b) never does.
- **Idea, after the test:** measure it per device. The record keeps "with router" and "without router" apart; if leaving is worth it (1.5× or more) and 1 GB or more is left, offer it once: "OnePlus is about 2× faster off the router. Leave it for this transfer?" [Yes, faster] [Keep the router]. No rule for a brand: any device that shows it gets it.
- **Limit:** since Android 10 an app can't disconnect a phone from its router. The joining phone can move its whole Wi-Fi onto the group (`joinFully`, as with the PC hotspot); on the hosting phone the user has to do it, so there Velox opens the Wi-Fi page. So the slow-with-router phone should be the one that joins.
- **Update (25 Dec 02:16, photo and log):** the fast run was the Red Magic → OnePlus, 1.69 GB at 89.4 MB/s in 20.3 s; the OnePlus still ran 0.1.25, so no log says whether it was off the router. With both on 0.2.3 and **both on the router** (channel 36 all round), test 20 gave 83.2 / 101 MB/s, one round 115 / 126. So the OnePlus doesn't need to leave the router when router and link share a channel. Case (b) looks unlikely; test 21 with a real file still decides.

## 14. Red Magic ↔ OnePlus 15 (CPH2749, Android 17), tests 18-20 (user, 25 Dec 01:20-01:25, both logs; also read in another chat)
| Route | Red Magic → OnePlus | OnePlus → Red Magic |
|---|---|---|
| Router (direct link) | 77.1 | 76.7 |
| Wi-Fi Direct, OnePlus hosts | 83.2 | 101 |
| Wi-Fi Direct, Red Magic hosts | 57.9 | 79.3 |
| Hotspot | not measured | not measured |

- **Passed:** first time on Android 17; the self-check; the update sent phone to phone; TDLS; Wi-Fi Direct both ways in 0.3 and 0.6 s (test 20).
- **MUST: the Red Magic can't join the OnePlus's group as ordinary Wi-Fi.** Velox's own join failed in 3.5 s, and by hand it fails right after the password (user: "couldn't connect at all"). The password is right: Wi-Fi Direct's own connect used the same one. The OnePlus's group offers WPA2 and WPA3 together (`RSN-SAE+PASN`, `RSNO`); the S9's and the realme's only WPA2, and those were joined. Very likely the reason, not proven.
  - Checked in Android's documentation (25 Dec 02:52): `PCC_MODE_CONNECTION_TYPE_LEGACY_ONLY` = the host offers WPA2 only; `LEGACY_OR_R2` = "WPA3-Personal Compatibility Mode", WPA2 and WPA3 at once (what the OnePlus's group shows); `R2_ONLY` = WPA3 only. The first and last can be asked for since Android 16 (API 36).
  - It isn't every mix: the SuperX's hotspot offers WPA2 and WPA3 too (`RSN-PSK+SAE`) and the Red Magic joins it each time. It's the new kind (`RSNO`).
  - **Keep up, not only step back (user: "Can't we keep up?"): the newest security both sides have.** Each phone says in its card what it can do (`isWiFiDirectR2Supported`, `isPccModeSupported`). Both can and join with Wi-Fi Direct's own connect → the new one stays on. One can't, a PC joins, or the join as ordinary Wi-Fi is needed → the host opens the group with WPA2 (`LEGACY_ONLY`). A join that fails on security → the host reopens the group with WPA2 once, by itself, before anyone sees a password. Log the security of every group (`WifiP2pGroup.getSecurityType`).
  - WPA2 here is still encrypted (AES), with a random password.
  - **Tested (25 Dec 03:00): the Dell got into the OnePlus's group at the first try, with WPA2, both times it tried (3.3 s for the address, then 2.2 s).** So the OnePlus's group lets WPA2 devices in, and it's the Red Magic that can't. The fix stays the same: the host opens a WPA2-only group for it.
  - Bigger: a join by hand that fails twice isn't asked for again; the other phone hosts.
- **MUST: "Skip" ends the whole route.** It should go on to the other host: the OnePlus joined the Red Magic's group in 0.6 s, but the hotspot test never got there. The log also says "skipped by you" when it was skipped on the other phone.
- **MUST, proven: the line "Waiting for Eyad RM11 to join…" came and went 5 times (01:22:02-01:22:31).** The "it's over" message of a wait is repeated 6 times (after 0, 1.5, 4.5, 9.5, 17.5, 27.5 s), and the next wait had the same network name, so `Routes.onRemoteJoin` ended the new one: `|| remoteJoin.value?.second == ssid`. With a wait number (`wid`), only the number counts.
- **Wi-Fi Direct's connect: "never in the group after 14 s", then 0.3 s.** The same with the realme (section 15): 14 s for nothing, then 1.2 s. Both failures: straight after the router test, with a Wi-Fi list 110-166 s old. Both quick ones: right after a fresh list. (25 Dec 05:17: the P30 Pro joined the A15's group at the first try in 3.5 s, straight after a router test too. So it looks like the Red Magic, not the order of the test.) To try: a scan first (about 6 s), then connect; if not in the group after 6 s, once more. Not proven.
- The comparison of hosts isn't fair: the OnePlus hosted first and lost speed every round (both ways averaged: 120, 101, 83, 63), the Red Magic then held 66-69. Take turns between rounds; log heat and link speed per round.
- "A Wi-Fi network came up" must say which one: name, address, channel.

## 15. Red Magic ↔ realme Pad mini, new device, test 21 and two folders (user, 25 Dec 01:39-01:45, the Red Magic's log only)
On H155-383's network, channel 36. The realme has Wi-Fi 5 with a 36.5 MB/s link to the router, 54 MB/s direct.

| Route | Red Magic → realme | realme → Red Magic |
|---|---|---|
| Router | 14.3 | 16.9 |
| Wi-Fi Direct, realme hosts (joined as Wi-Fi) | 33.1 | 36.2 |
| Hotspot, Red Magic hosts | 31.0 | 38.4 |

- **Passed:** All routes in 2 min 34 s without a tap on Skip; the join as Wi-Fi worked by itself; the first folder (3 files, 1.00 GB) arrived though the router link broke at 242 MB: it went on by itself over Wi-Fi Direct at 32.7 MB/s.
- **MUST, the worst one: the second folder (01:44:00) never got going; 3 tries, still at 0 B when the log ends (01:45:21).** Three faults in a row:
  1. **Proven: it dialled over mobile data.** 01:43:39 "Found an open Wi-Fi Direct link… using it" (`Core.onDiscovered`) sets `routeFactory = null`. The link was joined as ordinary Wi-Fi without internet, so Android sent everything unbound over mobile data: "failed to connect to /192.168.49.1 from /10.132.41.10". Fix: keep the binding of the network that holds our 192.168.49.x address; and `Proto.connect` never dials 192.168.49.x / 192.168.137.x without one.
  2. **Proven: then it talked to itself.** 01:44:56 the Red Magic opened its own group while still on the realme's, so both had the address 192.168.49.1; 01:45:01 it got a card from "Eyad RM11". Fix: a hello with our own ID is closed at once; never host while joined to a group as Wi-Fi (`joinP2pNow` checks this the other way round only); never dial an address that is our own.
  3. **No way back.** The phone had left the router for the group and stayed there. After two failed tries on a link: leave it, back to the router, go on there. The golden rule has to hold here.
- **MUST, proven: picking a route while Velox sets one up runs both at once.** 01:42:57 Velox started Wi-Fi Direct next to the file, 01:42:58 Hotspot was picked: two groups, the file fell from 13.6 to 4 and then 0 MB/s for about 15 s, the connect got no address, and at 01:43:38 a third setup (local hotspot) began while the file already ran at 28 MB/s. A pick ends Velox's own setup first (one setup per phone at a time).
- **MUST, proven: "Eyad RM11 hosts" in test 21 was the realme again** (owner 192.168.49.1, us .129). After the first round the phones had no connection, and `activate(only = "us")` went to `activateOverBt`, which always lets the other one host. So 32.8 / 35.5 belongs to the realme. Wait for the router first, or pass the wanted host over Bluetooth, and name the host by the address.
- "Fastest route: Hotspot", by 38.4 against 36.2 MB/s in one direction; on average they're equal (34.7 / 34.7). Under 15 % apart, Wi-Fi Direct wins: it needs no join by hand.
- The realme's half is missing ("isn't connected").

## 16. Small things in the chat (user, 25 Dec, from another chat)
- ⋮ on text messages goes to the top right, sent and received, phone and PC (0.2.3 promised it).
- "Show more (11 lines)" can open nothing: 11 is the total, and the last line was empty. Ignore empty lines at the end, show what's hidden ("Show 14 more lines"), and fold only when at least 5 lines would be hidden. Phone and PC.
- **"Approve hotspot (once)" leaves the route menu** (user, 04:39, photo: "supposed to be auto, then router, hotspot, Wi-Fi direct, and now we're getting a 5th. How is that different from the normal hotspot?"). It isn't a route: it joins the hotspot once, so that Android asks early and not in the middle of a file. The Hotspot route does the same by now (Android's question, then the join message that waits). Four choices, no divider.
- Same menu: its box is grey, everything else is black glass with ember edges. All pop-up menus on the phone get the black glass. "Picks the fastest route from your tests" → "Finds the fastest way for each file" (it works without a test too, section 20).
- **The PC's tip "turn on OnePlus 15's own hotspot (on 5 GHz, sharing its Wi-Fi) and connect this PC to it once" goes too** (Claude, found while looking): it reads like another route, it's work by hand, not every phone can share its Wi-Fi, and Auto now takes the PC's own hotspot when the internet has to stay. A link made that way by hand is still found and used.
- **MUST: an .apk opened from the chat goes on by itself after installing was allowed (user, 05:16: "when Android blocks it and I unblock the thing, I have to click it again on open again. Is that what we meant for it to happen?").** No. It was agreed for updates in 0.2.3 and works there: `Logs.onResumed` opens the installer when Velox is back on screen. "Open" on a card takes another way (`Platform.open`: "Allow Velox to install apps, then tap Open again"), and that was missed.
  - Fix: one way for every .apk: remember the file, open the setting, and back in Velox with it allowed → the installer opens once, by itself. Not allowed → nothing opens. Forgotten after 5 minutes.
  - The remembered file is written down, not only kept in memory: some phones may restart the app when this permission changes.
  - An old Velox on the other phone (the OnePlus had 0.1.25) keeps its old way until it's updated once.

## 17. OnePlus 15 ↔ Dell, no cable, tests 5 and 6 and a real folder (user, 25 Dec 03:00-03:03, both logs)
| Route | OnePlus → Dell | Dell → OnePlus |
|---|---|---|
| Router | 22.9 | 23.6 |
| Wi-Fi Direct, OnePlus hosts | 65.0 | 66.3 |
| Hotspot, Dell hosts (test 6) | 35.5 | 41.2 |

- **Real folder over Wi-Fi Direct: 4 files, 2.99 GB in 55.3 s, 58.1 MB/s** (47-69 on the way). Nothing broke, both logs name the route rightly.
- Passed: the Dell's hotspot came up on 5 GHz (before: 2.4 GHz or 157), and in test 6 the OnePlus joined it by Velox's own request in 7.7 s. No direct link (TDLS) with the Dell's card, as with the SuperX's.
- **MUST: the hotspot in test 5 failed with "Binding socket to network 250 failed: EPERM".** The phone was on the hotspot (03:01:24.7), then Android swapped that network for another one to the same hotspot (went away 25.97, up again 26.80). Velox went on using the first one, 4 tries, then "didn't work (failed)". Fix: when binding fails, look for the network that holds our 192.168.137.x address now and go on with that one, for up to 10 s. Also for running files.
- "Hotspot: didn't work (failed)" on the Dell should give the phone's reason.
- The phone's log says "Wi-Fi Direct unknown (the link's channel isn't known)" though it hosts the group; the Dell knows it (36). And the Dell's hotspot is seen on 5805 MHz (channel 161), but the log says 149.
- OnePlus battery, first hour: Velox about 4.3 of 530 mAh.

## 18. Long messages: one tap opens, one tap closes (user, 25 Dec 03:05: "That was catastrophic")
He opened a very long log in the chat by mistake and had to scroll all the way to close it.
- A long message opens with one tap anywhere on it and closes with one tap anywhere on it, phone and PC. Today only the words "Show more" / "Show less" do that, and "Show less" is at the very end.
- When it closes, the chat stays at that message (its top in view), not somewhere far below.
- Long-press (phone) and dragging (PC) still select words. The menu of a long message is on ⋮ only; a short one keeps the tap for the menu.
- "Show more" / "Show less" stay as a hint.

## 19. Huawei P30 Pro (VOG-L29, Android 10) ↔ Dell, no cable, test 7 and three real sends (user, 25 Dec 03:10-03:18, both logs)
| Route | P30 Pro → Dell | Dell → P30 Pro |
|---|---|---|
| Router | 13.5 | 19.7 |
| Wi-Fi Direct, P30 Pro hosts | 66.9 | 64.2 |
| Hotspot, Dell hosts | 50.9 | 29.1 |

- **Real files:** P30 → Dell 1.56 GB (the first 382 MB over the router, the rest at 66.3 MB/s) and Dell → P30 2.23 GB at 61.5 MB/s over Wi-Fi Direct; P30 → Dell 1.67 GB at 52.5 MB/s over the hotspot. No file broke. User: "more impressive than I thought".
- Passed: the self-check on Android 10; hosting on the router's channel; the hotspot joined by Velox's own request in 7.7 and 8.3 s (no "Save this network?" page there). The message "join by hand" came at 5.2 s, just before it worked by itself: on Android 10 wait about 10 s first.
- **MUST, proven: the Dell stayed without any network after Hotspot was picked while Wi-Fi Direct was open (03:15:30-03:16:13; the user put it back by hand).** `RouteSwitch.SetUp` closes the old link with `rejoinHome: false` ("a new one follows"), finds the phone gone, says "VOG-L29 isn't connected" after 0.15 s and stops there. It didn't wait, because the router address had last been seen over 10 s ago (`HasRouter`), as always after a minute on Wi-Fi Direct. Router picked at 03:15:46 didn't help: with no link open, `picked("router")` only says "Route: Router (chosen)".
  - Fix: for the hotspot the PC goes home first (it needs the router's internet to share anyway) and waits up to 15 s for the phone. Every setup that fails ends with a check: no link and no Wi-Fi → back to the home network. Picking Router always checks that the PC is on it.
  - Net under it: if Velox took the PC off its Wi-Fi and no link is open for 10 s, it goes home by itself, whatever went wrong.
- **MUST, the user: "I thought that contradicts the whole auto rule."** 1.56 GB on Auto, Wi-Fi Direct measured at 66.9 a minute before, and it went over the router at 12 MB/s for 34 s.
  - Why: the Dell has no cable, so Wi-Fi Direct costs it its internet, and for that Velox asks (agreed for v0.2.3). The rule worked; the question came far too late.
  - **Proven, my mistake: 23 s instead of about 6.** `Mover.auto` knows after about 6 s that it's a question. `MidSwitch.watch` sees "busy" at 8 s and then sleeps another 15 s.
  - Fix at least: with a record, ask at the very start, while the file already runs over the router.
  - Proposed, to be decided by the user: ask once per PC and remember it. "Wi-Fi Direct is about 5× faster. Dell AIO has no internet for about 30 seconds." [Always] [Only this file] [Stay on the router] (decided in section 20). "Always" is then Auto's rule for that PC; changed in ⋮.
- The channel lines: "this phone: router channel 161 · Hotspot unknown" while the phone is on the hotspot: 161 is the hotspot's.

## 20. The rules of Auto, revised (user, 25 Dec 03:21-03:26)
**The whole of Auto in four steps (after the user, 04:06: "too many scenarios and too many assumptions ... This is supposed to be just a file sharing system"). The code is built as these four steps, one after the other; everything below only fills in numbers. A case that doesn't fit changes a step, it doesn't become a fifth one.**
1. **Start now**, on the link that's open with this device, else on the router.
2. **Know the fastest route? Take it, right away.** Don't know it? Give this one 5 seconds and look: would another route get the file there sooner?
3. **It costs nobody anything → do it. It costs somebody the internet → ask.**
4. **Anything goes wrong → back to the router**, and the file goes on.

**The elephant in the room (user, 04:08: "why are we determining the fastest route if we're not going to take it anyway in the auto route?").** He's right: waiting 5 s for what a test has already shown is wasted. So:
- **With a history** (a test, or a real file of 200 MB or more, between these two on this network) **it's a sum before the first byte (user, 04:09): size and speeds are known, so the time on every route is.** P30 Pro → Dell, 13.5 / 66.9 MB/s, 5 s to set up: 100 MB 7 / 6 s (stays), 500 MB 37 / 12 s, 2 GB 148 / 35 s, 10 GB 12 min 21 s / 2 min 34 s. The offer, if one is needed, comes at once too.
  - **Clearly faster → the fast route is made first and the whole file goes over it, no detour over the router.** Fewer moves in the middle of a file, where several of tonight's bugs were.
  - **Not ready after 5 s → the router starts carrying the file meanwhile** (the file comes first: the OnePlus once needed 14 s for nothing). This changes "the file always starts at once over the router" for this one case.
- **Without a history:** the 5 seconds, then the table.
- What the file really reaches is written down each time, so a history that's no longer true corrects itself with the next file.

**The channel (user, 04:12: "Oh my god, here we are, the channel again"): a history counts only in the place it was made.** Every result keeps the network's name, the router's channel and the link's channel. Same network and same channel → known. Anything else → not wrong, just **not known yet**, so step 2 without a history. (Seen: Red Magic and S9 71.6 MB/s with both on 36, 55 / 48 with the link on 149.) Router results go stale after an hour, Wi-Fi Direct and hotspot after 7 days, as today.

**A test before a really big file (user, 04:12, his number: from 5 GB):** "These two haven't been tested here yet. Test first (about 1.5 minutes)?" [Test first] [Just send]; only without a history.
- Claude's doubt, open: All routes took 88-154 s tonight; 5 GB over Wi-Fi Direct at 67 MB/s takes 75 s. What the test can find on top is that the hotspot is faster (100 against 67): saves 25 s at 5 GB, 49 s at 10, 98 s at 20. Suggested: from 20 GB; with the shorter test of section 21 (about 1 min) from 15 GB. Below that the file is the test.
- **A test Velox starts by itself before a file stays cancelled** (as in 0.2.3; asked by the user 04:27, Claude's advice): it holds the file up, against the golden rule, and the first file measures the same thing for free.

**Which route, Wi-Fi Direct or hotspot? (user, 04:30)**
| Who | Without a history | With a history, equal (within 15 %) | With a history, one faster |
|---|---|---|---|
| two phones | Wi-Fi Direct (both keep the internet, no tap) | Wi-Fi Direct | the faster one |
| phone and PC on a cable | Wi-Fi Direct (both keep it) | Wi-Fi Direct | the faster one |
| phone and PC without a cable | Wi-Fi Direct, as an offer | **the PC's hotspot: nobody loses the internet**, no question | the faster one; Wi-Fi Direct as an offer |
| two PCs | hotspot (the only one) | hotspot | hotspot |
- **"Equal" is a range (user, 04:33): less than 15 % apart**, in the direction the file goes. 66 against 57 is equal, 66 against 51 isn't. Which direction (user, 04:34): Auto compares only the way this file goes; the result card compares each way by itself and may name two winners ("A → B: Wi-Fi Direct · B → A: Hotspot"). Never an average of both. One number for everything: this table, the second round of a test, the winner on the result card. Why 15: the same route measured twice differs by 9 % in the middle (section 21).
- Why Wi-Fi Direct first with a PC without a cable: its one radio has to serve the router and its own hotspot at once. Dell: 65-67 against 29-51 MB/s. The SuperX goes either way (24 Dec: 97 / 106 hotspot against 75 / 57, three hours later 73 / 92 against 117 / 87), and that's what a test is for.

**Two devices that never met (user, 04:30: "torn apart" between losing 2-3 minutes on a test and knowing more).** Agreed 04:30: test offered from 15 GB. Proposed for the rest: the file goes first by the four steps, and **when it's done, one quiet line on its card, once per pair: "Find the fastest route between these two? (about 1 minute) [Test]"**. The file never waits, and the knowledge still comes. What a test adds to the first file: the other route.

**AGREED as a first version (user, 03:52: "that sounds like an initially good plan"; "let's try for 30 seconds and see how it works out").** In short:

| Router, after 5 s | Nobody loses the internet | Somebody would lose it |
|---|---|---|
| under 30 MB/s | Wi-Fi Direct by itself, if it saves 5 s | offer, if the file needs 30 s or more on the router |
| 30 to 50 | the fastest by history or guess, by itself, if it saves 5 s | offer, same 30 s |
| 50 or more | by itself, if it saves 2 min | offer, if it saves 5 min |

- All the numbers (5 s, 30 s, 2 min, 5 min, 30 and 50 MB/s) stand in one place in the code, the same on phone and PC.
- **To judge it afterwards, one log line per file:** "Auto: router 13.5 MB/s after 5 s · Wi-Fi Direct expected 66 (history) · saves 1 min 27 s · moved by itself", and at the end what it really saved.

Today (0.2.3): under 200 MB the router; the router at 40 MB/s or more is "fast enough"; under 30 s left nothing moves; another route has to be 1.25× faster; a PC that would lose its internet means a question, which came after 23 s.

**Decided by the user (03:26):**
1. The file starts at once over the router. **The router gets 5 seconds** to warm up and show what it can do.
2. **Under 50 MB/s after those 5 seconds → on to the next route.** (Was 40.)
3. **Nobody loses the internet → by itself, in the background,** while the file goes on. **Somebody would lose it → an offer,** and the file goes on over the router meanwhile.
4. **Every change of route goes home first:** both devices back on the router, if that's where they were, everything as it was found; then the new link. See below.

**How, in detail:**
- "Next route": the fastest one on record in the file's direction; without a record Wi-Fi Direct. Near tie (under 15 %): the one without a tap and without losing internet.
- Not when the file would be done sooner anyway: it moves only if the whole file arrives at least 5 s earlier, setup included (P30 Pro → Dell, 13.5 against 66.9 MB/s: from about 170 MB). Replaces 200 MB, 30 s and 1.25×.
- The offer (somebody would lose the internet) isn't made for a file that's done within 30 seconds on the router (user, 03:45): 405 MB at 13.5 MB/s, 600 MB at 20. By itself, the 5 seconds saved decide.
- Speed still rising at 5 s: up to 2 s more.
- The card says why: "Wi-Fi Direct: saves about 1 min 10 s". Slower than promised: back, once, as today.

**Above 50 MB/s the time saved decides (user, 03:29: "If it's saving more than like 5 minutes, I would say do the switch"):**
- Nobody loses the internet: by itself, from **2 minutes** saved (user, 03:33; Claude had said 1), setup included: about 12.5 GB at 50 against 100 MB/s, about 40 GB at 77 against 101.
- Somebody would lose it: an offer, from **5 minutes** saved (about 30 GB and 99 GB in the same two cases).
- Always counted with what's left of the file and the speed measured now, not with the whole size.

**The offer's buttons (user, 03:54): [Always] [Only this file] [Stay on the router].** "Keep its internet" was confusing: it's a plain no, and the button says what happens.
- "Wi-Fi Direct is about 5× faster. Dell AIO has no internet for about 30 seconds."
- Always: remembered for this PC until "Clear preferences" in ⋮ (section 8). Only this file: asked again next time. Stay on the router: for this file, really the router (not the hotspot), asked again next time. A lasting no doesn't exist any more (section 23: leaving the chat goes back to Auto).

**Under 30 MB/s on the router: no guessing (user, 03:43: "the Wi-Fi direct can never get any slower than that, unless that device or the connection itself is broken somehow").**
- Router under 30 → Wi-Fi Direct, with or without a history: by itself if nobody loses the internet, else an offer. 30 to 50 → the rules with history or guess. 50 and more → the time saved.
- One condition: both devices can do 5 GHz. On 2.4 GHz the links in the logs did 5-10 MB/s. If the link lands on 2.4 GHz all the same, or on another channel than the router's (hopping, 22.8 MB/s seen once over a hotspot), the check after about 10 s sends it back.

**Without a history (user, 03:34: "What if there isn't a history? ... how much faster? That depends."):**
- **A device brings its own best with it.** Every device keeps the best speed it ever reached per route and direction, with anyone, and says it in its card. The guess for a new pair is the lower of the two bests. Seen on 23-25 Dec over Wi-Fi Direct: the Dell reached 66.3 MB/s with the Red Magic, 66.3 with the OnePlus and 66.9 with the P30 Pro. Three phones, one number: the Dell's own ceiling.
- No best yet (a fresh install): about 60 % of the fastest link the weaker device's Wi-Fi can do. Measured share in the logs: P30 Pro / Dell 60 %, realme 65 %, Red Magic / S9 80 %. Not the link to the router: that's often far lower (P30 Pro: 32 MB/s to the router, 108 direct).
- Under 50 MB/s on the router: Wi-Fi Direct is tried either way. Free → by itself, the file is the measurement, back if it's slower. Costs the internet → an offer that says "probably", never a promised number.
- 50 MB/s or more: only if the guess saves the 2 (or 5) minutes. No guess at all → stay.
- Every file writes the real speed down, so a pair has no history only once.
- **Who decides (user, 03:40: "which one of them is going to make the jump?"): no vote.** Both cards are on both devices, so both work out the same number. The device that sends the file decides: it sees the speed and knows what's left. The other one only says what a switch would cost it (its internet, a tap), and that decides between "by itself" and "offer".
- The lower number wins: Dell 66 and a phone with 36 → 36. Router at 14: go. Router at 45: stay, although it's under 50, because the guess isn't faster.
- **A low number can be the other partner's fault:** a phone tested only with a slow tablet looks slow itself. So a device's own number counts as its limit only from two different partners on; before that the 60 % guess is used if it's higher.
- The number is the usual speed with its best partner (not one lucky peak), kept per direction (sending, receiving) and role (hosting, joining). With a PC the phone always hosts and the PC joins.

**A link is already open (user, 03:55: "Go through the current link first and see how fast it goes"):**
- The rule stays: Auto starts on the link that's open, whichever it is, and it gets the same 5 seconds. Its internet price is already paid, so staying asks nothing.
- 50 MB/s or more: stay (2 / 5 min rule as above). 30 to 50: another route only if history or guess says it saves the time. New: today a slow Wi-Fi Direct or hotspot link is never questioned on Auto, only the router is.
- Under 30 on Wi-Fi Direct or a hotspot: something is wrong with that link (2.4 GHz, two channels, distance). Home to the router first, then the normal rules from there.
- Each route once per file, so it never goes round in circles.
- A link Velox didn't make (joined by hand) is used, never closed by itself: there it's an offer.
- After a test nothing should be left open; what is left was picked by hand or is waiting out its 5 minutes.

**A link is open with another device (user, 03:57: "it should now identify that this is a new device. It gets back to the router first. The router is always first."):**
- A file, message or test for device C while the fast link belongs to B: that link closes, home to the router, then C from the start. "Current link first" counts only for the device it's with.
- **Not by opening C's chat, only when something is to be sent.** The way home starts when the file picker opens (or the Share menu names C), so the 1 to 10 seconds pass while the files are being chosen. Picker cancelled: nothing is made again, the next file to B makes its link.
- **A file still running with B is never cut.** This device is still on the router (two phones on Wi-Fi Direct): C's file runs over the router meanwhile, and only its faster link waits. It isn't (a PC without a cable, a phone that joined as Wi-Fi): C's card says "Waiting: Dell AIO is still getting a file" and goes on by itself.
- B is told quietly ("Eyad RM11 is back on the router"), no notification.
- No router in common with C: B's link closes, then Bluetooth, as always.
- Later, not now: a host (a phone's group, a PC's hotspot) could keep B and take C in as well. To look at with "send to several devices at once".
- Test case: Dell without a cable on Wi-Fi Direct with the P30 Pro, file done, then at once a file to the Red Magic; and the same while the first file still runs.

**Going home first, in detail (his rule again, 25 Dec 05:39: "even if they're not going to try the router"; the log of section 22 proves it):**
- For: the hotspot needs it (the PC shares the router's internet, and the phone has to be reachable to get name and password); it's the proven cause of section 19's bug; and if the new link fails, the file is already on safe ground. Cost: 1.1 and 1.2 s for the Dell on 25 Dec, about 3 s until the phone answers.
- "The way it was found": devices that had no router in common don't wait for one. Then the new link is agreed on over Bluetooth, or over the old link before it closes.
- Phones on Wi-Fi Direct never left the router: only the old link closes.
- **"Home" is checked, not assumed:** each device answers the other on its router address. Only then the next link. The old link's end is no proof (05:36:03: closed, and half a second later "not reachable").
- **While a phone is on its way home, nothing else pulls at it:** no new link by a waiting file, a message or the other device, until it's home or the 10 s are over.
- A router that doesn't connect the two (24 Dec): 10 s at most, then Bluetooth.
- One setup at a time (section 15). This holds for tests, picks by hand and Auto alike.

## 21. Shorter tests (user, 25 Dec 04:17: "cut the time of testing the router ... We're testing different streams ... it's insignificant")
Counted over every log he sent:
- **Seconds per part (router / Wi-Fi Direct / hotspot, joins included):** P30 Pro-Dell 24 / 28 / 39 · OnePlus-Dell 34 / 28 / 26 · realme 26 / 84 / 44 · OnePlus-Red Magic 38 / 76 / 69 · SuperX-Red Magic 51 / 41 / 57 · S9-Red Magic 77 / 68 / 81. So the router takes about as long as the others, though it needs no setup at all.
- **8 against 16 streams:** Wi-Fi Direct -10 to +25 %, hotspot mostly within 10 %, no winner. On the router 16 was ahead 7 times out of 7, by 3 to 26 % (typically 7). The same stream count measured twice in one test differs by 9 % in the middle, and by more than 27 % in a quarter of the cases. So the test mostly measures its own noise.

**Agreed in principle, details proposed:**
- No stream comparison in any test. Fixed: 8; 16 on the router between two strong Wi-Fi 6 devices.
- Every route: warm up, then one counted round (about 12 s in all). The router: 12 s instead of 24-77.
- A second round only where it decides something: two routes within 15 %, or the router within 15 % of 30 or 50 MB/s.
- The direct link (TDLS) with a PC isn't tried again (10 s) once that card has answered "no direct link"; asked again after a new driver.
- Expected: P30 Pro-Dell about 1 min instead of 1.5; two phones that both host about half.
- **Test against real files (user, 04:21: "that 101 megabytes, I've never seen that in real file transfer").** P30 Pro → Dell 66.9 / 66.3 · Dell → P30 Pro 64.2 / 61.5 · OnePlus → Dell 65.0 / 58.1 · P30 Pro → Dell over the hotspot 50.9 / 52.5 · Red Magic → OnePlus 83.2 / 89.4 (other day, older version). So the tests are close, but the 101 (OnePlus → Red Magic) is the middle of one round at 126 and one at 75, and no real file went that way yet. Fastest real file in the logs: 7.82 GB at 87.9 MB/s, 108 for a while.
  - **A real file's speed counts more than a test's:** from 1 GB on it replaces the test's number for that direction and host.
  - Two rounds further apart than 25 %: the result says "about", and the lower one counts for Auto.
- **4 streams:** in 33 tests with several counts, 4 were tried in 3 and won once by a hair (46.9 against 44.9 with 16). 6 were never tried. Nothing to gain; 4 stays for 2.4 GHz only.

## 22. Huawei P30 Pro ↔ Samsung Galaxy A15, the two weakest phones, first time together, test 1 (user, 25 Dec 05:17-05:19, the P30 Pro's log only)
| Route | P30 Pro → A15 | A15 → P30 Pro |
|---|---|---|
| Router | 10.1 | 11.7 |
| Wi-Fi Direct, A15 hosts | 36.5 | 36.2 |
| Wi-Fi Direct, P30 Pro hosts | 35.7 | 37.0 |
| Hotspot, A15 hosts | 39.6 | 35.9 |
| Hotspot, P30 Pro hosts | not tried | not tried |

- **Passed:** All routes in 2 min 3 s. Wi-Fi Direct both ways at the first try (3.5 s), the hotspot joined by Velox's own request in 7.3 s, no hopping, every round steady within 2 MB/s.
- **The A15 is the limit (about 36), not the P30 Pro (67 with the Dell).** The realme, also a small Wi-Fi 5 device, gave the same 33-36. It fits section 20: the lower of the two bests, and about 60 % of a 54 MB/s link.
- "Fastest route: Hotspot" again by noise: 39.6 against 36.5 is under 15 %. With the new rule: about the same, Wi-Fi Direct is taken.
- **MUST: the P30 Pro didn't get back on the router after the hotspot.** 05:18:56 its Wi-Fi went away, and up to the end of the log at 05:19:17 no network came up. So "P30 Pro hosts" was "not tried (the devices weren't connected yet)", after 20 s of waiting, and the A15's log is missing. After the Dell's hotspot it had needed 1.5 s. Home first (section 20) has to be checked, not hoped for: not back after 5 s → let go of every request of Velox's own once more; after 10 s → one line with a button to Android's Wi-Fi list. **It never came back by itself (user, 05:27, both logs): 73 s without any Wi-Fi, until he connected it by hand at 05:20:09.** Android looks for known networks less and less often while a phone is without one, so Velox asks for a fresh scan at 0, 5 and 10 s: Android joins a known network when it sees it in the list. (Likely, not proven.)
- The router result says "direct" (TDLS), but the P30 Pro has no TDLS ("this phone doesn't support it", 03:11:57), and 10 MB/s doesn't look like it either. "direct" only when both sides can do it.
- The A15's own check says "keeps Wi-Fi while hosting", and it did stay reachable while it hosted. So "drops its Wi-Fi while hosting" (0.1.x) isn't true for it any more, at least with a Wi-Fi Direct group.

### What followed (user, 05:27: "It's a mess", both logs 05:19-05:21)
| Time | What happened |
|---|---|
| 05:18:56 | the P30 Pro leaves the A15's hotspot and is without Wi-Fi |
| 05:19:44 | a message (the log) to the Red Magic: no router, so Velox asks over Bluetooth and makes a Wi-Fi Direct link (4.4 s) |
| 05:20:09 | the user puts the P30 Pro on the router by hand |
| 05:20:09-05:21:15 | nothing changes: still "Wi-Fi Direct", though both are on the router |
| 05:21:21 | back on the router, 5 s after he picked Router |

- The message arrived, and Wi-Fi Direct was the only way at that moment. The faults are before it and after it:
- **MUST: a link made only because there was no router ends when the router is back.** Both on the same router and nothing running → close it after 3 s, back to the router, by itself, the status with it. Today it waits for 5 idle minutes, like a link somebody wanted. A running file finishes first; a route picked by hand stays.
- **MUST: a message is no reason to change routes (user: "it's only going to change when we pick a file, not when we just try to send something").** `Core.sendText` calls `autoConnect`, which makes a full link. New: if Velox itself took a device off its Wi-Fi, wait for it to come home first (10 s at most). Still no router → the message goes over **Bluetooth**, which connects the two anyway, without any link; a long log of 30 KB takes a few seconds there. It needs the keys of section 10, or it would travel unprotected; without them in time, today's way stays as the last resort.
- **"Beacon on 0 min" on the P30 Pro (03:11-05:11): solved, Bluetooth was switched off (user, 05:29), found by chance before the test.** Not a fault of Velox, and it explains the Dell's "VOG-L29 isn't connected" (03:15:30): with Wi-Fi Direct closed there was no way left to reach the phone. Going home first (section 19) makes that harmless.
  - The log should say it: "Bluetooth is off" / "on again" with the time, and the top lines of every log: Bluetooth, Location, Wi-Fi. A failed start of the signal is logged with its reason too.
- He sent "everything" because "latest test" stops where the test stops. Right: what came after was the important part. "New since last time" (section 8) covers it.

### The first real file, P30 Pro → A15, on Auto: it never arrived (user, 25 Dec 05:39, both logs 05:32-05:37)
| Time | What happened |
|---|---|
| 05:32:55 | starts over the router, 5.8 MB/s |
| 05:33:02 | Auto sets up the hotspot "next to it"; the P30 Pro can't do that as Wi-Fi: it leaves the router |
| 05:33:09 | the router link breaks at 72 MB; "stopped, goes on" can't be delivered, there is no network at that moment |
| 05:33:10 | the hotspot is up (8.1 s) and answers. Nothing is ever sent over it |
| 05:34:35 | the card: "Hotspot didn't carry the file · sending over the router". The P30 Pro has no router |
| 05:35:50 | he picks Wi-Fi Direct on the A15: 12 s of waiting for a pause that can't come |
| 05:36:03 | the A15 closes the hotspot, the only link they have. **0.5 s later: "Wi-Fi Direct failed: not reachable (no shared Wi-Fi ...)"** |
| 05:36:27 | the P30 Pro makes a Wi-Fi Direct link over Bluetooth by itself. It works; still no file |
| 05:36:55 | he picks Router. 15 s later the waiting file makes Wi-Fi Direct again, against the pick: "Route: Router (chosen)" and "Now on Wi-Fi Direct" within a second |
| 05:37:41 | end of the log: the A15 still waits. The P30 Pro without its router since 05:33:09 |

- **A. MUST, first of all: the receiver ignores a file that's offered again (certain, in the code, phone and PC).** The A15 never heard that the link broke, so for it the transfer was still running. `Receiver.onOffer`: `incoming[xfer]?.let { return }` (PC: `Transfer.cs`, `Active.ContainsKey`) throws the new offer away without an answer. The P30 Pro offers again every 30 s; the A15 asks "do you still have it?", hears yes and waits on. Both wait for each other for ever, on any link. The hotspot was fine (39.6 MB/s fifteen minutes before) and empty.
  - The same file offered again = the old attempt is over: `hold()` it, keep its pieces, accept the new one. Old streams that still write are closed first.
  - "Still have it?" is answered with what it's doing: sending / waiting for your answer. "Waiting" → the receiver ends the old attempt itself.
  - Two offers without any answer although the link answers → log line, and the link is made new once.
  - Test it without phones: cut the link so that the stop message is lost, offer again (cloud run-through and PC to PC).
- **B. MUST: the P30 Pro can't come home because Velox still holds on to the closed hotspot (in the code; the effect fits all four cases).** When the host closes, Android reports the network lost and `PhoneHotspot.lost()` / `PhoneSwitch.groupLost()` set `joined = null` without `leave()`. The request to Android stays open, nobody can release it any more, and Android 10 keeps looking for that hotspot instead of the router.
  | Left how | Back on the router |
  |---|---|
  | Dell's hotspot, 03:12:58 and 03:17:47 (released: the PC case does call `leave()`) | 1.6 s and 1.5 s |
  | A15's hotspot, 05:18:56 and 05:36:03 (not released) | never by itself (73 s until he did it; 98 s to the end of the log) |
  - **Tried on the phone (user, 05:44): Velox quit on the P30 Pro, Wi-Fi not touched, and it was back on the router at once.** So Velox was holding it, not the phone or the router. Quitting also closes the Wi-Fi Direct link that was open then, but at 05:18:56-05:19:44 there was none and it stayed away all the same: that leaves the hotspot request.
  - Always release on loss. And in the right order: the phone that joined leaves first, then the host closes (2 s at most).
  - This is very likely the whole of the "73 s without Wi-Fi" above; the fresh scans at 0/5/10 s stay as the net underneath.
- **C. His instinct, checked: right.** 05:36:03 is the proof: the link was closed before the two had any other way to each other. And from then on Velox itself pulled the P30 Pro away twice (05:36:27, 05:37:10) before it could get home. Home first is already the rule in section 20; now with "checked" and "nothing else pulls at it". Alone it wouldn't have saved this file: A would have blocked it on the router too.
- **D. "Next to it" is only true if it is.** `costsInternet` says "nobody" for every phone pair. A phone that joins a hotspot as Wi-Fi and can't keep two networks loses its router: that's a cost, known from its first time (saved per phone). Wi-Fi Direct's own connect kept the P30 Pro on the router (05:17:37). With section 20's rule (two phones, 39.6 against 36.5 = equal → Wi-Fi Direct) this file would never have left the router.
- **E. The router pick holds for a waiting file too.** `autoConnect` doesn't look at `manualRoute`. Router picked → home first (10 s); not home → the file still goes over what there is, and the card says so: "Router isn't there yet, going over Wi-Fi Direct".
- **F. The card says what's true:** "sending over the router" only when the router answers.
- `Mover.around` waits 12 s for a pause of a file that isn't moving: nothing arrived for 10 s → don't wait.
- The bet (moves by itself within 15 s): it did move in 15 s, and carried nothing. Lost.

**It arrived after all (user, 05:48, photo of both phones; then both logs, 05:50):** 839.6 MB, 76.0 MB of it already there, 37.0 MB/s, 21.6 s, complete on both. The test had said 36.5.

**When exactly it went on (user, 05:50): at 05:38:35, by itself, before anything was quit.** (Claude had first said the restart did it. Wrong: P30 Pro quit 05:44:08, A15 05:47:33.)
| Time | What happened |
|---|---|
| 05:33:09 | stuck at 72 MB (76.0 MB counted by the A15) |
| 05:37:54 | "Wi-Fi Direct closed: nothing sent for 5 min": the tidy-up rule cuts the link, with a file waiting on it |
| 05:38:01 | the A15 asks "still have it?", nobody can answer: **it lets go of the old attempt** ("broke at 76.0 MB: waiting for it to go on") |
| 05:38:26 | the waiting file makes Wi-Fi Direct over Bluetooth once more (third time), up at 05:38:34 |
| 05:38:35 | the same offer as before, now accepted. Done 05:38:56 |
- **That proves A:** the same link and the same offer as at 05:36:34 and 05:37:17; the only difference is that the A15 had let go. 5 min 26 s lost, and only the 5 minute rule ended it, by accident.
- The 5 minute rule mustn't count while a file waits on the link; with A fixed it isn't needed for this any more.

**The clean run (05:49-05:50), Wi-Fi Direct picked by hand:** up in 1.5 s, another file of 847.2 MB at **37.3 MB/s** in 23.8 s, Router picked, back at once. The P30 Pro hosted and **never left the router** (no "network went away"). This is what the new Auto does with this pair.
- Its card says "loses Wi-Fi while hosting" all the same. That comes from the check of the phone's own hotspot. Two values: hotspot (loses it), Wi-Fi Direct (keeps it, seen here).

**Also in this log:**
- **MUST: an older pick mustn't finish after a newer one.** P30 Pro ↔ Red Magic: Hotspot picked 05:37:54, Router 2.5 s later ("Router (chosen)" 05:38:01), and at 05:38:34 it still ends in "Now on Eyad RM11's hotspot" and "Route: Hotspot (chosen)". A new pick stops the setup of the old one (section 15: one setup at a time).
- Two links at once, both with the host at 192.168.49.1 (the Red Magic's group as Wi-Fi, the A15's as Wi-Fi Direct, 05:38:34-05:43:56). The file went to the right phone this time. Velox shouldn't have both open: section 20, "a link is open with another device".
- For B: before the quit at 05:44:08 the P30 Pro had been without Wi-Fi for 12 s (the Red Magic's hotspot closed 05:43:56), so that trial is weaker than it looked. It's a third case of "host closes, phone doesn't come home", and the first two were 73 s and longer.
- Small: sizes count 1 MB as 1,048,576 bytes (`Platform.size`), speeds as 1,000,000. Whoever divides gets 35.4 instead of 37.0. One way for both, on phone and PC: 1,000,000.
- "FASTEST" on the hotspot (39.6 against 36.5) is the 15 % rule again: here it should say "about the same".

## 23. A fast link lives only as long as its chat (user, 25 Dec 05:52: "as soon as you leave the chat ... the link cuts off immediately unless there is a file that's being sent, and goes straight to the router")
**His rule: leave the chat → the fast link (Wi-Fi Direct or hotspot) closes at once, both go home to the router. The only exception is a file on its way.** It replaces the 5 idle minutes as the normal way out.
- **What it takes away:** the Red Magic's hotspot that kept the P30 Pro off the router for 5 min 23 s after his pick had already changed (05:38:33-05:43:56), two links at once, "still on Wi-Fi Direct though both are on the router" (05:20-05:21), a PC left without internet. In section 20, most of "A link is open with another device" is no longer needed: B's link is gone before C's chat opens.
- **What it doesn't:** the stuck file (22 A) and the phone that doesn't come home (22 B). **B has to be fixed first or together: this rule sends phones home far more often, and every time would leave the P30 Pro without Wi-Fi.**

**AGREED 25 Dec 05:55, this replaces the older way.** Details:
- **Whose chat?** The device that made the link. The receiver often never opens the chat, and a PC may have it open all day.
- A file on its way, sending or receiving, in either direction, also one waiting to go on: the link stays, and closes when it's done if the chat isn't open any more. A paused file doesn't hold it.
- The file picker, the camera or "Open" from the chat isn't leaving it.
- **Only two things close it (user, 05:55): going to Velox's home screen, or into another device's chat** (also by tapping a notification from it). At once.
- **Another app in front or the screen off isn't leaving: the link stays** (user, 05:55), with the 5 minutes as the net.
- Chat left open and nothing sent: the 5 minutes stay as the net underneath.
- **Leaving the chat also ends the pick: coming back it's always Auto, on the router (user, 06:02: "whenever you go to the home screen and you enter a chat again, it always reverts back to auto").** On both devices. A pick is for this visit only; while you're in the chat it wins as before. With a file on its way it holds until the file is done. The link is made again by the next file that needs it (1.5 to 8 s seen tonight).
  - Changes section 20: "a lasting no is what picking Router by hand already does" is no longer true. "Stay on the router" on the offer is the no, per file. "Always" (the yes) stays until "Clear preferences".
  - A route picked in "Send to" is for those files only.
- Closing follows 22 B: the one who joined leaves first, then the host closes. "Home" is checked.
- The same on the PC: home or another chat closes it; minimised or in the tray doesn't.
- **DECIDED: a question every time you leave the chat on a fast link (user, 05:59 and 06:01: "you're gonna send one more file, but you're not gonna remember it until you get on the home screen ... this back is different from any other backs").** Never on the router. If it gets annoying it goes again (his words), so it stands in one place in the code.
  - "Leave Galaxy A15? This closes Wi-Fi Direct and takes you back to the router." [Send another file] [Disconnect]. Back or a tap beside it = stay in the chat.
  - The same for going home and for another device's chat, on phone and PC. Only on the device that made the link; the other one isn't asked.
  - A file on its way: no question, nothing is cut. One line: "The file goes on. The link closes when it's done."
  - Joined by hand: one more line, "You joined this one by hand, so you'd have to do it again."
  - After Disconnect the home screen shows the cleaning up: "Closing Wi-Fi Direct with Galaxy A15…" → "Back on the router".
  - No answer: nothing is cut; the 5 minutes stay as the net.

**The whole of it in one line, his sequence (06:02):** enter the chat = Auto, on the router → a small file goes over the router; a bigger one takes the known fastest route right away, or looks for 5 s first if it isn't known → more files use the link that's open → leave = "Send another file / Disconnect" → closed, home, Auto again. Every visit starts the same.

**On Auto Velox may act. On your pick Velox may only ask (user, 06:04-06:05: "if it's too slow, he gets a prompt. He deserves to know ... maybe he chose the router for a reason").** Router picked by hand:
- Velox never moves the file by itself, also when it would cost nobody anything.
- Too slow (the same numbers as on Auto: under 50 MB/s, and the file needs 30 s or more on the router) and a clearly faster route is there → the quiet line on the card: "Router is slow here (10 MB/s). Wi-Fi Direct is about 3× faster." [Switch] [Stay on the router]. If it costs somebody the internet, the line says so: "Dell AIO has no internet meanwhile."
- "Stay on the router" → not asked again during this visit. "Switch" = as if he had picked that route by hand now.
- Small and quick files: nothing is said.
- The one time Velox goes against the pick is the golden rule: the router doesn't answer → the file goes another way, one quiet line on its card.
- The offer, on Auto and on a pick, is a line with buttons on the file's card, silent, no pop-up and no notification: the file goes on whether it's answered or not, and it's gone when the file is done.

**If Velox stops (user, 06:08: "the next time it runs, it clears everything and gets back to the router if things have not been settled").** Crash, killed by Android, battery empty, power cut: the next start does the same as leaving a chat.
- PC: there already (`Wlan.Sweep`, `Hotspot.CleanStart`: own Wi-Fi profiles, going home, the hotspot's name). To add: a Velox hotspot that's still on is closed too, and it's checked that the PC is on its network.
- **Phone: missing, found in the code.** `Core.start` closes nothing. Worse: an own group that's still open is taken for one made by hand (`onDiscovered`: "Found an open Wi-Fi Direct link… using it", `linkHow = "external"`) and is then never closed.
  - Fix: write down on disk what Velox opens or joins (group, hotspot, network) and cross it out when it's closed. At the start, whatever is still on the list is closed first, then home, checked. Only then devices are looked for.
- Only Velox's own things. A link the user made in Android's or Windows' settings is left alone.
- Every pick is gone, all chats start on Auto. A file that wasn't finished is kept and offered: "Continue?" It goes over the router first, by the normal rules.
- **The other device doesn't wait for it:** nothing heard from the partner for 30 s and no data → it closes the link and goes home by itself (today up to 5 minutes). A file that was running waits on the card and goes on when the partner is back.
- One log line at the start: "Cleaned up from last time: Wi-Fi Direct with Galaxy A15", or nothing.

**A route kept for one device (user, 06:10: "if some user wants to make this route for that device like permanent, like he knows better").** For the one who doesn't want to pick by hand at every visit.
- No new setting and nothing in Settings: **after a pick by hand the route menu shows one switch below the four routes, "Keep for Galaxy A15"**, off. On Auto it isn't there. Phone and PC.
- On → the chat starts on this route at every visit; the button at the top says "Wi-Fi Direct · kept". For the pair, so both devices show it. Off, or picking Auto → normal again. "Clear preferences" removes it too.
- **Everything of this section stays as it is:** leaving asks, closes the link and goes home; the kept route is made from the router, never straight from another link. So it can't bring the old mess back.
- The link is made when a file is picked, not when the chat is opened (a PC without a cable would lose its internet just from looking).
- He knows better: no offers of a faster route, no "Router is slow here", every file takes this route, small ones too. Only the golden rule stands above it: it doesn't come up → the file goes another way, one quiet line, and the next file tries the kept route again.
- Router kept = "never take this PC offline", the lasting no that was lost when picks started to end with the visit.
- Not the same as [Always] on the offer: that stays Auto and only stops asking. So the words differ: "Keep" here, "Always" there.


## What the run-through found before anybody had it (25 Dec)
New: **two virtual phones** (branch `test/duo`) that really find each other over Bluetooth and Wi-Fi and connect with Wi-Fi Direct. Slow (1-4 MB/s) but the same code as on the phones. Passed there: first contact with the question, a small file, Wi-Fi Direct picked, leaving with a file on its way (the link closes 1.4 s after it's done), leaving asks and closes, no addresses left behind, Auto's sum, a link cut in the middle of a file, a killed app, a message over Bluetooth (3.5 s).
Fixed because of it:
- A message to a device that hadn't answered the question yet said "not now" at once (phone and PC).
- "Wi-Fi Direct didn't answer" stood on a file before it had been asked.
- A killed Velox got its old pick back from the other device. A pick is written down now and ends at the next start, on both.
- After a cut the file was offered into the dying connection and then waited 30 s: it's offered again the moment there's a new connection.
- The PC wrote its settings straight into the file that now holds its key and the accepted devices: written beside it first now, with a spare.
- PC: "Waiting for … to join" stayed in the speed panel after the wait.
Not tested by any of this, needs his devices: real speeds, a PC joining Wi-Fi Direct, hotspots with a PC, the P30 Pro coming home (22 B), the locked talk between Windows' Bluetooth and a phone.
