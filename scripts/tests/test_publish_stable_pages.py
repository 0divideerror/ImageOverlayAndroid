"""Verify stable mirroring, channel isolation and fail-closed behavior."""
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from publish_stable_pages import archive_history, digest, mirror


class StablePagesTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        root = Path(self.tmp.name)
        self.site = root / "site"
        self.artifact = root / "artifact"
        (self.site / "en").mkdir(parents=True)
        (self.artifact / "stable").mkdir(parents=True)
        self.old = self.metadata(self.site, "1.7.0", 100)
        self.new = self.metadata(self.artifact / "stable", "1.8.0", 200)
        (self.site / "preview.json").write_text('{"unchanged":true}')
        for lang, folder, label, code_label in (
            ("ja", self.site, "最新版 ", "Androidの配布用コード: "),
            ("en", self.site / "en", "Version ", "Android distribution code: "),
        ):
            name = self.old["apkUrl"]
            (folder / "index.html").write_text(
                f'<a href="{name}">APK</a>{label}1.7.0<h2>ImageOverlay 1.7.0</h2>'
                f'<a href="{name}">APK</a><a href="preview.json">Preview</a>', encoding="utf-8")
            (folder / "release.html").write_text(
                f'<h1>ImageOverlay 1.7.0</h1>{code_label}100<a href="{name}">APK</a>'
                f'<ul><li>Old</li></ul><h2>SHA-256</h2>{self.old["sha256"]}', encoding="utf-8")

    def metadata(self, folder, version, code):
        name = f"ImageOverlay-{version}.apk"
        apk = folder / name
        apk.write_bytes(version.encode())
        info = dict(versionName=version, versionCode=code, apkUrl=name, sha256=digest(apk),
                    releaseNotes={"ja": "- 新機能", "en": "- New <feature>"})
        (folder / "latest.json").write_text(json.dumps(info), encoding="utf-8")
        return info

    def test_stable_updates_both_languages_and_leaves_preview_unchanged(self):
        self.assertTrue(mirror(self.artifact, self.site))
        self.assertEqual(json.loads((self.site / "latest.json").read_text()), self.new)
        self.assertEqual((self.site / "preview.json").read_text(), '{"unchanged":true}')
        self.assertTrue((self.site / self.old["apkUrl"]).exists())
        self.assertEqual(digest(self.site / self.new["apkUrl"]), self.new["sha256"])
        self.assertIn("New &lt;feature&gt;", (self.site / "en/release.html").read_text())
        self.assertIn("200", (self.site / "release.html").read_text())
        self.assertIn("1.8.0", (self.site / "en/index.html").read_text())
        self.assertFalse(mirror(self.artifact, self.site))

    def test_bad_checksum_does_not_modify_site(self):
        (self.artifact / "stable" / self.new["apkUrl"]).write_bytes(b"wrong")
        with self.assertRaises(ValueError):
            mirror(self.artifact, self.site)
        self.assertEqual(json.loads((self.site / "latest.json").read_text()), self.old)
        self.assertFalse((self.site / self.new["apkUrl"]).exists())

    def test_template_change_fails_before_any_site_write(self):
        (self.site / "en/release.html").write_text("Unexpected layout")
        with self.assertRaises(ValueError):
            mirror(self.artifact, self.site)
        self.assertEqual(json.loads((self.site / "latest.json").read_text()), self.old)
        self.assertFalse((self.site / self.new["apkUrl"]).exists())

    def test_history_appends_verified_notes_once(self):
        trusted = Path(self.tmp.name) / "trusted"
        (trusted / "android/app").mkdir(parents=True)
        (trusted / "release-notes").mkdir()
        (trusted / "android/app/build.gradle.kts").write_text('versionName = "1.8.0"\nversionCode = 14\n')
        changes = [{"category": "feature", "ja": "新機能", "en": "New feature"}]
        record = {"versionName": "1.8.0", "versionCode": 14, "changes": changes}
        (trusted / "release-notes/1.8.0.json").write_text(json.dumps(record))
        self.new["releaseNotes"] = {"ja": "- 新機能", "en": "- New feature"}
        (self.artifact / "stable/latest.json").write_text(json.dumps(self.new))
        old = {"versionName": "1.7.0", "changes": []}
        (self.site / "release-history.json").write_text(json.dumps([old]))
        self.assertTrue(archive_history(self.artifact, self.site, trusted))
        self.assertEqual(json.loads((self.site / "release-history.json").read_text()),
                         [old, {"versionName": "1.8.0", "changes": changes}])
        self.assertFalse(archive_history(self.artifact, self.site, trusted))
        self.new["releaseNotes"]["en"] = "- Different notes"
        (self.artifact / "stable/latest.json").write_text(json.dumps(self.new))
        with self.assertRaises(ValueError):
            archive_history(self.artifact, self.site, trusted)

    def test_older_stable_is_rejected(self):
        self.new["versionCode"] = 99
        (self.artifact / "stable/latest.json").write_text(json.dumps(self.new))
        with self.assertRaises(ValueError):
            mirror(self.artifact, self.site)


if __name__ == "__main__":
    unittest.main()
