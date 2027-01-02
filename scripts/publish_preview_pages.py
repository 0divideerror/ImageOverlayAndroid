"""Mirror a trusted signed preview artifact, without changing stable files."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil

from generate_release_notes import version_key


def digest(path):
    """Compute the SHA-256 of an APK without loading it into memory."""
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def version_code(metadata):
    """Reject coercion, booleans and out-of-range version codes."""
    code = metadata["versionCode"]
    if type(code) is not int or not 0 < code <= 2100000000:
        raise ValueError("Invalid version code")
    return code


def preview_name(metadata):
    """Only a preview APK with the exact versioned filename may be mirrored."""
    code = version_code(metadata)
    version = metadata["versionName"]
    if not isinstance(version, str) or not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+-preview", version):
        raise ValueError("Not preview metadata")
    name = f"ImageOverlay-{version}-{code}.apk"
    if metadata["apkUrl"] != name:
        raise ValueError("Unexpected preview APK filename")
    return name


def mirror(artifact, site):
    """Validate inputs fully, then stage the four preview-only changes together."""
    source = artifact / "preview"
    metadata_path = source / "preview.json"
    info = json.loads(metadata_path.read_text(encoding="utf-8"))
    name = preview_name(info)
    code = version_code(info)
    apk = source / name
    expected = info["sha256"]
    if not isinstance(expected, str) or not re.fullmatch(r"[0-9a-f]{64}", expected) or digest(apk) != expected:
        raise ValueError("Signed preview SHA-256 mismatch")
    notes = info["releaseNotes"]
    if set(notes) != {"ja", "en"} or any(not isinstance(n, str) or not n.strip() for n in notes.values()):
        raise ValueError("Invalid release notes")

    old = json.loads((site / "preview.json").read_text(encoding="utf-8"))
    stable = json.loads((site / "latest.json").read_text(encoding="utf-8"))
    old_name = preview_name(old)
    old_code = version_code(old)
    base = version_key(info["versionName"].removesuffix("-preview"))
    if (base <= version_key(stable["versionName"])
            or base < version_key(old["versionName"].removesuffix("-preview"))
            or code <= version_code(stable) or code < old_code):
        raise ValueError("Preview cannot replace a newer publication")
    pages = [site / "index.html", site / "en/index.html"]
    updated = []
    for page in pages:
        text = page.read_text(encoding="utf-8")
        if text.count(old_name) != 1:
            raise ValueError(f"Unexpected preview download link: {page.name}")
        updated.append((page, text.replace(old_name, name)))
    target = site / name
    if code == old_code:
        if old != info or not target.is_file() or digest(target) != expected:
            raise ValueError("Existing preview code has different contents")
        return False
    if target.exists() and (not target.is_file() or digest(target) != expected):
        raise ValueError("Existing APK filename has different contents")
    shutil.copyfile(apk, target)
    shutil.copyfile(metadata_path, site / "preview.json")
    for page, text in updated:
        page.write_text(text, encoding="utf-8")
    return True


def main():
    """Prepare a verified checkout for a single non-force Git push."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--artifact", type=Path, required=True)
    parser.add_argument("--site", type=Path, required=True)
    args = parser.parse_args()
    mirror(args.artifact, args.site)


if __name__ == "__main__":
    main()
