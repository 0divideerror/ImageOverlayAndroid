"""Reset only the debug package on a dedicated emulator and seed synthetic data."""
import argparse
import base64
import json
import os
import re
import struct
import subprocess
import time
import xml.etree.ElementTree as ET
import zlib

PKG = "io.github.zerodivideerror.imageoverlay.preview"
SERIAL = os.environ.get("ANDROID_SERIAL", "emulator-5554")
ACTIVITY = "io.github.zerodivideerror.imageoverlay.MainActivity"
SERVICE = "io.github.zerodivideerror.imageoverlay.OverlayService"


def adb(*args, data=None):
    """Run ADB against the explicitly selected emulator with a bounded timeout."""
    return subprocess.check_output(
        ["adb", "-s", SERIAL, *args], input=data, timeout=30
    ).decode().strip()


def foreground_activity():
    """Read the top resumed activity from the dedicated emulator."""
    return next((line.strip() for line in adb("shell", "dumpsys", "activity", "activities").splitlines()
                 if "topResumedActivity" in line or "mResumedActivity" in line), "")


def launch_editor():
    """Start the seeded debug editor without the framework's redundant close/open cycle."""
    adb("shell", "am", "force-stop", PKG)
    result = adb("shell", "am", "start", "-W", "-n", f"{PKG}/{ACTIVITY}")
    if "Status: ok" not in result:
        raise RuntimeError(f"Editor launch failed: {result}")
    deadline = time.monotonic() + 15
    foreground = foreground_activity()
    while not (PKG in foreground and "MainActivity" in foreground) and time.monotonic() < deadline:
        time.sleep(0.25)
        foreground = foreground_activity()
    if PKG not in foreground or "MainActivity" not in foreground:
        raise RuntimeError(f"Editor not foreground after launch: {foreground}")


def wait_for_picker_focus(timeout=30):
    """A resumed Activity is not necessarily ready to receive input (cold-start ANR)."""
    deadline = time.monotonic() + timeout
    focus = ""
    foreground = ""
    while time.monotonic() < deadline:
        foreground = foreground_activity()
        picker = r"\b[\w.]+(?:documentsui|photopicker|providers\.media)[\w.]*/[^\s}]*Pick(?:er)?Activity\b"
        if not re.search(picker, foreground, re.I):
            raise RuntimeError(f"Document picker is not the foreground activity: {foreground}")
        focus = next((line.strip() for line in adb("shell", "dumpsys", "window", "windows").splitlines()
                      if "mCurrentFocus=" in line), "")
        # Require a real focused picker window, not an activity record or a splash/ANR dialog.
        if re.search(picker, focus, re.I):
            return
        time.sleep(0.25)
    raise RuntimeError(f"Document picker did not receive window focus: {foreground}; {focus}")


def chunk(tag, data):
    """Encode a PNG chunk with its length, type, data, and CRC."""
    return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))


def image():
    """Generate a deterministic synthetic portrait PNG for UI tests."""
    width, height = 300, 900
    colors = [(230, 240, 232), (36, 94, 80), (250, 230, 180)]
    raw = b"".join(b"\0" + bytes(colors[(y // 100) % 3]) * width for y in range(height))
    return (b"\x89PNG\r\n\x1a\n" +
            chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)) +
            chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b""))


def encode(value):
    """Match the saved-set wire format for synthetic setup only."""
    return base64.urlsafe_b64encode(value.encode()).decode().rstrip("=")


def saved_set(name, uri, cuts="0.5", timestamp=1700000000000):
    """Seed one known v2 set with crop, page layout, overlap, and timestamp."""
    return "|".join(["v2", encode(name), encode(uri), "0.1", "0.2", "0.0", "0.0",
                     cuts, "0", "20", str(timestamp)])


def xml_values(values):
    """Serialize typed SharedPreferences fixtures without hand-crafted XML escaping."""
    root = ET.Element("map")
    for name, value in values.items():
        if isinstance(value, str):
            ET.SubElement(root, "string", name=name).text = value
        else:
            kind = "boolean" if isinstance(value, bool) else "float" if isinstance(value, float) else "int"
            ET.SubElement(root, kind, name=name, value=str(value).lower())
    return ET.tostring(root, encoding="utf-8")


def read_preferences(name):
    """Read private debug preferences after a UI action; never edit a running app's state."""
    if name not in ("app_settings", "overlay"):
        raise ValueError("Unknown preference file")
    # A concurrent SharedPreferences.apply() can expose a partial XML file.
    # Never interpret a partial document as an empty selection.
    for attempt in range(6):
        try:
            root = ET.fromstring(adb("shell", "run-as", PKG, "cat", f"shared_prefs/{name}.xml"))
            break
        except (ET.ParseError, subprocess.CalledProcessError) as error:
            if attempt == 5:
                if isinstance(error, subprocess.CalledProcessError) and adb(
                        "shell", "run-as", PKG, "sh", "-c",
                        f"'test -f shared_prefs/{name}.xml || echo absent'") == "absent":
                    return {}
                raise
            time.sleep(.1)
    return {node.attrib["name"]: node.attrib.get("value", node.text or "") for node in root}


def read_state():
    """Read independent persisted state and service evidence, including decoded set metadata."""
    prefs = read_preferences("overlay")
    sets = []
    for line in prefs.get("savedSets", "").splitlines():
        f = line.split("|")
        if len(f) != 11 or f[0] != "v2":
            raise ValueError("Unexpected saved-set record")
        decode = lambda v: base64.urlsafe_b64decode(v + "=" * (-len(v) % 4)).decode()
        sets.append(dict(name=decode(f[1]), uri=decode(f[2]), crop=list(map(float, f[3:7])),
                         cuts=f[7], index=int(f[8]), overlap=int(f[9]), timestamp=int(f[10])))
    source = subprocess.run(["adb", "-s", SERIAL, "shell", "run-as", PKG, "test", "-f", "files/fixture.png"],
                            timeout=30, capture_output=True).returncode == 0
    foreground = foreground_activity()
    return dict(foreground=foreground, uri=prefs.get("uri"), crop=[float(prefs.get(k, 0)) for k in ("left","top","right","bottom")],
                          cuts=prefs.get("pageCuts", ""), index=int(prefs.get("pageIndex", 0)),
                          overlap=int(prefs.get("pageOverlap", 0)), opacity=float(prefs.get("opacity", 1)),
                          touchThrough=prefs.get("pass", "false") == "true",
                          overlayBorder=prefs.get("overlayBorder", "false") == "true",
                          width=int(prefs["width"]) if "width" in prefs else None,
                          sets=sets, sourceExists=source, language=read_preferences("app_settings").get("language"),
                          running="ServiceRecord" in adb("shell", "dumpsys", "activity", "services", f"{PKG}/{SERVICE}"))


def report_state():
    """Serialize the same independently read state for existing E2E callers."""
    print(json.dumps(read_state()))


def main():
    """Validate the emulator and package before reading or resetting synthetic fixtures."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--state", action="store_true")
    parser.add_argument("--relaunch", action="store_true")
    parser.add_argument("--picker-back", action="store_true")
    parser.add_argument("--scenario", default="default",
                        choices=["default", "empty", "edited", "saved", "two-sets", "missing-set", "missing", "invalid", "denied"])
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-\d+", SERIAL) or adb("shell", "getprop", "ro.kernel.qemu") != "1":
        raise SystemExit("Refusing to reset anything except a dedicated Android emulator")
    # run-as must succeed before any reset: never touch the release application.
    adb("shell", "run-as", PKG, "pwd")
    if args.check:
        return
    if args.state:
        report_state()
        return
    if args.relaunch:
        launch_editor()
        return
    if args.picker_back:
        # The real system picker runs outside the app's instrumentation UID.
        # Use the emulator shell to send Back, not an app-scoped key injection.
        wait_for_picker_focus()
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        return
    # Reset only the disposable emulator's picker processes before every case.
    # A failed case must not leak a system dialog or picker ANR into later tests.
    for package in ("com.google.android.documentsui", "com.android.documentsui"):
        adb("shell", "am", "force-stop", package)
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    if adb("shell", "pm", "clear", PKG) != "Success":
        raise RuntimeError("Could not clear preview app")
    adb("shell", "appops", "set", PKG, "SYSTEM_ALERT_WINDOW", "deny" if args.scenario == "denied" else "allow")
    # Avoid a notification permission dialog during normal overlay scenarios.
    adb("shell", "pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
    adb("shell", "run-as", PKG, "mkdir", "-p", "files", "shared_prefs")
    path = adb("shell", "run-as", PKG, "pwd")
    uri = f"file://{path}/files/fixture.png"
    prefs = {"opacity": 1.0}
    if args.scenario != "empty":
        prefs["uri"] = uri
    if args.scenario == "edited":
        prefs.update(left=0.1, top=0.2, right=0.0, bottom=0.0, pageCuts="0.5", pageIndex=0, pageOverlap=20)
    if args.scenario in ("saved", "two-sets"):
        prefs["savedSets"] = saved_set("Reference receipt", uri)
        if args.scenario == "two-sets":
            prefs["savedSets"] += "\n" + saved_set("Other receipt", uri, "0.25,0.75", 1700000001000)
    if args.scenario == "missing-set":
        prefs["savedSets"] = saved_set("Missing receipt", f"file://{path}/files/deleted.png")
    if args.scenario == "default":
        # Keep the actual window clear of the editor's top controls during overlay tests.
        prefs.update(x=800, y=1300, width=180, height=540)
    fixtures = [
        # Editor scenarios must not depend on live distribution metadata or update dialogs.
        ("shared_prefs/updates.xml", xml_values({"auto": False, "preview": False})),
        ("shared_prefs/app_settings.xml", xml_values({"language": "en"})),
        ("shared_prefs/overlay.xml", xml_values(prefs)),
    ]
    if args.scenario != "missing":
        fixtures.insert(0, ("files/fixture.png", b"not an image" if args.scenario == "invalid" else image()))
    for name, data in fixtures:
        adb("shell", f"run-as {PKG} sh -c 'cat > {name}'", data=data)


if __name__ == "__main__":
    main()
