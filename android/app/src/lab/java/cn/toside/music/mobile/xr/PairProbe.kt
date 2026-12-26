package cn.toside.music.mobile.xr
import android.app.Instrumentation
import android.os.Bundle
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import kotlinx.coroutines.runBlocking
class PairProbe: Instrumentation() {
    override fun onCreate(args: Bundle?) { super.onCreate(args); start() }
    override fun onStart() {
        val out=Bundle()
        try {
            for (name in listOf("egret","coast","ramp")) {
                val asset=if (name=="ramp") "coast" else name
                val raw=targetContext.assets.open("listening/$asset.png").use { BitmapFactory.decodeStream(it) }
                val src=Bitmap.createScaledBitmap(raw,512,512,true).copy(Bitmap.Config.ARGB_8888,true)
                if (name=="ramp") {
                    val canvas=Canvas(src)
                    val paint=Paint()
                    for (step in 0..15) {
                        val v=step*17
                        paint.color=Color.rgb(v,v,v)
                        canvas.drawRect(0f,128f+step*16,512f,144f+step*16,paint)
                    }
                }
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
                val rounded=roundEyeCorners(pair)
                fun rgb(image:Bitmap,offset:Int):String {
                    val sums=LongArray(3)
                    for (y in 16..495) for (x in 16..495) {
                        val c=image.getPixel(x+offset,y)
                        for (j in 0..2) sums[j]+=((c ushr (16-8*j)) and 255).toLong()
                    }
                    return sums.joinToString("/") { ((it*10/230400)/10.0).toString() }
                }
                out.putString(name,"different=$count/262144 mean=${delta/262144.0} src=${rgb(src,0)} L=${rgb(pair,0)} R=${rgb(pair,512)} rounded=${rgb(rounded,0)}")
                if (name=="ramp") for (side in 0..1) {
                    out.putString("gray$side",(0..15).joinToString(",") { i ->
                        Color.green(rounded.getPixel(256+512*side,136+16*i)).toString()
                    })
                }
            }
        } catch(e:Throwable) { out.putString("error",e.stackTraceToString().take(700)) }
        finish(-1,out)
    }
}
