package cn.toside.music.mobile.xr

import android.content.Context
import android.os.Debug
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.toside.music.mobile.BuildConfig
import cn.toside.xr.audio.RoomMix
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.AnchorEntity
import com.pico.spatial.core.ecs.anchor.AnchorTarget
import com.pico.spatial.core.ecs.event.SceneEvents
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.content.SpatialView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.*

// Heap telemetry deliberately separates Java and native allocations. GPU
// allocations still require device profiling. Never force a GC at a transition.
private var liveWorlds=0

private fun stageMemory(event: String) {
    if (!BuildConfig.XR_LAB) return
    val runtime=Runtime.getRuntime()
    val heap=(runtime.totalMemory()-runtime.freeMemory())/1024
    val native=Debug.getNativeHeapAllocatedSize()/1024
    Listening.log("sceneMemory event=$event worlds=$liveWorlds javaKiB=$heap nativeKiB=$native")
}

internal class Environment(ctx: Context, val kind: Scene) : SpatialModels(ctx) {
    val words=StageWords(ctx,kind)
    private val measurements=if(BuildConfig.XR_LAB) SceneMeasurements() else null
    private var lastUpdate=0L
    var animate = false
        set(value) {
            if (field && !value) {
                measurements?.flush()?.let { Listening.log("sceneUpdate $kind $it") }
                lastUpdate=0L
                rhythm.reset()
            }
            field = value
        }
    var audible = false
    private var time = 0f
    private val rhythm = RhythmDrive()
    private var lastTrack = ""
    private var skyTint: UnlitMaterial? = null
    private var shade = -1
    private var flight: HyperFlight? = null
    private var flock: LakeFlock? = null
    private var travel = 0f
    private lateinit var route: RailRoute
    private var clouds: LakeSky?=null
    private var windowLight: WindowLight?=null
    private var sunlight: CabinSun?=null
    private var lake: LakeSurface?=null
    private var meterTime = 0f

    init { if(BuildConfig.XR_LAB) liveWorlds++ }

    suspend fun build() {
        root.enabled=false
        when(kind) {
            Scene.TRAIN -> {
                skyTint=sky(false)
                val cabin=group().place(.19f,-.025f,-.88f)
                val direct=CabinSun(context)
                sunlight=direct
                try { direct.build(cabin) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    Log.w("LXStage","Using static cabin fallback",e)
                    direct.close()
                    sunlight=null
                    model("local_line",cabin)
                    model("seat",cabin)
                    model("maple",cabin)
                }
                route=RailRoute()
                route.build(this)
                val window=WindowLight(context)
                windowLight=window
                window.build()
                root.addChild(window.root)
            }
            Scene.RAIN -> {
                val sky=LakeSky(context)
                clouds=sky
                sky.build()
                root.addChild(sky.root)
                model("ridge")
            }
            Scene.HYPER -> {
                val tunnel=HyperFlight(context)
                flight=tunnel
                tunnel.build()
                root.addChild(tunnel.root)
            }
        }
        if (kind!=Scene.HYPER) {
            val birds=LakeFlock(context,coastal=kind==Scene.TRAIN)
            flock=birds
            try {
                birds.build()
                root.addChild(birds.root)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                birds.close()
                flock=null
                Log.w("LXStage","Birds unavailable",e)
            }
            val water=LakeSurface(context,kind==Scene.TRAIN)
            lake=water
            try {
                water.build()
                root.addChild(water.root)
            } catch (e: CancellationException) { throw e }
            catch(e: Exception) {
                water.close()
                lake=null
                Log.w("LXStage","Water surface unavailable",e)
            }
        }
        val beforeWords=System.nanoTime()
        words.build()
        root.addChild(words.root)
        render(.001f)
        if (BuildConfig.XR_LAB) Listening.log("scene captions built $kind ms=${(System.nanoTime()-beforeWords)/1_000_000}")
    }

    override fun close() {
        if (closed) return
        animate=false
        lake?.close()
        clouds?.close()
        sunlight?.close()
        windowLight?.close()
        flock?.close()
        flight?.close()
        // A suspend frame may still reference the outgoing Environment.
        // Drop its arrays and lookup tables before decoding another world.
        lake=null
        clouds=null
        sunlight=null
        windowLight=null
        flock=null
        flight=null
        skyTint=null
        words.close()
        super.close()
        if(BuildConfig.XR_LAB) liveWorlds--
    }

    fun show(view: SpatialViewContent, gate: StageExitGate) {
        attach(view)
        register(content.subscribe(eventType=SceneEvents.Update::class.java) { event ->
            // Both dynamic meshes already have initial data. While the portal
            // warms at pinhead size, let its resource bindings finish first.
            val exit=Surround.exitGate
            if (exit!==gate) return@subscribe
            if (gate.closing) {
                gate.frame(!closed && kind==(Surround.actual ?: Surround.destination))
            } else if(animate && !closed && !Surround.backgrounded && (Surround.arriving || Surround.actual!=null)) {
                if (measurements==null) render(event.deltaTime)
                else {
                    val start=System.nanoTime()
                    if (lastUpdate!=0L && start-lastUpdate>50_000_000L) {
                        Listening.log("scene gap $kind us=${(start-lastUpdate)/1000L} target=${Surround.destination} arriving=${Surround.arriving}")
                    }
                    lastUpdate=start
                    val cpu=Debug.threadCpuTimeNanos()
                    render(event.deltaTime)
                    val cpuNs=Debug.threadCpuTimeNanos()-cpu
                    measurements.add(RhythmOptions.mode.name,audible && Listening.player.volume>0,AudioOptions.mix,
                        start,System.nanoTime()-start,cpuNs)?.let { Listening.log("sceneUpdate $kind $it") }
                }
            }
        })
    }

    private fun render(delta: Float) {
        val dt=delta.coerceIn(0f,.05f)
        time+=dt
        val player=Listening.player
        if(lastTrack!=player.id) {
            rhythm.reset()
            lastTrack=player.id
        }
        val mode=RhythmOptions.mode
        rhythm.advance(dt, audible && player.volume > 0, mode.strength)
        if(animate) {
            lake?.flow(time,rhythm)
            flock?.fly(time)
        }
        words.animate(dt,rhythm.mid,audible)
        if(rhythm.kick) Listening.log("rhythm kick $kind mode=$mode peak=${rhythm.crest} sceneTime=$time")
        meterTime+=dt
        if(meterTime>4) {
            Listening.log("stage $kind music=$audible energy=${rhythm.energy} low=${rhythm.low} " +
                "mid=${rhythm.mid} high=${rhythm.high} swell=${rhythm.swell} mode=$mode mix=${RoomMix.ambienceGain}")
            meterTime=0f
        }
        when(kind) {
            Scene.TRAIN -> {
                // Casters, the moving sunlight boundary and all exterior layers
                // share one continuous railway coordinate. Never move the seat.
                travel=(travel+dt*2.86f)%72f
                val transmission=if(animate) sunlight?.sample(travel) ?: 1f else 1f
                route.move(travel,time,dt)
                windowLight?.render(time,dt,rhythm,transmission)
                // Warm only the distant clouds, never the listener's entire
                // view. Changes here follow the slow section envelope.
                val band=(rhythm.swell*64f).roundToInt()
                if(shade!=band) {
                    shade=band
                    val level=band/64f
                    skyTint?.setBaseColor(Color4(1f+.10f*level,1f+.04f*level,1f-.11f*level,1f))
                }
            }
            Scene.RAIN -> {
                // Both halves of the distant sky share the same gentle wind.
                // The nearby ridge, water plane, lyrics and listener stay put.
                if(animate) clouds?.drift(time,rhythm.mid)
            }
            Scene.HYPER -> flight?.advance(dt,rhythm)
        }
    }
}

internal object Surround {
    var visible by mutableStateOf(false)
    var height by mutableStateOf<StageHeight?>(null)
    var exitGate by mutableStateOf<StageExitGate?>(null)
    var resumeCount by mutableIntStateOf(0)
    // A PICO mixed stage can be stopped while still mounted. Its dock lives
    // in the main window, whose lifecycle is independent of the stage.
    var backgrounded by mutableStateOf(false)
    var arriving by mutableStateOf(false)
    var preparing by mutableStateOf(false)
    var cancelOnEntry by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var actual by mutableStateOf<Scene?>(null)
    // Persist a destination only after its reveal finishes. A failed choice
    // stays available for retry without replacing the listener's last room.
    var requested by mutableStateOf<Scene?>(null)
    val destination get() = requested ?: AudioOptions.scene
    var failure by mutableStateOf(false)
    var retry by mutableIntStateOf(0)
    // A cancelled job can finish disk work after another scene has opened.
    // Only the current owner may publish loading, arrival or failure state.
    var owner: Any? = null
}

@Composable internal fun MusicStage() {
    val ctx=LocalContext.current
    val stageGate=remember { StageExitGate() }
    var content by remember { mutableStateOf<SpatialViewContent?>(null) }
    // A cancelled GLB read can still be completing in the SDK. Wait for
    // its finally block before beginning another full-size allocation.
    val loads=remember { Mutex() }
    var backdrop by remember { mutableStateOf<StageBackdrop?>(null) }
    var anchor by remember { mutableStateOf<AnchorEntity?>(null) }
    val height = remember { StageHeight(ctx) }
    val selected=Surround.destination
    var shown by remember { mutableStateOf<Environment?>(null) }
    var building by remember { mutableStateOf<Environment?>(null) }
    var opening by remember { mutableStateOf<Environment?>(null) }
    var aperture by remember { mutableStateOf<PortalArrival?>(null) }
    AdjustStageHeight(height, shown, anchor)
    val player=Listening.player
    val sound=player.playing
    val cue=if(AudioOptions.words) currentCue(player,Listening.lines) else null
    LaunchedEffect(shown,opening,cue,Surround.loading) {
        try {
            if (!Surround.loading || opening!=null) (opening ?: shown)?.words?.update(cue)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            Log.w("LXStage","Could not display lyrics",e)
        }
    }
    val mix=AudioOptions.mix
    val actual=Surround.actual

    fun releaseStageView() {
        val ownsStage=Surround.exitGate===stageGate
        if(ownsStage) Surround.owner=null
        aperture?.close()
        aperture=null
        building?.close()
        building=null
        opening?.close()
        opening=null
        backdrop?.close()
        backdrop=null
        if(ownsStage) RoomMix.setAmbience(RoomMix.NONE)
        val previous=content
        anchor?.let { eye ->
            releaseSpatial("camera anchor attachment") { if(eye.valid) previous?.removeEntity(eye) }
            releaseSpatial("camera anchor") { if(eye.valid) eye.destroy() }
        }
        anchor=null
        shown?.close()
        shown=null
        height.bind(null)
        if(!ownsStage) return
        Surround.actual=null
        Surround.arriving=false
        Surround.failure=false
        Surround.loading=false
    }

    val lifecycle=LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val listener=LifecycleEventObserver { _,event ->
            if (Surround.exitGate!==stageGate) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    height.cancelAdjustment()
                    Surround.backgrounded=true
                    // A transient stop can be followed by ON_START on the
                    // same container. Never replay a switch cancelled by Back.
                    // Keep the initial destination chosen in settings intact.
                    if (Surround.exitGate?.closing==true) Surround.requested=null
                    RoomMix.setAmbience(RoomMix.NONE)
                    Listening.log("stage stopped")
                }
                Lifecycle.Event.ON_START -> if(Surround.backgrounded) {
                    Surround.resumeCount++
                    Surround.backgrounded=false
                    Surround.retry++
                    Listening.log("stage restarted")
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(listener)
        onDispose { lifecycle.removeObserver(listener) }
    }
    DisposableEffect(Unit) {
        Surround.exitGate=stageGate
        Surround.owner=null
        Surround.actual=null
        Surround.failure=false
        Surround.arriving=false
        Surround.loading=false
        Surround.backgrounded=false
        Surround.height=height
        Surround.visible=true
        Surround.preparing=false
        stageMemory("entered")
        Listening.log("stage entered")
        onDispose {
            releaseStageView()
            if(Surround.exitGate===stageGate) {
                Surround.exitGate=null
                Surround.height=null
                stageMemory("exit")
                Surround.requested=null
                Surround.cancelOnEntry=false
                Surround.backgrounded=false
                Surround.visible=false
                Listening.log("stage exited")
            }
        }
    }

    LaunchedEffect(actual) {
        if(BuildConfig.XR_LAB && actual!=null) {
            val placed=shown
            delay(800)
            // Observation only. Never correct a displayed scene because a
            // provider returned late, or because its surface was resumed.
            if(placed!=null && shown===placed && !placed.closed && placed.root.valid &&
                Surround.exitGate===stageGate && !Surround.loading && !Surround.backgrounded &&
                height.manualChanges==0 && !height.calibrating) {
                Listening.log("view height stable scene=$actual rootY=${placed.root.pose.position.y}")
            }
            delay(1200)
            if (Surround.exitGate===stageGate && Surround.actual==actual && !Surround.loading) stageMemory("steady-$actual")
        }
    }

    SpatialView(initial={ view,_ ->
        if(content!==view) {
            // The OS may replace a surface on resume without disposing the
            // composition. No entity owned by the old view can be reused.
            if(content!=null) {
                releaseStageView()
                if (Surround.exitGate===stageGate) stageMemory("surfaceReset")
            }
            content=view
        }
    })
    SideEffect {
        if(Surround.exitGate!==stageGate) return@SideEffect
        shown?.audible=sound
        opening?.audible=sound
        RoomMix.setAmbience(if(mix && actual!=null && !Surround.backgrounded && !Surround.loading) actual.ordinal+1 else RoomMix.NONE)
    }
    val retry = Surround.retry
    LaunchedEffect(content,selected,retry,Surround.backgrounded) {
        if (Surround.backgrounded) return@LaunchedEffect
        val target=content ?: return@LaunchedEffect
        val entered=android.os.SystemClock.elapsedRealtime()
        val owner=Any()
        fun current() = Surround.exitGate===stageGate && !Surround.backgrounded && Surround.owner===owner && content===target &&
            Surround.destination==selected && Surround.retry==retry
        suspend fun requireCurrentView() {
            // A late Back can arrive between the last expansion frame and
            // the unmask. Do not commit the new scene during the OS fade.
            val gate=Surround.exitGate
            if (gate?.closing==true) gate.awaitDecision {
                if (!current()) throw CancellationException("Stage closing")
                withFrameNanos { }
            }
            ensureActive()
            if (!current()) throw CancellationException("Stage view or request replaced")
        }
        loads.withLock {
            ensureActive()
            if (Surround.exitGate!==stageGate) return@withLock
            Surround.owner=owner
            Surround.failure=false
            val previous=shown
            var portal: PortalArrival?=null
            var candidate: Environment?=null
            try {
                requireCurrentView()
                if(previous?.kind==selected) {
                    // Same surface after resume or a redundant selection.
                    previous.animate=true
                    Surround.requested=null
                    return@withLock
                }
                Surround.loading=true
                Surround.arriving=false
                if (anchor?.valid!=true) {
                    val eye=AnchorEntity(AnchorTarget.createCameraTarget())
                    try {
                        target.addEntity(eye)
                        anchor=eye
                    } catch (failure: Exception) {
                        releaseSpatial("failed camera anchor") { if (eye.valid) eye.destroy() }
                        throw failure
                    }
                }
                if (previous!=null) {
                    // Stop writes immediately. After a short fade to the
                    // untextured horizon, release all GLBs, textures, frame
                    // subscriptions and CPU streams before building the next.
                    previous.animate=false
                    val curtain=StageBackdrop(ctx,previous.kind)
                    try {
                        curtain.build()
                        curtain.attach(target)
                        curtain.cover(anchor,height.origin,::requireCurrentView)
                        requireCurrentView()
                        previous.root.enabled=false
                        backdrop=curtain
                    } finally {
                        if (backdrop!==curtain) curtain.close()
                    }
                    shown=null
                    Surround.actual=null
                    height.cancelAdjustment()
                    previous.close()
                    stageMemory("unloaded-${previous.kind}")
                }
                // Let the loading control appear and let the renderer retire
                // the old attachment before asking for a new panoramic texture.
                withFrameNanos { }
                requireCurrentView()
                val scene=Environment(ctx,selected)
                candidate=scene
                building=scene
                scene.build()
                requireCurrentView()
                val window=PortalArrival(ctx)
                portal=window
                aperture=window
                window.prepare(selected)
                requireCurrentView()
                val eye=anchor
                scene.words.hide()
                scene.show(target,stageGate)
                opening=scene
                building=null
                scene.audible=Listening.player.playing
                window.attach(target)
                val prior=height.origin
                window.prime(scene.root,prior ?: StageEye.fallback)
                val reading=measureEye(eye,prior?.yaw ?: 0f,backdrop==null,::requireCurrentView)
                requireCurrentView()
                // One immutable eye and trim snapshot drives both the stage
                // and the aperture. This is the only automatic root write.
                val placement=StagePlacement.lock(selected,reading,prior,height.trim(selected))
                val base=placement.eye
                val pose=scene.root.pose
                pose.position=Vector3(base.x,placement.rootY,base.z)
                pose.eulerAngles=EulerAngles(0f,base.yaw,0f)
                Listening.log("view height entry scene=$selected locked=${placement.tracked} eyeY=${base.y} trim=${placement.trimCm} rootY=${placement.rootY}")
                Listening.log("stage loaded $selected ms=${android.os.SystemClock.elapsedRealtime()-entered}")
                window.reveal(placement,eye,backdrop?.from,::requireCurrentView,scene.words::unveil) {
                    scene.animate=true
                    Surround.arriving=true
                }
                requireCurrentView()
                window.finishReveal(::requireCurrentView)
                requireCurrentView()
                // The destination has been unmasked in both eyes. Only this
                // branch can write the last good choice and eye placement.
                AudioOptions.revealed(ctx,selected)
                height.bind(placement)
                if(BuildConfig.XR_LAB) Listening.log("view height shown scene=$selected rootY=${scene.root.pose.position.y}")
                shown=scene
                candidate=null
                Surround.actual=selected
                Surround.requested=null
                backdrop?.close()
                backdrop=null
                stageMemory("ready-$selected")
                Listening.log("stage ready $selected ms=${android.os.SystemClock.elapsedRealtime()-entered}")
            } catch(e: CancellationException) {
                throw e
            } catch(e: Exception) {
                if (current()) {
                    requireCurrentView()
                    Surround.requested=selected
                    Surround.failure=true
                    // Leave the last successful choice intact on a switch.
                    // The dock offers a retry, another scene or passthrough.
                    if (backdrop==null && shown==null) AudioOptions.failed(ctx,selected)
                }
                Log.e("LXStage","Failed to open $selected",e)
            } finally {
                candidate?.let { scene ->
                    scene.animate=false
                    releaseSpatial("cancelled destination") { if(scene.root.valid) scene.root.enabled=false }
                }
                releaseSpatial("arrival window") { portal?.close() }
                releaseSpatial("unfinished scene") { candidate?.close() }
                if(Surround.owner===owner) {
                    opening=null
                    aperture=null
                    building=null
                    if (shown===previous && previous!=null && !previous.closed) previous.animate=true
                    Surround.loading=false
                    Surround.arriving=false
                    Surround.owner=null
                }
            }
        }
    }
}

@Composable internal fun StageDock(modifier: Modifier, exit: () -> Unit) {
    if(Surround.arriving || Surround.loading) return
    val ctx=LocalContext.current
    val p=Listening.player
    Column(modifier, horizontalAlignment=Alignment.CenterHorizontally) {
        var tucked by remember { mutableStateOf(false) }
        var picking by remember { mutableStateOf(false) }
        var adjusting by remember { mutableStateOf(false) }
        val height=Surround.height
        val activeScene=Surround.actual
        val canAdjust=height!=null && activeScene!=null && !Surround.failure && !Surround.loading
        BackHandler(picking || adjusting) { picking=false; adjusting=false }
        if(tucked && !Surround.failure) {
            Action(wording("展开播放控制","展開播放控制","Show controls"),Glyph.MORE,side=60,
                bg=RoomTheme.colors.surface.copy(alpha=.82f)) { tucked=false }
            return@Column
        }
        if(Surround.failure) {
            val name=Surround.destination.label
            val text=wording("${name}载入失败","${name}載入失敗","Couldn’t load $name")
            Row(Modifier.widthIn(max=840.dp).slab(28).padding(horizontal=26.dp,vertical=11.dp),
                verticalAlignment=Alignment.CenterVertically) {
                Label(text,23,Snow,true)
                Spacer(Modifier.width(18.dp))
                val retry=wording("重试","重試","Retry")
                Action(retry,text=retry,solid=true) { Surround.retry++ }
            }
            Spacer(Modifier.height(16.dp))
        }
        val rhythmName=wording("音乐律动","音樂律動","Music response")
        val mode=RhythmOptions.mode
        if (adjusting && canAdjust) {
            HeightControls(checkNotNull(height),checkNotNull(activeScene))
            Spacer(Modifier.height(13.dp))
        } else if (picking) {
            Row(Modifier.height(80.dp).slab(40).padding(start=25.dp,end=12.dp),
                verticalAlignment=Alignment.CenterVertically) {
                Label(rhythmName,20,Pearl)
                Spacer(Modifier.width(23.dp))
                RhythmChoices { picking=false }
            }
            Spacer(Modifier.height(13.dp))
        }
        Row(Modifier.height(86.dp).slab(42).padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
            Action(wording("退出沉浸","退出沉浸","Exit immersion"),Glyph.BACK,wording("透视","透視","Exit"),bg=Frost) {
                exit()
            }
            Spacer(Modifier.width(16.dp))
            for(type in Scene.entries) {
                Action(type.label,text=type.label,selected=type==Surround.actual) {
                    if (Surround.exitGate?.closing==true) return@Action
                    picking=false
                    adjusting=false
                    if (Surround.failure && type==Surround.destination) Surround.retry++
                    else if (type!=Surround.actual || Surround.failure) Surround.requested=type
                }
            }
            Spacer(Modifier.width(16.dp))
            Action(wording("沉浸歌词","沉浸歌詞","Lyrics"),if(RoomTheme.locale=="en_us") null else Glyph.NOTE,
                wording("歌词","歌詞","Lyrics"),selected=AudioOptions.words) {
                AudioOptions.words=!AudioOptions.words
                AudioOptions.save(ctx)
            }
            Spacer(Modifier.width(8.dp))
            Action(wording("场景混音","場景混音","Ambience"),null,
                if(AudioOptions.mix) wording("混音开","混音開","Mix on") else wording("混音关","混音關","Mix off"),
                selected=AudioOptions.mix,bg=Frost) {
                AudioOptions.mix=!AudioOptions.mix
                AudioOptions.save(ctx)
            }
            Spacer(Modifier.width(8.dp))
            Action(wording("调整视角高度","調整視角高度","Adjust eye height"),
                text=wording("视高","視高","Height"),selected=adjusting,bg=Frost,enabled=canAdjust) {
                picking=false
                adjusting=!adjusting
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.width(if(RoomTheme.locale=="en_us") 166.dp else 182.dp),propagateMinConstraints=true) {
                Action("$rhythmName · ${mode.label}",Glyph.WAVE,
                    wording("律动 · ","律動 · ","")+mode.label,selected=picking,bg=Frost) {
                    adjusting=false
                    picking=!picking
                }
            }
            Spacer(Modifier.width(14.dp))
            Action(wording("上一首","上一首","Previous"),Glyph.PREV,enabled=p.id.isNotEmpty()) { Listening.send("prev") }
            Action(if(p.playing) wording("暂停","暫停","Pause") else wording("播放","播放","Play"),
                if(p.playing) Glyph.PAUSE else Glyph.PLAY,
                solid=true,side=62) { Listening.send("toggle",list=Listening.archive.selected) }
            Action(wording("下一首","下一首","Next"),Glyph.NEXT,enabled=p.id.isNotEmpty()) { Listening.send("next") }
            Action(wording("收起控制条","收起控制列","Hide controls"),Glyph.DROP) { picking=false; adjusting=false; tucked=true }
        }
    }
}
