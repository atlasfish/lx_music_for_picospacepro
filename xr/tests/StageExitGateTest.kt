package cn.toside.music.mobile.xr

import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.startCoroutine
import kotlin.coroutines.suspendCoroutine

private fun checkIdleGate(gate: StageExitGate) {
    check(!gate.closing && !gate.drained && gate.frames == 0)
    gate.frame(primary = false)
    gate.frame(primary = true)
    check(!gate.closing && !gate.drained && gate.frames == 0) { "Idle callbacks must leave the gate untouched" }
}

private fun checkAwaitDecision() {
    val gate = StageExitGate()
    var commits = 0
    var completion: Result<Unit>? = null
    fun startCommit(nextFrame: suspend () -> Unit) {
        completion = null
        val commit: suspend () -> Unit = {
            gate.awaitDecision(nextFrame)
            commits++
        }
        commit.startCoroutine(object : Continuation<Unit> {
            override val context = EmptyCoroutineContext

            override fun resumeWith(result: Result<Unit>) {
                completion = result
            }
        })
    }

    startCommit { error("A stage that is not closing must commit without waiting") }
    check(commits == 1 && completion?.isSuccess == true)

    var frame: Continuation<Unit>? = null
    val nextFrame: suspend () -> Unit = { suspendCoroutine { frame = it } }
    check(gate.begin())
    startCommit(nextFrame)
    repeat(3) {
        check(commits == 1 && completion == null)
        val pendingFrame = checkNotNull(frame)
        frame = null
        gate.frame(primary = true)
        pendingFrame.resume(Unit)
    }
    check(gate.drained && commits == 1 && completion == null)

    gate.reset()
    checkNotNull(frame).resume(Unit)
    check(commits == 2 && completion?.isSuccess == true)

    frame = null
    check(gate.begin())
    startCommit(nextFrame)
    val cancelled = CancellationException("Stage owner was destroyed")
    checkNotNull(frame).resumeWithException(cancelled)
    check(commits == 2 && completion?.exceptionOrNull() === cancelled)
}

private fun checkCloseFailures() {
    val gate=StageExitGate()
    var current=true
    val failures=mutableListOf<Exception?>()
    var dispatched=0
    fun run(drain: suspend () -> Unit = {}, close: suspend () -> Boolean): Result<Unit> {
        var done: Result<Unit>?=null
        val attempt: suspend () -> Unit = {
            gate.tryClose({ current }, { failures.add(it) }, drain) {
                check(gate.closing)
                dispatched++
                close()
            }
        }
        attempt.startCoroutine(object : Continuation<Unit> {
            override val context=EmptyCoroutineContext
            override fun resumeWith(result: Result<Unit>) { done=result }
        })
        return checkNotNull(done)
    }

    val rejected=IllegalStateException("SDK refused close")
    run { throw rejected }.getOrThrow()
    checkIdleGate(gate)
    run { false }.getOrThrow() // Timeout without STOP/disposal
    check(failures==listOf(rejected,null))
    run { true }.getOrThrow() // Retry on the same instance
    checkIdleGate(gate)
    val cancel=CancellationException("Home cleanup cancelled by restart")
    check(run { throw cancel }.exceptionOrNull()===cancel)
    checkIdleGate(gate)

    run(drain={ current=false }) { error("Owner changed during drain") }.getOrThrow()
    run { error("Delayed cleanup targeted a replacement") }.getOrThrow()
    check(dispatched==4)
    current=true
    run { current=false; throw rejected }.getOrThrow()
    current=true
    run { current=false; false }.getOrThrow()
    check(dispatched==6 && failures==listOf(rejected,null))
    checkIdleGate(gate)
}

fun main() {
    val gate = StageExitGate()
    val otherStage = StageExitGate()
    checkIdleGate(gate)
    check(gate.begin())
    check(gate.closing && !gate.drained && gate.frames == 0)

    repeat(3) { index ->
        gate.frame(primary = false)
        check(gate.frames == index && !gate.drained)
        gate.frame(primary = true)
        gate.frame(primary = false)
        check(gate.frames == index + 1) { "Only the primary callback in each frame counts" }
        check(gate.drained == (index == 2))
        check(!gate.begin()) { "A repeated exit request must be ignored" }
        check(gate.closing && gate.frames == index + 1 && gate.drained == (index == 2))
    }
    gate.frame(primary = true)
    check(gate.frames == 3 && gate.drained) { "The count must saturate once drained" }
    checkIdleGate(otherStage)

    check(otherStage.begin())
    otherStage.frame(primary = true)
    gate.reset()
    checkIdleGate(gate)
    check(otherStage.closing && !otherStage.drained && otherStage.frames == 1)
    check(gate.begin())
    repeat(3) { gate.frame(primary = true) }
    check(gate.drained && gate.frames == 3)
    checkAwaitDecision()
    checkCloseFailures()
    println("StageExitGate OK")
}
