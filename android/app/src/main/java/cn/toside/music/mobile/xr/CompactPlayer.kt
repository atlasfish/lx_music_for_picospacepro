package cn.toside.music.mobile.xr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

internal const val MINI_WIDTH = 856
// PICO reserves at least 180 dp for a window. Use the spare space for lyrics
// without resizing or shifting any controls when a verse appears or disappears.
internal const val MINI_HEIGHT = 180
private const val BAR_HEIGHT = 116

// Mount the new panel and its spatial layers together after the OS resizes
// the surface. Skipping drawContent on the old tree can leave a stale slab.
@Composable internal fun ResizeProgress(modifier: Modifier) {
    val surface = LocalView.current.rootView
    Canvas(modifier.fillMaxSize()) {
        val p = Listening.player
        val progress = if (p.duration > 0 && p.time.isFinite())
            (p.time / p.duration).toFloat().coerceIn(0f, 1f) else 0f
        // On shrink, Compose already has the new bounds while the old,
        // larger Android buffer may still be active for one frame.
        val anchor = Offset(maxOf(center.x, surface.width * .5f), maxOf(center.y, surface.height * .5f))
        // The compositor can still stretch a single old buffer. A fine
        // rule stays readable without enlarging a thumb or any type.
        val half = Offset(90.dp.toPx(), 0f)
        val left = anchor - half
        val right = anchor + half
        val now = left + (right-left) * progress
        drawLine(RoomTheme.colors.transport, left, right, 7.dp.toPx(), StrokeCap.Round)
        drawLine(Snow.copy(.24f), left, right, 3.dp.toPx(), StrokeCap.Round)
        drawLine(Peach, left, now, 3.dp.toPx(), StrokeCap.Round)
    }
}

/** One spatial window for the controls and optional desktop lyrics. */
@Composable internal fun CompactPlayer(modifier: Modifier, expand: () -> Unit) {
    val p = Listening.player
    Box(modifier.size(MINI_WIDTH.dp, MINI_HEIGHT.dp)) {
        DesktopVerse(p, Modifier.align(Alignment.TopCenter))
        CompactBar(p, Modifier.align(Alignment.BottomCenter), expand)
    }
}

@Composable private fun CompactBar(p: Playing, modifier: Modifier, expand: () -> Unit) {
    val first = if (p.id.isEmpty()) Listening.archive.firstPlayable else null
    val title = p.title.ifBlank { first?.title ?: wording("洛雪音乐","洛雪音樂","LX Music") }
    var volume by remember { mutableStateOf(false) }
    LaunchedEffect(volume, p.volume) {
        if (volume) {
            delay(6_000)
            volume = false
        }
    }
    Row(modifier.fillMaxWidth().height(BAR_HEIGHT.dp).slab(BAR_HEIGHT/2, RoomTheme.colors.transport)
        .padding(horizontal=23.dp),verticalAlignment=Alignment.CenterVertically) {
        Jacket(first?.cover ?: p.cover, 76, title, 23)
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f), verticalArrangement=Arrangement.Center) {
            CompactTitle(title, first?.artist ?: p.artist)
            if (volume) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Label("${(p.volume * 100).roundToInt()}%", 17, Peach, true, Modifier.width(75.dp))
                    Scrubber("volume", p.volume, 1.0, Modifier.weight(1f), time=false) {
                        Listening.send("volume",number=it)
                    }
                }
            } else {
                Scrubber(p.id, p.time, p.duration, Modifier.fillMaxWidth(), compact=true) {
                    Listening.send("seek", p.id, number=it)
                }
            }
        }
        Spacer(Modifier.width(15.dp))
        PlaybackButtons(p)
        Spacer(Modifier.width(6.dp))
        Action(wording("音量","音量","Volume"), Glyph.VOLUME, selected=volume) { volume = !volume }
        Spacer(Modifier.width(6.dp))
        Action(if (p.desktopLyric) wording("隐藏桌面歌词","隱藏桌面歌詞","Hide desktop lyrics")
            else wording("显示桌面歌词","顯示桌面歌詞","Show desktop lyrics"),
            if (p.desktopLyric) Glyph.CHECK else Glyph.NOTE, wording("歌词","歌詞","Lyrics"),
            selected=p.desktopLyric, bg=Frost, mark=21) {
            Listening.send("toggleDesktopLyric")
        }
        Spacer(Modifier.width(15.dp))
        Spacer(Modifier.width(1.dp).height(35.dp).background(Edge))
        Spacer(Modifier.width(9.dp))
        Action(wording("展开播放器","展開播放器","Expand player"), Glyph.EXPAND, mark=28, action=expand)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun DesktopVerse(p: Playing, modifier: Modifier) {
    val notice = Listening.notice
    val line = if (p.desktopLyric) Listening.lines.getOrNull(p.line)?.takeIf { it.text.isNotBlank() } else null
    val caption = when {
        notice != null -> AnnotatedString(notice.text.replace('\n',' '))
        line != null && line.words.isNotEmpty() -> sungText(line, p)
        line != null -> AnnotatedString(line.text)
        else -> return
    }
    val size = if (notice != null) 21f * RoomTheme.fontScale.coerceAtMost(1.2f)
        else p.lyricSize.coerceIn(22f, 32f)
    key(p.id, caption.text) {
        Box(modifier.widthIn(max=(MINI_WIDTH-48).dp).height(54.dp)
            .slab(27, RoomTheme.colors.transport).padding(horizontal=25.dp),
            contentAlignment=Alignment.Center) {
            BasicText(caption, Modifier.basicMarquee(iterations=2).semantics {
                if (notice != null) liveRegion=LiveRegionMode.Polite
            }, style=TextStyle(color=Peach, fontWeight=FontWeight.SemiBold,
                fontSize=size.sp, lineHeight=(size*1.3f).sp), softWrap=false, maxLines=1)
        }
    }
}

@Composable private fun CompactTitle(title: String, artist: String) {
    // Keep the track name anchored when working in another app. Only lyrics
    // can scroll. A long credit must never move the title off the bar.
    val scale = RoomTheme.fontScale.coerceAtMost(1.2f)
    val caption = buildAnnotatedString {
        append(title)
        if (artist.isNotBlank()) withStyle(SpanStyle(color=Pearl, fontSize=(17*scale).sp, fontWeight=FontWeight.Normal)) {
            append("   ")
            append(artist)
        }
    }
    BasicText(caption, Modifier.fillMaxWidth(), style=TextStyle(color=Snow,
        fontWeight=FontWeight.SemiBold, fontSize=(22 * scale).sp, lineHeight=(30 * scale).sp),
        softWrap=false, maxLines=1, overflow=TextOverflow.Ellipsis)
}
