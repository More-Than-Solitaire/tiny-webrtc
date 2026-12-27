package org.morethansolitaire.tinywebrtc

/** A web view with a page that another one opened, in a view of the app's; only for the main thread */
internal expect class VideoWindow {
    /** Whether [close] was called, or its page is gone */
    val isClosed: Boolean

    /** Ends the page, which does nothing to the video or the connection */
    fun close()
}
