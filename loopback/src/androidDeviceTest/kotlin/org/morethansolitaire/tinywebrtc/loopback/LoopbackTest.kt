package org.morethansolitaire.tinywebrtc.loopback

import android.os.Build
import android.webkit.WebView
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
    fun carriesEmptyMessages() {
        val version = if (Build.VERSION.SDK_INT >= 26) WebView.getCurrentWebViewPackage()?.versionName else null
        assumeTrue("The WebView is $version", (version?.substringBefore('.')?.toIntOrNull() ?: 0) >= 100)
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
    fun closesAChannelWhileAnotherIsBusy() = runBlocking { Loopback(webRtc).closesAChannelWhileAnotherIsBusy() }

    @Test
    fun deliversEveryChannelOnClose() = runBlocking { Loopback(webRtc).deliversEveryChannelOnClose() }

    @Test
    fun closesWithItsLastChannel() = runBlocking { Loopback(webRtc).closesWithItsLastChannel() }

    @Test
    fun closesItsMainChannelBeforeItOpens() = runBlocking { Loopback(webRtc).closesItsMainChannelBeforeItOpens() }
}
