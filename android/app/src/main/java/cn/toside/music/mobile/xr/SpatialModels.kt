package cn.toside.music.mobile.xr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import cn.toside.music.mobile.BuildConfig
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.lifecycle.Cancellable
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.pow

val Entity.pose: TransformComponent get() = components[TransformComponent::class.java]
    ?: TransformComponent().also { components.set(it) }

fun Entity.place(x: Float, y: Float, z: Float, pitch: Float=0f, yaw: Float=0f, roll: Float=0f): Entity {
    pose.position = Vector3(x,y,z)
    pose.eulerAngles = EulerAngles(pitch,yaw,roll)
    return this
}

fun linearColor(rgb: Int): Color4 {
    fun channel(shift: Int) = (((rgb shr shift) and 255)/255f).pow(2.2f)
    return Color4(channel(16),channel(8),channel(0),1f)
}

// On OS-driven surface loss, one invalid native handle must not prevent
// cancellation of the rest of the subscriptions and GPU resources.
internal inline fun releaseSpatial(label: String, block: () -> Unit) {
    try {
        block()
    } catch (e: Exception) {
        Log.w("LXStage","Could not release $label",e)
    }
}

// Keep just the mesh alive while the render client drains submitted writes.
// This queue must outlive the cancelled composition. Never retain the scene,
// its context, or the vertex and colour arrays, and never wait on the UI thread.
private object MeshRetirement {
    private val main = Handler(Looper.getMainLooper())

    fun schedule(mesh: MeshResource, delayMs: Long) {
        val release = Runnable {
            releaseSpatial("retired mesh") {
                if (mesh.valid) {
                    mesh.close()
                    Listening.log("mesh retired")
                } else Listening.log("mesh invalidated before retirement")
            }
        }
        if (!main.postDelayed(release, delayMs)) release.run()
    }
}

// A cancelled upload can still be inside the synchronous platform call.
// Serialize surface replacements before allocating a 32 MiB bitmap.
private val skyUploadMutex = Mutex()
private var textureRequiresMain = false  // Only read or changed on the main thread.

private fun Exception.requiresMainThread(): Boolean {
    val causes = generateSequence<Throwable>(this) { it.cause }.take(8)
    if (causes.any { it is CancellationException || it is Error }) return false
    return causes.any {
        val message = it.message.orEmpty().lowercase()
        Regex("""\b(?:(?:must|can only) (?:be )?(?:called |run |created |invoked )?(?:on|from)|only on|requires) (?:the )?(?:main|ui) thread\b""")
            .containsMatchIn(message)
    }
}

/** One owner per SpatialView. Native resources must outlive their entities. */
internal open class SpatialModels(val context: Context, view: SpatialViewContent? = null) {
    private var host: SpatialViewContent? = null
    protected val content: SpatialViewContent get() = checkNotNull(host)
    val root = Entity()
    private val owned = ArrayList<Resource>()
    private val subscriptions = ArrayList<Cancellable>()
    protected open val pacing: MeshUploadPacer? get() = null
    var closed = false
        private set

    init { if (view != null) attach(view) }
    fun attach(view: SpatialViewContent) {
        check(!closed && host == null)
        view.addEntity(root)
        host=view
    }
    protected fun <T : Resource> own(r: T): T { owned.add(r); return r }
    // The view can invalidate its local meshes before onDispose. Dynamic
    // writes may still be in the renderer's queue at that point. Take explicit
    // ownership before handing a stream to the first ModelEntity. Static
    // resources remain view-local. Every path, including load cancellation,
    // still closes the owned mesh below.
    protected fun ownStream(mesh: MeshResource): MeshResource {
        checkNotNull(pacing)
        own(mesh)
        mesh.toGlobal()
        return mesh
    }
    protected fun register(c: Cancellable) { subscriptions.add(c) }
    protected fun group(parent: Entity=root) = Entity().also { parent.addChild(it) }

    suspend fun model(name: String, parent: Entity = root): Entity {
        val loaded = context.assets.open("space/$name.glb").use {
            Entity.loadSuspend(it, ModelFormat.GLTF)
        }
        if (closed) {
            loaded.destroy()
            throw kotlinx.coroutines.CancellationException("Spatial window closed")
        }
        parent.addChild(loaded)
        return loaded
    }

    protected open fun skyMesh(model: MeshModel, box: BoundingBox, name: String): MeshResource =
        own(MeshResource.createWithMeshModel(model,box,name))

    protected suspend fun sky(water: Boolean): UnlitMaterial = skyUploadMutex.withLock {
        currentCoroutineContext().ensureActive()
        if (closed) throw CancellationException("Stage closed")
        val (geometry, pixels) = SkyShell.read(context, water)
        if (closed) throw CancellationException("Stage closed")
        val start = SystemClock.elapsedRealtime()
        val shell = skyMesh(geometry,
            BoundingBox(Vector3(0f,if(water) WaveField.WATER_LEVEL else -1.07f,0f),Vector3(48f)), if(water) "mirror" else "coast")
        Listening.log("sky shell ms=${SystemClock.elapsedRealtime()-start}")
        val texture = stillTexture(pixels,"sky")
        check(root.valid && shell.valid) { "Sky shell unavailable after upload" }
        val material = ink(0xffffff).apply { setBaseColorTexture(texture) }
        root.addChild(ModelEntity(shell,material))
        Listening.log("sky upload ms=${SystemClock.elapsedRealtime()-start}")
        material
    }

    private suspend fun stillTexture(pixels: Bitmap, source: String, mipmaps: Boolean=false): TextureResource {
        // Keep a handle outside withContext. Cancellation on the way back to
        // Main can discard its result after the platform has created it.
        var pending: TextureResource? = null
        // Distant domes have a fixed angular scale. An inspected cover can
        // get smaller or tilt away, so filter it like its original artwork.
        fun create() {
            val start = SystemClock.elapsedRealtime()
            pending = TextureResource.create(pixels,TextureCreateOption().apply {
                if (!mipmaps) mipmapMode = TextureMipmapMode.NONE
                colorSpace = TextureColorSpace.RAW
            })
            Listening.log("$source texture ms=${SystemClock.elapsedRealtime()-start} main=${Looper.myLooper() == Looper.getMainLooper()}")
        }
        try {
            if (!textureRequiresMain) {
                try {
                    withContext(Dispatchers.IO) { create() }
                } catch (failure: Exception) {
                    if (pending != null || !failure.requiresMainThread()) throw failure
                    textureRequiresMain = true
                    Log.w("LXStage","Texture upload requires the main thread on this system",failure)
                }
            }
            currentCoroutineContext().ensureActive()
            if (closed) throw CancellationException("Scene closed during $source upload")
            check(root.valid) { "Scene unavailable after $source upload" }
            if (pending==null) create()
            val texture = checkNotNull(pending)
            check(texture.valid) { "Texture unavailable" }
            own(texture)
            pending = null
            return texture
        } finally {
            pending?.let { texture ->
                releaseSpatial("unclaimed $source texture") { if (texture.valid) texture.close() }
            }
        }
    }

    protected fun ink(color: Int): UnlitMaterial = own(UnlitMaterial.create(BlendingMode.OPAQUE)).apply {
        setBaseColor(linearColor(color))
        setCullingMode(MaterialCullingMode.NONE)
    }

    protected fun hitBox(node: Entity, size: Vector3) {
        val shape = own(ShapeResource.createBox(size))
        val material = own(PhysicsMaterialResource())
        node.components.set(InteractableComponent())
        node.components.set(CollisionComponent(collisionShape=listOf(shape), physicsMaterial=material))
    }

    // Explicit XY UVs keep the entire original square artwork in view.
    protected fun square(side: Float): MeshResource {
        val h=side/2
        val mesh = MeshModel(
            positions=listOf(Vector3(-h,-h,0f), Vector3(h,-h,0f), Vector3(h,h,0f), Vector3(-h,h,0f)),
            triangleIndices=listOf(0,1,2,0,2,3),
            normals=List(4) { Vector3(0f,0f,1f) },
            uv0=listOf(Vector2(0f,0f),Vector2(1f,0f),Vector2(1f,1f),Vector2(0f,1f))
        )
        return own(MeshResource.createWithMeshModel(mesh,BoundingBox(Vector3(0f),Vector3(h,h,.001f)),"sleeve"))
    }

    private val coverTextures = java.util.IdentityHashMap<Material, TextureResource>()
    protected suspend fun bindStereo(target: VideoMaterial, pair: Bitmap) {
        replaceArt(target,stillTexture(pair,"pico-pair"))
    }
    protected fun bindArt(target: UnlitMaterial, bitmap: Bitmap) {
        if (closed) throw CancellationException("Deck closed")
        val texture = own(TextureResource.create(bitmap,TextureCreateOption().apply {
            colorSpace = TextureColorSpace.RAW
        }))
        replaceArt(target,texture)
    }

    protected suspend fun bindFocusArt(target: UnlitMaterial, bitmap: Bitmap) {
        if (closed) throw CancellationException("Deck closed")
        replaceArt(target,stillTexture(bitmap,"cover",mipmaps=true))
    }

    @OptIn(com.pico.spatial.core.annotation.ExperimentalSpatialApi::class)
    private fun replaceArt(target: Material, texture: TextureResource) {
        try {
            when (target) {
                is UnlitMaterial -> target.setBaseColorTexture(texture)
                is VideoMaterial -> target.setTexture(texture)
                else -> error("Unsupported cover material")
            }
        } catch (e: Exception) {
            owned.remove(texture)
            releaseSpatial("unbound cover") { if (texture.valid) texture.close() }
            throw e
        }
        // Never retain textures for all pages a listener has visited.
        coverTextures.put(target,texture)?.let { old ->
            owned.remove(old)
            releaseSpatial("replaced jacket") { if (old.valid) old.close() }
        }
    }

    /** Remote artwork never blocks picking up a sleeve, changing page or playing. */
    protected suspend fun loadCover(target: UnlitMaterial, uri: String): Bitmap? {
        if (uri.isBlank() || closed) return null
        try {
            val bitmap = withTimeoutOrNull(8_000L) {
                withContext(Dispatchers.IO) {
                    val request=ImageRequest.Builder(context).data(uri).size(512,512).allowHardware(false).build()
                    val result = context.imageLoader.execute(request) as? SuccessResult
                    (result?.drawable as? BitmapDrawable)?.bitmap
                }
            } ?: return null
            currentCoroutineContext().ensureActive()
            if (closed) return null
            bindArt(target, bitmap)
            return bitmap
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            // Leave the titled sleeve in place, including when a file or permission vanished.
            Listening.log("cover unavailable ${error.javaClass.simpleName}")
            return null
        }
    }

    open fun close() {
        if(closed) return
        closed=true
        subscriptions.forEach { releaseSpatial("scene subscription") { it.cancel() } }
        subscriptions.clear()
        val previous=host
        host=null
        val pacer=pacing
        val grace=pacer?.retirementMillis(java.lang.System.nanoTime()) ?: 0L
        if (BuildConfig.XR_LAB && pacer!=null) {
            val meshes=owned.filterIsInstance<MeshResource>()
            Listening.log("mesh detach ${javaClass.simpleName} valid=${meshes.count { it.valid }}/${meshes.size} graceMs=$grace")
        }
        releaseSpatial("scene attachment") { if(root.valid) previous?.removeEntity(root) }
        releaseSpatial("scene root") { if(root.valid) root.destroy() }
        for(r in owned.asReversed()) releaseSpatial("render resource") {
            if (r.valid) {
                if (grace>0 && r is MeshResource) MeshRetirement.schedule(r,grace)
                else r.close()
            } else if (pacer!=null && r is MeshResource) Listening.log("mesh invalidated at detach")
        }
        coverTextures.clear()
        owned.clear()
    }
}
