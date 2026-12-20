"""Prepare own.guest's CC BY 4.0 KIHA 32 for the unlit sunset scene.
See xr/ASSETS.md for the source and attribution. Run with the original GLB.
Geometry, UVs, embedded base colour images and the Z-up conversion stay intact.
"""
from pathlib import Path
import argparse
import hashlib
import json
from struct import pack, unpack_from

SOURCE_SHA = 'ab42e2722910f551167d781d2f661349231fd696f98b1b9a1e60cc526d0899c9'
DEST = Path(__file__).resolve().parents[2] / 'android/app/src/main/assets/space/kiha32.glb'


def adapted(source):
    if hashlib.sha256(source).hexdigest() != SOURCE_SHA:
        raise ValueError('Expected the original CC BY KIHA 32 GLB. See xr/ASSETS.md.')
    size = unpack_from('<I', source, 12)[0]
    model = json.loads(source[20:20+size])
    raw = source[28+size:]
    views = model['bufferViews']
    access = model['accessors']
    # All meshes share the first three views. Retain the two original albedo
    # textures, omitting clearcoat and metallic maps behind a distant window.
    data = bytearray(raw[:views[2]['byteOffset']+views[2]['byteLength']])
    model['bufferViews'] = views[:3]
    images, textures = model['images'], model['textures']
    model['images'], model['textures'] = [], []

    def append(chunk, **attrs):
        data.extend(b'\x00' * (-len(data) % 4))
        index = len(model['bufferViews'])
        model['bufferViews'].append(dict(buffer=0,byteOffset=len(data),byteLength=len(chunk),**attrs))
        data.extend(chunk)
        return index

    for index in (0, 4):
        original = images[index]
        view = views[original['bufferView']]
        start = view['byteOffset']
        pix = raw[start:start+view['byteLength']]
        model['textures'].append({**textures[index], 'source': len(model['images'])})
        model['images'].append({**original, 'bufferView': append(pix)})

    model['extensionsUsed'] = ['KHR_materials_unlit']
    for mat in model['materials']:
        tex = mat['pbrMetallicRoughness']['baseColorTexture']['index']
        mat['pbrMetallicRoughness'] = dict(baseColorTexture=dict(index={0:0,4:1}[tex]),metallicFactor=0)
        mat['extensions'] = {'KHR_materials_unlit': {}}

    def vec3(idx, i):
        a = access[idx]
        v = views[a['bufferView']]
        return unpack_from('<3f',raw,v['byteOffset']+a.get('byteOffset',0)+i*v['byteStride'])

    for mesh in model['meshes']:
        for primitive in mesh['primitives']:
            attr = primitive['attributes']
            count = access[attr['POSITION']]['count']
            colors = bytearray()
            for i in range(count):
                x, _, z = vec3(attr['POSITION'], i)
                nx, ny, nz = vec3(attr['NORMAL'], i)
                # A cool side in shadow, with grazing light on the roof and
                # edges. Source +Z is up and +Y faces away from the listener.
                height = max(0., min(1., (z+.7)/3.12))
                sky = .5+.5*nz
                rim = max(0., .21*nx+.74*ny+.64*nz)
                indirect = (.38+.50*height)*(.40+.68*sky)
                light = (.88*indirect+.51*rim, .64*indirect+.29*rim, .72*indirect+.13*rim)
                colors.extend(round(255*min(1.,max(0.,v))) for v in light)
                colors.append(255)
            attr['COLOR_0'] = len(access)
            access.append(dict(bufferView=append(colors,target=34962),componentType=5121,
                               normalized=True,count=count,type='VEC4'))

    model['asset']['extras']['adaptation'] = 'LX Music XR: baked sunset lighting, retained original geometry and base textures'
    model['buffers'] = [dict(byteLength=len(data))]
    meta = json.dumps(model,separators=(',',':'),ensure_ascii=False).encode()
    meta += b' ' * (-len(meta) % 4)
    return (pack('<4s4I',b'glTF',2,28+len(meta)+len(data),len(meta),0x4e4f534a)+meta
            +pack('<I4s',len(data),b'BIN\0')+data)


if __name__=='__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source', type=Path)
    args = parser.parse_args()
    result = adapted(args.source.read_bytes())
    DEST.write_bytes(result)
    print(DEST.name, len(result), 'bytes', hashlib.sha256(result).hexdigest())
