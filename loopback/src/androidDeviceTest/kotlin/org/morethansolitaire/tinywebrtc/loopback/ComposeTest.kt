package org.morethansolitaire.tinywebrtc.loopback

import android.os.Build
import android.widget.FrameLayout
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.morethansolitaire.tinywebrtc.PeerConfig
import org.morethansolitaire.tinywebrtc.TinyWebRtc
import org.morethansolitaire.tinywebrtc.VideoConfig
import org.morethansolitaire.tinywebrtc.VideoScale
import org.morethansolitaire.tinywebrtc.compose.Video

/** The other side's video, which a web page sends, in Compose */
class ComposeTest {
    /** As a web view that doesn't answer mustn't hold up the other tests */
    @get:Rule
    val limit: Timeout = Timeout.seconds(180)

    /** The screens the videos are on */
    @get:Rule
    val screens = Screens()

    /** The app */
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** The page on the other side */
    private val page = VideoWeb(context)

    /** The connection to it */
    private val peer = TinyWebRtc(context).connect(PeerConfig(video = VideoConfig()))

    @After
    fun closeAll() {
        peer.close()
        page.close()
    }

    @Test
    fun showsAVideoWhereTheLayoutHasIt() = runBlocking<Unit> {
        assumeTrue("Android can't tell what's on the screen", Build.VERSION.SDK_INT >= 26)
        page.ask("picture('p', 0, 160, 120, 15)")
        val answer = peer.acceptOffer(page.askText("offer(['p'])"))
        page.ask("accept(${JSONObject.quote(answer)})")
        val track = within("the video") { peer.remoteVideo.first { it != null } }
        // in pixels, as what's looked at is
        var place by mutableStateOf(Screens.BOX)
        var isThere by mutableStateOf(true)
        var scale by mutableStateOf(VideoScale.FIT)
        val screen = screens.composeActivity()
        screens.onMain {
            screen.setContent {
                val density = LocalDensity.current
                Box(Modifier.fillMaxSize().background(Color.Gray)) {
                    if (isThere) {
                        val size = with(density) { Modifier.size(place.width.toDp(), place.height.toDp()) }
                        Video(track, Modifier.absoluteOffset { IntOffset(place.leftMargin, place.topMargin) }.then(size), scale)
                    }
                }
            }
        }
        screens.assertShows(screen, VideoPage.CORNERS, place)
        screens.onMain { isThere = false }
        screens.assertShows(screen, "????", place)
        // twice as wide as the picture
        val wide = FrameLayout.LayoutParams(240, 90).apply { topMargin = 260 }
        screens.onMain {
            place = wide
            isThere = true
        }
        screens.assertShows(
            screen,
            VideoPage.CORNERS,
            FrameLayout.LayoutParams(120, 90).apply {
                topMargin = 260
                leftMargin = 60
            },
        )
        screens.onMain { scale = VideoScale.FILL }
        screens.assertShows(screen, VideoPage.CORNERS, wide)
    }
}
