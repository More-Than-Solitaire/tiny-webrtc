package org.morethansolitaire.tinywebrtc

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import platform.CoreGraphics.CGRectZero
import platform.UIKit.UIColor
import platform.UIKit.UIView
import platform.UIKit.accessibilityElementsHidden
import platform.WebKit.WKWebView

/**
 * Shows a [track], in a web view it has while it's in a window. What the picture leaves free shows this view's background. Only for the main
 * thread, like any view.
 */
@OptIn(ExperimentalForeignApi::class)
public class VideoView : UIView(frame = CGRectZero.readValue()) {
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

    /** Shows [track] in a new page, if this view is in a window, and ends the page before */
    private fun update() {
        shown?.close()
        shown = null
        val track = track.takeIf { window != null } ?: return
        shown = VideoWindow(this).also { (track.page as VideoWindow.Opener).open(it, VideoScript.show(track.name, scale)) }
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

/** A page that shows a video in the view it's made with, and its web view once there is one; only for the main queue */
@OptIn(ExperimentalForeignApi::class)
internal actual class VideoWindow(host: UIView) {
    /** The view it's for, or null after [close], as the page it's from may live much longer, and with this the view's whole screen */
    private var host: UIView? = host

    /** The page's web view, or null before it's open and after [close] */
    private var web: WKWebView? = null

    /** Whether [close] was called */
    actual val isClosed: Boolean get() = host == null

    /** Shows [web], which has the page now, unless the view was taken out meanwhile */
    fun opened(web: WKWebView) {
        val host = host ?: return
        this.web = web
        web.setOpaque(false)
        web.backgroundColor = UIColor.clearColor
        web.scrollView.backgroundColor = UIColor.clearColor
        // touches are for the view around it
        web.userInteractionEnabled = false
        web.accessibilityElementsHidden = true
        host.addSubview(web)
        layout()
    }

    /** Makes the web view as large as the view it's in */
    fun layout() {
        host?.let { web?.setFrame(it.bounds) }
    }

    /** Ends the page, which does nothing to the video or the connection */
    actual fun close() {
        web?.removeFromSuperview()
        web = null
        host = null
    }

    /** A page that can open others */
    interface Opener {
        /** What tells the app's developer about what's slow */
        val warnings: Warnings

        /** Runs [script], which opens a page, in [window] */
        fun open(window: VideoWindow, script: String)

        /** Calls [onPicture] on the main queue with a copy of a picture of the video [name] each time the page is asked for the next, and first for one. Gives the number of it. */
        fun copyPictures(name: String, onPicture: (String) -> Unit): Int

        /** Ends the copies with this [number] */
        fun stopCopying(number: Int)

        /** Runs [script] in the page */
        fun run(script: String)
    }
}
