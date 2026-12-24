package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [ReceiveAudioTests] in the device's WebView */
class ReceiveAudioTest {
    /** The tests, with the library under test */
    private val tests =
        ReceiveAudioTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext), canBeSilent = webViewVersion() < 80)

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
    fun bothSidesCanListen() = runBlocking { tests.bothSidesCanListen() }
}
