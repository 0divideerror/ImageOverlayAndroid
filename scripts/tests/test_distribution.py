"""Regression checks for promotion, signing and channel isolation."""
import json
import os
import sys
import unittest
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
from generate_release_notes import preview_base
from distribution import candidate_build_path, FULL, allocation, check_version, guard_history, required_jobs, safe_update, validate, validate_retry, audit_args


class CandidateLayoutTests(unittest.TestCase):
    def test_exactly_one_regular_build_file_is_supported_in_either_layout(self):
        for path in ("app/build.gradle.kts", "android/app/build.gradle.kts"):
            with patch("distribution.api", side_effect=[
                {"tree": {"sha": "tree"}},
                {"truncated": False, "tree": [{"path": path, "type": "blob", "mode": "100644"}]},
            ]) as api_read:
                self.assertEqual(candidate_build_path(api_read, "commit"), path)

    def test_missing_duplicate_symlink_and_incomplete_trees_fail_closed(self):
        old = {"path": "app/build.gradle.kts", "type": "blob", "mode": "100644"}
        new = old | {"path": "android/app/build.gradle.kts"}
        for entries, truncated in [([], False), ([old, new], False),
                                   ([new | {"mode": "120000"}], False), ([new], True)]:
            with patch("distribution.api", side_effect=[
                {"tree": {"sha": "tree"}}, {"tree": entries, "truncated": truncated},
            ]) as api_read:
                with self.assertRaises(ValueError):
                    candidate_build_path(api_read, "commit")


class ChannelTests(unittest.TestCase):
    def setUp(self):
        """Simulate a complete verified push with no credentials or APK."""
        self.run = dict(head_branch="develop", event="push", head_sha="abc", run_number=40, run_attempt=2,
                        path=".github/workflows/android.yml", head_repository={"full_name": "a/b"}, conclusion="success")
        self.jobs = [dict(name=n, conclusion="success", run_attempt=2)
                     for n in required_jobs(FULL) | {"distribution-proof"}]

    def test_successful_current_push_can_be_signed(self):
        self.assertEqual(validate(self.run, self.jobs, "abc", "a/b"), 4002)

    def test_stale_branch_fork_pr_wrong_workflow_and_ordinary_main_push_are_refused(self):
        for change in (dict(head_sha="old"), dict(head_repository={"full_name": "fork/b"}),
                       dict(event="pull_request"), dict(head_branch="main"), dict(head_branch="feature"),
                       dict(path="other.yml"), dict(conclusion="failure")):
            with self.assertRaises(ValueError):
                validate(self.run | change, self.jobs, "abc", "a/b")

    def test_stable_requires_prepared_title_and_exact_dispatch(self):
        run = self.run | dict(head_branch="main", event="workflow_dispatch", display_title="Prepared stable distribution")
        self.assertEqual(validate(run, self.jobs, "abc", "a/b"), 4002)
        with self.assertRaises(ValueError):
            validate(run | dict(display_title="Android CI"), self.jobs, "abc", "a/b")

    def test_missing_jobs_and_prior_attempts_cannot_authorize_a_retry(self):
        for job in self.jobs:
            with self.assertRaises(ValueError):
                validate(self.run, [j for j in self.jobs if j != job], "abc", "a/b")
        with self.assertRaises(ValueError):
            validate(self.run | dict(run_attempt=3), self.jobs, "abc", "a/b")

    def test_stable_follows_preview_even_after_retries(self):
        self.assertLess(allocation(40, 99), allocation(41, 1))
        for attempt in [0, 100]:
            with self.assertRaises(ValueError):
                allocation(40, attempt)
        check_version("develop", "1.7.0-preview", 4002, 4002, "1.7.0")
        check_version("main", "1.7.0", 4101, 4101, "1.7.0")
        for branch, version in [("main", "1.7.0-preview"), ("develop", "1.7.0")]:
            with self.assertRaises(ValueError):
                check_version(branch, version, 4002, 4002, "1.7.0")

    @patch.dict(os.environ, GITHUB_REPOSITORY="a/b")
    @patch("distribution.subprocess.check_output", return_value=json.dumps({"versionCode": 4002}))
    def test_late_publication_cannot_overwrite_either_channel(self, read):
        for name in ("latest.json", "preview.json"):
            history = [{"tag_name": "previous", "assets": [dict(name=name, id=3)]}]
            guard_history(history, "new", 4101)
            for tag, code in [("previous", 4101), ("new", 4002), ("new", 3901)]:
                with self.assertRaises(ValueError):
                    guard_history(history, tag, code)

    def test_preview_base_tracks_stable_and_keeps_prepared_future_version(self):
        history = [
            {"tag_name": "v1.8.0", "draft": False, "prerelease": False},
            {"tag_name": "v1.99.0", "draft": True, "prerelease": False},
            {"tag_name": "preview-1.9.0-5001", "draft": False, "prerelease": True},
        ]
        self.assertEqual(preview_base("1.8.0", history), "1.8.1")
        self.assertEqual(preview_base("1.7.9", history), "1.8.1")
        self.assertEqual(preview_base("1.9.0", history), "1.9.0")
        self.assertEqual(preview_base("1.10.0", []), "1.10.0")

    def test_signed_preview_cannot_follow_same_or_older_stable(self):
        history = [{"tag_name": "v1.8.0", "draft": False, "prerelease": False, "assets": []}]
        for tag in ("preview-1.7.9-5001", "preview-1.8.0-5001"):
            with self.assertRaises(ValueError):
                guard_history(history, tag, 5001)
        guard_history(history, "preview-1.8.1-5001", 5001)

    def test_dependency_flavor_changes_and_major_updates_need_review(self):
        self.assertTrue(safe_update("Bump com.google.guava:guava from 33.7.2-jre to 33.8.0-jre"))
        self.assertTrue(safe_update("Bump ai from 7.0.186 to 7.1.22 in /e2e"))
        for title in ["Bump com.google.guava:guava from 33.7.2-jre to 33.8.0-android",
                      "Bump ai from 7.0.186 to 8.0.0 in /e2e", "Bump lib from 0.9.0 to 0.10.0"]:
            self.assertFalse(safe_update(title))

    def test_explicit_signing_requires_matching_branch_and_same_audit_profile(self):
        """Explicit signing requires a nominated source branch and strict audit."""
        validate_retry("develop", True)
        validate_retry("main", False)
        validate_retry("main", True, "main")
        with self.assertRaises(ValueError):
            validate_retry("develop", True, "main")
        with self.assertRaises(ValueError):
            validate_retry("main", True)
        for stage in ("unsigned", "signed"):
            self.assertNotIn("--update-checks", audit_args("develop", stage, "/sdk"))
            self.assertNotIn("--update-checks", audit_args("main", stage, "/sdk"))
        with self.assertRaises(ValueError):
            audit_args("develop", "unknown", "/sdk")
        with self.assertRaises(ValueError):
            audit_args("feature", "signed", "/sdk")

    def test_production_credentials_are_absent_from_build_and_pr_workflows(self):
        workflows = ROOT / ".github/workflows"
        users = {p.name for p in workflows.glob("*.yml") if "secrets.ANDROID_" in p.read_text()}
        self.assertEqual(users, {"sign-distribution.yml"})
        signing = (workflows / "sign-distribution.yml").read_text()
        self.assertNotIn("run: gradle", signing)
        self.assertIn("ref: ${{ github.sha }}", signing)
        self.assertIn("github.ref == 'refs/heads/main'", signing)
        self.assertNotIn("OVERLAY_KEYSTORE", (ROOT / "android/app/build.gradle.kts").read_text())

