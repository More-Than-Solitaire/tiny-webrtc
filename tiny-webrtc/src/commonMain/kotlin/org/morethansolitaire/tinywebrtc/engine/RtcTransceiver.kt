package org.morethansolitaire.tinywebrtc.engine

import kotlin.concurrent.Volatile
import kotlin.jvm.JvmField

/** Which way a line goes, seen from this side */
@EngineApi
public enum class RtcDirection(
    /** What the web calls it */
    internal val web: String,
    /** Whether this side sends in it */
    @JvmField public val sends: Boolean,
    /** Whether this side receives in it */
    @JvmField public val receives: Boolean,
) {
    SEND_RECV("sendrecv", true, true),
    SEND_ONLY("sendonly", true, false),
    RECV_ONLY("recvonly", false, true),
    INACTIVE("inactive", false, false),

    /** The line has ended, and nothing goes through it any more */
    STOPPED("stopped", false, false),
    ;

    internal companion object {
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
@EngineApi
public class RtcEncoding(
    /** What the other side knows it by (`rid`), or empty for the only one */
    @JvmField public val rid: String = "",
    /** Whether it's sent */
    @JvmField public val isActive: Boolean = true,
    /** By how much each side is smaller than the picture, from 1 on */
    @JvmField public val scaleDownBy: Double? = null,
    /** The most bits a second */
    @JvmField public val maxBitrate: Int? = null,
    /** The most pictures a second */
    @JvmField public val maxFrameRate: Int? = null,
    /** The layers in it, by the web's name for them, such as `L1T3` */
    @JvmField public val scalabilityMode: String? = null,
    /** How much it matters in the network, `very-low`, `medium` or `high`, or null for `low`, as WebRTC has it by itself */
    @JvmField public val networkPriority: String? = null,
    /** Whatever the app wants to have back with it */
    @JvmField public val origin: Any? = null,
) {
    /** This as a part of a script, where null takes a limit away again */
    internal fun script(): String {
        val it = StringBuilder("{ active: ").append(isActive)
        if (rid.isNotEmpty()) it.append(", rid: ").append(FactoryPage.quote(rid))
        if (scaleDownBy != null) it.append(", scaleResolutionDownBy: ").append(scaleDownBy)
        it.append(", maxBitrate: ").append(maxBitrate).append(", maxFramerate: ").append(maxFrameRate)
        if (scalabilityMode != null) it.append(", scalabilityMode: ").append(FactoryPage.quote(scalabilityMode))
        if (networkPriority != null) it.append(", networkPriority: ").append(FactoryPage.quote(networkPriority))
        return it.append(" }").toString()
    }
}

/** What sends in an [RtcTransceiver], also while it has no track. Any thread may call this. */
@EngineApi
public class RtcSender internal constructor(
    private val lines: RtcLines,
    /** What the other side finds its track by, which is the id of its first one */
    @JvmField public val id: String,
    transceiver: RtcTransceiver,
    track: RtcTrack?,
    streams: List<String>,
) {
    /** Where it sends, which can be another one than at first, as only the web view knows which one is free */
    @Volatile
    public var transceiver: RtcTransceiver = transceiver
        internal set

    /** What it sends, or null */
    @Volatile
    public var track: RtcTrack? = track
        internal set

    /** The ids of the streams that the track is in for the other side */
    @Volatile
    public var streams: List<String> = streams
        internal set

    /** How it sends the track, as the app wants it; empty if the app never said */
    @Volatile
    public var encodings: List<RtcEncoding> = emptyList()
        internal set

    /** What matters more if the network is slow, by the web's name for that, or null if the app left it open */
    @Volatile
    public var preference: String? = null
        internal set

    /** The tones that still wait */
    @Volatile
    public var tones: String = ""
        internal set

    /** How long each tone is, in ms */
    @Volatile
    public var toneMs: Int = 100
        internal set

    /** How long it's quiet between two tones, in ms */
    @Volatile
    public var gapMs: Int = 50
        internal set

    /** What encrypts, or null; guarded by the [RtcLines] */
    internal var cryptor: RtcCryptor? = null

    /** Whether it can send tones now: once both sides agreed that it sends, if the other takes tones. Never in a connection that encrypts, as tones can't be encrypted. */
    public val takesTones: Boolean get() = lines.takesTones(this)

    /** Sends [track] from now on without a new offer, or nothing if it's null; false if the transceiver has ended or is for something else, or the track is over or the other side's */
    public fun setTrack(track: RtcTrack?): Boolean = lines.setTrack(this, track)

    /** Has the other side see the track in [streams], once there's a new offer */
    public fun setStreams(streams: List<String>): Unit = lines.setStreams(this, streams)

    /**
     * Sends the track in [encodings], and goes by [preference] if the network is slow: `balanced`, `maintain-framerate`, `maintain-resolution` or `maintain-framerate-and-resolution`.
     * False if they aren't as many as there are, which is one if the app never said, or if the transceiver has ended. If the web view refuses it later, [RtcEngine.Events.onProblem] says so.
     */
    public fun setParameters(encodings: List<RtcEncoding>, preference: String?): Boolean = lines.setParameters(this, encodings, preference)

    /**
     * Sends [tones] beside the track, any of 0 to 9, A to D, # and *, and a comma for 2 s without one, each for [toneMs] (40 to 6000) with [gapMs] (30 or more) after it; those that still
     * wait are dropped. False if that can't be, such as in a connection that encrypts, whatever its cryptors do, as tones would go out readable.
     */
    public fun sendTones(tones: String, toneMs: Int, gapMs: Int): Boolean = lines.sendTones(this, tones, toneMs, gapMs)

    /**
     * Encrypts what it sends from now on, whichever track it is, with these [rules]; the one before is out of use.
     * If the connection or the line is over, which can also come by itself, so is the cryptor: nothing goes through it, and it does nothing.
     * @throws IllegalStateException if the connection was made without encryption
     */
    public fun encrypt(rules: RtcCryptorRules): RtcCryptor = lines.seal(transceiver, true, rules)
}

/** A line of a connection for audio or video: what sends in it and what arrives. Any thread may call this. */
@EngineApi
public class RtcTransceiver internal constructor(
    private val lines: RtcLines,
    /** What the page calls it: from 1 on if this side made it, and from -1 down if the other side did */
    internal val key: Int,
    /** What arrives in it, which is there from the start on. The page plays it if it's sound. */
    @JvmField public val remoteTrack: RtcTrack,
    direction: RtcDirection,
) {
    /** Hears when something arrives */
    public fun interface Watcher {
        /** Something arrived for the first time if it [isFirst], or for the first time since it receives again; called on the engine's thread */
        public fun onArrived(isFirst: Boolean)
    }

    /** What sends in it, which is always there */
    @Volatile
    public lateinit var sender: RtcSender
        internal set

    /** What both sides call it, or null before a description with it is set */
    @Volatile
    public var mid: String? = null
        internal set

    /** What this side wants to do in it with the next description */
    @Volatile
    public var direction: RtcDirection = direction
        internal set

    /** What both sides agreed on, or null before they did and once it has ended */
    @Volatile
    public var currentDirection: RtcDirection? = null
        internal set

    /** Whether it has ended */
    @Volatile
    public var isStopped: Boolean = false
        internal set

    /** The ids of the streams that the other side sends in it, or null if it sends nothing */
    @Volatile
    public var remoteStreams: List<String>? = null
        internal set

    /** Whether tones can be sent in it, as the page said last */
    @Volatile
    internal var takesTones = false

    /** Whether something was ever sent in it, as another track gets a line of its own then; guarded by the [RtcLines] */
    internal var wasUsed = false

    /** What decrypts, or null; guarded by the [RtcLines] */
    internal var cryptor: RtcCryptor? = null

    /** See [watch] */
    @Volatile
    internal var watcher: Watcher? = null

    /** Whether it's for sound, and otherwise for pictures */
    public val isAudio: Boolean get() = remoteTrack.kind == RtcTrack.AUDIO

    /** The codecs and the rest that both sides agreed on for it, the one that's sent first; empty before an answer */
    public fun parameters(): RtcParameters = lines.parameters(this)

    /** Has the next description use it this way; false if it has ended */
    public fun setDirection(direction: RtcDirection): Boolean = lines.setDirection(this, direction)

    /**
     * Ends it, for this side at once if [now], and otherwise with the next offer and answer. Where a web view can't end it, it's the same for this side, but the other
     * one only sees it as inactive, and it stays in the descriptions: any line before Chrome 88, and up to Chrome 93 the first of those that share their way.
     */
    public fun stop(now: Boolean): Unit = lines.stop(this, now)

    /**
     * Has the next description name only [codecs] for it, in this order, or all if there are none; false if it has ended. If there's no such codec, [RtcEngine.Events.onProblem] says so.
     * On iOS, H.265 among [codecs] changes nothing: the simulator's web view never sends a whole picture with it, so it's left out until somebody has seen it work on an iPhone.
     */
    public fun prefer(codecs: List<RtcCodec>): Boolean = lines.prefer(this, codecs)

    /**
     * Decrypts what arrives in it from now on, with these [rules]; the one before is out of use.
     * If the connection or the line is over, which can also come by itself, so is the cryptor: nothing goes through it, and it does nothing.
     * @throws IllegalStateException if the connection was made without encryption
     */
    public fun decrypt(rules: RtcCryptorRules): RtcCryptor = lines.seal(this, false, rules)

    /** Tells [watcher] when something arrives in it, or nobody any more if it's null */
    public fun watch(watcher: Watcher?): Unit = lines.watch(this, watcher)
}
