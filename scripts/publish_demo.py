#!/usr/bin/env python3
"""Publish verified, reusable emulator media to both README and usage guides."""
import json
from pathlib import Path

ROOT=Path(__file__).resolve().parents[1]
DEMO=ROOT/"docs/demo"
# Stable relative paths and bilingual captions can also be consumed by a future Pages site.
MEDIA=[
    ("empty","empty-preview.png",None,None,"空の画像選択欄","Empty image selection preview"),
    ("picker","picker.png",None,None,"Androidの画像選択画面","Android image picker"),
    ("crop","crop.png","crop.gif","demo.mp4","トリミング・表示範囲","Cropping and visible region"),
    ("pages","pagination.png","pages.gif","demo.mp4","ページ分割と重なり","Pagination and page overlap"),
    ("zoom","zoom.png","zoom.gif","demo.mp4","プレビューの拡大","Zooming the editing preview"),
    ("overlay","overlay.png","overlay.gif","demo.mp4","他のアプリの上に表示","Displaying over another app"),
    ("sets","my-sets.png","my-sets.gif","my-sets.mp4","マイセットの保存・復元","Saving and restoring My Sets"),
    ("controls","controls.png",None,None,"ページ送り操作","Overlay page controls"),
    ("page2","page2.png",None,None,"2ページ目の表示","Second page displayed"),
    ("set-detail","my-set-detail.png",None,None,"マイセットの詳細プレビュー","My Set detail preview"),
]

def replace_section(path, key, content):
    """Replace exactly one marked section and reject a malformed template."""
    start,end=f"<!-- {key}:start -->",f"<!-- {key}:end -->"
    text=path.read_text(encoding="utf-8")
    if text.count(start)!=1 or text.count(end)!=1:
        raise ValueError(f"Missing or duplicate markers in {path}: {key}")
    before,rest=text.split(start,1)
    _,after=rest.split(end,1)
    path.write_text(before+start+"\n"+content.strip()+"\n"+end+after,encoding="utf-8")

def validate_media():
    """Ensure the complete capture exists before changing any documentation."""
    files={"demo.gif","demo.mp4"} | {f for row in MEDIA for f in row[1:4] if f}
    for name in files:
        path=DEMO/name
        if not path.is_file() or path.stat().st_size<1000:
            raise ValueError(f"Missing or empty capture: {name}")
    return sorted(files)

def picture(path, alt, prefix, width=230):
    """Return a GitHub-compatible image tag with explicit alt text and width."""
    return f'<img src="{prefix}{path}" width="{width}" alt="{alt}">'

def publish():
    """Create a fully local media index and synchronize the two documentation languages."""
    files=validate_media()
    data={"schemaVersion":1,"source":"Android 15 emulator; actual debug app UI; synthetic fixture",
          "uiLanguage":"ja","files":files,"media":[{"id":key,"screenshot":png,"animation":gif,"video":mp4,
               "caption":{"ja":ja,"en":en}} for key,png,gif,mp4,ja,en in MEDIA]}
    (DEMO/"manifest.json").write_text(json.dumps(data,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    by_key={row[0]:row for row in MEDIA}
    for locale,readme,index in (("ja","README.md",4),("en","README.en.md",5)):
        is_ja=locale=="ja"
        guide=ROOT/f"docs/usage.{locale}.md"
        summary="<p align=\"center\">\n"+"\n".join(
            "  "+picture(by_key[k][1],by_key[k][index],"docs/demo/") for k in ("crop","overlay","sets")
        )+"\n</p>\n\n"
        summary+='<p align="center">\n  '+picture("demo.gif","操作デモ" if is_ja else "App demonstration","docs/demo/",320)+'\n</p>\n\n'
        summary+=("[操作動画（MP4）](docs/demo/demo.mp4) · [マイセット動画](docs/demo/my-sets.mp4) · [操作別のデモ](docs/usage.ja.md)" if is_ja else
                  "[Screen recording (MP4)](docs/demo/demo.mp4) · [My Sets recording](docs/demo/my-sets.mp4) · [Step-by-step demos](docs/usage.en.md)")
        summary+="\n\n"+("Android 15エミュレーターの実際のアプリ画面です。画像はデモ用の架空のチェックリストです。" if is_ja else
                             "Recorded from the actual Android 15 emulator app using a fictional checklist. UI labels in the recordings are Japanese.")
        replace_section(ROOT/readme,"demo",summary)
        for section,keys in (("select",("empty","picker")),("crop",("crop","zoom")),("pages",("pages",)),("overlay",("overlay","controls","page2")),("sets",("sets","set-detail"))):
            parts=[]
            for key in keys:
                row=by_key[key]; label=row[index]
                parts.append(f"**{label}**\n\n"+picture(row[2] or row[1],label,"demo/",320))
                if row[2]:
                    parts.append(f"[{'スクリーンショット' if is_ja else 'Screenshot'}](demo/{row[1]}) · [{'動画' if is_ja else 'Video'}](demo/{row[3]})")
            replace_section(guide,section,"\n\n".join(parts))
    print(f"Published {len(files)} reusable screenshots and recordings in both languages.")

if __name__=="__main__":
    publish()
