"""Small indexed GLB writer. Right handed, metres, +Y up. No external assets."""
from math import cos, sin, sqrt, pi, radians
from pathlib import Path
from struct import pack
import json

OUT = Path(__file__).resolve().parents[2] / 'android/app/src/main/assets/space'
TAU = pi * 2


def rgb(c, light=1):
    if isinstance(c, str):
        c = [int(c[j:j+2], 16) / 255 for j in [0, 2, 4]]
    return tuple(min(1., max(0., channel * light)) for channel in c)


def mix(a, b, f):
    return tuple(x + (y-x)*f for x, y in zip(rgb(a), rgb(b)))


def add(p,q):
    return tuple(a+b for a,b in zip(p,q))


def times(v,n):
    return tuple(i*n for i in v)


def diff(a,b):
    return tuple(i-j for i,j in zip(a,b))


def cross(a,b):
    x,y,z = a
    l,m,n = b
    return (y*n-z*m, z*l-x*n, x*m-y*l)


def normal(a):
    return times(a, 1 / max(1e-12, sqrt(sum(i*i for i in a))))


def rotate(p, rot):
    x,y,z = p
    a,b,c = (radians(angle) for angle in rot)
    y,z = y*cos(a)-z*sin(a), y*sin(a)+z*cos(a)
    x,z = x*cos(b)+z*sin(b), z*cos(b)-x*sin(b)
    return (x*cos(c)-y*sin(c),x*sin(c)+y*cos(c),z)


class Mesh:
    def __init__(self):
        self.p = []
        self.n = []
        self.c = []
        self.idx = []

    def face(self, points, col, gradient=None):
        start = len(self.p)
        n = normal(cross(diff(points[1],points[0]), diff(points[2],points[0])))
        self.p.extend(points)
        self.n.extend([n]*len(points))
        self.c.extend(gradient if gradient else [rgb(col)]*len(points))
        for i in range(1, len(points)-1):
            self.idx.extend([start,start+i,start+i+1])

    def box(self,p,size,c,rot=(0,0,0),lit=True):
        v = [add(p,rotate(tuple((.5 if i & (1<<a) else -.5)*size[a] for a in range(3)),rot)) for i in range(8)]
        for f,s in [((2,6,7,3),1.08),((0,1,5,4),.52),((0,2,3,1),.73),
                    ((4,5,7,6),.91),((0,4,6,2),.78),((1,3,7,5),.67)]:
            self.face([v[i] for i in f],rgb(c,s if lit else 1.))

    def rod(self,p,q,r,c,n=12,metal=False):
        h = normal(diff(q,p))
        u = normal(cross(h,(0,1,0) if abs(h[1])<.98 else (0,0,1)))
        v = cross(h,u)
        rim = [times(add(times(u,cos(i*TAU/n)), times(v,sin(i*TAU/n))),r) for i in range(n)]
        for i in range(n):
            s = .72+.25*cos(i*TAU/n+.6)
            if metal: s += .64*max(0,cos(2*i*TAU/n+.1))**5
            self.face([add(p,rim[i-1]),add(p,rim[i]),add(q,rim[i]),add(q,rim[i-1])],rgb(c,s))
        self.face([add(q,j) for j in rim],c)
        self.face([add(p,j) for j in reversed(rim)],rgb(c,.75))

    def lathe(self,x,z,profile,n=80,gloss=0):
        """A section of the record, spindle or knob. Each ring owns the next strip."""
        for i in range(n):
            a,b = TAU*i/n,TAU*(i+1)/n
            def pt(t,r,y): return (x+r*cos(t),y,z+r*sin(t))
            def shade(t): return .86+.11*cos(t*2)+gloss*max(0,cos(t*2+.7))**10
            for (r,y,col),(r2,y2,_) in zip(profile,profile[1:]):
                pts = [pt(a,r,y),pt(a,r2,y2),pt(b,r2,y2),pt(b,r,y)]
                grad = [rgb(col,shade(t)) for t in [a,a,b,b]]
                if r2 == 0:
                    pts.pop(2)
                    grad.pop(2)
                self.face(pts,col,grad)

    def plank(self,center,width,depth,height,radius,c):
        x,y,z = center
        contour=[]
        for side,(sx,sz) in enumerate([(1,1),(-1,1),(-1,-1),(1,-1)]):
            for j in range(6):
                a=(side+j/5)*pi/2
                contour.append((x+sx*(width/2-radius)+radius*cos(a),z+sz*(depth/2-radius)+radius*sin(a)))
        top=[(a,y+height/2,b) for a,b in contour]
        bottom=[(a,y-height/2,b) for a,b in contour]
        self.face(top[::-1],c)
        self.face(bottom,rgb(c,.58))
        for i in range(len(contour)):
            self.face([top[i-1],top[i],bottom[i],bottom[i-1]],rgb(c,.70+.18*cos(TAU*i/len(contour))))

    def save(self,name,uv=None,texture=None,alpha=1.):
        OUT.mkdir(exist_ok=True,parents=True)
        data=bytearray()
        views=[]
        access=[]
        def add_buffer(values,dim,ctype,typ):
            start=len(data)
            if typ=='SCALAR':
                data.extend(pack('<'+str(len(values))+'I',*values))
            else:
                for v in values: data.extend(pack('<'+str(dim)+'f',*v))
            views.append(dict(buffer=0,byteOffset=start,byteLength=len(data)-start,
                              target=34963 if typ=='SCALAR' else 34962))
            a=dict(bufferView=len(views)-1,type=typ,componentType=ctype,count=len(values))
            if len(access)==0:
                a.update(min=list(map(min,zip(*values))),max=list(map(max,zip(*values))))
            access.append(a)
        assert len(self.p)==len(self.n)==len(self.c) and max(self.idx)<len(self.p)
        add_buffer(self.p,3,5126,'VEC3')
        add_buffer(self.n,3,5126,'VEC3')
        add_buffer([tuple(v**2.2 for v in col) for col in self.c],3,5126,'VEC3')
        add_buffer(self.idx,1,5125,'SCALAR')
        material=dict(name="Baked",doubleSided=True,extensions={"KHR_materials_unlit":{}},
                      pbrMetallicRoughness=dict(metallicFactor=0,roughnessFactor=.76))
        raw=dict(asset=dict(version="2.0",generator="LX XR instrument workshop"),
                 scene=0,scenes=[dict(nodes=[0])],nodes=[dict(name=name,mesh=0)],
                 extensionsUsed=["KHR_materials_unlit"],materials=[material],
                 meshes=[dict(primitives=[dict(attributes=dict(POSITION=0,NORMAL=1,COLOR_0=2),
                                              indices=3,material=0)])],
                 buffers=[dict(byteLength=len(data))],bufferViews=views,accessors=access)
        if alpha<1:
            material['alphaMode']='BLEND'
            material['pbrMetallicRoughness']['baseColorFactor']=[1,1,1,alpha]
        if texture:
            assert len(uv)==len(self.p)
            add_buffer(uv,2,5126,'VEC2')
            raw['meshes'][0]['primitives'][0]['attributes']['TEXCOORD_0']=len(access)-1
            views.append(dict(buffer=0,byteOffset=len(data),byteLength=len(texture)))
            raw.update(images=[dict(bufferView=len(views)-1,mimeType='image/jpeg')],textures=[dict(source=0)])
            material['pbrMetallicRoughness']['baseColorTexture']=dict(index=0)
            data.extend(texture)
            data.extend(bytes(-len(data)%4))
            raw['buffers'][0]['byteLength']=len(data)
        js=json.dumps(raw,separators=(',',':')).encode('ascii')
        js += b' '*(-len(js)%4)
        total=28+len(js)+len(data)
        path=OUT/(name+'.glb')
        path.write_bytes(pack('<4sIII4s',b'glTF',2,total,len(js),b'JSON')+js+
                         pack('<I4s',len(data),b'BIN\0')+data)
        assert path.stat().st_size==total
        print(name,len(self.idx)//3,'triangles',total,'bytes')
