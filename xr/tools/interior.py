"""Offline illumination of the carriage. Runs inside Blender, writes regular
unlit vertex colours and uses no on-device shadow or environment probes."""
from geometry import Mesh, rgb, mix, add, diff, times, normal, cross, cos, sin, TAU, pi
from math import sqrt, exp, ceil
from mathutils import Vector
from mathutils.bvhtree import BVHTree
from mathutils.geometry import tessellate_polygon


class Interior(Mesh):
    def __init__(self):
        super().__init__()
        self.surfaces={'seat':[],'maple':[]}

    def mark(self,name,start):
        self.surfaces[name].append((start,len(self.p)))

    def rod(self,p,q,r,c,n=12,metal=False):
        # Unlit, indexed cylinders. Caps can use the same rim samples as the
        # body. Resolve the narrow reflection in the profile, not a second rod.
        if abs(p[0])>3.18 and abs(q[0])>3.18:
            n=min(n,7)
        h=normal(diff(q,p))
        u=normal(cross(h,(0,1,0) if abs(h[1])<.98 else (0,0,1)))
        v=cross(h,u)
        base=len(self.p)
        for i in range(n):
            a=i*TAU/n
            axis=add(times(u,cos(a)),times(v,sin(a)))
            value=.76+.18*cos(a+.6)
            if metal:
                value+=.36*max(0,cos(2*a+.2))**4
            for point in (p,q):
                self.p.append(add(point,times(axis,r)))
                self.n.append(axis)
                self.c.append(rgb(c,value))
            k,l=base+i*2,base+(i+1)%n*2
            self.idx.extend((k,l,l+1,k,l+1,k+1))
            if i>=2:
                self.idx.extend((base,k,k-2,base+1,k-1,k+1))

    def floor(self):
        # Continuous deck. Narrow sloped shoulders form the joints in the
        # actual surface. Concentrate light samples in the middle three bays.
        start=len(self.p)
        xs=[-7.18+i*4.1/21 for i in range(21)]
        xs+= [-3.08+i*6.16/84 for i in range(85)]
        xs+= [3.08+i*4.1/21 for i in range(1,22)]
        rows=[(0,.62)]
        for i in range(10):
            tone=(.96,1,.90,.98,.93)[i%5]
            rows.extend([(i+.026,tone),(i+.5,tone),(i+.974,tone),(i+1,.62)])
        for j,(row,tone) in enumerate(rows):
            z=-1.08+row*.264
            y=-1.118 if row%1 else -1.121
            for i,x in enumerate(xs):
                k=len(self.p)
                self.p.append((x,y,z))
                self.n.append((0,1,0))
                self.c.append(rgb('967866',tone))
                if i and j:
                    b=k-len(xs)
                    self.idx.extend((b-1,k-1,b,b,k-1,k))
        self.mark('maple',start)

    def weld_seat(self,start,index_start):
        # Adjacent upholstery strips use the same samples along the roll.
        # Keep end caps and colour discontinuities separate.
        lookup={}
        indices=[]
        for i in range(start,len(self.p)):
            key=(self.p[i],self.c[i])
            k=lookup.get(key)
            if k is None:
                k=start+len(lookup)
                lookup[key]=k
                self.p[k],self.c[k],self.n[k]=self.p[i],self.c[i],self.n[i]
            else:
                self.n[k]=add(self.n[k],self.n[i])
            indices.append(k)
        end=start+len(lookup)
        self.n[start:]=[normal(n) for n in self.n[start:end]]
        del self.p[end:],self.c[end:]
        self.idx[index_start:]=[indices[i-start] for i in self.idx[index_start:]]

    def material_parts(self,library):
        from hashlib import sha256
        library=library.resolve()
        # These are actual albedo maps. The ambient light and upholstery tint
        # remain in COLOR_0 to avoid a costly per-pixel shader on mobile.
        maps={'seat':('poly_wool_herringbone','fd889a46f617efd331e522e36b8ad2548e16e1cb018c001872f17537d7666af5'),
              'maple':('white_maple_veneer','0cdcb6d726ca7e6039ab0eeb2b1828a0ef188b43c2370972cf6eebeaff76aaa0')}
        tagged=set()
        for name,ranges in self.surfaces.items():
            material,checksum=maps[name]
            raw=(library/(material+'.jpg')).read_bytes()
            assert sha256(raw).hexdigest()==checksum,material
            part=Mesh()
            part.exposure=[]
            coords=[]
            lookup={}
            for a,b in ranges:
                for i in range(a,b):
                    x,y,z=self.p[i]
                    n=self.n[i]
                    r,g,blue=self.c[i]
                    if name=='seat':
                        # Follow the rolled cushion continuously around its piping.
                        u=x/.36
                        v=(z*(1 if z<.25 else -1)-y)/.36
                        if abs(n[0])>.98:
                            u=z/.36
                            v=-y/.36
                        color=rgb((r*1.29+.022,g*1.89+.079,blue*1.77+.067))
                    else:
                        u=x/.54 if abs(n[0])<.8 else z/.54
                        v=-y/.84 if abs(n[1])<.8 else z/.84
                        if y<-1.117 and n[1]>.99:
                            # Grain runs along the carriage, with each board
                            # sampling a different part of the seamless veneer.
                            u=x/1.66+.047*sin(6.1*z)
                            v=z/.73
                        color=rgb((r*1.15+.027,g*1.18+.037,blue*1.11+.032))
                    lookup[i]=len(part.p)
                    part.p.append(self.p[i])
                    part.n.append(n)
                    part.exposure.append(self.exposure[i])
                    part.c.append(color)
                    coords.append((u,v))
            tagged.update(lookup)
            part.idx=[lookup[i] for i in self.idx if i in lookup]
            from sunlight import stream
            stream(part,name,coords,raw)
            part.save(name,coords,raw)
        lookup={i:k for k,i in enumerate(j for j in range(len(self.p)) if j not in tagged)}
        self.idx=[lookup[i] for i in self.idx if i in lookup]
        self.p=[self.p[i] for i in lookup]
        self.n=[self.n[i] for i in lookup]
        self.c=[self.c[i] for i in lookup]
        self.exposure=[self.exposure[i] for i in lookup]

    def face(self, pts, col, gradient=None):
        # Spend the vertex budget around the listener and where the silhouette
        # of the window changes. Avoid subdividing the smaller metal fittings.
        if len(pts)!=4 or gradient:
            super().face(pts,col,gradient)
            return
        a,b,c,d=pts
        u,v=diff(b,a),diff(d,a)
        dx,dy=sqrt(sum(t*t for t in u)),sqrt(sum(t*t for t in v))
        x=abs(a[0]+b[0]+c[0]+d[0])*.25
        if max(dx,dy)<.38 or min(dx,dy)<.02 or x>3.14:
            super().face(pts,col)
            return
        step=.115 if x<1.04 else .24
        if (min(dx,dy)<.055):step*=1.6
        if max(dx,dy)>7:step=.28
        nu=min(58,ceil(dx/step))
        nv=min(58,ceil(dy/step))
        q0=len(self.p)
        n=normal(cross(u,v))
        for j in range(nv+1):
            t=j/nv
            first=add(a,times(v,t))
            last=add(b,times(diff(c,b),t))
            for i in range(nu+1):
                s=i/nu
                self.p.append(add(first,times(diff(last,first),s)))
                self.c.append(rgb(col))
                self.n.append(n)
                if j<nv and i<nu:
                    k=q0+j*(nu+1)+i
                    self.idx.extend([k,k+1,k+nu+1,k+1,k+nu+2,k+nu+1])

    def shade(self):
        # Hemisphere AO, bounced sunset and slanted direct sun. BVH occupancy
        # includes the complete seat, wall, rail and hand strap silhouettes.
        faces=list(zip(*[iter(self.idx)]*3))
        tree=BVHTree.FromPolygons(self.p,faces,all_triangles=True)
        count=64
        directions=[]
        for i in range(count):
            y=1-2*(i+.5)/count
            r=sqrt(1-y*y)
            theta=i*2.399963
            directions.append(Vector((cos(theta)*r,y,sin(theta)*r)))
        sun=Vector((.205,.031,-1)).normalized()
        self.exposure=[]
        shaded=[]
        for point,normal_,color in zip(self.p,self.n,self.c):
            x,y,z=point
            n=Vector(normal_)
            start=Vector(point)+n*.004
            near=abs(x)<3.15 or abs(x)>6.86 or y<-.91
            ao=0
            if near:
                for sample in directions:
                    k=sample.dot(n)
                    if k<=0:continue
                    hit=tree.ray_cast(start,sample,.255)[3]
                    if hit is not None:
                        ao+=k*(1-hit/.255)
                ao=min(.95,ao/(count*.25))
            direct=max(0,n.dot(sun))
            if direct and tree.ray_cast(start,sun,4)[0] is not None:direct=0
            # Diffuse light from the broad sky above the low sun. Trace a
            # cluster through the actual aperture to reject light behind
            # the seats, under the rack and beyond the door frames.
            sky=0
            distance=z+1.067
            if distance>.09 and y<.78 and n.z<.92:
                for dx,dy in ((0,0),(-.16,.17),(.16,.17),(-.12,-.23),(.12,-.23)):
                    ray=Vector((.205*distance+dx,.13+dy-y,-distance)).normalized()
                    power=max(0,n.dot(ray))
                    if power and tree.ray_cast(start,ray,4)[0] is None:
                        sky+=.2*power
            self.exposure.append((direct,sky,1-ao))
            # The hierarchy of brightness is intentional: cool seat shadows,
            # a narrow warm rim, the brightest values reserved for window light.
            a=1-.45*ao
            diffused=.86+.07*cos(x*2*pi/2.05)+.07*max(0,n.y)
            wall=exp(-((y-.12)/.53)**2)*max(0,min(1,(-z+.38)/1.18))
            light=.32*direct+.22*wall+.04
            if abs(x)>6.84:
                light+=.14*max(0,1-abs(z-.24))
            metal=max(color)-min(color)<.084 and max(color)>.33
            if metal:light+=.12*wall+.036*cos(y*15)
            r,g,b=color
            value=[r*(diffused*.98+.92*light)+.18*light,
                   g*(diffused*.89+.49*light)+.08*light,
                   b*(diffused*1.04+.23*light)+.029*light]
            if g>r*1.48 and b>r*1.5:
                value[0]+=.024
                value[1]*=.92
                value[2]*=.94
            shaded.append(rgb(value,a))
        self.c=shaded

    def gasket(self, x, y, z, direction):
        if abs(x)>3:
            for inset,trim in [(.01,'886646'),(.04,'342831'),(.054,'C48F62')]:
                for s in [-1,1]:
                    self.box((x+s*(.928-inset),y,z),(.033,.93-2*inset,.027),trim)
                    self.box((x,y+s*(.467-inset),z),(1.874-2*inset,.041,.027),trim)
            return
        # Extruded, inset split-pane frame with eight bevels and rubber seals.
        start=len(self.p)
        profile=[(.932,.478,.064,.002,'604640'),(.924,.47,.061,.016,'9E7962'),
                 (.909,.455,.058,.031,'E5C1A1'),(.896,.442,.055,.034,'B18D73'),
                 (.884,.43,.052,.03,'5A3B36'),(.872,.418,.046,.024,'312633'),
                 (.859,.405,.041,.012,'181C27'),(.854,.4,.038,.005,'F1B879'),
                 (.846,.392,.035,.001,'A16D4E'),(.844,.39,.034,-.017,'FFDC94')]
        rings=[]
        for w,h,r,offset,_ in profile:
            line=[]
            for quadrant in range(4):
                sx=1 if quadrant in (0,3) else -1
                sy=1 if quadrant<2 else -1
                for j in range(7):
                    angle=(quadrant+j/6)*pi/2
                    line.append((x+(w-r)*sx+r*cos(angle),y+(h-r)*sy+r*sin(angle),z+direction*offset))
            rings.append(line)
        for i in range(len(rings)-1):
            if i==4:self.mark("maple",start)
            a,b=rings[i],rings[i+1]
            for j in range(len(a)):
                k=(j+1)%len(a)
                pts=[a[j],a[k],b[k],b[j]]
                self.face(pts if direction>0 else pts[::-1],profile[i][-1])

    def bench(self, x,z,d,width):
        # Individual curved teal moquette cushions. A recessed seam between
        # positions gives silhouettes in stereo even without a normal map.
        profile=[(.028,-.743,'17333F'),(.495,-.743,'1E434C'),(.525,-.717,'275058'),
                 (.529,-.68,'387070'),(.52,-.642,'49837A'),(.491,-.619,'4A7971'),
                 (.448,-.611,'356365'),(.221,-.622,'315765'),(.154,-.622,'223B45'),
                 (.133,-.603,'183843'),(.149,-.583,'25505A'),(.155,-.547,'326169'),
                 (.148,-.464,'3E7472'),(.132,-.384,'447E76'),(.119,-.339,'52847C'),
                 (.11,-.323,'75A497'),(.091,-.311,'82A995'),(.066,-.306,'F3B97E'),
                 (.044,-.31,'477B77'),(.028,-.329,'234858'),(.028,-.743,'182F39')]
        start=len(self.p)
        index_start=len(self.idx)
        n=4
        # Shape the welts in the fabric itself. Straight highlight rods used to
        # dip inside the convex backs, leaving bright stubs at either end.
        seam=.67
        if abs(x)<1.5:
            bands=[(0,seam),(.012,.975)]+[(k/23,1+.047*cos(k*TAU/23)) for k in range(1,23)]+[(.988,.975),(1,seam)]
        elif abs(x)<3.1:
            bands=[(0,seam),(.009,.92),(.025,1.03),(.062,1.05),(.25,1),(.5,.96),(.75,1),
                   (.938,1.05),(.975,1.03),(.991,.92),(1,seam)]
        else:
            bands=[(0,seam),(.08,1.05),(.92,1.05),(1,seam)]
        def edge(f,r,y,dim):
            return (x+width*(f/n-.5),y-.012*max(0,1-dim),z+d*(r-.019*max(0,1-dim)))
        for seat in range(n):
            for (u,s),(v,t) in zip(bands,bands[1:]):
                for j,((a,h,c),(b,k,_)) in enumerate(zip(profile,profile[1:])):
                    pts=[edge(seat+u,a,h,s),edge(seat+v,a,h,t),edge(seat+v,b,k,t),edge(seat+u,b,k,s)]
                    shade=[rgb(c,s),rgb(c,t),rgb(profile[j+1][-1],t),rgb(profile[j+1][-1],s)]
                    if d<0:pts.reverse();shade.reverse()
                    super().face(pts,c,shade)
        # A triangle fan fills the concave gap above the cushion. Triangulate
        # the true end silhouette and share the recessed edges on both sides.
        triangles=tessellate_polygon([[Vector((a,h)) for a,h,c in profile[:-1]]])
        for f in (0,n):
            end=[edge(f,a,h,seam) for a,h,c in profile[:-1]]
            for tri in triangles:
                pts=[end[i] for i in tri]
                normal_x=cross(diff(pts[1],pts[0]),diff(pts[2],pts[0]))[0]
                if (normal_x>0) != (f==n): pts.reverse()
                super().face(pts,'193543')
        self.weld_seat(start,index_start)
        self.mark("seat",start)
