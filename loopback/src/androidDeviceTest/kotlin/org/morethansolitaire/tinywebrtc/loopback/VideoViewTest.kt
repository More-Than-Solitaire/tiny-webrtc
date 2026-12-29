package org.morethansolitaire.tinywebrtc.loopback

import android.graphics.Color
import android.os.Build
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.PeerConnection
import org.morethansolitaire.tinywebrtc.PeerConnectionState
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoConfig
import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.VideoSize
import org.morethansolitaire.tinywebrtc.VideoTrack
import org.morethansolitaire.tinywebrtc.VideoView
import java.lang.ref.WeakReference

/** The other side's video, which a web page sends, in the views of an app */
class VideoViewTest {
    /** For each test, as a web view that doesn't answer mustn't hold up the others */
    @get:Rule
    val limit: Timeout = Timeout.seconds(180)

    /** The screens the views are on */
    @get:Rule
    val screens = Screens()

    /** The app */
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** The page on the other side, whose picture is 160 by 120 */
    private val page = VideoWeb(context)

    /** The connections to close after the test */
    private val peers = mutableListOf<PeerConnection>()

    @After
    fun closeAll() {
        peers.forEach { it.close() }
        page.close()
    }

    @Test
    fun showsTheOtherSidesVideoWhereverItsViewsAre() = runBlocking<Unit> {
        val peer = answering()
        val track = track(peer)
        assertEquals(VideoSize(160, 120), within("pictures") { track.size.first { it != null } })
        val first = screens.activity()
        val view = screens.onMain { VideoView(first).also { it.track = track } }
        screens.onMain { first.root.addView(view, Screens.BOX) }
        assertShows(first)
        // a second one of the same video, on another screen
        val second = screens.activity()
        screens.onMain { second.root.addView(VideoView(second).also { it.track = track }, Screens.BOX) }
        assertShows(second)
        screens.onMain {
            first.root.removeView(view)
            assertEquals(0, view.childCount)
            second.root.removeAllViews()
            second.root.addView(view, Screens.BOX)
        }
        assertShows(second)
        page.ask("say(0)")
        assertEquals("0", peer.nextText())
        screens.onMain { view.track = null }
        assertEquals(0, screens.onMain { view.childCount })
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
    }

    @Test
    fun showsVideoInSixViewsThatComeAtOnce() = runBlocking<Unit> {
        val track = track(answering())
        val places =
            List(6) { index ->
                FrameLayout.LayoutParams(96, 72).apply {
                    leftMargin = index % 3 * 104
                    topMargin = Screens.BOX.topMargin + index / 3 * 80
                }
            }
        // Android drops some if they aren't opened one by one, though not always
        repeat(5) {
            val screen = screens.activity()
            screens.onMain { places.forEach { screen.root.addView(VideoView(screen).also { view -> view.track = track }, it) } }
            places.forEach { assertShows(screen, box = it) }
            screens.onMain { screen.root.removeAllViews() }
        }
    }

    @Test
    fun keepsThePicturesShape() = runBlocking<Unit> {
        val track = track(answering())
        val screen = screens.activity()
        // twice as wide as the picture, which leaves a quarter free on either side
        val wide = FrameLayout.LayoutParams(240, 90).apply { topMargin = Screens.BOX.topMargin }
        val view = screens.onMain { VideoView(screen).also { it.track = track } }
        screens.onMain { screen.root.addView(view, wide) }
        assertShows(screen, "????", wide)
        val middle = FrameLayout.LayoutParams(120, 90).apply {
            topMargin = wide.topMargin
            leftMargin = 60
        }
        assertShows(screen, VideoPage.CORNERS, middle)
        screens.onMain { view.scale = VideoScale.FILL }
        assertShows(screen, VideoPage.CORNERS, wide)
    }

    @Test
    fun isNotWhiteBeforeThePicture() = runBlocking<Unit> {
        val track = track(answering())
        val screen = screens.activity()
        screens.onMain { screen.root.addView(VideoView(screen).also { it.track = track }, Screens.BOX) }
        screens.assertNeverWhite(screen, VideoPage.CORNERS)
    }

    /**
     * From WebRTC's RendererCommonTest at a99b1de360ea, whose license is in loopback/licenses/: "testDisplaySizePerfectFit",
     * "testLandscapeVideoInPortraitDisplay", "testPortraitVideoInLandscapeDisplay" and "testFourToThreeVideoInSixteenToNineDisplay", in which the
     * sizes on the right are those of the pictures that fit
     */
    @Test
    fun fitsPicturesOfAnyShape() = runBlocking<Unit> {
        val (landscape, portrait) = listOf(VideoSize(192, 108), VideoSize(108, 192))
        for ((size, box, fits) in listOf(
            Triple(landscape, VideoSize(192, 108), VideoSize(192, 108)),
            Triple(portrait, VideoSize(108, 192), VideoSize(108, 192)),
            Triple(landscape, VideoSize(108, 192), VideoSize(108, 61)),
            Triple(portrait, VideoSize(192, 108), VideoSize(61, 108)),
            Triple(VideoSize(160, 120), VideoSize(192, 108), VideoSize(144, 108)),
        )) {
            val track = track(answering(picture = "picture('p', 0, ${size.width}, ${size.height}, 15)"))
            val screen = screens.activity()
            val all = FrameLayout.LayoutParams(box.width, box.height).apply { topMargin = Screens.BOX.topMargin }
            val view = screens.onMain { VideoView(screen).also { it.track = track } }
            screens.onMain { view.setBackgroundColor(Color.GREEN) }
            screens.onMain { screen.root.addView(view, all) }
            val middle = FrameLayout.LayoutParams(fits.width, fits.height).apply {
                topMargin = all.topMargin + (box.height - fits.height) / 2
                leftMargin = (box.width - fits.width) / 2
            }
            assertShows(screen, VideoPage.CORNERS, middle)
            // with room beside or above it, if it hasn't the view's shape
            val room = if (fits.width < box.width) middle.leftMargin to box.height else box.width to middle.topMargin - all.topMargin
            if (fits != box) {
                assertShows(screen, Screens.ROOM, FrameLayout.LayoutParams(room.first, room.second).apply { topMargin = all.topMargin })
            }
            screens.onMain { view.scale = VideoScale.FILL }
            assertShows(screen, VideoPage.CORNERS, all)
        }
    }

    @Test
    fun getsVideoAsTheSideThatOffers() = runBlocking<Unit> {
        page.ask(PICTURE)
        val peer = connect(PeerConfig(video = VideoConfig()))
        val answer = page.askText("answer(${JSONObject.quote(peer.createOffer())}, ['p'])")
        peer.acceptAnswer(answer)
        assertEquals(VideoSize(160, 120), within("pictures") { track(peer).size.first { it != null } })
    }

    @Test
    fun saysWhenPicturesStopAndEnd() = runBlocking<Unit> {
        val peer = answering()
        val track = track(peer)
        within("pictures") { track.size.first { it != null } }
        page.ask("stop('p')")
        within("the pictures to stop") { track.size.first { it == null } }
        assertEquals(track, peer.remoteVideo.value)
        val screen = screens.activity()
        val view = screens.onMain { VideoView(screen).also { it.track = track } }
        screens.onMain { screen.root.addView(view, Screens.BOX) }
        peer.close()
        within("the video to end") { peer.remoteVideo.first { it == null } }
        // nobody stays on the screen, though the app didn't take the view away
        within("the view to be empty") { while (screens.onMain { view.childCount } > 0) delay(50) }
    }

    @Test
    fun letsGoOfAViewThatIsGone() = runBlocking<Unit> {
        val peer = answering()
        val track = track(peer)
        val screen = screens.activity()
        val gone = screens.onMain {
            WeakReference(VideoView(screen).also { it.track = track }.also { screen.root.addView(it, Screens.BOX) })
        }
        assertShows(screen)
        screens.onMain { screen.root.removeAllViews() }
        within("the view to be freed") {
            while (gone.get() != null) {
                Runtime.getRuntime().gc()
                delay(100)
            }
        }
        assertEquals(PeerConnectionState.OPEN, peer.state.value)
        assertEquals(track, peer.remoteVideo.value)
    }

    @Test
    fun leavesOutH265() = runBlocking<Unit> {
        page.ask(PICTURE)
        val offer = connect(PeerConfig(video = VideoConfig())).createOffer()
        val answer = connect(PeerConfig(video = VideoConfig())).acceptOffer(page.askText("offer(['p'])"))
        listOf(offer, answer).forEach { assertTrue(it, "VP8/90000" in it && "H265/90000" !in it) }
    }

    @Test
    fun takesNoVideoItDidNotAskFor() = runBlocking<Unit> {
        assumeWebView(72, "takes video nobody asked for, though nobody sees it")
        val peer = answering(null)
        page.ask("say(0)")
        assertEquals("0", peer.nextText())
        assertNull(peer.remoteVideo.value)
        assertEquals("inactive", page.ask("pc.getTransceivers()[0].currentDirection"))
    }

    /** Fails unless [screen] gets to show a picture with these [corners] in [box] */
    private suspend fun assertShows(
        screen: VideoActivity,
        corners: String = VideoPage.CORNERS,
        box: FrameLayout.LayoutParams = Screens.BOX,
    ) {
        assumeTrue("Android can't tell what's on the screen", Build.VERSION.SDK_INT >= 26)
        screens.assertShows(screen, corners, box)
    }

    /** A connection with this [config], which closes after the test */
    private fun connect(config: PeerConfig): PeerConnection = TinyWebRtc(context).connect(config).also { peers += it }

    /** An open connection that answered the page, which sends its [picture] */
    private suspend fun answering(video: VideoConfig? = VideoConfig(), picture: String = PICTURE): PeerConnection {
        page.ask(picture)
        val peer = connect(PeerConfig(video = video))
        val answer = peer.acceptOffer(page.askText("offer(['p'])"))
        page.ask("accept(${JSONObject.quote(answer)})")
        page.ask("opened()")
        within("the connection") { peer.state.first { it == PeerConnectionState.OPEN } }
        return peer
    }

    /** The other side's video */
    private suspend fun track(peer: PeerConnection): VideoTrack = within("the video") { peer.remoteVideo.first { it != null }!! }

    private companion object {
        /** The script that makes the page's picture */
        const val PICTURE = "picture('p', 0, 160, 120, 15)"
    }
}
