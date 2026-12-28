"""Stand-in devices for looking at Velox on a test machine: they connect, send messages and slow transfers."""
import keys, json, os, socket, struct, sys, threading, time, uuid, zlib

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
    def __init__(self, name, plat, ver="0.2.4", key=None, lie=False):
        self.name, self.plat, self.ver = name, plat, ver; self.key = key or keys.new(); self.m = keys.Meet(self.key) if ver >= "0.2.4" else None; self.lie = lie
        self.id = str(uuid.uuid5(uuid.NAMESPACE_DNS, name)); self.box = {}; self.log = []; self.cv = threading.Condition()
        self.s = socket.create_connection((HOST, PORT), 10); self.s.sendall(b"VLX1\x01"); self.lock = threading.Lock()
        self.send({"t": "hello", "id": self.id, "name": name, "plat": plat, "ver": ver, "once": False, "hw": "", "enc": 0, **(self.m.hello() if self.m else {})})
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
                if t == "hello" and self.m and "pub" in j:
                    a = self.m.auth(j)
                    if self.lie: a["s"] = keys.b64(keys.new().sign(b"nonsense", keys.ec.ECDSA(keys.hashes.SHA256())))
                    self.send(a)
                if t == "auth" and self.m: print("  ", self.name, "keys proven:", self.m.proven(j), "code", self.m.code)
                if t == "gate": print("  ", self.name, "gate:", j.get("s"))
                if t == "knock": self.send({"t": "gate", "s": "open", "about": {}})
                if t == "forgot": self.send({"t": "forgot_a"}); self.known = False
                if t == "turn_ask" and not j.get("keep"): self.send({"t": "turn_a", "id": j["id"], "ok": True, "why": ""})
                if t == "clean_slate": self.send({"t": "clean_ack", "n": j.get("n", 0)}); self.send({"t": "clean_done", "n": j.get("n", 0), "left": []})
                if t == "turn_a":
                    with self.cv: self.box["turn_a:" + j["id"]] = j; self.cv.notify_all()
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
    def turn(self, id, kind="file", since=None, sec=120, keep=True):
        """Asks for the other device until it says yes; then a sign of life every 5 s."""
        since = since or int(time.time() * 1000); end = time.time() + sec; whys = []
        while time.time() < end:
            self.send({"t": "turn_ask", "id": id, "kind": kind, "since": since, "what": "fake " + kind}); r = self.wait("turn_a:" + id, 4)
            if r and r.get("ok"):
                self.held = id
                def k():
                    while self.held == id:
                        time.sleep(5)
                        if self.held == id: self.send({"t": "turn_ask", "id": id, "kind": kind, "since": since, "what": "fake", "keep": True})
                if keep: threading.Thread(target=k, daemon=True).start()
                return whys
            if r and r.get("why") not in whys: whys.append(r.get("why"))
            time.sleep(0.8)
        return None
    def end(self, id): self.held = None; self.send({"t": "turn_end", "id": id})
    def knock(self, what="a file"): self.send({"t": "knock", "what": what})
    def gate(self, want, sec=20):
        end = time.time() + sec
        while time.time() < end:
            j = self.wait("gate:", 1)
            if j and j.get("s") == want: return True
        return False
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

def scenario(shot, tap, press):
    """shot(name) takes a picture; tap(text) opens a device's chat; press(text) presses a button of a question."""
    print("== 1. a new device with a key asks")
    A = a = Peer("Samsung SM-X916B", "android"); time.sleep(4); shot("1_online")
    a.msg("this must be ignored"); time.sleep(1); a.knock(); print("  asked:", a.gate("asked")); time.sleep(2); shot("1b_question"); press("Accept"); ok = a.gate("open"); print("  accepted:", ok); assert ok, "never accepted"
    print("== 2. an old Velox without a key asks"); b = Peer("SuperX", "windows", "0.2.3"); time.sleep(3)
    b.msg("Movie night?"); time.sleep(3); shot("1c_question_old"); press("Accept"); time.sleep(2); b.msg("I put the poster in the folder too")
    x = str(uuid.uuid4()); f = [("Screen_Recording_20261223.mp4", 3_000_000)]
    r = b.offer(x, f[0][0], f); b.data(x, f, r or {}, 20); time.sleep(3); shot("2_unseen")
    print("== 3. a file cut in the middle, the old connection never closes, the same file is offered again")
    x = str(uuid.uuid4()); f = [("Stuck.mkv", 60_000_000)]; r = a.offer(x, "Stuck.mkv", f); print("  offer:", r and r["t"])
    d = socket.create_connection((HOST, PORT), 10); d.sendall(b"VLX1\x02"); frame(d, {"xfer": x, "from": a.id})
    for i in range(20): z = bytes([i & 255]) * (1 << 20); d.sendall(struct.pack(">IqiI", 0, i << 20, 1 << 20, zlib.crc32(z)) + z)
    time.sleep(2); t0 = time.time(); r = a.offer(x, "Stuck.mkv", f, resume=True); have = len((r or {}).get("have", {}).get("0", []))
    print(f"  offered again after the cut: {r and r['t']} after {time.time() - t0:.1f} s, already there {have} of 20"); assert r and r["t"] == "accept", "the offer was ignored"
    a.data(x, f, r, 40); j = a.wait("done:" + x, 20); print("  done:", j and j.get("ok"), j and j.get("bytes")); d.close(); assert j and j.get("ok"), "the stuck file never arrived"
    print("== 4. moving in the middle")
    x = str(uuid.uuid4())
    f = [("The Odyssey (2026)/The Odyssey (2026) 2160p.mkv", 90_000_000), ("The Odyssey (2026)/The Odyssey (2026) 2160p.srt", 90_000)]
    r = a.offer(x, "The Odyssey (2026) (2 files)", f); print("offer:", r and r["t"])
    th = threading.Thread(target=a.data, args=(x, f, r or {}, 6, 0.65, True)); th.start(); time.sleep(8.5); shot("3_filling")
    a.send({"t": "offer_show", "xfer": x, "oid": "o1", "text": "Wi-Fi Direct is about 5× faster. Test PC has no internet for about 30 seconds.", "opts": [["always", "Always"], ["one", "Only this file"], ["stay", "Stay on the router"]]})
    tap("Samsung SM-X916B"); time.sleep(2); shot("3b_offer"); press("Only this file", True); j = a.wait("offer_ans:" + x, 6); print("  offer answered:", j and j.get("key"))
    th.join(); a.send({"t": "pause", "xfer": x, "on": True, "moving": "Wi-Fi Direct"}); time.sleep(2.5); shot("4_moving_list")
    a.msg("Something newer than the card\n" + "\n".join(f"line {i} of a long log" for i in range(40))); time.sleep(1)
    tap("Samsung SM-X916B"); time.sleep(3); shot("5_moving_chat")
    a.send({"t": "pause", "xfer": x, "on": False}); time.sleep(0.5)
    r = a.offer(x, "The Odyssey (2026) (2 files)", f, resume=True); print("continue:", r and r["t"], "have", len((r or {}).get("have", {}).get("0", [])))
    a.data(x, f, r or {}, 25); d = a.wait("done:" + x, 20); print("done:", d and d.get("ok")); time.sleep(3); shot("6_done_chat")
    assert d and d.get("ok"), "the transfer didn't finish"
    print("== 5. somebody copies the name and ID"); n0 = len(a.log)
    l = Peer("Samsung SM-X916B", "android", lie=True); time.sleep(3); print("  a liar is closed:", any("closed" in e for e in l.log))
    a.s.shutdown(socket.SHUT_RDWR); time.sleep(2)
    c = Peer("Samsung SM-X916B", "android"); time.sleep(3); c.msg("I'm not him"); c.knock(); print("  another key is asked about:", c.gate("asked", 8)); time.sleep(1); shot("6b_fake"); press("Not now"); print("  refused:", c.gate("no", 8)); c.s.shutdown(socket.SHUT_RDWR)
    a2 = Peer("Samsung SM-X916B", "android", key=a.key); time.sleep(2); a2.knock(); print("  the real one is still open:", a2.gate("open", 8)); a2.msg("Back again"); time.sleep(1)
    a2.send({"t": "log_req", "id": "x1", "kind": "hour"}); time.sleep(4); lr = [e for e in a2.log if e.get("t") == "log_resp"]; print("  log answered:", len(lr), {k: (v if len(str(v)) < 60 else len(str(v))) for k, v in (lr[0] if lr else {}).items()})
    print("== 6. the join message, long message, a sent message"); a2.send({"t": "join_wait", "ssid": "Velox-TestPC_HS", "on": True, "hb": True, "wid": "w1"}); time.sleep(2); shot("6c_join")
    a2.send({"t": "join_wait", "ssid": "Velox-TestPC_HS", "on": False, "hb": True, "wid": "w1"}); time.sleep(1.5); shot("6d_join_gone")
    a2.send({"t": "keep_route", "route": "router"}); time.sleep(1.5); shot("6e_kept"); a2.send({"t": "keep_route", "route": ""}); time.sleep(1)
    return a2, b
