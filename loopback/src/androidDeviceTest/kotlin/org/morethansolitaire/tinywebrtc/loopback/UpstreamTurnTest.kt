package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.IceServer
import org.morethansolitaire.tinywebrtc.IceTransportPolicy
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * [UpstreamTests] of servers that don't do what they should, from WebRTC OnIceCandidateError, OnIceCandidateErrorWithEmptyAddress and
 * OnIceCandidateErrorWithEmptyAddressForTurns, WPT RTCPeerConnection-onicecandidateerror.https.html and RTCConfiguration-iceServers.html
 */
class UpstreamTurnTest {
    /** The library under test */
    private val webRtc = TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext)

    /** Servers that refuse everyone, and that never answer */
    private val bad = mapOf("refuses" to TurnServer(refuses = true), "never answers" to TurnServer(answersAfterMs = null))

    /** Two sides that can reach each other connect without a server that works, and don't wait for it for long */
    @Test
    fun aBadServerDoesNotStopTheOthers() = runBlocking {
        for ((name, server) in bad) {
            server.use {
                val config = PeerConfig(iceServers = listOf(it.iceServer))
                val start = TimeSource.Monotonic.markNow()
                webRtc.connected(offeringConfig = config, answeringConfig = config) { offering, answering ->
                    check(offering.send("hello") && answering.nextText() == "hello") { "Not what was sent" }
                }
                check(start.elapsedNow() < 20.seconds) { "With a server that $name, it took ${start.elapsedNow()}" }
            }
        }
    }

    /** A side that may only use such a server says so, and ends */
    @Test
    fun whoNeedsABadServerIsTold() = runBlocking {
        for ((name, server) in bad) {
            server.use {
                for (trickle in listOf(false, true)) {
                    val config =
                        PeerConfig(iceServers = listOf(it.iceServer), iceTransportPolicy = IceTransportPolicy.RELAY, trickle = trickle)
                    val peer = webRtc.connect(config)
                    val other = webRtc.connect(PeerConfig(trickle = trickle))
                    try {
                        // a side that trickles has an offer before it knows
                        runCatching {
                            within("an offer or a failure", 90.seconds) { peer.acceptAnswer(other.acceptOffer(peer.createOffer())) }
                        }
                        val state = within("the end with a server that $name", 90.seconds) { peer.closed() }
                        check(state == PeerConnectionState.CLOSED && peer.failure != null) {
                            "With a server that $name: $state, ${peer.failure}"
                        }
                    } finally {
                        peer.close()
                        other.close()
                    }
                }
            }
        }
    }

    /** The state once this connection has closed */
    private suspend fun PeerConnection.closed(): PeerConnectionState {
        channel.closed()
        return state.value
    }

    /** A server that answers late is used all the same, by a side that waits for it and by one that hands its candidates over */
    @Test
    fun aLateServerIsStillUsed() = runBlocking {
        TurnServer(answersAfterMs = 1_500).use { server ->
            for (trickle in listOf(false, true)) {
                val config =
                    PeerConfig(iceServers = listOf(server.iceServer), iceTransportPolicy = IceTransportPolicy.RELAY, trickle = trickle)
                val offering = webRtc.connect(config)
                val answering = webRtc.connect(config)
                try {
                    offering.acceptAnswer(answering.acceptOffer(within("the offer") { offering.createOffer() }))
                    coroutineScope {
                        val handing =
                            listOf(offering to answering, answering to offering).map { (from, to) ->
                                launch { from.candidates.collect { to.addCandidate(it) } }
                            }
                        answering.checkConnected(offering)
                        handing.forEach { it.cancel() }
                    }
                } finally {
                    offering.close()
                    answering.close()
                }
            }
        }
    }

    /** Servers a browser takes no address or no user of: the first step fails and says why, or they can't even be made */
    @Test
    fun aServerThatCannotBeSaysSo() = runBlocking {
        val servers =
            listOf<() -> IceServer>(
                { IceServer("") },
                { IceServer("relative-url") },
                { IceServer("http://example.com") },
                { IceServer("turn://example.org/foo?x=y") },
                { IceServer("stun:") },
                { IceServer("turn:turn.example.net") },
                { IceServer("turn:turn.example.net", "user", null) },
                { IceServer("turn:turn.example.net", null, "password") },
            )
        for ((number, server) in servers.withIndex()) {
            val made = runCatching { PeerConfig(iceServers = listOf(server())) }
            if (made.exceptionOrNull() is IllegalArgumentException) continue
            val peer = webRtc.connect(made.getOrThrow())
            try {
                failure { peer.createOffer() }
                check(!peer.failure?.message.isNullOrBlank()) { "Server $number fails without a reason" }
            } catch (ex: IllegalStateException) {
                throw IllegalStateException("Server $number: ${ex.message}", ex)
            } finally {
                peer.close()
            }
        }
    }
}
