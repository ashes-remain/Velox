**Velox 0.2.4 beta: Auto in four steps, a link that ends with its chat, and a new device asks first**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and open it (SmartScreen: "More info" → "Run anyway"). It closes an older Velox by itself and makes one shortcut on the desktop and one in the Start menu.
- **Update every device.** An older Velox still works over the router, but gets no password over Bluetooth any more.
- Phones have a new Wi-Fi Direct name and password after this update, so a device may have to join once more.

**Done (in this build)**

*Files that got stuck*
- Fixed: a file whose connection broke without a goodbye was offered again and ignored, and both devices waited for each other. Now the new offer ends the old attempt and only the missing pieces are sent.
- Fixed: a phone that left another phone's hotspot didn't come home to the router, because Velox still held on to the old network.
- Fixed: a file that went over mobile data instead of the link, a phone that talked to itself, two setups at once, an older pick that won over a newer one.
- After a crash or an empty battery the next start closes what was left open and goes home first.

*Auto, in four steps*
- 1. Start now, on the open link or the router. 2. The fastest route is known? Take it right away. Not known? Look for 5 seconds. 3. It costs nobody anything: do it. It costs somebody the internet: ask. 4. Anything goes wrong: back to the router, and the file goes on.
- The question is a line on the file's card with [Always] [Only this file] [Stay on the router]. The file never waits for the answer.
- A real file's speed counts more than a test's. A slow memory card doesn't count as a slow route any more, and the card says so.
- Less than 15 % apart is "about the same": Velox takes the way that needs no tap and costs no internet.

*A fast link lives as long as its chat*
- Leaving a chat on a fast link asks once: [Send another file] [Disconnect]. Then the link closes and both devices are back on the router. A file on its way is never cut.
- Every visit starts on Auto. "Keep for this device" in the route menu keeps a route for good.
- You picked the router and it's slow? One quiet line offers the faster way. Velox never moves you off your pick by itself, unless the router doesn't answer at all.

*A new device asks first, once*
- "… wants to connect" [Accept] [Not now] [Block], with the same six digits on both screens. Devices you already know aren't asked about.
- Every device has its own key, so a copied name isn't enough. Wi-Fi passwords and everything over Bluetooth are locked.
- "Forget this device" and "Block" take it back.

*Tests*
- About half as long. Tests take one round, and a second one only where it decides something.
- Both ways of hosting are tried fairly, and "Skip" goes on to the next one.

*The rest*
- ⋮ in every chat: Logs, Clear preferences, Forget this device, Clear chat. Four log entries, with only the lines of these two devices.
- Messages go over Bluetooth when there's no router, without any link. Long ones open and close with one tap.
- On the PC: several lines in the message box, pasting files and pictures, the join message as on the phone, [Send it…] for logs.
- A phone that joined by hand comes back to Velox by itself.
- When the router lets two devices hear but not reach each other, Velox says so and goes round it.
- An `.apk` opened from a chat goes on by itself after you allowed installing.

*Thanks to the independent reviewer*, who specializes in asking what happens when the thing that should work doesn't.

**Planned (next builds)**
- Encryption of the files themselves, iOS, and the Arabic screens (in the last build before the public release).
- A file manager inside Velox, and Wi-Fi Direct between two PCs.

**Known limitations**
- Files and chat messages over Wi-Fi aren't encrypted by Velox yet. Use networks you trust.
- Android doesn't let an app leave a hotspot you joined by hand: Velox shows a line with [Open Wi-Fi] instead.
- Files shared from another app can only be read while Velox stays open. To continue one after a restart, share it again.
- "Send with Velox" is under "Show more options" on Windows 11.
- A PC without a cable is offline while it uses Wi-Fi Direct.
- After a swipe-away or Quit, other devices can't reach the phone until you open Velox again.
