"""0.2.5.8 on a real Windows: files safe on the disk, a kill in the middle, recordings, windows that close."""
import threading, ctypes, json, os, socket, subprocess, sys, time, uuid
sys.path.insert(0, os.path.dirname(__file__)); sys.stdout.reconfigure(encoding="utf-8", errors="replace")
from PIL import ImageGrab
from fakepeer import *
u = ctypes.windll.user32; T0 = time.time(); BAD = []
def say(*a): print(f"[{time.time() - T0:6.1f}]", *a, flush=True)
def check(ok, what): say("OK " if ok else "BAD", what); ok or BAD.append(what)
exe = os.path.abspath("out/Velox.exe"); data = os.path.join(os.environ["APPDATA"], "Velox"); os.makedirs(data, exist_ok=True); os.makedirs("shots", exist_ok=True)
pid = str(uuid.uuid5(uuid.NAMESPACE_DNS, "P30 Pro")); now = int(time.time() * 1000)
tie = {"at": now - 60000, "routes": [{"route": "router", "ok": True, "up": 85.6, "down": 75.2}, {"route": "hotspot", "ok": True, "up": 496.0, "down": 541.0}, {"route": "direct", "ok": True, "up": 533.6, "down": 515.2}]}
json.dump({"name": "Dell AIO", "fw_asked": "1", "card_off": "1"}, open(os.path.join(data, "settings.json"), "w"))
def settings(): return json.load(open(os.path.join(data, "settings.json"), encoding="utf-8"))
def shot(n): ImageGrab.grab(all_screens=True).save(f"shots/w58_{n}.png"); say("shot", n)
subprocess.Popen([exe, "--here"]); time.sleep(14); h = u.FindWindowW(None, "Velox")
subprocess.run(["powershell", "-command", "Set-DisplayResolution -Width 1920 -Height 1080 -Force"]); time.sleep(4)
import uiautomation as ua
ua.SetGlobalSearchTimeout(4); win = ua.WindowControl(searchDepth=1, Name="Velox"); u.ShowWindow(h, 9); u.MoveWindow(h, 0, 0, 1500, 900, True); u.SetForegroundWindow(h)
def every():
    for w in ua.GetRootControl().GetChildren():
        for c, _ in ua.WalkControl(w): yield w, c
def press(t, kind=None, sec=6):
    end = time.time() + sec
    while time.time() < end:
        for w, c in every():
            if c.Name == t and (kind is None or c.ControlTypeName == kind) and c.BoundingRectangle.width() > 0: c.Click(simulateMove=False); time.sleep(1); return True
        time.sleep(0.5)
    say("NOT THERE:", t); return False
def seen(t): return [c.Name for w, c in every() if t in (c.Name or "")][:4]
def got(p, t, sec=8):
    end = time.time() + sec
    while time.time() < end:
        if any(e.get("t") == t for e in p.log): return True
        time.sleep(0.2)
    return False
def write(text):
    for w, c in every():
        if c.ControlTypeName == "EditControl" and c.BoundingRectangle.width() > 200 and w.Name == "Velox": c.Click(simulateMove=False); time.sleep(0.3); ua.SendKeys(text + "{Enter}", interval=0.02); return
    say("no box to write in")

import hashlib, zipfile, glob
LA = os.path.join(os.environ["LOCALAPPDATA"], "Velox"); DL = os.path.join(os.path.expanduser("~"), "Downloads", "Velox")
def md5(f): return hashlib.md5(open(f, "rb").read()).hexdigest()
def want(n): return hashlib.md5(b"".join(bytes([k & 255]) * min(1 << 20, n - (k << 20)) for k in range((n + (1 << 20) - 1) >> 20))).hexdigest()
def logs(): return "".join(open(f, encoding="utf-8", errors="replace").read() for f in sorted(glob.glob(LA + "/logs/vlx-*.log")))
def more(): b = [c for w, c in every() if c.AutomationId == "ChatMoreBtn"]; b and b[0].Click(simulateMove=False); time.sleep(1.5); return bool(b)
def until(f, sec):
    end = time.time() + sec
    while time.time() < end:
        r = f()
        if r: return r
        time.sleep(0.5)
    return None
try:
    a = Peer("P30 Pro", "android", "0.2.5.7"); time.sleep(3); a.knock(); a.gate("asked"); press("Accept", "ButtonControl"); check(a.gate("open"), "accepted"); press("P30 Pro"); time.sleep(2)
    say("== files"); x = str(uuid.uuid4()); f = [("one.bin", 90_000_000)]; a.turn(x); r = a.offer(x, "one.bin", f); t = time.time(); a.data(x, f, r or {}, 400); d = a.wait("done:" + x, 30); a.end(x)
    check(bool(d and d.get("ok")), f"90 MB: {d and d.get('ok')} after {time.time() - t:.1f} s"); check(md5(DL + "/one.bin") == want(90_000_000), "the same, byte by byte")
    x = str(uuid.uuid4()); f = [(f"many/s{i}.bin", 20_000 + i) for i in range(300)]; a.turn(x); r = a.offer(x, "many (300 files)", f); t = time.time(); a.data(x, f, r or {}, 400); d = a.wait("done:" + x, 60); a.end(x)
    check(bool(d and d.get("ok")), f"300 small ones: {d and d.get('ok')} after {time.time() - t:.1f} s"); check(len(os.listdir(DL + "/many")) == 300 and all(md5(f"{DL}/many/s{i}.bin") == want(20_000 + i) for i in range(300)), "all there, all right, no half files")
    say("== killed in the middle"); x = str(uuid.uuid4()); f = [("cut.bin", 120_000_000), ("small.bin", 50_000)]; a.turn(x); r = a.offer(x, "cut", f); a.data(x, f, r or {}, 15, 0.5, True) if False else threading.Thread(target=lambda: a.data(x, f, r or {}, 12), daemon=True).start(); time.sleep(6)
    subprocess.run(["taskkill", "/f", "/im", "Velox.exe"], capture_output=True); time.sleep(2); pf = DL + "/cut.bin.velox-part"; check(os.path.exists(pf) and not os.path.exists(DL + "/cut.bin"), "a half file, and it doesn't look whole")
    with open(pf, "r+b") as o: o.seek(5 * (1 << 20) + 777); o.write(b"broken!")
    subprocess.Popen([exe, "--here"]); time.sleep(14); a2 = Peer("P30 Pro", "android", "0.2.5.7", key=a.key); time.sleep(3); a2.turn(x); r = a2.offer(x, "cut", f, resume=True); w = [e.get("why") for e in a2.log if e.get("t") == "wait"]; say("first answer:", r and r["t"], w)
    if not r or r["t"] != "accept":
        for _ in range(20):
            a2.send({"t": "offer", "xfer": x, "files": [{"i": i, "path": p, "size": n, "mtime": 1766000000000 + i} for i, (p, n) in enumerate(f)], "streams": 1, "chunk": 1 << 20, "resume": True, "title": "cut"}); r = a2.wait("accept:" + x, 1.5)
            if r: break
    have = ((r or {}).get("have") or {}).get("0", []); check(len(have) > 20 and 5 not in have, f"{len(have)} pieces are kept, the damaged one isn't"); a2.data(x, f, r or {}, 400); d = a2.wait("done:" + x, 30); a2.end(x); check(bool(d and d.get("ok")) and md5(DL + "/cut.bin") == want(120_000_000), "finished, and the same byte by byte")
    say([l for l in logs().split("\n") if "checked what" in l or "onto the disk" in l][-4:]); win = ua.WindowControl(searchDepth=1, Name="Velox"); h = u.FindWindowW(None, "Velox"); u.ShowWindow(h, 9); u.MoveWindow(h, 0, 0, 1500, 900, True); u.SetForegroundWindow(h); press("P30 Pro"); time.sleep(2)
    say("== the order"); x = str(uuid.uuid4()); f = [("slow.bin", 40_000_000)]; a2.turn(x); r = a2.offer(x, "slow.bin", f); th = threading.Thread(target=lambda: a2.data(x, f, r or {}, 6)); th.start(); time.sleep(2); a2.msg("written while the file runs"); time.sleep(1.5); shot("1_order")
    def y(t): return [c.BoundingRectangle.top for w, c in every() if (c.Name or "") == t and c.BoundingRectangle.left > 300][-1:]
    say("message at", y("written while the file runs"), "file at", y("slow.bin")); check(bool(y("slow.bin")) and bool(y("written while the file runs")) and y("slow.bin")[0] > y("written while the file runs")[0], "the running file stays at the bottom"); th.join(); a2.wait("done:" + x, 20); a2.end(x); time.sleep(1)
    say("== the window of what happened"); a2.send({"t": "note", "text": "Something happened here"}); time.sleep(1.5); op = lambda: bool(seen("What happened"))
    check(press("Something happened here"), "its line is there"); time.sleep(1); check(op(), "it opens"); shot("2_steps"); press("✕", "ButtonControl"); time.sleep(1); check(not op(), "closed by its X")
    press("Something happened here"); time.sleep(1); check(op(), "open again"); ua.SendKeys("{Esc}"); time.sleep(1); check(not op(), "closed by Esc")
    press("Something happened here"); time.sleep(1); ua.Click(900, 120); time.sleep(1); check(not op(), "closed by a click beside it"); 
    press("Something happened here"); time.sleep(1); e = [c for w, c in every() if c.ControlTypeName == "EditControl" and "Something happened" in (c.Name or c.GetValuePattern().Value if c.GetPattern(ua.PatternId.ValuePattern) else "")]; say("text boxes:", len(e)); e and e[0].DoubleClick(simulateMove=False); time.sleep(0.5); check(op(), "selecting text leaves it open"); ua.Click(900, 120); time.sleep(1); check(not op(), "and then a click beside it closes it")
    say("== recordings"); more(); shot("3_menu"); check(press("Record this PC's Wi-Fi"), "started from the menu"); time.sleep(5); more(); check(press("Stop the Wi-Fi recording"), "stopped"); time.sleep(4); rs = glob.glob(LA + "/recordings/*"); say(rs); check(len(rs) == 1, "its file"); rs and print(open(rs[0], encoding="utf-8").read()[:900])
    more(); shot("4_menu"); check(bool(seen("Recording · ")), "it stands in the menu"); press("Collect both: last hour"); time.sleep(9); got = [x for x in os.listdir(DL) if "recording" in x]; check(len(got) == 1, f"it comes along with the log: {got}"); shot("5_logs"); lf = [x for x in os.listdir(DL) if x.endswith(".txt") and "recording" not in x]; lf and print(open(DL + "/" + sorted(lf)[-1], encoding="utf-8").read()[:400])
    say("== the deep one"); more(); check(press("Deep recording…"), "started"); time.sleep(25); shot("6_deep"); more(); check(press("Stop the deep recording"), "stopped"); z = until(lambda: glob.glob(LA + "/recordings/*.zip"), 300); time.sleep(5); check(bool(z), "its file"); shot("7_deep")
    for q in z or []:
        with zipfile.ZipFile(q) as o:
            for n in o.infolist(): t = o.read(n).decode("utf-8", "replace"); say("  ", n.filename, n.file_size, "names in it:", sum(t.lower().count(k.lower()) for k in (os.environ["COMPUTERNAME"], "P30 Pro"))); print(t[:700])
    say("left behind:", glob.glob(os.environ["ProgramData"] + "/Velox.deep*"), [x for x in os.listdir(LA + "/recordings")])
except Exception:
    import traceback; traceback.print_exc(); BAD.append("the script broke"); shot("broken")
say("BAD:", BAD); print("\n".join(l for l in logs().split("\n") if "[card]" in l or "rror" in l)[-5000:])
c = LA + "/crash.log"; print("crash log:", open(c).read()[-3000:] if os.path.exists(c) else "none"); sys.stdout.flush(); os._exit(0)
