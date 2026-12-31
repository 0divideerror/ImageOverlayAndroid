"""Verify mandatory ADB partition completeness and fail-closed merge requirements."""
from collections import Counter
import contextlib
import io
from pathlib import Path
import sys
import types
import unittest
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from adb_shards import SHARDS, commands, required_shard_jobs, run_shard
from capture_demo import LEGACY_CASES, main as legacy_main
from adb_additional_regression import CASES
from ci_changes import FULL, required_jobs


class ShardPolicyTests(unittest.TestCase):
    """A skipped/missing scenario or shard must never become a valid test plan."""

    def test_all_legacy_and_additional_groups_are_assigned_exactly_once(self):
        self.assertEqual(Counter(case for shard in SHARDS.values() for case in shard["legacy"]),
                         Counter({case: 1 for case in LEGACY_CASES}))
        self.assertEqual(Counter(case for shard in SHARDS.values() for case in shard["additional"]),
                         Counter({case: 1 for case in CASES}))

    def test_workflow_job_names_match_trusted_required_jobs(self):
        workflow = (Path(__file__).resolve().parents[2] / ".github/workflows/android.yml").read_text()
        self.assertIn("name: adb-shard / ${{ matrix.shard }}", workflow)
        self.assertIn("shard: [" + ", ".join(SHARDS) + "]", workflow)
        self.assertTrue(required_shard_jobs() <= required_jobs(FULL))
        self.assertFalse(required_shard_jobs() & required_jobs(set()))
        self.assertIn("adb-regression", required_jobs(FULL))

    def test_shard_passes_explicit_cases_and_never_repeats_all_tests(self):
        for shard, groups in SHARDS.items():
            planned = list(commands(shard))
            self.assertTrue(planned)
            for args in planned:
                self.assertIn("--case", args)
                key = "legacy" if args[2].endswith("capture_demo.py") else "additional"
                selected = [args[i+1] for i, value in enumerate(args) if value == "--case"]
                self.assertEqual(selected, list(groups[key]))

    def test_failed_first_suite_does_not_skip_other_suite_or_report_success(self):
        with mock.patch("adb_shards.subprocess.run", side_effect=[
            mock.Mock(returncode=1), mock.Mock(returncode=0)
        ]) as run:
            with self.assertRaises(SystemExit):
                run_shard("editor")
            self.assertEqual(run.call_count, 2)

    def invoke_legacy(self, args, cases):
        """Simulate the CLI and verify case selection independently of Android and Pillow."""
        fake_pillow = types.SimpleNamespace(Image=mock.Mock(), ImageDraw=mock.Mock(), ImageFont=mock.Mock())
        with mock.patch.dict(sys.modules, {"PIL": fake_pillow}), \
             mock.patch.object(sys, "argv", ["capture_demo.py", "--e2e-only", *args]), \
             mock.patch("capture_demo.LEGACY_CASES", cases), \
             mock.patch("capture_demo.prepare_device"), \
             mock.patch("capture_demo.collect_failure") as diagnostic, \
             contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            try:
                legacy_main()
            except SystemExit as error:
                return error.code, diagnostic.call_count
            return None, diagnostic.call_count

    def test_legacy_selection_runs_only_the_requested_group(self):
        first, second = mock.Mock(), mock.Mock()
        result, count = self.invoke_legacy(["--case", "saved-sets"], {"rotation": first, "saved-sets": second})
        self.assertIsNone(result)
        self.assertEqual(count, 0)
        first.assert_not_called()
        second.assert_called_once()

    def test_legacy_default_runs_all_and_reports_failure(self):
        first, second = mock.Mock(side_effect=AssertionError("fixture")), mock.Mock()
        result, count = self.invoke_legacy([], {"rotation": first, "saved-sets": second})
        self.assertIn("rotation", result)
        self.assertEqual(count, 1)
        second.assert_called_once()

    def test_legacy_list_requires_neither_adb_nor_pillow(self):
        with mock.patch.object(sys, "argv", ["capture_demo.py", "--list"]), \
             mock.patch("capture_demo.prepare_device") as prepare, \
             contextlib.redirect_stdout(io.StringIO()) as out:
            legacy_main()
        self.assertEqual(out.getvalue().split(), list(LEGACY_CASES))
        prepare.assert_not_called()


if __name__ == "__main__":
    unittest.main()
