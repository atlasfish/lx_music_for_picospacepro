package cn.toside.music.mobile.xr;

import static java.lang.Math.*;

/** A small colony of gulls. World coordinates in metres. All birds share a
 * fixed loft topology. Only their poses and atmospheric tint change in flight. */
final class GullFlight {
    // Signed angular speed, initial azimuth, mean radius, height, span scale.
    private static final double[][] ROUTES = {
        {.192, -.18, 19, 3.05, 1}, {-.146, 1.91, 28.5, 4.4, .91}, {.218, -2.56, 10, 2, .93}
    };
    // Route, delay behind leader, lateral offset, height offset, scale.
    private static final double[][] BIRDS = {
        {0, 0, 0, 0, 1}, {0, .66, -1.7, .54, .89}, {0, 1.09, 1.4, -.23, .97},
        {1, 0, 0, 0, .98}, {1, .84, -2, .66, 1}, {1, 1.54, 1.6, -.45, .92},
        {2, 0, 0, 0, .92}, {2, 1.24, 1.53, .44, .95}
    };
    private static final int COUNT = 18 + 2*14; // body and two wings
    private static final int MIRROR_OFFSET = COUNT*BIRDS.length*4;
    private final boolean coastal;
    final int[] vertices;
    final int[] indices;

    private int vertex, index;
    private double x,y,z, fx,fy,fz, rx,ry,rz, ux,uy,uz, shimmer;
    private int back,breast,edge,tip,bill,reflection;

    GullFlight(boolean coastal) {
        this.coastal=coastal;
        int copies=coastal ? 3 : 2*BIRDS.length;
        vertices=new int[copies*COUNT*4];
        indices=new int[copies*(32+2*24)*3];
        for (int i=0; i<copies; i++) {
            int base = i*COUNT;
            loft(base,4);
            loft(base+18,3);
            loft(base+32,3);
        }
        if (index!=indices.length) throw new IllegalStateException("Gull indices");
        step(0);
        if (vertex*4!=(coastal ? vertices.length : MIRROR_OFFSET)) throw new IllegalStateException("Gull vertices");
    }

    private void tri(int a,int b,int c) {
        indices[index++]=a; indices[index++]=b; indices[index++]=c;
    }

    // Closed diamond sections along the spine or along an articulated wing.
    private void loft(int start,int rings) {
        for (int i=0; i<4; i++) {
            int a=start+1+i, b=start+1+(i+1)%4;
            tri(start,b,a);
            for (int k=1; k<rings; k++) {
                tri(a,b,a+4);
                tri(b,b+4,a+4);
                a+=4; b+=4;
            }
            tri(a,b,start+1+4*rings);
        }
    }

    private static double clamp(double x) { return min(1,max(0,x)); }
    // Linear RGB endpoints packed for the SDK's normalized byte stream.
    private static int tint(int r,int g,int b,double haze) {
        return (int)(r+(158-r)*haze) | ((int)(g+(191-g)*haze)<<8)
            | ((int)(b+(217-b)*haze)<<16) | 0xff000000;
    }

    private void point(double f,double r,double u,int color) {
        float px=(float)(x+fx*f+rx*r+ux*u);
        float py=(float)(y+fy*f+ry*r+uy*u);
        float pz=(float)(z+fz*f+rz*r+uz*u);
        int i=vertex++*4;
        vertices[i]=Float.floatToRawIntBits(px);
        vertices[i+1]=Float.floatToRawIntBits(py);
        vertices[i+2]=Float.floatToRawIntBits(pz);
        vertices[i+3]=color;
        if (!coastal) {
            int j=i+MIRROR_OFFSET;
            vertices[j]=vertices[i];
            vertices[j+1]=Float.floatToRawIntBits((float)(-2.242-py+shimmer*(1+.35*r)));
            vertices[j+2]=vertices[i+2];
            vertices[j+3]=reflection;
        }
    }

    private void body(double f,double y,double width,double thickness) {
        point(f,-width,y,back);
        point(f,0,y+thickness,edge);
        point(f,width,y,back);
        point(f,0,y-thickness,breast);
    }

    private void feathers(double r,double y,double leading,double trailing,double thickness,int color) {
        point(leading,r,y,color);
        point(.6*leading+.4*trailing,r,y+thickness,color);
        point(trailing,r,y-.011,tip);
        point(.45*leading+.55*trailing,r,y-thickness,breast);
    }

    void step(float time) {
        vertex=0;
        if (coastal) {
            for (int i=0; i<3; i++) coast(time,i);
            return;
        }
        for (int i=0; i<BIRDS.length; i++) {
            double[] bird=BIRDS[i];
            double[] path=ROUTES[(int)bird[0]];
            double t=time-bird[1], scale=path[4]*bird[4];
            double a=path[1]+t*path[0]+.09*sin(.52*t);
            double sa=sin(a), ca=cos(a), da=path[0]+.0468*cos(.52*t);
            double bend=.61*t+path[1], drift=.58*time+2.19*i;
            double radius=path[2]+bird[2]+.09*path[2]*sin(bend)+.42*sin(drift);
            double dr=.09*path[2]*.61*cos(bend)+.42*.58*cos(drift);
            double vx=dr*sa+radius*da*ca, vz=-dr*ca+radius*da*sa;
            // Climb above the caption on the forward arc. Elsewhere the
            // closer pair can dip almost to the water and skim its surface.
            double rise=clamp((ca-.22)/.62);
            double lift=rise*rise*(3-2*rise);
            double altitude=path[3]+bird[3]+.87*sin(t*.49+path[1])+.23*cos(drift);
            double high=path[2]*.282+bird[3]+.29*sin(.45*t+i);
            double vy=(1-lift)*(.87*.49*cos(t*.49+path[1])-.23*.58*sin(drift))
                +lift*.29*.45*cos(.45*t+i)-6*rise*(1-rise)*sa*da/.62*(high-altitude);
            x=radius*sa;
            z=-radius*ca;
            y=altitude+lift*(high-altitude);
            shimmer=.027*sin(5.2*time+2.3*i);

            // Roll with signed horizontal curvature. Derive the orthogonal
            // bases from the path velocity so the beak leads through turns.
            double speed=sqrt(vx*vx+vz*vz);
            double radialAcc=-.61*.61*.09*path[2]*sin(bend)-.58*.58*.42*sin(drift)-radius*da*da;
            double tangentAcc=2*dr*da-radius*.0468*.52*sin(.52*t);
            double bank=atan2(dr*tangentAcc-radius*da*radialAcc,speed*9.81);
            double haze=.36*clamp((radius-9)/24);
            back=tint(31,53,81,haze);
            edge=tint(122,153,180,haze);
            breast=tint(70,101,131,haze);
            tip=tint(10,23,47,haze);
            bill=tint(199,118,52,haze);
            reflection=tint(55,89,119,.31+haze);
            pose(time,i,scale,drift,vx,vy,vz,speed,bank);
        }
    }

    // Bank round the headland at each end of the window. Increase angular
    // speed near the ends of this elongated ellipse to avoid hovering there.
    // The outbound and returning legs pass well above the sun at x/-z=.205.
    private void coast(float time,int i) {
        double t=time-1.61*i;
        double u=.245*t-.26;
        double a=u-.17*sin(2*u), da=.245*(1-.34*cos(2*u));
        double sa=sin(a), ca=cos(a);
        double drift=.64*t+1.7*i;
        x=-2.1+17.5*sa;
        z=-24.5+3.48*ca;
        y=3.34+(i==1 ? .54 : i==2 ? -.36 : 0)+.36*sin(.49*t)+.15*cos(drift);
        double vx=17.5*ca*da, vz=-3.48*sa*da;
        double vy=.36*.49*cos(.49*t)-.15*.64*sin(drift);
        double speed=sqrt(vx*vx+vz*vz);
        double bank=atan2(-17.5*3.48*da*da*da,speed*9.81);
        // Warmer feather edges in the low sun, muted on the far leg.
        double haze=.078-.046*ca;
        back=tint(39,23,37,haze);
        edge=tint(133,78,66,haze);
        breast=tint(58,34,48,haze);
        tip=tint(21,13,26,haze);
        bill=tint(164,72,29,haze);
        pose(time,i,i==1 ? .84 : .92,drift,vx,vy,vz,speed,bank);
    }

    private void pose(float time,int i,double scale,double drift,double vx,double vy,double vz,
                      double speed,double bank) {
        double power=clamp(.65+1.56*sin(time*1.18+i*1.95)+.24*vy);
        power*=power*(3-2*power);
        double phase=time*(15.2+.33*i)+i*3.81+.37*sin(drift);
        y-=.034*power*sin(phase);
        double pitch=atan2(vy,speed)+.045;
        double cb=cos(bank), sb=sin(bank), cp=cos(pitch), sp=sin(pitch);
        double dx=vx/speed, dz=vz/speed;
        fx=scale*dx*cp; fy=scale*sp; fz=scale*dz*cp;
        rx=scale*(-dz*cb+dx*sp*sb); ry=-scale*cp*sb; rz=scale*(dx*cb+dz*sp*sb);
        ux=scale*(-dz*sb-dx*sp*cb); uy=scale*cp*cb; uz=scale*(dx*sb-dz*sp*cb);

        point(-.42,0,.021,tip);
        body(-.38,.023,.123,.009);
        body(-.17,.004,.049,.046);
        body(.038,0,.077,.086);
        body(.234,.047,.052,.059);
        point(.359,0,.031,bill);

        // The wrist trails the upper arm. The outer primaries fold back
        // on recovery and unfurl into a swept, slightly arched glide.
        double shoulder=.24+.59*power*sin(phase)+.045*sin(drift);
        double wrist=-.24+.91*power*sin(phase-.83);
        double fold=.063*power*(1+cos(phase));
        double elbowR=.35*cos(shoulder), elbowY=.35*sin(shoulder);
        double reach=.457*cos(wrist), drop=.457*sin(wrist);
        for (int side=-1; side<=1; side+=2) {
            point(0,0,0,back);
            feathers(side*.042,.012,.094,-.17,.032,back);
            feathers(side*elbowR,elbowY,.166,-.074,.026,edge);
            feathers(side*(elbowR+.62*reach),elbowY+.57*drop,.048-fold,-.113-fold,.014,back);
            point(-.173-fold,side*(elbowR+reach),elbowY+drop,tip);
        }
    }
}
