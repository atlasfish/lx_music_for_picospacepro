package cn.toside.music.mobile.xr

import kotlin.math.abs

private fun checkStripReveal() {
    check(StageCaption.STRIPS == 12)
    check(StageCaption.WIDTH == 0.09176f)
    val revealed = BooleanArray(StageCaption.STRIPS)
    for (step in 0..10_000) {
        val phase = step / 10_000f
        for (strip in revealed.indices) {
            val x = StageCaption.center(strip, phase)
            check(x.isFinite()) { "Strip $strip has no finite center at phase $phase" }
            val visible = StageCaption.visible(x)
            check(step != 0 || !visible) { "Strip $strip is already visible at phase zero" }
            check(!revealed[strip] || visible) { "Strip $strip disappeared at phase $phase" }
            if (visible) {
                check(abs(x) + StageCaption.WIDTH / 2 <= 0.551f) {
                    "Visible strip $strip extends outside the caption at phase $phase: $x"
                }
                revealed[strip] = true
            }
        }
    }
    check(revealed.all { it }) { "The stationary caption must show all twelve strips" }
}

private fun checkPageText(source: String, pages: List<String>) {
    check(pages.joinToString("") == source) { "Paging lost or reordered text: $pages" }
    for (page in pages) {
        check(page.codePointCount(0, page.length) in 1..13) { "Invalid page size: $page" }
        check(page.codePoints().noneMatch { it in 0xD800..0xDFFF }) { "Split surrogate pair: $page" }
    }
}

private fun checkLyricPages(text: String, count: Int) {
    val start = 1_000
    val end = start + count * 1_250
    fun cue(time: Double) = StageCaption.page("track-a", 7, text, time, start, end)

    val times = List(count) { start + it * 1_250.0 }
    val pages = times.map(::cue)
    checkPageText(text, pages.map { it.text })
    pages.forEachIndexed { part, page ->
        check(page.track == "track-a" && page.index == 7 && page.part == part)
        check(cue(times[part] + 1_249.5).text == page.text)
        if (part > 0) check(cue(times[part] - 0.5).part == part - 1)
    }
    check(cue(start - 10_000.0).part == pages.first().part)
    check(cue(end.toDouble()).part == pages.last().part)
    check(cue(end + 10_000.0).part == pages.last().part)
    for (part in times.indices.reversed()) {
        val pausedTime = times[part] + 625.0
        repeat(3) {
            val page = cue(pausedTime)
            check(page.part == pages[part].part && page.text == pages[part].text)
        }
    }
}

private fun checkTitleAndUnknownDuration() {
    val title = "海🌊风与星光穿过城市的夜晚".repeat(2)
    val count = (title.codePointCount(0, title.length) + 12) / 13
    fun cue(time: Double) = StageCaption.page("title-track", -1, title, time, null, null)

    val pages = List(count) { cue(4_000.0 * it) }
    checkPageText(title, pages.map { it.text })
    pages.forEachIndexed { part, page ->
        check(page.track == "title-track" && page.index == -1 && page.part == part)
        check(cue(4_000.0 * part + 3_999.5).part == part)
        check(cue(4_000.0 * (count + part)).text == page.text)
    }
    check(cue(-4_000.0).part in pages.indices)

    for (end in listOf(null, 1_000, 999)) {
        for (time in listOf(0.0, 1_000.0, 5_000.0, 1_000_000.0)) {
            val page = StageCaption.page("lyric-track", 11, title, time, 1_000, end)
            check(page.track == "lyric-track" && page.index == 11 && page.part in pages.indices)
            check(page.text.codePointCount(0, page.text.length) in 1..13)
            check(page.text.codePoints().noneMatch { it in 0xD800..0xDFFF })
            check(page.text in title)
        }
    }
}

fun main() {
    checkStripReveal()
    checkLyricPages("星", 1)
    checkLyricPages("风".repeat(12) + "🌊", 1)
    checkLyricPages("月".repeat(12) + "🌙夜", 2)
    checkLyricPages("雪".repeat(25) + "❄", 2)
    checkLyricPages("山".repeat(12) + "🏔" + "河".repeat(13) + "🌊", 3)
    checkTitleAndUnknownDuration()
    println("StageCaptionTest passed")
}
