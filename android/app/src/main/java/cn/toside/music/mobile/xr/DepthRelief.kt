package cn.toside.music.mobile.xr

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Both arrays start at the top left of the artwork. Larger inverse depth is closer. */
internal object DepthRelief {
    const val SIDE = 49
    const val HEIGHT = .0038f

    // Preserve the depth discontinuities BEFORE the old relief's two passes
    // of smoothing. Both representations come from the same model run.
    fun field(values: FloatArray): CoverField? {
        val n=CoverField.SIDE
        val detail=ByteArray(n*n)
        val soft=surface(values,2*n,2*n,detail) ?: return null
        return CoverField(forDisplay(soft),detail)
    }

    fun surface(values: FloatArray, width: Int, height: Int): FloatArray? =
        surface(values,width,height,null)

    private fun surface(values: FloatArray, width: Int, height: Int, detail: ByteArray?): FloatArray? {
        if (width < 2 || height < 2 || width.toLong()*height != values.size.toLong()) return null
        if (values.any { !it.isFinite() }) return null

        // Clip isolated extremes before averaging. Work in double even for the
        // subtraction: relative depth has no prescribed offset or scale.
        val sorted = values.sortedArray()
        val trim = sorted.size / 32
        val low = sorted[trim].toDouble()
        val high = sorted[sorted.lastIndex-trim].toDouble()
        val range = high-low
        if (range <= maxOf(abs(low),abs(high))*1e-6) return null

        if (detail!=null) {
            fun depth(i: Int) = ((values[i]-low)/range).coerceIn(0.0,1.0)
            for (y in 0 until height step 2) for (x in 0 until width step 2) {
                val i=y*width+x
                val sum=depth(i)+depth(i+1)+depth(i+width)+depth(i+width+1)
                detail[(y/2)*CoverField.SIDE+x/2]=(sum*(255.0/4)).roundToInt().toByte()
            }
        }

        // A tent one grid interval wide on each side averages dense maps
        // and becomes bilinear interpolation for maps smaller than the mesh.
        val dx = (width-1).toDouble()/(SIDE-1)
        val dy = (height-1).toDouble()/(SIDE-1)
        val rx = maxOf(1.0,dx)
        val ry = maxOf(1.0,dy)
        val grid = FloatArray(SIDE*SIDE) { i ->
            val x = (i%SIDE)*dx
            val y = (i/SIDE)*dy
            var total = 0.0
            var weight = 0.0
            for (row in maxOf(0,ceil(y-ry).toInt())..minOf(height-1,floor(y+ry).toInt())) {
                val wy = 1.0-abs(row-y)/ry
                for (col in maxOf(0,ceil(x-rx).toInt())..minOf(width-1,floor(x+rx).toInt())) {
                    val w = wy*(1.0-abs(col-x)/rx)
                    total += w*((values[row*width+col]-low)/range).coerceIn(0.0,1.0)
                    weight += w
                }
            }
            (total/weight).toFloat()
        }

        // Two 5x5 averages soften silhouettes. Each step can replace at most
        // one fifth of a window, bounding the rise to 0.76 mm per 4.04 mm.
        // Cap the rim with the same slope so it meets the original flat sleeve.
        var map = grid
        repeat(2) {
            map = FloatArray(SIDE*SIDE) { i ->
                val x = i%SIDE
                val y = i/SIDE
                var sum = 0f
                for (v in y-2..y+2) for (u in x-2..x+2) {
                    sum += map[v.coerceIn(0,SIDE-1)*SIDE + u.coerceIn(0,SIDE-1)]
                }
                sum/25f
            }
        }
        // A high-frequency pattern can average to a flat field. Avoid
        // manufacturing a raised plate solely from the tapered rim.
        if (map.maxOrNull()!! - map.minOrNull()!! < .01f) return null
        for (i in map.indices) {
            val x = i%SIDE
            val y = i/SIDE
            val edge = minOf(x,y,SIDE-1-x,SIDE-1-y)
            map[i] = HEIGHT*minOf(map[i],edge/5f)
        }
        return map
    }

    // Relative depth has no calibrated confidence. Reduce the effect on a
    // featureless plate or a hollow bowl, two failure modes of graphic covers.
    // This uses only interior samples, excluding the deliberately flat rim.
    fun forDisplay(map: FloatArray): FloatArray {
        require(map.size==SIDE*SIDE)
        var sum=0.0
        var squares=0.0
        var center=0.0
        var count=0
        var central=0
        for (y in 6 until SIDE-6) for (x in 6 until SIDE-6) {
            val value=(map[y*SIDE+x]/HEIGHT).toDouble()
            sum+=value
            squares+=value*value
            count++
            if (x in 12 until SIDE-12 && y in 12 until SIDE-12) {
                center+=value
                central++
            }
        }
        val mean=sum/count
        val spread=kotlin.math.sqrt((squares/count-mean*mean).coerceAtLeast(0.0))
        val relief=((spread-.085)/.105).coerceIn(.25,1.0)
        val hollow=(1.0-((mean-center/central)-.085)*9.0).coerceIn(.25,1.0)
        val gain=minOf(relief,hollow).toFloat()
        return if (gain>=1f) map else FloatArray(map.size) { map[it]*gain }
    }
}
