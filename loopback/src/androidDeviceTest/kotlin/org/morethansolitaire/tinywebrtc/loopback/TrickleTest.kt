package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [TrickleTests] in the device's WebView */
class TrickleTest {
    /** The tests, with the library under test */
    private val tests = TrickleTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext))

    @Test
    fun bothSidesTrickle() = runBlocking { tests.bothSidesTrickle() }

    @Test
    fun onlyTheOfferingSideTrickles() = runBlocking { tests.onlyTheOfferingSideTrickles() }

    @Test
    fun onlyTheAnsweringSideTrickles() = runBlocking { tests.onlyTheAnsweringSideTrickles() }

    @Test
    fun candidatesCanComeFirst() = runBlocking { tests.candidatesCanComeFirst() }

    @Test
    fun aWebPageCanTrickle() = inWebPage { tests.aWebPageCanTrickle(it) }

    @Test
    fun closingEndsTheCandidates() = runBlocking { tests.closingEndsTheCandidates() }
}
