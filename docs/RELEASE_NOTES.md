**Velox 0.2.5 beta: only fixes. A file always arrives, never waits, and takes the fast way**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and open it (SmartScreen: "More info" → "Run anyway"). It closes an older Velox by itself.
- **Update every device.** With 0.2.4 on the other side everything still works, but a file stops for a moment when it changes the route.
- **Android 9 and 10:** "Update now" doesn't work in 0.2.4 and older. Open the `.apk` from this page once, or let another phone send it.

**Done (in this build)**

*Files that never arrived or stood still*
- Fixed: several files in one transfer, broken off twice, never arrived. Velox forgot which ones were finished.
- Fixed: a file stuck on a dead connection for minutes. Nothing goes through for a few seconds? The connection is closed and the file goes on over whatever works.
- Fixed: a file that waited for a router that wasn't there. Velox now tries every way, at once and every 10 seconds, and says on the card what it's doing.
- Parts already received are never thrown away because of a broken link.
- "Continue?" is only asked when it doesn't go on by itself.
- Time and speed on the card count the whole way, breaks included.

*The fast way, from the start*
- Two phones and a big file: it runs over the router from the first second while Wi-Fi Direct is set up beside it. Then it changes over **without stopping**. If Wi-Fi Direct fails, nothing is lost.
- Auto takes the fastest way that costs nobody the internet, right away. A faster one with a price is only a question on top.
- With a PC on Wi-Fi the question comes within 5 seconds. "Stay on the router" counts until you leave the chat.
- Once on Wi-Fi Direct a file stays there.
- One failed try no longer blocks a route for a day: 10 minutes, and any success lifts it.
- The phone that can be joined without a tap hosts first. Setting up a faster link never takes a phone off the router its file is using.

*Joining and coming home*
- The join message now fills the screen on **both** devices, and everything behind Android's own window goes out of focus too.
- Velox doesn't take its request back any more while Android is already joining.
- A phone that doesn't find home: the line is in the chat and over the speed test too, on both phones, and Android's small Wi-Fi window opens by itself.
- Messages go over Bluetooth after 2 seconds instead of up to 25 when Wi-Fi is off.
- When Android keeps Velox off the network in the background, Velox says that instead of blaming your router.

*Speed tests*
- The PC's panel scrolls as a whole, is wider, and shows ticks, times and route colours like the phone's.
- No "up" and "down" any more: the devices' names instead, on both.
- Leaving the chat doesn't cut a test, and a file for a third device waits until it's over.
- The PC's hotspot waits for 5 GHz instead of falling to 2.4 GHz right after Wi-Fi Direct.

*The rest*
- Fixed: "Update now" on Android 9 and 10.
- Fixed: the ⋮ was missing on longer messages.
- Fixed: the Folder button opened the wrong place. If your files app can't open folders, Velox says where the file is.
- "Send to": the connected device stands first and is chosen already, and no question about the chat before it.
- "Both logs: last hour" takes the place of "new since last time".
- Battery: the Wi-Fi lock is only held for real work or an open link, not for being on screen, and the battery log counts right while the phone sleeps.

*Thanks to the independent reviewer*, who specializes in asking what happens when the thing that should work doesn't.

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
