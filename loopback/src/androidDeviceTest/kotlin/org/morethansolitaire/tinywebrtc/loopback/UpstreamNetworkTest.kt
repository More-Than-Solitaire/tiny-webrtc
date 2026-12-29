package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [UpstreamNetworkTests] in the device's WebView */
class UpstreamNetworkTest {
    /** The tests, with the library under test */
    private val upstream = UpstreamNetworkTests(
        TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext),
        safePacket = when (webViewVersion()) {
            in 70..79 -> 1_237
            in 1..69 -> 1_229
            else -> 1_225
        },
        ::UdpNetwork,
    )

    @Test
    fun dataSentInAShortOutageArrives() = runBlocking { upstream.dataSentInAShortOutageArrives() }

    @Test
    fun whatIsSentInAnOutageFollowsItsChannel() = runBlocking { upstream.whatIsSentInAnOutageFollowsItsChannel() }

    @Test
    fun smallPacketsAreEnough() = runBlocking { upstream.smallPacketsAreEnough() }

    @Test
    fun tooSmallPacketsLoseNothing() = runBlocking { upstream.tooSmallPacketsLoseNothing() }

    @Test
    fun channelsOpenAndCloseOnASlowNetwork() = runBlocking { upstream.channelsOpenAndCloseOnASlowNetwork() }

    @Test
    fun nothingIsSentAfterClosing() = runBlocking { upstream.nothingIsSentAfterClosing() }

    @Test
    fun aLinkThatNeverComesUpFails() = runBlocking { upstream.aLinkThatNeverComesUpFails() }

    @Test
    fun theOfferingSideCanBeTheClient() {
        assumeWebView(80, "refuses an offer that insists on a role")
        assumeNotChrome91("refuses its own answer to an offer that insists on a role")
        runBlocking { upstream.theOfferingSideCanBeTheClient() }
    }

    @Test
    fun aWrongFingerprintNeverConnects() {
        assumeWebView(70, "never says that it can't connect")
        runBlocking { upstream.aWrongFingerprintNeverConnects() }
    }

    @Test
    fun tooManyChannelsSaySo() = runBlocking { upstream.tooManyChannelsSaySo() }
}
