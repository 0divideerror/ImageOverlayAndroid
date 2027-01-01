"""Check system-image placement without real mounts or SDK files."""
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "prepare_ci_image.sh"


class ImageStorageTests(unittest.TestCase):
    """Ensure cache restore can fall back to disk on constrained runners."""

    def prepare(self, gib, existing=False, mount_status=0, cached=False, aosp=False):
        """Run only the selection logic with a mock privileged command."""
        with tempfile.TemporaryDirectory() as sdk:
            target = Path(sdk) / "system-images/android-35/google_apis"
            if existing:
                target.mkdir(parents=True)
                (target / "installed").touch()
            result = subprocess.run(["bash", "-c", """
                source "$1"
                sudo() { echo "mount request: $*"; return "$status"; }
                status=$4
                SDK_CACHE_HIT=$5
                IMAGE_CACHE_HIT=$6
                CI_IMAGE_TAG=google_apis
                if [[ "$6" == true ]]; then CI_IMAGE_TAG=default; fi
                prepare_image "$2" "$3"
            """, "test", str(SCRIPT), sdk, str(gib * 1024 * 1024), str(mount_status), str(cached).lower(), str(aosp).lower()],
                check=True, capture_output=True, text=True)
            if existing:
                self.assertTrue((target / "installed").exists())
            return result.stdout

    def test_slow_dependency_cache_switches_to_sdkmanager(self):
        for duration, expected in ((1, "false"), (9, "false"), (10, "true"), (19, "true")):
            with self.subTest(duration=duration), tempfile.TemporaryDirectory() as temp:
                output = Path(temp) / "env"
                subprocess.run(["bash", "-c", 'source "$1"; GITHUB_ENV=$2 check_cache 100 "$3"',
                                "test", str(SCRIPT), str(output), str(100 + duration)],
                               capture_output=True, check=True)
                self.assertEqual(output.read_text().strip(), "CI_SKIP_SDK_CACHE=" + expected)

    def test_low_memory_keeps_disk(self):
        self.assertNotIn("mount request", self.prepare(8))

    def test_small_runner_can_stage_only_the_cached_emulator(self):
        log = self.prepare(7, cached=True)
        self.assertIn("size=2G,nodev,nosuid", log)
        self.assertIn("/emulator", log)
        self.assertNotIn("system-images", log)
        self.assertNotIn("mount request", self.prepare(5, cached=True))

    def test_cached_standard_image_takes_priority_over_emulator_on_standard_hosts(self):
        log = self.prepare(7, cached=True, aosp=True)
        self.assertIn("size=2560M", log)
        self.assertIn("/system-images/android-35/default", log)
        self.assertNotIn("mount request", self.prepare(6, aosp=True))

    def test_existing_sdk_directory_is_never_hidden(self):
        self.assertNotIn("mount request", self.prepare(16, existing=True))

    def test_memory_filesystem_is_capped_and_scoped_to_the_image(self):
        log = self.prepare(16)
        self.assertIn("size=8G,nodev,nosuid", log)
        self.assertIn("/system-images/android-35/google_apis", log)

    def test_unavailable_mount_leaves_a_usable_disk_path(self):
        self.assertIn("Using disk:", self.prepare(16, mount_status=1))
