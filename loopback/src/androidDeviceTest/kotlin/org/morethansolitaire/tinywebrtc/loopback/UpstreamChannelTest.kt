package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [UpstreamChannelTests] in the device's WebView */
class UpstreamChannelTest {
    /** The tests, with the library under test */
    private val upstream = UpstreamChannelTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext))

    @Test
    fun anIncomingChannelCanSendAtOnce() = runBlocking { upstream.anIncomingChannelCanSendAtOnce() }

    @Test
    fun anIncomingChannelCanSendAndClose() = runBlocking { upstream.anIncomingChannelCanSendAndClose() }

    @Test
    fun theOtherSideGetsTheConfiguration() {
        assumeWebView(72, "loses one of these channels")
        runBlocking { upstream.theOtherSideGetsTheConfiguration() }
    }

    @Test
    fun channelsCanHaveTheSameLabel() = runBlocking { upstream.channelsCanHaveTheSameLabel() }

    @Test
    fun aClosedConnectionGivesClosedChannels() = runBlocking { upstream.aClosedConnectionGivesClosedChannels() }

    @Test
    fun closingAChannelClosesItOnTheOtherSide() = runBlocking { upstream.closingAChannelClosesItOnTheOtherSide() }

    @Test
    fun channelsOpenEchoAndCloseRepeatedly() = runBlocking { upstream.channelsOpenEchoAndCloseRepeatedly() }

    @Test
    fun closingTheConnectionClosesManyChannels() = runBlocking { upstream.closingTheConnectionClosesManyChannels() }

    @Test
    fun channelsOfBothSidesStayApart() = runBlocking { upstream.channelsOfBothSidesStayApart() }

    @Test
    fun manyChannelsOpenAndCloseFromBothSides() = runBlocking { upstream.manyChannelsOpenAndCloseFromBothSides() }
}
