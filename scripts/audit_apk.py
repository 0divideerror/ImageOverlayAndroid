#!/usr/bin/env python3
"""Audit packaged Android manifests and APK contents against the approved channel-specific app security contract."""
import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import subprocess
import xml.etree.ElementTree as ET
import zipfile

NS="{http://schemas.android.com/apk/res/android}"
PACKAGE="io.github.zerodivideerror.imageoverlay"
PERMISSIONS={"android.permission.SYSTEM_ALERT_WINDOW", "android.permission.FOREGROUND_SERVICE",
             "android.permission.FOREGROUND_SERVICE_SPECIAL_USE", "android.permission.POST_NOTIFICATIONS"}
COMPONENTS={"activity": {PACKAGE+".MainActivity":True, PACKAGE+".MySetsActivity":False, PACKAGE+".AboutActivity":False},
            "service": {PACKAGE+".OverlayService":False}}
FORBIDDEN_SUFFIX={".jks",".keystore",".p12",".pfx",".key",".pem",".env"}
COMPONENT_TYPES={"activity","activity-alias","service","receiver","provider"}

def attribute(node,name):
    """Read an Android namespaced attribute without depending on the prefix."""
    return node.get(NS+name)

def qualified_name(name,package):
    """Resolve a component name according to Android manifest naming rules."""
    if name.startswith("."): return package+name
    if "." not in name: return package+"."+name
    return name

def manifest_findings(root,variant,source=False,update_checks=False):
    """Return policy violations; explicitly reject added exported components and permissions."""
    errors=[]
    # The preview feature was reviewed independently from the still-offline stable
    # release. Only the exact INTERNET permission and private UpdateActivity are
    # admitted for this profile; never infer approval from the candidate manifest.
    permissions=PERMISSIONS | ({"android.permission.INTERNET"} if update_checks else set())
    components={kind: dict(names) for kind,names in COMPONENTS.items()}
    if update_checks:
        components["activity"][PACKAGE+".UpdateActivity"]=False
    expected_package=PACKAGE+(".preview" if variant=="debug" else "")
    package=root.get("package") or PACKAGE
    if not source and package!=expected_package: errors.append("Unexpected application ID")
    perms={attribute(n,"name") for n in root if n.tag.startswith("uses-permission")}
    if perms!=permissions: errors.append("Permission allowlist mismatch: "+str(sorted(str(x) for x in perms^permissions)))
    if root.findall("permission") or root.findall("instrumentation") or root.findall("uses-library"):
        errors.append("Unexpected permissions, instrumentation or shared libraries")
    apps=root.findall("application")
    if len(apps)!=1: return errors+["Expected one application"]
    app=apps[0]
    if attribute(app,"allowBackup")!="false": errors.append("Application backup must be disabled")
    if attribute(app,"usesCleartextTraffic")!="false": errors.append("Cleartext traffic must be disabled")
    if attribute(app,"testOnly")=="true": errors.append("APK must not be test-only")
    if not source and (attribute(app,"debuggable")=="true")!=(variant=="debug"):
        errors.append("Debuggable flag does not match build variant")
    if attribute(app,"networkSecurityConfig") is not None:
        errors.append("Unexpected network security configuration")
    seen=set()
    for node in app:
        if node.tag not in COMPONENT_TYPES: continue
        name=qualified_name(attribute(node,"name") or "",package)
        # Classes are under the application namespace, including the debug preview APK.
        expected=components.get(node.tag,{})
        if name not in expected: errors.append("Unexpected component: "+node.tag+" "+name); continue
        if name in seen: errors.append("Duplicate component: "+name)
        seen.add(name)
        if attribute(node,"exported")!=str(expected[name]).lower():
            errors.append("Unexpected exported state: "+name)
        filters=node.findall("intent-filter")
        if name==PACKAGE+".MainActivity":
            if len(filters)!=1 or {attribute(a,"name") for a in filters[0].findall("action")}!={"android.intent.action.MAIN"} or {attribute(c,"name") for c in filters[0].findall("category")}!={"android.intent.category.LAUNCHER"} or filters[0].findall("data"):
                errors.append("Launcher must have only the standard MAIN/LAUNCHER intent filter")
        elif filters: errors.append("Unexpected component intent filter: "+name)
    if seen!={name for names in components.values() for name in names}:
        errors.append("Application component inventory differs from the approved contract")
    if not source:
        sdk=root.find("uses-sdk")
        if sdk is None or attribute(sdk,"minSdkVersion")!="28" or attribute(sdk,"targetSdkVersion")!="35":
            errors.append("SDK levels differ from the approved contract")
    return errors

def archive_findings(apk,license_bytes):
    """Detect unexpected secrets, fixtures, native libraries and missing authoritative license."""
    errors=[]
    with zipfile.ZipFile(apk) as z:
        names=z.namelist()
        if len(set(names))!=len(names): errors.append("Duplicate APK archive entries")
        if not {"AndroidManifest.xml","classes.dex","assets/LICENSE"}.issubset(names):
            errors.append("Required APK entries missing")
        elif z.read("assets/LICENSE")!=license_bytes:
            errors.append("Bundled LICENSE differs from the authoritative license")
        for name in names:
            path=PurePosixPath(name)
            lower=path.name.lower()
            if path.is_absolute() or ".." in path.parts or "\\" in name:
                errors.append("Unsafe archive path: "+name)
            if path.suffix.lower() in FORBIDDEN_SUFFIX or lower in {"store-password","key-password","google-services.json","local.properties","demo.png",".env"} or lower.startswith(".env."):
                errors.append("Unexpected secret or test fixture: "+name)
            if name.startswith("lib/") and name.endswith(".so"):
                errors.append("Unexpected bundled native library: "+name)
    return errors

def main():
    """Collect a machine-readable report and fail closed on any policy violation."""
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--variant",choices=("debug","release"),required=True)
    parser.add_argument("--update-checks",action="store_true",help="Apply the explicitly reviewed update-check manifest inventory")
    parser.add_argument("--apk",type=Path,required=True)
    parser.add_argument("--apkanalyzer",required=True)
    parser.add_argument("--license",type=Path,required=True)
    parser.add_argument("--report",type=Path,required=True)
    args=parser.parse_args()
    manifest=subprocess.check_output([args.apkanalyzer,"manifest","print",str(args.apk)],text=True)
    errors=manifest_findings(ET.fromstring(manifest),args.variant,update_checks=args.update_checks)+archive_findings(args.apk,args.license.read_bytes())
    with args.apk.open("rb") as stream: digest=hashlib.file_digest(stream,"sha256").hexdigest()
    report={"variant":args.variant,"apk":args.apk.name,"sha256":digest,"findings":errors,
            "status":"failed" if errors else "passed","manifest":manifest}
    args.report.parent.mkdir(parents=True,exist_ok=True)
    args.report.write_text(json.dumps(report,indent=2)+"\n")
    print(f"{args.variant} APK audit: {report['status']} ({len(errors)} findings)")
    for error in errors: print(error)
    raise SystemExit(bool(errors))

if __name__=="__main__":
    main()

