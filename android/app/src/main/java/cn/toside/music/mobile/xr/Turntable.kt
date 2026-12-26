package cn.toside.music.mobile.xr

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.toside.xr.audio.RoomMix
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.VideoComponent
import com.pico.spatial.core.ecs.resource.VideoMaterial
import com.pico.spatial.core.ecs.video.VideoDimensionMode
import com.pico.spatial.core.ecs.event.SceneEvents
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.SpatialDragValue
import com.pico.spatial.ui.foundation.gesture.data.InteractionKind
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectTapGestures
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.*

private const val POSITION_KEY = "turntablePosition.v1"
private const val PLACEMENT_KEY = "turntablePlacement.v2"
private const val COVER_KEY = "jacketView.v1"
private fun DeckPoint.vector() = Vector3(x,y,z)
private fun Vector3.point() = DeckPoint(x,y,z)

private class JacketSlide(val other: JacketPose, val inspecting: Boolean, var time: Float = 0f)
internal enum class CoverMode { HIDDEN, WAITING, FLAT, RAISED, UNAVAILABLE }
internal enum class CoverStyle(val label: String) { FLAT("2D"), SOFT("3D"), DEEP("3D+"), PICO("PICO") }

internal class Turntable(context: Context, private val depthEnabled: Boolean, val focus: (Song?) -> Unit) : SpatialModels(context) {
    // RoomMix has one process-wide deck input. A late pause or disposal from
    // an older volume must not mute the replacement or move its sound source.
    private companion object { var audioOwner: Any? = null }
    private val audioToken = Any()
    private val prefs = context.getSharedPreferences("soundstage",Context.MODE_PRIVATE)
    private fun setting(key: String) = runCatching { prefs.getString(key,null) }.getOrNull()
    private val move = DeckMotion(DeckPlacementStore.unpack(setting(PLACEMENT_KEY),setting(POSITION_KEY)))
    var tool by mutableStateOf(DeckTool.LOCKED)
        private set
    var placement by mutableStateOf(move.pose)
        private set
    val editing get() = tool != DeckTool.LOCKED
    private val motor = DeckMotor()
    private val hand = DeckHand()
    private var review = 0f
    // Two frames keep the yaw in the surface of the deck. The sleeve rack
    // and controls belong to the volume and always face the listener.
    private val frame = group()
    private val base = group(frame)
    private val baseHit = group(base).also { it.enabled=false }
    private val spindles = group(base).place(PLATTER_X,.0383f,0f)
    private val swivel = group(base).place(.159f,.066f,-.102f)
    private val arm = group(swivel)
    private val heads = HMDTrackingProvider()
    private var tracking = false
    private var initialOrientation: Quat? = null
    private val sleeves = ArrayList<Entity>()
    private val sleeveHits = ArrayList<Entity>()
    private val covers = ArrayList<UnlitMaterial>()
    private val fronts = ArrayList<Entity>()
    // Current page only. These are references to Coil's decoded bitmaps, not copies.
    private val artwork = arrayOfNulls<Bitmap>(CABINET_PAGE)
    private val resolved = BooleanArray(CABINET_PAGE)
    private var solver: CoverDepth?=null
    override val pacing=if (depthEnabled) MeshUploadPacer() else null
    private var surface: CoverReliefFace?=null
    private var queuedDisplay: CoverDisplay?=null
    private var inspectedDisplay: CoverDisplay?=null
    private var solving=false
    private val uploads=if (depthEnabled) CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate) else null
    private var preparing: Job?=null
    private var stereo: Entity?=null
    private var stereoInk: VideoMaterial?=null
    private var stereoSource: java.lang.ref.WeakReference<Bitmap>?=null
    private var stereoGeneration=0
    private var stereoReady=false
    var picoNotice by mutableStateOf("")
        private set
    private var preference=if (depthEnabled) {
        val previous=setting(COVER_KEY)
        CoverStyle.entries.firstOrNull { it.name==previous } ?: CoverStyle.DEEP
    } else CoverStyle.FLAT
    var coverStyle by mutableStateOf(preference)
        private set
    val canEnhance get()=surface?.supportsLayers==true
    private var coverMode by mutableStateOf(CoverMode.HIDDEN)
    // The PICO compositor must not replace a button's text or layout when a
    // delayed texture becomes ready. Show the requested style from the tap.
    val controlsMode by derivedStateOf {
        if (coverMode==CoverMode.WAITING) CoverMode.RAISED else coverMode
    }
    private val labelArt by lazy { ink(0xFFFFFF) }
    private lateinit var label: Entity
    private val frames = HashMap<Int,Entity>()
    private val frameInk by lazy { ink(0xFFFFFF) }
    private var layout = cabinetLayout(0)
    private var records = emptyList<RecordAlbum>()
    private val slides = arrayOfNulls<JacketSlide>(CABINET_PAGE)
    private val jackets = arrayOfNulls<JacketPose>(CABINET_PAGE)
    private val coverRequests = Semaphore(3)
    private var songIndex by mutableIntStateOf(0)
    var loading by mutableStateOf(true)
        private set
    val albumSize get() = records.getOrNull(hover)?.songs?.size ?: 0
    val numberInAlbum get() = songIndex+1
    private var halo: Entity? = null
    private var glow = 0f
    private var elapsed = 0f
    private var logs = 0f
    private var hover by mutableIntStateOf(-1)
    private var feedbackTime = 0f
    private var settling = 0f
    private var ray = false
    private var dragKind: InteractionKind? = null
    var hint by mutableStateOf("")
        private set
    var canDrop by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var active = false
    var playing = false
    var spatial = true
        set(value) {
            if (field != value && !value && audioOwner===audioToken) RoomMix.setDeck(0f,0f,false)
            field = value
        }
    var track = ""
    var progress = 0f
    var rate = 1f

    // A thin brass cue rim and an artwork label share one annular topology.
    // Neither obscures the central spindle or the recorded grooves.
    private fun ring(inner: Float, outer: Float, name: String): MeshResource {
        val vertices = ArrayList<Vector3>()
        val uv = ArrayList<Vector2>()
        val indices = ArrayList<Int>()
        for (i in 0..72) {
            val phase = (i*PI/36.0).toFloat()
            val x = cos(phase)
            val z = sin(phase)
            for (radius in listOf(inner,outer)) {
                vertices.add(Vector3(x*radius,0f,z*radius))
                uv.add(Vector2(.5f+.5f*x*radius/outer,.5f-.5f*z*radius/outer))
            }
            val j = i*2
            if (i > 0) indices.addAll(listOf(j-2,j,j-1,j-1,j,j+1))
        }
        val geometry = MeshModel(positions=vertices, triangleIndices=indices, uv0=uv,
            normals=List(vertices.size) { Vector3(0f,1f,0f) })
        return own(MeshResource.createWithMeshModel(geometry,
            BoundingBox(Vector3(0f),Vector3(outer,.001f,outer)),name))
    }

    init { root.enabled=false }

    fun present(resumed: Boolean) {
        root.enabled=true
        audioOwner=audioToken
        active=resumed
        if (!resumed) RoomMix.setDeck(0f,0f,false)
    }

    private fun buildCoverDepth() {
        val pacer=pacing ?: return
        surface=try {
            CoverReliefFace(pacer,::bindFocusArt).also { it.build(::ownStream) }
        } catch (e: Exception) {
            Log.w("LXDeck","Using flat covers: ${e.javaClass.simpleName}")
            null
        }
        // One hidden two-layer stage for the whole cabinet. Keep the old
        // mesh usable if this device cannot allocate the optional stage.
        try {
            surface?.buildLayers(group().also { it.enabled=false },ink(0xFFFFFF),
                own(UnlitMaterial.create(BlendingMode.TRANSPARENT)).apply {
                    setBaseColor(linearColor(0xFFFFFF))
                    setCullingMode(MaterialCullingMode.NONE)
                    setDepthWrite(false)
                },::ownStream)
        } catch (e: Exception) {
            Log.w("LXDeck","Cannot attach layered cover: ${e.javaClass.simpleName}")
        }
    }

    suspend fun build() {
        val initial = move.position
        applyPlacement()
        model("plinth",base)
        model("groove",spindles)
        model("mk2_arm",arm)
        model("mk2_pivot",base).place(.159f,.066f,-.102f)
        arm.pose.eulerAngles = EulerAngles(motor.pitch,0f,0f)
        swivel.pose.eulerAngles = EulerAngles(0f,motor.yaw,0f)
        hitBox(baseHit,Vector3(.466f,.132f,.355f))
        val sleeveMesh = own(MeshResource.createBox(Vector3(.197f,.197f,.009f),.003f))
        val front = square(CoverSpace.SIZE)
        if (depthEnabled) buildCoverDepth()
        if (depthEnabled) try {
            val node=group().also { it.enabled=false }
            val ink=own(VideoMaterial(BlendingMode.OPAQUE,VideoDimensionMode.SIDE_BY_SIDE,
                MaterialCullingMode.NONE))
            node.components.set(VideoComponent(front,ink))
            stereoInk=ink
            stereo=node
        } catch (e: Exception) {
            Log.w("LXMono","Stereo material unavailable",e)
        }
        val border = ink(0xDCD6C8)
        label = ModelEntity(ring(.0052f,.041f,"record-label"),labelArt).place(0f,.0046f,0f)
        label.enabled=false
        spindles.addChild(label)
        halo = ModelEntity(ring(.151f,.157f,"drop-guide"),ink(0xFFD79C))
            .place(PLATTER_X,.040f,0f).also { it.enabled=false; base.addChild(it) }
        // Reuse this small set of targets, meshes and materials for the entire
        // window lifetime. Page changes never remount the platter or audio source.
        repeat(CABINET_PAGE) {
            val art = ink(0xFFFFFF)
            covers.add(art)
            val jacket=group()
            sleeves.add(jacket)
            jacket.enabled=false
            jacket.addChild(ModelEntity(sleeveMesh,border))
            val flat=ModelEntity(front,art).place(0f,0f,CoverSpace.FRONT)
            jacket.addChild(flat)
            if (depthEnabled) fronts.add(flat)
            try {
                surface?.attach(jacket,art)
            } catch (e: Exception) {
                surface=null
                Log.w("LXDeck","Cannot attach raised cover: ${e.javaClass.simpleName}")
            }
            val hit=group(jacket).also { it.enabled=false }
            sleeveHits.add(hit)
            hitBox(hit,Vector3(.2f,.203f,.018f))
        }
        tracking = runCatching { heads.start(); true }.getOrDefault(false)
        register(content.subscribe(eventType=SceneEvents.Update::class.java) { tick(it.deltaTime) })
        Listening.log("deck loaded tracking=$tracking position=${initial.pack()} " +
            "yaw=${placement.yaw} pitch=${placement.pitch} locked=true " +
            "coverExperiment=$depthEnabled coverMesh=${surface!=null}")
    }

    // The label belongs to the record on the platter, not the displayed shelf.
    suspend fun showLabel(player: Playing) {
        if (closed || !label.valid) return
        label.enabled=false
        if (player.id.isBlank()) return
        val library=Listening.archive
        val song=library.queue.firstOrNull { it.id==player.id }
            ?: library.songs.firstOrNull { it.id==player.id }
            ?: Song(player.id,"",player.title,player.artist,"",player.cover,"")
        val art=withContext(Dispatchers.Default) { SleeveArt.placeholder(song) }
        if (closed || !label.valid) return
        bindArt(labelArt,art)
        label.enabled=true
        val uri=player.cover.ifBlank { song.cover }
        if (uri.isNotBlank()) coverRequests.withPermit { loadCover(labelArt,uri) }
    }

    suspend fun showPage(page: List<RecordAlbum>) = coroutineScope {
        if (closed) return@coroutineScope
        loading=true
        if (move.sleeve>=0) cancel()
        leaveFocus()
        artwork.fill(null)
        resolved.fill(false)
        focus(null)
        for (hit in sleeveHits) hit.enabled=false
        val next = cabinetLayout(page.size)
        val placeholders = withContext(Dispatchers.Default) { page.map { SleeveArt.placeholder(it.jacket) } }
        if (closed) return@coroutineScope
        for (i in sleeves.indices) {
            slides[i]=null
            sleeves[i].enabled=false
        }
        frames[records.size]?.enabled=false
        records=page
        layout=next
        if (records.isNotEmpty()) {
            frames.getOrPut(records.size) {
                val mesh=own(MeshResource.createWithMeshModel(cabinetGeometry(layout),
                    BoundingBox(Vector3(0f,.2f,.05f),Vector3(.584f,.2f,.25f)),"cabinet-${records.size}"))
                ModelEntity(mesh,frameInk).also { root.addChild(it) }
            }.enabled=true
        }
        for (i in page.indices) {
            bindArt(covers[i],placeholders[i])
            park(i)
            sleeves[i].enabled=true
            if (i%3==2) withFrameNanos { }
            if (closed) return@coroutineScope
        }
        loading=false
        switchTargets()
        Listening.log("cabinet ready covers=${page.size} rows=${if(layout.divider==null) 1 else 2}")
        for ((i,album) in page.withIndex()) {
            val uri=album.jacket.cover
            if (uri.isNotBlank()) launch {
                val image=coverRequests.withPermit { loadCover(covers[i],uri) }
                if (depthEnabled && !closed && records===page) {
                    artwork[i]=image
                    resolved[i]=true
                    // A late image may satisfy a tap. Loading a whole page never starts inference.
                    if (hover==i) requestFocusDepth(i)
                }
            }
        }
    }

    private fun flatten(next: CoverMode) {
        stereoReady=false
        picoNotice=""
        releaseSpatial("hide stereo cover") {
            stereo?.takeIf { it.valid && it.enabled }?.let {
                it.enabled=false
                fronts.getOrNull(hover)?.takeIf { face -> face.valid }?.enabled=true
            }
        }
        solver?.cancel()
        solving=false
        preparing?.cancel()
        preparing=null
        queuedDisplay=null
        surface?.hide()
        coverMode=next
    }

    private fun leaveFocus() {
        flatten(CoverMode.HIDDEN)
        inspectedDisplay=null
        hover=-1
    }

    private fun requestFocusDepth(i: Int) {
        if (!depthEnabled || closed || !active || loading || editing || busy || i<0 || hover!=i ||
            slides[i]!=null || coverMode!=CoverMode.WAITING || !resolved[i]) return
        val bitmap=artwork[i]
        if (bitmap==null || bitmap.isRecycled || (surface==null && coverStyle!=CoverStyle.PICO)) {
            coverMode=CoverMode.UNAVAILABLE
            return
        }
        if (solving || preparing?.isActive==true) return
        if (coverStyle==CoverStyle.PICO) {
            prepareStereo(i,bitmap)
            return
        }
        val enhance=coverStyle==CoverStyle.DEEP && canEnhance
        inspectedDisplay?.let {
            if (!enhance || it.enhanced!=null) {
                prepareFocusDepth(i,it)
                return
            }
        }
        val engine=solver ?: CoverDepth(context).also { solver=it }
        solving=true
        engine.request(bitmap,enhance) { result ->
            solving=false
            if (closed || !active || hover!=i || artwork[i]!==bitmap || busy || editing ||
                loading || slides[i]!=null || coverMode!=CoverMode.WAITING) return@request
            if (result==null) {
                coverMode=CoverMode.UNAVAILABLE
                return@request
            }
            inspectedDisplay=result
            // A change to 3D+ while 3D is loading reuses the field from
            // this run. Switching back only needs the original height map.
            if (!enhance && coverStyle==CoverStyle.DEEP && canEnhance && result.enhanced==null) {
                requestFocusDepth(i)
            } else prepareFocusDepth(i,result)
        }
    }

    private fun prepareStereo(i: Int, bitmap: Bitmap) {
        picoNotice=wording("PICO 正在转换…","PICO 正在轉換…","Converting with PICO…")
        preparing=uploads?.launch(start=CoroutineStart.DEFAULT) {
            try {
                val ink=checkNotNull(stereoInk)
                if (stereoSource?.get()!==bitmap || stereoGeneration!=bitmap.generationId) {
                    val pair=checkNotNull(picoPair(context,bitmap))
                    stereoSource=null
                    bindStereo(ink,pair)
                    stereoSource=java.lang.ref.WeakReference(bitmap)
                    stereoGeneration=bitmap.generationId
                }
                if (!closed && active && hover==i && artwork[i]===bitmap &&
                    coverStyle==CoverStyle.PICO && coverMode==CoverMode.WAITING) stereoReady=true
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                fallbackStereo(i,e)
            }
        }
    }

    private fun fallbackStereo(i: Int, failure: Exception) {
        if (closed || !active || hover!=i || coverStyle!=CoverStyle.PICO) return
        Log.w("LXMono","Falling back to local depth",failure)
        preparing=null
        coverStyle=if(canEnhance) CoverStyle.DEEP else CoverStyle.SOFT
        picoNotice=wording("PICO 不可用，已回退","PICO 無法使用，已回退","PICO unavailable")
        requestFocusDepth(i)
    }

    private fun presentStereo() {
        stereoReady=false
        val i=hover
        if (i<0 || coverStyle!=CoverStyle.PICO || coverMode!=CoverMode.WAITING) return
        try {
            val at=checkNotNull(jackets[i])
            val node=checkNotNull(stereo)
            node.pose.position=Vector3(at.point.x,at.point.y,at.point.z+CoverSpace.FRONT*at.scale)
            node.pose.scaleVector=Vector3(at.scale)
            node.enabled=true
            fronts[i].enabled=false
            coverMode=CoverMode.RAISED
            picoNotice=""
            Log.i("LXMono","Stereo material enabled for focused sleeve")
        } catch (e: Exception) {
            flatten(CoverMode.WAITING)
            fallbackStereo(i,e)
        }
    }

    private fun prepareFocusDepth(i: Int, result: CoverDisplay) {
        val plane=surface ?: return
        if (coverStyle!=CoverStyle.DEEP || result.enhanced==null) {
            queuedDisplay=result
            return
        }
        preparing=uploads?.launch {
            val ready=try {
                plane.prepare(result.enhanced)
                result
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                Log.w("LXDeck","Using original relief: ${e.javaClass.simpleName}")
                CoverDisplay(result.field)
            }
            if (!closed && active && hover==i && inspectedDisplay===result && coverMode==CoverMode.WAITING) {
                queuedDisplay=ready
            }
        }
    }

    private fun presentFocusDepth(result: CoverDisplay) {
        queuedDisplay=null
        val showing=hover
        val plane=surface ?: return
        if (showing<0 || loading || busy || editing || slides[showing]!=null ||
            coverMode!=CoverMode.WAITING) return
        val plus=result.enhanced
        val before=System.nanoTime()
        try {
            if (coverStyle==CoverStyle.DEEP && plus!=null) {
                try {
                    plane.showLayers(fronts[showing],sleeveHits[showing],checkNotNull(jackets[showing]),plus)
                } catch (e: Exception) {
                    plane.hide()
                    Log.w("LXDeck","Using original relief: ${e.javaClass.simpleName}")
                    coverStyle=CoverStyle.SOFT
                }
            } else coverStyle=CoverStyle.SOFT
            if (coverStyle==CoverStyle.SOFT) plane.show(showing,fronts[showing],result.field.soft)
            coverMode=CoverMode.RAISED
            Listening.log("cover depth displayed slot=$showing style=$coverStyle " +
                "split=${coverStyle==CoverStyle.DEEP && plus?.subject!=null} uploadUs=${(System.nanoTime()-before)/1000}")
        } catch (e: Exception) {
            plane.hide()
            coverMode=CoverMode.UNAVAILABLE
            Log.w("LXDeck","Using flat artwork: ${e.javaClass.simpleName}")
        }
    }

    fun chooseCover(style: CoverStyle) {
        if (!depthEnabled || closed || !active || hover<0 || editing || busy || loading || coverMode==CoverMode.HIDDEN ||
            (coverMode==CoverMode.UNAVAILABLE && style!=CoverStyle.PICO) ||
            (style==CoverStyle.DEEP && !canEnhance)) return
        if (style!=CoverStyle.PICO && style!=preference) {
            preference=style
            prefs.edit().putString(COVER_KEY,style.name).apply()
        }
        if (style==coverStyle) {
            if (style!=CoverStyle.PICO) picoNotice=""
            return
        }
        picoNotice=""
        if (style==CoverStyle.PICO || coverStyle==CoverStyle.PICO) flatten(CoverMode.WAITING)
        coverStyle=style
        if (style==CoverStyle.FLAT) {
            flatten(CoverMode.FLAT)
        } else {
            // Keep an in-flight request alive when switching depth styles.
            preparing?.cancel()
            preparing=null
            queuedDisplay=null
            surface?.hide()
            coverMode=CoverMode.WAITING
            requestFocusDepth(hover)
        }
        Listening.log("cover choice=$style")
    }

    private fun index(hit: Entity?): Int {
        val i=sleeveHits.indexOfFirst { it.id==hit?.id }
        return if (!loading && i in records.indices) i else -1
    }

    private fun selectRecord(index: Int) {
        songIndex=records[index].songs.indexOfFirst { it.id==track }.coerceAtLeast(0)
    }

    fun browseTrack(delta: Int) {
        if (closed || loading || !active || move.editing || move.busy || albumSize<=1) return
        val songs=records[hover].songs
        songIndex=(songIndex+delta+songs.size)%songs.size
        focus(songs[songIndex])
        Listening.log("album selection slot=$hover track=$numberInAlbum/${songs.size}")
    }
    private fun applyPlacement() {
        val next=move.pose
        val pos=next.position
        frame.place(pos.x,pos.y,pos.z,next.pitch)
        base.pose.eulerAngles=EulerAngles(0f,next.yaw,0f)
        placement=next
    }

    private fun switchTargets() {
        // Disable the old targets first. The visual meshes stay in place,
        // only one class of object can be picked on any given frame.
        if (!move.editing) baseHit.enabled=false
        sleeveHits.forEachIndexed { i,hit -> hit.enabled=!move.editing && !loading && i in records.indices }
        if (move.editing) baseHit.enabled=true
        tool=move.tool
    }

    fun edit() {
        if (!active || closed || loading || !move.edit()) return
        leaveFocus()
        focus(null)
        for (i in records.indices) park(i)
        glow=0f
        guide(false)
        note("")
        switchTargets()
        Listening.log("deck edit start pose=${DeckPlacementStore.pack(placement)}")
    }

    fun choose(next: DeckTool) {
        if (!active || closed || !move.choose(next)) return
        tool=move.tool
        note("")
        Listening.log("deck edit tool=$tool")
    }

    fun nudge(yaw: Float=0f, pitch: Float=0f) {
        if (!active || closed || !move.nudge(yaw,pitch)) return
        applyPlacement()
        note("")
        Listening.log("deck edit nudge pose=${DeckPlacementStore.pack(placement)}")
    }

    fun lock() {
        if (!active || closed) return
        val pose=move.lock() ?: return
        prefs.edit().putString(PLACEMENT_KEY,DeckPlacementStore.pack(pose))
            .putString(POSITION_KEY,pose.position.pack()).apply()
        switchTargets()
        note(wording("唱机位置已锁定","唱機位置已鎖定","Position locked"))
        Listening.log("deck locked pose=${DeckPlacementStore.pack(pose)}")
    }

    fun discard() {
        if (closed || !move.editing) return
        if (move.busy) cancel()
        move.discard()
        applyPlacement()
        switchTargets()
        note(wording("已恢复原位并锁定","已還原並鎖定","Previous placement restored"))
        Listening.log("deck edit discarded pose=${DeckPlacementStore.pack(placement)}")
    }

    private fun note(text: String, seconds: Float = 1.25f) {
        hint=text
        feedbackTime=seconds
    }

    private fun slide(i: Int, inspect: Boolean = false) {
        if (i !in records.indices) return
        val activeSlide=slides[i]
        slides[i] = when {
            inspect -> JacketSlide(inspectionPose, true)
            activeSlide?.inspecting==true -> JacketSlide(inspectionPose,false,.29f-activeSlide.time)
            else -> JacketSlide(jackets[i] ?: return, false)
        }
    }

    private fun drawSleeve(i: Int, placement: JacketPose) {
        val sleeve=sleeves[i]
        if (!sleeve.valid) return
        jackets[i]=placement
        sleeve.pose.position=placement.point.vector()
        sleeve.pose.scaleVector=Vector3(placement.scale)
        sleeve.pose.eulerAngles=EulerAngles(placement.pitch,placement.yaw,0f)
    }

    private fun park(i: Int) {
        slides[i]=null
        drawSleeve(i,layout.slots[i].rest())
    }

    fun putBack() {
        if (move.busy) cancel()
        if (hover >= 0) slide(hover)
        leaveFocus()
        focus(null)
        note("")
    }

    // Register after build so each tap is associated with exactly one hit box.
    val tapTargets: List<Entity> get() = sleeveHits

    fun tap(hit: Entity) {
        if (closed || !active || move.editing || move.busy || settling>0f) return
        val i=index(hit)
        if (i<0) return
        val previous = hover
        putBack()
        if (previous != i) {
            if (slides[i]!=null) park(i)
            hover=i
            if (depthEnabled && records[i].jacket.cover.isNotBlank()) {
                coverStyle=if(preference==CoverStyle.DEEP && !canEnhance) CoverStyle.SOFT else preference
                coverMode=if(coverStyle==CoverStyle.FLAT) CoverMode.FLAT else CoverMode.WAITING
            }
            selectRecord(i)
            slide(i,true)
            focus(records[i].songs[songIndex])
        }
        Listening.log("tap sleeve=$i inspect=$hover coverControls=$coverMode")
    }

    fun begin(value: SpatialDragValue): Boolean {
        if (!active || closed || move.busy) return false
        val hit=value.targetEntity ?: return false
        val i=index(hit)
        if (i<0) {
            if(hit.id!=baseHit.id || !move.editing) return false
        } else if(move.editing) return false
        dragKind=value.interactionKind
        ray=value.interactionKind != InteractionKind.DirectPinch
        if (hover>=0 && hover!=i) putBack()
        if (i>=0 && hover!=i) selectRecord(i)
        leaveFocus()
        busy=true
        glow=0f
        guide(false)
        if (i<0) {
            move.beginDeck()
            note("")
        } else {
            // A grab takes priority over any unfinished return through its path.
            for (other in slides.indices) if (other!=i && slides[other]!=null) park(other)
            slides[i]=null
            val sleeve=sleeves[i]
            move.beginSleeve(i,sleeve.pose.position.point())
            if (value.interactionKind==InteractionKind.GazePinch ||
                value.interactionKind==InteractionKind.RayBasedPinch ||
                value.interactionKind==InteractionKind.DirectPinch) hand.begin()
            focus(records[i].songs[songIndex])
            note("")
        }
        Listening.log("grab sleeve=$i deck=${move.moving} kind=${value.interactionKind} tool=$tool")
        return true
    }

    private fun guide(enabled: Boolean) {
        canDrop=enabled
        halo?.takeIf { it.valid }?.enabled = enabled || glow>0f
    }

    fun drag(dx: Float, dy: Float, dz: Float) {
        if (closed || !active || !move.busy || review>0f) return
        val magnitude = dx*dx + dy*dy + dz*dz
        if (magnitude > 300f*300f) Listening.log("ray reset at ${move.steps}: $dx $dy $dz")
        if (!move.drag(dx,dy,dz,ray)) { cancel(); return }
        if (move.steps in 1..2) Listening.log("drag step ${move.steps}: $dx $dy $dz")
        val deck=move.pose
        if (move.moving) {
            if (deck!=placement) applyPlacement()
            return
        }
        if (canDrop!=move.canDrop) guide(move.canDrop)
        val held=move.sleeve
        val cursor=move.cursor
        if (move.steps==0) return
        // Keep a high grab compact until the hand has cleared the top rail.
        val scale=1f-(1f-layout.slots[held].scale)*((cursor.y-.18f)/.11f).coerceIn(0f,1f)
        val loose=cursor.copy(z=deck.cabinetDepth(cursor.x,cursor.y,cursor.z+.032f,-6f,scale))
        drawSleeve(held,if (canDrop) JacketPose(deck.snap,1f,deck.sleevePitch,0f)
            else JacketPose(loose,scale,-6f,0f))
    }

    fun release(value: SpatialDragValue) {
        if (closed || !move.busy || review>0f) return
        if (!active || value.interactionKind != dragKind) { cancel(); return }
        hand.sample()
        Listening.log("release input kind=${value.interactionKind} steps=${move.steps} observed=${hand.observed} open=${hand.opened}")
        if (hand.observed && !hand.opened) {
            // SDK gesture events and the hand stream can arrive a few frames
            // apart. Wait for a real opening, then reject unconfirmed loss.
            review=.09f
            return
        }
        commitRelease()
    }

    private fun commitRelease() {
        val held=move.sleeve
        val cursor=move.cursor
        val outcome=move.release(hand.opened)
        val song=records.getOrNull(held)?.songs?.getOrNull(songIndex)
        Listening.log("release $outcome sleeve=$held at=${cursor.pack()}")
        finish(held)
        when(outcome) {
            DeckRelease.DROP -> if (song != null) {
                glow=.35f
                guide(false)
                note(wording("唱片已落盘","唱片已就位","Record placed"),.8f)
                Listening.play(song)
            }
            DeckRelease.PLACE -> {
                note(wording("点「锁定」保存摆放","點「鎖定」儲存擺放","Lock to save placement"))
                Listening.log("deck preview tool=$tool pose=${DeckPlacementStore.pack(placement)}")
            }
            DeckRelease.RETURN -> note(wording("已放回","已放回","Sleeve returned"))
            DeckRelease.CANCEL -> note(wording("已取消","已取消","Gesture cancelled"))
            DeckRelease.NONE -> Unit
        }
    }

    private fun finish(held: Int) {
        hand.end()
        dragKind=null
        review=0f
        busy=false
        settling=.18f
        guide(false)
        if (frame.valid && base.valid && placement!=move.pose) applyPlacement()
        if (held>=0) {
            if (jackets[held]==layout.slots[held].rest()) park(held) else slide(held)
            focus(null)
        }
    }

    fun cancel() {
        if (!move.busy || closed) return
        val held=move.sleeve
        move.cancel()
        finish(held)
        note(wording("已取消","已取消","Gesture cancelled"))
    }

    fun reset() {
        if (!active || closed || !move.reset()) return
        applyPlacement()
        note(wording("已归位，锁定后保存","已歸位，鎖定後儲存","Reset preview · lock to save"))
        Listening.log("deck edit reset pose=${DeckPlacementStore.pack(placement)}")
    }

    private fun tick(dt: Float) {
        if (!active || closed || !dt.isFinite()) return
        val step=dt.coerceIn(0f,.06f)
        queuedDisplay?.let(::presentFocusDepth)
        if (stereoReady) presentStereo()
        if (coverMode==CoverMode.RAISED) surface?.reveal(step)
        if (move.timedOut(dt)) cancel()
        if (move.sleeve>=0) hand.sample()
        if (review>0f) {
            review-=step
            if (hand.opened) commitRelease()
            else if (review<=0f) cancel()
        }
        if (feedbackTime>0f) {
            feedbackTime-=step
            if (feedbackTime<=0f) hint=""
        }
        if (settling>0f) settling-=step
        if (glow>0f) {
            glow-=step
            if (glow<=0f) guide(canDrop)
        }
        for (i in slides.indices) {
            val slide=slides[i] ?: continue
            // Switching covers must not send two jackets through the same
            // inspection point in opposite directions.
            if (slide.inspecting && slides.any { it?.inspecting==false }) continue
            slide.time+=step
            val u=(slide.time/.29f).coerceIn(0f,1f)
            drawSleeve(i,layout.slots[i].travel(slide.other,if(slide.inspecting) u else 1f-u,move.pose))
            if (u>=1f) {
                slides[i]=null
                if (slide.inspecting && hover==i) requestFocusDepth(i)
            }
        }
        val oldAngle=motor.angle
        val oldPitch=motor.pitch
        val oldYaw=motor.yaw
        motor.tick(step,playing,rate,track,progress)
        if (motor.angle!=oldAngle) spindles.pose.eulerAngles=EulerAngles(0f,motor.angle,0f)
        if (motor.pitch!=oldPitch) arm.pose.eulerAngles=EulerAngles(motor.pitch,0f,0f)
        if (motor.yaw!=oldYaw) swivel.pose.eulerAngles=EulerAngles(0f,motor.yaw,0f)
        elapsed+=step
        if(elapsed<.033f) return
        logs+=elapsed
        elapsed=0f
        val pos=move.position
        val local=if(tracking && spatial) runCatching {
            val head=heads.latestData?.hmdPose ?: return@runCatching null
            val origin=root.convertPositionTo(Vector3(0f),null)
            // An identity root means this runtime only exposes volume space.
            // A real deck at the listener's side may have z=0 in world space.
            val anchored=abs(origin.x)+abs(origin.y)+abs(origin.z)>.08f
            val relative=if (anchored) {
                spindles.convertPositionTo(Vector3(0f),null)-head.position
            } else {
                val facing=initialOrientation ?: head.rotation.also { initialOrientation=it }
                facing.rotateVector(Vector3(pos.x,pos.y,pos.z-.55f))
            }
            head.rotation.conjugate().rotateVector(relative).takeIf { it.x.isFinite() && it.z.isFinite() }
        }.getOrNull() else null
        // Relative position within the volume remains a safe fallback when
        // the OS withholds head tracking from a shared-space app.
        if (audioOwner===audioToken) RoomMix.setDeck(local?.x ?: pos.x,local?.z ?: (pos.z-.55f),spatial)
        if(logs>2f) {
            logs=0f
            Listening.log("source head=${local!=null} x=${local?.x ?: pos.x} z=${local?.z ?: pos.z-.55f} pan=${RoomMix.activePan} buffers=${RoomMix.buffers}")
        }
    }
    fun suspendAudio() {
        active=false
        if (hover>=0) {
            val i=hover
            leaveFocus()
            releaseSpatial("inspected sleeve") { park(i) }
            focus(null)
        }
        solver?.pause()
        if (audioOwner===audioToken) RoomMix.setDeck(0f,0f,false)
        releaseSpatial("deck gesture") { cancel() }
        releaseSpatial("unconfirmed placement") { discard() }
    }
    override fun close() {
        if (closed) return
        suspendAudio()
        uploads?.cancel()
        solver?.close()
        solver=null
        artwork.fill(null)
        if (audioOwner===audioToken) audioOwner=null
        if(tracking) runCatching { heads.stop() }
        super.close()
    }
}

@Composable internal fun RecordVolume(modifier: Modifier) {
    val a=Listening.archive
    val selectedKind=a.lists.firstOrNull { it.id==a.selected }?.kind
    val options=remember(a) {
        buildMap {
            if (a.songs.isNotEmpty() && selectedKind!="favorites" && selectedKind!="samples")
                put(CabinetSource.PLAYLIST,a.songs)
            if (a.favorites.isNotEmpty()) put(CabinetSource.FAVORITES,a.favorites)
            if (a.queue.isNotEmpty()) put(CabinetSource.QUEUE,a.queue)
            if (a.samples.isNotEmpty()) put(CabinetSource.SAMPLES,a.samples)
        }
    }
    var source by remember {
        val requested=Listening.cabinetSource
        mutableStateOf(when {
            requested!=CabinetSource.PLAYLIST -> requested
            selectedKind=="favorites" -> CabinetSource.FAVORITES
            selectedKind=="samples" -> CabinetSource.SAMPLES
            else -> requested
        })
    }
    val current=source.takeIf { it in options } ?: options.keys.firstOrNull() ?: CabinetSource.SAMPLES
    val catalog=options[current].orEmpty()
    val albums=remember(catalog) { albumsFor(catalog) }
    var start by remember(current) { mutableIntStateOf(0) }
    val pages=albumPageCount(albums.size)
    val page=start.coerceIn(0,pages-1)
    val visible=remember(albums,page) { albumPage(albums,page) }
    val sourceTitle=when(current) {
        CabinetSource.PLAYLIST -> a.lists.firstOrNull { it.id==a.selected }?.title.orEmpty()
        CabinetSource.FAVORITES -> wording("我的收藏","我的收藏","Favorites")
        CabinetSource.QUEUE -> wording("播放队列","播放佇列","Play queue")
        CabinetSource.SAMPLES -> wording("试听唱片","試聽唱片","Samples")
    }
    val nav=LocalSpatialNavigator.current
    val ctx=LocalContext.current
    val lifecycle=LocalLifecycleOwner.current
    val depthEnabled=CoverExperiment.enabled
    DisposableEffect(Unit) {
        Listening.deckOpen=true
        onDispose { Listening.deckOpen=false }
    }
    var inspected by remember { mutableStateOf<Song?>(null) }
    var fault by remember { mutableStateOf(false) }
    var deck by remember { mutableStateOf<Turntable?>(null) }
    LaunchedEffect(deck,visible) {
        val active=deck ?: return@LaunchedEffect
        try {
            active.showPage(visible)
            fault=false
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            Log.e("LXDeck","Cannot display record cabinet",error)
            fault=true
        }
    }
    if (LocalOnBackPressedDispatcherOwner.current!=null) {
        BackHandler(inspected != null || deck?.busy == true || deck?.editing == true) {
            val active=deck
            if(active?.editing==true) active.discard() else active?.putBack()
        }
    }
    Box(modifier) {
        // Recreate the deck owner if a restored container outlives a
        // settings change. Never add/remove native cover nodes mid-frame.
        key(lifecycle,depthEnabled) {
            var owner by remember { mutableStateOf<Turntable?>(null) }
            fun retire() {
                val old=owner ?: return
                owner=null
                if (deck===old) {
                    deck=null
                    inspected=null
                }
                old.close()
            }
            DisposableEffect(lifecycle) {
                val listener=LifecycleEventObserver { _,event ->
                    if(event==Lifecycle.Event.ON_RESUME && owner===deck) owner?.active=true
                    if(event==Lifecycle.Event.ON_PAUSE) owner?.suspendAudio()
                }
                lifecycle.lifecycle.addObserver(listener)
                onDispose {
                    lifecycle.lifecycle.removeObserver(listener)
                    retire()
                }
            }
            SpatialView(
                modifier=Modifier.fillMaxSize().pointerInput(deck,deck?.tool) {
                    val instrument=deck ?: return@pointerInput
                    var accepted=false
                    detectSpatialDragGesture(context=ctx,targetedToEntity=TargetEntity.any(),
                        onDragStart={ _,v ->
                            accepted=owner===instrument && instrument.begin(v)
                        },
                        onDragCancel={
                            if(accepted && owner===instrument) {
                                Listening.log("gesture cancelled")
                                instrument.cancel()
                            }
                            accepted=false
                        },
                        onDragEnd={ v ->
                            if(accepted && owner===instrument) instrument.release(v)
                            accepted=false
                        },
                        onDrag={ v ->
                            if(accepted && owner===instrument) {
                                val d=v.dragAmount
                                instrument.drag(d.x,d.y,d.z)
                            }
                        })
                }.pointerInput(deck,deck?.editing) {
                    val instrument=deck ?: return@pointerInput
                    if(instrument.editing) return@pointerInput
                    // An unmoving gaze pinch can arrive without a runtime TapEvent3D.
                    // Use the entity-targeted Compose detector for inspection only.
                    // The spatial drag handler above remains the sole path to a drop.
                    coroutineScope {
                        // pointerInput itself starts on the first down. Register
                        // every child before that same event leaves the handler.
                        for (hit in instrument.tapTargets) launch(start=CoroutineStart.UNDISPATCHED) {
                            detectTapGestures(ctx,TargetEntity.hit(hit),onTap={
                                if (owner===instrument) instrument.tap(hit)
                            })
                        }
                    }
                },
                initial={ content,_ ->
                    // OS surface replacement can repeat initial without disposing
                    // the composition, even while a model load is suspended.
                    retire()
                    fault=false
                    val instrument=Turntable(ctx,depthEnabled) {
                        if (owner!=null && owner===deck) inspected=it
                    }
                    owner=instrument
                    try {
                        instrument.attach(content)
                        instrument.build()
                        if (owner!==instrument || instrument.closed) return@SpatialView
                        instrument.present(lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
                        deck=instrument
                    } catch (ex: CancellationException) {
                        if (owner===instrument) retire()
                        throw ex
                    }
                    catch(ex: Exception) {
                        if (owner!==instrument) return@SpatialView
                        retire()
                        fault=true
                        Log.e("LXDeck","Cannot load turntable",ex)
                    }
                }
            )
        }
        val p=Listening.player
        val spatial=AudioOptions.spatial
        LaunchedEffect(deck,p.id,p.cover) { deck?.showLabel(p) }
        SideEffect {
            deck?.apply {
                playing=p.playing
                rate=p.rate.toFloat().takeIf(Float::isFinite) ?: 1f
                progress=if (p.duration>0.0 && p.time.isFinite())
                    (p.time/p.duration).coerceIn(0.0,1.0).toFloat() else 0f
                track=p.id
                this.spatial=spatial
            }
        }
        val instrument=deck
        if(instrument!=null && instrument.editing) {
            PlacementControls(instrument)
            return@Box
        }
        val chosen=inspected
        val available=instrument!=null && !instrument.busy && !instrument.loading
        val browse=(available || fault) && chosen==null
        Row(Modifier.align(Alignment.TopCenter).padding(top=16.dp).height(110.dp).lift(555)
            .slab(46).padding(horizontal=18.dp),verticalAlignment=Alignment.CenterVertically) {
            Action(wording("返回播放器","返回播放器","Back to player"),Glyph.BACK,
                wording("返回","返回","Back"),side=80,mark=32,textSize=30,bg=Frost) { nav.closeWindowContainer() }
            Spacer(Modifier.width(20.dp))
            for (option in options.keys) {
                val text = when(option) {
                    CabinetSource.PLAYLIST -> wording("歌单","歌單","Playlist")
                    CabinetSource.FAVORITES -> wording("收藏","收藏","Favorites")
                    CabinetSource.QUEUE -> wording("队列","佇列","Queue")
                    CabinetSource.SAMPLES -> wording("试听","試聽","Samples")
                }
                Action(text,text=text,selected=current==option,side=74,textSize=28,enabled=browse) {
                    if (browse) source=option
                }
            }
            Spacer(Modifier.width(18.dp))
            if(pages>1) {
                Action(wording("上一柜","上一櫃","Previous shelf"),Glyph.PREV,side=76,mark=31,enabled=browse) {
                    start=(page+pages-1)%pages
                }
                Label("${page+1} / $pages",27,Peach,true,maxScale=1.12f)
                Action(wording("下一柜","下一櫃","Next shelf"),Glyph.NEXT,side=76,mark=31,enabled=browse) {
                    start=(page+1)%pages
                }
            } else Label(wording("${albums.size} 张","${albums.size} 張","${albums.size} LPs"),28,Peach,true,maxScale=1.12f)
            Spacer(Modifier.width(20.dp))
            Action(wording("进入沉浸","進入沉浸","Enter scene"),Glyph.SPACE,
                wording("沉浸","沉浸","Scenes"),side=80,mark=32,textSize=30,solid=true) {
                Listening.enterAfterDeck=true
                nav.closeWindowContainer()
            }
        }
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom=34.dp).height(126.dp).lift(548)
            .slab(48).padding(horizontal=22.dp),verticalAlignment=Alignment.CenterVertically) {
            val inside=chosen!=null && (instrument?.albumSize ?: 0)>1
            if (chosen==null || inside) Action(
                if(inside) wording("专辑上一首","專輯上一首","Previous album track") else wording("上一首","上一首","Previous"),
                Glyph.PREV,side=72,mark=34,enabled=available && (inside || p.id.isNotEmpty())) {
                if (inside) instrument?.browseTrack(-1) else Listening.send("prev")
            }
            Action(wording("播放或暂停","播放或暫停","Play or pause"),if(p.playing && chosen==null) Glyph.PAUSE else Glyph.PLAY,
                solid=true,side=74,mark=36,enabled=available && (p.id.isNotEmpty() || visible.isNotEmpty())) {
                if(chosen!=null) {
                    deck?.putBack()
                    Listening.play(chosen)
                } else if(p.id.isEmpty()) visible.firstOrNull()?.songs?.firstOrNull()?.let(Listening::play)
                else Listening.send("toggle")
            }
            if (chosen==null || inside) Action(
                if(inside) wording("专辑下一首","專輯下一首","Next album track") else wording("下一首","下一首","Next"),
                Glyph.NEXT,side=72,mark=34,enabled=available && (inside || p.id.isNotEmpty())) {
                if (inside) instrument?.browseTrack(1) else Listening.send("next")
            }
            Spacer(Modifier.width(16.dp))
            val feedback=instrument?.hint.orEmpty()
            Column(Modifier.width(if(chosen!=null && depthEnabled) 253.dp else 415.dp)) {
                val number=if(inside && instrument!=null) "${instrument.numberInAlbum}/${instrument.albumSize}  " else ""
                Label(number+(chosen?.title ?: p.title.ifEmpty { sourceTitle }),32,Snow,true,maxScale=1.12f)
                Label(when {
                    fault -> wording("唱片柜加载失败","唱片櫃載入失敗","Collection unavailable")
                    instrument==null || instrument.loading -> wording("正在摆放唱片…","正在擺放唱片…","Loading records…")
                    catalog.isEmpty() -> wording("先在歌单中添加歌曲","先在歌單中新增歌曲","Add tracks to a playlist")
                    instrument.canDrop -> wording("松手播放","放手播放","Release to play")
                    chosen!=null && instrument.picoNotice.isNotEmpty() -> instrument.picoNotice
                    chosen!=null -> listOf(chosen.albumTitle(),chosen.artist).filter { it.isNotBlank() }.joinToString(" · ")
                    feedback.isNotBlank() -> feedback
                    else -> wording("点封面选曲，拖到转盘播放","點封面選曲，拖到轉盤播放","Tap to inspect · drop to play")
                },25,if(instrument?.canDrop==true) Peach else Pearl,maxScale=1.12f)
            }
            if (chosen!=null) {
                val mode=if (depthEnabled) instrument?.controlsMode ?: CoverMode.HIDDEN else CoverMode.HIDDEN
                if (mode!=CoverMode.HIDDEN) {
                    val activeStyle=if(mode==CoverMode.UNAVAILABLE) CoverStyle.FLAT else instrument?.coverStyle
                    for (style in CoverStyle.entries) {
                        val currentStyle=activeStyle==style
                        val name=when {
                            style==CoverStyle.FLAT -> wording("平面封面","平面封面","Flat cover")
                            style==CoverStyle.SOFT -> wording("轻柔立体封面","輕柔立體封面","Subtle relief")
                            style==CoverStyle.PICO -> wording("PICO 系统立体封面","PICO 系統立體封面","PICO stereo cover")
                            else -> wording("增强立体封面","增強立體封面","Enhanced 3D cover")
                        }
                        Box(Modifier.width(if(style==CoverStyle.PICO) 112.dp else if(style==CoverStyle.DEEP) 108.dp else 86.dp),contentAlignment=Alignment.Center) {
                            Action(name,text=style.label,side=72,textSize=if(style==CoverStyle.PICO) 22 else 26,
                                selected=currentStyle,bg=Frost,enabled=available &&
                                    (mode!=CoverMode.UNAVAILABLE || style==CoverStyle.PICO) &&
                                    (style!=CoverStyle.DEEP || instrument?.canEnhance==true)) {
                                instrument?.chooseCover(style)
                            }
                        }
                    }
                }
                if (chosen.later<0) Action(wording("加入队列","加入佇列","Add to queue"),Glyph.PLUS,side=72,mark=31,enabled=available) {
                    deck?.putBack()
                    Listening.send("later",chosen.id,chosen.list)
                }
                Action(wording("放回唱片","放回唱片","Return sleeve"),Glyph.BIN,side=72,mark=30,bg=Frost,enabled=available) {
                    deck?.putBack()
                }
            }
            Spacer(Modifier.width(18.dp))
            Action(wording("唱机空间音频","唱機空間音訊","Spatial turntable audio"),Glyph.VOLUME,
                wording("空间音频","空間音訊","Spatial audio"),selected=spatial,side=78,mark=30,textSize=28) {
                AudioOptions.spatial=!spatial
                AudioOptions.save(ctx)
            }
            Spacer(Modifier.width(12.dp))
            if(chosen==null) Action(wording("唱机已锁定，调整摆放","唱機已鎖定，調整擺放","Turntable locked, edit placement"),
                Glyph.LOCK,wording("调整摆放","調整擺放","Position"),bg=Frost,side=78,mark=30,textSize=28,
                enabled=available) { instrument?.edit() }
        }
    }
}
