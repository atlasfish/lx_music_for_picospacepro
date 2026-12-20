package cn.toside.music.mobile.xr

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

@Composable internal fun AppearanceShortcut() {
    val dark = RoomTheme.colors.dark
    Action(if (dark) wording("切换到日间", "切換到日間", "Switch to day")
        else wording("切换到夜间", "切換到夜間", "Switch to night"),
        if (dark) Glyph.SUN else Glyph.MOON, mark = 26) {
        Listening.send("theme", if (dark) "day" else "night")
    }
}

@Composable private fun AppearanceCard(palette: RoomPalette, modifier: Modifier) {
    val dark = palette.dark
    val title = if (dark) wording("夜间", "夜間", "Night") else wording("日间", "日間", "Day")
    val chosen = RoomTheme.colors.dark == dark
    val shape = RoundedCornerShape(23.dp)
    Column(modifier.height(179.dp).roomHover(1.025f).clip(shape).background(palette.surface)
        .border(if (chosen) 3.dp else 1.dp, if (chosen) palette.accent else Edge, shape)
        .semantics { contentDescription = title; role = Role.RadioButton; selected = chosen }
        .clickable { Listening.send("theme", if (dark) "night" else "day") }
        .padding(horizontal = 17.dp, vertical = 15.dp)) {
        // A miniature cover, title and playhead show the actual contrast of each preset.
        Row(Modifier.fillMaxWidth().height(58.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(57.dp).clip(RoundedCornerShape(14.dp))
                .background(palette.selected), contentAlignment = Alignment.Center) {
                Mark(if (dark) Glyph.MOON else Glyph.SUN, palette.accent, 33)
            }
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth().height(7.dp).background(palette.text, CircleShape))
                Spacer(Modifier.height(11.dp))
                Box(Modifier.fillMaxWidth(.67f).height(6.dp).background(palette.muted, CircleShape))
            }
        }
        Spacer(Modifier.height(18.dp))
        Box(Modifier.fillMaxWidth().height(5.dp).background(palette.edge, CircleShape)) {
            Box(Modifier.fillMaxWidth(.58f).fillMaxHeight().background(palette.accent, CircleShape))
        }
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(title, 23, palette.text, true, Modifier.weight(1f))
            if (chosen) Box(Modifier.size(30.dp).background(palette.accent, CircleShape),
                contentAlignment = Alignment.Center) { Mark(Glyph.CHECK, palette.onAccent, 20) }
        }
    }
}

@Composable internal fun AppearanceSettings(modifier: Modifier, openSettings: () -> Unit) {
    val system = RoomTheme.automatic
    val title = wording("跟随系统", "跟隨系統", "Use device theme")
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label(wording("外观", "外觀", "Appearance"), 28, Snow, true)
            Spacer(Modifier.width(16.dp))
            Label(RoomTheme.name, 18, Pearl, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            AppearanceCard(RoomTheme.day, Modifier.weight(1f))
            AppearanceCard(RoomTheme.night, Modifier.weight(1f))
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth().height(78.dp).roomHover().clip(RoundedCornerShape(19.dp))
            .background(if (system) AccentGlass else Frost)
            .semantics {
                contentDescription = title
                role = Role.Switch
                toggleableState = androidx.compose.ui.state.ToggleableState(system)
            }
            .clickable { Listening.send("theme", if (system) "manual" else "auto") }
            .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(title, 21, Snow, true, Modifier.weight(1f))
            Box(Modifier.width(57.dp).height(34.dp).background(
                if (system) Peach else Dim.copy(.42f), CircleShape).padding(5.dp),
                contentAlignment = if (system) Alignment.CenterEnd else Alignment.CenterStart) {
                Box(Modifier.size(24.dp).background(if (system) Ink else Snow, CircleShape))
            }
        }
        Spacer(Modifier.weight(1f))
        MenuRow(wording("全部设置", "全部設定", "All settings"),
            wording("音源、歌词、主题、备份与关于", "音源、歌詞、主題、備份與關於", "Sources, lyrics, themes and more"),
            Glyph.SETTINGS, action = openSettings)
    }
}
