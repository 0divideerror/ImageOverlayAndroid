"""Exercise clean snapshot lifecycle without needing Android SDK or a VM."""
import os
from pathlib import Path
import signal
import subprocess
import tempfile
import time
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "start_ci_emulator.sh"

# Synthetic programs are intentionally limited to this disposable test directory.
AVDMANAGER = """#!/usr/bin/env python3
import os
from pathlib import Path
import sys
Path(os.environ["RUNNER_TEMP"], "image-package").write_text(sys.argv[sys.argv.index("-k") + 1])
avd = Path(os.environ["ANDROID_AVD_HOME"]) / "imageoverlay-ci.avd"
avd.mkdir(parents=True, exist_ok=True)
(avd / "config.ini").touch()
print("created")
"""

EMULATOR = """#!/usr/bin/env python3
import os
from pathlib import Path
import signal
import sys
import time
root = Path(os.environ["RUNNER_TEMP"])
if "-list-avds" in sys.argv:
    print("imageoverlay-ci")
    sys.exit(0)
mode = ("seed" if "-no-snapshot-load" in sys.argv else
        "quick" if "-no-snapshot-save" in sys.argv else "cold")
with (root / "modes").open("a") as stream:
    print(mode, file=stream)
if mode == "quick" and os.environ.get("FAIL_QUICK") == "1":
    sys.exit(1)
pidfile = root / "fake-emulator.pid"
def finish(*_):
    if mode == "seed":
        snapshot = Path(os.environ["ANDROID_AVD_HOME"]) / "imageoverlay-ci.avd/snapshots/default_boot"
        snapshot.mkdir(parents=True)
    pidfile.unlink(missing_ok=True)
    sys.exit(0)
signal.signal(signal.SIGTERM, finish)
pidfile.write_text(str(os.getpid()))
while True:
    time.sleep(1)
"""

ADB = """#!/usr/bin/env python3
import os
from pathlib import Path
import signal
import sys
pidfile = Path(os.environ["RUNNER_TEMP"]) / "fake-emulator.pid"
if "start-server" in sys.argv:
    sys.exit(0)
if not pidfile.exists():
    sys.exit(1)
if "kill" in sys.argv:
    os.kill(int(pidfile.read_text()), signal.SIGTERM)
elif "getprop" in sys.argv:
    print(1)
elif "pm" in sys.argv:
    print("package:/system/framework/framework-res.apk")
"""


@unittest.skipUnless(os.name == "posix", "CI emulator startup requires bash/Linux")
class EmulatorCacheTests(unittest.TestCase):
    """Use fake executables so no real emulator, ADB server or SDK is contacted."""

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.sdk = self.root / "sdk"
        self.avd_home = self.root / "imageoverlay-android/avd"
        self.marker = self.avd_home / ".clean-quick-boot"
        self.output = self.root / "output"
        self.env = dict(os.environ, RUNNER_TEMP=str(self.root),
                        ANDROID_HOME=str(self.sdk), GITHUB_OUTPUT=str(self.output))
        for name, content in (("cmdline-tools/latest/bin/avdmanager", AVDMANAGER),
                              ("emulator/emulator", EMULATOR),
                              ("platform-tools/adb", ADB)):
            path = self.sdk / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content)
            path.chmod(0o755)
        self.addCleanup(self.stop_fake)

    def stop_fake(self):
        """Stop only the process created by this fixture before removing its directory."""
        pidfile = self.root / "fake-emulator.pid"
        if pidfile.exists():
            try:
                os.kill(int(pidfile.read_text()), signal.SIGTERM)
            except ProcessLookupError:
                return
            for _ in range(30):
                if not pidfile.exists():
                    return
                time.sleep(0.1)

    def invoke(self, mode, **env):
        """Run the actual script with fake SDK binaries and bounded subprocess timing."""
        result = subprocess.run(["bash", str(SCRIPT), mode], env=dict(self.env, **env),
                                capture_output=True, text=True, timeout=25)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def seed_cache(self):
        """Construct the minimal on-disk state of a successfully restored clean AVD."""
        avd = self.avd_home / "imageoverlay-ci.avd"
        (avd / "snapshots/default_boot").mkdir(parents=True)
        (avd / "config.ini").touch()
        self.marker.touch()

    def modes(self):
        """Return the actual recorded emulator launch modes."""
        return (self.root / "modes").read_text().splitlines()

    def test_required_shards_create_the_standard_api_35_avd(self):
        self.invoke("run", CI_IMAGE_TAG="default")
        self.assertEqual((self.root / "image-package").read_text(), "system-images;android-35;default;x86_64")

    def test_unknown_image_is_rejected_before_starting_the_emulator(self):
        result = subprocess.run(["bash", str(SCRIPT), "run"],
                                env=dict(self.env, CI_IMAGE_TAG="../invalid"), timeout=5)
        self.assertEqual(result.returncode, 2)
        self.assertFalse((self.root / "image-package").exists())

    def test_seed_stops_before_marking_snapshot_cacheable(self):
        """The seed publishes ready only after a clean snapshot has been written."""
        self.invoke("seed", CI_IMAGE_TAG="")
        self.assertEqual((self.root / "image-package").read_text(),
                         "system-images;android-35;google_apis;x86_64")
        self.assertTrue(self.marker.is_file())
        self.assertIn("ready=true", self.output.read_text())
        self.assertFalse((self.root / "fake-emulator.pid").exists())
        self.assertEqual(self.modes(), ["seed"])

    def test_clean_cache_uses_quick_boot_without_overwriting_snapshot(self):
        """A valid cache uses read-only Quick Boot and does not create a fresh AVD."""
        self.seed_cache()
        self.invoke("run")
        self.assertTrue(self.marker.is_file())
        self.assertEqual(self.modes(), ["quick"])

    def test_failed_quick_boot_discards_cache_and_cold_boots(self):
        """A failed cached boot cannot keep its previous state during the retry."""
        self.seed_cache()
        self.invoke("run", FAIL_QUICK="1")
        self.assertFalse(self.marker.exists())
        self.assertEqual(self.modes(), ["quick", "cold"])
        self.assertTrue((self.root / "emulator-quick-failed.log").is_file())

    def test_incomplete_snapshot_is_discarded(self):
        """A marker alone is insufficient to restore an AVD."""
        self.avd_home.mkdir(parents=True)
        self.marker.touch()
        self.invoke("run")
        self.assertFalse(self.marker.exists())
        self.assertEqual(self.modes(), ["cold"])
