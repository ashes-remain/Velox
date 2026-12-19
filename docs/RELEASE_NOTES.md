**Velox 0.1.21 beta: Velox shares itself**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway").

**Done (in this build)**
- **Velox shares itself, no internet needed:**
  - **PC → phone with an older Velox:** tap the yellow version bar; the PC sends the app as a normal transfer (the Windows version now carries the Android app).
  - **PC → phone without Velox:** Pair with QR ▸ **Phone doesn't have Velox? Get the app**. Same Wi-Fi: scan one QR with the phone's camera to download. No shared Wi-Fi: the PC hotspot starts; scan to join it, then scan to download.
  - **Phone → phone:** Settings ▸ **Share Velox**: the same QR steps (the phone opens its own small hotspot when there's no shared Wi-Fi), or **Share via…** (Quick Share, Bluetooth, any app). Phones with an older Velox already get it from the version bar.
- **Wi-Fi switched off is always noticed:** the radio is checked twice a second now (before, Windows' radio reports were lost), so the "turning it back on in 5 s [Skip]" card shows every time.
- **Every road turns Wi-Fi on before joining**, the Bluetooth road included (it tried with the radio off before).
- **The cable first, then Bluetooth:** after a drop, a PC with a cable gives that connection up to 3 s to come back (faster and steadier) before setting things up over Bluetooth.
- **Skip and the countdown stop the Bluetooth road too.**
- **Beacon:** every status Windows reports is logged, and the line says when Windows keeps it waiting.

**Planned (not built yet)**
- Sending the request over the cable **and** Bluetooth at the same time (first answer wins). This build tries the cable first and Bluetooth after 3 s: two roads building one link at once need more care (the phone must not make two groups).
- A transfer interrupted by a drop continuing from where it stopped after the reconnect.
- v0.2: the capability-based route picker, one record per device pair, Bluetooth beacon upgrades, optional schema versioning.

**Known limitations**
- Android always asks before installing an app (and to allow installing from that source the first time); no app can skip that. iPhones can't install Android apps.
- Old-style Bluetooth sharing of an .apk is slow (1–2 minutes) and some phone brands block it; Quick Share is fast.
- The Windows download is about 11 MB bigger (it carries the Android app).

**Test checklist**
*The fixes first*
1. Wi-Fi Direct chosen and up, switch the PC's Wi-Fi off: the 5 s card shows; let it run out: Wi-Fi comes on and Wi-Fi Direct is back.
2. Switch it off again right after: the same, every time.
3. Switch it off and tap Skip: Router (chosen); Wi-Fi stays off.

*Then sharing*
4. Old phone: with a phone on 0.1.20, tap the version bar on the PC: the app arrives as a transfer; open it to update.
5. New phone, same Wi-Fi: Pair with QR ▸ Get the app; scan with the camera; download, install.
6. New phone, no shared Wi-Fi: "No shared Wi-Fi?"; scan to join, Next, scan to download.
7. Phone to phone: Settings ▸ Share Velox (QR, and Share via…).
