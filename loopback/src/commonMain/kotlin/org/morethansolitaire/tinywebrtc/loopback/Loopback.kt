package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withTimeout
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionException
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What has to work in a real web view, with both sides in one app. Each throws if it doesn't. */
class Loopback(private val webRtc: TinyWebRtc) {
    /** Text and bytes arrive whole and in order, both ways, and closing one side closes the other */
    @Throws(Exception::class)
    suspend fun carriesMessages() = connected { offering, answering ->
        val texts = listOf("héllo \"peer\" 😀", "</script>\u2028\n\\", "x".repeat(60_000))
        texts.forEach { check(offering.send(it)) { "Not sent" } }
        texts.forEach {
            val text = (answering.next() as Message.Text).text
            check(text == it) { "Sent ${it.length} characters, ${it.take(20)}, and got ${text.length}, ${text.take(20)}" }
        }

        val bytes = Random(1).nextBytes(60_000)
        check(answering.send(bytes)) { "Not sent" }
        check((offering.next() as Message.Binary).bytes.contentEquals(bytes)) { "Not the bytes that were sent" }

        check(answering.send("bye")) { "Not sent" }
        within("the last text") { answering.bufferedAmount.first { it == 0L } }
        answering.close()
        within("the other side closing") { offering.state.first { it == PeerConnectionState.CLOSED } }
        check(offering.failure == null) { "Closing is not a failure: ${offering.failure}" }
        check(
            within("the end") {
                offering.incoming.toList()
            }.map { (it as Message.Text).text } == listOf("bye"),
        ) { "The last text is lost" }
    }

    /** Messages with nothing in them arrive too, which web views from 2019 can't do */
    @Throws(Exception::class)
    suspend fun carriesEmptyMessages() = connected { offering, answering ->
        check(offering.send("") && offering.send(ByteArray(0)) && offering.send("end")) { "Not sent" }
        check((answering.next() as Message.Text).text.isEmpty()) { "The empty text is lost" }
        check((answering.next() as Message.Binary).bytes.isEmpty()) { "The empty bytes are lost" }
        check((answering.next() as Message.Text).text == "end") { "The last text is lost" }
    }

    /** A long send goes out completely, and [PeerConnection.bufferedAmount] follows it back to 0 */
    @Throws(Exception::class)
    suspend fun sendsALot() = connected { offering, answering ->
        val count = 200
        val size = 50_000
        var most = 0L
        repeat(count) { number ->
            within("room to send") { offering.bufferedAmount.first { it < 1_000_000 } }
            check(offering.send(ByteArray(size) { number.toByte() })) { "Not sent" }
            most = maxOf(most, offering.bufferedAmount.value)
        }
        check(most >= size) { "bufferedAmount was never more than $most" }
        repeat(count) { number ->
            val bytes = (answering.next() as Message.Binary).bytes
            check(bytes.size == size && bytes.all { it == number.toByte() }) { "Message $number is wrong" }
        }
        within("everything to go out") { offering.bufferedAmount.first { it == 0L } }
    }

    /** Text that isn't an SDP fails the step it's given to, and a good answer after a bad one still connects */
    @Throws(Exception::class)
    suspend fun refusesABadDescription() {
        val refusing = webRtc.connect()
        failure { refusing.acceptOffer("not an SDP") }
        check(refusing.state.value == PeerConnectionState.CLOSED) { "It should have closed" }

        val offering = webRtc.connect()
        val answering = webRtc.connect()
        try {
            val answer = answering.acceptOffer(offering.createOffer())
            failure { offering.acceptAnswer("not an SDP") }
            offering.acceptAnswer(answer)
            within("the connection") { offering.state.first { it == PeerConnectionState.OPEN } }
        } finally {
            offering.close()
            answering.close()
        }
    }

    /** Runs [block] with two connected sides, and closes both */
    private suspend fun connected(block: suspend (offering: PeerConnection, answering: PeerConnection) -> Unit) {
        val offering = webRtc.connect(PeerConfig(channel = ChannelConfig(label = "loopback")))
        val answering = webRtc.connect()
        try {
            val offer = within("the offer") { offering.createOffer() }
            check("a=candidate:" in offer) { "The offer has no ICE candidates: $offer" }
            val answer = within("the answer") { answering.acceptOffer(offer) }
            within("the answer to be taken") { offering.acceptAnswer(answer) }
            listOf(offering, answering).forEach { side ->
                val state = within("the connection") { side.state.first { it != PeerConnectionState.CONNECTING } }
                check(state == PeerConnectionState.OPEN) { "It didn't open: ${side.failure}" }
                check(side.maxMessageSize >= 65_536) { "maxMessageSize is ${side.maxMessageSize}" }
            }
            block(offering, answering)
        } finally {
            offering.close()
            answering.close()
        }
    }

    /** The next message */
    private suspend fun PeerConnection.next(): Message = within("a message") { incoming.first() }

    /** Fails unless [block] throws a [PeerConnectionException] */
    private suspend fun failure(block: suspend () -> Unit) {
        val thrown =
            try {
                within("a failure") { block() }
                null
            } catch (ex: PeerConnectionException) {
                ex
            }
        checkNotNull(thrown) { "It should have failed" }
    }

    /** What [block] returns, or an error that says [what] didn't come; generous, for a slow emulator */
    private suspend fun <T> within(what: String, limit: Duration = 60.seconds, block: suspend () -> T): T = try {
        withTimeout(limit) { block() }
    } catch (ex: TimeoutCancellationException) {
        throw IllegalStateException("Waited $limit for $what", ex)
    }
}
