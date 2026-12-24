package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [UpstreamTests] in the device's WebView */
class UpstreamTest {
    /** The tests, with the library under test */
    private val upstream = UpstreamTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext))

    @Test
    fun sendsDifferentTypesInOrder() = runBlocking { upstream.sendsDifferentTypesInOrder() }

    @Test
    fun sendsAsSoonAsItOpens() = runBlocking { upstream.sendsAsSoonAsItOpens() }

    @Test
    fun deliversAFullBufferOfTextOnClose() = runBlocking { upstream.deliversAFullBufferOfTextOnClose() }

    @Test
    fun deliversAFullBufferOfBytesOnClose() = runBlocking { upstream.deliversAFullBufferOfBytesOnClose() }

    @Test
    fun opensAndClosesRepeatedly() = runBlocking { upstream.opensAndClosesRepeatedly() }

    @Test
    fun theAnsweringSideCanClose() = runBlocking { upstream.theAnsweringSideCanClose() }

    @Test
    fun sendsVariousSizes() = runBlocking { upstream.sendsVariousSizes() }

    @Test
    fun followsTheOtherSidesMaximum() {
        assumeWebView(72, "cuts off messages over 64 KB if the other side takes more than 256 KB")
        runBlocking { upstream.followsTheOtherSidesMaximum() }
    }

    @Test
    fun sendsUnordered() = runBlocking { upstream.sendsUnordered() }

    @Test
    fun takesUnusualChannels() = runBlocking { upstream.takesUnusualChannels() }
}
