"""Verify the conservative path allowlist and fail-closed merge requirements."""
import sys
import unittest
from pathlib import Path
from unittest.mock import Mock
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from ci_changes import FULL, classify, compare_api, required_jobs


class ChangePolicyTests(unittest.TestCase):
    def test_build_requires_format_and_android_lint_only_when_selected(self):
        """Keep full runs gated without expanding npm-only or docs-only CI."""
        group = {"build", "format", "lint"}
        for plan in (FULL, {"build"}, classify([(".editorconfig", "modified")])):
            self.assertTrue(group <= required_jobs(plan))
        for plan in (set(), {"npm"}, {"formal"}):
            self.assertTrue(group.isdisjoint(required_jobs(plan)))

    def test_manual_locator_changes_do_not_run_android(self):
        self.assertEqual(classify([("e2e/tests/editor.e2e.ts", "modified")]), set())

    def test_npm_changes_still_require_audit(self):
        self.assertEqual(classify([("e2e/package-lock.json", "modified")]), {"npm"})

    def test_docs_and_formal_union(self):
        self.assertEqual(classify([("README.md", "modified"), ("formal/Model.lean", "added"),
                                  ("e2e/package.json", "modified")]), {"formal", "npm"})

    def test_unknown_shared_or_sensitive_inputs_run_all(self):
        for p in ("android/app/src/main/A.kt", "android/app/build.gradle.kts", "requirements.txt",
                  "security/exceptions.json", "e2e/fixture.py", "scripts/capture_demo.py",
                  ".github/workflows/android.yml", "release-notes/next-release.json", "unknown"):
            self.assertEqual(classify([(p, "modified")]), FULL, p)

    def test_deletion_rename_empty_or_truncated_run_all(self):
        for changes in ([], [("README.md", "removed")], [("README.md", "renamed")],
                         [("README.md", "modified")]*300):
            self.assertEqual(classify(changes), FULL)

    def test_trusted_compare_requires_exact_base_and_complete_files(self):
        good = {"status": "ahead", "merge_base_commit": {"sha": "base"},
                "files": [{"filename": "README.md", "status": "modified"}]}
        self.assertEqual(compare_api(Mock(return_value=good), "base", "head"), set())
        for bad in (good | {"files": None}, good | {"status": "diverged"},
                    good | {"merge_base_commit": {"sha": "old"}}):
            self.assertEqual(compare_api(Mock(return_value=bad), "base", "head"), FULL)
        self.assertEqual(compare_api(Mock(side_effect=OSError()), "base", "head"), FULL)

    def test_aggregate_and_metadata_are_always_required(self):
        self.assertEqual(required_jobs(set()), {"ci-plan", "metadata", "ui-test"})
        self.assertIn("adb-regression", required_jobs(FULL))
        self.assertNotIn("locator-e2e", required_jobs(FULL))

    def test_real_git_diff_detects_added_and_renamed_paths(self):
        """Classify the actual tested tree, not just the current push."""
        import subprocess
        import tempfile
        import os
        from ci_changes import git_changes
        with tempfile.TemporaryDirectory() as work:
            cwd = os.getcwd()
            try:
                os.chdir(work)
                subprocess.run(["git", "init", "-q"], check=True)
                subprocess.run(["git", "config", "user.name", "CI Test"], check=True)
                subprocess.run(["git", "config", "user.email", "ci@example.invalid"], check=True)
                Path("README.md").write_text("original")
                subprocess.run(["git", "add", "."], check=True)
                subprocess.run(["git", "commit", "-qm", "base"], check=True)
                base = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
                Path("README.md").write_text("updated")
                subprocess.run(["git", "commit", "-qam", "docs"], check=True)
                self.assertEqual(git_changes(base, "HEAD"), set())
                Path("README.md").rename("README.en.md")
                subprocess.run(["git", "add", "-A"], check=True)
                subprocess.run(["git", "commit", "-qm", "rename"], check=True)
                self.assertEqual(git_changes(base, "HEAD"), FULL)
                self.assertEqual(git_changes("missing-base", "HEAD"), FULL)
            finally:
                os.chdir(cwd)
