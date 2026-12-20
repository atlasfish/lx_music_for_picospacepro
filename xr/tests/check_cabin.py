"""Verify that the APK uses the repaired cabin for real-time and static lighting."""
from pathlib import Path
from struct import unpack_from, iter_unpack
from zipfile import ZipFile
from collections import Counter
import argparse
import json


def verify_passing(data):
    magic, version, size, length = unpack_from('<4sIII', data)
    assert magic == b'glTF' and version == 2 and size == len(data)
    obj = json.loads(data[20:20 + length])
    root = obj['nodes'][obj['scenes'][obj['scene']]['nodes'][0]]
    basis = root['matrix']
    # Authored +Z points upwards, imported +Y points towards the far side.
    assert basis[9] == 1 and basis[6] == -1
    assert 'own.guest' in obj['asset']['extras']['author']
    assert 'CC-BY-4.0' in obj['asset']['extras']['license']
    assert len(obj['images']) == len(obj['textures']) == 2
    assert all('KHR_materials_unlit' in mat['extensions'] for mat in obj['materials'])
    binary = data[28 + length:]
    for view in obj['bufferViews']:
        assert view.get('byteOffset', 0) + view['byteLength'] <= len(binary)
    for image in obj['images']:
        start = obj['bufferViews'][image['bufferView']]['byteOffset']
        assert binary[start:start+4] == bytes((137, 80, 78, 71))
    for mesh in obj['meshes']:
        for draw in mesh['primitives']:
            a = draw['attributes']
            positions = obj['accessors'][a['POSITION']]
            colors = obj['accessors'][a['COLOR_0']]
            assert colors['count'] == positions['count'] and colors['normalized']
            assert colors['type'] == 'VEC4' and colors['componentType'] == 5121
    print('PASS KIHA 32 Z-up conversion, baked sunset, 2 base textures, author and license')


def verify_deck(raw, n, count):
    # Match the upward-facing maple deck, including the recessed joints.
    points = list(iter_unpack('<8f', raw[20:20+n*32]))
    indices = iter(unpack_from(f'<{count}I', raw, 20+n*32))
    edges, deck = Counter(), set()
    area = 0.0
    for a, b, c in zip(indices, indices, indices):
        if not all(-1.122 < points[k][1] < -1.117 and points[k][4] > .99 for k in (a,b,c)):
            continue
        x, _, z = points[a][:3]
        u, _, v = points[b][:3]
        r, _, t = points[c][:3]
        cross = (v-z)*(r-x) - (u-x)*(t-z)
        assert cross > 0
        area += cross*.5
        edges.update(tuple(sorted(edge)) for edge in ((a,b),(b,c),(c,a)))
        deck.update((a,b,c))
    assert abs(area-14.36*2.64)<.001
    for (a,b), uses in edges.items():
        if uses != 2:
            assert uses == 1
            assert any(all(abs(points[i][axis]-edge)<.0001 for i in (a,b))
                       for axis, edge in ((0,-7.18),(0,7.18),(2,-1.08),(2,1.56)))
    guides = 20+n*32+count*4
    palette = guides+n*8
    phases = set()
    for i in deck:
        phase, offset = unpack_from('<II',raw,guides+8*i)
        phases.add(phase)
        assert raw[palette+4*offset+252] > raw[palette+4*offset]
    assert len(phases)>500
    assert len({points[i][6] for i in deck})>100 and len({points[i][7] for i in deck})>20
    print(f'PASS continuous textured deck, {area:.2f} square metres, {len(phases)} light offsets')


def verify_shell(vertices):
    # Local bounds stay inside the runtime bounding box. In particular, the
    # former decorative sunset bands crossed both the floor and the end wall.
    assert all(abs(x)<7.6 and abs(y)<1.3 and abs(z)<1.8 for x,y,z in vertices)
    assert not any(-1.116<y<-1.09 and abs(x)<.84 and -.39<z<.87 for x,y,z in vertices)
    # A 1.102 x .1375 m region immediately in front of the black display
    # remains available for all twelve strips and both outermost glyphs.
    assert not any(abs(x+.08)<=.551 and abs(y-.636)<=.06875 and -.902<z<-.81
                   for x,y,z in vertices)
    for side in (-1,1):
        assert any(abs(x-7.085*side)<.0001 and y<-1.12 for x,y,z in vertices)
    print('PASS cabin bounds, clear aisle, end walls and lyric safe area')


def verify(apk):
    with ZipFile(apk) as archive:
        verify_passing(archive.read('assets/space/kiha32.glb'))
        profile = archive.read('assets/space/visibility.lut')
        assert len(profile) == 16384 and min(profile) == 0 and max(profile) == 63
        vertices = []
        for name in ('seat', 'local_line', 'maple'):
            prefix = 'assets/space/' + name
            raw = archive.read(prefix + '.rail')
            magic, n, count, colors, texture = unpack_from('<4s4I', raw)
            assert magic == b'LXR1' and count % 3 == 0
            assert 20 + n * 40 + count * 4 + colors * 256 + texture == len(raw)
            glb = archive.read(prefix + '.glb')
            magic, version, total, length = unpack_from('<4sIII', glb)
            assert magic == b'glTF' and version == 2 and total == len(glb)
            json_chunk = json.loads(glb[20:20 + length])
            views = json_chunk['bufferViews']
            base = 28 + length
            start = base + views[0]['byteOffset']
            assert json_chunk['accessors'][0]['count'] == n
            assert json_chunk['accessors'][3]['count'] == count
            idx_start = base + views[3]['byteOffset']
            assert raw[20 + n * 32:20 + n * 32 + count * 4] == glb[idx_start:idx_start + count * 4]
            for i in range(n):
                j = 20 + i * 32
                assert raw[j:j+12] == glb[start+12*i:start+12*i+12]
            print(f'{name}: {n} vertices, {count//3} triangles, lighting variants match')
            vertices.extend(p[:3] for p in iter_unpack('<8f',raw[20:20+n*32]))
            guides = 20+n*32+count*4
            assert all(phase<16384 and slot%64==0 and slot<64*colors
                       for phase,slot in iter_unpack('<II',raw[guides:guides+n*8]))
            if name == 'maple':
                verify_deck(raw,n,count)
            if name == 'seat':
                # Positions, not index IDs, are shared across shading and UV seams.
                coords = [raw[20 + i*32:32 + i*32] for i in range(n)]
                triangles = iter(unpack_from(f'<{count}I', raw, 20 + n*32))
                edges = Counter()
                for i, j, k in zip(triangles, triangles, triangles):
                    a, b, c = coords[i], coords[j], coords[k]
                    assert len({a, b, c}) == 3
                    edges.update(tuple(sorted(pair)) for pair in ((a,b), (b,c), (c,a)))
                holes = sum(v != 2 for v in edges.values())
                assert not holes, f'{holes} unpaired cushion edges'
                print(f'PASS all {len(edges)} cushion edges closed')
            if name == 'local_line':
                # Verify the old bright rods stayed out of both seat backs.
                rods = 0
                for i in range(n):
                    x, y, z = unpack_from('<3f', raw, 20 + i * 32)
                    if not (-.565 < y < -.370):
                        continue
                    if abs(z + .874) > .025 and abs(z - 1.361) > .025:
                        continue
                    x = (x + 1.025) % 2.05 - 1.025
                    if any(abs(abs(x - (j - 1.5) * 1.994/4) - .214) < .003 for j in range(4)):
                        rods += 1
                assert rods == 0, f'{rods} protruding decorative vertices'
                print('PASS no protruding straight seat rods')
        verify_shell(vertices)
        assert len(vertices)<100000
        print(f'PASS {len(vertices)} dynamic vertices, {4*len(vertices)} bytes per colour upload')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path)
    verify(parser.parse_args().apk)
