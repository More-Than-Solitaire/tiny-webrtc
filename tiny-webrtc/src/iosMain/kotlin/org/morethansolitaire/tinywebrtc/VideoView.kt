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

/** A page that shows a video in [host], and its web view once there is one; only for the main queue */
@OptIn(ExperimentalForeignApi::class)
internal class VideoWindow(private val host: VideoView) {
    /** The page's web view, or null before it's open and after [close] */
    private var web: WKWebView? = null

    /** Whether [close] was called */
    var isClosed = false
        private set

    /** Shows [web], which has the page now, unless the view was taken out meanwhile */
    fun opened(web: WKWebView) {
        if (isClosed) return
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

    /** Makes the web view as large as [host] */
    fun layout() {
        web?.setFrame(host.bounds)
    }

    /** Ends the page, which does nothing to the video or the connection */
    fun close() {
        isClosed = true
        web?.removeFromSuperview()
        web = null
    }

    /** A page that can open others */
    interface Opener {
        /** Runs [script], which opens a page, in [window] */
        fun open(window: VideoWindow, script: String)
    }
}
