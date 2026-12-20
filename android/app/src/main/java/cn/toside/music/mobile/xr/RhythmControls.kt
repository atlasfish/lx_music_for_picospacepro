package cn.toside.music.mobile.xr

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

internal enum class RhythmMode(val strength: Float) {
    OFF(0f), SOFT(.35f), NORMAL(.72f), STRONG(1f);

    val label get() = when (this) {
        OFF -> wording("关闭", "關閉", "Off")
        SOFT -> wording("柔和", "柔和", "Soft")
        NORMAL -> wording("标准", "標準", "Standard")
        STRONG -> wording("强烈", "強烈", "Strong")
    }

    // Keep the same pinch target centres when the check mark moves. Slot
    // widths include padding, the check and the widest translated label.
    val targetWidth get() = if (RoomTheme.locale!="en_us") 114 else when(this) {
        OFF -> 104
        SOFT -> 114
        NORMAL -> 162
        STRONG -> 138
    }
}

/** Independent of scene ambience, speaker placement and player gain. */
internal object RhythmOptions {
    private const val KEY = "rhythmIntensity"
    var mode by mutableStateOf(RhythmMode.NORMAL)
        private set

    fun read(ctx: Context) {
        val value = ctx.getSharedPreferences("soundstage", Context.MODE_PRIVATE).getString(KEY, null)
        mode = RhythmMode.entries.firstOrNull { it.name == value } ?: RhythmMode.NORMAL
    }

    fun choose(ctx: Context, next: RhythmMode) {
        if (mode == next) return
        mode = next
        ctx.getSharedPreferences("soundstage", Context.MODE_PRIVATE).edit().putString(KEY, next.name).apply()
        Listening.log("rhythm mode=${next.name}")
    }
}

@Composable internal fun RhythmChoices(dismiss: () -> Unit = {}) {
    val ctx = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (level in RhythmMode.entries) {
            val picked = level == RhythmOptions.mode
            Box(Modifier.width(level.targetWidth.dp),propagateMinConstraints=true) {
                Action(wording("音乐律动，", "音樂律動，", "Music response, ") + level.label,
                    icon = if (picked) Glyph.CHECK else null, text = level.label, selected = picked, mark = 20) {
                    RhythmOptions.choose(ctx, level)
                    dismiss()
                }
            }
        }
    }
}

@Composable internal fun RhythmSetting(height: Int) {
    Row(Modifier.fillMaxWidth().heightIn(min=height.dp).background(Frost, RoundedCornerShape(19.dp))
        .padding(start = 22.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Mark(Glyph.WAVE, Peach, 26)
        Spacer(Modifier.width(19.dp))
        Column(Modifier.weight(1f)) {
            // The four options keep their target centres, leaving 170dp in English.
            val limit = if (RoomTheme.locale == "en_us") 1.06f else 1.2f
            Label(wording("音乐律动", "音樂律動", "Music response"), 21, Snow, true, maxScale = limit)
            Label(wording("调节画面律动强度", "調節畫面律動強度", "Visual intensity"), 17, Pearl, maxScale = limit)
        }
        RhythmChoices()
    }
}
