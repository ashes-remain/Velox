# The Auto Governor, phone to phone

**This page is the only one that counts.** It replaces every earlier rule in `PLAN-v0.2.6.md` and the draft of 1 January 2027. Between two phones only: **the PC's rules stay as they are.** Built one section per version, only on Eyad's "build". Changes go in here, never beside it.

*Status of 2 January 2027, 00:25: agreed by Eyad from section 1 to 6, nothing open. Read and challenged by the old Claude, ChatGPT and Milo.*

## 1. Leaving the router

**Wi-Fi Direct is the default, and being too careful is the expensive mistake** (Eyad, 22:49). Both phones stay on the router with their internet, and the file runs on there until the new link carries it.

**The one question: could Wi-Fi Direct save at least 15 seconds here?** No sizes, no speed line for the router, no special case for TDLS: a fast router leaves nothing to win.

1. The file starts on the router at once. It never waits for anything.
2. The router is read for **5 s**.
3. **The sum**, for the whole queue (what's left of the running job plus the waiting ones, without what's skipped or already there):
   - staying = bytes left / router
   - moving = setup + (bytes left − router × setup) / Wi-Fi Direct + 3 s to get going. The file runs on over the router during the setup, and the 10 s of the trial aren't a cost: it moves during them
   - Setup: the usual time of these two (the middle one of their good ones), 8 s when unknown, 25 s when somebody has to tap.
4. **Built when both are true:** it saves **15 s or more**, and **20 s or more** are left on the router after the setup.
5. **The speed of Wi-Fi Direct in the sum:** known for these two and this way: that one. Unknown: the **hope** by the weaker phone (table below). It only decides whether to try: never shown as a promise, never written down as a result.
6. **A tap needed and the speed only a hope:** asked only when at least **a minute** could be saved. Found out only during the build that Android wants a tap: the same counts from that moment, with what's left then. Less than a minute to save: it stops quietly and the file stays on the router.
7. **Link ready: the sum is done again,** with the router's speed of that moment (TDLS may have come up) and at least 20 s left. Not on the router's channel and the speed only a hope: half the hope.
8. **The trial:** 3 s don't count, then 10 s of steady speed, against the router: its steady seconds before the build, up to the last 10 and without the ramp-up (a new file has fewer than 10), or its speed when the link was ready if that was higher (TDLS). Too few steady seconds: the speed when the link was ready. More than **10 % slower: back.** Under half the router's speed after 5 s: back at once. The queue ends first: no verdict, nothing recorded. Under 20 s left: it ends where it is.
   - Up to 10 % slower it stays, because that takes the load off the router (Eyad, 23:23). The one exception, for very big queues: 5 to 10 % slower over 30 s AND going back saves a minute or more: back too (20 GB at 45 instead of 50 takes 46 s longer, 50 GB almost two minutes).

| The weaker phone | Hope (for the sum) | Too slow under (for the hint in section 3) |
|---|---|---|
| Weak, like the A15 | 35 | 25 |
| Most, like the P30 Pro | 60 | 35 |
| Both strong | 90 | 50 |

By what a phone can do (antennas, Wi-Fi generation), not by the link rate of the moment.

**From which size it moves (calculated), MB/s:**

| Router | Hope 35 | Hope 60 | Hope 90 |
|---|---|---|---|
| 5 | 170 MB | 170 MB | 170 MB |
| 10 | 390 MB | 350 MB | 340 MB |
| 20 | 1.1 GB | 800 MB | 730 MB |
| 50 | never | 6 GB | 2.7 GB |
| 80 | never | never | 14 GB |

**Nothing is built, and no speed is learned, when**
- the storage is the slow part;
- opening and saving the files is what takes the time, as with thousands of tiny ones. Seen by the time measured for it, not by the size or number of files. Until that's measured, such a queue follows the normal rule, and its speed isn't learned;
- a phone is hot or charging from low: the result is marked, counts less, and never lowers the opinion of a host or route.

**Later in the file:** clearly slower than the best steady 10 s so far (under 80 %) for 15 s in a row: the sum is done again. Back at 90 %: the 15 s start anew. While a link is built nothing counts as a drop. After a decision: 60 s of rest.

**Stopping:** the queue is done, less than 20 s are left, a pick by hand, a stop, a lost connection: the build ends at once. One attempt number per pair: a late answer never changes the route, and of two picks at once the loser stops before opening anything.

**When a try fails:** the other host next, then the first one once more after 10 to 20 s. **Every try asks the sum and the 20 s again**, the wait included. Skipped for lack of time isn't a failure. Both failed and the router is slow: the hotspot is offered, with its price.

Speeds are measured with the running clock, never the one that can be set.

## 2. Who hosts

1. Only one can make 5 GHz: that one.
2. Both can, only one on the router's channel: that one.
3. The one that was faster for the way this file goes.
4. About the same: the better one overall, then the fuller battery. No history: either one.

- **From top to bottom; the first line that tells them apart decides.** Two things stand before it: a phone under 10 % battery hosts only if the other one can't make 5 GHz, and where lines 1 and 2 are equal, the host that needs no tap goes first.
- Several results: the middle one of this session, else of the latest day there is one. An old one never outvotes a newer day.
- History only answers this question, and gives the speed for the sum. This session counts fully, up to 7 days is a first guess.
- A failure never writes a host off: the other one first, 10 minutes at most, one success clears it. Our own faults, a missing tap or a lost connection don't count.
- A phone whose own hotspot is on doesn't host. Under 10 % battery the other one hosts when it can; picked by hand: that's offered before the start.

## 3. A current link (Wi-Fi Direct, a hotspot, one phone on the other's own hotspot)

- Files of every size use it at once. **A working link is never closed without a tap;** a sick one that Auto opened is no working link (below).
- **First Velox finds out what it is,** and never offers the kind they're on already. Not sure: "Direct link", and the hint names no route. That never holds a file up.
- Offers, always a question, never one measured slower in this session, always with the sum of section 1 (15 s saved, 20 s left, closing and the tap included; a minute saved when the other speed is only a hope), done again after the tap:
  - **too slow** (table above) for 10 s, no slow storage: the other host, then the hotspot. Once per session, then only a quiet button;
  - on Wi-Fi Direct: the other host when it's known to be about 20 % faster this way;
  - on a hotspot: Wi-Fi Direct when it's about as fast, because the internet comes back.
- **A link Auto opened, and that turned sick** (Milo's point; Eyad: yes, 2 January, 00:24)**:** under "too slow" for 10 s, no slow storage, and the router is known to be more than 10 % faster: the files go back to the router by themselves, as in the trial. A link made by hand: only the offer.
- Made by hand, it dies, and both phones are back on the router by themselves: the file goes on there. Not back: it waits, with a card.
- Nobody is asked to join a hotspot that's closed.

## 4. By hand

- **What the user did by hand, only the user changes,** inside Velox or outside it. Velox may offer, never act. A test of one route counts as by hand, Router too.
- It moves the tab on **both** devices as soon as the route works, with the host's name. A failed test, or the test of all routes, changes nothing.
- The two phones have **one** route and one pick between them, never one each: the newest pick counts, whoever made it, also over an older one. A phone in the background shows it when Velox is opened.
- On Router by hand: Wi-Fi Direct is offered when the sum says so.
- A pick with too little left: the file ends where it is, the pick counts from the next one, and the tab says so until then. Without a next file it ends like every pick (section 5).

## 5. Back to Auto

- **5 minutes of total inactivity, one shared clock for both devices** (Eyad, 00:24)**:** back on Auto, a pick by hand too. A link opened inside Velox is closed, on the router only the tab changes, a hotspot joined outside Velox isn't touched.
- Active: a file, a message, a test, a touch on the screen in Velox, on either device. In the background or screen off: inactive. A paused queue, or one that waits for space or the other phone, isn't active either: it goes on later where it was, on Auto.
- After 4 minutes the tab says "Back to Auto in 1 minute"; a touch is enough to stay. That's for whoever is looking; with the screen off it simply ends.
- Going back out of the chat resets at once, with a hint. During a file nothing counts as leaving.

## 6. Battery and questions

- Under 10 % and not charging: a yellow triangle on both phones, naming the phone. No question, no forecast, the file goes on.
- One question at a time, gone when it no longer matters. First what holds a file up, then what could cost something, last what's only about speed. **What Velox can decide safely it doesn't ask.**

## In the log

Every decision with its numbers, on one line: bytes left, the router's speed, the speed used for the other way and whether it was known or a hope, the setup time, the seconds saved, what was decided and why. Skipped tries and the verdict of a trial too. Without it nobody can tell from a log which part did what.

## Before it's switched on

Made-up speed curves, the same on Android and Windows: steady 25, steady 80, 25 to 80, 80 to 20, a slow decline, around 80 %, a dip of 2 s, slow storage, tiny files, several files, a queue that changes during the trial, a trial that's too short, a hope that's wrong, a pick by hand in the middle. Then the logs. Then, on real phones: **does building Wi-Fi Direct disturb a TDLS link?** And two pairs at once on one router: do they spoil each other's numbers? And is half the hope right off the router's channel?

15 s, 20 s, 8 s, 25 s and the hopes are reasoned from the logs, not proven. They stand in one place in the code.
