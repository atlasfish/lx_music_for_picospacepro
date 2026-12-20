package cn.toside.music.mobile.xr

import android.content.Context
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** A single batch of tiny, feathered stars. Only their opacity follows treble.
 * They leave the tunnel, its dark centre and the lyrics legible. */
internal class StarGlints(ctx: Context) : SpatialModels(ctx) {
    private lateinit var light: UnlitMaterial
    private var last = -1

    fun build() {
        val random = Random(3402)
        val count = 168
        val positions = ArrayList<Vector3>(count*9)
        val colors = ArrayList<Color4>(count*9)
        val indices = ArrayList<Int>(count*24)
        repeat(count) { i ->
            val a = random.nextFloat() * 6.28318f
            // Keep the densest cluster around the lyrics. Use the same batch
            // for the wake and the peripheral sky, with both axial cores clear.
            val angle = when (i%8) {
                0,1 -> 3.141593f - (.14f + random.nextFloat()*.85f)
                2 -> .99f + random.nextFloat()*1.16f
                else -> .13f + random.nextFloat()*.86f
            }
            val depth = 9f + random.nextFloat() * 16f
            val ca = cos(a)
            val sa = sin(a)
            val ct = cos(angle)
            val st = sin(angle)
            val x = depth*st*ca
            val y = depth*st*sa
            val z = -depth*ct
            val r = depth * (.0018f + .0036f * random.nextFloat())
            val base = positions.size
            positions.add(Vector3(x,y,z))
            val tint = if (i%3==0) Color4(1f,.47f,.74f,.92f) else Color4(.42f,.97f,1f,.96f)
            colors.add(tint)
            repeat(8) { ray ->
                val t = ray * .7853982f
                val size = if (ray%2==0) r else r * .31f
                val u = size*cos(t)
                val v = size*sin(t)
                positions.add(Vector3(x+u*ct*ca-v*sa,y+u*ct*sa+v*ca,z+u*st))
                colors.add(Color4(tint.red,tint.green,tint.blue,0f))
                indices.add(base)
                indices.add(base+1+ray)
                indices.add(base+1+(ray+1)%8)
            }
        }
        val mesh = own(MeshResource.createWithMeshModel(MeshModel(positions=positions,
            triangleIndices=indices,normals=List(positions.size) { Vector3(0f,0f,1f) },colors=colors),
            BoundingBox(Vector3(0f,0f,0f),Vector3(26f,26f,26f)),"star-glints"))
        light = own(UnlitMaterial.create(BlendingMode.TRANSPARENT)).apply {
            setBaseColor(Color4(1f,1f,1f,1f))
            setDepthWrite(false)
            setCullingMode(MaterialCullingMode.NONE)
        }
        root.addChild(ModelEntity(mesh,light))
        show(0f)
    }

    fun show(amount: Float) {
        val level=(amount*64f).roundToInt()
        if (level==last) return
        last=level
        light.setOpacity(.12f+.85f*level/64f)
    }
}
