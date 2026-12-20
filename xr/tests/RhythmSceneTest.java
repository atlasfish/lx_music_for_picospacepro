package cn.toside.music.mobile.xr;

import cn.toside.xr.audio.RoomMix;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** JVM checks for the real scene envelopes and vertex generator, not GPU timing. */
public final class RhythmSceneTest {
    private final RoomMix mix = new RoomMix(48000);
    private final ByteBuffer block = ByteBuffer.allocate(480 * 4).order(ByteOrder.nativeOrder());
    private final ByteBuffer out = ByteBuffer.allocate(480 * 4).order(ByteOrder.nativeOrder());
    private final RhythmDrive motion = new RhythmDrive();

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }

    private void music(int step, float strength, boolean active) {
        block.clear();
        for (int i=0; i<480; i++) {
            double t = (step % 50) * .01 + i / 48000.;
            short sample = (short)(2200 * Math.sin(t * 2 * Math.PI * 780)
                + (t > .12 ? 0 : 14500 * Math.sin(t * 2 * Math.PI * 64) * Math.exp(-8*t))
                + (t > .04 ? 0 : 1900 * Math.sin(t * 2 * Math.PI * 7200)));
            block.putShort(sample).putShort(sample);
        }
        block.flip();
        out.clear();
        mix.process(block, out, 2);
        motion.advance(.01f, active, strength);
    }

    private static void topology(WaveField water) {
        check(water.triangles.length%3 == 0, "partial triangle");
        for (int index : water.triangles) check(index>=0 && index<water.vertices.length/4, "invalid index");
        for (int i=0; i<water.vertices.length; i+=4) {
            float x = Float.intBitsToFloat(water.vertices[i]);
            float y = Float.intBitsToFloat(water.vertices[i+1]);
            float z = Float.intBitsToFloat(water.vertices[i+2]);
            check(Math.abs(x)<=61 && y>=-5 && y<1 && z>=-36 && z<=36, "outside mesh bounds");
        }
    }

    private static float coord(WaveField mesh,int v,int component) {
        return Float.intBitsToFloat(mesh.vertices[v*4+component]);
    }

    private static void coverage() {
        WaveField water=new WaveField(false);
        final int sides=88, rings=40, grid=1+sides*rings;
        final int count=sides*(rings*6-3);
        check(water.vertices.length/4<8000, "lake mesh budget");
        check(coord(water,0,0)==0 && coord(water,0,2)==0 && (water.vertices[3]>>>24)>0, "uncovered nadir");
        double area=0;
        for(int i=0;i<count;i+=3) {
            int a=water.triangles[i], b=water.triangles[i+1], c=water.triangles[i+2];
            check(a<grid && b<grid && c<grid, "water strip index");
            double x=coord(water,a,0),z=coord(water,a,2);
            double cross=(coord(water,b,0)-x)*(coord(water,c,2)-z)
                -(coord(water,c,0)-x)*(coord(water,b,2)-z);
            check(cross>0, "folded or collapsed lake triangle");
            area+=.5*cross;
        }
        check(Math.abs(area-Math.PI*36*36)<4, "open lake seam");
        for(int i=grid-sides;i<grid;i++) {
            check(water.vertices[4*i+3]>>>24==0, "hard distant edge");
        }
        int[] start=water.vertices.clone();
        water.step(1.3f,new RhythmDrive());
        boolean[] moving=new boolean[4];
        for(int i=0;i<grid;i++) {
            double x=coord(water,i,0), z=coord(water,i,2);
            if (x*x+z*z>4 || water.vertices[4*i+1]==start[4*i+1]) continue;
            moving[(x>0?1:0)+(z>0?2:0)]=true;
        }
        for(boolean part:moving) check(part,"static quadrant under the listener");
        System.out.printf("Lake 360 deg closed grid %.1f m2, %,d vertices including rings and impacts%n",area,water.vertices.length/4);
    }

    private static void reflection() {
        final int cols=96, lower=32, horizon=lower*(cols+1);
        float[] uv=new float[2*(cols+1)*(lower+25)];
        for(int j=0;j<=lower+24;j++) for(int i=0;i<=cols;i++) {
            int start=2*(j*(cols+1)+i);
            uv[start]=i/(float)cols;
            uv[start+1]=Math.min(1-.5f/2048f,j<lower?1-j/(2f*lower):.5f+(j-lower)/48f);
        }
        float[] rest=uv.clone();
        ReflectionWind wind=new ReflectionWind(uv,horizon);
        for(int sample=0;sample<160;sample++) {
            wind.step(sample*.31f,1f);
            int moved=0;
            for(int i=0;i<uv.length;i+=2) {
                check(uv[i]==rest[i],"reflected longitude drift");
                if(i>=horizon*2 || i<2*(cols+1)) {
                    check(uv[i+1]==rest[i+1],"sky, horizon or nadir moved");
                } else {
                    if(uv[i+1]!=rest[i+1]) moved++;
                    check(Math.abs(uv[i+1]-rest[i+1])<.0082f,"excess reflection shift");
                    check(uv[i+1]>uv[i+1+2*(cols+1)],"folded cloud reflection");
                }
            }
            for(int j=0;j<lower;j++) {
                int row=2*j*(cols+1);
                check(uv[row+1]==uv[row+2*cols+1],"reflection seam");
            }
            check(moved>2900,"reflection did not move");
        }
        System.out.printf("Cloud motion under the horizon, aligned seam and poles, %d UV bytes per update%n",uv.length*4);
    }

    private static long colorDelta(WaveField base, WaveField response) {
        long total = 0;
        for (int i=3; i<base.vertices.length; i+=4) {
            int a=base.vertices[i], b=response.vertices[i];
            for (int j=0; j<32; j+=8) total+=Math.abs(((a>>>j)&255)-((b>>>j)&255));
        }
        return total;
    }

    private long mode(float strength) {
        WaveField train=new WaveField(true), rain=new WaveField(false);
        WaveField stillTrain=new WaveField(true), stillRain=new WaveField(false);
        RhythmDrive off=new RhythmDrive();
        int kicks=0;
        long color=0;
        for (int i=0; i<300; i++) {
            music(i, strength, true);
            if (motion.kick) kicks++;
            float when=i*.01f;
            train.step(when,motion);
            rain.step(when,motion);
            if (i==201 || i==251) {
                stillTrain.step(when,off);
                stillRain.step(when,off);
                topology(train);
                topology(rain);
                color+=colorDelta(stillTrain, train);
                check((strength==0)==Arrays.equals(stillRain.vertices,rain.vertices), "rain mode");
                check((strength==0)==Arrays.equals(stillTrain.vertices,train.vertices), "train mode");
            }
        }
        check(kicks==(strength==0?0:5), "missed/duplicated impulses " + kicks);
        for (int i=300; i<450; i++) {
            music(i, strength, false);
            check(!motion.kick, "kick while paused");
            train.step(i*.01f,motion);
            rain.step(i*.01f,motion);
        }
        stillTrain.step(449*.01f,off);
        stillRain.step(449*.01f,off);
        check(Arrays.equals(stillTrain.vertices,train.vertices), "train pulse lingered after pause");
        check(Arrays.equals(stillRain.vertices,rain.vertices), "rain pulse lingered after pause");
        music(450, 1, true);
        check(!motion.kick, "old kick on resume");
        motion.reset();
        check(motion.swell==0 && motion.hit==0 && motion.crest==0, "scene reset");
        System.out.printf("Strength %.2f | %d kicks, sunset RGBA delta %d, pause and scene reset OK%n",
            strength, kicks, color);
        return color;
    }

    private static void ring() {
        WaveField base=new WaveField(false), rain=new WaveField(false);
        RhythmDrive impact=new RhythmDrive(), off=new RhythmDrive();
        impact.kick=true;
        impact.crest=.8f;
        rain.step(1,impact);
        impact.kick=false;
        rain.step(1.3f,impact);
        base.step(1.3f,off);
        check(colorDelta(base,rain)>0, "no local ripple");
        rain.step(2.3f,impact);
        base.step(2.3f,off);
        check(Arrays.equals(base.vertices,rain.vertices), "ripple did not retire");
        int[] original = base.vertices.clone();
        base.step(3,off);
        check(!Arrays.equals(original,base.vertices), "natural motion absent when disabled");
    }

    private static void timingsPartition() {
        SceneMeasurements m=new SceneMeasurements();
        for (int i=0;i<100;i++) {
            long wall=i>=95 ? 14_000_000L : 1_000_000L;
            check(m.add("OFF",true,false,(i+1)*10_000_000L,wall,700_000L)==null, "unexpected flush");
        }
        String line=m.add("STRONG",true,false,2_000_000_000L,1_000_000L,600_000L);
        check(line.contains("mode=OFF music=true mix=false n=100") &&
              line.contains("wall=1000/1000/14000 over11ms=5 longest=5") &&
              line.contains("gap=10000/10000/10000 over11ms=0"), "wrong frame percentiles");
        line=m.flush();
        check(line.contains("mode=STRONG") && line.contains("gap=n/a"), "cross-scene timing contamination");
        check(m.flush()==null, "duplicate segment");
        System.out.println("Lab timing partition, percentiles and consecutive overruns OK");
    }

    private void timings(boolean sunset, float intensity) {
        WaveField water=new WaveField(sunset);
        long[] nanos=new long[900];
        for (int i=0; i<1200; i++) {
            music(i,intensity,true);
            long start=System.nanoTime();
            water.step(i*.01f,motion);
            long elapsed=System.nanoTime()-start;
            if (i>=300) nanos[i-300]=elapsed;
        }
        topology(water);
        Arrays.sort(nanos);
        System.out.printf("%s strength %.2f | JVM mesh only P50/P95/P99 %.0f/%.0f/%.0f us%n",
            sunset?"Train":"Rain", intensity,nanos[450]/1000.,nanos[855]/1000.,nanos[891]/1000.);
    }

    /** Accelerated logic run, not a hardware performance or thermal test. */
    private static void stress(boolean sunset, float intensity) {
        final int frames = 20 * 60 * 90;
        final int rate = 48000;
        WaveField water=new WaveField(sunset);
        RhythmDrive drive=new RhythmDrive();
        RoomMix session=new RoomMix(rate);
        ByteBuffer input=ByteBuffer.allocateDirect(rate*4).order(ByteOrder.nativeOrder());
        ByteBuffer output=ByteBuffer.allocateDirect(534*4).order(ByteOrder.nativeOrder());
        for (int i=0;i<rate;i++) {
            double t=(i%(rate/2))/(double)rate;
            short sample=(short)(2100*Math.sin(2*Math.PI*870*t)+
                14000*Math.sin(2*Math.PI*68*t)*Math.exp(-16*t)+
                3600*Math.sin(2*Math.PI*7200*t)*Math.exp(-30*t));
            input.putShort(sample).putShort(sample);
        }
        long[] durations=new long[frames];
        int kicks=0;
        int[] vertices=water.vertices, triangles=water.triangles;
        for(int i=0;i<frames;i++) {
            int phase=i%90;
            if (phase==0) {
                input.clear();
                RoomMix.setAmbience((i/90/30)%2==0 ? RoomMix.NONE : sunset ? RoomMix.TRAIN : RoomMix.RAIN);
            }
            input.limit((phase+1)*rate/90*4);
            output.clear();
            session.process(input,output,2);
            drive.advance(1/90f,true,intensity);
            if(drive.kick) kicks++;
            long begin=System.nanoTime();
            water.step(i/90f,drive);
            durations[i]=System.nanoTime()-begin;
            if(i%900==0) topology(water);
        }
        check(input.position()==rate*4 && water.vertices==vertices && water.triangles==triangles, "storage changed");
        check(kicks==(intensity==0?0:2399), "unexpected long-run kick count " + kicks);
        Arrays.sort(durations);
        System.out.printf("%s strength %.2f | 20 simulated min at 90 updates/s, %d frames, %d kicks. " +
            "JVM mesh only P50/P95/P99 %.0f/%.0f/%.0f us%n",sunset?"Train":"Rain",intensity,
            frames,kicks,durations[frames/2]/1000.,durations[frames*95/100]/1000.,durations[frames*99/100]/1000.);
        RoomMix.setAmbience(RoomMix.NONE);
    }

    public static void main(String[] args) {
        long previous=-1;
        for (float gain : new float[]{0f,.35f,.72f,1f}) {
            long current=new RhythmSceneTest().mode(gain);
            check(current>previous, "mode intensity didn't increase");
            previous=current;
        }
        ring();
        coverage();
        reflection();
        timingsPartition();
        for(boolean sunset : new boolean[]{true,false}) {
            new RhythmSceneTest().timings(sunset,0);
            new RhythmSceneTest().timings(sunset,1);
            if (args.length==1 && "--stress".equals(args[0])) {
                stress(sunset,0);
                stress(sunset,1);
            }
        }
        System.out.println("RhythmScene OK");
    }
}
