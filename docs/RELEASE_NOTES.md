**Velox 0.1.9 beta: the reliability release**

**Install**
- Android 8+: download the `.apk`, open it, allow installing from this source.
- Windows 10/11 (64-bit): download the `.exe` and run it (SmartScreen: "More info" → "Run anyway").

**What changed**
- Every speed test ends within **90 s** (router ≤ 10 s, Wi-Fi Direct ≤ 35 s, hotspot ≤ 35 s). A **Stop** button ends it at once and undoes what it set up. Phone and PC.
- **Wi-Fi Direct between phones**: either phone can host; the way that works for a pair is remembered and tried first. Group names stay the same, so Android asks for approval only once.
- **Hotspot between phones**, the way Feem and Zapya do it: a Wi-Fi Direct group used as a hotspot first, Android's local hotspot second, either phone hosting.
- The host is always found from the joined network's **gateway** (no more mobile-data mix-ups), and connections are **pinned to that network**.
- Joining by hand is noticed by the network itself, not its name. Android's join screen is marked broken only after two failures.
- Every new link must answer within 2 s before it's used. Dead links stop the test within seconds.
- Both phones keep the test results. Stream counts are saved **per device** (at least 4 for big jobs otherwise).
- A route switch before a transfer gets 25 s at most, then the file goes over the router.
- **More → Copy debug log** on the speed screen (phone and PC).

**Test checklist** (start each one from **both** sides)
1. Red Magic ↔ OnePlus: All routes. Wi-Fi Direct and Hotspot both work, in under 90 s.
2. Red Magic ↔ S9 Ultra: the same.
3. OnePlus ↔ S9 Ultra: the same.
4. P30 ↔ PC: All routes from the PC, then PC hotspot picked by hand (join it by hand if Android's screen fails).
5. Press Stop in the middle of a test: it stops within a second or two, and both phones are back on the router.
6. Send a big file right after a test from the *other* phone: it switches to the fast route by itself.
7. Anything odd: More → Copy debug log, and paste it.
