**Velox 0.1.14 beta: no crashes, smarter routes**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway").

**What changed**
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

**Test checklist**
1. RM11: send a folder with Wi-Fi Direct open. If anything goes wrong, Velox stays open: send me **Collect both logs**.
2. RM11 → PC with Auto: Wi-Fi Direct (the hotspot is benched after one failure). Samsung A15 → PC: the hotspot if it's the fastest.
3. Leave a Wi-Fi Direct link idle for 5 minutes, then send again: it's still open.
4. Deep Wi-Fi Direct test: watch the 8 / 16 / 8 / 16 turns and the average line.
