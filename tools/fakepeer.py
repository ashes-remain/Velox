"""Stand-in devices for looking at Velox on a test machine: they connect, send messages and slow transfers."""
import json, os, socket, struct, sys, threading, time, uuid, zlib

HOST, PORT = "127.0.0.1", int(os.environ.get("VPORT", "47701"))

def frame(s, j):
    b = json.dumps(j).encode(); s.sendall(struct.pack(">I", len(b)) + b)
def rd(s, n):
    b = b""
    while len(b) < n:
        c = s.recv(n - len(b))
        if not c: raise EOFError
        b += c
    return b
def readf(s): return json.loads(rd(s, struct.unpack(">I", rd(s, 4))[0]))

class Peer:
    def __init__(self, name, plat, ver="0.2.2"):
        self.name, self.plat, self.ver = name, plat, ver
        self.id = str(uuid.uuid5(uuid.NAMESPACE_DNS, name)); self.box = {}; self.log = []; self.cv = threading.Condition()
        self.s = socket.create_connection((HOST, PORT), 10); self.s.sendall(b"VLX1\x01"); self.lock = threading.Lock()
        self.send({"t": "hello", "id": self.id, "name": name, "plat": plat, "ver": ver, "once": False, "hw": "", "enc": 0})
        threading.Thread(target=self.loop, daemon=True).start()
        threading.Thread(target=self.ka, daemon=True).start()
    def send(self, j):
        with self.lock: frame(self.s, j)
    def ka(self):
        while True:
            time.sleep(3)
            try: self.send({"t": "ka"})
            except Exception: return
    def loop(self):
        try:
            while True:
                j = readf(self.s); t = j.get("t")
                if t not in ("ka", "ping", "progress", "route_state"): self.log.append(j)
                if t == "ping": self.send({"t": "pong", "n": j["n"], "ts": j["ts"]})
                if t == "xfer_alive": self.send({"t": "xfer_alive_a", "xfer": j["xfer"], "alive": True})
                with self.cv: self.box[t + ":" + str(j.get("xfer", ""))] = j; self.cv.notify_all()
        except Exception as e: self.log.append({"closed": str(e)})
    def wait(self, key, sec=15):
        end = time.time() + sec
        with self.cv:
            while key not in self.box:
                if not self.cv.wait(max(0.01, end - time.time())): break
            return self.box.pop(key, None)
    def msg(self, text): self.send({"t": "msg", "id": str(uuid.uuid4()), "text": text})
    def offer(self, xfer, title, files, resume=False):
        fs = [{"i": i, "path": p, "size": n, "mtime": 1766000000000 + i} for i, (p, n) in enumerate(files)]
        self.send({"t": "offer", "xfer": xfer, "files": fs, "streams": 1, "chunk": 1 << 20, "resume": resume, "title": title})
        for _ in range(20):
            for k in ("accept", "already", "reject"):
                r = self.wait(k + ":" + xfer, 0.5)
                if r: return r
        return None
    def data(self, xfer, files, acc, mbps, stop_at=1.0, pause=False):
        """Sends the missing pieces at about mbps MB/s; stops after a share of all bytes (with a pause marker)."""
        total = sum(n for _, n in files); have = acc.get("have") or {}; skip = set(acc.get("skip") or [])
        d = socket.create_connection((HOST, PORT), 10); d.sendall(b"VLX1\x02"); frame(d, {"xfer": xfer, "from": self.id})
        done = 0; t0 = time.time(); sent = 0
        for i, (p, n) in enumerate(files):
            off = 0; got = set(have.get(str(i), []))
            while off < n:
                ln = min(1 << 20, n - off)
                if i in skip or off // (1 << 20) in got: done += ln; off += ln; continue
                if done / total >= stop_at: break
                b = bytes([(off >> 20) & 255]) * ln
                d.sendall(struct.pack(">IqiI", i, off, ln, zlib.crc32(b)) + b); off += ln; done += ln; sent += ln
                w = sent / (mbps * 1e6) - (time.time() - t0)
                if w > 0: time.sleep(w)
        d.sendall(struct.pack(">IqiI", 0xFFFFFFFE if pause else 0xFFFFFFFF, 0, 0, 0)); d.shutdown(socket.SHUT_WR)
        try:
            d.settimeout(5)
            while d.recv(4096): pass
        except Exception: pass
        d.close()

def scenario(shot, tap=None):
    """shot(name) takes a picture; tap(text) opens a device's chat."""
    a = Peer("Samsung SM-X916B", "android"); b = Peer("SuperX", "windows"); time.sleep(4); shot("1_online")
    b.msg("Movie night?"); time.sleep(0.5); b.msg("I put the poster in the folder too")
    x = str(uuid.uuid4()); f = [("Screen_Recording_20261223.mp4", 3_000_000)]
    r = b.offer(x, f[0][0], f); b.data(x, f, r or {}, 20); time.sleep(3); shot("2_unseen")
    x = str(uuid.uuid4())
    f = [("The Odyssey (2026)/The Odyssey (2026) 2160p.mkv", 90_000_000), ("The Odyssey (2026)/The Odyssey (2026) 2160p.srt", 90_000)]
    r = a.offer(x, "The Odyssey (2026) (2 files)", f); print("offer:", r and r["t"])
    th = threading.Thread(target=a.data, args=(x, f, r or {}, 6, 0.65, True)); th.start(); time.sleep(8.5); shot("3_filling")
    th.join(); a.send({"t": "pause", "xfer": x, "on": True, "moving": "Wi-Fi Direct"}); time.sleep(2.5); shot("4_moving_list")
    a.msg("Something newer than the card"); time.sleep(1)
    if tap: tap("Samsung SM-X916B"); time.sleep(3); shot("5_moving_chat")
    a.send({"t": "pause", "xfer": x, "on": False}); time.sleep(0.5)
    r = a.offer(x, "The Odyssey (2026) (2 files)", f, resume=True); print("continue:", r and r["t"], "have", len((r or {}).get("have", {}).get("0", [])))
    a.data(x, f, r or {}, 25); d = a.wait("done:" + x, 20); print("done:", d and d.get("ok")); time.sleep(3); shot("6_done_chat")
    assert d and d.get("ok"), "the transfer didn't finish"
    return a, b
