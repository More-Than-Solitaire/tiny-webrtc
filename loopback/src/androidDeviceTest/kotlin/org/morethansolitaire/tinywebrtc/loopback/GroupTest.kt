package org.morethansolitaire.tinywebrtc.loopback

import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoTrack
import org.morethansolitaire.tinywebrtc.VideoView

/** [GroupTests] in the device's WebView */
class GroupTest {
    /** For each test, as a web view that doesn't answer mustn't hold up the others */
    @get:Rule
    val limit: Timeout = Timeout.seconds(300)

    /** The app's screens */
    @get:Rule
    val screens = Screens()

    /** The tests, with the library under test */
    private val tests =
        GroupTests(TinyWebRtc(InstrumentationRegistry.getInstrumentation().targetContext), canBeSilent = webViewVersion() < 80)

    @Test
    fun followsWhoComesAndGoes() = inWebPage { tests.followsWhoComesAndGoes(it) }

    @Test
    fun showsNobodyUnderAnothersName() = inWebPage { tests.showsNobodyUnderAnothersName(it, Screen()) }

    @Test
    fun takesAWholeCall() {
        // the emulator of Android 9 sometimes falls behind when nine voices start together, and its page stands still
        inWebPage { tests.takesAWholeCall(it, Screen(), if (webViewVersion() < 72) 4 else 9) }
    }

    /** A new screen of the app */
    private inner class Screen : Stage {
        /** The app's screen */
        private val activity = screens.activity()

        /** The view in each place that has one */
        private val views = mutableMapOf<Int, VideoView>()

        override suspend fun show(track: VideoTrack, index: Int) = screens.onMain {
            views.getOrPut(index) { VideoView(activity).also { activity.root.addView(it, place(index)) } }.track = track
        }

        override suspend fun seen(index: Int): String = screens.seen(activity, place(index))

        /** Where the video [index] goes, in pixels: all of them fit on an emulator's small screen */
        private fun place(index: Int) = FrameLayout.LayoutParams(96, 72).apply {
            leftMargin = index % 3 * 104
            topMargin = 100 + index / 3 * 80
        }
    }
}
