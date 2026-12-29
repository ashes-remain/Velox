# Plan for v0.2.7: new abilities (notes only, nothing is built)

**User, 26 Dec 06:01:** both wait for 0.2.7, after the bugs (0.2.5) and the look (0.2.6). "There's no deadline, and we can approach this the right way."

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
- **Step 1 (0.2.7):** tick boxes, Select all, router only. Try it with 2 devices, then with all of them; write down the speed of each and of all together, and whether any file stops.
- **Step 2 (only if step 1 holds):** what step 1 showed: sharing out streams, the order, a slow device among fast ones.
- **Step 3 (open, maybe never):** one hotspot or one Wi-Fi Direct group with several devices in it. Possible in principle: a hotspot takes several devices (Windows' own up to 8), a Wi-Fi Direct group can too, but how many differs per phone. Against it: Velox's links are built for a pair today (one link, one visit, one pick), every device has to join and some need a tap, some lose their internet, and all share the host's Wi-Fi. Worth it mainly where there's no router or a slow one.
  - **Eyad's idea (29 December 2026, 23:28), makes this step likelier:** the sender opens one Wi-Fi Direct group, the others all join it, and the file goes to all of them at once. The sender has to be the host: then every piece goes through the air once per device, not twice as over a router. Not worked out yet. First thing to try: the Red Magic hosts, S9 and P30 Pro join, plain Wi-Fi Direct without Velox. Do both stay in, and what do they get together?

## 3. Files from several folders: our way stays (user, 26 Dec 06:05)
Zapya and MiniShare: tick files everywhere, then Send once, with a file browser of their own. Velox: pick, and they're on their way while the next ones are being picked. **"I like our way better … I think our approach wins."** So no own file picker. (One pick can only hold files of one folder: that's Android's window, not Velox.)
- What's missing with our way is only the overview: three picks make three cards, and the later ones wait for the first (one queue per device).
- **AGREED (user, 26 Dec 06:10), with sections:** files picked while something is still on its way to the same device join **the same card**, at the end of its list (0.2.6, section 3). So one list grows, over all folders, with one total and one time left, and can be put in order by dragging. A small "+ Add files" at the end of the list opens the picker right there.
- **One section per folder, in the same bubble (user):** picked again from the same folder → into that folder's section; from another folder → a new section under it, with a folder sign, the folder's name and how many files. Drawn: `q_sect`. With only one folder there's no section line.
  - Dragging changes the order inside a section; the section's own line can be dragged to put a whole folder first.
  - **"I love every detail about it" (user, 26 Dec 06:19): picked as drawn.** With one more thing: **a handle on every section's line, for that folder alone.** While its files wait: the two lines on the left, to put the whole folder earlier or later. When all its files are done: the arrows in all directions on the right, to drag that folder out of Velox (as a folder with its name; files skipped or still paused stay out). While some still run: no arrows yet, the finished files have their own.
  - Where the name comes from: the address Android gives for a picked file. "Recent files" and some apps give no folder: those go under "Other files". A file shared into Velox from another app the same way.
  - The section's name travels with the files, so both devices show the same. On the receiving device they still all land in Velox's folder, as today.
- Behind it every pick can stay a transfer of its own (`OutgoingJob`): the card only shows them together, so an older Velox on the other side sees separate cards as today, and a pick that breaks doesn't touch the others.
- A pick after everything is done starts a new card.

