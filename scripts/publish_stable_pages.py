"""Mirror a trusted signed stable artifact, without changing preview files."""
import argparse
import html
import json
from pathlib import Path
import re
import shutil

from publish_preview_pages import digest, version_code
from generate_release_notes import app_version, load_notes


def stable_name(info):
    """Only an exact stable version and canonical APK filename are accepted."""
    version_code(info)
    version = info["versionName"]
    if not isinstance(version, str) or not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise ValueError("Not stable metadata")
    name = f"ImageOverlay-{version}.apk"
    if info["apkUrl"] != name:
        raise ValueError("Unexpected stable APK filename")
    return name


def replace_exact(text, old, new, count):
    """Fail closed if the website layout no longer matches the reviewed template."""
    if text.count(old) != count:
        raise ValueError(f"Unexpected number of occurrences: {old}")
    return text.replace(old, new)


def mirror(artifact, site):
    """Validate stable metadata, checksum and page templates before staging files."""
    source = artifact / "stable"
    metadata = source / "latest.json"
    info = json.loads(metadata.read_text(encoding="utf-8"))
    name = stable_name(info)
    code = version_code(info)
    expected = info["sha256"]
    apk = source / name
    if not isinstance(expected, str) or not re.fullmatch(r"[0-9a-f]{64}", expected) or digest(apk) != expected:
        raise ValueError("Signed stable SHA-256 mismatch")
    notes = info["releaseNotes"]
    if set(notes) != {"ja", "en"} or any(not isinstance(n, str) or not n.strip() for n in notes.values()):
        raise ValueError("Invalid release notes")
    old = json.loads((site / "latest.json").read_text(encoding="utf-8"))
    old_name = stable_name(old)
    old_code = version_code(old)
    target = site / name
    if code < old_code:
        raise ValueError("Stable cannot replace a newer publication")
    if code == old_code:
        if old != info or not target.is_file() or digest(target) != expected:
            raise ValueError("Existing stable code has different contents")
        return False
    key = lambda version: tuple(map(int, version.split(".")))
    if key(info["versionName"]) <= key(old["versionName"]):
        raise ValueError("Stable version must increase")
    if target.exists() and (not target.is_file() or digest(target) != expected):
        raise ValueError("Existing APK filename has different contents")
    updated = []
    for lang, folder, label, code_label in (
        ("ja", site, "最新版 ", "Androidの配布用コード: "),
        ("en", site / "en", "Version ", "Android distribution code: "),
    ):
        old_version = old["versionName"]
        new_version = info["versionName"]
        page = folder / "index.html"
        text = page.read_text(encoding="utf-8")
        text = replace_exact(text, old_name, name, 2)
        text = replace_exact(text, label + old_version, label + new_version, 1)
        text = replace_exact(text, f"ImageOverlay {old_version}</h2>", f"ImageOverlay {new_version}</h2>", 1)
        # The update-check feature now legitimately requests Internet permission.
        old_privacy, new_privacy = (
            ("アプリはインターネット通信権限を要求せず、広告・解析・画像送信・クラウド同期を行いません。",
             "更新確認にのみインターネット通信を使用し、広告・解析・画像送信・クラウド同期は行いません。")
            if lang == "ja" else
            ("The app does not request internet permission and has no ads, analytics, image uploads or cloud syncing.",
             "Internet access is used only for update checks; there are no ads, analytics, image uploads or cloud syncing.")
        )
        text = text.replace(old_privacy, new_privacy)
        updated.append((page, text))
        page = folder / "release.html"
        text = page.read_text(encoding="utf-8")
        text = replace_exact(text, old_name, name, 1)
        text = replace_exact(text, f"ImageOverlay {old_version}</h1>", f"ImageOverlay {new_version}</h1>", 1)
        text = replace_exact(text, code_label + str(old_code), code_label + str(code), 1)
        text = replace_exact(text, old["sha256"], expected, 1)
        entries = [line.removeprefix("- ").strip() for line in notes[lang].splitlines() if line.strip()]
        if not entries:
            raise ValueError("Empty notes")
        replacement = "<ul>" + "".join(f"<li>{html.escape(line)}</li>" for line in entries) + "</ul>"
        text, count = re.subn(r"<ul>.*?</ul>(?=<h2>SHA-256</h2>)", lambda _: replacement, text, flags=re.S)
        if count != 1:
            raise ValueError("Unexpected release notes layout")
        updated.append((page, text))
    shutil.copyfile(apk, target)
    shutil.copyfile(metadata, site / "latest.json")
    for page, text in updated:
        page.write_text(text, encoding="utf-8")
    return True


def archive_history(artifact, site, trusted):
    """Record the verified stable version's reviewed bilingual changes for future history."""
    info = json.loads((artifact / "stable/latest.json").read_text(encoding="utf-8"))
    stable_name(info)
    version = info["versionName"]
    planned, revision = app_version(trusted / "android/app/build.gradle.kts")
    if version != planned:
        raise ValueError("Release history does not match the reviewed version")
    changes = load_notes(trusted / f"release-notes/{version}.json", version, revision)
    for lang in ("ja", "en"):
        expected = "\n".join("- " + item[lang].strip() for item in changes)
        if expected != info["releaseNotes"][lang]:
            raise ValueError("Release history differs from the signed distribution notes")
    path = site / "release-history.json"
    history = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(history, list):
        raise ValueError("Expected release history list")
    versions = [entry["versionName"] for entry in history]
    if len(set(versions)) != len(versions):
        raise ValueError("Duplicate release history version")
    record = {"versionName": version, "changes": changes}
    if version in versions:
        if history[versions.index(version)] != record:
            raise ValueError("Existing release history differs")
        return False
    history.append(record)
    path.write_text(json.dumps(history, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return True


def main():
    """Prepare a verified checkout for one non-force Git push."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--artifact", type=Path, required=True)
    parser.add_argument("--site", type=Path, required=True)
    args = parser.parse_args()
    mirror(args.artifact, args.site)
    archive_history(args.artifact, args.site, Path(__file__).resolve().parents[1])


if __name__ == "__main__":
    main()
