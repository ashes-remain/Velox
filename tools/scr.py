import os, re, subprocess, sys, time
sys.path.insert(0, "tools"); P = "com.ashesremain.velox"
def sh(*a, t=120):
    try: r = subprocess.run(["adb", *a], capture_output=True, text=True, timeout=t); return r.stdout + r.stderr
    except subprocess.TimeoutExpired: return ""
def su(c): return sh("shell", c)
sh("root"); time.sleep(4); sh("wait-for-device"); time.sleep(30); su("settings put global hide_error_dialogs 1; svc power stayon true")
print("install", sh("install", "-g", "apk/app-release.apk", t=300).strip()); d = f"/data/data/{P}"
su(f"appops set {P} MANAGE_EXTERNAL_STORAGE allow; appops set {P} SYSTEM_ALERT_WINDOW allow; dumpsys deviceidle whitelist +{P}"); uid = su(f"stat -c %u {d}").strip()
open("v.xml", "w").write('<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map><boolean name="setup_done" value="true" /><string name="name">Eyad RM11</string></map>')
su(f"mkdir -p {d}/shared_prefs"); sh("push", "v.xml", f"{d}/shared_prefs/velox.xml"); su(f"chown -R {uid}:{uid} {d}/shared_prefs; restorecon -R {d}")
def shot(n): open(f"shots/{n}.png", "wb").write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout); print("shot", n, flush=True)
def nodes():
    for _ in range(3):
        su("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml"); x = su("cat /sdcard/u.xml")
        if "responding" in x and 'text="Wait"' in x: w = re.search(r'text="Wait"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x); su(f"input tap {(int(w[1])+int(w[3]))//2} {(int(w[2])+int(w[4]))//2}"); time.sleep(3); continue
        if "<node" in x: break
    return [(m[1] or m[2], (int(m[3]) + int(m[5])) // 2, (int(m[4]) + int(m[6])) // 2) for m in re.finditer(r'text="([^"]*)"[^>]*?content-desc="([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)]
def tap(t, exact=True, last=True, tries=4):
    for _ in range(tries):
        p = [n for n in nodes() if (n[0] == t if exact else t in n[0])]
        if p: q = p[-1 if last else 0]; su(f"input tap {q[1]} {q[2]}"); print("tap", t, flush=True); time.sleep(1.5); return True
        time.sleep(1.5)
    print("NOT THERE", t, [n[0] for n in nodes()][:30], flush=True); return False
su(f"am start -n {P}/.MainActivity"); time.sleep(15); sh("forward", "tcp:47701", "tcp:47701")
from fakepeer import *
a = Peer("P30 Pro", "android", "0.2.5"); time.sleep(3); a.knock(); time.sleep(3); tap("Accept"); time.sleep(1); print("open:", a.gate("open", 5))
a.msg("Short one"); a.msg("Here is a longer message that certainly wraps to a second line on this phone, so the three dots have to stay visible")
a.msg("Log line\n" * 30)
x = str(uuid.uuid4()); f = [("Movie night.mkv", 9_000_000)]; r = a.offer(x, f[0][0], f); print("offer", r and r["t"]); a.data(x, f, r or {}, 30); j = a.wait("done:" + x, 20); print("done", j and j.get("ok"))
a.send({"t": "test_line", "text": "━━━━━━ Test 7 · 04:20 · All routes ━━━━━━", "no": 1, "run": "zz", "left": 90})
a.send({"t": "test_line", "text": "Route 1/3: Router", "no": 2, "run": "zz", "left": 90}); a.send({"t": "test_line", "text": "Router: measuring upload, then download (about 6 s)…", "no": 3, "run": "zz", "left": 80})
a.send({"t": "test_line", "text": "Router · measured: up 17.9 MB/s / down 14.8 MB/s", "no": 4, "run": "zz", "left": 70}); a.send({"t": "test_line", "text": "Router: up 17.9 MB/s / down 14.8 MB/s", "no": 5, "run": "zz", "left": 60})
a.send({"t": "test_line", "text": "Route 2/3: Wi-Fi Direct", "no": 6, "run": "zz", "left": 50}); a.send({"t": "test_line", "text": "Wi-Fi Direct · P30 Pro hosts: setting up…", "no": 7, "run": "zz", "left": 50}); time.sleep(3); shot("1_home_other_tests")
time.sleep(32); shot("1b_still_after_35s"); tap("P30 Pro"); time.sleep(3); shot("2_chat_test")
a.send({"t": "join_wait", "ssid": "DIRECT-vx-ABCD", "on": True, "hb": True, "wid": "w1"}); time.sleep(2.5); shot("3_join_there"); a.send({"t": "join_wait", "ssid": "DIRECT-vx-ABCD", "on": False, "hb": True, "wid": "w1"}); time.sleep(1); a.send({"t": "test_end", "mid": "e1"}); time.sleep(2)
su("input keyevent 4"); time.sleep(2); shot("4_chat")
su("input swipe 500 700 500 1700 300"); time.sleep(1); shot("5_dots")
su("input swipe 500 1700 500 300 200"); time.sleep(1)
tap("Folder", tries=2) or tap("Show in folder", False); time.sleep(6); shot("6_folder"); print("in front:", re.findall(r"(?:mResumedActivity|topResumedActivity)[^\n]*", su("dumpsys activity activities"))[:2])
su(f"am start -n {P}/.MainActivity"); time.sleep(3)
tap("More", last=False); time.sleep(1); shot("7_menu"); su("input keyevent 4"); time.sleep(1)
su("content call --uri content://media --method scan_volume --arg external_primary"); i = re.search(r"_id=(\d+)", su("content query --uri content://media/external/file --projection _id:_display_name | grep Movie"))
if i: su(f"am start -a android.intent.action.SEND -t application/octet-stream --eu android.intent.extra.STREAM content://media/external/file/{i[1]} --grant-read-uri-permission -n {P}/.MainActivity"); time.sleep(4); shot("8_sendto")
su("svc wifi disable"); time.sleep(2)
print(su(f"cat {d}/files/logs/*.log | grep -iE 'open|folder|files app|test\\]' | tail -30")); print("crash:", su(f"cat {d}/files/crash*.txt"))
