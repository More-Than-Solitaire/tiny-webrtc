package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoTrack
import org.morethansolitaire.tinywebrtc.VideoView
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import org.morethansolitaire.tinywebrtc.engine.mainThread
import org.morethansolitaire.tinywebrtc.engine.newEngine
import platform.UIKit.UIApplication
import platform.UIKit.UIView
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.WebKit.WKWebView
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration.Companion.seconds

/** [Loopback] in iOS's web view, for Swift */
fun iosLoopback(): Loopback = Loopback(TinyWebRtc())

/** [EngineTests] in iOS's web view, for Swift */
@OptIn(EngineApi::class)
fun iosEngineTests(): EngineTests = EngineTests { RtcEngine(it) }

/** The same with an engine that encrypts, which doesn't let apps do that on iOS yet, and with WebKit alone, which holds nothing back */
@OptIn(EngineApi::class)
fun iosSealingEngineTests(): EngineTests =
    EngineTests("window.RTCPeerConnection = UnguardedConnection", MISORDERED) { newEngine(it, mainThread(), null, BESIDE_OTHERS) }

/** The same, where only the first page of each two, which plays, goes on beside others, or none does if not [isFirst] */
@OptIn(EngineApi::class)
fun iosBesideTests(isFirst: Boolean): EngineTests {
    var count = 0
    return EngineTests("window.RTCPeerConnection = UnguardedConnection", MISORDERED) {
        newEngine(it, mainThread(), null, if (isFirst && count++ % 2 == 0) BESIDE_OTHERS else "")
    }
}

/** Has a page play while others of the app do, as both sides are in it here; otherwise iOS stops the sound of the first */
private const val BESIDE_OTHERS = "if (navigator.audioSession) navigator.audioSession.type = 'ambient';"

/** Has lines go through what decrypts before WebRTC has them, and has new ones of this side's offer receive at once */
private const val MISORDERED = """
    PlainConnection.prototype.guardAll = function () {
      return Promise.all([].concat(...this.getTransceivers().filter((t) => !isEnded(t)).map((t) => {
        if (!this.guarded.has(t.sender)) limitCodecs(t);
        return [this.through(t.sender, true), this.through(t.receiver, false)];
      })));
    };
    PlainConnection.prototype.setLocalDescription = function (it) {
      const set = () => UnguardedConnection.prototype.setLocalDescription.call(this, it);
      return this.guarded ? this.between(set) : set();
    };
"""

/** Checks that apps get told that */
@OptIn(EngineApi::class)
fun iosEngineRefusesToEncrypt() {
    val engine = RtcEngine(object : RtcEngine.Events {})
    try {
        check(runCatching { engine.connect(encrypts = true) }.exceptionOrNull() is UnsupportedOperationException) { "It doesn't refuse" }
    } finally {
        engine.close()
    }
}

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

/** [ClosingTests] in iOS's web view, for Swift */
fun iosClosingTests(): ClosingTests = ClosingTests(TinyWebRtc(), ::PosixNetwork)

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

/** [SendPicturesTests.leavesNoPictureBehindOnABadNetwork] with a network of iOS's sockets */
@Throws(Exception::class)
suspend fun iosLeavesNoPictureBehindOnABadNetwork(page: WebPage) =
    iosSendPicturesTests().leavesNoPictureBehindOnABadNetwork(page, ::PosixNetwork)

/** [SendPicturesTests.leavesNobodyBehind] in an app that stays on the screen */
@Throws(Exception::class)
suspend fun iosLeavesNobodyBehind(page: WebPage) = iosSendPicturesTests().leavesNobodyBehind(page, leave = null)

/** [CodecTests] with the library under test */
fun iosCodecTests(): CodecTests = CodecTests(TinyWebRtc(), bothPlay = false)

/** [UpstreamMediaTests] with the library under test */
fun iosUpstreamMediaTests(): UpstreamMediaTests = UpstreamMediaTests(TinyWebRtc(), leavesQuietly = true)

/** [SamplesTests] with the library under test */
fun iosSamplesTests(): SamplesTests = SamplesTests(TinyWebRtc())

/** [SendSoundTests] with the library under test */
fun iosSendSoundTests(): SendSoundTests = SendSoundTests(TinyWebRtc(), ::PosixNetwork, ::soundOfPages)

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

/**
 * What the sound of each page on screen does, also of those of connections that are closing: iOS lets only one of them play at a time. A page that plays
 * doesn't stop what another one gets through Web Audio, though.
 */
private suspend fun soundOfPages(): String = withContext(Dispatchers.Main) {
    val windows = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>().flatMap {
        it.windows.filterIsInstance<UIWindow>()
    }
    windows.flatMap { it.subviews.filterIsInstance<WKWebView>() }.map { web ->
        // one that hangs doesn't say
        withTimeoutOrNull(3.seconds) { runCatching { iosWebPage(web).run(SOUND) }.getOrElse { it.message } } ?: "hangs"
    }.joinToString("; ", prefix = "The pages: ")
}

/** Says what a page's sound does, be it a test's or a connection's, and leaves out what it doesn't have */
private const val SOUND =
    """
    (() => {
      var all = {
        context: () => context.state,
        listens: () => !muted.paused,
        sends: () => player && player.state,
        voices: () => Array.from(voices.values()).map((it) => (it.audio.paused ? 'paused' : 'playing')).join(' '),
        link: () => pc.connectionState,
        closing: () => ending,
      };
      return Object.keys(all).map((name) => { try { return name + ' ' + all[name](); } catch (e) { return ''; } }).filter((it) => it).join(', ');
    })()
    """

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

/** [EncryptionTests] with the library under test, which doesn't let apps encrypt on iOS yet */
fun iosEncryptionTests(): EncryptionTests = EncryptionTests(TinyWebRtc())

/** Checks that apps get told that */
@Throws(Exception::class)
suspend fun iosRefusesToEncrypt() = iosEncryptionTests().isRefused(TinyWebRtc())
