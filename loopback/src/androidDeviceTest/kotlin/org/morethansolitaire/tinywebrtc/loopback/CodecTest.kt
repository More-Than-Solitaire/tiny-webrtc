package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [CodecTests] in the device's WebView */
class CodecTest {
    /** For each test, as a page that doesn't answer mustn't hold up the others */
    @get:Rule
    val limit: Timeout = Timeout.seconds(180)

    /** The tests, with the library under test */
    private val tests = CodecTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext))

    @Test
    fun sendsWithWhatEachSideLikes() = inWebPage { tests.sendsWithWhatEachSideLikes(it) }

    @Test
    fun goesOnWithoutACodecThereIsnt() = inWebPage { tests.goesOnWithoutACodecThereIsnt(it) }

    @Test
    fun showsPicturesThoughTheEncoderGivesNone() = inWebPage { tests.showsPicturesThoughTheEncoderGivesNone(it) }

    @Test
    fun givesAnotherAppTheLargestOfSeveralSizes() = inWebPage { tests.givesAnotherAppTheLargestOfSeveralSizes(it) }

    @Test
    fun keepsToTheLimits() = inWebPage { tests.keepsToTheLimits(it) }
}
