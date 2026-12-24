package org.morethansolitaire.tinywebrtc.loopback

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Base64
import android.view.PixelCopy
import android.view.View
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.io.ByteArrayOutputStream

/** What video takes in the device's WebView. tiny-webrtc has none yet: ROADMAP.md says what this is for. */
class VideoTest {
    /** For each test, as a web view that doesn't answer mustn't hold up the others */
    @get:Rule
    val limit: Timeout = Timeout.seconds(180)

    /** What runs the tests */
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** The app the pages are in */
    private val context = instrumentation.targetContext

    /** The pages to close after the test */
    private val pages = mutableListOf<VideoWeb>()

    /** The screens to close after the test */
    @get:Rule
    val screens = Screens()

    @After
    fun closePages() = pages.forEach { it.close() }

    @Test
    fun movesBetweenWindowsWithoutLosingAMessage() = runBlocking<Unit> {
        assumeTrue("Android can't tell what's on the screen", Build.VERSION.SDK_INT >= 26)
        val (sender, viewer) = page() to page()
        sender.ask("picture('p', 0, 320, 240, 15)")
        connect(sender, "['p']", viewer)
        viewer.ask("show('remote0')")
        coroutineScope {
            val talk =
                launch(Dispatchers.Default) {
                    var number = 0
                    while (isActive) {
                        sender.ask("say(${number++})")
                        delay(20)
                    }
                }
            repeat(2) {
                val activity = screens.activity()
                screens.onMain { activity.root.addView(viewer.web, Screens.BOX) }
                screens.assertShows(activity, VideoPage.CORNERS)
                screens.onMain { viewer.web.visibility = View.GONE }
                assertDecodes(viewer)
                screens.onMain { viewer.web.visibility = View.VISIBLE }
                screens.assertShows(activity, VideoPage.CORNERS)
                screens.onMain { activity.root.removeView(viewer.web) }
                assertDecodes(viewer)
            }
            talk.cancel()
        }
        val heard = viewer.askObject("heard()")
        assertTrue("$heard", heard.getInt("count") > 50 && heard.getInt("missing") == 0)
        assumeWebView(72, "doesn't tell how the connection is")
        assertEquals("connecting,connected", heard.getString("links"))
    }

    @Test
    fun showsEachVideoInAViewOfItsOwn() = runBlocking<Unit> {
        assumeTrue("Android can't tell what's on the screen", Build.VERSION.SDK_INT >= 26)
        val (sender, viewer) = page() to page()
        repeat(2) { sender.ask("picture('p$it', $it, 320, 240, 15)") }
        connect(sender, "['p0', 'p1']", viewer)
        val shown = listOf(screens.activity(), screens.activity())
        // on the second screen, which is in front, one below the other
        val boxes = listOf(
            Screens.BOX,
            FrameLayout.LayoutParams(Screens.BOX.width, Screens.BOX.height).apply {
                topMargin =
                    Screens.BOX.topMargin + Screens.BOX.height
            },
        )
        repeat(2) {
            viewer.ask("openView('v$it')")
            screens.onMain { shown[1].root.addView(viewer.views[it], boxes[it]) }
            assertEquals("playing", viewer.ask("show('remote$it', 'v$it')"))
        }
        screens.assertShows(shown[1], "rgbw", boxes[0])
        screens.assertShows(shown[1], "gbwr", boxes[1])
        // ending one leaves the other and the connection alone
        screens.onMain {
            shown[1].root.removeView(viewer.views[0])
            viewer.views.removeAt(0).destroy()
        }
        assertDecodes(viewer)
        screens.assertShows(shown[1], "gbwr", boxes[1])
        assumeWebView(72, "doesn't tell how the connection is")
        assertEquals("connecting,connected", viewer.askObject("heard()").getString("links"))
    }

    /** The library's page waits for the web view of one it opened until that's closed */
    @Test
    fun aPageTheAppGivesNoWebViewIsClosed() = runBlocking<Unit> {
        val page = page()
        page.refusesViews = true
        // not openView, which waits for the page
        page.ask("(views.set('refused', window.open('', 'refused')), 0)")
        page.ask("until('the refused one to close', () => views.get('refused').closed)")
        page.refusesViews = false
        page.ask("openView('gone')")
        assertEquals(false, page.ask("views.get('gone').closed"))
        screens.onMain { page.views.single().destroy() }
        page.ask("until('the one without a web view to close', () => views.get('gone').closed)")
    }

    @Test
    fun startsWithoutANewOffer() = runBlocking<Unit> {
        val sides = listOf(page(), page())
        val offer = sides[0].askText("offerLater()")
        val answer = sides[1].askText("answerLater(${JSONObject.quote(offer)})")
        sides[0].ask("accept(${JSONObject.quote(answer)})")
        sides.forEach { it.ask("opened()") }
        sides.forEach { it.ask("picture('p', 0, 320, 240, 15)") }
        sides[0].ask("start('p')")
        assertDecodes(sides[1])
        sides[1].ask("start('p')")
        assertDecodes(sides[0])
    }

    @Test
    fun opensTheCameraInNoWindow() = runBlocking<Unit> {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.CAMERA)
        // Chrome 69 has them, but they don't work
        assertTrue(page(maySee = true).ask("camera('c')") in setOf("no mediaDevices", "NotSupportedError"))
        assertEquals("NotAllowedError", page(VideoPage.ADDRESS, maySee = false).ask("camera('c')"))
        assumeCamera()
        val page = page(VideoPage.ADDRESS, maySee = true)
        // stopped at once, as this also runs on real phones, in someone's room
        assertEquals("live", page.ask("camera('c').then((it) => { if (streams.has('c')) stop('c'); return it; })"))
        assertEquals("ended", page.ask("state('c')"))
        assertEquals(mapOf("android.webkit.resource.VIDEO_CAPTURE" to VideoPage.ADDRESS), page.requests.toMap())
    }

    @Test
    fun sendsAnEmulatorsCameraInNoWindow() = runBlocking<Unit> {
        assumeTrue("Only for a camera that's made up", Build.HARDWARE == "ranchu")
        assumeCamera()
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.CAMERA)
        val (sender, viewer) = page(VideoPage.ADDRESS, maySee = true) to page()
        assertEquals("live", sender.ask("camera('c')"))
        connect(sender, "['c']", viewer)
        assertDecodes(viewer)
    }

    @Test
    fun sendsPicturesTheAppMakes() = runBlocking<Unit> {
        val (sender, viewer) = page() to page()
        sender.ask("screenOf('s', 180, 320)")
        connect(sender, "['s']", viewer)
        viewer.ask("show('remote0')")
        val bitmap = Bitmap.createBitmap(180, 320, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        var looks = JSONObject()
        repeat(200) {
            listOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE).forEachIndexed { i, color ->
                val (x, y) = i % 2 * 90f to i / 2 * 160f
                canvas.drawRect(x, y, x + 90, y + 160, Paint().apply { this.color = color })
            }
            val jpeg = ByteArrayOutputStream().also { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 70, out) }.toByteArray()
            sender.ask("image('${Base64.encodeToString(jpeg, Base64.NO_WRAP)}')")
            looks = viewer.askObject("look('remote0')")
            if (looks.getString("corners") == VideoPage.CORNERS) return@runBlocking
            delay(50)
        }
        throw AssertionError("The app's pictures don't arrive: $looks")
    }

    /** A new page, which closes after the test */
    private fun page(address: String? = null, maySee: Boolean? = null): VideoWeb = VideoWeb(context, address, maySee).also { pages += it }

    /** Connects two pages, the first of which sends the pictures [names], a JavaScript array */
    private suspend fun connect(sender: VideoWeb, names: String, viewer: VideoWeb) {
        val offer = sender.askText("offer($names)")
        val answer = viewer.askText("answer(${JSONObject.quote(offer)}, [])")
        sender.ask("accept(${JSONObject.quote(answer)})")
        sender.ask("opened()")
        viewer.ask("opened()")
    }

    /** Fails unless more video is decoded in [page] */
    private suspend fun assertDecodes(page: VideoWeb) {
        val before = page.askObject("frames()").getInt("decoded")
        repeat(100) {
            if (page.askObject("frames()").getInt("decoded") > before + 5) return
            delay(100)
        }
        throw AssertionError("No more video is decoded after $before frames")
    }
}
