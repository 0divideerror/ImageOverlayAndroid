"""Keep remediation moving without treating existing advisories as resolved."""
import json
import sys
from pathlib import Path


def findings(path):
    """Return vulnerable ecosystem/package/advisory tuples from a valid OSV JSON report."""
    data = json.loads(Path(path).read_text())
    if not isinstance(data.get("results"), list):
        raise ValueError("Missing OSV results")
    return {
        (entry["package"]["ecosystem"], entry["package"]["name"], vuln["id"])
        for result in data["results"]
        for entry in result["packages"]
        for vuln in entry.get("vulnerabilities", [])
    }


def assess(base, head):
    """Accept a clean result or a strict improvement without newly introduced findings."""
    return not (head - base) and (not head or len(head) < len(base))


if __name__ == "__main__":
    base, head = map(findings, sys.argv[1:3])
    print(f"Base: {len(base)} findings; PR: {len(head)}; fixed: {len(base-head)}; new: {len(head-base)}")
    for finding in sorted(head - base):
        print("NEW:", *finding)
    for finding in sorted(head & base):
        print("REMAINING:", *finding)
    if not assess(base, head):
        raise SystemExit("Audit must be clean or strictly reduce existing findings without introducing new ones.")
