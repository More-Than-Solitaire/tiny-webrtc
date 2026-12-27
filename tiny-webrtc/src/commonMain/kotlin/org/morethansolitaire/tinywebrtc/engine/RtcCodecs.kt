package org.morethansolitaire.tinywebrtc.engine

import kotlin.concurrent.Volatile
import kotlin.jvm.JvmField

/** A codec of the web view, by the web's names */
@EngineApi
public class RtcCodec(
    /** Such as `video/VP8` */
    @JvmField public val mimeType: String,
    /** Its clock, in Hz */
    @JvmField public val clockRate: Int = 0,
    /** How many channels its sound has, or 0 for video */
    @JvmField public val channels: Int = 0,
    /** Its parameters, such as `profile-id=0;x=1`; empty for none */
    @JvmField public val parameters: String = "",
    /** Its number in the packets, or -1 if that isn't agreed on */
    @JvmField public val payloadType: Int = -1,
)

/** What the web view can send, or receive, of audio or video */
@EngineApi
public class RtcCapabilities internal constructor() {
    /** The codecs, in the web view's order */
    @JvmField public val codecs: MutableList<RtcCodec> = ArrayList()

    /** What it can have in the header of each packet, by their addresses */
    @JvmField public val extensions: MutableList<String> = ArrayList()
}

/** What the web view can encode and decode, which only a page can tell */
@EngineApi
public class RtcCodecs internal constructor(private val engine: RtcEngine) {
    /** What a page said, all at once */
    private class Known(val canPrefer: Boolean, val all: Map<String, RtcCapabilities>)

    /** Guards [asked] */
    private val lock = Lock()

    /** The page that was asked, or null if there's none or it's gone */
    private var asked: FactoryPage? = null

    /** What a page said, or null before; it doesn't change any more, as all pages have the same web view */
    @Volatile
    private var known: Known? = null

    /** Whether a page has said it, so that [of] has something */
    public val isKnown: Boolean get() = known != null

    /** Whether a line can prefer some codecs, which web views can from Chrome 76 on; false before [isKnown] */
    public val canPrefer: Boolean get() = known?.canPrefer == true

    /** What can be sent, or received if it's not that it [sends], of audio or video; null before [isKnown] */
    public fun of(sends: Boolean, isAudio: Boolean): RtcCapabilities? = known?.all?.get(name(sends, isAudio))

    /**
     * Asks the engine's page, which opens if there's none, unless it was asked before or another one has answered. [RtcEngine.Events.onCodecs] tells when it has,
     * or that it's gone, and then the next one has to be asked.
     * @throws IllegalStateException if the engine is closed
     */
    public fun ask() {
        if (isKnown) return
        // before the lock, as that takes the engine's
        val page = engine.page()
        lock.hold {
            if (asked === page) return
            asked = page
        }
        page.run("tellCodecs()")
    }

    /** Whether [ask] is waiting for an answer that can still come */
    public val isAsked: Boolean get() = lock.hold { asked }?.isAlive == true

    /** A page said [text]: whether lines can prefer codecs, and then a line for each codec and extension */
    internal fun tell(text: String) {
        val it = Reader(text)
        val canPrefer = it.line() == "true"
        val all = HashMap<String, RtcCapabilities>()
        for (sends in SIDES) for (isAudio in SIDES) all[name(sends, isAudio)] = RtcCapabilities()
        while (!it.isDone) {
            val of = all.getValue(it.word())
            if (it.word() == "extension") {
                of.extensions += it.line()
            } else {
                val clockRate = it.number()
                val channels = it.number()
                of.codecs += RtcCodec(it.word(), clockRate, channels, it.line())
            }
        }
        known = Known(canPrefer, all)
    }

    /** [page] is gone, and with it its answer; returns whether that was awaited */
    internal fun gone(page: FactoryPage): Boolean = lock.hold {
        if (asked !== page) return false
        asked = null
        true
    }

    private companion object {
        /** Both kinds of everything */
        val SIDES = booleanArrayOf(true, false)

        /** What the page calls it */
        fun name(sends: Boolean, isAudio: Boolean) = (if (sends) "send-" else "receive-") + if (isAudio) "audio" else "video"
    }
}
