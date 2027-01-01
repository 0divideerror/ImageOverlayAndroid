"""Regression tests for fail-closed merge selection and exact workflow evidence."""
import sys
import unittest
from pathlib import Path
from unittest.mock import Mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from ci_automerge import GitHub, dependencies, eligible, latest_run, successful, CHECKS, checks_for

REPO = "owner/repo"


def pr(**overrides):
    """Construct an opted-in owner PR against develop."""
    return dict(state="open", draft=False, user={"login": "owner"}, number=9,
                head={"sha": "head", "ref": "feature/test", "repo": {"full_name": REPO}},
                base={"ref": "develop", "sha": "base"}, labels=[{"name": "automerge"}],
                mergeable=True, mergeable_state="clean") | overrides


def run(**overrides):
    """Construct evidence for a successful test of that exact PR and base."""
    return dict(head_sha="head", head_branch="feature/test", head_repository={"full_name": REPO},
                event="pull_request", pull_requests=[{"number": 9, "head": {"sha": "head"},
                                                     "base": {"sha": "base"}}],
                id=1, created_at="2026-01-01T00:00:00Z", run_attempt=2,
                status="completed", conclusion="success") | overrides


class MergePolicyTests(unittest.TestCase):
    def test_only_owner_same_repo_nondraft_opted_in_develop_pr(self):
        """All authorization conditions are independently required."""
        self.assertTrue(eligible(pr(), REPO))
        for change in ({"draft": True}, {"state": "closed"}, {"labels": []},
                       {"user": {"login": "other"}}, {"head": {"repo": None}},
                       {"base": {"ref": "main"}}):
            self.assertFalse(eligible(pr(**change), REPO))

    def test_dependency_labels_require_exact_numbers(self):
        """Ordering labels identify prerequisites without interpreting arbitrary text."""
        self.assertEqual(dependencies(pr(labels=[{"name": "automerge-after-10"},
                                                  {"name": "automerge-after-2"},
                                                  {"name": "automerge-after-z"}])), [2, 10])

    def test_stale_or_unrelated_workflow_evidence_is_rejected(self):
        """A successful run must actually test this commit against the current base."""
        good = run()
        self.assertEqual(latest_run([good], pr(), "base", REPO), good)
        for bad in (run(head_sha="old"), run(head_branch="wrong"), run(event="push"),
                    run(pull_requests=[]), run(head_repository={"full_name": "fork/repo"})):
            self.assertIsNone(latest_run([bad], pr(), "base", REPO))
        self.assertIsNone(latest_run([good], pr(), "new-base", REPO))

    def test_newer_failed_run_overrides_older_success(self):
        """An earlier green run must not override a subsequent red one."""
        bad = run(id=2, conclusion="failure")
        self.assertEqual(latest_run([run(), bad], pr(), "base", REPO), bad)
        self.assertFalse(successful(bad, [], CHECKS["formal.yml"]))

    def test_dispatch_run_requires_current_same_repo_head(self):
        """Explicit dispatch is supported after a GITHUB_TOKEN branch update."""
        dispatch = run(event="workflow_dispatch", pull_requests=[])
        self.assertEqual(latest_run([dispatch], pr(), "base", REPO), dispatch)
        self.assertIsNone(latest_run([dispatch], pr(head={"sha": "new", "ref": "feature/test"}), "base", REPO))

    def test_every_required_job_must_pass_latest_attempt(self):
        """Skipped, failed, absent or earlier-attempt jobs cannot satisfy the gate."""
        required = CHECKS["android.yml"]
        self.assertTrue({"adb-regression", "ci-plan", "metadata", "ui-test"} <= required)
        self.assertNotIn("locator-e2e", required)
        jobs = [{"name": name, "conclusion": "success", "run_attempt": 2} for name in required]
        self.assertTrue(successful(run(), jobs, required))
        self.assertFalse(successful(run(), jobs[:-1], required))
        for status in ("failure", "skipped", "neutral"):
            self.assertFalse(successful(run(), jobs[:-1] + [jobs[-1] | {"conclusion": status}], required))
        self.assertFalse(successful(run(), [j | {"run_attempt": 1} for j in jobs], required))

    def test_pr_waits_for_dependency_before_any_checks_or_update(self):
        """The dependent PR cannot be merged or updated ahead of its prerequisite."""
        github = GitHub(REPO)
        github.api = Mock(return_value={"merged": False})
        github.merge_if_ready(pr(labels=[{"name": "automerge"}, {"name": "automerge-after-10"}]))
        github.api.assert_called_once_with("pulls/10")

    def test_merge_is_guarded_by_latest_head_and_base(self):
        """A head race between test inspection and merge must prevent the write."""
        github = GitHub(REPO)
        github.base = Mock(return_value="base")
        github.includes_base = Mock(return_value=True)
        github.run = Mock(return_value=run())
        github.checks = Mock(return_value=CHECKS)
        jobs = [{"name": name, "conclusion": "success", "run_attempt": 2}
                for names in CHECKS.values() for name in names]
        github.api = Mock(side_effect=[{"jobs": jobs}, {"jobs": jobs},
                                      pr(head={"sha": "new", "ref": "feature/test", "repo": {"full_name": REPO}})])
        github.merge_if_ready(pr())
        self.assertFalse(any("merge" in call.args[0] for call in github.api.call_args_list))

    def test_green_checks_merge_only_exact_head(self):
        """All mandatory jobs green and unchanged refs permit a SHA-guarded squash."""
        github = GitHub(REPO)
        github.base = Mock(return_value="base")
        github.includes_base = Mock(return_value=True)
        github.run = Mock(return_value=run())
        github.checks = Mock(return_value=CHECKS)
        jobs = [{"name": name, "conclusion": "success", "run_attempt": 2}
                for names in CHECKS.values() for name in names]
        github.api = Mock(side_effect=[{"jobs": jobs}, {"jobs": jobs}, pr(), {"merged": True}, None])
        github.merge_if_ready(pr())
        github.api.assert_any_call("pulls/9/merge", "PUT", {"sha": "head", "merge_method": "squash"})

    def test_docs_only_still_require_current_aggregate(self):
        """Unrelated documents do not require expensive jobs; current checks remain."""
        selected = checks_for(set())
        self.assertEqual(selected, {"android.yml": {"ci-plan", "metadata", "ui-test"}})
        jobs = [{"name": name, "conclusion": "success", "run_attempt": 2}
                for name in selected["android.yml"]]
        self.assertTrue(successful(run(), jobs, selected["android.yml"]))
        self.assertFalse(successful(run(), jobs[:-1], selected["android.yml"]))
