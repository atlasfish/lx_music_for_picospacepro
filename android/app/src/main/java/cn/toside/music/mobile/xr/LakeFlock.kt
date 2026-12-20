package cn.toside.music.mobile.xr

import android.content.Context
import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Vector3
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One opaque batch. Only the lake includes a virtual image below the
 * surface, so transparent water can shade the reflection in depth order. */
internal class LakeFlock(ctx: Context, private val coastal: Boolean = false) : SpatialModels(ctx) {
    override val pacing = MeshUploadPacer()
    private val flight = GullFlight(coastal)
    private lateinit var mesh: MeshResource
    private val positions = Stream(flight.vertices)
    private val interval = if (coastal) 1f / 20f else 1f / 30f
    private var next = interval
    private var active = false

    private class Stream(val data: IntArray) : RawMeshBufferWriter {
        override fun write(buffer: ByteBuffer): Boolean {
            if (buffer.remaining() != data.size * 4) return false
            buffer.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(data)
            buffer.position(buffer.limit())
            return true
        }
    }

    fun build() {
        val count = flight.indices.size
        val bounds = if (coastal) BoundingBox(Vector3(-2.1f,3.34f,-24.5f),Vector3(19f,2.5f,4.5f))
            else BoundingBox(Vector3(0f,-1.121f,0f),Vector3(36f,16f,36f))
        val descriptor = RawMeshDescriptorBuilder().use { b ->
            b.streamLayout(RawMeshStreamLayout(0,0,16))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION,MeshVertexAttributeType.FLOAT3,false,0,0))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR,MeshVertexAttributeType.UBYTE4,true,12,0))
                .vertexCount(flight.vertices.size/4).indexCount(count).indexType(MeshIndexSizeType.UNSIGNED_INT)
                .boundingBox(bounds)
                .isDynamic(true)
                .addSubMesh(0,count,0,"gulls",PrimitiveType.TRIANGLES).build()
        }
        descriptor.use { RawMesh.create(it) }.use {
            check(it.populateVertexBuffer(0,positions))
            check(it.populateIndicesBuffer(Stream(flight.indices)))
            mesh = ownStream(MeshResource.createWithRawMesh(it,"gulls"))
        }
        root.addChild(ModelEntity(mesh,ink(0xffffff)))
        active = true
    }

    fun fly(time: Float) {
        if (!active || closed || time < next) return
        // Carry fractional intervals across 72/90 Hz frames. Never catch up
        // by submitting two samples after a slow render or resumed session.
        next = maxOf(next + interval, time + 1f / 90f)
        if (pacing.reuse(System.nanoTime())) return
        flight.step(time)
        val start = System.nanoTime()
        active = try {
            mesh.updateRawMeshVertexBuffer(0,positions)
        } catch (e: Exception) {
            Log.w("LXStage","Gull mesh no longer writable",e)
            false
        }
        val finish = System.nanoTime()
        pacing.submitted(finish,finish-start)
        if (!active) releaseSpatial("hide stalled gulls") {
            if (root.valid) root.enabled = false
        }
    }
}
