"""Reset only the debug package on a dedicated emulator and seed a synthetic image."""
import os
import re
import struct
import sys
import subprocess
import zlib

PKG = "io.github.zerodivideerror.imageoverlay.preview"
SERIAL = os.environ.get("ANDROID_SERIAL", "emulator-5554")


def adb(*args, data=None):
    """Run ADB against the explicitly selected emulator with a bounded timeout."""
    return subprocess.check_output(
        ["adb", "-s", SERIAL, *args], input=data, timeout=30
    ).decode().strip()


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


def main():
    """Validate the target emulator and preview package; optionally reset and seed synthetic data."""
    if not re.fullmatch(r"emulator-\d+", SERIAL) or adb("shell", "getprop", "ro.kernel.qemu") != "1":
        raise SystemExit("Refusing to reset anything except a dedicated Android emulator")
    # run-as must succeed before any reset: never touch the release application.
    adb("shell", "run-as", PKG, "pwd")
    if "--check" in sys.argv:
        return
    if adb("shell", "pm", "clear", PKG) != "Success":
        raise RuntimeError("Could not clear preview app")
    adb("shell", "appops", "set", PKG, "SYSTEM_ALERT_WINDOW", "allow")
    adb("shell", "run-as", PKG, "mkdir", "-p", "files", "shared_prefs")
    path = adb("shell", "run-as", PKG, "pwd")
    for name, data in (
        ("files/fixture.png", image()),
        ("shared_prefs/app_settings.xml", b'<map><string name="language">en</string></map>'),
        ("shared_prefs/overlay.xml", f'<map><string name="uri">file://{path}/files/fixture.png</string><float name="opacity" value="1.0"/></map>'.encode()),
    ):
        adb("shell", f"run-as {PKG} sh -c 'cat > {name}'", data=data)


if __name__ == "__main__":
    main()
