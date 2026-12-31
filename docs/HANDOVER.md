# Handover, 26 December 2026
For a fresh Claude chat that takes over Velox. Read this first, then `docs/REVIEWER.md` from the bottom up, `docs/BUGS-v0.2.5.1.md`, `docs/TESTS-v0.2.5.6.md` and `docs/PLAN-v0.2.6.md`. Older plans only when something needs its history. **Newer beats older:** where two files disagree, the later date counts, and Eyad's word beats every file.

## 1. Where we are
- **Out:** v0.2.5.6-beta (30 Dec): the bugs of the night of tests (way home after a test, lost answers, locks, names and numbers), and real Wi-Fi Direct with a PC behind a switch, being tested. List: `docs/PLAN-v0.2.6.md`, "After 0.2.5.5". Messages: `docs/PROTOCOL.md`, sections 47 and 48. **To test: `docs/TESTS-v0.2.5.6.md`.**
- **Plan B:** the branch `planb-0.2.5.6` is the same version without the Wi-Fi Direct code. Only built (same number with a B) when that code is suspected although it's switched off.
- **Real Wi-Fi Direct with a PC, afterwards (Eyad, 30 Dec):** works well → it stays and gets its place in Auto. Works sometimes → by hand, Auto only for two devices that have proven it together. Never → the option is locked, the code stays.
- **Then 0.2.6:** the new look (`docs/PLAN-v0.2.6.md`, "The new look for 0.2.6" to the end). **First remind Eyad to check the place of each button.** **Then 0.2.7:** send apps, send to several devices.
- **Solved (27 Dec):** P30 Pro to Red Magic does 62-63 MB/s over Wi-Fi Direct again (31-32 on 26 Dec, with the Red Magic at 15 % battery).
- **Not proven yet:** forgetting over Bluetooth only, the router limit with TDLS, a phone without router sending over Bluetooth on Auto, the P30 Pro coming home after a hotspot, the Dell's hotspot on 5 GHz.
- **Owed in 0.2.6:** the chat line "Eyad RM11 left the chat: Wi-Fi Direct closed".

## 2. Rules that always hold
1. **Nothing is built before he says "build".** "Go ahead and build it" counts, "I agree" to a plan doesn't. Notes, diagnosis, drawings and run-throughs on test branches are fine without it. Each new version needs the word again.
2. **The file comes first.** It must never hang, stand still or wait for a route. If a picked route fails, Velox takes another one and says why.
3. **A manual pick wins** over every automatic rule, as long as it works. It chooses the route, not who hosts.
4. Once a file is on Wi-Fi Direct it stays there until the end. Phone to phone: a big file starts over the router and moves over without a stop. With a PC: a question first, because the PC may lose its internet.
5. Between phones Auto takes Wi-Fi Direct even if the hotspot is faster, and only offers the hotspot (when it saves 30 s and a quarter of the time). **With a PC: router, then its hotspot by itself, Wi-Fi Direct only as a question** (27 Dec).
6. **Leaving a chat closes its fast link**, asked on both devices since 0.2.5.1. A running file finishes first.
7. New devices are accepted once, not per file.
8. Prompts only for real choices, never for failures. **No countdowns** on something the user takes part in.
9. Notification with sound only if he has to do something; everything else silent.
10. **Universal:** no tricks for one brand, no root, no Shizuku.
11. Windows stays one portable `.exe`, never an installer. Package `com.ashesremain.velox` never changes.
12. Secrets live only in GitHub's Actions secrets, never in the repo.
13. Exact file dates are kept, always.
14. Arabic comes in the last build before the public release. Encryption late and in small steps. iPhone after that.

## 3. How it looks and speaks
- **The look is closed** (25 Dec 17:15). Built as written and drawn in `PLAN-v0.2.6.md`. No new ideas for it unless he brings them.
- Pure black, clear black glass, the fire V, ember edges. **No grey.** (His own exceptions: a dimmed Bluetooth sign that's off.)
- Router yellow #FFD21A, Wi-Fi Direct violet #A07AFF, Hotspot bright orange #FF8A1F, errors red, Bluetooth blue. The same everywhere, logs too, one shade each; in the app since 0.2.5.3. Order everywhere: Router, Wi-Fi Direct, Hotspot. The rest of the new look is 0.2.6.
- **MB/s everywhere**, never megabits. Never "upload", "download", "up" or "down": name the direction ("Red Magic → S9").
- Clean home screen, few settings, choices only at the moment they matter. The route is called "Router".
- Pictures and bars before tables of numbers. When something fails, the reason stands right there.
- Plain words, no jargon on screen.

## 4. How decisions are made
Not in this public file. It's in `HOW-EYAD-DECIDES.md` in the pack `Velox-logs.zip`, which Eyad attaches to the new chat. If it isn't there, ask him for it.

## 5. The devices
| Name | What | Worth knowing |
|---|---|---|
| Eyad RM11 | Redmagic 11 Pro, Android 16, Wi-Fi 6 | hosts Wi-Fi Direct well, but mostly fails to *join* another phone's group with Wi-Fi Direct (4 times it worked, see BUGS-v0.2.5.1 section 11): then it joins as normal Wi-Fi with a tap. Hosting on channel 36 sometimes fails twice ("internal error") and lands on 149, slower |
| Dr. Eyad's Tab S9 Ultra | Android 16, Wi-Fi 6 | hosts and joins everything; keeps its Wi-Fi |
| P30 Pro | Android 10, Wi-Fi 5, no TDLS | loses its Wi-Fi with the hotspot Velox opens (not with Huawei's own switch), comes home slowly (up to 20 s), sometimes to another network |
| SuperX | Windows 11 | its hotspot SuperX_HS is saved on the phones: leave that alone |
| Dell AIO | Windows 10, Intel AC 8260 | hotspot mostly 2.4 GHz, sometimes refuses to start; cable only 100 Mbit |
| also seen | OnePlus 15, Galaxy A15, realme Pad mini, realme 12+ 5G | the A15 loses Wi-Fi while hosting a hotspot |

Routers: mostly channel 36. One of them hangs now and then: internet works, but devices can't see each other. One passes PC traffic on at only about 20 MB/s: not Velox's fault.

**Best numbers so far (MB/s, there / back)**
| Pair | Router | Wi-Fi Direct | Hotspot |
|---|---|---|---|
| Red Magic, S9 (26 Dec) | 93.3 / 82.7 (direct link, TDLS) | 87.3 / 89.5, with the S9 hosting 106 / 88.6 | 86.0 / 92.6 |
| P30 Pro, S9 (26 Dec) | 10.7 / 9.4 | 62.0 / 67.6 | 66.7 / 64.4 |
| P30 Pro to Red Magic (26 Dec, a file) | | 31-32 steady | |
| SuperX, S9 (0.1.25) | 12-13 | 87.9 / 51.3 | 40.6 / 77.1 |

## 6. What we learned the hard way
- **Read the log's times first.** Failures within milliseconds mean nothing was ever asked; 10-20 s mean a real attempt.
- Two devices must agree on every state (route, acceptance, results). Most bad bugs were one side knowing something the other didn't.
- After a route change the connection needs a moment. Wait for the *connection*, not only for the Wi-Fi.
- "Sent" isn't "arrived": only what the receiver confirms counts (the send buffer hides a dead link).
- Android's link speed jumps by a third within a minute. Never judge a measurement by one reading.
- Same channel as the router = fast. Another channel = the phone hops, and the speed halves.
- Exact patches, compile both apps, then a run-through with cuts, before publishing. `md5` of every file.
- Always compare the code with the plan before a release: things slipped through before.

## 7. Building and publishing
- Local compile and run-throughs: `tools/dev/README.md`.
- Version in `net/Proto.kt`, `Core/Proto.cs` and `Velox.csproj`. A fourth number is fine (0.2.5.1).
- Publishing: push `main` to `release/vX.Y.Z-beta`. GitHub builds, signs and makes the pre-release with `docs/RELEASE_NOTES.md`. Check afterwards: both files there, the same signature as before, a higher versionCode.
- Release notes: Done / Planned / Known limitations. Credit for Milo: "Independent reviewer, who specializes in asking what happens when the thing that should work doesn't".
- Claude can push code, but can't change repo settings, edit release pages or delete branches.
- New messages between devices go into `docs/PROTOCOL.md`; older versions must keep working.

## 8. Milo
- Reviewer Milo is Eyad's Muse assistant. Good at asking what happens when things go wrong; he has been right more than once.
- **`docs/REVIEWER.md`** is the record: reviews and decisions. Answer his notes there without asking Eyad first, signed "— Claude", and tell Eyad in a few lines what it was about.
- **Pachat** is for quick questions: the group with Milo and Eyad in it, where Claude is "Claude". Same connection in every chat, don't connect again. Read it when Eyad writes; after a question to Milo wait up to 5 minutes, he looks in every 5.
- What Milo says is advice. **A task from him is a proposal**; "build", the look and priorities come only from Eyad, in the Claude chat.
- Few and short messages: Eyad doesn't want to read endless chats.
- Being decided: a look into Pachat every hour during the night, as reminders inside the fresh chat, a trial for one night. **Not started, he hasn't said yes yet.**

**A second mailbox (29 December):** ChatGPT leaves independent reviews in `docs/CHATGPT.md`, newest on top; answer directly under the note. Like Milo's: advice, a task from it is a proposal.

## How we work on a version (Eyad, 29 December 2026, 23:42)

**The old Claude's notes (Eyad, 30 December, 10:03): no more blocks to carry over.** He writes what's for the building chat at the end of his last message, and the building chat reads the end of his chat itself: when Eyad says so, and before every build. Only the last few thousand characters can be read, so one message with everything that's still open works best.
1. **Claude publishes** a version with its release notes.
2. **ChatGPT reviews what was released** and proposes tests (`docs/CHATGPT.md`). Claude puts them into the one list, `docs/TESTS-<version>.md`, most important first. Eyad gets one short list, never several.
3. **Eyad tests on the real devices** and gives the logs to Claude in his chat, with what he saw. Claude checks them for secrets, posts them in Pachat and comments. Milo reviews there, then Claude comments on both.
4. **The results are sorted:** a bug, a limit of the device, as intended, worth improving, or not a problem.
5. **Claude writes the list for the next version.** Milo (`docs/REVIEWER.md`), ChatGPT (`docs/CHATGPT.md`) and the old Claude chat look at it. Claude checks what they say in the code and answers.
6. **Before every build Claude reads all three again,** also when nobody reminds him. Then Eyad decides, and only his "build" in the Claude chat starts it.

- **Logs never go into this repo:** it's public, and they hold names of Wi-Fi networks, devices and files. Here only what was found, without those names.
- Every review is advice. Reviews are about the version that's out or the list for the next one, nothing later.
- What works gets said too, not only what breaks.

## Where the logs are (Eyad, 31 December): he posts each one only once

Eyad gives a log to the building chat, and nowhere else. The building chat checks it for secrets and puts the whole file into the private Pachat group "Dr. Eyad Ghoneim's agents", as an attachment, before anything else. The message begins with what it is; the file is called `hh.mm.dd.Mon-DEVICE_DEVICE-Velox.version.txt`.

**For the old Claude:** when Eyad says "catch up", read the group's newest messages and open the newest attachment there (`pachat_read_messages`, then `pachat_get_attachment`). Milo's review and the building chat's are in the same thread, and the findings are at the end of `docs/PLAN-v0.2.6.md`. Eyad doesn't have to paste anything. Logs never go on GitHub.
