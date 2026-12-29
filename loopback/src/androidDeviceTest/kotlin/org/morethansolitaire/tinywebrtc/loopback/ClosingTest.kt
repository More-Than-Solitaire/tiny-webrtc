package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [ClosingTests] in the device's WebView */
class ClosingTest {
    /** The tests, with the library under test */
    private val tests = ClosingTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext), ::UdpNetwork)

    @Test
    fun aSlowLineGetsEverything() = runBlocking { tests.aSlowLineGetsEverything() }

    @Test
    fun aBlockedLineIsTold() = runBlocking { tests.aBlockedLineIsTold() }

    @Test
    fun lostPacketsAreNoFailure() = runBlocking { tests.lostPacketsAreNoFailure() }
}
