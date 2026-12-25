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

/** [TinyWebRtc] over the pages [newPage] makes; [cannotEncrypt] says why they aren't to encrypt audio and video, or is null if they may */
internal class PageWebRtc(
    override val isSupported: Boolean,
    private val cannotEncrypt: String? = null,
    internal val newPage: () -> ScriptPage,
) : TinyWebRtc {
    override fun connect(config: PeerConfig): PeerConnection = PagePeerConnection(newPage(), config, cannotEncrypt)
}
