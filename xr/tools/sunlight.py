"""Author the exposed and shaded radiance of every cabin vertex and a periodic
trackside visibility function. No runtime shadow maps or alpha-card seat lights.
Run via carriage.py in Blender; all coordinates are metres, Y up."""
from math import sin, cos, pi, floor, exp
from struct import pack
from pathlib import Path
from random import Random
from geometry import OUT, Mesh, rgb, mix

METRES=72.
STEPS=16384
LEVELS=64
SLOPE=.205
PLANE=-5.6


def clamp(x):
    return min(1.,max(0.,x))


def gate(value,start,end,feather):
    def smooth(t):
        t=clamp(t)
        return t*t*(3-2*t)
    return smooth((value-start)/feather)*smooth((end-value)/feather)


def stream(mesh,name,uv=None,texture=b''):
    lookup={}
    table=bytearray()
    guides=bytearray()
    points=bytearray()
    for i,((x,y,z),normal,c) in enumerate(zip(mesh.p,mesh.n,mesh.c)):
        wx=x+.19
        wy=y-.025
        wz=z-.88
        # Direction of the grazing light and of secondary light from the pane.
        # A tilted projection produces an oblique terminator wrapping down the
        # back and onto the horizontal part of the upholstered cushions.
        direct,sky,ambient=mesh.exposure[i]
        q=wx+SLOPE*(wz-PLANE)-wy*.15

        pane=x+SLOPE*(z+1.08)-.48*(y+.31)
        pane=(pane+1.025)%2.05-1.025
        visible=gate(pane,-.838,.838,.063)
        visible*=1-.86*gate(pane,-.387,-.338,.012)
        visible*=ambient
        night=tuple(v*t for v,t in zip(c,(.50,.57,.76)))
        if name=='seat':
            # A warm band fades into deep moss blue on the rolled edges.
            up=clamp(.7+.33*normal[1])
            window=.46*visible+.5*sky+.42*direct
            rim=gate(y,-.395,-.292,.043)
            lit=(.07+.86*window)*up
            color=[c[0]+.63*lit+.09*rim,
                   c[1]*(.98-.16*lit)+lit*.177+.042*rim,
                   c[2]*(1.01-.24*lit)+.022*rim]
            night=tuple(v*t for v,t in zip(c,(.44,.52,.63)))
        elif abs(x)>6.84:
            # The end vestibules are lit predominantly by ceiling fixtures.
            color=(c[0]+.125*ambient,c[1]+.062*ambient,c[2]+.027*ambient)
            night=rgb(c,.88)
        elif y<-.97:
            # Skylight reaches the aisle through the upper panes. Raking
            # light falls off at the raised skirting and beneath the benches.
            lit=(.18*visible+.83*sky+.37*direct)*gate(z,-1.09,1.51,.29)
            night=tuple(v*t for v,t in zip(c,(.66,.72,.82)))
            color=(c[0]+.48*lit,c[1]+.29*lit,c[2]+.115*lit)
        elif y>.82:
            color=rgb(c,1.0)
            night=rgb(c,.74)
        else:
            # Contrast changes across the metal, enamel, top rail and veneer.
            window=.28*visible+.39*sky+.57*direct
            light=(.07+.75*window)*(.77+.21*normal[1])
            edge=gate(abs(pane),.801,.949,.047)*ambient*gate(y,-.32,.61,.17)
            diffuse=.52 if name=='maple' else .36
            color=(c[0]+light*diffuse+.18*edge,
                   c[1]+light*.48*diffuse+.074*edge,
                   c[2]+light*.18*diffuse+.009*edge)
            # The black LED panel is self-lit and retains contrast under cover.
            if .541<y<.738 and -.985<z<-.883 and abs(x+.08)<.67:
                color=rgb(c)
                night=rgb(c,.91)
        def linear(value):
            byte=int(round(255*clamp(value)**2.2))
            return min(255,((byte+1)//3)*3) if byte>18 else byte
        key=tuple(map(linear,night))+tuple(map(linear,color))
        if key not in lookup:
            lookup[key]=len(lookup)
            for j in range(LEVELS):
                f=j/(LEVELS-1)
                table.extend(bytes(int(round(a+(b-a)*f)) for a,b in zip(key[:3],key[3:]))+b'\xff')
        guides.extend(pack('<II',int(round(q*STEPS/METRES))%STEPS,lookup[key]*LEVELS))
        u,v=uv[i] if uv else (0.,0.)
        points.extend(pack('<8f',x,y,z,*normal,u,1.-v))
    assert len(mesh.idx)%3==0 and max(mesh.idx)<len(mesh.p)
    data=pack('<4s4I',b'LXR1',len(mesh.p),len(mesh.idx),len(lookup),len(texture))
    data+=points+pack('<%dI'%len(mesh.idx),*mesh.idx)+guides+table+texture
    (OUT/(name+'.rail')).write_bytes(data)
    print(name,len(mesh.p),'dynamic vertices',len(mesh.idx)//3,'triangles',len(lookup),'light pairs',len(data),'bytes')


def route():
    # The same pole, tree crown and bridge positions produce both visible
    # silhouettes and the direct-light occlusion samples in the carriage.
    m=Mesh()
    rng=Random(8302)
    blockers=[]
    def cast(center,half,penumbra,opacity=1.0,z=PLANE):
        blockers.append((center+SLOPE*(z-PLANE),half,penumbra,opacity))
    def box(x,y,w,h,d,c,z=PLANE):
        m.box((x,y,z),(w,h,d),c)
    for x in [-1,23,-25]:
        cast(x,.078,.08,.88)
    leaves=Random(466)
    def twig(x,y,z,u,v,w,c):
        # Elbowed, tapered twigs reach the crown centre at full width.
        # Rotate a second face into depth to keep the lateral silhouette.
        s=1 if u>x else -1
        p=(x,y,z)
        q=(x*.48+u*.52,y*.58+v*.42-.047,z*.44+w*.56)
        t=(u,v,w)
        for a,b,ra,rb in ((p,q,.033,.023),(q,t,.023,.016)):
            for dx,dy,dz in ((1,-.69*s,0),(0,0,1)):
                def edge(pt,r):
                    return (pt[0]+dx*r,pt[1]+dy*r,pt[2]+dz*r)
                m.face([edge(a,-ra),edge(a,ra),edge(b,rb),edge(b,-rb)],c)
    def canopy(x,y,z,r,c,side):
        # Use a single welded silhouette with small groups of overlapping
        # lobes. Deep notches break the outline without detached leaf cards.
        ring=[]
        tints=[]
        phase=leaves.random()*pi*2
        n=23 if side>0 else 13
        # Vary the aspect and break the regularity of the rim.
        stretch=leaves.uniform(1.,1.30)
        uplift=leaves.uniform(-.19,.19)
        for k in range(n):
            a=(k+leaves.uniform(-.31,.31))*2*pi/n+phase
            radius=r*(.98+.083*sin(5*a+phase)+.103*cos(3*a)+leaves.uniform(-.178,.165))
            f=sin(a)
            ring.append((x+radius*stretch*cos(a),y+radius*(.807*f+uplift*cos(a)),z+leaves.uniform(-.25,.25)*r))
            tints.append(rgb(c,(1.00+.34*f+.14*max(0,cos(a)))*leaves.uniform(.88,1.15)))
        center=(x,y+.12*r,z+side*.46*r)
        for k,b in enumerate(ring):
            m.face([center,ring[k-1],b],c,[rgb(c,.95),tints[k-1],tints[k]])
    def limb(path):
        # Continuous taper through branch forks. A thin sunset edge runs up
        # the seaward side; no flat end caps at the branch tips.
        prev=None
        for x,y,z,r in path:
            strip=[(x+r*cos(a*pi/2+.5),y,z+r*sin(a*pi/2+.5)) for a in range(4)]
            if prev:
                for k,c in enumerate(('825343','49333A','342739','47303D')):
                    m.face([prev[k-1],prev[k],strip[k],strip[k-1]],c)
            prev=strip
    for x,width,top in [(-9.35,1.36,1.65),(-11.23,.83,2.09),(-14.53,1.05,1.24),
                        (10.3,1.6,1.47),(12.77,.9,2.1)]:
        root=PLANE-.48
        lean=rng.uniform(-.16,.16)
        fork=x+lean
        limb([(x,-1.973,root,.154),(x-.038,-1.09,root-.024,.099),
              (fork,-.423,root,.078),(fork+.04,.01,root+.018,.056),
              (fork+.08,top-.47,root,.019)])
        cast(fork,.079,.095,.9,root)
        # Four curved limbs, each with its own sub-crown. Vary the height
        # and depth of the two sides to avoid a row of identical silhouettes.
        for j,d in enumerate((-.78,-.28,.22,.78)):
            a=fork+d*width
            b=top-.56-abs(d)*rng.uniform(.5,1.21)
            depth=root+rng.uniform(-.23,.16)
            mid=(fork+.49*d*width,b*.32-.102+.074*sin(2*j),depth-.042,.038)
            limb([(fork,-.44+.07*j,root,.055),mid,(a,b,depth,.014)])
            for k in range(4):
                angle=k*pi*.5+j*.52
                u=a+.275*width*cos(angle)
                y=b+.318*sin(angle)+.127*rng.uniform(-1,1)
                radius=rng.uniform(.331,.504)
                z=depth+rng.uniform(-.157,.179)
                twig(*mid[:3],u,y+.12*radius,z+.46*radius,'49303B')
                if y-radius<.47 and y+radius>.05:
                    cast(u,radius*.72,.121,.61,z)
                c=rng.choice(['473444','553B49','6B4245','764945','4C3C46','3C3644'])
                canopy(u,y,z,radius,c,1)
    # Inland copses break up the roofs opposite the sea.
    for x in (-29,-17,-8,4,12,25,31):
        z=rng.uniform(6.48,7.48)
        h=rng.uniform(.34,1.17)
        box(x,-.65,.16,2.53,.16,'543C40',z)
        for j in range(8):
            a=j*2.4
            u=x+.73*cos(a)
            v=z+.63*sin(a)
            t=h+.52*sin(a*2)
            c=rng.choice(['744C49','523C44','4A4144','744849'])
            r=leaves.uniform(.57,.92)
            if j%2==0:
                m.rod((x,-.7,z),(u,t+.12*r,v-.46*r),.037,'54383E',4)
            else:
                twig(x,-.27,z,u,t+.12*r,v-.46*r,'54383E')
            canopy(u,t,v,r,c,-1)
    # The bridge is one continuous span even when observed laterally.
    for x in [-33.5,-29.95,-26.4]:
        cast(x,.244,.128)
        box(x,.12,.407,6.34,.368,'312C3F')
        for d in [-.207,.207]:
            box(x+d,.12,.061,6.36,.46,'543937')
            box(x+d+.018,.12,.016,6.36,.468,'9A6150')
        for i in range(-3,5):
            box(x,.452*i,.411,.026,.46,'623F42')
    for x in [-31.73,-28.18]:
        m.box((x,.233,PLANE-.21),(.176,5.73,.17),'52414B',(0,0,-39))
        cast(x-.10,.126,.087,.89)
    box(-29.95,1.82,7.77,.35,.58,'383040')
    box(-29.95,-.97,7.77,.36,.55,'4A343D')
    cast(-29.95,3.81,.22,.16)
    # Open coastal halt. Keep the sea visible between the columns right
    # through the two bays. Lights sit in the soffit below the front beam.
    cx,z=23.7,-6.38
    box(cx,-1.494,5.58,.884,1.194,'685257',z)
    box(cx,-1.041,5.62,.082,1.203,'AB8070',z)
    box(cx,-1.046,5.62,.033,.078,'E9B368',z+.58)
    box(cx,1.242,5.34,.096,1.35,'53434D',z)
    box(cx,1.17,5.32,.116,.114,'965849',z+.629)
    box(cx,1.21,5.34,.025,.043,'E09B6E',z+.69)
    box(cx,1.122,5.13,.131,.163,'5D4042',z+.288)
    for x in (cx-2.19,cx,cx+2.19):
        box(x,.024,.124,2.209,.149,'6A4946',z+.243)
        box(x,-.903,.194,.281,.215,'AE8272',z+.243)
        box(x,.998,.178,.179,.229,'926350',z+.243)
        box(x,.041,.018,1.738,.022,'C98A5A',z+.318)
        cast(x,.074,.09,.96,z+.243)
        for d in (-1,1):
            m.box((x+d*.213,.895,z+.251),(.053,.596,.071),'724945',(0,0,-d*46))
    for d in (-1,1):
        x=cx+d*1.096
        for dx in (-.311,.311):
            box(x+dx,.988,.036,.169,.048,'6A4A3C',z+.296)
        box(x,.914,.917,.075,.121,'795043',z+.297)
        m.box((x,.881,z+.338),(.812,.041,.089),'FFDB93',lit=False)
        # Narrow slatted windbreak at each end, with an open central vista.
        edge=cx+d*2.468
        box(edge,.008,.052,2.138,.067,'6C4B49',z+.245)
        for i in range(8):
            box(edge-d*.125,.798-i*.158,.25,.064,.059,'915E50',z+.258)
        cast(edge-d*.115,.145,.071,.43,z+.245)
    m.save('trackworks')
    profile=bytearray()
    for i in range(STEPS):
        q=i*METRES/STEPS
        light=1.
        for x,w,edge,dark in blockers:
            distance=abs(((q-x+METRES*.5)%METRES)-METRES*.5)
            f=clamp(.5+(w-distance)/(2*edge))
            light*=1-dark*f*f*(3-2*f)
        profile.append(round((LEVELS-1)*light))
    (OUT/'visibility.lut').write_bytes(profile)
