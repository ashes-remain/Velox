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
    KEEP = r"\[(trust|devices|net|test|route|send|xfer|msg|visit)\]|accept|Waiting"
    def tail(d, n, m=5000): print(f"---- {d.n}"); print("\n".join(l[:200] for l in d.log()[n:].split("\n") if re.search(KEEP, l))[:m], flush=True)
    def home(d):
        for _ in range(3):
            if d.find("Scan code") : return
            d.su("input keyevent 4"); time.sleep(1.5)
    def menu(d):          # the last three dots of the header: right end, top
        x = d.ui(); m = re.search(r'content-desc="More"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
        if not m: say(d.n, "no menu button"); return
        d.su(f"input tap {(int(m[1]) + int(m[3])) // 2} {(int(m[2]) + int(m[4])) // 2}"); time.sleep(1.5)
    def forget(d, other, quick=None):
        home(d); row = d.find(other); d.su(f"input tap {row[0]} {row[1]}"); time.sleep(2.5); menu(d); d.tap("Forget this device", True); q = d.find("Forget this device", True)
        d.su(f"input tap {q[0]} {q[1]}" + (f"; sleep {quick}; input tap {row[0]} {row[1]}" if quick else "")); time.sleep(1); say(d.n, "forgot", other, "quick" if quick else "")
    def test(d, tag, other):
        n = len(d.log()); m = len(other.log())
        if not d.find("Tests every route"): d.tap("Speed test", True)
        time.sleep(1.5); d.shot(tag + "_panel"); d.tap("Test", True) or d.tap("Run test"); time.sleep(12); d.shot(tag); other.shot(tag)
        say(tag, "| question on the other phone:", bool(other.find("Accept", True)), "| own screen:", re.findall(r'text="([^"]*(?:accept|connect|Connecting)[^"]*)"', d.ui())[:4])
        ok = other.tap("Accept", True, 1); time.sleep(45 if not ok else 25); d.shot(tag + "2"); tail(d, n); tail(other, m, 1500)
    def fresh():
        for d in (a, b): d.su(f"am force-stop {P}; sleep 1; am start -n {P}/.MainActivity")
        time.sleep(25)
    def forget2(d, other, gap):      # Forget, and the row tapped again [gap] seconds later, both sent at once
        home(d); row = d.find(other); d.su(f"input tap {row[0]} {row[1]}"); time.sleep(5); menu(d); d.tap("Forget this device", True); q = d.find("Forget this device", True)
        if not q: say(d.n, "no question"); d.shot("noq"); return
        d.su(f"(input tap {q[0]} {q[1]} &); sleep {gap}; input tap {row[0]} {row[1]}; wait"); say(d.n, "forgot", other, "and back in after", gap)
    def chat(d, other):
        home(d); r = d.find(other); d.su(f"input tap {r[0]} {r[1]}") if r else say(d.n, "no row for", other); time.sleep(3)
    def texts(d): return [t for t in re.findall(r'text="([^"]+)"', d.ui()) if t.strip()]
    def ask_test(d, other, tag, answer="Accept", route=None):
        """A test from d: does the question come on the other phone, and does the test really run after the answer?"""
        o = b if d is a else a; n = len(d.log()); m = len(o.log())
        if route: d.tap(route, True)
        d.tap("Test", True, 2); time.sleep(7); d.shot(tag + "_1"); o.shot(tag + "_1")
        q = bool(o.find("Accept", True)); say(tag, "| QUESTION on", o.n + ":", q, "| on", d.n + ":", [t for t in texts(d) if "ccept" in t][:3])
        if q: o.tap(answer, True, 1)
        time.sleep(9); d.shot(tag + "_2"); l = d.log()[n:]
        say(tag, "| test started:", "Route 1/" in l, "| other's Wi-Fi known:", bool(re.search(other + r": [25][.0-9]* ?GHz", l)), "| 'no answer':", l.count("no answer")); tail(d, n, 1300); tail(o, m, 900)
        d.tap("Stop", True, 1); time.sleep(6); return q
    def forget3(d, other, gap=None):
        chat(d, other); say(d.n, "chat header:", texts(d)[:3]); menu(d); d.tap("Forget this device", True); q = d.find("Forget this device", True); home_row = None
        if gap is None: d.su(f"input tap {q[0]} {q[1]}")
        else: d.su(f"(input tap {q[0]} {q[1]} &); sleep {gap}; input tap 540 {ROW[d.n]}; sleep 0.3; input tap 540 {ROW[d.n]}; wait")
        say(d.n, "FORGOT", other, "" if gap is None else f"(row tapped {gap} s later)")
    ROW = {}
    for d, o in ((a, "Beta"), (b, "Alpha")): home(d); ROW[d.n] = d.find(o)[1]
    def grep(d, n, pat, m=14):
        for l in [l for l in d.log()[n:].split("\n") if re.search(pat, l)][:m]: print("   ", d.n, l[:210], flush=True)
    step("H0: the icon"); a.su("input keyevent 3"); time.sleep(2); a.su("input swipe 540 1900 540 500 200"); time.sleep(3); a.shot("h0"); a.su(f"am start -n {P}/.MainActivity"); time.sleep(2)
    step("H1: Bluetooth off"); a.su("svc bluetooth disable"); b.su("svc bluetooth disable"); time.sleep(8); home(a); a.shot("h1a"); time.sleep(3); a.shot("h1b"); say("hint:", [t for t in texts(a) if "luetooth" in t]); a.tap("Turn on", True); time.sleep(4); a.shot("h1c"); say("prompt:", texts(a)[:6]); a.su("input keyevent 4"); time.sleep(12); a.shot("h1d"); say("after 12 s:", [t for t in texts(a) if "luetooth" in t or t in ("Open settings", "Cancel")]); a.tap("Cancel", True); time.sleep(2); say("after Cancel:", [t for t in texts(a) if "luetooth" in t]); a.shot("h1e")
    step("H2: pause, resume, Bluetooth off, again and again"); make(a, "h2.bin", 90); n = go(["h2.bin"]); nb = len(b.log()); time.sleep(6); home(b); b.shot("h2busy"); chat(a, "Beta"); a.shot("h2")
    for k in range(3):
        if not a.tap("Pause", True, 2): break
        time.sleep(5); a.shot(f"h2p{k}"); q = len(a.log()); a.tap("Resume", True, 2); r = a.waitlog(r"s after Resume", 40, q); say("resume", k, "goes on:", bool(r)); time.sleep(5)
    grep(a, n, r"by hand|goes on over|Bluetooth|waits for|radio|mover|auto"); grep(b, nb, r"by hand|goes on")
    step("H3: Wi-Fi gone for 5 s in the middle, Bluetooth off"); q = len(a.log()); a.su("svc wifi disable; sleep 5; svc wifi enable"); say(a.waitlog(r"goes on over.*", 90, q)); grep(a, q, r"broke|waits for|goes on|radio|home|wifi")
    step("H4: another route picked while it runs, then paused by hand"); a.shot("h4"); q = len(a.log())
    a.tap("Auto", True, 1); time.sleep(1); a.tap("Wi-Fi Direct", True, 2); time.sleep(20); a.shot("h4b"); grep(a, q, r"picked|by hand|goes on|mover|carries|p2p. (joined|never)|route", 30)
    if a.tap("Pause", True, 2): time.sleep(2); q = len(a.log()); a.tap("Resume", True, 2); say(a.waitlog(r"s after Resume", 40, q))
    say(a.waitlog(r"Sent 1 file.*", 240, n)); same(["h2.bin"]); grep(a, n, r"\[mover\]|\[auto\]", 20)
    step("H5: a whole test, seen from the other phone's home screen"); home(b); chat(a, "Beta"); a.tap("Speed test", True); n = len(a.log()); nb = len(b.log()); a.tap("Test", True, 2); time.sleep(14); b.shot("h5a"); say("b's row:", [t for t in texts(b) if "est" in t]); time.sleep(45); b.shot("h5b")
    say(a.waitlog(r"Done in .*", 420, n)); time.sleep(5); a.shot("h5c"); b.shot("h5d"); grep(a, n, r"\[test\]|p2p. .*(seen|list)|home\]", 70)
    a.su("input keyevent 4"); time.sleep(3); a.shot("h5e"); say([t for t in texts(a) if "GB" in t or "PICK" in t or "FASTEST" in t or "Auto takes" in t])
    step("H6: the logs' names, and does Android know the file"); chat(a, "Beta"); menu(a); a.shot("h6m"); a.tap("Both logs: last hour", True); time.sleep(8); print(a.su(f"ls -la {D}")); f = a.su(f"ls {D} | grep Velox.0").strip().split("\n")[0]; say(a.su(f"head -4 '{D}/{f}'")); time.sleep(3); say("Android knows:", a.su("content query --uri content://media/external/file --projection _display_name | grep -a Velox.0"))
    step("H7: big file on Auto, with a history"); make(a, "h7.bin", 260); n = go(["h7.bin"]); time.sleep(25); a.shot("h7"); say(a.waitlog(r"Sent 1 file.*", 300, n)); same(["h7.bin"]); grep(a, n, r"\[mover\]|\[auto\]|visit", 20)
    step("H8: off the chat while it runs"); chat(a, "Beta"); make(a, "h8.bin", 60); n = go(["h8.bin"]); time.sleep(5); a.su("input keyevent 4"); time.sleep(1); a.shot("h8"); say(a.waitlog(r"Sent 1 file.*", 120, n)); time.sleep(6); grep(a, n, r"visit|home"); a.shot("h8b")
except Exception:
    import traceback; traceback.print_exc()
for d in (a, b):
    open(f"shots/{d.n}_log.txt", "w").write(d.log()); open(f"shots/{d.n}_logcat.txt", "w").write(d.sh("logcat", "-d", "-t", "1500", "*:W")); say(d.n, "crash:", d.su(f"cat /data/data/{P}/files/crash*.txt") or "none"); d.p.kill()
