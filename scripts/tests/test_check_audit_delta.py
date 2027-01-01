"""Regression coverage for scope, delta, exception and malformed-report checks."""
import json
from datetime import date
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from check_audit_delta import assess, exceptions, findings, inventory


class AuditPolicyTest(unittest.TestCase):
    """Ensure existing build debt never hides newly introduced or packaged findings."""

    def setUp(self):
        self.temp = TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.build = ("Maven", "g:a", "1", "GHSA-a", "build")
        self.app = (*self.build[:-1], "app")
        self.fixture = ("PyPI", "pillow", "13.0.0", "GHSA-b", "ci-fixture")

    def write(self, name, data):
        """Write an isolated test input."""
        path = self.root / name
        path.write_text(data)
        return path

    def test_formatter_dependencies_retain_any_apk_scope(self):
        """A shared artifact must still trigger the unconditional APK gate."""
        lock = self.write("gradle.lockfile", "g:cli:1=ktlint\ng:a:1=ktlint,_app_releaseRuntimeClasspath\n")
        self.assertEqual(inventory(lock), {("g:cli", "1"): {"build"}, ("g:a", "1"): {"app", "build"}})
        self.assertFalse(assess(None, {self.build, self.app}, {self.build}))

    def test_ordinary_pr_allows_unchanged_build_debt(self):
        self.assertTrue(assess({self.build}, {self.build}, set()))

    def test_new_build_finding_blocks(self):
        self.assertFalse(assess(set(), {self.build}, set()))

    def test_existing_application_finding_blocks(self):
        self.assertFalse(assess({self.app}, {self.app}, set()))

    def test_scope_promotion_blocks_even_for_same_advisory(self):
        self.assertFalse(assess({self.build}, {self.app}, set()))

    def test_version_change_to_still_vulnerable_version_blocks(self):
        changed = ("Maven", "g:a", "2", "GHSA-a", "build")
        self.assertFalse(assess({self.build}, {changed}, set()))

    def test_dependabot_must_improve_unaccepted_findings(self):
        self.assertFalse(assess({self.build}, {self.build}, set(), require_improvement=True))
        self.assertTrue(assess({self.build}, set(), set(), require_improvement=True))
        self.assertTrue(assess(set(), set(), set(), require_improvement=True))

    def test_standalone_audit_requires_all_findings_to_be_addressed(self):
        self.assertFalse(assess(None, {self.build}, set()))
        self.assertTrue(assess(None, {self.fixture}, {self.fixture}))

    def test_exception_is_version_and_scope_specific_and_expires(self):
        row = dict(zip(("ecosystem", "package", "version", "advisory", "scope"), self.fixture))
        row.update(expires="2027-01-31", reason="CI only")
        path = self.write("exceptions.json", json.dumps([row]))
        self.assertEqual({self.fixture}, exceptions(path, date(2026, 12, 31)))
        self.assertEqual(set(), exceptions(path, date(2027, 2, 1)))
        row["scope"] = "app"
        with self.assertRaises(ValueError):
            exceptions(self.write("exceptions.json", json.dumps([row])), date(2026, 12, 31))

    def test_inventory_classifies_all_resolved_scopes(self):
        lock = self.write("gradle.lockfile", "g:a:1=buildscript_,_app_releaseRuntimeClasspath,_app_debugUnitTestRuntimeClasspath\n")
        self.assertEqual({("g:a", "1"): {"build", "app", "test"}}, inventory(lock))

    def test_unknown_configuration_fails_closed(self):
        with self.assertRaises(ValueError):
            inventory(self.write("gradle.lockfile", "g:a:1=unknown\n"))

    def test_findings_deduplicate_repeated_scanner_results(self):
        lock = self.write("gradle.lockfile", "g:a:1=buildscript_\n")
        package = {"package": {"ecosystem": "Maven", "name": "g:a", "version": "1"}, "vulnerabilities": [{"id": "GHSA-a"}]}
        result = {"packages": [package]}
        report = self.write("head.json", json.dumps({"results": [result, result]}))
        self.assertEqual({self.build}, findings(report, lock))

    def test_unresolved_coordinate_fails_closed(self):
        lock = self.write("gradle.lockfile", "g:b:1=buildscript_\n")
        package = {"package": {"ecosystem": "Maven", "name": "g:a", "version": "1"}, "vulnerabilities": [{"id": "GHSA-a"}]}
        report = self.write("head.json", json.dumps({"results": [{"packages": [package]}]}))
        with self.assertRaises(KeyError):
            findings(report, lock)
