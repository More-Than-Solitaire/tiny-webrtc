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
    /** What pages call what there is to see of it; null for sound */
    @JvmField internal val feed: String?,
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

    /** Shows a track */
    internal interface Viewer {
        /** Is to show [track], which is in [page]. It mustn't wait for anything. */
        fun show(track: RtcTrack, page: FactoryPage)

        /** Isn't to show [track] any more */
        fun leave(track: RtcTrack)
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

    /** Has [viewer] show it, also in the next page if this one goes, unless the track is over */
    @JvmName("addViewer")
    internal fun addViewer(viewer: Viewer) = lock.hold {
        if (isEnded) return@hold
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
        viewers.clear()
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
            RtcTrack(engine, AUDIO, id, number, null, asks, null, null, null)

        /** The app's own track [id] of [source]; [RtcEngine.track] makes it */
        internal fun ofSource(engine: RtcEngine, id: String, number: Int, source: RtcVideoSource) =
            RtcTrack(engine, VIDEO, id, number, "0/$number", null, source, null, null).also(source::add)

        /** The other side's track [id], which [ear] plays if it's sound; [page], where it is, calls its pictures [feed] */
        internal fun ofOtherSide(engine: RtcEngine, kind: String, id: String, ear: Ear, feed: String?, page: FactoryPage) =
            RtcTrack(engine, kind, id, 0, feed, null, null, ear, page)
    }
}
