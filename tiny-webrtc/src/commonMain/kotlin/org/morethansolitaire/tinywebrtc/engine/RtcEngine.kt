package org.morethansolitaire.tinywebrtc.engine

import org.morethansolitaire.tinywebrtc.Device
import org.morethansolitaire.tinywebrtc.ScriptPage

/**
 * WebRTC in one page: its connections, and the tracks that any of them can send. The page opens once something needs it, and the next one if the system
 * ends it. Any thread may call this; what happens is told on [thread].
 *
 * **Locks.** Whoever holds one only takes others further down in this order, or two threads could wait for each other: a connection's lines ([RtcLines]), a
 * track, a source, its [Drawing], [RtcCodecs], the engine, a channel ([RtcChannel]), its page. A source's list of tracks and an [RtcConnection] have one each
 * with which nothing else is taken.
 * Nothing calls the app while it holds one, not even to release a picture, but for [RtcTrack.Viewer], which mustn't wait.
 */
internal class RtcEngine(private val pages: Pages, private val thread: EngineThread, private val events: Events) : FactoryPage.Shared {
    /** Makes pages */
    fun interface Pages {
        /** One that hasn't loaded anything yet */
        fun make(): ScriptPage
    }

    /** What an app hears of what isn't about a single connection or camera; called on the engine's thread */
    interface Events {
        /** The microphone was opened, or closed */
        fun onMicrophone(isOpen: Boolean)

        /** The microphone couldn't be opened because of [reason] */
        fun onMicrophoneRefused(reason: String)

        /** The microphone was open, and isn't any more because of [reason] */
        fun onMicrophoneLost(reason: String)

        /** The view that the app calls [number] shows a picture of this size, the first one or one of another size */
        fun onShown(number: Int, width: Int, height: Int)

        /** A page said what the web view can encode and decode, or the one that was asked is gone; see [RtcCodecs.ask] */
        fun onCodecs()

        /** Something went wrong that nobody else is told of, or that a developer should know as well; it's for the log */
        fun onProblem(text: String, isError: Boolean)
    }

    /** Guards everything below but [recording] */
    private val lock = Lock()

    /** The page, or null before the first */
    private var page: FactoryPage? = null

    /** Whether [close] was called */
    private var isClosed = false

    /** How many tracks the app made */
    private var tracks = 0

    /** How many sources the app made */
    private var sources = 0

    /** Whether the app muted the microphone */
    private var mutesMicrophone = false

    /** Whether the app muted what's played */
    private var mutesPlaying = false

    /** The sources whose cameras are on or close just now, by their numbers. Others aren't in here, as whoever hears of a camera is often a whole screen. */
    private val filming = HashMap<Int, RtcVideoSource>()

    /** What draws the app's own pictures, by the numbers of the sources */
    private val drawings = HashMap<Int, Drawing>()

    /** The tracks that somebody hears the frames of, by what pages call their pictures */
    private val counted = HashMap<String, RtcTrack>()

    /** The page that has the microphone open, or null; only used on the engine's thread */
    private var recording: FactoryPage? = null

    /** What the web view can encode and decode */
    val codecs = RtcCodecs(this)

    /**
     * The page, which opens if there's none; also without a connection, as an app can show its camera before it calls anybody.
     * @throws IllegalStateException if this is closed
     */
    fun page(): FactoryPage = checkNotNull(pageOrNull()) { "The engine is closed." }

    /** The same, or null if this is closed, as nobody would end the page */
    fun pageOrNull(): FactoryPage? = lock.hold {
        if (isClosed) return null
        val before = page
        // the system can end a page at any time, for example to update the web view
        if (before != null && before.isAlive) return before
        val next = FactoryPage(pages.make(), thread, this)
        page = next
        tellMuted(next)
        next
    }

    /** A track [id] of the microphone, which [asks] that of it, as the web's `MediaTrackConstraints` in a script. It's opened once a connection sends the track. */
    fun track(id: String, asks: String): RtcTrack = RtcTrack.ofMicrophone(this, id, lock.hold { ++tracks }, asks)

    /** A track [id] of [source] */
    fun track(id: String, source: RtcVideoSource): RtcTrack = RtcTrack.ofSource(this, id, lock.hold { ++tracks }, source)

    /** A source without a camera or pictures */
    fun source(): RtcVideoSource = RtcVideoSource(this, lock.hold { ++sources })

    /**
     * A new connection, which [RtcConnection.start] opens
     * @throws IllegalStateException if this is closed
     */
    fun connect(): RtcConnection {
        while (true) {
            val page = page()
            // the page can go right now, and then there's a new one
            return page.add { RtcConnection(this, page, thread, it) } ?: continue
        }
    }

    /** Has all connections send silence instead of the [microphone], and play nothing, or not any more */
    fun mute(microphone: Boolean, playing: Boolean) = lock.hold {
        mutesMicrophone = microphone
        mutesPlaying = playing
        page?.let(::tellMuted)
    }

    /** Has [page] know what's muted */
    private fun tellMuted(page: FactoryPage) = page.run("muteMicrophone($mutesMicrophone); mutePlaying($mutesPlaying)")

    /** Lets go of the page and the thread once the last connection is gone */
    fun close() {
        val page =
            lock.hold {
                if (isClosed) return
                isClosed = true
                page
            }
        if (page == null) thread.end() else page.endAfterLast()
    }

    /** Tells [source] of its camera, until [stopFollowing] */
    fun follow(source: RtcVideoSource) {
        lock.hold { filming[source.number] = source }
    }

    /** [source] has no camera any more that something could happen to */
    fun stopFollowing(source: RtcVideoSource) {
        lock.hold { filming.remove(source.number) }
    }

    /** Tells [drawing] when there's room for the next picture of [source], until [unfollow] */
    fun follow(source: RtcVideoSource, drawing: Drawing) {
        lock.hold { drawings[source.number] = drawing }
    }

    /** Nothing of [source] is drawn any more */
    fun unfollow(source: RtcVideoSource) {
        lock.hold { drawings.remove(source.number) }
    }

    /** Has [page] tell [track] of its frames */
    fun count(track: RtcTrack, page: FactoryPage) {
        val feed = track.feed ?: return
        lock.hold { counted[feed] = track }
        page.run("countFrames(${FactoryPage.quote(feed)})")
    }

    /** Has [page] not count the frames of [track] any more, if one does */
    fun stopCounting(track: RtcTrack, page: FactoryPage?) {
        val feed = track.feed ?: return
        lock.hold { counted.remove(feed) }
        page?.run("stopCounting(${FactoryPage.quote(feed)})")
    }

    /** Tells the app's developer of a problem */
    fun tellProblem(text: String, isError: Boolean) = events.onProblem(text, isError)

    override fun onPosted(page: FactoryPage, type: String, key: Int, value: String) {
        when (type) {
            "recording" -> if (value == "true") recorded(page) else stopped(page)

            "refused" -> {
                val reason = "The microphone couldn't be opened: " + (page.refusal(Device.MICROPHONE) ?: value)
                events.onProblem(reason, true)
                events.onMicrophoneRefused(reason)
            }

            "lost" -> {
                events.onProblem("The microphone was lost: $value", true)
                events.onMicrophoneLost(value)
            }

            "silenced" ->
                events.onProblem(
                    "Android gives silence instead of the microphone, as it does in the background or while another app records",
                    false,
                )

            "codecs" -> {
                codecs.tell(value)
                events.onCodecs()
            }

            "frames" -> {
                val it = Reader(value)
                val feed = it.word()
                val track = lock.hold { counted[feed] } ?: return
                // it was told of those already
                if (track.hasOwnFrames) return
                val count = it.number()
                val width = it.number()
                val height = it.number()
                for (one in track.frameListeners()) one.onFrames(count, width, height)
            }

            "shown" -> {
                val it = Reader(value)
                events.onShown(key, it.number(), it.number())
            }

            "drawn" -> {
                lock.hold { drawings[key] }?.drawn()
                if (value.isNotEmpty()) events.onProblem("A frame couldn't be drawn: $value", true)
            }

            "limitRefused" -> events.onProblem("The camera's pictures weren't limited: $value", false)

            else -> {
                check(type.startsWith(CAMERA)) { type }
                lock.hold { filming[key] }?.onPosted(page, type.substring(CAMERA.length), value)
            }
        }
    }

    /** [page] opened the microphone */
    private fun recorded(page: FactoryPage) {
        recording = page
        events.onMicrophone(true)
    }

    /** The microphone is closed in [page], if that had it open */
    private fun stopped(page: FactoryPage) {
        if (recording !== page) return
        recording = null
        events.onMicrophone(false)
    }

    override fun onGone(page: FactoryPage, reason: String) {
        // the page can't say it itself
        if (recording === page) events.onMicrophoneLost(reason)
        stopped(page)
        endPictures(page, reason)
    }

    override fun onEnded(page: FactoryPage) {
        stopped(page)
        endPictures(page, "The factory was disposed")
    }

    /** [page] is gone because of [reason], or ended, and with it what was drawn and filmed there */
    private fun endPictures(page: FactoryPage, reason: String) {
        if (codecs.gone(page)) events.onCodecs()
        for (it in lock.hold { ArrayList(drawings.values) }) it.gone(page)
        for (it in lock.hold { ArrayList(filming.values) }) it.gone(page, reason)
    }

    private companion object {
        /** What everything about a camera starts with */
        const val CAMERA = "camera"
    }
}
