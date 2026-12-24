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

## 3. SuperX ↔ Dell, first real files on 0.2.3 (user, 24 Dec 07:29-07:32, both logs)

| File | Speed | Test 14 said | Of the test |
|---|---|---|---|
| SuperX → Dell, 1.83 GB | 43.4 MB/s | 53.7 | 81 % |
| Dell → SuperX, 2.23 GB | 33.7 MB/s | 35.3 | 95 % |

**Passed, at the first try (0.2.2 needed six tries and two restarts):** Hotspot picked on the SuperX, the link up after 4.5 s, one file each way over the same open link, the Dell's address in the log. Also passed: the PC update (old downloads deleted on both), one Velox taking over from the other, no "didn't answer a quick check" lines, no "aborted I/O" lines, and **the Dell's Bluetooth beacon started at once and stayed on** through every network change (0.2.2: minutes of "Waiting").
- **What holds real files back (v0.2.3, section 27) between these PCs: the air, not the disks.** The new 10-second lines say 90-100 % of the time was spent waiting for the network, 0-13 % for the disk. The Dell's own link rate fell from 81 to 73 MB/s during the first file. One dip to 20 MB/s for about 10 s in the second, both PCs saw it, no cause in the log. Nothing to fix in the disk part from this; look at the Red Magic's lines next, that pair had the bigger gap (106 against 68).
- **Going home took the Dell 12.7 s after picking Router** (07:32:30.1 to 07:32:42.7); target under 3 s, and 1.0-1.5 s in every other case so far. Cause in the code: `Wlan.Leave` asks Windows once to connect to the home network, then waits 10 s before it asks again. The first request had no effect, the second worked in about 2.6 s. Fix: look after 2-3 s whether Windows is connecting at all, ask again if not; log which try worked.
- **"The copy doesn't work" (user, 07:33; video 07:42): SOLVED, it's the paste.** Copying is fine: the video shows "Both logs copied", and every copy button passed on a clean Windows. But he pastes into **Velox's own message box**, to send the log to the Red Magic's chat, and only the first line arrives: "===== SuperX =====". Cause: the box is a one-line `TextBox` (no `AcceptsReturn`), and Windows cuts a paste into such a box at the first line break, without a word. Every multi-line message from a PC was cut like this, in every version so far. The phone's box is fine.
  - Minimum: a box for several lines that grows to about 5, then scrolls. Enter sends, Shift+Enter makes a new line (the keys have to be read before the box gets them: `PreviewKeyDown`).
  - Bigger picture: (a) what he really wants is the log on the phone, so a third button beside [Copy again] [Show the file]: **[Send it…]**, which opens "Send to" with the file. (b) Ctrl+V of a picture or of files copied in Explorer sends them. The minimum alone still means copy, switch chat, paste, send, and a 73 KB message in the chat.
- Seen in the same video:
  - **"Paste" can't be read in the message box's right-click menu (user, photo 07:45): white letters on a white menu.** The menu is Windows' own white one, but its text takes Velox's light colour. Cut and Copy show only because they're off (nothing selected), and Windows draws those in grey. Fix: Velox's black menu here too, for every text box (rename, settings, "Send to"). To check: Cut, Copy and Paste readable both when on and when off.
  - Confirmed by the user (07:45): pasting into a text document gives the whole log, so only Velox's box cuts it.
  - The speed panel still shows a "Wi-Fi Direct: Didn't work: didn't work last time" row for two PCs, from an old record. Leave it out (v0.2.3, section 18).
  - Names in the speed panel are cut ("Dell A", "Supe") with room left below: give each direction its own line, like on the card.
- Both Wi-Fi cards say they can host Wi-Fi Direct on 5 GHz ("P2P GO on 5 GHz: Supported"), the Dell's too: good news for real Wi-Fi Direct between two PCs (LATER.md). The SuperX's card can't hold a second Wi-Fi connection ("Secondary STAs: 0"), so a PC without a cable does have to leave its router to join.
- Cosmetic: "this PC: Wi-Fi on Velox · Velox-SuperX_HS" shows the profile's name instead of the network's.
