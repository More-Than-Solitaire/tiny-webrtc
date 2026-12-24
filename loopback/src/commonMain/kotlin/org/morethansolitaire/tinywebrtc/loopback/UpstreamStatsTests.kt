package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import org.morethansolitaire.tinywebrtc.ChannelStats
import org.morethansolitaire.tinywebrtc.ConnectionStats
import org.morethansolitaire.tinywebrtc.IceTransportPolicy
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.time.Duration
import kotlin.time.TimeSource

/** [UpstreamTests] of stats and settings (WPT's webrtc/ and webrtc-stats/ at 3623b535a68c). Each throws if it fails. */
class UpstreamStatsTests(private val webRtc: TinyWebRtc) {
    /** WPT RTCConfiguration-iceTransportPolicy.html: "iceTransportPolicy "relay" on offerer should prevent candidate gathering" */
    @Throws(Exception::class)
    suspend fun aRelayPolicyFindsNoCandidatesToOffer() = findsNoCandidates { it.createOffer() }

    /** WPT RTCConfiguration-iceTransportPolicy.html: "iceTransportPolicy "relay" on answerer should prevent candidate gathering" */
    @Throws(Exception::class)
    suspend fun aRelayPolicyFindsNoCandidatesToAnswer() {
        val offering = webRtc.connect()
        try {
            val offer = within("the offer") { offering.createOffer() }
            findsNoCandidates { it.acceptOffer(offer) }
        } finally {
            offering.close()
        }
    }

    /** Fails unless [step] of a connection that may only use TURN servers, and has none, ends it with a failure, trickling or not */
    private suspend fun findsNoCandidates(step: suspend (PeerConnection) -> Unit) = listOf(false, true).forEach { trickle ->
        val peer = webRtc.connect(PeerConfig(iceTransportPolicy = IceTransportPolicy.RELAY, trickle = trickle))
        try {
            // one that trickles has a description before it knows that there are no candidates
            if (trickle) runCatching { within("the description") { step(peer) } } else failure { step(peer) }
            peer.closed()
            check("TURN" in peer.failure?.message.orEmpty()) { "It failed for something else: ${peer.failure}" }
            val candidates = within("the end of the candidates") { peer.candidates.toList() }
            check(candidates.all { it.isLast }) { "It found ${candidates.map { it.candidate }}" }
        } finally {
            peer.close()
        }
    }

    /** WPT RTCPeerConnection-getStats.https.html: "getStats() with no argument should succeed" and "getStats succeeds on a closed peerconnection" */
    @Throws(Exception::class)
    suspend fun statsWorkOnNewAndClosedConnections() {
        val new = webRtc.connect()
        checkUnknown(new.stats())
        new.close()
        checkUnknown(new.stats())
        webRtc.connected { offering, answering ->
            offering.close()
            checkUnknown(offering.stats())
            answering.closed()
            checkUnknown(answering.stats())
        }
    }

    /** Returns once the connection has closed */
    private suspend fun PeerConnection.closed() = channel.closed()

    /** Fails if anything is known in [stats] */
    private fun checkUnknown(stats: ConnectionStats) = with(stats) {
        val known = listOfNotNull(route, roundTripTime, bytesSent, bytesReceived)
        check(known.isEmpty() && channels.isEmpty()) { "Known without a connection: $known, and ${channels.size} channels" }
    }

    /** WPT RTCPeerConnection-getStats.https.html: "getStats() audio contains candidate-pair stats" */
    @Throws(Exception::class)
    suspend fun tellsTheRoundTripTime() {
        val start = TimeSource.Monotonic.markNow()
        webRtc.connected { offering, answering ->
            listOf(offering, answering).forEach { side ->
                val time = side.statsWhen("a round trip") { it.roundTripTime != null }.roundTripTime
                check(time != null && time >= Duration.ZERO && time <= start.elapsedNow()) { "It's $time" }
            }
        }
    }

    /** WPT RTCDataChannel-stats.html: "Check that RTCDataChannelStats are present" and "have a valid initial state" */
    @Throws(Exception::class)
    suspend fun aChannelStartsWithNothing() = webRtc.connected { offering, answering ->
        listOf(offering, answering).forEach { side ->
            // what a web view says can be from just before the channel opened
            val stats = side.statsWhen("the channel") { it.channels.isNotEmpty() }
            check(stats.channels.keys == setOf(side.channel)) { "There are ${stats.channels.size} channels" }
            with(side.count(stats)) { check(bytesSent == 0L && bytesReceived == 0L) { "Sent $bytesSent and received $bytesReceived" } }
        }
    }

    /**
     * WPT RTCDataChannel-stats.html: "Check that RTCDataChannelStats messages/bytes Sent/Received are correct for various strings" and "for
     * various binary messages", without counting messages, which this library doesn't tell
     */
    @Throws(Exception::class)
    suspend fun countsTheBytesOfMessages() = webRtc.connected { offering, answering ->
        listOf(offering, answering).forEach { side -> side.statsWhen("the channel") { side.channel in it.channels } }
        val messages = listOf("hello", "世界你好").flatMap { listOf(Message.Text(it), Message.Binary(it.encodeToByteArray())) }
        var each = 0L
        messages.forEach { message ->
            listOf(offering to answering, answering to offering).forEach { (sending, receiving) ->
                val sent = sending.count(sending.stats()).bytesSent
                val received = receiving.count(receiving.stats()).bytesReceived
                check(sent == each && received == each) { "Sent $sent and received $received instead of $each" }
                val size =
                    when (message) {
                        is Message.Text -> message.text.encodeToByteArray().size.also { check(sending.send(message.text)) { "Not sent" } }
                        is Message.Binary -> message.bytes.size.also { check(sending.send(message.bytes)) { "Not sent" } }
                    }
                receiving.next()
                // a web view can answer with stats it made up to 50 ms before
                val after = sending.statsWhen("the message to be counted") { sending.count(it).bytesSent != sent }
                check(sending.count(after).bytesSent == sent + size) {
                    "Sent $size bytes, and it's ${sending.count(after).bytesSent - sent}"
                }
                val then = receiving.statsWhen("the message to be counted") { receiving.count(it).bytesReceived != received }
                check(receiving.count(then).bytesReceived == received + size) {
                    "Received $size bytes, and it's ${receiving.count(then).bytesReceived - received}"
                }
            }
            each += if (message is Message.Text) message.text.encodeToByteArray().size else (message as Message.Binary).bytes.size
        }
    }

    /** What [stats] has about the main channel */
    private fun PeerConnection.count(stats: ConnectionStats): ChannelStats =
        checkNotNull(stats.channels[channel]) { "The channel isn't in it" }
}

/** The first stats that are [enough], for which it asks again and again; [what] says what's missing if that never comes */
internal suspend fun PeerConnection.statsWhen(what: String, enough: (ConnectionStats) -> Boolean): ConnectionStats = within(what) {
    var stats = stats()
    while (!enough(stats)) {
        delay(50)
        stats = stats()
    }
    stats
}
