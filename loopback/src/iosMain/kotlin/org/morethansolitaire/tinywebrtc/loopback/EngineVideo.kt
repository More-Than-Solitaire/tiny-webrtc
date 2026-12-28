package org.morethansolitaire.tinywebrtc.loopback

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.compose.RtcVideo
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import org.morethansolitaire.tinywebrtc.engine.RtcTrack
import org.morethansolitaire.tinywebrtc.engine.RtcVideoView
import org.morethansolitaire.tinywebrtc.engine.frames
import platform.CoreImage.CIContext
import platform.UIKit.UIView
import platform.UIKit.UIViewController
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi
import kotlin.time.Duration.Companion.seconds

/** The other side's track of an engine, whose pictures the page makes, in steps Swift can call */
@OptIn(EngineApi::class)
class EngineVideo {
    /** The track, once there's one, and what gives it pictures of another size, turned so many times */
    private val begun = CompletableDeferred<Pair<RtcTrack, (Int, Int, Int) -> Unit>>()

    /** Completes once nobody needs them any more */
    private val over = CompletableDeferred<Unit>()

    /** How many frames of the other side arrived, and how large the last ones were */
    private var frames = "no frame arrived"
    private var count = 0

    init {
        CoroutineScope(Dispatchers.Main).launch {
            try {
                EngineTests { RtcEngine(it) }.withPictures { track, draw ->
                    // on the main thread, as the engine tells everything there
                    track.addFrameListener { more, width, height ->
                        count += more
                        frames = "$count frames arrived, the last of $width x $height"
                    }
                    begun.complete(track to draw)
                    over.await()
                }
            } catch (ex: Exception) {
                begun.completeExceptionally(ex)
            }
        }
    }

    /** A new view that shows the track */
    @Throws(Exception::class)
    suspend fun view(): UIView {
        val (track) = begun.await()
        return RtcVideoView().also { it.track = track }
    }

    /** A controller that shows it with Compose */
    @Throws(Exception::class)
    suspend fun compose(): UIViewController {
        val (track) = begun.await()
        return ComposeUIViewController(configure = { enforceStrictPlistSanityCheck = false }) { RtcVideo(track, Modifier.fillMaxSize()) }
    }

    /** Has the pictures be of this size from now on, turned so many times */
    @Throws(Exception::class)
    suspend fun draw(width: Int, height: Int, turn: Int) = begun.await().second(width, height, turn)

    /** The width and height that [view] has, such as `160 120`, once that's as wide as [width] */
    @Throws(Exception::class)
    suspend fun size(view: UIView, width: Int): String =
        within("the size") { (view as RtcVideoView).size.first { it?.width == width }!! }.let { "${it.width} ${it.height}" }

    /** What there is to know if [view] doesn't show what it should: whether frames arrived, whether its page is open, and which size that told */
    fun about(view: UIView): String {
        val size = (view as RtcVideoView).size.value?.let { "${it.width} x ${it.height}" } ?: "no size"
        return "$frames, its page is ${if (view.subviews.isEmpty()) "not " else ""}open and told of $size"
    }

    /**
     * The next [count] pictures of the track, as [look] says them, or fewer if it ends first; [onPicture] is called with each. Those that are already on their way when this begins are among them.
     */
    @Throws(Exception::class)
    suspend fun pictures(count: Int, onPicture: (String) -> Unit): List<String> {
        val (track) = begun.await()
        val context = CIContext()
        return within("$count pictures", 90.seconds) { track.frames.map { look(it, context).also(onPicture) }.take(count).toList() }
    }

    /** Turns the track on or off */
    @Throws(Exception::class)
    suspend fun enable(isOn: Boolean) {
        begun.await().first.enable(isOn)
    }

    /** Has [view] fill all of itself */
    fun fill(view: UIView) {
        (view as RtcVideoView).scale = VideoScale.FILL
    }

    /** Has [view] show nothing */
    fun clear(view: UIView) {
        (view as RtcVideoView).track = null
    }

    /** Frees what nothing in Kotlin holds any more, which would happen by itself later */
    @OptIn(NativeRuntimeApi::class)
    fun collectGarbage() = GC.collect()

    /** Ends the connections */
    fun close() {
        over.complete(Unit)
    }
}
