**Velox 0.2.5.6 beta: home again after every test, and real Wi-Fi Direct with a PC on trial**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and open it (SmartScreen: "More info" → "Run anyway"). It closes an older Velox by itself, moves to its own place, and you can delete the download right away.
- Update every device: between this version and an older one some things below don't work.

**Done (in this build)**

- **Phones come home after a test.** A phone no longer uses up its few Wi-Fi searches while it still hosts something. It waits, keeps them, and starts for home the moment it's free. If it isn't back when the test is over, Velox says so.
- **An answer that gets lost is asked for again.** Before, one lost message could cost 15 seconds or a whole route.
- **A file that waits for its connection is never dropped any more.** Sometimes it ended at 0 % with "Can't continue: … no longer has it", the moment the two devices found each other. An old bug, on phones and PCs.
- **Real Wi-Fi Direct with a PC, new and being tested.** With a phone and with another PC, each one hosting. It's the second route in a whole speed test, and you can pick it by hand. Auto doesn't use it yet. A switch in the settings turns it off; off on one device is enough. We could only try it without real Wi-Fi cards so far: your tests decide what becomes of it.

*Routes*
- A PC that joins a phone's hotspot looks around first when the channel has changed, and asks again when it isn't connected after 7 seconds or has no address after 6.
- A new link next to a running file gets 15 seconds for its first data instead of 5.
- A lock a phone can't open counts against that kind of hotspot, not against the phone. After a week a test tries it again.
- Wi-Fi Direct picked by hand: both phones are tried as host before one has to leave its router.
- A phone that says nothing when it should open a group is asked once more.
- A slow memory card no longer holds Auto back after it has been fast again.

*Speed test and results*
- Both directions are shown equally big, the sender first.
- What couldn't be measured says "not measured", never 0.0, and is compared with nothing.
- A result that is under a tenth of the other direction is measured once more.
- "About the same" only when both directions are.

*Names and signs*
- On a PC a phone's hotspot is called and drawn as a hotspot everywhere, in orange. Violet and "Wi-Fi Direct" are only for the real one.
- When Wi-Fi Direct was picked and a hotspot runs instead, the chat says exactly that.
- No more advice to restart the router in the first half minute after a start or an update.

*Setting up a phone*
- The skipped hotspot check says why in plain words, and has a "Try anyway" button.

*Log*
- Shows when a message went out and came in (never what's in it), how long a group lived, and who ended it, or that it isn't known.

*Thanks* to the independent reviewers, and to everybody whose phone sat through a night of tests.

**From 0.2.5.5** (all in here): hotspots join on the first try, and the speed test copies like a file.

**Planned (next builds)**
- **0.2.6, the new look:** stars, glass and light, who is busy, the file list with pause, skip and order.
- **0.2.7:** sending to several devices, sending apps.
- Later: checking free space before a file starts, and choosing where received files are saved.
- Encryption of the files themselves, iOS, and the Arabic screens (in the last build before the public release).

**Known limitations**
- Real Wi-Fi Direct with a PC depends on the PC's Wi-Fi card and its driver. Windows or Android may ask a question the first time.
- Files and chat messages over Wi-Fi aren't encrypted by Velox yet. Use networks you trust.
- The first time you use a phone's hotspot, Android asks once. Velox can't answer that for you.
- Some phones don't go back to your router by themselves: Velox opens Android's small Wi-Fi window for one tap.
- Files shared from another app can only be read while Velox stays open. To continue one after a restart, share it again.
- "Send with Velox" is under "Show more options" on Windows 11.
- A PC without a cable is offline while it's on a phone's hotspot.
- After a swipe-away or Quit, other devices can't reach the phone until you open Velox again.
