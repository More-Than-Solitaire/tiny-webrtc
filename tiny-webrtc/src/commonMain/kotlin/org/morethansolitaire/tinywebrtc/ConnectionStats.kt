package org.morethansolitaire.tinywebrtc

import kotlin.time.Duration

/** What [PeerConnection.stats] found out about a connection at one moment; null is for what isn't known */
public class ConnectionStats(
    /** How messages get to the other side, or null while there's no link */
    public val route: Route? = null,
    /** How long the network last took to the other side and back, which WebRTC measures every few seconds, or null before it did */
    public val roundTripTime: Duration? = null,
    /** The bytes sent since the start, with all that WebRTC adds to the messages, or null if the web view doesn't say */
    public val bytesSent: Long? = null,
    /** The bytes received since the start, with all that WebRTC adds to the messages, or null if the web view doesn't say */
    public val bytesReceived: Long? = null,
    /** What went through each open channel; one that isn't in here isn't open, or the web view doesn't say */
    public val channels: Map<DataChannel, ChannelStats> = emptyMap(),
    /** The other side's audio, the first if there are several, or null if [PeerConfig.audio] doesn't ask for it or the other side has none */
    public val audio: AudioStats? = null,
    /** Each of [PeerConnection.remoteAudios], in that order */
    public val audioTracks: Map<AudioTrack, AudioStats> = emptyMap(),
    /** What this side's video is sent with, or null if none went out yet or it's one that isn't in [VideoCodec] */
    public val videoCodec: VideoCodec? = null,
    /** What this side's audio is sent with, or null if none went out yet or it's one that isn't in [AudioCodec] */
    public val audioCodec: AudioCodec? = null,
)

/** The other side's audio at one moment */
public class AudioStats(
    /** How loud it's played, from 0 to 1, which [PeerConnection.volume] and [AudioTrack.volume] are part of */
    public val level: Double,
    /**
     * Whether it's playing; the system can pause it, as iOS does while another connection plays. It doesn't tell whether anyone can hear it: it
     * can be true though the web view's sound hangs.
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
