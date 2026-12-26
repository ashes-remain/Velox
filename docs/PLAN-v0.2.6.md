# Plan for v0.2.6: the new look (notes only, nothing is built)

**User, 26 Dec 05:59:** 0.2.5 only fixes bugs, 0.2.6 is "the whole modifying the UI". Built after 0.2.5 is out and tested.

**THE LOOK IS CLOSED (user, 25 Dec 17:15): "we're not going to modify anything when it comes to the looks anymore".** The sections from 0.2.5 at the end of this file are decided and are built exactly as written and drawn (`tools/look` on `test/look`). The file list (section 3) was drawn and picked after that, on his wish.

**My proposal, waiting for his word:** 0.2.6 = the look, the file list (3), the folder inside Velox (2), dragging out of Velox (4). New abilities that aren't looks, sending apps (1) and sending to several devices (2 of 0.2.5), go to 0.2.7.

## 1. Send apps (user, 26 Dec 04:29: "send apps, other apps, through the file manager")
Android's own file window (what "Files" opens today) can't show installed apps. So a third button next to "Files" and "Folder" in the chat: **"Apps"**.
- **The list:** the apps on this phone with icon, name and size, a search line on top, several can be ticked, "Send 3 apps · 412 MB". Only apps with an icon on the launcher, newest first; system apps left out. Needs a `<queries>` entry in the manifest (launcher apps), no new permission and no question to the user.
- **The file keeps a real name:** "VLC 3.6.5.apk", not "base.apk", with the app's icon on the card.
- **Apps in several pieces (MUST be in from the start):** most apps from Google Play aren't one file but 3-10 (`splitSourceDirs`). Sending only the first gives an app that doesn't install or crashes. They go as one file, "Name 1.2.apks" (all pieces in one container, not compressed again), and Velox on the other phone installs them together (`PackageInstaller` session). A single-file app stays a plain .apk, which any phone opens.
- **On the other phone:** the card shows the icon, the name and "Install". One tap by the user per app, Android asks for it itself; the permission to install is asked once, as today. Installed already: "Open". A newer one is there already, or the signature is another one: said in plain words before the installer opens.
- **On a PC:** saved like any file, and sent back to a phone later it installs the same way (.apks too).
- **Never installed by itself,** and only from a device that was accepted.
- **Known limits, said in the app only when they happen:** the app travels without its data and logins; big games may load their extra files again; some apps refuse to run when they didn't come from the store; pieces made for one kind of phone may not fit a very different one ("made for another kind of phone").
- **Not in this step:** app data, system apps, programs from the PC.
- **Proof before the release:** two virtual phones (Android 10 and 16), one single-file app and one in pieces, sent, installed and opened.

Moved here by the user (26 Dec 04:39): "postpone the apps to the version that's after the next one. It's not really in a hurry."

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
- **Dragging files into another order (user, 05:46: "that would be awesome, check the ability"):** checked with the real code in the scrolling chat, with a simulated finger: works by the handle (two lines, in place of the empty circle of a waiting file) and by a long press anywhere on the line, slow and fast.
  - Only files that wait can be moved, among themselves. The running one stays where it is; done, paused and skipped ones too.
  - Sending: the new order only changes the queue of pieces not yet taken (`chunks`, phone and PC): a queue that can be put in another order while it's being emptied. Nothing already running stops. Both devices can do it and show the same order; if both do at the same moment, the last one counts.
  - PC: the same with the mouse. At the edge of the screen the chat scrolls along while a file is held.
  - **Trap found in the preview:** the yellow frame of the lifted line must always be there and only be drawn when it's held. Added at the moment of lifting, Compose rebuilds the line and the finger is lost (the file lifts and doesn't move). The drag test in `Shots.kt.txt` (`dragMore`) goes into the run-through before the release.

## 4. Dragging a file out of Velox into any folder, on Windows (user, 26 Dec 05:59: "like the one we have on the Internet Download Manager")
This is what he meant with "drag" at 05:46; the reordering (section 3) stays too: "the feature that I really needed, but I never asked for".
- **Take a finished file in the chat with the mouse and drop it** on the desktop, in any Explorer window, in another program (a mail, a video player, WhatsApp on the PC). A small picture with the name follows the mouse.
- **One file:** from its line in the file list, or from the card if it's the only one. **All of them:** from the head of the card ("6 files"). A received folder goes as a folder.
- **Doable (read in the code):** Velox already takes files that are dropped in (`OnDrop`, `DataFormats.FileDrop`). Out is the same thing the other way round (`DragDrop.DoDragDrop` with the files' paths), a normal ability of Windows.
- **Only at 100 %.** A file that waits is dragged to change the order, a finished one is dragged out: the two never meet, because only waiting files have the handle. The mouse has to move a little first, so a click stays a click.
- **Move or copy: open, his word.** My advice: like Windows itself (same drive: moved, at once and without needing the space twice; another drive: copied; Ctrl always copies). Then Velox has to know where it went, or "Open" on the card says "moved": Windows doesn't tell where something was dropped. Safer and simpler: always a copy, the file in Download\Velox stays and Open keeps working, but big files take the space twice.
- Trap: Windows doesn't allow dragging from a program running as administrator into Explorer. Velox doesn't, so fine; the other way round it must be said when someone starts it that way.
- **Android:** the same exists between two apps side by side (split screen, tablets), if the other app takes it. Looked at later, tried on the S9 Ultra first.
- **Proof before the release:** the PC run-through drags a finished file into an Explorer window and compares the two byte by byte.

---

# Moved here from 0.2.5 on 26 Dec, with their old numbers
"Section N" in these texts means the numbers of 0.2.5.

## 0.2.5/2. Send to several devices at once (owner's idea, 25 Dec 13:53; was "v0.3" in LATER.md)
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
