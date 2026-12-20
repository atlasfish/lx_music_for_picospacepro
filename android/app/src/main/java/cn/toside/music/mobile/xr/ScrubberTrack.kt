package cn.toside.music.mobile.xr

// Use the full width when two insets would leave no room for the track.
internal fun scrubberTrackInset(width: Float, inset: Float): Float =
    if (inset < width / 2f) inset else 0f

internal fun scrubberTrackFraction(x: Float, width: Float, inset: Float): Float? {
    if (!x.isFinite() || !width.isFinite() || width <= 0f || !inset.isFinite() || inset < 0f) return null

    val start = scrubberTrackInset(width, inset)
    val end = width - start
    return (x.coerceIn(start, end) - start) / (end - start)
}
