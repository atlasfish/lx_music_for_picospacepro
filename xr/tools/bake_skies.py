"""Blender only. Bake the emissive dome materials to 4K LATLONG maps offline.
Usage: blender -b --factory-startup --disable-autoexec --python bake_skies.py -- <HDR directory>.
The SDK supplies stereoscopic cameras. These textures only supply the far sky.
"""
import bpy,sys
from pathlib import Path
from math import radians
from hashlib import sha256
source=Path(sys.argv[sys.argv.index('--')+1]).resolve()
dest=Path(__file__).resolve().parents[1]/'build/lighting'
dest.mkdir(parents=True,exist_ok=True)
scene=bpy.context.scene
for item in list(scene.objects): bpy.data.objects.remove(item,do_unlink=True)
scene.render.engine='CYCLES'
scene.cycles.samples=2
scene.cycles.use_denoising=False
scene.render.resolution_x=4096
scene.render.resolution_y=2048
scene.render.resolution_percentage=100
scene.render.image_settings.file_format='JPEG'
scene.render.image_settings.quality=94
scene.view_settings.view_transform='AgX'
scene.view_settings.look='AgX - Medium High Contrast'
cam=bpy.data.cameras.new('Sky capture')
ob=bpy.data.objects.new('Sky capture',cam)
scene.collection.objects.link(ob)
ob.rotation_euler=(radians(90),0,0)
cam.type='PANO'
cam.panorama_type='EQUIRECTANGULAR'
scene.camera=ob
world=scene.world
world.use_nodes=True
tree=world.node_tree
tree.nodes.clear()
env=tree.nodes.new('ShaderNodeTexEnvironment')
tint=tree.nodes.new('ShaderNodeMixRGB')
tint.blend_type='MULTIPLY'
tint.inputs[0].default_value=1
sky=tree.nodes.new('ShaderNodeBackground')
out=tree.nodes.new('ShaderNodeOutputWorld')
tree.links.new(env.outputs[0],tint.inputs[1])
tree.links.new(tint.outputs[0],sky.inputs[0])
tree.links.new(sky.outputs[0],out.inputs[0])
sources=[
  ('the_sky_is_on_fire','b2f8feb373c894ff8f3c40a0edbf0356ef63bea9ee35d68a7684e34a6960f990',
   'sunset',.54,(1.68,.70,.63,1)),
  ('kloofendal_48d_partly_cloudy_puresky','3061c00a16ecae748e84fd6c44c04804f539c118bb66325db858bad87b11bf88',
   'blue',1.55,(.76,1.09,1.28,1))]
for name,checksum,target,power,light in sources:
    f=source/(name+'-4k.hdr')
    assert sha256(f.read_bytes()).hexdigest()==checksum
    env.image=bpy.data.images.load(str(f))
    sky.inputs[1].default_value=power
    tint.inputs[2].default_value=light
    scene.render.filepath=str(dest/(target+'.jpg'))
    bpy.ops.render.render(write_still=True)
