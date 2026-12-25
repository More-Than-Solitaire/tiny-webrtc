package org.morethansolitaire.tinywebrtc.loopback

import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.ChannelConfig
import org.morethansolitaire.tinywebrtc.PageWebRtc
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.ScriptPage
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What a connection makes of it when the system ends the process of its page */
class EndedPageTest {
    /** The library under test */
    private val webRtc = TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext) as PageWebRtc

    /** The pages of [watched], in the order they were made */
    private val pages = CopyOnWriteArrayList<ScriptPage>()

    /** [webRtc], whose pages are in [pages] */
    private val watched = PageWebRtc(isSupported = true) { webRtc.newPage().also { pages += it } }

    /** The WebView of [page] right now, or null if it has none; only used on the main thread */
    private fun webOf(page: ScriptPage): WebView? =
        page.javaClass.getDeclaredField("web").apply { isAccessible = true }.get(page) as WebView?

    /** Returns once [page] has no WebView, and nothing holds the page any more for being loaded */
    private suspend fun untilGone(page: ScriptPage) = within("the page to go", 40.seconds) {
        val loaded = Class.forName("org.morethansolitaire.tinywebrtc.WebViewScriptPageKt").getDeclaredField("loaded").apply {
            isAccessible =
                true
        }
        var isThere = true
        while (isThere) {
            delay(100.milliseconds)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                isThere =
                    webOf(page) != null || page in (loaded.get(null) as Set<*>)
            }
        }
    }

    /** Ends the process of the page that's made [number]th as soon as it has another WebView than [before], and returns that */
    private suspend fun endAtOnce(number: Int, before: WebView? = null): WebView = within("the page's web view") {
        var ended: WebView? = null
        while (ended == null) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                // it takes the place of what the page is loading
                ended = pages.getOrNull(number)?.let(::webOf)?.takeIf { it !== before }?.also { it.loadUrl("chrome://crash") }
            }
            delay(1.milliseconds)
        }
        ended!!
    }

    /** One that said nothing yet loads again, and has all that the app asked for meanwhile, once */
    @Test
    fun aPageThatSaidNothingLoadsAgain() = runBlocking {
        val offering = watched.connect()
        val answering = watched.connect()
        try {
            coroutineScope {
                val offer = async(Dispatchers.Default) { offering.createOffer() }
                endAtOnce(0)
                val channels = listOf("one", "two").map { offering.openChannel(ChannelConfig(label = it)) }
                val answer = answering.acceptOffer(within("the offer") { offer.await() })
                within("the answer to be taken") { offering.acceptAnswer(answer) }
                answering.checkConnected(offering)
                for (channel in channels) {
                    within("the channel") { channel.state.first { it == PeerConnectionState.OPEN } }
                    check(channel.send(channel.config.label)) { "Not sent" }
                }
                val there = List(2) { within("a channel") { answering.incomingChannels.first() } }
                check(there.map { it.nextText() } == listOf("one", "two")) { "Not what was sent" }
                val count = answering.stats().channels.size
                check(count == 3) { "There are $count channels" }
            }
        } finally {
            offering.close()
            answering.close()
        }
    }

    /** The same for a page that answers; every page of an app is in the same process, so the one that made the offer is gone */
    @Test
    fun aPageThatAnswersLoadsAgain() = runBlocking {
        val offering = webRtc.connect()
        val offer = within("the offer") { offering.createOffer() }
        offering.close()
        val answering = watched.connect()
        try {
            coroutineScope {
                val answer = async(Dispatchers.Default) { answering.acceptOffer(offer) }
                endAtOnce(0)
                check("a=candidate:" in within("the answer") { answer.await() }) { "The answer has no ICE candidates" }
            }
        } finally {
            answering.close()
        }
    }

    /** The second end is a failure, and doesn't take long */
    @Test
    fun aSecondEndIsAFailure() = runBlocking {
        val offering = watched.connect()
        coroutineScope {
            val offer = async(Dispatchers.Default) { runCatching { offering.createOffer() } }
            endAtOnce(0, before = endAtOnce(0))
            val failure = within("the failure", 10.seconds) { offer.await() }.exceptionOrNull()
            check(failure != null && offering.state.value == PeerConnectionState.CLOSED && offering.failure != null) { "It's $failure" }
            untilGone(pages[0])
        }
    }

    /** One that's closed while it would load again stays closed, without a failure or a WebView */
    @Test
    fun aClosedPageDoesNotLoadAgain() = runBlocking {
        val offering = watched.connect()
        coroutineScope {
            val offer = async(Dispatchers.Default) { runCatching { offering.createOffer() } }
            endAtOnce(0)
            offering.close()
            check(within("the offer to end", 10.seconds) { offer.await() }.isFailure) { "There's an offer" }
            check(offering.failure == null) { "It failed: ${offering.failure}" }
            // it would have loaded by then
            delay(2.seconds)
            InstrumentationRegistry.getInstrumentation().runOnMainSync { check(webOf(pages[0]) == null) { "It loaded again" } }
        }
    }
}
