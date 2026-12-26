package cn.toside.music.mobile.xr

import android.app.Service
import android.content.*
import android.graphics.*
import android.media.ImageReader
import android.os.*
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import android.hardware.HardwareBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val SIDE = 512
private const val PAIR = SIDE * 2

/** One connection per selected sleeve. Never wait on native code in the music process. */
internal suspend fun picoPair(context: Context, source: Bitmap): Bitmap? {
    val app = context.applicationContext
    val result = CompletableDeferred<Bitmap?>()
    val reply = Messenger(Handler(Looper.getMainLooper()) { message ->
        result.complete(message.obj as? Bitmap)
        true
    })
    val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if (!result.isActive) return
            try {
                Messenger(binder).send(Message.obtain(null, 1, source).also { it.replyTo = reply })
            } catch (e: Exception) {
                Log.w("LXMono", "Cannot send artwork", e)
                result.complete(null)
            }
        }
        override fun onServiceDisconnected(name: ComponentName) { result.complete(null) }
        override fun onBindingDied(name: ComponentName) { result.complete(null) }
        override fun onNullBinding(name: ComponentName) { result.complete(null) }
    }
    try {
        if (!app.bindService(Intent(app, PicoCoverService::class.java), connection, Context.BIND_AUTO_CREATE))
            return null
        return withTimeoutOrNull(5500L) { result.await() }
    } finally {
        result.cancel()
        runCatching { app.unbindService(connection) }
    }
}

/** Non-exported, in :pico_cover. A native failure disconnects this service only. */
class PicoCoverService : Service() {
    // A quick rebind can start a new Service while the previous worker drains.
    // Mono2StereoManager is a singleton shared by both instances.
    private companion object { val session = Any() }
    private val thread = HandlerThread("LXStill", Process.THREAD_PRIORITY_BACKGROUND)
    private lateinit var endpoint: Messenger

    override fun onCreate() {
        super.onCreate()
        thread.start()
        endpoint = Messenger(Handler(thread.looper) { request ->
            val source = request.obj as? Bitmap
            val pair = try {
                source?.let { synchronized(session) { convert(it) } }
            } catch (failure: Throwable) {
                Log.w("LXMono", "System conversion unavailable", failure)
                null
            }
            runCatching { request.replyTo.send(Message.obtain(null, 2, pair)) }
            true
        })
    }

    override fun onBind(intent: Intent) = endpoint.binder

    override fun onDestroy() {
        thread.quitSafely()
        super.onDestroy()
    }

    private fun convert(source: Bitmap): Bitmap? {
        // The system player chooses its EGL output (RGBA_1010102 on 6.4).
        // PRIVATE avoids forcing ImageReader to require an 8-bit producer.
        ImageReader.newInstance(PAIR, SIDE, ImageFormat.PRIVATE, 3,
            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE).use { output ->
            val converter = PicoConverter(applicationContext)
            val ready = CountDownLatch(1)
            // Listener runs on this process's main looper, never the waiting worker.
            output.setOnImageAvailableListener({ ready.countDown() }, Handler(Looper.getMainLooper()))
            converter.onStall = { ready.countDown() }
            try {
                val input = converter.start(output.surface, SIDE, SIDE, true, 30f)
                val destination = Rect(0, 0, SIDE, SIDE)
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                // Some video pipelines buffer the first frames. Bound the warmup
                // and stop as soon as a pair is available. No ongoing render loop.
                repeat(4) {
                    val canvas = input.lockHardwareCanvas()
                    try {
                        canvas.drawColor(Color.BLACK)
                        canvas.drawBitmap(source, null, destination, paint)
                    } finally {
                        input.unlockCanvasAndPost(canvas)
                    }
                    if (ready.await(100, TimeUnit.MILLISECONDS)) return readPair(output)
                }
                return if (ready.await(2200, TimeUnit.MILLISECONDS)) readPair(output) else null
            } finally {
                converter.stop()
            }
        }
    }

    private fun readPair(output: ImageReader): Bitmap? {
        val image = output.acquireLatestImage() ?: return null
        image.use {
            if (Build.VERSION.SDK_INT >= 33) image.fence.use {
                if (it.isValid && !it.await(java.time.Duration.ofMillis(500))) return null
            }
            val result = checkNotNull(image.hardwareBuffer).use { buffer ->
                require(buffer.width == PAIR && buffer.height == SIDE)
                Log.i("LXMono", "SBS buffer format=${buffer.format} size=${buffer.width}x${buffer.height}")
                val gpu = checkNotNull(Bitmap.wrapHardwareBuffer(buffer, ColorSpace.get(ColorSpace.Named.SRGB)))
                try {
                    checkNotNull(gpu.copy(Bitmap.Config.ARGB_8888, false))
                } finally {
                    gpu.recycle()
                }
            }
            result.setHasAlpha(false)
            // A blank or duplicated warm-up frame is not a stereo result.
            for (y in 8 until SIDE step 8) for (x in 8 until SIDE step 8) {
                if (result.getPixel(x, y) != result.getPixel(SIDE + x, y)) return result
            }
            return null
        }
    }
}
