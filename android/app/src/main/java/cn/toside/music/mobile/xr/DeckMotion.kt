package cn.toside.music.mobile.xr

import kotlin.math.abs
import kotlin.math.roundToInt

/** Metres relative to the volume. Never restore a physical room or headset pose. */
internal data class DeckPoint(val x: Float, val y: Float, val z: Float) {
    fun pack() = "$x,$y,$z"

    // Original translation envelope. DeckPose further restricts angled poses.
    fun bounded() = DeckPoint(x.coerceIn(-.21f,.21f), y.coerceIn(-.20f,-.115f), z.coerceIn(-.105f,.115f))

    companion object {
        val HOME = DeckPoint(0f,-.136f,0f)
        fun restore(value: String?): DeckPoint {
            val xyz = value?.split(',') ?: return HOME
            if (xyz.size != 3) return HOME
            val values = xyz.map { it.toFloatOrNull()?.takeIf(Float::isFinite) ?: return HOME }
            val point = DeckPoint(values[0],values[1],values[2])
            return point.takeIf { it == it.bounded() } ?: HOME
        }
    }
}

internal const val PLATTER_X = -.052f
internal enum class DeckRelease { NONE, RETURN, DROP, PLACE, CANCEL }

/** Verify a release against the same hand that closed, when the OS supplies
 * a hand stream. Seeing the other hand open must not accept a lost pinch. */
internal class DeckGrip {
    private var side = 0
    private var lost = false
    var opened = false
        private set
    val observed get() = side != 0

    fun sample(left: Float?, right: Float?) {
        if (!observed) {
            val a = left != null && left in .0001f.. .024f
            val b = right != null && right in .0001f.. .024f
            if (a == b) return
            side = if (a) -1 else 1
        }
        val gap = if (side < 0) left else right
        when {
            gap == null || gap !in .0001f.. .25f -> {
                lost = true
                opened = false
            }
            gap <= .024f -> {
                lost = false
                opened = false
            }
            // A hand reappearing already open is not a witnessed release.
            gap >= .032f && !lost -> opened = true
        }
    }

    fun reset() { side=0; opened=false; lost=false }
}

internal enum class DeckTool { LOCKED, MOVE, TURN }

/** One atomic preference for position and orientation, relative to the LX
 * volume. A missing or invalid pose falls back to the pre-104 position. */
internal object DeckPlacementStore {
    fun pack(pose: DeckPose) = "${pose.position.pack()},${pose.yaw},${pose.pitch}"

    fun unpack(saved: String?, legacy: String?): DeckPose {
        fun previous() = DeckPose(DeckPoint.restore(legacy)).bounded()
        val parts = saved?.split(',') ?: return previous()
        if (parts.size != 5) return previous()
        val v = parts.map { it.toFloatOrNull()?.takeIf(Float::isFinite) ?: return previous() }
        if (v[3] < -180f || v[3] >= 180f || v[4] !in 0f..40f) return previous()
        val pose = DeckPose(DeckPoint(v[0],v[1],v[2]), v[3], v[4])
        return if (pose.bounded() == pose) pose else previous()
    }
}

/** Locked is the only listening state. An edit has a committed snapshot
 * and a per-grab snapshot. Releasing previews the pose, never saves it. */
internal class DeckMotion(initial: DeckPose = DeckPose()) {
    constructor(point: DeckPoint): this(DeckPose(point))
    var pose = initial.bounded()
        private set
    val position get() = pose.position
    var tool = DeckTool.LOCKED
        private set
    val editing get() = tool != DeckTool.LOCKED
    private var committed = pose
    private var grabStart = pose
    var cursor = position
        private set
    var sleeve = -1
        private set
    var moving = false
        private set
    var canDrop = false
        private set
    var steps = 0
        private set
    val busy get() = moving || sleeve >= 0
    private var origin = position
    private var suspect = false
    private var beforeReset = false
    private var secondsIdle = 0f
    private var travelX = 0f
    private var travelY = 0f
    private var travelZ = 0f
    private var horizontal = true

    fun edit(): Boolean {
        if (busy || editing) return false
        tool = DeckTool.MOVE
        return true
    }

    fun choose(next: DeckTool): Boolean {
        if (!editing || busy || next == DeckTool.LOCKED) return false
        tool = next
        return true
    }

    fun lock(): DeckPose? {
        if (!editing || busy) return null
        tool = DeckTool.LOCKED
        committed = pose
        return committed
    }

    fun discard(): Boolean {
        if (!editing) return false
        cancel()
        pose = committed
        cursor = position
        tool = DeckTool.LOCKED
        return true
    }

    fun nudge(yaw: Float, pitch: Float): Boolean {
        if (!editing || busy || !yaw.isFinite() || !pitch.isFinite()) return false
        pose = pose.copy(yaw = pose.yaw + yaw, pitch = pose.pitch + pitch).bounded()
        cursor = position
        return true
    }

    fun reset(): Boolean {
        if (!editing || busy) return false
        pose = DeckPose()
        cursor = position
        return true
    }

    fun beginDeck(): Boolean {
        if (!editing || busy) return false
        moving = true
        grabStart = pose
        origin = position
        cursor = position
        travelX = 0f
        travelY = 0f
        travelZ = 0f
        return true
    }

    fun beginSleeve(index: Int, start: DeckPoint): Boolean {
        if (editing || busy || index<0) return false
        sleeve = index
        origin = start
        cursor = start
        return true
    }

    private fun adjust(dx: Float,dy: Float,dz: Float,ray: Boolean) {
        travelX+=dx
        travelY+=dy
        travelZ+=dz
        val deadZone = if(ray) .008f else .005f
        if(steps==0) {
            val motion = travelX*travelX + travelY*travelY +
                if(tool==DeckTool.MOVE) travelZ*travelZ else 0f
            if(motion < deadZone*deadZone) return
            // Choose a single axis at the start of a rotation. Vertical
            // finger jitter cannot alter the tilt during a horizontal turn.
            horizontal = abs(travelX)>=abs(travelY)
        }
        steps++
        if(tool==DeckTool.TURN) {
            val yaw = if(horizontal) grabStart.yaw - (travelX*540f).roundToInt() else grabStart.yaw
            val pitch = if(horizontal) grabStart.pitch else grabStart.pitch + (travelY*210f).roundToInt()
            pose = grabStart.copy(yaw=yaw, pitch=pitch).bounded()
        } else {
            val p = position
            pose = pose.copy(position=DeckPoint(p.x+travelX,p.y+travelY,p.z+travelZ)).bounded()
            travelX = 0f
            travelY = 0f
            travelZ = 0f
        }
        cursor = position
    }

    // Event deltas are PICO view pixels, +Y down. Reject discontinuous ray
    // resets without treating a tracking loss as a move onto the platter.
    fun drag(dx: Float, dy: Float, dz: Float, ray: Boolean = false): Boolean {
        if (!busy || !dx.isFinite() || !dy.isFinite() || !dz.isFinite()) return false
        secondsIdle = 0f
        val magnitude = dx*dx + dy*dy + dz*dz
        if (magnitude < .005f) return true
        if (magnitude > 300f*300f) {
            if (suspect) return false
            beforeReset = canDrop
            suspect = true
            canDrop = false
            return true
        }
        suspect = false
        // Gaze/ray drags are projected to the plane of the selected object.
        // The emulator's 1.15 m ray magnifies XY by about three relative to a
        // direct hand pose. Do not apply this correction to physical grabs.
        val scale = if (ray) .000132f else .0004f
        if (moving) {
            adjust(dx*scale,-dy*scale,dz*.0004f,ray)
            return true
        }
        steps++
        // A grip can begin on the outermost jacket of either curved shelf.
        // Do not snap the first sample back into the old three-record row.
        cursor = DeckPoint((cursor.x+dx*scale).coerceIn(-.475f,.475f),
            (cursor.y-dy*scale).coerceIn(-.255f,.315f),
            (cursor.z+dz*.0004f).coerceIn(-.195f,.265f))
        canDrop = steps >= 2 && pose.inDropZone(cursor,origin)
        return true
    }

    // The OS normally sends onDragCancel. Abandon an orphan if no hand
    // updates arrive at all after a suspended or lost tracking stream.
    fun timedOut(dt: Float): Boolean {
        if (!busy) return false
        secondsIdle += dt
        return secondsIdle > 8f
    }

    fun release(openHand: Boolean = false): DeckRelease {
        val outcome = when {
            !busy -> DeckRelease.NONE
            // Some PICO releases append a single jump back to the original
            // ray. Save only the last good placement, never the jump. For a
            // record drop, an ambiguous release must never start playback.
            steps == 0 || (suspect && steps < 3) -> DeckRelease.CANCEL
            moving -> if(pose != grabStart) DeckRelease.PLACE else DeckRelease.CANCEL
            suspect -> if (beforeReset && openHand) DeckRelease.DROP else DeckRelease.CANCEL
            canDrop -> DeckRelease.DROP
            else -> DeckRelease.RETURN
        }
        if (outcome == DeckRelease.PLACE) moving = false
        cancel()
        return outcome
    }

    fun cancel() {
        if (moving) {
            pose = grabStart
            cursor = position
        }
        moving = false
        sleeve = -1
        steps = 0
        suspect = false
        beforeReset = false
        canDrop = false
        secondsIdle = 0f
    }

}

/** A 33⅓ RPM disc, with the stylus crossing the grooves only when raised. */
internal class DeckMotor {
    var angle = 0f
        private set
    var pitch = -3.8f
        private set
    var yaw = -1f
        private set
    private var degreesPerSecond = 0f
    private var lastTrack = ""
    private var cue = 0f

    fun tick(dt: Float, playing: Boolean, rate: Float, track: String, progress: Float) {
        if (track != lastTrack) {
            lastTrack = track
            cue = .26f
        }
        val target = if (playing) 200f*rate.coerceIn(.5f,2f) else 0f
        degreesPerSecond += (target-degreesPerSecond).coerceIn(-dt*630f,dt*630f)
        angle = (angle+degreesPerSecond*dt)%360f
        val desired = if (playing) -28f-19.5f*progress.coerceIn(0f,1f) else -1f
        val difference = desired-yaw
        cue = (cue-dt).coerceAtLeast(0f)
        val raised = !playing || cue > 0f || abs(difference)>1f
        // The imported stylus tip is 213.7 mm ahead and 22.35 mm below the
        // pivot. At 0.6° it sits just above the 41.2 mm groove surface.
        pitch += ((if (raised) -3.8f else .6f)-pitch).coerceIn(-dt*18f,dt*12f)
        if (pitch < -2.5f || !raised) {
            // Smooth the one-second upstream progress ticks over the groove.
            val amount = if (pitch>.45f && abs(difference)>.001f) difference*(6f*dt).coerceAtMost(1f) else difference
            yaw += amount.coerceIn(-dt*60f,dt*60f)
        }
    }
}
