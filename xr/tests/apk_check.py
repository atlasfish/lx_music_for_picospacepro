"""Check the contents of an LX Music XR preview APK."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import zipfile
import zlib


BUNDLE = "assets/index.android.bundle"
DEPTH_MODEL = "assets/depth/cover-small-int8.onnx"
DEPTH_SHA256 = "fcf51f1b230362b28690bb9d1809bf0431f29cad20534e3f589bd7285547f20d"
CATALOG_EXIT_FAULT_MARKER = b"LX_CATALOG_EXIT_FAULTS"
CATALOG_EXIT_FAULT_ASSET = "assets/" + CATALOG_EXIT_FAULT_MARKER.decode("ascii")
AUDITION_TRACKS = ("coast.ogg", "egret.ogg", "orbit.ogg")
SCENE_FILES = (
    "blue.jpg", "cape.glb", "catenary.glb", "groove.glb", "kiha32.glb",
    "lanes.glb", "local_line.glb", "local_line.rail", "maple.glb",
    "maple.rail", "mk2_arm.glb", "mk2_pivot.glb", "nebula.glb", "plinth.glb",
    "ridge.glb", "seaside.glb", "seat.glb", "seat.rail",
    "stars.glb", "sunset.jpg", "trackside.glb", "trackworks.glb",
    "visibility.lut", "wave.glb",
)
PROBE_MARKERS = (
    b"LX test entry active",
    b"LX fixture ready",
    b"http://127.0.0.1:29652/fixture",
    b"LX_CATALOG_LAB_V1",
    b"lx_catalog_cabinet",
)


def check_apk(path, require_depth=False):
    issues = []
    result = {"apk": str(path), "sha256": None, "bytes": None, "issues": issues}
    try:
        with path.open("rb") as source:
            digest = hashlib.sha256()
            for chunk in iter(lambda: source.read(1024 * 1024), b""):
                digest.update(chunk)
            result["sha256"] = digest.hexdigest()
            result["bytes"] = source.tell()
            with zipfile.ZipFile(source) as apk:
                inspect_contents(apk, result, require_depth)
    except (OSError, ValueError, RuntimeError, zipfile.BadZipFile, zlib.error) as error:
        issues.append(str(error))
    result["ok"] = not issues
    return result


def inspect_contents(apk, result, require_depth=False):
    issues = result["issues"]
    entries = {entry.filename: entry for entry in apk.infolist() if not entry.is_dir()}
    if len(entries) != sum(not entry.is_dir() for entry in apk.infolist()):
        issues.append("APK contains duplicate ZIP entry names")

    libraries = [
        name for name in entries
        if name.startswith("lib/") and name.endswith(".so") and name.count("/") >= 2
    ]
    architectures = sorted({name.split("/")[1] for name in libraries})
    result["architectures"] = architectures
    if architectures != ["arm64-v8a"]:
        issues.append("Expected arm64-v8a as the sole native ABI")
    for name in libraries:
        if name.startswith("lib/arm64-v8a/"):
            with apk.open(name) as entry:
                header = entry.read(20)
            # ELF64, little-endian, e_machine = EM_AARCH64.
            if header[:6] != b"\x7fELF\x02\x01" or header[18:20] != b"\xb7\x00":
                issues.append(f"Invalid ARM64 ELF header: {name}")

    required = [
        "AndroidManifest.xml", "classes.dex", BUNDLE, "assets/room-colors.json",
        "assets/licenses/Apache-2.0.txt", "assets/licenses/NOTICE.md",
        "assets/listening/coast.png", "assets/listening/egret.png",
        *(f"assets/listening/{name}" for name in AUDITION_TRACKS),
        *(f"assets/space/{name}" for name in SCENE_FILES),
    ]
    if require_depth or DEPTH_MODEL in entries:
        required.extend([DEPTH_MODEL, "lib/arm64-v8a/libonnxruntime.so",
                         "lib/arm64-v8a/libonnxruntime4j_jni.so",
                         "assets/licenses/ONNX-Runtime-LICENSE.txt",
                         "assets/licenses/ONNX-Runtime-ThirdPartyNotices.txt"])
        if DEPTH_MODEL in entries:
            if entries[DEPTH_MODEL].compress_type != zipfile.ZIP_STORED:
                issues.append("Depth model must be stored uncompressed for openFd")
            with apk.open(DEPTH_MODEL) as weights:
                digest = hashlib.sha256()
                for chunk in iter(lambda: weights.read(1024 * 1024), b""):
                    digest.update(chunk)
                result["depth_sha256"] = digest.hexdigest()
                if result["depth_sha256"] != DEPTH_SHA256:
                    issues.append("Depth model hash mismatch")
        if any(name.startswith("assets/depth/") and name != DEPTH_MODEL for name in entries):
            issues.append("Unexpected depth asset")
    result["required_entries"] = len(required)
    for name in required:
        if name not in entries or entries[name].file_size == 0:
            issues.append(f"Missing or empty entry: {name}")

    for track in AUDITION_TRACKS:
        name = f"assets/listening/{track}"
        if name in entries:
            with apk.open(name) as entry:
                if entry.read(4) != b"OggS":
                    issues.append(f"Invalid Ogg header: {name}")

    if BUNDLE in entries:
        bundle = apk.read(BUNDLE)
        result["bundle_bytes"] = len(bundle)
        found = [
            marker.decode("ascii") for marker in PROBE_MARKERS
            if marker in bundle or marker.decode("ascii").encode("utf-16le") in bundle
        ]
        result["probe_markers"] = found
        if found:
            issues.append("React Native bundle contains test fixture markers")

    fault_asset_present = CATALOG_EXIT_FAULT_ASSET in entries
    result["catalog_exit_fault_asset_present"] = fault_asset_present
    if fault_asset_present:
        issues.append(f"APK contains catalog exit fault asset: {CATALOG_EXIT_FAULT_ASSET}")

    fault_dex_entries = sorted(
        name for name in entries
        if re.fullmatch(r"classes[0-9]*\.dex", name)
        and CATALOG_EXIT_FAULT_MARKER in apk.read(name)
    )
    result["catalog_exit_fault_dex_entries"] = fault_dex_entries
    for name in fault_dex_entries:
        issues.append(f"DEX contains catalog exit fault marker: {name}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--require-depth", action="store_true", help="Verify the focus-cover model and native runtime")
    args = parser.parse_args()
    result = check_apk(args.apk, require_depth=args.require_depth)
    print(json.dumps(result, indent=2))
    return 0 if result["ok"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
