package cn.toside.music.mobile.xr

import android.content.Context
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import kotlin.math.*
import kotlin.random.Random

/** Shared panes, virtual rail reflections and the distant solar halo. The
 * head moves relative to the reflected objects without a second camera. */
internal class WindowLight(ctx: Context) : SpatialModels(ctx) {
    private class Batch {
        val positions=ArrayList<Vector3>()
        val colors=ArrayList<Color4>()
        val indices=ArrayList<Int>()

        private fun point(x: Float,y: Float,z: Float,color: Color4,a: Float) {
            positions.add(Vector3(x,y,z))
            colors.add(Color4(color.red,color.green,color.blue,a))
        }
        private fun tri(i: Int,j: Int,k: Int) {
            indices.add(i); indices.add(j); indices.add(k)
        }
        fun glow(x: Float,y: Float,z: Float,w: Float,h: Float,c: Color4,a: Float,rays: Int=24) {
            val base=positions.size
            point(x,y,z,c,a)
            for(i in 0 until rays) {
                val t=i*PI.toFloat()*2f/rays
                point(x+cos(t)*w,y+sin(t)*h,z,c,0f)
                tri(base,base+i+1,base+(i+1)%rays+1)
            }
        }
        fun beam(x: Float,y: Float,z: Float,dx: Float,dy: Float,dz: Float,w: Float,c: Color4,
                 start: Float,end: Float,feather: Float=.25f) {
            val weights=floatArrayOf(0f,1f,1f,0f)
            val offsets=floatArrayOf(-1f,feather-1f,1f-feather,1f)
            val base=positions.size
            for (i in 0..3) {
                val left=x+offsets[i]*w
                point(left,y,z,c,start*weights[i])
                point(left+dx,y+dy,z+dz,c,end*weights[i])
                if(i<3) {
                    val k=base+2*i
                    tri(k,k+1,k+2);tri(k+2,k+1,k+3)
                }
            }
        }
    }

    private fun light(mode: BlendingMode) = own(UnlitMaterial.create(mode)).apply {
            setBaseColor(Color4(1f,1f,1f,1f))
            setDepthWrite(false)
            setCullingMode(MaterialCullingMode.NONE)
    }
    private fun draw(batch: Batch, name: String, shader: UnlitMaterial): Entity {
        val mesh=own(MeshResource.createWithMeshModel(MeshModel(positions=batch.positions,
            triangleIndices=batch.indices,normals=List(batch.positions.size){Vector3(0f,0f,1f)},
            colors=batch.colors),BoundingBox(Vector3(0f),when(name) {
                "solar-halo" -> Vector3(8f,7f,.1f)
                "sunlit-dust" -> Vector3(1.3f,.65f,1.85f)
                else -> Vector3(7.1f,.6f,2.2f)
            }),name))
        return ModelEntity(mesh,shader).also { root.addChild(it) }
    }

    private lateinit var sun: TransformComponent
    private lateinit var motes: TransformComponent
    private lateinit var wash: TransformComponent
    private var transmitted=1f
    private var haloLevel=-1
    private val glassLight = light(BlendingMode.TRANSPARENT)
    private val dustLight = light(BlendingMode.TRANSPARENT)
    private var glassLevel = -1
    private var dustLevel = -1
    private val cool=linearColor(0x94b6d5)
    private val pearl=linearColor(0xffefc9)
    private val amber=linearColor(0xffac50)
    private val rose=linearColor(0xff8560)
    private val flash=Color4(2.2f,1.68f,.83f,1f)

    fun build() {
        val rng=Random(371)
        val glow=Batch()
        glow.glow(0f,0f,0f,7.7f,6.9f,rose,.20f,60)
        glow.glow(0f,0f,.01f,4.8f,4.8f,amber,.24f,60)
        glow.glow(0f,0f,.02f,2.58f,2.58f,amber,.35f,60)
        glow.glow(0f,0f,.03f,1.33f,1.33f,pearl,.53f,60)
        glow.glow(0f,0f,.04f,.87f,.87f,flash,.92f,60)
        glow.glow(0f,.017f,.05f,3.5f,.072f,pearl,.22f)
        sun=draw(glow,"solar-halo",light(BlendingMode.ADD)).place(6.49f,.98f,-31.65f).pose
        val glass=Batch()
        val reflection=Batch()
        for (q in -3..3) for(side in 0..1) {
            val x=q*2.05f
            val front=side==0
            val direction=if(front) 1f else -1f
            val z=if(front) -1.047f else 1.534f
            val edge=if(front) amber else cool
            val door=abs(q)==2
            // The two sliding door panes leave a shaded gap over the seal.
            // Horizontal drift is bounded to 23 mm inside every opening.
            for (s in floatArrayOf(-1f,1f)) {
                val mid=x+s*(if(door) .475f else .434f)
                val centre=mid+.036f*sin(4.72f*q+s)
                val heat=if(front) 1f else .52f
                glass.glow(centre,.111f,z,.258f,.302f,edge,.054f*heat,16)
                glass.glow(mid,-.213f,z,.288f,.028f,edge,.105f*heat,12)
                if((q+side)%2==0 || s<0f) {
                    val band=if(front) .16f else -.12f
                    val start=centre-band*.5f
                    glass.beam(start,-.232f,z,band,.706f,0f,.054f,pearl,0f,.046f*heat,.91f)
                    glass.beam(start-.062f,-.232f,z,band,.706f,0f,.008f,pearl,.052f*heat,0f,.81f)
                }
                // The bright return stays attached to its gasket.
                reflection.beam(x+s*.8f,-.213f,z,0f,.672f,0f,.018f,edge,.084f,.022f,.93f)
                if(door) continue
                // The mirror image is as far behind the pane as the actual
                // handhold is in front. Near pillars occlude it when turning.
                val virtualZ=z-direction*.456f
                val v=x+s*(if(q==0 && front) .754f else .76f)
                reflection.beam(v,.493f,virtualZ,0f,.061f,0f,.012f,pearl,.062f,.022f)
                for (k in 0..1) reflection.beam(v,.493f,virtualZ,
                    if(k==0) -.053f else .053f,-.09f,0f,.005f,pearl,.071f,.063f)
                reflection.glow(v,.403f,virtualZ,.057f,.0054f,pearl,.1f,12)
            }
            if(!door) reflection.glow(x,.465f,z-.17f*direction,.798f,.01f,pearl,.043f,12)
        }
        draw(reflection,"interior-reflections",light(BlendingMode.TRANSPARENT)).place(.19f,-.025f,-.88f)
        wash=draw(glass,"glazing",glassLight).place(.19f,-.025f,-.88f).pose
        val sparks=Batch()
        repeat(72) {
            val x=rng.nextFloat()*2.05f-.925f
            val y=rng.nextFloat()*.93f-.39f
            val z=-1.72f+rng.nextFloat()*.71f
            val r=.0006f+.0032f*rng.nextFloat()
            sparks.glow(x,y,z,r,r,pearl,.22f+.54f*rng.nextFloat(),6)
        }
        motes=draw(sparks,"sunlit-dust",dustLight).pose
    }

    fun render(t: Float,dt: Float,rhythm: RhythmDrive,transmission: Float) {
        // A narrow pole can cross the sun in a few frames. Diffuse reflected
        // light reacts more gently than the direct shadow on the floor.
        transmitted+=(transmission-transmitted)*dt/(.104f+dt)
        val warmth=(48f*(.31f+.50f*transmitted+.19f*rhythm.mid)).roundToInt()
        if (warmth!=glassLevel) {
            glassLevel=warmth
            glassLight.setOpacity(warmth/48f)
        }
        val spark=(48f*(.12f+.47f*transmitted+.41f*rhythm.high)).roundToInt()
        if (spark!=dustLevel) {
            dustLevel=spark
            dustLight.setOpacity(spark/48f)
        }
        wash.position=Vector3(.19f+.016f*sin(.81f*t)+.007f*sin(.33f*t),-.025f,-.88f)
        motes.position=Vector3(.036f*sin(.39f*t),.047f*sin(.18f*t)+.006f*rhythm.mid,0f)
        motes.eulerAngles=EulerAngles(0f,0f,4.2f*sin(.214f*t))
        val halo=(96f*(.95f+.13f*rhythm.mid+.11f*rhythm.swell+.047f*rhythm.hit)*
            (.62f+.38f*transmitted)).roundToInt()
        if (halo!=haloLevel) {
            haloLevel=halo
            sun.scaleVector=Vector3(halo/96f)
        }
    }
}
