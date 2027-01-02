"""Exercise APK policy detection with synthetic manifests and ZIP containers only."""
import sys
import tempfile
import unittest
from pathlib import Path
import xml.etree.ElementTree as ET
import zipfile

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from audit_apk import NS, PACKAGE, manifest_findings, archive_findings

ROOT=Path(__file__).resolve().parents[2]
SOURCE=ROOT/"android/app/src/main/AndroidManifest.xml"

class ManifestPolicyTest(unittest.TestCase):
    """Each test mutates a fresh copy of the approved app manifest."""
    def manifest(self,variant="release"):
        """Construct the expected merged manifest from the checked-in source."""
        root=ET.parse(SOURCE).getroot()
        root.set("package",PACKAGE+(".preview" if variant=="debug" else ""))
        sdk=ET.SubElement(root,"uses-sdk")
        sdk.set(NS+"minSdkVersion","28"); sdk.set(NS+"targetSdkVersion","35")
        app=root.find("application")
        app.set(NS+"debuggable",str(variant=="debug").lower())
        for node in app:
            name=node.get(NS+"name")
            if name and name.startswith("."): node.set(NS+"name",PACKAGE+name)
        return root

    def test_source_and_expected_variants_pass(self):
        """The actual source manifest and both merged variants match the policy."""
        self.assertEqual(manifest_findings(ET.parse(SOURCE).getroot(),"release",source=True),[])
        for variant in ("release","debug"):
            self.assertEqual(manifest_findings(self.manifest(variant),variant),[])

    def test_unapproved_permissions_are_rejected(self):
        """A merged APK must not silently gain permissions beyond the fixed update contract."""
        root=self.manifest()
        for permission in ("ACCESS_NETWORK_STATE","READ_EXTERNAL_STORAGE"):
            ET.SubElement(root,"uses-permission",{NS+"name":"android.permission."+permission})
        self.assertIn("Permission allowlist mismatch",manifest_findings(root,"release")[0])

    def test_update_permission_required_and_activity_not_exported(self):
        """Only the approved Internet permission and private update screen are accepted."""
        root=self.manifest()
        root.remove(next(node for node in root.findall("uses-permission") if node.get(NS+"name") == "android.permission.INTERNET"))
        update=next(node for node in root.findall("application/activity") if node.get(NS+"name") == PACKAGE+".UpdateActivity")
        update.set(NS+"exported","true")
        findings=manifest_findings(root,"release")
        self.assertEqual(len(findings),2)
        self.assertIn("Permission allowlist mismatch",findings[0])
        self.assertIn("Unexpected exported state",findings[1])

    def test_debuggable_backup_and_cleartext_are_rejected_in_release(self):
        """Release debug access and unsafe application settings cannot pass."""
        root=self.manifest()
        for attr in ("debuggable","allowBackup","usesCleartextTraffic","testOnly"):
            root.find("application").set(NS+attr,"true")
        self.assertEqual(len(manifest_findings(root,"release")),4)

    def test_exported_service_and_new_component_are_rejected(self):
        """Only the MAIN/LAUNCHER Activity is exported."""
        root=self.manifest()
        app=root.find("application")
        app.find("service").set(NS+"exported","true")
        ET.SubElement(app,"provider",{NS+"name":"Unexpected",NS+"exported":"true"})
        self.assertEqual(len(manifest_findings(root,"release")),2)

    def test_launcher_cannot_accept_an_unreviewed_deep_link(self):
        """A data URI or non-launcher action must fail the launcher policy."""
        root=self.manifest()
        ET.SubElement(root.find("application/activity/intent-filter"),"data",{NS+"scheme":"example"})
        self.assertIn("Launcher must have only",manifest_findings(root,"release")[0])

class ArchivePolicyTest(unittest.TestCase):
    """Use synthetic ZIP entries to verify archive checks without real signing material."""
    def test_expected_entries_and_license_pass(self):
        """An archive with the expected mandatory entries contains no policy violation."""
        with tempfile.TemporaryDirectory() as tmp:
            apk=Path(tmp)/"test.apk"
            with zipfile.ZipFile(apk,"w") as z:
                for name in ("AndroidManifest.xml","classes.dex","assets/LICENSE"): z.writestr(name,b"test")
            self.assertEqual(archive_findings(apk,b"test"),[])

    def test_secrets_native_libs_and_wrong_license_fail(self):
        """The validator detects secret-shaped filenames, native code and changed license bytes."""
        with tempfile.TemporaryDirectory() as tmp:
            apk=Path(tmp)/"test.apk"
            with zipfile.ZipFile(apk,"w") as z:
                for name in ("AndroidManifest.xml","classes.dex","assets/LICENSE","assets/key.jks","lib/arm64-v8a/extra.so","assets/demo.png"):
                    z.writestr(name,b"synthetic")
            self.assertEqual(len(archive_findings(apk,b"expected")),4)

if __name__=="__main__":
    unittest.main()

