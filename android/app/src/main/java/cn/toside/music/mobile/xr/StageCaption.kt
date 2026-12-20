package cn.toside.music.mobile.xr

import kotlin.math.abs

internal data class Cue(val track: String, val index: Int, val part: Int, val text: String)

/** Train sign dimensions in metres. The two grilles in carriage.py start at ±.560 m. */
internal object StageCaption {
    const val STRIPS = 12
    const val WIDTH = .09176f
    private const val PITCH = .09167f
    private const val INNER_EDGE = .551f
    private const val PAGE_SIZE = 13
    private const val TITLE_PAGE_MS = 4_000.0

    fun center(index: Int, phase: Float): Float {
        val remaining = 1f - phase
        return (index - (STRIPS - 1) * .5f) * PITCH + 1.09f * remaining * remaining
    }

    // A strip in front of the sign must clear the grille across its full width.
    fun visible(x: Float) = abs(x) + WIDTH * .5f <= INNER_EDGE

    /** Timed lines use the LRC interval. Untimed titles cycle on the playback
     * clock, so pausing holds the page and seeking selects it deterministically. */
    fun page(track: String, index: Int, text: String, timeMs: Double, startMs: Int?, endMs: Int?): Cue {
        val length = text.codePointCount(0, text.length)
        if (length <= PAGE_SIZE) return Cue(track, index, 0, text)
        val pages = 1 + (length - 1) / PAGE_SIZE
        val elapsed = (timeMs - (startMs ?: 0)).coerceAtLeast(0.0)
        val part = if (startMs != null && endMs != null && endMs > startMs) {
            (elapsed * pages / (endMs.toDouble() - startMs)).toInt().coerceIn(0, pages - 1)
        } else {
            (elapsed / TITLE_PAGE_MS).toLong().rem(pages).toInt()
        }
        // Balance the last two pages and never split a UTF-16 surrogate pair.
        fun boundary(n: Int) = text.offsetByCodePoints(0, (n.toLong() * length / pages).toInt())
        return Cue(track, index, part, text.substring(boundary(part), boundary(part + 1)))
    }
}
