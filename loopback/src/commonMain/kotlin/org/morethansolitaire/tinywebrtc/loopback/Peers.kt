package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withTimeout
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.DataChannel
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionException
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.io.encoding.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Runs [block] with two connected sides, and closes both. [changeOffer] is what the network does to the offer on its way, and [before]
 * runs before there's an offer.
 */
internal suspend fun TinyWebRtc.connected(
    channel: ChannelConfig = ChannelConfig(label = "loopback"),
    changeOffer: (String) -> String = { it },
    before: (offering: PeerConnection, answering: PeerConnection) -> Unit = { _, _ -> },
    offeringConfig: PeerConfig = PeerConfig(channel = channel),
    answeringConfig: PeerConfig = PeerConfig(),
    block: suspend (offering: PeerConnection, answering: PeerConnection) -> Unit,
) {
    val offering = connect(offeringConfig)
    val answering = connect(answeringConfig)
    try {
        before(offering, answering)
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

/** The next message in this channel, which has to be text */
internal suspend fun DataChannel.nextText(): String = (within("a message") { incoming.first() } as Message.Text).text

/** The texts that are still to come in this channel, once the other side has closed it */
internal suspend fun DataChannel.rest(): List<String> = within("the channel closing") {
    incoming.toList()
}.map { (it as Message.Text).text }

/** The next channel the other side opens */
internal suspend fun PeerConnection.nextChannel(): DataChannel = within("a channel") { incomingChannels.first() }

/** This channel, once it's open */
internal suspend fun DataChannel.opened(): DataChannel {
    val state = within("the channel opening") { state.first { it != PeerConnectionState.CONNECTING } }
    check(state == PeerConnectionState.OPEN) { "The channel didn't open: $failure" }
    return this
}

/** Returns once this channel has closed */
internal suspend fun DataChannel.closed() {
    within("the channel closing") { state.first { it == PeerConnectionState.CLOSED } }
}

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

/**
 * Runs [block], in which this side sends to [other] as fast as it can. If that fails while WebRTC itself has stalled, as Chrome 124's now and then
 * does after losing packets (see ROADMAP.md), it only says so.
 */
internal suspend fun PeerConnection.floods(other: PeerConnection, block: suspend CoroutineScope.() -> Unit) {
    try {
        coroutineScope(block)
    } catch (ex: IllegalStateException) {
        val before = other.stats().bytesReceived
        delay(20.seconds)
        val after = other.stats().bytesReceived
        // a stall lets a message through every 8 seconds or so; with none at all, or nothing left to send, something else is wrong
        val isStalled = before != null && after != null && after - before in 20_000..400_000 && bufferedAmount.value > 0
        if (!isStalled) throw ex
        println("The web view's WebRTC stalled: ${after - before} bytes in 20 seconds, with ${bufferedAmount.value} waiting")
    }
}

/**
 * Waits until the page has counted [count] messages in `got`, and fails if some are lost. If they only come slowly, as while Chrome 124's WebRTC stalls
 * (see [floods]), it just says so.
 */
internal suspend fun WebPage.getsAll(count: Int) {
    suspend fun got() = runSoon("String(got)").toInt()
    val start = TimeSource.Monotonic.markNow()
    var before = got()
    // no withTimeout, as [runSoon] would take the end of that for its own
    while (before < count && start.elapsedNow() < 60.seconds) {
        delay(100.milliseconds)
        before = got()
    }
    if (before == count) return
    delay(20.seconds)
    val after = got()
    check(after == count || after > before) { "Only $after of $count messages came, and no more in 20 seconds" }
    println("The web view's WebRTC stalled: $before of $count messages after a minute, and $after 20 seconds later")
}

/**
 * The picture that [draw] has a page draw, which gives it in base64. While WebKit's process for graphics hangs, as on a busy Mac, a canvas gives an
 * empty one, mostly for some seconds, so it's drawn again until there's one. If that takes too long, this says so, and not the library, which would refuse it.
 */
internal suspend fun drawnPicture(draw: suspend () -> String): ByteArray = within("a picture to send") {
    var picture = draw()
    while (picture.isEmpty()) {
        delay(100.milliseconds)
        picture = draw()
    }
    Base64.decode(picture)
}

/** What [block] returns, or an error that says [what] didn't come; generous, for a slow emulator */
internal suspend fun <T> within(what: String, limit: Duration = 60.seconds, block: suspend () -> T): T = try {
    withTimeout(limit) { block() }
} catch (ex: TimeoutCancellationException) {
    // one around this that ended first isn't this one's, and whoever set it waits for it
    currentCoroutineContext().ensureActive()
    throw IllegalStateException("Waited $limit for $what", ex)
}
