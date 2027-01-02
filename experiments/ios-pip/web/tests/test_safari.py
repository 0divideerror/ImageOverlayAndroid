"""Collect independent visual evidence on a real iPhone. Check pixels before declaring success."""
import os, time, traceback, io, base64, json
from pathlib import Path
from PIL import Image
from appium import webdriver
from appium.options.ios import XCUITestOptions

def test_safari_pip():
    out = Path(os.environ['DEVICEFARM_LOG_DIR'])

    opts = XCUITestOptions()
    opts.set_capability('appium:bundleId','com.apple.mobilesafari')
    opts.set_capability('appium:newCommandTimeout',150)
    opts.set_capability('appium:waitForIdleTimeout',2)

    d=webdriver.Remote('http://127.0.0.1:4723',options=opts)
    def snap(label):
        """Keep full PNGs in artifacts and small previews in the test log."""
        data=d.get_screenshot_as_png()
        (out/(label+'.png')).write_bytes(data)
        im=Image.open(io.BytesIO(data)).convert('RGB')
        im.thumbnail((190,420))
        buf=io.BytesIO()
        im.save(buf,'JPEG',quality=74)
        print('PREVIEW', label, base64.b64encode(buf.getvalue()).decode(),flush=True)
    def tap(label):
        """Use native controls, including buttons inside Safari."""
        for _ in range(4):
            nodes=d.find_elements('accessibility id',label)
            if not nodes:
                nodes=d.find_elements('-ios predicate string',f"label == '{label}' OR name == '{label}'")
            if nodes:
                nodes[-1].click()
                time.sleep(1)
                return
            time.sleep(1)
        raise AssertionError('Missing '+label)
    def report(label):
        """Retain the on-page event log for comparison with screenshots."""
        xml=d.page_source
        (out/(label+'.xml')).write_text(xml)
        print('STATE',label, [x[:130] for x in xml.split('label="')[1:] if any(k in x[:90] for k in ('recorded','playing','pictureinpicture','visibility','error','Error','webkitpresentation'))][:7],flush=True)
    try:
        url='https://raw.githack.com/0divideerror/ImageOverlayAndroid/1cee6ebf7b6d5927090f849d1f8319aa7fcaf148/experiments/ios-pip/web/index.html'
        try:
            d.execute_script('mobile: deepLink',{'url':url,'bundleId':'com.apple.mobilesafari'})
        except Exception:
            d.get(url)
        time.sleep(6)
        if 'Open the page' in d.page_source:
            tap('Open the page')
            time.sleep(6)
        print('BUTTONS',[n.get_attribute('label') for n in d.find_elements('class name','XCUIElementTypeButton')][:22],flush=True)
        snap('initial')
        report('initial')
        failures=[]
        for label,mode,delay in [('MP4','control',20),('Canvas MP4','record',60),('Live','live',15)]:
            try:
                if mode!='control': tap(label)
                if mode=='record':time.sleep(5)
                tap('Play source')
                snap(mode+'-before')
                tap('Start PiP')
                time.sleep(2)
                snap(mode+'-pip')
                report(mode+'-pip')
                d.execute_script('mobile: pressButton',{'name':'home'})
                time.sleep(2)
                snap(mode+'-home')
                d.activate_app('com.apple.Preferences')
                start=time.monotonic()
                for n in ([5,20,40,60] if mode=='record' else [5,delay]):
                    time.sleep(max(0,start+n-time.monotonic()))
                    snap(mode+'-settings-'+str(n))
                d.activate_app('com.apple.mobilesafari')
                time.sleep(2)
                report(mode+'-returned')
                tap('Stop')
                time.sleep(1)
            except Exception:
                print(traceback.format_exc()[:800],flush=True)
                failures.append(mode)
                snap(mode+'-error')
                d.activate_app('com.apple.mobilesafari')
        assert not failures, failures
    finally:
        d.quit()
