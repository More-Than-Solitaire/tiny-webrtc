package org.morethansolitaire.tinywebrtc.engine

import org.morethansolitaire.tinywebrtc.Device
import kotlin.concurrent.Volatile
import kotlin.jvm.JvmField
import kotlin.jvm.JvmName

/** What gives tracks their pictures: a camera of the web view, or pictures that the app makes itself, one of them at a time. Any thread may call this. */
@EngineApi
public class RtcVideoSource internal constructor(
    private val engine: RtcEngine,
    /** What pages call it */
    internal val number: Int,
) {
    /** What an app hears of its camera, with the number that [start] returned; called on the engine's thread */
    public interface CameraListener {
        /** The camera is open */
        public fun onOpen(start: Int)

        /** Its first picture is there */
        public fun onFrames(start: Int)

        /** The system paused it, as when the app isn't on screen, or it goes on by itself; it counts as on all the time */
        public fun onPaused(start: Int, isPaused: Boolean) {}

        /** It couldn't be opened because of [reason]; it's off then */
        public fun onRefused(start: Int, reason: String)

        /** The system took it, as iOS does once another source's camera opens, or the page is gone; it's off then */
        public fun onLost(start: Int, reason: String)

        /** It was closed, as the app asked for */
        public fun onClosed()
    }

    /** One start of the camera in [page], which [listener] hears of */
    private class Start(val listener: CameraListener, val page: FactoryPage) {
        /** Whether the app closed it, so that the listener has to hear when that's done */
        var isStopping = false
    }

    /** Guards [members] only, and is never held with another one taken after it */
    private val memberLock = Lock()

    /** The tracks of it that aren't over */
    private val members = LinkedHashSet<RtcTrack>()

    /** Guards everything below */
    private val lock = Lock()

    /** The page that knows it, or null before one does; an engine has one at a time */
    private var page: FactoryPage? = null

    /** See [limit], as a part of a script */
    private var limits = "0, 0, 0"

    /** See [hint] */
    private var isScreen = false

    /** How often the camera was started, which is the number of the last start */
    private var made = 0

    /** The last start, and those before it whose cameras close just now, by their numbers */
    private val starts = HashMap<Int, Start>()

    /** Whether the app gave it up */
    private var isDropped = false

    /** Whether the app's own pictures are sent: not after what makes them stopped, as one that's late would show a screen again */
    private var draws = true

    /** Has the page draw the app's own pictures, or null before the first */
    private var drawing: Drawing? = null

    /** Whether what gave it pictures has stopped; only tiny-webrtc-compat says so */
    @JvmField
    @Volatile
    internal var isStopped: Boolean = false

    /** Whether a camera is on */
    public val isFilming: Boolean get() = lock.hold { starts[made]?.isStopping == false }

    /** Whether its tracks have the app's own pictures; one that's still being made ready isn't drawn once that stopped or a camera is on */
    public val isDrawing: Boolean get() = lock.hold { draws && !isFilming && drawing?.isDrawing == true }

    /** The tracks of it that aren't over */
    @JvmName("tracks")
    internal fun tracks(): List<RtcTrack> = memberLock.hold { ArrayList(members) }

    /** Has [track] be one of it, until [remove] */
    internal fun add(track: RtcTrack) {
        memberLock.hold { members.add(track) }
    }

    /** [track] is over */
    internal fun remove(track: RtcTrack) {
        memberLock.hold { members.remove(track) }
    }

    /** The app's own pictures come from now on, or none any more, and then the last one is gone at once */
    public fun draws(isOn: Boolean) {
        val before =
            lock.hold {
                draws = isOn
                if (isOn) null else drawing?.clear()
            }
        before?.release()
    }

    /** Throws an [IllegalStateException] if a camera is on, with which there can't be a picture of the app's own */
    @JvmName("checkNotFilming")
    internal fun checkNotFilming() {
        check(!isFilming) { "A camera is on for this source, which can't send the app's own frames at the same time." }
    }

    /**
     * Has its tracks send [picture], or a later one if there's no time for all, and lets go of it. It's made ready on [painter], the same one each time. False if none is sent now,
     * as [draws] said.
     * @throws IllegalStateException if a camera is on
     */
    public fun draw(picture: OwnPicture, painter: EngineWorker): Boolean {
        // what's released once nothing is locked, as that can call the app
        var over: OwnPicture? = picture
        try {
            lock.hold {
                checkNotFilming()
                if (!draws) return false
                val drawing = drawing ?: Drawing(this, painter).also { drawing = it }
                engine.follow(this, drawing)
                over = drawing.draw(picture)
            }
        } finally {
            over?.release()
        }
        return true
    }

    /** The engine's page, which knows this and its tracks then, or null if the engine is closed */
    internal fun open(): FactoryPage? {
        val page = engine.pageOrNull() ?: return null
        for (it in tracks()) it.tell(page)
        tell(page)
        return page
    }

    /** Has [page] know it, before anything about it */
    internal fun tell(page: FactoryPage) = lock.hold {
        if (this.page === page) return@hold
        this.page = page
        page.run("newSource($number); limitSource($number, $limits); hintSource($number, $isScreen)")
        if (isDropped) page.run("dropSource($number)")
    }

    /** The app gave it up; the page lets go of it once its camera is off and its tracks are over */
    public fun release() {
        draws(false)
        engine.unfollow(this)
        lock.hold {
            isDropped = true
            page?.run("dropSource($number)")
        }
    }

    /** Has its pictures be of at most this size, and at most so many a second; 0 is no limit */
    public fun limit(width: Int, height: Int, frameRate: Int): Unit = lock.hold {
        limits = "$width, $height, $frameRate"
        page?.run("limitSource($number, $limits)")
    }

    /** Says whether its pictures are those of a screen, which should stay sharp rather than smooth */
    public fun hint(isScreen: Boolean): Unit = lock.hold {
        this.isScreen = isScreen
        page?.run("hintSource($number, $isScreen)")
    }

    /**
     * Opens the camera with the system's [id], or another one in place of the one that's on, and tells [listener]; returns the number that it's told with. Without such a camera,
     * it's one that [isFront] or not. The [id] is Android's of a camera, and on iOS the `localizedName` of an `AVCaptureDevice`. On iOS, only one source's camera can be on at a time.
     * @throws IllegalStateException if the engine is closed
     */
    public fun start(id: String, isFront: Boolean, width: Int, height: Int, frameRate: Int, listener: CameraListener): Int {
        // before the lock, as that takes the engine's
        val page = engine.page()
        // if this is a new page, as the one before is gone, the app's preview is there again with the camera
        for (it in tracks()) it.tell(page)
        var before: OwnPicture? = null
        val start = lock.hold {
            tell(page)
            // it's the same camera for the app, or one in a page that's gone
            if (starts[made]?.isStopping == false) starts.remove(made)
            starts[++made] = Start(listener, page)
            engine.follow(this)
            // a source has either a camera or the app's own pictures, which may go on once it's off
            before = drawing?.clear()
            page.run(
                "startCamera($number, { start: $made, id: ${FactoryPage.quote(id)}, facing: '${if (isFront) "user" else "environment"}', " +
                    "width: $width, height: $height, frameRate: $frameRate })",
            )
            made
        }
        before?.release()
        return start
    }

    /** Closes the camera, which the listener hears of once it's done */
    public fun stop(): Unit = lock.hold {
        val it = starts[made] ?: return@hold
        it.isStopping = true
        it.page.run("stopCamera($number, $made)")
    }

    /** Lets go of the start [number] and whoever hears of it, unless [onlyIfNotStopping] and the page still has to say that it's closed; returns whether it was stopping */
    private fun end(number: Int, onlyIfNotStopping: Boolean): Boolean = lock.hold {
        val it = starts[number] ?: return false
        if (it.isStopping && onlyIfNotStopping) return false
        starts.remove(number)
        if (starts.isEmpty()) engine.stopFollowing(this)
        it.isStopping
    }

    /** Follows what [from] says of the camera, after `camera`; on the engine's thread */
    internal fun onPosted(from: FactoryPage, what: String, value: String) {
        val text = Reader(value)
        val number = text.number()
        val listener = lock.hold { starts[number] }?.listener ?: return
        when (what) {
            "Open" -> listener.onOpen(number)

            "Frames" -> listener.onFrames(number)

            "Paused" -> listener.onPaused(number, isPaused = text.word() == "true")

            "Refused" -> {
                val reason = "The camera couldn't be opened: " + (from.refusal(Device.CAMERA) ?: text.rest())
                engine.tellProblem(reason, isError = true)
                listener.onRefused(number, reason)
                end(number, onlyIfNotStopping = true)
            }

            "Lost" -> {
                listener.onLost(number, "The system took the camera")
                end(number, onlyIfNotStopping = true)
            }

            "Closed" -> {
                end(number, onlyIfNotStopping = false)
                listener.onClosed()
            }

            else -> error(what)
        }
    }

    /** [page] is gone because of [reason], and with it every camera that was on in it; on the engine's thread */
    internal fun gone(page: FactoryPage, reason: String) {
        // the app may have opened it in the next page by now
        val all = lock.hold { starts.filterValues { it.page === page } }
        for ((number, it) in all) {
            it.listener.onLost(number, reason)
            // the page can't say any more that it's closed
            if (end(number, onlyIfNotStopping = false)) it.listener.onClosed()
        }
    }
}
