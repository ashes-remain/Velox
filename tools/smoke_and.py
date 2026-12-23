import json, os, re, subprocess, sys, time
sys.path.insert(0, os.path.dirname(__file__))
P = "com.ashesremain.velox"
def sh(*a, check=False): return subprocess.run(["adb", *a], capture_output=True, text=True, check=check).stdout
def su(c): return sh("shell", c)
os.makedirs("shots", exist_ok=True)
sh("root"); time.sleep(3); sh("wait-for-device")
apk = [f for f in os.listdir("apk") if f.endswith(".apk")][0]
print(sh("install", "-r", "-g", "apk/" + apk))
su(f"appops set {P} MANAGE_EXTERNAL_STORAGE allow"); su(f"dumpsys deviceidle whitelist +{P}")
for perm in ("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "NEARBY_WIFI_DEVICES", "POST_NOTIFICATIONS", "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "BLUETOOTH_ADVERTISE"): su(f"pm grant {P} android.permission.{perm}")
uid = re.search(r"userId=(\d+)", su(f"dumpsys package {P}")).group(1); d = f"/data/data/{P}"
now = int(time.time() * 1000); os.makedirs("seed", exist_ok=True)
for n, plat in (("OnePlus CPH2749", "android"), ("Dell all in one", "windows"), ("Huawei P30 Pro", "android")):
    i = "11111111-2222-3333-4444-" + n[:4].encode().hex().ljust(12, "0")
    json.dump({"id": i, "name": n, "plat": plat, "events": [{"k": "text", "mine": False, "text": "hello", "time": now - 86400000}]}, open(f"seed/{i}.json", "w"))
open("seed/velox.xml", "w").write('<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map><boolean name="setup_done" value="true" /><string name="name">Eyad RM11</string></map>')
su(f"mkdir -p {d}/files/history {d}/shared_prefs"); sh("push", "seed/velox.xml", f"{d}/shared_prefs/velox.xml")
for f in os.listdir("seed"):
    if f.endswith(".json"): sh("push", "seed/" + f, f"{d}/files/history/{f}")
su(f"chown -R {uid}:{uid} {d}/files {d}/shared_prefs; restorecon -R {d}")
def shot(n):
    with open(f"shots/and_{n}.png", "wb") as o: o.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
    print("shot", n)
def find(t):
    su("uiautomator dump /sdcard/u.xml"); x = su("cat /sdcard/u.xml")
    m = re.search(r'text="[^"]*' + re.escape(t) + r'[^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
    return ((int(m[1]) + int(m[3])) // 2, (int(m[2]) + int(m[4])) // 2) if m else None
def tap(t):
    p = find(t); print("tap", t, p)
    if p: su(f"input tap {p[0]} {p[1]}")
def running(): return su(f"pidof {P}").strip()
su("logcat -c"); su(f"am start -n {P}/.MainActivity"); time.sleep(12); shot("0_start"); time.sleep(20)
sh("forward", "tcp:47701", "tcp:47701")
from fakepeer import scenario
try:
    scenario(shot, tap)
    su("input keyevent 4"); time.sleep(2); shot("7_home_after"); tap("Show offline"); time.sleep(2); shot("8_offline_open")
except Exception:
    import traceback; traceback.print_exc(); shot("error")
# Swiping Velox away = Quit; an old notification button after that must not bring it back.
print("running before the swipe:", running()); su("input keyevent 187"); time.sleep(3)
w, h = map(int, re.search(r"(\d+)x(\d+)", su("wm size")).groups()); su(f"input swipe {w//2} {h//2} {w//2} {h//10} 200"); time.sleep(6)
print("running after the swipe:", running() or "no")
print(su(f"am startservice -n {P}/.VeloxService -a pause_all")); time.sleep(5); print("after an old notification button:", running() or "no")
su(f"am start -n {P}/.MainActivity"); time.sleep(8); print("opened again:", running() or "no"); shot("9_reopened")
print("quit flag log:\n", su(f"cat {d}/files/logs/*.log | grep -E 'service|crash|p2p|prep|battery' | tail -40")); print("crash:", su(f"cat {d}/files/crash*.txt") or "none")
open("shots/and_log.txt", "w").write(su(f"cat {d}/files/logs/*.log")); open("shots/and_logcat.txt", "w").write(sh("logcat", "-d", "-t", "600", "*:E"))
