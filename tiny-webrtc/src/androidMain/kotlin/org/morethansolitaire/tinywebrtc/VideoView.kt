package org.morethansolitaire.tinywebrtc

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout

/**
 * Shows a [track], in a web view it has while it's in a window. What the picture leaves free shows this view's background, but
 * is black in Chrome 90 to 94. Only for the main thread, like any view.
 */
public class VideoView
@JvmOverloads
constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {
    /** What's shown, or null for nothing */
    public var track: VideoTrack? = null
        set(value) {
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

    /** The page that shows [track], or null while there's none */
    private var shown: VideoWindow? = null

    /** Whether this view is in a window; `isAttachedToWindow` still says so while it's being taken out */
    private var isInWindow = false

    /** Shows [track] in a new page, if this view is in a window, and ends the page before */
    private fun update() {
        shown?.close()
        shown = null
        val track = track.takeIf { isInWindow } ?: return
        shown = VideoWindow(this).also { (track.page as VideoWindow.Opener).open(it, VideoScript.show(track.name, scale)) }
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

/**
 * A page that shows a video in the view it's made with, and its web view once there is one, which is made with [context], or the app's if that's null; only for the
 * main thread
 */
internal actual class VideoWindow @JvmOverloads constructor(host: FrameLayout, val context: Context? = null) {
    /** The view it's for, or null after [close], as the page it's from may live much longer, and with this the view's whole screen */
    private var host: FrameLayout? = host

    /** The page's web view, or null before it's open and after [close] */
    private var web: WebView? = null

    /** Whether [close] was called */
    actual val isClosed: Boolean get() = host == null

    /** Shows [web], which has the page now; ends it if the view was taken out meanwhile */
    fun opened(web: WebView) {
        val host = host ?: return web.destroy()
        this.web = web
        web.setBackgroundColor(Color.TRANSPARENT)
        web.isFocusable = false
        web.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        host.addView(web, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
    }

    actual fun close() = close(isProcessGone = false)

    /** Ends the page, which does nothing to the video or the connection. If [isProcessGone], the system ended its process, which takes care. */
    fun close(isProcessGone: Boolean) {
        web?.let {
            host?.removeView(it)
            if (isProcessGone) it.destroyAfterItsProcess() else it.destroy()
        }
        web = null
        host = null
    }

    /** A page that can open others */
    interface Opener {
        /** The app */
        val context: Context

        /** What tells the app's developer about what's slow */
        val warnings: Warnings

        /** Runs [script], which opens a page, in [window] */
        fun open(window: VideoWindow, script: String)
    }
}
