#!/usr/bin/env python3
"""Mandatory ADB assertions previously covered only by the optional locator suite."""
import argparse
import collections
import io
import os
import re
import subprocess
import sys
import time
import traceback
import xml.etree.ElementTree as ET

import ui_session
from pathlib import Path

# Use the same synthetic fixtures and persisted-state decoder as the optional
# locator tests. The change policy treats this shared fixture as a full CI input.
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "e2e"))
import fixture

PKG = fixture.PKG
SERIAL = fixture.SERIAL
PROFILE = collections.defaultdict(lambda: [0, 0.0])


def measured(category, action):
    """Count and time expensive operations without changing their assertions."""
    started = time.monotonic()
    try:
        return action()
    finally:
        PROFILE[category][0] += 1
        PROFILE[category][1] += time.monotonic() - started


def command(*args):
    return fixture.adb("shell", *args)


def seed(scenario="default"):
    """Reset the disposable preview package before each independent scenario."""
    def reset():
        subprocess.run([sys.executable, fixture.__file__, "--scenario", scenario], check=True)
        fixture.launch_editor()
    measured("fixture", reset)


def state():
    """Read independent on-device preference and service evidence."""
    return measured("state", fixture.read_state)


def wait_state(description, predicate, timeout=20):
    deadline = time.monotonic() + timeout
    while True:
        current = state()
        if predicate(current):
            return current
        if time.monotonic() >= deadline:
            raise AssertionError(f"{description}: {current}")
        time.sleep(.25)


def editing(s):
    return {k: s[k] for k in ("uri", "crop", "cuts", "index", "overlap")}


def named(s, name):
    return next(x for x in s["sets"] if x["name"] == name)


def hierarchy():
    """Require a fresh UI tree and collect the dump time, without separate ADB launches."""
    path = "/sdcard/extra-regression.xml"
    try:
        def dump():
            if ui_session.active():
                return ui_session.request("snapshot")["xml"]
            return command(f"rm -f {path} && uiautomator dump {path} >/dev/null && cat {path}")
        root = ET.fromstring(measured("hierarchy", dump))
        return root if root.tag == "hierarchy" and next(root.iter("node"), None) is not None else None
    except (subprocess.CalledProcessError, subprocess.TimeoutExpired, ET.ParseError):
        return None


def rectangle(node):
    """Return a non-empty screen rectangle from an Android accessibility node."""
    coords = tuple(map(int, re.findall(r"\d+", node.get("bounds", ""))))
    if len(coords) == 4 and coords[2] > coords[0] and coords[3] > coords[1]:
        return coords
    return None


def scroll_points(root, direction, alternate=False):
    """Swipe inside the visible ScrollView, avoiding the editor crop/slider surfaces."""
    containers = []
    for node in root.iter("node"):
        if node.get("class", "").endswith("ScrollView") or node.get("scrollable") == "true":
            rect = rectangle(node)
            if rect:
                containers.append((node, rect))
    if not containers:
        return None
    # The About screen's padded ScrollView starts inside its root. Swiping at a
    # fixed screen-edge x would land *outside* it. The editor instead needs an
    # interior margin lane because a center swipe can edit the crop or page layout.
    about = [item for item in containers if item[0].get("resource-id", "").endswith(":id/about_scroll")]
    node, (left, top, right, bottom) = max(
        about or containers, key=lambda item: (item[1][2]-item[1][0]) * (item[1][3]-item[1][1]))
    width, height = right-left, bottom-top
    if width < 20 or height < 100:
        return None
    lane = max(2, int(width * (.12 if about else .03)))
    x = right - lane if alternate else left + lane
    high, low = top + int(height * .23), top + int(height * .79)
    return (x, low, x, high) if direction == "down" else (x, high, x, low)


def visible_labels(root):
    """Keep a bounded diagnostic list of visible text and accessibility descriptions."""
    if root is None:
        return []
    return [(node.get("text", "")[:160], node.get("content-desc", "")[:160])
            for node in root.iter("node") if rectangle(node)
            and (node.get("text") or node.get("content-desc"))][:60]


def find(label, *, prefix=False, enabled=None, scroll=None, package=None, dialog=False, focused=False, tap_limit=None):
    """Poll a fresh UI tree and scroll within the real viewport only when necessary."""
    root = None
    previous_labels = None
    alternate = False
    for _ in range(12 if scroll else 8):
        if ui_session.active():
            if focused:
                coords = measured("hierarchy", lambda: ui_session.find(
                    "text", label, timeout=1200, focused=True, package=PKG))
                if coords:
                    return coords
                continue
            coords = measured("hierarchy", lambda: ui_session.find(
                "label", label, timeout=400 if scroll else 1200, prefix=prefix,
                enabled=enabled, package=package, dialog=dialog))
            if coords and (tap_limit is None or (coords[1]+coords[3])//2 < tap_limit):
                return coords
            if not scroll:
                continue
        root = hierarchy()
        if root is not None:
            matches = []
            # A multi-window snapshot is only for scroll geometry, never a selector result.
            for node in (() if ui_session.active() else root.iter("node")):
                if focused and (node.get("focused") != "true" or node.get("text") != label
                                or node.get("package") != PKG):
                    continue
                values = (node.get("text", ""), node.get("content-desc", ""))
                if dialog:
                    # Android AlertDialog renders button text in uppercase on some themes.
                    # Restrict case folding to the button, never a matching dialog title.
                    if (node.get("class") != "android.widget.Button"
                            or node.get("text", "").casefold() != label.casefold()):
                        continue
                elif not any(x.startswith(label) if prefix else x == label for x in values):
                    continue
                if enabled is not None and (node.get("enabled") == "true") != enabled:
                    continue
                if package and package not in node.get("package", ""):
                    continue
                coords = rectangle(node)
                if coords and (tap_limit is None or (coords[1]+coords[3])//2 < tap_limit):
                    matches.append((node.get("clickable") == "true", coords))
            if matches:
                return max(matches, key=lambda match: match[0])[1]
            if scroll:
                labels = visible_labels(root)
                if previous_labels == labels:
                    alternate = not alternate
                previous_labels = labels
                points = scroll_points(root, scroll, alternate)
                if points:
                    command("input", "swipe", *map(str, points), "450")
                    continue
        time.sleep(.25)
    raise AssertionError(f"Visible UI not found: {label!r} (enabled={enabled}); "
                         f"visible labels={visible_labels(root)!r}")

def click(label, *, prefix=False, scroll=None, dialog=False):
    """Scroll partially obscured controls clear of the three-button navigation bar."""
    limit = None
    if scroll == "down":
        # AOSP can clamp the requested display override. Use the actual last
        # (override or physical) height and reserve 48dp at the suite's 320dpi.
        sizes = re.findall(r"size:\s*\d+x(\d+)", command("wm", "size"))
        if not sizes:
            raise AssertionError("Cannot determine the navigation bar boundary")
        limit = int(sizes[-1]) - 96
    l, t, r, b = find(label, prefix=prefix, enabled=True, scroll=scroll, dialog=dialog, tap_limit=limit)
    command("input", "tap", str((l+r)//2), str((t+b)//2))


def back():
    command("input", "keyevent", "KEYCODE_BACK")


def replace_text(previous, value):
    """Replace the focused dialog text by real key input, and verify it."""
    find(previous, focused=True)
    command("input", "keyevent", "KEYCODE_MOVE_END")
    command("input", "keyevent", *["KEYCODE_DEL"] * len(previous))
    command("input", "text", value.replace(" ", "%s"))
    find(value, focused=True)


def cancel_picker():
    """Wait for a real interactive DocumentsUI hierarchy before sending Back."""
    wait_state("document picker opened", lambda s: ui_session.is_picker(s["foreground"]))
    for _ in range(20):
        if ui_session.active():
            if ui_session.picker_ready():
                break
            continue
        root = hierarchy()
        if root is not None and any(ui_session.is_picker(n.get("package", ""))
                                    and n.get("clickable") == "true"
                                    and n.get("enabled") == "true" for n in root.iter("node")):
            break
        time.sleep(.5)
    else:
        raise AssertionError("Document picker was not interactive")
    back()
    wait_state("editor resumed", lambda s: PKG in s["foreground"] and "MainActivity" in s["foreground"])


def editor_regressions():
    """IMG-01 and EDIT-01/02/03: cancellation and editing preserve unrelated state."""
    seed("edited")
    find("Image selected")
    before = state()
    click("Add images")
    cancel_picker()
    find("Image selected")
    assert editing(state()) == editing(before)
    click("Zoom in")
    find("Zoom 150%")
    assert editing(state()) == editing(before)
    click("Fit image")
    find("Zoom 100%")
    click("Reset crop")
    wait_state("crop reset preserves layout", lambda s: s["crop"] == [0, 0, 0, 0]
               and s["cuts"] == before["cuts"] and s["overlap"] == 20)
    find("Reset crop", enabled=False)
    click("Increase page count")
    find("3 pages")
    wait_state("page count increases", lambda s: len(s["cuts"].split(",")) == 2
               and s["index"] == 0 and s["overlap"] == 20)
    click("Decrease page count")
    find("2 pages")
    wait_state("page count decreases", lambda s: s["cuts"] == "0.5" and s["sourceExists"])
    print("PASS: existing image picker cancellation, transient zoom, crop and page reset")


def border_visible():
    """Find the distinctive dark frame pixels within the actual overlay's horizontal span."""
    from PIL import Image

    prefs=fixture.read_preferences("overlay")
    x,width=int(prefs["x"]),int(prefs["width"])
    data=subprocess.check_output(["adb","-s",SERIAL,"exec-out","screencap","-p"],timeout=20)
    with Image.open(io.BytesIO(data)) as screen:
        strip=screen.convert("RGB").crop((max(0,x-2),0,min(screen.width,x+width+2),screen.height))
        colors=strip.getcolors(maxcolors=strip.width*strip.height)
    return next((count for count,color in colors if color==(32,55,47)),0)>=width//2


def wait_border(expected):
    """Require rendered pixels to reflect the toggle, beyond the stored preference."""
    deadline=time.monotonic()+10
    while time.monotonic()<deadline:
        if border_visible()==expected:
            return
        time.sleep(.25)
    raise AssertionError(f"Overlay frame pixels did not reflect border={expected}")


def overlay_regressions():
    """OVL-01/02/05/06/07: explicit service and permission behavior, touch-through persistence."""
    seed()
    find("Image selected")
    initial = state()
    assert initial["opacity"] == 1 and not initial["touchThrough"] and not initial["running"] and not initial["overlayBorder"]
    click("Show overlay")
    wait_state("overlay starts", lambda s: s["running"])
    find("Overlay is visible")
    wait_border(False)
    click("Overlay border", scroll="down")
    wait_state("border enabled while running",lambda s: s["running"] and s["overlayBorder"])
    wait_border(True)
    click("Overlay border")
    wait_state("border disabled while running",lambda s: s["running"] and not s["overlayBorder"])
    wait_border(False)
    click("Overlay border")
    wait_state("border persisted",lambda s: s["overlayBorder"])
    click("Stop overlay",scroll="down")
    wait_state("overlay stops", lambda s: not s["running"])
    fixture.launch_editor()
    find("Image selected")
    assert not state()["running"] and state()["uri"] == initial["uri"] and state()["overlayBorder"]
    click("Overlay border",scroll="down")
    wait_state("border can be disabled after restart",lambda s: not s["overlayBorder"])
    click("Touch through", scroll="down")
    wait_state("touch-through enabled without opacity change", lambda s: s["touchThrough"] and s["opacity"] == 1)
    fixture.launch_editor()
    find("Image selected")
    assert state()["touchThrough"]
    click("Touch through", scroll="down")
    wait_state("touch-through disabled", lambda s: not s["touchThrough"] and s["opacity"] == 1)
    seed("denied")
    find("Image selected")
    click("Show overlay")
    wait_state("permission Settings opened", lambda s: "com.android.settings" in s["foreground"])
    back()
    find("Show overlay", enabled=True)
    current = state()
    assert not current["running"] and current["uri"]
    command("appops", "set", PKG, "SYSTEM_ALERT_WINDOW", "allow")
    print("PASS: overlay restart, touch-through, and denied permission")


def wait_theme_background(color):
    """Verify actual rendered app chrome, not just the persisted theme key."""
    from PIL import Image

    deadline = time.monotonic() + 15
    while time.monotonic() < deadline:
        data = subprocess.check_output(["adb", "-s", SERIAL, "exec-out", "screencap", "-p"], timeout=20)
        with Image.open(io.BytesIO(data)) as screen:
            margin = screen.convert("RGB").crop((4, screen.height // 5, 16, screen.height * 4 // 5))
            colors = dict((rgb, count) for count, rgb in margin.getcolors(maxcolors=margin.width * margin.height))
            if colors.get(color, 0) > margin.width * margin.height // 2:
                return
        time.sleep(.25)
    raise AssertionError(f"Theme background did not render as {color}")


def theme_regression(initial):
    """THEME-01..03: select every mode, render it, persist it, preserve editing data."""
    original = command("cmd", "uimode", "night").strip().rsplit(" ", 1)[-1]
    assert original in ("yes", "no", "auto", "custom"), original
    try:
        command("cmd", "uimode", "night", "no")
        find("Color theme: Device setting", scroll="up")
        wait_theme_background((246, 247, 243))
        for previous, label, key, color in (
            ("Device setting", "Light", "light", (246, 247, 243)),
            ("Light", "Dark", "dark", (17, 28, 25)),
            ("Dark", "High contrast", "high_contrast", (0, 0, 0)),
            ("High contrast", "Device setting", "system", (246, 247, 243)),
        ):
            click("Color theme: " + previous, scroll="up")
            click(label)
            find("Color theme: " + label, scroll="up")
            assert fixture.read_preferences("app_settings").get("theme") == key
            wait_theme_background(color)
            current = state()
            assert editing(current) == editing(initial) and current["sets"] == initial["sets"]
            if key == "dark":
                command("am", "force-stop", PKG)
                fixture.launch_editor()
                find("Color theme: Dark")
                wait_theme_background(color)
        command("cmd", "uimode", "night", "yes")
        wait_theme_background((17, 28, 25))
        command("cmd", "uimode", "night", "no")
        wait_theme_background((246, 247, 243))
    finally:
        command("cmd", "uimode", "night", original)


def about_regression():
    """LOC-02 and INFO-01/02: both languages, restart, offline About, persistent edits."""
    seed()
    find("Image selected")
    initial = state()
    theme_regression(initial)
    click("About ImageOverlay", scroll="down")
    find("Privacy and data handling")
    find("License and terms", scroll="down")
    find("Full license (authoritative English text)", scroll="down")
    click("Back")
    wait_state("editor resumed", lambda s: "MainActivity" in s["foreground"])
    click("Language / 言語: English", scroll="up")
    click("日本語")
    wait_state("Japanese persisted", lambda s: s["language"] == "ja")
    fixture.launch_editor()
    find("画像を追加")
    assert editing(state()) == editing(initial)
    click("アプリについて", scroll="down")
    find("プライバシー・データの取り扱い")
    find("ライセンス・利用条件", scroll="down")
    find("ライセンス全文（英語原文）", scroll="down")
    click("戻る")
    wait_state("editor resumed", lambda s: "MainActivity" in s["foreground"])
    final = state()
    assert editing(final) == editing(initial) and final["sets"] == initial["sets"]
    print("PASS: localized offline privacy and license; selection unchanged")


def open_my_sets():
    """Wait for the actual list window to receive touches before selecting a card."""
    click("My sets")
    deadline = time.monotonic() + 10
    focus = ""
    while time.monotonic() < deadline:
        windows = command("dumpsys", "window")
        focus = next((line for line in windows.splitlines() if "mCurrentFocus=" in line), "")
        if PKG in focus and "MySetsActivity" in focus:
            previous = find("Search my sets")
            # Window focus can precede the end of the activity slide animation.
            time.sleep(.15)
            if previous == find("Search my sets"):
                return
        time.sleep(.1)
    raise AssertionError(f"My sets did not receive focus: {focus}")


def saved_set_regressions():
    """IMG-04/SET-01..08: restore exact fields and verify cancelled mutations."""
    seed("saved")
    find("Image selected")
    initial = state()
    original = named(initial, "Reference receipt")
    click("Remove image")
    find("Tap to select an image")
    cleared = wait_state("selection cleared", lambda s: s["uri"] is None and not s["running"] and s["sourceExists"])
    assert cleared["sets"] == initial["sets"]
    open_my_sets()
    find("Save current set", enabled=False)
    click("Preview Reference receipt.", prefix=True)
    find("Restore the saved image, crop and page layout.")
    click("Load", dialog=True)
    restored = wait_state("saved fields restored", lambda s: editing(s) == editing(original))
    assert restored["sets"] == initial["sets"] and not restored["running"]

    seed("saved")
    old = named(state(), "Reference receipt")
    open_my_sets()
    click("Update Reference receipt")
    click("Cancel", dialog=True)
    assert named(state(), "Reference receipt") == old
    click("Update Reference receipt")
    click("Update", dialog=True)
    wait_state("confirmed update changes edits and timestamp",
               lambda s: any(v["name"] == old["name"] and v["cuts"] == ""
                             and v["timestamp"] > old["timestamp"] for v in s["sets"]))
    click("Preview Reference receipt.", prefix=True)
    find("Restore the saved image, crop and page layout.")
    click("Load", dialog=True)
    find("Image selected")
    restored = state()
    assert restored["cuts"] == "" and restored["overlap"] == 0 and restored["crop"] == [0, 0, 0, 0]

    seed("two-sets")
    before = state()
    open_my_sets()
    click("Rename Reference receipt")
    replace_text("Reference receipt", "Other receipt")
    click("Save", dialog=True)
    find("That name is already in use.")
    assert state()["sets"] == before["sets"]
    click("Cancel", dialog=True)
    click("Delete Reference receipt", scroll="down")
    click("Cancel", dialog=True)
    find("Preview Reference receipt.", prefix=True, scroll="up")
    after = state()
    assert after["sets"] == before["sets"] and after["sourceExists"]
    print("PASS: saved set field restore and cancelled mutations")


def missing_set_regression():
    """Verify that a missing source disables loading without mutating the saved set."""
    seed("missing-set")
    before = state()
    open_my_sets()
    click("Preview Missing receipt.", prefix=True)
    find("The original image was deleted or cannot be accessed. Check the image or update the set.")
    find("Load", enabled=False, dialog=True)
    click("Cancel", dialog=True)
    find("Preview Missing receipt.", prefix=True)
    after = state()
    assert editing(after) == editing(before) and after["sets"] == before["sets"]
    print("PASS: missing saved source prevents load and leaves state intact")


CASES = {
    "editor": editor_regressions,
    "overlay": overlay_regressions,
    "about": about_regression,
    "saved-sets": saved_set_regressions,
    "missing-set": missing_set_regression,
}


def collect_failure(case, directory):
    """Preserve current UI, a screenshot, and foreground evidence without masking the error."""
    try:
        directory.mkdir(parents=True, exist_ok=True)
    except OSError as error:
        print(f"Cannot create failure diagnostics directory: {error}", flush=True)
        return
    try:
        root = hierarchy()
        if root is not None:
            ET.ElementTree(root).write(directory / f"{case}.xml", encoding="utf-8", xml_declaration=True)
    except Exception as error:
        print(f"UI hierarchy collection failed: {error}", flush=True)
    try:
        data = subprocess.check_output(["adb", "-s", SERIAL, "exec-out", "screencap", "-p"], timeout=15)
        (directory / f"{case}.png").write_bytes(data)
    except Exception as error:
        print(f"Screenshot collection failed: {error}", flush=True)
    try:
        (directory / f"{case}.txt").write_text(fixture.foreground_activity(), encoding="utf-8")
    except Exception as error:
        print(f"Foreground collection failed: {error}", flush=True)


def main():
    """Run selected independent scenarios, or every scenario on normal mandatory CI."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--case", choices=CASES, action="append",
                        help="Run only the named scenario; may be repeated. Default: all.")
    parser.add_argument("--list", action="store_true", help="List cases without contacting ADB.")
    args = parser.parse_args()
    if args.list:
        print("\n".join(CASES))
        return
    if not re.fullmatch(r"emulator-\d+", SERIAL) or command("getprop", "ro.kernel.qemu") != "1":
        raise SystemExit("Dedicated emulator required")
    command("run-as", PKG, "pwd")
    command("wm", "size", "1080x2400")
    command("wm", "density", "320")
    command("settings", "put", "system", "accelerometer_rotation", "0")
    command("settings", "put", "system", "user_rotation", "0")
    # Disable OS animation consistently even when running a single case without
    # capture_demo.py. Do not suppress app state transitions or UI assertions.
    for setting in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
        command("settings", "put", "global", setting, "0")
    directory = Path(os.environ.get("RUNNER_TEMP", ".")) / "adb-diagnostics"
    failed = []
    for case in dict.fromkeys(args.case or CASES):
        PROFILE.clear()
        started = time.monotonic()
        print(f"START: {case}", flush=True)
        try:
            CASES[case]()
        except Exception as error:
            traceback.print_exc()
            print(f"FAIL: {case}: {error}", flush=True)
            failed.append(case)
            collect_failure(case, directory)
        finally:
            print(f"TIMING {case}: {time.monotonic()-started:.1f}s; "
                  + ", ".join(f"{key}={count} calls/{elapsed:.1f}s"
                              for key, (count, elapsed) in PROFILE.items()), flush=True)
    if failed:
        raise SystemExit("ADB regression failed: " + ", ".join(failed))


if __name__ == "__main__":
    main()
