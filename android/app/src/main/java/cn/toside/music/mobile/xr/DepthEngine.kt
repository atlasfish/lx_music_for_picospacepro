package cn.toside.music.mobile.xr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** A single user-selected sleeve. A cancelled run must never publish into a later selection. */
internal class DepthTicket {
    @Volatile var cancelled = false
        private set
    private var running: OrtSession.RunOptions? = null

    @Synchronized fun cancel() {
        cancelled = true
        try { running?.setTerminate(true) } catch (_: Exception) { /* The result is also gated on delivery. */ }
    }

    @Synchronized fun begin(options: OrtSession.RunOptions): Boolean {
        if (cancelled) return false
        running = options
        return true
    }

    @Synchronized fun end() { running = null }
}

/** CPU-only, confined to the depth worker. No reference to the player or scene. */
internal class DepthEngine(private val model: ByteBuffer) : AutoCloseable {
    companion object {
        // A multiple of the 14 px ViT patch stride. Output stays square like the artwork mesh.
        const val INPUT = 252
        private const val AREA = INPUT*INPUT

        fun fingerprint(pixels: IntArray): String {
            val b=ByteBuffer.allocate(pixels.size*4).order(ByteOrder.LITTLE_ENDIAN)
            b.asIntBuffer().put(pixels)
            val digest=MessageDigest.getInstance("SHA-256").digest(b.array())
            val hex="0123456789abcdef"
            return buildString(64) {
                for (byte in digest) {
                    val n=byte.toInt() and 255
                    append(hex[n ushr 4])
                    append(hex[n and 15])
                }
            }
        }

        fun normalize(pixels: IntArray): java.nio.FloatBuffer {
            require(pixels.size==AREA)
            val dst=ByteBuffer.allocateDirect(3*AREA*4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            for (i in pixels.indices) {
                val argb=pixels[i]
                dst.put(i,(((argb ushr 16) and 255)/255f-.485f)/.229f)
                dst.put(i+AREA,(((argb ushr 8) and 255)/255f-.456f)/.224f)
                dst.put(i+2*AREA,((argb and 255)/255f-.406f)/.225f)
            }
            return dst
        }
    }

    private val environment = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { options ->
        options.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
        options.setInterOpNumThreads(1)
        options.setIntraOpNumThreads(2)
        options.setMemoryPatternOptimization(false)
        options.setCPUArenaAllocator(false)
        options.addConfigEntry("session.intra_op.allow_spinning","0")
        options.addConfigEntry("session.inter_op.allow_spinning","0")
        environment.createSession(model,options)
    }

    fun predict(pixels: IntArray, ticket: DepthTicket): FloatArray? {
        if (ticket.cancelled) return null
        val shape=longArrayOf(1,3,INPUT.toLong(),INPUT.toLong())
        OnnxTensor.createTensor(environment,normalize(pixels),shape).use { input ->
            OrtSession.RunOptions().use { options ->
                if (!ticket.begin(options)) return null
                try {
                    session.run(mapOf("pixel_values" to input),options).use { result ->
                        if (ticket.cancelled) return null
                        val tensor=result[0] as? OnnxTensor ?: return null
                        val buffer=tensor.floatBuffer ?: return null
                        if (buffer.remaining()!=AREA) return null
                        val depth=FloatArray(AREA)
                        buffer.get(depth)
                        return DepthRelief.surface(depth,INPUT,INPUT)?.let(DepthRelief::forDisplay)
                    }
                } finally {
                    ticket.end()
                }
            }
        }
    }

    override fun close() = session.close()
}
