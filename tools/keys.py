"""The meeting of v0.2.4 in Python: what a device with its own key does when it greets."""
import base64, hashlib, os
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.asymmetric.utils import Prehashed
b64 = lambda b: base64.b64encode(b).decode(); un = lambda s: base64.b64decode(s)
def raw(pub): n = pub.public_numbers(); return n.x.to_bytes(32, "big") + n.y.to_bytes(32, "big")
def pub(r): return ec.EllipticCurvePublicNumbers(int.from_bytes(r[:32], "big"), int.from_bytes(r[32:], "big"), ec.SECP256R1()).public_key()
def new(): return ec.generate_private_key(ec.SECP256R1())
class Meet:
    def __init__(self, key):
        self.key = key; self.eph = new(); self.all = raw(key.public_key()) + raw(self.eph.public_key()) + os.urandom(16)
        self.cm = hashlib.sha256(b"velox-commit" + self.all).digest(); self.theirs = None; self.code = None
    def hello(self): return {"pub": b64(self.all[:64]), "cm": b64(self.cm)}
    def auth(self, h):
        self.tpub, self.tcm = un(h["pub"]), un(h["cm"])
        return {"t": "auth", "e": b64(self.all[64:128]), "n": b64(self.all[128:]), "s": b64(self.key.sign(b"velox-auth" + self.all + self.tcm, ec.ECDSA(hashes.SHA256())))}
    def proven(self, a):
        t = self.tpub + un(a["e"]) + un(a["n"])
        if hashlib.sha256(b"velox-commit" + t).digest() != self.tcm: return False
        pub(self.tpub).verify(un(a["s"]), b"velox-auth" + t + self.cm, ec.ECDSA(hashes.SHA256()))
        x, y = sorted([self.all, t], key=lambda s: s[:64]); n = int.from_bytes(hashlib.sha256(b"velox-meet" + x + y).digest()[:4], "big") % 1000000
        self.code = f"{n:06d}"; self.code = self.code[:3] + " " + self.code[3:]; return True
