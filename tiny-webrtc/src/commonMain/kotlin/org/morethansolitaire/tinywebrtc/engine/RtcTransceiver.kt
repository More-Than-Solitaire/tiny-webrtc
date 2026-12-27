package org.morethansolitaire.tinywebrtc.engine

import kotlin.concurrent.Volatile
import kotlin.jvm.JvmField

/** Which way a line goes, seen from this side */
internal enum class RtcDirection(
    /** What the web calls it */
    @JvmField val web: String,
    /** Whether this side sends in it */
    @JvmField val sends: Boolean,
    /** Whether this side receives in it */
    @JvmField val receives: Boolean,
) {
    SEND_RECV("sendrecv", true, true),
    SEND_ONLY("sendonly", true, false),
    RECV_ONLY("recvonly", false, true),
    INACTIVE("inactive", false, false),

    /** The line has ended, and nothing goes through it any more */
    STOPPED("stopped", false, false),
    ;

    companion object {
        /** The one in which this side [sends] and [receives], or not */
        fun of(sends: Boolean, receives: Boolean): RtcDirection = if (sends) {
            if (receives) SEND_RECV else SEND_ONLY
        } else {
            if (receives) RECV_ONLY else INACTIVE
        }

        /** The one that the web calls [web], or null if there's none */
        fun of(web: String): RtcDirection? {
            // the list that `entries` makes brings 3.5 KB of Kotlin's own classes along
            for (it in values()) if (it.web == web) return it
            return null
        }
    }
}

/** One of the ways a sender sends its track, such as one of several sizes at once. What's null is left to the web view. */
internal class RtcEncoding(
    /** What the other side knows it by (`rid`), or empty for the only one */
    @JvmField val rid: String,
    /** Whether it's sent */
    @JvmField val isActive: Boolean,
    /** By how much each side is smaller than the picture, from 1 on */
    @JvmField val scaleDownBy: Double?,
    /** The most bits a second */
    @JvmField val maxBitrate: Int?,
    /** The most pictures a second */
    @JvmField val maxFrameRate: Int?,
    /** The layers in it, by the web's name for them, such as `L1T3` */
    @JvmField val scalabilityMode: String?,
    /** How much it matters in the network, by the web's name for that, or null for `low`, as WebRTC has it by itself */
    @JvmField val networkPriority: String?,
    /** Whatever the caller wants to have back with it */
    @JvmField val origin: Any?,
) {
    /** This as a part of a script, where null takes a limit away again */
    fun script(): String {
        val it = StringBuilder("{ active: ").append(isActive)
        if (rid.isNotEmpty()) it.append(", rid: ").append(FactoryPage.quote(rid))
        if (scaleDownBy != null) it.append(", scaleResolutionDownBy: ").append(scaleDownBy)
        it.append(", maxBitrate: ").append(maxBitrate).append(", maxFramerate: ").append(maxFrameRate)
        if (scalabilityMode != null) it.append(", scalabilityMode: ").append(FactoryPage.quote(scalabilityMode))
        if (networkPriority != null) it.append(", networkPriority: ").append(FactoryPage.quote(networkPriority))
        return it.append(" }").toString()
    }
}

/** What sends in a line. Only [RtcLines] changes it. */
internal class RtcSender(
    /** What the other side finds its track by */
    @JvmField val id: String,
    line: RtcTransceiver,
    track: RtcTrack?,
    streams: List<String>,
) {
    /** The line, which can be another one than it was at first, as only the web view knows which one is free */
    @Volatile
    var line: RtcTransceiver = line
        internal set

    /** What it sends, or null */
    @Volatile
    var track: RtcTrack? = track
        internal set

    /** The ids of the streams that the track is in for the other side */
    @Volatile
    var streams: List<String> = streams
        internal set

    /** How it sends the track, as the app wants it */
    @Volatile
    var encodings: List<RtcEncoding> = emptyList()
        internal set

    /** What matters more if the network is slow, by the web's name for that, or null if the app left it open */
    @Volatile
    var preference: String? = null
        internal set

    /** The tones that still wait */
    @Volatile
    var tones = ""
        internal set

    /** How long each tone is, in ms */
    @Volatile
    var toneMs = 100
        internal set

    /** How long it's quiet between two tones, in ms */
    @Volatile
    var gapMs = 50
        internal set
}

/** A line of a connection, which the web calls a transceiver: what sends in it and what arrives. Only [RtcLines] changes it. */
internal class RtcTransceiver(
    /** What the page calls it: from 1 on if this side made it, and from -1 down if the other side did */
    @JvmField val key: Int,
    /** What arrives in it */
    @JvmField val theirs: RtcTrack,
    direction: RtcDirection,
) {
    /** Hears when something arrives */
    fun interface Watcher {
        /** Something arrived for the first time if it [isFirst], or for the first time since the line receives again; called on the engine's thread */
        fun onArrived(isFirst: Boolean)
    }

    /** What sends in it */
    @Volatile
    lateinit var sender: RtcSender
        internal set

    /** What both sides call it, or null before a description with it is set */
    @Volatile
    var mid: String? = null
        internal set

    /** What this side wants to do in it with the next description */
    @Volatile
    var direction: RtcDirection = direction
        internal set

    /** What both sides agreed on, or null before they did and once it has ended */
    @Volatile
    var now: RtcDirection? = null
        internal set

    /** Whether it has ended */
    @Volatile
    var isStopped = false
        internal set

    /** The ids of the streams that the other side sends in it, or null if it sends nothing */
    @Volatile
    var streams: List<String>? = null
        internal set

    /** Whether tones can be sent in it, as the page said last */
    @Volatile
    internal var takesTones = false

    /** Whether something was ever sent in it, as another track gets a line of its own then; guarded by the [RtcLines] */
    internal var wasUsed = false

    /** See [RtcLines.watch] */
    @Volatile
    internal var watcher: Watcher? = null

    /** Whether it's for sound, and otherwise for pictures */
    val isAudio: Boolean get() = theirs.kind == RtcTrack.AUDIO
}
