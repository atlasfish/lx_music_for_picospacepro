package cn.toside.music.mobile.xr

data class Song(val id: String, val list: String, val title: String, val artist: String,
                val album: String, val cover: String, val length: String, val later: Int = -1)

private val wordBreak = Regex("[\\s\\p{Z}]+")

// Return the original Song instances. In particular, later is an absolute queue index.
internal fun filterTracks(songs: List<Song>, query: String): List<Song> {
    if (query.isBlank()) return songs
    val words = query.trim().split(wordBreak)
    return songs.filter { song ->
        words.all { word ->
            song.title.contains(word, ignoreCase=true) ||
                song.artist.contains(word, ignoreCase=true) ||
                song.album.contains(word, ignoreCase=true)
        }
    }
}
