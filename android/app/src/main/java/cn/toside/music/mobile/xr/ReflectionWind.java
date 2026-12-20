package cn.toside.music.mobile.xr;

/** Animate the reflected cloud coordinates on the existing sky mesh. The
 * horizon, nadir, longitude seam and all above-water samples stay anchored. */
final class ReflectionWind {
    private final float[] rest, sinA, cosA, sinB, cosB;
    private final int count;
    final float[] uv;

    ReflectionWind(float[] source,int reflectedVertices) {
        uv=source;
        count=reflectedVertices;
        rest=new float[count];
        sinA=new float[count]; cosA=new float[count];
        sinB=new float[count]; cosB=new float[count];
        for(int i=0;i<count;i++) {
            double u=source[2*i], v=source[2*i+1];
            double down=(v-.5)*Math.PI;
            double angle=((u==1?0:u)-.682)*2*Math.PI;
            double radius=Math.min(31,1.17/Math.max(.025,Math.tan(down)));
            double x=radius*Math.sin(angle), z=-radius*Math.cos(angle);
            // Use the dominant lake directions. Fade where the angular
            // samples can no longer resolve the shortest surface waves.
            double a=.96*x-2.22*z, b=-2.51*x-5.62*z;
            double weight=Math.min(1,Math.min((v-.5)*19,(1-v)*7));
            if(v>.999 || v<=.5) weight=0;
            double wa=.0037*weight, wb=.0022*weight/(1+.019*radius*radius);
            rest[i]=(float)v;
            sinA[i]=(float)(wa*Math.sin(a)); cosA[i]=(float)(wa*Math.cos(a));
            sinB[i]=(float)(wb*Math.sin(b)); cosB[i]=(float)(wb*Math.cos(b));
        }
    }

    void step(float time,float mid) {
        double a=time*.54*1.41, b=-time*.54*2.16;
        float sa=(float)Math.sin(a), ca=(float)Math.cos(a);
        float sb=(float)Math.sin(b), cb=(float)Math.cos(b);
        float intensity=1+.37f*mid;
        for(int i=0;i<count;i++) {
            float slope=cosA[i]*ca-sinA[i]*sa+cosB[i]*cb-sinB[i]*sb;
            uv[2*i+1]=rest[i]+slope*intensity;
        }
    }
}
