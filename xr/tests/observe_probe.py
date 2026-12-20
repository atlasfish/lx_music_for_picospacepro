"""Read-only PICO emulator telemetry during Test-Sync.ps1 -HoldSeconds.
Run python -B xr/tests/observe_probe.py SCOPE after A first starts. Retains A's
scene log, numeric Android memory totals and allowlisted SDK events. No UI actions.
"""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import time

from stage_trace import analyze

ROOT = Path(__file__).resolve().parents[2]
SDK = Path(os.environ.get("ANDROID_HOME") or Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk")
ADB = [SDK / "platform-tools/adb.exe", "-P", "5038", "-s", "emulator-5580"]
LOG_HEADER = re.compile(
    r"(?P<time>[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2}\.[0-9]{3})"
    r"[ \t]+(?P<pid>[0-9]+)[ \t]+[0-9]+[ \t]+(?P<level>[VDIWEFS])[ \t]+"
    r"(?P<tag>[^ \t:]+)[ \t]*:[ \t]*(?P<message>.*)")
SCENE_LEVELS = {"LXRoom": "IWEF", "LXStage": "WEF", "LXDeck": "WEF", "AndroidRuntime": "EF"}
APP_ERRORS = re.compile(r"Failed to open|Could not release|FATAL EXCEPTION|Water update failed|Cannot load turntable")
SDK_DESTROY = re.compile(
    r"dispatch container destroy, info: Info\{id=(?P<id>[0-9]+), pkg=(?P<pkg>[a-zA-Z0-9_.]+), "
    r"name=ListeningStage, visible=(?:true|false), focus=(?:true|false), type=stage, "
    r"cat=[a-zA-Z0-9_]+, life=destroyed(?=,|\})")
SDK_RESOURCE_TAG = re.compile(r"(?:SPC-(?:r|lab)[0-9]+-)?ClientResourceManager")
SDK_LOOKUP_FAILURE = re.compile(r"Failed to get resource for id ([0-9]+)")
DESTROYED = "ListeningStage destroyed"
LOOKUP_FAILED = "ClientResourceManager lookup failed"


def run(*args, allow_missing=False):
    result = subprocess.run(args, capture_output=True, timeout=20,
                            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    if not allow_missing and result.returncode:
        raise RuntimeError(f"Failed to read {args[0]} ({result.returncode})")
    return result.stdout.decode("utf-8", "replace").strip()


def instance():
    match = re.search(r"QEMU\s+(\d+)[^\n]*5038 emulator-5580\b",
                      run(ROOT.parent / "PICO-OS6.cmd", "status"))
    if not match:
        raise RuntimeError("Start PICO-OS6.cmd and check the dedicated emulator first")
    return match[1]


def memory(text):
    result = {}
    for label, key in (("TOTAL PSS", "pss"), ("TOTAL RSS", "rss"), ("Java Heap", "java"),
                       ("Native Heap", "native"), ("Graphics", "graphics")):
        found = re.search(r"\b" + label + r":\s*(\d+)", text)
        if found:
            result[key + "KiB"] = int(found[1])
    return result


def sdk_event(row, package):
    if row["tag"] == "LifeCycle" and row["level"] == "I":
        event = SDK_DESTROY.match(row["message"])
        if event and event["pkg"] == package:
            return row["time"], DESTROYED, event["id"]
    if row["level"] == "E" and SDK_RESOURCE_TAG.fullmatch(row["tag"]):
        if event := SDK_LOOKUP_FAILURE.fullmatch(row["message"]):
            return row["time"], LOOKUP_FAILED, event[1]
    return None


def collect_log_batch(lines, pid, package, seen, sdk_seen, stage_events):
    fresh, sdk_fresh = [], []
    for line in lines:
        row = LOG_HEADER.fullmatch(line)
        if not row or row["pid"] != pid:
            continue
        tag = row["tag"]
        if tag not in SCENE_LEVELS:
            if (event := sdk_event(row, package)) and event not in sdk_seen:
                sdk_seen.add(event)
                timestamp, kind, event_id = event
                sdk_fresh.append(f"{timestamp} {kind} id={event_id}")
                if kind == DESTROYED:
                    stage_events.append(kind)
            continue
        if line in seen or row["level"] not in SCENE_LEVELS[tag]:
            continue
        # Keep the app log's existing fields and error markers.
        if tag == "LXRoom":
            if row["message"] in ("stage entered", "stage exited"):
                stage_events.append(row["message"])
        elif error := APP_ERRORS.search(line):
            line = line.split(":", 3)[0] + " " + error[0]
        else:
            continue
        fresh.append(line)
        seen[line] = None
    return fresh, sdk_fresh


def summarize_sdk(sdk_seen, stage_events):
    destroyed = missing = exits = cycle_destroyed = 0
    # The next stage entry closes the current cycle. An app exit marker can
    # arrive on either side of the SDK destruction within that cycle.
    for event in stage_events:
        if event == "stage entered":
            missing += max(0, cycle_destroyed - exits)
            exits = cycle_destroyed = 0
        elif event == "stage exited":
            exits += 1
        elif event == DESTROYED:
            destroyed += 1
            cycle_destroyed += 1
    return dict(destroyedStages=destroyed,
                missingAppExitMarkers=missing + max(0, cycle_destroyed - exits),
                lookupFailures=sum(kind == LOOKUP_FAILED for _, kind, _ in sdk_seen))


def observe(folder, scope, seconds):
    qemu = instance()
    name = "cn.toside.music.mobile.xr.probea.r" + scope
    pid = run(*ADB, "shell", "pidof", name)
    if not pid.isdigit():
        raise RuntimeError("Expected a single running scoped probe A")
    started = time.monotonic()
    seen, samples = {}, []
    sdk_seen, stage_events = set(), []
    log = folder / "probe-scene.log"
    sdk_log = folder / "stage-exit-sdk.log"
    stats = folder / "probe-telemetry.json"
    previous = None
    while True:
        if instance() != qemu:
            raise RuntimeError("PICO instance changed")
        if run(*ADB, "shell", "pidof", name, allow_missing=True) != pid:
            break
        elapsed = round(time.monotonic()-started, 2)
        time_args = ["-T", previous] if previous else []
        previous = run(*ADB, "shell", "date", "+%m-%d_%H:%M:%S.000").replace("_", " ")
        lines = run(*ADB, "logcat", "-d", *time_args, "--pid=" + pid, "-v", "threadtime",
                    "LXRoom:I", "LXStage:W", "LXDeck:W", "AndroidRuntime:E", "LifeCycle:I", "*:E").splitlines()
        fresh, sdk_fresh = collect_log_batch(lines, pid, name, seen, sdk_seen, stage_events)
        with log.open("a", encoding="utf-8") as f:
            f.writelines(line+"\n" for line in fresh)
        if sdk_fresh:
            with sdk_log.open("a", encoding="utf-8") as f:
                f.writelines(line+"\n" for line in sdk_fresh)
        reading = memory(run(*ADB, "shell", "dumpsys", "meminfo", "-s", pid, allow_missing=True))
        samples.append(dict(seconds=elapsed, **reading))
        stats.write_text(json.dumps(samples, indent=2), encoding="utf-8")
        if len(samples) % 6 == 1:
            print(elapsed, "s", reading, len(seen), "events", flush=True)
        if elapsed >= seconds or any("FATAL EXCEPTION" in line for line in fresh):
            break
        time.sleep(min(10.0, seconds-elapsed))
    result = analyze(seen)
    result["elapsedSeconds"] = samples[-1]["seconds"] if samples else 0
    result["measurements"] = len(samples)
    result["errors"] = [line for line in seen if "FATAL EXCEPTION" in line or "Cannot load turntable" in line]
    result["stageEntries"] = sum("stage entered" in line for line in seen)
    result["stageExits"] = sum("stage exited" in line for line in seen)
    result["portals"] = sum("portal opening" in line for line in seen)
    result["completedReveals"] = sum("stage ready" in line for line in seen)
    result["sdk"] = summarize_sdk(sdk_seen, stage_events)
    (folder / "probe-summary.json").write_text(json.dumps(result, indent=2), encoding="utf-8")
    print({k: result[k] for k in ("elapsedSeconds","measurements","errors","issues","stageEntries","stageExits","portals","completedReveals")})


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("scope")
    parser.add_argument("--seconds", type=int, default=1300)
    args = parser.parse_args()
    if not re.fullmatch("[0-9a-f]{10}", args.scope) or not 5 <= args.seconds <= 3900:
        parser.error("Expected a generated scope and 5..3900 seconds")
    out = ROOT / "xr/build/tests" / ("probe-" + args.scope + "-" + str(int(time.time())))
    out.mkdir(parents=True, exist_ok=False)
    print(out, flush=True)
    observe(out, args.scope, args.seconds)
