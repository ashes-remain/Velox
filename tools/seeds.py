
def seeds(now):
    def w(h, ok, u, d, why="", st="ok"): return {"host": h, "ok": ok, "out": u*8, "in": d*8, "why": why, "state": st}
    def res(t, o): return {"k": "result", "title": "Speed test · Hotspot fastest", "lines": ["Router 20.9"], "log": ["a line", "another line"], "time": t, "other": "LOSTREALMX", "data": {"winner": "hotspot", "secs": 212, "wifi": "Outlet-plus_5G", "hint": "SuperX's own hotspot was on during this test", "routes": [
        {"route": "router", "ok": True, "out": 20.9*8, "in": 22.8*8, "note": "Slow cable: 100 Mbit/s"},
        {"route": "direct", "ok": True, "out": 56.7*8, "in": 75*8, "host": "Red Magic 11 Pro", "ways": [w("Red Magic 11 Pro", True, 56.7, 75)]},
        {"route": "hotspot", "ok": True, "out": o*8, "in": 106*8, "host": "LOSTREALMX", "ways": [w("LOSTREALMX", True, o, 106), w("Red Magic 11 Pro", False, 0, 0, "Android never joined the group", "not_set_up")]}]}}
    return [res(now - 90000000, 80.0), {"k": "text", "mine": False, "text": "winget upgrade --all\nsfc /scannow\ndriverquery", "time": now - 80000000},
            {"k": "text", "mine": True, "text": "Got it, thanks", "time": now - 70000000}, res(now - 60000, 97.1)]
