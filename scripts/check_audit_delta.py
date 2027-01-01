"""Classify OSV findings by resolved scope and enforce the dependency audit policy."""
import argparse
from collections import Counter
from datetime import date, timedelta
import json
from pathlib import Path


def inventory(path):
    """Read actual Gradle configurations; reject malformed or unknown inventory entries."""
    result = {}
    for line in Path(path).read_text().splitlines():
        if not line or line.startswith("#"):
            continue
        coordinate, labels = line.split("=", 1)
        name, version = coordinate.rsplit(":", 1)
        if not name or not version or not labels or (name, version) in result:
            raise ValueError("Invalid or duplicate inventory entry: " + line)
        scopes = set()
        for label in labels.split(","):
            if label.startswith("buildscript") or label == "ktlint":
                scopes.add("build")
            elif label.endswith(("UnitTestRuntimeClasspath", "UnitTestCompileClasspath")):
                scopes.add("test")
            elif label.endswith(("RuntimeClasspath", "CompileClasspath")):
                scopes.add("app")
            else:
                raise ValueError("Unclassified Gradle configuration: " + label)
        result[name, version] = scopes
    if not result:
        raise ValueError("Empty Gradle inventory")
    return result


def findings(report, lock):
    """Return unique (ecosystem, package, version, advisory, scope) findings."""
    resolved = inventory(lock)
    data = json.loads(Path(report).read_text())
    if not isinstance(data.get("results"), list):
        raise ValueError("Missing OSV results")
    found = set()
    for result in data["results"]:
        for entry in result["packages"]:
            package = entry["package"]
            ecosystem, name, version = (package[k] for k in ("ecosystem", "name", "version"))
            if ecosystem == "Maven":
                scopes = resolved[name, version]
            elif ecosystem == "PyPI" and result["source"]["path"].endswith("/requirements.txt"):
                scopes = {"ci-fixture"}
            else:
                raise ValueError("Unknown dependency source: " + ecosystem + "/" + name)
            for vuln in entry.get("vulnerabilities", []):
                for scope in scopes:
                    found.add((ecosystem, name, version, vuln["id"], scope))
    return found


def exceptions(path, today):
    """Validate narrowly scoped temporary exceptions; expired entries never suppress findings."""
    accepted = set()
    for item in json.loads(Path(path).read_text()):
        key = tuple(item[k] for k in ("ecosystem", "package", "version", "advisory", "scope"))
        expiry = date.fromisoformat(item["expires"])
        if key[-1] not in {"build", "test", "ci-fixture"} or not item["reason"].strip():
            raise ValueError("Invalid exception: " + str(key))
        if expiry > today + timedelta(days=90):
            raise ValueError("Exception review must be within 90 days: " + str(key))
        if expiry >= today:
            accepted.add(key)
        else:
            print("EXPIRED:", *key)
    return accepted


def assess(base, head, accepted, *, require_improvement=False):
    """Block app findings and new findings; standalone scans require full triage."""
    remaining = head - accepted
    if any(f[-1] == "app" for f in remaining):
        return False
    if base is None:
        return not remaining
    baseline = base - accepted
    if remaining - baseline:
        return False
    return not require_improvement or not remaining or remaining < baseline


def main():
    """Report the complete inventory delta, including accepted findings."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--head", required=True)
    parser.add_argument("--head-lock", required=True)
    parser.add_argument("--base")
    parser.add_argument("--base-lock")
    parser.add_argument("--exceptions", required=True)
    parser.add_argument("--require-improvement", action="store_true")
    args = parser.parse_args()
    if bool(args.base) != bool(args.base_lock):
        parser.error("--base and --base-lock must be supplied together")
    head = findings(args.head, args.head_lock)
    base = findings(args.base, args.base_lock) if args.base else None
    accepted = exceptions(args.exceptions, date.today())
    print("Head findings by scope:", dict(Counter(f[-1] for f in sorted(head))))
    if base is not None:
        print(f"Base: {len(base)}; head: {len(head)}; fixed: {len(base-head)}; new: {len(head-base)}")
    for finding in sorted(head):
        status = "ACCEPTED" if finding in accepted else "NEW" if base is None or finding not in base else "REMAINING"
        print(status + ":", *finding)
    if not assess(base, head, accepted, require_improvement=args.require_improvement):
        raise SystemExit("Dependency audit policy failed; verify and remediate the reported findings.")


if __name__ == "__main__":
    main()
