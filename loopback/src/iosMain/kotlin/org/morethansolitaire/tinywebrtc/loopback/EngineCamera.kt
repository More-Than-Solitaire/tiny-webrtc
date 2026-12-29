package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import org.morethansolitaire.tinywebrtc.engine.RtcTrack
import org.morethansolitaire.tinywebrtc.engine.RtcVideoSource
import org.morethansolitaire.tinywebrtc.engine.frames
import platform.CoreImage.CIContext
import platform.UIKit.UIApplication
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.WebKit.WKMediaCaptureState
import platform.WebKit.WKWebView
import kotlin.time.Duration.Companion.seconds

/** The engine's cameras on iOS, in steps Swift can call */
@OptIn(EngineApi::class)
class EngineCamera {
    /** What looks at pictures */
    private val context = CIContext()

    /** It arrives at the other side, and limits reach the tracks it has already, and end again; then it's closed */
    @Throws(Exception::class)
    suspend fun isSentWithinItsLimits() = EngineTests { RtcEngine(it) }.withSource(object : RtcEngine.Events {}) { source, ours, theirs ->
        val ear = Ear()
        val start = source.begin(ear)
        ear.hears("open $start")
        ear.hears("frames $start")
        check(source.isFilming)
        ours.has("640x480")
        theirs.has("640x480")
        source.limit(320, 240, 15)
        ours.has("320x240")
        theirs.has("320x240")
        source.limit(0, 0, 0)
        ours.has("640x480")
        theirs.has("640x480")
        source.stop()
        check(!source.isFilming)
        ear.hears("closed")
    }

    /** The first source's camera is lost once the second one's opens, which goes on, and the first can have it again */
    @Throws(Exception::class)
    suspend fun endsWithTheSecondOne() = withEngine { engine ->
        val sources = List(2) { engine.source() }
        val tracks = sources.mapIndexed { n, it -> engine.video("camera $n", it) }
        val (one, two) = List(2) { Ear() }
        val first = sources[0].begin(one)
        one.hears("open $first")
        one.hears("frames $first")
        val second = sources[1].begin(two, isFront = false)
        one.hears("lost $first")
        two.hears("open $second")
        two.hears("frames $second")
        check(!sources[0].isFilming && sources[1].isFilming)
        tracks[1].has("640x480")
        val again = sources[0].begin(one)
        two.hears("lost $second")
        one.hears("open $again")
        tracks[0].has("640x480")
        tracks.forEach { it.release() }
        sources.forEach { it.stop() }
    }

    /** The one that iOS calls by the id opens, whatever side was asked for, and otherwise the one of that side */
    @Throws(Exception::class)
    suspend fun isTheOneOfThatName() = withEngine { engine ->
        val source = engine.source()
        val ear = Ear()

        suspend fun opens(id: String, isFront: Boolean): String {
            ear.hears("open ${source.begin(ear, isFront, id)}")
            return ask("Array.from(sources.values()).map((it) => it.live.label).join()")
        }
        val front = opens("", isFront = true)
        val back = opens("", isFront = false)
        check(front.isNotEmpty() && back.isNotEmpty() && front != back) { "Both sides open '$front' and '$back'" }
        opens(front, isFront = false).let { check(it == front) { "It opened '$it' instead of '$front'" } }
        opens("No such camera", isFront = false).let { check(it == back) { "It opened '$it' instead of '$back'" } }
        source.stop()
        ear.hears("closed")
    }

    /** The app hears when iOS pauses it, as it does while the app isn't on screen, and that it goes on, also for the other side */
    @Throws(Exception::class)
    suspend fun pausesAndGoesOn() = EngineTests { RtcEngine(it) }.withSource(object : RtcEngine.Events {}) { source, ours, theirs ->
        val ear = Ear()
        val start = source.begin(ear)
        ear.hears("open $start")
        ear.hears("frames $start")
        theirs.has("640x480")
        turn(WKMediaCaptureState.WKMediaCaptureStateMuted)
        ear.hears("paused $start")
        check(source.isFilming) { "It's off, though it's only paused" }
        turn(WKMediaCaptureState.WKMediaCaptureStateActive)
        ear.hears("goes on $start")
        ours.has("640x480")
        theirs.has("640x480")
    }

    /** What a camera told, in order */
    private class Ear : RtcVideoSource.CameraListener {
        /** All that nobody asked for yet */
        private val told = Channel<String>(Channel.UNLIMITED)

        /** Returns once [what] is told, and nothing else may be before it */
        suspend fun hears(what: String) {
            val next = within("'$what'") { told.receive() }
            check(next.startsWith(what)) { "It told '$next' instead of '$what'" }
        }

        override fun onOpen(start: Int) {
            told.trySend("open $start")
        }

        override fun onFrames(start: Int) {
            told.trySend("frames $start")
        }

        override fun onPaused(start: Int, isPaused: Boolean) {
            told.trySend("${if (isPaused) "paused" else "goes on"} $start")
        }

        override fun onRefused(start: Int, reason: String) {
            told.trySend("refused $start: $reason")
        }

        override fun onLost(start: Int, reason: String) {
            told.trySend("lost $start: $reason")
        }

        override fun onClosed() {
            told.trySend("closed")
        }
    }

    /** Does [block] with an engine without a connection */
    private suspend fun withEngine(block: suspend (RtcEngine) -> Unit) {
        val engine = RtcEngine(object : RtcEngine.Events {})
        try {
            block(engine)
        } finally {
            engine.close()
        }
    }

    /** Opens a camera of 640 by 480 */
    private fun RtcVideoSource.begin(ear: Ear, isFront: Boolean = true, id: String = "") = start(id, isFront, 640, 480, 30, ear)

    /** Returns once a track has pictures of this [size], either way up */
    private suspend fun RtcTrack.has(size: String) {
        var last = "nothing"
        val turned = size.split('x').reversed().joinToString("x")
        withTimeoutOrNull(60.seconds) {
            frames.map { look(it, context).substringBefore(' ') }.first {
                last = it
                it == size || it == turned
            }
        } ?: error("It should have pictures of $size, and has $last")
    }

    /** What the engine's page says to [script] */
    private suspend fun ask(script: String): String = withContext(Dispatchers.Main) {
        val answer = CompletableDeferred<String>()
        page().evaluateJavaScript(script) { value, error -> answer.complete(value as? String ?: "$error") }
        within("the page's answer") { answer.await() }
    }

    /** Has iOS pause the page's cameras, or let them go on */
    private suspend fun turn(state: WKMediaCaptureState) = withContext(Dispatchers.Main) {
        val done = CompletableDeferred<Unit>()
        page().setCameraCaptureState(state) { done.complete(Unit) }
        within("the camera's state") { done.await() }
    }

    /** The web view that films, of all those in the app's windows; only used on the main thread */
    private fun page(): WKWebView {
        val windows = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>().flatMap {
            it.windows.filterIsInstance<UIWindow>()
        }
        val all = windows.flatMap { it.subviews.filterIsInstance<WKWebView>() }
        return checkNotNull(
            all.firstOrNull {
                it.cameraCaptureState != WKMediaCaptureState.WKMediaCaptureStateNone
            },
        ) { "None of ${all.size} web views films" }
    }
}
