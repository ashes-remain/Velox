# Velox: Product & Technical Spec

> Fast, organized file transfer between Android and Windows.
> Status: **v0.1 planning**. This document is the single source of truth for what we agreed.
> When a decision changes, update this file in the same commit.

---

## 1. Goals

1. **Speed first.** Get as close to the real link limit as possible on every route.
2. **Universal.** Every feature must work on every Android phone (8.0+) and on Windows. No vendor-only tricks (no HMS, no Samsung-only APIs).
3. **Organized.** A transfer is a perfect mirror: same files, same names, same folders, same dates.
4. **It just connects.** Devices find each other whatever network each one is on.

**Non-goals for now:** iOS, macOS, cloud relay, accounts, ads, analytics.

---

## 2. Platforms

| | Android | Windows |
|---|---|---|
| Minimum | Android 8.0 (API 26) | Windows 10 21H2+, Windows 11 recommended |
| Language | Kotlin | C# / .NET 8 |
| UI | Jetpack Compose | WinUI 3 (proposed) |
| Build | GitHub Actions → signed APK | GitHub Actions → .exe / MSIX |

Repo layout:

```
android/        Android app
windows/        Windows app
docs/SPEC.md    this file
docs/PROTOCOL.md  wire protocol (written before engine code)
```

Signing: Android release builds are signed from repository secrets `KEYSTORE_BASE64` and `KEY_PASSWORD` (key alias `velox`). The key never lives in the repo. Package name: `com.ashesremain.velox` (proposed).

---

## 3. Connection routes

Velox's engine only needs an IP link. Which link is used is decided per session.

| Route | How | Notes |
|---|---|---|
| **Router (LAN)** | Both devices on the same router network | Often fastest when the PC is on Ethernet (only one wireless hop). If both are on Wi-Fi, data crosses the air twice. |
| **Direct (phone hosts)** | Phone creates a Wi-Fi Direct group / hotspot on **5 GHz** (6 GHz where possible); PC joins it as a normal Wi-Fi client | Forcing the band needs Android 10+ (`setGroupOperatingBand`), or Shizuku. |
| **Direct (PC hosts)** | PC creates a 5 GHz Mobile Hotspot; phone joins | Works on **any** Android version. Default route for Android 8–9. |
| **USB** *(later)* | USB tethering / NCM over cable | Engine ready from day one; UI in a later build. |
| **Multi-route bonding** *(later)* | Stripe chunks across two routes at once (e.g. USB + Wi-Fi) | Engine designed for it; enabled later. |

### Automatic route choice
On connect, Velox runs a ~2-second speed race on every reachable route and picks the winner. The chat header shows the active route and speed (e.g. `via Router · 940 Mbps`). The user can override manually.

### 5 GHz safety
Before using a 5 GHz direct link, check that **both** devices support and can scan 5 GHz. If not, fall back silently to the best working option instead of making the user switch modes by hand.

### Interface pinning
Sockets are bound to the specific network (Android `Network.bindSocket`) so traffic uses the chosen route while the phone keeps internet on another network.

---

## 4. Discovery: "the beacon"

Problem we're solving: most apps only search on one network, so devices on different setups never see each other.

- **Bluetooth LE beacon.** Both devices advertise a small Velox beacon independent of Wi-Fi. It says *who* the device is and *which paths* it currently offers (router network, hotspot, etc.).
- **Negotiation over BLE.** Once two devices see each other, they agree on a route over BLE (who hosts, SSID/credentials, IPs), then switch to the fast Wi-Fi route. BLE is never used for file data.
- **Also:** mDNS + UDP broadcast on shared networks, and **QR code** pairing as a universal fallback.
- **Privacy:** beacon IDs rotate and are only recognizable by paired devices.

### UI
Each device row shows an icon per path it is reachable on: router 📶, hotspot 🔥, Bluetooth-only. If a device offers both router and hotspot at the same time, both icons show.

---

## 5. Transfer engine

### v0.1: multi-stream TCP
- Files split into **chunks** (size tuned by Lab mode; start ~4–8 MB).
- **Big files:** chunks spread over **N parallel streams** (1/2/4/8, tuned per device).
- **Small files:** packed into one continuous stream to avoid per-file round trips (critical for photo dumps).
- Large socket buffers, minimal copying, separate threads for network and disk.
- **Encryption on by default** (AES-GCM, hardware-accelerated). Lab mode can turn it off to measure its cost.
- **Integrity:** checksum per chunk (xxHash or BLAKE3) and per file. A bad chunk is resent on its own.
- Engine is **route-agnostic** and **multi-receiver capable** (one sender, several targets).

### Later experiment: UDP engine
A UDP transport with its own acknowledgements, retransmission and congestion control (in the spirit of QUIC). It may beat TCP on lossy Wi-Fi. It goes into Lab mode as an A/B option and only becomes default if the speed test proves it.

### Link-rate awareness
Read both devices' Wi-Fi link rate and band to choose the stream count and pacing.

---

## 6. Resume

- **Devices are identified by their pairing identity, never by IP.** Resume works whichever route reconnects them.
- **Files are fingerprinted** (size + modified date + partial hash). If the source file changed or vanished, Velox refuses to resume and says so. No corrupted "Frankenstein" files.
- The receiver keeps the partial file plus a record of which chunks arrived.
- **On reconnect**, a banner appears in that device's conversation **on both devices**:
  *"2 unfinished transfers · 4.2 GB left. Resume / Discard / Later"*
- **First answer wins.** Whichever device answers first decides; the other banner updates (e.g. *"Resumed from Redmagic ✓"*).
- Partial data is kept until resumed or discarded (expiry configurable later).

---

## 7. Organized transfers

### File dates: **must have**
- The sender sends each file's **modified date** (millisecond precision) and **created date** where the OS has one.
- The receiver writes to a temp file → renames to the final name → **stamps the original dates** → verifies the stamp.
  (Confirmed: MiniShare does exactly temp → rename → `setLastModified`; we add verification.)
- If Android silently refuses the date (some versions do on shared storage), retry via **Shizuku** (shell `touch`). Any file that still fails is listed in the summary. Nothing fails silently.
- Dates are stamped **before** triggering the media scan, so the gallery timeline is correct immediately.
- Windows: set both modified and created dates.
- File contents are **never modified** (no EXIF rewriting). Checksums prove byte-for-byte copies.

### Folder dates: best effort
Stamped **last**, deepest folder first, after all contents are written. If a platform refuses, that's acceptable.

### Structure & names
- Exact folder structure, **including empty folders**.
- Hidden files (e.g. `.nomedia`) are transferred.
- Files are sent in their natural order.
- **Windows-illegal characters** (`: * ? " < > |`) are swapped for safe look-alikes; every rename is listed in the summary.
- **Case collisions** (`IMG.jpg` vs `img.jpg` on Windows) are detected and the user is asked.
- **Long paths** (>260 chars) are supported on Windows.
- **File families stay together:** Live/motion photos, RAW+JPG pairs, sidecars (`.xmp`, `.aae`).

### Duplicates pop-up
- **Quick check** (instant): name + size + date. A size mismatch is flagged as *"looks damaged"* automatically.
- **Deep check** (optional): fully compares fingerprints and replaces only the bad copies.
- Pop-up: *"412 files already exist on SuperX (3 look damaged)"* → **Skip all · Overwrite all · Check & fix · Decide one by one**.

### Free-space check
Before starting, confirm the receiver has room for the whole batch. Never fail at 97%.

### Final report
*"3,412 files · 41 folders · all dates preserved · 0 renamed · checksums OK ✓"*

---

## 8. Speed test & Lab mode

This is the **first thing we build**. It is both a feature and our main development tool.

Layers measured separately:
1. **Radio link:** band, Wi-Fi standard, reported link rate (the theoretical ceiling).
2. **Pure network:** memory-to-memory, 1/2/4/8 streams, both directions.
3. **Disk:** sender read and receiver write speed.
4. **Real transfer:** a real file end to end, with encryption on and off.
5. **Latency:** ping and jitter.

Output example: *"Network 910 Mbps · disk write 1,400 MB/s · bottleneck: Wi-Fi link"*.

Also:
- Runs per route and shows the results side by side.
- **60-second endurance test** to catch thermal slowdowns.
- **History** saved per device pair, route, band and Android version, exportable as one file for tuning.
- **Lab mode** (hidden): stream count, chunk size, buffer size, encryption on/off, transport (TCP / later UDP).

---

## 9. Permissions & boosters

Policy for now: **speed first, request everything useful**. We revisit for store publishing later.

### Android permissions
All-files access, Bluetooth scan/advertise/connect, Nearby Wi-Fi devices, Location (needed for Wi-Fi/BLE scanning on Android 8–12), foreground service, ignore battery optimizations, camera (QR), notifications, multicast, Wi-Fi state/change, wake lock, Wi-Fi high-performance / low-latency locks.

### Shizuku boosters (optional, Settings → "Turbo boosters")
Each booster is a separate switch so its effect can be measured in the speed test:
- Start the hotspot on a chosen 5/6 GHz band and channel
- Join the PC hotspot silently (no "Connect to this network?" pop-up)
- Force Wi-Fi high-performance mode during transfers
- Toggle USB tethering automatically (later builds)
- Whitelist Velox from battery restrictions
- Access `Android/data` and `Android/obb`
- Auto-grant Velox's own permissions
- Reliable date stamping fallback

Without Shizuku, everything still works through normal APIs. Root mode via Shizuku is supported if the phone is rooted.

### Windows "Turbo setup" (one-time, asks for admin once)
- Firewall rules for Velox
- Wi-Fi adapter to maximum performance
- Optional Defender exclusion for the receive folder
- 5 GHz Mobile Hotspot hosting

---

## 10. UI

Chosen direction: **dark theme** (black, red `#E5322B`, yellow `#FFD21A`), matching the logo. Concepts: the "Velox interface concepts" design canvas.

- **Home = device list**, like a chat list. Online devices first (green dot, per-path icons, route/speed tag, unread badge), then offline devices with "last seen" and paused-transfer tags.
- **Each device = a conversation** with full history: text messages, photo-batch bubbles, file bubbles with live progress, speed, stream count.
- **Resume banner** at the top of the conversation.
- **Composer:** text, attach, quick chips (Photos, Files, Clipboard, Folder).
- **Windows:** devices sidebar + conversation, route switch in the header, drop files anywhere.
- **Speed test** reachable from the home screen.
- **Send to several devices at once.**
- **Share-menu integration:** Android Share sheet → Velox; Windows right-click → "Send with Velox".

---

## 11. Milestones

### v0.1: measure first
- [ ] `docs/PROTOCOL.md`: wire protocol (handshake, chunks, resume records, metadata incl. dates)
- [ ] Repo scaffolding + GitHub Actions for both apps (signed APK, Windows build)
- [ ] Transfer engine: multi-stream TCP, chunking, encryption, checksums
- [ ] Router (LAN) route + mDNS/UDP discovery + QR pairing
- [ ] Speed test + Lab mode + history export, on both platforms
- [ ] Minimal UI to run tests and send files

### v0.2: connect anywhere
- [ ] Direct routes (phone hosts on 5 GHz / PC hosts hotspot) + auto speed race
- [ ] BLE beacon discovery + negotiation + per-path icons
- [ ] Resume across routes with the two-device prompt
- [ ] Shizuku boosters + Windows Turbo setup

### v0.3: organized & polished
- [ ] Date preservation (files must; folders best effort) + verification
- [ ] Structure, names, duplicates pop-up, free-space check, final report
- [ ] Full dark chat UI on both platforms
- [ ] Multi-device send + share-menu integration

### Later
USB route, multi-route bonding, UDP engine (Lab A/B), auto-backup, folder sync, web share, Quick Settings tile, light theme.

### Dropped
Smart compression (slows fast links; photos and videos are already compressed).

---

## 12. Research notes

**Feem** (Android APK inspected, no code reused):
shared C++ engine across platforms; web-based UI (Capacitor); transfers are HTTP downloads via libcurl, one file per request with a SQLite-tracked queue (this is how its resume works); UDP multicast + NSD discovery; creates a Wi-Fi Direct group **without** forcing 5 GHz; Android peers join via `WifiNetworkSpecifier`; already has chat-style history. Likely bottlenecks: band left to chance, single stream per file, per-file overhead. Ships ads and analytics.

**MiniShare** (by the Zapya team; APK inspected, no code reused):
"High Speed mode" = Wi-Fi Direct group forced to **5 GHz**, with a user-facing 2.4/5 GHz switch because some phones can't scan 5 GHz groups. Bundles Huawei HMS Nearby (nStackX: CoAP + BLE discovery, "DFile" UDP transport with its own ACK/retransmission/congestion control, link-rate-aware pacing, interface-bound sockets). That turbo engine needs HMS Core, so it is fast only on some phones and doesn't exist on Windows. Preserves file dates via temp file → rename → `setLastModified`, then MD5 check.

Takeaways adopted: automatic 5 GHz with capability check, BLE + network discovery, link-rate awareness, interface pinning, a UDP engine experiment, the date-preservation pattern. Rejected: anything vendor-specific.

---

## 13. Open questions

- Windows UI framework: **WinUI 3** (proposed) or WPF?
- Is the main PC on **Ethernet or Wi-Fi** to the router? (Affects default route expectations.)
- Is the Redmagic **rooted**? (Shizuku root mode survives reboots.)
- Final Android package name.
