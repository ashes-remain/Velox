"""The PC and "Forget": both sides know it, the question comes, nobody tests with a stranger; and the tie in the panel."""
import ctypes, json, os, socket, subprocess, sys, time, uuid
sys.path.insert(0, os.path.dirname(__file__)); sys.stdout.reconfigure(encoding="utf-8", errors="replace")
from PIL import ImageGrab
from fakepeer import *
u = ctypes.windll.user32; T0 = time.time(); BAD = []
def say(*a): print(f"[{time.time() - T0:6.1f}]", *a, flush=True)
def check(ok, what): say("OK " if ok else "BAD", what); ok or BAD.append(what)
exe = os.path.abspath("out/Velox.exe"); data = os.path.join(os.environ["APPDATA"], "Velox"); os.makedirs(data, exist_ok=True); os.makedirs("shots", exist_ok=True)
pid = str(uuid.uuid5(uuid.NAMESPACE_DNS, "P30 Pro")); now = int(time.time() * 1000)
tie = {"at": now - 60000, "routes": [{"route": "router", "ok": True, "up": 85.6, "down": 75.2}, {"route": "hotspot", "ok": True, "up": 496.0, "down": 541.0}, {"route": "direct", "ok": True, "up": 533.6, "down": 515.2}]}
json.dump({"name": "Dell AIO", "fw_asked": "1", "lastrace_" + pid: json.dumps(tie)}, open(os.path.join(data, "settings.json"), "w"))
def settings(): return json.load(open(os.path.join(data, "settings.json"), encoding="utf-8"))
def shot(n): ImageGrab.grab(all_screens=True).save(f"shots/trust_{n}.png"); say("shot", n)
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
def source(who):
    c = socket.create_connection((HOST, PORT), 5); c.sendall(b"VLX1\x04"); frame(c, {"secs": 1, "from": who} if who else {"secs": 1}); c.settimeout(5); n = 0
    try:
        while n < 5_000_000:
            b = c.recv(65536)
            if not b: break
            n += len(b)
    except Exception: pass
    c.close(); return n
try:
    a = Peer("P30 Pro", "android", "0.2.5.1"); time.sleep(4); shot("1_new"); check(bool(seen("Not accepted yet")), "a new device: Not accepted yet")
    check(source(a.id) == 0, "speed test data for a device that isn't accepted: refused"); check(source(None) == 0, "... and without a name: refused")
    a.knock(); check(a.gate("asked"), "it knocks, the PC asks"); press("Accept", "ButtonControl"); check(a.gate("open"), "accepted"); time.sleep(1)
    check(source(a.id) > 1_000_000, "speed test data for an accepted device"); check(not seen("Not accepted yet"), "the row says nothing about it any more")
    press("P30 Pro"); time.sleep(2); shot("2_tie"); say("panel:", seen("PICK"), seen("about the same")); check(bool(seen("No test with this device yet")), "results of an older Velox are gone")
    say("--- the phone forgets the PC"); a.log.clear(); a.send({"t": "forgot"}); check(got(a, "forgot_a"), "the PC answers"); time.sleep(1.5); shot("3_forgotten"); check("tr_" + pid not in settings(), "the PC has forgotten it too"); check(bool(seen("Not accepted yet")), "the PC says so")
    a.log.clear(); write("Hello again"); check(got(a, "knock"), "the PC knocks at its next message"); check(got(a, "msg"), "the message goes after the answer"); shot("4_after")
    say("--- the PC forgets the phone"); a.log.clear(); press("P30 Pro"); btn = [c for w, c in every() if c.AutomationId == "ChatMoreBtn"]; say("menu button:", len(btn)); btn and btn[0].Click(simulateMove=False); time.sleep(1.5); shot("5_menu"); press("Forget this device", "MenuItemControl") or press("Forget this device"); time.sleep(1.5); shot("6_ask"); press("Forget this device", "ButtonControl")
    check(got(a, "forgot"), "the phone is told"); time.sleep(3); s = settings(); check("tr_" + pid not in s and "fgt_" + pid not in s, "forgotten here, nothing left to tell"); shot("7_gone")
    b = Peer("P30 Pro", "android", "0.2.5.1", key=a.key); time.sleep(3); check(not any(e.get("t") == "gate" and e.get("s") == "open" for e in b.log), "it isn't open when it comes back"); check(not any(e.get("t") == "forgot" for e in b.log), "and it isn't told twice")
    b.knock(); check(b.gate("asked"), "it knocks, the PC asks again"); press("Accept", "ButtonControl"); check(b.gate("open"), "accepted again")
    say("--- forgotten while the phone is away"); press("P30 Pro"); write("one line so there is a chat"); time.sleep(2); b.s.shutdown(socket.SHUT_RDWR); time.sleep(11); btn = [c for w, c in every() if c.AutomationId == "ChatMoreBtn"]; btn and btn[0].Click(simulateMove=False); time.sleep(1.5); press("Forget this device", "MenuItemControl") or press("Forget this device"); time.sleep(1.5); press("Forget this device", "ButtonControl"); time.sleep(3); check("fgt_" + pid in settings(), "remembered: it doesn't know yet")
    c = Peer("P30 Pro", "android", "0.2.5.1", key=a.key); check(got(c, "forgot"), "told as soon as it's back"); time.sleep(2); check("fgt_" + pid not in settings(), "and that's settled"); shot("8_back")
    say("--- an older Velox"); d = Peer("Old phone", "android", "0.2.5"); time.sleep(2); d.knock(); d.gate("asked"); press("Accept", "ButtonControl"); check(d.gate("open"), "accepted"); check(source(None) > 1_000_000, "an older Velox doesn't say who it is: allowed while one is accepted")
except Exception:
    import traceback; traceback.print_exc(); BAD.append("the script broke"); shot("broken")
say("BAD:", BAD)
for f in [os.path.join(data, x) for x in os.listdir(data)] + [os.path.join(data, "logs", x) for x in (os.listdir(os.path.join(data, "logs")) if os.path.isdir(os.path.join(data, "logs")) else [])]:
    if os.path.isfile(f) and f.endswith((".log", ".txt")): print("=====", f); print(open(f, encoding="utf-8", errors="replace").read()[-6000:])
os._exit(0)
