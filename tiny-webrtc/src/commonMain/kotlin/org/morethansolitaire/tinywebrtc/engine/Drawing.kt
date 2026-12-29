package org.morethansolitaire.tinywebrtc.engine

/** A picture that an app made itself; on iOS, `OwnPicture(image)` makes one */
@EngineApi
public interface OwnPicture {
    /** By how many degrees it has to be turned to the right to be upright: 0, 90, 180 or 270 */
    public val rotation: Int

    /** The picture as a JPEG in base64, or null if it can't be one, which is up to the app to tell; takes a while */
    public fun jpeg(): String?

    /** Nothing needs it any more. This can call the app, so whoever does it holds no lock. */
    public fun release()
}

/**
 * Has the page draw the pictures that an app gives a [source], so that its tracks have them. While the page draws one, the next is made ready on [painter]. Of those that
 * come meanwhile only the last one is kept: the others would be late, but a screen that stands still has no other than the last.
 */
internal class Drawing(private val source: RtcVideoSource, private val painter: EngineWorker) {
    /** Guards everything below */
    private val lock = Lock()

    /** The picture that's next, or null */
    private var next: OwnPicture? = null

    /** Whether one is being made ready */
    private var isEncoding = false

    /** The script that draws the one that's ready, or null */
    private var ready: String? = null

    /** The page that [ready] is for */
    private var to: FactoryPage? = null

    /** How often it was cleared */
    private var turn = 0

    /** The page that has a picture of it, or null for none */
    private var at: FactoryPage? = null

    /** The page that still has to say that there's room for the next, or null */
    private var asked: FactoryPage? = null

    /** Whether the page has a picture of it, or gets one */
    val isDrawing: Boolean get() = lock.hold { next != null || isEncoding || ready != null || at != null }

    /** Has the page show nothing of it any more, whatever is on its way, until the next picture. Returns one that the caller has to release, or null. */
    fun clear(): OwnPicture? = lock.hold {
        turn++
        val before = next
        next = null
        ready = null
        at?.run("stopDrawing(${source.number})")
        at = null
        before
    }

    /** Draws [picture], or a later one, and lets go of it. Returns the one whose place it takes, which the caller has to release, or null. */
    fun draw(picture: OwnPicture): OwnPicture? = lock.hold {
        val before = next
        next = picture
        goOn()
        before
    }

    /** The page has room for the next */
    fun drawn() = lock.hold {
        asked = null
        goOn()
    }

    /** [page] is gone, and what it was to draw is for the next one */
    fun gone(page: FactoryPage) = lock.hold {
        if (at === page) at = null
        if (asked === page) asked = null
        // on the painter's thread, as that waits for the engine
        if (to === page) painter.post(::openAnother) else goOn()
    }

    /** Finds a page for what's ready */
    private fun openAnother() {
        val page = source.open()
        lock.hold {
            to = page
            goOn()
        }
    }

    /** Has the page draw what's ready, if there's room, and makes the next one ready, if there's none; needs the lock */
    private fun goOn() {
        val page = to
        val script = ready
        if (script != null && asked == null && page != null) {
            at = page
            asked = page
            page.run(script)
            ready = null
        }
        if (next == null || ready != null || isEncoding) return
        isEncoding = true
        painter.post(::encodeNext)
    }

    /** Makes the next picture ready, on the painter's thread */
    private fun encodeNext() {
        var now = 0
        val picture =
            lock.hold {
                now = turn
                // none if it was cleared meanwhile
                if (next == null) isEncoding = false
                next.also { next = null }
            } ?: return
        val jpeg =
            try {
                picture.jpeg()
            } finally {
                picture.release()
            }
        val page = if (jpeg == null) null else source.open()
        lock.hold {
            isEncoding = false
            if (page != null && now == turn) {
                to = page
                ready = "drawFrame(${source.number}, ${picture.rotation}, '$jpeg')"
            }
            goOn()
        }
    }
}
