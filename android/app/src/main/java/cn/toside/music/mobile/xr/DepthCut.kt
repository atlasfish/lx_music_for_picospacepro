package cn.toside.music.mobile.xr

import kotlin.math.abs

/** Pick one connected silhouette. The nearest pixels alone may just be a sloping floor. */
internal object DepthCut {
    private const val N = CoverField.SIDE
    private const val P = N + 2
    private val steps = intArrayOf(1, -1, P, -P)
    private val adjacent = intArrayOf(1,-1,P,-P,P+1,P-1,-P+1,-P-1)
    private val axes = intArrayOf(1,P,P-1,P+1)

    fun find(field: ByteArray): BooleanArray? {
        if (field.size != N*N) return null
        // A sentinel frame prevents row wrap and never contributes contour evidence.
        val depth = IntArray(P*P) { -1 }
        for (i in field.indices) depth[(1+i/N)*P+1+i%N] = field[i].toInt() and 255
        val visited = IntArray(P*P)
        val queue = IntArray(N*N)
        val best = BooleanArray(P*P)
        var bestScore = 64.0
        for (level in 36..204 step 8) {
            for (start in depth.indices) {
                if (depth[start] < level || visited[start] == level) continue
                var area = 1
                queue[0] = start
                visited[start] = level
                var head = 0
                var length = 0
                var weak = 0
                var strong = 0
                var sharp = 0
                var support = 0
                while (head < area) {
                    val i = queue[head++]
                    for (step in steps) {
                        val j = i+step
                        if (depth[j] < 0 || visited[j] == level) continue
                        if (depth[j] >= level) {
                            visited[j] = level
                            queue[area++] = j
                            continue
                        }
                        // Compare the one-pixel jump with the change over three pixels.
                        // A smooth ramp crosses a threshold too, but lacks a local peak.
                        val jump = depth[i]-depth[j]
                        val a = if (depth[i-step] < 0) depth[i] else depth[i-step]
                        val b = if (depth[j+step] < 0) depth[j] else depth[j+step]
                        val span = a-b
                        val contrast = jump+span
                        length++
                        if (contrast < 30) weak++
                        if (contrast > 70) strong++
                        if (jump > 12 && 5*jump > 2*span) sharp++
                        support += contrast.coerceIn(0,112)
                    }
                }
                // Reject tiny fragments, nearly full plates and noisy labyrinths.
                if (area !in N*N/24..N*N*72/100 || length < N/2 ||
                    length.toLong()*length > 100L*area) continue
                if (weak*3 > length || strong*2 < length || sharp*5 < length*2) continue
                // Reward long, consistently supported boundaries. Saturating the
                // contrast keeps one very sharp segment from paying for a bad cut.
                val quality = (support/112.0 - .3*weak)/length
                val score = quality*quality*length*minOf(1.0,area/2500.0)
                if (score > bestScore) {
                    bestScore = score
                    best.fill(false)
                    for (k in 0 until area) best[queue[k]] = true
                }
            }
        }
        if (best.none { it }) return null
        return refine(depth,best,queue)
    }

    // A shaded cheek can cross the chosen level well before its silhouette.
    // Extend only along gentle slopes ending in a much sharper outward drop.
    private fun refine(depth: IntArray, mask: BooleanArray, queue: IntArray): BooleanArray {
        val extended = mask.copyOf()
        var tail = 0
        for (i in mask.indices) if (mask[i]) {
            queue[tail++] = i
            for (step in steps) {
                if (mask[i+step] || depth[i+step] < 0) continue
                val jump = depth[i]-depth[i+step]
                if (jump > 8) continue
                var j = i+step
                for (distance in 1..N/9) {
                    val next = depth[j+step]
                    if (next < 0 || mask[j] || next > depth[j]+7 || depth[j] < depth[i]-48) break
                    if (depth[j]-next >= maxOf(13,3*jump)) {
                        for (k in 1..distance) extended[i+k*step] = true
                        break
                    }
                    j += step
                }
            }
        }
        // Grow from the original mask to avoid detached fragments. Require
        // several neighbouring rays to agree, leaving sharp corners alone.
        val result = mask.copyOf()
        var head = 0
        while (head < tail) {
            val p = queue[head++]
            for (step in steps) {
                val i = p+step
                if (depth[i] < 0 || result[i]) continue
                var nearby = 0
                var additions = 0
                val x = i%P
                val y = i/P
                for (v in maxOf(y-2,1)..minOf(y+2,N)) for (u in maxOf(x-2,1)..minOf(x+2,N)) {
                    val j = v*P+u
                    if (extended[j]) {
                        nearby++
                        if (!mask[j]) additions++
                    }
                }
                if (nearby >= 13 && (extended[i] || additions >= 5) || nearby >= 23) {
                    result[i] = true
                    queue[tail++] = i
                }
            }
        }
        // Very thin structures may be lower than the main cut after the
        // 2x2 resample. Follow only connected depth ridges, not a one-sided
        // gradient that could walk down into the ground or a reflection.
        val ridges=BooleanArray(P*P)
        for (y in 4..N-3) for (x in 4..N-3) {
            val i=y*P+x
            if (depth[i]<16) continue
            val level=depth[i]-maxOf(10,depth[i]/6)
            for (axis in axes) {
                if (depth[i-3*axis]<=level && depth[i+3*axis]<=level) {
                    ridges[i]=true
                    break
                }
            }
        }
        // A line crossing another contour can be absent for one or two
        // depth cells. Only bridge between two supported ends.
        val linked=ridges.copyOf()
        for(i in ridges.indices) if(ridges[i] && !result[i]) {
            for (dy in 0..3) for (dx in -3..3) {
                val span=maxOf(dy,abs(dx))
                if ((dy==0 && dx<=0) || span<2) continue
                if (!ridges[i+dx+dy*P]) continue
                for (j in 1 until span) {
                    val sx=(dx*j+dx.compareTo(0)*(span/2))/span
                    val sy=(dy*j+span/2)/span
                    linked[i+sx+sy*P]=true
                }
            }
        }
        var next=0
        for (i in result.indices) if (result[i]) queue[next++]=i
        head=0
        for (round in 0 until N/6) {
            val end=next
            while (head<end) {
                val p=queue[head++]
                for (off in adjacent) {
                    val i=p+off
                    if (result[i] || !linked[i]) continue
                    result[i]=true
                    queue[next++]=i
                }
            }
            if (end==next) break
        }
        return BooleanArray(N*N) { result[(1+it/N)*P+1+it%N] }
    }
}
