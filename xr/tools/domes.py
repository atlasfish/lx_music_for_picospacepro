"""Bake two environment spheres and one glowing tunnel background.
The sphere is a distant backdrop. Nearby objects use regular metric geometry.
"""
from geometry import Mesh, mix, rgb, TAU, sin, cos, pi
from pathlib import Path
from math import exp

source=Path(__file__).resolve().parents[1]/'build/lighting'


def dome(name,front):
    m=Mesh()
    uv=[]
    cols=96
    rows=48
    glow=name=='nebula'
    for j in range(rows+1):
        v=j/rows
        lat=(v-.5)*pi
        for i in range(cols+1):
            u=i/cols
            angle=(u-front)*TAU
            x,y,z=sin(angle)*cos(lat),sin(lat),-cos(angle)*cos(lat)
            m.p.append((x*48,y*48-1.07,z*48))
            m.n.append((-x,-y,-z))
            if glow:
                dist=(x*x+y*y)**.5
                radiance=.23+.77*exp(-.5*((dist-.28)/.19)**2)
                # Warm the wake. Direction coordinates keep both sides of
                # the rear longitude seam identical, including the poles.
                wake=max(0,z)**2
                tint=mix('41439F','057697',.5+.45*sin(7*x-4*y+dist*4+2*wake))
                tint=mix(tint,'BD649F',wake*(.33+.18*sin(6*x+8*y)))
                col=mix('080F27',tint,radiance*.64)
                col=mix(col,'AC80DD',exp(-42*dist)*.6)
            else:
                col=rgb('FFFFFF' if name=='sunset' or v>=.5 else 'DDEDF3')
            m.c.append(col)
            # GLB v=0 at image top. Reflect the cloud dome below the waterline.
            vv=1-v
            if name=='blue' and v<.5:vv=.5-(.5-v)*.915+.0006*sin(1234*v+88*u)
            uv.append((u,vv))
            if j<rows and i<cols:
                a=j*(cols+1)+i; b=a+cols+1
                m.idx.extend([a,a+1,b,b,a+1,b+1])
    m.save(name,uv,None if glow else (source/(name+'.jpg')).read_bytes())


from shutil import copyfile
from geometry import OUT
OUT.mkdir(exist_ok=True,parents=True)
for name in ['sunset','blue']:
    copyfile(source/(name+'.jpg'), OUT/(name+'.jpg'))
dome('nebula',.50)
