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
    def setup(s, apk="apk/app-release.apk"):
        say(s.sh("install", "-r", "-g", apk, t=300).strip())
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
    for d in (a, b):
        for k in range(12):
            if "10.0.2" in d.su("ip -4 addr show wlan0"): break
            if k % 3 == 0: d.su("svc wifi disable; sleep 2; svc wifi enable"); say(d.n, "no Wi-Fi address yet: Wi-Fi off and on")
            time.sleep(10)
    ipb = re.search(r"inet (10\.\S+|192\.\S+)/\d+.*wlan0", b.su("ip -4 addr show wlan0")); say("b's wlan0:", ipb and ipb[1]); say("ping a → b:", a.su(f"ping -c 2 -W 2 {ipb[1]}" if ipb else "echo no ip").strip()[-160:])
    a.setup("apk/six.apk"); b.setup("apk/five.apk"); [d.su(f"appops set {P} REQUEST_INSTALL_PACKAGES allow") for d in (a, b)]; say("a sees b:", a.waitlog(r"heard Beta.*|.*Beta.*", 60)); time.sleep(15); a.shot("1"); b.shot("1"); say("listed:", a.find("Beta"), b.find("Alpha"))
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
    for d in (a, b): home(d); d.tap("Keep them", True, 1)
    if os.environ.get("ALL"):
        step("M1: a big file moves from the router to Wi-Fi Direct: nothing lost, the old link let go of"); home(a); make(a, "move.bin", 260); n = go(["move.bin"]); m = len(b.log()); time.sleep(12); a.shot("mv1")
        say(a.waitlog(r"carries .* now.*", 200, n)); time.sleep(4); a.shot("mv2"); b.shot("mv2"); say(a.waitlog(r"Sent 1 file .272.*", 300, n)); time.sleep(3); a.shot("mv3"); grep(a, n, r"\[(xfer|mover|auto|p2p|pace)\]", 45); grep(b, m, r"\[(xfer|p2p)\]", 20); same(["move.bin"])
        step("M2: Pause stands still at once, eight times"); make(a, "pause.bin", 150); n = go(["pause.bin"]); time.sleep(4); chat(a, "Beta"); chat(b, "Alpha"); a.waitlog(r"\[pace\]", 25, n)
        for k in range(8):
            time.sleep(5); a.tap("Pause", True, 2); time.sleep(1.6); x1 = [t for t in texts(a) if "Paused at" in t]; time.sleep(4); x2 = [t for t in texts(a) if "Paused at" in t]; say(k + 1, "after 1.6 s:", x1, "| 4 s later:", x2, "| STANDS" if x1 == x2 else "| MOVED")
            if k == 0: a.shot("pa1"); b.shot("pa1")
            d = b if k % 2 else a; d.tap("Resume", True, 2)
        say(a.waitlog(r"Sent 1 file .157.*", 300, n)); grep(a, n, r"\[xfer\]", 40); same(["pause.bin"])
        step("M3: the router passes broadcasts only"); [d.su(f"am force-stop {P}; sleep 1; am start -n {P}/.MainActivity") for d in (a, b)]; time.sleep(25)
        for d in (a, b): drop(d, True, "wlan0")
        make(a, "deaf.bin", 25); n = go(["deaf.bin"]); m = len(b.log()); say(a.waitlog(r"Sent 1 file .26.*", 200, n)); a.shot("df1"); time.sleep(45); grep(a, n, r"passing|heard over|both are on|waits for|\[bt\]|\[route\]|\[xfer\]|closed|stopped answering", 45)
        for d in (a, b): drop(d, False, "wlan0")
        say("router back:", a.waitlog(r"both are on the router again.*", 90, n)); same(["deaf.bin"])
        for d in (a, b): d.su(f"am force-stop {P}; sleep 1; am start -n {P}/.MainActivity")
        time.sleep(25)
        for d in (a, b): grep(d, 0, r"\[bt\]", 12); home(d); d.tap("Keep them", True, 1)
    for d in (a, b): d.tap("Keep running", True, 1); home(d)
    def hook(d, other, cmd): n = len(d.log()); d.su(f"am start -n {P}/.MainActivity --es vx '{other}|{cmd}'"); time.sleep(1); return n
    def state(d, other): n = hook(d, other, "state"); say(d.n, d.waitlog(r"state: .*", 15, n))
    import sys; sys.path.insert(0, "tools"); import uuid; os.environ["VPORT"] = "48001"; b.sh("forward", "tcp:48001", "tcp:47701")
    from fakepeer import Peer as Fake
    if os.environ.get("ALL"):
        step("Q1: a third device sends to Beta; Alpha's file and Alpha's test wait for it, and each other"); g = Fake("Gamma", "android", "0.2.5.4"); time.sleep(3); g.knock(); time.sleep(3); b.tap("Accept", True, 6); say("Gamma accepted:", g.gate("open", 15))
        x = str(uuid.uuid4()); f = [("gamma.bin", 90_000_000)]; nb = len(b.log()); say("Gamma's turn:", g.turn(x)); r = g.offer(x, "gamma.bin", f); say("Gamma's offer:", r and r["t"])
        import threading; th = threading.Thread(target=lambda: (g.data(x, f, r or {}, 1.6), g.end(x))); th.start(); time.sleep(4)
        make(a, "wait.bin", 30); n = go(["wait.bin"]); say("A's file:", a.waitlog(r"Waiting: .*", 20, n)); chat(a, "Beta"); a.shot("q1_wait"); say("card:", [t for t in texts(a) if "aiting" in t]); hook(a, "Beta", "test"); time.sleep(3); say("A's test:", a.waitlog(r"speed test with Beta: Waiting.*", 15, n)); a.tap("Speed test", True, 1); time.sleep(2); a.shot("q1_test"); say("panel:", [t for t in texts(a) if "aiting" in t or t == "Cancel"])
        say("Cancel:", a.tap("Cancel", True, 2)); time.sleep(2); a.shot("q1_cancel"); say(a.waitlog(r"waiting test was cancelled.*", 5, n)); npk = hook(a, "Beta", "pick|direct"); time.sleep(4); say("header:", texts(a)[:4]); say("A's pick:", a.waitlog(r"Wi-Fi Direct with Beta: Waiting.*", 15, n)); a.su("input keyevent 4"); time.sleep(1); a.shot("q1_pick"); hook(a, "Beta", "pick|auto")
        th.join(); say("Gamma's file done:", (g.wait("done:" + x, 30) or {}).get("ok")); say("A's file:", a.waitlog(r"Sent 1 file .31.5.*", 120, n)); same(["wait.bin"]); grep(a, n, r"\[(turn|clean|xfer|search)\]", 30); grep(b, nb, r"\[(turn|clean|xfer)\]", 30); state(a, "Beta"); state(b, "Alpha")
        make(a, "after.bin", 12); step("Q2: Gamma asks for Beta while Alpha tests; then Gamma dies with the place"); n = hook(a, "Beta", "test|router"); nb = len(b.log()); time.sleep(6); y = str(uuid.uuid4()); w = g.turn(y, "file", sec=150); say("Gamma waited for:", w); b.shot("q2"); g.held = None; t = time.time(); m = go(["after.bin"]); say("A waits:", a.waitlog(r"after.bin: Waiting.*|Waiting: .*", 15, m)); say("free again:", a.waitlog(r"Sent 1 file .12.6.*", 90, m), f"after {time.time() - t:.0f} s"); grep(b, nb, r"\[turn\]", 12)
        step("L1: leftovers before a route: a hotspot on Alpha, a group on Beta"); hook(a, "Beta", "left|lohs"); hook(b, "Alpha", "left|group"); time.sleep(9); state(a, "Beta"); state(b, "Alpha"); n = hook(a, "Beta", "pick|direct"); nb = len(b.log()); say(a.waitlog(r"Now on.*|Route: Wi-Fi Direct.*|Couldn.t set up.*|didn.t work.*", 90, n)); grep(a, n, r"\[(clean|turn|p2p|route|hotspot|net)\]", 40); grep(b, nb, r"\[(clean|turn|p2p|route)\]", 30); state(a, "Beta"); state(b, "Alpha"); a.shot("l1"); b.shot("l1")
        step("L2: Velox killed with the link open, then started again"); a.su(f"am force-stop {P}; sleep 2; am start -n {P}/.MainActivity"); time.sleep(20); grep(a, 0, r"\[clean\]|left.over|leftover", 12) if False else None; state(a, "Beta"); state(b, "Alpha"); n = len(a.log()); hook(a, "Beta", "pick|direct"); say(a.waitlog(r"Route: Wi-Fi Direct.*|Couldn.t set up.*", 90, n)); grep(a, n, r"\[(clean|p2p|route)\]", 25); hook(a, "Beta", "pick|router"); time.sleep(10); state(a, "Beta"); state(b, "Alpha"); hook(a, "Beta", "pick|auto"); time.sleep(2)
        step("K1: a whole test, seen from the other phone's home screen"); chat(a, "Beta"); a.tap("Speed test", True); time.sleep(3); a.shot("k1p"); n = len(a.log()); a.tap("Test", True, 2) or a.tap("Run test"); time.sleep(14); b.shot("k1a"); a.shot("k1a"); say("b's row:", [t for t in texts(b) if "est" in t])
        say(a.waitlog(r"Route 3/3.*", 400, n)); end = time.time() + 300
        while time.time() < end and not re.search(r"Done in ", a.log()[n:]):
            for d in (a, b):
                t = texts(d)
                if "OK" in t: d.tap("OK", True, 1)
                elif "Skip hotspot" in t: d.shot("m1skip"); d.tap("Skip hotspot", True, 1)
                elif "Cancel" in t and any("Connect to this" in y for y in t): d.tap("Cancel", True, 1)
            time.sleep(1)
        time.sleep(6); a.shot("m1a"); b.shot("m1a"); grep(a, n, r"Hotspot|Done|Auto takes|Best|hosting was|p2p. ", 40); a.su("input keyevent 4"); time.sleep(3); a.shot("m1b"); say([t for t in texts(a) if "GB" in t or "PICK" in t or "FASTEST" in t or "Auto takes" in t]); chat(b, "Alpha"); time.sleep(2); b.shot("m1b"); say([t for t in texts(b) if "GB" in t or "PICK" in t or "FASTEST" in t or "Auto takes" in t])
    if os.environ.get("ALL"):
        step("O1: Beta gets the 0.2.5.3 from GitHub: files both ways, a test, and Gamma in between")
        b.sh("uninstall", P); b.name = "Gold"; b.setup("apk/old.apk"); time.sleep(12); b.tap("Start", True, 4); time.sleep(18); b.tap("Keep them", True, 1); a.shot("o0"); b.shot("o0"); NM = "Gold" if a.find("Gold") else "sdk_gphone64_x86_64"; say("called", NM); say("Gold runs:", b.su(f"dumpsys package {P} | grep versionName").strip()); home(a); a.waitlog(r"Router", 40); make(a, "old1.bin", 15); n = hook(a, NM, "/sdcard/T/old1.bin"); nb = 0
        b.tap("Accept", True, 12); say("new → old:", a.waitlog(r"Sent 1 file .*old1.*|Sent 1 file .15.7.*", 90, n)); a.shot("o1"); b.shot("o1"); say("same:", a.su("md5sum /sdcard/T/old1.bin")[:32] == b.su(f"md5sum {D}/old1.bin")[:32])
        for d in (a, b): d.tap("Keep them", True, 1); d.tap("Keep running", True, 1)
        m = len(a.log()); b.share(8, "old2.bin"); b.tap("Alpha", False, 3); b.tap("Send", True, 3); say("old → new:", a.waitlog(r"Received 1 file .*from .*", 90, m)); a.tap("Accept", True, 1); say("old → new, later:", a.waitlog(r"Received 1 file .*from .*", 40, m))
        b.sh("forward", "--remove-all"); a.sh("forward", "tcp:48001", "tcp:47701"); g2 = Fake("Zeta", "android", "0.2.5.4"); time.sleep(2); g2.knock(); time.sleep(3); a.tap("Accept", True, 6); z = str(uuid.uuid4()); say("Zeta has Alpha:", g2.turn(z)); m = len(a.log()); b.share(6, "old3.bin"); b.tap("Alpha", False, 3); b.tap("Send", True, 3); time.sleep(8); b.shot("o1_wait"); say("the old one is told:", [t for t in texts(b) if "aiting" in t]); g2.end(z); say("and then:", a.waitlog(r"Received 1 file .*from .*", 60, m))
        n = hook(a, NM, "test|router"); say("test with the old one:", a.waitlog(r"Done in .*", 120, n)); grep(a, n, r"\[(turn|clean|test)\]", 20); state(a, NM)
    PJ = r"\[(join|home|search|hotspot|p2p|route|wifi|lohs|bt)\]"
    def mind(sec, done, tapit=True):
        """Answers what comes up on both phones (Android's Connect question; Velox's own message is only noted) until done() says so."""
        end = time.time() + sec; got = {"a": 0, "b": 0}; own = {"a": 0, "b": 0}
        while time.time() < end:
            r = done()
            if r: return r, got, own
            for d in (a, b):
                x = d.ui(); t = re.findall(r'text="([^"]+)"', x)
                m = re.search(r'text="(?:Connect|CONNECT)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
                if m and "com.android.settings" in x:
                    if got[d.n] == 0: d.shot("jq"); say(d.n, "Android asks:", t[:8])
                    got[d.n] += 1
                    if tapit: d.su(f"input tap {(int(m[1]) + int(m[3])) // 2} {(int(m[2]) + int(m[4])) // 2}"); time.sleep(3)
                elif "Skip hotspot" in t or any("Connect to this" in y for y in t):
                    if own[d.n] == 0: d.shot("jown"); say(d.n, "Velox's own message:", [y for y in t if len(y) < 70][:10])
                    own[d.n] += 1
            time.sleep(1)
        return None, got, own
    def pickit(d, other, route, tag, sec=150):
        o = b if d is a else a; chat(d, other); chat(o, "Alpha" if d is b else "Beta"); n = len(d.log()); m = len(o.log()); hook(d, other, "pick|" + route); t = time.time()
        r = mind(sec, lambda: (re.search(r"Route: (Hotspot|Wi-Fi Direct|Router).*|Couldn.t set up.*", d.log()[n:]) or [None])[0])
        say(tag, "|", r, f"| {time.time() - t:.0f} s"); grep(d, n, PJ, 40); grep(o, m, PJ, 40); return r
    if os.environ.get("JOIN"):
        step("J1: hotspot by hand, first time: one question of Android's"); pickit(a, "Beta", "hotspot", "J1"); a.shot("j1"); b.shot("j1"); pickit(a, "Beta", "router", "J1 router"); time.sleep(12)
        step("J2: the same again: no question any more"); pickit(a, "Beta", "hotspot", "J2"); pickit(a, "Beta", "router", "J2 router"); time.sleep(12)
        step("J3: Wi-Fi Direct by hand"); pickit(a, "Beta", "direct", "J3"); pickit(a, "Beta", "auto", "J3 auto"); hook(a, "Beta", "pick|router"); time.sleep(12)
        for d, o, tag in ((a, "Beta", "J4"), (b, "Alpha", "J5")):
            step(tag + ": the hotspot part of a test, started on " + d.n); q = b if d is a else a; chat(d, o); chat(q, "Alpha" if d is b else "Beta"); n = len(d.log()); m = len(q.log()); hook(d, o, "test|hotspot")
            r = mind(400, lambda: (re.search(r"Done in .*|Done: .*", d.log()[n:]) or [None])[0]); say(tag, "|", r); grep(d, n, PJ + r"|\[test\]", 70); grep(q, m, PJ, 60); time.sleep(25)
        step("J6: the host closes while the other one is asked"); chat(a, "Beta"); chat(b, "Alpha"); a.su(f"am force-stop {P}; sleep 1; am start -n {P}/.MainActivity"); time.sleep(20); [d.su("run-as x true") for d in ()]
        for d in (a, b): d.su(f"sed -i 's/hs_at_/hs_xx_/g' /data/data/{P}/shared_prefs/velox.xml")
        chat(a, "Beta"); chat(b, "Alpha"); n = len(a.log()); m = len(b.log()); hook(a, "Beta", "pick|hotspot"); time.sleep(22); hook(a, "Beta", "pick|router"); time.sleep(12); a.shot("j6"); b.shot("j6"); grep(a, n, PJ, 40); grep(b, m, PJ, 40); say("open questions:", [t for t in texts(a) + texts(b) if "Connect" in t or "Skip" in t])
    if os.environ.get("JOIN"):
        step("N1: an answer gets lost while a route is made"); chat(a, "Beta"); chat(b, "Alpha")
        for d, o in ((a, "Beta"), (b, "Alpha")): hook(d, o, "fault|p2p_ready,p2p_joined")
        pickit(a, "Beta", "direct", "N1"); grep(a, 0, r"SWALLOWED|goes out again|no receipt", 10); grep(b, 0, r"SWALLOWED|goes out again|no receipt", 10); hook(a, "Beta", "pick|router"); time.sleep(12)
        step("N2: the same with a hotspot"); hook(b, "Alpha", "fault|lohs_ready,lohs_joined"); hook(a, "Beta", "fault|lohs_ready,lohs_joined"); pickit(a, "Beta", "hotspot", "N2"); grep(a, 0, r"SWALLOWED|goes out again", 10); grep(b, 0, r"SWALLOWED|goes out again", 10); hook(a, "Beta", "pick|router"); time.sleep(12)
        step("N3: the new card"); hook(a, "Beta", "card"); time.sleep(4); a.shot("n3")
        step("N4: Try anyway"); n = len(a.log()); hook(a, "Beta", "any"); time.sleep(25); grep(a, n, r"\[prep\]|\[home\]", 20); home(a); a.shot("n4")
    if os.environ.get("WFD"):
        step("W: the phones' part of real Wi-Fi Direct with a PC: a fake PC asks Alpha to host and Beta to join, then the other way round"); import fakepeer
        a.sh("forward", "tcp:48002", "tcp:47701"); WJ = r"\[(wfd|p2p|home|wifi)\]"
        def pcs(d, port, name): fakepeer.PORT = port; x = Fake(name, "windows", "0.2.5.6"); time.sleep(3); x.knock(); time.sleep(3); d.tap("Accept", True, 6); say(name, "accepted:", x.gate("open", 15)); x.send({"t": "wfd_on", "on": True}); return x
        da = pcs(a, 48002, "Dell"); db = pcs(b, 48001, "Dell"); time.sleep(2); say("about:", [e.get("about", {}).get("wfd") for e in da.log if e.get("t") == "gate"])
        chat(a, "Dell"); a.tap("Auto", True, 1); time.sleep(1); a.shot("w0_menu"); say("menu:", [t for t in texts(a) if "Wi-Fi Direct" in t or "Hotspot" in t]); a.su("input keyevent 4"); time.sleep(1); a.tap("Speed test", True, 1); time.sleep(2); a.shot("w0_sheet"); say("sheet:", [t for t in texts(a) if "Wi-Fi Direct" in t or "Hotspot" in t]); a.su("input keyevent 4"); time.sleep(1)
        no = [100]
        def ask(x, j, sec=90):
            no[0] += 1; j["no"] = no[0]; x.send(j); end = time.time() + sec
            while time.time() < end:
                r = [e for e in x.log if e.get("no") == no[0]]
                if r: return r[0]
                time.sleep(0.2)
        chat(b, "Dell")
        for h, g, hd, gd, tag in ((da, db, a, b, "W1"), (db, da, b, a, "W2")):
            n = len(hd.log()); m = len(gd.log()); t0 = time.time(); r = ask(h, {"t": "wfd_host", "link": 1}); say(tag, "host:", r, f"{time.time() - t0:.1f} s"); 
            if not (r and r.get("ok")): grep(hd, n, WJ, 30); continue
            t0 = time.time(); q = ask(g, {"t": "wfd_join", "link": 1, "ssid": r["ssid"], "pass": (r.get("pass") or re.search(r'name="grp_pass">([^<]+)<', hd.su(f"cat /data/data/{P}/shared_prefs/velox.xml"))[1]), "dev": r["dev"], "ms": 60000}); say(tag, "join:", q, f"{time.time() - t0:.1f} s")
            for x in (h, g): say(tag, "health:", ask(x, {"t": "wfd_q"}, 15))
            if q and q.get("ok"):
                g.send({"t": "wfd_use", "ip": q["gw"], "freq": 5180}); time.sleep(4); gd.shot(tag.lower() + "_use"); say(tag, "header:", texts(gd)[:5])
                hh = ask(h, {"t": "wfd_end"}, 25); say(tag, "host ended:", hh); time.sleep(9); say(tag, "the joined one noticed:", [t for t in texts(gd) if "Wi-Fi Direct" in t][:3])
            say(tag, "ended:", ask(g, {"t": "wfd_end"}, 25), ask(h, {"t": "wfd_end"}, 25)); time.sleep(3); say(tag, "p2p left:", gd.su("ip -4 addr | grep p2p"), hd.su("ip -4 addr | grep p2p")); grep(hd, n, WJ, 40); grep(gd, m, WJ, 50)
        step("W3: a group that isn't there"); m = len(b.log()); t0 = time.time(); say(ask(db, {"t": "wfd_join", "link": 2, "ssid": "DIRECT-vx-NOTHERE", "pass": "abcdefgh1234", "dev": "Nobody", "ms": 60000}), f"{time.time() - t0:.0f} s"); grep(b, m, WJ, 40); say("remembered nothing:", b.su(f"grep -c p2pc_err3 /data/data/{P}/shared_prefs/velox.xml"))
        step("W4: switched off on the phone"); say(b.su(f"am force-stop {P}; sed -i 's/<map>/<map><boolean name=\"wfd_on\" value=\"false\" \\/>/' /data/data/{P}/shared_prefs/velox.xml; am start -n {P}/.MainActivity")); time.sleep(20); fakepeer.PORT = 48001; dc = Fake("Dell", "windows", "0.2.5.6", key=db.key); time.sleep(3); dc.knock(); time.sleep(5); say("about:", [e.get("about", {}).get("wfd") for e in dc.log if e.get("t") == "gate"]); say("asked all the same:", ask(dc, {"t": "wfd_host", "link": 3}, 20)); grep(b, 0, r"\[wfd\] real", 5)
        step("W5: a file and Wi-Fi Direct between the two phones still work"); chat(a, "Beta"); chat(b, "Alpha"); pickit(a, "Beta", "direct", "W5"); hook(a, "Beta", "pick|router"); time.sleep(10); make(a, "after.bin", 20); n = go(["after.bin"]); say(a.waitlog(r"Sent 1 file .21.*", 90, n)); same(["after.bin"])
    KJ = PJ + r"|\[test\]|\[tdls\]|\[pace\]|\[auto\]|\[turn\]|\[busy\]|\[clean\]"
    def shots(tag, k=[0]):
        k[0] += 1
        for d in (a, b): d.shot(f"{tag}_{k[0]}")
    if os.environ.get("GTWO"):
        GJ = r"\[(auto|mover|xfer|p2p|route|quiet|home)\]"
        def slow(d, ifc, mbit):
            d.su(f"tc qdisc del dev {ifc} root 2>/dev/null"); r = d.su(f"tc qdisc add dev {ifc} root tbf rate {mbit}mbit burst 256k latency 200ms 2>&1; tc qdisc show dev {ifc}") if mbit else ""; return r.strip()[:160]
        def p2pif(d): m = re.search(r"(p2p-\S+|p2p\d)\s*$", d.su("ip -4 addr | grep 192.168.49"), re.M); return m[1] if m else None
        say("the Governor:", a.waitlog(r"Governor with Beta: .*", 40), "|", b.waitlog(r"Governor with Alpha: .*", 40)); grep(b, 0, r"Governor", 5); chat(a, "Beta"); chat(b, "Alpha"); hook(a, "Beta", "pick|auto"); time.sleep(3)
        step("S2: 300 small files"); a.su("mkdir -p /sdcard/T; for i in $(seq 1 300); do dd if=/dev/urandom of=/sdcard/T/t$i.bin bs=7k count=3 2>/dev/null; done", t=300); names = [f"t{i}.bin" for i in range(1, 301)]; n = go(names); t0 = time.time(); say("S2", a.waitlog(r"Sent 300 files.*", 200, n), f"{time.time() - t0:.0f} s")
        x1 = a.su("cd /sdcard/T; md5sum t*.bin | sort -k2 | md5sum"); x2 = b.su(f"cd {D}; md5sum t*.bin | sort -k2 | md5sum"); say("all the same:", x1 == x2, x1[:32], x2[:32], "| half files left:", b.su(f"ls {D} | grep -c velox-part").strip()); grep(b, 0, r"onto the storage", 10)
        step("G7: the other way round: Beta sends"); make(b, "g7.bin", 90); n = len(b.log()); b.su(f"am start -n {P}/.MainActivity --es vx 'Alpha|/sdcard/T/g7.bin'"); say("G7", b.waitlog(r"Sent 1 file .94.*", 200, n)); grep(b, n, GJ, 30)
        for d in (a, b): say(d.n, "crashes:", d.su("logcat -d -b crash | grep -c FATAL").strip())
    if os.environ.get("GTEST"):
        GJ = r"\[(auto|mover|xfer|p2p|route|quiet|home)\]"
        def slow(d, ifc, mbit):
            d.su(f"tc qdisc del dev {ifc} root 2>/dev/null"); r = d.su(f"tc qdisc add dev {ifc} root tbf rate {mbit}mbit burst 256k latency 200ms 2>&1; tc qdisc show dev {ifc}") if mbit else ""; return r.strip()[:160]
        def p2pif(d): m = re.search(r"(p2p-\S+|p2p\d)\s*$", d.su("ip -4 addr | grep 192.168.49"), re.M); return m[1] if m else None
        say("the Governor:", a.waitlog(r"Governor with Beta: .*", 40), "|", b.waitlog(r"Governor with Alpha: .*", 40)); chat(a, "Beta"); chat(b, "Alpha"); hook(a, "Beta", "pick|auto"); time.sleep(3)
        step("G1: a slow router (80 Mbit/s): Wi-Fi Direct is built, judged, and the file stays there"); say("slowed:", slow(a, "wlan0", 80)); make(a, "g1.bin", 600); n = go(["g1.bin"]); m = len(b.log()); time.sleep(25); a.shot("g1"); b.shot("g1")
        say("G1", a.waitlog(r"Sent 1 file .629.*", 400, n)); same(["g1.bin"]); grep(a, n, GJ, 60); grep(b, m, GJ, 30); a.shot("g1b"); b.shot("g1b")
        step("G2: a small one right after it uses the open link"); make(a, "g2.bin", 20); n = go(["g2.bin"]); say("G2", a.waitlog(r"Sent 1 file .2[01].*", 60, n)); grep(a, n, GJ, 12)
        step("G3: the link Auto opened goes bad: back to the router by itself"); i = p2pif(a); make(a, "g3.bin", 260); n = go(["g3.bin"]); time.sleep(6); say("link slowed:", i, slow(a, i, 12) if i else "no interface"); say("G3", a.waitlog(r"Sent 1 file .27[23].*", 300, n)); same(["g3.bin"]); grep(a, n, GJ, 40)
        step("G4: a fast router: nothing is built for 60 MB"); slow(a, "wlan0", 0); hook(a, "Beta", "pick|router"); time.sleep(8); hook(a, "Beta", "pick|auto"); time.sleep(4); make(a, "g4.bin", 120); n = go(["g4.bin"]); say("G4", a.waitlog(r"Sent 1 file .12[56].*", 120, n)); grep(a, n, GJ, 20)
        step("G5: a pick by hand, then five minutes of nothing: back on Auto, on both"); pickit(a, "Beta", "direct", "G5"); n = len(a.log()); m = len(b.log()); t0 = time.time(); time.sleep(245); a.shot("g5"); b.shot("g5"); say("tab:", [t for t in texts(a) if "1 min" in t], [t for t in texts(b) if "1 min" in t]); say("G5", a.waitlog(r"both were inactive.*", 120, n), "|", b.waitlog(r"both were inactive.*", 20, m), f"{time.time() - t0:.0f} s"); time.sleep(6); state(a, "Beta"); state(b, "Alpha"); say("headers:", texts(a)[:4], texts(b)[:4])
        step("S1: the receiving Velox is killed in the middle, a piece is damaged on the storage, and it goes on"); slow(a, "wlan0", 80); make(a, "s1.bin", 400); n = go(["s1.bin"]); time.sleep(16); b.su(f"am force-stop {P}"); time.sleep(3); pf = b.su(f"ls -l {D}/s1.bin.velox-part").strip(); say("half file:", pf)
        b.su(f"dd if=/dev/zero of={D}/s1.bin.velox-part bs=4096 seek=2560 count=2 conv=notrunc"); m = len(b.log()); b.su(f"am start -n {P}/.MainActivity"); time.sleep(12); b.shot("s1"); [d.tap("Continue", True, 1) for d in (b,)]
        say("checked:", b.waitlog(r"checked what's here.*", 60, m)); say("S1", a.waitlog(r"Sent 1 file .419.*", 400, n)); same(["s1.bin"]); grep(a, n, GJ, 30); grep(b, m, GJ, 30); slow(a, "wlan0", 0)
        step("S2: 300 small files"); a.su("mkdir -p /sdcard/T; for i in $(seq 1 300); do dd if=/dev/urandom of=/sdcard/T/t$i.bin bs=7k count=3 2>/dev/null; done", t=300); names = [f"t{i}.bin" for i in range(1, 301)]; n = go(names); t0 = time.time(); say("S2", a.waitlog(r"Sent 300 files.*", 200, n), f"{time.time() - t0:.0f} s")
        x1 = a.su("cd /sdcard/T; md5sum t*.bin | sort -k2 | md5sum"); x2 = b.su(f"cd {D}; md5sum t*.bin | sort -k2 | md5sum"); say("all the same:", x1 == x2, x1[:32], x2[:32], "| half files left:", b.su(f"ls {D} | grep -c velox-part").strip()); grep(b, 0, r"onto the storage", 10)
        step("C1: the chat's order: a message while a file runs stays above it"); slow(a, "wlan0", 40); make(a, "c1.bin", 60); n = go(["c1.bin"]); time.sleep(4); hook(a, "Beta", "test|router") if False else None; time.sleep(2); a.shot("c1"); a.waitlog(r"Sent 1 file .62.*", 90, n); time.sleep(3); a.shot("c1b"); slow(a, "wlan0", 0)
        step("G6: switched off on one of the two: the rules of before"); b.su(f"am force-stop {P}; sed -i 's/<map>/<map><boolean name=\"governor\" value=\"false\" \\/>/' /data/data/{P}/shared_prefs/velox.xml; am start -n {P}/.MainActivity"); time.sleep(22); n = len(a.log()) - 4000; say(a.waitlog(r"Governor with Beta: off.*", 20, max(0, n)))
        chat(a, "Beta"); chat(b, "Alpha"); make(a, "g6.bin", 230); n = go(["g6.bin"]); say("G6", a.waitlog(r"Sent 1 file .241.*", 200, n)); same(["g6.bin"]); grep(a, n, GJ, 25)
        for d in (a, b): say(d.n, "crashes:", d.su("logcat -d -b crash | grep -c FATAL").strip())
    if os.environ.get("RTEST"):
        RJ = r"\[(p2p|xfer|mover|auto|route|home|bt|hook)\]"
        def killer(a, b, n, kills, pat, sec=400):
            t0 = time.time(); k = 0; m = n
            while time.time() - t0 < sec:
                l = a.log()
                if re.search(pat, l[n:]): return re.search(pat, l[n:])[0], k, round(time.time() - t0)
                up = [d for d in (a, b) if "192.168.49.1/" in d.su("ip -4 addr | grep p2p")]
                if up and k < kills:
                    time.sleep(9)
                    if re.search(pat, a.log()[n:]): continue
                    hook(up[0], "Beta" if up[0] is a else "Alpha", "kill"); k += 1; say("  killed", k, "on", up[0].n); time.sleep(6)
                time.sleep(1)
            return None, k, sec
        step("R1: picked Wi-Fi Direct, router there, both chats open: the group ends twice in a file"); chat(a, "Beta"); chat(b, "Alpha"); pickit(a, "Beta", "direct", "R1"); make(a, "r1.bin", 70); n = go(["r1.bin"]); chat(a, "Beta"); say("R1", killer(a, b, n, 2, r"Sent 1 file .73.4.*")); same(["r1.bin"]); grep(a, n, RJ, 60)
        step("R2: the same with both chats closed"); hook(a, "Beta", "pick|router"); time.sleep(12); pickit(a, "Beta", "direct", "R2"); home(a); home(b); make(a, "r2.bin", 71); n = go(["r2.bin"]); time.sleep(1); home(a); say("R2", killer(a, b, n, 2, r"Sent 1 file .74.4.*")); same(["r2.bin"]); grep(a, n, RJ, 60)
        step("R3: no common router, Auto, the group ends twice in a file"); hook(a, "Beta", "pick|router"); time.sleep(10); hook(a, "Beta", "pick|auto"); time.sleep(3)
        for d in (a, b): drop(d, True, "wlan0")
        time.sleep(20); chat(a, "Beta"); chat(b, "Alpha"); make(a, "r3.bin", 72); n = go(["r3.bin"]); m = len(b.log()); say("R3", killer(a, b, n, 2, r"Sent 1 file .75.4.*", 500)); same(["r3.bin"]); grep(a, n, RJ, 80); grep(b, m, RJ, 50); a.shot("r3"); b.shot("r3")
        for d in (a, b): drop(d, False, "wlan0")
    if os.environ.get("KTEST"):
        step("S1: two files sent while the other Velox is closed: they wait, and go when it's back")
        for k in range(3):
            b.su(f"am force-stop {P}"); time.sleep(14); n = len(a.log()); f1, f2 = f"wait{k}a.bin", f"wait{k}b.bin"; make(a, f1, 9); make(a, f2, 7); go([f1]); time.sleep(1); go([f2]); time.sleep(6); b.su(f"am start -n {P}/.MainActivity")
            say(k + 1, a.waitlog(r"Sent 1 file .9.4.*", 150, n)); say(k + 1, a.waitlog(r"Sent 1 file .7.3.*", 100, n)); grep(a, n, r"\[sync\]|waits for", 8); same([f1, f2])
        step("K1: the whole test, started on a"); chat(a, "Beta"); chat(b, "Alpha"); n = len(a.log()); m = len(b.log()); hook(a, "Beta", "test|all"); t0 = time.time(); seen = 0
        while time.time() - t0 < 600:
            new = a.log()[n:]; c = len(re.findall(r"measuring", new))
            if c > seen: seen = c; time.sleep(6); shots("k1"); time.sleep(8); shots("k1")
            for d in (a, b):
                if d.find("Connect", True): d.tap("Connect", True)
            if re.search(r"Done in ", new): break
            time.sleep(1)
        time.sleep(8); shots("k1end"); grep(a, n, KJ, 160); grep(b, m, KJ, 120)
        step("K2: a file right after it"); n = len(a.log()); m = len(b.log()); a.share(60, "after.bin"); a.tap("Beta"); a.tap("Send", True); time.sleep(12); shots("k2"); say(a.waitlog(r"Sent 1 file.*after.bin", 240, n)); time.sleep(5); grep(a, n, KJ + r"|\[mover\]|\[xfer\]", 60); grep(b, m, KJ + r"|\[xfer\]", 40); shots("k2end")
        step("K3: the log button in the chat"); n = len(a.log()); x = a.ui(); m9 = re.search(r'content-desc="Collect both logs: last hour"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x); say("there:", bool(m9)); (a.su(f"input tap {(int(m9[1]) + int(m9[3])) // 2} {(int(m9[2]) + int(m9[4])) // 2}") if m9 else None); time.sleep(12); shots("k3"); say(a.su("ls -la /sdcard/Download/Velox | tail -4")); grep(a, n, r"\[log|\[copy|log", 10); a.su("input keyevent 4"); time.sleep(2)
        step("K4: back is what the other one leads"); chat(b, "Alpha"); n = len(b.log()); m = len(a.log()); hook(b, "Alpha", "test|router"); time.sleep(25); shots("k4"); say(b.waitlog(r"Done in .*", 120, n)); grep(b, n, KJ, 60); grep(a, m, KJ, 40)
    step("V1: Alpha runs 0.2.5.6. It sends the update unasked: it comes, and nothing opens"); UJ = r"\[(update|xfer|open|trust|turn)\]|Velox 0.2.5.6"
    chat(a, "Beta"); chat(b, "Alpha"); n = len(a.log()); m = len(b.log()); say("Alpha:", texts(a)[:6]); say("Beta:", texts(b)[:6]); a.tap("needs the update", False, 3); say(b.waitlog(r"Received 1 file.*", 90, m)); time.sleep(10); shots("v1"); say("Beta shows:", texts(b)[:16]); grep(b, m, UJ, 20)
    step("V2: Beta asks for it: it's there already, and the installer opens"); m = len(b.log()); b.tap("tap to get it", False, 3); time.sleep(14); shots("v2"); say("Beta shows:", texts(b)[:12]); grep(b, m, UJ, 20)
    b.tap("Update", True, 3) or b.tap("Install", True, 2); time.sleep(30); shots("v3"); say("Beta shows:", texts(b)[:10]); say("Beta runs:", b.su(f"dumpsys package {P} | grep versionName").strip())
    b.su(f"am start -n {P}/.MainActivity"); time.sleep(20); say("a test between them now:"); n = hook(a, "Beta", "test|router"); say(a.waitlog(r"Done in .*|no test with.*", 90, n)); shots("v4")
except Exception:
    import traceback; traceback.print_exc()
for d in (a, b):
    open(f"shots/{d.n}_log.txt", "w").write(d.log()); open(f"shots/{d.n}_logcat.txt", "w").write(d.sh("logcat", "-d", "-t", "1500", "*:W")); say(d.n, "crash:", d.su(f"cat /data/data/{P}/files/crash*.txt") or "none"); d.p.kill()
