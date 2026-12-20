package cn.toside.music.mobile.xr

import kotlin.math.abs

/** Geometry is computed only for the selected cover. In a layered cover the
 * two fields interpolate independently. No triangle spans the silhouette. */
internal class CoverLayers(val back: FloatArray, val subject: FloatArray?, val cut: BooleanArray?) {
    companion object {
        private const val INPUT=CoverField.SIDE
        const val SIDE=INPUT/2+1
        const val GAP=.00028f
        private const val PITCH=CoverSpace.SIZE/(SIDE-1)

        fun create(field: ByteArray): CoverLayers {
            require(field.size==INPUT*INPUT)
            val cut=DepthCut.find(field)
            val back=FloatArray(SIDE*SIDE)
            val subject=if(cut==null) null else FloatArray(back.size)
            // A smooth gradient with no supported depth edges is often a
            // poster or lettering. Avoid bending it into a deep bowl.
            val gain=if(cut==null) continuousGain(field) else 1f
            for (y in 0 until SIDE) for (x in 0 until SIDE) {
                var near=0
                var far=0
                var nf=0
                var nb=0
                for (v in maxOf(0,2*y-2)..minOf(INPUT-1,2*y+1)) {
                    for (u in maxOf(0,2*x-2)..minOf(INPUT-1,2*x+1)) {
                        val i=v*INPUT+u
                        val d=field[i].toInt() and 255
                        val w=(if(abs(2*u+1-4*x)==1) 3 else 1)*(if(abs(2*v+1-4*y)==1) 3 else 1)
                        if (cut!=null && cut[i]) { near+=w*d; nf+=w }
                        else { far+=w*d; nb+=w }
                    }
                }
                val i=y*SIDE+x
                val depth=if (nb==0) .13f else far/(255f*nb)
                if (subject!=null) {
                    // The unseen part of each surface extends behind its matte.
                    // The foreground gets shallow modelling within the layer.
                    val front=if(nf==0) .58f else near/(255f*nf)
                    back[i]=CoverSpace.PEAK*.32f*depth
                    val peak=CoverSpace.PEAK*(.66f+.34f*front)
                    // Let narrow limbs or stems meet the ground where
                    // their local foreground/background depth gap vanishes.
                    val lift=if (nf in 1..34) ((front-depth-.012f)*5f).coerceIn(0f,1f) else 1f
                    subject[i]=back[i]+GAP+lift*(peak-back[i]-GAP)
                } else {
                    val contrast=depth*depth*(3f-2f*depth)
                    back[i]=CoverSpace.PEAK*gain*(.60f*depth+.40f*contrast)
                }
            }
            shape(back,0f)
            subject?.let {
                shape(it,GAP)
                for (i in back.indices) it[i]=maxOf(it[i],back[i]+GAP).coerceAtMost(CoverSpace.PEAK)
            }
            return CoverLayers(back,subject,cut)
        }

        private fun continuousGain(d: ByteArray): Float {
            var edges=0
            for (y in 2 until INPUT-2) for(x in 2 until INPUT-2) {
                val i=y*INPUT+x
                val dx=abs((d[i+2].toInt() and 255)-(d[i-2].toInt() and 255))
                val dy=abs((d[i+2*INPUT].toInt() and 255)-(d[i-2*INPUT].toInt() and 255))
                if(maxOf(dx,dy)>41) edges++
            }
            return .26f+.74f*((edges-30)/320f).coerceIn(0f,1f)
        }

        // The raised layer meets the sleeve at its outer edge. Bound the
        // horizontal and vertical slopes in two passes to prevent folds.
        private fun shape(map: FloatArray, rim: Float) {
            val step=PITCH*.85f
            for (y in 0 until SIDE) for (x in 0 until SIDE) {
                val i=y*SIDE+x
                if (x==0 || y==0 || x==SIDE-1 || y==SIDE-1) map[i]=rim
                else map[i]=minOf(map[i],map[i-1]+step,map[i-SIDE]+step)
            }
            for (y in SIDE-2 downTo 1) for (x in SIDE-2 downTo 1) {
                val i=y*SIDE+x
                map[i]=minOf(map[i],map[i+1]+step,map[i+SIDE]+step)
            }
        }
    }
}
