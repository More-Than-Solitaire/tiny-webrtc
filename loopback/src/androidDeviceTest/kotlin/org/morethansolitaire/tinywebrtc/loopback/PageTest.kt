package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [PageTests] in the device's WebView */
class PageTest {
    @Test
    fun anAddressBlocksAsMuch() =
        runBlocking { PageTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext)).anAddressBlocksAsMuch() }
}
