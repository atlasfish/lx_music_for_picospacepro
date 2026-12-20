package cn.toside.music.mobile.xr

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Vector3
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * One shared vertex stream, updated only when the inspected album changes.
 * All nodes are attached before the deck is shown. Never rebuild the native
 * scene graph from a model completion callback. The original flat quad is
 * the only visible front for every other record.
 */
internal class CoverReliefFace(private val pacer: MeshUploadPacer) {
    companion object {
        const val SIZE=.194f
        const val FRONT=.005f
        private const val N=DepthRelief.SIDE
        private const val TRIANGLES=(N-1)*(N-1)*2
        private const val STRIDE=8 // xyz, normal and uv
    }

    private val points=FloatArray(N*N*STRIDE)
    private val faces=ArrayList<Entity>()
    private lateinit var mesh: MeshResource
    private var selected: Entity?=null
    private var hidden: Entity?=null
    private var elapsed=0f
    private val vertices=object : RawMeshBufferWriter {
        override fun write(buffer: ByteBuffer): Boolean {
            if (buffer.remaining()!=points.size*4) return false
            buffer.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().put(points)
            buffer.position(buffer.limit())
            return true
        }
    }

    fun build(own: (MeshResource)->MeshResource) {
        val descriptor=RawMeshDescriptorBuilder().use { b ->
            // PICO's textured unlit shader also samples vertex tint. Supply
            // opaque white explicitly so it never reads an undefined colour.
            b.streamLayout(RawMeshStreamLayout(0,0,STRIDE*4))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION,MeshVertexAttributeType.FLOAT3,false,0,0))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.NORMAL,MeshVertexAttributeType.FLOAT3,false,12,0))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0,MeshVertexAttributeType.FLOAT2,false,24,0))
                .streamLayout(RawMeshStreamLayout(1,0,4))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR,MeshVertexAttributeType.UBYTE4,true,0,1))
                .vertexCount(N*N).indexCount(TRIANGLES*3).indexType(MeshIndexSizeType.UNSIGNED_INT)
                .boundingBox(BoundingBox(Vector3(0f),Vector3(SIZE*.5f,SIZE*.5f,DepthRelief.HEIGHT+.0001f)))
                .isDynamic(true)
                .addSubMesh(0,TRIANGLES*3,0,"jacket-focus",PrimitiveType.TRIANGLES).build()
        }
        descriptor.use { RawMesh.create(it) }.use { raw ->
            for (i in 0 until N*N) {
                val base=STRIDE*i
                val u=(i%N).toFloat()/(N-1)
                val v=(i/N).toFloat()/(N-1)
                points[base]=(u-.5f)*SIZE
                points[base+1]=(v-.5f)*SIZE
                points[base+5]=1f
                points[base+6]=u
                points[base+7]=v
            }
            check(raw.populateVertexBuffer(0,vertices))
            check(raw.populateVertexBuffer(1,object: RawMeshBufferWriter {
                override fun write(buffer: ByteBuffer): Boolean {
                    if (buffer.remaining()!=N*N*4) return false
                    repeat(N*N) { buffer.putInt(-1) }
                    return true
                }
            }))
            check(raw.populateIndicesBuffer(object: RawMeshBufferWriter {
                override fun write(buffer: ByteBuffer): Boolean {
                    if (buffer.remaining()!=TRIANGLES*12) return false
                    buffer.order(ByteOrder.LITTLE_ENDIAN)
                    for (y in 0 until N-1) for (x in 0 until N-1) {
                        val a=y*N+x
                        buffer.putInt(a).putInt(a+1).putInt(a+N)
                        buffer.putInt(a+N).putInt(a+1).putInt(a+N+1)
                    }
                    return true
                }
            }))
            mesh=own(MeshResource.createWithRawMesh(raw,"jacket-focus"))
        }
    }

    fun attach(parent: Entity, art: UnlitMaterial) {
        val node=ModelEntity(mesh,art).place(0f,0f,FRONT)
        node.enabled=false
        check(parent.addChild(node))
        faces.add(node)
    }

    fun show(index: Int, flat: Entity, heights: FloatArray) {
        require(heights.size==N*N && heights.all { it in 0f..DepthRelief.HEIGHT })
        val node=faces[index]
        check(node.valid && flat.valid && mesh.valid)
        // UV zero is at the lower left. Model rows start at the top.
        for (y in 0 until N) for (x in 0 until N) points[STRIDE*(y*N+x)+2]=heights[(N-1-y)*N+x]
        val before=System.nanoTime()
        val ok=mesh.updateRawMeshVertexBuffer(0,vertices)
        val after=System.nanoTime()
        pacer.submitted(after,after-before)
        check(ok)
        elapsed=0f
        selected=node
        hidden=flat
        node.pose.scaleVector=Vector3(1f,1f,.001f)
        node.enabled=true
        flat.enabled=false
    }

    fun reveal(dt: Float) {
        val face=selected ?: return
        if (elapsed>=.22f || !face.valid) return
        elapsed+=dt
        val u=(elapsed/.22f).coerceIn(.001f,1f)
        face.pose.scaleVector=Vector3(1f,1f,u*u*(3f-2f*u))
    }

    fun hide() {
        releaseSpatial("restore original cover") { hidden?.takeIf { it.valid }?.enabled=true }
        releaseSpatial("hide raised cover") { selected?.takeIf { it.valid }?.enabled=false }
        selected=null
        hidden=null
    }
}
