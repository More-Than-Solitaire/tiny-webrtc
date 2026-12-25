package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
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
}
