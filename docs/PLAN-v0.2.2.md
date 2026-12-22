# Velox v0.2.2: notes for the next build

The single source for v0.2.2. Anything decided in chat goes here; if a note and this file disagree, this file wins.
Started 23 Dec 2026 while testing v0.2.1-beta. **Status:** notes only. Building starts when the owner says "build".

Carried over from v0.2.1 (not built there): the pre-test question for a PC without a cable, the 10-minute idle revert to the router, the once-per-device saved-network cleanup, numbered mirrored lines.

---

## 1. The home screen keeps itself up to date
- Seen (v0.2.1): this device was off the router, then joined it again. The other device's home screen didn't show it as "on the router" until the user opened its chat and came back out.
- Fix: while the home screen is on screen, Velox checks every device about every 5 s (a discovery ping, plus a quick check of each device's link) and redraws the rows when anything changes: online / Bluetooth only / offline, and the route icon (router, Wi-Fi Direct, hotspot).
- A device coming back on the router says so straight away. The other side announces itself when its Wi-Fi network changes, so the change doesn't wait for the next check.
- Only while the home screen is open: off screen, quiet mode's slower rhythm stays (battery, section 10 of v0.2.1).
- Same on the PC's device list.
