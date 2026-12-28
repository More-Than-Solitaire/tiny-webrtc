package org.morethansolitaire.tinywebrtc.loopback

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoConfig
import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.VideoTrack
import org.morethansolitaire.tinywebrtc.VideoView
import org.morethansolitaire.tinywebrtc.compose.Video
import org.morethansolitaire.tinywebrtc.frames
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreImage.CIContext
import platform.CoreImage.CIImage
import platform.CoreImage.kCIFormatRGBA8
import platform.UIKit.UIView
import platform.UIKit.UIViewController
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

/** A connection that [wants] the video of a web page or not, in steps Swift can call. Each throws if it fails or takes a minute. */
class VideoPeer(wants: Boolean) {
    /** The connection to the page */
    private val peer = TinyWebRtc().connect(PeerConfig(video = VideoConfig().takeIf { wants }))

    /** Whether there's a video, with pictures or without */
    val hasVideo: Boolean get() = peer.remoteVideo.value != null

    /** Whether the connection is open */
    val isOpen: Boolean get() = peer.state.value == PeerConnectionState.OPEN

    /** The answer to the page's [offer] */
    @Throws(Exception::class)
    suspend fun answer(offer: String): String = within("the answer") { peer.acceptOffer(offer) }

    /** The offer for the page */
    @Throws(Exception::class)
    suspend fun offer(): String = within("the offer") { peer.createOffer() }

    /** Takes the page's [answer] */
    @Throws(Exception::class)
    suspend fun accept(answer: String) = within("the answer to be taken") { peer.acceptAnswer(answer) }

    /** The next text of the page */
    @Throws(Exception::class)
    suspend fun text(): String = peer.nextText()

    /** The width and height of the video, such as `640 480`, once there are pictures */
    @Throws(Exception::class)
    suspend fun size(): String = within("pictures") { track().size.first { it != null }!! }.let { "${it.width} ${it.height}" }

    /** Returns once there are no more pictures */
    @Throws(Exception::class)
    suspend fun waitUntilStopped() {
        within("the pictures to stop") { track().size.first { it == null } }
    }

    /** Returns once there's no video */
    @Throws(Exception::class)
    suspend fun waitUntilGone() {
        within("the video to end") { peer.remoteVideo.first { it == null } }
    }

    /** A new view that shows the video, once there is one */
    @Throws(Exception::class)
    suspend fun view(): UIView {
        val track = track()
        return VideoView().also { it.track = track }
    }

    /**
     * The next [count] pictures of the video, such as `160x120 rgbw raw` with the colors at the corners, and whether it has the pixels as they were decoded; or fewer, if the video ends
     * first. [onPicture] is called with each.
     */
    @Throws(Exception::class)
    suspend fun pictures(count: Int, onPicture: (String) -> Unit): List<String> {
        val track = track()
        val context = CIContext()
        return within("$count pictures", 90.seconds) { track.frames.map { look(it, context).also(onPicture) }.take(count).toList() }
    }

    /** How many pictures a second the video has, for [count] of them, which aren't looked at, as that takes the simulator a third of a second each */
    @Throws(Exception::class)
    suspend fun rate(count: Int): Double {
        var from = TimeSource.Monotonic.markNow()
        var number = 0
        within("$count pictures", 90.seconds) {
            track().frames.take(count + 1).collect {
                if (number++ ==
                    0
                ) {
                    from = TimeSource.Monotonic.markNow()
                }
            }
        }
        return count / from.elapsedNow().toDouble(DurationUnit.SECONDS)
    }

    /** A controller that shows the video with Compose, once there is one */
    fun compose(): UIViewController = ComposeUIViewController(configure = { enforceStrictPlistSanityCheck = false }) {
        val track by peer.remoteVideo.collectAsState()
        Video(track, Modifier.fillMaxSize())
    }

    /** Has [view], which [view] returned, fill all of itself */
    fun fill(view: UIView) {
        (view as VideoView).scale = VideoScale.FILL
    }

    /** Has [view], which [view] returned, show nothing */
    fun clear(view: UIView) {
        (view as VideoView).track = null
    }

    /** Frees what nothing in Kotlin holds any more, which would happen by itself later */
    @OptIn(NativeRuntimeApi::class)
    fun collectGarbage() = GC.collect()

    /** Closes the connection */
    fun close() = peer.close()

    /** The video, once there is one */
    private suspend fun track(): VideoTrack = within("the video") { peer.remoteVideo.first { it != null }!! }
}

/** What [image] is, drawn by [context]: its size, the colors at its corners, `-` for black, and whether it has the pixels as they were decoded, such as `160x120 rgbw raw` */
@OptIn(ExperimentalForeignApi::class)
internal fun look(image: CIImage, context: CIContext): String {
    val (width, height) = image.extent.useContents { size.width.toInt() to size.height.toInt() }
    val pixels = ByteArray(width * height * 4)
    pixels.usePinned {
        context.render(image, it.addressOf(0), (width * 4).convert(), image.extent, kCIFormatRGBA8, CGColorSpaceCreateDeviceRGB())
    }
    val corners = listOf(.2 to .25, .8 to .25, .2 to .75, .8 to .75).joinToString("") { (x, y) ->
        val at = ((height * y).toInt() * width + (width * x).toInt()) * 4
        val (r, g, b) = List(3) { pixels[at + it].toInt() and 255 > 150 }
        when {
            r && g && b -> "w"
            r && !g && !b -> "r"
            !r && g && !b -> "g"
            !r && !g && b -> "b"
            r || g || b -> "?"
            else -> "-"
        }
    }
    return "${width}x$height $corners ${if (image.pixelBuffer == null) "jpeg" else "raw"}"
}
