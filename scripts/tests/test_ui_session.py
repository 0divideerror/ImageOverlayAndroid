"""Check the host/AndroidX boundary without an SDK or a connected device."""
import os
from pathlib import Path
import sys
import unittest
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import adb_additional_regression as extra
import capture_demo as legacy
from ci_changes import required_jobs
import ui_session as ui


@mock.patch.dict(os.environ, {"UI_SESSION_PORT": "12345"})
class SessionTests(unittest.TestCase):
    """Both required suites must honor selectors and propagate driver errors."""

    def test_disabled_toggle_retains_its_identifier_and_false_constraint(self):
        with mock.patch.object(ui, "request", return_value={"bounds": [1, 2, 3, 4]}) as query:
            self.assertEqual(legacy.toggle_bounds("top", "表示", False), (1, 2, 3, 4))
            query.assert_called_once_with("find", attr="text", value="表示", timeout=5000,
                                          toggle="top", enabled=False)

    def test_focused_editor_does_not_imply_disabled(self):
        with mock.patch.object(ui, "request", return_value={"bounds": [1, 2, 3, 4]}) as query:
            legacy.bounds("text", "pilot", focused=True)
            self.assertTrue(query.call_args.kwargs["focused"])
            self.assertNotIn("enabled", query.call_args.kwargs)

    def test_dialog_search_uses_only_active_window_results(self):
        with mock.patch.object(ui, "request", return_value={"bounds": [1, 2, 3, 4]}) as query:
            self.assertEqual(extra.find("Load", dialog=True, enabled=False), (1, 2, 3, 4))
            query.assert_called_once_with("find", attr="label", value="Load", timeout=1200,
                                          prefix=False, enabled=False, dialog=True)

    def test_control_behind_home_button_scrolls_before_tapping(self):
        xml = '<hierarchy><node class="android.widget.ScrollView" bounds="[0,48][1080,1920]"/></hierarchy>'
        with mock.patch.object(ui, "request", side_effect=[{"bounds": [50, 1820, 1030, 1910]},
                                                          {"xml": xml}, {"bounds": [50, 800, 1030, 900]}]), \
             mock.patch.object(extra, "command", return_value="Physical size: 320x640\nOverride size: 1080x1920") as cmd:
            extra.click("Touch through", scroll="down")
            self.assertEqual(cmd.call_args_list[1].args[:2], ("input", "swipe"))
            self.assertEqual(cmd.call_args_list[2].args, ("input", "tap", "540", "850"))

    def test_other_windows_cannot_satisfy_scroll_target(self):
        xml = '<hierarchy><node class="android.widget.ScrollView" bounds="[0,0][500,800]"/>' \
              '<node text="About" bounds="[1,2][3,4]"/></hierarchy>'
        with mock.patch.object(ui, "request", side_effect=[{}, {"xml": xml},
                                                          {"bounds": [5, 6, 7, 8]}]), \
             mock.patch.object(extra, "command") as command:
            self.assertEqual(extra.find("About", scroll="down"), (5, 6, 7, 8))
            self.assertEqual(command.call_args.args[:2], ("input", "swipe"))

    def test_broken_session_never_falls_back_to_cli(self):
        with mock.patch.object(ui, "request", side_effect=ConnectionError), \
             mock.patch.object(legacy, "shell") as shell:
            with self.assertRaises(ConnectionError):
                legacy.bounds("text", "example")
            with self.assertRaises(ConnectionError):
                extra.find("example")
            shell.assert_not_called()

    def test_empty_rectangle_is_never_tapped(self):
        with mock.patch.object(ui, "request", return_value={"bounds": [1, 2, 1, 4]}):
            with self.assertRaises(ValueError):
                ui.find("class", "android.widget.EditText")

    def test_driver_is_required_only_with_the_device_suite(self):
        self.assertIn("ui-driver", required_jobs({"adb"}))
        self.assertNotIn("ui-driver", required_jobs({"build"}))
