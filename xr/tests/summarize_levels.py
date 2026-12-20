"""Summarize a complete three-scene, four-level capture from saved artifacts."""

import argparse
import hashlib
import json
from pathlib import Path
import re


SCENES = ("train", "rain", "hyper")
MODES = ("off", "soft", "normal", "strong")
SUFFIXES = (".log", ".mp4", "-exit.json")
SDK_FIELDS = ("destroyedStages", "missingAppExitMarkers", "lookupFailures", "meshRetirements")
NUMBER = r"(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?"
TRACK = "local__lx_xr_coast"
PLAYER = re.compile(rf"player id=(\S+) playing=(true|false) at=({NUMBER})(?=\s|$)")
KICK = re.compile(rf"rhythm kick ([A-Z]+) mode=([A-Z]+) peak=({NUMBER})\b")
UPDATE = re.compile(r"sceneUpdate ([A-Z]+) mode=([A-Z]+) music=(true|false) mix=(true|false) n=(\d+)\b")
METER = re.compile(rf"stage ([A-Z]+) music=(true|false).*\bmode=([A-Z]+) mix=({NUMBER})\b")
METER_PLAYING = re.compile(r"stage \S+ music=true\b")
EXIT = re.compile(r"sceneMemory event=exit worlds=(\d+)\b")
ROOM = re.compile(r"\bLXRoom[ \t]*:[ \t]*(.*)")
LOG_ERROR = re.compile(
    r"FATAL EXCEPTION|Failed to open|Could not release|Water update failed|Cannot load turntable"
)



def summarize_take(directory, scene, mode):
    name = f"{scene}-{mode}"
    log, recording, exit_report = (directory / f"{name}{suffix}" for suffix in SUFFIXES)
    try:
        report = json.loads(exit_report.read_text(encoding="utf-8-sig"))
    except ValueError as error:
        raise ValueError(f"{exit_report}: {error}") from error
    if not isinstance(report, dict) or any(type(report.get(key)) is not int or report[key] < 0 for key in SDK_FIELDS):
        raise ValueError(f"{exit_report}: expected nonnegative integer SDK counters")

    target = (scene.upper(), mode.upper())
    player, kicks, exits = [], [], []
    updates = 0
    ambience = False
    for line_no, line in enumerate(log.read_text(encoding="utf-8-sig").splitlines(), 1):
        location = f"{log}:{line_no}"
        if LOG_ERROR.search(line):
            raise ValueError(f"{location}: capture logged an error: {line.strip()}")
        room = ROOM.search(line)
        if not room:
            continue
        message = room[1]
        if match := PLAYER.match(message):
            playing = match[2] == "true"
            if playing and match[1] != TRACK:
                raise ValueError(f"{location}: unexpected playing track {match[1]}")
            if match[1] == TRACK:
                player.append((playing, float(match[3])))
        elif match := KICK.match(message):
            if match.group(1, 2) != target:
                raise ValueError(f"{location}: unexpected scene or mode in {message}")
            kicks.append(float(match[3]))
        elif match := UPDATE.match(message):
            if match[3] == "true":
                if match.group(1, 2) != target:
                    raise ValueError(f"{location}: unexpected playing scene or mode in {message}")
                updates += int(match[5])
            if match[1] == target[0]:
                ambience |= match[4] == "true"
        elif match := METER.match(message):
            if match[2] == "true" and match.group(1, 3) != target:
                raise ValueError(f"{location}: unexpected playing scene or mode in {message}")
            if match[1] == target[0]:
                ambience |= float(match[4]) > 0
        elif match := EXIT.match(message):
            exits.append(int(match[1]))
        elif METER_PLAYING.match(message) or message.startswith(
            ("player id=", "rhythm kick ", "sceneUpdate ", "sceneMemory event=exit ")
        ):
            raise ValueError(f"{location}: malformed capture telemetry: {message}")

    first = next((position for playing, position in player if playing), None)
    if first is None or player[-1][0] or player[-1][1] <= first:
        raise ValueError(f"{log}: expected playback followed by a pause at an advanced position")
    if not updates or len(exits) != 1:
        raise ValueError(f"{log}: expected playing sceneUpdate samples and one exit memory record")

    digest = hashlib.sha256()
    with recording.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return dict(
        scene=scene,
        mode=mode,
        first=first,
        last=player[-1][1],
        intervals=len(player),  # The previous report counts player log rows, including paused rows.
        visibleKicks=len(kicks),
        peak=max(kicks, default=0),
        updates=updates,
        exitWorlds=exits[0],
        ambience=ambience,
        recordingSha256=digest.hexdigest(),
        sdk={key: report[key] for key in SDK_FIELDS},
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input_dir", type=Path, help="directory containing the 12 capture triplets")
    parser.add_argument("output_json", type=Path, help="path for the completed summary")
    args = parser.parse_args()
    inputs = [args.input_dir / f"{scene}-{mode}{suffix}"
              for scene in SCENES for mode in MODES for suffix in SUFFIXES]
    try:
        incomplete = [str(path) for path in inputs if not path.is_file() or not path.stat().st_size]
        if incomplete:
            raise ValueError("missing or empty inputs:\n  " + "\n  ".join(incomplete))
        if args.output_json.resolve() in {path.resolve() for path in inputs}:
            raise ValueError("output path overlaps an input artifact")
        summary = [summarize_take(args.input_dir, scene, mode) for scene in SCENES for mode in MODES]
        args.output_json.write_text(json.dumps(summary, indent=2, allow_nan=False) + "\n", encoding="utf-8")
    except (OSError, ValueError) as error:
        parser.exit(1, f"error: {error}\n")


if __name__ == "__main__":
    main()
