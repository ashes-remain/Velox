# Plan for v0.2.6: the new look (notes only, nothing is built)

**User, 26 Dec 05:59:** 0.2.5 only fixes bugs, 0.2.6 is "the whole modifying the UI". Built after 0.2.5 is out and tested.

**THE LOOK IS CLOSED (user, 25 Dec 17:15): "we're not going to modify anything when it comes to the looks anymore".** The sections from 0.2.5 at the end of this file are decided and are built exactly as written and drawn (`tools/look` on `test/look`). The file list (section 3) was drawn and picked after that, on his wish.

**DECIDED (user, 26 Dec 06:01):** 0.2.6 = the look, the file list (3), the folder inside Velox (2), dragging out of Velox (4). Sending apps and sending to several devices wait for 0.2.7 (`docs/PLAN-v0.2.7.md`). "We have no rush here. There's no deadline, and we can approach this the right way."

## 2. The folder inside Velox (belongs to section 21 of 0.2.5)
Every phone brings another file manager, and some can't be sent to a folder at all. So "Folder" opens a plain list inside Velox: what's in Download/Velox (or in the folder that was received), newest first, with picture, name, size; tap opens, long press for share and delete. Always the right folder, on every phone. "Open in files app" stays in its corner. This is the first small step of the file manager in LATER.md, nothing more.

## 3. The files of a transfer, one by one, in the bubble (user, 26 Dec 04:50)
"It's showing me progress bar, but I do not know which file is it transferring right now. … Skip one, or pause one and continue the other one after it. The chat bubble, we have a lot of space." Today a card with several files only has "Show the files": bare names.
- **For every transfer with 2 files or more**, on both devices, phone and PC. The bubble gets wider (300 → 352). On top what's there today (all files together: bar, speed, time left, route), below it the list.
- **Each file's state:** done (green tick), now (how far, in the route's colour), paused (yellow, how far it got), waiting, skipped (crossed out, can be brought back).
- **Pause one:** what arrived of it is kept, the next file starts at once. It waits until Resume is pressed; when all others are done the card says "1 file paused · Resume" and doesn't count as finished.
- **Skip one:** it isn't sent, its half-received part is deleted on the other device, and it leaves the total and the time left. "Bring back" puts it at the end of the queue.
- Pause and skip work from both devices, also for files that haven't started. Everything together: Pause and ✕ as today.
- **Order:** as sent, one after the other. Today all pieces of all files stand in one queue (`Sender.run`, `chunks`), so near the end of one file the next one has already begun: the list then shows two as running. That stays, it keeps the speed. Pausing or skipping takes a file's pieces out of that queue; needs one new message, only sent to a device that knows it (0.2.5 and older: the buttons aren't shown).
- **Many files:** the running one and about 6 around it, then "and 214 more" opens the rest; thousands of small files (a folder) are drawn as they scroll into view. A folder's files are grouped under its name.
- **After it's done** the same list is the way to open each file: a tap opens it (takes over from "Open…", 0.2.5 section 22).
- **Drawn with the real code (`q_A`, `q_B`, `q_C`; code: branch `test/look`, `tools/look/Queue.kt`):** A = a list with two round buttons on every line. B = "Now" big, "Next" below it, the rest behind "All files". C = every line fills like the rows on the home screen, a tap on it shows Pause and Skip.
- **PICKED (user, 05:15): A, the list, "more elegant", changed like this:** buttons with words instead of icons ("Pause this one", "Skip it"; also "Resume", "Bring back"); a thin bar (3 dp) under each file's name instead of the numbers; the main "Pause" on top, next to the big bar, stops everything. The running file's bar is the route's full colour, the done and paused ones dimmed.
- **Drawn again:** `A1` = both buttons under every file that isn't done. `A2` = both only under the running file; the others have the one button that makes sense, on the right ("Resume", "Skip it", "Bring back"); a tap on the line shows both there too.
- **His own version (05:20), drawn as `P1`, my advice too:** both buttons on the right of every file that isn't done, next to its name and thin bar, so the names stand right under each other. The place for the buttons has a fixed width, so all thin bars are equally long and line up, on done files too.
  - Phone: bubble 368 wide, short words ("Pause", "Skip", "Resume", "Bring back"), a long name takes two lines.
  - Tablet, landscape and PC: bubble up to 640 wide, the bars grow with it, the full words ("Pause this one", "Skip it").
  - Also drawn: `P2` = the buttons below the bar, pushed to the right (taller).
- **With "Open" on every file (05:42), drawn as `O1`:** smaller buttons (30 high, no signs on the phone), "Open" left of the two others, dimmed until that file is at 100 %, then white; Pause and Skip are dimmed from then on. Three fixed columns, so everything lines up. The dimming is his own exception from "no grey".
  - Works while the others are still coming: a received file gets its real name the moment it's complete (`Receiver.finishFile`), so it can be opened right away.
  - What can be tapped is taller than what's drawn (the whole height of the line), so the small buttons aren't hard to hit.
  - Tablet, landscape and PC: the same with signs and the full words.
- **My variant, `O2`:** no dimmed buttons; at 100 % one wide "Open" takes the place of "Pause" and "Skip". The names get about a third more room.
- **PICKED, FINAL (user, 05:46: "This is brilliant"), drawn as `F`:** his layout with signs on all buttons, also on the phone. "Pause" and "Skip" on every file; at 100 % both go and one wide **"Open"** takes their place. A skipped file has one wide **"Retry"** (not "Bring back": "bring back where?"). All buttons sit in two fixed columns, 34 high. Tablet, landscape and PC: the same with "Pause this one" and "Skip it". The main "Pause" stays on top. A1, A2, P1, P2, O1, O2 are history.
- **When everything is done (user, 26 Dec 06:04), drawn as `q_done`:** the main "Pause" has nothing left to do and goes.
  - **One file:** "Open" and "Open folder" side by side.
  - **Several files:** on top only one wide "Open folder"; "Open" stands on every file's line.
  - Both with the arrows at the right end: on top they take all files of the card, on a line only that one.
  - "Open folder": on the PC an Explorer window with these files selected; on the phone the folder inside Velox (section 2).
  - Skipped files left over: the card is done all the same, their "Retry" stays. Paused ones: not done, "1 file paused · Resume".
  - On the device that sent: only if Velox knows where the file lies (a file picked through Android's own window has no folder it could open): otherwise the button isn't there.
  - "Share" (a button today) moves into the card's ⋮, so it isn't lost (my addition).
- **Dragging files into another order (user, 05:46: "that would be awesome, check the ability"):** checked with the real code in the scrolling chat, with a simulated finger: works by the handle (two lines, in place of the empty circle of a waiting file) and by a long press anywhere on the line, slow and fast.
  - Only files that wait can be moved, among themselves. The running one stays where it is; done, paused and skipped ones too.
  - Sending: the new order only changes the queue of pieces not yet taken (`chunks`, phone and PC): a queue that can be put in another order while it's being emptied. Nothing already running stops. Both devices show the same order; only the sender can change the order (29 December, below).
  - PC: the same with the mouse. At the edge of the screen the chat scrolls along while a file is held.
  - **DECIDED (Eyad, 29 December, 22:59 and 23:08): only the sender changes the order; Skip stands on both devices.** It replaces "both devices can do it" and "the last one counts" above. Why Skip may stay: it only takes one file out, so it does no harm to an order that changes at the same moment.
    - **Sender:** Pause, Skip and Retry on every file, and the handle for the order.
    - **Receiver:** the same list, with Skip on every file that isn't done, and "Open" once a file is at 100 %. No handle.
    - **Pause of a single file: sender only for now** (his word at 22:59; at 23:08 he named only the order as closed to the receiver: ask him with the buttons). It's on and off, so it's the one that could cross. The main Pause and stopping the transfer stay on both, as today.
    - **Who skipped a file brings it back (my addition, to be confirmed):** "Retry" stands on the device that skipped it; the other one says "Skipped by P30 Pro". So nobody gets a file he said no to, and a wrong tap can be undone.
    - **How:** the receiver asks (`file_skip {xfer, i, on}`), the sender takes the file out and sends the whole list with a rising number. The button shows as pressed at once, "Skipped" comes with the list. Not confirmed yet: asked again after a reconnect. A file that finished meanwhile stays finished.
    - The sender sends the list after every change and every reconnect; the receiver shows the newest. An older Velox gets today's card.
  - **POSTPONED (Eyad, 29 December, 23:10):** not in 0.2.6, maybe 0.2.6.1. Parked here as it is.
  - **Trap found in the preview:** the yellow frame of the lifted line must always be there and only be drawn when it's held. Added at the moment of lifting, Compose rebuilds the line and the finger is lost (the file lifts and doesn't move). The drag test in `Shots.kt.txt` (`dragMore`) goes into the run-through before the release.

## 4. Dragging a file out of Velox into any folder, on Windows (user, 26 Dec 05:59: "like the one we have on the Internet Download Manager")
This is what he meant with "drag" at 05:46; the reordering (section 3) stays too: "the feature that I really needed, but I never asked for".
- **Take a finished file in the chat with the mouse and drop it** on the desktop, in any Explorer window, in another program (a mail, a video player, WhatsApp on the PC). A small picture with the name follows the mouse.
- **One file:** from its line in the file list, or from the card if it's the only one. **All of them:** from the head of the card ("6 files"). A received folder goes as a folder.
- **PICKED (user, 26 Dec 06:00): two buttons on a finished file.** Where "Pause" and "Skip" were: a wide **"Open"** and right of it a small one with **arrows in all directions**, the thing to grab. Together as wide as the two before, so the columns stay. Drawn: `q_Mphone`, `q_Mpc` (yellow while it's being dragged). The rest of the line can be dragged too.
- **A tap on the arrows, without dragging (my addition):** choose a folder, and the file is copied there. That makes the button useful on the phone as well, where there's nowhere to drag to except in split screen.
- **Doable (read in the code):** Velox already takes files that are dropped in (`OnDrop`, `DataFormats.FileDrop`). Out is the same thing the other way round (`DragDrop.DoDragDrop` with the files' paths), a normal ability of Windows.
- **Only at 100 %.** A file that waits is dragged to change the order, a finished one is dragged out: the two never meet, because only waiting files have the handle. The mouse has to move a little first, so a click stays a click.
- **Right mouse button (user, 26 Dec 06:10): drag with it, let go, and a small menu asks "Copy here" or "Move here".** Explorer has this menu itself and shows it when a file is dropped with the right button and both are allowed: so it looks and speaks like the user's own Windows. To check while building: that dragging with the right button starts from Velox's window (WPF).
  - **AGREED (user, 26 Dec 06:19), the same everywhere (one file, all files, a folder's section):** drag with the left button = copy. Drag with the right button = Windows asks "Copy here" or "Move here". A right-click without dragging = a small menu "Copy to…" and "Move to…", which opens the window to choose a folder.
  - After "Move here" the file isn't in Velox's folder any more: its line says "Moved", without "Open".
- **Copy with the left button (agreed 26 Dec 06:19):** the file in Velox's folder stays, so "Open" keeps working. A big file takes the space twice. Moving would save that, but Windows doesn't tell where something was dropped, and the card would say "moved".
- Trap: Windows doesn't allow dragging from a program running as administrator into Explorer. Velox doesn't, so fine; the other way round it must be said when someone starts it that way.
- **Android:** the same exists between two apps side by side (split screen, tablets), if the other app takes it. Looked at later, tried on the S9 Ultra first.
- **Proof before the release:** the PC run-through drags a finished file into an Explorer window and compares the two byte by byte.

## 5. App icon from the fire V (user, 26 Dec 21:53: "you can make the icon based on that photo as well")
**Moved up: built in 0.2.5.2 (Eyad, 27 Dec 03:51).**
- His two original pictures (made with Muse) are now in the repo: `docs/art/fire-v/`.
- Drafts, 1024 px, the loose sparks taken out: `icon-A-picked` (whole emblem on pure black), `icon-draft-B` (closer, arrow tips cut in a round icon), `icon-draft-C` (as A, with a dark red glow behind it).
- **PICKED (user, 26 Dec 21:56): A,** "since it matches the whole theme". Built in 0.2.6, the full way (next line), not before. B and C are history.
- To build with it: an adaptive icon for Android (today there is only the plain square one, no `mipmap-anydpi`), so round and rounded launchers cut it properly; `velox.ico` for Windows from the same picture. The small sign in the notifications is not part of this.

---

# Moved here from 0.2.5 on 26 Dec, with their old numbers
"Section N" in these texts means the numbers of 0.2.5.

## 0.2.5/4. The Bluetooth mark on the home screen (user, 25 Dec 14:58)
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

## 0.2.5/8. A cleaner top of the home screen (user, 25 Dec 15:19)
- **The name alone, bigger:** "Ready as" goes, the phone's name grows from 12.5 to about 18 sp, bold, with the dot and the pen.
- **One line under it:** Wi-Fi type, band and the beacon together ("Wi-Fi 6 · 5 GHz · Bluetooth beacon on") instead of two. If something is wrong (Wi-Fi off, Bluetooth off, beacon waiting), that part stays yellow and may take a second line: it must not be cut off.
- **"Scan with Velox on the other phone (Home ▸ Scan)" goes down,** just above the bar with Scan code, My code and Settings. All messages about codes stand there.
- Found with it: that line is a leftover. It belongs to "My code" and stays on the home screen after the code is closed, when there's nothing to scan any more (`QrPair.closeMine` doesn't clear `myStatus`). So: under the code while it's open, gone when it closes. Down there only what's still true ("That isn't a Velox code"), for a few seconds.
- **"Online now" moves up** by what gets free.
- The PC's own corner ("Ready to receive") the same way: the name, one line under it.
- Seen while drawing it: with nobody online, "Online now" and the lines under it slip to the middle (the list is only as wide as its widest line). Fix: the list takes the full width.

## 0.2.5/9. The background: the fire V is back, and it stays (user, 25 Dec 15:21)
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

## 0.2.5/10. Cleaner glass (user, 25 Dec 15:40: "why does it look frosted? … the effect is not very smooth")
- **Why:** since v0.2.1 the phone lays a fine grain over every glass card (`Wall.grain`, 35 %), on purpose, like frosted glass. On a sharp screen it looks like dirt, and it turns black glass slightly grey. The backdrop is also only 1/8 of the screen's size and enlarged roughly. The PC has no grain.
- **Fix:** no grain. The backdrop at 1/4 size, no blur on top (the fire is blurred already), enlarged smoothly and drawn whole behind each card, moved by the card's exact place (proven in the drawing: the dark line at the bottom is gone). The dark line at the bottom of some cards goes with it (section 9).
- **PICKED (25 Dec 15:47): C clear**, the fire shows through a little, with the chat bubbles **a little darker** so an arrow behind them doesn't disturb the text. Keep the see-through effect, only toned down. **PICKED (25 Dec 15:55): 2 = 50 % black over the glass** ("keeps the transparency and does not distract"); it was 20 %. Only messages and file cards in the chat; home rows, bars and buttons stay at 20 %. The PC the same (`Glass.Kind="chat"` and `"mine"` on `test/look` still have 35 % there: set both to 50 %, 128 of 255). A message still waiting to be sent (`dim`, 45 %) must stay darker than a normal one: 65 %.
- Home rows, bubbles, file cards and the speed panel all use the same glass, so all change together.

## 0.2.5/12. Share Velox comes up to the home screen (user, 25 Dec 16:38)
He wanted to give Velox to a phone that doesn't have it (24 Dec) and couldn't find the way. It never went away (since v0.1.21), but it's buried: Settings, far down, below "Lab".
- **His decision:** in the bottom bar, between My code and Settings, with a share arrow: Scan code · My code · **Share Velox** · Settings. It opens the same window as today. The card in Settings goes.
- **The label says "Share Velox", never only "Share"** (my advice): with "Share" alone people would tap it to send a file.
- **All four icons yellow** (user, 16:40: "fetch the same theme with yellow icons"); the labels stay white. Today only Scan code is yellow.
- **PICKED (25 Dec 16:49): 2**, Android's share sign (three dots), "to match the whole Android thing".
- Four labels fit on a normal phone. On a small one (320 dp) with large text "Share Velox" takes two lines: centre them (in the drawing they stand to the left).
- PC: it's in "Pair with QR" ▸ "Phone doesn't have Velox? Get the app", one tap from the start. Stays there unless he says otherwise.

## 0.2.5/13. The line under the name: signs instead of words (user, 25 Dec 16:49)
Replaces the line in section 8 ("Wi-Fi 6 · 5 GHz · Bluetooth beacon on").
- The Wi-Fi sign in yellow, then the numbers in yellow: "6 · 5 GHz" (an old Wi-Fi without a number: only the band).
- The Bluetooth sign alone: blue = the beacon is on, grey = off (his words). My addition, drawn that way: off is also **crossed out**, so it doesn't hang on the colour alone. The same for Wi-Fi off: crossed out, no numbers. This grey is his own exception to "no grey".
- A tap on a sign that's off opens the way to turn it on, and says why if something else is wrong (a missing permission, the phone can't send a beacon). Without that, a grey sign wouldn't tell the reason.
- The PC's corner the same; a cable gets its own sign.
- **Added (user, 27 Dec 01:36):** while Bluetooth is off, "Velox works better with Bluetooth" stands under the signs in glowing yellow letters until it's on again (built in 0.2.5.2, point 7, and kept in the new look).
  - **PICKED (user, 27 Dec 01:58): the strong glow,** drawn in `docs/art/v0.2.6/home-bluetooth-off.png` and `home-bluetooth-three.png` (Bluetooth on; off; off when Velox is opened, with the bar).
  - Under the signs, starting where they start: 16.5 sp, bold, #FFE672, with a glow in four layers (3 dp #FFD21A; 9 dp rgb(255,200,20) 95 %; 20 dp rgb(255,160,10) 85 %; 34 dp rgb(255,130,0) 50 %). The crossed-out sign stays above it. Bluetooth on: no line, no empty space.
  - On a small phone or with large text it takes two lines, it's never cut off.

## 0.2.5/15. The router becomes yellow, calmer buttons in the speed test (user, 25 Dec 16:55)
Teal doesn't fit the fire. "The router is our safe choice, therefore it can go with the original theming of Velox."
- **Router = Velox's own yellow (#FFD21A)** everywhere on phone and PC: badge, line under the name in the chat, speed test, logs. It replaces teal (#2DD4C4, text #5EE6D8). **Wi-Fi Direct stays violet, a little darker (user, 17:12)**, and one shade for text, bars and signs. **PICKED (17:14): 2, #A07AFF** (as strong as the yellow and the orange, further from Bluetooth's blue). **Hotspot = a really bright orange, #FF8A1F** (was #F26B1D): as far from the error red as from the yellow (measured).
- Drawn with both yellows and sent: Velox's own (my advice) and Muse's gold (#E8C476), which turns grey-beige on the small dark badge. **PICKED (17:02): Velox's own yellow.**
- Muse's blue for Wi-Fi Direct isn't used: blue is Bluetooth's.
- Yellow also means "tap here" and "FASTEST". So that they don't mix: the router's badge is never a solid yellow area, and in test results only the router's sign is yellow, its name and speed stay white unless it won.
- **Speed test buttons:** the picked route and "Test" are glass like the others, no longer solid yellow, with a yellow edge and yellow words, so it's still clear what's picked and what starts it (my addition). "Stop" stays solid red. The PC's Test button the same.

## 0.2.5/16. The bar shows the route (user, 25 Dec 17:02)
"No more progress bars in yellow unless they are sent by the router. … The progress bar will tell me exactly which route was used."
- **The bar, the line with the speed and the route's name on a file's card wear the route's colour**, on phone and PC, in the chat and wherever a transfer's bar shows (the row on the home screen, the PC's list, the route bars in "Send to", the notification's colour). "via …" stays as words, so it never hangs on the colour alone.
- **A file that changed roads shows it (my addition, drawn):** the first part of the bar yellow, the rest violet, "via Router, then Wi-Fi Direct". Needs a new small list on the transfer: where each route began (saved with the chat, sent along so both devices show the same). Older cards have one route, so one colour.
- **Stopped or failed (user, 17:09): the part that got there keeps its route's colour, only the rest is red,** "because that's the one that did not make it". The word "Stopped" or "Failed" is red too; the line with the speed keeps the route's colour. After Resume the red goes, and the bar goes on in the colour of the route it goes on with. In the row on the home screen the same. Waiting, nothing moved yet: no colour. Paused: the route's colour, dimmed. The update's bar isn't a route: it stays yellow.
- The same three colours in every log, on both devices.
- **The lines under each route in the PC's speed test (user, 26 Dec 04:16: "still showing all in white").** Found: they have one fixed pale colour in `MainWindow.xaml` (`Lines`, `TextLo`); only the full log below and the "What happened" window know the routes, in the old colours. All of them take the colours from one place (`RouteColors`), the speed numbers stay white, a line about a problem stays red. The phone has the same fault (`Ui.kt`, the running route's steps, `TextLo`): fixed together.

## 0.2.5/17. FASTEST burns (user, 25 Dec 17:02: "some sort of fire glowing out of the word")
- Drawn with real app code and filmed: heat rises from the letters, cools and flickers; the word itself stays still, light yellow with a thin dark edge, so it stays readable. The film is the approved kind of look, once he says so.
- A small field of numbers (156 × 60), no shader: works on Android 8 and up, and the same way on Windows. About 1.3 ms a step on the build machine, 30 steps a second.
- **It burns for 5 seconds, then stays as a still picture of the flame (user, 17:12; first said 10).** Again for 5 seconds when the speed test is opened again. Only the newest result burns, older ones in the chat keep the still flame. With battery saver, or animations switched off in Android or Windows: still from the start.
- "About the same" (no winner): no fire.
- The code: `tools/look/Fire.kt` and `tools/look/preview.patch` (all of today's drawings) on the branch `test/look`.

## 0.2.5/22. "Open" on a card with several files (user, 26 Dec 04:48: "Which one does it open? I sent 3 files.")
Today it always opens the first one in the order they were sent, and doesn't say which, on the phone and on the PC. The others can't be opened from the card at all (a received folder has no Open).
- **One file:** "Open" opens it, as today.
- **Several:** the button says **"Open…"** and shows a small list over the card: every file with its picture or sign, name and size, in the order they were sent; a tap opens that one. The list stays there when you come back, so the next one is one tap away. Long press (PC: right-click) on a line: share, show in folder.
- A file that was moved or deleted since is crossed out in the list, the others still open.
- Many files (over 50): the list scrolls, with a search line on top. A received folder: the same list, with the folders' names.
- The same on the card of the device that sent them, and on the PC.
- The list is the same piece as "The folder inside Velox" (0.2.6, section 2): built once, for this card's files now, for the whole folder later.

## From 0.2.5.1/1. A line in the chat when the other device closed the link (Milo, 26 Dec)
"Eyad RM11 left the chat: Wi-Fi Direct closed." Silent, on the device that didn't leave.

# Small fixes for 0.2.6 (user, 27 Dec 05:55: "For 0.2.6, unless it's quick")
**All of it (F1 to F17) is built into 0.2.5.3** (word "build" from Eyad, 27 Dec 10:36), on the phone and on the PC. What was decided while building stands at the end.

**Rule for every fix (user in Pachat, 27 Dec 06:34):** for all Android devices, not just the Red Magic. The device names below only say where something was seen.

## F1. The router's speed after 5 seconds reads too high
**Seen, P30 Pro sending to the Red Magic:**
| File | Read after 5 s | What the router did after that |
|---|---|---|
| 27 Dec 03:29:53 | 20.3 MB/s | 14.0 to 14.9 (whole file 14.8) |
| 26 Dec 03:38:16 | 16.8 MB/s | 9.9 in the first 10 s, then 12.8 (Wi-Fi Direct was being set up meanwhile) |
| 26 Dec 04:40:56 | 15.4 MB/s | no proof: Wi-Fi had gone off 0.6 s before; afterwards 14.3 and 18.9 |

**Why (code):** `Mover.watch5` returns the average of only the last 3.5 s, so one burst decides. It looks again only while the speed *rises*: when the second look is much lower, it stops there and keeps the burst in its average. Seen at 03:29: about 71 MB in those 3.5 s, about 25 MB before them.
**Not known:** whether the burst is real or the receiver's progress reports arrive late and then all at once (`shown()` on the sender is what the receiver confirmed). The fix covers both; one log line with the speed second by second would tell.

**What it does to Auto:**
- The router looks faster than it is, so a change saves less on paper. 03:29: "saves 19 s", with 14.6 MB/s it's about 35 s. That can keep a file on the router that should have moved, and the question shows a wrong number.
- `Auto.note` keeps the reading: half old value, half new, or all of it without an old one. The end of the file corrects it only by half when the file is under 1 GiB (03:29 was 935 MB), and not at all when the file moved to another route. The router's value counts for an hour. `onLink` does the same for Wi-Fi Direct and the hotspot, and those count for 7 days.

**Fix:**
1. `watch5` goes on until two looks in a row are within 10 %, up or down, 10 s at most, and returns the lower one. A router that's clearly slow or fast still answers after 6 s.
2. The reading decides for this file only. It's kept only when nothing is known yet, and a finished file with a steady speed over 10 s or more replaces it whole, whatever its size.
3. A file that moved writes down the router's steady part too, from the seconds before the move.
4. The log line shows the looks: "router 14.6 MB/s (looks: 20.3, 14.9, 14.6)".

**Check:** the rule as a unit test with the 03:29 numbers, then P30 Pro to Red Magic, 1 GB on the router: the reading within 10 % of the finished file.

### F1b. A finished file's speed goes to the wrong route (user, 27 Dec 06:04; from an older chat, checked in the code)
Built into 0.2.5.2, by Claude. `Pace.steady` looks at the last 90 seconds of the file, whatever route they ran on, and `record` writes the result down for the last route only. The samples are never cleared or marked. Phone (`Mover.kt`, `PhoneRoutes.record`) and PC (`Mover.cs`, `Routes.Record`) alike.
- **Ends on the router after Wi-Fi Direct** (put back, link broke, picked by hand). Calculated with the real formula: 20 s at 62 MB/s, then 40 s at 14.6 gives the router **62**. The slow part is even thrown out, because it's under half the best.
- **What follows:** the next big file believes the router is as fast as Wi-Fi Direct and doesn't set it up at once. It still looks after 5 s, reads the real speed and moves then, so a wrong number costs seconds there, not the whole file. The value counts for an hour, as "a fast router" for 7 days. A new speed test replaces it.
- **Not a bug after all (the older chat, 27 Dec 06:07; Claude had it wrong):** `noteStart` counts the router seconds while Wi-Fi Direct is being set up. They belong in there: `gigabyte` and `saves` are bytes / full speed + start, and on Auto you really wait for them. Real file, 27 Dec 03:28:54: 1.27 GB, on Wi-Fi Direct after 6.8 s, 62.3 MB/s at the end, so a start of 8.0 s; 1270 / 62.3 + 8.0 = 28.4 s, and it took 28.4 s.
- **What does spoil the start time:** a file sent while Wi-Fi Direct is already open has no start, and is still written down, as 2 s. Same night, 03:32:34: 368.8 MB in 5.9 s at 62.8 MB/s. One such file turns 8 s into 5, a second one into 3.5, and the card then promises less time than the next first file takes.

**Fix:**
1. Every sample carries its route. `steady` uses only the ones since the last change of route, and says 0 when there are fewer than 5.
2. `record` uses bytes and time since that change too, for the average as well as the steady speed.
3. At a change, the route that's left gets its own steady part (this is F1, point 3).
4. `noteStart` only for a file whose link was set up for it, and got up normally. Left out: the link was already open, the route was changed by hand, the link broke, or it needed more than one try. It keeps using the whole file's bytes and time, not those since the change (point 2 is only for the speed).

**Check:** unit tests: Direct then router gives 14.6 for the router and 62 for Wi-Fi Direct; router then Direct (the 03:28 file) gives a start of 8.0 s; a file on an open link leaves the start alone. Then one file moved back to the router by hand on real phones.

## F2. "Leave …?" closes by itself when the link is gone
The question is only about closing the link. When `Visit.asks(p)` isn't true any more (link gone, or a file started meanwhile), the box closes and you go where you were going, as if there had been no question. Phone: watched in `Ui.kt` beside `leaving`. PC: `VAsk.Show` waits for a click, so it gets a "still needed?" check twice a second.

## F3. "Nearly done" only when the bar is nearly full
Today it's said whenever under 45 s are left by the estimate, so in the virtual test it stood beside a bar at about 70 %. It also stays there when a test waits minutes for a tap.
- "Nearly done" only from 90 % of the bar on. Before that, under 45 s: "less than a minute left".
- Past the estimate and still running: "taking longer than usual", or "waiting for a tap" when that's what it waits for.
- One place each: `SpeedState.leftText` and `Race.LeftText`, so the home screen and the test panel say the same.

## F4. Getting onto Wi-Fi Direct faster while a file runs (log 27 Dec 06:26, 0.2.5.2, P30 Pro to Red Magic; Milo and Claude)
Not built. 913.6 MB in 51.8 s: 35 s on the router (170 MB), then 744 MB in 17 s over Wi-Fi Direct.
- **First join: 14 s for nothing.** `looksFirst()` only searches on a phone that has failed before. The P30 Pro hadn't since the update, so it joined blind. The next try searched, saw the group after 3.1 s and was in after 2.6 s.
- **Then two ways that can't work quietly** (as ordinary Wi-Fi, and the other way round), refused because they'd take a phone off the router, and a fixed 10 s wait in `Mover.go`.
- **Meanwhile the router did 3.8 to 7.5 MB/s;** the same phones did 13.4 to 14.9 at 03:30 with nothing being set up. Most likely the setting up itself, not proven.

**Fix:**
1. Every phone: 5 s for the blind join, then search and join once more, in the same try. How long to search: F14. Known to need it: search first, as today. (P30 Pro logs so far: nearly every join that worked took 3.5 s or less, one took 10.3 s.)
2. For a running file, skip a way that's known to need a tap or to leave the router, and don't write "needs a tap" for a refusal of Velox's own.
3. After a failed join the next try comes at once when the file flows; the 10 s only from the second failure on.

**Check:** P30 Pro to Red Magic, 1 GB on Auto, three times: on Wi-Fi Direct within 12 s each time.

## F5. A test round that contradicts itself is repeated (same log)
Wi-Fi Direct, P30 Pro to Red Magic: warming up 63.9, measured 18.2 MB/s, and the file then did 44.7. The other host: 8.0, then 67.4. Only the second round counts, and "once more" only runs when two *routes* are close (`decides`).
- When two rounds in a row are more than 1.25× apart, up or down, that route is measured once more, 4 rounds at most; the two closest rounds count. Also seen rising (log 07:36, P30 Pro to the Dell's hotspot): 15.5, then 32.7, and the real file did 42 on average, up to 50.
- Log only: a reused result ("the same link as Wi-Fi Direct") doesn't count again in "toward the host".

## F6. The first file after the move is slow: the router's leftovers (Eyad's find, logs 27 Dec 06:44 and 06:55; Milo and Claude)
Not built. P30 Pro to Red Magic, same channel (36):
| File | Way | Overall |
|---|---|---|
| 06:24, 06:40, 06:42 | router, then moved to Wi-Fi Direct | 17.6 / 25.8 / 24.0 MB/s |
| 06:41, 06:42, 06:43 | started on the open link | 64.6 / 64.0 / 59.4 MB/s |
| 06:50, 06:51 | Wi-Fi Direct picked first, channel 149, so hopping | 38.4 / 38.4 MB/s |

**Cause (code + logs):** `Attempt.arrived` only sets `drain` on the old lane. What its 8 streams hold (one 2 MB piece each, plus 4 MB in every send buffer: about 48 MB) still goes over the router, in the same air, until `goodbye` gives up after 10 s. All three slow files: "Router stopped carrying … (no goodbye at the end)" and 24, 23, 22 pieces sent again. 03:29 last night: the router finished cleanly, no such line, 47 then 62 MB/s at once.
**Proven (the older chat, 07:22, checked):** the old pieces go on arriving after `close()`. `handleData` adds a piece's waiting time to `netNs` only when the whole piece is there, also for one it already has. The file's 8 streams alone give about 100 %. At 06:43 the router was closed at about :13; the Red Magic's window from :21 to :31, which starts 8 s later, still shows 214 %. After the clean change at 03:29: 96 %.
**Ruled out:** an old connection's bad state (the new lane has its own connections), other stream or buffer sizes (the same), a cold link (06:50 was at speed from the start).

**Fix (phone and PC):**
1. When the new lane is proven, the old one is dropped at once with its queue: `setSoLinger(true, 0)`, then close. That is the fix; a shorter wait alone leaves the queue in the air. Only then is asked what arrived, and the rest goes over the new lane, as `lost` does today.
1b. While a faster link is being set up, the router's streams get small send buffers (512 KB instead of 4 MB, about 4 MB in all), so there's little to throw away. Back to 4 MB when the set-up is given up. To check: a fast router (50 MB/s and more) must not get slower by it.
2. No speed is judged or remembered from the move until 5 s after the old lane is gone (`arrived` in Mover, `onLink`, `better`, `Pace.steady`). 06:43: 13.5 MB/s was read on a link that does 60.
**Check:** the two-phone test with a slowed router lane: no piece lost, every file the same. Then P30 Pro to Red Magic, three first files on Auto: above 40 MB/s overall.

## F7. Wi-Fi Direct lands beside the router's channel (06:50, 06:00)
After a while of rest, the Red Magic answers "internal error" twice to a group on the router's channel; the third request only names the 5 GHz band, and Android picks: 149 (hopping, 38 MB/s) or, by luck, 36 (06:40).
1. A third request with the router's channel before Android may choose (`createGroup`, attempts -1, -1, -1, 0, 1). Not sure that it helps; the log will tell.
2. Speeds are remembered apart: same channel, other channel.
3. Log only: the pace line's "Wi-Fi link" is the router's, not Wi-Fi Direct's. Say so, or leave it out there.

**Open:** the 18.2 MB/s round in the test at 06:20 had no file on the move. Not explained by F6.

## F8. Phone to a PC's hotspot (log 27 Dec 07:36, P30 Pro to Dell; the older chat, Milo and Claude)
6.90 GB, 9 files, all there: 39.6 MB/s overall, 42 after the change. **No leftovers (F6) here:** the phone leaves the router for the hotspot, so its sockets are cut, queue included. F6 is about two devices that both stay on the router.
- The speed follows the phone's link rate (match 0.82 over 16 readings): 43-50 MB/s at 97 and more, 32-40 below. Nothing to fix; why the signal dipped isn't in the log.
- **Fix:** "P30 Pro hops between the router and the hotspot" (`Routes.cs`, the hotspot step) is said without looking whether the phone kept its router. Only with `keptWifi`; otherwise only the PC hops.
- **Fix:** the PC's `[channels]` line says channel 36 for its own hotspot, which is the router's. Ask the phone (it sees 161), or say it isn't known. The pace line's "Wi-Fi link" on the PC: the same (F7.3).
- **Fix:** test lines sent on to the other device keep their direction (07:29:19 on the Dell: turned round). Display only, the saved number is right.
- **Fix:** a change of route that Velox makes itself doesn't count as "broke off" in the log's name.
- **Open:** the first join took 41.7 s, probably waiting for a tap on Android's question; asked Eyad. The second router file fell from 17 to 9 MB/s: cause unknown (no storage, no heat, the link rate explains little).

### F8, the counter-test (Eyad, 27 Dec 07:43): the same 6.90 GB straight on the hotspot
| | Auto (07:33) | Hotspot picked first (07:42) |
|---|---|---|
| Card | 2 min 54 s | 2 min 40 s |
| Before the hotspot carried it | about 13.5 s for 73 MB | 0 (link made before, not on the card) |
| On the hotspot | 6.83 GB, 42.4 MB/s | 6.90 GB, 43 MB/s |
| Average of the 10-second readings | 42.1 (phone's link 89) | 42.3 (phone's link 88) |

- **The 14 s:** about 12 are the start on the router (73 MB there take under 2 s on the hotspot), the other 2-3 are 0.6 MB/s of ordinary difference. **Nothing left for leftovers.** The first readings are alike too: 32.5 / 39.2 / 38.5 and 31.7 / 35.2 / 44.8.
- **From the first tap it's nearly even:** picked by hand, the link took 10.6 s before the file could start, 171 s in all; Auto took 176, and 4 of those were the question waiting for its answer.
- While the Dell's hotspot comes up, its router link crawls (6 MB/s): known, one radio.

## F9. The long log on the PC scrolls with a finger (user, 27 Dec 07:53)
"It's unlike the normal chat … it's scrollable by one hand." On a touch screen the log needs the mouse. **Why:** the chat is a list, and Windows lets lists be dragged by finger. The speed test's panel, log included (`PanelScroll`), is a bare `ScrollViewer`, and those have it off.
- `PanningMode="VerticalOnly"` on `PanelScroll`, and the same on the three others that miss it: the list in `MainWindow.xaml.cs` 665, the Settings window (1582), and the "Send to" window.
- Pulling past the end must not shake the whole window (`ManipulationBoundaryFeedback` handled). A tap on a button or on "Show the full log" stays a tap; "↓ Latest" and following along work as with the mouse.
**Check:** on the Dell's or the SuperX's screen: log, Settings, "Send to".

## F10. The PC app never runs from Downloads (user, 27 Dec 07:53: "even the first run, it should never run from here at all")
He couldn't delete the downloaded file: Velox was running from it. **Today:** at the start it copies itself to `%LocalAppData%\Velox\Velox.exe` and makes the shortcuts, but goes on running from where it was opened (`AutoStart.OnStart`). Replaces "runs from anywhere, as now" of 24 Dec.
1. Opened anywhere else: first thing, before a window, the network or the "one Velox" lock. Copy to the fixed place (an older one that's running is asked to close first), start that one with the same words (`--tray`, …), and end. The download is free after a second or two.
2. The fixed copy is newer or the same: that one is started, or brought to the front if it runs. Nothing is copied.
3. Copying fails (disk full, not allowed): Velox runs from where it is, as today, and says so in the log. Never no Velox at all.
4. The right-click entry, "Start with Windows" and the shortcuts all point to the fixed copy. An update from inside the app goes the same way.
5. **Bug found on the way:** `FileVersion` reads three numbers of four ("0.2.5" for 0.2.5.2). So an older 0.2.5.1 opened later would replace a 0.2.5.2 copy, and every start copies again. Read all four.
6. The run-throughs start the exe from another folder: they get a `--here` that skips this.
**Check:** open the download, then delete it while Velox runs; first start on a clean PC; update over a running older one, in the tray too; an older exe opened later; whether Windows asks again about a file from the internet.

## F11. When the router keeps two devices apart (A15 and Red Magic, 27 Dec 08:24-08:34; three logs, settled 08:36)
**Velox did ask for Bluetooth, and the file went over it.** The earlier versions of this section (Cancel; the Red Magic as the sender) were guesses, and wrong. The A15's own log:
| Time | What |
|---|---|
| 08:24:24 | "isn't passing anything": three calls to the Red Magic had failed |
| 08:24:35 | the file waits |
| 08:24:41 | asks Android to turn on Bluetooth; on about 6 s later |
| 08:24:58 | the Red Magic is heard over Bluetooth |
| 08:25:02 | another 5 s of trying the router |
| 08:25:10 | sent over Wi-Fi Direct, about 36 s after the tap |
| **08:25:13** | **"both are on the router again": Velox closes the link that works** |
| to 08:34:01 | not connected at all, every call fails |

**The router, not Velox:** "No route to host", so the A15 got no answer from the Red Magic at the Wi-Fi level. It was over at 08:34:01 by itself. Bluetooth was switched off 3 and 8 s **after** that, so it isn't what helped.

**Fix, phone (and PC where it does the same):**
1. **BUG: the link that works is closed.** `watch` in `PhoneRoutes` takes "heard over the router" for "both are on the router". Hearing isn't reaching. It only closes when a call over the router got through; and after "isn't passing anything" the link stays until that, or until the usual 5 minutes.
2. **No waiting for a router that's known to be stuck** (`stuckAt` in the last 5 minutes, nothing got through since): Bluetooth is asked for at once instead of after 6 s, and `autoConnect` skips its 5 s of router. About 36 s become about 20, most of it the tap and Bluetooth's own search.
3. The card has a "Turn on Bluetooth" button for as long as the file waits and Bluetooth is off.
4. Words: "Files go another way meanwhile" only when there is one; with Bluetooth off: "Turn on Bluetooth, and files go another way."
5. A weakness seen in the code, not the cause here: Cancel on the home screen's hint also switches off the question for a waiting file (`Radios.mayAskBt`). A waiting file with no other way asks once anyway.
**Check:** two phones, the router blocking them (broadcasts through, calls not): the file goes over Wi-Fi Direct, the link stays, a second file goes at once; the router works again: the link closes, the next file starts on the router.

## F12. Pause stops at once (same logs, the older chat's numbers)
**Passed on real devices:** pause and resume with Bluetooth off, A15 to Dell, three times, 1.81 GB. But after each Pause 67 to 73 MB still went out (08:21:57, 08:22:28, 08:23:10; checked), up to 9 s on the router. The same queue as F6: `stream` ends its piece, then `goodbye` waits up to 10 s for the rest.
- After Pause a stream gets 1 s, then it's dropped with its queue (`setSoLinger(true, 0)`). The pause itself is told over the control connection, so it doesn't depend on the stream. What was thrown away is sent again after Resume: nothing is lost, a few MB go twice.
**Check:** pause and resume ten times on a slow link, both directions, phone and PC: every file the same, the bar stands still within a second or two.

## F13. Bluetooth is back at once when it's switched on, and looks faster on the home screen (user, 27 Dec 08:40)
Red Magic, home screen: after Bluetooth was switched on, the beacon's line showed a failure with a 1 in it and stayed so. He went into a chat and out again: "on".
**Certain (code, `Beacon.kt`):**
- Velox only looks every 10 s whether Bluetooth is on (`tick`). It isn't told when it's switched.
- Looking (scan) and being visible (advertise) share one line of text. "on" is only written when *advertising* starts, and that's only started again when the name, network or route changed. So one failed scan stays on the screen even when the next one works.
- Nothing of it is in the log.
- When Bluetooth goes off, the old scan is never stopped (`stopScan` is only called by `lowPower`).
**Settled by his video and log (Red Magic, 08:42-08:43, 60 s):**
| Second | What the screen shows |
|---|---|
| 0-8 | "Bluetooth beacon: on" |
| 9 | "scan failed (code 1)", and it stays |
| 34 | a message to the P30 Pro has gone over Bluetooth (3.1 s) |
| 35-36 | **the P30 Pro is gone from the list** |
| 37 | it's back, the line still says "failed" |
| 43 | Wi-Fi off |
| 55-58 | "on" again; Dell, A15 and P30 Pro all there, over Bluetooth only |
| 59 | "failed (code 1)" again |

- **The search does run:** with "failed" on the screen for most of the minute it kept hearing the P30 Pro, and with Wi-Fi off it had all three devices.
- **Velox believes it doesn't:** the log's battery line says "beacon on 0 min" for 9 minutes, 5 of them with Bluetooth on. `running` is set to false by code 1 ("already started"), so every 10 s Velox starts it again and gets code 1 again, for good. It begins when Bluetooth is switched off and on: the old search was never stopped, and Android goes on with it. "On" only comes back when the signal is restarted (here: Wi-Fi went away), and is gone at the next 10-second look.
- **The stumble is real too:** the P30 Pro was missing for about 2 s right after the message over Bluetooth, so no signal had been taken from it for 15 s. Most likely the message's own connection: while it's open, a phone sends no signal, and the other one listens less. Not proven.

**Fix:**
0. After code 1: stop the old search, start a clean one, once. Then it's one search that Velox knows about, and the 10-second round of failures ends.
0a. A message, or any connection over Bluetooth that worked, counts as a sign of life like a signal does: a device never vanishes from the list right after talking to it.
0b. **A watchman:** home screen open, Bluetooth on, and nothing at all heard for 20 s though a device was there within the last 5 minutes: the search is started afresh, once every 30 s at most. In the log: "Bluetooth heard nothing for 20 s: search started afresh", and whether that helped.
0c. A device found over Bluetooth stays on the home screen for 30 s after its last signal, not 15, so one missed signal doesn't make it blink. Connecting over Bluetooth still wants a fresh one.
1. Bluetooth switched on or off: known at once (`ACTION_STATE_CHANGED`, already listened to in `Platform.watchSwitches`), started within a second. Off: the scan, the signal and the service are closed properly.
2. Before every start the old scan is stopped. After a failure: again after 1, 3 and 10 s. Never more than 4 starts in 30 s: Android silently blocks an app from 5 on.
3. Two states, one line: "on" only when both work, and a success clears an old failure. On the screen plain words, no codes: "Bluetooth: starting…", "Bluetooth: trying again…". The code goes into the log.
4. **Home screen open:** the strongest scan mode (`SCAN_MODE_LOW_LATENCY`, looks without breaks; today `BALANCED`, about a quarter of the time). Not during a file or a test (Bluetooth and Wi-Fi share the antenna), and back to today's mode when the screen goes off, a chat is open or after 2 minutes.
5. PC: the same for switching on (`Radio.StateChanged` instead of every 10 s) and for the line's text.
**Check (Eyad's dot test, 27 Dec 08:46):** Bluetooth off and on, Wi-Fi off, send a dot. It arrives, the line says "on", and nobody vanishes from the list.
**Check:** home screen, Bluetooth off and on five times: "on" and a nearby phone found within about 3 s each time, no chat needed; the battery line of an hour with the home screen closed as before.

## F14. The Red Magic gives up on the S9's group one moment too early (log 27 Dec 10:04 and two videos)
Eyad: "It still gave me the same error of the Wi-Fi Direct." Only with the S9 as host; with the Red Magic as host it worked without a tap (0.6 s). **Claude's mistake in 0.2.5.2:**
| Red Magic's clock | What |
|---|---|
| 09:59:34.2 | searches for the S9's group |
| 09:59:39.3 | not in the list after 5 s: gives up. **Android was never asked to connect** (`joinP2pNow` throws when `seek` is false) |
| 09:59:39.3 | goes over to joining as ordinary Wi-Fi, and searches again |
| 09:59:44.2 | **sees the group, 4.9 s after that** |
| 09:59:44.5 | asks for a tap |

One search takes about 5 s on this phone, and `seek` stops after exactly 5 s. When the group was in the list, a fresh one, the way that needs no tap was already given up. Earlier logs: with a fresh list the Red Magic gets in within 0.3-1.2 s.

**Fix, every Android phone:**
1. `seek` waits for two whole searches: a new one is asked for as soon as the first comes back without the group, 12 s at most. A file goes on over the router meanwhile.
2. The ordinary Wi-Fi way sees the group (`seen after …`): first one quiet Wi-Fi Direct connect (3 s), and only then the window that asks for a tap.
3. Android refuses the search: connect anyway, as today.
4. The red line only when both failed.
**Not proven** until the two are tested again. **Check:** S9 hosts, Red Magic joins, five times: no tap.

## F15. The speed test now reads too low (same log; also 07:36)
| Route | Test | Real file |
|---|---|---|
| Router, Red Magic to S9 | 79.5 | 101 and 96.1 |
| Wi-Fi Direct, Red Magic hosts | 66.3 | 89.6 |
| The Dell's hotspot, from the P30 Pro | 32.7 | 42 |

0.2.5.2 took the numbers down because they were about 20 too high; now they're 20-30 % too low. The rounds are over while the speed still rises. F5's rule covers it: go on until two rounds in a row are close (1.1x here, 4 rounds at most). Also the time for 1 GB: the card said 14 s for the router, 2.40 GB took 23.6 s.
**Check:** test, then a 2 GB file on the same route: within 10-15 % of each other, three pairs.
**Auto was right anyway:** it stayed on the router, the fastest way here (the two talk directly over it). Nothing moved, so F6 couldn't show in this test.
- Log only: "saves 1 s" is said for routes that are slower. Then: "would take longer".

## F16. The results say who hosts (user, 27 Dec 10:15)
"Try to separate the results of the test between who's hosting and who's joining … You can't just tell me that the hotspot was fastest. Who's the fastest? Who's hosting?" Agreed (Claude, Milo).
**Today:** one row for each route, with the host Auto takes; the other host is one grey line below. "Hotspot is fastest" doesn't say whose. And the S9's group, joined as ordinary Wi-Fi, is measured once and stands under both Wi-Fi Direct and Hotspot.
1. **One row for each link that was really measured**, route and host in its name, both directions:
   - Router (direct between the phones)
   - Wi-Fi Direct · Red Magic hosts
   - Wi-Fi Direct · S9 Ultra hosts
   - Hotspot · Red Magic hosts
   - Hotspot · S9 Ultra hosts
2. **What it costs stands on the row:** "no tap", "needs a tap", "the Red Magic leaves the router".
3. **A link measured once is shown once.** The group joined as ordinary Wi-Fi is the hotspot row of that host; its Wi-Fi Direct row says "couldn't join without a tap", without a borrowed number.
4. **The line on top names the host and the direction:** "Fastest: Hotspot, S9 Ultra hosts, 95 MB/s to the S9 Ultra. Auto takes the router: nobody has to tap or leave it." FASTEST and AUTO'S PICK stand on exactly one row each.
5. The same on the PC, in the panel while the test runs, on the card in the chat, in "Compare with the last test" and in the log.
6. Phone: the two rows of a route stay together under its colour, so the card doesn't get much longer; the time for 1 GB on each row.
**Check:** the 10:04 test's numbers as a sample: five rows, none twice, one FASTEST, one AUTO'S PICK.

## F17. The three routes: new colours and one order, already in the next build (user, 27 Dec 10:30)
"Just those, not building any UI, anything else in the UI other than the colors of the 3 routes that we decided before." Agreed by Claude. **The rest of the new look stays in 0.2.6.**
1. **Colours**, as picked on 25 Dec (section 0.2.5/15): Router #FFD21A (was teal), Wi-Fi Direct #A07AFF (was a paler violet), Hotspot #FF8A1F, the really bright orange (was #F26B1D). Phone (`RouterCol`, `DirectCol`, `HotspotCol`, `routeTextCol`) and PC (`RouteColors`), one shade each for signs, bars and text, logs and the busy glow too.
2. **One order everywhere: Router, Wi-Fi Direct, Hotspot** ("Auto" or "All routes" before them). To change on the phone: the route menu at the top of the chat (`Ui.kt` 1805) and the buttons in the speed test (1397). PC: the same two. "Send to" and the results have it already. What Auto tries first with a PC is a rule, not a list: unchanged.
3. **Comes with it (Claude; waiting for his word):** the bar on a file's card wears its route's colour. Today every bar is yellow, so with a yellow router every file would look like it went over the router. Only one colour for a file, the one it's on; the bar with two colours stays in 0.2.6.
4. From section 15 what's needed so yellow stays clear: the router's badge is never a solid yellow area, and FASTEST and AUTO'S PICK keep their words.
**Check:** pictures of the home screen, chat, route menu, speed test and card, phone and PC, each route once.
**Passed (Eyad, 10:30):** the busy row's glow on the S9: "exactly the way we agreed on. Looked perfect, beautiful."

## What was decided while building 0.2.5.3 (Claude)
- **F1.3, small change:** a file that moves writes the router's part down only from the seconds in which no link was being set up next to it. Setting one up slows the router to a half or less, and that number would be wrong for an hour.
- **F4:** "never in the group" ends after 5 s, then one search and one more try of 6 s, in the same attempt. Android is always asked to connect, whether the group was seen or not.
- **F4.2:** when Velox itself refuses to take a phone off the router, that's remembered for an hour, not for good.
- **F5/F15:** the first second of every round isn't counted (a new field, `skip`, on the measuring connection; an older Velox ignores it). The two closest rounds may include the warm-up when the next one confirms it.
- **F6:** what the old link still held is only asked for once its streams have ended. Seen while writing: a piece just being read when a link died could have been forgotten; that's closed too.
- **F11:** a new call over the router is tried about every 30 s while the other device is only heard.
- **F14:** the count "Wi-Fi Direct connect fails on this phone" starts from zero, because the old one counted searches that ended too early.
- **F16:** FASTEST is always on one row, also when others are close. The line on top says when Auto's pick does about the same.
- **Bluetooth on the PC:** told at once when it's switched. The stronger search is only on phones; Windows has no such setting.


# After 0.2.5.3: first notes from real devices (27 Dec, 14:52 log, Red Magic + P30 Pro)

Not built. Waits for Eyad's "build".

**Eyad's rules for the results (phone and PC, card and panel)**
1. A route's name wears its route's colour, like its sign and its bar. The numbers follow the same rule on every row, not only on the marked ones.
2. One bubble per route. The hosts are two sections inside it, never two bubbles: two bubbles read as two routes.
3. FASTEST and AUTO'S PICK stand next to the number, not on a line of their own. As few lines as possible, so the log below stays visible.

Layout: the route's sign and name once; per host one line (host, mark, number) and one line with both directions. What it costs ("needs a tap") goes on the direction line. "no tap" is the normal case and isn't written.

**Auto's pick contradicted FASTEST**
- `Hosts.auto` → `order` → `speed()` compares each host's best numbers ever (`fwd`/`back`), not this test's. The card then calls that "about the same".
- A real file asks `fit()` with a direction and uses `lastFwd`/`lastBack`. After this test: Red Magic → P30 Pro would take Red Magic as host (40.9 to 39.4), P30 Pro → Red Magic would take the P30 Pro (33.7 to 31.7). So the mark wasn't what a file to the P30 Pro would get.
- Fix: `auto` uses the last test's numbers. Among hosts that need no tap, FASTEST is also Auto's pick. Hosts less than 15 % apart count as the same for both directions; a bigger difference one way is said in words ("files from P30 Pro: P30 Pro hosts").

**Hotspot with the P30 Pro hosting: two faults, neither is the length of the wait alone**
- First question (group as a hotspot, 14:50:39.8): no trace of it in the P30 Pro's log, the next one is there. It was sent 0.4 s after the two heard each other again, while the P30 Pro was still reconnecting (its Wi-Fi came up 14:50:41.6 by its own clock). Probably lost with a dying connection; the log doesn't prove it. Red Magic waited 15 s for it.
- Second question (local hotspot): it did open, 14:50:57.8 by its clock. But this phone loses its Wi-Fi when its hotspot opens, and `lohs_create` answers only over that Wi-Fi (`Core.send`). The answer has no way back, however long the other one waits.
- After that the hotspot stayed open for its 60 s idle time, so the P30 Pro was off the router until 14:51:59 for nothing.
- Fix, for every phone: a question gets a receipt, and is asked again after 3 s without one. A phone that can lose its Wi-Fi answers over Bluetooth; without Bluetooth the test says so instead of trying. If the answer can't be delivered, the hotspot closes at once.

**15:07 log, same phones: files are right, the test isn't**
- Proven: the move router → Wi-Fi Direct (8 pieces resent, the rest of the first file averaged about 67 MB/s), joining without a tap, 63 to 65 MB/s on Wi-Fi Direct both ways, 80.6 MB/s on the hotspot.
- The test said 40.9 / 39.4 / 36.7 for these links. Eyad: both phones were in his hands the whole time, so not distance. The radio did differ (signal -47 dBm in the test, -23 dBm at the hotspot file; the P30 Pro's router link 36.5 against 65 to 81 MB/s), unexplained. Main suspect now: the test's way of sending (3 s rounds, new connections each round, `TEST_BUF` 1 MB against `SOCK_BUF` 4 MB; a round's time runs until its slowest stream has ended). Fix either way: the test sends over a file's own lanes and buffers, connections kept, one longer run each way, and only the steady middle counts. Check on devices: a 2 GB file, the test at once, the same file again.
- The host calls a file over a chosen hotspot "Wi-Fi Direct · joined as Wi-Fi" (`howText`), the other phone "Hotspot". Both say Hotspot.
- "pace" lines: a line that spans a change of route mixes both; start a new one at the change. "waiting for the network" never over 100 %.
- Coming home after the hotspot: Eyad tapped Android's Wi-Fi window on the P30 Pro himself, about 3 s after it opened. Not known whether it would have returned alone; he's asked to leave it for 30 s once.
- For Eyad to decide, after the test's numbers are honest: when Auto asks about the hotspot. Today (`Auto.decide`): it has to save 30 s and a quarter of the remaining time, setup included. For very big files that means a third more speed; the 15:07 files (65 against 81 MB/s, about 20 % less time) wouldn't bring the question at any size.

**15:24 log, second test the same afternoon**
- Eyad's rule for judging a speed test from now on: test, then a file, then the test once more.
- The same test now read 80.8/69.0 (Direct, P30 Pro hosts; before 39.4/33.7), 60.1/61.5 (Direct, Red Magic hosts; before 40.9/31.7), 59.9/76.1 (hotspot, Red Magic hosts; before 36.7/31.2). So the test's way of sending isn't what held it at 40, and it's no longer the main suspect. The P30 Pro's router link was 36.5 MB/s at the first test, 67.6 at the second. It was on battery during the first, on the charger for at least part of the time after. A lead, not proven. For the log: each round and each "pace" line also says the signal, the link's rate, and charging / power saving on both phones.
- **After the test the Red Magic went onto Wi-Fi Direct by itself.** `Core.onDiscovered`: a link nobody owns on our Wi-Fi Direct network is taken as the user's own ("Found an open … link; using it", `linkHow = "external"`). The test had ended 0.3 s before (`SpeedState.running` false), its last network was still up. The P30 Pro removed the group 2 s later; an "external" link is never closed by Velox, so leaving the chat did nothing. Fix: never take a network whose name Velox made or joined itself, nor any while a link is closing; the test counts as running until both phones are home; an "external" link that doesn't answer is dropped at once. Same check on the PC.
- **The tap on the Red Magic** (hotspot, P30 Pro hosts): asked after 5.2 s, Android's list saw the network after 10.1 s. Fix: wait until it's seen, let Velox join once more, only then ask.
- **`Prep.deferredHotspot` took the P30 Pro off its Wi-Fi from 15:17:21 to 15:20:18** (screen off; Android didn't start the hotspot in time). Its card already says it loses Wi-Fi with its hotspot on. Fix: never run it in the background on such a phone; the band is learned at the hotspot step of a test.
- Milo, on the background check: "never strand" can't depend on having seen the failure. Android doesn't let an app switch Wi-Fi back on (Android 10 and newer), so a watchdog alone can't promise it. So: in the background only when Android itself says the phone keeps its Wi-Fi with a hotspot on (Android 11 and newer can say it); anything else, "unknown" included, waits for the hotspot step of a test. And the check gives its hotspot request back after 12 s, whatever happens.
- Milo: battery level, charging and power saving of both phones stand in a test's header.
- **Eyad's rule: one question at a time, across both devices.** In the second test the P30 Pro's Wi-Fi window ("back to your router") and the Red Magic's "join this network" stood side by side. By the log the P30 Pro was home about 6 s before the Red Magic asked; Android's window simply stays until it's closed. Built as: one owner of "the user is needed" per pair, shared over the control link or Bluetooth; the next step starts only when the first phone is home and says so ("Back on your router, you can close this"); the other phone shows "Look at <name>"; every question names its step and the reason. Holds for every question a test or a route setup can ask, phone and PC.
- Charger: Eyad remembers the P30 Pro on the charger in both tests, fast charging near 50 % in the first, slower near 74 % in the second. Its log says not charging and 334 mAh down from 14:44 to 14:52. Unproven either way; the clean retest runs with both phones unplugged.

**15:54 log: clean start, both phones off the charger**
- The test (79.2/72.8 Direct with the P30 Pro hosting, 60.5/60.0 with the Red Magic, hotspots 65 to 78) agrees with the files on Wi-Fi Direct (about 77 to 85 MB/s before the storage fills). Charger ruled out (80.8 with, 79.2 without). The first test of the day (about 40) stays unexplained.
- **The leftover link again, first in the order of work.** (1) 15:44:58, 0.3 s after the test: "Found an open Wi-Fi Direct link", 26 s on a dead link. (2) The file sent then started through `Mover.onLink`; when the link was dropped and the route became the router, `if (ev.route != r) return` ended Auto's part: 20 s at 22 MB/s until Eyad picked Wi-Fi Direct by hand. (3) 15:51:03, P30 Pro, 15 ms after it let go of the hotspot: same line; it then held 192.168.49.1, which became its own address when it hosted. Fix as above, and: when the link a file started on goes away, the router's rules (`auto`) start from the beginning for the rest of the file. An address that is this phone's own is never a route.
- **Settings page:** `Routes.openWifi` uses `FLAG_ACTIVITY_NEW_TASK` only, so Android shows the Settings task as it was left (Velox's storage page). Add `FLAG_ACTIVITY_CLEAR_TASK`. Same for every other settings page Velox opens. Check on Samsung, Huawei, nubia.
- **No coming home in the middle of a test:** the two hotspot legs follow each other. Before the first one closes, the next host makes its group ready to open and gives name and password over the link that's still up; nobody needs the router in between. One way home at the end, one question at most.
- The P30 Pro (Android 10) was off the router for 147 s after the hotspot and came back only by hand. Taken as: this phone needs the tap. Hotspot stays a question, never automatic.
- The join message came after 10.3 s while Android was already changing networks (joined at 14.3 s): not while Android has the network in its list and is still trying.
- A 7.04 GB file: 78 MB/s for about 25 s, then the P30 Pro's storage was 95 to 98 % of the wait (46 to 66 MB/s). The hardware; the card says so already.
- The file back (46.4 MB/s, P30 Pro → Red Magic): network 97 to 100 % on both phones, storage 2 %. Unexplained.
- `PhoneRoutes` "the storage was the slow part": takes the last *finished* transfer, which was still the file before (80 % / 2 % twice). Use the transfer that just ended.
- One time for one file: 22.5 s on the sender, 42.2 s on the receiver (it counted the wait for the new link). Both show the sender's, with the wait named beside it.
- "… isn't passing anything between …" was false (15:53:30): the P30 Pro's calls failed because it wasn't on the network yet (ENONET, ENETUNREACH). Only failures count that happen after 10 s on the router.

**A hotspot left on (Eyad, 27 Dec evening): he had to switch it off by hand on the P30 Pro**
- Fits the 15:24 log: 15:17:20 the background check asks Android for a local hotspot, screen off; 15:19:49, two and a half minutes later (the phone slept), "Android didn't start it in time"; 15:20:18 the Wi-Fi is back on, Eyad had just opened the phone. No line of Velox closing anything in between. The log has no line for a hotspot that arrives late, so that it did is read from the code and from what Eyad saw.
- The hole in the code (`PhoneHotspot.hostLohs`): when the wait ends, the future `f` stays open. If Android delivers the hotspot afterwards, `onStarted` completes `f`, nobody holds the reservation, and nothing closes it: not `stopLohs`, not the 60 s idle watch (it starts only after a success). It stays on until Velox's process ends or the user switches it off.
- Fix, for every phone: giving up is final. A hotspot that arrives after that is closed at once, inside `onStarted` itself. The reservation is stored the moment it arrives, so every way out (failed, stopped, too late, test over) closes it. Each opening and closing gets its log line, with who did it. After every test and check Velox looks whether something of its own is still open. This comes on top of not running the check in the background.
- Same look at Wi-Fi Direct groups (`createGroup` answering late) and at the PC's hotspot.

**Eyad's rule (27 Dec, evening): every route starts clean. No leftovers of any sort.**
- "Before it goes any route, it should check for any leftovers, anything open, and close it, so that you're truly on the router, or at least disconnected from any hotspots or Wi-Fi Direct groups."
- Why today's cleaning missed things: `PhoneSwitch.cleanSlate` runs only around tests, and it believes Velox's own notes (`hosting`, `joinedP2p`, `activeRoute`). What Velox forgot, it can't clean: the late hotspot, the group that was still closing.
- **One gate for every change of route** (a test's step, a pick by hand, Auto, a file, leaving a chat, start and Quit), on both devices at once, over the control link or Bluetooth:
  1. Ask Android / Windows, not Velox's notes: is a Wi-Fi Direct group up (`requestGroupInfo`, `requestConnectionInfo`), is a hotspot reservation or request open, which Wi-Fi is this device on, which addresses are up (`192.168.49.x`, `192.168.43.x`, `192.168.137.x`)?
  2. Close everything that is Velox's, also requests that are still waiting for an answer.
  3. Look again until it's really gone (5 s, then once more, then say in plain words what is still open). Only then the next route may start.
  4. Clean means: on the router, or on no hotspot and in no group.
  5. One log line each time: "clean: on the router, nothing open", or what was found and closed, and who had opened it.
- It costs nothing when all is clean: a file still starts over the router at once. An open link to the same device that a file is about to use isn't a leftover.
- **What's the user's stays the user's** (Milo's guard): Velox notes what was open before it asked for anything. A hotspot the user switched on is never closed (Android doesn't let an app do that anyway); Velox says that it's on and what it's in the way of. A group is Velox's when its name or its request was Velox's; a group of another app (a printer, screen sharing) isn't touched without a question.
- **The link that's open already ("current link"), Eyad's rule (27 Dec, 20:53; replaces what stood here):**
  - **Auto may use it**, also one the user made by hand, but it gets no privileges: the router's rules count for it. Its first 5 seconds are looked at, and when it's slow or its speed drops, Auto goes on to the other routes. Today `Mover.onLink` ends for a link Velox didn't make (`linkHow == "external"`) and when the link goes away: both go.
  - **By hand:** the current link is closed first, then Velox makes the picked route itself. "Manual has been chosen here for a reason."
  - **When the picked route fails:** Velox says why and offers the other routes. With a file waiting, the rule of 24 Dec still counts (the file has to get there): without an answer in 15 s it goes on over the fastest other route. The 15 s are mine, to be judged in testing.
  - Never Velox's own leftover: only a link that answers a real call, that no part of Velox is closing, and that isn't left from a test or an earlier route. Those belong to the clean start.
- Test for the build: after each of these the two virtual phones must be clean, asked from Android itself: a test, a cancelled test, a hotspot that arrives late, leaving the chat in the middle of a set-up, Velox killed with a link open.

**Names (Eyad, 27 Dec): he picked Hotspot and Velox said Wi-Fi Direct**
- What the user picked is what every place calls it, on both devices: the file's line, the chat's steps, the test's card and panel, the notification, the log. Hotspot is Hotspot, Wi-Fi Direct is Wi-Fi Direct, Router is Router.
- Gone from everything the user reads: "Wi-Fi Direct · joined as Wi-Fi" (`howText`), "Opening a Wi-Fi Direct group as a hotspot on this phone…", "Asking … to open a Wi-Fi Direct group as a hotspot…", "Wi-Fi Direct group as a hotspot" on the card. Instead: "Opening the hotspot on this phone…", "Asking P30 Pro to open its hotspot…", "Hotspot · RM11 hosts".
- How the hotspot is made (a group, or Android's own) stands only in the full log, as a small addition after the right name: "Hotspot (made as a group)". The tag at the start of a log line follows the picked route too: no [Direct] on a hotspot's lines.

**A drop in speed counts all through the file, on any route (Auto)**
- Today only a link Auto moved to by itself is watched to the end (`Mover`, 15 s in a row clearly under the router). A file that starts on the router or on a link that's already open is looked at once, in its first 5 to 10 seconds, and never again.
- So: the same watch for every file in Auto, whatever it started on. Clearly slower than it was (under 80 %) for 15 s in a row, no storage in the way, and enough of the file left: Auto weighs the other routes again. Once per route and file, so it never hops back and forth.

**Clean start, tightened with Milo's review (27 Dec, 20:45)**
1. **Whose is it, after Velox was killed?** Velox writes down what it's about to open *before* it asks for it (kind, name, attempt, time), in a file that survives its end, and strikes it out when it's closed. The next start compares that with what Android says. No record and no name of Velox's: not ours, left alone, and Velox goes around it. Two helps: a group made by a Velox carries its name (`DIRECT-vx-…`), and by Android's documentation a local hotspot ends with the app that asked for it. The second one gets checked on real phones, not trusted.
2. **Late arrivals.** Every attempt has a number. An answer for an older number (hotspot, group, join, also the PC's) is closed the moment it arrives, whatever the route.
3. **One starting line for two devices.** The attempt's number goes along in the handshake: both say "clean for attempt N" before either creates or joins anything for N. An older Velox, or no answer in 3 s: this side goes on alone, and the log says so.
4. **A leftover that can't be closed:** the file goes anyway (the file has to get there), over the router or whatever works, and the log says it loudly: what is open, whose, how often it was tried. In a test the route is marked as "not measured cleanly" instead of getting a number.

**A leftover that won't close (Eyad's question, 27 Dec, 21:18): the steps, in this order**
1. Velox tries twice, the second time another way (group: `removeGroup`, then `cancelConnect` and a new channel to Android's Wi-Fi Direct; hotspot: close the reservation, then cancel the request). 10 s in all, never an endless loop.
2. The file doesn't wait for that. It goes over the router when that works; else over the leftover itself, if it really connects the two and answers a call. Only when nothing connects them it waits, says so, and goes on by itself as soon as something does.
3. The user is asked once, on the device it's about, in plain words with one button to the right page (opened fresh): "P30 Pro's hotspot is still on and Velox can't switch it off. Switch it off here." For a Wi-Fi Direct group: "Turn Wi-Fi off and on once." Always with a way out ("Not now"). The other device says "Look at P30 Pro". Velox watches, and the message goes away by itself when the leftover is gone.
4. Until it's gone, only the routes it blocks are out: no hotspot or Wi-Fi Direct on that device. They come back by themselves. A route picked by hand: Velox says why it can't, and offers the others.
5. In a test: the blocked routes say "not measured: P30 Pro's hotspot is still on". No number, and Auto learns nothing from it.
6. The log says it loudly: what, since when, whose, what was tried, what Android answered.

**Free space, and where files are saved (Eyad, 27 Dec, 22:29: "that's a must")**
- Today: the receiver checks `usableSpace` when the offer arrives and rejects with "Not enough space on …: needs …, … free" (phone and PC). The place is fixed: `Download/Velox`, on the PC `Downloads\\Velox`. Missing: it counts only this one transfer, not what's still coming in or waiting; the file just fails instead of asking; there's no way to change the place.
- **Before the first byte:** the receiver answers with its free space, less what running, paused and waiting files still need, less a reserve (500 MB or 2 %, the smaller one). It fits: nothing is shown.
- **It doesn't fit:** nothing is sent and nothing fails. The receiver shows: "Not enough space for this file: it needs 7.0 GB, 3.2 GB are free", with "Save somewhere else" (only places where it fits, each with its free space), "I made room, check again" (Velox also looks by itself every few seconds), "Cancel". The sender shows "Waiting for space on P30 Pro", with Cancel. Several files: the ones that fit can go first.
- **It fills up during the file** (another app): the file pauses and keeps what arrived, the same question; it goes on where it stopped.
- **Changing the place:** one row in Settings, "Save files in: Download/Velox · 212 GB free", tap to pick another folder, memory card or drive; "Back to Download/Velox" is always there. From the question above it counts for that transfer only. Files that are already here stay where they are and still open from the chat; half-received files finish where they began. Each device has its own place.
- **A place is tested when it's picked:** Velox writes a small file, sets its date, reads both back. It says so when dates can't be kept there, and when a card can't take files over 4 GB (FAT32). A card or drive that's gone: a question, never silently somewhere else.
- **Memory card on Android 10 and older (P30 Pro):** Android only lets apps write there through its own file picker, and that can't set a file's date. Internal folders are fine. Offered there only with that said in plain words; Android 11 and newer with all-files access: to be checked on a real card.

**Settled with Eyad, 27 Dec, 22:35**
- **Speed watcher: split.** 0.2.5.4: when the link a file started on goes away, Auto looks again; a slow start counts on every link, also a hand-made one; the watcher itself only writes to the log ("would have changed here: from, to, speeds, bytes left, storage share"). 0.2.6: it really changes routes, with numbers from those logs. This replaces "A drop in speed counts all through the file" for 0.2.5.4.
- ~~Free space and choosing the place: in 0.2.5.4.~~ Moved to the version after it (Eyad, 28 Dec, 05:28).
- **No build yet:** Eyad first tests the S9 Ultra and other pairs, after midnight. What comes out of that goes in here first.

**Milo's four points of 27 Dec, 21:16**
1. A hand-made link: Auto may leave it for a faster route, but never closes it. A route picked by hand closes it (Eyad's rule). Velox can't put a link back that it didn't make, so it says so in one line: "Your own Wi-Fi Direct link was closed for this."
2. The 15 s: they only run after the picked route has *failed*, and only with a file waiting. A question that's still open while the picked route works never times out into another route.
3. The watcher's numbers (what counts as its speed, how much must be left, how much better the other route must be): decided from the practice run, for 0.2.6. Fixed now: sustained speed, never the first seconds; the way over is counted; the other route has to be clearly better.
4. Whose group: not "a Velox name" but *this phone's own* name. Each phone has its own (`DIRECT-vx-KVL9`, saved with its password), so another Velox nearby is never taken for ours. For a joined group: the name in the record written before joining.

**Milo on space and folders (27 Dec, 22:37): all agreed**
- One ledger on the receiver for everything that's coming, waiting or half here, claimed in one step before "yes" is said; two senders can't be promised the same free bytes. The receiver decides, never the sender's number.
- Full in the middle (ENOSPC): pause, the part stays with its record of pieces, nothing is cut. Before it goes on: the part is still the same file (size, pieces and their checks), else those pieces are sent again.
- A chosen folder is remembered with its volume, not only its path. Before each batch: same volume, still writable. If not: ask, never silently the internal storage.
- The date is read back after writing; a place that takes the date and drops it gets the same warning.
- To test after the build: two senders to one receiver, receiver nearly full in the middle, card pulled out, permission taken away, a file over 4 GB on FAT32, the same name already in the new folder, an older Velox on one side.

**Searching for a group: two review points sent by Eyad (27 Dec, 23:48), checked against the logs and the code. For 0.2.5.4, not a "build".**

1. **`Routes.seek` stops at 7 s instead of 12 s, with one condition.**
   - Right: three searches on the Red Magic ran the full 12 s (15:21:40, 15:45:59, 15:51:29) and it was in the group 0.6, 0.9 and 0.6 s after asking. All six searches of `seek` that found something took 2.7 to 6.4 s. It saves about 5 s each time.
   - The condition: `joinP2pNow` asks a second time only when `seen != false`. After a search that found nothing, one failed join ends in "Android doesn't see the group", and then a tap. The S9 Ultra's group in the 09:59 log was seen about 9.9 s after the first look. With a plain 7 s cap that one gets a single try without having been seen.
   - So: 7 s, `askJoin`, and Velox goes on looking while it waits (up to 12 s in all). Not in after 5 s: once more as soon as it's seen, or at 12 s. A slow phone loses nothing, a quick one gains 5 s.
   - Not before the first search is back: twice (14:48:37, 15:41:56) the Red Magic asked without searching at all and didn't get in within 5.2 s. Asking after a search that finds nothing seems to work, asking without one doesn't. So the search may matter more than the list; the reason isn't known.
   - The other search (`joinNow`, as ordinary Wi-Fi) isn't touched: it saw a group after 10.1 s (15:23:46).
2. **One counter for all Wi-Fi searches of the app.**
   - Right: `seek` (up to 2), `joinNow` (0, 5, 15, 30 s: up to 4) and `Home` (1, 8, 20 s: up to 3) each count alone, 9 together; Android allows an app on screen four in two minutes. All four refusals are in the logs (P30 Pro 15:23:21, 15:23:34, 15:51:26 going home; Red Magic 15:44:22 joining).
   - `Scans.ask(why)`: the only place that calls `startScan`. It keeps the times of the last two minutes, holds one back for going home, and a refusal by Android counts more than its own sum (another start of Velox may have used some). A result younger than 5 s is shared instead of asking again. In the background Android allows far fewer: only coming home asks there.
   - When none is left: no waiting for a search that won't come; go on with the list as it is and with the join itself.
   - Every search gets one log line with who asked, how many are left, and "refused" when it is. `seek`'s first refusal is only said at the end when nothing was found, its second one never: both are said at once.
   - What to expect: in the three refusals on the way home an earlier search had gone through, so this alone won't bring the P30 Pro home without a tap.
3. Test: the counter with a clock of its own (unit test); `seek` on the two virtual phones with a group that shows up at 3, 9 and never; on real phones the S9 Ultra as host for the Red Magic, the pair the longer search was made for.

**A speed test from a third device cuts a running file's link (found by the old Claude chat, 27 Dec; confirmed in the code, for 0.2.5.4)**
- S9 Ultra starts a test with the Red Magic while the P30 Pro sends it a file over Wi-Fi Direct. The test's first step sends `clean_slate`; the Red Magic answers with `PhoneSwitch.cleanSlate`, which closes the fast links with *every* phone. Nobody asks whether a file is running (`activeBulk`).
- Rule: **a running file is never a leftover.** The clean start (above) leaves alone what a file uses, on this device and on the other.
- A device with a file on its way answers a test, or a set-up for somebody else, with "busy": the asking one shows "Red Magic is receiving a file from P30 Pro. The test can start when it's done." How it waits: see "One process at a time" below.
- Test on the virtual phones: `clean_slate` and `p2p_create` from a third side while a file runs. The file has to stay on its link without a stop.

**28 Dec, 02:41 log: three devices, a test against a running file (0.2.5.3). For 0.2.5.4, not a "build".**
- Proven on real phones: S9 Ultra's router test → Red Magic closed the P30 Pro's Wi-Fi Direct link (02:39:38.9), the file broke at 2.11 GB. It went on over the router after 3.2 s, was back on Wi-Fi Direct after 12.5 s, 13 pieces resent, 6.90 GB at 58.2 MB/s. Cost: about 13 s.
- **One process at a time (Eyad, 28 Dec, 02:47, passed on by Milo; replaces "the file stops the test" and "Start then / Cancel"):**
  1. Whatever started first, file or speed test, runs to its end. Everything else queues: a test behind a file, a file behind a test, on either device and with any third device. The lock belongs to the device, not to the pair.
  2. No question "stop the current one?". The running one keeps its own Stop button.
  3. What waits says for what ("Waiting: Red Magic is receiving a file from P30 Pro"), with Cancel, and starts by itself, in order, when both devices are free.
  4. A paused file, or one waiting for a device that's gone, doesn't hold the queue. A route change, or the test Velox runs before a file, belongs to that file's process. The self-check waits for everything. A paused file that's resumed while something runs queues like everything else.
  5. A device that disappears, or a Velox that closes, gives up its place.
  6. Why: a test that's stopped or shares the air is worth nothing and has to be repeated, and the file could start on links the test hasn't cleaned up yet.
  - Milo: the lock is checked again at the moment something queued really starts. The attempt's number gates every late answer (search, join, group, hotspot, "ended"), not only "ended".
  - For the build (mine): both devices are claimed together, all or nothing: if one is busy the other isn't held either (28 Dec, 05:30); always in the same order (lower ID first), and let go of together, so two devices can't wait for each other for ever. A link that breaks in the middle of a file keeps its place for 30 s while the file goes on by itself; only then does it count as gone. An older Velox on the other side doesn't know the queue: this side shows "Waiting: <device> is busy (older Velox)" with Cancel, tries again at growing distances (5, 10, 20, then every 30 s), and stops when that device is gone (Milo).
  - A picked route on a third device goes through the same lock (`PhoneSwitch.refuse` looks at tests and set-ups today, never at files). `clean_slate` and `cleanSlate` close every idle link of Velox's, also with a third device; only a link with a running file is protected (corrected 28 Dec, 05:30).
  - Test: S9 Ultra starts a test while P30 Pro → Red Magic runs; a file sent during a full test; two devices queueing behind the same one; the running file paused with something queued; Velox closed on a waiting device; two devices asking each other at the same moment.
- **A test that overlapped with a file or set-up on either device, whatever the pair:** shown as "not measured cleanly", never saved, never learned from. Both devices report at the end whether something ran meanwhile. (`saved … test results` at 02:39:59 was such a one: 35.3 / 86.6 MB/s over the router.)
- **Late message seen live:** 02:39:48.5 the Red Magic is in the new group, 02:39:48.7 "Wi-Fi Direct ended" from the old one arrives and wipes the new link; 02:39:49.1 "Found an open Wi-Fi Direct link" takes it back as a stranger's (`external`). It went well by luck. That's the numbered attempt (Milo's point 2): a `p2p_end` for an older attempt is ignored.
- **Search:** "Android refused the search" at 02:38:37 and 02:39:48, 4 s waited for nothing each time, in the group 3.0 and 0.3 s after asking. The first one 26 s after a fresh start of Velox: Android's count outlives Velox's, so its refusal has to count more than our own sum. No waiting after a refusal: ask to join at once.
- **A lead that's gone:** the P30 Pro's router link stood at 14 to 29 MB/s during this file, and Wi-Fi Direct did 65 to 70. So a weak router link doesn't explain the slow first test of 27 Dec (14:47).
- Test on the virtual phones: three of them, a file between two, then from the third a test, a picked Wi-Fi Direct, a picked hotspot. The file doesn't stop once.
- **"through the router" was wrong in that log (Milo, 28 Dec, 03:23):** Red Magic → S9 Ultra did 86.6 MB/s with links of 81 and 85 MB/s to the router. Through a router every byte is on the air twice, so that can only have gone straight between the two (TDLS). `viaText` judges one speed for the whole result: it took the slow direction (35.3, just under the 45 % line of 36.5). Judge each direction, and let the faster one decide. The row stays "Router" (what was picked), with the small note "straight between the two".
- What the false result could do: `Auto.know` takes a router result for one hour only, so 35.3 / 86.6 counted until 03:39:59 and is no longer used after that. It still stands on the card as the last test. An overlapped one isn't saved at all from 0.2.5.4 on.

**28 Dec, 03:12 log: Red Magic + S9 Ultra, full test at 03:09, clean (0.2.5.3)**

| Link | Red Magic → S9 Ultra | back |
|---|---|---|
| Router (straight between the two) | 102 | 86.2 |
| Wi-Fi Direct, S9 Ultra hosts | 104 | 96.6 |
| Wi-Fi Direct, Red Magic hosts | 58.9 | 57.6 |
| Hotspot, S9 Ultra hosts | 93.2 | 82.3 |
| Hotspot, Red Magic hosts | 82.4 | 84.5 |

- **The round with 9.3 MB/s isn't in the result:** the two closest rounds count (59.2 and 58.6).
- **The Red Magic as Wi-Fi Direct host does about 60 with everybody:** 60.1/61.5 and 60.5/60.0 with the P30 Pro (15:21, 15:42), 58.9/57.6 here. The first seconds were fast here (81 / 99.6), then it fell. Its *hotspot*, technically the same group, did 82 to 85. The difference between the two: the guest leaves the router for the hotspot, and joins as ordinary Wi-Fi. Cause not known. What follows: the other phone hosts, which is what Auto does with both partners.
- **Auto stays on the router with this pair, rightly.** It asks per direction when a file is sent, not once for both. S9 Ultra → Red Magic: 96.6 against 86.2 is 12 % more; 10 GB would take 106 s instead of 119 s, less about 8 s to set the link up. The card's line only speaks about the faster direction: it gets the other one too when the answer differs.
- **Search:** once more 12 s without finding the group, then in it after 0.6 s without having seen it, this time with the S9 Ultra as host, the pair the long search was made for. Good for asking at 7 s. The same number again in the other search: asked the user after 5.2 s, seen after 10.1 s (also 27 Dec, 15:23). The Red Magic's first search misses a group that has just been opened, the second finds it. So: no question before the second search is back.
- **Small:** a call to 192.168.8.177 left over mobile data (from 10.177.x.x) while the Red Magic was between two networks. Calls to a private address only leave over Wi-Fi. "isn't reachable over the router after 0 s" is said without having waited: leave it out then.
- Missing for this pair: a file each way.

**Who did it: every change of state names its actor in the log (Eyad, 28 Dec, 03:31, passed on by Milo). For 0.2.5.4.**
- For: joins, coming home, hotspot and Wi-Fi Direct opened or closed, leftovers cleared, changes of route, Wi-Fi and Bluetooth on or off, questions shown and answered.
- One fixed ending on the line, so it can be searched: `· by you (Hotspot picked)` · `· by Velox (after the test)` · `· by Android (refused the search)` · `· by P30 Pro (asked for it)` · `· by: not known`.
- **Only what Velox knows counts as known.** By you: a button in Velox, a switch in Velox, an answer to its question. By Velox: its own request was answered (`onAvailable`, `onStarted`, `removeGroup` success). By Android: a callback that says so (`onStopped`, a refusal). By the other device: its message, with its name.
- Outside Velox, Android doesn't say who touched a switch. So: "not known", with what was seen beside it, never as a verdict: "back on the router · by: not known · the Wi-Fi window had been open for 6 s". Lines that guess today go: "joined by hand", "joined … by the phone's Wi-Fi settings".
- Each question gets three lines: shown (why, on which device), answered (what, by whom, after how long), gone (by itself, why).
- Every closing also says who had opened it (ties in with the record written before opening).
- **Set-up time (Milo):** Auto takes the measured one for a pair (`Auto.start`, from real files) and 8 s only until there is one. A speed test measures it too and throws it away today (about 13 s to the S9 Ultra's group at 03:09): save it, without the time spent on a tap.

**0.2.5.4: the list is closed (28 Dec, 03:40; Eyad and Milo agree it's enough). Waits for "build". Anything new goes on the next list.**
Order: (1) clean start on both devices, one process at a time, numbered attempts, late hotspots; (2) current link in Auto and by hand, Auto looks again, search 7 s and one counter, no early questions, hotspot answers over Bluetooth, who did it in the log, the speed watcher as a practice run; (3) the results card, names, marks, Settings pages opened fresh, false router warning. Free space and the place for files: not in this version (Eyad, 28 Dec, 05:28).
Left for later tests: a file each way between Red Magic and S9 Ultra, on the new version.

**28 Dec, 03:58 and 04:16 logs: a file each way for Red Magic + S9 Ultra, full test and files for P30 Pro + S9 Ultra (0.2.5.3). Read by Milo, then Claude.**

| | first → S9 Ultra | back |
|---|---|---|
| Red Magic, Wi-Fi Direct, S9 Ultra hosts | 2.16 GB, 74.5 (85 to 91 once on Wi-Fi Direct) | 2.37 GB, 71.1 |
| P30 Pro, Wi-Fi Direct, P30 Pro hosts | 2.40 GB, 45.0 | 2.37 GB, 35.4 |
| P30 Pro test: router, through the router | 8.8 | 18.6 |
| P30 Pro test: Wi-Fi Direct, S9 Ultra / P30 Pro hosts | 48.8 / 50.3 | 35.1 / 39.9 |
| P30 Pro test: hotspot, S9 Ultra / P30 Pro hosts | 62.8 / 49.8 | 45.5 / 43.9 |

- Every file arrived, every route was measured, no failure. With 0.2.5.3 nothing is left open for these pairs.
- **The Red Magic's files can't be held against its test:** the test (03:09) ran on one router, the files (03:56) on another one, 47 minutes later. Same channel number, another place and other air. So "25 to 30 % below the test" and "43.7 against a 102 router test" compare two places. Nobody has tested the router there with this pair.
- **To do: the log says which router it was** at the head of each test and on each file's first line, and a result keeps the network it was measured on. A comparison across two networks is said as that. (Router results are kept per network already, `routerKey`; Wi-Fi Direct and hotspot results aren't, there Auto rightly says "guess".)
- **Fault found: the warming-up round can end up in the result.** P30 Pro hosting: rounds 51.3/39.7 (warming up), 62.5/42.8, 49.2/40.1, 62.7/39.6, 59.2/42.2; the result is 50.3/39.9, the mean of the warming-up round and the third. The comment in `Speed.kt` says it only counts when the next round confirms it; `closest(rounds)` looks at all pairs. Fix: leave the first round out unless it pairs with the second. Then it is 60.9/42.5. Auto's choice stays the same here.
- **With that, the P30 Pro's files are below its test too:** 45 to 49 against 61, 35.4 against 42.5, all of it waiting for the network. That supports what's planned already: the test sends like a file.
- **A pause without a name:** "paused by hand … at 16.8 MB" (04:12:05) doesn't belong to the file that went to the S9 Ultra: that one started at 04:12:23 and sent all 2.40 GB, and the S9 Ultra saw nothing before. Most likely it was started towards the Red Magic (its lines are left out of this log). Lines about a file name the device: pause, resume, stop.
- **Searching:** Red Magic → S9 Ultra's group 7.1 s this time, seen, in after 0.3 s. The P30 Pro doesn't search first: 2.6 s in the test, 1.6 s with it as host.
- Small: "waiting for the network 177 %" (the share is over all lanes at once): never above 100.
- The hotspot was 25 % faster than Wi-Fi Direct for the P30 Pro here, but costs it the way home (14.6 s, one tap). Auto staying on Wi-Fi Direct was right for these sizes.

**The four small ones go into 0.2.5.4** (Eyad, 28 Dec, 04:43: "if there are any observations, we can put them in the notes and get ready to build"): warming-up round, network in the log, device on pause/resume/stop, share up to 100 %.
**Postponed again, out of 0.2.5.5, no version yet (Eyad, 29 December).** Before: **Free space and choosing where files are saved move to 0.2.5.5** (Claude; Eyad left the priorities to him, 04:43), together with the small pieces of the look. So 0.2.5.4 is only routes, tests and logs, and there will be a 0.2.5.5.

**28 Dec, 04:54 and 05:18 logs: S9 Ultra + Galaxy A15, P30 Pro + Galaxy A15 (0.2.5.3), all on one router. Read by Milo, then Claude.** All 5 files arrived, no failure.

| Pair | Files (Wi-Fi Direct) | Test: router | Wi-Fi Direct, best host | Hotspot, best host |
|---|---|---|---|---|
| S9 Ultra → A15 / back | 32.2 / 38.2 | 34.3 / 33.5 | 36.1 / 39.1 | 30.7 / 40.7 |
| P30 Pro → A15 / back | 23.2 / 30.0 | 9.2 / 8.6 | 20.7 / 23.3 | 22.0 / 21.8 |

- **The S9 Ultra does lift its partners:** the A15 does about 38 with it and 21 to 30 with the P30 Pro; the P30 Pro 45 to 60 with it. So with P30 Pro + A15 neither phone's own limit is reached, the pair is weak. (Where the phones lay isn't known.)
- **Auto moved too early, S9 Ultra → A15 (04:52:10):** it knew "about the same, stays on the router" (34.3 against 36.1), then saw 23.0 and 22.0 after 5 s and moved. In its last seconds the router did 39.8. The file was still getting going. Wi-Fi Direct then did 30 to 37: nothing gained, by the router's tested speed about 3 s lost. The log's "the router would have needed 1 min 8 s" takes the average with the slow start in it.
  - **Fix (0.2.5.4):** when a clean test from the last hour, on this network, says the two are about the same, a slow first look isn't enough: look once more after 5 s and move only if it's still slow. Not when nothing is known, and not when the other route is clearly faster (P30 Pro + A15 moved at once, rightly). The saving in the log is worked out from the settled speed, without the start.
- **The 145 s join wasn't Velox searching:** the network was seen after 3.1 s, Android's own question found nothing in 15 s, then the message stood there from 04:57:53 until somebody opened the settings at 04:59:41 (108 s); 18 s later the phone was on it, Velox noticed 4 s after that. A test that waits for a person says so in its time: "Done in 6 min 45 s, 2 min 6 s of it waiting for you", and that time never counts as set-up.
- **The A15 asks for no reason, "you left Velox":** at 04:47:26 after 0.1 s, with the Wi-Fi settings opened at once, and 05:00:57 after 2.9 s. Both times Velox's own request got in by itself behind the message. `Routes.kt`: `!Alerts.visible -> showPopup(…)` has no patience at all. What makes Velox think it was left there (Android's own question lying over it?) isn't proven. Fix: not before it has been away for 3 s, and never while Android's answer to our request is still running and the network was seen. Belongs to "no early questions".
- **Warming-up round in the result, twice more:** S9 Ultra hosting the hotspot (36.1/37.3 from the first and the last round; without it 38.5/38.7), and P30 Pro + A15 on the router (9.2/8.6; without it 8.7/8.0).
- **Correction to the logs of 03:58 and 04:16:** "files run below the test" isn't a rule. Here the P30 Pro's files were faster than its test (23.2 and 30.0 against 20.7 and 23.3), and its rounds went from 13 to 22. With weak pairs the air changes more within minutes than the way of measuring does. The test sending like a file stays planned, but it won't make the two numbers equal.
- Confirmed again: the hotspot check on an idle P30 Pro switches its Wi-Fi off (04:27:13, back after 5.5 s). Already planned to stop.

## FINAL LIST FOR 0.2.5.4 (28 Dec, 05:35). Where anything above says otherwise, this counts. Waits for "build".

**Review by the old Claude chat (28 Dec, 05:27), with Eyad's decisions (05:28) and my answers**
1. **A test that needs a tap waits for it, without a limit, also with a file queued behind it (Eyad).** Velox never skips a route by itself: the route skipped could be the fastest, and the hole misleads Auto and the user's own choice. The question stays, with a notification when Velox isn't on screen. What's queued says "Waiting: the speed test needs a tap on P30 Pro", with Cancel. Only a person uses Skip or Stop. A device that's gone, or a closed Velox, frees its place.
2. **Clean start against "never close another device's link": agreed, the clean start wins.** When something queued gets its turn, every idle link of Velox's is closed, also with a third device, also one a paused file was using, also one picked by hand. Only a link with a running file is protected (and by the queue there can't be one at that moment on these two devices). Added: the other device is told in one line ("Wi-Fi Direct with P30 Pro was closed for a speed test"), a paused file finds its route anew when it's resumed, and a hand pick stays the pick and is set up again with the next file.
3. **The user's own Wi-Fi Direct link, not made by Velox: agreed.** Auto never closes it, and with it open neither Wi-Fi Direct nor a hotspot can start clean. So from there Auto can only go to the router, and says so. A route picked by hand still closes it, with the one line about it.
4. **Claiming two devices: agreed, all or nothing.** Added: in order of asking, so a pair that waits for two devices isn't overtaken for ever by others that need only one of them.
5. **Only one repair of the speed test now: agreed.** The warming-up round never counts. The bigger one (sending over a file's lanes) is off this list: the A15 logs showed files faster than the test, so it wouldn't have made the numbers agree.
6. **Middle value instead of the two closest rounds: agreed.** Each direction for itself, without the warming-up round. Checked on tonight's rounds: A15 hosting the hotspot, back 36.5 instead of 30.7; P30 Pro hosting Wi-Fi Direct with the S9 Ultra 60.9 / 41.2 instead of 50.3 / 39.9; the Red Magic's 9.3 still falls out (58.6 / 56.4). When the round after the warming up already agrees with it, the test stops there as today and that round counts.
7. Free space and the save folder: out of this version (Eyad).

**Two points pinned down with Milo (28 Dec, 05:36)**
- Middle value: with an even number of rounds it's the mean of the two in the middle, each direction for itself. The warming-up round is never a number in the result. It may only confirm: when the next round agrees with it, the test stops there and that next round alone counts.
- A test that waits for a tap keeps both its devices, against every other pair too, without a limit: it's a running process like any other (Eyad's rule). Every device that waits for one of them, for a file or for a test, shows the same line with Cancel ("Waiting: the speed test needs a tap on P30 Pro").

**What goes in, in the order of work**
- **A. Clean start and queue.** Clean start on both devices before every change of route, asked from Android and Windows, with a record written before opening; numbered attempts, late hotspots and groups closed at once; a leftover that won't close; no hotspot check in the background; one process at a time.
- **B. Routes.** Current link in Auto and by hand; Auto looks again when a link goes away; not moving after one slow look when a fresh test says "about the same"; search 7 s and one counter for searches; hotspot host answers over Bluetooth, receipts; no early or needless join question, nor "you left Velox" before 3 s; one question at a time across both devices; hotspot steps follow each other without going home; calls to private addresses only over Wi-Fi; false "isn't passing anything" warning.
- **C. Test and results.** Warming-up round, middle value; waiting for a tap shown apart; overlapped tests never saved; set-up time saved; Auto and FASTEST from the same test; one bubble per route, colours, marks beside the number; Hotspot is called Hotspot; "straight between the two" per direction; one time per file; right storage note.
- **D. Log.** Who did it; the router's name with every test and file; the device's name on pause, resume, stop; signal, battery, charging; the share never above 100 %; a new pace line at a change of route; the speed watcher only writes what it would have done.
- **Not in it:** anything of the look, free space, the save folder, a watcher that really moves.

# For 0.2.6, the new look (not for 0.2.5.4: that list is closed)

**Big screens, landscape: the log beside the chat (Eyad, 28 Dec, 04:02, for the S9 Ultra)**
- His words: "to have benefit from that large display, especially in the landscape mode. I would like the logs to have a button on its own to show the logs that's happening from the right, like the PC version."
- Today: the chat is a column of 760 dp at most in the middle, the rest stays empty; the log only lives in the speed test's sheet, which rises over the chat.
- A log button in the chat's top bar. It opens a panel from the right, live, next to the chat: the chat stays usable. The same button, or a swipe to the right, closes it. Open or closed is remembered per device.
- Not only during a test: everything between these two devices as it happens (routes, files, who did it), in the route colours, newest at the bottom, stops following when scrolled up, "Copy" and "Collect both logs" on top.
- During a speed test the panel carries the results on top and the log below; the sheet from the bottom stays for upright and small screens.
- By room, not by brand or model: from about 840 dp wide (S9 Ultra landscape, Y700 landscape to be seen, foldables). Narrower: the same button opens the sheet, so the way is the same everywhere.
- Before building: pictures for Eyad (panel open, closed, during a test).
- **Third column, the device list on the left: yes (Eyad, 28 Dec, 04:04).** One tap goes from one chat to the next, without the home screen. The open chat is marked, a device with something running shows it in its row.
- **Tapping another device in that list is leaving the chat, with the same question as going home** ("I must get the prompt"). Same code (`go` / `Visit.asks`), no second way out:
  - A fast link is open, nothing running: as today, "Send another file" / "Disconnect".
  - **A file is running:** today nothing is asked, the file goes on and its link closes after it. New: "A file is still on its way to P30 Pro over Wi-Fi Direct." with "Let it finish" (you go to the other chat, the file goes on, the link closes after it), "Stop and disconnect" (what arrived stays, it can be resumed) and "Stay here". The same question on the way to the home screen, so it's one rule.
  - A speed test is running: the same, "Let it finish" / "Stop the test" / "Stay here".
  - Only the router is open and nothing is running: no question, there's nothing to disconnect.
  - What's sent in the new chat meanwhile queues behind the file (one process at a time) and says so.
- Room for three columns only from about 1200 dp (S9 Ultra landscape); between 840 and 1200 the list or the log, not both squeezed in.

**A log whose numbers can be found (Eyad, 28 Dec, 04:07 to 04:13), PC and big Android screens**
- **His last word (04:13): every entry on ONE line, and the log gets wider**, on the PC and in landscape on Android. It replaces his "direction on one line, speed on the next" (04:11) and my two drafts with headings and columns (04:09). Otherwise the log stays as it is today: same size of text, time, dot, the route's colour.
- Why it wraps today: `FitSpeed` gives the PC's panel 320 to 380 wide, and a line needs about 460. New: about 500 on a window of 1500 and more. The numbers stand in two columns at the right edge, always in the same place ("82.1 MB/s", "back 79.4 MB/s"), figures of equal width.
- Shorter lines instead of smaller text: no "measured", "once more", "measuring … then back (about 6 s)"; the result is the same line in bold; short device names; who did it at the end; Hotspot is called Hotspot.
- When it's still too long (long names, a narrow window): first the names are cut with "…", never the numbers, never a second line. Under about 1200 wide the panel goes back to what fits; the full text is in the tooltip and in the file.
- Android: the panel from the right (above) gets the same lines, about 480 dp. Upright phones: two lines, below.
- **The PC's wider panel wasn't in any plan before**, only the Android one (04:02).
- Correction: the PC's screen does name the direction (`LiveTest` turns "up / down" into names); only the raw file says up and down. That stays on the list for the file.
- Picture made on the real 0.2.5.3 window with example numbers: **PICKED (Eyad, 28 Dec, 04:16): "Yes, exactly. That's what I had in mind."**
- **Upright phone (Eyad, 04:16): two lines, broken where it means something.** First the route and who sends to whom, second the numbers ("104 MB/s · back 96.6 MB/s"), exactly the same size. Everything else one line. By room, not by device: where one line fits (landscape, tablet), one line.
- **The phone has no way to its log without a test (Eyad, 04:16; confirmed in `TimelineLog`).** It only shows `SpeedState.stamped`: the lines of the last speed test, kept in memory, gone after a restart, belonging to one device. Without one it says "The log of the next test shows here". And with five result bubbles over it, a sliver of it is left (his picture of 27 Dec, 14:51).
  - A log button of its own in the chat's top bar, on every Android device (upright: from the bottom, wide: from the right).
  - Fed from the saved log (`Dbg`, one day), only the lines with this device, live; so it's there without a test, for files and routes too, and after a restart. A test is a part of it, with its divider.
  - Short lines on the screen, the full text by tapping a line; "Collect both logs" on top. A search and filter by route: later, if missed.
  - The same source for the PC's panel, so both show the same.

**The speedometer on the phone: a small window first, the log only with a test (Eyad, 28 Dec, 04:19). Pictures shown 04:25, wait for his pick.** (`docs/art/v0.2.6/velox-speed-*.png`)
- His words: "when I click on the speed meter, it shows just a small window up there, because I don't want to see the logs … it gives me the option whether I want to test which route exactly, and then when the test starts, that window disappears and it shows me the last test that has been tested, and under that, the logs."
- 1, the window: hangs from the top bar over the chat, no log. Three meters (router, Wi-Fi Direct, hotspot) with the last test's best number, FASTEST and AUTO'S PICK under them, when it was; below the routes to pick, and one Test button that says what it will test and for how long. A tap on the dimmed chat closes it. No test yet: empty meters, "not tested yet".
- 2, a test runs: the window goes, the sheet rises: the same three meters live, Stop, time left, below them the live log.
- 3, done: the same sheet with the result, one bubble per route, hosts as sections, marks beside the number; below it the log. "Test again". Opened later from the test's card in the chat too.
- "Current link" (measures what's open now) has no place among the four buttons yet: shown as a fifth only while a link other than the router is open.
- A test started on the other device rises here too, as today.
- **"Collect both logs" means the last hour (his rule, 04:19):** the button says "Collect both · last hour" and asks nothing. The other choices ("everything", "12 hours", "All logs") stay in the three dots. The phone itself goes on saving one day, so a log of the evening can still be fetched the next morning when he needs it.

**His notes on those pictures (28 Dec, 04:25), redrawn; this replaces the meters above. Wait for his yes.**
- **No square meters.** Long bubbles, one per route, in the window, during the test and in the result: who hosts, and both directions written out with the sender first ("RM11 → S9 102", "S9 → RM11 86.2"), never only "back". Short names of the devices (RM11, S9, P30); two devices with the same short name get their full names.
- The window: each route is one bubble to pick, with the last test's two speeds in it. He is also fine with no results there at all.
- **Log dots:** the green ticks and green dots go. Finished line: a full dot in the route's colour, a bit bigger than today (white for lines that belong to no route). Running line: a hollow ring in the same colour with a piece of the edge going round. When it finishes, the ring fills and the next line starts under it. A line that failed or was stopped: the ring stays hollow and still. The same dot sits beside the route's name in its bubble. (`docs/art/v0.2.6/velox-log-dot-moving.gif`)
- **"Fastest" and "Auto" on different routes confused him:** under the results one line says why Auto takes another one than the fastest. When both are the same route, no line.

**Second round of notes (28 Dec, 04:33), redrawn; this wins over the two before. Wait for his yes.**
- **The window: choices must look like choices.** The long bubbles there read as a result page ("should I be like clicking on them?"). Now a plain list with one round mark each: All routes, Router, Wi-Fi Direct, Hotspot, how long each takes, then one Test button that names the choice. Under it, apart and not tappable, a short "Last test": one line per route with both directions.
- **The log button opens the same page as a finished test:** the last test on top, the long log under it. No test yet with this device: only the log.
- **Results only:** the speed is bigger than the text around it (about one and a half times) and MB/s stands beside every number, not once in the corner. Host on its own line. The log's text stays as agreed.
- The router's bubble has no host line. AUTO and FASTEST stay at the right edge of what they belong to.

**APPROVED (Eyad, 28 Dec, 04:37): the second round, all three pictures and the moving dot.** "This time I have no observations whatsoever."

**0.2.6 IS ONLY THE LOOK (Eyad, 28 Dec, 04:37; Claude agrees).** "That should never include any fixes in any routes. It should only be about UI improvements." This wins over anything older in this file:
- No change to routes, joining, resending, Auto, or how a test measures. A route problem found after 0.2.5.4 gets its own 0.2.5.5, before 0.2.6; found while 0.2.6 is being built, it waits for the version after.
- **The speed watcher that really changes routes moves out of 0.2.6** to a version after it. In 0.2.5.4 it only writes to the log, as planned.
- Free space and choosing where files are saved: not in 0.2.6 (postponed, no version yet; Eyad, 29 December).
- Stays in, because he picked it on 26 Dec and it is about what you see and touch: the file list, the folder inside Velox, dragging out of Velox on Windows.
- 0.2.6 starts from the last 0.2.5.x that passed his tests. The same speed test and the same file before and after: the numbers must be the same.

**The home screen while another device runs a test with this one (Eyad, 28 Dec, 04:39). Picture shown, wait for his yes.** (`docs/art/v0.2.6/velox-home-test-running.png`)
- His words: "I want that phrase to be big inside the chat bubble and yellow and glowing because it needs to draw attention … Don't change the words."
- In that device's row: the name, then "Speed test running" alone on its line, 23 sp, extra bold, #FFE672, with the same strong glow as "Velox works better with Bluetooth"; it breathes slowly (1.8 s). The time left goes under it, small and white. The row grows for it, stays on top (`busyWith`), and keeps its glowing edge in the colour of the route being tested and the filling background.
- The words stay as in 0.2.5.3. On the device that started the test they are "Running a speed test": same look there (Claude's proposal), so both ends match. The PC's list the same.
- Small phone or large text: the phrase gets smaller before it is ever cut. Battery saver or animations off: it glows, but stands still.
- **APPROVED (Eyad, 28 Dec, 04:40): "No observations whatsoever."** And on the device that started the test, when he leaves the chat: **the same phrase, "Speed test running"**, same look. So "Running a speed test" goes, one phrase on both ends, phone and PC (`Ui.kt` PeerRow, `Models.cs` RowTest).

**Balance between the versions (Eyad, 28 Dec, 04:42).** 0.2.5.4 is a must: all fixes, all urgent, nothing from the look in it. If a 0.2.5.5 is needed, it also takes some small pieces of the look, plus any notes he has by then, so that 0.2.6 doesn't get too big. He picks which.
- Claude's proposal for those pieces (small, each stands alone, none touches a route): the glowing "Speed test running" on the home screen; "Collect both · last hour"; the log button in every chat; the new log dots.
- Stays together in 0.2.6: the new home screen, background and glass, the speed window and result page, the tablet on its side, the file list, the folder, dragging out, the icon.
- In 0.2.5.5 the fixes and the look are separate commits, so either can be taken back alone.

# What was decided while building 0.2.5.4 (Claude, 28 December)
- **The queue counts only what really runs.** A device that only tries for a place, and hears that the other one is busy, says nothing. On two virtual phones the "Waiting…" lines of a file and a test flipped every second without that.
- **Two minutes of patience** are counted from the first try. A unit test showed that they started over with every try, so a waiting pair could have been overtaken for ever.
- **"Auto" as a pick never waits:** it only takes a pick away, nothing is closed or made.
- **Links with a PC:** the PC makes and closes them, so a phone that cleans up asks it to (`route_close`) instead of leaving it on a dead link.
- **The PC starts each leg of a test clean,** not only the test as a whole; with nothing open that costs one question.
- **A test asked for on the phone and led by the PC** waits there; the phone is told for what (`test_wait`), and its own time limit stands still.
- **A leftover that won't close:** the card has "Not now" and then stays quiet for five minutes.
- **"No tap" isn't written any more:** only what costs somebody something stands there.
- **The PC's own Windows hotspot** isn't a leftover and stays on, as before; a test says that it slows Wi-Fi Direct.

# For 0.2.5.5: updates from another device (Milo's question, Claude's answer, Eyad's "Ok" for the plan, 28 December, 07:55)
Waits for "build", like everything in 0.2.5.5. Already there: package name, Velox's own key, a newer version, and Android's installer after that.
1. **One check for every Velox app file.** The check that a requested update gets also runs for one that was sent without asking, and for an .apk opened from a chat that calls itself Velox. Doesn't pass: it isn't opened, and the card says why. Other apps' files open as before.
2. **Only an accepted device's version counts.** The update card and the yellow bar ignore what a device that isn't accepted says about itself.
3. **The answer belongs to the question.** The phone remembers which device it asked; only a file from that one opens the installer by itself.
4. **The PC's update stops without GitHub's checksum** and says so, with "Try again" and the Releases page. Today it goes on without it.
- Tests: a wrong key, another package name, the same and an older version, a file from another accepted device, GitHub's checksum not readable.
- Later, not in 0.2.5.5: the first install by QR code (nothing to compare with yet), and a signature for the Windows app.

**From Milo's review of 0.2.5.4 (28 December), also for 0.2.5.5** (reasons in `REVIEWER.md`)
5. Queue: a waiting time from the future counts as "now", so a device whose clock runs ahead isn't passed for ever. A place held on this device needs a job that still exists.
6. Clean start: "the other device didn't answer" is its own outcome. A file goes on and says so in the log, a test's result isn't kept. An old clean request that arrives late is refused.
7. Two rounds far apart: FASTEST, the verdict and the record of who hosts better use the lower one, as Auto's history already does. The card still shows the mean, with "about".
- Tests: a clock two hours ahead, a job that ends without giving its place back, an answer that never comes, a clean request that comes 20 s late.

# First log of 0.2.5.4 (28 December, 08:14, Red Magic and Tab S9 Ultra): the hotspot part, for 0.2.5.5
Eyad: "Hotspot takes too long. And 2nd test I got a popup to open wifi settings to choose a wifi group that wasn't available."
Milo read it first: the group was never made, and the tablet wasn't told. The code says why, and it's worse than one lost word.

**What happened**
- **New bug of 0.2.5.4 (Claude's): "straight on to the next hotspot" can't work when the next host has just been the guest, and with two hosts it always has.** `hostP2p` finds the phone still on the old group and waits with `Home.await()`, but nobody is on the way home then (`Home.quiet`), so it gives up at once. Test 3: asked 3 ms after letting go, the network went 1.1 s later. Test 4: the same, 0.5 s too early.
- **The joiner starts without knowing whether the group exists** (`onNext` and `relay` send name and password ahead). Red Magic leading: it noticed by itself, 8 s lost. S9 leading: nobody told it, 2 min 44 s of a question for a network that wasn't there, until it was skipped.
- **The first join wasn't cancelled** when the test went on from the router (test 3): two joins and two questions for the same network at once.
- **Searches:** Wi-Fi Direct used two of the four per two minutes before the hotspot's turn, so the Red Magic's own searches for the hotspot were refused (tests 3 and 4). Twice the group wasn't in the list after 7 s; asked all the same, Android was in after 0.3 s once, and not after 5.2 s the other time.
- **Rounds:** hotspot measuring took 41, 46, 14 and 42 s; four rounds where the numbers jump. The Red Magic as host fell from 92 to 24 MB/s back in the middle: cause unknown.
- Where the time went, hotspot only: test 3 = 143 s of 231. Test 4 = 255 s of 361, 166 of them for the group that didn't exist.
- The Red Magic had power saving on (41 % battery) and needed a tap both times. Not proven that one causes the other: test it with power saving off.
- Only the speed test takes this way (`relay`), files don't.

**8. The next host is ready before anybody joins.** It leaves the old group, waits until the network is really gone (up to 5 s), opens its own, and says "ready" (over Bluetooth when needed). Only then the other phone is asked to join. "Couldn't open it", or no word in 15 s: the join doesn't start, or stops with its question, and the test goes on from the router. Leaving an attempt always cancels its join on both phones.
**9. No question for a network nobody has seen.** Before the question, the host is asked whether its group is up. If not, no question. With the question open and the network gone: it closes by itself and says so.
**10. Searches are for where they help.** Wi-Fi Direct asks Android to join first, and searches only when that failed. That keeps two for the hotspot.
**11. Fewer rounds for a route that can't win: OUT** (Eyad's rule below).
**12. The hotspot with one host only: OUT.** Eyad decided on 28 December: "All routes" always tests both hosts.
**13. Eyad's rule for the deep test (28 and 29 December):** "the deep test must remain honest and precise and recent. We cannot escape any checkpoints." A deep test is started by hand, so its length doesn't matter. Somebody who restarts both devices and tests again wants to see everything measured again. History belongs to Auto; in a test it may only decide who goes first. So these shortcuts, already in the code today, go too:
  - **The name says how it was joined (Eyad, 29 December).** Two phones: a link joined as ordinary Wi-Fi is a **Hotspot**, not Wi-Fi Direct. When Wi-Fi Direct can't get in, its line says "Wi-Fi Direct · S9 hosts: couldn't join", without a speed, and the number measured on the ordinary join appears once, as "Hotspot · S9 hosts". No copied number, no second measurement of the same link, no second tap. The same name everywhere: test, results, log, chat, colour, and Auto's history (a Wi-Fi Direct that couldn't join is no Wi-Fi Direct speed). Numbers already saved under Wi-Fi Direct that were joined as Wi-Fi don't count for it any more.
  - PC and phone: the phone's network is measured once, no repeat (Eyad, 29 December). Velox on the PC joins it as ordinary Wi-Fi, so it's "Hotspot · phone hosts", next to "Hotspot · PC hosts". "Wi-Fi Direct" isn't offered with a PC until Velox really has it there (docs/LATER.md); Eyad: "it's only fair that there is no Wi-Fi Direct up to now".
  - A link under 5 MB/s gets no third and fourth round. It gets them like every other.
  - The time limit never cuts a checkpoint out silently. What couldn't be measured says "not measured" and why, and never shows an older number.
  - Without a router only one host is tested. Both are, when the phones can find each other again; else it says why not.
  What makes the hotspot part shorter without leaving anything out: points 8, 9 and 10.
**14. (MOVED to its own build after 0.2.5.5, Eyad 29 December.) First support for real Wi-Fi Direct with a PC, to be tested (Eyad, 29 December: "crucial").** The names of point 13 come first. No new rules for the PC's hotspot until this is measured.
  - First way, PC hosts: Windows opens a Wi-Fi Direct group (`WiFiDirectAdvertisementPublisher`, autonomous group owner, name `DIRECT-…` and password set by Velox) and the phone joins with Android's Wi-Fi Direct connect, as between two phones. Expected: no tap, both stay on their router. Can't run together with the Mobile Hotspot: that's closed first.
  - Second way, phone hosts: the PC joins through `WiFiDirectDevice`. Pairing question and WPS open. Two PCs the same way.
  - A join that falls back to ordinary Wi-Fi is a Hotspot, never Wi-Fi Direct.
  - In this build it's a route in the speed test and a pick by hand, marked "new, being tested". Auto doesn't take it by itself yet.
  - The log answers four questions per run, on both devices: did it join and how long; was a tap or pairing asked; was the router link and the internet still there while joined and during the file; which channel each link had. Speed as in every deep test.
  - What decides Auto afterwards: speed on Eyad's devices with the router link kept, against the router. One radio on two channels shares its time, so "keeps the internet" and "is faster" are measured, not assumed. The hotspot stays as the fallback for cards that can't.
  - Can't be tested without real Wi-Fi cards: only Eyad's PCs can prove it.
  - **Eyad's decision (30 December, 05:05, in the old Claude chat): the code stays in Velox whatever the result.** It gets a lot of testing with several Wi-Fi cards. Works well: it stays, and gets its place in Auto. Works sometimes: it stays for picking by hand and gets better; Auto takes it only for two devices that have proven it together. Never works: the option is locked, phone with PC and PC with PC, and Velox stays with router and hotspot there. The code is kept, not deleted.
    - From the old Claude: one switch for all of it (button, deep test, messages), off means hidden for users; the code is still compiled with its unit tests; Eyad can unlock it for testing; unlocking always means a fresh test. The log writes the Wi-Fi card, its driver, the Windows build, each way's result and the exact error; results are kept per pair; one page in the docs with what's known per card, without private names.
  - **Eyad's scope (30 December, 05:04; it replaces the older scopes of that night):** real Wi-Fi Direct with a PC goes into Velox, second in the deep test: router, Wi-Fi Direct, hotspot. **Auto knows nothing about it.** With the big build or before it: still open.
    - PC with PC: "direct" is skipped today (`MainWindow.xaml.cs:336`, `SendToWindow.cs:91`, `Mover.cs:200` and `:674`), so the place is free. Checked.
    - PC with phone: "direct" is taken, it means "Hotspot · phone hosts" (`Models.cs:626`, on the phone `Peer.nameOf`), and Auto and `Proto.Learn` use it. The real one gets its own key ("wfd") on both, in messages, logs and results.
    - That key stays out of `Auto.Note` / `Know` / `decide`, `Hosts`, `Bad` and "AUTO'S PICK". Quick test and Auto's own test leave it out.
    - Also a pick by hand. On the card: "Being tested · Auto doesn't use it yet".
    - **Found while checking (Claude):** an older Velox doesn't ignore an unknown route: it calls it "Router" and paints it orange (`RouteLabel`, `RouteColors.Of`, `routeCol`). So it's only offered, sent and put into shared results when the other device's version knows it.
      **Eyad, 05:12: negligible.** All 6 or 7 test devices get the new version at once. So no work for old versions here beyond one version check before it's offered.
    - **And:** both sides tell a route by its address (`RouteOf`: 192.168.137.x is the hotspot, 192.168.49.x is "direct"). A real Wi-Fi Direct link can use the same addresses, and Auto would learn its speed for the hotspot. The link's own record has to count, never the address.
    - **All ways are tried (04:59):** PC hosts and the phone joins; PC with PC, each one hosting once; phone hosts and the PC joins (`WiFiDirectDevice`). Pairing: Velox answers it by itself where Windows allows that, else it's shown and logged as a tap.
    - Each way has its own time limit and clean-up. One that fails or hangs never stops the next.
    - Result per way: joined and how long, internet and router kept on both (idle and under load), MB/s both ways, taps, channel, else the exact error.
    - Each way twice, the second run shows whether the pairing is remembered. In the full test each way runs once; picked alone, "Wi-Fi Direct" runs each way twice (Claude's choice, so the full test doesn't get much longer).
    - An ordinary Wi-Fi join counts as hotspot, not as a success here.
    - Afterwards Wi-Fi and Windows' own Mobile Hotspot are as they were, also when Velox is closed in the middle.
    - One log per run with the Wi-Fi card, driver, Windows and Android version, every step with its time.
    - Later, if proven: Wi-Fi Direct for a pair that has shown it works, else hotspot. Per pair, never per brand.
    - Withdrawn (05:02): the separate trial app.
  - **How it's built (Eyad and Claude, 30 December, 05:14 to 05:17): one version for both.** Tonight's bug fixes first, that state is saved in the project, then real Wi-Fi Direct with a PC, in its own files behind one switch in the settings (off on one device is enough; the log says on or off). If the new code is suspected although it's off: a build from the saved state, same number with a B, which installs over the other. The list is closed: what's found from now on goes into the version after, unless it can damage a file. The new look comes after it.
    - With 21: today's PC links are called hotspot and lose the violet. The violet comes back on the PC only for real Wi-Fi Direct.
- Tests: two virtual phones, hotspot from one host to the other and back, started from each side; the next host that fails; the next host that says nothing; a group that closes while the question is open.

# Tests 1 and 2 of 0.2.5.4 (29 December, 04:10 to 04:30, Red Magic with the S9 and with the Dell), for 0.2.5.5
Good: all five tests ran to the end with nothing skipped, 3:40 and 3:50 with the S9 (6:01 the day before), files at 112, 98.6 and 71.6 MB/s over the router, 61.5 and 73.1 with the Dell, moved to Wi-Fi Direct without a stop.

**15. "Auto takes it" says something else than Auto does, two out of three times.** Test 5: "Auto takes Wi-Fi Direct", the next file stayed on the router. With the Dell: "Hotspot … Auto takes it", the file went over Wi-Fi Direct. Causes: `Auto.decide` compares with routes Auto never takes by itself (the hotspot between two phones pushed the router just out of the 15 %), and a PC hotspot that needs somebody's hand to join counts as free. Fix: the sentence, the mark AUTO'S PICK and the file's choice come from one function, only over routes Auto can take by itself. A PC hotspot whose join needed a hand is marked with "needed a tap", as between phones.
**16. A finished test holds the other phone up to 30 s.** Test 4 was over at 04:14:12, the S9 let go at 04:14:38 ("no sign of RM11 for 30 s"); a file sent at 04:14:23 waited until 04:14:37. `turn_end` is sent once, while the S9 was still on its way back from the hotspot. Fix: it's sent again until it's answered, as soon as the devices see each other; the test's end result frees the place too.
**17. Android's "Something came up. The application has cancelled the request to choose a device".** Velox closes its own question to Android after 10 s without a find (`joinWifi`, "Android's question found nothing in 10 s"). The network was seen 1.2 s after that in test 14. Fix, with point 9: the first search starts about 2 s after the hotspot is up; Android is asked only once the network is in the list; an open question of Android's isn't closed under the user's eyes, and Velox's own card waits until it's gone.
**18. The router test starts before the direct link between the phones is there.** Test 4: 63.6, 91.5, 97.6, 102 and still rising; the middle (94.6) is too low, the file did 112. Fix: the direct link is asked for first and the count starts when it answers (or after 10 s); as long as every round is more than 5 % faster than the last, it goes on, up to 6 rounds.
**19. PC joining a phone: old address.** Test 15: "address after 0.0 s", then 5 s lost ("no answer in 5 s"). An address counts only when it's new since this join.
**20. No wrong history survives (Milo's question).** The sentence about Auto is never stored. The numbers are: `Auto.learn` stored 94.6 for the router (a file of 10 s or more replaces it; for Auto's choice a router number lasts an hour, "50 MB/s or more" is read from it for 7 days), and a borrowed hotspot number stays for 7 days, also in the record of who hosts better. At the first start of 0.2.5.5 the router's and the hotspot's stored numbers and the hotspot's host record are cleared once, on both sides. Wi-Fi Direct's stay if they weren't joined as ordinary Wi-Fi.
**Test that has to pass before the missing network counts as fixed (more in point 21):** the test started from the S9, with the S9 hosting first; then the Red Magic is the guest first and has to host next, as on 28 December. Two virtual phones first, started from each side, then the real pair.
- My bug with the missing network (points 8 and 9) didn't show: it needs the other phone to be the guest first, and this time the S9 hosted first. Not fixed, only not met.
- With the Dell, the PC as host was faster and steadier (70 to 73, once 63) than the phone as host (50 to 66), three times out of three. That's how point 14 starts: PC hosts first.
- The borrowed number (point 13) was hit once in the logs kept: 27 December, 06:20, P30 Pro hosts. Its hotspot row 67.4 / 79.1 was Wi-Fi Direct's. "P30 Pro hosts the faster hotspot" from that test rests on nothing.

# Test 3 of 0.2.5.4 (29 December, 04:44 to 04:52, Red Magic, S9, P30 Pro), for 0.2.5.5
Good: the queue. P30 Pro's file and test waited for the Red Magic's 8.39 GB (106 MB/s), the file started 1 s after it, the test the moment the file was done. The file moved to Wi-Fi Direct without a stop (8 to 48 MB/s). The test ran every route with both hosts.

**21. The question for a hotspot that isn't there, seen again and from a second side.** The P30 Pro led the test and had been the S9's guest. 04:49:09 "straight on" · 04:49:11 the S9 starts joining, 04:49:12 its question is up · the P30 Pro first waits 10 s for its router (it isn't back), opens at 04:49:20 on channel 48 (no router, so no channel to keep), gives up at 04:49:40 and closes it; the S9 can't be told ("couldn't deliver lohs_end") and keeps asking. Real hotspot at 04:50:38, joined by hand 04:50:58. With the Red Magic (04:13:16) the S9 also started 1.6 s too early; its way home took 4 s, so nobody noticed. So it isn't only the case "the other phone was the guest first" (points 8 and 9, and the test in point 20): any slow way home does it. Fix, one rule for all ways:
  - Nobody is asked to join before the host has said "it's up" with name, channel and number. If the two have no link at that moment, it goes over Bluetooth; else the host's network has to be in the joining phone's list.
  - The next host opens at once, on the channel of the hotspot it just left. It doesn't wait for its router first.
  - When the host closes or gives up, the question on the other phone goes away, with "P30 Pro is trying again".
  - One question per hotspot: a new try replaces the old one. Here two ran side by side (joined twice in the log, the Wi-Fi settings opened three times).
  - The test for it: from both sides, and once with a leader whose way home is held up for 60 s.
**22. The way home of an older phone.** The P30 Pro used its four searches for the hotspot and had none left for the router: 55 s, and Eyad had to tap it. The last search is kept for the way home and used up all the same ("0 left" at 04:49:11), because one was enough only when it finds it. Fix: two are kept on a phone that doesn't come home by itself.
**23. "38.5 s of it waiting for a tap"** counts only the leader's own question. The time counts from the first question on either phone until it's joined. "Back on … by Android" is also written after a tap in the Wi-Fi settings: if Velox had opened them, "by Android, or by a tap in the Wi-Fi settings".
**24. The waiting test's line changes back and forth** between two reasons (six times in a minute). It keeps the first one until that one is over.
- P30 Pro over the router: 11 and 18 MB/s against the Red Magic's 106 isn't the router's fault alone: the Red Magic and the S9 talk to each other directly, the P30 Pro can't, and its link to the router was weak (21 to 29 MB/s, signal -57).

# Test 5 of 0.2.5.4 (29 December, 05:08, Red Magic and S9), for 0.2.5.5
**25. A link picked by hand was closed after one second: "nothing sent for 5 min".** 05:08:16 Wi-Fi Direct picked on the S9, 05:08:31 both on it, 05:08:32 closed. `KeepAlive.lastUse` holds the time of the last file or message with that device, whatever the route; making a link doesn't start it again. It hits every fast link: Wi-Fi Direct and hotspot, picked or by Auto, and the PC has the same code (`RouteSwitch.LastUse`). It shows only when nothing was sent for five minutes before. Fix: the five minutes start when the link is ready, on both devices, and again with every pick, file, message or opened picker. A file that waits for the link holds it. Unit test: last use an hour ago, new link, still open after 4 min 59 s.
- What test 5 was meant to show (a leftover after Velox is swiped away) is still open: the link was already closed when the Red Magic's Velox was swiped away at 05:08:46. Again with 0.2.5.5.

# Test 6 of 0.2.5.4 (29 December, 05:12 to 05:19, P30 Pro and Dell), for 0.2.5.5
Good: the test on the Dell waited for the file both times and started 0.1 to 0.5 s after it, and the one started for the wrong phone (Red Magic, 05:14) ended with one tap and harmed nothing.

**26. The PC takes the address of another phone's group for its new one.** Both files (05:12:38, 05:15:58): the Dell says "on the group as 192.168.49.115", the P30 Pro can't reach it, the file goes back to the router at 8 to 12 MB/s, and Wi-Fi Direct is left out for 10 minutes. .115 is what the Dell had in the Red Magic's group (04:22, 04:24); the P30 Pro gives it .206. Every phone's group uses 192.168.49.x, and the Red Magic's was the last one before each of the two (test 16 before the second). `Wlan.WaitForIp` takes any address with the right beginning, even from an adapter that isn't connected ("address after 0.0 s", point 19), and after 10 s without an answer from the phone the PC reports the link as ready all the same (`RouteSwitch`, "on the group as"). Only a tap on "Try Wi-Fi Direct again" (15 s and 7 s later) got it going. Fix:
  - An address counts only on an adapter that's connected to that group, and only once the phone answers on it.
  - The phone's own address doesn't answer within 2 s: the old address is given back and a new one asked for (IpReleaseAddress, IpRenewAddress), then once more leave and join. Never "ready" without an answer.
  - **Auto gave up after one try (Eyad, "even more dangerous": left alone, the whole file rides the router).** Auto has three tries (`Mover.go`), but only for a link that doesn't come up. The PC had said "ready", so the first try counted as done; in `arrived` nothing got through, and `Bad.failed` closed the route for 10 minutes at once. Phone and PC have the same code. Fix, for every route and both programs:
    - "Came up, but carried nothing" is a failed try like any other: the same three tries, each from a clean start (new group or join, new address). The file runs over the router all the while.
    - Left out only after all three. The same file then gets one more round after 2 minutes, if the switch still saves a minute or more; not only the next file.
    - The card says it plainly: "Wi-Fi Direct didn't work · going over the router (slower) · trying again in 2 min", with "Try now".
    - Test: the first link carries nothing, the second does; and one where all three carry nothing. No tap in either.
  - **The card said the wrong thing:** "Wi-Fi Direct came up, but nothing got through · sending over Wi-Fi Direct", while the file went over the router (05:12:54, 05:16:14). The sentence is made before the link is closed (`over(p)`); it takes the route the file is really on.
  - Test: PC with phone A, then with phone B, then A again. Real PC only.
**27. Android asked half a second after the PC's hotspot came up** (Eyad's own finding; same as points 9 and 17). Hotspot ready 05:17:42.7, asked 05:17:43.2, seen by Velox's own search at 05:17:49.0, closed by Velox at 05:17:58.5. Velox can't see what Android's window shows or when it searches; "found nothing" is Velox's guess and the log has to say so ("Android didn't join in 15 s: closed"). With point 9 the question comes when the network is in the list.
  - **Every hotspot join of this night that Android finished by itself (Eyad's question: is it the timing, and is the Red Magic slow?):** S9 12.6 and 12.6 s, Red Magic 23.3 and 23.5 s, P30 Pro 32.7 s. Equal per phone and about 10 s apart: that looks like Android's window searching every 10 s or so, with the first search too early every time (asked 0 to 0.6 s after the hotspot opened, or before it). The Red Magic needs one round more than the S9. There is nothing in the code for one brand; `joinWifi` is the one path for tests, Auto and picks by hand. Not proven: how much of it was the tap on "Connect".
  - **Never waiting for ever (Milo):** not in a fresh list 20 s after "it's up" (three searches), or Android refuses more searches: the host is asked whether its hotspot is still up. Yes: Android is asked all the same, once, and Velox's own card follows if that fails. No: no question, and the reason is said (point 9).
  - **An old entry doesn't count as seen.** 04:18:11 and 04:18:52 "seen after 0.0 s", in lists 44 and 263 s old: that was the group from the Wi-Fi Direct part with the same name. `lookFor` takes only an entry newer than the moment the host said "it's up" (`ScanResult.timestamp`).
  - To be measured in 0.2.5.5 with the same phones: seconds from "it's up" to joined, before and after.
**28. "Opened the Wi-Fi settings · by Velox"** is written after a tap on "Copy password and open Wi-Fi" too (05:18:01, 05:18:18). It says who: "you tapped" or "by itself".

**29. The speed test: round 2 counts, and the numbers are approximate (Eyad, 29 December: "we must stay honest, but no one said exact").** Today a route is measured until two rounds agree within 10 %, up to four rounds of about 9 s. Checked in all logs at hand (27 to 29 December, 21 tests, 91 routes; 36 of them went to a third or fourth round, 61 extra rounds):
  - After two rounds the result was within 10 % of the final one in 23 of 36, within 20 % in 32.
  - The fastest route would have changed in 3 of 42 directions, always between routes less than 5 % apart (62.8 and 61.0, 86.7 and 83.2, 83.0 and 81.2).
  - The third round mattered when the first two were far apart: 9.3 and 59.2, 8.0 and 33.5, 92.4 and 23.8. Two rounds would have been wrong by 42 to 46 % there.
  - **Round 2 alone is the result (Eyad's idea: "the first round does not count, it's nearly a warm-up").** Checked against 18 real files (same two devices, same direction, same route and host, a test within 11 minutes; steady speed of the file; 22 comparisons, because four files had a test before and after): within 20 % of the file: round 1 in 12 of 22, **round 2 in 16**, the middle of rounds 1 and 2 in 14, the middle of all rounds in 16. So the extra rounds buy nothing. The middle of all rounds was wrong in the same places as round 2: P30 Pro and A15 (files 24 and 30, tests 16 to 20), Dell to Red Magic (72, test 53), Red Magic to S9 over the router (109, test 77; point 18), and two files from and to the P30 Pro that were slower than any round (60 and 46, tests 76 and 73).
  - **Rule:** warming up, round 1, round 2; round 2 counts. Round 1 already agrees with the warming up: it stays at one, as today. **Only when round 2 falls more than a third below round 1** (2 of 36: 92.4, then 23.8; 11.7, then 7.5) it's measured on, up to four, and the middle counts. That saves 57 of the 61 rounds, about 24 s a test on average. Against the middle of all rounds the fastest route changes in 4 of 42 directions, the largest gap 33.7 and 30.0 MB/s.
  - **One line under the title "Speed test": "The numbers are approximate."** (Eyad.) No "about" beside each number. The speeds stand there as whole numbers (58 MB/s, not 58.1; under 10 with one decimal); the log keeps the decimals. Routes within 15 % of each other: "about the same", and none is called the fastest because of a few MB/s; Auto's order decides then (`Auto.EQUAL`). A file's own speed is measured, not approximate, and stays as it is.
  - Nothing else is left out: every route, every host, both directions.
  - Point 18: the wait for the direct link stays; its "up to 6 rounds" goes, this rule takes its place.
  - Phone (`Speed.kt`) and PC the same. The numbers above become a unit test.

**30. One steady run instead of rounds: SETTLED, Eyad said yes (29 December, 06:17)** (Eyad, 29 December: "what round 2 failed to make, round 3 and round 4 are not going to fix"; discussed with Milo, Pachat 234 and 235). It takes the place of the rounds in point 29; the line "The numbers are approximate", the whole numbers and "about the same" stay.
  - **Why:** the test sends bursts of 1 + 3 s, closes all 8 connections, turns round and starts again (`Speed.upload`, `download`). A file runs one way without a stop. Where round 2 missed the file, all the rounds missed it too. Four times the file was faster than the test. Not proven yet that the bursts are the reason; the air changes as well.
  - **How:** one run per direction, sent the way a file is sent (streams, pieces, buffers, answers), only without the storage. **The test copies a file (Eyad, 29 December, 06:23 and 06:25; Milo, Pachat 243):** for each route and host 10 s one way, then 10 s back, without a stop, through the same code as a real file (`Transfer`, `Lanes`), only not read from or written to the storage. A fixed 20 s and not a fixed size, because the speeds are so different. The first 3 s of each way are the warming up; the result is what arrived in the 7 s after that, divided by the time, as on a file's card. Never made longer and never run again inside the same test (Milo).
  - **"Not steady", fixed before building:** more than two of the 7 seconds are over 25 % away from the middle one, or the last three are over 15 % away from the first three, up or down (both inside the counted 7 s, never the warming up), or a single one of them is under half the middle one (Milo: one deep stall must not pass as steady). The result is shown with that word, and Auto trusts it less than a steady one. (Milo proposed 15 % for single seconds; Wi-Fi jumps more than that on good links.)
  - **How "not steady" looks (Eyad, 29 December, 06:34):** the number always stands there, with a yellow exclamation mark beside it, on both devices. A tap on it says what happened, in one sentence: "The copying almost stopped for a moment, so this number isn't 100 % reliable." / "The speed kept jumping, so …" / "The speed was still falling (or rising) at the end, so …". No mark: it was steady.
  - The made-up data must never be the slow part: same pieces and streams as a file, made and thrown away fast enough. If a device can't keep up, the result says so (Milo).
  - **The progress bar (Eyad):** 0 to 100 % over the 20 s, like copying a file, with the speed right now beside it. At 100 % the result stands there and it's done. The way it's copying ("Red Magic → S9", then back) stands above it. Setting up and joining stay outside the bar: the step in words only. On both devices.
  - **Log:** the speed of every second, of the test and of a file (one line for a whole run, not one for each second), with direction and the time spent waiting for the storage. The first seconds of the run are today's burst, so one log shows both ways of counting. Then a real file right after it.
  - **Two numbers, never mixed (Milo):** what the route carries (test, and files that didn't wait for the storage) and what a file really gets there (storage included). A file held up by the storage says only "at least" about the route. Each with direction, date, size and where it came from. Auto compares routes by the first and works out the time left by the second.
  - **What no test can see:** the storage of the receiving phone. 27 December 15:46, 7.04 GB to the P30 Pro: 78 MB/s for a minute, then 47 to 66, waiting for its storage 95 to 98 % of the time.
  - Open: the file right after that, from the P30 Pro, 46 MB/s against 73 in the test (waiting for the network, phone cool).

# Test 8 of 0.2.5.4 (29 December, 05:50 to 06:04, the OnePlus 15 with the Red Magic and with the P30 Pro), for 0.2.5.5
Good: router, Wi-Fi Direct both ways, and a 2.40 GB file on Wi-Fi Direct at 46.6 MB/s. Only the hotspot part went wrong, in four different ways.

**31. The Red Magic can't open the OnePlus's lock (the same as 25 December, `PLAN-v0.2.4.md`).** Eyad, 29 December: the network was in the Red Magic's list, he typed the password, and it said it can't connect. So it was refused, not missed. The hotspot is made as a group with "WPA2 only asked for", and the Red Magic still sees `RSN-SAE+PASN`, `MFPC`, `RSNO` on it (05:55:21, list 77 s old: the hotspot of 05:52 to 05:54 was on the air then; the entry itself could be older, so very likely, not proven). By hand it fell back to the router three times in half a minute (05:53:19, :30, :46). The P30 Pro got into the same kind of hotspot in 8.6 s, the Dell did on 25 December, and the Red Magic itself gets into this group in 0.6 s with Android's Wi-Fi Direct connect. So the 0.2.4 fix doesn't work on this phone.
  - **The log can't say why:** `sec()` does nothing when `isPccModeSupported` is false, and "WPA2 only asked for" is written all the same. It says "this phone can't choose the lock" then. The guest says which lock it sees in a fresh list, and the host logs it.
  - **When the guest sees the new lock (`RSNO`) and isn't in after its first try:** the host opens Android's own hotspot instead, if it comes up on 5 GHz and keeps its Wi-Fi (the OnePlus: both yes; its lock is read from `softApConfiguration`; which one it has isn't known yet). Not in there either: the other phone hosts. No tap is asked for on a lock this phone has failed at.
  - Before that chain: one request without the radio address (Milo; the P30 Pro's had none). By hand there's no address either and it was refused, so it's one try, no more.
  - The result is kept for this pair, host and lock, so the host that works comes first ("no record yet" twice in a row on 29 December). A test started by hand still tries both.
  - No rule for a brand: only what's seen and what failed.
**32. Velox hung up its own link.** The OnePlus was in the Red Magic's hotspot after 10 s (05:54:31.7). `joinNow` saw the address, waited 0.9 s for Android's answer to its own request, called it "not by Velox's request" and let go of the request in `finally`. Android then took the network away (05:54:33.2, EPERM on the next connection). The P30 Pro's answer came after 0.9 s, just in time. Fix: with a request of Velox's still open for that network, its answer is waited for (10 s), and the request is held for as long as the link lives. Host: "joined, but not reachable" instead of "couldn't join", and one more try.
**33. "Seen" means seen now.** Three times "seen after 0.0 s" from lists 73, 77 and 80 s old: the group from the part before, with the same name. Point 27 has the rule (newer than "it's up"). An old entry also isn't used for the radio address and the lock in the request.
**34. Two questions for one hotspot, and it closed under Eyad's hands.** The OnePlus was asked at 06:00:41, the P30 Pro's hotspot opened at 06:00:50 and closed at 06:01:10, while the OnePlus still showed its question (Wi-Fi settings opened at 06:01:06). Eyad remembers it the same way: he tapped the network twice on the OnePlus and nothing happened (06:01:13 and 06:01:24, it left the router and came back both times), "like a ghost network"; the hotspot had been gone since 06:01:10 and only its name was left in the list. He then brought the P30 Pro back to the router himself (the log says "by Android"), the new hotspot opened at 06:02:10, and the next tap got in at 06:02:26. Then 55 s to the router (no searches left), a second question on top of the first, and both "joined" (105 s and 17 s). Points 21 and 22, plus: a new try ends the one before it, on both devices, so only one question can be open (Milo); "joined by hand" is also what the last line says, not "not known"; the host keeps its hotspot open as long as the other device's question is open, and at least 60 s when it can't hear it. The time spent waiting for a tap counts over all tries (17.1 s shown, about 95 s real).
**35. Searches: four in two minutes have to be enough (the old chat's review, 29 December).** Per phone and test: Wi-Fi Direct 1, hotspot 1, way home 2. One search takes about 5.5 s on the Red Magic; `seek()` starts at 0 and 5 s and stops at 7 s, so the second never comes back in time (6 of 6, 05:51:04 again). New: one search, started 2 s after "it's up", waited for up to 7 s; asked when seen or at the end. In a test, a free search is waited for instead of asking blind. This takes the place of the numbers in points 10, 17, 22 and 27 (three searches). Point 10 stays only for phones that get in without a search.
  - Also from that review: a resumed file gets a new place in the queue (it kept its old one). Point 29 takes the place of point 7.
  - **Point 14 (real Wi-Fi Direct with a PC) gets a build of its own, right after this one (Eyad, 29 December, 06:17).** Its naming (point 13) stays in 0.2.5.5.

# Test 5 again (Red Magic, S9) and test 7 (Red Magic, P30 Pro), 29 December, 06:36 to 06:45, for 0.2.5.5
**Test 5 passed:** Velox swiped away on the Red Magic (06:38:08), its group was gone on both within 1.3 s, nothing left behind; the same on the S9 (06:39:26, 06:40:43). The pick is back on Auto after a restart, as planned. **Test 7: all 6 switches landed** (Eyad: "went flawlessly"), but with taps: "Connect" for each of the three hotspot joins, and two for the P30 Pro's way back to the router.

**36. Why Android asks "Connect?" every time.** It remembers a yes for one exact access point and skips the question only when the next request names that one again (Android's own guide). Asked before the hotspot is in the list, Velox can't name its radio address (`startAsk` with `seen == null`), and all three joins were like that. So asking only when it's seen (points 17, 27, 33) also takes the question away from the second time on. The first time for a hotspot keeps its one tap. Not proven: whether each phone keeps the same radio address for its group (the OnePlus did, twice). The log writes the address each time; a phone that changes it will go on asking.
  - `approved()` counts per name today; it counts per name and address then.
**37. Wi-Fi Direct: ask first, search only after a failure.** The Red Magic searched 7 s before every join, saw the group in none of them (9 of 9 on 29 December, with the old chat's five), and was in 0.3 to 3 s after asking. Once it wasn't allowed to search (06:37:53): in after 0.3 s. So: ask at once; not in after 5 s: one search, then ask again. Two failures like that on a phone in a row: it looks first again (`p2p_look`, for any phone, gone after a good join). This settles points 10 and 35: Wi-Fi Direct normally costs no search, the hotspot gets 2, the way home 2. The old chat was against it because of 0.2.5.2, where the wait was 14 s; the 5 s limit is the difference.
**38. The P30 Pro doesn't come home by itself.** Both times it used its two searches, waited 10 s, and only came back with the small Wi-Fi window (14.5 and 14.0 s; the Red Magic: 3.8 s by itself). So two searches don't solve point 22 on this phone, and Android gives an app no way to put it back on the router. A phone that needed the window the last two times gets it after 3 s instead of 10, with the line saying one tap is needed.
**39. The small Wi-Fi window stayed open** after the phone was back (06:45:00; Eyad tapped beside it). Android has no way to close it, but Velox can come to the front over it, as it does after a join (`front()`). Both are logged. To be checked on the P30 Pro.
**40. A real goodbye was taken for an old one.** The S9 closed Velox (06:39:26) and said the link was over; the Red Magic "ignored an older link's end" and tried to set it up again with a phone that was gone. Cause: `onGroupEnd` doesn't clear `linkNo`, so the S9 still had the number of the link before. It's cleared there, and a phone that's asked to host takes the new number. After a goodbye nothing is set up again by itself, only after a link that broke.
**41. Waiting for Bluetooth while the other phone is back.** The S9 was on the router again at 06:39:54, and the Red Magic waited for its Bluetooth answer until 06:40:18; the hotspot Eyad picked at 06:40:10 waited for that too. Heard over the router: the wait over Bluetooth ends at once. A newer pick ends it as well.
**42. Who joined (Milo).** Android doesn't tell an app who tapped "Connect". What Velox does know is written: "Android's question was open for 5 s, then joined: a tap on Connect, most likely", instead of only "by Velox". A hotspot picked by hand has "[Direct]" on its lines while it joins; it's "[Hotspot]" (Eyad's naming rule).

**More tests for updates from another device (Milo, 28 December):** a newer version name with the same or a lower code, 0.2.5.10 against 0.2.5.9, odd names; signer unknown: never shown as checked; another device's file first, after Cancel, or at the same moment; an accepted device that comes back with a new key.

# FINAL LIST FOR 0.2.5.5 (29 December, 08:20, after all tests of 0.2.5.4; checked by Milo and Claude, Pachat 250 and 251). Waits for "build".
Newer beats older: where a point above says something else, this list counts. Numbers in brackets are the points with the details.

**A. Hotspot and joining**
1. The host opens first and says "it's up"; only then the other phone starts (8, 9, 21). It keeps its hotspot open as long as the question is open there, 60 s at least when it can't hear it (34).
2. The joining phone looks about 2 s after "it's up", and once more at about 9 s. Only an entry newer than "it's up" counts (27, 33). As soon as it's seen, Android is asked with name and radio address, so a "yes" given once is remembered (36). Not seen after 20 s: the host is asked whether it's still up, and Android once without the address (27).
3. One question at a time. A new try ends the old one on both devices (21, 34).
4. Velox keeps its own request until Android has answered, and as long as the link lives (32).
5. A lock a phone can't open (31): refused once, that network isn't asked for again. A file or Auto: the other phone hosts at once. A test, which has to try both hosts: the host opens Android's own hotspot, then the other phone hosts. No try without the address here, it would only be a second tap for the same network. The result is remembered.
6. Searches per two minutes: Wi-Fi Direct 0 (1 after a failure), hotspot 2, way home 2 (35, 37). None left in the middle of point 5: Velox doesn't wait for one, it asks Android once 10 s after "it's up". **Replaces 10, 17, 22 and the numbers in 27 and 35.**
7. Way home: a phone that needed the small Wi-Fi window twice gets it after 3 s (38), and Velox comes to the front when it's back (39).

**B. Wi-Fi Direct and Auto**
8. Ask at once, search only after 5 s without success (37).
9. A link that comes up and carries nothing is a failed try: three tries, then the same file again after 2 minutes; the card tells the truth, with "Try now" (26). Cancel or Pause ends the waiting retry. A route picked by hand stays the pick: the retry is on that route, another one is only offered.
10. The five minutes until a quiet link is closed start when the link is ready (25).
11. A goodbye is believed, and nothing is set up again after it (40). A wait over Bluetooth ends when the other device is back (41).
12. The sentence about Auto, AUTO'S PICK and the file's route come from one function (15). Old router and hotspot numbers are cleared once (20).

**C. Speed test**
13. It copies like a file: 10 s one way, 10 s back, the first 3 s don't count, for each route and host (30). **Replaces 7, 29 and the rounds in 18.** The direct link between the phones is there before the count starts (18).
14. Bar from 0 to 100 %, live speed beside it, "The numbers are approximate." under the title, whole numbers, "about the same" within 15 %, a yellow mark with a reason when it wasn't steady (29, 30).
15. Nothing is left out or taken from history (13). A finished test lets the other device go at once (16). Time spent waiting for a tap counts over all tries (23, 34). The waiting line keeps its reason (24).

**D. PC**
16. Its address on a phone's group is new, on the right adapter, and answers, before the link counts (19, 26).
17. The update stops without GitHub's checksum (updates, 4).
Real Wi-Fi Direct with a PC (14): its own build after this one.

**E. Names, log, small things**
18. A link joined as ordinary Wi-Fi is a Hotspot, everywhere, with a PC too (13).
19. The log says who tapped, or that it isn't known; which lock was asked for and which was seen; each second's speed in one line (28, 30, 31, 42).
20. Log button in every chat, "Collect both" = last hour. The "busy" message is sent from 0.2.5.5 on, without showing anything; 0.2.6 only draws it.
21. Updates from another device: checked like GitHub's, only from accepted devices, only when asked for (updates, 1 to 3).
22. Queue: a clock that runs ahead doesn't jump it, a resumed file gets a new place; "the other device didn't answer" is its own outcome (Milo's 5 and 6, old chat).

**F. An older Velox on the other device**
23. Files and routes work the old way, and nothing waits for a message an older version doesn't send ("it's up", the goodbye with its number, "busy", the retry). The speed test says "Update Velox on the other device first", with the update button, and shows no number measured the old way.

**Not in it:** free space and the save folder (Eyad, no version yet), real Wi-Fi Direct with a PC (own build), the new look (0.2.6).

**Order of building:** joining first (A), on the two virtual phones from both sides, then left alone. Then updates between devices (21), so a quick fix can reach every phone if joining goes wrong on real ones (Android installs only newer versions, so the way out is always forward). Then the rest.

**Before the release:** compile, unit tests, two virtual phones started from each side, the Windows app. **Then on real devices, first:** Red Magic with S9, Red Magic with P30 Pro (count the taps: 5 in test 7), P30 Pro to the Dell after the Red Magic; and test, file, test once more, to see which number moved (Milo). One device still on 0.2.5.4 for a short check of F.

# After 0.2.5.5: notes for the next build (waits for "build")
**From the old Claude chat's review of the finished 0.2.5.5 (29 December), all checked in the code**
1. **A slow storage can hold Auto back for 7 days.** `Auto.noteStorage` / `asFile` (phone and PC) keep the pace of a file a storage held back, per device and direction, for every later file; a fast file doesn't clear it. Router 18, storage 20, Wi-Fi Direct 60: `decide()` says "stay". Use it only while this file itself is held back by its storage, and clear it after a fast file.
2. **From one hotspot straight to the next in a test, the question lives 60 s only.** Without a connection between the two, no sign of life gets through (`relay`, `stillJoining`), so the host closes while the question is still open. Send the sign over Bluetooth too; until then say it on the card. (30 s after the last sign, new in 0.2.5.5, only helps when signs came.)
3. **"Can't open this lock" stays for 30 days and can't correct itself:** a locked group is never tried again. Let a test started by hand try it once.
4. Confirmed for Milo: the clean start's numbers come from the clock, so a restart doesn't matter. The local lease is built (`Desk.exists`, every 10 s).
5. **The setup's line about the hotspot is wrong for the P30 Pro (Eyad, 29 December).** It says "this phone would lose its Wi-Fi for it". With Huawei's own hotspot switch it keeps its Wi-Fi: he shares Wi-Fi with friends that way, without mobile data. What drops the Wi-Fi is the private hotspot Android opens for apps (log 25 December, 03:19:01), and that's the only one Velox can open there. New text, only where Android can't say it or says no: "Measured in a speed test. The hotspot Velox opens can drop this phone's Wi-Fi; the one in the phone's settings may not." The check itself stays off on such phones. Same in the card's wording ("loses Wi-Fi with its hotspot on" → "with Velox's hotspot on").
6. **"Try anyway" beside that line (Eyad's idea, 29 December).** A small button on the setup's hotspot line, where the check was skipped because the phone could lose its Wi-Fi. A tap runs the check once, right then: opens Velox's hotspot for a few seconds, notes its band and whether the Wi-Fi stayed, closes it. Rules: only by a tap, never by itself; not while a file or test runs with any device (it waits its turn); if the phone isn't back on its Wi-Fi 3 s after closing, Android's small Wi-Fi window opens, as after a test. The result replaces the line: "opens on 5 GHz, keeps Wi-Fi" or "opens on 5 GHz, drops the Wi-Fi".

7. **Results: both numbers, equally big, on the right (Eyad, 30 December, 02:04).** Today each host shows one big number (`Row.score`: the lower, the higher or the average, depending on the setting) and both directions only in a small dim line under it, so it reads as if one was left out. New, for every route and host, in the card, the panel and on the PC: two lines with the sender first, "RM11 → A15 41" and "A15 → RM11 37", same size, in the route's colour. No single number, and never only "back". The yellow mark stands beside the number it's about. The marks FASTEST and AUTO'S PICK stay on the host's line.
8. **First test of 0.2.5.5 (Red Magic and A15, 30 December, 02:02), good:** the update from one phone to the other, both ways of Wi-Fi Direct and of the hotspot, one question per phone, home in 3 to 4 s, the search budget held. To look at: the Red Magic's first try into the A15's Wi-Fi Direct group failed after 5 s and worked after a search (11 s in all); the A15 got into the Red Magic's in 0.7 s without one.

9. **From Milo's review of the same log (30 December), small:** a small file's time is too short in the log (11.9 MB "in 0.1 s", really 0.45 s: the receiver's clock starts too late); "straight on to RM11's hotspot, without the router in between" isn't true when the next host goes home first (3.8 s here): check whether it has to wait for that, else say what happens.

10. **SEVERE (Eyad, 30 December, 02:21): Wi-Fi Direct broke in the middle of a file, Red Magic → OPPO Find X9 Pro, the Oppo hosting.** He was sending a message at that moment. The file went on over the router by itself, was back on Wi-Fi Direct after 8 s and arrived.
    - **In the code a message doesn't touch the link:** `sendText` only writes one line on the control connection. The log doesn't show messages at all, so when he sent it isn't in there. To add: "message sent / received" with its time, never the text.
    - **The group died 120 s after it was made** (asked for 02:16:53.6, ended 02:18:53.8 on the Oppo), "by: not known" on both. Nothing of Velox's closes a group then. In all older logs groups lived longer than that without trouble (Red Magic 324 s, A15 338 s, also on Android 17), so it's not every phone.
    - **Two suspects: a limit of 2 minutes on the Oppo's side, or the message.** One case only, not proven. Test: message early in a big file, then stay in the chat untouched past two minutes.
    - If it's the limit: no rule for a brand. Velox notices that a phone's group ended by itself at the same age twice, and lets the other phone host for big files, or sets up the next link before that age.
    - **FOUND (Eyad's third try, 30 December, 03:46): the Oppo's own group ends after two minutes.** Asked for at 03:41:48.8, ended at 03:43:49.7 (120.9 s), with no file running and no message sent for over a minute and a half. The first time: 02:16:53.5 to 02:18:53.8 (120.3 s), in the middle of the file. Velox has no timer that closes a group at that age. Red Magic (324 s) and A15 (338 s, also Android 17) hosted much longer, so it isn't every phone.
    - **The message is innocent:** four messages while a file was on Wi-Fi Direct, in two files, no dip.
    - **Eyad again, 05:08: nothing is done about it unless a second phone does the same.** A few seconds on the router and then back on Wi-Fi Direct is fine for him. Until then it's a flaw of that one model.
    - **ON HOLD (Eyad, 30 December, 04:55, in the old Claude chat): nothing gets built for the two-minute limit, no renewal and no learned limit, until he has tested again and the cause is known.** It's the first phone that does this, and a hidden setting may be behind it. His test: 25 to 30 GB on Auto, Red Magic → Oppo, twice, the second time with battery saver off and Velox unrestricted on the Oppo. To read in the logs: who hosts, the group's age at each end, whether it's 120 s every time. What follows here is only the idea for later. Milo on it: a deadline, not only a condition (renew at the limit minus a margin, whether the router moves or not), and the limit kept per phone, role, kind and Android version.
    - **The fix, no rule for a brand:** Velox writes down how old a phone's group was when it ended by itself. Twice the same age (within 3 s) is a limit of that phone. From then on, with a file still running, Velox renews the group shortly before that age, and the router carries the file meanwhile, so nothing is cut off. Without a router in common, the other phone hosts when the file would take longer than the limit.
    - Not simply the other host: with the Red Magic hosting Wi-Fi Direct it was 43 / 34 MB/s (channel 149), with the Oppo 105 / 108. A renewal every two minutes costs less.
    - To check: does the limit also hold for the Oppo's hotspot "made as a group" (likely the same), and for Android's own hotspot? Does it count from the start, or from the last guest who joined?
    - The log says a group's age when it ends.
    - Milo (agreed): count from the moment the group is asked for, not from "ready". Plan the renewal's search within the four per two minutes, never from the way home's share. Only a running or waiting file earns a renewal, never an idle link.
    - Eyad's wish: a message waits until the file is done. To decide after the test.
    - **Second try (Eyad, 30 December, 03:41, with a screen video): no break.** Same phones, the Oppo hosting again, 2.41 GB. Three messages during the file: one while it was still on the router, two on Wi-Fi Direct. No dip, no change of route. So a message alone doesn't end the link. Eyad: "it only happens on the first time".
    - **Not tested: the two minutes.** The file was done when the group was 28 s old, the log ends at 66 s. The first break came at 120 s.
    - For the message: in the first chat it stands above "Wi-Fi Direct ended", so it was sent before the end.
    - Small, from the video: the card went on saying "Wi-Fi Direct is probably faster: setting it up" with "Skip" for about 13 s after the file was already on Wi-Fi Direct.
11. **The Red Magic as guest needs a search first:** its first try into a new Wi-Fi Direct group failed after 5.2 s in both tests (A15, Oppo) and worked 0.3 s after the group was seen. Once it had seen the group, the next file was on Wi-Fi Direct after 0.8 s without a search.
    - Later the same night: with a search running it got in within 0.6 s, even when the group never showed up in the list (03:41, 03:44). Without any search it failed. So start the search and ask Android to join after 2 to 3 s, instead of waiting the full 7 s for the list.
12. **The Red Magic couldn't host on the router's channel** in the Oppo's test ("internal error" three times, then channel 149: 43 / 34 MB/s instead of 105 / 108). A minute later its hotspot opened on channel 36.
13. **After the test one place said Wi-Fi Direct, the other Hotspot (Eyad, 30 December, 03:08, Red Magic and Tab S9 Ultra).** Both devices were on the same link: the tablet's Wi-Fi Direct group, which the Red Magic could only join as ordinary Wi-Fi. Velox counts that as hotspot, but the pick stays Wi-Fi Direct. So the line under the name says "Hotspot · chosen", the button beside it "Wi-Fi Direct", and the chat both, one after the other ("Now on the hotspot … Route: Wi-Fi Direct (chosen)").
    - The line has to say what's true: "Hotspot now · Wi-Fi Direct chosen" (`Ui.kt`: `m == p.route` counts as reached here, it must be `m == p.shownRoute`). Never "Route: Wi-Fi Direct (chosen)" when it isn't that.
    - For about a second after joining, the guest really shows Wi-Fi Direct (`useLink` sets the route, `linkHow` comes later). Set both together.
    - Wi-Fi Direct picked by hand, and only the hotspot way worked: once searches are free again, try the other host before taking a phone off its router. The Red Magic hosted it at once 25 s later.
14. **Why Wi-Fi Direct didn't get in there: no searches left.** The failed shortcut (15) had used all four of the two minutes for the way home. Without a search the Red Magic failed twice (5.2 s, 6.1 s): the same as 11, third log in a row. The log said "the last two are kept", but none were left: say the real number.
15. **From one hotspot straight to the next: the Red Magic couldn't open its own ("Wi-Fi is busy" for 17 s).** It didn't get home by itself: Eyad put it on the router by hand after about 50 s (30 December, 03:34), then it hosted. Worked with the A15 and the Oppo. Suspect: its Wi-Fi Direct request of 03:02:50, which never got an answer ("did not come up in time"), was still stuck in Android. After such a timeout the request has to be cancelled and Wi-Fi Direct restarted (a new channel) before anything else; and after about 5 s of "busy" the shortcut gives up.
    - **Why nothing helped it home:** during the shortcut Velox holds back Android's small Wi-Fi window (`Home.quiet`), and when the shortcut fails that stays on until the end of the test (`PhoneRoutes`, "once more from the router"). Turn it off right there, before `Home.again()`, so the window comes after 10 s as always.
    - Milo (agreed): every way out of the shortcut gives the window back (done, failed, stopped, timed out), and holding it back runs out by itself.
    - All four searches were gone after 25 s. The way home should keep one for later, or open the window at once when none are left.
    - **The log said "back … by Android".** Without the window Velox can't know who did it: it has to say "by Android, or by hand".
16. **The Red Magic as Wi-Fi Direct host failed once, in the test (10 s without a group), and worked three times:** the quiet check at 02:59:57, then 03:06:41 and 03:07:27, both with a file. One failure mustn't be shown or learned as "can't host": in a test, try once more.
    - Milo: "Wi-Fi is busy" is tried again, a silent "no group" isn't (one wait of 10 s in `report`). Both failures came right after the Red Magic had been a guest on the tablet's link; after closing its own link it hosted again within 5 s. So: wait until it's really out of the other's network, and one more try.
17. **The tablet's hotspot: 0.4 MB/s towards it, 26.6 back.** The number stands in the results. Not explained. Seen in the log: the tablet stayed on the router (channel 104) while hosting on 36, and asked for a direct link (TDLS) over the router just when the hotspot started. Check: no TDLS while a hotspot or group is being set up; a result this low (under a tenth of the other direction) is measured once more.
    - From Milo's question: Auto trusts an unsteady number half (`Auto.kt`), but the memory of who hosts better takes it at full weight (`Hosts.measured`). An unsteady number must count less there too.
18. **"Couldn't open its hotspot (no answer)", but it was open.** The tablet's group was up after 0.5 s, the answer never arrived, 15 s were lost. An answer needs a receipt too, not only the question.
19. **Wrong warning "the router isn't passing anything … restart it"** right after the tablet had updated through Velox. 9 s later they were connected over that router. Suspect: the direct link (TDLS) of the old Velox was still there. No such warning in the first 30 s after an update or a start on either device.
20. **The channel in the chat can be old:** the Red Magic said channel 36, the tablet was on 149 (Android had moved the group). Take it from the guest when it's joined.
21. **The PC still shows Wi-Fi Direct in many places (Eyad, 30 December, 04:10): point 13 of 0.2.5.5 was only half done.** With a phone there are two hotspots, named by their host, in orange with the hotspot sign. `Peer.NameOf` / `Peer.Shown` exist, but only some places ask them. All places found (`windows/Velox/`):
    - Colour: a file's bar and speed (`Models.cs`, `TransferItem.WayColor`), the live line and its dot (`InfoItem.LiveCol`), the glow of the busy device (`Peer.BusyRoute` / `LookBusy`), the steps of a line (`MainWindow.xaml.cs`, the "direct" violet), the test's full log (`LiveTest.cs`, `SpeedLine`).
    - Sign and name in the device list: `MainWindow.xaml`, `HasDirect`, "Wi-Fi Direct".
    - Words: the route list of the speed test (`MainWindow.xaml`, "Wi-Fi Direct"), its explanations and the question before it (`MainWindow.xaml.cs`), "Closing … with", "This closes …", "… dropped", "The … link stopped answering", "Route: … (chosen)" (every `Race.Label` with a phone, in `Visit.cs`, `RouteAsk.cs`, `Routes.cs`), "going on to Wi-Fi Direct", "the same link as Wi-Fi Direct", "Wi-Fi Direct is set up at once" (`Mover.cs`).
    - The log's tag: "[Direct]" for a phone's hotspot (`Logs.cs`).
    - The phone too, with a PC: "Now on Wi-Fi Direct" and "PC on Wi-Fi Direct at …" (`Routes.kt`), "Wi-Fi Direct carries …" (`Lanes.kt`), "Wi-Fi Direct is set up at once" (`Mover.kt`).
    - So it can't happen again: one place decides name, colour and sign for a device; nothing else may ask `Proto.RouteLabel`, `Race.Label` or `RouteColors.Of` with a bare route. A unit test looks for it, and a picture of every screen during a file and a test with a phone is checked before the release.
22. **Red Magic → Dell: 55 s on the router before it moved.** The phone's group came after 6 s ("internal error" three times on channel 36, then channel 149). Then the Dell had no address for 40 s: 25 s without a word in the log, left, joined again, gave up. The next try, on channel 36, took 1.8 s.
    - `JoinPhone` waits 25 s whether Windows is connected or not, and doesn't say which. Look every 0.3 s: not connected after 6 s means search and join again; connected without an address after 6 s means ask for one again. Both in the log.
    - Suspect, not proven: Windows still had the group in its list on channel 36, from the test a minute before, and looked there. So search before joining when the group's channel differs from last time.
23. **A15 → Dell: 27 s on the router, because the first link was given up too early.** It was ready after 4.6 s, nothing got through for 5 s, Velox closed it. The first data showed up on the Dell 1.8 s after that. The second link needed 3.0 s for its first data (Red Magic: 0.4 s). Why it starts so slowly isn't known.
    - While the file still runs over the router, a new link costs nothing: give it 15 s for its first data, not 5 (`Lanes.watch`, a link that isn't `proven`, with another one running). Same on the PC.
    - Passed: it moved by itself, no "Try again", and no mix-up of the two phones (what this test was for).
24. **Speed test, Dell's own hotspot: "0.0 MB/s" one way, and the sentence says "do about the same".** The Dell never answered what had arrived, so nothing was measured. That's "not measured", never 0.0, once more if there's time, and no comparison with a missing number.
25. **"Most likely a tap on Connect" (04:05:09), but Eyad didn't tap as far as he knows.** Android can let a known network in by itself. Say "a tap, or Android by itself", and don't count it as waiting for a tap.
26. **After the test the P30 Pro stayed off the router until Eyad put it back by hand (30 December, 04:22 to 04:23).** The same held-back window as in 15, on the other phone this time, and there nothing can end it: `onNext` sets `Home.quiet`, and only the test's results (`onRaceShare`) clear it, but they can't arrive before the phone is home. All four searches were used up as well, and after 64 s it gave up.
    - **Milo's find: the way home already runs while the phone hosts the next part** (from 04:21:33, the group was up at 04:21:43), and its searches and its 60 s were used up before its part was over. So going straight on ends the way home, and it starts fresh, with its own searches and time, when this phone isn't needed any more. The same on the Red Magic at 03:03:56, where the running search may be why Wi-Fi was "busy" (not proven).
    - **Eyad's wish: when the test is over and the P30 Pro isn't on the router, the pop-up comes by itself.** So each phone decides for itself: the moment its own part is over (its hotspot closed, or let go of), the window is allowed again and `Home.again()` runs, whether the other phone can be reached or not. With an end of its own, at most 90 s.
    - "Over" also goes to it over Bluetooth, which worked all the time.
    - A phone that needed the window before gets it after 3 s here too.
    - After giving up, the row "… isn't back on its Wi-Fi" with "Open Wi-Fi" has to stay until it is.
27. **The rest of that test, good:** by hand, joined without a question; the way home by itself after 13 s, with the window open, and Velox in front again. Two taps in all of it: "Connect" on the Red Magic for the P30 Pro's hotspot, and the way home after the speed test. It was five on 29 December. The second round by hand wasn't done.
    - The sentence "do about the same" (81.1 / 58.7 and 84.1 / 76.3) hides that one way was 30 % faster. Say why Auto takes Wi-Fi Direct: it costs nobody the router (Milo).
    - Eyad saw the question come up and go away by itself. So 25 is right: Android answers it alone.
28. **A wrong fact is saved about a phone's channel:** right after leaving the other phone's hotspot, its channel (149) is taken for the router's ("hosted a group on channel 149 with the router on channel 149: saved"). Seen on the P30 Pro and on the Red Magic. Only a real router counts (`Home.onRouter()`).
29. **The Red Magic's "internal error" on the router's channel comes and goes:** first try in some cases, the third in others, and three failures twice tonight, then channel 149. Two more tries at 2 s each while a file runs over the router anyway, and only then another channel.
30. **The OnePlus's lock (Eyad, 30 December, 04:53): the new way works.** Its hotspot made as a group was refused again (04:50:36, "the password didn't fit"), and a fresh list showed why: `RSN-SAE+PASN`, `RSNO`, although Velox had asked for WPA2 only. So the phone doesn't follow that request (it was "very likely" in 31 of 0.2.5.4, now it's seen). Then Android's own hotspot on the OnePlus: WPA2 and WPA3 without `RSNO`, and the Red Magic got in: 97.9 / 77.4 MB/s. No password typed.
    - **Already right in 0.2.5.5:** the refusal is remembered, so the next test leaves the refused kind out and goes straight to Android's own. For files Auto takes Wi-Fi Direct anyway (2.40 GB at 89.6 MB/s).
    - Better: the guest says in its card that it can't open `RSNO`. Then it isn't tried with other hosts that have this lock either, and nobody sees a failure first. No rule for a brand.
    - Milo (agreed): the refusal belongs to that kind of hotspot and its lock, not to the phone. "RM11 hosts from now on" (`Hosts.lockRefused`, `order`) is wrong when Android's own hotspot works right after it: the success corrects it. The card says "refused, trying Android's own hotspot", never a wrong password (it was right: the same saved one let the Red Magic in 47 s earlier). And why Auto takes the slower one: the other needs a tap.
    - Price: Android gives its own hotspot a new name every time, so there's one "Connect" each time.
    - Everything else good: 3 min 8 s, both home by themselves, Wi-Fi Direct 92.6 / 95.7. Not done: the hotspot by hand, and three minutes on Wi-Fi Direct with the OnePlus hosting.
31. **The Red Magic's group isn't on the channel it says:** ready on 36, but the guest finds it on 149 (OnePlus 04:51:37, P30 Pro 04:21:09, S9 03:08:24). With the P30 Pro the test even said "same channel as the router: no hopping". So 20 isn't only wording: Velox asks for the channel again 2 s after the group is up and when the guest is in, and the guest's word counts.

**The next build in short (Claude, 30 December, 04:40; a proposal, Eyad decides. Still missing: the OnePlus test, ChatGPT's and the old Claude chat's review)**
1. **Always home:** no phone stays off the router after a test or a failed jump (15, 26).
2. ~~No break after two minutes~~ **on hold until Eyad has tested again (10).** Only the log line with a group's age goes in.
3. **Quicker off the router with a PC** (22, 23) and between phones (11, 14, 16, 29).
4. **True names and colours:** no Wi-Fi Direct with a PC (21), what's running and what's chosen (13).
5. **True numbers and sentences:** both numbers equally big (7), "not measured" (24), 17, 19, 25, 28.
6. **From before:** 1, 2, 3, 5, 6. **Log:** messages with their time, a group's age, whether the PC is connected, and who did something, or "not known".

**From Milo (30 December, 04:33), agreed:**
- **One rule above 1 to 3: the four searches have one owner.** The way home has its share, and nothing else may use it: no jump, no renewal, no join.
- **"Done" means: results saved on both devices and both back where they were.** If one isn't, the test says so ("Done · P30 Pro isn't back on its Wi-Fi yet") and doesn't hang on it.
- **One rule for 5: a number that wasn't measured is never shown, saved or compared.**
- 4 counts for the log and its tags too.
- **The jump between the two hotspots stays, on probation:** 5 s at most, never with the way home's searches, by the router without a tap if it fails, said honestly in the log and never learned from. If one of these can't be kept, tests go by the router every time.

**From ChatGPT (30 December, `docs/CHATGPT.md`), agreed:**
- Home is the state a phone had before (another network, or none), not always the router. Android doesn't let an app switch Wi-Fi off: then say so.
- Each phone starts its way home from its own event, never from the other one's word. Every exit gives the window back, also an exception.
- Renewal: the file moves to the router and has to flow there, then the old group ends, a new one opens, and the file comes back only after real data on it. The limit is kept per phone and kind of group.
- The PC logs three things apart: connected, address, first data, with the group's channel now and last time.
- Order: 1 home, 2 links between phones (joining, hosting, renewal), 3 the PC, 4 names and numbers, 5 the rest.
- Forced failures (failed jump, results that never arrive, renewal at the limit) run on the two virtual phones before the release.

# The new look for 0.2.6 (Eyad and Milo's design, 29 December)
**It replaces the older 0.2.6 look.** What of the older list stays: "Settled" at the end. Pictures: `docs/art/v0.2.6-new/`. Home comes from Eyad and Milo; the chat screen is still to come (the bubble in the video is a placeholder).

**Said by Eyad**
- Black sky with stars, red on the right behind the logo, glass cards. The left edge of a card glows in the colour of its connection.
- Dot: green = available, orange = busy.
- The two devices that work with each other stand at the top of each other's list, and only there the card glows all around. Every other device sees both in a section of their own ("Online · Busy right now"), with the normal glow only.
- The glow moves around the card and around the file in the chat, and takes the colour of each part of the edge as it passes: left the connection's colour, bottom melting into blue, top and right blue. ("One of the most beautiful things I've ever seen.")
- The progress bar glows the same way, with the shine of Windows 7 and Vista sweeping through it to the tip.

**Proposed by Claude; Eyad agreed at 03:09, details in "Settled" at the end**
- Under a busy device's name: who it's busy with; a device that isn't trusted only sees "Busy".
- A device moves to "Busy right now" only after about 3 seconds, and nothing moves while a finger is on the list.
- A busy device can still be tapped; the file waits its turn.
- Speed tests the same way, with "Speed test running" for the two in it.
- The light moves only while something runs, never in the background or with the screen off. Measured with and without it: if it costs speed, it gets simpler.
- For the end: Settings is there twice; offline is too dark; long names beside "Connect"; a device not trusted yet has no connection colour; Router a clear yellow, apart from Hotspot's red-orange.

**Smoke, PC and phone (Eyad, 29 December, 02:13 to 02:17).** Eyad and Milo's three PC pictures: `pc-smoke-*.webp`. Moving samples with the right texts and colours: `velox-pc.mp4`, `velox-android.mp4` (made with `tools/look/`).
- Smoke around the edge of what's running, in the colours of the edge beside it, flaring where the light passes. Outside the edge, never over text. Eyad took this plan; the rest of the window stays calm.
- Router is clear yellow everywhere, bars too (Eyad). Hotspot is red-orange. Bars have the true length for their speed.
- The texts in Milo's pictures aren't to be copied; the right ones come from the app (Eyad).
- **Battery (Milo's advice, Eyad: "keep that in memory"):** animations stop the moment Velox isn't on screen or the screen goes off; the glow and smoke run at a capped frame rate; with battery saver or Android's "remove animations" stars and edges stand still. Stars and smoke are ready-made pictures, nothing is blurred anew per frame. To be measured on the A15, the weakest phone: battery and file speed, with and without.

**Stardust, not smoke and not fire (Eyad, 29 December, 02:26 to 02:34; "very close to what I have in mind").** It replaces the smoke above, and it's a little less than that. Pictures: `stardust-*.webp`, and both videos.
- Like the dust around stars in telescope pictures: hair-thin threads along the edge, soft dust between them, tiny star grains. Uneven: it gathers in places and is nearly gone in others.
- Around what's running: all the way, and it lights up where the light passes.
- At the corners of the other cards, chat bubbles and panels too, quieter (Eyad, from Milo's picture).

**Text colours and the lock (Eyad, 29 December, 02:59 to 03:05)**
- Text that belongs to a route takes the route's colour everywhere, as in the pictures: the running line, the route's name, results, log, and the small line under a finished file ("4 MB · Router").
- No grey text on the glass: it's hard to read. Secondary text is a light blue-white, told apart by size and weight. Offline is calmer, but readable. Measured for contrast on the brightest spot of the background.
- **The lock is for encryption, the shield for trust (Eyad, 03:06: "I agree on all of it").** Closed lock: files between these two devices are really encrypted, both have it on. Open lock: one of them has it off or can't; tapping it says which one and why. The large shield stands in the question that accepts a new device ("Do you trust this device?"), not on the home screen.
- **No lock in 0.2.6.** It appears together with encryption; its place in the card stays free.

**Settled (Eyad, 29 December, 03:09)**
1. Under a busy device: "Busy". Who with ("Busy with P30 Pro") only where it costs nothing (Eyad: "unless that doesn't cost much resources"): it rides in the same short message over a connection that's open anyway, to trusted devices only. Found over Bluetooth alone: just "Busy", one flag in the beacon. Never an extra connection, scan or question for the name.
2. A device moves to "Busy right now" after 3 seconds; nothing moves while a finger is on the list.
3. A busy device can be tapped and sent to; the file waits its turn.
4. Speed tests follow the same rules as files.
5. Of the small pieces of the look, 0.2.5.5 takes only the log button in every chat and "Collect both" = last hour. The glowing "Speed test running" and the new log dots come with 0.2.6.
6. Of the old 0.2.6 list, the old look goes, these things stay, in the new look: the file list in a bubble with Pause and Skip, dragging a finished file into a Windows folder, the S9 in landscape (devices left, log right), the small speed window from the speedometer.
- Today other devices don't learn that two are busy. The message for it (`busy {on, with}` on the open control connection, at start and end; the beacon's flag) goes into 0.2.5.5 without showing anything, so 0.2.6 stays only the look.

**Backgrounds, name and pace (Eyad, 29 December, 03:12)**
- The background is Milo's space picture: `space-portrait-milo.webp` (1440 x 3200) upright, `space-landscape-milo.webp` (2560 x 1792) in landscape and on the PC. Cut to fit, never stretched; on the PC it keeps the red corner at the top right.
- The Velox name has the same stardust, in red only. Thin close to the letters, so the name stays easy to read.
- **All motion is slow, smooth and subtle: visible, but only just (Eyad, also for the battery).** As in the videos: the light goes around once in about 11 seconds, the shine through the bar takes about 4.6 seconds, the dust drifts at less than half the earlier pace. Slower alone saves little; it lets fewer frames a second still look smooth, and that's what saves. Lowest frame rate that still looks smooth: found on the devices.


**The samples show the look, not the layout (Eyad, 29 December, 03:52).** Colours, glass, dust, light and pace come from the videos and pictures. Every button, its place and its words come from the app as it is. Wrong or missing in the samples:
- Phone chat: Files, Folder and Speed test are a row of their own; under it the text box ("Message" is only its hint) with the round send button. The header has the device's picture, the route picker, the speedometer and the menu.
- File bubble: no "Cancel" button. Pause or Resume; Retry; when it's finished Open, Folder, Share; stopping and deleting as today.
- Phone home: the version, the pen to rename, the lines about Wi-Fi and Bluetooth, all cards and hints.
- PC: the pen to rename, the text box, and everything else its window has today.
- **REMINDER for the start of the 0.2.6 build (Eyad, 03:55): before any screen is built, go through the place of every button with Eyad,** phone and PC, screen by screen.
- **The file list is NOT in 0.2.6 (Eyad, 29 December, 23:10): 0.2.6 is big enough with the new look.** Pause, Skip and the order of single files come later, maybe 0.2.6.1. Section 3 keeps what was decided; nothing more is worked out until then.

**The edge is glass, the light travels through it (Milo's note, sent by Eyad, 29 December, 04:03).** Two layers, for every card, bubble, panel, button and the test pages. Model: `home-eyad-and-milo.webp`. Samples: `glass-*.webp`; the two videos don't have it yet.
1. Below, standing still: a hair-thin bright rim, brightest at the corners and uneven like cut glass; a second thin line just inside it near the corners and on the left; a soft glow inside that fades into the calm middle; the left end in the route's colour, strongest at the bottom left, blue above it; the little device tile is glass too; a faint halo outside (the stardust, not smoke).
2. On top, only while something runs: the circulating light, unchanged.
- A bubble is beautiful frozen and alive in motion. The still layer is painted once per size and colour and kept, so it costs no battery; with battery saver on it's what stays.
- Colours as agreed: Router yellow, Wi-Fi Direct violet, Hotspot red-orange.
- **Eyad, 04:07:** when nothing runs, everything glows softly in place (glass and stardust), nothing circulates. Only the one in action, a file, a speed test or anything else between the two devices, gets the circulating light. The tiny reflections inside the glass are what makes Milo's picture look real: they belong to the still layer.
- **The old Claude chat's advice (29 December, 05:48; for Eyad to decide when it's built):** in the samples the resting yellow cards (Router) glow almost as strongly as the busy one. Calm them down, so the running one stands out.
- **Eyad, 04:09:** at rest the glow may breathe, really, really slowly. Only while Velox is on the screen, and still with battery saver. Tried on the real phones first (A15, Red Magic): if it costs noticeable battery, it stands still.

# After 0.2.5.6: notes for the next build
1. **A number that was measured twice because it was under a tenth of the other direction** keeps the yellow mark on the card, with both numbers behind the tap (Milo, 30 December). Today the better one stands and only the log has both.
2. **From the old Claude's list (30 December, 07:08), each point checked in the code of 0.2.5.6.** Nothing here is built without Eyad's "build".
   - **Auto goes back to a fast link only twice per file:** right (`again < 2`, four places on phone and PC). With a group that ends every two minutes, a file over about 30 GB finishes over the router. A link that ran well and ended by itself shouldn't count.
   - **A pick stays the pick after a break: only partly.** On a PC a picked link is set up again. Between phones Wi-Fi Direct is set up again only while the chat is open on that phone, and once a minute at most (`onP2pDown`). With the chat closed, and for a picked hotspot, the rest of the file stays on the router. Has to follow Eyad's rule: a pick stays.
   - **The group ends twice in the middle of a file, on the two virtual phones (30 December, 07:27 to 07:33).** All three files arrived, every byte the same, no crash.
     - No common router, Auto: the link came back both times (10 to 20 s) and the file went on where it was.
     - Router there, picked by hand, both chats closed: the running file brought the link back both times. So with a file on its way the pick does come back without an open chat (the line above was too strict).
     - Router there, picked by hand, both chats open: back after the first break (two setups got in each other's way for 4 s), but after the second one, 19 s later, the rest stayed on the router. That's the once-a-minute limit.
   - **The router changes its channel while something runs: a real gap.** A speed is stored under the channel the router has at the *end* of the file or test, not the one it was measured on (`Auto.place()` is read when it's stored). The group's own channel is read again only in its first ten seconds. A link that gets slower is only written into the log.
   - **The night of 30 December has to be read again with the channel in mind.** That home router was on 104 (radar channels: phones can't host there), so groups ran on 149 and 157, beside it. The work router is fixed on 36. Same two phones, MB/s, 26 December on 36, then 30 December on 104: Wi-Fi Direct 106 / 89, then 53 / 51. Hotspot 86 / 93, then 58 / 33. Router 83 / 91, then 115 / 79. The version changed too, so it's a strong hint, not a proof.
   - Tests for later: router on 36, on 149, on about 100, and one change during a big file. The home router stays as it is.
   - **A router on 2.4 GHz with a group on 5 GHz** is called "hops" (`Hop.log`, `Auto.side`). Many phones use both bands at once, so that word can be wrong. Own case "two bands" in log, text and memory; the measured speed decides. A group that lands on 2.4 GHz is said clearly in the log.
   - **ShareDash** (MIT, only ideas, no code): its PC hosting works like `Wfd.cs` does (own group, `ConnectionRequested`, `FromIdAsync`, the device object kept). Newer Windows can set a hotspot up for one session only, without touching the user's own settings. Velox doesn't do that: it changes the band or name and puts it back. Worth taking over.
   - **USB as a route:** probably not worth it (about 30 to 40 MB/s, tethering by hand). Not Eyad's final word.
   - Confirmed: nothing is built for the Oppo's two minutes. The separate trial app is withdrawn.
3. **First real devices for Wi-Fi Direct with a PC (0.2.5.6, 30 December, 07:16 to 07:28).** Two PCs with older Intel Wi-Fi 5 cards (8260 and 8265, both with the driver of 2021), and the Red Magic with one of them. No whole test was run, only files.
   - **PC to PC: the link itself works.** Up 2.3 s after asking, no question on either screen, both stayed on the router, held for over 5 minutes. **But slow:** 5 to 7.5 MB/s, waiting for the network, not for a disk. The hotspot between the same two PCs: 22 to 28 MB/s a minute later (there the joining PC leaves the router).
   - **Why it's slow (Eyad's pictures, 07:38): Windows put the group on 2.4 GHz.** Channel 11, 802.11n, signal 92 %, in the joining PC's own Wi-Fi list (`netsh wlan show networks mode=bssid`), with two strong networks beside it on channel 10. Both PCs were on their router on channel 36 meanwhile, so each radio also had to change between two bands. The picture is of a second link, not of the slow file itself, but the same PC hosted. To try in the next build: a group made by agreement instead of one opened alone, the other PC hosting, and with a phone the phone hosting (it can choose 5 GHz; Windows can't). A group on 2.4 GHz is said on the card, and never kept when the router or the hotspot is faster.
   - **2.4 GHz isn't the main reason after all (Eyad, 08:01).** With both cards set to 5 GHz only, the same PC's group opened on channel 157 with 802.11ac, and the speed stayed the same (his word, no log yet). Next suspect, not proven: both PCs are on the router (36) and in the group (157) at once, so both cards change between two channels. In the hotspot only one of them does, and it was about four times as fast. To prove it: router over a cable, Wi-Fi only for the group. Windows' list of adapters (`wmic nic`) doesn't show the group's own link speed.
   - The log didn't say the group's channel. To do, and possible as the pictures show: read channel and band of the group from the joining PC's own Wi-Fi list, and write them down. Windows gives an app no way to choose the channel (Microsoft's own answer). The PC hotspot opened on 153 with the router on 36, so these cards do go beside the router's channel.
   - **Phone and PC never found each other,** four tries, both hosting. Both saw a TV over Wi-Fi Direct, so searching works as such. Cause not known. Known from another project (WinDrop, ideas only): a PC's group can sit on 5 GHz, where a search of only the usual three channels never finds it; and some cards are only visible while they host.
   - **Trying it slows the router down for everybody meanwhile:** the file over the router ran at 2 to 5 MB/s while one of them searched or hosted, and at 17 to 21 MB/s in between and after. A route that can't come up must be given up much sooner, and a file that's running must not pay for it.
   - **A pick is lost when the other device opens the chat: a real bug, since 0.2.4, on phone and PC.** `Visit.Entered` sets the route back to the kept one or Auto whenever no fast link is up *yet*. While a link is still being made that throws away the pick of the other device, and the answer goes back and clears it there too (07:25:16 picked on the phone, 07:25:24 Auto again from the PC). Rule: entering a chat never touches a pick that was made on the other device or is being set up. The setup that was no longer wanted also ran on for another minute.
   - **The same route picked on the second device stops the setup that's running and starts from the beginning (Milo).** It must change nothing and say "already setting up, started on …".
   - What's learned about this route counts for the pair, never for every PC (Milo).
   - Windows writes no line when a pick arrives from the other device; the phone does. Add it.
   - The log's file name says "no tests or files" although files ran: it counts only finished ones.
4. **From the old Claude, 30 December, 09:25 and 09:46, checked in the code of 0.2.5.6.** Direction agreed by Eyad: a small 0.2.5.7. It starts only with his "build".
   - **New main suspect for the slow link between two PCs, and it's Velox's own doing.** While the link is up, both PCs go on showing themselves to others: the host with `ListenStateDiscoverability` on Intensive (`HostGroup`), the joining one on Normal (`JoinGroup`, "showing itself: Started" with no "Stopped" until the link closes). Microsoft says that a card in that state parks its radio on one of the usual channels for a while, again and again, and that it can cost speed. It fits: slow on 2.4 and on 5 GHz alike. Not proven. **Fix, small: off on both as soon as the other one is in** (ShareDash never sets it). If the group ends with it, set it to None instead of stopping. The two channels at once stay the second suspect.
   - **Internet for the PC that joins the other PC's hotspot:** `Mover.cs` ("One of the two PCs has no internet while it's on") and `Routes.cs` ("this PC has no internet while it's on") say it has none. Windows shares the host's internet, so that's probably wrong; Eyad tests it with two PCs. If so, two things that are one in the code (`Beside`) have to be told apart: it costs nobody the internet (no question, Auto may do it by itself), but the joining PC still leaves its router, so a file that's running pauses for the change. Only when the host has internet itself.
   - **A group of its own when Windows' Mobile Hotspot refuses to start:** most of it is there (`Wfd.HostGroup` with name and password, `Wlan.Join`). Two catches: such a group doesn't share the internet, and on the PC tested it opened on 2.4 GHz. So it comes last, after the router too unless it's faster. Second in line, or the version after.
   - The same group joined once by pairing and once as ordinary Wi-Fi, to see what two networks at once cost: good, once the listening is off, otherwise the two reasons mix.

# 0.2.5.7, a small one (proposal, 30 December, 10:05)

From the old Claude's blocks of 09:21 to 09:46, Milo's review and the tests of 30 December. **Not started: Eyad's "build" is missing.** Details are in points 2 to 4 above.

1. **PC to PC: the searching stops while the link is up.** The joining PC stops its publisher once it's connected. The host opens the group with the state on None, and goes to Normal only when it isn't found in about 8 s, then back to None. To check first: that changing or stopping the host's publisher doesn't end the group. The state goes into the log.
2. **The group's channel and band** in the log, on both sides, and on the card when it's 2.4 GHz.
3. **A pick isn't lost** when the other device opens the chat (`Visit.Entered` / `entered`), and the same route picked on the second device says "already setting up" and changes nothing.
4. **Phone and PC finding each other:** the group for a phone is the only one with `LegacySettings`, and the only one that isn't found. Try without them, by normal negotiation: both search, nobody opens a group first. Two things to keep in mind: with the phone hosting, Windows didn't see it either, and there are no `LegacySettings` there, so they can't be the whole reason. And a group made by negotiation can be narrow (20 MHz, from a question at Microsoft), so its speed is measured before it's kept. Only one phone has tried so far; a second one, of another brand, should too.
5. **A route that doesn't come up is given up sooner,** and doesn't slow down the file on the router.
6. The sentence about the internet, and what Auto makes of it, once Eyad's test with two PCs has shown it.
   - **Eyad, 30 December, 10:05: the PC's hotspot on 5 GHz as Auto's favourite next to the router.** Checked: between a phone and a PC it already is (right after the router, without a question; Wi-Fi Direct hosted by the phone only when it's about twice as fast). Between two PCs it isn't: Auto asks. If the test shows that the joining PC stays online, Auto takes it there by itself too.
   - It stays a choice by numbers, not a fixed first place: a router with 50 MB/s or more is only left when it saves two minutes, and a PC that hosts on 2.4 GHz is slower than most routers (one PC, 22 December: 3.1 / 7.6 MB/s).
   - **To check in the code: phones that can't hold two Wi-Fi networks at once.** Velox joins the PC's hotspot for itself only, without internet for the rest of the phone. Such a phone leaves its router and has only its mobile data meanwhile. The rule "nobody loses the internet" doesn't look at that today.
7. Small: the log's name counts files that didn't finish; Windows writes a line when a pick arrives.

**Milo's review (10:04), taken in:**
- Point 1: the group starts as today, because that's how it's found in under 3 s, and the state goes to None once the other PC is in. That comes first, None from the start only if it doesn't work. Whatever Velox changes there is put back on a drop, a stop and a failure.
- Point 3: a setup that's no longer wanted stops within 3 s.
- Point 4: one attempt per pick, the new way or the old one, never both after each other. The log says who became the host, the channel and width, what the other side was seen as, and who left the router.
- Point 5, the number: 30 s in all for a phone and a PC to find each other, both hosts included, and no second round while a file is moving. (30 December: over 75 s.)
- Point 6 only goes in once Eyad's test with two PCs is done, and Auto never does it in the middle of a file on its own at first. Without the test, 0.2.5.7 is built without it.
- Two lines Milo wants explicit (11:25): point 6 needs a rule for when Auto may move the joining PC off its router and pause a file in the middle, also after Eyad's test has passed; and a narrow group from point 4 is only measured, never learned for Auto, until it beats hotspot and router for that pair.
- **ChatGPT's answers (30 December, 11:53), checked against `Wfd.cs`:**
  - Nobody documents that a group survives when the showing is set to None, or when the publisher is stopped. So: on the host only the state goes to None, the publisher keeps running and the device object is kept; never both changes in one test. If the group ends with it, that shows in one run on two PCs, and the host goes back to today's way by itself. The joining PC's own publisher is another object and can be stopped.
  - The host does it only after Windows itself has let the other one in (`OnRequest`, after `Take`), not when the other one says so. Right in the code: `Make()` doesn't wait for that when the answer already has both addresses. In the log of 07:18 the two were 10 ms apart, in the right order. It waits for it now, with a limit and a reason of its own in the log.
  - Both ways between Windows and Android use documented calls, but no maker promises that they see each other. The log says at which step it ended: seen, asked, connected, address, Velox answers.
  - The test counts as a comparison only with the same two PCs, the same host, the same file, showing on and then off, both directions..
- Not dropped, only later: the yellow mark on a number that was measured twice ("After 0.2.5.6", point 1).

**From the old Claude, 11:10, a test that needs no build:** the work router on 149 for a moment, with the hotspot between the two PCs, because PC networks opened on 149, 153 and 157 while the router was on 36. Compare with 22 to 28 MB/s. It only counts if the hotspot comes up on exactly the router's channel; the joining PC's log has it. Phones without a direct link (TDLS) are about as slow through the router as PCs are.

**From the test "does everybody come home" (30 December, 11:34, two phones, log and both screens as video):** all five parts measured and steady, nobody had to tap to join, 2 min 30 s. The Red Magic was home after 3.6 s by itself. The P30 Pro didn't come by itself in 10 s, got Android's Wi-Fi window, and was home one tap later (17.6 s). On 0.2.5.5 it had been given up after 64 s without a window, so the fix of 0.2.5.6 works. Small things for 0.2.5.7:
- The card says "needs a tap" under both hotspots although neither needed one: that text is fixed (`Rows.kt`). Say it only when Android really asked; "leaves the router" stays.
- After the last number, the phone that's on its way home goes on saying "Running · taking longer than usual" and "measuring" for 20 s, while the other one is already done. Say "Done · going back to the Wi-Fi".

- (Milo) The last line "isn't back on its Wi-Fi yet" stays, and on the P30 Pro it was written after it was back. It has to be corrected or taken away once both are home.
- (Milo) The sentence says "it costs nobody anything", but not the rule behind it: between two phones Auto never takes the hotspot by itself, because one phone has to leave the router. There's no margin in speed. Say so.

**Stop during the hotspot part (30 December, 11:44, the same two phones):** works. Stop pressed in the middle of the second direction; the Red Magic never left its router, the P30 Pro was back 4.4 s after Stop, by itself, without a window or a tap. One real mistake on the screen, for 0.2.5.7:
- **A stopped test shows the sentence and AUTO'S PICK of the test before it.** The card said both hotspots "are close" although the hotspot was "stopped before it was measured", and the badge was on "RM11 hosts" (61 / 58) while "P30 Pro hosts" had just done 83 / 61. A stopped test keeps its numbers, but gives no sentence and no badge.

- (Milo) After Stop the host still counts the link as open: its Wi-Fi lock stays on with "a fast link is open" although the group is gone, "Stopped" is written twice, and `lohs_end` can't be delivered. To look at; both phones came home all the same.

**Stop while the other phone hosts (30 December, 11:58; Milo had asked for it):** both came home, but slowly, and the host needed a tap. This one goes into 0.2.5.7.
- **The host isn't told.** On Stop the Red Magic lets go of the hotspot first, and only then sends `lohs_end`, over the link that's already gone (2 ms later). At a normal end it goes through. The P30 Pro kept its hotspot open for 24.5 s until it noticed that nobody was there (`watchIdle`), showed "Running" meanwhile, and was home 41.7 s after Stop. The Red Magic: 3.4 s.
- **The place (old Claude, 12:10):** not `PhoneHotspot.end`, which already has the right order, but `Speed.stop`: `Budget.stop()` runs the join's own clean-up before `abortAll` gets to say anything. The PC (`Routes.cs`) already has it the right way round.
- **Fix:** say it first, wait for the answer (1 s at most), then let go. No answer: say it over Bluetooth too. Then the host should be on its way home about 20 s earlier. The same order wherever a phone leaves a hotspot.
- **The Wi-Fi window after 3 s instead of 10 never came:** the count starts again at 0 whenever the phone comes home by itself, and as a guest the P30 Pro does. It only needs the window after it has hosted. Count the two apart.
- The wrong old sentence and badge again ("both hotspots are close", with one of them never measured): see above.

Not in it: a group of its own when Windows' hotspot refuses to start; the limits "twice per file" and "once a minute"; the router that changes its channel.

**Tests after it, in this order:** PC to PC once more, then with cables (before the fix "still slow" would prove nothing), then phone and PC. Still open from 0.2.5.6: is everybody home after a whole test, and Stop during the hotspot part.

# The router when two phones talk straight (TDLS): Eyad's idea, 30 December, 12:13

**Decided by Eyad, 12:20, after Milo's and ChatGPT's reviews: no new rule.** Auto already goes by the measured speed: with a known router speed within 15 % of Wi-Fi Direct (or above it) the file stays on the router and no group is made (`Mover.auto`, `fastRouter`). It doesn't matter why the router is fast. The proposal below isn't built; it stays as the record.

**What's left, and it's a gap in the learning, not a rule (0.2.6 or later, not 0.2.5.7):** on the OPPO and the OnePlus the router did about 100 in real files, but Velox never wrote that down. The router part lasted only about 8 s before the move, too short to count, so the 32 to 34 of the speed test stayed and every big file moved again. Nothing was lost but the setup (19 against 19 s). To do then:
- Learn from the first seconds of a file too, when they were steady and fast; for this pair, router, channel and direction only.
- The speed test's router part has to find the fast state. First compare its seconds with those of a real file between the same two phones (ChatGPT: time alone doesn't explain it).
- If it's ever compared while a file runs: by the time that's still to be saved, setup included, not by a percentage; sustained speeds only; one new link per file at most (Milo).
- Android 14's two calls say what was switched on, not that data takes the straight way (ChatGPT, with the source). Useful in the log at most.

**His question:** newer phones on the same router often talk straight to each other, and then the router route is about as fast as Wi-Fi Direct, sometimes faster. Should Auto favour it, or skip Wi-Fi Direct?

**What the logs of that night say** (the Red Magic with each, MB/s, towards the other phone):

| With | Router in the speed test | Router in the first seconds of a real file | Wi-Fi Direct |
|---|---|---|---|
| S9 Ultra (router on 104) | 115 | not run | 53 |
| Galaxy A15 | 41 | not run | 41 |
| OPPO Find X9 Pro | 34 | 60 to 95, a second file about 100 | about 100 |
| OnePlus 15 | 32 | up to 110 | 93 |
| P30 Pro (can't do it) | 15 to 26 | 12 | 59 to 83 |

- **He's right.** Four of the five pairs very probably talk straight.
- **The speed test misses it for two of them.** It gives the straight link 3 s to come up and measures 10 s; in a real file it was there after 1 to 4 s of traffic, in a test never. Android doesn't say when it's up. Not known why: perhaps it only comes with enough traffic, or the time since it was asked for.
- **Auto then moves for nothing.** OPPO, second file: router 103, Wi-Fi Direct 100, and the log itself says "19 s on Wi-Fi Direct; the router would have needed 19 s". OnePlus: 18 against 20 s. Nothing compares the two before the move (`Mover.go` → `arrived`).

**What it would bring:** nobody hosts, so nobody has to come home, no tap, no lock that's refused, no limit of two minutes (OPPO), and it works on a router channel where phones can't host (104).

**What it costs:** Android gives no promise. It can end by itself (distance, power saving, the router), the speed then falls to the plain router's, and Auto has to notice. On two-minute-limit phones and on 2.4 GHz nothing is measured yet.

**Proposal, to be discussed with Milo and ChatGPT:**
1. **Never skip by the phone's word "I can do it":** OPPO and OnePlus say so and did 32 to 34 in the test. Only the measured speed counts.
2. **Small, could go into 0.2.5.7:** Wi-Fi Direct is made beside the running file, as today. Before the file moves, the router's speed of the last 5 s is compared with what Wi-Fi Direct is expected to do. Within 15 %: the file stays, the new link is closed again, and the log says why. That costs nothing when there's no straight link.
3. **Then it's watched:** if the router falls well below that for 5 s, Wi-Fi Direct is made after all.
4. **Later:** a pair whose router did 80 MB/s or more in a real file isn't given a Wi-Fi Direct setup at all next time (for this router and channel).
5. **The speed test** never skips Wi-Fi Direct (Eyad: no checkpoint is left out). It has to find the straight link better: measure the router longer, or once more at the end.
6. **Android 14 and newer can be asked** how many such links are switched on and whether one is possible now (`getNumberOfEnabledTdlsSessions`, `isTdlsOperationCurrentlyAvailable`). First only into the log, to see whether it's true.

# The phone joins the PC's hotspot as a Wi-Fi Direct client (Eyad's idea, 30 December, 20:10)

Nothing decided, nothing built. **The idea:** the PC opens its ordinary Mobile Hotspot, and the phone comes in through its Wi-Fi Direct side (`WifiP2pConfig` with name and password, as between two phones) instead of its ordinary Wi-Fi.

**What it would bring:** the phone's ordinary Wi-Fi stays on the router, so its internet stays; no tap; and the hotspot is the route that works on these PCs, while Velox's own group was never seen by the phone.

**What it hangs on:** the hotspot has to announce itself as Wi-Fi Direct. `wpa_supplicant` (events.c) skips a network without the P2P mark when it joins as a group client. Windows makes its hotspot with its Wi-Fi Direct adapter, so the mark may be there; not proven. The name would have to start with "DIRECT-" for Android's `setNetworkName`; today Velox calls it "Velox-…". The Red Magic didn't see the PC's own group on 30 December (07:26), so the hotspot may fail the same way.

**Look first, without a build:** hotspot renamed to DIRECT-vx-TEST, Velox closed on both, the phone's Wi-Fi Direct page open: is the PC in the list? There: worth trying. Not there: unlikely, but not a proof.

**Correction on the internet over the PC's hotspot:** "no internet via the PC" is only true when Velox asks for the network just for itself (`WifiNetworkSpecifier`). Joined by hand, or after "Save" (`saveFirst`), it's an ordinary Wi-Fi for the whole phone, and the PC's internet can come through.

**Milo's review (20:16), taken in:**
- After 0.2.5.7, not instead of its phone-and-PC point: an experiment for 0.2.6, by hand first, unknown to Auto, normal negotiation stays as the fallback. It has to work on the Red Magic and at least one more phone.
- The look is only a hint. Do it on 2.4 GHz as well as 5: Wi-Fi Direct's search spends most of its time on 2.4 GHz channels, so "not there" on 5 GHz says little. Joining with name and password doesn't need the PC in that list. "There" only proves the mark, not the join.
- Joined isn't kept: measure the router link and the internet before, during and after, and that everything is put back.
- For the experiment: an ordinary 5 GHz channel without radar rules; Velox's sockets bound to the Wi-Fi Direct side; the speed of a real file, not only that it joined.

# Real Wi-Fi Direct with a PC: first success, and the files that don't go through (31 December, 04:17; Red Magic and SuperX, 0.2.5.6)

**It works in the test:** PC hosts, 73.5 / 70.4 MB/s, both kept router and internet, channel 36. Router 27 / 26, phone's network 95 / 62, PC's hotspot 108 / not measured.

**It doesn't work for files (phone → PC):** three links, all up, nothing usable carried. Not only the file's connections: a plain connect timed out in both directions a few seconds later, while neither side saw the group end. One piece did arrive, 22 s after the second link came up. So it isn't a binding that never works; the link itself stops carrying.

**Two suspects, not told apart yet:**
- *The hotspot before it.* The test's Wi-Fi Direct ran before the PC's Mobile Hotspot had been opened, all three failures after it. Windows gives both the same address, 192.168.137.1.
- *The direction of the connection.* In the test the PC connects for both directions, for a file from the phone the phone does.

- *The shape of the traffic (Milo, only a hypothesis).* The test sends one way at a time; a file has its answers flowing back on the side.

**The test that tells them apart (no build; order from ChatGPT):** SuperX restarted, no speed test, no hotspot. Wi-Fi Direct picked, one file PC → phone first, then one phone → PC over the same link. Both run: the hotspot before it is the suspect, so Hotspot once and Wi-Fi Direct again. Only PC → phone runs: who connects, or the direction. Neither runs: the file's own way of sending.

**Microsoft, on `WiFiDirectLegacySettings`:** Mobile Hotspot and Wi-Fi Direct can't run at the same time, and the hotspot goes first. Nothing there about what's left after the hotspot is closed.

**To log in 0.2.5.7 (ChatGPT):** the phone's network and own address of an outgoing connection, and on the PC both addresses of what came in.

**For 0.2.5.7, independent of the cause (proposal):**
- With a PC that hosts: push button first (in sight after 2.5 s, in after 7), name and password only if that fails. Five out of five times name and password only cost 11 to 20 s.
- **A direction that wasn't measured is "not measured", never 0.** Here it became "Files from RM11: the router" (26), while the hotspot did 89 a minute later. Cause: the phone had left the router, and the PC kept calling it at its old address, so its word about what had arrived never came. The phone has to tell the PC its new address over the hotspot first.
- After a link that carried nothing: no second attempt of the same kind for this file, unless picked again.
- A paused file stops a setup that runs only for it.
- "Wi-Fi Direct ready" / "Moving to Wi-Fi Direct" was the hotspot (`Mover`): the name of the route that's really up.
- Before a link is called "up", and again 3 s later: a few hundred KB both ways, not only a connect.

**Open:** phone hosts, Windows sees it in 0.2 s and fails with 0x80070288 after 0.4 s.

**Result, 04:36, after a restart of the PC, no hotspot, no speed test: real files run.** Phone → PC 8.39 GB in 118 s, 71.0 MB/s; PC → phone over the same link 2.40 GB in 34 s, 70.3. Both stayed on the router, channel 36.
- Ruled out: who opens the connection, and the file's own way of sending. The direction that had failed three times ran first, with the same code.
- Left: something that stays behind on the PC. The hotspot is the first suspect, not proven: before the first failure there was also a first group closed, the failed join (0x80070288) and the phone's network joined as ordinary Wi-Fi.
- Next, no build: (1) Wi-Fi Direct closed and opened again, a file; (2) the hotspot once, Wi-Fi Direct again, a file.
- If it's the hotspot: the speed test runs it last, so every speed test leaves the PC in the bad state for the next real file. It has to clean up, or say that Wi-Fi Direct needs a restart.
- Small: the phone's per-second line says "[Router]" for these files; the PC's says "[Wi-Fi Direct]".
- The long file went from about 83 in its first minute to about 58 in its second. Not explained; to watch.

# Wi-Fi Direct with a PC, second log of the night (31 December, 04:44): the first link is good, the later ones aren't

**All Wi-Fi Direct links with this pair, in order (phone: Android 16; PC: MediaTek RZ717, driver 26.40.3.72; both always on the router, channel 36):**

| Since | Link | Who hosts, channel | How it went |
|---|---|---|---|
| Velox started on the PC (when the PC itself was restarted isn't in the log) | 1st, 04:10 | PC, 36 | fine: 73.5 / 70.4 in the test |
| | 2nd, 04:11 | phone, 36 | not joined, 0x80070288 |
| | *phone's network as ordinary Wi-Fi, then the PC's hotspot* | | |
| | 3rd, 04:13 | PC, 36 | joined, then dead |
| | 4th, 04:14 | PC, 36 | joined, one piece after 22 s, dead |
| | *PC's hotspot* | | |
| | 5th, 04:16 | PC, 36 | joined, then dead |
| the PC restarted by Eyad | 1st, 04:31 | PC, 36 | fine for 8 min: 8.39 GB at 71.0, 2.40 GB at 70.3, a small file |
| | *closed: Router picked* | | |
| | 2nd, 04:40 | PC, 36 | **not joined, and no hotspot had been opened since the restart.** Windows' `FromIdAsync` timed out after 18 s; then pairing "Failed" at once |
| | 3rd, 04:41 | **phone**, 36 | **joined for the first time, in 5.5 s, no question.** 455 MB at 44.0 to the PC, then 50 to the phone, dead at 1.09 GB |
| | *PC's hotspot, joined by hand: about 45* | | |
| | 4th, 04:44 | phone, 149 | joined in 3.3 s, dead at once |

**What it says:**
- **The hotspot isn't needed for the fault.** It's the wrong suspect, or at least not the only one: the 2nd link after the restart already failed without it.
- **The pattern that fits both rows of links: the first one is good, every later one is sick, until the PC is restarted.** So the suspect is what's left on the PC when the first one is closed. Seen twice, so a strong pattern, not a proof.
- **Not the driver being fresh:** it had changed from 26.40.3.70 to .72 between 03:42 and 04:09 (found by the old Claude), but the second row began after a restart. The driver .72 itself may still have the fault; there's no link on .70 to compare with.
- **Not the channel alone:** links on 36 beside a router on 36 died too. 149 beside 36 was the worst.
- **Everything got slower towards the end:** 71, then 44 to 50, then the hotspot about 45 where it had done 89 and 108. On the hotspot the phone's link was 64 MB/s, earlier 108. Cause not known.
- **No file was damaged;** two were paused by hand. The 2.40 GB file went over Wi-Fi Direct, router and hotspot and arrived whole.
- After the 3rd link died the phone couldn't open a group on channel 36 any more ("internal error", five times in 8 s) and went to 149.

**Next tests, no build:** when the fault is there, Windows' Wi-Fi off and on again instead of a restart. If the next link is good, Velox can do the same by itself (it already reads the radio), or better, find what it leaves open.

**For the build (proposal):**
- Close in the right order and check it: the device first, wait for Windows' "Disconnected", then the publisher; nothing of the old link may be left before a new one starts. Log each step with its time.
- **Keep the good link.** Don't close it between two files or when Auto is picked, only when another route needs the card, or after a while without files.
- A link that carried nothing isn't built the same way again for that file.
- The phone as host works now: in 3 to 6 s and without a question, against 19 for the PC as host. Both ways stay.
- Auto stays out until a second link works as well as the first, and another pair has done it.

# Both devices keep their internet on the PC's hotspot (Eyad, 31 December, 04:45)

**What Eyad found (04:43):** the Red Magic had internet through the SuperX's hotspot once he had joined it by hand. In the log it's the first join by hand of the night: Velox wasn't on screen, so it opened the phone's Wi-Fi page. In after 8.2 s; the two joins by Velox itself had taken 18.1 and 10.9. The way home was 6 s, by itself.

**Why:** Velox asks Android for the hotspot only for itself (`WifiNetworkSpecifier`, without internet), and most phones leave the router for it. By hand it's an ordinary Wi-Fi for the whole phone, and Windows shares its internet.

**Eyad's rule:** when the PC has Wi-Fi and internet, Velox asks for the tap, so that both devices keep their internet. Nobody is cut off for a file.

**Proposal for how (his word decides):**
1. **Only when the tap gains something:** the PC has internet by Windows' own word and shares it, and the phone would lose its router. A phone that can hold both Wi-Fis keeps its internet anyway: no tap.
2. **The file never waits for the tap.** It goes on over the router and moves when the phone is in.
3. **One sentence:** "Tap Velox-… so that this phone keeps its internet." The first time Android wants the password (Velox puts it in the clipboard or saves the network through Android's own question); after that one tap.
4. **Nobody taps:** the file stays on the router. Velox doesn't take the phone's internet behind his back.
5. **It says what's true:** "both online" only after a real check through the hotspot.
6. A picked speed test: open. The tap for every test, or the join by Velox as today, since it lasts 30 s?
7. PC to PC: a PC joins as ordinary Wi-Fi anyway; the test with the two PCs says whether the website loads.

**Not known yet:** whether a join by hand costs speed. It did about 45, but the Wi-Fi Direct just before it had dropped to the same.

**Milo's review (31 December, 04:48), taken in:**
- The rule needs its second half, the way back: a network joined by hand is Android's, not Velox's. After the file Velox guides back to the router and says "back" only when the phone is there; whoever stays on the hotspot by choice is told so. (Tonight it was home by itself after 6 s, because the PC closed its hotspot. A test with others has to show that it's always so.)
- Ask only when it's worth a tap: a big file or a slow router. A "no" holds until Velox is closed.
- The check for "online" is made by the phone itself.
- Into 0.2.5.7 only whole: ask, check, way back. Otherwise not.
- On the sick links: the fault moves (not let in, then dying in the middle, then nothing at all). Before Windows' Wi-Fi off and on, restart only Velox on the PC: if that heals it, the leftover is Velox's own.
- The slower speeds aren't one trend yet: other host, other direction, and the phone's link rate had changed too.

# After the PC's hotspot Wi-Fi Direct is dead (31 December, 05:04)

**Eyad: "It's definitely the hotspot. And after the hotspot, something happens to the Wi-Fi Direct."** Same pair, same router on channel 36, new part of the log 04:54 to 05:04.

| Time | What | How it went |
|---|---|---|
| 04:43 | PC's hotspot, then Wi-Fi Direct | dead (phone hosts, channel 149) |
| 04:46 to 04:54 | nothing in the log; at 04:54:42 Velox on the PC closed, open again 3 s later | |
| 04:55 | Wi-Fi Direct, **phone hosts**, 36 | **in after 0.9 s, no question. 8.39 GB to the phone in 84 s, 100 MB/s; nine files back, 4.06 GB, 54.0** |
| 04:58 | PC's hotspot, joined by hand in 8.2 s | 1.72 GB, 55.9 |
| 04:59:24 | phone hosts, 149 | the PC doesn't see it in 30 s |
| 05:00:23 | PC hosts, 36 | joined by push button, 0 bytes, dead |
| 05:01:00 | **Velox on the PC started again** | |
| 05:01, 05:02 | PC hosts, twice | the phone doesn't see the PC any more |
| 05:02:36 | phone hosts, 149 | the PC sees nothing at all |
| 05:03:36 | **Windows' Wi-Fi off, on 6 s later** | |
| 05:04:16 | phone hosts, 149 | joined in 7.9 s, about 10 MB, dead |

**What the whole night says now:**
- **After the PC's hotspot, no Wi-Fi Direct link carried a file** (04:13 to 04:16, 04:44, 04:59 to 05:04), until something healed it. Eyad is right that it's the strongest trigger; our "probably innocent" was too much.
- **It isn't the only one:** 04:40, a good link closed and opened again, no hotspot since the PC's restart: not let in.
- **It can heal without a restart of the PC, as far as the log shows:** 04:55 came after the hotspot of 04:43, with Velox started again and about ten minutes in between. (Whether Eyad did anything else in that gap is asked.) Velox started again 1.5 minutes after a hotspot healed nothing. So time may matter more than the new start.
- **Wi-Fi off and on isn't judged yet:** the link after it was on 149, and no link on 149 carried a file tonight, healed or not.

**A mistake of Velox's own:** when the phone had joined the hotspot by hand, Velox says "Back on the router" at once and opens the phone's group 0.4 s before the phone is really back (04:43:56.9 against 57.3; 04:59:23.5 against 23.9). "No router", so it takes 149, and afterwards the router's channel is refused ("internal error"). **It has to wait until the phone is home.**

**Speeds by who hosts and which way (good links only):** PC hosts 71 to the PC, 70 to the phone; phone hosts 54 to the PC, 100 to the phone.

**Correction, 05:10 (Eyad's answer): he did restart the PC between 04:46 and 04:54.** The log doesn't show a restart, so the reading above was wrong in two places: nothing healed by itself or by waiting, and 04:55 was the first link after a restart.

**So the count is now:**
- **Three starts, three times the first Wi-Fi Direct link was good** (04:10, 04:31, 04:55). When the PC was restarted before the first of them isn't known.
- **After the first one was closed, no later link was sound:** four without a hotspot since then or with one, not let in, dead at once, or dead in the middle (04:41: 455 MB and 1.09 GB, then dead).
- **The hotspot has never been tested alone.** Every time, a first link had been opened and closed before it. 04:40 failed without a hotspot. So "the hotspot" and "closing the first link" can't be told apart yet, except by 04:40, which speaks against closing.
- What heals: a restart of the PC, 2 of 2. Not: Velox started again (05:01). Not judged: Wi-Fi off and on (the link after it was on 149).

**The test that decides (no build), each after a restart of the PC:** (A) hotspot first, a file, then Wi-Fi Direct for the first time. Sick: the hotspot does it alone. Good: it's the closing. (B) Wi-Fi Direct, a file, Router, Wi-Fi Direct again, no hotspot at all: 04:40 once more.

**Speed (Eyad: "it felt like the hotspot", and he checked that both were on the router the whole time):** the log says the same. Both on the router, channel 36, Wi-Fi Direct on 36, the phone hosting. PC to phone: 100 MB/s over 8.39 GB, 106 to 108 in most ten-second lines, single seconds above 130 on the PC's side. With the PC hosting the same way did 70. The hotspot's best tonight was 108. So who hosts matters, and with the phone as host Wi-Fi Direct is level with the hotspot, without a tap and with internet on both.

**For the build (proposal):**
1. Wait for the phone to be home before Wi-Fi Direct starts (both ways of joining).
2. Keep a good link open between files (ChatGPT and we agree).
3. For a pair that has carried a file over Wi-Fi Direct: Wi-Fi Direct first, the hotspot only when it fails or by hand. Whoever picks the hotspot isn't stopped.
4. After a hotspot, a short check with real data before Wi-Fi Direct gets a file; if it's sick, router or hotspot at once, without the 20 to 60 s of trying again.
5. The speed test does the hotspot last and leaves the PC sick: it has to say so, until there's a cure.
6. "Nobody is offline on it" about the PC's hotspot is wrong for most phones (the old Claude's find), and Auto must not take a phone off its router on the strength of it.

**Milo's review, taken in:** a group that lands off the router's channel is suspect in itself, also when the phone was home (04:42 to 04:44: refused on 36 five times). The check with real data covers that.

# The hotspot alone is enough (31 December, 05:22)

**Eyad's test: the hotspot on its own, before any Wi-Fi Direct.** Same pair, router on channel 36. The PC freshly started (05:17), as the test asked.

| Time | What | How it went |
|---|---|---|
| 05:17:28 | **PC's hotspot first**, joined by hand in 7.9 s | to the phone: 337 MB at 104, 1.72 GB at 99.5 |
| 05:18:36 | hotspot closed, both home on the router | a file at about 29 |
| 05:19:11 | **first Wi-Fi Direct link since the start.** Phone hosts, channel 36, in after 1.2 s, no question | **2.5 to 2.9 to the phone**, 0 in the first seconds; after 30 s the PC's plain connect to the phone timed out too |
| 05:20:29 | phone's network joined by the PC as ordinary Wi-Fi, channel 149 | 902 MB to the PC at 34 to 37, steady |
| 05:21:25 | Wi-Fi Direct again, phone hosts, 149, in after 2.9 s | about 580 MB to the PC at 17 to 21, steady, until Eyad paused it |

**Beside it, 04:55, the same thing without the hotspot:** PC freshly started, first Wi-Fi Direct link, phone hosts, channel 36, the same 8.39 GB file, the same direction: **100 MB/s.** With the hotspot before it: **under 3.** That's the only difference we know of (and a small router file in between).

**What it says:**
- **Eyad is right: the PC's hotspot alone is enough to spoil Wi-Fi Direct.** One pair of runs, but as clean as it gets. "It's only the closing of the first link" is out.
- **04:40 still stands:** once, closing and opening again was enough without a hotspot. Seen once; perhaps a second cause.
- **The fault sits in the PC's Wi-Fi Direct side.** With the fault there, the same phone group carried 35 when the PC joined it as ordinary Wi-Fi.
- **Channel 149 isn't deadly:** the last link carried 580 MB on it. "No link on 149 carried a file" doesn't hold any more; it's slower, because the phone and the PC serve two channels.
- Whether joining the phone's network healed something (3, then 20) can't be said: the direction was the other one.
- **The tap costs no speed:** joined by hand, the hotspot did 99.5 and 104, as fast as joined by Velox (108).

**Overruled by Eyad, 31 December, 05:30 (see "Wi-Fi Direct with a PC: only by hand, and the link stays open" below): no rule of Velox's looks at the hotspot's past. What follows, with Milo's review, is only the record.**

**For the build (proposal; replaces points 3 to 5 of the section before):**
1. **Wi-Fi Direct and the PC's hotspot don't mix within one start of Windows.** Velox remembers that the hotspot has been open since Windows started (by Windows' start time, so a restart clears it).
2. Not opened yet, and the pair has carried a file over Wi-Fi Direct: Wi-Fi Direct first, and the good link stays open between files.
3. Opened already: Velox doesn't try Wi-Fi Direct with this PC by itself. Hotspot (with Eyad's tap) or router, at once, without a minute of trying. Picked by hand it's tried once, and the card says why it may fail and that a restart of the PC brings it back.
4. The speed test keeps the hotspot last and says afterwards that Wi-Fi Direct with this PC needs a restart of Windows now.
5. All of it learned per PC, not assumed for every card: the check with real data decides. Other cards may not have the fault.

**Milo's review (05:25), taken in:**
- Three states, not two: the hotspot is known to have been open, known not to have been while Velox was watching, or **not known** (Velox started later). Kept with Windows' start time, so a new start of Velox doesn't forget it. "Not known" may try Wi-Fi Direct once, behind the check with real data, and falls back at once.
- The card says that a restart of the PC is the way back *we know*, not the only one: the last link got to 17 to 21 without one.
- Only the PC's own hotspot, not the phone's.
- 04:40 stays its own item: a good link stays open. If that needs big changes, it goes into a build of its own.
- It fits 0.2.5.7 if it stays this narrow.

**Open, Eyad decides:** (1) does the tap rule go into 0.2.5.7, whole (ask, check, way back)? (2) Does Auto take Wi-Fi Direct with a PC now? The old Claude and ChatGPT: not before a second pair has done it. Proposal: by hand in 0.2.5.7, Auto after that.

# Wi-Fi Direct with a PC: only by hand, and the link stays open (Eyad, 31 December, 05:30 and 05:48), for 0.2.5.7

**Not started: "build" is missing.**

**Decided by Eyad:**
1. **Auto never takes real Wi-Fi Direct with a PC, and the hotspot plays no part in decisions about it.** The two are kept apart until Wi-Fi Direct is understood. Whether the hotspot has been open since Windows started is only a note in the log.
2. **After a Wi-Fi Direct test the group stays open.** It's closed and cleaned up only when the route at the top is changed.

**How point 2 is meant to work:**
- Eyad picks Wi-Fi Direct at the top, then starts the test. The link is up by then, so **the test measures that very link** and leaves it alone. Today it closes it first ("Closed leftovers first", 05:36:35) and opens up to four of its own, each closed after its numbers (`Wfd.Test`).
- A file waiting for the end of the test goes straight onto the same link.
- "Closed: nothing sent for 5 min" doesn't apply to it either (`CloseWhenIdle`). It costs some battery, so the card says that the link is open.
- Still closed: a link that's dead, the other device gone, Velox ended.
- Both hosts are never tried in one manual test any more: each has its own entry (see "Current link").
- The log names the link by its number, with both addresses and ports, for the test and for every file and resume, and says what was made new.

**The test it's for** (Milo and ChatGPT, each on his own, asked for the same): one open link, PC hosts, channel 36. Speed test, new file, second new file, pause and resume, speed test again. Then the same after a fresh start without the hotspot.

# "Current link (…)": a manual test leaves its link open, for every route (Eyad, 31 December, 05:50), proposal for 0.2.5.7

**Eyad's idea, wider than point 2 above:** a test of one route, started by hand, turns the tab at the top (also from Auto) into **"Current link (Wi-Fi Direct)"** or **"Current link (Hotspot)"**. The link stays until another tab is picked; only then comes the clean-up. So files can be tried right after any manual test.

**What it needs, so that nothing else breaks (Claude):**
- **Only tests of one route, started by hand.** "All routes" and Auto's own tests go home as today.
- **One entry per host in the list of tests (Eyad, 05:54), so there's never a winner to choose:** Router, Wi-Fi Direct with each host, Hotspot with each host, by the devices' names. The test runs that one link, both directions, once. **Whatever was picked last stays open.** Picking the next one closes the one before, cleans up, and opens the new one. (Before: "the faster one stays"; out, because the two directions often disagree about who is faster.)
- **The picked host doesn't work:** it says so and goes home. Velox never takes the other host instead by itself.
- Comparing all hosts is what "All routes" is for.
- (Milo) Picking host B while host A's link is open: A is closed first, then B is tried; B fails: home, said plainly. Never two links at once.
- (Milo) A test never cuts a running file: it waits for the file, as today. The tab at the top does what it does today, it moves the running file to the picked route (Eyad uses that in his tests).
- (Milo) If what the tab showed before is gone too, it lands on the router, or on "not connected".
- **It's only this link, not a pick.** If it dies, the other device goes or Velox restarts, the tab goes back to what it was before, and says so. Velox doesn't open it again by itself.
- **Stop, or no link that worked:** home, as today.
- **Somebody may be offline the whole time** (a PC on the phone's hotspot, for example). The tab says who.
- Both devices show the same tab, and either one can change it.
- It replaces two rules here: everybody home after a test, and the closing after 5 quiet minutes. The router has nothing to keep.

**Already there in 0.2.5.6:** the test "Current link" measures the link that's open, sets nothing up and closes nothing (`Race.Current`; seen in the code, in none of our logs so far). Pick Wi-Fi Direct at the top, wait for the link, test "Current link", send files: the deciding test needs no build.

**The top menu names the hosts too (Eyad, 05:56: "as clear as the hotspot"):** the same entries at the top and in the tests, Wi-Fi Direct with each host on its own. Picked there, only that host is tried.

**What it's for: which Wi-Fi Direct fails after the hotspot, and which one is faster.** Known so far, Red Magic and SuperX, files in MB/s:

| | Phone hosts | PC hosts |
|---|---|---|
| Healthy, to the phone | 100 (04:55) | 70 (04:35) |
| Healthy, to the PC | 44 to 54 (04:41, 04:57) | 71 (04:32) |
| Files after the hotspot | dead (04:44, 05:04, 05:34), under 3 (05:19), 17 to 21 (05:21) | dead (04:13, 04:14, 04:16, 05:00), all within 75 s of it |
| Tests after the hotspot | never joined (05:38, twice) | 62 to 86 and 87 to 105 (05:36, 05:37), over 2 min after it |

Missing: a file on a link the PC hosts, more than 2 minutes after the hotspot; and a test right after it. So "tests work, files don't" has never been seen on one and the same link.

**06:07, the missing box, filled (Eyad's test, "Current link", then a file, all on one link):** PC hosts, channel 36, 32 minutes after the hotspot, no restart of the PC since 05:17.

| On the same open link | To the phone | To the PC |
|---|---|---|
| Test "Current link", 06:07:08 | 65.5 (106 at first, about 57 at the end) | 78.1 |
| **Resumed file, 06:07:32**, two seconds after the test | **78.6**, 1.54 GB in 19.5 s, finished | not tried |

- **The test's link carried a real file, a resumed one, faster than the test.** Files and resuming don't break Wi-Fi Direct as such.
- **"Sick until a restart" is out for files too.**
- The file had been paused three times, and only ever run on the router before. It isn't the whole round yet: no new file, no pause and resume on this link itself, no second test.
- **What's left as the cause:** the time after the hotspot, the phone as host (and channel 149), or the direction. **Every file that died on a link the PC hosts was going to the PC;** this one went to the phone. The test did both ways, so the direction alone isn't likely.
- Small: the card said 70.0 (router start mixed in); the phone's line per second still says [Router] for Wi-Fi Direct, and its log says "Done: wfd measured".
- 12 of the 18.5 s to join went into name and password again, which has never worked: push button first (already on the list).

**Next: the same right after the hotspot,** test first, then a file to the PC on the same link; if it dies, once more after three minutes. (Milo) When the two hosts are compared: the hotspot is opened and closed anew before each one, or the order is turned round once. Otherwise the second one simply had more time.

**The round with the new list, each host on its own:** freshly started PC without the hotspot, then after the hotspot at once, then after 3 minutes. Each time on one open link: test, new file, pause and resume, test.

# The cure: switching the PC's Wi-Fi adapter off and on (found and filmed by Eyad, 31 December, 06:18 to 06:40)

**What he does:** Windows Settings, Network & internet, Advanced network settings, "Wi-Fi" (the card itself, not the second entry for its virtual adapter): Disable, "Yes", Enable, "Yes". Windows isn't restarted, Velox stays open, the phone isn't touched. By his account, turning Wi-Fi off and on isn't enough.

**The log, all with the PC hosting on channel 36, MB/s, test "Current link":**

| Time | State | To the phone | To the PC |
|---|---|---|---|
| 06:19 | PC's hotspot itself | 57.6 | 59.2 |
| 06:19:51 | hotspot closed | | |
| 06:19:55 | router | 26.5 | 27.8 |
| 06:20:49, same link again 06:21:30 | Wi-Fi Direct | **4.0**, 3.3 | **0.6**, 0.5 |
| 06:27:25 | new link | 2.7 | 0.7 |
| 06:28:42, same link again 06:32:16 | **Velox restarted**, new link | 3.5, 4.0 | 0.5, 0.6 |
| 06:33:46 | new link, **14 minutes after the hotspot** | 2.1 | 0.5 |
| 06:35:45 to 06:36:09 | **adapter off and on** | | |
| 06:36:33 | new link, made by Velox itself | **115** | **89.5** |
| 06:36:54 | four new files on that link | | **97.8**, 3.23 GB |
| 06:38:01 | PC's hotspot again | 94.8 | 83.6 |
| 06:38:32 | hotspot closed | | |
| 06:38:54 | Wi-Fi Direct | **4.5** | **0.6** |
| 06:39:30 to 06:39:44 | **adapter off and on** | | |
| 06:40:06 | new link, made by Velox itself | **92.6** | **77.0** |
| 06:40:33 | a new file on that link | **111**, 837 MB | |

**What it settles**
- **Hotspot, sick; adapter off and on, healthy: twice in a row,** and the hotspot in between made it sick again.
- **Files are innocent.** The test is just as sick on a sick link, and files fly on a healthy one, both ways.
- **The fault is on the PC, in the card or its driver.** The phone wasn't touched. An old entry in the phone (Milo's reading) doesn't fit: here the PC opened the connections and they were sick too.
- **Waiting isn't a cure:** still sick after 14 minutes. Neither is a new link, nor restarting Velox.
- Perhaps a bonus: before the cure the hotspot did 58 and 59, after it 95 and 84. One run each.

**Still open**
- 05:36 and 05:37: healthy 2 minutes after the hotspot. Eyad doesn't remember touching the adapter, and the log shows no sign of it. **A lead, only a guess (Claude):** it's the one time tonight that the PC had been a guest in the phone's group (05:34:53) after the hotspot and then hosted itself. In the sick rounds (04:13 to 04:16, 05:00, 06:20 to 06:33, 06:38) it had only hosted since the hotspot. Perhaps being a guest and leaving frees something. To try once the host can be picked: hotspot, phone hosts, PC hosts, test.
- The phone as host after the cure; other PCs and cards (the Dells); whether one automatic restart of the device does the same as his two clicks.

**For the build. Eyad, 06:46: agreed, the speed decides.** (His own first idea was to restart the card before every Wi-Fi Direct with a PC; dropped by him, because the card may be fine.) It's for phone and PC, and PC and PC.
1. Velox judges only by the link itself, never by the hotspot's past (his decision of 05:30 stands): Wi-Fi Direct picked by hand, up, and a short check with real data is far too slow or gets no answer.
2. Then a card: "Wi-Fi Direct is stuck on this PC. Restart its Wi-Fi card? Offline for about 20 s." Only after a tap, never while anything runs, never by itself.
3. One command instead of two: `pnputil /restart-device` (Windows 10 2004 and later, administrator rights), so one "Yes" from Windows. `Firewall.cs` already asks that way. To test first: does it cure like off and on? If the restart fails, the card must be switched on again whatever happens.
4. Afterwards home on the router, a new link, the check again. It worked: say so. It didn't: say that a restart of the PC is the way.
5. Later, maybe: only the virtual adapter, so the router stays (the old Claude's idea).

**The next log (06:48 to 07:03): third time, and what exactly is sick**

| Time | State | To the phone | To the PC |
|---|---|---|---|
| 06:49:45 | PC's hotspot open for 30 s, nothing sent over it | | |
| 06:50:35 | router | 27.3 | 27.5 |
| 06:51:34 | Wi-Fi Direct, PC hosts, 36 | **2.6** | **0.5** |
| 06:52:19 | **phone's hotspot**, the PC on it as ordinary Wi-Fi, 36 | **107** | **70.2** |
| 06:53:19, 06:54:23 | Wi-Fi Direct, PC hosts | 3.3, 4.0 | 0.5, 0.5 |
| 06:55:52, 06:57:06 | same link, after the PC's network changed at 06:55:15 and 06:55:50 (what was done: ask) | 5.0, 5.9 | 1.3, 1.4 |
| 06:59:35 | Velox restarted, new link | 2.3 | 0.5 |
| 07:00:33 to 07:00:45 | **adapter off and on** | | |
| 07:01:05 | Wi-Fi Direct, PC hosts | **116** | **77.2** |
| 07:02:10 | phone's hotspot, 149 | 81.2 | 59.5 |
| 07:03:04 | Wi-Fi Direct, PC hosts, **no cure before it** | **121** | **90.3** |

- **The cure: three out of three.**
- **Only the PC's own hotspot makes it sick,** and opening it is enough. The phone's hotspot doesn't.
- **Only Wi-Fi Direct is sick, not the card:** ordinary Wi-Fi did 107 in the middle of it, on the same channel.
- **A good link can be closed and a new one is good too** (07:01, 07:03), as long as the PC's hotspot stays shut.
- The guess about 05:36 failed in the form that can be tested today: after being a guest as ordinary Wi-Fi it was still sick. As a real Wi-Fi Direct guest: open.

**Milo's conditions for the offer, taken in:** everything is put back as it was found (router, hotspot, other links), checked, and said honestly if it isn't; the question says that internet and hotspot stop too; the command goes to the physical card by its fixed identity, never to a virtual one; "far too slow" gets a floor that a merely slow PC doesn't reach, and after a no it isn't offered again on that link; never while the PC's hotspot serves somebody; the log notes when an adapter goes off or on.

**A thought for later, Eyad decides:** healthy Wi-Fi Direct with the PC hosting (121 / 90) beat the PC's hotspot (95 / 84), without a tap on the phone and with both online. If other PCs show the same, the PC's hotspot could become the last choice, and the sickness would hardly ever start. Until then the isolation of 05:30 stands.

**Two bugs seen in it**
- The result card of "Current link" says **"RM11 hosts"** although the SuperX does: the test doesn't pass on who hosts (`Race.Current`, `Entry`).
- **Stop doesn't stop** a "Current link" test: pressed at 06:27:34 and twice more, it ran to its end at 06:27:46. The same at 06:48:39, 06:50:49, 06:51:38, 06:53:29, 06:54:30 and 06:55:59. Stop in "All routes" works at once (06:50:16). **This one is fixed before the new card is built (Milo).**

# Another PC: slow, but not sick (Eyad's log, 31 December, 07:05 to 07:21; Red Magic and Dell AIO_2)

Windows 10 22H2, Intel AC 8265 (Wi-Fi 5), driver 22.100.0.3, on the router at channel 36. MB/s, test "Current link".

| Time | What | To the phone | To the PC |
|---|---|---|---|
| 07:05:37 | Wi-Fi Direct, PC hosts | the phone didn't see it | |
| 07:06:32 | Wi-Fi Direct, phone hosts, 36 | 17.3 | 19.3 |
| 07:07:17 to 07:07:28 | adapter off and on | | |
| 07:07:37, 07:08:04 | Wi-Fi Direct, phone hosts, 36 | 16.0, 15.4 | 26.7, 26.1 |
| 07:08:26 | a new file on that link | | 19.8 |
| 07:09:30 | **phone's hotspot, 36, the PC on it as ordinary Wi-Fi** | **52.4** | **62.9** |
| 07:10:15, 07:12:50 | Wi-Fi Direct, phone hosts, 149 | 19.9, 20.9 | 13.0, 12.1 |
| 07:17:32 | PC's hotspot, 2.4 GHz, channel 1 | 6.1 | 3.0 |
| 07:18:28 | Wi-Fi Direct, phone hosts, 149, right after it | 21.9 | 18.9 |

- **Not the SuperX's sickness.** The hotspot didn't cause it, and the cure changed little. Two differences (Milo): this hotspot ran on 2.4 GHz, and the phone hosted the group afterwards. So 5 GHz and PC-hosted groups on other PCs are still open.
- **Wi-Fi Direct is just slow on this PC,** a third of the phone's hotspot on the same channel. A guess: the card keeps two connections at once, or the group is narrow. The recorder has to show the link speed of the group.
- **So there's no order that holds for every PC.** Here: phone's hotspot (the PC is offline on it), then Wi-Fi Direct, then the PC's hotspot. On the SuperX: Wi-Fi Direct with the PC hosting. Learned per pair, never carried over.
- **The offer to restart the card must not come up here:** 12 to 27 is slow, not sick. Sick was 0.5 to 6.
- **A possible price of the cure:** on 30 December this PC opened its hotspot on 5 GHz (channel 153). After the adapter was off and on, Windows refused 5 GHz three times ("WiFiDeviceOff"). Perhaps chance; perhaps the card has to learn first what's allowed in its country. To check before any offer is built.

**Bugs in it, for 0.2.5.7**
- **The PC's hotspot hangs while starting.** Twice after "starting it with the band on Any" nothing more came for a minute and longer (07:13:33 to 07:15:46, 07:19:14 to 07:21:19); the hotspot was even on at the next start. A limit, an honest message, and everything put back.
- "the phone is asking you to join" is written about 40 times in 10 s (07:17:13 on).
- (Milo) "This PC: 5 GHz, channel 36" is the router's line. In a test of a 2.4 GHz hotspot or a group on 149 it has to say so, and name the tested link's own channel.

# FIRST in the next version, whatever happens: the deep recorder (Eyad, 31 December, 09:35)

His words: "the deep recorder goes in the next version no matter what happens, even if it's a separate app if you like, or a separate exe small file. I need it. I want it." It was agreed for 0.2.5.7, and Claude left it out without asking him first. **It isn't cut or put off again without his word, given before the build.**

- One button on the PC, "Deep recording". Windows asks once. A helper with administrator rights starts Windows' deep Wi-Fi trace (`netsh trace start wireless_dbg`), ends it by itself after a set time or at Stop, and closes. Same exe, or a small one of its own if that turns out safer or simpler: he doesn't mind which.
- The helper takes no orders while it runs, except "stop". The trace has a size limit, and it's ended also when Velox crashes.
- Velox's own recorder runs along on the same clock, so the second to look at is known.
- Without the contents of what's sent. It holds network names, so it stays on the PC until he sends it, and never goes on GitHub.
- To check first: does the trace go on while the card is switched off and on, and how does the important part get out of the big file?

# What the next version brings, in this order (Eyad, 1 January 2027, 21:43 to 21:46). Not built before his "build".

1. **The deep recorder**, whatever happens (31 December, 09:35).
2. **Files saved safely:** the sync before "received", and the pieces checked after a break.
3. **The Governor's brain** (Eyad, 2 January, 01:11), from `docs/GOVERNOR.md`: section 1 (leaving the router), section 2 (who hosts), sections 4 and 5 (the tab on both devices, back to Auto after 5 minutes; they belong together), and from section 3 only this: files leave a sick link that Auto opened by themselves.
   - **After the new look:** the rest of section 3 (the "Too slow?" hint, offers of another host) and section 6 (battery triangle, order of the questions), because they are things to see.
   - Before the release the rules run against the made-up speed curves, the same on Android and Windows. Eyad's first test with it: does building Wi-Fi Direct disturb two phones that talk directly through the router?

The fixes already agreed for it (0.2.5.7 review, the OnePlus test of 1 January) come along. 

**Left for later (Eyad, 2 January, 06:22: yes):** moving the settings into the one folder (logs and recordings move now, with "Open folder"), and the "Check file" button.

**Order of the versions (Eyad, 21:48 to 21:50):** this one, then its list is closed. Then **0.2.6: the new look and nothing else**, whatever is found meanwhile (only lost files, or Velox not working at all, go before it); it touches the screens, not the code that moves files. Then the rest of the governor (point 3), in the new look. Before 0.2.6 a preview, screen by screen, to settle the place of every button with Eyad.

**Still open from Milo's review of 0.2.5.7 (REVIEWER.md, 31 December), not taken yet:** his points 6 (pairing identity beyond a display name, timing of the failure path, the fixed `asked`), 7 (the exits), 8 (the two numbers, and that the mixed card number never feeds history or Auto) and 9 (refusal paths). Within those taken: `Real()` names in the log the card Windows really uses; "everything back as found" includes a queued file or test, and the case without a router.

# First tests of 0.2.5.7 on the PC with the MediaTek card (2 January 2027, 04:33 to 04:45)

| MB/s, PC to phone / back | |
|---|---|
| Wi-Fi Direct, PC hosts, healthy | 52.8 / 74.6 |
| The PC's hotspot, the phone joined | 98.8 / 92.7 |
| Wi-Fi Direct after it | **3.6 / 0.5** |
| after Velox's restart button | **1.8 / 0.5** |
| after switching the card off and on by hand | **80.6 / 62.2** |

1. **The restart button restarted the wrong adapter.** The log: "Wi-Fi 4" off and on, helper ended with 3 after 18.7 s. The card on the router is "Wi-Fi"; it kept its address and started a router test in the middle of the restart. `WifiCard.Real()` takes the first Wi-Fi adapter whose description doesn't say "Virtual" or "Wi-Fi Direct". On this driver every adapter is called like the card itself, with #3, #4 and so on behind it. Milo's first point and the old Claude's fifth, now proven. So the button proves nothing about the cure; by hand it worked again (5 of 5 with this driver).
   - Fix: the adapter that holds the router's connection, by its id from Windows' Wi-Fi list; without a router, the one Windows marks as real hardware. The helper checks that itself and refuses any other. The log names the adapter that is restarted, not the one of the last link. After "off" it checks that the card is really off, else nothing was cured, and says so.
   - **Nothing was switched off** (Eyad looked, 04:48: no "Wi-Fi 4" in Windows' settings). The recording shows why: Windows lists three Wi-Fi adapters the whole time: the real one, the one that hosts (Wi-Fi Direct and the hotspot both use it), and **a third that is never up**, which the settings page leaves out. While a link is open it stands first in the list, so `Real()` took it. (My first guess, a temporary adapter that disappears with the link, was wrong.)
   - So also: only an adapter that is up, or that Windows marks as real hardware, and chosen after the links are closed. The order of the list means nothing.
   - From Milo: "back on the router after 18.8 s" may only be said when the card's address really went away and came back. The helper's code stands in the log in plain words. The recorder writes down every off and on of an adapter, also one done by hand, so the cure is proven by the log and not by what Eyad tells us.
2. **A test could be started while the restart was running** (04:43:39). Files and tests have to wait for it.
3. **The phone waited a minute after the test was over** ("No result in time"): a test that ends without a result has to say so to the other device.
4. **Started from the phone, Wi-Fi Direct with a PC never came up: 0 of 3** (04:35 and 04:50 as a test, 04:51 as a pick in the tab). Started on the PC: 5 of 5, every time in sight after 1.0 to 1.2 s. In the three failures the phone saw nothing for 17 s, not even the TV next door, so it's the phone's search, not the PC.
   - **0.2.5.6 could do it:** on 31 December, 07:43, picked on the phone, the PC was in sight after 2.5 s. There the name and password were tried first, with a search of their own, and the looking came after. 0.2.5.7 turned that round (the name never worked with a PC and cost 12 s). So very probably a fault of 0.2.5.7.
   - Seen in the code: `joinP2pByName` asks Android once to search (`discoverPeers`) and then only reads the list for 17 s. If Android ends or swallows that one search, nobody asks again. Why that happens only when the phone starts it isn't known.
   - Fix: ask again every 4 s while nothing is in sight; after the second time with a new channel to Android's Wi-Fi Direct; log when Android says that its search began and ended, how many devices it sees, its error if there is one, and the channel of the PC's group (Milo). Only after that the name and password. To be tested from the phone at least 5 times, as a test and as a pick.
   - For now: start it on the PC.
5. **Good:** 13.68 GB in 4 files from the phone to the PC over Wi-Fi Direct at 79.1 MB/s, 2 min 52 s. And after the cure the link stayed healthy through two more groups (80.6 / 62.2, then 69.2 / 67.8), without a hotspot in between.
- **What the first recording shows (30 minutes: healthy, hotspot, sick, button, cured by hand, a big file):**

| | sends MB/s | link Windows shows, Mbit/s | size of the packets coming in |
|---|---|---|---|
| Wi-Fi Direct, healthy, both ways | 54 / 75 | 860 to 1200 | 36 KB |
| Hotspot with the phone on it | 104 / 93 | 720 to 1080 | **1.5 KB** |
| Wi-Fi Direct, sick | 4 / 0.5 | **1080 to 1200** | 2.5 KB |
| cured by hand | 79 / 62 | 650 to 860 | 33 KB |

  - **Windows sees nothing wrong while it's sick:** the best link speed of all, no errors, nothing dropped, nothing waiting. So the fault sits below Windows, in the card's driver or firmware, and a helper can't recognise it by these numbers. The speed is the only sign.
  - **A trace:** Wi-Fi Direct and the hotspot run on the same Windows adapter. With Wi-Fi Direct the card puts incoming packets together (36 KB), with the hotspot it doesn't (1.5 KB, an ordinary packet). Something about the card's own work is switched over for the hotspot, perhaps because of the shared internet, and may not be switched back properly. Not proven. To look at with the deep recorder. Cheap to try: the hotspot without shared internet, then Wi-Fi Direct.
  - The cure by hand is proven by the recording: the real adapter is gone from 04:44:40 to 04:44:51, and the next link is healthy.
  - Mistakes in the recorder: it says "hotspot on" while only Wi-Fi Direct is open; the router's name got through once, while the PC was off the router; device names and group names are in it.
- **One folder on the PC** (Eyad, 05:18: "choose one and put everything in it"): `%LocalAppData%\Velox`, where the program already is, for settings, logs, recordings and crash reports too. Roaming is meant for things that follow a user to other PCs, and none of this should. Moving: copied, checked, used from there; the old folder stays one version as a backup, so no trusted device and no key is lost. The Logs menu gets "Open folder".
- **The recording belongs to the logs** (Eyad, 05:16; he couldn't find it). "Recording" stands in the Logs menu with its time and opens the file. Collecting the logs brings it along by itself when it's from the same hour: as a file of its own beside the log, named like the log with "recording" in it (too big to stand inside), and the log says so in its header. The names and addresses come out of it first, as agreed for the next version: logs are passed on. When it ends by itself, Velox says so, with a button to open it; today it says nothing. The deep recorder the same way.
6. On the phone the tags are wrong: a file over Wi-Fi Direct with a PC stands there as [Hotspot] and its speed line as [Router].
7. **Strangers don't belong in a message** (Eyad, 05:50: "why is it detecting the screen?"). "Couldn't set up Wi-Fi Direct (… found: a TV nearby …)" becomes "Your phone couldn't find this PC over Wi-Fi Direct." What else was in sight stays in the log only, as a number and "other devices", without their names.
8. **The "What happened" window on the PC doesn't close** (Eyad, 05:51: clicking elsewhere does nothing). Seen in the code (`OnStepsClick`, MainWindow.xaml.cs): it's a `Popup` that closes only by a click outside. That hangs on the mouse being held by the pop-up, which it can lose at once, as it's opened in the middle of a click, or to the text boxes in it. No X, no Esc, and it lies above every other window. Confirmed by him (05:53): on both PCs; after selecting text in it, a click outside closes it; on the Dell he had to restart Velox. Fix: an X in the corner, Esc, and a click anywhere outside handled by the window itself; it closes too when Velox goes to the background, and a second one never opens beside the first. The same for every pop-up of this kind, on the phone an X as well.
9. **The order in the chat** (Eyad, 05:53): a file that started before a speed test and ended after it stands above it. The chat shows what happened last at the bottom, so: **the place of a file or test is the time of its last change, not of its start.** What's running stays at the very bottom, a file below a test; once done it keeps the place of its end and never moves again. The same order on both devices, by the order of events both know (who ended first), not by their clocks, which are seconds apart.
10. Words: with the PC hosting Wi-Fi Direct, the test says "joins the hotspot" and "phone hosts group". Both wrong.

# Wi-Fi Direct with the PC with the Intel 8260 card (2 January 2027, 04:56 to 05:42, 0.2.5.7)

| MB/s, this PC sends / receives | |
|---|---|
| Wi-Fi Direct, the Red Magic hosts, two tests | 11.3 / 8.2 and 13.6 / 13.2 |
| Wi-Fi Direct, the MediaTek PC hosts | 13.4 / 19.4 |
| Router | 13.0 / 8.1 |
| **The same group of the Red Magic, joined as ordinary Wi-Fi by Velox** | **63.2 / 32.8** |
| **The Red Magic's own hotspot, joined by hand (Eyad)** | **64.1 / 51.5**, with internet on the PC; a big file ran at 62 to 65 |

1. **The card can do it, and so can the phone.** Same phone, same channel, within the hour: about 60 as ordinary Wi-Fi, about 12 as Wi-Fi Direct.
2. **What's different, two suspects, both open:**
   - **Two links at once.** With Wi-Fi Direct the card stays on the router as well; on a hotspot it leaves the router and has one link only. The recording shows that its link to the router is poor: 175 to 650 Mbit/s, going up and down even when nothing happens, against a steady 866 to the phone. Time lost on that link is missing for the other one.
   - **It goes on showing itself while the link is up** (`_pub` in `Wfd.cs`, line 168), in all three tests. To be stopped in any case in the next version.
   - To tell them apart: the fix for the second in the next version; or now with the PC on its cable and its Wi-Fi not connected to the router, then Wi-Fi Direct.
   - Corrected: the 32 to 44 MB/s in the log during the tests is the link to the router, not the Wi-Fi Direct link. It proves nothing about the showing.
3. **Hosting:**
   - With the phone it has never worked: 0 of 4 when a group was up (two on 30 December, two today). The phone sees the TV each time, but not this PC. Only the other Intel PC got in (30 December).
   - "Aborted" three times today, also right after a fresh start of Velox (05:31), so it isn't Velox's own leftover. After this PC's Wi-Fi had been off the router and back (05:32:45 to 05:32:56) the group started at once, twice. **Eyad (05:47): the card was set to 5 GHz only, and he changed it to both bands.** Windows restarts the card for that, and the time fits (to be confirmed by him). So two readings: 5 GHz only doesn't let it host (Wi-Fi Direct devices find each other on 2.4 GHz channels), or the restart freed it. Either way the phone still didn't see it, so the band isn't what keeps it from being found.
   - For Velox: the card's band setting goes into the log, and "5 GHz only" is named when hosting is refused.
   - For Velox: a host that the guest can't see within 10 s isn't tried a second time for this pair in this session; the other one hosts.
4. After Wi-Fi Direct was closed (05:02:24) this PC was off the router for about 35 s. Velox has to see it home there as well, as it does after a hotspot.
5. **A phone's own hotspot, joined by hand, gives this PC both: speed and internet.** The second phone that shares its Wi-Fi that way, after the OnePlus. Velox still calls it "Router" (GOVERNOR.md, section 3).

# More for 0.2.5.8 (2 January 2027, 06:13)

1. **A phone's Wi-Fi Direct group stays open in the background** (Eyad saw the Red Magic's in the Dell's Wi-Fi list, for a while, without having asked for it). The logs up to 05:42 show it opened and closed twice, properly; and once more at 06:05:10 (recording of the MediaTek PC), when it was picked on the phone to host and that PC didn't find it; at 06:05:41 the phone reported its part closed. Eyad saw the network in the list afterwards. **Its own log (06:21) clears the phone:** the group was gone 0.1 s after asking, confirmed by Android, and before every new start (06:02:58, 06:04:39, 06:05:10, 06:18:01) it found nothing open. So at those times nothing stood open. Left over: a try with the Intel PC at 05:49 (its lines aren't in this log), or an old entry in Windows' list, which was photographed on that PC. Not proven that it stood open. The hole in the code is real all the same. What the code allows (`watchIdle`, Routes.kt, which should close an unused group after a minute):
   - it stops watching for good when Android doesn't answer **one** question about the group (`groupInfo(m, c) ?: break`);
   - any open link with **any** device counts as "in use", also one that has nothing to do with this group; and so does an old "the other one is on Wi-Fi Direct".
   - Fix: a missing answer is asked again; "in use" only for guests of this very group; the watch runs as long as a group of Velox's is there, asked from Android and not remembered; a group found at the start of Velox that's its own is closed. The log says who asked for a group and when it ended, every time.
2. **From the old Claude (after 06:04):**
   - The phone that finds nothing: with the Wi-Fi locks let go well before the search, 6 of 6 searches found something; with the locks held until the search, 1 of 4. All failures were started on the phone too, so the two causes aren't told apart yet. Fix on top of asking again every 4 s: no locks for a test or a setup before the link is up; 1 to 2 s between letting go and searching. Every search logs the lock, the screen and whether Velox is in front.
   - The MediaTek PC lost **both** its extra Wi-Fi adapters between 05:05 and 06:04: the one that hosts and the one that's never up. Only the real one is in the recording of 06:04. Since then it can't do any Wi-Fi Direct: its own group ends after 0.0 s, "showing itself" ends at once, and it sees nothing in sight, not even the TV. The router still works (17.9 / 22.3). Why they're gone isn't known. Eyad changed nothing himself, but a display driver of AMD's was updated that night (06:16). A trace that could fit: at 05:13:18 the Bluetooth of the same combined card was gone for 9 s ("RadioNotAvailable"). Not proven. **The cure (Eyad, 06:19):** the first try failed at once again; he switched the real card off and on by hand, and Wi-Fi Direct started from Velox straight away, without restarting the PC. The log: refused at 06:18:01, started at 06:18:37, then 77.8 / 73.8, and the hosting adapter is back. So the restart button, once it takes the right card, cures both: the crawling after the hotspot and the missing adapters. When hosting or joining ends at once, or the adapter is missing, Velox offers it: "This PC's Wi-Fi Direct is stuck. Restart the Wi-Fi card?" Never by itself. **For it:** the ordinary log, always and without rights, writes one line whenever a Wi-Fi adapter appears, disappears or is switched off. The deep recorder adds Windows' own record of devices removed and drivers installed. Before hosting or joining, the log names the Wi-Fi adapters there are, the switched-off ones too. If the one for Wi-Fi Direct is missing, Velox says that instead of "Windows ended it at once". After the restart button it checks that it came back and that a group really starts.
   - Separate commits. The Governor behind one switch that brings today's rules back.
   - To be on the list: telling the host before letting go on Stop; waiting until the phone is really home before Wi-Fi Direct starts; no router name in a recording, with a test that fails if one gets through.
3. **From Milo (05:46), on the Intel card:** he bets on the two links at once; the packet sizes of the other PC are a weak trace. First the showing is stopped and tested again; if it stays slow, one test by hand with that PC off the router.

4. **The last look before the build (Milo and ChatGPT, 06:24 to 06:26):**
   - **When is it done?** Recording: a test fails if a network name, a device name or an address gets through. Restart button: the real card's address went away and came back, the hosting adapter is there, and a group really starts; the helper's exit code alone is no success.
   - **The switch for the Governor** is moved by hand, in the settings, and counts from the next start of Velox, never in the middle of a link. If it's off on one of the two phones, both follow today's rules.
   - **After the PC's hotspot:** Windows promises no time by which everything is gone. So no fixed wait: asked until it says "off" and no guests, with a limit; if it never does, that's said, and nothing new is started on top. The adapters are logged before and after. A hotspot the user opened himself is never stopped.
   - Wi-Fi Direct's own network for ordinary Wi-Fi devices can't share the internet, so it doesn't replace the hotspot.
   - Phone starts Wi-Fi Direct: the comparison with 0.2.5.6 is done (the order was turned round, the search is asked for only once).
   - Leaving a sick link that Auto opened: Eyad said yes on 2 January at 00:24 (`GOVERNOR.md`, section 3).

5. **The old Claude's last note (06:29), all taken; where it differs from the points above, this counts:**
   - **A missing hosting adapter is no fault by itself.** After the cure by hand Windows listed it again only once hosting had begun. So: logged before hosting or joining, but nothing is refused or warned because of it. Tried first; only when Windows ends it at once, Velox says so and offers the restart.
   - **"Cured" needs a measurement.** While it crawled, groups opened normally in 0.2 s, so a group that starts proves nothing about the crawling. After the restart the button says "Restarted, and Wi-Fi Direct opens"; "cured" only after a short look at the speed of the next link. The sign that the restart happened is the real card's address that goes and comes back; the hosting adapter is looked for while the test group is open.
   - **Names in the recording:** the router's name is asked at that moment, and off the router there is none, so it got through. Every network name seen since the recording began, the saved home network and the hotspot's real name are remembered and hidden, device names too. The test has a moment off the router.
   - The saved `card_id` very probably holds the wrong adapter on the MediaTek PC: dropped once, and checked like a fresh one from then on.
   - "The card is back" asks for the real card by its id, not for any Wi-Fi adapter (`HasWifi`).
   - First test of 0.2.5.8: Wi-Fi Direct started from the phone, as a pick and as a test. With the locks let go well before, 7 of 7 searches found something, all started from a PC.

# The Auto Governor

**All rules stand in `docs/GOVERNOR.md`, one page, and only there** (1 January, 23:05). How they came about is in the history of this file. Here only what isn't a rule of the Governor.

- The helper finds the physical Wi-Fi card by itself, and a card can't stay off, before anything offers the restart by itself.
- On the PC's list, nothing to decide now: Auto can still put a phone on the PC's hotspot by itself, which takes it off its router and makes the SuperX's Wi-Fi Direct sick.
- Nothing gets its real name or "received" before it's on the storage. Many small files: one sync per group, the folder included.

## The small parts of the draft (Eyad, 1 January, 21:38 to 21:40)

- **Battery under 10 % and not charging: a warning that can't be missed, not a question** (Eyad, 21:40): a yellow triangle with an exclamation mark, on both phones, naming the phone, as long as it's true. No forecast of whether it lasts: under 10 % the number can't be trusted, and makers switch off at different points (2 to 5 %). The file goes on and no route is forbidden; the other phone hosts when it can. Replaces the draft's approval under 10 % and "stay on the router".
- Everything else equal, the fuller phone hosts.
- **A real gap, found while checking his worry (read in the code, not tested):** a received file goes to a `.part` file, every piece is checked (CRC), and it gets its real name only when all pieces are there. But nothing forces the data out of the phone's memory onto the storage first: `finishFile` (Transfer.kt) renames without a sync, and finished pieces are noted down as done the same way; the PC too (only the speed test syncs). When the power goes off suddenly, the last seconds can be missing in a file that looks whole, or in pieces that are never sent again.
  - Fix: sync before the rename, and before pieces are noted as done. "Received" is said, and "delete the original" allowed, only after that. Many small files: one sync per group, not per file. Measure what it costs.
  - Test: switch the phone off hard (hold the power key) in the middle of a file and right after "received", then compare the files.
- **Checking the file on the storage, like a torrent does** (Eyad, 21:43). Today every piece is checked with CRC32 while it arrives, in memory; nobody reads it back from the storage. To add, after the sync fix:
  - **After a break** (switched off, app killed, link lost in the middle): the pieces already there are read back and compared with their CRC32 before the file goes on; a bad one is sent again. For that the CRC of every finished piece is kept with the piece list.
  - **A whole file:** a "Check file" button, for big and important ones (Claude's: not always by itself, it reads everything a second time; to be measured). The read has to come from the storage, not from memory, or it proves nothing.
- **Charging and heat** (Eyad, 21:43): a phone charging from nearly empty gets hot and gave slower numbers. Battery level, charging, battery temperature and Android's heat level go into every test and file in the log. A result measured while hot is marked, counts less as history, and never lowers the opinion of a host or route. The test says: "The phone is hot or charging from low: better again above 30 %."
- Before the build, tested: a phone that dies in the middle leaves no half file that looks whole, and the file goes on from there afterwards.
- Claude's comments, not objected to, not confirmed one by one: free space is checked before the start; storage speed is learned from real files, no test at setup; slow storage is never blamed on the route; one question at a time, gone when it no longer matters; **what Velox can decide safely it doesn't ask**, only when the user could lose something (internet, his own link, a file); "don't know why" is an honest answer, advice only with a reason (weak signal); searches are saved for going home.

# The night of 1 January 2027: the OnePlus test

The rules of that night are in `docs/GOVERNOR.md`.

**Test of 1 January (Red Magic and OnePlus 15, 01:00 to 01:14):**
- On the OnePlus's own hotspot, joined by hand: 52.5 / 57.3. A file of 540 MB: 55 in 9.8 s. Beside it Velox set up Wi-Fi Direct ("expected 91.4, guess") and went on for 13 s after the file was done; the OnePlus couldn't host, its own hotspot was on.
- The OnePlus's hotspot made as a group: refused again, three times, "the password didn't fit". The P30 Pro and a PC got into that kind with Velox's password before, and the Red Magic with Wi-Fi Direct's own connect. To be confirmed once more with the P30 Pro.
- 01:12:00: the OnePlus opened its hotspot, Velox closed it 0.5 s later (cleaning up after the leg before), and then asked for a tap on it.
- Android's own hotspot on the OnePlus came up on 2.4 GHz: 9 to 16. On 30 December it did 98.

**For the next version (agreed by Eyad, 01:21):**
1. A fast link is left alone; no guess from other devices moves a file.
2. The sum comes first (`docs/GOVERNOR.md`): the branch in `Mover.auto` that sets Wi-Fi Direct up from 200 MB on without it goes.
3. Nobody is asked to join a hotspot that isn't open any more. A late clean-up never closes a newer hotspot.
4. **A lock this phone was refused at (his rule): by hand first.** The hotspot stays open, the password stands there with a copy button, and the user tries it himself. If that fails too, this kind is left out for this pair, and Android's own hotspot is used, until he knows what's wrong with the OnePlus.
5. Android's own hotspot is asked for on 5 GHz, not only in the self-check.
6. No "no working route" when one was measured.
7. The log says whether the password sent is the one the hotspot really has: yes or no, never the password.

# Auto looks at which way the file goes, for the host too (Eyad, 31 December, 21:55)

His example: Red Magic hosts, 80 to the P30 Pro and 50 back; P30 Pro hosts, 30 and 100. Auto must take the Red Magic as host for a file to the P30 Pro, and the P30 Pro for one the other way, not the host with the highest number. By hand nothing changes. Auto still starts on the router. If a file then goes the other way on a link that's much slower for it: a hint, "slow this way, try the other host".

**What the code does already (read, not tested):** between two phones, `Hosts.order` with `toward` picks the Wi-Fi Direct host by the file's direction, when both can host on the router's channel and nobody has to tap.

**What's missing:**
1. **An open link is kept whoever hosts it** (`setUp` returns at once when the route is active). The file back runs with the wrong host. This is his case.
2. Auto's own memory (`Auto.know`) has one number per route and direction, not per host. It gets the winning host's numbers, so the better way back of the other host (100) stands there as 50, and Auto may stay on the router for it. A real file overwrites it whoever hosted.
3. The hotspot between two phones chooses its host by both ways together.
4. Two PCs: one best host for both ways (`BestKey`).
5. No hint about the host.
6. Age: a host's numbers count up to 30 days, a route's 7. He wants "a really recent one".

**Proposal:** speeds kept per route, host and direction. The best host for the file's way counts whenever a link has to be opened anyway. An open link is left alone; if it's much slower that way, a hint with a button. **Eyad's worry (21:59):** a working link given up for a host that then refuses costs time and steadiness. Claude agrees and takes the change between files back: **a working link is never closed by Auto for a better host.** The right host is chosen only when a link is opened anyway; on an open one there's only the hint with a button. If the tapped change fails: back to the host that worked, the file goes on over the router meanwhile, and that host isn't hinted again for this pair for a while. **Agreed by Eyad (22:03): final.** Now part of `docs/GOVERNOR.md`.

# The Wi-Fi recorder (Eyad's idea, 31 December, 07:24; agreed 07:29), for 0.2.5.7

**What for:** to see what the PC's hotspot leaves behind, and why switching the adapter off and on clears it.

**How (agreed by Eyad):** in the same exe, nothing extra to install. Velox itself stays without administrator rights, so dropping files from Explorer goes on working. "Start deep recording" asks Windows once ("Yes") and starts the same exe a second time, hidden, with administrator rights and only this job. It ends with Stop, with Velox, or by itself after a time limit.

**Without administrator rights, once a second:**
- per adapter, the virtual ones too: bytes and packets in and out, dropped, errors, state, **link speed each way**, addresses
- router Wi-Fi: signal, channel, kind, rates
- hotspot and internet sharing: state, clients, the Windows services behind them
- card, driver version and date, power plan
- Windows' own Wi-Fi messages, from its event log
- Velox's own marks: hotspot opened and closed, link up, test, file, adapter off and on

**With them:** Windows' deep Wi-Fi trace, limited in size, and the restart of the card by one command, so its healing is recorded.

**What it gives:** snapshots by name (healthy, after the hotspot, sick, cured) and a list of **only what differs** between two of them.

**Limits, said openly:** it doesn't see inside the maker's driver. It stays on the PC until Eyad sends it, never contains file contents or visited sites, and never goes to GitHub.

**The helper takes only fixed commands** (start, stop, restart this one card, chosen by its fixed identity), nothing by name or text from outside, and only from the Velox that started it. If the card isn't back after a restart, it's switched on again whatever happens. The helper does that by itself, also when Velox has crashed meanwhile. If the helper dies too, the next start of Velox sees the switched-off card, says so, and offers to switch it on.

**First job for it:** the SuperX: healthy, hotspot, sick, restart by command, healthy? Then the same with the card's driver before the update: **Eyad updated most of the SuperX's drivers before the tests** (Wi-Fi 26.40.3.70 to 26.40.3.72). On the old one nobody has tried a hotspot followed by Wi-Fi Direct.

**From Milo's review (31 December, 07:31):**
- One clock for everything, and marks that say who did it: hotspot, group, host, test with its result, every change of an adapter.
- Also record: routes, neighbours and addresses, the firewall profile, repeats and delay of the test's own connections, power settings of the card, the bands Windows allows for the hotspot.
- Adapters by their fixed identity, never by a name like "Wi-Fi 3". The phone's Wi-Fi state at the same marks.
- More than one healthy and one sick round, or the comparison is mostly noise. Network names and addresses left out by default.
- The helper only does what really needs the rights. Visible in Velox while it runs, a log line for all it does, "No" in Windows' question counts as no. It ends with Velox, and never works with another version of Velox.
- It writes down that the card is off before switching it off, so the next start can put it back.

**Order for 0.2.5.7 (proposal):**
1. Stop works in "Current link"; a hanging hotspot gives up.
2. Every host has its entry, at the top and in the tests; the link stays open; Auto and the hotspot stay out of it.
3. The recorder with its helper.
4. **"Restart the Wi-Fi card" as a button in the recorder, by hand** (Eyad's question, 07:30: the helper has the rights, so it can do it). First exactly what he did, off and then on, because that has worked three times out of three; the single restart command is the second choice there, to compare. Not while a file, a test or a hotspot runs.
5. The offer that comes by itself on a sick link: only after the button has shown that it cures and costs nothing (the Dell's 5 GHz).

# Two drivers, two hosts, and who joins the hotspot (Eyad's logs, 31 December, 07:42 to 08:52; Red Magic and SuperX)

Router and links on channel 36, test "Current link", MB/s to the phone / to the PC. "Off and on" is read from the log (the PC drops off Wi-Fi for about 10 s), not written there.

| Time | Driver | What | Result |
|---|---|---|---|
| 07:48 | 26.40.3.70 | PC's hotspot on for 16 s, nobody joined | |
| 07:50 | .70 | Wi-Fi Direct, PC hosts | 102 / 97 |
| 07:51 | .70 | PC's hotspot, phone on it | 130 / 121 |
| 07:52 | .70 | Wi-Fi Direct, PC hosts | **4.5 / 0.6** |
| 07:54 | .70 | the same after off and on; files 105 to 117 | 114 / 105 |
| 08:00 | .70 | Wi-Fi Direct, PC hosts | 113 / 85 |
| 08:01 | .70 | hotspot on for 36 s, **phone stayed off it** | |
| 08:03 | .70 | Wi-Fi Direct, PC hosts | **98 / 95** |
| 08:04 | .70 | hotspot on for about 30 s, **phone joined for 24 s**, no test or file | |
| 08:06 | .70 | Wi-Fi Direct, PC hosts | **3.7 / 0.6** |
| 08:09 | .70 | off and on: the router is back, **Windows ends every Wi-Fi Direct at once** ("Aborted"), a new start of Velox doesn't help | none |
| 08:17 | .72 | Wi-Fi Direct, PC hosts | 72 / 78, 82 / 66 |
| 08:19 | .72 | PC's hotspot on for about 45 s, **another phone joined**, the Red Magic stayed on the router | |
| 08:20 | .72 | Wi-Fi Direct, PC hosts | **2.7 / 0.5** |
| 08:21 | .72 | after off and on | 89 / 85 |
| 08:28 to 08:31 | .72 | Wi-Fi Direct, PC hosts, the PC's own hotspot on in between, nobody seen joining | 54 / 95, 60 / 105, 66 / 110 |
| 08:29 | .72 | Wi-Fi Direct, phone hosts, twice | refused (0x80070288) |
| 08:33 to 08:38 | .70 | Wi-Fi Direct, **phone hosts** | 42 to 83 / 45 to 51 |
| 08:39 | .70 | PC's hotspot, phone on it | 25 / 39 |
| 08:39 | .70 | Wi-Fi Direct, phone hosts | **1.6 / 0.5** |
| 08:40 | .70 | off and on: Wi-Fi Direct "Aborted" again | none |
| 08:43 to 08:52 | .70 | Wi-Fi Direct, phone hosts, after a new start | 70 to 104 / 37 to 54 |

**What it shows**
- **Joining is the trigger, opening isn't.** 08:01 to 08:06 is the clean pair. This corrects the earlier "opening it is enough": in that test the phone had joined.
- **Both drivers get sick,** and whoever hosts afterwards.
- **The cure isn't safe on .70:** Wi-Fi Direct came back once in three times. On .72 four times out of four. In both failures Windows hadn't answered when the old group was to be closed. So the button: close Wi-Fi Direct first, wait for Windows, then off and on, then **check that a group really starts**, and say so if it doesn't.
- **The host explains what looked like the driver.** With the PC hosting: 19 to 27 s to open, about 12 s of it lost on name and password, and 85 to 105 to the PC. With the phone hosting: 1 to 4 s, and 37 to 54 to the PC. Velox changed the host by itself after a failed try and kept it. Eyad couldn't tell from the screen.
- **No verdict on which driver is faster.** The same driver gave 130 and 25 on the hotspot; .72 gave 121 in the morning and 54 after it was put back. Unexplained.
- **Any guest does it** (Eyad, 08:58): at 08:19 a different phone, an older one, joined the hotspot, and the Red Magic stayed off it. The Red Magic's Wi-Fi Direct was sick afterwards all the same (2.7 / 0.5). So it's the PC's card or Windows as a whole, not something left over about one phone. Restarting the card is still the only cure known.

**For 0.2.5.7, on top of the order in "The Wi-Fi recorder"**
- The host stands in the tab and in every result; Velox never changes a host that was picked by hand.
- With the PC hosting: straight to the push button, name and password only if that fails.
- The log notes every guest that joins or leaves the PC's hotspot, and each test names the driver version, the host and the phone's battery.
- The restart of the card as above.
- Closing the PC's own hotspot can hang too (08:27: 15 s before the group started). Same limit as for its start.

# Is the speed test faster than files? (Eyad's question, 31 December, 05:48; all logs of 30 and 31 December)

Compared only where link, host and direction are the same. MB/s; for files the seconds on that link, without the first 3 and the last 2.

| Pair, direction, link | Test | Files on that link | On the card |
|---|---|---|---|
| Red Magic to OPPO, Wi-Fi Direct | 105 (OPPO hosts) | 104, 91 to 99, 97, 100 | 101, 86, 87, 102 |
| Red Magic to OnePlus, Wi-Fi Direct | 93 (OnePlus hosts) | 93 to 96 | 90 |
| Red Magic to Tab S9, hotspot | 58 | 70 to 72 | 71 |
| Red Magic to Dell, phone's hotspot | 58 | 62 | **30** |
| Red Magic to SuperX, Wi-Fi Direct, PC hosts | 70 | 71 | 71 |
| SuperX to Red Magic, Wi-Fi Direct, PC hosts | 74 | 70 | 70 |
| SuperX to Red Magic, PC's hotspot, 05:18 | 108 | 100 | 100 |
| SuperX to Red Magic, PC's hotspot, 04:43, after a dead link | 108 | **44** | **31** |

- **A healthy link carries a file about as fast as the test says.** One clear exception, 04:43, not explained. For the first two rows the host during the files is taken from the numbers, not read from a line.
- **What makes the card lower:** its number is the whole file over the whole time, the slow start on the router included. Dell: 55 s at 12, then 62. Another one, 04:15: 73 s at about 20, then 85, and the card said 27.9.
- **The direction:** Red Magic to SuperX over the hotspot did 56; the 108 beside it was the other way.
- **Ten seconds are short.** 05:37: 109 falling to 57 within the test itself; 111 falling to 60.
- **The path (code):** the same address of the link, 8 connections, 2 MB pieces, the same way of writing. Different: made-up data that isn't saved (storage waited 0 to 6 % in files, so not the reason), new connections for every test and every try of a file, and the PC opens them all in a test, the sender in a file.
- **For the card (proposal):** the speed on each route beside the total, "62 on the hotspot, 30 with the start on the router".

# What 0.2.5.8 left open (2 January 2027)

Built from its list, except for these:
- **Telling the host before letting go on Stop**, between two phones: not done. With a PC it was already that way.
- **The hosting PC goes on showing itself** while the link is up. Only the PC that joins stops. Changing it on the host could end the group, and that wants a test on real hardware first.
- **Pieces are read back after Velox was started anew,** not after every short loss of the link: then they are still in the device's memory, and reading them there proves nothing.
- **A tap for Wi-Fi Direct between two phones is a question on the card,** never opened by Auto itself.
- "Everything back as found" after the restart of the card covers the router and a hotspot of the user's own; a queued file or test simply waits.

Milo asks Eyad to confirm to him that files may leave a sick link Auto opened by themselves (Eyad's yes to Claude: 2 January, 00:24).

# First log of 0.2.5.8, two phones (2 January 2027, 11:59)

For the next version. Not built; it waits for Eyad's "build".

**Agreed with Eyad (12:04): a test that's done holds nothing any more.**
- It's done the moment the last part is measured, whether both phones are back on the router or not. The way home is a thing of its own and stalls nothing after it.
- Seen: the test ended at 11:56:35. The guest was off the router and never heard of it, and kept itself reserved until 11:58:06 ("no sign for 30 s"). The file waited 18 s on a Wi-Fi Direct link that was ready.
- So the end is told over Bluetooth too. And when the same device asks for something new (a file, a group), its old test is over by that alone.
- **The pop-up comes on the phone that didn't get back,** Android's Wi-Fi window as now, and nothing waits for the answer.

**Proposed by Claude, told to Eyad at 12:02:**
1. The old rule of v0.2.4 (PhoneRoutes.watch: a link made without the router closes once both are back) goes when both follow the Governor: the link stays, with the shared five minutes. Seen: closed at 11:58:46, needed again 9 s later.
2. A phone without a router that's asked over Bluetooth to host gets the asker's channel. Seen: channel 40 beside a router on 36, 29 MB/s instead of about 79.
3. A file on a link beside the router's channel doesn't count in the host's record. Seen: the host measured at 79 fell to about 54 by it, and the slower phone was chosen "about the same".

**Open:** five "internal error" in a row for a group on the router's channel while a file ran (11:59:03 to 11:59:11), then channel 149. The guest's own old group had been closed only 0.2 s before. Cause unknown.

**Two phones: you pick who hosts (Eyad, 2 January, 12:08).** As with a PC since 0.2.5.7, in the route menu and in the speed test.
- The menu: Auto, Router, "Wi-Fi Direct · A hosts", "Wi-Fi Direct · B hosts", "Hotspot · A hosts", "Hotspot · B hosts". The test: the same without Auto, and "All routes" and "Current link" as now. The real names of the devices, the same words on both phones.
- The rules of the PC hold: only the picked host is tried; if it doesn't work, Velox says so and goes home, and never takes the other one instead by itself. Another host picked while a link is open: that link closes first, then the new one is set up. Never two at once.
- A test of one host alone counts as the pick, with its host, on both phones.
- Auto goes on choosing the host by `GOVERNOR.md`, section 2. Nothing changes there.
- The result still goes into the host's record. A picked host that needs a tap asks for it: it was picked by hand.
- The pick and the test say the host in the message too; an older Velox on the other phone gets today's entries without hosts.

**"Current link" must not get lost in the longer lists (Eyad, 2 January, 12:09: "one of Velox's strongest points").**
- As built: it's a test only, second in the row after "All routes". With a PC it says which link is meant; between two phones only the bare words. The route menu doesn't have it.
- In the test: it says the link and the host, between phones too: "Current link (Wi-Fi Direct · A hosts)". It stays second.
- Proposed by Claude, for the route menu: while a link is open, it stands at the top of the list with the same words. Picking it keeps exactly that link, the same as picking it by hand, and nothing is closed or set up. Without an open link it isn't there.
- **A link the user made outside Velox (Eyad, 12:11):** two phones joined through one phone's own hotspot, set up in Android; "send something with my current link". Read in the 0.2.5.8 code, not tried on real phones: on Auto, files go over it, the new rules build nothing beside it, and Velox doesn't close it. But it's called "Router" (on the phone with the hotspot, in places, "Router (this phone's hotspot)"), and picking another route by hand still builds that route.
  - Next version: it's called what it is, "Current link (A's own hotspot)", at the top, in the menu and in the test. Picked, files stay on it: no other link is built or offered. The same for Wi-Fi Direct made in Android's settings ("Current link (your own Wi-Fi Direct)").
  - To check then: the old rules (switch off) and a PC on a phone's own hotspot leave it alone too.
- **First try of a hotspot made in Android (log 12:14, 0.2.5.8, two phones):** found and used, "Current link" measured it: 15.3 / 16.3 MB/s, from the other phone 15.9 / 13.3. The hotspot was on **2.4 GHz, channel 6**, link up to 24 MB/s, signal -16 dBm, so about two thirds of the link: normal for that band. Velox's own links between the same two phones at 11:54 were on 5 GHz: 50 to 79.
  - Velox misled here: started on the phone with the hotspot, the test says "This phone: 5 GHz, channel 36". That's its router link, not the hotspot it measures. And it says "Router". Next version: the line names the link that's measured: "A's own hotspot · 2.4 GHz, channel 6 · link up to 24 MB/s", asked from the phone that joined.
  - Proposed by Claude: a hint under a result on 2.4 GHz: "This hotspot is on 2.4 GHz. Set it to 5 GHz in Android's settings for more speed." No hint about a speed Velox hasn't measured.
  - Bug: the quiet check of Wi-Fi Direct (new channel) ran at 12:13:24-26 into a speed test that started at 12:13:25. It must wait for the test, and a test that starts must stop it. Here it touched only the seconds that don't count.
  - Not tried yet: a file over such a hotspot, and the hotspot on 5 GHz.
  - **Correction, 12:16 (Eyad's screenshots):** the hotspot was already set to "5.0 GHz Band preferred", with Wi-Fi 6 on. Still the joined phone was on 2437 MHz, as its own Android reported. "Preferred" is a wish, not a promise. Why it came up on 2.4 GHz isn't known; the guess is that the phone was on its router on 5 GHz at the same time. To try: the same hotspot with that phone's Wi-Fi off.
  - So the hint must not say "set it to 5 GHz". It says only what's true: "This hotspot is running on 2.4 GHz now, whatever its setting says." What helps is added once the test shows it.

# Log 12:24, 0.2.5.8: two kinds of hotspot, and a phone that refuses its router's channel

- **Android's own hotspot and Velox's are two different things** (Eyad: "my P30 can make a 5 GHz network while on the router, my Red Magic can't"). What the P30 opens beside its router is Velox's hotspot, made as a Wi-Fi Direct group. With Android's kind of hotspot the P30 loses its Wi-Fi (the check at 11:53). The Red Magic can do Velox's kind too: 11:54 and 11:55, channel 36, beside its router. Its Android hotspot came up on 2.4 GHz.
- **Bug, and Claude told Eyad the opposite at 12:11:** at 12:15:09 a file went over the hotspot made in Android, and the new rules built Wi-Fi Direct beside it. So "one phone is on the other's own hotspot" wasn't noticed. Likely: Android 16 lists the phone's own hotspot among its Wi-Fi networks, and `ownApIp()` leaves out everything in that list. To prove on a phone before it's changed. The same function names the link.
- **The refused channel ("internal error"):** three times today (11:59, 12:15, 12:22), each then on another channel: 149, 2.4 GHz, 149. Looked up in the logs since 30 December: it comes and goes in streaks on this phone, with the same router and channel. 31 December from 08:09 to 08:51: 15 of 15 right. 05:02 to 05:38: 10 refusals in 10. Cause unknown; so far it isn't our retries. Cost today: the same test gave 57.6 / 49.8 on channel 36 and 22.8 / 28.6 on 149.
  - Next version: the log says with each refusal what else was open (own hotspot and its channel, mobile data band if Android tells), so the next log can name the cause.
  - Auto: when this phone refuses the channel once and the other phone can host there, the other phone hosts, instead of five tries and a slow channel.
- **The result of a test was the slower host:** P30 hosts 74.0 / 60.8, Red Magic hosts 22.8 / 28.6, and the log said "Auto lets RM11 host: that one is the result". "Comes up on 5 GHz" isn't worth more than a test just done.
- **The link left open after "Hotspot only"** is Eyad's rule of 31 December, but the phones don't say so: one network, hosted by the P30, its name starting with DIRECT. Nothing on the screen ties that name to the test. "Current link (Hotspot · A hosts)" at the top does.
- Not known: why the P30 didn't see the Red Magic's own hotspot with the router off (12:18 to 12:21). Velox logs nothing about networks it isn't asked to find. To try: "Wi-Fi 6" off in the Red Magic's hotspot settings.

# After a manual test: keep the link or close it (Eyad, 2 January, 12:29)

**His words:** "After a manual test, I should get a prompt whether to keep the link open or close it immediately." This changes the rule of 31 December, where the link stayed without a word.

- When: a test of one route started by hand has ended and its link (Wi-Fi Direct or a hotspot) is open. Not after Router, "All routes" (nothing stays open) or "Current link" (the test didn't make that link).
- The window: "Wi-Fi Direct is still open · A hosts. Keep it for your files?" with **Keep it** and **Close it**. The results stay readable behind it.
- Keep it: the top shows "Current link (Wi-Fi Direct · A hosts)", and the link counts as picked by hand. Close it: closed at once, both go back to the router, the top goes back to Auto.
- Agreed by Eyad (12:31): it shows on both devices and the first answer counts for both, as with the other questions. It holds nothing up: a file sent meanwhile goes over the open link and counts as "Keep it". No answer: the link stays, and the rule of 5 quiet minutes closes it. Phones and PC alike.

# The speed test shows the same choice on both devices (Eyad, 2 January, 12:30)

**His words:** "the manual test should follow me... If I picked hotspot on one device, it's still showing all routes in the speed test on the other."

- **Why, read in the code of 0.2.5.8:** the route at the top is shared between the two devices. The row in the speed test isn't: each device keeps its own, it starts on "All routes" every time the panel opens, and it is never told to the other one, nor set by the route at the top. Phones and PC alike.
- **Next version (agreed by Eyad, 12:31):** one choice per pair of devices.
  - A tap in the row on one device moves the row on the other one at once.
  - A route picked at the top, on either device, moves the row in the test to that route, host included. Auto at the top: "All routes".
  - A test that runs is shown in the row on both, and the row stays there when it's done.
  - A tap in the row only chooses. The route at the top changes when the test starts, as now.
  - "A hosts" means the same device on both screens. The last tap counts. Not reachable: each device keeps its own, and they agree again when they meet.
