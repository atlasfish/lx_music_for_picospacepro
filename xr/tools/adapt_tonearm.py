"""Blender background adapter. Input: GRIP420's CC BY MK2 1210, see xr/ASSETS.md.
blender --background --factory-startup --disable-autoexec --python adapt_tonearm.py -- source.glb
"""
import sys
from pathlib import Path
from math import radians
import bpy
from mathutils import Vector, Matrix
sys.path.insert(0, str(Path(__file__).parent))
from geometry import Mesh, rgb

src = Path(sys.argv[sys.argv.index('--')+1])
bpy.ops.import_scene.gltf(filepath=str(src.resolve()))
bpy.context.view_layer.update()
moving = Mesh()
fixed = Mesh()
pivot = Vector((21.529, 12.213, 19.58))
angle = Matrix.Rotation(radians(11.95), 3, 'Z')
light = Vector((-.45, -.53, .73)).normalized()
key = Vector((.24,-.64,.78)).normalized()

for ob in bpy.context.selected_objects:
    if ob.type != 'MESH': continue
    name=ob.data.name
    if not name.startswith(('arm_msh_', 'needle_msh_', 'needle_system_', 'turner_msh_', 'rest_msh1_')):
        continue
    is_fixed = name.startswith(('rest_', 'turner_'))
    target = fixed if is_fixed else moving
    colour = ('F29551' if 'needle_system' in name else
              '3F424A' if 'phongE4' in name else 'E7C599' if 'arm_msh' in name else 'C3CBD3')
    ob.data.calc_loop_triangles()
    mat = ob.matrix_world
    nm = mat.to_3x3().inverted().transposed()
    for tri in ob.data.loop_triangles:
        verts = []
        colors = []
        for index in tri.vertices:
            v = ob.data.vertices[index]
            position = (mat @ v.co - pivot) * (.420 / 64)
            n = (nm @ v.normal).normalized()
            if not is_fixed:
                position = angle @ position
                n = angle @ n
                position.z -= .081 * max(0., -position.y)
            verts.append((position.x, position.z, -position.y))
            brightness=.53+.48*max(0,n.dot(light))+.31*max(0,n.z)+.53*max(0,n.dot(key))**12
            colors.append(rgb(colour,brightness))
        if mat.to_3x3().determinant()<0:
            verts.reverse()
            colors.reverse()
        target.face(verts,colour,colors)
assert 1500 < len(moving.idx)//3 < 1800 and len(fixed.idx)//3 > 1000
moving.save('mk2_arm')
fixed.save('mk2_pivot')
