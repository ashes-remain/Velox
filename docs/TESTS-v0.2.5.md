# Tests for 0.2.5 on real devices (night of 26 Dec)
In this order, the most important first. **Put 0.2.5 on both devices first:** the change-over without a gap needs it on both sides. The P30 Pro can't take it with "Update now" (that's one of the things fixed here): send it over from another phone, or get it in the browser. From 0.2.5 on "Update now" should work there too.

**Two phones on the same router (Red Magic and P30 Pro)**
1. **A big file on Auto, both ways** (2 GB or more). It should move from the first second, and be on Wi-Fi Direct after a few seconds without standing still. Look at: does the number ever drop to 0? No tap, no question? Which speed at the end?
2. **Five files or more in one go, cut twice.** At about 30 % Wi-Fi off on one phone for 20 s, then on. At about 60 % the same on the other phone. All of them must arrive. Open two of them.
3. **Force stop in the middle** (Settings ▸ Apps ▸ Velox ▸ Force stop), open Velox again: it goes on by itself, with no question flashing up.
4. **A file while the P30 Pro is on no Wi-Fi:** tap "Forget" or "Disconnect" on the router in its Wi-Fi settings, leave Wi-Fi on, send a file. It must go over Wi-Fi Direct by itself, within about 15 s.
5. **Speed test, All routes.** When a phone has to be joined by hand, *both* screens must show the big message, with everything behind it out of focus. The other phone's row says "Running a speed test · …" until the end. No "up" or "down" anywhere.
6. **The P30 Pro after a phone's hotspot:** pick Hotspot, send 1 GB, leave the chat. Does it come home by itself now? If not: does the line "Tap Outlet-plus_5G to get back" stand in the chat, and does the small Wi-Fi window open by itself?
7. **⋮ on a long message** is there, and "Both logs: last hour" is the first entry.
8. **Share a file from the file manager** while a chat with a fast link is open: that device stands first and is chosen already, and nothing disconnects.

**With a PC**
9. **P30 Pro → Dell, a big file on Auto:** it starts over the router, and the question comes within about 5 s. Leave it standing for a moment: the file goes on. Then "Only this file". A second file with "Stay on the router": it isn't asked again in this chat.
10. **The speed panel on the PC:** everything can be reached by scrolling, the steps have ticks, the log has times and dots.
11. **The Dell's hotspot right after Wi-Fi Direct** (All routes does that): 5 GHz, so about 50 MB/s and not 8.

**If there's time**
12. The Folder button on a received file (Red Magic): does it open the right folder now? If the files app can't, Velox says where the file is.
13. A night with Velox open and the screen off: "All logs: last 12 hours" in the morning (battery).

**Logs:** after something went wrong "Both logs: last hour" in that chat's ⋮, with the time and one sentence. At the end "All logs: last 12 hours" on each phone.
