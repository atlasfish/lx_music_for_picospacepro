package cn.toside.music.mobile.xr

// Run with Test-Motion.ps1. Song and filtering share the same pure Kotlin source.
fun main() {
    val first = Song("a", "one", "晴天", "周杰倫", "葉惠美", "", "", 0)
    val second = Song("b", "two", "Summer", "星海", "Live Set", "", "", 1)
    val repeated = first.copy(list="two", later=2)
    val tail = second.copy(later=-1)
    val songs = listOf(first, second, repeated, tail)

    check(filterTracks(songs, " 　") === songs)
    check(filterTracks(songs, "晴天 EXCLUDED").isEmpty())
    check(filterTracks(songs, "星海  SuMmEr　LIVE") == listOf(second, tail))
    check(filterTracks(songs, " set ").first() === second)
    val matches = filterTracks(songs, "杰倫 葉惠")
    check(matches.size == 2 && matches[0] === first && matches[1] === repeated)
    check(matches[1].later == 2 && matches[1].list == "two")
    check(filterTracks(songs, "") === songs)
    check(roomCover("asset:///listening/test.png","pkg") == "file:///android_asset/listening/test.png")
    check(roomCover("src_sample_01","demo.lab") == "android.resource://demo.lab/drawable/src_sample_01")
    for (uri in listOf("", "/music/a.jpg", "file:///sdcard/a.png", "content://cover/1",
        "https://host/a.jpg", "data:image/png;base64,abc", "android.resource://demo/23")) {
        check(roomCover(uri,"pkg") == uri)
    }
    println("Track filter checks passed")
    println("React Native / Coil cover URI checks passed")
}
