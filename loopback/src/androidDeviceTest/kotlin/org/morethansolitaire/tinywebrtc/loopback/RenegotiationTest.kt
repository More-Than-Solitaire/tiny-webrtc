package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [RenegotiationTests] in the device's WebView, with a time limit each, in ms */
class RenegotiationTest {
    /** The tests, with the library under test */
    private val tests = RenegotiationTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext), ::UdpNetwork)

    @Test(timeout = 180_000)
    fun channelsGoOnThroughNewOffers() = runBlocking { tests.channelsGoOnThroughNewOffers() }

    @Test(timeout = 180_000)
    fun bothSidesOfferAtOnce() {
        assumeWebView(72, "can't take back its own offer for the other side's")
        runBlocking { tests.bothSidesOfferAtOnce() }
    }

    @Test(timeout = 180_000)
    fun anIceRestartGetsTheLinkBack() {
        assumeWebView(72, "doesn't tell when the link is gone")
        runBlocking { tests.anIceRestartGetsTheLinkBack() }
    }

    @Test(timeout = 180_000)
    fun aFailedLinkCanComeBack() {
        assumeWebView(72, "doesn't tell when the link is gone")
        runBlocking { tests.aFailedLinkCanComeBack() }
    }

    @Test(timeout = 180_000)
    fun aLinkThatIsGoneClosesTheConnection() {
        assumeWebView(72, "doesn't tell when the link is gone")
        runBlocking { tests.aLinkThatIsGoneClosesTheConnection() }
    }

    @Test(timeout = 180_000)
    fun refusesWhatIsOutOfDate() = runBlocking { tests.refusesWhatIsOutOfDate() }

    @Test(timeout = 180_000)
    fun candidatesOfTwoDescriptionsCanMix() = runBlocking { tests.candidatesOfTwoDescriptionsCanMix() }

    @Test(timeout = 180_000)
    fun aWebPageThatOffersFirstCanRenegotiate() {
        assumeWebView(72, "can't take back an offer in the test's page")
        inWebPage { tests.aWebPageCanRenegotiate(it, isFirst = true) }
    }

    @Test(timeout = 180_000)
    fun aWebPageThatAnswersFirstCanRenegotiate() {
        assumeWebView(72, "can't take back an offer in the test's page")
        inWebPage { tests.aWebPageCanRenegotiate(it, isFirst = false) }
    }
}
