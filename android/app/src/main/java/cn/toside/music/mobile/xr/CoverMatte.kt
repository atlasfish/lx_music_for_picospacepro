package cn.toside.music.mobile.xr

import kotlin.math.abs
import kotlin.math.roundToInt

/** Split the original artwork in memory. Only relative depth is persisted.
 * A colour pyramid fills texels newly exposed behind the subject. It does not
 * try to invent objects or text hidden in the source picture. */
internal object CoverMatte {
    const val SIZE=512
    private const val N=CoverField.SIDE
    private const val OPAQUE=-0x1000000 // 0xff000000

    // Positive fixed point, eight fractional bits per interpolation weight.
    private fun mix(a: Int, b: Int, t: Int): Int {
        val rb=(((a and 0xff00ff)*(256-t)+(b and 0xff00ff)*t) ushr 8) and 0xff00ff
        val g=(((a and 0xff00)*(256-t)+(b and 0xff00)*t) ushr 8) and 0xff00
        return OPAQUE or rb or g
    }

    private fun distance(a: Int,b: Int): Int =
        abs((a and 255)-(b and 255))+abs(((a ushr 8) and 255)-((b ushr 8) and 255))+
            abs(((a ushr 16) and 255)-((b ushr 16) and 255))

    private fun sample(colors: IntArray,i: Int,n: Int,tx: Int,ty: Int): Int =
        mix(mix(colors[i],colors[i+1],tx),mix(colors[i+n],colors[i+n+1],tx),ty)

    private fun weight(map: IntArray,i: Int,tx: Int,ty: Int): Int {
        val a=map[i]*(256-tx)+map[i+1]*tx
        val b=map[i+N]*(256-tx)+map[i+N+1]*tx
        return (a*(256-ty)+b*ty) ushr 16
    }

    // A zero pixel in this scratch pyramid is unknown, never black. Sources
    // next to the contour are excluded to avoid pushing hair into the sky.
    private fun fill(colors: IntArray,n: Int) {
        if (n==1) return
        val side=(n+1)/2
        val small=IntArray(side*side)
        for (y in 0 until side) for (x in 0 until side) {
            var r=0; var g=0; var b=0; var count=0
            for (v in 2*y..minOf(2*y+1,n-1)) for (u in 2*x..minOf(2*x+1,n-1)) {
                val c=colors[v*n+u]
                if (c==0) continue
                count++
                r+=(c ushr 16) and 255
                g+=(c ushr 8) and 255
                b+=c and 255
            }
            if (count>0) small[y*side+x]=OPAQUE or ((r/count) shl 16) or ((g/count) shl 8) or (b/count)
        }
        fill(small,side)
        for (y in 0 until n) for (x in 0 until n) {
            if (colors[y*n+x]!=0) continue
            val u=(x*128-64).coerceIn(0,(side-1)*256)
            val v=(y*128-64).coerceIn(0,(side-1)*256)
            val a=minOf(u shr 8,side-2)
            val b=minOf(v shr 8,side-2)
            colors[y*n+x]=if (side==1) small[0] else sample(small,b*side+a,side,u-256*a,v-256*b)
        }
    }

    private fun soften(values: IntArray): IntArray {
        val temp=IntArray(values.size)
        val out=IntArray(values.size)
        for (y in 0 until N) for (x in 0 until N) {
            var sum=0
            for(u in x-2..x+2) sum+=values[y*N+u.coerceIn(0,N-1)]
            temp[y*N+x]=sum
        }
        for (y in 0 until N) for (x in 0 until N) {
            var sum=0
            for(v in y-2..y+2) sum+=temp[v.coerceIn(0,N-1)*N+x]
            out[y*N+x]=sum/25
        }
        return out
    }

    // The estimated contour supplies the shape. RGB can refine the edge
    // within a single depth cell, never create a layer out of a printed line.
    private fun alpha(colors: IntArray, mask: IntArray, i: Int, x: Int, y: Int, pixel: Int): Int {
        val a=mask[i]; val b=mask[i+1]; val c=mask[i+N]; val d=mask[i+N+1]
        if (a==b && a==c && a==d) return a
        val f=((a*(256-x)+b*x)*(256-y)+(c*(256-x)+d*x)*y) ushr 16
        var near=765; var far=765
        for (k in 0..3) {
            val j=i+(k and 1)+(k shr 1)*N
            val delta=distance(colors[j],pixel)
            if (mask[j]==255) near=minOf(near,delta) else far=minOf(far,delta)
        }
        val guided=f+((far-near)*86/(far+near+44))
        return (128+(guided-128)*2).coerceIn(0,255)
    }

    /** Input is an independent 512 px copy. It becomes the opaque back plate.
     * The returned ARGB cutout is rendered in front with normal depth testing. */
    fun split(back: IntArray, cut: BooleanArray, cancelled: ()->Boolean = {false}): IntArray? {
        require(back.size==SIZE*SIZE && cut.size==N*N)
        val mask=IntArray(cut.size) { if(cut[it]) 255 else 0 }
        val soft=soften(mask)
        val broad=soften(soft)
        val source=IntArray(cut.size)
        val plate=IntArray(cut.size)
        for (y in 0 until N) for(x in 0 until N) {
            val i=y*N+x
            val u=((x+.5f)*SIZE/N).toInt()
            val v=((y+.5f)*SIZE/N).toInt()
            source[i]=back[v*SIZE+u] or OPAQUE
            if (soft[i]==0) plate[i]=source[i]
        }
        if (cancelled() || plate.none { it!=0 }) return null
        fill(plate,N)
        // Around flat illustrated backgrounds a single dark outline can
        // fall wholly between depth samples. Estimate local background
        // variation first, so texture on clouds and leaves stays in place.
        val variation=IntArray(cut.size) { i ->
            val x=i%N
            val y=i/N
            val left=plate[i-minOf(x,2)]
            val right=plate[i+minOf(N-1-x,2)]
            val top=plate[i-minOf(y,2)*N]
            val bottom=plate[i+minOf(N-1-y,2)*N]
            minOf(255,(distance(left,right)+distance(top,bottom))/2)
        }
        val shade=IntArray(cut.size) { i ->
            val light=maxOf(0,i/N-2)*N+maxOf(0,i%N-1)
            val amount=(soft[i]*.10f+broad[light]*.19f).roundToInt()
            OPAQUE or (amount*0x10101)
        }
        val coordinates=IntArray(SIZE) {
            (((it+.5f)*N/SIZE-.5f)*256).roundToInt().coerceIn(0,(N-1)*256-1)
        }
        val front=IntArray(back.size)
        for (y in 0 until SIZE) {
            if(y%32==0 && cancelled()) return null
            val v=coordinates[y]
            for (x in 0 until SIZE) {
                val u=coordinates[x]
                val i=(v shr 8)*N+(u shr 8)
                val tx=u and 255
                val ty=v and 255
                val p=y*SIZE+x
                val color=back[p]
                var a=alpha(source,mask,i,tx,ty,color)
                val support=weight(soft,i,tx,ty)
                val fillColor=sample(plate,i,N,tx,ty)
                if (support in 1..178) {
                    val delta=distance(fillColor,color)
                    val tolerance=40+weight(variation,i,tx,ty)+maxOf(0,80-support)
                    val ink=((delta-tolerance)*4).coerceIn(0,255)
                    a=maxOf(a,ink)
                    if (support<120 && delta<32) a=minOf(a,delta*8)
                }
                if (a>0) front[p]=(a shl 24) or (color and 0xffffff)
                // Feather the fill *outside* the matte as well. Using exactly
                // the same edge on both plates leaves a second hairline when
                // the viewer moves sideways.
                val weight=maxOf(a*2,support*2).coerceAtMost(256)
                val bg=if (weight==0) color else mix(color,fillColor,weight)
                val shadow=sample(shade,i,N,tx,ty) and 255
                back[p]=if (shadow==0) bg or OPAQUE else mix(bg,OPAQUE,shadow)
            }
        }
        return front
    }
}
