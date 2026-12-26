# Tests for 0.2.5.1 on real devices (night of 26 Dec)
**Put 0.2.5.1 on every device first.** Short night? Then 1 and 2, then 8, then 5, then 7, then 9. Otherwise the short list below, then the list of 0.2.5 (`TESTS-v0.2.5.md`): that one is still open.

**Forgetting (Red Magic and S9)**
1. On the Red Magic: ⋮ ▸ Forget this device. Both rows should say "Not accepted yet", within a few seconds.
2. Open the chat again right away, speed test, All routes. The question comes on the S9, with the same code on both. After Accept the test runs, and Wi-Fi Direct and Hotspot give numbers.
3. The same, but this time the S9 starts the test: the question comes on the Red Magic.
4. Forget again, with Velox closed on the S9. Open it there: its row says "Not accepted yet".

**Leaving (Red Magic and P30 Pro)**
5. Send a big file from the P30 Pro, so it goes over Wi-Fi Direct. When it's done, leave the chat on the **Red Magic**: it asks. "Disconnect": both are back on the router.
6. The same the other way round.

**Tests**
7. P30 Pro and Red Magic, All routes, with the Red Magic charged: is it still about 30 MB/s over Wi-Fi Direct (53-79 before)?
   Then one big file (2 GB) from the P30 Pro to the Red Magic, twice: on Auto, and with Router picked by hand. Delete it on the Red Magic in between, so it's really sent again.
8. S9 and Red Magic, All routes: a tie names one card "Auto's pick", and the router's number isn't thrown out.

**Bluetooth only (Red Magic and S9)**
9. Wi-Fi stays on, but on the S9 tap "Disconnect" on the router in its Wi-Fi settings, so the two only see each other over Bluetooth. Forget the S9 on the Red Magic, then send it a small file: the question comes on the S9, and after Accept the file arrives.

**Logs:** "Both logs: last hour" in that chat's ⋮.
