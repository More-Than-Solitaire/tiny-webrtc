package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.DataChannel
import org.morethansolitaire.tinywebrtc.IceServer
import org.morethansolitaire.tinywebrtc.IceTransportPolicy
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionException
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.Route
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What has to work in a real web view, with both sides in one app. Each throws if it doesn't. Closing [canGetStuck] in web views before Chrome 80. */
class Loopback(private val webRtc: TinyWebRtc, private val canGetStuck: Boolean = false) {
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

    /** Both sides say in all offers and answers that they take 64 KB at most if the web view [tears] what's larger, and more otherwise, and know as soon as they're open what the other one takes */
    @Throws(Exception::class)
    suspend fun statesTheLargestMessageItTakes(tears: Boolean) {
        val offering = webRtc.connect()
        val answering = webRtc.connect()
        try {
            repeat(2) {
                val offer = offering.createOffer()
                val answer = answering.acceptOffer(offer)
                for (size in listOf(offer, answer).map {
                    it.largestMessage()
                }) {
                    check(if (tears) size in 1..65_536 else size > 65_536) { "It takes $size bytes" }
                }
                offering.acceptAnswer(answer)
                for (peer in listOf(offering, answering)) {
                    within("the connection") { peer.state.first { it == PeerConnectionState.OPEN } }
                    val most = peer.maxMessageSize
                    check(if (tears) most == 65_536L else most > 65_536) { "It sends up to $most bytes" }
                    val refusal = runCatching { peer.send(ByteArray(most.toInt() + 1)) }.exceptionOrNull()
                    check(refusal is IllegalArgumentException && "the other side's limit of $most" in refusal.message.orEmpty()) {
                        "A message over the limit gave $refusal"
                    }
                }
            }
        } finally {
            offering.close()
            answering.close()
        }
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

    /** The first message of a channel can be answered the moment it comes, though the other side sends it as soon as the channel is open there; [times] times */
    @Throws(Exception::class)
    suspend fun answersTheFirstMessage(times: Int = 20) = coroutineScope {
        var refused = 0
        repeat(times) {
            val offering = webRtc.connect()
            val answering = webRtc.connect()
            try {
                val answered = async { answering.incoming.first().let { answering.send("back") } }
                offering.acceptAnswer(answering.acceptOffer(offering.createOffer()))
                within("the channel opening") { offering.state.first { it == PeerConnectionState.OPEN } }
                check(offering.send("hello")) { "Not sent" }
                if (!within("the first message") { answered.await() }) refused++
            } finally {
                offering.close()
                answering.close()
            }
        }
        check(refused == 0) { "$refused of $times times, the first message came before the channel could send" }
    }

    /** Messages with nothing in them arrive too, which web views from 2019 can't do */
    @Throws(Exception::class)
    suspend fun carriesEmptyMessages() = webRtc.connected { offering, answering ->
        check(offering.send("") && offering.send(ByteArray(0)) && offering.send("end")) { "Not sent" }
        check((answering.next() as Message.Text).text.isEmpty()) { "The empty text is lost" }
        check((answering.next() as Message.Binary).bytes.isEmpty()) { "The empty bytes are lost" }
        check((answering.next() as Message.Text).text == "end") { "The last text is lost" }

        // closing has to wait for one too, though it has no bytes to wait for
        repeat(5) {
            val channel = offering.openChannel(ChannelConfig(label = "empty")).opened()
            check(channel.send("")) { "Not sent" }
            channel.close()
            check(answering.nextChannel().rest() == listOf("")) { "The empty text is lost when closing" }
        }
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

    /** Stats tell the route and count each channel by itself, and asking all the time loses nothing that waits when a channel closes */
    @Throws(Exception::class)
    suspend fun tellsHowItIsDoing() = webRtc.connected { offering, answering ->
        listOf(offering, answering).forEach { side ->
            val route = side.stats().route
            check(route == Route.DIRECT) { "In one device, the route is $route" }
        }
        val channel = offering.openChannel(ChannelConfig(label = "counted")).opened()
        val incoming = answering.nextChannel()
        val texts = List(40) { "$it ".padEnd(50_000, 'x') }
        coroutineScope {
            val asking =
                launch {
                    while (true) offering.stats()
                }
            val check = launch { incoming.checkRest(texts) }
            texts.forEach { check(channel.send(it)) { "Not sent" } }
            val sent = offering.statsWhen("everything to be counted") { (it.channels[channel]?.bytesSent ?: 0) >= 2_000_000 }
            check(sent.channels[channel]?.bytesSent == 2_000_000L) { "Counted ${sent.channels[channel]?.bytesSent} bytes" }
            check(sent.channels[offering.channel]?.bytesSent == 0L) {
                "The main channel sent ${sent.channels[offering.channel]?.bytesSent}"
            }
            channel.close()
            check(channel !in offering.stats().channels) { "A channel that was just closed is still there" }
            check.join()
            asking.cancel()
        }
        val sent = offering.statsWhen("the bytes sent") { (it.bytesSent ?: 0) >= 2_000_000 }
        check(channel !in sent.channels) { "A closed channel is still there" }
        val received = answering.statsWhen("the bytes received") { (it.bytesReceived ?: 0) >= 2_000_000 }
        check((received.bytesSent ?: 0) in 1 until 2_000_000) { "The side that only received sent ${received.bytesSent}" }
    }

    /** With [server], a TURN server, connections that may only use those work, and don't tell this device's address */
    @Throws(Exception::class)
    suspend fun usesOnlyTurnServers(server: IceServer) {
        val relayed = PeerConfig(iceServers = listOf(server), iceTransportPolicy = IceTransportPolicy.RELAY)
        for (other in listOf(relayed, PeerConfig())) {
            val candidates = mutableListOf<String>()
            val seen = { offer: String -> offer.also { candidates += it.lines().filter { line -> line.startsWith("a=candidate:") } } }
            webRtc.connected(changeOffer = seen, offeringConfig = relayed, answeringConfig = other) { offering, answering ->
                check(candidates.isNotEmpty() && candidates.all { " typ relay raddr 0.0.0.0 " in it }) { "It offers $candidates" }
                check(offering.send("hello")) { "Not sent" }
                check(answering.nextText() == "hello") { "Not the text that was sent" }
                checkRelayed(offering, answering)
            }
        }
        val trickling = PeerConfig(iceServers = listOf(server), iceTransportPolicy = IceTransportPolicy.RELAY, trickle = true)
        val offering = webRtc.connect(trickling)
        val answering = webRtc.connect(trickling)
        try {
            val answer = within("the answer") { answering.acceptOffer(offering.createOffer()) }
            within("the answer to be taken") { offering.acceptAnswer(answer) }
            for ((from, to) in listOf(offering to answering, answering to offering)) {
                val candidates = from.allCandidates()
                check(candidates.size > 1 && candidates.all { it.isLast || " typ relay raddr 0.0.0.0 " in it.candidate }) {
                    "It hands over ${candidates.map { it.candidate }}"
                }
                to.take(candidates)
            }
            answering.checkConnected(offering)
            checkRelayed(offering, answering)
        } finally {
            offering.close()
            answering.close()
        }
    }

    /**
     * A connection through the server [old] goes on through [new] once both sides were given that and restarted ICE, so that [end] can end the old one, and
     * straight once they may. A side that has them before the first offer starts with them.
     */
    @Throws(Exception::class)
    suspend fun changesToATurnServer(old: IceServer, new: IceServer, end: () -> Unit) {
        val config = PeerConfig(iceServers = listOf(old), iceTransportPolicy = IceTransportPolicy.RELAY, restartTimeout = 60.seconds)
        webRtc.connected(offeringConfig = config, answeringConfig = config) { offering, answering ->
            listOf(offering, answering).forEach { it.setIceServers(listOf(new)) }
            check(offering.send("still") && answering.nextText() == "still") { "Not what was sent" }
            val candidates = offering.restarts(answering).lines().filter { it.startsWith("a=candidate:") }
            check(candidates.isNotEmpty() && candidates.all { " typ relay " in it }) { "It offers $candidates" }
            end()
            repeat(10) {
                check(offering.send("$it") && answering.nextText() == "$it") { "Not what was sent" }
                delay(1.seconds)
            }
            checkRelayed(offering, answering)
            listOf(offering, answering).forEach { it.setIceServers(emptyList(), IceTransportPolicy.ALL) }
            offering.restarts(answering)
            within("the way without a server") { while (offering.stats().route == Route.RELAYED) delay(200.milliseconds) }
            check(answering.send("again") && offering.nextText() == "again") { "Not what was sent" }
        }
        val early = webRtc.connect()
        try {
            early.setIceServers(listOf(new), IceTransportPolicy.RELAY)
            val candidates = within("the offer") { early.createOffer() }.lines().filter { it.startsWith("a=candidate:") }
            check(candidates.isNotEmpty() && candidates.all { " typ relay " in it }) { "It offers $candidates" }
        } finally {
            early.close()
        }
    }

    /** Servers that WebRTC can't read are refused, and leave a connection that goes on and can restart ICE */
    @Throws(Exception::class)
    suspend fun refusesABadServer() = webRtc.connected { offering, answering ->
        val refusal = runCatching { offering.setIceServers(listOf(IceServer("nonsense:nowhere"))) }.exceptionOrNull()
        check(refusal is PeerConnectionException) { "It took them, or threw $refusal" }
        offering.restarts(answering)
        check(offering.send("hello") && answering.nextText() == "hello") { "Not what was sent" }
    }

    /** Restarts ICE with [other], which answers, and returns the offer for it */
    private suspend fun PeerConnection.restarts(other: PeerConnection): String {
        restartIce()
        val offer = within("the offer") { createOffer() }
        val answer = within("the answer") { other.acceptOffer(offer) }
        within("the answer to be taken") { acceptAnswer(answer) }
        return offer
    }

    /** Fails unless each of [sides] says that its connection goes through a TURN server */
    private suspend fun checkRelayed(vararg sides: PeerConnection) = sides.forEach { side ->
        val route = side.stats().route
        check(route == Route.RELAYED) { "Through a TURN server, the route is $route" }
    }

    /** Closing a channel loses nothing that was sent in it, though another channel is never quiet */
    @Throws(Exception::class)
    suspend fun closesAChannelWhileAnotherIsBusy() = webRtc.connected { offering, answering ->
        offering.floods(answering) {
            val busy =
                launch {
                    while (true) {
                        offering.bufferedAmount.first { it < 500_000 }
                        check(offering.send(ByteArray(50_000))) { "Not sent" }
                        // waiting for what's true already doesn't, and what arrives would pile up if nobody else got the thread
                        yield()
                    }
                }
            val receiving = launch { answering.incoming.collect {} }
            repeat(4) { number ->
                val channel = offering.openChannel(ChannelConfig(label = "$number")).opened()
                val texts = if (number % 2 == 0) listOf("bye") else List(40) { "$it ".padEnd(50_000, 'x') }
                texts.forEach { check(channel.send(it)) { "Not sent" } }
                channel.close()
                answering.nextChannel().checkRest(texts)
            }
            busy.cancel()
            receiving.cancel()
        }
    }

    /** Closing the connection loses nothing that waits in any channel, nor what's in one that was closed just before */
    @Throws(Exception::class)
    suspend fun deliversEveryChannelOnClose() = webRtc.connected { offering, answering ->
        val texts = List(25) { "$it ".padEnd(50_000, 'x') }
        val channels = List(3) { offering.openChannel(ChannelConfig(label = "$it")).opened() } + offering.channel
        val incoming = List(3) { answering.nextChannel() } + answering.channel
        // looked at only after it closed, so its few messages have to wait
        val unseen = offering.openChannel(ChannelConfig(label = "unseen")).opened()
        coroutineScope {
            val checks = incoming.map { launch { it.checkRest(texts) } }
            texts.forEach { text -> channels.forEach { check(it.send(text)) { "Not sent" } } }
            check(unseen.send("bye")) { "Not sent" }
            channels.first().close()
            offering.close()
            checks.forEach { it.join() }
        }
        within("the other side closing") { answering.state.first { it == PeerConnectionState.CLOSED } }
        val rest = within("the channels") { answering.incomingChannels.toList() }
        check(rest.map { it.config.label } == listOf("unseen")) { "Got ${rest.map { it.config.label }}" }
        check(rest.single().rest() == listOf("bye")) { "What nobody looked at is lost" }
        val failure = answering.failure
        val gotStuck = canGetStuck && failure?.message == "The other side can't be reached"
        if (gotStuck) println("Everything arrived, but closing got stuck")
        check(gotStuck || failure == null) { "Closing is not a failure: $failure" }
    }

    /** A main channel that's closed before it opens isn't mistaken for another one, whichever the app does first */
    @Throws(Exception::class)
    suspend fun closesItsMainChannelBeforeItOpens() = listOf(true, false).forEach { closesFirst ->
        var opened: DataChannel? = null
        webRtc.connected(
            before = { offering, _ ->
                if (closesFirst) offering.channel.close()
                opened = offering.openChannel(ChannelConfig(label = "files"))
                if (!closesFirst) offering.channel.close()
            },
        ) { offering, answering ->
            val files = checkNotNull(opened)
            val incoming = answering.nextChannel()
            check(incoming.config.label == "files") { "Got ${incoming.config.label}" }
            answering.channel.closed()
            check(answering.channel.config.label == "loopback") { "The main channel is ${answering.channel.config.label}" }
            check(files.send("hello") && incoming.nextText() == "hello") { "Not the text that was sent" }
            check(incoming.send("hi") && files.nextText() == "hi") { "Not the text that was sent back" }
            check(offering.state.value == PeerConnectionState.OPEN && answering.state.value == PeerConnectionState.OPEN) { "It closed" }
        }
    }

    /** Fails unless [texts] is what's still to come in this channel; keeps none of it, as some devices give an app little memory */
    private suspend fun DataChannel.checkRest(texts: List<String>) {
        var got = 0
        // next to a channel that never stops, 2 MB took a slow Android 9 emulator 60 seconds
        within("the end of ${config.label}", 180.seconds) {
            incoming.collect { message ->
                check((message as Message.Text).text == texts.getOrNull(got)) {
                    "${config.label}: message $got isn't the one that was sent"
                }
                got++
            }
        }
        check(got == texts.size) { "${config.label}: sent ${texts.size} texts and got $got" }
    }

    /** The connection goes on without its main channel, and closes with the last one */
    @Throws(Exception::class)
    suspend fun closesWithItsLastChannel() = webRtc.connected { offering, answering ->
        val channel = answering.openChannel(ChannelConfig(label = "last")).opened()
        val incoming = offering.nextChannel()
        check(offering.send("bye")) { "Not sent" }
        offering.channel.close()
        check(answering.channel.rest() == listOf("bye")) { "The last text of the main channel is lost" }
        check(incoming.send("still here")) { "Not sent" }
        check(channel.nextText() == "still here") { "Not the text that was sent" }
        check(offering.state.value == PeerConnectionState.OPEN && answering.state.value == PeerConnectionState.OPEN) { "It closed" }
        check(channel.send("end")) { "Not sent" }
        channel.close()
        check(incoming.rest() == listOf("end")) { "The last text is lost" }
        listOf(offering, answering).forEach { side ->
            within("the connection closing") { side.state.first { it == PeerConnectionState.CLOSED } }
            check(side.failure == null) { "Closing is not a failure: ${side.failure}" }
        }
    }
}
