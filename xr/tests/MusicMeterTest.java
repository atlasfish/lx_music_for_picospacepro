package cn.toside.xr.audio;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;

/** Deterministic, speaker-free tests of the same code the Media3 sink calls. */
public final class MusicMeterTest {
    private final MusicMeter.Reading reading = new MusicMeter.Reading();
    private final RoomMix mix;
    private final int rate, block;
    private final ByteBuffer in, out;
    private long sample;

    private static void check(boolean value, String description) {
        if (!value) throw new AssertionError(description);
    }

    private MusicMeterTest(int rate) {
        this.rate = rate;
        block = (rate + 50) / 100;
        in = ByteBuffer.allocate(block * 4).order(ByteOrder.nativeOrder());
        out = ByteBuffer.allocate(block * 4).order(ByteOrder.nativeOrder());
        RoomMix.clearMeter();
        RoomMix.setDeck(0, 0, false);
        RoomMix.setAmbience(RoomMix.NONE);
        mix = new RoomMix(rate);
    }

    private void tone(int n, int hz, int level, boolean antiPhase) {
        for (int i=0; i<n; i++) {
            in.clear();
            for (int j=0; j<block; j++,sample++) {
                short v = (short)(Math.sin(2 * Math.PI * hz * sample / rate) * level);
                in.putShort(v).putShort(antiPhase ? (short)-v : v);
            }
            in.flip();
            out.clear();
            mix.process(in, out, 2);
        }
        reading.read();
    }

    private void spectrum() {
        tone(100, 60, 6000, true);
        check(reading.low > .75f && reading.mid < .28f && reading.high < .03f, "stereo bass");
        int first = reading.beat;
        tone(250, 60, 6000, false);
        check(reading.beat == first && first == 1, "sustained bass count at 1s=" + first + " after 3.5s=" + reading.beat);
        tone(80, 900, 6000, false);
        check(reading.mid > .75f && reading.low < .14f && reading.high < .31f, "mid separation");
        tone(80, 9500, 6000, false);
        check(reading.high > .82f && reading.mid < .27f && reading.low < .03f, "high separation");
        tone(100, 60, 10, false);
        check(reading.hit == 0 && reading.energy == 0 && reading.low == 0, "noise floor");
        float quiet = reading.swell;
        tone(140, 920, 16000, false);
        check(reading.swell > quiet + .45f, "no sustained transition");
        float loud = reading.swell;
        tone(170, 920, 200, false);
        check(reading.swell < .35f * loud, "no section release");
        int count = reading.beat;
        for (int scene : new int[]{1, 2, 3, 0}) {
            RoomMix.setAmbience(scene);
            tone(170, 0, 0, false);
            check(reading.energy == 0 && reading.low == 0 && reading.mid == 0 &&
                reading.high == 0 && reading.beat == count, "ambience leakage");
        }
        System.out.printf("%d Hz | low, mid, high, anti-phase, silence, section and ambience separation OK%n", rate);
    }

    private void rhythm() {
        for (int i = 0; i < 32; i++) {
            tone(2, 70, 9500, false);
            check(reading.beat == i + 1 && reading.hit > .7f, "missed kick " + i);
            tone(4, 0, 0, false);
            tone(3, 70, 8500, false);
            check(reading.beat == i + 1, "retriggered ringing kick");
            tone(41, 0, 0, false);
            check(reading.hit < .05f, "beat didn't decay");
        }
        System.out.printf("%d Hz | 120 BPM: 32 hits / 32, 0 duplicate triggers%n", rate);
    }

    private void clock() throws InterruptedException {
        long start = 1_000_000_000_000L;
        // Pre-buffer a second before the music becomes audible. A kick at
        // 500 ms must remain invisible while the head is at 400 ms.
        mix.meter.beginBuffer(start);
        tone(50, 0, 0, false);
        tone(10, 66, 13000, false);
        tone(40, 0, 0, false);
        check(!reading.read(), "published decoded data early");
        mix.meter.advanceTo(start + 400_000L);
        check(reading.read() && reading.beat == 0 && reading.hit == 0, "pre-echo");
        mix.meter.advanceTo(start + 500_000L);
        check(reading.read() && reading.beat == 1 && reading.hit > .65f, "kick not aligned");
        int epoch = reading.epoch;
        Thread.sleep(260);
        check(!reading.read(), "stale signal remained live");
        mix.meter.beginBuffer(start + 20_000_000L);
        check(!reading.read() && reading.hit == 0 && reading.epoch != epoch, "seek residue");
        tone(50, 0, 0, false);
        mix.meter.advanceTo(start + 20_400_000L);
        check(reading.read() && reading.beat == 0 && reading.low == 0, "old beat replayed");
        RoomMix.clearMeter();
        check(!reading.read() && reading.beat == 0, "flush residue");
        System.out.println("PTS queue, stalled clock, discontinuity and flush OK");
    }

    // Optional raw, stereo 44.1 kHz PCM produced locally from bundled fixtures.
    private void fixture(String path) throws IOException {
        ByteBuffer pcm = ByteBuffer.wrap(Files.readAllBytes(Paths.get(path))).order(ByteOrder.LITTLE_ENDIAN);
        int windows = pcm.remaining() / in.capacity();
        float[][] samples = new float[5][windows];
        boolean[] hits = new boolean[windows];
        int lastBeat=0;
        long begin = System.nanoTime();
        for (int k=0; k<windows; k++) {
            in.clear();
            in.put(pcm.array(), k * in.capacity(), in.capacity()).flip();
            out.clear();
            mix.process(in, out, 2);
            reading.read();
            hits[k]=reading.beat!=lastBeat;
            lastBeat=reading.beat;
            samples[0][k] = reading.low;
            samples[1][k] = reading.mid;
            samples[2][k] = reading.high;
            samples[3][k] = reading.hit;
            samples[4][k] = reading.swell;
        }
        double seconds = (System.nanoTime() - begin) / 1e9;
        System.out.printf("%s | %.2f s, %d low onsets, wall %.3f s, P50/P95/P99 of low, mid, high, hit, swell:%n",
            Paths.get(path).getFileName(), windows * .01, reading.beat, seconds);
        for (float[] group : samples) {
            Arrays.sort(group);
            System.out.printf(" %.2f/%.2f/%.2f", group[windows/2], group[windows*95/100], group[windows*99/100]);
        }
        System.out.println();
        check(reading.beat > 4 && samples[4][windows / 2] > .1f, "no signal in sample");
        String name = Paths.get(path).getFileName().toString();
        if ("coast.pcm".equals(name)) checkAuthoredDrums(hits,80,32);
        if ("orbit.pcm".equals(name)) checkAuthoredDrums(hits,96,24);
    }

    // The drum score is defined in xr/tools/render_music.py. These are
    // timestamps in the released, Vorbis-decoded audio, not synthetic clicks.
    private void checkAuthoredDrums(boolean[] hits, int tempo, int bars) {
        int expected=0, detected=0;
        for (int bar=2;bar<bars-2;bar++) {
            if (bar%16>=14) continue;
            for (double beat : bar%4==3 ? new double[]{0,1.75,2.5} : new double[]{0,2.5}) {
                double expectedTime=(.075+(bar*4+beat)*60/tempo)*100;
                int index=(int)Math.floor(expectedTime);
                expected++;
                for(int i=index-3;i<=index+3;i++) {
                    if(hits[i] && Math.abs(i+.5-expectedTime)<=3.000001) { detected++; break; }
                }
            }
        }
        System.out.printf("Authored drums at %d BPM: %d/%d within 30 ms%n",tempo,detected,expected);
        check(detected>=.9*expected, "missed too many authored kicks");
    }

    public static void main(String[] args) throws Exception {
        for (int rate : new int[]{32000, 44100, 48000, 96000}) {
            new MusicMeterTest(rate).spectrum();
            new MusicMeterTest(rate).rhythm();
        }
        new MusicMeterTest(48000).clock();
        for (String path : args) new MusicMeterTest(44100).fixture(path);
        System.out.println("MusicMeter OK");
    }
}
