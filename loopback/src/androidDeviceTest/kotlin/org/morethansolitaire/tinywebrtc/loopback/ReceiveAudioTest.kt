package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [ReceiveAudioTests] in the device's WebView */
class ReceiveAudioTest {
    /** The tests, with the library under test */
    private val tests =
        ReceiveAudioTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext))

    @Test
    fun playsWhatAPageAnswersWith() = inWebPage { tests.playsWhatAPageAnswersWith(it) }

    @Test
    fun playsWhatAPageOffers() = inWebPage { tests.playsWhatAPageOffers(it) }

    @Test
    fun playsAsLoudAsTheAppSays() = inWebPage { tests.playsAsLoudAsTheAppSays(it, onlyMutes = false) }

    @Test
    fun turnsDownAudioNobodyWants() {
        assumeWebView(72, "takes audio nobody asked for, though it doesn't play it")
        inWebPage { tests.turnsDownAudioNobodyWants(it) }
    }

    @Test
    fun goesOnWhenAnotherCallCloses() = inWebPage { one -> inWebPage { two -> tests.goesOnWhenAnotherCallCloses(one, two) } }

    @Test
    fun playsRightAfterAnotherCall() = inWebPage { one ->
        inWebPage { two -> inWebPage { three -> tests.playsRightAfterAnotherCall(listOf(one, two, three)) } }
    }

    @Test
    fun isHeardOnceThereIsAnOutput() = inWebPage { other ->
        inWebPage { one -> inWebPage { two -> tests.isHeardOnceThereIsAnOutput(other, one, two) } }
    }

    @Test
    fun isHeardAgainOnceThereIsAnOutput() = inWebPage { other ->
        // each call has an output of its own from then on
        assumeTrue(webViewVersion() < 92)
        inWebPage { one -> inWebPage { two -> tests.isHeardAgainOnceThereIsAnOutput(other, one, two) } }
    }

    @Test
    fun bothSidesCanListen() = runBlocking { tests.bothSidesCanListen() }
}
