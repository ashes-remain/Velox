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
from fakepeer import scenario
# The firewall line's [Fix]: the real rule, on a real Windows.
def rules(): return subprocess.run(["netsh", "advfirewall", "firewall", "show", "rule", "name=all", "dir=in"], capture_output=True, text=True).stdout
print("rule before:", "Velox" in rules())
for c, _ in ua.WalkControl(win):
    if c.ControlTypeName == "ButtonControl" and c.Name == "Fix": c.Click(simulateMove=False); break
time.sleep(12); r = rules(); i = r.find("Velox"); print("rule after:", i >= 0); print(r[max(0, i - 80):i + 700] if i >= 0 else ""); shot("0b_fixed")
try:
    scenario(shot, tap)
    # The menu behind the three dots: words, not squares.
    for b in reversed([c for c, _ in ua.WalkControl(win) if c.ControlTypeName == "ButtonControl" and c.Name == "\ue712"]):
        b.Click(simulateMove=False); break
    time.sleep(1.5); shot("7_menu"); u.keybd_event(0x1B, 0, 0, 0); time.sleep(1)
    for c, _ in ua.WalkControl(win):
        if c.ControlTypeName == "TextControl" and (c.Name or "").startswith("Show offline"): c.Click(simulateMove=False); break
    time.sleep(2); shot("8_offline_open")
    for c, _ in ua.WalkControl(win):
        if c.ControlTypeName == "ButtonControl" and c.Name == "Settings": c.Click(simulateMove=False); break
    time.sleep(2.5); shot("9_settings"); s = ua.WindowControl(Name="Velox settings"); s.GetWindowPattern().Close(); time.sleep(1)
except Exception as e:
    import traceback; traceback.print_exc(); shot("error")
# X hides to the tray; opening it again brings the same one back.
u.PostMessageW(h, 0x0010, 0, 0); time.sleep(3)
print("after X: visible", u.IsWindowVisible(h), "processes", alive()); shot("10_tray")
subprocess.run([exe]); time.sleep(3); print("opened again: visible", u.IsWindowVisible(h), "processes", alive())
# A newer Velox asks the running one to close and takes over.
open(os.path.join(data, "running.txt"), "w").write("0.2.1"); q = subprocess.Popen([exe, "--tray"]); time.sleep(20)
print("take-over: old ended", p.poll() is not None, "new runs", q.poll() is None, "window visible", bool(hwnd()) and u.IsWindowVisible(hwnd()))
subprocess.run(["taskkill", "/F", "/IM", "Velox.exe"], capture_output=True)
for f in ("crash.log",):
    fp = os.path.join(data, f); print("==", f, open(fp, encoding="utf-8").read()[:6000] if os.path.exists(fp) else "none")
import glob, shutil
for f in glob.glob(os.path.join(data, "logs", "*")) + glob.glob(os.path.join(data, "*.log")): shutil.copy(f, "shots/win_" + os.path.basename(f) + ".txt")
