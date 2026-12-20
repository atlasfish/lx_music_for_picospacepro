"""Check the seven real Lab portal reveals in one session, including returns to a previous scene."""
from pathlib import Path
import argparse
import json
import re
from itertools import permutations

OPEN = re.compile(r'portal opening (\w+) from=(\w+)')
STEP = re.compile(r'portal step (\d+) size=([\d.]+) from=(\w+) to=(\w+)')
READY = re.compile(r'stage ready (\w+) ms=(\d+)')
PLAYER = re.compile(r'player id=(\S+) playing=(\w+) at=([\d.]+)')
EXIT_MEMORY = re.compile(r'\bsceneMemory event=exit worlds=(\d+)(?=\s|$)')
WORLDS = ('TRAIN', 'RAIN', 'HYPER')


def verify(lines):
    errors, completed, samples = [], [], []
    pending = None
    active = 'ROOM'
    entered = False
    exited = False
    released = False
    for row in lines:
        if 'stage entered' in row:
            entered = True
            continue
        if not entered:
            continue
        if m := EXIT_MEMORY.search(row):
            released = int(m[1]) == 0
        if 'stage exited' in row:
            exited = True
            break
        if any(term in row for term in ('Failed to open', 'Cannot use portal', 'FATAL EXCEPTION', 'Could not release')):
            errors.append(row.strip())
        if m := PLAYER.search(row):
            track, playing, seconds = m.groups()
            samples.append((track, playing == 'true', float(seconds)))
        if m := OPEN.search(row):
            destination, source = m.groups()
            if pending or source != active or destination == source:
                errors.append('Unexpected opening ' + row.strip())
            pending = dict(source=source, destination=destination, steps=[], width=[])
        elif m := STEP.search(row):
            step, size, source, destination = m.groups()
            if not pending or [source, destination] != [pending['source'], pending['destination']]:
                errors.append('Step outside its reveal ' + row.strip())
            else:
                pending['steps'].append(int(step))
                pending['width'].append(float(size))
        elif m := READY.search(row):
            destination, ms = m.groups()
            if not pending or destination != pending['destination']:
                errors.append('World appeared without a portal ' + row.strip())
                continue
            if pending['steps'] != [1, 2, 3, 4]:
                errors.append('Missing preview or expansion stage')
            sizes = pending['width']
            if sizes != sorted(sizes) or not sizes or sizes[0] > 1 or sizes[-1] < 7:
                errors.append('Incomplete reveal ' + str(sizes))
            pending['loadAndRevealMs'] = int(ms)
            completed.append(pending)
            pending = None
            active = destination
    expected = {('ROOM', 'TRAIN'), *permutations(WORLDS, 2)}
    actual = {(c['source'], c['destination']) for c in completed}
    if expected - actual:
        errors.append('Missing transition(s) ' + str(sorted(expected - actual)))
    if actual - expected or len(completed) != len(actual):
        errors.append('Unexpected or repeated transition')
    if pending or not released:
        errors.append('Interrupted transition or uncleared scene')
    if not exited:
        errors.append('Missing stage exit')
    if len(samples) < 8 or any(not row[1] for row in samples) or len({row[0] for row in samples}) != 1:
        errors.append('Expected one uninterrupted track, with no pauses')
    if samples and (samples[-1][2] - samples[0][2] < 10 or any(b[2] < a[2] for a, b in zip(samples, samples[1:]))):
        errors.append('Playback restarted or stalled')
    return dict(reveals=completed, released=released, playerSamples=len(samples),
                first=samples[0] if samples else None, last=samples[-1] if samples else None,
                issues=errors)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('log', type=Path)
    args = parser.parse_args()
    result = verify(args.log.read_text(encoding='utf-8-sig').splitlines())
    print(json.dumps(result, ensure_ascii=False, indent=2))
    raise SystemExit(int(bool(result['issues'])))
