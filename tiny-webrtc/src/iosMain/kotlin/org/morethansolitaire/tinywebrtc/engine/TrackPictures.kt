package org.morethansolitaire.tinywebrtc.engine

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.morethansolitaire.tinywebrtc.Copies
import org.morethansolitaire.tinywebrtc.VideoWindow
import platform.CoreImage.CIImage

/**
 * The track's pictures while they're collected, until it's over, the right way up and each as large as the video is then. What comes while the collector is busy is left out but for the newest. A track
 * that's turned off gives a black one each second. From iOS 18 on, a picture that needn't be turned has a `pixelBuffer`, with the pixels as they were decoded; before that, they're JPEGs, and fewer. Each is
 * copied out of the web view, which costs much more than showing the track in an [RtcVideoView].
 * Collecting it throws an [IllegalArgumentException] if the track is sound, and an [IllegalStateException] if the engine is closed.
 */
@EngineApi
public val RtcTrack.frames: Flow<CIImage>
    get() = flow {
        require(kind == RtcTrack.VIDEO) { "Sound has no pictures" }
        val copying = Copying()
        try {
            addViewer(copying)
            copying.copies.giveTo(this)
        } finally {
            removeViewer(copying)
            copying.copies.close()
        }
    }

/** Has a track's pictures copied for an app, also in the next page if this one goes */
private class Copying : RtcTrack.Viewer {
    /** What the app gets */
    val copies = Copies("RtcTrack.frames", "RtcVideoView")

    override fun show(track: RtcTrack, page: FactoryPage) = page.whenThere { copies.follow(page.page as VideoWindow.Opener, track.feed) }

    override fun leave(track: RtcTrack) = Unit

    override fun onEnd(track: RtcTrack) = copies.end()
}
