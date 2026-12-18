**Velox 0.1.13 beta: clean tests, open links, one truth**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway"). The first start asks once for admin permission to add one firewall rule for all Velox versions.

**Reliability**
- Tests started from the phone work again: the phone follows the PC it asked to run the test (it turned the PC down before).
- Every test starts clean on both devices: open links, leftover hotspot connections and unused groups are closed first ("Closed leftovers: …").
- No route changes while a test runs, on either device.
- A short gap no longer sends the test into Bluetooth mode (waits up to 10 s for the router).
- A warm-up second before measuring, and 8 streams measured again at the end of deep tests.

**Hotspot**
- An empty scan never blocks the join, and the log says why the scan came back empty (Android rationing scans, Location off, old results).
- If the hotspot connection gets an address but carries nothing, Velox tries a second way.
- Joining by hand opens Android's small Wi-Fi panel (it always sees fresh networks).
- A warning when your own Windows Mobile Hotspot is on 2.4 GHz, or is on during a Wi-Fi Direct test.

**Links**
- Like Feem and SHAREit: an open fast link stays open while Velox runs, and every transfer uses it, any size. A bar under the chat header shows it, with **Back to router**. Closing Velox closes the links.

**Results**
- The results stay in the chat as a card on both devices; tap or click it for the whole log.
- One table on both devices: the latest result per route, with its age. Both always show the same "best".
- "Instant" instead of "0.0 MB/s" for tiny files.

**Tools**
- More → **Collect both logs**: both devices' logs in one file (Download/Velox or Downloads\Velox), copied too.
- A banner when the two devices run different Velox versions, and a note when a newer Velox is on GitHub.

**Test checklist**
1. Start a Wi-Fi Direct test from the phone: it runs (no "busy").
2. All routes from the PC: "Closed leftovers" if any, then Router → Wi-Fi Direct → Hotspot. Wi-Fi Direct in the 50s.
3. Send a big file, then a small one: both go over the open link. Press Back to router.
4. The results card in both chats; tap it for the log. The "Latest per route" table matches on both.
5. More → Collect both logs, and send me the file.
