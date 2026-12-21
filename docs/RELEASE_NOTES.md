**Velox 0.1.25 beta: the fixes from today's tests, and the new look**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway"). Each `.exe` also carries the Android app.

**Done (in this build)**

*Fixes*
- **No more out-of-memory crash when sending.** Android gives each app ~256 MB, whatever the phone's RAM; 16 streams × 8 MB pieces (held twice) used all of it. Pieces are now 1–2 MB, read and written in small slices, inside a ~64 MB budget. If memory still runs low, a stream bows out and the others carry on.
- **Velox picks streams and piece sizes itself.** 8 streams by default; 16 only when both devices have a strong Wi-Fi 6 link (5/6 GHz, ~80 MB/s link or more; a PC on a cable counts) and 16 wins a deep test by more than 5%.
- **A fair stream test:** the first round is "warming up" and isn't counted; then 8 → 16 → 16 → 8, so a slide over time hits both alike.
- **No "Save this network?" for a phone's Wi-Fi Direct group** (only for a PC's hotspot). A saved group made the phone's Wi-Fi jump onto it and fight the real Wi-Fi Direct join. If a phone is already on the other phone's group as normal Wi-Fi, Velox uses that link instead of a second join.
- **Wi-Fi Direct timing:** each way round gets its own time (up to 15 s each, 30 s in all). The host keeps its group open until the other phone reports back. After a failed try Velox waits a moment, and retries the router's channel (36) before taking another one.
- **The real "same router" check:** both phones' addresses on the router itself, not the path the background connection happens to use. The router test measures the router address directly and always says why it's skipped.
- **Every test starts from zero, on both phones,** and so does each route in an All routes test: links, groups and hotspots from before are closed (a picked route too; it's set up again when you send), the connection goes back to the router, then a short pause.

*New look (phone; logo on the PC too)*
- **The fire wallpaper**, toned down to a calm ember glow at home and darker in chats.
- **The new logo:** the V with the red-and-gold "elox".
- **Home:** one plain status line, devices on glass rows with their route tag, and a bottom bar: **Scan code** (camera), **My code**, **Settings**.
- **The speed test pops up from the bottom** at half the screen. Drag it up for the full log, down to shrink or close, or tap the chat to close it. Routes are chips instead of a dropdown.
- **A tidy chat:** files and messages stay; each run of status lines folds into one small line ("… · 9 steps ›"), one live line while something is happening, failures in red. Tap one: the steps in a see-through pop-up; tap outside to close. Same on the PC.
- Settings: the Lab stream and chunk pickers and the "Half-finished files" row are gone (half-files still clean themselves up after 3 days).

**Planned (not built yet)**
- Updates in one tap (check on start, ask, download once, open the installer; the PC swaps its exe).
- "Keep Velox on this PC" with Start menu and desktop shortcuts.
- A [Keep internet] button; cable and Bluetooth at once; resuming a dropped transfer where it stopped.
- Speeds by direction between two phones.
- A sharper, bigger logo file (this one is cut from a small picture).

**Known limitations**
- The same-router check and clean start per route are for phone ↔ phone tests; the PC's own test already starts clean.
- A route you picked by hand is closed during a test and set up again when you send.

**Test checklist**
1. **On the Red Magic, forget DIRECT-vx-SK4D** in Wi-Fi ▸ saved networks first.
2. **Send a big folder** Red Magic → S9 on Wi-Fi Direct: no crash; the log never shows OutOfMemoryError.
3. **Wi-Fi Direct only** test, phone ↔ phone, both ways: it connects, ideally on channel 36; no "Save this network?" for DIRECT-vx-….
4. **Router only** right after a Wi-Fi Direct test: it measures (no "no working route" in 0 s).
5. **All routes** phone ↔ phone: "Closed leftovers" between routes when something was open; the first stream round says "warming up".
6. **Speed test pop-up:** half screen, drag up (full log), drag down, tap outside to close.
7. **Chat:** status lines fold into one; tap → steps pop-up; tap outside closes. On the PC: click → pop-up.
8. **Home:** logo, status line, glass rows with route tags, bottom bar (Scan code opens the camera, My code shows the QR).
