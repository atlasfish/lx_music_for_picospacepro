"""Check real exported vertices across the rail tile seams, the 48 m skydome,
the opposing train and the 72 m shadow clock. No renderer or device required."""
from collections import Counter
from math import atan2, hypot, pi
from pathlib import Path
from struct import unpack_from, iter_unpack
import json
import sys
from zipfile import ZipFile


def glb(raw):
    magic, version, length, size = unpack_from('<4sIII', raw)
    assert magic == b'glTF' and length == len(raw) and version == 2
    return json.loads(raw[20:20+size]), raw[28+size:]


def mesh(raw):
    obj, data = glb(raw)
    def values(i):
        view = obj['bufferViews'][i]
        start = view.get('byteOffset', 0)
        return list(iter_unpack('<3f', data[start:start+view['byteLength']]))
    return values(0), values(2), obj['accessors'][3]['count']//3


def verify(read):
    triangles = 0
    for name in ('trackside', 'seaside', 'catenary', 'trackworks'):
        points, colors, faces = mesh(read(name+'.glb'))
        triangles += 3 * faces
        assert all(abs(x) <= 36 for x,y,z in points)
        if name == 'trackworks':
            assert all(abs(x) < 35 for x,y,z in points)
            # Check every station triangle spanning the eye-height band.
            # Columns and louvres fit in this width, a solid signboard cannot.
            obj, data = glb(read('trackworks.glb'))
            view = obj['bufferViews'][3]
            start = view['byteOffset']
            for tri in iter_unpack('<3I',data[start:start+view['byteLength']]):
                xs,ys,zs = zip(*(points[k] for k in tri))
                if min(xs)>20 and max(zs)<0 and min(ys)<.55 and max(ys)>-.2:
                    assert max(xs)-min(xs)<.28
            for x in (22.604,24.796):
                for dx in (-.311,.311):
                    hanger = [y for u,y,z in points if abs(u-x-dx)<.02 and z<0]
                    assert hanger and min(hanger)<.95 and max(hanger)>1.06
            continue
        def ends(edge):
            return Counter((y,z,c) for (x,y,z),c in zip(points,colors) if x == edge)
        assert ends(-36) and ends(-36) == ends(36), name
        if name == 'trackside':
            rails = {(y,z) for x,y,z in points if x == 36 and -11 < z < -8 and y > -2.18}
        if name == 'catenary':
            wire = {round(z,2) for y,z,c in ends(36)}
            assert {-5.25,-5.23,6.15,6.17} <= wire
        print(f'PASS {name} matching positions and colours at both ends')
    cape, _, faces = mesh(read('cape.glb'))
    triangles += faces
    for r in (44,39,34.6):
        ring = sorted(atan2(x,-z) for x,y,z in cape if abs(hypot(x,z)-r)<.001 and y > -4)
        assert ring and max(b-a for a,b in zip(ring,ring[1:]+[ring[0]+2*pi])) < .016
    assert triangles <= 38480
    print(f'PASS three full horizon rings, {triangles} exterior triangles including clones')

    obj, data = glb(read('kiha32.glb'))
    assert len(rails)==4
    wheels = []
    for m in obj['meshes']:
        for draw in m['primitives']:
            a = obj['accessors'][draw['attributes']['POSITION']]
            view = obj['bufferViews'][a['bufferView']]
            start = view.get('byteOffset',0)+a.get('byteOffset',0)
            assert max(abs(a['min'][0]),abs(a['max'][0]))+48 < 58
            for i in range(a['count']):
                x,y,z = unpack_from('<3f',data,start+i*view['byteStride'])
                if z < -.70:
                    wheels.append((z-1.33,-9.5-y))
    for side in (-1,1):
        half = [(y,z) for y,z in rails if (z+9.5)*side>0]
        low,high = sorted(z for y,z in half)
        y = half[0][0]
        tread = min(t for t,z in wheels if low-.011<=z<=high+.011)
        assert abs(tread-y)<.002
        assert all(not (low<=z<=high and t<y-.002) for t,z in wheels)
    print('PASS both wheel treads aligned to rails; pass resets outside sky')

    previous = None
    for step in range(216*16+1):
        travel = (step/16)%72
        cycle = (step//(72*16))%3
        centers = [travel+72*((i+cycle)%3-1) for i in range(3)]
        centers = [x-216 if x>=108 else x for x in centers]
        a,b,c = sorted(centers)
        assert b-a==72 and c-b==72 and a-36 < -48 and c+36 > 48
        if previous:
            for x,y in zip(previous,centers):
                if y-x != 1/16:
                    assert min(abs(x),abs(y)) - 36 > 48
        previous = centers
    lut = read('visibility.lut')
    assert len(lut)==16384 and max(lut)==63
    for x in (-25,-1,23,-33.5,-29.95,-26.4):
        assert lut[round(x*16384/72)%16384] < 12
    for x in (21.51,22.604,23.7,24.796,25.89):
        light = lut[round((x+.205*(-6.137+5.6))*16384/72)%16384]
        assert light==63 if x in (22.604,24.796) else light<12
    print('PASS two open station bays, attached lamp hangers and column shadows')
    print('PASS 216 m tile identity cycle, poles and bridge aligned to sun profile')


if __name__ == '__main__':
    if len(sys.argv)>1:
        with ZipFile(sys.argv[1]) as archive:
            verify(lambda name: archive.read('assets/space/'+name))
    else:
        root = Path(__file__).resolve().parents[2]/'android/app/src/main/assets/space'
        verify(lambda name: (root/name).read_bytes())
