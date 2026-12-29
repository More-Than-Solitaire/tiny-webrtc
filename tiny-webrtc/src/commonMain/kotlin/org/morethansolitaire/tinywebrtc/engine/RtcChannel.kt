package org.morethansolitaire.tinywebrtc.engine

import kotlin.concurrent.Volatile
import kotlin.jvm.JvmField

/** What a channel can be, in the order in which that comes */
@EngineApi
public enum class RtcChannelState { CONNECTING, OPEN, CLOSING, CLOSED }

/** A channel for messages in [connection], which the page calls [key]. Any thread may call this. */
@EngineApi
public class RtcChannel internal constructor(
    private val connection: RtcConnection,
    internal val key: Int,
    /** Its name */
    @JvmField public val label: String,
    /** The id both sides agreed on, or null if WebRTC chooses one */
    private val agreedId: Int?,
) {
    /** Hears what happens in it; called on the engine's thread */
    public interface Listener {
        /** It's [state] now; [RtcChannel.state] can be further by then */
        public fun onState(state: RtcChannelState)

        /** [bytes] more went out */
        public fun onSent(bytes: Long)

        /** [data] arrived, which is a text in UTF-8 if it [isText] */
        public fun onMessage(data: ByteArray, isText: Boolean)
    }

    /** A message that waits for a listener */
    private class Message(val data: ByteArray, val isText: Boolean)

    /** Guards what isn't only used on the engine's thread, and that messages go out in the order they're counted */
    private val lock = Lock()

    /** Who hears what happens */
    private var listener: Listener? = null

    /** What the listener was told last; only used on the engine's thread */
    private var told = RtcChannelState.CONNECTING

    /** Whether the app closed it, and wants no more messages */
    private var isClosedHere = false

    /** Whether the other side closed it, and takes no more messages */
    private var isClosedThere = false

    /** Whether the app gave it up */
    private var isReleased = false

    /** How many bytes the app sent */
    private var given = 0L

    /** How many of them went out */
    private var sent = 0L

    /** The most a message can have, in bytes */
    private var most = 0L

    /** The messages that wait for a listener; only used on the engine's thread */
    private val waiting = ArrayDeque<Message>()

    /** How many bytes they have */
    private var waitingBytes = 0L

    /** What it is */
    @Volatile
    public var state: RtcChannelState = RtcChannelState.CONNECTING
        private set

    /** Its id, or -1 while there's none */
    @Volatile
    public var id: Int = agreedId ?: -1
        internal set

    /** How many bytes wait for the network */
    public val bufferedAmount: Long get() = lock.hold { if (state == RtcChannelState.CLOSED) 0 else given - sent }

    /** Has [listener] hear what happens, instead of the one before it; first come the messages that nobody has seen. With null, they wait for the next one. */
    public fun listen(listener: Listener?) {
        lock.hold { this.listener = listener }
        if (listener != null) connection.thread.post(::deliver)
    }

    /** Closes it, once what was sent is out */
    public fun close() {
        lock.hold {
            if (isReleased || state >= RtcChannelState.CLOSING) return
            state = RtcChannelState.CLOSING
            isClosedHere = true
        }
        connection.thread.post { change(RtcChannelState.CLOSING) }
        connection.run("closeChannel($key)")
    }

    /** Sends [text]; see the other one */
    public fun send(text: String): Boolean {
        val size = text.encodeToByteArray().size
        return send("send($key, ${FactoryPage.quote(text)}, $size)", size)
    }

    /**
     * Sends [bytes]; false if it wasn't sent, as the channel isn't open, too much waits already, it's larger than the other side takes, or it's empty and the web view is so old
     * that it would lose it
     */
    public fun send(bytes: ByteArray): Boolean = send("sendBytes($key, '${encodeBase64(bytes)}', ${bytes.size})", bytes.size)

    /** Runs [script], which sends a message of [size] bytes, if it can be sent */
    private fun send(script: String, size: Int): Boolean {
        val problem =
            lock.hold {
                if (state != RtcChannelState.OPEN || isClosedThere) return false
                when {
                    size > most -> "it has $size bytes, which is over the other side's limit of $most"

                    size == 0 && connection.losesEmpty -> "this old web view would lose a message with nothing in it"

                    given - sent + size > MOST_WAITING -> return false

                    else -> {
                        given += size
                        connection.run(script)
                        return true
                    }
                }
            }
        connection.tellProblem("A message wasn't sent, as $problem")
        return false
    }

    /** The app gives it up: nobody hears of it any more, but it goes on until the connection or the other side closes it */
    public fun release() {
        lock.hold {
            isReleased = true
            listener = null
        }
        connection.thread.post(waiting::clear)
    }

    /** It can be used from now on, for messages of up to [most] bytes; on the engine's thread */
    internal fun opened(most: Long) {
        val isLate =
            lock.hold {
                this.most = most
                state != RtcChannelState.CONNECTING
            }
        if (!isLate) change(RtcChannelState.OPEN)
        deliver()
    }

    /** The other side closed it, though messages may still come; so the app can't send any more, but is only told once they're here */
    internal fun closingThere() = lock.hold { isClosedThere = true }

    /** It has ended; on the engine's thread */
    internal fun closed() {
        change(RtcChannelState.CLOSING)
        change(RtcChannelState.CLOSED)
        if (agreedId != null) connection.freeId(agreedId)
    }

    /** Makes it [to], unless that's past, and tells the listener; on the engine's thread */
    private fun change(to: RtcChannelState) {
        if (to <= told) return
        val listener =
            lock.hold {
                if (to > state) state = to
                listener
            }
        told = to
        listener?.onState(to)
    }

    /** [total] bytes went out since it opened; on the engine's thread */
    internal fun sent(total: Long) {
        var more = 0L
        val listener =
            lock.hold {
                more = total - sent
                if (more <= 0) return
                sent = total
                listener
            }
        listener?.onSent(more)
    }

    /** [data] arrived, which is a text if it [isText]; on the engine's thread */
    internal fun received(data: ByteArray, isText: Boolean) {
        if (lock.hold { isReleased || isClosedHere }) return
        waiting += Message(data, isText)
        waitingBytes += data.size
        deliver()
        if (waitingBytes <= MOST_WAITING) return
        connection.tellProblem("A channel was closed, as 16 MB of messages wait and nobody listens")
        waiting.clear()
        waitingBytes = 0
        close()
    }

    /** Hands the messages that wait to the listener, if there's one; on the engine's thread */
    private fun deliver() {
        while (waiting.isNotEmpty()) {
            val listener = lock.hold { listener } ?: return
            val it = waiting.removeFirst()
            waitingBytes -= it.data.size
            listener.onMessage(it.data, it.isText)
        }
    }

    private companion object {
        /** How many bytes can wait, for the network or for a listener; Google's library has the same limits */
        const val MOST_WAITING = 16L * 1024 * 1024
    }
}
