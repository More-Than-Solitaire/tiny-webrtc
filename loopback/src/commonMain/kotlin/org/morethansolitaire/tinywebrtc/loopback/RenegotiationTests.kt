package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.IceCandidate
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The username fragment of an SDP, which changes when ICE restarts */
internal fun ufrag(sdp: String): String = sdp.lines().first { it.startsWith("a=ice-ufrag:") }.substringAfter(':')

/** What has to work in a real web view when a connection makes new offers and restarts ICE. Each throws if it doesn't. */
class RenegotiationTests(private val webRtc: TinyWebRtc, private val newNetwork: () -> Network) {
    /** New offers of either side, with and without an ICE restart, don't disturb what goes through the channels */
    @Throws(Exception::class)
    suspend fun channelsGoOnThroughNewOffers() = listOf(false, true).forEach { trickle ->
        webRtc.signaling(trickle) { offering, answering ->
            val files = offering.peer.openChannel(ChannelConfig(label = "files")).opened()
            val incoming = answering.peer.nextChannel()
            whileTalking(offering.peer, answering.peer) {
                for ((side, other) in listOf(offering to answering, answering to offering, offering to answering)) {
                    side.offer(other)
                    val before = side.answered.value
                    side.peer.restartIce()
                    within("an ICE restart") { side.answered.first { it > before } }
                }
            }
            check(files.send("hello") && incoming.nextText() == "hello") { "The other channel is lost" }
            // and new ones can be opened
            val late = answering.peer.openChannel(ChannelConfig(label = "late")).opened()
            check(late.send("hi") && offering.peer.nextChannel().nextText() == "hi") { "The new channel doesn't work" }
            check(offering.refused.value.isEmpty() && answering.refused.value.isEmpty()) {
                "Refused ${offering.refused.value} and ${answering.refused.value}"
            }
        }
    }

    /** Both sides make an offer at the same time, again and again: one of them counts, and the other side still gets what it wanted */
    @Throws(Exception::class)
    suspend fun bothSidesOfferAtOnce() = listOf(false, true).forEach { trickle ->
        webRtc.signaling(trickle) { offering, answering ->
            whileTalking(offering.peer, answering.peer) {
                repeat(4) { number ->
                    val before = offering.answered.value
                    // the first time both restart ICE, and then one of them does while the other only makes an offer
                    if (number != 1) offering.peer.restartIce()
                    if (number != 2) answering.peer.restartIce()
                    launch { answering.inbox.send(Signal.Offer(offering.peer.createOffer())) }
                    launch { offering.inbox.send(Signal.Offer(answering.peer.createOffer())) }
                    within("the answer") { offering.answered.first { it > before } }
                    // whatever is still under way has to end by itself
                    delay(500.milliseconds)
                }
            }
            offering.offer(answering)
            answering.offer(offering)
            answering.peer.checkConnected(offering.peer)
        }
    }

    /** Runs [block] while both sides send without a pause, and checks that each gets all of it, once and in order */
    private suspend fun whileTalking(first: PeerConnection, second: PeerConnection, block: suspend () -> Unit) = coroutineScope {
        val talking = MutableStateFlow(true)
        val sides = listOf(first to second, second to first)
        val counts = sides.map { MutableStateFlow(0) to MutableStateFlow(0) }
        val jobs =
            sides.zip(counts).flatMap { (pair, both) ->
                val (from, to) = pair
                val (given, got) = both
                val sent = MutableStateFlow(-1)
                val sending =
                    launch {
                        var count = 0
                        while (talking.value) {
                            // An offer waits its turn behind what's sent, and a slow device would never get to it. It's refused while the
                            // link is down, so it can go later.
                            if (from.bufferedAmount.value < 2_000 && from.send("$count ".padEnd(1_000, 'x'))) given.value = ++count
                            delay(3.milliseconds)
                        }
                        within("the link") { from.state.first { it == PeerConnectionState.OPEN } }
                        sent.value = count
                        check(from.send("end")) { "Not sent" }
                    }
                val receiving =
                    launch {
                        var count = 0
                        to.incoming.takeWhile { (it as Message.Text).text != "end" }.collect { message ->
                            val text = (message as Message.Text).text
                            check(text.startsWith("$count ")) { "Got ${text.take(20)} instead of message $count" }
                            got.value = ++count
                        }
                        check(count == sent.value) { "Got $count messages of ${sent.value}" }
                    }
                listOf(sending, receiving)
            }
        block()
        talking.value = false
        try {
            within("the messages") { jobs.joinAll() }
        } catch (ex: IllegalStateException) {
            // on Android, that's one too
            if (ex is CancellationException) throw ex
            // It happened once in some 1,500 meetings of Chrome 74 with 159, and nobody knows whether the messages were lost, late or never left. See ROADMAP.md.
            val all =
                sides.zip(counts).map { (pair, both) ->
                    val (from, to) = pair
                    val sent = from.stats().channels.values.sumOf { it.bytesSent }
                    val received = to.stats().channels.values.sumOf { it.bytesReceived }
                    "gave ${both.first.value} of 1,000 bytes, ${both.second.value} came, ${from.bufferedAmount.value} bytes wait, $sent left WebRTC here and $received came there"
                }
            throw IllegalStateException("${ex.message}: ${all.joinToString("; and the other way ")}", ex)
        }
    }

    /**
     * The link goes down for good, as when a phone leaves its Wi-Fi, and an ICE restart, which the library asks for by itself, finds another
     * one. What was sent meanwhile arrives.
     */
    @Throws(Exception::class)
    suspend fun anIceRestartGetsTheLinkBack() = listOf(false, true).forEach { trickle ->
        withNetworks { old, new ->
            webRtc.signaling(trickle, network = old) { offering, answering ->
                loseTheLink(old, offering, answering)
                use(new, offering, answering)
                checkMeanwhile(offering, answering)
            }
        }
    }

    /** Neither side can tell the other anything until long after WebRTC gave up, and the connection still comes back */
    @Throws(Exception::class)
    suspend fun aFailedLinkCanComeBack() = withNetworks { old, new ->
        webRtc.signaling(restartTimeout = 120.seconds, network = old) { offering, answering ->
            // what's sent now reaches nobody
            val sides = listOf(offering, answering)
            sides.forEach { it.garbles = true }
            loseTheLink(old, offering, answering)
            // Chrome gives up after 16 s, and iOS after 30 s at most
            delay(35.seconds)
            check(sides.all { it.peer.state.value == PeerConnectionState.INTERRUPTED }) { "It closed: ${sides.map { it.peer.failure }}" }
            use(new, offering, answering)
            sides.forEach { it.garbles = false }
            checkMeanwhile(offering, answering)
        }
    }

    /** Without an ICE restart, a link that's gone closes the connection, in its time */
    @Throws(Exception::class)
    suspend fun aLinkThatIsGoneClosesTheConnection() = withNetworks { old, _ ->
        webRtc.unconnected(offeringTrickles = false, answeringTrickles = false) { first, second ->
            val offering = Side(first)
            val answering = Side(second)
            use(old, offering, answering)
            first.acceptAnswer(answering.arriving(second.acceptOffer(offering.arriving(first.createOffer()))))
            second.checkConnected(first)
            old.isDown = true
            listOf(first, second).forEach { side ->
                within("the end") { side.state.first { it == PeerConnectionState.CLOSED } }
                check(side.failure != null) { "It doesn't say why" }
                within("the end of the offers") { side.offers.toList() }
            }
        }
    }

    /** Runs [block] with two networks, and ends them */
    private suspend fun withNetworks(block: suspend (Network, Network) -> Unit) {
        val old = newNetwork()
        val new = newNetwork()
        try {
            block(old, new)
        } finally {
            old.close()
            new.close()
        }
    }

    /** Cuts the [network], and has both sides send something before they know */
    private suspend fun loseTheLink(network: Network, offering: Side, answering: Side) {
        network.isDown = true
        repeat(MEANWHILE) { number ->
            listOf(offering, answering).forEach { check(it.peer.send("$number ".padEnd(1_000, 'x'))) { "Not sent" } }
        }
        listOf(offering, answering).forEach { side ->
            within("the link to go") { side.peer.state.first { it != PeerConnectionState.OPEN } }
            check(side.peer.state.value == PeerConnectionState.INTERRUPTED) { "It closed: ${side.peer.failure}" }
            check(!side.peer.send("refused")) { "It sent something without a link" }
        }
    }

    /** Fails unless both sides open again and get what [loseTheLink] sent, and nothing else */
    private suspend fun checkMeanwhile(offering: Side, answering: Side) {
        listOf(offering, answering).forEach { side ->
            within("the link") { side.peer.state.first { it != PeerConnectionState.INTERRUPTED } }
            check(side.peer.state.value == PeerConnectionState.OPEN) { "It closed: ${side.peer.failure}" }
            repeat(MEANWHILE) { number ->
                val text = side.peer.nextText()
                check(text.startsWith("$number ")) { "Got ${text.take(20)} instead of message $number" }
            }
        }
        answering.peer.checkConnected(offering.peer)
        offering.peer.checkConnected(answering.peer)
    }

    /** Offers and answers that are bad, or out of date, are refused, and nothing else happens */
    @Throws(Exception::class)
    suspend fun refusesWhatIsOutOfDate() = webRtc.unconnected(offeringTrickles = false, answeringTrickles = false) { offering, answering ->
        val offer = offering.createOffer()
        val answer = answering.acceptOffer(offer)
        offering.acceptAnswer(answer)
        answering.checkConnected(offering)

        failure { offering.acceptAnswer(answer) }
        failure { answering.acceptOffer("not an SDP") }
        // of a connection there was before, say
        webRtc.unconnected(offeringTrickles = false, answeringTrickles = false) { other, _ ->
            failure { answering.acceptOffer(other.createOffer()) }
        }

        offering.restartIce()
        val restart = offering.createOffer()
        check(ufrag(restart) != ufrag(offer)) { "ICE didn't restart" }
        failure { offering.acceptAnswer("not an SDP") }
        failure { offering.acceptAnswer(answer) }
        // one that isn't answered goes out again
        check(ufrag(offering.createOffer()) == ufrag(restart)) { "It made another offer" }
        val restarted = answering.acceptOffer(restart)
        offering.acceptAnswer(restarted)
        failure { answering.acceptOffer(offer) }
        failure { offering.acceptAnswer(restarted) }
        answering.checkConnected(offering)
        offering.checkConnected(answering)

        // both sides still agree on where they are
        offering.acceptAnswer(answering.acceptOffer(offering.createOffer()))
        answering.acceptAnswer(offering.acceptOffer(answering.createOffer()))
        answering.checkConnected(offering)
    }

    /** Candidates of a new description can come before it, and those of the old one after it */
    @Throws(Exception::class)
    suspend fun candidatesOfTwoDescriptionsCanMix() = webRtc.unconnected { offering, answering ->
        val answer = answering.acceptOffer(offering.createOffer())
        val old = offering.allCandidates()
        answering.take(old.dropLast(1))
        offering.acceptAnswer(answer)
        offering.take(answering.allCandidates())
        answering.checkConnected(offering)

        offering.restartIce()
        val offer = offering.createOffer()
        val new = offering.allCandidates()
        check(new.size > 1 && new.last().usernameFragment == ufrag(offer)) { "Not the new candidates: ${new.map { it.usernameFragment }}" }
        val early = new.map { answering.addCandidate(it) }
        answering.take(old.takeLast(1))
        check(early.none { it.isCompleted }) { "Taken before the offer they belong to" }
        // only the early ones can get it there
        val restarted = answering.acceptOffer(offer.lines().filterNot { it.startsWith("a=candidate:") }.joinToString("\r\n"))
        within("the early candidates to be taken") { early.forEach { it.await() } }
        failure { answering.addCandidate(old.first()).await() }
        val unknown = answering.addCandidate(IceCandidate(old.first().candidate, old.first().sdpMid, usernameFragment = "none"))
        offering.acceptAnswer(restarted)
        offering.take(answering.allCandidates())
        answering.checkConnected(offering)
        offering.checkConnected(answering)
        check(!unknown.isCompleted) { "Took a candidate of a description there never was" }
        answering.close()
        failure { unknown.await() }
    }

    /**
     * A web page that negotiates as the WebRTC specification suggests, with [page] as its web view, and that connects first or second. It
     * gives way if it's second, as this library does.
     */
    @Throws(Exception::class)
    suspend fun aWebPageCanRenegotiate(page: WebPage, isFirst: Boolean) = webRtc.unconnected { peer, _ ->
        page.runSoon(PAGE + "polite = ${!isFirst}; ''")
        val side = Side(peer)
        val inbox = Channel<Signal>(Channel.UNLIMITED)
        launch { side.run(inbox) }
        launch { for (signal in inbox) page.runSoon(script(signal)) }
        launch {
            while (true) {
                val text = page.next("(held ? '' : out.shift() || '')")
                side.inbox.send(signal(text.substringBefore('\n'), text.substringAfter('\n')))
            }
        }
        suspend fun checkEcho(text: String) {
            within("the connection") { peer.state.first { it == PeerConnectionState.OPEN } }
            check(peer.send(text) && peer.nextText() == text.uppercase()) { "Not what the page answers" }
        }

        if (isFirst) page.runSoon("open(); offer(false); ''") else inbox.send(Signal.Offer(peer.createOffer()))
        checkEcho("hello")
        page.runSoon("offer(true); ''")
        page.next("(answers === ${if (isFirst) 2 else 1} ? 'answered' : '')")
        checkEcho("the page restarted ice")
        val before = side.answered.value
        peer.restartIce()
        within("the page's answer") { side.answered.first { it > before } }
        checkEcho("this side restarted ice")

        // Chrome can't take an offer back before version 80, so such a page can't give way
        if (!isFirst && page.run("String(/Chrome\\/7\\d\\./.test(navigator.userAgent))") == "true") return@unconnected
        val answers = page.run("String(answers)").toInt()
        page.runSoon("held = true; offer(true); ''")
        page.next("(pc.signalingState === 'have-local-offer' ? 'offered' : '')")
        val fromHere = side.answered.value
        inbox.send(Signal.Offer(peer.createOffer()))
        page.runSoon("held = false; ''")
        if (isFirst) {
            page.next("(answers > $answers ? 'answered' : '')")
        } else {
            within("the page's answer") {
                side.answered.first {
                    it >
                        fromHere
                }
            }
        }
        checkEcho("both offered")
        // the side that gave way can still have what it wanted
        page.next("(pc.signalingState === 'stable' ? 'done' : '')")
        page.runSoon("offer(true); ''")
        page.next("(answers > ${if (isFirst) answers + 1 else answers} ? 'answered' : '')")
        checkEcho("bye")
    }

    /** The script that gives the page what this side sent */
    private fun script(signal: Signal): String = when (signal) {
        is Signal.Offer -> "take('offer', ${inPage(signal.sdp)}); ''"

        is Signal.Answer -> "take('answer', ${inPage(signal.sdp)}); ''"

        is Signal.Candidate -> with(signal.candidate) {
            "add({ candidate: ${inPage(candidate)}, sdpMid: ${sdpMid?.let(::inPage)}, sdpMLineIndex: $sdpMLineIndex, " +
                "usernameFragment: ${usernameFragment?.let(::inPage)} }); ''"
        }
    }

    /** What the page sent */
    private fun signal(type: String, text: String): Signal = when (type) {
        "offer" -> Signal.Offer(text)

        "answer" -> Signal.Answer(text)

        else -> {
            val (index, ufrag, mid, candidate) = text.split('\n', limit = 4)
            Signal.Candidate(IceCandidate(candidate, mid.ifEmpty { null }, index.toIntOrNull(), ufrag.ifEmpty { null }))
        }
    }

    private companion object {
        /** How many messages each side sends without a link */
        const val MEANWHILE = 50

        /** What the web page does: "perfect negotiation", without what web views from 2019 don't have */
        val PAGE =
            """
            var pc = new RTCPeerConnection(), polite = true, ignored = false, held = false, answers = 0, out = [], early = [], errors = [];
            const failed = (e) => { errors.push(String(e)); };
            const say = (type, text) => { out.push(type + '\n' + text); };
            const echo = (channel) => { channel.onmessage = (e) => channel.send(e.data.toUpperCase()); };
            pc.onicecandidate = (e) => {
              const c = e.candidate;
              if (c && c.candidate) say('candidate', [c.sdpMLineIndex, c.usernameFragment, c.sdpMid, c.candidate].join('\n'));
            };
            pc.ondatachannel = (e) => echo(e.channel);
            function open() { echo(pc.createDataChannel('page')); }
            const local = (it) => pc.setLocalDescription(it).then(() => say(it.type, pc.localDescription.sdp));
            function offer(restarts) { pc.createOffer({ iceRestart: restarts }).then(local).catch(failed); }
            function take(type, sdp) {
              const collides = type === 'offer' && pc.signalingState !== 'stable';
              ignored = collides && !polite;
              if (ignored) return;
              const back = collides ? pc.setLocalDescription({ type: 'rollback' }) : Promise.resolve();
              back.then(() => pc.setRemoteDescription({ type: type, sdp: sdp })).then(() => {
                const waiting = early;
                early = [];
                waiting.forEach(add);
                if (type === 'offer') return pc.createAnswer().then(local);
                answers++;
              }).catch(failed);
            }
            function add(candidate) {
              const remote = pc.remoteDescription;
              // it may come before the description it belongs to
              if (!remote || remote.sdp.indexOf('a=ice-ufrag:' + candidate.usernameFragment) < 0) { early.push(candidate); return; }
              pc.addIceCandidate(candidate).catch((e) => { if (candidate.candidate) failed(e); });
            }
            """.trimIndent() + "\n"
    }
}
