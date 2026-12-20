"""Batch the tunnel and water effects by animation group instead of per light."""
from geometry import Mesh, TAU, pi, sin, cos, mix, rgb
from math import exp
from random import Random
rng=Random(3350)
m=Mesh()
# A pair of vertices per cross-section. Reuse both edges so adjacent
# segments cannot leave hairline gaps when viewed from either end.
def ribbon(a,b,n,color,connect):
    i=len(m.p)
    m.p.extend((a,b))
    m.n.extend((n,n))
    m.c.extend((color,color))
    if connect:
        m.idx.extend((i-2,i-1,i,i,i-1,i+1))

# HyperFlight advances three contiguous 52 m sections. Integer frequencies
# close both revolutions, the radius envelope and the colour at +/-26 m.
steps=120
strands=24
for strand in range(strands):
    phase=strand*TAU/strands
    radius=2.36+.24*sin(phase*7)
    base=['8A89FF','6056C1','3DCFF0','FF929E','787DE0','3873DC'][strand%6]
    # At 5 m a 4 mm strand covers less than half a pixel in a 1080-wide
    # 90-degree view. Spread its light over a wider, dimmer strip.
    width=.016 if strand%3 else .022
    def edge(i):
        t=TAU*(i%steps)/steps
        a=phase+2*t+.12*sin(3*t)+.054*sin(5*t+.6)
        r=radius+.075*sin(3*a+5*t)
        x,y=cos(a),sin(a)
        return t,x,y,(r*x,r*y,26-52*i/steps)
    for i in range(steps+1):
        t,x,y,p=edge(i)
        c=rgb(base,.41+.13*cos(5*t+phase)+.065*sin(3*t-phase))
        ribbon(p,(p[0]-width*y,p[1]+width*x,p[2]),(-x,-y,0),c,i>0)
    # Radial highlights with staggered lengths, not a train of identical stripes.
    i=rng.randrange(1,5)
    while i<steps-2:
        length=rng.choice((1,1,2))
        for k in range(length+1):
            t,x,y,p=edge(i+k)
            ribbon(p,(p[0]-.03*x,p[1]-.03*y,p[2]),(-y,x,0),rgb(base,.94),k>0)
        i+=length+rng.randrange(4,9)
for i in range(680):
    a=rng.uniform(0,TAU)
    r=rng.uniform(1.7,6.4)
    z=rng.uniform(-26,26)
    x,y=r*cos(a),r*sin(a)
    size=rng.uniform(.008,.017)
    m.face([(x,y+size,z),(x+size,y-size,z),(x-size,y-size,z)],rng.choice(['99C8EB','626DCF','BE78EB']))
m.save('lanes')
m=Mesh()
for j in range(2):
    for i in range(217):
        theta=TAU*(i%216)/216
        r=1.67+.095*sin(theta*12)+.036*cos(theta*35)+.057*j
        z=.07*sin(theta*7)+j*.013
        x,y=cos(theta),sin(theta)
        # Keep the double contour but reserve the bright colour for its core.
        outer=r+(.015 if j else .023)
        tint=mix('FFAAAC','45EEF4',.45+.4*cos(3*theta+j))
        ribbon((x*r,y*r,z),(x*outer,y*outer,z),(0,0,1),rgb(tint,.50 if j else .92),i>0)
m.save('wave')
m=Mesh()
rng=Random(207)
for i in range(680):
    a=rng.uniform(0,TAU)
    d=rng.uniform(-1,1)
    h=(1-d*d)**.5
    x,y,z=22*h*cos(a),22*d,22*h*sin(a)
    r=rng.uniform(.006,.038)
    # Local east and north on the sphere keep side stars from turning edge-on.
    def star(u,v):
        return (x-r*(u*sin(a)+v*d*cos(a)),y+r*v*h,z+r*(u*cos(a)-v*d*sin(a)))
    m.face([star(-1,-1),star(1,0),star(0,1)],rng.choice(['EEBDCC','91CCF1','BCC8EF']))
m.save('stars')
m=Mesh()
# After the rain. Closed contours in azimuth, with the valley straight
# ahead kept open for the lyric ribbon. LakeFlock supplies the moving birds.
water=-1.121
rng=Random(847)
def sat(x):return max(0.,min(1.,x))

def ridge_height(t,band):
    # The lobes are individual headlands, not a repeated sinusoidal skyline.
    # Use a periodic distance so the rear seam also crosses continuous land.
    ranges=[
        [(-49,21,3.64),(-89,16,4.35),(-143,19,3.83),(169,14,4.13),
         (118,20,3.23),(84,9,3.91),(47,17,2.85),(21,12,.94)],
        [(-36,13,1.64),(-72,19,2.39),(-131,16,2.52),(144,20,2.91),
         (97,12,2.02),(61,12,2.44),(34,14,1.02)],
        [(-57,19,1.27),(-105,12,.62),(-161,17,1.46),
         (132,11,1.66),(72,22,1.15),(34,9,.52)]]
    a=t*180/pi
    h=sum(peak*exp(-.69*(((a-center+180)%360-180)/width)**2)
          for center,width,peak in ranges[band])
    noise=sum(sin(t*freq+phase+2.3*band)*weight for freq,phase,weight in
              [(15,.7,.14),(26,2,.092),(48,3,.053),(95,0,.031),(184,4,.017),(291,2,.011)])
    return max(0.,h*(1+noise*1.35)+(.5 if not band else -.29)+.12*sin(t*7+band))

def point(t,r,y):
    return (r*sin(t),water+y,-r*cos(t))

def vertex(p,color):
    m.p.append(p)
    m.c.append(color)
    m.n.append((0,1,0))
    return len(m.p)-1

# Each meridian shares its vertices with both neighbours. Soft pools of
# fog sit in the valleys. Windward slopes catch a trace of warm sky.
for band,steps,distance,base,shadow,light in [
    (0,720,44,'D5E1E6','97B2C6','BDCFD9'),
    (1,576,39,'C6DCE2','7195AD','ABC6CE'),
    (2,480,33,'94B9C4','527D90','86A6AB')]:
    contours=[]
    for i in range(steps):
        t=TAU*i/steps
        h=ridge_height(t,band)
        r=distance+.64*sin(t*7+band)+.48*sin(t*11)
        if not h:
            # At an inlet tip all strips must terminate at the same vertex.
            contours.append(([vertex(point(t,r-.86,0),rgb(base))]*(3 if band==2 else 4),h,r))
            continue
        slope=(ridge_height(t+.018,band)-ridge_height(t-.018,band))
        glow=sat(.38+.25*sin(t*5)+.14*sin(t*19)+.45*slope)
        peak=mix(shadow,light,glow)
        mist=sat(.38+.29*cos(t*9+band)+.17*sin(t*16)+.14*sin(t*55))
        shore=mix(base,'E3EDF0',.12+.27*mist)
        fold=mix(peak,base,.03+.74*mist)
        row=[vertex(point(t,r,-h),mix(peak,'ADCCDC',.43)),
             vertex(point(t,r-.86,0),shore)]
        if band!=2:
            row.append(vertex(point(t,r-.44,h*(.44+.22*sin(t*13+band)+.14*sin(t*24))),fold))
        row.append(vertex(point(t,r,h),peak))
        contours.append((row,h,r))
    for i,(row,h,r) in enumerate(contours):
        prev,ph,_=contours[i-1]
        if not h and not ph:continue
        for j in range(len(row)-1):
            if ph:m.idx.extend([prev[j],prev[j+1],row[j]])
            if h:m.idx.extend([row[j],prev[j+1],row[j+1]])
    if band!=2:continue
    # Groups of narrow cedars at different elevations, broken at inlet mouths.
    # Exaggerate the crown width a little to hold up at headset resolution.
    for i,(row,h,r) in enumerate(contours):
        t=TAU*i/steps
        grove=sin(19*t)+.7*cos(37*t)+.5*sin(11*t)
        if h<.12 or grove<.26:continue
        for j in range(1+int(grove*1.8)):
            a=t+rng.uniform(-.006,.006)
            y=min(h,ridge_height(a,band))*rng.uniform(.48,.84)
            radius=r-.86*(1-y/h)-.32
            ht=rng.uniform(.16,.48)
            width=ht*rng.uniform(.18,.29)/radius
            lean=rng.uniform(-.19,.19)*width
            col=mix('52768B','87ABB4',rng.random()*.85)
            for sign in (1,-1):
                tint=col if sign>0 else mix(col,'ADCCDC',.52)
                # Overlapping tiers break up the crown in silhouette. Give
                # the upper tier depth separation even at oblique angles.
                for k in range(2):
                    rad=radius-.034*k
                    w=width*(1-.36*k)
                    foot=sign*(y+ht*(.39*k-.16))
                    apex=sign*(y+ht*(.72+.28*k))
                    m.face([point(a-w,rad,foot),point(a+lean,rad,apex),point(a+w,rad,foot)],
                           tint,[mix(tint,base,.63-.54*k),tint,mix(tint,base,.35-.3*k)])
m.save('ridge')
