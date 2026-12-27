**Velox 0.2.5.2 beta: files go on at once, the test says what you really get, and a new icon**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and open it (SmartScreen: "More info" → "Run anyway"). It closes an older Velox by itself.
- Update every device, so both sides follow the same rules.

**Done (in this build)**

- **Files go on at once** after Resume or a break. Nothing waits for Bluetooth any more, and a file you paused stays paused.
- **Honest speed tests:** the result is what Auto really uses, and each route says how long a 1 GB file takes.
- **Wi-Fi Direct before the hotspot** between two phones. With a PC, the hotspot comes right after the router, so the PC keeps its internet.
- **The device that's busy with you stands first and glows,** in the colour of the route it uses.
- **A new icon,** on Android and Windows.

*Routes*
- Fixed: Velox offered the hotspot because its number was higher, without looking at who loses the internet. It's only offered now when it saves at least 30 seconds and a quarter of the time.
- Home is the router a phone came from, not just any Wi-Fi. If Android picks another network, Velox says so and offers one tap back.
- A phone that didn't get into another phone's Wi-Fi Direct group now searches for it first, then joins, and gives up after seconds instead of 14.
- Changing from the hotspot to Wi-Fi Direct lets the file go on over the router meanwhile.
- Velox's self-check never runs in the middle of a route change any more.
- With a PC, a hotspot that doesn't come up is tried once per file, not three times: every try slowed the running file down.

*Speed tests*
- A host that needs your tap no longer decides the result. It stands below, "only with a tap".
- Between two phones you join the same link only once, which saves about a minute and two taps.
- The route Auto takes says "Auto's pick" when another one is faster but takes somebody off the internet.

*Bluetooth*
- With Bluetooth off, a card offers to turn it on, and "Velox works better with Bluetooth" glows until it's on. Cancel makes the card go away. Nothing waits for it.

*Logs*
- Log files say what's in them: `03.32.27.Dec-Eyad.RM11+P30.Pro-1.test+6.files-Velox.0.2.5.2.txt`.
- Fixed: Google Files didn't show a saved log until the phone was restarted.
- Pause and Resume stand in the log, with the device where they were pressed.

*Small things*
- Fixed: the line in the chat was violet for every route. It has its route's colour now.

*Thanks* to the independent reviewer, who reads logs at three in the morning and always finds the line that matters.

**From 0.2.5.1** (all in here): both sides accept each other before anything starts, "Forget" tells the other device, and leaving a chat closes its fast link on both.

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
