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

