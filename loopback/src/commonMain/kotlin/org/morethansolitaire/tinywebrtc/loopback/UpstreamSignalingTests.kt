package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.IceCandidate
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionException
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** [UpstreamTests] of offers, answers and candidates that are odd, bad, or come at the wrong time. [lenient] web views take more than others. Each throws if it fails. */
class UpstreamSignalingTests(private val webRtc: TinyWebRtc, private val lenient: Boolean = false) {
    /** What leaves out a name ICE needs */
    private val missing = listOf<(String) -> String>({ it.without("a=ice-ufrag:") }, { it.without("a=ice-pwd:") })

    /** What gives one a character it can't have */
    private val odd =
        listOf<(String) -> String>(
            { it.replace(Regex("a=ice-ufrag:\\S+"), "a=ice-ufrag:ab%cd") },
            { it.replace(Regex("a=ice-pwd:\\S{4}"), "a=ice-pwd:%%%%") },
        )

    /** Connects two sides whose offer and answer arrive as [offered] and [answered] make them, runs [block], and closes both */
    private suspend fun connected(
        offered: (String) -> String = { it },
        answered: (String) -> String = { it },
        block: suspend (offering: PeerConnection, answering: PeerConnection) -> Unit = { _, _ -> },
    ) = webRtc.unconnected(offeringTrickles = false, answeringTrickles = false) { offering, answering ->
        val offer = within("the offer") { offering.createOffer() }
        val answer = within("the answer") { answering.acceptOffer(offered(offer)) }
        offering.acceptAnswer(answered(answer))
        answering.checkConnected(offering)
        block(offering, answering)
    }

    /** This SDP without the lines that start with one of [starts] */
    private fun String.without(vararg starts: String) =
        lines().filterNot { line -> starts.any { line.startsWith(it) } }.joinToString("\r\n")

    /** This SDP with [lines] before its first `m=` line */
    private fun String.withForAll(vararg lines: String) = replaceFirst("\r\nm=", "\r\n${lines.joinToString("\r\n")}\r\nm=")

    /** Fails unless [step] throws and the two sides still work */
    private suspend fun refused(offering: PeerConnection, answering: PeerConnection, step: suspend () -> Unit) {
        failure { step() }
        check(offering.state.value == PeerConnectionState.OPEN && answering.state.value == PeerConnectionState.OPEN) { "That closed it" }
        answering.checkConnected(offering)
    }

    /** WebRTC DuplicateIceCandidateIgnoredWhenAdded: candidates that come twice are taken twice, and do no harm */
    @Throws(Exception::class)
    suspend fun candidatesCanComeTwice() = webRtc.unconnected { offering, answering ->
        offering.acceptAnswer(answering.acceptOffer(offering.createOffer()))
        for ((from, to) in listOf(offering to answering, answering to offering)) {
            val all = from.allCandidates()
            to.take(all + all)
        }
        answering.checkConnected(offering)
    }

    /**
     * WebRTC SetRemoteDescriptionFailsIfNoIceCredentials, and WPT protocol/ice-ufragpwd.html: a first offer without the names ICE needs is refused, and one
     * with characters they can't have, but for web views from 2019 if this one is [lenient]
     */
    @Throws(Exception::class)
    suspend fun refusesBadIceNames() {
        for (change in if (lenient) missing else missing + odd) {
            webRtc.unconnected(offeringTrickles = false, answeringTrickles = false) { offering, answering ->
                val offer = offering.createOffer()
                failure { answering.acceptOffer(change(offer)) }
                check(answering.state.value == PeerConnectionState.CLOSED) { "It should have closed" }
            }
        }
    }

    /** An offer of the side that offered first which says that it starts the encryption, though the other side does since its answer */
    private val otherRole = { sdp: String -> sdp.replace(Regex("a=setup:\\w+"), "a=setup:active") }

    /** The same for a later offer: the connection goes on, and takes the next good offer and answer, whichever side offers */
    @Throws(Exception::class)
    suspend fun goesOnAfterABadOffer() {
        val stuck = mutableListOf<String>()
        for ((name, change) in listOf(
            "no ufrag" to missing[0],
            "no pwd" to missing[1],
            "odd ufrag" to odd[0],
            "odd pwd" to odd[1],
            "the other role" to otherRole,
        )) {
            if (lenient && name.startsWith("odd")) continue
            connected { offering, answering ->
                offering.restartIce()
                val offer = offering.createOffer()
                refused(offering, answering) { answering.acceptOffer(change(offer)) }
                try {
                    offering.acceptAnswer(answering.acceptOffer(offer))
                    answering.restartIce()
                    answering.acceptAnswer(offering.acceptOffer(answering.createOffer()))
                    answering.checkConnected(offering)
                } catch (ex: PeerConnectionException) {
                    stuck += "after $name: ${ex.message}"
                }
            }
        }
        check(stuck.isEmpty()) { "Good offers fail $stuck" }
    }

    /** The same for an answer, the first or a later one: this side still waits for one, and takes the next good one */
    @Throws(Exception::class)
    suspend fun goesOnAfterABadAnswer() {
        val stuck = mutableListOf<String>()
        for ((name, change) in listOf("no ufrag" to missing[0], "no pwd" to missing[1], "odd ufrag" to odd[0], "odd pwd" to odd[1])) {
            if (lenient && name.startsWith("odd")) continue
            webRtc.unconnected(offeringTrickles = false, answeringTrickles = false) { offering, answering ->
                try {
                    for (time in listOf("first", "later")) {
                        if (time == "later") offering.restartIce()
                        val answer = answering.acceptOffer(offering.createOffer())
                        failure { offering.acceptAnswer(change(answer)) }
                        check(offering.state.value != PeerConnectionState.CLOSED) { "The $time answer with $name closed it" }
                        offering.acceptAnswer(answer)
                        answering.checkConnected(offering)
                    }
                } catch (ex: PeerConnectionException) {
                    stuck += "after $name: ${ex.message}"
                }
            }
        }
        check(stuck.isEmpty()) { "Good answers fail $stuck" }
    }

    /**
     * WebRTC RestartIceTwiceDoesNotFireNegotiationNeededTwice, RestartIceWhileOfferIsPendingCausesNegotiationNeededImmediately and
     * RestartIceTwiceDoesFireNegotiationNeededTwice: two restarts at once need one offer, and one that comes after an offer needs another
     */
    @Throws(Exception::class)
    suspend fun twoRestartsNeedOneOffer() = connected { offering, answering ->
        coroutineScope {
            val offers = MutableStateFlow(emptyList<String>())
            val collecting = launch { offering.offers.collect { offer -> offers.update { it + offer } } }
            offering.restartIce()
            offering.restartIce()
            within("an offer") { offers.first { it.isNotEmpty() } }
            delay(1.seconds)
            check(offers.value.size == 1) { "Two restarts at once made ${offers.value.size} offers" }
            offering.restartIce()
            offering.acceptAnswer(answering.acceptOffer(offers.value.single()))
            within("another offer") { offers.first { it.size > 1 } }
            offering.acceptAnswer(answering.acceptOffer(offers.value.last()))
            delay(1.seconds)
            check(offers.value.size == 2) { "There are ${offers.value.size} offers" }
            answering.checkConnected(offering)
            collecting.cancel()
        }
    }

    /** WebRTC NoDisconnectionDuringIceRestart: neither side ever leaves [PeerConnectionState.OPEN] while ICE restarts on a good link */
    @Throws(Exception::class)
    suspend fun aRestartIsNotSeen() = connected { offering, answering ->
        coroutineScope {
            // not a list: on iOS, both collectors run at once, on threads of their own
            val states = MutableStateFlow(emptyList<PeerConnectionState>())
            val watching = listOf(offering, answering).map { side ->
                launch { side.state.collect { state -> states.update { it + state } } }
            }
            repeat(3) {
                offering.restartIce()
                offering.acceptAnswer(answering.acceptOffer(offering.createOffer()))
                answering.checkConnected(offering)
                delay(1.seconds)
            }
            check(states.value.size == 2 && states.value.all { it == PeerConnectionState.OPEN }) { "They went through ${states.value}" }
            watching.forEach { it.cancel() }
        }
    }

    /** WebRTC CreateAnswerFailsIfStable and AnswerBeforeOfferFails: an answer nobody waits for is refused, and a connection there is goes on */
    @Throws(Exception::class)
    suspend fun refusesAnAnswerNobodyAskedFor() {
        var answer = ""
        connected(answered = { it.also { answer = it } }) { offering, answering ->
            refused(offering, answering) { offering.acceptAnswer(answer) }
            refused(offering, answering) { answering.acceptAnswer(answer) }
        }
        val early = webRtc.connect()
        try {
            check(
                runCatching {
                    early.acceptAnswer(answer)
                }.exceptionOrNull() is IllegalStateException,
            ) { "It took an answer without an offer" }
        } finally {
            early.close()
        }
    }

    /** WebRTC SetRemoteOfferTwiceWorks: the same offer again, as signaling may deliver it twice, doesn't disturb the connection */
    @Throws(Exception::class)
    suspend fun theSameOfferCanComeTwice() {
        var offer = ""
        connected(offered = { it.also { offer = it } }) { offering, answering ->
            // whether it's answered again or refused, what's there goes on
            runCatching { within("an answer or a refusal") { answering.acceptOffer(offer) } }
            check(answering.state.value == PeerConnectionState.OPEN) { "It closed: ${answering.failure}" }
            answering.checkConnected(offering)
            offering.restartIce()
            offering.acceptAnswer(answering.acceptOffer(offering.createOffer()))
            answering.checkConnected(offering)
        }
    }

    /** WebRTC LoopbackSdpIsPossible: here an app that gets its own offer or answer back by mistake is told, and nothing hangs */
    @Throws(Exception::class)
    suspend fun refusesItsOwnOffer() {
        webRtc.unconnected(offeringTrickles = false, answeringTrickles = false) { offering, _ ->
            val own = offering.createOffer()
            failure { offering.acceptOffer(own) }
        }
        connected { offering, answering ->
            offering.restartIce()
            val own = offering.createOffer()
            refused(offering, answering) { offering.acceptOffer(own) }
            offering.acceptAnswer(answering.acceptOffer(own))
            answering.checkConnected(offering)
        }
    }

    /**
     * WebRTC IceRoleIsControlledAfterImplicitRollbackOfInitialOffer: when both sides make their first offer, neither can take the other's here. Each is
     * told so, and two new connections work.
     */
    @Throws(Exception::class)
    suspend fun bothFirstOffersAreRefused() {
        webRtc.unconnected(offeringTrickles = false, answeringTrickles = false) { first, second ->
            val offers = listOf(first.createOffer(), second.createOffer())
            failure { first.acceptOffer(offers[1]) }
            failure { second.acceptOffer(offers[0]) }
        }
        connected()
    }

    /**
     * WebRTC OfferFromLiteIceControlledAndAnswerFromFullIceControlling and its counterpart: a side that says it's ICE lite, as servers do, leaves the
     * choice of the route to the other one, whichever offers
     */
    @Throws(Exception::class)
    suspend fun theOtherSideCanBeIceLite() {
        connected(offered = { it.withForAll("a=ice-lite") })
        connected(answered = { it.withForAll("a=ice-lite") })
    }

    /** WebRTC LegacyNoMidTwoRemoteOffers, and WPT protocol/missing-fields.html: offers and answers without `a=mid` connect, also a second time */
    @Throws(Exception::class)
    suspend fun linesNeedNoMid() {
        val bare = { it: String -> it.without("a=mid:", "a=group:BUNDLE") }
        connected(offered = bare, answered = { it.without("a=group:BUNDLE") }) { offering, answering ->
            offering.restartIce()
            offering.acceptAnswer(answering.acceptOffer(bare(offering.createOffer())).without("a=group:BUNDLE"))
            answering.checkConnected(offering)
        }
        connected(answered = bare)
    }

    /** WPT protocol/unknown-mediatypes.html and unknown-media-types-negotiation.html: a line of a kind nobody knows is turned down, and channels work */
    @Throws(Exception::class)
    suspend fun turnsDownWhatNobodyKnows() {
        val more = "m=hologram 9 FOO 0\r\nc=IN IP4 0.0.0.0\r\na=mid:unknown\r\n"
        var answer = ""
        webRtc.unconnected(offeringTrickles = false, answeringTrickles = false) { offering, answering ->
            answer = answering.acceptOffer(offering.createOffer().trimEnd() + "\r\n" + more)
            check(Regex("m=hologram 0 ").containsMatchIn(answer)) {
                "It isn't turned down: ${answer.lines().filter { it.startsWith("m=") }}"
            }
            // the web view that offered knows nothing of that line
            offering.acceptAnswer(answer.substringBefore("m=hologram"))
            answering.checkConnected(offering)
        }
    }

    /** WebRTC ReceiveFireFoxOffer, for channels: an offer as Firefox writes it is answered */
    @Throws(Exception::class)
    suspend fun answersFirefox() {
        val answering = webRtc.connect()
        try {
            val answer = within("the answer") { answering.acceptOffer(FIREFOX) }
            check("m=application" in answer && "m=application 0 " !in answer) { "It takes no channels: $answer" }
        } finally {
            answering.close()
        }
    }

    /**
     * WebRTC IceStatesReachCompletionWithRemoteHostname, and WPT RTCPeerConnection-addTcpIceCandidate.html: candidates with a name nobody can find, and for
     * TCP, are taken or refused, end nothing, and the others connect
     */
    @Throws(Exception::class)
    suspend fun candidatesNobodyCanReachDoNoHarm() = webRtc.unconnected { offering, answering ->
        offering.acceptAnswer(answering.acceptOffer(offering.createOffer()))
        val good = offering.allCandidates()
        val odd =
            listOf(
                "candidate:1 1 udp 2122260223 nowhere.invalid 50000 typ host",
                "candidate:2 1 udp 2122260223 0d9c1f1e-5a7b-4b1e-9f6e-3c1c7a0f0a11.local 50001 typ host",
                "candidate:3 1 tcp 1518280447 192.0.2.1 9 typ host tcptype active",
                "candidate:4 1 tcp 1518280447 192.0.2.1 50002 typ host tcptype passive",
                "candidate:5 1 tcp 1518280447 192.0.2.1 50003 typ host tcptype so",
            )
        odd.map { answering.addCandidate(IceCandidate(it, good.first().sdpMid, good.first().sdpMLineIndex)) }
            .forEach { added -> runCatching { within("a candidate to be taken or refused") { added.await() } } }
        answering.take(good)
        offering.take(answering.allCandidates())
        answering.checkConnected(offering)
    }

    /** WPT RTCPeerConnection-connectionState.https.html and -iceConnectionState.https.html: the states come in order on both sides, and end at once */
    @Throws(Exception::class)
    suspend fun theStatesComeInOrder() = webRtc.unconnected(offeringTrickles = false, answeringTrickles = false) { offering, answering ->
        coroutineScope {
            val states = listOf(offering, answering).map { side ->
                MutableStateFlow(emptyList<PeerConnectionState>()).also { all ->
                    launch {
                        side.state.collect { state ->
                            all.update { it + state }
                        }
                    }
                }
            }
            delay(50.milliseconds)
            offering.acceptAnswer(answering.acceptOffer(offering.createOffer()))
            answering.checkConnected(offering)
            offering.close()
            check(offering.state.value == PeerConnectionState.CLOSED) { "It's ${offering.state.value} right after closing" }
            within("the other side closing") { answering.state.first { it == PeerConnectionState.CLOSED } }
            delay(50.milliseconds)
            val wanted = listOf(PeerConnectionState.CONNECTING, PeerConnectionState.OPEN, PeerConnectionState.CLOSED)
            check(states.all { it.value == wanted }) { "They went through ${states.map { it.value }}" }
            check(offering.failure == null && answering.failure == null) { "Closing is not a failure" }
            coroutineContext[kotlinx.coroutines.Job]!!.children.forEach { it.cancel() }
        }
    }

    /** WPT RTCPeerConnection-description-candidate-replaced.https.html and -candidate-in-sdp.https.html: after an ICE restart, offers have new candidates only */
    @Throws(Exception::class)
    suspend fun anOfferHasOnlyNewCandidates() {
        val offers = mutableListOf<String>()
        connected(offered = { it.also { offers += it } }) { offering, answering ->
            repeat(2) {
                offering.restartIce()
                offers += offering.createOffer()
                offering.acceptAnswer(answering.acceptOffer(offers.last()))
                answering.checkConnected(offering)
            }
        }
        val names = offers.map { offer -> offer.lines().first { it.startsWith("a=ice-ufrag:") }.substringAfter(':') }
        check(names.toSet().size == 3) { "The names are $names" }
        val candidates = offers.map { offer -> offer.lines().filter { it.startsWith("a=candidate:") } }
        check(candidates.all { it.isNotEmpty() }) { "An offer has no candidates" }
        // each says whose it is, in the web views that write that
        for ((number, own) in candidates.withIndex()) {
            for (candidate in own) {
                val name = Regex(" ufrag (\\S+)").find(candidate)?.groupValues?.get(1) ?: continue
                check(name == names[number]) { "Offer $number has $candidate, and its name is ${names[number]}" }
            }
        }
    }

    /** WebRTC CreateDataChannelInvalidatesStatsCache: a channel is in the stats once it's open, with nothing sent */
    @Throws(Exception::class)
    suspend fun aNewChannelIsInTheStats() = connected { offering, _ ->
        repeat(5) { round ->
            offering.stats()
            val channel = offering.openChannel(ChannelConfig(label = "$round")).opened()
            // a web view's stats can be 50 ms old
            within("the stats of channel $round", 5.seconds) { while (channel !in offering.stats().channels) delay(10.milliseconds) }
        }
    }

    /**
     * WPT RTCPeerConnection-perfect-negotiation-stress-glare.https.html and its linear twin: both sides offer over and over at any time, while both send. All
     * of it arrives, no offer is stuck, and it ends connected.
     */
    @Throws(Exception::class)
    suspend fun offersCanMeetAnyTime() = listOf(false, true).forEach { trickle ->
        webRtc.signaling(trickle) { first, second ->
            coroutineScope {
                val texts = List(200) { "$it ".padEnd(2_000, 'x') }
                val sending = listOf(first, second).map { side ->
                    async {
                        texts.forEach {
                            check(side.peer.send(it)) { "Not sent" }
                            delay(20.milliseconds)
                        }
                    }
                }
                val receiving = listOf(first, second).map { side ->
                    async { texts.forEach { check(side.peer.nextText() == it) { "Another text" } } }
                }
                listOf(first, second).map { side ->
                    async {
                        repeat(10) {
                            delay((0L..150L).random())
                            side.peer.restartIce()
                        }
                    }
                }.awaitAll()
                (sending + receiving).awaitAll()
            }
            // what was asked for last is done too
            for ((side, other) in listOf(first to second, second to first)) offerUntilAnswered(side, other)
            second.peer.checkConnected(first.peer)
            check(first.peer.state.value == PeerConnectionState.OPEN && second.peer.state.value == PeerConnectionState.OPEN) { "It closed" }
        }
    }

    /** Has [other] answer an offer of [side]; one that meets one of its own can be turned down, and goes out again, as an app has to do */
    private suspend fun offerUntilAnswered(side: Side, other: Side) {
        repeat(6) { if (withTimeoutOrNull(10.seconds) { side.offer(other) } != null) return }
        error("No offer was answered in a minute; refused: ${side.refused.value} and ${other.refused.value}")
    }

    private companion object {
        /** An offer of channels in the way Firefox writes it */
        val FIREFOX =
            """
            v=0
            o=mozilla...THIS_IS_SDPARTA-128.0 4617171345221234567 0 IN IP4 0.0.0.0
            s=-
            t=0 0
            a=fingerprint:sha-256 A1:B2:C3:D4:E5:F6:07:18:29:3A:4B:5C:6D:7E:8F:90:A1:B2:C3:D4:E5:F6:07:18:29:3A:4B:5C:6D:7E:8F:90
            a=group:BUNDLE 0
            a=ice-options:trickle
            a=msid-semantic:WMS *
            m=application 9 UDP/DTLS/SCTP webrtc-datachannel
            c=IN IP4 0.0.0.0
            a=sendrecv
            a=ice-pwd:0123456789abcdef0123456789abcdef
            a=ice-ufrag:0a1b2c3d
            a=mid:0
            a=setup:actpass
            a=sctp-port:5000
            a=max-message-size:1073741823
            """.trimIndent().lines().joinToString("\r\n", postfix = "\r\n")
    }
}
