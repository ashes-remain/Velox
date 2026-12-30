# Velox: postponed, not in v0.2.3

The one list for everything we put off, so nothing lives only in an old plan. Collected 24 Dec 2026 from SPEC.md, the plans v0.2.0 to v0.2.3 and the owner's notes, each checked against the code. An item leaves this list when it moves into a build plan.

## Slipped through (postponed once, then missing from the later plans). The owner went through them on 24 Dec: all stay here
- **PC speed panel as a checklist**, one card per route like on the phone (v0.2.0, section 3).
- **IPv6 address for Wi-Fi Direct** instead of waiting for one to be handed out (v0.2.0, section 2). Android has an official call for it from Android 14 on, not 13. It wouldn't have fixed the RM11's failures: there the group was never formed (PLAN-v0.2.3, section 32). Decide after v0.2.3's log shows how long the address really takes.
- **Send to several devices at once** (SPEC, v0.3): moved to PLAN-v0.2.5.md, section 2.
- **"Send with Velox" in Windows 11's first right-click menu.** It needs a signed package and a helper DLL, so it comes with the signing. No installer is needed for it: Velox can register the package itself. The way WinRAR has done it since 6.10. The certificate is the hard part: a self-made one is refused on other people's PCs, one from a certificate company costs about $300-500 a year, Microsoft's cheap signing service takes individuals from the USA and Canada only (Microsoft's page, 24 Dec 2026), and the Microsoft Store signs for free. Look for a free certificate for open-source projects first. The simple version is in v0.2.3 (section 32).
- **Pop-up for files that already exist: skip or replace** (SPEC). Today: the same file is skipped, a different one with the same name is kept next to it as "name (2)". Nothing is overwritten.

## Decided: later
- File manager inside Velox (24 Dec: connection first).
- Real Wi-Fi Direct between two PCs, hosted by Windows. Today: the PC hotspot.
- Real Wi-Fi Direct between a PC and a phone. Not built; Windows has it (`WiFiDirectDevice`), and both of Eyad's PCs report it: host on 5 GHz, and joining (`P2P Clients Port Count` 1 on the Intel 8260, 2 on the RZ717). To gain: the PC might stay on its router while it's joined. Not proven: that it does, how steady it is with Android, whether Windows asks for pairing. First support comes in 0.2.5.5 for testing (Eyad, 29 December; docs/PLAN-v0.2.6.md, point 14).
- Encryption of the files and the chat messages: before the public release. The keys come with v0.2.4 (section 10), so what's left is locking each piece (AES-GCM, which also checks it, so CRC32 can go), new numbers per stream and resume, and older versions. Until then the router on a public Wi-Fi isn't private; Wi-Fi Direct and the hotspot are. No warnings or questions about public Wi-Fi in between (owner, 24 Dec 21:42).
  - **An on/off switch in Settings if it may cost speed (owner, 24 Dec 21:45).** Measured first, on every device: if it costs nothing noticeable, there's no switch.
  - **Off on one device = off for the transfer (owner, 24 Dec 22:29).** On is the default, so "off" was chosen for a reason, for example an older phone without hardware for it. Modern devices stay on and never need switching for it.
  - **Then it's said, without a question:** "Not encrypted: encryption is off on Huawei P30 Pro" in the chat before sending and on the transfer card. Encrypted ones show a small lock.
  - **In steps, not one big build (owner, 24 Dec 22:32), like the route brain:** 1. the gate, the keys, the locked passwords (v0.2.4). 2. The chat messages. 3. The files, one route after the other. 4. The switch and the warning. Each is tested before the next.
  - **How a device knows (owner, 22:32): over Bluetooth.** One bit in the beacon says on or off, so it's known before anything connects and nobody is asked. At the connection the signed answer counts.
  - **The warning only shows on the device that has it on:** a yellow triangle, "This route is not encrypted". The other one isn't bothered. Three looks drawn on 24 Dec (triangle in the header, strip under the header, line on the file's card); not picked yet.
  - The "off" has to be signed with the device's key (v0.2.4, section 10). Otherwise a stranger in between could claim it's off.
  - Suggested, not decided: the measurement sets the default by itself, so a device that's too slow for it starts with off and nobody has to know why. ChaCha20 is the usual way on devices without AES hardware: measure it too.
  - The gate, the keys and the locked passwords stay on whatever the switch says, as they cost no speed.
- iOS: after Windows and Android are really stable.
- A way to remove Velox from a PC, instead of an uninstaller: one button in Settings (owner, 24 Dec 05:32: later). Today a deleted .exe leaves behind the firewall rule, "Start with Windows" with its copy of Velox, the notification entry, settings, chats and logs. (The right-click entry of v0.2.3 goes by itself at Quit.) Received files are never touched.
- Signing the .exe with a Velox key (v0.2.3 only compares its SHA-256 with GitHub's).
- Arabic screens: in the last build before the public release.

## Ideas, no decision yet
- Automatic backup, folder sync.
- Web share (a browser on the other device, no Velox needed).
- Quick Settings tile.
- USB cable as a route (probably not worth it, see PLAN-v0.2.6, "After 0.2.5.6"; not decided); two routes at the same time; an own UDP engine.
- Light theme.
- Finding devices over mDNS (Bluetooth, broadcast and QR cover it today).

## Dropped
**A Windows installer (owner, 24 Dec 05:31): never.** Velox stays one portable .exe, "tap to open"; installers cause problems.

Also: Smart compression, Shizuku, tricks for one phone brand, Lab settings for streams and piece size, a random hotspot name each time, the PC setting "Keep the PC's internet / Always fastest".
- **Public release: no log buttons in the chat or the speed test (user, 25 Dec 2026).** Copying logs moves into Settings, out of sight.
- With encryption: the yellow lock on every device card, closed or open (docs/PLAN-v0.2.6.md, "Text colours and the lock").
