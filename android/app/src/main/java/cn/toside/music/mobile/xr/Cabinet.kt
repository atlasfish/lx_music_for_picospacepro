package cn.toside.music.mobile.xr

import kotlin.math.*

internal const val CABINET_PAGE = 14
private const val RADIUS = 1.06f
private const val BASE_DEPTH = -.012f
private const val SLEEVE_SIDE = .197f
internal const val CABINET_CLEAR = .177f

internal enum class CabinetSource { PLAYLIST, FAVORITES, QUEUE, SAMPLES }

internal data class RecordAlbum(val songs: List<Song>) {
    val jacket = songs.firstOrNull { it.cover.isNotBlank() } ?: songs.first()
}

internal fun Song.albumTitle() = album.trim().takeUnless {
    it.equals("unknown",true) || it.equals("unknown album",true) || it=="未知专辑" || it=="未知專輯"
}.orEmpty()

// An album belongs to an artist. Never merge unrelated tracks just because
// the tag is empty. Keep each original queue position for the LX play command.
internal fun albumsFor(songs: List<Song>): List<RecordAlbum> {
    val albums = ArrayList<MutableList<Song>>()
    val byName = HashMap<Pair<String,String>, MutableList<Song>>()
    for (song in songs) {
        val album = song.albumTitle().lowercase()
        val artist = song.artist.trim().lowercase()
        if (artist.isEmpty() || album.isEmpty()) {
            albums.add(arrayListOf(song))
        } else {
            val tracks = byName.getOrPut(artist to album) { ArrayList<Song>().also { albums.add(it) } }
            tracks.add(song)
        }
    }
    return albums.map { RecordAlbum(it) }
}

internal fun albumPageCount(total: Int) = ((total - 1).coerceAtLeast(0) / CABINET_PAGE) + 1

internal fun albumPage(albums: List<RecordAlbum>, page: Int): List<RecordAlbum> {
    val start = page.coerceIn(0, albumPageCount(albums.size)-1) * CABINET_PAGE
    return albums.subList(start, minOf(start + CABINET_PAGE, albums.size)).toList()
}

internal data class CabinetSlot(val position: DeckPoint, val yaw: Float, val scale: Float)
internal data class CabinetLayout(val slots: List<CabinetSlot>, val radius: Float, val halfArc: Float,
                                  val bottom: Float, val top: Float, val divider: Float?)

// Metres in the 1.168 × 1.008 × .704 m turntable volume. Short collections
// keep their full-size sleeves. A partial last row is centred independently.
internal fun cabinetLayout(count: Int): CabinetLayout {
    require(count in 0..CABINET_PAGE)
    val rows = if (count > 7) 2 else 1
    val columns = maxOf(1,(count+rows-1)/rows)
    val side = when {
        rows == 2 -> .140f
        columns == 7 -> .145f
        columns == 6 -> .168f
        else -> SLEEVE_SIDE
    }
    val step = side + .019f
    val lower = if (rows == 2) .131f else .17f
    val upper = if (rows == 2) lower + side + .020f else lower
    val slots = List(count) { i ->
        val topRow = i < columns
        val length = if (topRow) columns else count-columns
        val angle = ((i % columns) - (length-1)*.5f) * step / RADIUS
        val p = DeckPoint(RADIUS*sin(angle), if (topRow) upper else lower,
            BASE_DEPTH + RADIUS*(1f-cos(angle)))
        CabinetSlot(p,-angle*180f/PI.toFloat(),side/SLEEVE_SIDE)
    }
    return CabinetLayout(slots,RADIUS,((columns-1)*step+side)*.5f+.019f,
        lower-side*.5f-.015f,upper+side*.5f+.015f,if (rows == 2) (lower+upper)*.5f else null)
}

// The actual hand stays on its original ray. Only the displayed sleeve moves
// forward over the tall second row, then settles onto the tilted platter.
internal fun DeckPose.cabinetDepth(x: Float, y: Float, z: Float, tilt: Float, scale: Float, turn: Float=0f): Float {
    val a = tilt * .017453293f
    val ry = scale*(.0985f*abs(cos(a))+.005f*abs(sin(a)))
    val rz = scale*(.0985f*(abs(sin(a))+abs(sin(turn*.017453293f)))+.005f*abs(cos(a)))
    // A tilted sleeve near the centre needs much less clearance than one
    // crossing the wings. Evaluate the arc at the far corner of this sleeve.
    val edge = (abs(x)+scale*.104f).coerceAtMost(.57f)
    val front = .010f + RADIUS - sqrt(RADIUS*RADIUS-edge*edge)
    val t = ((y+ry-.042f)/.004f).coerceIn(0f,1f)
    val deck = sleeveDepth(x,y,z,tilt,scale)
    return deck + (front+rz-deck).coerceAtLeast(0f)*t
}

internal data class JacketPose(val point: DeckPoint, val scale: Float, val pitch: Float, val yaw: Float)
internal val inspectionPose = JacketPose(DeckPoint(0f,.09f,.211f),1.56f,0f,0f)
internal fun CabinetSlot.rest() = JacketPose(position,scale,0f,yaw)

// Slide straight out of the slot before crossing other sleeves. The reverse
// path works for a cancelled drag, a placed record and an interrupted close-up.
internal fun CabinetSlot.travel(other: JacketPose, fraction: Float, deck: DeckPose): JacketPose {
    fun ease(v: Float): Float {
        val t = v.coerceIn(0f,1f)
        return t*t*(3f-2f*t)
    }
    if (fraction <= 0f) return rest()
    val pull = ease(fraction/.34f)
    val move = ease((fraction-.34f)/.66f)
    val pullZ = CABINET_CLEAR + .056f
    if (fraction < .34f) {
        return JacketPose(position.copy(z=position.z+(pullZ-position.z)*pull), scale,0f,yaw)
    }
    val x = position.x + (other.point.x-position.x)*move
    val y = position.y + (other.point.y-position.y)*move + .014f*sin(PI.toFloat()*move)
    val z = pullZ + (other.point.z-pullZ)*move
    val size = scale+(other.scale-scale)*move
    val pitch = other.pitch * ease((move-.30f)/.70f)
    val turn = yaw*(1f-ease(move/.30f))
    val depth = deck.cabinetDepth(x,y,z,pitch,size,turn)
    return JacketPose(DeckPoint(x,y,depth),size,pitch,turn)
}
