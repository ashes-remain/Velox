**Velox 0.1.23 beta: hotspots that join, speeds by direction, and cleaner logs**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway"). Each `.exe` also carries the Android app.

**Done (in this build)**
- **Joining the PC hotspot on stubborn phones** (like the RM11): a timeout now counts as a failure. After 2, the phone skips Android's join screen and shows **"Save this network?"** (one tap, no password, once per PC), then the Wi-Fi pop-up if Android doesn't join by itself. The password card shows in tests too.
- **Checks who answers:** when Android hides the network's name, the phone asks the PC on 192.168.137.1 who it is. Another PC's hotspot is never used.
- **No needless hotspot restarts:** a hotspot you turned on is restarted only if the phone really sees 2.4 GHz. A failed 5 GHz start is remembered for a week on that PC and router.
- **Faster tests:** no 6 s scan wait when Android refuses scans, no warm-up second when the link answers at once, the phone's band is asked once per test, and a line says what's being measured.
- **Speeds by direction:** Auto picks by the direction of the transfer, using the average of the last 3 results. The Speed panel shows both directions on their own line (the overlap is fixed). A one-route test never says "fastest".
- **Logs:** every test starts with a numbered divider (`━━━ Test 4 · 04:35 · Hotspot only ━━━`), the newest is marked, and More ▸ **Both logs: latest test** sends just that one.
- **Your phone's own hotspot:** a PC connected to it shows "RM11's hotspot" instead of "Router", stays on it, and doesn't stack the PC hotspot on top. On 2.4 GHz it says so. A one-time tip for Wi-Fi-only PCs.
- **Clear chat** is a red bin next to the route picker (hover on the PC, long-press on the phone). Every menu and tooltip on the PC is dark now (no more blank white box).
- **Updates without the Releases page:** an older phone gets the app from the newer device in one tap. The "is out" bars download the file itself (the APK into Download/Velox; the PC's exe into Downloads\Velox).

**Planned (not built yet)**
- A **[Keep internet]** button on the "this PC is offline" line.
- Sending over the cable **and** Bluetooth at once; resuming a dropped transfer where it stopped.
- "Always do this" with remembered choices; old devices folded away.
- Speeds by direction between two phones (this build: PC ↔ phone).
- Encryption, with a QR in Velox's own camera as the trust check.

**Known limitations**
- "Save this network?" needs Android 11+ and Velox on screen; otherwise the pop-up and password card show.
- Directions start from new results: older records show one number until the next test.
- The phone's hotspot band is in the phone's own settings; Velox can't change it.

**Test checklist**
1. **RM11 + SuperX hotspot:** Test → Hotspot twice. The 2nd time (or 1st, if it already failed twice) "Save this network?" shows; tap Save. Next time it joins by itself.
2. **Hotspot already on at 5 GHz** with the RM11 on it: Test → Hotspot. No restart; the log says "the phone sees 5 GHz".
3. **Speed panel:** after All routes, each route shows "PC → RM11 · RM11 → PC".
4. **Logs:** run two tests, then More ▸ Both logs: latest test. Only the newest test, with its divider.
5. **Phone hotspot:** SuperX on the RM11's 5 GHz hotspot. The device line says "RM11's hotspot"; All routes skips the PC hotspot.
6. **Update:** on an older phone, tap the yellow bar: the app arrives from the PC.
7. **Red bin** on both; right-click menus on the PC are dark.
