# Tests for v0.2.5.4 (28 December 2026; list renewed on the 29th for the devices Eyad has: Red Magic, S9, Dell, A15, P30 Pro, maybe a friend's Oppo)
Velox 0.2.5.4 on every device first. Most important first; each one stands alone. After each: chat ▸ ⋮ ▸ "Both logs: last hour".

**Where we are (29 December, 05:10):** 1, 2 and 3 done (results in `PLAN-v0.2.6.md`, points 15 to 24). 4 is covered by 3. 6 done too (points 26 to 28). 8 done with the OnePlus 15 (points 31 to 35). 5 found something else (point 25); once more with a short message first (Milo). Open: 5 again and 7. The A15 comes with 0.2.5.5.

1. **Red Magic and Tab S9 Ultra: test, file, test.** Power saving off on the Red Magic. Speed test with all routes, then a 2 GB file on Auto, then the test once more, same router. Expected: the two tests agree, the file is close to them, FASTEST and AUTO'S PICK stand beside their numbers. Known bug: a question for a network that isn't there (second hotspot); cancel it.
2. **Red Magic and Dell, the same three steps.** These numbers are what real Wi-Fi Direct with a PC has to beat in 0.2.5.5. Its "Wi-Fi Direct" here is still the phone's hotspot. The Dell's cable is 100 Mbit/s, so about 12 MB/s over the router is normal.
3. **Two things at once.** Send a big file from the Red Magic to the S9. While it runs, send a file from the P30 Pro to the S9, and press Test on the P30 Pro. Expected: both wait, say for what, and start by themselves afterwards. "Cancel" on the waiting test ends it.
4. **A test that needs a tap.** Speed test between Red Magic and A15. When a phone asks for a tap, leave it alone for a minute. Expected: the test waits, never skips, and the card says how long it waited for the tap.
5. **A leftover.** Pick Wi-Fi Direct between Red Magic and S9, then close Velox on the Red Magic from the list of recent apps. Open it again and pick Hotspot. Expected: it comes up, and nothing of the old link is left.
6. **P30 Pro to the Dell, a big file on Auto,** and a speed test started on the Dell while it runs. Expected: the test waits for the file.
7. **Many joins.** Pick Wi-Fi Direct, Router, Hotspot, Router, one after the other, three rounds, Red Magic with the P30 Pro. Expected: hardly any question for a tap, and no "you left Velox" while you're in it.
8. **The friend's Oppo and the Red Magic,** when it's there. First meeting (accept on both), speed test with all routes, then a 2 GB file on Auto. If there's time: the same file back. Expected: a phone Velox has never seen works without any preparation.

What only real devices can show: speeds, taps while joining, Android's own limits on searching. The rest ran on virtual phones and a real Windows before the release.
