package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.io.encoding.Base64

/** [PeerConnection] with the WebRTC of [page], which is never shown */
internal class PagePeerConnection(private val page: ScriptPage, private val config: PeerConfig) : PeerConnection {
    /** Backs [state] */
    private val _state = MutableStateFlow(PeerConnectionState.CONNECTING)
    override val state: StateFlow<PeerConnectionState> = _state.asStateFlow()

    /** Null while there's no reason, or why the connection ended, which only the first end sets */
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

    @Volatile override var maxMessageSize: Long = 0
        private set

    /** Whether there's an offer or an answer under way, which a connection makes once */
    private val started = MutableStateFlow(false)

    /** This side's SDP with the ICE candidates found so far, or null before there's one */
    @Volatile private var sdp: String? = null

    /** Completes once there's an SDP */
    private val described = CompletableDeferred<Unit>()

    /** Completes once an ICE candidate is in [sdp], or there are none to find */
    private val found = CompletableDeferred<Unit>()

    /** Completes once every ICE candidate is in [sdp] */
    private val gathered = CompletableDeferred<Unit>()

    /** Completes once the answer given last is applied, or null before there's one */
    @Volatile private var accepted: CompletableDeferred<Unit>? = null

    /** Follows the page */
    private val listener =
        object : ScriptPageListener {
            override fun onPosted(text: String) {
                val event = PeerPage.decode(text)
                when (event.type) {
                    "sdp" -> {
                        sdp = event.value
                        if ("a=candidate:" in event.value) found.complete(Unit)
                    }

                    "described" -> described.complete(Unit)

                    "gathered" -> {
                        gathered.complete(Unit)
                        found.complete(Unit)
                    }

                    "accepted" -> accepted?.complete(Unit)

                    "rejected" -> accepted?.completeExceptionally(PeerConnectionException(event.value))

                    "failed" -> end(PeerConnectionException(event.value))

                    "open" -> {
                        // "Infinity" is an answer too
                        maxMessageSize = event.value.toLongOrNull() ?: Long.MAX_VALUE
                        change(from = PeerConnectionState.CONNECTING, to = PeerConnectionState.OPEN)
                    }

                    "text" -> messages.trySend(Message.Text(event.value))

                    "bytes" -> messages.trySend(Message.Binary(Base64.decode(event.value)))

                    "sent" -> {
                        keepSending()
                        event.value.toLongOrNull()?.let { sent -> count { Traffic(it.given, maxOf(it.sent, sent)) } }
                    }

                    "sending" -> keepSending()

                    "closed" -> end(null)

                    "shut" -> page.close(afterMs = 0)

                    "link" ->
                        when (event.value) {
                            "disconnected" -> change(from = PeerConnectionState.OPEN, to = PeerConnectionState.INTERRUPTED)

                            // the link comes up before the channel opens, which is what CONNECTING waits for
                            "connected" -> change(from = PeerConnectionState.INTERRUPTED, to = PeerConnectionState.OPEN)

                            "failed" -> end(PeerConnectionException("The other side can't be reached"))
                        }
                }
            }

            override fun onGone(reason: String) = end(PeerConnectionException(reason))
        }

    /** Gives the page more time after [close], as what waits is still going out */
    private fun keepSending() {
        if (end.value?.lingerMs == LINGER_MS) page.close(LINGER_MS)
    }

    /** Makes [state] [to] if it's [from] */
    private fun change(from: PeerConnectionState, to: PeerConnectionState) = _state.update { if (it == from) to else it }

    /** Changes [traffic] with [change], and [bufferedAmount] with it */
    private fun count(change: (Traffic) -> Traffic) {
        traffic.update(change)
        publishTraffic()
    }

    /** Makes [bufferedAmount] what [traffic] says */
    private fun publishTraffic() {
        do {
            val now = traffic.value
            // nothing goes out after the end, and whoever waits for it mustn't wait forever
            _bufferedAmount.value = if (end.value == null) now.given - now.sent else 0
            // another thread that changed it meanwhile may have written before this one did
        } while (traffic.value !== now)
    }

    /** Ends the connection for [failure], or because either side closed it if null, and frees the page within [lingerMs] */
    private fun end(failure: PeerConnectionException?, lingerMs: Long = GOODBYE_MS) {
        if (end.getAndUpdate { it ?: End(failure, lingerMs) } != null) return
        _state.value = PeerConnectionState.CLOSED
        val error = failure ?: PeerConnectionException("The connection was closed")
        listOf(described, gathered, found).forEach { it.completeExceptionally(error) }
        accepted?.completeExceptionally(error)
        messages.close()
        count { Traffic(it.sent, it.sent) }
        page.run(PeerPage.CLOSE)
        page.close(lingerMs)
    }

    override suspend fun createOffer(): String = start(PeerPage.offer(config))

    override suspend fun acceptOffer(offer: String): String = start(PeerPage.answer(config, offer))

    /** Loads the page with [script], and returns this side's SDP */
    private suspend fun start(script: String): String {
        check(started.compareAndSet(expect = false, update = true)) { "A connection makes one offer or answer; use a new one" }
        page.load(PeerPage.html(script), listener)
        described.await()
        // the other side can't reach a description without candidates, however long the first one takes
        withTimeoutOrNull(config.gatheringTimeout) { gathered.await() } ?: found.await()
        return sdp ?: throw PeerConnectionException("WebRTC has no local description")
    }

    override suspend fun acceptAnswer(answer: String) {
        check(described.isCompleted) { "There's no offer to answer yet" }
        val step = CompletableDeferred<Unit>()
        accepted = step
        // it may have ended before it could see this step
        end.value?.let { throw it.failure ?: PeerConnectionException("The connection was closed") }
        page.run(PeerPage.accept(answer))
        step.await()
    }

    override fun send(text: String): Boolean = text.encodeToByteArray().size.let { size -> send(size) { PeerPage.send(text, size) } }

    override fun send(bytes: ByteArray): Boolean = send(bytes.size) { PeerPage.send(bytes) }

    /** Runs the script that sends a message of [size] bytes, if it can be sent */
    private fun send(size: Int, script: () -> String): Boolean {
        if (_state.value != PeerConnectionState.OPEN) return false
        require(size <= maxMessageSize) { "The message has $size bytes, and the most the other side takes is $maxMessageSize" }
        do {
            val now = traffic.value
            if (now.given - now.sent + size > MAX_BUFFERED) return false
        } while (!traffic.compareAndSet(now, Traffic(now.given + size, now.sent)))
        publishTraffic()
        page.run(script())
        return true
    }

    override fun close() = end(null, LINGER_MS)

    /** Why a connection ended, and how long its page had for it; [failure] is null if either side just closed it */
    private class End(val failure: PeerConnectionException?, val lingerMs: Long)

    /** How many bytes were given to [send], and how many of them went out, since the connection opened */
    private class Traffic(val given: Long, val sent: Long)

    private companion object {
        /** The most that can wait to go out, in bytes; WebRTC closes the channel when it's given more */
        const val MAX_BUFFERED = 16L * 1024 * 1024

        /** How long a page goes on after [close] without any of what waits going out, in ms */
        const val LINGER_MS = 30_000L

        /** How long a page has to end when there's nothing left to send, in ms */
        const val GOODBYE_MS = 500L
    }
}
