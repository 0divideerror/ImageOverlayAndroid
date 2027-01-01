"""Reconcile explicitly opted-in, repository-owner PRs using trusted main code."""
import json
import os
import re
import subprocess
import time

from ci_changes import FULL, compare_api, required_jobs

CHECKS = {"android.yml": required_jobs(FULL), "formal.yml": {"prove"}}


def checks_for(plan):
    """Select checks based on the trusted base/head comparison."""
    checks = {"android.yml": required_jobs(plan)}
    if "formal" in plan:
        checks["formal.yml"] = {"prove"}
    return checks


LABEL = "automerge"
DEPENDENCY = re.compile(r"automerge-after-([1-9][0-9]*)\Z")


def eligible(pr, repo):
    """Reject forks, non-owner authors, drafts and PRs without explicit opt-in."""
    return (pr["state"] == "open" and not pr["draft"]
            and pr["user"]["login"] == repo.split("/")[0]
            and (pr["head"].get("repo") or {}).get("full_name") == repo
            and pr["base"]["ref"] == "develop"
            and LABEL in {label["name"] for label in pr["labels"]})


def dependencies(pr):
    """Read ordering requirements from maintainer-controlled labels."""
    return sorted(int(match.group(1)) for label in pr["labels"]
                  if (match := DEPENDENCY.fullmatch(label["name"])))


def latest_run(runs, pr, base, repo):
    """Accept only current-head runs from the same repo/branch and tested base."""
    head = pr["head"]
    candidates = []
    for run in runs:
        if (run["head_sha"] != head["sha"] or run["head_branch"] != head["ref"]
                or (run.get("head_repository") or {}).get("full_name") != repo):
            continue
        if run["event"] == "pull_request":
            if not any(p["number"] == pr["number"] and p["base"]["sha"] == base
                       and p["head"]["sha"] == head["sha"]
                       for p in run.get("pull_requests", [])):
                continue
        elif run["event"] != "workflow_dispatch":
            continue
        candidates.append(run)
    return max(candidates, key=lambda r: (r["created_at"], r["id"]), default=None)


def successful(run, jobs, required):
    """Require the latest attempt and every named mandatory job to succeed."""
    return (run is not None and run["status"] == "completed"
            and run["conclusion"] == "success"
            and all(any(j["name"] == name and j["conclusion"] == "success"
                        and j.get("run_attempt", run["run_attempt"]) == run["run_attempt"]
                        for j in jobs) for name in required))


class GitHub:
    """Small authenticated API wrapper; no command strings or PR code execution."""

    def __init__(self, repo):
        self.repo = repo

    def api(self, path, method="GET", data=None):
        """Call only repository-scoped GitHub REST endpoints."""
        command = ["gh", "api", "--method", method, f"repos/{self.repo}/{path}"]
        if data is not None:
            command += ["--input", "-"]
        result = subprocess.run(command, input=json.dumps(data) if data is not None else None,
                                text=True, capture_output=True, check=True)
        return json.loads(result.stdout) if result.stdout.strip() else None

    def base(self):
        """Read the current develop commit."""
        return self.api("branches/develop")["commit"]["sha"]

    def includes_base(self, head, base):
        """Check that the tested head includes the exact current develop commit."""
        return self.api(f"compare/{base}...{head}")["status"] in {"ahead", "identical"}

    def run(self, workflow, pr, base):
        """Get only runs for the exact candidate commit."""
        head = pr["head"]["sha"]
        runs = self.api(f"actions/workflows/{workflow}/runs?head_sha={head}&per_page=100")
        return latest_run(runs["workflow_runs"], pr, base, self.repo)

    def checks(self, pr, base):
        """Calculate from repository API metadata, not PR-provided plan outputs."""
        return checks_for(compare_api(self.api, base, pr["head"]["sha"]))

    def dispatch_missing(self, pr, base):
        """Explicit dispatch is necessary because GITHUB_TOKEN pushes suppress PR events."""
        for workflow in self.checks(pr, base):
            if self.run(workflow, pr, base) is None:
                # Both workflows support dispatch and use the trusted, opted-in head.
                self.api(f"actions/workflows/{workflow}/dispatches", "POST",
                         {"ref": pr["head"]["ref"]})
                print(f"PR #{pr['number']}: dispatched {workflow}")

    def merge_if_ready(self, pr):
        """Merge only current, opted-in, non-draft, fully checked heads."""
        number = pr["number"]
        if not eligible(pr, self.repo):
            return
        if any(not self.api(f"pulls/{dep}")["merged"] for dep in dependencies(pr)):
            print(f"PR #{number}: waiting for prerequisite PR")
            return
        base = self.base()
        head = pr["head"]["sha"]
        if not self.includes_base(head, base):
            if pr["mergeable"] is not True:
                print(f"PR #{number}: base update needs conflict resolution or recomputation")
                return
            self.api(f"pulls/{number}/update-branch", "PUT", {"expected_head_sha": head})
            for _ in range(15):
                time.sleep(2)
                fresh = self.api(f"pulls/{number}")
                if not eligible(fresh, self.repo):
                    return
                new_head = fresh["head"]["sha"]
                if new_head != head and self.includes_base(new_head, self.base()):
                    self.dispatch_missing(fresh, self.base())
                    return
            raise RuntimeError(f"PR #{number}: branch update did not settle; no merge")
        for workflow, required in self.checks(pr, base).items():
            run = self.run(workflow, pr, base)
            if run is None:
                self.dispatch_missing(pr, base)
                return
            if run["status"] != "completed" or run["conclusion"] != "success":
                print(f"PR #{number}: {workflow} is {run['conclusion'] or run['status']}; no merge")
                return
            if workflow == "android.yml" and run["event"] == "workflow_dispatch":
                # Dispatch has no trusted PR diff context. Its workflow always runs all.
                required = CHECKS[workflow]
            jobs = self.api(f"actions/runs/{run['id']}/attempts/{run['run_attempt']}/jobs?per_page=100")
            if not successful(run, jobs["jobs"], required):
                print(f"PR #{number}: mandatory {workflow} job missing or failed; no merge")
                return
        # Re-read eligibility and both references immediately before the guarded merge.
        # The REST merge API also checks the exact head SHA server-side.
        fresh = self.api(f"pulls/{number}")
        if (not eligible(fresh, self.repo) or fresh["head"]["sha"] != head
                or fresh["mergeable"] is not True or fresh["base"]["sha"] != base
                or self.base() != base
                or fresh.get("mergeable_state") in {"blocked", "dirty", "draft", "behind", "unknown"}):
            print(f"PR #{number}: merge eligibility changed; no merge")
            return
        if any(not self.api(f"pulls/{dep}")["merged"] for dep in dependencies(fresh)):
            return
        result = self.api(f"pulls/{number}/merge", "PUT", {"sha": head, "merge_method": "squash"})
        if not result.get("merged"):
            raise RuntimeError(f"PR #{number}: GitHub rejected merge")
        # Token-created merges suppress push events.
        self.api("actions/workflows/android.yml/dispatches", "POST", {"ref": "develop"})
        print(f"PR #{number}: merged verified head {head}")
        return True


def main():
    """Reconcile every open, approved PR; fail rather than bypass errors."""
    github = GitHub(os.environ["GH_REPO"])
    policy_sha = os.environ.get("TRUSTED_POLICY_SHA")
    if policy_sha and github.api("branches/main")["commit"]["sha"] != policy_sha:
        print("Trusted policy checkout is no longer current; retry on next trigger")
        return
    pulls = github.api("pulls?state=open&base=develop&per_page=100")
    if len(pulls) >= 100:
        raise RuntimeError("PR list may be incomplete; no automatic merge")
    # A successful merge can unblock another candidate in the same execution.
    # Bound the number of passes by the original list; never wait indefinitely.
    for _ in range(len(pulls) + 1):
        changed = False
        for candidate in sorted(pulls, key=lambda p: p["number"]):
            if eligible(candidate, github.repo):
                if github.merge_if_ready(github.api(f"pulls/{candidate['number']}")):
                    changed = True
                    break
        if not changed or (policy_sha and github.api("branches/main")["commit"]["sha"] != policy_sha):
            break


if __name__ == "__main__":
    main()
