import sys,subprocess,time
from playwright.sync_api import sync_playwright
m=sys.argv[1]; ts=[float(x) for x in sys.argv[2:]]
W,H,D=(1920,1080,1) if m=='pc' else (412,892,1080/412)
with sync_playwright() as p:
    b=p.chromium.launch(args=['--use-angle=swiftshader','--enable-unsafe-swiftshader','--ignore-gpu-blocklist','--allow-file-access-from-files'])
    g=b.new_page(viewport={'width':W,'height':H},device_scale_factor=D); g.on('console',lambda x:print(x.text)); g.on('pageerror',lambda x:print('ERR',x))
    g.goto(f'file:///tmp/sm/page4.html?m={m}&v=4'); g.wait_for_timeout(1500); print(g.title())
    if ts:
        for t in ts:
            a=time.time(); print(g.evaluate(f'frame({t})')); g.screenshot(path=f'{m}-{t:g}.png'); print(round(time.time()-a,2),'s')
    else:
        dur=g.evaluate('DUR'); f=30; out={'pc':'velox-pc','phone':'velox-android'}[m]+'.mp4'
        q=subprocess.Popen(['ffmpeg','-y','-loglevel','error','-f','image2pipe','-c:v','mjpeg','-r',str(f),'-i','-','-vf','crop=trunc(iw/2)*2:trunc(ih/2)*2,scale=out_range=tv','-c:v','libx264','-pix_fmt','yuv420p','-crf','20','-movflags','+faststart',out],stdin=subprocess.PIPE)
        for i in range(int(dur*f)): g.evaluate(f'frame({i/f})'); q.stdin.write(g.screenshot(type='jpeg',quality=95))
        q.stdin.close(); q.wait()
    b.close()
