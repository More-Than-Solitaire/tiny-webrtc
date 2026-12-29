package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * One of a [PeerConnection]'s data channels: messages in it keep their order, and don't wait for those in other channels.
 * Every function can be called from any thread.
 */
public interface DataChannel {
    /** Its name, protocol and reliability, as the side that opened it chose; for [PeerConnection.channel] of the answering side, once it opens */
    public val config: ChannelConfig

    /** Where the channel stands; [PeerConnectionState.INTERRUPTED] while the connection is */
    public val state: StateFlow<PeerConnectionState>

    /**
     * Why it closed, set before [state] is [PeerConnectionState.CLOSED]; null if it's open or either side closed it. It isn't null if the other side
     * closed it before this one was ready, which can happen right after connecting, or ended the connection without closing it, as this library does if it gives up on
     * a bad line, or if its app ends: what was sent in it may be lost then. Of the second, only this library's other side can be told.
     */
    public val failure: PeerConnectionException?

    /**
     * The messages the other side sends in this channel, which wait in memory until they're collected. If the app runs out of it, the
     * connection closes with a [failure]. Each goes to one collector only. It ends once the channel is closed and every message is
     * collected.
     */
    public val incoming: Flow<Message>

    /** The bytes given to [send] that haven't gone out yet, or 0 once it's closed; wait for it to fall when sending a lot */
    public val bufferedAmount: StateFlow<Long>

    /**
     * Sends [text]; false, sending nothing, unless the channel is open and [bufferedAmount] has room for it: 16 MB at most.
     * @throws IllegalArgumentException if it's over [PeerConnection.maxMessageSize] in UTF-8
     */
    public fun send(text: String): Boolean

    /**
     * Sends [bytes]; false, sending nothing, unless the channel is open and [bufferedAmount] has room for them: 16 MB at most.
     * @throws IllegalArgumentException if they're over [PeerConnection.maxMessageSize]
     */
    public fun send(bytes: ByteArray): Boolean

    /**
     * Closes the channel, and the connection if it was the last. [state] is [PeerConnectionState.CLOSED] at once, and the
     * other side's once it has everything that was sent, or can't get it any more; see [PeerConnection.close]. Does nothing the second time.
     */
    public fun close()
}
