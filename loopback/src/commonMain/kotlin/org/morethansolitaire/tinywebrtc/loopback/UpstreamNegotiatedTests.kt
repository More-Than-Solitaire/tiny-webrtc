package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.DataChannel
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/**
 * [UpstreamTests] of channels whose ids both sides agreed on, which are WPT's with `negotiated: true` (at 3623b535a68c). Those that open
 * them on an open connection do so before it here, as this library refuses it later. Each throws if it fails.
 */
class UpstreamNegotiatedTests(private val webRtc: TinyWebRtc) {
    /** What WPT gives the only channel */
    private val main = ChannelConfig(label = "negotiated", id = 0)

    /** Channels with each of [ids] */
    private fun channels(ids: Iterable<Int>) = ids.map { ChannelConfig(label = "dc $it", id = it) }

    /**
     * WPT RTCDataChannel-send.html: "Negotiated datachannel should be able to send simple string and receive as string", "unicode string",
     * "Uint8Array" and "ArrayBuffer", and "sending multiple messages with different types should succeed and be received"
     */
    @Throws(Exception::class)
    suspend fun sendsDifferentTypesInOrder() = webRtc.agreed(main) { offering, answering, _ ->
        val hello = "hello".encodeToByteArray()
        for ((sending, receiving) in listOf(offering to answering, answering to offering)) {
            check(sending.send("hello") && sending.send(hello) && sending.send("世界你好")) { "Not sent" }
            check(receiving.nextText() == "hello") { "Not the first text" }
            check((receiving.next() as Message.Binary).bytes.contentEquals(hello)) { "Not the bytes" }
            check(receiving.nextText() == "世界你好") { "Not the second text" }
        }
    }

    /** WPT RTCDataChannel-send.html: a small message next to a large one, unordered, "is misinterpreted as part of the large message" */
    @Throws(Exception::class)
    suspend fun smallMessagesStayApartFromALargeOne() =
        webRtc.agreed(ChannelConfig(label = "foo1", ordered = false, id = 1)) { offering, answering, _ ->
            // web views from 2019 take 64 KB at most
            val large = "a".repeat(minOf(offering.maxMessageSize, 200_000L).toInt())
            check(offering.send(large)) { "Not sent" }
            repeat(200) { check(offering.send("boom")) { "Not sent" } }
            val texts = List(201) { answering.nextText() }
            check(
                texts.count {
                    it == "boom"
                } == 200 && texts.count { it == large } == 1,
            ) { "Got texts of ${texts.map { it.length }.toSet()}" }
        }

    /** WPT RTCDataChannel-close.html: "Close negotiated datachannel causes onclosing and onclose to be called", from either side */
    @Throws(Exception::class)
    suspend fun closingAChannelClosesItOnTheOtherSide() = webRtc.agreed(main, channels(1..2)) { offering, answering, pairs ->
        pairs.forEachIndexed { number, (there, here) ->
            val (closing, other) = if (number == 0) there to here else here to there
            closing.opened()
            other.opened()
            check(closing.send("bye")) { "Not sent" }
            closing.close()
            check(other.rest() == listOf("bye")) { "The last text is lost" }
            check(other.failure == null) { "Closing is not a failure: ${other.failure}" }
        }
        answering.checkConnected(offering)
    }

    /** WPT RTCDataChannel-close.html: "Repeated open/send/echo/close negotiated datachannel works" */
    @Throws(Exception::class)
    suspend fun channelsEchoAndClose() = webRtc.agreed(main, channels(1..10)) { offering, answering, pairs ->
        pairs.forEachIndexed { number, (sender, receiver) ->
            check(sender.opened().send("ping $number")) { "Not sent" }
            check(receiver.opened().send(receiver.nextText())) { "Not sent back" }
            check(sender.nextText() == "ping $number") { "Not the echo of $number" }
            sender.close()
            receiver.closed()
        }
        answering.checkConnected(offering)
    }

    /** WPT RTCDataChannel-close.html: "Close peerconnection causes close event and error on many channels, negotiated datachannel" */
    @Throws(Exception::class)
    suspend fun closingTheConnectionClosesManyChannels() = webRtc.agreed(main, channels(1..10)) { offering, answering, pairs ->
        pairs.forEach { (_, here) -> here.opened() }
        offering.close()
        pairs.forEach { (_, here) -> here.closed() }
        within("the other side closing") { answering.state.first { it == PeerConnectionState.CLOSED } }
        check(answering.failure == null) { "Closing is not a failure: ${answering.failure}" }
    }

    /**
     * WPT RTCDataChannel-id.html: "Odd/even role should not be violated when mixing with negotiated channels", and
     * RTCPeerConnection-createDataChannel.html: "Channels created (after SCTP connected) should have id assigned". The announced ones get
     * other ids than those agreed on, whoever opens them and when, and the main one is still known.
     */
    @Throws(Exception::class)
    suspend fun announcedChannelsGetOtherIds() = listOf(0..19 step 2, 1..19 step 2, 0..9).forEach { ids ->
        val announced = mutableListOf<Pair<String, DataChannel>>()
        var pairs = emptyList<Pair<DataChannel, DataChannel>>()
        webRtc.connected(
            before = { offering, answering ->
                pairs = channels(ids).map { offering.openChannel(it) to answering.openChannel(it) }
                for (side in listOf(offering, answering)) {
                    repeat(5) { announced += "before $it" to side.openChannel(ChannelConfig(label = "before $it")) }
                }
            },
        ) { offering, answering ->
            for (side in listOf(offering, answering)) {
                repeat(5) { announced += "after $it" to side.openChannel(ChannelConfig(label = "after $it")) }
            }
            answering.checkConnected(offering)
            check(answering.channel.config.label == "loopback") { "The main channel is ${answering.channel.config.label}" }
            announced.forEach { (label, channel) -> check(channel.opened().send(label)) { "Not sent" } }
            for (side in listOf(offering, answering)) {
                val incoming = List(10) { side.nextChannel() }
                incoming.forEach { check(it.nextText() == it.config.label) { "Another channel's message in ${it.config.label}" } }
                check(incoming.all { it.config.id == null }) { "An announced channel has an id" }
            }
            pairs.forEach { (there, here) ->
                val text = "in ${there.config.id}"
                check(there.opened().send(text) && here.opened().send(text)) { "Not sent" }
                check(here.nextText() == text && there.nextText() == text) { "Another channel's message $text" }
            }
        }
    }

    /**
     * WPT RTCPeerConnection-createDataChannel.html: "createDataChannel with id 0 and negotiated true should succeed", and 1, and with the
     * largest that all web views take; and with the longest label and protocol, which the other side doesn't get
     */
    @Throws(Exception::class)
    suspend fun takesUnusualChannels() {
        val long = ChannelConfig(label = "l".repeat(65_535), protocol = "p".repeat(65_535), id = 42)
        webRtc.agreed(main, channels(listOf(1, 1_022, 1_023)) + long) { _, _, pairs ->
            pairs.forEach { (there, here) ->
                check(there.opened().send("${there.config.id}")) { "Not sent" }
                check(here.nextText() == "${here.config.id}") { "Not the text that was sent in ${here.config.id}" }
            }
        }
    }

    /**
     * WPT RTCPeerConnection-createDataChannel.html: "createDataChannel with id 65534 and negotiated true should succeed", which old web
     * views refuse. Either it works, or both sides are told.
     */
    @Throws(Exception::class)
    suspend fun theHighestIdWorksOrFails() {
        val peer = webRtc.connect()
        try {
            val channel = peer.openChannel(ChannelConfig(label = "", id = 65_534))
            val offer = runCatching { within("the offer") { peer.createOffer() } }
            if (offer.isFailure) {
                check(peer.failure != null && channel.state.value == PeerConnectionState.CLOSED) {
                    "It's not told: ${offer.exceptionOrNull()}"
                }
                return
            }
        } finally {
            peer.close()
        }
        webRtc.agreed(main, channels(listOf(65_534))) { _, _, pairs ->
            check(pairs.single().first.opened().send("hello")) { "Not sent" }
            check(pairs.single().second.nextText() == "hello") { "Not the text that was sent" }
        }
    }

    /**
     * WPT RTCPeerConnection-createDataChannel.html: "createDataChannel with closed connection should throw InvalidStateError", though this
     * library gives a closed channel; and nobody hears of a channel with an id
     */
    @Throws(Exception::class)
    suspend fun isNeverAnnounced() = webRtc.agreed(main, channels(1..3)) { offering, answering, pairs ->
        pairs.forEach { (there, here) -> listOf(there, here).forEach { it.opened() } }
        offering.close()
        answering.channel.closed()
        check(within("the channels") { answering.incomingChannels.toList() }.isEmpty()) { "A channel with an id was announced" }
        val channel = offering.openChannel(ChannelConfig(id = 9))
        check(channel.state.value == PeerConnectionState.CLOSED && !channel.send("lost")) { "It's ${channel.state.value}" }
    }
}
