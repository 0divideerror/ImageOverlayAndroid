#!/usr/bin/env python3
"""Capture real ImageOverlay debug-app pixels on a clean Android emulator."""
import argparse
import base64
import contextlib
import io
import os
import pathlib
import re
import shlex
import subprocess
import time
import traceback
import xml.etree.ElementTree as ET

import ui_session

PKG = "io.github.zerodivideerror.imageoverlay.preview"
SERIAL = os.environ.get("ANDROID_SERIAL", "emulator-5554")
ADB = ["adb", "-s", SERIAL]
OUT = pathlib.Path("docs/demo")
E2E_ONLY = False
path = ""
prefs = ""

PROFILE = {"adb_count": 0, "adb_seconds": 0.0, "hierarchy_count": 0, "hierarchy_seconds": 0.0}
case_started = time.monotonic()


def report_timing(name):
    """Report time and ADB workload for each sequential legacy scenario."""
    global case_started
    now = time.monotonic()
    print(f"TIMING legacy/{name}: {now-case_started:.1f}s; "
          f"adb={PROFILE['adb_count']} calls/{PROFILE['adb_seconds']:.1f}s; "
          f"hierarchy={PROFILE['hierarchy_count']} calls/{PROFILE['hierarchy_seconds']:.1f}s (AndroidX queries timed separately when active)",
          flush=True)
    case_started = now
    for key in PROFILE:
        PROFILE[key] = 0


def adb(*args, data=None):
    """Run a bounded ADB command against only the selected disposable emulator."""
    started = time.monotonic()
    try:
        return subprocess.run([*ADB, *args], input=data, check=True, timeout=60,
                              stdout=subprocess.PIPE).stdout
    finally:
        PROFILE["adb_count"] += 1
        PROFILE["adb_seconds"] += time.monotonic() - started

def shell(command, data=None):
    """Execute a command on the selected emulator with optional stdin data."""
    return adb("shell", command, data=data)

def tap(x, y):
    """Tap the rounded screen coordinates."""
    shell(f"input tap {round(x)} {round(y)}")

def swipe(x, y, x2, y2):
    """Swipe between screen coordinates at a fixed duration."""
    shell(f"input swipe {round(x)} {round(y)} {round(x2)} {round(y2)} 850")

def try_ui_hierarchy(path="/sdcard/window.xml"):
    """Return a fresh UI hierarchy, or None while Android has no usable accessibility root."""
    # uiautomator can report a null root yet exit successfully. Remove any
    # previous dump so a stale snapshot cannot accidentally satisfy an assertion.
    started = time.monotonic()
    try:
        if ui_session.active():
            return ET.fromstring(ui_session.request("snapshot")["xml"])
        # One shell round trip, still requiring a newly created XML document.
        quoted = shlex.quote(path)
        root = ET.fromstring(shell(f"rm -f {quoted} && uiautomator dump {quoted} >/dev/null && cat {quoted}"))
    except (subprocess.CalledProcessError, subprocess.TimeoutExpired, ET.ParseError):
        return None
    finally:
        PROFILE["hierarchy_count"] += 1
        PROFILE["hierarchy_seconds"] += time.monotonic() - started
    if root.tag != "hierarchy" or next(root.iter("node"), None) is None:
        return None
    return root


def device_bounds(attr, value, **filters):
    """Time AndroidX element lookup separately from host shell commands."""
    started = time.monotonic()
    try:
        for _ in range(2):
            rect = ui_session.find(attr, value, timeout=5000, **filters)
            if rect:
                return rect
        raise RuntimeError(f"UI element not found: {attr}={value!r}, {filters}")
    finally:
        PROFILE["hierarchy_count"] += 1
        PROFILE["hierarchy_seconds"] += time.monotonic() - started


def bounds(attr, value, prefix=False, clickable=False, enabled=None, focused=False):
    """Poll the accessibility hierarchy for the matching attribute and return its screen bounds."""
    if ui_session.active():
        return device_bounds(attr, value, prefix=prefix, clickable=clickable,
                             enabled=enabled, focused=focused)
    for _ in range(6):
        root = try_ui_hierarchy()
        if root is None:
            time.sleep(1)
            continue
        for node in root.iter("node"):
            if (node.get(attr,"").startswith(value) if prefix else node.get(attr)==value) and (not clickable or node.get("clickable")=="true") and (enabled is None or node.get("enabled")==str(enabled).lower()) and (not focused or node.get("focused")=="true"):
                return tuple(map(int, re.findall(r"\d+", node.get("bounds"))))
        time.sleep(1)
    raise RuntimeError(f"UI element not found: {value}; visible UI: " + str([(n.get("text"), n.get("content-desc"), n.get("enabled")) for n in (root.iter("node") if root is not None else ()) if n.get("text") or n.get("content-desc")]))

def toggle_bounds(name, text, enabled=True):
    """Wait for the named overlay toggle to have the expected text and enabled state."""
    if ui_session.active():
        return device_bounds("text", text, toggle=name, enabled=enabled)
    for _ in range(10):
        root = try_ui_hierarchy()
        if root is None:
            time.sleep(1)
            continue
        for node in root.iter("node"):
            if (node.get("resource-id", "").endswith(":id/overlay_toggle_" + name)
                and node.get("text") == text and node.get("enabled") == str(enabled).lower()):
                return tuple(map(int, re.findall(r"\d+", node.get("bounds"))))
        time.sleep(.5)
    raise AssertionError(f"{name} toggle did not show {text} (enabled={enabled})")

def tap_bounds(rect):
    """Tap the center of a UI rectangle."""
    l,t,r,b=rect
    tap((l+r)/2,(t+b)/2)

def scroll_bottom():
    """Scroll the editor toward its bottom controls."""
    for _ in range(4):
        swipe(24,1250,24,350)

def scroll_top():
    """Scroll the editor back toward its header."""
    for _ in range(4):
        swipe(24,350,24,1250)

def press(text):
    """Locate and tap a control by its visible text."""
    l, t, r, b = bounds("text", text)
    tap((l+r)/2, (t+b)/2)

def enter_text(value, previous=None):
    """Wait for the focused editor, replace known text if needed, and verify actual input."""
    bounds("class", "android.widget.EditText", focused=True)
    if previous is not None:
        bounds("text", previous, focused=True)
        shell("input keyevent KEYCODE_MOVE_END")
        if previous:
            shell("input keyevent " + " ".join(["KEYCODE_DEL"] * len(previous)))
        # The clearing operation must finish before sending replacement characters.
        bounds("class", "android.widget.EditText", focused=True)
    shell("input text " + shlex.quote(value.replace(" ", "%s")))
    bounds("text", value, focused=True)


def pref_values():
    """Read persisted debug-app overlay settings from the emulator."""
    # SharedPreferences briefly replaces the XML during apply(). Never accept a
    # partial document as empty state, and surface persistent read/parse failures.
    for attempt in range(6):
        try:
            root = ET.fromstring(shell(f"run-as {PKG} cat shared_prefs/overlay.xml"))
            break
        except (ET.ParseError, subprocess.CalledProcessError):
            if attempt == 5:
                raise
            time.sleep(.1)
    return {e.get("name"): e.get("value", e.text) for e in root}

def wait_prefs(description, predicate, timeout=15):
    """Wait for on-disk asynchronous preferences before asserting state."""
    deadline=time.monotonic()+timeout
    last=pref_values()
    while not predicate(last) and time.monotonic()<deadline:
        time.sleep(.2)
        last=pref_values()
    assert predicate(last), f"{description}: {last}"
    return last

def saved_cuts(prefs, name):
    """Read the actual named snapshot's page boundaries from the persisted v2 record."""
    encoded=base64.urlsafe_b64encode(name.encode()).decode().rstrip("=")
    for line in (prefs.get("savedSets") or "").splitlines():
        fields=line.split("|")
        if len(fields)==11 and fields[0]=="v2" and fields[1]==encoded:
            return fields[7]
    return None

def render_gif(source, name, start=None, end=None):
    """Encode a web-friendly GIF from actual captured frames, optionally selecting an operation."""
    cmd=["ffmpeg","-v","error","-y"]
    if start is not None: cmd += ["-ss",str(max(0,start))]
    cmd += ["-i",str(source)]
    if end is not None: cmd += ["-t",str(max(1,end-(start or 0)))]
    cmd += ["-filter_complex","[0:v]fps=8,scale=360:-1:flags=lanczos,split[a][b];[a]palettegen[p];[b][p]paletteuse",
            "-loop","0",str(OUT/name)]
    subprocess.run(cmd,check=True)
    with Image.open(OUT/name) as image:
        assert getattr(image,"n_frames",0)>1, f"{name}: no animation"

@contextlib.contextmanager
def recording(filename, limit=90):
    """Record and retain a real emulator video, stopping the encoder even on an error."""
    remote="/sdcard/"+filename
    shell(f"rm -f {remote}")
    proc=subprocess.Popen([*ADB,"shell","screenrecord","--bit-rate","1800000","--time-limit",str(limit),remote])
    started=time.monotonic()
    try:
        time.sleep(1.5)
        yield lambda: time.monotonic()-started
    finally:
        shell("pkill -INT screenrecord || true")
        proc.wait(timeout=20)
        adb("pull",remote,str(OUT/filename))
        shell(f"rm -f {remote}")
        assert (OUT/filename).stat().st_size>10000, f"{filename}: empty recording"

def screenshot(name):
    """Capture and validate an emulator screenshot unless running tests only."""
    if E2E_ONLY: return
    data = adb("exec-out", "screencap", "-p")
    image = Image.open(io.BytesIO(data))
    image.load()
    assert image.width >= 600 and image.height >= 1200, image.size
    (OUT / name).write_bytes(data)

def demo_image(tall=True):
    """Generate a synthetic reference card as PNG bytes, optionally with additional rows."""
    image = Image.new("RGB", (900, 2000 if tall else 720), "#f8faf7")
    d = ImageDraw.Draw(image)
    regular = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
    bold = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
    def font(size, heavy=False):
        """Load the regular or bold font used by the synthetic card."""
        return ImageFont.truetype(bold if heavy else regular, size)
    d.rectangle((0, 0, 900, 120), fill="#335e55")
    d.text((45, 32), "REFERENCE CARD", font=font(42, True), fill="white")
    d.text((45, 150), "Quick checklist", font=font(43, True), fill="#162b25")
    rows = [("01", "Open the project"), ("02", "Check the settings"),
            ("03", "Run the task"), ("04", "Review the result")]
    if tall:
        rows += [(f"{i+5:02d}", label) for i,label in enumerate([
            "Check progress", "Open reference", "Compare values", "Read notes",
            "Confirm the order", "Repeat the task", "Save the result", "Check the next item",
            "Review changes", "Confirm totals", "Finish the session", "Archive the notes"])]
    for i, (n, label) in enumerate(rows):
        y = 240 + i * 100
        d.rounded_rectangle((38, y, 862, y+80), radius=14, fill="#e4ebe4")
        d.text((62, y+20), n, font=font(32, True), fill="#335e55")
        d.text((150, y+18), label, font=font(34), fill="#162b25")
    d.text((45, 1930 if tall else 660), "EXAMPLE  /  ImageOverlay", font=font(22), fill="#52645d")
    buf = io.BytesIO()
    image.save(buf, format="PNG")
    return buf.getvalue()

def prepare_device():
    """Validate, reset only the debug package, and establish common disposable emulator settings."""
    global path, prefs
    # Guard against accidentally overwriting app settings on a user's physical device.
    if not re.fullmatch(r"emulator-\d+", SERIAL) or shell("getprop ro.kernel.qemu").decode().strip()!="1":
        raise RuntimeError("E2E tests require a disposable Android emulator")
    # Test data is private to this disposable debug app. No real account or user photo.
    shell(f"run-as {PKG} pwd")
    if shell(f"pm clear {PKG}").decode().strip() != "Success":
        raise RuntimeError("Could not reset the disposable preview app")
    shell("wm size 720x1560")
    shell("wm density 240")
    shell(f"settings put system show_touches {0 if E2E_ONLY else 1}")
    shell("settings put global window_animation_scale 0")
    shell("settings put global transition_animation_scale 0")
    shell("settings put global animator_duration_scale 0")
    shell("input keyevent KEYCODE_WAKEUP")
    shell("wm dismiss-keyguard")
    shell(f"appops set {PKG} SYSTEM_ALERT_WINDOW allow")
    shell(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
    shell(f"run-as {PKG} mkdir -p files shared_prefs")
    # Keep the synthetic demo and legacy regression scenarios independent of live update metadata.
    shell(f"""run-as {PKG} sh -c 'cat > shared_prefs/updates.xml'""", b'<map><boolean name="auto" value="false"/><boolean name="preview" value="false"/></map>')
    shell(f"""run-as {PKG} sh -c 'cat > shared_prefs/app_settings.xml'""", b'<map><string name="language">ja</string></map>')
    path = shell(f"run-as {PKG} pwd").decode().strip()
    prefs = (f'<?xml version="1.0" encoding="utf-8" standalone="yes" ?>'
             f'<map><string name="uri">file://{path}/files/demo.png</string><float name="opacity" value="1.0" /></map>')


def capture_gesture_demo():
    """Exercise the original crop, page, zoom, drag and navigation assertions, filming only on request."""
    seed_selection(demo_image())
    l, t, r, b = bounds("content-desc", "画像のトリミングプレビュー")
    # CropPreview fits the bitmap inside a padded rectangle; use the top-middle handle.
    pad = 27
    scale = min((r-l-2*pad)/900, (b-t-2*pad)/2000)
    image_top = (t+b-2000*scale)/2
    center_x = (l+r)/2
    show = bounds("text", "オーバーレイ表示")
    plus = bounds("content-desc","ページ数を増やす")
    zoom_plus = bounds("content-desc","プレビュー拡大")
    zoom_reset = bounds("text","全体表示")
    time.sleep(1)
    record = None if E2E_ONLY else subprocess.Popen([*ADB, "shell", "screenrecord", "--bit-rate", "1800000",
                               "--time-limit", "90", "/sdcard/imageoverlay-demo.mp4"])
    started=time.monotonic()
    marks={}
    try:
        if not E2E_ONLY:
            time.sleep(1.5)
        bounds("content-desc","トリミングを解除",enabled=False)
        marks["crop_start"]=time.monotonic()-started
        # Read the live rectangle immediately before the gesture (configuration
        # updates on slow CI emulators can lag behind the first hierarchy dump).
        l,t,r,b=bounds("content-desc","画像のトリミングプレビュー")
        scale=min((r-l-2*pad)/900,(b-t-2*pad)/2000)
        image_top=(t+b-2000*scale)/2
        center_x=(l+r)/2
        swipe(center_x,image_top,center_x,image_top+260*scale)
        cropped=wait_prefs("Crop did not change",lambda p: float(p.get("top",0))>.10)
        bounds("content-desc","トリミングを解除",enabled=True)
        # Use persisted crop, not an assumed exact number of gesture pixels.
        marks["pages_start"]=time.monotonic()-started
        for _ in range(2):
            tap((plus[0]+plus[2])/2,(plus[1]+plus[3])/2)
            time.sleep(.4)
        assert len(pref_values()["pageCuts"].split(","))==2, "Page split did not persist"
        # Adjust the first divider slightly: custom page boundaries must persist.
        cropped_top=image_top+2000*scale*float(cropped["top"])
        actual_height=2000*scale*(1-float(cropped["top"]))
        cut_y=cropped_top+actual_height/3
        swipe(center_x,cut_y,center_x,cut_y-18)
        time.sleep(.5)
        assert float(pref_values()["pageCuts"].split(",")[0]) < .32
        screenshot("crop.png")
        marks["zoom_start"]=time.monotonic()-started
        for _ in range(3):
            tap((zoom_plus[0]+zoom_plus[2])/2,(zoom_plus[1]+zoom_plus[3])/2)
            time.sleep(.3)
        time.sleep(1)
        screenshot("zoom.png")
        tap((zoom_reset[0]+zoom_reset[2])/2,(zoom_reset[1]+zoom_reset[3])/2)
        time.sleep(.4)
        assert len(pref_values()["pageCuts"].split(","))==2, "Zoom changed page layout"
        marks["overlay_start"]=time.monotonic()-started
        tap((show[0]+show[2])/2, (show[1]+show[3])/2)
        time.sleep(2)
        shell("input keyevent KEYCODE_HOME")
        time.sleep(1.5)
        # The initial overlay is centered. Move it to the upper-left.
        swipe(360, 780, 220, 390)
        time.sleep(1)
        p = pref_values()
        assert "width" in p and int(p["y"]) < 500, "Overlay drag did not save"
        screenshot("overlay.png")
        # A tap reveals the close control; wait to show that it hides automatically.
        tap(int(p["x"]) + int(p["width"])/2, int(p["y"]) + 36 + int(p["height"])/2)
        time.sleep(.6)
        screenshot("controls.png")
        # Page navigation uses the bottom row while the controls are visible.
        tap(int(p["x"])+int(p["width"])*.86,int(p["y"])+36+int(p["height"])-33)
        time.sleep(1.1)
        assert int(pref_values().get("pageIndex",0))==1, "Next page did not persist"
        screenshot("page2.png")
        if not E2E_ONLY:
            time.sleep(3)
        marks["end"]=time.monotonic()-started
    finally:
        if record is not None:
            shell("pkill -INT screenrecord || true")
            record.wait(timeout=20)
    if not E2E_ONLY:
        adb("pull", "/sdcard/imageoverlay-demo.mp4", str(OUT/"demo.mp4"))
        assert (OUT/"demo.mp4").stat().st_size > 10000
        render_gif(OUT/"demo.mp4","demo.gif")
        render_gif(OUT/"demo.mp4","crop.gif",0,marks["pages_start"]+.5)
        render_gif(OUT/"demo.mp4","pages.gif",marks["pages_start"]-.5,marks["zoom_start"]+.5)
        render_gif(OUT/"demo.mp4","zoom.gif",marks["zoom_start"]-.5,marks["overlay_start"]+.5)
        render_gif(OUT/"demo.mp4","overlay.gif",marks["overlay_start"]-.5,marks["end"])
    if E2E_ONLY:
        report_timing("crop-page-overlay-gesture")


# Regression smoke tests on the real Android app, after recording the public demo.
def reset_editor():
    """Start each case from an inactive Japanese preview package and no prior picker dialog."""
    for package in ("com.google.android.documentsui", "com.android.documentsui", PKG):
        shell(f"am force-stop {package}")
    shell("input keyevent KEYCODE_HOME")
    shell("settings put system accelerometer_rotation 0")
    shell("settings put system user_rotation 0")
    shell(f"""run-as {PKG} sh -c 'cat > shared_prefs/app_settings.xml'""", b'<map><string name="language">ja</string></map>')


def seed_selection(data=None, expect_valid=True):
    """Restart with a fresh private fixture and persisted selection, optionally invalid."""
    reset_editor()
    shell(f"""run-as {PKG} sh -c 'cat > files/demo.png'""", (demo_image(False) if data is None else data))
    shell(f"""run-as {PKG} sh -c 'cat > shared_prefs/overlay.xml'""", prefs.encode())
    shell(f"am start -W -n {PKG}/io.github.zerodivideerror.imageoverlay.MainActivity")
    if expect_valid:
        bounds("text", "画像を選択しました")

def assert_no_selection():
    """Check that the cleared selection is reflected in the main screen."""
    for _ in range(10):
        if "uri" not in pref_values():
            return
        time.sleep(.3)
    raise AssertionError("Stale URI is still persisted")

def capture_my_sets():
    """Record the actual named-set save, card preview and restore operations independently."""
    seed_selection(demo_image())
    tap_bounds(bounds("content-desc","ページ数を増やす"))
    wait_prefs("two-page demo", lambda p: p.get("pageCuts")=="0.5")
    l,t,r,b=bounds("content-desc","ページの重なり")
    tap(l+(r-l)*.65,(t+b)/2)
    expected=wait_prefs("demo overlap",lambda p: int(p.get("pageOverlap",0))>0)
    screenshot("pagination.png")
    with recording("my-sets.mp4") as elapsed:
        press("マイセット")
        press("現在の設定を保存")
        enter_text("Reference Card")
        tap_bounds(bounds("text","保存",clickable=True))
        wait_prefs("demo set saved",lambda p: saved_cuts(p,"Reference Card")==expected["pageCuts"])
        bounds("content-desc","Reference Card のプレビュー",prefix=True)
        time.sleep(.5)
        screenshot("my-sets.png")
        tap_bounds(bounds("content-desc","戻る"))
        tap_bounds(bounds("content-desc","画像を除外"))
        assert_no_selection()
        press("マイセット")
        tap_bounds(bounds("content-desc","Reference Card のプレビュー",prefix=True))
        bounds("text","保存時の画像・トリミング・ページ分割を復元します。")
        time.sleep(1)
        screenshot("my-set-detail.png")
        tap_bounds(bounds("text","読み込み",clickable=True))
        bounds("text","画像を選択しました")
        wait_prefs("demo set restored",lambda p: p.get("pageCuts")==expected["pageCuts"] and p.get("pageOverlap")==expected["pageOverlap"])
        time.sleep(1)
    render_gif(OUT/"my-sets.mp4","my-sets.gif")
    tap_bounds(bounds("content-desc","画像を除外"))
    assert_no_selection()
    bounds("content-desc","タップして画像を選択")
    screenshot("empty-preview.png")
    tap_bounds(bounds("content-desc","タップして画像を選択"))
    for _ in range(20):
        activities=shell("dumpsys activity activities").decode()
        if any(ui_session.is_picker(line) for line in activities.splitlines()
               if "ResumedActivity" in line or "mResumedActivity" in line):
            break
        time.sleep(.5)
    else:
        raise AssertionError("Demo image picker did not open")
    shell("input keyevent KEYCODE_BACK")

def trailer_note():
    """Create a fictional, compact reference image for a real recipe browsing use case."""
    image=Image.new("RGB",(900,500),"#f9f8ee")
    d=ImageDraw.Draw(image)
    regular="/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
    bold="/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
    d.rectangle((0,0,900,114),fill="#335e55")
    d.text((42,30),"DINNER FOR TWO",font=ImageFont.truetype(bold,46),fill="white")
    for i,label in enumerate(("2 eggs","300 g cooked rice","2 green onions","Soy sauce · sesame oil")):
        y=138+i*77
        d.rounded_rectangle((40,y+13,64,y+37),radius=5,outline="#335e55",width=3)
        d.text((91,y),label,font=ImageFont.truetype(regular,44),fill="#23392d")
    buf=io.BytesIO()
    image.save(buf,format="PNG")
    return buf.getvalue()


def wait_browser_log(marker, timeout=12):
    """Require the separate offline WebView to load or actually scroll its page."""
    deadline=time.monotonic()+timeout
    while time.monotonic()<deadline:
        if marker in shell("logcat -d -s DemoBrowser:I '*:S'").decode():
            return
        time.sleep(.2)
    raise AssertionError("Offline browser did not report "+marker)


def capture_trailer():
    """Film a quick, real cross-app use case separately from the tutorial and E2E assertions."""
    browser="io.github.zerodivideerror.demo.browser/.BrowserActivity"
    # Warm the independent WebView and prepare the reference before the camera rolls.
    shell("logcat -c")
    shell(f"am force-stop {browser.split('/')[0]}")
    shell(f"am start -W -n {browser}")
    wait_browser_log("page-ready")
    seed_selection(trailer_note())
    show=bounds("text","オーバーレイ表示")
    with recording("trailer-raw.mp4",limit=35) as elapsed:
        time.sleep(.3)
        begin=elapsed()
        tap_bounds(show)
        time.sleep(.7)
        shell(f"am start -W -n {browser}")
        time.sleep(.6)
        # Move the reference aside with a short real drag, then scroll the page behind it.
        shell("input swipe 360 780 545 400 400")
        time.sleep(.5)
        p=wait_prefs("trailer overlay moved",lambda p: "x" in p and int(p["y"])<500)
        shell("input swipe 80 1260 80 580 420")
        time.sleep(.7)
        shell("input swipe 80 1220 80 680 350")
        time.sleep(.8)
        # Hold the useful final state, rather than adding a slow outro.
        time.sleep(.7)
        end=elapsed()
        wait_browser_log("page-scrolled")
        assert b"ServiceRecord" in shell(f"dumpsys activity services {PKG}/io.github.zerodivideerror.imageoverlay.OverlayService")
    raw=OUT/"trailer-raw.mp4"
    # Remove encoder warm-up and validation time; no fabricated frames or UI.
    subprocess.run(["ffmpeg","-v","error","-y","-ss",str(max(0,begin-.65)),"-i",str(raw),
                    "-t",str(end-begin+.65),"-an","-c:v","libx264","-crf","23","-pix_fmt","yuv420p",
                    "-movflags","+faststart",str(OUT/"trailer.mp4")],check=True)
    render_gif(OUT/"trailer.mp4","trailer.gif")
    raw.unlink()
    assert (OUT/"trailer.mp4").stat().st_size>10000
    print("PASS: trailer shows a real overlay above a separately scrolling offline WebView")

def gesture_picker_case():
    """Clear the real active overlay and verify the empty picker after actual editor gestures."""
    capture_gesture_demo()
    # A clear operation must stop the overlay and preserve the source.
    shell(f"am start -W -n {PKG}/io.github.zerodivideerror.imageoverlay.MainActivity")
    time.sleep(1)
    bounds("text","表示を終了")
    l,t,r,b = bounds("content-desc","画像を除外")
    tap((l+r)/2,(t+b)/2)
    assert_no_selection()
    bounds("text","オーバーレイ表示")
    shell(f"run-as {PKG} test -f files/demo.png")
    time.sleep(1)
    assert b"ServiceRecord" not in shell(f"dumpsys activity services {PKG}/io.github.zerodivideerror.imageoverlay.OverlayService")
    print("PASS: clearing selection preserves original and stops overlay")
    report_timing("clear-selection")

    # The empty preview itself opens the system document picker.
    l,t,r,b = bounds("content-desc", "タップして画像を選択")
    tap((l+r)/2,(t+b)/2)
    for _ in range(20):
        activities=shell("dumpsys activity activities").decode()
        resumed=[line for line in activities.splitlines() if "ResumedActivity" in line or "mResumedActivity" in line]
        if any(ui_session.is_picker(line) for line in resumed):
            # Wait for a real interactive hierarchy; a resumed Activity alone can
            # still be blocked on provider initialization.
            if ui_session.active():
                if ui_session.picker_ready():
                    break
                continue
            picker = try_ui_hierarchy("/sdcard/picker.xml")
            if picker is not None and any(ui_session.is_picker(n.get("package","")) and n.get("enabled")=="true" and n.get("clickable")=="true" for n in picker.iter("node")):
                break
        time.sleep(.5)
    else:
        raise AssertionError("Empty preview did not open the document picker")
    shell("input keyevent KEYCODE_BACK")
    assert_no_selection()
    bounds("content-desc", "タップして画像を選択")
    toggle_bounds("top", "オーバーレイ表示", enabled=False)
    print("PASS: empty preview opens picker; cancellation leaves selection empty")
    report_timing("empty-picker")


def input_safety_case():
    """Check missing and malformed original files independently of prior editor state."""
    # Simulate original deletion while the activity is backgrounded.
    seed_selection()
    shell("input keyevent KEYCODE_HOME")
    shell(f"run-as {PKG} rm files/demo.png")
    shell(f"am start -W -n {PKG}/io.github.zerodivideerror.imageoverlay.MainActivity")
    assert_no_selection()
    bounds("text", "画像が削除されたか、読み取れません。再選択してください。")
    assert b"ServiceRecord" not in shell(f"dumpsys activity services {PKG}/io.github.zerodivideerror.imageoverlay.OverlayService")
    print("PASS: missing original clears stale selection")
    report_timing("missing-original")

    # Non-image data with a .png name and a truncated PNG must never start an overlay.
    for label, data in [("non-image", b"%PDF-1.7 synthetic document"),
                        ("truncated PNG", b"\x89PNG\r\n\x1a\n")]:
        seed_selection(data, expect_valid=False)
        bounds("text", "画像形式が未対応、破損、またはサイズ上限を超えています。別の画像を選択してください。")
        assert_no_selection()
        toggle_bounds("top", "オーバーレイ表示", enabled=False)
        assert b"ServiceRecord" not in shell(f"dumpsys activity services {PKG}/io.github.zerodivideerror.imageoverlay.OverlayService")
        assert shell(f"run-as {PKG} cat files/demo.png") == data, "Source was modified"
        print(f"PASS: {label} is rejected; overlay stopped and source untouched")
        report_timing("invalid-" + label.replace(" ", "-").lower())


def rotation_case():
    """Exercise rotation and four real overlay reopening cycles with memory diagnostics."""
    # Rotation/reopening exercises Activity destruction and recreation. PSS is diagnostic,
    # not a fixed threshold; compare values across cycles on the same emulator.
    seed_selection()
    print("MEMORY BEFORE\n" + shell(f"dumpsys meminfo {PKG}").decode())
    shell("settings put system accelerometer_rotation 0")
    for _ in range(4):
        shell("settings put system user_rotation 1")
        time.sleep(1)
        shell("settings put system user_rotation 0")
        time.sleep(1)
        bounds("content-desc", "画像のトリミングプレビュー")
        press("オーバーレイ表示")
        time.sleep(1)
        shell("input keyevent KEYCODE_HOME")
        shell(f"am start -W -n {PKG}/io.github.zerodivideerror.imageoverlay.MainActivity")
        time.sleep(1)
        press("表示を終了")
        time.sleep(.5)
    print("MEMORY AFTER\n" + shell(f"dumpsys meminfo {PKG}").decode())
    report_timing("rotation-reopen")


def overlay_sync_case():
    """Verify that both controls reflect the same running service."""
    # Start from the lower toggle, then stop from the upper toggle. Both reflect the same service.
    seed_selection()
    toggle_bounds("top","オーバーレイ表示")
    scroll_bottom()
    tap_bounds(toggle_bounds("bottom","オーバーレイ表示"))
    toggle_bounds("bottom","表示を終了")
    scroll_top()
    tap_bounds(toggle_bounds("top","表示を終了"))
    toggle_bounds("top","オーバーレイ表示")
    scroll_bottom()
    toggle_bounds("bottom","オーバーレイ表示")
    scroll_top()
    print("PASS: upper and lower overlay toggles stay synchronized")
    report_timing("overlay-toggle-sync")


def language_case():
    """Start from a known selection and verify actual language changes and persistence."""
    seed_selection()
    # Change the app language from its own UI and verify persistence across launch.
    tap_bounds(bounds("content-desc","言語 / Language：日本語"))
    press("English")
    bounds("content-desc", "Add images")
    shell(f"am force-stop {PKG}")
    shell(f"am start -W -n {PKG}/io.github.zerodivideerror.imageoverlay.MainActivity")
    bounds("content-desc", "Add images")
    bounds("content-desc", "Image crop preview")
    tap_bounds(bounds("content-desc","Language / 言語: English"))
    press("日本語")
    bounds("content-desc","画像を追加")
    print("PASS: in-app language switching and persistence")
    report_timing("language")


def open_saved_preview(name):
    """Tap once after the new My Sets window has focus and the card stops moving."""
    label = name + " のプレビュー"
    previous = bounds("content-desc", label, prefix=True, enabled=True)
    deadline = time.monotonic() + 10
    while time.monotonic() < deadline:
        windows = shell("dumpsys window").decode()
        focus = next((line for line in windows.splitlines() if "mCurrentFocus=" in line), "")
        if PKG in focus and "MySetsActivity" in focus:
            current = bounds("content-desc", label, prefix=True, enabled=True)
            if current == previous:
                tap_bounds(current)
                return
            previous = current
        time.sleep(.1)
    raise AssertionError(f"Preview did not settle: {name}, focus={focus}")


def saved_sets_case():
    """Verify real saved-set CRUD, search, restore and missing source handling."""
    # Save a named set, clear the selection, and restore the source and page overlap.
    seed_selection()
    tap_bounds(bounds("content-desc","ページ数を増やす"))
    l,t,r,b=bounds("content-desc","ページの重なり")
    tap(l+(r-l)*.65,(t+b)/2)
    time.sleep(.5)
    saved_page_settings=pref_values()
    assert int(saved_page_settings.get("pageOverlap",0))>0
    press("マイセット")
    press("現在の設定を保存")
    enter_text("DemoSet")
    tap_bounds(bounds("text","保存",clickable=True,enabled=True))
    wait_prefs("DemoSet saved with expected pages",lambda p: saved_cuts(p,"DemoSet")==saved_page_settings["pageCuts"])
    bounds("content-desc","DemoSet のプレビュー",prefix=True)
    tap_bounds(bounds("content-desc","戻る"))
    tap_bounds(bounds("content-desc","画像を除外"))
    assert_no_selection()
    press("マイセット")
    open_saved_preview("DemoSet")
    bounds("text","保存時の画像・トリミング・ページ分割を復元します。")
    press("読み込み")
    bounds("text","画像を選択しました")
    restored=pref_values()
    for key in ("uri","pageCuts","pageOverlap","pageIndex"):
        assert restored[key]==saved_page_settings[key],key
    # Change page count and update directly from the card.
    tap_bounds(bounds("content-desc","ページ数を増やす"))
    updated=wait_prefs("three-page edit persisted",lambda p: len((p.get("pageCuts") or "").split(","))==2)
    press("マイセット")
    before_update=pref_values()["savedSets"]
    tap_bounds(bounds("content-desc","DemoSet を更新"))
    tap_bounds(bounds("text","更新",clickable=True))
    wait_prefs("updated set contains new page layout",lambda p: p.get("savedSets")!=before_update and saved_cuts(p,"DemoSet")==updated["pageCuts"])
    tap_bounds(bounds("content-desc","DemoSet の名前変更"))
    enter_text("DemoRenamed", previous="DemoSet")
    tap_bounds(bounds("text","保存",clickable=True,enabled=True))
    wait_prefs("renamed set persisted",lambda p: saved_cuts(p,"DemoRenamed")==updated["pageCuts"] and saved_cuts(p,"DemoSet") is None)
    bounds("content-desc","DemoRenamed のプレビュー",prefix=True)
    # Search by name, including a no-results state.
    tap_bounds(bounds("text","マイセットを検索"))
    enter_text("ZZZ")
    bounds("text","該当するマイセットはありません。")
    enter_text("DemoRenamed", previous="ZZZ")
    bounds("content-desc","DemoRenamed のプレビュー",prefix=True)
    shell("input keyevent KEYCODE_BACK")
    tap_bounds(bounds("content-desc","戻る"))
    tap_bounds(bounds("content-desc","画像を除外"))
    assert_no_selection()
    press("マイセット")
    open_saved_preview("DemoRenamed")
    bounds("text","保存時の画像・トリミング・ページ分割を復元します。")
    press("読み込み")
    bounds("text","画像を選択しました")
    wait_prefs("renamed set restores updated page layout",lambda p: p.get("pageCuts")==updated["pageCuts"])
    # A removed original is reported in the lazy detail preview; the card remains deletable.
    tap_bounds(bounds("content-desc","画像を除外"))
    assert_no_selection()
    shell(f"run-as {PKG} rm files/demo.png")
    press("マイセット")
    open_saved_preview("DemoRenamed")
    bounds("text","元画像が削除されたか、アクセスできません。元画像を確認するか、セットを更新してください。")
    shell("input keyevent KEYCODE_BACK")
    tap_bounds(bounds("content-desc","DemoRenamed を削除"))
    press("削除")
    bounds("text","保存したマイセットはありません。")
    shell("input keyevent KEYCODE_BACK")
    assert_no_selection()
    assert not pref_values().get("savedSets")
    print("PASS: saved set search, rename, update, missing source and deletion")
    report_timing("saved-sets")


def multi_image_case():
    """Verify real multi-image reorder, layout, pixel redraw, storage and overlay navigation."""
    # Exercise the collection editor, cross-source page changes, joined mode and saved
    # record on the real app using private test files (no device's personal images).
    reset_editor()
    for filename, data in (("multi-a.png",demo_image(False)),("multi-b.png",demo_image(True))):
        shell(f"run-as {PKG} sh -c 'cat > files/{filename}'",data)
    uris=[f"file://{path}/files/multi-{suffix}.png" for suffix in ("a","b")]
    rows=["|".join([base64.urlsafe_b64encode(uri.encode()).decode().rstrip("="),"0.0","0.0","0.0","0.0","","0"]) for uri in uris]
    initial="c1|INDIVIDUAL|0|0||0;"+";".join(rows)
    root=ET.Element("map")
    ET.SubElement(root,"string",name="uri").text=uris[0]
    ET.SubElement(root,"string",name="collection").text=initial
    # A v3 set created by the older joined-mode editor must still load unchanged.
    joined="c1|JOINED|1|0|0.5|0;"+ ";".join(reversed(rows))
    legacy="v3|"+base64.urlsafe_b64encode(b"Stack").decode().rstrip("=")+"|"+base64.urlsafe_b64encode(joined.encode()).decode().rstrip("=")+"|1700000000000"
    ET.SubElement(root,"string",name="savedSets").text=legacy
    shell(f"run-as {PKG} sh -c 'cat > shared_prefs/overlay.xml'",ET.tostring(root))
    shell(f"am start -W -n {PKG}/io.github.zerodivideerror.imageoverlay.MainActivity")
    bounds("text","画像を選択しました")
    # Both images must be reachable directly from the preview; navigation must not move the overlay page.
    bounds("text","1 / 2")
    rect=bounds("content-desc","画像のトリミングプレビュー")
    # Compare the image area only, excluding the enabled/disabled arrows.
    inset=(rect[2]-rect[0])//4
    pixels=(rect[0]+inset,rect[1],rect[2]-inset,rect[3])
    first=Image.open(io.BytesIO(adb("exec-out","screencap","-p"))).crop(pixels).tobytes()
    bounds("content-desc","次の画像",enabled=True)
    left,top,right,bottom=rect
    tap(right-(right-left)*.12,top+(bottom-top)*.72)
    bounds("text","2 / 2")
    bounds("text","画像を選択しました")
    wait_prefs("second preview source, unchanged overlay page",lambda p: p.get("uri")==uris[1] and p.get("collection","").startswith("c1|INDIVIDUAL|1|0|"))
    second=Image.open(io.BytesIO(adb("exec-out","screencap","-p"))).crop(pixels).tobytes()
    assert first!=second, "preview did not redraw the second source"
    bounds("content-desc","前の画像",enabled=True)
    swipe(left+(right-left)*.09,(top+bottom)/2,left+(right-left)*.72,(top+bottom)/2)
    bounds("text","1 / 2")
    bounds("text","画像を選択しました")
    wait_prefs("first preview source restored",lambda p: p.get("uri")==uris[0] and p.get("collection","").startswith("c1|INDIVIDUAL|0|0|"))
    tap_bounds(bounds("content-desc","画像の管理"))
    bounds("text","画像を長押しして並び替え")
    # Holding without moving must restore normal actions on release and keep the original order.
    before=pref_values()["collection"]
    l,t,r,b=bounds("content-desc","画像 1のサムネイル")
    swipe((l+r)/2,(t+b)/2,(l+r)/2,(t+b)/2)
    bounds("text","画像を長押しして並び替え")
    bounds("content-desc","画像 1を除外",enabled=True)
    assert pref_values()["collection"]==before
    # Long-press the second thumbnail and move it immediately without releasing or touching the handle.
    # Repeat from normal mode, using both the name and thumbnail.
    for turn,(source,dest,first_row) in enumerate(((2,1,rows[1]),(1,2,rows[0]),(2,1,rows[1]))):
        if turn==1:
            l,t,r,b = bounds("text",f"画像 {source}：multi-b.png")
        else:
            l,t,r,b = bounds("content-desc",f"画像 {source}のサムネイル")
        x,y,u,v = bounds("content-desc",f"画像 {dest}のサムネイル")
        shell(f"input draganddrop {(l+r)//2} {(t+b)//2} {(l+r)//2} {(y+v)//2} 850")
        bounds("text","画像を長押しして並び替え")
        bounds("content-desc",f"画像 {dest}を除外",enabled=True)
        wait_prefs("collection reorder",lambda p: p["collection"].split(";")[1]==first_row and p["uri"]==uris[0])
        deadline=time.monotonic()+5
        while True:
            _,top,_,bottom=bounds("content-desc",f"画像 {dest}のサムネイル")
            if abs(top+bottom-y-v)<=2:
                break
            assert time.monotonic()<deadline, "dragged handle did not land in its new slot"
            time.sleep(.05)
        bounds("text",f"画像 {dest}：multi-b.png")
    # Edited source stays the same after reordering, but page order changes.
    # Normal selection must also work after the list has been reordered.
    tap_bounds(bounds("content-desc","画像 2のサムネイル"))
    bounds("text","2 / 2")
    bounds("text","画像を選択しました")
    wait_prefs("reordered individual pages",lambda p: p.get("collection","").startswith("c1|INDIVIDUAL|1|0|"))
    press("マイセット")
    tap_bounds(bounds("text","現在の設定を保存",enabled=True))
    # Wait for the actual input field to receive focus before sending ADB text.
    enter_text("MultiSet")
    tap_bounds(bounds("text","保存",clickable=True,enabled=True))
    # The write is asynchronous; assert the exact named record and payload first.
    encoded_name=base64.urlsafe_b64encode(b"MultiSet").decode().rstrip("=")
    saved=wait_prefs("saved set v3",lambda p: any(line.startswith("v3|"+encoded_name+"|") for line in (p.get("savedSets") or "").splitlines()))
    record=next(line.split("|") for line in saved["savedSets"].splitlines() if line.startswith("v3|"+encoded_name+"|"))
    assert base64.urlsafe_b64decode(record[2]+"="*(-len(record[2])%4)).decode()==saved["collection"]
    bounds("content-desc","MultiSet のプレビュー",prefix=True)
    tap_bounds(bounds("content-desc","戻る"))
    tap_bounds(bounds("content-desc","すべての画像の選択を解除"))
    assert_no_selection()
    press("マイセット")
    open_saved_preview("MultiSet")
    bounds("text","保存時の画像・トリミング・ページ分割を復元します。")
    press("読み込み")
    bounds("text","画像を選択しました")
    wait_prefs("individual collection restored",lambda p: p.get("collection")==saved["collection"])
    press("マイセット")
    open_saved_preview("Stack")
    bounds("text","保存時の画像・トリミング・ページ分割を復元します。")
    press("読み込み")
    bounds("text","画像を選択しました")
    restored=wait_prefs("joined collection restored",lambda p: p.get("collection")==joined)
    assert restored["collection"].split(";")[1:]==[rows[1],rows[0]]
    press("オーバーレイ表示")
    bounds("text","表示を終了")
    shell("input keyevent KEYCODE_HOME")
    time.sleep(2)
    # A real overlay must be attached above home. Use a short drag to persist the geometry.
    swipe(360,780,220,390)
    geometry=wait_prefs("joined overlay attached and movable",lambda p: "width" in p and int(p.get("y","9999"))<500)
    tap(int(geometry["x"])+int(geometry["width"])/2,int(geometry["y"])+36+int(geometry["height"])/2)
    time.sleep(.3)
    tap(int(geometry["x"])+int(geometry["width"])*.86,int(geometry["y"])+36+int(geometry["height"])-33)
    wait_prefs("joined page navigation",lambda p: p.get("collection","").split(";")[0].split("|")[3]=="1")
    shell(f"am start -W -n {PKG}/io.github.zerodivideerror.imageoverlay.MainActivity")
    # The floating image covers the center of the stop button after the drag above.
    left,top,right,bottom = bounds("text","表示を終了",enabled=True)
    tap(right-(right-left)//10,(top+bottom)//2)
    bounds("text","オーバーレイ表示",enabled=True)
    # Restore/edit mode and remove a card in the same dialog after moving it.
    tap_bounds(bounds("content-desc","画像の管理"))
    l,t,r,b=bounds("content-desc","画像 2のサムネイル")
    x,y,u,v=bounds("content-desc","画像 1のサムネイル")
    shell(f"input draganddrop {(l+r)//2} {(t+b)//2} {(l+r)//2} {(y+v)//2} 850")
    wait_prefs("reordered joined set",lambda p: p["collection"].split(";")[1]==rows[0] and p["uri"]==uris[0])
    bounds("text","画像を長押しして並び替え")
    deadline=time.monotonic()+5
    while True:
        _,top,_,bottom=bounds("content-desc","画像 1のサムネイル")
        if abs(top+bottom-y-v)<=2:
            break
        assert time.monotonic()<deadline, "card did not land before deletion"
        time.sleep(.05)
    def focused_window():
        """Capture the actual focused window identity, which must survive card removal."""
        return next(line.strip() for line in shell("dumpsys window").decode().splitlines() if "mCurrentFocus=" in line)
    window=focused_window()
    assert PKG in window
    tap_bounds(bounds("content-desc","画像 1を除外",enabled=True))
    wait_prefs("current image removed, set retained",lambda p: p.get("uri")==uris[1] and p.get("savedSets")==saved["savedSets"])
    bounds("text","画像 1：multi-b.png")
    assert focused_window()==window, "management window was recreated after removal"
    # Wait for the card and its remove button to settle before selecting the final one.
    deadline=time.monotonic()+5
    while True:
        before=bounds("content-desc","画像 1を除外",enabled=True)
        time.sleep(.20)
        after=bounds("content-desc","画像 1を除外",enabled=True)
        if before==after:
            break
        assert time.monotonic()<deadline, "remaining card did not settle"
    tap_bounds(after)
    assert_no_selection()
    bounds("content-desc","タップして画像を選択")
    print("PASS: multi-image reorder, joined page layout, My Sets, overlay and page navigation")
    report_timing("multi-image")


LEGACY_CASES = {
    "gesture-picker": gesture_picker_case,
    "input-safety": input_safety_case,
    "rotation": rotation_case,
    "overlay-sync": overlay_sync_case,
    "language": language_case,
    "saved-sets": saved_sets_case,
    "multi-image": multi_image_case,
}


def collect_failure(case):
    """Save a fresh hierarchy and actual screenshot if a legacy scenario fails."""
    directory = pathlib.Path(os.environ.get("RUNNER_TEMP", ".")) / "adb-diagnostics"
    try:
        directory.mkdir(parents=True, exist_ok=True)
        root = try_ui_hierarchy()
        if root is not None:
            ET.ElementTree(root).write(directory / f"legacy-{case}.xml", encoding="utf-8", xml_declaration=True)
    except Exception as error:
        print(f"Legacy UI collection failed: {error}", flush=True)
    try:
        (directory / f"legacy-{case}.png").write_bytes(adb("exec-out", "screencap", "-p"))
    except Exception as error:
        print(f"Legacy screenshot collection failed: {error}", flush=True)


def main():
    """Run the full legacy suite, selected independently seeded cases, or the unchanged demo."""
    global E2E_ONLY, Image, ImageDraw, ImageFont, case_started
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--e2e-only", action="store_true", help="Skip screenshot and video recording")
    modes.add_argument("--demo-only", action="store_true", help="Capture verified demo independently")
    parser.add_argument("--case", choices=LEGACY_CASES, action="append",
                        help="With --e2e-only, run selected cases; may be repeated")
    parser.add_argument("--list", action="store_true", help="List cases without ADB or Pillow")
    args = parser.parse_args()
    if args.list:
        print("\n".join(LEGACY_CASES))
        return
    if args.case and not args.e2e_only:
        parser.error("--case requires --e2e-only")
    from PIL import Image, ImageDraw, ImageFont
    E2E_ONLY = args.e2e_only
    if not E2E_ONLY:
        OUT.mkdir(parents=True, exist_ok=True)
    prepare_device()
    if args.demo_only:
        capture_gesture_demo()
        capture_my_sets()
        capture_trailer()
        print("PASS: verified public demo capture (independent of regression suite)")
        return
    failed = []
    for case in dict.fromkeys(args.case or LEGACY_CASES):
        # Every case seeds its own state; do not count setup in the per-case profile.
        case_started = time.monotonic()
        for key in PROFILE:
            PROFILE[key] = 0
        print(f"START: legacy/{case}", flush=True)
        try:
            LEGACY_CASES[case]()
        except Exception as error:
            traceback.print_exc()
            print(f"FAIL: legacy/{case}: {error}", flush=True)
            failed.append(case)
            collect_failure(case)
        finally:
            report_timing(f"{case}-remaining")
    if failed:
        raise SystemExit("Legacy ADB regression failed: " + ", ".join(failed))


if __name__ == "__main__":
    main()
