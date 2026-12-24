package org.morethansolitaire.tinywebrtc

/**
 * WebRTC data channels with the WebRTC of the system's web view. Make one with `TinyWebRtc(context)` on Android or
 * `TinyWebRtc()` on iOS.
 */
public interface TinyWebRtc {
    /** Whether the device has a web view, which a few Android devices leave out; without one, every connection fails */
    public val isSupported: Boolean

    /** A connection that does nothing until it makes or gets an offer. [PeerConnection.close] it when done, even if it never opens. */
    public fun connect(config: PeerConfig = PeerConfig()): PeerConnection
}

/** [TinyWebRtc] over the pages [newPage] makes */
internal class PageWebRtc(override val isSupported: Boolean, internal val newPage: () -> ScriptPage) : TinyWebRtc {
    override fun connect(config: PeerConfig): PeerConnection = PagePeerConnection(newPage(), config)
}
