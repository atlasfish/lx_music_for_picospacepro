package cn.toside.music.mobile.xr

import android.content.Context
import androidx.compose.runtime.withFrameNanos
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.*

/** Real metric geometry inside each destination. The train marquee uses twelve
 * UV strips of one atlas. Cloud lettering and its reflection share a texture.
 * No per-frame text rasterization, texture writes or spatial window resizing. */
internal class StageWords(ctx: Context, private val kind: Scene) : SpatialModels(ctx) {
    private val spans=ArrayList<Entity>()
    private val glyphs=group()
    private val face=transparent()
    private val echo=transparent()
    private val tail=group()
    private val dust=group()
    private val glyphPose=glyphs.pose
    private val tailPose=tail.pose
    private val dustPose=dust.pose
    private lateinit var cometPose: TransformComponent
    private var idle=false
    private var scaleBand=-1
    private var current: Cue?=null
    private var pixels: TextureResource?=null
    private var age=0f
    private var drift=0f
    private var settled=false
    private var unveiled=false
    private var pending: Cue?=null

    private fun transparent()=own(UnlitMaterial.create(BlendingMode.TRANSPARENT)).apply {
        setBaseColor(Color4(1f,1f,1f,1f))
        setCullingMode(MaterialCullingMode.NONE)
        setDepthWrite(false)
    }

    private fun ribbon(width: Float,height: Float,part: Int=0,count: Int=1,mirror: Boolean=false): MeshResource {
        val xyz=ArrayList<Vector3>()
        val uv=ArrayList<Vector2>()
        val tri=ArrayList<Int>()
        val colors=ArrayList<Color4>()
        val rows=if(mirror) 28 else 1
        val cols=if(count>1) 1 else 28
        for (j in 0..rows) {
            val v=j.toFloat()/rows
            val shift=if(mirror) .009f*sin(v*61f)+.006f*cos(v*43f) else 0f
            for(i in 0..cols) {
                val u=i.toFloat()/cols
                val x=(u-.5f)*width
                val curve=if(count>1) 0f else .054f*x*x
                val rise=if(kind==Scene.RAIN) curve*(if(mirror) -.41f else .41f) else 0f
                xyz.add(Vector3(x,(v-.5f)*height+rise,curve))
                uv.add(Vector2((part+u)/count+shift,if(mirror) 1-v else v))
                colors.add(if(mirror) Color4(.58f,.85f,1f,.09f+.47f*v) else Color4(1f,1f,1f,1f))
                if (j<rows && i<cols) {
                    val l=j*(cols+1)+i
                    val h=l+cols+1
                    tri.add(l);tri.add(l+1);tri.add(h)
                    tri.add(h);tri.add(l+1);tri.add(h+1)
                }
            }
        }
        val model=MeshModel(positions=xyz,triangleIndices=tri,normals=List(xyz.size){Vector3(0f,0f,1f)},
            uv0=uv,colors=colors)
        return own(MeshResource.createWithMeshModel(model,BoundingBox(Vector3(0f),Vector3(width,height,.5f)),"verse"))
    }

    /** Two tapered orbit trails and light motes in a tilted plane around the line. */
    private fun orbit(hyper: Boolean): Entity {
        val pos=ArrayList<Vector3>()
        val colors=ArrayList<Color4>()
        val indices=ArrayList<Int>()
        fun vertex(angle: Double,r: Float,y: Float,tint: Color4) {
            pos.add(Vector3(r*cos(angle).toFloat(),y,r*sin(angle).toFloat()))
            colors.add(tint)
        }
        repeat(2) { strand ->
            val rgb=if(hyper) linearColor(if(strand==0) 0x52f4ff else 0xfe8dfa)
                else linearColor(if(strand==0) 0xfff4cf else 0xcafaff)
            val base=pos.size
            val r=if(hyper) 1.55f else 1.35f
            for (i in 0..72) {
                val t=i/72f
                val a=strand*PI+t*2.42
                val w=.0009f+.005f*t
                val c=Color4(rgb.red,rgb.green,rgb.blue,.93f*t*t)
                vertex(a,r,-w,c);vertex(a,r,w,c)
                if(i<72) {
                    val s=base+2*i
                    indices.add(s);indices.add(s+1);indices.add(s+2)
                    indices.add(s+2);indices.add(s+1);indices.add(s+3)
                }
            }
            for (j in 0..15) {
                val a=strand*PI+2.42-j*.068
                val k=if(j==0) .026f else .01f*(1-j/18f)
                val h=if(j==0) 0f else sin(j*7f)*.057f
                val center=pos.size
                vertex(a,r,h,Color4(1f,1f,1f,1f))
                for (q in 0..7) {
                    val theta=q*PI/4
                    val s=if(q%2==0) k else .28f*k
                    vertex(a+cos(theta)*s,r,h+sin(theta).toFloat()*s,
                        Color4(rgb.red,rgb.green,rgb.blue,.12f))
                    indices.add(center);indices.add(center+q+1);indices.add(center+1+(q+1)%8)
                }
            }
        }
        val mesh=own(MeshResource.createWithMeshModel(MeshModel(positions=pos,triangleIndices=indices,
            normals=List(pos.size){Vector3(0f,0f,1f)},colors=colors),BoundingBox(Vector3(0f),Vector3(2f)),"orbit"))
        return ModelEntity(mesh,transparent())
    }

    suspend fun build() {
        root.enabled=false
        // The twelve train strips have distinct transforms, so keep the
        // individual meshes. Avoid binding all twelve in one long frame.
        var slice=java.lang.System.nanoTime()
        suspend fun nextBatch() {
            if (java.lang.System.nanoTime()-slice<5_000_000L) return
            withFrameNanos { }
            if (closed) throw kotlinx.coroutines.CancellationException("Caption surface closed")
            slice=java.lang.System.nanoTime()
        }
        when(kind) {
            Scene.TRAIN -> {
                root.place(.11f,.611f,-1.765f)
                repeat(StageCaption.STRIPS) { i ->
                    if (i>0) nextBatch()
                    val segment=ModelEntity(ribbon(StageCaption.WIDTH,.1375f,i,StageCaption.STRIPS),face)
                    spans.add(segment)
                    glyphs.addChild(segment)
                }
            }
            Scene.RAIN,Scene.HYPER -> {
                val hyper=kind==Scene.HYPER
                if(hyper) root.place(0f,.06f,-4.95f) else root.place(0f,.34f,-4.72f)
                val width=if(hyper) 3.68f else 3.18f
                glyphs.addChild(ModelEntity(ribbon(width,width/4.8f),face))
                nextBatch()
                if(!hyper) tail.addChild(ModelEntity(ribbon(width,width/4.8f,mirror=true),echo))
                else tail.addChild(ModelEntity(ribbon(width,width/4.8f),echo))
                nextBatch()
                val tilt=group(dust).place(0f,0f,0f,if(hyper) -11.5f else -8f,0f,if(hyper) 6f else -3.5f)
                val comet=orbit(hyper)
                tilt.addChild(comet)
                cometPose=comet.pose
            }
        }
    }

    fun unveil() {
        if(closed || unveiled) return
        unveiled=true
        if(current!=null && current==pending) {
            animate(0f,0f,Listening.player.playing)
            root.enabled=true
        }
    }

    fun hide() {
        pending=null
        current=null
        if (!closed && root.valid) root.enabled=false
    }

    suspend fun update(next: Cue?) {
        if (closed) return
        if (next==null) {
            hide()
            return
        }
        pending=next
        if (next==current) return
        if (next.track!=current?.track) root.enabled=false
        val bitmap=withContext(Dispatchers.Default) { VerseArt.draw(kind,next.text) }
        if (closed || pending!==next) return
        val texture=TextureResource.create(bitmap,TextureCreateOption().apply {
            mipmapMode=TextureMipmapMode.NONE
            colorSpace=TextureColorSpace.RAW
        })
        val retired=pixels
        pixels=texture
        face.setBaseColorTexture(texture)
        if(kind!=Scene.TRAIN) echo.setBaseColorTexture(texture)
        retired?.close()
        current=next
        age=0f
        settled=false
        idle=false
        animate(0f,0f,Listening.player.playing)
        root.enabled=unveiled
        Listening.log("words $kind line=${next.index} part=${next.part} chars=${next.text.length}")
    }

    fun animate(dt: Float,pulse: Float,playing: Boolean) {
        if (current==null || closed || !unveiled) return
        if (idle && !playing && pulse==0f) return
        idle=!playing && pulse==0f
        age=if(playing) age+dt else max(age,1f)
        if(playing) drift+=dt
        when(kind) {
            Scene.TRAIN -> {
                // A short right-to-left feed, followed by a still, readable hold.
                if(settled) return
                val phase=(age/.56f).coerceIn(0f,1f)
                for ((i,s) in spans.withIndex()) {
                    val x=StageCaption.center(i,phase)
                    s.pose.position=Vector3(x,0f,0f)
                    s.enabled=StageCaption.visible(x)
                }
                settled=phase>=1f
            }
            Scene.RAIN -> {
                val appear=(age/.51f).coerceIn(0f,1f)
                val bob=.017f*sin(1.32f*drift)
                val lift=bob-.087f*(1-appear).pow(2)
                glyphPose.position=Vector3(0f,lift,0f)
                // Mirror the text at the same metric level as the birds and
                // hills. A fixed offset put the old copy in front of the lake.
                tailPose.position=Vector3(.016f*sin(3f*drift),2f*(WaveField.WATER_LEVEL-.34f)-lift,0f)
                tailPose.scaleVector=Vector3(1f,.91f+.046f*sin(drift*2.5f)+.048f*pulse,1f)
                // A new line still needs a legible edge over bright clouds.
                if(!settled) {
                    face.setOpacity(.68f+.32f*appear)
                    echo.setOpacity(.76f*appear)
                    settled=appear>=1f
                }
                cometPose.eulerAngles=EulerAngles(0f,-drift*20f,0f)
            }
            Scene.HYPER -> {
                if(!settled) {
                    val travel=(1-age/.52f).coerceIn(0f,1f).pow(3)
                    glyphPose.position=Vector3(0f,0f,-travel*2.25f)
                    tailPose.position=Vector3(.014f,.008f,-.29f-travel*3.1f)
                    echo.setOpacity(travel*.43f+.105f)
                    face.setOpacity(1f-.39f*travel)
                    settled=travel==0f
                }
                cometPose.eulerAngles=EulerAngles(0f,-drift*53f,0f)
            }
        }
        if(kind!=Scene.TRAIN) {
            val band=(pulse*64f).roundToInt()
            if(scaleBand!=band) {
                scaleBand=band
                dustPose.scaleVector=Vector3(if(kind==Scene.RAIN) .96f+.056f*band/64f else .95f+.095f*band/64f)
            }
        }
    }

    override fun close() {
        if (closed) return
        super.close()
        releaseSpatial("lyric texture") { pixels?.takeIf { it.valid }?.close() }
        pixels=null
    }
}
