**Velox 0.2.5.4 beta: a clean start for every route, and one thing at a time**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and open it (SmartScreen: "More info" → "Run anyway"). It closes an older Velox by itself, moves to its own place, and you can delete the download right away.
- Update every device, so both sides follow the same rules.

**Done (in this build)**

- **Every route starts clean.** Before a new link is made, both devices look at what's really still open, close it, and check that it's gone. If something can't be closed, Velox says what it is, with a button to the right page.
- **One thing at a time.** Whatever starts first runs to its end: a file, a speed test or a route you picked. Everything else queues, also with a third device, and the card says what it's waiting for. You can cancel it there.
- **A speed test that needs a tap waits for it.** It never skips a route by itself, and the time spent waiting is shown apart.

*Routes*
- When a file loses its fast link, Auto looks again for the rest of it, instead of staying on the router.
- One slow moment at the start no longer moves a file when a fresh test says both routes are about the same.
- Joining another phone's link asks for fewer taps: the phone searches longer first, and questions that came too early are gone.
- Questions between two devices get a receipt and are asked again when one gets lost. A late answer can't disturb a newer link.
- A Wi-Fi Direct link you made yourself stays open. Only a route you pick by hand closes it.
- Fixed: "the router isn't passing anything" showed up while a phone was still arriving on the network.
- Fixed: the hotspot check in the background took some phones off their Wi-Fi.

*Speed test and results*
- The warm-up round never counts, and of the others the middle one does. One bad round can't spoil the result.
- One bubble per route with its hosts inside, and FASTEST and AUTO'S PICK right beside the number.
- Auto's pick and the result now come from the same test. When a file the other way gets another host, it says so.
- A hotspot is called Hotspot everywhere, however it's made.
- A test that something else ran over isn't kept.
- One time per file, the same on both devices.

*Log*
- It says who did what: you, the other device, Velox or Android. Every test and file starts with the router's name, signal and battery.

*Thanks* to the independent reviewer, who specializes in asking what happens when the thing that should work doesn't.

**From 0.2.5.3** (all in here): the first file is fast too, Pause stops at once, results by host, the three route colours, and on Windows Velox never runs from Downloads.

**Planned (next builds)**
- **0.2.5.5:** checking free space before a file starts, and choosing where received files are saved.
- **0.2.6, the new look:** the file list with pause, skip and order, sections per folder, new file and message icons.
- **0.2.7:** sending to several devices, sending apps.
- Encryption of the files themselves, iOS, and the Arabic screens (in the last build before the public release).
- A file manager inside Velox, and Wi-Fi Direct between two PCs.

**Known limitations**
- Files and chat messages over Wi-Fi aren't encrypted by Velox yet. Use networks you trust.
- Android doesn't let an app leave a hotspot you joined by hand: Velox shows a line with [Open Wi-Fi] instead.
- Files shared from another app can only be read while Velox stays open. To continue one after a restart, share it again.
- "Send with Velox" is under "Show more options" on Windows 11.
- A PC without a cable is offline while it uses Wi-Fi Direct.
- After a swipe-away or Quit, other devices can't reach the phone until you open Velox again.
