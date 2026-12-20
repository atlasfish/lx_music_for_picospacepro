package cn.toside.music.mobile.xr

/** Native mesh writes can block until the renderer releases its previous
 * buffer. Do not enqueue more work immediately after that wait. A late
 * callback, a new water pulse or a resumed scene must use fresh data.
 * Each surface owns its own pacer, used only by its scene update thread. */
internal class MeshUploadPacer(maxHz: Int = 0) {
    private val period = if (maxHz>0) 1_000_000_000L/maxHz else 0L
    private var next = 0L
    private var scheduled = false
    private var finishedAt = 0L
    private var written = false
    private var pending = false

    fun submitted(finished: Long, uploadNanos: Long) {
        finishedAt = finished
        written = true
        pending = uploadNanos > budgetNanos
    }

    fun reuse(now: Long, priority: Boolean = false): Boolean {
        if (pending) {
            pending = false
            val elapsed = now - finishedAt
            if (!priority && elapsed >= 0 && elapsed < 8_000_000L) return true
        }
        if (period == 0L) return false
        // Use elapsed time rather than a device-specific frame divisor.
        // Carry normal fractional intervals, but discard missed work after
        // an expensive frame. A beat restarts the cadence at the new phase.
        if (!priority && scheduled && now < next) return true
        next = if (priority || !scheduled || now-next >= period)
            now+period else maxOf(next+period, now+period/2)
        scheduled = true
        return false
    }

    // The client may still resolve a submitted mesh after the writer returns.
    // A container teardown still resolved the four train streams ~160 ms
    // after the last write on OS 6.3.2. Give recently written streams a
    // bounded margin even on system-driven exits with no quiet frames.
    // Idle or never-submitted meshes close immediately.
    fun retirementMillis(now: Long): Long {
        if (!written) return 0
        val age = (now - finishedAt).coerceAtLeast(0L)
        return (300L - age / 1_000_000L).coerceAtLeast(0L)
    }

    companion object {
        const val budgetNanos = 1_000_000_000L / 90
    }
}
