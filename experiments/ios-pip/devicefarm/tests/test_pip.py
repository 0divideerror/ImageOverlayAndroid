"""Capture real-device AVKit evidence. Inspect screenshots before accepting cross-app visibility."""
import os, time, traceback
from pathlib import Path
from appium import webdriver
from appium.options.ios import XCUITestOptions
from appium.webdriver.common.appiumby import AppiumBy

def test_reference_in_settings():
    out = Path(os.environ['DEVICEFARM_LOG_DIR'])
    opts = XCUITestOptions()
    opts.set_capability('appium:newCommandTimeout', 120)
    opts.set_capability('appium:waitForIdleTimeout', 2)
    d = webdriver.Remote("http://127.0.0.1:4723", options=opts)
    failures = []
    def snap(name):
        """Save the device screen and foreground identity separately from app state."""
        d.save_screenshot(str(out / (name + '.png')))
        bundle = d.execute_script('mobile: activeAppInfo')['bundleId']
        with (out / 'states.txt').open('a') as log:
            print(time.time(), name, bundle, file=log)
        if bundle == app:
            (out / (name + '.xml')).write_text(d.page_source)
        return bundle
    def tap(label, seconds=15):
        """Wait for an enabled native control."""
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            controls = d.find_elements(AppiumBy.ACCESSIBILITY_ID, label)
            if controls and controls[0].is_enabled():
                controls[0].click()
                return True
            time.sleep(1)
        return False
    try:
        time.sleep(3)
        app = d.execute_script('mobile: activeAppInfo')['bundleId']
        snap('initial')
        for mode in ['sample','movie']:
            try:
                if mode == 'movie':
                    assert tap('Test MP4')
                    time.sleep(4)
                assert tap('Page 2')
                time.sleep(1)
                snap(mode+'-before')
                assert tap('Start Picture in Picture')
                time.sleep(3)
                snap(mode+'-started')
                started = 'pip-did-start' in d.page_source or bool(d.find_elements(AppiumBy.ACCESSIBILITY_ID,'Stop Picture in Picture'))
                d.execute_script('mobile: pressButton', {'name':'home'})
                time.sleep(2)
                snap(mode+'-home')
                d.activate_app('com.apple.Preferences')
                start = time.monotonic()
                for delay in ([5,60] if mode=='sample' else [5,20]):
                    time.sleep(max(0, start + delay - time.monotonic()))
                    snap(mode+'-settings-'+str(delay))
                    with (out/'states.txt').open('a') as log:
                        for bid in [app,'com.apple.Preferences']:
                            print(bid, d.query_app_state(bid), file=log)
                assert started, 'PiP start not confirmed'
            except Exception:
                failures.append(traceback.format_exc())
                snap(mode+'-failed')
            finally:
                d.activate_app(app)
                time.sleep(2)
                snap(mode+'-returned')
                if tap('Stop Picture in Picture', 2):
                    time.sleep(2)
        assert not failures, failures
    finally:
        (out/'failures.txt').write_text(str(failures))
        d.quit()
