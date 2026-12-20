package cn.toside.music.mobile.xr

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable internal fun BoxScope.PlacementControls(instrument: Turntable) {
    val moving = instrument.tool == DeckTool.MOVE
    val ready = !instrument.busy
    val pose = instrument.placement

    // Keep both rows on the same planes as the listening controls. Only the
    // hint takes the remaining width so feedback never moves the lock target.
    Row(Modifier.align(Alignment.TopCenter).padding(top=16.dp)
        .width(1240.dp).height(110.dp).lift(555).slab(46).padding(horizontal=22.dp),
        horizontalArrangement=Arrangement.spacedBy(18.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Action(wording("移动唱机","移動唱機","Move turntable"), Glyph.UNLOCK,
            wording("移动","移動","Move"), selected=moving, enabled=ready,
            side=80, mark=32, textSize=30) { instrument.choose(DeckTool.MOVE) }
        Action(wording("旋转唱机","旋轉唱機","Rotate turntable"), Glyph.ROTATE_RIGHT,
            wording("旋转","旋轉","Rotate"), selected=!moving, enabled=ready,
            side=80, mark=32, textSize=30) { instrument.choose(DeckTool.TURN) }
        Box(Modifier.weight(1f), contentAlignment=Alignment.Center) {
            val feedback = instrument.hint
            val hint = when {
                !ready -> wording("松手预览","放手預覽","Release to preview")
                feedback.isNotEmpty() -> feedback
                moving -> wording("拖动底座移动唱机","拖曳底座移動唱機","Drag the base to move")
                else -> wording("横拖转向，竖拖调仰角","橫拖轉向，豎拖調仰角","Drag ↔ to turn or ↕ to tilt")
            }
            Label(hint, 28, if (ready && feedback.isEmpty()) Snow else Peach, lines=2, maxScale=1.2f)
        }
        Action(wording("取消并恢复原位","取消並還原位置","Cancel and restore placement"), Glyph.BIN,
            wording("取消","取消","Cancel"), enabled=ready, bg=Frost,
            side=80, mark=32, textSize=30) {
            // Discard can also interrupt a grab for system Back. A second
            // hand tapping Cancel must never interrupt the first hand.
            if (!instrument.busy) instrument.discard()
        }
        Action(wording("锁定并保存","鎖定並儲存","Lock and save"), Glyph.LOCK,
            wording("锁定","鎖定","Lock"), enabled=ready, solid=true,
            side=80, mark=32, textSize=30) { instrument.lock() }
    }

    Row(Modifier.align(Alignment.BottomCenter).padding(bottom=34.dp)
        .height(126.dp).lift(548).slab(48).padding(horizontal=22.dp),
        horizontalArrangement=Arrangement.spacedBy(16.dp),
        verticalAlignment=Alignment.CenterVertically) {
        // Positive yaw turns left, matching a leftward drag on the base.
        Action(wording("左转 5 度","左轉 5 度","Turn left 5 degrees"), Glyph.ROTATE_LEFT,
            "5°", enabled=ready, bg=Frost, side=80, mark=32, textSize=30) { instrument.nudge(yaw=5f) }
        Box(Modifier.width(220.dp), contentAlignment=Alignment.Center) {
            Label(wording("朝向","朝向","Yaw") + " ${pose.yaw.roundToInt()}°", 30, Peach, true)
        }
        Action(wording("右转 5 度","右轉 5 度","Turn right 5 degrees"), Glyph.ROTATE_RIGHT,
            "5°", enabled=ready, bg=Frost, side=80, mark=32, textSize=30) { instrument.nudge(yaw=-5f) }
        Spacer(Modifier.width(12.dp))
        Action(wording("减小仰角 1 度","減小仰角 1 度","Decrease tilt by 1 degree"),
            text="−1°", enabled=ready && pose.pitch>0f, bg=Frost, side=80, textSize=30) {
            instrument.nudge(pitch=-1f)
        }
        Row(Modifier.width(220.dp), horizontalArrangement=Arrangement.Center,
            verticalAlignment=Alignment.CenterVertically) {
            Mark(Glyph.TILT, Peach, 32)
            Spacer(Modifier.width(10.dp))
            Label(wording("仰角","仰角","Tilt") + " ${pose.pitch.roundToInt()}°", 30, Peach, true)
        }
        Action(wording("增大仰角 1 度","增大仰角 1 度","Increase tilt by 1 degree"),
            text="+1°", enabled=ready && pose.pitch<40f, bg=Frost, side=80, textSize=30) {
            instrument.nudge(pitch=1f)
        }
        Spacer(Modifier.width(12.dp))
        Action(wording("恢复默认摆放","還原預設擺放","Reset placement"), Glyph.HOME,
            wording("归位","歸位","Reset"), enabled=ready, bg=Frost,
            side=80, mark=32, textSize=30) { instrument.reset() }
    }
}
