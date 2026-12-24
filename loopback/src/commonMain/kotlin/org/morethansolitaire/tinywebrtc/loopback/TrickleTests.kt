package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.morethansolitaire.tinywebrtc.IceCandidate
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.milliseconds

/** Whether this is the news that there are no more candidates */
internal val IceCandidate.isLast: Boolean get() = candidate.isEmpty()

/** This side's candidates up to and with the news that there are no more, once they're all found */
internal suspend fun PeerConnection.allCandidates(): List<IceCandidate> = within("the candidates") {
    val all = mutableListOf<IceCandidate>()
    do all += candidates.first() while (!all.last().isLast)
    all
}

/** Gives the other side [candidates], and returns once it has taken them all */
internal suspend fun PeerConnection.take(candidates: List<IceCandidate>) {
    within("the candidates to be taken") { candidates.map { addCandidate(it) }.awaitAll() }
}

/** Returns once this side is open and has got a text from the [other] */
internal suspend fun PeerConnection.checkConnected(other: PeerConnection) {
    listOf(this, other).forEach { side ->
        val state = within("the connection") { side.state.first { it != PeerConnectionState.CONNECTING } }
        check(state == PeerConnectionState.OPEN) { "It didn't open: ${side.failure}" }
    }
    check(other.send("hello")) { "Not sent" }
    check(nextText() == "hello") { "Not the text that was sent" }
}

/** Runs [block] with two sides that aren't connected, of which those that are to trickle do, and closes both */
internal suspend fun TinyWebRtc.unconnected(
    offeringTrickles: Boolean = true,
    answeringTrickles: Boolean = true,
    block: suspend CoroutineScope.(offering: PeerConnection, answering: PeerConnection) -> Unit,
) {
    val offering = connect(PeerConfig(trickle = offeringTrickles))
    val answering = connect(PeerConfig(trickle = answeringTrickles))
    try {
        coroutineScope {
            block(offering, answering)
            coroutineContext.cancelChildren()
        }
    } finally {
        offering.close()
        answering.close()
    }
}

/** A web page that uses WebRTC itself, as a website would */
interface WebPage {
    /** Runs [script] in the page, and returns the text it ends with */
    @Throws(Exception::class)
    suspend fun run(script: String): String
}

/** What has to work in a real web view when candidates are handed over one by one. Each throws if it doesn't. */
class TrickleTests(private val webRtc: TinyWebRtc) {
    /** Both sides hand over their candidates as they're found, and find each other */
    @Throws(Exception::class)
    suspend fun bothSidesTrickle() = connects(offeringTrickles = true, answeringTrickles = true)

    /** Only the offering side hands over its candidates one by one; the answer has the other's in it */
    @Throws(Exception::class)
    suspend fun onlyTheOfferingSideTrickles() = connects(offeringTrickles = true, answeringTrickles = false)

    /** Only the answering side hands over its candidates one by one; the offer has the other's in it */
    @Throws(Exception::class)
    suspend fun onlyTheAnsweringSideTrickles() = connects(offeringTrickles = false, answeringTrickles = true)

    /** Connects two sides whose candidates go over as they come, and checks who handed over any */
    private suspend fun connects(offeringTrickles: Boolean, answeringTrickles: Boolean) =
        webRtc.unconnected(offeringTrickles, answeringTrickles) { offering, answering ->
            val fromOffering = MutableStateFlow(emptyList<Deferred<Unit>>())
            val fromAnswering = MutableStateFlow(emptyList<Deferred<Unit>>())
            launch { offering.candidates.collect { candidate -> fromOffering.update { it + answering.addCandidate(candidate) } } }
            launch { answering.candidates.collect { candidate -> fromAnswering.update { it + offering.addCandidate(candidate) } } }
            val offer = within("the offer") { offering.createOffer() }
            check(offeringTrickles || "a=candidate:" in offer) { "The offer has no candidates" }
            val answer = within("the answer") { answering.acceptOffer(offer) }
            check(answeringTrickles || "a=candidate:" in answer) { "The answer has no candidates" }
            within("the answer to be taken") { offering.acceptAnswer(answer) }
            answering.checkConnected(offering)
            for ((given, trickles) in listOf(fromOffering to offeringTrickles, fromAnswering to answeringTrickles)) {
                if (trickles) within("a candidate") { given.first { it.isNotEmpty() } }
                check(trickles || given.value.isEmpty()) { "A side that doesn't trickle gave ${given.value.size} candidates" }
                within("the candidates to be taken") { given.value.awaitAll() }
            }
        }

    /** Candidates that all come before the description they belong to, on either side, are used once it's there */
    @Throws(Exception::class)
    suspend fun candidatesCanComeFirst() = webRtc.unconnected { offering, answering ->
        // neither has a candidate in it, so only those handed over can connect them
        val offer = withoutCandidates(within("the offer") { offering.createOffer() })
        val early = offering.allCandidates().map { answering.addCandidate(it) }
        check(early.none { it.isCompleted }) { "Taken before there's an offer" }
        val answer = withoutCandidates(within("the answer") { answering.acceptOffer(offer) })
        within("the early candidates to be taken") { early.awaitAll() }

        val others = answering.allCandidates().map { offering.addCandidate(it) }
        // a bad answer must not lose them
        failure { offering.acceptAnswer("not an SDP") }
        check(others.none { it.isCompleted }) { "Taken before there's an answer" }
        offering.acceptAnswer(answer)
        within("the early candidates to be taken") { others.awaitAll() }
        answering.checkConnected(offering)
    }

    /** [sdp] without the candidates that were found so soon that they're in it */
    private fun withoutCandidates(sdp: String): String = sdp.lines().filterNot { it.startsWith("a=candidate:") }.joinToString("\r\n")

    /**
     * A web page that only does what every website does, with [page] as its web view, connects with a side that trickles. Each has to take
     * what the other makes, and the news that there are no more.
     */
    @Throws(Exception::class)
    suspend fun aWebPageCanTrickle(page: WebPage) = webRtc.unconnected { offering, _ ->
        page.runSoon(
            """
            var pc = new RTCPeerConnection(), found = [], errors = [], added = 0, answer = '';
            pc.onicecandidate = (e) => {
              const c = e.candidate;
              found.push(c ? [c.sdpMLineIndex, c.usernameFragment, c.sdpMid, c.candidate].join('\n') : '\n\n\n');
            };
            pc.ondatachannel = (e) => { e.channel.onmessage = (m) => e.channel.send(m.data.toUpperCase()); };
            function failed(e) { errors.push(String(e)); }
            function take(offer) {
              pc.setRemoteDescription({ type: 'offer', sdp: offer }).then(() => pc.createAnswer())
                .then((it) => pc.setLocalDescription(it)).then(() => { answer = pc.localDescription.sdp; }, failed);
            }
            // Chrome 74 can't read the news that there are no more, and goes on without it
            const old = /Chrome\/7\d\./.test(navigator.userAgent);
            function add(candidate) {
              const done = () => { added++; };
              pc.addIceCandidate(candidate).then(done, old && !candidate.candidate ? done : failed);
            }
            ''
            """.trimIndent(),
        )
        page.runSoon("take(${inPage(within("the offer") { offering.createOffer() })}); ''")
        offering.acceptAnswer(page.next("answer"))

        val mine = offering.allCandidates()
        mine.forEach {
            page.runSoon(
                "add({ candidate: ${inPage(it.candidate)}, sdpMid: ${it.sdpMid?.let(::inPage)}, sdpMLineIndex: ${it.sdpMLineIndex}, " +
                    "usernameFragment: ${it.usernameFragment?.let(::inPage)} }); ''",
            )
        }
        do {
            val (index, ufrag, mid, candidate) = page.next("(found.shift() || '')").split('\n', limit = 4)
            offering.take(listOf(IceCandidate(candidate, mid.ifEmpty { null }, index.toIntOrNull(), ufrag.ifEmpty { null })))
        } while (candidate.isNotEmpty())
        page.next("(added === ${mine.size} ? 'all' : '')")

        within("the connection") { offering.state.first { it == PeerConnectionState.OPEN } }
        check(offering.send("hello")) { "Not sent" }
        check(offering.nextText() == "HELLO") { "Not what the page answers" }
    }

    /** Runs [script] in the page, and fails if it never answers */
    private suspend fun WebPage.runSoon(script: String) = within("the page to run a script") { run(script) }

    /** What the page has for [expression] once that isn't empty; fails if anything failed in the page */
    private suspend fun WebPage.next(expression: String): String = within("the page's $expression") {
        var text = ""
        while (text.isEmpty()) {
            val errors = run("errors.join()")
            check(errors.isEmpty()) { "The page failed: $errors" }
            text = run(expression)
            if (text.isEmpty()) delay(50.milliseconds)
        }
        text
    }

    /** [text] as an expression in a page's script */
    private fun inPage(text: String) = "atob('${Base64.encode(text.encodeToByteArray())}')"

    /** Closing ends the candidates, and nothing waits for those that weren't used */
    @Throws(Exception::class)
    suspend fun closingEndsTheCandidates() = webRtc.unconnected { offering, _ ->
        within("the offer") { offering.createOffer() }
        val waiting = offering.addCandidate(IceCandidate("candidate:1 1 udp 1 192.0.2.1 9 typ host", sdpMLineIndex = 0))
        offering.close()
        failure { waiting.await() }
        within("the end of the candidates") { offering.candidates.toList() }
    }
}
