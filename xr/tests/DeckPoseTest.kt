package cn.toside.music.mobile.xr

import kotlin.math.*

private fun closeTo(a: Float, b: Float) = abs(a-b)<.00001f

private fun placement() {
    val pose = DeckPose()
    check(pose.bounded()==pose)
    check(abs(pose.snap.y-pose.position.y-.112f)<.0001f && abs(pose.snap.z-.057f)<.0001f)
    check(pose.sleevePitch == -63f)
    check(DeckPose(yaw=360f).bounded()==pose)
    check(DeckPose(yaw=-360f).bounded()==pose)
    check(DeckPose(yaw=270f,pitch=91f).bounded().yaw == -90f)
    check(DeckPose(yaw=Float.NaN,pitch=Float.POSITIVE_INFINITY).bounded()==pose)
    val flat = DeckPose(yaw=90f,pitch=0f)
    check(closeTo(flat.platter.z,.052f) && closeTo(flat.platter.x,0f))
    check(closeTo(flat.copy(yaw=180f).platter.x,.052f))
    check(closeTo(flat.copy(yaw=-90f).platter.z,-.052f))
    val origin = DeckPoint(.222f,.146f,-.042f)
    check(!pose.inDropZone(pose.platter.copy(x=.1f),origin))
    check(!pose.inDropZone(pose.platter.copy(y=.01f),origin))
    check(!pose.inDropZone(pose.platter.copy(z=.265f),origin))
    check(!pose.inDropZone(pose.platter,pose.platter))
}

private fun checkSweep(d: DeckPose) {
    val p=d.position
    val angle=Math.toRadians(d.pitch.toDouble())
    val turn=Math.toRadians(d.yaw.toDouble())
    val s=sin(angle)
    val c=cos(angle)
    val x=PLATTER_X*cos(turn)
    val z=-PLATTER_X*sin(turn)
    val plate=d.platter
    check(abs(plate.x-p.x-x)<.00001 && abs(plate.y-p.y-.0383*c+z*s)<.00001 &&
        abs(plate.z-p.z-.0383*s-z*c)<.00001)
    val hover=d.snap
    check(abs(hover.x-plate.x)<.00001)
    check(abs((hover.y-plate.y)*s-(hover.z-plate.z)*c)<.00001)
    check((hover.y-p.y)*c+(hover.z-p.z)*s>.1079)
    check(hover.y+.0985*s+.005*c<.043)
    for (origin in listOf(DeckPoint(.222f,.146f,-.042f),DeckPoint(0f,.09f,.211f))) {
        check(d.inDropZone(plate.copy(z=origin.z),origin)) { "Missed $d from $origin" }
    }
    check(abs(plate.x)<.365f && plate.y in -.255f.. .268f)
    check(closeTo(d.sleeveDepth(hover.x,hover.y,hover.z,d.sleevePitch,slot=.222f),hover.z))
    // The loose jacket can be dragged right up against the front of the
    // volume. Its farthest point includes the angle and the printed face.
    val loose=d.sleeveDepth(p.x,p.y,.265f+.032f)
    val angleLoose=Math.toRadians(6.0)
    check(loose+.0985*sin(angleLoose)+.005*cos(angleLoose)<.352)
    // Physical corners, feet, platter rim and raised rear counterweight.
    for (side in listOf(-1f,1f)) for (end in listOf(-1f,1f)) {
        val foot=d.world(side*.184f,-.059f,end*.126f)
        check(foot.y-.027*s>=-.3651 && abs(foot.z)+.027*c<=.3501)
        val corner=d.world(side*.224f,-.0385f,end*.169f)
        check(corner.y>=-.3651 && abs(corner.x)<=.584 && abs(corner.z)<=.3501)
        val top=d.world(side*.224f,.014f,end*.169f)
        val arm=d.world(.20f,.081f,-.163f)
        for (v in listOf(top,arm)) {
            check(v.y<.0475f || v.z<-.047f || v.z>-.037f)
        }
    }
}

private fun returnPath(d: DeckPose, slot: Float, mode: Int) {
    val p=d.position
    val start=when(mode) {
        0 -> d.snap
        1 -> DeckPoint(p.x,p.y+.05f,d.sleeveDepth(p.x,p.y+.05f,-.15f,slot=slot))
        else -> DeckPoint(0f,.09f,.211f)
    }
    val pitch=when(mode) { 0 -> d.sleevePitch; 1 -> -6f; else -> 0f }
    val alpha=Math.toRadians(d.pitch.toDouble())
    val beta=Math.toRadians(d.yaw.toDouble())
    val c=cos(alpha)
    val s=sin(alpha)
    val depth=min(.282,.23*abs(sin(beta))+.178*abs(cos(beta)))
    val width=min(.282,.23*abs(cos(beta))+.178*abs(sin(beta)))
    val front=max(depth*c+.022*s, min(.259,.21*abs(sin(beta))+.157*max(0.0,cos(beta))+
        .173*max(0.0,-cos(beta)))*c+.082*s)
    val top=max(depth*s+.022*c, min(.259,.21*abs(sin(beta))+.173*max(0.0,cos(beta))+
        .157*max(0.0,-cos(beta)))*s+.082*c)
    for (i in 0..64) {
        val u=i/64f
        val t=u*u*(3-2*u)
        val x=start.x+(slot-start.x)*t
        val y=start.y+(.146f-start.y)*t+.031f*sin(PI.toFloat()*u)
        val z=start.z+(-.042f-start.z)*t
        val scale=if (mode==2) 1.56f-.56f*t else 1f
        val theta=pitch*(1-t)
        val depthZ=d.sleeveDepth(x,y,z,theta,scale,slot)
        val a=Math.toRadians(theta.toDouble())
        val ry=scale*(.0985*abs(cos(a))+.005*abs(sin(a)))
        val rz=scale*(.0985*abs(sin(a))+.005*abs(cos(a)))
        val rn=scale*(.0985*abs(cos(a-alpha))+.005*abs(sin(a-alpha)))
        check(abs(x-p.x)>width+.0985*scale || y-p.y>top+ry || depthZ-p.z>front+rz ||
            (y-p.y)*c+(depthZ-p.z)*s>.083+rn) { "Deck penetration $d mode=$mode t=$t" }
        check(abs(x-slot)+.0985*scale<.1235 || y+ry<.0475 || depthZ-rz>-.037)
        check(depthZ+rz<.352 && depthZ-rz>-.352) { "Depth overflow $d mode=$mode t=$t z=${depthZ+rz}" }
        if (i==64) check(closeTo(depthZ,-.042f))
    }
}

private fun continuousTurns() {
    for (z in listOf(-.105f,0f,.115f)) for (tilt in listOf(0f,27f,40f)) {
        val start=DeckPoint(.21f,-.115f,z)
        var last=DeckPose(start,0f,tilt).bounded()
        for (step in 1..720) {
            val next=DeckPose(start,.5f*step,tilt).bounded()
            check(abs(next.position.z-last.position.z)<.0025f)
            check(abs(next.position.y-last.position.y)<.0025f)
            if (z==0f) check(next.position.z==0f)
            last=next
        }
        check(last==DeckPose(start,0f,tilt).bounded())
    }
}

fun main() {
    placement()
    continuousTurns()
    var paths=0
    for (x in listOf(-.21f,.21f)) for (y in listOf(-.20f,-.115f)) for (z in listOf(-.105f,.115f)) {
        val p=DeckPoint(x,y,z)
        check(DeckPose(p).bounded().position==p)
        for (turn in -180 until 180 step 5) for (tilt in listOf(0f,.01f,10f,20f,27f,35f,40f)) {
            val d=DeckPose(p,turn.toFloat(),tilt).bounded()
            check(d.bounded()==d)
            checkSweep(d)
            if (turn%15==0) for (slot in listOf(-.222f,0f,.222f)) for (mode in 0..2) {
                returnPath(d,slot,mode)
                paths++
            }
        }
    }
    println("PASS deck rotation, shelf and control clearance, ray targets, $paths jacket returns")
}
