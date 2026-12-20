"""Check yellow lyrics against the grilles in a fixed 2160x1214 seat recording.

Exit 0 for clear, 1 for overlap, 2 for invalid input or insufficient evidence.
"""
import argparse
import json
from pathlib import Path
import subprocess
import tempfile

import numpy as np

from scan_portal_frames import read_timestamps


X, Y, W, H = 640, 54, 1100, 108
PAD = 40  # search vertically only, with the whole 108-pixel sign available
LEFT, RIGHT = 726, 1674  # half-open lyric area in source coordinates
MIN_OVERLAP = 16  # reject compression specks smaller than a few LED dots


def grille_score(rgb, x):
    """Three 20px orange bars at 16px pitch, with dark gaps and ends."""
    x -= X
    r, g, _ = np.moveaxis(rgb, 2, 0)
    score = 0
    for y in (99-Y, 115-Y, 131-Y):
        # The outer rows of a 4px bar blend with the background. Test both
        # central rows independently and require contrast on all four sides.
        core = r[y+1:y+3, x:x+20]
        green = g[y+1:y+3, x:x+20]
        orange = (core >= 90) & (core - green >= 35) & (green >= 30) & (green <= 100)
        if orange.mean(axis=1).min() < .75:
            return 0
        # Keep the inner end sample strictly on the grille. Valid lyrics can
        # reach the adjacent pixel, and the bar itself has antialiased ends.
        strip = r[y+1:y+3]
        if x < LEFT-X:
            inner, outer = strip[:, x+20:LEFT-X], strip[:, x-6:x-2]
        else:
            inner, outer = strip[:, RIGHT-X:x], strip[:, x+22:x+26]
        dark = (r[y-3:y-1, x:x+20], r[y+5:y+7, x:x+20], outer)
        peak = np.median(core)
        if peak - np.median(inner) < 65 or any(
                (area < 65).mean() < .7 or peak - np.median(area) < 65 for area in dark):
            return 0
        # Prefer the brightest center. Outer rows only break near ties.
        score += int(2 * core.sum() + r[y:y+4, x:x+20].sum())
    return score


def locate(image):
    """Lock a single common offset using all six bars to avoid a 16px alias."""
    rgb = image.astype(np.int16)
    matches = []
    for dy in range(-PAD, PAD+1):
        crop = rgb[PAD+dy:PAD+dy+H]
        left, right = grille_score(crop, 704), grille_score(crop, 1676)
        if left and right:
            matches.append((left + right, -abs(dy), dy))
    if not matches or matches[-1][2] - matches[0][2] > 2:
        return None
    return max(matches)[2]


def measure(images):
    rows, samples = [], {}
    previous = dy = None
    for i, padded in enumerate(images):
        if i == 0:
            dy = locate(padded)
        top = PAD + (dy or 0)
        image = padded[top:top+H]
        rgb = image.astype(np.int16)
        r, g, b = np.moveaxis(rgb, 2, 0)
        yellow = (r >= 155) & (g >= 111) & (g - b >= 40)
        inside = yellow[:, LEFT-X:RIGHT-X]
        left = int(yellow[:, LEFT-X-44:LEFT-X].sum())
        right = int(yellow[:, RIGHT-X:RIGHT-X+44].sum())
        edge = int(yellow[:, 1580-X:RIGHT-X].sum())
        change = 0 if previous is None else int((inside != previous).sum())
        previous = inside
        rows.append(dict(left=left, right=right, edge=edge, inside=int(inside.sum()), change=change,
                         both_grilles_visible=bool(grille_score(rgb, 704) and grille_score(rgb, 1676))))
        # Bound memory even on long recordings. Keep raw sign pixels for review.
        for key, match, limit in [('start', i == 0, 1), ('change', change >= 1500, 3),
                                  ('edge', edge >= 100, 3), ('overlap', right >= MIN_OVERLAP, 6)]:
            group = samples.setdefault(key, {})
            if match and len(group) < limit:
                group[i] = image
    return rows, {i: image for group in samples.values() for i, image in group.items()}, dy


def summarize(rows, times, samples, dy):
    if not rows or len(times) != len(rows):
        raise ValueError('Expected one timestamp per decoded frame')
    aligned = sum(row['both_grilles_visible'] for row in rows)
    visible = sum(row['inside'] >= 500 for row in rows)
    edge = sum(row['edge'] >= 100 for row in rows)
    changes = sum(row['change'] >= 1500 for row in rows)
    overflow = [i for i, row in enumerate(rows) if row['right'] >= MIN_OVERLAP]
    left = sum(row['left'] >= MIN_OVERLAP for row in rows)
    issues = []
    if dy is None:
        issues.append('No unique common vertical offset for both grilles in the first frame')
    if aligned < .9 * len(rows):
        issues.append('Expected both orange grilles at the fixed seat pose in at least 90% of frames')
    if left:
        issues.append('Yellow detected on the left control grille')
    if visible < 3 or edge < 2 or changes < 2:
        issues.append('Insufficient visible lyrics, right-edge coverage or movement')
    return dict(status='inconclusive' if issues else 'overlap' if overflow else 'clear',
                issues=issues, frames=len(rows), first_s=times[0], last_s=times[-1],
                both_grilles_visible_frames=aligned, visible_frames=visible, right_edge_frames=edge,
                change_frames=changes, left_control_frames=left,
                overflow_frames=len(overflow), overflow_s=[times[i] for i in overflow],
                y_offset_px=dy, crop_xywh=[X, Y+(dy or 0), W, H],
                grille_x_half_open=[[LEFT-44, LEFT], [RIGHT, RIGHT+44]],
                min_overlap_pixels=MIN_OVERLAP,
                notes=['Zero-based frames, decoded PTS seconds. Only recorded frames are assessed.',
                       'First frame locks a common vertical offset. All six orange bar cores and '
                       'their dark surroundings must match in at least 90% of frames.',
                       'Counts are yellow pixels. Edge is x=[1580,1674) inside the sign.',
                       'Change is >=1500 changed interior mask pixels since the preceding frame, not OCR.'],
                examples=[dict(frame=i, seconds=times[i], **rows[i]) for i in sorted(samples)])


def decode(ffmpeg, video, seconds):
    cmd = [str(ffmpeg), '-hide_banner', '-nostats', '-nostdin', '-xerror', '-copyts',
           '-threads', '1', '-filter_threads', '1']
    if seconds is not None:
        cmd += ['-t', str(seconds)]
    height = H + 2*PAD
    cmd += ['-i', str(video), '-map', '0:v:0', '-an', '-vf',
            f'showinfo=checksum=0,crop={W}:{height}:{X}:{Y-PAD},format=rgb24',
            '-fps_mode', 'passthrough', '-threads', '1', '-f', 'rawvideo', '-']
    with tempfile.TemporaryFile() as log:
        with subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=log) as process:
            chunks = iter(lambda: process.stdout.read(height * W * 3), b'')
            images = (np.frombuffer(raw, np.uint8).reshape(height, W, 3) for raw in chunks)
            rows, samples, dy = measure(images)
            if process.wait():
                log.seek(0)
                raise ValueError(log.read()[-1024:].decode(errors='replace'))
        log.seek(0)
        lines = log.readlines()
        base, pts = read_timestamps(lines, len(rows))
        if sum(b'Parsed_showinfo_' in line and b' s:2160x1214 ' in line for line in lines) != len(rows):
            raise ValueError('Expected an unscaled 2160x1214 seat recording')
    return summarize(rows, [round(float(t * base), 6) for t in pts], samples, dy), samples


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('video', type=Path)
    parser.add_argument('--seconds', type=float, help='Only inspect the first N seconds')
    parser.add_argument('--sheet', type=Path, help='New PNG with raw sign crops in JSON example order')
    args = parser.parse_args()
    ffmpeg = next((Path(__file__).resolve().parents[1] / 'build/capture').rglob('ffmpeg*.exe'), None)
    if not ffmpeg:
        parser.error('Missing FFmpeg in xr/build/capture')
    try:
        result, samples = decode(ffmpeg, args.video.resolve(strict=True), args.seconds)
        if args.sheet:
            from PIL import Image
            sheet = Image.fromarray(np.vstack([samples[i] for i in sorted(samples)]))
            with args.sheet.open('xb') as output:
                sheet.save(output, format='PNG')
        print(json.dumps(dict(video=args.video.name, **result), indent=2, allow_nan=False))
        return {'clear': 0, 'overlap': 1, 'inconclusive': 2}[result['status']]
    except (OSError, ValueError) as exc:
        parser.error(str(exc))


if __name__ == '__main__':
    raise SystemExit(main())
