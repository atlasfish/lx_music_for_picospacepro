package cn.toside.music.mobile.xr

import android.content.Context
import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class LakeSurface(ctx: Context, val sunset: Boolean):SpatialModels(ctx) {
    private lateinit var field: WaveField
    private lateinit var surface: MeshResource
    private var running = false
    private var count=0
    private var spent=0L
    private var calculation=0L
    private var peak=0L
    private var overBudget=0
    override val pacing=MeshUploadPacer(maxHz=30)
    private var revision=0
    private var reused=0
    private class Stream(val data: IntArray):RawMeshBufferWriter {
        override fun write(buffer: ByteBuffer): Boolean {
            if (buffer.remaining()!=data.size*4) return false
            buffer.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(data)
            buffer.position(buffer.limit())
            return true
        }
    }
    private lateinit var buffer: Stream
    suspend fun build() {
        field=withContext(Dispatchers.Default) { WaveField(sunset) }
        if(closed) return
        buffer=Stream(field.vertices)
        val vertices=field.vertices.size/4
        val indices=field.triangles.size
        val descriptor=RawMeshDescriptorBuilder().use { b ->
            b.streamLayout(RawMeshStreamLayout(0,0,16))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION,MeshVertexAttributeType.FLOAT3,false,0,0))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR,MeshVertexAttributeType.UBYTE4,true,12,0))
                .vertexCount(vertices).indexCount(indices).indexType(MeshIndexSizeType.UNSIGNED_INT)
                .boundingBox(if(sunset) BoundingBox(Vector3(0f,-2f,-18f),Vector3(61f,3f,18f))
                    else BoundingBox(Vector3(0f,-1.121f,0f),Vector3(37f,.6f,37f)))
                .isDynamic(true)
                .addSubMesh(0,indices,0,"water",PrimitiveType.TRIANGLES).build()
        }
        descriptor.use { RawMesh.create(it) }.use {
            check(it.populateVertexBuffer(0,buffer))
            check(it.populateIndicesBuffer(Stream(field.triangles)))
            surface=ownStream(MeshResource.createWithRawMesh(it,"lake"))
        }
        val mat=own(UnlitMaterial.create(BlendingMode.TRANSPARENT)).apply {
            setBaseColor(linearColor(0xffffff))
            setDepthWrite(false)
            setCullingMode(MaterialCullingMode.NONE)
        }
        root.addChild(ModelEntity(surface,mat))
        running=true
        Listening.log("lake active sunset=$sunset vertices=$vertices")
    }

    fun flow(t: Float,rhythm: RhythmDrive) {
        if(!running || closed) return
        val start=System.nanoTime()
        // Keep impact and reset events on the frame that received them.
        // Between samples the renderer keeps the previous surface.
        if(pacing.reuse(start,rhythm.kick || rhythm.revision!=revision)) {
            reused++
            return
        }
        revision=rhythm.revision
        field.step(t,rhythm)
        val upload=System.nanoTime()
        calculation+=upload-start
        // Keep the last successful mesh and all other scene effects if a
        // device rejects a dynamic update during a surface transition.
        running=try {
            surface.updateRawMeshVertexBuffer(0,buffer)
        } catch (e: Exception) {
            Log.w("LXStage","Water update failed, retaining previous mesh",e)
            false
        }
        val finish=System.nanoTime()
        pacing.submitted(finish,finish-upload)
        val elapsed=finish-start
        spent+=elapsed
        peak=maxOf(peak,elapsed)
        if(elapsed>MeshUploadPacer.budgetNanos) overBudget++
        if (++count>=240 || !running) {
            Listening.log("lake active=$running wave-us=${spent/count/1000L} calculation-us=${calculation/count/1000L} " +
                "upload-us=${(spent-calculation)/count/1000L} peak-us=${peak/1000L} over11ms=$overBudget reused=$reused")
            count=0
            spent=0L
            calculation=0L
            peak=0L
            overBudget=0
            reused=0
        }
    }
}
