package cn.toside.music.mobile.xr;

import java.util.Arrays;
import static java.lang.Math.*;

/** Exercise both render streams without Android or the PICO SDK. */
public final class GullFlightTest {
    private static final int STRIDE=46; // vertices per bird
    private static void check(boolean ok,String detail) {
        if (!ok) throw new AssertionError(detail);
    }
    private static float coord(int[] mesh,int vertex,int channel) {
        return Float.intBitsToFloat(mesh[4*vertex+channel]);
    }
    private static double distance(int[] mesh,int p,int[] other,int q) {
        double dx=coord(mesh,p,0)-coord(other,q,0);
        double dy=coord(mesh,p,1)-coord(other,q,1);
        double dz=coord(mesh,p,2)-coord(other,q,2);
        return sqrt(dx*dx+dy*dy+dz*dz);
    }
    private static void verify(boolean coast) {
        GullFlight flight=new GullFlight(coast);
        int[] mesh=flight.vertices, topology=flight.indices.clone(), previous=mesh.clone();
        int count=coast ? 3 : 8;
        int live=count*STRIDE;
        int hz=coast ? 20 : 30;
        check(mesh.length==live*4*(coast ? 1 : 2),"Unexpected vertex budget");
        check(topology.length==count*240*(coast ? 1 : 2),"Unexpected triangle budget");
        for (int i:topology) check(i>=0 && i<mesh.length/4,"Index out of range");
        double separation=100, minDepth=100, maxDepth=0;
        double[] narrow=new double[count], wide=new double[count];
        Arrays.fill(narrow,Double.MAX_VALUE);
        for (int frame=1; frame<=hz*120; frame++) {
            flight.step((float)frame/hz);
            check(flight.vertices==mesh,"Vertex buffer replaced");
            for (int i=0; i<live; i++) {
                double x=coord(mesh,i,0), y=coord(mesh,i,1), z=coord(mesh,i,2);
                check(abs(x)<36 && abs(z)<36 && y>0 && y<14,"Bad vertex or stream bounds");
                check(mesh[4*i+3]>>>24==255,"Non-opaque vertex");
                if (coast) {
                    minDepth=min(minDepth,-z);
                    maxDepth=max(maxDepth,-z);
                    check(abs(x+2.1)<19 && abs(y-3.34)<2.5 && z<-20 && z>-29,"Outside coastal bounds");
                    // Project every wingtip to the 33 m plane of the 78 cm solar disc.
                    double dx=x*33/-z-.205*33, dy=(y-.1)*33/-z+.1-1.03;
                    check(dx*dx+dy*dy>1.15*1.15,"Solar disc obscured");
                } else {
                    check(x==coord(mesh,live+i,0) && z==coord(mesh,live+i,2),"Detached mirror");
                    check(abs(y+coord(mesh,live+i,1)+2.242)<.04,"Reflection outside ripple range");
                    if (z<0 && abs(x)<-.4*z) check((y-.05)/-z>.17,"Caption overlap");
                }
            }
            for (int i=0; i<count; i++) {
                int base=i*STRIDE, chest=base+9;
                double motion=distance(mesh,chest,previous,chest)*hz;
                check(motion>.2 && motion<10,"Stalled or jumping flight");
                // Span measures wing articulation independently of direction and bank.
                double span=distance(mesh,base+31,mesh,base+45);
                narrow[i]=min(narrow[i],span);
                wide[i]=max(wide[i],span);
                for (int j=0; j<i; j++) separation=min(separation,distance(mesh,chest,mesh,j*STRIDE+9));
            }
            System.arraycopy(mesh,0,previous,0,mesh.length);
        }
        for (int i=0; i<count; i++) check(narrow[i]<.8*wide[i] && wide[i]>1.2,"Wing did not articulate");
        check(separation>1.4,"Flock collision");
        if (coast) check(maxDepth-minDepth>6,"No returning leg");
        check(Arrays.equals(topology,flight.indices),"Topology changed");
        System.out.println("Gulls "+(coast ? "coast" : "lake")+" bytes/update="+mesh.length*4+" min spacing="+separation);
    }
    public static void main(String[] args) {
        verify(false);
        verify(true);
    }
}
