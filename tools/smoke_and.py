import json, os, re, subprocess, sys, time
sys.path.insert(0, os.path.dirname(__file__))
P = "com.ashesremain.velox"
def sh(*a, check=False): return subprocess.run(["adb", *a], capture_output=True, text=True, check=check).stdout
def su(c): return sh("shell", c)
os.makedirs("shots", exist_ok=True)
sh("root"); time.sleep(3); sh("wait-for-device"); su("settings put global hide_error_dialogs 1"); time.sleep(20)
apk = [f for f in os.listdir("apk") if f.endswith(".apk")][0]
print(sh("install", "-r", "-g", "apk/" + apk))
su(f"appops set {P} MANAGE_EXTERNAL_STORAGE allow"); su(f"dumpsys deviceidle whitelist +{P}")
for perm in ("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "NEARBY_WIFI_DEVICES", "POST_NOTIFICATIONS", "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "BLUETOOTH_ADVERTISE"): su(f"pm grant {P} android.permission.{perm}")
uid = su(f"stat -c %u /data/data/{P}").strip(); d = f"/data/data/{P}"
now = int(time.time() * 1000); os.makedirs("seed", exist_ok=True)
for n, plat in (("OnePlus CPH2749", "android"), ("Dell all in one", "windows"), ("Huawei P30 Pro", "android")):
    i = "11111111-2222-3333-4444-" + n[:4].encode().hex().ljust(12, "0")
    json.dump({"id": i, "name": n, "plat": plat, "events": [{"k": "text", "mine": False, "text": "hello", "time": now - 86400000}]}, open(f"seed/{i}.json", "w"))
from seeds import seeds
json.dump({"id": "99999999-2222-3333-4444-000000000000", "name": "LOSTREALMX", "plat": "windows", "events": seeds(now)}, open("seed/99999999-2222-3333-4444-000000000000.json", "w"))
open("seed/velox.xml", "w").write('<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map><boolean name="setup_done" value="true" /><string name="name">Eyad RM11</string></map>')
su(f"mkdir -p {d}/files/history {d}/shared_prefs"); sh("push", "seed/velox.xml", f"{d}/shared_prefs/velox.xml")
for f in os.listdir("seed"):
    if f.endswith(".json"): sh("push", "seed/" + f, f"{d}/files/history/{f}")
su(f"chown -R {uid}:{uid} {d}/files {d}/shared_prefs; restorecon -R {d}")
def shot(n):
    with open(f"shots/and_{n}.png", "wb") as o: o.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
    print("shot", n)
def find(t, exact=False):
    su("uiautomator dump /sdcard/u.xml"); x = su("cat /sdcard/u.xml")
    if "isn't responding" in x or "isn&apos;t responding" in x:
        w = re.search(r'text="Wait"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x); print("emulator hung, Wait"); su(f"input tap {(int(w[1]) + int(w[3])) // 2} {(int(w[2]) + int(w[4])) // 2}"); time.sleep(3); return find(t, exact)
    q = "" if exact else r'[^"]*'
    m = re.search(r'text="' + q + re.escape(t) + q + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
    return ((int(m[1]) + int(m[3])) // 2, (int(m[2]) + int(m[4])) // 2) if m else None
def tap(t, exact=False):
    p = find(t, exact); print("tap", t, p)
    if p: su(f"input tap {p[0]} {p[1]}")
def dots(name):
    w, h = map(int, re.search(r"(\d+)x(\d+)", su("wm size")).groups()); su(f"input tap {int(w * .945)} {int(h * .073)}"); time.sleep(2); shot(name)
def running(): return su(f"pidof {P}").strip()
su("settings put global hide_error_dialogs 1"); su("logcat -c"); su(f"am start -n {P}/.MainActivity"); time.sleep(12); shot("0_start"); time.sleep(20)
sh("forward", "tcp:47701", "tcp:47701")
from fakepeer import scenario
try:
    scenario(shot, tap, lambda t, m=False: (tap(t), time.sleep(1)))
    dots("7a_menu"); su("input keyevent 4"); time.sleep(1)
    su("input keyevent 4"); time.sleep(2); shot("7_home_after"); tap("Show offline"); time.sleep(2); shot("8_offline_open")
except Exception:
    import traceback; traceback.print_exc(); shot("error")
try:
    su("input keyevent 4"); time.sleep(1); tap("Keep running"); time.sleep(1); su(f"am start -n {P}/.MainActivity"); time.sleep(2)
    w, h = map(int, re.search(r"(\d+)x(\d+)", su("wm size")).groups())
    def up(): su(f"input swipe {w//2} {h*2//3} {w//2} {h//4} 300"); time.sleep(1)
    for _ in range(3):
        if find("LOSTREALMX"): break
        up()
    tap("LOSTREALMX"); time.sleep(3); shot("20_results"); tap("Compare with"); time.sleep(2); shot("21_compare"); su("input keyevent 4"); time.sleep(1)
    sh("forward", "--remove", "tcp:47701"); print("redir:", sh("emu", "redir", "add", "udp:47700:47700"))
    from receiver import PC
    pc = PC(mbps=12, cut_at=70_000_000); time.sleep(14); shot("30_pc_online")
    def share(size, name):
        su(f"dd if=/dev/urandom of=/sdcard/Download/{name} bs=1m count={size}"); su("content call --uri content://media --method scan_volume --arg external_primary"); time.sleep(4)
        q = su(f"content query --uri content://media/external/file --projection _id:_display_name | grep {name}"); i = re.search(r"_id=(\d+)", q)
        su(f"am start -a android.intent.action.SEND -t application/octet-stream --eu android.intent.extra.STREAM content://media/external/file/{i[1]} --grant-read-uri-permission -n {P}/.MainActivity"); time.sleep(4)
    print("== picked Hotspot, the PC can't; the connection is cut in the middle")
    share(240, "movie1.bin"); shot("22_sendto"); tap("Zeta PC"); time.sleep(2); tap("Hotspot"); time.sleep(1); shot("23_route"); tap("Send over"); time.sleep(5); shot("23b_waiting_to_accept"); time.sleep(9); shot("24_sending"); time.sleep(20); shot("25_later")
    for _ in range(12):
        if any(x["ok"] for x in pc.x.values()): break
        time.sleep(5)
    time.sleep(3); shot("26_done"); print("arrived:", [(x["ok"], x["bytes"], x["offers"]) for x in pc.x.values()])
    print("== Auto, 260 MB"); pc.mbps = 30
    share(260, "movie2.bin"); tap("Zeta PC"); time.sleep(1); tap("Auto"); time.sleep(1); tap("Send", True); time.sleep(8); shot("27_auto"); time.sleep(15); shot("28_auto_done"); print("arrived:", [(x["ok"], x["bytes"], x["offers"]) for x in pc.x.values()])
except Exception:
    import traceback; traceback.print_exc(); shot("error2")
# Quit (what the Quit button sends), then an old notification button: Velox must stay away.
def old_button(): su(f"am startservice -n {P}/.VeloxService -a pause_all"); time.sleep(5); print("  after an old notification button:", running() or "no", "| service:", "yes" if "VeloxService" in su(f"dumpsys activity services {P}") else "no")
print("running:", running()); print(su(f"am startservice -n {P}/.VeloxService -a stop")); time.sleep(6)
print("after Quit:", running() or "no", "| service:", "yes" if "VeloxService" in su(f"dumpsys activity services {P}") else "no"); old_button()
su(f"am start -n {P}/.MainActivity"); time.sleep(9); print("opened again: service", "yes" if "VeloxService" in su(f"dumpsys activity services {P}") else "no"); shot("9_reopened")
t = re.search(r"Task\{\w+ #(\d+)[^\n]*" + P, su("dumpsys activity activities")); print("task", t and t[1])
w, h = map(int, re.search(r"(\d+)x(\d+)", su("wm size")).groups())
su("input keyevent 187"); time.sleep(5); shot("10_recents"); su(f"input swipe {w//2} {h//2} {w//2} {h//12} 150"); time.sleep(7); shot("11_swiped")
print("after swiping it away: service", "yes" if "VeloxService" in su(f"dumpsys activity services {P}") else "no"); old_button()
print("quit flag log:\n", su(f"cat {d}/files/logs/*.log | grep -E 'service|quit|crash|battery|swipe' | tail -40")); print("crash:", su(f"cat {d}/files/crash*.txt") or "none")
open("shots/and_log.txt", "w").write(su(f"cat {d}/files/logs/*.log")); open("shots/and_logcat.txt", "w").write(sh("logcat", "-d", "-t", "600", "*:E"))
