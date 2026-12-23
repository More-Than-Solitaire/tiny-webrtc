package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.random.Random

/** What has to work in a real web view, with both sides in one app. Each throws if it doesn't. */
class Loopback(private val webRtc: TinyWebRtc) {
    /** Text and bytes arrive whole and in order, both ways, and closing one side closes the other */
    @Throws(Exception::class)
    suspend fun carriesMessages() = webRtc.connected { offering, answering ->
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

    /** A last message arrives though the connection is closed right after it's sent, from either side */
    @Throws(Exception::class)
    suspend fun deliversALastMessage() = repeat(6) { number ->
        webRtc.connected { offering, answering ->
            val (closing, other) = if (number % 2 == 0) offering to answering else answering to offering
            check(closing.send("bye")) { "Not sent" }
            closing.close()
            val texts = within("the other side closing") { other.incoming.toList() }.map { (it as Message.Text).text }
            check(texts == listOf("bye")) { "Time $number: got $texts" }
            check(other.failure == null) { "Closing is not a failure: ${other.failure}" }
        }
    }

    /** Messages with nothing in them arrive too, which web views from 2019 can't do */
    @Throws(Exception::class)
    suspend fun carriesEmptyMessages() = webRtc.connected { offering, answering ->
        check(offering.send("") && offering.send(ByteArray(0)) && offering.send("end")) { "Not sent" }
        check((answering.next() as Message.Text).text.isEmpty()) { "The empty text is lost" }
        check((answering.next() as Message.Binary).bytes.isEmpty()) { "The empty bytes are lost" }
        check((answering.next() as Message.Text).text == "end") { "The last text is lost" }
    }

    /** A long send goes out completely, and [PeerConnection.bufferedAmount] follows it back to 0 */
    @Throws(Exception::class)
    suspend fun sendsALot() = webRtc.connected { offering, answering ->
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
}
