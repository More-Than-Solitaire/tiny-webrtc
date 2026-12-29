package org.morethansolitaire.tinywebrtc.loopback

import android.widget.FrameLayout
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.VideoSize
import org.morethansolitaire.tinywebrtc.VideoWindow
import org.morethansolitaire.tinywebrtc.compose.RtcVideo
import org.morethansolitaire.tinywebrtc.engine.EngineApi
import org.morethansolitaire.tinywebrtc.engine.FactoryPage
import org.morethansolitaire.tinywebrtc.engine.RtcEngine
import org.morethansolitaire.tinywebrtc.engine.RtcTrack
import org.morethansolitaire.tinywebrtc.engine.RtcVideoView
import org.morethansolitaire.tinywebrtc.engine.TrackWindow
import java.lang.ref.WeakReference

/** The other side's track of an engine, whose pictures the page makes, in the views of an app */
@OptIn(EngineApi::class)
class RtcVideoViewTest {
    /** For each test, as a web view that doesn't answer mustn't hold up the others */
    @get:Rule
    val limit: Timeout = Timeout.seconds(180)

    /** The screens the views are on */
    @get:Rule
    val screens = Screens()

    /** The engine of the test */
    private lateinit var engine: RtcEngine

    /** Does [block] with a track, and what gives it pictures of another size, turned so many times */
    private fun withPictures(block: suspend (RtcTrack, (Int, Int, Int) -> Unit) -> Unit) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        EngineTests { events -> RtcEngine(context, events).also { engine = it } }.withPictures(block)
    }

    @Test
    fun showsATrackWhereverItsViewsAre() = withPictures { track, draw ->
        val first = screens.activity()
        val view = screens.onMain { RtcVideoView(first).also { it.track = track } }
        assertNull(view.size.value)
        screens.onMain { first.root.addView(view, Screens.BOX) }
        screens.assertShows(first, VideoPage.CORNERS)
        assertEquals(VideoSize(160, 120), within("the size") { view.size.first { it != null } })
        // a second one of the same track, on another screen
        val second = screens.activity()
        val other = screens.onMain { RtcVideoView(second).also { it.track = track } }
        screens.onMain { second.root.addView(other, Screens.BOX) }
        screens.assertShows(second, VideoPage.CORNERS)
        draw(320, 240, 1)
        screens.assertShows(second, "gbwr")
        assertEquals(VideoSize(320, 240), within("the other size") { other.size.first { it?.width == 320 } })
        screens.onMain {
            first.root.removeView(view)
            assertEquals(0, view.childCount)
            assertNull(view.size.value)
            second.root.removeAllViews()
            second.root.addView(view, Screens.BOX)
        }
        screens.assertShows(second, "gbwr")
        screens.onMain { view.track = null }
        assertEquals(0, screens.onMain { view.childCount })
        val sound = engine.microphone("a voice")
        screens.onMain { assertThrows(IllegalArgumentException::class.java) { view.track = sound } }
    }

    @Test
    fun keepsThePicturesShape() = withPictures { track, _ ->
        val screen = screens.activity()
        // twice as wide as the picture, which leaves a quarter free on either side
        val wide = FrameLayout.LayoutParams(240, 90).apply { topMargin = Screens.BOX.topMargin }
        val view = screens.onMain { RtcVideoView(screen).also { it.track = track } }
        screens.onMain { view.setBackgroundColor(android.graphics.Color.GREEN) }
        screens.onMain { screen.root.addView(view, wide) }
        val middle = FrameLayout.LayoutParams(120, 90).apply {
            topMargin = wide.topMargin
            leftMargin = 60
        }
        screens.assertShows(screen, VideoPage.CORNERS, middle)
        screens.assertShows(screen, Screens.ROOM, wide)
        val web = screens.onMain { view.getChildAt(0).also { view.scale = VideoScale.FILL } }
        screens.assertShows(screen, VideoPage.CORNERS, wide)
        // in the same page, so that the picture isn't gone for a moment
        assertSame(web, screens.onMain { view.getChildAt(0) })
    }

    @Test
    fun isNotWhiteBeforeThePicture() = withPictures { track, _ ->
        val screen = screens.activity()
        screens.onMain { screen.root.addView(RtcVideoView(screen).also { it.track = track }, Screens.BOX) }
        screens.assertNeverWhite(screen, VideoPage.CORNERS)
    }

    @Test
    fun aViewKnowsWhatItWasToldBeforeItWasOpen() = withPictures { track, _ ->
        val screen = screens.activity()
        val places =
            List(6) { index ->
                FrameLayout.LayoutParams(96, 72).apply {
                    leftMargin = index % 3 * 104
                    topMargin = Screens.BOX.topMargin + index / 3 * 80
                }
            }
        // Android opens one after the other, so the last ones wait for a while
        val windows =
            screens.onMain {
                places.map { place ->
                    val view = FrameLayout(screen).also { screen.root.addView(it, place) }
                    TrackWindow(isWhole = false, sizes = { _, _ -> }) { VideoWindow(view) }
                }
            }
        val viewer =
            object : RtcTrack.Viewer {
                override fun show(track: RtcTrack, page: FactoryPage) {
                    screen.root.post {
                        for (window in windows) {
                            window.show(track, page)
                            window.isMirrored = true
                        }
                    }
                }

                override fun leave(track: RtcTrack) = Unit
            }
        track.addViewer(viewer)
        try {
            for (place in places) screens.assertShows(screen, "grwb", place)
        } finally {
            track.removeViewer(viewer)
            screens.onMain { windows.forEach { it.close() } }
        }
    }

    @Test
    fun letsGoOfAViewThatIsGone() = withPictures { track, _ ->
        val screen = screens.activity()
        val gone = screens.onMain {
            WeakReference(RtcVideoView(screen).also { it.track = track }.also { screen.root.addView(it, Screens.BOX) })
        }
        screens.assertShows(screen, VideoPage.CORNERS)
        screens.onMain { screen.root.removeAllViews() }
        within("the view to be freed") {
            while (gone.get() != null) {
                Runtime.getRuntime().gc()
                delay(100)
            }
        }
    }

    @Test
    fun showsATrackInCompose() = withPictures { track, _ ->
        val screen = screens.composeActivity()
        val size = MutableStateFlow<VideoSize?>(null)
        screens.onMain {
            screen.setContent {
                val density = LocalDensity.current
                Box(Modifier.fillMaxSize().background(Color.Gray)) {
                    val box = with(density) { Modifier.size(Screens.BOX.width.toDp(), Screens.BOX.height.toDp()) }
                    val place = Modifier.absoluteOffset { IntOffset(Screens.BOX.leftMargin, Screens.BOX.topMargin) }
                    RtcVideo(track, place.then(box)) { size.value = it }
                }
            }
        }
        screens.assertShows(screen, VideoPage.CORNERS)
        assertEquals(VideoSize(160, 120), within("the size") { size.first { it != null } })
    }
}
