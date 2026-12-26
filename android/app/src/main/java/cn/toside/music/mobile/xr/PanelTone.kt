package cn.toside.music.mobile.xr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.stereoImage.StereoImage
import com.pico.spatial.ui.design.stereoImage.TextureLayout
import kotlin.math.pow
import kotlin.math.roundToInt

// On the tested PICO compositor StereoImage shows sRGB code values as
// linearized samples. Pre-encode once on the UI copy only. VideoMaterial
// in the cabinet takes the original pair. Allow for other OS versions.
internal fun applyPanelTone(image: Bitmap, percent: Int) {
    if (percent == 0) return
    val mix = percent.coerceIn(0,100) / 100.0
    val lut = IntArray(256) { code ->
        val x = code / 255.0
        val encoded = if (x <= .0031308) 12.92*x else 1.055*x.pow(1.0/2.4)-.055
        (code + mix*(255*encoded-code)).roundToInt().coerceIn(0,255)
    }
    val w = image.width
    val row = IntArray(w)
    for (y in 0 until image.height) {
        image.getPixels(row,0,w,0,y,w,1)
        for (x in row.indices) {
            val c = row[x]
            row[x] = Color.argb(Color.alpha(c),lut[Color.red(c)],lut[Color.green(c)],lut[Color.blue(c)])
        }
        image.setPixels(row,0,w,0,y,w,1)
    }
}

private fun grayRamp(eyes: Int): Bitmap {
    val image = Bitmap.createBitmap(256*eyes,32,Bitmap.Config.ARGB_8888)
    val row = IntArray(image.width) { i ->
        val gray = ((i%256)/16)*17
        Color.rgb(gray,gray,gray)
    }
    repeat(image.height) { image.setPixels(row,0,image.width,0,it,image.width,1) }
    return image
}

@Composable internal fun PanelToneSetting(ctx: Context) {
    val amount = CoverExperiment.tone
    val reference = remember { grayRamp(1).asImageBitmap() }
    val stereo = remember(amount) { grayRamp(2).also { applyPanelTone(it,amount) }.asImageBitmap() }
    Column(Modifier.fillMaxWidth().padding(horizontal=22.dp,vertical=12.dp)) {
        Label(wording("立体封面色彩校正","立體封面色彩校正","Stereo cover color correction"),19,Snow,true)
        Label(wording("调到上下两排灰阶一样亮。仅影响听歌、队列和歌曲详情。",
            "調到上下兩排灰階一樣亮。僅影響聽歌、佇列和歌曲詳情。",
            "Match the two rows. Applies to Now Playing, Queue and Track details."),16,Pearl,lines=2)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Image(reference,null,Modifier.fillMaxWidth().height(28.dp),contentScale=ContentScale.FillBounds)
                Spacer(Modifier.height(4.dp))
                key(amount) {
                    StereoImage(stereo,TextureLayout.SideBySide,Modifier.fillMaxWidth().height(28.dp).lift(4))
                }
            }
            Spacer(Modifier.width(18.dp))
            Action(wording("降低补偿","降低補償","Decrease compensation"),text="−",side=48,bg=Frost,
                enabled=amount>0) { CoverExperiment.setTone(ctx,amount-5) }
            Box(Modifier.width(68.dp),contentAlignment=Alignment.Center) { Label("$amount%",18,Peach,true) }
            Action(wording("提高补偿","提高補償","Increase compensation"),text="+",side=48,bg=Frost,
                enabled=amount<100) { CoverExperiment.setTone(ctx,amount+5) }
            Spacer(Modifier.width(10.dp))
            val toggle=if (amount==0) wording("默认","預設","Default") else wording("关闭","關閉","Off")
            Action(toggle,text=toggle,side=48,textSize=16) {
                CoverExperiment.setTone(ctx,if (amount==0) CoverExperiment.DEFAULT_TONE else 0)
            }
        }
    }
}
