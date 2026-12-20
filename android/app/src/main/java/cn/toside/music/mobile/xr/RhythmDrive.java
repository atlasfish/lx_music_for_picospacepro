package cn.toside.music.mobile.xr;

import cn.toside.xr.audio.MusicMeter;

/** Per-scene envelopes. No scene motion advances the player's clock. */
public final class RhythmDrive {
    private final MusicMeter.Reading source = new MusicMeter.Reading();
    private boolean live;
    private int lastBeat, epoch;
    private float gain;
    float energy, low, mid, high, hit, swell;
    float front = 2f, crest;
    boolean kick;
    int revision;

    private static float approach(float previous, float target, float dt, float seconds) {
        float value = previous + (target - previous) * dt / (dt + seconds);
        return value < .0005f ? 0f : value;
    }

    void reset() {
        live = kick = false;
        energy = low = mid = high = hit = swell = crest = gain = 0;
        front = 2f;
        revision++;
    }

    void advance(float dt, boolean playing, float strength) {
        boolean fresh = source.read();
        boolean next = playing && fresh && strength > 0f;
        boolean changed = epoch != source.epoch;
        if ((live && !next) || changed) revision++;
        if (changed) { front = 2f; crest = 0; }
        epoch = source.epoch;
        // Consume events even while muted. Unpausing or changing mode must not
        // play back a backlog of kicks from an earlier part of the song.
        kick = live && next && !changed && source.beat != lastBeat && source.hit > .16f;
        lastBeat = source.beat;
        live = next;
        gain = approach(gain, strength, dt, .12f);
        float scale = live ? gain : 0;
        boolean soft = strength <= .4f;
        float accent = soft ? scale * .52f : scale;
        energy = approach(energy, source.energy * scale, dt, live ? .12f : .08f);
        low = approach(low, source.low * scale, dt, live && soft ? .19f : .055f);
        mid = approach(mid, source.mid * scale, dt, live ? (soft ? .38f : .145f) : .10f);
        high = approach(high, Math.min(1, source.high * 2.7f) * accent, dt, soft ? .10f : .033f);
        hit = approach(hit, source.hit * accent, dt, kick ? .009f : .045f);
        // Expand the sustained envelope around typical mastered levels so
        // quiet passages and strong passages differ even on compressed music.
        float bloom = Math.max(0, Math.min(1, (source.swell - .30f) * 2.4f));
        swell = approach(swell, bloom * scale, dt, live ? .36f : .12f);
        if (kick) {
            front = 0;
            crest = source.hit * accent;
        } else {
            front = Math.min(2f, front + dt * 2.05f);
            crest = approach(crest, 0, dt, live && !changed ? .45f : .045f);
        }
    }
}
