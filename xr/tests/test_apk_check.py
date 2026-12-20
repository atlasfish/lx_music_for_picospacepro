"""Exercise the preview APK checker with small ZIP fixtures."""

import hashlib
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile

from apk_check import SCENE_FILES, DEPTH_MODEL, check_apk


BUNDLE = "assets/index.android.bundle"
RIDGE = "assets/space/ridge.glb"
ARM64_LIBRARY = "lib/arm64-v8a/libpreview.so"
ARM64_ELF = b"\x7fELF\x02\x01" + b"\x00" * 12 + b"\xb7\x00"


class ApkCheckTest(unittest.TestCase):
    def setUp(self):
        directory = TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.apk = Path(directory.name) / "preview.apk"
        self.entries = {
            "AndroidManifest.xml": b"manifest",
            "classes.dex": b"dex",
            BUNDLE: b"preview bundle",
            "assets/room-colors.json": b"{}",
            "assets/licenses/Apache-2.0.txt": b"Apache License",
            "assets/licenses/NOTICE.md": b"Credits",
            "assets/listening/coast.png": b"cover",
            "assets/listening/egret.png": b"cover",
            "assets/listening/coast.ogg": b"OggS",
            "assets/listening/egret.ogg": b"OggS",
            "assets/listening/orbit.ogg": b"OggS",
            **{f"assets/space/{name}": b"scene" for name in SCENE_FILES},
            ARM64_LIBRARY: ARM64_ELF,
        }

    def write_fixture(self):
        with ZipFile(self.apk, "w") as archive:
            for name, data in self.entries.items():
                archive.writestr(name, data)

    def assert_rejected(self, issue):
        result = check_apk(self.apk)
        self.assertFalse(result["ok"])
        self.assertEqual(result["issues"], [issue])
        return result

    def test_accepts_arm64_preview(self):
        self.entries["classes2.dex"] = b"secondary dex"
        self.write_fixture()
        result = check_apk(self.apk)
        self.assertTrue(result["ok"], result["issues"])
        self.assertEqual(result["architectures"], ["arm64-v8a"])
        self.assertEqual(result["probe_markers"], [])
        self.assertFalse(result["catalog_exit_fault_asset_present"])
        self.assertEqual(result["catalog_exit_fault_dex_entries"], [])
        contents = self.apk.read_bytes()
        self.assertEqual(result["bytes"], len(contents))
        self.assertEqual(result["sha256"], hashlib.sha256(contents).hexdigest())

    def test_detects_missing_or_extra_focus_assets(self):
        self.write_fixture()
        self.assertIn(f"Missing or empty entry: {DEPTH_MODEL}", check_apk(self.apk, True)["issues"])
        self.entries[DEPTH_MODEL] = b"not the model"
        self.entries["assets/depth/private-example.jpg"] = b"fixture"
        self.write_fixture()
        issues = check_apk(self.apk)["issues"]
        self.assertIn("Depth model hash mismatch", issues)
        self.assertIn("Unexpected depth asset", issues)

    def test_rejects_each_probe_marker_in_either_encoding(self):
        markers = (
            "LX test entry active",
            "LX fixture ready",
            "http://127.0.0.1:29652/fixture",
            "LX_CATALOG_LAB_V1",
            "lx_catalog_cabinet",
        )
        for marker in markers:
            for encoding in ("ascii", "utf-16le"):
                with self.subTest(marker=marker, encoding=encoding):
                    self.entries[BUNDLE] = b"prefix:" + marker.encode(encoding) + b":suffix"
                    self.write_fixture()
                    result = self.assert_rejected(
                        "React Native bundle contains test fixture markers"
                    )
                    self.assertEqual(result["probe_markers"], [marker])

    def test_rejects_catalog_exit_fault_asset(self):
        asset = "assets/LX_CATALOG_EXIT_FAULTS"
        self.entries[asset] = b""
        self.write_fixture()
        result = self.assert_rejected(f"APK contains catalog exit fault asset: {asset}")
        self.assertTrue(result["catalog_exit_fault_asset_present"])
        self.assertEqual(result["catalog_exit_fault_dex_entries"], [])

    def test_rejects_catalog_exit_fault_marker_in_each_dex(self):
        for name in ("classes.dex", "classes2.dex", "classes10.dex"):
            with self.subTest(name=name):
                original = self.entries.get(name)
                self.entries[name] = b"prefix:LX_CATALOG_EXIT_FAULTS:suffix"
                self.write_fixture()
                result = self.assert_rejected(f"DEX contains catalog exit fault marker: {name}")
                self.assertFalse(result["catalog_exit_fault_asset_present"])
                self.assertEqual(result["catalog_exit_fault_dex_entries"], [name])
                if original is None:
                    del self.entries[name]
                else:
                    self.entries[name] = original

    def test_rejects_wrong_abi(self):
        del self.entries[ARM64_LIBRARY]
        self.entries["lib/x86_64/libpreview.so"] = b"x86 library"
        self.write_fixture()
        result = self.assert_rejected("Expected arm64-v8a as the sole native ABI")
        self.assertEqual(result["architectures"], ["x86_64"])

    def test_rejects_an_additional_abi(self):
        self.entries["lib/x86_64/libpreview.so"] = b"x86 library"
        self.write_fixture()
        result = self.assert_rejected("Expected arm64-v8a as the sole native ABI")
        self.assertEqual(result["architectures"], ["arm64-v8a", "x86_64"])

    def test_rejects_non_arm64_elf_in_arm64_directory(self):
        self.entries[ARM64_LIBRARY] = ARM64_ELF[:18] + b"\x3e\x00"
        self.write_fixture()
        self.assert_rejected(f"Invalid ARM64 ELF header: {ARM64_LIBRARY}")

    def test_requires_ridge_model(self):
        del self.entries[RIDGE]
        self.write_fixture()
        self.assert_rejected(f"Missing or empty entry: {RIDGE}")

    def test_requires_licenses(self):
        for entry in ("assets/licenses/NOTICE.md", "assets/licenses/Apache-2.0.txt"):
            with self.subTest(entry=entry):
                data = self.entries.pop(entry)
                self.write_fixture()
                self.assert_rejected(f"Missing or empty entry: {entry}")
                self.entries[entry] = data

    def test_rejects_invalid_ogg_header(self):
        track = "assets/listening/coast.ogg"
        self.entries[track] = b"RIFF"
        self.write_fixture()
        self.assert_rejected(f"Invalid Ogg header: {track}")

    def test_rejects_duplicate_zip_entries(self):
        self.write_fixture()
        with ZipFile(self.apk, "a") as archive:
            with self.assertWarns(UserWarning):
                archive.writestr(BUNDLE, b"another preview bundle")
        self.assert_rejected("APK contains duplicate ZIP entry names")


if __name__ == "__main__":
    unittest.main()
