package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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
    fun answersTheFirstMessage() = runBlocking { Loopback(webRtc).answersTheFirstMessage() }

    @Test
    fun carriesEmptyMessages() {
        assumeTrue("The WebView is ${webViewVersion()}", webViewVersion() >= 100)
        runBlocking { Loopback(webRtc).carriesEmptyMessages() }
    }

    @Test
    fun deliversALastMessage() = runBlocking { Loopback(webRtc).deliversALastMessage() }

    @Test
    fun sendsALot() = runBlocking { Loopback(webRtc).sendsALot() }

    @Test
    fun refusesABadDescription() = runBlocking { Loopback(webRtc).refusesABadDescription() }

    @Test
    fun tellsHowItIsDoing() = runBlocking { Loopback(webRtc).tellsHowItIsDoing() }

    @Test
    fun usesOnlyTurnServers() = TurnServer().use { runBlocking { Loopback(webRtc).usesOnlyTurnServers(it.iceServer) } }

    @Test
    fun changesToATurnServer() = TurnServer().use { old ->
        TurnServer().use { new -> runBlocking { Loopback(webRtc).changesToATurnServer(old.iceServer, new.iceServer, end = old::close) } }
    }

    @Test
    fun refusesABadServer() = runBlocking { Loopback(webRtc).refusesABadServer() }

    @Test
    fun statesTheLargestMessageItTakes() = runBlocking { Loopback(webRtc).statesTheLargestMessageItTakes(tears = webViewVersion() < 100) }

    @Test
    fun closesAChannelWhileAnotherIsBusy() {
        assumeNotChrome91("can stall for good when several channels are busy, as in 1 of 7 tries here")
        runBlocking { Loopback(webRtc).closesAChannelWhileAnotherIsBusy() }
    }

    @Test
    fun deliversEveryChannelOnClose() {
        // the app is told that something may be lost, but this test wants all of it
        assumeNotChrome91("can stall for good when several channels are busy, and then closing loses what waits")
        runBlocking { Loopback(webRtc, canGetStuck = webViewVersion() < 80).deliversEveryChannelOnClose() }
    }

    @Test
    fun closesWithItsLastChannel() = runBlocking { Loopback(webRtc).closesWithItsLastChannel() }

    @Test
    fun closesItsMainChannelBeforeItOpens() = runBlocking { Loopback(webRtc).closesItsMainChannelBeforeItOpens() }
}
