#!/usr/bin/env python3
"""Mandatory ADB assertions previously covered only by the optional locator suite."""
import json
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

# Use the same synthetic fixtures and persisted-state decoder as the optional
# locator tests. The change policy treats this shared fixture as a full CI input.
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "e2e"))
import fixture

PKG = fixture.PKG
SERIAL = fixture.SERIAL


def command(*args):
    return fixture.adb("shell", *args)


def seed(scenario="default"):
    """Reset the disposable preview package before each independent scenario."""
    subprocess.run([sys.executable, fixture.__file__, "--scenario", scenario], check=True)
    fixture.launch_editor()


def state():
    """Read independent on-device preference and service evidence."""
    return json.loads(subprocess.check_output(
        [sys.executable, fixture.__file__, "--state"], text=True, timeout=60))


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
    """Require fresh UI data; a previous XML dump is never accepted."""
    path = "/sdcard/extra-regression.xml"
    command("rm", "-f", path)
    try:
        command("uiautomator", "dump", path)
        return ET.fromstring(command("cat", path))
    except (subprocess.CalledProcessError, subprocess.TimeoutExpired, ET.ParseError):
        return None


def find(label, *, prefix=False, enabled=None, scroll=None, package=None):
    """Poll for a visible fresh node; optionally scroll along the outer margin."""
    for _ in range(8):
        root = hierarchy()
        if root is not None:
            matches = []
            for node in root.iter("node"):
                values = (node.get("text", ""), node.get("content-desc", ""))
                if not any(x.startswith(label) if prefix else x == label for x in values):
                    continue
                if enabled is not None and (node.get("enabled") == "true") != enabled:
                    continue
                if package and package not in node.get("package", ""):
                    continue
                coords = tuple(map(int, re.findall(r"\d+", node.get("bounds", ""))))
                if len(coords) == 4 and coords[2] > coords[0] and coords[3] > coords[1]:
                    matches.append((node.get("clickable") == "true", coords))
            if matches:
                return max(matches, key=lambda match: match[0])[1]
        if scroll == "down":
            command("input", "swipe", "22", "1900", "22", "600", "400")
        elif scroll == "up":
            command("input", "swipe", "22", "600", "22", "1900", "400")
        else:
            time.sleep(.25)
    raise AssertionError(f"Visible UI not found: {label!r} (enabled={enabled})")


def click(label, *, prefix=False, scroll=None):
    l, t, r, b = find(label, prefix=prefix, enabled=True, scroll=scroll)
    command("input", "tap", str((l+r)//2), str((t+b)//2))


def back():
    command("input", "keyevent", "KEYCODE_BACK")


def replace_text(previous, value):
    """Replace the focused dialog text by real key input, and verify it."""
    find(previous)
    command("input", "keyevent", "KEYCODE_MOVE_END")
    command("input", "keyevent", *["KEYCODE_DEL"] * len(previous))
    command("input", "text", value.replace(" ", "%s"))
    find(value)


def cancel_picker():
    """Wait for a real interactive DocumentsUI hierarchy before sending Back."""
    wait_state("document picker opened", lambda s: "documentsui" in s["foreground"].lower())
    for _ in range(20):
        root = hierarchy()
        if root is not None and any("documentsui" in n.get("package", "").lower()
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
    click("Change image")
    find("Image actions")
    click("Change image")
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
    click("Increase page count")
    find("3 pages")
    wait_state("page count increases", lambda s: len(s["cuts"].split(",")) == 2
               and s["index"] == 0 and s["overlap"] == 20)
    click("Decrease page count")
    find("2 pages")
    wait_state("page count decreases", lambda s: s["cuts"] == "0.5" and s["sourceExists"])
    print("PASS: existing image picker cancellation, transient zoom, crop and page reset")


def overlay_regressions():
    """OVL-01/02/05/06: explicit service and permission behavior, touch-through persistence."""
    seed()
    find("Image selected")
    initial = state()
    assert initial["opacity"] == 1 and not initial["touchThrough"] and not initial["running"]
    click("Show overlay")
    wait_state("overlay starts", lambda s: s["running"])
    find("Overlay is visible")
    click("Stop overlay")
    wait_state("overlay stops", lambda s: not s["running"])
    fixture.launch_editor()
    find("Image selected")
    assert not state()["running"] and state()["uri"] == initial["uri"]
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


def about_regression():
    """LOC-02 and INFO-01/02: both languages, restart, offline About, persistent edits."""
    seed()
    find("Image selected")
    initial = state()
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
    find("画像を変更")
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


def saved_set_regressions():
    """IMG-04/SET-01..08: restore exact fields, cancel mutations, reject invalid loads."""
    seed("saved")
    find("Image selected")
    initial = state()
    original = named(initial, "Reference receipt")
    click("Clear selection")
    find("Tap to select an image")
    cleared = wait_state("selection cleared", lambda s: s["uri"] is None and not s["running"] and s["sourceExists"])
    assert cleared["sets"] == initial["sets"]
    click("My sets")
    find("Save current set", enabled=False)
    click("Preview Reference receipt.", prefix=True)
    find("Restore the saved image, crop and page layout.")
    click("Load")
    restored = wait_state("saved fields restored", lambda s: editing(s) == editing(original))
    assert restored["sets"] == initial["sets"] and not restored["running"]

    seed("saved")
    old = named(state(), "Reference receipt")
    click("My sets")
    click("Update Reference receipt")
    click("Cancel")
    assert named(state(), "Reference receipt") == old
    click("Update Reference receipt")
    click("Update")
    wait_state("confirmed update changes edits and timestamp",
               lambda s: any(v["name"] == old["name"] and v["cuts"] == ""
                             and v["timestamp"] > old["timestamp"] for v in s["sets"]))
    click("Preview Reference receipt.", prefix=True)
    find("Restore the saved image, crop and page layout.")
    click("Load")
    find("Image selected")
    restored = state()
    assert restored["cuts"] == "" and restored["overlap"] == 0 and restored["crop"] == [0, 0, 0, 0]

    seed("missing-set")
    before = state()
    click("My sets")
    click("Preview Missing receipt.", prefix=True)
    find("The original image was deleted or cannot be accessed. Check the image or update the set.")
    find("Load", enabled=False)
    click("Cancel")
    find("Preview Missing receipt.", prefix=True)
    after = state()
    assert editing(after) == editing(before) and after["sets"] == before["sets"]

    seed("two-sets")
    before = state()
    click("My sets")
    click("Rename Reference receipt")
    replace_text("Reference receipt", "Other receipt")
    click("Save")
    find("That name is already in use.")
    assert state()["sets"] == before["sets"]
    click("Cancel")
    click("Delete Reference receipt", scroll="down")
    click("Cancel")
    find("Preview Reference receipt.", prefix=True, scroll="up")
    after = state()
    assert after["sets"] == before["sets"] and after["sourceExists"]
    print("PASS: saved set field restore and cancelled/invalid mutations")


def main():
    """No physical device or release app is ever modified by these tests."""
    if not re.fullmatch(r"emulator-\d+", SERIAL) or command("getprop", "ro.kernel.qemu") != "1":
        raise SystemExit("Dedicated emulator required")
    command("run-as", PKG, "pwd")
    command("wm", "size", "1080x2400")
    command("wm", "density", "320")
    for test in (editor_regressions, overlay_regressions, about_regression, saved_set_regressions):
        started = time.monotonic()
        test()
        print(f"{test.__name__}: {time.monotonic()-started:.1f}s", flush=True)


if __name__ == "__main__":
    main()
