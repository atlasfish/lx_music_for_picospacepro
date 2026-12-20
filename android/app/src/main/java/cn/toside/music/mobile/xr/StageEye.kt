package cn.toside.music.mobile.xr

import kotlin.math.abs

/** Positions are in metres. The physical eye and the scene root are distinct:
 * only the root gets the composition and user corrections. */
internal data class StageEye(val x: Float, val y: Float, val z: Float, val yaw: Float) {
    fun usable(): Boolean {
        if (!x.isFinite() || !z.isFinite() || !yaw.isFinite() || y !in -1.5f..3.5f) return false
        // During startup the SDK can return the identity pose, or the
        // unplaced camera entity at (0, 0, .256). A tracked local reference
        // may also put the eyes at y=0, so do not reject low y by itself.
        return !(abs(y) < .001f && abs(x) < .001f &&
            (abs(z) < .001f || abs(z - .256f) < .001f))
    }

    fun rootY(scene: Scene, trimCm: Int): Float {
        // Cabin floor at -1.143 m, rain surface at -1.121 m and tunnel axis
        // at zero. Keep both the window and the overhead sign in view.
        val eyeAboveOrigin = when (scene) {
            Scene.TRAIN -> .10f
            Scene.RAIN -> .05f
            Scene.HYPER -> 0f
        }
        return y - eyeAboveOrigin - clampTrim(trimCm) / 100f
    }

    companion object {
        const val STEP_CM = 5
        const val LIMIT_CM = 60
        fun clampTrim(cm: Int) = cm.coerceIn(-LIMIT_CM, LIMIT_CM)
        // Used only when neither source nor a previous placement is available.
        val fallback = StageEye(0f, 1.62f, 0f, 0f)
    }
}

/** Resolve a complete placement once, before any part of the scene is
 * revealed. Only an explicit height control can replace it on a live root. */
internal class StagePlacement private constructor(
    val scene: Scene,
    val eye: StageEye,
    val trimCm: Int,
    val tracked: Boolean,
) {
    val rootY = eye.rootY(scene, trimCm)

    fun manual(trim: Int, measured: StageEye? = null): StagePlacement {
        val next = if (measured?.usable() == true) eye.copy(y = measured.y) else eye
        return StagePlacement(scene, next, StageEye.clampTrim(trim), tracked || measured?.usable() == true)
    }

    companion object {
        fun lock(scene: Scene, sample: StageEye?, previous: StageEye?, trim: Int): StagePlacement {
            val measured = sample?.takeIf { it.usable() }
            val eye = measured ?: previous?.takeIf { it.usable() } ?: StageEye.fallback
            return StagePlacement(scene, eye, StageEye.clampTrim(trim), measured != null)
        }
    }
}

/** A short, bounded measurement at entry, on a switch or at the listener's
 * request. Never mix successive samples from different reference spaces. */
internal class EyeSamples {
    private val camera = ArrayDeque<StageEye>(3)
    private val headset = ArrayDeque<StageEye>(3)

    private fun ArrayDeque<StageEye>.addSample(sample: StageEye?) {
        if (sample == null || !sample.usable()) {
            clear()
            return
        }
        if (size == 3) removeFirst()
        addLast(sample)
    }

    fun record(anchor: StageEye?, hmd: StageEye?) {
        camera.addSample(anchor)
        headset.addSample(hmd)
    }

    private fun ArrayDeque<StageEye>.stable(): StageEye? {
        if (size < 3) return null
        val low = minOf(this[0].y, this[1].y, this[2].y)
        val high = maxOf(this[0].y, this[1].y, this[2].y)
        if (high - low > .04f) return null
        val median = this[0].y.coerceIn(minOf(this[1].y, this[2].y), maxOf(this[1].y, this[2].y))
        return last().copy(y = median)
    }

    fun resolve(allowLocal: Boolean): StageEye? {
        val eye = camera.stable()
        val device = headset.stable()
        // Give a floor-relative reading time to arrive before using a
        // local-coordinate sample. Prefer the stage camera in the same space.
        return when {
            eye != null && eye.y > .35f -> eye
            device != null && device.y > .35f -> device
            allowLocal -> eye ?: device
            else -> null
        }
    }

    // The renderer and the sensor warm up together behind the closed portal.
    // Wait for floor-relative tracking until the deadline, even if a usable
    // but transient head-relative reading is already available.
    fun beforeReveal(frames: Int, elapsedNs: Long, firstEntry: Boolean): StageEye? {
        val warmup = if (firstEntry) 180_000_000L else 100_000_000L
        if (frames < 6 || elapsedNs < warmup) return null
        return resolve(allowLocal = false)
    }
}
