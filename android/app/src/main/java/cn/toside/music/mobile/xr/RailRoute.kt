package cn.toside.music.mobile.xr

import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import kotlin.math.abs
import kotlin.math.sin

/** The sun visibility table, overhead spans, roadbed and buildings use the
 * same 72 m coordinate. Each tile spans [-36,36]. At +/-108 m the entire
 * tile lies behind the 48 m sky, even looking directly along the train. */
internal class RailRoute {
    private lateinit var poses: Array<TransformComponent>
    private lateinit var trainPose: TransformComponent
    private lateinit var passing: Entity
    private var passingX = -120f
    private var visible = false
    private var previous = 0f
    private var cycle = 0

    suspend fun build(world: SpatialModels) {
        world.model("cape")
        val tiles = Array(3) { Entity().also { world.root.addChild(it) } }
        poses = Array(tiles.size) { tiles[it].pose }
        for (name in listOf("trackworks","catenary","trackside","seaside")) {
            val model = world.model(name, tiles[0])
            for (i in 1..2) tiles[i].addChild(checkNotNull(model.clone()))
        }
        // Preserve the imported Z-up conversion on the child.
        passing = Entity().also {
            it.enabled = false
            world.root.addChild(it)
        }
        trainPose = passing.pose
        world.model("kiha32", passing)
    }

    fun move(travel: Float, time: Float, dt: Float) {
        // Rotate tile identity at the 72 m wrap so only the distant tile
        // ever teleports. Derive motion from the lighting clock, never integrate twice.
        if (travel < previous) cycle = (cycle + 1) % 3
        previous = travel
        for (i in poses.indices) {
            var x = travel + 72f * ((i + cycle) % 3 - 1)
            if (x >= 108f) x -= 216f
            poses[i].position = Vector3(x, 0f, 0f)
        }
        passingX += 8.5f * dt
        if (passingX >= 58f) passingX -= 323f + 64f * sin(time * .1217f)
        val show = abs(passingX) < 58f
        if (show) trainPose.position = Vector3(passingX, -1.33f, -9.5f)
        if (visible != show) {
            passing.enabled = show
            visible = show
        }
    }
}
