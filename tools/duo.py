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
    D = "/sdcard/Download/Velox"
    def make(d, name, mb): d.su(f"mkdir -p /sdcard/T; dd if=/dev/urandom of=/sdcard/T/{name} bs=1m count={mb}; touch -t 202612010101 /sdcard/T/{name}", t=300)
    def go(names): n = len(a.log()); a.su(f"am start -n {P}/.MainActivity --es vx 'Beta|" + ";".join("/sdcard/T/" + x for x in names) + "'"); return n
    def same(names):
        ok = True
        for x in names:
            m1 = a.su(f"md5sum /sdcard/T/{x}", t=300).split(" ")[0]; m2 = b.su(f"md5sum {D}/{x}", t=300).split(" ")[0]
            if m1 != m2 or not m1: ok = False; say("  DIFFERENT", x, m1, m2)
        say("compared", len(names), "files:", "ALL THE SAME" if ok else "NOT THE SAME"); return ok
    def pct(n):
        x = a.ui(); m = re.findall(r'(\d+) ?%', x); return int(m[-1]) if m else -1
    def until(p, sec):
        end = time.time() + sec
        while time.time() < end:
            v = pct(0)
            if v >= p: return v
            time.sleep(1)
        return -1
    def drop(d, on, ifc): d.su(f"iptables -{'I' if on else 'D'} INPUT -i {ifc} -p tcp -j DROP; iptables -{'I' if on else 'D'} OUTPUT -o {ifc} -p tcp -j DROP")
    step("five files, one there already, cut three times")
    N = ["f1.bin", "f2.bin", "f3.bin", "f4.bin", "f5.bin"]; Z = [30, 6, 25, 8, 35]
    for x, z in zip(N, Z): make(a, x, z)
    n = go(["f4.bin"]); say("first one:", a.waitlog(r"Sent 1 file.*", 90, n)); time.sleep(3)
    n = go(N); say("at", until(20, 90), "%: force stop on a"); a.su(f"am force-stop {P}"); time.sleep(5); b.shot("f1"); a.su(f"am start -n {P}/.MainActivity"); time.sleep(4); a.shot("f1b")
    say("at", until(45, 150), "%: b's Wi-Fi off 10 s"); b.su("svc wifi disable"); time.sleep(10); a.shot("f2"); b.su("svc wifi enable")
    say("at", until(70, 240), "%: b hears nothing for 20 s"); drop(b, 1, "wlan0"); time.sleep(20); a.shot("f3"); drop(b, 0, "wlan0"); t = time.time()
    say("five:", a.waitlog(r"Sent 5 files.*", 240, n), "after", round(time.time() - t), "s"); time.sleep(3); a.shot("f4"); b.shot("f4"); same(N)
    print("\n".join(l for l in a.log()[n:].split("\n") if re.search(r"\[(xfer|send|sync|bt|home|route)\]", l))[:7000])
    step("210 MB on Auto: both at once, the new link cut after the change-over"); make(a, "big.bin", 210); n = go(["big.bin"])
    for q in range(60):
        r = re.search(r"carries test.*without a stop.*", a.log()[n:])
        if r: break
        time.sleep(1)
    say("changed over:", r and r.group(0)); time.sleep(15); a.shot("g1"); b.shot("g1"); say("cut the group"); 
    for i in ("p2p-wlan0-0", "p2p-wlan0-1", "p2p-wlan0-2", "p2p-wlan0-3"): drop(b, 1, i)
    drop(b, 1, "p2p+"); time.sleep(25); a.shot("g2")
    for i in ("p2p-wlan0-0", "p2p-wlan0-1", "p2p-wlan0-2", "p2p-wlan0-3"): drop(b, 0, i)
    drop(b, 0, "p2p+"); say("big:", a.waitlog(r"Sent 1 file.*", 400, n)); same(["big.bin"]); a.shot("g3"); b.shot("g3")
    print("\n".join(l for l in a.log()[n:].split("\n") if not re.search(r"\[(battery)\]", l))[:9000])
    step("a second big one: a fail must not block it"); make(a, "big2.bin", 205); n = go(["big2.bin"]); say("big2:", a.waitlog(r"Sent 1 file.*", 400, n)); same(["big2.bin"]); print("\n".join(l for l in a.log()[n:].split("\n") if re.search(r"\[(xfer|auto|route|p2p|home)\]", l))[:5000])
except Exception:
    import traceback; traceback.print_exc()
for d in (a, b):
    open(f"shots/{d.n}_log.txt", "w").write(d.log()); open(f"shots/{d.n}_logcat.txt", "w").write(d.sh("logcat", "-d", "-t", "1500", "*:W")); say(d.n, "crash:", d.su(f"cat /data/data/{P}/files/crash*.txt") or "none"); d.p.kill()
