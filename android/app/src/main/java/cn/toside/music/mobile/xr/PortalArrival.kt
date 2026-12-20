package cn.toside.music.mobile.xr

import android.content.Context
import androidx.compose.runtime.withFrameNanos
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.*
import kotlin.random.Random

// CPU data only. This builder never holds a view, entity or GPU resource.
private class PortalGeometry(scene: Scene) {
    private val normal = Vector3(0f,0f,1f)
    // One continuous ellipse feeds the stereo stencil, light ribbons and
    // particles. Do not approximate the ends using rounded-rectangle corners.
    private val contour = List(WindowExpansion.segments) { i ->
        val angle = 2.0 * PI * i / WindowExpansion.segments
        Vector3(WindowExpansion.halfWidth * cos(angle).toFloat(),
            WindowExpansion.halfHeight * sin(angle).toFloat(), 0f)
    }

    private inner class Surface(vertices: Int, faces: Int) {
        val xyz=ArrayList<Vector3>(vertices)
        val triangles=ArrayList<Int>(faces*3)
        val color=ArrayList<Color4>(vertices)

        fun point(v: Vector3, c: Color4) {
            xyz.add(v)
            color.add(c)
        }
        fun triangle(a: Int,b: Int,c: Int) {
            triangles.add(a);triangles.add(b);triangles.add(c)
        }
        fun model()=MeshModel(positions=xyz,triangleIndices=triangles,normals=List(xyz.size){normal},colors=color)
    }

    private fun rim(offset: Float,width: Float,tint: Color4,strength: Float,ripple: Float,z: Float): MeshModel {
        val size=contour.size
        val surface=Surface(size*3,size*4)
        for (i in contour.indices) {
            val p=contour[i]
            val a=contour[(i+size-1)%size]
            val b=contour[(i+1)%size]
            val d=hypot(b.x-a.x,b.y-a.y)
            val nx=(b.y-a.y)/d
            val ny=(a.x-b.x)/d
            val phase=2*PI.toFloat()*i/size
            val bias=offset+ripple*(sin(7*phase)+.42f*cos(11*phase))
            val bright=strength*(.89f+.11f*cos(9*phase))
            for (k in -1..1) {
                val v=bias+k*width
                surface.point(Vector3(p.x+nx*v,p.y+ny*v,z),
                    Color4(tint.red,tint.green,tint.blue,if(k==0) bright else 0f))
            }
            val j=i*3
            val next=(i+1)%size*3
            for(k in 0..1) {
                surface.triangle(j+k,next+k,next+k+1)
                surface.triangle(j+k,next+k+1,j+k+1)
            }
        }
        return surface.model()
    }

    private fun stardust(tint: Color4): MeshModel {
        val rng=Random(712)
        val count=156
        val s=Surface(count*9,count*8)
        val clear=Color4(tint.red,tint.green,tint.blue,0f)
        repeat(count) { i ->
            val v=contour[rng.nextInt(contour.size)]
            val t=rng.nextFloat()
            val x=v.x*(1f+.26f*t*t)+.008f*rng.nextFloat()
            val y=v.y*(1f+.35f*t*t)+.008f*rng.nextFloat()
            val z=.023f+rng.nextFloat()*.057f
            val r=.0022f+.0068f*rng.nextFloat()
            val stretch=if(i%7==0) 3.3f else 1f
            val center=s.xyz.size
            s.point(Vector3(x,y,z),if(i%3==0) Color4(1f,1f,.96f,.97f) else tint)
            for (j in 0..7) {
                val a=j*PI/4
                val scale=if(j%2==0) stretch else .45f
                s.point(Vector3(x+cos(a).toFloat()*r*scale,y+sin(a).toFloat()*r*scale,z),clear)
                s.triangle(center,center+j+1,center+(j+1)%8+1)
            }
        }
        return s.model()
    }

    val trim: List<MeshModel>
    val halo: List<MeshModel>
    val sparks: MeshModel
    val disk: MeshModel

    init {
        val tint=linearColor(when(scene) {
            Scene.TRAIN -> 0xff9042
            Scene.RAIN -> 0x8beaff
            Scene.HYPER -> 0xb18bff
        })
        val white=linearColor(0xfff5dc)
        val window=Surface(contour.size+1,contour.size)
        window.point(Vector3(0f),white)
        for(i in contour.indices) {
            window.point(contour[i],white)
            window.triangle(0,i+1,(i+1)%contour.size+1)
        }
        trim=listOf(
            rim(.005f,.074f,tint,.52f,0f,.004f),
            rim(.006f,.019f,tint,.88f,0f,.007f),
            rim(0f,.005f,white,1f,0f,.01f)
        )
        halo=listOf(
            rim(.017f,.0025f,tint,.95f,.006f,.015f),
            rim(.034f,.0018f,white,.76f,.009f,.02f)
        )
        sparks=stardust(tint)
        disk=window.model()
    }
}

// An actual stereo view into the playing destination. No camera capture, no
// image of a previous frame and no change to either eye's projection matrix.
internal class PortalArrival(ctx: Context) : SpatialModels(ctx) {
    private val aperture = group()
    private val trim = group(aperture)
    private val sparks = group(aperture)
    private val halo = group(aperture)
    private var target: Entity? = null
    private lateinit var surface: ModelEntity
    private val preparation = Mutex()

    init { root.enabled=false }

    private fun upload(mesh: MeshModel,name: String): MeshResource =
        own(MeshResource.createWithMeshModel(mesh,BoundingBox(Vector3(0f),Vector3(1.1f,.9f,.25f)),name))

    private fun draw(model: MeshModel,name: String,parent: Entity) {
        val mesh=upload(model,name)
        val light=own(UnlitMaterial.create(BlendingMode.TRANSPARENT)).apply {
            setBaseColor(Color4(1f,1f,1f,1f))
            setDepthWrite(false)
            setCullingMode(MaterialCullingMode.NONE)
        }
        parent.addChild(ModelEntity(mesh,light))
    }

    private suspend fun requireActivePortal() {
        currentCoroutineContext().ensureActive()
        if (closed) throw CancellationException("Portal surface released")
    }

    suspend fun prepare(scene: Scene) = preparation.withLock {
        requireActivePortal()
        if (::surface.isInitialized) return@withLock
        val start=java.lang.System.nanoTime()
        val geometry=withContext(Dispatchers.Default) { PortalGeometry(scene) }
        val built=java.lang.System.nanoTime()
        var maxBatch=0L
        // Only the caller's composition thread may create and own resources.
        // Keep the subtree disabled until the new world is ready.
        suspend fun batch(nextFrame: Boolean=true, bind: () -> Unit) {
            if (nextFrame) withFrameNanos { }
            requireActivePortal()
            val before=java.lang.System.nanoTime()
            bind()
            maxBatch=maxOf(maxBatch,java.lang.System.nanoTime()-before)
        }
        batch(nextFrame=false) {
            draw(geometry.trim[0],"ribbon",trim)
            draw(geometry.trim[1],"ribbon",trim)
        }
        batch {
            draw(geometry.trim[2],"ribbon",trim)
            draw(geometry.halo[0],"ribbon",halo)
        }
        batch {
            draw(geometry.halo[1],"ribbon",halo)
            draw(geometry.sparks,"starlight",sparks)
        }
        batch {
            surface=ModelEntity(upload(geometry.disk,"listening-window"),own(PortalMaterial()))
            aperture.addChild(surface)
        }
        requireActivePortal()
        Listening.log("portal prepared $scene ms=${(java.lang.System.nanoTime()-start)/1_000_000L} " +
            "geometryUs=${(built-start)/1000L} peakBatchUs=${maxBatch/1000L}")
    }

    // Let the mixed surface, materials and tracking provider come online
    // together. Both the world and its stencil are bound before waiting for
    // a stable eye. The aperture stays below one pixel until placement.
    fun prime(world: Entity, prior: StageEye) {
        check(!closed && ::surface.isInitialized && target==null)
        target=world
        world.components.set(PortalWorldComponent())
        surface.components.set(PortalComponent(world,true,true,false,false))
        root.place(prior.x,prior.y,prior.z,yaw=prior.yaw)
        aperture.place(0f,0f,-1.14f)
        aperture.pose.scaleVector=Vector3(.000001f,.000001f,1f)
        root.enabled=true
        world.enabled=true
    }

    suspend fun reveal(placement: StagePlacement, eye: AnchorEntity?, from: Scene?,
                       requireCurrentView: suspend () -> Unit, showCaption: () -> Unit, onOpening: () -> Unit) {
        requireActivePortal()
        requireCurrentView()
        val scene=placement.scene
        val base=placement.eye
        val origin=Vector3(base.x,base.y,base.z)
        val yaw=base.yaw
        val frame=root.pose
        val aperturePose=aperture.pose
        val haloPose=halo.pose
        val sparkPose=sparks.pose
        val initial=EulerAngles(0f,yaw,0f).toQuat()
        frame.position=origin
        frame.quaternion=initial
        // Only the oval and its rim follow a large head movement. The
        // destination, camera and lyrics retain their world transforms.
        val zero=Vector3(0f)
        val identity=Quat.identity()
        var tracking=eye
        var adjusted=false
        fun alignWindow(t: Float) {
            val anchor=tracking ?: return
            try {
                if (!anchor.valid) return
                val center=anchor.convertPositionTo(zero,null)
                val facing=anchor.convertRotationTo(identity,null)
                // Never chase a startup placeholder or jump from floor to
                // head-relative tracking as the stereo aperture expands.
                if (!StageEye(center.x,center.y,center.z,0f).usable() ||
                    (origin.y > .35f && center.y <= .35f) || facing.length() !in .99f..1.01f) return
                val offset=center-origin
                val dot=initial.x*facing.x+initial.y*facing.y+initial.z*facing.z+initial.w*facing.w
                val weight=WindowExpansion.follow(t,dot,offset.length())
                if (weight==0f && !adjusted) return
                adjusted=weight>0f
                frame.position=origin+offset*weight
                frame.quaternion=when (weight) {
                    0f -> initial
                    1f -> facing
                    else -> Quat.slerp(initial,facing,weight)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                // On loss of tracking keep the last valid plane. A missing
                // head pose should never abort a successfully loaded scene.
                tracking=null
                android.util.Log.w("LXStage","Keeping last window pose",error)
            }
        }
        // Commit the single placement to the renderer before the oval
        // expands. Head tracking may move the rim, never the destination.
        repeat(2) {
            withFrameNanos { }
            requireActivePortal()
            requireCurrentView()
        }
        aperturePose.scaleVector=Vector3(.009f,.009f,1f)
        onOpening()
        var prior=withFrameNanos { it }
        Listening.log("portal opening $scene from=${from ?: "ROOM"}")
        val duration = if (from == null) 2.12f else 1.96f
        var t=0f
        var milestone=1
        var captions=false
        while (t<1f && !closed) {
            val now=withFrameNanos { it }
            requireCurrentView()
            if (closed) break
            // A long frame during an OS surface transition must never skip
            // straight past the opening or produce a full-field flash.
            t=(t+((now-prior)*1e-9f).coerceIn(0f,.042f)/duration).coerceAtMost(1f)
            prior=now
            alignWindow(t)
            val size=WindowExpansion.width(t)
            aperturePose.scaleVector=Vector3(size,WindowExpansion.height(t,size),1f)
            // Keep a full verse from being cropped by the small preview.
            if(!captions && size>=1.4f) {
                showCaption()
                captions=true
            }
            haloPose.scaleVector=Vector3(1.015f+.018f*sin(t*17f),1.025f+.025f*sin(t*17f),1f)
            haloPose.eulerAngles=EulerAngles(0f,0f,1.6f*sin(13f*t))
            sparkPose.scaleVector=Vector3(1f+.07f*t,1f+.14f*t,1f)
            sparkPose.eulerAngles=EulerAngles(0f,0f,4.4f*t)
            if (t*4>=milestone) Listening.log("portal step ${milestone++} size=$size from=${from ?: "ROOM"} to=$scene")
        }
        // Let both eyes draw the final overscanned portal before opening the
        // same live contents to the full stage. The camera never moves.
        withFrameNanos { }
    }

    // Releasing PortalMaterial while the full-size disk is still in the
    // render queue can expose its solid vertex colour for one frame. Switch
    // visibility and unmask the live world together, keep resources alive
    // until the renderer has seen the disabled entities.
    suspend fun finishReveal(requireCurrentView: suspend () -> Unit) {
        val world=checkNotNull(target)
        check(world.valid) { "Destination detached during reveal" }
        surface.enabled=false
        root.enabled=false
        world.components.remove(PortalWorldComponent::class.java)
        repeat(3) {
            withFrameNanos { }
            requireCurrentView()
        }
        check(world.valid && world.components[PortalWorldComponent::class.java]==null) {
            "Destination is still masked"
        }
        target=null
    }

    override fun close() {
        if (closed) return
        val world=target
        target=null
        releaseSpatial("arrival surface") {
            if (::surface.isInitialized && surface.valid) surface.enabled=false
        }
        releaseSpatial("arrival root") { if (root.valid) root.enabled=false }
        releaseSpatial("arrival portal") {
            if (world!=null && world.valid) world.components.remove(PortalWorldComponent::class.java)
        }
        super.close()
    }
}
