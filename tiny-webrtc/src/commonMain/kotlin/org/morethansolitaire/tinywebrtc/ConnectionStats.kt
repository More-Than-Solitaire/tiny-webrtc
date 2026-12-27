package org.morethansolitaire.tinywebrtc

import kotlin.time.Duration

/** What [PeerConnection.stats] found out about a connection at one moment; null is for what isn't known */
public class ConnectionStats internal constructor(
    /** How messages get to the other side, or null while there's no link */
    public val route: Route?,
    /** How long the network last took to the other side and back, which WebRTC measures every few seconds, or null before it did */
    public val roundTripTime: Duration?,
    /** The bytes sent since the start, with all that WebRTC adds to the messages, or null if the web view doesn't say */
    public val bytesSent: Long?,
    /** The bytes received since the start, with all that WebRTC adds to the messages, or null if the web view doesn't say */
    public val bytesReceived: Long?,
    /** What went through each open channel; one that isn't in here isn't open, or the web view doesn't say */
    public val channels: Map<DataChannel, ChannelStats>,
    /** The other side's audio, the first if there are several, or null if [PeerConfig.audio] doesn't ask for it or the other side has none */
    public val audio: AudioStats?,
    /** Each of [PeerConnection.remoteAudios], in that order */
    public val audioTracks: Map<AudioTrack, AudioStats>,
    /** The names of what this side sends with, as `codec VIDEO VP8`. They're only looked up when the app asks, so that one that never does has no code for codecs. */
    private val codecs: List<String>,
) {
    public constructor(
        route: Route? = null,
        roundTripTime: Duration? = null,
        bytesSent: Long? = null,
        bytesReceived: Long? = null,
        channels: Map<DataChannel, ChannelStats> = emptyMap(),
        audio: AudioStats? = null,
        audioTracks: Map<AudioTrack, AudioStats> = emptyMap(),
        videoCodec: VideoCodec? = null,
        audioCodec: AudioCodec? = null,
    ) : this(
        route,
        roundTripTime,
        bytesSent,
        bytesReceived,
        channels,
        audio,
        audioTracks,
        listOfNotNull(videoCodec?.let { "codec VIDEO ${it.name}" }, audioCodec?.let { "codec AUDIO ${it.name}" }),
    )

    /** What this side's video is sent with, or null if none went out yet or it's one that isn't in [VideoCodec] */
    public val videoCodec: VideoCodec? get() = VideoCodec.entries.find { "codec VIDEO ${it.name}" in codecs }

    /** What this side's audio is sent with, or null if none went out yet or it's one that isn't in [AudioCodec] */
    public val audioCodec: AudioCodec? get() = AudioCodec.entries.find { "codec AUDIO ${it.name}" in codecs }
}

/** The other side's audio at one moment */
public class AudioStats(
    /** How loud it's played, from 0 to 1, which [PeerConnection.volume] and [AudioTrack.volume] are part of */
    public val level: Double,
    /**
     * Whether it's playing; the system can pause it, as iOS does while another connection plays, and on Android the web view can have no sound output left for it. It doesn't tell whether anyone can
     * hear it.
     */
    public val isPlaying: Boolean,
)

/** What went through a [DataChannel] since it opened */
public class ChannelStats(
    /** The bytes of the messages sent */
    public val bytesSent: Long,
    /** The bytes of the messages received */
    public val bytesReceived: Long,
)

/** How messages get to the other side, as far as this side's web view can tell; the other side can see it differently */
public enum class Route {
    /**
     * Straight to the other device, with no sign of a router that changes addresses (NAT). That's mostly on the same network, but not
     * for sure: with IPv6 there's no NAT across the internet either, and web views, above all on iOS, don't always notice one.
     */
    DIRECT,

    /** Straight to the other device, through a router that changes addresses (NAT), so mostly across the internet */
    THROUGH_NAT,

    /** Through a TURN server, of either side */
    RELAYED,
}
