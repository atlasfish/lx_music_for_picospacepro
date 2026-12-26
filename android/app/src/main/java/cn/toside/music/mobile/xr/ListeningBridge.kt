package cn.toside.music.mobile.xr

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.toside.music.mobile.BuildConfig
import com.facebook.react.ReactPackage
import com.facebook.react.bridge.*
import com.facebook.react.modules.core.DeviceEventManagerModule
import com.facebook.react.uimanager.ViewManager
import java.io.File
import java.util.concurrent.Executors

/** Only UI projections live here. LX owns the playlist, timing, settings and network state. */
data class CollectionInfo(val id: String, val title: String, val kind: String)
data class WordTiming(val start: Int, val end: Int, val from: Int, val to: Int)
data class Verse(val ms: Int, val text: String, val extra: String, val words: List<WordTiming> = emptyList())
data class Playing(val id: String = "", val title: String = "", val artist: String = "",
                   val cover: String = "", val playing: Boolean = false,
                   val time: Double = 0.0, val duration: Double = 0.0,
                   val line: Int = -1, val status: String = "", val mode: String = "listLoop",
                   val rate: Double = 1.0, val volume: Double = 1.0,
                   val lyricSize: Float = 25f, val lyricAlign: String = "left",
                   val desktopLyric: Boolean = false)
data class Archive(val selected: String = "xr_audition", val lists: List<CollectionInfo> = emptyList(),
                   val songs: List<Song> = emptyList(), val queue: List<Song> = emptyList(),
                   val favorites: List<Song> = emptyList(), val samples: List<Song> = emptyList(),
                   val history: List<Song> = emptyList()) {
    // Match the RN toggle command when nothing has been played yet.
    val firstPlayable: Song? get() = songs.firstOrNull() ?: samples.firstOrNull()
}
data class SyncInfo(val enabled: Boolean = false, val online: Boolean = false, val status: String = "")
internal class RoomNotice(val text: String, val extended: Boolean = false)

object Listening {
    var ready by mutableStateOf(false)
    var player by mutableStateOf(Playing())
    var archive by mutableStateOf(Archive())
    var verses by mutableStateOf(emptyList<Verse>())
    var lyricId by mutableStateOf("")
    var sync by mutableStateOf(SyncInfo())
    internal var notice by mutableStateOf<RoomNotice?>(null)
    fun showMessage(text: String, extended: Boolean = false) {
        notice = if (text.isBlank()) null else RoomNotice(text, extended || text.length > 60 || '\n' in text)
    }
    var panel by mutableStateOf("")
    var overlay by mutableStateOf(false)
    internal var detailArt by mutableStateOf<DetailArtBounds?>(null)
    var sheetOpen by mutableStateOf(false)
    // This is a window state. Only the lyric preference belongs in LX settings.
    var compact by mutableStateOf(false)
    var deckOpen by mutableStateOf(false)
    internal var cabinetSource = CabinetSource.FAVORITES
    var enterAfterDeck by mutableStateOf(false)
    internal var bridge: ListeningBridge? = null
    val lines get() = if (lyricId == player.id) verses else emptyList()
    fun send(action: String, value: String = "", list: String = "", number: Double = 0.0) {
        bridge?.send(action, value, list, number)
    }
    fun play(song: Song) = send("play", song.id, song.list, song.later.toDouble())
    fun open(name: String, list: String = "") {
        panel = name
        send("panel", name, list)
    }
    fun log(message: String) {
        if (BuildConfig.XR_LAB) Log.i("LXRoom", message)
    }
}

class ListeningPackage : ReactPackage {
    override fun createNativeModules(context: ReactApplicationContext): List<NativeModule> =
        listOf(ListeningBridge(context))
    override fun createViewManagers(context: ReactApplicationContext) =
        emptyList<ViewManager<*, *>>()
}

private fun ReadableMap.str(key: String): String = if (hasKey(key)) getString(key).orEmpty() else ""
private fun ReadableMap.cover() = roomCover(str("cover"), BuildConfig.APPLICATION_ID)
private fun <T> ReadableArray.items(map: (ReadableMap) -> T): List<T> =
    List(size()) { i -> map(requireNotNull(getMap(i))) }
private fun ReadableMap.songs(key: String) = getArray(key)!!.items {
    Song(it.str("id"), it.str("list"), it.str("title"), it.str("artist"),
        it.str("album"), it.cover(), it.str("length"), it.getInt("later"))
}

class ListeningBridge(private val context: ReactApplicationContext) : ReactContextBaseJavaModule(context) {
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    override fun getName() = "LXRoom"
    override fun getConstants(): Map<String, Any> =
        mapOf("lab" to BuildConfig.XR_LAB, "applicationId" to context.packageName, "version" to BuildConfig.VERSION_NAME,
            "panelWidth" to SpatialEntry.PANEL_WIDTH, "panelHeight" to SpatialEntry.PANEL_HEIGHT)
    override fun initialize() {
        super.initialize()
        ui.post { Listening.bridge = this }
    }
    override fun invalidate() {
        io.shutdownNow()
        ui.post {
            if (Listening.bridge === this) {
                Listening.bridge = null
                Listening.ready = false
                Listening.compact = false
                Listening.sheetOpen = false
                Listening.overlay = false
                Listening.detailArt = null
                Listening.panel = ""
            }
        }
        super.invalidate()
    }

    // Copy once, in a private directory. File-based playback uses the regular LX local path.
    @ReactMethod fun installSamples(result: Promise) {
        io.execute {
            try {
                val dir = File(context.filesDir, "listening-v1")
                check(dir.isDirectory || dir.mkdirs())
                for (name in listOf("coast.ogg","egret.ogg","orbit.ogg","coast.png","egret.png")) {
                    val file = File(dir, name)
                    if (file.length() > 0) continue
                    val partial = File(dir, name + ".part")
                    context.assets.open("listening/$name").use { input ->
                        partial.outputStream().use { output -> input.copyTo(output) }
                    }
                    check(partial.renameTo(file))
                }
                result.resolve(dir.absolutePath)
            } catch (e: Exception) { result.reject("sample_io", e) }
        }
    }

    @ReactMethod fun state(data: ReadableMap) {
        val next = Playing(data.str("id"), data.str("title"), data.str("artist"), data.cover(),
            data.getBoolean("playing"), data.getDouble("time"), data.getDouble("duration"),
            data.getInt("line"), data.str("status"), data.str("mode"),
            data.getDouble("rate"), data.getDouble("volume"),
            data.getDouble("lyricSize").toFloat(), data.str("lyricAlign"),
            data.hasKey("desktopLyric") && !data.isNull("desktopLyric") && data.getBoolean("desktopLyric"))
        ui.post {
            if (Listening.player.desktopLyric != next.desktopLyric) {
                Listening.log("compact lyrics=${next.desktopLyric}")
            }
            Listening.player = next
            Listening.log("player id=${next.id} playing=${next.playing} at=${next.time} length=${next.duration} line=${next.line} art=${next.cover.isNotBlank()}")
        }
    }

    @ReactMethod fun lyrics(id: String, data: ReadableArray) {
        val lines = data.items { row ->
            val words = row.getArray("words")!!.items {
                WordTiming(it.getInt("start"), it.getInt("end"), it.getInt("from"), it.getInt("to"))
            }
            Verse(row.getInt("time"), row.str("text"), row.str("extra"), words)
        }
        ui.post {
            Listening.lyricId = id
            Listening.verses = lines
            Listening.log("lyrics id=$id size=${lines.size}")
        }
    }

    @ReactMethod fun archive(data: ReadableMap) {
        val selected = data.str("selected")
        val songs = data.songs("songs")
        val favorites = data.songs("favorites")
        val samples = data.songs("samples")
        // Reuse the current shelf, especially when it contains thousands of items.
        val tail = when(data.str("queueList")) {
            selected -> songs
            data.str("loveList") -> favorites
            "xr_audition" -> samples
            else -> data.songs("queueTail")
        }
        val later = data.songs("queue")
        val next = Archive(selected, data.getArray("lists")!!.items {
            CollectionInfo(it.str("id"), it.str("title"), it.str("kind"))
        }, songs, if (later.isEmpty()) tail else later + tail, favorites, samples, data.songs("history"))
        ui.post {
            Listening.archive = next
            Listening.log("archive list=${next.selected} size=${next.songs.size} queue=${next.queue.size} favorites=${next.favorites.size}")
        }
    }
    @ReactMethod fun sync(enabled: Boolean, online: Boolean, status: String) {
        ui.post { Listening.sync = SyncInfo(enabled, online, status) }
    }
    @ReactMethod fun appearance(dark: Boolean, automatic: Boolean, accent: String,
                                name: String, locale: String, fontScale: Double) {
        ui.post { RoomTheme.apply(context, dark, automatic, accent, name, locale, fontScale) }
    }
    @ReactMethod fun uiState(ready: Boolean, overlay: Boolean) {
        ui.post {
            Listening.ready = ready
            Listening.overlay = overlay
            Listening.log("ready=$ready overlay=$overlay")
        }
    }
    @ReactMethod fun detailArt(owner: String, x: Double, y: Double, width: Double, height: Double) {
        ui.post {
            if (Listening.bridge !== this) return@post
            if (width > 0 && height > 0 && x >= 0 && y >= 0 && x+width <= 1.001 && y+height <= 1.001) {
                Listening.detailArt = DetailArtBounds(owner,x.toFloat(),y.toFloat(),width.toFloat(),height.toFloat())
            } else if (Listening.detailArt?.owner == owner) Listening.detailArt = null
        }
    }
    @ReactMethod fun message(text: String) { ui.post { Listening.showMessage(text) } }
    @ReactMethod fun longMessage(text: String) { ui.post { Listening.showMessage(text, true) } }
    @ReactMethod fun sheet(open: Boolean) { ui.post {
        Listening.sheetOpen = open
        Listening.log("sheet open=$open")
    } }

    fun send(action: String, value: String, list: String, number: Double) {
        if (!context.hasActiveReactInstance()) return
        val payload = Arguments.createMap().apply {
            putString("action", action)
            putString("value", value)
            putString("list", list)
            putDouble("number", number)
        }
        context.getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
            .emit("LXRoomCommand", payload)
    }
}
