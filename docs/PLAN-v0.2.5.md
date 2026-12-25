# Velox 0.2.5: plan

**Status:** notes only, nothing is built until the owner says "build".

## 1. Sharing while a chat is open (owner's rule, 25 Dec 13:50)
Velox minimised with a chat open on a fast link, then a file shared to Velox from a file manager (Android's Share, Windows' right-click):
- **The list of devices opening isn't leaving.** The link stays as it is until a device is chosen.
- **Closing the list without sending:** back in the same chat, link untouched.
- **The same device:** no disconnecting, no reconnecting. The file goes straight over the open link.
- **Another device, then Send:** that is leaving. The old link closes, home to the router, then the new device. If a file is still running with the old device, it finishes first and the new one starts over the router.

**What 0.2.4 does (read in the code, not tried on devices):** the first three are right on both. The fourth isn't:
- Send to another device first shows "Leave …? [Send another file] [Disconnect]", although choosing the device already was the answer. `Visit.only` closes the old link anyway, whatever is tapped, and "Send another file" would open the picker of the chat that was just closed.
- Fix: coming from "Send to", go to the new chat without the question. Phone: `SendTo(onSent)` → `leaveTo` instead of `go` (Ui.kt). PC: the `open` callback of `SendToWindow` (right-click and "Send it…") → `Visit.Left(from)` and select, without `Visit.Asks`.
- Check with it: a route picked in the chat without a link yet, then Share → close the list: the chat is drawn again and `Visit.entered` puts the pick back to Auto. It must not count as a new visit.
- Check with it: Android throws Velox's screen away while the file manager is in front (`screen` is only `remember`ed): Velox then opens on the home screen with the link still up and no chat it belongs to.

**Decided (owner, 25 Dec 13:52: "The one with the open connection right now has the priority"):** the device with an open fast link stands first in the "Send to" list, already chosen, with "Connected · Wi-Fi Direct" (or Hotspot) under its name. No fast link open: the device whose chat is open. Neither: the list as now, nothing chosen. Only the yellow button sends, and tapping another device changes the choice. The same on the phone and the PC.
