package org.morethansolitaire.tinywebrtc.engine

import kotlin.concurrent.Volatile
import kotlin.jvm.JvmField
import kotlin.jvm.JvmName

/**
 * A track: the microphone, the pictures of an [RtcVideoSource], or what the other side sends in a line. The app's own belong to the engine, so any of its
 * connections can send them, and several at once. Any thread may call this.
 */
@EngineApi
public class RtcTrack private constructor(
    /** What it's in */
    @JvmField internal val engine: RtcEngine,
    /** `audio` or `video` */
    @JvmField public val kind: String,
    /** What the app calls it, or the other side */
    @JvmField public val id: String,
    /** What pages call it if it's the app's own, or 0 if it's the other side's */
    internal val number: Int,
    /** What pages call what there is to see or hear of it */
    @JvmField internal val feed: String,
    /** What the app's own asks of the microphone, as a part of a script; null if it's of a source or the other side's */
    private val asks: String?,
    /** Where the pictures of the app's own come from; null if it's sound or the other side's */
    private val source: RtcVideoSource?,
    /** What plays the other side's, or null if it's the app's own */
    private val ear: Ear?,
    /** The page that has it; null for the app's own before one does. An engine has one at a time, and the next one gets the app's own as well. */
    private var page: FactoryPage?,
) {
    /** Plays the sound of the other side */
    internal fun interface Ear {
        /** Has it play or not, as loud as [volume], from 0 to 1 */
        fun hear(isOn: Boolean, volume: Double)
    }

    /** Hears of a track's frames, without their pixels; on iOS, some can be left out while the device is busy */
    public fun interface FrameListener {
        /** There were [count] more frames of this size; called on the engine's thread, some ten times a second */
        public fun onFrames(count: Int, width: Int, height: Int)
    }

    /** Hears a track's sound */
    public fun interface SampleListener {
        /**
         * There's more sound: [data] has 20 ms of it, as 16-bit samples of one channel with the lower byte first, [rate] of them a second. Blocks have a [number], from 0 on, so that one that's
         * missing shows. Called on the engine's thread.
         */
        public fun onSamples(data: ByteArray, rate: Int, number: Long)
    }

    /** Shows a track */
    internal interface Viewer {
        /** Is to show [track], which is in [page]. It mustn't wait for anything. */
        fun show(track: RtcTrack, page: FactoryPage)

        /** Isn't to show [track] any more */
        fun leave(track: RtcTrack)

        /** [track] is over, so there's nothing more to show; [leave] doesn't come then. On any thread and with the track's lock held, so it mustn't wait for anything. */
        fun onEnd(track: RtcTrack) {}
    }

    /** Guards everything below and [page] */
    private val lock = Lock()

    /** Who hears of each frame; each change makes a new list */
    @Volatile
    private var listeners: List<FrameListener> = emptyList()

    /** Who shows it */
    private val viewers = ArrayList<Viewer>()

    /** How loud the app wants it, from 0 to 1 */
    private var volume = 1.0

    /** How many senders have it */
    private var senders = 0

    /** Whether the app gave it up */
    private var isReleased = false

    /** Whether the app has it turned on */
    @Volatile
    public var isEnabled: Boolean = true
        private set

    /** Whether it's over */
    @Volatile
    public var isEnded: Boolean = false
        private set

    /** Whether what gave it pictures has stopped, so that there are none until something films for its source again; never for sound and the other side's */
    @get:JvmName("isStopped")
    internal val isStopped: Boolean get() = source?.isStopped == true

    /** Whether its frames are the app's own, which nobody needs the page to know of */
    internal val hasOwnFrames: Boolean get() = source?.isDrawing == true

    /**
     * The page that has it, or gets it now.
     * @throws IllegalStateException if the engine is closed
     */
    @JvmName("page")
    internal fun page(): FactoryPage {
        if (number == 0) return page!!
        return engine.page().also(::tell)
    }

    /** Who hears of each frame now */
    @JvmName("frameListeners")
    internal fun frameListeners(): List<FrameListener> = listeners

    /** Has [listener] hear of each frame, unless the track is over */
    public fun addFrameListener(listener: FrameListener): Unit = lock.hold {
        // nothing comes any more, and nobody would let go of it
        if (isEnded) return@hold
        val page = page()
        val isFirst = listeners.isEmpty()
        listeners = listeners + listener
        if (isFirst) engine.count(this, page)
    }

    /** Has [listener] hear nothing more */
    public fun removeFrameListener(listener: FrameListener): Unit = lock.hold {
        if (listener !in listeners) return@hold
        listeners = listeners - listener
        if (listeners.isEmpty()) stopCounting()
    }

    /**
     * Has [listener] get its sound, unless it's over. Of the other side's it's what arrives, as loud as it was sent, whatever [setVolume] says; of the app's own it's what's sent, while the
     * microphone is open. Each takes a tenth of a processor core. It needs one of the some ten outputs that all web views of an app have together, and Chrome 66 or iOS 14.5.
     */
    public fun addSampleListener(listener: SampleListener): Unit = lock.hold { if (!isEnded) engine.sounds().add(feed, page(), listener) }

    /** Has [listener] get nothing more. A call that has already begun on the engine's thread goes on to its end, unless this is called there. */
    public fun removeSampleListener(listener: SampleListener) {
        engine.soundsOrNull()?.remove(feed, listener)
    }

    /** Has [viewer] show it, also in the next page if this one goes, or hear at once that the track is over */
    @JvmName("addViewer")
    internal fun addViewer(viewer: Viewer) = lock.hold {
        if (isEnded) return@hold viewer.onEnd(this)
        viewer.show(this, page())
        viewers += viewer
    }

    /** Has [viewer] show it no more */
    @JvmName("removeViewer")
    internal fun removeViewer(viewer: Viewer) = lock.hold {
        viewers -= viewer
        viewer.leave(this)
    }

    /** Has the page tell of its frames no more, only where it is, as this mustn't open one */
    private fun stopCounting() {
        engine.stopCounting(this, page)
    }

    /** Has [page] know the app's own track, before a connection there sends it; false if it's over */
    internal fun tell(page: FactoryPage): Boolean = lock.hold {
        if (isEnded) return false
        if (this.page === page) return true
        this.page = page
        if (source == null) {
            page.run("newTrack($number, $asks, $isEnabled)")
        } else {
            source.tell(page)
            page.run("newVideo($number, ${source.number}, $isEnabled)")
        }
        if (listeners.isNotEmpty()) engine.count(this, page)
        engine.soundsOrNull()?.follow(feed, page)
        for (it in viewers) it.show(this, page)
        true
    }

    /** One more sender in [page] has it; false if it's over, or the other side's, which a web view can't send on. Each needs a [letGo]. */
    internal fun hold(page: FactoryPage): Boolean = lock.hold {
        if (number == 0 || !tell(page)) return false
        senders++
        true
    }

    /** One of its senders hasn't got it any more; if that was the last one and the app gave it up before, it's over */
    internal fun letGo(): Unit = lock.hold { if (--senders == 0 && isReleased) end() }

    /** The app gives it up. Its senders go on with it, and it's only over once none has it. */
    public fun release(): Unit = lock.hold {
        isReleased = true
        if (senders == 0) end()
    }

    /** Turns it on or off, which the other side hears or sees at once; false if it was that already */
    public fun enable(isOn: Boolean): Boolean = lock.hold {
        val changes = isEnabled != isOn
        isEnabled = isOn
        if (isEnded) return changes
        ear?.hear(isOn, volume)
        // also if it was on, as the app may have got the permission for the microphone meanwhile
        if (number != 0) page?.run("turnTrack($number, $isOn)")
        changes
    }

    /** Plays the other side's as loud as [level], from 0 to 1; does nothing to the app's own, which nobody plays here */
    public fun setVolume(level: Double): Unit = lock.hold {
        volume = level
        if (!isEnded) ear?.hear(isEnabled, level)
    }

    /** Ends it: nothing is sent of it any more, and the microphone closes if nothing else needs it. A camera is the source's. */
    public fun end(): Unit = lock.hold {
        if (isEnded) return@hold
        isEnded = true
        // what listens and shows is often a whole screen
        if (listeners.isNotEmpty()) stopCounting()
        listeners = emptyList()
        for (it in viewers) it.onEnd(this)
        viewers.clear()
        engine.soundsOrNull()?.end(feed)
        if (number == 0) return@hold
        source?.remove(this)
        page?.run("endTrack($number)")
        page = null
    }

    public companion object {
        /** What [kind] says of sound */
        public const val AUDIO: String = "audio"

        /** What [kind] says of pictures */
        public const val VIDEO: String = "video"

        /** The app's own track [id] of the microphone, with what it [asks] of that; [RtcEngine.track] makes it */
        internal fun ofMicrophone(engine: RtcEngine, id: String, number: Int, asks: String) =
            RtcTrack(engine, AUDIO, id, number, "0/$number", asks, null, null, null)

        /** The app's own track [id] of [source]; [RtcEngine.track] makes it */
        internal fun ofSource(engine: RtcEngine, id: String, number: Int, source: RtcVideoSource) =
            RtcTrack(engine, VIDEO, id, number, "0/$number", null, source, null, null).also(source::add)

        /** The other side's track [id], which [ear] plays if it's sound; [page], where it is, calls it [feed] */
        internal fun ofOtherSide(engine: RtcEngine, kind: String, id: String, ear: Ear, feed: String, page: FactoryPage) =
            RtcTrack(engine, kind, id, 0, feed, null, null, ear, page)
    }
}
