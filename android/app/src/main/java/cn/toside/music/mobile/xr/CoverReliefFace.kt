package cn.toside.music.mobile.xr

import android.graphics.Bitmap
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Vector3
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One fixed topology. Only settled focus changes can update its vertices. */
private class CoverGrid(private val pacer: MeshUploadPacer, private val n: Int, private val name: String) {
    companion object {
        private const val SIZE=CoverSpace.SIZE
        private const val STRIDE=8 // xyz, normal and uv
    }

    private val triangles=(n-1)*(n-1)*2
    private val points=FloatArray(n*n*STRIDE)
    lateinit var mesh: MeshResource
        private set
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
                .vertexCount(n*n).indexCount(triangles*3).indexType(MeshIndexSizeType.UNSIGNED_INT)
                .boundingBox(BoundingBox(Vector3(0f),Vector3(SIZE*.5f,SIZE*.5f,CoverSpace.PEAK+.0001f)))
                .isDynamic(true)
                .addSubMesh(0,triangles*3,0,name,PrimitiveType.TRIANGLES).build()
        }
        descriptor.use { RawMesh.create(it) }.use { raw ->
            for (i in 0 until n*n) {
                val base=STRIDE*i
                val u=(i%n).toFloat()/(n-1)
                val v=(i/n).toFloat()/(n-1)
                points[base]=(u-.5f)*SIZE
                points[base+1]=(v-.5f)*SIZE
                points[base+5]=1f
                points[base+6]=u
                points[base+7]=v
            }
            check(raw.populateVertexBuffer(0,vertices))
            check(raw.populateVertexBuffer(1,object: RawMeshBufferWriter {
                override fun write(buffer: ByteBuffer): Boolean {
                    if (buffer.remaining()!=n*n*4) return false
                    repeat(n*n) { buffer.putInt(-1) }
                    return true
                }
            }))
            check(raw.populateIndicesBuffer(object: RawMeshBufferWriter {
                override fun write(buffer: ByteBuffer): Boolean {
                    if (buffer.remaining()!=triangles*12) return false
                    buffer.order(ByteOrder.LITTLE_ENDIAN)
                    for (y in 0 until n-1) for (x in 0 until n-1) {
                        val a=y*n+x
                        buffer.putInt(a).putInt(a+1).putInt(a+n)
                        buffer.putInt(a+n).putInt(a+1).putInt(a+n+1)
                    }
                    return true
                }
            }))
            mesh=own(MeshResource.createWithRawMesh(raw,name))
        }
    }

    fun upload(heights: FloatArray, gain: Float=1f, perspective: Float=0f) {
        require(heights.size==n*n && heights.all { it in 0f..CoverSpace.PEAK })
        check(mesh.valid)
        // Inverse project around a 1 m reference view to keep the two
        // silhouettes registered head-on. Stereo is the runtime's own.
        for (y in 0 until n) for (x in 0 until n) {
            val z=heights[(n-1-y)*n+x]*gain
            val base=STRIDE*(y*n+x)
            val span=SIZE*(1f-z*perspective)
            points[base]=(points[base+6]-.5f)*span
            points[base+1]=(points[base+7]-.5f)*span
            points[base+2]=z
        }
        val before=System.nanoTime()
        val ok=mesh.updateRawMeshVertexBuffer(0,vertices)
        val after=System.nanoTime()
        pacer.submitted(after,after-before)
        check(ok)
    }
}

/** The original relief uses its jacket's material. All enhanced covers share
 * one pair of nodes at the settled inspection pose. No scene graph changes
 * or resource creation from an inference completion callback. */
internal class CoverReliefFace(
    private val pacer: MeshUploadPacer,
    private val bind: suspend (UnlitMaterial,Bitmap)->Unit
) {
    private val soft=CoverGrid(pacer,DepthRelief.SIDE,"jacket-focus")
    private val rear=CoverGrid(pacer,CoverLayers.SIDE,"jacket-back")
    private val subject=CoverGrid(pacer,CoverLayers.SIDE,"jacket-subject")
    private val faces=ArrayList<Entity>()
    private lateinit var stage: Entity
    private lateinit var cutout: Entity
    private lateinit var rearInk: UnlitMaterial
    private lateinit var frontInk: UnlitMaterial
    var supportsLayers=false
        private set
    private var loaded: CoverLayers?=null
    private var textured: CoverLayers?=null
    private var loadedGain=0f
    private var selected: Entity?=null
    private var hidden: Entity?=null
    private var target: Entity?=null
    private var elapsed=0f
    private var scale=1f

    fun build(own: (MeshResource)->MeshResource) = soft.build(own)

    fun buildLayers(host: Entity, back: UnlitMaterial, front: UnlitMaterial, own: (MeshResource)->MeshResource) {
        stage=host
        stage.enabled=false
        rearInk=back
        frontInk=front
        rear.build(own)
        subject.build(own)
        check(stage.addChild(ModelEntity(rear.mesh,rearInk)))
        cutout=ModelEntity(subject.mesh,frontInk)
        check(stage.addChild(cutout))
        supportsLayers=true
    }

    fun attach(parent: Entity, art: UnlitMaterial) {
        val node=ModelEntity(soft.mesh,art).place(0f,0f,CoverSpace.FRONT)
        node.enabled=false
        check(parent.addChild(node))
        faces.add(node)
    }

    fun show(index: Int, flat: Entity, heights: FloatArray) {
        soft.upload(heights)
        scale=1f
        start(faces[index],flat)
    }

    // Both materials remain hidden while their textures change. The scene
    // update does not allocate textures or wait for either upload.
    suspend fun prepare(art: EnhancedArt) {
        if (textured===art.geometry) return
        check(supportsLayers && selected==null)
        textured=null
        bind(rearInk,art.back)
        if (art.subject!=null) bind(frontInk,art.subject)
        textured=art.geometry
    }

    fun showLayers(flat: Entity, hit: Entity, at: JacketPose, art: EnhancedArt) {
        val height=CoverSpace.limit(at)
        check(supportsLayers && height>0f && hit.valid && stage.valid && cutout.valid)
        val gain=height/CoverSpace.PEAK
        val shape=art.geometry
        check(textured===shape)
        if (loaded!==shape || loadedGain!=gain) {
            loaded=null
            rear.upload(shape.back,gain,at.scale)
            if (art.subject!=null) {
                subject.upload(checkNotNull(shape.subject),gain,at.scale)
            }
            cutout.enabled=art.subject!=null
            loaded=shape
            loadedGain=gain
        }
        scale=at.scale
        stage.pose.position=Vector3(at.point.x,at.point.y,at.point.z+CoverSpace.FRONT*scale)
        target=hit
        hit.pose.position=Vector3(0f,0f,CoverSpace.hitOffset(height))
        hit.pose.scaleVector=Vector3(1f,1f,CoverSpace.hitScale(height))
        start(stage,flat)
    }

    private fun start(node: Entity, flat: Entity) {
        check(node.valid && flat.valid)
        elapsed=0f
        selected=node
        hidden=flat
        node.pose.scaleVector=Vector3(scale,scale,scale*.04f)
        node.enabled=true
        flat.enabled=false
    }

    fun reveal(dt: Float) {
        val face=selected ?: return
        val duration=if (target!=null) .32f else .22f
        if (elapsed>=duration || !face.valid) return
        elapsed+=dt
        val u=(elapsed/duration).coerceIn(0f,1f)
        face.pose.scaleVector=Vector3(scale,scale,scale*(.04f+.96f*u*u*(3f-2f*u)))
    }

    fun hide() {
        releaseSpatial("restore original cover") { hidden?.takeIf { it.valid }?.enabled=true }
        releaseSpatial("hide raised cover") { selected?.takeIf { it.valid }?.enabled=false }
        releaseSpatial("restore sleeve target") {
            target?.takeIf { it.valid }?.let {
                it.pose.position=Vector3(0f)
                it.pose.scaleVector=Vector3(1f)
            }
        }
        target=null
        selected=null
        hidden=null
    }
}
