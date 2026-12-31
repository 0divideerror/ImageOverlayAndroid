"""Host-only checks for UI geometry, scenario selection and diagnostics."""
import contextlib
import io
from pathlib import Path
import sys
import tempfile
import unittest
from unittest import mock
import xml.etree.ElementTree as ET

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import adb_additional_regression as regression


def tree(xml):
    """Build a synthetic accessibility hierarchy; no device is necessary."""
    return ET.fromstring(xml)


class ScrollGeometryTests(unittest.TestCase):
    """The editor and padded About screen require different safe swipe lanes."""

    def test_about_scroll_uses_the_padded_actual_viewport(self):
        root = tree('<hierarchy><node class="android.widget.ScrollView" scrollable="true" '
                    'resource-id="preview:id/about_scroll" bounds="[36,165][1044,2320]"/></hierarchy>')
        x, y, x2, y2 = regression.scroll_points(root, "down")
        self.assertGreater(x, 36)
        self.assertLess(x, 1044)
        self.assertEqual(x, x2)
        self.assertTrue(165 < y2 < y < 2320)

    def test_editor_scroll_avoids_crop_surface_and_alternates_margin(self):
        root = tree('<hierarchy><node class="android.widget.ScrollView" bounds="[0,48][1080,2352]">'
                    '<node class="android.view.View" bounds="[40,250][1040,950]"/></node></hierarchy>')
        left = regression.scroll_points(root, "up")
        right = regression.scroll_points(root, "down", alternate=True)
        self.assertLess(left[0], 40)
        self.assertGreater(right[0], 1040)
        self.assertLess(left[1], left[3])
        self.assertGreater(right[1], right[3])

    def test_missing_scroll_container_never_causes_blind_swipe(self):
        root = tree('<hierarchy><node class="android.widget.Button" bounds="[20,40][100,200]"/></hierarchy>')
        self.assertIsNone(regression.scroll_points(root, "down"))

    def test_scroll_rechecks_fresh_hierarchy_before_returning_target(self):
        missing = tree('<hierarchy><node class="android.widget.ScrollView" bounds="[0,48][1080,2352]"/></hierarchy>')
        found = tree('<hierarchy><node text="About ImageOverlay" enabled="true" clickable="true" bounds="[40,2000][1040,2100]"/></hierarchy>')
        with mock.patch.object(regression, "hierarchy", side_effect=[missing, found]), \
             mock.patch.object(regression, "command") as command:
            self.assertEqual(regression.find("About ImageOverlay", scroll="down", enabled=True), (40, 2000, 1040, 2100))
        self.assertEqual(command.call_count, 1)
        self.assertEqual(command.call_args.args[:2], ("input", "swipe"))


class DialogTests(unittest.TestCase):
    """Check real Android dialog casing without relaxing normal label assertions."""

    def test_uppercase_button_wins_over_identically_named_title(self):
        root = tree('<hierarchy><node class="android.widget.TextView" text="Update" enabled="true" bounds="[0,0][10,10]"/>'
                    '<node class="android.widget.Button" text="UPDATE" enabled="true" bounds="[10,20][90,40]"/></hierarchy>')
        with mock.patch.object(regression, "hierarchy", return_value=root):
            self.assertEqual(regression.find("Update", enabled=True, dialog=True), (10, 20, 90, 40))
            self.assertEqual(regression.find("Update", enabled=True), (0, 0, 10, 10))

    def test_disabled_load_is_never_tapped(self):
        root = tree('<hierarchy><node class="android.widget.Button" text="LOAD" enabled="false" bounds="[10,20][90,40]"/></hierarchy>')
        with mock.patch.object(regression, "hierarchy", return_value=root), mock.patch.object(regression.time, "sleep"), mock.patch.object(regression, "command") as command:
            self.assertEqual(regression.find("Load", enabled=False, dialog=True), (10, 20, 90, 40))
            with self.assertRaises(AssertionError):
                regression.click("Load", dialog=True)
            command.assert_not_called()


class ScenarioSelectionTests(unittest.TestCase):
    """Fast host tests guarantee list/select/all and failed-case reporting semantics."""

    def invoke(self, args, cases):
        """Drive the real CLI without ADB, using synthetic case functions."""
        with tempfile.TemporaryDirectory() as temp, \
             mock.patch.dict(regression.os.environ, {"RUNNER_TEMP": temp}), \
             mock.patch.object(sys, "argv", ["adb_additional_regression.py", *args]), \
             mock.patch.object(regression, "CASES", cases), \
             mock.patch.object(regression, "command", return_value="1"), \
             mock.patch.object(regression, "collect_failure") as diagnostic, \
             contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            try:
                regression.main()
            except SystemExit as error:
                return error.code, diagnostic.call_count
            return None, diagnostic.call_count

    def test_selected_case_does_not_run_unselected_case(self):
        first, second = mock.Mock(), mock.Mock()
        result, count = self.invoke(["--case", "about"], {"editor": first, "about": second})
        self.assertIsNone(result)
        self.assertEqual(count, 0)
        first.assert_not_called()
        second.assert_called_once()

    def test_all_cases_run_and_any_failure_fails_the_suite(self):
        first = mock.Mock(side_effect=AssertionError("synthetic"))
        second = mock.Mock()
        result, count = self.invoke([], {"editor": first, "about": second})
        self.assertIn("editor", result)
        self.assertEqual(count, 1)
        second.assert_called_once()

    def test_list_has_no_device_side_effects(self):
        with mock.patch.object(sys, "argv", ["adb_additional_regression.py", "--list"]), \
             mock.patch.object(regression, "command") as command, \
             contextlib.redirect_stdout(io.StringIO()) as output:
            regression.main()
        command.assert_not_called()
        self.assertIn("about", output.getvalue().splitlines())


if __name__ == "__main__":
    unittest.main()
