package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Tests of [PeerConnection.remoteVideo], with the test posting as the page's script does */
class VideoTrackTest {
    /** A page whose script is the test */
    private class FakePage : ScriptPage {
        /** What [load] was given; null before */
        var listener: ScriptPageListener? = null

        /** What [load] was given; empty before */
        var html = ""

        /** What [load] was given; null before */
        var setup: PageSetup? = null

        override fun load(html: String, setup: PageSetup, listener: ScriptPageListener) {
            this.html = html
            this.setup = setup
            this.listener = listener
        }

        override fun refusal(device: Device): String? = null

        override fun run(script: String) = Unit

        override fun close(afterMs: Long) = Unit
    }

    /** The page of the connection under test */
    private val page = FakePage()

    /** A connection that does this with [video], whose page is making an offer */
    private fun TestScope.offering(video: Media): PeerConnection {
        val peer = PagePeerConnection(page, PeerConfig(video = video))
        backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { runCatching { peer.createOffer() } }
        return peer
    }

    @Test
    fun hasTheOtherSidesVideoUntilItCloses() = runTest {
        val peer = offering(Media.RECEIVE)
        assertNull(peer.remoteVideo.value)
        page.listener!!.onPosted("video 0\nremote\n")
        val track = assertNotNull(peer.remoteVideo.value)
        assertNull(track.size.value)
        page.listener!!.onPosted("video 0\nremote\n640 480")
        assertEquals(VideoSize(640, 480), track.size.value)
        page.listener!!.onPosted("video 0\nremote\n")
        assertNull(track.size.value)
        page.listener!!.onPosted("video 0\nremote\n480 640")
        assertSame(track, peer.remoteVideo.value)
        peer.close()
        assertNull(peer.remoteVideo.value)
        assertNull(track.size.value)
        // the page still ends
        page.listener!!.onPosted("video 0\nremote\n640 480")
        assertNull(peer.remoteVideo.value)
    }

    @Test
    fun onlyLoadsWhatVideoNeedsWithVideo() = runTest {
        offering(Media.NONE)
        assertFalse("window.open" in page.html || "video: '" in page.html)
        assertFalse(page.setup!!.opens || page.setup!!.plays)
        offering(Media.RECEIVE)
        assertContains(page.html, "window.open")
        assertContains(page.html, "wants = { video: 'recvonly' }")
        assertTrue(page.setup!!.opens && page.setup!!.plays)
        assertNull(page.setup!!.address)
    }

    @Test
    fun showsAVideoInTheShapeTheAppChose() {
        assertEquals("show('remote', 'contain')", VideoScript.show("remote", VideoScale.FIT))
        assertEquals("show('remote', 'cover')", VideoScript.show("remote", VideoScale.FILL))
    }
}
