import ctypes, json, os, subprocess, sys, time
sys.path.insert(0, os.path.dirname(__file__))
from PIL import ImageGrab
u = ctypes.windll.user32
exe = os.path.abspath("out/Velox.exe"); data = os.path.join(os.environ["APPDATA"], "Velox"); os.makedirs(data, exist_ok=True); os.makedirs("shots", exist_ok=True)
json.dump({"name": "Dell AIO", "fw_asked": "1"}, open(os.path.join(data, "settings.json"), "w"))
def shot(n): ImageGrab.grab(all_screens=True).save(f"shots/panel_{n}.png"); print("shot", n, flush=True)
p = subprocess.Popen([exe]); time.sleep(14); h = u.FindWindowW(None, "Velox")
subprocess.run(["powershell", "-command", "Set-DisplayResolution -Width 1920 -Height 1080 -Force"]); time.sleep(4); print("screen", u.GetSystemMetrics(0), u.GetSystemMetrics(1))
import uiautomation as ua
ua.SetGlobalSearchTimeout(5); win = ua.WindowControl(searchDepth=1, Name="Velox")
from fakepeer import *
def press(t):
    for w in ua.GetRootControl().GetChildren():
        for c, _ in ua.WalkControl(w):
            if c.Name == t and c.ControlTypeName == "ButtonControl" and w.Name != "Velox": c.Click(simulateMove=False); return
a = Peer("P30 Pro", "android", "0.2.5"); time.sleep(3); a.knock(); time.sleep(3); press("Accept"); time.sleep(2); u.SetForegroundWindow(h)
def size(w, hh): u.ShowWindow(h, 9); u.MoveWindow(h, 0, 0, w, hh, True); time.sleep(1.5)
size(1366, 728); win.TextControl(Name="P30 Pro").Click(simulateMove=False); time.sleep(2); shot("0_before")
a.send({"t": "test_line", "text": "━━━━━━ Test 7 · 04:20 · All routes ━━━━━━", "no": 1, "run": "zz", "left": 90}); time.sleep(1.5); shot("0b_other_tests")
a.send({"t": "test_end", "mid": "q1"}); time.sleep(1.5)
b = win.ButtonControl(Name="Test"); b.Click(simulateMove=False); time.sleep(2); press("Test")
for i in range(6): time.sleep(4); shot(f"1_running{i}")
end = time.time() + 200
while time.time() < end and win.ButtonControl(Name="Test").Exists(1) is False: time.sleep(2)
time.sleep(3); shot("2_done")
def wheel(d, n=1):
    r = win.BoundingRectangle; u.SetCursorPos(r.right - 150, r.top + 420); time.sleep(0.2)
    for _ in range(n): u.mouse_event(0x0800, 0, 0, d, 0); time.sleep(0.05)
    time.sleep(1)
for t in ("Show what happened", "Show the full log ▾"):
    try:
        wheel(120, 20); c = win.TextControl(Name=t)
        for _ in range(12):
            r = c.BoundingRectangle; wr = win.BoundingRectangle
            if r.height() > 0 and r.bottom < wr.bottom - 30: break
            wheel(-120, 1)
        c.Click(simulateMove=False); time.sleep(1.5); print("opened", ascii(t))
    except Exception as e: print("not opened", ascii(t), ascii(e)[:100])
for n, w, hh in (("1366x768_150", 911, 520), ("1366x768_125", 1093, 590), ("1080p_150", 1280, 690), ("1366x768", 1366, 728), ("1080p", 1920, 1040)):
    size(w, hh); wheel(120, 30); shot(n + "_top"); wheel(-120, 6); shot(n + "_mid"); wheel(-120, 60); shot(n + "_end")
os._exit(0)
