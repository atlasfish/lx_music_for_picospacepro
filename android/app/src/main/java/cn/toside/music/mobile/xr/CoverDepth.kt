package cn.toside.music.mobile.xr

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import java.lang.ref.WeakReference
import java.nio.channels.FileChannel
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

internal class CoverDisplay(val field: CoverField, val enhanced: EnhancedArt? = null)
internal class EnhancedArt(val geometry: CoverLayers, val back: Bitmap, val subject: Bitmap?)

/**
 * Work is submitted only after the tap animation settles. One serial worker owns
 * the native session. Rapid taps cancel both queued and in-flight work.
 * Only the small height field goes into this feature's private disk cache.
 */
internal class CoverDepth(context: Context) : AutoCloseable {
    private val app=context.applicationContext
    // Android can touch the filesystem when resolving cacheDir. Defer even
    // that first lookup to the serial worker on a memory miss.
    private val disk by lazy(LazyThreadSafetyMode.NONE) { ReliefCache(app.cacheDir) }
    private val main=Handler(Looper.getMainLooper())
    private val worker=ScheduledThreadPoolExecutor(1) { task ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            task.run()
        },"LXSleeveDepth").apply { isDaemon=true }
    }.apply {
        removeOnCancelPolicy=true
        setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
    }
    // Accessed on the UI thread only.
    private var request: DepthTicket?=null
    private var pending: ScheduledFuture<*>?=null
    private var closed=false

    // Accessed on the worker only. Up to 2 MiB of fields and one prepared
    // pair of textures. The 80 entries never retain colour images.
    private val cache=object: LinkedHashMap<String,CoverField>(80,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,CoverField>?)=size>80
    }
    private var prepared: CoverDisplay?=null
    private var preparedSource: WeakReference<Bitmap>?=null
    private var preparedGeneration=0
    private var engine: DepthEngine?=null
    private var idle: ScheduledFuture<*>?=null

    private fun load(): DepthEngine {
        engine?.let { return it }
        val model=app.assets.openFd("depth/cover-small-int8.onnx").use { afd ->
            check(afd.length==27_258_801L)
            java.io.FileInputStream(afd.fileDescriptor).use { stream ->
                stream.channel.map(FileChannel.MapMode.READ_ONLY,afd.startOffset,afd.length)
            }
        }
        return DepthEngine(model).also { engine=it }
    }

    private fun releaseEngine() {
        val old=engine
        engine=null
        try { old?.close() } catch (_: Exception) { Log.w("LXDeck","Depth session release failed") }
    }

    private fun squarePixels(image: Bitmap, n: Int): IntArray {
        val pixels=IntArray(n*n)
        val thumb=Bitmap.createScaledBitmap(image,n,n,true)
        try {
            thumb.getPixels(pixels,0,n,0,0,n,n)
        } finally {
            // The source is owned by Coil, including when createScaledBitmap reused it.
            if (thumb!==image) thumb.recycle()
        }
        return pixels
    }

    private fun estimate(image: Bitmap, ticket: DepthTicket, enhanced: Boolean): CoverDisplay? {
        if (ticket.cancelled || image.isRecycled || minOf(image.width,image.height)<64) return null
        val pixels=squarePixels(image,DepthEngine.INPUT)
        if (ticket.cancelled) return null
        val key=DepthEngine.fingerprint(pixels)
        val warm=cache[key]
        val old=warm ?: disk.read(key)?.also { cache[key]=it }
        if (ticket.cancelled) return null
        val field=if (old!=null && (!enhanced || old.detail!=null)) {
            Listening.log(if (warm==null) "cover depth source=disk" else "cover depth source=memory")
            old
        } else {
            // A v1 hit is already sufficient for 3D. Only 3D+ needs to
            // recover discontinuities the original cache deliberately lost.
            Listening.log(if(old==null) "cover depth source=model" else "cover depth source=upgrade")
            val fresh=try {
                load().predict(pixels,ticket)
            } catch (e: Exception) {
                if (old==null) throw e
                null
            }
            if (ticket.cancelled) return null
            if (fresh==null) return old?.let { CoverDisplay(it) }
            cache[key]=fresh
            disk.write(key,fresh)
            fresh
        }
        if (ticket.cancelled) return null
        // Depth can be shared by identical thumbnails. Full-resolution
        // lettering may still differ, so never share the prepared colours
        // across different source bitmaps.
        prepared?.takeIf { it.field===field && preparedSource?.get()===image &&
            preparedGeneration==image.generationId }?.let { return it }
        if (!enhanced || field.detail==null) return CoverDisplay(field)
        return try {
            val geometry=CoverLayers.create(field.detail)
            if (ticket.cancelled) return null
            val cut=geometry.cut
            val art=if (cut==null) {
                EnhancedArt(geometry,image,null)
            } else {
                val n=CoverMatte.SIZE
                val back=squarePixels(image,n)
                val front=CoverMatte.split(back,cut) { ticket.cancelled } ?: return CoverDisplay(field)
                if (ticket.cancelled) return null
                EnhancedArt(geometry,Bitmap.createBitmap(back,n,n,Bitmap.Config.ARGB_8888),
                    Bitmap.createBitmap(front,n,n,Bitmap.Config.ARGB_8888))
            }
            CoverDisplay(field,art).also {
                prepared=it
                preparedSource=WeakReference(image)
                preparedGeneration=image.generationId
            }
        } catch(e: Exception) {
            Log.w("LXDeck","Using original relief: ${e.javaClass.simpleName}")
            CoverDisplay(field)
        }
    }

    fun request(image: Bitmap, enhanced: Boolean, done: (CoverDisplay?)->Unit) {
        if (closed) return
        cancel()
        val ticket=DepthTicket()
        request=ticket
        pending=worker.schedule({
            if (ticket.cancelled) return@schedule
            idle?.cancel(false)
            val start=System.nanoTime()
            val relief=try {
                estimate(image,ticket,enhanced)
            } catch (e: Exception) {
                if (!ticket.cancelled) Log.w("LXDeck","Flat sleeve: ${e.javaClass.simpleName}")
                null
            } catch (_: LinkageError) {
                Log.w("LXDeck","Flat sleeve: depth runtime unavailable")
                null
            } catch (_: OutOfMemoryError) {
                cache.clear()
                prepared=null
                releaseEngine()
                null
            }
            if (engine!=null && !worker.isShutdown) {
                try {
                    idle=worker.schedule({ releaseEngine() },12,TimeUnit.SECONDS)
                } catch (_: java.util.concurrent.RejectedExecutionException) { /* closing */ }
            }
            if (!ticket.cancelled) main.post {
                if (!closed && request===ticket && !ticket.cancelled) {
                    request=null
                    pending=null
                    Listening.log("cover depth ready=${relief!=null} ms=${(System.nanoTime()-start)/1_000_000}")
                    done(relief)
                }
            }
        },0,TimeUnit.MILLISECONDS)
    }

    fun cancel() {
        request?.cancel()
        request=null
        pending?.cancel(false)
        pending=null
    }

    fun pause() {
        cancel()
        if (!closed) worker.execute {
            idle?.cancel(false)
            prepared=null
            releaseEngine()
        }
    }

    override fun close() {
        if (closed) return
        closed=true
        cancel()
        // Run behind any in-flight prediction. Shut down from this last task
        // so cleanup cannot itself be discarded by the executor's policy.
        worker.execute {
            try {
                idle?.cancel(false)
                cache.clear()
                prepared=null
                releaseEngine()
            } finally {
                worker.shutdown()
            }
        }
    }
}
