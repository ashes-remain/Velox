**Velox 0.1.11 beta: you'll know when something happens**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway").

**What changed**
- **MB/s everywhere**: transfer cards, speed tests, the test log, results and the debug log. Wi-Fi link rates show as "link up to … MB/s". No more megabits.
- **Badges**: a device that sent you something gets a yellow circle with a black count, and its name and last line turn bold until you open the chat. Red when a transfer stopped. Phone and PC.
- **PC taskbar** (never a sound):
  - A file starting to arrive: a couple of flashes, then back to normal.
  - Delivered, or a message: one flash, then the button stays orange, with the count on the icon.
  - A transfer stopped: the button turns red.
  - While sending or receiving: a green progress bar fills the Velox button (yellow when paused).
  - Hover the Velox button: Pause / Resume all.
  - A silent Windows notification for each; clicking it opens that chat.
- **Phones**: a silent notification for each arrival (red-tinted when a transfer stopped), and a live progress notification with Pause / Resume. On Android 16 it may show as a chip in the status bar.
- **Copy**: click a message on the PC (or right-click) → Copy. On phones, long-press. Card names can be copied too.
- **Dark window frame** on the PC (Windows 10 and 11). On Windows 11 the title bar matches Velox's own dark color.
- **Fixed**: with a PC on a cable, Wi-Fi Direct now really carries the files. Before, it said "via Wi-Fi Direct" while the bytes crawled through the cable at ~12 MB/s.
- A PC on the router by both cable and Wi-Fi uses the faster one. The test says which, and flags a slow 100 Mbps cable.
- The PC turns its Wi-Fi radio on by itself before starting its hotspot (no more "WiFiDeviceOff").
- If a phone needs to join a network while Velox is in the background, it pops up "Tap to connect". Android only shows its join prompt to the app on screen.
- A Wi-Fi Direct group left on another channel than the router's is made again on the router's channel when nobody is using it. The debug log says what Android did.

**Test checklist**
1. All-in-one PC (cable) ↔ Red Magic: send a big file on Wi-Fi Direct. The header should show a Wi-Fi Direct address (not 192.168.1.x), at ~45 MB/s.
2. With Velox minimised on the PC, send a message, then a file. Check the flash, orange, count and notification. Open the chat: all cleared.
3. Stop a transfer halfway: red button and red badge.
4. Hover the Velox taskbar button during a transfer: Pause all, then Resume all.
5. Click a message on the PC → Copy. Long-press one on a phone.
6. OnePlus in the background, test from the Red Magic: "Tap to connect" pops up on the OnePlus.
7. Anything odd: More → Copy debug log, and paste it.
