**Velox 0.2.5.7 beta: you pick who hosts Wi-Fi Direct, and a cure when it's stuck**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and open it (SmartScreen: "More info" → "Run anyway"). It closes an older Velox by itself, moves to its own place, and you can delete the download right away.
- Update every device: between this version and an older one some things below don't work.

**Done (in this build)**

- **You pick who hosts Wi-Fi Direct with a PC.** Both devices have their own entry, at the top of the chat and in the speed test. Velox never swaps the one you picked.
- **What you pick stays open.** A test of one route opens it, measures it and leaves it open, until you pick something else, leave the chat or close Velox. "Current link" says which link that is.
- **Wi-Fi Direct should open about 12 seconds faster when the PC hosts.** The phone starts with the way that works.
- **Stop works in "Current link".**
- **A PC's hotspot that hangs while starting gives up** after 25 seconds, and says so.
- **"Restart the Wi-Fi card…"** (on the PC: Speed test, Logs). On a PC of ours Wi-Fi Direct became very slow after any device had joined the PC's hotspot, and only switching the card off and on helped. This does it for you: Windows asks once, Velox closes the link first, goes back to your router, and checks whether Wi-Fi Direct opens again. Velox itself never runs as administrator.
- **"Record this PC's Wi-Fi"** (same menu), to find out why that happens. Off until you start it. No network names, nothing about your files, and it stays on the PC.
- The log says who hosts, which driver the card has, and when a device joins or leaves the PC's hotspot.

**Planned**
- 0.2.6: the new look.
- Offering the restart of the card by itself when a link is stuck, once it has proved to be safe.

**Known limitations**
- New and tried without real Wi-Fi hardware so far: the restart of the card, and the faster opening.
- On one driver Wi-Fi Direct sometimes stayed off after the card was switched off and on, until the PC was restarted. Velox says so when it happens.
- The recorder doesn't include Windows' deep Wi-Fi trace yet.
- Between two phones a test of one route still closes its link afterwards.
- Auto doesn't use Wi-Fi Direct with a PC.

*Thanks* to Milo, independent reviewer, who specializes in asking what happens when the thing that should work doesn't, and to everybody whose devices sat through another night of tests.
