package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

        /** What [refusal] says */
        var refusal: String? = null

        /** Each script run, in order */
        val scripts = mutableListOf<String>()

        override fun refusal(device: Device): String? = refusal

        override fun run(script: String) {
            scripts += script
        }

        override fun close(afterMs: Long) = Unit
    }

    /** The page of the connection under test */
    private val page = FakePage()

    /** A connection that does this with [video], whose page is making an offer */
    private fun TestScope.offering(video: VideoConfig?): PeerConnection {
        val peer = PagePeerConnection(page, PeerConfig(video = video))
        backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { runCatching { peer.createOffer() } }
        return peer
    }

    @Test
    fun hasTheOtherSidesVideoUntilItCloses() = runTest {
        val peer = offering(VideoConfig())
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
        offering(null)
        assertFalse("window.open" in page.html || "video: '" in page.html)
        assertFalse(page.setup!!.opens || page.setup!!.plays)
        offering(VideoConfig())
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

    /** A connection that can send its camera and has made its offer */
    private fun TestScope.filming(): PeerConnection {
        val peer = offering(VideoConfig(camera = true))
        listOf("sdp 0\na=candidate:", "described 0\n", "gathered 0\n").forEach(page.listener!!::onPosted)
        return peer
    }

    @Test
    fun theCameraIsOnOnceThePageSendsIt() = runTest {
        val peer = filming()
        val started = async(start = CoroutineStart.UNDISPATCHED) { peer.startCamera(CameraConfig(CameraFacing.BACK, 640, 480, 15)) }
        val size = "width: { ideal: 640 }, height: { ideal: 480 }, frameRate: { ideal: 15 }"
        assertEquals("startCamera(1, { facingMode: 'environment', $size })", page.scripts.last())
        assertNull(peer.localVideo.value)
        page.listener!!.onPosted("camera 0\nON")
        page.listener!!.onPosted("video 0\nlocal\n640 480")
        page.listener!!.onPosted("accepted 1\n")
        started.await()
        assertEquals(CameraState.ON, peer.camera.value)
        val track = assertNotNull(peer.localVideo.value)
        assertEquals(VideoSize(640, 480), track.size.value)
        assertNull(peer.remoteVideo.value)
        page.listener!!.onPosted("camera 0\nPAUSED")
        assertEquals(CameraState.PAUSED, peer.camera.value)
        assertSame(track, peer.localVideo.value)
        peer.stopCamera()
        assertEquals("stopCamera()", page.scripts.last())
        page.listener!!.onPosted("camera 0\nOFF")
        assertNull(peer.localVideo.value)
        assertNull(track.size.value)
    }

    @Test
    fun aCameraThatCantBeUsedLeavesTheConnection() = runTest {
        val peer = filming()
        val before = page.scripts.size
        page.refusal = "No permission"
        assertEquals("No permission", assertFailsWith<PeerConnectionException> { peer.startCamera() }.message)
        // Android's camera would never answer again if the page had asked for it
        assertEquals(before, page.scripts.size)
        page.refusal = null
        val refused = async(start = CoroutineStart.UNDISPATCHED) { runCatching { peer.startCamera() } }
        page.listener!!.onPosted("rejected 1\nNotAllowedError")
        assertEquals("NotAllowedError", refused.await().exceptionOrNull()?.message)
        assertEquals(PeerConnectionState.CONNECTING, peer.state.value)
    }

    @Test
    fun theCameraNeedsAConnectionThatCanSendIt() = runTest {
        assertFailsWith<IllegalStateException> { offering(VideoConfig()).startCamera() }
        assertFailsWith<IllegalStateException> { offering(VideoConfig(camera = true)).startCamera() }
        assertTrue(page.setup!!.camera && !page.setup!!.microphone)
        assertFailsWith<IllegalArgumentException> { CameraConfig(width = 0) }
    }

    @Test
    fun givingUpOnTheCameraStopsIt() = runTest {
        val peer = filming()
        val started = async(start = CoroutineStart.UNDISPATCHED) { peer.startCamera() }
        started.cancel()
        started.join()
        assertEquals("stopCamera()", page.scripts.last())
    }

    @Test
    fun closingEndsTheCamera() = runTest {
        val peer = filming()
        page.listener!!.onPosted("camera 0\nON")
        peer.close()
        assertEquals(CameraState.OFF, peer.camera.value)
        page.listener!!.onPosted("camera 0\nPAUSED")
        assertEquals(CameraState.OFF, peer.camera.value)
        assertNull(peer.localVideo.value)
    }
}
