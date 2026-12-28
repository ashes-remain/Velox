**Velox 0.2.5.3 beta: fast from the first file, and results that say who hosts**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and open it (SmartScreen: "More info" → "Run anyway"). It closes an older Velox by itself, moves to its own place, and you can delete the download right away.
- Update every device, so both sides follow the same rules.

**Done (in this build)**

- **The first file is fast too.** When a file moves from the router to a faster link, what was still waiting at the router is dropped and sent over the new link. Before, it went on in the same air and slowed the new link to a third.
- **Pause stops at once.** Before, up to 70 MB still went out after it.
- **Speed test results say who hosts:** one row for every link that was really measured, with what it costs ("no tap", "needs a tap", "leaves the router").
- **New colours for the three routes:** Router yellow, Wi-Fi Direct violet, Hotspot bright orange. A file's bar wears the colour of the way it goes. The order is the same everywhere: Router, Wi-Fi Direct, Hotspot.
- **On Windows, Velox never runs from Downloads,** not even the first time.

*Routes*
- Fixed: a phone gave up on another phone's Wi-Fi Direct group one moment too early, and asked for a tap. It searches properly now, and tries the quiet way once more before it asks.
- Fixed: Velox closed the only link that worked, because it heard the other device over a router that passes nothing else. Now a real call has to get through first.
- A router that's known to keep two devices apart isn't waited for. The file's card has a "Turn on Bluetooth" button.
- For a running file, ways that need a tap are left out, and the second try comes at once.

*Speeds*
- A test goes on until two rounds agree (four at most), and leaves out the first second of each.
- One burst no longer decides what the router can do. After a change of route, every route gets its own speed.
- A test that reaches its 10-minute limit shows what it measured.
- "Nearly done" only when the bar is nearly full.

*Bluetooth*
- Switching it on is noticed at once. Fixed: after switching it off and on, the search could fail every 10 seconds for good.
- Fixed: two Bluetooth calls to the same phone at once tripped over each other, and a file waited three minutes.
- On the home screen it searches harder for two minutes, and a device doesn't vanish right after a message.

*Small things*
- "Leave …?" closes by itself when the link is already gone.
- On a touch screen, the long log on Windows scrolls with a finger.

*Thanks* to the independent reviewer, who reads logs at three in the morning and always finds the line that matters.

**From 0.2.5.2** (all in here): files go on at once after a break, the busy device stands first and glows, the Bluetooth hint, logs with speaking names, and the new icon.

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
