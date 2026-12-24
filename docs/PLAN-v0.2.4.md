# Velox v0.2.4: notes for the next build

The single source for v0.2.4. Started 24 Dec 2026 while testing v0.2.3-beta. **Status:** notes only, nothing is built until the owner says "build". Rhythm agreed 24 Dec, 07:16: one build a day, two at most, tested through the day in between.

## 1. First things on 0.2.3 (user, 24 Dec 07:19)
Passed: updating the phone (downloaded once, still there after allowing installs), the offer to delete old downloads, the note about saved hotspots, and **the Wi-Fi button opens the phone's usual Wi-Fi page** (the join message uses the same function).
- Still to test: 0.2.3's own updater. This update was run by 0.2.2's.

## 2. SuperX ↔ Dell, no cable, test 14, all routes (user, 24 Dec 07:23, both logs), 1 min 29 s

| Route | SuperX → Dell | Dell → SuperX | Note |
|---|---|---|---|
| Router | 23.0 MB/s | 22.6 MB/s | as always on this router with PCs |
| Hotspot, SuperX hosts | **53.7** | 35.3 | channel 36, the router's own; the Dell joined in 2.0 s |
| Hotspot, Dell hosts | 23.3 | 19.2 | channel 157 while its one radio stays on the router's 36; the SuperX joined in 11.4 s |

Passed: both PCs hosted, both joins worked at the first try, both logs show a real address (it was empty in 0.2.2), both went home by themselves (1-1.3 s), both hotspots closed with their address gone and the name put back, no overlap. The same numbers on both PCs.
- **BUG: the Dell didn't ask for 5 GHz** ("5 GHz failed here lately: starting with the band on Any"). A test must ignore old failures (v0.2.3, section 3). `Hotspot.Failed5Lately` looks at `Race.Running`, which is only true on the PC that runs the test, not on the one that helps. Minimum: `PcPc.OnHost` with `test` sets a flag that counts too. Bigger picture: one "a test is going on with this device" for both sides, used by every place that skips something because of an old result.
- Windows picked 5 GHz by itself all the same (157), so "the Dell only does 2.4 GHz" in the release notes isn't always true.
- The Dell as host is slow because its radio jumps between 157 and 36, not because of 5 GHz as such. Windows gives an app no way to choose the channel. See the next point.
- **MUST, found in the code: a real file doesn't use the better host.** The test finds "SuperX hosts" and shows it, but `RouteSwitch.SetUp` always calls `PcPc.Up`, so the PC that sets the link up hosts it itself. A file Dell → SuperX would run over the Dell's hotspot (19.2 MB/s, less than the router) instead of the SuperX's (35.3). `pchs_host` without `test` (asking the other PC to host for a file) exists on the receiving side, and nothing ever sends it.
  - Minimum: keep the best host of the last test per pair, and ask that PC to host with `pchs_host`.
  - Bigger picture: also use it as the second way when a PC's own hotspot doesn't start (v0.2.3, section 21, step 2: "the other PC hosting"), and with no test yet let the PC on Wi-Fi 6 host. The minimum alone still fails when the better host can't start.
  - Until then: pick Hotspot **on the SuperX**. The Dell joins it, and files both ways use that link while it's open.
- The 11.4 s join isn't explained by the log. Log two times apart: until the PC is on the network, and from there until it has an address.
- Cosmetic: "its test ended" is written twice.
- **Not tested yet: a real file between them.** In 0.2.2 the test worked too and the files didn't (v0.2.3, section 18).
