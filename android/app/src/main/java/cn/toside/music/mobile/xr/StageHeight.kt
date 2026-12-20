package cn.toside.music.mobile.xr

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.ecs.AnchorEntity
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.*

private fun sampleEye(position: Vector3, rotation: Quat, lastYaw: Float): StageEye? {
    if (rotation.length() !in .99f..1.01f) return null
    val forward = rotation.rotateVector(Vector3(0f, 0f, -1f))
    val yaw = if (hypot(forward.x, forward.z) > .2f)
        atan2(-forward.x, -forward.z) * 180f / PI.toFloat() else lastYaw
    return StageEye(position.x, position.y, position.z, yaw)
}

/** The stage camera and the tracking provider do not necessarily start on
 * the same frame. Read both briefly, then leave all normal head motion to XR. */
internal suspend fun measureEye(
    camera: AnchorEntity?,
    lastYaw: Float,
    firstEntry: Boolean? = null,
    checkView: suspend () -> Unit = {},
): StageEye? {
    val samples = EyeSamples()
    val sensor = runCatching { HMDTrackingProvider() }.getOrNull()
    val zero = Vector3(0f)
    val identity = Quat.identity()
    try {
        val started = sensor != null && runCatching { sensor.start() }.isSuccess
        // A slow headset gets a bounded extra wait during loading. A failed
        // automatic measurement is never retried after the oval opens.
        val result = withTimeoutOrNull(if (firstEntry == null) 520L else 950L) {
            var frames = 0
            var reading: StageEye? = null
            val start = withFrameNanos { it }
            while (reading == null) {
                val elapsed = withFrameNanos { it } - start
                checkView()
                frames++
                val anchor = runCatching {
                    if (camera?.valid == true) sampleEye(camera.convertPositionTo(zero, null),
                        camera.convertRotationTo(identity, null), lastYaw) else null
                }.getOrNull()
                val device = runCatching {
                    if (started && sensor?.state == DataProvider.State.STARTED)
                        sensor.latestData?.hmdPose?.let { sampleEye(it.position, it.rotation, lastYaw) }
                    else null
                }.getOrNull()
                samples.record(anchor, device)
                reading = when {
                    firstEntry != null -> samples.beforeReveal(frames, elapsed, firstEntry)
                    elapsed >= 65_000_000L -> samples.resolve(allowLocal = false)
                    else -> null
                }
            }
            reading
        }
        return result ?: samples.resolve(allowLocal = true)
    } finally {
        runCatching { sensor?.stop() }
    }
}

/** Only the user's relative trims survive a restart. Never persist a pose. */
internal class StageHeight(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("soundstage", Context.MODE_PRIVATE)
    private fun key(scene: Scene) = "heightTrimCm_${scene.name}"
    private val trims = mutableStateMapOf<Scene, Int>().apply {
        for (scene in Scene.entries) {
            val saved = runCatching { prefs.getInt(key(scene), 0) }.getOrDefault(0)
            put(scene, if (saved % StageEye.STEP_CM == 0) StageEye.clampTrim(saved) else 0)
        }
    }
    private var placement: StagePlacement? = null
    val origin get() = placement?.eye
    var calibrating by mutableStateOf(false)
    var failed by mutableStateOf(false)
        private set
    var move by mutableStateOf<StagePlacement?>(null)
        private set
    var manualChanges = 0
        private set

    fun trim(scene: Scene) = trims[scene] ?: 0

    fun bind(entry: StagePlacement?) {
        placement = entry
        failed = entry != null && !entry.tracked
        manualChanges = 0
        cancelAdjustment()
    }

    fun cancelAdjustment() {
        calibrating = false
        move = null
    }

    fun setTrim(scene: Scene, value: Int) {
        val base = placement ?: return
        if (base.scene != scene || calibrating || trim(scene) == StageEye.clampTrim(value)) return
        adjust(base.manual(value))
    }

    fun measured(scene: Scene, fresh: StageEye?) {
        val base = placement ?: return
        if (base.scene != scene || !calibrating) return
        failed = fresh == null
        Listening.log("view height calibration scene=$scene manual=true locked=${fresh!=null}")
        if (fresh != null) adjust(base.manual(0, fresh))
    }

    private fun adjust(next: StagePlacement) {
        val scene = next.scene
        if (trim(scene) != next.trimCm) {
            trims[scene] = next.trimCm
            prefs.edit().putInt(key(scene), next.trimCm).apply()
            Listening.log("view height trim scene=$scene cm=${next.trimCm}")
        }
        placement = next
        manualChanges++
        move = next
    }

    fun finish(command: StagePlacement) {
        if (move === command) move = null
    }
}

@Composable internal fun AdjustStageHeight(height: StageHeight, shown: Environment?, camera: AnchorEntity?) {
    val scene = shown?.kind ?: return
    val active = !Surround.backgrounded && !Surround.loading && !Surround.arriving &&
        Surround.actual == scene && Surround.destination == scene
    fun current() = !shown.closed && shown.root.valid && Surround.height === height &&
        !Surround.backgrounded && !Surround.loading && !Surround.arriving &&
        Surround.actual == scene && Surround.destination == scene && Surround.exitGate?.closing != true

    // No passive re-sampling when the dock mounts, tracking recovers or the
    // existing stage resumes. This effect is armed only by Recalibrate.
    if (active && height.calibrating) LaunchedEffect(shown) {
        try {
            if (!current()) return@LaunchedEffect
            val fresh = measureEye(camera, height.origin?.yaw ?: 0f)
            if (current()) height.measured(scene, fresh)
        } finally {
            height.calibrating = false
        }
    }

    // A bound entry has no pending command, even when tracking timed out.
    // Never derive a second target from a default pose or from recomposition.
    val command = height.move ?: return
    if (!active || command.scene != scene) return
    LaunchedEffect(shown, command) {
        try {
            if (!current()) return@LaunchedEffect
            val start = shown.root.pose.position
            val target = command.rootY
            val distance = abs(target - start.y)
            if (distance < .0001f) return@LaunchedEffect
            val ms = (distance * 1300f).roundToInt().coerceIn(180, 950)
            Animatable(start.y).animateTo(target, tween(ms)) {
                if (current() && height.move === command) shown.root.pose.position = Vector3(start.x, value, start.z)
            }
            if (current() && height.move === command) {
                Listening.log("view height applied scene=$scene trim=${command.trimCm} rootY=$target")
            }
        } finally {
            height.finish(command)
        }
    }
}

@Composable internal fun HeightControls(height: StageHeight, scene: Scene) {
    val value = height.trim(scene)
    val enabled = !height.calibrating
    val label = when {
        !enabled -> wording("正在校准", "正在校準", "Calibrating")
        height.failed -> wording("未测到眼高，可手调", "未測到眼高，可手調", "Tracking unavailable")
        else -> wording("视角高度", "視角高度", "Eye height")
    }
    Row(Modifier.height(80.dp).slab(40).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Label(label, 20, Pearl, modifier = Modifier.padding(horizontal = 10.dp), maxScale = 1.12f)
        val down = wording("降低", "降低", "Lower")
        val up = wording("升高", "升高", "Raise")
        Action("$down 5 cm", text = down, enabled = enabled && value > -StageEye.LIMIT_CM, bg = Frost) {
            height.setTrim(scene, value - StageEye.STEP_CM)
        }
        Box(Modifier.width(114.dp), contentAlignment = Alignment.Center) {
            Label((if (value > 0) "+" else "") + "$value cm", 22, Peach, true, maxScale = 1.12f)
        }
        Action("$up 5 cm", text = up, enabled = enabled && value < StageEye.LIMIT_CM, bg = Frost) {
            height.setTrim(scene, value + StageEye.STEP_CM)
        }
        Spacer(Modifier.width(12.dp))
        val reset = wording("归零", "歸零", "Reset")
        Action(reset, text = reset, enabled = enabled && value != 0) { height.setTrim(scene, 0) }
        Spacer(Modifier.width(8.dp))
        val calibrate = wording("重新校准", "重新校準", "Recalibrate")
        Action(calibrate, text = calibrate, enabled = enabled, solid = true) { height.calibrating = true }
    }
}
