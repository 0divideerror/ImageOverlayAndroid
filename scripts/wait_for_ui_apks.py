"""Join parallel emulator setup and the APK producer within one Actions run."""
import json
import os
import subprocess
import time


def ready(jobs, run_id):
    """Only the latest successful producer in this run can release the shards."""
    producers = [job for job in jobs if job["name"] == "ui-driver"]
    if not producers:
        return False
    if len(producers) != 1 or producers[0]["run_id"] != run_id:
        raise RuntimeError("Ambiguous or unrelated APK producer")
    job = producers[0]
    if job["status"] != "completed":
        return False
    if job["conclusion"] != "success":
        raise RuntimeError(f"ui-driver ended with {job['conclusion']}")
    return True


def main():
    """Poll after boot only. The workflow step also limits total wait time."""
    run_id = int(os.environ["GITHUB_RUN_ID"])
    endpoint = f"repos/{os.environ['GITHUB_REPOSITORY']}/actions/runs/{run_id}/jobs?filter=latest&per_page=100"
    start = time.monotonic()
    for _ in range(110):
        try:
            data = subprocess.check_output(["gh", "api", endpoint], timeout=15)
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
            print("Cannot query workflow jobs yet", flush=True)
        else:
            if ready(json.loads(data)["jobs"], run_id):
                print(f"Verified UI APK job ready after {time.monotonic()-start:.1f}s of waiting")
                return
        time.sleep(5)
    raise TimeoutError("No successful UI APK job before deadline")


if __name__ == "__main__":
    main()
