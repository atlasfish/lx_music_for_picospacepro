package cn.toside.music.mobile.xr

import android.graphics.*
import android.text.TextPaint
import kotlin.math.*

internal fun currentCue(p: Playing, lines: List<Verse>): Cue? {
    val line = lines.getOrNull(p.line)
    val timeMs = p.time * 1000
    if (line == null || line.text.isBlank()) {
        val title = p.title.trim().ifEmpty { return null }
        return StageCaption.page(p.id, p.line, title, timeMs - (line?.ms ?: 0), null, null)
    }
    val end = lines.getOrNull(p.line + 1)?.ms ?: (1000 * p.duration).roundToInt()
    return StageCaption.page(p.id, p.line, line.text.trim(), timeMs, line.ms, end)
}

/** Rasterize once per changed lyric, never inside the frame callback. */
internal object VerseArt {
    private fun color(hex: String)=Color.parseColor(hex)
    private fun paint(size: Float,face: String,bold: Boolean=false)=TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize=size
        typeface=Typeface.create(face,if (bold) Typeface.BOLD else Typeface.NORMAL)
        textAlign=Paint.Align.CENTER
        isSubpixelText=true
    }
    private fun Bitmap.surface()=Canvas(this)
    private fun buffer(w: Int,h: Int)=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
    private fun baseline(p: Paint,y: Float)=y-(p.ascent()+p.descent())*.5f

    fun draw(kind: Scene,text: String) = when(kind) {
        Scene.TRAIN -> matrix(text)
        Scene.RAIN -> air(text)
        Scene.HYPER -> prism(text)
    }

    private fun matrix(text: String): Bitmap {
        val cols=240
        val rows=30
        val mask=buffer(cols,rows)
        val p=paint(22f,"sans-serif-medium")
        if(p.measureText(text)>227) p.textSize*=227f/p.measureText(text)
        p.color=Color.WHITE
        mask.surface().drawText(text,cols*.5f,baseline(p,rows*.5f),p)
        val levels=IntArray(cols*rows)
        mask.getPixels(levels,0,cols,0,0,cols,rows)
        mask.recycle()
        val out=buffer(cols*5,rows*5)
        val canvas=out.surface()
        val lamp=Paint(Paint.ANTI_ALIAS_FLAG)
        val amber=color("#FF8D23")
        val gold=color("#FFCE60")
        val warm=color("#FFF5BB")
        for (i in levels.indices) {
            val v=(levels[i] ushr 24)
            if (v<32) continue
            val x=(i%cols)*5f+2.5f
            val y=(i/cols)*5f+2.5f
            lamp.color=amber
            lamp.alpha=v*54/255
            canvas.drawCircle(x,y,5.6f,lamp)
            lamp.color=gold
            lamp.alpha=min(255,70+v)
            canvas.drawCircle(x,y,2.14f,lamp)
            lamp.color=warm
            lamp.alpha=v
            canvas.drawCircle(x,y,1.04f,lamp)
        }
        return out
    }

    private fun air(text: String): Bitmap {
        val out=buffer(1536,320)
        val canvas=out.surface()
        val p=paint(106f,"serif",true)
        p.letterSpacing=.135f
        if (p.measureText(text)>1300) p.textSize*=1300f/p.measureText(text)
        val center=768f
        val y=baseline(p,154f)
        val half=p.measureText(text)/2
        p.style=Paint.Style.FILL
        p.color=color("#CB14394F")
        p.maskFilter=BlurMaskFilter(17f,BlurMaskFilter.Blur.NORMAL)
        canvas.drawText(text,center,y+6,p)
        p.maskFilter=null
        p.strokeJoin=Paint.Join.ROUND
        p.style=Paint.Style.STROKE
        p.strokeWidth=10f
        p.color=color("#E41B4965")
        canvas.drawText(text,center,y+1,p)
        p.style=Paint.Style.FILL
        p.shader=LinearGradient(0f,89f,0f,223f,color("#FFFFFF"),color("#D8FAFF"),Shader.TileMode.CLAMP)
        p.alpha=255
        canvas.drawText(text,center,y,p)
        p.shader=null
        val ornament=Paint(Paint.ANTI_ALIAS_FLAG)
        ornament.color=color("#EEFFFAE2")
        fun star(x: Float,cy: Float,r: Float) {
            val path=Path()
            for(j in 0..7) {
                val a=j*PI/4
                val s=if(j%2==0) r else .26f*r
                val xx=x+s*cos(a).toFloat()
                val yy=cy+s*sin(a).toFloat()
                if(j==0) path.moveTo(xx,yy) else path.lineTo(xx,yy)
            }
            path.close()
            canvas.drawPath(path,ornament)
        }
        for (s in listOf(-1,1)) {
            val x=center+s*(half+60f)
            star(x,146f,17f)
            star(x+30*s,126f,6f)
            ornament.strokeWidth=2.6f
            canvas.drawLine(x+s*25f,146f,x+s*55f,146f,ornament)
        }
        return out
    }

    private fun prism(text: String): Bitmap {
        val out=buffer(1536,320)
        val canvas=out.surface()
        val p=paint(100f,"sans-serif-medium",true)
        p.letterSpacing=.11f
        if(p.measureText(text)>1320f) p.textSize*=1320f/p.measureText(text)
        val width=p.measureText(text)
        val cy=baseline(p,160f)
        val b=Paint(Paint.ANTI_ALIAS_FLAG)
        b.shader=RadialGradient(768f,160f,750f,intArrayOf(color("#FB041136"),
            color("#F00B1543"),Color.TRANSPARENT),floatArrayOf(0f,.61f,1f),Shader.TileMode.CLAMP)
        canvas.save()
        canvas.scale(min(1f,(width+510)/1400f),.24f,768f,160f)
        canvas.drawCircle(768f,160f,744f,b)
        canvas.restore()
        p.maskFilter=BlurMaskFilter(19f,BlurMaskFilter.Blur.NORMAL)
        p.color=color("#B36076FF")
        canvas.drawText(text,768f,cy,p)
        p.maskFilter=null
        p.color=color("#DCBB5BEE")
        canvas.drawText(text,772f,cy+3,p)
        p.color=color("#E64CE3F7")
        canvas.drawText(text,764f,cy-2,p)
        p.color=Color.WHITE
        canvas.drawText(text,768f,cy,p)
        val edge=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader=LinearGradient(768f-width*.66f,0f,768f+width*.66f,0f,
                intArrayOf(Color.TRANSPARENT,color("#8C74F2FF"),color("#F1EEE5FF"),
                    color("#989778FF"),Color.TRANSPARENT),null,Shader.TileMode.CLAMP)
        }
        for(i in 0..1) {
            val y=if(i==0) 73f else 247f
            canvas.drawRect(768f-width*.67f,y,768f+width*.67f,y+2,edge)
            canvas.drawRect(745f,y-2,791f,y+4,edge)
        }
        return out
    }
}
