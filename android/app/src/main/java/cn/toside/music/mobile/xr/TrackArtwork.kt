package cn.toside.music.mobile.xr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.util.Log
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.pico.spatial.ui.design.stereoImage.StereoImage
import com.pico.spatial.ui.design.stereoImage.TextureLayout
import kotlinx.coroutines.*

internal data class DetailArtBounds(val owner: String, val left: Float, val top: Float,
                                    val width: Float, val height: Float)

// The React panel occupies exactly the top 666 dp of the window. Keep the
// playback dock outside its coordinate system, including at large text sizes.
@Composable internal fun DetailStereoArt(bounds: DetailArtBounds) {
    val p = Listening.player
    val w = SpatialEntry.WINDOW_WIDTH.dp
    val h = 666.dp
    val placement = remember(bounds) { Modifier.offset(w*bounds.left,h*bounds.top).lift(20) }
    StereoArtwork(p.id,p.cover,w*bounds.width,h*bounds.height,placement,bounds.owner)
}

private data class ArtKey(val id: String, val uri: String, val style: CoverStyle)
private class RenderedCover(val key: ArtKey, val source: Bitmap, val tone: Int, val pair: Bitmap)
// The Now and Details surfaces never display different tracks. Retain only
// the latest raw and display pairs (~4 MiB), without writing album art to disk.
private var lastCover: RenderedCover? = null
internal fun clearStereoArtwork() { lastCover = null }

@Composable internal fun StereoArtwork(id: String, uri: String, width: Dp, height: Dp,
    modifier: Modifier, detailOwner: String? = null, flat: @Composable () -> Unit = {}) {
    if (id.isEmpty() || uri.isBlank()) {
        flat()
        return
    }
    val context = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    val art = ArtKey(id, uri, CoverExperiment.style)
    val tone = CoverExperiment.tone
    key(art,tone) {
        var pair by remember { mutableStateOf(lastCover?.takeIf { it.key == art && it.tone == tone }?.pair) }
        LaunchedEffect(owner) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                if (pair != null) return@repeatOnLifecycle
                // Skip transient tracks when the listener steps through a queue.
                delay(220)
                try {
                    val raw = lastCover?.takeIf { it.key == art }?.source ?: run {
                        val source = loadArt(context, uri) ?: return@repeatOnLifecycle
                        convertCover(context, source, art.style) ?: return@repeatOnLifecycle
                    }
                    val result = withContext(Dispatchers.Default) { roundEyeCorners(raw,tone) }
                    ensureActive()
                    lastCover = RenderedCover(art, raw, tone, result)
                    pair = result
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    Log.w("LXMono", "Keeping flat track artwork: ${error.javaClass.simpleName}")
                }
            }
        }
        val bitmap = pair
        if (bitmap == null) flat() else {
            StereoSurface(bitmap,width,height,modifier)
            DisposableEffect(detailOwner,id) {
                if (detailOwner != null) Listening.send("detailStereo",id,detailOwner)
                Log.i("LXMono","Stereo surface mounted detail=${detailOwner != null} size=${width.value}x${height.value} tone=$tone")
                onDispose {
                    if (detailOwner != null) Listening.send("detailStereo","",detailOwner)
                    Log.i("LXMono","Stereo surface removed")
                }
            }
        }
    }
}

// Keep the complete SBS buffer. A device-space crop at the local origin can
// discard a band when the player places the artwork below the window header.
internal fun roundEyeCorners(pair: Bitmap, tone: Int = 0): Bitmap {
    val eye = pair.width / 2f
    val height = pair.height.toFloat()
    val radius = height * .07f
    val out = Bitmap.createBitmap(pair.width,pair.height,Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = BitmapShader(pair,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP)
    }
    val canvas = Canvas(out)
    canvas.drawRoundRect(0f,0f,eye,height,radius,radius,paint)
    canvas.drawRoundRect(eye,0f,2f*eye,height,radius,radius,paint)
    applyPanelTone(out,tone)
    return out
}

@Composable private fun StereoSurface(bitmap: Bitmap, width: Dp, height: Dp, modifier: Modifier) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    StereoImage(image,TextureLayout.SideBySide,modifier.size(width,height))
}

private suspend fun loadArt(context: Context, uri: String): Bitmap? = withTimeoutOrNull(8000) {
    withContext(Dispatchers.IO) {
        val request = ImageRequest.Builder(context).data(uri).size(512,512)
            .allowHardware(false).build()
        val result = context.imageLoader.execute(request) as? SuccessResult
        val bitmap = (result?.drawable as? BitmapDrawable)?.bitmap ?: return@withContext null
        val side = minOf(bitmap.width,bitmap.height)
        Bitmap.createBitmap(bitmap,(bitmap.width-side)/2,(bitmap.height-side)/2,side,side)
    }
}

private suspend fun convertCover(context: Context, source: Bitmap, style: CoverStyle): Bitmap? {
    if (style == CoverStyle.PICO) {
        try {
            picoPair(context, source)?.let {
                Log.i("LXMono", "Track artwork ready: PICO")
                return it
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            Log.w("LXMono", "System artwork unavailable: ${error.javaClass.simpleName}")
        }
    }
    currentCoroutineContext().ensureActive()
    return localCoverPair(context, source, style != CoverStyle.SOFT)
}
