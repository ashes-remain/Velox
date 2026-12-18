**Velox 0.1.14 beta: no crashes, smarter routes**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway").

**Done (in this build)**
- **Crash catcher (phone):** an error in a background job no longer closes Velox; the card says what went wrong. Anything that still crashes is saved and shows up in **Collect both logs** after the next start.
- **Folders:** safer reading; an empty or unreadable folder shows a message.
- **Routes:**
  - The fastest measured route wins (the old "prefer the hotspot" rule is gone); close results go to Wi-Fi Direct.
  - The hotspot has to earn its place per device: after a failed switch it's benched until a test succeeds with it again.
  - A route picked by hand opens Android's Wi-Fi panel when the phone can't see the hotspot (tap it once); Auto never interrupts you.
- **Links:**
  - A fresh link gets 10 s to answer before Velox gives up, and then both devices go back to the router together.
  - Open links are checked every 10 s.
  - A Wi-Fi Direct group no longer closes itself while a PC is using it.
- **Streams:** quick tests always use 8; deep tests alternate 8 and 16 and keep 16 only if it wins clearly (by more than 10%). Old learned counts start over.
- **Notification:** a Velox bolt instead of the upload arrow (arrows only during real transfers).

**Planned (not built yet)**
- Moving a transfer that already fell back to the router onto the fast link once it's ready.
- PC startup cleanup: remove leftover Wi-Fi profiles that Velox made (checked three ways, never yours) and abandoned temporary files.
- Joining Wi-Fi Direct from the PC without a temporary file where Windows allows it.

**Known limitations**
- Some phones (the Redmagic 11 Pro, for example) don't refresh Wi-Fi scans for apps, so they can't join the PC hotspot by themselves. Auto uses Wi-Fi Direct with them; a hotspot picked by hand opens Android's Wi-Fi panel.
- A PC on Wi-Fi only (no cable) is off the router while a Wi-Fi Direct link is open (one adapter, one network). It goes back afterwards.
- If Velox on the PC crashes or is force-closed during a link, an unused Wi-Fi profile can stay behind. Harmless: Windows still returns to your Wi-Fi.
- Wi-Fi Direct is fastest when the router uses a non-radar channel (36–48 or 149+). On 52–144 the phone may not be able to share the router's channel.

**Test checklist**
1. RM11: send a folder with Wi-Fi Direct open. If anything goes wrong, Velox stays open: send me **Collect both logs**.
2. RM11 → PC with Auto: Wi-Fi Direct (the hotspot is benched after one failure). Samsung A15 → PC: the hotspot if it's the fastest.
3. Leave a Wi-Fi Direct link idle for 5 minutes, then send again: it's still open.
4. Deep Wi-Fi Direct test: watch the 8 / 16 / 8 / 16 turns and the average line.
