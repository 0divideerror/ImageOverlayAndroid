"""Exercise state transitions exposed by faster AndroidX element lookup."""
from pathlib import Path
import sys
import unittest
from unittest import mock
import xml.etree.ElementTree as ET

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import capture_demo as demo
from adb_additional_regression import fixture


@mock.patch.object(demo.time, "sleep")
class DeviceTransitionTests(unittest.TestCase):
    """Transient states must neither pass assertions nor repeat user actions."""

    def test_shared_state_reader_retries_partial_xml_without_resetting_data(self, sleep):
        with mock.patch.object(fixture, "adb", side_effect=[
            "", "<map>", '<map><int name="pageIndex" value="2"/></map>'
        ]):
            self.assertEqual(fixture.read_preferences("overlay"), {"pageIndex": "2"})
            self.assertEqual(sleep.call_count, 2)

    def test_shared_state_reader_rejects_persistent_invalid_xml(self, sleep):
        with mock.patch.object(fixture, "adb", return_value=""):
            with self.assertRaises(ET.ParseError):
                fixture.read_preferences("app_settings")

    def test_pref_read_waits_for_a_complete_document(self, sleep):
        with mock.patch.object(demo, "shell", side_effect=[
            b"", b"<map>", b'<map><string name="uri">fixture</string></map>'
        ]):
            self.assertEqual(demo.pref_values(), {"uri": "fixture"})
            self.assertEqual(sleep.call_count, 2)

    def test_persistent_corruption_still_fails(self, sleep):
        with mock.patch.object(demo, "shell", return_value=b""):
            with self.assertRaises(ET.ParseError):
                demo.pref_values()
            self.assertEqual(sleep.call_count, 5)

    def test_moving_card_is_tapped_once_only_after_window_focus(self, sleep):
        focused = f"mCurrentFocus=Window{{id u0 {demo.PKG}/.MySetsActivity}}".encode()
        stable = (48, 365, 516, 402)
        with mock.patch.object(demo, "shell", side_effect=[b"mCurrentFocus=null", focused, focused]) as dump, \
             mock.patch.object(demo, "bounds", side_effect=[(0, 0, 200, 120), stable, stable]), \
             mock.patch.object(demo, "tap_bounds") as tap:
            demo.open_saved_preview("receipt")
            tap.assert_called_once_with(stable)
            dump.assert_called_with("dumpsys window")
            self.assertEqual(sleep.call_count, 2)
