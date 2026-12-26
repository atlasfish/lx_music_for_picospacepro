package cn.toside.music.mobile.xr

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

internal object CoverExperiment {
    private const val KEY = "experimentalCoverDepth"
    private const val STYLE_KEY = "experimentalCoverDepthStyle"
    private const val TONE_KEY = "stereoPanelTone"
    const val DEFAULT_TONE = 100
    var tone by mutableIntStateOf(DEFAULT_TONE)
        private set
    val styles = listOf(CoverStyle.PICO, CoverStyle.DEEP, CoverStyle.SOFT)
    var enabled by mutableStateOf(false)
        private set
    var style by mutableStateOf(CoverStyle.PICO)
        private set

    fun read(ctx: Context) {
        val prefs = ctx.getSharedPreferences("soundstage", Context.MODE_PRIVATE)
        enabled = try { prefs.getBoolean(KEY, false) } catch (_: ClassCastException) { false }
        val savedStyle = try { prefs.getString(STYLE_KEY, null) } catch (_: ClassCastException) { null }
        style = styles.firstOrNull { it.name == savedStyle } ?: CoverStyle.PICO
        tone = try { prefs.getInt(TONE_KEY,DEFAULT_TONE).coerceIn(0,100) }
            catch (_: ClassCastException) { DEFAULT_TONE }
    }

    fun setTone(ctx: Context, strength: Int) {
        tone = strength.coerceIn(0,100)
        ctx.getSharedPreferences("soundstage", Context.MODE_PRIVATE).edit().putInt(TONE_KEY,tone).apply()
    }

    fun set(ctx: Context, value: Boolean) {
        if (enabled == value) return
        ctx.getSharedPreferences("soundstage", Context.MODE_PRIVATE).edit().putBoolean(KEY, value).apply()
        enabled = value
        if (!value) clearStereoArtwork()
        Listening.log("cover experiment enabled=$value")
    }

    fun setStyle(ctx: Context, value: CoverStyle) {
        if (value == style || value !in styles) return
        ctx.getSharedPreferences("soundstage", Context.MODE_PRIVATE).edit().putString(STYLE_KEY, value.name).apply()
        style = value
        clearStereoArtwork()
        Listening.log("cover experiment style=$value")
    }
}

@Composable internal fun CoverExperimentSetting(ctx: Context, height: Int) {
    val enabled = CoverExperiment.enabled
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement=Arrangement.spacedBy(7.dp)) {
        CoverDepthSwitch(ctx,height,enabled)
        CoverCompatibilityOptions(ctx,expanded) { expanded = !expanded }
    }
}

@Composable private fun CoverDepthSwitch(ctx: Context, height: Int, enabled: Boolean) {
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
            Label(wording("适用于歌曲详情和唱片柜聚焦封面",
                "適用於歌曲詳細資訊和唱片櫃聚焦封面",
                "Applies to covers in song details and focused covers in the record cabinet."),
                17,Pearl,maxScale=1.12f)
        }
        Spacer(Modifier.width(10.dp))
        SwitchIndicator(enabled)
    }
}

@Composable private fun CoverCompatibilityOptions(ctx: Context, expanded: Boolean, onToggle: () -> Unit) {
    val expansionState = if (expanded) wording("已展开","已展開","Expanded")
        else wording("已折叠","已摺疊","Collapsed")
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(19.dp)).background(Frost)) {
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).roomHover()
            .semantics { stateDescription = expansionState }
            .clickable(role=Role.Button,onClick=onToggle).padding(horizontal=22.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Label(wording("兼容选项","相容性選項","Compatibility options"),18,Snow,true,Modifier.weight(1f))
            Box(Modifier.rotate(if (expanded) 180f else 0f)) { Mark(Glyph.DROP,Peach,20) }
        }
        if (expanded) {
            Column(Modifier.fillMaxWidth().padding(start=12.dp,end=12.dp,bottom=10.dp).selectableGroup(),
                verticalArrangement=Arrangement.spacedBy(4.dp)) {
                for (style in CoverExperiment.styles) {
                    val selected = CoverExperiment.style == style
                    val label = when (style) {
                        CoverStyle.PICO -> wording("PICO（默认）","PICO（預設）","PICO (default)")
                        CoverStyle.DEEP -> wording("本地 3D+","本機 3D+","Local 3D+")
                        CoverStyle.SOFT -> wording("本地 3D","本機 3D","Local 3D")
                    }
                    Row(Modifier.fillMaxWidth().heightIn(min=44.dp).roomHover().clip(RoundedCornerShape(13.dp))
                        .background(if (selected) AccentGlass else Frost)
                        .selectable(selected=selected,role=Role.RadioButton) { CoverExperiment.setStyle(ctx,style) }
                        .padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically) {
                        Label(label,18,if (selected) Peach else Snow,selected,Modifier.weight(1f))
                        if (selected) Mark(Glyph.CHECK,Peach,20)
                    }
                }
            }
            if (CoverExperiment.enabled) PanelToneSetting(ctx)
        }
    }
}
