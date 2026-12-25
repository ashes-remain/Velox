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
from fakepeer import scenario
# The firewall line's [Fix]: the real rule, on a real Windows.
def rules(): return subprocess.run(["netsh", "advfirewall", "firewall", "show", "rule", "name=all", "dir=in"], capture_output=True, text=True).stdout
print("rule before:", "Velox" in rules())
for c, _ in ua.WalkControl(win):
    if c.ControlTypeName == "ButtonControl" and c.Name == "Fix": c.Click(simulateMove=False); break
time.sleep(12); r = rules(); i = r.find("Velox"); print("rule after:", i >= 0); print(r[max(0, i - 80):i + 700] if i >= 0 else ""); shot("0b_fixed")
try:
    def press(t, main=False):
        for w in ua.GetRootControl().GetChildren():
            for c, _ in ua.WalkControl(w):
                if c.Name == t and c.ControlTypeName in ("ButtonControl", "TextControl") and (main or w.Name != "Velox"): c.Click(simulateMove=False); print("  pressed", t); return
        print("  no button", t)
    a2, _ = scenario(shot, tap, press)
    for c, _ in ua.WalkControl(win):
        if c.AutomationId == "ChatMoreBtn": c.Click(simulateMove=False); break
    time.sleep(1.5); shot("7a_chatmenu"); u.keybd_event(0x1B, 0, 0, 0); time.sleep(1)
    # The message box: several lines, Enter sends.
    for c, _ in ua.WalkControl(win):
        if c.AutomationId == "MsgBox":
            subprocess.run(["powershell", "-command", "Set-Clipboard -Value \"first line`r`nsecond line`r`nthird line\""]); c.Click(simulateMove=False); time.sleep(.5); ua.SendKeys("{Ctrl}v"); time.sleep(1); shot("7b_paste")
            c.RightClick(simulateMove=False); time.sleep(1); shot("7c_editmenu"); u.keybd_event(0x1B, 0, 0, 0); time.sleep(.5); ua.SendKeys("{Enter}"); time.sleep(3); shot("7d_sent"); print("  the message arrived:", [e.get("text") for e in a2.log if e.get("t") == "msg"][-1:]); break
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
try:
    tap("LOSTREALMX") ; time.sleep(2); shot("20_results")
    for c, _ in ua.WalkControl(win):
        if c.ControlTypeName == "TextControl" and (c.Name or "").endswith("Compare with the last test") and c.BoundingRectangle.width() > 0: c.Click(simulateMove=False); time.sleep(1); shot("21b_compare"); break
    for c, _ in ua.WalkControl(win):
        if False and "Compare with the last test" in (c.Name or ""): c.Click(simulateMove=False); break
    time.sleep(1.5); shot("21_compare")
    bs = [c for c, _ in ua.WalkControl(win) if c.ControlTypeName == "ButtonControl" and c.Name == "\ue712"]; print("dots:", len(bs)); bs[-1].Click(simulateMove=False); time.sleep(1.5); shot("22_testmenu"); u.keybd_event(0x1B, 0, 0, 0); time.sleep(1)
    u.SetCursorPos(500, 400); [u.mouse_event(0x0800, 0, 0, 240, 0) or time.sleep(.2) for _ in range(6)]; time.sleep(1); shot("23a_up")
    es = [c for c, _ in ua.WalkControl(win) if c.ControlTypeName == "EditControl"]; print("edits:", [e.Name for e in es][:6])
    for e in es:
        r = e.BoundingRectangle
        if "winget" in (e.GetValuePattern().Value or ""):
            u.SetCursorPos(r.left + 14, r.top + 9); time.sleep(.3); u.mouse_event(8, 0, 0, 0, 0); u.mouse_event(16, 0, 0, 0, 0); time.sleep(1.5); shot("23_word"); u.keybd_event(0x1B, 0, 0, 0); time.sleep(1); break
except Exception: import traceback; traceback.print_exc(); shot("error2")
def reg(): return subprocess.run(["reg", "query", r"HKCU\Software\Classes\*\shell\Velox.Send", "/s"], capture_output=True, text=True).stdout
print("right-click entry:", reg())
try:
    for n in ("one.bin", "two.bin"): open(n, "wb").write(os.urandom(3_000_000))
    t0 = time.time(); a = subprocess.Popen([exe, "--send", os.path.abspath("one.bin")]); b = subprocess.Popen([exe, "--send", os.path.abspath("two.bin")]); a.wait(60); b.wait(60); print("handed over in", round(time.time() - t0, 1), "s, processes", alive()); time.sleep(4); shot("24_sendto")
    sw = ua.WindowControl(searchDepth=1, Name="Send with Velox"); sw.TextControl(Name="LOSTREALMX").Click(simulateMove=False); time.sleep(1); sw.TextControl(Name="Hotspot").Click(simulateMove=False); time.sleep(1); shot("25_sendroute")
    for c, _ in ua.WalkControl(sw):
        if c.ControlTypeName == "ButtonControl" and (c.Name or "").startswith("Send"): print("button:", c.Name); c.Click(simulateMove=False); break
    time.sleep(3); shot("26_sent")
except Exception: import traceback; traceback.print_exc(); shot("error3")
# X hides to the tray; opening it again brings the same one back.
u.PostMessageW(h, 0x0010, 0, 0); time.sleep(3)
print("after X: visible", u.IsWindowVisible(h), "processes", alive()); shot("10_tray")
subprocess.run([exe]); time.sleep(3); print("opened again: visible", u.IsWindowVisible(h), "processes", alive())
# A newer Velox asks the running one to close and takes over.
open(os.path.join(data, "running.txt"), "w").write("0.2.3"); q = subprocess.Popen([exe, "--tray"]); time.sleep(20)
print("take-over: old ended", p.poll() is not None, "new runs", q.poll() is None, "window visible", bool(hwnd()) and u.IsWindowVisible(hwnd()))
print("right-click entry after the take-over:", reg())
subprocess.run(["taskkill", "/F", "/IM", "Velox.exe"], capture_output=True)
for f in ("crash.log",):
    fp = os.path.join(data, f); print("==", f, open(fp, encoding="utf-8").read()[:6000] if os.path.exists(fp) else "none")
import glob, shutil
for f in glob.glob(os.path.join(data, "logs", "*")) + glob.glob(os.path.join(data, "*.log")): shutil.copy(f, "shots/win_" + os.path.basename(f) + ".txt")
