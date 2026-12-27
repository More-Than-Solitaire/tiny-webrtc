package org.morethansolitaire.tinywebrtc.engine

import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.VideoSize

/** Shows [track] in windows that [host] makes, from [begin] to [end]; only for the main thread, but for what the track calls */
@EngineApi
internal class TrackShowing(private val track: RtcTrack, private val scale: VideoScale, private val host: Host) : RtcTrack.Viewer {
    /** A view, with a window for a page at most */
    interface Host {
        /** Runs [block] on the main thread, later if this is another one */
        fun onMain(block: () -> Unit)

        /** Has [page] open another with [script], in a new window in place of the one before */
        fun open(page: FactoryPage, script: String)

        /** Ends the window */
        fun close()

        /** The picture has this [size] now, or there's none if it's null */
        fun onSize(size: VideoSize?)
    }

    /** The page that has the track, or null before [show] */
    private var page: FactoryPage? = null

    /** Whether [end] was called */
    private var isOver = false

    /** What pages call the view, and tell the size of its picture by */
    private val number =
        track.engine.hearSize { width, height -> host.onMain { if (!isOver) host.onSize(VideoSize(width, height)) } }

    /** Shows it as soon as it can, also in the next page if this one goes */
    fun begin() = track.addViewer(this)

    override fun show(track: RtcTrack, page: FactoryPage) = host.onMain {
        if (isOver) return@onMain
        this.page = page
        host.open(page, Views.open(number, track.feed!!, isOn = true, isMirrored = false, isWhole = scale == VideoScale.FIT))
    }

    override fun leave(track: RtcTrack) = Unit

    /** Takes it away, which does nothing to the track */
    fun end() {
        isOver = true
        track.removeViewer(this)
        track.engine.stopHearing(number)
        page?.run(Views.close(number))
        host.close()
        host.onSize(null)
    }
}
