import numpy as np
from PIL import Image
from scipy.ndimage import gaussian_filter, zoom, map_coordinates
def fbm(h,w,seed,base,oct=6):
    r=np.random.default_rng(seed); o=np.zeros((h,w)); a=1
    for k in range(oct):
        s=base/2**k; n=r.random((int(h/s)+4,int(w/s)+4)); yy,xx=np.mgrid[:h,:w]; o+=a*map_coordinates(n,[yy/s+1,xx/s+1],order=3,mode='wrap'); a*=.55
    o-=o.min(); return o/o.max()
def make(w,h,name,blobs,seed):
    S=2; ww,hh=w//S,h//S; yy,xx=np.mgrid[:hh,:ww].astype(float); L=min(ww,hh)
    a=fbm(hh,ww,seed,L/2.2); b=fbm(hh,ww,seed+1,L/2.2); W=L*.22
    f=lambda s:map_coordinates(fbm(hh,ww,s,L/2.6,7),[yy+(a-.5)*W,xx+(b-.5)*W],order=1,mode='reflect')
    im=np.zeros((hh,ww,3))+np.array([2,3,10.])
    for i,(cx,cy,rx,ry,col,amt) in enumerate(blobs):
        n=f(seed+10+i); ridge=1-np.abs(2*f(seed+40+i)-1); g=np.exp(-(((xx/ww-cx)/rx)**2+((yy/hh-cy)/ry)**2))
        d=g*(np.clip((n-.38)*2.2,0,1)*.8+ridge**6*.55*np.clip((n-.25)*2,0,1)); im+=d[:,:,None]*np.array(col)*amt
    im=zoom(im,(h/hh,w/ww,1),order=1)[:h,:w]
    r=np.random.default_rng(seed+99); st=np.zeros((h,w,3))
    for cnt,br,sg in((w*h//110,170,.5),(w*h//420,330,.6),(w*h//3200,1300,.8),(w*h//30000,6500,1.6)):
        l=np.zeros((h,w,3)); y=r.integers(0,h,cnt); x=r.integers(0,w,cnt); k=r.random((cnt,1))**2*br
        l[y,x]=k*np.where(r.random((cnt,1))<.7,[.45,.65,1.],[1,.9,.85]); st+=gaussian_filter(l,(sg,sg,0))
    Image.fromarray(np.clip(im+st,0,255).astype('uint8')).save(name)
B=(20,60,190);P=(95,40,190);R=(200,14,20);O=(190,85,20)
make(1920,1080,'bg-pc.png',[(.9,.05,.22,.3,R,.95),(.62,.3,.09,.12,R,.5),(.95,.85,.25,.3,B,.75),(.3,.9,.25,.3,P,.6),(.05,.95,.16,.35,O,.5),(.35,.35,.3,.4,B,.45),(.65,.75,.2,.3,P,.55)],5)
make(1080,2340,'bg-phone.png',[(.8,.13,.33,.13,R,1.),(1.,.27,.25,.13,B,.8),(0,.62,.3,.2,B,.6),(.15,.95,.4,.12,P,.6),(.9,.8,.35,.14,P,.45)],11)
# the logo, light only, on black
im=Image.open('/mnt/user-data/uploads/aece0a74-image.webp').convert('RGB').crop((125,170,490,412)); a=np.array(im).astype(float)
red=np.clip((a[:,:,0]-a[:,:,2]*1.0-45)/70,0,1); red=np.maximum(red,gaussian_filter(red,5)*.6); red[:24,:]*=0 if False else 1
Image.fromarray(np.dstack([a,red*255]).astype('uint8'),'RGBA').save('logo.png')
