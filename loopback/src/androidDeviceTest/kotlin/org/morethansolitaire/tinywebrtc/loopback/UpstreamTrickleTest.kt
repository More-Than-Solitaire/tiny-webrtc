package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [UpstreamTrickleTests] in the device's WebView */
class UpstreamTrickleTest {
    /** The tests, with the library under test */
    private val upstream = UpstreamTrickleTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext))

    @Test
    fun candidatesOfOneSideAreEnough() = runBlocking { upstream.candidatesOfOneSideAreEnough() }

    @Test
    fun candidatesSayWhereTheyBelong() = runBlocking { upstream.candidatesSayWhereTheyBelong() }

    @Test
    fun takesTheEndOfTheCandidates() = runBlocking { upstream.takesTheEndOfTheCandidates() }

    @Test
    fun takesCandidatesThatSayLess() = runBlocking { upstream.takesCandidatesThatSayLess() }

    @Test
    fun refusesBadCandidates() = runBlocking { upstream.refusesBadCandidates() }

    @Test
    fun refusesCandidatesAfterClosing() = runBlocking { upstream.refusesCandidatesAfterClosing() }
}
