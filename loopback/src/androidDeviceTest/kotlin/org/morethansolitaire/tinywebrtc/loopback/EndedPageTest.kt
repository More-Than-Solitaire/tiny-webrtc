package org.morethansolitaire.tinywebrtc.loopback

import android.os.Handler
import android.os.Looper
import android.webkit.RenderProcessGoneDetail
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
import org.morethansolitaire.tinywebrtc.PageSetup
import org.morethansolitaire.tinywebrtc.PageWebRtc
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.ScriptPage
import org.morethansolitaire.tinywebrtc.ScriptPageListener
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What a connection makes of it when the system ends the process of its page */
class EndedPageTest {
    /** The library under test */
    private val webRtc = TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext) as PageWebRtc

    /** The main thread, where the library's pages do everything */
    private val main = Handler(Looper.getMainLooper())

    /** The page that [connect] made last */
    private lateinit var page: EndingPage

    /** A connection whose page [ends] that often, each time right after it was loaded; [first] runs before the first end */
    private fun connect(ends: Int, first: (PeerConnection) -> Unit = {}): PeerConnection {
        lateinit var peer: PeerConnection
        peer = PageWebRtc(isSupported = true) { EndingPage(webRtc.newPage(), ends) { first(peer) }.also { page = it } }.connect()
        return peer
    }

    /**
     * A [page] that's told that the system ended its process, when it can't have said anything yet. Really ending it with `chrome://crash` takes some 3 s on a
     * phone, and until then the page may say something or be closed.
     */
    private inner class EndingPage(private val page: ScriptPage, private var ends: Int, private val first: () -> Unit) :
        ScriptPage by page {
        /** The WebView it had after each time it could have loaded, or null for none; only used on the main thread until it's settled */
        val views = CopyOnWriteArrayList<Any>()

        override fun load(html: String, setup: PageSetup, listener: ScriptPageListener) {
            // A page needs no thread of the app to run and say something, so nothing the app does is surely faster. This one does nothing at first.
            val quiet = "<script>\nfor (const start = Date.now(); Date.now() - start < $QUIET_MS;);\n"
            check("<script>\n" in html) { "The page starts in another way now" }
            main.post {
                page.load(html.replaceFirst("<script>\n", quiet), setup, listener)
                first()
                main.post(::loaded)
            }
        }

        /** Runs right after the page was loaded, or would have been */
        private fun loaded() {
            views += web() ?: "none"
            if (ends-- <= 0) return
            web()?.let { it.webViewClient.onRenderProcessGone(it, Killed) }
            main.post(::loaded)
        }

        /** The page's WebView right now, or null if it has none */
        private fun web() = page.javaClass.getDeclaredField("web").apply { isAccessible = true }.get(page) as WebView?

        /** Whether the page has a WebView, or something holds the page for being loaded */
        fun isThere(): Boolean {
            val loaded = Class.forName("org.morethansolitaire.tinywebrtc.WebViewScriptPageKt").getDeclaredField("loaded")
            loaded.isAccessible = true
            return web() != null || page in (loaded.get(null) as Set<*>)
        }
    }

    /** That Android ended the process, as it does to have more memory */
    private object Killed : RenderProcessGoneDetail() {
        override fun didCrash() = false

        override fun rendererPriorityAtExit() = WebView.RENDERER_PRIORITY_BOUND
    }

    /** One that said nothing yet loads again, and has all that the app asked for meanwhile, once */
    @Test
    fun aPageThatSaidNothingLoadsAgain() = runBlocking {
        val offering = connect(ends = 1)
        val answering = webRtc.connect()
        try {
            coroutineScope {
                val offer = async(Dispatchers.Default) { offering.createOffer() }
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
                // WebRTC may take a moment until it counts them
                within("the channels in the stats") { while (answering.stats().channels.size < 3) delay(50.milliseconds) }
                val count = answering.stats().channels.size
                check(count == 3) { "There are $count channels" }
                check(page.views.distinct().size == 2 && "none" !in page.views) { "It had ${page.views}" }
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
        val answering = connect(ends = 1)
        try {
            check("a=candidate:" in within("the answer") { answering.acceptOffer(offer) }) { "The answer has no ICE candidates" }
            check(page.views.distinct().size == 2 && "none" !in page.views) { "It had ${page.views}" }
        } finally {
            answering.close()
        }
    }

    /** The second end is a failure, and doesn't take long */
    @Test
    fun aSecondEndIsAFailure() = runBlocking {
        val offering = connect(ends = 2)
        val failure = within("the failure", 10.seconds) { runCatching { offering.createOffer() } }.exceptionOrNull()
        check(failure != null && offering.state.value == PeerConnectionState.CLOSED && offering.failure != null) { "It's $failure" }
        within("the page to go", 10.seconds) { while (onMain { page.isThere() }) delay(100.milliseconds) }
        check(page.views.distinct().size == 3 && page.views.last() == "none") { "It had ${page.views}" }
    }

    /** One whose process ends after it was closed stays closed, without a failure or another WebView */
    @Test
    fun aClosedPageDoesNotLoadAgain() = runBlocking {
        val offering = connect(ends = 1) { it.close() }
        val failure = within("the offer to end", 10.seconds) { runCatching { offering.createOffer() } }.exceptionOrNull()
        check(failure != null && offering.failure == null) { "It's $failure, and it failed: ${offering.failure}" }
        within("what comes after the end", 10.seconds) { while (page.views.size < 2) delay(10.milliseconds) }
        check(page.views.last() == "none") { "It loaded again" }
    }

    /** What [block] returns on the main thread */
    private fun <T> onMain(block: () -> T): T {
        var result: T? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private companion object {
        /** For how long a page does nothing when it starts, in ms, which is when the tests end it */
        const val QUIET_MS = 1000
    }
}
