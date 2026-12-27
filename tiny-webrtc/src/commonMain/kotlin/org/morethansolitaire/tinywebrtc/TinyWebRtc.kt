package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * WebRTC data channels with the WebRTC of the system's web view. Make one with `TinyWebRtc(context)` on Android or
 * `TinyWebRtc()` on iOS.
 */
public interface TinyWebRtc {
    /** Whether the device has a web view, which a few Android devices leave out; without one, every connection fails */
    public val isSupported: Boolean

    /**
     * A connection that does nothing until it makes or gets an offer. From then on it goes on until it's [PeerConnectionState.CLOSED], even if the app
     * keeps no reference to it, so [PeerConnection.close] it when done, even if it never opens: one that's forgotten keeps a web view.
     */
    public fun connect(config: PeerConfig = PeerConfig()): PeerConnection

    /**
     * What this device's web view can do with audio and video, which only changes when the system updates it. It takes a web view for a moment.
     * @throws PeerConnectionException if there's no web view, or it doesn't answer within 10 seconds, as when the system paused it
     */
    public suspend fun mediaSupport(): MediaSupport
}

/** [TinyWebRtc] over the pages [newPage] makes; [cannotEncrypt] says why they aren't to encrypt audio and video, or is null if they may */
internal class PageWebRtc(
    override val isSupported: Boolean,
    private val cannotEncrypt: String? = null,
    internal val newPage: () -> ScriptPage,
) : TinyWebRtc {
    override fun connect(config: PeerConfig): PeerConnection = PagePeerConnection(newPage(), config, cannotEncrypt)

    override suspend fun mediaSupport(): MediaSupport {
        val page = newPage()
        val answer = CompletableDeferred<MediaSupport>()
        val listener =
            object : ScriptPageListener {
                override fun onPosted(text: String) {
                    val event = PeerPage.decode(text)
                    if (event.type == "support") answer.complete(PeerPage.support(event.value))
                }

                override fun onGone(reason: String) {
                    answer.completeExceptionally(PeerConnectionException(reason))
                }
            }
        try {
            page.load(PeerPage.SUPPORT, PageSetup(), listener)
            return withTimeoutOrNull(SUPPORT_MS) { answer.await() } ?: throw PeerConnectionException("The web view doesn't answer")
        } finally {
            page.close(afterMs = 0)
        }
    }

    private companion object {
        /** How long the web view has to say what it can do, in ms */
        const val SUPPORT_MS = 10_000L
    }
}
