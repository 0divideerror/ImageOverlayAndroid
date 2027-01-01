"""Dispatch the current prepared main CI and explicitly request verified signing."""
import json
import os
import subprocess
import time


def api(repo, path):
    return json.loads(subprocess.check_output(["gh", "api", f"repos/{repo}/{path}"]))


def candidates(repo, sha):
    """Only exact-SHA, explicitly prepared, main workflow runs can be considered."""
    runs = api(repo, f"actions/workflows/android.yml/runs?branch=main&event=workflow_dispatch&head_sha={sha}&per_page=100")["workflow_runs"]
    return [run for run in runs if run["head_sha"] == sha and run["head_branch"] == "main"
            and run["event"] == "workflow_dispatch" and run["display_title"] == "Prepared stable distribution"]


def dispatch(repo, sha, sleep=time.sleep):
    """Track exactly one newly dispatched stable run; reject stale or failed candidates."""
    if api(repo, "branches/main")["commit"]["sha"] != sha:
        raise ValueError("Prepared main head moved")
    existing = {run["id"] for run in candidates(repo, sha)}
    subprocess.run(["gh", "workflow", "run", "android.yml", "--ref", "main", "-f", "stable=true"], check=True)
    for _ in range(24):
        new = [run for run in candidates(repo, sha) if run["id"] not in existing]
        if len(new) > 1:
            raise ValueError("Ambiguous stable dispatch")
        if new:
            run_id = new[0]["id"]
            break
        sleep(5)
    else:
        raise ValueError("Stable dispatch did not appear")
    for _ in range(120):
        run = api(repo, f"actions/runs/{run_id}")
        if run["status"] == "completed":
            if run["conclusion"] != "success":
                raise ValueError("Prepared stable CI failed")
            break
        sleep(10)
    else:
        raise ValueError("Prepared stable CI timed out")
    if (run["head_sha"] != sha or run["head_branch"] != "main" or run["event"] != "workflow_dispatch"
            or run["display_title"] != "Prepared stable distribution"
            or api(repo, "branches/main")["commit"]["sha"] != sha):
        raise ValueError("Stable candidate or current main changed")
    subprocess.run(["gh", "workflow", "run", "sign-distribution.yml", "--ref", "main",
                    "-f", f"source_run={run_id}", "-f", f"source_attempt={run['run_attempt']}",
                    "-f", "source_channel=main"], check=True)


if __name__ == "__main__":
    dispatch(os.environ["GH_REPO"], os.environ["SHA"])
