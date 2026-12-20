package cn.toside.music.mobile.xr

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** Old installations may already have a preferred style and cached depth.
 * Only the separate experimental switch enables the feature. */
internal object CoverExperiment {
    private const val KEY = "experimentalCoverDepth"
    var enabled by mutableStateOf(false)
        private set

    fun read(ctx: Context) {
        val prefs = ctx.getSharedPreferences("soundstage", Context.MODE_PRIVATE)
        enabled = try { prefs.getBoolean(KEY, false) } catch (_: ClassCastException) { false }
    }

    fun set(ctx: Context, value: Boolean) {
        if (enabled == value) return
        ctx.getSharedPreferences("soundstage", Context.MODE_PRIVATE).edit().putBoolean(KEY, value).apply()
        enabled = value
        Listening.log("cover experiment enabled=$value")
    }
}

@Composable internal fun CoverExperimentSetting(ctx: Context, height: Int) {
    val enabled = CoverExperiment.enabled
    Row(Modifier.fillMaxWidth().heightIn(min=height.dp).roomHover().clip(RoundedCornerShape(19.dp))
        .background(Frost).toggleable(value=enabled,role=Role.Switch) { CoverExperiment.set(ctx,it) }
        .padding(horizontal=22.dp),verticalAlignment=Alignment.CenterVertically) {
        Mark(Glyph.LIBRARY,Peach,26)
        Spacer(Modifier.width(19.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Label(wording("立体专辑封面","立體專輯封面","3D album covers"),21,Snow,true)
                Spacer(Modifier.width(12.dp))
                Label(wording("实验功能","實驗功能","Experimental"),15,Peach,true,
                    Modifier.background(AccentGlass,CircleShape).padding(horizontal=10.dp,vertical=1.dp))
            }
            Label(wording("点选专辑后在本机生成，首次可能需要几秒",
                "點選專輯後在裝置上產生，首次可能需要幾秒",
                "Generated on device when you inspect a cover."),
                17,Pearl,maxScale=1.12f)
        }
        Spacer(Modifier.width(10.dp))
        SwitchIndicator(enabled)
    }
}
