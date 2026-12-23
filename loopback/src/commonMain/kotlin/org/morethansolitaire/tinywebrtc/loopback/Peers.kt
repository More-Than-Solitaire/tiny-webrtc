package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionException
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Runs [block] with two connected sides, and closes both; [changeOffer] is what the network does to the offer on its way */
internal suspend fun TinyWebRtc.connected(
    channel: ChannelConfig = ChannelConfig(label = "loopback"),
    changeOffer: (String) -> String = { it },
    block: suspend (offering: PeerConnection, answering: PeerConnection) -> Unit,
) {
    val offering = connect(PeerConfig(channel = channel))
    val answering = connect()
    try {
        val offer = within("the offer") { offering.createOffer() }
        check("a=candidate:" in offer) { "The offer has no ICE candidates: $offer" }
        val answer = within("the answer") { answering.acceptOffer(changeOffer(offer)) }
        within("the answer to be taken") { offering.acceptAnswer(answer) }
        listOf(offering, answering).forEach { side ->
            val state = within("the connection") { side.state.first { it != PeerConnectionState.CONNECTING } }
            check(state == PeerConnectionState.OPEN) { "It didn't open: ${side.failure}" }
        }
        block(offering, answering)
    } finally {
        offering.close()
        answering.close()
    }
}

/** The next message */
internal suspend fun PeerConnection.next(): Message = within("a message") { incoming.first() }

/** The next message, which has to be text */
internal suspend fun PeerConnection.nextText(): String = (next() as Message.Text).text

/** Fails unless [block] throws a [PeerConnectionException] */
internal suspend fun failure(block: suspend () -> Unit) {
    val thrown =
        try {
            within("a failure") { block() }
            null
        } catch (ex: PeerConnectionException) {
            ex
        }
    checkNotNull(thrown) { "It should have failed" }
}

/** What [block] returns, or an error that says [what] didn't come; generous, for a slow emulator */
internal suspend fun <T> within(what: String, limit: Duration = 60.seconds, block: suspend () -> T): T = try {
    withTimeout(limit) { block() }
} catch (ex: TimeoutCancellationException) {
    throw IllegalStateException("Waited $limit for $what", ex)
}
