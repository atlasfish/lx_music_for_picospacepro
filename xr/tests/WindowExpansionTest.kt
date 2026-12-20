package cn.toside.music.mobile.xr

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.tan

// The real stereo view stays at world scale. This test covers the outline
// and the expansion and follow curves. Test-Portals.ps1 checks the actual renderer.
fun main() {
    with(WindowExpansion) {
        check(halfWidth > halfHeight && halfHeight > 0f)
        check(segments >= 96 && segments % 4 == 0)
        // Max distance between the polygon edge and the ideal oval at preview.
        val errorMm=halfWidth*(1.0-cos(PI/segments))*1000
        check(errorMm < .25)
        check(width(0f) < .025f)
        check(width(.30f) in .54f.. .56f)
        check(width(.45f)-width(.30f) < .05f)
        for (duration in listOf(2.12f,1.96f)) for (fps in listOf(24,60,72,90,120)) {
            var previousX=0f
            var previousY=0f
            var hold=0f
            var t=0f
            val dt=1f/fps
            while(true) {
                val scale=width(t)
                val x=scale*halfWidth
                val y=height(t,scale)*halfHeight
                check(x.isFinite() && y.isFinite() && x>y)
                check(x>=previousX && y>=previousY)
                if (t in .30f.. .45f) {
                    check(x/y in 1.64f..1.68f)
                    check(2*atan(x/1.14f)*180/PI in 31.0..34.0)
                    check(2*atan(y/1.14f)*180/PI in 19.0..21.0)
                    hold+=dt
                }
                if (t==1f) {
                    check(hold>=.24f)
                    check(2*atan(x/1.14f)>150*PI/180)
                    check(2*atan(y/1.14f)>150*PI/180)
                    break
                }
                previousX=x
                previousY=y
                t=(t+dt/duration).coerceAtMost(1f)
            }
        }
        checkFollow()
        checkStereoCoverage()
        println("PASS oval contour, preview hold, smooth coverage in 10 entry/switch timelines")
        println("PASS pose follow and final stereo field-of-view coverage")
    }
}

private fun WindowExpansion.checkFollow() {
    val tolerance = .00001f
    for (t in listOf(0f, .30f, .45f)) {
        check(follow(t, rotationDot(4), .03f) == 0f)
        check(follow(t, rotationDot(8), .06f) <= tolerance)
        check(abs(follow(t, rotationDot(32), 0f) - 1f) <= tolerance)
        check(follow(t, rotationDot(0), .36f) == 1f)
        check(follow(t, rotationDot(0), .65f) == 1f)
        check(follow(t, rotationDot(20), 0f) in tolerance..(1f - tolerance))
        check(follow(t, rotationDot(0), .21f) in tolerance..(1f - tolerance))

        // For a pure pitch quaternion about the X axis, its dot with the
        // initial identity quaternion is the same cosine of the half-angle.
        for (turnDegrees in listOf(75, 90, 180)) {
            val dot = rotationDot(turnDegrees)
            check(follow(t, dot, 0f) == 1f)
            check(follow(t, -dot, 0f) == 1f)
        }
    }

    val times = (0..100).map { it / 100f }
    val turns = (0..180 step 2).map(::rotationDot)
    val travels = (0..20).map { it * .02f } + 1f
    for (t in times) for ((index, dot) in turns.withIndex()) {
        for ((travelIndex, travel) in travels.withIndex()) {
            val weight = follow(t, dot, travel)
            check(weight.isFinite() && weight in 0f..1f)
            check(abs(weight - follow(t, -dot, travel)) <= tolerance)
            if (index > 0) check(weight + tolerance >= follow(t, turns[index - 1], travel))
            if (travelIndex > 0) {
                check(weight + tolerance >= follow(t, dot, travels[travelIndex - 1]))
            }
            if (t >= .94f) check(weight == 1f)
        }
    }
    for ((previous, current) in times.zipWithNext()) for (dot in turns) {
        for (travel in travels) {
            check(follow(current, dot, travel) + tolerance >= follow(previous, dot, travel))
        }
    }
}

private fun rotationDot(degrees: Int) = cos(degrees * PI / 360.0).toFloat()

private fun WindowExpansion.checkStereoCoverage() {
    val finalWidth = width(1f)
    val radiusX = halfWidth * finalWidth
    val radiusY = halfHeight * height(1f, finalWidth)
    val cornerOffset = 1.14 * tan(60.0 * PI / 180.0)
    for (eyeOffset in listOf(-.036, .036)) {
        for (horizontal in listOf(-1, 1)) for (vertical in listOf(-1, 1)) {
            val x = (eyeOffset + horizontal * cornerOffset) / radiusX
            val y = vertical * cornerOffset / radiusY
            check(x * x + y * y < 1.0) {
                "Final oval clips eye at $eyeOffset m, corner ($horizontal, $vertical)"
            }
        }
    }
}
