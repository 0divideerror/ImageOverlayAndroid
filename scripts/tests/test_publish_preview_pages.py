"""Tests for monotone, preview-only, idempotent Pages publishing."""
import hashlib
import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from publish_preview_pages import mirror


def metadata(code):
    """Construct valid synthetic metadata for one version."""
    name = "1.7.0-preview"
    return dict(versionName=name, versionCode=code,
                apkUrl=f"ImageOverlay-{name}-{code}.apk",
                sha256=hashlib.sha256(str(code).encode()).hexdigest(),
                releaseNotes={"ja": "開発版", "en": "Preview"})


class PagesTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        root = Path(self.temp.name)
        self.artifact = root / "artifact"
        self.source = self.artifact / "preview"
        self.site = root / "site"
        self.source.mkdir(parents=True)
        (self.site / "en").mkdir(parents=True)
        old = metadata(100)
        (self.site / "preview.json").write_text(json.dumps(old))
        (self.site / "latest.json").write_text(json.dumps({"versionCode": 110, "versionName": "1.6.0"}))
        (self.site / "stable.apk").write_bytes(b"stable")
        for path in ("index.html", "en/index.html"):
            (self.site / path).write_text(f'<a href="{old["apkUrl"]}">Preview</a>')
        self.new = metadata(120)
        self.update_source(self.new)

    def update_source(self, info):
        (self.source / "preview.json").write_text(json.dumps(info))
        (self.source / info["apkUrl"]).write_bytes(str(info["versionCode"]).encode())

    def test_updates_both_links_and_only_preview_files(self):
        stable = (self.site / "latest.json").read_bytes()
        self.assertTrue(mirror(self.artifact, self.site))
        self.assertEqual(json.loads((self.site / "preview.json").read_text()), self.new)
        self.assertEqual((self.site / "latest.json").read_bytes(), stable)
        self.assertEqual((self.site / "stable.apk").read_bytes(), b"stable")
        for path in ("index.html", "en/index.html"):
            self.assertIn(self.new["apkUrl"], (self.site / path).read_text())
        self.assertFalse(mirror(self.artifact, self.site))

    def test_rejects_corrupt_artifact_without_touching_metadata(self):
        old = (self.site / "preview.json").read_bytes()
        (self.source / self.new["apkUrl"]).write_bytes(b"wrong")
        with self.assertRaises(ValueError):
            mirror(self.artifact, self.site)
        self.assertEqual((self.site / "preview.json").read_bytes(), old)

    def test_rejects_preview_older_than_stable(self):
        self.update_source(metadata(105))
        with self.assertRaises(ValueError):
            mirror(self.artifact, self.site)

    def test_rejects_preview_of_already_published_stable_even_with_higher_code(self):
        (self.site / "latest.json").write_text(json.dumps({"versionCode": 110, "versionName": "1.7.0"}))
        with self.assertRaises(ValueError):
            mirror(self.artifact, self.site)

    def test_rejects_unexpected_site_link_before_writing(self):
        (self.site / "en/index.html").write_text("unexpected")
        with self.assertRaises(ValueError):
            mirror(self.artifact, self.site)
        self.assertFalse((self.site / self.new["apkUrl"]).exists())

    def test_rejects_non_preview_and_filename_mismatch(self):
        for info in (self.new | {"versionName": "1.7.0"}, self.new | {"apkUrl": "stable.apk"}):
            self.update_source(info)
            with self.assertRaises(ValueError):
                mirror(self.artifact, self.site)

    def test_rejects_conflicting_same_version(self):
        self.assertTrue(mirror(self.artifact, self.site))
        self.update_source(self.new | {"releaseNotes": {"ja": "別", "en": "Different"}})
        with self.assertRaises(ValueError):
            mirror(self.artifact, self.site)


if __name__ == "__main__":
    unittest.main()
