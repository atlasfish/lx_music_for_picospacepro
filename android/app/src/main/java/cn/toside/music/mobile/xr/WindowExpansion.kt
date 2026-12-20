package cn.toside.music.mobile.xr

import kotlin.math.abs

/** A readable preview followed by an accelerating reveal. Scale only the
 * stencil and the light on its edge, never the incoming environment. */
internal object WindowExpansion {
    const val halfWidth = .60f
    const val halfHeight = .36f
    const val segments = 192

    private fun ease(value: Float): Float {
        val u=value.coerceIn(0f,1f)
        return u*u*(3f-2f*u)
    }

    fun width(t: Float): Float {
        val grow=((t-.45f)/.55f).coerceIn(0f,1f)
        val square=grow*grow
        // Hold a ~33° preview with room for the outgoing scene on all sides.
        // The expansion still covers over 150° on both axes before handoff.
        return .012f+.489f*ease(t/.30f)+.16f*t+1.48f*square+
            1.68f*square*grow+4.19f*square*square*square
    }

    fun height(t: Float, width: Float) =
        width*(1f+.54f*ease((t-.48f)/.52f))

    // Keep the preview fixed for normal head tremor. Catch a larger turn
    // or lean, then align just the stencil with the eyes before unmasking.
    // The absolute dot of unit quaternions is cos(half the shortest turn).
    fun follow(t: Float, rotationDot: Float, travel: Float): Float {
        val turn=ease((.9961947f-abs(rotationDot))/(.9961947f-.9659258f)) // 10° to 30°
        val lean=ease((travel-.08f)/.26f)
        val finish=ease((t-.60f)/.32f)
        return maxOf(turn,lean,finish)
    }
}
