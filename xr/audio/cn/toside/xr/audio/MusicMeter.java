package cn.toside.xr.audio;

/**
 * Analysis is on dry PCM. The player often decodes several hundred milliseconds
 * ahead, so a small FIFO of 10 ms windows is read by the sink's media clock,
 * never by queueInput or a second playback timer. Only a packed snapshot is
 * shared with the scene thread. The playback path does not allocate per block.
 */
public final class MusicMeter {
    private static final int MASK = 511;
    private static final long UNSET = Long.MIN_VALUE;
    private final long[] levels = new long[MASK + 1];
    private final long[] positions = new long[MASK + 1];
    private int read, write;
    private long originUs = UNSET, samples;
    private final int rate, window;
    private final Bands left, right;
    private float power, reference = 3600, peakBass, backgroundBass, hit, swell;
    private int remaining, refractory, beat;
    private static volatile long published, publishedAtNs;
    private static volatile int generation;

    // One reusable receiver per scene. Stale buffers (focus loss, gaps in
    // playback) can't hold a light at full strength while the world runs.
    public static final class Reading {
        public float energy, low, mid, high, hit, swell;
        public int beat, epoch;
        public boolean read() {
            long when = publishedAtNs;
            long value = published;
            epoch = generation;
            beat = (int)(value >>> 48);
            energy = (value & 255) / 255f;
            low = ((value >>> 8) & 255) / 255f;
            mid = ((value >>> 16) & 255) / 255f;
            high = ((value >>> 24) & 255) / 255f;
            hit = ((value >>> 32) & 255) / 255f;
            swell = ((value >>> 40) & 255) / 255f;
            return when != 0 && System.nanoTime() - when < 240_000_000L;
        }
    }

    static void clear() {
        published = publishedAtNs = 0;
        RoomMix.energy = RoomMix.low = 0;
        generation++;
    }

    // Topology-preserving state-variable filters give both sides of a
    // Butterworth crossover. Independent channels retain out-of-phase detail.
    private static final class Split {
        private static final float Q_INV = 1.41421356f;
        private final float a, b, c;
        private float s1, s2, low;

        Split(int rate, float hz) {
            float g = (float)Math.tan(Math.PI * Math.min(hz / rate, .42f));
            a = 1 / (1 + g * (g + Q_INV));
            b = g * a;
            c = g * b;
        }
        void reset() { s1 = s2 = low = 0; }
        float high(float x) {
            float d = x - s2;
            float band = a * s1 + b * d;
            low = s2 + b * s1 + c * d;
            s1 = 2 * band - s1;
            s2 = 2 * low - s2;
            return x - Q_INV * band - low;
        }
    }

    private static final class Bands {
        final Split bass, treble;
        float low, mid, high;
        Bands(int rate) {
            bass = new Split(rate, 180);
            treble = new Split(rate, 3200);
        }
        void add(float x) {
            float top = treble.high(bass.high(x));
            low += bass.low * bass.low;
            mid += treble.low * treble.low;
            high += top * top;
        }
        void resetPower() { low = mid = high = 0; }
        void reset() {
            bass.reset();
            treble.reset();
            resetPower();
        }
    }

    MusicMeter(int sampleRate) {
        rate = sampleRate;
        window = remaining = Math.max(1, (rate + 50) / 100);
        left = new Bands(rate);
        right = new Bands(rate);
    }

    void beginBuffer(long timeUs) {
        // An explicit seek normally flushes the processor. Re-anchor as well
        // for discontinuous streams that provide a gap without a flush.
        if (originUs == UNSET || Math.abs(timeUs - (originUs + samples * 1_000_000L / rate)) > 150_000L) {
            if (originUs != UNSET) {
                clear();
                read = write = 0;
                reference = 3600;
                peakBass = backgroundBass = hit = swell = 0;
                refractory = beat = 0;
                power = 0;
                remaining = window;
                left.reset();
                right.reset();
            }
            samples = 0;
            originUs = timeUs;
        }
    }

    void add(float l, float r) {
        left.add(l);
        right.add(r);
        power += l * l + r * r;
        if (--remaining == 0) finish();
    }

    private static long channel(float x) {
        return Math.round(255 * Math.max(0f, Math.min(1f, x)));
    }
    private float rms(float sum) { return (float)Math.sqrt(sum * .5f / window); }

    private void finish() {
        float loud = rms(power);
        float bass = rms(left.low + right.low);
        float middle = rms(left.mid + right.mid);
        float treble = rms(left.high + right.high);
        power = 0;
        left.resetPower();
        right.resetPower();
        remaining = window;
        samples += window;

        // A slow, bounded reference compensates for different masters without
        // turning a noise floor into movement. The section envelope follows
        // sustained passages, not each individual drum transient.
        reference += (loud - reference) * (loud > reference ? .009f : .003f);
        reference = Math.max(1550f, Math.min(12500f, reference));
        float gate = Math.min(1f, Math.max(0f, (loud - 25f) / 125f));
        float envelope = gate * loud / (.53f * loud + .96f * reference);
        float target = Math.min(1f, envelope);
        swell += (target - swell) * (target > swell ? .022f : .012f);

        // Compare with a leaky peak, not just the previous window. A sustained
        // 60 Hz tone varies in RMS across 10 ms windows even without attacks.
        // A 170 ms refractory period ignores double triggers on a ringing kick.
        float attack = (bass - peakBass) / reference;
        hit *= .924f;
        if (refractory > 0) refractory--;
        if (refractory == 0 && loud > 125f && attack > .10f && bass > 1.18f * peakBass && bass > .15f * reference &&
            bass > 1.45f * backgroundBass + 60f && bass > .28f * loud) {
            hit = Math.min(1f, .5f + .72f * attack + .19f * bass / reference);
            refractory = 17;
            beat = (beat + 1) & 65535;
        }
        peakBass = Math.max(bass, peakBass * .93f);
        backgroundBass += (bass - backgroundBass) * .051f;
        long value = channel(envelope)
            | channel(gate * bass / (.49f * bass + .78f * reference)) << 8
            | channel(gate * middle / (.49f * middle + .75f * reference)) << 16
            | channel(gate * treble / (.55f * treble + .35f * reference)) << 24
            | channel(hit) << 32 | channel(swell) << 40 | ((long)beat << 48);
        if (originUs == UNSET) {
            // Standalone use has no sink backlog.
            publish(value);
            return;
        }
        positions[write] = originUs + (samples - window / 2) * 1_000_000L / rate;
        levels[write] = value;
        write = (write + 1) & MASK;
        if (read == write) read = (read + 1) & MASK;
    }

    void advanceTo(long positionUs) {
        int index = -1;
        // One display frame plus smoothing time. Never run on a wall clock
        // while paused. The player position also accounts for playback speed.
        while (read != write && positions[read] <= positionUs + 20_000L) {
            index = read;
            read = (read + 1) & MASK;
        }
        if (index >= 0) publish(levels[index]);
    }

    private static void publish(long value) {
        published = value;
        RoomMix.energy = (value & 255) / 255f;
        RoomMix.low = ((value >>> 8) & 255) / 255f;
        publishedAtNs = System.nanoTime();
    }
}
