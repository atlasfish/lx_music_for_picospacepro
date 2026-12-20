package cn.toside.music.mobile.xr

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Outline
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import cn.toside.music.mobile.MainActivity
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.*
import com.pico.spatial.ui.foundation.hover.disableSpatialHoverEffect
import com.pico.spatial.ui.platform.resize.ContainerResizeType
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import com.pico.spatial.ui.platform.containers.OpenStageResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private tailrec fun Context.home(): MainActivity = when (this) {
    is MainActivity -> this
    is ContextWrapper -> baseContext.home()
    else -> error("ListeningRoom requires MainActivity")
}

// The spatial plane and the Android surface can resize on different frames.
// Use the current playhead while those frames disagree. No offscreen full-size
// buffer, scaled text or empty flash. The RN host stays attached throughout.
private class PlayerWindow(initial: Boolean) {
    var compact by mutableStateOf(initial)
    var resizing by mutableStateOf(false)
    var measured by mutableStateOf(IntSize.Zero)
    private var redraw by mutableIntStateOf(0)
    val width get() = if (compact) MINI_WIDTH else SpatialEntry.WINDOW_WIDTH
    val height get() = if (compact) MINI_HEIGHT else SpatialEntry.WINDOW_HEIGHT

    // Observe only in draw, never invalidate layout or recreate the RN host.
    val presentation = Modifier.drawWithContent {
        redraw
        drawContent()
    }

    suspend fun present(view: View) {
        // A paused track may have no further updates after the compositor
        // replaces the old buffer. Submit the static plane again, then idle.
        for (wait in listOf(32L, 64L, 128L)) {
            delay(wait)
            redraw++
            view.postInvalidateOnAnimation()
        }
    }
}

@Composable private fun rememberPlayerWindow(target: Boolean): PlayerWindow {
    val window = remember { PlayerWindow(target) }
    val density = LocalDensity.current
    val view = LocalView.current
    LaunchedEffect(target, view) {
        if (window.compact != target) {
            window.resizing = true
            withFrameNanos { }
            window.compact = target
            val expected = with(density) { IntSize(window.width.dp.roundToPx(), window.height.dp.roundToPx()) }
            // Compose can report the requested bounds before Android resizes
            // the root view. Its dimensions are not observable Compose state.
            val root = view.rootView
            val matched = withTimeoutOrNull(320L) {
                while (window.measured != expected || root.width != expected.width || root.height != expected.height) {
                    withFrameNanos { }
                }
                true
            }
            // Continue if a later OS clamps the requested window dimensions.
            repeat(2) { withFrameNanos { } }
            Listening.log("room surface compact=$target matched=${matched == true} root=${root.width}x${root.height}")
        }
        if (window.resizing) {
            window.resizing = false
            window.present(view)
        }
    }
    return window
}

object SpatialEntry {
    // The home screen remains mounted when RNN expands the host for a detail
    // screen. Both sides need the same unexpanded viewport to keep scrollY.
    const val WINDOW_WIDTH = 1320
    const val WINDOW_HEIGHT = 800
    const val PANEL_INSET = 24
    const val PANEL_HEIGHT = 522
    const val PANEL_WIDTH = WINDOW_WIDTH - 2 * PANEL_INSET

    @JvmStatic fun expandPlayer() { Listening.compact = false }

    @JvmStatic fun install(application: Application) {
        RoomTheme.read(application)
        AudioOptions.read(application)
        CoverExperiment.read(application)
        application.launch {
            DefaultWindowContainer {
                PicoTheme {
                    val navigator = LocalSpatialNavigator.current
                    val scope = rememberCoroutineScope()
                    val canCompact = Listening.ready && !Listening.overlay && !Listening.sheetOpen &&
                        !Listening.deckOpen && !Listening.enterAfterDeck && !Surround.visible && !Surround.preparing
                    val window = rememberPlayerWindow(canCompact && Listening.compact)
                    val width = window.width
                    val height = window.height
                    ListeningRoom(Modifier.windowConstraints(width=width.dp,height=height.dp).onSizeChanged {
                        window.measured = it
                        Listening.log("room bounds compact=${window.compact} target=${width}x$height dp measured=${it.width}x${it.height} px")
                    }.then(window.presentation), canCompact, window.compact, window.resizing,
                        openDeck = { navigator.openWindowContainer(id = "Turntable", tag = "vinyl") },
                        openScene = {
                            if (Listening.deckOpen) navigator.closeWindowContainer("Turntable","vinyl")
                            if (!Surround.preparing && !Surround.visible) {
                                Surround.cancelOnEntry = false
                                Surround.preparing = true
                                scope.launch enterStage@{
                                    try {
                                        // Allow the first glint to render on the original surface.
                                        kotlinx.coroutines.delay(160)
                                        if (Surround.cancelOnEntry) {
                                            Surround.preparing=false
                                            Surround.cancelOnEntry=false
                                            return@enterStage
                                        }
                                        val result = navigator.openStage("ListeningStage",StageStyle.Mixed)
                                        if (result !is OpenStageResult.Allowed) {
                                            Surround.preparing=false
                                            Listening.showMessage(wording("暂时无法进入沉浸，请关闭其他沉浸应用后再试",
                                                "暫時無法進入沉浸，請關閉其他沉浸應用後再試",
                                                "Close other immersive apps before entering the scene"))
                                        }
                                    } catch (e: CancellationException) {
                                        Surround.preparing=false
                                        throw e
                                    } catch (e: Exception) {
                                        Surround.preparing=false
                                        Listening.showMessage(wording("未能打开沉浸场景","無法開啟沉浸場景","Couldn’t open this scene"))
                                    }
                                }
                            }
                        })
                }
            }
            WindowContainer(id="Turntable", form=Form.Volumetric,
                defaultSize=WindowContainerSize(width=1460.dp,height=1260.dp,depth=880.dp),
                resizeType=ContainerResizeType.ContentSize,worldScale=WorldScale.Fixed,
                enableMaterialBackground=false) {
                PicoTheme {
                    RecordVolume(Modifier.windowConstraints(width=1460.dp,height=1260.dp,depth=880.dp))
                }
            }
            Stage(id="ListeningStage",immersion=Immersion(default=100,min=0,max=100)) {
                PicoTheme { MusicStage() }
            }
        }
    }
}

@Composable
fun ReactPanel(modifier: Modifier, show: Boolean) {
    val surface = RoomTheme.colors.surface.toArgb()
    // AndroidView's native subtree can draw beyond a Compose clip on Spatial UI.
    // Keep the real outline in sync as the same RNN host expands for a modal.
    val full = !Listening.ready || Listening.overlay
    val radius = with(LocalDensity.current) { (if (full) 44.dp else 24.dp).toPx() }
    val outline = remember(radius) {
        object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
    }
    AndroidView(
        // RNN draws its own rounded press and focus states. Avoid adding a
        // rectangular spatial hover tint over an entire Android lyric row.
        modifier = modifier.disableSpatialHoverEffect(true),
        factory = { context -> context.home().navigationContent().also {
            (it.parent as? ViewGroup)?.removeView(it)
        } },
        // RNN needs a visible host for overlay and screen lifecycle callbacks.
        update = {
            if (it.outlineProvider !== outline) {
                it.outlineProvider = outline
                it.clipToOutline = true
            }
            it.setBackgroundColor(surface)
            it.alpha = if(show) 1f else 0f
            it.importantForAccessibility = if (show) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
    )
}
