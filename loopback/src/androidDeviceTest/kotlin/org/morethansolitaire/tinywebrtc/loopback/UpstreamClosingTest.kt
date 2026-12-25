package org.morethansolitaire.tinywebrtc.loopback

import android.content.Context
import android.content.ContextWrapper
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PageWebRtc
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import java.lang.ref.WeakReference
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** [UpstreamClosingTests] in the device's WebView */
class UpstreamClosingTest {
    /** The tests, with the library under test */
    private val upstream = UpstreamClosingTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext))

    @Test
    fun closingEndsEveryStep() = runBlocking { upstream.closingEndsEveryStep() }

    @Test
    fun canCloseAfterEachStep() = runBlocking { upstream.canCloseAfterEachStep() }

    @Test
    fun canCloseInsideACollector() = runBlocking { upstream.canCloseInsideACollector() }

    @Test
    fun canCloseAChannelInsideItsCollector() = runBlocking { upstream.canCloseAChannelInsideItsCollector() }

    @Test
    fun nobodyHasToHoldAChannel() = runBlocking { upstream.nobodyHasToHoldAChannel() }

    @Test
    fun bufferedAmountCountsBytes() = runBlocking { upstream.bufferedAmountCountsBytes() }

    @Test
    fun deliversAFullBufferWithAnId() = runBlocking { upstream.deliversAFullBufferWithAnId() }

    /** Android's testDisposeOnFactoryCreationThreadWaitsForTeardown: connecting and closing on the main thread don't hold it up */
    @Test
    fun theMainThreadNeverWaits() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val webRtc = TinyWebRtc(instrumentation.targetContext)
        repeat(5) {
            var took = 0L
            instrumentation.runOnMainSync {
                val start = System.nanoTime()
                webRtc.connect().close()
                took = (System.nanoTime() - start) / 1_000_000
            }
            // loading a web view for the first time takes long, and has to be on this thread
            check(it == 0 || took < 200) { "It took $took ms" }
        }
    }

    /** WPT RTCPeerConnection-GC.https.html: a connection the app has forgotten still answers, until the other side closes */
    @Test
    fun nobodyHasToHoldAConnection() = runBlocking {
        val webRtc = TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext)
        val offering = webRtc.connect()
        try {
            forgotten(webRtc, offering)
            repeat(20) { number ->
                Runtime.getRuntime().gc()
                check(offering.send("$number") && offering.nextText() == "$number back") { "Not what was sent" }
            }
        } finally {
            offering.close()
        }
    }

    /** Connects [offering] with a side that only its own collector knows from then on */
    private suspend fun forgotten(webRtc: TinyWebRtc, offering: PeerConnection) {
        val answering = webRtc.connect()
        offering.acceptAnswer(answering.acceptOffer(offering.createOffer()))
        CoroutineScope(Dispatchers.Default).launch { answering.incoming.collect { answering.send("${(it as Message.Text).text} back") } }
        offering.opened()
        // Chrome 74 may hand over the first message before it says that the channel is open, when this side can't answer yet
        answering.opened()
    }

    /** A connection is held while it's open and no longer, whoever ends it: this side, the other side, or the system that ends the page */
    @Test
    fun aClosedConnectionIsFreed() = runBlocking {
        val held = mutableListOf<Pair<String, WeakReference<out Any>>>()
        val webRtc = TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext) as PageWebRtc
        val watched = PageWebRtc(isSupported = true) { webRtc.newPage().also { held += "a page" to WeakReference(it) } }
        connectAndEnd(watched, held) { offering, _ -> offering.close() }
        connectAndEnd(watched, held) { _, answering -> answering.close() }
        connectAndEnd(watched, held) { _, _ -> crash(held.last { it.first == "a page" }.second.get()!!) }
        // a page that closes has a while to send what waits
        val left = { held.filter { it.second.get() != null }.map { it.first } }
        val isFreed = withTimeoutOrNull(60.seconds) {
            while (left().isNotEmpty()) {
                Runtime.getRuntime().gc()
                delay(200.milliseconds)
            }
        }
        check(held.size == 12 && isFreed != null) { "Of ${held.size}, still there: ${left()}" }
    }

    /** Has two sides of [webRtc] connect, adds them to [held] and ends them with [end]; returns once both are closed */
    private suspend fun connectAndEnd(
        webRtc: TinyWebRtc,
        held: MutableList<Pair<String, WeakReference<out Any>>>,
        end: suspend (offering: PeerConnection, answering: PeerConnection) -> Unit,
    ) {
        val offering = webRtc.connect()
        val answering = webRtc.connect()
        held += listOf("a side that offered" to WeakReference(offering), "a side that answered" to WeakReference(answering))
        offering.acceptAnswer(answering.acceptOffer(offering.createOffer()))
        offering.opened()
        answering.opened()
        end(offering, answering)
        within("both sides to close") {
            listOf(offering, answering).forEach { side -> side.state.first { it == PeerConnectionState.CLOSED } }
        }
    }

    /** Ends the process of [page], which it shares with every other page of the app, as the system may */
    private fun crash(page: Any) = InstrumentationRegistry.getInstrumentation().runOnMainSync {
        val web = page.javaClass.getDeclaredField("web").apply { isAccessible = true }
        (web.get(page) as WebView).loadUrl("chrome://crash")
    }

    /** An open connection holds the application and not the context it was made with, such as an activity that's long gone */
    @Test
    fun anOpenConnectionHoldsNoActivity() = runBlocking {
        val sides = mutableListOf<PeerConnection>()
        val contexts = connectWithContexts(sides)
        try {
            within("the contexts to go") {
                while (areHeld(contexts)) {
                    Runtime.getRuntime().gc()
                    delay(50.milliseconds)
                }
            }
            check(sides.size == 2 && sides.all { it.state.value == PeerConnectionState.OPEN }) { "It's no longer open" }
        } finally {
            sides.forEach { it.close() }
        }
    }

    /** Whether something still holds one of [references]; a function of its own, as what called `get` can hold the object itself until it returns */
    private fun areHeld(references: List<WeakReference<out Any>>): Boolean = references.any { it.get() != null }

    /** Connects two [sides], each made with a context of its own that stands for an activity, and returns those */
    private suspend fun connectWithContexts(sides: MutableList<PeerConnection>): List<WeakReference<Context>> {
        val contexts = List(2) { ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) }
        sides += contexts.map { TinyWebRtc(it).connect() }
        val (offering, answering) = sides
        offering.acceptAnswer(answering.acceptOffer(offering.createOffer()))
        sides.forEach { it.opened() }
        return contexts.map { WeakReference(it) }
    }

    /** Returns once this side is open */
    private suspend fun PeerConnection.opened() = within("the connection") { state.first { it == PeerConnectionState.OPEN } }
}
