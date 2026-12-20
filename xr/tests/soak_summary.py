"""Write a JSON report for an observe_probe.py output directory, including live captures."""

import argparse
from collections import Counter
import json
from math import isfinite
from pathlib import Path
from statistics import median
import re
import sys

# Keep the normal CLI invocation read-only, including local imports.
sys.dont_write_bytecode = True
from portal_check import OPEN, READY, WORLDS
from read_stage_exit import scene_lifecycle_anomalies, scene_lifecycle_event
from stage_trace import FORMAT, HEAP, UPDATE


MODES = ("OFF", "SOFT", "NORMAL", "STRONG")
MODE_CHANGE = re.compile(r"rhythm mode=(\w+)")
ROOM_LOG = re.compile(r"\bLXRoom\s*:\s*(.*)")
SUNLIGHT = re.compile(r"sunlight travel=[+-]?\d+(?:\.\d+)?(?:[Ee][+-]?\d+)? colour-us=\d+(?=\s|$)")
SUNLIGHT_UPLOAD = re.compile(
    r" sample-us=\d+ upload-us=\d+ peak-upload-us=(\d+) over11ms=(\d+) reused=(\d+)\s*")
SUNLIGHT_UPDATES_PER_RECORD = 120
ERRORS = {
    "FATAL EXCEPTION": "fatalExceptions",
    "Cannot load turntable": "turntableLoadFailures",
    "Failed to open": "openFailures",
    "Could not release": "releaseFailures",
    "Water update failed": "waterUpdateFailures",
}


def read_capture(folder, filename):
    try:
        return (folder / filename).read_text(encoding="utf-8-sig", errors="replace")
    except FileNotFoundError:
        return ""


def summarize_log(log):
    timings = {}
    changes = dict(portalOpenings=[], stageReady=[], rhythmModes=[])
    anomalies = Counter(dict.fromkeys(ERRORS.values(), 0))
    cleanup = dict(stageEntries=0, stageExits=0, exitWorldCounts=[], discardWorldCounts=[])
    lifecycle = []
    cabin_light = dict(records=0, completeRecords=0, coveredUpdates=0,
                       peakUploadUs=None, over11ms=None, reused=None)
    partial_rows = 0
    for line in dict.fromkeys(log.splitlines()):
        match = ROOM_LOG.search(line)
        message = match[1] if match else line
        for term, label in ERRORS.items():
            if message.startswith(term) or (not match and message.endswith(" " + term)):
                anomalies[label] += 1
        if not match:
            continue
        if row := SUNLIGHT.match(message):
            cabin_light["records"] += 1
            if upload := SUNLIGHT_UPLOAD.fullmatch(message, row.end()):
                peak, over, reused = map(int, upload.groups())
                cabin_light["completeRecords"] += 1
                cabin_light["coveredUpdates"] += SUNLIGHT_UPDATES_PER_RECORD
                cabin_light["peakUploadUs"] = max(cabin_light["peakUploadUs"] or 0, peak)
                cabin_light["over11ms"] = (cabin_light["over11ms"] or 0) + over
                cabin_light["reused"] = (cabin_light["reused"] or 0) + reused
        elif row := UPDATE.match(message):
            scene, mode, playing, _, n = row.groups()
            if scene not in WORLDS or mode not in MODES:
                partial_rows += 1
                continue
            n = int(n)
            group = timings.setdefault(f"{scene}/{mode}", dict(
                callbacks=0, callbacksWhilePlaying=0, segments=0,
                wall=dict(segments=0, overBudget=None, longestWithinSegment=None),
                cpu=dict(segments=0, overBudget=None, longestWithinSegment=None)))
            group["callbacks"] += n
            group["callbacksWhilePlaying"] += n if playing == "true" else 0
            group["segments"] += 1
            observed = {m["kind"]: m for m in FORMAT.finditer(message)}
            partial_rows += int(not {"gap", "wall", "cpu"}.issubset(observed))
            for kind in ("wall", "cpu"):
                metric = observed.get(kind)
                if metric is None or metric["over"] is None:
                    continue
                totals = group[kind]
                totals["segments"] += 1
                totals["overBudget"] = (totals["overBudget"] or 0) + int(metric["over"])
                totals["longestWithinSegment"] = max(
                    totals["longestWithinSegment"] or 0, int(metric["longest"]))
        elif message.startswith("sceneUpdate"):
            partial_rows += 1
        elif (row := OPEN.match(message)) and row[1] in WORLDS and row[2] in (*WORLDS, "ROOM"):
            changes["portalOpenings"].append(dict(source=row[2], destination=row[1]))
        elif (row := READY.match(message)) and row[1] in WORLDS:
            changes["stageReady"].append(dict(scene=row[1], loadAndRevealMs=int(row[2])))
        elif (row := MODE_CHANGE.fullmatch(message)) and row[1] in MODES:
            changes["rhythmModes"].append(row[1])
        elif message == "stage entered":
            cleanup["stageEntries"] += 1
        elif message == "stage exited":
            cleanup["stageExits"] += 1
        elif scene_event := scene_lifecycle_event(message):
            lifecycle.append(scene_event)
            if scene_event["event"] == "sceneMemory exit":
                cleanup["exitWorldCounts"].append(scene_event["worlds"])
            elif scene_event["event"] == "sceneMemory discard":
                cleanup["discardWorldCounts"].append(scene_event["worlds"])
        elif (row := HEAP.match(message)) and int(row[2]) > 3:
            anomalies["unexpectedWorldCounts"] += 1
    changes["counts"] = {key: len(rows) for key, rows in changes.items()}
    anomalies["partialTimingRows"] = partial_rows
    no_cache, lifecycle_anomalies = scene_lifecycle_anomalies(lifecycle)
    anomalies["unexpectedWorldCounts"] += lifecycle_anomalies["unexpectedWorldCounts"]
    if no_cache:
        anomalies["unexpectedScenePreloads"] = lifecycle_anomalies["unexpectedScenePreloads"]
        anomalies["unexpectedSceneOrder"] = lifecycle_anomalies["unexpectedSceneOrder"]
    return dict(callbacksBySceneMode=timings, switches=changes, anomalies=anomalies,
                cleanup=cleanup, cabinLight=cabin_light)


def summarize_memory(raw):
    # observe_probe rewrites its flat sample array. Keep complete rows if a
    # read catches the write in progress.
    raw = raw.lstrip()
    samples = []
    try:
        rows = json.loads(raw)
        complete = isinstance(rows, list)
        if not complete:
            rows = []
    except ValueError:
        complete = False
        rows = []
        decoder = json.JSONDecoder()
        offset = 1
        while raw.startswith("[") and offset < len(raw):
            while offset < len(raw) and raw[offset].isspace():
                offset += 1
            try:
                row, offset = decoder.raw_decode(raw, offset)
            except ValueError:
                break
            rows.append(row)
            while offset < len(raw) and raw[offset].isspace():
                offset += 1
            if not raw.startswith(",", offset):
                break
            offset += 1

    for row in rows:
        elapsed = row.get("seconds") if isinstance(row, dict) else None
        if type(elapsed) in (int, float) and isfinite(elapsed) and elapsed >= 0:
            samples.append(row)

    elapsed = max((row["seconds"] for row in samples), default=None)

    def window(start, end):
        rows = [row for row in samples if start is not None and start <= row["seconds"] <= end]
        summary = dict(startSeconds=start, endSeconds=end, telemetryRows=len(rows))
        for key in ("pssKiB", "rssKiB"):
            values = [row[key] for row in rows if type(row.get(key)) is int and row[key] >= 0]
            summary[key] = dict(samples=len(values), min=min(values, default=None),
                                median=median(values) if values else None, max=max(values, default=None))
        return summary

    return dict(
        scope="Android whole-process meminfo in KiB, including shared pages. PSS apportions "
              "shared pages and RSS counts resident pages in full. These are not GPU measurements.",
        completeTelemetrySnapshot=complete, elapsedSeconds=elapsed, telemetryRows=len(samples),
        firstFiveMinutes=window(0, min(300, elapsed) if elapsed is not None else 0),
        lastFiveMinutes=window(max(0, elapsed - 300) if elapsed is not None else None, elapsed))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    folder = parser.parse_args().folder
    result = summarize_log(read_capture(folder, "probe-scene.log"))
    result["callbackBudgetNs"] = 1_000_000_000 // 90
    result["callbackScope"] = (
        "Logged scene-update callbacks, including transition and paused segments. Wall time includes "
        "waits. CPU time measures the callback thread. The budget uses a strict greater-than test. "
        "Longest runs are bounded by individual logged segments. GPU and compositor timings are unavailable.")
    result["observerSummaryPresent"] = (folder / "probe-summary.json").is_file()
    result["memory"] = summarize_memory(read_capture(folder, "probe-telemetry.json"))
    print(json.dumps(result, indent=2, sort_keys=True))


if __name__ == "__main__":
    main()
