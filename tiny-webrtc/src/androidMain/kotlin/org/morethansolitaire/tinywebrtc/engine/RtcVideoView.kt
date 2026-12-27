package org.morethansolitaire.tinywebrtc.engine

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.FrameLayout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.VideoSize
import org.morethansolitaire.tinywebrtc.VideoWindow

/**
 * Shows a [track] of an engine, in a web view it has while it's in a window, as [org.morethansolitaire.tinywebrtc.VideoView] does for one of `TinyWebRtc`. What the picture leaves free
 * shows this view's background. The last picture stays once the track is over. Only for the main thread, like any view.
 */
@EngineApi
public class RtcVideoView
@JvmOverloads
constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {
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

    /** Whether this view is in a window; `isAttachedToWindow` still says so while it's being taken out */
    private var isInWindow = false

    /** What [showing] has of this view */
    private val host =
        object : TrackShowing.Host {
            /** The main thread */
            private val main = Handler(Looper.getMainLooper())

            /** The page's window, or null while there's none */
            private var window: VideoWindow? = null

            override fun onMain(block: () -> Unit) {
                if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
            }

            override fun open(page: FactoryPage, script: String) {
                close()
                window = VideoWindow(this@RtcVideoView).also { page.show(it, script) }
            }

            override fun close() {
                window?.close()
                window = null
            }

            override fun onSize(size: VideoSize?) {
                _size.value = size
            }
        }

    /** Shows [track] anew, if this view is in a window */
    private fun update() {
        showing?.end()
        showing = track?.takeIf { isInWindow }?.let { TrackShowing(it, scale, host).apply { begin() } }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInWindow = true
        update()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        isInWindow = false
        update()
    }

    /** Touches are for this view and its listeners, not for the web view in it */
    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = true
}
