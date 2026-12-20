package cn.toside.music.mobile.xr

import android.content.Context
import androidx.compose.runtime.withFrameNanos
import com.pico.spatial.core.ecs.AnchorEntity
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import kotlin.math.*

/** A small, texture-free horizon covers the gap between two full worlds.
 * The near veil fades out the frozen view. Once opaque, only the far shell
 * remains, behind the portal, so its contents are never drawn twice. */
internal class StageBackdrop(ctx: Context, val from: Scene) : SpatialModels(ctx) {
    private lateinit var near: ModelEntity
    private lateinit var far: ModelEntity
    private lateinit var veil: UnlitMaterial

    fun build() {
        val horizon=when(from) {
            Scene.TRAIN -> 0x795248
            Scene.HYPER -> 0x383570
            Scene.RAIN -> 0x48647c
        }
        val levels=floatArrayOf(-1f,-.62f,-.22f,-.025f,.055f,.31f,.68f,1f)
        val tints=intArrayOf(0x080d1a,0x11192b,0x222f47,horizon,0x374662,0x22314d,0x111a32,0x0a1123)
        val xyz=ArrayList<Vector3>()
        val colors=ArrayList<Color4>()
        val indices=ArrayList<Int>()
        val sides=24
        for ((j,y) in levels.withIndex()) {
            val r=sqrt(1f-y*y)
            val color=linearColor(tints[j])
            for(i in 0 until sides) {
                val a=(i*2.0*PI/sides).toFloat()
                xyz.add(Vector3(r*cos(a),y,r*sin(a)))
                colors.add(color)
                if(j==0) continue
                val p=(j-1)*sides+i
                val q=(j-1)*sides+(i+1)%sides
                if(j>1) { indices.add(p); indices.add(q); indices.add(p+sides) }
                if(j<levels.lastIndex) { indices.add(q); indices.add(q+sides); indices.add(p+sides) }
            }
        }
        val mesh=own(MeshResource.createWithMeshModel(MeshModel(positions=xyz,triangleIndices=indices,
            normals=xyz.map { Vector3(-it.x,-it.y,-it.z) },colors=colors),
            BoundingBox(Vector3(0f),Vector3(1f)),"horizon"))
        veil=own(UnlitMaterial.create(BlendingMode.TRANSPARENT)).apply {
            setBaseColor(linearColor(0xffffff))
            setDepthWrite(false)
            setCullingMode(MaterialCullingMode.NONE)
            setOpacity(0f)
        }
        near=ModelEntity(mesh,veil)
        near.pose.scaleVector=Vector3(.38f)
        far=ModelEntity(mesh,ink(0xffffff))
        far.pose.scaleVector=Vector3(58f)
        far.enabled=false
        root.addChild(near)
        root.addChild(far)
    }

    suspend fun cover(camera: AnchorEntity?, previous: StageEye?, checkView: suspend () -> Unit) {
        val base=previous ?: StageEye.fallback
        val fallback=Vector3(base.x,base.y,base.z)
        val zero=Vector3(0f)
        val first=withFrameNanos { it }
        var t=0f
        while(t<1f) {
            val now=withFrameNanos { it }
            checkView()
            val eye=runCatching { camera?.convertPositionTo(zero,null) }.getOrNull()
            root.pose.position=if(eye!=null && StageEye(eye.x,eye.y,eye.z,0f).usable() &&
                (base.y<=.35f || eye.y>.35f)) eye else fallback
            t=((now-first)*1e-9f/.235f).coerceIn(0f,1f)
            veil.setOpacity(t*t*(3f-2f*t))
        }
        // Cross a renderer frame before hiding the last complete scene.
        far.enabled=true
        withFrameNanos { }
        checkView()
        near.enabled=false
    }
}
