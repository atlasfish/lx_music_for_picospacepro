"""Generate original stereo instrumentals. Python 3, numpy, soundfile with Vorbis.
These WAV-free fixtures are checked in. Building the APK does not need Python.
"""
from pathlib import Path
import numpy as np
import soundfile as sf

OUT = Path(__file__).resolve().parents[2] / 'android/app/src/main/assets/listening'
SR = 44100
TAU = np.pi * 2
# Each bar has a bass root and four notes in the right hand.
HARMONY = [
    [(38, 57, 61, 64, 66), (37, 56, 59, 64, 68), (35, 54, 57, 61, 66), (40, 56, 59, 62, 66),
     (33, 52, 56, 59, 61), (42, 57, 61, 64, 69), (35, 54, 57, 61, 64), (40, 56, 59, 62, 64)],
    [(36, 55, 59, 62, 64), (43, 59, 62, 67, 69), (41, 57, 60, 64, 67), (40, 55, 59, 62, 67),
     (38, 53, 57, 60, 65), (33, 52, 55, 60, 64), (41, 57, 60, 64, 67), (43, 55, 59, 62, 69)],
    [(33, 53, 57, 60, 64), (36, 55, 59, 62, 67), (31, 53, 55, 59, 62), (38, 53, 57, 60, 64)],
]
MELODY = [
    [76, 73, 69, 68, 71, 73, 68, None, 69, 71, 73, 76, 78, 76, 71, None,
     73, 76, 71, 69, 68, 69, 73, 76, 78, 76, 73, 71, 68, None, 69, None],
    [76, None, 79, 83, 81, 79, 74, None, 72, 76, 79, None, 76, 74, 71, None,
     69, None, 72, 77, 76, 72, 69, None, 67, 69, 72, 76, 74, None, 72, None],
    [69, None, 72, 76, 74, 79, 76, None, 71, None, 74, 71, 69, 65, 64, None],
]


def render(track, name, tempo, bars):
    rng = np.random.default_rng(5241 + track)
    beat = 60 / tempo
    out = np.zeros((int(SR * (bars * 4 * beat + 4)), 2), dtype=np.float64)

    def add(at, mono, pan):
        pos = int(SR * (at * beat + .075))
        length = min(len(mono), len(out) - pos)
        if length > 0:
            a = (.5 + .5 * pan) * np.pi / 2
            out[pos:pos+length, 0] += mono[:length] * np.cos(a)
            out[pos:pos+length, 1] += mono[:length] * np.sin(a)

    def note(at, pitch, gain, pan, length, kind='tine'):
        t = np.arange(int(SR * length)) / SR
        p = TAU * (440 * 2 ** ((pitch - 69) / 12)) * t
        if kind == 'bass':
            tone = np.sin(p) + .23 * np.sin(2 * p) + .075 * np.sin(3 * p)
            env = (1 - np.exp(-90*t)) * np.exp(-1.27*t)
        elif kind == 'pad':
            tone = .5 * np.sin(p*1.0019) + .5 * np.sin(p*.9976) + .14 * np.sin(2*p)
            env = (1 - np.exp(-2.65*t)) * np.exp(-.38*t)
        else:
            tines = .7 if kind == 'lead' else .28
            tone = np.sin(p + tines * np.exp(-4*t) * np.sin(p*2.001))
            tone += .23 * np.sin(2.003*p) * np.exp(-2.7*t) + .13 * np.sin(3.996*p) * np.exp(-6*t)
            tone += .19 * np.sin(.997*p) + .065 * np.sin(p*5.006) * np.exp(-9*t)
            env = (1 - np.exp(-220*t)) * np.exp(-t * (1.25 if kind == 'lead' else 1.8))
        add(at, gain * tone * env * np.minimum(1., (length - t)*6.5), pan)

    for bar in range(bars):
        base = bar * 4
        chord = HARMONY[track][bar % len(HARMONY[track])]
        for j, p in enumerate(chord[1:]):
            pan = (j - 1.5) * .33
            note(base + .025*j, p, .084, pan, 3.7)
            if bar % 16 not in [6, 7]:
                note(base, p - (12 if j in [1, 3] else 0), .036, -pan, beat*5, 'pad')
        if bar < bars - 1:
            for j in range(4):
                offset = (.5, 1.53, 2.45, 3.57)[j]
                note(base + offset, chord[(bar + j) % 4 + 1] + 12, rng.uniform(.018, .037), .42*(-1)**j, 1.7)
        for n in range(4):
            seq = MELODY[track]
            p = seq[(base+n) % len(seq)]
            if p is None or (bar + 1 == bars and n > 0):
                continue
            at = base + n + (0, .17, .0, .48)[n] + rng.uniform(0, .027)
            if 8 <= bar < 16 and n in [1, 3]:
                at -= .18
                p = chord[2 + n//2] + 12
            note(at, p, rng.uniform(.107, .149), -.06, 3.5, 'lead')
        note(base, chord[0], .178, 0, 2.65*beat, 'bass')
        if bar < bars - 1:
            note(base + 2.53, chord[0] + (7 if bar % 2 == 0 else 12), .107, .02, 1.35*beat, 'bass')
        if track == 1 or bar < 2 or bar >= bars-2 or bar % 16 in (14, 15):
            continue
        for pulse in [0, 2.5] if bar % 4 != 3 else [0, 1.75, 2.5]:
            t = np.arange(int(.45*SR))/SR
            add(base + pulse, .32*(1-np.exp(-800*t))*np.sin(TAU*(51*t+1.65*(1-np.exp(-42*t))))*np.exp(-12*t), 0)
        for pulse in [1.025, 3.035]:
            t = np.arange(int(.18*SR))/SR
            noise = rng.standard_normal(len(t))
            add(base + pulse, (.058*np.sin(TAU*194*t) + .043*noise)*np.exp(-24*t), .15)
        for pulse in range(8):
            t = np.arange(int(.105*SR))/SR
            hat = np.diff(rng.standard_normal(len(t)+1))*np.exp(-53*t)
            add(base + pulse*.5 + (pulse%2)*.045, (.011+.008*(pulse%2))*hat, -.35+.1*pulse)

    dry = out.copy()
    for sec, gain in [(.034, .084), (.064, .067), (.109, .054), (.169, .043), (.75*beat, .124), (1.5*beat, .059)]:
        n = int(sec*SR)
        out[n:] += dry[:-n, ::-1] * gain
    out = np.tanh(1.5*out)
    out *= .775/np.max(np.abs(out))
    out[-3*SR:] *= np.linspace(1, 0, 3*SR)[:, None]
    path = OUT / f'{name}.ogg'
    with sf.SoundFile(path, 'w', SR, 2, format='OGG', subtype='VORBIS') as stream:
        for start in range(0, len(out), 8192):
            stream.write(out[start:start+8192])
    audio, rate = sf.read(path)
    assert audio.shape == out.shape and rate == SR and np.abs(audio).max() < 1
    print(name, f'{len(audio)/rate:.1f}s, peak {np.abs(audio).max():.3f}, RMS {np.sqrt(np.mean(audio**2)):.3f}')


if __name__ == '__main__':
    OUT.mkdir(parents=True, exist_ok=True)
    for index, args in enumerate([('coast', 80, 32), ('egret', 72, 24), ('orbit', 96, 24)]):
        render(index, *args)
