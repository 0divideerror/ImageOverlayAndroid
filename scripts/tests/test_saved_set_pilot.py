"""Host-side checks for benchmark validity, independent of Android."""
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from saved_set_pilot import require_success, validate


class PilotResults(unittest.TestCase):
    """Only a completed, single test with faithful persistent state is a valid sample."""

    def test_one_successful_test_is_accepted(self):
        require_success("Time: 1.5\n\nOK (1 test)\n\nINSTRUMENTATION_CODE: -1\n")

    def test_missing_failed_and_crashed_tests_are_rejected(self):
        for output in ("", "OK (0 tests)\nINSTRUMENTATION_CODE: -1", "OK (1 test)",
                       "FAILURES!!!\nINSTRUMENTATION_CODE: -1", "Process crashed"):
            with self.subTest(output=output), self.assertRaises(AssertionError):
                require_success(output)

    def test_restoration_requires_matching_saved_and_current_edits(self):
        edit = dict(uri="file:///fixture.png", crop=[.1, .2, 0, 0], cuts="0.5", index=0, overlap=20)
        before = dict(edit, sets=[])
        saved = dict(edit, name="pilot")
        after = dict(edit, sets=[saved], running=False, sourceExists=True)
        validate(before, after)
        with self.assertRaises(AssertionError):
            validate(dict(before, overlap=0), dict(after, overlap=0, sets=[dict(saved, overlap=0)]))
        for difference in (dict(sets=[]), dict(sets=[dict(saved, cuts="")]), dict(overlap=0),
                           dict(sourceExists=False), dict(running=True)):
            with self.subTest(difference=difference), self.assertRaises(AssertionError):
                validate(before, dict(after, **difference))
