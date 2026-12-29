package org.morethansolitaire.tinywebrtc.engine

import android.os.Handler
import android.os.Looper
import android.view.Surface
import org.morethansolitaire.tinywebrtc.VideoDisplay
import org.morethansolitaire.tinywebrtc.VideoSize
import org.morethansolitaire.tinywebrtc.VideoWindow

/**
 * Has the pictures of a track drawn on surfaces of the app's, for tiny-webrtc-compat: give it to [RtcTrack.addViewer]. Each picture is the right way up and as large as its surface. If they
 * change their size, there's none for some 0.2 seconds. Up to a few before that are as large as those before still, and cut off if they have another shape. A track that's turned off gives
 * black ones. With a first [width] and [height], if they aren't 0, it begins without waiting for the page to tell them, so that the engine's thread may wait for the first picture; if they're
 * wrong, that's another size. If they're to be there [as a whole][isWhole], they always have that first size, with a black rest. On emulators, the web view also paints up to four of one color when the size changes, which wasn't seen on a phone.
 */
@EngineApi
internal class TrackDrawing
@JvmOverloads
constructor(
    private val engine: RtcEngine,
    private val target: Target,
    private val width: Int = 0,
    private val height: Int = 0,
    private val isWhole: Boolean = false,
) : RtcTrack.Viewer {
    /** Has the surfaces; all of it is called on the main thread, while no lock is held */
    interface Target {
        /** What to draw on from now on, which has to take pictures of this size; nothing comes on the one before any more */
        fun surface(width: Int, height: Int): Surface

        /** Android doesn't let anything be drawn, because of [reason] */
        fun onRefused(reason: String)

        /** The track is over, and nothing is drawn any more */
        fun onEnd() {}
    }

    /** The main thread, on which everything below is used */
    private val main = Handler(Looper.getMainLooper())

    /** The page with the track, or null while there's none to draw */
    private var page: FactoryPage? = null

    /** What the page calls the track's pictures */
    private var feed = ""

    /** What the page tells their size by */
    private val watch = engine.hearSize { width, height -> main.post { resized(width, height) } }

    /** What draws them, or null before their size is known */
    private var display: VideoDisplay? = null

    /** The size that [display] has */
    private var size: VideoSize? = null

    /** What the page tells of the first picture in that by, or 0 */
    private var shown = 0

    /** Whether [close] was called */
    private var isClosed = false

    override fun show(track: RtcTrack, page: FactoryPage) {
        main.post {
            end()
            if (isClosed) return@post
            this.page = page
            feed = checkNotNull(track.feed) { "Sound can't be drawn" }
            if (!isWhole) page.run(Views.watch(watch, feed))
            if (width > 0 && height > 0) resized(width, height)
        }
    }

    override fun leave(track: RtcTrack) {
        main.post(::end)
    }

    override fun onEnd(track: RtcTrack) {
        main.post {
            end()
            if (!isClosed) target.onEnd()
        }
    }

    /** The pictures have this size from now on */
    private fun resized(width: Int, height: Int) {
        val page = page ?: return
        // as from a camera that was closed and opened again
        if (display != null && size == VideoSize(width, height)) return
        endDisplay()
        size = VideoSize(width, height)
        var made: VideoDisplay? = null
        // a page with a black rest covers the mark before its video is there, so black isn't the video's yet
        shown =
            engine.hearSize(
                object : RtcEngine.SizeListener {
                    override fun onSize(width: Int, height: Int) = Unit

                    override fun onShown() {
                        if (!isWhole) main.post { made?.hasPicture() }
                    }
                },
            )
        // not left open, as Chrome 90 to 94 would have it black then: what they draw before the video has to stay white, which VideoDisplay knows isn't the video's yet
        page.run(Views.add(shown, feed, isOn = true, isMirrored = false, isWhole, rest = if (isWhole) "black" else "transparent"))
        made =
            VideoDisplay(
                page.page as VideoWindow.Opener,
                Views.open(shown),
                target.surface(width, height),
                width,
                height,
                onRefused = target::onRefused,
                isTold = !isWhole,
            )
        display = made
    }

    /** Draws nothing until the size is known again */
    private fun endDisplay() {
        display?.close()
        display = null
        if (shown == 0) return
        engine.stopHearing(shown)
        page?.run(Views.close(shown))
        shown = 0
    }

    /** Draws nothing of this track any more */
    private fun end() {
        endDisplay()
        page?.run(Views.close(watch))
        page = null
    }

    /** Ends it for good; nothing is drawn any more once this returns. Only on the main thread; the track has to be told with [RtcTrack.removeViewer] first. */
    fun close() {
        isClosed = true
        end()
        engine.stopHearing(watch)
    }
}
