package org.morethansolitaire.tinywebrtc.engine

import org.morethansolitaire.tinywebrtc.VideoWindow

/**
 * The web view that shows a track in a view of the app's, while there's one. That view says when: [newWindow] makes a window for it, and [sizes] hears of each size on the
 * engine's thread. What doesn't fit is cut off, unless it's to be there [as a whole][isWhole], which can change. Only for the main thread; after [close], nothing holds this or the view.
 */
@EngineApi
internal class TrackWindow(isWhole: Boolean, private val sizes: RtcEngine.SizeListener, private val newWindow: () -> VideoWindow) {
    /** The window, or null before [show] and after [close] */
    var window: VideoWindow? = null
        private set

    /** The page that has the track, or null while there's no [window] */
    private var page: FactoryPage? = null

    /** What's shown, or null for nothing; the last picture of one that's over stays */
    private var track: RtcTrack? = null

    /** What the [number] is from, or null while there's no [window] */
    private var engine: RtcEngine? = null

    /** What the page calls the window, and tells the size of its picture by */
    private var number = 0

    /** Whether the picture goes on, or stands still */
    var isOn = true
        set(value) {
            if (field == value) return
            field = value
            page?.run(Views.play(number, value))
        }

    /** Whether the picture is mirrored */
    var isMirrored = false
        set(value) {
            if (field == value) return
            field = value
            page?.run(Views.mirror(number, value))
        }

    /** Whether the picture is there as a whole, or fills the window */
    var isWhole = isWhole
        set(value) {
            if (field == value) return
            field = value
            page?.run(Views.fit(number, value))
        }

    /** Shows [track], which is in [page], in the window that's there if that's from the same page */
    fun show(track: RtcTrack, page: FactoryPage) {
        val feed = track.feed ?: return
        if (this.page === page && window?.isClosed == false) {
            if (this.track !== track) page.run(Views.turn(number, feed))
        } else {
            close()
            number = track.engine.also { engine = it }.hearSize(sizes)
            this.page = page
            page.run(Views.add(number, feed, isOn, isMirrored, isWhole))
            window = newWindow().also { page.show(it, Views.open(number)) }
        }
        this.track = track
    }

    /** Takes the picture away, until there's another one or [show] */
    fun clear() {
        track = null
        page?.run(Views.clear(number))
    }

    /** Ends the window, which does nothing to the track; [show] opens another one */
    fun close() {
        engine?.stopHearing(number)
        page?.run(Views.close(number))
        window?.close()
        engine = null
        page = null
        track = null
        window = null
    }
}
