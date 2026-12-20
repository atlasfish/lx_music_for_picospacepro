package cn.toside.music.mobile.xr

// Standalone JVM test. Compile with the app's DeckMotion.kt and run DeckMotionTestKt.
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.hypot

private fun DeckMotion.lower(index: Int, inspect: Boolean = false) {
    val from = if (inspect) DeckPoint(0f,.09f,.211f) else DeckPoint((index-1)*.222f,.146f,-.042f)
    beginSleeve(index,from)
    val dx=(position.x+PLATTER_X-from.x)/.0004f/12f
    val dy=(from.y-position.y-.044f)/.0004f/12f
    repeat(12) { check(drag(dx,dy,0f)) }
}

private fun checkGesture() {
    val start = DeckPoint.HOME
    for (bad in listOf(null, "", "1,2", "NaN,-0.14,0", "0,-0.13,Infinity", "2,-0.14,0", "0,0,0")) {
        check(DeckPoint.restore(bad) == start)
    }
    val motion = DeckMotion(start)
    check(motion.release() == DeckRelease.NONE)
    motion.beginSleeve(1, DeckPoint(0f,.146f,-.042f))
    check(motion.release() == DeckRelease.CANCEL)
    motion.beginSleeve(1, DeckPoint(0f,.146f,-.042f))
    repeat(4) { motion.drag(0f,-20f,15f) }
    check(!motion.canDrop && motion.release() == DeckRelease.RETURN)
    motion.lower(1)
    check(motion.canDrop)
    motion.cancel()
    check(motion.release() == DeckRelease.NONE && motion.sleeve == -1)
    motion.lower(1)
    check(motion.drag(350f,420f,0f))
    check(motion.release() == DeckRelease.CANCEL)
    motion.lower(1)
    check(motion.drag(350f,420f,0f))
    check(motion.release(openHand=true) == DeckRelease.DROP)
    motion.lower(1)
    check(!motion.drag(0f,0f,Float.NaN))
    motion.cancel()
    motion.lower(1)
    check(motion.timedOut(8.2f))
    motion.cancel()
    check(motion.release()==DeckRelease.NONE)
    check(motion.edit())
    check(motion.beginDeck())
    repeat(10) { motion.drag(100f,50f,-100f) }
    check(motion.position == DeckPoint(.21f,-.2f,-.105f))
    motion.cancel()
    check(motion.position == start)
    motion.beginDeck()
    motion.drag(-105f,-10f,50f)
    motion.drag(500f,0f,0f)
    check(motion.release()==DeckRelease.CANCEL && motion.position==start)
    check(motion.discard())
    // The emulator projects Drag-Lx .033 .245 as ~251 / 1864 view pixels.
    motion.beginSleeve(0, DeckPoint(-.111f,.146f,-.042f))
    repeat(24) { check(motion.drag(251f/24,1864f/24,-.27f,true)) }
    check(motion.release()==DeckRelease.DROP)
    check(motion.edit())
    check(motion.beginDeck())
    repeat(24) { check(motion.drag(-1450f/24,0f,.15f,true)) }
    val lastStable = motion.position
    check(motion.drag(1450f,0f,0f,true))
    check(motion.release()==DeckRelease.PLACE && motion.position==lastStable)
    motion.reset()
    for (side in listOf(-1f,1f)) {
        motion.beginDeck()
        repeat(15) { check(motion.drag(100f*side,50f*side,-100f*side)) }
        check(motion.release()==DeckRelease.PLACE)
        val position = motion.position
        check(position.x == side*.21f)
        check(position.y + .147f < .146f-.197f/2f)
        val loose = DeckPose(position).sleeveDepth(position.x,position.y+.05f,-.15f)
        check(loose-.016f > position.z+.162f)
        check(DeckPose(position).sleeveDepth(.0f,.25f,-.042f) == -.042f)
        val restored = DeckMotion(DeckPoint.restore(position.pack()))
        check(restored.position==position)
        for (index in 0..2) for (inspect in listOf(false,true)) {
            restored.lower(index,inspect)
            check(restored.canDrop && restored.sleeve == index)
            check(restored.release()==DeckRelease.DROP)
            check(restored.release()==DeckRelease.NONE)
            check(restored.position==position && !restored.busy)
        }
        check(!restored.reset())
        check(restored.edit() && restored.reset())
        check(restored.lock()==DeckPose())
        check(restored.position == start)
    }
    println("PASS gestures, cancellation, placement bounds, persistence, reset, 12 single drops")
}

private fun checkClearance() {
    // Test the full swept return from a snapped sleeve, a loose one and a
    // magnified inspection at every extreme of deck travel. Check each corner
    // against the tilted top and front, independently of the renderer.
    for (x in listOf(-.21f,0f,.21f)) for (y in listOf(-.20f,-.115f))
        for (z in listOf(-.105f,.115f)) for (slot in listOf(-.222f,0f,.222f)) {
            val deck=DeckPoint(x,y,z)
            for (pitch in listOf(-63f,-6f,0f)) {
                val start=when(pitch) {
                    -63f -> DeckPoint(x+PLATTER_X,y+.112f,z+.057f)
                    -6f -> DeckPoint(x,y+.05f,z+.184f)
                    else -> DeckPoint(0f,.09f,.211f)
                }
                for (i in 0..100) {
                    val u=i/100f
                    val t=u*u*(3-2*u)
                    val sx=start.x+(slot-start.x)*t
                    val sy=start.y+(.146f-start.y)*t+.031f*sin(Math.PI.toFloat()*u)
                    val depth=start.z+(-.042f-start.z)*t
                    val angle=pitch*(1-t)
                    val scale=if (pitch==0f) 1.56f-.56f*t else 1f
                    val sz=DeckPose(deck).sleeveDepth(sx,sy,depth,angle,scale,slot)
                    if (i==100) check(abs(sz+.042f)<.00001f)
                    val a=Math.toRadians(angle.toDouble())
                    var above=true
                    var front=true
                    var clearRow=true
                    var belowRow=true
                    for (h in listOf(-.0985,.0985)) for (d in listOf(-.005,.005)) {
                        val cy=sy+scale*(h*cos(a)-d*sin(a))
                        val cz=sz+scale*(h*sin(a)+d*cos(a))
                        above=above && (cy-y)*cos(Math.PI*.15)+(cz-z)*sin(Math.PI*.15)>.097
                        front=front && cz-z>.166
                        clearRow=clearRow && cz>-.037
                        belowRow=belowRow && cy<.0475
                    }
                    check(abs(sx-x)>.23+.0985*scale || sy-y>.151+.099*scale || above || front)
                    check(abs(sx-slot)+.0985*scale<.1235 || belowRow || clearRow)
                }
            }
        }
    println("PASS jacket clearance through 108 returns, inspection, neighbouring covers and tilted deck")
}

private fun checkMotor() {
    val motor=DeckMotor()
    val step=1f/90f
    fun tick(progress: Float, playing: Boolean = true, track: String = "A") {
        val previous = motor.yaw
        motor.tick(step,playing,1f,track,progress)
        val pitch = Math.toRadians(motor.pitch.toDouble())
        val height = .066 - .02235044*cos(pitch) - .21371903*sin(pitch)
        check(height>=.0412) { "Stylus intersects the disc at $height m" }
        if (abs(motor.yaw-previous)>.3f && abs(motor.yaw+28f)>1f && motor.pitch > -2.5f) {
            check(abs((motor.yaw+28f)+19.5f*progress)<1f) { "Could not raise stylus before seek" }
        }
    }
    repeat(135) { tick(0f) }
    check(abs(motor.yaw+28f)<.001f && abs(motor.pitch-.6f)<.001f)
    val rotation=motor.angle
    repeat(90) { tick(0f) }
    check(abs((motor.angle-rotation+360f)%360f-200f)<.01f)
    repeat(135) { tick(1f) }
    check(abs(motor.yaw+47.5f)<.001f && abs(motor.pitch-.6f)<.001f)
    val a=Math.toRadians(motor.yaw.toDouble())
    val radius=hypot(.211+.00187645*cos(a)+.21371903*sin(a),-.102+.21371903*cos(a)-.00187645*sin(a))
    check(radius in .055.. .15)
    repeat(135) { tick(.5f,track="B") }
    check(abs(motor.yaw+37.75f)<.001f)
    repeat(135) { tick(.5f,false,"B") }
    check(abs(motor.yaw+1f)<.001f && motor.pitch<0)
    val stopped=motor.angle
    repeat(60) { tick(.5f,false,"B") }
    check(stopped==motor.angle)
    println("PASS 33 1/3 RPM, cue lift and return, stylus clearance, inner groove, track switch")
}

fun main() {
    val grip = DeckGrip()
    grip.sample(null,null)
    check(!grip.observed)
    grip.sample(.022f,.054f)
    check(grip.observed && !grip.opened)
    grip.sample(null,.065f)
    check(!grip.opened)
    grip.sample(.045f,.065f)
    check(!grip.opened)
    grip.sample(.021f,.065f)
    grip.sample(.045f,.065f)
    check(grip.opened)
    for (bad in listOf(Float.NaN,0f,.5f,Float.POSITIVE_INFINITY)) {
        grip.sample(bad,.065f)
        check(!grip.opened)
        grip.sample(.024f,.065f)
        grip.sample(.04f,.065f)
        check(grip.opened)
    }
    grip.reset()
    grip.sample(.065f,.019f)
    grip.sample(.065f,null)
    check(grip.observed && !grip.opened)
    grip.sample(null,.042f)
    check(!grip.opened)
    grip.sample(null,.021f)
    grip.sample(null,.042f)
    check(grip.opened)
    println("PASS left and right pinch release, missing joint signal, other hand isolation")
    checkGesture()
    checkClearance()
    checkMotor()
}
