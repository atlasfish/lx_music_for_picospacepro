"""Summarize a saved, untruncated LXRoom Lab log without contacting a device.

Run python xr/tests/stage_trace.py <log-file> [later-log-file ...]. Repeated
timestamped logcat snapshots from the same Lab process are deduplicated.
Event rows are per segment; averaging their percentiles would misstate tails.
"""
import argparse
from collections import Counter, defaultdict
import json
from pathlib import Path
import re


FORMAT = re.compile(r"(?P<kind>gap|wall|cpu)=(?:n/a|"
                    r"(?P<p50>\d+)/(?P<p95>\d+)/(?P<p99>\d+) "
                    r"over11ms=(?P<over>\d+) longest=(?P<longest>\d+) maxUs=(?P<peak>\d+))")
UPDATE = re.compile(r"sceneUpdate (\w+) mode=(\w+) music=(\w+) mix=(\w+) n=(\d+)")
HEAP = re.compile(r"sceneMemory event=([\w-]+) worlds=(\d+) javaKiB=(\d+) nativeKiB=(\d+)")
HIT = re.compile(r"rhythm kick (\w+) mode=(\w+)")
METER = re.compile(r"stage (\w+) music=(true|false) energy=(\S+) low=(\S+) mid=(\S+) high=(\S+) "
                   r"swell=(\S+) mode=(\w+) mix=(\S+)")


def analyze(lines):
    updates, memory, issues = [], [], []
    samples = Counter()
    kicks, peaks, heaps = Counter(), defaultdict(dict), defaultdict(list)
    for line_no, line in enumerate(lines, 1):
        if match := UPDATE.search(line):
            scene, mode, playing, mix, n = match.groups()
            sample = dict(scene=scene, mode=mode, playing=playing == 'true', mix=mix == 'true', n=int(n))
            if playing=='true':
                samples[f"{scene}/{mode}"]+=int(n)
            for section in FORMAT.finditer(line):
                data = section.groupdict()
                key = data.pop("kind")
                sample[key] = {k: int(v) for k, v in data.items()} if data["p50"] else None
            if not all(k in sample for k in ('gap', 'wall', 'cpu')):
                issues.append(f"line {line_no} truncated sceneUpdate entry")
            updates.append(sample)
        elif match := HEAP.search(line):
            event, size, java, native = match.groups()
            size, java, native = int(size), int(java), int(native)
            memory.append(dict(event=event, worlds=size, javaKiB=java, nativeKiB=native))
            heaps[(event, size)].append((java, native))
            if size > 3 or (event in ('exit', 'discard') and size != 0):
                issues.append(f"line {line_no} unexpected world count {size} at {event}")
        elif match := HIT.search(line):
            scene, mode = match.groups()
            kicks[f"{scene}/{mode}"] += 1
            if mode == 'OFF':
                issues.append(f"line {line_no} visual kick while response disabled")
        elif match := METER.search(line):
            scene, playing, *channels, mode, mix = match.groups()
            record = peaks[f"{scene}/{mode}/playing={playing}"]
            for k, v in zip(('energy','low','mid','high','swell','ambience'), [*channels,mix]):
                record[k] = max(record.get(k, 0.), float(v))
        elif "Could not release " in line or "Failed to open " in line or "Water update failed" in line:
            issues.append(f"line {line_no} check scene error")
    changes = {}
    for (event, size), points in heaps.items():
        if len(points) < 2:
            continue
        changes[f"{event}/worlds={size}"] = dict(samples=len(points),
            javaDeltaKiB=points[-1][0]-points[0][0], nativeDeltaKiB=points[-1][1]-points[0][1])
    if not memory or not updates:
        issues.append("Missing Lab samples. Capture the whole LXRoom log including a mode change or stage exit.")
    return dict(
        scope="Scene callbacks only. Times in microseconds. Not app submission or GPU timing. "
              "Heap snapshots include pending GC and exclude GPU memory.",
        updatesWhilePlaying=dict(sorted(samples.items())), updates=updates, memory=memory, sameSceneDelta=changes,
        kicks=dict(kicks), meterPeaks=dict(peaks), issues=issues)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path, nargs="+")
    args = parser.parse_args()
    snapshots = {}
    for path in args.log:
        data = path.read_bytes()
        encoding = "utf-16" if data.startswith((b"\xff\xfe", b"\xfe\xff")) else "utf-8-sig"
        snapshots.update(dict.fromkeys(data.decode(encoding, errors="replace").splitlines()))
    print(json.dumps(analyze(snapshots.keys()), indent=2))
