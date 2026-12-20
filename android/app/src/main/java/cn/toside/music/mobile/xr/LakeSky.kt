package cn.toside.music.mobile.xr

import android.content.Context
import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.EulerAngles
import kotlinx.coroutines.CancellationException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlin.math.sin

/** The upper sky and its moving reflection share one texture and draw.
 * Stream zero holds the immutable sphere. Only UVs are written at runtime. */
internal class LakeSky(ctx: Context): SpatialModels(ctx) {
    override val pacing=MeshUploadPacer(maxHz=20)
    private val transform=root.pose
    private lateinit var wind: ReflectionWind
    private lateinit var coordinates: RawMeshBufferWriter
    private var surface: MeshResource?=null

    suspend fun build() { sky(true) }

    override fun skyMesh(model: MeshModel, box: BoundingBox, name: String): MeshResource {
        try {
            val points=model.positions
            val normals=checkNotNull(model.normals)
            val colors=checkNotNull(model.colors)
            val uv=checkNotNull(model.uv0)
            val faces=model.triangleIndices.toIntArray()
            val data=FloatArray(2*points.size)
            for(i in uv.indices) {
                data[2*i]=uv[i].x
                data[2*i+1]=uv[i].y
            }
            wind=ReflectionWind(data,SkyShell.reflectedVertices)
            coordinates=object: RawMeshBufferWriter {
                override fun write(buffer: ByteBuffer): Boolean {
                    if(buffer.remaining()!=data.size*4) return false
                    buffer.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().put(data)
                    buffer.position(buffer.limit())
                    return true
                }
            }
            val descriptor=RawMeshDescriptorBuilder().use { b ->
                b.streamLayout(RawMeshStreamLayout(0,0,28))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION,MeshVertexAttributeType.FLOAT3,false,0,0))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.NORMAL,MeshVertexAttributeType.FLOAT3,false,12,0))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR,MeshVertexAttributeType.UBYTE4,true,24,0))
                    .streamLayout(RawMeshStreamLayout(1,0,8))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0,MeshVertexAttributeType.FLOAT2,false,0,1))
                    .vertexCount(points.size).indexCount(faces.size).indexType(MeshIndexSizeType.UNSIGNED_INT)
                    .boundingBox(box).isDynamic(true)
                    .addSubMesh(0,faces.size,0,name,PrimitiveType.TRIANGLES).build()
            }
            val raw=descriptor.use { RawMesh.create(it) }
            val mesh=raw.use {
                check(it.populateVertexBuffer(0,object: RawMeshBufferWriter {
                    override fun write(buffer: ByteBuffer): Boolean {
                        if(buffer.remaining()!=28*points.size) return false
                        buffer.order(ByteOrder.LITTLE_ENDIAN)
                        for(i in points.indices) {
                            val p=points[i]
                            val n=normals[i]
                            val c=colors[i]
                            buffer.putFloat(p.x).putFloat(p.y).putFloat(p.z)
                            buffer.putFloat(n.x).putFloat(n.y).putFloat(n.z)
                            buffer.put((255*c.red).roundToInt().toByte())
                            buffer.put((255*c.green).roundToInt().toByte())
                            buffer.put((255*c.blue).roundToInt().toByte()).put((-1).toByte())
                        }
                        return true
                    }
                }))
                check(it.populateVertexBuffer(1,coordinates))
                check(it.populateIndicesBuffer(object: RawMeshBufferWriter {
                    override fun write(buffer: ByteBuffer): Boolean {
                        if(buffer.remaining()!=4*faces.size) return false
                        buffer.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(faces)
                        buffer.position(buffer.limit())
                        return true
                    }
                }))
                ownStream(MeshResource.createWithRawMesh(it,name))
            }
            surface=mesh
            Listening.log("reflection active vertices=${points.size} bytes=${data.size*4}")
            return mesh
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            Log.w("LXStage","Using fixed cloud reflection",e)
            return super.skyMesh(model,box,name)
        }
    }

    fun drift(time: Float,mid: Float) {
        transform.eulerAngles=EulerAngles(0f,(time*.058f+.32f*sin(time*.046f))%360f,0f)
        val mesh=surface ?: return
        if(closed || pacing.reuse(System.nanoTime())) return
        wind.step(time,mid)
        val start=System.nanoTime()
        try {
            check(mesh.updateRawMeshVertexBuffer(1,coordinates))
        } catch (e: Exception) {
            surface=null
            Log.w("LXStage","Retaining last cloud reflection",e)
        }
        val end=System.nanoTime()
        pacing.submitted(end,end-start)
    }
}
