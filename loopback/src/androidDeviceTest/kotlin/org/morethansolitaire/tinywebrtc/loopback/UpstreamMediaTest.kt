package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [UpstreamMediaTests] in the device's WebView */
class UpstreamMediaTest {
    /** For each test, as a web view that doesn't answer mustn't hold up the others */
    @get:Rule
    val limit: Timeout = Timeout.seconds(240)

    /** The tests, with the library under test */
    private val upstream =
        UpstreamMediaTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext), isOld = webViewVersion() < 80)

    @Test
    fun aCallGoesBothWays() = inWebPage { upstream.aCallGoesBothWays(it) }

    @Test
    fun mediaGoesOneWay() = inWebPage { upstream.mediaGoesOneWay(it) }

    @Test
    fun anAnswerTurnsDownMedia() {
        assumeNotChrome91("still announces the sound that the answer turned down")
        inWebPage { upstream.anAnswerTurnsDownMedia(it) }
    }

    @Test
    fun theChannelsLineCanEnd() {
        assumeWebView(80, "takes no such offer from its own page")
        assumeNotChrome91("refuses its own offer once a line ended")
        inWebPage { upstream.theChannelsLineCanEnd(it) }
    }

    @Test
    fun turnsDownWhatTheAppDoesNotWant() {
        assumeWebView(72, "takes audio and video nobody asked for, so the other side can't tell")
        inWebPage { upstream.turnsDownWhatTheAppDoesNotWant(it) }
    }

    @Test
    fun mediaEndsAndComesBack() {
        assumeWebView(80, "doesn't tell the other side which line its page stopped")
        assumeNotChrome91("refuses its own offer once a line ended")
        inWebPage { upstream.mediaEndsAndComesBack(it) }
    }

    @Test
    fun mediaJoinsAConnectionWithChannelsOnly() {
        assumeNotChrome91("has other candidates once sound or video joins")
        inWebPage { upstream.mediaJoinsAConnectionWithChannelsOnly(it) }
    }

    @Test
    fun offersTurnMediaAround() = inWebPage { upstream.offersTurnMediaAround(it) }

    @Test
    fun answersHaveWhatBothWant() = inWebPage { upstream.answersHaveWhatBothWant(it) }

    @Test
    fun offersCanLeaveOutWhoseItIs() = inWebPage { upstream.offersCanLeaveOutWhoseItIs(it) }

    @Test
    fun linesCanHaveNoNames() {
        assumeWebView(80, "takes no answer without names, or stays silent then")
        inWebPage { upstream.linesCanHaveNoNames(it) }
    }

    @Test
    fun twoVideosAreToldApart() = inWebPage { upstream.twoVideosAreToldApart(it) }

    @Test
    fun theFirstLineCanEnd() {
        assumeWebView(80, "doesn't tell the other side which line its page stopped")
        assumeNotChrome91("refuses its own offer once a line ended")
        inWebPage { upstream.theFirstLineCanEnd(it) }
    }

    @Test
    fun theOnlyLineCanEnd() {
        assumeWebView(80, "doesn't tell the other side which line its page stopped")
        inWebPage { upstream.theOnlyLineCanEnd(it) }
    }

    @Test
    fun mediaFlowsThroughIceRestarts() = inWebPage { upstream.mediaFlowsThroughIceRestarts(it) }

    @Test
    fun mediaFlowsWhenBothOfferAtOnce() = inWebPage { upstream.mediaFlowsWhenBothOfferAtOnce(it) }

    @Test
    fun mediaJoinsWhileThisSideOffers() = inWebPage { upstream.mediaJoinsWhileThisSideOffers(it) }

    @Test
    fun turnedPicturesArriveTurned() = inWebPage { upstream.turnedPicturesArriveTurned(it) }

    @Test
    fun closesWhileFramesCome() = inWebPage { upstream.closesWhileFramesCome(it) }

    @Test
    fun aServerMayWantSeveralSizes() {
        assumeTrue("Chrome 74 sends all of them, which its own page can't show", webViewVersion() !in 70..79)
        inWebPage { upstream.aServerMayWantSeveralSizes(it) }
    }

    @Test
    fun linesCanComeLittleByLittle() = inWebPage { upstream.linesCanComeLittleByLittle(it) }
}
