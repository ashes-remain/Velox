**Velox 0.2.5.5 beta: hotspots that join on the first try, and a speed test that copies like a file**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and open it (SmartScreen: "More info" → "Run anyway"). It closes an older Velox by itself, moves to its own place, and you can delete the download right away.
- Update every device: between this version and an older one there's no speed test.

**Done (in this build)**

- **Joining a hotspot, one step after the other.** The host opens it and says so; only then the other device looks for it, and only then Android asks. Tapped "Connect" once, the next time needs no tap for the same hotspot.
- **The speed test copies like a file.** For every route and host 10 seconds one way and 10 seconds back, with a bar from 0 to 100 %. A yellow mark beside a number says when it wasn't steady; a tap tells you why.
- **A link that carries nothing no longer ends Auto.** It's tried again three times, and once more after two minutes, while the file keeps going. The card says what's really going on, with "Try now".

*Routes*
- What Auto says after a test is what your next file does.
- A link you just opened stays open for five minutes. Before, it could close after a second.
- Wi-Fi Direct is asked for at once, and Velox searches only when that didn't work. That leaves searches for the hotspot and for the way home.
- When a phone can't open another one's hotspot, the other way round is used, and it isn't asked again.
- With a PC, both ways are called Hotspot, by who hosts: that's what they are. Real Wi-Fi Direct with a PC comes in a build of its own.
- On Windows a link only counts once the phone really answers on it.

*Speed test and results*
- Whole numbers, and "about the same" when routes are within 15 %.
- Nothing is left out and nothing comes from an older test. What couldn't be measured says why.
- When a test is over, the other device is free at once.

*Updates and the queue*
- A Velox file from another device is checked before it can be installed. Only the one you asked for opens by itself.
- On Windows an update isn't started without GitHub's own checksum.
- A device whose clock is wrong no longer jumps the queue or gets stuck in it.

*Log*
- A button in every chat collects both logs of the last hour.
- Each second's speed stands in one line, for tests and files.

*Thanks* to the independent reviewer, who specializes in finding the step everybody else had skipped.

**From 0.2.5.4** (all in here): every route starts clean, one thing at a time on all devices, and a test waits for a tap instead of skipping.

**Planned (next builds)**
- Real Wi-Fi Direct between a PC and a phone, in a build of its own.
- **0.2.6, the new look:** stars, glass and light, who is busy, the file list with pause, skip and order.
- **0.2.7:** sending to several devices, sending apps.
- Later: checking free space before a file starts, and choosing where received files are saved.
- Encryption of the files themselves, iOS, and the Arabic screens (in the last build before the public release).

**Known limitations**
- Files and chat messages over Wi-Fi aren't encrypted by Velox yet. Use networks you trust.
- The first time you use a phone's hotspot, Android asks once. Velox can't answer that for you.
- Some phones don't go back to your router by themselves: Velox opens Android's small Wi-Fi window for one tap.
- Files shared from another app can only be read while Velox stays open. To continue one after a restart, share it again.
- "Send with Velox" is under "Show more options" on Windows 11.
- A PC without a cable is offline while it's on a phone's hotspot.
- After a swipe-away or Quit, other devices can't reach the phone until you open Velox again.
