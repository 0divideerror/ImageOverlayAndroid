"""Check that overlapping emulator startup never bypasses the APK producer."""
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from wait_for_ui_apks import ready

SUCCESS = dict(name="ui-driver", run_id=123, status="completed", conclusion="success")


class ApkBarrierTests(unittest.TestCase):
    """Cover workflow synchronization without calling GitHub."""

    def test_only_current_run_completed_driver_releases_device(self):
        self.assertTrue(ready([SUCCESS], 123))
        self.assertFalse(ready([dict(SUCCESS, name="build")], 123))
        self.assertFalse(ready([dict(SUCCESS, status="in_progress", conclusion=None)], 123))
        self.assertFalse(ready([], 123))

    def test_skipped_cancelled_or_failed_producer_stops_wait(self):
        for result in ("skipped", "cancelled", "failure", "timed_out", None):
            with self.subTest(result=result), self.assertRaises(RuntimeError):
                ready([dict(SUCCESS, conclusion=result)], 123)

    def test_ambiguous_or_cross_run_success_is_rejected(self):
        with self.assertRaises(RuntimeError):
            ready([SUCCESS, SUCCESS], 123)
        with self.assertRaises(RuntimeError):
            ready([SUCCESS], 456)

    def test_boot_precedes_barrier_and_both_downloads_follow_it(self):
        workflow = (Path(__file__).resolve().parents[2] / ".github/workflows/android.yml").read_text()
        matrix = workflow.split("  adb-shards:\n")[1].split("  adb-regression:\n")[0]
        self.assertIn("    needs: ci-plan\n", matrix)
        before, after = matrix.split("python3 scripts/wait_for_ui_apks.py")
        self.assertIn("uses: ./.github/actions/android-emulator", before)
        self.assertNotIn("download-artifact", before)
        self.assertEqual(after.count("actions/download-artifact"), 2)
        self.assertIn('check "$ADB_REQUIRED" "$DRIVER_RESULT"', workflow)
