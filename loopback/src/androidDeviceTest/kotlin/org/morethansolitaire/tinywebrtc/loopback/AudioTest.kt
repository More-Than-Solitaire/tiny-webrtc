package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [AudioTests] in the device's WebView */
class AudioTest {
    /** The tests, with the library under test */
    private val tests = AudioTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext))

    @Test
    fun playsWhatAPageAnswersWith() = inWebPage { tests.playsWhatAPageAnswersWith(it) }

    @Test
    fun playsWhatAPageOffers() = inWebPage { tests.playsWhatAPageOffers(it) }

    @Test
    fun canBeMuted() = inWebPage { tests.canBeMuted(it) }

    @Test
    fun turnsDownAudioNobodyWants() = inWebPage { tests.turnsDownAudioNobodyWants(it) }

    @Test
    fun bothSidesCanListen() = runBlocking { tests.bothSidesCanListen() }
}
