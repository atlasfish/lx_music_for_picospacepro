"""Scan a PICO recording for short, nearly solid flashes using decoded video PTS."""

import argparse
from fractions import Fraction
import json
from pathlib import Path
import re
import subprocess
import tempfile

import numpy as np


WIDTH = 160
HEIGHT = 90
COLOR_TOLERANCE = 12
MIN_UNIFORM_FRACTION = 0.95
BRIGHT_LUMA = 220
MIN_BOUNDARY_RMS = 18
MAX_FLASH_SECONDS = Fraction(1, 4)
TIME_BASE = re.compile(rb'config in time_base: (\d+/\d+)')
FRAME_PTS = re.compile(rb'\bn:\s*(\d+)\s+pts:\s*(-?\d+|NOPTS)\b')


def frame_metrics(pixels, previous=None):
    rgb = pixels.astype(np.float32)
    mean = rgb.mean(axis=(0, 1), dtype=np.float64)
    close = np.all(np.abs(rgb - mean.astype(np.float32)) <= COLOR_TOLERANCE, axis=2)
    return {
        'mean_rgb': mean.tolist(),
        'mean_luma': float(mean @ [0.2126, 0.7152, 0.0722]),
        'uniform_fraction': float(close.mean()),
        'rms_from_previous': (
            None if previous is None else float(np.sqrt(np.square(rgb - previous).mean()))
        ),
    }


def flash_candidates(frames, times):
    candidates = []
    start = 0
    while start < len(frames):
        if frames[start]['uniform_fraction'] < MIN_UNIFORM_FRACTION:
            start += 1
            continue
        end = start + 1
        while (end < len(frames)
               and frames[end]['uniform_fraction'] >= MIN_UNIFORM_FRACTION
               and frames[end]['rms_from_previous'] <= COLOR_TOLERANCE):
            end += 1
        if start > 0 and end < len(frames):
            duration = times[end] - times[start]
            entering = frames[start]['rms_from_previous']
            leaving = frames[end]['rms_from_previous']
            if 0 <= duration <= MAX_FLASH_SECONDS and min(entering, leaving) >= MIN_BOUNDARY_RMS:
                bright = any(frame['mean_luma'] >= BRIGHT_LUMA for frame in frames[start:end])
                candidates.append({
                    'kind': 'bright_solid_flash' if bright else 'solid_color_flash',
                    'first_frame': start,
                    'last_frame': end - 1,
                    'start_seconds': float(times[start]),
                    'next_frame_seconds': float(times[end]),
                    'duration_seconds': float(duration),
                    'entry_rms': round(entering, 3),
                    'exit_rms': round(leaving, 3),
                })
        start = end
    return candidates


def read_timestamps(log, frame_count):
    time_base = None
    pts = []
    for line in log:
        if b'Parsed_showinfo_' not in line:
            continue
        if match := TIME_BASE.search(line):
            time_base = Fraction(match[1].decode('ascii'))
        if match := FRAME_PTS.search(line):
            if int(match[1]) != len(pts) or match[2] == b'NOPTS':
                raise ValueError('Missing or misaligned decoded video PTS')
            pts.append(int(match[2]))
    if not time_base or len(pts) != frame_count or frame_count == 0:
        raise ValueError(f'Expected timestamps for all {frame_count} decoded frames, found {len(pts)}')
    if any(right < left for left, right in zip(pts, pts[1:])):
        raise ValueError('Decoded video PTS are out of presentation order')
    return time_base, pts


def decode(ffmpeg, video):
    command = [
        str(ffmpeg), '-hide_banner', '-nostats', '-nostdin', '-v', 'info', '-xerror',
        '-copyts', '-threads', '1', '-filter_threads', '1', '-i', str(video),
        '-map', '0:v:0', '-an', '-vf',
        f'scale={WIDTH}:{HEIGHT}:flags=area,format=rgb24,showinfo=checksum=0',
        '-fps_mode', 'passthrough', '-threads', '1', '-f', 'rawvideo', '-',
    ]
    frames = []
    previous = None
    frame_bytes = WIDTH * HEIGHT * 3
    with tempfile.TemporaryFile() as log:
        with subprocess.Popen(command, stdout=subprocess.PIPE, stderr=log) as process:
            while raw := process.stdout.read(frame_bytes):
                if len(raw) != frame_bytes:
                    process.wait()
                    raise ValueError('FFmpeg returned a partial frame')
                pixels = np.frombuffer(raw, np.uint8).reshape(HEIGHT, WIDTH, 3)
                frames.append(frame_metrics(pixels, previous))
                previous = pixels
            if process.wait():
                log.seek(0, 2)
                log.seek(max(0, log.tell() - 4096))
                raise ValueError(f'FFmpeg decode failed\n{log.read().decode(errors="replace")}')
        log.seek(0)
        time_base, pts = read_timestamps(log, len(frames))
    return frames, time_base, pts


def scan(ffmpeg, video):
    frames, time_base, pts = decode(ffmpeg, video)
    times = [value * time_base for value in pts]
    candidates = flash_candidates(frames, times)
    for index, (frame, timestamp, seconds) in enumerate(zip(frames, pts, times)):
        frame['frame'] = index
        frame['pts'] = timestamp
        frame['seconds'] = float(seconds)
        frame['mean_rgb'] = [round(channel, 3) for channel in frame['mean_rgb']]
        frame['mean_hex'] = '#{:02x}{:02x}{:02x}'.format(*(round(c) for c in frame['mean_rgb']))
        for key in ('mean_luma', 'uniform_fraction', 'rms_from_previous'):
            if frame[key] is not None:
                frame[key] = round(frame[key], 6)
    return {
        'video': str(video),
        'frame_count': len(frames),
        'frame_size': [WIDTH, HEIGHT],
        'pts_time_base': str(time_base),
        'thresholds': {
            'color_tolerance_rgb': COLOR_TOLERANCE,
            'minimum_uniform_fraction': MIN_UNIFORM_FRACTION,
            'bright_luma': BRIGHT_LUMA,
            'minimum_boundary_rms': MIN_BOUNDARY_RMS,
            'maximum_flash_seconds': float(MAX_FLASH_SECONDS),
        },
        'notes': [
            'Frames are zero-indexed. Seconds are decoded PTS in the video time base, without resampling.',
            'Means and RMS use area-downscaled 8-bit RGB codes. Luma is a weighted RGB mean.',
            'Uniform pixels are within the RGB tolerance of the frame mean in every channel.',
            'Adjacent uniform frames up to the RGB tolerance in RMS form a run.',
            'A candidate requires large RMS jumps at both boundaries, so clip edges are unassessed.',
            'Duration extends from the first uniform frame to the next frame after the run.',
            'Intentional cuts or fades can trigger candidates. Partial-screen and longer flashes may be missed.',
            'Results describe the encoded recording and cannot recover frames omitted from capture.',
        ],
        'candidates': candidates,
        'frames': frames,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('video', type=Path)
    parser.add_argument('--output', type=Path, help='Write JSON to this file. Defaults to stdout.')
    args = parser.parse_args()
    capture = Path(__file__).resolve().parents[1] / 'build' / 'capture'
    ffmpeg = next(iter(sorted(capture.rglob('ffmpeg*.exe'))), None)
    if ffmpeg is None:
        parser.error(f'No FFmpeg executable found in {capture}')
    try:
        video = args.video.resolve(strict=True)
        if args.output and args.output.exists() and args.output.samefile(video):
            raise ValueError('Output must be separate from the input video')
        result = json.dumps(scan(ffmpeg, video), indent=2, allow_nan=False)
        if args.output:
            args.output.write_text(result + '\n', encoding='utf-8')
        else:
            print(result)
    except (OSError, ValueError) as exc:
        parser.error(str(exc))


if __name__ == '__main__':
    main()
