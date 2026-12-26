# Tools for building and checking outside of GitHub
Written for a cloud workspace (Ubuntu, Java 21) without Android Studio or Windows.

- **a.sh**: compiles the Android app. Needs `/opt/gradle` (8.14.3) and an Android SDK in `/opt/tools/sdk` (platforms 35 and 36, build-tools 35.0.0). Last line "android exit 0" = fine. Call with `2>/dev/null`.
- **w.sh**: compiles the Windows app on Linux. Needs the .NET SDK 8.0.4xx in `/opt/tools/dotnet`. Last line "windows exit 0" = fine.
- **res.sh**: fetches the results of a run-through from its `shots-*` branch.
- **patch.py**: exact replacements in many files at once (`from patch import *`).

If Maven Central answers 429, use the mirror `https://maven-central.storage-download.googleapis.com/maven2` in `~/.gradle/init.d/`.

## Run-throughs on GitHub's machines
A push to one of these branches starts it, the results land on the branch next to it. Merge `main` into it first.

| Branch | What | Results |
|---|---|---|
| `test/duo` | two virtual Android 15 phones talking to each other (`tools/duo.py`): forgetting, files with cuts, Wi-Fi Direct, whole tests | `shots-duo` |
| `test/cutwin` | the real Windows app against a fake phone (`tools/fakepeer.py`, `trust_win.py`, `cuts_win.py`) | `shots-cutwin` |
| `test/look` | drawings of the new look with the real app code (`tools/look`), PC speed panel | `shots-win`, `shots-and` |
| `test/screens` | the phone's screens on Android 10, 14 and 16 (`tools/scr.py`) | `shots-scr29`, `34`, `36` |

What they can't show: real speeds, Bluetooth between two devices, TDLS, vendors' own Wi-Fi quirks. The virtual phones' Wi-Fi sometimes drops under load; that's theirs, not Velox's.
