package org.morethansolitaire.tinywebrtc

import kotlinx.coroutines.CoroutineScope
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

    /** Has the page post [text] */
    private fun posts(text: String) = page.listener!!.onPosted(text)

    @Test
    fun hasTheOtherSidesVideoUntilItCloses() = runTest {
        val peer = offering(VideoConfig())
        assertNull(peer.remoteVideo.value)
        posts("tracks 0\nvideo\n1\n0\n")
        val track = assertNotNull(peer.remoteVideo.value)
        assertNull(track.streamId)
        assertNull(track.size.value)
        posts("video 0\n1\n640 480")
        assertEquals(VideoSize(640, 480), track.size.value)
        posts("video 0\n1\n")
        assertNull(track.size.value)
        posts("video 0\n1\n480 640")
        assertSame(track, peer.remoteVideo.value)
        peer.close()
        assertNull(peer.remoteVideo.value)
        assertNull(track.size.value)
        // the page still ends
        posts("tracks 0\nvideo\n2\n0\n")
        posts("video 0\n1\n640 480")
        assertNull(peer.remoteVideo.value)
        assertTrue(peer.remoteVideos.value.isEmpty())
    }

    @Test
    fun followsSeveralVideos() = runTest {
        val peer = offering(VideoConfig(maxIncoming = 9))
        assertContains(page.html, "wants = { video: { most: 9, sends: false } }")
        posts("tracks 0\nvideo\n1\n0\nanna\n2\nv 1\n<ben>")
        val (anna, ben) = peer.remoteVideos.value
        assertEquals(listOf("0", "anna", "v 1", "<ben>"), listOf(anna.mid, anna.streamId, ben.mid, ben.streamId))
        posts("video 0\n1\n640 480")
        posts("video 0\n2\n320 240")
        assertEquals(VideoSize(640, 480) to VideoSize(320, 240), anna.size.value to ben.size.value)
        // somebody else gets the first line
        posts("tracks 0\nvideo\n3\n0\ncleo\n2\nv 1\n<ben>")
        val (cleo, same) = peer.remoteVideos.value
        assertSame(ben, same)
        assertSame(cleo, peer.remoteVideo.value)
        assertEquals("cleo", cleo.streamId)
        assertNull(anna.size.value)
        // what the page still says about a video that ended changes nothing
        posts("video 0\n1\n640 480")
        assertNull(anna.size.value ?: cleo.size.value)
        posts("tracks 0\nvideo")
        assertTrue(peer.remoteVideos.value.isEmpty())
        assertNull(peer.remoteVideo.value ?: ben.size.value)
    }

    @Test
    fun followsSeveralVoices() = runTest {
        val peer = PagePeerConnection(page, PeerConfig(audio = AudioConfig(maxIncoming = 32)))
        val offer = async(start = CoroutineStart.UNDISPATCHED) { peer.createOffer() }
        listOf("sdp 0\na=candidate:", "described 0\n", "gathered 0\n").forEach(::posts)
        offer.await()
        posts("open 0\n1000")
        posts("tracks 0\naudio\n1\n0\nanna\n2\n1\nben")
        val (anna, ben) = peer.remoteAudios.value
        ben.volume = 0.25
        assertEquals("setVoice(2, 0.25)", page.scripts.last())
        assertFailsWith<IllegalArgumentException> { anna.volume = 1.5 }
        assertEquals(1.0 to 0.25, anna.volume to ben.volume)
        val stats = async(start = CoroutineStart.UNDISPATCHED) { peer.stats() }
        // the last one ended meanwhile
        posts("stats 1\nhost\nhost\n\n\n\n0 10 20\naudio 1  false\naudio 2 0.25 true\naudio 3 1 true")
        with(stats.await()) {
            assertEquals(
                listOf(0.0 to false, 0.25 to true),
                listOf(anna, ben).map {
                    audioTracks[it]!!.level to audioTracks[it]!!.isPlaying
                },
            )
            assertEquals(2, audioTracks.size)
            assertSame(audioTracks[anna], audio)
            assertEquals(setOf(peer.channel), channels.keys)
        }
        peer.close()
        assertTrue(peer.remoteAudios.value.isEmpty())
    }

    @Test
    fun receivesOneToThirtyTwo() {
        for (many in listOf(0, 33)) {
            assertFailsWith<IllegalArgumentException> { VideoConfig(maxIncoming = many) }
            assertFailsWith<IllegalArgumentException> { AudioConfig(maxIncoming = many) }
        }
    }

    @Test
    fun onlyLoadsWhatVideoNeedsWithVideo() = runTest {
        offering(null)
        assertFalse("window.open" in page.html || "video: {" in page.html || "wants" in page.html)
        assertFalse(page.setup!!.opens || page.setup!!.plays)
        offering(VideoConfig())
        assertContains(page.html, "window.open")
        assertContains(page.html, "wants = { video: { most: 1, sends: false } }")
        assertTrue(page.setup!!.opens && page.setup!!.plays)
        assertNull(page.setup!!.address)
    }

    @Test
    fun showsAVideoInTheShapeTheAppChose() {
        assertEquals("show('1', 'contain')", VideoScript.show("1", VideoScale.FIT))
        assertEquals("show('1', 'cover')", VideoScript.show("1", VideoScale.FILL))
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
    fun onlyAnAppWithPicturesHasAPageThatCanDrawThem() = runTest {
        for (video in listOf(null, VideoConfig(), VideoConfig(camera = true))) {
            val html = PeerPage.html(PeerConfig(video = video), "")
            assertContains(html, "content=\"default-src 'none'; script-src 'unsafe-inline'\">")
            assertFalse("drawPicture" in html)
        }
        // on iOS, a worker copies the pictures of others
        assertContains(
            PeerPage.html(PeerConfig(video = VideoConfig()), "", copiesPictures = true),
            "script-src 'unsafe-inline'; worker-src blob:\">",
        )
        assertFalse("worker-src" in PeerPage.html(PeerConfig(), "", copiesPictures = true))
        offering(VideoConfig(pictures = true))
        // nothing that leads anywhere
        assertContains(page.html, "content=\"default-src 'none'; script-src 'unsafe-inline'; img-src data:\">")
        assertContains(page.html, "wants = { video: { most: 1, sends: true } }")
        // no permission of the app, and no address
        assertTrue(!page.setup!!.camera && page.setup!!.address == null)
        assertFailsWith<IllegalStateException> { offering(VideoConfig(camera = true)).sendPictures { ByteArray(1) } }
    }

    @Test
    fun sendsPicturesUntilSomethingElseIsSent() = runTest {
        val peer = PagePeerConnection(page, PeerConfig(video = VideoConfig(pictures = true)))
        val offer = async(start = CoroutineStart.UNDISPATCHED) { peer.createOffer() }
        listOf("sdp 0\na=candidate:", "described 0\n", "gathered 0\n").forEach(::posts)
        offer.await()
        var given = 0
        suspend fun CoroutineScope.sending() = async {
            runCatching { peer.sendPictures { byteArrayOf((++given).toByte()) } }
        }.also { testScheduler.runCurrent() }
        val first = sending()
        assertEquals("drawPicture(1, 1, 'AQ==')", page.scripts.last())
        // the next one only once there's room
        assertEquals(1, given)
        posts("accepted 1\n")
        testScheduler.runCurrent()
        assertEquals("drawPicture(2, 1, 'Ag==')", page.scripts.last())
        posts("undone 2\n")
        assertTrue(first.await().isSuccess)
        assertEquals("stopPictures(1)", page.scripts.last())
        val second = sending()
        posts("rejected 3\nNo picture")
        assertEquals("No picture", second.await().exceptionOrNull()?.message)
        val third = sending()
        third.cancel()
        testScheduler.runCurrent()
        assertEquals("stopPictures(4)", page.scripts.last())
        val last = sending()
        posts("accepted 5\n")
        peer.close()
        assertTrue(last.await().isSuccess)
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
