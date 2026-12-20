package cn.toside.music.mobile.xr

import kotlin.math.abs

/** Metres in the sleeve's local coordinates. Only the settled, front-facing
 * inspection pose may use this extra space. The deck can push it towards +Z. */
internal object CoverSpace {
    const val FRONT = .005f
    const val SIZE = .194f
    const val PEAK = .020f

    private const val HALF_DEPTH = .352f
    private const val CLEARANCE = .0023f // volume metres, beyond the hit box
    private const val HIT_HALF = .009f
    private const val HIT_PAD = .0004f

    fun limit(pose: JacketPose): Float {
        val p = pose.point
        val scale = pose.scale
        if (pose.pitch != 0f || pose.yaw != 0f || !scale.isFinite() || scale <= 0f ||
            !p.x.isFinite() || !p.y.isFinite() || !p.z.isFinite()) return 0f
        // The existing 200 x 203 x 18 mm hit box must fit before extending it.
        if (abs(p.x) + .100f*scale > .584f || abs(p.y) + .1015f*scale > .504f ||
            p.z - HIT_HALF*scale < -HALF_DEPTH) return 0f
        val available = (HALF_DEPTH - CLEARANCE - p.z) / scale
        if (!available.isFinite() || available < HIT_HALF) return 0f
        return minOf(PEAK, available - FRONT - HIT_PAD)
    }

    // Move the centre by half the extension so the back stays at -9 mm.
    fun hitOffset(height: Float): Float {
        if (!height.isFinite() || height <= 0f) return 0f
        return .5f * (FRONT + minOf(height, PEAK) + HIT_PAD - HIT_HALF).coerceAtLeast(0f)
    }

    fun hitScale(height: Float): Float = 1f + hitOffset(height) / HIT_HALF
}
