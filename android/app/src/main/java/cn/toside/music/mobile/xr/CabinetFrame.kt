package cn.toside.music.mobile.xr

import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import kotlin.math.*

internal fun cabinetGeometry(layout: CabinetLayout): MeshModel = CabinetFrame(layout).build()

/** Sweep a moulding from the back around the outside, then into each bay.
 * The two bays share a seam at the centre of the shelf. There are no hidden
 * boxes or coplanar decals behind the brass and the under-shelf lights. */
private class CabinetFrame(private val layout: CabinetLayout) {
    private val points = ArrayList<Vector3>()
    private val normals = ArrayList<Vector3>()
    private val colors = ArrayList<Color4>()
    private val indices = ArrayList<Int>()
    private val palette = HashMap<Int, Color4>()
    private val half = layout.halfArc
    private val ribs = ceil(2f*half/.052f).toInt()

    // The coordinates of each section are inset from the cabinet perimeter
    // and depth towards the listener, both in metres.
    private class Section(val inset: Float, val depth: Float, val rgb: Int)
    private class Vertex(val p: Vector3, val color: Color4)
    private class Loop(val floor: List<Vertex>, val right: List<Vertex>,
                       val ceiling: List<Vertex>, val left: List<Vertex>)

    private fun vertex(u: Float, y: Float, depth: Float, rgb: Int, gain: Float): Vertex {
        // Round just the outside corners in the unrolled surface. The inner
        // corners stay square to accommodate the edges of a full-size sleeve.
        val corner = .010f
        val dx = (abs(u)-half+corner).coerceAtLeast(0f)
        val dy = (maxOf(layout.bottom-y,y-layout.top)+corner).coerceAtLeast(0f)
        val tuck = if (dx>0f && dy>0f) 1f-maxOf(dx,dy)/hypot(dx,dy) else 0f
        val angle = (u-sign(u)*dx*tuck)/layout.radius
        val height = y + (if (y<layout.bottom+corner) dy else -dy)*tuck
        val r = layout.radius-depth
        val pos = Vector3(r*sin(angle),height,-.012f+layout.radius-r*cos(angle))
        val c = palette.getOrPut(rgb) { linearColor(rgb) }
        return Vertex(pos,Color4(c.red*gain,c.green*gain,c.blue*gain,1f))
    }

    private fun strip(a: List<Vertex>, b: List<Vertex>) {
        val base = points.size
        for (i in a.indices) {
            // Smooth along a rail, keep a hard normal across each bevel.
            val t = a[minOf(i+1,a.lastIndex)].p - a[maxOf(i-1,0)].p
            val v = b[i].p - a[i].p
            val x = t.y*v.z-t.z*v.y
            val y = t.z*v.x-t.x*v.z
            val z = t.x*v.y-t.y*v.x
            val length = sqrt(x*x+y*y+z*z)
            val normal = Vector3(x/length,y/length,z/length)
            points.add(a[i].p); colors.add(a[i].color); normals.add(normal)
            points.add(b[i].p); colors.add(b[i].color); normals.add(normal)
            if (i==0) continue
            val j = base+i*2
            indices.add(j-2); indices.add(j); indices.add(j-1)
            indices.add(j-1); indices.add(j); indices.add(j+1)
        }
    }

    // Keep the same sample count all the way from the rear to the lining.
    // The narrow pair either side of a joint cuts a shallow vertical groove.
    private fun across(width: Float, y: Float, section: Section, gain: Float = 1f,
                       fluted: Boolean = false): List<Vertex> {
        val row = ArrayList<Vertex>(3*ribs+5)
        fun sample(u: Float, groove: Boolean = false) {
            val shade = .91f + .06f*cos(21f*u) + .03f*sin(54f*u)
            val cut = fluted && groove
            row.add(vertex(u,y,section.depth - (if (cut) .0016f else 0f),section.rgb,
                gain*shade*(if (cut) .36f else 1f)))
        }
        sample(-width)
        sample(-width+.004f)
        val span = width-.010f
        val pitch = 2f*span/ribs
        for (i in 0 until ribs) {
            val start = -span+i*pitch
            sample(start)
            sample(start+.003f,true)
            sample(start+.006f)
        }
        sample(span)
        sample(width-.004f)
        sample(width)
        return row
    }

    private fun levels(low: Float, high: Float): List<Float> {
        val divider = layout.divider
        if (divider!=null && low<divider && high>divider)
            return levels(low,divider).dropLast(1) + levels(divider,high)
        return listOf(low,low+.004f,low+.026f,high-.046f,high-.016f,high-.004f,high)
    }

    private fun loop(section: Section, low: Float, high: Float, light: Boolean): Loop {
        val w = half-section.inset
        val levels = levels(low,high)
        fun side(u: Float, gain: Float): List<Vertex> {
            return levels.map { vertex(u,it,section.depth,section.rgb,gain) }
        }
        val lamp = if (light) Section(section.inset,section.depth,0xFFDA98) else section
        return Loop(across(w,low,section),side(w,.79f),
            across(w,high,lamp,if (light) 1f else .86f),side(-w,.94f))
    }

    private fun join(a: Loop, b: Loop) {
        strip(a.floor,b.floor)
        strip(a.right,b.right)
        strip(b.ceiling,a.ceiling)
        strip(b.left,a.left)
    }

    private fun bay(bottom: Float, top: Float, seam: Section) {
        // The outermost jacket is pulled parallel to world Z. Flare the
        // jambs outwards towards the front so its rear corner clears them.
        val steps = listOf(seam,
            Section(.0075f,.0060f,0x753F2C),
            Section(.0100f,.0020f,0x49281E),
            Section(.0125f,-.0020f,0x9A5A33),
            Section(.0125f,-.0050f,0x73402A),
            Section(.0125f,-.0075f,0x4C2A1F),
            Section(.0125f,-.0160f,0x251919))
        var last: Loop? = null
        for (s in steps) {
            val inset = s.inset-seam.inset
            val ring = loop(s,bottom+inset,top-inset,s===steps[3] || s===steps[4])
            last?.let { join(it,ring) }
            last = ring
        }
        val lining = steps.last()
        val inset = lining.inset-seam.inset
        val levels = levels(bottom+inset,top-inset)
        val rim = checkNotNull(last)
        var row = rim.floor
        // Warm falloff from the recessed strip, dark felt in the middle.
        val tints = intArrayOf(0x3D2A22,0x231E20,0x292123,0x59372A,0x96603B)
        for ((i,c) in tints.withIndex()) {
            val next = across(half-lining.inset,levels[i+1],Section(lining.inset,lining.depth,c),fluted=true)
            strip(row,next)
            row = next
        }
        strip(row,rim.ceiling)
    }

    fun build(): MeshModel {
        val seam = Section(.0055f,.0095f,0xA96640)
        val moulding = listOf(
            Section(.0030f,-.0320f,0x442922),
            Section(0f,-.0290f,0x6B402C),
            Section(0f,.0055f,0x563123),
            Section(.0010f,.0080f,0x955638),
            Section(.0025f,.0095f,0xBF8053),
            Section(.0034f,.0095f,0x704025),
            Section(.0038f,.0098f,0xF6D293),
            Section(.0050f,.0098f,0xB88749),seam)
        var last: Loop? = null
        for (s in moulding) {
            val low = layout.bottom+s.inset
            val high = layout.top-s.inset
            val ring = loop(s,low,high,false)
            val previous = last
            if (previous==null) {
                // Continue the curved corner samples across the rear panel.
                var row = ring.floor
                val heights = levels(low,high)
                for (i in 1 until heights.lastIndex) {
                    val next = across(half-s.inset,heights[i],s)
                    strip(next,row)
                    row = next
                }
                strip(ring.ceiling,row)
            } else join(previous,ring)
            last = ring
        }
        val low = layout.bottom+seam.inset
        val high = layout.top-seam.inset
        val divider = layout.divider
        if (divider==null) bay(low,high,seam) else {
            bay(low,divider,seam)
            bay(divider,high,seam)
        }
        return MeshModel(positions=points,triangleIndices=indices,normals=normals,colors=colors)
    }
}
