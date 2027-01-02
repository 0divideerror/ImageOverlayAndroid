import base64, io, os, time, statistics, re
from pathlib import Path
from PIL import Image
from appium import webdriver
from appium.options.ios import XCUITestOptions
URL='https://raw.githack.com/0divideerror/ImageOverlayAndroid/94f1e39f5328f27f83041d239a809986701d5ec9/devicefarm-web-preview/pip-seek-all-intra-refresh.html'

def test_physical_seek():
    out=Path(os.environ['DEVICEFARM_LOG_DIR'])
    opt=XCUITestOptions()
    opt.set_capability('appium:bundleId','com.apple.mobilesafari')
    opt.set_capability('appium:newCommandTimeout',180)
    opt.set_capability('appium:waitForIdleTimeout',2)
    d=webdriver.Remote('http://127.0.0.1:4723',options=opt)
    def find(label):
        return d.find_elements('accessibility id',label)
    def tap(label):
        for _ in range(5):
            for node in reversed(find(label)):
                try:
                    node.click();time.sleep(.5);return
                except Exception:pass
            d.execute_script('mobile: swipe',{'direction':'up'})
        raise AssertionError('Missing '+label)
    def await_text(variants,seconds=15):
        end=time.monotonic()+seconds
        while time.monotonic()<end:
            src=d.page_source
            for v in variants:
                if v in src:return v
            time.sleep(.5)
        raise AssertionError('Missing '+str(variants))
    def snap(label):
        png=d.get_screenshot_as_png()
        (out/(label+'.png')).write_bytes(png)
        (out/(label+'.xml')).write_text(d.page_source)
        im=Image.open(io.BytesIO(png)).convert('RGB');im.thumbnail((240,520))
        buf=io.BytesIO();im.save(buf,'JPEG',quality=75)
        print('PREVIEW',label,base64.b64encode(buf.getvalue()).decode(),flush=True)
        return im
    def color(im):
        w,h=im.size
        masks={1:[],2:[],3:[]}
        for y in range(h):
            for x in range(w):
                r,g,b=im.getpixel((x,y))
                k=0
                if r>80 and r>g*1.7 and b>g*1.4 and 35<b<r*1.3:k=1
                elif b>95 and b>g*1.4 and b>r*1.6 and r<110:k=2
                elif g>70 and b>65 and g>r*1.6 and b>r*1.6 and abs(g-b)<g*.6:k=3
                if k:masks[k].append((x,y,max(r,g,b)))
        counts={k:len(v) for k,v in masks.items()}
        k=max(counts,key=counts.get)
        if counts[k]<w*h*.015:
            print('COLOR_EVIDENCE none',counts,flush=True);return None,None,None
        pts=masks[k];p=len(pts)//30;xs=sorted(x for x,y,b in pts);ys=sorted(y for x,y,b in pts)
        size=d.get_window_size()
        box=(xs[p]*size['width']/w,ys[p]*size['height']/h,xs[-1-p]*size['width']/w,ys[-1-p]*size['height']/h)
        brightness=statistics.median(b for x,y,b in pts)
        print('COLOR_EVIDENCE',k,counts,'brightness',brightness,'box',box,flush=True)
        return k,box,brightness
    def coord(x,y):
        d.execute_script('mobile: tap',{'x':round(x),'y':round(y)})
    def skip(mode,step,expected,direction):
        k,box,brightness=color(snap(mode+'-'+step+'-before'))
        assert box and k is not None,'PiP absent before seeking'
        l,t,r,b=box
        if brightness>165:
            # Tap away from the native playback and close controls to reveal them.
            coord((l+r)/2,t+(b-t)*.23);time.sleep(.6)
            snap(mode+'-'+step+'-controls')
        # Native 10-second buttons; position computed from the observed PiP rectangle.
        coord(l+(r-l)*(.85 if direction>0 else .15),(t+b)/2)
        time.sleep(2)
        actual,_,_=color(snap(mode+'-'+step+'-after'))
        if actual!=expected:
            time.sleep(3)
            actual,_,_=color(snap(mode+'-'+step+'-after-delay'))
        print('SEEK_RESULT',mode,step,'expected',expected,'actual',actual,flush=True)
        if actual!=expected and step=='previous':
            # Diagnostic only: a native play/pause pulse is NOT a passing page navigation.
            coord((l+r)/2,(t+b)/2);time.sleep(.7)
            coord((l+r)/2,(t+b)/2);time.sleep(2)
            pulsed,_,_=color(snap(mode+'-manual-pulse'))
            print('MANUAL_PULSE_RESULT',mode,'expected',expected,'actual',pulsed,flush=True)
        assert actual==expected, f'{mode} {step}: wanted page {expected}, got {actual}'
    def scenario(mode):
        d.activate_app('com.apple.mobilesafari')
        for attempt in range(3):
            d.execute_script('mobile: deepLink',{'url':URL+'?mode='+mode+'&attempt='+str(attempt),'bundleId':'com.apple.mobilesafari'})
            time.sleep(4)
            if find('Open the page'):tap('Open the page');time.sleep(4)
            try:
                await_text(['Prepare fixture'],8)
                break
            except AssertionError:
                snap(mode+'-network-retry-'+str(attempt))
        tap('Prepare fixture')
        await_text(['Ready'],25)
        tap('Open all-intra PiP' if mode=='intra' else 'Open refresh PiP')
        state=await_text(['PiP paused','PiP active','PiP playing'])
        print('ENTRY_RESULT',mode,state,flush=True)
        time.sleep(2);snap(mode+'-entry')
        d.execute_script('mobile: pressButton',{'name':'home'});time.sleep(2)
        d.activate_app('com.apple.Preferences');time.sleep(5)
        first,_,_=color(snap(mode+'-initial'))
        assert first==1,'First page not visible over Settings'
        time.sleep(18)
        held,_,_=color(snap(mode+'-held-20s'))
        assert held==1,'Page advanced or PiP disappeared without interaction'
        skip(mode,'next-1',2,1)
        time.sleep(5)
        skip(mode,'next-2',3,1)
        time.sleep(5)
        skip(mode,'previous',2,-1)
        time.sleep(18)
        held,_,_=color(snap(mode+'-final-held'))
        assert held==2,'Second page did not remain visible'
        print('MODE_PASS',mode,flush=True)
    failures=[]
    try:
        for mode in ('intra','refresh'):
            try:
                scenario(mode)
            except Exception as e:
                failures.append(mode+': '+str(e))
                print('MODE_FAIL',mode,str(e),flush=True)
                snap(mode+'-error')
            finally:
                try:
                    d.activate_app('com.apple.mobilesafari');time.sleep(1)
                    tap('Stop PiP');time.sleep(1)
                    snap(mode+'-trace')
                    print('TRACE_XML',mode,d.page_source[-22000:],flush=True)
                except Exception as e:
                    print('TRACE_ERROR',mode,str(e),flush=True)
        print('COMPARISON_RESULT',failures,flush=True)
        # At least one real native interaction path must pass.
        assert len(failures)<2,'Neither seek approach worked: '+str(failures)
    finally:
        d.quit()
