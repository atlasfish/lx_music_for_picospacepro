package cn.toside.music.mobile.xr;

import java.util.Arrays;

/**
 * Lab-only instrumentation for the scene Update callback. Gap is the interval
 * between callbacks, wall includes upload waits, CPU is only time executing on
 * this thread. None of these is a compositor submission or a GPU timestamp.
 */
final class SceneMeasurements {
    private static final int WINDOW=900;
    private static final long BUDGET=1_000_000_000L/90;
    private final Samples gap=new Samples(), wall=new Samples(), cpu=new Samples();
    private String mode;
    private boolean music, mix;
    private long lastStart;

    private static final class Samples {
        private static final int BIN_NS=50_000;
        private final int[] counts=new int[4001];
        private int n, over, consecutive, longest;
        private long peak;
        void add(long ns) {
            if (ns<0) return;
            n++;
            peak=Math.max(peak,ns);
            counts[(int)Math.min(counts.length-1,(ns+BIN_NS-1)/BIN_NS)]++;
            if (ns>BUDGET) {
                over++;
                longest=Math.max(longest,++consecutive);
            } else consecutive=0;
        }
        long percentile(int level) {
            int rank=(n*level+99)/100;
            for (int i=0;i<counts.length-1;i++) {
                rank-=counts[i];
                if (rank<=0) return i*(BIN_NS/1000);
            }
            return peak/1000;
        }
        String finish() {
            if (n==0) return "n/a";
            String report=percentile(50)+"/"+percentile(95)+"/"+percentile(99)
                +" over11ms="+over+" longest="+longest+" maxUs="+peak/1000;
            Arrays.fill(counts,0);
            n=over=consecutive=longest=0;
            peak=0;
            return report;
        }
    }

    // No allocations between segment boundaries. Keep transitions from
    // different modes or playback states out of one another's measurements.
    String add(String level, boolean active, boolean ambient, long start, long wallNs, long cpuNs) {
        String report=null;
        if (!level.equals(mode) || music!=active || mix!=ambient) {
            report=flush();
            mode=level;
            music=active;
            mix=ambient;
        }
        if (lastStart!=0) gap.add(start-lastStart);
        lastStart=start;
        wall.add(wallNs);
        if(cpuNs>0) cpu.add(cpuNs);
        return wall.n>=WINDOW ? flush() : report;
    }

    String flush() {
        lastStart=0;
        if (wall.n==0) return null;
        return "mode="+mode+" music="+music+" mix="+mix+" n="+wall.n+" usP50/P95/P99 "
            +"gap="+gap.finish()+" wall="+wall.finish()+" cpu="+cpu.finish();
    }
}
