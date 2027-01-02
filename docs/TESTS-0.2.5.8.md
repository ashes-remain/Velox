# Tests for 0.2.5.8 (short, most important first)

Update every device first. The restart of the card takes the PC off its Wi-Fi for about 20 seconds.

1. **Wi-Fi Direct started from the phone** (it never came up in 0.2.5.7). On the phone pick "Wi-Fi Direct" with the PC as host, go back to Router, and again: five times. Then as a speed test, twice.
2. **The restart button.** On the PC that gets sick: let any device join its hotspot for 30 seconds, close it, test Wi-Fi Direct (slow?). Speed test, Logs, "Restart the Wi-Fi card…", Yes. Test again. With "Deep recording…" running from before the hotspot until after the cure, once.
3. **Auto between two phones.** Send a big file (3 GB or more) without picking anything. What does the card say, when does it move, does it stay? Then a small one. Then the same the other way round.
4. **Does building Wi-Fi Direct disturb two phones that talk directly through the router?** Two phones that do about 100 MB/s over the router: a big file, and watch whether the speed dips while nothing should be built at all.
5. **Power off in the middle.** Hold the power key until the receiving phone switches off while a big file runs. Switch it on, open Velox, let it go on. Then once more, switching off right after "Received". Is the file whole?
6. **Five minutes.** Pick a route by hand between two phones, and leave both alone. After four minutes the tab says so, after five both are on Auto.
7. **The PC with the older card:** Wi-Fi Direct with the phone as host, one test. Faster than the 11 to 13 MB/s of before?

After each: collect the logs.
