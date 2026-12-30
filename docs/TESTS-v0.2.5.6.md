# Tests for v0.2.5.6 (30 December 2026)
Velox 0.2.5.6 on every device first. Most important first, each one stands alone. After each: the log button in the chat (beside "Speed test"), and the file goes to the Claude chat.

1. **Does everybody come home? Red Magic and P30 Pro.** Whole speed test, started on the Red Magic. Expected: at the end both are back on the router by themselves; if not, the chat says who isn't. (30 December: the P30 Pro had to be brought back by hand.) **Then once more, and press Stop during the hotspot part.** Expected: both back on the router within two minutes.
2. **The Dell and the A15 (or the P30 Pro).** A file of 2 GB or more from the phone to the Dell, on Auto. Expected: it moves off the router within about 20 s (it took 27 and 55 s), and the Dell says and shows "Hotspot" in orange everywhere, never violet, never "Wi-Fi Direct".
3. **The OnePlus and the Red Magic, whole speed test,** when it's there. Expected: the lock that can't be opened isn't tried again, Android's own hotspot is measured, and both numbers name their host.

**Then the new one, real Wi-Fi Direct with a PC.** One pair at a time, both on the same router. Several Wi-Fi cards count more than several tries.

4. **The Dell and the Red Magic, "Wi-Fi Direct" alone** (in the speed panel's list on the Dell). Each host runs twice, up to 6 minutes. Watch both screens for a question of Windows or Android, answer it with yes, and remember on which device it was.
5. **The SuperX and the Red Magic,** the same.
6. **The SuperX and the Dell,** the same.
7. **The pair that worked best: a file.** Pick Wi-Fi Direct in the chat, send 2 GB each way, open a web page on both meanwhile. Then a third file, and in the middle of it switch Wi-Fi Direct off in the settings of the phone. Expected: the file goes on over the router and arrives.
8. **The other phones with the PC that worked,** once each, as part of a whole speed test.

What counts there: did it join, was something asked, did both keep router and internet, how fast. The log has all of it. A "didn't work" with its reason is a result too.

If something goes wrong with files or routes while testing: Settings, "Wi-Fi Direct with a PC (being tested)", Off, on one of the two. Then once more.

**Order changed (Eyad, 30 December, 07:16): real Wi-Fi Direct first, beginning with PC to PC (6), then the PCs with a phone (4, 5).** Test 1 to 3 after that.

## Results
- **1, everybody home, and Stop during the hotspot part:** passed on the Red Magic and the P30 Pro (30 December, 11:34 and 11:42). One tap on the P30 Pro after the whole test, none after Stop.
  Still open: the same Stop while the P30 Pro hosts (the last part of the hotspot). There the way home needed the tap, and the word that the hotspot ends (`lohs_end`) has to reach the host; in this test it couldn't be delivered (Milo). For a day when both phones are out anyway.
- **6, PC to PC:** joins in 2.3 s, but slow (5 to 7.5 MB/s). See PLAN-v0.2.6, "After 0.2.5.6".
- **4, phone and PC:** the two never found each other.
