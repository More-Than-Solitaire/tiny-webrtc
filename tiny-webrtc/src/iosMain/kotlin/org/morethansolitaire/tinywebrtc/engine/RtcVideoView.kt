package org.morethansolitaire.tinywebrtc.engine

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.VideoSize
import org.morethansolitaire.tinywebrtc.VideoWindow
import platform.CoreGraphics.CGRectZero
import platform.Foundation.NSThread
import platform.UIKit.UIView
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/**
 * Shows a [track] of an engine, in a web view it has while it's in a window, as [org.morethansolitaire.tinywebrtc.VideoView] does for one of `TinyWebRtc`. What the picture leaves free
 * shows this view's background. The last picture stays once the track is over. Only for the main thread, like any view.
 */
@EngineApi
@OptIn(ExperimentalForeignApi::class)
public class RtcVideoView : UIView(frame = CGRectZero.readValue()) {
    /** What's shown, or null for nothing; an [IllegalArgumentException] if it's sound */
    public var track: RtcTrack? = null
        set(value) {
            require(value?.kind != RtcTrack.AUDIO) { "Sound can't be shown" }
            if (field === value) return
            field = value
            update()
        }

    /** How a picture of another shape than this view is shown */
    public var scale: VideoScale = VideoScale.FIT
        set(value) {
            if (field == value) return
            field = value
            update()
        }

    /** Backs [size] */
    private val _size = MutableStateFlow<VideoSize?>(null)

    /** How large the picture is the right way up, or null while there's none here */
    public val size: StateFlow<VideoSize?> = _size.asStateFlow()

    /** What shows [track], or null while nothing does */
    private var showing: TrackShowing? = null

    /** The page's window, or null while there's none */
    private var shown: VideoWindow? = null

    /** Shows [track] anew, if this view is in a window */
    private fun update() {
        showing?.end()
        showing = track?.takeIf { window != null }?.let { TrackShowing(it, scale, Host(this)).apply { begin() } }
    }

    /** What [showing] has of [view] */
    private class Host(private val view: RtcVideoView) : TrackShowing.Host {
        override fun onMain(block: () -> Unit) {
            if (NSThread.isMainThread) block() else dispatch_async(dispatch_get_main_queue(), block)
        }

        override fun open(page: FactoryPage, script: String) {
            close()
            view.shown = VideoWindow(view).also { window -> page.whenThere { (page.page as VideoWindow.Opener).open(window, script) } }
        }

        override fun close() {
            view.shown?.close()
            view.shown = null
        }

        override fun onSize(size: VideoSize?) {
            view._size.value = size
        }
    }

    override fun didMoveToWindow() {
        super.didMoveToWindow()
        update()
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        shown?.layout()
    }
}
