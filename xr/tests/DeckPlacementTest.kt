package cn.toside.music.mobile.xr

private val sleeveStart = DeckPoint(0f, .146f, -.042f)

private fun checkLockedControls() {
    val home = DeckPose()
    val motion = DeckMotion(home)
    check(motion.pose == home)
    check(home.yaw == 0f && home.pitch == 27f)
    check(motion.tool == DeckTool.LOCKED && !motion.editing && !motion.busy)
    check(!motion.beginDeck()) { "A normal pinch must not move the locked deck" }
    check(!motion.drag(100f, 0f, 0f) && motion.release() == DeckRelease.NONE)
    check(!motion.choose(DeckTool.MOVE) && !motion.choose(DeckTool.TURN))
    check(!motion.nudge(5f, 5f) && !motion.reset() && motion.lock() == null)
    check(motion.pose == home)

    check(motion.beginSleeve(1, sleeveStart)) { "Locking the deck must leave sleeve grabs available" }
    check(motion.busy)
    check(!motion.beginSleeve(0, DeckPoint(-.222f, .146f, -.042f)))
    check(!motion.beginDeck() && !motion.edit()) { "An active sleeve grab owns the gesture" }
    check(motion.sleeve == 1 && motion.cursor == sleeveStart)
    check(motion.release() == DeckRelease.CANCEL)
    check(motion.tool == DeckTool.LOCKED && !motion.editing && !motion.busy)
}

private fun movePreview(motion: DeckMotion) {
    check(motion.beginDeck())
    repeat(4) { check(motion.drag(70f, 0f, 0f)) }
    check(motion.release() == DeckRelease.PLACE)
}

private fun beginMoveEdit(motion: DeckMotion) {
    check(motion.edit())
    if (motion.tool != DeckTool.MOVE) check(motion.choose(DeckTool.MOVE))
    check(motion.editing && motion.tool == DeckTool.MOVE)
}

private fun checkDragOwnershipAndPreview() {
    val home = DeckPose()
    val motion = DeckMotion(home)
    beginMoveEdit(motion)
    check(!motion.choose(DeckTool.LOCKED)) { "Leaving edit mode requires commit or discard" }
    check(!motion.beginSleeve(1, sleeveStart))

    check(motion.beginDeck())
    repeat(3) { motion.drag(1f, -1f, 0f) }
    check(motion.pose == home)
    check(motion.release() != DeckRelease.PLACE) { "Pinch jitter must not become a placement" }
    check(motion.pose == home && motion.editing && !motion.busy)

    check(motion.beginDeck())
    repeat(5) { check(motion.drag(100f, 0f, 0f)) }
    val preview = motion.pose
    val cursor = motion.cursor
    check(preview.position.x > home.position.x && motion.position == preview.position)
    check(preview.yaw == home.yaw && preview.pitch == home.pitch)
    check(!motion.beginDeck() && !motion.beginSleeve(1, sleeveStart))
    check(!motion.choose(DeckTool.TURN) && !motion.nudge(5f, 0f))
    check(!motion.reset() && motion.lock() == null)
    check(motion.busy && motion.tool == DeckTool.MOVE && motion.cursor == cursor)
    check(motion.pose == preview) { "Rejected inputs must leave the active preview unchanged" }
    check(motion.release() == DeckRelease.PLACE)
    check(motion.editing && !motion.busy && motion.pose == preview) {
        "Releasing a pinch must leave the edit session open"
    }

    check(motion.beginDeck())
    repeat(3) { check(motion.drag(-100f, 0f, 0f)) }
    check(motion.pose != preview && motion.timedOut(8.2f))
    motion.cancel()
    check(motion.pose == preview && motion.editing && !motion.busy)
    check(motion.release() == DeckRelease.NONE)
    check(motion.discard())
    check(motion.pose == home && motion.tool == DeckTool.LOCKED && !motion.editing)
}

private fun checkTurnDragOwnership() {
    val home = DeckPose()
    val motion = DeckMotion(home)
    check(motion.edit() && motion.choose(DeckTool.TURN))
    check(motion.beginDeck())
    repeat(3) { check(motion.drag(60f, 1f, 0f)) }
    val yaw = motion.pose.yaw
    check(yaw != home.yaw && motion.pose.pitch == home.pitch)
    repeat(3) { check(motion.drag(0f, 70f, 0f)) }
    check(motion.pose.yaw == yaw && motion.pose.pitch == home.pitch)
    check(motion.release() == DeckRelease.PLACE && motion.editing)

    val preview = motion.pose
    check(motion.beginDeck())
    repeat(3) { check(motion.drag(1f, 60f, 0f)) }
    check(motion.pose.yaw == preview.yaw && motion.pose.pitch != preview.pitch)
    motion.cancel()
    check(motion.pose == preview && motion.editing)
    check(motion.discard() && motion.pose == home)
}

private fun checkRotationAndCommit() {
    val home = DeckPose()
    val motion = DeckMotion(home)
    beginMoveEdit(motion)
    movePreview(motion)
    val position = motion.position
    check(motion.choose(DeckTool.TURN) && !motion.beginSleeve(1, sleeveStart))
    check(motion.nudge(175f, 40f))
    check(motion.pose.yaw == 175f && motion.pose.pitch == 40f)
    check(motion.nudge(10f, -60f))
    check(motion.pose.yaw == -175f && motion.pose.pitch == 0f)
    check(motion.nudge(-10f, 10f))
    check(motion.pose.yaw == 175f && motion.pose.pitch == 10f)
    check(motion.position == position)

    val saved = motion.pose
    check(motion.lock() == saved)
    check(motion.pose == saved && !motion.editing && motion.tool == DeckTool.LOCKED)
    check(motion.lock() == null && !motion.beginDeck())
    check(motion.edit() && motion.reset())
    check(motion.pose == home && motion.editing) { "Reset must be a cancellable preview" }
    check(motion.discard() && motion.pose == saved && !motion.editing)

    val restored = DeckPlacementStore.unpack(DeckPlacementStore.pack(saved), null)
    val reopened = DeckMotion(restored)
    check(reopened.pose == saved && reopened.tool == DeckTool.LOCKED)
    check(reopened.edit() && reopened.reset())
    check(reopened.lock() == home && reopened.pose == home && !reopened.editing)
}

private fun checkPlacementStorage() {
    val home = DeckPose()
    val legacy = DeckPoint(.07f, -.16f, .025f)
    val migrated = DeckPose(position = legacy)
    check(DeckPlacementStore.unpack(null, legacy.pack()) == migrated)
    check(DeckPlacementStore.unpack(null, null) == home)

    val saved = DeckPose(position = DeckPoint(-.04f, -.18f, -.015f), yaw = -147f, pitch = 13f)
    check(DeckPlacementStore.unpack(DeckPlacementStore.pack(saved), legacy.pack()) == saved)
    val damaged = listOf(
        "",
        "0,-0.14,0,NaN,27",
        "0,-0.14,0,0,Infinity",
        "Infinity,-0.14,0,0,27",
        "1,-0.14,0,0,27",
        "0,-0.14,0,180,27",
        "0,-0.14,0,0,41",
        "0,-0.14,0,15",
        "0,-0.14,0,0,27,5",
    )
    for (value in damaged) {
        check(DeckPlacementStore.unpack(value, legacy.pack()) == migrated) {
            "A damaged placement must fall back to the legacy position: $value"
        }
        check(DeckPlacementStore.unpack(value, "0,NaN,0") == home) {
            "A damaged placement and legacy position must use the factory pose: $value"
        }
    }
}

fun main() {
    checkLockedControls()
    checkDragOwnershipAndPreview()
    checkTurnDragOwnership()
    checkRotationAndCommit()
    checkPlacementStorage()
    println("PASS locked controls, gesture ownership, jitter, placement preview, rotation, commit and reset")
    println("PASS placement round-trip, legacy migration and corrupt data fallback")
}
