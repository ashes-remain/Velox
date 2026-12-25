"""A stand-in PC that receives files on the host's port 47701 (the emulator sees the host as 10.0.2.2)."""
import keys, json, socket, struct, threading, time, uuid, zlib, base64, os
def frame(s, j): b = json.dumps(j).encode(); s.sendall(struct.pack(">I", len(b)) + b)
def rd(s, n):
    b = bytearray()
    while len(b) < n:
        c = s.recv(min(1 << 20, n - len(b)))
        if not c: raise EOFError
        b += c
    return bytes(b)
def readf(s): return json.loads(rd(s, struct.unpack(">I", rd(s, 4))[0]))
class PC:
    def __init__(self, name="Zeta PC", mbps=12, cut_at=None):
        self.id = "ffffffff-ffff-4fff-bfff-ffffffffffff"; self.name = name; self.mbps = mbps; self.cut_at = cut_at; self.t0 = time.time()
        self.key = keys.new(); self.opened = False; self.x = {}; self.ctl = []; self.log = []; self.lock = threading.Lock(); self.conns = []; self.sent = 0; self.ts = time.time()
        self.l = socket.socket(); self.l.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); self.l.bind(("0.0.0.0", 47701)); self.l.listen(64)
        threading.Thread(target=self.accept, daemon=True).start(); threading.Thread(target=self.hello, daemon=True).start()
    def say(self, *a): m = f"  [{time.time() - self.t0:6.1f}] " + " ".join(map(str, a)); self.log.append(m); print(m, flush=True)
    def hello(self):
        u = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        while True:
            u.sendto(json.dumps({"app": "velox", "v": 1, "id": self.id, "name": self.name, "plat": "windows", "port": 47701, "paths": ["router"], "ver": "0.2.4"}).encode(), ("127.0.0.1", 47700)); time.sleep(2)
    def accept(self):
        while True: c, a = self.l.accept(); threading.Thread(target=self.serve, args=(c,), daemon=True).start()
    def tell(self, j):
        for c in list(self.ctl):
            try: frame(c, j)
            except Exception: self.ctl.remove(c)
    def serve(self, c):
        try:
            pre = rd(c, 5)
            if pre[:4] != b"VLX1": c.close(); return
            if pre[4] == 1: self.control(c)
            elif pre[4] == 2: self.data(c)
            else: c.close()
        except Exception as e:
            if not isinstance(e, EOFError): self.say("connection:", repr(e)[:120])
    def control(self, c):
        m = keys.Meet(self.key)
        frame(c, {"t": "hello", "id": self.id, "name": self.name, "plat": "windows", "ver": "0.2.4", "once": False, **m.hello()}); self.ctl.append(c)
        while True:
            j = readf(c); t = j.get("t")
            if t in ("offer", "route_want", "route_set", "xfer_stop", "cancel", "xfer_note", "pause", "offer_show", "always", "clear_prefs", "route_state"): self.say("got", t, {k: (v if len(str(v)) < 90 else "…") for k, v in j.items() if k not in ("t", "files", "xfer")})
            if t == "hello" and "pub" in j: frame(c, m.auth(j))
            if t == "auth": self.say("keys proven:", m.proven(j), "code", m.code); self.opened and frame(c, {"t": "gate", "s": "open", "about": {}})
            if t == "knock":
                self.say("knock:", j.get("what"))
                if not self.opened: frame(c, {"t": "gate", "s": "asked"}); time.sleep(7); self.opened = True
                frame(c, {"t": "gate", "s": "open", "about": {}})
            if t == "gate": self.say("gate from the phone:", j.get("s"))
            if t == "ping": frame(c, {"t": "pong", "n": j["n"], "ts": j["ts"]})
            elif t == "ka": frame(c, {"t": "ka"})
            elif t == "xfer_alive": frame(c, {"t": "xfer_alive_a", "xfer": j["xfer"], "alive": True})
            elif t == "route_want": time.sleep(2); frame(c, {"t": "route_none", "reason": "this PC's hotspot didn't start"})
            elif t == "offer":
                x = self.x.setdefault(j["xfer"], {"files": j["files"], "got": {}, "bytes": 0, "chunk": j["chunk"], "offers": 0, "ok": False}); x["offers"] += 1
                x["total"] = sum(f.get("size", 0) for f in j["files"]); have = {}
                for (i, o) in x["got"]: have.setdefault(str(i), []).append(o // j["chunk"])
                self.say("offer no", x["offers"], "total", x["total"], "already have", x["bytes"]); frame(c, {"t": "accept", "xfer": j["xfer"], "skip": [], "have": have})
    def data(self, c):
        h = readf(c); x = self.x[h["xfer"]]; self.conns.append(c)
        while True:
            i, off, ln, crc = struct.unpack(">IqiI", rd(c, 20))
            if i >= 0xFFFFFFFE: break
            b = rd(c, ln)
            if zlib.crc32(b) != crc: self.say("BAD CRC"); return
            with self.lock:
                if (i, off) not in x["got"]: x["got"][(i, off)] = 1; x["bytes"] += ln
                if x["bytes"] == ln or time.time() - self.ts > 3: self.sent = 0; self.ts = time.time()
                self.sent += ln; w = self.sent / (self.mbps * 1e6) - (time.time() - self.ts); full = x["bytes"] >= x["total"]
                if self.cut_at and x["bytes"] > self.cut_at: self.cut_at = None; self.say("CUT: every connection dropped at", x["bytes"]); cs = self.conns + self.ctl; self.conns = []; self.ctl = []; [k.close() for k in cs]; return
            self.tell({"t": "progress", "xfer": h["xfer"], "done": x["bytes"]})
            if full and not x["ok"]:
                x["ok"] = True; self.say("COMPLETE", x["bytes"], "offers", x["offers"]); self.tell({"t": "done", "xfer": h["xfer"], "ok": True, "files": len(x["files"]), "bytes": x["bytes"], "ms": 1000, "datesOk": len(x["files"]), "datesFailed": 0, "renamed": 0})
            if w > 0: time.sleep(min(w, 1))
        try: c.shutdown(socket.SHUT_WR)
        except Exception: pass
        time.sleep(0.3); c.close()
