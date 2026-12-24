package org.morethansolitaire.tinywebrtc.loopback

import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.morethansolitaire.tinywebrtc.AudioConfig
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Checks of [webRtc] with audio and no data channel, as calls on some servers are. Audio [canBeSilent] in web views from 2019, which also
 * [noticeLate] that the other side closed, only once nothing comes from it, as iOS does now and then.
 */
class NoChannelTests(
    private val webRtc: TinyWebRtc,
    private val newNetwork: () -> Network,
    private val canBeSilent: Boolean = false,
    private val noticeLate: Boolean = false,
) {
    /** Opens with a page whose offer has no line for channels, plays its audio, and closes when the page does */
    @Throws(Exception::class)
    suspend fun opensWithAnOfferWithoutChannels(page: WebPage) {
        val peer = webRtc.connect(PeerConfig(audio = AudioConfig()))
        try {
            page.runSoon(TALKING_PAGE)
            page.runSoon("add(); pc.createOffer().then(describe).catch(failed); ''")
            page.runSoon("accept(${inPage(within("the answer") { peer.acceptOffer(page.next("sdp")) })}); ''")
            peer.checkOpen()
            check(peer.channel.state.value == PeerConnectionState.CONNECTING && !peer.send("hello")) { "It has a channel" }
            peer.audio("the tone", canBeSilent) { it.isPlaying && it.level > 0.005 }
            peer.checkRefuses()
            page.runSoon("pc.close(); ''")
            peer.checkCloses()
        } finally {
            peer.close()
        }
    }

    /** Opens though a page turns the channels in this side's offer down */
    @Throws(Exception::class)
    suspend fun opensWithAnAnswerWithoutChannels(page: WebPage) {
        val peer = webRtc.connect(PeerConfig(audio = AudioConfig()))
        try {
            page.runSoon(TALKING_PAGE)
            val waiting = peer.openChannel(ChannelConfig(label = "waiting"))
            page.runSoon("take(${inPage(within("the offer") { peer.createOffer() })}); ''")
            peer.acceptAnswer(withoutChannels(page.next("sdp")))
            peer.checkOpen()
            waiting.closed()
            check(!peer.send("hello")) { "It has a channel" }
            peer.audio("the tone", canBeSilent) { it.isPlaying && it.level > 0.005 }
            peer.checkRefuses()
        } finally {
            peer.close()
        }
    }

    /** A connection with channels only ends at once, and says why, if a page offers only audio, or turns its channels down */
    @Throws(Exception::class)
    suspend fun endsIfChannelsAreAllItHas(page: WebPage) {
        for (offers in listOf(true, false)) {
            val peer = webRtc.connect()
            try {
                page.runSoon(TALKING_PAGE)
                failure {
                    if (offers) {
                        page.runSoon("add(); pc.createOffer().then(describe).catch(failed); ''")
                        peer.acceptOffer(page.next("sdp"))
                    } else {
                        page.runSoon("take(${inPage(peer.createOffer())}); ''")
                        peer.acceptAnswer(withoutChannels(page.next("sdp")))
                    }
                }
                check(peer.state.value == PeerConnectionState.CLOSED) { "It's ${peer.state.value}" }
                check("no data channels" in peer.failure?.message.orEmpty()) { "It says ${peer.failure?.message}" }
            } finally {
                peer.close()
            }
        }
    }

    /** Ends at once too if a page turns down everything there is, as no link would ever come up */
    @Throws(Exception::class)
    suspend fun endsIfEverythingIsTurnedDown(page: WebPage) {
        val peer = webRtc.connect(PeerConfig(audio = AudioConfig()))
        try {
            page.runSoon(TALKING_PAGE)
            page.runSoon("take(${inPage(within("the offer") { peer.createOffer() })}); ''")
            val answer = withoutChannels(page.next("sdp")).lines().filterNot { it.startsWith("a=group:") }.joinToString("\r\n")
            failure { peer.acceptAnswer(answer.replace(Regex("\\bm=audio \\d+"), "m=audio 0")) }
            check(peer.state.value == PeerConnectionState.CLOSED && peer.failure != null) { "It's ${peer.state.value}" }
        } finally {
            peer.close()
        }
    }

    /** Two sides that want no main channel connect without any, come back after the link was lost, and one closes when the other does */
    @Throws(Exception::class)
    suspend fun nobodyNeedsAChannel() {
        val old = newNetwork()
        val new = newNetwork()
        val config = PeerConfig(channel = null, audio = AudioConfig(), restartTimeout = 60.seconds)
        val offering = Side(webRtc.connect(config))
        val answering = Side(webRtc.connect(config))
        val both = listOf(offering.peer, answering.peer)
        try {
            coroutineScope {
                use(old, offering, answering)
                launch { offering.run(answering.inbox) }
                launch { answering.run(offering.inbox) }
                check("m=application" !in within("the offer") { offering.peer.createOffer() }) { "It offers channels" }
                offering.offer(answering)
                both.forEach { it.checkOpen() }
                old.isDown = true
                both.forEach { side -> within("the link to go") { side.state.first { it == PeerConnectionState.INTERRUPTED } } }
                use(new, offering, answering)
                both.forEach { it.checkOpen() }
                coroutineContext.cancelChildren()
            }
            offering.peer.close()
            answering.peer.checkCloses(waits = config.restartTimeout)
        } finally {
            both.forEach { it.close() }
            old.close()
            new.close()
        }
    }

    /** A side that needs no main channel can use the one the other side opens, and goes on when that closes */
    @Throws(Exception::class)
    suspend fun aChannelDoesntDecideForWhoNeedsNone() {
        val offering = webRtc.connect(PeerConfig(audio = AudioConfig()))
        val answering = webRtc.connect(PeerConfig(channel = null, audio = AudioConfig()))
        try {
            offering.acceptAnswer(within("the answer") { answering.acceptOffer(offering.createOffer()) })
            listOf(offering, answering).forEach { it.checkOpen() }
            answering.channel.opened()
            check(offering.send("hello") && answering.nextText() == "hello") { "Not what was sent" }
            check(answering.send("hello") && offering.nextText() == "hello") { "Not what was sent" }
            // so that the other side has more than its main channel
            val other = offering.openChannel(ChannelConfig(label = "other")).opened()
            answering.nextChannel().opened()
            answering.channel.close()
            offering.channel.closed()
            check(other.send("still here")) { "Not sent" }
            delay(1.seconds)
            check(answering.state.value == PeerConnectionState.OPEN) { "It's ${answering.state.value}" }
        } finally {
            offering.close()
            answering.close()
        }
    }

    /** Fails unless this opens */
    private suspend fun PeerConnection.checkOpen() {
        val now = within("the connection") { state.first { it != PeerConnectionState.CONNECTING && it != PeerConnectionState.INTERRUPTED } }
        check(now == PeerConnectionState.OPEN) { "It closed: $failure" }
    }

    /** Fails unless a new channel ends at once, for a reason, and leaves the connection as it is */
    private suspend fun PeerConnection.checkRefuses() {
        val channel = openChannel(ChannelConfig(label = "none"))
        within("the refusal", limit = 5.seconds) { channel.state.first { it == PeerConnectionState.CLOSED } }
        check(channel.failure != null) { "It doesn't say why" }
        check(state.value == PeerConnectionState.OPEN) { "The connection is ${state.value}" }
    }

    /** Fails unless this closes soon after the other side did, or, where it's noticed late, once it [waits] no longer for the link to come back */
    private suspend fun PeerConnection.checkCloses(waits: Duration = Duration.ZERO): Duration {
        val from = TimeSource.Monotonic.markNow()
        within("the end", limit = if (noticeLate) 60.seconds + waits else 5.seconds) {
            while (state.value !=
                PeerConnectionState.CLOSED
            ) {
                delay(20.milliseconds)
            }
        }
        check(noticeLate || failure == null) { "It failed: $failure" }
        return from.elapsedNow().also { println("Closed after $it") }
    }

    /** An [answer] whose line for channels is turned down, as a browser never does by itself */
    private fun withoutChannels(answer: String): String {
        val parts = answer.split(Regex("(?=\\bm=)"))
        val line = parts.first { it.startsWith("m=application") }
        val mid = Regex("a=mid:(\\S+)").find(line)!!.groupValues[1]
        val group = Regex("a=group:BUNDLE(.*)")
        return parts.joinToString("") { if (it == line) it.replace(Regex("^m=application \\d+"), "m=application 0") else it }.lines()
            .mapNotNull { text ->
                val others = group.matchEntire(text)?.let { it.groupValues[1].trim().split(' ') - mid } ?: return@mapNotNull text
                // there's no group of nothing
                if (others.isEmpty()) null else "a=group:BUNDLE ${others.joinToString(" ")}"
            }.joinToString("\r\n")
    }
}
