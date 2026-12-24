package org.morethansolitaire.tinywebrtc.loopback

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.flow.first
import org.morethansolitaire.tinywebrtc.Media
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.VideoTrack
import org.morethansolitaire.tinywebrtc.VideoView
import org.morethansolitaire.tinywebrtc.compose.Video
import platform.UIKit.UIView
import platform.UIKit.UIViewController
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi

/** A connection that [wants] the video of a web page or not, in steps Swift can call. Each throws if it fails or takes a minute. */
class VideoPeer(wants: Boolean) {
    /** The connection to the page */
    private val peer = TinyWebRtc().connect(PeerConfig(video = if (wants) Media.RECEIVE else Media.NONE))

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
