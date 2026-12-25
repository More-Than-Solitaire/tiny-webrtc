package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoTrack
import org.morethansolitaire.tinywebrtc.VideoView
import platform.UIKit.UIView
import platform.UIKit.UIWindow
import platform.WebKit.WKWebView
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration.Companion.seconds

/** [Loopback] in iOS's web view, for Swift */
fun iosLoopback(): Loopback = Loopback(TinyWebRtc())

/** [UpstreamTests] in iOS's web view, for Swift */
fun iosUpstreamTests(): UpstreamTests = UpstreamTests(TinyWebRtc())

/** [UpstreamChannelTests] in iOS's web view, for Swift */
fun iosUpstreamChannelTests(): UpstreamChannelTests = UpstreamChannelTests(TinyWebRtc())

/** [TrickleTests] in iOS's web view, for Swift */
fun iosTrickleTests(): TrickleTests = TrickleTests(TinyWebRtc())

/** [UpstreamTrickleTests] in iOS's web view, for Swift */
fun iosUpstreamTrickleTests(): UpstreamTrickleTests = UpstreamTrickleTests(TinyWebRtc())

/** [RenegotiationTests] in iOS's web view, for Swift */
fun iosRenegotiationTests(): RenegotiationTests = RenegotiationTests(TinyWebRtc(), ::PosixNetwork)

/** [UpstreamRenegotiationTests] in iOS's web view, for Swift */
fun iosUpstreamRenegotiationTests(): UpstreamRenegotiationTests = UpstreamRenegotiationTests(TinyWebRtc(), ::PosixNetwork)

/** [UpstreamNetworkTests] in iOS's web view, for Swift */
fun iosUpstreamNetworkTests(): UpstreamNetworkTests = UpstreamNetworkTests(TinyWebRtc(), newNetwork = ::PosixNetwork)

/** [UpstreamSignalingTests] in iOS's web view, for Swift */
fun iosUpstreamSignalingTests(): UpstreamSignalingTests = UpstreamSignalingTests(TinyWebRtc())

/** [UpstreamClosingTests] in iOS's web view, for Swift */
fun iosUpstreamClosingTests(): UpstreamClosingTests = UpstreamClosingTests(TinyWebRtc())

/** [ReceiveAudioTests] in iOS's web view, for Swift */
fun iosReceiveAudioTests(): ReceiveAudioTests = ReceiveAudioTests(TinyWebRtc())

/** [SendVideoTests] in iOS's web view, for Swift */
fun iosSendVideoTests(): SendVideoTests = SendVideoTests(TinyWebRtc())

/** [SendAudioTests] in iOS's web view, for Swift */
fun iosSendAudioTests(): SendAudioTests = SendAudioTests(TinyWebRtc())

/** [PageTests] in iOS's web view, for Swift */
fun iosPageTests(): PageTests = PageTests(TinyWebRtc())

/** [NoChannelTests] with the library under test; a web view that closes often doesn't tell the other one here (see ROADMAP.md) */
fun iosNoChannelTests(): NoChannelTests = NoChannelTests(TinyWebRtc(), ::PosixNetwork, noticeLate = true)

/** [SendPicturesTests] with the library under test */
fun iosSendPicturesTests(): SendPicturesTests = SendPicturesTests(TinyWebRtc())

/** [UpstreamMediaTests] with the library under test */
fun iosUpstreamMediaTests(): UpstreamMediaTests = UpstreamMediaTests(TinyWebRtc(), leavesQuietly = true)

/** [SendSoundTests] with the library under test */
fun iosSendSoundTests(): SendSoundTests = SendSoundTests(TinyWebRtc())

/** [GroupTests] with the library under test */
fun iosGroupTests(): GroupTests = GroupTests(TinyWebRtc())

/** The places in [window] whose frames are [frames], where [look] says what's to be seen in the one with this index */
@OptIn(ExperimentalForeignApi::class)
fun iosStage(window: UIWindow, frames: List<UIView>, look: (Int) -> String): Stage = object : Stage {
    override suspend fun show(track: VideoTrack, index: Int) = withContext(Dispatchers.Main) {
        val place = frames[index]
        val view = place.subviews.firstOrNull() as? VideoView ?: VideoView().also { place.addSubview(it) }
        view.setFrame(place.bounds)
        view.track = track
        if (place.superview == null) window.addSubview(place)
    }

    override suspend fun seen(index: Int): String = withContext(Dispatchers.Main) { look(index) }
}

/** The page in [web], which has to be in a window, for Swift */
fun iosWebPage(web: WKWebView): WebPage = object : WebPage {
    override suspend fun run(script: String): String = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { result ->
            web.evaluateJavaScript(script) { value, error ->
                if (error == null) result.resume(value.toString()) else result.resumeWithException(Exception(error.toString()))
            }
        }
    }
}

/** [NegotiatedTests] in iOS's web view, for Swift */
fun iosNegotiatedTests(): NegotiatedTests = NegotiatedTests(TinyWebRtc())

/** [UpstreamNegotiatedTests] in iOS's web view, for Swift */
fun iosUpstreamNegotiatedTests(): UpstreamNegotiatedTests = UpstreamNegotiatedTests(TinyWebRtc())

/** [UpstreamStatsTests] in iOS's web view, for Swift */
fun iosUpstreamStatsTests(): UpstreamStatsTests = UpstreamStatsTests(TinyWebRtc())

/** A connection to a web page that uses WebRTC itself, in steps Swift can call. Each throws if it fails or takes a minute. */
class BrowserPeer {
    /** The connection to the page */
    private val peer = TinyWebRtc().connect(PeerConfig(channel = ChannelConfig(label = "browser")))

    /** The offer for the page */
    @Throws(Exception::class)
    suspend fun offer(): String = withTimeout(60.seconds) { peer.createOffer() }

    /** Takes the page's [answer], and returns once the channel is open */
    @Throws(Exception::class)
    suspend fun open(answer: String) = withTimeout(60.seconds) {
        peer.acceptAnswer(answer)
        val state = peer.state.first { it != PeerConnectionState.CONNECTING }
        check(state == PeerConnectionState.OPEN) { "It didn't open: ${peer.failure}" }
    }

    /** Sends [text], and returns the text the page answers with */
    @Throws(Exception::class)
    suspend fun ask(text: String): String = withTimeout(60.seconds) {
        check(peer.send(text)) { "Not sent" }
        (peer.incoming.first() as Message.Text).text
    }

    /** Returns once the page has closed the channel */
    @Throws(Exception::class)
    suspend fun waitUntilClosed() {
        withTimeout(60.seconds) { peer.state.first { it == PeerConnectionState.CLOSED } }
    }

    /** Closes the connection */
    fun close() = peer.close()
}
