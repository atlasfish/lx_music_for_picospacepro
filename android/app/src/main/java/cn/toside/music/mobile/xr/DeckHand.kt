package cn.toside.music.mobile.xr

import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.hand.HandJoint
import com.pico.spatial.tracking.hand.HandPose
import com.pico.spatial.tracking.hand.HandTrackingProvider

/** Optional hand confirmation, only for the duration of a sleeve drag. Never
 * requests access or switches the app into full space to obtain hand data. */
internal class DeckHand {
    private var stream: HandTrackingProvider? = null
    private val grip = DeckGrip()
    val observed get() = grip.observed
    val opened get() = grip.opened

    fun begin() {
        end()
        runCatching {
            val hands = HandTrackingProvider()
            val support = hands.supportState
            Listening.log("deck hand support=$support")
            if (support == DataProvider.SupportState.SUPPORTED) {
                stream = hands
                hands.start()
            }
        }.onFailure { end() }
    }

    private fun separation(hand: HandPose?): Float? {
        hand ?: return null
        val thumb = hand[HandJoint.Index.THUMB_TIP]?.position ?: return null
        val index = hand[HandJoint.Index.INDEX_TIP]?.position ?: return null
        return (thumb-index).length()
    }

    fun sample() {
        val provider = stream ?: return
        runCatching {
            val data = provider.latestData
            grip.sample(separation(data?.left),separation(data?.right))
        }.onFailure {
            // Keep any established pinch binding invalid until this drag ends.
            grip.sample(null,null)
            stopStream()
        }
    }

    private fun stopStream() {
        val provider = stream ?: return
        stream = null
        runCatching { provider.stop() }
    }

    fun end() {
        stopStream()
        grip.reset()
    }
}
