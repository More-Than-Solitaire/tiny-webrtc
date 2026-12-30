package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.DataChannel
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.time.Duration.Companion.seconds

/**
 * [UpstreamTests] of networks that lose, delay or cut off packets, each made by [newNetwork]; the web view's WebRTC makes none that's larger than
 * [safePacket] bytes. Each throws if it fails.
 */
class UpstreamNetworkTests(private val webRtc: TinyWebRtc, private val safePacket: Int = 1_225, private val newNetwork: () -> Network) {
    /** Runs [block] with a new network, and two sides that reach each other through it only and are connected if [connects] */
    private suspend fun through(
        prepare: (Line) -> Unit = {},
        connects: Boolean = true,
        channel: ChannelConfig = ChannelConfig(),
        changeOffer: (String) -> String = { it },
        changeAnswer: (String) -> String = { it },
        before: (offering: PeerConnection, answering: PeerConnection) -> Unit = { _, _ -> },
        block: suspend (offering: PeerConnection, answering: PeerConnection, line: Line) -> Unit,
    ) {
        val network = newNetwork()
        prepare(network.line)
        val first = webRtc.connect(PeerConfig(channel = channel))
        val second = webRtc.connect()
        try {
            val offering = Side(first)
            val answering = Side(second)
            use(network, offering, answering)
            before(first, second)
            val offer = changeOffer(offering.arriving(within("the offer") { first.createOffer() }))
            val answer = changeAnswer(answering.arriving(within("the answer") { second.acceptOffer(offer) }))
            first.acceptAnswer(answer)
            if (connects) second.checkConnected(first)
            block(first, second, network.line)
        } finally {
            first.close()
            second.close()
            network.close()
        }
    }

    /** Has every packet lost until both sides noticed, while [block] runs */
    private suspend fun outage(first: PeerConnection, second: PeerConnection, line: Line, block: suspend () -> Unit) {
        line.isDown = true
        block()
        for (side in listOf(first, second)) within("the link to go") { side.state.first { it == PeerConnectionState.INTERRUPTED } }
        line.isDown = false
        for (side in listOf(first, second)) within("the link") { side.state.first { it == PeerConnectionState.OPEN } }
    }

    /** WebRTC DataChannelWhileDisconnected: data that's sent in an outage arrives once the link is back by itself */
    @Throws(Exception::class)
    suspend fun dataSentInAShortOutageArrives() = through { first, second, line ->
        outage(first, second, line) { check(first.send("hello second") && second.send("hello first")) { "Not sent" } }
        check(second.nextText() == "hello second" && first.nextText() == "hello first") { "Not what was sent" }
    }

    /**
     * WebRTC QueuedPacketsGetDeliveredInReliableMode, QueuedPacketsGetDroppedInUnreliableMode and QueuedPacketsGetDroppedInLifetimeLimitedMode:
     * what's sent in an outage arrives in a channel that keeps everything, and is gone in one that doesn't, which goes on after that
     */
    @Throws(Exception::class)
    suspend fun whatIsSentInAnOutageFollowsItsChannel() = through { first, second, line ->
        val configs =
            listOf(
                ChannelConfig(label = "reliable"),
                ChannelConfig(label = "unreliable", ordered = false, maxRetransmits = 0),
                ChannelConfig(label = "lifetime", ordered = false, maxPacketLifeTimeMs = 0),
            )
        val channels = configs.map { first.openChannel(it).opened() }
        val incoming = List(3) { second.nextChannel() }.associateBy { it.config.label }
        channels.forEach { check(it.send("before")) { "Not sent" } }
        incoming.values.forEach { check(it.nextText() == "before") { "Not what was sent" } }
        outage(first, second, line) {
            repeat(10) { number -> channels.forEach { check(it.send("blocked $number")) { "Not sent" } } }
        }
        channels.forEach { check(it.send("after")) { "Not sent" } }
        val got = channels.map { it.config.label }.associateWith { incoming.getValue(it).until("after") }
        check(got["reliable"] == List(10) { "blocked $it" }) { "The channel that keeps everything got ${got["reliable"]}" }
        check(got["unreliable"] == emptyList<String>() && got["lifetime"] == emptyList<String>()) { "What's too late arrived: $got" }
    }

    /** The texts that come in this channel before [last] */
    private suspend fun DataChannel.until(last: String): List<String> =
        within("the last text of ${config.label}", 90.seconds) { incoming.takeWhile { (it as Message.Text).text != last }.toList() }
            .map { (it as Message.Text).text }

    /** WebRTC EndToEndCallWithSctpDataChannelLowestSafeMtu: messages of any size get through a network whose packets have 1225 bytes at most, or 1229 for web views from 2019 */
    @Throws(Exception::class)
    suspend fun smallPacketsAreEnough() = through(prepare = { it.largestPacket = safePacket }) { first, second, line ->
        for (size in (1..64 * 1_024 step 5_003) + (1_100..1_250)) {
            val text = "a".repeat(size)
            check(first.send(text) && second.send(text)) { "Not sent" }
            val got =
                try {
                    second.nextText() to first.nextText()
                } catch (ex: IllegalStateException) {
                    throw IllegalStateException(
                        "$size bytes never arrived; the longest packet has ${line.longest.value} of $safePacket",
                        ex,
                    )
                }
            check(got == text to text) { "$size bytes arrived wrong" }
        }
    }

    /**
     * WebRTC EndToEndCallWithSctpDataChannelHarmfulMtu: when a network takes no packet that large, a message of that size can't arrive. It isn't lost
     * without a word: it still arrives once the network takes it, and until then nothing comes after it.
     */
    @Throws(Exception::class)
    suspend fun tooSmallPacketsLoseNothing() = through { first, second, line ->
        line.largestPacket = 1_000
        check(first.send("small") && second.nextText() == "small") { "Not even a small message gets through" }
        val large = "a".repeat(5_000)
        check(first.send(large) && first.send("after")) { "Not sent" }
        delay(3.seconds)
        check(first.state.value == PeerConnectionState.OPEN && second.state.value == PeerConnectionState.OPEN) { "It closed" }
        line.largestPacket = Int.MAX_VALUE
        check(second.nextText() == large && second.nextText() == "after") { "Not what was sent" }
    }

    /** WebRTC StressTestOpenCloseChannelWithDelay: channels open and close over and over while packets take 15 to 25 ms and overtake each other */
    @Throws(Exception::class)
    suspend fun channelsOpenAndCloseOnASlowNetwork() = through(prepare = { it.delayMs = 15..25 }) { first, second, _ ->
        repeat(10) { round ->
            val channels = List(8) { first.openChannel(ChannelConfig(label = "$round-$it")) }
            val incoming = List(8) { second.nextChannel() }
            check(incoming.map { it.config.label }.toSet() == channels.map { it.config.label }.toSet()) { "Other channels arrived" }
            channels.forEach { check(it.opened().send("in ${it.config.label}")) { "Not sent" } }
            incoming.forEach { check(it.nextText() == "in ${it.config.label}") { "Not what was sent" } }
            // either side closes every other one
            channels.zip(incoming.sortedBy { it.config.label }).forEachIndexed { i, (here, there) ->
                if (i % 2 ==
                    0
                ) {
                    here.close()
                } else {
                    there.close()
                }
            }
            (channels + incoming).forEach { it.closed() }
        }
        check(first.state.value == PeerConnectionState.OPEN) { "It closed: ${first.failure}" }
    }

    /** WebRTC ClosingConnectionStopsPacketFlow: nothing goes through the network any more once both sides have closed */
    @Throws(Exception::class)
    suspend fun nothingIsSentAfterClosing() = through { first, second, line ->
        check(first.send("bye")) { "Not sent" }
        first.close()
        within("the other side closing") { second.state.first { it == PeerConnectionState.CLOSED } }
        // its page ends a moment later
        delay(2.seconds)
        val before = line.count.value
        val late = MutableStateFlow(emptyList<String>())
        line.note = { packet -> late.update { it + packet } }
        delay(3.seconds)
        check(line.count.value == before) {
            "${line.count.value - before} packets went out from 2 to 5 s after closing: ${late.value.groupingBy { it }.eachCount()}"
        }
    }

    /** WebRTC IceStateSetupFailure, and WPT protocol/ice-state.https.html: a link that never comes up closes both sides, and says so */
    @Throws(Exception::class)
    suspend fun aLinkThatNeverComesUpFails() = through(prepare = { it.isDown = true }, connects = false) { first, second, _ ->
        for (side in listOf(first, second)) {
            within("a side to give up", 90.seconds) { side.state.first { it == PeerConnectionState.CLOSED } }
            checkNotNull(side.failure) { "It closed without a failure" }
        }
    }

    /**
     * WebRTC DtlsRoleIsSetWhenReversed and DtlsRoleIsSetWhenReversedWithChannelCollision, and WPT protocol/dtls-setup.https.html: the side that offers
     * is the client of DTLS and gets the other half of the ids. Channels both sides opened before connecting aren't mixed up, and the main one is known.
     */
    @Throws(Exception::class)
    suspend fun theOfferingSideCanBeTheClient() {
        val opened = mutableListOf<Pair<PeerConnection, DataChannel>>()
        through(
            changeOffer = { offer ->
                check("a=setup:actpass" in offer) { "The offer leaves no choice: $offer" }
                offer.replace("a=setup:actpass", "a=setup:active")
            },
            changeAnswer = { answer -> answer.also { check("a=setup:passive" in it) { "The other side didn't take the other role" } } },
            before = { offering, answering ->
                listOf(offering to "offering", answering to "answering").forEach { (side, name) ->
                    repeat(3) { opened += side to side.openChannel(ChannelConfig(label = "$name $it")) }
                }
            },
        ) { first, second, _ ->
            for ((side, other) in listOf(first to second, second to first)) {
                val own = opened.filter { it.first == side }.map { it.second }
                val incoming = List(3) { other.nextChannel() }.associateBy { it.config.label }
                check(incoming.keys == own.map { it.config.label }.toSet()) { "Got ${incoming.keys}" }
                own.forEach { channel ->
                    val label = channel.config.label
                    check(channel.opened().send("in $label") && incoming.getValue(label).nextText() == "in $label") {
                        "Not in the same channel"
                    }
                }
            }
            check(first.send("main") && second.nextText() == "main") { "The main channel is another one" }
        }
    }

    /** WPT protocol/dtls-fingerprint-validation.html: if the answer has a wrong fingerprint, no channel opens, and both sides close and say so */
    @Throws(Exception::class)
    suspend fun aWrongFingerprintNeverConnects() = through(
        connects = false,
        changeAnswer = { answer ->
            Regex("(a=fingerprint:\\S+ )(\\S\\S)").replace(answer) { it.groupValues[1] + if (it.groupValues[2] == "00") "11" else "00" }
        },
    ) { first, second, _ ->
        for (side in listOf(first, second)) {
            val state = within("a side to give up", 90.seconds) { side.state.first { it != PeerConnectionState.CONNECTING } }
            check(state == PeerConnectionState.CLOSED) { "It's $state with a side that isn't who it says" }
            checkNotNull(side.failure) { "It closed without a failure" }
        }
    }

    /**
     * WebRTC TooManyDataChannelsOpenedBeforeConnecting, and WPT RTCSctpTransport-maxChannels.html: each of more channels than SCTP has opens or closes
     * with a failure, and those that open work
     */
    @Throws(Exception::class)
    suspend fun tooManyChannelsSaySo() {
        val opened = mutableListOf<DataChannel>()
        webRtc.connected(before = { offering, _ ->
            repeat(TOO_MANY) { opened += offering.openChannel(ChannelConfig(label = "$it")) }
        }) { offering, answering ->
            val states = opened.map { channel ->
                within("channel ${channel.config.label}", 90.seconds) { channel.state.first { it != PeerConnectionState.CONNECTING } }
            }
            val refused = opened.filterIndexed { i, _ -> states[i] == PeerConnectionState.CLOSED }
            // today's web views take all of them
            check(refused.size < TOO_MANY) { "All of them closed" }
            check(
                refused.all {
                    it.failure != null
                },
            ) { "${refused.count { it.failure == null }} of ${refused.size} closed without a failure" }
            check(offering.state.value == PeerConnectionState.OPEN) { "The connection closed: ${offering.failure}" }
            val last = opened.last { it.state.value == PeerConnectionState.OPEN }
            check(last.send("the last one")) { "It can't send" }
            val there = within("the last channel") { answering.incomingChannels.first { it.config.label == last.config.label } }
            check(there.nextText() == "the last one") { "Not what was sent" }
        }
    }

    private companion object {
        /** More channels than old web views have, which take 1,024 at most */
        const val TOO_MANY = 1_100
    }
}
