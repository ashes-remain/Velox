# Velox v0.2.2: notes for the next build

The single source for v0.2.2. Anything decided in chat goes here; if a note and this file disagree, this file wins.
Started 23 Dec 2026 while testing v0.2.1-beta. **Status:** built and published as v0.2.2-beta (23 Dec 2026).

**Not built, moves to the next build:** the pre-test question for a PC without a cable, the 10-minute idle revert to the router, the once-per-device saved-network cleanup, numbered mirrored lines.

Carried over from v0.2.1 (not built there): the pre-test question for a PC without a cable, the 10-minute idle revert to the router, the once-per-device saved-network cleanup, numbered mirrored lines.

---

## 1. The home screen keeps itself up to date
- Seen (v0.2.1): this device was off the router, then joined it again. The other device's home screen didn't show it as "on the router" until the user opened its chat and came back out.
- Fix: while the home screen is on screen, Velox checks every device about every 5 s (a discovery ping, plus a quick check of each device's link) and redraws the rows when anything changes: online / Bluetooth only / offline, and the route icon (router, Wi-Fi Direct, hotspot).
- A device coming back on the router says so straight away. The other side announces itself when its Wi-Fi network changes, so the change doesn't wait for the next check.
- Only while the home screen is open: off screen, quiet mode's slower rhythm stays (battery, section 10 of v0.2.1).
- Same on the PC's device list.

## 2. A new version is impossible to miss
- Seen: the user opened Velox and missed the "new version" notice. It's too small.
- Fix: a big card at the top of the home screen (phone) and above the device list (PC), black glass with a yellow edge:
  - "Velox 0.2.2 is out" in big letters, under it the first lines of its release notes ("What's new"),
  - one big yellow [Update now] button (phone: downloads the APK and opens the installer; PC: downloads the new exe and restarts into it), and a small "Later".
  - "Later" hides it until Velox is next opened, never for good. It's back for every new version.
- Once per new version, a silent notification too ("Velox 0.2.2 is ready to install"), tapping it opens the card.
- When another device already runs a newer Velox, its row says so ("S9 has 0.2.2") and the card offers to get it from that device directly (the APK is sent over the fast link, no internet needed).

## 3. New messages and files light up their device's row (ember glow + count)
- Seen (v0.2.1 videos, Red Magic home screen): the theme looks right, but a device that sent new files shows only its name and the file name. No unread count, nothing that stands out. Notifications outside Velox work.
- Likely cause (check first): the count goes up (`p.unread++` + `Core.publish()`), but the home list doesn't redraw for it. `Core.peers` is a StateFlow; publishing the same list doesn't emit, so a row only updates when something else changes (opening the chat). Same root as section 1: the fix there (a redraw tick / a version number in the published state) covers this too.
- Design (user): the row's ember edge **glows** while it has unseen messages or files: a brighter ember border plus a soft ember glow around the card (outside it), gently pulsing. Not yellow any more.
- **The count** sits on the row in the same ember colour: an ember pill with the number in white (99+ above 99). A stopped transfer keeps its own red "!".
- Opening the chat clears it on that device, as now. The PC's device list gets the same glow and pill.

## 4. A transfer fills its device's row like a progress bar (like Windows' taskbar copy)
- On the home screen, while a transfer with a device runs (sending or receiving), that device's whole row fills from left to right with a semi-transparent ember fill (about 25–30 % over the glass), like the Windows taskbar button during a copy. The text stays on top and readable.
- Both devices show it at the same time, each on the other's row, with the same percent (from the shared transfer progress).
- Several files at once: the fill follows the whole batch (all bytes), not one file.
- The subtitle shows the speed and what's left: "Sending 3 files · 62 % · 88 MB/s · 12 s left" (direction named as always, never upload/download).
- Paused: the fill stays, dimmed, "Paused". Stopped or failed: it turns red for a moment, then the row shows the red "!" (section 3). Done: a short bright ember sweep, then it fades and the unseen count shows as usual.
- The PC's device list does the same, and its taskbar button keeps its own progress as now.
- Mockup approved by the user (23 Dec, home_states.png): sending fill at 62 % with the percent on the right, unseen glow with the ember count pill, paused fill dimmed, offline dimmed. Build it as shown.

## 5. Offline devices fold away (a cleaner home screen)
- The home screen shows only the devices that are online (router, Wi-Fi Direct, hotspot or Bluetooth) at the top, so they get the attention.
- Offline devices move to the bottom, folded into one plain line: "Show offline devices (3)" with a small chevron. Just words in the quiet text colour: no card, no bubble, no pill (user: it mustn't draw attention). Tapping it opens the list ("Hide offline devices (3)"); tapping again folds it. Always folded by default, also after restarting Velox.
- An offline device with something unseen adds a few words in ember after it, still no pill: "Show offline devices (3) · 1 new". Opened, that device's row glows with its count as usual.
- Mockup approved by the user (23 Dec, home_fold.jpg, second version).
- A device that comes online moves up by itself; one that goes offline moves down into the fold.
- Nothing online at all: a short line "No devices online right now" above the fold, so the screen isn't empty.
- The PC's device list does the same.
- Check on the device after the build (agreed): if the line sits over the bright part of the V and is hard to read, make its text a touch brighter (never a background). Wording stays "Show offline devices (3)" unless it feels long on the device; "Offline (3)" is the fallback.

## 6. Wi-Fi Direct: wait for the old group to really be gone (from the review questions, 23 Dec)
- Now (0.2.1): before a new group, Velox asks Android to remove the old one and waits for its "done" (up to 4 s) plus 0.8 s, and keeps at least 4 s after the last group ended. A fixed pause, not a check.
- Fix: after removeGroup, ask Android for the group info until there's none (and the Wi-Fi Direct state is idle), up to ~6 s, then create the new group. Log how long it took. Keep the 4 s minimum only as a floor.
- Same check on the joining side before it joins a new group.
- **Still there after ~6 s:** never go on as if it worked, and never create a second group on top. Log "old group still up after 6 s", ask Android to remove it once more and wait again (up to ~6 s); if it's still there, reset Velox's Wi-Fi Direct connection to Android (close and reopen its channel) and check again. The reset is scoped: only when no device is using Wi-Fi Direct with this phone right now (no transfer, no kept link, no other test step). If something is, no reset: it goes straight to "didn't work (Wi-Fi Direct still busy)" and the running transfer is left alone. Only then, if it's still busy, the route says "didn't work (Wi-Fi Direct still busy with the old group)" on both devices and the test moves on.

## 7. Every result says what happened (from the review, 23 Dec)
Principle (reviewer, agreed): Velox doesn't have to never fail; it has to know what failed, why, and what it does next.
- A measurement that's thrown out isn't just "0": each route result carries a state and a reason, kept in the saved record, the log and the shared result:
  - `ok` (measured), `no_data` (set up, but nothing got through), `not_set_up` (the route couldn't be set up: with the reason), `impossible` (thrown out by the sanity check: the number and the limit it broke), `skipped` (by you, or why Velox skipped it), `stopped`.
- The screen names it: "Router: impossible result thrown out (18,462 MB/s on a 150 MB/s link)", not just a missing bar.
- The sanity caps (link ×1.2 on the router, ~500 MB/s elsewhere) are a plausibility boundary, not proof a result is right; the docs and the log say so.
- **Unavailable is not untested.** Only `not_set_up` and `no_data` count against a route or host in the records Auto learns from. `skipped`, `stopped` and `impossible` change nothing: Auto never learns a route is bad because it wasn't tried (or the number was nonsense).
- Every failure line in the log and on the card ends with what Velox does next ("… trying the other host", "… going on to the hotspot", "… staying on the router").

## 8. Quit: no back door through notification actions (from the review)
- Found while checking: the service's notification actions (Skip, Pause all, Cancel all, the "repost" when the running notification is swiped away) start the service with an intent, and only a start with NO intent checks the quit flag. An action that lands just after Quit (already on its way) would start Velox again; "repost" would even put the notification back.
- Fix: every start of the service checks the flag first. Quit set: the action is ignored (logged "after Quit: ignored <action>"), the service stops, nothing is posted. Only Velox's screen opening clears the flag, and it does so before any background work starts.
- Same for anything else that can wake Velox's code with the flag set (a share to Velox opens the screen, which is the user deciding).

## 9. Test plan for 0.2.2 (the reviewer's demand)
- A deliberately stubborn Wi-Fi Direct teardown: start a test right after another one (or toggle Wi-Fi Direct use from a second app), and collect the logs that show each step: "old group still up after 6 s", the second removal, the reset (or why it was skipped), and the final verdict on both devices.
- A route skipped by you, then Auto: check that Auto's records didn't count it as a failure.
- Quit, then tap a notification action that was still on screen: Velox must stay closed.

Release notes credit (accepted by the reviewer): "Independent reviewer — specializes in asking what happens when the thing that should work doesn't."

## 10. From the first 0.2.1 log (Red Magic + S9, 23 Dec 00:32 and 05:39)
Good signs (keep):
- Quit held: Quit at 00:59 and 01:03, next start 05:38 "started: you opened Velox". Nothing came back by itself.
- Battery: "CPU awake: a transfer … CPU lock off (it was on 1 min)", "Wi-Fi locks on: on screen". The reasons show and the locks end.
- Update between phones: the S9 downloaded 0.2.1 and sent it to the Red Magic.
- 05:39, no router on the S9: Wi-Fi Direct connect failed on the Red Magic ("internal error"), Velox fell back to joining the S9's group as Wi-Fi, got in within 6 s and the transfer ran.

Problems:
- **The Red Magic's self-check saved a wrong "no".** Right after an install or start (07:26, 00:32), createGroup on channel 36 fails with "internal error" three times (with the 4 s pauses too), so the group lands on 149 and the card says "can't host on the router's channel 36". The S9 then believes it. But the same phone hosted on 36 fine minutes later (07:31, 07:36, 07:47, 09:57). "Internal error" there means Wi-Fi Direct isn't ready yet, not "can't".
  Fix: the self-check waits until Wi-Fi Direct reports ready (its "enabled" broadcast, and a quick peer discovery that succeeds) before the first group. An "internal error" never saves a "no": the result stays "not checked yet" and the check runs again a minute later (or at the next real Wi-Fi Direct step, which updates the card). Only a group that was asked for channel 36 and accepted, but came up elsewhere, counts as "can't".
- **Red Magic: Wi-Fi Direct connect "internal error"** (05:39, 18 s after its own group check). Per phone: after this error, the next tries go straight to "join the group as Wi-Fi" (which worked) and the record says so; checked again after an update.
- **Transfers leave no summary in the log.** Add one line per transfer: "Sent 3 files (1.2 GB) to Samsung SM-X916B in 14 s · 88 MB/s · Wi-Fi Direct (joined as Wi-Fi)". Same on the receiver ("Received …").
- **Header with no Wi-Fi:** the S9's log says "Wi-Fi: link up to 0.0 MB/s" when it's on no network. Say "Wi-Fi: not on a network (Wi-Fi Direct only)".
- **Old log lines get the route tag in the wrong place:** "07:2[Direct] 5:59.458". The tag is put at a fixed character position, which is wrong once lines start with a date ("20261222 07:25:59…"). Put it after the time, wherever the time is.
- Result of that 05:39 transfer (user's screenshot): 2 files, 7.82 GB, Red Magic → S9 in 1 min 7 s at 125 MB/s. Its card says "via Hotspot", but it was the S9's Wi-Fi Direct group joined as Wi-Fi: name it that way on the card and in the summary line ("via Wi-Fi Direct · joined as Wi-Fi"), so results stay comparable.

## 11. Swiping Velox away from recents = Quit (when nothing is running)
- Removing Velox from the recent apps (onTaskRemoved) does exactly what Quit does: the quit flag, links closed, notifications gone, the process ends. It stays closed until you open it again (section 8 rules apply).
- Only when nothing is going on: no transfer (sending, receiving or queued), no speed test, no join pop-up waiting.
- If something is running: Velox keeps going and finishes it, its notification says "Velox closes when this transfer is done", and then it quits by itself. A new send from the other device in the meantime isn't accepted ("Velox on Eyad RM11 is closing").
- The log says "Removed from recents: quitting" or "Removed from recents: finishing the transfer first, then quitting".
- Trade-off (accepted): after a swipe the other devices can't reach this phone in the background until you open Velox again, exactly like after Quit.

## 12. Measure Velox's idle battery use before changing anything (agreed 23 Dec)
- Keep quiet mode as it is for now: the Wi-Fi "anyone there?" check about every 25–30 s and the low-power Bluetooth beacon (sending and listening).
- New: an hourly line in the log while Velox runs:
  "Battery (last hour): 132 checks, beacon on 60 min, CPU awake 2 min · Velox's share about 1.6 mAh (estimate) · phone used 58 mAh in total (Android's own counter), screen off 55 min"
  - Counts from Velox itself: checks sent, beacon minutes (and its mode), CPU-awake minutes and why (section 10 of 0.2.1).
  - Velox's estimate uses fixed figures: ~0.005 mAh per check, ~1.2 mA for the beacon, ~50 mA while it keeps the CPU awake. It's labelled an estimate.
  - The real number: Android's battery charge counter (BatteryManager CHARGE_COUNTER, µAh) at the start and end of the hour, and the charging state. Hours spent charging are skipped. If the phone doesn't report the counter, the battery % change is used instead and the line says so.
  - The same totals once a day: "Battery (yesterday): …".
- The self-check card shows today's line in short: "Velox today: about 25 mAh (estimate) · beacon 14 h · 1,900 checks".
- Decision after a day or two of logs: if Velox's share really is that small (well under 1 % a day), quiet mode stays as it is. Only if it's clearly more do the checks slow to every 5 minutes (with instant checks on screen-on, Velox opening, a Wi-Fi change, the beacon seeing a known device, or a Bluetooth request).

## 13. PC: start with Windows from one fixed copy, and the tray (user's design, 23 Dec)
Today (checked in code): the PC app is portable only. It runs from wherever the exe is, never copies itself anywhere, has no tray icon and nothing that starts it with Windows.

**No installer** (decided for good on 24 Dec). Velox stays a portable exe that runs from anywhere, as now. No Start menu entry, no "installed apps" entry, no setup screen.

**Start with Windows: one fixed copy**
- A switch "Start with Windows (in the tray)" in Settings, off by default.
- Turning it on copies the running exe to `%LocalAppData%\Velox\Velox.exe` (always that one name, whatever the downloaded file is called) and writes `HKCU\Software\Microsoft\Windows\CurrentVersion\Run` → `"%LocalAppData%\Velox\Velox.exe" --tray`. Same idea as ThrottleStop: the exe name never changes, only what's inside it.
- Only while the switch is on: every time Velox opens (from Downloads, a new version, any name), it checks the copy. If the running exe is newer, it replaces the copy, so Windows always starts the latest version. An older exe never overwrites a newer copy.
- If the copy is running at that moment (started with Windows, in the tray), the new one asks it to close, replaces the file, and carries on (one Velox at a time).
- Turning the switch off removes the Run entry (the copy can stay; it's never started by itself).
- `--tray`: starts hidden in the tray, beacon and discovery on, no window.

**Minimize and close (user's plan, agreed)**
- Minimize always goes to the taskbar, the normal Windows way (quick to get back). No switch.
- The window's ✕ sends Velox to the tray by default, and Velox keeps running. The first time, a short toast: "Velox is still running in the tray. Quit from its menu." A switch in Settings: "Close button: Hide to tray / Quit Velox".
- The tray icon (always there while Velox runs): the V; the ember dot for unseen messages; the tooltip shows a transfer ("Sending to S9 · 62 % · 88 MB/s"). Left-click opens; right-click: Open Velox · Quit.
- Quit (tray or menu) means quit, as on the phone. With "start with Windows" on, it's back only at the next sign-in.

### 10b. Second 0.2.1 log (Red Magic + SuperX, 23 Dec 08:51)
Worked:
- The PC renamed its hotspot for Velox ("hotspot named Velox-SuperX_HS for Velox (yours: SuperX_HS)") and started it on 5 GHz.
- The phone got onto Velox-SuperX_HS in 22 s, but with **two prompts** (user): Android's "Save this network?" (answered "saved", but Android didn't move off the router within 10 s), then Android's own "Connect to Velox-SuperX_HS?" for the in-memory join, which the user approved. The right PC was confirmed. Transfer ran (08:51:44–08:52:28).
To fix / look at:
- **One prompt, not two.** Saving doesn't make Android leave a router that has internet, so the Save prompt only adds a step. For Velox- hotspots: the in-memory join first (Android asks "Connect to …?" once; it remembers the approval for Velox and that network, so later joins need no tap). Save only if that fails. Saves the 10 s wait too.
- **Hotspot speed dropped (user).** Earlier tests (0.2.0, tests 7/8): 80.7 / 121 MB/s, with the phone fully moved onto SuperX_HS and both on channel 36: no hopping. Likely cause now (to confirm with numbers): the in-memory join keeps the phone on its router too (two Wi-Fi links on one radio), and the router this time was on another channel (132 at 05:50) while the hotspot was on 36, so the radio hops between them. The PC also stayed on its own router (192.168.100.x, channel unknown) with its one radio. Two radios hopping = much less than half the speed.
  - Log both channels at the start of every hotspot link and every transfer on it: "Phone: router channel 132 + hotspot channel 36 (hops) · PC: router channel X + hotspot channel 36".
  - For a big transfer (the 1 GB rule) over a hotspot that hops: offer once "Leave your router for this transfer? Faster (about 2×), no internet on the phone until it's done" [Yes, faster] [Keep the router]. Yes moves the phone fully onto the hotspot (as the old Save way did), and back to the router afterwards.
  - The PC side: start its hotspot on the channel of its own router link when it can (Windows follows the link's band; log what it got), and say when they differ.
- **"Eyad RM11 has no internet with the link up"** on the PC hotspot, although the PC hotspot is meant to share its internet. The PC was on a different network this time (192.168.100.x). Check which connection Windows shares (the tethering manager is made from the internet profile at start) and log it: "sharing <network>'s internet". If the phone has none, say so on the phone ("No internet on Velox-SuperX_HS while the transfer runs").
- The route tag is inserted mid-word in the log header too ("rm[Hotspot] net_data0", "Wi-Fi 3 (Wire[Hotspot] less80211)"): the header lines must never get tags (with the fix in section 10).
- **Confirmed (user):** after switching back to the router, Windows showed the hotspot's own name (SuperX_HS) again. The Velox- naming works both ways.
- The speed hit, in numbers (user's screenshot, 08:52): 7.82 GB to the SuperX over the hotspot at **22.8 MB/s** (8 %, ~5 min 37 s left), against 58–121 MB/s in the 0.2.0 tests. No Wi-Fi icon in the phone's status bar: the in-memory (app-only) link, with the phone still on its router. Fits the hopping explanation above.
- Old chat cards from 0.2.0 still show "Router at 22874 MB/s". When drawing a saved result, apply today's sanity check too: "Router: impossible result (thrown out in 0.2.1)" instead of the number.

## 14. MUST: the join pop-up never showed (Red Magic + SuperX, test 9, 23 Dec 08:57)
- PC side worked: hotspot renamed Velox-SuperX_HS, started on 5 GHz, name put back afterwards (08:53 and 08:58).
- Phone side: "already saved" → 5 s → the in-memory join (Android's "Connect?") → "Android didn't join Velox-SuperX_HS in time" after 10 s → the route failed at once. No pop-up.
- Cause (code, Routes.kt joinWifi catch): the pop-up is only offered `if (allowManual && !Budget.over())`. The test's hotspot step had used its share of time (~16 s), so `Budget.over()` was true and it threw instead. The same cap also cut Android's own join to 10 s.
- Fix: the pop-up is offered whenever a join fails or times out, budget or not (it holds the clock itself, Budget.hold). Only Stop or Skip end it. No countdown on Android's "Connect to …?" either (user, agreed): Velox asks Android without a time limit (requestNetwork with no timeout) and waits until the user answers, holding the test clock meanwhile. Connect → joined. Cancel or "not found" → Velox's own join pop-up. Only Stop or Skip end the wait.
- **Android shows its "Connect?" only the first time.** After one approval, Android remembers it for Velox and that network and connects silently (08:57: no dialog). The user's design (agreed):
  1. Velox tries automatically first, quietly, for about 10 s (the in-memory join; Android may show its "Connect?" the first time).
  2. Nothing joined after ~10 s: Velox's own pop-up appears and **stays** (no countdown): "Couldn't join automatically. Open Wi-Fi settings and join **Velox-SuperX_HS**" with the password, [Open Wi-Fi] and one button, Skip (in a test) or Cancel (otherwise). Always, whatever the situation.
  3. Android's attempt keeps going in the background meanwhile. Whichever way the phone lands on the right network, the pop-up closes itself ("Joined ✓").
  - The ~10 s is only how long Velox tries quietly before asking, never a countdown to failure. While Android's own "Connect?" dialog is on screen (Velox's screen is paused behind it), those 10 s don't run.
- The router was on channel 132 (radar) at 08:57: Velox said so ("hotspots and groups can't use it … the devices hop"). That backs the hopping explanation for the 22.8 MB/s transfer (section 10b).

## 15. The mid-transfer switch works; polish around it (Red Magic → SuperX, 23 Dec 09:05 and 09:07, log + video)
Worked, twice, by itself: The Odyssey (7.82 GB) was going at 12.6 MB/s on the router (channel 132, Wi-Fi 5). After 8 s Velox compared that with the saved Wi-Fi Direct result (44.0 MB/s, 22 Dec), asked "Switch?", paused, set up Wi-Fi Direct (8 s the first time, 10.5 s the second) and carried on from the same byte at 50–63 MB/s. Time left went from ~7 min 20 s to ~1 min 30 s. Also right: after Quit in the middle of a send, Velox offered "Continue? (2.46 of 7.82 GB already there)" and did.
To fix:
- **DECIDED (user, 23 Dec 09:15): a message is not forcing.** Velox may offer a faster route at any time, also when the route was picked by hand, and also after an earlier "Keep". What stays forbidden is changing the route without a yes. (Today MidSwitch never offers on a hand-picked route: `if (p.manualRoute != null) return null`. Remove that on phone and PC.) After "Keep", the same transfer may be asked again if it's still slow about 2 minutes later, not every few seconds. A yes on a hand-picked route makes the new route the pick.
- Can wait: the PC still remembered the Router pick from 08:53 while the reopened phone was on Auto (the pick isn't sent again on a new connection: `mset`, Node.cs ~496, Core.kt ~387). With the rule above it no longer blocks or wrongly triggers an offer; it only makes the two menus differ.
- **The card during the move.** It says "Paused at 2.67 GB; press Resume to continue" with a Resume button, as if the user had paused. Show "Moving to Wi-Fi Direct… (about 10 s)" and no Resume button until it's done.
- **The bar during the move** says "On Router: stays open while Velox runs · Back to router". Hide it while the route is the router or a move is running.
- **Interrupted card shows a wrong speed after a restart:** "31 % · 141 MB/s · 18.5 s" for a send that really ran at ~20 MB/s. The bytes that were already there (`skipped`) aren't saved in the history (History.kt, History.cs), so they count as sent. Save and restore them. Records and Auto aren't affected (they subtract `skipped` at the end of the transfer).
- **"The Wi-Fi Direct link stopped answering"** on the PC at 09:06:15, right after the phone closed its group and just before "Route: Router (chosen)": the user was ending the first run on purpose (to film it again), but the PC reported it as a failure. When the other device closes the link on purpose, say "Back to the router (from Eyad RM11)".
- **Live speed vs average.** The card shows the average since the start, so the first burst lifts it: it read 64.9 → 48.1 MB/s while the phone's own meter had already settled at 42 MB/s, and "time left" went up from 1 min 21 s to 1 min 37 s. Use the last ~5 s for the live speed and the time left; keep the average for the finished card.
- Settled speed 42 MB/s against the 44.0 MB/s saved the day before: the saved result was a good prediction.
- Why the router was slow there: channel 132, Wi-Fi 5, link 40-45 MB/s, and both devices share it, so every byte crosses the air twice (at most about half).
- Both runs were stopped by the user after ~15-20 s on Wi-Fi Direct. Bigger transfers already held on earlier builds, without running out of memory (user). The user is resuming this one from 3.54 GB to see it finish after a mid-transfer switch.

## 16. The movie finished; three card fixes (log + PC photo, 23 Dec 09:11-09:19)
Result: 7.82 GB, sent in several legs with pauses, two app restarts and moves between the router and Wi-Fi Direct. The last leg was 3.01 GB in 43.8 s at 73.9 MB/s over Wi-Fi Direct. The user checked the file on the SuperX: complete, plays fine, name right, original date kept (2/2).
To fix:
- **MUST: the ⋯ menu shows squares instead of words (PC).** The two rows are "Copy" and "Delete" (4 and 6 squares). The menu takes over the font of the ⋯ button it opens from, and that's the icon font (Segoe MDL2 Assets), which has no letters. Fix: set the normal font (Segoe UI) in the ContextMenu and MenuItem styles in App.xaml, so no menu can inherit an icon font. Check every ⋯ menu. The highlighted row is still grey (#2C2C33 in App.xaml): make it dark ember, no grey anywhere (0.2.1, 11b).
- **The receiver doesn't show what was sent.** For more than one file the receiving device makes up "2 files" (Transfer.kt, Transfer.cs), while the sender shows the folder's name. The sender sends its title with the offer and the receiver shows the same: "The Odyssey (2026) … (2 files)". Without a folder: first file's name "+ 1 more". Tapping/hovering the card lists the files. An older Velox that doesn't send a title: use the common top folder, else the first name "+ N more". Notifications, history, Copy and the home row use the same title.
- **A continued transfer comes to the bottom of the chat, on both devices.** Today it keeps its first card where it was, above everything that came after. On Continue/Resume the same card moves to the end (one card per transfer, never two) and its time becomes the time it was continued.
- "The Wi-Fi Direct link stopped answering" (09:06, 09:12, 09:19): confirmed, each time it was Back to router. The PC closes the link itself, and its own watcher then sees it gone and calls it a failure. The watcher must stay quiet while a link is being closed on purpose.
- Small: the paused link dropped on the PC at 09:10:12, about 2.5 minutes after the pause, although the phone's group was still open. Continuing rebuilt it in ~3 s, so nothing was lost. Log why the PC left the group.

## 17. Windows' firewall question on the PC (user, 23 Dec 09:25)
Seen: on first open, Windows' own firewall pop-up appears with "Private networks" unticked. The user asks if that costs anything on a private network.
Facts: the firewall allows or blocks, it never slows a transfer. Unticked = phones may not reach the PC on that kind of network (the PC can still call out). Microsoft: Cancel creates block rules, and a block rule beats any allow rule, Velox's own included. Not known yet: whether an unticked box in "Allow" also leaves a block rule.
Found in the code:
- **MUST: Velox starts listening (App.xaml.cs, Node.Start) before its own rule exists**, so Windows asks first and then Velox asks for admin too. Fix: rule first, then listen. One question instead of two, and nothing to tick.
- **MUST: Velox asks for its rule only once ever (`fw_asked`), even if the answer was No or it failed.** Check the real rules at every start instead (reading needs no admin). Missing: show one clear line with [Fix], no silent failure.
- [Fix] also removes block rules Windows made for Velox's own exe, any version or folder, and nothing else.
- The yellow "Allow Velox through the firewall" button looks at `fw_done`, which the automatic rule never sets, so it can stay visible when all is fine. Show it only when a rule is missing or blocked.
- Log at start: network type (Private/Public) per card, Velox's rule yes/no, block rules yes/no.
- Rules stay on for Private and Public: a Wi-Fi Direct group or hotspot is often marked Public by Windows.
- User (09:29): remembers Windows' pop-up once for every new version. Photo of the SuperX's list (09:30): "Velox (all versions)" is there, Private and Public both ticked. Own rows, Public only: 0.1.0-0.1.6, 0.1.9 and 0.1.21. The shared rule came in v0.1.13; after it only 0.1.21 has its own row, and 0.2.0 / 0.2.1 have none. So the rule is there and most likely works; why 0.1.21 got a row isn't known. The SuperX is covered on both network types. Watch at the next version: does Windows' pop-up come or not? (Dell not checked.)
- Still MUST: rule before listening, real check at every start, and the test: update from one version to the next with no firewall pop-up. A fixed exe (section 13) helps here too.
- Can wait: old rows for past versions are harmless leftovers. When Velox needs the admin question anyway ([Fix] or first setup), remove the rows of its own old versions in the same go (velox-*-win-x64.exe only). Never an extra admin question just for tidying.
- Agreed: Velox checks the firewall's state by itself. Someone who picks the wrong answer must never be left wondering what to do: the line says what's wrong in plain words ("Windows is blocking Velox, so your phone can't reach this PC") with [Fix].
- PC look with the new wallpaper: approved by the user ("really cool"). Keep it as it is.
