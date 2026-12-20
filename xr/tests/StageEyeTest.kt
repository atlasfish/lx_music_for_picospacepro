package cn.toside.music.mobile.xr

import kotlin.math.abs

private fun assertMetres(actual: Float, expected: Float) {
    check(abs(actual - expected) < .00001f) { "Expected $expected m, got $actual m" }
}

private fun testScenePlacement() {
    val seated = StageEye(.2f, 1.12f, -.4f, .3f)
    val standing = seated.copy(y = 1.78f)
    val localHeights = mapOf(Scene.TRAIN to .10f, Scene.RAIN to .05f, Scene.HYPER to 0f)

    for ((scene, height) in localHeights) {
        assertMetres(seated.y - seated.rootY(scene, 0), height)
        assertMetres(standing.y - standing.rootY(scene, 0), height)
        val neutral = standing.rootY(scene, 0)
        assertMetres(standing.rootY(scene, StageEye.STEP_CM), neutral - .05f)
        assertMetres(standing.rootY(scene, -StageEye.STEP_CM), neutral + .05f)
        assertMetres(standing.rootY(scene, StageEye.LIMIT_CM), neutral - .60f)
        assertMetres(standing.rootY(scene, -StageEye.LIMIT_CM), neutral + .60f)
        assertMetres(standing.rootY(scene, Int.MAX_VALUE), neutral - .60f)
        assertMetres(standing.rootY(scene, Int.MIN_VALUE), neutral + .60f)
    }

    check(StageEye.STEP_CM == 5)
    check(StageEye.LIMIT_CM == 60)
    val trimCm = 15
    val switches = listOf(Scene.TRAIN, Scene.RAIN, Scene.HYPER, Scene.RAIN, Scene.TRAIN)
    for (scene in switches) {
        assertMetres(standing.y - standing.rootY(scene, trimCm), localHeights.getValue(scene) + .15f)
    }
}

private fun testTrackingSamples() {
    val localEye = StageEye(.2f, 0f, 0f, .3f)
    val invalidSamples = listOf(null, StageEye(0f, 0f, 0f, 0f), StageEye(0f, 0f, .25599998f, 0f),
        localEye.copy(x = Float.NaN), localEye.copy(y = Float.NaN),
        localEye.copy(z = Float.NEGATIVE_INFINITY), localEye.copy(yaw = Float.POSITIVE_INFINITY),
        localEye.copy(y = 30f))
    check(localEye.usable())
    check(StageEye.fallback.usable())
    for (invalid in invalidSamples) {
        check(invalid?.usable() != true)
        val samples = EyeSamples()
        repeat(2) { samples.record(localEye, localEye) }
        samples.record(invalid, invalid)
        repeat(2) { samples.record(localEye, localEye) }
        check(samples.resolve(allowLocal = true) == null)
        samples.record(localEye, localEye)
        check(samples.resolve(allowLocal = true) == localEye)
    }

    val first = localEye.copy(y = 1.61f)
    val second = first.copy(y = 1.59f)
    val last = first.copy(x = .25f, y = 1.62f, z = .1f, yaw = .5f)
    val samples = EyeSamples()
    samples.record(first, null)
    samples.record(second, null)
    check(samples.resolve(allowLocal = false) == null)
    samples.record(last, null)
    check(samples.resolve(allowLocal = false) == last.copy(y = first.y))

    val shifted = last.copy(y = 1.73f)
    samples.record(shifted, null)
    check(samples.resolve(allowLocal = true) == null)
    samples.record(shifted, null)
    check(samples.resolve(allowLocal = true) == null)
    samples.record(shifted, null)
    check(samples.resolve(allowLocal = false) == shifted)
}

private fun testSamplePriority() {
    val cameraLocal = StageEye(.2f, 0f, 0f, 0f)
    val headsetLocal = cameraLocal.copy(x = .3f)
    val cameraFloor = cameraLocal.copy(y = 1.61f)
    val headsetFloor = headsetLocal.copy(y = 1.65f)

    val samples = EyeSamples()
    repeat(3) { samples.record(cameraLocal, headsetLocal) }
    check(samples.resolve(allowLocal = false) == null)
    check(samples.resolve(allowLocal = true) == cameraLocal)
    samples.record(null, headsetLocal)
    check(samples.resolve(allowLocal = false) == null)
    check(samples.resolve(allowLocal = true) == headsetLocal)
    repeat(3) { samples.record(cameraLocal, headsetFloor) }
    check(samples.resolve(allowLocal = false) == headsetFloor)
    check(samples.resolve(allowLocal = true) == headsetFloor)
    repeat(3) { samples.record(cameraFloor, headsetFloor) }
    check(samples.resolve(allowLocal = false) == cameraFloor)
    check(samples.resolve(allowLocal = true) == cameraFloor)
    repeat(3) { samples.record(cameraFloor, headsetLocal) }
    check(samples.resolve(allowLocal = false) == cameraFloor)
}

private fun testPlacementLock() {
    val local=StageEye(.2f,0f,.1f,0f)
    val seated=StageEye(-.13f,1.06f,.33f,8f)
    val standing=StageEye(.71f,1.79f,-.2f,84f)
    val delayed=EyeSamples()
    repeat(12) { delayed.record(local,null) }
    check(delayed.beforeReveal(12,420_000_000L,true)==null)
    // A late floor-relative reading wins while the aperture is closed.
    repeat(2) { delayed.record(local,seated) }
    check(delayed.beforeReveal(14,540_000_000L,true)==null)
    delayed.record(local,seated)
    val locked=delayed.beforeReveal(15,570_000_000L,true)
    check(locked==seated)
    check(delayed.beforeReveal(5,500_000_000L,true)==null)
    check(delayed.beforeReveal(6,125_000_000L,true)==null)
    check(delayed.beforeReveal(6,125_000_000L,false)==seated)
    for (scene in Scene.entries) {
        val placed=StagePlacement.lock(scene,locked,standing,15)
        check(placed.tracked && placed.eye==seated)
        val held=placed.rootY
        repeat(8) { delayed.record(standing,standing) }
        check(delayed.resolve(false)==standing)
        assertMetres(held,seated.rootY(scene,15))
        assertMetres(placed.rootY,held)
        // A timeout must also freeze the chosen fallback. Fresh tracking
        // only changes it when an explicit recalibration is accepted.
        val previous=StagePlacement.lock(scene,null,seated,-5)
        check(!previous.tracked && previous.eye==seated)
        assertMetres(previous.rootY,seated.rootY(scene,-5))
        val first=StagePlacement.lock(scene,StageEye(0f,0f,.256f,0f),null,10)
        check(!first.tracked && first.eye==StageEye.fallback)
        assertMetres(first.rootY,StageEye.fallback.rootY(scene,10))
        val up=previous.manual(0)
        assertMetres(up.rootY,previous.rootY-.05f)
        val calibrated=up.manual(0,standing)
        check(calibrated.tracked && calibrated.eye==seated.copy(y=standing.y))
        assertMetres(calibrated.rootY,standing.rootY(scene,0))
        assertMetres(placed.rootY,held)
    }
    println("PASS closed-portal timing, late tracking, immutable entry, fallback and explicit adjustments")
}

fun main() {
    testPlacementLock()
    testScenePlacement()
    testTrackingSamples()
    testSamplePriority()
    println("StageEye OK")
}
