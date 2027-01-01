"""Check the stable dispatch handoff without invoking GitHub."""
import sys
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from dispatch_stable import dispatch


class DispatchTests(unittest.TestCase):
    def setUp(self):
        self.sha = "a" * 40
        self.run = dict(id=123, head_sha=self.sha, head_branch="main",
                        event="workflow_dispatch", display_title="Prepared stable distribution",
                        status="completed", conclusion="success", run_attempt=1)
        self.branch = {"commit": {"sha": self.sha}}

    @patch("dispatch_stable.subprocess.run")
    @patch("dispatch_stable.api")
    def test_success_dispatches_exact_run_and_attempt(self, api, cli):
        api.side_effect = [self.branch, {"workflow_runs": []},
                           {"workflow_runs": [self.run]}, self.run, self.branch]
        dispatch("a/b", self.sha, sleep=lambda _: None)
        self.assertEqual(cli.call_count, 2)
        self.assertIn("source_run=123", cli.call_args.args[0])
        self.assertIn("source_attempt=1", cli.call_args.args[0])
        self.assertIn("source_channel=main", cli.call_args.args[0])

    @patch("dispatch_stable.subprocess.run")
    @patch("dispatch_stable.api")
    def test_failed_ci_never_dispatches_signing(self, api, cli):
        api.side_effect = [self.branch, {"workflow_runs": []},
                           {"workflow_runs": [self.run]}, self.run | {"conclusion": "failure"}]
        with self.assertRaises(ValueError):
            dispatch("a/b", self.sha, sleep=lambda _: None)
        self.assertEqual(cli.call_count, 1)

    @patch("dispatch_stable.subprocess.run")
    @patch("dispatch_stable.api")
    def test_main_move_never_dispatches_signing(self, api, cli):
        api.side_effect = [self.branch, {"workflow_runs": []},
                           {"workflow_runs": [self.run]}, self.run, {"commit": {"sha": "b" * 40}}]
        with self.assertRaises(ValueError):
            dispatch("a/b", self.sha, sleep=lambda _: None)
        self.assertEqual(cli.call_count, 1)


if __name__ == "__main__":
    unittest.main()
