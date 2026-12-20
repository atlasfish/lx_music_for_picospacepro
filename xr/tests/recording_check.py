"""Compare MP4 audio with a bundled listening track. Track time = MP4 time + offset.

Exit 0 for consistent waveform matches, 1 for review, 2 for input/tool errors.
This measures decoded audio only. It cannot establish the cause of a timing change.
"""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess

os.environ['OPENBLAS_NUM_THREADS'] = '1'
os.environ['OMP_NUM_THREADS'] = '1'
import numpy as np

ROOT = Path(__file__).resolve().parents[2]
RATE = 4000
MIN_NCC = 0.70
PEAK_MARGIN = 0.035
JITTER = RATE // 1000
SHIFT = RATE // 100  # 10 ms


def run(ffmpeg, path, *options):
    command = [str(ffmpeg), '-nostdin', '-hide_banner', '-threads', '1',
               '-filter_threads', '1', '-i', str(path.resolve()), '-threads', '1', *options]
    result = subprocess.run(command, capture_output=True)
    if result.returncode:
        raise ValueError(result.stderr.decode(errors='replace')[-1500:])
    return result


def decode(ffmpeg, path):
    # Honour initial stream delay and gaps in the recording's timestamp sequence.
    result = run(ffmpeg, path, '-v', 'error', '-map', '0:a:0', '-ac', '1',
                 '-af', f'aresample={RATE}:async=1:first_pts=0', '-f', 'f32le', '-')
    samples = np.frombuffer(result.stdout, '<f4').astype(float)
    if not len(samples) or not np.isfinite(samples).all():
        raise ValueError(f'Empty or invalid audio in {path}')
    return samples


def black_frames(ffmpeg, path):
    result = run(ffmpeg, path, '-map', '0:v:0', '-vf', 'blackframe=amount=100:threshold=24',
                 '-an', '-f', 'null', '-')
    log = result.stderr.decode(errors='replace')
    return [float(t) for t in re.findall(r'pblack:100\s+pts:\S+\s+t:([\d.-]+)', log)]


def candidates(reference, capture):
    """Linear correlation via FFT with per-lag mean and energy normalization."""
    n = 1 << (len(reference) + RATE - 1).bit_length()
    spectrum = np.fft.rfft(reference, n)
    sums = np.r_[0., reference.cumsum()]
    squares = np.r_[0., (reference ** 2).cumsum()]
    for start in range(0, len(capture), RATE):
        window = capture[start:start + RATE]
        size = len(window)
        centered = window - window.mean()
        peaks = []
        if RATE // 10 <= size <= len(reference) and centered.std() > 1e-5:
            dots = np.fft.irfft(spectrum * np.fft.rfft(centered, n).conj())[:len(reference)-size+1]
            energy = squares[size:] - squares[:-size] - (sums[size:] - sums[:-size]) ** 2 / size
            # Avoid spurious peaks from roundoff in silent OGG tails.
            valid = energy > size * 1e-9
            dots[~valid] = 0
            dots[valid] /= np.sqrt(energy[valid] * (centered @ centered))
            for _ in range(8):
                index = int(dots.argmax())
                value = min(1., float(dots[index]))
                if peaks and value < max(MIN_NCC, peaks[0][1] - PEAK_MARGIN):
                    break
                peaks.append((index - start, value))
                dots[max(0, index - SHIFT):index + SHIFT + 1] = 0
        yield peaks


def consensus(windows):
    # A repeated phrase can win a single window by a small margin. Vote for
    # all near-ties and tolerate a few samples of clock variation across windows.
    votes = {}
    for peaks in windows:
        for offset, score in peaks:
            if score >= MIN_NCC:
                votes[offset] = votes.get(offset, 0.) + score

    def support(offset):
        return sum(votes.get(i, 0.) for i in range(offset - JITTER, offset + JITTER + 1))

    if not votes:
        return None, False, [None] * len(windows)
    best = max(votes, key=lambda k: (support(k), votes[k]))
    tied = any(abs(k - best) > SHIFT and abs(support(k) - support(best)) < 1e-5 for k in votes)
    chosen = []
    for peaks in windows:
        usable = [p for p in peaks if p[1] >= MIN_NCC]
        chosen.append(max(usable, key=lambda p: (support(p[0]), p[1]), default=None))
    return best, tied, chosen


def refine_shift(reference, window, start, best, peaks):
    """Check the consensus and competing peaks at 1/8 sample resolution.

    A short tonal excerpt can have many similar peaks. The true peak may
    fall between samples and miss even the top eight integer candidates.
    """
    centered = window - window.mean()
    norm = np.linalg.norm(centered)
    taps = np.arange(-7, 9)
    candidates_at = [(best, JITTER)] + [(offset, 1) for offset, _ in peaks]
    local = None
    rival = peaks[0][1]
    for offset, radius in candidates_at:
        left = start + offset - radius + taps[0]
        right = start + offset + radius + taps[-1] + len(window)
        if left < 0 or right > len(reference):
            continue
        for phase in range(8):
            delta = taps - phase / 8
            weights = np.sinc(delta) * np.sinc(delta / 8)
            signal = np.correlate(reference[left:right], weights, 'valid')
            for index in range(2 * radius + 1):
                segment = signal[index:index + len(window)]
                x = segment - segment.mean()
                energy = np.linalg.norm(x)
                if energy > 0:
                    score = min(1., float(x @ centered / (energy * norm)))
                    lag = offset - radius + index + phase / 8
                    if abs(lag - best) <= JITTER:
                        if local is None or score > local[1]:
                            local = (lag, score)
                    elif abs(lag - best) >= SHIFT:
                        rival = max(rival, score)
    # Keep marginal wins under review, including ties from identical repetitions.
    return local if local and local[1] > rival + .005 else None


def quiet_spans(reference, capture, chosen):
    """Flag >=75 ms near silence in material expected to have signal."""
    block = RATE // 40
    quiet = []
    for start in range(0, len(capture) - block + 1, block):
        peak = chosen[start // RATE]
        if peak is None:
            continue
        pos = start + round(peak[0])
        expected = reference[pos:pos + block].std()
        if expected > .001 and capture[start:start + block].std() < .01 * expected:
            if quiet and quiet[-1][1] == start:
                quiet[-1][1] += block
            else:
                quiet.append([start, start + block])
    return [[a / RATE, b / RATE] for a, b in quiet if b - a >= 3 * block]


def analyze(reference, capture):
    windows = list(candidates(reference, capture))
    best, tied, chosen = consensus(windows)
    matched = [peak for peak in chosen if peak]
    issues = []
    if not matched:
        issues.append('no_match')
    elif tied:
        issues.append('ambiguous_offset')
    support_count = sum(p is not None and abs(p[0] - best) <= JITTER for p in chosen)
    refinements = {}
    if support_count >= 2 and not tied:
        for second, peak in enumerate(chosen):
            if peak and abs(peak[0] - best) >= SHIFT:
                start = second * RATE
                winner = refine_shift(reference, capture[start:start + RATE], start,
                                      best, windows[second])
                # Only overturn a shift for a stronger peak at the established offset.
                if winner:
                    refinements[second] = dict(integer_offset_s=peak[0] / RATE,
                                               integer_peak_ncc=round(windows[second][0][1], 5))
                    chosen[second] = winner
                    windows[second].insert(0, winner)
                    support_count += 1
        matched = [peak for peak in chosen if peak]
    if matched and support_count < 2:
        issues.append('insufficient_consensus')
    rows = []
    for second, (peaks, peak) in enumerate(zip(windows, chosen)):
        end = min(second + 1, len(capture) / RATE)
        status = 'matched'
        if not peak:
            if end - second < .1:
                status = 'too_short'
            elif capture[second * RATE:(second + 1) * RATE].std() <= 1e-5:
                status = 'silent'
            else:
                status = 'unmatched'
        elif abs(peak[0] - best) >= SHIFT:
            status = 'shifted'
        if status not in ('matched', 'too_short'):
            issues.append(f'{status}@{second}s')
        rows.append(dict(start_s=second, end_s=end, status=status,
                         offset_s=peak[0] / RATE if peak else None,
                         ncc=round(peak[1], 5) if peak else None,
                         peak_ncc=round(peaks[0][1], 5) if peaks else None,
                         **refinements.get(second, {})))
    gaps = quiet_spans(reference, capture, chosen)
    if gaps:
        issues.append('possible_dropout')
    median = float(np.median([p[1] for p in matched])) if matched else None
    return dict(audio_s=len(capture) / RATE,
                track_minus_mp4_s=best / RATE if support_count >= 2 and not tied else None,
                consensus_windows=support_count, matched_windows=len(matched),
                median_matched_ncc=round(median, 5) if matched else None,
                quiet_spans_s=gaps, issues=issues, windows=rows)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mp4', type=Path)
    parser.add_argument('--track', required=True, choices=('coast', 'egret', 'orbit'))
    parser.add_argument('--ffmpeg', type=Path)
    parser.add_argument('--output', type=Path)
    parser.add_argument('--black-frames', action='store_true', help='Also scan every frame for all luma values < 24')
    args = parser.parse_args()
    try:
        ffmpeg = args.ffmpeg or next((ROOT / 'xr/build/capture').rglob('ffmpeg*.exe'), None)
        if not ffmpeg:
            raise ValueError('Cannot find ffmpeg. Specify --ffmpeg.')
        source = ROOT / 'android/app/src/main/assets/listening' / (args.track + '.ogg')
        report = analyze(decode(ffmpeg, source), decode(ffmpeg, args.mp4))
        report.update(recording=str(args.mp4), track=args.track)
        if args.black_frames:
            report['black_frames_s'] = black_frames(ffmpeg, args.mp4)
            if report['black_frames_s']:
                report['issues'].append('black_frames')
        data = json.dumps(report, indent=2, allow_nan=False)
        if args.output:
            if args.output.resolve() in (source.resolve(), args.mp4.resolve(), ffmpeg.resolve()):
                raise ValueError('Output would overwrite an input.')
            args.output.write_text(data + '\n', encoding='utf-8')
        else:
            print(data)
        return int(bool(report['issues']))
    except (OSError, ValueError) as exc:
        parser.error(str(exc))


if __name__ == '__main__':
    raise SystemExit(main())
