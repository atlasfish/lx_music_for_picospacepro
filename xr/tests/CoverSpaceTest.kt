package cn.toside.music.mobile.xr

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private fun checkHit(height: Float): Float {
    val offset = CoverSpace.hitOffset(height)
    val half = .009f * CoverSpace.hitScale(height)
    check(abs(offset - half + .009f) < 1e-7f)
    val front = offset + half
    val expected = maxOf(.009f, CoverSpace.FRONT + height + .0004f)
    check(abs(front - expected) < 1e-7f)
    return front
}

private fun invalidInputs() {
    val pose = inspectionPose
    val p = pose.point
    for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.MAX_VALUE)) {
        check(CoverSpace.limit(pose.copy(point = p.copy(x = bad))) == 0f)
        check(CoverSpace.limit(pose.copy(point = p.copy(y = bad))) == 0f)
        check(CoverSpace.limit(pose.copy(point = p.copy(z = bad))) == 0f)
        check(CoverSpace.limit(pose.copy(scale = bad)) == 0f)
        check(CoverSpace.limit(pose.copy(pitch = bad)) == 0f)
        check(CoverSpace.limit(pose.copy(yaw = bad)) == 0f)
    }
    for (bad in listOf(0f, -1f, Float.MIN_VALUE)) check(CoverSpace.limit(pose.copy(scale = bad)) == 0f)
    for (z in listOf(-.352f, .34f, .352f)) check(CoverSpace.limit(pose.copy(point = p.copy(z = z))) == 0f)
    check(CoverSpace.limit(pose.copy(pitch = -3f)) == 0f)
    check(CoverSpace.limit(pose.copy(yaw = 3f)) == 0f)
    for (flat in listOf(0f, -.01f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
        check(CoverSpace.hitScale(flat) == 1f && CoverSpace.hitOffset(flat) == 0f)
    }
    check(CoverSpace.hitScale(Float.MAX_VALUE) == CoverSpace.hitScale(CoverSpace.PEAK))
}

fun main() {
    invalidInputs()
    for (step in 0..200) checkHit(CoverSpace.PEAK * step / 200f)
    val slots = (1..CABINET_PAGE).flatMap { cabinetLayout(it).slots }
    check(CoverSpace.SIZE < .197f && CoverSpace.FRONT > .009f / 2f)
    val initial = DeckPose().bounded()
    // At the default heading, the plinth and raised arm must both sit behind
    // the original back of the hit box, as must the cabinet's curved front.
    val tilt = Math.toRadians(initial.pitch.toDouble())
    val deckFront = initial.position.z + maxOf(.178*cos(tilt) + .023*sin(tilt),
        .157*cos(tilt) + .083*sin(tilt)) + .003
    for (slot in slots) {
        val home = slot.travel(inspectionPose, 1f, initial)
        check(CoverSpace.limit(home) == .020f)
        check(CoverSpace.limit(home) * home.scale > .031f)
        val back = home.point.z - .009f * home.scale
        check(back > CABINET_CLEAR && back > deckFront)
    }
    var count = 0
    var reduced = 0
    var lowest = CoverSpace.PEAK
    for (yaw in -180 until 180 step 15) for (pitch in listOf(0f, 10f, 20f, 27f, 35f, 40f)) {
        for (x in listOf(-.21f, 0f, .21f)) for (y in listOf(-.20f, -.136f, -.115f)) {
            for (z in listOf(-.105f, 0f, .115f)) {
                val deck = DeckPose(DeckPoint(x, y, z), yaw.toFloat(), pitch).bounded()
                for (slot in slots) {
                    val pose = slot.travel(inspectionPose, 1f, deck)
                    val height = CoverSpace.limit(pose)
                    check(height > 0f && height <= .020f) { "No room for $pose above $deck" }
                    val hit = checkHit(height)
                    val clearance = .352f - (pose.point.z + pose.scale * hit)
                    check(clearance >= .002f) { "Clipped hit box at $pose above $deck" }
                    check(pose.point.z + pose.scale * (CoverSpace.FRONT + height) < .350f)
                    if (height < CoverSpace.PEAK) {
                        check(clearance <= .003f)
                        reduced++
                    }
                    lowest = minOf(lowest, height)
                    count++
                }
            }
        }
    }
    check(reduced in 1 until count && lowest > .011f)
    println("PASS $count inspected sleeves, $reduced limited, minimum local peak ${lowest*1000f} mm")
}
