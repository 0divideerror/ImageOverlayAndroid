"""Trusted main policy for private releases. Never execute the candidate checkout."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys

from ci_changes import FULL, required_jobs
from generate_release_notes import app_version, generate, preview_base, version_key

PACKAGE = "io.github.zerodivideerror.imageoverlay"


def safe_update(title):
    """Allow compatible SemVer updates including unchanged Guava JVM flavors."""
    match = re.fullmatch(r"Bump (\S+) from (\d+\.\d+\.\d+)(-jre|-android)? to (\d+\.\d+\.\d+)(-jre|-android)?(?: in /\S+)?", title)
    if not match:
        return False
    name, old, flavor, new, target = match.groups()
    if flavor != target or (flavor and name != "com.google.guava:guava"):
        return False
    before, after = (tuple(map(int, v.split("."))) for v in (old, new))
    return before < after and before[0] == after[0] and (before[0] != 0 or before[1] == after[1])


def api(path):
    """Read repository data with failures propagated."""
    return json.loads(subprocess.check_output(["gh", "api", "repos/" + os.environ["GITHUB_REPOSITORY"] + "/" + path]))


def allocation(number, attempt):
    """Reserve 99 distinct attempts per shared Android CI sequence number."""
    code = number * 100 + attempt
    if not 1 <= attempt < 100 or not 12 < code <= 2100000000:
        raise ValueError("Invalid distribution sequence")
    return code


def validate(run, jobs, sha, repo):
    """Only the verified current branch head may supply an unsigned APK."""
    branch = run["head_branch"]
    allowed = {"develop": {"push", "workflow_dispatch"}, "main": {"workflow_dispatch"}}
    if (run["event"] not in allowed.get(branch, set()) or run["head_sha"] != sha
            or run["path"] != ".github/workflows/android.yml"
            or run["head_repository"]["full_name"] != repo or run["conclusion"] != "success"):
        raise ValueError("Unexpected workflow, repository, branch or commit")
    if branch == "main" and run.get("display_title") != "Prepared stable distribution":
        raise ValueError("Stable distribution must be explicitly prepared")
    passed = {j["name"] for j in jobs if j["conclusion"] == "success"
              and j["run_attempt"] == run["run_attempt"]}
    missing = (required_jobs(FULL) | {"distribution-proof"}) - passed
    if missing:
        raise ValueError(f"Missing required jobs: {sorted(missing)}")
    return allocation(run["run_number"], run["run_attempt"])


def check_version(branch, name, code, expected, planned):
    """Validate the final manifest, including exact preview suffix and sequence."""
    if code != expected or name != planned + ("-preview" if branch == "develop" else ""):
        raise ValueError("APK version does not match the verified channel")


def release_history():
    """Read all private releases including prereleases and unfinished drafts."""
    return [item for page in json.loads(subprocess.check_output([
        "gh", "api", "--paginate", "--slurp", "repos/" + os.environ["GITHUB_REPOSITORY"] +
        "/releases?per_page=100"])) for item in page]


def guard_history(history, tag, code):
    """Refuse tag reuse and any late job overtaken by a newer publication."""
    for item in history:
        previous = item["tag_name"]
        if (re.fullmatch(r"v\d+\.\d+\.\d+", previous) and tag.startswith("v")
                and tuple(map(int, previous[1:].split("."))) >= tuple(map(int, tag[1:].split(".")))):
            raise ValueError("Stable version must increase")
        if (re.fullmatch(r"v\d+\.\d+\.\d+", previous) and tag.startswith("preview-")
                and not item.get("draft", False) and not item.get("prerelease", False)
                and version_key(tag.removeprefix("preview-").rsplit("-", 1)[0]) <= version_key(previous[1:])):
            raise ValueError("Preview must target a version newer than published stable")
        if previous == tag:
            raise ValueError("Release already exists")
        for asset in item["assets"]:
            if asset["name"] in ("latest.json", "preview.json"):
                raw = subprocess.check_output(["gh", "api", "-H", "Accept: application/octet-stream",
                                               "repos/" + os.environ["GITHUB_REPOSITORY"] +
                                               "/releases/assets/" + str(asset["id"])])
                if int(json.loads(raw)["versionCode"]) >= code:
                    raise ValueError("Publication overtaken by a newer version")


def validate_retry(branch, retry, expected_branch="develop"):
    """Explicit signing must match the nominated, verified source channel."""
    if retry and (expected_branch not in ("main", "develop") or branch != expected_branch):
        raise ValueError("Explicit signing source channel mismatch")


def candidate_build_path(api_read, sha):
    """Accept exactly one regular build file from a complete candidate tree."""
    tree_sha = api_read("git/commits/" + sha)["tree"]["sha"]
    tree = api_read("git/trees/" + tree_sha + "?recursive=1")
    if tree.get("truncated") is not False:
        raise ValueError("Incomplete candidate tree")
    candidates = [entry for entry in tree["tree"] if entry["path"] in (
        "app/build.gradle.kts", "android/app/build.gradle.kts")]
    if len(candidates) != 1 or candidates[0]["type"] != "blob" or candidates[0]["mode"] != "100644":
        raise ValueError("Missing, ambiguous or non-regular candidate build file")
    return candidates[0]["path"]


def verify():
    """Bind the exact run attempt, branch, package, reviewed version and APK."""
    run_id = int(os.environ["SOURCE_RUN"])
    attempt = int(os.environ["SOURCE_ATTEMPT"])
    path = f"actions/runs/{run_id}/attempts/{attempt}"
    run = api(path)
    branch = run["head_branch"]
    validate_retry(branch, os.environ.get("PREVIEW_RETRY") == "true", os.environ.get("EXPECTED_BRANCH", "develop"))
    if run["run_attempt"] != attempt or api(f"actions/runs/{run_id}")["run_attempt"] != attempt:
        raise ValueError("Signing requires the latest verified attempt")
    if branch not in ("main", "develop"):
        raise ValueError("Unknown channel")
    sha = api("branches/" + branch)["commit"]["sha"]
    jobs = api(path + "/jobs?per_page=100")["jobs"]
    code = validate(run, jobs, sha, os.environ["GITHUB_REPOSITORY"])
    if api("branches/main")["commit"]["sha"] != os.environ["GITHUB_SHA"]:
        raise ValueError("Stale signing policy")
    # Read only a single data file from the candidate. Never import its code.
    import base64
    data = api("contents/" + candidate_build_path(api, sha) + "?ref=" + sha)
    build = Path("candidate.gradle.kts")
    build.write_bytes(base64.b64decode(data["content"]))
    planned, revision = app_version(build)
    preview = branch == "develop"
    history = release_history()
    if preview:
        planned = preview_base(planned, history)
    else:
        marker = json.loads(Path("release-notes/next-release.json").read_text())
        if marker != {"versionName": planned, "versionCode": revision}:
            raise ValueError("Unprepared stable version")
    tag = f"preview-{planned}-{code}" if preview else "v" + planned
    analyzer = os.environ["ANDROID_HOME"] + "/cmdline-tools/latest/bin/apkanalyzer"
    def manifest(field):
        return subprocess.check_output([analyzer, "manifest", field, "input/app-release-unsigned.apk"], text=True).strip()
    if manifest("application-id") != PACKAGE:
        raise ValueError("Wrong package")
    name = manifest("version-name")
    check_version(branch, name, int(manifest("version-code")), code, planned)
    guard_history(history, tag, code)
    Path("verified.json").write_text(json.dumps(dict(branch=branch, sha=sha, name=name, code=code, tag=tag)))


def audit_args(branch, stage, android_home):
    """Both channels now use the same explicitly reviewed update-check inventory."""
    if branch not in ("main", "develop") or stage not in ("unsigned", "signed"):
        raise ValueError("Unknown signing channel or stage")
    apk = "input/app-release-unsigned.apk" if stage == "unsigned" else "signed.apk"
    args = [sys.executable, "scripts/audit_apk.py", "--variant", "release", "--apk", apk,
            "--apkanalyzer", android_home + "/cmdline-tools/latest/bin/apkanalyzer",
            "--license", "LICENSE", "--report", f"audit/{stage}.json"]
    return args


def audit(stage):
    """Perform the same strict APK policy audit before and after signing."""
    verified = json.loads(Path("verified.json").read_text())
    subprocess.run(audit_args(verified["branch"], stage, os.environ["ANDROID_HOME"]), check=True)


def publish():
    """Publish one channel atomically using a draft, never moving an existing tag."""
    data = json.loads(Path("verified.json").read_text())
    branch, sha, name, code, tag = (data[k] for k in ("branch", "sha", "name", "code", "tag"))
    preview = branch == "develop"
    out = Path("preview" if preview else "stable")
    out.mkdir()
    apk = out / (f"ImageOverlay-{name}-{code}.apk" if preview else f"ImageOverlay-{name}.apk")
    Path("signed.apk").rename(apk)
    if preview:
        notes = {"ja": "開発版。次の正式版に上書き更新できます。", "en": "Preview build. Install a newer stable release to switch back."}
        info = dict(versionName=name, versionCode=code, apkUrl=apk.name,
                    sha256=hashlib.sha256(apk.read_bytes()).hexdigest(), releaseNotes=notes)
        (out / "preview.json").write_text(json.dumps(info, ensure_ascii=False, indent=2))
        (out / "release-notes.md").write_text("\n\n".join(notes.values()))
    else:
        generate(Path("."), out, tag, apk)
        meta = out / "latest.json"
        info = json.loads(meta.read_text())
        info["versionCode"] = code
        meta.write_text(json.dumps(info, ensure_ascii=False, indent=2))
    if api("branches/" + branch)["commit"]["sha"] != sha or api("branches/main")["commit"]["sha"] != os.environ["GITHUB_SHA"]:
        raise ValueError("Head moved during signing")
    refs = api("git/matching-refs/tags/" + tag)
    existing = [r["object"]["sha"] for r in refs if r["ref"] == "refs/tags/" + tag]
    if existing and existing != [sha]:
        raise ValueError("Tag belongs to another commit")
    if not existing:
        subprocess.run(["gh", "api", "--method", "POST", "repos/" + os.environ["GITHUB_REPOSITORY"] +
                        "/git/refs", "-f", "ref=refs/tags/" + tag, "-f", "sha=" + sha], check=True)
    assets = [str(p) for p in out.iterdir() if p.name != "release-notes.md"]
    flags = ["--prerelease", "--latest=false"] if preview else ["--latest"]
    subprocess.run(["gh", "release", "create", tag, "--verify-tag", "--title", "ImageOverlay " + name,
                    "--notes-file", str(out / "release-notes.md"), *flags, *assets], check=True)


if __name__ == "__main__":
    if sys.argv[1] == "audit":
        audit(sys.argv[2])
    else:
        {"verify": verify, "publish": publish}[sys.argv[1]]()

