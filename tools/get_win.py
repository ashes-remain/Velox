import ctypes, glob, hashlib, json, os, subprocess, time, urllib.request, cv2
from PIL import ImageGrab
u = ctypes.windll.user32; exe = os.path.abspath("out/Velox.exe"); data = os.path.join(os.environ["APPDATA"], "Velox"); os.makedirs(data, exist_ok=True)
json.dump({"name": "Test PC", "fw_asked": "1"}, open(os.path.join(data, "settings.json"), "w"))
want = hashlib.sha256(open(glob.glob("out/*.apk")[0], "rb").read()).hexdigest()
def shot(n):
    f = f"shots/get_{n}.png"; ImageGrab.grab(all_screens=True).save(f); t, *_ = cv2.QRCodeDetector().detectAndDecode(cv2.imread(f)); print("shot", n, "| QR says:", t or "-", flush=True)
subprocess.Popen([exe]); time.sleep(16); shot("w0")
import uiautomation as ua
ua.SetGlobalSearchTimeout(5)
def press(t):
    for w in ua.GetRootControl().GetChildren():
        for c, _ in ua.WalkControl(w):
            if t in (c.Name or "") and c.ControlTypeName == "ButtonControl": print("press", c.Name); c.Click(simulateMove=False); return True
    print("no button", t)
b = urllib.request.urlopen("http://127.0.0.1:47701/velox.apk", timeout=30).read(); print("from the PC:", len(b), "the same file as the release:", hashlib.sha256(b).hexdigest() == want, flush=True)
press("Pair with QR"); time.sleep(4); shot("w1_pair"); press("Get the app"); time.sleep(4); shot("w2_get")
os._exit(0)
