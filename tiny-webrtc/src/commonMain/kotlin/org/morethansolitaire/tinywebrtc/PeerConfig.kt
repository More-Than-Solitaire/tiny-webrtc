package org.morethansolitaire.tinywebrtc

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How a [PeerConnection] finds the other side, and what its main channel is like */
public class PeerConfig(
    /** STUN and TURN servers; with none, only devices that reach each other directly can connect. [PeerConnection.setIceServers] changes them. */
    public val iceServers: List<IceServer> = emptyList(),
    /**
     * [PeerConnection.channel]; only the side that makes the offer decides this, unless it has an [id][ChannelConfig.id], which both give. Null for a
     * call that needs none: this side offers no main channel, and [PeerConnection.state] follows the link to the other side instead, so it doesn't
     * wait for a channel that some servers never open. It takes [audio] or [video] then.
     */
    public val channel: ChannelConfig? = ChannelConfig(),
    /**
     * How long to look for ICE candidates before going on with those found, as a server that never answers would hold it up. Finding the
     * first one can take up to a minute longer.
     */
    public val gatheringTimeout: Duration = 2.seconds,
    /**
     * Whether to return offers and answers at once, without waiting for ICE candidates, and hand those over in
     * [PeerConnection.candidates] as they're found. [gatheringTimeout] isn't used then.
     */
    public val trickle: Boolean = false,
    /**
     * How long an ICE restart has to get the connection back once the other side can't be reached any more, which takes the
     * [offers][PeerConnection.offers] of either side. Until then it's [PeerConnectionState.INTERRUPTED], or still
     * [PeerConnectionState.CONNECTING], and then it closes, as it does at once with 0.
     */
    public val restartTimeout: Duration = Duration.ZERO,
    /** Which ways to the other side may be used */
    public val iceTransportPolicy: IceTransportPolicy = IceTransportPolicy.ALL,
    /** Plays the other side's audio, and can send the microphone, if it isn't null; there's none unless the side that makes the first offer has it too */
    public val audio: AudioConfig? = null,
    /** The same for video: receives it in [PeerConnection.remoteVideo], and can send the camera */
    public val video: VideoConfig? = null,
    /** Encrypts [audio] and [video] from this device to the others', if it isn't null; that can't be done with [VideoCodec.AV1], nor with sound but for [AudioCodec.OPUS], dial tones or [layers][VideoConfig.layers] */
    public val encryption: EncryptionConfig? = null,
) {
    init {
        require(channel != null || audio != null || video != null) { "A connection needs a channel, audio or video" }
        require(encryption == null || audio != null || video != null) { "Only audio and video are encrypted, and there's neither" }
        require(encryption == null || audio?.codecs.orEmpty().all { it == AudioCodec.OPUS }) { "Only OPUS can be encrypted" }
        require(encryption == null || audio?.tones != true) { "Dial tones can't be encrypted" }
        require(encryption == null || video?.layers == null) { "A video in several sizes can't be encrypted yet" }
        require(encryption == null || VideoCodec.AV1 !in video?.codecs.orEmpty()) { "AV1 can't be encrypted" }
        channel?.checkAnnounced()
    }
}

/**
 * Has a [PeerConnection] play the other side's audio. This and [VideoConfig] are classes that only the app makes, so that one that never does
 * gets none of the code for it: R8 leaves out what nothing can use.
 */
public class AudioConfig(
    /** Whether it can also send the microphone, once the app starts it with [PeerConnection.startMicrophone] */
    public val microphone: Boolean = false,
    /** How many [tracks][PeerConnection.remoteAudios] it plays at once, from 1 to 32; the others in an offer are turned down, so nothing arrives for them */
    public val maxIncoming: Int = 1,
    /**
     * Whether it can also send the app's own sound, with [PeerConnection.sendSound], which takes no permission. If it sends video too, the other
     * side gets the pictures a little later on Android, so that the sound fits.
     */
    public val sound: Boolean = false,
    /** Whether it can also send dial tones, with [PeerConnection.sendTones], which takes no permission. Only for apps that dial, as it costs battery; see there */
    public val tones: Boolean = false,
    /**
     * The formats this side would like, the best first, or null to leave it to the web view, as most apps should. It sends with the first one that the other side takes too, and asks the other side to do the same,
     * which goes by its own list if it has one. That's only a preference, **no way to rule a format out**: the others come after these, so that a call never
     * fails for it. [ConnectionStats.audioCodec] says what's really sent.
     */
    public val codecs: List<AudioCodec>? = null,
    /**
     * The most bits a second this side sends at first, from 10,000 on, or null to leave it to WebRTC, which gives a voice some 30,000 and [PeerConnection.sendSound]
     * up to 128,000. [PeerConnection.limitAudio] changes it. Only [AudioCodec.OPUS] can do with less than its usual rate.
     */
    public val maxBitrate: Int? = null,
    /**
     * Whether the app can have the sound as samples, with [AudioTrack.samples] and [PeerConnection.microphoneSamples], such as to record or analyze it. That
     * takes Chrome 66 or iOS 14.5; without this, the connection is the same.
     */
    public val samples: Boolean = false,
) {
    init {
        checkIncoming(maxIncoming)
        checkBitrate(maxBitrate)
    }
}

/** Has a [PeerConnection] receive the other side's video, for the app to show */
public class VideoConfig(
    /** Whether it can also send the camera, once the app starts it with [PeerConnection.startCamera] */
    public val camera: Boolean = false,
    /** How many [videos][PeerConnection.remoteVideos] it receives at once, from 1 to 32; the others in an offer are turned down, so nothing arrives for them */
    public val maxIncoming: Int = 1,
    /** Whether it can also send the app's own pictures, with [PeerConnection.sendPictures], which takes no permission */
    public val pictures: Boolean = false,
    /**
     * The formats this side would like, the best first, or null to leave it to the web view, as most apps should. It sends with the first one that the other side takes too, and asks the other side to do the same,
     * which goes by its own list if it has one. That's only a preference, **no way to rule a format out**: the others come after these, so that a call never
     * fails for it, and if no picture comes out of the device's encoder for one, this side goes on with the next after some seconds.
     * [ConnectionStats.videoCodec] says what's really sent.
     */
    public val codecs: List<VideoCodec>? = null,
    /** The most bits a second this side sends at first, from 10,000 on, or null for as many as WebRTC finds room for; [PeerConnection.limitVideo] changes it */
    public val maxBitrate: Int? = null,
    /**
     * The sizes this side sends its video in at the same time (simulcast), up to 3 and the largest first, so that a call server can hand each person the one that fits; null
     * for one. A side that takes only one, such as another app with this library, gets the first. If a server's offer names those it wants, the ones with the same [name][VideoLayer.name] are sent. A web view that's too old
     * for it ([MediaSupport.layers]) sends the first only, and the log says so.
     */
    public val layers: List<VideoLayer>? = null,
) {
    init {
        checkIncoming(maxIncoming)
        checkBitrate(maxBitrate)
        layers?.let(::checkLayers)
    }
}

/** Throws an [IllegalArgumentException] if a video can't be sent in these sizes together */
private fun checkLayers(layers: List<VideoLayer>) {
    require(layers.size in 1..3) { "There can be 1 to 3 layers, and it's ${layers.size}" }
    require(layers.map { it.name }.distinct().size == layers.size) { "Each layer needs a name of its own" }
    require(layers.zipWithNext().all { (larger, smaller) -> larger.scaleDownBy <= smaller.scaleDownBy }) {
        "The largest layer has to be the first"
    }
}

/** One of the sizes a video is sent in ([VideoConfig.layers]) */
public class VideoLayer(
    /** What the server knows it by (`rid`): up to 16 letters and digits, such as LiveKit's `f`, `h` and `q` for the full, half and quarter size */
    public val name: String,
    /** By how much the picture is less wide and less high than what the app gives, from 1 to 100 */
    public val scaleDownBy: Double = 1.0,
    /** The most bits a second for it, from 10,000 on, or null to leave it to WebRTC; [VideoConfig.maxBitrate] is for all together */
    public val maxBitrate: Int? = null,
) {
    init {
        require(name.length in 1..16 && name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }) {
            "A layer's name can have up to 16 letters and digits, and it's $name"
        }
        require(scaleDownBy in 1.0..100.0) { "scaleDownBy must be from 1 to 100, and it's $scaleDownBy" }
        checkBitrate(maxBitrate)
    }
}

/** Throws an [IllegalArgumentException] if a connection can't receive that [many] tracks of a kind */
private fun checkIncoming(many: Int) = require(many in 1..32) { "maxIncoming must be from 1 to 32, and it's $many" }

/** Throws an [IllegalArgumentException] if WebRTC can't keep to [most] bits a second; null is for no limit */
internal fun checkBitrate(most: Int?) =
    require(most == null || most >= LEAST_BITRATE) { "A limit must be at least $LEAST_BITRATE bits a second, and it's $most" }

/** The least bits a second there can be for a limit, as WebRTC can't make anything of use with less */
private const val LEAST_BITRATE = 10_000

/** Which ways to the other side a [PeerConnection] may use */
public enum class IceTransportPolicy {
    /** Any that works, straight to the other side if possible */
    ALL,

    /**
     * Only TURN servers, so the other side never sees this device's address. If none of [PeerConfig.iceServers] gives a way, the
     * connection closes with a [PeerConnection.failure].
     */
    RELAY,
}

/** A STUN or TURN server */
public class IceServer(
    /** Its addresses, such as `stun:stun.example.com:3478` or `turn:turn.example.com?transport=tcp` */
    public val urls: List<String>,
    /** The TURN user, or null for STUN */
    public val username: String? = null,
    /** The TURN password, or null for STUN */
    public val credential: String? = null,
) {
    /** A server with one address */
    public constructor(url: String, username: String? = null, credential: String? = null) : this(listOf(url), username, credential)
}

/**
 * A data channel. It's reliable unless [maxRetransmits] or [maxPacketLifeTimeMs] is set, and only one of them can be.
 */
public class ChannelConfig(
    /**
     * The channel's name, which the other side sees; several channels can have the same. It can have 65,524 bytes in UTF-8 together with
     * [protocol], or 65,535 each if the channel has an [id], as neither is sent then.
     */
    public val label: String = "data",
    /** Whether messages arrive in the order they were sent */
    public val ordered: Boolean = true,
    /** How often a lost message is sent again before giving up on it, or null for no limit */
    public val maxRetransmits: Int? = null,
    /** How long a lost message is sent again before giving up on it, in ms, or null for no limit */
    public val maxPacketLifeTimeMs: Int? = null,
    /** The subprotocol, for the other side to read; empty for none */
    public val protocol: String = "",
    /**
     * The channel's id, from 0 to 65,534, if both sides agreed on one, as some other WebRTC libraries need; null for a channel that's
     * announced to the other side, whose id WebRTC picks. Both sides open one with an id, before the first offer or answer: with
     * [PeerConnection.openChannel], or as [PeerConfig.channel]. Old web views, such as Chrome 124, only take ids up to 1,023, and the
     * connection fails with a higher one.
     */
    public val id: Int? = null,
) {
    init {
        require(maxRetransmits == null || maxPacketLifeTimeMs == null) { "Set maxRetransmits or maxPacketLifeTimeMs, not both" }
        require((maxRetransmits ?: 0) in 0..MAX_UNSIGNED_SHORT) { "maxRetransmits must be from 0 to $MAX_UNSIGNED_SHORT" }
        require(label.encodeToByteArray().size <= MAX_UNSIGNED_SHORT) { "label must have at most $MAX_UNSIGNED_SHORT bytes" }
        require(protocol.encodeToByteArray().size <= MAX_UNSIGNED_SHORT) { "protocol must have at most $MAX_UNSIGNED_SHORT bytes" }
        require((id ?: 0) in 0..MAX_ID) { "id must be from 0 to $MAX_ID" }
        require((maxPacketLifeTimeMs ?: 0) in 0..MAX_UNSIGNED_SHORT) { "maxPacketLifeTimeMs must be from 0 to $MAX_UNSIGNED_SHORT" }
    }

    /** Throws an [IllegalArgumentException] if the other side has to be told of this channel, and may not take its label and protocol */
    internal fun checkAnnounced() =
        require(id != null || label.encodeToByteArray().size + protocol.encodeToByteArray().size <= MAX_ANNOUNCED) {
            "label and protocol must have at most $MAX_ANNOUNCED bytes together"
        }

    private companion object {
        /**
         * The most bytes a label and a protocol can have together to be sent, with 12 more, in a message that every web view takes. Chrome 69
         * loses a longer one, and newer ones close the channel if the other side takes no more.
         */
        const val MAX_ANNOUNCED = 65_524

        /** The most either limit, and the bytes of either text, can be: each is an unsigned short, which would wrap around */
        const val MAX_UNSIGNED_SHORT = 65_535

        /** The highest [id] there can be, as WebRTC keeps the last one for itself */
        const val MAX_ID = 65_534
    }
}
