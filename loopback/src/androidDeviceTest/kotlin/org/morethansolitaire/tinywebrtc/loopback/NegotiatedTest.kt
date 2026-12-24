package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [NegotiatedTests] in the device's WebView */
class NegotiatedTest {
    /** The tests, with the library under test */
    private val tests = NegotiatedTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext))

    @Test
    fun nothingIsSentTooEarly() = runBlocking { tests.nothingIsSentTooEarly() }

    @Test
    fun refusesAnOfferWithOtherIds() = runBlocking { tests.refusesAnOfferWithOtherIds() }

    @Test
    fun closingBeforeConnectingReachesTheOtherSide() = runBlocking { tests.closingBeforeConnectingReachesTheOtherSide() }

    @Test
    fun aWebPageCanAgree() = inWebPage { tests.aWebPageCanAgree(it) }
}
