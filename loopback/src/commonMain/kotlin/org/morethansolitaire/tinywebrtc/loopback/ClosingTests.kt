package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Closing right after sending, on networks that are slow, lose packets or let none through: either all of it arrives, or the other side is told */
class ClosingTests(private val webRtc: TinyWebRtc, private val newNetwork: () -> Network) {
    /** Everything arrives on a line that takes much longer than the 30 seconds that a closed connection has without anything getting through */
    @Throws(Exception::class)
    suspend fun aSlowLineGetsEverything() {
        val (got, failure) = close(texts = 40, size = 3_000) { it.rate = 3_000 }
        check(got == 40 && failure == null) { "Got $got of 40, with the failure $failure" }
    }

    /** The other side is told if nothing gets through but the end */
    @Throws(Exception::class)
    suspend fun aBlockedLineIsTold() {
        val (got, failure) = close(texts = 60, size = 10_000) { it.largestPacket = 300 }
        check(got < 60) { "Everything arrived" }
        check(failure != null && ("may be lost" in failure || "can't be reached" in failure)) {
            "Got $got of 60, with the failure $failure"
        }
    }

    /** Lost packets alone make no failure of a connection that was closed after everything arrived */
    @Throws(Exception::class)
    suspend fun lostPacketsAreNoFailure() = repeat(3) {
        coroutineScope { List(4) { async { close(texts = 20, size = 1_000) { it.lost = 10 } } }.awaitAll() }.forEach { (got, failure) ->
            // its goodbye can get lost too, and then nobody can tell
            check(got == 20 && (failure == null || "can't be reached" in failure)) { "Got $got of 20, with the failure $failure" }
        }
    }

    /** Sends [texts] of [size] over a line that [change] makes worse, and closes; returns how many arrived, and the other side's failure */
    private suspend fun close(texts: Int, size: Int, change: (Line) -> Unit): Pair<Int, String?> {
        val network = newNetwork()
        var result: Pair<Int, String?> = 0 to null
        try {
            webRtc.signaling(network = network) { offering, answering ->
                val all = List(texts) { "$it ".padEnd(size, 'x') }
                change(network.line)
                all.forEach { check(offering.peer.send(it)) { "Not sent" } }
                offering.peer.close()
                // Closing may take 10 minutes where only small packets get through: old web views' own ones are answered (338 s seen in Chrome 69).
                val got = within("the end", 11.minutes) { answering.peer.incoming.toList() }.map { (it as Message.Text).text }
                check(got == all.take(got.size)) { "Not what was sent" }
                within("the other side closing") { answering.peer.state.first { it == PeerConnectionState.CLOSED } }
                check(answering.peer.failure?.message == answering.peer.channel.failure?.message) { "The channel has another failure" }
                result = got.size to answering.peer.failure?.message
            }
        } finally {
            network.close()
        }
        return result
    }
}
