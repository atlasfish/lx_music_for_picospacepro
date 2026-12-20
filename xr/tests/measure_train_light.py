"""Measure the first 8 s of a compare_rhythm grid. Run with the QA folder as argument."""
import argparse
import json
from pathlib import Path
import subprocess

import numpy as np

from rhythm_timeline import coast_kicks


FPS = 24
SECONDS = 8
# Half-size panel origins from compare_rhythm.layout, then panel-relative x,y,w,h.
PANELS = {'off': (9, 46), 'soft': (485, 46), 'normal': (9, 332), 'strong': (485, 332)}
REGIONS = {
    'water_band': (135, 144, 270, 35),
    'reflection': (250, 144, 80, 35),
    'left_water': (135, 144, 65, 35),
    'right_water': (340, 144, 65, 35),
    'sun': (270, 107, 40, 32),
    'lower_window': (135, 91, 270, 88),
}


def decode(ffmpeg, movie):
    cmd = [str(ffmpeg), '-v', 'error', '-xerror', '-nostdin', '-threads', '1',
           '-filter_threads', '1', '-t', str(SECONDS), '-i', str(movie), '-map', '0:v:0',
           '-an', '-vf', 'extractplanes=y,scale=iw/2:ih/2:flags=area', '-pix_fmt', 'gray',
           '-threads', '1', '-fps_mode', 'passthrough', '-f', 'rawvideo', '-']
    raw = subprocess.check_output(cmd)
    if len(raw) != FPS * SECONDS * 600 * 960:
        raise ValueError('Expected 192 frames of a 1920x1200 comparison')
    return np.frombuffer(raw, np.uint8).reshape(-1, 600, 960)


def centers(timeline):
    first = timeline['scenes'][0]
    start, end = timeline['selected_track_s']
    kicks = timeline['expected_kicks_s']
    if (timeline['track'] != 'coast' or first['scene'] != 'train' or first['output_start_s'] != 0
            or timeline['seconds_per_scene'] != SECONDS or abs(end - start - SECONDS) > .000002
            or len(kicks) < 2 or kicks != coast_kicks(start, end)):
        raise ValueError('Expected a train-first coast comparison with matching kick schedule')
    midpoints = [(a + b) / 2 for a, b in zip(kicks, kicks[1:])]
    return {name: [round(t * FPS) for t in times]
            for name, times in [('kicks', kicks), ('midpoints', midpoints)]}


def steps(traces, frames):
    """Input rows are panel means. Subtract off per event before taking the median."""
    if min(frames) < 4 or max(frames) + 4 >= traces.shape[1]:
        raise ValueError('Incomplete four-frame window')
    i = np.array(frames)[:, None]
    after = traces[:, i + np.arange(1, 5)].mean(axis=2)
    before = traces[:, i + np.arange(-4, 0)].mean(axis=2)
    delta = after - before
    return {mode: dict(delta=row.round(3).tolist(),
                       median_delta=round(float(np.median(row)), 3),
                       minus_off=(row - delta[0]).round(3).tolist(),
                       median_minus_off=round(float(np.median(row - delta[0])), 3))
            for mode, row in zip(PANELS, delta)}


def measure(video, events):
    result = {}
    for name, (x, y, w, h) in REGIONS.items():
        traces = np.array([video[:, b+y:b+y+h, a+x:a+x+w].mean(axis=(1, 2))
                           for a, b in PANELS.values()])
        result[name] = {key: steps(traces, frames) for key, frames in events.items()}
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('folder', type=Path)
    args = parser.parse_args()
    ffmpeg = next((Path(__file__).resolve().parents[1] / 'build/capture').rglob('ffmpeg*.exe'), None)
    if not ffmpeg:
        parser.error('Missing FFmpeg in xr/build/capture')
    movie = args.folder / 'Rhythm-comparison.mp4'
    try:
        timeline = json.loads((args.folder / 'Rhythm-timeline.json').read_text(encoding='utf-8-sig'))
        events = centers(timeline)
        result = dict(video=movie.name, seconds=SECONDS, fps=FPS, selected_track_s=timeline['selected_track_s'],
                      expected_kicks_s=timeline['expected_kicks_s'], frame_indices_zero_based=events,
                      half_size_origins_xy=PANELS, relative_xywh=REGIONS, notes=[
                          'Mean 8-bit Y plane after 2x2 area reduction. Units are luma codes, not nits.',
                          'At each nearest frame, delta = mean(+1..+4) minus mean(-4..-1).',
                          'Subtract the corresponding off delta per event, then take the median.',
                          'Centers use score kicks and adjacent kick midpoints, never renderer logs.',
                          'Separate takes can differ in occlusion and motion. Midpoints can contain music.',
                          'Descriptive only. No device latency or perceptual threshold is measured.',
                      ], regions=measure(decode(ffmpeg, movie), events))
        output = args.folder / 'WindowLight.json'
        output.write_text(json.dumps(result, indent=2, allow_nan=False) + '\n', encoding='utf-8')
        print(output)
    except (OSError, ValueError, KeyError, IndexError, TypeError, subprocess.CalledProcessError) as exc:
        parser.error(str(exc))


if __name__ == '__main__':
    main()
