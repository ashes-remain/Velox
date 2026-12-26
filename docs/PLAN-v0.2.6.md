# Plan for v0.2.6 (notes only, nothing is built)

What was moved here from 0.2.5 on purpose, so the fixes there aren't held up.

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

