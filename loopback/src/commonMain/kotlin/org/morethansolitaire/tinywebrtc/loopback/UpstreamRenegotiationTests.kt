package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * [UpstreamTests] of new offers and ICE restarts. `negotiationneeded` is [PeerConnection.offers] here. Each throws if it fails.
 *
 * Left out of WPT RTCPeerConnection-restartIce.https.html: what needs audio or video ("retains dtls transports", which a channel that goes
 * on shows as well, and "survives remote offer containing partial restart"), and what the API doesn't have ("trumps {iceRestart: false}" and
 * "survives rollback", which is what [offersMadeAtOnce] does).
 */
class UpstreamRenegotiationTests(private val webRtc: TinyWebRtc, private val newNetwork: () -> Network) {
    /** Connects [offering] with a new offer that [answering] answers, and returns the username fragment of each */
    private suspend fun exchange(offering: PeerConnection, answering: PeerConnection, offer: String? = null): Pair<String, String> {
        val made = offer ?: within("an offer") { offering.createOffer() }
        val answer = within("an answer") { answering.acceptOffer(made) }
        within("the answer to be taken") { offering.acceptAnswer(answer) }
        return ufrag(made) to ufrag(answer)
    }

    /** Fails if this side needs an offer */
    private suspend fun PeerConnection.checkNoOffer() {
        val offer = withTimeoutOrNull(300.milliseconds) { offers.firstOrNull() }
        check(offer == null) { "It makes an offer that isn't needed" }
    }

    /** The offer this side needs */
    private suspend fun PeerConnection.nextOffer(): String = within("an offer") { offers.first() }

    /** Fails unless both username fragments changed from [old] to [new] */
    private fun checkFresh(old: Pair<String, String>, new: Pair<String, String>) =
        check(old.first != new.first && old.second != new.second) { "ICE didn't restart: $old and $new" }

    /** Runs [block] with two sides that aren't connected and don't trickle */
    private suspend fun sides(block: suspend (PeerConnection, PeerConnection) -> Unit) =
        webRtc.unconnected(offeringTrickles = false, answeringTrickles = false) { first, second -> block(first, second) }

    /** WPT RTCPeerConnection-restartIce.https.html: "restartIce() has no effect on a closed peer connection" */
    @Throws(Exception::class)
    suspend fun aClosedConnectionDoesNotRestart() = sides { first, second ->
        exchange(first, second)
        first.close()
        first.restartIce()
        first.checkNoOffer()
    }

    /**
     * WPT RTCPeerConnection-restartIce.https.html: "restartIce() does not trigger negotiation ahead of initial negotiation" and
     * "restartIce() has no effect on initial negotiation"
     */
    @Throws(Exception::class)
    suspend fun nothingRestartsBeforeTheFirstOffer() = sides { first, second ->
        first.restartIce()
        first.checkNoOffer()
        exchange(first, second)
        first.checkNoOffer()
        second.checkNoOffer()
    }

    /**
     * WPT RTCPeerConnection-restartIce.https.html: "restartIce() fires negotiationneeded after initial negotiation" and "restartIce()
     * causes fresh ufrags"
     */
    @Throws(Exception::class)
    suspend fun aRestartMakesFreshUfrags() = sides { first, second ->
        val old = exchange(first, second)
        check(exchange(first, second) == old) { "ICE restarted by itself" }
        first.restartIce()
        val new = exchange(first, second, first.nextOffer())
        checkFresh(old, new)
        first.checkNoOffer()
        check(exchange(first, second) == new) { "ICE restarted again" }
        second.checkConnected(first)
    }

    /**
     * WPT RTCPeerConnection-restartIce.https.html: "restartIce() works in have-local-offer" and "restartIce() works in initial
     * have-local-offer"
     */
    @Throws(Exception::class)
    suspend fun aRestartWaitsForTheAnswer() = sides { first, second ->
        val initial = first.createOffer()
        first.restartIce()
        val old = exchange(first, second, initial)
        val next = exchange(first, second, first.nextOffer())
        checkFresh(old, next)

        val offer = first.createOffer()
        first.restartIce()
        check(exchange(first, second, offer) == next) { "ICE restarted too early" }
        checkFresh(next, exchange(first, second, first.nextOffer()))
        first.checkNoOffer()
        second.checkConnected(first)
    }

    /**
     * WPT RTCPeerConnection-restartIce.https.html: "restartIce() works in have-remote-offer", "restartIce() does nothing in initial
     * have-remote-offer" and "restartIce() survives remote offer"
     */
    @Throws(Exception::class)
    suspend fun aRestartSurvivesTheOtherSidesOffer() = sides { first, second ->
        val old = exchange(first, second)
        first.restartIce()
        val (second1, first1) = exchange(second, first)
        check(first1 to second1 == old) { "ICE restarted too early" }
        checkFresh(old, exchange(first, second, first.nextOffer()))
        first.checkNoOffer()
        second.checkConnected(first)
    }

    /** WPT RTCPeerConnection-restartIce.https.html: "restartIce() is satisfied by remote ICE restart" */
    @Throws(Exception::class)
    suspend fun theOtherSidesRestartIsEnough() = sides { first, second ->
        val old = exchange(first, second)
        first.restartIce()
        second.restartIce()
        val (second1, first1) = exchange(second, first, second.nextOffer())
        checkFresh(old, first1 to second1)
        first.checkNoOffer()
        check(exchange(first, second) == first1 to second1) { "ICE restarted again" }
        first.checkNoOffer()
        second.checkNoOffer()
        second.checkConnected(first)
    }

    /**
     * WPT RTCPeerConnection-perfect-negotiation.https.html: "Perfect negotiation setup connects" and "Perfect negotiation glare", with ICE
     * restarts for the transceivers it adds, in both roles
     */
    @Throws(Exception::class)
    suspend fun offersMadeAtOnce() = webRtc.signaling { first, second ->
        first.offer(second)
        second.offer(first)
        repeat(3) {
            val (before1, before2) = first.answered.value to second.answered.value
            launch { first.peer.restartIce() }
            launch { second.peer.restartIce() }
            within("an answer") { first.answered.first { first.answered.value > before1 || second.answered.value > before2 } }
            second.peer.checkConnected(first.peer)
        }
        first.offer(second)
        second.offer(first)
        first.peer.checkConnected(second.peer)
    }

    /** WPT RTCDataChannel-iceRestart.html: "Data channel remains usable after ICE restart" */
    @Throws(Exception::class)
    suspend fun aChannelIsUsableAfterARestart() = sides { first, second ->
        exchange(first, second)
        second.checkConnected(first)
        first.checkConnected(second)
        first.restartIce()
        exchange(first, second)
        second.checkConnected(first)
        first.checkConnected(second)
    }

    /** WPT RTCDataChannel-iceRestart.html: "Data channel remains usable at each step of an ICE restart" */
    @Throws(Exception::class)
    suspend fun aChannelIsUsableAtEachStep() = sides { first, second ->
        exchange(first, second)
        first.pingPong(second)
        first.restartIce()
        val offer = first.createOffer()
        first.pingPong(second)
        val answer = second.acceptOffer(offer)
        first.pingPong(second)
        first.acceptAnswer(answer)
        first.pingPong(second)
    }

    /** Fails unless a text gets to the [other] side and another one back */
    private suspend fun PeerConnection.pingPong(other: PeerConnection) {
        other.checkConnected(this)
        checkConnected(other)
    }

    /** WebRTC DataChannelWhileDisconnectedIceRestart: an ICE restart during an outage, with only the packets lost, and data that waits for it */
    @Throws(Exception::class)
    suspend fun dataSentInAnOutageArrives() {
        val network = newNetwork()
        try {
            sides { first, second ->
                telling(first, second) {
                    val offering = Side(first)
                    val answering = Side(second)
                    use(network, offering, answering)
                    first.acceptAnswer(answering.arriving(second.acceptOffer(offering.arriving(first.createOffer()))))
                    second.checkConnected(first)
                    val other = first.openChannel(ChannelConfig(label = "other")).opened()
                    val incoming = second.nextChannel()

                    network.isDown = true
                    check(first.send("hello second") && other.send("hello third")) { "Not sent" }
                    within("the link to go") { first.state.first { it == PeerConnectionState.INTERRUPTED } }
                    first.restartIce()
                    first.acceptAnswer(answering.arriving(second.acceptOffer(offering.arriving(first.createOffer()))))
                    network.isDown = false
                    check(second.nextText() == "hello second" && incoming.nextText() == "hello third") { "Not what was sent" }
                    within("the link") { first.state.first { it == PeerConnectionState.OPEN } }
                    second.checkConnected(first)
                }
            }
        } finally {
            network.close()
        }
    }

    /** Runs [block], and has what it throws say which states both sides went through, when, and why they closed */
    private suspend fun telling(first: PeerConnection, second: PeerConnection, block: suspend () -> Unit) = coroutineScope {
        val start = TimeSource.Monotonic.markNow()
        val states = MutableStateFlow(emptyList<String>())
        val watching =
            listOf("first" to first, "second" to second).map { (name, side) ->
                launch { side.state.collect { state -> states.update { it + "$name $state at ${start.elapsedNow()}" } } }
            }
        try {
            block()
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            val failures = "first: ${first.failure?.message}, second: ${second.failure?.message}"
            throw IllegalStateException("$ex. States: ${states.value.joinToString()}. Failures: $failures", ex)
        } finally {
            watching.forEach { it.cancel() }
        }
    }
}
