"""Write an allowlisted stage-exit report from scoped threadtime logcat on stdin."""

import argparse
from io import TextIOWrapper
import json
from pathlib import Path
import re
import sys

from portal_check import WORLDS


STAGE_READY = re.compile(r"stage ready ([A-Z]+)(?: ms=[0-9]+)?")
STAGE_LOADED = re.compile(r"stage loaded ([A-Z]+) ms=[0-9]+")
SCENE_MEMORY = re.compile(
    r"sceneMemory event=([A-Za-z0-9_-]+) worlds=([0-9]+)(?: javaKiB=[0-9]+ nativeKiB=[0-9]+)?")
SCENE_PREPARED = re.compile(r"prepared ([A-Z]+) ms=[0-9]+")
SCENE_MEMORY_EVENTS = {"entered", "exit", "discard", "surfaceReset"} | {
    f"{phase}-{scene}" for phase in ("prepared", "unloaded", "ready", "steady") for scene in WORLDS
}
EXIT_INTENT = re.compile(r"stage exit intent from=([A-Z]+) target=([A-Z]+)")
EXIT_REQUESTED = re.compile(r"stage exit requested frames=([0-3])")
MESH_TOTALS = {"LakeSurface": 1, "CabinSun": 3, "LakeFlock": 1, "LakeSky": 1}
MESH_DETACH = re.compile(
    r"mesh detach (" + "|".join(MESH_TOTALS) + r") valid=([0-3])/([013]) graceMs=(0|[1-9][0-9]{0,2})")


def scene_lifecycle_event(message):
    if (memory := SCENE_MEMORY.fullmatch(message)) and memory[1] in SCENE_MEMORY_EVENTS:
        return dict(event=f"sceneMemory {memory[1]}", worlds=int(memory[2]))
    if (prepared := SCENE_PREPARED.fullmatch(message)) and prepared[1] in WORLDS:
        return dict(event="scene prepared", scene=prepared[1])
    if (loaded := STAGE_LOADED.fullmatch(message)) and loaded[1] in WORLDS:
        return dict(event="stage loaded", scene=loaded[1])
    return None


def scene_lifecycle_anomalies(events):
    # Older logs may retain up to three environments. Unload markers also
    # identify the newer contract if a live capture started after entry.
    no_cache = any(row["event"] in ("sceneMemory entered", "sceneMemory surfaceReset")
                   or row["event"].startswith("sceneMemory unloaded-")
                   for row in events)
    counts = dict(unexpectedWorldCounts=0, unexpectedScenePreloads=0, unexpectedSceneOrder=0)
    active = None
    for row in events:
        event = row["event"]
        if event == "scene prepared":
            counts["unexpectedScenePreloads"] += int(no_cache)
            continue
        if event == "stage loaded":
            counts["unexpectedSceneOrder"] += int(no_cache and active is not None)
            continue
        _, _, memory = event.partition(" ")
        phase, _, scene = memory.partition("-")
        worlds = row["worlds"]
        if not no_cache:
            counts["unexpectedWorldCounts"] += int(worlds > 3 or (phase in ("exit", "discard") and worlds != 0))
            continue
        if phase == "prepared":
            counts["unexpectedScenePreloads"] += 1
            continue
        expected = int(phase in ("ready", "steady"))
        counts["unexpectedWorldCounts"] += int(worlds != expected)
        if phase == "ready":
            counts["unexpectedSceneOrder"] += int(active is not None and active != scene)
            active = scene
        elif phase in ("unloaded", "entered", "exit", "discard", "surfaceReset"):
            counts["unexpectedSceneOrder"] += int(phase == "unloaded" and active is not None and active != scene)
            active = None
    return no_cache, counts


def read_stage_exit(lines, pid, package):
    from observe_probe import DESTROYED, LOG_HEADER, SCENE_LEVELS, sdk_event, summarize_sdk

    events, stage_events = [], []
    lifecycle = []
    sdk_seen = set()
    mesh_retirements = 0
    for line in lines:
        row = LOG_HEADER.fullmatch(line.rstrip("\r\n"))
        if not row or row["pid"] != pid:
            continue
        if sdk := sdk_event(row, package):
            if sdk in sdk_seen:
                continue
            sdk_seen.add(sdk)
            timestamp, kind, event_id = sdk
            events.append(dict(time=timestamp, event=kind, id=int(event_id)))
            if kind == DESTROYED:
                stage_events.append(kind)
            continue
        if row["tag"] != "LXRoom" or row["level"] not in SCENE_LEVELS["LXRoom"]:
            continue
        message = row["message"]
        timestamp = row["time"]
        if message in ("stage entered", "stage exited"):
            stage_events.append(message)
            events.append(dict(time=timestamp, event=message))
        elif message in ("stage stopped", "stage restarted", "closing hidden stage"):
            events.append(dict(time=timestamp, event=message))
        elif intent := EXIT_INTENT.fullmatch(message):
            if (intent[1] == "ROOM" or intent[1] in WORLDS) and intent[2] in WORLDS:
                events.append(dict(time=timestamp, event="stage exit intent", source=intent[1], target=intent[2]))
        elif requested := EXIT_REQUESTED.fullmatch(message):
            events.append(dict(time=timestamp, event="stage exit requested", frames=int(requested[1])))
        elif detach := MESH_DETACH.fullmatch(message):
            mesh = detach[1]
            valid, total, grace_ms = map(int, detach.groups()[1:])
            if total in (0, MESH_TOTALS[mesh]) and valid <= total and grace_ms <= 300:
                events.append(dict(time=timestamp, event="mesh detach", mesh=mesh,
                                   valid=valid, total=total, graceMs=grace_ms))
        elif message == "mesh retired":
            mesh_retirements += 1
            events.append(dict(time=timestamp, event="mesh retired"))
        elif (ready := STAGE_READY.fullmatch(message)) and ready[1] in WORLDS:
            events.append(dict(time=timestamp, event="stage ready", scene=ready[1]))
        elif scene_event := scene_lifecycle_event(message):
            lifecycle.append(scene_event)
            events.append(dict(time=timestamp, **scene_event))
    report = dict(**summarize_sdk(sdk_seen, stage_events), meshRetirements=mesh_retirements, events=events)
    no_cache, anomalies = scene_lifecycle_anomalies(lifecycle)
    if no_cache:
        report["sceneLifecycleAnomalies"] = anomalies
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pid", required=True)
    parser.add_argument("--package", required=True)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    if not re.fullmatch(r"[1-9][0-9]*", args.pid):
        parser.error("Expected a positive numeric PID")
    with TextIOWrapper(sys.stdin.buffer, encoding="utf-8-sig", errors="replace") as lines:
        result = read_stage_exit(lines, args.pid, args.package)
    args.output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
