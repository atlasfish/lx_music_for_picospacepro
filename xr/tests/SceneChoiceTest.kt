package cn.toside.music.mobile.xr

private fun SceneChoice.restart() = SceneChoice.restore(lastGood.ordinal, pending?.ordinal ?: -1)

fun main() {
    check(Scene.entries.map { it.name } == listOf("TRAIN", "HYPER", "RAIN"))
    check(SceneChoice.restore(-1, 32) == SceneChoice())
    check(SceneChoice.restore(2, -1).failed(Scene.RAIN).restart() == SceneChoice())

    for (good in Scene.entries) {
        val committed = SceneChoice().revealed(good)
        for (target in Scene.entries) {
            val chosen = committed.select(target).restart()
            check(chosen.initial == target && chosen.lastGood == good)
            check(chosen.select(good).restart() == committed)
            check(chosen.revealed(target).restart() == SceneChoice(target))
            if (target == good) continue

            val failed = chosen.failed(target).restart()
            check(failed == committed)
            check(failed.failed(target).restart() == committed)
            check(failed.revealed(target).restart() == SceneChoice(target))
            // A stale attempt must not drop a newer selection.
            val replacement = Scene.entries.single { it != good && it != target }
            val latest = chosen.select(replacement)
            check(latest.failed(target).restart() == latest)
            check(latest.failed(replacement).restart() == committed)
        }
    }
    println("SceneChoice OK")
}
