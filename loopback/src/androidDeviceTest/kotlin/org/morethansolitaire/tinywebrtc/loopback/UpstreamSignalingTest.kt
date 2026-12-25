package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [UpstreamSignalingTests] in the device's WebView */
class UpstreamSignalingTest {
    /** The tests, with the library under test */
    private val upstream = UpstreamSignalingTests(
        TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext),
        lenient =
        webViewVersion() < 80,
    )

    @Test
    fun candidatesCanComeTwice() = runBlocking { upstream.candidatesCanComeTwice() }

    @Test
    fun refusesBadIceNames() = runBlocking { upstream.refusesBadIceNames() }

    @Test
    fun goesOnAfterABadOffer() = runBlocking { upstream.goesOnAfterABadOffer() }

    @Test
    fun goesOnAfterABadAnswer() = runBlocking { upstream.goesOnAfterABadAnswer() }

    @Test
    fun twoRestartsNeedOneOffer() = runBlocking { upstream.twoRestartsNeedOneOffer() }

    @Test
    fun aRestartIsNotSeen() = runBlocking { upstream.aRestartIsNotSeen() }

    @Test
    fun refusesAnAnswerNobodyAskedFor() = runBlocking { upstream.refusesAnAnswerNobodyAskedFor() }

    @Test
    fun theSameOfferCanComeTwice() = runBlocking { upstream.theSameOfferCanComeTwice() }

    @Test
    fun refusesItsOwnOffer() = runBlocking { upstream.refusesItsOwnOffer() }

    @Test
    fun bothFirstOffersAreRefused() = runBlocking { upstream.bothFirstOffersAreRefused() }

    @Test
    fun theOtherSideCanBeIceLite() = runBlocking { upstream.theOtherSideCanBeIceLite() }

    @Test
    fun linesNeedNoMid() = runBlocking { upstream.linesNeedNoMid() }

    @Test
    fun turnsDownWhatNobodyKnows() {
        assumeWebView(80, "leaves such a line out of its answer")
        runBlocking { upstream.turnsDownWhatNobodyKnows() }
    }

    @Test
    fun answersFirefox() = runBlocking { upstream.answersFirefox() }

    @Test
    fun candidatesNobodyCanReachDoNoHarm() = runBlocking { upstream.candidatesNobodyCanReachDoNoHarm() }

    @Test
    fun theStatesComeInOrder() = runBlocking { upstream.theStatesComeInOrder() }

    @Test
    fun offersCanMeetAnyTime() = runBlocking { upstream.offersCanMeetAnyTime() }

    @Test
    fun anOfferHasOnlyNewCandidates() = runBlocking { upstream.anOfferHasOnlyNewCandidates() }

    @Test
    fun aNewChannelIsInTheStats() = runBlocking { upstream.aNewChannelIsInTheStats() }
}
