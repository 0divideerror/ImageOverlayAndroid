#!/usr/bin/env python3
"""Generate bilingual user-facing release assets from reviewed, versioned change records."""
import argparse
import hashlib
import json
import re
from pathlib import Path

ROOT=Path(__file__).resolve().parents[1]
CATEGORIES={
    "feature":("新機能","Features"),
    "fix":("不具合修正","Fixes"),
    "security":("セキュリティ","Security"),
    "documentation":("ドキュメント","Documentation"),
}

def app_version(build_file):
    """Read the single literal versionName/versionCode and reject ambiguous build settings."""
    text=build_file.read_text(encoding="utf-8")
    names=re.findall(r'^\s*versionName\s*=\s*"([0-9]+\.[0-9]+\.[0-9]+)"\s*$',text,re.M)
    codes=re.findall(r'^\s*versionCode\s*=\s*([1-9][0-9]*)\s*$',text,re.M)
    if len(names)!=1 or len(codes)!=1 or int(codes[0])>2100000000:
        raise ValueError("Expected exactly one valid application version")
    return names[0],int(codes[0])

def version_key(version):
    """Compare numeric release components without lexicographic ordering."""
    if not isinstance(version, str) or not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise ValueError("Invalid release version")
    return tuple(map(int, version.split(".")))


def preview_base(planned, history):
    """Keep a prepared future version; otherwise use the next published stable patch."""
    target = version_key(planned)
    stable = [version_key(item["tag_name"][1:]) for item in history
              if not item["draft"] and not item["prerelease"]
              and re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", item["tag_name"])]
    if stable:
        major, minor, patch = max(stable)
        target = max(target, (major, minor, patch + 1))
    return ".".join(map(str, target))


def load_notes(path,version,code):
    """Ensure the reviewed note record matches the app exactly and provides both languages."""
    data=json.loads(path.read_text(encoding="utf-8"))
    if set(data)!={"versionName","versionCode","changes"} or data["versionName"]!=version or type(data["versionCode"]) is not int or data["versionCode"]!=code:
        raise ValueError("Release notes must match the application version")
    changes=data["changes"]
    if not isinstance(changes,list) or not changes or len(changes)>50:
        raise ValueError("Expected 1–50 changes")
    for item in changes:
        if not isinstance(item,dict) or set(item)!={"category","ja","en"} or item["category"] not in CATEGORIES:
            raise ValueError("Invalid change category or fields")
        for locale in ("ja","en"):
            val=item[locale]
            if not isinstance(val,str) or not val.strip() or len(val)>500 or any(c in val for c in "\r\n<>"):
                raise ValueError("Each translation must be one plain-text change")
    return changes

def markdown(changes,locale):
    """Group change records in a stable, localized order; preserve source wording."""
    index=0 if locale=="ja" else 1
    sections=[]
    for category,labels in CATEGORIES.items():
        lines=[f"- {change[locale].strip()}" for change in changes if change["category"]==category]
        if lines: sections.append("## "+labels[index]+"\n\n"+"\n".join(lines))
    return "\n\n".join(sections)+"\n"

def generate(root,out,tag=None,apk=None):
    """Write reusable Markdown and optional verified-artifact metadata, never publishing by itself."""
    version,code=app_version(root/"android/app/build.gradle.kts")
    if tag is not None and tag!=f"v{version}":
        raise ValueError("Release tag does not match versionName")
    changes=load_notes(root/f"release-notes/{version}.json",version,code)
    out.mkdir(parents=True,exist_ok=True)
    bodies={locale:markdown(changes,locale) for locale in ("ja","en")}
    for locale,body in bodies.items():
        (out/f"release-notes.{locale}.md").write_text(f"# ImageOverlay {version}\n\n"+body,encoding="utf-8")
    sections=f"# ImageOverlay {version}\n\n## 日本語\n\n"+bodies["ja"]+"\n## English\n\n"+bodies["en"]
    (out/"release-notes.md").write_text(sections,encoding="utf-8")
    if apk is not None:
        expected=f"ImageOverlay-{version}.apk"
        if apk.name!=expected or not apk.is_file() or apk.stat().st_size==0:
            raise ValueError(f"Expected nonempty, versioned signed APK: {expected}")
        with apk.open("rb") as stream:
            sha=hashlib.file_digest(stream,"sha256").hexdigest()
        info={"versionName":version,"versionCode":code,"apkUrl":expected,"sha256":sha,
              "releaseNotes":{locale:"\n".join("- "+change[locale].strip() for change in changes) for locale in ("ja","en")}}
        (out/"latest.json").write_text(json.dumps(info,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")

def main():
    """Validate the current notes and generate artifacts for CI."""
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out",type=Path,required=True)
    parser.add_argument("--tag")
    parser.add_argument("--apk",type=Path,help="APK already signed and verified by the release build")
    args=parser.parse_args()
    if args.apk and not args.tag:
        parser.error("--apk requires the matching --tag")
    generate(ROOT,args.out,args.tag,args.apk)

if __name__=="__main__":
    main()
