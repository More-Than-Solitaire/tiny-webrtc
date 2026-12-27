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
import platform.UIKit.UIView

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

    /** Shows [track] anew, if this view is in a window */
    private fun update() {
        showing?.end()
        _size.value = null
        showing = track?.takeIf { window != null }?.let { TrackShowing(it, scale, { size -> _size.value = size }) { VideoWindow(this) } }
    }

    override fun didMoveToWindow() {
        super.didMoveToWindow()
        update()
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        showing?.window?.layout()
    }
}
