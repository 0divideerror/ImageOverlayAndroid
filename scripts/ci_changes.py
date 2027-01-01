"""Conservative CI selection; use the same policy in PR CI and trusted main."""
import argparse
import json
import subprocess
from pathlib import Path

from adb_shards import required_shard_jobs

FULL = frozenset(("build", "adb", "sast", "npm", "maven", "formal"))
PARTIAL = {
    "e2e/package.json": frozenset(("npm",)),
    "e2e/package-lock.json": frozenset(("npm",)),
    "docs/specification.md": frozenset(("formal",)),
    "docs/architecture.md": frozenset(("formal",)),
    "docs/ci.md": frozenset(),
    "docs/scheduled-release.md": frozenset(),
    "README.md": frozenset(),
    "README.ja.md": frozenset(),
    "README.en.md": frozenset(),
}
# Only these reference/experimental files are known not to affect the app.
# e2e/fixture.py is shared by the mandatory ADB suite and is intentionally FULL.
MANUAL_PREFIXES = ("e2e/tests/", "e2e/agent-tests/")
MANUAL_FILES = frozenset(("e2e/e2e.config.ts", "e2e/e2e.agent.config.ts",
                          "e2e/e2e.agent.api.config.ts", "e2e/support.ts",
                          "e2e/README.md"))


def classify(changes):
    """Return required expensive checks; any incomplete/unknown change runs all."""
    if not changes or len(changes) >= 300:
        return FULL
    required = set()
    for path, status in changes:
        if status not in ("added", "modified"):
            return FULL
        if path in PARTIAL:
            required.update(PARTIAL[path])
        elif path.startswith("formal/"):
            required.add("formal")
        elif path in MANUAL_FILES or path.startswith(MANUAL_PREFIXES):
            pass
        else:
            # App, Gradle, build/CI scripts, policy, shared fixtures, release
            # preparation and all unknown paths are deliberately fail-closed.
            return FULL
    return frozenset(required)


def compare_api(api, base, head):
    """Recompute against the trusted actual base; never trust a PR's plan."""
    try:
        result = api(f"compare/{base}...{head}")
        files = result.get("files")
        if (result.get("status") not in ("ahead", "identical")
                or (result.get("merge_base_commit") or {}).get("sha") != base
                or not isinstance(files, list)):
            return FULL
        return classify([(f["filename"], f["status"]) for f in files])
    except (KeyError, TypeError, ValueError, AttributeError, OSError, subprocess.CalledProcessError):
        return FULL


def git_changes(base, head):
    """Inspect the actual tested tree, with rename/deletion detection."""
    try:
        subprocess.run(["git", "merge-base", "--is-ancestor", base, head], check=True,
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        raw = subprocess.check_output(["git", "diff", "--name-status", "-z",
                                       "--find-renames", base, head])
        fields = raw.decode("utf-8").split("\0")
        if fields[-1] != "":
            return FULL
        fields.pop()
        if len(fields) % 2:
            return FULL
        statuses = {"A": "added", "M": "modified"}
        return classify([(fields[i+1], statuses.get(fields[i], "unknown"))
                         for i in range(0, len(fields), 2)])
    except (OSError, UnicodeError, subprocess.CalledProcessError):
        return FULL


def required_jobs(plan):
    """The named jobs a trusted merge must see succeed in the latest attempt."""
    jobs = {"ci-plan", "metadata", "ui-test"}
    names = {"build": "build", "adb": "adb-regression", "sast": "app-sast",
             "npm": "dependency-audit / npm", "maven": "dependency-audit / maven-and-python"}
    jobs.update(names[key] for key in plan if key in names)
    if "build" in plan:
        jobs.update(("format", "lint"))
    if "adb" in plan:
        jobs.add("ui-driver")
        jobs.update(required_shard_jobs())
    return jobs


def main():
    """Emit only booleans; never interpolate changed filenames into shell."""
    parser = argparse.ArgumentParser(__doc__)
    parser.add_argument("--event", required=True)
    parser.add_argument("--base", default="")
    parser.add_argument("--head", default="HEAD")
    parser.add_argument("--output", required=True)
    args = parser.parse_args()
    plan = git_changes(args.base, args.head) if args.event == "pull_request" and args.base else FULL
    print("Required checks:", json.dumps(sorted(plan)))
    with Path(args.output).open("a", encoding="utf-8") as out:
        for key in sorted(FULL):
            print(f"{key}={'true' if key in plan else 'false'}", file=out)


if __name__ == "__main__":
    main()
