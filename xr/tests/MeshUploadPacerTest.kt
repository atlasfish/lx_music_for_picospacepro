package cn.toside.music.mobile.xr

private const val FINISHED = 1_000_000_000L
private const val BUDGET = 11_111_111L
private const val SLOW_UPLOAD = BUDGET + 1

private fun checkBoundaries() {
    val pacer = MeshUploadPacer()
    check(MeshUploadPacer.budgetNanos == BUDGET)
    check(!pacer.reuse(FINISHED)) { "A fresh surface has no upload to reuse" }
    check(pacer.retirementMillis(FINISHED) == 0L)

    pacer.submitted(FINISHED, BUDGET)
    check(!pacer.reuse(FINISHED)) { "An upload at the budget must not trigger reuse" }
    check(pacer.retirementMillis(FINISHED) == 300L)
    check(pacer.retirementMillis(FINISHED + 160_000_000L) == 140L)
    check(pacer.retirementMillis(FINISHED + 299_999_999L) == 1L)
    check(pacer.retirementMillis(FINISHED + 300_000_000L) == 0L)
    check(pacer.retirementMillis(FINISHED + 900_000_000L) == 0L)

    pacer.submitted(FINISHED, SLOW_UPLOAD)
    check(pacer.reuse(FINISHED + 7_999_999L)) { "Reuse is allowed just inside 8 ms" }
    check(pacer.retirementMillis(FINISHED + 10_000_000L) == 290L)

    pacer.submitted(FINISHED, SLOW_UPLOAD)
    check(!pacer.reuse(FINISHED + 8_000_000L)) { "The reuse window ends at 8 ms" }
}

private fun checkPriorityAndIndependence() {
    val sun = MeshUploadPacer()
    val water = MeshUploadPacer()
    sun.submitted(FINISHED, SLOW_UPLOAD)
    check(!water.reuse(FINISHED)) { "A blocked sun upload must not affect water" }

    water.submitted(FINISHED, SLOW_UPLOAD)
    check(!sun.reuse(FINISHED, priority = true)) { "A priority callback needs fresh data" }
    check(!sun.reuse(FINISHED + 1)) { "A priority callback consumes pending reuse" }
    check(water.reuse(FINISHED + 1)) { "The water surface retains its own pending reuse" }
}

private fun checkRepeatedBlocksAndRecovery() {
    val pacer = MeshUploadPacer()
    repeat(3) { index ->
        val finished = FINISHED + index * 20_000_000L
        pacer.submitted(finished, SLOW_UPLOAD)
        check(pacer.reuse(finished)) { "A blocking upload should allow one immediate reuse" }
        check(!pacer.reuse(finished + 1)) { "Consecutive updates must not both reuse stale data" }
    }

    pacer.submitted(FINISHED + 60_000_000L, SLOW_UPLOAD)
    val resumed = FINISHED + 600_000_000_000L
    check(!pacer.reuse(resumed)) { "A resumed surface needs fresh data" }
    pacer.submitted(resumed + SLOW_UPLOAD, SLOW_UPLOAD)
    check(pacer.reuse(resumed + SLOW_UPLOAD + 1)) { "A new slow upload can trigger reuse after resuming" }
}

private fun checkRate() {
    for (rate in listOf(30,45)) for (display in listOf(60,72,90,120)) {
        val pacer=MeshUploadPacer(maxHz=rate)
        var count=0
        repeat(display*10) { f ->
            val now=FINISHED+f*1_000_000_000L/display
            if(!pacer.reuse(now)) {
                count++
                pacer.submitted(now+100_000L,100_000L)
            }
        }
        check(count in (rate*10-1)..(rate*10+1)) { "$display Hz gave $count updates at $rate Hz" }
        val later=FINISHED+30_000_000_000L
        check(!pacer.reuse(later))
        check(pacer.reuse(later+1)) { "No catch-up burst after resume" }
        check(!pacer.reuse(later+2,priority=true))
        check(pacer.reuse(later+3)) { "Priority must restart pacing" }
    }
}

fun main() {
    checkRate()
    checkBoundaries()
    checkPriorityAndIndependence()
    checkRepeatedBlocksAndRecovery()
    println("PASS mesh upload budget, reuse window, priority, surface independence, recovery and retirement")
}
