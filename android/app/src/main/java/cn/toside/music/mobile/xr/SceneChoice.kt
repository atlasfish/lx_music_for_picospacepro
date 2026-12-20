package cn.toside.music.mobile.xr

// Ordinals are stored in soundstage preferences and used by RoomMix.
internal enum class Scene { TRAIN, HYPER, RAIN }

/** A settings selection survives a restart, but only a completed reveal
 * replaces the fallback. Loading and cancelling do not change either. */
internal data class SceneChoice(val lastGood: Scene = Scene.TRAIN, val pending: Scene? = null) {
    val initial get() = pending ?: lastGood

    fun select(scene: Scene) = copy(pending = scene.takeUnless { it == lastGood })

    fun revealed(scene: Scene) = SceneChoice(scene)

    fun failed(scene: Scene): SceneChoice = when {
        scene != initial -> this
        pending != null -> copy(pending = null)
        // Older versions could write an untested destination directly to scene.
        else -> SceneChoice()
    }

    companion object {
        fun restore(saved: Int, pending: Int): SceneChoice {
            val choice = SceneChoice(Scene.entries.getOrNull(saved) ?: Scene.TRAIN)
            return Scene.entries.getOrNull(pending)?.let { choice.select(it) } ?: choice
        }
    }
}
