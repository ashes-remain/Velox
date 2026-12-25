import hashlib, os, re, subprocess, time, urllib.request, cv2
P = "com.ashesremain.velox"
def sh(*a): r = subprocess.run(["adb", *a], capture_output=True, text=True); return r.stdout + r.stderr
def su(c): return sh("shell", c)
sh("root"); time.sleep(3); sh("wait-for-device"); time.sleep(60); su("settings put global hide_error_dialogs 1")
apk = "apk/" + [f for f in os.listdir("apk") if f.endswith(".apk")][0]; want = hashlib.sha256(open(apk, "rb").read()).hexdigest()
print("install", sh("install", "-g", apk))
su(f"appops set {P} MANAGE_EXTERNAL_STORAGE allow"); su(f"dumpsys deviceidle whitelist +{P}")
uid = su(f"stat -c %u /data/data/{P}").strip(); d = f"/data/data/{P}"
open("v.xml", "w").write('<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map><boolean name="setup_done" value="true" /><string name="name">Eyad RM11</string></map>')
su(f"mkdir -p {d}/shared_prefs"); sh("push", "v.xml", f"{d}/shared_prefs/velox.xml"); su(f"chown -R {uid}:{uid} {d}/shared_prefs; restorecon -R {d}")
def shot(n):
    open(f"shots/get_{n}.png", "wb").write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
    t, *_ = cv2.QRCodeDetector().detectAndDecode(cv2.imread(f"shots/get_{n}.png")); print("shot", n, "| QR says:", t or "-"); return t
def find(t):
    for _ in range(4):
        su("uiautomator dump /sdcard/u.xml"); x = su("cat /sdcard/u.xml")
        w = re.search(r'text="Wait"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
        if not w: break
        print("the emulator hung: Wait"); su(f"input tap {(int(w[1]) + int(w[3])) // 2} {(int(w[2]) + int(w[4])) // 2}"); time.sleep(4)
    m = re.findall(r'text="[^"]*' + re.escape(t) + r'[^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
    return [((int(a) + int(c)) // 2, (int(b) + int(e)) // 2) for a, b, c, e in m]
def tap(t, last=False):
    p = find(t); print("tap", t, p)
    if p: q = p[-1 if last else 0]; su(f"input tap {q[0]} {q[1]}")
    return bool(p)
W, H = map(int, re.search(r"(\d+)x(\d+)", su("wm size")).groups())
su(f"am start -n {P}/.MainActivity"); time.sleep(20); find("x"); shot("0_home"); tap("Settings"); time.sleep(3); shot("1_settings")
n = 0
while not find("Share Velox") and n < 8: su(f"input swipe {W//2} {H*3//4} {W//2} {H//3} 400"); time.sleep(1); n += 1
su(f"input swipe {W//2} {H*3//4} {W//2} {H//2} 400"); time.sleep(1); print("swipes down in Settings to reach it:", n); shot("2_share_row")
tap("Share Velox", True); time.sleep(4); url = shot("3_dialog")
sh("forward", "tcp:47701", "tcp:47701")
def get(path): 
    r = urllib.request.urlopen("http://127.0.0.1:47701" + path, timeout=30); b = r.read(); print(path, r.status, r.headers.get("Content-Type"), r.headers.get("Content-Disposition"), len(b)); return b
b = get("/velox.apk"); print("the same file as the release:", hashlib.sha256(b).hexdigest() == want); open("got.apk", "wb").write(b); print("page ok:", b"Download Velox" in get("/"))
if tap("No shared Wi-Fi"):
    for _ in range(12):
        time.sleep(3)
        if find("Next: download") or find("Try again"): break
    shot("4_hotspot"); 
    if tap("Next: download"): time.sleep(2); shot("5_hotspot_download")
tap("Share via"); time.sleep(4); shot("6_share_via"); su("input keyevent 4")
print("log:", su(f"cat {d}/files/logs/*.log | grep -iE 'apk|lohs|hotspot' | tail -15"))
print("uninstall", sh("uninstall", P)); print("install the copy that came from the phone:", sh("install", "-g", "got.apk")); su(f"am start -n {P}/.MainActivity"); time.sleep(10); shot("7_copy_runs"); print("running:", su(f"pidof {P}").strip())
