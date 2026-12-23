package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [Loopback] in the device's WebView */
class LoopbackTest {
    /** The library under test */
    private val webRtc = TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext)

    @Test
    fun theDeviceHasAWebView() = assertTrue(webRtc.isSupported)

    @Test
    fun carriesMessages() = runBlocking { Loopback(webRtc).carriesMessages() }

    @Test
    fun sendsALot() = runBlocking { Loopback(webRtc).sendsALot() }

    @Test
    fun refusesABadDescription() = runBlocking { Loopback(webRtc).refusesABadDescription() }
}
