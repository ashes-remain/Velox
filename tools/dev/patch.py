"""Exact text patches: r() refuses when the old text isn't there exactly n times. Keeps BOM and line ends."""
import subprocess, os
ROOT=subprocess.check_output(['git','-C',os.path.dirname(os.path.abspath(__file__)),'rev-parse','--show-toplevel'],text=True).strip()
class F:
    def __init__(s,p): s.p=p; s.t=open(p,encoding='utf-8-sig',newline='').read(); s.bom=open(p,'rb').read(3)==b'\xef\xbb\xbf'; s.crlf='\r\n' in s.t; s.t=s.t.replace('\r\n','\n'); s.bad=0
    def r(s,a,b,n=1):
        c=s.t.count(a)
        if c!=n: print('!! %s: found %d not %d: %r'%(s.p.split('/')[-1],c,n,a[:110])); s.bad+=1; return
        s.t=s.t.replace(a,b)
    def between(s,a,z,b,incl=False):
        i=s.t.find(a)
        if i<0 or s.t.count(a)!=1: print('!! start',s.p.split('/')[-1],s.t.count(a),repr(a[:100])); s.bad+=1; return
        j=s.t.find(z,i+len(a))
        if j<0: print('!! end',repr(z[:100])); s.bad+=1; return
        s.t=s.t[:i]+b+s.t[j+(len(z) if incl else 0):]
    def save(s):
        t=s.t.replace('\n','\r\n') if s.crlf else s.t
        open(s.p,'wb').write((b'\xef\xbb\xbf' if s.bom else b'')+t.encode('utf-8'))
        print('saved',s.p.split('/')[-1],'bad' if s.bad else 'ok',s.bad)
A=ROOT+'/android/app/src/main/java/com/ashesremain/velox/'
W=ROOT+'/windows/Velox/'
