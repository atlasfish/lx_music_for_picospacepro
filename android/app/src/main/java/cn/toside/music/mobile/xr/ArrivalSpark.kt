package cn.toside.music.mobile.xr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The pin of light is already visible while the OS grants the mixed stage.
 * It is the opening glint of the reveal, never a substitute for the 3D scene. */
@Composable internal fun ArrivalSpark(scene: Scene, modifier: Modifier, cancel: () -> Unit) {
    var elapsed by remember(scene) { mutableFloatStateOf(0f) }
    LaunchedEffect(scene) {
        val start = withFrameNanos { it }
        var last = start
        while (true) withFrameNanos {
            if (it-last >= 32_000_000L) {
                elapsed=(it-start)*1e-9f
                last=it
            }
        }
    }
    val tint = when (scene) {
        Scene.TRAIN -> Color(0xFFFFB575)
        Scene.RAIN -> Color(0xFF94EDFF)
        Scene.HYPER -> Color(0xFFC0A1FF)
    }
    val core = Color(0xFFFFF7DE)
    Box(modifier) {
        Canvas(Modifier.align(Alignment.Center).size(532.dp,384.dp)) {
            val dt = elapsed
            val scale = (dt/.36f).coerceAtMost(1f)
            val time = dt*2.2f
            val r = size.height*.29f*(.91f+.09f*cos(time*1.7f))
            val glow = Brush.radialGradient(listOf(core.copy(alpha=.84f*scale),
                tint.copy(alpha=.28f*scale),tint.copy(alpha=.07f*scale),Color.Transparent),center,r)
            drawCircle(glow,r)
            for (i in 0..29) {
                val phase = (i*.618034f+time*.32f)%1f
                val a = (i*.22f+phase*.44f)*2*PI.toFloat()
                val rad = (1f-phase)*r*1.6f
                val p = center+Offset(cos(a)*rad*1.32f,sin(a)*rad*.67f)
                val opacity = scale*sin(PI.toFloat()*phase)
                drawCircle(if(i%3==0) core else tint,r*(.008f+.019f*opacity),p,opacity)
            }
            val extent=r*scale*(.91f+.22f*cos(time))
            val white=core.copy(alpha=scale)
            val streak = Brush.horizontalGradient(listOf(Color.Transparent,tint,white,tint,Color.Transparent),
                center.x-extent,center.x+extent)
            drawLine(streak,center-Offset(extent,0f),center+Offset(extent,0f),2.8f*scale,StrokeCap.Round)
            rotate(time*11f) {
                for (i in 0..3) rotate(i*90f) {
                    drawLine(white,center,center+Offset(0f,.17f*extent),2f*scale,StrokeCap.Round)
                }
            }
            drawCircle(white,scale*r*.056f)
        }
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom=68.dp).slab(42)
            .padding(start=28.dp,end=12.dp,top=10.dp,bottom=10.dp),
            verticalAlignment=Alignment.CenterVertically) {
            val name=scene.label
            Label(wording("正在加载 · $name","正在載入 · $name","Loading · $name"),23,Snow,true)
            Spacer(Modifier.width(22.dp))
            val leave=wording("退出沉浸","退出沉浸","Exit immersion")
            Action(leave,Glyph.BACK,leave,bg=Frost,action=cancel)
        }
    }
}
