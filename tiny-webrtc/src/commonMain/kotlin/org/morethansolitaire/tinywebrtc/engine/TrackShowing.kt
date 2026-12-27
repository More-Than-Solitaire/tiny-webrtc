package org.morethansolitaire.tinywebrtc.engine

import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.VideoSize
import org.morethansolitaire.tinywebrtc.VideoWindow

/**
 * Shows [track] in windows that [newWindow] makes, from now until [end], also in the next page if this one goes. [onSize] hears how large the picture is, on the main thread. Only for the
 * main thread, but for what the track calls.
 */
@EngineApi
internal class TrackShowing(private val track: RtcTrack, scale: VideoScale, onSize: (VideoSize) -> Unit, newWindow: () -> VideoWindow) :
    RtcTrack.Viewer {
    /** The app's main thread */
    private val main = mainThread()

    /** Whether [end] was called */
    private var isOver = false

    /** What shows it */
    private val shown =
        TrackWindow(scale == VideoScale.FIT, { width, height -> main.post { if (!isOver) onSize(VideoSize(width, height)) } }, newWindow)

    /** How a picture of another shape than the window is shown */
    var scale: VideoScale = scale
        set(value) {
            field = value
            shown.isWhole = value == VideoScale.FIT
        }

    /** The window, or null while there's none */
    val window: VideoWindow? get() = shown.window

    init {
        track.addViewer(this)
    }

    override fun show(track: RtcTrack, page: FactoryPage) {
        main.post { if (!isOver) shown.show(track, page) }
    }

    override fun leave(track: RtcTrack) = Unit

    /** Takes it away, which does nothing to the track */
    fun end() {
        isOver = true
        track.removeViewer(this)
        shown.close()
    }
}
