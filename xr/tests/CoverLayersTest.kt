package cn.toside.music.mobile.xr

import kotlin.math.abs

private const val DEPTH_SIDE = CoverField.SIDE
private const val ART_SIDE = CoverMatte.SIZE
private const val RED = -0x10000
private const val BLUE = -0xffff01
private const val EPSILON = 1e-7f

private fun field(sample: (Int, Int) -> Int) =
    ByteArray(DEPTH_SIDE * DEPTH_SIDE) { sample(it % DEPTH_SIDE, it / DEPTH_SIDE).toByte() }

private fun subject(x: Int, y: Int) = x in 19..77 && y in 14..62

private fun artwork(inside: (Int, Int) -> Boolean) = IntArray(ART_SIDE * ART_SIDE) {
    val x = (2 * (it % ART_SIDE) + 1) * DEPTH_SIDE / (2 * ART_SIDE)
    val y = (2 * (it / ART_SIDE) + 1) * DEPTH_SIDE / (2 * ART_SIDE)
    if (inside(x, y)) RED else BLUE
}

private fun artIndex(x: Int, y: Int): Int {
    val u = (2 * x + 1) * ART_SIDE / (2 * DEPTH_SIDE)
    val v = (2 * y + 1) * ART_SIDE / (2 * DEPTH_SIDE)
    return v * ART_SIDE + u
}

private fun checkGeometry(layers: CoverLayers) {
    val side = CoverLayers.SIDE
    val run = CoverSpace.SIZE / (side - 1)
    for ((map, rim) in listOf(layers.back to 0f, layers.subject to CoverLayers.GAP)) {
        if (map == null) continue
        check(map.size == side * side && map.all { it.isFinite() && it in 0f..CoverSpace.PEAK })
        for (i in map.indices) {
            val x = i % side
            val y = i / side
            if (x in listOf(0, side - 1) || y in listOf(0, side - 1)) check(abs(map[i] - rim) < EPSILON)
            if (x > 0) check(abs(map[i] - map[i - 1]) <= .85f * run + EPSILON)
            if (y > 0) check(abs(map[i] - map[i - side]) <= .85f * run + EPSILON)
        }
    }
    val front = layers.subject ?: return
    val pose = inspectionPose.copy(point = inspectionPose.point.copy(z = .325f))
    val limit = CoverSpace.limit(pose)
    check(limit > 0f && limit < CoverSpace.PEAK)
    val depthScale = limit / CoverSpace.PEAK * pose.scale
    for (i in front.indices) {
        // These meshes share a grid, so separation at every vertex also
        // bounds separation anywhere inside their triangles.
        check(front[i] - layers.back[i] >= CoverLayers.GAP - EPSILON)
        val worldZ = pose.point.z + pose.scale * CoverSpace.FRONT + front[i] * depthScale
        check(worldZ < .350f)
    }
}

private fun checkMatte(inside: (Int, Int) -> Boolean, inner: Int, outer: Int) {
    val depth = field { x, y -> if (inside(x, y)) 231 else 24 }
    val originalDepth = depth.copyOf()
    val layers = CoverLayers.create(depth)
    check(depth.contentEquals(originalDepth))
    val cut = checkNotNull(layers.cut)
    check(cut.indices.all { cut[it] == inside(it % DEPTH_SIDE, it / DEPTH_SIDE) })
    checkGeometry(layers)

    val original = artwork(inside)
    val back = original.copyOf()
    val foreground = checkNotNull(CoverMatte.split(back, cut))
    check(foreground[inner] == RED && foreground[outer] == 0)
    check(back[outer] == BLUE)
    check(back.indices.all { back[it] ushr 24 == 255 })
    // Even at the red edge, the exposed back should contain only the blue
    // plate and its shadow. The original red silhouette must not ghost.
    check(back.indices.none { back[it] and 0xff0000 != 0 })
    check(back[inner] and 255 in 128..254)
    check(foreground.indices.none {
        foreground[it] ushr 24 >= 128 && original[it] == BLUE
    })

    val cancelledBack = original.copyOf()
    check(CoverMatte.split(cancelledBack, cut) { true } == null)
    check(cancelledBack.contentEquals(original))
    var polls = 0
    check(CoverMatte.split(original.copyOf(), cut) { ++polls >= 3 } == null && polls == 3)
    check(CoverMatte.split(original.copyOf(), BooleanArray(cut.size) { true }) == null)
}

fun main() {
    checkMatte(::subject, artIndex(42, 35), artIndex(110, 90))
    // A transposed and reflected fixture detects swapped axes and a
    // vertical or horizontal flip in the depth-to-artwork transform.
    checkMatte({ x, y -> subject(y, DEPTH_SIDE - 1 - x) }, artIndex(90, 42), artIndex(35, 110))
    for (depth in listOf(
        field { _, _ -> 80 },
        field { x, y -> x + y },
        field { x, y -> if ((x + y) % 2 == 0) 255 else 0 },
    )) {
        val layers = CoverLayers.create(depth)
        check(layers.cut == null && layers.subject == null)
        checkGeometry(layers)
        check(layers.back.maxOrNull()!! <= CoverSpace.PEAK * .26f + EPSILON)
    }
    println("PASS cover matte, hole fill, coordinate transforms, cancellation, layer clearance and continuous fallbacks")
}
