import ctypes, json, os, subprocess, sys, time
sys.path.insert(0, os.path.dirname(__file__))
from PIL import ImageGrab
u = ctypes.windll.user32
exe = os.path.abspath("out/Velox.exe"); data = os.path.join(os.environ["APPDATA"], "Velox"); os.makedirs(os.path.join(data, "history"), exist_ok=True)
os.makedirs("shots", exist_ok=True)
now = int(time.time() * 1000)
for n, plat in (("OnePlus CPH2749", "android"), ("Dell all in one", "windows")):
    json.dump({"id": "11111111-2222-3333-4444-" + n[:4].encode().hex().ljust(12, "0"), "name": n, "plat": plat, "events": [{"k": "text", "mine": False, "text": "hello", "time": now - 86400000}]},
              open(os.path.join(data, "history", n[:4] + ".json"), "w"))
from seeds import seeds
json.dump({"id": "99999999-2222-3333-4444-000000000000", "name": "LOSTREALMX", "plat": "windows", "events": seeds(now)}, open(os.path.join(data, "history", "seed.json"), "w"))
json.dump({"name": "Test PC", "fw_asked": "1"}, open(os.path.join(data, "settings.json"), "w"))
def hwnd(): return u.FindWindowW(None, "Velox")
def shot(name):
    ImageGrab.grab(all_screens=True).save(f"shots/win_{name}.png"); print("shot", name)
def alive(): return subprocess.run(["tasklist", "/FI", "IMAGENAME eq Velox.exe"], capture_output=True, text=True).stdout.count("Velox.exe")
p = subprocess.Popen([exe]); time.sleep(14)
h = hwnd(); print("window:", h, "processes:", alive())
u.ShowWindow(h, 9); u.MoveWindow(h, 0, 0, 1024, 735, True); u.SetForegroundWindow(h); time.sleep(2); shot("0_start")
import uiautomation as ua
ua.SetGlobalSearchTimeout(5)
win = ua.WindowControl(searchDepth=1, Name="Velox")
def tap(t):
    c = win.TextControl(Name=t); c.Click(simulateMove=False)
subprocess.run(["powershell", "-command", "Set-DisplayResolution -Width 1920 -Height 1080 -Force"]); time.sleep(4)
from fakepeer import *
def press(t):
    for w in ua.GetRootControl().GetChildren():
        for c, _ in ua.WalkControl(w):
            if c.Name == t and c.ControlTypeName == "ButtonControl" and w.Name != "Velox": c.Click(simulateMove=False); return
print("screen", u.GetSystemMetrics(0), u.GetSystemMetrics(1))
a = Peer("Eyad RM11", "android"); time.sleep(3); a.knock(); time.sleep(3); press("Accept"); time.sleep(1)
b = Peer("P30 Pro", "android"); time.sleep(3); b.knock(); time.sleep(3); press("Accept"); time.sleep(1); b.msg("Movie night?")
a.msg("Did the movie arrive?"); x = str(uuid.uuid4()); f = [("The Odyssey (2026) 2160p.mkv", 60_000_000)]; r = a.offer(x, f[0][0], f); a.data(x, f, r or {}, 60); time.sleep(2); a.msg("That was fast!")
W, H = u.GetSystemMetrics(0), u.GetSystemMetrics(1)
for n, w, hh in (("small", 1024, 735), ("wide", W, H - 48)):
    u.MoveWindow(h, 0, 0, w, hh, True); time.sleep(3)
    if n == "small": shot("pc_home"); tap("Eyad RM11")
    time.sleep(3); shot("pc_" + n)
os._exit(0)
