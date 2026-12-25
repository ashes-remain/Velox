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

## 2. Send to several devices at once (owner's idea, 25 Dec 13:53; was "v0.3" in LATER.md)
In "Send to" (phone and PC) every device gets a tick box, and there's "Select all".
- **Two or more ticked: everything goes over the router** (owner). The route rows disappear, one line says "All of them go over the router". One ticked: as now, with its routes.

Already there: each device has its own queue and its own sending thread, on both sides, so files to different devices run side by side. Not tried with several real devices yet.

To do besides the boxes:
- These files are pinned to the router: Auto's look after 5 s, the offers, the "slow router" line and kept routes don't touch them, and the devices' own picks aren't changed by it.
- No link over Bluetooth for them (`autoConnect`): that would set up a fast link with one of them in the middle.
- A fast link that's open closes first, as in section 1; with a file on its way it closes after that file.
- Streams are shared out (8 for one device today), so five devices don't mean 40 streams.

Proposed details:
- "Select all" ticks the devices that are on the router now. Offline ones can be ticked by hand and get the file when they're back. One that's only near over Bluetooth says "not on the router" and isn't ticked by it.
- After Send with several devices: the home screen, where each device's row shows its own progress, instead of one of the chats.
- All start together. The router's speed is shared between them, so a slow device takes air from the others.

**Agreed (owner, 25 Dec 13:55): in small steps, like encryption.** The router is the only case for now; first see how it works, then decide about other routes, "if that's even possible".
- **Step 1 (0.2.5):** tick boxes, Select all, router only. Try it with 2 devices, then with all of them; write down the speed of each and of all together, and whether any file stops.
- **Step 2 (only if step 1 holds):** what step 1 showed: sharing out streams, the order, a slow device among fast ones.
- **Step 3 (open, maybe never):** one hotspot or one Wi-Fi Direct group with several devices in it. Possible in principle: a hotspot takes several devices (Windows' own up to 8), a Wi-Fi Direct group can too, but how many differs per phone. Against it: Velox's links are built for a pair today (one link, one visit, one pick), every device has to join and some need a tap, some lose their internet, and all share the host's Wi-Fi. Worth it mainly where there's no router or a slow one.

## 3. MUST FIX: Android 9 and 10 can't update from inside Velox (P30 Pro, 25 Dec 14:51)
"Couldn't download it (it isn't signed with Velox's own key)" for the genuine 0.2.4. The published 0.2.2, 0.2.3 and 0.2.4 all have the same certificate (SHA-256 939362b9…).
- **Cause (proven on virtual phones):** asked about an app *file* with `GET_SIGNING_CERTIFICATES` only, Android 9 and 10 give back nothing (`signingInfo=null`). Android 13 answers. Android 11 couldn't be checked. Velox took "no answer" for "wrong key".
- **Fix:** ask with `GET_SIGNING_CERTIFICATES | GET_SIGNATURES`: the right certificate came back on 9, 10 and 13. `Logs.wrongWith` (one line), and `certs` falls back to `signatures`.
- **Wording:** no answer and a wrong key are two things. "Couldn't download it" is wrong too: it was downloaded and matched GitHub's checksum. Say what failed, and offer [Open the page].
- The same check runs before installing a Velox another phone sent, so that way fails on these phones too.
- 0.2.3 **and 0.2.4** have it: Android 9/10 phones need the browser once more to get 0.2.5.
- Add to the run-through: "Update now" on a virtual Android 10.
