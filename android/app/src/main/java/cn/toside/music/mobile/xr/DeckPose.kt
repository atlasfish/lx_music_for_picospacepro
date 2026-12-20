package cn.toside.music.mobile.xr

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val RAD = .017453293f
private const val JACKET = .0985f
private const val HALF_SPINE = .005f
private const val SNAP_HEIGHT = .1257f
private const val ARM_CLEARANCE = .098f
private const val ROW_CLEARANCE = .042f

/** Metric volume coordinates, +Z towards the listener. Pitch the outer frame,
 * then turn the mechanism in its own plane, including the arm and drop guide. */
internal data class DeckPose(
    val position: DeckPoint = DeckPoint.HOME,
    val yaw: Float = 0f,
    val pitch: Float = 27f
) {
    private val c = cos(pitch * RAD)
    private val s = sin(pitch * RAD)
    private val cy = cos(yaw * RAD)
    private val sy = sin(yaw * RAD)

    fun world(x: Float, y: Float, z: Float): DeckPoint {
        val depth = z*cy - x*sy
        return DeckPoint(position.x + x*cy + z*sy, position.y + y*c - depth*s,
            position.z + y*s + depth*c)
    }

    val platter get() = world(PLATTER_X, .0383f, 0f)
    // Lower the hovering jacket a little near the row instead of shifting
    // the entire deck. Even the lowest hover clears the raised stylus.
    private val snapRise = (JACKET+PLATTER_X*sy)*s
    val snap: DeckPoint get() {
        val cap = (ROW_CLEARANCE-position.y-snapRise)/c - HALF_SPINE
        return world(PLATTER_X, minOf(SNAP_HEIGHT,cap), 0f)
    }
    val sleevePitch get() = pitch - 90f

    // Support distances along the turned axes. The rounded 460 x 350 mm
    // plinth and its feet have different outlines. Bound the moving arm and
    // controls separately so the tallest point isn't pinned to every corner.
    private val width = minOf(.283f, .231f*abs(cy) + .178f*abs(sy))
    private val depth = minOf(.283f, .231f*abs(sy) + .178f*abs(cy))
    private val feet = .184f*abs(sy) + .126f*abs(cy) + .027f
    private fun upperDepth(a: Float, b: Float): Float {
        // Signed support of [-.210,.214] x [-.174,.157] in the XZ plane.
        val arm = maxOf(-.210f*a,.214f*a) + maxOf(-.174f*b,.157f*b)
        return minOf(.260f,arm)
    }
    private val front = maxOf(depth*c + .023f*s, upperDepth(-sy,cy)*c + .083f*s) + .003f
    private val top = maxOf(depth*s + .023f*c, upperDepth(sy,-cy)*s + .083f*c) + .002f

    fun bounded(): DeckPose {
        val turn = if (yaw.isFinite()) yaw % 360f else 0f
        val heading = when {
            turn == 0f -> 0f // A negative full turn would otherwise persist as -0.0.
            turn >= 180f -> turn - 360f
            turn < -180f -> turn + 360f
            else -> turn
        }
        val tilt = if (pitch.isFinite()) pitch.coerceIn(0f,40f) else 27f
        if (heading.toBits() != yaw.toBits() || tilt != pitch) return copy(yaw=heading,pitch=tilt).bounded()
        val at = if (position.x.isFinite() && position.y.isFinite() && position.z.isFinite())
            position.bounded() else DeckPoint.HOME

        val bottom = maxOf(depth*s + .039f*c, feet*s + .059f*c)
        val rear = maxOf(depth*c + .039f*s, feet*c + .059f*s)
        val low = maxOf(-.20f, bottom - .365f)
        // Preserve a corridor in front for a loose jacket. At high tilt the
        // rear can be taller than the shelf if it lies behind the jackets.
        var forward = .315f - front
        if (s > 0f) {
            // Apply this limit continuously, including when the back of the
            // deck just clears the row. Switching it on at contact would
            // produce a visible depth jump while turning near the front.
            forward = minOf(forward, ((ROW_CLEARANCE-low-.004f)*c - ARM_CLEARANCE)/s - .048f)
        }
        val z = at.z.coerceIn(rear-.35f,forward)
        val rowLimit = maxOf(ROW_CLEARANCE-top, ROW_CLEARANCE-(ARM_CLEARANCE+(z+.048f)*s)/c)
        val snapLimit = ROW_CLEARANCE - ((.108f+HALF_SPINE)*c + snapRise)
        val y = at.y.coerceIn(low,minOf(rowLimit,snapLimit).coerceAtLeast(low))
        val result = DeckPoint(at.x,y,z)
        return if (position==result) this else copy(position=result)
    }

    /** Match the projected platter in XY. Keep the original small vertical
     * aim allowance and compensate for the inspection lift in depth. */
    fun inDropZone(cursor: DeckPoint, origin: DeckPoint): Boolean {
        val center = platter
        val x = (cursor.x-center.x)/.145f
        val y = (cursor.y-center.y-.010f)/.092f
        val z = cursor.z - (origin.z+.042f).coerceAtLeast(0f)
        return origin.y-cursor.y > .05f && x*x+y*y < 1f && abs(z-center.z)<.235f
    }

    /** Keep the jacket clear of both the mechanism and neighbouring jackets.
     * The jacket rotates about world X only. This correction never moves the
     * logical cursor used for hit testing. */
    fun sleeveDepth(sx: Float, sy: Float, sz: Float, pitch: Float = -6f,
                    scale: Float = 1f, slot: Float = sx): Float {
        val angle = pitch * RAD
        val radiusX = JACKET*scale
        val radiusY = radiusX*abs(cos(angle)) + HALF_SPINE*scale*abs(sin(angle))
        val radiusZ = radiusX*abs(sin(angle)) + HALF_SPINE*scale*abs(cos(angle))
        val normal = angle - this.pitch*RAD
        val radiusN = radiusX*abs(cos(normal)) + HALF_SPINE*scale*abs(sin(normal))
        val rise = sy-position.y
        // Horizontal tables have no depth component in their surface normal.
        val above = if (s>0f) (ARM_CLEARANCE + radiusN - rise*c)/s else Float.POSITIVE_INFINITY
        val sideGap = abs(sx-position.x) - width - radiusX
        val topGap = rise - top - radiusY
        val fade = maxOf(sideGap/.04f,topGap/.005f).coerceIn(0f,1f)
        val safe = position.z + minOf(above,front+radiusZ)
        val deckZ = sz + (safe-sz).coerceAtLeast(0f)*(1f-fade)
        val lateral = abs(sx-slot) + radiusX - JACKET
        val row = minOf(lateral/.022f,(sy+radiusY-ROW_CLEARANCE)/.005f).coerceIn(0f,1f)
        return deckZ + (-.032f+radiusZ-deckZ).coerceAtLeast(0f)*row
    }
}
