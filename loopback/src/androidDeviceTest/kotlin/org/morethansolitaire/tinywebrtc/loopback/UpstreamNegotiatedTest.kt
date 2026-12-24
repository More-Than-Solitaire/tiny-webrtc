package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [UpstreamNegotiatedTests] in the device's WebView */
class UpstreamNegotiatedTest {
    /** The tests, with the library under test */
    private val upstream = UpstreamNegotiatedTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext))

    @Test
    fun sendsDifferentTypesInOrder() = runBlocking { upstream.sendsDifferentTypesInOrder() }

    @Test
    fun smallMessagesStayApartFromALargeOne() = runBlocking { upstream.smallMessagesStayApartFromALargeOne() }

    @Test
    fun closingAChannelClosesItOnTheOtherSide() = runBlocking { upstream.closingAChannelClosesItOnTheOtherSide() }

    @Test
    fun channelsEchoAndClose() = runBlocking { upstream.channelsEchoAndClose() }

    @Test
    fun closingTheConnectionClosesManyChannels() = runBlocking { upstream.closingTheConnectionClosesManyChannels() }

    @Test
    fun announcedChannelsGetOtherIds() = runBlocking { upstream.announcedChannelsGetOtherIds() }

    @Test
    fun takesUnusualChannels() = runBlocking { upstream.takesUnusualChannels() }

    @Test
    fun theHighestIdWorksOrFails() = runBlocking { upstream.theHighestIdWorksOrFails() }

    @Test
    fun isNeverAnnounced() = runBlocking { upstream.isNeverAnnounced() }
}
