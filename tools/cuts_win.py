"""The PC receives and sends five files, cut again and again; every byte is compared at the end."""
import hashlib, json, os, random, socket, struct, subprocess, sys, threading, time, uuid, zlib
sys.path.insert(0, os.path.dirname(__file__))
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
import keys
from fakepeer import frame, rd, readf
exe = os.path.abspath("out/Velox.exe"); appdata = os.path.join(os.environ["APPDATA"], "Velox"); os.makedirs(appdata, exist_ok=True); os.makedirs("shots", exist_ok=True)
json.dump({"name": "Test PC", "fw_asked": "1"}, open(os.path.join(appdata, "settings.json"), "w"))
DL = os.path.join(os.environ["USERPROFILE"], "Downloads", "Velox"); os.makedirs(DL, exist_ok=True); T0 = time.time(); BAD = []
def say(*a): print(f"[{time.time() - T0:6.1f}]", *a, flush=True)
def check(ok, what): say("OK " if ok else "BAD", what); ok or BAD.append(what)
C = 1 << 20
class Phone:
    """Version 0.2.5: listens on 127.0.0.2 (and .3 for the second link), calls the PC on 127.0.0.1."""
    def __init__(s):
        s.key = keys.new(); s.id = str(uuid.uuid5(uuid.NAMESPACE_DNS, "Fake")); s.box = {}; s.cv = threading.Condition(); s.x = {}; s.ctl = None; s.mode = {}; s.conns = {}; s.rate = 7e6; s.got = 0; s.log = []
        for ip in ("127.0.0.2", "127.0.0.3"):
            l = socket.socket(); l.bind((ip, 47701)); l.listen(64); threading.Thread(target=s.accept, args=(l, ip), daemon=True).start()
    def dial(s):
        c = socket.socket(); c.bind(("127.0.0.2", 0)); c.connect(("127.0.0.1", 47701)); c.sendall(b"VLX1\x01"); s.ctl = c; s.lock = threading.Lock(); s.m = keys.Meet(s.key)
        s.send({"t": "hello", "id": s.id, "name": "Fake phone", "plat": "android", "ver": "0.2.5", "once": False, "hw": "", "enc": 0, **s.m.hello()})
        threading.Thread(target=s.loop, args=(c,), daemon=True).start()
        def ka():
            while s.ctl is c:
                time.sleep(3)
                try: s.send({"t": "ka"})
                except Exception: return
        threading.Thread(target=ka, daemon=True).start()
    def send(s, j):
        with s.lock: frame(s.ctl, j)
    def loop(s, c):
        try:
            while True: s.on(readf(c))
        except Exception as e: say("  control closed:", repr(e)[:80])
    def accept(s, l, ip):
        while True:
            c, a = l.accept(); threading.Thread(target=s.serve, args=(c, ip), daemon=True).start()
    def serve(s, c, ip):
        try:
            p = rd(c, 5)
            if p[4] == 1:     # the PC calls: that's the control connection then
                s.ctl = c; s.lock = threading.Lock(); s.m = keys.Meet(s.key)
                s.send({"t": "hello", "id": s.id, "name": "Fake phone", "plat": "android", "ver": "0.2.5", "once": False, "hw": "", "enc": 0, **s.m.hello()}); s.loop(c)
            elif p[4] == 2: s.data(c, ip)
            else: c.close()
        except Exception: pass
    def on(s, j):
        t = j.get("t")
        if t not in ("ka", "ping", "progress", "route_state"): s.log.append(j)
        if t == "hello" and "pub" in j: s.send(s.m.auth(j))
        if t == "auth": s.m.proven(j); s.send({"t": "gate", "s": "open", "about": {}})
        if t == "knock": s.send({"t": "gate", "s": "open", "about": {}})
        if t == "ping": s.send({"t": "pong", "n": j["n"], "ts": j["ts"]})
        if t == "xfer_alive": s.send({"t": "xfer_alive_a", "xfer": j["xfer"], "alive": True, "state": "waiting"})
        if t == "xfer_there": x = s.x.get(j["xfer"]); s.send({"t": "xfer_there_a", "xfer": j["xfer"], "state": "gone" if not x else "saving" if s.conns.get("n") else "waiting"})
        if t == "xfer_have":
            x = s.x[j["xfer"]]; h = {}
            for i, o in x["got"]: h.setdefault(str(i), []).append(o // x["chunk"])
            s.send({"t": "xfer_have_a", "xfer": j["xfer"], "skip": [], "have": h})
        if t == "offer":
            x = s.x.setdefault(j["xfer"], {"files": [bytearray(f.get("size", 0)) for f in j["files"]], "names": [f["path"] for f in j["files"]], "got": set(), "offers": 0, "chunk": j["chunk"]}); x["offers"] += 1; x["try"] = j.get("try"); h = {}
            x["bytes"] = sum(min(x["chunk"], len(x["files"][i]) - o) for i, o in x["got"]); x["total"] = sum(map(len, x["files"])); s.last = x
            for i, o in x["got"]: h.setdefault(str(i), []).append(o // x["chunk"])
            say(f"  offer {x['offers']}: {len(x['files'])} files, here already {x['bytes'] >> 20} of {x['total'] >> 20} MB"); s.mode = {k: v for k, v in s.mode.items() if v != "stall"}; s.send({"t": "accept", "xfer": j["xfer"], "skip": [], "have": h})
        with s.cv: s.box[t + ":" + str(j.get("xfer", ""))] = j; s.cv.notify_all()
    def wait(s, k, sec):
        end = time.time() + sec
        with s.cv:
            while k not in s.box:
                if not s.cv.wait(max(0.01, end - time.time())) and time.time() >= end: break
            return s.box.pop(k, None)
    # --- receiving from the PC
    def data(s, c, ip):
        h = readf(c); x = s.x[h["xfer"]]; lane = h.get("lane", 0); s.conns.setdefault(ip, []).append(c)
        if s.mode.get(ip) == "deaf": time.sleep(60); return
        while True:
            i, off, ln, crc = struct.unpack(">IqiI", rd(c, 20))
            if i >= 0xFFFFFFFE: break
            b = rd(c, ln); assert zlib.crc32(b) == crc
            if s.mode.get(ip) == "stall": time.sleep(90); return
            x["files"][i][off:off + ln] = b; new = (i, off) not in x["got"]; x["got"].add((i, off)); x["dup"] = x.get("dup", 0) + (not new); x["bytes"] += ln * new
            if lane and lane not in x.setdefault("lanes", set()): x["lanes"].add(lane); say("  first piece over link", lane, "at", x["bytes"] >> 20, "MB"); s.send({"t": "xfer_lane", "xfer": h["xfer"], "lane": lane})
            time.sleep(ln / s.rate * 4)
            if x["bytes"] >= x["total"] and not x.get("done"): x["done"] = True; s.send({"t": "done", "xfer": h["xfer"], "ok": True, "files": len(x["files"]), "bytes": x["bytes"], "ms": 1000, "active": 1000, "datesOk": 1, "datesFailed": 0})
        c.close(); s.conns[ip].remove(c)
    def cut(s, ips=("127.0.0.2",), control=False):
        for ip in ips:
            for c in s.conns.get(ip, []):
                try: c.shutdown(socket.SHUT_RDWR)
                except Exception: pass
                c.close()
            s.conns[ip] = []
        if control:
            try: s.ctl.shutdown(socket.SHUT_RDWR)
            except Exception: pass
    # --- sending to the PC
    def offer(s, xf, files, resume, tr):
        fs = [{"i": i, "path": n, "size": len(b), "mtime": m} for i, (n, b, m) in enumerate(files)]
        s.send({"t": "offer", "xfer": xf, "files": fs, "streams": 2, "chunk": C, "resume": resume, "title": "test 5 files", "try": tr})
        for _ in range(40):
            for k in ("accept", "already", "reject"):
                r = s.wait(k + ":" + xf, 0.25)
                if r: return r
            w = s.wait("wait:" + xf, 0.01)
            if w: time.sleep(1); fs and s.send({"t": "offer", "xfer": xf, "files": fs, "streams": 2, "chunk": C, "resume": resume, "title": "test 5 files", "try": tr})
    def push(s, xf, files, r, tr, stop, end="close", lane=0, only=None, share=(0, 1)):
        have = r.get("have") or {}; skip = set(r.get("skip") or []); d = socket.socket(); d.bind(("127.0.0.3" if lane else "127.0.0.2", 0)); d.connect(("127.0.0.1", 47701)); d.sendall(b"VLX1\x02"); frame(d, {"xfer": xf, "from": s.id, "try": tr, "lane": lane}); n = 0
        for i, (nm, b, m) in enumerate(files):
            if i in skip: continue
            g = set(have.get(str(i), []))
            for k in range(0, (len(b) + C - 1) // C):
                if k in g or (k % share[1]) != share[0]: continue
                if n >= stop: break
                z = bytes(b[k * C:(k + 1) * C]); d.sendall(struct.pack(">IqiI", i, k * C, len(z), zlib.crc32(z)) + z); n += len(z); time.sleep(len(z) / 60e6)
            if n >= stop: break
        if n >= stop: return (d.close(), n)[1] if end == "close" else (s.__dict__.setdefault("hang", []).append(d), n)[1]
        d.sendall(struct.pack(">IqiI", 0xFFFFFFFF, 0, 0, 0)); d.shutdown(socket.SHUT_WR); d.settimeout(8)
        try:
            while d.recv(4096): pass
        except Exception: pass
        d.close(); return n
ph = Phone(); p = subprocess.Popen([exe, "--here"]); time.sleep(14)
import uiautomation as ua; from PIL import ImageGrab; import ctypes
def shot(n): ImageGrab.grab(all_screens=True).save(f"shots/cut_{n}.png")
def press(t, sec=8):
    end = time.time() + sec
    while time.time() < end:
        for w in ua.GetRootControl().GetChildren():
            if "Velox" not in (w.Name or "") and w.ProcessId != p.pid: continue
            for c, _ in ua.WalkControl(w):
                if c.Name == t and c.ControlTypeName in ("ButtonControl", "TextControl") and not (w.Name == "Velox" and c.ControlTypeName == "ButtonControl" and t == "Send"): c.Click(simulateMove=False); return True
        time.sleep(0.5)
    return False
def log(): return "".join(open(os.path.join(r, f), encoding="utf-8", errors="replace").read() for base in (appdata, os.path.join(os.environ["LOCALAPPDATA"], "Velox")) for r, _, fs in os.walk(base) for f in fs if f.startswith("vlx-"))
try:
    ph.dial(); time.sleep(3); ph.send({"t": "knock", "what": "a file"}); time.sleep(2); say("accept:", press("Accept")); time.sleep(2)
    rnd = random.Random(5); mt = 1766000000000
    F = [(f"r{i}.bin", rnd.randbytes(int(z * C) + 137 * i), mt + i * 5000) for i, z in enumerate((30, 6, 25, 8, 35))]
    here = F[3]; q = os.path.join(DL, here[0]); open(q, "wb").write(here[1]); os.utime(q, (here[2] / 1000, here[2] / 1000))
    say("== the PC receives: five files, one there already, broken three times in three ways")
    xf = str(uuid.uuid4()); r = ph.offer(xf, F, False, 11); check(r and r["t"] == "accept" and r["skip"] == [3], f"first offer: skip {r and r.get('skip')}")
    ph.push(xf, F, r, 11, 33 * C); time.sleep(3.5); check(bool(ph.wait("xfer_lost:" + xf, 3)), "the PC says that try 11 is over")
    r = ph.offer(xf, F, True, 12); say("  second offer: skip", r and r.get("skip")); check(sorted(r["skip"]) == [0, 3], "finished files are remembered")
    ph.push(xf, F, r, 12, 9 * C, end="hang"); time.sleep(1); ph.cut(control=True); time.sleep(1); ph.dial(); time.sleep(4)
    r = ph.offer(xf, F, True, 13); say("  third offer: skip", r and r.get("skip"), "have", {k: len(v) for k, v in (r.get("have") or {}).items()}); check(set(r["skip"]) >= {0, 1, 3}, "still remembered after the second break")
    ph.push(xf, F, r, 13, 12 * C); time.sleep(4); r = ph.offer(xf, F, True, 14); check(set(r["skip"]) >= {0, 1, 3}, "and after the third")
    # the last part over two links at once, every piece twice
    a = threading.Thread(target=ph.push, args=(xf, F, r, 14, 1 << 40), kwargs={"lane": 0}); b = threading.Thread(target=ph.push, args=(xf, F, r, 14, 1 << 40), kwargs={"lane": 1}); a.start(); time.sleep(0.3); b.start(); time.sleep(0.2)
    ph.send({"t": "xfer_have", "xfer": xf}); h = ph.wait("xfer_have_a:" + xf, 5); say("  asked what's there:", h and {"skip": h.get("skip"), "have": {k: len(v) for k, v in (h.get("have") or {}).items()}, "gone": h.get("gone")})
    check(bool(ph.wait("xfer_lane:" + xf, 8)), "the PC names the second link"); d = ph.wait("done:" + xf, 40); check(bool(d and d.get("ok")), f"done: {d}"); a.join(); b.join()
    for n, by, m in F:
        f = os.path.join(DL, n); check(os.path.exists(f) and open(f, "rb").read() == by, f"{n} is the same, byte by byte")
    check(not [x for x in os.listdir(DL) if x.endswith(".velox-part")], "no half files left"); shot("1_received")
    r = ph.offer(str(uuid.uuid4()), F, False, 15); check(r and r["t"] == "already", "all there already")
    say("== the PC sends"); src = os.path.abspath("src5"); os.makedirs(src); G = {}
    for i, z in enumerate((40, 6, 30, 8, 45)):
        G[f"s{i}.bin"] = rnd.randbytes(int(z * C) + 911 * i); open(os.path.join(src, f"s{i}.bin"), "wb").write(G[f"s{i}.bin"])
    def give(tag):
        ph.last = None; subprocess.run([exe, "--send"] + [os.path.join(src, n) for n in G]); time.sleep(5); shot(f"2_{tag}_sendto"); w = ua.WindowControl(searchDepth=1, Name="Send with Velox"); d = w.TextControl(Name="Fake phone"); b0 = w.ButtonControl(Name="Send"); say("  chosen already:", b0.Exists(2)); (None if b0.Exists(0.2) else d.Click(simulateMove=False)); time.sleep(1); w.ButtonControl(Name="Send").Click(simulateMove=False); end = time.time() + 20
        while ph.last is None and time.time() < end: time.sleep(0.1)
    def upto(mb, sec=60):
        end = time.time() + sec
        while ph.last["bytes"] < mb * C and time.time() < end: time.sleep(0.05)
        say(f"  at {ph.last['bytes'] >> 20} MB")
    def fin(tag, sec=120):
        t = time.time()
        while not ph.last.get("done") and time.time() - t < sec: time.sleep(0.2)
        x = ph.last; ok = x.get("done") and all(bytes(b) == G[n] for n, b in zip(x["names"], x["files"])); check(bool(ok), f"{tag}: every byte the same; offers {x['offers']}, pieces twice {x.get('dup', 0)}, {time.time() - t:.0f} s after the last cut"); time.sleep(4); shot(f"3_{tag}")
    say("-- cut three times: data only, all connections, a link that goes dead"); ph.mode = {}; give("cuts"); upto(25); ph.cut(); upto(60); ph.cut(control=True); time.sleep(1.5); ph.dial(); upto(90); ph.mode = {"127.0.0.2": "stall"}; t = time.time()
    n0 = ph.last["offers"]
    while ph.last["offers"] == n0 and time.time() - t < 60: time.sleep(0.2)
    say(f"  dead link noticed after {time.time() - t:.0f} s"); check(ph.last["offers"] > n0, "a dead link is given up"); ph.mode = {}; fin("cuts")
    lane = os.path.join(os.environ["TEMP"], "vlx_lane.txt"); open(lane, "w").write("127.0.0.3")
    say("-- a second link takes over"); give("over"); fin("over"); check(ph.last["offers"] == 1 and ph.last.get("lanes") == {1}, f"without a stop: offers {ph.last['offers']}, links {ph.last.get('lanes')}")
    say("-- a second link that never answers"); ph.mode = {"127.0.0.3": "deaf"}; give("deaf"); fin("deaf"); check(ph.last["offers"] == 1, f"the file never stopped: offers {ph.last['offers']}")
    say("-- the second link dies right after taking over"); ph.mode = {}; give("dies"); end = time.time() + 30
    while not ph.last.get("lanes") and time.time() < end: time.sleep(0.01)
    ph.cut(("127.0.0.3",)); fin("dies"); say("  offers", ph.last["offers"])
except Exception:
    import traceback; traceback.print_exc(); BAD.append("the test itself"); shot("9_error")
l = log(); print("\n".join(x for x in l.split("\n") if "progress" not in x and any(k in x for k in ("[xfer]", "[send", "[hook]", "[crash", "rror", "[net]", "[home]", "[trust]")))[-26000:]); print("BAD:", BAD, flush=True); sys.stdout.flush(); os._exit(0)
