"""Unit tests for release-note validation, localization and signed-artifact metadata."""
import hashlib
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from generate_release_notes import app_version, generate, load_notes, markdown

class ReleaseNotesTest(unittest.TestCase):
    """Each test constructs a minimal repository with reviewed bilingual release records."""
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root=Path(self.temp.name)
        (self.root/"android/app").mkdir(parents=True)
        (self.root/"release-notes").mkdir()
        self.build=self.root/"android/app/build.gradle.kts"
        self.build.write_text('versionName = "1.2.3"\nversionCode = 9\n')
        self.path=self.root/"release-notes/1.2.3.json"
        self.data={"versionName":"1.2.3","versionCode":9,"changes":[{"category":"feature","ja":"新機能","en":"New feature"}]}
        self.write()
        self.out=self.root/"out"

    def write(self):
        """Persist the candidate release record for validation."""
        self.path.write_text(json.dumps(self.data,ensure_ascii=False),encoding="utf-8")

    def test_preview_generates_both_languages_without_claiming_an_apk(self):
        """Build previews contain both notes, but no latest.json before release signing."""
        generate(self.root,self.out)
        self.assertIn("新機能",(self.out/"release-notes.ja.md").read_text())
        self.assertIn("New feature",(self.out/"release-notes.en.md").read_text())
        self.assertFalse((self.out/"latest.json").exists())

    def test_tag_mismatch_is_rejected(self):
        """A mismatched tag cannot generate publication assets."""
        with self.assertRaises(ValueError): generate(self.root,self.out,"v1.2.4")

    def test_version_and_translation_are_required(self):
        """Reject an incomplete translation or metadata belonging to another release."""
        self.data["versionCode"]=8; self.write()
        with self.assertRaises(ValueError): load_notes(self.path,"1.2.3",9)
        self.data["versionCode"]=9; self.data["changes"][0]["ja"]=""; self.write()
        with self.assertRaises(ValueError): load_notes(self.path,"1.2.3",9)

    def test_update_manifest_hashes_the_exact_versioned_apk(self):
        """The generated manifest references the same bytes and includes bilingual notes."""
        apk=self.root/"ImageOverlay-1.2.3.apk"
        apk.write_bytes(b"synthetic test bytes")
        generate(self.root,self.out,"v1.2.3",apk)
        result=json.loads((self.out/"latest.json").read_text())
        self.assertEqual(result["sha256"],hashlib.sha256(apk.read_bytes()).hexdigest())
        self.assertEqual(result["versionCode"],9)
        self.assertEqual(result["apkUrl"],apk.name)
        self.assertEqual(set(result["releaseNotes"]),{"ja","en"})

    def test_ambiguous_build_version_and_wrong_asset_are_rejected(self):
        """Misconfigured metadata cannot silently select a different build or file."""
        self.build.write_text(self.build.read_text()+'versionCode = 10\n')
        with self.assertRaises(ValueError): app_version(self.build)
        self.build.write_text('versionName = "1.2.3"\nversionCode = 9\n')
        wrong=self.root/"other.apk"; wrong.write_bytes(b"test")
        with self.assertRaises(ValueError): generate(self.root,self.out,"v1.2.3",wrong)

    def test_group_order_and_plain_text_validation(self):
        """Render known categories only, without empty headings or HTML content."""
        self.assertEqual(markdown(self.data["changes"],"en"),"## Features\n\n- New feature\n")
        self.data["changes"][0]["en"]="<script>"; self.write()
        with self.assertRaises(ValueError): load_notes(self.path,"1.2.3",9)

if __name__=="__main__":
    unittest.main()
