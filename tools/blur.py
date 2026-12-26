import json, os, re, subprocess, sys, time
sys.path.insert(0, os.path.dirname(__file__)); from seeds import seeds
P = "com.ashesremain.velox"; d = f"/data/data/{P}"
def sh(*a): r = subprocess.run(["adb", *a], capture_output=True, text=True); return r.stdout + r.stderr
def su(c): return sh("shell", c)
sh("root"); time.sleep(3); sh("wait-for-device"); time.sleep(50); su("settings put global hide_error_dialogs 1")
print(sh("install", "-r", "-g", "apk/app-release.apk")); su(f"appops set {P} MANAGE_EXTERNAL_STORAGE allow"); su(f"dumpsys deviceidle whitelist +{P}")
uid = su(f"stat -c %u {d}").strip(); os.makedirs("seed", exist_ok=True); now = int(time.time() * 1000)
json.dump({"id": "99999999-2222-3333-4444-000000000000", "name": "P30 Pro", "plat": "android", "events": seeds(now)}, open("seed/99999999-2222-3333-4444-000000000000.json", "w"))
open("seed/velox.xml", "w").write('<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map><boolean name="setup_done" value="true" /><string name="name">Eyad RM11</string></map>')
su(f"mkdir -p {d}/files/history {d}/shared_prefs"); sh("push", "seed/velox.xml", f"{d}/shared_prefs/velox.xml"); sh("push", "seed/99999999-2222-3333-4444-000000000000.json", f"{d}/files/history/")
su(f"chown -R {uid}:{uid} {d}/files {d}/shared_prefs; restorecon -R {d}")
def shot(n): open(f"shots/{n}.png", "wb").write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout); print("shot", n)
def find(t):
    for _ in range(4):
        su("uiautomator dump /sdcard/u.xml"); x = su("cat /sdcard/u.xml"); w = re.search(r'text="Wait"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
        if not w: break
        su(f"input tap {(int(w[1])+int(w[3]))//2} {(int(w[2])+int(w[4]))//2}"); time.sleep(4)
    m = re.search(r'(?:text|content-desc)="[^"]*' + re.escape(t) + r'[^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
    return ((int(m[1]) + int(m[3])) // 2, (int(m[2]) + int(m[4])) // 2) if m else None
def tap(t):
    p = find(t); print("tap", t, p)
    if p: su(f"input tap {p[0]} {p[1]}")
def join(on): su(f"touch {d}/files/fakejoin && chmod 666 {d}/files/fakejoin" if on else f"rm -f {d}/files/fakejoin"); time.sleep(3)
print("sdk", su("getprop ro.build.version.sdk").strip()); su(f"am start -n {P}/.MainActivity"); time.sleep(20)
if not find("P30 Pro"): tap("Show offline"); time.sleep(2)
tap("P30 Pro"); time.sleep(3); shot("1_chat"); join(True); shot("2_chat_join"); join(False)
tap("Speed test"); time.sleep(3); w, h = map(int, re.search(r"(\d+)x(\d+)", su("wm size")).groups()); su(f"input swipe {w//2} {int(h*.47)} {w//2} {int(h*.12)} 300"); time.sleep(2); shot("3_sheet")
join(True); shot("4_sheet_join"); su("settings put global low_power 1"); su("cmd battery unplug"); time.sleep(2); shot("5_saver_join"); join(False); shot("6_after")
join(True); su("input keyevent 3"); time.sleep(2); su(f"am start -n {P}/.MainActivity"); time.sleep(3); shot("7_came_back")
