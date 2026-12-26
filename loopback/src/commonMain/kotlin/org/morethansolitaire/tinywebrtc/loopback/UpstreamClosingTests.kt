package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.DataChannel
import org.morethansolitaire.tinywebrtc.IceCandidate
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionException
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * [UpstreamTests] of closing in the middle of something, which in WebRTC's own are those that tear down in a callback. Here that's inside a collector, or
 * while a step is under way. Each throws if it fails.
 */
class UpstreamClosingTests(private val webRtc: TinyWebRtc) {
    /** Fails if [step] hangs, or throws anything but that the connection closed */
    private suspend fun ends(name: String, step: suspend () -> Unit) = within("$name to end", 20.seconds) {
        try {
            step()
        } catch (_: PeerConnectionException) {
            // it closed first
        }
    }

    /** Runs [step] with two sides that aren't connected, and closes [closing] after each of some times, some of them at once */
    private suspend fun closesDuring(
        name: String,
        closing: (offering: PeerConnection, answering: PeerConnection) -> PeerConnection,
        step: suspend (offering: PeerConnection, answering: PeerConnection, start: () -> Unit) -> Unit,
    ) {
        for (ms in listOf(0L, 1L, 5L, 20L, 60L, 150L)) {
            webRtc.unconnected { offering, answering ->
                val side = closing(offering, answering)
                val closes = {
                    launch {
                        delay(ms.milliseconds)
                        side.close()
                    }
                }
                ends("$name closed after $ms ms") { step(offering, answering) { closes() } }
                within("the end of $name") { side.state.first { it == PeerConnectionState.CLOSED } }
            }
        }
    }

    /**
     * WebRTC CreateOffersAndShutdown, CloseCreateOfferAndShutdown, and ParameterlessSetLocalDescriptionCloseBeforeCreatingOffer and
     * CloseWhileCreatingOffer: a step whose connection closes meanwhile returns or throws, and never hangs
     */
    @Throws(Exception::class)
    suspend fun closingEndsEveryStep() {
        closesDuring("createOffer", { offering, _ -> offering }) { offering, _, start ->
            start()
            offering.createOffer()
        }
        closesDuring("acceptOffer", { _, answering -> answering }) { offering, answering, start ->
            val offer = offering.createOffer()
            start()
            answering.acceptOffer(offer)
        }
        closesDuring("acceptAnswer", { offering, _ -> offering }) { offering, answering, start ->
            val answer = answering.acceptOffer(offering.createOffer())
            start()
            offering.acceptAnswer(answer)
        }
        closesDuring("stats", { offering, _ -> offering }) { offering, answering, start ->
            offering.acceptAnswer(answering.acceptOffer(offering.createOffer()))
            start()
            repeat(20) { offering.stats() }
        }
    }

    /**
     * WebRTC CloseInSetLocalOfferCompleteCallback, CloseInSetLocalAnswerCompleteCallback and CloseInSetRemoteAnswerCompleteCallback, and Android's
     * testDisposeInSdpObserverCallback and testDisposeInStatsCallback: closing the moment a step returns, and calling anything after that
     */
    @Throws(Exception::class)
    suspend fun canCloseAfterEachStep() {
        webRtc.unconnected { offering, _ ->
            offering.createOffer()
            offering.close()
            isOver(offering)
        }
        webRtc.unconnected { offering, answering ->
            answering.acceptOffer(offering.createOffer())
            answering.close()
            isOver(answering)
        }
        webRtc.unconnected { offering, answering ->
            offering.acceptAnswer(answering.acceptOffer(offering.createOffer()))
            offering.close()
            isOver(offering)
        }
        webRtc.connected { offering, _ ->
            offering.stats()
            offering.close()
            isOver(offering)
        }
    }

    /** Fails unless everything there is to call on a [peer] that has closed says so or does nothing, at once; Android's testCallInCallbackDuringPendingDispose */
    private suspend fun isOver(peer: PeerConnection) {
        check(peer.state.value == PeerConnectionState.CLOSED && peer.failure == null) { "It's ${peer.state.value}, ${peer.failure}" }
        within("a closed connection to answer", 5.seconds) {
            check(!peer.send("late")) { "It took a message" }
            check(peer.openChannel(ChannelConfig(label = "late")).state.value == PeerConnectionState.CLOSED) { "It opened a channel" }
            peer.stats()
            peer.restartIce()
            peer.close()
            val steps =
                listOf<suspend () -> Unit>(
                    { peer.createOffer() },
                    { peer.acceptOffer("v=0") },
                    { peer.acceptAnswer("v=0") },
                    { peer.addCandidate(IceCandidate("", "0", 0)).await() },
                )
            for (step in steps) {
                check(
                    runCatching {
                        step()
                    }.exceptionOrNull() is PeerConnectionException,
                ) { "A step of a closed connection went on" }
            }
        }
    }

    /** Collects what [collect] does with a side that's connected or connecting, which closes it from inside, and fails unless both sides end without a failure */
    private suspend fun closesInside(
        name: String,
        does: suspend (offering: PeerConnection, answering: PeerConnection) -> Unit = { _, _ -> },
        collect: suspend (peer: PeerConnection, closed: () -> Unit) -> Unit,
    ) = webRtc.unconnected { offering, answering ->
        coroutineScope {
            var count = 0
            val collecting =
                launch {
                    collect(answering) {
                        count++
                        answering.close()
                        // what's called on after it closed, still in the collector
                        answering.close()
                        answering.send("late")
                    }
                }
            val connecting = launch { connects(offering, answering, does) }
            within("$name to close it") { answering.state.first { it == PeerConnectionState.CLOSED } }
            check(count > 0) { "$name never came" }
            check(answering.failure == null) { "$name: closing is not a failure: ${answering.failure}" }
            connecting.cancel()
            collecting.cancel()
        }
        // a new connection isn't harmed
        webRtc.connected { first, second -> check(first.send("new") && second.nextText() == "new") { "Not what was sent" } }
    }

    /** Connects the two sides, which can close at any time, and runs [does] */
    private suspend fun connects(
        offering: PeerConnection,
        answering: PeerConnection,
        does: suspend (PeerConnection, PeerConnection) -> Unit,
    ) {
        try {
            offering.acceptAnswer(answering.acceptOffer(offering.createOffer()))
            CoroutineScope(currentCoroutineContext()).launch {
                launch { offering.candidates.collect { answering.addCandidate(it) } }
                launch { answering.candidates.collect { offering.addCandidate(it) } }
            }
            offering.state.first { it == PeerConnectionState.OPEN }
            does(offering, answering)
        } catch (_: PeerConnectionException) {
            // it closed first
        }
    }

    /**
     * WebRTC TeardownInOnIceCandidate, TeardownInOnIceConnectionChangeDuringConnectivity, ReentrantTeardownInOnConnectionChangeDuringClose,
     * TeardownInOnDataChannel, and TeardownInOnRenegotiationNeededDuringRestartIce, and Android's testDisposeInObserverCallback and
     * testDisposeDataChannelWithObserverInCallback: closing from inside whatever an app collects
     */
    @Throws(Exception::class)
    suspend fun canCloseInsideACollector() {
        closesInside("state") { peer, close -> peer.state.collect { if (it != PeerConnectionState.CONNECTING) close() } }
        closesInside("the first state") { peer, close -> peer.state.collect { close() } }
        closesInside("incoming", { offering, _ -> repeat(5) { offering.send("$it") } }) { peer, close -> peer.incoming.collect { close() } }
        closesInside("incomingChannels", { offering, _ ->
            repeat(5) { offering.openChannel(ChannelConfig(label = "$it")) }
        }) { peer, close ->
            peer.incomingChannels.collect { close() }
        }
        // it can be back at 0 before anybody looks, so it sends until somebody did
        val sending: suspend (PeerConnection, PeerConnection) -> Unit = { _, answering ->
            answering.state.first { it == PeerConnectionState.OPEN }
            while (answering.send("x".repeat(60_000))) delay(1.milliseconds)
        }
        closesInside("bufferedAmount", sending) { peer, close -> peer.bufferedAmount.collect { if (it > 0) close() } }
        closesInside("candidates") { peer, close -> peer.candidates.collect { close() } }
        closesInside("offers", { _, answering -> answering.restartIce() }) { peer, close -> peer.offers.collect { close() } }
    }

    /** Android's testDisposeDataChannelWithObserverInCallback, for one channel: it closes from inside its own collector, and the others go on */
    @Throws(Exception::class)
    suspend fun canCloseAChannelInsideItsCollector() = webRtc.connected { offering, answering ->
        coroutineScope {
            repeat(10) { round ->
                val channel = offering.openChannel(ChannelConfig(label = "$round")).opened()
                val incoming = answering.nextChannel()
                val collecting = launch { incoming.incoming.collect { incoming.close() } }
                repeat(3) { channel.send("$it") }
                within("both ends closing") {
                    listOf(channel, incoming).forEach { side ->
                        side.state.first {
                            it ==
                                PeerConnectionState.CLOSED
                        }
                    }
                }
                within("the collector to end") { collecting.join() }
            }
            check(offering.send("main") && answering.nextText() == "main") { "The main channel is gone" }
            coroutineContext.cancelChildren()
        }
    }

    /** WebRTC CloseDataChannelRemotelyWhileNotReferenced, and WPT RTCDataChannel-GC.html: channels nobody holds on to still carry what's sent, and close */
    @Throws(Exception::class)
    suspend fun nobodyHasToHoldAChannel() = webRtc.connected { offering, answering ->
        repeat(20) { round -> offering.openChannel(ChannelConfig(label = "$round")).also { it.opened().send("in $round") }.close() }
        repeat(20) { round ->
            answering.nextChannel().let { check(it.rest() == listOf("in $round")) { "What was sent in $round is lost" } }
        }
        check(offering.send("main") && answering.nextText() == "main") { "The main channel is gone" }
    }

    /** WPT RTCDataChannel-bufferedAmount.html: it counts the bytes of texts and bytes, nothing for empty ones, and goes back to 0 */
    @Throws(Exception::class)
    suspend fun bufferedAmountCountsBytes() = webRtc.connected { offering, answering ->
        check(offering.bufferedAmount.value == 0L && answering.bufferedAmount.value == 0L) { "It doesn't start at 0" }
        // more than WebRTC sends on at once, so that something has to wait
        val messages = listOf(Message.Text("ä€😀".repeat(7_000)) to 63_000L, Message.Binary(ByteArray(60_000)) to 60_000L)
        var sent = 0L
        val counted = mutableSetOf<Long>()
        repeat(30) {
            for ((message, size) in messages) {
                val before = offering.bufferedAmount.value
                check(if (message is Message.Text) offering.send(message.text) else offering.send((message as Message.Binary).bytes)) {
                    "Not sent"
                }
                val after = offering.bufferedAmount.value
                // a slow device can send all of it before this looks, so it can be 0 already
                check(after in 0..before + size) { "It went from $before to $after with $size bytes" }
                if (after == before + size) counted += size
                sent += size
            }
        }
        check(offering.bufferedAmount.value > 0) { "Nothing waits of $sent bytes" }
        check(counted.size == messages.size) { "Only messages of $counted bytes were counted as that" }
        var got = 0L
        while (got <
            sent
        ) {
            got +=
                when (val it = answering.next()) {
                    is Message.Text -> it.text.encodeToByteArray().size.toLong()
                    is Message.Binary -> it.bytes.size.toLong()
                }
        }
        within("everything to go out") { offering.bufferedAmount.first { it == 0L } }
        check(got == sent) { "Got $got of $sent bytes" }
    }

    /** WPT RTCDataChannel-send-close-string-negotiated.window.js and its twin for bytes: a full buffer in a channel with an agreed id, closed at once */
    @Throws(Exception::class)
    suspend fun deliversAFullBufferWithAnId() {
        val config = ChannelConfig(label = "agreed", id = 5)
        var channel: DataChannel? = null
        var incoming: DataChannel? = null
        webRtc.connected(before = { offering, answering ->
            channel = offering.openChannel(config)
            incoming = answering.openChannel(config)
        }) { _, _ ->
            val from = channel!!.opened()
            var sent = 0L
            val bytes = ByteArray(65_536)
            while (sent < 20L * 1_024 * 1_024 && from.send(bytes)) sent += bytes.size
            from.close()
            var got = 0L
            within("everything to arrive", 120.seconds) { incoming!!.incoming.collect { got += (it as Message.Binary).bytes.size } }
            check(got == sent && incoming!!.failure == null) { "Got $got of $sent bytes, ${incoming!!.failure}" }
        }
    }
}
