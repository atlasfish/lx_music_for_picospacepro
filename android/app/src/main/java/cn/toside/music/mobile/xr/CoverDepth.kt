package cn.toside.music.mobile.xr

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import java.nio.channels.FileChannel
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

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

    // Accessed on the worker only. A warm cache is under 1 MiB per open deck.
    private val cache=object: LinkedHashMap<String,FloatArray>(80,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,FloatArray>?)=size>80
    }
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

    private fun estimate(image: Bitmap, ticket: DepthTicket): FloatArray? {
        if (ticket.cancelled || image.isRecycled || minOf(image.width,image.height)<64) return null
        val n=DepthEngine.INPUT
        val pixels=IntArray(n*n)
        val thumb=Bitmap.createScaledBitmap(image,n,n,true)
        try {
            thumb.getPixels(pixels,0,n,0,0,n,n)
        } finally {
            // The source is owned by Coil, including when createScaledBitmap reused it.
            if (thumb!==image) thumb.recycle()
        }
        if (ticket.cancelled) return null
        val key=DepthEngine.fingerprint(pixels)
        cache[key]?.let {
            Listening.log("cover depth source=memory")
            return it
        }
        disk.read(key)?.let {
            cache[key]=it
            Listening.log("cover depth source=disk")
            return it
        }
        if (ticket.cancelled) return null
        Listening.log("cover depth source=model")
        val result=load().predict(pixels,ticket)
        if (result!=null && !ticket.cancelled) {
            cache[key]=result
            disk.write(key,result)
        }
        return result
    }

    fun request(image: Bitmap, done: (FloatArray?)->Unit) {
        if (closed) return
        cancel()
        val ticket=DepthTicket()
        request=ticket
        pending=worker.schedule({
            if (ticket.cancelled) return@schedule
            idle?.cancel(false)
            val start=System.nanoTime()
            val relief=try {
                estimate(image,ticket)
            } catch (e: Exception) {
                if (!ticket.cancelled) Log.w("LXDeck","Flat sleeve: ${e.javaClass.simpleName}")
                null
            } catch (_: LinkageError) {
                Log.w("LXDeck","Flat sleeve: depth runtime unavailable")
                null
            } catch (_: OutOfMemoryError) {
                cache.clear()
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
                releaseEngine()
            } finally {
                worker.shutdown()
            }
        }
    }
}
