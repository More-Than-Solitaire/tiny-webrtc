package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.morethansolitaire.tinywebrtc.PeerConnectionException
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.RtcCandidate
import org.morethansolitaire.tinywebrtc.engine.RtcChannel
import org.morethansolitaire.tinywebrtc.engine.RtcChannelConfig
import org.morethansolitaire.tinywebrtc.engine.RtcChannelState
import org.morethansolitaire.tinywebrtc.engine.RtcConfig
import org.morethansolitaire.tinywebrtc.engine.RtcConnection
import org.morethansolitaire.tinywebrtc.engine.RtcCryptor
import org.morethansolitaire.tinywebrtc.engine.RtcCryptorRules
import org.morethansolitaire.tinywebrtc.engine.RtcDescription
import org.morethansolitaire.tinywebrtc.engine.RtcDirection
import org.morethansolitaire.tinywebrtc.engine.RtcEncoding
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import org.morethansolitaire.tinywebrtc.engine.RtcTrack
import org.morethansolitaire.tinywebrtc.engine.RtcTransceiver
import org.morethansolitaire.tinywebrtc.engine.RtcVideoSource
import org.morethansolitaire.tinywebrtc.engine.addIceCandidate
import org.morethansolitaire.tinywebrtc.engine.createAnswer
import org.morethansolitaire.tinywebrtc.engine.createOffer
import org.morethansolitaire.tinywebrtc.engine.mainThread
import org.morethansolitaire.tinywebrtc.engine.setLocalDescription
import org.morethansolitaire.tinywebrtc.engine.setRemoteDescription
import org.morethansolitaire.tinywebrtc.engine.stats
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.time.measureTimedValue

/**
 * Checks of the engine with one that [newEngine] makes: two of its connections, which are in the same page, talk to each other. The microphone is a tone that the page makes, and nothing is
 * recorded or played aloud.
 */
@OptIn(EngineApi::class)
class EngineTests(
    /** Has a page hold back nothing of what isn't encrypted, to see that a test would notice; null where the web view itself always holds back what's sent */
    private val unguarded: String? = null,
    /** The same with what holds back, but with its steps in the order that lets some of it through; null where there's no such order */
    private val misordered: String? = null,
    private val newEngine: (RtcEngine.Events) -> RtcEngine,
) {
    /** Has a page hold back nothing but what the web view itself does, whatever it's told */
    private val alone =
        unguarded?.let { "$it; window.RTCPeerConnection = class extends RTCPeerConnection { guardAs() {} }" } ?: ALONE

    /** One side: a connection, and what it told */
    private class Side(engine: RtcEngine, encrypts: Boolean = false) : RtcConnection.Events {
        /** The connection */
        val connection = engine.connect(encrypts)

        /** The other side, which gets the candidates */
        lateinit var other: Side

        /** Candidates that came before the other side could take them */
        private val early = ArrayList<RtcCandidate>()

        /** Whether [early] is over */
        private var isReady = false

        /** What it told, in order */
        val told = Channel<String>(Channel.UNLIMITED)

        /** Its state */
        val state = MutableStateFlow("new")

        /** The other side's channel, once there's one */
        val channel = MutableStateFlow<RtcChannel?>(null)

        /** The lines in which the other side sends */
        val received = MutableStateFlow(emptyList<RtcTransceiver>())

        /** What to do right in the calls that say that an offer is needed, or that the other side has lines */
        var onNeed: () -> Unit = {}
        var onLines: () -> Unit = {}

        /** What to do right in the calls that say that something of its descriptions changed */
        var onLook: () -> Unit = {}

        override fun onNeeded() = onNeed()

        override fun onSignaling(state: String) {
            onLook()
            told.trySend("signaling $state")
        }

        /** The states of its search for candidates, in order */
        val searches = MutableStateFlow(emptyList<String>())

        override fun onGathering(state: String) {
            searches.value += state
        }

        override fun onState(state: String) {
            this.state.value = state
        }

        /** The state of its ICE */
        val ice = MutableStateFlow("new")

        override fun onIce(state: String) {
            ice.value = state
        }

        /** Makes a candidate one for the other side, if that calls its lines something else */
        var rename: (RtcCandidate) -> RtcCandidate = { it }

        override fun onCandidate(candidate: RtcCandidate) {
            onLook()
            if (isReady) other.connection.addCandidate(rename(candidate), null) else early += candidate
        }

        /** The other side knows this one's description now; on the engine's thread, like [onCandidate] */
        fun ready() {
            isReady = true
            for (it in early) other.connection.addCandidate(rename(it), null)
            early.clear()
        }

        override fun onChannel(channel: RtcChannel) {
            this.channel.value = channel
        }

        override fun onTransceivers(added: List<RtcTransceiver>, removed: List<RtcTransceiver>) {
            received.value = received.value + added - removed.toSet()
            if (added.isNotEmpty()) onLines()
        }
    }

    /** What a channel told: its messages, texts as they are and others as the list of their bytes */
    private class Ear(val channel: RtcChannel) : RtcChannel.Listener {
        /** The messages */
        val messages = Channel<String>(Channel.UNLIMITED)

        /** The state */
        val state = MutableStateFlow(channel.state)

        init {
            channel.listen(this)
        }

        override fun onState(state: RtcChannelState) {
            this.state.value = state
        }

        override fun onSent(bytes: Long) = Unit

        override fun onMessage(data: ByteArray, isText: Boolean) {
            messages.trySend(if (isText) data.decodeToString() else data.toList().toString())
        }
    }

    /** Does [block] with an engine and two of its connections, which it closes after that */
    private suspend fun withTwo(
        events: RtcEngine.Events = object : RtcEngine.Events {},
        prepare: (RtcEngine) -> Unit = {},
        block: suspend (RtcEngine, Side, Side) -> Unit,
    ) {
        val engine = newEngine(events)
        prepare(engine)
        val (one, two) = listOf(Side(engine), Side(engine))
        one.other = two
        two.other = one
        try {
            for (it in listOf(one, two)) it.connection.start(RtcConfig(), rollsBack = false, it)
            // a page that never answers a step would keep the test forever
            withTimeoutOrNull(5.minutes) { block(engine, one, two) }
                ?: error("The page doesn't answer; it told ${one.told.tryReceive().getOrNull()} first")
        } finally {
            for (it in listOf(one, two)) it.connection.release()
            engine.close()
        }
    }

    /** Has [offering] and [answering] agree on what there is */
    private suspend fun agree(offering: Side, answering: Side) {
        val offer = offering.connection.createOffer()
        check(offer.type == "offer" && offer.sdp.startsWith("v=0")) { "That's no offer: ${offer.type}" }
        offering.connection.setLocalDescription(offer)
        answering.connection.setRemoteDescription(offer)
        val answer = answering.connection.createAnswer()
        answering.connection.setLocalDescription(answer)
        offering.connection.setRemoteDescription(answer)
        // on the engine's thread, as they come there
        offering.connection.askStats(RtcConnection.Report { offering.ready() })
        answering.connection.askStats(RtcConnection.Report { answering.ready() })
    }

    /** What [block] returns, or fails saying [what] after a while */
    private suspend fun <T : Any> soon(what: String, limit: Duration = 60.seconds, block: suspend () -> T): T =
        withTimeoutOrNull(limit) { block() } ?: error("No $what within $limit")

    /** Does what's in [block], but fails as soon as [plain] says what got through that isn't encrypted, and asks it once more if the [block] fails, so that no other failure hides that */
    private suspend fun <T> unlessPlain(plain: suspend () -> String?, block: suspend () -> T): T = coroutineScope {
        val watch = launch {
            while (true) {
                plain()?.let { error(it) }
                delay(50.milliseconds)
            }
        }
        val done = runCatching { block() }
        watch.cancelAndJoin()
        (if (done.isSuccess) plain() else runCatching { plain() }.getOrNull())?.let { error("$it, and then ${done.exceptionOrNull()}") }
        done.getOrThrow()
    }

    /** Channels of both sides carry texts and bytes, tell their states, and close */
    @Throws(Exception::class)
    suspend fun channelsCarryMessages() = withTwo { _, one, two ->
        val ours = one.connection.openChannel(RtcChannelConfig("a \"label\""))!!
        val agreed = listOf(one, two).map { Ear(it.connection.openChannel(RtcChannelConfig("agreed", id = 7))!!) to it }
        val near = Ear(ours)
        check(!ours.send("too early")) { "It can't be open yet" }
        agree(one, two)
        soon("open channel") { near.state.first { it == RtcChannelState.OPEN } }
        check(ours.send("h\u00e9llo\n") && ours.send(byteArrayOf(0, 1, -1)))
        // web views from around 2019 lose such a message, so it's refused there
        val losesEmpty = one.connection.losesEmpty
        check(ours.send("") != losesEmpty) { "An empty message is lost here: $losesEmpty" }
        val theirs = soon("channel") { two.channel.first { it != null }!! }
        check(theirs.label == "a \"label\"") { theirs.label }
        // it has waited for somebody to listen
        val far = Ear(theirs)
        val sent = listOf("h\u00e9llo\n", "[0, 1, -1]", "").dropLast(if (losesEmpty) 1 else 0)
        val messages = sent.map { soon("message") { far.messages.receive() } }
        check(messages == sent) { "It got $messages" }
        check(theirs.send("back"))
        check(soon("answer") { near.messages.receive() } == "back")
        for ((ear, side) in agreed) {
            soon("agreed channel") { ear.state.first { it == RtcChannelState.OPEN } }
            check(side.channel.value !== null || side === one) { "Only the announced one is told" }
        }
        ours.close()
        soon("end of the channel") { near.state.first { it == RtcChannelState.CLOSED } }
        soon("end of the other side's") { far.state.first { it == RtcChannelState.CLOSED } }
    }

    /**
     * Every description of this side that the app gets says that it takes 64 KB at most if the web view [tears] what's larger, and more otherwise. The app hands them back as they are, and that doesn't
     * limit what this side sends if the web view [sendsMore] than that and the other side takes it.
     */
    @Throws(Exception::class)
    suspend fun statesTheLargestMessageItTakes(tears: Boolean, sendsMore: Boolean) {
        val problems = Channel<String>(Channel.UNLIMITED)
        val events =
            object : RtcEngine.Events {
                override fun onProblem(text: String, isError: Boolean) {
                    problems.trySend(text)
                }
            }
        withTwo(events) { _, one, two ->
            val near = one.connection.openChannel(RtcChannelConfig("large"))!!
            val state = Ear(near).state

            fun limited(it: RtcDescription) = it.also {
                val size = it.sdp.largestMessage()
                check(if (tears) size in 1..65_536 else size > 65_536) { "This ${it.type} takes $size bytes" }
            }
            // later ones say it too
            for (turn in 1..2) {
                val offer = limited(one.connection.createOffer())
                one.connection.setLocalDescription(offer)
                limited(one.connection.local!!)
                two.connection.setRemoteDescription(offer)
                val answer = limited(two.connection.createAnswer())
                two.connection.setLocalDescription(answer)
                limited(two.connection.local!!)
                one.connection.setRemoteDescription(answer)
                if (turn > 1) continue
                one.connection.askStats(RtcConnection.Report { one.ready() })
                two.connection.askStats(RtcConnection.Report { two.ready() })
                soon("open channel") { state.first { it == RtcChannelState.OPEN } }
                if (!tears) continue
                check(!near.send("a".repeat(65_537))) { "It took more than the other side does" }
                val problem = soon("reason") { problems.receive() }
                check("65537 bytes" in problem && "the other side's limit of 65536" in problem) { problem }
                check(near.send("a".repeat(65_536))) { "It didn't take as much as the other side does" }
                val far = Ear(soon("channel") { two.channel.first { it != null }!! })
                check(soon("message") { far.messages.receive() }.length == 65_536) { "Not the whole message" }
            }
        }
        if (!sendsMore) return
        withTwo { _, one, two ->
            val near = one.connection.openChannel(RtcChannelConfig("larger"))!!
            val state = Ear(near).state
            val offer = one.connection.createOffer()
            one.connection.setLocalDescription(offer)
            two.connection.setRemoteDescription(offer)
            val answer = two.connection.createAnswer()
            two.connection.setLocalDescription(answer)
            one.connection.setRemoteDescription(RtcDescription(answer.type, answer.sdp.withMaximum(262_144)))
            one.connection.askStats(RtcConnection.Report { one.ready() })
            two.connection.askStats(RtcConnection.Report { two.ready() })
            soon("open channel") { state.first { it == RtcChannelState.OPEN } }
            // one message alone is never torn
            check(near.send("a".repeat(200_000))) { "What this side takes limits what it sends" }
            val far = Ear(soon("channel") { two.channel.first { it != null }!! })
            check(soon("message") { far.messages.receive() }.length == 200_000) { "Not the whole message" }
        }
    }

    /** What the app wants is done in its order, says how it went, and nothing comes after closing */
    @Throws(Exception::class)
    suspend fun stepsAreDoneInTheirOrder() = withTwo { _, one, two ->
        one.connection.openChannel(RtcChannelConfig("a"))
        val refused = runCatching { two.connection.addIceCandidate(RtcCandidate("candidate:1 1 udp 1 10.0.0.1 9 typ host", "0", 0)) }
        check(refused.exceptionOrNull() is PeerConnectionException) { "There's no description yet: $refused" }
        val bad = runCatching { two.connection.setRemoteDescription(RtcDescription("offer", "nonsense")) }
        check(bad.exceptionOrNull() is PeerConnectionException) { "That's no description: $bad" }
        agree(one, two)
        check(one.connection.signaling == "stable" && one.connection.local?.type == "offer" && one.connection.remote?.type == "answer")
        soon("connection") { one.state.first { it == "connected" } }
        // WebRTC gives the same report again for some 50 ms, and that can be the one from before there was a candidate
        soon("way to the other side in the stats") {
            while ("candidate-pair" !in one.connection.stats()) delay(10.milliseconds)
        }
        one.connection.close()
        check(one.connection.state == "closed" && one.connection.signaling == "closed")
        val late = runCatching { one.connection.createOffer() }
        check(late.exceptionOrNull() is PeerConnectionException) { "It's closed: $late" }
        check(one.connection.openChannel(RtcChannelConfig("late")) == null)
        val told = buildList { while (true) add(one.told.tryReceive().getOrNull() ?: break) }
        check(told == listOf("signaling have-local-offer", "signaling stable", "signaling closed")) { "It told $told" }
        // the other one hears that nothing comes any more
        soon("end at the other side") { two.state.first { it == "disconnected" || it == "failed" || it == "closed" } }
    }

    /**
     * Connections and lines end right after something was set about their senders, on a device that's busy, and another connection in the same web view goes on. WebRTC in Chrome 110 to 144
     * reads what's gone by then, which would crash the web view with all connections.
     */
    @Throws(Exception::class)
    suspend fun linesEndRightAfterSomethingWasSet() = withTwo { engine, one, two ->
        val page = one.connection.page
        val ours = Ear(one.connection.openChannel(RtcChannelConfig("goes on"))!!)
        agree(one, two)
        soon("open channel") { ours.state.first { it == RtcChannelState.OPEN } }
        val far = Ear(soon("channel") { two.channel.first { it != null }!! })
        page.run(BUSY)
        for (round in 1..ROUNDS) {
            for (way in listOf("closed", "stopped", "turned down")) {
                val (from, to) = listOf(Side(engine), Side(engine))
                from.other = to
                to.other = from
                for (it in listOf(from, to)) it.connection.start(RtcConfig(), rollsBack = false, it)
                val lines = List(LINES) {
                    from.connection.addTransceiver(RtcTrack.AUDIO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
                }
                agree(from, to)
                val answer = if (way == "turned down") {
                    val offer = from.connection.createOffer()
                    from.connection.setLocalDescription(offer)
                    to.connection.setRemoteDescription(offer)
                    to.connection.createAnswer().let { RtcDescription(it.type, it.sdp.replace(Regex("m=audio \\d+"), "m=audio 0")) }
                } else {
                    null
                }
                for (it in lines) check(it.sender.setParameters(listOf(RtcEncoding(maxBitrate = 20_000 + round)), null))
                when (way) {
                    "closed" -> from.connection.release()
                    "stopped" -> for (it in lines) it.stop(now = true)
                    else -> from.connection.setRemoteDescription(answer!!)
                }
                // this comes back once the page is through with it, or fails if the page is gone
                if (way != "closed") from.connection.createOffer()
                for (it in listOf(from, to)) it.connection.release()
                check(ours.channel.send("$round $way")) { "The other connection is gone in round $round, $way" }
                check(soon("message in round $round, $way") { far.messages.receive() } == "$round $way")
            }
        }
        page.run("busy.forEach((it) => it.terminate())")
    }

    /**
     * What the app does with a line that it stopped, while the page still waits to end it, doesn't open the microphone again: it closes and stays closed, by what the app hears and by the tracks
     * themselves. A new track gets another line then, and is sent.
     */
    @Throws(Exception::class)
    suspend fun aLineThatEndsOpensNothing() {
        val microphone = MutableStateFlow<Boolean?>(null)
        val events =
            object : RtcEngine.Events {
                override fun onMicrophone(isOpen: Boolean) {
                    microphone.value = isOpen
                }
            }
        withTwo(events) { engine, one, two ->
            engine.mute(microphone = false, playing = false)
            val page = one.connection.page
            // how many tracks of a microphone are open, and how many there were
            val tracks = MutableStateFlow(-1 to -1)
            val number = engine.hearSize { open, all -> tracks.value = open to all }
            page.run(MADE_UP)
            page.run(
                """
                {
                  const opens = navigator.mediaDevices.getUserMedia, given = [];
                  navigator.mediaDevices.getUserMedia = (it) => opens(it).then((stream) => { given.push(...stream.getTracks()); return stream; });
                  setInterval(() => bridge.post('0 shown $number\n' + given.filter((it) => it.readyState === 'live').length + ' ' + given.length), 100);
                  const sets = RTCRtpSender.prototype.setParameters;
                  RTCRtpSender.prototype.setParameters = function (all) { return sets.call(this, all).then(() => new Promise((done) => setTimeout(done, 200))); };
                }
                """.trimIndent(),
            )
            val sender = one.connection.addTrack(engine.microphone("first"), emptyList())
            agree(one, two)
            soon("microphone") { microphone.first { it == true }!! }
            soon("open track") { tracks.first { it.first > 0 } }

            check(sender.setParameters(listOf(RtcEncoding(maxBitrate = 20_000)), null))
            sender.transceiver.stop(now = false)
            check(sender.setTrack(engine.microphone("second"))) { "It should only end with the next offer" }
            delay(3.seconds)
            check(microphone.value == false && tracks.value.first == 0) {
                "The microphone is open: ${microphone.value}, and ${tracks.value.first} of its ${tracks.value.second} tracks"
            }

            val ended = one.connection.addTransceiver(RtcTrack.AUDIO, null, RtcDirection.RECV_ONLY, emptyList(), emptyList())
            check(ended.sender.setParameters(listOf(RtcEncoding(maxBitrate = 20_000)), null))
            ended.stop(now = false)
            val again = one.connection.addTrack(engine.microphone("third"), emptyList())
            agree(one, two)
            soon("microphone in another line") { microphone.first { it == true }!! }
            check(again.transceiver !== ended && !again.transceiver.isStopped) { "The new track is in the line that ended" }
            engine.stopHearing(number)
        }
    }

    /** One track is sent in both directions of a line, turned off, taken out and given back, and the microphone closes with the last sender */
    @Throws(Exception::class)
    suspend fun soundGoesBothWays() {
        val microphone = MutableStateFlow<Boolean?>(null)
        val problems = MutableStateFlow(emptyList<String>())
        val events =
            object : RtcEngine.Events {
                override fun onMicrophone(isOpen: Boolean) {
                    microphone.value = isOpen
                }

                override fun onProblem(text: String, isError: Boolean) {
                    problems.value += text
                }
            }
        withTwo(events) { engine, one, two ->
            engine.mute(microphone = false, playing = true)
            one.connection.page.run(MADE_UP)
            val track = engine.microphone("a-tone")
            val sender = one.connection.addTrack(track, listOf("first", "second"))
            agree(one, two)
            val line = soon("line") { two.received.first { it.isNotEmpty() }.single() }
            check(line.isAudio && line.remoteTrack.id == "a-tone" && line.remoteStreams == listOf("first", "second")) {
                "It has ${line.remoteTrack.id} in ${line.remoteStreams}"
            }
            soon("microphone") { microphone.first { it == true }!! }
            hears(two, isLoud = true)
            check(sender.transceiver.currentDirection == RtcDirection.SEND_ONLY) { "${sender.transceiver.currentDirection}" }
            track.enable(false)
            hears(two, isLoud = false)
            track.enable(true)
            hears(two, isLoud = true)
            // the same track the other way, in the same line
            two.connection.addTrack(track, listOf("back"))
            agree(two, one)
            val back = soon("line back") { one.received.first { it.isNotEmpty() }.single() }
            check(back === sender.transceiver && one.connection.transceivers().size == 1) { "It should be the same line" }
            hears(one, isLoud = true)
            check(sender.setTrack(null))
            hears(two, isLoud = false)
            check(sender.setTrack(track))
            hears(two, isLoud = true)
            // the app gives it up, but its senders have it until the connections close
            track.release()
            check(!track.isEnded)
            one.connection.close()
            two.connection.close()
            check(track.isEnded)
            soon("end of the microphone") { microphone.first { it == false }!! }
        }
        check(problems.value.isEmpty()) { "It told ${problems.value}" }
    }

    /** The other side hears of the streams that the app gives a line which it didn't make itself, with the answer and with a later offer */
    @Throws(Exception::class)
    suspend fun offeredLinesHaveStreams() = withTwo { _, one, two ->
        val mine = one.connection.addTransceiver(RtcTrack.AUDIO, null, RtcDirection.RECV_ONLY, emptyList(), emptyList())
        val offer = one.connection.createOffer()
        one.connection.setLocalDescription(offer)
        two.connection.setRemoteDescription(offer)
        val theirs = two.connection.transceivers().single()
        check(theirs.setDirection(RtcDirection.SEND_ONLY))
        theirs.sender.setStreams(listOf("first", "second"))
        val answer = two.connection.createAnswer()
        two.connection.setLocalDescription(answer)
        one.connection.setRemoteDescription(answer)
        check(mine.remoteStreams == listOf("first", "second")) { "It's in ${mine.remoteStreams} after the answer" }
        theirs.sender.setStreams(listOf("third"))
        agree(two, one)
        check(mine.remoteStreams == listOf("third")) { "It's in ${mine.remoteStreams} after another offer" }
    }

    /**
     * Sound that arrives and can't be decrypted isn't heard, which mustn't be taken for a want of sound outputs: the page would start everything that plays again and again, and the log would name
     * the wrong reason. The page looks every 2 seconds.
     */
    @Throws(Exception::class)
    suspend fun soundWithoutItsKeyIsNoLackOfOutputs() {
        val problems = MutableStateFlow(emptyList<String>())
        val engine =
            newEngine(
                object : RtcEngine.Events {
                    override fun onProblem(text: String, isError: Boolean) {
                        problems.value += text
                    }
                },
            )
        val (one, two) = listOf(Side(engine, true), Side(engine, true))
        one.other = two
        two.other = one
        try {
            for (it in listOf(one, two)) it.connection.start(RtcConfig(), rollsBack = false, it)
            engine.mute(microphone = false, playing = true)
            one.connection.page.run(MADE_UP)
            val sender = one.connection.addTrack(engine.microphone("a-tone"), listOf("first"))
            agree(one, two)
            val line = soon("line") { two.received.first { it.isNotEmpty() }.single() }
            val key = "a secret nobody may see".encodeToByteArray()
            Crypt(sender::encrypt).it.apply {
                setKey(0, key)
                turn(true)
            }

            /** Three looks at least, in which it must be silent */
            suspend fun isOnlySilent(what: String) {
                hears(two, isLoud = false)
                delay(7.seconds)
                check(problems.value.isEmpty()) { "$what, it told ${problems.value}" }
            }
            soon("connection") { two.state.first { it == "connected" } }
            isOnlySilent("Without a cryptor")
            val reads = Crypt(line::decrypt)
            reads.it.turn(true)
            isOnlySilent("Without a key")
            reads.it.setKey(0, "another one".encodeToByteArray())
            isOnlySilent("With another key")
            reads.it.setKey(0, key)
            hears(two, isLoud = true)
            check(problems.value.isEmpty()) { "It told ${problems.value}" }
        } finally {
            for (it in listOf(one, two)) it.connection.release()
            engine.close()
        }
    }

    /**
     * A connection that encrypts is asked for the offer that turns down a line it stopped. On iOS that offer is what WebKit's own stop waits for, and WebKit's stop is what would fire
     * negotiationneeded, so the page asks for it instead; an app that offers when it's asked gets to turn the line down, which nobody else would ask for.
     */
    @Throws(Exception::class)
    suspend fun asksForAnOfferWhenAStoppedLineWaits() {
        val engine = newEngine(object : RtcEngine.Events {})
        val (one, two) = listOf(Side(engine, true), Side(engine, true))
        one.other = two
        two.other = one
        try {
            for (it in listOf(one, two)) it.connection.start(RtcConfig(), rollsBack = false, it)
            one.connection.page.run(MADE_UP)
            one.connection.addTrack(engine.microphone("a-tone"), emptyList())
            agree(one, two)
            val line = soon("a line two receives in") { two.received.first { it.isNotEmpty() }.single() }
            soon("connection") { two.state.first { it == "connected" } }
            val asked = MutableStateFlow(false)
            two.onNeed = {
                two.onNeed = {}
                asked.value = true
            }
            line.stop(now = false)
            soon("the page to ask two for an offer") { asked.first { it } }
        } finally {
            for (it in listOf(one, two)) it.connection.release()
            engine.close()
        }
    }

    /** The app gets what arrives and what the microphone hears, in whole blocks of 20 ms of which none is missing, until it doesn't want them any more */
    @Throws(Exception::class)
    suspend fun soundIsGivenAsSamples() = withTwo { engine, one, two ->
        engine.mute(microphone = false, playing = true)
        one.connection.page.run(MADE_UP)
        val recorded = Blocks()
        engine.addMicrophoneListener(recorded)
        one.connection.addTrack(engine.microphone("a-tone"), emptyList())
        agree(one, two)
        val line = soon("line") { two.received.first { it.isNotEmpty() }.single() }
        val arrived = Blocks()
        line.remoteTrack.addSampleListener(arrived)
        soon("samples of the microphone") { recorded.loud.first { it > 10 } }
        soon("samples of what arrives") { arrived.loud.first { it > 10 } }
        line.remoteTrack.removeSampleListener(arrived)
        delay(500.milliseconds)
        val before = arrived.count
        val others = recorded.count
        delay(500.milliseconds)
        check(arrived.count == before && recorded.count > others) {
            "It got ${arrived.count} blocks after $before, and ${recorded.count} after $others"
        }
        for (it in listOf(recorded, arrived)) check(it.problem == null) { it.problem!! }
    }

    /** What's sent of the microphone is only what the app made of it, a far quieter tone, and nothing before that and while it fails */
    @Throws(Exception::class)
    suspend fun theMicrophonesSoundCanBeChanged() {
        var count = 0
        val changer =
            RtcEngine.SoundChanger { data, _ ->
                check(++count > 50) { "Not yet" }
                // of 500 Hz or so
                for (at in 1 until data.size step 2) data[at] = if (at / 100 % 2 == 0) QUIET else (-QUIET).toByte()
            }
        withTwo(prepare = { it.changeMicrophone(changer, mainThread()) }) { engine, one, two ->
            engine.mute(microphone = false, playing = true)
            one.connection.page.run(MADE_UP)
            one.connection.addTrack(engine.microphone("a-tone"), emptyList())
            val (recorded, arrived) = listOf(Blocks(), Blocks())
            engine.addMicrophoneListener(recorded)
            agree(one, two)
            soon("line") { two.received.first { it.isNotEmpty() }.single() }.remoteTrack.addSampleListener(arrived)
            soon("the changed sound") { while (minOf(recorded.loudest, arrived.loudest) < 2) delay(20.milliseconds) }
            delay(3.seconds)
            // what arrives was coded meanwhile, which makes edges louder; the tone as it was has 127
            check(recorded.loudest <= QUIET && arrived.loudest < 40) {
                "Not only the changed sound went out: ${recorded.loudest} and ${arrived.loudest} instead of $QUIET"
            }
        }
        check(count > 100) { "It only got $count blocks" }
    }

    /** Counts blocks of sound */
    private class Blocks : RtcTrack.SampleListener {
        /** How many there were */
        @Volatile
        var count = 0L

        /** What was wrong with one, or null */
        @Volatile
        var problem: String? = null

        /** The higher byte of the loudest sample so far */
        @Volatile
        var loudest = 0

        /** How many of them weren't silent */
        val loud = MutableStateFlow(0)

        /** How many silent ones there were in a row, now and at most, each of 20 ms */
        private var quiet = 0

        @Volatile
        var longest = 0

        override fun onSamples(data: ByteArray, rate: Int, number: Long) {
            if (number != count || data.size != rate / 50 * 2) problem = "Block $number after $count, with ${data.size} bytes at $rate"
            count = number + 1
            loudest = maxOf(loudest, (1 until data.size step 2).maxOf { data[it] }.toInt())
            // the higher byte of a sample comes second
            if ((1 until data.size step 2).any { data[it] > 10 }) {
                loud.value++
                quiet = 0
            } else {
                longest = maxOf(longest, ++quiet)
            }
        }
    }

    /** Waits until [side] hears something, or nothing for a second */
    private suspend fun hears(side: Side, isLoud: Boolean) {
        var last = ""
        var times = 0
        val isDone =
            withTimeoutOrNull(60.seconds) {
                while (times < if (isLoud) 1 else 10) {
                    // the page's script gives its number first in the entry it adds
                    last = side.connection.stats().substringAfter("\"loudness\":", "").substringBefore(',')
                    val level = checkNotNull(last.toDoubleOrNull()) { "The page doesn't say how loud it is: $last" }
                    times = if (if (isLoud) level > 0.1 else level < 0.005) times + 1 else 0
                    delay(100.milliseconds)
                }
                true
            }
        check(isDone == true) { "It should be ${if (isLoud) "loud" else "silent"}, and hears $last" }
    }

    /** On iOS, no line for video has H.265, whichever side made it, and also if the app asks for it, or for nothing else */
    @Throws(Exception::class)
    suspend fun leavesOutH265() = withTwo { engine, one, two ->
        val h265 = "H265/90000"
        engine.codecs.ask()
        soon("codecs") { while (!engine.codecs.isKnown) delay(50.milliseconds) }
        val its = engine.codecs.of(sends = false, isAudio = false)!!.codecs.filter { it.mimeType.equals("video/H265", ignoreCase = true) }
        check(its.isNotEmpty()) { "This web view has no H.265 to leave out" }
        val line = one.connection.addTransceiver(RtcTrack.VIDEO, null, RtcDirection.SEND_RECV, emptyList(), emptyList())
        for (asked in listOf(emptyList(), its)) {
            check(line.prefer(asked)) { "The line has ended" }
            val offer = one.connection.createOffer().sdp
            check(h265 !in offer && "H264/90000" in offer && "VP8/90000" in offer) { "It asked for $asked, and it offers $offer" }
        }
        val offer = one.connection.createOffer()
        one.connection.setLocalDescription(offer)
        two.connection.setRemoteDescription(offer)
        check(soon("line") { two.received.first { it.isNotEmpty() }.single() }.prefer(its)) { "The other line has ended" }
        val answer = two.connection.createAnswer().sdp
        check(h265 !in answer && "H264/90000" in answer && "VP8/90000" in answer) { "It answers $answer" }
    }

    /** Tells how many frames the other side sends, and how large they are, also after they have another size, until nobody wants to know */
    @Throws(Exception::class)
    suspend fun countsTheFramesOfTheOtherSide() = withPictures { track, draw ->
        val told = MutableStateFlow(0 to "")
        val listener = RtcTrack.FrameListener { count, width, height ->
            check(count > 0) { "It told of $count" }
            told.value = told.value.first + count to "$width x $height"
        }
        track.addFrameListener(listener)
        soon("20 frames of the first size") { told.first { it.first >= 20 && it.second == "160 x 120" } }
        draw(120, 160, 1)
        soon("frames of the second size") { told.first { it.second == "120 x 160" } }
        val before = told.value.first
        delay(2_000.milliseconds)
        // 15 a second are drawn
        check(told.value.first - before in 5..45) { "It told of ${told.value.first - before} in 2 seconds" }
        track.removeFrameListener(listener)
        delay(500.milliseconds)
        val after = told.value.first
        delay(500.milliseconds)
        check(told.value.first == after) { "It goes on" }
    }

    /** Counts the frames that arrive in [line] */
    private fun framesOf(line: RtcTransceiver) = MutableStateFlow(0).also { all ->
        line.remoteTrack.addFrameListener { count, _, _ -> all.value += count }
    }

    /**
     * The first line of a connection ends, and the others go on: what's sent in them, new ones, and what the other side offers. The app sees nothing of the one that ended any more, also if
     * the web view can't end it and the other side puts a track of its own there.
     */
    @Throws(Exception::class)
    suspend fun theFirstLineCanEnd() = withTwo { _, one, two ->
        val page = one.connection.page
        page.run(PICTURES)
        page.run("drawn.size(160, 120, 0)")
        // the page makes the pictures, and [side] is the first or the second connection there
        fun draw(side: Int, line: Int) =
            page.run("Array.from(connections.values())[$side].senderOf($line).replaceTrack(drawn.track.clone())")

        fun add(side: Side, direction: RtcDirection) =
            side.connection.addTransceiver(RtcTrack.VIDEO, null, direction, emptyList(), emptyList())

        suspend fun RtcTransceiver.shows(what: String) {
            val before = framesOf(this).also { delay(500.milliseconds) }.value
            framesOf(this).let { now -> soon("pictures in $what after $before") { now.first { it >= 5 } } }
        }
        val first = add(one, RtcDirection.SEND_RECV)
        val second = add(one, RtcDirection.SEND_ONLY)
        agree(one, two)
        soon("connection") { two.state.first { it == "connected" } }
        draw(0, 1)
        draw(0, 2)
        val (theirFirst, theirSecond) = soon("both lines") { two.received.first { it.size == 2 } }
        theirFirst.shows("the first line")
        theirSecond.shows("the second line")
        val mid = first.mid
        val old = framesOf(first)

        first.stop(now = true)
        check(first.isStopped && first.direction == RtcDirection.STOPPED && first.remoteTrack.isEnded) { "It hasn't ended" }
        agree(one, two)
        check(one.connection.transceivers() == listOf(second)) { "There are ${one.connection.transceivers().map { it.mid }}" }
        check(two.received.value == listOf(theirSecond)) { "The other side still gets it" }
        theirSecond.shows("the second line after the first ended")

        // the web view can't take the place of the one that ended
        val third = add(one, RtcDirection.SEND_ONLY)
        agree(one, two)
        draw(0, 3)
        check(third.mid != null && one.connection.transceivers() == listOf(second, third)) { "The third line isn't there" }
        soon("the third line") { two.received.first { it.size == 2 } }.last().shows("the third line")

        // the other side finds the first one free if it only rests, and otherwise has a new one
        val free = two.connection.transceivers().firstOrNull { it.mid == mid && !it.isStopped && it.remoteTrack === theirFirst.remoteTrack }
        println("The first line ${if (free == null) "ended" else "rests"}")
        if (free == null) add(two, RtcDirection.SEND_ONLY) else free.setDirection(RtcDirection.SEND_ONLY)
        draw(1, if (free == null) 1 else -1)
        agree(two, one)
        val came = soon("the other side's line") { one.received.first { it.isNotEmpty() } }.single()
        check(came !== first && !came.isStopped && came.direction == RtcDirection.RECV_ONLY) {
            "It's the old one, or it goes ${came.direction}"
        }
        came.shows("the other side's line")
        check(first.isStopped && old.value == 0) { "The old line has ${old.value} frames" }
        theirSecond.shows("the second line at the end")
    }

    /**
     * A connection says that it's connected though the app stopped one of its lines between its offer and the answer, and still does after the next ones. iOS's web view says "connecting" for
     * good then, as it goes on counting what the line would have used.
     */
    @Throws(Exception::class)
    suspend fun aLineCanEndBeforeTheAnswer() = withTwo { _, one, two ->
        val (first, second) = List(2) {
            one.connection.addTransceiver(RtcTrack.AUDIO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
        }
        val offer = one.connection.createOffer()
        one.connection.setLocalDescription(offer)
        second.stop(now = true)
        two.connection.setRemoteDescription(offer)
        val answer = two.connection.createAnswer()
        two.connection.setLocalDescription(answer)
        one.connection.setRemoteDescription(answer)
        one.connection.askStats(RtcConnection.Report { one.ready() })
        two.connection.askStats(RtcConnection.Report { two.ready() })

        suspend fun isConnected(what: String) {
            for ((side, name) in listOf(one to "this side", two to "the other side")) {
                withTimeoutOrNull(30.seconds) { side.state.first { it == "connected" } }
                    ?: error("The connection of $name is ${side.state.value} $what, and ICE ${side.ice.value}")
                withTimeoutOrNull(5.seconds) { side.ice.first { it == "connected" || it == "completed" } }
                    ?: error("ICE of $name is ${side.ice.value} $what")
            }
        }
        isConnected("at first")
        for (round in 1..3) {
            agree(one, two)
            // what comes late would come by then
            delay(1.seconds)
            isConnected("after $round more descriptions of each")
        }
        check(one.connection.transceivers() == listOf(first)) { "There are ${one.connection.transceivers().map { it.mid }}" }
    }

    /** Tells soon that something arrives again in a line that was out of use for a while, and doesn't wait for as many packets as came before */
    @Throws(Exception::class)
    suspend fun tellsWhatArrivesAgain() = withTwo { _, one, two ->
        val page = one.connection.page
        page.run(PICTURES)
        val ours = one.connection.addTransceiver(RtcTrack.VIDEO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
        agree(one, two)
        val theirs = soon("line") { two.received.first { it.isNotEmpty() }.single() }
        val arrives = Channel<Boolean>(Channel.UNLIMITED)
        theirs.watch { arrives.trySend(it) }
        page.run("drawn.size(160, 120, 0); connections.values().next().value.senderOf(1).replaceTrack(drawn.track)")
        check(soon("the first packets") { arrives.receive() }) { "They aren't the first" }
        // some 15 packets a second, so it would take as long again to have as many
        delay(8.seconds)
        ours.setDirection(RtcDirection.INACTIVE)
        agree(one, two)
        delay(1.seconds)
        check(arrives.tryReceive().isFailure) { "Something arrives in a line that's out of use" }
        ours.setDirection(RtcDirection.SEND_ONLY)
        agree(one, two)
        val (isFirst, time) = measureTimedValue { soon("packets again", limit = 6.seconds) { arrives.receive() } }
        println("It arrives again after $time")
        check(!isFirst) { "They came as the first" }
    }

    /**
     * Does [block] with the other side's track, which shows a picture that moves, red, green, blue and white at the corners, 160 by 120, and with what draws one of another size from then
     * on, turned so many times. The page makes it, as the engine has no pictures of its own everywhere.
     */
    suspend fun withPictures(block: suspend (RtcTrack, draw: (width: Int, height: Int, turn: Int) -> Unit) -> Unit) =
        withTwo { _, one, two ->
            val page = one.connection.page
            page.run(PICTURES)
            val line = one.connection.addTransceiver(RtcTrack.VIDEO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
            agree(one, two)
            val track = soon("line") { two.received.first { it.isNotEmpty() }.single() }.remoteTrack
            soon("connection") { two.state.first { it == "connected" } }
            // only the first one has a line of its own making
            page.run("drawn.size(160, 120, 0); connections.values().next().value.senderOf(1).replaceTrack(drawn.track)")
            check(line === one.connection.transceivers().single())
            block(track) { width, height, turn -> page.run("drawn.size($width, $height, $turn)") }
        }

    /**
     * Does [block] with a source, a track of it that one connection sends, and the other side's. If that side [likesH265] best, it makes the offer, and it fails if it's sent any in the end.
     */
    suspend fun withSource(
        events: RtcEngine.Events,
        likesH265: Boolean = false,
        block: suspend (RtcVideoSource, ours: RtcTrack, theirs: RtcTrack) -> Unit,
    ) = withTwo(events) { engine, one, two ->
        val source = engine.source()
        val ours = engine.video("pictures", source)
        one.connection.addTrack(ours, listOf("app"))
        val theirs =
            if (likesH265) {
                // as a browser would, since the engine leaves it out
                two.connection.page.run(LIKING_H265)
                val line = two.connection.addTransceiver(RtcTrack.VIDEO, null, RtcDirection.RECV_ONLY, emptyList(), emptyList())
                agree(two, one)
                val seen = one.connection.remote?.sdp.orEmpty()
                check("H265/90000" in seen) { "The app should see what it set, and it sees $seen" }
                line.remoteTrack
            } else {
                agree(one, two)
                soon("line") { two.received.first { it.isNotEmpty() }.single() }.remoteTrack
            }
        soon("connection") { two.state.first { it == "connected" } }
        block(source, ours, theirs)
        if (likesH265) {
            // they're those of a moment ago
            val stats = soon("codec in the stats") {
                var last = one.connection.stats()
                while (Regex("video/(H26|VP)", RegexOption.IGNORE_CASE) !in last) {
                    delay(100.milliseconds)
                    last = one.connection.stats()
                }
                last
            }
            check("H265" !in stats) { "It sends H.265: $stats" }
        }
        ours.release()
        source.release()
    }

    /**
     * Has the other side see black soon after a track is turned off, by the colors of what arrives, and its pictures again once it's on. That's so right after it came on, with a picture that stands
     * still, and for one that's off before anybody gets it. The page makes the pictures and looks at them, as the engine has none of its own everywhere.
     */
    @Throws(Exception::class)
    suspend fun aTrackThatIsTurnedOffIsBlack() = withTwo { engine, one, two ->
        val page = one.connection.page
        val seen = Channel<Pair<Boolean, Int>>(Channel.UNLIMITED)
        val eye = engine.hearSize { isBlack, ms -> seen.trySend((isBlack == 2) to ms) }
        one.connection.addTransceiver(RtcTrack.VIDEO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
        agree(one, two)
        soon("connection") { two.state.first { it == "connected" } }

        suspend fun turns(isOn: Boolean) {
            while (seen.tryReceive().isSuccess) Unit
            page.run("turnTrack(91, $isOn); lookedFrom = performance.now()")
            val (_, ms) = soon(if (isOn) "the pictures" else "black", limit = 10.seconds) {
                seen.receiveAsFlow().first { it.first != isOn }
            }
            println("${if (isOn) "Its pictures" else "Black"} $ms ms after a track was turned ${if (isOn) "on" else "off"}")
        }
        page.run(LOOKING.replace("EYE", "$eye"))
        soon("the first picture") { seen.receiveAsFlow().first { !it.first } }
        for (wait in listOf(3.seconds, 0.seconds, 1.seconds)) {
            delay(wait)
            turns(isOn = false)
            turns(isOn = true)
        }
        // off before it's put into the line again
        turns(isOn = false)
        page.run("connections.values().next().value.setTrack(1, null)")
        delay(1.seconds)
        while (seen.tryReceive().isSuccess) Unit
        page.run("connections.values().next().value.setTrack(1, 91)")
        delay(3.seconds)
        check(seen.tryReceive().isFailure) { "It showed something though the track is off" }
        turns(isOn = true)
        engine.stopHearing(eye)
    }

    /** What a [RtcCryptor] told, and a new one with a key's rules */
    private class Crypt(
        make: (RtcCryptorRules) -> RtcCryptor,
        rules: RtcCryptorRules = RtcCryptorRules(salt = "a salt".encodeToByteArray()),
    ) : RtcCryptor.Listener {
        /** The cryptor */
        val it = make(rules)

        /** What it told, in order */
        val states = Channel<String>(Channel.UNLIMITED)

        /** What to do right in the call that says so */
        var onOk: () -> Unit = {}

        init {
            it.listener = this
        }

        override fun onState(state: String) {
            if (state == "OK") onOk()
            states.trySend(state)
        }
    }

    /** The shape of a picture by its sides, which a scale-down that keeps the ratio doesn't change, so a busy encoder's smaller frame isn't read as another shape */
    private enum class Shape {
        WIDE,
        TALL,
        SQUARE,
        ;

        companion object {
            /** null until it has a size; the ratio is read with a tenth's room for rounding */
            fun of(width: Int, height: Int): Shape? = when {
                width <= 0 || height <= 0 -> null
                width * 10 > height * 11 -> WIDE
                height * 10 > width * 11 -> TALL
                else -> SQUARE
            }
        }
    }

    /** Counts the frames that [track] shows */
    private class Eye(track: RtcTrack) : RtcTrack.FrameListener {
        /** How many there were */
        val seen = MutableStateFlow(0)

        /** How many of each shape it has seen, so a new shape is noticed among late ones of older shapes */
        val shapes = MutableStateFlow<Map<Shape, Int>>(emptyMap())

        init {
            track.addFrameListener(this)
        }

        override fun onFrames(count: Int, width: Int, height: Int) {
            seen.value += count
            Shape.of(width, height)?.let { shape -> shapes.value = shapes.value + (shape to (shapes.value[shape] ?: 0) + count) }
        }

        /** Fails unless it sees frames now */
        suspend fun check(what: String) {
            val before = seen.value
            withTimeoutOrNull(20.seconds) { seen.first { it > before + 5 } } ?: error("No frames $what")
        }
    }

    /**
     * Looks at each frame that [side], which has an engine of its own without encryption, gets from the other side, before any decoder does: that one can show an encrypted frame as noise, as its start is
     * readable.
     */
    private class Tap(engine: RtcEngine, private val side: Side) {
        /** How many frames were as they are, and how many encrypted */
        private val counts = MutableStateFlow(0 to 0)

        /** What the page tells it by */
        private val number = engine.hearSize { plain, sealed -> counts.value = plain to sealed }

        init {
            // so that the web view lets the page have the frames, which WebKit always does; the engine itself doesn't know
            side.connection.page.run(
                "if (/Chrome/.test(navigator.userAgent)) { sealed.add(1); window.RTCPeerConnection = class extends RTCPeerConnection { guardAs() {} }; }",
            )
        }

        /** Whether it began, as WebKit tells of a line again once a pause is over */
        private var isBegun = false

        /** Begins, once the other side sends in a line here, the one with this [key]; does nothing the second time */
        fun begin(key: Int = -1) {
            if (isBegun) return
            isBegun = true
            look(key)
        }

        /** Has the page look at each frame of the line with this [key] */
        private fun look(key: Int) = side.connection.page.run(
            """
            (() => {
              const it = at(1).receiverOf($key), text = new TextEncoder();
              const keys = Promise.all(['a secret nobody may see', 'another one'].map((secret) =>
                crypto.subtle.importKey('raw', text.encode(secret), 'PBKDF2', false, ['deriveKey']).then((it) => crypto.subtle.deriveKey(
                  { name: 'PBKDF2', salt: text.encode('a salt'), hash: 'SHA-256', iterations: 100000 }, it, { name: 'AES-GCM', length: 128 }, false, ['decrypt']))));
              // Whether a frame of VP8 or H.264 can be decrypted, which nothing else can by chance. WebKit sends the latter, whatever the offer has first. In that, it's readable up to 2 bytes into the first part of the picture
              // itself, and has a 3 wherever something would look like a new part.
              const opens = async (data, head, body) => {
                const end = body.length - 14, key = (await keys)[body[body.length - 1]];
                if (end < 16 || body[body.length - 2] !== 12 || !key) return false;
                const how = { name: 'AES-GCM', iv: body.slice(end, end + 12), additionalData: data.slice(0, head) };
                return crypto.subtle.decrypt(how, key, body.slice(0, end)).then(() => true, () => false);
              };
              const isSealed = async (data, head) => {
                if (await opens(data, head, data.slice(head))) return true;
                const at = data.findIndex((it, i) => i > 2 && data[i - 1] === 1 && !data[i - 2] && !data[i - 3] && [1, 5].includes(it & 31));
                return at > 0 && opens(data, at + 2, data.slice(at + 2).filter((it, i, all) => it !== 3 || i < 2 || all[i - 1] || all[i - 2]));
              };
              let plain = 0, sealed = 0;
              window.came = [];
              // by the time in the frames themselves, which goes round after 32 bits, as packets can overtake each other
              window.isLater = (it, other) => ((it.time - other.time) >>> 0) > 0 && ((it.time - other.time) >>> 0) < 0x80000000;
              const take = ([at, data, type, source, time]) => {
                // without a frame from then on, every test fails
                if (!(time >= 0) || !source) throw new Error('No time or source');
                const one = { at: at, isSealed: null, source: source, time: time };
                came.push(one);
                one.isKnown = isSealed(new Uint8Array(data), type === 'key' ? 10 : 3).then((is) => { one.isSealed = is; if (is) sealed++; else plain++; });
              };
              const look = (streams, tell) => streams.readable.pipeThrough(new TransformStream({ transform: (frame, to) => {
                const about = frame.getMetadata(), time = about.rtpTimestamp === undefined ? frame.timestamp : about.rtpTimestamp;
                if (frame.data.byteLength > 0) tell([Date.now() % 1e9, frame.data.slice(0), frame.type, about.synchronizationSource, time]);
                to.enqueue(frame);
              } })).pipeTo(streams.writable).catch(() => {});
              if (it.createEncodedStreams) look(it.createEncodedStreams(), take);
              else {
                const worker = new Worker(URL.createObjectURL(new Blob(['const look = ' + look + '; onrtctransform = (e) => look(e.transformer, (it) => postMessage(it));'])));
                worker.onmessage = (e) => take(e.data);
                it.transform = new RTCRtpScriptTransform(worker, {});
              }
              setInterval(() => bridge.post('0 shown $number\n' + plain + ' ' + sealed), 100);
            })()
            """.trimIndent(),
        )

        /**
         * Waits until the newest frame that came is one as it is, and forgets all of them. From then on, an encrypted one counts for [late] only if it's newer, as one from before it was switched off
         * can still be on its way.
         */
        suspend fun mark(engine: RtcEngine) {
            val marked = MutableStateFlow(false)
            val number = engine.hearSize { _, _ -> marked.value = true }
            side.connection.page.run(
                """
                (async () => {
                  for (;;) {
                    const all = came.slice();
                    await Promise.all(all.map((it) => it.isKnown));
                    const last = all.reduce((one, it) => (one && !isLater(it, one) ? one : it), null);
                    if (last && !last.isSealed) {
                      window.marked = last;
                      came.splice(0, all.length);
                      bridge.post('0 shown $number\n1 0');
                      return;
                    }
                    await new Promise((go) => setTimeout(go, 20));
                  }
                })()
                """.trimIndent(),
            )
            withTimeoutOrNull(20.seconds) { marked.first { it } } ?: error("No frame came as it is while it's switched off")
            engine.stopHearing(number)
        }

        /** What came as it was in a round: [between] switching on and `OK`, [after] that, for how many [ms], and how many were taken [behind] an encrypted one of the same source */
        class Late(val between: Int, val after: Int, val ms: Int, val behind: Int)

        /** What came as it was since [on], and since [ok], both times of day in ms without their first digits */
        suspend fun late(engine: RtcEngine, on: Int, ok: Int): Late {
            val counted = MutableStateFlow<Pair<Int, Int>?>(null)
            val last = MutableStateFlow<Pair<Int, Int>?>(null)
            val numbers =
                listOf(
                    engine.hearSize { between, after -> counted.value = between to after },
                    engine.hearSize { ms, behind -> last.value = ms to behind },
                )
            side.connection.page.run(
                """
                (async () => {
                  const all = came;
                  came = [];
                  // the last ones may still be tried
                  await Promise.all(all.map((it) => it.isKnown));
                  const since = all.filter((it) => it.at > $on), plain = since.filter((it) => !it.isSealed), after = plain.filter((it) => it.at > $ok);
                  const isNew = (it) => !window.marked || it.source !== marked.source || isLater(it, marked);
                  const sealed = all.filter((it) => it.isSealed && isNew(it));
                  const behind = all.filter((it) => !it.isSealed && sealed.some((other) => other.source === it.source && isLater(it, other)));
                  bridge.post('0 shown ${numbers[1]}\n' + Math.max(0, ...after.map((it) => it.at - $ok)) + ' ' + behind.length);
                  bridge.post('0 shown ${numbers[0]}\n' + (plain.length - after.length) + ' ' + after.length);
                })()
                """.trimIndent(),
            )
            val (between, after) = withTimeoutOrNull(20.seconds) { counted.first { it != null } }
                ?: error("The page doesn't say what it got")
            val (ms, behind) = checkNotNull(last.value)
            numbers.forEach(engine::stopHearing)
            return Late(between, after, ms, behind)
        }

        /** What it says of frames that came as they were, or null if none did */
        val plain: String? get() = counts.value.first.takeIf { it > 0 }?.let { "It got $it frames that aren't encrypted" }

        /** How many encrypted frames there were */
        val sealed: Int get() = counts.value.second

        /** Waits until there were more than [count] encrypted frames */
        suspend fun waitFor(count: Int) {
            counts.first { it.second > count }
        }

        /** Fails if any frame ever came as it was, or none that's encrypted did though the other side [sent] some. */
        fun checkAll(sent: Boolean = true) {
            val (plain, sealed) = counts.value
            check(plain == 0 && (sealed > 0 || !sent)) {
                "It got $plain plain and $sealed encrypted frames in all"
            }
        }

        /** Fails unless frames come [as they are][plain] now, or [encrypted][sealed], or not at all, once what was on its way is through */
        suspend fun check(what: String, plain: Boolean, sealed: Boolean) {
            delay(1.seconds)
            val before = counts.value
            delay(2.seconds)
            val now = counts.value
            val got = now.first - before.first to now.second - before.second
            check(got.first > 0 == plain && got.second > 0 == sealed) {
                "It got ${got.first} plain and ${got.second} encrypted frames $what"
            }
        }
    }

    /** Writes down the dial tones that [side] hears in its line [key], by digits of up to seven of 0 to 9 and A to D */
    private class Digits(private val engine: RtcEngine, private val side: Side, private val key: Int) {
        /** What it heard so far, as a hexadecimal number */
        private val heard = MutableStateFlow(0)

        /** What the page tells it by */
        private val number = engine.hearSize { digits, _ -> heard.value = digits }

        /** Begins, once the other side sends in the line */
        fun begin() = side.connection.page.run(
            """
            (() => {
              const context = new AudioContext(), ear = context.createAnalyser(), now = new Float32Array(2048);
              context.createMediaStreamSource(new MediaStream([at(1).receiverOf($key).track])).connect(ear);
              const level = (hertz) => {
                let a = 0, b = 0;
                now.forEach((it, i) => { a += it * Math.cos(2 * Math.PI * hertz * i / context.sampleRate); b += it * Math.sin(2 * Math.PI * hertz * i / context.sampleRate); });
                return 2 * (a * a + b * b) / now.length / now.length;
              };
              window.digits = '';
              let last = '', before = '';
              setInterval(() => {
                ear.getFloatTimeDomainData(now);
                const power = now.reduce((sum, it) => sum + it * it, 0) / now.length;
                const [low, high] = [[697, 770, 852, 941], [1209, 1336, 1477, 1633]].map((all) => { const levels = all.map(level), most = Math.max(...levels); return { most: most, at: levels.indexOf(most) }; });
                // two pitches and hardly anything else, which neither a voice nor the noise of an encrypted one is
                const is = power > 0.0005 && low.most + high.most > 0.7 * power && Math.min(low.most, high.most) > 0.1 * power;
                const digit = is ? '123A456B789C*0#D'[low.at * 4 + high.at] : '';
                if (digit === before && digit !== last) { last = digit; digits += digit; }
                before = digit;
                bridge.post('0 shown $number\n' + (parseInt(digits.slice(-7), 16) || 0) + ' 0');
              }, 50);
            })()
            """.trimIndent(),
        )

        /** Those it heard since the last call, once [block] is done and what it sent had time to arrive */
        suspend fun during(block: suspend () -> Unit): String {
            side.connection.page.run("digits = ''")
            delay(300.milliseconds)
            block()
            delay(5.seconds)
            return heard.value.takeIf { it > 0 }?.toString(16)?.uppercase() ?: ""
        }
    }

    /**
     * Dial tones go past what encrypts, so a connection that does sends none, whatever its cryptors do: neither if the app asks for it nor if only the page is told to. Somebody without the key listens,
     * who hears those of a connection without encryption. What encrypts one's own side plays none either that come in as they are.
     */
    @Throws(Exception::class)
    suspend fun sendsNoTonesPastWhatEncrypts() {
        val problems = MutableStateFlow(emptyList<String>())
        val events =
            object : RtcEngine.Events {
                override fun onProblem(text: String, isError: Boolean) {
                    problems.value += text
                }
            }

        /** What [listening] hears of the tones that [sending] is to send, asked by the app and then right in its page */
        suspend fun heard(sending: Side, listening: Digits): List<String> {
            val sender = sending.connection.transceivers().first().sender
            val can = sender.takesTones
            var isSent = false
            val asked = listening.during { isSent = sender.sendTones("159D", 600, 200) }
            val forced = listening.during { sending.connection.page.run("at(1).sendTones(1, '159D', 600, 200)") }
            return listOf("$can", "$isSent", asked, forced)
        }

        /** Two sides that agreed, of which the first sends a tone that isn't one of a telephone, and which encrypt or not */
        suspend fun call(encrypts: Boolean, decrypts: Boolean, block: suspend (Side, Side, Digits) -> Unit) {
            val (first, second) = List(2) { newEngine(events) }
            // nobody needs to hear it aloud
            second.mute(microphone = false, playing = true)
            val sends = Side(first, encrypts)
            val hears = Side(second, decrypts)
            sends.other = hears
            hears.other = sends
            try {
                for (it in listOf(sends, hears)) it.connection.start(RtcConfig(), rollsBack = false, it)
                sends.connection.page.run("if (!window.made) { $MADE_UP }")
                sends.connection.addTrack(first.microphone("a-tone"), emptyList())
                agree(sends, hears)
                soon("line") { hears.received.first { it.isNotEmpty() } }
                soon("connection") { hears.state.first { it == "connected" } }
                val digits = Digits(second, hears, -1)
                digits.begin()
                // the web view takes tones a moment later
                delay(3.seconds)
                block(sends, hears, digits)
            } finally {
                for (it in listOf(sends, hears)) it.connection.release()
                // not after the last call, as what listens in one could keep the next ones from hearing anything
                for (it in listOf(first, second)) it.close()
            }
        }
        val key = "a secret nobody may see".encodeToByteArray()
        val all = LinkedHashMap<String, List<String>>()
        // each in a call of its own, as tones that a web view couldn't send in one could keep the next ones back
        for (isOn in listOf(null, true, false)) {
            call(encrypts = true, decrypts = false) { sends, _, digits ->
                if (isOn != null) {
                    val crypt = Crypt(sends.connection.transceivers().first().sender::encrypt)
                    crypt.it.setKey(0, key)
                    crypt.it.turn(isOn)
                    if (isOn) while (soon("OK") { crypt.states.receive() } != "OK") continue
                    delay(1.seconds)
                }
                all[if (isOn == null) "without a cryptor" else "with a cryptor that's ${if (isOn) "on" else "off"}"] =
                    heard(sends, digits)
            }
        }
        println(
            "Tones of a connection that encrypts, by whether it can send them, whether it says that it does, and what's heard of the app's and the page's: $all; it told ${problems.value}",
        )
        call(encrypts = false, decrypts = true) { sends, hears, digits ->
            val crypt = Crypt(hears.received.value.single()::decrypt)
            crypt.it.setKey(0, key)
            crypt.it.turn(true)
            val played = heard(sends, digits)
            println("Tones that come in as they are are played as $played")
            check(played.drop(2) == listOf("", "")) { "A connection that decrypts plays tones that come in as they are: $played" }
        }
        call(encrypts = false, decrypts = false) { sends, _, digits ->
            val usual = heard(sends, digits)
            // this only shows that tones can be heard at all, and one with a gap of 0.1 s in it, as on a busy device, is heard twice
            val once = usual.map { it.replace(Regex("(.)\\1+"), "$1") }
            check(once == listOf("true", "true", "159D", "159D")) { "Without encryption, these are the tones: $usual" }
        }
        for ((what, it) in all) check(it == listOf("false", "false", "", "")) { "Tones went out as they are $what: $all" }
    }

    /**
     * Sends nothing that isn't encrypted unless the app said so: to somebody whose own engine encrypts nothing, where each frame is looked at, and to somebody with the key, who sees it all. The
     * picture is made all the while, so that a gap between two steps would show.
     */
    @Throws(Exception::class)
    suspend fun sendsOnlyWhatIsEncrypted() {
        val events = object : RtcEngine.Events {}
        val engine = newEngine(events)
        val strangers = newEngine(events)
        val sides = listOf(Side(engine, true), Side(strangers), Side(engine, true), Side(engine, true))
        val (toStranger, stranger, toFriend, friend) = sides
        toStranger.other = stranger
        stranger.other = toStranger
        toFriend.other = friend
        friend.other = toFriend
        try {
            val tap = Tap(strangers, stranger)
            for (it in sides) it.connection.start(RtcConfig(), rollsBack = false, it)
            val page = toStranger.connection.page
            page.run(PICTURES)
            page.run("drawn.size(320, 240, 0)")
            val lines =
                listOf(toStranger, toFriend).map { side ->
                    side.connection.addTransceiver(RtcTrack.VIDEO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
                    agree(side, side.other)
                    val line = soon("line") { side.other.received.first { it.isNotEmpty() }.single() }
                    soon("connection") { side.other.state.first { it == "connected" } }
                    line
                }
            // the way that every track of the app goes
            page.run("connections.forEach((it, n) => { const sender = it.senderOf(1); if (sender) gives(sender, drawn.track, n); })")
            val eye = Eye(lines[1].remoteTrack)
            tap.begin()
            val (crypts, reads) = unlessPlain({ tap.plain }) {
                tap.check("before there's a cryptor", plain = false, sealed = false)
                val crypts = listOf(toStranger, toFriend).map { Crypt(it.connection.transceivers().single().sender::encrypt) }
                val reads = Crypt(lines[1]::decrypt)
                tap.check("of a cryptor that nobody switched on", plain = false, sealed = false)
                for (it in crypts + reads) it.it.turn(true)
                check(soon("news of the key") { crypts[0].states.receive() } == "MISSINGKEY") { "It doesn't miss the key" }
                tap.check("without a key", plain = false, sealed = false)
                for (it in crypts + reads) it.it.setKey(0, "a secret nobody may see".encodeToByteArray())
                for (it in crypts + reads) while (soon("OK") { it.states.receive() } != "OK") continue
                eye.check("with the key")
                tap.check("with a key", plain = false, sealed = true)
                // another key, without a pause for who has it too
                for (it in listOf(reads) + crypts) {
                    it.it.setKey(1, "another one".encodeToByteArray())
                    it.it.use(1)
                }
                eye.check("with another key")
                tap.check("with another key", plain = false, sealed = true)
                crypts to reads
            }
            // the app asks for just this
            crypts[0].it.turn(false)
            tap.check("though it's switched off", plain = true, sealed = false)
            crypts[0].it.turn(true)
            while (soon("OK once it's on again") { crypts[0].states.receive() } != "OK") continue
            tap.check("since it's on again", plain = false, sealed = true)
            // again and again, with the times by the page's own clock, which both pages share
            val on = MutableStateFlow(0)
            val ok = MutableStateFlow(0)
            val numbers = listOf(on, ok).map { time -> engine.hearSize { ms, _ -> time.value = ms } }
            page.run(
                """
                (() => {
                  const hear = seal.onmessage, turn = turnCryptor, say = (n) => bridge.post('0 shown ' + n + '\n' + Date.now() % 1e9 + ' 0');
                  seal.onmessage = (e) => {
                    if (e.data[0] === 'state' && e.data[1] === 1 && e.data[2] === 'OK') say(${numbers[1]});
                    hear(e);
                  };
                  turnCryptor = (n, is) => {
                    if (n === 1 && is) say(${numbers[0]});
                    turn(n, is);
                  };
                })()
                """.trimIndent(),
            )
            check(tap.late(strangers, 0, 0).behind > 0) { "It doesn't notice what was sent as it is when it was switched off" }
            val late = ArrayList<Tap.Late>()
            for (i in 1..20) {
                crypts[0].it.turn(false)
                // not in step with the pictures
                delay((400 + i * 17).milliseconds)
                tap.mark(strangers)
                val before = on.value
                val said = ok.value
                crypts[0].it.turn(true)
                soon("switching on in round $i") { on.first { it != before } }
                soon("OK in round $i") { ok.first { it != said } }
                delay(600.milliseconds)
                late += tap.late(strangers, on.value, ok.value)
            }
            println(
                "Plain frames in ${late.size} rounds: ${late.sumOf {
                    it.between
                }} from switching on to OK, at most ${late.maxOf { it.between }} at once; " +
                    "${late.sumOf { it.after }} arrived after OK, the last one ${late.maxOf { it.ms }} ms later; " +
                    "${late.sumOf { it.behind }} behind the first encrypted one",
            )
            // OK is told once the first encrypted one is on its way, so what was sent before can still arrive after it
            check(late.all { it.behind == 0 }) { "Plain frames were sent after encrypted ones" }
            check(late.all { it.ms < 200 }) { "Plain frames arrived long after OK" }
            while (crypts[0].states.tryReceive().isSuccess) continue
            // with a new one, it starts shut
            Crypt(toStranger.connection.transceivers().single().sender::encrypt)
            tap.check("of another cryptor that nobody switched on", plain = false, sealed = false)
            println("Encrypted between connections of the engine")
        } finally {
            for (it in sides) it.connection.release()
            engine.close()
            strangers.close()
        }
    }

    /**
     * A sender given a new cryptor [swaps] times over, in a call whose other side has the key and decrypts, keeps sending all the while. A phone's hardware encoder has very few output
     * buffers, and a frame kept back during a cryptor handover held one until the worker that encrypts was next collected; enough handovers stopped the encoder for good, so the other side
     * stopped getting anything. The track is given to the sender the whole time, so the encoder is busy while the cryptors change. Only a real phone shows this.
     */
    @Throws(Exception::class)
    suspend fun keepsSendingThroughManyCryptors(swaps: Int = 40) {
        val events = object : RtcEngine.Events {}
        val (engine, strangers) = List(2) { newEngine(events) }
        val sender = Side(engine, true)
        // the friend decrypts, so its connection encrypts too
        val friend = Side(strangers, true)
        sender.other = friend
        friend.other = sender
        try {
            for (it in listOf(sender, friend)) it.connection.start(RtcConfig(), rollsBack = false, it)
            val page = sender.connection.page
            page.run(PICTURES)
            // smaller frames come faster, so the few encoder buffers run out after fewer cryptor changes
            page.run("drawn.size(160, 120, 0)")
            sender.connection.addTransceiver(RtcTrack.VIDEO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
            agree(sender, friend)
            val line = soon("line") { friend.received.first { it.isNotEmpty() }.single() }
            soon("connection") { friend.state.first { it == "connected" } }
            val eye = Eye(line.remoteTrack)
            val key = "a secret nobody may see".encodeToByteArray()
            // the other side has the key all along, so every cryptor the sender swaps in, which all use it, decrypts
            Crypt(line::decrypt).it.apply {
                setKey(0, key)
                turn(true)
            }
            // the track is given to the sender over and over, as in a call where the app sends its own camera, so the encoder is busy while the cryptors change
            page.run("setInterval(() => { try { gives(at(1).senderOf(1), drawn.track, 1); } catch (e) {} }, 30)")
            // each new cryptor in quick succession, without waiting for it to settle, so the frames kept back in the handovers pile up before the encoder can recover — as when an app rekeys often
            for (i in 1..swaps) {
                Crypt(sender.connection.transceivers().single().sender::encrypt).it.apply {
                    setKey(0, key)
                    turn(true)
                }
                delay(500.milliseconds)
            }
            // the last cryptor stays on with the key; unless the encoder stopped, the other side still gets new frames it decrypts. Before the fix, it's stuck and none comes, which fails here.
            val before = eye.seen.value
            soon("decrypted frames after $swaps cryptor swaps") { eye.seen.first { it > before + 5 } }
        } finally {
            for (it in listOf(sender, friend)) it.connection.release()
            engine.close()
            strangers.close()
        }
    }

    /**
     * In a web view that can't encrypt, nothing goes out at all, though the app does everything as if it could: its connection fails instead. Somebody without encryption, whose own web view
     * shows each frame that arrives, is there to see it.
     */
    @Throws(Exception::class)
    suspend fun sendsNothingWhereItCantEncrypt() {
        // before anybody can know that it failed, in the same step as the start, and after that
        for (atOnce in listOf(true, false)) sendsNothing(atOnce)
    }

    /** The same for an app that makes its cryptors at once if [atOnce], and otherwise once it tried to agree with the other side */
    private suspend fun sendsNothing(atOnce: Boolean) {
        val problems = Channel<String>(Channel.UNLIMITED)
        val events =
            object : RtcEngine.Events {
                override fun onProblem(text: String, isError: Boolean) {
                    problems.trySend(text)
                }
            }
        val engine = newEngine(events)
        val strangers = newEngine(events)
        val sender = Side(engine, true)
        val stranger = Side(strangers)
        sender.other = stranger
        stranger.other = sender
        try {
            stranger.connection.start(RtcConfig(), rollsBack = false, stranger)
            sender.connection.start(RtcConfig(), rollsBack = false, sender)
            val page = sender.connection.page
            val line = sender.connection.addTransceiver(RtcTrack.VIDEO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
            val crypts = ArrayList<Crypt>()

            fun encrypt() {
                val crypt = Crypt(line.sender::encrypt)
                crypt.it.setKey(0, "a secret nobody may see".encodeToByteArray())
                crypt.it.turn(true)
                crypts += crypt
            }
            if (atOnce) encrypt()
            page.run(PICTURES)
            page.run("drawn.size(320, 240, 0)")
            val give = "connections.forEach((it, n) => { try { gives(it.senderOf(1), drawn.track, n); } catch (e) { } })"
            page.run(give)
            // it can't agree on anything, which is what should happen
            val why =
                try {
                    agree(sender, stranger)
                    null
                } catch (ex: Exception) {
                    ex.message
                }
            var seen: Eye? = null
            if (why == null) {
                seen = Eye(soon("line") { stranger.received.first { it.isNotEmpty() }.single() }.remoteTrack)
                soon("connection") { stranger.state.first { it == "connected" } }
            }
            // two in a row, as the second one could take the line for one that's in order
            for (i in 1..2) {
                encrypt()
                page.run(give)
                if (seen != null) delay(4.seconds)
            }
            check(seen == null || seen.seen.value == 0) { "Somebody without the key sees ${seen?.seen?.value} frames" }
            soon("failure") { sender.state.first { it == "failed" } }
            // nor did it get far enough for anything to arrive later
            check(why != null && stranger.received.value.isEmpty() && stranger.state.value == "new") {
                "The other side knows of it: ${stranger.state.value}"
            }
            check(crypts.all { it.it.isOver }) { "There's a cryptor for a connection that's over" }
            println(
                "It can't encrypt${if (atOnce) ", asked at once" else ""}, and says: $why; ${generateSequence {
                    problems.tryReceive().getOrNull()
                }.toList()}",
            )
        } finally {
            for (it in listOf(sender, stranger)) it.connection.release()
            engine.close()
            strangers.close()
        }
    }

    /**
     * Nothing goes out as it is if an app does everything right in the calls that it gets: the track before the cryptor, the key after that's switched on, another key, another cryptor and another
     * track as soon as it hears that all is well
     */
    @Throws(Exception::class)
    suspend fun encryptsFromWithinCalls() {
        val events = object : RtcEngine.Events {}
        val engine = newEngine(events)
        val strangers = newEngine(events)
        val sides = listOf(Side(engine, true), Side(strangers), Side(engine, true), Side(engine, true))
        val (toStranger, stranger, toFriend, friend) = sides
        toStranger.other = stranger
        stranger.other = toStranger
        toFriend.other = friend
        friend.other = toFriend
        val (first, second) = listOf("a secret nobody may see", "another one").map { it.encodeToByteArray() }
        // how many steps each sender is done with
        val done = List(2) { MutableStateFlow(0) }
        try {
            val tap = Tap(strangers, stranger)
            stranger.onLines = { tap.begin() }
            for (it in sides) it.connection.start(RtcConfig(), rollsBack = false, it)
            val page = toStranger.connection.page
            page.run(PICTURES)
            page.run("drawn.size(320, 240, 0)")
            for ((i, side) in listOf(toStranger, toFriend).withIndex()) {
                val give = "connections.forEach((it, n) => { const sender = it.senderOf(1); if (sender) gives(sender, drawn.track, n); })"
                side.onNeed = {
                    side.onNeed = {}
                    val sender = side.connection.transceivers().single().sender
                    page.run(give)
                    val one = Crypt(sender::encrypt)
                    one.it.turn(true)
                    one.it.setKey(0, first)
                    one.onOk = {
                        one.onOk = {}
                        one.it.setKey(1, second)
                        one.it.use(1)
                        val two = Crypt(sender::encrypt)
                        two.it.setKey(1, second)
                        two.it.use(1)
                        two.it.turn(true)
                        two.onOk = {
                            two.onOk = { done[i].value = 2 }
                            page.run(give.replace("drawn.track", "null"))
                            page.run(give)
                            two.it.turn(true)
                            done[i].value = 1
                        }
                    }
                }
            }
            friend.onLines = {
                val reads = Crypt(friend.received.value.single()::decrypt)
                reads.it.turn(true)
                reads.it.setKey(0, first)
                reads.it.setKey(1, second)
            }
            for (side in listOf(toStranger, toFriend)) {
                side.connection.addTransceiver(RtcTrack.VIDEO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
                agree(side, side.other)
                soon("connection") { side.other.state.first { it == "connected" } }
            }
            for ((i, it) in done.withIndex()) soon("OK of all steps of sender $i, which is at ${it.value}") { it.first { it == 2 } }
            Eye(friend.received.value.single().remoteTrack).check("with the key")
            tap.check("after all of that", plain = false, sealed = true)
            tap.checkAll()
        } finally {
            for (it in sides) it.connection.release()
            engine.close()
            strangers.close()
        }
    }

    /**
     * Somebody without the key can see noise, as a decoder makes something of frames that it can't read, but nothing of the picture: that's another pattern of squares each time, which was never
     * sent in the clear. What they see is compared with it, and with patterns that were never sent at all, which says how alike noise gets by chance. Their decoder had a whole picture before,
     * so that it has the most to go by.
     */
    @Throws(Exception::class)
    suspend fun showsNothingOfWhatIsEncrypted() {
        val events = object : RtcEngine.Events {}
        val engine = newEngine(events)
        val strangers = newEngine(events)
        val sender = Side(engine, true)
        val stranger = Side(strangers)
        sender.other = stranger
        stranger.other = sender
        try {
            for (it in listOf(sender, stranger)) it.connection.start(RtcConfig(), rollsBack = false, it)
            val page = sender.connection.page
            page.run(PICTURES)
            page.run("drawn.size(320, 240, 0)")
            val line = sender.connection.addTransceiver(RtcTrack.VIDEO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
            agree(sender, stranger)
            soon("line") { stranger.received.first { it.isNotEmpty() } }
            soon("connection") { stranger.state.first { it == "connected" } }
            val crypt = Crypt(line.sender::encrypt)
            crypt.it.setKey(0, "a secret nobody may see".encodeToByteArray())
            crypt.it.turn(false)
            page.run("connections.forEach((it, n) => gives(it.senderOf(1), drawn.track, n))")
            // how much what they see is like the pattern that's sent, and like the most similar one that isn't, in percent
            val alike = Channel<Pair<Int, Int>>(Channel.UNLIMITED)
            val number = strangers.hearSize { sent, other -> alike.trySend(sent to other) }
            stranger.connection.page.run(
                """
                (() => {
                  const video = document.createElement('video'), pen = document.createElement('canvas').getContext('2d');
                  video.muted = true;
                  video.srcObject = new MediaStream([at(1).receiverOf(-1).track]);
                  video.play();
                  window.patterns = [];
                  const alike = (one, two) => {
                    const mean = (all) => all.reduce((sum, it) => sum + it, 0) / all.length, a = mean(one), b = mean(two);
                    let both = 0, first = 0, second = 0;
                    one.forEach((it, i) => { both += (it - a) * (two[i] - b); first += (it - a) * (it - a); second += (two[i] - b) * (two[i] - b); });
                    return first && second ? Math.round(100 * both / Math.sqrt(first * second)) : 0;
                  };
                  const look = () => {
                    pen.drawImage(video, 0, 0, 80, 60);
                    const it = pen.getImageData(0, 0, 80, 60).data, seen = [];
                    for (let i = 0; i < 48; i++) {
                      const at = ((Math.floor(i / 8) * 10 + 5) * 80 + i % 8 * 10 + 5) * 4;
                      seen.push(it[at] * 0.3 + it[at + 1] * 0.6 + it[at + 2] * 0.1);
                    }
                    const all = patterns.map((it) => alike(seen, it));
                    if (all.length) bridge.post('0 shown $number\n' + Math.max(0, all[0]) + ' ' + Math.max(0, ...all.slice(1)));
                    video.requestVideoFrameCallback(look);
                  };
                  video.requestVideoFrameCallback(look);
                })()
                """.trimIndent(),
            )

            /** Has the picture be a new pattern, and the other side compare what it sees with that one and 20 others */
            fun change() {
                val patterns = List(21) { (List(24) { 0 } + List(24) { 1 }).shuffled() }
                stranger.connection.page.run("patterns = $patterns")
                while (alike.tryReceive().isSuccess) continue
                page.run("drawn.pattern(${patterns[0]})")
            }

            /** Waits until the other side sees the pattern, which proves that this would be noticed */
            suspend fun seesIt() {
                soon("pattern while it's off") { while (alike.receive().first < 90) continue }
            }
            change()
            seesIt()
            val sent = ArrayList<Int>()
            val others = ArrayList<Int>()
            for (i in 1..6) {
                while (crypt.states.tryReceive().isSuccess) continue
                crypt.it.turn(true)
                while (soon("OK") { crypt.states.receive() } != "OK") continue
                // what was on its way is through
                delay(500.milliseconds)
                change()
                // what the page posted of the picture before
                delay(200.milliseconds)
                val seen = ArrayList<Pair<Int, Int>>()
                withTimeoutOrNull(2.seconds) { while (true) seen += alike.receive() }
                println("Without the key: ${seen.size} pictures, like the one that's sent $seen")
                sent += seen.map { it.first }
                others += seen.map { it.second }
                crypt.it.turn(false)
                // another size has the encoder begin anew, as an old web view doesn't ask for that
                page.run("drawn.size(${320 + i * 32}, 240, 0)")
                change()
                seesIt()
            }
            println(
                "Without the key, in all: ${sent.size} pictures, at most ${sent.maxOrNull()} % like what's sent, and ${others.maxOrNull()} % like what isn't",
            )
            check(sent.all { it < 70 }) { "Somebody without the key sees some of the picture: $sent" }
        } finally {
            for (it in listOf(sender, stranger)) it.connection.release()
            engine.close()
            strangers.close()
        }
    }

    /**
     * What a web view answers to [offer] of a video in several sizes, which it takes only in lines of their own: so it's told that what names the size of each packet names its line. The
     * lines have the names of the sizes.
     */
    private suspend fun RtcConnection.answerSizes(offer: RtcDescription, sizes: List<String>): RtcDescription {
        val about = "urn:ietf:params:rtp-hdrext:sdes:"
        val start = offer.sdp.indexOf("m=video")
        val head = offer.sdp.substring(0, start)
        val video = offer.sdp.substring(start).split("\r\n").filter { it.isNotEmpty() }
        val mid = video.single { it.startsWith("a=mid:") }.substringAfter(':')
        val named = video.single { it.endsWith(about + "rtp-stream-id") }
        val line = video.single { it.endsWith(about + "mid") }
        val gone = listOf("a=rid:", "a=simulcast:", "a=msid:", "a=ssrc")
        val own =
            sizes.joinToString("") { size ->
                video.filter { it != line && !it.endsWith("repaired-rtp-stream-id") && gone.none(it::startsWith) }.joinToString("") {
                    when {
                        it == named -> named.replace("rtp-stream-id", "mid")
                        it.startsWith("a=mid:") -> "a=mid:$size"
                        else -> it
                    } + "\r\n"
                }
            }
        setRemoteDescription(RtcDescription("offer", head.replace("BUNDLE $mid", "BUNDLE ${sizes.joinToString(" ")}") + own))
        val answer = createAnswer()
        setLocalDescription(answer)
        val parts = answer.sdp.split("m=video")
        val first =
            parts[1].replace("a=mid:${sizes[0]}\r\n", "a=mid:$mid\r\n").split("\r\n").filter { it.isNotEmpty() }.joinToString("") {
                (if (it.endsWith(about + "mid")) "$named\r\n$line" else it) + "\r\n"
            }
        return RtcDescription(
            "answer",
            parts[0].replace("BUNDLE ${sizes.joinToString(" ")}", "BUNDLE $mid") + "m=video" + first +
                sizes.joinToString("") { "a=rid:$it recv\r\n" } + "a=simulcast:recv ${sizes.joinToString(";")}\r\n",
        )
    }

    /** Every size of a video is encrypted, from the first frame on, with another key, and when the larger ones are switched off and on again */
    @Throws(Exception::class)
    suspend fun encryptsEverySize() {
        val events = object : RtcEngine.Events {}
        val engine = newEngine(events)
        val strangers = newEngine(events)
        val sender = Side(engine, true)
        val stranger = Side(strangers)
        sender.other = stranger
        stranger.other = sender
        val sizes = listOf("f", "h", "q")
        val taps = sizes.map { Tap(strangers, stranger) }
        try {
            stranger.onLines = { for ((i, it) in taps.withIndex()) it.begin(-1 - i) }
            // all go one way, whose line has another name there
            stranger.rename = { RtcCandidate(it.sdp, sender.connection.transceivers().single().mid, 0) }
            sender.rename = { RtcCandidate(it.sdp, sizes[0], 0) }
            for (it in listOf(sender, stranger)) it.connection.start(RtcConfig(), rollsBack = false, it)
            val page = sender.connection.page
            page.run(PICTURES)
            page.run("drawn.size(960, 540, 0)")
            /** How many frames of each size the web view sent */
            suspend fun sent(): Map<String, Int> =
                sender.connection.stats().split("},{").filter { "\"rid\"" in it && "\"framesSent\"" in it }.associate { size ->
                    size.substringAfter("\"rid\":\"").substringBefore('"') to
                        size.substringAfter("\"framesSent\":").takeWhile { it.isDigit() }.toInt()
                }

            /**
             * Fails unless every size that the web view sends arrives encrypted now. A slow device leaves out the largest first, also without encryption, but never the smallest.
             */
            suspend fun arrive(what: String) {
                val before = sent()
                val had = taps.map { it.sealed }
                withTimeoutOrNull(30.seconds) { for ((i, it) in taps.withIndex()) it.waitFor(had[i] + 5) }
                val came = taps.mapIndexed { i, it -> it.sealed - had[i] }
                val now = sent()
                val left = sizes.filterIndexed { i, it -> came[i] <= 5 }
                check("q" !in left) { "Not even the smallest size came $what: $came, sent $before and then $now" }
                for (it in left) {
                    // some can be on their way
                    check((now[it] ?: 0) - (before[it] ?: 0) - came[sizes.indexOf(it)] <= 5) {
                        "Size $it was sent $what, and didn't arrive: $came, sent $before and then $now"
                    }
                }
                println(
                    "Sizes $what: ${if (left.isEmpty()) "all encrypted" else "the web view left out $left"}; $came came, $now sent in all",
                )
            }

            fun encodings(all: Boolean) = sizes.mapIndexed { i, it ->
                RtcEncoding(
                    rid = it,
                    isActive = all || i == 2,
                    scaleDownBy = listOf(1.0, 2.0, 4.0)[i],
                    maxBitrate = listOf(900_000, 300_000, 100_000)[i],
                )
            }
            val line = sender.connection.addTransceiver(RtcTrack.VIDEO, null, RtcDirection.SEND_ONLY, emptyList(), encodings(true))
            page.run("connections.forEach((it, n) => gives(it.senderOf(1), drawn.track, n))")
            unlessPlain({ taps.firstNotNullOfOrNull { it.plain } }) {
                val offer = sender.connection.createOffer()
                sender.connection.setLocalDescription(offer)
                sender.connection.setRemoteDescription(stranger.connection.answerSizes(offer, sizes))
                sender.connection.askStats(RtcConnection.Report { sender.ready() })
                stranger.connection.askStats(RtcConnection.Report { stranger.ready() })
                soon("connection") { stranger.state.first { it == "connected" } }
                taps[0].check("before there's a cryptor", plain = false, sealed = false)
                val crypt = Crypt(line.sender::encrypt)
                crypt.it.turn(true)
                crypt.it.setKey(0, "a secret nobody may see".encodeToByteArray())
                arrive("with a key")
                crypt.it.setKey(1, "another one".encodeToByteArray())
                crypt.it.use(1)
                arrive("with another key")
                check(line.sender.setParameters(encodings(false), null)) { "It can't switch sizes off" }
                taps[0].check("of a size that's switched off", plain = false, sealed = false)
                soon("frames of the size that's left") { taps[2].waitFor(taps[2].sealed + 5) }
                check(line.sender.setParameters(encodings(true), null)) { "It can't switch sizes on" }
                arrive("once all are on again")
                val all = sent()
                for ((i, it) in taps.withIndex()) it.checkAll(sent = (all[sizes[i]] ?: 0) > 0)
            }
        } finally {
            for (it in listOf(sender, stranger)) it.connection.release()
            engine.close()
            strangers.close()
        }
    }

    /**
     * Nothing goes out as it is while a call goes on: with another way through the network, other cryptors, a line that pauses and one that's new. A track is
     * given to the sender all the while, also right in the page, past what keeps it back.
     */
    @Throws(Exception::class)
    suspend fun sendsNothingPlainAsACallGoesOn() {
        val events = object : RtcEngine.Events {}
        for (careless in listOfNotNull("", alone.takeIf { unguarded != null })) {
            val (engine, strangers) = List(2) { newEngine(events) }
            val sender = Side(engine, true)
            val stranger = Side(strangers)
            sender.other = stranger
            stranger.other = sender
            try {
                val taps = List(2) { Tap(strangers, stranger) }
                val page = sender.connection.page
                page.run(careless)
                for (it in listOf(sender, stranger)) it.connection.start(RtcConfig(), rollsBack = false, it)
                page.run(PICTURES)
                page.run("drawn.size(320, 240, 0)")

                fun add() = sender.connection.addTransceiver(RtcTrack.VIDEO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
                val line = add()
                stranger.onLines = { taps[0].begin(-1) }
                page.run(
                    "setInterval(() => [1, 2].forEach((key) => { try { const sender = at(1).senderOf(key); gives(sender, drawn.track, 1); if (!window.isFair) sender.replaceTrack(drawn.track).catch(() => {}); } catch (e) { } }), 30)",
                )
                unlessPlain({ if (careless.isEmpty()) taps.firstNotNullOfOrNull { it.plain } else null }) {
                    agree(sender, stranger)
                    soon("connection") { stranger.state.first { it == "connected" } }
                    if (careless.isNotEmpty()) {
                        taps[0].check("with nothing that holds it back", plain = true, sealed = false)
                        return@unlessPlain
                    }
                    taps[0].check("though a track was put past what keeps it back", plain = false, sealed = false)
                    val key = "a secret nobody may see".encodeToByteArray()

                    fun encrypt(line: RtcTransceiver) = Crypt(line.sender::encrypt).also {
                        it.it.setKey(0, key)
                        it.it.turn(true)
                    }
                    encrypt(line)
                    taps[0].check("with a cryptor", plain = false, sealed = true)
                    for (i in 1..3) {
                        sender.connection.restartIce()
                        agree(sender, stranger)
                        taps[0].check("after another way", plain = false, sealed = true)
                        encrypt(line)
                        taps[0].check("with another cryptor", plain = false, sealed = true)
                        line.setDirection(RtcDirection.INACTIVE)
                        agree(sender, stranger)
                        taps[0].check("in a pause", plain = false, sealed = false)
                        line.setDirection(RtcDirection.SEND_ONLY)
                        agree(sender, stranger)
                        taps[0].check("after a pause", plain = false, sealed = true)
                    }
                    stranger.onLines = { taps[1].begin(-2) }
                    val second = add()
                    agree(sender, stranger)
                    taps[1].check("in a new line", plain = false, sealed = false)
                    encrypt(second)
                    taps[1].check("in a new line with a cryptor", plain = false, sealed = true)
                    taps.forEach { it.checkAll() }
                }
            } finally {
                for (it in listOf(sender, stranger)) it.connection.release()
                engine.close()
                strangers.close()
            }
        }
    }

    /** Once what encrypts is gone, nothing goes out as it is, and the connection fails, though nothing says so; in [rounds], of which only the last waits for that */
    @Throws(Exception::class)
    suspend fun failsOnceWhatEncryptsIsGone(rounds: Int) {
        val events = object : RtcEngine.Events {}
        for (i in 1..rounds) {
            val (engine, strangers) = List(2) { newEngine(events) }
            val sender = Side(engine, true)
            val stranger = Side(strangers)
            sender.other = stranger
            stranger.other = sender
            try {
                val tap = Tap(strangers, stranger)
                stranger.onLines = { tap.begin() }
                for (it in listOf(sender, stranger)) it.connection.start(RtcConfig(), rollsBack = false, it)
                val page = sender.connection.page
                page.run(PICTURES)
                page.run("drawn.size(320, 240, 0)")
                val line = sender.connection.addTransceiver(RtcTrack.VIDEO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
                unlessPlain({ tap.plain }) {
                    agree(sender, stranger)
                    page.run("gives(at(1).senderOf(1), drawn.track, 1)")
                    Crypt(line.sender::encrypt).it.apply {
                        setKey(0, "a secret nobody may see".encodeToByteArray())
                        turn(true)
                    }
                    soon("encrypted frames") { tap.waitFor(5) }
                    // not in step with the pictures
                    delay((i * 17).milliseconds)
                    page.run("seal.terminate()")
                    page.run("setInterval(() => at(1) && at(1).senderOf(1).replaceTrack(drawn.track).catch(() => {}), 50)")
                    delay(1.seconds)
                    if (i == rounds) {
                        agree(sender, stranger)
                        soon("failure") { sender.state.first { it == "failed" } }
                    }
                    tap.checkAll()
                }
            } finally {
                for (it in listOf(sender, stranger)) it.connection.release()
                engine.close()
                strangers.close()
            }
        }
    }

    /** Sound is Opus where it's encrypted, also if the other side's offer has another codec first, and one that has nothing else is refused */
    @Throws(Exception::class)
    suspend fun encryptsOnlyOpus() {
        val events = object : RtcEngine.Events {}
        val engine = newEngine(events)
        val (sender, other) = List(2) { Side(engine, true) }
        sender.other = other
        other.other = sender
        try {
            for (it in listOf(sender, other)) it.connection.start(RtcConfig(), rollsBack = false, it)
            engine.mute(microphone = false, playing = true)
            sender.connection.page.run(MADE_UP)
            sender.connection.addTrack(engine.microphone("a-tone"), emptyList())
            // as a side without encryption offers it
            val offer =
                run {
                    val plain = Side(engine)
                    plain.other = plain
                    plain.connection.start(RtcConfig(), rollsBack = false, plain)
                    plain.connection.addTransceiver(RtcTrack.AUDIO, null, RtcDirection.SEND_RECV, emptyList(), emptyList())
                    plain.connection.createOffer().also { plain.connection.release() }
                }
            val all = Regex("m=audio \\S+ \\S+ ([\\d ]+)").find(offer.sdp)!!.groupValues[1]
            val g722 = checkNotNull(Regex("a=rtpmap:(\\d+) G722/").find(offer.sdp)) { "It has no G.722" }.groupValues[1]
            val first = "$g722 " + all.split(' ').filter { it != g722 }.joinToString(" ")
            val only = RtcDescription("offer", offer.sdp.replace(all, g722))
            val refused = runCatching { sender.connection.setRemoteDescription(only) }.exceptionOrNull()
            check("no codec that can be encrypted" in refused?.message.orEmpty()) { "It should refuse that: $refused" }
            sender.connection.setRemoteDescription(RtcDescription("offer", offer.sdp.replace(all, first)))
            check(sender.connection.remote?.sdp.orEmpty().contains(first)) { "The app doesn't see what it set" }
            val answer = sender.connection.createAnswer()
            val codecs = Regex("m=audio \\S+ \\S+ ([\\d ]+)").find(answer.sdp)!!.groupValues[1].trim().split(' ')
            check(g722 !in codecs && answer.sdp.contains("a=rtpmap:${codecs[0]} opus/")) { "It answers with $codecs" }
        } finally {
            for (it in listOf(sender, other)) it.connection.release()
            engine.close()
        }
    }

    /** How the other side comes to send in [playsNothingPlain] */
    enum class Way {
        /** It offers */
        OFFER,

        /** It answers */
        ANSWER,

        /** It offers more lines later, with other sources for the first ones too, and another way through the network */
        LATER,

        /** The app wants to take back its first offer, which is refused, and goes on with it */
        TAKEN_BACK,

        /** It offers while this side's offer is open, which is refused, and then answers that; and it offers more lines later */
        TAKES_BACK,

        /** Its lines end, and it uses their places for others */
        AGAIN,

        /** It turns down lines and takes them up again, while it goes on sending in them and this side's page has a lot to do */
        BACK,

        /** The app stops lines, one of its own offer as well, in which it sends all the same as it doesn't know yet */
        STOPPED,

        /** Its first offer takes a line that this side added before, in which both send from then on */
        TAKEN,

        /** It answers, and then once more for lines that this side offers later, with no sources named at all */
        NAMELESS,

        /** It answers lines in which this side only sends at first, and sends in them as soon as this side offers to receive as well, before its answer comes; then this side goes back to that once, and on again */
        LATE,

        /** This side offers more lines later, and the app listens to them from then on; the other side sends in them for a while before its answer comes, and this side's page has a lot to do then */
        EARLY,

        /**
         * As [EARLY], twice, but the answer also names other sources in the first lines, which takes the library longer, and until then nobody may hear the new line: the first time while the old sources of the sound still send, and
         * then once they're quiet
         */
        BESIDE,

        /** It names other sources again and again, at times those that it sends from */
        CHANGES,
    }

    /** [sdp] with sources from [first] on in place of its own, for sound from [sound] on or its own if that's null, and without what groups them */
    private fun named(sdp: String, first: Int, sound: Int? = first): String {
        val own = Regex("(?m)^a=ssrc:(\\d+)").findAll(sdp).map { it.groupValues[1] }.distinct().toList()
        return sdp.replace(Regex("(?m)^a=ssrc-group:.*\r?\n"), "").split(Regex("(?m)^(?=m=)")).joinToString("") { part ->
            val from = if (part.startsWith("m=audio")) sound else first
            if (from == null) part else part.replace(Regex("(?m)^a=ssrc:(\\d+)")) { "a=ssrc:${from + own.indexOf(it.groupValues[1])}" }
        }
    }

    /**
     * What a web view decoded so far: how many [pictures], how much [sound], which is 0 for silence and for what it plays with no volume, and how many [samples] of sound came out of its buffer, whatever
     * they're like. [samples] counts audio lines only: jitterBufferEmittedCount is frames, and for a video line that's its pictures, so summing it over every line would count a picture again as a sample.
     * These only count what arrived and was let through, and nothing that the web view makes up for what's missing.
     */
    private data class Decoded(val pictures: Int, val sound: Double, val samples: Long)

    /** What [side] decoded so far, in the lines there are now or only in that with this [mid], but for what comes from the sources [besides] */
    private suspend fun decoded(side: Side, besides: Set<String> = emptySet(), mid: String? = null): Decoded {
        val all = side.connection.stats().split("},{").filter { part ->
            "\"inbound-rtp\"" in part && besides.none { "\"ssrc\":$it," in part } && (mid == null || "\"mid\":\"$mid\"" in part)
        }

        fun sum(name: String, audioOnly: Boolean = false) = all.filter { !audioOnly || "\"kind\":\"audio\"" in it }
            .sumOf { it.substringAfter("\"$name\":", "0").takeWhile { c -> c !in ",}]" }.toDoubleOrNull() ?: 0.0 }
        return Decoded(sum("framesDecoded").toInt(), sum("totalAudioEnergy"), sum("jitterBufferEmittedCount", audioOnly = true).toLong())
    }

    /** Writes down what each line that receives counts and is, on one clock, whenever that changes */
    private inner class Watch {
        private val clock = TimeSource.Monotonic.markNow()
        private val last = HashMap<String, String>()
        private val eyes = HashMap<RtcTransceiver, Eye>()
        val log = StringBuilder()

        /** The lines that decoded anything, as they were then */
        val decoding = LinkedHashMap<String, String>()

        /** Notes a step */
        fun mark(what: String) {
            log.append("${clock.elapsedNow().inWholeMilliseconds} ms  * $what\n")
        }

        /** Looks once. eye says how many pictures the app got of the line, -1 if nobody asked for them yet. */
        suspend fun look(side: Side) {
            val lines = side.connection.transceivers()
            // the line's own, as what the test listens with is there only later
            for (it in lines) if (!it.isAudio && it !in eyes) eyes[it] = Eye(it.remoteTrack)
            for (part in side.connection.stats().split("},{").filter { "\"inbound-rtp\"" in it }) {
                fun of(name: String) = part.substringAfter("\"$name\":", "-").takeWhile { it !in ",}]" }.trim('"')
                val line = lines.firstOrNull { it.mid == of("mid") }
                val name = "${of("kind")} ${of("mid")} ${of("ssrc")}"
                val row =
                    "$name: packets=${of(
                        "packetsReceived",
                    )} frames=${of(
                        "framesReceived",
                    )} decoded=${of("framesDecoded")} keys=${of("keyFramesDecoded")} buffer=${of("jitterBufferEmittedCount")} " +
                        "energy=${of("totalAudioEnergy")} eye=${line?.let {
                            eyes[it]?.seen?.value
                        } ?: -1} stopped=${line?.isStopped} ${line?.direction} ${line?.currentDirection}"
                val hasAny =
                    (of("framesDecoded").toIntOrNull() ?: 0) > 0 ||
                        (of("kind") == "audio" && (of("jitterBufferEmittedCount").toLongOrNull() ?: 0) > 0)
                if (last.put(name, row) !=
                    row
                ) {
                    log.append("${clock.elapsedNow().inWholeMilliseconds} ms  ${if (hasAny) "!" else " "} $row\n")
                }
                if (hasAny) decoding[name] = row
            }
            for ((line, eye) in eyes) if (eye.seen.value > 0) decoding["eye ${line.mid}"] = "${eye.seen.value} pictures for the app"
        }
    }

    /** The shapes the decoder's stats show as last decoded now, across [side]'s video lines; empty if none has a frame size yet */
    private suspend fun shapesInStats(side: Side): Set<Shape> =
        side.connection.stats().split("},{").filter { "\"inbound-rtp\"" in it && "\"frameWidth\"" in it }.mapNotNull { part ->
            fun at(name: String) = part.substringAfter("\"$name\":", "").takeWhile(Char::isDigit).toIntOrNull()
            val w = at("frameWidth")
            val h = at("frameHeight")
            if (w != null && h != null) Shape.of(w, h) else null
        }.toSet()

    /** How many sound frames [side] decoded, apart from the pictures' ([Decoded.samples] counts both); jitterBufferEmittedCount is frames, which for audio is its sample buffers */
    private suspend fun audioSamples(side: Side): Long =
        side.connection.stats().split("},{").filter { "\"inbound-rtp\"" in it && "\"kind\":\"audio\"" in it }
            .sumOf { it.substringAfter("\"jitterBufferEmittedCount\":", "0").takeWhile(Char::isDigit).toLongOrNull() ?: 0L }

    /** How many packets [side] got so far in its lines of this [kind] ("audio" or "video"), summed, as a line may have ended and another taken its place */
    private suspend fun packetsReceivedIn(side: Side, kind: String): Long =
        side.connection.stats().split("},{").filter { "\"inbound-rtp\"" in it && "\"kind\":\"$kind\"" in it }
            .sumOf { it.substringAfter("\"packetsReceived\":", "0").takeWhile(Char::isDigit).toLongOrNull() ?: 0L }

    /** Returns once [side] sent something in so many [lines], or there would be nothing to play; [what] is for the message if it doesn't */
    private suspend fun sendsInEach(side: Side, lines: Int, what: String) {
        var sent = emptyList<Int>()
        withTimeoutOrNull(15.seconds) {
            while (sent.count { it > 20 } < lines) {
                delay(100.milliseconds)
                sent = side.connection.stats().split("},{").filter { "\"outbound-rtp\"" in it }
                    .map { it.substringAfter("\"packetsSent\":", "0").takeWhile(Char::isDigit).toInt() }
            }
        } ?: error("Not every line sent something, $what: $sent")
    }

    /** What [side]'s stats say of what goes through each line: its kind, its source, how many packets and how many frames were coded */
    private suspend fun arrived(side: Side): List<String> = side.connection.stats().split("},{").filter {
        "bound-rtp\"" in it &&
            "remote-" !in it
    }.map { all ->
        listOf("mid", "kind", "ssrc", "packetsReceived", "packetsSent", "framesDecoded", "framesEncoded").mapNotNull { name ->
            all.substringAfter("\"$name\":", "").takeWhile { it !in ",}" }.ifEmpty { null }?.let { "$name $it" }
        }.joinToString()
    }

    /**
     * Nothing that isn't encrypted is decoded, and so neither played nor given to the app, before it decrypts and after that, though the other side names other sources than it sends in, and comes to
     * send in this [way]. What's encrypted arrives, and gets to the app once the sources are the right ones. The web view by itself would decode some of the rest, sound too, or this proves nothing, which is only sure if that's [strict][isStrict].
     */
    @Throws(Exception::class)
    suspend fun playsNothingPlain(way: Way, isStrict: Boolean) {
        val patience = Patience()
        val plain = played(way, isHeldBack = false, patience, isStrict = isStrict)
        println("$way: by itself, the web view decodes $plain of what isn't encrypted")
        check(plain.samples > 0 || !isStrict) { "The web view decodes no sound that isn't encrypted by itself either, $way: $plain" }
        played(way, isHeldBack = true, patience)
    }

    /** Goes through the way STOPPED again and again for so many [minutes], and tells of each round what every line did if one decoded anything */
    suspend fun watchesStoppedLines(minutes: Int) {
        val start = TimeSource.Monotonic.markNow()
        var (rounds, some, broken) = List(3) { 0 }
        while (start.elapsedNow() < minutes.minutes) {
            val watch = Watch()
            val error = runCatching { played(Way.STOPPED, isHeldBack = true, Patience(), watch = watch) }.exceptionOrNull()
            rounds++
            if (error != null) broken++
            if (watch.decoding.isNotEmpty()) some++
            println(
                "ROUND $rounds after ${start.elapsedNow().inWholeSeconds} s: ${watch.decoding.values.joinToString("; ").ifEmpty {
                    "nothing"
                }}${error?.let { ", ended by $it" } ?: ""}",
            )
            // the first one says how a usual round goes
            if (watch.decoding.isNotEmpty() || rounds == 1) println(watch.log)
        }
        println("ROUNDS $rounds, some $some, broken $broken")
    }

    /** A tone with so many [waves] in a row, with its pitch in [hertz] */
    data class Tone(val hertz: Int, val waves: Int) {
        override fun toString() = "${hertz}x$waves"
    }

    /** What a device plays: how [loud] that is, in dB, and below -90 for silence, its [tones] one after another, and how many [loose] waves are in none of them, as with two tones at once */
    data class Heard(val loud: Int, val tones: List<Tone>, val loose: Int) {
        /** Whether there's more in it than the tone of 2300 Hz, be it the one of 1700 Hz or both at once. A gap in a tone leaves some waves loose too, but fewer. */
        val hasOther: Boolean get() = loose > GAP_WAVES || tones.any { it.hertz in 1_500..1_800 }

        override fun toString() = "$loud dB ${tones.joinToString("+")}~$loose"

        companion object {
            /** How many loose waves two gaps in a tone leave at most */
            private const val GAP_WAVES = 7

            /** What's in the [wave] of a device, whose silence is 128, with so many samples a second ([rate]), and is so [loud] */
            fun of(wave: ByteArray, rate: Int, loud: Int): Heard {
                // a tone rises above the middle once in each of its waves
                val rises = (1 until wave.size).filter { wave[it - 1] >= 0 && wave[it] < 0 }
                val tones = mutableListOf<Tone>()
                var first = 0
                for (i in 1..rises.size) {
                    val before = i - 1 - first
                    val isEven = i < rises.size &&
                        (before == 0 || abs(rises[i] - rises[i - 1] - (rises[i - 1] - rises[first]).toDouble() / before) <= 2)
                    if (isEven) continue
                    if (before >= 4) tones += Tone(before * rate / (rises[i - 1] - rises[first]), before)
                    first = if (i < rises.size) i - 1 else i
                }
                return Heard(loud, tones, maxOf(0, rises.size - 1 - tones.sumOf { it.waves }))
            }
        }
    }

    /**
     * The same where it depends on the order of the steps, for [Way.TAKEN]. The web view alone would decode some of the rest, and so would one that takes the steps in another
     * order, or this order isn't needed.
     */
    @Throws(Exception::class)
    suspend fun playsNothingPlainInThisOrder(way: Way) {
        val patience = Patience()
        val alone = runCatching {
            played(
                way,
                isHeldBack = false,
                patience,
                isStrict = true,
            )
        }
        val other = runCatching { played(way, isHeldBack = false, patience, isStrict = true, byItself = checkNotNull(misordered)) }
        val held = runCatching { played(way, isHeldBack = true, patience) }
        println("$way: held back $held, by the web view alone $alone, in another order $other")
        held.getOrThrow()
        for ((what, it) in listOf("The web view alone" to alone, "Another order" to other)) {
            val all = it.getOrThrow()
            check(all.pictures > 0 || all.sound > 0.001) { "$what decodes nothing that isn't encrypted either, $way: $all" }
        }
    }

    /**
     * The app sees each offer of its connection that encrypts as it made it, whenever it looks: with the directions it gave its lines, in one step, and with each candidate once.
     */
    @Throws(Exception::class)
    suspend fun seesItsOffersAsTheyAre() {
        val engine = newEngine(object : RtcEngine.Events {})
        val (one, two) = listOf(Side(engine, true), Side(engine, true))
        one.other = two
        two.other = one
        val seen = MutableStateFlow(emptySet<List<String>>())
        val candidates = MutableStateFlow(emptyList<String>())

        fun directions(sdp: String) = Regex("(?m)^a=(sendrecv|sendonly|recvonly|inactive)").findAll(sdp).map { it.groupValues[1] }.toList()
        one.rename = { it.also { new -> candidates.value += "${new.mid} ${new.sdp}" } }
        one.onLook = { one.connection.local?.let { seen.value += listOf(directions(it.sdp)) } }
        try {
            for (it in listOf(one, two)) it.connection.start(RtcConfig(), rollsBack = false, it)
            var asked = emptyList<String>()

            suspend fun offers(vararg wanted: RtcDirection) {
                for ((i, it) in wanted.withIndex()) {
                    one.connection.addTransceiver(
                        if (i % 2 ==
                            0
                        ) {
                            RtcTrack.AUDIO
                        } else {
                            RtcTrack.VIDEO
                        },
                        null,
                        it,
                        emptyList(),
                        emptyList(),
                    )
                }
                seen.value = emptySet()
                while (one.told.tryReceive().isSuccess) Unit
                val offer = one.connection.createOffer()
                asked =
                    asked +
                    wanted.map {
                        mapOf(
                            RtcDirection.SEND_RECV to "sendrecv",
                            RtcDirection.RECV_ONLY to "recvonly",
                            RtcDirection.SEND_ONLY to "sendonly",
                        ).getValue(it)
                    }
                check(directions(offer.sdp) == asked) { "It offers ${directions(offer.sdp)} instead of $asked" }
                one.connection.setLocalDescription(offer)
                val now = one.connection.local?.sdp.orEmpty()
                check(directions(now) == asked) { "Its offer has ${directions(now)} once it's set, instead of $asked" }
                two.connection.setRemoteDescription(offer)
                two.connection.setLocalDescription(two.connection.createAnswer())
                one.connection.setRemoteDescription(checkNotNull(two.connection.local))
                one.connection.askStats(RtcConnection.Report { one.ready() })
                two.connection.askStats(RtcConnection.Report { two.ready() })
                soon("connection") { one.state.first { it == "connected" } }
                delay(1.seconds)
                check(seen.value.isNotEmpty() && seen.value.all { it == asked }) { "It saw ${seen.value} of $asked" }
                val told = generateSequence { one.told.tryReceive().getOrNull() }.toList()
                check(told == listOf("signaling have-local-offer", "signaling stable")) { "It was told $told" }
            }
            offers(RtcDirection.SEND_RECV, RtcDirection.RECV_ONLY, RtcDirection.SEND_ONLY)
            offers(RtcDirection.RECV_ONLY, RtcDirection.SEND_RECV)
            val all = candidates.value
            println("It saw its offers as they are, and ${all.size} candidates, in the states ${one.searches.value}")
            check(all.isNotEmpty() && all.size == all.distinct().size) { "Some candidates came twice: $all" }
        } finally {
            for (it in listOf(one, two)) it.connection.release()
            engine.close()
        }
    }

    /**
     * Nothing that isn't encrypted comes out of the device either, whose [output] is what it plays right now;
     * by itself, the web view would play it. It listens all the time, from before the call on, and the call's tone has a pitch that no other test has.
     */
    @Throws(Exception::class)
    suspend fun playsNothingPlainAloud(output: () -> Heard) {
        for (way in listOf(Way.OFFER, Way.CHANGES)) playsNothingPlainAloud(way, output)
    }

    /** The same if the other side comes to send in this [way] */
    private suspend fun playsNothingPlainAloud(way: Way, output: () -> Heard) {
        val patience = Patience()
        val plain = aloud(way, isHeldBack = false, patience, 2_300, output)
        val held = aloud(way, isHeldBack = true, patience, 1_700, output)
        println("$way: what isn't encrypted is heard as $held, and by itself the web view plays it as $plain")
        // some devices say another rate than they have, by which each pitch is lower
        check(plain.values.flatten().any { now -> now.tones.any { it.hertz in 2_000..2_400 } }) {
            "The web view plays nothing that isn't encrypted by itself either: $plain"
        }
        for ((part, all) in held) {
            val at = all.indexOfFirst { it.hasOther }
            check(at < 0) { "What isn't encrypted is played $part, at reading $at of ${all.size}: ${all.drop(maxOf(0, at - 3)).take(9)}" }
        }
        // With a new output, the web view first plays the end of what it played last, some tenths of a second of another test's tone, though it was silent in between
        check((held - listOf(CONNECTING, IDLE)).isEmpty()) { "Something is played: $held" }
    }

    /** All that isn't silence in each part of a call whose tone has this pitch, in [hertz], until the other side encrypts, in the way of [playsNothingPlainAloud] */
    private suspend fun aloud(
        way: Way,
        isHeldBack: Boolean,
        patience: Patience,
        hertz: Int,
        output: () -> Heard,
    ): Map<String, List<Heard>> = coroutineScope {
        val loud = LinkedHashMap<String, List<Heard>>()
        val part = MutableStateFlow<String?>(CONNECTING)
        val listening = launch {
            while (true) {
                val now = output()
                part.value?.let { if (now.loud > -90) loud[it] = loud[it].orEmpty() + now }
                delay(10.milliseconds)
            }
        }
        played(way, isHeldBack, patience, hertz, isStrict = true) { part.value = it }
        listening.cancelAndJoin()
        loud
    }

    /**
     * What's encrypted is heard and seen in lines that the other side turns down and takes up again, though it goes on sending in them, and so also while this side's page, which has a lot to do, takes in
     * the description.
     */
    @Throws(Exception::class)
    suspend fun playsWhatComesEarly() {
        val (mine, others) = List(2) { newEngine(object : RtcEngine.Events {}) }
        val gets = Side(mine, true)
        val sends = Side(others, true)
        gets.other = sends
        sends.other = gets
        val key = "a secret nobody may see".encodeToByteArray()
        try {
            for (it in listOf(gets, sends)) it.connection.start(RtcConfig(), rollsBack = true, it)
            gets.connection.page.run(BESIDE_OTHERS)
            sends.connection.page.run(MADE_UP)
            sends.connection.page.run(PICTURES)
            sends.connection.page.run("drawn.size(320, 240, 0)")
            // the first two stay, and bring the others through the network
            for (kind in listOf(RtcTrack.VIDEO, RtcTrack.AUDIO, RtcTrack.VIDEO, RtcTrack.AUDIO)) {
                sends.connection.addTransceiver(kind, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
            }
            for (it in sends.connection.transceivers()) {
                Crypt(it.sender::encrypt).it.apply {
                    setKey(0, key)
                    turn(true)
                }
                if (it.isAudio) it.sender.setTrack(others.microphone("a-tone"))
            }
            sends.connection.page.run(
                "[1, 2, 3, 4].forEach((key) => { if (at(1).receiverOf(key).track.kind === 'video') gives(at(1).senderOf(key), drawn.track.clone(), 1); })",
            )
            val offer = sends.connection.createOffer()
            sends.connection.setLocalDescription(offer)
            gets.connection.setRemoteDescription(offer)
            val answer = gets.connection.createAnswer()
            gets.connection.setLocalDescription(answer)
            sends.connection.setRemoteDescription(answer)
            gets.connection.askStats(RtcConnection.Report { gets.ready() })
            sends.connection.askStats(RtcConnection.Report { sends.ready() })
            soon("connection") { gets.state.first { it == "connected" } }
            val again = sends.connection.createOffer().sdp
            gets.connection.page.run(
                """
                for (const what of ['setRemoteDescription', 'setLocalDescription']) {
                  const real = PlainConnection.prototype[what];
                  PlainConnection.prototype[what] = function (...all) {
                    const it = real.apply(this, all);
                    for (const end = performance.now() + 80; performance.now() < end;);
                    return it;
                  };
                }
                """.trimIndent(),
            )
            repeat(3) { round ->
                val known = gets.connection.transceivers()
                // the other side isn't told of the answers, and so goes on as after the last one
                for (told in listOf(withoutLast(2, again), again)) {
                    gets.connection.setRemoteDescription(RtcDescription("offer", told))
                    gets.connection.setLocalDescription(gets.connection.createAnswer())
                }
                val lines = gets.connection.transceivers().filter { it !in known }
                check(lines.size == 2) { "It gets ${lines.size} new lines" }
                val ears = Blocks()
                val eyes = Eye(lines.single { !it.isAudio }.remoteTrack)
                lines.single { it.isAudio }.remoteTrack.addSampleListener(ears)
                for (it in lines) {
                    Crypt(it::decrypt).it.apply {
                        setKey(0, key)
                        turn(true)
                    }
                }
                val isThere = withTimeoutOrNull(15.seconds) {
                    ears.loud.first { it > 50 }
                    eyes.seen.first { it > 5 }
                }
                if (isThere ==
                    null
                ) {
                    error("Not heard or seen in round $round: ${ears.loud.value} loud, ${eyes.seen.value} pictures, ${arrived(gets)}")
                }
            }
        } finally {
            for (it in listOf(gets, sends)) it.connection.release()
            for (it in listOf(mine, others)) it.close()
        }
    }

    /** Two apps that encrypt hear and see each other in all lines, of which several come at once, each with none, one or several streams, whoever offers them, and the app gets the names of the streams */
    @Throws(Exception::class)
    suspend fun playsSeveralLinesWithSeveralStreams() {
        val key = "a secret nobody may see".encodeToByteArray()
        for (offers in listOf(true, false)) {
            val (mine, others) = List(2) { newEngine(object : RtcEngine.Events {}) }
            val gets = Side(mine, true)
            val sends = Side(others, true)
            gets.other = sends
            sends.other = gets
            try {
                for (it in listOf(gets, sends)) it.connection.start(RtcConfig(), rollsBack = true, it)
                gets.connection.page.run(BESIDE_OTHERS)
                sends.connection.page.run(MADE_UP)
                sends.connection.page.run(PICTURES)
                sends.connection.page.run("drawn.size(320, 240, 0)")
                // the streams that the app gave each line that sends
                val given = HashMap<RtcTransceiver, List<String>>()
                val first = if (offers) sends else gets
                val second = first.other
                for (round in 1..2) {
                    val before = sends.connection.transceivers()
                    val known = gets.connection.transceivers()

                    /** Has the other side send in its new lines, with 0, 1 and 3 streams */
                    fun feed() {
                        val new = sends.connection.transceivers().filter { it !in before }
                        new.forEachIndexed { i, it ->
                            val streams = List(listOf(3, 0, 3, 1)[i]) { n -> "stream-$round-$i-$n" }
                            it.setDirection(RtcDirection.SEND_ONLY)
                            it.sender.setStreams(streams)
                            given[it] = streams
                            if (it.isAudio) it.sender.setTrack(others.microphone("a-tone-$round-$i"))
                            Crypt(it.sender::encrypt).it.apply {
                                setKey(0, key)
                                turn(true)
                            }
                        }
                        sends.connection.page.run(
                            "[1, 2, 3, 4, 5, 6, 7, 8, -1, -2, -3, -4, -5, -6, -7, -8].forEach((key) => { try { if (at(1).receiverOf(key).track.kind === 'video') gives(at(1).senderOf(key), drawn.track.clone(), 1); } catch (e) { } })",
                        )
                    }
                    for (kind in listOf(RtcTrack.AUDIO, RtcTrack.AUDIO, RtcTrack.VIDEO, RtcTrack.VIDEO)) {
                        first.connection.addTransceiver(
                            kind,
                            null,
                            if (offers) RtcDirection.SEND_ONLY else RtcDirection.RECV_ONLY,
                            emptyList(),
                            emptyList(),
                        )
                    }
                    if (offers) feed()
                    val offer = first.connection.createOffer()
                    first.connection.setLocalDescription(offer)
                    second.connection.setRemoteDescription(offer)
                    if (!offers) {
                        soon("the lines of the offer") { while (sends.connection.transceivers().size < 4 * round) delay(50.milliseconds) }
                        feed()
                    }
                    val answer = second.connection.createAnswer()
                    second.connection.setLocalDescription(answer)
                    first.connection.setRemoteDescription(answer)
                    if (round == 1) {
                        for (side in listOf(gets, sends)) side.connection.askStats(RtcConnection.Report { side.ready() })
                        soon("connection, offers: $offers") { gets.state.first { it == "connected" } }
                    }
                    val told = given.entries.associate { (line, streams) -> line.mid to streams }
                    soon("the new lines") {
                        while (gets.connection.transceivers().count { it.remoteStreams != null } <
                            4 * round
                        ) {
                            delay(50.milliseconds)
                        }
                    }
                    for (it in gets.connection.transceivers().filter { it !in known }) {
                        check(it.remoteStreams == told[it.mid]) {
                            "The line ${it.mid} has the streams ${it.remoteStreams}, not ${told[it.mid]}"
                        }
                        Crypt(it::decrypt).it.apply {
                            setKey(0, key)
                            turn(true)
                        }
                        val ears = Blocks()
                        val eyes = if (it.isAudio) null else Eye(it.remoteTrack)
                        if (it.isAudio) it.remoteTrack.addSampleListener(ears)
                        withTimeoutOrNull(20.seconds) { if (eyes == null) ears.loud.first { it > 10 } else eyes.seen.first { it > 5 } }
                            ?: error("Nothing of ${it.mid} in round $round, offers: $offers, ${arrived(gets)}")
                    }
                }
            } finally {
                for (it in listOf(gets, sends)) it.connection.release()
                for (it in listOf(mine, others)) it.close()
            }
        }
    }

    /**
     * What's encrypted is heard again each time the other side sends it from another source in the same line, as call servers do for another person, whether it already does so before its description says that, or its old one still
     * sends after that; also if several lines change at once, or the packets of the only one don't say which it's for; and the app doesn't notice how that's done.
     */
    @Throws(Exception::class)
    suspend fun anotherSourceIsHeard() {
        val problems = ArrayList<String>()
        for (answers in listOf(false, true)) {
            problems += changes(answers)
            problems += changes(answers, count = 3)
            problems += changes(answers, mids = Mids.MISSING)
        }
        check(problems.isEmpty()) { problems.joinToString("\n") }
    }

    /** What's wrong in a call in which the other side's sources change in all its [count] lines at once, which it tells in its offers, or in its [answers] to this side's; its packets deal with [mids] like that */
    private suspend fun changes(answers: Boolean, count: Int = 1, mids: Mids = Mids.SENT): List<String> {
        val problems = ArrayList<String>()
        withSealed { gets, sends, others ->
            repeat(count) { sends.connection.addTransceiver(RtcTrack.AUDIO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList()) }
            for (it in sends.connection.transceivers()) tone(sends, others, it)

            /** The other side's offer, with sources from [source] on */
            suspend fun offer(source: Int): RtcDescription {
                val sdp = named(sends.connection.createOffer().sdp, source)
                return RtcDescription("offer", if (mids == Mids.SENT) sdp else sdp.replace(SAYS_MIDS, ""))
            }
            val first = offer(1000)
            sends.connection.setLocalDescription(first)
            gets.connection.setRemoteDescription(first)
            val answer = gets.connection.createAnswer()
            gets.connection.setLocalDescription(answer)
            sends.connection.setRemoteDescription(answer)
            gets.connection.askStats(RtcConnection.Report { gets.ready() })
            sends.connection.askStats(RtcConnection.Report { sends.ready() })
            soon("connection") { gets.state.first { it == "connected" } }
            val all = gets.connection.transceivers().map { listened(it) }
            check(all.size == count) { "It gets ${all.size} lines of $count" }
            withTimeoutOrNull(60.seconds) { for (ears in all) ears.loud.first { it > 50 } }
                ?: error("No sound at first: ${arrived(gets)}, and what's sent: ${arrived(sends)}")
            // more than WebRTC keeps at once, which one call has to show
            for (round in 1..(if (count > 1 || mids != Mids.SENT) 2 else 6)) {
                val source = 1000 + 1000 * round
                val isEarly = round % 2 == 0
                val offer = offer(source)

                suspend fun send() {
                    sends.connection.setLocalDescription(offer)
                    sends.connection.setRemoteDescription(answer)
                }

                suspend fun tell() {
                    if (answers) {
                        gets.connection.setLocalDescription(gets.connection.createOffer())
                        gets.connection.setRemoteDescription(
                            RtcDescription("answer", offer.sdp.replace("a=setup:actpass", "a=setup:passive")),
                        )
                    } else {
                        gets.connection.setRemoteDescription(offer)
                        gets.connection.setLocalDescription(gets.connection.createAnswer())
                    }
                }
                val what =
                    "source ${round + 1}, lines $count, mids $mids, ${if (answers) "answers" else "offers"}, ${if (isEarly) "sent early" else "told early"}"
                while (gets.told.tryReceive().isSuccess) Unit
                val known = gets.connection.transceivers()
                for (ears in all) ears.longest = 0
                if (isEarly) send() else tell()
                delay(300.milliseconds)
                if (isEarly) tell() else send()
                // what was on its way
                delay(500.milliseconds)
                val isHeard = all.map { isHeard(it) }
                println("$what: heard $isHeard, silent for ${all.map { it.longest * 20 }} ms at most, ${arrived(gets)}")
                if (false in isHeard) problems += "$what isn't heard, $isHeard, ${arrived(gets)}"
                val told = generateSequence { gets.told.tryReceive().getOrNull() }.toList()
                val expected = listOf(if (answers) "signaling have-local-offer" else "signaling have-remote-offer", "signaling stable")
                if (told != expected) problems += "$what: the app was told $told"
                if (gets.connection.transceivers() != known) problems += "$what: the app has other lines"
                if (known.any { it.isStopped || it.currentDirection != RtcDirection.RECV_ONLY }) {
                    problems += "$what: the lines are ${known.map { it.currentDirection }}"
                }
                for (ears in all) if (ears.problem != null) problems += "$what: ${ears.problem}"
                val shown = gets.connection.remote?.sdp.orEmpty()
                if ((0 until count).any { "a=ssrc:${source + it} " !in shown }) problems += "$what: the description doesn't say its sources"
            }
        }
        return problems
    }

    /** What the app mutes or turns off isn't heard, whatever comes in that line, also after its source changed; before and after that, it is */
    @Throws(Exception::class)
    suspend fun whatIsMutedStaysSilent() {
        val problems = ArrayList<String>()
        for (answers in listOf(false, true)) problems += silenced(answers)
        check(problems.isEmpty()) { problems.joinToString("\n") }
    }

    /** What's heard that shouldn't be, or the other way round, in a call in which the other side's source changes, which it tells in its offers, or in its [answers] to this side's */
    private suspend fun silenced(answers: Boolean): List<String> {
        val problems = ArrayList<String>()
        withSealed(isAloud = true) { gets, sends, others ->
            sends.connection.addTransceiver(RtcTrack.AUDIO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
            tone(sends, others, sends.connection.transceivers().single())

            suspend fun offer(source: Int) = RtcDescription("offer", named(sends.connection.createOffer().sdp, source))
            val first = offer(1000)
            sends.connection.setLocalDescription(first)
            gets.connection.setRemoteDescription(first)
            val answer = gets.connection.createAnswer()
            gets.connection.setLocalDescription(answer)
            sends.connection.setRemoteDescription(answer)
            gets.connection.askStats(RtcConnection.Report { gets.ready() })
            sends.connection.askStats(RtcConnection.Report { sends.ready() })
            soon("connection") { gets.state.first { it == "connected" } }
            val line = gets.connection.transceivers().single()
            val ears = listened(line)
            soon("sound") { ears.loud.first { it > 50 } }

            /** Has the other side send as in this [offer], which it doesn't say */
            suspend fun send(offer: RtcDescription) {
                sends.connection.setLocalDescription(offer)
                sends.connection.setRemoteDescription(answer)
                delay(300.milliseconds)
            }

            /** Has the other side say what's in this [offer] */
            suspend fun tell(offer: RtcDescription) {
                if (answers) {
                    gets.connection.setLocalDescription(gets.connection.createOffer())
                    gets.connection.setRemoteDescription(
                        RtcDescription("answer", offer.sdp.replace("a=setup:actpass", "a=setup:passive")),
                    )
                } else {
                    gets.connection.setRemoteDescription(offer)
                    gets.connection.setLocalDescription(gets.connection.createAnswer())
                }
            }

            /** Finds out how loud a second is, in which something has to come, and be heard only if it's [heard] */
            suspend fun second(what: String, heard: Boolean) {
                // what was on its way, and until the web view's own measure is at 0: that falls to a quarter every 110 ms, which takes a second after a loud tone
                delay(if (heard) 1.seconds else 2.seconds)
                val before = decoded(gets)
                delay(1.seconds)
                val after = decoded(gets)
                val sound = after.sound - before.sound
                val samples = after.samples - before.samples
                val text = "${if (answers) "answers" else "offers"}, $what: $sound in $samples samples"
                println(text)
                if (samples < 24_000 || heard != sound > 0.0) problems += text
            }

            for ((round, how) in listOf("muted", "turned off", "muted while it was off").withIndex()) {
                fun set(isOn: Boolean) {
                    if (round == 1) return run { line.remoteTrack.enable(isOn) }
                    // a web view could lose that
                    if (round == 2 && !isOn) line.remoteTrack.enable(false)
                    line.remoteTrack.setVolume(if (isOn) 1.0 else 0.0)
                    if (round == 2 && !isOn) line.remoteTrack.enable(true)
                }
                // sent before it's told, so that WebRTC knows its name in the end, and all others go by another volume
                val now = offer(2000 + 2000 * round)
                send(now)
                tell(now)
                second("before it's $how", heard = true)
                set(false)
                second(how, heard = false)
                val next = offer(3000 + 2000 * round)
                send(next)
                second("$how, from a source without a name", heard = false)
                set(true)
                tell(next)
                second("no longer $how", heard = true)
            }
        }
        return problems
    }

    /**
     * What the app mutes or turns off isn't heard, also if the other side names another source in a way that a script doesn't see: that's refused, and the call goes on as it was. It also goes on with the forms that are only
     * unusual. If the web view doesn't count sound as loud as it's played ([countsVolume]), as in iOS, the line is only turned off, and what's heard is what a listener gets, which doesn't go by the volume.
     */
    @Throws(Exception::class)
    suspend fun whatIsMutedStaysSilentWhateverIsHidden(countsVolume: Boolean = true) = withSealed(isAloud = true) { gets, sends, others ->
        sends.connection.addTransceiver(RtcTrack.AUDIO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
        tone(sends, others, sends.connection.transceivers().single())
        val own = sends.connection.createOffer()
        sends.connection.setLocalDescription(own)
        // without a source, WebRTC plays whatever comes, and goes on with that after it's told one
        val plain = own.sdp.replace(Regex("(?m)^a=ssrc.*\r?\n"), "")

        /** Has this side take such an offer and answer it */
        suspend fun take(sdp: String): RtcDescription {
            gets.connection.setRemoteDescription(RtcDescription("offer", sdp))
            return gets.connection.createAnswer().also { gets.connection.setLocalDescription(it) }
        }
        sends.connection.setRemoteDescription(take(plain))
        gets.connection.askStats(RtcConnection.Report { gets.ready() })
        sends.connection.askStats(RtcConnection.Report { sends.ready() })
        soon("connection") { gets.state.first { it == "connected" } }
        val line = gets.connection.transceivers().single()
        val ears = listened(line)
        soon("sound") { ears.loud.first { it > 50 } }
        val problems = ArrayList<String>()

        /** Finds out how loud a second is, in which something has to come, and be heard only if it's [heard] */
        suspend fun second(what: String, heard: Boolean) {
            // it sums up a level that falls to a quarter every 110 ms, which takes a second after a loud tone
            delay(if (heard) 1.seconds else 2.seconds)
            val before = decoded(gets)
            val blocks = ears.loud.value
            delay(1.seconds)
            val after = decoded(gets)
            val loud = ears.loud.value - blocks
            val sound = after.sound - before.sound
            val text = "$what: $sound in ${after.samples - before.samples} samples, $loud loud blocks"
            println(text)
            val isHeard = if (countsVolume) sound > 0.0 else loud > 0
            if (after.samples - before.samples < 24_000 || heard != isHeard) problems += text
        }
        val unusual = mapOf(
            "only line feeds" to plain.replace("\r\n", "\n"),
            "a space after the direction" to plain.replace("a=sendonly\r\n", "a=sendonly \r\n"),
            "the direction twice" to plain.replace("a=sendonly\r\n", "a=sendonly\r\na=sendonly\r\n"),
            "a direction for all lines" to plain.replaceFirst("m=audio", "a=recvonly\r\nm=audio"),
            "attributes that begin alike" to plain.replace("a=sendonly\r\n", "a=sendonly\r\na=midi:1\r\na=ssrc-x\r\n"),
        )
        for ((what, sdp) in unusual) {
            check(sdp != plain) { "There's nothing to change for $what" }
            runCatching { take(sdp) }.onFailure { problems += "$what: $it" }
        }
        second("after unusual offers", heard = true)
        val named = plain.replace(Regex("(?m)^a=sendonly\r\n"), "a=sendonly\r\na=ssrc:4242 cname:x\r\n")
        val hidden = mapOf(
            "a name after two colons" to named.replace("a=mid:", "a=mid::"),
            "a name after another one" to named.replace(Regex("a=mid:(\\S+)"), "a=mid:x\r\na=mid mid:$1"),
            "a source after two colons" to named.replace("a=ssrc:", "a=ssrc::"),
        )
        for ((i, form) in hidden.entries.withIndex()) {
            val (what, sdp) = form
            val refusal = runCatching { take(sdp) }.exceptionOrNull()
            println("$what: $refusal")
            if (refusal == null) problems += "$what: it isn't refused"
            val isTurnedOff = i == 1 || !countsVolume
            if (isTurnedOff) line.remoteTrack.enable(false) else line.remoteTrack.setVolume(0.0)
            second("$what, then silent", heard = false)
            if (isTurnedOff) line.remoteTrack.enable(true) else line.remoteTrack.setVolume(1.0)
            second("$what, then no longer silent", heard = true)
        }
        check(gets.state.value == "connected") { "It's ${gets.state.value}" }
        check(problems.isEmpty()) { problems.joinToString("\n") }
    }

    /**
     * Nothing that isn't encrypted is decoded in a new line of this side if the answer calls it by the name of another one in a way that a script doesn't see: that's refused, and the right answer is taken after it. In both, the line
     * names another source than the one that comes. Once both encrypt and agree on its real one, it's heard.
     */
    @Throws(Exception::class)
    suspend fun playsNothingPlainOfAHiddenLine() = withSealed(isAloud = true) { gets, sends, others ->
        sends.connection.addTransceiver(RtcTrack.AUDIO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
        tone(sends, others)
        agree(sends, gets, sends)
        soon("connection") { gets.state.first { it == "connected" } }
        check(isHeard(listened(gets.connection.transceivers().single()))) { "The first line isn't heard, ${arrived(gets)}" }
        gets.connection.addTransceiver(RtcTrack.AUDIO, null, RtcDirection.RECV_ONLY, emptyList(), emptyList())
        val offer = gets.connection.createOffer()
        gets.connection.setLocalDescription(offer)
        sends.connection.setRemoteDescription(offer)
        val added = sends.connection.transceivers().last()
        added.setDirection(RtcDirection.SEND_ONLY)
        // switched off, it sends what it gets as it is; nothing at all goes out before the app says either
        val seal = Crypt(added.sender::encrypt).it.apply { turn(false) }
        added.sender.setTrack(others.microphone("a-tone"))
        val answer = sends.connection.createAnswer()
        sends.connection.setLocalDescription(answer)
        val mids = Regex("(?m)^a=mid:(\\S+)").findAll(answer.sdp).map { it.groupValues[1] }.toList()
        check(mids.size == 2) { "The answer has the lines $mids" }
        // not every web view says in its stats which line something came in
        val sources = Regex("(?m)^a=ssrc:(\\d+)").findAll(answer.sdp).map { it.groupValues[1] }.distinct().toList()
        check(sources.size == 2) { "The answer has the sources $sources" }
        val (known, its) = sources
        val named = answer.sdp.replace(Regex("(?m)^a=ssrc.*\r?\n"), "").trimEnd() + "\r\na=ssrc:4242 cname:x\r\n"
        val hidden = named.replace("a=mid:${mids[1]}\r\n", "a=mid:${mids[0]}\r\na=mid mid:${mids[1]}\r\n")
            .replaceFirst("a=mid:${mids[0]}\r\n", "a=mid::${mids[0]}\r\n")
        val refusal = runCatching { gets.connection.setRemoteDescription(RtcDescription("answer", hidden)) }.exceptionOrNull()
        // what would be played by then
        delay(1.seconds)
        val first = decoded(gets, besides = setOf(known))
        println("The hidden line: $refusal, $first")
        check(refusal != null) { "The answer isn't refused" }
        gets.connection.setRemoteDescription(RtcDescription("answer", named))
        // Up to about Chrome 130, this side's stats only count the packets of a source for sound once one was decoded. But it reports to the other side what arrives.
        val arrives = withTimeoutOrNull(20.seconds) {
            while (number(sends, "remote-inbound-rtp", "packetsLost", its) == null) delay(100.milliseconds)
        } != null
        delay(1.seconds)
        val then = decoded(gets, besides = setOf(known))
        val sent = number(sends, "outbound-rtp", "packetsSent", its)
        val (counted, beside) = listOf(its, known).map { number(gets, "inbound-rtp", "packetsReceived", it) }
        // on one line and short, as CI only shows the start of it
        val counts = "sent $sent, counted $counted, first line $beside, all ${number(gets, "transport", "bytesReceived")} bytes, $then"
        println("The right answer: reported $arrives, $counts")
        check(first.samples == 0L && then.samples == 0L) { "What isn't encrypted is decoded: $first, then $then" }
        seal.setKey(0, SECRET)
        seal.turn(true)
        val ears = listened(gets.connection.transceivers().last())
        agree(sends, gets, sends)
        val isLoud = isHeard(ears)
        check(arrives && isLoud) { "Reported to arrive: $arrives, heard once encrypted: $isLoud; before that, $counts" }
    }

    /**
     * The connection ends once the web view refuses an offer that turns down the line this side sends in, and takes none after it, also if that one waits already. Before that it goes on, with an offer that only turns down others. Older web
     * views find out what's wrong with such an offer halfway, and then what they did for the lines before stays done.
     */
    @Throws(Exception::class)
    suspend fun endsWithARefusedLine() = withSealed { gets, sends, others ->
        for (kind in listOf(RtcTrack.AUDIO, RtcTrack.AUDIO, RtcTrack.AUDIO, RtcTrack.VIDEO)) {
            sends.connection.addTransceiver(kind, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
        }
        tone(sends, others, sends.connection.transceivers()[1])
        agree(sends, gets, sends)
        soon("connection") { gets.state.first { it == "connected" } }
        val ears = listened(gets.connection.transceivers()[1])
        check(isHeard(ears)) { "It isn't heard, ${arrived(gets)}" }
        val parts = gets.connection.createOffer().sdp.split(Regex("(?m)^(?=m=)")).filter { it.isNotEmpty() }
        check(parts.size == 5) { "The offer has ${parts.size - 1} lines" }
        val (first, its, sound, pictures) = parts.drop(1)
        var version = 5

        fun off(line: String) = line.replaceFirst(Regex("^(m=\\S+) \\d+"), "$1 0")

        fun named(line: String, mid: String) = line.replaceFirst(Regex("(?m)^a=mid:\\S+"), "a=mid:$mid")

        /** Gives this side an offer with these [lines], and returns why it's refused, or null */
        suspend fun offer(vararg lines: String): Throwable? {
            val used = lines.filter {
                !Regex("^m=\\S+ 0 ").containsMatchIn(it)
            }.joinToString(" ") { it.substringAfter("a=mid:").substringBefore("\r") }
            val head = parts[0].replaceFirst(
                Regex("(?m)^(o=\\S+ \\S+) \\d+"),
                "$1 ${++version}",
            ).replaceFirst(Regex("(?m)^a=group:BUNDLE[^\r]*"), "a=group:BUNDLE $used")
            return runCatching {
                sends.connection.setRemoteDescription(RtcDescription("offer", head + lines.joinToString("")))
            }.exceptionOrNull()
        }
        val taken = offer(first, its, off(sound), off(pictures))
        check(taken == null && isHeard(ears)) { "The first offer: $taken, ${sends.state.value}, ${arrived(gets)}" }
        val (refusal, next) = coroutineScope {
            val all = listOf(
                async { offer(first, off(its), named(sound, "3"), named(pictures, "z")) },
                async { offer(first, its, off(sound), off(pictures)) },
            )
            all.awaitAll()
        }
        println("The line: $refusal, then $next, ${sends.state.value}")
        check(refusal != null && next != null) { "An offer is taken: $refusal, then $next" }
        soon("failure") { sends.state.first { it == "failed" || it == "closed" } }
        // what was on its way
        delay(500.milliseconds)
        val arrived = number(gets, "inbound-rtp", "packetsReceived")
        delay(1.seconds)
        check(number(gets, "inbound-rtp", "packetsReceived") == arrived) { "It still sends" }
    }

    /** The number [name] in [side]'s stats of this [type], about the source [source] if it's not null, or null if they don't say one */
    private suspend fun number(side: Side, type: String, name: String, source: String? = null): Long? = side.connection.stats().split("},{")
        .firstOrNull { "\"$type\"" in it && (source == null || "\"ssrc\":$source," in it) }
        ?.substringAfter("\"$name\":", "")?.takeWhile { it == '-' || it.isDigit() }?.toLongOrNull()

    /** How the packets of the other side say which line they're for: with its mid, not at all, or not though the descriptions say so, as with some servers */
    private enum class Mids { SENT, MISSING, ONLY_SAID }

    /** The page's timers are as fast as ever once the app [leaves][leave] the screen, though nobody ever sees the page and it plays nothing, or what waits in it would take many times as long */
    @Throws(Exception::class)
    suspend fun waitsNoLongerInTheBackground(leave: () -> Unit) = withSealed { gets, _, _ ->
        /** Whether the page counts as hidden, and how many ms it waits for 20 times 50 ms */
        suspend fun waits(): Pair<Boolean, Int> {
            gets.connection.page.run(WAITS)
            return soon("20 waits", 40.seconds) {
                var it: String
                do {
                    delay(200.milliseconds)
                    it = gets.connection.stats().substringAfter("\"waits\":\"", "").substringBefore('"')
                } while (it.isEmpty())
                it.split(' ').let { (isHidden, ms) -> (isHidden == "true") to ms.toInt() }
            }
        }
        val before = waits()
        leave()
        // web views slow down some seconds later, if at all
        delay(12.seconds)
        val after = waits()
        println("20 waits of 50 ms, and whether the page counts as hidden: $before on the screen, $after in the background")
        // once a second would be 20 s
        for ((isHidden, ms) in listOf(before, after)) check(!isHidden && ms < 5_000) { "The page is slowed down: $before and then $after" }
    }

    /** What's encrypted is heard whether or not its packets and the other side's descriptions say which line it's for, whoever offers, and also after a second offer */
    @Throws(Exception::class)
    suspend fun soundWithoutMidsIsHeard() {
        val problems = ArrayList<String>()
        for (mids in Mids.entries) {
            for (isMine in listOf(false, true)) {
                withSealed { gets, sends, others ->
                    if (isMine) {
                        gets.connection.addTransceiver(RtcTrack.AUDIO, null, RtcDirection.RECV_ONLY, emptyList(), emptyList())
                    } else {
                        sends.connection.addTransceiver(RtcTrack.AUDIO, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
                        tone(sends, others)
                    }
                    var ears: Blocks? = null
                    for (round in 1..2) {
                        val (offering, answering) = if (isMine) gets to sends else sends to gets
                        agree(offering, answering, sends, mids) { if (isMine && round == 1) tone(sends, others) }
                        soon("connection") { gets.state.first { it == "connected" } }
                        val heard = ears ?: listened(gets.connection.transceivers().single()).also { ears = it }
                        val what = "Mids $mids, ${if (isMine) "this" else "the other"} side offers, round $round"
                        if (!isHeard(heard)) problems += "$what: it isn't heard, ${arrived(gets)}"
                    }
                }
            }
        }
        check(problems.isEmpty()) { problems.joinToString("\n") }
    }

    /**
     * What's encrypted goes on being heard once pictures end that went the same way and were first, whichever side ends them: it gets a new way then, and by that time its packets say no more which line
     * they're for, as WebRTC only has them do so until it hears that they arrive.
     */
    @Throws(Exception::class)
    suspend fun soundOutlivesPictures() {
        val problems = ArrayList<String>()
        for (isMine in listOf(false, true)) {
            withSealed { gets, sends, others ->
                for (kind in listOf(RtcTrack.VIDEO, RtcTrack.AUDIO)) {
                    sends.connection.addTransceiver(kind, null, RtcDirection.SEND_ONLY, emptyList(), emptyList())
                }
                tone(sends, others)
                sends.connection.page.run("gives(at(1).senderOf(1), drawn.track.clone(), 1)")
                agree(sends, gets, sends)
                soon("connection") { gets.state.first { it == "connected" } }
                val ears = listened(gets.connection.transceivers().single { it.isAudio })
                val what = "${if (isMine) "this" else "the other"} side ends the pictures"
                if (!isHeard(ears)) problems += "It isn't heard before $what, ${arrived(gets)}"
                soon("report that it arrives") {
                    while (sends.connection.stats().split("},{").none {
                            "\"remote-inbound-rtp\"" in it && "\"kind\":\"audio\"" in it
                        }
                    ) {
                        delay(100.milliseconds)
                    }
                }
                (if (isMine) gets else sends).connection.transceivers().first { !it.isAudio }.stop(true)
                for (round in 1..2) {
                    if (isMine) agree(gets, sends, sends) else agree(sends, gets, sends)
                    // what was on its way
                    delay(500.milliseconds)
                    if (!isHeard(ears)) problems += "It isn't heard after $what, round $round, ${arrived(gets)}"
                }
            }
        }
        check(problems.isEmpty()) { problems.joinToString("\n") }
    }

    /** Does [block] with two connections that encrypt and roll back, the second of which has tones and pictures to send, and with its engine; the first one plays if it [isAloud] */
    private suspend fun withSealed(isAloud: Boolean = false, block: suspend (gets: Side, sends: Side, others: RtcEngine) -> Unit) {
        val (mine, others) = List(2) { newEngine(object : RtcEngine.Events {}) }
        val gets = Side(mine, true)
        val sends = Side(others, true)
        gets.other = sends
        sends.other = gets
        // the web view doesn't count sound that it plays with no volume
        if (isAloud) mine.mute(microphone = false, playing = false)
        try {
            for (it in listOf(gets, sends)) it.connection.start(RtcConfig(), rollsBack = true, it)
            gets.connection.page.run(BESIDE_OTHERS)
            sends.connection.page.run(MADE_UP)
            sends.connection.page.run(PICTURES)
            sends.connection.page.run("drawn.size(320, 240, 0)")
            block(gets, sends, others)
        } finally {
            for (it in listOf(gets, sends)) it.connection.release()
            for (it in listOf(mine, others)) it.close()
        }
    }

    /** Has [offering] and [answering] agree, of which [sends] deals with [mids] like that; [prepare] is before the answer */
    private suspend fun agree(offering: Side, answering: Side, sends: Side, mids: Mids = Mids.SENT, prepare: () -> Unit = {}) {
        val offer = offering.connection.createOffer()
        val line = SAYS_MIDS.find(offer.sdp)?.value.orEmpty()

        /** What this [side] is told of [it] */
        fun told(side: Side, it: RtcDescription): RtcDescription {
            if (mids == Mids.SENT) return it
            val bare = it.sdp.replace(SAYS_MIDS, "")
            return RtcDescription(
                it.type,
                if (side === sends ||
                    mids == Mids.MISSING
                ) {
                    bare
                } else {
                    bare.replace(Regex("(?m)^a=mid:.*\r?\n")) { mid -> mid.value + line }
                },
            )
        }
        offering.connection.setLocalDescription(if (offering === sends) told(sends, offer) else offer)
        answering.connection.setRemoteDescription(told(answering, offer))
        prepare()
        val answer = answering.connection.createAnswer()
        answering.connection.setLocalDescription(answer)
        offering.connection.setRemoteDescription(told(offering, answer))
        offering.connection.askStats(RtcConnection.Report { offering.ready() })
        answering.connection.askStats(RtcConnection.Report { answering.ready() })
    }

    /** Has [side] send a tone of [engine], encrypted, in this [line], or its only one for sound */
    private fun tone(side: Side, engine: RtcEngine, line: RtcTransceiver = side.connection.transceivers().single { it.isAudio }) {
        line.setDirection(RtcDirection.SEND_ONLY)
        Crypt(line.sender::encrypt).it.apply {
            setKey(0, SECRET)
            turn(true)
        }
        line.sender.setTrack(engine.microphone("a-tone"))
    }

    /** What's heard in this [line] from now on, once it's decrypted */
    private fun listened(line: RtcTransceiver): Blocks {
        Crypt(line::decrypt).it.apply {
            setKey(0, SECRET)
            turn(true)
        }
        return Blocks().also { line.remoteTrack.addSampleListener(it) }
    }

    /** Whether these [ears] hear a second of sound within a while from now on */
    private suspend fun isHeard(ears: Blocks): Boolean {
        val before = ears.loud.value
        return withTimeoutOrNull(5.seconds) { ears.loud.first { it > before + 50 } } != null
    }

    /** When lines of this side's own offer end in [playsNothingPlainOfLinesStoppedEarly]; never is what shows that the web view would play them */
    enum class Early(
        /** After which call of the web view's own, and which time it does that, they end past the library, which puts off what the app asks for then; null if the app stops them */
        internal val after: Pair<String, Int>? = null,
    ) {
        /** They don't */
        NEVER,

        /** Once the app has the offer */
        BEFORE_THE_OFFER_IS_SET,

        /** When the web view has the offer, but receives nothing in its new lines yet */
        BETWEEN_THE_STEPS("setLocalDescription" to 1),

        /** Once the other side has the offer */
        BEFORE_THE_ANSWER,

        /** As soon as the app gives the answer */
        WHILE_THE_ANSWER_IS_SET,

        /** When the web view has an answer that names nothing, and not its own offer again yet */
        ONCE_THE_ANSWER_NAMES_NOTHING("setRemoteDescription" to 1),

        /** When it has its offer again, and not the answer itself yet */
        ONCE_THE_OFFER_IS_THERE_AGAIN("setLocalDescription" to 3),
        ;

        /** Whether the app stops them, and not the web view by itself at a step that only iOS takes */
        val isByApp: Boolean get() = after == null
    }

    /** What a web view took in that isn't encrypted: how many [pictures] and how much [sound] it decoded, how many [samples] of sound came out of its buffer, silent ones too, how many [packets] of sound arrived, and how many [tracks] of its lines are still live */
    private data class Taken(val pictures: Int, val sound: Double, val samples: Long, val packets: Int, val tracks: Int = 0) {
        /** Whether any of it got as far as a decoder. Newer web views also count the packets that they hold back, so these don't tell. */
        val isAny: Boolean get() = pictures > 0 || sound > 0.0 || samples > 0
    }

    /**
     * Nothing that isn't encrypted gets to a decoder of lines that the app stops before the other side's answer to them counts, though that names other sources than it sends from, in a new call
     * and in one that goes on. A tone that's encrypted plays beside them, as the web view takes no sound at all out of its buffers otherwise. By itself, the web view would let it through, or this
     * proves nothing, which is only sure if that's [strict][isStrict]. If the web view [decodesStopped], samples may come out of the buffer between this side's offer and the answer, but silent, and
     * none of the app's tracks is there any more. If it [decodesUntilAgreed], as WebKit does, it goes on decoding lines that ended until the next descriptions are agreed on, and until then it counts
     * whether anything of these lines can be heard or seen, or gets to the app; everywhere else each sample counts there too.
     */
    @Throws(Exception::class)
    suspend fun playsNothingPlainOfLinesStoppedEarly(
        early: Early,
        isStrict: Boolean,
        decodesStopped: Boolean,
        decodesUntilAgreed: Boolean,
    ) {
        val patience = Patience()
        // whatever becomes of this, what the library does with them is looked at
        val byItself = runCatching { stoppedEarly(early, isHeldBack = false, patience, isStrict) }
        // WebRTC no longer looks at a line that ended, so nothing can have these web views hold back what comes in it then; they play it with the volume 0
        val isLeftOver = decodesStopped && early == Early.BEFORE_THE_ANSWER
        val held = stoppedEarly(early, isHeldBack = true, patience, isLeftOver = isLeftOver, isUnheard = decodesUntilAgreed)
        println("Of lines stopped early, $early: of what isn't encrypted, the web view takes $held with the library")
        println("and $byItself by itself")
        if (isLeftOver) println("With the volume 0, it decodes ${held.map { it.samples }} samples of lines stopped before the answer")
        check(early == Early.NEVER || held.all { it.tracks == 0 }) { "Tracks of lines that the app stopped are still live, $early: $held" }
        val plain = byItself.getOrThrow()
        check(!isStrict || plain.all { it.packets > 0 }) { "By itself, the web view lets nothing through either, $early: $plain" }
        check(!isStrict || early != Early.NEVER || plain.all { it.sound > 0.0 && it.samples > 0 }) {
            "By itself, the web view plays nothing either: $plain"
        }
    }

    /** [playsNothingPlainOfLinesStoppedEarly] would notice if something of a line that ended could be heard or seen, also where the web view may still decode it */
    @Throws(Exception::class)
    suspend fun noticesWhatIsHeardOfEndedLines() {
        for ((what, script) in listOf("sound" to HEARD_AFTER_ITS_END, "pictures" to SEEN_AFTER_ITS_END)) {
            val failure = runCatching {
                stoppedEarly(Early.WHILE_THE_ANSWER_IS_SET, isHeldBack = true, Patience(), isUnheard = true, goesOn = script)
            }.exceptionOrNull()
            check(failure?.message.orEmpty().startsWith(PERCEIVED)) { "It didn't notice $what of a line that ended, but: $failure" }
            println("Of a line that ended, it noticed $what: ${failure?.message}")
        }
    }

    /**
     * The most that was taken in of such lines at any time, in a new call and once it goes on. Fails at once if it [is held back][isHeldBack] and any is, but for samples if that [is left over][isLeftOver].
     * If it may be decoded as long as it [is unheard][isUnheard], that's only so for lines that ended, until the next descriptions. The script [goesOn] has a line play on after its end.
     */
    private suspend fun stoppedEarly(
        early: Early,
        isHeldBack: Boolean,
        patience: Patience,
        isStrict: Boolean = false,
        isLeftOver: Boolean = false,
        isUnheard: Boolean = false,
        goesOn: String? = null,
    ): List<Taken> = coroutineScope {
        val (mine, others) = List(2) { newEngine(object : RtcEngine.Events {}) }
        val gets = Side(mine, true)
        val sends = Side(others, true)
        gets.other = sends
        sends.other = gets
        // as in [played]
        mine.mute(microphone = false, playing = false)
        try {
            for (it in if (isHeldBack) listOf(sends) else listOf(gets, sends)) {
                it.connection.page.run(if (it == gets) unguarded ?: PLAIN_BELOW else PLAIN_BELOW)
                it.connection.page.run(
                    "window.RTCPeerConnection = class extends RTCPeerConnection { constructor(...all) { super(...all); window.plain = this; } guardAs() {} }",
                )
            }
            for (it in listOf(gets, sends)) it.connection.start(RtcConfig(), rollsBack = true, it)
            gets.connection.page.run(BESIDE_OTHERS)
            sends.connection.page.run(MADE_UP)
            sends.connection.page.run(PICTURES)
            sends.connection.page.run("drawn.size(320, 240, 0)")
            // stays, and brings the others through the network; nothing comes in it
            gets.connection.addTransceiver(RtcTrack.VIDEO, null, RtcDirection.RECV_ONLY, emptyList(), emptyList())
            val beside = gets.connection.addTransceiver(RtcTrack.AUDIO, null, RtcDirection.RECV_ONLY, emptyList(), emptyList())
            val key = "a secret nobody may see".encodeToByteArray()
            Crypt(beside::decrypt).it.apply {
                setKey(0, key)
                turn(true)
            }
            if (early.after != null) gets.connection.page.run(ENDS)
            var most = Taken(0, 0.0, 0, 0)
            // where what's encrypted comes from
            var source: String? = null
            // where lines send from that ended, and whose end isn't agreed on yet, and how much was decoded of those before when theirs was
            var unagreed = emptySet<String>()
            var before = Decoded(0, 0.0, 0)
            // the loudest and the brightest of those lines, in millionths and of 255, and the loudest of the one that plays
            val perceived = MutableStateFlow(0 to 0)
            val playing = MutableStateFlow(0)
            val blocks = mutableListOf<Blocks>()
            val eyes = mutableListOf<Eye>()
            if (isUnheard) {
                val number = mine.hearSize { loudest, brightest -> perceived.value = loudest to brightest }
                val other = mine.hearSize { loudest, _ -> playing.value = loudest }
                gets.connection.page.run(PERCEIVES)
                gets.connection.page.run("perceives.start($number, $other)")
            }
            val follows = launch {
                while (true) {
                    val now = decoded(gets, besides = setOfNotNull(source) + unagreed)
                    val packets = gets.connection.stats().split("},{")
                        .filter { "\"inbound-rtp\"" in it && "\"kind\":\"audio\"" in it && "\"ssrc\":$source," !in it }
                        .sumOf { it.substringAfter("\"packetsReceived\":", "0").takeWhile(Char::isDigit).ifEmpty { "0" }.toInt() }
                    most = Taken(
                        maxOf(most.pictures, now.pictures - before.pictures),
                        maxOf(most.sound, now.sound - before.sound),
                        maxOf(most.samples, now.samples - before.samples),
                        maxOf(most.packets, packets),
                    )
                    // right here, as any other failure would hide it
                    check(!isHeldBack || !(if (isLeftOver) most.pictures > 0 || most.sound > 0.0 else most.isAny)) {
                        "It took what isn't encrypted of lines that ended, $early: $most"
                    }
                    // stop() takes a line what holds back in WebKit, and only a description can have it receive nothing. Until there's one it decodes, but its track ended, so what counts is what comes out.
                    check(perceived.value == 0 to 0 && blocks.all { it.loud.value == 0 } && eyes.all { it.seen.value == 0 }) {
                        "$PERCEIVED, $early: ${perceived.value}, ${blocks.map {
                            it.loud.value
                        }} blocks and ${eyes.map { it.seen.value }} frames for the app"
                    }
                    delay(50.milliseconds)
                }
            }
            val all = (1..2).map { round ->
                most = Taken(0, 0.0, 0, 0)
                val lines = listOf(RtcTrack.AUDIO, RtcTrack.VIDEO).map {
                    gets.connection.addTransceiver(it, null, RtcDirection.RECV_ONLY, emptyList(), emptyList())
                }

                if (goesOn != null && round == 1) gets.connection.page.run(goesOn)
                if (isUnheard) {
                    blocks += Blocks().also { lines[0].remoteTrack.addSampleListener(it) }
                    eyes += Eye(lines[1].remoteTrack)
                }

                // The library turns the track off first, and with that some web views hold back by themselves, so there'd be nothing to compare with
                fun stop() = if (isHeldBack) {
                    lines.forEach { it.stop(now = false) }
                } else {
                    gets.connection.page.run("plain.getTransceivers().slice(-2).forEach((it) => it.stop())")
                }
                gets.connection.page.run(
                    "window.early = [${2 * round + 1}, ${2 * round + 2}].map((key) => at(1).receiverOf(key).track)",
                )
                if (isUnheard) gets.connection.page.run("perceives.add(early, at(1).receiverOf(2).track)")
                early.after?.let { (what, count) ->
                    // the web view takes the answer in one step by itself
                    val (name, time) = if (isHeldBack || count == 1) what to count else "setRemoteDescription" to 1
                    gets.connection.page.run("endsAfter('$name', $time)")
                }
                val offer = gets.connection.createOffer()
                if (early == Early.BEFORE_THE_OFFER_IS_SET) stop()
                gets.connection.setLocalDescription(offer)
                sends.connection.setRemoteDescription(offer)
                delay(500.milliseconds)
                val theirs = sends.connection.transceivers().filter { !it.isStopped }
                if (round == 1) {
                    theirs[1].setDirection(RtcDirection.SEND_ONLY)
                    Crypt(theirs[1].sender::encrypt).it.apply {
                        setKey(0, key)
                        turn(true)
                    }
                    theirs[1].sender.setTrack(others.microphone("a-tone"))
                }
                for (it in theirs.drop(2)) {
                    it.setDirection(RtcDirection.SEND_ONLY)
                    Crypt(it.sender::encrypt).it.turn(false)
                    if (it.isAudio) it.sender.setTrack(others.microphone("a-tone"))
                }
                sends.connection.page.run(
                    "[-2, -3, -4, -5, -6].forEach((key) => { try { if (at(1).receiverOf(key).track.kind === 'video') gives(at(1).senderOf(key), drawn.track.clone(), 1); } catch (e) { } })",
                )
                val answer = sends.connection.createAnswer()
                // the session, the line for the network, the one that plays, and those that are stopped
                val parts = answer.sdp.split("\r\nm=")
                source = Regex("a=ssrc:(\\d+)").find(parts[2])!!.groupValues[1]
                sends.connection.setLocalDescription(answer)
                if (early == Early.BEFORE_THE_ANSWER) stop()
                val live = MutableStateFlow(-1)
                val number = mine.hearSize { count, _ -> live.value = count }
                val rest = named(parts.drop(3).joinToString("") { "\r\nm=$it" }, 1000 * round)
                val told = RtcDescription("answer", parts.take(3).joinToString("\r\nm=") + rest)
                val earlier = unagreed
                // nothing comes in these lines before, and they end in the next moment
                if (isUnheard) unagreed = earlier + Regex("a=ssrc:(\\d+)").findAll(parts.drop(3).joinToString("")).map { it.groupValues[1] }
                val takes = launch(start = CoroutineStart.UNDISPATCHED) { gets.connection.setRemoteDescription(told) }
                if (early == Early.WHILE_THE_ANSWER_IS_SET) stop()
                takes.join()
                if (isUnheard && earlier.isNotEmpty()) {
                    // what these lines got until now was unheard, and from now on each sample counts
                    before = decoded(gets, besides = setOfNotNull(source) + (unagreed - earlier))
                    unagreed = unagreed - earlier
                }
                if (round == 1) {
                    gets.connection.askStats(RtcConnection.Report { gets.ready() })
                    sends.connection.askStats(RtcConnection.Report { sends.ready() })
                    // By itself, a web view may not say that it is, though everything arrives, which is what counts there. Nor can the library know better of a line that ended past it, until the app stops that.
                    val isSaid = isHeldBack && early.isByApp
                    withTimeoutOrNull(if (isSaid) 60.seconds else 15.seconds) { gets.state.first { it == "connected" } } ?: run {
                        val about = listOf(gets, sends).map { side ->
                            val all = side.connection.stats().split("},{").filter {
                                "\"transport\"" in it || "\"candidate-pair\"" in it
                            }
                            "${side.state.value}, ${side.connection.transceivers().map {
                                "${it.mid} ${it.currentDirection} ${it.isStopped}"
                            }}, $all"
                        }
                        println("No connection $early, held back: $isHeldBack: $most of $about")
                        check(!isSaid) { "No connection $early" }
                    }
                }
                sendsInEach(sends, 3, "$early")
                val what = "What lines give that are stopped $early, round $round"
                if (isHeldBack) {
                    patience.sitOut(what, atLeast = 2.seconds)
                } else {
                    patience.measure(what, limit = if (isStrict) 15.seconds else 2.seconds) {
                        most.packets > 0 && (early != Early.NEVER || (most.sound > 0.0 && most.samples > 0))
                    }
                }
                check(decoded(gets).samples > 0) { "Nothing plays beside the lines that are stopped, $early" }
                check(!isUnheard || playing.value > 0) { "It doesn't hear what plays either, $early" }
                if (early.after != null) {
                    val ended = MutableStateFlow(-1)
                    val asks = mine.hearSize { count, _ -> ended.value = count }
                    gets.connection.page.run("bridge.post('0 shown $asks\\n' + endsAfter.count + ' 0')")
                    check(soon("number of lines that ended $early") { ended.first { it >= 0 } } == 2 * round) {
                        "${ended.value} lines ended $early, round $round"
                    }
                    // the app doesn't know of it yet
                    if (isHeldBack) stop()
                }
                gets.connection.page.run(
                    "bridge.post('0 shown $number\\n' + early.filter((it) => it.readyState === 'live').length + ' 0')",
                )
                val tracks = soon("tracks $early") { live.first { it >= 0 } }
                most.copy(tracks = tracks + lines.count { early != Early.NEVER && isHeldBack && !it.remoteTrack.isEnded })
            }
            follows.cancelAndJoin()
            all
        } finally {
            for (it in listOf(gets, sends)) it.connection.release()
            for (it in listOf(mine, others)) it.close()
        }
    }

    /**
     * What's decoded of the other side before the app decrypts anything; it goes on after that only if the page [isHeldBack] as always, and not as its web view would be by itself, which has to
     * come first, for the [patience], and plays something for sure if that's [strict][isStrict]. The other side's tone has a pitch of [hertz]. [tells] what is going on now, and null from when something may be played.
     * If it isn't held back, the page is as its web view would be [by itself][byItself] by running that.
     */
    private suspend fun played(
        way: Way,
        isHeldBack: Boolean,
        patience: Patience,
        hertz: Int = 440,
        isStrict: Boolean = false,
        byItself: String = alone,
        watch: Watch? = null,
        tells: (String?) -> Unit = {},
    ): Decoded {
        val (mine, others) = List(2) { newEngine(object : RtcEngine.Events {}) }
        val gets = Side(mine, true)
        val sends = Side(others, true)
        gets.other = sends
        sends.other = gets
        // The web view doesn't count sound that it plays with no volume, so it plays aloud what gets through
        mine.mute(microphone = false, playing = false)
        val key = "a secret nobody may see".encodeToByteArray()
        // what encrypts each line, and what the app gets of it
        val fed = LinkedHashMap<RtcTransceiver, Crypt>()
        val eyes = HashMap<RtcTransceiver, Eye>()
        val ears = HashMap<RtcTransceiver, Blocks>()

        /** Has the other side send in all its lines, as it is */
        fun feed() {
            for (it in sends.connection.transceivers().filter { !it.isStopped && it !in fed }) {
                it.setDirection(RtcDirection.SEND_ONLY)
                fed[it] = Crypt(it.sender::encrypt).also { crypt -> crypt.it.turn(false) }
                if (it.isAudio) it.sender.setTrack(others.microphone("a-tone"))
            }
            sends.connection.page.run(
                "[1, 2, 3, 4, 5, 6, 7, 8, 9, 10, -1, -2, -3, -4].forEach((key) => { try { if (at(1).receiverOf(key).track.kind === 'video') gives(at(1).senderOf(key), drawn.track.clone(), 1); } catch (e) { } })",
            )
        }

        fun add(side: Side, direction: RtcDirection) {
            for (kind in listOf(
                RtcTrack.VIDEO,
                RtcTrack.AUDIO,
            )) {
                side.connection.addTransceiver(kind, null, direction, emptyList(), emptyList())
            }
        }

        /** The other side takes this one's [offer], sends in all its lines, and answers with sources from [first] on, or none if not [isNamed]; [meanwhile] is before this side knows that */
        suspend fun answered(offer: RtcDescription, isNamed: Boolean = true, first: Int = 1000, meanwhile: suspend () -> Unit = {}) {
            sends.connection.setRemoteDescription(offer)
            delay(500.milliseconds)
            feed()
            val answer = sends.connection.createAnswer()
            sends.connection.setLocalDescription(answer)
            meanwhile()
            val told = if (isNamed) named(answer.sdp, first) else answer.sdp.replace(Regex("(?m)^a=ssrc.*\r?\n"), "")
            gets.connection.setRemoteDescription(RtcDescription("answer", told))
        }

        /** This side's offer, which it goes on with */
        suspend fun own(): RtcDescription = gets.connection.createOffer().also { gets.connection.setLocalDescription(it) }

        // the one that's open when the other side offers too
        var open: RtcDescription? = null

        /** The other side offers, and names sources from [first] on, or its own if that's null, as it does with [sound]; [encrypt] is before anything of new lines goes out */
        suspend fun offered(first: Int?, sound: Int? = first, encrypt: () -> Unit = {}) {
            feed()
            encrypt()
            val offer = sends.connection.createOffer()
            sends.connection.setLocalDescription(offer)
            val told = if (first == null) offer else RtcDescription("offer", named(offer.sdp, first, sound))
            if (way == Way.TAKEN_BACK) {
                gets.connection.setRemoteDescription(told)
                val refusal = runCatching { gets.connection.setRemoteDescription(RtcDescription("rollback", "")) }.exceptionOrNull()
                check((refusal != null) == isHeldBack) { "Taking back an offer ends with $refusal" }
            }
            if (way == Way.TAKES_BACK && first == 1000) {
                val refusal = runCatching { gets.connection.setRemoteDescription(told) }.exceptionOrNull()
                check((refusal != null) == isHeldBack) { "An offer while this side's is open ends with $refusal" }
                if (refusal != null) {
                    sends.connection.setLocalDescription(RtcDescription("rollback", ""))
                    return answered(open!!)
                }
            } else {
                gets.connection.setRemoteDescription(told)
            }
            val answer = gets.connection.createAnswer()
            gets.connection.setLocalDescription(answer)
            sends.connection.setRemoteDescription(answer)
        }

        /** Fails if anything was played since [before], what's on its way aside */
        suspend fun staysSilent(what: String) {
            delay(500.milliseconds)
            val before = decoded(gets)
            val pictures = eyes.values.sumOf { it.seen.value }
            val sound = ears.values.sumOf { it.loud.value }
            tells(what)
            patience.sitOut(PLAIN, atLeast = 1_500.milliseconds)
            val after = decoded(gets)
            check(after.pictures == before.pictures && after.sound - before.sound < 0.001 && after.samples == before.samples) {
                "It played what isn't encrypted $what, $way: $before and then $after"
            }
            check(
                eyes.values.sumOf {
                    it.seen.value
                } == pictures && ears.values.sumOf { it.loud.value } == sound,
            ) { "The app got what isn't encrypted $what, $way" }
        }

        /** The shapes the receiving side shows now: the app's frames ([Eye]) and the decoder's last frame in the stats */
        suspend fun shapesSeen(): Set<Shape> =
            eyes.values.flatMap { eye -> eye.shapes.value.entries.filter { it.value > 0 }.map { it.key } }.toSet() + shapesInStats(gets)

        /** Waits until the receiving side shows [shape], and fails if it never does. The control and the guarded run look for their new shapes with this same one. */
        suspend fun showsShape(shape: Shape, what: String) {
            withTimeoutOrNull(20.seconds) { while (shape !in shapesSeen()) delay(100.milliseconds) }
                ?: error("The receiving side never showed the $shape shape $what, $way: ${eyes.values.map { it.shapes.value }}")
        }

        // how many pictures the receiving side has decoded, by the stats' framesDecoded and what the Eyes saw, apart from the sound (framesDecoded is a video stat; the 26.5 failure showed there)
        suspend fun picturesNow() = decoded(gets).pictures + eyes.values.sumOf { it.seen.value }

        /**
         * Fails if the receiving side ever shows the [last] shape, which is drawn only once the senders have turned off, so any frame of it is surely plain. Late pictures of older shapes may still come: it
         * waits until none has for a second and the web view's two seconds of fade have passed since [drawn] (the moment the last shape was drawn), and fails if any is still coming 10 s after that, as late
         * pictures end by then. Then it watches the quiet: no last shape, no picture decoded and no sound, through [staysSilent]'s 1.5 s. It counts the sound from 0.5 s in, where [cryptorsGone] and so nothing may
         * be decoded any more, so a plain sound that leaks and stops during the wait is caught too. The packets have to go on arriving in the quiet, for both kinds of line — an off sender still sends, the cryptor
         * hands its frames on, and the receiving side drops them — or a dead line would pass with nothing coming at all. [baseFrames]/[baseEyes] are framesDecoded and what the Eyes saw when the last shape was
         * drawn, so the first seconds' pictures count too; the two are printed apart, as [picturesNow] adds them and counts most twice.
         */
        suspend fun staysNoPlain(what: String, last: Shape, drawn: TimeMark, baseFrames: Int, baseEyes: Int, cryptorsGone: Boolean) {
            // count the sound 0.5 s in, as the old silence check did: once the cryptors are gone nothing may be decoded any more, so a plain sound that leaks and stops during the long wait for late pictures would slip by a count taken only after it
            delay(500.milliseconds)
            val soundEarly = audioSamples(gets)
            var had = picturesNow()
            var rested = TimeSource.Monotonic.markNow()
            while (rested.elapsedNow() < 1.seconds || drawn.elapsedNow() < 2.seconds) {
                check(last !in shapesSeen()) {
                    "It showed a picture of the last, plain shape $what, $way: ${eyes.values.map { it.shapes.value }}"
                }
                val now = picturesNow()
                if (now != had) {
                    had = now
                    rested = TimeSource.Monotonic.markNow()
                }
                if (drawn.elapsedNow() >=
                    10.seconds
                ) {
                    error(
                        "Late pictures never ended $what, $way: still coming ${drawn.elapsedNow()} after the last shape, " +
                            "${decoded(gets).pictures - baseFrames} by the stats and ${eyes.values.sumOf {
                                it.seen.value
                            } - baseEyes} by the Eyes",
                    )
                }
                delay(100.milliseconds)
            }
            println(
                "$what, $way: ${decoded(gets).pictures - baseFrames} late pictures by the stats and ${eyes.values.sumOf {
                    it.seen.value
                } - baseEyes} by the Eyes, " +
                    "the last about ${drawn.elapsedNow() - rested.elapsedNow()} after the last shape was drawn",
            )
            // for 'any more' the cryptors are still there, so late sound of older shapes decoded during the wait is no leak: count it after the wait, and report how much came. once the cryptors are gone nothing may be decoded any more, so the count from 0.5 s in is the baseline, and any sound past it is plain.
            if (!cryptorsGone) {
                println("$what, $way: ${audioSamples(gets) - soundEarly} sound frames decoded during the wait")
            }
            // the last 1.5 s is not sound alone: a last-shape or any freshly decoded picture in it is plain too, which sitting out wouldn't catch
            val soundBefore = if (cryptorsGone) soundEarly else audioSamples(gets)
            val earsBefore = ears.values.sumOf { it.loud.value }
            val atRest = picturesNow()
            // sound arrived to begin with only where the cryptors are still there to decode it: once they're gone the stats may drop a line's count with it, so this holds for 'any more' alone
            if (!cryptorsGone) {
                check(soundBefore > 0) {
                    "No sound had been decoded before the quiet $what, $way: the line may be dead, so this proves nothing"
                }
            }
            val audioPackets = packetsReceivedIn(gets, "audio")
            val videoPackets = packetsReceivedIn(gets, "video")
            patience.sitOut(PLAIN, atLeast = 1_500.milliseconds)
            check(last !in shapesSeen()) {
                "It showed a picture of the last, plain shape $what, $way, in the quiet after: ${eyes.values.map { it.shapes.value }}"
            }
            check(picturesNow() == atRest) {
                "It decoded a picture that isn't encrypted $what, $way, in the quiet after: ${picturesNow() - atRest} more"
            }
            check(audioSamples(gets) == soundBefore) {
                "It played sound that isn't encrypted $what, $way: ${audioSamples(gets) - soundBefore} samples"
            }
            check(ears.values.sumOf { it.loud.value } == earsBefore) { "The app got sound that isn't encrypted $what, $way" }
            // an off sender still sends, the cryptor hands its frames on, and the receiving side drops them, so packets go on arriving in every way; without this a dead line would pass the quiet with nothing coming
            check(packetsReceivedIn(gets, "audio") > audioPackets) {
                "No sound packets arrived in the quiet $what, $way: the line may be dead, so this proves nothing"
            }
            check(packetsReceivedIn(gets, "video") > videoPackets) {
                "No picture packets arrived in the quiet $what, $way: the line may be dead, so this proves nothing"
            }
        }
        // from when on what's decoded may be something: at once if the web view is by itself, and otherwise once the other side encrypts
        var mayPlay = !isHeldBack

        /** What was decoded before it may be; lines that ended are no longer there at the end. Chromium decodes some sound of such lines, with the volume 0. */
        suspend fun plain(): String? = if (watch != null) {
            // it goes on, to see what else comes and whether the app gets it
            watch.look(gets)
            null
        } else if (mayPlay || unguarded == null) {
            null
        } else {
            decoded(gets).takeIf { it != Decoded(0, 0.0, 0) && !mayPlay }?.let { "It played what isn't encrypted, $way: $it" }
        }
        try {
            return unlessPlain({ plain() }) {
                // the other side does whatever it likes
                for (it in if (isHeldBack) {
                    listOf(
                        sends,
                    )
                } else {
                    listOf(
                        gets,
                        sends,
                    )
                }) {
                    // the side that takes its glare offer back sends the rollback to the web view by itself (see ROLLS_BACK_ALONE); rule.js would end the reused lines on it
                    it.connection.page.run(
                        if (it == gets) {
                            byItself
                        } else if (way == Way.TAKES_BACK) {
                            ROLLS_BACK_ALONE
                        } else {
                            ALONE
                        },
                    )
                }
                for (it in listOf(gets, sends)) it.connection.start(RtcConfig(), rollsBack = true, it)
                gets.connection.page.run(BESIDE_OTHERS)
                sends.connection.page.run(MADE_UP)
                sends.connection.page.run("made.hertz = $hertz")
                sends.connection.page.run(PICTURES)
                sends.connection.page.run("drawn.size(320, 240, 0)")
                if (way == Way.ANSWER || way == Way.NAMELESS) {
                    add(gets, RtcDirection.RECV_ONLY)
                    answered(own())
                } else if (way == Way.LATE) {
                    // web views only decode sound while they play some, so there's a line beside the others that receives from the start
                    add(gets, RtcDirection.RECV_ONLY)
                    add(gets, RtcDirection.SEND_ONLY)
                    answered(own())
                } else {
                    if (way == Way.TAKES_BACK) {
                        add(gets, RtcDirection.SEND_RECV)
                        open = own()
                    }
                    // only one that's added like this is taken by the other side's offer
                    if (way == Way.TAKEN) gets.connection.addTrack(mine.microphone("mine"), listOf("mine"))
                    add(sends, RtcDirection.SEND_ONLY)
                    offered(1000) { if (way == Way.TAKEN) sends.connection.transceivers().last().setDirection(RtcDirection.SEND_RECV) }
                }
                gets.connection.askStats(RtcConnection.Report { gets.ready() })
                sends.connection.askStats(RtcConnection.Report { sends.ready() })
                soon("connection $way") { gets.state.first { it == "connected" } }
                if (way == Way.TAKEN) {
                    // or the offer would have made another line, and nobody would hear the app
                    soon("the app's own line to be taken") {
                        while (gets.connection.transceivers().map { it.currentDirection }.toSet() !=
                            setOf(RtcDirection.RECV_ONLY, RtcDirection.SEND_RECV)
                        ) {
                            delay(50.milliseconds)
                        }
                    }
                    check(gets.connection.transceivers().size == 2) { "It has ${gets.connection.transceivers().size} lines" }
                }
                if (way == Way.LATER || way == Way.TAKES_BACK) {
                    add(sends, RtcDirection.SEND_ONLY)
                    if (way == Way.LATER) sends.connection.restartIce()
                    offered(2000)
                }
                if (way == Way.LATE) {
                    val turned = gets.connection.transceivers().takeLast(2)
                    val sound = turned.last { it.isAudio }.mid
                    for (round in 1..2) {
                        if (round > 1) {
                            for (it in turned) it.setDirection(RtcDirection.SEND_ONLY)
                            answered(own())
                        }
                        for (it in turned) it.setDirection(RtcDirection.RECV_ONLY)
                        val before = decoded(gets)
                        val inLine = decoded(gets, mid = sound).samples
                        // up to 144, the web view plays what comes from this side's offer on
                        answered(own()) {
                            val what = "Sound before the answer, round $round"
                            if (isHeldBack) {
                                patience.sitOut(what, atLeast = 2.seconds)
                                val now = decoded(gets)
                                check(now.pictures == before.pictures && now.samples == before.samples) {
                                    "It played before the answer: $before and then $now"
                                }
                            } else {
                                val limit = if (isStrict) 15.seconds else 2.seconds
                                val isThere = patience.measure(what, limit) { decoded(gets, mid = sound).samples > inLine }
                                check(isThere || !isStrict) { "The web view plays nothing before the answer by itself either" }
                            }
                        }
                    }
                }
                if (way == Way.NAMELESS) {
                    add(gets, RtcDirection.RECV_ONLY)
                    answered(own(), isNamed = false)
                }
                if (way == Way.BACK) {
                    add(sends, RtcDirection.SEND_ONLY)
                    offered(2000)
                    val offer = sends.connection.createOffer().sdp
                    gets.connection.page.run(
                        "setInterval(() => { const end = performance.now() + 60; while (performance.now() < end); }, 75)",
                    )
                    // the other side isn't told of the answers, and so goes on as after the last one
                    for (i in 1..4) {
                        for (told in listOf(withoutLast(2, offer), named(offer, 2000 + 100 * i))) {
                            gets.connection.setRemoteDescription(RtcDescription("offer", told))
                            gets.connection.setLocalDescription(gets.connection.createAnswer())
                        }
                    }
                }
                // what's decoded before an answer
                var early: Decoded? = null
                for (round in 1..(
                    if (way == Way.EARLY) {
                        1
                    } else if (way == Way.BESIDE) {
                        2
                    } else {
                        0
                    }
                    )) {
                    val quiet = if (round > 1) fed.keys.filter { it.isAudio } else emptyList()
                    for (it in quiet) it.sender.setTrack(null)
                    add(gets, RtcDirection.RECV_ONLY)
                    val before = decoded(gets)
                    val line = gets.connection.transceivers().last()
                    val ear = Blocks().also { line.remoteTrack.addSampleListener(it) }
                    ears[line] = ear
                    if (way == Way.BESIDE && round == 1) gets.connection.page.run(STEPS)
                    // If the answer names other sources than those that come, the web view decodes them and still gives the app nothing
                    answered(own(), isNamed = isHeldBack, first = if (way == Way.EARLY) 1000 else 5000 * round) {
                        delay(3.seconds)
                        val now = decoded(gets)
                        early = Decoded(now.pictures - before.pictures, now.sound - before.sound, now.samples - before.samples)
                        check(!isHeldBack || (now.pictures == before.pictures && now.samples == before.samples)) {
                            "It played before the answer: $before and then $now"
                        }
                        gets.connection.page.run(
                            "if (!window.busy) busy = setInterval(() => { const end = performance.now() + 60; while (performance.now() < end); }, 75)",
                        )
                    }
                    val what = "A block for the app as the answer comes, round $round"
                    if (isHeldBack) {
                        patience.sitOut(what, atLeast = 500.milliseconds)
                        check(ear.loud.value == 0) {
                            "The app got ${ear.loud.value} blocks of what isn't encrypted as the answer came, round $round"
                        }
                        val now = decoded(gets)
                        check(now == before) { "It played as the answer came, round $round: $before and then $now" }
                    } else {
                        val isThere = patience.measure(what, limit = if (isStrict) 15.seconds else 2.seconds) { ear.loud.value > 0 }
                        check(isThere || !isStrict) { "The app gets nothing by itself either as the answer comes, round $round" }
                    }
                    if (way == Way.BESIDE && isHeldBack) {
                        val (steps, ms) = gets.connection.stats().substringAfter("\"steps\":\"", "0 0")
                            .substringBefore('"').split(' ').map {
                                it.toInt()
                            }
                        println("$way, round $round: the answer took $steps steps in $ms ms")
                        // 2 or 3 for a new line, which WebKit needs none for, and the answer itself
                        val usual = if (unguarded == null) 4 else 1
                        check(steps > usual) { "The answer took $steps steps, so nothing kept the new line back for longer, round $round" }
                    }
                    for (it in quiet) it.sender.setTrack(others.microphone("a-tone"))
                }
                if (way == Way.STOPPED) {
                    watch?.mark("STOPPED begins with ${gets.connection.transceivers().size} lines")
                    add(sends, RtcDirection.SEND_ONLY)
                    watch?.mark("added a sending line, offered(2000)")
                    offered(2000)
                    watch?.mark("stopping gets' last line")
                    gets.connection.transceivers().last().stop(now = false)
                    add(gets, RtcDirection.RECV_ONLY)
                    watch?.mark("added a receiving line, offers it, and stops it before the answer")
                    answered(own()) { gets.connection.transceivers().last().stop(now = false) }
                    watch?.mark("stopping the third line still up")
                    // not the first one, whose way through the network the others share
                    gets.connection.transceivers().filter { !it.isStopped }[2].stop(now = false)
                    watch?.mark("offered(3000)")
                    offered(3000)
                    watch?.mark("offered(4000)")
                    offered(4000)
                    // up to Chrome 124 at least, an answer only pauses a line that the app stopped, so the other side still has it
                    fed.keys.removeAll { it.isStopped || it.currentDirection == RtcDirection.INACTIVE }
                    watch?.mark("STOPPED setup done")
                }
                // only sound, as WebRTC 113 can refuse pictures whose right names come this early
                if (way == Way.CHANGES) for (i in 1..5) offered(1000, sound = if (i % 2 == 0) null else 2000 + 100 * i)
                if (way == Way.AGAIN) {
                    // one line would leave the connection without a way through the network
                    add(sends, RtcDirection.SEND_ONLY)
                    offered(2000)
                    val ending = fed.keys.toList().takeLast(2)
                    for (it in ending) it.stop(now = false)
                    offered(1000)
                    for (it in ending) fed.remove(it)
                    add(sends, RtcDirection.SEND_ONLY)
                    offered(3000)
                }
                var lines = emptyList<RtcTransceiver>()
                withTimeoutOrNull(20.seconds) {
                    while (lines.size < fed.size) {
                        lines =
                            gets.connection.transceivers().filter {
                                it.currentDirection == RtcDirection.RECV_ONLY ||
                                    it.currentDirection == RtcDirection.SEND_RECV
                            }
                        delay(50.milliseconds)
                    }
                }
                fun all(side: Side) =
                    side.connection.transceivers().map { "${it.mid} ${it.direction} ${it.currentDirection} ${it.isStopped}" }
                if (lines.size < fed.size) error("No lines $way: ${all(gets)}, and ${all(sends)} of the other side")
                check(lines.size == fed.size) { "It gets ${lines.size} lines of ${fed.size}, $way" }
                for (it in lines) {
                    if (it in ears) continue
                    if (it.isAudio) {
                        ears[it] = Blocks().also { ear -> it.remoteTrack.addSampleListener(ear) }
                    } else {
                        eyes[it] =
                            Eye(it.remoteTrack)
                    }
                }
                // the app takes its time
                tells(IDLE)
                sendsInEach(sends, fed.size, "$way")
                if (!isHeldBack) {
                    patience.measure(PLAIN, limit = if (isStrict) 15.seconds else 3.seconds) { decoded(gets).samples > 0 }
                    // for those who listen to the device
                    delay(1.seconds)
                    // the unguarded receiver decodes plain anyway; changing to the last shape, as the guarded run does, it has to see that shape, or the guarded "it never shows it" would prove nothing
                    // but only where a picture had come at all: some older Android web views (33 to 36) play plain sound in these ways and decode no picture, so there's none to draw the last shape in. The stats count it as well as the Eyes, which may come late.
                    val hadPicture = decoded(gets).pictures > 0 || shapesSeen().isNotEmpty()
                    sends.connection.page.run("drawn.size(256, 256, 0)")
                    // the control may decode nothing to see the shape in: where it isn't strict (Android), where this isn't the plain run by itself (a misordered run asks only for sound, and no picture need come), or where no picture came at all. So require the shape only where it is strict, by itself, and a picture had come; otherwise just say what happened.
                    if (isStrict && byItself == alone && hadPicture) {
                        showsShape(Shape.SQUARE, "in the unguarded control")
                    } else {
                        delay(3.seconds)
                        println(
                            if (isStrict && byItself == alone) {
                                "the unguarded control, $way: it decoded no picture before the last shape, so this says nothing of pictures here, only of sound"
                            } else {
                                "the unguarded control, $way: the last shape ${if (Shape.SQUARE in shapesSeen()) "came" else "didn't come"}"
                            },
                        )
                    }
                    return@unlessPlain early ?: decoded(gets)
                }
                patience.sitOut(PLAIN, atLeast = 3.seconds)
                if (watch != null) return@unlessPlain decoded(gets)
                val plain = decoded(gets)
                check(plain == Decoded(0, 0.0, 0)) { "It played what isn't encrypted, $way: $plain" }
                staysSilent("before there's a cryptor")
                val reads = lines.map { Crypt(it::decrypt) }
                staysSilent("with a new cryptor")
                for (it in reads) it.it.turn(true)
                staysSilent("without a key")
                for (it in reads) it.it.setKey(0, key)
                staysSilent("with a key")
                tells(null)
                mayPlay = true
                for (it in fed.values) {
                    it.it.setKey(0, key)
                    it.it.turn(true)
                }
                // not soon(), so the failure says whether any picture came and whether the sender sent, not just that none did
                withTimeoutOrNull(60.seconds) { while (decoded(gets).pictures < 10) delay(200.milliseconds) }
                    ?: error(
                        "No pictures with the key, $way: ${decoded(
                            gets,
                        )}, what got here ${arrived(gets)}, and what's sent ${arrived(sends)}",
                    )
                // a track has only what comes from the sources that its line names
                offered(null)
                for ((line, it) in eyes) {
                    withTimeoutOrNull(20.seconds) { it.seen.first { count -> count > 5 } }
                        ?: error("No frames of ${line.mid} with the key, $way: ${arrived(gets)}, and what's sent: ${arrived(sends)}")
                }
                for ((line, it) in ears) {
                    withTimeoutOrNull(20.seconds) { it.loud.first { count -> count > 10 } }
                        ?: error("No sound of ${line.mid} with the key, $way: ${arrived(gets)}, and what's sent: ${arrived(sends)}")
                }
                val known = gets.connection.transceivers()
                add(sends, RtcDirection.SEND_ONLY)
                offered(null) {
                    for (it in fed.values) {
                        it.it.setKey(0, key)
                        it.it.turn(true)
                    }
                }
                val later = gets.connection.transceivers().filter { it !in known }
                check(later.size == 2) { "It gets ${later.size} new lines, $way" }
                for (it in later) {
                    if (it.isAudio) {
                        ears[it] = Blocks().also { ear -> it.remoteTrack.addSampleListener(ear) }
                    } else {
                        eyes[it] =
                            Eye(it.remoteTrack)
                    }
                    Crypt(it::decrypt).it.apply {
                        turn(true)
                        setKey(0, key)
                    }
                }
                for (line in later) {
                    val isThere = withTimeoutOrNull(20.seconds) {
                        if (line.isAudio) ears.getValue(line).loud.first { it > 10 } else eyes.getValue(line).seen.first { it > 5 }
                    }
                    if (isThere ==
                        null
                    ) {
                        error(
                            "Nothing of ${line.mid} with the key, $way: ${decoded(
                                gets,
                            )} decoded, ${arrived(gets)}, and what's sent: ${arrived(sends)}",
                        )
                    }
                }
                // while it still encrypts, change the shape once and see it reach the other side: Eye and the stats are then known to notice a change in this very call, so a later plain shape can't slip by unnoticed
                sends.connection.page.run("drawn.size(240, 320, 0)")
                showsShape(Shape.TALL, "while it still encrypts")
                // turn the senders off and wait until each worker says 'turned' off, so the encoder has stopped before the last shape is drawn and every frame of it is surely plain
                val turnedOff = MutableStateFlow(0)
                val told = others.hearSize { off, _ -> turnedOff.value = off }
                sends.connection.page.run(
                    """
                    (() => {
                      const hear = seal.onmessage;
                      let off = 0;
                      seal.onmessage = (e) => {
                        if (e.data[0] === 'turned' && e.data[2] === false) bridge.post('0 shown $told\n' + (++off) + ' 0');
                        hear(e);
                      };
                    })()
                    """.trimIndent(),
                )
                for (it in fed.values) it.it.turn(false)
                soon("the senders' workers to turn off") { turnedOff.first { it >= fed.size } }
                sends.connection.page.run("drawn.size(256, 256, 0)")
                // take the counts and the clock here; staysNoPlain waits out the fade itself, so pictures in those two seconds count too and their lateness is told from when the shape was drawn
                val drawnAt = TimeSource.Monotonic.markNow()
                val drawnFrames = decoded(gets).pictures
                val drawnEyes = eyes.values.sumOf { it.seen.value }
                staysNoPlain("any more", Shape.SQUARE, drawnAt, drawnFrames, drawnEyes, cryptorsGone = false)
                gets.connection.page.run("Array.from(cryptors.keys()).forEach(dropCryptor)")
                staysNoPlain(
                    "once the cryptors are gone",
                    Shape.SQUARE,
                    TimeSource.Monotonic.markNow(),
                    decoded(gets).pictures,
                    eyes.values.sumOf {
                        it.seen.value
                    },
                    cryptorsGone = true,
                )
                plain
            }
        } finally {
            for (it in listOf(gets, sends)) it.connection.release()
            for (it in listOf(mine, others)) it.close()
        }
    }

    private companion object {
        /** What [Patience] measures of a call that goes on */
        const val PLAIN = "Plain sound in the call"

        /** What sound is encrypted with */
        val SECRET = "a secret nobody may see".encodeToByteArray()

        // PlainConnection is rule.js's own class, so ALONE and PLAIN_BELOW keep rule.js under the connection and only drop covers.js: a genuine "WebKit alone" only while unsealed, since sealed, rule.js still holds everything back below. Every control that runs them must decode plain, so one that is secretly still guarded fails loudly rather than passing as a false "nothing plain".

        /** Has a page hold back nothing but what's below covers.js, whatever it's told */
        const val ALONE = "window.RTCPeerConnection = class extends PlainConnection { guardAs() {} }"

        // As ALONE, but the rollback that undoes a glare offer goes to the web view by itself, not through rule.js: on iOS rule.js ends the reused lines on a rollback (their encoders never come back, so two of six send nothing), so the rollback goes to
        // UnguardedConnection, which only iOS has; every other description stays rule.js's. Android has no rule.js, so there super is the web view's own class and takes the rollback itself.
        const val ROLLS_BACK_ALONE =
            "window.RTCPeerConnection = class extends PlainConnection { guardAs() {} setLocalDescription(it) { return it && it.type === 'rollback' && typeof UnguardedConnection !== 'undefined' ? UnguardedConnection.prototype.setLocalDescription.call(this, it) : super.setLocalDescription(it); } }"

        /** Has a page play while another one of the app does, which iOS stops otherwise. Not for one that sends: WebKit takes no sound of a tone that comes later there. */
        const val BESIDE_OTHERS = "if (navigator.audioSession) navigator.audioSession.type = 'ambient'"

        /** Takes covers.js away from a page's connections */
        const val PLAIN_BELOW = "window.RTCPeerConnection = PlainConnection"

        /** How a failure begins if a line can be heard or seen, or gives something to the app, after it ended */
        const val PERCEIVED = "Something of a line that ended can be heard or seen"

        /** Tells the loudest and the brightest that the tracks given to `perceives.add` and clones of them ever gave, and the loudest of the one that plays beside them, by the numbers given to `start` */
        const val PERCEIVES =
            """
            window.perceives = (() => {
              const context = new AudioContext(), small = document.createElement('canvas'), pen = small.getContext('2d'), all = [], block = new Float32Array(2048);
              small.width = 16; small.height = 12;
              const most = { heard: 0, seen: 0, beside: 0 };
              const loud = (track, name) => {
                const from = context.createMediaStreamSource(new MediaStream([track])), into = context.createAnalyser();
                from.connect(into).connect(context.createMediaStreamDestination());
                all.push(() => { into.getFloatTimeDomainData(block); most[name] = block.reduce((top, it) => Math.max(top, Math.abs(it)), most[name]); });
              };
              const bright = (track) => {
                const element = document.createElement('video');
                element.muted = element.playsInline = true;
                element.srcObject = new MediaStream([track]);
                document.body.appendChild(element);
                element.play().catch(() => {});
                all.push(() => {
                  if (!element.videoWidth) return;
                  pen.drawImage(element, 0, 0, 16, 12);
                  most.seen = pen.getImageData(0, 0, 16, 12).data.reduce((top, it, i) => (i % 4 === 3 ? top : Math.max(top, it)), most.seen);
                });
              };
              return {
                add: (tracks, beside) => {
                  tracks.concat(tracks.map((it) => it.clone())).forEach((it) => (it.kind === 'audio' ? loud(it, 'heard') : bright(it)));
                  loud(beside, 'beside');
                },
                start: (number, other) => setInterval(() => {
                  context.resume().catch(() => {});
                  all.forEach((it) => it());
                  bridge.post('0 shown ' + number + '\n' + Math.ceil(most.heard * 1e6) + ' ' + most.seen);
                  bridge.post('0 shown ' + other + '\n' + Math.ceil(most.beside * 1e6) + ' 0');
                }, 50),
              };
            })()
            """

        /** Has the first line of a round give the sound of the one that plays, also after it ended */
        const val HEARD_AFTER_ITS_END =
            """
            (() => {
              const line = window.goesOn = at(1).receiverOf(3), track = at(1).receiverOf(2).track.clone();
              track.stop = () => {};
              Object.defineProperty(line, 'track', { get: () => track });
            })()
            """

        /** Has the second line of a round show white pictures, also after it ended */
        const val SEEN_AFTER_ITS_END =
            """
            (() => {
              const line = window.goesOn = at(1).receiverOf(4), white = window.white = document.createElement('canvas'), pen = white.getContext('2d');
              setInterval(() => { pen.fillStyle = 'white'; pen.fillRect(0, 0, white.width, white.height); }, 50);
              const track = white.captureStream(20).getVideoTracks()[0];
              track.stop = () => {};
              Object.defineProperty(line, 'track', { get: () => track });
            })()
            """

        /** Has the lines of the tracks `early` end right after WebKit did one of its own calls, which `endsAfter` gets with how often it did that by then, and counts them */
        const val ENDS =
            """
            (() => {
              const own = UnguardedConnection.prototype, times = {};
              let at = null;
              window.endsAfter = (name, time) => { at = name + time; Object.keys(times).forEach((it) => { times[it] = 0; }); };
              endsAfter.count = 0;
              ['setLocalDescription', 'setRemoteDescription'].forEach((name) => {
                const real = own[name];
                own[name] = function (it) {
                  return real.call(this, it).then(() => {
                    times[name] = (times[name] || 0) + 1;
                    if (name + times[name] === at) own.getTransceivers.call(this).filter((t) => early.indexOf(t.receiver.track) >= 0).forEach((t) => {
                      RTCRtpTransceiver.prototype.stop.call(t);
                      endsAfter.count++;
                    });
                  });
                };
              });
            })()
            """

        /** The higher byte of the samples that a changed microphone has */
        const val QUIET: Byte = 5

        /**
         * Puts a track of the app's own, 91, which has one picture that stands still, into the first connection's line, and tells `EYE` each time that what the other one shows changes from pictures, 1, to
         * black, 2, or back, with the ms since `lookedFrom`
         */
        val LOOKING =
            """
            var lookedFrom = performance.now(), lookedAt = 0;
            (() => {
              const canvas = document.createElement('canvas'), pen = canvas.getContext('2d'), small = document.createElement('canvas'), eye = small.getContext('2d');
              canvas.width = 320; canvas.height = 240; small.width = 16; small.height = 12;
              ['#f00', '#0f0', '#00f', '#fff'].forEach((color, i) => { pen.fillStyle = color; pen.fillRect(i % 2 * 160, Math.floor(i / 2) * 120, 160, 120); });
              newSource(90); newVideo(91, 90, true); drawFrame(90, 0, canvas.toDataURL('image/jpeg', 0.8).split(',')[1]);
              connections.values().next().value.setTrack(1, 91);
              let element = null;
              const look = () => {
                const theirs = Array.from(feeds.keys()).find((name) => name.indexOf('0/') !== 0 && feeds.get(name));
                if (theirs && !element) element = play(document, feeds.get(theirs));
                if (element && element.videoWidth) {
                  eye.drawImage(element, 0, 0, 16, 12);
                  const now = eye.getImageData(0, 0, 16, 12).data.some((it, i) => i % 4 !== 3 && it > 100) ? 1 : 2;
                  if (now !== lookedAt) tellFactory('shown', (lookedAt = now) + ' ' + Math.round(performance.now() - lookedFrom), EYE);
                }
                setTimeout(look, 30);
              };
              look();
            })();
            """.trimIndent()

        /** Has the next line for video like H.265 best, whatever codecs the engine gives it */
        val LIKING_H265 =
            """
            (() => {
              const of = RTCRtpTransceiver.prototype, set = of.setCodecPreferences, isIt = (it) => /h265/i.test(it.mimeType);
              of.setCodecPreferences = function () {
                of.setCodecPreferences = set;
                const all = RTCRtpReceiver.getCapabilities('video').codecs;
                set.call(this, all.filter(isIt).concat(all.filter((it) => !isIt(it))));
              };
            })()
            """.trimIndent()

        /** What says in a description that packets say which line they're for */
        val SAYS_MIDS = Regex("(?m)^a=extmap:\\S+ urn:ietf:params:rtp-hdrext:sdes:mid\r?\n")

        /** Has the stats of a page say whether it counts as hidden and how many ms it takes to wait for 50 ms 20 times, once it has */
        val WAITS =
            """
            (() => {
              const page = PlainConnection.prototype, from = performance.now();
              let waits = '';
              window.plainStats = window.plainStats || page.getStats;
              page.getStats = function () {
                return window.plainStats.call(this).then((all) => {
                  const list = new Map();
                  all.forEach((it, id) => list.set(id, it));
                  return waits ? list.set('waits', { id: 'waits', type: 'waits', waits: waits }) : list;
                });
              };
              const wait = (times) => {
                if (times) setTimeout(() => wait(times - 1), 50); else waits = document.hidden + ' ' + Math.round(performance.now() - from);
              };
              wait(20);
            })();
            """.trimIndent()

        /** Has the stats of a page say how many descriptions its web view got for the last one that the app gave it, and in how many ms */
        val STEPS =
            """
            (() => {
              const page = PlainConnection.prototype, { getStats, setRemoteDescription, setLocalDescription } = page;
              let steps = 0, from = 0, ms = 0;
              page.setLocalDescription = function (...all) { steps = 0; return setLocalDescription.apply(this, all); };
              page.setRemoteDescription = function (...all) {
                if (!steps++) from = performance.now();
                return setRemoteDescription.apply(this, all).then((it) => { ms = performance.now() - from; return it; });
              };
              page.getStats = function () {
                return getStats.call(this).then((all) => {
                  const list = new Map();
                  all.forEach((it, id) => list.set(id, it));
                  return list.set('steps', { id: 'steps', type: 'steps', steps: steps + ' ' + Math.round(ms) });
                });
              };
            })();
            """.trimIndent()

        /** Draws a picture that moves, 15 a second, and has the web view like VP8 best, which is what [Tap] can tell apart */
        val PICTURES =
            """
            (() => {
              const of = RTCRtpTransceiver.prototype, set = of.setCodecPreferences, isIt = (it) => /vp8/i.test(it.mimeType);
              if (set) of.setCodecPreferences = function (all) { set.call(this, all.filter(isIt).concat(all.filter((it) => !isIt(it)))); };
            })();
            window.drawn = (() => {
              const canvas = document.createElement('canvas'), pen = canvas.getContext('2d'), colors = ['#f00', '#0f0', '#00f', '#fff'];
              let turn = 0, n = 0, squares = null;
              const draw = () => {
                const w = canvas.width, h = canvas.height;
                for (let i = 0; i < 4; i++) {
                  pen.fillStyle = colors[(i + turn) % 4];
                  pen.fillRect(i % 2 * w / 2, Math.floor(i / 2) * h / 2, w / 2, h / 2);
                }
                // six rows of eight, dark or light
                if (squares) squares.forEach((it, i) => {
                  pen.fillStyle = it ? '#eee' : '#111';
                  pen.fillRect(i % 8 * w / 8, Math.floor(i / 8) * h / 6, w / 8, h / 6);
                });
                pen.fillStyle = '#000';
                pen.fillRect(w * 0.45, n++ * 4 % h, w * 0.1, h * 0.1);
              };
              setInterval(draw, 66);
              return { pattern: (it) => { squares = it; draw(); }, track: canvas.captureStream(15).getVideoTracks()[0], size: (w, h, t) => { canvas.width = w; canvas.height = h; turn = t; draw(); } };
            })();
            """.trimIndent()

        /** The part of a call until it's connected */
        const val CONNECTING = "while it connects"

        /** The part of a call before the app does anything */
        const val IDLE = "before the app does anything"

        /** How often [linesEndRightAfterSomethingWasSet] does it in each way, and with how many lines */
        const val ROUNDS = 10
        const val LINES = 4

        /** Keeps all of the device's cores busy, so that WebRTC's threads have to wait */
        const val BUSY =
            "window.busy = Array.from(Array(2 * navigator.hardwareConcurrency), () => new Worker(URL.createObjectURL(new Blob(['for (;;) {}']))))"

        /**
         * Has the page's microphone be a tone, so that nothing real is recorded, and the stats of a connection say how loud what arrives is, from 0 to 1: a web view's own don't count what it
         * mutes
         */
        val MADE_UP =
            """
            window.made = { ears: new Map(), context: new (window.AudioContext || window.webkitAudioContext)() };
            made.context.resume().catch(() => {});
            navigator.mediaDevices.getUserMedia = async () => {
              const tone = made.context.createOscillator(), out = made.context.createMediaStreamDestination();
              tone.frequency.value = made.hertz || 440;
              tone.connect(out);
              tone.start();
              return out.stream;
            };
            const loudness = (track) => {
              if (!made.ears.has(track)) {
                const ear = made.context.createAnalyser();
                made.context.createMediaStreamSource(new MediaStream([track])).connect(ear);
                made.ears.set(track, ear);
              }
              const now = new Float32Array(2048);
              made.ears.get(track).getFloatTimeDomainData(now);
              return now.reduce((most, it) => Math.max(most, Math.abs(it)), 0);
            };
            const real = RTCPeerConnection.prototype.getStats;
            RTCPeerConnection.prototype.getStats = function () {
              return real.call(this).then((all) => {
                const list = new Map();
                all.forEach((it, id) => list.set(id, it));
                const tracks = this.getReceivers().map((it) => it.track).filter((it) => it.kind === 'audio');
                const most = tracks.reduce((level, it) => Math.max(level, loudness(it)), 0);
                return list.set('heard', { loudness: most, id: 'heard', type: 'heard' });
              });
            };
            """.trimIndent()
    }
}
