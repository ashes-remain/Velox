# Velox: postponed, not in v0.2.3

The one list for everything we put off, so nothing lives only in an old plan. Collected 24 Dec 2026 from SPEC.md, the plans v0.2.0 to v0.2.3 and the owner's notes, each checked against the code. An item leaves this list when it moves into a build plan.

## Slipped through (postponed once, then missing from the later plans). The owner went through them on 24 Dec: all stay here
- **PC speed panel as a checklist**, one card per route like on the phone (v0.2.0, section 3).
- **IPv6 address for Wi-Fi Direct** instead of waiting for one to be handed out (v0.2.0, section 2). Android has an official call for it from Android 14 on, not 13. It wouldn't have fixed the RM11's failures: there the group was never formed (PLAN-v0.2.3, section 32). Decide after v0.2.3's log shows how long the address really takes.
- **Send to several devices at once** (SPEC, v0.3).
- **"Send with Velox" in Windows 11's first right-click menu.** It needs a signed package and a helper DLL, so it comes with the signing. No installer is needed for it: Velox can register the package itself. The way WinRAR has done it since 6.10. The certificate is the hard part: a self-made one is refused on other people's PCs, one from a certificate company costs about $300-500 a year, Microsoft's cheap signing service takes individuals from the USA and Canada only (Microsoft's page, 24 Dec 2026), and the Microsoft Store signs for free. Look for a free certificate for open-source projects first. The simple version is in v0.2.3 (section 32).
- **Pop-up for files that already exist: skip or replace** (SPEC). Today: the same file is skipped, a different one with the same name is kept next to it as "name (2)". Nothing is overwritten.

## Decided: later
- File manager inside Velox (24 Dec: connection first).
- Real Wi-Fi Direct between two PCs, hosted by Windows. Today: the PC hotspot.
- Encryption: late, but before the public release.
- iOS: after Windows and Android are really stable.
- A way to remove Velox from a PC, instead of an uninstaller: one button in Settings (owner, 24 Dec 05:32: later). Today a deleted .exe leaves behind the firewall rule, "Start with Windows" with its copy of Velox, the notification entry, settings, chats and logs. (The right-click entry of v0.2.3 goes by itself at Quit.) Received files are never touched.
- Signing the .exe with a Velox key (v0.2.3 only compares its SHA-256 with GitHub's).
- Arabic screens: in the last build before the public release.

## Ideas, no decision yet
- **Close the open doors together with the encryption.** Found 24 Dec while writing the technical notes: the Bluetooth handshake gives out the hotspot's name and password without pairing or a question (`GattProtectionLevel.Plain`; the phone the same), and the Windows firewall rule is open on public networks too (`profile=any`).
- **Ask before accepting files from a new device.** Found 24 Dec while writing the one-page summary: both apps accept every offer without a question, from any device running Velox that can reach them. Belongs with the encryption, before the public release: ask once per device ("Accept files from …?"), then remember it.
- Automatic backup, folder sync.
- Web share (a browser on the other device, no Velox needed).
- Quick Settings tile.
- USB cable as a route; two routes at the same time; an own UDP engine.
- Light theme.
- Finding devices over mDNS (Bluetooth, broadcast and QR cover it today).

## Dropped
**A Windows installer (owner, 24 Dec 05:31): never.** Velox stays one portable .exe, "tap to open"; installers cause problems.

Also: Smart compression, Shizuku, tricks for one phone brand, Lab settings for streams and piece size, a random hotspot name each time, the PC setting "Keep the PC's internet / Always fastest".
