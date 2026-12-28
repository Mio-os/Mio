#!/usr/bin/env python3
"""Positive & negative unit tests for Mio release version & workflow guardrails."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOLS_DIR.parent
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

import release_version as rv


class ReleaseVersionTests(unittest.TestCase):
    def test_parse_tag_and_monotonic_android_version_code(self) -> None:
        a1 = rv.parse_release_tag("v0.2.0-alpha.1")
        b1 = rv.parse_release_tag("v0.2.0-beta.1")
        b2 = rv.parse_release_tag("0.2.0-beta.2")
        rc1 = rv.parse_release_tag("v0.2.0-rc.1")
        rel = rv.parse_release_tag("v0.2.0")
        nxt = rv.parse_release_tag("v0.2.1")

        self.assertEqual(b2.tag, "v0.2.0-beta.2")
        self.assertEqual(b2.version, "0.2.0-beta.2")
        self.assertEqual(b2.channel, "beta")
        self.assertTrue(b2.is_prerelease)
        self.assertEqual(rel.channel, "stable")
        self.assertFalse(rel.is_prerelease)
        self.assertEqual(rv.parse_release_tag("v0.2.0", "beta").channel, "beta")
        self.assertGreater(a1.version_code, 1)
        self.assertLess(a1.version_code, b1.version_code)
        self.assertLess(b1.version_code, b2.version_code)
        self.assertLess(b2.version_code, rc1.version_code)
        self.assertLess(rc1.version_code, rel.version_code)
        self.assertLess(rel.version_code, nxt.version_code)

        for bad in ("", "release-1", "v0.2", "v01.0.0", "v0.2.0;rm -rf /", "v999.0.0"):
            with self.assertRaises(ValueError, msg=f"should reject invalid tag {bad!r}"):
                rv.parse_release_tag(bad)

        with self.assertRaises(ValueError):
            rv.parse_release_tag("v0.2.0", "nightly")

    def test_apply_desktop_version_updates_only_package_version(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "desktop/src-tauri").mkdir(parents=True)
            (root / "desktop/package.json").write_text(
                json.dumps({"name": "mio-desktop", "version": "0.1.0"}) + "\n",
                encoding="utf-8",
            )
            (root / "desktop/src-tauri/tauri.conf.json").write_text(
                json.dumps({"productName": "Mio Desktop", "version": "0.1.0"}) + "\n",
                encoding="utf-8",
            )
            (root / "desktop/src-tauri/Cargo.toml").write_text(
                '[package]\nname = "mio-desktop"\nversion = "0.1.0"\n\n'
                '[dependencies]\ntauri = { version = "2", features = [] }\n',
                encoding="utf-8",
            )

            rv.apply_desktop_version(root, "0.2.0-beta.3")

            self.assertEqual(
                json.loads((root / "desktop/package.json").read_text(encoding="utf-8"))["version"],
                "0.2.0-beta.3",
            )
            self.assertEqual(
                json.loads((root / "desktop/src-tauri/tauri.conf.json").read_text(encoding="utf-8"))["version"],
                "0.2.0-beta.3",
            )
            cargo_txt = (root / "desktop/src-tauri/Cargo.toml").read_text(encoding="utf-8")
            self.assertIn('version = "0.2.0-beta.3"', cargo_txt)
            self.assertIn('tauri = { version = "2", features = [] }', cargo_txt)

    def test_cli_survives_windows_cp1252_locale(self) -> None:
        import os
        import subprocess

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "desktop/src-tauri").mkdir(parents=True)
            (root / "desktop/package.json").write_text('{"name":"mio-desktop","version":"0.1.0"}\n', encoding="utf-8")
            (root / "desktop/src-tauri/tauri.conf.json").write_text('{"version":"0.1.0"}\n', encoding="utf-8")
            (root / "desktop/src-tauri/Cargo.toml").write_text('[package]\nname = "mio-desktop"\nversion = "0.1.0"\n', encoding="utf-8")
            env = os.environ.copy()
            env["PYTHONIOENCODING"] = "cp1252"
            env.pop("PYTHONUTF8", None)
            proc = subprocess.run(
                [sys.executable, str(TOOLS_DIR / "release_version.py"), "apply-desktop-version", "--version", "0.2.0-beta.1", "--root", str(root)],
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 0, f"CLI failed under cp1252: {proc.stderr}")
            self.assertIn("0.2.0-beta.1", proc.stdout)

    def test_release_workflow_enforces_formal_android_signing_and_dual_triggers(self) -> None:
        wf = (REPO_ROOT / ".github/workflows/release.yml").read_text(encoding="utf-8")
        self.assertIn("workflow_dispatch:", wf)
        self.assertIn('- "v*"', wf)
        self.assertIn("ANDROID_KEYSTORE_BASE64", wf)
        self.assertIn("-PmioRequireReleaseSigning=true", wf)
        self.assertIn("CN=Android Debug", wf)
        self.assertIn("desktop/scripts/build-portable.ps1", wf)
        self.assertIn("website/scripts/publish-release.mjs", wf)
        sh_bytes = (REPO_ROOT / "core-rs/scripts/build-android-so.sh").read_bytes()
        self.assertNotIn(b"\r\n", sh_bytes, "build-android-so.sh must use LF line endings")
        gradlew_bytes = (REPO_ROOT / "android/gradlew").read_bytes()
        self.assertNotIn(b"\r\n", gradlew_bytes, "android/gradlew must use LF line endings for Linux CI")


if __name__ == "__main__":
    suite = unittest.defaultTestLoader.loadTestsFromModule(sys.modules[__name__])
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    raise SystemExit(0 if result.wasSuccessful() else 1)
