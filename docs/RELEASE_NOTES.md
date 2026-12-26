**Velox 0.2.5.1 beta: a quick fix. A forgotten device is asked about again, and tests say what's true**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and open it (SmartScreen: "More info" → "Run anyway"). It closes an older Velox by itself.
- **Update every device:** only a device with 0.2.5.1 hears that it was forgotten.

**Done (in this build)**

*Accepting and forgetting*
- Fixed: after "Forget this device" on one side, tests and picked routes ran into a wall ("no answer") and no question ever came. Velox now checks that **both** sides accept each other before it starts anything, and asks if not.
- "Forget" tells the other device too, at once or as soon as it's back. The question then comes again, whoever starts.
- A device that isn't accepted says so in its row and its chat: "Not accepted yet".
- Fixed: a chat opened right after "Forget" could hold on to the deleted device and stay "Offline".
- Forgetting a device that's only nearby over Bluetooth now really forgets it.
- A device that isn't accepted gets no speed test data either.

*Speed tests*
- Fixed: a right router result was thrown out as "impossible" when Android showed a low link speed at that moment. That could change which route Auto takes.
- Less than 15 % apart nobody is "FASTEST", and now the card Auto takes says **"Auto's pick"**.
- A test starts each step only when both devices are connected again. If they aren't, it says that instead of "no answer", and nothing is held against the route.
- Fixed: a test stopped on one phone kept "running" on the other one's cards.

*Leaving a chat*
- With a fast link open, leaving asks on **both** devices now, and "Disconnect" closes it for both. Before, only the one that had started it asked.

*Thanks* to the independent reviewer, who specializes in asking what happens when the thing that should work doesn't, and who found the direction of this one.

**From 0.2.5** (all in here): files that were broken off twice arrive, dead connections are noticed within seconds, a big file between two phones moves to Wi-Fi Direct without stopping, and "Update now" works on Android 9 and 10.

**Planned (next builds)**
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
