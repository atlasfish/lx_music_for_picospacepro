package cn.toside.music.mobile.xr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Project the actual trackside profile onto the baked, curved cabin mesh.
 * Slot 0 never changes. Only a packed RGBA colour stream is updated, with no
 * shadow maps, re-meshing, transparent overlays or per-vertex ray queries. */
internal class CabinSun(context: Context): SpatialModels(context) {
    /** Only the dynamic colour stream survives upload. The two ByteBuffer
     * slices below otherwise keep the whole rail file alive for each mesh. */
    private class Upload(val name: String,raw: ByteArray) {
        val vertexCount: Int
        val indices: Int
        val albedo: Bitmap?
        val points: ByteBuffer
        val triangles: ByteBuffer
        val stream: Stream

        init {
            val src=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            check(src.int==0x3152584c)
            vertexCount=src.int
            indices=src.int
            val mappings=src.int
            val jpeg=src.int
            require(vertexCount in 1..500000 && indices in 3..2000000 && indices%3==0)
            require(mappings in 1..vertexCount && jpeg>=0)
            require(src.remaining()==vertexCount*40+indices*4+mappings*256+jpeg)
            fun block(n: Int): ByteBuffer {
                val part=src.slice().order(ByteOrder.LITTLE_ENDIAN)
                part.limit(n)
                src.position(src.position()+n)
                return part
            }
            points=block(vertexCount*32)
            triangles=block(indices*4)
            val guides=block(vertexCount*8).asIntBuffer()
            val phase=IntArray(vertexCount)
            val offsets=IntArray(vertexCount)
            for(i in 0 until vertexCount) {
                phase[i]=guides.get()
                offsets[i]=guides.get()
            }
            val palette=IntArray(mappings*64)
            block(mappings*256).asIntBuffer().get(palette)
            stream=Stream(name,phase,offsets,palette)
            albedo=if(jpeg==0) null else checkNotNull(BitmapFactory.decodeByteArray(raw,src.position(),jpeg))
        }

        fun build(): MeshResource {
            val box=BoundingBox(Vector3(0f),Vector3(7.6f,1.3f,1.8f))
            val descriptor=RawMeshDescriptorBuilder().use { b ->
                b.streamLayout(RawMeshStreamLayout(0,0,32))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION,MeshVertexAttributeType.FLOAT3,false,0,0))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.NORMAL,MeshVertexAttributeType.FLOAT3,false,12,0))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0,MeshVertexAttributeType.FLOAT2,false,24,0))
                    .streamLayout(RawMeshStreamLayout(1,0,4))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR,MeshVertexAttributeType.UBYTE4,true,0,1))
                    .vertexCount(vertexCount).indexCount(indices).indexType(MeshIndexSizeType.UNSIGNED_INT)
                    .boundingBox(box).isDynamic(true)
                    .addSubMesh(0,indices,0,name,PrimitiveType.TRIANGLES)
                    .build()
            }
            val data=descriptor.use { RawMesh.create(it) }
            return data.use {
                check(it.populateVertexBuffer(0,Copy(points)))
                check(it.populateVertexBuffer(1,stream))
                check(it.populateIndicesBuffer(Copy(triangles)))
                MeshResource.createWithRawMesh(it,name)
            }
        }
    }

    private class Stream(val name: String,private val phase: IntArray,
                         private val offsets: IntArray,private val palette: IntArray) : RawMeshBufferWriter {
        private val rgba=IntArray(phase.size)
        lateinit var mesh: MeshResource
        var usable=true

        fun sample(profile: ByteArray,distance: Int) {
            for (v in rgba.indices) {
                val slot=(phase[v]-distance) and 16383
                rgba[v]=palette[offsets[v]+profile[slot].toInt()]
            }
        }

        override fun write(buffer: ByteBuffer): Boolean {
            if(buffer.remaining()!=rgba.size*4) return false
            buffer.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(rgba)
            buffer.position(buffer.limit())
            return true
        }
    }

    private class Copy(val data: ByteBuffer): RawMeshBufferWriter {
        override fun write(buffer: ByteBuffer): Boolean {
            if (buffer.remaining()!=data.limit()) return false
            data.rewind()
            buffer.put(data)
            return true
        }
    }

    private lateinit var profile: ByteArray
    private val streams=ArrayList<Stream>()
    override val pacing=MeshUploadPacer(maxHz=45)
    private var cursor=-1
    private var samples=0
    private var nanos=0L
    private var uploads=0L
    private var peakUpload=0L
    private var overBudget=0
    private var reused=0

    suspend fun build(cabin: Entity) {
        profile=context.assets.open("space/visibility.lut").use { it.readBytes() }
        check(profile.size==16384)
        for (name in listOf("seat","maple","local_line")) {
            val upload=withContext(Dispatchers.IO) {
                Upload(name,context.assets.open("space/$name.rail").use { it.readBytes() })
                    .also { it.stream.sample(profile,0) }
            }
            if (closed) throw CancellationException("Carriage closed during upload")
            check(cabin.valid) { "Carriage entity unavailable" }
            val s=upload.stream
            s.mesh=ownStream(upload.build())
            val image=upload.albedo?.let {
                own(TextureResource.create(it,TextureCreateOption().apply { colorSpace=TextureColorSpace.RAW }))
            }
            val mat=ink(0xffffff)
            if (image!=null) mat.setBaseColorTexture(image)
            root.addChild(ModelEntity(s.mesh,mat))
            streams.add(s)
            Listening.log("sun mesh $name verts=${upload.vertexCount} dynamic=${s.mesh.isDynamic()}")
        }
        cabin.addChild(root)
    }

    fun sample(travel: Float): Float {
        val index=(travel*(16384f/72f)).roundToInt() and 16383
        // Window glints and the track always use the current distance. Keep
        // the three larger colour streams on a shared, bounded cadence.
        val transmission=profile[(261-index) and 16383]/63f
        if (index!=cursor) {
            val then=System.nanoTime()
            if (pacing.reuse(then)) {
                reused++
                return transmission
            }
            cursor=index
            for(s in streams) if(s.usable) s.sample(profile,index)
            val ready=System.nanoTime()
            for(s in streams) {
                if(!s.usable) continue
                try {
                    if(!s.mesh.updateRawMeshVertexBuffer(1,s)) {
                        s.usable=false
                        Log.w("LXStage","Colour stream rejected for ${s.name}")
                    }
                } catch(e: Exception) {
                    s.usable=false
                    Log.w("LXStage","Using baked illumination for ${s.name}",e)
                }
            }
            val finish=System.nanoTime()
            val upload=finish-ready
            pacing.submitted(finish,upload)
            nanos+=finish-then
            uploads+=upload
            peakUpload=maxOf(peakUpload,upload)
            if(upload>MeshUploadPacer.budgetNanos) overBudget++
            if (++samples>=120) {
                Listening.log("sunlight travel=$travel colour-us=${nanos/samples/1000L} " +
                    "sample-us=${(nanos-uploads)/samples/1000L} upload-us=${uploads/samples/1000L} " +
                    "peak-upload-us=${peakUpload/1000L} over11ms=$overBudget reused=$reused")
                samples=0
                nanos=0L
                uploads=0L
                peakUpload=0L
                overBudget=0
                reused=0
            }
        }
        return transmission
    }
}
