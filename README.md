<p align="center">
  <img src="docs/img/banner.png" alt="Velox: If you have Bluetooth, Velox will find you." width="100%">
</p>

<p align="center">
  <a href="https://github.com/ashes-remain/Velox/releases"><img src="https://img.shields.io/github/v/release/ashes-remain/Velox?include_prereleases&label=release&color=FFD21A&labelColor=0B0B0D" alt="Latest release"></a>
  <img src="https://img.shields.io/badge/Android-8%2B-3DDC84?logo=android&logoColor=white&labelColor=0B0B0D" alt="Android 8+">
  <img src="https://img.shields.io/badge/Windows-10%20%7C%2011-0078D6?labelColor=0B0B0D" alt="Windows 10 and 11">
  <img src="https://img.shields.io/badge/iOS-planned-8A8579?logo=apple&logoColor=white&labelColor=0B0B0D" alt="iOS planned">
  <a href="https://github.com/ashes-remain/Velox/releases"><img src="https://img.shields.io/github/downloads/ashes-remain/Velox/total?color=E5322B&labelColor=0B0B0D" alt="Downloads"></a>
</p>

# ⚡ Velox

### *"If you have Bluetooth, Velox will find you."*

**Fast file transfer across platforms, finding the fastest way between any two devices by itself.**
**Windows · Android** (iOS planned in the future)

Pick files, tap send. Velox measures the routes between your two devices, sets up the fastest one, sends over many streams at once, and keeps every file's name, folder and date exactly as it was. If anything goes wrong halfway, it picks up where it stopped.

> **Status: public beta (v0.1.x).** Available now for **Android 8+** and **Windows 10/11** (64-bit). **iOS is planned.** Download the latest build from [Releases](https://github.com/ashes-remain/Velox/releases).

<p align="center">
  <img src="docs/img/shot-devices.jpg" alt="Velox on Android: nearby devices, found over the router and Bluetooth" width="32%">
  &nbsp;
  <img src="docs/img/shot-transfer.jpg" alt="A 1.6 GB file delivered at 53.7 MB/s over Wi-Fi Direct" width="32%">
</p>
<p align="center">
  <img src="docs/img/shot-pc.png" alt="Velox on Windows: devices on the left, speed test on the right" width="90%">
</p>

---

## 📡 Velox will find you

**No more "the other device doesn't show up."** Velox uses a **Bluetooth beacon** to find devices, so finding each other never depends on the network you're on.

- **The moment you open Velox, it finds every device around it that's running Velox**, on the same Wi-Fi or not: a different network, no network at all, mobile data, anything.
- Each device announces itself over Bluetooth, so a device that can't be reached over Wi-Fi still appears as **nearby**, and Velox connects to it from there.
- No Bluetooth pairing, no typing IP addresses. Keep Bluetooth on, open Velox, and the other device is there. A new device asks once, then never again.
- **Router stuck? Velox still delivers.** It finds the other device over Bluetooth and sends the file directly.

Whatever state your device is in, as long as Bluetooth is on and Velox is running, **Velox will find you.**

---

## Why Velox

Most transfer apps use one connection and hope for the best. Velox treats the connection itself as the problem to solve.

### 🛣️ Three routes, and it picks the fastest
| Route | How it works |
|---|---|
| **Router** | Both devices on the same Wi-Fi or wired network. Works everywhere. |
| **Wi-Fi Direct** | The phone creates its own fast network, on your router's channel so neither radio has to hop. The PC joins it automatically — no pairing, no prompts. |
| **PC hotspot** | The PC starts Windows Mobile Hotspot and the phone joins it, while the PC keeps its internet. |

<p align="center"><img src="docs/img/routes.png" alt="Velox races the router, Wi-Fi Direct and the PC hotspot and picks the fastest; a Bluetooth beacon lets the devices find each other first." width="100%"></p>

A built-in **speed test** races every route in about a minute and remembers the results for each pair of devices. For big transfers, **Auto** switches to the fastest route by itself, keeps the link open while you're in the chat, and returns to the router when you leave it. It asks first if a device would lose its internet.

**In our tests, Velox has reached up to 109 MB/s.**
Speeds depend on your devices and network, and Velox always shows you exactly what you're getting.

### 🔁 Nothing starts over
- **Resume on any route:** an interrupted transfer continues from the half-finished files, even if the devices reconnect a different way. Both devices ask "Continue?", and whichever answers first decides.
- **Pause and resume** from the app or the notification.
- **A slow transfer can move to a faster link mid-way.** Velox asks first; if you don't answer, it simply keeps going.

### 🗂️ A perfect copy
- Every file keeps its **original modified date**, so photo folders stay in order.
- **Folders arrive with their full structure**, names intact.
- A transfer that's already on the other device isn't sent again.

### 🤝 Two devices that act as one
- A **chat thread per device**: files, messages and test results, kept on both sides.
- Everything that happens on one device shows on the other **live** — even the speed test log, line by line.
- The two devices **agree on one route**: whoever starts a change leads it, the other follows.
- Unread badges, silent notifications, a progress bar on the Windows taskbar.

### 🧠 It handles the hard parts
- **Learns per device pair:** stream counts, route speeds and which routes actually work for that pair.
- **Asks only when it has to:** some phones can't see a hotspot on their own, so Velox opens Android's Wi-Fi pop-up — even over other apps, if you allow it — and waits for your tap. Close it, and the transfer goes ahead on the next route at once.
- **Cleans up after itself:** the PC removes the Wi-Fi profiles it created (and only those), even after a crash or power cut (at the next start).
- **Honest diagnostics:** **Collect both logs** gathers both devices' logs in one tap, and Velox explains its findings in plain words — a 100 Mbps cable, a radar Wi-Fi channel, a hotspot stuck on 2.4 GHz.

### 🔓 No strings
No account, no ads, no analytics, no cloud. Files go straight from one device to the other. Speeds are always shown in **MB/s**.

---

## Get started

1. **Android:** download the `.apk` from [Releases](https://github.com/ashes-remain/Velox/releases), open it and allow installing from this source. Grant the permissions on the setup screen.
2. **Windows:** download the `.exe` and run it — no installer needed (SmartScreen: *More info → Run anyway*). Allow it through the firewall when asked.
3. Open Velox on both devices with Bluetooth on. They find each other, on the same network or not; tap the device and send.
4. Optional: run **Speed test → All routes** once so Auto knows which route is fastest for that pair.

Every release lists what's **Done**, what's **Planned**, and its **Known limitations**.

---

## Roadmap

- **iOS:** Velox for iPhone and iPad, with the same chat history and resume.
- **v0.2:** a capability-based route picker (both devices share which bands and channels they support, Velox predicts the best Wi-Fi Direct channel, checks it, and learns per pair) and Bluetooth beacon upgrades.
- Later: sending to several devices at once, and more. Windows stays one portable `.exe`, no installer.

## For developers

- Android: Kotlin + Jetpack Compose (`android/`)
- Windows: C# / .NET 8, WPF (`windows/`)
- [docs/SPEC.md](docs/SPEC.md) — product spec · [docs/PROTOCOL.md](docs/PROTOCOL.md) — wire protocol
- Builds and releases run on GitHub Actions.
