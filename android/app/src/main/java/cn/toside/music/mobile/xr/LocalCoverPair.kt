package cn.toside.music.mobile.xr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** CoverDepth owns the model worker. Request and close both run on the main thread. */
internal suspend fun localCoverPair(context: Context, source: Bitmap, enhanced: Boolean): Bitmap? {
    val solver = CoverDepth(context)
    val result = CompletableDeferred<CoverDisplay?>()
    val display = try {
        solver.request(source, enhanced) { result.complete(it) }
        result.await()
    } finally {
        solver.close()
    } ?: return null

    return withContext(Dispatchers.Default) {
        val size = CoverMatte.SIZE
        val pair = Bitmap.createBitmap(2 * size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(pair)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        // Warp connected triangles so every pixel stays covered. Pin the rim
        // and move near points right in the left eye, left in the right eye.
        fun layer(image: Bitmap, heights: FloatArray, side: Int, gain: Float) {
            val cells = side - 1
            val vertices = FloatArray(2 * heights.size)
            for (eye in 0..1) {
                ensureActive()
                val scale = if (eye == 0) gain else -gain
                for (i in heights.indices) {
                    val x = i % side
                    val y = i / side
                    val rim = x == 0 || y == 0 || x == cells || y == cells
                    val dx = if (rim) 0f else heights[i] * scale
                    vertices[2 * i] = eye * size + x * size.toFloat() / cells + dx
                    vertices[2 * i + 1] = y * size.toFloat() / cells
                }
                canvas.drawBitmapMesh(image, cells, cells, vertices, 0, null, 0, paint)
            }
        }

        val art = display.enhanced
        if (art == null) {
            layer(source, display.field.soft, DepthRelief.SIDE, 3f / DepthRelief.HEIGHT)
        } else {
            val gain = 6f / CoverSpace.PEAK
            layer(art.back, art.geometry.back, CoverLayers.SIDE, gain)
            // Default SRC_OVER preserves the matte over the filled background.
            art.subject?.let { layer(it, checkNotNull(art.geometry.subject), CoverLayers.SIDE, gain) }
        }
        pair
    }
}
