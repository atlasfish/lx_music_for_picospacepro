package cn.toside.music.mobile.xr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils

/** A legible catalogue sleeve while the original is loading or unavailable. */
internal object SleeveArt {
    fun placeholder(song: Song): Bitmap {
        // Match the cabinet's grouping even if the lead track changes.
        val album = song.albumTitle()
        val artist = song.artist.trim()
        val grouped = album.isNotEmpty() && artist.isNotEmpty()
        val key = if (grouped) artist.lowercase() + '\u0000' + album.lowercase() else song.id
        val edition = (key.hashCode() and Int.MAX_VALUE) % 14
        val texture = Bitmap.createBitmap(448,448,Bitmap.Config.ARGB_8888)
        val title = album.ifEmpty { song.title }
        val subtitle = artist.ifEmpty { if (title == song.title) "" else song.title }
        Poster(Canvas(texture),edition >= 7).draw(edition % 7,title,subtitle)
        return texture
    }

    // Each rendering owns its paint and path. Nothing in the shared catalogue
    // retains a bitmap, or depends on draw order or the current theme.
    private class Poster(val canvas: Canvas, val alternate: Boolean) {
        private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private fun pair(a: Int, b: Int) = if (alternate) b else a
        private fun opaque(rgb: Int) = rgb or 0xFF000000.toInt()

        private fun ink(rgb: Int, width: Float = 0f): Paint {
            paint.color = opaque(rgb)
            paint.style = if (width > 0f) Paint.Style.STROKE else Paint.Style.FILL
            paint.strokeWidth = width
            return paint
        }

        private fun sky(top: Int, bottom: Int, height: Float) {
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(0f,0f,0f,height,opaque(top),opaque(bottom),Shader.TileMode.CLAMP)
            canvas.drawRect(0f,0f,448f,290f,paint)
            paint.shader = null
        }

        private fun shape(rgb: Int, vararg xy: Float) {
            path.rewind()
            path.moveTo(xy[0],xy[1])
            for (i in 2 until xy.size step 2) path.lineTo(xy[i],xy[i+1])
            path.close()
            canvas.drawPath(path,ink(rgb))
        }

        private fun label(text: String, baseline: Float, size: Float, rgb: Int, bold: Boolean) {
            ink(rgb)
            paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            paint.textSize = size
            val line = TextUtils.ellipsize(text,paint,392f,TextUtils.TruncateAt.END)
            canvas.drawText(line.toString(),28f,baseline,paint)
        }

        fun draw(style: Int, title: String, subtitle: String) {
            val paper = 0xF8ECD3
            val navy = 0x142136
            canvas.save()
            canvas.clipRect(0f,0f,448f,290f)
            when (style) {
                0 -> grooves()
                1 -> skyline()
                2 -> arches()
                3 -> sunset()
                4 -> peaks()
                5 -> waves()
                else -> beams()
            }
            canvas.restore()
            val light = style == 0 || style == 2 || (style == 4 && alternate)
            val base = when (style) {
                0, 2 -> paper
                1 -> 0x141932
                3 -> pair(0x492135,0x183342)
                4 -> pair(0x103A3E,paper)
                5 -> pair(0x0E2050,0x441733)
                else -> 0x211934
            }
            val mark = if (style == 0 || style == 2 || style == 4) navy else paper
            label("LX",46f,24f,mark,true)
            canvas.drawRect(0f,290f,448f,448f,ink(base))
            label(title,355f,42f,if (light) navy else 0xFFFAEF,true)
            label(subtitle,407f,27f,if (light) 0x694732 else 0xF0D5AC,false)
        }

        private fun grooves() {
            val cover = pair(0xED6546,0x69B8AB)
            val center = pair(0xFFD15A,0xF58B52)
            canvas.drawColor(opaque(cover))
            canvas.drawCircle(276f,121f,187f,ink(0x11172A))
            repeat(17) { i ->
                val r = 67f+7f*i
                canvas.drawCircle(276f,121f,r,ink(if (i%4==0) 0x637084 else 0x303B53,2f))
                canvas.drawArc(276f-r,121f-r,276f+r,121f+r,133f-i,24f,false,ink(0x93A5AE,2f))
            }
            canvas.drawCircle(276f,121f,58f,ink(center))
            canvas.drawCircle(276f,121f,44f,ink(0xFFF2CA,2f))
            canvas.drawCircle(276f,121f,10f,ink(0x171C2C))
        }

        private fun skyline() {
            sky(pair(0x452552,0x18275A),pair(0xF28260,0x5799CB),243f)
            canvas.drawCircle(302f,112f,72f,ink(0xFFE2A1))
            repeat(14) { i ->
                val x = (i*83%443).toFloat()
                val y = 15f+i*37%111
                canvas.drawCircle(x,y,if (i%4==0) 3f else 1.6f,ink(0xFFF6D3))
            }
            repeat(16) { i ->
                val x = 28f*i
                val roof = 119f+i*73%98
                canvas.drawRect(x,roof,x+29f,292f,ink(pair(0x70364C,0x2C507D)))
            }
            repeat(9) { i ->
                val x = i*52f-8f
                val roof = if (i==3) 84f else 155f+i*47%80
                if (i==3) canvas.drawLine(x+26f,40f,x+26f,roof,ink(0x141932,4f))
                canvas.drawRect(x,roof,x+53f,292f,ink(0x141932))
                repeat(7) { j ->
                    if ((i+3*j)%5<3) canvas.drawRect(x+11f,roof+12f+20f*j,
                        x+28f,roof+17f+20f*j,ink(0xFBC57F))
                }
            }
        }

        private fun arches() {
            canvas.drawColor(opaque(0xF8ECD3))
            val red = pair(0xD85438,0x236F82)
            val gold = pair(0xEEA620,0xEF8562)
            canvas.drawCircle(310f,112f,93f,ink(gold))
            canvas.drawCircle(149f,170f,99f,ink(red))
            canvas.drawRect(50f,170f,248f,290f,ink(red))
            canvas.drawCircle(149f,170f,48f,ink(0xF8ECD3))
            canvas.drawRect(101f,170f,197f,290f,ink(0xF8ECD3))
            repeat(6) { i ->
                val r = 104f-i*15f
                canvas.drawArc(289f-r,211f-r,289f+r,211f+r,180f,180f,false,ink(0x192B39,8f))
                canvas.drawLine(289f-r,210f,289f-r,291f,paint)
                canvas.drawLine(289f+r,210f,289f+r,291f,paint)
            }
        }

        private fun sunset() {
            sky(pair(0xA83548,0x394979),pair(0xFF9960,0xD0758E),186f)
            val sun = pair(0xFFE991,0xFFBF76)
            canvas.drawCircle(236f,152f,110f,ink(sun))
            val sea = pair(0x492135,0x183342)
            canvas.drawRect(0f,178f,448f,291f,ink(sea))
            repeat(8) { i ->
                val y = 181f+14f*i
                val x = 236f+(i%3-1)*11f
                val span = 98f-11f*i
                canvas.drawRect(x-span,y,x+span,y+9f-i,ink(if (i<3) sun else 0xF58B5B))
                val left = (i*73%97).toFloat()
                canvas.drawRect(left,y+6f,left+40f,y+9f,ink(0xB76258))
                canvas.drawRect(411f-left,y,448f-left,y+3f,paint)
            }
        }

        private fun peaks() {
            sky(pair(0x69B8A6,0xF6BC8C),pair(0xF8EFD0,0xFFEDC7),226f)
            canvas.drawCircle(314f,90f,57f,ink(pair(0xFFF3BC,0xED684B)))
            shape(pair(0x539988,0xA87B86),0f,173f,68f,115f,166f,194f,285f,113f,
                329f,155f,369f,113f,448f,168f,448f,290f,0f,290f)
            shape(pair(0x286466,0x524865),0f,228f,84f,171f,120f,181f,189f,72f,
                259f,157f,356f,231f,448f,168f,448f,290f,0f,290f)
            shape(pair(0x84B9A4,0xCE9691),189f,72f,259f,157f,356f,231f,225f,191f)
            shape(0xFFF4DC,189f,72f,225f,116f,196f,102f,182f,122f,171f,112f,151f,132f)
            shape(pair(0x103A3E,0x27354A),0f,202f,110f,227f,216f,258f,448f,178f,
                448f,291f,0f,291f)
        }

        private fun waves() {
            sky(pair(0x283E98,0x9B3E63),pair(0x0E2050,0x441733),290f)
            canvas.drawCircle(305f,103f,69f,ink(pair(0xF49C74,0xF9C15E)))
            repeat(17) { i ->
                path.rewind()
                path.moveTo(-8f,102f+i*10f)
                path.cubicTo(104f,24f+i*14f,184f,285f-i*5f,280f,165f+i*5f)
                path.cubicTo(368f,59f+i*9f,395f,96f+i*9f,458f,65f+i*12f)
                canvas.drawPath(path,ink(if (i%4==0) 0xFFF5CC else pair(0x7EC6DD,0xFE9A81),3f))
            }
        }

        private fun beams() {
            sky(pair(0x341B47,0x132544),0x211934,290f)
            val bands = if (alternate) intArrayOf(0x138FA3,0x5CD8B9,0xFFE58D,0xFF8056,0xED4679)
                else intArrayOf(0xC94094,0xFF795A,0xFFC366,0xC89AEF,0x7977EA)
            for ((i,c) in bands.withIndex()) {
                val x = 132f+i*85f
                shape(c,100f+i*26f,245f,x,-4f,x+68f,-4f,117f+i*26f,245f)
            }
            // A broken line of illuminated level meters cuts across the fan.
            val levels = intArrayOf(1,2,4,6,3,2,5,8,6,1,3,5,3,7,4,3,1,2,1)
            for ((i,level) in levels.withIndex()) {
                val x = 25f+i*22f
                val rise = 9f*level
                canvas.drawLine(x,174f-rise,x,174f+rise,ink(0x211934,16f))
                canvas.drawLine(x,178f-rise,x,170f+rise,ink(0xFFF2C7,8f))
            }
        }
    }
}
