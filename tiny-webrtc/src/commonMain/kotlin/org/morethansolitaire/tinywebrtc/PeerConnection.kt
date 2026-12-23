package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Where a [PeerConnection] stands */
public enum class PeerConnectionState {
    /** Not open yet */
    CONNECTING,

    /** Messages can be sent */
    OPEN,

    /** The network dropped, and WebRTC is trying to get the link back by itself */
    INTERRUPTED,

    /** Closed by either side, or failed ([PeerConnection.failure]); it can't open again */
    CLOSED,
}

/** Connecting failed, or the connection was lost */
public class PeerConnectionException(message: String) : Exception(message)

/** A message from the other side */
public sealed interface Message {
    /** A message sent as text */
    public class Text(public val text: String) : Message

    /** A message sent as bytes */
    public class Binary(public val bytes: ByteArray) : Message
}

/**
 * A WebRTC peer connection with one data channel. One side calls [createOffer] and the other [acceptOffer]; the app carries
 * the offer and the answer between them, in any way it likes. Every function can be called from any thread.
 */
public interface PeerConnection {
    /** Where the connection stands */
    public val state: StateFlow<PeerConnectionState>

    /** Why it closed, set before [state] is [PeerConnectionState.CLOSED]; null if it's open or either side closed it */
    public val failure: PeerConnectionException?

    /**
     * The messages the other side sends, which wait in memory until they're collected. If the app runs out of it, the connection closes
     * with a [failure]. Each goes to one collector only. It ends
     * once the connection is closed and every message is collected.
     */
    public val incoming: Flow<Message>

    /** The bytes given to [send] that haven't gone out yet, or 0 once it's closed; wait for it to fall when sending a lot */
    public val bufferedAmount: StateFlow<Long>

    /** The most bytes one message can have; 0 until the connection opens */
    public val maxMessageSize: Long

    /**
     * Makes the channel and returns the offer for the other side's [acceptOffer], an SDP with its ICE candidates in it.
     * @throws PeerConnectionException if the web view or WebRTC fails, or the connection is closed meanwhile
     */
    public suspend fun createOffer(): String

    /**
     * Takes the other side's [offer] and returns the answer for its [acceptAnswer], an SDP with its ICE candidates in it.
     * @throws PeerConnectionException if the offer isn't one, the web view or WebRTC fails, or the connection is closed meanwhile
     */
    public suspend fun acceptOffer(offer: String): String

    /**
     * Takes the other side's [answer] to [createOffer], after which [state] opens or closes.
     * @throws PeerConnectionException if the answer isn't one, which leaves the connection waiting for another
     */
    public suspend fun acceptAnswer(answer: String)

    /**
     * Sends [text]; false, sending nothing, unless the connection is open and [bufferedAmount] has room for it: 16 MB at most.
     * @throws IllegalArgumentException if it's over [maxMessageSize] in UTF-8
     */
    public fun send(text: String): Boolean

    /**
     * Sends [bytes]; false, sending nothing, unless the connection is open and [bufferedAmount] has room for them: 16 MB at most.
     * @throws IllegalArgumentException if they're over [maxMessageSize]
     */
    public fun send(bytes: ByteArray): Boolean

    /**
     * Closes the connection. What was sent still goes out before the web view is freed, unless nothing does for 30 seconds; [state] is
     * [PeerConnectionState.CLOSED] at once. Does nothing the second time.
     */
    public fun close()
}
