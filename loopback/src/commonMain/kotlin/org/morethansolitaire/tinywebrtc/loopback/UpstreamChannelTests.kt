package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.DataChannel
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [UpstreamTests] of connections with several channels. Each throws if it fails. */
class UpstreamChannelTests(private val webRtc: TinyWebRtc) {
    /**
     * WPT RTCPeerConnection-ondatachannel.html: "Data channel event should fire when new data channel is announced to the remote
     * peer" and "Should be able to send data in a datachannel event handler", from either side
     */
    @Throws(Exception::class)
    suspend fun anIncomingChannelCanSendAtOnce() = webRtc.connected { offering, answering ->
        listOf(offering to answering, answering to offering).forEach { (opening, other) ->
            val channel = opening.openChannel(ChannelConfig(label = "fire-me!"))
            val incoming = other.nextChannel()
            check(incoming.config.label == "fire-me!") { "It's ${incoming.config.label}" }
            check(incoming.state.value == PeerConnectionState.OPEN) { "It's ${incoming.state.value}" }
            check(incoming.send("meow meow!")) { "Not sent" }
            check(channel.nextText() == "meow meow!") { "Not the text that was sent" }
        }
    }

    /**
     * WPT RTCPeerConnection-ondatachannel.html: "Open event should not be raised when sending and immediately closing the channel in
     * the datachannel event", where the message has to arrive
     */
    @Throws(Exception::class)
    suspend fun anIncomingChannelCanSendAndClose() = webRtc.connected { offering, answering ->
        repeat(5) {
            val channel = offering.openChannel(ChannelConfig(label = "fire-me!"))
            val incoming = answering.nextChannel()
            check(incoming.send("meow meow!")) { "Not sent" }
            incoming.close()
            check(channel.rest() == listOf("meow meow!")) { "The message is lost" }
        }
    }

    /**
     * WPT RTCPeerConnection-ondatachannel.html: "In-band negotiated channel created on remote peer should match the same configuration as
     * local peer" and "... the same (default) configuration ...", RTCPeerConnection-createDataChannel.html: "lone surrogate" and
     * "createDataChannel with maximum length label and protocol should succeed", and WebRTC SctpDataChannelConfigSentToOtherSide
     */
    @Throws(Exception::class)
    suspend fun theOtherSideGetsTheConfiguration() {
        val configs =
            listOf(
                ChannelConfig(label = "test", ordered = false, maxRetransmits = 1, protocol = "custom"),
                ChannelConfig(label = ""),
                ChannelConfig(label = "data-channel", maxRetransmits = 52),
                ChannelConfig(label = "none", maxRetransmits = 0),
                ChannelConfig(label = "timed", maxPacketLifeTimeMs = 42),
                ChannelConfig(label = "\"</script>\n\u2028'", protocol = "line 1\nline 2 😀"),
                ChannelConfig(label = "\uD800", protocol = "\uD800"),
                // the original has 65,535 of each, which a side that takes 64 KB, as old web views do, never hears of
                ChannelConfig(label = "l".repeat(32_762), protocol = "p".repeat(32_762)),
            )
        webRtc.connected { offering, answering ->
            configs.forEach { config ->
                offering.openChannel(config)
                checkSame(config, answering.nextChannel().config)
            }
        }
        // the main channel's too
        webRtc.connected(configs.first()) { _, answering -> checkSame(configs.first(), answering.channel.config) }
    }

    /** Fails unless the other side got [config] as [arrived] */
    private fun checkSame(config: ChannelConfig, arrived: ChannelConfig) {
        fun describe(it: ChannelConfig) = listOf(it.label, it.protocol, it.ordered, it.maxRetransmits, it.maxPacketLifeTimeMs)
        // text on the network can't have half a character
        val expected = describe(config).map { if (it == "\uD800") "\uFFFD" else it }
        check(describe(arrived) == expected) { "Opened ${expected.toString().take(200)} and got ${describe(arrived).toString().take(200)}" }
    }

    /**
     * WPT RTCPeerConnection-createDataChannel.html: "createDataChannel with same label used twice should not throw", and "New datachannel
     * should be in the connecting state after creation"
     */
    @Throws(Exception::class)
    suspend fun channelsCanHaveTheSameLabel() = webRtc.connected { offering, answering ->
        val channels = List(2) { offering.openChannel(ChannelConfig(label = "test")) }
        channels.forEachIndexed { number, channel ->
            check(channel.opened().send("$number")) { "Not sent" }
        }
        val texts = List(2) { answering.nextChannel().also { check(it.config.label == "test") { "Not the label" } }.nextText() }
        check(texts.sorted() == listOf("0", "1")) { "Got $texts" }
    }

    /**
     * WPT RTCPeerConnection-createDataChannel.html: "createDataChannel with closed connection should throw InvalidStateError", though
     * this library gives a closed channel, as the other side can close the connection at any time
     */
    @Throws(Exception::class)
    suspend fun aClosedConnectionGivesClosedChannels() = webRtc.connected { offering, answering ->
        offering.close()
        within("the other side closing") { answering.state.first { it == PeerConnectionState.CLOSED } }
        listOf(offering, answering).forEach {
            val channel = it.openChannel(ChannelConfig(label = ""))
            check(channel.state.value == PeerConnectionState.CLOSED && !channel.send("lost")) { "It's ${channel.state.value}" }
        }
    }

    /** WPT RTCDataChannel-close.html: "Close datachannel causes onclosing and onclose to be called", from either side */
    @Throws(Exception::class)
    suspend fun closingAChannelClosesItOnTheOtherSide() = webRtc.connected { offering, answering ->
        listOf(true, false).forEach { openerCloses ->
            val channel = offering.openChannel(ChannelConfig(label = "dc_close_causes_remote_events_1")).opened()
            val incoming = answering.nextChannel()
            val (closing, other) = if (openerCloses) channel to incoming else incoming to channel
            closing.close()
            other.closed()
            check(other.failure == null) { "Closing is not a failure: ${other.failure}" }
        }
        checkStillWorks(offering, answering)
    }

    /** WPT RTCDataChannel-close.html: "Repeated open/send/echo/close datachannel works", on one connection */
    @Throws(Exception::class)
    suspend fun channelsOpenEchoAndCloseRepeatedly() = webRtc.connected { offering, answering ->
        for (number in 1..10) {
            val sender = offering.openChannel(ChannelConfig(label = "dc $number")).opened()
            val receiver = answering.nextChannel()
            check(sender.send("ping $number")) { "Not sent" }
            check(receiver.send(receiver.nextText())) { "Not sent back" }
            check(sender.nextText() == "ping $number") { "Not the echo of $number" }
            sender.close()
            receiver.closed()
        }
        checkStillWorks(offering, answering)
    }

    /** WPT RTCDataChannel-close.html: "Close peerconnection causes close event and error on many channels, datachannel" */
    @Throws(Exception::class)
    suspend fun closingTheConnectionClosesManyChannels() = webRtc.connected { offering, answering ->
        repeat(10) { offering.openChannel(ChannelConfig(label = "dc$it pc1")) }
        val incoming = List(10) { answering.nextChannel() }
        offering.close()
        incoming.forEach { it.closed() }
        within("the other side closing") { answering.state.first { it == PeerConnectionState.CLOSED } }
        check(answering.failure == null) { "Closing is not a failure: ${answering.failure}" }
    }

    /**
     * WPT RTCDataChannel-id.html: "In-band negotiation with a specific ID should not work" and "Odd/even role should not be violated
     * when mixing with negotiated channels", for what they mean without ids: channels that both sides open at once, before, while
     * and after connecting, are never mixed up
     */
    @Throws(Exception::class)
    suspend fun channelsOfBothSidesStayApart() {
        val channels = mutableListOf<Pair<String, DataChannel>>()

        fun open(offering: PeerConnection, answering: PeerConnection, time: String) = repeat(10) { number ->
            for ((name, side) in listOf("offering" to offering, "answering" to answering)) {
                val label = "$name-$time-$number"
                channels += label to side.openChannel(ChannelConfig(label = label))
            }
        }
        var openMeanwhile = {}
        webRtc.connected(
            before = { offering, answering ->
                open(offering, answering, "before")
                openMeanwhile = { open(offering, answering, "meanwhile") }
            },
            changeOffer = { offer -> offer.also { openMeanwhile() } },
        ) { offering, answering ->
            open(offering, answering, "after")
            channels.forEach { (label, channel) -> check(channel.opened().send("from $label")) { "Not sent" } }
            check(offering.send("from main")) { "Not sent" }
            for ((name, side) in listOf("offering" to answering, "answering" to offering)) {
                val incoming = List(30) { side.nextChannel() }
                incoming.forEach { check(it.nextText() == "from ${it.config.label}") { "Another channel's message in ${it.config.label}" } }
                val expected = channels.map { it.first }.filter { it.startsWith(name) }
                check(incoming.map { it.config.label }.sorted() == expected.sorted()) { "Got ${incoming.map { it.config.label }}" }
                incoming.forEach { check(it.send("to ${it.config.label}")) { "Not sent" } }
            }
            check(answering.nextText() == "from main") { "Another channel's message in the main one" }
            check(answering.channel.config.label == "loopback") { "The main channel is ${answering.channel.config.label}" }
            channels.forEach { (label, channel) -> check(channel.nextText() == "to $label") { "Another channel's message in $label" } }
        }
    }

    /** WebRTC StressTestOpenCloseChannelNoDelay, and WPT RTCDataChannel-id.html: "Test that ids are reusable after close event" */
    @Throws(Exception::class)
    suspend fun manyChannelsOpenAndCloseFromBothSides() = webRtc.connected { offering, answering ->
        repeat(10) { iteration ->
            val labels = List(8) { "channel-${iteration * 8 + it}" }
            val channels = labels.map { offering.openChannel(ChannelConfig(label = it)) }
            channels.forEach { it.opened() }
            val incoming = List(8) { answering.nextChannel() }.associateBy { it.config.label }
            check(incoming.keys == labels.toSet()) { "Got ${incoming.keys}" }
            // closing from both sides to attempt creating races
            channels.forEachIndexed { number, channel ->
                val sides = listOf(channel, incoming.getValue(labels[number]))
                (if (number % 3 == 0) sides.reversed() else sides).forEach { it.close() }
            }
        }
        checkStillWorks(offering, answering)
    }

    /** Fails unless both sides are open and get each other's messages */
    private suspend fun checkStillWorks(offering: PeerConnection, answering: PeerConnection) {
        check(offering.send("still") && answering.send("here")) { "Not sent: ${offering.state.value}, ${answering.state.value}" }
        check(answering.nextText() == "still" && offering.nextText() == "here") { "Not the texts that were sent" }
    }
}
