package org.morethansolitaire.tinywebrtc.loopback

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.morethansolitaire.tinywebrtc.TinyWebRtc

/** [UpstreamStatsTests] in the device's WebView */
class UpstreamStatsTest {
    /** The tests, with the library under test */
    private val upstream = UpstreamStatsTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext))

    @Test
    fun aRelayPolicyFindsNoCandidatesToOffer() = runBlocking { upstream.aRelayPolicyFindsNoCandidatesToOffer() }

    @Test
    fun aRelayPolicyFindsNoCandidatesToAnswer() = runBlocking { upstream.aRelayPolicyFindsNoCandidatesToAnswer() }

    @Test
    fun statsWorkOnNewAndClosedConnections() = runBlocking { upstream.statsWorkOnNewAndClosedConnections() }

    @Test
    fun tellsTheRoundTripTime() = runBlocking { upstream.tellsTheRoundTripTime() }

    @Test
    fun aChannelStartsWithNothing() = runBlocking { upstream.aChannelStartsWithNothing() }

    @Test
    fun countsTheBytesOfMessages() = runBlocking { upstream.countsTheBytesOfMessages() }
}
