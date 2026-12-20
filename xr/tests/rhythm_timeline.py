"""Export scene-relative markers from Test-StageLevels logs and compare_rhythm JSON.

No audio decoding. The player bridge and renderer log asynchronously. Neither
timestamp measures presentation at the speaker or display.
"""
import argparse
import json
import math
from pathlib import Path
import re
from statistics import median


MODES = ('off', 'soft', 'normal', 'strong')
STAMP = re.compile(r'^\d\d-\d\d (\d\d):(\d\d):(\d\d)\.(\d{3})\s')
PLAYER = re.compile(r'player id=(\S+) playing=(true|false) at=([.\d]+)')
STAGE = re.compile(r'stage (\w+) music=true .*?mode=(\w+)')
KICK = re.compile(r'rhythm kick (\w+) mode=(\w+)')


def coast_kicks(start, end):
    """Mirror the dry kick loop and sample truncation in xr/tools/render_music.py."""
    result = []
    for bar in range(2, 30):
        if bar % 16 in (14, 15):
            continue
        for beat in ((0, 1.75, 2.5) if bar % 4 == 3 else (0, 2.5)):
            at = int(44100 * ((bar * 4 + beat) * .75 + .075)) / 44100
            if start <= at < end:
                result.append(round(at - start, 6))
    return result


def take(lines, scene, mode, start, end):
    """Fit one 1x clock from distinct playing positions. Keep line numbers for audit."""
    anchors, events = [], []
    seen_stage = stopped = False
    origin = None
    for number, line in enumerate(lines, 1):
        player, stage, kick = PLAYER.search(line), STAGE.search(line), KICK.search(line)
        if not (player or stage or kick):
            continue
        stamp = STAMP.match(line)
        if not stamp:
            raise ValueError(f'Invalid timestamp at line {number}')
        h, m, s, ms = map(int, stamp.groups())
        now = ((h * 60 + m) * 60 + s) * 1000 + ms
        if player:
            if player[2] == 'false':
                stopped = bool(anchors)
                continue
            if stopped or player[1] != 'local__lx_xr_coast':
                raise ValueError('Expected one uninterrupted coast playback')
            if origin is None:
                origin = now
            pos = float(player[3])
            # Lyric and cover changes can repeat the previous time. The initial
            # seek can also be reprinted rounded to milliseconds.
            if anchors and abs(pos - anchors[-1][1]) < .001:
                continue
            anchors.append(((now - origin) % 86400000 / 1000, pos))
        else:
            if (stage or kick).groups() != (scene.upper(), mode.upper()):
                raise ValueError(f'Unexpected scene or mode at line {number}')
            if stage:
                seen_stage = True
            elif origin is None or stopped:
                raise ValueError(f'Kick outside playback at line {number}')
            else:
                events.append((number, (now - origin) % 86400000 / 1000))

    if not seen_stage or len(anchors) < 3 or anchors[0][1] > start or anchors[-1][1] < end:
        raise ValueError('Missing stage or insufficient player coverage')
    offsets = [pos - t for t, pos in anchors]
    base = median(offsets)
    residual = max(abs(value - base) for value in offsets)
    # Reject gaps longer than two normal player ticks and gross clock jumps.
    # These are quality gates, not bounds on absolute synchronization error.
    if residual > .100 or any(not 0 < b[0] - a[0] <= 2.2 for a, b in zip(anchors, anchors[1:])):
        raise ValueError('Unstable 1x player clock')
    selected = [(n, round(t + base - start, 6)) for n, t in events if start <= t + base < end]
    return dict(kicks_s=[t for _, t in selected], log_lines=[n for n, _ in selected],
                anchor_count=len(anchors), track_at_first_play_log_s=round(base, 6),
                max_anchor_residual_ms=round(residual * 1000, 2))


def timeline(folder, report):
    if report['track'] != 'coast' or not report.get('selected_track_s'):
        raise ValueError('Expected a selected coast passage')
    start, end = report['selected_track_s']
    duration = report['seconds_per_scene']
    if not (0 <= start < end <= 100 and abs(end - start - duration) < .000002):
        raise ValueError('Invalid selected interval')
    scenes = []
    if sorted(s['scene'] for s in report['scenes']) != ['hyper', 'rain', 'train']:
        raise ValueError('Expected three distinct scenes')
    inputs = {(i['scene'], i['mode']): i for i in report['inputs']}
    if len(inputs) != 12 or len(report['inputs']) != 12:
        raise ValueError('Expected twelve distinct takes')
    for index, row in enumerate(report['scenes']):
        scene = row['scene']
        if not math.isclose(row['output_start_s'], index * duration, abs_tol=.000002):
            raise ValueError('Unexpected scene start')
        modes = {}
        for mode in MODES:
            item = inputs[scene, mode]
            a, b = item['selected_mp4_s']
            offset = item['track_minus_mp4_s']
            if not (abs(a + offset - start) < .000002 and abs(b + offset - end) < .000002):
                raise ValueError(f'Inconsistent cut for {scene}-{mode}')
            path = folder / f'{scene}-{mode}.log'
            with path.open(encoding='utf-8-sig') as lines:
                try:
                    modes[mode] = take(lines, scene, mode, start, end)
                except ValueError as exc:
                    raise ValueError(f'{path.name}: {exc}') from exc
        scenes.append(dict(scene=scene, output_start_s=row['output_start_s'], modes=modes))
    return dict(track='coast', selected_track_s=[start, end], seconds_per_scene=duration,
                expected_kicks_s=coast_kicks(start, end), scenes=scenes,
                notes=[
                    'All kick markers are seconds from each scene start. Add output_start_s for video time.',
                    'Expected = dry kick schedule in render_music.py, excluding echoes, bass, hats and snare.',
                    'Observed = rhythm kick log time since first playing update + median 1x player offset - cut start.',
                    'log_lines are 1-based in scene-mode.log. Duplicate player positions ignored.',
                    'Anchor residuals describe clock fit only. Bridge, capture and presentation delays are unknown.',
                    'Visual kicks can respond to other sounds. No one-to-one matching or end-to-end latency.',
                ])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('folder', type=Path)
    parser.add_argument('comparison', type=Path)
    parser.add_argument('--output', required=True, type=Path)
    args = parser.parse_args()
    if args.output.suffix.lower() != '.json' or args.output.resolve() == args.comparison.resolve():
        parser.error('Choose a separate output JSON')
    try:
        result = timeline(args.folder, json.loads(args.comparison.read_text(encoding='utf-8-sig')))
        args.output.write_text(json.dumps(result, indent=2, allow_nan=False) + '\n', encoding='utf-8')
    except (ValueError, KeyError, TypeError, OSError) as exc:
        parser.error(str(exc))


if __name__ == '__main__':
    main()
