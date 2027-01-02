**Velox 0.2.5.8 beta: Auto works out what's worth it, files are safe on the storage, and the deep recorder**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and open it (SmartScreen: "More info" → "Run anyway"). It closes an older Velox by itself, moves to its own place, and you can delete the download right away.
- Update every device: between this version and an older one some things below don't work.

**Done (in this build)**

- **New rules for Auto between two phones.** A file starts on the router at once. Velox reads its speed for 5 seconds and works out whether Wi-Fi Direct would save at least 15 seconds, for everything that's waiting. Only then it's built, beside the running file. Then it has to prove itself: more than 10 % slower than the router, and the file goes back. A link Velox opened that turns bad is left again too. What you picked by hand, only you change.
- **After 5 minutes without anything, both phones are back on Auto.** One clock for both. The tab says so a minute before.
- **A test of one route counts as your pick,** on both phones.
- **All of that has a switch:** Settings, "New rules between two phones". Off on one of the two brings the old rules back for both, from the next start of Velox.
- **"Received" now means it's on the storage.** A file gets its real name only once everything is written out. If the battery dies or Velox is killed in the middle, the pieces that are there are read back and compared before the file goes on, and a damaged one is sent again.
- **"Restart the Wi-Fi card" takes the right card.** On some PCs it restarted another adapter and cured nothing. It now checks that the card really went away and came back, and the next measurement says whether it helped. Files and tests wait meanwhile. When Windows ends Wi-Fi Direct at once, Velox offers it, and never does it by itself.
- **The deep recorder** (PC: Logs, "Deep recording…"): Windows' own Wi-Fi trace and its list of devices and drivers, next to the ordinary recording. Windows asks once.
- **Recordings are in the Logs menu** and come along when you collect the logs. Network names, device names and addresses are taken out. "Open folder" shows where everything is.
- **Wi-Fi Direct with a PC, started from the phone:** the phone asks Android to search again and again instead of once. A PC that joined stops showing itself, and goes back to its router if the card lost it.
- **The chat shows what ended last at the bottom,** and what's still running below it. The "What happened" window has an X, and closes with Esc or a click beside it.
- **Hotspot between two phones:** a lock a phone isn't let into is tried by hand first, with the password to copy. A late goodbye never closes a newer hotspot.
- Messages no longer name devices of other people nearby.

**Planned**
- 0.2.6: the new look, and nothing else.
- After it, the part of the new rules you can see: hints on a slow link, and a warning when a phone's battery is nearly empty.

**Known limitations**
- The new rules are checked against made-up speed curves and on two virtual phones. Real Wi-Fi comes now.
- Not tried on real hardware yet: the restart of the card, and everything about Wi-Fi Direct with a PC.
- Stop while two phones are connecting: the other one may hear about it a moment late.
- Wi-Fi Direct started from the phone: the search is new, and whether it finds the PC every time has to show itself.
- On a PC of ours with an older Intel card Wi-Fi Direct is slow, and a phone doesn't find it when it hosts. One suspect is gone in this version, the other one isn't.
- The read-back after a break happens when Velox was started anew, not after every short loss of the link.
- The raw file of a deep recording has network names in it. It stays on the PC, its name says so, and it never goes with the logs.
- Auto doesn't use Wi-Fi Direct with a PC.

*Thanks* to Milo and ChatGPT, who read the rules until nothing was left to argue about, and to everybody whose devices sat through another night of tests.
