# Velox: postponed, not in v0.2.3

The one list for everything we put off, so nothing lives only in an old plan. Collected 24 Dec 2026 from SPEC.md, the plans v0.2.0 to v0.2.3 and the owner's notes, each checked against the code. An item leaves this list when it moves into a build plan.

## Slipped through (postponed once, then missing from the later plans)
- **PC speed panel as a checklist**, one card per route like on the phone (v0.2.0, section 3).
- **IPv6 address for Wi-Fi Direct** instead of waiting for one to be handed out, Android 13+ (v0.2.0, section 2). Plan B if v0.2.3 doesn't fix "joined the group but got no address".
- **Send to several devices at once** (SPEC, v0.3).
- **Windows right-click → "Send with Velox"** (SPEC). Its Android half, the Share menu, is in v0.2.3.
- **Pop-up for files that already exist: skip or replace** (SPEC). Today: the same file is skipped, a different one with the same name is kept next to it as "name (2)". Nothing is overwritten.

## Decided: later
- File manager inside Velox (24 Dec: connection first).
- Real Wi-Fi Direct between two PCs, hosted by Windows. Today: the PC hotspot.
- Encryption: late, but before the public release.
- iOS: after Windows and Android are really stable.
- Windows installer: after the first stable version; portable .exe until then.
- Signing the .exe with a Velox key (v0.2.3 only compares its SHA-256 with GitHub's).
- Arabic screens: in the last build before the public release.

## Ideas, no decision yet
- Automatic backup, folder sync.
- Web share (a browser on the other device, no Velox needed).
- Quick Settings tile.
- USB cable as a route; two routes at the same time; an own UDP engine.
- Light theme.
- Finding devices over mDNS (Bluetooth, broadcast and QR cover it today).

## Dropped
Smart compression, Shizuku, tricks for one phone brand, Lab settings for streams and piece size, a random hotspot name each time, the PC setting "Keep the PC's internet / Always fastest".
