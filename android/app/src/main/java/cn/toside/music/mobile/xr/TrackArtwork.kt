package cn.toside.music.mobile.xr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.util.Log
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    StereoArtwork(p.id, p.cover, Modifier.offset(w*bounds.left, h*bounds.top)
        .size(w*bounds.width, h*bounds.height).lift(14))
}

private data class ArtKey(val id: String, val uri: String, val style: CoverStyle)
private class RenderedCover(val key: ArtKey, val pair: Bitmap)
// The Now and Details surfaces never display different tracks. Retain only
// the latest pair (~2 MiB) on the UI thread, without writing album art to disk.
private var lastCover: RenderedCover? = null
internal fun clearStereoArtwork() { lastCover = null }

@Composable internal fun StereoArtwork(id: String, uri: String, modifier: Modifier) {
    if (id.isEmpty() || uri.isBlank()) return
    val context = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    val art = ArtKey(id, uri, CoverExperiment.style)
    key(art) {
        var pair by remember { mutableStateOf(lastCover?.takeIf { it.key == art }?.pair) }
        LaunchedEffect(owner) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                if (pair != null) return@repeatOnLifecycle
                // Skip transient tracks when the listener steps through a queue.
                delay(220)
                try {
                    val source = loadArt(context, uri) ?: return@repeatOnLifecycle
                    val result = convertCover(context, source, art.style) ?: return@repeatOnLifecycle
                    ensureActive()
                    lastCover = RenderedCover(art, result)
                    pair = result
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    Log.w("LXMono", "Keeping flat track artwork: ${error.javaClass.simpleName}")
                }
            }
        }
        pair?.let { bitmap ->
            val image = remember(bitmap) { bitmap.asImageBitmap() }
            StereoImage(image, TextureLayout.SideBySide, modifier.clip(RoundedCornerShape(28.dp)))
        }
    }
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
