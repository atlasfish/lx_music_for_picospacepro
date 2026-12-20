package cn.toside.music.mobile.xr

import android.content.Context
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/** The three copies of lanes.glb meet end to end. All move as one rigid tunnel. */
internal class HyperFlight(ctx: Context) : SpatialModels(ctx) {
    private val glints = StarGlints(ctx)
    private val tunnel = group()
    private val lanes = tunnel.pose
    private lateinit var stars: TransformComponent
    private lateinit var rings: Array<TransformComponent>
    private var offset = 0f
    private var travel = 0f
    private var elapsed = 0.0
    private var lastRadius = 0f

    suspend fun build() {
        model("nebula")
        val sky = model("stars")
        stars = sky.pose
        glints.build()
        sky.addChild(glints.root)
        val section = model("lanes",tunnel)
        tunnel.addChild(checkNotNull(section.clone()).place(0f,0f,-52f))
        tunnel.addChild(checkNotNull(section.clone()).place(0f,0f,52f))
        val wave = model("wave")
        rings = Array(8) { i ->
            val entity = if (i==0) wave else checkNotNull(wave.clone()).also { root.addChild(it) }
            entity.pose
        }
    }

    fun advance(dt: Float, rhythm: RhythmDrive) {
        elapsed += dt
        val step = dt*(1.82f+1.13f*rhythm.swell+.81f*rhythm.low+.94f*rhythm.hit)
        // The discarded and newly exposed regions both lie beyond the 48 m sky.
        offset += step
        if (offset >= 26f) offset -= 52f
        lanes.position = Vector3(0f,0f,offset)
        lanes.eulerAngles = EulerAngles(0f,0f,(elapsed*2.7%360).toFloat())
        val radius = 1f+.062f*rhythm.low+.067f*rhythm.hit
        if (radius != lastRadius) {
            lanes.scaleVector = Vector3(radius,radius,1f)
            lastRadius = radius
        }
        stars.eulerAngles = EulerAngles(0f,0f,(elapsed*.65%360).toFloat())
        glints.show(rhythm.high)
        val span = 45.6f
        val spacing = span/rings.size
        travel = (travel+step)%span
        val pulse = (elapsed*1.7%(2*Math.PI)).toFloat()
        val turn = (elapsed*6%360).toFloat()
        val stretch = .89f+.32f*rhythm.mid
        for (i in rings.indices) {
            val depth = (i*spacing+travel)%span
            val crest = max(0f,1f-abs(depth/30f-rhythm.front)*4f)*rhythm.crest
            // Flare the distant end of the tunnel to separate the contours
            // around the caption. The listener still crosses the same aperture.
            val ahead = max(0f,27f-depth)
            val flare = .48f*ahead*ahead/(100f+ahead*ahead)
            val scale = .87f+flare+.15f*sin(depth*.51f-pulse)+.22f*rhythm.low+.19f*crest
            // Keep near-field speed and beat timing. Beyond the listener, ease
            // the distant rings through the opaque dome before recycling them.
            val edge = when {
                depth < 10f -> (depth-10f)*.1f
                depth > 35.6f -> (depth-35.6f)*.1f
                else -> 0f
            }
            val ring = rings[i]
            ring.position = Vector3(0f,0f,depth-27f+.63f*crest+36f*edge*edge*edge)
            ring.eulerAngles = EulerAngles(0f,0f,depth*4f+turn)
            ring.scaleVector = Vector3(scale,scale*stretch,1f)
        }
    }

    override fun close() {
        glints.close()
        super.close()
    }
}
