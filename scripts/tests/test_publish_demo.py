"""Validate publishing templates and asset integrity gates with synthetic local test files."""
import importlib
import json
import shutil
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import publish_demo

class DemoPublisherTest(unittest.TestCase):
    """The publisher must never create broken links or duplicate its managed sections."""
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root=Path(self.temp.name)
        self.media=self.root/"docs/demo"
        self.media.mkdir(parents=True)
        for name in ("README.md","README.en.md","docs/usage.ja.md","docs/usage.en.md"):
            shutil.copyfile(publish_demo.ROOT/name,self.root/name)
        self.files={"demo.gif","demo.mp4","trailer.gif","trailer.mp4"} | {
            f for row in publish_demo.MEDIA for f in row[1:4] if f
        }

    def test_missing_capture_cannot_replace_readme(self):
        """A partial run leaves the existing documentation untouched."""
        original=(self.root/"README.md").read_bytes()
        with patch.multiple(publish_demo,ROOT=self.root,DEMO=self.media):
            with self.assertRaises(ValueError): publish_demo.publish()
        self.assertEqual((self.root/"README.md").read_bytes(),original)

    def test_complete_media_indexes_both_languages_and_is_idempotent(self):
        """All links refer to named reusable media; repeated publication does not duplicate images."""
        for name in self.files:
            (self.media/name).write_bytes(b"X"*1200) # Test placeholders; never used as real captures.
        with patch.multiple(publish_demo,ROOT=self.root,DEMO=self.media):
            publish_demo.publish()
            first=(self.root/"README.md").read_bytes()
            publish_demo.publish()
        self.assertEqual(first,(self.root/"README.md").read_bytes())
        manifest=json.loads((self.media/"manifest.json").read_text())
        self.assertEqual(set(manifest["files"]),self.files)
        self.assertIn("demo/my-sets.gif",(self.root/"docs/usage.en.md").read_text())
        self.assertIn("trailer.gif",first.decode())
        self.assertNotIn("crop.png",first.decode())
        self.assertIn("crop.png",(self.root/"docs/usage.ja.md").read_text())
