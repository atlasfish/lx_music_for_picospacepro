package cn.toside.music.mobile.xr

fun main() {
    for ((width, inset) in listOf(256f to 8f, 384f to 12f, 17f to 8f)) {
        check(scrubberTrackInset(width, inset) == inset)
        val start = inset
        val end = width - inset
        fun fraction(x: Float) = scrubberTrackFraction(x, width, inset)

        check(fraction(start) == 0f)
        check(fraction(start + (end - start) / 4f) == .25f)
        check(fraction(width / 2f) == .5f)
        check(fraction(end) == 1f)
        check(fraction(start / 2f) == 0f)
        check(fraction(end + inset / 2f) == 1f)
        check(fraction(-Float.MAX_VALUE) == 0f)
        check(fraction(Float.MAX_VALUE) == 1f)
    }

    for (width in listOf(16f, 12f, 1f)) {
        check(scrubberTrackInset(width, 8f) == 0f)
        check(scrubberTrackFraction(0f, width, 8f) == 0f)
        check(scrubberTrackFraction(width / 2f, width, 8f) == .5f)
        check(scrubberTrackFraction(width, width, 8f) == 1f)
    }

    for (invalid in listOf(Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY)) {
        check(scrubberTrackFraction(invalid, 256f, 8f) == null)
        check(scrubberTrackFraction(128f, invalid, 8f) == null)
        check(scrubberTrackFraction(128f, 256f, invalid) == null)
    }
    check(scrubberTrackFraction(0f, 0f, 8f) == null)
    check(scrubberTrackFraction(0f, -1f, 8f) == null)
    check(scrubberTrackFraction(128f, 256f, -8f) == null)
    println("PASS scrubber track endpoints, out-of-bounds positions, narrow tracks and invalid inputs")
}
