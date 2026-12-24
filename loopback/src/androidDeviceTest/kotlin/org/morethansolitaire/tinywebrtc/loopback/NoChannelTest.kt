package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [NoChannelTests] in the device's WebView */
class NoChannelTest {
    /** The tests, with the library under test */
    private val tests =
        NoChannelTests(
            TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext),
            ::UdpNetwork,
            canBeSilent = webViewVersion() < 80,
            noticeLate = webViewVersion() < 80,
        )

    @Test(timeout = 180_000)
    fun opensWithAnOfferWithoutChannels() = inWebPage { tests.opensWithAnOfferWithoutChannels(it) }

    @Test(timeout = 180_000)
    fun opensWithAnAnswerWithoutChannels() = inWebPage { tests.opensWithAnAnswerWithoutChannels(it) }

    @Test(timeout = 180_000)
    fun endsIfChannelsAreAllItHas() = inWebPage { tests.endsIfChannelsAreAllItHas(it) }

    @Test(timeout = 180_000)
    fun endsIfEverythingIsTurnedDown() = inWebPage { tests.endsIfEverythingIsTurnedDown(it) }

    @Test(timeout = 180_000)
    fun nobodyNeedsAChannel() = runBlocking { tests.nobodyNeedsAChannel() }

    @Test(timeout = 180_000)
    fun aChannelDoesntDecideForWhoNeedsNone() = runBlocking { tests.aChannelDoesntDecideForWhoNeedsNone() }
}
