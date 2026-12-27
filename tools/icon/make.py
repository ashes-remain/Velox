"""Makes the app icons from docs/art/fire-v/icon-A-picked.png (picked by Eyad, 26 Dec): python3 tools/icon/make.py"""
import subprocess, os
import numpy as np, cv2
from PIL import Image, ImageDraw
R=subprocess.check_output(['git','-C',os.path.dirname(os.path.abspath(__file__)),'rev-parse','--show-toplevel'],text=True).strip()+'/'
src=Image.open(R+'docs/art/fire-v/icon-A-picked.png').convert('RGB')
g=np.array(src.convert('L')); pts=cv2.findNonZero((g>60).astype('uint8')); (cx,cy),r=cv2.minEnclosingCircle(pts)
print('emblem: centre %.0f %.0f, radius %.0f'%(cx,cy,r))
def place(size,rad):
    """The emblem's circle in the middle of a black square, [rad] pixels in radius."""
    k=rad/r; big=src.resize((round(src.width*k),round(src.height*k)),Image.LANCZOS)
    im=Image.new('RGB',(size,size),(0,0,0)); im.paste(big,(round(size/2-cx*k),round(size/2-cy*k))); return im
def rounded(im,part=0.22):
    s=im.width; m=Image.new('L',(s*4,s*4),0); ImageDraw.Draw(m).rounded_rectangle((0,0,s*4-1,s*4-1),radius=s*4*part,fill=255)
    o=im.convert('RGBA'); o.putalpha(m.resize((s,s),Image.LANCZOS)); return o
res=R+'android/app/src/main/res/'
for d,k in (('mdpi',1),('hdpi',1.5),('xhdpi',2),('xxhdpi',3),('xxxhdpi',4)):
    # Adaptive: 108 dp, of which every launcher shows at least a circle of 66 dp. The arrow tips stay inside it.
    place(round(108*k),33*k).save(res+f'mipmap-{d}/ic_launcher_foreground.png')
    # Up to Android 7: a rounded square, filled more.
    rounded(place(round(48*k),25*k)).save(res+f'mipmap-{d}/ic_launcher.png')
os.makedirs(res+'mipmap-anydpi-v26',exist_ok=True)
open(res+'mipmap-anydpi-v26/ic_launcher.xml','w').write('''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@android:color/black" />
    <foreground android:drawable="@mipmap/ic_launcher_foreground" />
</adaptive-icon>
''')
ims=[rounded(place(s,s*(0.50 if s>=48 else 0.54)),0.2) for s in (256,128,64,48,40,32,24,20,16)]
ims[0].save(R+'windows/Velox/velox.ico',format='ICO',sizes=[i.size for i in ims],append_images=ims[1:])
# How it looks: launcher shapes and the Windows sizes
sh=Image.new('RGB',(1180,330),(58,64,80)); D=ImageDraw.Draw(sh)
f=place(432,132).crop((72,72,360,360))
for i,p in enumerate((0.5,0.3,0.14)): o=rounded(f.resize((210,210),Image.LANCZOS),p); sh.paste(o,(30+i*235,60),o)
x=750
for im in (ims[1],ims[3],ims[5],ims[8]): sh.paste(im,(x,100),im); x+=im.width+25
sh.save('/tmp/icons.png')
