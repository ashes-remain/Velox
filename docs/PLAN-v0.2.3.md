# Velox v0.2.3: notes for the next build

The single source for v0.2.3. Started 23 Dec 2026 while testing v0.2.2-beta. **Status:** built 24 Dec 2026 and published as v0.2.3-beta. Nothing in it has run on the owner's devices yet: what the tests show goes into the next plan.

## Carried over from v0.2.2
- Before a test on a PC without a cable: ask whether to stay on Wi-Fi Direct if it wins.
- Back to the router after 5 idle minutes (section 25; was 10).
- Once per device: offer to clean up old saved hotspots.
- Numbered mirrored log lines.

## 1. Reviewer's three questions on v0.2.2 (23 Dec, 11:19), answered from the code
**Update integrity: partly.**
- Android: the system only installs an update signed with Velox's own key, so a changed Velox is refused. Every piece of a transfer also has a CRC32 (catches damage, not tampering). GitHub downloads use HTTPS and check the size.
- Gap (phone): after asking another device for Velox, the installer opens by itself for a file named "Velox….apk", with no look inside. A different app under that name would be offered as a new install (the user still has to accept). Fix: before opening the installer, check package name, signing certificate and a newer version; otherwise don't open it and say why.
- Gap (PC): the .exe comes only from GitHub over HTTPS, never from another device, but nothing checks it before it's started. Minimum: compare SHA-256 with the digest GitHub publishes. Full: sign the .exe in CI with a Velox key and check that signature in the app (also covers a swapped file on GitHub).

**Failed move: yes, back to the router with progress kept** (MidSwitch.answer / Answer: paused first, resumed after, only missing pieces are sent). Not yet tested with a deliberate failure. A PC without a cable has to rejoin its Wi-Fi first.

**Quit in the tray: yes, the whole process ends** (App.Quit → OnExit closes links and our hotspot, at most 12 s, then Environment.Exit; the Bluetooth beacon lives in the process). The same Quit ran in the take-over test and the old process ended; that machine had no Bluetooth.
- Gap: Quit on the PC during a transfer stops it at once, without asking (it can be continued later). The phone finishes first. Fix: "A transfer is running: [Finish, then quit] [Quit now]".

## 2. First 0.2.2 tests, RM11 ↔ S9 (log + photo, 23 Dec 11:22-11:30)
Tests 16 (all routes) and 17 (Wi-Fi Direct only), home router, channel 36.

| Route | RM11 → S9 | S9 → RM11 | Note |
|---|---|---|---|
| Router | 104 MB/s | 84.1 MB/s | the winner |
| Wi-Fi Direct, RM11 hosts (test 16) | 55.1 | 47.6 | channel 149, hopping |
| Wi-Fi Direct, RM11 hosts (test 17) | 71.6 | 71.6 | channel 36, no hopping |
| Wi-Fi Direct, S9 hosts | failed | failed | twice, 20 s each |
| Hotspot, S9 hosts | 6.0 | 9.7 | 2.4 GHz |
| Hotspot, RM11 hosts | not tried | not tried | see below |

Worked: the join pop-up stayed until joined (46 s, by hand); every old group was gone in 0.1-0.6 s; the self-check no longer saves a false "can't host", and got its yes at 11:28:38.

- **MUST: "joined the group but got no address" (RM11 joining the S9's group).** All three tries so far (22 Dec 09:58, 23 Dec 11:25 and 11:29) ended with "group formed: false" for the full wait: the RM11 never joined, so the message is wrong too. The other direction worked every time (address after 9.9-11.5 s). The RM11 did join the same S9 group as ordinary Wi-Fi in under a second (05:39). In 0.2.2 that way round is used only after "internal error", only over Bluetooth; `directThem` and `onJoinRequest` don't have it at all. Fix: no group after ~14 s → join as Wi-Fi right away, in every path; after two such failures the phone starts with Wi-Fi (same counter as `noteConnectError`). Say "Android never joined the group". Check whether the RM11 keeps its router next to it; if not, prefer RM11 as host.
- **MUST: "Waiting for … to join" stays on the other device.** `join_wait {on:false}` is sent once, exactly while the joining phone changes networks, so it's lost, and nothing else clears `remoteJoin` (its thread also keeps holding the test clock). Fix: clear it when a link with that device comes up, on its next test step, on test end / Stop / Skip on either side, and when a new test starts; repeat `on:true` every 3 s while waiting, and drop the card after 10 s without one. Same on the PC.
- **MUST: "Stop the test on …" stays after the test.** `test_end` is sent once with the connection down (test 16 ended 11:28:16, the devices were back at 11:28:18); the queued log lines arrived after it and set "a test is running" again, until its 30 s ran out. Fix: `test_end` goes through the same queue as the lines, after them; the final result and the "Done in" line also end it; lines that arrive late never start it. The result itself (`race_share`) was lost the same way: the S9 never logged "saved … test results" for test 16, so it has no result card and no records from it. Queue it too.
- **Hotspot, RM11 hosts: skipped without a try** ("no connection to Samsung…"). It was back on the router at 11:28:14 and gave up at 11:28:16: 6 s from the end of the last leg is too short after changing networks. Wait up to 20 s. This is the fast one (88 MB/s on 22 Dec).
- The self-check (11:24:25) ran into the start of test 16 and made groups during the router measurement. A test must stop or wait for it.
- "Same channel as the router (6): no hopping" was wrong: the RM11 had left the router, and the S9 (router on 36, hotspot on 6) was the one hopping. Use the host's router channel too.
- A Wi-Fi-Direct-only test shows Router and Hotspot as "next" on the other device. Show only the routes in the test.
- RM11 refuses channel 36 for a group ("internal error") at 11:22-11:26, accepts it from 11:28:37. Cause unknown. Log more around it: time on this Wi-Fi, country code, what ran before.
- Hotspot order and wording (user's question, 11:34): the fast hotspot first, a 2.4 GHz one last. A way that never ran says "not tried: the devices weren't connected yet", not "didn't work".
- **MUST: the S9's hotspot was on 2.4 GHz (channel 6) for no good reason** (user, 11:34). Velox skipped the S9's fast way, its 5 GHz group used as a hotspot, because "it just failed for Wi-Fi Direct" (`activateHotspot`, the `failedNow("direct:…")` filter). But what failed was the RM11's Wi-Fi Direct connect, not the S9's group; the RM11 joins that group fine as ordinary Wi-Fi (05:39). Fix: skip the group only when the host couldn't create it, not when the join failed.
- When Android's local hotspot is used after all: ask for 5 GHz. Android 16 (API 36) has a public call for it, `startLocalOnlyHotspotWithConfiguration` with `BAND_5GHZ` (needs compileSdk 36; both phones run Android 16). Ask for the router's channel first when it isn't a radar channel. Older Android, or a refusal: as today, labelled "2.4 GHz, slow".

## 3. RULE: a test you start tries everything (user, 23 Dec 11:36)
"No test should account for older tests. I'm doing a test to see if anything changed." Agreed. For every test started by hand, on phones and PC:
- Every route, every host and every way in is tried, whatever failed before: earlier tests, earlier steps of the same test, saved records. Remembered failures may change only the order, never leave something out.
- Memory a manual test must ignore: `failedNow` (3 min, group as hotspot and hotspot plans), `connectBroken` (Wi-Fi Direct connect gives errors: try it, then as Wi-Fi), the PC's remembered 5 GHz hotspot refusal (`hs5fail_`, 7 days), "skipped" or stale host records.
- Left out only when it can't exist right now, and the test says so: Wi-Fi off, Android too old, no Wi-Fi card, the PC already on that phone's own hotspot, not on the same router. Or when the user presses Skip.
- Its results replace the old records. If something that failed before works now, the old failure is forgotten.
- Memory stays for normal transfers and Velox's own background checks: there it saves the user from waiting for something that just failed.
- Cost: a dead end takes about 15-20 s each. Skip is always there, and a way fails as soon as Android says no, not at the end of its time.
- One short round on a very slow link (under 15 MB/s) stays: that's this test's own measurement, not a memory.
- Time (from the 22 and 23 Dec logs, phone to phone): router 77 s, each of the four Wi-Fi Direct / hotspot ways 35-60 s, so about 4-5 min when things work (3 min 45 s today, with ways missing), 6-7 min with many dead ends. **The 6-minute safety limit must go up to 10 min**, or the last way gets cut off. The user's own join time isn't counted. PC tests: about 1 min 40 s today, about 2-2.5 min after.
- **Agreed (user, 11:39): the same link is measured once.** Only when Velox can see it's the same: same host, joined as ordinary Wi-Fi both times, same channel, same test. The result shows for both ("Wi-Fi Direct joined as Wi-Fi: same link as this hotspot, measured once"). Any difference: measured again.
- Android's local hotspot is a fallback, tried only when the host's 5 GHz group doesn't work.
- Show "about N min left" during a test.

## 4. A faster deep test (user, 23 Dec 11:40): cut only what can't make a step fail
Every wait in the test was checked against the logs of 22 and 23 Dec. The user's own time at a pop-up is never touched.

**Cut**
- **Joining a Wi-Fi Direct group: tell Android the group's exact channel.** `joinP2p` builds its config without a frequency, so Android scans every channel: the S9 needs 9.9-11.5 s to join, and the RM11 never got there in 20 s (3 of 3). Android's docs for `setGroupOperatingFrequency`: a joining phone then scans only that frequency. We already get it (`p2p_ready.freq`); add `freq` to `p2p_join` and the QR. Expected: a few seconds. **It may also be the fix for the RM11 joining the S9's group (section 2)**; unproven, so the join-as-Wi-Fi fallback stays. If Android refuses the exact channel, once more without it.
- **Repeating the router's channel for a group:** 10 repeats after an "internal error" in the logs, none ever worked (4 s each). One repeat after 2 s instead of two after 4 s. Saves about 6 s each time it happens.
- ~~TDLS: stop early when it's slower~~ **Withdrawn (user, 11:43), see section 5.** TDLS always runs in full.
- **Warm-up round (not counted):** 3-4 s each way → 2 s each way, on phones and PC. If the speed is still climbing by more than 15% in the last second, one second more. A link that looks slow (under 15 MB/s) still gets its full round, because that one is the result.

**Kept, on purpose**
- The counted rounds (3 s each way, 8 → 16 → 16 → 8): shorter ones make the numbers jump, and the winner with them.
- 4 s after closing a group before making a new one: without it Android gives "internal error" and the group lands on channel 149.
- Up to 15 s for Wi-Fi to settle after a reconnect before the router is measured: earlier it gave fake low numbers.
- 3 s after switching TDLS on, the time a hotspot needs to open, the wait for the devices to find each other again (this one gets longer: 6 → 20 s).

**Expected (with section 6):** about 4-5 min → about 3 min 30 s; a phone and a PC about 2 min. Bad days gain the most.

## 5. TDLS against the router: the comparison isn't fair yet (user, 23 Dec 11:43)
The user: TDLS was faster before; the router had one high number and one low one. Checked, best stream count, MB/s:

| Test | Link | S9 → RM11 | RM11 → S9 | average |
|---|---|---|---|---|
| 22 Dec 09:56 | router (8) | 62.5 | 95.0 | 78.7 |
| | TDLS (16) | 83.7 | 105 | 94.3 |
| 23 Dec 11:24 | router (16) | 84.1 | 104 | 94.0 |
| | TDLS (16) | 66.9 | 80.0 | 73.4 |

One win each, so nothing may be cut on "TDLS is slower".
- **Bug: Velox never switches TDLS off before it measures the plain router.** When TDLS wins, or was used for a send, it's left on (`tryTdls`, `Tdls.before`).
- **Today's "router" result was very likely a direct link already.** Through a router on one channel every byte goes over the air twice, so two phones on 80 MHz Wi-Fi 6 (1200 Mbit/s at most) should reach roughly 50-60 MB/s. 104 MB/s fits a direct link. Also: this same router gives a phone and a PC only 18-24 MB/s, so even 22 Dec's 62.5 MB/s was probably (partly) direct. Not proven. Wi-Fi chips can start TDLS by themselves; Samsung phones are reported to do so.
- **Fix:** TDLS off on both phones (and a 3 s wait) before the router rounds; take turns (router, TDLS, TDLS, router) so a changing signal hits both alike; a plain router result well above what the link can relay is labelled "probably already direct". Switch TDLS off after a send or test too, unless it's the kept winner.
- Show both directions and the average for each, so the user can check the winner.
- TDLS rounds aren't cut until fair tests show a clear pattern.

## 6. DECISION: TDLS is simply on (user, 23 Dec 11:46-11:48). Replaces the fix in section 5
Why switch it off at all? Two people sending files are normally in the same room (within Bluetooth range); if they're far apart, Wi-Fi Direct and the hotspot suffer too. Close together, one hop beats two.
- Between two Android devices on the same router, TDLS is on by default for every transfer, with no test needed first, and it stays on afterwards. If the phones, the router or the distance don't allow it, the data goes through the router as usual.
- The test measures the router once, with TDLS on: that's what transfers use. No separate plain-router rounds. Saves about 40 s: the whole test about 3 min 30 s (3-4 min).
- Android never confirms that TDLS is really up. The number tells: near what a relay can reach (about half the link) = "through the router"; well above it = "direct". The result says which.
- Safety for far apart (same router, different rooms). Reworked after the user's question (11:50): many routers give under 15 MB/s, so a fixed speed would blame TDLS for a slow router. The rules:
  - Never when the two devices see each other over Bluetooth: they're close, TDLS isn't the problem.
  - Otherwise, a router transfer that stays slow (under 15 MB/s for ~15 s) gets one check, ~5 s without TDLS. At most once per transfer, so it can't go back and forth.
  - The plain router is kept only if it's more than 25% faster; otherwise TDLS goes back on and stays on.
  - The answer is remembered for this pair on this router: "no difference" or "TDLS better" → not checked again for 7 days. "Plain router better" → the next transfer starts that way, until Bluetooth sees them close again.
  - The transfer never pauses for it, and nothing is asked. One log line with both speeds.
- `tdls_<id>` (kept or not from old tests) is no longer used. PCs: unchanged.

## 7. PRINCIPLE: the plain router is the last resort (user, 23 Dec 11:52)
"We cannot trust routers." Agreed: for big transfers, data going through the router comes last, when Wi-Fi Direct and the hotspot fail or are slower. Then Velox makes the best of it (TDLS, best stream count).
- A fast route that measures slower than the router lost: Auto doesn't use it. In the results it says "slower than the router", not "failed" (failed = it didn't work).
- Not the same thing: **direct over the router's network (TDLS)** doesn't pass through the router, needs no setup and keeps the internet. It counts as a fast route.
- Still first choice on the plain router: small files (under 200 MB, setup takes longer than the transfer) and a PC on a cable when the numbers say so.
- **AGREED (user, 11:57):** two Android devices on the same router with no test yet → start at once with TDLS instead of setting up Wi-Fi Direct first (today from 200 MB). At 40 MB/s or more it stays; slower → the usual offer to move to Wi-Fi Direct or the hotspot.

- **AGREED (11:57): TDLS goes on when the chat opens**, if the two are on the router (Auto or chosen), and is asked for again when Send is pressed. By the time the files are picked it's up.

## 8. TDLS with a Windows PC (user, 23 Dec 11:57: "go really, really deep")
**Facts**
- Windows has no public call for TDLS. Microsoft's driver documentation leaves room for it "in the IHV component": the Wi-Fi maker's driver does it, or nobody does.
- TDLS needs only one side to ask; the other side's driver has to answer. Android can ask for any address on the network, a PC's too. **So Velox can try it from the phone, with no Windows code at all.** Never tried: Velox asks only for phones today.
- MediaTek MT7925 (the likely SuperX family, model to be confirmed): works on Linux since a fix in 2026, about 750 Mbit/s (94 MB/s) direct with a Samsung phone that started it by itself. Before the fix it dropped to 6 Mbit/s. MediaTek has its own TDLS code in its closed driver; whether the Windows driver answers isn't documented anywhere we found.
- Intel AC 8260 (Dell): not Wi-Fi Alliance certified for TDLS; driver out of support. **But (user, 24 Dec 00:02): all six Intel driver files on the Dell (Netwtw02, 04, 04, 06, 06, 08) contain the word TDLS**, so the driver knows it. Whether it's switched on and answers a phone isn't known: worth the test after all. Only matters while the Dell is on Wi-Fi: on a cable it has no Wi-Fi link to the router to shortcut.
- Windows 11's second Wi-Fi connection (dual-STA) keeps the primary's network company during roaming; the docs give apps no way to choose another network for it. Not a way out for now; log whether the PC has it.

**Plan**
1. Router test with a PC: the phone asks for TDLS towards the PC's address, 3 s wait, measure; next to one round without. Clearly above what this router gives (18-24 MB/s) = it works.
2. Works → on when the chat opens, as between phones. Doesn't → remembered per PC and driver version, tried again after a driver update.
3. **Guard:** a half-working driver can make it far slower (6 Mbit/s on Linux). In a transfer with a PC: speed falls under half of before within 5 s of switching it on → off at once.
4. Log: PC's Wi-Fi card, driver version, dual-STA yes/no.
5. If it doesn't work: the PC's hotspot while the phone stays on the router is the same idea and works today (22 Dec: 81-121 MB/s on the SuperX, both keep the internet). With "Router" chosen and a slow router, offer it. A cable on the PC removes one of the two hops.

**Dell, checked (24 Dec 00:05):** Intel Dual Band Wireless-AC 8260, driver 22.100.0.3 of 18-10-2021, the "06" family (IntelIHVRouter06.dll), so the driver in use is most likely one of the files with TDLS in it. Registry: 0 matches for TDLS, so no setting to read or switch; Velox can't turn it on there. Only the phone asking will show it.

**SuperX, checked (24 Dec 03:15):** the card is an RZ717 Wi-Fi 7 160 MHz (AMD's name for the MediaTek MT7925: the family guessed above is right), driver 26.40.3.70 of 24-09-2026. `findstr`: all three mtkwecx.sys copies contain TDLS, **including the one in use** (same folder, `mtkwecx.inf_amd64_bc497b03d2dd9bd0`, as the DLL `netsh` names). Registry: 0 matches, so no switch, like on the Dell. The driver knows TDLS; whether it answers a phone only the test shows. It's the same chip that fell to 6 Mbit/s on Linux before the fix, so the guard (point 3) is a must here.

## 9. The home rows show files and messages only (user, 23 Dec 12:07)
Seen: a device's row on the home screen said something about Wi-Fi Direct (the last speed test's result) while its badge said Router. That looks like a contradiction.
- The line under the name shows the latest **file or message**, never a speed test's result, on the phone and in the PC's device list. The result stays in the chat and the speed panel.
- A test's result doesn't count as unseen and doesn't make the row glow.
- **Questions (user, 12:08): only the ones that hold something up.** Shown: "Choose how to send" (the transfer waits), "Continue …?" (it's stopped), a join the test or transfer waits for ("Waiting for you to join …"). Not shown: "Switch to a faster route?", "Leave your router?", "Run a speed test?" (the transfer goes on; they stay in the chat).
- **A running test fills the row like a copy does**, on both devices, with "Speed test · about N min left". It vanishes the moment the test ends, is stopped or fails: no sweep, no leftover line. It must also vanish when the "test ended" message was lost (section 2).
- **Agreed (user, 12:11):** no glow during a test. Filling = something is running; glowing = something unseen, come and look.
- Nothing sent yet: "Online · Router", as now. The route is said in one place only: the badge.

## 10. Speed test results in the chat (user, 23 Dec 12:11, two screenshots)
Seen: the result card is one block of text; long device names repeat and wrap, so it reads like a paragraph. The user wants it like the speed test page: divided and organized per route, the host beside the route, the speed next to it.
- **CHOSEN (user, 12:19): A**, a section per route with a bar per direction, the host beside the route, FASTEST once. The bars give the whole picture before the numbers do.
- A way that failed shows its main reason right in the card, one line under its route ("S9 Ultra hosts: Red Magic couldn't join it"), in plain words. "Not tried" gets a dash, not a red cross. Tapping the card opens the details and the full log.
- The red "… failed" lines around a test's card in the chat go away.
- **CHOSEN (user, 12:22), a mix: only the latest test is open.** Every older test stays where it happened in the chat, shrunk to a small bubble: the winner's icon and name, both speeds, date and time, which routes. Tap: it opens in full, tap again: it shrinks. A new test shrinks the one before it.
- **"Compare with the last test"**, a bar at the bottom of the latest card. Opened: a white mark on every bar shows where the last test was, and the number beside it says the change (green up, ember down). Within 5% = "same" (tests vary that much by themselves). Not shown when there's nothing to compare.
  - Each route is compared with the last test that measured that route. A different host, or another Wi-Fi network then, is said in one line ("Red Magic hosted last time").
  - Only for looking: no test uses old results (rule in section 3).
- Both speeds always in the same order: this phone → the other first, then the other way. Same on the bubble, the card and the speed page. Same design on the PC.
- **Bug on the speed test page:** "both directions about 84.1 MB/s" while it was 104 and 84.1 (and 6.0 for 6.0 / 9.7): it shows the slower one as both. Show both directions. FASTEST must not replace the number.
- Shorter default names: use the device's own name from Android ("Galaxy Tab S9 Ultra") instead of "Samsung SM-X916B"; a name the user typed always wins.
- **Logs from the test's own card (user, 12:26).** The card's ⋮ menu, on phone and PC, gets the log items of the speed test page: "Both logs: this test", "Both logs: everything", "Copy this device's log", "Export history", then "Copy result" and "Delete".
  - "This test" is the test on that card, also when it's an old one (today's page only knows "latest test"): found by its number and time in both devices' logs. Logs already gone (kept about a day), or the other device away: the log saved with the card is used, and the message says so.
  - "60 s endurance" stays on the speed test page only: it starts a test, it isn't a log.
- **The compare bar remembers (user, 12:26).** Open it on one test and it's open on every test, in every chat, old ones and new ones, also after a restart; close it on any of them and it's closed everywhere. Per device (not synced). An old test opened from its bubble compares with the one before it. The first test has no bar.

## 11. Dell AIO, first start of 0.2.2 (user, 23 Dec 21:00, photo)
- **Windows' firewall pop-up came anyway**, with "Private" off and "Public" on, and Velox's own line said "Windows is blocking Velox" at the same time. The release notes promised no pop-up. To check in the log: the `[firewall]` line at start ("Velox's rule: yes/no").
  - Likely cause: `fw_asked` is kept from an older version, so 0.2.2 never asked for its rule again and started listening without it. Fix: when the rule is missing, ask once per version, not once ever.
  - If the log says the rule was there: a port rule doesn't stop the pop-up on Windows 10. Then add a program rule for the exe too (same admin question).
- While Windows' pop-up is open, its temporary block rule makes Velox say "blocked". Check again every few seconds while the line shows, so it goes away by itself after "Allow access".
- The speed test with the RM11 found no working route in that state. Not a route problem: test again after the fix.
- **Confirmed by the log (21:00-21:03):** "Velox's rule: no · blocked: yes · rows of single versions: 15"; `fw_asked` came from 0.1.25, which also asked only once. After [Fix]: rule yes, blocked no, all 15 old rows gone. [Fix] works.

## 12. Dell AIO ↔ RM11, test 4, all routes (user, 23 Dec 21:08, both logs), 1 min 35 s

| Route | Dell → RM11 | RM11 → Dell | Note |
|---|---|---|---|
| Router | 11.8 MB/s | 11.3 MB/s | the Dell is on a 100 Mbit/s cable: 12.5 MB/s at most |
| Wi-Fi Direct (RM11 hosts) | 66.3 | 56.8 | channel 36; 22 Dec: 58.7 / 34.5. The PC joined in 1.9 s and kept its internet over the cable |
| PC hotspot | 5-7 both ways | | 2.4 GHz, channel 11; the phone hopped between 36 and 11 |

- **MUST: Velox's own Wi-Fi lock may blind the phone while it looks for a hotspot (one suspect of three, not proven).** Android's docs for the low-latency Wi-Fi lock: active while the app is on screen, "frequency of Wi-Fi scanning may be reduced", and throughput may be reduced. Velox holds it whenever it's on screen. In every log so far with Velox on screen, Android accepted the scans and still gave a list 1 to 12 minutes old (518 s here). The user had to switch Wi-Fi off and on to see the network.
  - Fix: let go of the lock before every search or join (hotspot, local hotspot, Wi-Fi Direct), take it back once connected. Not proven yet; the log then says the list's age before and after.
  - The same lock may explain the RM11 never finding the S9's group and the S9's 10 s joins (section 2, section 4). Same fix, same check.
  - Speed: compare a transfer with and without the lock before deciding to keep it at all. High-performance mode is the same lock since Android 14.
- **MUST: the quiet try never asks Android when the network isn't in that old list** (`joinPatiently`: only when seen, or approved before). So here nothing was tried in the 10 quiet seconds. Android's own request searches by itself: ask always when Velox is on screen; the list only decides the wording.
- The pop-up did its job: name, password, waited, closed by itself. Add one line when the network isn't in the list after ~10 s: "Not in the list? Turn Wi-Fi off and on once."
- **5 GHz wasn't even tried on the Dell** ("5 GHz failed here lately"): the 7-day memory. Covered by section 3. Also: after Wi-Fi Direct, Velox put the Dell's Wi-Fi back on the router though it wasn't on it before the test (it's on a cable), so its one radio was busy on channel 36 while hosting on 11. Only go back to Wi-Fi if the PC was on Wi-Fi before; on a cable, keep the radio free for the hotspot, then try 5 GHz.
- **"Why not the other way round?" (user):** with a PC the phone's side is Wi-Fi Direct: the RM11 hosts a 5 GHz group and the PC joins it as an ordinary network. That is the phone's hotspot. Show it: the host beside every route on PC tests too, and one line under Hotspot: "Red Magic as host: same link as Wi-Fi Direct, measured once".
- The cable hint is easy to miss in the log. Put it in the result card under Router: "Slow cable: 100 Mbit/s".
- **Correction (user, 21:15):** the network was missing in the Red Magic's own Wi-Fi settings too, until Wi-Fi was switched off and on. By Android's docs the lock isn't active once Velox is off screen, so the lock alone doesn't explain it. Suspects: (1) the lock's after-effect: the list was already 518 s old and the user was in Settings only ~20 s; (2) the Dell's one radio was on the router's channel 36 and hosting on 11 at once, so the phone could miss it; (3) the Red Magic refreshes its list slowly by itself.
  - Test given to the user: Velox quit on the phone, the Dell's hotspot on by hand, wait up to 30 s in Wi-Fi settings; then the same right after having Velox on screen.

## 13. MUST: make the phone search properly when it joins a hotspot (user, 23 Dec 21:23)
The user's view: both. The Red Magic is slow to notice new networks, and Velox's lock tells it to scan even less. Fixing this may solve the old problem of never joining by itself. In this order, for every join (PC hotspot, phone hotspot, a group joined as Wi-Fi, Wi-Fi Direct):
1. **Let go of the Wi-Fi lock first**, before the hotspot is even up; take it back once the link is measured or a transfer starts.
2. **Ask Android to join at once**, also when the network isn't in the list. Android then searches for that one network by itself, again and again, and that doesn't count against Velox's scan limit.
3. **Use our own scans wisely.** Android allows an app on screen 4 scans in 2 minutes; today 3 are gone in the first 6 s, before the hotspot can be seen. New: the first one when the other device says "the hotspot is up", then at about 5, 15 and 30 s. A scan counts only if the list really got newer.
4. **The hotspot's side:** a PC on a cable keeps its Wi-Fi off the router while hosting, so its one radio stays on the hotspot's channel and is easier to find.
5. Still nothing after 5 s (user, 24 Dec, section 28; was 10): the pop-up as now, with "Not in the list? Turn Wi-Fi off and on once."
6. **Log for the proof:** lock on/off, age of the list before and after each scan, seconds until the network was first seen, and who joined it (Velox or by hand).

## 14. The PC after test 4 (user, photo, 23 Dec 21:24)
- **"Waiting for Eyad RM11 to join…" still there 15 minutes after the test.** The same fault as on the S9 (section 2, MUST): cleared by one message only, sent while the phone changes networks. Two more things on the PC:
  - `join_skip` from the phone empties the state but never tells the window (`Node.cs`, no `Changed`): even Skip on the phone leaves the bar standing. This is probably the user's "or even I skip that step because it stayed" of this morning.
  - While the bar stands, its thread holds the test clock, so the next test's safety limit doesn't work.
  - The PC knew better: "Joined. Measuring…", the hotspot result and "Fastest route" all arrived. Any of these from that device must clear the bar. Safety net on both platforms: no "still waiting" signal for 10 s = gone.
- **"No test with this device yet. Press Test."** shown right after a finished test, next to "Fastest route: Wi-Fi Direct". The panel belongs to the open chat; with no chat open it keeps that text. Fix: no chat open → show the latest test, with the device's name; never "no test" when there was one.
- Old text: "Quick race over every route (at most 90 s)". Replace: "Tests every route. Takes about 2 minutes."
- **Again on the SuperX (user, 24 Dec 04:32), third time:** "Waiting for Eyad RM11 to join SuperX_HS… (no countdown)" still there 10 min after the join, with the test finished and its result on the same screen. The "joined" message got lost while the phone changed networks (section 2). So don't rely on it alone: the line also goes when the other device is on the hotspot, when any result or test end arrives, and when a new test or transfer starts.

## 15. Updating: never download the same version twice, and show the progress (user, 23 Dec 21:28)
Seen: the phone downloads the update, Android blocks installing, the user allows it, taps again, and it downloads all over as "… (1)". In this morning's log: 0.2.2 downloaded at 11:21:54 and again at 11:22:40 (by 0.2.1). 0.2.2 is half fixed: same file name, and it remembers the file, but only until Velox is closed. The PC downloads again every time.
- **Phone and PC: look for the file first.** Already there, complete and right → no download: "Velox 0.2.3 is downloaded", button [Install now] (PC: [Restart into it]). Right means: full size, same version, signed with Velox's key on the phone (section 1), GitHub's SHA-256 on the PC (section 1). Also true after closing Velox. An unfinished `.part` file continues where it stopped, or starts again if GitHub's file differs. Never "(1)".
- **Phone: ask for the permission while it downloads**, not after. When the user comes back to Velox with it allowed, the installer opens by itself: no second tap. A copy received from another device counts as downloaded too.
- **A real progress bar** in the update card under the button, on both: percent, size ("41 of 74 MB"), speed, and ✕ to cancel. Nothing in the background without it. Also in the PC's taskbar icon.
- **Then the next step in plain words, in the same place:**
  - PC: "Downloaded. Velox closes and opens again as 0.2.3. Your chats and settings stay." [Restart now] [Later]. If a transfer or test runs: after it ends. If it can't start by itself: the steps by hand (close this one, open this file) and [Show the file].
  - Phone: "Downloaded. Tap Install when Android asks." If blocked: "Allow Velox to install apps", [Open the setting].
- **AGREED (user, 21:31):** once the new version runs, offer to delete the old Velox downloads (the Dell had rows of 15 old versions). Only files Velox downloaded itself, never the running one.
- Note: 0.2.2 → 0.2.3 still uses 0.2.2's updater. The new one shows from 0.2.3 on.

## 16. Moving to Wi-Fi Direct by itself when nobody loses internet (user, 23 Dec 21:39)
The user's idea: a big transfer is slow on the router and Wi-Fi Direct is known to be faster → if both devices keep their internet, switch without asking; if it fails, back to the router "like nothing happened". Agreed; today Velox always asks.
**When (all of these)**
- Route on Auto. A route picked by hand still gets the question (Manual always wins). **Confirmed by the user, 21:42: "the golden rule of the manual stays golden".**
- Both keep their internet: phone ↔ phone (Wi-Fi Direct runs next to their Wi-Fi); a phone and a PC on a cable. A PC on Wi-Fi only goes offline → it asks, as now.
- No Android or Windows pop-up is needed. If one would be (joining as ordinary Wi-Fi for the first time) → ask instead.
- Same speed rule as the question today: under 40 MB/s for about 10 s, Wi-Fi Direct with this device measured clearly faster (25 % or more), at least 30 s of transfer left. No fixed 15 MB/s: a 25 MB/s router with a 60 MB/s Wi-Fi Direct gains too.
**How**
1. **The transfer keeps running on the router while Wi-Fi Direct is set up next to it.** Today it's paused first and stands still for the whole setup (about 4 s to a PC, 11 s and more between phones).
2. Link up and answering → a short data check → then the pieces go over it (a pause of about a second).
3. Setup fails → the transfer never stopped; one log line, nothing in the chat.
4. After ~10 s: slower than the router was → back to the router, once (section 16d).
5. One automatic try per transfer. After that only the question, by today's rules. So no going back and forth.
6. The card says it: "Moved to Wi-Fi Direct · 12 → 58 MB/s", with [Back to the router]; pressing that counts as a pick by hand.
7. When the transfer ends the link closes after the usual idle time and Auto goes on.
- The question (PC on Wi-Fi, hand-picked route) uses the same way: set up first, then move.
- Best case: the Dell on its 100 Mbit/s cable: 12 → 57-66 MB/s, and it keeps its internet.

### 16b. The hole in that rule, found by the user (21:42), and the way out
As written it could almost never happen: on Auto, a known faster Wi-Fi Direct is used from the start, so the transfer is never slow on the router; without a record the rule didn't apply; on a hand-picked router it asks. It would only have helped after a failed or dropped Wi-Fi Direct.
**So on Auto it becomes the normal way to start (when nobody loses internet, 200 MB or more):**
1. The transfer **starts at once over the router** (between phones with TDLS on), no waiting for a link.
2. Next to it, Velox sets up the fastest known route; with no record, Wi-Fi Direct. Not when the router (or TDLS) already runs at 40 MB/s or more.
3. Ready and answering → the transfer moves, and the 10-second check decides whether it stays. That check also is the measurement for a pair that was never tested: no speed test needed first.
4. Not ready → it simply goes on over the router.
- Same with a route that drops halfway: on over the router, one try to get the fast one back.
- PC on Wi-Fi only: as today (it has to leave the router to join, so nothing can run next to it).
- **To test:** route on Auto, no results deleted, send 1 GB or more. The card starts with "Router" and a few seconds later says "Moved to Wi-Fi Direct · 12 → 58 MB/s". The log gets: started on the router, link ready after … s, moved, speed before and after.

### 16c. Router picked by hand: Velox only asks (user, 21:44-21:47)
Considered: moving big files (over 200 MB) by itself even with Router picked by hand. **Decided: no.** Router means router; the automatic move is for Auto only.
- A big transfer that is slow there (the rule of section 16) gets one question in the chat: **[Move this one]** (only this transfer; the pick stays Router), **[Use Auto from now on]** (moves it and sets Auto, on both devices), **[Keep the router]** (not asked again during this transfer; replaces "asks again after 2 minutes").
- After "Move this one" the files go on over the router until the new link works (section 16). When the transfer ends: back to Router.
- Same for any other route picked by hand.

### 16d. Moved by itself, and Wi-Fi Direct turns out slower (user, 21:53)
- **The check:** the router's speed over the last ~10 s before the move against Wi-Fi Direct's from second 3 to 13 (the first 3 s are speeding up). **Any gain → it stays (user, 21:55: "even if it's 5 megabytes more")**, as long as nobody loses internet. Only below the router's speed → back to the router. No 10 % margin.
- **Going back is quick** (about a second): the router link was never closed. Pieces already sent stay sent. Then Wi-Fi Direct is closed, so the radio doesn't hop and the battery rests.
- **It says so, in one line on the card:** "Back on the router: Wi-Fi Direct was slower here (9 against 12 MB/s)".
- **It learns:** the next transfer with this device on this network starts and stays on the router. Forgotten after 24 h, on another network or channel, or when a test the user starts says otherwise (the user's rule in section 3: a manual test always replaces it).
- **Good at first, bad later** (someone walks away): under the router's earlier speed for 15 s in a row → back to the router, once. A dip of a few seconds doesn't count.
- After going back, no more moves by itself in that transfer. At most two moves in total: there and back.

## 17. The ⋮ menu on text messages too (user, photo, 23 Dec 23:53)
Agreed for v0.2.0: "⋮ menu on every chat item". On the PC only file cards and speed tests got it; text messages never did, only a right-click / long-press menu (Copy, Copy all, Delete). It didn't disappear, it was missed.
- Put the same ⋮ on every message bubble, on the PC and on the phone, sent and received, in the same corner as on the cards. Always visible, no hovering: the Dell and the SuperX have touch screens.
- Items: Copy, Delete (this device). Long press and right-click: see below.
- The menu opens beside the bubble, not on top of its text (in the photo it covers the message).
- **Copying a piece of a message (user, 23:55, said before): where you press decides.**
  - **On a word:** only that word is highlighted, never the whole message, with a small bar: Copy · Copy all. Drag to take more. Finger: long press, with two handles to pull. Mouse: right-click or double-click on the word, or drag as now.
  - **On an empty place in the bubble** (or ⋮): the menu for the whole message: Copy all, Delete.
  - Now on the PC: dragging with a mouse works, but a long press by finger anywhere opens the whole-message menu with a grey Copy, so with a finger no part can be taken at all. The phone already selects a word by long press; its quick tap on the words opens the whole-message menu: that moves to the empty place and ⋮.
  - WPF has no finger handles of its own: draw them (ember, big enough for a finger). A selection stays until a tap elsewhere.
- **Bug: line breaks get lost when a message is copied on the PC (24 Dec 00:02).** Three commands sent from the phone arrived as three lines, but pasted into Command Prompt as one ("driversreg query"). Text from a phone ends its lines with LF only; Command Prompt and some older programs drop that. Copy, Copy all, Ctrl+C and every "Copy log" must put CR+LF on the clipboard.

## 18. SuperX ↔ Dell on 0.2.2, tests 10 and 11 (user, 24 Dec 03:08-03:11, both logs)

| Test | Route | SuperX → Dell | Dell → SuperX | Note |
|---|---|---|---|---|
| 10, all routes | Router | 13.8 MB/s | 14.0 MB/s | the Dell on its cable; see "too good" below |
| 10 | SuperX hotspot | failed | failed | "no address on the hotspot" |
| 11, hotspot only | SuperX hotspot | 57.2 | 36.3 | 5 GHz, joined in 2.5 s. First working fast route between two PCs |

Also good: the SuperX updated 0.2.1 → 0.2.2 by itself, firewall rule yes / blocked no, the result arrived over the hotspot before the Dell left it.

- **MUST, found in the code: a real transfer between two PCs over the hotspot fails most of the time, though the test works.** Confirmed 24 Dec 03:31-03:34: 4 of 6 tries failed exactly this way (section 20). The Dell's log: "on Velox-SuperX_HS after 2.5 s as" and then nothing. `PcPc.OnJoin` takes its own address from `Lan.All()`, which keeps its list for 5 s, so right after joining it's still the old list and the address is empty. A test doesn't need it. For a send the address is reported as empty, `PcPc.Up` takes that as "couldn't join", closes the hotspot and sends over the router.
  - Fix: `WaitForIp` returns the address it found; clear the `Lan` cache whenever the network changes and after every join/leave (other users of the old list: `BestLocalFor`, `HasCable`, `ForPeers`). `Up` also falls back to the address the other PC connects from.
  - To test: Dell ↔ SuperX, Hotspot picked, 1 GB each way. The log must show the address.
- **MUST: test 10 failed on one missing address and was never tried again.** The Dell was on the hotspot but got only 169.254.x.x (Windows' made-up address when nobody hands one out). The same steps worked 2.5 min later. Suspect, not proven: the SuperX's address service wasn't ready yet on the hotspot's first start; the Dell was told to join about 1 s after it started.
  - Host: tell the other PC to join only once 192.168.137.1 is there and something listens on UDP 67 (max 5 s, then go on), and log how long it took.
  - Joining PC: only 169.254 after ~6 s → disconnect and join once more (that asks for an address again, no admin needed). Not 12 s and then give up.
  - Same for a PC joining a phone's Wi-Fi Direct group (`WaitForIp` is shared).
- **The router result is too good to be true:** a 100 Mbit/s cable can't give more than 12.5 MB/s, the log says 13.8/14.0 (11.8/11.3 with the RM11 six hours earlier). Either the cable's link speed changed, or our counting: each stream is timed from its own first byte, all bytes are added up and divided by the longest single time, so streams that start or end at different moments make it too high. This can lift every slow result.
  - Fix: one clock for all streams, first byte of any to last byte of any, both directions, phone too.
  - The "impossible result" check ignores cables: use the cable's speed of either PC as the limit.
  - PC ↔ PC tests don't log the link: add band, channel, Wi-Fi/cable speed of both, and the "slow cable" hint, as in tests with a phone.
- **Only one host was tried.** By the rule in section 3 a manual test between two PCs tries both: SuperX hosts, then Dell hosts (rows with the host chip).
- "Wi-Fi Direct: didn't work (not between two PCs yet)": it wasn't tried, so not a failure and no red cross. Leave the row out between two PCs.
- Still to test on the SuperX: with the RM11 (all routes, a big file, "Leave your router").

## 19. SuperX ↔ Dell without the cable, test 12 (user, 24 Dec 03:21, both logs), about 50 s

| Route | SuperX → Dell | Dell → SuperX | Note |
|---|---|---|---|
| Router, both on Wi-Fi | 22.4 MB/s | 21.3 MB/s | as always on this router with PCs |
| SuperX hotspot | 48.4 | 32.9 | joined in 1.3 s; test 11 gave 57.2 / 36.3 |

- The hard case works: with no second connection the Dell left the router, joined, measured, sent its result over the hotspot, and was back on Outlet-plus_5G 1.5 s after leaving. Both PCs show the same numbers.
- These are speed tests. No real file between the PCs over the hotspot yet (section 18).
- **Bluetooth beacon on the Dell: "Waiting (ResourceInUse)" (noticed by the user).** (Later log: 8 min 25 s without a signal, 03:22:10-03:30:35, restarted by us every 60 s; then "Started", and 30 s later the next network hop stopped it again.) Windows has no free slot on the Bluetooth chip to send Velox's signal. While it waits, the Dell can't be found over Bluetooth (it still sees others). Never "Started" again before the end of the log: 20 s waiting on the hotspot, then again after coming back. At the first start on 23 Dec it took 16 s. The SuperX starts at once.
  - **Partly our own doing, in the code (`Beacon.Advertise`):** the packet holds a "on a router" bit, so every hop off and back onto the router stops the beacon and makes a new one, twice per test. The new one starts right after `Stop()`, without waiting until the old one is gone. With the cable in, the bit never changed: that's why it never showed.
  - Also ours: the small Bluetooth service (`StartGatt`) sends its own signal next to the beacon and is started first. On an older chip with few slots the two may compete. Suspect, not proven; another app or Windows itself can hold it too.
  - Fix: no new beacon during a test, a join or a transfer, and only once the change has lasted 30 s; wait for "Stopped" (max 3 s) before starting the new one; beacon first, service second; still waiting after 15 s → pause the service's signal and try again, log which one freed it.
  - Settings line in plain words: "Bluetooth: busy, trying again" instead of only "waiting".
- **"didn't answer a quick check"** on both sides while the Dell was changing networks: expected then, so don't log it during a join or for 10 s after one.
- "Wi-Fi Direct: didn't work" again for a route that wasn't tried: section 18.

## 20. First real file between two PCs over the hotspot (user, 24 Dec 03:31-03:36, both logs + photo)

**It works: 2 files, 4.91 GB, SuperX → Dell, 52.8 MB/s, 1 min 29 s, dates 2/2 kept, went on from the 526 MB that was already there.** More than twice this router (22.4). But it took six tries and a restart of Velox on both PCs:

| Try | On the Dell | On the SuperX |
|---|---|---|
| 03:31:02 | on the hotspot after 1.3 s, address empty | "couldn't join (failed); sending over the router" |
| 03:31:34 | on it after 0.6 s, address empty | same |
| 03:31:42 | only a 169.254 address | "no address on the hotspot" |
| 03:32:12 | on it after 1.2 s, address empty | "couldn't join (failed)"; the Dell stayed on the hotspot |
| 03:34:30 (both restarted) | on it after 0.6 s, address empty | "couldn't join (failed)" |
| 03:34:43 | still on it, 0.1 s, 192.168.137.54 | works |

The user saw it at once: "the Dell was actually connected to the hotspot … something on our end that does not read properly." The last try worked because the Dell had never left, so the old list already held the right address.

- **MUST 1: the empty address** (section 18, first point). Never report "joined" with an empty address, and the host never treats that as "couldn't join": it looks at who is on its hotspot (the connection's own address) and knocks there first.
- **RULE (user, 24 Dec 03:41): the file comes first.** "The golden rule here, even more than the manual, is the file needs to be transferred." A route picked by hand that **fails** → the file goes on over the router at once, no question that stops it. So PC ↔ PC already does the right thing (`PcPc.Prepare` returns false → router); this was first noted here as a bug, it isn't one.
  - Manual still wins while the picked route **works**: Velox never leaves it for speed, it only asks (section 16c unchanged).
  - Never silent: one line on the card, "Hotspot didn't work (reason) · sending over the router", with [Try Hotspot again]. The file keeps moving meanwhile. The pick stays Hotspot for the next transfer.
  - No shared router either: then there's nothing to fall back on → wait and ask, as now.
  - The full order, phones too: section 21.
- **MUST 2: closing and opening the hotspot overlap.** Third try: the clean-up of the second one ("name put back" 03:31:45.8) ran in the middle of the new start, so the hotspot changed under the Dell's feet. One lock around start, stop and rename; a new start waits for the old stop, or keeps the running hotspot when it's needed again within 30 s.
- **MUST 3: the Dell was left behind on the hotspot** after the fourth try (no "Left SuperX's hotspot" until Velox was restarted 2 min later). The "leave" message was sent once and got lost. Send it until it's confirmed; the joined PC also goes home by itself when the host hasn't used the link for 60 s.
- **While the Dell hops, the running file stands still** ("nothing from SuperX for 10 s", twice). Fewer hops once 1-3 are fixed; a route that failed isn't tried again within the same transfer unless the user asks.
- Wrong text on the other PC: the Dell shows "SuperX: Now on **this PC's** hotspot (Dell AIO joined)". Mirrored lines must name the host: "Now on SuperX's hotspot".
- The reason "(failed)" says nothing. Every failure carries its real reason.

## 21. RULE: what happens when a picked route fails (user, 24 Dec 03:43). Phones and PCs alike
Replaces the v0.2 rule "ask when a picked route can't be set up": with a failure there's nothing to choose, the file has to get there. A question is only for speed (the picked route works, another is faster: section 16c).
1. The picked route: **two tries.**
2. Then **the fastest other route Velox knows** (Wi-Fi Direct before the router).
3. Then **the router.**
- The log and the card say what happened, why, and what the user can do about it. The pick stays, and is tried again with the next transfer or with [Try again].

**Details, all agreed by the user (24 Dec 03:46-03:48):**
- **The file moves from the first second:** where the devices can hold both links, it runs over the router while steps 1 and 2 are tried next to it (section 16). Where they can't (a PC on Wi-Fi only has to leave the router to join), the tries come first, one after the other.
- **The second try is a different try:** leave, wait for the old link to close, join afresh. No second try when it can't help (no Wi-Fi card, Wi-Fi off and not allowed to turn on, the user pressed Skip).
- **Step 2 and the internet (user: "in most cases Wi-Fi Direct doesn't cost it; the hotspot would be the problem").** Right between phones. It depends on the pair, not on the route's name, so Velox decides by what it does to *these* devices:

  | Pair | Wi-Fi Direct | Hotspot |
  |---|---|---|
  | Phone and phone | both keep it | can cost it: some phones drop their Wi-Fi while hosting (Samsung A15), the joining phone may leave the router |
  | Phone and PC on a cable | both keep it | both keep it |
  | Phone and PC on Wi-Fi only | **the PC is offline** (one Wi-Fi card, it has to leave the router) | the PC keeps it and shares it with the phone |
  | PC and PC | doesn't exist yet | the host keeps it and shares it |

  - Nobody loses the internet → Velox takes it by itself. Someone would → the router carries the file, and the faster route is offered as a question (it's only about speed then).
- **Under 200 MB: skip step 2**, the router is done before the other link is up.
- **Between two PCs** there's no Wi-Fi Direct yet: step 2 is the other PC hosting, only when it's known to beat the router.
- **One round per transfer**, also when a route drops halfway: it goes on where it stopped, and doesn't jump again unless the user asks.
- **Why (user, 03:48):** nobody should be stuck deciding while the seconds go by and nothing moves. So no question ever holds the file: while it's open, the file goes on over the router; no answer = it stays there. Only exception: no shared router, nothing to fall back on.

## 22. Picking Router on the PC that joined: a minute late (user, 24 Dec 03:51, both logs + code)
The user picked Router on the Dell while it was on the SuperX's hotspot; nothing happened for a long time, then it moved. Log: network change 03:50:58.2, back on Outlet-plus_5G 03:50:59.8. So the move takes 1.5 s; the wait came before it.
- **MUST, cause in the code:** `PcPc.SetManual` closes the link only when `p.ActiveRoute == "hotspot"`, but the joining PC never sets that (only `_joined`). The pick then only reaches the other PC as a line of text (`OnRouteState` stores it, does nothing). The hosting PC's idle watcher (`PcPc.Watch`) stops seeing "picked by hand" and closes the link 60 s later. So about a minute, every time.
- **Confirmed by the user (03:53):** Windows' own Wi-Fi settings on the Dell showed the SuperX's hotspot the whole time too. So Velox's display was right and stays as it is; only the leaving came late.
- Fix: the joining PC keeps the route like the host does (`ActiveRoute`, `LinkHow = "pc_joined"`); a pick on either PC acts at once on both: Router → the joined PC leaves right away and tells the host. Target: under 3 s. A transfer that's running goes on over the new route.
- Show it at once: "Moving to the router…" under the name, from the click until it's there.
- The pick itself isn't in the log (`p.Add` only writes to the chat). Log every pick: route, on which device, when.
- **Close the hotspot at once too (user's idea, 03:54):** when Router is picked, the hosting PC closes Velox's hotspot right away, not after 60 s. A joined PC then has to go home even if the "leave" message was lost (section 20, third MUST).
  - Both together, not one instead of the other: the joined PC leaves by itself (1.5 s in the log), says so, and the host closes then, or after 3 s without an answer. Only closing would leave the way home to Windows: slower, and it only goes back by itself if that network is set to connect automatically.
  - **DECIDED, kept simple (user, 04:11: 5 GHz is the most important thing, the naming comes next; no pile of special cases).** Two rules, no questions:
    1. **Always 5 GHz when the PC can do it (first priority).** Also for a hotspot the user turned on himself: "many users will just start the hotspot and they have no idea what they have started", see a low speed and blame Velox. Velox moves it to 5 GHz (does so today: keep it, make it reliable), with one line: "Your hotspot was on 2.4 GHz: moved to 5 GHz". If 5 GHz doesn't start: back to how it was, and the card says why it's slow: "Hotspot on 2.4 GHz (slow)".
    2. **The name says whose it is (second priority).** "Velox-…" → Velox closes it after the transfer or test, or at the next start after a crash. Any other name → left on, name and password untouched. Replaces `hs_ours` and `_reused`, so it's less code than now, not more. If it turns out to be more work than that: leave the naming as it is.
  - Needed for rule 2: the name changes only while the hotspot is off (tonight it was changed back while running).
  - Phones need nothing extra: Velox's groups are already named "DIRECT-vx-…", its local hotspot ends with the app.
- **Correction: tonight's hotspot was most likely Velox's own, not turned on by hand.** The overlap in section 20 (third try) also wiped Velox's note "this one is ours" (`hs_ours`, `_mgr`). From then on it took its own hotspot for the user's ("already on") and never closed it. The user saw it close by itself about 1 minute after the Dell had left (03:56). Not explained: Windows' own idle switch-off is said to take 5 minutes, and Velox doesn't close a hotspot it takes for the user's. Log every change of the hotspot's state (on/off, number of devices), whoever does it. The one lock from section 20 fixes this as well; ownership is by name from now on (rule above).

**"Both logs" on the PC makes a file but copies nothing (user, 03:51).** It's meant to do both, like the phone. `BothLogs` tries the clipboard once, ignores a failure (Windows refuses when another program holds it for a moment) and says "saved and copied" anyway.
- Fix: one helper for every copy in the PC app: try for up to 1 s, read it back, CR+LF (section 17), and only then say "copied"; otherwise "Couldn't copy: [Copy again]". `OnCopyLog`, `OnCopyAll` and the message menu use it too.
- Don't open Explorer by itself (it jumps in front): the line gets [Copy again] [Show the file].

## 23. RM11 ↔ SuperX, test 13, all routes (user, 24 Dec 04:18-04:22, both logs), about 4 min

| Route | RM11 → SuperX | SuperX → RM11 | Note |
|---|---|---|---|
| Router | 20.9 MB/s | 22.8 MB/s | |
| Wi-Fi Direct (RM11 hosts) | 56.7 | 75.0 | channel 36; the SuperX's own hotspot was on at the same time; back on the router 1.7 s after |
| SuperX hotspot | **97.1** | **106** | channel 36, the phone fully on it. Fastest tonight; record so far 22 Dec: 80.7 / 121 |

**What went wrong before it worked**
- 04:19:23 the phone sees SuperX_HS and asks Android to join. 04:20:23 the phone says "No result from SuperX in time". 04:20:38 the pop-up with name and password. 04:22:24 joined by hand, measured, done.
- **MUST: the phone called a test failed that was still running.** `SpeedState.startTest` (tests with a PC) gives up after 60 s without a new line and never asks `Routes.waitingForUser()`; the join went on behind it and the PC waited properly ("no countdown"). The user thought the test was over. Same clock rule as everywhere else: it stands still while someone is asked to join. And a test that is over must really be over, a test that runs must look like it.
- **MUST: the pop-up came after 75 s instead of 10.** The quiet 10 s stand still while Android's own question is on screen, but the check is only "Velox isn't in front" (`dialogUp`), so the time the user spent in Wi-Fi settings counted as that too. Fix: hold the clock 15 s at most in total; as soon as the user leaves Velox during a join, or comes back without being joined, show the pop-up.
- **The wrong password trap (user):** the hotspot had the user's own name, so he used the password he remembered, and it failed. He had to forget the network on the phone and type the one from Velox. The pop-up came too late to tell him.
  - With the name "Velox-…" the phone has no old password for it: one more reason for the naming rule (section 22).
  - For a user's own hotspot: the password in the pop-up at once, with [Copy], and one line: "Doesn't connect? Your phone may have an old password: forget SuperX_HS, then use this one."
- **Why no "Velox-" name:** the SuperX's hotspot was already on when the test began, so Velox used it as it was.
- **The ghost hotspot (user, 04:25): he didn't turn it on, all chats were on Router, and Windows' settings page showed it OFF.** What we know:
  - It really was on: Windows told Velox "on" (04:18:25), its address 192.168.137.1 was there, the phone saw SuperX_HS on the air, joined it and moved 106 MB/s over it.
  - Velox didn't start it then: every start in the code writes "[hotspot] sharing …" first, and there's no such line between 03:34 and 04:19.
  - 192.168.137.1 is there in every log since 03:36 (03:51, 04:18, 04:21, 04:23).
  - **SOLVED (user, 04:28): Windows' settings show an old state.** The main settings page said Off; opening the Mobile hotspot page showed On. So it never went off: it's the one Velox left on at 03:31:45 (sections 20 and 22), and "closed by itself after 1 minute" at 03:54 was most likely the same old display.
  - When asking for the state in a test: always from inside the Mobile hotspot page, not from the page above it.
  - Fix: after every stop, check that the hotspot's address is really gone (up to 5 s), stop again if not, and log it. Don't trust one source: log Windows' answer and the address together, at each start, stop, test start and app start.
  - Picking Router with every device must leave no Velox hotspot on, also after a restart of Velox.
- The first line said so ("Your Windows Mobile Hotspot is on … turn it off for full speed") but it's lost in the log. Put it in the test's card.
- After the test the phone stayed on SuperX_HS, joined by hand: Velox can't leave it by itself. Say it: "You're still on SuperX_HS. Back to Outlet-plus_5G?" [Open Wi-Fi].
- Directions: for the router and Wi-Fi Direct the PC measures ("up" = PC → phone), for the hotspot the phone does ("up" = phone → PC), and both are stored as "up". Check that the card turns them round (part of "both directions about X", section 10).

## 24. Picking Router closes the hotspot, also with a phone on it (user, 24 Dec 04:30)
On the SuperX, Router was refused for the RM11: "not on the same Wi-Fi network". True (the phone was on the SuperX's hotspot, joined by hand), but that's exactly what the pick should solve.
- Cause: `RouteSwitch.SetManual` refuses when there's no shared router and no route of Velox's own (`!HasRouter && ActiveRoute == null`). A phone that joined by hand isn't counted as a route.
- **RULE: picking Router is never refused because the other device sits on this PC's hotspot.** The pick is kept, the PC closes its hotspot, the phone falls back to its own Wi-Fi, and the chat says "Moving to the router…" until they see each other there.
- It's a clear order by hand, so it also closes a hotspot with the user's own name (the exception to section 22), unless another device is still on it: then it stays, and the phone gets "Go back to Outlet-plus_5G" [Open Wi-Fi].
- The phone isn't back within 20 s: say which network it should join. The router's name is known from before.
- Same from the phone: picking Router there tells the PC to close its hotspot.
- Same for Wi-Fi Direct: Router closes the group, whoever joined it and however.

## 25. RM11 → SuperX, 7.82 GB, moved from the router to the hotspot halfway (user, 24 Dec 04:33-04:37, both logs)
**First full success of the question during a transfer.** (The user paused it by hand for about 10 s at 04:35:01: not a fault.)

| Time | What |
|---|---|
| 04:33:34 | sending over the router (picked by hand) |
| 04:33:42 | 26.7 MB/s; hotspot measured 97.1: Velox asks. The user doesn't see it |
| 04:35:35 | the user finds it and taps Switch |
| 04:35:37 | the SuperX starts its own hotspot, as Velox-SuperX_HS, on 5 GHz |
| 04:35:56 | the phone's pop-up, on time (10 s): network list 241 s old, hotspot not in it (section 13 again) |
| 04:36:20 | joined by hand; the right PC; the file goes on |
| 04:36:41 | **108 MB/s** (24.3 before) |
| 04:37:28 | done: 87.9 MB/s on average over the hotspot, went on from the 2.41 GB already there, both devices with internet |

The rest of the file (5.41 GB) took 1 min 53 s from the tap to the end; on the router it would have been about 4 min.

- **RULE (user, 04:37): the question appears in both chats, on both devices.** It's easy to miss: today only the sending device has it, as a box at the bottom of its chat. Whoever answers first decides for both; it disappears on the other ("Answered on SuperX: Switch").
- **RULE (user, 04:43): the faster-route question is a high-priority notification WITH sound.** "It would save a lot of time and it's not disturbing at all." The one exception to "notifications make no sound".
  - Its own pop-up notification with [Switch] [Keep], on both devices, when that chat isn't on screen (with the chat open, the box there is enough). Text: "Hotspot is about 4× faster (97 against 24 MB/s)".
  - Answered on either device, or the file is done → gone from both.
  - Sound once per transfer; if it asks again after "Keep" (2 min), without sound. The phone's silent mode and Do Not Disturb are respected.
  - Android: a new channel "Questions" with high importance (an existing channel can't be made louder later). PC: a Windows notification with the same two buttons and its sound.
  - **RULE (user, 04:44): every notification that needs something from the user is high priority with sound**, on phone and PC: a faster route, "Join this hotspot", "Continue …?", "Choose how to send", permissions, Quit during a transfer. Everything that only tells something (received, progress, done) stays silent.
- The home rows stay as decided on 23 Dec (section 9): no route questions there.
- The time from tap to moving was 47 s, nearly all of it the join: the file stood still meanwhile. By section 16 it would have kept going over the router (about 1 GB in that time).
- The naming works: "Velox-SuperX_HS" had no old password on the phone, and it was joined at the first try.
- **The hotspot didn't close (user, 04:44, log): still on 7 min after the transfer, no attempt in the log.** Not a fault but 0.2.2's rule: a link stays open while Velox runs when nobody lost the internet (`Watch`, `CloseWhenIdle`); 5 minutes only when someone did. (Claude had told the user 5 min: wrong.)
  - By the user's wish of 03:56 ("I prefer it to be closed after using it, because it solves a lot of problems") this rule goes. New: after a test at once; after a transfer when nothing was sent for a while. The route picked by hand stays picked, the link is made again with the next file.
  - **DECIDED (user, 04:46): 5 minutes after the last file or message, when both devices have internet.** Replaces the 10 min in "Carried over". Someone offline because of the link: the user wants it longer than the 1 min Claude proposed (24 Dec 05:19), because picking the next file takes time. So one rule for all: 5 min (section 30).
  - One line when it closes: "Hotspot closed: nothing sent for 5 min".

## 26. RM11 → SuperX, second file on the open hotspot, then Back to router (user, 24 Dec 04:47-04:48, both logs)
- 2.25 GB, 35.6 s, **67.8 MB/s**. It started at once: the hotspot was still open from the file before, no join, no pop-up. That's what the 5 idle minutes (section 25) are for.
- Slower than the file before (87.9 on average, 108 at its best) on the same link, same channel, no hopping. Not explained by the log; websites were to be opened during the test. Log the speed every 10 s of a transfer (start, middle, end), so a slow stretch can be seen.
- **Back to router works when the hotspot is Velox's own:** tapped 04:48:46, hotspot off, the phone back on Outlet-plus_5G by itself, the name back to SuperX_HS at 04:48:52: about 6 s in all. 192.168.137.1 is gone from the PC's addresses. So closing and naming are fine; tonight's trouble was only the overlap (section 20).
- **The waiting line stayed again, fourth time (section 14):** the phone joined at 04:36:20, the user had to skip "Waiting for Eyad RM11 to join" on the SuperX at 04:45:26, after a whole transfer over that same hotspot.
- Not tested yet: a big file SuperX → RM11 over the hotspot (the test gave 106 MB/s).

## 27. SuperX → RM11, big file on the hand-picked hotspot, then Back to router on the PC (user, 24 Dec 04:51-04:55, both logs + photo)
- Hotspot picked on the SuperX at 04:51:31, "Now on Hotspot" at 04:51:41: **10 s**, no old-password trap. The pop-up came at once (Velox wasn't on the phone's screen, so there were no quiet seconds to wait out).
- 4.91 GB, 2 files, dates 2/2 kept, 1 min 17 s, **67.7 MB/s**. The same film went SuperX → Dell at 52.8 MB/s.
- **Back to router tapped on the SuperX:** 04:55:34.5 closing, hotspot gone from the PC's addresses about 1.6 s later, all done (phone home, name back to SuperX_HS) at 04:55:40.3: about 6 s, the same as from the phone (section 26). User: "Impressive." Works from both sides.
- **Real files are slower than the test, and twice at the same number:** 67.8 (RM11 → SuperX) and 67.7 (SuperX → RM11), against 97.1 / 106 in test 13. Same link, same channel 36, no hopping, both ways alike.
  - Read in the code: a big file and the test both use 8 streams here. The differences: the test sends from memory for a few seconds; a file is also read, checked (CRC) and written, piece by piece on the same thread as the network, and runs for over a minute. A file's send buffer is 4 MB per stream, the test's 1 MB.
  - The moved file (section 25) read 108 MB/s 20 s after the move but averaged 87.9, so its later part was slower. That fits a speed that sinks with time (heat, or the phone sharing its one radio with the router), but it isn't proven.
  - **To log in v0.2.3, so it's measured and not guessed:** every 10 s of a transfer the speed, the Wi-Fi link rate, the phone's thermal status, and how long the streams waited for the network against the storage. Then fix what the numbers show, nothing before.
- **Why the waiting line stays (section 14), found in the code:** the phone tells the PC "joined" with `tell(false)` in `joinPatiently`, which uses `Core.send` (only the open control link, one try). At that moment the phone has just changed networks, so that link is down and the message is lost. Fix: `sendAny`, repeated until the PC confirms, plus the PC clearing it by itself on "Now on Hotspot" and the other cases of section 14. Also `join_skip` on the PC (`Node.cs` 688) empties `PeerId` without raising `Changed`, so the line stays on screen after a Skip on the phone.
- Whether the line stayed this time too isn't known: no Skip in the log, and the photo doesn't show that spot.

## 28. ChatGPT's review of the 04:55 logs, checked in the code (user, 24 Dec 05:01)
- **"Didn't answer a quick check" right after joining: a race, confirmed; not a lost connection.** Every 5 s, with Velox's window visible and nothing being sent, each side pings the other over the open control link and waits 3 s (`Node.cs` 178, `Core.kt` 396). So the line shows 3 s after the ping left:
  - 04:36:22.3 → ping sent 04:36:19.3, "Now on Hotspot" 04:36:20.6.
  - 04:51:44.1 → ping sent 04:51:41.1, "Now on Hotspot" 04:51:41.5.
  - Both went out over the old link while the phone was still changing networks.
  - The failure isn't treated as a disconnection: it only writes the line. A link is dropped after 15 s without any sign of life (`KeepAlive`), nothing else.
  - Fix (adds to section 19, phones and PCs alike): no check while a join or route change is running; an unanswered check is dropped if the link was replaced meanwhile; otherwise ask once more, and log only when both fail.
- **"The I/O operation has been aborted…" (04:53:13, :29, :31, 04:55:45): new, not in these notes before.** Very likely connection attempts that Velox gave up on by itself:
  - `Proto.Connect` and `Sender.Reachable` start a connection (`BeginConnect`) and close the socket when it takes too long, without collecting the result. .NET reports such a leftover error through `UnobservedTaskException` (`App.xaml.cs` 78).
  - .NET does that when it cleans up memory, so **the time in the log isn't the time of the error**. A big transfer makes it clean up more often, so old leftovers show up during one.
  - It wasn't the file: a failing data stream sets `err` and the transfer retries or ends as "Interrupted". This one was Delivered, every piece checked (CRC), dates 2/2.
  - Fix: collect the result of a given-up attempt, and log it when it happens, with the address and the reason: "gave up on 192.168.1.213 after 5 s (the phone was changing networks)". What still reaches `UnobservedTaskException` then is worth a look, and says "found later, time unknown".
- Goes with section 27's waiting line: at that same moment the old control link can still look open, so a message can count as sent and be lost. `sendAny` alone isn't enough; it has to be repeated until the PC confirms.
- **Third point (screenshot, 05:04): why the first join took 25 s and the second 8 s.** Measured from the pick or tap to "Now on Hotspot" it was 43 s against 10 s (PC clock):

| Step | 04:35 (moving the file) | 04:51 (picked by hand) |
|---|---|---|
| Hotspot up, the phone told | 2.2 s | 2.2 s |
| Quiet part: scan, then Android's automatic join | 16 s (6 s scan, 10 s automatic), found nothing | none: Velox wasn't on screen, so the pop-up came at once |
| Pop-up until the phone leaves the router | 23.5 s | 3.5 s |
| Changing networks, checking it's the right PC | 1.6 s | 4 s |

  - Not Android's approval question: the automatic join never found the hotspot (network list 241 s old, section 13), and the join came only after Velox's own pop-up. In the first case the 23.5 s are mostly the user finding and joining the hotspot by hand; the second time the phone had just used it.
  - Whether the phone joined by itself or by the user's tap the second time isn't in the log: section 13, point 6 covers that.
  - Odd result: with Velox on screen the join is 16 s slower than without. Section 13 (ask Android at once, scan meanwhile) takes the 6 s away. **DECIDED (user, 05:06): 5 s, then the pop-up**, while Android keeps trying behind it and closes it if it gets there first. Replaces the 10 s in section 13, point 5.
  - **The join pop-up is a must-have (user, 05:06):** "one of the most important things that we came up with". It stays on every Android phone and in every join, whatever gets automated around it: never later than 5 s (15 s at most while Android's own question is on screen, section 23), always with the right name and password.
- The review's 04:55:45 line is 2 min after the transfer, 5 s after Back to router: fits "a given-up connection attempt", not the file.

## 29. The join pop-up takes the whole screen (user, 24 Dec 05:07)
- **RULE (user):** once Velox can't join by itself (5 s, section 28), everything behind is blurred and only one message is left: connect to this hotspot, its name, the password with Copy, and Cancel. "The user can get lost with the numbers in the display, so it needs to focus on that message only."
- Today (`ManualJoinBanner` in `Ui.kt`) it's a card on top of the chat, with the speeds and logs still moving behind it, and five lines of text in it.
- The card, in the middle, black glass with ember edges, and nothing else:
  1. "Connect to this hotspot"
  2. **Velox-SuperX_HS**, big
  3. the password, big, letters easy to tell apart (0/O, 1/l), with Copy
  4. the yellow button that opens Wi-Fi settings. One tap copies the password and opens them (**agreed, 24 Dec 05:09**): "Copy password and open Wi-Fi"
  5. Cancel (in a test: "Skip hotspot")
- Help only when it's needed, as one line: back in Velox without being joined → "Not in the list? Turn Wi-Fi off and on."; on another network → "You're on …" (as today); a user's own hotspot → the old-password hint (section 23).
- It closes by itself the moment the phone is on the hotspot. Tapping beside the card does nothing, so it isn't lost by accident; Back = Cancel. No countdown.
- Cancel never stops the file: it goes on over the router (the golden rule).
- Only on the phone that has to join. The other device has nothing to do, so it keeps its small waiting line and isn't blurred.
- Blur: real blur from Android 12 on. Android 8 to 11 can't blur, so there a nearly black cover: same effect, no numbers to read behind it. Fine with the user: "it's getting black, then I don't care".
- **Why it may take the whole screen (user, 05:09):** it's the one urgent thing. Until someone acts, the test or the faster transfer stands still.
- Velox not on screen: the notification with sound (section 25) opens straight into this.
- **Look agreed (user, 24 Dec 05:10, sketch):** "exactly what I had in mind".
- **MUST: open the Wi-Fi page the user knows (user, 05:10).** On the RM11 the button opens "a generic settings page I'm not familiar with"; he goes through the notification panel to reach his usual one.
  - Cause in the code: `Routes.wifiPanelIntent()` asks for Android's small Wi-Fi panel (`Settings.Panel.ACTION_WIFI`) from Android 10 on, not for the phone's Wi-Fi page. Newer Android versions send that panel on to a settings page.
  - Fix: `Settings.ACTION_WIFI_SETTINGS` first everywhere (pop-up button, notification, over another app, Wi-Fi off), the panel only if that fails. No maker's page by name: universal only.
  - **DECIDED (user, 05:12): the phone's normal Wi-Fi settings.** He opens his usual page with a long press on the Wi-Fi tile; on standard Android that long press asks for exactly `ACTION_WIFI_SETTINGS`, so it should be the same page on the RM11. First thing to check in the build; log which page answered (package and activity).
  - He also sees the hotspot sooner there, and soonest after turning Wi-Fi off and on: that makes the phone search from scratch (its list was 241 s old at 04:35, section 13). So the line "Not in the list? Turn Wi-Fi off and on." stays, only when he comes back without being joined: turning Wi-Fi off also cuts the router, and a file on its way there pauses until the phone is back, then goes on by itself.

## 30. Time to pick the next file (user, 24 Dec 05:19)
- **One idle rule for every link: 5 minutes after the last file or message, also when a device is offline because of it.** The offline device keeps its line "This PC is offline while Wi-Fi Direct is open", with [Back to router] for whoever wants the internet sooner.
- **Picking a file counts as using the link:** while Velox's file or folder picker is open, the 5 minutes stand still on both devices (10 min at most, in case the picker is forgotten).
- **The user's trouble:** Android's own picker (`OpenMultipleDocuments`) forgets the sorting and the icon view every time. "It's really been bothering me a lot." Velox can't set the sorting there. It can open it in the folder used last (`EXTRA_INITIAL_URI`): do that.
- **The Share menu was agreed for the spec (SPEC.md, "Share-menu integration") and never built:** the manifest has no `SEND` / `SEND_MULTIPLE`. With it he picks in his own file manager, sorted his way: select → Share → Velox → tap the device. **DECIDED (24 Dec 05:21, the user left it to Claude): in v0.2.3, built after the connection work.** The flow, shown as a sketch: Share → Velox → "Send to" with the number of files and their size, the devices (online first), then the route (section 33), then Send → that device's chat opens. Offline device: the files wait until it's back. Watch out: Android's permission to read shared files can end when Velox is closed, so continuing after a restart needs a clear message; most file managers can't share folders.
- **Later, not now (user):** a file manager inside Velox. "We were just working on the connection first."

## 31. Order of work (discussed 24 Dec 05:14)
1. The file always gets there (sections 20, 21).
2. Joining, with the full-screen message and the phone's own Wi-Fi settings (2, 12, 13, 23, 28, 29).
3. PC to PC (18, 19, 20, 22).
4. Leaving cleanly: Router always works, 5 idle minutes, no stuck lines (2, 14, 22, 24, 25, 30).
5. Speed: TDLS on, moving by itself, a log every 10 s of a transfer (5 to 8, 16, 26, 27).
6. Tests: everything is tried, shorter, result card (3, 4, 10, 18, 23).
7. The rest: route question in both chats and notifications with sound (25), updates and their check (1, 15), ⋮ menu (17), home rows (9), firewall and Dell notes (11, 12), Share menu and Windows right-click with the "Send to" list (30, 32, 33), carried over from v0.2.2.

No open questions left. Building starts when the user says "build".

## 32. What the owner pulled in from the postponed list (24 Dec 05:28)
- **"A second way to connect over Wi-Fi Direct has a priority."** Checked: the second way that helps isn't IPv6.
  - The RM11's three failures said "joined the group but got no address", but the log under it says "group formed: false" the whole time: it never joined. No kind of address helps there, IPv6 included, and Velox's own message is wrong (section 2).
  - What does help is already proven: the RM11 joined the same S9 group as ordinary Wi-Fi in under a second (05:39). So **this is the second way, with top priority in step 2 of section 31:** no group after 14 s → join as Wi-Fi right away, in every path; after two such failures the phone starts with Wi-Fi.
  - Log two times apart: until the group is formed, and from there until the address. If the address takes seconds, IPv6 is worth building next (it touches every place that handles addresses, all IPv4 today).
- **Windows: right-click → "Send with Velox" (user: "if you could add it, it would be nice").** In, the simple version, with the Share menu at the end:
  - For files and folders, several at once as one transfer; opens the same "Send to" list as on the phone (section 33). The running Velox takes it over.
  - **RULE (user, 05:37): the entry belongs to the Velox that is running, never to old versions or other folders.** So it exists only while Velox runs (window or tray):
    - One entry with one fixed name, never one per version. Written at every start with the path of the .exe that is running (`HKCU\Software\Classes`, this Windows user only, no admin), taken out at Quit, and Explorer is told each time.
    - Only one Velox runs at a time (already so: a newer one closes the older). At that hand-over the older one takes the entry out only if it still points to itself, so it can't delete the newer one's.
    - A click starts the .exe with `--send` and the files; it only hands them to the running Velox and ends. It never opens a second one and never starts a take-over. Several files arrive as one list.
    - After a crash or a power cut the entry can stay. A click then starts that same .exe normally with the files; if the file is gone, Windows says so, and the next start of any Velox puts it right.
    - Log each time: written (path, version), taken out, files received.
  - One switch in Settings takes it out.
  - Windows 10: in the normal right-click menu. **Windows 11: under "Show more options"**, and the newest versions can hide that button. The first menu needs a signed package: docs/LATER.md.
- Not in this build, confirmed: PC test as a checklist, several devices at once, the "already exists" question, everything under "decided: later" and the ideas.

## 33. Sharing: the route is settled before it starts (user, 24 Dec 05:32)
- **RULE (user):** in "Send to" (phone Share menu and Windows right-click) choosing the device isn't enough; the route has to be determined before the file starts. From a file manager he can't see the chat's route button.
- **DECIDED (user, 05:34, from the sketch: "incredible"): device first, then the route, then send.** His reading was simpler than Claude's sketch (where tapping the device sent at once), so his is the one to build:
  - "Send to" lists the devices, online first. **Tapping one never sends**; it opens that device's routes right under it.
  - The routes: Auto, Router, Wi-Fi Direct, Hotspot, each with a bar and its last speed with that device in the direction of this send ("not tested yet" without one), and one line if it takes a device offline. The longest bar was the fastest.
  - The current pick is already selected (Auto unless picked otherwise; Auto says which route it would take). The yellow button names it: "Send over Hotspot". So: tap the device, tap Send.
  - Tapping another device closes the first one.
  - **Look agreed (user, 05:35, sketches of the phone and the Windows window): "Incredible design. Love it." In v0.2.3, on both.** The bars and speeds are for the direction of this send; the yellow button always names the selected route.
  - It's the same pick as in the chat, not a second setting: it stays until changed, on both devices.
  - Before a big file on Auto, Velox's usual questions stay (section 16): never offline without a yes.

Postponed things, not in this build: docs/LATER.md.
