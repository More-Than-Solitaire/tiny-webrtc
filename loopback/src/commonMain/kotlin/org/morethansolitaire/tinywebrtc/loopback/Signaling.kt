package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.morethansolitaire.tinywebrtc.IceCandidate
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionException
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.time.Duration

/**
 * A network between two sides that every packet between them goes through, with a UDP socket for each. A side that's given the other's
 * socket as its only candidate can't reach it any other way.
 */
interface Network {
    /** The IPv4 address of both sockets */
    val address: String

    /** The port the answering side reaches the offering side at */
    val offeringPort: Int

    /** The port the offering side reaches the answering side at */
    val answeringPort: Int

    /** Whether every packet is lost */
    var isDown: Boolean

    /** Ends it for good */
    fun close()
}

/** What two apps send each other to connect */
internal sealed interface Signal {
    /** For `acceptOffer` */
    class Offer(val sdp: String) : Signal

    /** For `acceptAnswer` */
    class Answer(val sdp: String) : Signal

    /** For `addCandidate` */
    class Candidate(val candidate: IceCandidate) : Signal
}

/** One of two sides, and the app that has it, which does what README.md says */
internal class Side(val peer: PeerConnection) {
    /** What the other side sends this one, in order */
    val inbox = Channel<Signal>(Channel.UNLIMITED)

    /** How many answers of the other side this one took */
    val answered = MutableStateFlow(0)

    /** Why an offer or an answer was refused, for each */
    val refused = MutableStateFlow(emptyList<String>())

    /** What this side's offers and answers look like when they arrive */
    var change: (String) -> String = { it }

    /** Tells the other side about new offers and candidates in its [other] inbox, and takes what it sends, until it's cancelled */
    suspend fun run(other: Channel<Signal>): Unit = coroutineScope {
        launch { peer.offers.collect { other.send(Signal.Offer(change(it))) } }
        launch { peer.candidates.collect { other.send(Signal.Candidate(it)) } }
        for (signal in inbox) {
            try {
                when (signal) {
                    is Signal.Offer -> other.send(Signal.Answer(change(peer.acceptOffer(signal.sdp))))

                    is Signal.Answer -> {
                        peer.acceptAnswer(signal.sdp)
                        answered.update { it + 1 }
                    }

                    is Signal.Candidate -> peer.addCandidate(signal.candidate)
                }
            } catch (ex: PeerConnectionException) {
                refused.update { it + ex.message.orEmpty() }
            }
        }
    }

    /** Has the [other] side answer a new offer, and returns once this one has the answer */
    suspend fun offer(other: Side) {
        val before = answered.value
        other.inbox.send(Signal.Offer(change(within("an offer") { peer.createOffer() })))
        within("the answer") { answered.first { it > before } }
    }
}

/** Runs [block] with two sides that connected and go on telling each other what's needed, and closes both */
internal suspend fun TinyWebRtc.signaling(
    trickle: Boolean = false,
    restartTimeout: Duration = Duration.ZERO,
    network: Network? = null,
    block: suspend CoroutineScope.(offering: Side, answering: Side) -> Unit,
) {
    val config = PeerConfig(trickle = trickle, restartTimeout = restartTimeout)
    val offering = Side(connect(config))
    val answering = Side(connect(config))
    if (network != null) use(network, offering, answering)
    try {
        coroutineScope {
            launch { offering.run(answering.inbox) }
            launch { answering.run(offering.inbox) }
            offering.offer(answering)
            answering.peer.checkConnected(offering.peer)
            block(offering, answering)
            coroutineContext.cancelChildren()
        }
    } finally {
        offering.peer.close()
        answering.peer.close()
    }
}

/** Lets the two sides reach each other through [network] only, from their next offer or answer on */
internal fun use(network: Network, offering: Side, answering: Side) {
    offering.change = { through(it, network.address, network.offeringPort) }
    answering.change = { through(it, network.address, network.answeringPort) }
}

/** [sdp] with one candidate, which is [port] of [address], and nothing that lets others follow */
private fun through(sdp: String, address: String, port: Int): String =
    sdp.trimEnd().lines().filterNot { it.startsWith("a=candidate:") }.joinToString("\r\n") +
        "\r\na=candidate:1 1 udp 2122260223 $address $port typ host\r\n"
