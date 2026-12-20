package cn.toside.music.mobile.xr;

import java.util.Random;

/** One stereo water mesh. The small facets under the sun sample the very same
 * crossing waves as the surface, including the local inclination. Coordinates
 * are in metres. All working arrays are allocated once at scene preparation. */
public final class WaveField {
    private static final int MASK = 4095;
    private static final float PERIOD = (MASK+1)/(float)(2*Math.PI);
    private static final float[] SIN = new float[MASK+1];
    private static final int[] LINEAR = new int[256];
    static {
        for (int i=0; i<=MASK; i++) SIN[i]=(float)Math.sin(i/PERIOD);
        for (int i=0; i<256; i++) LINEAR[i]=(int)Math.round(Math.pow(i/255.,2.2)*255);
    }
    private final boolean coast;
    private final int nx, ny, facets, grid;
    private final float[] x, y, z, foreground, taper, solar, haze, lateral, span, phase;
    private final int[] a,b,c, drift;
    public final int[] vertices;
    public final int[] triangles;
    private final Impacts impacts;
    private final RainRings drops;
    private final float[] radialX, radialZ;
    static final float WATER_LEVEL=-1.121f;

    public WaveField(boolean sunset) {
        coast=sunset;
        nx=coast?112:88;
        ny=coast?62:40;
        facets=coast?1344:276;
        grid=coast ? (nx+1)*(ny+1) : 1+nx*ny;
        final int n=grid+facets;
        x=new float[n]; y=new float[n]; z=new float[n];
        foreground=new float[n]; taper=new float[n]; solar=new float[n];
        haze=new float[n]; lateral=new float[n];
        a=new int[n]; b=new int[n]; c=new int[n]; drift=new int[n];
        span=new float[facets]; phase=new float[facets];
        radialX=new float[facets]; radialZ=new float[facets];
        impacts=coast ? null : new Impacts();
        drops=coast ? null : new RainRings();
        vertices=new int[(grid+facets*5+(coast?0:Impacts.VERTICES+RainRings.VERTICES))*4];
        int surface=coast ? nx*ny*6 : nx*(ny*6-3);
        triangles=new int[surface+facets*12+(coast?0:Impacts.INDICES+RainRings.INDICES)];
        Random rng=new Random(127026);
        int k=coast ? 0 : disc(rng);
        if (coast)
        for (int j=0; j<=ny; j++) {
            for (int i=0; i<=nx; i++) {
                int v=j*(nx+1)+i;
                float t=j/(float)ny;
                if(j!=0 && j!=ny) t+=(rng.nextFloat()-.5f)*.49f/ny;
                float u=2*i/(float)nx-1;
                // Equal angular spacing in the foreground. Allocate the densest
                // part of the mesh to the path of the setting sun.
                u=.205f+u*(.50f+1.04f*u*u);
                bind(v,u,t);
                if(i==nx || j==ny) continue;
                int other=v+nx+1;
                triangles[k++]=v; triangles[k++]=other; triangles[k++]=v+1;
                triangles[k++]=v+1; triangles[k++]=other; triangles[k++]=other+1;
            }
        }
        for (int i=0; i<facets; i++) {
            float t=rng.nextFloat();
            float u;
            if(coast && i%5!=0) {
                float spread=.074f+.185f*t;
                u=.205f+spread*(rng.nextFloat()+rng.nextFloat()+rng.nextFloat()-1.5f);
            } else u=(rng.nextFloat()-.5f)*2.12f;
            if(coast) bind(grid+i,u,t);
            else {
                int angle=rng.nextInt(MASK+1);
                float r=.52f+23f*t*t;
                radialX[i]=SIN[angle];
                radialZ[i]=SIN[(angle+1024)&MASK];
                bindLake(grid+i,r*radialX[i],r*radialZ[i],r);
            }
            span[i]=.0019f+.0108f*rng.nextFloat()*(.52f+t*.71f);
            phase[i]=rng.nextFloat()*4096;
            int start=grid+5*i;
            for(int h=0;h<4;h++){
                triangles[k++]=start;
                triangles[k++]=start+1+h;
                triangles[k++]=start+1+(h+1)%4;
            }
        }
        if (impacts!=null) k=impacts.bind(k);
        if (drops!=null) k=drops.bind(k);
        if (k!=triangles.length) throw new IllegalStateException("Water topology");
        step(0,new RhythmDrive());
    }

    // A single centre vertex and closed strips. There is no duplicated
    // meridian, no uncovered patch underfoot and no seam when looking back.
    private int disc(Random rng) {
        int k=0;
        bindLake(0,0,0,0);
        for(int j=0;j<ny;j++) {
            int start=1+j*nx;
            for(int i=0;i<nx;i++) {
                int here=start+i, next=start+(i+1)%nx;
                float q=(j+1+(j==ny-1?0:(rng.nextFloat()-.5f)*.32f))/ny;
                float r=q*(3.7f+32.3f*q*q);
                double a=(i+.09*Math.sin(1.7*j)+.07*(rng.nextFloat()-.5))*Math.PI*2/nx;
                bindLake(here,r*(float)Math.sin(a),-r*(float)Math.cos(a),r);
                if(j==0) triangles[k++]=0;
                else {
                    triangles[k++]=here-nx; triangles[k++]=here; triangles[k++]=next-nx;
                    triangles[k++]=next-nx;
                }
                triangles[k++]=here; triangles[k++]=next;
            }
        }
        return k;
    }

    private void bindLake(int i,float xx,float zz,float distance) {
        x[i]=xx;
        z[i]=zz;
        y[i]=WATER_LEVEL;
        // Attenuate short wind ripples before the projected mesh becomes
        // too coarse to resolve them. The outer lake blends into the sky.
        foreground[i]=1f/(1+.077f*distance*distance);
        taper[i]=sat((34-distance)*.084f);
        lateral[i]=distance;
        a[i]=(int)((xx*.96f-zz*2.22f)*PERIOD);
        b[i]=(int)((-xx*2.51f-zz*5.62f)*PERIOD);
        c[i]=(int)((xx*5.79f-zz*10.41f)*PERIOD);
        drift[i]=(int)((xx*.52f+zz*.78f)*PERIOD);
    }

    private void bind(int i,float u,float t) {
        // The far shoreline is represented at compact scenic depth, while
        // the open shallows are a horizontal plane with true near parallax.
        float depth=33.65f-20.7f*t;
        float xx=depth*u;
        x[i]=xx;
        z[i]=-depth;
        y[i]=-1.105f-2.22f*t;
        foreground[i]=t;
        taper[i]=sat(t*18f)*sat((1f-t)*9f)*sat((1.53f-Math.abs(u-.205f))*4.5f);
        float dist=(u-.205f)/(.073f+.145f*t);
        solar[i]=(float)Math.exp(-dist*dist);
        haze[i]=(float)Math.exp(-dist*dist*.33f)-solar[i];
        lateral[i]=Math.abs(dist);
        a[i]=(int)((xx*.66f+depth*4.10f)*PERIOD);
        b[i]=(int)((-xx*1.38f+depth*8.78f)*PERIOD);
        c[i]=(int)((xx*3.81f+depth*14.4f)*PERIOD);
        drift[i]=(int)((xx*2.57f-depth*5.9f)*PERIOD);
    }

    private static float sat(float f) { return Math.min(1,Math.max(0,f)); }
    private static int channel(float f) { return LINEAR[Math.max(0,Math.min(255,(int)f))]; }
    private static int rgba(float r,float g,float b,float a) {
        return channel(r)|(channel(g)<<8)|(channel(b)<<16)|((int)(255*sat(a))<<24);
    }
    private void point(int i,float px,float py,float pz,int color) {
        int j=i<<2;
        vertices[j]=Float.floatToRawIntBits(px);
        vertices[j+1]=Float.floatToRawIntBits(py);
        vertices[j+2]=Float.floatToRawIntBits(pz);
        vertices[j+3]=color;
    }

    public void step(float time,RhythmDrive rhythm) {
        float seconds=time*(coast?1f:.54f);
        int ta=(int)(seconds*PERIOD*1.41f),tb=(int)(seconds*PERIOD*2.16f);
        int tc=(int)(seconds*PERIOD*3.46f),td=(int)(seconds*PERIOD*.86f);
        float bloom=.83f*rhythm.swell+.17f*rhythm.low;
        float reflected=11f*rhythm.swell+34f*rhythm.hit;
        float fine=rhythm.high;
        float front=rhythm.front*2.18f;
        float crest=rhythm.crest;
        boolean sweeping=coast && front<3.8f && crest>.01f;
        float distortion=coast?1f:1f+.81f*rhythm.mid;
        float sparkle=.92f+.38f*fine+.41f*rhythm.hit;
        for (int i=0;i<x.length;i++) {
            int sa=a[i]+ta,sb=b[i]-tb,sc=c[i]+tc;
            float wa=SIN[sa&MASK],wb=SIN[sb&MASK],wc=SIN[sc&MASK];
            float flow=SIN[(drift[i]-td)&MASK];
            float t=foreground[i];
            float h=wa*.56f+wb*.28f+wc*.16f;
            float inclination=.51f*SIN[(sa+1024)&MASK]+.34f*SIN[(sb+1024)&MASK]+.15f*SIN[(sc+1024)&MASK];
            float edge=taper[i];
            if (!coast) {
                float detail=foreground[i];
                h=wa*.53f+flow*.26f+(.14f*wb+.07f*wc)*detail;
                inclination=inclination*(.41f+.59f*detail);
            }
            float py=y[i]+h*(coast?.034f+.04f*t:.018f*distortion)*edge;
            // Sunlight spreads along both sides of the reflection, following
            // the actual wave normals. It never pans the train or the horizon.
            float sun=solar[i]+haze[i]*bloom;
            float pulse=0;
            if (sweeping) {
                float d=Math.max(0,1-Math.abs(lateral[i]-front)*1.85f);
                pulse=crest*d*d*edge;
            }
            if(i<grid) {
                float tone=inclination*23f+h*11f+flow*6;
                int color;
                if(coast) {
                    float lit=sun*(32+46*sat(inclination+.16f)+reflected)
                        +pulse*(23+36*sat(inclination+.27f));
                    color=rgba(227-125*t+tone+lit,135-69*t+tone*.69f+lit*.89f,
                        123-27*t+tone*.63f+lit*.39f-.11f*reflected*sun,.87f*edge);
                } else {
                    float shimmer=sat(.41f+inclination+.23f*flow);
                    color=rgba(118+tone*2.34f+20*shimmer,181+tone*1.36f+13*shimmer,210+tone*.83f,
                        edge*(.084f+.112f*t+.085f*shimmer)*distortion);
                }
                point(i,x[i],py,z[i],color);
                continue;
            }
            int j=i-grid;
            // Sun glitter appears only when the moving facet faces the light.
            float cap=inclination+.22f*SIN[((int)phase[j]+tc)&MASK]+.08f*flow;
            float width=(coast?.36f:.30f)+.11f*fine+.19f*pulse;
            float aim=sat(1-Math.abs(cap-.09f)/width);
            aim=aim*aim*(3-2*aim);
            float hot=aim*(coast?.24f+.76f*sun+.46f*pulse:.61f)*edge;
            float strength=hot*(sparkle+.81f*pulse);
            float depth=coast ? -z[i] : Math.max(1.4f,lateral[i]);
            float w=depth*span[j]*(.31f+.86f*aim)*(1+.55f*pulse+.24f*fine);
            float rise=depth*(.00042f+.00135f*hot)*(1+.31f*fine);
            float mid=x[i]+depth*(.0053f*flow+.0026f*wa);
            float yy=py+depth*.00063f;
            int core=coast?rgba(255,183+72*hot,83+145*hot,strength):rgba(227,252,255,strength);
            int tip=coast?rgba(255,161,85,strength*.045f):rgba(205,240,255,0);
            int s=grid+j*5;
            if(!coast) {
                // Lie on the lake tangent. A side or rear glance must never
                // reveal a vertical light card or a negative glitter width.
                float rx=radialX[j],rz=radialZ[j];
                float cx=x[i]+rz*(mid-x[i]),cz=z[i]-rx*(mid-x[i]);
                float half=depth*.0031f*(.5f+hot);
                point(s,cx,yy,cz,core);
                point(s+1,cx-rz*w,yy,cz+rx*w,tip);
                point(s+2,cx+rx*half,yy+rise*.34f,cz+rz*half,tip);
                point(s+3,cx+rz*w,yy,cz-rx*w,tip);
                point(s+4,cx-rx*half,yy-rise*.34f,cz-rz*half,tip);
                continue;
            }
            point(s,mid,yy,z[i],core);
            point(s+1,mid-w,yy+.17f*rise*h,z[i],tip);
            point(s+2,mid-.19f*w,yy+rise,z[i]-.012f,core);
            point(s+3,mid+w,yy-.27f*rise*h,z[i],tip);
            point(s+4,mid+.21f*w,yy-rise,z[i]+.012f,core);
        }
        if (impacts!=null) impacts.render(time,rhythm);
        if (drops!=null) drops.render(time);
    }

    // Soft ambient rainlets share the water draw call. On each cycle they
    // emerge at a new location, expand, and dissolve before moving again.
    // The clock is absolute, so a skipped update cannot leave a stale ring.
    private final class RainRings {
        private static final int COUNT=9, STEPS=36, LANES=4;
        private static final int VERTICES=COUNT*STEPS*LANES;
        private static final int INDICES=COUNT*STEPS*(LANES-1)*6;
        private final int first=grid+facets*5+Impacts.VERTICES;

        int bind(int k) {
            for(int n=0;n<COUNT;n++) {
                int start=first+n*STEPS*LANES;
                for(int j=0;j<STEPS;j++) {
                    int p=start+j*LANES,q=start+((j+1)%STEPS)*LANES;
                    for(int c=0;c<LANES-1;c++) {
                        triangles[k++]=p+c; triangles[k++]=q+c; triangles[k++]=p+c+1;
                        triangles[k++]=p+c+1; triangles[k++]=q+c; triangles[k++]=q+c+1;
                    }
                }
            }
            return k;
        }

        void render(float time) {
            for(int n=0;n<COUNT;n++) {
                float cycle=time/(3.21f+.18f*((n*7)%11))+.381966f*n+.14f;
                int epoch=(int)cycle, seed=epoch*1879+n*307;
                float t=cycle-epoch;
                int bearing=(n*455+epoch*1363+(int)(158*SIN[(seed+204)&MASK]))&MASK;
                float distance=5.45f+3.29f*SIN[(seed*3+1469)&MASK];
                float cx=distance*SIN[bearing]+.104f*t;
                float cz=-distance*SIN[(bearing+1024)&MASK];
                float base=.017f+(.85f+.43f*SIN[(seed*5+279)&MASK])*t*(1.61f-.61f*t);
                float width=Math.min(base*.45f,.018f+.0016f*distance+.018f*(1-t));
                float amplitude=sat(t*11f)*sat((.93f-t)*2.1f)*(1-.49f*t);
                int vertex=first+n*STEPS*LANES;
                for(int j=0;j<STEPS;j++) {
                    int a=j*4096/STEPS;
                    float dx=SIN[a],dz=SIN[(a+1024)&MASK];
                    float chop=SIN[(a*4+seed+(int)(t*1700))&MASK];
                    float r=base*(1+.011f*chop+.015f*dx);
                    float h=WATER_LEVEL+.004f+.005f*chop;
                    float light=amplitude*(.73f+.27f*SIN[(a*3+seed)&MASK]);
                    int glint=rgba(225,249,255,.73f*light);
                    int trough=rgba(57,129,168,.42f*light);
                    point(vertex++,cx+dx*(r-width),h,cz+dz*(r-width),trough&0xffffff);
                    point(vertex++,cx+dx*(r-.32f*width),h,cz+dz*(r-.32f*width),trough);
                    point(vertex++,cx+dx*r,h+.009f*amplitude,cz+dz*r,glint);
                    point(vertex++,cx+dx*(r+width),h,cz+dz*(r+width),glint&0xffffff);
                }
            }
        }
    }

    /** Three broad ripples for kicks, three small ones for treble droplets.
     * Same stream and draw call as the lake. The inactive slots are degenerate. */
    private final class Impacts {
        private static final int COUNT=6, STEPS=48, SIZE=3*STEPS+4;
        static final int VERTICES=COUNT*SIZE, INDICES=COUNT*(STEPS*12+6);
        private final float[] times=new float[COUNT], force=new float[COUNT];
        private final float[] cx=new float[COUNT], cz=new float[COUNT];
        private final int first=grid+facets*5;
        private int slow, fast, revision;
        private float nextDrop, previous;

        int bind(int k) {
            for (int i=0; i<COUNT; i++) {
                int r=first+i*SIZE;
                clearSlot(i);
                for (int j=0;j<STEPS;j++) {
                    int p=r+3*j,q=r+3*((j+1)%STEPS);
                    for (int t=0;t<2;t++) {
                        triangles[k++]=p+t; triangles[k++]=p+t+1; triangles[k++]=q+t;
                        triangles[k++]=q+t; triangles[k++]=p+t+1; triangles[k++]=q+t+1;
                    }
                }
                int v=r+SIZE-4;
                triangles[k++]=v; triangles[k++]=v+1; triangles[k++]=v+2;
                triangles[k++]=v; triangles[k++]=v+2; triangles[k++]=v+3;
            }
            return k;
        }

        private void clearSlot(int i) {
            int start=first+i*SIZE;
            for(int k=0;k<SIZE;k++) point(start+k,0,-1,-6,0);
            force[i]=0;
        }

        private void start(int i, int id, float t, float power) {
            float depth=4.5f+1.5f*(1+SIN[(1879*id)&MASK]);
            cx[i]=depth*.53f*SIN[(id*1527+340)&MASK];
            cz[i]=-depth;
            times[i]=t;
            force[i]=power;
        }

        void render(float time,RhythmDrive rhythm) {
            if (revision!=rhythm.revision) {
                revision=rhythm.revision;
                for(int i=0;i<COUNT;i++) if(force[i]>0) clearSlot(i);
            }
            if (rhythm.kick) {
                slow=(slow+1)&65535;
                start(slow%3, slow, time, rhythm.crest);
            }
            if (time>nextDrop && rhythm.high>.14f && rhythm.high>previous+.007f) {
                nextDrop=time+.28f;
                fast=(fast+1)&65535;
                start(3+fast%3, fast+13, time, Math.min(1,1.55f*rhythm.high));
            }
            previous=rhythm.high;
            for (int i=0;i<COUNT;i++) {
                float f=force[i];
                if (f==0) continue;
                boolean drop=i>=3;
                float t=(time-times[i])/(drop?.76f:1.17f);
                if (t>=1) { clearSlot(i); continue; }
                float alpha=f*(1-t*t);
                float base=.016f+(drop?.36f:1.21f)*t*(1.65f-.65f*t);
                float width=Math.min(.95f*base,(drop?.017f:.029f)*(1-.48f*t));
                float y=WATER_LEVEL+.009f+i*.0007f;
                int color=rgba(217,248,255,alpha);
                int edge=color&0x00ffffff;
                int r=first+i*SIZE;
                for (int j=0;j<STEPS;j++) {
                    int p=j*(MASK+1)/STEPS;
                    float x=SIN[p],z=SIN[(p+1024)&MASK];
                    for(int k=0;k<3;k++) {
                        float radius=base+(k-1)*width;
                        point(r+3*j+k,cx[i]+x*radius,y,cz[i]+z*radius,k==1?color:edge);
                    }
                }
                // A fine spray catches the light briefly after impact.
                int v=r+SIZE-4;
                float arc=sat(t*(drop?3.6f:5.1f));
                float height=.115f*4*arc*(1-arc);
                float size=.014f*(1-arc);
                point(v,cx[i]-size,y+height,cz[i],edge);
                point(v+1,cx[i],y+height+size*2,cz[i],color);
                point(v+2,cx[i]+size,y+height,cz[i],edge);
                point(v+3,cx[i],y+height-size,cz[i],color);
            }
        }
    }
}
