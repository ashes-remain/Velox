# Tests for 0.2.4 on real devices (from the night of 25 Dec)
In this order, the most important first. A big file = 2 GB or more. Any of them can be left out.

**Two phones on the same router**
1. **A big file on Auto, both ways.** It starts on the router and moves by itself if another route is faster (a router at about 50 MB/s or more may be right to stay). Note: arrived? speed? route? Did it move, and after how long?
2. **Cut it:** at about 30 % switch Wi-Fi off on the receiving phone for 20 seconds, then on. It must go on from there, not from 0 %. Open the file at the end.
3. **Leave the chat with the fast link open** (right after 1): the question comes once, tap Disconnect. Both phones back on their own Wi-Fi, without touching anything? Once with the P30 Pro (it used to stay out).
4. **Leave while a file runs:** no question, the file goes on, the link closes after it.
5. **Picked by hand:** Wi-Fi Direct with 1 GB, then Hotspot with 1 GB. Was a tap needed? If it can't, the file must still arrive.
6. **Speed test, All routes.** How long? On the other phone stay on the home screen: its row must say "Speed test".
7. **Messages over Bluetooth only:** Wi-Fi off on one phone, a message each way.
8. **Killed in the middle:** a big file picked with Files inside Velox. a) Swipe Velox out of the recent apps at about 30 %: the file should finish by itself, then Velox quits. b) Another big file, and at about 30 % the phone's Settings → Apps → Velox → Force stop, then open Velox again. Does it offer to go on?

**With a PC**
9. **Phone → PC and PC → phone on Auto,** a big file. A PC without a cable must ask before it loses its internet.
10. **Hotspot picked by hand** with the PC, 1 GB each way.
11. **PC ↔ PC** (SuperX ↔ Dell), Hotspot, 1 GB each way: which PC hosts, what speed?

**If a phone without Velox is around**
12. Share Velox ▸ "No shared Wi-Fi?" (Settings, far down): does the small hotspot start, does the other phone get the file? Its mobile data off first.

**Known already, no need to test:** the P30 Pro can't update from inside Velox; the ⋮ missing on long messages; "Current link" test is cut by Disconnect; sending to a third device can cut a running test.

**Logs:** after something went wrong, "Both logs: new since last time" in that chat's ⋮. At the end "All logs: last 12 hours" on each phone. With it the time and one sentence.
