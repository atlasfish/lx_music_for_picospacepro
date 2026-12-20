package cn.toside.xr.audio;

import java.nio.ByteBuffer;

/**
 * Music is mixed in-place in the playback chain, before Media3 volume and sink.
 * No additional player, AudioTrack, file decoder or free-running music clock.
 * PCM16 stereo is bit-for-bit dry with both effects disengaged.
 */
public final class RoomMix {
    public static final int NONE = 0, TRAIN = 1, HYPER = 2, RAIN = 3;
    public static volatile float low, energy;
    private static volatile float panTarget;
    private static volatile int ambience;
    public static volatile long buffers;
    public static volatile float activePan;
    public static volatile float ambienceGain;

    public static void setDeck(float right, float forward, boolean enabled) {
        // Bounded angular cues. Smooth the change on the audio thread, not on
        // the rendering thread. A close speaker must never cause a gain spike.
        if (!enabled || !Float.isFinite(right) || !Float.isFinite(forward)) {
            panTarget = 0;
            return;
        }
        float distance = (float)Math.sqrt(right * right + forward * forward);
        panTarget = Math.max(-1, Math.min(1, 1.5f * right / Math.max(.38f, distance)));
    }
    public static void setAmbience(int scene) {
        ambience = scene >= TRAIN && scene <= RAIN ? scene : NONE;
    }
    static void clearMeter() { MusicMeter.clear(); }

    public final int sampleRate;
    final MusicMeter meter;
    private final float[] delaysL, delaysR;
    private final float[] gains = new float[4];
    private final float ramp, azimuth, noiseSmooth, dropDecay, trackDecay;
    private final int delayMask, reflection1, reflection2;
    private int cursor, noise = 0x31415926;
    private float pan, brown, wind, rainEnv, trackEnv, tapWave, tapSpeed;
    private int jointCounter, dropCounter, nextTap;

    public RoomMix(int sampleRate) {
        this.sampleRate = sampleRate;
        meter = new MusicMeter(sampleRate);
        int size = Integer.highestOneBit(sampleRate / 3) * 2;
        delaysL = new float[size];
        delaysR = new float[size];
        delayMask = size - 1;
        reflection1 = sampleRate * 79 / 1000;
        reflection2 = sampleRate * 137 / 1000;
        noiseSmooth = constant(sampleRate, .003);
        dropDecay = 1 - constant(sampleRate, .068);
        trackDecay = 1 - constant(sampleRate, .039);
        ramp = 1f / (.38f * sampleRate);
        azimuth = constant(sampleRate, .028);
        dropCounter = sampleRate / 3;
    }

    private static float constant(int rate, double seconds) {
        return (float)(1 - Math.exp(-1 / (rate * seconds)));
    }

    private static short pcm(float value) {
        return (short)Math.max(-32768, Math.min(32767, Math.round(value)));
    }
    private float random() {
        noise ^= noise << 13;
        noise ^= noise >>> 17;
        noise ^= noise << 5;
        return noise * 4.656613e-10f;
    }

    /** Caller supplies native-endian, complete PCM frames and enough output space. */
    public void process(ByteBuffer source, ByteBuffer out, int channels) {
        final int scene = ambience;
        final float direction = scene == NONE ? panTarget : 0;
        final float itd = .00056f * sampleRate;
        while (source.remaining() >= channels * 2) {
            short dryL = source.getShort();
            short dryR = channels == 1 ? dryL : source.getShort();
            float mid = (dryL + dryR) * .5f;
            // Keep train noise, reflections, rain and speaker movement out of
            // the detector, even with the strongest spatial effects enabled.
            meter.add(dryL, dryR);
            delaysL[cursor] = dryL;
            delaysR[cursor] = dryR;
            float l = dryL, r = dryR;

            pan += azimuth * (direction - pan);
            if (Math.abs(pan) > .0001f) {
                // Delay and attenuate only the far ear. Fractional samples
                // prevent zipper noise while moving the physical source.
                float amount = Math.abs(pan);
                float offset = amount * itd;
                int whole = (int)offset;
                float frac = offset - whole;
                int a = (cursor - whole) & delayMask;
                int b = (a - 1) & delayMask;
                float[] far = pan > 0 ? delaysL : delaysR;
                float farSample = (far[a] * (1-frac) + far[b] * frac) * (1 - amount * .57f);
                // Reduce stereo width only as directionality increases.
                float bleed = amount * .25f;
                if (pan > 0) { l = farSample; r = dryR * (1-bleed) + mid*bleed; }
                else { r = farSample; l = dryL * (1-bleed) + mid*bleed; }
            } else if (direction == 0) pan = 0;

            for (int index = TRAIN; index <= RAIN; index++) {
                gains[index] = scene == index ? Math.min(1f,gains[index]+ramp) : Math.max(0f,gains[index]-ramp);
            }
            if (gains[TRAIN] != 0) {
                // Low rolling noise plus a soft pair of wheel joints.
                float n = random();
                brown += noiseSmooth * (n - brown);
                if (jointCounter-- <= 0) {
                    trackEnv = 1;
                    jointCounter = sampleRate * ((nextTap++ & 1)==0 ? 113 : 483) / 1000;
                }
                trackEnv *= trackDecay;
                float rumble = gains[TRAIN] * (brown * (1100 + 2250*trackEnv) + n * (18 + 100*trackEnv));
                l += rumble;
                r += rumble * .87f;
            }
            if (gains[HYPER] != 0) {
                // Two sparse cross-channel early reflections of this song.
                int a = (cursor-reflection1) & delayMask, b = (cursor-reflection2) & delayMask;
                l += gains[HYPER] * (.057f * delaysR[a] + .027f * delaysL[b]);
                r += gains[HYPER] * (.057f * delaysL[a] + .027f * delaysR[b]);
            }
            if (gains[RAIN] != 0) {
                wind += noiseSmooth * 2 * (random() - wind);
                if (dropCounter-- <= 0) {
                    rainEnv = 1;
                    tapWave = 0;
                    tapSpeed = (810 + 230 * random()) / sampleRate;
                    dropCounter = (int)(sampleRate * (1.8f + 1.1f * random()));
                }
                rainEnv *= dropDecay;
                tapWave += tapSpeed * (1.27f - .27f*rainEnv);
                if (tapWave > 1) tapWave -= 1;
                float wave = tapWave * 2 - 1;
                float drop = 4 * wave * (1 - Math.abs(wave)) * rainEnv * 205;
                l += gains[RAIN]*(wind * 580 + drop*.65f);
                r += gains[RAIN]*(wind * 480 + drop);
            }
            out.putShort(pcm(l));
            out.putShort(pcm(r));
            cursor = (cursor+1) & delayMask;
        }
        activePan = pan;
        ambienceGain = gains[TRAIN]+gains[RAIN]+gains[HYPER];
        buffers++;
    }
}
