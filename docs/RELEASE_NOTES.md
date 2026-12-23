**Velox 0.2.2 beta: a home screen that keeps itself up to date, a join pop-up that stays, and the PC tray**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): **close Velox 0.2.1 first**, then download the `.exe` and run it (SmartScreen: "More info" → "Run anyway"). From 0.2.2 on, a newer Velox closes the older one by itself.
- Update every device: names of batches, the "Moving to…" card and the join pop-up need 0.2.2 on both sides.

**Done (in this build)**

*The home screen (phone) and the device list (PC)*
- Keeps itself up to date: every device is checked about every 5 seconds while you look at it, and a device whose Wi-Fi changes tells the others at once.
- Unseen messages and files make a device's row glow in ember, with the count. (Fixed: the count was wiped when Velox was opened again.)
- A running transfer fills the device's row from left to right, with percent, speed and time left.
- Offline devices fold away behind one plain line: "Show offline devices (3)".
- A new version shows as a big card with what's new and [Update now]: the phone downloads it and opens the installer, the PC downloads it and restarts into it. A connected device that already runs it can hand it over without internet.

*Joining a network*
- Velox tries by itself for about 10 seconds. If the phone isn't on the network by then, a pop-up comes up and stays: the network's name, its password, [Open Wi-Fi] and one button (Skip in a test, Cancel otherwise). Android keeps trying meanwhile, and the pop-up closes itself once you're on it. No countdown, on both devices. (Fixed: the pop-up never showed in 0.2.1.)
- One prompt instead of two: Android's own "Connect to…?", the first time only.

*Moving a running transfer to a faster link*
- Velox may offer it any time, also on a route you picked by hand. It never changes the route without your yes. After "Keep", it may ask again about 2 minutes later if the transfer is still slow.
- New question on the PC's hotspot: when the phone is on your router and on the hotspot at once, on different channels, it offers "Leave your router for this transfer?" for 1 GB or more. The log records the speed before and after.
- The card says "Moving to Wi-Fi Direct…" instead of "Paused, press Resume".

*Transfer cards*
- Both devices show the same name: the folder, or the first file "+ 2 more", never just "2 files". "Show the files" lists them.
- A continued transfer moves to the bottom of the chat, still as one card.
- Speed and time left follow the last 5 seconds; the finished card shows the average.
- Fixed: a wrong speed (141 MB/s) on an interrupted card after a restart.

*Wi-Fi Direct and tests*
- Before a new group, Velox checks that the old one is really gone, asks again if it isn't, and resets its own Wi-Fi Direct connection if needed. If it's still busy, it says so and goes on.
- Fixed: the self-check saved "can't host on this channel" when Wi-Fi Direct just wasn't ready yet. It checks again a minute later.
- Every result says what happened: couldn't be set up, no data got through, impossible number thrown out, skipped, or stopped. Auto learns "this route is bad" only from the first two.

*Quit and battery (phone)*
- Swiping Velox out of the recent apps quits it. If a transfer or test is running, that finishes first.
- After Quit, an old notification button can't start Velox again.
- The log gets one battery line an hour: checks sent, Bluetooth time, CPU time, Velox's estimated share and what the phone used in total.

*Windows*
- An icon next to the clock: left-click opens Velox, right-click shows Open and Quit, with a dot for unseen things. The window's X hides Velox there (Settings can make it quit instead). Minimize goes to the taskbar as always.
- "Start with Windows" in Settings, off by default. It keeps one copy, always called Velox.exe, and a newer Velox updates that copy.
- Firewall: Velox's own rule is added before it starts listening, so Windows has nothing to ask. It's checked at every start, and if Windows blocks Velox you get a plain line with [Fix].
- Fixed: squares instead of "Copy" and "Delete" in the ⋯ menu; "The link stopped answering" when you went back to the router yourself.

*Thanks to the independent reviewer*, who specializes in asking what happens when the thing that should work doesn't.

**Planned (next builds)**
- A PC without a cable: ask before a test whether to stay on Wi-Fi Direct if it wins, and go back to the router after 10 idle minutes.
- Once per device, offer to clean up old saved hotspots from earlier versions.
- Numbered lines, so the other device's log lines always show in order.
- Encryption, iOS, and the Arabic screens (in the last build before the public release).

**Known limitations**
- "Leave your router" is new and not yet proven on real devices. If the phone can't move, it goes back to how it was.
- Android doesn't let an app switch the phone's main Wi-Fi by itself: leaving the router can take a tap in Wi-Fi settings.
- The Dell AIO (Intel AC 8260) hosts its hotspot on 2.4 GHz only, because Windows refuses 5 GHz there.
- After a swipe-away or Quit, other devices can't reach the phone until you open Velox again.
