# Velox 0.2.5: plan

**Status: built on 26 Dec** ("Build it and we'll test it at night", 07:27). What his tests find goes into 0.2.6 together with the new look, except a file that gets lost or hangs: that gets its own quick fix. Test list: `TESTS-v0.2.5.md`.

**ONLY BUGS (user, 26 Dec 05:59): "The next build is only about fixing bugs, and the one after that is the whole modifying the UI."** Everything about looks moved to `docs/PLAN-v0.2.6.md` with its old section number, sending to several devices (2) to `docs/PLAN-v0.2.7.md` (2, 4, 8, 9, 10, 12, 13, 15, 16, 17, 22), nothing of it is lost or changed.

**ORDER DECIDED (26 Dec 06:10, he left it to me: "It's your call. Whatever you say goes"): bugs first (0.2.5), then the look (0.2.6).** Why: the new file list (pause, skip, order of single files) is built right on the part that 0 and 0b rewrite, so the look first would mean building it twice; a file that hangs hides other faults behind it and makes every further test on 0.2.4 less sure; and with both in one go nobody could tell what broke something.
**All tests wanted from 0.2.4 are done** (1, 2, 4, 5, 7, 8 of `TESTS-v0.2.4.md`). Ready for "build". What's found later goes into the next build.

What that means here:
- **Order:** 0d, 0, 0b, 0c and 0e (a file always arrives, never stands still, and takes the fast way), then 19, 20, 3, 14, 1, 11, 6, 7, 18, 21, 5.
- **Section 20 (PC's speed panel):** scrolling, width, ticks, times, dots and "no up and down" are faults and stay here. The lines take the route colours Velox has **today** (teal, violet, orange); the new yellow comes with the look in 0.2.6.
- **From section 8 one real fault stays here:** the line "Scan with Velox on the other phone" stays on the home screen after the code is closed (`QrPair.closeMine` doesn't clear `myStatus`).
- "Open" on a card with several files (22) comes with the file list of 0.2.6.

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

## 0c. MUST: Auto stayed on the slow router, Wi-Fi Direct was blocked for a day (user, 26 Dec 06:33, both logs)
"They should have picked the Wi-Fi Direct without even asking me, since no one is using the internet." He's right. 1.31 GB P30 Pro → Red Magic went over the router: 74 s at 17.5 MB/s. Over Wi-Fi Direct (44.3 on 26 Dec 03:38) about 30 s. The log: "router 16.1 MB/s, **and no other route between these two**", which isn't true.

**Why (proven in the log and the code):** in the cut test, 04:41:09, a move to Wi-Fi Direct failed 1.4 s after the P30 Pro came home: the Red Magic hadn't been asked at all (0b). `Mover.markFailed` still wrote "failed" for this pair on this network, and `failedLately` believes that for **24 hours**. So Auto doesn't even look at Wi-Fi Direct until 27 Dec 04:41. Nothing lifts it but a speed test or "Clear preferences": not a pick by hand that works, not a file that went over it. The PC has the same rule (`Mover.cs`).

**A second fault behind it:** the hotspot would still have been left (45.5 MB/s in the test at 03:33), but Auto didn't know that either. Right after that test it called Wi-Fi Direct "65.0 (guess)" although the test had measured 54. Most likely: results are kept per place (router name and channel), and the test ended while the P30 Pro was off the router, so they were kept under "none" (`Auto.place`). To be proven while building.

**Fix (minimum):**
- "Couldn't ask", "not connected", "just came home" and anything within 10 s of a lost connection is never a failure of the route. It's tried again as soon as the file flows (0b), at most three times per file.
- A real failure blocks the route for **10 minutes**, a second one in a row for an hour, never for a day. Anything that works on that route (a file, a pick by hand, a test) lifts it at once.
- The place is taken when a test **starts**, not when it ends, and results already kept under "none" are thrown away.
- What's stored now (`mvfail_*`, `mvslow_*`) is wiped at the update.
- The log says the real reason: "Wi-Fi Direct left out: failed 1 h 49 min ago (…)", never "no other route".

**Bigger picture: Velox may only believe bad news as long as it's fresh.** The same mistake in four places tonight: "5 GHz can't" for 7 days (19/0), "failed to host last time" (0b), "Wi-Fi Direct failed" for 24 h, "your router isn't passing anything" (19 F). One rule for all: what was really tried and really failed, for minutes, lifted by the first success. All such marks in one place, in one list in the log at the start.

**Proof before the release:** two virtual phones: a move that fails because the other one just left, then a second file: it must go over the fast link.

**The two tests of that round:**
- **Messages over Bluetooth, Wi-Fi off: passed.** P30 Pro → Red Magic in 2.7 s and 25.6 s, → realme 12+ in 5.7 s, and one from the realme back. 25.6 s is too long: find out what it waited for.
- **Leaving the chat while a file runs: half passed.** No question, the file finished in the background. But no fast link was open, so "closes after the file, both home" is still untested.
- **The same again after a Wi-Fi Direct test had lifted the block (06:46, log): passed completely.** 1.88 GB in 30.1 s, **62.5 MB/s** over Wi-Fi Direct. Auto knew both speeds (router 17.5, Wi-Fi Direct 69.4) and moved at once, link up after 4.0 s, no tap, no question. 2.3 s after the last byte the link closed because the chat had been left; both phones on the router, the Red Magic never left it. This proves the reason above: the block was the only thing in the way.
  - One second was lost again on the wrong host: P30 Pro first ("was faster"), refused because the Red Magic would need a tap, then the Red Magic. Belongs to 19 C.
  - File and test match here (59.0 in the test with the same host), so "files slower than the test" (section 0) is only about the Dell.

## 0d. THE WORST ONE: several files that break off twice never arrive (user, 26 Dec 07:04-07:07, both logs)
"When I picked the hotspot, the file really broke." 5 files, 2.16 GB, P30 Pro → Red Magic. **It wasn't the hotspot.**

- 07:05:31 first break, at 900 MB (Force stop). Went on by itself. Right.
- 07:06:10 second break, at 1.11 GB (the P30 Pro left the router for the hotspot). From here every try ended within a second, first over the hotspot, then four times over the router: "broke at **266.3 MB** (Broken pipe)". 07:07:13 given up.

**Cause (proven in the code, and replayed with the same sizes: 268 MB, "unknown file 0"):** the receiver's record says which files are finished. When it goes on after the first break it skips those, but writes the *new* record without them (`Receiver.onOffer`: `if (complete) { skip.put(i); continue }`, then `Resume.saveIn` writes `inc.files` only). At the second break it no longer knows them. The sender sends them again, the receiver doesn't know their number ("unknown file"), closes the connection, and so on for ever. "Continue" can't help either.
- Hits: several files, at least one finished, two breaks. Files that were already there at the very start aren't in the record at all, so then **one** break is enough.
- **The PC has the same fault** (`Transfer.cs`, the same line).

**Fix:** the record always keeps every file of the transfer, with finished ones and the ones that were already there. A number missing in an old record is looked up on the storage like at the start (same name, size, date → there, otherwise needed), so transfers broken by 0.2.4 can still be continued. "Unknown file" is said to the sender as what it is and in the log, never as "the link broke", and the list is made anew once.
**Proof before the release:** virtual phones and the PC: 5 files, cut off three times at different places, also with one file already there; every file compared byte by byte at the end.

**Also seen there:**
- After the hotspot attempt the Red Magic refused to help over Bluetooth: "Eyad RM11 is on another phone's group". It wasn't: its **own** hotspot was still open (192.168.49.1 is still in the log's header a minute later), because the P30 Pro's goodbye never arrived. A host closes a hotspot nobody is on after 10 s, and never takes its own address for somebody else's.
- 07:06:11 to 07:06:46: 35 s of waiting for the router before Bluetooth was asked. Section 0.

**Test 8, passed as far as Velox's part goes:**
- Swiped away at 07:05:04: "finishing the transfer first, then quitting". The file went on without a gap; opened again after 11 s: "not closing any more".
- Force stop about 07:05:30: the Red Magic saw it within a second or two, kept its card, and went on 2 s after Velox was opened again, from 900 MB. **He liked that it goes on by itself.** The question "Continue?" shows for a moment although nothing needs an answer: only show it when it doesn't go on by itself.

## 0e. MUST: Auto takes Wi-Fi Direct at once, and asks about the hotspot only when it's worth it (user, 26 Dec 07:10)
"The Wi-Fi Direct offered substantially better speed than the router, and yet it never chose it because the hotspot was faster. [...] The Wi-Fi Direct should be chosen even if it's not the fastest route. And then you get a prompt if the hotspot is faster, but you would lose the internet." Agreed.

- **Cause:** `Auto.way` picks one winner, the fastest. That was the hotspot (80.5 against 61-62.5), it costs the internet, so it asks, and the file stays on the slow router (13-17 MB/s) until somebody answers.
- **Rule:** first the fastest way that costs nobody anything, by itself, at once. A way that costs something is only a question on top, and never holds the first one up. Same rule on the PC, where the free one can be the hotspot and Wi-Fi Direct the one with a price.
- **The question only when it's worth it (my addition):** compared with the way the file is on *then*, with the switch counted in. The rule that exists already fits: above 50 MB/s only when it saves 2 minutes or more. Between these two phones that's from about 30 GB on. For tonight's 2.16 GB: router about 2 min, Wi-Fi Direct about 39 s, hotspot about 36 s.
- Picked by hand still wins, always.

**Phone to phone, big file: Wi-Fi Direct from the first second (user, 26 Dec 07:13).** "9 times out of 10, it should be transferred right away via Wi-Fi Direct. It shouldn't even wait for those 5 seconds." Agreed; the 5 s of looking at the router first (`Mover.look`/`watch5`) go away for this case.
- **When:** both are phones, 200 MB or more, both keep their own Wi-Fi with Wi-Fi Direct (nobody loses the internet), route on Auto. A PC on a cable counts as a phone. Nothing has to be known about the two beforehand.
- **How (changed 07:16; he stopped the first version, in which the file waited up to 5 s: "the file is not going to move at all", rightly; **confirmed 07:21: "Yes, absolutely go with it"**):** the file starts over the router **at once**, and Wi-Fi Direct is set up at the same moment, not after 5 s of measuring. Neither waits for the other. If Wi-Fi Direct fails, the file hasn't lost anything; it's tried again after 10 s, three times per file at most.
- **Setting it up never takes a phone off the router** while the file runs (0b): only the real Wi-Fi Direct way, never "joining as Wi-Fi".
- **The change-over without a gap.** Today a move means: stop, park, offer again, start. That stood still for 5.0 s on 26 Dec 03:38:34-39. New: the streams over the new link open while the old ones still run, all take their pieces from the same list, and only when data flows on the new link do the old ones finish their piece and end. No pause, no new offer.
  - The receiver already takes any connection that names the transfer (`handleData`), and the number of streams can already be changed on the way (`xfer_streams`). What's missing: errors per link instead of one for all; a piece whose link dies goes back on the list; a piece that arrives twice counts once.
  - The new link has to prove itself: no data on it within 5 s, or an error: it's dropped and the router goes on as if nothing had happened.
  - An older Velox on the other side: the old way of moving.
  - It also helps 0b: a dead link no longer stops the file, only its own streams.
- **What it's worth (2 GB, router 17.5, Wi-Fi Direct 62, link up after 3 s):** 0.2.4 about 44 s; waiting for the link 35 s, but 5 s of nothing when it fails; both at once 34 s, and nothing lost when it fails.
- In the log so far, whenever a phone got into the group it took 0.3-3.5 s in 12 of 13 cases, 10.3 s once.
- **The host decides whether it's quick.** All four "never in the group after 14 s" were the Red Magic joining somebody else's group. So the host that worked before, without a tap, goes first (19 C). Without that this rule isn't worth much.
- **The exceptions:** a router measured here at 50 MB/s or more in the last 7 days (not only the last hour) and not clearly slower than Wi-Fi Direct; Wi-Fi Direct really failed in the last 10 minutes (0c); measured slower than the router here.
- **What the measurements say:** of four phone pairs three are 2-3 times faster over Wi-Fi Direct (P30 Pro and Red Magic 18-27 → 53-79; Red Magic and realme Pad mini 14-17 → 32-36; P30 Pro and another phone 10-12 → 35-37). One isn't: Red Magic and OnePlus 15, router 77, Wi-Fi Direct 57-80, about the same or a bit slower. Guessing wrong there costs a few seconds, once: after the first file or test Velox knows it.
- **Moving in the middle is where the broken files of this night began (0b, 0d).** So the change-over without a gap comes after 0d and 0b, and gets its own proof: two virtual phones, the new link cut before, during and after the change-over, every file compared byte by byte.
- **Phone to phone and PC are two separate sets of rules (user, 07:16):** between phones nobody loses the internet, so nothing is asked. A PC on Wi-Fi keeps its question.

**With a PC on Wi-Fi: the question early, and more often (user, 26 Dec 07:21).** "Give the prompt at the beginning of the file once you notice that the speed is not very good, like within the 5 seconds. [...] If the file is too short, it wouldn't hurt. If the file is too long, he'll definitely benefit."
- The file starts over the router at once and goes on until he answers; nothing waits for the answer.
- **When:** the router does under 50 MB/s and switching saves 5 s or more, setup included. The old minimum of 30 s on the router (`ASK_MIN_S`) goes away. At 10 MB/s against 35 that's from about 180 MB on. Smaller files would be done before anyone has read the question (my addition).
- The router's speed is known from the last hour: asked at the very start. Otherwise after the 5 s.
- Answers as now: Always · Only this file · Stay on the router. After "Always" it goes by itself, like between phones. **After "Stay on the router" it isn't asked again until he leaves the chat** (my addition: with the question coming more often, a No has to count).
- The PC can't carry the file over the router while it's leaving it, so here the change-over keeps a short pause.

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

## 3. MUST FIX: Android 9 and 10 can't update from inside Velox (P30 Pro, 25 Dec 14:51)
"Couldn't download it (it isn't signed with Velox's own key)" for the genuine 0.2.4. The published 0.2.2, 0.2.3 and 0.2.4 all have the same certificate (SHA-256 939362b9…).
- **Cause (proven on virtual phones):** asked about an app *file* with `GET_SIGNING_CERTIFICATES` only, Android 9 and 10 give back nothing (`signingInfo=null`). Android 13 answers. Android 11 couldn't be checked. Velox took "no answer" for "wrong key".
- **Fix:** ask with `GET_SIGNING_CERTIFICATES | GET_SIGNATURES`: the right certificate came back on 9, 10 and 13. `Logs.wrongWith` (one line), and `certs` falls back to `signatures`.
- **Wording:** no answer and a wrong key are two things. "Couldn't download it" is wrong too: it was downloaded and matched GitHub's checksum. Say what failed, and offer [Open the page].
- **Corrected by the log of 25 Dec 14:53:** a Velox another phone *sends* works. The file is opened from the chat by hand, and nothing checks it there: the P30 Pro got it at 14:53:47 and started as 0.2.4 at 14:54:33. Only "Update now" and "Get it from …" run into the check.
- 0.2.3 **and 0.2.4** have it: Android 9/10 phones get 0.2.5 from another phone or in the browser.
- Add to the run-through: "Update now" on a virtual Android 10.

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

## 11. MUST: the ⋮ of longer messages is missing (seen while drawing section 10)
**Confirmed on the Red Magic (user, 26 Dec 01:21, screenshot): "Where are my 3 dots?"** A log sent as a message has none, and it's the one message he needs Copy for. On a long open message the ⋮ stays at the top right.
A message that wraps to a second line shows no ⋮: the text takes the whole width and pushes it out (`SelectionContainer(Modifier.weight …)` in the message's row, Ui.kt). Short ones have it. Seen in the drawing with the real screen code. Fix: the weight on a box around the text, so 30 dp always stay for the ⋮ (tried in the drawing: works).

## 14. A speed test counts like a file (user, 25 Dec 16:49: "during a test, nothing breaks, right?")
He assumed the rule for files also covers tests. **It doesn't yet.** `Visit.asks` / `left` / `only` (phone and PC) only look at files (`Mover.liveWith`). Read in the code, not tried on devices:
- **All routes, or one route tested from a clean start:** leaving is fine. The start closes the old link, so `linkMine` is off and leaving closes nothing.
- **MUST FIX: "Current link" on a fast link Velox opened** (after a file, or a pick): leaving asks "This closes Wi-Fi Direct …", and Disconnect cuts the test. On either device, the helping one too (`route_close` is only ignored where the test runs).
- **MUST FIX: the helping device sends a file to a third device** during the test: `only()` checks only a test running on this device, not one it's helping with (`SpeedState.remote`, `Race.RemoteWith`).
- **If the test ends with the chat closed,** a winner that stays open waits for the 5 minutes of quiet.
- **Rule:** leaving during a test asks nothing; it goes on, with the line "The test goes on. The link closes when it's done." After it, with the chat still closed, the link closes and both go back to the router. The same on both devices. A file for another device waits until the test is over.
- **The device's row on the home screen** says it already, on both devices: "Speed test · nearly done", and the row fills. Now "Running a speed test · …", without the route badge meanwhile (there's no room for both). It must hold while the routes change: today it disappears after 30 s without a line from the other device. Confirmed by the user (26 Dec 04:26): the device that's being tested shows it on the row of the device that runs the test, phone and PC alike. It stays until the test's end is heard, or until the time the test itself said it needs is over plus 60 s, so a lost "ended" never leaves it there.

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
- **The pattern (user, 06:54): "It does not get back on the Wi-Fi right away, only if it's connecting via hotspot." Right, in every case in the log:**

| The P30 Pro was on | Way home |
|---|---|
| Wi-Fi Direct (every time) | none needed: it never left the router |
| Another phone's hotspot, 25 Dec 05:18 | 73 s |
| Another phone's hotspot, 25 Dec 05:36 | not in 2.5 min |
| Red Magic's hotspot, 25 Dec 05:43 | not in the 12 s until Quit |
| Red Magic's hotspot, 26 Dec 03:35 | 133 s, by hand |
| Red Magic's hotspot, 26 Dec 06:53 | 21.4 s, by hand: he tapped the router in the Wi-Fi settings (user, 07:00) |
| Dell's hotspot, four times | 1.5 s, 1.5 s, 2.8 s, once 97 s by hand |

  The Red Magic comes home in 1.5-4.5 s with the same code. So it's the P30 Pro (Android 10), mostly after a *phone's* hotspot. Why Android waits there isn't proven.
- **Velox spends its searches too early.** Android allows four in two minutes. Joining used two (0 and 5 s), coming home two more (0.5 and 5.5 s): so the ones at 10 and 30 s are always refused. Spread what's left (about 1, 8, 20 s). Don't expect a cure from it: the first two were allowed and didn't bring it home either.
- **After a phone's hotspot there's no proven case of it coming home by itself.** So the small Wi-Fi window saves him the way there, but he most likely still has to tap the router. Its line says so: "Tap Outlet-plus_5G to get back". Above all: **nothing may wait for the way home.** Messages go over Bluetooth, a file goes straight to Wi-Fi Direct (section 0).
- **Rejected (user, 03:45): skipping Hotspot in All routes when Wi-Fi Direct worked.** "The hotspot has shown variable results across other devices." He's right: with the realme the hotspot won (31.0/38.4 against 31.8/35.0), and here the two differ too. All routes keeps testing it.

**E. The Red Magic hosted on 149 instead of 36** in the hotspot part: it was asked 0.6 s before it was back on its own Wi-Fi ("internal error" twice). Wait until the host is home.

**F. A wrong accusation: "Your router isn't passing anything" (01:21-01:41, three times).** The P30 Pro's own Android refused Velox's call ("EPERM, not permitted"), just after Velox left the screen there. So probably not the router, but Huawei's limits for apps in the background. Say that instead when the other device reports it, once, with the way to allow it. To be proven: same place, P30 Pro with Velox on screen and off.

**G. Small:** the card says 27.8 s and "346 MB was already there" for a file that took 57 s in all: count the whole way (fits section 16). The Red Magic's log says channel 149 for the file's link, it was 36. "Expected 65.0 MB/s (guess)" right after a test: that's measured. "Takes about 1 minute": 3 min 34 s here, about 1 min 45 s without his wait and the P30 Pro's way home.

**H. Picks by hand, P30 Pro → Red Magic (06:51-06:53, both logs): passed, except the way home (D).**

| Picked | Link ready | File | Speed |
|---|---|---|---|
| Wi-Fi Direct | 1.5 s | 855 MB in 14.0 s | 61.0 MB/s |
| Hotspot (Red Magic, channel 36) | 9.4 s | 1.10 GB in 13.7 s | **80.5 MB/s** |

- The fastest file between these two so far. Most likely because the P30 Pro is off the router then and its radio does one thing only; at 03:35 the same hotspot was on channel 149 and gave 45.5 (E).
- **Auto must count the way there and back, not just MB/s.** With these numbers the hotspot wins from about 2 GB on, and with 21 s for the way home only from about 7 GB. Auto stays right to take Wi-Fi Direct. One file each: measure again before building on it.
- **Bug: the P30 Pro called the hotspot file "Wi-Fi Direct · joined as Wi-Fi", the Red Magic "Hotspot".** `Core.onDiscovered` saw the Red Magic on 192.168.49.x half a second before the hotspot was set up in Velox, took it for a Wi-Fi Direct link made by hand ("Found an open Wi-Fi Direct link") and `Proto.learn` kept that name. (Corrected 07:10: the speed itself was stored rightly as the hotspot's; only the name on the card and in the log was wrong.) Fix: not while a route is being set up, and the route that was picked gives the name.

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

