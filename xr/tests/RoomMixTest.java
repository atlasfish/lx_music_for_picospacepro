import cn.toside.xr.audio.RoomMix;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** JVM regression for the actual Media3 DSP. Tests sample alignment, not device latency. */
public class RoomMixTest {
    static void check(boolean condition, String error) {
        if (!condition) throw new AssertionError(error);
    }
    static ByteBuffer bytes(int n) { return ByteBuffer.allocate(n).order(ByteOrder.nativeOrder()); }
    static ByteBuffer tone(int count, int rate, boolean stereo) {
        ByteBuffer in = bytes(count * (stereo ? 4 : 2));
        for (int i = 0; i < count; i++) {
            short s = (short)(Math.sin(i*2*Math.PI*110/rate)*8200);
            in.putShort(s);
            if (stereo) in.putShort(s);
        }
        in.flip();
        return in;
    }
    static void run(int rate) {
        RoomMix.setDeck(0, 1, false);
        RoomMix.setAmbience(RoomMix.NONE);
        RoomMix mix = new RoomMix(rate);
        ByteBuffer src = tone(rate, rate, true);
        src.putShort(4, Short.MIN_VALUE);
        src.putShort(6, Short.MAX_VALUE);
        ByteBuffer out = bytes(rate*4);
        mix.process(src, out, 2);
        check(out.position() == rate*4 && src.position() == rate*4, "length");
        out.flip(); src.rewind();
        check(out.equals(src), "dry playback changed");
        check(RoomMix.low > 0 && RoomMix.energy > 0, "muted meter");
        double previous = 0;
        for (int sign : new int[]{-1, 1}) {
            RoomMix.setDeck(sign, 1, true);
            out.clear(); src.rewind();
            mix.process(src,out,2);
            double l = 0, r = 0;
            for (int i=rate/2; i<rate; i++) {
                double a=out.getShort(i*4), b=out.getShort(i*4+2);
                l+=a*a; r+=b*b;
            }
            double db = 10*Math.log10(r/l);
            check(sign*db > 4, "wrong ear or insufficient separation");
            if (sign>0) check(Math.abs(previous + db)<.04,"asymmetric");
            previous=db;
            System.out.printf("%d Hz azimuth %d, R/L %.2f dB%n",rate,sign,db);
        }
        RoomMix.setDeck(1,1,false);
        for (int scene : new int[]{1,2,3,1,0}) {
            RoomMix.setAmbience(scene);
            src.rewind(); out.clear();
            mix.process(src,out,2);
            long delta=0;
            for (int i=rate/2;i<rate;i++) {
                int d=out.getShort(4*i)-src.getShort(4*i);
                delta += d*d;
            }
            check(scene==0 ? delta==0 : delta>1000,"wet/dry "+scene);
            check(Math.abs(RoomMix.ambienceGain-(scene==0 ? 0 : 1))<.001,"fade");
        }
        ByteBuffer mono=tone(rate,rate,false);
        out.clear(); mix.process(mono,out,1);
        for (int i=0;i<rate;i++) check(out.getShort(i*4)==out.getShort(i*4+2),"mono");
        // The first 50 ms cannot reach full gain, and rapid switch-off must finish.
        RoomMix.setAmbience(3);
        out.clear(); mix.process(bytes(rate/20*4),out,2);
        check(RoomMix.ambienceGain > 0 && RoomMix.ambienceGain < .2,"abrupt fade");
        RoomMix.setAmbience(0);
        out.clear(); mix.process(bytes(rate*4),out,2);
        for (int i=rate/2;i<rate;i++) check(out.getInt(i*4)==0,"residual noise");
    }
    public static void main(String[] args) {
        for (int rate : new int[] {32000,44100,48000,96000}) run(rate);
        System.out.println("RoomMix OK");
    }
}
