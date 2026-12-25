package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.morethansolitaire.tinywebrtc.PageWebRtc
import org.morethansolitaire.tinywebrtc.ScriptPage
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tests with one side in this device's WebView, and the other in the Chrome of the computer the emulator is on, which has today's WebRTC. All others have
 * the same web view on both sides, so they can't notice what two versions make of each other. Skipped unless it's run with `computerPages`.
 */
class OtherVersionTest {
    /** The library in this device */
    private val here = TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext) as PageWebRtc

    @Before
    fun needsTheComputer() = assumeTrue(
        "There is no computer with pages",
        InstrumentationRegistry.getArguments().getString("computerPages") == "true",
    )

    /** Runs [test] with the offering side here and the answering one on the computer, and then the other way round; the tests connect the offering one first */
    private fun bothWays(test: suspend (TinyWebRtc) -> Unit) = runBlocking {
        for (isFirstHere in listOf(true, false)) {
            val number = AtomicInteger()
            val pages: () -> ScriptPage = { if ((number.getAndIncrement() % 2 == 0) == isFirstHere) here.newPage() else ComputerPage() }
            try {
                test(PageWebRtc(true, pages))
            } catch (ex: Exception) {
                throw IllegalStateException(
                    "With the offer from ${if (isFirstHere) "Chrome ${webViewVersion()}" else "the computer"}: ${ex.message}",
                    ex,
                )
            }
        }
    }

    @Test
    fun carriesMessages() = bothWays { Loopback(it).carriesMessages() }

    @Test
    fun deliversALastMessage() = bothWays { Loopback(it).deliversALastMessage() }

    @Test
    fun sendsALot() = bothWays { Loopback(it).sendsALot() }

    @Test
    fun deliversEveryChannelOnClose() = bothWays { Loopback(it, canGetStuck = webViewVersion() < 80).deliversEveryChannelOnClose() }

    @Test
    fun channelsGoOnThroughNewOffers() = bothWays { RenegotiationTests(it, ::UdpNetwork).channelsGoOnThroughNewOffers() }

    @Test
    fun bothSidesOfferAtOnce() = bothWays { RenegotiationTests(it, ::UdpNetwork).bothSidesOfferAtOnce() }

    @Test
    fun channelsOfBothSidesStayApart() = bothWays { UpstreamChannelTests(it).channelsOfBothSidesStayApart() }

    @Test
    fun theOtherSideGetsTheConfiguration() = bothWays { UpstreamChannelTests(it).theOtherSideGetsTheConfiguration() }

    @Test
    fun deliversAFullBufferOfBytesOnClose() = bothWays { UpstreamTests(it).deliversAFullBufferOfBytesOnClose() }

    @Test
    fun announcedChannelsGetOtherIds() = bothWays { UpstreamNegotiatedTests(it).announcedChannelsGetOtherIds() }
}
