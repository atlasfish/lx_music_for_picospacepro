"""Verify that Lab scene reveals keep automatic eye height fixed after entry."""

import argparse
from dataclasses import dataclass
import json
from math import isclose, isfinite
from pathlib import Path
import re


OFFSETS = {"TRAIN": 0.10, "RAIN": 0.05, "HYPER": 0.0}
SCENE = r"(?P<scene>TRAIN|RAIN|HYPER)"
NUMBER = r"[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[Ee][+-]?[0-9]+)?"
ROOT = rf"rootY=(?P<root>{NUMBER})"
ROOM = re.compile(r"^(?:.*\s)?(?:[VDIWEF]/)?LXRoom(?:\(\s*\d+\))?\s*:\s*(.*)$")
MARKERS = {
    "entry": re.compile(rf"view height entry scene={SCENE} locked=(?:true|false) "
                        rf"eyeY=(?P<eye>{NUMBER}) trim=(?P<trim>[+-]?\d+) {ROOT}"),
    "opening": re.compile(rf"portal opening {SCENE} from=(?:ROOM|TRAIN|RAIN|HYPER)"),
    "shown": re.compile(rf"view height shown scene={SCENE} {ROOT}"),
    "ready": re.compile(rf"stage ready {SCENE} ms=\d+"),
    "stable": re.compile(rf"view height stable scene={SCENE} {ROOT}"),
    "trim": re.compile(rf"view height trim scene={SCENE} cm=(?P<trim>[+-]?\d+)"),
    "calibration": re.compile(rf"view height calibration scene={SCENE} "
                              r"manual=(?P<manual>true|false) locked=(?P<locked>true|false)"),
    "applied": re.compile(rf"view height applied scene={SCENE} trim=(?P<trim>[+-]?\d+) {ROOT}"),
}
EXIT_INTENT = re.compile(r"stage exit intent from=(?:ROOM|TRAIN|RAIN|HYPER) target=(?:TRAIN|RAIN|HYPER)")
CANCELLED = re.compile(rf"view height cancel(?:led|ed) scene={SCENE}")
UNLOADED = re.compile(rf"sceneMemory event=unloaded-{SCENE} worlds=0(?:\s.*)?")
SURFACE_RESET = re.compile(r"sceneMemory event=surfaceReset worlds=0(?:\s.*)?")
PHASES = {"opening": "entry", "shown": "opening", "ready": "shown", "stable": "ready"}
DISPLAYED = ("shown", "ready", "stable")


@dataclass
class Reveal:
    scene: str
    entry_root: float
    phase: str = "entry"
    manual: bool = False
    interrupted: bool = False
    adjustment: str | None = None
    trim: int | None = None
    applied_root: float | None = None


def same_height(first, second):
    return isclose(first, second, rel_tol=0, abs_tol=0.001)


def verify(lines, *, require_all=False):
    """Return completed scenes, interrupted attempts and numbered issues."""
    issues = []
    completed, interrupted = [], []
    reveal = None

    def finish(line):
        if reveal is None:
            return
        if reveal.phase == "stable" or (reveal.phase == "ready" and reveal.manual):
            completed.append(reveal.scene)
        elif reveal.interrupted:
            interrupted.append(reveal.scene)
        else:
            missing = "stable height" if reveal.phase == "ready" else "a completed reveal"
            issues.append(f"Line {line}: {reveal.scene} has no {missing}")

    line = 0
    for line, row in enumerate(lines, 1):
        message = row.strip()
        if prefix := ROOM.fullmatch(message):
            message = prefix[1]
        if message == "stage stopped" or EXIT_INTENT.fullmatch(message):
            if reveal is not None:
                reveal.interrupted = True
                reveal.adjustment = None
            continue
        if message == "stage exited" or SURFACE_RESET.fullmatch(message):
            if reveal is not None and (message != "stage exited" or reveal.phase != "ready"):
                reveal.interrupted = True
            finish(line)
            reveal = None
            continue
        if cancelled := CANCELLED.fullmatch(message):
            if reveal is not None and reveal.scene == cancelled["scene"]:
                reveal.interrupted = True
                finish(line)
                reveal = None
            continue
        if unloaded := UNLOADED.fullmatch(message):
            if reveal is not None and reveal.scene == unloaded["scene"]:
                finish(line)
                reveal = None
            continue
        if not message.startswith(("view height ", "portal opening ", "stage ready ")):
            continue
        for event, pattern in MARKERS.items():
            match = pattern.fullmatch(message)
            if match:
                break
        else:
            issues.append(f"Line {line}: malformed height or reveal marker")
            continue
        scene = match["scene"]
        if event == "calibration" and match["manual"] == "false":
            issues.append(f"Line {line}: {scene} performed automatic calibration after entry")
            continue
        if event == "entry":
            finish(line)
            root = float(match["root"])
            eye = float(match["eye"])
            expected = eye - OFFSETS[scene] - int(match["trim"]) / 100
            if not isfinite(root) or not isfinite(eye) or not same_height(root, expected):
                issues.append(f"Line {line}: {scene} entry height does not match the eye height and trim")
            reveal = Reveal(scene, root)
            continue
        if reveal is None or reveal.scene != scene:
            issues.append(f"Line {line}: {scene} {event} has no matching entry")
            continue
        if event in PHASES:
            if reveal.phase != PHASES[event]:
                issues.append(f"Line {line}: {scene} {event} must follow {PHASES[event]}")
                continue
            if event in ("shown", "stable"):
                root = float(match["root"])
                expected = reveal.entry_root
                if event == "stable" and reveal.applied_root is not None:
                    expected = reveal.applied_root
                if not isfinite(root) or not same_height(root, expected):
                    issues.append(f"Line {line}: {scene} {event} height changed from {expected} to {root}")
            reveal.phase = event
            continue
        if reveal.phase not in DISPLAYED:
            issues.append(f"Line {line}: {scene} {event} occurred before the scene was shown")
            continue
        if event == "trim":
            reveal.manual = True
            reveal.adjustment = "trim"
            reveal.trim = int(match["trim"])
        elif event == "calibration":
            reveal.manual = True
            if match["locked"] == "true":
                reveal.adjustment = "calibration"
        elif event == "applied":
            root = float(match["root"])
            valid_trim = reveal.adjustment != "trim" or int(match["trim"]) == reveal.trim
            if reveal.adjustment is None or not valid_trim:
                issues.append(f"Line {line}: {scene} applied height without a matching manual adjustment")
            elif not isfinite(root):
                issues.append(f"Line {line}: {scene} applied a non-finite height")
            else:
                reveal.applied_root = root
                reveal.adjustment = None

    finish(line + 1)
    if not completed and not interrupted and not issues:
        issues.append("No scene height or reveal markers found")
    if require_all:
        missing = [scene for scene in OFFSETS if scene not in completed]
        if missing:
            issues.append("Missing completed scenes: " + ", ".join(missing))
    return dict(completedScenes=completed, interruptedScenes=interrupted, issues=issues)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path, help="Lab logcat trace")
    parser.add_argument("--require-all", action="store_true", help="require a completed reveal in all three scenes")
    args = parser.parse_args()
    with args.log.open(encoding="utf-8-sig", errors="replace") as log:
        report = verify(log, require_all=args.require_all)
    print(json.dumps(report, ensure_ascii=False, indent=2))
    raise SystemExit(int(bool(report["issues"])))
