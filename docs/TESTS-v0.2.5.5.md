# Tests for v0.2.5.5 (29 December 2026)
Velox 0.2.5.5 on both devices of a test. Most important first; each one stands alone. After each: the log button in the chat (beside "Speed test"), and the file goes to Pachat.

1. **Red Magic and S9: hotspot, twice.** Pick Hotspot in the chat, wait until it's connected, pick Router, wait until both are back. Then the same once more. Expected: the first time one "Connect", the second time none.
2. **Red Magic and P30 Pro: the same as 1.** Count the taps (test 7 of 0.2.5.4 had five). Expected: the P30 Pro comes back to the router with one tap at most, and Velox is in front again.
3. **Red Magic and S9: test, file, test.** Speed test with all routes, a 2 GB file on Auto, the test once more. Expected: a bar from 0 to 100 % for each route and host on both phones; the file close to its route's number; Auto takes what the sentence says. A yellow mark beside a number: tap it, it says why.
4. **P30 Pro to the Dell, right after the Red Magic was with the Dell.** A big file on Auto. Expected: it moves off the router by itself, without a tap on "Try again".
5. **Do this one first: A15, still on its old version, and the Red Magic on 0.2.5.5** (the old Claude chat's advice). A small file each way, then press Speed test on the Red Magic. Expected: both files arrive; the test says "Update Velox on the other device first" with a button.
6. **The update from another device.** Tap that button. Expected: the file arrives on the A15; opening it there installs 0.2.5.5. After that the A15 is up to date and can be used like the others.
7. **The friend's OnePlus and the Red Magic, hotspot part of a test,** when it's there. Expected: when the OnePlus hosts and its lock can't be opened, the Red Magic is asked once, not again and again, and the other way round is measured.

**For tests 3 and 4:** send from the phone's own storage, not from a memory card. **In a full test:** when it goes from one hotspot to the next, tap Connect within a minute.

What only real devices can show: the taps, the locks, the speeds. The rest ran on two virtual phones and on a real Windows before the release.

## Results
- **5 and 6, A15 and Red Magic (30 December, 02:02): passed.** Files both ways with the old version, the update through Velox, then the full test in 2 min 39 s with every route and host.
- **While the S9 is away:** 7 (friend's phone) and 4 with the A15 in place of the P30 Pro.
- **OPPO Find X9 Pro and Red Magic (30 December, 02:21): the full test passed** (2 min 47 s, up to 113 MB/s). **Open: Wi-Fi Direct broke in the middle of a big file,** the file arrived all the same. See `PLAN-v0.2.6.md`, "After 0.2.5.5", 10.
- **Red Magic and Tab S9 Ultra (30 December, 03:08): the full test ran through (3 min 28 s), but not clean.** Update through Velox and five files worked. Open: Wi-Fi Direct with the Red Magic hosting failed in the test (worked right after it), the shortcut between the two hotspots failed, the tablet's hotspot gave 0.4 MB/s one way, and one place said Wi-Fi Direct while the other said Hotspot. See `PLAN-v0.2.6.md`, "After 0.2.5.5", 13 to 20.
- **OPPO Find X9 Pro and Red Magic, messages during a file (30 December, 03:41 to 03:46): cause found.** Messages change nothing. The Oppo's Wi-Fi Direct group ends by itself after two minutes. See `PLAN-v0.2.6.md`, "After 0.2.5.5", 10.
- **4, with the A15 for the P30 Pro: Red Magic, then A15, to the Dell (30 December, 04:04 to 04:09): passed, but slow.** Both files left the router by themselves, no taps, no mix-up. But only after 55 s and 27 s. The PC still says and shows Wi-Fi Direct in many places. See `PLAN-v0.2.6.md`, "After 0.2.5.5", 21 to 25.
- **1, Red Magic and S9, hotspot twice (30 December, 03:06 to 03:08, seen in the log of that test): passed.** Picked by hand twice, joined both times without a question, the S9 back on the router after 3.8 and 3.9 s. (Between the two came Wi-Fi Direct, not the router.) **Next: 2, with the P30 Pro.**
- **2, Red Magic and P30 Pro (30 December, 04:19 to 04:25): the hotspot by hand passed** (one round), no question, home by itself. **Not passed: the way home after the speed test,** Eyad had to do it by hand. Speeds up to 84 MB/s. See `PLAN-v0.2.6.md`, "After 0.2.5.5", 26 to 29.
- **7, OnePlus 15 and Red Magic (30 December, 04:48 to 04:53): passed.** The refused lock is asked for once, then Android's own hotspot works: 97.9 / 77.4 MB/s. No password, both home by themselves. See `PLAN-v0.2.6.md`, "After 0.2.5.5", 30 and 31.
- **Still to come (Eyad): the Oppo with 25 to 30 GB, twice,** the second time with battery saver off and Velox unrestricted.
