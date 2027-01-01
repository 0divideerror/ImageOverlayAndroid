"""Benchmark two drivers on the same synthetic save/clear/restore journey."""
import json
import os
from pathlib import Path
import re
import statistics
import sys
import subprocess
import time
import traceback

import adb_additional_regression as adb

ROOT = Path(__file__).resolve().parents[1]
TEST = "io.github.zerodivideerror.imageoverlay.SavedSetPilot#savedSetRestoresClearedEdit"
RUNNER = adb.PKG + ".test/androidx.test.runner.AndroidJUnitRunner"


def baseline():
    """Use the existing XML-based driver and equivalent UI checks on the same screen."""
    adb.fixture.launch_editor()
    adb.find("Image selected")
    adb.click("My sets")
    adb.click("Save current set")
    for _ in range(5):
        root = adb.hierarchy()
        if root is not None and any(
                n.get("class") == "android.widget.EditText" and n.get("focused") == "true"
                for n in root.iter("node")):
            break
    else:
        raise AssertionError("Name field did not receive focus")
    adb.command("input", "text", "pilot")
    adb.find("pilot")
    adb.click("Save", dialog=True)
    adb.find("Preview pilot.", prefix=True)
    adb.click("Back")
    adb.click("Clear selection")
    adb.find("Tap to select an image")
    adb.click("My sets")
    adb.find("Save current set", enabled=False)
    adb.click("Preview pilot.", prefix=True)
    adb.find("Restore the saved image, crop and page layout.")
    adb.click("Load", dialog=True)
    adb.find("Image selected")


def require_success(output):
    """Instrumentation can report failed or missing tests even with shell exit status zero."""
    if (not re.search(r"(?m)^OK \(1 test\)\s*$", output)
            or not re.search(r"(?m)^INSTRUMENTATION_CODE: -1\s*$", output)
            or any(marker in output for marker in ("FAILURES!!!", "INSTRUMENTATION_FAILED", "Process crashed"))):
        raise AssertionError("Expected one successful instrumentation test")


def android_x():
    """Include instrumentation process startup and shutdown in the device run time."""
    result = subprocess.run(["adb", "-s", adb.SERIAL, "shell", "am", "instrument", "-w", "-r",
                             "-e", "class", TEST, RUNNER], text=True, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT, timeout=150)
    print(result.stdout, flush=True)
    result.check_returncode()
    require_success(result.stdout)


def validate(before, after):
    """Require both the named set and the restored edit to match the source exactly."""
    if (not before["uri"] or before["sets"] or len(after["sets"]) != 1
            or before["crop"] != [.1, .2, 0, 0] or before["cuts"] != "0.5"
            or before["overlap"] != 20 or before["index"] != 0):
        raise AssertionError("Expected a fresh image and exactly one saved set")
    saved = adb.named(after, "pilot")
    if not adb.editing(before) == adb.editing(saved) == adb.editing(after):
        raise AssertionError(f"Edit mismatch: {before!r}, {after!r}")
    if not after["sourceExists"] or after["running"]:
        raise AssertionError("Source missing or overlay unexpectedly running")


def main():
    """Balance order across two paired trials and fail on any error without dropping samples."""
    if not re.fullmatch(r"emulator-\d+", adb.SERIAL) or adb.command("getprop", "ro.kernel.qemu") != "1":
        raise SystemExit("Disposable emulator required")
    adb.command("run-as", adb.PKG, "pwd")
    adb.command("wm", "size", "1080x2400")
    adb.command("wm", "density", "320")
    for key in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
        adb.command("settings", "put", "global", key, "0")
    out = Path(os.environ["RUNNER_TEMP"]) / "pilot"
    out.mkdir(exist_ok=True)
    rows = []
    for i, driver in enumerate((android_x, baseline, baseline, android_x), 1):
        label = driver.__name__
        row = dict(driver=label, trial=i, passed=False)
        try:
            subprocess.run([sys.executable, str(ROOT / "e2e/fixture.py"), "--scenario", "edited"],
                           check=True, timeout=90)
            before = adb.state()
            start = time.monotonic()
            driver()
            row["seconds"] = round(time.monotonic()-start, 3)
            after = adb.wait_state("restore persisted", lambda s: len(s["sets"]) == 1
                                   and adb.editing(s) == adb.editing(before))
            validate(before, after)
            row["passed"] = True
        except Exception as error:
            row["error"] = str(error)
            traceback.print_exc()
            adb.collect_failure(f"{i}-{label}", out)
        rows.append(row)
        print(json.dumps(row), flush=True)
        (out / "results.json").write_text(json.dumps(rows, indent=2))
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as report:
        print("### Saved set pilot (seconds, including launch, excluding seed and disk validation)", file=report)
        medians = {}
        for label in ("android_x", "baseline"):
            times = [r["seconds"] for r in rows if r["driver"] == label and r["passed"]]
            median = statistics.median(times) if len(times) == 2 else "incomplete"
            medians[label] = median
            print(f"- {label} — {len(times)}/2 passed, samples {times}, median {median}", file=report)
        if all(r["passed"] for r in rows) and medians["baseline"] > 0:
            reduction = 100 * (1 - medians["android_x"] / medians["baseline"])
            print(f"Median wall time reduction vs ADB: {reduction:.1f}%", file=report)
    if not all(r["passed"] for r in rows):
        raise SystemExit("Pilot failed. See results.json and diagnostics.")


if __name__ == "__main__":
    main()
