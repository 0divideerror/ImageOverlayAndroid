"""One AndroidX instrumentation session per disposable emulator, shared by both host suites."""
import contextlib
import json
import os
from pathlib import Path
import re
import secrets
import socket
import subprocess
import time


def active():
    """Standalone scripts retain their original device requirements."""
    return "UI_SESSION_PORT" in os.environ


def request(op, **fields):
    """Send one read-only query. A disconnected driver must fail the shard."""
    with socket.create_connection(("127.0.0.1", int(os.environ["UI_SESSION_PORT"])), timeout=20) as sock:
        sock.sendall(json.dumps(dict(op=op, **fields)).encode() + b"\n")
        with sock.makefile("rb") as stream:
            return json.loads(stream.readline())


def find(attr, value, timeout=10000, **filters):
    """Keep explicit false constraints while omitting unspecified values."""
    fields = {key: val for key, val in filters.items() if val is not None}
    rect = request("find", attr=attr, value=value, timeout=timeout, **fields).get("bounds")
    if rect is None:
        return None
    if len(rect) != 4 or rect[0] >= rect[2] or rect[1] >= rect[3]:
        raise ValueError(f"Invalid visible bounds: {rect}")
    return tuple(rect)


PICKERS = ("documentsui", "photopicker", "providers.media")


def is_picker(value):
    """Match system image picker windows."""
    return any(package in value.lower() for package in PICKERS)


def picker_ready():
    """Require an interactive system picker control before sending Back."""
    return any(find("picker", "", timeout=500, package=p, enabled=True, clickable=True) is not None for p in PICKERS)


@contextlib.contextmanager
def session():
    """Start instrumentation outside the preview process and require clean JUnit completion."""
    serial = os.environ["ANDROID_SERIAL"]
    adb = ["adb", "-s", serial]
    if not re.fullmatch(r"emulator-\d+", serial) or subprocess.check_output(
            [*adb, "shell", "getprop", "ro.kernel.qemu"], timeout=10).strip() != b"1":
        raise RuntimeError("Disposable Android emulator required")
    name = "overlay_" + secrets.token_hex(16)
    port = subprocess.check_output([*adb, "forward", "tcp:0", "localabstract:" + name],
                                   timeout=10, text=True).strip()
    log = Path(os.environ["RUNNER_TEMP"]) / "adb-diagnostics" / "instrumentation.txt"
    log.parent.mkdir(exist_ok=True)
    os.environ["UI_SESSION_PORT"] = port
    try:
        with log.open("w") as output, subprocess.Popen(
                [*adb, "shell", "am", "instrument", "-w", "-r", "-e", "socketName", name,
                 "ci.driver.test/androidx.test.runner.AndroidJUnitRunner"],
                stdout=output, stderr=subprocess.STDOUT) as proc:
            try:
                deadline = time.monotonic() + 60
                while proc.poll() is None and time.monotonic() < deadline:
                    try:
                        if request("ready").get("ready"):
                            break
                    except (OSError, json.JSONDecodeError):
                        pass
                    time.sleep(.3)
                else:
                    raise RuntimeError("AndroidX driver did not start")
                print("AndroidX UI Automator ready", flush=True)
                yield
                request("stop")
                result = proc.wait(timeout=30)
                report = log.read_text()
                if result or not re.search(r"(?m)^OK \(1 test\)\s*$", report) or not re.search(
                        r"(?m)^INSTRUMENTATION_CODE: -1\s*$", report):
                    raise RuntimeError("Incomplete AndroidX session")
            finally:
                if proc.poll() is None:
                    proc.kill()
                    subprocess.run([*adb, "shell", "am", "force-stop", "ci.driver"], timeout=10)
    finally:
        os.environ.pop("UI_SESSION_PORT", None)
        subprocess.run([*adb, "forward", "--remove", "tcp:" + port], timeout=10)
        if log.exists():
            print(log.read_text()[-4000:], flush=True)
