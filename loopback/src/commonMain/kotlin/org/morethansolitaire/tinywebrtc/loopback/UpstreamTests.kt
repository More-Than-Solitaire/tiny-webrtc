package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.random.Random

/**
 * Tests of the browsers' and WebRTC's own, for what this library has, written again for its API. Each says which it's from:
 * - WPT is web-platform-tests, which Chromium, WebKit and Firefox run (webrtc/ at 14382e808f9e), under the license in
 *   `loopback/licenses/web-platform-tests.md`.
 * - WebRTC is `pc/data_channel_integrationtest.cc` of the WebRTC project, under the license in `loopback/licenses/webrtc.txt`.
 *
 * Each throws if it fails.
 */
class UpstreamTests(private val webRtc: TinyWebRtc) {
    /** WPT RTCDataChannel-send.html: "sending multiple messages with different types should succeed and be received" */
    @Throws(Exception::class)
    suspend fun sendsDifferentTypesInOrder() = webRtc.connected { offering, answering ->
        val hello = "hello".encodeToByteArray()
        check(offering.send("hello") && offering.send(hello) && offering.send("世界你好") && offering.send(hello)) { "Not sent" }
        check(answering.nextText() == "hello") { "Not the first text" }
        check((answering.next() as Message.Binary).bytes.contentEquals(hello)) { "Not the first bytes" }
        check(answering.nextText() == "世界你好") { "Not the second text" }
        check((answering.next() as Message.Binary).bytes.contentEquals(hello)) { "Not the second bytes" }
        within("everything to go out") { offering.bufferedAmount.first { it == 0L } }
    }

    /** WPT RTCDataChannel-send.html: "Sending before the other side is open should work" */
    @Throws(Exception::class)
    suspend fun sendsAsSoonAsItOpens() = coroutineScope {
        val offering = webRtc.connect()
        val answering = webRtc.connect()
        val texts = List(100) { "So anyway I started blastin' $it" }
        try {
            val senders =
                listOf(offering, answering).map { side ->
                    async {
                        within("the connection") { side.state.first { it == PeerConnectionState.OPEN } }
                        texts.forEach { check(side.send(it)) { "Not sent" } }
                    }
                }
            offering.acceptAnswer(answering.acceptOffer(offering.createOffer()))
            senders.forEach { it.await() }
            check(List(texts.size) { answering.nextText() } == texts) { "The answering side got something else" }
            check(List(texts.size) { offering.nextText() } == texts) { "The offering side got something else" }
        } finally {
            offering.close()
            answering.close()
        }
    }

    /**
     * WPT RTCDataChannel-send-close-string.window.js: "should be able to send and receive all string messages on close", and
     * WebRTC EndToEndCallWithSctpDataChannelFullBuffer
     */
    @Throws(Exception::class)
    suspend fun deliversAFullBufferOfTextOnClose() {
        val text = "a".repeat(LARGE)
        deliversAFullBufferOnClose({ it.send(text) }) { (it as Message.Text).text.length }
    }

    /** WPT RTCDataChannel-send-close-array-buffer.window.js: "should be able to send and receive all arraybuffer messages on close" */
    @Throws(Exception::class)
    suspend fun deliversAFullBufferOfBytesOnClose() {
        val bytes = ByteArray(LARGE)
        deliversAFullBufferOnClose({ it.send(bytes) }) { (it as Message.Binary).bytes.size }
    }

    /** Has one side [send] until it can't, and close at once; the other has to get everything, whose [size] is counted */
    private suspend fun deliversAFullBufferOnClose(send: (PeerConnection) -> Boolean, size: (Message) -> Int) =
        webRtc.connected { offering, answering ->
            var sent = 0L
            while (sent < 20L * 1024 * 1024 && send(offering)) sent += LARGE
            check(offering.state.value == PeerConnectionState.OPEN) { "A full buffer closed it: ${offering.failure}" }
            check(sent >= 16L * 1024 * 1024) { "The buffer was full after $sent bytes" }
            offering.close()
            var received = 0L
            // not kept, since some devices give an app less memory than all of it takes
            within("the other side to get everything and close") { answering.incoming.collect { received += size(it) } }
            check(answering.failure == null) { "Closing is not a failure: ${answering.failure}" }
            check(received == sent) { "Sent $sent bytes, and $received arrived" }
        }

    /** WPT RTCDataChannel-close.html: "Repeated open/send/echo/close works" */
    @Throws(Exception::class)
    suspend fun opensAndClosesRepeatedly() = repeat(5) { number ->
        webRtc.connected { offering, answering ->
            check(offering.send("message $number")) { "Not sent" }
            check(answering.send(answering.nextText())) { "Not sent back" }
            check(offering.nextText() == "message $number") { "Not the echo of $number" }
            offering.close()
            within("the other side closing") { answering.state.first { it == PeerConnectionState.CLOSED } }
        }
    }

    /** WebRTC CalleeClosesSctpDataChannel, and WPT RTCDataChannel-close.html: "Close peerconnection after datachannel close causes no events" */
    @Throws(Exception::class)
    suspend fun theAnsweringSideCanClose() = webRtc.connected { offering, answering ->
        answering.close()
        within("the other side closing") { offering.state.first { it == PeerConnectionState.CLOSED } }
        offering.close()
        check(offering.failure == null && answering.failure == null) { "Closing is not a failure" }
    }

    /** WebRTC EndToEndCallWithSctpDataChannelVariousSizes: powers of two, and every size around the network's packets */
    @Throws(Exception::class)
    suspend fun sendsVariousSizes() = webRtc.connected { offering, answering ->
        val powers = generateSequence(1) { it * 2 }.takeWhile { it <= minOf(offering.maxMessageSize, answering.maxMessageSize, 262_144L) }
        for (size in powers + (1_100 until 1_300)) {
            val text = "a".repeat(size)
            check(offering.send(text)) { "Not sent" }
            check(answering.nextText() == text) { "Wrong text of $size bytes from the offering side" }
            check(answering.send(text)) { "Not sent" }
            check(offering.nextText() == text) { "Wrong text of $size bytes from the answering side" }
        }
    }

    /**
     * WPT RTCSctpTransport-maxMessageSize.html: "Remote offer SDP missing max-message-size attribute", "max-message-size with a
     * (non-zero) value provided by the remote peer" and "value larger than canSendSize", and "send throws range error"
     */
    @Throws(Exception::class)
    suspend fun followsTheOtherSidesMaximum() {
        maximum({ it.replace("a=max-message-size:", "a=something-else:") }) { check(it == 65_536L) { "Without a maximum it's $it" } }
        maximum({ withMaximum(it, 1_000) }) { check(it == 1_000L) { "With 1000 it's $it" } }
        maximum({ withMaximum(it, 1_000_000) }) { check(it >= 65_536L) { "With a huge one it's $it" } }
    }

    /** [offer] with [maximum] as its maximum message size, which the offers of web views from 2019 don't have */
    private fun withMaximum(offer: String, maximum: Int): String {
        val attribute = Regex("a=max-message-size:\\d+")
        val line = "a=max-message-size:$maximum"
        // the data channel's is the only section, so the end of the offer is in it
        return if (attribute in offer) offer.replace(attribute, line) else "${offer.trimEnd()}\r\n$line\r\n"
    }

    /** Checks the answering side's maximum when the offer is changed by [changeOffer], and that nothing larger is sent */
    private suspend fun maximum(changeOffer: (String) -> String, check: (Long) -> Unit) =
        webRtc.connected(changeOffer = changeOffer) { offering, answering ->
            val size = answering.maxMessageSize
            check(size)
            if (size > 10_000_000) return@connected
            val refused = runCatching { answering.send(ByteArray(size.toInt() + 1)) }.exceptionOrNull()
            check(refused is IllegalArgumentException) { "A message over $size bytes gave $refused" }
            check(answering.send(ByteArray(size.toInt()))) { "Not sent" }
            val received = (offering.next() as Message.Binary).bytes.size
            check(received.toLong() == size) { "Sent the largest message, $size bytes, and got $received" }
        }

    /** WebRTC StressTestUnorderedSctpDataChannel, without its delays */
    @Throws(Exception::class)
    suspend fun sendsUnordered() = webRtc.connected(ChannelConfig(ordered = false)) { offering, answering ->
        val random = Random(1)
        // longer than a packet, so they're split
        val texts = List(100) { number -> "$number " + List(random.nextInt(4_096)) { ('a'..'z').random(random) }.joinToString("") }
        texts.forEach { check(offering.send(it) && answering.send(it)) { "Not sent" } }
        check(List(texts.size) { answering.nextText() }.sorted() == texts.sorted()) { "The answering side got something else" }
        check(List(texts.size) { offering.nextText() }.sorted() == texts.sorted()) { "The offering side got something else" }
    }

    /**
     * WPT RTCPeerConnection-createDataChannel.html: channels "with maxRetransmits 0", "maxPacketLifeTime 0", "label lone surrogate",
     * and "with maximum length label and protocol should succeed"
     */
    @Throws(Exception::class)
    suspend fun takesUnusualChannels() = listOf(
        ChannelConfig(ordered = false, maxRetransmits = 0),
        ChannelConfig(maxPacketLifeTimeMs = 0),
        ChannelConfig(label = "\uD800", protocol = "\"</script>"),
        ChannelConfig(label = "", protocol = ""),
    ).forEach { channel ->
        webRtc.connected(channel) { offering, answering ->
            // without a network between them, even an unreliable channel loses nothing
            check(offering.send("hello")) { "Not sent" }
            check(answering.nextText() == "hello") { "Not the text that was sent" }
        }
    }

    private companion object {
        /** The size of a large message, in bytes */
        const val LARGE = 64 * 1024
    }
}
