package cn.toside.music.mobile.xr

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable internal fun VerseText(line: Verse, p: Playing, active: Boolean, near: Boolean) {
    val style = TextStyle(
        color = if (active) Peach else if (near) Snow else Dim,
        fontSize = p.lyricSize.sp,
        lineHeight = (p.lyricSize * 1.3f).sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
        textAlign = when (p.lyricAlign) {
            "right" -> TextAlign.Right
            "center" -> TextAlign.Center
            else -> TextAlign.Left
        }
    )
    val text = if (active && line.words.isNotEmpty()) sungText(line, p) else AnnotatedString(line.text)
    BasicText(text, Modifier.fillMaxWidth(), style = style)
    if (line.extra.isNotEmpty()) BasicText(line.extra, Modifier.fillMaxWidth(),
        style = style.copy(fontSize = (p.lyricSize * .8f).sp, lineHeight = (p.lyricSize * 1.04f).sp,
            color = if (active) Peach else Pearl, fontWeight = FontWeight.Normal))
}

// Only interpolate the visible active phrase. LX supplies every new position,
// including pause and seek. The animation cannot advance to another line.
@Composable internal fun sungText(line: Verse, p: Playing): AnnotatedString {
    val elapsed = ((p.time * 1000).roundToInt() - line.ms).coerceAtLeast(0).toFloat()
    val end = remember(line) { line.words.maxOf { it.end }.toFloat() }
    val position = remember(p.id, line) { Animatable(elapsed) }
    LaunchedEffect(position, elapsed, p.playing, p.rate) {
        position.snapTo(elapsed)
        if (p.playing && p.rate > 0 && end > elapsed) {
            val duration = ((end - elapsed) / p.rate).roundToInt().coerceAtLeast(1)
            position.animateTo(end, tween(duration, easing = LinearEasing))
        }
    }
    val ms = if (p.playing) position.value else elapsed
    val base = Snow
    val sung = Peach
    return buildAnnotatedString {
        append(line.text)
        for (word in line.words) {
            val fraction = ((ms - word.start) / (word.end - word.start)).coerceIn(0f, 1f)
            addStyle(SpanStyle(color = lerp(base, sung, fraction)), word.from, word.to)
        }
    }
}
