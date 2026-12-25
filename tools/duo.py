"""Two virtual phones, both with Velox: a whole visit."""
import json, os, re, subprocess, time
P = "com.ashesremain.velox"; T0 = time.time()
def say(*a): print(f"[{time.time() - T0:5.0f}]", *a, flush=True)
class Dev:
    def __init__(s, avd, port, name):
        s.n = avd; s.id = f"emulator-{port}"; s.name = name
        s.p = subprocess.Popen(["emulator", "-avd", avd, "-port", str(port), "-no-window", "-gpu", "swiftshader_indirect", "-no-snapshot", "-no-audio", "-no-boot-anim", "-camera-back", "none", "-camera-front", "none", "-memory", "3072", "-cores", "2"], stdout=open(f"shots/{avd}_emu.txt", "w"), stderr=subprocess.STDOUT)
    def sh(s, *a, t=120):
        try: return subprocess.run(["adb", "-s", s.id, *a], capture_output=True, text=True, timeout=t).stdout
        except subprocess.TimeoutExpired: return ""
    def su(s, c, t=120): return s.sh("shell", c, t=t)
    def boot(s):
        end = time.time() + 300
        while s.su("getprop sys.boot_completed", t=10).strip() != "1":
            if s.p.poll() is not None or time.time() > end: raise SystemExit(f"{s.n} never booted: " + open(f"shots/{s.n}_emu.txt").read()[-600:])
            time.sleep(2)
        s.sh("root"); time.sleep(4); s.sh("wait-for-device"); say(s.n, "booted; Wi-Fi:", s.su("cmd wifi status | head -4").strip().replace("\n", " | ")[:300]); say(s.n, re.findall(r"inet (\S+).* (\S+)", s.su("ip -4 addr")))
    def setup(s):
        say(s.sh("install", "-r", "-g", "apk/app-release.apk", t=300).strip())
        s.su(f"appops set {P} MANAGE_EXTERNAL_STORAGE allow; appops set {P} SYSTEM_ALERT_WINDOW allow; dumpsys deviceidle whitelist +{P}; settings put global hide_error_dialogs 1; svc power stayon true; settings put system screen_off_timeout 1800000; svc bluetooth enable")
        for perm in ("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "NEARBY_WIFI_DEVICES", "POST_NOTIFICATIONS", "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "BLUETOOTH_ADVERTISE"): s.su(f"pm grant {P} android.permission.{perm}")
        d = f"/data/data/{P}"; uid = s.su(f"stat -c %u {d}").strip(); f = f"shots/{s.n}.xml"
        open(f, "w").write(f'<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map><boolean name="setup_done" value="true" /><string name="name">{s.name}</string></map>')
        s.su(f"mkdir -p {d}/shared_prefs"); s.sh("push", f, f"{d}/shared_prefs/velox.xml"); os.remove(f); s.su(f"chown -R {uid}:{uid} {d}/shared_prefs; restorecon -R {d}; logcat -c; am start -n {P}/.MainActivity")
    def shot(s, n):
        open(f"shots/{n}_{s.n}.png", "wb").write(subprocess.run(["adb", "-s", s.id, "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout)
    def ui(s):
        for _ in range(3):
            s.su("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml"); x = s.su("cat /sdcard/u.xml")
            if "responding" in x and 'text="Wait"' in x:
                w = re.search(r'text="Wait"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x); say(s.n, "emulator hung: Wait"); s.su(f"input tap {(int(w[1]) + int(w[3])) // 2} {(int(w[2]) + int(w[4])) // 2}"); time.sleep(3); continue
            if "<node" in x: return x
        return ""
    def find(s, t, exact=False):
        ms = re.findall(r'text="([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', s.ui()); ms = [m for m in ms if (m[0] == t if exact else t in m[0])]
        if not ms: return None
        m = ms[-1]; return (int(m[1]) + int(m[3])) // 2, (int(m[2]) + int(m[4])) // 2
    def tap(s, t, exact=False, tries=3):
        for _ in range(tries):
            p = s.find(t, exact)
            if p: s.su(f"input tap {p[0]} {p[1]}"); say(s.n, "tap", t, p); time.sleep(1.5); return True
            time.sleep(1.5)
        say(s.n, "NOT THERE:", t); return False
    def log(s): return s.su(f"cat /data/data/{P}/files/logs/*.log")
    def waitlog(s, pat, sec, since=0):
        end = time.time() + sec
        while time.time() < end:
            m = re.search(pat, s.log()[since:])
            if m: return m.group(0)
            time.sleep(1.5)
        return None
    def share(s, mb, name):
        s.su(f"dd if=/dev/urandom of=/sdcard/Download/{name} bs=1m count={mb}", t=300); s.su("content call --uri content://media --method scan_volume --arg external_primary"); time.sleep(3)
        i = re.search(r"_id=(\d+)", s.su(f"content query --uri content://media/external/file --projection _id:_display_name | grep {name}"))
        s.su(f"am start -a android.intent.action.SEND -t application/octet-stream --eu android.intent.extra.STREAM content://media/external/file/{i[1]} --grant-read-uri-permission -n {P}/.MainActivity"); time.sleep(3)
def step(t): say("=" * 6, t)
os.makedirs("shots", exist_ok=True)
a, b = Dev("a", 5554, "Alpha"), Dev("b", 5556, "Beta")
try:
    a.boot(); b.boot()
    ipb = re.search(r"inet (10\.\S+|192\.\S+)/\d+.*wlan0", b.su("ip -4 addr show wlan0")); say("b's wlan0:", ipb and ipb[1]); say("ping a → b:", a.su(f"ping -c 2 -W 2 {ipb[1]}" if ipb else "echo no ip").strip()[-160:])
    a.setup(); b.setup(); say("a sees b:", a.waitlog(r"heard Beta.*|.*Beta.*", 60)); time.sleep(15); a.shot("1"); b.shot("1"); say("listed:", a.find("Beta"), b.find("Alpha"))
    step("small file, first contact"); n = len(a.log()); a.share(4, "small.bin"); a.shot("2"); a.tap("Beta"); a.shot("2b"); a.tap("Send", True); time.sleep(6); b.shot("3"); a.shot("3"); b.tap("Accept", True, 12); r = a.waitlog(r"Sent 1 file.*small.bin", 90, n); say("small:", r); a.shot("4"); b.shot("4")
    def send(name, mb, route, sec):
        n = len(a.log()); a.share(mb, name); a.tap("Beta"); a.tap(route, True) if route != "Auto" else a.tap("Auto", True); time.sleep(1); p = a.find("Send over") or a.find("Send", True); say("button", p); a.su(f"input tap {p[0]} {p[1]}"); return n
    step("Wi-Fi Direct picked, 60 MB"); n = send("big.bin", 60, "Wi-Fi Direct", 0); time.sleep(12); a.shot("6"); say("big:", a.waitlog(r"Sent 1 file.*big.bin", 200, n)); time.sleep(3); a.shot("7"); b.shot("7")
    step("leaving the chat asks"); n = len(a.log()); a.su("input keyevent 4"); time.sleep(3); a.shot("8"); a.tap("Disconnect", True); time.sleep(1); a.shot("9"); say("closed:", a.waitlog(r"closing .*", 20, n)); time.sleep(8); a.shot("10"); b.shot("10"); say("group addresses left:", a.su("ip -4 addr").count("192.168.49."), b.su("ip -4 addr").count("192.168.49."))
    step("a second visit: Auto, 40 MB"); n = send("auto.bin", 40, "Auto", 0); time.sleep(12); a.shot("11"); say("auto:", a.waitlog(r"Sent 1 file.*auto.bin", 200, n)); say(re.findall(r"\[auto\].*", a.log()[n:])[:3]); a.shot("12")
    step("cut in the middle, 80 MB"); n = send("cut.bin", 80, "Wi-Fi Direct", 0); say("up:", a.waitlog(r"Now on Wi-Fi Direct.*", 60, n)); time.sleep(8); b.su("svc wifi disable"); time.sleep(6); a.shot("13"); b.su("svc wifi enable"); say("cut:", a.waitlog(r"Sent 1 file.*cut.bin", 240, n)); a.shot("14"); b.shot("14")
    step("killed with a pick, started again"); n = len(a.log()); a.su(f"am force-stop {P}"); time.sleep(3); a.su(f"am start -n {P}/.MainActivity"); time.sleep(15); say(a.waitlog(r".*from last time.*", 5, n)); a.tap("Beta"); time.sleep(2); a.shot("15"); b.shot("15"); say("route on a:", "Auto" if a.find("Auto") else "NOT Auto")
    step("a message while the other one has no Wi-Fi"); b.su("svc wifi disable"); time.sleep(12); n = len(a.log()); a.tap("Message"); a.su("input text hello_over_bluetooth"); time.sleep(1); a.shot("16"); w = a.find("hello_over"); a.su(f"input tap 1010 {w[1] if w else 2200}"); say("bt:", a.waitlog(r"\[bt\].*message.*", 60, n)); time.sleep(3); a.shot("17"); b.su("svc wifi enable"); time.sleep(15); b.shot("17"); a.su("input keyevent 4"); time.sleep(1); a.su("input keyevent 4"); time.sleep(2)
    step("speed test, all routes"); a.su(f"am start -n {P}/.MainActivity"); time.sleep(3); a.find("Speed test") or a.tap("Beta"); n = len(a.log()); a.tap("Speed test", True); time.sleep(3); a.shot("20"); a.tap("Test", True) or a.tap("Start"); r = None; k = 0
    for _ in range(30):
        r = a.waitlog(r"Race finished.*|Done:.*|Fastest.*", 6, n)
        if r: break
        for d in (a, b):
            if d.find("Skip hotspot"): d.shot(f"21_{k}"); k += 1; d.tap("Skip hotspot")
            elif d.find("Device to use") or d.find("wants to use a temporary"): d.shot(f"21s_{k}"); k += 1; d.tap("DIRECT-") or d.tap("AndroidShare"); d.tap("Connect", True)
            elif d.find("Something came up"): d.tap("OK", True)
    say("test:", r); time.sleep(5); a.shot("22"); b.shot("22"); say(re.findall(r"\[test\].*MB/s.*", a.log()[n:])[-12:]); a.su("input keyevent 4"); time.sleep(1); a.shot("23")
    step("Hotspot picked, 60 MB"); n = send("hs.bin", 60, "Hotspot", 0)
    for _ in range(12):
        time.sleep(3)
        for d in (a, b):
            if d.find("Device to use") or d.find("wants to use a temporary"): d.shot("18s"); d.tap("DIRECT-") or d.tap("AndroidShare"); d.tap("Connect", True)
    a.shot("18"); b.shot("18"); say("hotspot:", a.waitlog(r"Sent 1 file.*hs.bin", 150, n)); time.sleep(2); a.shot("19")
except Exception:
    import traceback; traceback.print_exc()
for d in (a, b):
    open(f"shots/{d.n}_log.txt", "w").write(d.log()); open(f"shots/{d.n}_logcat.txt", "w").write(d.sh("logcat", "-d", "-t", "1500", "*:W")); say(d.n, "crash:", d.su(f"cat /data/data/{P}/files/crash*.txt") or "none"); d.p.kill()
