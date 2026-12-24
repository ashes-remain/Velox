**Velox 0.2.3 beta: the file always gets there, and joining a hotspot in one tap**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and open it (SmartScreen: "More info" → "Run anyway"). It closes an older Velox by itself.
- Update every device: most of this needs 0.2.3 on both sides.

**Done (in this build)**

*The file comes first*
- A file starts over the router at once. From 200 MB on, Velox sets the faster link up next to it and moves over when it's ready, without stopping the file. It asks first if that would take a device offline.
- A route you picked that doesn't work never stops the file: two tries, then the fastest other route, then the router. The card says what happened, with [Try again].
- A dropped connection goes on by itself where it stopped.
- If the new link is slower than the router was, the file goes back, and Velox remembers it for a day.

*Joining a hotspot (phone)*
- Android is asked to join at once, also when the network isn't in its list yet. After 5 seconds one message fills the screen: the name, the password, and one button that copies the password and opens your phone's own Wi-Fi settings.
- The phone's Wi-Fi searches properly now: Velox lets go of its Wi-Fi lock before every join.
- Wi-Fi Direct that doesn't connect is joined as ordinary Wi-Fi: the second way in.
- "Waiting for … to join" goes away when it's over.

*PC to PC*
- Fixed: real files over the hotspot failed although the test worked.
- Both PCs can host. Picking Router acts at once on both.
- Opening and closing the hotspot can't overlap any more. 5 GHz first.
- Bluetooth no longer restarts its signal with every change of network.

*Links close when they're done*
- Every fast link closes 5 minutes after the last file or message. Picking files holds the clock.
- Router can always be picked, also with a phone on the PC's hotspot.

*Speed and tests*
- Two Android devices on one router talk to each other directly (TDLS) as soon as the chat is open. With a PC, the test finds out whether it works.
- A test you start tries every route and every host, and ignores old results. It's shorter, and says how long is left.
- New result card: a bar for each direction, who hosts, what failed and why, and "Compare with the last test". Older tests shrink to a small bubble. Its ⋮ has the logs of exactly that test.
- Fixed: slow results read too high, because every stream had its own clock.

*Everything else*
- "Send to": Android's Share menu and "Send with Velox" in Windows' right-click menu. Pick the device, see its routes with their last speeds, send.
- The faster-route question shows in both chats. Notifications that need an answer make a sound; the rest stay silent.
- Updates: checked before they open (signature on the phone, GitHub's SHA-256 on the PC), a progress bar, and never downloaded twice.
- ⋮ on every message, and copying part of a message with a finger on the PC. Several lines stay several lines when pasted.
- The device list shows files and messages only. A running test fills the row.
- Quit on the PC during a transfer asks: [Finish, then quit] [Quit now].
- Firewall: the missing rule is asked for once per version, not once ever.

*Thanks to the independent reviewer*, who specializes in asking what happens when the thing that should work doesn't.

**Planned (next builds)**
- Encryption, iOS, and the Arabic screens (in the last build before the public release).
- A file manager inside Velox, and Wi-Fi Direct between two PCs.

**Known limitations**
- Android doesn't let an app leave a hotspot you joined by hand: Velox shows a line with [Open Wi-Fi] instead.
- Files shared from another app can only be read while Velox stays open. To continue one after a restart, share it again.
- "Send with Velox" is under "Show more options" on Windows 11.
- A PC without a cable is offline while it uses Wi-Fi Direct.
- The Dell AIO (Intel AC 8260) may host its hotspot on 2.4 GHz only, because Windows refuses 5 GHz there.
- After a swipe-away or Quit, other devices can't reach the phone until you open Velox again.
