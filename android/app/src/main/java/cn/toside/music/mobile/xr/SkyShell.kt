package cn.toside.music.mobile.xr

import android.content.Context
import android.graphics.BitmapFactory
import android.os.SystemClock
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Geometry and JPEG decoding can run off the render thread. Ownership of the
 * GPU texture remains in the stage that uses it. No persistent 4K bitmap cache. */
internal object SkyShell {
    private const val cols = 96
    private const val reflectionRows = 32
    const val reflectedVertices = (cols+1)*reflectionRows
    suspend fun read(ctx: Context, water: Boolean) = withContext(Dispatchers.IO) {
        val start = SystemClock.elapsedRealtime()
        val name = if (water) "blue" else "sunset"
        val pixels = checkNotNull(ctx.assets.open("space/$name.jpg").use { BitmapFactory.decodeStream(it) })
        val shape = if (water) mirror else coast
        Listening.log("sky $name decode ms=${SystemClock.elapsedRealtime()-start}")
        shape to pixels
    }

    private val coast by lazy { sphere(false) }
    private val mirror by lazy { sphere(true) }

    private fun sphere(water: Boolean): MeshModel {
        val positions = mutableListOf<Vector3>()
        val normals = mutableListOf<Vector3>()
        val uv = mutableListOf<Vector2>()
        val colors = mutableListOf<Color4>()
        val faces = mutableListOf<Int>()
        val lower=if(water) reflectionRows else 24
        val rows = lower+24
        val front = if (water) .682 else .877
        val white = linearColor(0xffffff)
        val horizon=linearColor(0xffdfbc)
        val twilight=linearColor(0xc2aacc)
        val reflection = linearColor(0xd6eafa)
        val level = if(water) WaveField.WATER_LEVEL else -1.07f
        for (j in 0..rows) {
            val v = if(j<lower) j.toDouble()/(2*lower) else .5+(j-lower)/48.0
            val latitude = (v-.5)*PI
            val mirrored = water && v < .5
            for (i in 0..cols) {
                val u = i.toDouble() / cols
                val azimuth = ((if (i==cols) 0.0 else u)-front)*PI*2
                val x = (sin(azimuth)*cos(latitude)).toFloat()
                val y = sin(latitude).toFloat()
                val z = (-cos(azimuth)*cos(latitude)).toFloat()
                positions.add(Vector3(48*x,48*y+level,48*z))
                normals.add(Vector3(-x,-y,-z))
                // Match the horizon and the nadir exactly. A non-periodic
                // offset here pinches the reflected clouds below the listener.
                val t = if (mirrored) 1.0-v else v
                uv.add(Vector2(u.toFloat(),t.toFloat().coerceIn(.5f/2048f,1f-.5f/2048f)))
                colors.add(when {
                    water -> if(mirrored) reflection else white
                    y>=0 -> {
                        val f=(y*2.4f).coerceAtMost(1f)
                        Color4(1f-(1-twilight.red)*f,horizon.green*(1-f)+twilight.green*f,
                            horizon.blue*(1-f)+twilight.blue*f,1f)
                    }
                    else -> Color4((1f+y*3.1f).coerceAtLeast(.39f),.82f,.96f,1f)
                })
                if (i == cols || j == rows) continue
                val a = j*(cols+1)+i
                val b = a+cols+1
                faces.add(a); faces.add(a+1); faces.add(b)
                faces.add(b); faces.add(a+1); faces.add(b+1)
            }
        }
        return MeshModel(positions=positions, triangleIndices=faces,normals=normals,uv0=uv,colors=colors)
    }
}
