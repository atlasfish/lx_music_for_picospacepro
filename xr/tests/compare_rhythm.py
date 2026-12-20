"""Align 12 coast recordings by song position and compare the four modes at 1x.

Exit 0 for clean coverage, 1 for review, 2 if the comparison could not be built.
--check-only writes the alignment JSON without encoding video.
"""
import argparse
from fractions import Fraction
import json
import math
from pathlib import Path
import re
import subprocess
import tempfile

from recording_check import ROOT, analyze, decode, run

SCENES = {'train': '黄昏电车', 'rain': '雨后晴空', 'hyper': '超空间'}
MODES = {'off': '关闭', 'soft': '柔和', 'normal': '标准', 'strong': '强烈'}
FPS = 24
AUDIO_RATE = 48000
TARGET = 8
MINIMUM = 6
BG = '0x282522'
FONT = 'C:/Windows/Fonts/msyhbd.ttc'


def video_span(ffmpeg, path):
    """Read packet PTS without decoding H.264. DTS order can differ from display order."""
    log = run(ffmpeg, path, '-v', 'error', '-map', '0:v:0', '-c', 'copy',
              '-f', 'framecrc', '-').stdout.decode(errors='replace')
    base = re.search(r'#tb 0:\s*(\d+/\d+)', log)
    packets = [line.split(',') for line in log.splitlines() if line.startswith('0,')]
    if not base or not packets:
        raise ValueError('No timestamped video packets')
    tick = float(Fraction(base[1]))
    frames = sorted((int(p[2]) * tick, int(p[3]) * tick) for p in packets)
    gaps = [[a[0], b[0]] for a, b in zip(frames, frames[1:]) if b[0] - a[0] > .5]
    return [frames[0][0], sum(frames[-1])], gaps


def intersect(left, right):
    return [[max(a, c), min(b, d)] for a, b in left for c, d in right if max(a, c) < min(b, d)]


def usable_ranges(audio, span, gaps):
    offset = audio['track_minus_mp4_s']
    if offset is None:
        return []
    runs = []
    for row in audio['windows']:
        if row['status'] != 'matched':
            continue
        if runs and runs[-1][1] == row['start_s']:
            runs[-1][1] = row['end_s']
        else:
            runs.append([row['start_s'], row['end_s']])
    runs = intersect(runs, [span])
    for a, b in audio['quiet_spans_s'] + gaps:
        runs = intersect(runs, [[0, a], [b, span[1]]])
    return [[round(a + offset, 6), round(b + offset, 6)] for a, b in runs]


def plan(inputs):
    common = inputs[0]['usable_track_s']
    for item in inputs[1:]:
        common = intersect(common, item['usable_track_s'])
    start, end = max(common, key=lambda pair: pair[1] - pair[0], default=(0, 0))
    frames = min(TARGET * FPS, math.floor((end - start) * FPS + 1e-7))
    duration = frames / FPS
    # Center the cut so there is comparable headroom for VFR rounding on either end.
    song = round((start + end - duration) / 2, 6)
    if frames >= MINIMUM * FPS:
        for item in inputs:
            cut = round(song - item['track_minus_mp4_s'], 6)
            item['selected_mp4_s'] = [cut, round(cut + duration, 6)]
    return dict(common_track_s=common, frames_per_scene=frames, seconds_per_scene=duration,
                selected_track_s=[song, round(song + duration, 6)] if frames >= MINIMUM * FPS else None)


def inspect(ffmpeg, folder):
    reference = decode(ffmpeg, ROOT / 'android/app/src/main/assets/listening/coast.ogg')
    inputs, warnings = [], []
    for scene in SCENES:
        for mode in MODES:
            path = folder / f'{scene}-{mode}.mp4'
            item = dict(file=str(path), scene=scene, mode=mode, usable_track_s=[])
            inputs.append(item)
            try:
                audio = analyze(reference, decode(ffmpeg, path))
                span, gaps = video_span(ffmpeg, path)
                item.update(audio, video_s=span, video_gaps_s=gaps,
                            usable_track_s=usable_ranges(audio, span, gaps))
                if gaps:
                    item['issues'].append('video_gap_over_0.5s')
            except (ValueError, OSError) as exc:
                item['issues'] = [str(exc)]
            if item['issues']:
                warnings.append(f"{path.name}: {', '.join(item['issues'])}")
    selection = plan(inputs)
    if selection['seconds_per_scene'] < TARGET:
        warnings.append(f"Common contiguous footage only {selection['seconds_per_scene']:.3f}s")
    scenes = [dict(scene=scene, title=title, audio_source=inputs[i * 4 + 2]['file'],
                   output_start_s=i * selection['seconds_per_scene'])
              for i, (scene, title) in enumerate(SCENES.items())]
    return dict(track='coast', fps=FPS, target_s=TARGET, **selection, scenes=scenes,
                inputs=inputs, warnings=warnings, encoded=False)


def label(text, x, y, size, color='FFF3E1'):
    font = FONT.replace(':', r'\:')
    return (f"drawtext=fontfile='{font}':text='{text}':fontsize={size}:fontcolor=0x{color}"
            f":x={x}:y={y}-text_h/2")


def layout(scene, items, frames):
    graph = []
    for i, item in enumerate(items):
        cut = item['selected_mp4_s'][0]
        # Change the time origin only. Sample the original presentation clock at 24 fps.
        graph.append(f'[{i}:v:0]setpts=PTS-{cut}/TB,fps={FPS}:start_time=0,trim=end_frame={frames},'
                     'scale=932:524:force_original_aspect_ratio=decrease:force_divisible_by=2,'
                     f'pad=932:524:(ow-iw)/2:(oh-ih)/2:{BG},setsar=1,format=yuv420p[v{i}]')
    overlays = [
        '[v0][v1][v2][v3]xstack=inputs=4:layout=0_0|952_0|0_572|952_572:shortest=1:fill=' + BG,
        'pad=1920:1200:18:92:' + BG,
        label(f'0{list(SCENES).index(scene) + 1}  /  03', 22, 27, 20, 'E8B780'),
        label(SCENES[scene], 126, 27, 30),
        label('《海岸慢车》   同曲律动对照     ·     标准档原声', 'w-text_w-22', 27, 23, 'EAD7BD'),
        'drawbox=x=18:y=50:w=1884:h=2:color=0x554C42:t=fill',
    ]
    for i, (mode, name) in enumerate(MODES.items()):
        x, y = 22 + 952 * (i % 2), 72 + 572 * (i // 2)
        overlays += [label(name, x, y, 25), label(mode.upper(), x + 68, y, 17, 'E8B780')]
    graph.append(','.join(overlays) + '[grid]')
    return ';'.join(graph)


def encode(ffmpeg, report, output):
    if not Path(FONT).is_file():
        raise ValueError(f'Font missing: {FONT}')
    base = [str(ffmpeg), '-v', 'error', '-nostdin', '-xerror', '-filter_complex_threads', '1',
            '-filter_threads', '1']
    frames = report['frames_per_scene']
    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        work = Path(tmp)
        # Encode one scene at a time. Mux the three normal tracks in a single AAC
        # pass to avoid encoder padding between cuts. No reference audio is muxed.
        manifest, audio_inputs, filters = [], [], []
        for i, scene in enumerate(SCENES):
            items = report['inputs'][i * 4:i * 4 + 4]
            args = []
            for item in items:
                args += ['-threads', '1', '-i', item['file']]
            segment = work / f'{scene}.mp4'
            subprocess.run(base + args + ['-filter_complex', layout(scene, items, frames),
                           '-map', '[grid]', '-an', '-c:v', 'libx264', '-threads', '2',
                           '-preset', 'veryfast', '-crf', '17', '-pix_fmt', 'yuv420p',
                           str(segment)], check=True)
            span, _ = video_span(ffmpeg, segment)
            if abs(span[1] - frames / FPS) > .001:
                raise ValueError(f'Incomplete video for {scene}: {span}')
            manifest.append(f"file '{segment.name}'")
            normal = items[2]
            audio_inputs += ['-threads', '1', '-i', normal['file']]
            start = round(normal['selected_mp4_s'][0] * AUDIO_RATE)
            end = start + frames * AUDIO_RATE // FPS
            filters.append(f'[{i+1}:a:0]aresample={AUDIO_RATE}:async=1:first_pts=0,'
                           f'atrim=start_sample={start}:end_sample={end},asetpts=PTS-STARTPTS[a{i}]')
        concat = work / 'segments.txt'
        concat.write_text('\n'.join(manifest) + '\n', encoding='ascii')
        filters.append('[a0][a1][a2]concat=n=3:v=0:a=1[music]')
        result = work / 'comparison.mp4'
        subprocess.run(base + ['-threads', '1', '-f', 'concat', '-i', str(concat)] + audio_inputs +
                       ['-filter_complex', ';'.join(filters), '-map', '0:v:0', '-map', '[music]',
                        '-c:v', 'copy', '-c:a', 'aac', '-threads', '1', '-b:a', '192k',
                        '-movflags', '+faststart', str(result)], check=True)
        result.replace(output)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('folder', type=Path)
    parser.add_argument('--output', required=True, type=Path)
    parser.add_argument('--ffmpeg', type=Path)
    parser.add_argument('--check-only', action='store_true')
    args = parser.parse_args()
    ffmpeg = args.ffmpeg or next((ROOT / 'xr/build/capture').rglob('ffmpeg*.exe'), None)
    if not ffmpeg:
        parser.error('Specify --ffmpeg')
    output = args.output.resolve()
    if output.suffix.lower() != '.mp4' or output in {
            (args.folder / f'{s}-{m}.mp4').resolve() for s in SCENES for m in MODES}:
        parser.error('Choose a separate output MP4')
    output.parent.mkdir(parents=True, exist_ok=True)
    sidecar = output.with_suffix('.json')
    report = inspect(ffmpeg, args.folder.resolve())
    report['output'] = str(output)
    for warning in report['warnings']:
        print(warning)
    print(f"Selected track interval: {report['selected_track_s']}. Report: {sidecar}")
    try:
        if not report['selected_track_s']:
            raise ValueError('Need at least six seconds of common, matched footage.')
        if not args.check_only:
            encode(ffmpeg, report, output)
            report['encoded'] = True
    except (ValueError, OSError, subprocess.CalledProcessError) as exc:
        report['error'] = str(exc)
        print(exc)
        return 2
    finally:
        sidecar.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    return int(bool(report['warnings']))


if __name__ == '__main__':
    raise SystemExit(main())
