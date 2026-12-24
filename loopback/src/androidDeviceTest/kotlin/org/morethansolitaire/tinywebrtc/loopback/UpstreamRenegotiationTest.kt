package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [UpstreamRenegotiationTests] in the device's WebView, with a time limit each, in ms */
class UpstreamRenegotiationTest {
    /** The tests, with the library under test */
    private val upstream =
        UpstreamRenegotiationTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext), ::UdpNetwork)

    @Test(timeout = 180_000)
    fun aClosedConnectionDoesNotRestart() = runBlocking { upstream.aClosedConnectionDoesNotRestart() }

    @Test(timeout = 180_000)
    fun nothingRestartsBeforeTheFirstOffer() = runBlocking { upstream.nothingRestartsBeforeTheFirstOffer() }

    @Test(timeout = 180_000)
    fun aRestartMakesFreshUfrags() = runBlocking { upstream.aRestartMakesFreshUfrags() }

    @Test(timeout = 180_000)
    fun aRestartWaitsForTheAnswer() = runBlocking { upstream.aRestartWaitsForTheAnswer() }

    @Test(timeout = 180_000)
    fun aRestartSurvivesTheOtherSidesOffer() = runBlocking { upstream.aRestartSurvivesTheOtherSidesOffer() }

    @Test(timeout = 180_000)
    fun theOtherSidesRestartIsEnough() = runBlocking { upstream.theOtherSidesRestartIsEnough() }

    @Test(timeout = 180_000)
    fun offersMadeAtOnce() {
        assumeWebView(72, "can't take back its own offer for the other side's")
        runBlocking { upstream.offersMadeAtOnce() }
    }

    @Test(timeout = 180_000)
    fun aChannelIsUsableAfterARestart() = runBlocking { upstream.aChannelIsUsableAfterARestart() }

    @Test(timeout = 180_000)
    fun aChannelIsUsableAtEachStep() = runBlocking { upstream.aChannelIsUsableAtEachStep() }

    @Test(timeout = 180_000)
    fun dataSentInAnOutageArrives() {
        assumeWebView(72, "doesn't tell when the link is gone")
        runBlocking { upstream.dataSentInAnOutageArrives() }
    }
}
