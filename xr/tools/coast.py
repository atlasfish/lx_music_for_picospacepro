"""Seaside railway. Run with ordinary Python to regenerate just the exterior.
All moving scenery shares one 72 m tile with sunlight.route()."""
from math import cos, sin, exp, tau
from random import Random
from geometry import Mesh, rgb, mix
from sunlight import route


def strip(m, a, b, ca, cb, left=-36, right=36):
    """Uncapped extrusion, so consecutive tiles meet without internal end faces."""
    m.face([(left,*a),(right,*a),(right,*b),(left,*b)],ca,
           [rgb(ca),rgb(ca),rgb(cb),rgb(cb)])


def horizon():
    m=Mesh()
    # Three closed silhouettes fit inside the sky mesh. Reserve a low channel
    # beneath the solar disc and raise the wooded ridge inland. Match the seam
    # exactly before rounding to float, including the vertex colour.
    for layer,r in enumerate((44,39,34.6)):
        n=544-64*layer
        points=[]
        for j in range(n):
            a=tau*j/n
            inland=.5-.5*cos(a)
            h=(2.52+.98*cos(11*a+.73*layer)+.43*sin(24*a-layer)
               +.155*sin(53*a+layer)+.114*cos(105*a)+.059*sin(209*a))
            h=(h-.61*layer)*(1+.86*inland)
            h=max(.014,h)*(1-.974*exp(-54*(1-cos(a-.202))))
            x,z=r*sin(a),-r*cos(a)
            base=-1.39-1.95*inland
            low=mix(('E9A28F','CC8586','AE717A')[layer],('AC7B87','94677C','655367')[layer],inland)
            high=mix(('D28987','B67481','905D74')[layer],('966684','755578','453F57')[layer],inland)
            points.append(((x,-4.4,z),(x,base+h,z),low,high))
        for j,(bot,top,c,d) in enumerate(points):
            a,b,u,v=points[j-1]
            m.face([a,b,top,bot],c,[u,v,d,c])
    # Underlay the transparent wave mesh, continuing beyond both sides of
    # the animated area. Stay below its lowest trough across the whole span.
    sections=[(-4.12,-6.,'4C374B'),(-3.59,-12.95,'61425B'),
              (-2.53,-23.,'AC6371'),(-1.29,-33.65,'E3877B'),(-1.32,-46.,'D08380')]
    for a,b in zip(sections,sections[1:]):
        strip(m,a[:2],b[:2],a[2],b[2],-50,50)
    # Retain the original physical disc and halo alignment.
    for i in range(72):
        def sun(k):
            return (.205*33+.78*cos(tau*k/72),1.03+.78*sin(tau*k/72),-33)
        m.face([(.205*33,1.03,-33),sun(i),sun(i+1)],'FFF4BB')
    m.save('cape')


def village():
    m=Mesh()
    rng=Random(919)
    # Terraced foundations inland. Two uneven rows separated by a small road.
    rows=[(-1.84,4.,'473848'),(-1.68,7.,'704B50'),(-1.68,8.,'92655C'),
          (-1.81,8.2,'59434D'),(-1.81,11.,'6F4E55'),(-1.52,11.2,'D69574'),
          (-1.52,16.,'774D54'),(-1.02,18.,'59404F'),(-1.02,24.,'825365'),
          (-1.44,31.,'A16875'),(-2.07,43.,'CD8581')]
    for a,b in zip(rows,rows[1:]):
        strip(m,a[:2],b[:2],a[2],b[2])
    for row,(count,z0,base) in enumerate(((17,13.52,-1.52),(21,20.82,-1.02))):
        step=72/count
        for j in range(count):
            if (j+row*2)%6==2: continue
            x=(j+.5)*step-36
            z=z0+rng.uniform(-.45,.45)
            h=rng.uniform(1.53,2.78)+.59*row
            w=step-rng.uniform(.53,1.47)
            y=base+h
            c=rng.choice(['AD7765','815957','A96755','705058','CC8C6F','82595C'])
            front=z-1.35
            m.box((x,base+h*.5-.06,z),(w,h+.12,2.7),c)
            # Eaves, roof slope and lit ridge. Overhang stays within each lot.
            for s in (-1,1):
                m.box((x,y+.187,z+s*.75),(w+.32,.109,1.59),'4B3B4B',(s*17,0,0))
                p=x+s*w*.5
                m.face([(p,y,z-1.35),(p,y,z+1.35),(p,y+.404,z)],rgb(c,.75))
            m.box((x,y+.439,z),(w+.39,.085,.149),'77535A')
            if row:
                f=front-.035
                m.face([(x-w*.5,y-.14,f),(x+w*.5,y-.14,f),
                        (x+w*.5,y-.042,f),(x-w*.5,y-.042,f)],'543C48')
            else:
                m.box((x,y-.091,front),(w,.098,.084),'543C48')
            for sign in (-1,1):
                u=x+sign*.238*w
                color=rng.choice(['FFCD89','604451','EA9966','674C58','FFB267'])
                if row:
                    # The second street is over 19 m away. A flush pane and
                    # sill preserve its silhouette without hidden box faces.
                    f=front-.015
                    m.face([(u-.312,y-.817,f),(u+.312,y-.817,f),
                            (u+.312,y-.335,f),(u-.312,y-.335,f)],color)
                    m.face([(u-.35,y-.857,f),(u+.35,y-.857,f),
                            (u+.35,y-.817,f),(u-.35,y-.817,f)],'503B45')
                    continue
                m.box((u,y-.576,front-.017),(.624,.482,.055),color,lit=False)
                # Mullion is flush with the outside of the sash.
                f=front-.051
                m.face([(u-.021,y-.817,f),(u-.021,y-.335,f),
                        (u+.021,y-.335,f),(u+.021,y-.817,f)],'69434C')
                m.box((u,y-.819,front-.064),(.706,.049,.163),'503B45')
            if not row:
                # Shadow line and brick plinth below the timber siding.
                m.box((x,base+.125,front),(w,.26,.116),'57424B')
                m.box((x,y-.91,front-.11),(w+.074,.064,.336),'60434A')
                if h>1.82:
                    m.box((x,base+.445,front-.043),(.556,.89,.118),'483542')
                    m.box((x,base+.673,front-.112),(.41,.273,.032),'CCA17C')
                for side in (-1,1):
                    for delta,dy,dz,color in ((.013,.277,.386,'653E46'),(.025,.245,.342,'EEAA6B')):
                        e=x+side*(w*.5+delta)
                        m.face([(e,y-.684+sy*dy,z+sz*dz) for sy,sz in
                                ((1,1),(1,-1),(-1,-1),(-1,1))],color)
            if j%4==0:
                m.rod((x,y+.36,z),(x,y+1.203,z),.036,'493545',5)
                m.box((x,y+1.054,z),(.786,.03,.032),'493545')
    m.save('seaside')


def overhead():
    m=Mesh()
    for z in (-5.6,5.8):
        for x in (-25,-1,23):
            m.box((x,-.015,z),(.135,4.29,.132),'514052')
            m.box((x,-1.582,z),(.274,.856,.263),'806054')
            m.box((x,1.35,z),(.19,.078,1.15),'544052')
            for dz in (-.43,.36):
                m.box((x,1.45,z+dz),(.081,.184,.096),'6D5354')
            m.box((x,.1,z),(.188,.51,.19),'604650')
            for j in range(3):
                m.box((x,-.04+j*.1,z),(.19,.043,.201),'DF9964')
        # Sweep a square wire section through each span, including the two
        # partial spans on opposite ends of the tile. No disconnected caps.
        def rim(x):
            t=((x+1)%24)/12-1
            y=1.202+.335*t*t
            return [(x,y+dy,z+.36+dz) for dy,dz in
                    ((-.013,-.013),(.013,-.013),(.013,.013),(-.013,.013))]
        prev=rim(-36)
        for x in [*range(-35,36,2),36]:
            nxt=rim(x)
            for i in range(4):
                m.face([prev[i-1],prev[i],nxt[i],nxt[i-1]],('302533','58404A','785553','302533')[i])
            prev=nxt
    m.save('catenary')


def roadbed():
    m=Mesh()
    # The opposing train's wheel contact is y=-2.070. Keep the ballast,
    # wall and pier footings connected across the whole 72 m repeat.
    bed=[(-3.94,-12.4,'4E3947'),(-2.4,-12.4,'664952'),(-2.183,-11.56,'95625B'),
         (-2.183,-7.48,'65505A'),(-1.86,-6.46,'8D6159'),(-1.86,-3.6,'5D4551'),
         (-1.5,-3.48,'8A6260'),(-1.5,3.92,'5D4951'),(-1.904,4.15,'51424B'),
         (-1.904,6.52,'6A4450')]
    for a,b in zip(bed,bed[1:]):
        strip(m,a[:2],b[:2],a[2],b[2])
    for z in (-10.093,-8.907):
        strip(m,(-2.183,z+.046),(-2.07,z+.046),'332B39','5B424B')
        strip(m,(-2.07,z+.046),(-2.07,z-.046),'E2AA77','9B6F64')
    for z in (-3.1,3.68):
        for x in range(-35,36,3):
            m.box((x,-1.203,z),(.063,.704,.067),'725147')
            m.box((x,-1.477,z),(.139,.124,.124),'614A46')
        for a,b,c,d in [((-.885,-.035),(-.885,.035),'EEAF78','D78C5D'),
                        ((-.885,.035),(-.95,.035),'BF7758','714E50'),
                        ((-.885,-.035),(-.95,-.035),'B4775A','724F52'),
                        ((-.998,0),(-1.096,0),'674C50','4E3A47')]:
            strip(m,(a[0],z+a[1]),(b[0],z+b[1]),c,d)
    m.save('trackside')


def exterior():
    route()
    horizon()
    village()
    overhead()
    roadbed()


if __name__ == '__main__':
    exterior()
