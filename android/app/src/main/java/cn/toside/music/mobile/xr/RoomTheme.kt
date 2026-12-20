package cn.toside.music.mobile.xr

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import org.json.JSONObject

/** The same semantic palette is read by LX in src/theme/themes/room.ts. */
@Immutable
internal class RoomPalette(val dark: Boolean, private val source: JSONObject, customAccent: Color? = null) {
    private fun color(key: String) = Color(android.graphics.Color.parseColor(source.getString(key)))
    private fun gradient(key: String): Brush {
        val stops = source.getJSONArray(key)
        return Brush.linearGradient(List(stops.length()) { Color(android.graphics.Color.parseColor(stops.getString(it))) })
    }
    val surface = color("surface")
    val text = color("text")
    val subtle = color("subtle")
    val muted = color("muted")
    val accent = customAccent ?: color("accent")
    val onAccent = color("onAccent")
    val accentHover = lerp(accent, if (dark) Color.White else Color.Black, .13f)
    val card = color("card")
    val selected = customAccent?.copy(.12f)?.compositeOver(surface) ?: color("active")
    val hover = customAccent?.copy(.08f)?.compositeOver(surface) ?: color("hover")
    val frost = color("frostArgb")
    val edge = if (dark) Color.White.copy(.12f) else Color(0x24382514)
    val inset = if (dark) Color.Black.copy(.15f) else Color.White.copy(.58f)
    val pane = gradient("paneArgb")
    val transport = gradient("transportArgb")
    val placeholder = Brush.linearGradient(if (dark)
        listOf(Color(0xFF48556B), Color(0xFF1E2835))
    else listOf(Color(0xFFF2E7DC), Color(0xFFD0D9E2)))
}

internal object RoomTheme {
    private lateinit var source: JSONObject
    lateinit var day: RoomPalette
        private set
    lateinit var night: RoomPalette
        private set
    private var active by mutableStateOf<RoomPalette?>(null)
    val colors get() = active ?: night
    var automatic by mutableStateOf(false)
        private set
    var name by mutableStateOf("")
        private set
    var locale by mutableStateOf("zh_cn")
        private set
    var fontScale by mutableFloatStateOf(1f)
        private set

    fun read(context: Context) {
        source = JSONObject(context.assets.open("room-colors.json").bufferedReader().use { it.readText() })
        night = RoomPalette(true, source.getJSONObject("night"))
        day = RoomPalette(false, source.getJSONObject("day"))
        // Only a starting background hint. All selections and pairings live in LX.
        val hint = context.getSharedPreferences("lxRoomSplash", Context.MODE_PRIVATE)
        active = if (hint.getBoolean("dark", true)) night else day
    }

    fun apply(context: Context, dark: Boolean, system: Boolean, accent: String,
              themeName: String, language: String, scale: Double) {
        val palette = if (dark) night else day
        val ink = runCatching { Color(android.graphics.Color.parseColor(accent)) }.getOrDefault(palette.accent)
        if (colors.dark != dark) {
            context.getSharedPreferences("lxRoomSplash", Context.MODE_PRIVATE).edit()
                .putBoolean("dark", dark).apply()
        }
        if (colors.dark != dark || colors.accent != ink) {
            active = if (ink == palette.accent) palette else
                RoomPalette(dark, source.getJSONObject(if (dark) "night" else "day"), ink)
        }
        name = themeName
        automatic = system
        locale = language
        fontScale = if (scale.isFinite()) scale.coerceIn(.8, 1.3).toFloat() else 1f
        Listening.log("theme dark=$dark auto=$system accent=$accent locale=$language fontScale=$fontScale")
    }
}

internal fun wording(zh: String, tw: String, en: String) = when (RoomTheme.locale) {
    "en_us" -> en
    "zh_tw" -> tw
    else -> zh
}
