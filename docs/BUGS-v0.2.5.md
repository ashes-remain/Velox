# Bugs found in v0.2.5
**Built in v0.2.5.1 (26 Dec):** 1, 2, 3, 4, 5 and 6. Still open: 7 (P30 Pro to Red Magic, to be measured).

## 1. After "Forget this device": no question, and only the router works (user, 26 Dec 11:07, 11:18, 11:19, 11:20: Red Magic with the S9 Ultra)
**Seen:** the S9 forgotten on the Red Magic, no question on either, the router measured, "no answer" for Wi-Fi Direct and the hotspot. The same after Velox was started again (11:18) and after the APK was installed again.

**Cause (corrected; the reviewer had the direction right):** one side forgot, the other didn't. The Red Magic doesn't accept the S9 any more, the S9 still says "you're accepted".
- `SpeedState.startTest` (Speed.kt:534) and `PhoneSwitch.setManual` (PhoneRoutes.kt:787) only look at the other side's answer (`gate != "open"`). It's open, so they skip `Trust.awaitOpen`, and with it `Trust.start`, which would accept the other device here.
- After that `Core.send` drops every message to a device that isn't accepted here. Each step fails in the same millisecond with "no answer", nothing was ever sent.
- The log proves it: `Logs.kt` says "hasn't accepted this phone yet" when the other side's gate is closed; it said "isn't connected", so the gate was open and this side's own send refused.
- Repeated on two virtual phones (forgotten on one, 15 s of nothing, then a test): no question, "not on Wi-Fi", router measured.
- Files, messages and "a faster link" always go through `awaitOpen`: they accept it again, and everything works after that. The PC checks both sides already (`Trust.IsOpen`).

**The fix:**
1. A test and a pick check both sides, as the PC does.
2. "Forget" tells the other device before the connection closes (it's proven by its key already): it forgets the acceptance too, not the chat. Away at that moment: it's told at the next connection.
3. Commands from a device that isn't accepted get an answer ("you aren't accepted") instead of silence; that device then asks at its next action. No question from background messages alone: it would pop up a second after every Forget.
4. The device shows "Not accepted yet" in its row and its chat. A test never starts without both sides, and says why.

## 2. Weak places found on the way (real, but not the cause of 1)
1. A chat opened again within 0.4 s of "Forget" keeps the deleted device ("Offline"; repeated on two virtual phones). A file sent there would keep trying to connect (read from the code). Delete first, then go home; a chat follows the device's ID.
2. `Trust.awaitOpen` says "go ahead" when there's no connection (phone and PC). Connect first, then ask.
3. The speed test's data is answered for anybody on the network (phone and PC).
4. A device listed only through Bluetooth has a stand-in ID. Forgetting it there leaves the acceptance under its real ID (one run: a group opened without a question. Read from the code, still to be proven).
5. "couldn't host (no answer)" when nothing was asked is the wrong word.

## 3. Leaving the chat on the other device doesn't close the link and doesn't ask (user, 26 Dec 11:35)
P30 Pro sent, so it "owned" the Wi-Fi Direct link: it asks when leaving. The Red Magic, which hosted, neither asked nor closed anything; the link stayed open from 11:13:28 until Velox was started again at 11:18:06. In the code `Visit.asks` and `Visit.close` need `linkMine`, true only on the device that started it. So it did what the 0.2.4 plan says ("Only on the device that made the link; the other one isn't asked"), but it looks broken to the one holding the other phone.
**Proposal (changes that line of 0.2.4, his call):** the same question on both devices, and Disconnect closes it on both. A file on its way: it goes on, the link closes after it, as today.

## 4. A right router result thrown out as "impossible" (test 28, 11:29:57)
93.3 / 82.7 MB/s, thrown out because Android showed a 76.5 MB/s link at that moment (allowed: 1.2 times, 91.8). The same phone showed 91.9 and 102 within the hour. Over a direct link between the phones (TDLS) the speed towards the router says nothing.
With it the test would have been: Router, Wi-Fi Direct and Hotspot about the same, Auto takes the router.
**Fix:** the highest link speed seen during the measurement counts; with the direct link asked for, only what both cards can do at most.

## 5. No winner (user: "No route was declared fastest ... odd!")
Under 15 % apart nobody is "fastest" (P30 Pro and S9: Wi-Fi Direct 62.0 / 67.6, hotspot 66.7 / 64.4). The rule is right, the screen isn't: it says "about the same" in one small line and never what happens next.
**Proposal:** a mark on the card Auto takes ("Auto's pick"), and the line "About the same: Auto takes Wi-Fi Direct (you keep your Wi-Fi)". "FASTEST" stays for a clear winner.

## 6. The next step of a test starts before the connection is back (P30 Pro, 11:11:53)
Home after 19.4 s, 0.4 s later it opened its hotspot; the S9 wasn't connected again yet: "no answer" twice. The hotspot of the P30 Pro was never really tried. Each step has to wait for the connection, not only for the Wi-Fi.

## 7. To watch: P30 Pro to Red Magic
2.16 GB (1.12 GB was there already) at 26.4 MB/s over Wi-Fi Direct, about 31 in its best part, where 53-79 were measured before. The Red Magic was low on battery (15 % at 11:29). One test between these two will tell.

**Check when built:** two virtual phones: forgotten on one side, on both, with the chat opened again at once and later, with Velox started again; then a test, a pick, a message and a file each. The question comes every time and everything runs after Accept. Leaving the chat on either phone asks and closes.

**Until then:** after a Forget, send a small message or file from that phone first.
