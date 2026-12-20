package cn.toside.music.mobile.xr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.pico.spatial.ui.foundation.layout.zOffset
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import java.util.Locale

val Ink get() = RoomTheme.colors.onAccent
val Snow get() = RoomTheme.colors.text
val Pearl get() = RoomTheme.colors.subtle
val Peach get() = RoomTheme.colors.accent
val Dim get() = RoomTheme.colors.muted
val Frost get() = RoomTheme.colors.frost
val Edge get() = RoomTheme.colors.edge
val AccentGlass get() = RoomTheme.colors.selected
val Pane get() = RoomTheme.colors.pane

fun Modifier.lift(distance: Int) = zOffset { distance.dp.toPx() }
// Keep the gaze cue on the compositor, including while music is playing.
// The default white hover layer washes out text on dark translucent controls.
internal fun Modifier.roomHover(scaleUp: Float = 1.014f): Modifier =
    spatialHoverEffect { state -> scale(if (state.isActive) scaleUp else 1f) }

fun Modifier.slab(radius: Int, brush: Brush = Pane): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    return clip(shape).background(brush).border(1.dp, Edge, shape)
}
fun stamp(t: Double) = String.format(Locale.ROOT, "%02d:%02d", t.toInt().coerceAtLeast(0)/60,
    t.toInt().coerceAtLeast(0)%60)

@Composable fun Label(text: String, size: Int = 20, color: Color = Snow, bold: Boolean = false,
                      modifier: Modifier = Modifier, lines: Int = 1, maxScale: Float = 1.3f) {
    val scaled = size * RoomTheme.fontScale.coerceAtMost(maxScale)
    BasicText(text, modifier, style = TextStyle(color = color, fontSize = scaled.sp,
        lineHeight = (scaled*1.38f).sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal),
        maxLines = lines, overflow = TextOverflow.Ellipsis)
}

/** The whole settings row owns input and accessibility. */
@Composable internal fun SwitchIndicator(checked: Boolean) {
    Box(Modifier.width(57.dp).height(34.dp).background(
        if (checked) Peach else Dim.copy(.42f), CircleShape).padding(5.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(Modifier.size(24.dp).background(if (checked) Ink else Snow, CircleShape))
    }
}

enum class Glyph {
    BRAND, HEART, LOVED, QUEUE, LIBRARY, RECORD, SPACE, SETTINGS, PLAY, PAUSE, PREV, NEXT,
    PLUS, BIN, BACK, DROP, MORE, LOOP, ONE, ORDER, SHUFFLE, VOLUME, SEARCH, NOTE, SYNC, CHECK, WAVE, HOME,
    SUN, MOON, COMPACT, EXPAND,
    LOCK, UNLOCK, ROTATE_LEFT, ROTATE_RIGHT, TILT
}

@Composable fun Mark(icon: Glyph, color: Color = Snow, side: Int = 24) {
    Canvas(Modifier.size(side.dp)) {
        val pen = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val mid = Offset(12f, 12f)
        fun segment(x: Float, y: Float, u: Float, v: Float, thickness: Float = 1.8f) =
            drawLine(color, Offset(x,y), Offset(u,v), thickness, StrokeCap.Round)
        fun ring(r: Float, pos: Offset = mid) = drawCircle(color, r, pos, style = pen)
        fun arc(r: Float, start: Float, amount: Float) =
            drawArc(color, start, amount, false, Offset(12-r,12-r), Size(r*2,r*2), style = pen)
        fun shape(path: Path.() -> Unit) = drawPath(Path().apply(path), color)
        fun triangle(start: Float, end: Float) = shape {
            moveTo(start,4.6f); quadraticTo(start,3f,start+(end-start)*.12f,3.9f)
            lineTo(end,10.9f); quadraticTo(end+(end-start)*.12f,12f,end,13.1f)
            lineTo(start+(end-start)*.12f,20.1f); quadraticTo(start,21f,start,19.4f); close()
        }
        scale(size.width/24f, pivot = Offset.Zero) {
            when (icon) {
                Glyph.SUN -> {
                    ring(4.5f)
                    repeat(8) { rotate(45f*it,mid) { segment(12f,1.3f,12f,4f,2f) } }
                }
                Glyph.MOON -> {
                    drawPath(Path().apply {
                        moveTo(19.9f,15.6f)
                        cubicTo(14.2f,16.9f,7.5f,11.2f,9.8f,3f)
                        cubicTo(4.7f,4.4f,1.4f,9.2f,3.5f,15f)
                        cubicTo(5.9f,21.9f,15.4f,23.8f,19.9f,15.6f)
                        close()
                    },color,style=pen)
                }
                Glyph.BRAND -> {
                    arc(10f, 105f, 290f); arc(6.8f, 121f, 248f)
                    drawCircle(color, 3f, mid); segment(17.2f,19.7f,21.5f,11.2f,2.6f)
                }
                Glyph.RECORD -> { ring(9.6f); ring(3.3f); arc(6.6f,191f,64f); arc(6.6f,11f,64f) }
                Glyph.HEART, Glyph.LOVED -> {
                    val path = Path().apply {
                        moveTo(12f,20.7f); cubicTo(8.4f,17.8f,2.1f,13.5f,2.1f,8.6f)
                        cubicTo(2.1f,3.3f,8.4f,1.2f,12f,6.6f)
                        cubicTo(15.6f,1.2f,21.9f,3.3f,21.9f,8.6f)
                        cubicTo(21.9f,13.5f,15.6f,17.8f,12f,20.7f); close()
                    }
                    if (icon == Glyph.LOVED) drawPath(path,color) else drawPath(path,color,style=pen)
                }
                Glyph.PLAY -> triangle(5.8f,20f)
                Glyph.PAUSE -> for (x in listOf(5f,14.5f))
                    drawRoundRect(color,Offset(x,4f),Size(4.5f,16f),CornerRadius(1.4f))
                Glyph.NEXT -> { triangle(4f,16.8f); segment(19.5f,5f,19.5f,19f,3.2f) }
                Glyph.PREV -> { triangle(20f,7.2f); segment(4.5f,5f,4.5f,19f,3.2f) }
                Glyph.PLUS -> { segment(4f,12f,20f,12f); segment(12f,4f,12f,20f) }
                Glyph.BIN -> { segment(6f,6f,18f,18f); segment(6f,18f,18f,6f) }
                Glyph.QUEUE -> {
                    segment(3f,5.5f,20f,5.5f); segment(3f,12f,12f,12f); segment(3f,18.5f,11f,18.5f)
                    shape { moveTo(16f,11f); lineTo(22f,15.5f); lineTo(16f,20f); close() }
                }
                Glyph.LIBRARY -> { segment(4f,4f,4f,20f); segment(10f,4f,10f,20f); segment(15f,4f,20f,19.5f) }
                Glyph.SPACE -> {
                    drawRoundRect(color,Offset(2f,6f), Size(20f,13f),CornerRadius(4f),style=pen)
                    drawPath(Path().apply {moveTo(4f,16f);lineTo(9f,11f);lineTo(14f,16f);lineTo(17f,13f);lineTo(21f,17f)},color,style=pen)
                    drawCircle(color,1.7f,Offset(16f,9.8f))
                }
                Glyph.COMPACT -> {
                    drawRoundRect(color, Offset(2.5f, 8f), Size(19f, 8f), CornerRadius(2.5f), style = pen)
                    segment(6.5f, 12f, 12f, 12f)
                    segment(16f, 12f, 17.5f, 12f)
                }
                Glyph.EXPAND -> {
                    drawRoundRect(color, Offset(2.5f, 4f), Size(19f, 16f), CornerRadius(2.5f), style = pen)
                    segment(2.5f, 14.5f, 21.5f, 14.5f)
                    segment(9f, 4f, 9f, 14.5f)
                }
                Glyph.LOCK, Glyph.UNLOCK -> {
                    drawRoundRect(color, Offset(5f, 10.5f), Size(14f, 10.5f), CornerRadius(2f), style = pen)
                    drawPath(Path().apply {
                        moveTo(8f, 10.5f)
                        lineTo(8f, 7f)
                        cubicTo(8f, 1.7f, 16f, 1.7f, 16f, 7f)
                        if (icon == Glyph.LOCK) lineTo(16f, 10.5f)
                    }, color, style = pen)
                    segment(12f, 14.8f, 12f, 17.3f)
                }
                Glyph.ROTATE_LEFT, Glyph.ROTATE_RIGHT -> {
                    val direction = if (icon == Glyph.ROTATE_RIGHT) 1f else -1f
                    scale(direction, 1f, pivot = mid) {
                        arc(8.5f, 345f, 285f)
                        segment(8.5f, 1.5f, 12f, 3.5f)
                        segment(8.5f, 6.5f, 12f, 3.5f)
                    }
                }
                Glyph.TILT -> {
                    segment(4f, 18f, 20f, 18f)
                    segment(4f, 18f, 20f, 8f)
                    drawArc(color, -32f, 32f, false, Offset(-6f, 8f), Size(20f, 20f), style = pen)
                }
                Glyph.SETTINGS -> {
                    ring(3.2f); ring(8f)
                    repeat(8) { rotate(it*45f,mid) { segment(12f,1.6f,12f,3.7f,3f) } }
                }
                Glyph.BACK -> { segment(6f,12f,14f,4f); segment(6f,12f,14f,20f) }
                Glyph.DROP -> { segment(5f,9f,12f,16f); segment(12f,16f,19f,9f) }
                Glyph.MORE -> repeat(3) { drawCircle(color,1.8f,Offset(5f+7f*it,12f)) }
                Glyph.LOOP, Glyph.ONE, Glyph.SYNC -> {
                    arc(8.5f,198f,144f); arc(8.5f,18f,144f)
                    repeat(2) { rotate(it*180f,mid) {
                        segment(20.2f,4.6f,20.2f,9.6f); segment(15.6f,9.6f,20.2f,9.6f)
                    }}
                    if (icon==Glyph.ONE) { segment(11.8f,9f,11.8f,15f); segment(11.8f,9f,10f,10f) }
                }
                Glyph.ORDER, Glyph.SHUFFLE -> repeat(2) { i ->
                    val y = 6f+12f*i
                    val a = if (icon==Glyph.SHUFFLE) 24f-y else y
                    drawPath(Path().apply {moveTo(3f,a); cubicTo(11f,a,13f,y,20f,y)},color,style=pen)
                    segment(17f,y-3,20f,y); segment(17f,y+3,20f,y)
                }
                Glyph.VOLUME -> {
                    shape { moveTo(2f,9f); lineTo(6f,9f); lineTo(12f,4f); lineTo(12f,20f)
                        lineTo(6f,15f); lineTo(2f,15f); close() }
                    arc(5f,-42f,84f); arc(9f,-43f,86f)
                }
                Glyph.SEARCH -> { ring(7.2f,Offset(10f,10f)); segment(15.4f,15.4f,21f,21f,2.2f) }
                Glyph.NOTE -> {
                    segment(9f,17f,9f,6f); segment(9f,6f,20f,3f); segment(20f,3f,20f,14f)
                    drawCircle(color,3.6f,Offset(6.5f,17.5f)); drawCircle(color,3.6f,Offset(17.5f,14.5f))
                }
                Glyph.CHECK -> {segment(3f,12f,9.5f,18f);segment(9.5f,18f,21f,6f)}
                Glyph.WAVE -> listOf(3f,7f,10f,5f,2f).forEachIndexed { i,h -> segment(3f+i*4.5f,12-h,3f+i*4.5f,12+h,2.4f) }
                Glyph.HOME -> {
                    drawPath(Path().apply { moveTo(3f,10f);lineTo(12f,3f);lineTo(21f,10f);lineTo(21f,20f)
                        lineTo(3f,20f);close() },color,style=pen)
                    segment(10f,15f,14f,15f)
                }
            }
        }
    }
}

@Composable fun Action(name: String, icon: Glyph? = null, text: String = "", selected: Boolean = false,
                       solid: Boolean = false, bg: Color = Color.Transparent, side: Int = 56, mark: Int = 24,
                       enabled: Boolean = true, textSize: Int = 20, action: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val color = when { !enabled -> Dim.copy(.67f); solid -> Ink; selected -> Peach; else -> Snow }
    val back = when {
        !enabled -> bg
        solid -> if (pressed || hover) RoomTheme.colors.accentHover else Peach
        pressed -> AccentGlass
        hover -> RoomTheme.colors.hover
        selected -> AccentGlass
        else -> bg
    }
    // Trade padding for type in the dock and fixed-width response choices.
    // Keep the same height and leave icon-only targets untouched.
    val maxScale = 1.12f
    val inset = if (text.isEmpty()) 0.dp else
        (19f - 50f * (RoomTheme.fontScale.coerceIn(1f, maxScale) - 1f)).dp
    Row(Modifier.then(if (text.isEmpty()) Modifier.size(side.dp) else Modifier.height(side.dp))
        .then(if (enabled) Modifier.roomHover(1.052f) else Modifier)
        .clip(CircleShape).background(back)
        .then(when {
            focused -> Modifier.border(2.dp, Peach, CircleShape)
            selected -> Modifier.border(1.dp, Peach.copy(.50f), CircleShape)
            else -> Modifier
        })
        .semantics { contentDescription = name; role = Role.Button; if (selected) this.selected = true }
        .clickable(interaction, null, enabled = enabled, onClick = action)
        .padding(horizontal = inset),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (icon != null) Mark(icon, color, mark)
        if (text.isNotEmpty()) {
            if (icon != null) Spacer(Modifier.width(10.dp))
            Label(text, textSize, color, selected || solid, maxScale = maxScale)
        }
    }
}

@Composable fun Jacket(uri: String, size: Int, title: String, radius: Int = 14) {
    val shape = RoundedCornerShape(radius.dp)
    Box(Modifier.size(size.dp).clip(shape).background(RoomTheme.colors.placeholder)
        .border(1.dp, Edge, shape), contentAlignment = Alignment.Center) {
        Mark(Glyph.RECORD, Pearl.copy(.5f), (size*.58).toInt())
        if (uri.isNotEmpty()) key(uri) {
            AsyncImage(model = uri, contentDescription = title, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize())
        }
    }
}

/** Drag continuously for local preview, commit a single upstream seek on release.
 * A cancellation or a track switch invalidates the preview. */
@Composable fun Scrubber(id: String, value: Double, maximum: Double, modifier: Modifier,
                         time: Boolean = true, compact: Boolean = false, commit: (Double) -> Unit) {
    val max = maximum.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    var fraction by remember(id,max) { mutableStateOf<Float?>(null) }
    val push by rememberUpdatedState(commit)
    val current = if (value.isFinite()) value.coerceIn(0.0,max) else 0.0
    val amount = fraction ?: (if (max>0.0) (current/max).toFloat() else 0f)
    // Keep the player's actual seconds for the label. A 42/100 Float
    // fraction multiplied back by the duration truncates to 00:41.
    val displayed = fraction?.let { kotlin.math.round(it*max*1000.0)/1000.0 } ?: current
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        val timeScale = RoomTheme.fontScale.coerceAtLeast(1f)
        if (time) Label(stamp(displayed),17,Pearl,modifier=Modifier.width((70*timeScale).dp))
        val trackInset = 8.dp
        Canvas(Modifier.weight(1f).height(58.dp)
            .semantics {
                contentDescription = if (time) wording("播放进度","播放進度","Seek")
                    else wording("音量","音量","Volume")
                progressBarRangeInfo = ProgressBarRangeInfo(amount,0f..1f)
                setProgress {
                    val valid = max > 0 && it.isFinite()
                    if (valid) push(it.coerceIn(0f, 1f) * max)
                    valid
                }
            }
            .pointerInput(id, max) {
                detectTapGestures {
                    if (max > 0) scrubberTrackFraction(it.x, size.width.toFloat(), trackInset.toPx())?.let {
                        push(it * max)
                    }
                }
            }.pointerInput(id, max) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        if (max > 0) fraction = scrubberTrackFraction(it.x, size.width.toFloat(), trackInset.toPx())
                    },
                    onDragCancel = { fraction = null },
                    onDragEnd = { fraction?.let { push(it*max) }; fraction = null }
                ) { change, _ ->
                    if (max > 0) scrubberTrackFraction(change.position.x, size.width.toFloat(), trackInset.toPx())?.let {
                        fraction = it
                        change.consume()
                    }
                }
            }) {
            val start = scrubberTrackInset(size.width, trackInset.toPx())
            val right = size.width - start
            val y = size.height*.5f
            val end = Offset(start + (right - start) * amount, y)
            drawLine(Snow.copy(.23f),Offset(start,y),Offset(right,y),5.dp.toPx(),StrokeCap.Round)
            drawLine(Peach,Offset(start,y),end,5.dp.toPx(),StrokeCap.Round)
            drawCircle(Peach, if(fraction==null) 8.dp.toPx() else 12.dp.toPx(), end)
        }
        if (time && !compact) { Spacer(Modifier.width(18.dp)); Label(stamp(max),17,Pearl,modifier=Modifier.width((60*timeScale).dp)) }
    }
}
