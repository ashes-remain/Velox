# Bugs found in v0.2.5 (notes only, nothing is built)

## 1. After "Forget this device": no question, and only the router works (user, 26 Dec 11:07, Red Magic with the S9 Ultra)
**Seen:** both devices forgotten, no question on either, a test of all routes gave the router 58.9 / 52.9 MB/s and "no answer" for Wi-Fi Direct and the hotspot.

**Cause (repeated on two virtual phones, same picture):** "Forget" goes back to the home screen at once but deletes the device 0.4 s later. A chat opened again in between keeps the deleted device. The other phone comes back as a new one beside it, connected, and that chat never hears of it: it says "Offline". Forgetting calmly (12 s before opening the chat) works: the question comes, with its code, and the test runs after Accept.

**Four weak places:**
1. A chat can hold a device that was deleted. It has to follow the device's ID, and "Forget" has to delete first and go home after that.
2. `Trust.awaitOpen` says "go ahead" when there's no connection. A test and a pick must connect first, then ask, and never start without both. On the PC the same line is there.
3. The speed test's data is answered for anybody on the network: no check if that device was accepted (phone and PC). No file or message gets through that way, but the test looks as if it worked.
4. A device listed only through Bluetooth has a stand-in ID. Forgetting it there leaves the acceptance under its real ID, so it isn't asked again (one run: the forgotten phone opened its Wi-Fi Direct group without a question. Read from the code, still to be proven).

**What it does to a file (read from the code, not run):** sent from such a chat it keeps trying to connect and never gets there.

**Words:** "couldn't host (no answer)" when nothing was ever asked is wrong. It has to say that the device isn't connected.

**Check when built:** two virtual phones, forgotten on both, the chat opened after 0.15 / 0.3 / 0.45 s and calmly, then a test, a message and a file each: the question comes every time, and everything runs after Accept. Again with the phones on Bluetooth only, and on the PC.

**Until then:** after "Forget", wait about 2 s before opening the device again. If its chat says "Offline" although the device is there: back to the home screen and in again.
