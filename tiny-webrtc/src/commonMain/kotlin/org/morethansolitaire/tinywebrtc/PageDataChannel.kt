package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlin.concurrent.Volatile

/** The channel the page calls [key]; [run] runs a script there, and [maxMessageSize] is the connection's */
internal class PageDataChannel(
    private val key: Int,
    @Volatile override var config: ChannelConfig,
    private val run: (String) -> Unit,
    private val maxMessageSize: () -> Long,
) : DataChannel {
    /** Backs [state] */
    private val _state = MutableStateFlow(PeerConnectionState.CONNECTING)
    override val state: StateFlow<PeerConnectionState> = _state.asStateFlow()

    /** Null while there's no reason, or why the channel ended, which only the first end sets */
    private val end = MutableStateFlow<End?>(null)
    override val failure: PeerConnectionException? get() = end.value?.failure

    /** Backs [incoming]; unlimited, since the page can't be told to wait and a reliable channel mustn't lose messages */
    private val messages = Channel<Message>(Channel.UNLIMITED)
    override val incoming: Flow<Message> = messages.receiveAsFlow()

    /** Counts what's sent; [_bufferedAmount] follows it */
    private val traffic = MutableStateFlow(Traffic(0, 0))

    /** Backs [bufferedAmount] */
    private val _bufferedAmount = MutableStateFlow(0L)
    override val bufferedAmount: StateFlow<Long> = _bufferedAmount.asStateFlow()

    /** Makes [state] [to] if it's [from] */
    fun change(from: PeerConnectionState, to: PeerConnectionState) = _state.update { if (it == from) to else it }

    /** Whether the other side closed the channel, though its last messages may still come; only used by what the page calls, one call at a time */
    var isClosing = false
        private set

    /** The other side closed the channel: nothing can be sent any more, but messages may still come until [end] */
    fun closing() {
        isClosing = true
        _state.value = PeerConnectionState.CLOSED
    }

    /** Keeps [message] for [incoming] */
    fun received(message: Message) {
        messages.trySend(message)
    }

    /** Takes note that [bytes] went out in all since the channel opened */
    fun sent(bytes: Long) = count { Traffic(it.given, maxOf(it.sent, bytes)) }

    /** Ends the channel here for [failure], or because either side closed it if null; false if it had ended already */
    fun end(failure: PeerConnectionException?): Boolean {
        if (end.getAndUpdate { it ?: End(failure) } != null) return false
        _state.value = PeerConnectionState.CLOSED
        messages.close()
        count { Traffic(it.sent, it.sent) }
        return true
    }

    /** Changes [traffic] with [change], and [bufferedAmount] with it */
    private fun count(change: (Traffic) -> Traffic) {
        traffic.update(change)
        publishTraffic()
    }

    /** Makes [bufferedAmount] what [traffic] says */
    private fun publishTraffic() {
        do {
            val now = traffic.value
            // the app can't send after the end, and whoever waits for it mustn't wait forever
            _bufferedAmount.value = if (end.value == null) now.given - now.sent else 0
            // another thread that changed it meanwhile may have written before this one did
        } while (traffic.value !== now)
    }

    override fun send(text: String): Boolean = text.encodeToByteArray().size.let { size -> send(size) { PeerPage.send(key, text, size) } }

    override fun send(bytes: ByteArray): Boolean = send(bytes.size) { PeerPage.send(key, bytes) }

    /** Runs the script that sends a message of [size] bytes, if it can be sent */
    private fun send(size: Int, script: () -> String): Boolean {
        if (_state.value != PeerConnectionState.OPEN) return false
        val most = maxMessageSize()
        require(size <= most) {
            "The message has $size bytes, which is over the other side's limit of $most, see PeerConnection.maxMessageSize"
        }
        do {
            val now = traffic.value
            if (now.given - now.sent + size > MAX_BUFFERED) return false
        } while (!traffic.compareAndSet(now, Traffic(now.given + size, now.sent)))
        publishTraffic()
        run(script())
        return true
    }

    override fun close() {
        if (end(null)) run(PeerPage.close(key))
    }

    /** Why a channel ended; [failure] is null if either side just closed it */
    private class End(val failure: PeerConnectionException?)

    /** How many bytes were given to [send], and how many of them went out, since the channel opened */
    private class Traffic(val given: Long, val sent: Long)

    private companion object {
        /** The most that can wait to go out, in bytes; WebRTC closes the channel when it's given more */
        const val MAX_BUFFERED = 16L * 1024 * 1024
    }
}
