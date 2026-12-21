**Velox 0.1.24 beta: the new speed panel**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway"). Each `.exe` also carries the Android app.

**Done (in this build)**
- **A new speed panel**, on the PC and the phone: each route is a coloured capsule with its icon (**Router teal, Wi-Fi Direct violet, Hotspot deep orange**), with **a bar per direction** ("PC → RM11", "RM11 → PC", device icons and names) and one **FASTEST** in yellow.
- **Live during a test:** done routes get a ✓, the running one shows "measuring…" with **its own lines under it**, the next one waits dimmed. When the test ends, the lines fold away into three clean rows; **Show what happened** brings them back.
- **The full log** is folded away under "Show the full log", **each line in its route's colour**. No stream counts on screen anymore (the debug log keeps them for troubleshooting).
- **Choose what "fastest" means** (Settings ▸ Speed tests): **Most stable** (default), **Average**, or **Highest speed**. It decides FASTEST **and** Auto's choice, and the other device follows your choice.
- **Hotspot joining: Save first.** Android's "Save this network?" shows first, every time (Android 11+, Velox on screen): tap Save and it joins at once. No answer in 10 s, or Cancel: the automatic way, then the Wi-Fi pop-up.
- **Honest names:** "Router (RM11's hotspot)" when the network is the phone's own hotspot. An All routes test is labelled "All routes".
- **The version shows in the header**: "0.1.24 beta".
- **Copied logs** tag lines `[Router]`, `[Direct]`, `[Hotspot]`.

**Planned (not built yet)**
- Updates in one tap: check on every start, ask, download once, open the installer; the PC swaps its exe and restarts.
- "Keep Velox on this PC": a copy in a safe folder, with Start menu and desktop shortcuts.
- A **[Keep internet]** button; cable and Bluetooth at once; resuming a dropped transfer where it stopped.
- Speeds by direction between two phones (they show one figure for both for now).

**Known limitations**
- If Android answers "already saved" and doesn't join by itself, you tap the network once in the Wi-Fi pop-up (no password).
- Routes measured before 0.1.23 show one figure for both directions until the next test.

**Test checklist**
1. **All routes** with the SuperX: watch the panel live (✓, measuring…, next), then the three rows with bars per direction and one FASTEST.
2. **Show what happened** / **Show the full log**: lines in teal, violet, orange.
3. **Settings ▸ Speed tests:** switch to Average on the PC. The phone says "Fastest route now means: Average · set on …", and both panels agree.
4. **Hotspot test from the phone** with Velox open: "Save this network?" first. Tap Save, then send me "Both logs: latest test".
5. The header shows **0.1.24 beta** on both.
