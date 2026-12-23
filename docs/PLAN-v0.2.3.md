# Velox v0.2.3: notes for the next build

The single source for v0.2.3. Started 23 Dec 2026 while testing v0.2.2-beta. **Status:** collecting notes. Building starts only when the owner says "build".

## Carried over from v0.2.2
- Before a test on a PC without a cable: ask whether to stay on Wi-Fi Direct if it wins.
- Back to the router after 10 idle minutes.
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
