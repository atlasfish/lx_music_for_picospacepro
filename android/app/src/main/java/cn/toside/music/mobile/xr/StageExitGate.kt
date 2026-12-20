package cn.toside.music.mobile.xr

import kotlin.coroutines.cancellation.CancellationException

/**
 * Main-thread state for one mixed stage. Stop dynamic submissions before
 * asking the OS to destroy the view. Update is a scene callback, not a GPU
 * fence. Count only the active world, including a partially revealed one.
 */
internal class StageExitGate {
    var closing = false
        private set
    var frames = 0
        private set
    val drained get() = frames >= 3

    fun begin(): Boolean {
        if (closing) return false
        closing = true
        return true
    }

    fun frame(primary: Boolean) {
        if (closing && primary && !drained) frames++
    }

    // Even when the last write has drained, closeStage can still be fading
    // out. Keep the reveal and its preference commit parked until the stage
    // has gone away (the caller cancels), or a failed exit resets the gate.
    suspend fun awaitDecision(nextFrame: suspend () -> Unit) {
        while (closing) nextFrame()
    }

    // Both Back and the delayed Home cleanup use a navigator that targets
    // the current stage, not a named instance. Recheck ownership after drain
    // and suppress a late failure once the target is gone or has restarted.
    suspend fun tryClose(
        current: () -> Boolean,
        failed: (Exception?) -> Unit,
        drain: suspend () -> Unit = {},
        close: suspend () -> Boolean
    ) {
        if (!current() || !begin()) return
        try {
            drain()
            if (!current()) return
            val stopped=close()
            if (!stopped && current()) failed(null)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            if (current()) failed(error)
        } finally {
            reset()
        }
    }

    fun reset() {
        closing = false
        frames = 0
    }
}
