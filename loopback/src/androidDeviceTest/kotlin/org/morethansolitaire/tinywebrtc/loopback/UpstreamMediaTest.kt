package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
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
    fun anAnswerTurnsDownMedia() = inWebPage { upstream.anAnswerTurnsDownMedia(it) }

    @Test
    fun theChannelsLineCanEnd() {
        assumeWebView(80, "takes no such offer from its own page")
        inWebPage { upstream.theChannelsLineCanEnd(it) }
    }

    @Test
    fun theFirstLineCanEnd() {
        assumeWebView(80, "doesn't tell the other side which line its page stopped")
        inWebPage { upstream.theFirstLineCanEnd(it) }
    }

    @Test
    fun theOnlyLineCanEnd() {
        assumeWebView(80, "doesn't tell the other side which line its page stopped")
        inWebPage { upstream.theOnlyLineCanEnd(it) }
    }

    @Test
    fun mediaFlowsWhenBothOfferAtOnce() = inWebPage { upstream.mediaFlowsWhenBothOfferAtOnce(it) }

    @Test
    fun mediaJoinsWhileThisSideOffers() = inWebPage { upstream.mediaJoinsWhileThisSideOffers(it) }

    @Test
    fun closesWhileFramesCome() = inWebPage { upstream.closesWhileFramesCome(it) }
}
