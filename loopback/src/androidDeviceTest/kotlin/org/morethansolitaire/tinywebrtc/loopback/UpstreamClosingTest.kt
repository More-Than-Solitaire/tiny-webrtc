package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.Message
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc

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
    }

    /** Returns once this side is open */
    private suspend fun PeerConnection.opened() = within("the connection") { state.first { it == PeerConnectionState.OPEN } }
}
