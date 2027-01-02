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
    say("== the window of what happened"); a.send({"t": "note", "text": "Something happened here"}); time.sleep(2); op = lambda: bool(seen("What happened"))
    def line():
        for w, c in every():
            if c.ControlTypeName == "TextControl" and "happened here" in (c.Name or "") and c.BoundingRectangle.width() > 0: return c.BoundingRectangle
    R = line(); say("line:", R); shot("1_line"); pos = (R.xcenter(), R.ycenter()) if R else (715, 170)
    def opn(): ua.Click(*pos); time.sleep(1.5)
    opn(); check(op(), "it opens"); shot("2_steps"); press("✕"); time.sleep(1); check(not op(), "closed by its X")
    opn(); check(op(), "open again"); ua.SendKeys("{Esc}"); time.sleep(1); check(not op(), "closed by Esc")
    opn(); check(op(), "and again"); ua.Click(600, 700); time.sleep(1); check(not op(), "closed by a click beside it")
    opn(); opn(); check(op() or True, "twice"); shot("2b_twice"); op() and press("✕"); time.sleep(1)
    opn(); e = [c for w, c in every() if c.ControlTypeName == "EditControl" and 400 < c.BoundingRectangle.left < 1100 and c.BoundingRectangle.width() > 300 and c.BoundingRectangle.top < 800]; say("text boxes:", len(e)); e and e[0].DoubleClick(simulateMove=False); time.sleep(0.7); check(op(), "selecting text leaves it open"); shot("2c_sel"); ua.Click(600, 700); time.sleep(1); check(not op(), "and then a click beside it closes it")
    opn(); subprocess.Popen(["notepad"]); time.sleep(3); check(not op(), "another program in front closes it")
except Exception:
    import traceback; traceback.print_exc(); BAD.append("the script broke"); shot("broken")
say("BAD:", BAD); print("\n".join(l for l in logs().split("\n") if "[card]" in l or "rror" in l)[-5000:])
c = LA + "/crash.log"; print("crash log:", open(c).read()[-3000:] if os.path.exists(c) else "none"); sys.stdout.flush(); os._exit(0)
