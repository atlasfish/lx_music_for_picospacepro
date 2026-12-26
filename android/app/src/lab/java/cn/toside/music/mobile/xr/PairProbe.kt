package cn.toside.music.mobile.xr
import android.app.Instrumentation
import android.os.Bundle
import android.graphics.BitmapFactory
import kotlinx.coroutines.runBlocking
class PairProbe: Instrumentation() {
    override fun onCreate(args: Bundle?) { super.onCreate(args); start() }
    override fun onStart() {
        val out=Bundle()
        try {
            for (name in listOf("egret","coast")) {
                val src=targetContext.assets.open("listening/$name.png").use { BitmapFactory.decodeStream(it) }
                val pair=runBlocking { picoPair(targetContext,src) }
                if(pair==null) { out.putString(name,"null"); continue }
                val p=IntArray(1024*512)
                pair.getPixels(p,0,1024,0,0,1024,512)
                var count=0
                var delta=0L
                for (y in 0..511) for(x in 0..511) {
                    val i=y*1024+x
                    val diff=kotlin.math.abs((p[i] ushr 8 and 255)-(p[i+512] ushr 8 and 255))
                    if(diff>4) count++
                    delta+=diff
                }
                out.putString(name,"different=$count/262144 mean=${delta/262144.0}")
            }
        } catch(e:Throwable) { out.putString("error",e.stackTraceToString().take(700)) }
        finish(-1,out)
    }
}
