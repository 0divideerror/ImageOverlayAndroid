"""Partition all mandatory ADB scenarios into isolated emulator jobs.

The trusted merge policy uses these exact stable shard names. The host tests
ensure the cases are a complete disjoint partition, not merely a green aggregate.
"""
import argparse
from pathlib import Path
import subprocess
import sys


SHARDS = {
    "editor": {
        "legacy": ("gesture-picker", "input-safety", "language"),
        "additional": ("editor",),
    },
    "lifecycle": {
        "legacy": ("rotation", "overlay-sync"),
        "additional": ("overlay",),
    },
    "saved-sets": {
        "legacy": ("saved-sets",),
        "additional": ("about", "missing-set"),
    },
    "collection": {
        "legacy": ("multi-image",),
        "additional": ("saved-sets",),
    },
}


def required_shard_jobs():
    """Return the exact GitHub Actions job name expected for every shard."""
    return {f"adb-shard / {shard}" for shard in SHARDS}


def commands(shard):
    """Build bounded, explicit case invocations for this shard; never default to all."""
    if shard not in SHARDS:
        raise ValueError(f"Unknown shard: {shard}")
    root = Path(__file__).resolve().parent
    for kind, file, prefix in (
        ("additional", "adb_additional_regression.py", ()),
        ("legacy", "capture_demo.py", ("--e2e-only",)),
    ):
        selected = SHARDS[shard][kind]
        if selected:
            args = [sys.executable, "-u", str(root / file), *prefix]
            for case in selected:
                args.extend(("--case", case))
            yield args


def run_shard(shard):
    """Run both suites on this job's dedicated emulator, failing on any failed suite."""
    failed = []
    for args in commands(shard):
        result = subprocess.run(args, check=False)
        if result.returncode:
            failed.append(Path(args[2]).name)
    if failed:
        raise SystemExit(f"Shard {shard} failed: {', '.join(failed)}")


def main():
    """Accept only an explicitly named shard."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--shard", choices=SHARDS, required=True)
    shard = parser.parse_args().shard
    from ui_session import session
    with session():
        run_shard(shard)


if __name__ == "__main__":
    main()
