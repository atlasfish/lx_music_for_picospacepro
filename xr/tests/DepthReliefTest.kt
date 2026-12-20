package cn.toside.music.mobile.xr

import kotlin.math.abs

private const val N = DepthRelief.SIDE
private const val H = DepthRelief.HEIGHT

private fun sample(width: Int, height: Int, data: FloatArray): FloatArray {
    val before = data.copyOf()
    val map = checkNotNull(DepthRelief.surface(data,width,height))
    check(data.contentEquals(before))
    check(map.size == N*N && (N-1)*(N-1)*2 == 4608)
    for (i in map.indices) {
        val x = i%N
        val y = i/N
        check(map[i] in 0f..H)
        if (x == 0 || y == 0 || x == N-1 || y == N-1) check(map[i] == 0f)
        if (x > 0) check(abs(map[i]-map[i-1]) <= H*.20001f)
        if (y > 0) check(abs(map[i]-map[i-N]) <= H*.20001f)
    }
    return map
}

fun main() {
    val fine=CoverField.SIDE
    val mask=FloatArray(4*fine*fine) { if(it%(2*fine)>=fine) 1f else 0f }
    val field=checkNotNull(DepthRelief.field(mask))
    val original=DepthRelief.forDisplay(checkNotNull(DepthRelief.surface(mask,fine*2,fine*2)))
    check(original.contentEquals(field.soft))
    val detail=checkNotNull(field.detail)
    check(detail.size==fine*fine)
    check(detail.indices.all { (detail[it].toInt() and 255)==if(it%fine>=fine/2) 255 else 0 })
    check(DepthRelief.field(mask.copyOf(mask.size-1))==null)
    check(DepthRelief.field(FloatArray(mask.size))==null)
    for ((w,h) in listOf(2 to 2, 13 to 31, 49 to 49, 518 to 293, 257 to 518)) {
        val ramp = FloatArray(w*h) { (it/w).toFloat()/(h-1) }
        val map = sample(w,h,ramp)
        check(map[12*N+24] < H*.3f && map[36*N+24] > H*.7f)
        check(abs(map[24*N+24] - H*.5f) < H*.001f)
        val tiny = sample(w,h,FloatArray(w*h) { (ramp[it]-2f)*1e-18f })
        check(map.indices.all { abs(map[it]-tiny[it]) < H*.00001f })
    }
    val step = FloatArray(N*N) { if (it%N >= 24) 1f else 0f }
    val clean = sample(N,N,step)
    check(clean[24*N+12] == 0f && clean[24*N+36] == H)
    check(clean[24*N+24] in H*.4f..H*.7f)
    step[24*N+12] = Float.MAX_VALUE
    step[24*N+36] = -Float.MAX_VALUE
    val noisy = sample(N,N,step)
    check(clean.indices.all { abs(clean[it]-noisy[it]) < H*.05f })

    val flat = FloatArray(N*N) { -7f }
    check(DepthRelief.surface(flat,N,N) == null)
    flat[5] = 1e30f
    check(DepthRelief.surface(flat,N,N) == null)
    val checker = FloatArray(193*193) { (it%2).toFloat() }
    check(DepthRelief.surface(checker,193,193) == null)
    for (bad in listOf(Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY)) {
        step[7] = bad
        check(DepthRelief.surface(step,N,N) == null)
    }
    check(DepthRelief.surface(floatArrayOf(),0,0) == null)
    check(DepthRelief.surface(FloatArray(4),1,4) == null)
    check(DepthRelief.surface(FloatArray(5),2,2) == null)
    check(DepthRelief.surface(FloatArray(4),65536,65536) == null)
    val plate=FloatArray(N*N) { H }
    val gentle=DepthRelief.forDisplay(plate)
    check(gentle.all { it in 0f..H*.3f } && plate.all { it==H })
    check(DepthRelief.forDisplay(clean).contentEquals(clean))
    val hollow=FloatArray(N*N) { if(it%N in 12..36 && it/N in 12..36) 0f else H }
    check(DepthRelief.forDisplay(hollow).maxOrNull()!! < H*.5f)
    println("PASS sleeve relief orientation, scale, rim, slopes, outliers and flat/invalid maps")
}
