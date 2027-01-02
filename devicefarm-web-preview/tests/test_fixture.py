"""Physical Safari test: synthetic FileList input, unchanged production JS/CSS and PiP controls."""
import base64
import io
import os
import time
from pathlib import Path
from PIL import Image
from appium import webdriver
from appium.options.ios import XCUITestOptions

URL = 'https://raw.githack.com/0divideerror/ImageOverlayAndroid/150ae3d5e9d77bf0f82dc9e3d423c49b41c588a7/devicefarm-web-preview/verify.html'

def test_production_editor_and_pip():
    out = Path(os.environ['DEVICEFARM_LOG_DIR'])
    options = XCUITestOptions()
    options.set_capability('appium:bundleId', 'com.apple.mobilesafari')
    options.set_capability('appium:newCommandTimeout', 180)
    options.set_capability('appium:waitForIdleTimeout', 2)
    d = webdriver.Remote('http://127.0.0.1:4723', options=options)
    def snap(label):
        png = d.get_screenshot_as_png()
        (out / (label+'.png')).write_bytes(png)
        (out / (label+'.xml')).write_text(d.page_source)
        im=Image.open(io.BytesIO(png)).convert('RGB')
        im.thumbnail((240,520))
        buf=io.BytesIO()
        im.save(buf,'JPEG',quality=78)
        print('PREVIEW',label,base64.b64encode(buf.getvalue()).decode(),flush=True)
        return Image.open(io.BytesIO(png)).convert('RGB')
    def find(label):
        nodes = d.find_elements('accessibility id', label)
        if not nodes:
            nodes = d.find_elements('-ios predicate string', f"label == '{label}' OR name == '{label}' OR value == '{label}'")
        return nodes
    def tap(*labels, optional=False):
        for _ in range(4):
            for label in labels:
                nodes=find(label)
                if nodes:
                    nodes[-1].click()
                    time.sleep(0.9)
                    return True
            time.sleep(0.7)
        if optional: return False
        raise AssertionError('Missing control '+str(labels))
    def open_page(url):
        try: d.execute_script('mobile: deepLink', {'url':url,'bundleId':'com.apple.mobilesafari'})
        except Exception: d.get(url)
        time.sleep(5)
        if 'Open the page' in d.page_source:
            tap('Open the page')
            time.sleep(5)
    def await_text(value, timeout=20):
        end=time.monotonic()+timeout
        while time.monotonic()<end:
            if value in d.page_source: return
            time.sleep(1)
        raise AssertionError('Missing UI state '+value)
    def select_images():
        open_page(URL)
        if find('English'): tap('English')
        await_text('1 / 3')
        snap('01-fixture-import-and-split')
        print('CHECK imported-two-images-with-first-split',flush=True)
    def tap_visible(label):
        for _ in range(7):
            nodes=find(label)
            for node in reversed(nodes):
                try:
                    node.click()
                    time.sleep(1)
                    return
                except Exception:
                    pass
            d.execute_script('mobile: swipe',{'direction':'up'})
            time.sleep(.5)
        raise AssertionError('Missing visible '+label)
    def check_overlay(label):
        im=snap(label)
        # Saturated magenta or turquoise synthetic source is unlike Settings background.
        im.thumbnail((240,520))
        pixels=list(im.getdata())
        magenta=sum(1 for r,g,b in pixels if r>170 and g<105 and b>85 and r-b>15)
        teal=sum(1 for r,g,b in pixels if r<90 and g>150 and b>115 and g-b<95)
        print('COLOR_EVIDENCE',label,magenta,teal,len(pixels),flush=True)
        assert max(magenta,teal)>len(pixels)*.012, 'No visible synthetic overlay in Settings'
        return 'alpha' if magenta>teal else 'beta'
    try:
        select_images()
        tap_visible('Prepare')
        await_text('Ready. Tap Open PiP.',timeout=20)
        snap('09-ready')
        tap_visible('Open PiP')
        time.sleep(2)
        snap('10-pip')
        d.execute_script('mobile: pressButton',{'name':'home'})
        time.sleep(2)
        d.activate_app('com.apple.Preferences')
        start=time.monotonic()
        for n in [5,20,60]:
            time.sleep(max(0,start+n-time.monotonic()))
            first=check_overlay('11-settings-'+str(n))
        d.activate_app('com.apple.mobilesafari')
        time.sleep(2)
        tap_visible('Stop')
        snap('12-stopped')
        await_text('Stopped.')
        tap_visible('Next page')
        await_text('2 / 3')
        tap_visible('Next page')
        await_text('3 / 3')
        snap('12-second-image')
        tap_visible('Prepare')
        await_text('Ready. Tap Open PiP.',timeout=20)
        tap_visible('Open PiP')
        time.sleep(2)
        d.activate_app('com.apple.Preferences')
        time.sleep(5)
        second=check_overlay('13-next-page-settings')
        assert first != second, 'Second selected image did not replace the first'
        d.activate_app('com.apple.mobilesafari')
        time.sleep(2)
        tap_visible('Stop')
        await_text('Stopped.')
        snap('14-stopped-again')
    except Exception:
        snap('error')
        print('ERROR_XML',d.page_source[:15000],flush=True)
        raise
    finally:
        d.quit()
